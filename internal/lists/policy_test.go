package lists

import (
	"context"
	"errors"
	"slices"
	"strings"
	"testing"
	"time"

	"trackferry/internal/library"
	"trackferry/internal/store"
)

type writableLibrary struct {
	playlistLibrary
	starred     bool
	failWrite   bool
	unavailable bool
	added       string
	creation    string
}

func (r *writableLibrary) Favorites(context.Context) ([]library.RemoteSong, error) {
	if r.unavailable {
		return nil, errors.New("offline")
	}
	if !r.starred {
		return nil, nil
	}
	return []library.RemoteSong{{GUID: "recording", Title: "同一个录音", Artist: "试唱", DurationMS: 180000}}, nil
}

func (r *writableLibrary) Favorite(_ context.Context, id string, on bool) error {
	if r.failWrite {
		return errors.New("readonly")
	}
	if id != "recording" {
		return errors.New("wrong recording")
	}
	r.starred = on
	return nil
}

func (r *writableLibrary) Playlists(context.Context) ([]library.RemoteList, error) {
	if r.unavailable {
		return nil, errors.New("offline")
	}
	return []library.RemoteList{{GUID: "commute", Name: "通勤"}}, nil
}

func (r *writableLibrary) PutInPlaylist(_ context.Context, playlist, song string, _ bool) (bool, error) {
	if r.unavailable {
		return false, errors.New("offline")
	}
	r.added = playlist + ":" + song
	return true, nil
}

func (r *writableLibrary) CreatePlaylist(_ context.Context, name string, _ []byte) (string, error) {
	r.creation = name
	return "created", nil
}

func TestCollectionsWithTwoLibraries(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	s := service(t, nil)
	first := &writableLibrary{playlistLibrary: playlistLibrary{kind: library.KindFeiniu}}
	second := &writableLibrary{playlistLibrary: playlistLibrary{kind: library.KindJellyfin}, failWrite: true}
	s.Lib.Servers = []library.Server{first, second}
	if err := s.St.SetSetting(ctx, library.SettingOrder, "feiniu,jellyfin"); err != nil {
		t.Fatal(err)
	}
	if err := s.St.SaveTracks(ctx, 1, []store.TrackRow{
		{Path: "feiniu:recording", GUID: "recording", Title: "同一个录音", Artist: "试唱", DurationMS: 180000},
		{Path: "jellyfin:recording", GUID: "recording", Title: "同一个录音", Artist: "试唱", DurationMS: 181000},
	}, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	track, ok := s.Lib.ByPath("feiniu:recording")
	if !ok {
		t.Fatal("missing seed track")
	}
	song := Song{Track: track.ID}
	report, err := s.WriteFavorites(ctx, song, true, nil)
	applied, _, failures := WriteCounts(report)
	if err != nil || applied != 2 || len(failures) != 1 || !first.starred || second.starred {
		t.Fatalf("partial write: %+v %v", report, err)
	}
	entries, unavailable, err := s.FavoritesView(ctx, "")
	if err != nil || len(entries) != 1 || len(entries[0].Locations) != 2 || len(unavailable) != 0 {
		t.Fatalf("merged: %+v %+v %v", entries, unavailable, err)
	}
	second.failWrite = false
	if _, err := s.WriteFavorites(ctx, song, true, []string{"jellyfin"}); err != nil || !second.starred {
		t.Fatal("targeted retry", err)
	}
	if _, err := s.WriteFavorites(ctx, song, false, []string{"feiniu"}); err != nil || first.starred || !second.starred {
		t.Fatal("single-source removal", err)
	}
	second.unavailable = true
	entries, unavailable, err = s.FavoritesView(ctx, "")
	if err != nil || len(entries) != 1 || len(entries[0].Locations) != 1 || len(unavailable) != 1 || unavailable[0].ID != "jellyfin" {
		t.Fatalf("offline: %+v %+v %v", entries, unavailable, err)
	}
	second.unavailable = false
	if _, err := s.CreateLocal(ctx, "通勤"); err != nil {
		t.Fatal(err)
	}
	if selected, err := s.Find(ctx, "通勤"); err != nil || selected.ID != "feiniu~commute" {
		t.Fatalf("primary playlist %+v %v", selected, err)
	}
	_, report, err = s.WriteNamed(ctx, song, "通勤", true)
	applied, _, failures = WriteCounts(report)
	if err != nil || applied != 3 || len(failures) != 0 || first.added != "commute:recording" || second.added != "commute:recording" {
		t.Fatalf("same-name write: %+v %v", report, err)
	}
	first.added, second.added = "", ""
	_, report, err = s.WriteNamed(ctx, song, "jellyfin的通勤", true)
	if err != nil || len(report) != 1 || second.added == "" || first.added != "" {
		t.Fatalf("qualified write: %+v %v", report, err)
	}
	created, err := s.CreateAt(ctx, "jellyfin", "睡前故事")
	if err != nil || created.ID != "jellyfin~created" || second.creation != "睡前故事" || first.creation != "" {
		t.Fatalf("creation target: %+v %v", created, err)
	}
}

func TestExcludedPlaylistChangesRandomOnly(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	s := service(t, nil)
	p, err := s.CreateLocal(ctx, "睡前故事")
	if err != nil {
		t.Fatal(err)
	}
	t1, _ := s.Lib.ByPath("a.flac")
	if changed, err := s.Put(ctx, p.ID, Song{Track: t1.ID}, true); err != nil || !changed {
		t.Fatalf("put: %v %v", changed, err)
	}
	if err := s.SetRandomExcluded(ctx, p.ID, true); err != nil {
		t.Fatal(err)
	}
	if got := s.Lib.RandomIDs(20); slices.Contains(got, t1.ID) {
		t.Fatal("story appeared in random music", got)
	}
	if _, count := s.Lib.Random(); count != 0 {
		t.Fatal("story appeared in voice random")
	}
	if _, list, err := s.Playlist(ctx, p.ID); err != nil || len(list) != 1 {
		t.Fatalf("playlist stopped being playable: %+v %v", list, err)
	}
	restarted := &Service{St: s.St, Lib: s.Lib}
	if err := restarted.Start(ctx); err != nil {
		t.Fatal(err)
	}
	if !restarted.RandomExcluded(ctx, p.ID) || len(s.Lib.RandomFavoriteIDs(20)) != 0 {
		t.Fatal("exclusion did not survive restart")
	}
	if changed, err := restarted.Put(ctx, p.ID, Song{Track: t1.ID}, false); err != nil || !changed {
		t.Fatalf("remove: %v %v", changed, err)
	}
	if !slices.Contains(s.Lib.RandomIDs(20), t1.ID) {
		t.Fatal("removed track is still excluded")
	}
}

func TestPlaylistResumeAfterNaturalSortAndOldReport(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	s := service(t, nil)
	p, err := s.CreateLocal(ctx, "睡前故事")
	if err != nil {
		t.Fatal(err)
	}
	rows := []store.TrackRow{{Path: "episode10.flac", Title: "第10集", Artist: "故事", DurationMS: 180000}, {Path: "episode2.flac", Title: "第2集", Artist: "故事", DurationMS: 180000}}
	if err := s.St.SaveTracks(ctx, 1, rows, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	for _, row := range rows {
		track, _ := s.Lib.ByPath(row.Path)
		if _, err := s.Put(ctx, p.ID, Song{Track: track.ID}, true); err != nil {
			t.Fatal(err)
		}
	}
	if err := s.SetPlaylistListening(ctx, p.ID, Listening{Ordered: true, Remember: true, ByTitle: true}); err != nil {
		t.Fatal(err)
	}
	_, entries, err := s.Playlist(ctx, p.ID)
	if err != nil || len(entries) != 2 || entries[0].Title != "第2集" {
		t.Fatalf("order: %+v %v", entries, err)
	}
	now := time.Now().UnixMilli()
	current := store.PlaylistProgress{TrackID: entries[0].Track.ID, Position: 38000, SessionMS: now - 100, SampleMS: now}
	if err := s.RecordPlaylistProgress(ctx, p.ID, current); err != nil {
		t.Fatal(err)
	}
	old := current
	old.TrackID, old.SessionMS, old.SampleMS = entries[1].Track.ID, now-200, now+1
	if err := s.RecordPlaylistProgress(ctx, p.ID, old); err != nil {
		t.Fatal(err)
	}
	if resume := s.ResumePlaylist(ctx, p.ID, entries); resume == nil || resume.TrackID != current.TrackID || resume.Position != 38000 {
		t.Fatalf("resume: %+v", resume)
	}
	current.Finished, current.SampleMS = true, now+2
	if err := s.RecordPlaylistProgress(ctx, p.ID, current); err != nil {
		t.Fatal(err)
	}
	if resume := s.ResumePlaylist(ctx, p.ID, entries); resume == nil || resume.TrackID != entries[1].Track.ID || resume.Position != 0 {
		t.Fatalf("next episode: %+v", resume)
	}
}

func TestSavedChartCopyCanBeDeletedWithServerDefaults(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	s := service(t, nil)
	s.home = HomeServer
	track, _ := s.Lib.ByPath("a.flac")
	copy, added, err := s.saveAs(ctx, "热歌榜副本", []Entry{{Title: track.Title, Artist: track.Artist, Track: &track}})
	if err != nil || !copy.Local || added != 1 {
		t.Fatalf("save chart copy: %+v, %d, %v", copy, added, err)
	}
	if err := s.Delete(ctx, copy.ID); err != nil {
		t.Fatal(err)
	}
	if _, _, err := s.Playlist(ctx, copy.ID); !errors.Is(err, ErrNoList) {
		t.Fatalf("deleted list still readable: %v", err)
	}
	if _, ok := s.Lib.Track(track.ID); !ok {
		t.Fatal("deleting copy removed library track")
	}
}

// A song shown in a server's playlist comes out of it by its ID there, whatever the lists'
// home: also when the library shows another source's copy of it, or none.
func TestRemoveFromServerPlaylist(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	s := service(t, nil)
	first := &writableLibrary{playlistLibrary: playlistLibrary{kind: library.KindFeiniu}}
	second := &writableLibrary{playlistLibrary: playlistLibrary{kind: library.KindJellyfin}}
	s.Lib.Servers = []library.Server{first, second}
	if err := s.St.SetSetting(ctx, library.SettingOrder, "feiniu,jellyfin"); err != nil {
		t.Fatal(err)
	}
	if err := s.St.SaveTracks(ctx, 1, []store.TrackRow{
		{Path: "feiniu:recording", GUID: "recording", Title: "同一个录音", Artist: "试唱", DurationMS: 180000},
		{Path: "jellyfin:recording", GUID: "recording", Title: "同一个录音", Artist: "试唱", DurationMS: 181000},
	}, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	if s.Home() != HomeLocal {
		t.Fatalf("home %q", s.Home())
	}
	for _, c := range []struct{ ref, want string }{
		{"lib:jellyfin:recording", "commute:recording"}, // shown as the feiniu copy
		{"lib:jellyfin:gone", "commute:gone"},           // the library has no copy
	} {
		second.added = ""
		if changed, err := s.Remove(ctx, "jellyfin~commute", c.ref, "", ""); err != nil || !changed || second.added != c.want || first.added != "" {
			t.Fatalf("%s: %v %v, jellyfin %q feiniu %q", c.ref, changed, err, second.added, first.added)
		}
	}
}

type deletingLibrary struct {
	writableLibrary
	deleted []string
}

func (r *deletingLibrary) DeletePlaylist(_ context.Context, id string) error {
	r.deleted = append(r.deleted, id)
	return nil
}

func TestDeleteServerPlaylist(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	s := service(t, nil)
	first := &deletingLibrary{writableLibrary: writableLibrary{playlistLibrary: playlistLibrary{kind: library.KindFeiniu}}}
	second := &writableLibrary{playlistLibrary: playlistLibrary{kind: library.KindJellyfin}}
	s.Lib.Servers = []library.Server{first, second}
	if err := s.St.SetSetting(ctx, library.SettingOrder, "feiniu,jellyfin"); err != nil {
		t.Fatal(err)
	}
	got, err := s.BrowsePlaylists(ctx, library.KindFeiniu)
	if err != nil || len(got) != 1 || !got[0].Deletable {
		t.Fatalf("feiniu lists should say they can be deleted: %+v %v", got, err)
	}
	if got, _ := s.BrowsePlaylists(ctx, library.KindJellyfin); len(got) != 1 || got[0].Deletable {
		t.Fatalf("a server without delete says so: %+v", got)
	}
	// An ID the server does not list as a playlist is never sent: it could be an album or a song.
	if err := s.Delete(ctx, "feiniu~not-a-playlist"); !errors.Is(err, ErrNoList) || len(first.deleted) != 0 {
		t.Fatalf("unknown id: %v %v", err, first.deleted)
	}
	if err := s.Delete(ctx, "jellyfin~commute"); !errors.Is(err, library.ErrPlaylistDelete) {
		t.Fatalf("server without delete: %v", err)
	}
	for _, id := range []string{"favorites", "libalbum:7", ""} {
		if err := s.Delete(ctx, id); !errors.Is(err, ErrReadOnly) {
			t.Fatalf("%q: %v", id, err)
		}
	}
	if err := s.Delete(ctx, "feiniu~commute"); err != nil || len(first.deleted) != 1 || first.deleted[0] != "commute" {
		t.Fatalf("delete: %v %v", err, first.deleted)
	}
}

// Two servers hold a playlist with the same ID. A bare ID names the playlist of whichever server
// is first now; once the order changed after the playlist was opened, it must not delete the
// other server's playlist.
func TestDeleteBareIDRefusesWhenTwoServersShareIt(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	s := service(t, nil)
	s.home = HomeServer
	feiniu := &deletingLibrary{writableLibrary: writableLibrary{playlistLibrary: playlistLibrary{kind: library.KindFeiniu}}}
	jellyfin := &deletingLibrary{writableLibrary: writableLibrary{playlistLibrary: playlistLibrary{kind: library.KindJellyfin}}}
	s.Lib.Servers = []library.Server{feiniu, jellyfin}
	if err := s.St.SetSetting(ctx, library.SettingOrder, "jellyfin,feiniu"); err != nil {
		t.Fatal(err)
	}
	if err := s.Delete(ctx, "commute"); !errors.Is(err, ErrAmbiguousList) || len(feiniu.deleted)+len(jellyfin.deleted) != 0 {
		t.Fatalf("bare id: %v, feiniu %v jellyfin %v", err, feiniu.deleted, jellyfin.deleted)
	}
	if err := s.Delete(ctx, "feiniu~commute"); err != nil || len(feiniu.deleted) != 1 || len(jellyfin.deleted) != 0 {
		t.Fatalf("named id: %v, feiniu %v jellyfin %v", err, feiniu.deleted, jellyfin.deleted)
	}
}

func TestListAliases(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	s := service(t, nil)
	s.Lib.Servers = []library.Server{
		&writableLibrary{playlistLibrary: playlistLibrary{kind: library.KindFeiniu}},
		&writableLibrary{playlistLibrary: playlistLibrary{kind: library.KindJellyfin}},
	}
	if err := s.St.SetSetting(ctx, library.SettingOrder, "feiniu,jellyfin"); err != nil {
		t.Fatal(err)
	}
	for id, want := range map[string]string{
		"commute":          "feiniu~commute commute",
		"feiniu~commute":   "feiniu~commute commute",
		"jellyfin~commute": "jellyfin~commute",
		"local:3":          "local:3",
	} {
		if got := strings.Join(s.ListAliases(ctx, id), " "); got != want {
			t.Fatalf("%s: %q, want %q", id, got, want)
		}
	}
}

func TestUnfavoriteClearsLegacyServerAndOnlineEntries(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	s := service(t, sources{"kuwo": true})
	emby := &writableLibrary{playlistLibrary: playlistLibrary{kind: library.KindEmby}}
	s.Lib.Servers = []library.Server{emby}
	if err := s.St.SetSetting(ctx, library.SettingOrder, "emby"); err != nil {
		t.Fatal(err)
	}
	// 场景 1：旧服务器（Navidrome）留下的本地收藏记录，在断开旧服务器并切到 Emby 后应自动点亮红心且能彻底取消收藏。
	fav, err := s.St.Favorites(ctx)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := s.St.AddListItems(ctx, fav.ID, []store.ListItem{
		{Ref: "lib:nd:old-1", Title: "蓝海序曲", Artist: "试唱", DurationMS: 225000},
		// 同一录音的在线收藏，应一并归为当前曲库曲目并在取消收藏时清除。
		{Ref: "on:kuwo:same-rec", Title: "蓝海序曲", Artist: "试唱", DurationMS: 226000},
		// 不同录音（时长相差超过 3 秒）的在线收藏，不得被误删。
		{Ref: "on:kuwo:live-rec", Title: "蓝海序曲", Artist: "试唱", DurationMS: 260000},
	}); err != nil {
		t.Fatal(err)
	}
	if err := s.St.SaveTracks(ctx, 2, []store.TrackRow{
		{Path: "em:recording", GUID: "recording", Title: "蓝海序曲", Artist: "试唱", DurationMS: 225000},
	}, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	track, ok := s.Lib.ByPath("em:recording")
	if !ok {
		t.Fatal("missing emby track")
	}
	if !track.Favorite {
		t.Fatal("expected legacy local favorite to mark migrated track after Load")
	}
	if locs := s.FavoriteLocations(ctx, Song{Track: track.ID}); len(locs) != 1 || locs[0].ID != HomeLocal {
		t.Fatalf("expected local favorite location, got %+v", locs)
	}
	entries, _, err := s.FavoritesView(ctx, "")
	if err != nil || len(entries) != 2 {
		t.Fatalf("expected 1 library track + 1 distinct live online entry, got %+v %v", entries, err)
	}
	if _, err := s.WriteFavorites(ctx, Song{Track: track.ID}, false, nil); err != nil {
		t.Fatalf("unfavorite failed: %v", err)
	}
	if on, err := s.IsFavorite(ctx, Song{Track: track.ID}); err != nil || on {
		t.Fatalf("track still favorite after unfavorite: %v %v", on, err)
	}
	entries, _, err = s.FavoritesView(ctx, "")
	if err != nil {
		t.Fatal(err)
	}
	if len(entries) != 1 || entries[0].Ref != "on:kuwo:live-rec" || entries[0].Track != nil {
		t.Fatalf("legacy entries remained or live entry lost: %+v", entries)
	}
}

func TestRemoteFavoriteShowsLitBeforeScanSync(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	s := service(t, nil)
	emby := &writableLibrary{playlistLibrary: playlistLibrary{kind: library.KindEmby}, starred: true}
	s.Lib.Servers = []library.Server{emby}
	if err := s.St.SetSetting(ctx, library.SettingOrder, "emby"); err != nil {
		t.Fatal(err)
	}
	// 数据库里该曲目尚未同步收藏标记（Favorite=false），但远端实时接口已返回收藏。
	if err := s.St.SaveTracks(ctx, 2, []store.TrackRow{
		{Path: "emby:recording", GUID: "recording", Title: "同一个录音", Artist: "试唱", DurationMS: 180000, Favorite: false},
	}, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	entries, _, err := s.FavoritesView(ctx, "")
	if err != nil || len(entries) != 1 || entries[0].Track == nil {
		t.Fatalf("unexpected favorites: %+v %v", entries, err)
	}
	if !entries[0].Track.Favorite {
		t.Fatal("favorite view track should report favorite=true")
	}
	if _, err := s.WriteFavorites(ctx, Song{Track: entries[0].Track.ID}, false, nil); err != nil {
		t.Fatal(err)
	}
	if emby.starred {
		t.Fatal("expected remote favorite cleared")
	}
	entries, _, err = s.FavoritesView(ctx, "")
	if err != nil || len(entries) != 0 {
		t.Fatalf("expected empty favorites after removal, got %+v %v", entries, err)
	}
}
