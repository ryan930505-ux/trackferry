package lists

import (
	"context"
	"errors"
	"log/slog"
	"os"
	"path/filepath"
	"testing"

	"trackferry/internal/library"
	"trackferry/internal/store"
)

func TestFolderM3UPlaylistExposedReadOnly(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "m3u.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()

	dir := t.TempDir()
	if err := os.MkdirAll(filepath.Join(dir, "专辑"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "专辑", "周杰伦 - 晴天.mp3"), []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "专辑", "王菲 - 红豆.mp3"), []byte("y"), 0o644); err != nil {
		t.Fatal(err)
	}
	m3u := "#EXTM3U\n专辑/周杰伦 - 晴天.mp3\n专辑/王菲 - 红豆.mp3\n"
	if err := os.WriteFile(filepath.Join(dir, "晚安歌单.m3u8"), []byte(m3u), 0o644); err != nil {
		t.Fatal(err)
	}

	lib := library.New(dir, st, slog.New(slog.DiscardHandler))
	if err := lib.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	svc := &Service{St: st, Lib: lib}

	all, err := svc.Playlists(ctx)
	if err != nil {
		t.Fatal(err)
	}
	var found *List
	for i := range all {
		if all[i].Kind == "m3u" {
			found = &all[i]
			break
		}
	}
	if found == nil || found.Name != "晚安歌单" || !found.ReadOnly || found.Tracks != 2 {
		t.Fatalf("m3u playlist in Playlists() = %+v (all=%+v)", found, all)
	}

	pl, entries, err := svc.Playlist(ctx, found.ID)
	if err != nil {
		t.Fatal(err)
	}
	if pl.Name != "晚安歌单" || len(entries) != 2 || entries[0].State != StateLibrary {
		t.Fatalf("Playlist(%s) = %+v, entries=%d", found.ID, pl, len(entries))
	}

	// 只读保护：不能改名、不能删歌单、不能加歌。
	if err := svc.Rename(ctx, found.ID, "改名"); !errors.Is(err, ErrFilePlaylist) || !IsReadOnly(err) {
		t.Fatalf("rename m3u err = %v", err)
	}
	if err := svc.Delete(ctx, found.ID); !errors.Is(err, ErrFilePlaylist) {
		t.Fatalf("delete m3u err = %v", err)
	}
}
