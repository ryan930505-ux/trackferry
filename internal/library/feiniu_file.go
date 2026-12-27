package library

import (
	"cmp"
	"context"
	"crypto/sha256"
	"errors"
	"fmt"
	"maps"
	"path"
	"slices"
	"strings"
	"time"

	"trackferry/internal/audio"
	"trackferry/internal/store"
)

type cueHeaderReader interface {
	CueHeader(context.Context, string, string, int64) (audio.Meta, error)
}

type cueKind int

const (
	cueWhole    cueKind = iota // an album, or not readable yet: its cuts are verified one by one
	cueSingle                  // one song under a leftover sheet
	cueUnproven                // a single only if it proves to be the cut of unknown length
	cueHeld                    // recovered earlier, and the NAS could not be read this time
)

// cueGroup is everything one listing says of one file under a sheet.
type cueGroup struct {
	path      string
	rows      []*Row
	old, file store.FeiniuCueFile
	kind      cueKind
	song      *store.TrackRow  // the whole file as one song
	identity  string           // scoped file path, independent of the listed GUIDs
	prior     []store.TrackRow // indexed cuts absent from the new listing
	match     []int            // cut -> index into the songs of its directory
}

// cueFile tells a leftover sheet from an album. The listed lengths must overrun
// the file by far (a real album is at most a little short, and each length may
// have been rounded to a second), and the file must be about as long as one cut.
func cueFile(ctx context.Context, reader cueHeaderReader, group []*Row, old store.FeiniuCueFile) (store.FeiniuCueFile, cueKind) {
	none := store.FeiniuCueFile{}
	if len(group) < 2 || reader == nil || group[0].Track.Cue == nil {
		return none, cueWhole
	}
	slices.SortFunc(group, func(a, b *Row) int {
		return cmp.Or(cmp.Compare(a.Track.TrackNo, b.Track.TrackNo), strings.Compare(a.GUID, b.GUID))
	})
	src := group[0].Track.Cue.Source
	var listed, tolerance, longest int64
	unknown := false
	for i, row := range group {
		if row.Track.Cue == nil || row.cueKey == "" || src.Size <= 0 || row.Track.Cue.Source.Size != src.Size || i > 0 && row.Track.TrackNo == group[i-1].Track.TrackNo {
			return none, cueWhole
		}
		ms := row.Track.DurationMS
		if ms <= 0 {
			unknown = true
			continue
		}
		listed += ms
		tolerance += 500
		longest = max(longest, ms)
	}
	if listed == 0 {
		return none, cueWhole
	}
	// The MP3 reader can only estimate the length of some variable-rate files.
	switch src.Format {
	case "flac", "wav", "m4a", "mp4", "alac":
	default:
		return none, cueWhole
	}
	probe := group[0]
	for _, r := range group {
		if r.GUID == old.Single {
			probe = r
			break
		}
	}
	file := store.FeiniuCueFile{Key: probe.cueKey, Meta: old.Meta, WAVChecked: src.Format == "wav"}
	if file.Key != old.Key || file.WAVChecked != old.WAVChecked {
		m, err := reader.CueHeader(ctx, probe.GUID, src.Format, src.Size)
		switch {
		case errors.Is(err, audio.ErrRemoteRead) && old.Single != "":
			return old, cueHeld
		case errors.Is(err, audio.ErrRemoteRead) && old.Key != "":
			return old, cueWhole
		case err != nil:
			return none, cueWhole
		}
		file.Meta = m
	}
	ms := file.Meta.Duration.Milliseconds()
	switch {
	case ms+max(tolerance, ms/20) >= listed:
		return file, cueWhole
	case ms <= longest+cueLengthGap:
		return file, cueSingle
	case !unknown:
		return file, cueWhole
	case ms <= longest*5/4:
		// The last cut has no length and may be the longest one.
		return file, cueSingle
	}
	return file, cueUnproven
}

func originalSong(t store.TrackRow, m audio.Meta, neighbours []*store.TrackRow) store.TrackRow {
	src := t.Cue.Source
	t.Cue = nil
	t.Format, t.Size, t.SampleRate, t.Bits = src.Format, src.Size, cmp.Or(m.SampleRate, src.Rate), cmp.Or(m.Bits, src.Bits)
	if t.Format == "mp4" {
		t.Format = "m4a"
	}
	t.DurationMS = m.Duration.Round(time.Millisecond).Milliseconds()
	title, artist := audio.FromName(t.FilePath)
	t.Title, t.Artist, t.Album = cmp.Or(m.Title, title, path.Base(t.FilePath)), cmp.Or(m.Artist, artist), m.Album
	t.Tagged, t.TrackNo, t.DiscNo = m.Title != "", m.TrackNo, m.DiscNo
	// The sheet's album is not the file's. Join a real one only when its name
	// has a single ID in this directory.
	t.AlbumID = ""
	if m.Album != "" {
		ids := map[string]bool{}
		for _, n := range neighbours {
			if n.Album == m.Album && n.AlbumID != "" {
				ids[n.AlbumID] = true
			}
		}
		if len(ids) == 1 {
			for id := range ids {
				t.AlbumID = id
			}
		}
	}
	return t
}

func cueTracks(group []*Row) []store.FeiniuCueTrack {
	var out []store.FeiniuCueTrack
	for _, r := range group {
		t := store.FeiniuCueTrack{GUID: r.GUID, DurationMS: r.Track.DurationMS, TrackNo: r.Track.TrackNo, DiscNo: r.Track.DiscNo}
		if r.Track.Tagged {
			t.Title = r.Track.Title // otherwise the name of the file, which says nothing of the cut
		}
		out = append(out, t)
	}
	return out
}

// resolveCueFiles recovers single songs from leftover sheets, and finds the real
// file of every cut. Discarded cuts have counted towards pagination already;
// their rejection keys are left for the normal end-of-scan cleanup. The song of a
// cut that is a favourite is marked in hearts.
func (l *Library) resolveCueFiles(ctx context.Context, srv Server, rows []Row, files map[string]store.FeiniuCueFile, known map[string]store.TrackRow, seen map[string]bool, fresh [][2]string, hearts map[string]bool) (store.FeiniuCueChanges, error) {
	change := store.FeiniuCueChanges{Files: map[string]store.FeiniuCueFile{}, Moves: map[string]string{}, Refs: map[string]store.FeiniuCueRef{}, Drop: map[string]bool{}}
	f, _ := srv.(Feiniu)
	reader, _ := f.FeiniuAPI.(cueHeaderReader)
	byPath := map[string]*cueGroup{}
	loved := map[string]bool{}
	for i := range rows {
		loved[rows[i].GUID] = rows[i].Track.Cue != nil && rows[i].Track.Favorite
		p := rows[i].Track.FilePath
		if p == "" {
			continue
		}
		if byPath[p] == nil {
			byPath[p] = &cueGroup{path: p, old: files[p]}
		}
		byPath[p].rows = append(byPath[p].rows, &rows[i])
	}
	groups := make([]*cueGroup, 0, len(byPath))
	dirs := map[string][]*store.TrackRow{}
	for _, p := range slices.Sorted(maps.Keys(byPath)) {
		g := byPath[p]
		groups = append(groups, g)
		if g.file, g.kind = cueFile(ctx, reader, g.rows, g.old); g.kind != cueWhole {
			dirs[path.Dir(p)] = nil
		}
	}
	if len(dirs) > 0 {
		if err := l.cueNeighbours(ctx, dirs, byPath, known, seen, fresh); err != nil {
			return change, err
		}
	}
	// Every recovered file is itself a candidate for the cuts of the others.
	real := maps.Clone(dirs)
	for _, g := range groups {
		dir := path.Dir(g.path)
		switch g.kind {
		case cueHeld:
			if t := known[g.old.SongPath]; t.ID != 0 && t.FilePath == g.path {
				g.song = &t
				dirs[dir] = append(slices.Clip(dirs[dir]), g.song)
			}
		case cueSingle, cueUnproven:
			t := originalSong(g.rows[0].Track, g.file.Meta, real[dir])
			g.song = &t
			if g.kind == cueSingle {
				dirs[dir] = append(slices.Clip(dirs[dir]), g.song)
			}
		}
	}
	for _, g := range groups {
		if g.kind != cueUnproven {
			continue
		}
		dir := path.Dir(g.path)
		tracks, songs := cueTracks(g.rows), append(slices.Clip(dirs[dir]), g.song)
		g.kind = cueWhole
		if i := slices.Index(matchCue(tracks, songs), len(songs)-1); i >= 0 && tracks[i].DurationMS <= 0 {
			g.kind, dirs[dir] = cueSingle, songs
		}
	}
	for _, g := range groups {
		if g.kind == cueSingle {
			recoverSingle(g, dirs[path.Dir(g.path)], real[path.Dir(g.path)])
		} else if g.kind == cueHeld {
			// Keep the record, the song and its number until the header can be read.
			for _, r := range g.rows {
				if g.song != nil && r.GUID == g.old.Single {
					r.Track = *g.song
				} else {
					r.Track.Path = ""
				}
			}
			if g.song != nil {
				seen[g.song.Path] = true
			}
		}
	}
	// Only now does every song have its final path.
	for _, g := range groups {
		delete(files, g.path)
		tracks := g.file.Tracks
		if g.kind == cueHeld {
			tracks = g.old.Tracks
		} else {
			g.references(&change, dirs[path.Dir(g.path)], known, seen)
		}
		for _, cut := range tracks {
			if loved[cut.GUID] {
				hearts[cut.Target] = true
			}
		}
	}
	for p, file := range files {
		if file.SongPath == "" {
			change.Files[p] = store.FeiniuCueFile{}
		}
	}
	return change, nil
}

// cueNeighbours gathers the plain files beside the leftover sheets. Rows saved by
// this scan are read back by their paths; the rest are still in memory.
func (l *Library) cueNeighbours(ctx context.Context, dirs map[string][]*store.TrackRow, groups map[string]*cueGroup, known map[string]store.TrackRow, seen map[string]bool, fresh [][2]string) error {
	add := func(t store.TrackRow) {
		dir := path.Dir(t.FilePath)
		if _, ok := dirs[dir]; ok && t.Cue == nil && t.FilePath != "" {
			dirs[dir] = append(dirs[dir], &t)
		}
	}
	changed := map[string]bool{}
	for _, f := range fresh {
		if _, ok := dirs[path.Dir(f[1])]; ok && f[1] != "" {
			changed[f[0]] = true
		}
	}
	saved, err := l.st.TracksAt(ctx, slices.Collect(maps.Keys(changed)))
	if err != nil {
		return err
	}
	for _, t := range saved {
		add(t)
	}
	for p, t := range known {
		_, listed := seen[p]
		g := groups[t.FilePath]
		if g == nil && listed && !changed[p] {
			add(t)
		}
		// A plain song can acquire a sheet and change GUID in the same scan.
		// In 1.32 all indexed virtual cuts, unlike a plain song, had Cue set.
		if g == nil || g.old.SongPath != "" {
			continue
		}
		if t.Cue != nil {
			if !listed && !t.Cue.Source.DTS {
				g.prior = append(g.prior, t)
			}
		} else if !listed || slices.ContainsFunc(g.rows, func(r *Row) bool { return r.GUID == t.GUID }) {
			g.old.SongPath, g.old.SongID = p, t.ID
		}
	}
	for _, g := range groups {
		for _, r := range g.rows {
			add(r.Track) // the sheet is gone, and the plain file has yet to be saved
		}
	}
	for _, songs := range dirs {
		slices.SortFunc(songs, func(a, b *store.TrackRow) int { return strings.Compare(a.Path, b.Path) })
	}
	return nil
}

// A file and an unresolved cut each have their own local name. Neither name
// can become a Feiniu song when the server recycles a GUID.
const missingCutPrefix = RemotePrefix + "cut:"

func feiniuFilePath(scope, file string) string {
	return fmt.Sprintf("%s%x", store.FeiniuFilePrefix, sha256.Sum256([]byte(scope+"\x00"+file)))
}

func cutPath(file string, t store.FeiniuCueTrack) string {
	key := fmt.Sprintf("%s\x00%d/%d/%d/%s", file, t.DiscNo, t.TrackNo, t.DurationMS, t.Title)
	return fmt.Sprintf("%s%x", missingCutPrefix, sha256.Sum256([]byte(key)))
}

func recoverSingle(g *cueGroup, songs, real []*store.TrackRow) {
	tracks := cueTracks(g.rows)
	g.match = matchCue(tracks, songs)
	i := slices.Index(g.match, slices.Index(songs, g.song))
	chosen := g.rows[max(i, 0)]
	*g.song = originalSong(chosen.Track, g.file.Meta, real)
	g.identity = feiniuFilePath(chosen.Track.Cue.Source.Scope, g.path)
	if i < 0 {
		g.song.Path = g.identity
		g.song.StreamGUID, g.song.GUID, g.song.Favorite = chosen.GUID, "", false
	}
	g.file.Single, g.file.Key, g.file.Tracks = chosen.GUID, chosen.cueKey, tracks
	for _, r := range g.rows {
		r.Track.Path = ""
	}
	chosen.Track = *g.song
}

func (g *cueGroup) references(change *store.FeiniuCueChanges, songs []*store.TrackRow, known map[string]store.TrackRow, seen map[string]bool) {
	old, file := g.old, g.file
	to := g.song
	if g.kind != cueSingle {
		to = nil
		if len(g.rows) == 1 && g.rows[0].Track.Cue == nil {
			to = &g.rows[0].Track    // no stream exception while the sheet is gone
			file.Tracks = old.Tracks // a missing cut can still return with its old number
		}
	}
	if to != nil {
		prev := old.SongPath
		file.SongPath, file.SongID = to.Path, old.SongID
		seen[to.Path] = true
		to.ID = known[to.Path].ID
		if prev != "" && prev != to.Path {
			if known[prev].FilePath == g.path {
				change.Moves[prev] = to.Path
				delete(known, prev)
			}
			change.Refs[prev] = store.FeiniuCueRef{ID: old.SongID, Target: *to}
			if to.ID != 0 { // the new GUID may have arrived via a recent import
				change.Drop[to.Path] = true
				change.Refs[to.Path] = store.FeiniuCueRef{ID: to.ID, Target: *to}
			}
		}
	}
	// Persist the match itself. A neighbour can appear later without changing
	// the sheet or the file header. Keep an unresolved cut's old numeric ID too.
	type priorCut struct {
		path string
		id   int64
	}
	priorCuts := map[string]priorCut{}
	for _, prior := range old.Tracks {
		if prior.MissingID != 0 {
			priorCuts[prior.Target] = priorCut{id: prior.MissingID}
		}
	}
	// Feiniu may have renumbered the cuts before the first upgrade scan.
	// Compare the declared length, not the duration of the verified MP3.
	if g.kind == cueSingle {
		for _, t := range g.prior {
			cut := store.FeiniuCueTrack{DiscNo: t.DiscNo, TrackNo: t.TrackNo, DurationMS: t.Cue.Source.DeclaredMS}
			if t.Tagged {
				cut.Title = t.Title
			}
			missing := cutPath(g.identity, cut)
			priorCuts[missing] = priorCut{path: t.Path, id: t.ID}
			change.Refs[t.Path] = store.FeiniuCueRef{Target: store.TrackRow{Path: missing}}
			change.Drop[t.Path] = true
		}
	}
	for i, j := range g.match {
		track := &file.Tracks[i]
		missing := cutPath(g.identity, *track)
		prior := priorCuts[missing]
		from := RemotePrefix + track.GUID
		target := store.TrackRow{Path: missing}
		if j >= 0 {
			target = *songs[j]
		}
		track.Target = target.Path
		if j < 0 {
			track.MissingID = cmp.Or(prior.id, known[from].ID)
		}
		if i < len(old.Tracks) && old.Tracks[i] == *track && old.Key == file.Key {
			continue
		}
		if from != old.SongPath {
			change.Refs[from] = store.FeiniuCueRef{ID: known[from].ID, Target: target}
		}
		if j >= 0 {
			change.Refs[missing] = store.FeiniuCueRef{ID: prior.id, Target: target}
			if prior.path != "" {
				change.Refs[prior.path] = store.FeiniuCueRef{Target: target}
			}
		}
	}
	if to != nil && to.ID == 0 || file.Key != old.Key || file.WAVChecked != old.WAVChecked ||
		file.Single != old.Single || file.SongPath != old.SongPath || !slices.Equal(file.Tracks, old.Tracks) {
		change.Files[g.path] = file
	}
}

type feiniuCues struct {
	scope   string
	singles map[string]string // stream GUID -> verified file key
	refs    map[string]string // cut -> song or missing entry
}

func feiniuSingles(rows []store.TrackRow, files map[string]store.FeiniuCueFile) (singles, refs map[string]string) {
	if len(files) == 0 {
		return nil, nil
	}
	singles, refs = map[string]string{}, map[string]string{}
	for i := range rows {
		t := &rows[i]
		file := files[t.FilePath]
		if t.Cue != nil || file.Single == "" || file.Single != t.AudioGUID() || !strings.HasPrefix(t.Path, RemotePrefix) ||
			file.Meta.Duration.Round(time.Millisecond).Milliseconds() != t.DurationMS {
			continue
		}
		// A duration alone does not prove that a WAV contains readable PCM.
		if t.Format == "wav" && !file.WAVChecked {
			refs[t.Path] = ""
			for _, cut := range file.Tracks {
				refs[RemotePrefix+cut.GUID] = ""
			}
			continue
		}
		singles[file.Single] = file.Key
		refs[t.Path] = t.Path
		for _, cut := range file.Tracks {
			refs[RemotePrefix+cut.GUID] = cut.Target
		}
	}
	return singles, refs
}

func (l *Library) IsFeiniuSingle(guid, key string) bool {
	x := l.index()
	k := x.feiniu.singles[guid]
	return k != "" && (key == "" || key == k) && l.CueCache != nil && l.CueCache.Scope() == x.feiniu.scope
}

func (l *Library) OriginalOnly(rel string) bool {
	t, _ := l.cueAt(rel)
	return t.Remote() && l.IsFeiniuSingle(t.AudioGUID(), "")
}

// FeiniuCuts are the other GUIDs a song can have in Feiniu favourites: the
// leftover cuts that mean it.
func (l *Library) FeiniuCuts(p string) []string {
	var guids []string
	for cut, target := range l.index().feiniu.refs {
		if target == p && cut != p {
			guids = append(guids, strings.TrimPrefix(cut, RemotePrefix))
		}
	}
	return guids
}

// FeiniuListRef resolves a cut the same way in local and server lists.
func (l *Library) FeiniuListRef(p string) (string, bool) {
	if !strings.HasPrefix(p, RemotePrefix) {
		return p, false
	}
	if strings.HasPrefix(p, missingCutPrefix) {
		return "", true
	}
	if target, ok := l.index().feiniu.refs[p]; ok {
		return target, true
	}
	return p, false
}
