package feiniu

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"strings"
	"sync"
	"time"

	"trackferry/internal/audio"
	"trackferry/internal/media"
	"trackferry/internal/stream"
)

// CueCache uses the same single flight, atomic publish and space budget as
// other conversions. Only the scanner creates a generation. Players can
// rebuild it, but must never substitute different audio under the same ETag.
type CueCache struct {
	Manager *Manager
	MP3     *stream.MP3
	stale   sync.Map // cache generation -> definite mismatch on rebuild
}

func (c *CueCache) Scope() string {
	s := c.Manager.Status()
	if !s.Linked {
		return ""
	}
	return fmt.Sprintf("%x", sha256.Sum256([]byte(s.Base+"\x00"+s.User)))
}

func (c *CueCache) Verify(ctx context.Context, guid string, src media.CueSource) (*media.Cue, int64, CueResult, error) {
	cue := &media.Cue{Source: src, CacheID: rand.Text()}
	var result CueResult
	var size int64
	_, err := c.MP3.MakeQueued(ctx, cueKey(guid, cue), func(job context.Context, start func() bool, tmp string) error {
		var err error
		result, size, cue.Version, err = c.write(job, start, tmp, guid, src, true)
		cue.MissingMS = result.MissingTail.Round(time.Millisecond).Milliseconds()
		return err
	})
	if err != nil {
		return nil, 0, CueResult{}, err
	}
	return cue, size, result, nil
}

func cueKey(guid string, cue *media.Cue) string {
	return "cue:mp3-320:" + cue.Source.Scope + ":" + guid + ":" + cue.CacheID
}

func (c *CueCache) write(ctx context.Context, start func() bool, tmp, guid string, src media.CueSource, background bool) (CueResult, int64, string, error) {
	if src.Scope == "" || src.Scope != c.Scope() {
		return CueResult{}, 0, "", ErrNotLinked
	}
	if err := c.Manager.cueSlot.take(ctx, background); err != nil {
		return CueResult{}, 0, "", err
	}
	defer c.Manager.cueSlot.release()
	if start != nil && !start() {
		return CueResult{}, 0, "", context.Canceled
	}
	f, err := os.Create(tmp)
	if err != nil {
		return CueResult{}, 0, "", err
	}
	hash := sha256.New()
	result, err := c.convert(ctx, guid, src, io.MultiWriter(f, hash))
	size, seekErr := f.Seek(0, io.SeekCurrent)
	if closeErr := f.Close(); err == nil {
		err = errors.Join(seekErr, closeErr)
	}
	if err == nil && src.Scope != c.Scope() {
		err = ErrNotLinked
	}
	return result, size, fmt.Sprintf("%x", hash.Sum(nil)), err
}

var ErrCueChanged = errors.New("飞牛转码内容已变化，请重新同步曲库")

func (c *CueCache) NeedsCheck(cue *media.Cue) bool {
	_, ok := c.stale.Load(cue.CacheID)
	return ok
}

func (c *CueCache) Open(ctx context.Context, guid string, cue *media.Cue, size int64) (media.Reader, error) {
	if cue.Source.Scope != c.Scope() || !c.Manager.Ready() {
		return nil, ErrNotLinked
	}
	if c.NeedsCheck(cue) {
		return nil, ErrCueChanged
	}
	key := cueKey(guid, cue)
	path, err := c.MP3.MakeQueued(ctx, key, func(job context.Context, start func() bool, tmp string) error {
		_, n, version, err := c.write(job, start, tmp, guid, cue.Source, false)
		if err == nil && (n != size || version != cue.Version) {
			err = ErrCueChanged
		}
		if errors.Is(err, ErrCueChanged) || errors.Is(err, ErrCueLength) || errors.Is(err, ErrCueStart) {
			c.stale.Store(cue.CacheID, true)
		}
		return err
	})
	if err != nil {
		return nil, err
	}
	if cue.Source.Scope != c.Scope() || !c.Manager.Ready() {
		return nil, ErrNotLinked
	}
	f, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	info, err := f.Stat()
	if err != nil || info.Size() != size {
		f.Close()
		if err != nil {
			return nil, err
		}
		os.Remove(path)
		return nil, io.ErrUnexpectedEOF
	}
	return f, nil
}

// convert is the only audio source for an indexed CUE or DTS song. A single slot
// keeps background imports from flooding the NAS, and quit is per GUID.
func (cache *CueCache) convert(ctx context.Context, guid string, src media.CueSource, w io.Writer) (CueResult, error) {
	m := cache.Manager
	declared := time.Duration(src.DeclaredMS) * time.Millisecond
	if declared <= 0 {
		return CueResult{}, ErrCueLength
	}
	// The account may have changed while this conversion was waiting.
	c, err := m.client()
	if err != nil || src.Scope != cache.Scope() || !m.Ready() {
		return CueResult{}, ErrNotLinked
	}
	result := CueResult{Declared: declared}
	short, err := m.transcode(ctx, c, guid, 320, src.Rate, w, &result)
	if err != nil {
		return CueResult{}, err
	}
	result.MissingTail = short
	return result, nil
}

// One conversion at a time, including quit. A scanner may finish the current
// song, but must yield to waiting cache rebuilds before starting another.
type cueSlot struct {
	mu         sync.Mutex
	busy       bool
	foreground int
	changed    chan struct{}
}

func (s *cueSlot) take(ctx context.Context, background bool) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if !background {
		s.foreground++
	}
	for ctx.Err() == nil && (s.busy || background && s.foreground > 0) {
		if s.changed == nil {
			s.changed = make(chan struct{})
		}
		changed := s.changed
		s.mu.Unlock()
		select {
		case <-ctx.Done():
		case <-changed:
		}
		s.mu.Lock()
	}
	if !background {
		s.foreground--
	}
	if err := ctx.Err(); err != nil {
		// The last listener may have cancelled just as the slot became free.
		if !s.busy {
			s.notify()
		}
		return err
	}
	s.busy = true
	return nil
}

func (s *cueSlot) release() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.busy = false
	s.notify()
}

func (s *cueSlot) notify() {
	if s.changed != nil {
		close(s.changed)
		s.changed = nil
	}
}

// CueFileKey identifies the listed file independently of its virtual track IDs.
func (s Song) CueFileKey() string {
	data, _ := json.Marshal([]any{s.Audio, s.Created})
	return fmt.Sprintf("%x", sha256.Sum256(data))
}

// CueHeader is the only exception to the original-stream guard. It gives the
// scanner metadata only, never a reader that could reach a player.
func (m *Manager) CueHeader(ctx context.Context, guid, format string, size int64) (audio.Meta, error) {
	c, err := m.client()
	if err != nil {
		return audio.Meta{}, audio.ErrRemoteRead
	}
	return audio.RemoteMeta(ctx, format, size, func(ctx context.Context, rng string) (*http.Response, error) {
		resp, err := c.media(ctx, c.audio, "/track/stream", url.Values{"guid": {guid}}, rng)
		if err != nil {
			return nil, err
		}
		if resp.StatusCode != http.StatusPartialContent || !strings.HasSuffix(resp.Header.Get("Content-Range"), fmt.Sprintf("/%d", size)) {
			resp.Body.Close()
			return nil, io.ErrUnexpectedEOF
		}
		return resp, nil
	})
}
