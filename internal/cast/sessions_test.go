package cast

import (
	"context"
	"io"
	"log/slog"
	"slices"
	"strings"
	"testing"
	"time"

	"trackferry/internal/playlist/sessiontest"
	"trackferry/internal/tv"
)

// castPlayer 让共用用例按投屏现有的队列走一遍。
type castPlayer struct {
	t *testing.T
	p *player
	f *fakeRenderer
}

func TestSessionsDifferOnlyWhereKnown(t *testing.T) {
	fast(t)
	sessiontest.Known(t, "cast", func(t *testing.T) sessiontest.Player {
		f := &fakeRenderer{state: Stopped}
		prepare := func(_ context.Context, ref tv.Ref) (Media, error) {
			return Media{URL: ref.Title, Title: ref.Title}, nil
		}
		return &castPlayer{t, newPlayer("dlna-s", "音响", f, tv.NewRemote(), prepare, slog.New(slog.NewTextHandler(io.Discard, nil))), f}
	})
}

func (c *castPlayer) look(do string) sessiontest.Got {
	g := sessiontest.Got{Do: do, At: c.p.queue[c.p.index].Title}
	for _, r := range c.p.queue {
		g.Order = append(g.Order, r.Title)
	}
	return g
}

func refs(names string) (out []tv.Ref) {
	for _, n := range strings.Fields(names) {
		out = append(out, tv.Ref{Online: "test:" + n, Title: n})
	}
	return out
}

func (c *castPlayer) Start(s sessiontest.Start) sessiontest.Got {
	at := max(0, slices.Index(strings.Fields(s.Songs), s.At))
	if err := c.p.do(context.Background(), tv.Command{Action: "load", Items: refs(s.Songs), Index: at, Mode: s.Mode}); err != nil {
		c.t.Fatal(err)
	}
	return c.look("keep")
}

func (c *castPlayer) Do(s sessiontest.Step) sessiontest.Got {
	was, loaded := c.p.queue[c.p.index].Title, len(c.f.titles())
	cmd := tv.Command{Action: s.Op, Mode: s.Mode}
	switch s.Op {
	case "next", "mode":
	case "previous":
		c.p.last.Position = time.Duration(s.PositionMS) * time.Millisecond
	case "play_next":
		cmd = tv.Command{Action: "insert", Items: refs(s.Songs), QueueMode: "next"}
	case "append":
		cmd = tv.Command{Action: "insert", Items: refs(s.Songs)}
	case "remove":
		cmd.Index = slices.IndexFunc(c.p.queue, func(r tv.Ref) bool { return r.Title == s.Song })
	default:
		return sessiontest.Got{Do: "unsupported"}
	}
	var err error
	if s.Ended {
		c.p.ended(context.Background())
	} else {
		err = c.p.do(context.Background(), cmd)
	}
	do := "keep"
	switch {
	case err != nil:
		do = "refused"
	case len(c.f.titles()) > loaded && c.p.queue[c.p.index].Title == was:
		do = "restart"
	case len(c.f.titles()) > loaded:
		do = "play"
	case c.p.finished:
		do = "stop"
	}
	return c.look(do)
}
