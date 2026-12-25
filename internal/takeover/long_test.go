package takeover

import (
	"context"
	"fmt"
	"io"
	"log/slog"
	"runtime"
	"slices"
	"testing"
	"time"

	"trackferry/internal/live"
	"trackferry/internal/online"
	"trackferry/internal/routing"
	"trackferry/internal/store"
	"trackferry/internal/store/storetest"
	"trackferry/internal/stream"
)

// wholeLibrary is how many songs the longest library seen has.
const wholeLibrary = 171188

// longSetup has two speakers, and a list of every song of a made-up library.
func longSetup(t testing.TB) (*Dispatcher, []store.Device, []Item) {
	st := storetest.Open(t, t.TempDir())
	ctx := context.Background()
	if _, err := st.SyncDevices(ctx, []store.DiscoveredDevice{{DeviceID: "d1", Name: "一", Hardware: "LX06"}, {DeviceID: "d2", Name: "二", Hardware: "LX06"}}, time.Now()); err != nil {
		t.Fatal(err)
	}
	var devs []store.Device
	for _, id := range []string{"d1", "d2"} {
		if _, err := st.SetDeviceMode(ctx, id, store.ModeTakeover); err != nil {
			t.Fatal(err)
		}
		dev, err := st.Device(ctx, id)
		if err != nil {
			t.Fatal(err)
		}
		devs = append(devs, dev)
	}
	d := &Dispatcher{Engine: &queueStarter{}, Store: st, Live: live.New(), Log: slog.New(slog.NewTextHandler(io.Discard, nil)), Streams: stream.New("http://nas", t.TempDir()),
		Allowed: func(string) bool { return true },
		Open:    func(*routing.Route, online.Player) stream.Opener { return nil },
		Next: func(id int64, _ string) (*routing.Route, bool) {
			rt := routing.ForTest("歌", "人")
			rt.TrackID = id
			return rt, true
		}}
	items := make([]Item, wholeLibrary)
	for i := range items {
		items[i].ID = int64(i + 1)
	}
	return d, devs, items
}

// playAll starts the list at a song in a mode; 0: at none in particular.
func playAll(t testing.TB, d *Dispatcher, dev store.Device, items []Item, start int64, mode string) *queue {
	t.Helper()
	if err := d.Store.SetSetting(t.Context(), settingMode+dev.DeviceID, mode); err != nil {
		t.Fatal(err)
	}
	if _, err := d.PlayCollection(t.Context(), dev, "全部歌曲", items, int(start)-1, 0, Continuation{}); err != nil {
		t.Fatal(err)
	}
	q := d.queued(dev.DeviceID)
	d.mu.Lock()
	q.mode = mode // spares reading the setting at each of so many steps
	d.mu.Unlock()
	return q
}

func (q *queue) now() int64 { return q.ids[q.pos] }

// round steps n songs on and says each was new, seen included.
func round(t *testing.T, d *Dispatcher, q *queue, n int, seen []bool) {
	t.Helper()
	for i := range n {
		rt, ok := d.step(q, 1, false)
		if !ok {
			t.Fatal("停在第", i)
		}
		if seen[rt.TrackID] {
			t.Fatalf("第 %d 首重复了：%d", i, rt.TrackID)
		}
		seen[rt.TrackID] = true
	}
}

func TestWholeLibraryInOrder(t *testing.T) {
	d, devs, items := longSetup(t)
	q := playAll(t, d, devs[0], items, 100000, ModeOrder)
	for want := int64(100001); want <= wholeLibrary; want++ {
		if rt, ok := d.step(q, 1, false); !ok || rt.TrackID != want {
			t.Fatal(ok, want)
		}
	}
	if _, ok := d.step(q, 1, false); ok {
		t.Fatal("顺序播放到底应当停")
	}
	q.mode = ModeLoop
	if rt, ok := d.step(q, 1, false); !ok || rt.TrackID != 1 {
		t.Fatal("循环应当回到第一首")
	}
}

func TestWholeLibraryShuffledRoundLosesNothing(t *testing.T) {
	d, devs, items := longSetup(t)
	for _, start := range []int64{0, 100000} {
		q := playAll(t, d, devs[0], items, start, ModeShuffle)
		if start != 0 && q.now() != start {
			t.Fatal("没有从点的那首开始", q.now())
		}
		first := slices.Clone(q.ids[:100])
		if slices.IsSorted(first) {
			t.Fatal("没有打乱")
		}
		seen := make([]bool, wholeLibrary+1)
		seen[q.now()] = true
		round(t, d, q, wholeLibrary-1, seen)
		// The next round starts after the song just played, and is whole again.
		last := q.now()
		seen = make([]bool, wholeLibrary+1)
		seen[last] = true
		round(t, d, q, wholeLibrary-1, seen)
		if slices.Equal(first, q.ids[:100]) {
			t.Fatal("下一轮没有重新打乱")
		}
	}
}

func TestWholeLibraryPanel(t *testing.T) {
	d, devs, items := longSetup(t)
	ctx := t.Context()
	q := playAll(t, d, devs[0], items, 100000, ModeLoop)
	for _, from := range []int{0, 60, 71187, 100000, 171180, 171187, 999999} {
		l, ok := d.Listing(ctx, "d1", from, 60)
		if !ok || l.Total != wholeLibrary {
			t.Fatal(ok, l.Total)
		}
		n := min(60, max(0, wholeLibrary-1-from))
		if len(l.Songs) != n || l.Left != max(0, wholeLibrary-1-from-n) {
			t.Fatal(from, len(l.Songs), l.Left)
		}
		for i, x := range l.Songs {
			if want := int64((100000+from+i)%wholeLibrary + 1); x.ID != want {
				t.Fatal(from, i, x.ID, want)
			}
		}
	}

	// Put in, move, take out, jump.
	l, _ := d.Listing(ctx, "d1", 50000, 60)
	far := l.Songs[30]
	if !d.QueueTrack("d1", far.ID, true) {
		t.Fatal("没插进去")
	}
	if l, _ = d.Listing(ctx, "d1", 0, 60); l.Songs[0].ID != far.ID || l.Total != wholeLibrary {
		t.Fatal("插播的歌应紧跟当前这首，原位的挪走", l.Songs[0], l.Total)
	}
	gone := l.Songs[5]
	if err := d.Remove("d1", Pick{Slot: gone.Slot}); err != nil {
		t.Fatal(err)
	}
	if slices.Contains(q.ids, gone.ID) || slices.Contains(q.order, gone.ID) || len(q.ids) != wholeLibrary-1 {
		t.Fatal("没删干净")
	}
	l, _ = d.Listing(ctx, "d1", 150000, 60)
	to := l.Songs[7]
	if err := d.Jump(ctx, "d1", Pick{Slot: to.Slot}); err != nil || q.now() != to.ID {
		t.Fatal(err, q.now(), to.ID)
	}

	// Changing the way it plays keeps the song and every other one, and the order comes back.
	before := slices.Clone(q.order)
	for _, mode := range []string{ModeShuffle, ModeOne, ModeShuffle, ModeOrder} {
		if err := d.SetPlayMode(ctx, "d1", mode); err != nil {
			t.Fatal(err)
		}
		if q.now() != to.ID {
			t.Fatal(mode, "换了正在放的歌")
		}
		sorted, want := slices.Clone(q.ids), slices.Clone(before)
		slices.Sort(sorted)
		slices.Sort(want)
		if !slices.Equal(sorted, want) {
			t.Fatal(mode, "丢了歌或多了歌")
		}
	}
	if !slices.Equal(q.ids, before) {
		t.Fatal("原来的顺序没有回来")
	}
}

func TestWholeLibraryGoesOnElsewhere(t *testing.T) {
	d, devs, items := longSetup(t)
	q := playAll(t, d, devs[0], items, 100000, ModeShuffle)
	list, at, c := d.SnapshotContinuation("d1", Item{ID: q.now()})
	if len(list) != wholeLibrary || list[at].ID != 100000 || c.List != "全部歌曲" {
		t.Fatal(len(list), at, c.List)
	}
	if _, err := d.ReceiveContinuation(t.Context(), devs[1], list, at, time.Second, c); err != nil {
		t.Fatal(err)
	}
	got := d.queued("d2")
	if got.now() != 100000 || !slices.Equal(got.ids, q.ids) {
		t.Fatal("接过去的不是同一份列表")
	}
}

// A panel left open and paged through does not add up.
func TestPanelPagesDoNotGrowMemory(t *testing.T) {
	d, devs, items := longSetup(t)
	playAll(t, d, devs[0], items, 0, ModeShuffle)
	var a, b runtime.MemStats
	page := func(from int) {
		if l, ok := d.Listing(t.Context(), "d1", from, 60); !ok || len(l.Songs) != 60 {
			t.Fatal(from, len(l.Songs))
		}
	}
	page(0)
	runtime.GC()
	runtime.ReadMemStats(&a)
	for i := range 100 {
		page(i * 1700)
	}
	runtime.ReadMemStats(&b)
	if used := b.TotalAlloc - a.TotalAlloc; used > 8<<20 { // the whole list copied a hundred times is over 100 MB
		t.Fatalf("翻 100 次一共用了 %d MB", used>>20)
	}
	runtime.GC()
	runtime.ReadMemStats(&b)
	if b.HeapAlloc > a.HeapAlloc+4<<20 {
		t.Fatalf("留下了 %d KB", (b.HeapAlloc-a.HeapAlloc)>>10)
	}
}

func BenchmarkWholeLibrary(b *testing.B) {
	d, devs, items := longSetup(b)
	q := playAll(b, d, devs[0], items, 0, ModeLoop)
	for _, from := range []int{0, 100000} {
		b.Run(fmt.Sprint("panel/", from), func(b *testing.B) {
			b.ReportAllocs()
			for range b.N {
				d.Listing(context.Background(), "d1", from, 60)
			}
		})
	}
	b.Run("next", func(b *testing.B) {
		b.ReportAllocs()
		for range b.N {
			d.step(q, 1, false)
		}
	})
	b.Run("shuffle", func(b *testing.B) {
		b.ReportAllocs()
		for range b.N {
			_ = d.SetPlayMode(context.Background(), "d1", ModeShuffle)
		}
	})
}
