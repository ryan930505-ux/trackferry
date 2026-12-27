package aimode

import (
	"bytes"
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"trackferry/internal/store"
	"trackferry/internal/stream"
	"trackferry/internal/xiaomi"
)

type clipSpeaker struct {
	fakeSpeaker
	id    string
	stops chan string
}

func (s *clipSpeaker) PlayStatus(context.Context, string) (xiaomi.PlayStatus, error) {
	return xiaomi.PlayStatus{Status: xiaomi.PlayPlaying, AudioID: s.id}, nil
}
func (s *clipSpeaker) PlayerOp(_ context.Context, _ string, op string) error {
	s.stops <- op
	return nil
}

func TestSpeechCleanupStopsOnlyItsOwnClip(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct {
		id       string
		wantStop bool
	}{{"clip", true}, {"different song", false}, {"", false}} {
		t.Run(tc.id, func(t *testing.T) {
			server := stream.New("http://nas", t.TempDir())
			original := bytes.Repeat([]byte("voice"), 192)
			clip, err := server.Speech(original, "mp3")
			if err != nil {
				t.Fatal(err)
			}
			clip.Duration = time.Millisecond
			path := strings.TrimPrefix(clip.URL, "http://nas")
			server.ServeHTTP(httptest.NewRecorder(), httptest.NewRequest(http.MethodGet, path, nil))
			speaker := &clipSpeaker{id: tc.id, stops: make(chan string, 1)}
			s := &Service{speaker: speaker}
			done := s.finishClip(store.Device{DeviceID: "study"}, clip, "clip", "试听")
			select {
			case stopped := <-done:
				if stopped != tc.wantStop || (len(speaker.stops) == 1) != tc.wantStop {
					t.Fatalf("wrong stop for %q: %t", tc.id, stopped)
				}
			case <-time.After(2 * time.Second):
				t.Fatal("speech cleanup did not finish")
			}
			result := httptest.NewRecorder()
			server.ServeHTTP(result, httptest.NewRequest(http.MethodGet, path, nil))
			if result.Code != http.StatusOK || result.Body.Len() != len(original) || bytes.Equal(result.Body.Bytes(), original) {
				t.Fatal("finished speech did not return a quiet, playable response")
			}
		})
	}
}

func TestSubmitSpeechStopsStuckOwnClip(t *testing.T) {
	t.Parallel()
	speaker := &clipSpeaker{id: "old-clip-1", stops: make(chan string, 1)}
	spoken := make(chan string, 1)
	speaker.fakeSpeaker = fakeSpeaker{speak: spoken, wake: make(chan struct{}, 1)}
	s := &Service{speaker: speaker, lastClips: map[string]string{"d1": "old-clip-1"}}
	err := s.submitSpeech(t.Context(), store.Device{DeviceID: "d1"}, nil, false, func(string, string) {}, func() error {
		return speaker.Speak(t.Context(), "d1", "新播报")
	})
	if err != nil {
		t.Fatalf("submitSpeech failed on stuck own clip: %v", err)
	}
	select {
	case op := <-speaker.stops:
		if op != "stop" {
			t.Fatalf("expected stop, got %q", op)
		}
	default:
		t.Fatal("did not stop stuck own clip")
	}
	if got := <-spoken; got != "新播报" {
		t.Fatalf("got %q", got)
	}
}

type statusSpeaker struct {
	clipSpeaker
	status xiaomi.PlayStatus
}

func (s *statusSpeaker) PlayStatus(context.Context, string) (xiaomi.PlayStatus, error) {
	return s.status, nil
}

// #87 的日志：语音播完后音箱循环取了它几个小时。来取的那一刻它报的是暂停或空闲，以前因此从不去停。
func TestLoopedClipIsStoppedBetweenRounds(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct {
		status   xiaomi.PlayStatus
		fetching bool
		want     bool
	}{
		{xiaomi.PlayStatus{Status: xiaomi.PlayPaused, AudioID: "clip"}, true, true},
		{xiaomi.PlayStatus{}, true, true},
		{xiaomi.PlayStatus{Status: xiaomi.PlayPlaying, AudioID: "song"}, true, false},
		{xiaomi.PlayStatus{Status: xiaomi.PlayPaused, AudioID: "clip"}, false, false},
	} {
		sp := &statusSpeaker{clipSpeaker{stops: make(chan string, 1)}, tc.status}
		s := &Service{speaker: sp}
		if got := s.stopOwnClip(t.Context(), "d1", "clip", tc.fetching); got != tc.want || (len(sp.stops) == 1) != tc.want {
			t.Errorf("%+v: stopped=%t", tc, got)
		}
	}
}

func TestPausedOnTheFinishedClipIsQuiet(t *testing.T) {
	t.Parallel()
	w := &speechWait{over: "clip"}
	if !w.quiet(xiaomi.PlayStatus{Status: xiaomi.PlayPaused, AudioID: "clip", Duration: 2000}) {
		t.Fatal("not quiet on its own finished clip")
	}
	for _, p := range []xiaomi.PlayStatus{{Status: xiaomi.PlayPaused, AudioID: "song", Duration: 2000}, {Status: xiaomi.PlayPlaying, AudioID: "clip"}} {
		if w.quiet(p) {
			t.Fatal("quiet", p)
		}
	}
}
