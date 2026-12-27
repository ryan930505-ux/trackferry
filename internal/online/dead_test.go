package online

import (
	"context"
	"errors"
	"io"
	"log/slog"
	"testing"
	"testing/synctest"
	"time"
)

func TestDeadSongsAreRemembered(t *testing.T) {
	t.Parallel()
	p := platform{kuwo: kuwo(kitem("1", "晴天", "周杰伦", 1)), migu: `[]`, size: full}
	s := p.start(t)
	key := NameKey("晴天", "周杰伦")
	if _, err := s.TakeOr(context.Background(), key, "", ""); !errors.Is(err, ErrUnplayable) {
		t.Fatalf("members only, nowhere else: %v", err)
	}
	if why, dead := s.Dead("kuwo:9", "晴天 ", "周杰伦"); !dead || why == "" {
		t.Fatal("the same title and singer is known not to play")
	}
	p.kuwo = kuwo(kitem("1", "晴天", "周杰伦", 0))
	if _, err := s.TakeOr(context.Background(), key, "", ""); !errors.Is(err, ErrUnplayable) {
		t.Fatalf("not asked again for half a day: %v", err)
	}
	if f, err := s.TakeOr(Fresh(context.Background()), key, "", ""); err != nil || f == nil {
		t.Fatalf("picked by hand it is asked again: %v", err)
	}
	if _, dead := s.Dead(key, "", ""); dead {
		t.Fatal("played: no longer marked")
	}
	s.markDead(key, "", "", "x")
	s.SetEnabled("migu", true)
	if _, dead := s.Dead(key, "", ""); dead {
		t.Fatal("a platform switched on: forgotten")
	}
}

func TestUnsureFailuresAreNotRemembered(t *testing.T) {
	t.Parallel()
	p := platform{kuwo: "500", migu: `[]`}
	s := p.start(t)
	key := NameKey("晴天", "周杰伦")
	if _, err := s.TakeOr(context.Background(), key, "", ""); err == nil || errors.Is(err, ErrUnplayable) {
		t.Fatalf("a platform down says nothing of the song: %v", err)
	}
	if _, dead := s.Dead(key, "", ""); dead {
		t.Fatal("marked")
	}
}

func TestNextSongIsGotReady(t *testing.T) {
	t.Parallel()
	p := platform{kuwo: kuwo(kitem("1", "晴天", "周杰伦", 0)), migu: `[]`, size: full}
	s := p.start(t)
	now, next := NameKey("七里香", "周杰伦"), NameKey("晴天", "周杰伦")
	s.Follow([]Want{{Key: now}, {Key: next}})
	s.Ahead(now)
	deadline := time.Now().Add(5 * time.Second)
	for {
		s.ahead.mu.Lock()
		_, ok := s.ahead.ready[next]
		s.ahead.mu.Unlock()
		if ok {
			break
		}
		if time.Now().After(deadline) {
			t.Fatal("not got ready")
		}
		time.Sleep(20 * time.Millisecond)
	}
	if got := s.Prepared(next, "", ""); got.State != "ready" || got.As == nil || got.As.Source != "kuwo" {
		t.Fatalf("prepared %+v", got)
	}
	p.kuwo = "500" // what is ready is used without asking
	if f, err := s.TakeOr(context.Background(), next, "", ""); err != nil || f == nil {
		t.Fatalf("%v", err)
	}
	if s.readyOne(next) != nil {
		t.Fatal("used once")
	}
}

func TestDeadNextIsSteppedOver(t *testing.T) {
	t.Parallel()
	p := platform{kuwo: kuwo(kitem("1", "晴天", "周杰伦", 1)), migu: `[]`, size: full}
	s := p.start(t)
	a, b, c := NameKey("a", ""), NameKey("晴天", "周杰伦"), NameKey("稻香", "周杰伦")
	s.Follow([]Want{{Key: a}, {Key: b}, {Key: c}})
	s.Ahead(a)
	deadline := time.Now().Add(5 * time.Second)
	for {
		_, deadB := s.Dead(b, "", "")
		_, deadC := s.Dead(c, "", "")
		if deadB && deadC { // b found not to play, and so c asked next (the fake has only a members' song)
			return
		}
		if time.Now().After(deadline) {
			t.Fatalf("b %v c %v", deadB, deadC)
		}
		time.Sleep(20 * time.Millisecond)
	}
}

func TestTwoSongsAreGotReady(t *testing.T) {
	t.Parallel()
	p := platform{kuwo: kuwo(kitem("1", "晴天", "周杰伦", 0), kitem("2", "稻香", "周杰伦", 0)), migu: `[]`, size: full}
	s := p.start(t)
	a, b, c := NameKey("七里香", "周杰伦"), NameKey("晴天", "周杰伦"), NameKey("稻香", "周杰伦")
	s.Follow([]Want{{Key: a}, {Key: b}, {Key: c}})
	s.Ahead(a)
	deadline := time.Now().Add(5 * time.Second)
	for s.Prepared(b, "", "").State != "ready" || s.Prepared(c, "", "").State != "ready" {
		if time.Now().After(deadline) {
			t.Fatalf("b %+v c %+v", s.Prepared(b, "", ""), s.Prepared(c, "", ""))
		}
		time.Sleep(20 * time.Millisecond)
	}
}

// 列表靠这个版本号认出「能放／不能放」变了：每种变化都要变，没变化时不动，到期也算。
func TestDeadRevision(t *testing.T) {
	t.Parallel()
	synctest.Test(t, func(t *testing.T) {
		s := New(slog.New(slog.NewTextHandler(io.Discard, nil)), nil)
		was := s.DeadRevision()
		changed := func(want bool, what string) {
			t.Helper()
			now := s.DeadRevision()
			if (now != was) != want {
				t.Fatal(what, was, now)
			}
			was = now
		}
		s.clearDead("kuwo:1", "甲", "乙")
		s.forgetDead()
		changed(false, "本来就没有")
		s.markDead("kuwo:1", "甲", "乙", "没有版权")
		changed(true, "记下")
		time.Sleep(time.Hour)
		s.markDead("kuwo:1", "甲", "乙", "没有版权")
		s.markDead("kuwo:2", "丙", "丁", "没有版权")
		changed(true, "又一首")
		s.clearDead("kuwo:2", "丙", "丁")
		changed(true, "又能放了")
		s.markDead("kuwo:1", "甲", "乙", "没有版权")
		changed(false, "再记一次同样的")
		time.Sleep(deadFor - time.Minute)
		changed(false, "还没到期")
		if _, dead := s.Dead("kuwo:1", "", ""); !dead {
			t.Fatal("提前忘了")
		}
		time.Sleep(2 * time.Minute)
		if _, dead := s.Dead("kuwo:1", "", ""); dead {
			t.Fatal("到期还记着")
		}
		changed(true, "到期")
		s.markDead("kuwo:3", "", "", "x")
		changed(true, "到期后再记")
		s.forgetDead()
		changed(true, "全忘掉")
	})
}
