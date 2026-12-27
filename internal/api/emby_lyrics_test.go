package api

import (
	"context"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"testing"

	"trackferry/internal/fill"
	"trackferry/internal/library"
	"trackferry/internal/mediasrv"
	"trackferry/internal/online"
	"trackferry/internal/routing"
	"trackferry/internal/store"
)

func TestEmbyLyricsBeforeCachedFill(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	remote := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/System/Info/Public":
			io.WriteString(w, `{"ProductName":"Emby Server","Version":"4.8.0"}`)
		case "/Users/AuthenticateByName":
			io.WriteString(w, `{"AccessToken":"sample","User":{"Id":"listener"}}`)
		case "/Users/listener/Items":
			io.WriteString(w, `{"TotalRecordCount":2}`)
		case "/Users/listener/Items/timed":
			io.WriteString(w, `{"MediaSources":[{"Id":"src","MediaStreams":[{"Type":"Subtitle","Index":3,"Codec":"lrc"}]}]}`)
		case "/Items/timed/src/Subtitles/3/Stream.js":
			io.WriteString(w, `{"TrackEvents":[{"StartPositionTicks":12500000,"Text":"曲库里的词"}]}`)
		case "/Users/listener/Items/none":
			io.WriteString(w, `{"MediaStreams":[]}`)
		default:
			t.Errorf("unexpected Emby request %s", r.URL.Path)
			http.NotFound(w, r)
		}
	}))
	defer remote.Close()
	emby, err := mediasrv.NewEmby(t.TempDir(), "test")
	if err != nil {
		t.Fatal(err)
	}
	if report := emby.Login(ctx, remote.URL, "listener", "demo"); !report.OK {
		t.Fatal(report.Error)
	}
	s, admin := newServer(t)
	s.Library = library.New(t.TempDir(), s.Store, s.Log)
	s.Library.Servers = []library.Server{emby}
	s.Router = &routing.Router{Library: s.Library}
	if err := s.Store.SetSetting(ctx, library.SettingOrder, library.KindEmby); err != nil {
		t.Fatal(err)
	}
	if err := s.Store.SaveTracks(ctx, 1, []store.TrackRow{
		{GUID: "timed", Path: "em:timed", Title: "晨光"},
		{GUID: "none", Path: "em:none", Title: "晚风"},
	}, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Library.Load(ctx); err != nil {
		t.Fatal(err)
	}
	s.Fill = fill.New(s.Library, s.Store, nil, s.Log)
	h := s.Handler()
	for _, tc := range []struct{ path, lyrics, from string }{
		{"em:timed", "[00:01.250]曲库里的词", ""},
		{"em:none", "在线补全", "netease"},
	} {
		track, ok := s.Library.ByPath(tc.path)
		if !ok {
			t.Fatal(tc.path)
		}
		if err := s.Store.LyricsTried(ctx, track.ID, "在线补全", "netease"); err != nil {
			t.Fatal(err)
		}
		rec, got := do(t, h, fmt.Sprintf("/api/library/tracks/%d/lyrics", track.ID), admin)
		if rec.Code != 200 || got["lyrics"] != tc.lyrics || got["from"] != tc.from {
			t.Errorf("%s: %d, lyrics=%q from=%q", tc.path, rec.Code, got["lyrics"], got["from"])
		}
	}
}

type testLyricSource struct {
	online.Source
	text string
}

func (testLyricSource) Name() string { return "subsonic-demo" }
func (src testLyricSource) Lyrics(context.Context, online.Candidate) (string, error) {
	return src.text, nil
}

func TestSubsonicLyricsFromTheServerFirst(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct{ cached, from, own, want, wantFrom string }{
		{"", "", "原文件歌词", "原文件歌词", ""},
		{"服务端歌词", "subsonic-demo", "未读取", "服务端歌词", ""},
	} {
		s, admin := newServer(t)
		src := testLyricSource{text: tc.own}
		svc := online.New(s.Log, nil, src)
		svc.Recall = func(key string) (online.Saved, bool) {
			return online.Saved{ID: "demo", Source: src.Name(), Title: "虚构曲目"}, true
		}
		s.Library = library.New(t.TempDir(), s.Store, s.Log)
		s.Router = &routing.Router{Library: s.Library, Online: svc}
		key := src.Name() + ":demo"
		if tc.from != "" {
			if err := s.Store.KeepOnlineLyrics(t.Context(), key, tc.cached, tc.from); err != nil {
				t.Fatal(err)
			}
		}
		rec, got := do(t, s.Handler(), "/api/online/lyrics?key="+key, admin)
		if rec.Code != 200 || got["lyrics"] != tc.want || got["from"] != tc.wantFrom {
			t.Errorf("%+v: %d %v", tc, rec.Code, got)
		}
	}
}
