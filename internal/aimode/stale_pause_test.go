package aimode

import (
	"bytes"
	"context"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"trackferry/internal/store"
	"trackferry/internal/stream"
	"trackferry/internal/xiaomi"
)

// stalePauseSpeaker is firmware like L05B: after a stop it keeps reporting the last track as
// paused at 0, and native speech never shows up in the player status.
type stalePauseSpeaker struct {
	speak chan string
	wake  chan struct{}
}

func (f *stalePauseSpeaker) Speak(_ context.Context, _ string, text string) error {
	f.speak <- text
	return nil
}
func (f *stalePauseSpeaker) Wake(context.Context, string, string) error {
	f.wake <- struct{}{}
	return nil
}
func (*stalePauseSpeaker) PlaySpeechURL(context.Context, string, string, string, string) error {
	panic("unexpected URL")
}
func (*stalePauseSpeaker) PlayerOp(context.Context, string, string) error { return nil }
func (*stalePauseSpeaker) PlayStatus(context.Context, string) (xiaomi.PlayStatus, error) {
	return xiaomi.PlayStatus{Status: xiaomi.PlayPaused, Volume: 30, AudioID: "1000", Position: 0, Duration: 243800}, nil
}

type syncBuffer struct {
	mu sync.Mutex
	b  bytes.Buffer
}

func (w *syncBuffer) Write(p []byte) (int, error) {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.b.Write(p)
}

func (w *syncBuffer) String() string {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.b.String()
}

func TestEnteringOverStalePauseReopensMicQuickly(t *testing.T) {
	t.Parallel()
	sp := &stalePauseSpeaker{speak: make(chan string, 2), wake: make(chan struct{}, 2)}
	s, err := New(filepath.Join(t.TempDir(), "voice.json"), sp, nil, func(context.Context, string) (store.Device, error) {
		return store.Device{DeviceID: "play", Hardware: "L05B", MiotDID: "1", InAccount: true, Mode: store.ModeObserve}, nil
	})
	if err != nil {
		t.Fatal(err)
	}
	var logs syncBuffer
	s.Log = slog.New(slog.NewTextHandler(&logs, nil))
	cfg := s.View().Config
	cfg.Enabled = true
	cfg.Chat = Provider{Kind: "chat", URL: "http://127.0.0.1:1", Model: "test"}
	cfg.Devices = []DevicePrefs{{"play", true}}
	if err := s.Save(cfg); err != nil {
		t.Fatal(err)
	}
	// 以前要等满 32 秒才放弃；现在按估算时长（约 3 秒）加两次读数就该开麦。
	ctx, cancel := context.WithTimeout(t.Context(), 10*time.Second)
	defer cancel()
	defer s.Stop("play")
	if !s.Accept(ctx, "play", xiaomi.Record{Query: cfg.Phrase, Time: time.Now().UnixMilli()}) {
		t.Fatal("entering phrase not accepted")
	}
	select {
	case <-sp.speak:
	case <-ctx.Done():
		t.Fatal("entering reply never sent")
	}
	select {
	case <-sp.wake:
	case <-ctx.Done():
		t.Fatalf("mic not reopened over a stale pause; events: %+v", s.View().Events)
	}
	if out := logs.String(); !strings.Contains(out, "进入播报") || !strings.Contains(out, "预计播完") || strings.Contains(out, "=play") || strings.Contains(out, "=1000") || strings.Contains(out, "说明=") {
		t.Fatalf("turn steps missing from the run log:\n%s", out)
	}
}

func TestOnlyThisReplyCanUseItsStalePause(t *testing.T) {
	t.Parallel()
	first, second := &speechWait{}, &speechWait{}
	held := xiaomi.PlayStatus{Status: xiaomi.PlayPaused, AudioID: "1000", Duration: 243800}
	if first.quiet(held) {
		t.Fatal("unknown pause accepted")
	}
	first.paused = held
	held.Volume = 60
	if !first.quiet(held) || second.quiet(held) {
		t.Fatal("paused reading crossed replies or was invalidated by volume")
	}
	moved := held
	moved.Position = 5000
	second.paused = moved
	second.paused.Volume = 0
	if first.quiet(moved) || !first.quiet(held) || second.quiet(held) {
		t.Fatal("another reply changed the wake guard")
	}
	if first.quiet(xiaomi.PlayStatus{Status: xiaomi.PlayPlaying}) {
		t.Fatal("playing was accepted as quiet")
	}
}

func TestEnteringUsesSetVoiceAndFallsBackToNative(t *testing.T) {
	t.Parallel()
	sp := &stalePauseSpeaker{speak: make(chan string, 2), wake: make(chan struct{}, 2)}
	// streams 为 nil：外置声音合成不出可投放的音频，进入提示应退回小爱原声，而不是直接失败。
	s, err := New(filepath.Join(t.TempDir(), "voice.json"), sp, nil, func(context.Context, string) (store.Device, error) {
		return store.Device{DeviceID: "play", Hardware: "L05B", MiotDID: "1", InAccount: true, Mode: store.ModeObserve}, nil
	})
	if err != nil {
		t.Fatal(err)
	}
	cfg := s.View().Config
	cfg.Enabled = true
	cfg.Chat = Provider{Kind: "chat", URL: "http://127.0.0.1:1", Model: "test"}
	cfg.Speech = Voice{Provider: Provider{Kind: "mimo", URL: "http://127.0.0.1:1", Model: "test"}}
	cfg.Fallback = "xiaoai"
	cfg.Devices = []DevicePrefs{{"play", true}}
	if err := s.Save(cfg); err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(t.Context(), 10*time.Second)
	defer cancel()
	defer s.Stop("play")
	if !s.Accept(ctx, "play", xiaomi.Record{Query: cfg.Phrase, Time: time.Now().UnixMilli()}) {
		t.Fatal("entering phrase not accepted")
	}
	select {
	case <-sp.speak:
	case <-ctx.Done():
		t.Fatalf("no native fallback for the entering reply; events: %+v", s.View().Events)
	}
	stages := map[string]bool{}
	for _, e := range s.View().Events {
		stages[e.Stage+"/"+e.Note] = true
	}
	if !stages["进入播报/用设置的播报声音回复「已进入」"] || !stages["备用声音/主声音未开始播放，切换备用声音"] {
		t.Fatalf("events: %+v", s.View().Events)
	}
}

type externalPauseSpeaker struct{ adaptiveSpeechSpeaker }

func (sp *externalPauseSpeaker) PlayStatus(context.Context, string) (xiaomi.PlayStatus, error) {
	return xiaomi.PlayStatus{Status: xiaomi.PlayPaused, AudioID: "fiction", Duration: 243800, Position: 0, Volume: 32}, nil
}
func TestExternalSpeechReopensMicOverStalePause(t *testing.T) {
	t.Parallel()
	tts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var buf [384]byte
		copy(buf[0:], []byte{0xff, 0xf3, 0x84, 0xc4})
		copy(buf[192:], []byte{0xff, 0xf3, 0x84, 0xc4})
		w.Header().Set("Content-Type", "audio/mpeg")
		_, _ = w.Write(buf[:])
	}))
	defer tts.Close()
	streams := stream.New("http://127.0.0.1:18561", t.TempDir())
	sp := &externalPauseSpeaker{adaptiveSpeechSpeaker{streams: streams, allow: func(string, string) bool { return true }, fakeSpeaker: fakeSpeaker{wake: make(chan struct{}, 2), speak: make(chan string, 2)}}}
	s, err := New(filepath.Join(t.TempDir(), "voice.json"), sp, streams, func(context.Context, string) (store.Device, error) {
		return store.Device{DeviceID: "fake", Hardware: "L05B", MiotDID: "1", InAccount: true, Mode: store.ModeObserve}, nil
	})
	if err != nil {
		t.Fatal(err)
	}
	cfg := s.View().Config
	cfg.Enabled = true
	cfg.Chat = Provider{Kind: "chat", URL: tts.URL, Model: "test"}
	cfg.Speech = Voice{Provider: Provider{Kind: "speech", URL: tts.URL, Model: "tts-1", Key: "mock"}, Voice: "alloy"}
	cfg.Devices = []DevicePrefs{{"fake", true}}
	if err := s.Save(cfg); err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(t.Context(), 10*time.Second)
	defer cancel()
	defer s.Stop("fake")
	start := time.Now()
	if !s.Accept(ctx, "fake", xiaomi.Record{Query: cfg.Phrase, Time: start.UnixMilli()}) {
		t.Fatal("rejected")
	}
	select {
	case <-sp.wake:
		if len(sp.snapshotCalls()) == 0 || len(sp.speak) > 0 {
			t.Fatal("expected synthesized speech, no native fallback")
		}
	case <-ctx.Done():
		t.Fatalf("no wake after external speech: %+v", s.View().Events)
	}
}

func TestEnteringRespectsDisabledFallback(t *testing.T) {
	t.Parallel()
	sp := &stalePauseSpeaker{speak: make(chan string, 2), wake: make(chan struct{}, 2)}
	// streams 为 nil：外置声音合成不出可投放的音频，关闭备用声音时应报告失败。
	s, err := New(filepath.Join(t.TempDir(), "voice.json"), sp, nil, func(context.Context, string) (store.Device, error) {
		return store.Device{DeviceID: "play", Hardware: "L05B", MiotDID: "1", InAccount: true, Mode: store.ModeObserve}, nil
	})
	if err != nil {
		t.Fatal(err)
	}
	cfg := s.View().Config
	cfg.Enabled = true
	cfg.Chat = Provider{Kind: "chat", URL: "http://127.0.0.1:1", Model: "test"}
	cfg.Speech = Voice{Provider: Provider{Kind: "mimo", URL: "http://127.0.0.1:1", Model: "test"}}
	cfg.Fallback = ""
	cfg.Devices = []DevicePrefs{{"play", true}}
	if err := s.Save(cfg); err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(t.Context(), 10*time.Second)
	defer cancel()
	defer s.Stop("play")
	if !s.Accept(ctx, "play", xiaomi.Record{Query: cfg.Phrase, Time: time.Now().UnixMilli()}) {
		t.Fatal("entering phrase not accepted")
	}
	for deadline := time.Now().Add(3 * time.Second); time.Now().Before(deadline); time.Sleep(10 * time.Millisecond) {
		for _, e := range s.View().Events {
			if e.Stage == "备用声音" {
				t.Fatal("unexpected native fallback")
			}
			if e.Stage == "播报失败" {
				return
			}
		}
	}
	t.Fatal("expected synthesis failure")
}

type idleSpeaker struct{ stalePauseSpeaker }

func (*idleSpeaker) PlayStatus(context.Context, string) (xiaomi.PlayStatus, error) {
	return xiaomi.PlayStatus{}, nil
}

// 主声音投放失败后换备用声音：上一次记下的暂停读数不能算作这一次播完。
func TestResubmittingForgetsTheEarlierPause(t *testing.T) {
	t.Parallel()
	s, err := New(filepath.Join(t.TempDir(), "voice.json"), &idleSpeaker{}, nil, nil)
	if err != nil {
		t.Fatal(err)
	}
	held := xiaomi.PlayStatus{Status: xiaomi.PlayPaused, AudioID: "1000", Duration: 243800}
	wait := &speechWait{paused: held}
	sent := false
	if err := s.submitSpeech(t.Context(), store.Device{DeviceID: "play"}, wait, false, func(string, string) {}, func() error { sent = true; return nil }); err != nil || !sent {
		t.Fatalf("sent %v, err %v", sent, err)
	}
	if wait.quiet(held) {
		t.Fatal("the fallback voice kept the first voice's paused reading")
	}
}
