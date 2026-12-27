package mediasrv

import (
	"bytes"
	"encoding/binary"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	tags "trackferry/internal/audio"
)

func lyricServer(t *testing.T, mux *http.ServeMux) *Jellyfin {
	t.Helper()
	const fixture = "fake-emby-session"
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != "GET" || r.Header.Get("X-Emby-Token") != fixture || r.URL.Query().Has("api_key") {
			t.Error("expected authenticated Emby GET without credentials in URL")
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		mux.ServeHTTP(w, r)
	}))
	t.Cleanup(srv.Close)
	j, err := NewEmby(t.TempDir(), "test")
	if err != nil {
		t.Fatal(err)
	}
	j.acct = &Account{URL: srv.URL + "/emby", UserID: "demo", Token: fixture}
	return j
}

func TestEmbyLyrics(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct{ name, item, url, body, want string }{
		{"embedded", `{"MediaSources":[{"Id":"original","Container":"flac","MediaStreams":[{"Type":"Audio","Index":0},{"Type":"Subtitle","Index":1,"Codec":"txt"},{"Type":"Subtitle","Index":4,"Codec":"lrc","IsExternal":false}]}]}`,
			"/emby/Items/song/original/Subtitles/4/Stream.js",
			`{"TrackEvents":[{"StartPositionTicks":0,"Text":"风起"},{"StartPositionTicks":10000000,"Text":""},{"StartPositionTicks":623450000,"Text":"灯亮\n第二行"}]}`,
			"[00:00.000]风起\n[00:01.000]\n[01:02.345]灯亮\n[01:02.345]第二行"},
		{"top level", `{"MediaSources":[{"Id":"source"}],"MediaStreams":[{"Type":"Subtitle","Codec":"LRC","Index":0}]}`,
			"/emby/Items/song/source/Subtitles/0/Stream.js", "\ufeff[00:08.30]第一行\n", "[00:08.30]第一行"},
		{"plain", `{"MediaStreams":[{"Type":"Subtitle","Codec":"txt","Index":2}]}`,
			"/emby/Items/song/song/Subtitles/2/Stream.js", `{"TrackEvents":[{"Text":"风起"},{"Text":"天晴"}]}`, "风起\n天晴"},
		{"empty", `{"MediaStreams":[{"Type":"Subtitle","Codec":"lrc","Index":1}]}`,
			"/emby/Items/song/song/Subtitles/1/Stream.js", `{"TrackEvents":[{"StartPositionTicks":0,"Text":" "}]}`, ""},
		{"plain multiline at zero", `{"MediaStreams":[{"Type":"Subtitle","Codec":"txt","Index":2}]}`,
			"/emby/Items/song/song/Subtitles/2/Stream.js", `{"TrackEvents":[{"Text":"起风了\n天晴了","StartPositionTicks":0}]}`, "起风了\n天晴了"},
		{"raw text", `{"MediaStreams":[{"Type":"Subtitle","Codec":"txt","Index":2}]}`,
			"/emby/Items/song/song/Subtitles/2/Stream.js", "第一段\n第二段", "第一段\n第二段"},
		{"html", `{"MediaStreams":[{"Type":"Subtitle","Codec":"lrc","Index":2}]}`,
			"/emby/Items/song/song/Subtitles/2/Stream.js", "<html>wrong response</html>", ""},
		{"large", `{"MediaStreams":[{"Type":"Subtitle","Codec":"lrc","Index":2}]}`,
			"/emby/Items/song/song/Subtitles/2/Stream.js", "[00:01.00]" + strings.Repeat("a", maxLyricBytes), ""},
		{"no subtitle", `{"MediaStreams":[{"Type":"Audio","Index":1}]}`, "", "", ""},
	} {
		t.Run(tc.name, func(t *testing.T) {
			mux := http.NewServeMux()
			mux.HandleFunc("/emby/Users/demo/Items/song", func(w http.ResponseWriter, r *http.Request) { io.WriteString(w, tc.item) })
			if tc.url != "" {
				mux.HandleFunc(tc.url, func(w http.ResponseWriter, r *http.Request) {
					w.Header().Set("Content-Type", "text/plain; charset=utf-8")
					io.WriteString(w, tc.body)
				})
			}
			if tc.want != "" && !tags.HasTimedLyrics(tc.want) {
				mux.HandleFunc("/emby/Audio/song/stream", func(w http.ResponseWriter, r *http.Request) {
					if r.Header.Get("Range") == "" {
						t.Error("探测原文件必须限定范围")
					}
					http.NotFound(w, r)
				})
			}
			mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
				t.Errorf("unexpected request %s", r.URL.Path)
				http.NotFound(w, r)
			})
			got, err := lyricServer(t, mux).Lyrics(t.Context(), "song")
			if err != nil || got != tc.want {
				t.Fatalf("got %q, %v, want %q", got, err, tc.want)
			}
		})
	}
}

func TestEmbyEmbeddedTags(t *testing.T) {
	t.Parallel()
	const want = "[00:04.50]山间的风"
	for _, ext := range []string{"mp3", "flac", "m4a"} {
		t.Run(ext, func(t *testing.T) {
			var content []byte
			if ext == "m4a" {
				// The tag is after the audio data. Do not transfer the intervening audio.
				box := func(kind string, b []byte) []byte {
					return append(append(binary.BigEndian.AppendUint32(nil, uint32(len(b)+8)), kind...), b...)
				}
				data := box("data", append(make([]byte, 8), want...))
				content = append(box("mdat", make([]byte, 3<<20)), box("moov", box("udta", box("meta", append(make([]byte, 4), box("ilst", box("\xa9lyr", data))...))))...)
			} else {
				file := filepath.Join(t.TempDir(), "song."+ext)
				header := []byte{0xff, 0xfb, 0x90, 0x64}
				if ext == "flac" {
					header = append([]byte("fLaC\x80\x00\x00\x22"), make([]byte, 34)...)
				}
				if err := os.WriteFile(file, append(header, make([]byte, 400)...), 0600); err != nil {
					t.Fatal(err)
				}
				if err := tags.WriteTags(file, "."+ext, tags.TagData{Lyrics: want}); err != nil {
					t.Fatal(err)
				}
				b, err := os.ReadFile(file)
				if err != nil {
					t.Fatal(err)
				}
				content = append(b, make([]byte, 3<<20)...)
			}
			mux := http.NewServeMux()
			mux.HandleFunc("/emby/Users/demo/Items/song", func(w http.ResponseWriter, r *http.Request) {
				fmt.Fprintf(w, `{"MediaSources":[{"Id":"src","Container":%q,"Size":%d,"MediaStreams":[{"Type":"Audio","Index":0}]}]}`, ext, len(content))
			})
			mux.HandleFunc("/emby/Audio/song/stream", func(w http.ResponseWriter, r *http.Request) {
				if !strings.HasPrefix(r.Header.Get("Range"), "bytes=") || r.URL.Query().Get("static") != "true" {
					t.Error("expected range of original")
					http.Error(w, "range required", 400)
					return
				}
				http.ServeContent(w, r, "song."+ext, time.Time{}, bytes.NewReader(content))
			})
			got, err := lyricServer(t, mux).Lyrics(t.Context(), "song")
			if err != nil || got != want {
				t.Fatalf("got %q, %v, want %q", got, err, want)
			}
		})
	}
}
