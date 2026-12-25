package takeover

import (
	"context"
	"errors"
	"slices"
	"strings"
	"testing"

	"trackferry/internal/playlist/sessiontest"
	"trackferry/internal/routing"
)

// speakerPlayer 让共用用例按音箱现有的队列走一遍。
type speakerPlayer struct {
	t  *testing.T
	d  *Dispatcher
	sp *queueStarter
	q  *queue
}

func TestSessionsDifferOnlyWhereKnown(t *testing.T) {
	sessiontest.Known(t, "speaker", func(t *testing.T) sessiontest.Player {
		d, sp, _, _ := queueSetup(t)
		d.Next = func(int64, string) (*routing.Route, bool) { return routing.ForTest("歌", "人"), true }
		return &speakerPlayer{t: t, d: d, sp: sp}
	})
}

func (p *speakerPlayer) look(do string) sessiontest.Got {
	g := sessiontest.Got{Do: do, At: string(rune(p.q.ids[p.q.pos]))}
	for _, id := range p.q.ids {
		g.Order = append(g.Order, string(rune(id)))
	}
	return g
}

func (p *speakerPlayer) Start(s sessiontest.Start) sessiontest.Got {
	ctx := context.Background()
	p.d.Drop("d1")
	names := strings.Fields(s.Songs)
	items := make([]Item, len(names))
	for i, n := range names {
		items[i].ID = int64(n[0])
	}
	dev, err := p.d.Store.Device(ctx, "d1")
	if err == nil {
		err = p.d.SetPlayMode(ctx, "d1", s.Mode)
	}
	if err == nil {
		_, err = p.d.PlayItems(ctx, dev, "歌单", items, slices.Index(names, s.At))
	}
	if err != nil {
		p.t.Fatal(err)
	}
	p.q = p.d.queued("d1")
	return p.look("keep")
}

func (p *speakerPlayer) Do(s sessiontest.Step) sessiontest.Got {
	ctx := context.Background()
	was, started := p.q.ids[p.q.pos], len(p.sp.started)
	pick := func(song string) Pick {
		at := slices.Index(p.q.ids, int64(song[0]))
		return Pick{Slot: Slot{at, p.q.ids[at]}}
	}
	var err error
	switch s.Op {
	case "next":
		if s.Ended {
			p.sp.last().Ended(EndPlayed)
		} else {
			err = p.d.Skip(ctx, "d1", 1)
		}
	case "previous":
		err = p.d.Skip(ctx, "d1", -1)
	case "play_next", "append":
		p.d.QueueTrack("d1", int64(s.Songs[0]), s.Op == "play_next")
	case "remove":
		if x := pick(s.Song); x.At == p.q.pos {
			err = p.d.RemoveCurrent(ctx, "d1")
		} else {
			err = p.d.Remove("d1", x)
		}
	case "mode":
		err = p.d.SetPlayMode(ctx, "d1", s.Mode)
	default:
		return sessiontest.Got{Do: "unsupported"}
	}
	if err != nil && !errors.Is(err, ErrNoSong) {
		p.t.Fatal(err)
	}
	do := "keep"
	switch {
	case len(p.sp.started) > started && p.q.ids[p.q.pos] == was:
		do = "restart"
	case len(p.sp.started) > started:
		do = "play"
	case err != nil || p.d.queued("d1") == nil:
		do = "stop"
	}
	return p.look(do)
}
