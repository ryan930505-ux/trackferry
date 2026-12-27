package stream

import (
	"bytes"
	"context"
	"encoding/binary"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"slices"
	"testing"
	"time"

	"trackferry/internal/media"
	mediaflac "trackferry/internal/media/flac"
)

func TestResumesAnMP3NearATime(t *testing.T) {
	dir := t.TempDir()
	// 128 kbit/s, 44.1 kHz: 417 bytes a frame, 26.12 ms each.
	var b []byte
	for i := 0; i < 2000; i++ {
		f := make([]byte, 417)
		copy(f, []byte{0xFF, 0xFB, 0x90, 0x00})
		f[4] = byte(i)
		b = append(b, f...)
	}
	os.WriteFile(filepath.Join(dir, "a.mp3"), b, 0o600)
	s := New("http://nas", dir)
	d := time.Duration(2000*26122) * time.Microsecond
	h, err := s.Song("a.mp3", "a", d)
	if err != nil {
		t.Fatal(err)
	}
	n, at, err := h.Resume(context.Background(), d/2)
	if err != nil || at != d/2 {
		t.Fatal(at, err)
	}
	srv := httptest.NewServer(s)
	defer srv.Close()
	get := func(rng string) (*http.Response, []byte) {
		q, _ := http.NewRequest("GET", srv.URL+n.URL[len("http://nas"):], nil)
		if rng != "" {
			q.Header.Set("Range", rng)
		}
		r, err := http.DefaultClient.Do(q)
		if err != nil {
			t.Fatal(err)
		}
		defer r.Body.Close()
		x, _ := io.ReadAll(r.Body)
		return r, x
	}
	r, x := get("")
	if r.StatusCode != 200 || len(x) < 416000 || len(x) > 418000 || x[0] != 0xFF {
		t.Fatal(r.StatusCode, len(x))
	}
	r, y := get("bytes=100-199")
	if r.StatusCode != 206 || string(y) != string(x[100:200]) {
		t.Fatal(r.StatusCode, len(y))
	}
}

// 5. 音箱续播本地虚拟 FLAC 时直接按精确帧表定位：覆盖极小文件（<70 KiB）和超大帧（>64 KiB）两种老办法失败的场景。
func TestResumeVirtualFLACByLayout(t *testing.T) {
	crc16 := func(b []byte) uint16 {
		var c uint16
		for _, x := range b {
			c ^= uint16(x) << 8
			for range 8 {
				if c&0x8000 != 0 {
					c = (c << 1) ^ 0x8005
				} else {
					c <<= 1
				}
			}
		}
		return c
	}
	utf8Int := func(n int64) []byte {
		switch {
		case n < 0x80:
			return []byte{byte(n)}
		case n < 0x800:
			return []byte{byte(0xC0 | (n >> 6)), byte(0x80 | (n & 0x3F))}
		case n < 0x10000:
			return []byte{byte(0xE0 | (n >> 12)), byte(0x80 | ((n >> 6) & 0x3F)), byte(0x80 | (n & 0x3F))}
		default:
			return []byte{byte(0xF0 | (n >> 18)), byte(0x80 | ((n >> 12) & 0x3F)), byte(0x80 | ((n >> 6) & 0x3F)), byte(0x80 | (n & 0x3F))}
		}
	}
	buildFLAC := func(rate, frameSamples, frames int, constant bool) []byte {
		total := int64(frameSamples * frames)
		info := make([]byte, 34)
		binary.BigEndian.PutUint16(info[0:2], uint16(frameSamples))
		binary.BigEndian.PutUint16(info[2:4], uint16(frameSamples))
		v := (uint64(rate) << 44) | (1 << 41) | (15 << 36) | uint64(total) // 2ch, 16-bit
		binary.BigEndian.PutUint64(info[10:18], v)
		out := append([]byte{'f', 'L', 'a', 'C', 0x80, 0, 0, 34}, info...)
		srCode := byte(4) // 8000 Hz
		if rate == 44100 {
			srCode = 9
		}
		for fi := range frames {
			hdr := []byte{0xFF, 0xF8, (7 << 4) | srCode, (1 << 4) | (4 << 1)}
			hdr = append(hdr, utf8Int(int64(fi))...)
			hdr = binary.BigEndian.AppendUint16(hdr, uint16(frameSamples-1))
			hdr = append(hdr, crc8(hdr))
			fr := append([]byte{}, hdr...)
			for ch := range 2 {
				if constant {
					fr = append(fr, 0x00) // CONSTANT
					fr = binary.BigEndian.AppendUint16(fr, uint16(int16(fi*17+ch*3)))
				} else {
					fr = append(fr, 0x02) // VERBATIM
					for j := range frameSamples {
						fr = binary.BigEndian.AppendUint16(fr, uint16(int16((fi*100+j*7+ch*13)%10000)))
					}
				}
			}
			fr = binary.BigEndian.AppendUint16(fr, crc16(fr))
			out = append(out, fr...)
		}
		return out
	}

	cases := []struct {
		name         string
		rate         int
		frameSamples int
		frames       int
		constant     bool
		at           time.Duration
	}{
		// 总文件只有几 KB（远小于 70 KiB），且续播点在 16s（超出 15s 容差）。
		{name: "small-file", rate: 8000, frameSamples: 4000, frames: 40, constant: true, at: 16 * time.Second},
		// 单帧 20000 采样立体声 16-bit VERBATIM ≈ 80 KiB（超过 64 KiB 搜索窗）。
		{name: "large-frame", rate: 8000, frameSamples: 20000, frames: 6, constant: false, at: 6 * time.Second},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			raw := buildFLAC(tc.rate, tc.frameSamples, tc.frames, tc.constant)
			idx, err := mediaflac.BuildIndex(context.Background(), bytes.NewReader(raw), int64(len(raw)))
			if err != nil {
				t.Fatal(err)
			}
			tr, err := mediaflac.OpenTrack(bytes.NewReader(raw), idx, 0, idx.TotalSamples, mediaflac.Tags{Title: tc.name})
			if err != nil {
				t.Fatal(err)
			}
			full, err := io.ReadAll(io.NewSectionReader(tr, 0, tr.Size()))
			if err != nil {
				t.Fatal(err)
			}
			_, fullPCM, err := mediaflac.DecodeAll(bytes.NewReader(full), int64(len(full)))
			if err != nil {
				t.Fatal(err)
			}
			layout := tr.Layout()
			dur := time.Duration(idx.TotalSamples) * time.Second / time.Duration(tc.rate)
			s := New("http://nas", t.TempDir())
			s.Media = func(string) *media.Representation {
				return &media.Representation{
					Local:    true,
					Format:   "flac",
					Size:     tr.Size(),
					Duration: dur,
					Version:  tc.name,
					Open: func(context.Context) (media.Reader, error) {
						return struct {
							io.ReaderAt
							io.Closer
						}{bytes.NewReader(full), io.NopCloser(nil)}, nil
					},
					FLACLayout: func(context.Context) (*media.FLACLayout, error) {
						return &media.FLACLayout{
							StreamInfo: layout.StreamInfo,
							AudioStart: layout.AudioStart,
							Sizes:      layout.Sizes,
							Samples:    layout.Samples,
						}, nil
					},
				}
			}
			h, err := s.Song("@cue/a/0.flac", tc.name, dur)
			if err != nil {
				t.Fatal(err)
			}
			nh, start, err := h.Resume(context.Background(), tc.at)
			if err != nil {
				t.Fatalf("Resume failed: %v", err)
			}
			if start <= 0 || start > tc.at {
				t.Fatalf("unexpected resume start %v for want %v", start, tc.at)
			}
			srv := httptest.NewServer(s)
			defer srv.Close()
			resp, err := http.Get(srv.URL + nh.URL[len("http://nas"):])
			if err != nil {
				t.Fatal(err)
			}
			resumed, err := io.ReadAll(resp.Body)
			resp.Body.Close()
			if err != nil || resp.StatusCode != 200 {
				t.Fatalf("GET resumed stream: status=%d err=%v", resp.StatusCode, err)
			}
			_, gotPCM, err := mediaflac.DecodeAll(bytes.NewReader(resumed), int64(len(resumed)))
			if err != nil {
				t.Fatalf("decode resumed flac: %v", err)
			}
			wantSample := int64(start.Seconds()*float64(tc.rate) + 0.5)
			for ch := range 2 {
				if !slices.Equal(gotPCM[ch], fullPCM[ch][wantSample:]) {
					t.Fatalf("ch %d resumed pcm len=%d want=%d mismatch", ch, len(gotPCM[ch]), len(fullPCM[ch][wantSample:]))
				}
			}
		})
	}
}
