package cast

import (
	"context"
	"io"
	"log/slog"
	"runtime"
	"slices"
	"testing"
	"time"

	"trackferry/internal/tv"
)

// wholeLibrary is how many songs the longest library seen has.
const wholeLibrary = 171188

func longPlayer(f Renderer, remote *tv.Remote) (*player, []tv.Ref) {
	items := make([]tv.Ref, wholeLibrary)
	for i := range items {
		items[i] = tv.Ref{ID: int64(i + 1)}
	}
	prepare := func(context.Context, tv.Ref) (Media, error) { return Media{URL: "u"}, nil }
	return newPlayer("dlna-long", "音响", f, remote, prepare, slog.New(slog.NewTextHandler(io.Discard, nil))), items
}

func TestWholeLibraryOnACastDevice(t *testing.T) {
	ctx := context.Background()
	p, items := longPlayer(&fakeRenderer{state: Stopped}, nil)
	do := func(c tv.Command) {
		t.Helper()
		if err := p.do(ctx, c); err != nil {
			t.Fatal(c.Action, err)
		}
	}
	now := func() int64 { return p.queue[p.index].ID }
	do(tv.Command{Action: "load", Items: items, Index: 99999, Mode: "order"})
	for want := int64(100001); want <= wholeLibrary; want++ {
		if p.index = p.after(p.index, true); now() != want {
			t.Fatal(now(), want)
		}
	}
	if p.ended(ctx); !p.finished || now() != wholeLibrary {
		t.Fatal("顺序播放到底应当停")
	}

	do(tv.Command{Action: "load", Items: items, Index: 99999, Mode: "shuffle"})
	if now() != 100000 {
		t.Fatal("没有从点的那首开始", now())
	}
	for range 2 { // every song once, then all of them again after the last one
		seen := make([]bool, wholeLibrary+1)
		seen[now()] = true
		for i := range wholeLibrary - 1 {
			p.index = p.after(p.index, true)
			if seen[now()] {
				t.Fatalf("第 %d 首重复了：%d", i, now())
			}
			seen[now()] = true
		}
	}

	// What was reported stays as it was, whatever is done to the list after.
	reported := p.playback().Queue
	was := slices.Clone(reported)
	do(tv.Command{Action: "jump", Index: 90000})
	do(tv.Command{Action: "insert", Items: []tv.Ref{{ID: 900001}}, QueueMode: "next"})
	if p.queue[90001].ID != 900001 || p.queue[90002] != was[90001] || len(p.queue) != wholeLibrary+1 {
		t.Fatal("插播的位置不对")
	}
	do(tv.Command{Action: "remove", Index: 90001})
	do(tv.Command{Action: "remove", Index: 5})
	gone := was[5].ID
	on := now()
	do(tv.Command{Action: "mode", Mode: "loop"})
	if now() != on {
		t.Fatal("换播放方式换了正在放的歌")
	}
	back := slices.DeleteFunc(slices.Clone(items), func(r tv.Ref) bool { return r.ID == gone })
	if !slices.Equal(p.queue, back) {
		t.Fatal("原来的顺序没有回来")
	}
	if !slices.Equal(reported, was) {
		t.Fatal("已经报出去的列表被改了")
	}
}

// Ten minutes of reports, with songs ending on the way: nothing piles up.
func TestLongCastListDoesNotGrowMemory(t *testing.T) {
	fast(t)
	tickEvery = time.Millisecond // a report a second, a thousand times as fast
	remote := tv.NewRemote()
	f := &fakeRenderer{state: Stopped}
	p, items := longPlayer(f, remote)
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	defer func() { cancel(); <-done }()
	go func() { p.run(ctx); close(done) }()
	waitFor(t, "online", func() bool { _, on := remote.State(p.id, false); return on })
	if _, err := remote.Submit(p.id, tv.Command{Action: "load", Items: items, Index: 100, Mode: "loop"}); err != nil {
		t.Fatal(err)
	}
	at := func() tv.Playback { pb, _ := remote.State(p.id, false); return pb }
	waitFor(t, "plays", func() bool { pb := at(); return pb.Phase == "playing" && pb.Index == 100 })
	var a, b runtime.MemStats
	runtime.GC()
	runtime.ReadMemStats(&a)
	for song := 1; song <= 3; song++ { // three songs of some 200 seconds
		time.Sleep(200 * tickEvery)
		f.set(Stopped)
		waitFor(t, "the next song", func() bool { pb := at(); return pb.Phase == "playing" && pb.Index == 100+song })
	}
	runtime.ReadMemStats(&b)
	if used := b.TotalAlloc - a.TotalAlloc; used > 32<<20 { // one copy of the list is about 10 MB
		t.Fatalf("一共用了 %d MB", used>>20)
	}
	runtime.GC()
	runtime.ReadMemStats(&b)
	if b.HeapAlloc > a.HeapAlloc+4<<20 {
		t.Fatalf("留下了 %d KB", (b.HeapAlloc-a.HeapAlloc)>>10)
	}
}

func BenchmarkWholeLibrary(b *testing.B) {
	p, items := longPlayer(nil, nil)
	p.queue = items
	b.Run("report", func(b *testing.B) {
		b.ReportAllocs()
		for range b.N {
			p.playback()
		}
	})
	b.Run("shuffle", func(b *testing.B) {
		b.ReportAllocs()
		for range b.N {
			p.arrange(5, true)
		}
	})
	b.Run("back", func(b *testing.B) {
		b.ReportAllocs()
		for range b.N {
			b.StopTimer()
			p.arrange(5, true)
			b.StartTimer()
			p.arrange(0, false)
		}
	})
}
