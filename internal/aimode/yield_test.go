package aimode

import (
	"context"
	"errors"
	"log/slog"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"trackferry/internal/store"
	"trackferry/internal/takeover"
	"trackferry/internal/xiaomi"
)

func yielding(t *testing.T) (*Service, *stalePauseSpeaker, *syncBuffer) {
	t.Helper()
	sp := &stalePauseSpeaker{speak: make(chan string, 4), wake: make(chan struct{}, 2)}
	s, err := New(filepath.Join(t.TempDir(), "voice.json"), sp, nil, func(context.Context, string) (store.Device, error) {
		return store.Device{DeviceID: "play", Hardware: "L05B", MiotDID: "1", InAccount: true, Mode: store.ModeTakeover}, nil
	})
	if err != nil {
		t.Fatal(err)
	}
	logs := &syncBuffer{}
	s.Log = slog.New(slog.NewTextHandler(logs, nil))
	cfg := s.View().Config
	cfg.Enabled = true
	cfg.Chat = Provider{Kind: "chat", URL: "http://127.0.0.1:1", Model: "test"}
	cfg.Devices = []DevicePrefs{{"play", true}}
	if err := s.Save(cfg); err != nil {
		t.Fatal(err)
	}
	return s, sp, logs
}

// #87：放着 TrackFerry 的歌喊口令，播报一直被拒，模式直接结束。
// 音箱用 L05B 的样子：歌停了以后仍一直报“暂停、有曲目”。
func TestEnteringOverOurSongEndsItAndAnnounces(t *testing.T) {
	t.Parallel()
	s, sp, _ := yielding(t)
	var songs atomic.Int32
	songs.Store(1)
	s.Yield = func(context.Context, string) (bool, error) { return songs.Swap(0) == 1, nil }
	s.Idle = func(_ string, f func() error) error {
		if songs.Load() != 0 {
			return takeover.ErrOccupied
		}
		return f()
	}
	if !s.Accept(t.Context(), "play", xiaomi.Record{Query: s.View().Config.Phrase, Time: time.Now().UnixMilli()}) {
		t.Fatal("entering phrase not accepted")
	}
	select {
	case <-sp.wake:
	case <-time.After(10 * time.Second):
		t.Fatalf("mic not reopened: %+v", s.View().Events)
	}
	if len(sp.speak) != 1 {
		t.Fatal("nothing was announced")
	}
}

func TestRunLogNamesWhyAnAnnouncementFailed(t *testing.T) {
	t.Parallel()
	s, _, logs := yielding(t)
	s.Idle = func(string, func() error) error { return takeover.ErrOccupied }
	if !s.Accept(t.Context(), "play", xiaomi.Record{Query: s.View().Config.Phrase, Time: time.Now().UnixMilli()}) {
		t.Fatal("entering phrase not accepted")
	}
	for end := time.Now().Add(3 * time.Second); !strings.Contains(logs.String(), "播报失败"); time.Sleep(10 * time.Millisecond) {
		if time.Now().After(end) {
			t.Fatal(logs.String())
		}
	}
	if !strings.Contains(logs.String(), "原因=音箱正在处理音乐播放") {
		t.Fatal(logs.String())
	}
}

func TestFailureKindKeepsDetailsOut(t *testing.T) {
	t.Parallel()
	for want, err := range map[string]error{
		"语音合成：服务返回 HTTP 500": errors.Join(errSynthesis, &providerHTTPError{500}),
		"语音合成：超时":            errors.Join(errSynthesis, context.DeadlineExceeded),
		"音箱拒收 -32768":        &xiaomi.DeviceError{Code: -32768},
		"音箱一直在放别的":           because{errors.New("曲目 1698"), errSpeakerBusy},
	} {
		if got := failureKind(err); got != want {
			t.Errorf("got %q want %q", got, want)
		}
	}
	if got := failureKind(errors.New("secret 1698")); strings.Contains(got, "1698") {
		t.Fatal(got)
	}
}

// 喊了没进入时，日志要能分出“没对上口令”和“根本没听到”，但不留说话内容。
func TestRunLogTellsAMissedPhraseWithoutTheWords(t *testing.T) {
	t.Parallel()
	s, _, logs := yielding(t)
	now := time.Now()
	say := func(id, query string, at time.Time) {
		t.Helper()
		if s.Accept(t.Context(), id, xiaomi.Record{Query: query, Time: at.UnixMilli()}) {
			t.Fatal("entered", query)
		}
	}
	say("other", "没勾选的音箱", now)
	if logs.String() != "" {
		t.Fatal(logs.String())
	}
	say("play", "超级变化行态", now)
	say("play", "请进入"+s.View().Config.Phrase, now)
	say("play", s.View().Config.Phrase, now.Add(-time.Minute))
	out := logs.String()
	for _, want := range []string{"没对上进入口令", "含口令=false", "含口令=true", "超过 18 秒"} {
		if !strings.Contains(out, want) {
			t.Errorf("missing %s:\n%s", want, out)
		}
	}
	if strings.Contains(out, "变化") {
		t.Fatal("the words were logged", out)
	}
}
