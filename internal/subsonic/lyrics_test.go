package subsonic

import (
	"bytes"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"trackferry/internal/audio"
	"trackferry/internal/online"
)

func TestSubsonicSourceEmbeddedLyrics(t *testing.T) {
	const want = "[00:02.50]山谷的回声"
	file := filepath.Join(t.TempDir(), "song.flac")
	header := append([]byte("fLaC\x80\x00\x00\x22"), make([]byte, 34)...)
	if err := os.WriteFile(file, append(header, make([]byte, 400)...), 0600); err != nil {
		t.Fatal(err)
	}
	if err := audio.WriteTags(file, ".flac", audio.TagData{Lyrics: want}); err != nil {
		t.Fatal(err)
	}
	data, err := os.ReadFile(file)
	if err != nil {
		t.Fatal(err)
	}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/rest/getLyricsBySongId.view":
			if r.URL.Query().Get("id") == "native" {
				io.WriteString(w, `{"subsonic-response":{"status":"ok","lyricsList":{"structuredLyrics":[{"synced":true,"line":[{"start":1000,"value":"原生同步歌词"}]}]}}}`)
				return
			}
			http.NotFound(w, r)
		case "/rest/getLyrics.view":
			if r.URL.Query().Get("title") == "旧接口" {
				io.WriteString(w, `{"subsonic-response":{"status":"ok","lyrics":{"value":"纯文本歌词"}}}`)
				return
			}
			http.NotFound(w, r)
		case "/rest/stream.view":
			if (r.URL.Query().Get("id") != "demo" && r.URL.Query().Get("id") != "legacy") || r.URL.Query().Get("format") != "raw" || r.Header.Get("Range") == "" {
				t.Error("unexpected audio request")
			}
			http.ServeContent(w, r, "sample.flac", time.Time{}, bytes.NewReader(data))
		default:
			t.Errorf("unexpected endpoint %s", r.URL.Path)
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()
	base, err := Base(srv.URL)
	if err != nil {
		t.Fatal(err)
	}
	src := &Source{name: Prefix + "demo", c: NewClient(base, "demo", "test", srv.Client())}
	for _, tc := range []struct{ id, title, want string }{
		{"native", "新接口", "[00:01.00]原生同步歌词"},
		{"legacy", "旧接口", want},
		{"demo", "无歌词接口", want},
	} {
		got, err := src.Lyrics(t.Context(), online.Candidate{ID: tc.id, Title: tc.title, Format: "flac"})
		if err != nil || got != tc.want {
			t.Errorf("%s: got %q, %v", tc.id, got, err)
		}
	}
}

func TestEnhancedLyrics(t *testing.T) {
	const main = `"synced":true,"line":[{"start":1000,"value":"彩虹"}]`
	const words = `"cueLine":[{"index":0,"value":"彩虹","cue":[{"start":1001,"end":1223,"value":"彩","byteStart":0,"byteEnd":2},{"start":1223,"value":"虹","byteStart":3,"byteEnd":5}]},{"index":0,"value":"彩虹","cue":[{"start":2000,"value":"彩虹","byteStart":0,"byteEnd":5}]}]`
	broken := func(old, replacement string) string {
		return `{` + main + `,` + strings.Replace(words, old, replacement, 1) + `}`
	}
	const v2 = `{"kind":"pronunciation",` + main + `},{"kind":"translation","lang":"en","synced":true,"line":[{"start":1020,"value":"译"}]},{"kind":"main","offset":100,` + main + `,` + words + `}`
	plain := "[00:01.00]彩虹"
	for _, tc := range []struct {
		name, items, want string
		reject            bool
	}{
		{"第二版", v2, "[00:00.90]<00:00.901>彩<00:01.123>虹\n[00:00.90]译", false},
		{"第一版", `{` + main + `}`, plain, false},
		{"忽略参数", `{` + main + `,"offset":-250}`, "[00:01.25]彩虹", false},
		{"拒绝参数", "", plain, true},
		{"提前到零", `{` + main + `,"offset":2000,` + words + `}`, "[00:00.00]<00:00.000>彩<00:00.000>虹", false},
		{"一行坏不影响另一行", `{"synced":true,"line":[{"start":1000,"value":"春"},{"start":2500,"value":"秋"}],"cueLine":[{"index":0,"value":"春","cue":[{"start":1000,"value":"春","byteStart":0,"byteEnd":2}]},{"index":1,"value":"秋","cue":[{"start":2300,"value":"秋","byteStart":0,"byteEnd":2}]}]}`, "[00:01.00]<00:01.000>春\n[00:02.50]秋", false},
		{"缺行号", strings.ReplaceAll(broken(`"index":0,`, ""), `"index":0,`, ""), plain, false},
		{"缺行文字", broken(`"value":"彩虹","cue"`, `"cue"`), plain, false},
		{"缺字时间", broken(`"start":1001,`, ""), plain, false},
		{"缺字文字", broken(`"value":"彩",`, ""), plain, false},
		{"缺字节范围", broken(`,"byteStart":0,"byteEnd":2`, ""), plain, false},
		{"字不全", broken(`,{"start":1223,"value":"虹","byteStart":3,"byteEnd":5}`, ""), plain, false},
		{"字不对", broken(`"虹"`, `"霞"`), plain, false},
		{"倒退", broken(`"start":1223`, `"start":1000`), plain, false},
		{"截断汉字", broken(`"byteEnd":2`, `"byteEnd":1`), plain, false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			var legacy, enhanced atomic.Int32
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if r.URL.Path != "/rest/getLyricsBySongId.view" {
					t.Errorf("意外查询 %s", r.URL.Path)
					http.NotFound(w, r)
					return
				}
				items := tc.items
				if r.URL.Query().Get("enhanced") == "true" {
					enhanced.Add(1)
					if tc.reject {
						http.Error(w, "旧版本", 400)
						return
					}
				} else {
					legacy.Add(1)
					items = `{` + main + `}`
					if !tc.reject {
						items = `{` + main + `,` + words + `}`
					}
				}
				fmt.Fprintf(w, `{"subsonic-response":{"status":"ok","lyricsList":{"structuredLyrics":[%s]}}}`, items)
			}))
			defer srv.Close()
			base, _ := Base(srv.URL)
			c := NewClient(base, "demo", "test", srv.Client())
			song := Song{ID: "song"}
			if !tc.reject {
				if got, err := c.Lyrics(t.Context(), song); err != nil || got != plain {
					t.Fatalf("转存 %q %v", got, err)
				}
			}
			if got, err := c.PlaybackLyrics(t.Context(), song); err != nil || got != tc.want {
				t.Errorf("播放 %q %v，期望 %q", got, err, tc.want)
			}
			if enhanced.Load() != 1 || legacy.Load() != 1 {
				t.Errorf("逐字和普通请求次数 %d/%d", enhanced.Load(), legacy.Load())
			}
		})
	}
}

func TestEnhancedLyricsNoRetryOnTransportOrAuthError(t *testing.T) {
	t.Run("超时不重试", func(t *testing.T) {
		var calls atomic.Int32
		srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			calls.Add(1)
			select {
			case <-r.Context().Done():
			case <-time.After(200 * time.Millisecond):
			}
		}))
		defer srv.Close()
		base, _ := Base(srv.URL)
		hc := *srv.Client()
		hc.Timeout = 30 * time.Millisecond
		c := NewClient(base, "demo", "test", &hc)
		_, err := c.PlaybackLyrics(t.Context(), Song{ID: "timeout-song", Title: "歌"})
		if !errors.Is(err, ErrTimeout) {
			t.Errorf("期望 ErrTimeout，得到 %v", err)
		}
		if calls.Load() != 1 {
			t.Errorf("超时不应重试普通接口，请求次数=%d", calls.Load())
		}
	})

	t.Run("登录失败不重试", func(t *testing.T) {
		var calls atomic.Int32
		srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			calls.Add(1)
			io.WriteString(w, `{"subsonic-response":{"status":"failed","error":{"code":40,"message":"bad credentials"}}}`)
		}))
		defer srv.Close()
		base, _ := Base(srv.URL)
		c := NewClient(base, "demo", "test", srv.Client())
		_, err := c.PlaybackLyrics(t.Context(), Song{ID: "auth-song", Title: "歌"})
		if !errors.Is(err, ErrSignIn) {
			t.Errorf("期望 ErrSignIn，得到 %v", err)
		}
		if calls.Load() != 1 {
			t.Errorf("登录失败不应重试普通接口，请求次数=%d", calls.Load())
		}
	})

	t.Run("连不上不重试", func(t *testing.T) {
		var calls atomic.Int32
		hc := &http.Client{Transport: roundTripFunc(func(*http.Request) (*http.Response, error) {
			calls.Add(1)
			return nil, errors.New("connection refused")
		})}
		base, _ := Base("http://127.0.0.1:1")
		c := NewClient(base, "demo", "test", hc)
		_, err := c.PlaybackLyrics(t.Context(), Song{ID: "down-song", Title: "歌"})
		if !errors.Is(err, ErrUnreachable) {
			t.Errorf("期望 ErrUnreachable，得到 %v", err)
		}
		if calls.Load() != 1 {
			t.Errorf("连不上不应重试普通接口，请求次数=%d", calls.Load())
		}
	})
}

type roundTripFunc func(*http.Request) (*http.Response, error)

func (f roundTripFunc) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }
