package media

import (
	"bytes"
	"encoding/binary"
	"errors"
	"io"
	"math"
)

// WAV keeps the original fmt chunk, including the valid width and speaker mask.
type WAV struct {
	Format               []byte
	Data, Samples, Align int64
	Rate, Bits           int
	Float                bool
}

var le = binary.LittleEndian
var invalidWAV = errors.New("WAV 数据不完整或编码不支持")

func ReadWAV(r io.ReaderAt, size int64) (*WAV, error) {
	var buf [40]byte
	if _, err := r.ReadAt(buf[:12], 0); err != nil {
		return nil, err
	}
	rf := string(buf[:4]) == "RF64"
	if !rf && string(buf[:4]) != "RIFF" || string(buf[8:12]) != "WAVE" {
		return nil, invalidWAV
	}
	w := &WAV{}
	var data64, n int64
	for off := int64(12); off <= size-8; {
		if _, err := r.ReadAt(buf[:8], off); err != nil {
			return nil, err
		}
		off += 8
		kind := string(buf[:4])
		length := int64(le.Uint32(buf[4:]))
		if kind == "data" && rf && length == math.MaxUint32 {
			length = data64
		}
		if length < 0 || length > size-off {
			return nil, invalidWAV
		}
		switch kind {
		case "ds64":
			if length < 28 {
				return nil, invalidWAV
			}
			if _, err := r.ReadAt(buf[:28], off); err != nil {
				return nil, err
			}
			data64 = int64(le.Uint64(buf[8:]))
		case "fmt ":
			if length < 16 || length > 40 {
				return nil, invalidWAV
			}
			w.Format = make([]byte, length)
			if _, err := r.ReadAt(w.Format, off); err != nil {
				return nil, err
			}
		case "data":
			w.Data, n = off, length
		}
		if w.Data > 0 && w.Format != nil {
			break
		}
		off += length + length%2
	}
	b := w.Format
	if len(b) < 16 || n == 0 {
		return nil, invalidWAV
	}
	kind := le.Uint16(b)
	channels := int(le.Uint16(b[2:]))
	w.Rate = int(le.Uint32(b[4:]))
	w.Align = int64(le.Uint16(b[12:]))
	bits := int(le.Uint16(b[14:]))
	w.Bits = bits
	if kind == 0xfffe {
		if len(b) < 40 || le.Uint16(b[16:]) != 22 || !bytes.Equal(b[26:], []byte{0, 0, 0, 0, 16, 0, 128, 0, 0, 170, 0, 56, 155, 113}) {
			return nil, invalidWAV
		}
		kind = le.Uint16(b[24:])
		if valid := int(le.Uint16(b[18:])); valid != 0 {
			w.Bits = valid
		}
	}
	w.Float = kind == 3
	if channels < 1 || channels > 32 || w.Rate <= 0 || w.Rate > 1000000 || bits%8 != 0 || bits == 0 || w.Bits > bits || kind != 1 && !w.Float || kind == 1 && bits > 32 || w.Float && bits != 32 && bits != 64 || w.Align != int64(channels*bits/8) || int64(le.Uint32(b[8:])) != int64(w.Rate)*w.Align || n%w.Align != 0 {
		return nil, invalidWAV
	}
	w.Samples = n / w.Align
	// DTS-CD uses ordinary stereo PCM headers. Check sync words near the start.
	if channels == 2 && bits == 16 {
		prefix := make([]byte, min(n, 16384))
		if _, err := r.ReadAt(prefix, w.Data); err != nil {
			return nil, err
		}
		for _, sync := range []string{"\xfe\x7f\x01\x80", "\x7f\xfe\x80\x01", "\xff\x1f\x00\xe8", "\x1f\xff\xe8\x00"} {
			if bytes.Contains(prefix, []byte(sync)) {
				return nil, errors.New("DTS-CD 不支持分轨")
			}
		}
	}
	return w, nil
}
func (w WAV) Header(samples int64) []byte {
	n := samples * w.Align
	size := int64(20+len(w.Format)+len(w.Format)%2) + n + n%2
	if w.Float {
		size += 12
	}
	rf := size > math.MaxUint32
	var b []byte
	word := func(v int64) { b = le.AppendUint32(b, uint32(v)) }
	if rf {
		b = append(b, "RF64"...)
		word(-1)
		b = append(b, "WAVEds64"...)
		word(28)
		for _, v := range []int64{size + 36, n, samples} {
			b = le.AppendUint64(b, uint64(v))
		}
		word(0)
	} else {
		b = append(b, "RIFF"...)
		word(size)
		b = append(b, "WAVE"...)
	}
	b = append(b, "fmt "...)
	word(int64(len(w.Format)))
	b = append(b, w.Format...)
	if len(b)%2 != 0 {
		b = append(b, 0)
	}
	if w.Float {
		b = append(b, "fact"...)
		word(4)
		word(min(samples, math.MaxUint32))
	}
	b = append(b, "data"...)
	if rf {
		n = -1
	}
	word(n)
	return b
}

// Keep the optional pad byte outside the section, never read the next song.
type wavPCM struct{ *io.SectionReader }

func (r wavPCM) ReadAt(p []byte, off int64) (int, error) {
	n, err := r.SectionReader.ReadAt(p, off)
	if err == io.EOF && n < len(p) && r.Size()%2 == 1 && off+int64(n) == r.Size() {
		p[n] = 0
		n++
		if n == len(p) {
			err = nil
		}
	}
	return n, err
}
func (w WAV) Slice(r io.ReaderAt, start, end int64) (io.ReaderAt, int64) {
	h := w.Header(end - start)
	n := (end - start) * w.Align
	return prefixed{h, wavPCM{io.NewSectionReader(r, w.Data+start*w.Align, n)}, 0}, int64(len(h)) + n + n%2
}
