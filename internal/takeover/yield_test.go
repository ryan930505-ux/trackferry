package takeover

import (
	"context"
	"errors"
	"testing"
	"time"
)

// A conversation ends the song for good: nothing said or reported afterwards brings it back.
func TestYieldEndsTheSongForGood(t *testing.T) {
	for _, when := range []string{"just started", "playing", "paused"} {
		t.Run(when, func(t *testing.T) {
			e, sp, _ := quick(t)
			asked := seekable(t, e, sp)
			ctx := t.Context()
			free := func() error { return e.WhileIdle("d1", func() error { return nil }) }
			if err := free(); !errors.Is(err, ErrOccupied) {
				t.Fatal("spoke over a song", err)
			}
			if when != "just started" {
				time.Sleep(fast.Guard + 50*time.Millisecond)
			}
			if when == "paused" {
				if err := e.Press(ctx, "d1", ControlPause); err != nil {
					t.Fatal(err)
				}
			}
			if ended, err := e.Yield(ctx, "d1"); !ended || err != nil {
				t.Fatal(ended, err)
			}
			if err := free(); err != nil {
				t.Fatal("the conversation cannot speak", err)
			}
			pushed := len(sp.urls())
			// Xiao AI answers something later, and the speaker reports playing meanwhile.
			for _, playing := range []string{"speech", "", "native", ""} {
				sp.mu.Lock()
				sp.playing = playing
				sp.mu.Unlock()
				e.Hear("d1", Heard{Answer: 1})
				time.Sleep(100 * time.Millisecond)
			}
			if e.Playing("d1") || len(asked) != 0 || len(sp.urls()) != pushed {
				t.Fatal("the song came back", sp.urls())
			}
		})
	}
}

func TestYieldWhileTheSongIsBeingStarted(t *testing.T) {
	e, sp, _ := setup(t)
	sp.fetchOK = false
	if _, err := e.Start(context.Background(), req(sp)); err != nil {
		t.Fatal(err)
	}
	if ended, err := e.Yield(t.Context(), "d1"); !ended || err != nil {
		t.Fatal(ended, err)
	}
	pushed := len(sp.urls())
	time.Sleep(2 * fast.Guard)
	if len(sp.urls()) != pushed || e.Playing("d1") {
		t.Fatal("pushed after the conversation took over")
	}
}

func TestYieldWithoutASong(t *testing.T) {
	e, sp, _ := quick(t)
	if ended, err := e.Yield(t.Context(), "d1"); ended || err != nil {
		t.Fatal(ended, err)
	}
	sp.mu.Lock()
	defer sp.mu.Unlock()
	if len(sp.calls) != 0 {
		t.Fatal("touched a speaker that plays nothing of ours", sp.calls)
	}
}
