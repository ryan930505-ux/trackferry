package cast

import (
	"context"
	"fmt"
	"io"
	"log/slog"
	"strings"
	"testing"
	"time"

	"trackferry/internal/tv"
)

// The same operations on five songs give what they always gave: want was recorded before long
// lists were let through (1.30.0).
func TestShortCastListStaysAsItWas(t *testing.T) {
	fast(t)
	f := &fakeRenderer{state: Stopped}
	prepare := func(_ context.Context, ref tv.Ref) (Media, error) {
		return Media{URL: ref.Title, Title: ref.Title}, nil
	}
	p := newPlayer("dlna-s", "音响", f, tv.NewRemote(), prepare, slog.New(slog.NewTextHandler(io.Discard, nil)))
	var items []tv.Ref
	for i := range 5 {
		items = append(items, tv.Ref{ID: int64(i + 1), Title: fmt.Sprint(i + 1)})
	}
	song := func(id int64) []tv.Ref { return []tv.Ref{{ID: id, Title: fmt.Sprint(id)}} }
	var got []string
	note := func(what string, err error) {
		p.mu.Lock()
		pb := p.playback()
		p.mu.Unlock()
		var ids []string
		for _, r := range pb.Queue {
			ids = append(ids, r.Title)
		}
		got = append(got, fmt.Sprintf("%s: %s @%d/%d %s %s %v", what, strings.Join(ids, " "), pb.Index, pb.Count, pb.Mode, pb.Phase, err))
	}
	for _, c := range []tv.Command{
		{Action: "load", Items: items, Index: 2, Mode: "order"},
		{Action: "next"}, {Action: "next"}, {Action: "next"}, {Action: "previous"},
		{Action: "mode", Mode: "loop"},
		{Action: "insert", Items: song(8), QueueMode: "next"},
		{Action: "insert", Items: song(9), QueueMode: "last"},
		{Action: "insert", Items: song(8), QueueMode: "next"},
		{Action: "next"},
		{Action: "remove", Index: 0}, {Action: "remove", Index: 1}, {Action: "remove", Index: 4},
		{Action: "jump", Index: 0}, {Action: "jump", Index: 40},
		{Action: "mode", Mode: "one"}, {Action: "next"},
		{Action: "seek", Position: 9000}, {Action: "previous"},
		{Action: "load", Items: items[:1]}, {Action: "previous"},
		{Action: "load", Items: items, Index: 5},
		{Action: "stop"}, {Action: "play"},
	} {
		note(c.Action+c.Mode+c.QueueMode, p.do(context.Background(), c))
	}
	// An order kept through shuffle: what was put in stays after the song it was put after.
	_ = p.do(context.Background(), tv.Command{Action: "load", Items: items, Index: 1})
	_ = p.do(context.Background(), tv.Command{Action: "mode", Mode: "shuffle"})
	_ = p.do(context.Background(), tv.Command{Action: "insert", Items: song(8), QueueMode: "next"})
	note("back", p.do(context.Background(), tv.Command{Action: "mode", Mode: "loop"}))
	p.mode = "order"
	p.ended(context.Background())
	note("ended", nil)
	_ = p.start(context.Background(), 5, time.Duration(0))
	p.ended(context.Background())
	note("ended at the end", nil)
	if s := strings.Join(got, "\n"); s != shortWant {
		t.Fatalf("变了：\n%s", s)
	}
}

const shortWant = `loadorder: 1 2 3 4 5 @2/5 order buffering <nil>
next: 1 2 3 4 5 @3/5 order buffering <nil>
next: 1 2 3 4 5 @4/5 order buffering <nil>
next: 1 2 3 4 5 @0/5 order buffering <nil>
previous: 1 2 3 4 5 @4/5 order buffering <nil>
modeloop: 1 2 3 4 5 @4/5 loop buffering <nil>
insertnext: 1 2 3 4 5 8 @4/6 loop buffering <nil>
insertlast: 1 2 3 4 5 8 9 @4/7 loop buffering <nil>
insertnext: 1 2 3 4 5 8 8 9 @4/8 loop buffering <nil>
next: 1 2 3 4 5 8 8 9 @5/8 loop buffering <nil>
remove: 2 3 4 5 8 8 9 @4/7 loop buffering <nil>
remove: 2 4 5 8 8 9 @3/6 loop buffering <nil>
remove: 2 4 5 8 9 @3/5 loop buffering <nil>
jump: 2 4 5 8 9 @0/5 loop buffering <nil>
jump: 2 4 5 8 9 @0/5 loop buffering 曲目不在队列里
modeone: 2 4 5 8 9 @0/5 one buffering <nil>
next: 2 4 5 8 9 @1/5 one buffering <nil>
seek: 2 4 5 8 9 @1/5 one buffering <nil>
previous: 2 4 5 8 9 @1/5 one buffering <nil>
load: 1 @0/1 loop buffering <nil>
previous: 1 @0/1 loop buffering <nil>
load: 1 @0/1 loop buffering 选中的曲目不在队列里
stop: 1 @0/1 loop buffering <nil>
play: 1 @0/1 loop buffering <nil>
back: 1 2 8 3 4 5 @1/6 loop buffering <nil>
ended: 1 2 8 3 4 5 @2/6 order buffering <nil>
ended at the end: 1 2 8 3 4 5 @5/6 order ended <nil>`

// A place in the list means the song it was when it was picked, or nothing.
func TestAPlaceOfAnOlderListIsRefused(t *testing.T) {
	fast(t)
	prepare := func(context.Context, tv.Ref) (Media, error) { return Media{URL: "u"}, nil }
	p := newPlayer("dlna-p", "音响", &fakeRenderer{state: Stopped}, nil, prepare, slog.New(slog.DiscardHandler))
	ctx := context.Background()
	items := []tv.Ref{{ID: 1}, {ID: 2}, {ID: 3}, {ID: 4}}
	if err := p.do(ctx, tv.Command{Action: "load", Items: items}); err != nil {
		t.Fatal(err)
	}
	seen := p.revision
	if err := p.do(ctx, tv.Command{Action: "remove", Index: 1, Revision: seen}); err != nil {
		t.Fatal(err)
	}
	for _, action := range []string{"jump", "remove"} {
		if err := p.do(ctx, tv.Command{Action: action, Index: 2, Revision: seen}); err != tv.ErrMoved {
			t.Fatal(action, err)
		}
	}
	if err := p.do(ctx, tv.Command{Action: "jump", Index: 2, Revision: p.revision}); err != nil || p.queue[p.index].ID != 4 {
		t.Fatal(err, p.index)
	}
}
