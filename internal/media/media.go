// Package media describes independent, versioned audio for a library track.
// Ordinary files and upstream HTTP proxies keep their streaming fast paths.
package media

import (
	"context"
	"crypto/sha256"
	"fmt"
	"io"
	"time"
)

type Reader interface {
	io.ReaderAt
	io.Closer
}

// FLACLayout describes a FLAC track's output frames so WebKit MP4 wrapping needs no rescan.
type FLACLayout struct {
	StreamInfo []byte
	AudioStart int64
	Sizes      []int64
	Samples    []int64
}

// Representation is immutable. Open must reopen this exact version or fail.
// All offsets, including those used for indexing and resume, are song-relative.
type Representation struct {
	Local      bool
	Format     string
	Size       int64
	Duration   time.Duration
	Version    string
	Open       func(context.Context) (Reader, error)
	FLACLayout func(context.Context) (*FLACLayout, error)
}

// View bounds reads to the track. For resume and indexed playback a new
// header can replace everything up to off, without copying the audio.
func (m *Representation) View(r io.ReaderAt, head []byte, off int64) *io.SectionReader {
	if len(head) == 0 {
		return io.NewSectionReader(r, off, m.Size-off)
	}
	return io.NewSectionReader(prefixed{head, r, off}, 0, int64(len(head))+m.Size-off)
}

func (m *Representation) ETag(head []byte, off int64) string {
	if head == nil {
		return fmt.Sprintf(`"%s"`, m.Version)
	}
	return fmt.Sprintf(`"%s-%d-%x"`, m.Version, off, sha256.Sum256(head))
}

type prefixed struct {
	head  []byte
	audio io.ReaderAt
	off   int64
}

func (p prefixed) ReadAt(b []byte, pos int64) (int, error) {
	n := 0
	if pos < int64(len(p.head)) {
		n = copy(b, p.head[pos:])
		if n == len(b) {
			return n, nil
		}
		pos += int64(n)
	}
	k, err := p.audio.ReadAt(b[n:], p.off+pos-int64(len(p.head)))
	return n + k, err
}
