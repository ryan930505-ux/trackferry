package library

import (
	"log/slog"
	"os"
	"path/filepath"
	"strconv"
	"testing"
	"time"

	"trackferry/internal/store"
)

func put(t *testing.T, dir, name string, data []byte) {
	t.Helper()
	p := filepath.Join(dir, name)
	os.MkdirAll(filepath.Dir(p), 0o755)
	if err := os.WriteFile(p, data, 0o644); err != nil {
		t.Fatal(err)
	}
}

func scan(t *testing.T, l *Library, want int) {
	t.Helper()
	if err := l.Scan(t.Context()); err != nil {
		t.Fatal(err)
	}
	if l.Size() != want {
		t.Fatalf("%d songs, want %d: %+v", l.Size(), want, l.Status().Last)
	}
}

func at(l *Library, path string) (store.TrackRow, bool) {
	x := l.index()
	i, ok := x.byPath[path]
	if !ok {
		return store.TrackRow{}, false
	}
	return x.rows[i], true
}

func TestExtraFolders(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	l, main := newLib(t, map[string][]byte{"Live/晴天.flac": flac("晴天", "周杰伦", 269)})
	scan(t, l, 1)
	other := filepath.Join(t.TempDir(), "Live") // the same name as a folder of the music folder
	put(t, other, "后来.flac", flac("后来", "刘若英", 300))
	put(t, other, "后来.lrc", []byte("[00:01.00]后来"))
	put(t, other, "cover.jpg", []byte("jpg"))
	put(t, other, "现场/稻香.flac", flac("稻香", "周杰伦", 220))

	added, err := l.AddFolder(ctx, other)
	if err != nil {
		t.Fatal(err)
	}
	if added.Name == "Live" {
		t.Fatal("the name is taken by a folder of the music folder")
	}
	scan(t, l, 3)
	song, ok := at(l, added.Name+"/后来.flac")
	if !ok || l.File(song.Path) != filepath.Join(other, "后来.flac") || song.Cover == "" {
		t.Fatalf("song of the added folder: %v %+v", ok, song)
	}
	if text, err := l.Lyrics(song.Path); err != nil || text != "[00:01.00]后来" {
		t.Fatalf("lyrics: %q %v", text, err)
	}
	if p, err := l.coverSource(song.Cover); err != nil || p != filepath.Join(other, "cover.jpg") {
		t.Fatalf("cover: %q %v", p, err)
	}

	for _, bad := range []string{"", "Live", "/etc", other, filepath.Join(other, "现场"), filepath.Dir(other), main, filepath.Join(main, "Live"), other + "/none"} {
		if _, err := l.AddFolder(ctx, bad); err == nil {
			t.Fatalf("%q should be refused", bad)
		}
	}

	// The songs stay the same songs when the music folder is changed, and after a restart.
	next := t.TempDir()
	if err := l.SwitchDir(ctx, next, next, nil); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 2)
	if _, ok := l.ByListPath(song.ListPath()); !ok || l.OtherMusicRoot(song.ListPath()) {
		t.Fatal("lost by changing the music folder")
	}
	if err := l.SwitchDir(ctx, other, other, nil); err == nil {
		t.Fatal("the music folder must not be an added folder too")
	}
	l2 := New(next, l.st, slog.New(slog.DiscardHandler))
	if err := l2.LoadExtraFolders(ctx); err != nil {
		t.Fatal(err)
	}
	scan(t, l2, 2)

	// Taken out its songs go at once; added again it is the folder it was.
	if err := l2.RemoveFolder(ctx, added.Name); err != nil || l2.Size() != 0 {
		t.Fatal(err, l2.Size())
	}
	if again, err := l2.AddFolder(ctx, other+"/"); err != nil || again != added {
		t.Fatalf("%+v %v", again, err)
	}
	scan(t, l2, 2)
}

// A folder of the music folder may take the name of one taken out. What was kept of the old
// folder's songs, and its rules, are not for the new one; they come back with the old folder.
func TestNameTakenAfterRemoval(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	l, main := newLib(t, map[string][]byte{"A/start.flac": flac("初始", "甲", 199)})
	other := filepath.Join(t.TempDir(), "Live")
	put(t, other, "song.flac", flac("额外目录", "乙", 205))
	added, err := l.AddFolder(ctx, other)
	if err != nil {
		t.Fatal(err)
	}
	scan(t, l, 2)
	song, _ := at(l, added.Name+"/song.flac")
	ref, folder := song.ListPath(), FolderID(SourceFiles, added.Name)
	rule := l.ScopeFolder(folder)
	if _, active := l.ActiveFolder(rule); !active {
		t.Fatal("the rule of a folder in use")
	}
	if err := l.RemoveFolder(ctx, added.Name); err != nil {
		t.Fatal(err)
	}
	put(t, main, "Live/song.flac", flac("主目录", "丙", 288))
	scan(t, l, 2)
	if wrong, ok := l.ByListPath(ref); ok || !l.OtherMusicRoot(ref) {
		t.Fatalf("%q now is %q", ref, wrong.Title)
	}
	if _, active := l.ActiveFolder(rule); active || l.ScopeFolder(folder) == rule {
		t.Fatal("the other folder inherits the rule")
	}
	mine, _ := at(l, "Live/song.flac")

	if _, err := l.AddFolder(ctx, other); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 3)
	if back, ok := l.ByListPath(ref); !ok || back.Title != "额外目录" {
		t.Fatalf("back again: %v %+v", ok, back)
	}
	if id, active := l.ActiveFolder(rule); !active || id == folder || l.ScopeFolder(id) != rule || l.ScopeFolder(folder) == rule {
		t.Fatalf("the rule did not come back with its folder: %q %v", id, active)
	}
	if still, ok := l.ByListPath(mine.ListPath()); !ok || still.Title != "主目录" {
		t.Fatalf("the music folder's own: %v %+v", ok, still)
	}
}

// Neither folder going away takes the songs of the other, nor its own at once.
func TestFoldersGoOfflineApart(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	l, main := newLib(t, map[string][]byte{"A/晴天.flac": flac("晴天", "周杰伦", 269)})
	other := filepath.Join(t.TempDir(), "Live")
	put(t, other, "后来.flac", flac("后来", "刘若英", 300))
	added, err := l.AddFolder(ctx, other)
	if err != nil {
		t.Fatal(err)
	}
	scan(t, l, 2)

	os.Rename(other, other+"-off")
	scan(t, l, 2)
	os.Mkdir(other, 0o755) // the mount point of a share that dropped
	scan(t, l, 2)
	key := settingEmptySince + "." + added.Name
	old := time.Now().Add(-EmptyGrace - time.Minute).UnixMilli()
	l.st.SetSetting(ctx, key, strconv.FormatInt(old, 10))
	scan(t, l, 1)
	os.Remove(other)
	os.Rename(other+"-off", other)
	scan(t, l, 2)

	os.RemoveAll(filepath.Join(main, "A"))
	scan(t, l, 2)
	l.st.SetSetting(ctx, settingEmptySince, strconv.FormatInt(old, 10))
	l.Load(ctx)
	scan(t, l, 1)
	if _, ok := at(l, added.Name+"/后来.flac"); !ok {
		t.Fatal("the added folder lost its songs with the music folder's")
	}
}

func TestFoldersIn(t *testing.T) {
	t.Parallel()
	dir := t.TempDir()
	put(t, dir, "Music/a.mp3", nil)
	put(t, dir, "@eaDir/a.mp3", nil)
	put(t, dir, "a.mp3", nil)
	got, err := foldersIn(dir) // Browse refuses the system's temporary folder
	if err != nil || len(got) != 1 || got[0].Path != filepath.Join(dir, "Music") {
		t.Fatalf("%+v %v", got, err)
	}
}

func TestBrowseHidesSystem(t *testing.T) {
	t.Parallel()
	for _, d := range []string{"/etc", "/etc/ssh", "/proc/1", "/usr/bin", "/none-such"} {
		if got, err := Browse(d); err == nil {
			t.Fatalf("%s: %+v", d, got)
		}
	}
	top, err := Browse("/")
	if err != nil {
		t.Fatal(err)
	}
	for _, c := range top {
		if hiddenTop[c.Name] {
			t.Fatalf("shows %s", c.Path)
		}
	}
}
