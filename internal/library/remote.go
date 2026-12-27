package library

import (
	"context"
	"errors"
	"fmt"
	"io"
	"maps"
	"net/http"
	"path"
	"slices"
	"strings"
	"time"

	"trackferry/internal/feiniu"
	"trackferry/internal/media"
	"trackferry/internal/store"
)

// RemotePrefix marks the Path of a song that 飞牛音乐 holds.
const RemotePrefix = "fn:"

const (
	pageSize       = 200
	feiniuPageSize = 1000
)

// FeiniuAPI is what 飞牛音乐's account (feiniu.Manager) offers.
type FeiniuAPI interface {
	Linked() bool
	Ready() bool
	Songs(ctx context.Context, page, size int) ([]feiniu.Song, int, error)
	Open(ctx context.Context, guid, rng string) (*http.Response, error)
	MP3(ctx context.Context, guid string, kbps, rate int, w io.Writer) (time.Duration, error)
	Cover(ctx context.Context, id, size string) (*http.Response, error)
	Lyrics(ctx context.Context, guid string) (string, error)
	Favorite(ctx context.Context, guid string, on bool) error
	Favorites(ctx context.Context) ([]feiniu.Song, error)
	Playlists(ctx context.Context) ([]feiniu.Playlist, error)
	PlaylistSongs(ctx context.Context, guid string) ([]feiniu.Song, error)
	PutInPlaylist(ctx context.Context, playlist, guid string, on bool) (bool, error)
}

// Feiniu is 飞牛音乐 as a library server.
type Feiniu struct{ FeiniuAPI }

func (Feiniu) Kind() string   { return KindFeiniu }
func (Feiniu) Name() string   { return "飞牛音乐" }
func (Feiniu) Prefix() string { return RemotePrefix }

func feiniuRows(songs []feiniu.Song) []Row {
	out := make([]Row, 0, len(songs))
	for _, s := range songs {
		t, why := remoteRow(s)
		row := Row{Track: t, GUID: s.GUID, FilePath: s.Audio.Path, Skip: why, Name: skippedName(s)}
		if s.Cue && !s.DTS() {
			row.cueKey = s.CueFileKey()
		}
		out = append(out, row)
	}
	return out
}

func (f Feiniu) Rows(ctx context.Context, page, size int) ([]Row, int, error) {
	songs, total, err := f.Songs(ctx, page, size)
	return feiniuRows(songs), total, err
}

func (Feiniu) initialPageSize() int            { return feiniuPageSize }
func (Feiniu) isPageLimitError(err error) bool { return feiniu.IsParamError(err) }

func (Feiniu) canFallbackPageSize(page int, err error) bool {
	if !feiniu.CanFallbackPageSize(err) {
		return false
	}
	if page == 1 {
		return true // probe for servers that reject large pages
	}
	// Later pages may have hit a page limit. Only retry timeouts with smaller pages.
	var timeout interface{ Timeout() bool }
	var status *feiniu.HTTPError
	return errors.As(err, &timeout) && timeout.Timeout() ||
		errors.As(err, &status) && (status.Status == http.StatusRequestTimeout || status.Status == http.StatusGatewayTimeout)
}

func (f Feiniu) rowsDesc(ctx context.Context, page, size int) ([]Row, int, bool, error) {
	dc, ok := f.FeiniuAPI.(interface {
		SongsDesc(ctx context.Context, page, size int) ([]feiniu.Song, int, error)
	})
	if !ok {
		return nil, 0, false, nil
	}
	songs, total, err := dc.SongsDesc(ctx, page, size)
	return feiniuRows(songs), total, true, err
}

func (f Feiniu) Favorites(ctx context.Context) ([]RemoteSong, error) {
	songs, err := f.FeiniuAPI.Favorites(ctx)
	return feiniuSongs(songs), err
}

func (f Feiniu) PlaylistSongs(ctx context.Context, id string) ([]RemoteSong, error) {
	songs, err := f.FeiniuAPI.PlaylistSongs(ctx, id)
	return feiniuSongs(songs), err
}

func (f Feiniu) Playlists(ctx context.Context) ([]RemoteList, error) {
	all, err := f.FeiniuAPI.Playlists(ctx)
	out := make([]RemoteList, 0, len(all))
	for _, p := range all {
		out = append(out, RemoteList{GUID: p.GUID, Name: p.Name, Cover: p.Cover, Tracks: p.Tracks})
	}
	return out, err
}

// AddToPlaylist adds songs in order when the account can; see PlaylistAdder.
func (f Feiniu) AddToPlaylist(ctx context.Context, playlist string, guids []string) (int, error) {
	if adder, ok := f.FeiniuAPI.(PlaylistAdder); ok {
		return adder.AddToPlaylist(ctx, playlist, guids)
	}
	for i, g := range guids {
		if _, err := f.FeiniuAPI.PutInPlaylist(ctx, playlist, g, true); err != nil {
			return i, err
		}
	}
	return len(guids), nil
}

func (f Feiniu) CreatePlaylist(ctx context.Context, name string, cover []byte) (string, error) {
	if creator, ok := f.FeiniuAPI.(PlaylistCreator); ok {
		return creator.CreatePlaylist(ctx, name, cover)
	}
	return "", ErrPlaylistCreate
}

func (f Feiniu) DeletePlaylist(ctx context.Context, id string) error {
	if d, ok := f.FeiniuAPI.(PlaylistDeleter); ok {
		return d.DeletePlaylist(ctx, id)
	}
	return ErrPlaylistDelete
}

// TriggerScan 通知飞牛音乐立即执行媒体目录增量扫描。
func (f Feiniu) TriggerScan(ctx context.Context) error {
	if sc, ok := f.FeiniuAPI.(Scanner); ok {
		return sc.TriggerScan(ctx)
	}
	return nil
}

// RecentRows 拉取飞牛音乐最新入库的曲目行，供新下载音频快速建立索引。
func (f Feiniu) RecentRows(ctx context.Context, _ string, limit int) ([]Row, error) {
	rc, ok := f.FeiniuAPI.(interface {
		RecentSongs(ctx context.Context, size int) ([]feiniu.Song, error)
	})
	if !ok {
		return nil, nil
	}
	songs, err := rc.RecentSongs(ctx, limit)
	if err != nil {
		return nil, err
	}
	return feiniuRows(songs), nil
}

func feiniuSongs(songs []feiniu.Song) []RemoteSong {
	out := make([]RemoteSong, 0, len(songs))
	for _, f := range songs {
		var as []string
		for _, a := range f.Artists {
			if a.Name != "" {
				as = append(as, a.Name)
			}
		}
		s := RemoteSong{GUID: f.GUID, Title: f.Title, Artist: strings.Join(as, "/"), DurationMS: int64(f.Duration)}
		if f.Album != nil {
			s.Album = f.Album.Name
		}
		out = append(out, s)
	}
	return out
}

// adaptivePager is an optional internal capability for servers (飞牛音乐) that can request larger
// pages than pageSize, adapt when the server silently clamps or rejects oversized pages, and
// continue reading when a middle page is shorter than requested.
type adaptivePager interface {
	initialPageSize() int
	canFallbackPageSize(page int, err error) bool
	isPageLimitError(err error) bool
}

// tailPager is an optional internal capability for servers that can also page newest-first to
// backfill the tail when forward paging hits a server-side page limit.
type tailPager interface {
	rowsDesc(ctx context.Context, page, size int) (rows []Row, total int, ok bool, err error)
}

func pageSig(songs []Row) string {
	first, last := songs[0], songs[len(songs)-1]
	return first.Track.Path + "\x00" + first.GUID + "\x00" + first.FilePath + "\x00" + first.Name + "\x00" +
		last.Track.Path + "\x00" + last.GUID + "\x00" + last.FilePath + "\x00" + last.Name
}

func skippedKey(s Row) string {
	if s.GUID != "" {
		return s.GUID
	}
	if s.FilePath != "" {
		return "path:" + s.FilePath
	}
	return ""
}

// sync mirrors a server's index. Nothing is removed unless every page was read. Songs of the
// other servers stay in the database, hidden, so switching back needs no full read.
func (l *Library) sync(ctx context.Context, id int64, rep *Report, srv Server, pending missingByServer, work *cueBatch) error {
	l.mu.Lock()
	rep.Source = srv.Kind()
	l.mu.Unlock()
	prefix := srv.Prefix()
	scope := ""
	if prefix == RemotePrefix && l.CueCache != nil {
		scope = l.CueCache.Scope()
	}
	previous := pending[prefix]
	delete(pending, prefix) // an interrupted scan breaks the sequence
	known, err := l.st.ServerTracks(ctx, prefix)
	if err != nil {
		return err
	}

	var files map[string]store.FeiniuCueFile
	var rejected map[string]string
	if scope != "" {
		files, err = l.st.FeiniuCueFiles(ctx, scope)
		if err != nil {
			return err
		}
		rejected, err = l.st.CueRejections(ctx)
		if err != nil {
			return err
		}
	}
	// The song of a favourited leftover cut is a favourite too, but the cut may be
	// listed after it. Its saved heart stays until the listing is complete.
	hearts, meant := map[string]bool{}, map[string]bool{}
	for _, f := range files {
		for _, cut := range f.Tracks {
			meant[cut.Target] = true
		}
	}
	pager, adaptive := srv.(adaptivePager)
	reqSize := pageSize
	if adaptive {
		if n := pager.initialPageSize(); n > pageSize {
			reqSize = n
		}
	}

	roots := map[string]int{}
	raw, got, total, unknown := 0, 0, 0, false
	totalChanged := false
	seen := make(map[string]bool, len(known))
	var seenSkipped map[string]bool
	var boundaryAdded int64
	var cueRows []Row
	var fresh [][2]string // path and file of what this scan saved

	abort := func(syncErr error) error {
		known, seen, seenSkipped = nil, nil, nil
		l.mu.RLock()
		added := rep.Added
		l.mu.RUnlock()
		if added > 0 && ctx.Err() == nil {
			_ = l.Load(ctx)
		}
		return syncErr
	}

	// Even a repeated page can supply the first reliable total. A song removed
	// mid-scan can still be in got, so never lower the target on either pass.
	noteTotal := func(n, count int) {
		if n > 0 {
			if total > 0 && n != total {
				totalChanged = true
			}
			total = max(total, n)
			unknown = false
		} else if total == 0 {
			unknown = unknown || n < 0 || count > 0
		}
		l.mu.Lock()
		rep.Total = total
		if unknown {
			rep.Total = raw + count
			if count >= reqSize {
				rep.Total++
			}
		}
		l.mu.Unlock()
	}

	// Remember which pass first saw each key. Repeats within the reverse
	// pass alone don't prove it reached the forward pages.
	passesMet := false
	duplicate := func(keys map[string]bool, key string, desc bool) bool {
		forward, found := keys[key]
		if !found {
			keys[key] = !desc
		} else if desc && forward {
			passesMet = true
		}
		return found
	}

	applyPage := func(songs []Row, desc bool) (pageNew int, maxAddedMS int64, err error) {
		var changed []store.TrackRow
		l.mu.Lock()
		for _, s := range songs {
			t, why := s.Track, s.Skip
			if t.AddedMS > maxAddedMS {
				maxAddedMS = t.AddedMS
			}
			if t.FilePath == "" && s.FilePath != "" {
				t.FilePath = strings.TrimSpace(s.FilePath)
			}
			if why != "" {
				if key := skippedKey(s); key != "" {
					if seenSkipped == nil {
						seenSkipped = map[string]bool{}
					}
					if duplicate(seenSkipped, key, desc) {
						continue
					}
				}
				got++
				pageNew++
				l.seen++
				rep.skip(why, s.Name)
				continue
			}
			if duplicate(seen, t.Path, desc) {
				continue
			}
			got++
			pageNew++
			l.seen++
			if !desc && t.AddedMS > boundaryAdded {
				boundaryAdded = t.AddedMS
			}
			i, ok := roots[t.Root]
			if !ok {
				i = len(rep.Roots)
				roots[t.Root] = i
				rep.Roots = append(rep.Roots, RootReport{Name: t.Root, Samples: []string{}})
			}
			old := known[t.Path]
			t.ID = old.ID
			if t.Cover == "" && strings.HasPrefix(old.Cover, NetCover) {
				t.Cover = old.Cover // found online; the server has none
			}
			if len(files) > 0 && t.Cue == nil && files[t.FilePath].SongPath != "" {
				// A rescan without the sheet may assign a different GUID. Wait for
				// the complete listing before allocating an ID for this file.
				s.Track = t
				cueRows = append(cueRows, s)
				continue
			}
			if t.Cue != nil {
				t.Cue.Source.Scope = scope
				s.Track = t
				cueRows = append(cueRows, s)
				continue
			}
			if old.Favorite && !t.Favorite && meant[t.Path] {
				t.Favorite, hearts[t.Path] = true, false
			}
			rep.Roots[i].Tracks++
			if old.ID == 0 || old != t {
				changed = append(changed, t)
				if scope != "" {
					fresh = append(fresh, [2]string{t.Path, t.FilePath})
				}
				rep.Added++
			}
		}
		l.mu.Unlock()
		if len(changed) > 0 {
			if err := l.st.SaveTracks(ctx, id, changed, nil); err != nil {
				return pageNew, maxAddedMS, err
			}
		}
		return pageNew, maxAddedMS, nil
	}

	prev := ""
	hitLimit := false
	var pageErr error
	for page := 1; ; page++ {
		songs, n, err := srv.Rows(ctx, page, reqSize)
		if err != nil {
			if adaptive && reqSize > pageSize && ctx.Err() == nil && pager.canFallbackPageSize(page, err) {
				// Resume at the last full small page. If the server clamped to e.g. 300,
				// re-read the overlap without counting those rows twice toward total.
				page = raw / pageSize
				raw = page * pageSize
				reqSize = pageSize
				prev = ""
				continue
			}
			if adaptive && page > 1 && !unknown && raw > 0 && raw < total && pager.isPageLimitError(err) {
				hitLimit, pageErr = true, err
				break
			}
			return abort(err)
		}
		noteTotal(n, len(songs))
		if len(songs) > 0 && (unknown || adaptive) {
			sig := pageSig(songs)
			if sig == prev {
				if unknown {
					return abort(fmt.Errorf("%s翻页时给的总是同一页，这次没有删任何歌", srv.Name()))
				}
				hitLimit = raw < total
				break
			}
			prev = sig
		}
		raw += len(songs)
		if _, _, err := applyPage(songs, false); err != nil {
			return abort(err)
		}
		// When an adaptive server silently clamps page 1 below reqSize while more songs remain,
		// adopt its actual page size so page 2 starts right after page 1 without skipping or repeating.
		if adaptive && page == 1 && len(songs) > 0 && len(songs) < reqSize && (unknown || raw < total) {
			reqSize = len(songs)
		}
		if len(songs) == 0 {
			if adaptive && !unknown && raw > 0 && raw < total {
				hitLimit = true
			}
			break
		}
		// Without hitting a server page cap, reaching total by raw rows counts as complete
		// (matching previous behaviour when same-timestamp tracks shift across page boundaries).
		if !unknown && raw >= total {
			break
		}
		// A server that says nothing of its size may give fewer than asked on any page (some
		// bound a page below pageSize): only an empty page is its end. Adaptive servers also
		// keep paging past short pages until empty or raw >= total.
		if !adaptive && !unknown && len(songs) < reqSize {
			break
		}
	}

	// Only when forward paging hit a server ceiling (empty page, param error, or repeated page
	// with raw < total) do we backfill newest-first and judge completion by deduplicated count.
	if hitLimit && !unknown && raw > 0 && got < total {
		if tp, ok := srv.(tailPager); ok {
			descSize := reqSize
			descPrev := ""
			descZero, descRaw := 0, 0
			for page := 1; got < total; page++ {
				songs, n, supported, err := tp.rowsDesc(ctx, page, descSize)
				if !supported {
					break
				}
				if err != nil {
					if descSize > pageSize && ctx.Err() == nil && pager.canFallbackPageSize(page, err) {
						page = descRaw / pageSize
						descSize = pageSize
						descPrev = ""
						continue
					}
					if pager.isPageLimitError(err) {
						if pageErr == nil {
							pageErr = err
						}
						break
					}
					return abort(err)
				}
				noteTotal(n, len(songs))
				if len(songs) == 0 {
					break
				}
				if sig := pageSig(songs); sig != "" {
					if sig == descPrev {
						break
					}
					descPrev = sig
				}
				descRaw += len(songs)
				pageNew, pageMaxAdded, err := applyPage(songs, true)
				if err != nil {
					return abort(err)
				}
				if page == 1 && len(songs) < descSize && got < total {
					descSize = len(songs)
				}
				if got >= total {
					break
				}
				if pageNew == 0 {
					descZero++
					if (boundaryAdded > 0 && pageMaxAdded > 0 && pageMaxAdded < boundaryAdded) || descZero >= 5 {
						break
					}
				} else {
					descZero = 0
				}
			}
		}
	}

	if unknown && got == 0 && len(known) > 0 {
		return abort(fmt.Errorf("%s这次一首歌都没给，曲库里原有的 %d 首先不删", srv.Name(), len(known)))
	}
	incomplete := (!hitLimit && raw < total) || (hitLimit && got < total)
	if !unknown && incomplete {
		if got == 0 {
			return abort(fmt.Errorf("%s一共 %d 首，只读到 0 首；原有曲目先不删", srv.Name(), total))
		}
		if pageErr != nil {
			return abort(fmt.Errorf("%s一共 %d 首，只读到 %d 首（%w）；已读到的照常可用，原有曲目先不删", srv.Name(), total, got, pageErr))
		}
		return abort(fmt.Errorf("%s一共 %d 首，只读到 %d 首；已读到的照常可用，原有曲目先不删", srv.Name(), total, got))
	}
	if unknown {
		l.mu.Lock()
		rep.Total = got
		l.mu.Unlock()
	}
	// A completed scan may have displaced a song at a page boundary. Wait for a
	// second absence if the two passes never met, even with a stable total.
	uncertain := totalChanged || got == 0 || (!unknown && got != total) ||
		(!hitLimit && got != raw) || (hitLimit && !passesMet)
	var changes store.FeiniuCueChanges
	if uncertain && scope != "" {
		// A duplicate page can hide a single cut or the entire file, even twice.
		// Do not change the selected GUID or the eligibility of the remaining cuts.
		cueRows = slices.DeleteFunc(cueRows, func(r Row) bool { return r.Track.Cue == nil || !r.Track.Cue.Source.DTS })
		rejected, hearts = nil, nil
	} else if scope != "" {
		changes, err = l.resolveCueFiles(ctx, srv, cueRows, files, known, seen, fresh, hearts)
		if err != nil {
			return abort(err)
		}
	}
	if scope != "" && l.CueCache.Scope() != scope {
		return abort(feiniu.ErrNotLinked)
	}
	var changed []store.TrackRow
	var discarded []int64
	discard := func(p string) {
		if old, ok := known[p]; ok {
			discarded = append(discarded, old.ID)
			delete(known, p)
		}
	}
	for p := range changes.Drop {
		discard(p)
	}
	l.mu.Lock()
	for _, row := range cueRows {
		t := row.Track
		if raw := RemotePrefix + row.GUID; raw != t.Path {
			discard(raw)
		}
		if t.Path == "" {
			continue
		}
		if hearts[t.Path] && t.GUID != "" {
			t.Favorite = true
		}
		delete(hearts, t.Path)
		old := known[t.Path]
		t.ID = old.ID
		if t.Cue != nil && t.DurationMS <= 0 {
			if t.Cue.Source.DTS {
				rep.skip(dtsNoDuration, t.Title)
			} else {
				rep.skip(cueNoDuration, t.Title)
			}
			discard(t.Path)
			continue
		}
		if t.Cue != nil && old.ID != 0 && old.Cue == nil {
			// Never keep an original playable while its new cuts await verification.
			discard(t.Path)
			t.ID = 0
		}
		if t.Cue != nil {
			if old.Cue != nil && old.Cue.Source == t.Cue.Source && old.FilePath == t.FilePath && old.AddedMS == t.AddedMS && l.CueCache != nil && !l.CueCache.NeedsCheck(old.Cue) {
				t.Cue, t.Size, t.SampleRate, t.DurationMS = old.Cue, old.Size, old.SampleRate, old.DurationMS
			} else {
				if l.CueCache == nil {
					rep.skip(unavailableReason(t), t.Title)
					continue
				}
				if len(rejected) > 0 && old.ID == 0 {
					key := cueFingerprint(t)
					if reason := rejected[key]; reason != "" {
						delete(rejected, key)
						rep.skip(currentCueReason(reason), t.Title)
						continue
					}
				}
				work.part = rep
				work.tracks = append(work.tracks, t)
				rep.CuePending++
				continue
			}
		}
		rep.Roots[roots[t.Root]].Tracks++
		if old.ID == 0 || old != t {
			changed = append(changed, t)
			rep.Added++
		}
	}
	l.mu.Unlock()
	lit, err := l.st.TracksAt(ctx, slices.Collect(maps.Keys(hearts)))
	if err != nil {
		return abort(err)
	}
	for _, t := range lit {
		if _, listed := seen[t.Path]; listed && t.GUID != "" && t.Favorite != hearts[t.Path] {
			t.Favorite = hearts[t.Path]
			changed = append(changed, t)
			l.mu.Lock()
			rep.Added++
			l.mu.Unlock()
		}
	}
	if err := l.st.SaveFeiniuCues(ctx, id, scope, changes, changed, discarded); err != nil {
		return abort(err)
	}
	l.mu.Lock()
	for why, n := range rep.SkippedBy {
		l.log.Info("曲库　"+srv.Name()+"里这些歌没收进来", "原因", skipReason(why), "首数", n, "例如", strings.Join(rep.SkippedSome[why], "；"))
	}
	l.mu.Unlock()
	missing := make(map[int64]bool)
	var gone []int64
	for p, t := range known {
		if _, ok := seen[p]; ok {
			continue
		}
		if uncertain && scope != "" && (t.Cue != nil && !t.Cue.Source.DTS || files[t.FilePath].SongPath == p) {
			continue
		}
		if uncertain && !previous[t.ID] {
			missing[t.ID] = true
			continue
		}
		gone = append(gone, t.ID)
	}
	known, seen, seenSkipped = nil, nil, nil
	n := int64(len(discarded))
	for part := range slices.Chunk(gone, 500) {
		if err := l.st.DropTracks(ctx, part); err != nil {
			return err
		}
		n += int64(len(part))
	}
	gone = nil
	if err := l.st.UpdateCueRejections(ctx, nil, rejected); err != nil {
		return err
	}
	pending[prefix] = missing
	l.mu.Lock()
	rep.Removed = n
	same := rep.Added == 0 && n == 0 && len(changes.Files) == 0
	l.mu.Unlock()
	if same {
		return nil // the index in memory is this one
	}
	return l.Load(ctx)
}

// skipReasons says why a song of a server was left out, for the log; the page has its own words.
func skipReason(why string) string {
	if s := skipReasons[why]; s != "" {
		return s
	}
	return why
}

var skipReasons = map[string]string{"format": "格式不支持", "dts": "DTS 编码", "broken": "服务器没给出歌的信息"}

// skippedName is how a left-out song is shown: its file, else its title, with what 飞牛 says it is.
func skippedName(s feiniu.Song) string {
	if s.Cue && s.Title != "" {
		return s.Title
	}
	name := path.Base(s.Audio.Path)
	if s.Audio.Path == "" {
		name = s.Title
	}
	if f := strings.TrimSpace(s.Audio.Format + " " + s.Audio.Codec); f != "" {
		name += "（" + f + "）"
	}
	return name
}

// remoteRow converts a song; why says what kept it out ("" when it is in): see skipReasons.
// A song without a title is named after its file, as the music folder does.
func remoteRow(s feiniu.Song) (store.TrackRow, string) {
	dts := s.DTS()
	format := formats[strings.ToLower(path.Ext(s.Audio.Path))]
	if format == "" {
		format = formats["."+strings.ToLower(s.Audio.Format)]
	}
	if format == "" {
		format = formats["."+strings.ToLower(s.Audio.Container)]
	}
	title := strings.TrimSpace(s.Title)
	if title == "" && s.Audio.Path != "" {
		title = strings.TrimSpace(strings.TrimSuffix(path.Base(s.Audio.Path), path.Ext(s.Audio.Path)))
	}
	switch {
	case s.GUID == "" || title == "":
		return store.TrackRow{}, "broken"
	case !s.Cue && !dts && format == "":
		return store.TrackRow{}, "format"
	}
	var as []string
	for _, a := range s.Artists {
		if a.Name != "" {
			as = append(as, a.Name)
		}
	}
	t := store.TrackRow{Path: RemotePrefix + s.GUID, GUID: s.GUID, Root: libraryOf(s.Audio.Path), Size: s.Audio.Size, Title: title,
		Artist: strings.Join(as, "/"), Cover: s.CoverID, DurationMS: int64(s.Duration), Format: format,
		SampleRate: s.Audio.SampleRate, Bits: s.Audio.Bits, Tagged: strings.TrimSpace(s.Title) != "", Favorite: s.Favorite, AddedMS: s.Created * 1000,
		TrackNo: max(s.TrackNo, 0), DiscNo: max(s.DiscNo, 0), FilePath: strings.TrimSpace(s.Audio.Path)}
	if strings.EqualFold(s.Audio.Codec, "alac") {
		t.Format = "alac"
	}
	if s.Cue || dts {
		if t.Format == "" {
			t.Format = strings.ToLower(s.Audio.Format)
		}
		t.Cue = &media.Cue{Source: media.CueSource{DTS: dts && !s.Cue, Format: t.Format, Rate: t.SampleRate, Bits: t.Bits, Size: t.Size, DeclaredMS: t.DurationMS}}
		t.Format, t.Size, t.Bits, t.SampleRate = "mp3", 0, 0, 0
	}
	if s.Album != nil {
		t.Album, t.AlbumID = s.Album.Name, s.Album.GUID
		if t.Cover == "" {
			t.Cover = s.Album.CoverID
		}
	}
	return t, ""
}

// libraryOf names the shared folder a song lies in: "/vol1/1000/音乐/…" is 音乐.
func libraryOf(p string) string {
	f := strings.Split(strings.Trim(p, "/"), "/")
	if len(f) > 3 && strings.HasPrefix(f[0], "vol") {
		return f[2]
	}
	return "飞牛音乐"
}
