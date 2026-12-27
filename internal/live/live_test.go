package live

import (
	"context"
	"strings"
	"testing"
)

func TestFlowReachesWatchers(t *testing.T) {
	t.Parallel()
	var none *Hub
	none.Pulse(Pulse{})
	none.Begin(Flow{}).Layer("library", 1)
	From(context.Background()).Done("")

	h := New()
	tr := h.Begin(Flow{Kind: "command", Said: "播放晴天"})
	ch, stop := h.Subscribe()
	if m := string(<-ch); !strings.HasPrefix(m, "event: hello") || !strings.Contains(m, "播放晴天") {
		t.Fatalf("a newcomer sees what is going on: %s", m)
	}
	tr.Layer("library", map[string]string{"state": "asking"})
	if m := string(<-ch); !strings.HasPrefix(m, "event: flow") || !strings.Contains(m, "asking") {
		t.Fatal(m)
	}
	if !h.Watching() {
		t.Fatal("watching")
	}
	stop()
	stop()
	if h.Watching() {
		t.Fatal("still watching")
	}
}

func TestSlowWatcherIsDropped(t *testing.T) {
	t.Parallel()
	h := New()
	ch, stop := h.Subscribe()
	defer stop()
	for range 200 {
		h.Pulse(Pulse{DeviceID: "d"})
	}
	if h.Watching() {
		t.Fatal("a reader that stopped reading must not hold anything up")
	}
	for range ch {
	}
}

func TestSongsThatFollowKeepWhatWasAskedFor(t *testing.T) {
	t.Parallel()
	h := New()
	h.Begin(Flow{Kind: "command", Said: "播放夜渡潮声"}).Done("")
	h.Begin(Flow{Kind: "try", Said: "试一句"}).Done("")
	for range 100 {
		for _, dev := range []string{"d1", "d2", "d3"} {
			h.Begin(Flow{Kind: "push", DeviceID: dev, Auto: true}).Done("")
		}
	}
	flows := h.Flows()
	if len(flows) != 2+keep || flows[0].Said != "播放夜渡潮声" || flows[1].Said != "试一句" {
		t.Fatalf("%d %+v", len(flows), flows[:2])
	}
	for range 100 {
		h.Begin(Flow{Kind: "command"}).Done("")
	}
	if n := len(h.Flows()); n != 2*keep {
		t.Fatal("requests are still limited", n)
	}
}
