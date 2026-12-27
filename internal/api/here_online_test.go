package api

import (
	"context"
	"encoding/json"
	"net"
	"net/http/httptest"
	"net/url"
	"testing"

	"trackferry/internal/online"
	"trackferry/internal/routing"
	"trackferry/internal/stream"
	"trackferry/internal/takeover"
)

type failingAudioSource struct{ err error }

func (f failingAudioSource) Name() string { return "test" }
func (f failingAudioSource) Search(context.Context, string) ([]online.Candidate, error) {
	return nil, f.err
}
func (f failingAudioSource) Resolve(context.Context, online.Candidate) (string, error) {
	return "", f.err
}

func TestHereOnlineFailure(t *testing.T) {
	t.Parallel()
	s, _ := newServer(t)
	s.Dispatcher = &takeover.Dispatcher{Open: func(*routing.Route, online.Player) stream.Opener { return nil }}
	for _, tc := range []struct {
		key    string
		err    error
		status int
	}{
		{"test:1", context.DeadlineExceeded, 503},
		{"test:1", &net.OpError{Op: "dial", Err: net.ErrClosed}, 503},
		{"test:1", online.ErrNoAudio, 502},
		{online.NameKey("歌", ""), context.DeadlineExceeded, 503},
		{online.NameKey("歌", ""), nil, 502},
	} {
		svc := online.New(s.Log, nil, failingAudioSource{tc.err})
		svc.Recall = func(string) (online.Saved, bool) { return online.Saved{Source: "test", ID: "1", Title: "歌"}, true }
		s.Router = &routing.Router{Online: svc}
		for _, span := range []string{"bytes=0-", "bytes=0-1"} {
			r := httptest.NewRequest("GET", "/api/here/audio?online="+url.QueryEscape(tc.key), nil)
			r.Header.Set("Range", span)
			w := httptest.NewRecorder()
			s.hereAudio(w, r)
			var body struct{ Message string }
			if err := json.Unmarshal(w.Body.Bytes(), &body); err != nil || body.Message == "" || w.Code != tc.status {
				t.Errorf("%v %s: %d %s", tc.err, span, w.Code, w.Body)
			}
		}
	}
}
