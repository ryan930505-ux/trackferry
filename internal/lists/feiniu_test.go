package lists

import (
	"context"
	"errors"
	"slices"
	"strconv"
	"strings"
	"testing"
	"time"

	"trackferry/internal/audio"
	"trackferry/internal/feiniu"
	"trackferry/internal/library"
	"trackferry/internal/store"
)

type fileCache struct{ library.CueCache }

func (fileCache) Scope() string { return "fixture" }

// sheetFeiniu has the first cut of a leftover sheet as its only favourite.
type sheetFeiniu struct {
	playlistLibrary
	written []string
}

func (*sheetFeiniu) Prefix() string { return library.RemotePrefix }
func (f *sheetFeiniu) Favorites(context.Context) ([]library.RemoteSong, error) {
	if slices.Contains(f.written, "g1") {
		return nil, nil
	}
	return []library.RemoteSong{{GUID: "g1", Title: "小径"}}, nil
}
func (f *sheetFeiniu) Favorite(_ context.Context, guid string, _ bool) error {
	f.written = append(f.written, guid)
	return nil
}
func (f *sheetFeiniu) PutInPlaylist(_ context.Context, _, guid string, _ bool) (bool, error) {
	f.written = append(f.written, guid)
	return true, nil
}

// A recovered song that is none of the cuts streams by the GUID of the first.
// Here it can be collected; in Feiniu that would collect the first cut.
func TestFeiniuFileGUID(t *testing.T) {
	ctx := t.Context()
	s := service(t, nil)
	srv := &sheetFeiniu{playlistLibrary: playlistLibrary{kind: library.KindFeiniu}}
	s.Lib.Servers, s.Lib.CueCache = []library.Server{srv}, fileCache{}
	must := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}
	must(s.St.SetSetting(ctx, library.SettingOrder, library.KindFeiniu))
	rows := []store.TrackRow{
		{Path: "fn:file:autumn", StreamGUID: "g1", Title: "月落", Tagged: true, Format: "flac", FilePath: "霜桥/月落.flac", DurationMS: 310000},
		{Path: "fn:g41", GUID: "g41", Title: "小径", Tagged: true, Format: "flac", FilePath: "霜桥/小径.flac", DurationMS: 200000, Favorite: true},
	}
	file := store.FeiniuCueFile{Key: "header", Single: "g1", Meta: audio.Meta{Duration: 310 * time.Second},
		Tracks: []store.FeiniuCueTrack{{GUID: "g1", Target: "fn:g41", Title: "小径", DurationMS: 200000}, {GUID: "g2", Title: "白桦", DurationMS: 240000}}}
	must(s.St.SaveFeiniuCues(ctx, 1, "fixture", store.FeiniuCueChanges{Files: map[string]store.FeiniuCueFile{rows[0].FilePath: file}}, rows, nil))
	must(s.Lib.Load(ctx))
	song, ok := s.Lib.ByPath(rows[0].Path)
	if !ok || song.GUID != "" || song.StreamGUID != "g1" {
		t.Fatal(song)
	}
	if _, err := s.Lib.SetFavorite(ctx, song.ID, true); err != library.ErrNotRemote {
		t.Fatal(err)
	}
	if _, err := s.Remove(ctx, library.KindFeiniu+"~same", "lib:"+song.Path, song.Title, song.Artist); err != library.ErrNotRemote {
		t.Fatal(err)
	}
	_, err := s.WriteFavorites(ctx, Song{Track: song.ID}, true, nil)
	must(err)
	pl, err := s.CreateLocal(ctx, "散步")
	must(err)
	_, err = s.Put(ctx, pl.ID, Song{Track: song.ID}, true)
	must(err)
	if _, err := s.Put(ctx, library.KindFeiniu+"~same", Song{Track: song.ID}, true); err == nil {
		t.Error("the first cut went into a Feiniu playlist")
	}
	if len(srv.written) != 0 {
		t.Error("written to Feiniu as", srv.written)
	}
	_, items, err := s.Playlist(ctx, pl.ID)
	must(err)
	if len(items) != 1 || items[0].Track == nil || items[0].Track.Title != "月落" {
		t.Errorf("playlist %+v", items)
	}
	fav, err := s.Favorites(ctx)
	must(err)
	if len(fav) != 2 || fav[0].Track == nil || fav[0].Track.Title != "月落" || fav[1].Track == nil || fav[1].Track.Title != "小径" {
		t.Errorf("favourites %+v", fav)
	}
	if loc := s.FavoriteLocations(ctx, Song{Track: fav[1].Track.ID}); len(loc) != 1 || loc[0].ID != library.KindFeiniu {
		t.Fatal(loc)
	}
	// Only the user removing the real first song from Feiniu may remove its old entry.
	results, err := s.WriteFavorites(ctx, Song{Track: fav[1].Track.ID}, false, []string{library.KindFeiniu})
	must(err)
	if len(results) != 1 || results[0].Status != "changed" || !slices.Equal(srv.written, []string{"g41", "g1"}) {
		t.Fatal(results, srv.written)
	}
	fav, err = s.Favorites(ctx)
	must(err)
	if len(fav) != 1 || fav[0].Track == nil || fav[0].Track.ID != song.ID {
		t.Fatal(fav)
	}
}

type copyFileFeiniu struct {
	playlistLibrary
}

func (copyFileFeiniu) Prefix() string { return library.RemotePrefix }

func (copyFileFeiniu) Favorites(context.Context) ([]library.RemoteSong, error) {
	return []library.RemoteSong{{GUID: "g1", Title: "松林"}}, nil
}

func (copyFileFeiniu) PlaylistSongs(context.Context, string) ([]library.RemoteSong, error) {
	return []library.RemoteSong{{GUID: "g1", Title: "松林"}}, nil
}

func TestCopyFromServerDoesNotHijackMissingFileCut(t *testing.T) {
	ctx := t.Context()
	s := service(t, nil)
	srv := copyFileFeiniu{playlistLibrary: playlistLibrary{kind: library.KindFeiniu}}
	s.Lib.Servers, s.Lib.CueCache = []library.Server{srv}, fileCache{}
	if err := s.St.SetSetting(ctx, library.SettingOrder, library.KindFeiniu); err != nil {
		t.Fatal(err)
	}
	rows := []store.TrackRow{
		{Path: "fn:file:autumn", StreamGUID: "g1", Title: "秋水", Tagged: true, Format: "flac", FilePath: "雾谷/秋水.flac", DurationMS: 210000},
	}
	file := store.FeiniuCueFile{
		Key:    "header",
		Single: "g1",
		Meta:   audio.Meta{Duration: 210 * time.Second},
		Tracks: []store.FeiniuCueTrack{
			{GUID: "g1", Target: "fn:cut:pine", Title: "松林", DurationMS: 200000},
			{GUID: "g2", Title: "薄雾", DurationMS: 220000},
		},
	}
	if err := s.St.SaveFeiniuCues(ctx, 1, "fixture", store.FeiniuCueChanges{
		Files: map[string]store.FeiniuCueFile{rows[0].FilePath: file},
	}, rows, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	if _, err := s.CopyFromServer(ctx); err != nil {
		t.Fatal(err)
	}
	fav, _, err := s.FavoritesView(ctx, HomeLocal)
	if err != nil || len(fav) != 1 {
		t.Fatalf("local favorites=%+v err=%v", fav, err)
	}
	if fav[0].State != StateMissing || fav[0].Track != nil || fav[0].Title != "松林" {
		t.Fatalf("missing cut became borrower in local favorites: %+v", fav[0])
	}
	pls, err := s.BrowsePlaylists(ctx, HomeLocal)
	if err != nil || len(pls) != 1 {
		t.Fatalf("local playlists=%+v err=%v", pls, err)
	}
	_, items, err := s.Playlist(ctx, pls[0].ID)
	if err != nil || len(items) != 1 {
		t.Fatalf("playlist items=%+v err=%v", items, err)
	}
	if items[0].State != StateMissing || items[0].Track != nil || items[0].Title != "松林" {
		t.Fatalf("missing cut became borrower in local playlist: %+v", items[0])
	}
}

func TestFeiniuFilePlaylistFallsBackAfterMove(t *testing.T) {
	ctx := t.Context()
	s := service(t, nil)
	srv := &sheetFeiniu{playlistLibrary: playlistLibrary{kind: library.KindFeiniu}}
	s.Lib.Servers, s.Lib.CueCache = []library.Server{srv}, fileCache{}
	must := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}
	must(s.St.SetSetting(ctx, library.SettingOrder, library.KindFeiniu))

	orig := store.TrackRow{
		Path:       "fn:file:hanlu",
		StreamGUID: "g1",
		Title:      "寒露",
		Artist:     "青岚",
		Tagged:     true,
		Format:     "flac",
		FilePath:   "溪谷/寒露.flac",
		DurationMS: 210000,
	}
	unverifiedWAV := store.TrackRow{
		Path:       "fn:file:unverified",
		StreamGUID: "g3",
		Title:      "霜降",
		Artist:     "青岚",
		Tagged:     true,
		Format:     "wav",
		FilePath:   "溪谷/霜降.wav",
		DurationMS: 205000,
	}
	files := map[string]store.FeiniuCueFile{
		orig.FilePath: {
			Key:      "hdr-hanlu",
			Single:   "g1",
			SongPath: orig.Path,
			Meta:     audio.Meta{Duration: 210 * time.Second},
			Tracks: []store.FeiniuCueTrack{
				{GUID: "g1", Target: "fn:cut:bailu", Title: "白露", DurationMS: 200000, TrackNo: 1},
				{GUID: "g2", Target: "fn:cut:shuangjiang", Title: "谷雨", DurationMS: 240000, TrackNo: 2},
			},
		},
		unverifiedWAV.FilePath: {
			Key:      "hdr-wav",
			Single:   "g3",
			SongPath: unverifiedWAV.Path,
			Meta:     audio.Meta{Duration: 205 * time.Second},
			Tracks: []store.FeiniuCueTrack{
				{GUID: "g3", Target: "fn:cut:wav1", Title: "霜降", DurationMS: 205000, TrackNo: 1},
			},
		},
	}
	must(s.St.SaveFeiniuCues(ctx, 1, "fixture", store.FeiniuCueChanges{Files: files}, []store.TrackRow{orig, unverifiedWAV}, nil))
	must(s.Lib.Load(ctx))

	before, ok := s.Lib.ByPath(orig.Path)
	if !ok {
		t.Fatal("missing recovered track")
	}
	pl, err := s.CreateLocal(ctx, "秋夜")
	must(err)
	if _, err := s.Put(ctx, pl.ID, Song{Track: before.ID}, true); err != nil {
		t.Fatal(err)
	}
	// 同一歌单里放一条 fn:cut: 缺歌占位和一条未通过 WAV 校验的条目，均不得因 Locate 猜歌。
	plID, err := strconv.ParseInt(strings.TrimPrefix(pl.ID, "local:"), 10, 64)
	must(err)
	if _, err := s.St.AddListItems(ctx, plID, []store.ListItem{
		{Ref: "lib:fn:cut:bailu", Title: "白露", Artist: "青岚", DurationMS: 200000},
		{Ref: "lib:" + unverifiedWAV.Path, Title: "霜降", Artist: "青岚", DurationMS: 205000},
		{Ref: "lib:fn:file:concert", Title: "寒露", Artist: "青岚", DurationMS: 310000},
	}); err != nil {
		t.Fatal(err)
	}

	// 寒露移走改名后变为 fn:g99；另在库里放同名“白露”“霜降”验证缺歌和证据不足仍不猜歌。
	moved := []store.TrackRow{
		{Path: "fn:g99", GUID: "g99", Title: "寒露", Artist: "青岚", Tagged: true, Format: "flac", FilePath: "归档/寒露.flac", DurationMS: 210000},
		{Path: "fn:g98", GUID: "g98", Title: "白露", Artist: "青岚", Tagged: true, Format: "flac", FilePath: "别处/白露.flac", DurationMS: 200000},
		{Path: "fn:g97", GUID: "g97", Title: "霜降", Artist: "青岚", Tagged: true, Format: "flac", FilePath: "别处/霜降.flac", DurationMS: 205000},
	}
	must(s.St.DropTracks(ctx, []int64{before.ID}))
	must(s.St.SaveTracks(ctx, 2, moved, nil))
	must(s.Lib.Load(ctx))

	_, items, err := s.Playlist(ctx, pl.ID)
	must(err)
	if len(items) != 4 {
		t.Fatalf("unexpected items: %+v", items)
	}
	if items[0].State != StateLibrary || items[0].Track == nil || items[0].Track.Path != "fn:g99" {
		t.Fatalf("moved fn:file: track did not fall back to Locate: %+v", items[0])
	}
	if items[1].State != StateMissing || items[1].Track != nil {
		t.Fatalf("fn:cut: missing placeholder guessed a track: %+v", items[1])
	}
	if items[2].State != StateMissing || items[2].Track != nil {
		t.Fatalf("unverified WAV in index guessed a track: %+v", items[2])
	}
	if items[3].State != StateMissing || items[3].Track != nil {
		t.Fatalf("a recording of another length took the place: %+v", items[3])
	}
}

type favoriteFeiniu struct {
	playlistLibrary
	remote  []library.RemoteSong
	deleted []string
	refuse  string
	broken  bool
	reading func() // runs once, while the favourites are read
}

func (*favoriteFeiniu) Prefix() string { return library.RemotePrefix }
func (f *favoriteFeiniu) Favorites(context.Context) ([]library.RemoteSong, error) {
	if f.reading != nil {
		f.reading()
		f.reading = nil
	}
	if f.broken {
		return nil, errors.New("list unavailable")
	}
	return f.remote, nil
}
func (f *favoriteFeiniu) Favorite(_ context.Context, guid string, _ bool) error {
	f.deleted = append(f.deleted, guid)
	if guid == f.refuse {
		return errors.New("refused")
	}
	return nil
}

func TestFeiniuUnfavorite(t *testing.T) {
	full := slices.Repeat([]library.RemoteSong{{GUID: "other"}}, feiniu.ListMax)
	for _, tc := range []struct {
		name, refuse  string
		remote        []library.RemoteSong
		broken, plain bool // plain: a song without cuts, not known as a favourite
		remap, failed bool
		deleted       string
	}{
		{name: "only the cut", remote: []library.RemoteSong{{GUID: "g1"}, {GUID: "g1"}, {GUID: "other"}}, refuse: "g41", deleted: "g1 g41"},
		{name: "not listed yet", remote: []library.RemoteSong{{GUID: "other"}}, deleted: "g41"},
		{name: "list cut off", remote: full, deleted: "g1 g41"},
		{name: "refused and list cut off", remote: full, refuse: "g41", failed: true, deleted: "g1 g41"},
		{name: "refused, unknown and list cut off", remote: full, plain: true, refuse: "g42", failed: true, deleted: "g42"},
		{name: "list unavailable", broken: true, failed: true, deleted: "g41"},
		{name: "cut now means another song", remote: []library.RemoteSong{{GUID: "g1"}, {GUID: "g41"}}, remap: true, deleted: "g41"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			ctx := t.Context()
			s := service(t, nil)
			srv := &favoriteFeiniu{playlistLibrary: playlistLibrary{kind: library.KindFeiniu}, remote: tc.remote, refuse: tc.refuse, broken: tc.broken}
			s.Lib.Servers, s.Lib.CueCache = []library.Server{srv}, fileCache{}
			must := func(err error) {
				t.Helper()
				if err != nil {
					t.Fatal(err)
				}
			}
			must(s.St.SetSetting(ctx, library.SettingOrder, library.KindFeiniu))
			rows := []store.TrackRow{
				{Path: "fn:file:hanlu", StreamGUID: "g1", Title: "寒露", Artist: "青岚", Tagged: true, Format: "flac", FilePath: "溪谷/寒露.flac", DurationMS: 210000},
				{Path: "fn:g41", GUID: "g41", Title: "白露", Artist: "青岚", Tagged: true, Format: "flac", FilePath: "溪谷/白露.flac", DurationMS: 200000, Favorite: true},
				{Path: "fn:g42", GUID: "g42", Title: "远山", Artist: "青岚", Tagged: true, Format: "flac", FilePath: "溪谷/远山.flac", DurationMS: 220000},
			}
			save := func(target string, rows []store.TrackRow) {
				file := store.FeiniuCueFile{Key: "header", Single: "g1", SongPath: "fn:file:hanlu", Meta: audio.Meta{Duration: 210 * time.Second},
					Tracks: []store.FeiniuCueTrack{{GUID: "g1", Target: target, DurationMS: 200000}, {GUID: "g2", Target: "fn:cut:shuangjiang", DurationMS: 240000}}}
				must(s.St.SaveFeiniuCues(ctx, 1, "fixture", store.FeiniuCueChanges{Files: map[string]store.FeiniuCueFile{"溪谷/寒露.flac": file}}, rows, nil))
				must(s.Lib.Load(ctx))
			}
			save("fn:g41", rows)
			if tc.remap {
				srv.reading = func() { save("fn:g42", nil) }
			}
			path := "fn:g41"
			if tc.plain {
				path = "fn:g42"
			}
			song, _ := s.Lib.ByPath(path)
			results, err := s.WriteFavorites(ctx, Song{Track: song.ID}, false, []string{library.KindFeiniu})
			must(err)
			slices.Sort(srv.deleted)
			if len(results) != 1 || (results[0].Status == "failed") != tc.failed || strings.Join(srv.deleted, " ") != tc.deleted {
				t.Errorf("%+v, deleted %v", results, srv.deleted)
			}
			if on, err := s.St.TrackFavorite(ctx, song.ID); err != nil || on != (tc.failed && !tc.plain) {
				t.Errorf("favourite %v, %v", on, err)
			}
		})
	}
}

// Without its file, only a single song that fits can stand in for a recovered one.
func TestFeiniuFileNeedsOneCandidate(t *testing.T) {
	ctx := t.Context()
	s := service(t, nil)
	must := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}
	s.Lib.Servers = []library.Server{&favoriteFeiniu{playlistLibrary: playlistLibrary{kind: library.KindFeiniu}}}
	must(s.St.SetSetting(ctx, library.SettingOrder, library.KindFeiniu))
	must(s.St.SaveTracks(ctx, 1, []store.TrackRow{
		{Path: "fn:g41", GUID: "g41", Title: "白露", Artist: "青岚", Album: "春山", Tagged: true, Format: "flac", DurationMS: 208000},
		{Path: "fn:g42", GUID: "g42", Title: "白露", Artist: "青岚", Album: "秋水", Tagged: true, Format: "flac", DurationMS: 212000},
	}, nil))
	must(s.Lib.Load(ctx))

	gone := store.ListItem{Ref: "lib:fn:file:gone", Title: "白露", Artist: "青岚"}
	for ms, want := range map[int64]string{206000: "fn:g41", 210000: "", 214000: "fn:g42", 220000: ""} {
		gone.DurationMS = ms
		got := ""
		e := s.resolve(gone)
		if e.Track != nil {
			got = e.Track.Path
		}
		if got != want || (e.State == StateMissing) != (want == "") {
			t.Errorf("%d ms: %q %s, want %q", ms, got, e.State, want)
		}
	}

	// Taking out one of the two leaves the entry of the absent file alone.
	gone.DurationMS = 210000
	first, _ := s.Lib.ByPath("fn:g41")
	item, err := s.item(ctx, Song{Track: first.ID})
	must(err)
	fav, err := s.St.Favorites(ctx)
	must(err)
	_, err = s.St.AddListItems(ctx, fav.ID, []store.ListItem{gone, item})
	must(err)
	_, err = s.WriteFavorites(ctx, Song{Track: first.ID}, false, []string{HomeLocal})
	must(err)
	left, err := s.St.ListItems(ctx, fav.ID)
	must(err)
	if len(left) != 1 || left[0].Ref != gone.Ref {
		t.Errorf("left %+v", left)
	}
}
