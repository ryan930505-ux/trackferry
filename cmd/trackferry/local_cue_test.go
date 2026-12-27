package main

import (
	"fmt"
	"log/slog"
	"os"
	"path/filepath"
	"testing"
	"time"

	"trackferry/internal/library"
	"trackferry/internal/lists"
	"trackferry/internal/media"
	"trackferry/internal/playlist"
	"trackferry/internal/routing"
	"trackferry/internal/sessions"
	"trackferry/internal/store"
	"trackferry/internal/store/storetest"
	"trackferry/internal/stream"
)

func TestCueSongReferences(t *testing.T) {
	for _, edit := range []string{"rename", "insert", "restore"} {
		t.Run(edit, func(t *testing.T) { checkCueSongReferences(t, edit) })
	}
}

// 从收藏、歌单、闹钟和已开始的播放会话实际选歌，停在选曲阶段。
func checkCueSongReferences(t *testing.T, edit string) {
	ctx := t.Context()
	must := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}
	st := storetest.Open(t, t.TempDir())
	dir := t.TempDir()
	log := slog.New(slog.DiscardHandler)
	lib := library.New(dir, st, log)
	streams := stream.New("", dir)
	streams.Media = lib.Media
	router := &routing.Router{Library: lib, Openable: streams.Openable}
	shelf := &lists.Service{St: st, Lib: lib, Log: log}
	must(shelf.Start(ctx))
	// 8 kHz、16 位单声道静音。
	wav := media.WAV{Format: []byte{1, 0, 1, 0, 64, 31, 0, 0, 128, 62, 0, 0, 2, 0, 16, 0}, Align: 2}
	must(os.WriteFile(filepath.Join(dir, "disc.wav"), append(wav.Header(45*8000), make([]byte, 45*16000)...), 0600))
	file := filepath.Join(dir, "disc.cue")
	write := func(start int, last string, prelude bool) {
		t.Helper()
		sheet := "FILE disc.wav WAVE\nTRACK 01 AUDIO\nTITLE 清晨\nINDEX 01 00:00:00\n"
		n := 2
		if prelude {
			sheet += "TRACK 02 AUDIO\nTITLE 前奏\nINDEX 01 00:15:00\n"
			n++
		}
		sheet += fmt.Sprintf("TRACK %02d AUDIO\nTITLE 午后\nINDEX 01 00:%02d:00\nTRACK %02d AUDIO\nTITLE %s\nINDEX 01 00:30:00\n", n, start, n+1, last)
		must(os.WriteFile(file, []byte(sheet), 0600))
		must(lib.Scan(ctx))
	}
	write(15, "落日", false)
	var song store.TrackRow
	for _, r := range lib.AllTracks() {
		if r.Title == "午后" {
			song = r
		}
	}
	if song.ID == 0 {
		t.Fatal("missing second track")
	}
	selected := lists.Song{Track: song.ID}
	_, err := shelf.SetFavorite(ctx, selected, true)
	must(err)
	pl, err := shelf.CreateLocal(ctx, "散步")
	must(err)
	_, err = shelf.Put(ctx, pl.ID, selected, true)
	must(err)
	must(shelf.SetPlaylistListening(ctx, pl.ID, lists.Listening{Remember: true}))
	must(shelf.RecordPlaylistProgress(ctx, pl.ID, store.PlaylistProgress{TrackID: song.ID, Position: 4000, SessionMS: 10, SampleMS: 12}))
	a, err := st.CreateAlarm(ctx, store.Alarm{DeviceID: "fake", Name: "早晨", Enabled: true, SourceKind: "track", SourceRef: fmt.Sprintf(`{"track_id":%d}`, song.ID), SourceLabel: song.Title}, time.Now())
	must(err)
	must(st.SetAdminCredential(ctx, store.AdminCredential{Hash: []byte("h"), Salt: []byte("s"), Iterations: 1}, false))
	must(st.CreateSession(ctx, "local", time.Now().Add(time.Hour), "测试"))
	owner := store.WebOwner(1, "local")
	service := sessions.New(st, lib, log)
	defer service.Close()
	queue, err := playlist.New([]playlist.Song{{ID: song.ID}}, 0, playlist.Order, 1)
	must(err)
	id, err := service.Create(ctx, owner, "walk", queue, 4000, sessions.Origin{})
	must(err)
	check := func(start int) {
		t.Helper()
		r, ok := lib.Track(song.ID)
		if !ok || r.Path != song.Path || r.Title != song.Title || r.Cue == nil || r.Cue.Local.Start != int64(start)*8000 {
			t.Errorf("original %d at %ds now resolves to %+v", song.ID, start, r)
		}
		fav, err := shelf.Favorites(ctx)
		must(err)
		_, items, err := shelf.Playlist(ctx, pl.ID)
		must(err)
		for name, entries := range map[string][]lists.Entry{"favorites": fav, "playlist": items} {
			if len(entries) != 1 || entries[0].Track == nil || entries[0].Track.ID != song.ID || entries[0].Track.Title != song.Title {
				t.Errorf("%s = %+v", name, entries)
			}
		}
		if p := shelf.ResumePlaylist(ctx, pl.ID, items); p == nil || p.TrackID != song.ID || p.Position != 4000 {
			t.Errorf("resume = %+v", p)
		}
		alarm, err := st.Alarm(ctx, a.ID)
		must(err)
		route, err := resolveAlarmRoute(ctx, alarm, 1, router, lib, shelf)
		if err != nil || route.TrackID != song.ID || route.Title != song.Title {
			t.Errorf("alarm = %+v, %v", route, err)
		}
		must(service.View(ctx, owner, id, func(state sessions.State, _ *playlist.List) {
			playing, ok := lib.Track(state.Current.Song.ID)
			if !ok || playing.Title != song.Title || state.Total != 1 || state.Current.Song.ID != song.ID || state.PositionMS != 4000 {
				t.Errorf("session = %+v", state)
			}
		}))
	}
	check(15)
	write(20, "落日", false)
	check(20)
	if edit == "restore" {
		for range 2 {
			must(os.Remove(file))
			must(lib.Scan(ctx))
			if lib.Size() != 1 {
				t.Fatal("expected the whole recording")
			}
			must(service.View(ctx, owner, id, func(state sessions.State, _ *playlist.List) {
				if state.Current.Song.ID != song.ID {
					t.Fatalf("session moved to %d", state.Current.Song.ID)
				}
			}))
			write(20, "落日", false)
			check(20)
		}
		return
	}
	write(20, "晚霞", edit == "insert")
	check(20)
}
