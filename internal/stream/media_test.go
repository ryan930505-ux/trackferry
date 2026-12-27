package stream

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
	"trackferry/internal/media"
)

// Neither registration nor the first range of a regular remote song waits
// for a download, probes the source, or starts a conversion.
func TestOrdinarySongFastPath(t *testing.T) {
	s := New("http://music.example.com", t.TempDir())
	s.RemotePrefixes = []string{"fn:"}
	var ranges []string
	s.Remote = func(rel string) (Opener, string) {
		return func(ctx context.Context, rng string) (*http.Response, error) {
			ranges = append(ranges, rng)
			w := httptest.NewRecorder()
			r := httptest.NewRequest("GET", "/", nil)
			r.Header.Set("Range", rng)
			http.ServeContent(w, r, "song.flac", time.Time{}, bytes.NewReader([]byte("fLaCabcdef")))
			return w.Result(), nil
		}, ".flac"
	}
	s.MP3 = NewMP3("", t.TempDir(), 1<<20)
	converted := 0
	s.Transcode = func(_ context.Context, rel string, kbps int, w io.Writer) error {
		converted++
		_, err := fmt.Fprintf(w, "ID3%d", kbps)
		return err
	}
	h, err := s.Song("fn:song", "", time.Minute)
	if err != nil || len(ranges) != 0 || converted != 0 || !h.Lossless() {
		t.Fatal(err, ranges, converted)
	}
	r := httptest.NewRequest("GET", h.Path, nil)
	r.Header.Set("Range", "bytes=3-5")
	w := httptest.NewRecorder()
	s.ServeHTTP(w, r)
	if w.Code != 206 || w.Body.String() != "Cab" || len(ranges) != 1 || ranges[0] != "bytes=3-5" || converted != 0 {
		t.Fatal(w.Code, w.Body.String(), ranges, converted)
	}
	for _, rate := range []int{320, 192, 128, 192, 320} {
		w := httptest.NewRecorder()
		if err := s.SongHereAt(w, httptest.NewRequest("GET", "/", nil), "fn:song", "", rate, false); err != nil || w.Body.String() != fmt.Sprintf("ID3%d", rate) {
			t.Fatal(err, w.Body.String())
		}
	}
	if converted != 3 || len(ranges) != 1 {
		t.Fatal(converted, ranges)
	}
	if _, ok := s.MP3.Cached("fn:song"); !ok {
		t.Fatal("lost the ordinary 320k cache key")
	}
}

type memTrack struct{ *bytes.Reader }

func (memTrack) Close() error { return nil }

func boundedTrack(data []byte, size int, version string) *media.Representation {
	return &media.Representation{Format: "mp3", Version: version, Duration: time.Minute, Size: int64(size), Open: func(context.Context) (media.Reader, error) { return memTrack{bytes.NewReader(data)}, nil }}
}

func TestIndependentSongHTTP(t *testing.T) {
	s := New("http://music.example.com", "")
	first := []byte{1, 0, 2, 0, 3, 0, 4, 0}
	m := boundedTrack(append(first, 9, 0, 8, 0), len(first), "one")
	m.Format = "wav"
	s.Media = func(string) *media.Representation { return m }
	h, err := s.Song("fn:x", "", 0)
	if err != nil || !strings.HasSuffix(h.Path, ".wav") || h.Duration != time.Minute {
		t.Fatal(h, err)
	}
	get := func(method, rng, match, ifRange string, code int, want []byte) *httptest.ResponseRecorder {
		t.Helper()
		r := httptest.NewRequest(method, h.Path, nil)
		r.Header.Set("Range", rng)
		r.Header.Set("If-None-Match", match)
		r.Header.Set("If-Range", ifRange)
		w := httptest.NewRecorder()
		s.ServeHTTP(w, r)
		if w.Code != code || code < 400 && !bytes.Equal(w.Body.Bytes(), want) {
			t.Fatalf("%s %s: %d %x", method, rng, w.Code, w.Body.Bytes())
		}
		return w
	}
	w := get("HEAD", "", "", "", 200, nil)
	etag := w.Header().Get("ETag")
	if etag == "" || w.Header().Get("Content-Length") != "8" || w.Header().Get("Content-Type") != "audio/wav" {
		t.Fatal(w.Header())
	}
	m = boundedTrack([]byte("different"), 9, "two")
	get("GET", "", etag, "", 304, nil)
	get("GET", "bytes=2-4", "", "\"old\"", 200, first)
	get("GET", "bytes=-3", "", etag, 206, first[5:])
	get("GET", "bytes=3-", "", "", 206, first[3:])
	for i := range first {
		for j := i; j < len(first)+2; j++ {
			get("GET", fmt.Sprintf("bytes=%d-%d", i, j), "", etag, 206, first[i:min(j+1, len(first))])
		}
	}
	for _, rng := range []string{"bytes=8-", "bytes=9-12", "bytes=5-1", "bytes=-foo"} {
		w = get("GET", rng, "", "", 416, nil)
		if rng == "bytes=8-" && w.Header().Get("Content-Range") != "bytes */8" {
			t.Fatal(w.Header())
		}
	}
}

func TestIndependentSongNoFallback(t *testing.T) {
	s := New("http://music.example.com", "")
	s.MP3 = NewMP3("unused", t.TempDir(), 0)
	s.RemotePrefixes = []string{"fn:"}
	s.Remote = func(string) (Opener, string) { t.Fatal("opened the album"); return nil, "" }
	m := boundedTrack(nil, 100, "bad")
	m.Open = func(context.Context) (media.Reader, error) { return nil, io.ErrUnexpectedEOF }
	s.Media = func(string) *media.Representation { return m }
	if !s.Openable("fn:1") {
		t.Fatal("probe tried to open the song")
	}
	if _, err := s.SongMP3(t.Context(), "fn:1", "", 0); err == nil {
		t.Fatal("registered broken song")
	}
	if _, err := s.Song("fn:1", "", 0); err == nil {
		t.Fatal("registered broken song")
	}
	for _, kbps := range []int{0, 320, 192, 128} {
		r := httptest.NewRequest("GET", "/", nil)
		w := httptest.NewRecorder()
		if kbps > 0 {
			_ = s.SongHereAt(w, r, "fn:1", "", kbps, true)
		} else {
			_ = s.SongHere(w, r, "fn:1", "", true)
		}
		if w.Code != 502 {
			t.Fatal(kbps, w.Code)
		}
	}
}

func TestIndependentSongResume(t *testing.T) {
	s := New("http://music.example.com", "")
	frame := make([]byte, 417)
	copy(frame, []byte{0xff, 0xfb, 0x90, 0})
	data := bytes.Repeat(frame, 200)
	m := boundedTrack(append(data, []byte("next track")...), len(data), "1")
	s.Media = func(string) *media.Representation { return m }
	h, err := s.Song("fn:2", "", 0)
	if err != nil {
		t.Fatal(err)
	}
	for _, at := range []time.Duration{30 * time.Second, 45 * time.Second} {
		n, _, err := h.Resume(t.Context(), at)
		if err != nil {
			t.Fatal(err)
		}
		w := httptest.NewRecorder()
		s.ServeHTTP(w, httptest.NewRequest("GET", n.Path, nil))
		if w.Code != 200 || !bytes.Equal(w.Body.Bytes(), data[len(data)*int(at/time.Second)/60:]) || w.Header().Get("ETag") == "" {
			t.Fatal(w.Code, w.Body.Len(), w.Header())
		}
	}
}

func TestResumeCacheBudget(t *testing.T) {
	s := New("http://music.example.com", "")
	frame := make([]byte, 417)
	copy(frame, []byte{0xff, 0xfb, 0x90, 0})
	data := bytes.Repeat(frame, 200)
	m := boundedTrack(data, len(data), "one")
	open := m.Open
	var waits []time.Duration
	m.Open = func(ctx context.Context) (media.Reader, error) {
		deadline, _ := ctx.Deadline()
		waits = append(waits, time.Until(deadline))
		return open(ctx)
	}
	s.Media = func(string) *media.Representation { return m }
	h, err := s.Song("fn:x", "", 0)
	if err != nil {
		t.Fatal(err)
	}
	if _, _, err = h.Resume(t.Context(), 30*time.Second); err != nil {
		t.Fatal(err)
	}
	if len(waits) != 2 || waits[0] < 89*time.Second || waits[1] < 89*time.Second || waits[1] > 90*time.Second {
		t.Fatalf("open budgets at first play and resume: %v", waits)
	}
	s.Media = nil
	s.RemotePrefixes = []string{"fn:"}
	s.Remote = func(string) (Opener, string) {
		return func(ctx context.Context, _ string) (*http.Response, error) {
			deadline, _ := ctx.Deadline()
			if wait := time.Until(deadline); wait < 7*time.Second || wait > 8*time.Second {
				t.Fatalf("ordinary probe budget: %v", wait)
			}
			return nil, io.ErrUnexpectedEOF
		}, ".mp3"
	}
	h, err = s.Song("fn:y", "", time.Minute)
	if err != nil {
		t.Fatal(err)
	}
	if _, _, err = h.Resume(t.Context(), 30*time.Second); err != io.ErrUnexpectedEOF {
		t.Fatal(err)
	}
}
