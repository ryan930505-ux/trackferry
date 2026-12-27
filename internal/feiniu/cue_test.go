package feiniu

import (
	"bytes"
	"context"
	"errors"
	"io"
	"os"
	"slices"
	"sync"
	"testing"
	"testing/synctest"
	"time"

	"trackferry/internal/media"
	"trackferry/internal/stream"
)

func testCueCache(t *testing.T, f *converter, ms int64) (*CueCache, media.CueSource) {
	c := &CueCache{Manager: f.serve(t), MP3: stream.NewMP3("unused", t.TempDir(), 1<<20)}
	return c, media.CueSource{Scope: c.Scope(), Format: "flac", Rate: f.rate, DeclaredMS: ms}
}

func TestCueOnlyUsesVerifiedTranscode(t *testing.T) {
	f := &converter{rate: 44100, pieces: []int{77, 76, 20}}
	c, src := testCueCache(t, f, 4520)
	m := c.Manager
	ctx := t.Context()
	if _, _, err := m.Songs(ctx, 1, 50); err != nil {
		t.Fatal(err)
	}
	if l, err := m.Lyrics(ctx, "g1"); err != nil || l != "single lyric" {
		t.Fatal(l, err)
	}
	if _, err := m.Open(ctx, "g1", ""); !errors.Is(err, ErrCue) || m.Playable(ctx, "g1") {
		t.Fatal(err)
	}
	if _, err := m.MP3(ctx, "g1", 128, 44100, io.Discard); !errors.Is(err, ErrCue) {
		t.Fatal(err)
	}
	cue, n, r, err := c.Verify(ctx, "g1", src)
	if err != nil || r.SampleRate != 44100 || n != int64(f.audio.Len()) || r.Duration.Milliseconds() != 4519 || cue.MissingMS != 0 {
		t.Fatal(cue, n, r, err)
	}
	want := bytes.Clone(f.audio.Bytes())
	path, ok := c.MP3.Cached(cueKey("g1", cue))
	if !ok {
		t.Fatal("missing verified file")
	}
	if err := os.Remove(path); err != nil {
		t.Fatal(err)
	}
	var wg sync.WaitGroup
	for range 10 {
		wg.Go(func() {
			h, err := c.Open(ctx, "g1", cue, n)
			if err != nil {
				t.Error(err)
				return
			}
			defer h.Close()
			b := make([]byte, n)
			if _, err := h.ReadAt(b, 0); err != nil || !bytes.Equal(b, want) {
				t.Error("not the same song", err)
			}
		})
	}
	wg.Wait()
	if f.starts != 2 || f.originals != 0 {
		t.Fatal(f.starts, f.originals)
	}
	c.MP3 = stream.NewMP3("", c.MP3.Where(), 1<<20)
	h, err := c.Open(ctx, "g1", cue, n)
	if err != nil || f.starts != 2 {
		t.Fatal(err, f.starts)
	}
	h.Close()
	if err := os.Remove(path); err != nil {
		t.Fatal(err)
	}
	f.pieces = []int{77, 76, 21}
	if _, err := c.Open(ctx, "g1", cue, n); !errors.Is(err, ErrCueChanged) {
		t.Fatal(err)
	}
	if _, ok := c.MP3.Cached(cueKey("g1", cue)); ok {
		t.Fatal("replaced audio under an old ETag")
	}
}

func TestCueLengthAndFailure(t *testing.T) {
	for name, tc := range map[string]struct {
		f    *converter
		ms   int64
		want error
	}{
		"zero":           {&converter{rate: 44100}, 0, ErrCueLength},
		"past end":       {&converter{rate: 44100, startError: true}, 230000, ErrCueStart},
		"short list":     {&converter{rate: 44100, pieces: []int{77, 77}}, 230000, ErrCueLength},
		"missing middle": {&converter{rate: 48000, pieces: []int{80, 80, 40}, lost: map[int]bool{1: true}}, 4800, nil},
		"long tail":      {&converter{rate: 48000, pieces: []int{80, 100}, lost: map[int]bool{1: true}}, 4320, nil},
		"wrong rate":     {&converter{rate: 44100, pieces: []int{77, 40}, lost: map[int]bool{1: true}}, 3056, nil},
		"disconnect":     {&converter{rate: 48000, pieces: []int{80, 40}, interrupted: true}, 2880, nil},
		"html":           {&converter{rate: 44100, pieces: []int{77}, raw: []byte("<html>")}, 2011, nil},
		"album":          {&converter{rate: 44100, pieces: []int{77}, raw: []byte("fLaC album")}, 2011, nil},
		"low bitrate":    {&converter{rate: 44100, pieces: []int{77}, kbps: 128}, 2011, nil},
		"bad frames":     {&converter{rate: 44100, pieces: []int{77, 40}, junk: true}, 3056, nil},
	} {
		t.Run(name, func(t *testing.T) {
			c, src := testCueCache(t, tc.f, tc.ms)
			if _, _, _, err := c.Verify(t.Context(), "g1", src); err == nil || tc.want != nil && !errors.Is(err, tc.want) {
				t.Fatal(err)
			}
			files, err := os.ReadDir(c.MP3.Where())
			if err != nil || len(files) != 0 || tc.f.originals != 0 {
				t.Fatal(files, err, tc.f.originals)
			}
		})
	}
}
func TestCue48KLastSegment(t *testing.T) {
	for _, lost := range []bool{false, true} {
		f := &converter{rate: 48000, pieces: []int{80, 80, 40}, lost: map[int]bool{2: lost}}
		c, src := testCueCache(t, f, 4800)
		cue, n, r, err := c.Verify(t.Context(), "g1", src)
		want := 4800 * time.Millisecond
		if lost {
			want -= 960 * time.Millisecond
		}
		if err != nil || r.Duration != want || cue.MissingMS != 4800-want.Milliseconds() || n != int64(f.audio.Len()) || !f.quit {
			t.Fatal(cue, n, r, err)
		}
	}
}

func TestCue48KTimeoutBeforeAndAfterHeaders(t *testing.T) {
	old := lastWait
	lastWait = 250 * time.Millisecond
	defer func() { lastWait = old }()
	for _, body := range []bool{false, true} {
		f := &converter{rate: 48000, pieces: []int{80, 40}, hang: map[int]bool{1: true}, stallBody: body}
		c, src := testCueCache(t, f, 2880)
		cue, _, _, err := c.Verify(t.Context(), "g1", src)
		if body && err == nil {
			t.Fatal("kept a timed-out partial body")
		}
		if !body && (err != nil || cue.MissingMS != 960) {
			t.Fatal(cue, err)
		}
	}
}

func TestCueCancelledListenerAndAccountChange(t *testing.T) {
	f := &converter{rate: 44100, pieces: []int{77, 76, 20}}
	c, src := testCueCache(t, f, 4520)
	cue, n, _, err := c.Verify(t.Context(), "g1", src)
	if err != nil {
		t.Fatal(err)
	}
	key := cueKey("g1", cue)
	path, _ := c.MP3.Cached(key)
	if err := os.Remove(path); err != nil {
		t.Fatal(err)
	}
	f.pause, f.resume = make(chan struct{}, 1), make(chan struct{})
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	first := make(chan error, 1)
	go func() { _, err := c.Open(ctx, "g1", cue, n); first <- err }()
	select {
	case <-f.pause:
	case err := <-first:
		t.Fatal(err)
	case <-time.After(5 * time.Second):
		t.Fatal("no conversion")
	}
	cancel()
	if err := <-first; !errors.Is(err, context.Canceled) {
		t.Fatal(err)
	}
	if _, ok := c.MP3.Cached(key); ok {
		t.Fatal("partial file visible")
	}
	close(f.resume)
	h, err := c.Open(t.Context(), "g1", cue, n)
	if err != nil {
		t.Fatal(err)
	}
	h.Close()
	if f.starts != 2 {
		t.Fatal(f.starts)
	}
	c.Manager.mu.Lock()
	c.Manager.ses.User = "another"
	c.Manager.mu.Unlock()
	if _, err := c.Open(t.Context(), "g1", cue, n); !errors.Is(err, ErrNotLinked) {
		t.Fatal("reused a different account's audio", err)
	}
}

func TestCuePlaybackPassesWaitingScan(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		var slot cueSlot
		if err := slot.take(t.Context(), false); err != nil {
			t.Fatal(err)
		}
		turns := make(chan string)
		start := func(name string, background bool) {
			go func() {
				if err := slot.take(t.Context(), background); err != nil {
					t.Error(err)
					return
				}
				defer slot.release()
				turns <- name
			}()
			synctest.Wait()
		}
		start("scan", true)
		start("play", false)
		slot.release()
		if first, second := <-turns, <-turns; first != "play" || second != "scan" {
			t.Fatal(first, second)
		}
	})
}

// 6. 连续切歌时，还没拿到槽位且已无任何等待者的飞牛转码任务应立即撤掉，不挡住真正要放的那首。
func TestCueCancelledQueuedJobDoesNotBlockNext(t *testing.T) {
	f := &converter{rate: 44100, pieces: []int{77, 76, 20}}
	c, src := testCueCache(t, f, 4520)
	ctx := t.Context()

	// 先验好三首歌并清掉磁盘缓存，模拟播放时按需重建。
	var cues [3]*media.Cue
	var sizes [3]int64
	guids := [3]string{"gA", "gB", "gC"}
	for i, g := range guids {
		var err error
		cues[i], sizes[i], _, err = c.Verify(ctx, g, src)
		if err != nil {
			t.Fatal(err)
		}
		if p, ok := c.MP3.Cached(cueKey(g, cues[i])); ok {
			_ = os.Remove(p)
		}
	}
	f.mu.Lock()
	f.startedGUIDs = nil
	f.mu.Unlock()

	// A 先拿到槽位并停在转码中。
	f.pause, f.resume = make(chan struct{}, 4), make(chan struct{})
	aDone := make(chan error, 1)
	go func() {
		h, err := c.Open(ctx, "gA", cues[0], sizes[0])
		if err == nil {
			h.Close()
		}
		aDone <- err
	}()
	select {
	case <-f.pause:
	case err := <-aDone:
		t.Fatalf("gA exited early: %v", err)
	case <-time.After(5 * time.Second):
		t.Fatal("gA did not start")
	}

	// B 排队等待槽位，随后用户切歌取消 B。
	ctxB, cancelB := context.WithCancel(ctx)
	bDone := make(chan error, 1)
	go func() {
		_, err := c.Open(ctxB, "gB", cues[1], sizes[1])
		bDone <- err
	}()
	// 等 B 进入 cueSlot.take 排队。
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		c.Manager.cueSlot.mu.Lock()
		fg := c.Manager.cueSlot.foreground
		c.Manager.cueSlot.mu.Unlock()
		if fg > 0 {
			break
		}
		time.Sleep(time.Millisecond)
	}
	cancelB()
	if err := <-bDone; !errors.Is(err, context.Canceled) {
		t.Fatalf("expected gB canceled, got %v", err)
	}
	// 等 B 撤掉并退还 foreground 计数。
	deadline = time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		c.Manager.cueSlot.mu.Lock()
		fg := c.Manager.cueSlot.foreground
		c.Manager.cueSlot.mu.Unlock()
		if fg == 0 {
			break
		}
		time.Sleep(time.Millisecond)
	}

	// 启动真正要放的 C，然后放行 A 与 C。
	cDone := make(chan error, 1)
	go func() {
		h, err := c.Open(ctx, "gC", cues[2], sizes[2])
		if err == nil {
			h.Close()
		}
		cDone <- err
	}()
	close(f.resume)

	if err := <-aDone; err != nil {
		t.Fatalf("gA failed: %v", err)
	}
	if err := <-cDone; err != nil {
		t.Fatalf("gC failed: %v", err)
	}
	f.mu.Lock()
	got := slices.Clone(f.startedGUIDs)
	f.mu.Unlock()
	if slices.Contains(got, "gB") {
		t.Fatalf("abandoned queued track gB should never start transcode, started=%v", got)
	}
	if !slices.Equal(got, []string{"gA", "gC"}) {
		t.Fatalf("expected transcode order [gA gC], got %v", got)
	}
}

// 10. 重新列举到同一 GUID 已不是整轨时，markCue 应去掉整轨标记。
func TestFeiniuMarkCueClearsWhenNoLongerCue(t *testing.T) {
	f := &converter{rate: 44100, pieces: []int{77}}
	m := f.serve(t)
	m.markCue(m.cl, []Song{{GUID: "g1", Cue: true}})
	if !m.isCue("g1") {
		t.Fatal("expected g1 marked as cue")
	}
	if _, err := m.Open(t.Context(), "g1", ""); !errors.Is(err, ErrCue) {
		t.Fatalf("expected ErrCue, got %v", err)
	}
	m.markCue(m.cl, []Song{{GUID: "g1", Cue: false}})
	if m.isCue("g1") {
		t.Fatal("expected g1 cue mark cleared")
	}
	resp, err := m.Open(t.Context(), "g1", "")
	if err != nil {
		t.Fatalf("open non-cue g1 failed: %v", err)
	}
	resp.Body.Close()
}

func TestStandaloneDTSVerifiedMP3(t *testing.T) {
	// ~305 seconds at 44.1 kHz. The converter emits synthetic MPEG frames.
	f := &converter{rate: 44100, pieces: slices.Repeat([]int{77}, 151)}
	f.pieces = append(f.pieces, 49)
	c, src := testCueCache(t, f, 305000)
	c.MP3 = stream.NewMP3("unused", t.TempDir(), 32<<20)
	src.DTS, src.Format = true, "wav"
	m := c.Manager
	song := Song{GUID: "record"}
	song.Audio.Path, song.Audio.Codec = "河岛.wav", "dts"
	m.markCue(m.cl, []Song{song})
	ctx := t.Context()
	if _, err := m.Open(ctx, song.GUID, "bytes=0-5"); !errors.Is(err, ErrCue) {
		t.Fatal(err)
	}
	if _, err := m.Lyrics(ctx, song.GUID); err != nil {
		t.Fatal(err)
	}
	cue, size, result, err := c.Verify(ctx, song.GUID, src)
	if err != nil || result.SampleRate != 44100 || result.MissingTail != 0 || !cue.Source.DTS || size != int64(f.audio.Len()) {
		t.Fatal(cue, size, result, err)
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	output := f.started["output"].(map[string]any)
	if output["bitrate"] != float64(320) || output["channel"] != float64(2) || output["codec"] != "mp3" || f.originals != 0 {
		t.Fatal(f.started, f.originals)
	}
}
