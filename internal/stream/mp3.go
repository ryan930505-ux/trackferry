package stream

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"sort"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

// Lossless is whether a file of this extension is converted for speakers that ask for MP3.
// Not .m4a: it is AAC as often as ALAC, and AAC to MP3 only loses.
func Lossless(ext string) bool {
	switch strings.ToLower(ext) {
	case ".flac", ".wav", ".ape", ".aiff", ".aif", ".wv", ".dsf", ".dff":
		return true
	}
	return false
}

// Lossless reports whether the handle serves a lossless original.
func (h *Handle) Lossless() bool {
	it := h.it
	return it != nil && it.ctype != "audio/mpeg" && (strings.Contains(it.ctype, "flac") || strings.Contains(it.ctype, "wav") || Lossless(filepath.Ext(it.path)))
}

// ErrNotLossless means the song is played as it is: there is nothing to convert.
var ErrNotLossless = errors.New("not a lossless file")

// FindFFmpeg returns the ffmpeg to use: the configured one, else the one on PATH, else "".
func FindFFmpeg(configured string) string {
	if configured != "" {
		if p, err := exec.LookPath(configured); err == nil {
			return p
		}
		return ""
	}
	p, _ := exec.LookPath("ffmpeg")
	return p
}

// MP3 converts lossless songs to 320 kbps MP3 with ffmpeg, whole, and keeps the results in
// a directory of bounded size. A conversion that fails leaves nothing behind.
type MP3 struct {
	FFmpeg string        // path of the ffmpeg binary
	Dir    string        // where the copies go, unless moved by SetDir
	Cap    int64         // bytes the directory may hold when no Grew is set; the least recently used go first
	Grew   func()        // set: the shared limit of every cache holds the directory, not Cap
	Limit  time.Duration // longest a conversion may take

	mu      sync.Mutex
	moved   atomic.Pointer[string]
	tmpSeq  atomic.Uint64
	running map[string]*conversion
	slot    chan struct{} // one ffmpeg at a time: a small NAS is not to be swamped
}

type conversion struct {
	done      chan struct{}
	path      string
	err       error
	waiters   int
	started   bool
	abandoned bool
	cancel    context.CancelFunc // 非 nil 表示尚未开始且无人等待时可撤销排队
}

// cleanParts 在启动或切入新目录前清理异常退出残留的 *.part 临时文件。
func cleanParts(dir string) {
	if dir == "" {
		return
	}
	entries, err := os.ReadDir(dir)
	if err != nil {
		return
	}
	for _, e := range entries {
		if !e.IsDir() && strings.HasSuffix(e.Name(), ".part") {
			os.Remove(filepath.Join(dir, e.Name()))
		}
	}
}

// NewMP3 prepares the converter; dir is created when needed.
func NewMP3(ffmpeg, dir string, capBytes int64) *MP3 {
	cleanParts(dir)
	return &MP3{FFmpeg: ffmpeg, Dir: dir, Cap: capBytes, Limit: 3 * time.Minute, running: map[string]*conversion{}, slot: make(chan struct{}, 1)}
}

// Where is the folder the copies go to now.
func (m *MP3) Where() string {
	if d := m.moved.Load(); d != nil {
		return *d
	}
	return m.Dir
}

// SetDir moves where new copies go (#55): the data folder, or a disk mounted for the cache.
// The copies kept at the old place are removed, as nothing finds them any more; one being
// played still plays to its end.
func (m *MP3) SetDir(dir string) {
	old := m.Where()
	if dir == old {
		return
	}
	cleanParts(dir)
	m.moved.Store(&dir)
	go func() {
		entries, _ := os.ReadDir(old)
		for _, e := range entries {
			if !e.IsDir() && (Converted(e.Name()) || strings.HasSuffix(e.Name(), ".part")) {
				os.Remove(filepath.Join(old, e.Name()))
			}
		}
	}()
}

// Cached returns the converted file of key when there is one.
func (m *MP3) Cached(key string) (string, bool) {
	p := m.pathOf(key)
	if fi, err := os.Stat(p); err == nil && fi.Size() > 0 {
		now := time.Now()
		os.Chtimes(p, now, now) // recently used: kept longest
		return p, true
	}
	return "", false
}

func (m *MP3) pathOf(key string) string {
	sum := sha256.Sum256([]byte(key))
	ext := ".mp3"
	if strings.HasSuffix(key, aacMark) {
		ext = ".m4a"
	}
	return filepath.Join(m.Where(), hex.EncodeToString(sum[:16])+ext)
}

// aacMark ends the key of a copy made as AAC (#55) rather than MP3: a browser may ask for it,
// as it sounds better than MP3 at the same rate. Speakers always get MP3.
const aacMark = "#aac"

// Converted is whether a file of the directory is a converted copy: MP3, or AAC in .m4a.
func Converted(name string) bool {
	return strings.HasSuffix(name, ".mp3") || strings.HasSuffix(name, ".m4a")
}

// variantAs is variant, as AAC when aac.
func variantAs(key string, kbps int, aac bool) string {
	if aac {
		return variant(key, kbps) + aacMark
	}
	return variant(key, kbps)
}

// ErrNoConverter means nothing here can convert the song: no ffmpeg, and no library server
// has it to convert. It is played as it is.
var ErrNoConverter = errors.New("没有能转这首歌的：没有 ffmpeg")

// Rates are the bit rates a song can be converted to. Speakers get the first; a browser on a
// slow connection may ask for less.
var Rates = []int{320, 192, 128}

// Rate reports whether kbps is one of Rates.
func Rate(kbps int) bool { return slices.Contains(Rates, kbps) }

// variant is the cache key of a song's copy at kbps; 320 keeps the key it always had.
func variant(key string, kbps int) string {
	if kbps == Rates[0] {
		return key
	}
	return fmt.Sprintf("%s@%dk", key, kbps)
}

// Convert returns the MP3 of key, converting it with ffmpeg first. in is a file path, or "-"
// with body carrying the source (it is closed). Callers asking for the same key share one
// conversion.
func (m *MP3) Convert(ctx context.Context, key, in string, body io.ReadCloser) (string, error) {
	return m.ConvertAt(ctx, key, in, body, Rates[0])
}

// ConvertAt is Convert at kbps, one of Rates; key names the copy at that rate.
func (m *MP3) ConvertAt(ctx context.Context, key, in string, body io.ReadCloser, kbps int) (string, error) {
	if m.FFmpeg == "" {
		if body != nil {
			body.Close()
		}
		return "", ErrNoConverter
	}
	return m.Make(ctx, key, func(ctx context.Context, tmp string) error {
		b := body
		if b != nil {
			defer b.Close()
		}
		return m.ffmpegWithCloser(ctx, in, cmdStdin(in, b), b, tmp, kbps, strings.HasSuffix(key, aacMark))
	}, func() {
		if body != nil {
			body.Close()
		}
	})
}

// ConvertOpenAt 在共享转码任务内部按任务超时上下文延迟打开上游流：
// 同一首并发请求只打开一次上游，且任务超时或取消时立即主动关闭响应体，防止卡死占住唯一转码槽位。
func (m *MP3) ConvertOpenAt(ctx context.Context, key string, open func(ctx context.Context) (io.ReadCloser, error), kbps int) (string, error) {
	if m.FFmpeg == "" {
		return "", ErrNoConverter
	}
	return m.Make(ctx, key, func(ctx context.Context, tmp string) error {
		b, err := open(ctx)
		if err != nil {
			return err
		}
		defer b.Close()
		return m.ffmpegWithCloser(ctx, "-", b, b, tmp, kbps, strings.HasSuffix(key, aacMark))
	}, nil)
}

func cmdStdin(in string, body io.ReadCloser) io.Reader {
	if in == "-" && body != nil {
		return body
	}
	return nil
}

// Make returns the MP3 of key, made by fill first: fill writes the whole file to tmp within
// the time it is given. unused, when set, runs when fill will not: the file was there, or
// another caller is making it. Callers asking for the same key share one making.
func (m *MP3) Make(ctx context.Context, key string, fill func(ctx context.Context, tmp string) error, unused func()) (string, error) {
	if unused == nil {
		unused = func() {}
	}
	if p, ok := m.Cached(key); ok {
		unused()
		return p, nil
	}
	m.mu.Lock()
	c, ok := m.running[key]
	if !ok {
		c = &conversion{done: make(chan struct{})}
		m.running[key] = c
		go func() {
			c.path, c.err = m.make(key, fill)
			m.mu.Lock()
			if m.running[key] == c {
				delete(m.running, key)
			}
			m.mu.Unlock()
			close(c.done)
		}()
	} else {
		unused()
	}
	m.mu.Unlock()
	select {
	case <-c.done:
		return c.path, c.err
	case <-ctx.Done():
		return "", ctx.Err() // the conversion goes on and is kept for the next time
	}
}

// MakeQueued 同 Make，但在任务调用 start() 拿到执行槽位前若已无任何等待者，会立即取消其 ctx
// 并移出排队，避免切歌残留任务阻塞后续播放；一旦 start() 返回 true，即使无人等待仍照旧完成并缓存。
func (m *MP3) MakeQueued(ctx context.Context, key string, fill func(ctx context.Context, start func() bool, tmp string) error) (string, error) {
	if p, ok := m.Cached(key); ok {
		return p, nil
	}
	if err := ctx.Err(); err != nil {
		return "", err
	}
	m.mu.Lock()
	c, ok := m.running[key]
	if !ok {
		jobCtx, jobCancel := context.WithTimeout(context.Background(), m.Limit)
		waitCtx, waitCancel := context.WithCancel(jobCtx)
		c = &conversion{done: make(chan struct{}), waiters: 1, cancel: waitCancel}
		m.running[key] = c
		start := func() bool {
			m.mu.Lock()
			defer m.mu.Unlock()
			if c.abandoned {
				return false
			}
			c.started = true
			return true
		}
		go func() {
			defer jobCancel()
			defer waitCancel()
			c.path, c.err = m.makeQueued(waitCtx, key, func(tctx context.Context, tmp string) error {
				return fill(tctx, start, tmp)
			})
			m.mu.Lock()
			if m.running[key] == c {
				delete(m.running, key)
			}
			m.mu.Unlock()
			close(c.done)
		}()
	} else {
		c.waiters++
	}
	m.mu.Unlock()
	select {
	case <-c.done:
		return c.path, c.err
	case <-ctx.Done():
		m.mu.Lock()
		c.waiters--
		if c.waiters == 0 && !c.started && c.cancel != nil {
			c.abandoned = true
			if m.running[key] == c {
				delete(m.running, key)
			}
			c.cancel()
		}
		m.mu.Unlock()
		return "", ctx.Err()
	}
}

func (m *MP3) make(key string, fill func(ctx context.Context, tmp string) error) (string, error) {
	ctx, cancel := context.WithTimeout(context.Background(), m.Limit)
	defer cancel()
	if err := os.MkdirAll(m.Where(), 0o755); err != nil {
		return "", err
	}
	out := m.pathOf(key)
	tmp := out + ".part"
	os.Remove(tmp)
	if err := fill(ctx, tmp); err != nil {
		os.Remove(tmp)
		if ctx.Err() != nil {
			return "", fmt.Errorf("转码超过 %d 秒", int(m.Limit.Seconds()))
		}
		return "", err
	}
	return m.finish(tmp, out)
}

func (m *MP3) makeQueued(ctx context.Context, key string, fill func(ctx context.Context, tmp string) error) (string, error) {
	if err := os.MkdirAll(m.Where(), 0o755); err != nil {
		return "", err
	}
	out := m.pathOf(key)
	tmp := fmt.Sprintf("%s.%d.part", out, m.tmpSeq.Add(1))
	os.Remove(tmp)
	if err := fill(ctx, tmp); err != nil {
		os.Remove(tmp)
		if errors.Is(ctx.Err(), context.DeadlineExceeded) {
			return "", fmt.Errorf("转码超过 %d 秒", int(m.Limit.Seconds()))
		}
		return "", err
	}
	return m.finish(tmp, out)
}

func (m *MP3) finish(tmp, out string) (string, error) {
	if fi, err := os.Stat(tmp); err != nil || fi.Size() == 0 {
		os.Remove(tmp)
		return "", errors.New("转码没有输出")
	}
	if err := os.Rename(tmp, out); err != nil {
		os.Remove(tmp)
		return "", err
	}
	if m.Grew != nil {
		m.Grew()
	} else {
		m.trim(out)
	}
	return out, nil
}

// ffmpeg converts in (a path, or "-" for stdin) to tmp at kbps, as AAC when aac.
func (m *MP3) ffmpeg(ctx context.Context, in string, stdin io.Reader, tmp string, kbps int, aac bool) error {
	return m.ffmpegWithCloser(ctx, in, stdin, nil, tmp, kbps, aac)
}

func (m *MP3) ffmpegWithCloser(ctx context.Context, in string, stdin io.Reader, closer io.Closer, tmp string, kbps int, aac bool) error {
	select {
	case m.slot <- struct{}{}:
		defer func() { <-m.slot }()
	case <-ctx.Done():
		return errors.New("转码排队超时")
	}
	// 44.1 kHz stereo at a constant rate: every speaker plays it and a start in the middle
	// is exact. No tags and no cover: some firmware chokes on a large ID3 block.
	out := []string{"-c:a", "libmp3lame", "-b:a", fmt.Sprintf("%dk", kbps), "-id3v2_version", "0", "-write_id3v1", "0", "-f", "mp3"}
	if aac { // ffmpeg's own encoder, in every build; the index first, so a browser seeks at once
		out = []string{"-c:a", "aac", "-b:a", fmt.Sprintf("%dk", kbps), "-movflags", "+faststart", "-f", "ipod"}
	}
	args := []string{"-nostdin", "-hide_banner", "-loglevel", "error", "-y"}
	if NeedsTranscode(filepath.Ext(in)) {
		// HLS .m3u8 可能引用本地分片或远程 HTTP(S) 分片及密钥，需要放开协议白名单与扩展名校验。
		args = append(args, "-allowed_extensions", "ALL", "-protocol_whitelist", "file,http,https,tcp,tls,crypto,pipe,data")
	}
	args = append(args, "-i", in, "-map", "0:a:0", "-vn", "-map_metadata", "-1", "-ac", "2", "-ar", "44100")
	args = append(args, out...)
	cmd := exec.CommandContext(ctx, m.FFmpeg, append(args, tmp)...)
	if stdin != nil {
		cmd.Stdin = stdin
	}
	// 当转码超时或被取消时，主动关闭上游响应体以立即打断 exec 内部 stdin 复制，避免槽位被永久占死。
	stopWatch := make(chan struct{})
	if closer != nil {
		go func() {
			select {
			case <-ctx.Done():
				_ = closer.Close()
			case <-stopWatch:
			}
		}()
	}
	var stderr bytes.Buffer
	cmd.Stderr = &stderr
	err := cmd.Run()
	close(stopWatch)
	if err != nil {
		msg := strings.TrimSpace(stderr.String())
		if len(msg) > 200 {
			msg = msg[len(msg)-200:]
		}
		if ctx.Err() != nil {
			return ctx.Err()
		}
		return fmt.Errorf("ffmpeg 失败：%v %s", err, msg)
	}
	return nil
}

// Encode converts a short recording held in memory.
func (m *MP3) Encode(ctx context.Context, data []byte) ([]byte, error) {
	if m == nil || m.FFmpeg == "" {
		return nil, ErrNoConverter
	}
	dir, err := os.MkdirTemp("", "trackferry-clip-")
	if err != nil {
		return nil, err
	}
	defer os.RemoveAll(dir)
	// From a file: an M4A may keep its index at the end, which a pipe cannot go back from.
	in, out := filepath.Join(dir, "in"), filepath.Join(dir, "out.mp3")
	if err := os.WriteFile(in, data, 0o600); err != nil {
		return nil, err
	}
	if err := m.ffmpeg(ctx, in, nil, out, 128, false); err != nil {
		return nil, err
	}
	return os.ReadFile(out)
}

// trim deletes the least recently used files until the directory fits its cap, never keep.
func (m *MP3) trim(keep string) {
	dir := m.Where()
	entries, err := os.ReadDir(dir)
	if err != nil {
		return
	}
	type file struct {
		path string
		size int64
		at   time.Time
	}
	var files []file
	var total int64
	for _, e := range entries {
		if e.IsDir() || !Converted(e.Name()) {
			continue
		}
		fi, err := e.Info()
		if err != nil {
			continue
		}
		files = append(files, file{filepath.Join(dir, e.Name()), fi.Size(), fi.ModTime()})
		total += fi.Size()
	}
	sort.Slice(files, func(i, j int) bool { return files[i].at.Before(files[j].at) })
	for _, f := range files {
		if total <= m.Cap {
			break
		}
		if f.path == keep {
			continue
		}
		if os.Remove(f.path) == nil {
			total -= f.size
		}
	}
}

// SongMP3 registers a lossless library song as MP3, converting it first (or taking the
// converted file from before). ErrNotLossless: the song needs no converting.
func (s *Server) SongMP3(ctx context.Context, rel, label string, d time.Duration) (*Handle, error) {
	if err := s.Ready(); err != nil {
		return nil, err
	}
	if m := s.representation(rel); m != nil && !m.Local {
		return s.registerMedia(ctx, m, label)
	}
	out, err := s.mp3Of(ctx, rel)
	if err != nil {
		return nil, err
	}
	if label == "" {
		label = filepath.Base(rel)
	}
	return s.register(&item{h: &Handle{Label: label, Duration: d}, path: out, ctype: "audio/mpeg", name: strings.TrimSuffix(filepath.Base(rel), filepath.Ext(rel)) + ".mp3"}, ".mp3")
}

// WarmMP3 converts a song ahead of its turn, so that it starts at once; errors are dropped.
func (s *Server) WarmMP3(rel string) {
	if s.MP3 == nil {
		return
	}
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), s.MP3.Limit)
		defer cancel()
		if m := s.representation(rel); m != nil && !m.Local {
			if f, err := m.Open(ctx); err == nil {
				f.Close()
			}
			return
		}
		if _, err := s.mp3Of(ctx, rel); err != nil && !errors.Is(err, ErrNotLossless) && !errors.Is(err, ErrNoConverter) && s.Log != nil {
			s.Log.Warn("转码　提前转下一首失败", "原因", err)
		}
	}()
}

func (s *Server) mp3Of(ctx context.Context, rel string) (string, error) {
	return s.mp3At(ctx, rel, Rates[0], false, false)
}

// AAC reports whether a copy for the browser can be made as AAC: only ffmpeg makes one, as
// the library servers hand back MP3. Without it the browser gets MP3.
func (s *Server) AAC() bool { return s.MP3 != nil && s.MP3.FFmpeg != "" }

// SongHereAt serves a library song to the browser as MP3 at kbps, one of Rates, or as AAC when
// aac and AAC() allows, converting it first (or taking the copy from before). Any song
// converts, not only lossless ones: the caller asks only when the original is larger. On an
// error nothing is written.
func (s *Server) SongHereAt(w http.ResponseWriter, r *http.Request, rel, label string, kbps int, aac bool) error {
	if !Rate(kbps) {
		return fmt.Errorf("码率只能是 %v", Rates)
	}
	if m := s.representation(rel); m != nil && !m.Local {
		s.heard(w, r, mediaItem(m, label), rel)
		return nil
	}
	aac = aac && s.AAC()
	out, err := s.mp3At(r.Context(), rel, kbps, true, aac)
	if err != nil {
		return err
	}
	if label == "" {
		label = filepath.Base(rel)
	}
	ctype, ext := "audio/mpeg", ".mp3"
	if aac {
		ctype, ext = "audio/mp4", ".m4a"
	}
	s.heard(w, r, &item{h: &Handle{Label: label}, path: out, ctype: ctype, name: strings.TrimSuffix(filepath.Base(rel), filepath.Ext(rel)) + ext}, rel)
	return nil
}

// HasAt reports whether a converted copy of a song at kbps (AAC when aac and AAC() allows) is
// kept: what a browser that asked for that rate is playing.
func (s *Server) HasAt(rel string, kbps int, aac bool) bool {
	if s.MP3 == nil || !Rate(kbps) {
		return false
	}
	aac = aac && s.AAC()
	if m := s.representation(rel); m != nil {
		if !m.Local {
			return false
		}
		_, ok := s.MP3.Cached(variantAs(m.Version, kbps, aac))
		return ok
	}
	if s.remote(rel) {
		_, ok := s.MP3.Cached(variantAs(rel, kbps, aac))
		return ok
	}
	key, err := s.localKey(rel)
	if err != nil {
		return false
	}
	_, ok := s.MP3.Cached(variantAs(key, kbps, aac))
	return ok
}

// localHLSFingerprint 递归计算本地 HLS 清单（含主清单→子清单）所引用分片的大小与修改时间摘要，
// 并判断是否存在缺少 #EXT-X-ENDLIST 的实时直播媒体清单。
func localHLSFingerprint(manifestPath string) (sig string, isLive bool) {
	h := sha256.New()
	visited := map[string]bool{}
	live := walkLocalHLS(manifestPath, 0, visited, h)
	return hex.EncodeToString(h.Sum(nil)[:8]), live
}

func walkLocalHLS(manifestPath string, depth int, visited map[string]bool, h io.Writer) bool {
	if depth > 4 {
		return false
	}
	clean := filepath.Clean(manifestPath)
	if visited[clean] {
		return false
	}
	visited[clean] = true
	if fi, err := os.Stat(clean); err == nil {
		_, _ = fmt.Fprintf(h, "M:%s|%d|%d\n", clean, fi.Size(), fi.ModTime().UnixNano())
	} else {
		_, _ = io.WriteString(h, "M:"+clean+"|missing\n")
		return false
	}
	raw, err := os.ReadFile(clean)
	if err != nil {
		return false
	}
	text := string(raw)
	hasMediaSeg := false
	hasEndlist := false
	hasMaster := false
	childLive := false
	nextIsSubManifest := false
	dir := filepath.Dir(clean)
	for _, line := range strings.Split(text, "\n") {
		l := strings.TrimSpace(strings.TrimSuffix(line, "\r"))
		if l == "" {
			continue
		}
		if strings.HasPrefix(l, "#") {
			if strings.HasPrefix(l, "#EXT-X-ENDLIST") {
				hasEndlist = true
			} else if strings.HasPrefix(l, "#EXT-X-STREAM-INF") {
				hasMaster = true
				nextIsSubManifest = true
			} else if strings.HasPrefix(l, "#EXT-X-MEDIA:") {
				// 主清单中独立音轨/字幕子清单 URI="..."
				if idx := strings.Index(l, `URI="`); idx >= 0 {
					rest := l[idx+5:]
					if end := strings.IndexByte(rest, '"'); end > 0 {
						sub := rest[:end]
						if !strings.HasPrefix(sub, "http://") && !strings.HasPrefix(sub, "https://") {
							subPath := sub
							if !filepath.IsAbs(subPath) {
								subPath = filepath.Join(dir, subPath)
							}
							if walkLocalHLS(subPath, depth+1, visited, h) {
								childLive = true
							}
						} else {
							_, _ = io.WriteString(h, "U:"+sub+"\n")
						}
					}
				}
			}
			continue
		}
		isSub := nextIsSubManifest || strings.HasSuffix(strings.ToLower(l), ".m3u8") || strings.HasSuffix(strings.ToLower(l), ".m3u")
		nextIsSubManifest = false
		if strings.HasPrefix(l, "http://") || strings.HasPrefix(l, "https://") {
			_, _ = io.WriteString(h, "U:"+l+"\n")
			if !isSub {
				hasMediaSeg = true
			}
			continue
		}
		target := l
		if !filepath.IsAbs(target) {
			target = filepath.Join(dir, target)
		}
		if isSub {
			hasMaster = true
			if walkLocalHLS(target, depth+1, visited, h) {
				childLive = true
			}
			continue
		}
		hasMediaSeg = true
		if sfi, serr := os.Stat(target); serr == nil {
			_, _ = fmt.Fprintf(h, "S:%s|%d|%d\n", target, sfi.Size(), sfi.ModTime().UnixNano())
		} else {
			_, _ = io.WriteString(h, "S:"+target+"|missing\n")
		}
	}
	return childLive || (hasMediaSeg && !hasEndlist && !hasMaster)
}

// localKey names a music folder file by its path, size and time, so an edited file converts anew.
func (s *Server) localKey(rel string) (string, error) {
	p, err := s.localPath(rel)
	if err != nil {
		return "", err
	}
	fi, err := os.Stat(p)
	if err != nil {
		return "", err
	}
	key := fmt.Sprintf("%s|%d|%d", p, fi.Size(), fi.ModTime().UnixNano())
	if strings.EqualFold(filepath.Ext(p), ".strm") {
		if it, _, serr := s.resolveSTRM(p, ""); serr == nil && it.path != "" {
			if tfi, terr := os.Stat(it.path); terr == nil {
				key += fmt.Sprintf("|%s|%d|%d", it.path, tfi.Size(), tfi.ModTime().UnixNano())
			}
		}
	} else if NeedsTranscode(filepath.Ext(p)) {
		if sig, isLive := localHLSFingerprint(p); isLive {
			key += fmt.Sprintf("|live|%d", time.Now().UnixNano())
		} else if sig != "" {
			key += "|hls|" + sig
		}
	}
	return key, nil
}

// mp3At converts a song to MP3 at kbps, or to AAC when aac. any: whatever its format (a smaller
// copy for a slow connection); otherwise only lossless songs convert and the rest are
// ErrNotLossless.
func (s *Server) mp3At(ctx context.Context, rel string, kbps int, any, aac bool) (string, error) {
	if s.MP3 == nil {
		return "", errors.New("没有 ffmpeg")
	}
	if m := s.representation(rel); m != nil {
		if !m.Local {
			return "", ErrNoConverter
		}
		return s.MP3.ConvertOpenAt(ctx, variantAs(m.Version, kbps, aac), func(ctx context.Context) (io.ReadCloser, error) {
			r, _, err := mediaItem(m, "").mediaSource(ctx, 0, -1)
			return r, err
		}, kbps)
	}
	if s.remote(rel) {
		open, ext := s.Remote(rel)
		if open == nil {
			return "", errors.New("song is no longer in the library")
		}
		if !any && !Lossless(ext) && ext != ".alac" {
			return "", ErrNotLossless
		}
		key := variantAs(rel, kbps, aac)
		if p, ok := s.MP3.Cached(key); ok {
			return p, nil
		}
		if s.Transcode != nil && !aac && (s.OriginalOnly == nil || !s.OriginalOnly(rel)) {
			// The library server converts its own songs: no ffmpeg needed, and nothing to pull through here.
			p, err := s.MP3.Make(ctx, key, func(ctx context.Context, tmp string) error {
				f, err := os.Create(tmp)
				if err != nil {
					return err
				}
				err = s.Transcode(ctx, rel, kbps, f)
				if cerr := f.Close(); err == nil {
					err = cerr
				}
				if err == nil && !isMP3(tmp) {
					// A server that cannot convert may hand back the file as it is: that is not kept as MP3.
					err = errors.New("曲库服务器给回来的不是 MP3，它可能没装转码工具")
				}
				return err
			}, nil)
			if err == nil || ctx.Err() != nil || s.MP3.FFmpeg == "" {
				return p, err
			}
			if s.Log != nil {
				s.Log.Warn("转码　曲库服务器没转成，改用 ffmpeg", "原因", err)
			}
		}
		if s.MP3.FFmpeg == "" {
			return "", ErrNoConverter
		}
		return s.MP3.ConvertOpenAt(ctx, key, func(tctx context.Context) (io.ReadCloser, error) {
			resp, err := open(tctx, "")
			if err != nil {
				return nil, err
			}
			if resp.StatusCode/100 != 2 {
				resp.Body.Close()
				return nil, fmt.Errorf("source answered %d", resp.StatusCode)
			}
			return resp.Body, nil
		}, kbps)
	}
	it, ext, err := s.file(rel, "")
	if err != nil {
		return "", err
	}
	if !any && !Lossless(ext) && !NeedsTranscode(ext) {
		return "", ErrNotLossless
	}
	if s.MP3.FFmpeg == "" {
		if NeedsTranscode(ext) {
			return "", ErrHLSNeedsFFmpeg
		}
		return "", ErrNoConverter
	}
	if it.open == nil && NeedsTranscode(ext) {
		if _, isLive := localHLSFingerprint(it.path); isLive {
			return "", errors.New("该 .m3u8 缺少 #EXT-X-ENDLIST（实时直播流），当前仅支持点播型 HLS 音频")
		}
	}
	key, err := s.localKey(rel)
	if err != nil {
		return "", err
	}
	cacheKey := variantAs(key, kbps, aac)
	if p, ok := s.MP3.Cached(cacheKey); ok {
		return p, nil
	}
	if it.open != nil {
		return s.MP3.ConvertOpenAt(ctx, cacheKey, func(tctx context.Context) (io.ReadCloser, error) {
			resp, err := it.open(tctx, "")
			if err != nil {
				return nil, err
			}
			if resp.StatusCode/100 != 2 {
				resp.Body.Close()
				return nil, fmt.Errorf("source answered %d", resp.StatusCode)
			}
			return resp.Body, nil
		}, kbps)
	}
	return s.MP3.ConvertAt(ctx, cacheKey, it.path, nil, kbps)
}

// isMP3 is whether a file starts as an MP3 does: an ID3 tag or an MPEG audio frame.
func isMP3(path string) bool {
	f, err := os.Open(path)
	if err != nil {
		return false
	}
	defer f.Close()
	head := make([]byte, 3)
	if _, err := io.ReadFull(f, head); err != nil {
		return false
	}
	return string(head) == "ID3" || head[0] == 0xFF && head[1]&0xE0 == 0xE0
}
