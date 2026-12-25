package stream

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"log/slog"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// 播放器收到的数据比声明的短时，会从断点再要一次。416 给出的总长正好等于请求的起点，
// Media3、浏览器和桌面端都当作播完。
func TestSongEndsWhereItsSourceHasNoMore(t *testing.T) {
	quick(t)
	data := bytes.Repeat(song(), 3) // 9 MB，约等于 4 分钟的 320k
	size := len(data)
	const near = 240 << 10 // 320k 下约 6 秒
	bare := func(w http.ResponseWriter, _ int) { w.WriteHeader(http.StatusRequestedRangeNotSatisfiable) }
	total := func(n int) func(http.ResponseWriter, int) {
		return func(w http.ResponseWriter, _ int) {
			w.Header().Set("Content-Range", fmt.Sprintf("bytes */%d", n))
			w.WriteHeader(http.StatusRequestedRangeNotSatisfiable)
		}
	}
	empty := func(w http.ResponseWriter, _ int) { w.Header().Set("Content-Length", "0") }
	// again 从头再发一遍（不理会 Range），发到 n 为止。
	again := func(n int) func(http.ResponseWriter, int) {
		return func(w http.ResponseWriter, _ int) {
			w.Header().Set("Content-Length", fmt.Sprint(size))
			w.Write(data[:n])
		}
	}
	// hung 从头再发一遍，发到同一处就不动了；reset 则是连接被重置。
	hung := func(w http.ResponseWriter, from int) {
		again(from)(w, from)
		w.(http.Flusher).Flush()
		time.Sleep(3 * stallAfter)
	}
	reset := func(w http.ResponseWriter, from int) {
		again(from)(w, from)
		w.(http.Flusher).Flush()
		time.Sleep(stallAfter / 3) // 让前面的数据先读走
		conn, _, err := w.(http.Hijacker).Hijack()
		if err != nil {
			t.Error(err)
			return
		}
		conn.(*net.TCPConn).SetLinger(0)
		conn.Close()
	}
	refused := func(code int) func(http.ResponseWriter, int) {
		return func(w http.ResponseWriter, _ int) { w.WriteHeader(code) }
	}
	rest := func(w http.ResponseWriter, from int) {
		w.Header().Set("Content-Range", fmt.Sprintf("bytes %d-%d/%d", from, size-1, size))
		w.Header().Set("Content-Length", fmt.Sprint(size-from))
		w.WriteHeader(http.StatusPartialContent)
		w.Write(data[from:])
	}
	gone := func(http.ResponseWriter, int) { panic(http.ErrAbortHandler) }

	const (
		whole = iota // 一次读完整首
		ended        // 播放器再要一次后，得知已经播完
		cut          // 仍是断线，播放器照常重试或报错
	)
	for _, tc := range []struct {
		name   string
		short  int  // 比声明的少多少
		hang   bool // 不断开，只是不再发
		resume func(w http.ResponseWriter, from int)
		want   int
	}{
		{"complete", 0, false, bare, whole},
		{"resumed near the end", near, false, rest, whole},
		{"resumed after a stall near the end", near, true, rest, whole},
		{"resumed in the middle", size / 2, false, rest, whole},

		{"416", near, false, bare, ended},
		{"416 after a stall", near, true, bare, ended},
		{"416 with the real size", near, false, total(size - near), ended},
		{"empty answer", near, false, empty, ended},
		{"range ignored", near, false, again(size - near), ended},

		{"middle, 416", size / 2, false, bare, cut},
		{"middle, range ignored", size / 2, false, again(size / 2), cut},
		{"just before the tail", size/20 + 1, false, bare, cut},
		{"416 with another size", near, false, total(size), cut},
		{"second time broke earlier", near, false, again(size - 2*near), cut},
		{"source gone", near, false, gone, cut},
		{"range ignored after a stall", near, true, again(size - near), cut}, // 只有一次是来源自己结束的
		{"range ignored, then a stall", near, false, hung, cut},
		{"range ignored, then a reset", near, false, reset, cut},
		{"token expired", near, false, refused(http.StatusUnauthorized), cut},
		{"source down", near, false, refused(http.StatusServiceUnavailable), cut},
	} {
		t.Run(tc.name, func(t *testing.T) {
			stop := size - tc.short
			up := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				w.Header().Set("Content-Type", "audio/mpeg")
				var from int
				if fmt.Sscanf(r.Header.Get("Range"), "bytes=%d-", &from); from > 0 {
					tc.resume(w, from)
					return
				}
				w.Header().Set("Content-Length", fmt.Sprint(size))
				w.Write(data[:stop])
				if tc.hang {
					w.(http.Flusher).Flush()
					<-r.Context().Done()
				}
			}))
			defer up.Close()
			open := func(ctx context.Context, rng string) (*http.Response, error) {
				req, _ := http.NewRequestWithContext(ctx, "GET", up.URL, nil)
				if rng != "" {
					req.Header.Set("Range", rng)
				}
				return up.Client().Do(req)
			}
			s := New("", t.TempDir())
			s.RemotePrefixes = []string{"srv/"}
			s.Remote = func(string) (Opener, string) { return open, ".mp3" }
			front := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if r.URL.Path == "/download" {
					w.Header().Set("Content-Disposition", "attachment")
				}
				if r.URL.Path == "/online" {
					s.ProxyHere(w, r, open, "k", "x")
				} else if err := s.SongHere(w, r, "srv/a.mp3", "x", false); err != nil {
					t.Error(err)
				}
			}))
			defer front.Close()
			get := func(path string, from int) (*http.Response, []byte, error) {
				req, _ := http.NewRequest("GET", front.URL+path, nil)
				if from > 0 {
					req.Header.Set("Range", fmt.Sprintf("bytes=%d-", from))
				}
				resp, err := front.Client().Do(req)
				if err != nil {
					t.Fatal(err)
				}
				defer resp.Body.Close()
				b, err := io.ReadAll(resp.Body)
				return resp, b, err
			}
			// over 是播放器从断点再要一次后，会不会当作播完。
			over := func(path string) bool {
				resp, _, _ := get(path, stop)
				return resp.StatusCode == http.StatusRequestedRangeNotSatisfiable &&
					resp.Header.Get("Content-Range") == fmt.Sprintf("bytes */%d", stop)
			}
			for _, path := range []string{"/online", "/library"} {
				_, got, err := get(path, 0)
				if tc.want == whole {
					if err != nil || !bytes.Equal(got, data) {
						t.Fatalf("%s: %d of %d bytes, %v", path, len(got), size, err)
					}
					continue
				}
				if err == nil || !bytes.Equal(got, data[:stop]) {
					t.Fatalf("%s: a short song must break off: %d bytes, %v", path, len(got), err)
				}
				if got := over(path); got != (tc.want == ended) {
					t.Fatalf("%s: taken as over: %v", path, got)
				}
			}
			// 下载不能把短了的文件当成完整的。来源自己说明实际总长的除外。
			if tc.want == ended && tc.name != "416 with the real size" {
				if _, _, err := get("/download", 0); err == nil {
					t.Fatal("a short download must fail")
				}
				if over("/download") {
					t.Fatal("a short download was taken as complete")
				}
			}
		})
	}
}

// 第二次给出了更多数据：全部转给播放器，不能停在上次断开的地方。
func TestReplayGivesWhatWasMissing(t *testing.T) {
	quick(t)
	data := song()
	stop, asked := len(data)-(100<<10), 0
	up := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Length", fmt.Sprint(len(data)))
		if asked++; asked < 3 { // 第一次，和代理当场的续传
			w.Write(data[:stop])
			return
		}
		w.Write(data)
	}))
	defer up.Close()
	s := New("", t.TempDir())
	front := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		s.ProxyHere(w, r, func(ctx context.Context, rng string) (*http.Response, error) {
			req, _ := http.NewRequestWithContext(ctx, "GET", up.URL, nil)
			req.Header.Set("Range", rng)
			return up.Client().Do(req)
		}, "k", "x")
	}))
	defer front.Close()
	for _, rng := range []string{"", fmt.Sprintf("bytes=%d-", stop)} {
		req, _ := http.NewRequest("GET", front.URL, nil)
		if rng != "" {
			req.Header.Set("Range", rng)
		}
		resp, err := front.Client().Do(req)
		if err != nil {
			t.Fatal(err)
		}
		got, err := io.ReadAll(resp.Body)
		resp.Body.Close()
		if rng != "" && (err != nil || resp.StatusCode != http.StatusPartialContent || !bytes.Equal(got, data[stop:])) {
			t.Fatalf("%d, %d bytes, %v", resp.StatusCode, len(got), err)
		}
	}
}

// 断点只管紧接着的那次重试。answers 是来源对各次请求的回答：发到多少字节为止；0 是不带总长的
// 416，-1 是 503。不理会 Range，每次都从头发，代理当场的续传也算一次。
func TestTailCountsOnlyForTheRetry(t *testing.T) {
	quick(t)
	const size, stop = 100 << 10, 98 << 10
	type ask struct {
		rng  string
		code int
	}
	at := fmt.Sprintf("bytes=%d-", stop)
	for _, tc := range []struct {
		name    string
		answers []int
		asks    []ask
	}{
		{"asked again at once", []int{stop, stop, 0}, []ask{{"", 200}, {at, 416}}},
		{"played through in between", []int{stop, stop, size, 0}, []ask{{"", 200}, {"", 200}, {at, 0}}},
		{"dragged elsewhere in between", []int{stop, stop, 0, 0}, []ask{{"", 200}, {"bytes=9-", 0}, {at, 0}}},
		{"dragged there after the end", []int{stop, stop, stop, 0}, []ask{{"", 200}, {at, 416}, {at, 0}}},
		{"played again, short again", []int{stop, stop, stop, stop, stop, stop}, []ask{{"", 200}, {at, 416}, {"", 200}, {at, 416}}},
		{"source down for one retry", []int{stop, stop, -1, stop}, []ask{{"", 200}, {at, 503}, {at, 416}}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			n := 0
			up := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if n >= len(tc.answers) {
					t.Error("asked too often")
					return
				}
				to := tc.answers[n]
				n++
				switch to {
				case 0:
					w.WriteHeader(http.StatusRequestedRangeNotSatisfiable)
				case -1:
					w.WriteHeader(http.StatusServiceUnavailable)
				default:
					w.Header().Set("Content-Length", fmt.Sprint(size))
					w.Write(make([]byte, to))
				}
			}))
			defer up.Close()
			s := New("", t.TempDir())
			for i, a := range tc.asks {
				w := httptest.NewRecorder()
				r := httptest.NewRequest("GET", "/", nil)
				r.Header.Set("Range", a.rng)
				s.ProxyHere(w, r, func(ctx context.Context, rng string) (*http.Response, error) {
					req, _ := http.NewRequestWithContext(ctx, "GET", up.URL, nil)
					req.Header.Set("Range", rng)
					return up.Client().Do(req)
				}, "k", "x")
				over := w.Header().Get("Content-Range") == fmt.Sprintf("bytes */%d", stop)
				if over != (a.code == 416) || a.code != 0 && w.Code != a.code {
					t.Fatalf("ask %d: %d %q", i, w.Code, w.Header().Get("Content-Range"))
				}
			}
		})
	}
}

// .strm 直链说“后面没有了”时，播放器要能知道；其他拒绝仍是出错。
func TestSTRMTellsThePlayerWhereTheSongEnds(t *testing.T) {
	quick(t)
	code := http.StatusRequestedRangeNotSatisfiable
	up := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/html")
		w.Header().Set("Content-Range", "bytes */980")
		w.WriteHeader(code)
		fmt.Fprint(w, "<html>416</html>")
	}))
	defer up.Close()
	dir := t.TempDir()
	if err := os.WriteFile(filepath.Join(dir, "a.mp3.strm"), []byte(up.URL+"/a.mp3"), 0o644); err != nil {
		t.Fatal(err)
	}
	s := New("http://127.0.0.1:1", dir)
	var log bytes.Buffer
	s.Log = slog.New(slog.NewTextHandler(&log, nil))
	ask := func(rng string) *httptest.ResponseRecorder {
		w := httptest.NewRecorder()
		r := httptest.NewRequest("GET", "/", nil)
		r.Header.Set("Range", rng)
		if err := s.SongHere(w, r, "a.mp3.strm", "x", false); err != nil {
			t.Fatal(err)
		}
		return w
	}
	if w := ask("bytes=980-"); w.Code != code || w.Header().Get("Content-Range") != "bytes */980" || w.Body.Len() != 0 {
		t.Fatalf("%d %q %q", w.Code, w.Header().Get("Content-Range"), w.Body)
	}
	// 音箱从播放链接来取，也只得到状态，日志不说传完
	it, _, err := s.song("a.mp3.strm", "x", 0)
	if err != nil {
		t.Fatal(err)
	}
	hd, err := s.register(it, ".mp3")
	if err != nil {
		t.Fatal(err)
	}
	r := httptest.NewRequest("GET", hd.Path, nil)
	r.Header.Set("Range", "bytes=980-")
	w := httptest.NewRecorder()
	s.ServeHTTP(w, r)
	if w.Code != code || w.Body.Len() != 0 || strings.Contains(log.String(), "传完") {
		t.Fatalf("%d %q\n%s", w.Code, w.Body, &log)
	}
	if w := ask(""); w.Code != http.StatusBadGateway {
		t.Fatal("416 to a whole song is a failure:", w.Code)
	}
	code = http.StatusForbidden
	if w := ask("bytes=980-"); w.Code != http.StatusBadGateway {
		t.Fatal("an expired link must stay a failure:", w.Code)
	}
}
