package stream

import (
	"context"
	"errors"
	"io"
	"net/http"
	"time"

	"trackferry/internal/media"
)

const mediaOpenTimeout = 90 * time.Second

// ResumeWait is the extra time a speaker may need to rebuild an evicted song.
func (h *Handle) ResumeWait() time.Duration {
	if h.it != nil && h.it.media != nil {
		return mediaOpenTimeout
	}
	return 0
}

// A non-nil representation owns every request for this song, including
// transcoding failures. Never fall through to the physical file or Remote.
func (s *Server) representation(rel string) *media.Representation {
	if s.Media == nil {
		return nil
	}
	return s.Media(rel)
}

func mediaItem(m *media.Representation, label string) *item {
	ext := "." + m.Format
	return &item{h: &Handle{Label: label, Duration: m.Duration}, media: m, ctype: audioTypes[ext], name: "track" + ext}
}

// Prepare the track before handing out a token. A later request can reopen
// the same version after eviction, without keeping a descriptor per token.
func (s *Server) registerMedia(ctx context.Context, m *media.Representation, label string) (*Handle, error) {
	if err := s.Ready(); err != nil {
		return nil, err
	}
	f, err := m.Open(ctx)
	if err != nil {
		return nil, err
	}
	f.Close()
	return s.register(mediaItem(m, label), "."+m.Format)
}

func (s *Server) serveMedia(w http.ResponseWriter, r *http.Request, it *item) {
	f, err := it.media.Open(r.Context())
	if err != nil {
		w.Header().Del("Content-Disposition")
		w.Header().Del("ETag")
		w.Header().Del("Content-Type")
		http.Error(w, "这首歌暂时放不了，无法取得完整的单曲", http.StatusBadGateway)
		return
	}
	defer f.Close()
	w.Header().Set("ETag", it.media.ETag(it.head, it.off))
	http.ServeContent(w, r, it.name, time.Time{}, it.media.View(f, it.head, it.off))
}

func (it *item) mediaSource(ctx context.Context, from, end int64) (io.ReadCloser, int64, error) {
	m := it.media
	if from < 0 || from > m.Size {
		return nil, 0, errors.New("invalid song offset")
	}
	f, err := m.Open(ctx)
	if err != nil {
		return nil, 0, err
	}
	n := m.Size - from
	if end >= from && end < m.Size {
		n = end - from + 1
	}
	return struct {
		io.Reader
		io.Closer
	}{io.NewSectionReader(f, from, n), f}, m.Size, nil
}
