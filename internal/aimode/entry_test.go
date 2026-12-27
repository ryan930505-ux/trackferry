package aimode

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"trackferry/internal/store"
	"trackferry/internal/stream"
	"trackferry/internal/xiaomi"
)

// Some original firmware reports the native reply before the AI announcement, and idle as
// paused with no track once speech has finished. Exercise both through the actual entry path.
type entrySpeaker struct {
	fakeSpeaker
	nativeBusy atomic.Bool
	sticky     atomic.Bool
}

func (s *entrySpeaker) PlayStatus(ctx context.Context, id string) (xiaomi.PlayStatus, error) {
	if s.sticky.Load() || s.nativeBusy.Swap(false) {
		return xiaomi.PlayStatus{Status: xiaomi.PlayPlaying, Position: -1}, nil
	}
	status, err := s.fakeSpeaker.PlayStatus(ctx, id)
	if status.Status == 0 {
		status.Status, status.Position = xiaomi.PlayPaused, -1
	}
	return status, err
}

func (s *entrySpeaker) Speak(ctx context.Context, id, text string) error {
	s.sticky.Store(false)
	return s.fakeSpeaker.Speak(ctx, id, text)
}

func TestEntryAnnouncesAndListensForFirstQuestionWithoutContinuousMode(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct {
		name, hardware string
		canWake        bool
		sticky         bool
		answerTypes    []string
	}{
		{"remote wake", "LX06", true, false, []string{"TTS"}},
		{"manual wake", "unknown", false, false, nil},
		{"mixed response and anonymous playback", "LX06", true, true, []string{"TTS", "AUDIO", "ACTION"}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			sp := &entrySpeaker{fakeSpeaker: fakeSpeaker{speak: make(chan string, 4), wake: make(chan struct{}, 2)}}
			sp.nativeBusy.Store(true)
			sp.sticky.Store(tc.sticky)
			var modelCalls atomic.Int32
			server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
				modelCalls.Add(1)
				fmt.Fprint(w, `{"choices":[{"message":{"content":"模型答复"}}]}`)
			}))
			defer server.Close()
			s, err := New(filepath.Join(t.TempDir(), "ai.json"), sp, nil, func(context.Context, string) (store.Device, error) {
				return store.Device{DeviceID: "speaker", Hardware: tc.hardware, MiotDID: "1", InAccount: true, Mode: store.ModeObserve}, nil
			})
			if err != nil {
				t.Fatal(err)
			}
			var interrupts atomic.Int32
			s.InterruptVoice = func(_ context.Context, id string) (bool, error) {
				if id != "speaker" || interrupts.Load() == 0 && modelCalls.Load() != 0 {
					t.Error("native suppression used another speaker or waited for the model")
				}
				interrupts.Add(1)
				return sp.nativeBusy.Swap(false) || sp.sticky.Load(), nil
			}
			cfg := s.View().Config
			cfg.Enabled = true
			cfg.Chat = Provider{Kind: "chat", URL: server.URL, Model: "fixture"}
			cfg.Devices = []DevicePrefs{{ID: "speaker"}}
			if err := s.Save(cfg); err != nil {
				t.Fatal(err)
			}
			ctx, cancel := context.WithTimeout(t.Context(), 8*time.Second)
			defer cancel()
			await := func(stage string) {
				t.Helper()
				for {
					events := s.View().Events
					if len(events) > 0 && events[len(events)-1].Stage == stage {
						return
					}
					select {
					case <-ctx.Done():
						t.Fatalf("no %s: %+v", stage, events)
					case <-time.After(5 * time.Millisecond):
					}
				}
			}
			voice := func(id, query string) bool {
				return s.Accept(ctx, id, xiaomi.Record{Query: query, Time: time.Now().UnixMilli(), AnswerTypes: tc.answerTypes})
			}
			if !voice("speaker", "小爱同学，超级变化形态。") {
				t.Fatal("entry ignored")
			}
			select {
			case greeting := <-sp.speak:
				if greeting != "已进入。" || modelCalls.Load() != 0 || interrupts.Load() != 1 {
					t.Fatalf("greeting %q invoked model %d times", greeting, modelCalls.Load())
				}
			case <-ctx.Done():
				t.Fatal("no greeting after native reply")
			}
			await("等待首问")
			if tc.sticky {
				events := s.View().Events
				if !slices.ContainsFunc(events, func(event Event) bool { return event.Stage == "接管播报" }) {
					t.Fatal(events)
				}
				sp.sticky.Store(true)
			}
			if (len(sp.wake) != 0) != tc.canWake {
				t.Fatalf("unexpected wake count %d", len(sp.wake))
			}
			if voice("another", "黑胶为什么有底噪？") || !voice("speaker", "黑胶为什么有底噪？") {
				t.Fatal("first question did not reach the correct session")
			}
			select {
			case answer := <-sp.speak:
				if answer != "模型答复" {
					t.Fatal(answer)
				}
			case <-ctx.Done():
				t.Fatal("no answer to first question")
			}
			await("结束")
			if voice("speaker", "然后呢？") || modelCalls.Load() != 1 || interrupts.Load() != 2 {
				t.Fatal("single-question session remained armed after reply")
			}
		})
	}
}

func TestPausedWithTrackIsStillBusy(t *testing.T) {
	t.Parallel()
	for _, status := range []xiaomi.PlayStatus{
		{Status: xiaomi.PlayPlaying},
		{Status: xiaomi.PlayPaused, AudioID: "existing track"},
		{Status: xiaomi.PlayPaused, Duration: 1000},
	} {
		if speakerIdle(status) {
			t.Fatalf("accepted busy speaker: %+v", status)
		}
	}
}

// L05C keeps reporting "paused" with the last track long after it went quiet; a preview must
// still be spoken instead of waiting for a change that never comes.
type staleSpeaker struct {
	fakeSpeaker
	reads atomic.Int32
}

func (s *staleSpeaker) PlayStatus(context.Context, string) (xiaomi.PlayStatus, error) {
	s.reads.Add(1)
	return xiaomi.PlayStatus{Status: xiaomi.PlayPaused, AudioID: "8817", Position: 12000, Duration: 180000}, nil
}

func TestStaleQuietPauseStillGetsSpoken(t *testing.T) {
	t.Parallel()
	sp := &staleSpeaker{fakeSpeaker: fakeSpeaker{speak: make(chan string, 1), wake: make(chan struct{}, 1)}}
	s, err := New(filepath.Join(t.TempDir(), "ai.json"), sp, nil, func(context.Context, string) (store.Device, error) {
		return store.Device{DeviceID: "speaker", Hardware: "L05C", InAccount: true}, nil
	})
	if err != nil {
		t.Fatal(err)
	}
	start := time.Now()
	if err := s.Preview(t.Context(), "speaker", Voice{Provider: Provider{Kind: "xiaoai"}}, "测试播报"); err != nil {
		t.Fatal(err)
	}
	if got := <-sp.speak; got != "测试播报" || time.Since(start) > 3*time.Second || sp.reads.Load() < 3 {
		t.Fatalf("stale pause handled badly: %q after %s, %d reads", got, time.Since(start), sp.reads.Load())
	}
}

func TestDescribeStatusNamesEveryField(t *testing.T) {
	t.Parallel()
	got := describeStatus(xiaomi.PlayStatus{Status: xiaomi.PlayPaused, AudioID: "8817", Position: 12000, Duration: 180000})
	if got != "状态 2 暂停，曲目 8817，进度 12.0 秒，时长 180.0 秒" {
		t.Fatal(got)
	}
}

type adaptiveSpeechSpeaker struct {
	fakeSpeaker
	mu      sync.Mutex
	calls   []string
	streams *stream.Server
	refuse  map[string]error // playAPI -> error
	allow   func(playAPI, rawURL string) bool
}

func (s *adaptiveSpeechSpeaker) PlayURLWithAPI(_ context.Context, _, playAPI, rawURL, _ string) error {
	s.mu.Lock()
	s.calls = append(s.calls, playAPI+"@"+rawURL)
	err := s.refuse[playAPI]
	allow := s.allow
	s.mu.Unlock()
	if err != nil {
		return err
	}
	if allow != nil && allow(playAPI, rawURL) {
		idx := strings.Index(rawURL, "/stream/")
		if idx >= 0 {
			path := rawURL[idx:]
			go func() {
				rec := httptest.NewRecorder()
				s.streams.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, path, nil))
			}()
		}
	}
	return nil
}

func (s *adaptiveSpeechSpeaker) snapshotCalls() []string {
	s.mu.Lock()
	defer s.mu.Unlock()
	out := append([]string(nil), s.calls...)
	s.calls = nil
	return out
}

func TestSpeechAdaptiveRouteAndPlayAPI(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { st.Close() })
	if _, err := st.SyncDevices(ctx, []store.DiscoveredDevice{
		{DeviceID: "d-route", Name: "书房", Hardware: "L05B", Presence: "online"},
		{DeviceID: "d-refuse", Name: "客厅", Hardware: "L05B", Presence: "online"},
		{DeviceID: "d-silent", Name: "卧室", Hardware: "L05B", Presence: "online"},
		{DeviceID: "d-stereo", Name: "主箱", Hardware: "L05B", Presence: "online"},
		{DeviceID: "d-peer", Name: "副箱", Hardware: "L05B", Presence: "online"},
	}, time.Now()); err != nil {
		t.Fatal(err)
	}

	// 本地假 TTS 服务，返回合法最小 MP3 帧。
	tts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var buf [384]byte
		copy(buf[0:], []byte{0xff, 0xf3, 0x84, 0xc4})
		copy(buf[192:], []byte{0xff, 0xf3, 0x84, 0xc4})
		w.Header().Set("Content-Type", "audio/mpeg")
		_, _ = w.Write(buf[:])
	}))
	defer tts.Close()

	streams := stream.New("http://home.local:18561", t.TempDir())
	streams.SetBases("http://home.local:18561", "http://away.example:18561", "")

	sp := &adaptiveSpeechSpeaker{streams: streams}
	svc, err := New(filepath.Join(t.TempDir(), "ai.json"), sp, streams, st.Device)
	if err != nil {
		t.Fatal(err)
	}
	svc.Store = st
	svc.fetchWait = 60 * time.Millisecond
	voice := Voice{Provider: Provider{Kind: "speech", URL: tts.URL, Model: "tts-1", Key: "k"}, Voice: "alloy"}

	// 1. 双地址下主线路不可达，先切备选线路（保留主接口），连续两次切通后记住 away，第三次直推 away。
	sp.allow = func(playAPI, rawURL string) bool {
		return playAPI == xiaomi.PlayAPIMusic && strings.HasPrefix(rawURL, "http://away.example:18561/")
	}
	for round := 1; round <= 2; round++ {
		if err := svc.Preview(ctx, "d-route", voice, "测试双线路"); err != nil {
			t.Fatalf("route round %d failed: %v", round, err)
		}
		calls := sp.snapshotCalls()
		if len(calls) != 2 || !strings.HasPrefix(calls[0], "music@http://home.local:18561/") || !strings.HasPrefix(calls[1], "music@http://away.example:18561/") {
			t.Fatalf("route round %d calls = %v", round, calls)
		}
	}
	devRoute, _ := st.Device(ctx, "d-route")
	if devRoute.RouteLearned != store.RouteAway {
		t.Fatalf("expected learned route away, got %q", devRoute.RouteLearned)
	}
	if err := svc.Preview(ctx, "d-route", voice, "第三次应直推备选线路"); err != nil {
		t.Fatalf("route round 3 failed: %v", err)
	}
	if calls := sp.snapshotCalls(); len(calls) != 1 || !strings.HasPrefix(calls[0], "music@http://away.example:18561/") {
		t.Fatalf("route round 3 should hit away directly, got %v", calls)
	}

	// 2. 单地址下主接口被音箱硬拒收（-32768），立刻切互补接口并记住 url。
	streams.SetBases("http://home.local:18561", "", "")
	sp.refuse = map[string]error{xiaomi.PlayAPIMusic: &xiaomi.DeviceError{Code: -32768}}
	sp.allow = func(playAPI, _ string) bool { return playAPI == xiaomi.PlayAPIURL }
	if err := svc.Preview(ctx, "d-refuse", voice, "测试硬拒收切接口"); err != nil {
		t.Fatalf("hard refusal fallback failed: %v", err)
	}
	if calls := sp.snapshotCalls(); len(calls) != 2 || !strings.HasPrefix(calls[0], "music@") || !strings.HasPrefix(calls[1], "url@") {
		t.Fatalf("hard refusal calls = %v", calls)
	}
	devRefuse, _ := st.Device(ctx, "d-refuse")
	if devRefuse.PlayAPILearned != xiaomi.PlayAPIURL {
		t.Fatalf("expected learned play api url after hard refusal, got %q", devRefuse.PlayAPILearned)
	}

	// 3. 主接口静默未取流时超时自动切互补接口。
	sp.refuse = nil
	sp.allow = func(playAPI, _ string) bool { return playAPI == xiaomi.PlayAPIURL }
	if err := svc.Preview(ctx, "d-silent", voice, "测试静默切接口"); err != nil {
		t.Fatalf("silent fallback failed: %v", err)
	}
	if calls := sp.snapshotCalls(); len(calls) != 2 || !strings.HasPrefix(calls[0], "music@") || !strings.HasPrefix(calls[1], "url@") {
		t.Fatalf("silent fallback calls = %v", calls)
	}

	// 4. 立体声主音箱锁定 pair.PlayAPI（url），未取流也不得切到 music 避免单边发声。
	if _, err := st.SaveStereoPair(ctx, store.StereoPair{
		Name:         "客厅立体声",
		LeadDeviceID: "d-stereo",
		PeerDeviceID: "d-peer",
		PlayAPI:      xiaomi.PlayAPIURL,
		Verified:     true,
	}, time.Now()); err != nil {
		t.Fatal(err)
	}
	sp.allow = func(string, string) bool { return false }
	if err := svc.Preview(ctx, "d-stereo", voice, "立体声锁接口"); err == nil {
		t.Fatal("expected error when speaker never fetches")
	}
	if calls := sp.snapshotCalls(); len(calls) != 1 || !strings.HasPrefix(calls[0], "url@") {
		t.Fatalf("stereo lead should only try locked url api, got %v", calls)
	}
}
