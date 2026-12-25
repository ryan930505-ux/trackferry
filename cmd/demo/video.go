package main

import (
	"bytes"
	"encoding/binary"
	"math"
	"os"
	"path/filepath"
)

// 虚构的 MV：真的 H.264 画面，能在浏览器里放，由这里现场算出来，没有声音。
// 每一行只有最左边和进度条边界的宏块写颜色，其余照抄左边的，一帧几 KB。

const (
	clipCols, clipRows = 20, 12 // 宏块数，一块 16×16
	clipFPS            = 2
)

// bitWriter 按位写 H.264 的语法元素。
type bitWriter struct {
	b    []byte
	free int // 最后一个字节还空几位
}

func (w *bitWriter) bits(v uint32, n int) {
	for n--; n >= 0; n-- {
		if w.free == 0 {
			w.b, w.free = append(w.b, 0), 8
		}
		w.free--
		w.b[len(w.b)-1] |= byte(v>>n&1) << w.free
	}
}

func (w *bitWriter) ue(v uint32) { // 指数哥伦布码
	n := 0
	for x := v + 1; x > 1; x >>= 1 {
		n++
	}
	w.bits(0, n)
	w.bits(v+1, n+1)
}

// nal 收尾，并避开和起始码相同的字节。
func (w *bitWriter) nal(kind byte) []byte {
	w.bits(1, 1)
	out, zeros := []byte{kind}, 0
	for _, c := range w.b {
		if zeros == 2 && c <= 3 {
			out, zeros = append(out, 3), 0
		}
		if out = append(out, c); c == 0 {
			zeros++
		} else {
			zeros = 0
		}
	}
	return out
}

func clipParams() (sps, pps []byte) {
	s := &bitWriter{}
	s.bits(66, 8)   // Baseline
	s.bits(0xc0, 8) // 也符合 Constrained Baseline
	s.bits(30, 8)   // Level 3.0
	for _, v := range []uint32{0, 0, 2, 0} {
		s.ue(v) // 参数集编号、frame_num 位数、显示顺序就是解码顺序、参考帧数
	}
	s.bits(0, 1)
	s.ue(clipCols - 1)
	s.ue(clipRows - 1)
	s.bits(0b1100, 4) // 逐行，direct_8x8，不裁切，没有 VUI
	p := &bitWriter{}
	p.ue(0)
	p.ue(0)
	p.bits(0, 2)
	for range 3 {
		p.ue(0)
	}
	p.bits(0, 3)
	for range 3 {
		p.ue(0)
	}
	p.bits(0b100, 3) // 片头里写去块滤波的开关
	return s.nal(0x67), p.nal(0x68)
}

// clipFrame 画一帧：上暗下亮的底色，底部一条随时间变长的进度条。
func clipFrame(n, total int, cb, cr byte) []byte {
	w := &bitWriter{}
	w.ue(0)
	w.ue(7) // 整帧都是 I 宏块
	w.ue(0)
	w.bits(0, 4)
	w.ue(uint32(n % 2))
	w.bits(0, 2)
	w.ue(0)
	w.ue(1) // 不去块
	bar := 1 + n*(clipCols-2)/max(total-1, 1)
	written := func(x, y int) bool { return x == 0 || y == clipRows-2 && x == bar }
	for y := range clipRows {
		for x := range clipCols {
			if written(x, y) {
				luma := byte(50 + 6*y)
				if y == clipRows-2 && x < bar {
					luma = 210
				}
				w.ue(25) // I_PCM：直接写像素
				w.free = 0
				w.b = append(w.b, bytes.Repeat([]byte{luma}, 256)...)
				w.b = append(w.b, bytes.Repeat([]byte{cb}, 64)...)
				w.b = append(w.b, bytes.Repeat([]byte{cr}, 64)...)
				continue
			}
			w.ue(2) // I_16x16，照抄左边，没有残差
			w.ue(1) // 颜色也照抄左边
			w.ue(0)
			if written(x-1, y) || y > 0 && written(x, y-1) {
				w.bits(0b000011, 6) // 旁边是写像素的宏块时，「没有系数」是另一种写法
			} else {
				w.bits(1, 1)
			}
		}
	}
	return w.nal(0x65)
}

func be32(vs ...int) (out []byte) {
	for _, v := range vs {
		out = binary.BigEndian.AppendUint32(out, uint32(v))
	}
	return out
}

func mp4Box(name string, parts ...[]byte) []byte {
	body := bytes.Join(parts, nil)
	return append(append(be32(8+len(body)), name...), body...)
}

// writeClip 写一段 secs 秒的 MP4，索引在前面，边下边放。
func writeClip(path string, secs int, cb, cr byte) error {
	const w, h = clipCols * 16, clipRows * 16
	sps, pps := clipParams()
	total := secs * clipFPS
	var frames []byte
	sizes := be32(0, 0, total)
	for n := range total {
		f := clipFrame(n, total, cb, cr)
		frames = append(append(frames, be32(len(f))...), f...)
		sizes = append(sizes, be32(4+len(f))...)
	}
	matrix := be32(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000)
	avcC := append([]byte{1, sps[1], sps[2], sps[3], 0xff, 0xe1, 0, byte(len(sps))}, sps...)
	avcC = append(append(avcC, 1, 0, byte(len(pps))), pps...)
	entry := mp4Box("avc1", be32(0, 1, 0, 0, 0, 0), be32(w<<16|h, 0x480000, 0x480000, 0, 1<<16), make([]byte, 30),
		[]byte{0, 24, 0xff, 0xff}, mp4Box("avcC", avcC))
	ftyp := mp4Box("ftyp", []byte("isom"), be32(512), []byte("isomavc1mp41"))
	moov := func(at int) []byte {
		return mp4Box("moov",
			mp4Box("mvhd", be32(0, 0, 0, 1000, secs*1000, 0x10000, 0x1000000, 0, 0), matrix, make([]byte, 24), be32(2)),
			mp4Box("trak",
				mp4Box("tkhd", be32(3, 0, 0, 1, 0, secs*1000, 0, 0, 0, 0), matrix, be32(w<<16, h<<16)),
				mp4Box("mdia",
					mp4Box("mdhd", be32(0, 0, 0, clipFPS, total, 0x55c40000)),
					mp4Box("hdlr", be32(0, 0), []byte("vide"), make([]byte, 13)),
					mp4Box("minf",
						mp4Box("vmhd", be32(1, 0, 0)),
						mp4Box("dinf", mp4Box("dref", be32(0, 1), mp4Box("url ", be32(1)))),
						mp4Box("stbl",
							mp4Box("stsd", be32(0, 1), entry),
							mp4Box("stts", be32(0, 1, total, 1)),
							mp4Box("stsc", be32(0, 1, 1, total, 1)),
							mp4Box("stsz", sizes),
							mp4Box("stco", be32(0, 1, at)))))))
	}
	head := len(ftyp) + len(moov(0)) + 8
	return os.WriteFile(path, bytes.Join([][]byte{ftyp, moov(head), mp4Box("mdat", frames)}, nil), 0o644)
}

// writeVideos 在歌手文件夹里放几个 MV：能放的、同一首歌有两个的、浏览器多半放不了的、没有对应歌曲的。
func writeVideos(root string) error {
	for _, v := range []struct {
		path   string
		secs   int
		cb, cr byte
	}{
		{"雾港乐队/MV/灯塔.mp4", 90, 150, 100},
		{"雾港乐队/MV/雾港乐队 - 夜航船 1080p.mp4", 80, 170, 90},
		{"雾港乐队/MV/夜航船【官方MV】.mp4", 75, 110, 160},
		{"雾港乐队/MV/雾港乐队 - 排练花絮.mp4", 30, 128, 128},
		{"Nova Arc/MV/Nova Arc - Afterglow (Official Video).mp4", 70, 140, 170},
	} {
		p := filepath.Join(root, filepath.FromSlash(v.path))
		if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
			return err
		}
		if err := writeClip(p, v.secs, v.cb, v.cr); err != nil {
			return err
		}
	}
	// 只有文件头，写着 HEVC 和 AC3，用来看「这台设备放不了」。
	track := func(codec string, more []byte) []byte {
		return mkvItem([]byte{0xae}, mkvItem([]byte{0x86}, []byte(codec)), more)
	}
	head := bytes.Join([][]byte{
		mkvItem([]byte{0x1a, 0x45, 0xdf, 0xa3}, mkvItem([]byte{0x42, 0x82}, []byte("matroska"))),
		mkvItem([]byte{0x18, 0x53, 0x80, 0x67},
			mkvItem([]byte{0x15, 0x49, 0xa9, 0x66}, mkvItem([]byte{0x44, 0x89}, binary.BigEndian.AppendUint32(nil, math.Float32bits(70000)))),
			mkvItem([]byte{0x16, 0x54, 0xae, 0x6b},
				track("V_MPEGH/ISO/HEVC", mkvItem([]byte{0xe0}, mkvItem([]byte{0xb0}, []byte{0x0f, 0}), mkvItem([]byte{0xba}, []byte{0x08, 0x70}))),
				track("A_AC3", nil))),
	}, nil)
	p := filepath.Join(root, "林间信号", "MV", "树洞 4K HEVC.mkv")
	if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
		return err
	}
	return os.WriteFile(p, head, 0o644)
}

func mkvItem(id []byte, parts ...[]byte) []byte {
	body := bytes.Join(parts, nil)
	return append(append(bytes.Clone(id), be32(0x10000000|len(body))...), body...)
}
