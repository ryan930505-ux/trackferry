package mediasrv

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"sync/atomic"
	"testing"
	"time"

	tags "trackferry/internal/audio"
	"trackferry/internal/feiniu"
)

func TestServerLyricsFallback(t *testing.T) {
	t.Parallel()
	const embedded = "[00:03.12]落在树上的光"
	path := filepath.Join(t.TempDir(), "demo.mp3")
	if err := os.WriteFile(path, []byte{0xff, 0xfb, 0x90, 0x64}, 0600); err != nil {
		t.Fatal(err)
	}
	if err := tags.WriteTags(path, ".mp3", tags.TagData{Lyrics: embedded}); err != nil {
		t.Fatal(err)
	}
	b, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	original := func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Range") == "" {
			t.Error("missing byte range")
		}
		switch r.URL.Path {
		case "/Audio/demo/stream":
			if r.URL.Query().Get("static") != "true" {
				t.Error("expected static original")
			}
		case "/rest/stream.view":
			if r.URL.Query().Get("format") != "raw" {
				t.Error("expected raw stream")
			}
		case "/music/api/v1/track/stream":
			if r.URL.Query().Get("guid") != "demo" {
				t.Error("wrong song")
			}
		default:
			t.Errorf("unexpected stream %s", r.URL.Path)
		}
		http.ServeContent(w, r, "demo.mp3", time.Time{}, bytes.NewReader(b))
	}
	mux := http.NewServeMux()
	reply := func(p, body string) {
		mux.HandleFunc(p, func(w http.ResponseWriter, r *http.Request) {
			w.Header().Set("Content-Type", "application/json")
			io.WriteString(w, body)
		})
	}
	reply("/Audio/native/Lyrics", `{"Lyrics":[{"Text":"自带歌词","Start":12500000}]}`)
	reply("/Audio/demo/Lyrics", `{"Lyrics":[{"Text":"","Start":0}]}`)
	mux.HandleFunc("/Audio/demo/stream", original)
	reply("/rest/getSong.view", `{"subsonic-response":{"status":"ok","song":{"id":"demo","title":"晨光","suffix":"mp3"}}}`)
	reply("/rest/getLyricsBySongId.view", `{"subsonic-response":{"status":"ok","lyricsList":{"structuredLyrics":[]}}}`)
	reply("/rest/getLyrics.view", `{"subsonic-response":{"status":"ok","lyrics":{"value":"No lyrics"}}}`)
	mux.HandleFunc("/rest/stream.view", original)
	reply("/music/api/v1/lyric/list", `{"code":0,"data":{"list":[]}}`)
	mux.HandleFunc("/music/api/v1/track/stream", original)
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		t.Errorf("unexpected path %s", r.URL.Path)
		http.NotFound(w, r)
	})
	srv := httptest.NewServer(mux)
	defer srv.Close()
	ctx := t.Context()
	j, err := NewJellyfin(t.TempDir(), "demo")
	if err != nil {
		t.Fatal(err)
	}
	j.acct = &Account{URL: srv.URL, UserID: "listener"}
	if text, err := j.Lyrics(ctx, "native"); err != nil || text != "[00:01.25]自带歌词" {
		t.Errorf("native Jellyfin lyrics: %q %v", text, err)
	}
	if text, err := j.Lyrics(ctx, "demo"); err != nil || text != embedded {
		t.Errorf("Jellyfin tags: %q %v", text, err)
	}
	n, err := NewNavidrome(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	n.acct = &Account{URL: srv.URL, User: "demo", Salt: "test", Token: "sample"}
	if text, err := n.Lyrics(ctx, "demo"); err != nil || text != embedded {
		t.Errorf("Navidrome tags: %q %v", text, err)
	}
	file := filepath.Join(t.TempDir(), "demo.json")
	if err := os.WriteFile(file, []byte(`{"base":"`+srv.URL+`","user":"demo","token":"sample","device_id":"demo"}`), 0600); err != nil {
		t.Fatal(err)
	}
	f, err := feiniu.NewManager(file)
	if err != nil {
		t.Fatal(err)
	}
	if text, err := f.Lyrics(ctx, "demo"); err != nil || text != embedded {
		t.Errorf("Feiniu tags: %q %v", text, err)
	}
}

func TestServersPreferTimedLyrics(t *testing.T) {
	t.Parallel()
	const timed = "[0:2,5]同步"
	for _, tc := range []struct {
		name, server, tag, want string
		reads                   int32
	}{
		{"服务器有时间", timed, "[0:3]文件", timed, 0},
		{"原文件有时间", "纯文", timed, timed, 1},
		{"只有纯文", "纯文", "内嵌", "纯文", 1},
		{"都没有", "", "", "", 1},
		{"损坏", "纯文", "损坏", "纯文", 1},
		{"读取失败", "纯文", "失败", "纯文", 1},
	} {
		t.Run(tc.name, func(t *testing.T) {
			file := filepath.Join(t.TempDir(), "song.mp3")
			if err := os.WriteFile(file, []byte{0xff, 0xfb, 0x90, 0x64}, 0600); err != nil {
				t.Fatal(err)
			}
			if err := tags.WriteTags(file, ".mp3", tags.TagData{Lyrics: tc.tag}); err != nil {
				t.Fatal(err)
			}
			data, err := os.ReadFile(file)
			if err != nil {
				t.Fatal(err)
			}
			var reads atomic.Int32
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				switch r.URL.Path {
				case "/Audio/song/Lyrics":
					fmt.Fprintf(w, `{"Lyrics":[{"Text":%q}]}`, tc.server)
				case "/Users/u/Items/song":
					io.WriteString(w, `{"Container":"mp3","MediaStreams":[{"Type":"Subtitle","Index":1,"Codec":"txt"}]}`)
				case "/Items/song/song/Subtitles/1/Stream.js":
					w.Header().Set("Content-Type", "text/plain")
					io.WriteString(w, tc.server)
				case "/rest/getSong.view":
					io.WriteString(w, `{"subsonic-response":{"status":"ok","song":{"id":"song","title":"曲","suffix":"mp3"}}}`)
				case "/rest/getLyricsBySongId.view":
					fmt.Fprintf(w, `{"subsonic-response":{"status":"ok","lyricsList":{"structuredLyrics":[{"synced":false,"line":[{"value":%q}]}]}}}`, tc.server)
				case "/rest/getLyrics.view":
					fmt.Fprintf(w, `{"subsonic-response":{"status":"ok","lyrics":{"value":%q}}}`, tc.server)
				case "/music/api/v1/lyric/list":
					if r.URL.Query().Get("trackGUID") == "picked" {
						io.WriteString(w, `{"code":0,"data":{"preferred":"p","list":[{"content":"[0:1]早"},{"guid":"p","content":"手选"}]}}`)
					} else {
						fmt.Fprintf(w, `{"code":0,"data":{"list":[{"content":%q}]}}`, tc.server)
					}
				case "/Audio/song/stream", "/rest/stream.view", "/music/api/v1/track/stream":
					reads.Add(1)
					if r.Header.Get("Range") == "" {
						t.Error("原文件请求没有限制范围")
					}
					switch tc.tag {
					case "损坏":
						io.WriteString(w, "ID3\x03")
					case "失败":
						http.Error(w, "读取失败", 502)
					default:
						http.ServeContent(w, r, "song.mp3", time.Time{}, bytes.NewReader(data))
					}
				default:
					t.Errorf("意外请求 %s", r.URL.Path)
					http.NotFound(w, r)
				}
			}))
			defer srv.Close()
			j, err := NewJellyfin(t.TempDir(), "demo")
			if err != nil {
				t.Fatal(err)
			}
			j.acct = &Account{URL: srv.URL, UserID: "u"}
			e, err := NewEmby(t.TempDir(), "demo")
			if err != nil {
				t.Fatal(err)
			}
			e.acct = j.acct
			n, err := NewNavidrome(t.TempDir())
			if err != nil {
				t.Fatal(err)
			}
			n.acct = &Account{URL: srv.URL, User: "demo", Salt: "test", Token: "sample"}
			config := filepath.Join(t.TempDir(), "demo.json")
			if err := os.WriteFile(config, []byte(`{"base":"`+srv.URL+`","user":"demo","token":"sample","device_id":"demo"}`), 0600); err != nil {
				t.Fatal(err)
			}
			f, err := feiniu.NewManager(config)
			if err != nil {
				t.Fatal(err)
			}
			for name, get := range map[string]func(context.Context, string) (string, error){"飞牛": f.Lyrics, "Navidrome": n.Lyrics, "Jellyfin": j.Lyrics, "Emby": e.Lyrics} {
				reads.Store(0)
				if got, err := get(t.Context(), "song"); err != nil || got != tc.want {
					t.Errorf("%s 歌词 %q %v，期望 %q", name, got, err, tc.want)
				}
				if (name == "飞牛" || name == "Navidrome") && tc.want != "" {
					if got, err := get(t.Context(), "song"); err != nil || got != tc.want {
						t.Errorf("%s 缓存 %q %v", name, got, err)
					}
				}
				wantReads := tc.reads
				if (name == "飞牛" || name == "Navidrome") && tc.tag == "失败" {
					wantReads = 2
				}
				if reads.Load() != wantReads {
					t.Errorf("%s 原文件请求次数 %d，期望 %d", name, reads.Load(), wantReads)
				}
			}
			reads.Store(0)
			if got, err := f.Lyrics(t.Context(), "picked"); err != nil || got != "手选" || reads.Load() != 0 {
				t.Errorf("飞牛手选 %q %v 请求 %d 次", got, err, reads.Load())
			}
		})
	}
}

func TestTransientRemoteLyricsErrorNotCached(t *testing.T) {
	t.Parallel()
	const synced = "[00:03.00]恢复后的同步歌词"
	file := filepath.Join(t.TempDir(), "song.mp3")
	if err := os.WriteFile(file, []byte{0xff, 0xfb, 0x90, 0x64}, 0600); err != nil {
		t.Fatal(err)
	}
	if err := tags.WriteTags(file, ".mp3", tags.TagData{Lyrics: synced}); err != nil {
		t.Fatal(err)
	}
	data, err := os.ReadFile(file)
	if err != nil {
		t.Fatal(err)
	}
	var fail atomic.Bool
	fail.Store(true)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/music/api/v1/lyric/list":
			io.WriteString(w, `{"code":0,"data":{"list":[{"content":"纯文本"}]}}`)
		case "/rest/getSong.view":
			io.WriteString(w, `{"subsonic-response":{"status":"ok","song":{"id":"song","title":"曲","suffix":"mp3"}}}`)
		case "/rest/getLyricsBySongId.view":
			io.WriteString(w, `{"subsonic-response":{"status":"ok","lyricsList":{"structuredLyrics":[{"synced":false,"line":[{"value":"纯文本"}]}]}}}`)
		case "/music/api/v1/track/stream", "/rest/stream.view":
			if fail.Load() {
				http.Error(w, "temporary error", http.StatusBadGateway)
				return
			}
			http.ServeContent(w, r, "song.mp3", time.Time{}, bytes.NewReader(data))
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()

	cfg := filepath.Join(t.TempDir(), "feiniu.json")
	if err := os.WriteFile(cfg, []byte(`{"base":"`+srv.URL+`","user":"demo","token":"sample","device_id":"demo"}`), 0600); err != nil {
		t.Fatal(err)
	}
	f, err := feiniu.NewManager(cfg)
	if err != nil {
		t.Fatal(err)
	}
	n, err := NewNavidrome(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	n.acct = &Account{URL: srv.URL, User: "demo", Salt: "test", Token: "sample"}

	for name, get := range map[string]func(context.Context, string) (string, error){"飞牛": f.Lyrics, "Navidrome": n.Lyrics} {
		fail.Store(true)
		if got, err := get(t.Context(), "song"); err != nil || got != "纯文本" {
			t.Fatalf("%s 首次 502 时应返回纯文本，得到 %q %v", name, got, err)
		}
		fail.Store(false)
		if got, err := get(t.Context(), "song"); err != nil || got != synced {
			t.Errorf("%s 原文件恢复后应重读到同步歌词 %q，实际 %q %v", name, synced, got, err)
		}
	}
}
