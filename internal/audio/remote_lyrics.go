package audio

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"strings"
	"time"

	"trackferry/internal/media"
)

// LyricsWithRemoteTags 只在缺少同步歌词时探测原文件。读取失败或只有纯文本时保留已有歌词。
// 第二个返回值表示此次结果是否可靠（临时失败为 false，不应写入缓存）。
func LyricsWithRemoteTags(ctx context.Context, text, format string, size int64, open func(context.Context, string) (*http.Response, error)) (string, bool) {
	if HasTimedLyrics(text) {
		return text, true
	}
	embedded, ok := RemoteLyrics(ctx, format, size, open)
	if strings.TrimSpace(text) == "" || HasTimedLyrics(embedded) {
		return embedded, ok
	}
	return text, ok
}

// RemoteLyrics is a best-effort read of the original file's tags after a server
// returned no lyrics. An optional tag lookup must leave time for online lyrics.
// ok 为 false 表示超时、断网或服务端异常导致没读成，不应把空结果当成没有歌词缓存。
func RemoteLyrics(ctx context.Context, format string, size int64, open func(context.Context, string) (*http.Response, error)) (string, bool) {
	ctx, cancel := context.WithTimeout(ctx, 2*time.Second)
	defer cancel()
	r := &tagRanges{ctx: ctx, open: open, left: 2 << 20}
	ext := strings.TrimPrefix(strings.ToLower(format), ".")
	switch ext {
	case "":
		// The lyrics endpoint may give no container information. Sniff the
		// first window, which the tag reader will reuse.
		var head [12]byte
		if _, err := r.ReadAt(head[:], 0); err != nil {
			return "", !r.failed
		}
		ext = strings.TrimPrefix(SniffExt(head[:], "", ""), ".")
		if off := ID3Size(head[:]); off > 0 {
			var magic [4]byte
			if _, err := r.ReadAt(magic[:], off); err == nil && string(magic[:]) == "fLaC" {
				ext = "flac"
			}
		}
	case "mp4", "alac", "mov":
		ext = "m4a"
	case "mp3", "aac", "wav", "flac", "m4a", "ogg", "opus", "oga":
	default:
		return "", true
	}
	if size <= 0 {
		size = 1 << 40 // a seek bound only; the server still decides where EOF is
	}
	text, _ := ReadLyrics(io.NewSectionReader(r, 0, size), "."+ext, size)
	if len(text) > 512<<10 {
		return "", true
	}
	text = strings.TrimSpace(strings.TrimPrefix(text, "\ufeff"))
	if text == "" && r.failed {
		return "", false
	}
	return text, true
}

// tagRanges reads a few bounded windows from the original audio. A server
// ignoring Range can still supply the header, never a false seek into audio.
type tagRanges struct {
	ctx            context.Context
	open           func(context.Context, string) (*http.Response, error)
	left, requests int
	start, end     int64
	buf            []byte
	window         int
	failed         bool
}

func (r *tagRanges) ReadAt(p []byte, off int64) (int, error) {
	n := 0
	for n < len(p) {
		pos := off + int64(n)
		if i := pos - r.start; i >= 0 && i < int64(len(r.buf)) {
			n += copy(p[n:], r.buf[i:])
			continue
		}
		if r.ctx.Err() != nil {
			r.failed = true
			return n, io.EOF
		}
		if r.end > 0 && pos >= r.end || r.requests >= 4 || r.left <= 0 {
			return n, io.EOF
		}
		if pos > 0 && pos == r.start+int64(len(r.buf)) && r.window > 0 {
			r.window *= 4
		} else {
			r.window = 32 << 10
		}
		r.requests++
		count := min(r.left, max(r.window, len(p)-n))
		rng := fmt.Sprintf("bytes=%d-%d", pos, pos+int64(count)-1)
		resp, err := r.open(r.ctx, rng)
		if err != nil {
			r.failed = true
			return n, err
		}
		header := resp.StatusCode == http.StatusOK && pos == 0
		partial := resp.StatusCode == http.StatusPartialContent && strings.HasPrefix(resp.Header.Get("Content-Range"), fmt.Sprintf("bytes %d-", pos))
		if !header && !partial {
			resp.Body.Close()
			if resp.StatusCode != http.StatusRequestedRangeNotSatisfiable && resp.StatusCode != http.StatusOK {
				r.failed = true
			}
			return n, io.EOF
		}
		r.buf, err = io.ReadAll(io.LimitReader(resp.Body, int64(count)))
		resp.Body.Close()
		if err != nil {
			r.failed = true
			return n, io.EOF
		}
		if len(r.buf) == 0 {
			return n, io.EOF
		}
		// 已知到达文件末尾时，损坏的短标签也不再发出越界请求。
		end := pos + int64(len(r.buf))
		if header && len(r.buf) < count || partial && strings.HasSuffix(resp.Header.Get("Content-Range"), fmt.Sprintf("/%d", end)) {
			r.end = end
		}
		r.left -= len(r.buf)
		r.start = pos
	}
	return n, nil
}

// ErrRemoteRead: the file could not be read this time, which says nothing about
// its contents.
var ErrRemoteRead = errors.New("暂时读不到音频文件头")

// RemoteMeta reads only bounded tag windows. A failed range must not turn
// a truncated response into evidence that an album is a single song.
func RemoteMeta(ctx context.Context, format string, size int64, open func(context.Context, string) (*http.Response, error)) (Meta, error) {
	ctx, cancel := context.WithTimeout(ctx, 3*time.Second)
	defer cancel()
	r := &tagRanges{ctx: ctx, open: open, left: 2 << 20}
	m, err := r.meta(format, size)
	switch {
	case r.failed || ctx.Err() != nil:
		return Meta{}, ErrRemoteRead
	case err != nil:
		return Meta{}, err
	case m.Duration <= 0:
		return Meta{}, errFormat
	}
	m.Title, m.Artist, m.Album, m.AlbumArtist = clean(m.Title), clean(m.Artist), clean(m.Album), clean(m.AlbumArtist)
	return m, nil
}

func (r *tagRanges) meta(format string, size int64) (Meta, error) {
	switch format {
	case "wav":
		// The generic tag reader tolerates truncated data. Only trust complete
		// PCM/float headers, including the DTS-CD check, within the first window.
		var first [1]byte
		if _, err := r.ReadAt(first[:], 0); err != nil {
			return Meta{}, err
		}
		w, err := media.ReadWAV(bytes.NewReader(r.buf), size)
		if err != nil {
			return Meta{}, err
		}
		return Meta{Duration: time.Duration(float64(w.Samples) / float64(w.Rate) * float64(time.Second)), SampleRate: w.Rate, Bits: w.Bits}, nil
	case "alac", "mp4":
		format = "m4a"
	}
	return ReadMeta(io.NewSectionReader(r, 0, size), "."+format, size)
}
