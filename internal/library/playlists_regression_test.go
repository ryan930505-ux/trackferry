package library

import (
	"log/slog"
	"os"
	"path/filepath"
	"testing"
	"time"

	"trackferry/internal/store"
)

// 两个根目录有相同相对路径、大小与修改时间的 demo.m3u，切根目录并常规扫描后必须指向新曲目。
func TestSwitchRootClearsStaleFolderPlaylists(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { st.Close() })

	root1 := t.TempDir()
	root2 := t.TempDir()
	sameTime := time.Date(2026, 6, 1, 12, 0, 0, 0, time.UTC)

	writeFixture := func(root, audio string) {
		t.Helper()
		if err := os.WriteFile(filepath.Join(root, audio), []byte("fake-audio"), 0o644); err != nil {
			t.Fatal(err)
		}
		m3uPath := filepath.Join(root, "demo.m3u")
		// 两个 m3u 保持字节长度完全一致
		if err := os.WriteFile(m3uPath, []byte(audio+"\n"), 0o644); err != nil {
			t.Fatal(err)
		}
		if err := os.Chtimes(m3uPath, sameTime, sameTime); err != nil {
			t.Fatal(err)
		}
	}
	writeFixture(root1, "1.mp3")
	writeFixture(root2, "2.mp3")

	lib := New(root1, st, slog.New(slog.DiscardHandler))
	if err := lib.BindMusicRoot(ctx); err != nil {
		t.Fatal(err)
	}
	if err := lib.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	pls1 := lib.FilePlaylists()
	if len(pls1) != 1 || len(pls1[0].Tracks) != 1 || pls1[0].Tracks[0].Path != "1.mp3" {
		t.Fatalf("root1 playlist unexpected: %+v", pls1)
	}

	if err := lib.SwitchDir(ctx, root2, root2, nil); err != nil {
		t.Fatal(err)
	}
	if err := lib.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	pls2 := lib.FilePlaylists()
	if len(pls2) != 1 || len(pls2[0].Tracks) != 1 || pls2[0].Tracks[0].Path != "2.mp3" {
		t.Fatalf("root2 playlist should point to 2.mp3 after switching root, got: %+v", pls2)
	}
}

// 多源去重后 M3U 歌单不消失，且曲库收藏标记变化后文件歌单立即反映最新状态。
func TestDedupedM3UPlaylistSurvivesAndReflectsFavoriteMarks(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { st.Close() })

	// 同一首歌同时存在于远端假音乐服（排在优先级首位，去重时作为主记录胜出）和本地目录（本地路径作为别名保留）
	f := &fakeRemote{linked: true}
	lib := New(t.TempDir(), st, slog.New(slog.DiscardHandler))
	lib.Servers = []Server{Feiniu{f}}
	if err := lib.SetFolder(ctx, true); err != nil {
		t.Fatal(err)
	}
	if err := lib.Linked(ctx, KindFeiniu); err != nil {
		t.Fatal(err)
	}
	if err := lib.SetOrder(ctx, []string{KindFeiniu, SourceFiles}); err != nil {
		t.Fatal(err)
	}
	if err := st.SaveTracks(ctx, 1, []store.TrackRow{
		{Path: "华语/示例曲.flac", Title: "示例曲", Artist: "示例歌手", Album: "示例辑", Format: "flac", DurationMS: 200000},
	}, nil); err != nil {
		t.Fatal(err)
	}
	if err := st.SaveTracks(ctx, 2, []store.TrackRow{
		{GUID: "rm-1", Path: "fn:rm-1", Title: "示例曲", Artist: "示例歌手", Album: "示例辑", Format: "flac", DurationMS: 200000},
	}, nil); err != nil {
		t.Fatal(err)
	}
	if err := st.SaveFolderPlaylists(ctx, 1, []store.FolderPlaylistRow{
		{Path: "华语/我的清单.m3u", Name: "我的清单", Entries: []string{"华语/示例曲.flac"}},
	}, nil); err != nil {
		t.Fatal(err)
	}

	if err := lib.Load(ctx); err != nil {
		t.Fatal(err)
	}

	pls := lib.FilePlaylists()
	if len(pls) != 1 || len(pls[0].Tracks) != 1 {
		t.Fatalf("M3U playlist vanished after multi-source dedup: %+v", pls)
	}
	if pls[0].Tracks[0].Path != "fn:rm-1" {
		t.Fatalf("expected remote primary track fn:rm-1 after dedup, got %q", pls[0].Tracks[0].Path)
	}

	// 标记收藏后，文件歌单读取必须立即反映 Favorite == true
	lib.SetMarks(map[string]bool{})
	lib.Mark(pls[0].Tracks[0].Path, true)
	plsAfter := lib.FilePlaylists()
	if len(plsAfter) != 1 || len(plsAfter[0].Tracks) != 1 || !plsAfter[0].Tracks[0].Favorite {
		t.Fatalf("expected M3U playlist track Favorite=true immediately after Mark, got %+v", plsAfter)
	}

	// 轻量摘要接口返回正确曲目数且无需展开曲目数组
	sums := lib.FilePlaylistSummaries()
	if len(sums) != 1 || sums[0].Name != "我的清单" || sums[0].Count != 1 {
		t.Fatalf("unexpected FilePlaylistSummaries: %+v", sums)
	}
}
