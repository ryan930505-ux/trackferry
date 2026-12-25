package lists

import (
	"context"
	"errors"
	"iter"
	"slices"
	"strings"
	"time"

	"golang.org/x/text/collate"
	"golang.org/x/text/language"

	"trackferry/internal/library"
	"trackferry/internal/store"
)

type Listening struct {
	Ordered  bool `json:"ordered"`
	Remember bool `json:"remember"`
	ByTitle  bool `json:"by_title"`
}

type Resume struct {
	Ref       string `json:"ref"`
	TrackID   int64  `json:"track_id,omitempty"`
	Online    string `json:"online,omitempty"`
	Title     string `json:"title"`
	Position  int64  `json:"position_ms"`
	Index     int    `json:"index"`
	Recursive bool   `json:"recursive,omitempty"`
}

// PlaylistKey retains the server identity even if library priorities are reordered.
func (s *Service) PlaylistKey(ctx context.Context, id string) string { return s.randomListID(ctx, id) }

// ListAliases are the IDs one playlist goes by: a playlist of the first library server is
// listed by its bare ID and also, in the per-server view, as "kind~ID". Settings kept under
// either belong to the same playlist. The canonical one (PlaylistKey) comes first.
func (s *Service) ListAliases(ctx context.Context, id string) []string {
	key := s.PlaylistKey(ctx, id)
	out := []string{key}
	if key != id {
		out = append(out, id)
	}
	if kind, raw, ok := strings.Cut(key, "~"); ok && s.Lib != nil && !strings.Contains(raw, "~") {
		if server := s.Lib.Active(ctx); server != nil && server.Kind() == kind && raw != id {
			out = append(out, raw)
		}
	}
	return out
}

const recursiveSuffix = ":recursive"

// FolderPlaybackKey shares listening rules but keeps progress per scope.
func FolderPlaybackKey(id string, recursive bool) string {
	if recursive {
		return FolderKey(id) + recursiveSuffix
	}
	return FolderKey(id)
}

func (s *Service) PlaylistListening(ctx context.Context, id string) Listening {
	id = s.PlaylistKey(ctx, id)
	if strings.HasPrefix(id, libFolderPrefix) {
		id = strings.TrimSuffix(id, recursiveSuffix)
	}
	v, _ := s.St.Setting(ctx, "lists.listening:"+id)
	return Listening{Ordered: strings.Contains(v, "o"), Remember: strings.Contains(v, "r"), ByTitle: strings.Contains(v, "t")}
}

func (s *Service) SetPlaylistListening(ctx context.Context, id string, rules Listening) error {
	if fixedOnline(id) {
		return ErrReadOnly
	}
	if fid, folder := strings.CutPrefix(id, libFolderPrefix); folder {
		if s.Lib == nil || fid == "" {
			return ErrNoList
		}
		if _, ok := s.Lib.Snapshot().FolderNode(fid); !ok {
			return ErrNoList
		}
	} else if _, _, err := s.Playlist(ctx, id); err != nil {
		return err
	}
	id = s.PlaylistKey(ctx, id)
	var flags string
	if rules.Ordered {
		flags += "o"
	}
	if rules.Remember {
		flags += "r"
	}
	if rules.ByTitle {
		flags += "t"
	}
	return s.St.SetSetting(ctx, "lists.listening:"+id, flags)
}

func sortPlaylist(entries []Entry) {
	order := collate.New(language.Chinese, collate.Numeric, collate.IgnoreCase)
	slices.SortStableFunc(entries, func(a, b Entry) int { return order.CompareString(a.Title, b.Title) })
}

func (s *Service) ResumePlaylist(ctx context.Context, id string, entries []Entry) *Resume {
	return s.ResumeEntries(ctx, id, slices.Values(entries))
}

func (s *Service) ResumeEntries(ctx context.Context, id string, rows iter.Seq[Entry]) *Resume {
	if !s.PlaylistListening(ctx, id).Remember {
		return nil
	}
	p, err := s.St.PlaylistProgress(ctx, s.PlaylistKey(ctx, id))
	if err != nil {
		return nil
	}
	return s.resumeRows(p, rows, strings.HasPrefix(id, libFolderPrefix) && strings.HasSuffix(id, recursiveSuffix))
}

func (s *Service) progressTrack(p store.PlaylistProgress) int64 {
	if p.TrackID == 0 || s.Lib == nil {
		return p.TrackID
	}
	if t, ok := s.Lib.Track(p.TrackID); ok {
		return t.ID
	}
	if p.TrackPath != "" {
		if t, ok := s.Lib.ByListPath(p.TrackPath); ok {
			return t.ID
		}
	}
	return p.TrackID
}

func (s *Service) resumeRows(p store.PlaylistProgress, rows iter.Seq[Entry], recursive bool) *Resume {
	if p.SessionMS == 0 {
		return nil
	}
	track := s.progressTrack(p)
	found := false
	i := -1
	for e := range rows {
		i++
		if !found {
			if !(e.Track != nil && track > 0 && e.Track.ID == track || e.Key != "" && e.Key == p.Online) {
				continue
			}
			found = true
			if p.Finished {
				continue
			}
		}
		if e.State == StateMissing {
			continue
		}
		out := &Resume{Ref: e.Ref, Title: e.Title, Online: e.Key, Index: i, Recursive: recursive}
		if e.Track != nil {
			out.TrackID = e.Track.ID
		}
		if !p.Finished {
			out.Position = p.Position
		}
		return out
	}
	return nil
}

// The overview shows the newest session. An explicit queue only resumes
// its own session, including when the last direct track has finished.
func (s *Service) FolderResume(ctx context.Context, view library.SyncSnapshot, detail library.FolderDetail, only, sort string) *Resume {
	id := detail.Folder.ID
	read := func(rec bool) store.PlaylistProgress {
		p, _ := s.St.PlaylistProgress(ctx, s.PlaylistKey(ctx, FolderPlaybackKey(id, rec)))
		return p
	}
	rec := only == "recursive"
	p := read(rec)
	if only == "" {
		sub := read(true)
		if sub.SessionMS > p.SessionMS || sub.SessionMS == p.SessionMS && sub.SampleMS > p.SampleMS {
			rec, p = true, sub
		} else if p.SessionMS != 0 {
			// Legacy clients used the direct key for a descendant.
			track := s.progressTrack(p)
			rec = !slices.ContainsFunc(detail.Tracks, func(t store.TrackRow) bool { return t.ID == track })
		}
	}
	if p.SessionMS == 0 {
		return nil
	}
	rows := slices.Values(detail.Tracks)
	if rec && only == "" {
		rows = view.FolderRows(id, true, sort)
	}
	return s.resumeRows(p, func(yield func(Entry) bool) {
		// Only the current row is needed while the iterator is suspended.
		var row store.TrackRow
		for row = range rows {
			if !yield(Entry{Ref: refLibrary + row.ListPath(), Title: row.Title, Track: &row, State: StateLibrary}) {
				return
			}
		}
	}, rec)
}

func (s *Service) RecordPlaylistProgress(ctx context.Context, id string, p store.PlaylistProgress) error {
	if len(id) > 512 || id == "" || (p.TrackID <= 0) == (p.Online == "") || len(p.Online) > 512 || p.Position < 0 || p.Position > (7*24*time.Hour).Milliseconds() ||
		p.SessionMS <= 0 || p.SampleMS < p.SessionMS || p.SampleMS > time.Now().Add(time.Minute).UnixMilli() {
		return errors.New("播放进度无效")
	}
	if !s.PlaylistListening(ctx, id).Remember {
		return nil
	}
	if p.TrackID > 0 && s.Lib != nil {
		t, ok := s.Lib.Track(p.TrackID)
		if !ok && strings.HasPrefix(id, libFolderPrefix) {
			return nil
		}
		if ok && t.GUID == "" {
			p.TrackPath = t.ListPath()
		}
	}
	return s.St.SavePlaylistProgress(ctx, s.PlaylistKey(ctx, id), p)
}
