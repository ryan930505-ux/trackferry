package stream

import (
	"context"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

// fakeFFmpeg copies its input ("-" = stdin) to its last argument, prefixed, or fails on "bad".
// A rate other than 320k shows in the prefix.
func fakeFFmpeg(t *testing.T) string {
	t.Helper()
	p := filepath.Join(t.TempDir(), "ffmpeg")
	script := `#!/bin/sh
in=""; br=""; c=""; prev=""; for a in "$@"; do [ "$prev" = "-i" ] && in="$a"; [ "$prev" = "-b:a" ] && br="$a"; [ "$prev" = "-c:a" ] && c="$a"; prev="$a"; out="$a"; done
sleep 0.1
if [ "$in" = "-" ]; then data="$(cat)"; else data="$(cat "$in")"; fi
case "$data" in *bad*) echo "Invalid data" >&2; exit 1;; esac
tag="MP3"; [ "$br" != "320k" ] && tag="MP3@$br"; [ "$c" = "aac" ] && tag="AAC@$br"
printf '%s:%s' "$tag" "$data" > "$out"
`
	if err := os.WriteFile(p, []byte(script), 0o755); err != nil {
		t.Fatal(err)
	}
	return p
}

func TestMP3ConvertsOnceAndKeepsIt(t *testing.T) {
	m := NewMP3(fakeFFmpeg(t), t.TempDir(), 1<<20)
	src := filepath.Join(t.TempDir(), "a.flac")
	os.WriteFile(src, []byte("song"), 0o644)
	var wg sync.WaitGroup
	paths := make([]string, 3)
	for i := range paths {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			p, err := m.Convert(context.Background(), "k", src, nil)
			if err != nil {
				t.Error(err)
			}
			paths[i] = p
		}(i)
	}
	wg.Wait()
	if paths[0] == "" || paths[0] != paths[1] || paths[1] != paths[2] {
		t.Fatal(paths)
	}
	if b, _ := os.ReadFile(paths[0]); string(b) != "MP3:song" {
		t.Fatalf("%q", b)
	}
	os.Remove(src) // from now on only the kept file serves
	if p, err := m.Convert(context.Background(), "k", src, nil); err != nil || p != paths[0] {
		t.Fatal(p, err)
	}
}

func TestMP3FailureLeavesNothing(t *testing.T) {
	dir := t.TempDir()
	m := NewMP3(fakeFFmpeg(t), dir, 1<<20)
	_, err := m.Convert(context.Background(), "k", "-", io.NopCloser(strings.NewReader("bad")))
	if err == nil || !strings.Contains(err.Error(), "Invalid data") {
		t.Fatal(err)
	}
	if es, _ := os.ReadDir(dir); len(es) != 0 {
		t.Fatal("left behind", es)
	}
	if _, ok := m.Cached("k"); ok {
		t.Fatal("a failure was kept")
	}
}

func TestMP3StaysUnderItsCap(t *testing.T) {
	dir := t.TempDir()
	m := NewMP3(fakeFFmpeg(t), dir, 25)
	for _, k := range []string{"a", "b", "c"} {
		if _, err := m.Convert(context.Background(), k, "-", io.NopCloser(strings.NewReader("0123456789"))); err != nil {
			t.Fatal(err)
		}
		time.Sleep(20 * time.Millisecond)
	}
	if _, ok := m.Cached("a"); ok {
		t.Fatal("the oldest should be gone")
	}
	if _, ok := m.Cached("c"); !ok {
		t.Fatal("the newest must stay")
	}
}

func TestMP3CallerGivesUpButTheConversionIsKept(t *testing.T) {
	m := NewMP3(fakeFFmpeg(t), t.TempDir(), 1<<20)
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Millisecond)
	defer cancel()
	if _, err := m.Convert(ctx, "k", "-", io.NopCloser(strings.NewReader("x"))); err == nil {
		t.Fatal("should not wait")
	}
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		if _, ok := m.Cached("k"); ok {
			return
		}
		time.Sleep(20 * time.Millisecond)
	}
	t.Fatal("the conversion was not kept")
}

func TestSongMP3OnlyForLossless(t *testing.T) {
	music := t.TempDir()
	os.WriteFile(filepath.Join(music, "a.mp3"), []byte("x"), 0o644)
	os.WriteFile(filepath.Join(music, "b.flac"), []byte("y"), 0o644)
	s := New("http://nas:1", music)
	s.MP3 = NewMP3(fakeFFmpeg(t), t.TempDir(), 1<<20)
	if _, err := s.SongMP3(context.Background(), "a.mp3", "", time.Minute); err != ErrNotLossless {
		t.Fatal(err)
	}
	h, err := s.SongMP3(context.Background(), "b.flac", "", time.Minute)
	if err != nil || !strings.HasSuffix(h.URL, ".mp3") || !h.Seekable() {
		t.Fatal(h, err)
	}
}

// 飞牛's songs are converted by 飞牛, ffmpeg or not; when it fails, ffmpeg takes over if it
// is there. Songs of the music folder need ffmpeg.
func TestFeiniuConvertsItsOwnSongs(t *testing.T) {
	music := t.TempDir()
	os.WriteFile(filepath.Join(music, "b.flac"), []byte("y"), 0o644)
	setup := func(ffmpeg string, fails bool) (*Server, *int) {
		s := New("http://nas:1", music)
		s.MP3 = NewMP3(ffmpeg, t.TempDir(), 1<<20)
		s.RemotePrefixes = []string{"fn:"}
		s.Remote = func(rel string) (Opener, string) {
			return func(context.Context, string) (*http.Response, error) {
				return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader("flac"))}, nil
			}, ".flac"
		}
		n := 0
		s.Transcode = func(ctx context.Context, rel string, kbps int, w io.Writer) error {
			n++
			if fails {
				w.Write([]byte("half"))
				return errors.New("飞牛不行")
			}
			_, err := w.Write([]byte("ID3FN:" + rel))
			return err
		}
		return s, &n
	}
	read := func(s *Server, rel string) string {
		p, err := s.mp3Of(context.Background(), rel)
		if err != nil {
			return "error: " + err.Error()
		}
		b, _ := os.ReadFile(p)
		return string(b)
	}

	s, n := setup("", false)
	if got := read(s, "fn:g1"); got != "ID3FN:fn:g1" {
		t.Errorf("without ffmpeg: %s", got)
	}
	if read(s, "fn:g1"); *n != 1 {
		t.Errorf("converted %d times", *n)
	}
	if _, err := s.mp3Of(context.Background(), "b.flac"); !errors.Is(err, ErrNoConverter) {
		t.Errorf("a file without ffmpeg: %v", err)
	}

	s, _ = setup(fakeFFmpeg(t), true)
	if got := read(s, "fn:g1"); got != "MP3:flac" {
		t.Errorf("飞牛 failed, ffmpeg there: %s", got)
	}
	s, _ = setup("", true)
	if got := read(s, "fn:g1"); !strings.Contains(got, "飞牛不行") {
		t.Errorf("飞牛 failed, no ffmpeg: %s", got)
	}
	if entries, _ := os.ReadDir(s.MP3.Dir); len(entries) != 0 {
		t.Errorf("a failed conversion left %d files", len(entries))
	}

	// A server without a converter may send the file as it is: not kept as MP3.
	for _, ffmpeg := range []string{"", fakeFFmpeg(t)} {
		s, _ = setup(ffmpeg, false)
		s.Transcode = func(ctx context.Context, rel string, kbps int, w io.Writer) error {
			_, err := w.Write([]byte("fLaC raw"))
			return err
		}
		got := read(s, "fn:g1")
		if ffmpeg == "" && !strings.Contains(got, "不是 MP3") {
			t.Errorf("raw from the server, no ffmpeg: %s", got)
		}
		if ffmpeg != "" && got != "MP3:flac" {
			t.Errorf("raw from the server, ffmpeg there: %s", got)
		}
	}
}

// A browser on a slow connection gets a smaller copy of any song, kept apart from the
// speakers' 320k one.
func TestSongHereAtALowerRate(t *testing.T) {
	music := t.TempDir()
	os.WriteFile(filepath.Join(music, "a.mp3"), []byte("x"), 0o644)
	os.WriteFile(filepath.Join(music, "b.flac"), []byte("y"), 0o644)
	s := New("http://nas:1", music)
	s.MP3 = NewMP3(fakeFFmpeg(t), t.TempDir(), 1<<20)
	getAs := func(rel string, kbps int, aac bool) string {
		w := httptest.NewRecorder()
		if err := s.SongHereAt(w, httptest.NewRequest("GET", "/api/here/audio", nil), rel, "", kbps, aac); err != nil {
			return "error: " + err.Error()
		}
		if want := map[bool]string{false: "audio/mpeg", true: "audio/mp4"}[aac && s.AAC()]; w.Header().Get("Content-Type") != want {
			return "type " + w.Header().Get("Content-Type")
		}
		return w.Body.String()
	}
	get := func(rel string, kbps int) string { return getAs(rel, kbps, false) }
	if got := get("a.mp3", 128); got != "MP3@128k:x" {
		t.Errorf("an MP3 at 128k: %s", got)
	}
	if !s.HasAt("a.mp3", 128, false) || s.HasAt("a.mp3", 192, false) || s.HasAt("a.mp3", 320, false) || s.HasAt("a.mp3", 128, true) {
		t.Error("kept copies are not told apart by rate")
	}
	if got := get("b.flac", 192); got != "MP3@192k:y" {
		t.Errorf("a FLAC at 192k: %s", got)
	}
	if p, err := s.mp3Of(context.Background(), "b.flac"); err != nil {
		t.Fatal(err)
	} else if b, _ := os.ReadFile(p); string(b) != "MP3:y" {
		t.Errorf("the speakers' copy: %s", b)
	}
	if got := get("b.flac", 100); !strings.HasPrefix(got, "error") {
		t.Errorf("a rate that is not offered: %s", got)
	}

	// AAC when asked (#55): a copy of its own, in an .m4a beside the MP3s.
	if got := getAs("b.flac", 192, true); got != "AAC@192k:y" {
		t.Errorf("a FLAC as AAC: %s", got)
	}
	if !s.HasAt("b.flac", 192, true) || !s.HasAt("b.flac", 192, false) {
		t.Error("the AAC and the MP3 copies are not both kept")
	}
	if m4a, _ := filepath.Glob(filepath.Join(s.MP3.Dir, "*.m4a")); len(m4a) != 1 {
		t.Errorf("AAC copies: %v", m4a)
	}
	// Without ffmpeg nothing makes AAC: the browser gets MP3 from the server.
	s.MP3.FFmpeg = ""
	s.Transcode = func(ctx context.Context, rel string, kbps int, w io.Writer) error {
		_, err := w.Write([]byte("ID3 server"))
		return err
	}
	s.RemotePrefixes = []string{"fn:"}
	s.Remote = func(string) (Opener, string) {
		return func(context.Context, string) (*http.Response, error) { return nil, io.EOF }, ".flac"
	}
	if got := getAs("fn:g", 128, true); got != "ID3 server" {
		t.Errorf("AAC without ffmpeg: %s", got)
	}
}

// The copies may move to the disk mounted for the cache (#55): new ones go there, the old
// place is emptied of copies and of nothing else.
func TestMP3SetDir(t *testing.T) {
	m := NewMP3(fakeFFmpeg(t), t.TempDir(), 1<<20)
	src := filepath.Join(t.TempDir(), "a.flac")
	os.WriteFile(src, []byte("song"), 0o644)
	old, err := m.Convert(context.Background(), "a", src, nil)
	if err != nil {
		t.Fatal(err)
	}
	other := filepath.Join(m.Dir, "notes.txt")
	os.WriteFile(other, []byte("mine"), 0o644)
	to := t.TempDir()
	m.SetDir(to)
	p, err := m.Convert(context.Background(), "a", src, nil)
	if err != nil || filepath.Dir(p) != to {
		t.Fatalf("after the move: %s %v", p, err)
	}
	for range 50 {
		if _, err := os.Stat(old); os.IsNotExist(err) {
			break
		}
		time.Sleep(10 * time.Millisecond)
	}
	if _, err := os.Stat(old); !os.IsNotExist(err) {
		t.Error("the old copy is still there")
	}
	if _, err := os.Stat(other); err != nil {
		t.Error("a file that is not a copy went too")
	}
}

// 上游只发响应头后卡死时，共享转码任务超时必须主动关闭输入流并立刻释放唯一槽位，
// 紧接着下一首可及时拿到槽位；且同曲并发请求只打开一次上游。
func TestMP3ConvertOpenAtReleasesSlotWhenUpstreamStalls(t *testing.T) {
	m := NewMP3(fakeFFmpeg(t), t.TempDir(), 1<<20)
	m.Limit = 180 * time.Millisecond

	releaseUpstream := make(chan struct{})
	defer close(releaseUpstream)
	var openCount int
	var mu sync.Mutex

	stallSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		mu.Lock()
		openCount++
		mu.Unlock()
		w.WriteHeader(http.StatusOK)
		if fl, ok := w.(http.Flusher); ok {
			fl.Flush()
		}
		select {
		case <-releaseUpstream:
		case <-r.Context().Done():
		}
	}))
	defer stallSrv.Close()

	var wg sync.WaitGroup
	errs := make([]error, 3)
	for i := range errs {
		wg.Add(1)
		go func(idx int) {
			defer wg.Done()
			_, errs[idx] = m.ConvertOpenAt(context.Background(), "stall-song", func(ctx context.Context) (io.ReadCloser, error) {
				req, err := http.NewRequestWithContext(ctx, http.MethodGet, stallSrv.URL, nil)
				if err != nil {
					return nil, err
				}
				resp, err := stallSrv.Client().Do(req)
				if err != nil {
					return nil, err
				}
				return resp.Body, nil
			}, 320)
		}(i)
	}
	wg.Wait()
	for i, err := range errs {
		if err == nil {
			t.Fatalf("caller %d expected timeout error, got nil", i)
		}
	}
	mu.Lock()
	opens := openCount
	mu.Unlock()
	if opens != 1 {
		t.Fatalf("concurrent requests for same stalled song should open upstream once, got %d", opens)
	}

	// 紧接着下一首必须能在很短时间内拿到唯一槽位并完成转码（证明卡死上游没有占住槽位）
	m.Limit = 2 * time.Second
	nextCtx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	out, err := m.ConvertOpenAt(nextCtx, "healthy-next", func(context.Context) (io.ReadCloser, error) {
		return io.NopCloser(strings.NewReader("ok-song")), nil
	}, 320)
	if err != nil || out == "" {
		t.Fatalf("next song could not acquire slot promptly after stalled upstream timed out: out=%q err=%v", out, err)
	}
}

// 本地 HLS 分片内容改变后缓存键必须变化；无 #EXT-X-ENDLIST 的直播流必须立即拒绝。
func TestLocalHLSFingerprintDetectsSegmentChangeAndRejectsLive(t *testing.T) {
	dir := t.TempDir()
	seg := filepath.Join(dir, "seg0.ts")
	vod := filepath.Join(dir, "vod.m3u8")
	live := filepath.Join(dir, "live.m3u8")

	if err := os.WriteFile(seg, []byte("aaaa"), 0o644); err != nil {
		t.Fatal(err)
	}
	vodText := "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4.0,\nseg0.ts\n#EXT-X-ENDLIST\n"
	if err := os.WriteFile(vod, []byte(vodText), 0o644); err != nil {
		t.Fatal(err)
	}
	liveText := "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4.0,\nseg0.ts\n"
	if err := os.WriteFile(live, []byte(liveText), 0o644); err != nil {
		t.Fatal(err)
	}

	s := New("http://nas:1", dir)
	s.MP3 = NewMP3(fakeFFmpeg(t), t.TempDir(), 1<<20)

	k1, err := s.localKey("vod.m3u8")
	if err != nil {
		t.Fatal(err)
	}
	// 仅替换分片（长度变了），清单本身不动
	if err := os.WriteFile(seg, []byte("bbbbbbbb"), 0o644); err != nil {
		t.Fatal(err)
	}
	k2, err := s.localKey("vod.m3u8")
	if err != nil {
		t.Fatal(err)
	}
	if k1 == k2 {
		t.Fatalf("localKey did not change after HLS segment changed: %s", k1)
	}

	// 无 #EXT-X-ENDLIST 的直播清单在转码前即被拒绝
	_, err = s.mp3At(context.Background(), "live.m3u8", 320, false, false)
	if err == nil || !strings.Contains(err.Error(), "直播") {
		t.Fatalf("expected live HLS playlist rejected immediately, got err=%v", err)
	}

	// 多层主清单 → 子清单 → 分片：仅替换子清单下的分片，主清单 localKey 必须变化
	subSeg := filepath.Join(dir, "sub0.ts")
	subVod := filepath.Join(dir, "sub.m3u8")
	master := filepath.Join(dir, "master.m3u8")
	if err := os.WriteFile(subSeg, []byte("1111"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(subVod, []byte("#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4.0,\nsub0.ts\n#EXT-X-ENDLIST\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(master, []byte("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=128000\nsub.m3u8\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	mk1, err := s.localKey("master.m3u8")
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(subSeg, []byte("22222222"), 0o644); err != nil {
		t.Fatal(err)
	}
	mk2, err := s.localKey("master.m3u8")
	if err != nil {
		t.Fatal(err)
	}
	if mk1 == mk2 {
		t.Fatalf("master localKey did not change after child playlist segment updated: %s", mk1)
	}

	// 主清单指向无 #EXT-X-ENDLIST 的直播子清单也必须立即拒绝
	liveMaster := filepath.Join(dir, "live-master.m3u8")
	if err := os.WriteFile(liveMaster, []byte("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=128000\nlive.m3u8\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	_, err = s.mp3At(context.Background(), "live-master.m3u8", 320, false, false)
	if err == nil || !strings.Contains(err.Error(), "直播") {
		t.Fatalf("expected master playlist pointing to live child rejected immediately, got err=%v", err)
	}
}

func TestMP3NewCleansStalePartsAndKeepsMP3(t *testing.T) {
	dir := t.TempDir()
	stale1 := filepath.Join(dir, "abc.mp3.part")
	stale2 := filepath.Join(dir, "abc.mp3.7.part")
	keep := filepath.Join(dir, "abc.mp3")
	for _, p := range []string{stale1, stale2, keep} {
		if err := os.WriteFile(p, []byte("x"), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	_ = NewMP3("", dir, 1<<20)
	for _, p := range []string{stale1, stale2} {
		if _, err := os.Stat(p); !os.IsNotExist(err) {
			t.Fatalf("stale part %s was not cleaned on startup", p)
		}
	}
	if _, err := os.Stat(keep); err != nil {
		t.Fatalf("existing mp3 should remain: %v", err)
	}
}

func TestOriginalOnlyUsesLocalConverter(t *testing.T) {
	s := New("http://127.0.0.1", t.TempDir())
	s.RemotePrefixes = []string{"fn:"}
	s.OriginalOnly = func(rel string) bool { return rel == "fn:single" || rel == "fn:alac" }
	s.Remote = func(rel string) (Opener, string) {
		ext := ".flac"
		if rel == "fn:alac" {
			ext = ".alac"
		}
		return func(context.Context, string) (*http.Response, error) {
			return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader("whole"))}, nil
		}, ext
	}
	s.Transcode = func(context.Context, string, int, io.Writer) error {
		t.Error("requested remote cut")
		return errors.New("cut")
	}
	s.MP3 = NewMP3("", t.TempDir(), 1<<20)
	if _, err := s.mp3At(t.Context(), "fn:single", 320, false, false); !errors.Is(err, ErrNoConverter) {
		t.Fatal(err)
	}
	s.MP3 = NewMP3(fakeFFmpeg(t), t.TempDir(), 1<<20)
	for _, tc := range []struct {
		rate int
		aac  bool
		want string
	}{{320, false, "MP3:whole"}, {128, false, "MP3@128k:whole"}, {192, true, "AAC@192k:whole"}} {
		p, err := s.mp3At(t.Context(), "fn:single", tc.rate, tc.rate != 320, tc.aac)
		if err != nil {
			t.Fatal(err)
		}
		if b, err := os.ReadFile(p); err != nil || string(b) != tc.want {
			t.Fatal(string(b), err)
		}
	}
	if _, err := s.mp3Of(t.Context(), "fn:alac"); err != nil {
		t.Fatal(err)
	}
	if it, ext, err := s.song("fn:alac", "", time.Minute); err != nil || ext != ".m4a" || it.ctype != "audio/mp4" {
		t.Fatal(ext, err)
	}
}
