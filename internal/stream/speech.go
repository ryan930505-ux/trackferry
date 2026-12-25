package stream

import (
	"bytes"
	"encoding/binary"
	"io"
	"net/http"
	"time"
)

func (s *Server) serveSpeech(w http.ResponseWriter, r *http.Request, it *item) {
	h := it.h
	rng := r.Header.Get("Range")
	now := time.Now()
	h.mu.Lock()
	if r.Method == http.MethodGet && it.data != nil {
		// L05B 等固件播 MP3 前会做三步探测：先拉 bytes=0-，约 2.5s 后拉末尾 128B 读 ID3v1，
		// 再过约 2.5s 拉 bytes=0- 才真正出声。识别到尾部探测后放行随后的从头开播，避免提前静音。
		if start, ok := rangeStart(rng); ok && start > 0 && it.speechSize > 512 && start >= it.speechSize-512 {
			h.speechTailProbeAt = now
			h.speechProbePending = true
		} else if h.speechProbePending && fromStart(rng) && now.Sub(h.speechTailProbeAt) <= 8*time.Second {
			h.speechProbePending = false
			h.speechPlayAt = now
		} else if h.probes && h.speechPlayAt.IsZero() && h.count > 0 && fromStart(rng) && now.Sub(h.first.At) < probeWait {
			h.speechPlayAt = now // #87：没有尾部探测的短语音，第二次从头拉才是真正出声
		} else if h.speechDelivered && fromStart(rng) && now.Sub(h.speechOriginLocked()) >= h.restartGap() {
			it.data = nil
			select {
			case <-h.restarted:
			default:
				close(h.restarted)
			}
		}
	}
	original := *it
	var stray func()
	late := original.data == nil && r.Method == http.MethodGet && time.Since(h.strayAt) >= strayGap
	if late {
		h.strayAt, stray = time.Now(), h.stray
	}
	since := now.Sub(h.first.At)
	h.mu.Unlock()
	if late {
		// Not logged like a first fetch would hide a speaker still on it after it is over.
		if s.Log != nil {
			s.Log.Info("音频　播完了音箱还来取", "音频", h.Label, "范围", r.Header.Get("Range"), "距首次ms", since.Milliseconds(), "来自", remoteIP(r))
		}
		if stray != nil {
			go stray()
		}
	}

	if original.data != nil && r.Method == http.MethodGet {
		s.serve(w, r, &original)
		return
	}
	w.Header().Set("Content-Type", original.ctype)
	w.Header().Set("Cache-Control", "no-store")
	if original.data != nil {
		http.ServeContent(w, r, original.name, time.Time{}, bytes.NewReader(original.data))
		return
	}
	// Preserve the length and media type so a decoder with a cached Range offset never
	// receives a playback error when it follows the original URL after speech has ended.
	quiet := silentSpeech(original.ctype, original.speechSize)
	http.ServeContent(w, r, original.name, time.Time{}, io.NewSectionReader(quiet, 0, original.speechSize))
}

// silentAudio generates a valid audio response without keeping copies of the reply in memory.
type silentAudio struct {
	header []byte
	frame  []byte
	size   int64
}

// MPEG-2 Layer III, 24 kHz mono, 64 kbps. A zeroed side-information and main-data
// section encodes no spectral coefficients, so each frame independently decodes to silence.
var mp3Silence = [192]byte{0xff, 0xf3, 0x84, 0xc4}

func silentSpeech(mediaType string, size int64) silentAudio {
	if mediaType == "audio/mpeg" {
		return silentAudio{frame: mp3Silence[:], size: size}
	}
	const rate = 24000
	header := make([]byte, 44)
	copy(header, "RIFF")
	binary.LittleEndian.PutUint32(header[4:], uint32(max(0, size-8)))
	copy(header[8:], "WAVEfmt ")
	binary.LittleEndian.PutUint32(header[16:], 16)
	binary.LittleEndian.PutUint16(header[20:], 1)
	binary.LittleEndian.PutUint16(header[22:], 1)
	binary.LittleEndian.PutUint32(header[24:], rate)
	binary.LittleEndian.PutUint32(header[28:], rate*2)
	binary.LittleEndian.PutUint16(header[32:], 2)
	binary.LittleEndian.PutUint16(header[34:], 16)
	copy(header[36:], "data")
	binary.LittleEndian.PutUint32(header[40:], uint32(max(0, size-44)/2*2))
	return silentAudio{header: header, size: size}
}

func (s silentAudio) ReadAt(buf []byte, off int64) (int, error) {
	if off >= s.size {
		return 0, io.EOF
	}
	n := int(min(int64(len(buf)), s.size-off))
	out := buf[:n]
	clear(out)
	if off < int64(len(s.header)) {
		copy(out, s.header[off:])
	}
	if frame := s.frame; len(frame) > 0 {
		width := int64(len(frame))
		end := s.size / width * width
		for len(out) > 0 && off < end {
			k := copy(out, frame[off%width:])
			off += int64(k)
			out = out[k:]
		}
	}
	if n < len(buf) {
		return n, io.EOF
	}
	return n, nil
}
