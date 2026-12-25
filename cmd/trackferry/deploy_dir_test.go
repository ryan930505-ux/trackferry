package main

import (
	"path/filepath"
	"testing"

	"trackferry/internal/library"
	"trackferry/internal/store"
)

// The fnOS settings once wrote an empty music folder whenever any other setting was saved,
// and the start after it took that as a new folder and dropped the one set on the page.
func TestDeployMusicDirKeepsThePageFolder(t *testing.T) {
	ctx := t.Context()
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	page := func() string { v, _ := st.Setting(ctx, library.SettingFolderDir); return v }

	deployMusicDir(ctx, st, "/vol1/1000/Music") // set in the fnOS wizard
	_ = st.SetSetting(ctx, library.SettingFolderDir, "/vol1/1000/Other")
	deployMusicDir(ctx, st, "/vol1/1000/Music") // restarted, nothing changed
	deployMusicDir(ctx, st, "")                 // cache or IPv6 changed, folder unreadable or not given
	deployMusicDir(ctx, st, "/vol1/1000/Music")
	if page() != "/vol1/1000/Other" {
		t.Fatalf("page folder dropped: %q", page())
	}
	deployMusicDir(ctx, st, "/vol1/1000/New") // a new folder chosen in the fnOS settings wins
	if page() != "" {
		t.Fatalf("page folder still overrides the new one: %q", page())
	}
}
