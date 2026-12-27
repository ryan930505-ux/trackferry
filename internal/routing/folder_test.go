package routing

import (
	"context"
	"fmt"
	"log/slog"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"trackferry/internal/intent"
	"trackferry/internal/library"
	"trackferry/internal/listrules"
	"trackferry/internal/lists"
	"trackferry/internal/store"
)

func TestFolderByVoice(t *testing.T) {
	t.Parallel()
	ctx, log := context.Background(), slog.New(slog.DiscardHandler)
	dir := t.TempDir()
	for _, p := range []string{
		"华语/示例歌手甲/晨光.mp3", "华语/示例歌手甲/晚风.mp3", "华语/示例歌手乙/山谷.mp3",
		"儿歌/小星星.mp3", "旧盘/华语/河流.mp3",
	} {
		full := filepath.Join(dir, filepath.FromSlash(p))
		if err := os.MkdirAll(filepath.Dir(full), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(full, []byte{0xff, 0xfb, 0x90, 0x64}, 0o644); err != nil {
			t.Fatal(err)
		}
	}
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	lib := library.New(dir, st, log)
	if err := lib.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	shelf := &lists.Service{Lib: lib, St: st, Log: log}
	r := &Router{Library: lib, Lists: shelf, Log: log}
	ask := func(q string, track int64) *Route {
		c := ctx
		if track != 0 {
			c = After(ctx, Previous{Title: "x", Track: track})
		}
		return r.Decide(c, intent.Parse(q), q)
	}

	// The shallower 华语 wins over 旧盘/华语, with its subfolders.
	rt := ask("播放华语文件夹", 0)
	if rt.Decision != Local || rt.List != "文件夹“华语”" || len(rt.Queue()) != 3 || rt.Queue()[0] != rt.TrackID {
		t.Fatalf("named: %+v", rt)
	}
	// While a song plays: the folder it is in.
	star := lib.Song("小星星", "", "小星星").Matches[0].ID
	if rt := ask("播放这个文件夹", star); rt.List != "文件夹“儿歌”" || len(rt.Queue()) != 1 {
		t.Fatalf("this folder: %+v", rt)
	}
	for q, c := range map[string]struct {
		track int64
		why   string
	}{"播放这个文件夹": {0, "不知道"}, "播放不存在的文件夹": {0, "没有文件夹"}} {
		if rt := ask(q, c.track); rt.Decision != Native || !strings.Contains(rt.Reason, c.why) {
			t.Errorf("%s: %+v", q, rt)
		}
	}
	// The page's switch for folders turns the voice off too.
	if err := lib.SetFoldersEnabled(ctx, false); err != nil {
		t.Fatal(err)
	}
	if rt := ask("播放华语文件夹", 0); rt.Decision != Native || !strings.Contains(rt.Reason, "没有打开") {
		t.Errorf("folders off: %+v", rt)
	}
}

// A folder longer than a device takes plays whole by voice: the list stays here, for the speaker.
func TestLongFolderByVoice(t *testing.T) {
	t.Parallel()
	ctx, log := context.Background(), slog.New(slog.DiscardHandler)
	const n = listrules.MaxQueue + 40
	dir := t.TempDir()
	if err := os.MkdirAll(filepath.Join(dir, "大目录", "下层"), 0o755); err != nil {
		t.Fatal(err)
	}
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	rows := make([]store.TrackRow, n)
	for i := range rows {
		rows[i] = store.TrackRow{Path: fmt.Sprintf("大目录/下层/%06d.mp3", i+1), Title: fmt.Sprintf("虚构歌曲%06d", i+1), Format: "mp3", DurationMS: 200000}
	}
	for _, i := range []int{0, 15000} { // the ones to begin with can be read
		if err := os.WriteFile(filepath.Join(dir, filepath.FromSlash(rows[i].Path)), []byte{0xff, 0xfb, 0x90, 0x64}, 0o644); err != nil {
			t.Fatal(err)
		}
	}
	if err := st.SaveTracks(ctx, 1, rows, nil); err != nil {
		t.Fatal(err)
	}
	lib := library.New(dir, st, log)
	if err := lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	shelf := &lists.Service{Lib: lib, St: st, Log: log}
	r := &Router{Library: lib, Lists: shelf, Log: log}
	nodes := lib.Snapshot().FindFolders("大目录")
	if len(nodes) != 1 {
		t.Fatal(nodes)
	}
	var want []int64
	for tr := range lib.Snapshot().FolderRows(nodes[0].ID, true, "source") {
		want = append(want, tr.ID)
	}
	ask := func() *Route {
		t.Helper()
		rt := r.Decide(ctx, intent.Parse("播放大目录文件夹"), "播放大目录文件夹")
		if rt.Decision != Local || rt.List != "文件夹“大目录”" || rt.Shuffled || !slices.Equal(rt.Order(), want) || len(want) != n {
			t.Fatal(rt.Decision, rt.Reason, rt.List, len(rt.Order()))
		}
		return rt
	}
	if rt := ask(); rt.Ordered || rt.TrackID != want[0] || !slices.Equal(rt.Queue(), want) {
		t.Fatal("应从头放整份", rt.TrackID, len(rt.Queue()))
	}
	// Once through in order, from where it was left, as set on the page.
	key := lists.FolderPlaybackKey(nodes[0].ID, true)
	if err := shelf.SetPlaylistListening(ctx, lists.FolderKey(nodes[0].ID), lists.Listening{Ordered: true, Remember: true}); err != nil {
		t.Fatal(err)
	}
	if err := shelf.RecordPlaylistProgress(ctx, key, store.PlaylistProgress{TrackID: want[15000], Position: 42000, SessionMS: 1, SampleMS: 1}); err != nil {
		t.Fatal(err)
	}
	if rt := ask(); !rt.Ordered || rt.PlaylistID != key || rt.TrackID != want[15000] || rt.PositionMS != 42000 || rt.Queue()[0] != want[15000] || len(rt.Queue()) != n {
		t.Fatal("应从上次听到的地方接着放", rt.Ordered, rt.TrackID, rt.PositionMS)
	}
}
