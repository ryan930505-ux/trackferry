package takeover

import (
	"context"
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"testing"
	"time"

	"trackferry/internal/intent"
	"trackferry/internal/library"
	"trackferry/internal/lists"
	"trackferry/internal/routing"
	"trackferry/internal/store"
	"trackferry/internal/stream"
)

// A folder asked for by voice goes on as the speaker is set to: mixed in shuffle, as one put on
// from the page, and in its own order otherwise or when the words ask for that.
func TestVoiceFolderFollowsThePlayMode(t *testing.T) {
	const n = 60
	d, sp, _, _ := queueSetup(t)
	ctx := context.Background()
	dir := t.TempDir()
	if err := os.MkdirAll(filepath.Join(dir, "华语", "故事"), 0o755); err != nil {
		t.Fatal(err)
	}
	rows := make([]store.TrackRow, n)
	for i := range rows {
		path := fmt.Sprintf("华语/%03d.mp3", i+1)
		if i >= n/2 {
			path = fmt.Sprintf("华语/故事/%03d.mp3", i+1)
		}
		rows[i] = store.TrackRow{Path: path, Title: fmt.Sprintf("虚构歌曲%03d", i+1), Format: "mp3", DurationMS: 200000}
		if err := os.WriteFile(filepath.Join(dir, filepath.FromSlash(path)), []byte{0xff, 0xfb, 0x90, 0x64}, 0o644); err != nil {
			t.Fatal(err)
		}
	}
	if err := d.Store.SaveTracks(ctx, 1, rows, nil); err != nil {
		t.Fatal(err)
	}
	lib := library.New(dir, d.Store, d.Log)
	if err := lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	shelf := &lists.Service{Lib: lib, St: d.Store, Log: d.Log}
	router := &routing.Router{Library: lib, Lists: shelf, Log: d.Log, Openable: func(string) bool { return true }}
	d.Router, d.Next, d.Streams = router, router.Next, stream.New("http://nas", dir)
	node := lib.Snapshot().FindFolders("华语")[0]
	// Left out of random music: that is about songs picked by themselves. A folder that is asked
	// for plays whole, here as from the page.
	if err := shelf.SetRandomExcluded(ctx, lists.FolderKey(lib.Snapshot().FindFolders("故事")[0].ID), true); err != nil {
		t.Fatal(err)
	}
	var order []int64
	for tr := range lib.Snapshot().FolderRows(node.ID, true, "source") {
		order = append(order, tr.ID)
	}
	if len(order) != n {
		t.Fatal(len(order))
	}
	dev, err := d.Store.Device(ctx, "d1")
	if err != nil {
		t.Fatal(err)
	}
	played := func(t *testing.T) (got []int64) {
		t.Helper()
		q := d.queued("d1")
		if q == nil {
			t.Fatal("没有建立列表")
		}
		if !slices.Equal(q.order, order) {
			t.Fatal("原来的顺序没有留下", q.order)
		}
		got = append(got, sp.last().Song.TrackID)
		if q.ids[q.pos] != got[0] {
			t.Fatal("列表指的不是正在放的那首")
		}
		for len(got) < n {
			rt, ok := d.step(q, 1, false)
			if !ok {
				break
			}
			got = append(got, rt.TrackID)
		}
		return got
	}
	// round is what plays, from the song that is on until the list has been through.
	round := func(t *testing.T, mode, say string) []int64 {
		t.Helper()
		if err := d.Store.SetSetting(ctx, settingMode+"d1", mode); err != nil {
			t.Fatal(err)
		}
		if _, err := d.Ask(ctx, dev, say); err != nil {
			t.Fatal(err)
		}
		return played(t)
	}
	from := func(at int) []int64 { return append(slices.Clone(order[at:]), order[:at]...) }
	mixed := func(t *testing.T, got []int64, at int) {
		t.Helper()
		if got[0] != order[at] {
			t.Fatal("第一首变了", got[0], order[at])
		}
		if slices.Equal(got, from(at)) {
			t.Fatal("随机时仍按目录顺序放")
		}
		sorted, all := slices.Sorted(slices.Values(got)), slices.Sorted(slices.Values(order))
		if !slices.Equal(sorted, all) {
			t.Fatal("一轮里有重复或漏掉的", got)
		}
	}

	t.Run("音箱口令存取后仍按文件夹顺序", func(t *testing.T) {
		if err := d.Store.SetSetting(ctx, settingMode+"d1", ModeShuffle); err != nil {
			t.Fatal(err)
		}
		for _, say := range []string{"顺序播放华语文件夹", "循环播放华语文件夹", "播放华语文件夹"} {
			in := intent.Spoken(say)
			now := time.Now().UnixMilli()
			c := store.Command{DeviceID: dev.DeviceID, RequestKey: say, Query: say, UpstreamMS: now, SeenMS: now,
				IntentKind: in.Kind, IntentTitle: in.Title, IntentArtist: in.Artist, IntentControl: in.Control, Stage: store.StageObserved}
			if ok, err := d.Store.AddCommand(ctx, &c); err != nil || !ok {
				t.Fatal("保存口令失败", err)
			}
			rows, err := d.Store.Commands(ctx, dev.DeviceID, 0, 1)
			if err != nil || len(rows) != 1 || rows[0].ID != c.ID {
				t.Fatal("读回口令失败", err)
			}
			d.OnCommand(ctx, rows[0], dev.Hardware, store.ModeTakeover)
			got := played(t)
			if say == "播放华语文件夹" {
				mixed(t, got, 0)
			} else if !slices.Equal(got, order) {
				t.Error(say, got)
			}
		}
	})
	t.Run("随机", func(t *testing.T) {
		mixed(t, round(t, ModeShuffle, "播放华语文件夹"), 0)
		mixed(t, round(t, ModeShuffle, "随机播放华语文件夹"), 0)
	})
	t.Run("其他方式和说了顺序的不变", func(t *testing.T) {
		for _, c := range [][2]string{{ModeLoop, "播放华语文件夹"}, {ModeOrder, "播放华语文件夹"}, {ModeOne, "播放华语文件夹"},
			{ModeShuffle, "顺序播放华语文件夹"}, {ModeShuffle, "循环播放华语文件夹"}} {
			if got := round(t, c[0], c[1]); !slices.Equal(got, order) {
				t.Fatal(c, got)
			}
		}
	})
	t.Run("顺序和循环只管这次列表", func(t *testing.T) {
		for _, say := range []string{"顺序播放华语文件夹", "循环播放华语文件夹"} {
			round(t, ModeShuffle, say)
			q := d.queued("d1")
			for i, want := range order {
				rt, ok := d.step(q, 1, false)
				if !ok || rt.TrackID != want {
					t.Errorf("%s 第二轮第 %d 首没按顺序放", say, i+1)
					break
				}
			}
			d.Drop("d1")
			if d.PlayMode(ctx, "d1") != ModeShuffle {
				t.Fatal("音箱保存的模式变了")
			}
		}
	})
	t.Run("从页面换列表不沿用口令的顺序", func(t *testing.T) {
		round(t, ModeShuffle, "顺序播放华语文件夹")
		items := make([]Item, len(order))
		for i, id := range order {
			items[i] = Item{ID: id}
		}
		if _, err := d.PlayItems(ctx, dev, "新歌单", items, 0); err != nil {
			t.Fatal(err)
		}
		mixed(t, played(t), 0)
	})
	t.Run("换成本地歌曲列表也按音箱设置随机", func(t *testing.T) {
		round(t, ModeShuffle, "循环播放华语文件夹")
		if _, err := d.PlayList(ctx, dev, "本地歌单", order, order[3]); err != nil {
			t.Fatal(err)
		}
		mixed(t, played(t), 3)
	})
	t.Run("改模式和再点随机都能覆盖顺序", func(t *testing.T) {
		if err := d.SetPlayMode(ctx, "d1", ModeOne); err != nil {
			t.Fatal(err)
		}
		if _, err := d.Ask(ctx, dev, "顺序播放华语文件夹"); err != nil {
			t.Fatal(err)
		}
		sp.last().Ended(EndPlayed)
		if sp.last().Song.TrackID != order[1] {
			t.Fatal("顺序播放仍在单曲循环")
		}
		if err := d.SetPlayMode(ctx, "d1", ModeShuffle); err != nil {
			t.Fatal(err)
		}
		mixed(t, played(t), 1)
		if err := d.SetPlayMode(ctx, "d1", ModeOne); err != nil {
			t.Fatal(err)
		}
		for _, say := range []string{"循环播放华语文件夹", "随机播放"} {
			if _, err := d.Ask(ctx, dev, say); err != nil {
				t.Fatal(err)
			}
		}
		if d.PlayMode(ctx, "d1") != ModeShuffle {
			t.Fatal("随机播放没有生效")
		}
		d.Drop("d1")
		if d.PlayMode(ctx, "d1") != ModeOne {
			t.Fatal("随机播放改了音箱保存的模式")
		}
	})
	// Remembered: the song it was left at comes first.
	remember := func(ordered bool) {
		t.Helper()
		if err := shelf.SetPlaylistListening(ctx, lists.FolderKey(node.ID), lists.Listening{Remember: true, Ordered: ordered}); err != nil {
			t.Fatal(err)
		}
		if err := shelf.RecordPlaylistProgress(ctx, lists.FolderPlaybackKey(node.ID, true), store.PlaylistProgress{TrackID: order[40], Position: 42000, SessionMS: 1, SampleMS: 1}); err != nil {
			t.Fatal(err)
		}
	}
	t.Run("续播", func(t *testing.T) {
		remember(false)
		mixed(t, round(t, ModeShuffle, "播放华语文件夹"), 40)
		if got := round(t, ModeLoop, "播放华语文件夹"); !slices.Equal(got, from(40)) {
			t.Fatal(got)
		}
	})
	t.Run("顺序续播能回上一首", func(t *testing.T) {
		remember(false)
		if err := d.Store.SetSetting(ctx, settingMode+"d1", ModeShuffle); err != nil {
			t.Fatal(err)
		}
		if _, err := d.Ask(ctx, dev, "顺序播放华语文件夹"); err != nil {
			t.Fatal(err)
		}
		if sp.last().Song.TrackID != order[40] {
			t.Fatal("没有接着上次那首放")
		}
		if err := d.Skip(ctx, "d1", -1); err != nil || sp.last().Song.TrackID != order[39] {
			t.Fatal("回不到上一首", err)
		}
	})
	t.Run("文件夹设了按顺序放", func(t *testing.T) {
		remember(true)
		if got := round(t, ModeShuffle, "播放华语文件夹"); !slices.Equal(got, order[40:]) {
			t.Fatal(got)
		}
	})
}
