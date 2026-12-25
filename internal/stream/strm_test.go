package stream

import (
	"bytes"
	"errors"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestSTRMRemoteRedirectAndRangeProxy(t *testing.T) {
	payload := bytes.Repeat([]byte("ABCDEF0123456789"), 64)
	var seenRange string
	var srv *httptest.Server
	srv = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/redirect":
			http.Redirect(w, r, srv.URL+"/audio/song.mp3", http.StatusFound)
		case "/audio/song.mp3":
			seenRange = r.Header.Get("Range")
			w.Header().Set("Content-Type", "audio/mpeg")
			http.ServeContent(w, r, "song.mp3", time.Unix(1700000000, 0), bytes.NewReader(payload))
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()

	dir := t.TempDir()
	strmPath := filepath.Join(dir, "网盘曲目.mp3.strm")
	if err := os.WriteFile(strmPath, []byte(srv.URL+"/redirect\n"), 0o644); err != nil {
		t.Fatal(err)
	}

	s := New("http://127.0.0.1:18561", dir)
	if !s.Openable("网盘曲目.mp3.strm") {
		t.Fatal("expected remote strm to be openable")
	}

	// 验证 SongHere 跟随 302 并透传 Range。
	w := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/here/audio", nil)
	req.Header.Set("Range", "bytes=10-29")
	if err := s.SongHere(w, req, "网盘曲目.mp3.strm", "网盘曲目", false); err != nil {
		t.Fatal(err)
	}
	if w.Code != http.StatusPartialContent {
		t.Fatalf("status = %d, want 206", w.Code)
	}
	if seenRange != "bytes=10-29" {
		t.Fatalf("forwarded Range = %q, want bytes=10-29", seenRange)
	}
	if !bytes.Equal(w.Body.Bytes(), payload[10:30]) {
		t.Fatalf("body mismatch: got %q", w.Body.Bytes())
	}

	// 验证音箱投放注册的 Song 句柄同样可拉流。
	h, err := s.Song("网盘曲目.mp3.strm", "网盘曲目", time.Minute)
	if err != nil {
		t.Fatal(err)
	}
	w2 := httptest.NewRecorder()
	s.ServeHTTP(w2, httptest.NewRequest(http.MethodGet, strings.TrimPrefix(h.URL, "http://127.0.0.1:18561"), nil))
	if w2.Code != http.StatusOK || !bytes.Equal(w2.Body.Bytes(), payload) {
		t.Fatalf("stream serve status=%d len=%d", w2.Code, w2.Body.Len())
	}
}

func TestSTRMLocalTarget(t *testing.T) {
	musicDir := t.TempDir()
	extDir := t.TempDir()
	audioData := []byte("ID3fake-local-mp3-content")
	target := filepath.Join(extDir, "real.mp3")
	if err := os.WriteFile(target, audioData, 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(musicDir, "指向本地.strm"), []byte(target+"\n"), 0o644); err != nil {
		t.Fatal(err)
	}

	s := New("http://127.0.0.1:18561", musicDir)
	if !s.Openable("指向本地.strm") {
		t.Fatal("expected local strm to be openable")
	}
	w := httptest.NewRecorder()
	if err := s.SongHere(w, httptest.NewRequest(http.MethodGet, "/api/here/audio", nil), "指向本地.strm", "本地", false); err != nil {
		t.Fatal(err)
	}
	if w.Code != http.StatusOK || !bytes.Equal(w.Body.Bytes(), audioData) {
		t.Fatalf("local strm status=%d body=%q", w.Code, w.Body.Bytes())
	}
}

func TestHLSNeedsFFmpegAndPassesWhitelist(t *testing.T) {
	musicDir := t.TempDir()
	hlsPath := filepath.Join(musicDir, "live.m3u8")
	if err := os.WriteFile(hlsPath, []byte("#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10,\nseg0.ts\n#EXT-X-ENDLIST\n"), 0o644); err != nil {
		t.Fatal(err)
	}

	// 1. 无 ffmpeg 时返回明确中文错误。
	sNoFF := New("http://127.0.0.1:18561", musicDir)
	sNoFF.MP3 = NewMP3("", t.TempDir(), 10<<20)
	if err := sNoFF.SongHere(httptest.NewRecorder(), httptest.NewRequest(http.MethodGet, "/", nil), "live.m3u8", "live", false); !errors.Is(err, ErrHLSNeedsFFmpeg) {
		t.Fatalf("want ErrHLSNeedsFFmpeg, got %v", err)
	}

	// 2. 使用假 ffmpeg 脚本验证带 protocol_whitelist 与 allowed_extensions 并输出缓存 MP3。
	argsLog := filepath.Join(t.TempDir(), "ffmpeg.args")
	fakeFF := filepath.Join(t.TempDir(), "fake-ffmpeg.sh")
	script := "#!/bin/sh\nprintf '%s\n' \"$@\" > " + argsLog + "\nfor last; do :; done\nprintf 'ID3FAKEHLSMP3' > \"$last\"\n"
	if err := os.WriteFile(fakeFF, []byte(script), 0o755); err != nil {
		t.Fatal(err)
	}

	s := New("http://127.0.0.1:18561", musicDir)
	s.MP3 = NewMP3(fakeFF, t.TempDir(), 10<<20)
	w := httptest.NewRecorder()
	if err := s.SongHere(w, httptest.NewRequest(http.MethodGet, "/", nil), "live.m3u8", "live", false); err != nil {
		t.Fatal(err)
	}
	if w.Code != http.StatusOK || w.Body.String() != "ID3FAKEHLSMP3" {
		t.Fatalf("hls SongHere status=%d body=%q", w.Code, w.Body.String())
	}
	rawArgs, err := os.ReadFile(argsLog)
	if err != nil {
		t.Fatal(err)
	}
	argsStr := string(rawArgs)
	if !strings.Contains(argsStr, "-allowed_extensions") || !strings.Contains(argsStr, "-protocol_whitelist") {
		t.Fatalf("missing HLS ffmpeg flags: %s", argsStr)
	}
}

func TestSTRMLocalTargetMustBeAudio(t *testing.T) {
	musicDir := t.TempDir()
	extDir := t.TempDir()
	secret := filepath.Join(extDir, "config.json")
	if err := os.WriteFile(secret, []byte(`{"token":"演示"}`), 0o600); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(musicDir, "借道.strm"), []byte(secret+"\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	s := New("http://127.0.0.1:18561", musicDir)
	if s.Openable("借道.strm") {
		t.Fatal("a strm pointing at a non-audio file must not be playable")
	}
	w := httptest.NewRecorder()
	if err := s.SongHere(w, httptest.NewRequest(http.MethodGet, "/api/here/audio", nil), "借道.strm", "", false); err == nil {
		t.Fatalf("served a non-audio file: %d %q", w.Code, w.Body.String())
	}
}
