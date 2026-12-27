package media

import (
	"bytes"
	"io"
	"testing"
)

func TestWAVExactSections(t *testing.T) {
	for _, bits := range []int{8, 16, 24, 32} {
		for _, ch := range []int{1, 2} {
			align := bits / 8 * ch
			b := make([]byte, 16)
			le.PutUint16(b, 1)
			le.PutUint16(b[2:], uint16(ch))
			le.PutUint32(b[4:], 48000)
			le.PutUint32(b[8:], uint32(48000*align))
			le.PutUint16(b[12:], uint16(align))
			le.PutUint16(b[14:], uint16(bits))
			if bits == 24 {
				le.PutUint16(b, 65534)
				b = append(b, 22, 0, 20, 0, byte(ch*2-1), 0, 0, 0, 1, 0, 0, 0, 0, 0, 16, 0, 128, 0, 0, 170, 0, 56, 155, 113)
			}
			pcm := make([]byte, 110*align)
			for i := range pcm {
				pcm[i] = byte(i * 37)
			}
			src := []byte("RIFF....WAVEfmt ")
			src = le.AppendUint32(src, uint32(len(b)))
			src = append(src, b...)
			src = append(src, "JUNK\x01\x00\x00\x00x\x00data"...)
			src = le.AppendUint32(src, uint32(len(pcm)))
			src = append(src, pcm...)
			le.PutUint32(src[4:], uint32(len(src)-8))
			r := bytes.NewReader(src)
			w, err := ReadWAV(r, r.Size())
			if err != nil {
				t.Fatal(err)
			}
			var joined []byte
			for _, seg := range [][2]int64{{0, 13}, {13, 52}, {52, 110}} {
				v, n := w.Slice(r, seg[0], seg[1])
				data, err := io.ReadAll(io.NewSectionReader(v, 0, n))
				if err != nil || int64(len(data)) != n || int64(le.Uint32(data[4:])) != n-8 {
					t.Fatal(n, len(data), err)
				}
				pos := bytes.Index(data, []byte("data"))
				size := int(le.Uint32(data[pos+4:]))
				joined = append(joined, data[pos+8:pos+8+size]...)
				if size%2 == 1 && data[len(data)-1] != 0 {
					t.Fatal("padding")
				}
			}
			if !bytes.Equal(joined, pcm) {
				t.Fatal(bits, ch)
			}
			if _, err = ReadWAV(r, r.Size()-1); err == nil {
				t.Fatal("truncated data")
			}
			if ch == 1 {
				h := w.Header(1 << 33)
				big, err := ReadWAV(bytes.NewReader(h), int64(len(h))+(1<<33)*w.Align)
				if err != nil || big.Samples != 1<<33 {
					t.Fatal(big, err)
				}
			}
		}
	}

	// 验证 IEEE Float (32/64bit)、fact 块、data 在 fmt 之前、DTS-CD 拒绝以及随机 Range 读取。
	for _, bits := range []int{32, 64} {
		align := bits / 8 * 2
		fmtBody := make([]byte, 16)
		le.PutUint16(fmtBody, 3) // IEEE float
		le.PutUint16(fmtBody[2:], 2)
		le.PutUint32(fmtBody[4:], 96000)
		le.PutUint32(fmtBody[8:], uint32(96000*align))
		le.PutUint16(fmtBody[12:], uint16(align))
		le.PutUint16(fmtBody[14:], uint16(bits))
		pcm := make([]byte, 75*align)
		for i := range pcm {
			pcm[i] = byte(i*19 + 5)
		}
		// data 放在 fmt 之前
		src := []byte("RIFF....WAVEdata")
		src = le.AppendUint32(src, uint32(len(pcm)))
		src = append(src, pcm...)
		src = append(src, "fmt "...)
		src = le.AppendUint32(src, uint32(len(fmtBody)))
		src = append(src, fmtBody...)
		le.PutUint32(src[4:], uint32(len(src)-8))
		r := bytes.NewReader(src)
		w, err := ReadWAV(r, r.Size())
		if err != nil || !w.Float || w.Rate != 96000 || w.Bits != bits || w.Samples != 75 {
			t.Fatalf("float %d: %+v %v", bits, w, err)
		}
		v, n := w.Slice(r, 10, 45)
		full, err := io.ReadAll(io.NewSectionReader(v, 0, n))
		if err != nil || !bytes.Contains(full, []byte("fact")) {
			t.Fatalf("float slice: %v", err)
		}
		sub, err := ReadWAV(bytes.NewReader(full), int64(len(full)))
		if err != nil || !sub.Float || sub.Samples != 35 {
			t.Fatalf("float reread: %+v %v", sub, err)
		}
		if !bytes.Equal(full[sub.Data:sub.Data+sub.Samples*sub.Align], pcm[10*align:45*align]) {
			t.Fatal("float pcm mismatch")
		}
		// 验证跨文件头与数据边界的分段随机读取与完整输出逐字节一致。
		for _, off := range []int64{0, 7, sub.Data - 3, sub.Data, n - 5} {
			buf := make([]byte, 13)
			k, rerr := v.ReadAt(buf, off)
			want := full[off:min(n, off+13)]
			if k != len(want) || (rerr != nil && rerr != io.EOF) || !bytes.Equal(buf[:k], want) {
				t.Fatalf("ReadAt(%d): k=%d err=%v", off, k, rerr)
			}
		}
	}

	// DTS-CD 同步字拒绝分轨。
	dts := make([]byte, 44+4096)
	copy(dts, "RIFF")
	le.PutUint32(dts[4:], uint32(len(dts)-8))
	copy(dts[8:], "WAVEfmt ")
	le.PutUint32(dts[16:], 16)
	le.PutUint16(dts[20:], 1)
	le.PutUint16(dts[22:], 2)
	le.PutUint32(dts[24:], 44100)
	le.PutUint32(dts[28:], 44100*4)
	le.PutUint16(dts[32:], 4)
	le.PutUint16(dts[34:], 16)
	copy(dts[36:], "data")
	le.PutUint32(dts[40:], 4096)
	copy(dts[44+100:], "\xfe\x7f\x01\x80")
	if _, err := ReadWAV(bytes.NewReader(dts), int64(len(dts))); err == nil {
		t.Fatal("expected DTS-CD rejection")
	}
}
