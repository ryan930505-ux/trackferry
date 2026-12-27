package flac

import (
	"bytes"
	"context"
	"encoding/binary"
	"io"
	"math/rand/v2"
	"slices"
	"testing"
)

// --- 测试用纯 Go 合成 FLAC 编码器（覆盖 CONSTANT / VERBATIM / FIXED / LPC / RICE / RICE2 / 立体声去相关 / 浪费位） ---

func writeUnary(bw *bitWriter, q uint64) {
	for q >= 32 {
		bw.writeBits(0, 32)
		q -= 32
	}
	if q > 0 {
		bw.writeBits(0, uint8(q))
	}
	bw.writeBits(1, 1)
}

func encodeRiceResidual(bw *bitWriter, res []int64, order int, rice2 bool, param uint8) {
	if rice2 {
		bw.writeBits(1, 2) // RICE2
	} else {
		bw.writeBits(0, 2) // RICE
	}
	bw.writeBits(0, 4) // partition order = 0 (1 partition)
	if rice2 {
		bw.writeBits(uint64(param), 5)
	} else {
		bw.writeBits(uint64(param), 4)
	}
	mask := (uint64(1) << param) - 1
	for _, v := range res[order:] {
		var u uint64
		if v < 0 {
			u = uint64(-v-1)*2 + 1
		} else {
			u = uint64(v) * 2
		}
		writeUnary(bw, u>>param)
		if param > 0 {
			bw.writeBits(u&mask, param)
		}
	}
}

func encodeEscapeResidual(bw *bitWriter, res []int64, order int, rawBits uint8) {
	bw.writeBits(0, 2)  // RICE
	bw.writeBits(0, 4)  // 1 partition
	bw.writeBits(15, 4) // escape
	bw.writeBits(uint64(rawBits), 5)
	if rawBits == 0 {
		return
	}
	for _, v := range res[order:] {
		bw.writeBits(uint64(v), rawBits)
	}
}

type synthSpec struct {
	rate      int
	channels  int
	bps       int
	variable  bool
	chAssign  int // -1 表示按帧轮换（立体声测试 independent/left-side/right-side/mid-side）
	sizes     []int
	subModes  []string // "const", "verbatim", "fixed1", "fixed2", "fixed3", "fixed4", "lpc2", "rice2", "escape0", "escape", "wasted"
	addID3    bool
	addExtras bool // 添加 PICTURE/CUESHEET/PADDING，测试输出不会复制它们
	zeroTotal bool
}

func synthFLAC(t *testing.T, spec synthSpec) ([]byte, [][]int64) {
	t.Helper()
	var total int
	for _, n := range spec.sizes {
		total += n
	}
	// 生成有唯一边界脉冲和斜坡特征的确定性多声道 PCM。
	pcm := make([][]int64, spec.channels)
	half := int64(1) << (spec.bps - 1)
	lo, hi := -half, half-1
	clamp := func(v int64) int64 {
		if v < lo {
			return lo
		}
		if v > hi {
			return hi
		}
		return v
	}
	for ch := range spec.channels {
		pcm[ch] = make([]int64, total)
		for i := range total {
			// 不同帧使用不同形态，确保每个采样独一无二且不会在固定/LPC 测试里爆炸。
			v := int64(((i*13 + ch*97) % 500) - 250)
			if i%53 == 0 {
				v = -v * 3
			}
			// 在高比特深度测试里写入超过 16 位的大振幅值，验证 20/24/32 位不截断。
			if spec.bps > 16 && i%7 == 0 {
				v = v << (spec.bps - 14)
			}
			pcm[ch][i] = clamp(v)
		}
	}

	// 若指定了 const 或 wasted 模式，调整对应帧样本使其符合该子帧约束。
	pos := 0
	for fi, n := range spec.sizes {
		mode := spec.subModes[fi%len(spec.subModes)]
		switch mode {
		case "const":
			for ch := range spec.channels {
				c := clamp(int64(fi*7 - ch*11))
				for i := range n {
					pcm[ch][pos+i] = c
				}
			}
		case "wasted":
			for ch := range spec.channels {
				for i := range n {
					pcm[ch][pos+i] &= ^int64(3) // 最低两位恒为 0
				}
			}
		case "escape0":
			for ch := range spec.channels {
				for i := range n {
					pcm[ch][pos+i] = 42
				}
			}
		case "verbatim":
			// 顺手在 16-bit 立体声的 VERBATIM 帧里埋入伪同步字 0xFFF8，测试索引不被欺骗。
			if spec.bps == 16 && n > 8 {
				pcm[0][pos+2] = -8 // 0xFFF8
				pcm[0][pos+3] = -14000
			}
		}
		pos += n
	}

	minBS, maxBS := spec.sizes[0], spec.sizes[0]
	limit := len(spec.sizes)
	if !spec.variable && limit > 1 {
		limit-- // RFC 9639：固定块长流 STREAMINFO.MinBlockSize 不含最后一帧
	}
	for _, n := range spec.sizes[:limit] {
		if n < minBS {
			minBS = n
		}
		if n > maxBS {
			maxBS = n
		}
	}
	info := StreamInfo{
		MinBlockSize:  minBS,
		MaxBlockSize:  maxBS,
		SampleRate:    spec.rate,
		Channels:      spec.channels,
		BitsPerSample: spec.bps,
		TotalSamples:  int64(total),
	}
	if spec.zeroTotal {
		info.TotalSamples = 0
	}
	// 非零假 MD5（测试指纹识别）。
	info.MD5[0], info.MD5[15] = 0xAB, 0xCD

	var out []byte
	if spec.addID3 {
		// 10 字节 ID3v2 头 + 6 字节正文
		out = append(out, "ID3\x03\x00\x00\x00\x00\x00\x06123456"...)
	}
	out = append(out, "fLaC"...)
	out = appendMetadataBlock(out, 0, !spec.addExtras, info.marshal())
	if spec.addExtras {
		out = appendMetadataBlock(out, 5, false, []byte("fake-cuesheet"))
		out = appendMetadataBlock(out, 6, false, []byte("fake-picture"))
		out = appendMetadataBlock(out, 1, true, make([]byte, 32)) // PADDING
	}

	samplePos := int64(0)
	for fi, n := range spec.sizes {
		chAssign := spec.channels - 1
		if spec.channels == 2 {
			if spec.chAssign >= 0 {
				chAssign = spec.chAssign
			} else {
				chAssign = []int{1, 8, 9, 10}[fi%4]
			}
		}
		bsCode, bsExtra := blockSizeCode(n)
		srCode, srExtra := sampleRateCode(spec.rate)
		ssCode := sampleSizeCode(spec.bps)
		b1 := byte(0xF8)
		num := int64(fi)
		if spec.variable {
			b1 = 0xF9
			num = samplePos
		}
		hdr := []byte{0xFF, b1, (bsCode << 4) | srCode, (byte(chAssign) << 4) | (ssCode << 1)}
		hdr = appendUTF8Int(hdr, num)
		hdr = append(hdr, bsExtra...)
		hdr = append(hdr, srExtra...)
		hdr = append(hdr, crc8(hdr))

		// 按声道编码模式转换本帧样本。
		chData := make([][]int64, spec.channels)
		chBPS := make([]int, spec.channels)
		for ch := range spec.channels {
			chData[ch] = slices.Clone(pcm[ch][samplePos : samplePos+int64(n)])
			chBPS[ch] = spec.bps
		}
		switch chAssign {
		case 8: // left / side
			for i := range n {
				chData[1][i] = chData[0][i] - chData[1][i]
			}
			chBPS[1]++
		case 9: // side / right
			for i := range n {
				chData[0][i] = chData[0][i] - chData[1][i]
			}
			chBPS[0]++
		case 10: // mid / side
			for i := range n {
				l, r := chData[0][i], chData[1][i]
				chData[0][i] = (l + r) >> 1
				chData[1][i] = l - r
			}
			chBPS[1]++
		}

		mode := spec.subModes[fi%len(spec.subModes)]
		// 若声道去相关把 wasted 位破坏，则该帧退回 verbatim。
		if mode == "wasted" && chAssign == 10 {
			mode = "verbatim"
		}
		// 若 24/32 位残差太大不适合简单 Rice，改用 verbatim 或 escape，确保合成流严格合法。
		if spec.bps > 16 && mode != "const" && mode != "verbatim" && mode != "escape0" && mode != "wasted" {
			mode = "verbatim"
		}

		bw := bitWriter{buf: slices.Clone(hdr)}
		for ch := range spec.channels {
			s := chData[ch]
			bps := chBPS[ch]
			switch mode {
			case "const":
				if chAssign >= 8 && (s[0] != s[len(s)-1]) {
					bw.writeBits(0x02, 8)
					for _, v := range s {
						bw.writeBits(uint64(v), uint8(bps))
					}
					continue
				}
				bw.writeBits(0x00, 8) // CONSTANT
				bw.writeBits(uint64(s[0]), uint8(bps))
			case "verbatim":
				bw.writeBits(0x02, 8) // VERBATIM
				for _, v := range s {
					bw.writeBits(uint64(v), uint8(bps))
				}
			case "wasted":
				// 2 个 wasted 零位 + VERBATIM: header = 0_000001_1 = 0x03, unary(1) = "01"
				bw.writeBits(0x03, 8)
				bw.writeBits(0b01, 2) // 1 个 0 + 1 -> wasted = 2
				for _, v := range s {
					bw.writeBits(uint64(v>>2), uint8(bps-2))
				}
			case "fixed1", "fixed2", "fixed3", "fixed4", "rice2", "escape0", "escape":
				order := 1
				switch mode {
				case "fixed2":
					order = 2
				case "fixed3":
					order = 3
				case "fixed4":
					order = 4
				}
				bw.writeBits(uint64((8+order)<<1), 8) // FIXED order, wasted=0
				for i := range order {
					bw.writeBits(uint64(s[i]), uint8(bps))
				}
				res := make([]int64, n)
				for i := order; i < n; i++ {
					switch order {
					case 1:
						res[i] = s[i] - s[i-1]
					case 2:
						res[i] = s[i] - (2*s[i-1] - s[i-2])
					case 3:
						res[i] = s[i] - (3*s[i-1] - 3*s[i-2] + s[i-3])
					case 4:
						res[i] = s[i] - (4*s[i-1] - 6*s[i-2] + 4*s[i-3] - s[i-4])
					}
				}
				switch mode {
				case "rice2":
					encodeRiceResidual(&bw, res, order, true, 10)
				case "escape0":
					encodeEscapeResidual(&bw, res, order, 0)
				case "escape":
					encodeEscapeResidual(&bw, res, order, 20)
				default:
					encodeRiceResidual(&bw, res, order, false, 8)
				}
			case "lpc2":
				// 2 阶 LPC：coeffs = [12, -4], shift = 3 (即 (12*s[i-1] - 4*s[i-2]) >> 3)
				order := 2
				bw.writeBits(uint64((31+order)<<1), 8) // LPC order=2
				for i := range order {
					bw.writeBits(uint64(s[i]), uint8(bps))
				}
				bw.writeBits(5, 4) // precision = 6 bits (-32..31)
				bw.writeBits(3, 5) // shift = 3
				neg4 := int64(-4)
				bw.writeBits(uint64(int64(12)), 6)
				bw.writeBits(uint64(neg4), 6)
				res := make([]int64, n)
				for i := order; i < n; i++ {
					pred := (12*s[i-1] - 4*s[i-2]) >> 3
					res[i] = s[i] - pred
				}
				encodeRiceResidual(&bw, res, order, false, 9)
			}
		}
		bw.flushZero()
		frame := binary.BigEndian.AppendUint16(bw.buf, crc16(bw.buf))
		out = append(out, frame...)
		samplePos += int64(n)
	}
	return out, pcm
}

// countingReaderAt 记录被读过的区间，用于证明点播第 N 首不读前面曲目。
type countingReaderAt struct {
	data  []byte
	reads int
	bytes int64
	maxAt int64
	minAt int64
}

func (c *countingReaderAt) ReadAt(p []byte, off int64) (int, error) {
	c.reads++
	if c.reads == 1 || off < c.minAt {
		c.minAt = off
	}
	n, err := bytes.NewReader(c.data).ReadAt(p, off)
	c.bytes += int64(n)
	if off+int64(n) > c.maxAt {
		c.maxAt = off + int64(n)
	}
	return n, err
}

func TestFLACLosslessExactSlicing(t *testing.T) {
	cases := []struct {
		name string
		spec synthSpec
		cuts []int64 // 切点（含首尾 0 与 total）
	}{
		{
			name: "16bit_stereo_fixed_all_subframes_and_boundary_cases",
			spec: synthSpec{
				rate: 44100, channels: 2, bps: 16, variable: false, chAssign: -1,
				sizes:     []int{512, 512, 512, 512, 512, 512, 512, 512, 512, 300}, // total = 4908
				subModes:  []string{"const", "verbatim", "fixed1", "fixed2", "fixed3", "fixed4", "lpc2", "rice2", "escape0", "escape", "wasted"},
				addID3:    true,
				addExtras: true,
			},
			// 涵盖：帧对齐切点(0, 512)、帧中央切点(700)、单帧内短曲(700..900)、
			// 距帧尾 <16 采样(1020，离 1024 仅 4 采样)、距帧头 <16 采样(2053，离 2048 仅 5 采样)、
			// 跨多帧中间帧直通(2053..4600)、以及极短尾段(4900..4908 仅 8 采样，会与前一轨边界测试)。
			cuts: []int64{0, 512, 700, 900, 1020, 2053, 4600, 4908},
		},
		{
			name: "24bit_stereo_variable_blocksize",
			spec: synthSpec{
				rate: 96000, channels: 2, bps: 24, variable: true, chAssign: -1,
				sizes:     []int{192, 576, 1152, 4096, 1000, 2304}, // total = 9320
				subModes:  []string{"verbatim", "const", "wasted", "escape0"},
				zeroTotal: true,
			},
			cuts: []int64{0, 192, 760, 1925, 5990, 9320},
		},
		{
			name: "32bit_stereo_side_channel_33bit_pcm",
			spec: synthSpec{
				rate: 48000, channels: 2, bps: 32, variable: false, chAssign: 10, // mid/side -> 33-bit side!
				sizes:    []int{256, 256, 256, 256}, // total = 1024
				subModes: []string{"verbatim"},
			},
			cuts: []int64{0, 100, 512, 775, 1024},
		},
		{
			name: "8bit_mono_and_6ch_16bit",
			spec: synthSpec{
				rate: 8000, channels: 1, bps: 8, variable: false, chAssign: 0,
				sizes:    []int{200, 200, 200, 200}, // total = 800
				subModes: []string{"fixed1", "fixed2", "lpc2", "verbatim"},
			},
			cuts: []int64{0, 195, 405, 800},
		},
		{
			name: "6channel_custom_rate_20bit",
			spec: synthSpec{
				rate: 22050, channels: 6, bps: 20, variable: true, chAssign: 5,
				sizes:    []int{128, 300, 128}, // total = 556
				subModes: []string{"verbatim", "const"},
			},
			cuts: []int64{0, 130, 420, 556},
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			raw, origPCM := synthFLAC(t, tc.spec)
			// 1. 建索引并验证序列化/反序列化完全一致。
			idx, err := BuildIndex(context.Background(), bytes.NewReader(raw), int64(len(raw)))
			if err != nil {
				t.Fatalf("BuildIndex: %v", err)
			}
			packed := idx.Marshal()
			idx2, err := UnmarshalIndex(packed)
			if err != nil {
				t.Fatalf("UnmarshalIndex: %v", err)
			}
			if idx2.TotalSamples != idx.TotalSamples || idx2.AudioStart != idx.AudioStart || !slices.Equal(idx2.Frames, idx.Frames) {
				t.Fatalf("index round-trip mismatch")
			}

			// 2. 切出全部单曲，独立解码并拼回整张专辑，逐采样比对原 PCM！
			joined := make([][]int64, tc.spec.channels)
			for k := 0; k < len(tc.cuts)-1; k++ {
				start, end := tc.cuts[k], tc.cuts[k+1]
				tags := Tags{
					Title:       "曲目",
					Artist:      "歌手",
					Album:       "专辑",
					AlbumArtist: "专辑歌手",
					Date:        "2026",
					Genre:       "古典",
					TrackNo:     k + 1,
					DiscNo:      1,
				}
				tr, err := OpenTrack(bytes.NewReader(raw), idx2, start, end, tags)
				if err != nil {
					t.Fatalf("OpenTrack[%d..%d): %v", start, end, err)
				}
				full, err := io.ReadAll(io.NewSectionReader(tr, 0, tr.Size()))
				if err != nil || int64(len(full)) != tr.Size() {
					t.Fatalf("read track: len=%d want=%d err=%v", len(full), tr.Size(), err)
				}
				// 输出单曲绝不能夹带原文件的 CUESHEET / PICTURE / PADDING。
				if bytes.Contains(full, []byte("fake-cuesheet")) || bytes.Contains(full, []byte("fake-picture")) {
					t.Fatal("leaked source metadata into single track")
				}
				// 输出单曲必须包含自己的 VORBIS_COMMENT 标签。
				if !bytes.Contains(full, []byte("TITLE=曲目")) || !bytes.Contains(full, []byte("DATE=2026")) {
					t.Fatal("missing vorbis comment in single track")
				}
				// 验证输出单曲本身能通过完整的 BuildIndex（含帧编号从 0 递增、CRC-8/CRC-16、总采样数校验）。
				subIdx, err := BuildIndex(context.Background(), bytes.NewReader(full), int64(len(full)))
				if err != nil {
					t.Fatalf("BuildIndex(single %d): %v", k, err)
				}
				if subIdx.Info.TotalSamples != end-start || subIdx.TotalSamples != end-start {
					t.Fatalf("single %d samples = %d/%d want %d", k, subIdx.Info.TotalSamples, subIdx.TotalSamples, end-start)
				}
				if subIdx.Info.HasMD5() {
					t.Fatal("single track must zero MD5")
				}
				// 验证 Layout 与输出帧完全吻合。
				layout := tr.Layout()
				if layout.AudioStart != subIdx.AudioStart || len(layout.Sizes) != len(subIdx.Frames) {
					t.Fatalf("layout mismatch: %d vs %d", layout.AudioStart, subIdx.AudioStart)
				}
				for i, f := range subIdx.Frames {
					if layout.Sizes[i] != int64(f.Length) || layout.Samples[i] != int64(f.Samples) {
						t.Fatalf("layout frame %d mismatch", i)
					}
				}
				// 验证随机 Range ReadAt 任意区间与完整字节完全一致。
				rng := rand.New(rand.NewPCG(uint64(k+1), 99))
				for range 30 {
					off := rng.Int64N(tr.Size())
					n := rng.IntN(min(2048, int(tr.Size()-off)+10)) + 1
					buf := make([]byte, n)
					got, rerr := tr.ReadAt(buf, off)
					want := full[off:min(tr.Size(), off+int64(n))]
					if got != len(want) || (rerr != nil && rerr != io.EOF) || !bytes.Equal(buf[:got], want) {
						t.Fatalf("ReadAt(%d,%d): got=%d err=%v", off, n, got, rerr)
					}
				}
				// 解码回 PCM 并拼接。
				_, subPCM, err := DecodeAll(bytes.NewReader(full), int64(len(full)))
				if err != nil {
					t.Fatalf("DecodeAll(single %d): %v", k, err)
				}
				for ch := range tc.spec.channels {
					joined[ch] = append(joined[ch], subPCM[ch]...)
				}
			}

			for ch := range tc.spec.channels {
				if !slices.Equal(joined[ch], origPCM[ch]) {
					t.Fatalf("channel %d sample mismatch after concatenating all tracks", ch)
				}
			}
		})
	}
}

func TestFLACOnDemandReadAndMiddleFramePreservation(t *testing.T) {
	// 构造 40 帧固定块长专辑（每帧 512 采样），验证：
	// 1. 打开第 10 首（最后 4 帧）不读前 36 帧的磁盘字节；
	// 2. 中间完整帧的压缩子帧字节原样保留，且变长编号增长（fixed 1 字节 -> variable 3 字节）后总长度准确。
	sizes := make([]int, 40)
	for i := range sizes {
		sizes[i] = 512
	}
	raw, origPCM := synthFLAC(t, synthSpec{
		rate: 44100, channels: 2, bps: 16, variable: false, chAssign: 10,
		sizes:    sizes,
		subModes: []string{"fixed2", "lpc2", "fixed1"},
	})
	idx, err := BuildIndex(context.Background(), bytes.NewReader(raw), int64(len(raw)))
	if err != nil {
		t.Fatal(err)
	}
	// 最后一首覆盖帧 36..39，起点落在帧 36 中间（36*512 + 123），终点到末尾（40*512）。
	start := int64(36*512 + 123)
	end := int64(40 * 512)
	counter := &countingReaderAt{data: raw}
	tr, err := OpenTrack(counter, idx, start, end, Tags{Title: "末曲", TrackNo: 10})
	if err != nil {
		t.Fatal(err)
	}
	// 打开阶段只允许读边界帧 36，绝不能碰前 36 帧（offset < idx.Frames[36].Offset）！
	if counter.minAt < idx.Frames[36].Offset {
		t.Fatalf("OpenTrack read earlier track data: minAt=%d frame36=%d", counter.minAt, idx.Frames[36].Offset)
	}
	if counter.bytes != int64(idx.Frames[36].Length) {
		t.Fatalf("OpenTrack read %d bytes, expected only boundary frame %d bytes", counter.bytes, idx.Frames[36].Length)
	}
	// 读完整末曲也只能读帧 36..39，不能碰前面 36 帧。
	full, err := io.ReadAll(io.NewSectionReader(tr, 0, tr.Size()))
	if err != nil {
		t.Fatal(err)
	}
	if counter.minAt < idx.Frames[36].Offset {
		t.Fatalf("reading last track touched earlier album bytes: minAt=%d frame36=%d", counter.minAt, idx.Frames[36].Offset)
	}
	// 验证中间帧 37、38 的压缩子帧内容逐字节保留。
	for _, midOrig := range []int{37, 38} {
		origFrame := raw[idx.Frames[midOrig].Offset : idx.Frames[midOrig].Offset+int64(idx.Frames[midOrig].Length)]
		// 跳过原帧头（4 + origNumLen + 1）和尾 2 字节 CRC-16。
		origPayload := origFrame[4+int(idx.Frames[midOrig].OrigNumLen)+1 : len(origFrame)-2]
		if !bytes.Contains(full, origPayload) {
			t.Fatalf("middle frame %d compressed payload was not preserved verbatim", midOrig)
		}
	}
	// 验证解码结果与原 [start, end) 逐采样一致。
	_, gotPCM, err := DecodeAll(bytes.NewReader(full), int64(len(full)))
	if err != nil {
		t.Fatal(err)
	}
	for ch := range 2 {
		if !slices.Equal(gotPCM[ch], origPCM[ch][start:end]) {
			t.Fatalf("ch %d mismatch", ch)
		}
	}
}

func TestFLACRejectCorruptFiles(t *testing.T) {
	raw, _ := synthFLAC(t, synthSpec{
		rate: 44100, channels: 2, bps: 16, variable: false, chAssign: 1,
		sizes:    []int{256, 256, 256},
		subModes: []string{"fixed1", "lpc2", "verbatim"},
	})
	idx, err := BuildIndex(context.Background(), bytes.NewReader(raw), int64(len(raw)))
	if err != nil {
		t.Fatal(err)
	}

	// 1. 截断文件
	if _, err := BuildIndex(context.Background(), bytes.NewReader(raw[:len(raw)-5]), int64(len(raw)-5)); err == nil {
		t.Fatal("expected error for truncated FLAC")
	}
	// 2. 损坏帧尾 CRC-16
	badCRC16 := bytes.Clone(raw)
	badCRC16[len(badCRC16)-1] ^= 0xFF
	if _, err := BuildIndex(context.Background(), bytes.NewReader(badCRC16), int64(len(badCRC16))); err == nil {
		t.Fatal("expected error for bad CRC-16")
	}
	// 3. 损坏第 2 帧头 CRC-8
	badCRC8 := bytes.Clone(raw)
	f1Off := idx.Frames[1].Offset
	badCRC8[f1Off+4+int64(idx.Frames[1].OrigNumLen)] ^= 0x55
	if _, err := BuildIndex(context.Background(), bytes.NewReader(badCRC8), int64(len(badCRC8))); err == nil {
		t.Fatal("expected error for bad CRC-8")
	}
	// 4. STREAMINFO 总采样数与实际帧不符
	badTotal := bytes.Clone(raw)
	badTotal[8+17] ^= 0x01 // 改动 TotalSamples 最低位
	if _, err := BuildIndex(context.Background(), bytes.NewReader(badTotal), int64(len(badTotal))); err == nil {
		t.Fatal("expected error for wrong STREAMINFO total samples")
	}
	// 5. 末尾多出垃圾字节
	trailing := append(bytes.Clone(raw), 1, 2, 3, 4)
	if _, err := BuildIndex(context.Background(), bytes.NewReader(trailing), int64(len(trailing))); err == nil {
		t.Fatal("expected error for trailing garbage")
	}
}

func TestFLACFrameLimitMatchesUnmarshal(t *testing.T) {
	old := maxIndexFrames
	t.Cleanup(func() { maxIndexFrames = old })

	raw4, _ := synthFLAC(t, synthSpec{
		rate: 44100, channels: 2, bps: 16, variable: false, chAssign: 1,
		sizes:    []int{256, 256, 256, 256},
		subModes: []string{"fixed1", "fixed1", "fixed1", "fixed1"},
	})
	maxIndexFrames = 3
	if _, err := BuildIndex(context.Background(), bytes.NewReader(raw4), int64(len(raw4))); err != ErrTooManyFrames {
		t.Fatalf("expected ErrTooManyFrames, got %v", err)
	}

	maxIndexFrames = 4
	idx, err := BuildIndex(context.Background(), bytes.NewReader(raw4), int64(len(raw4)))
	if err != nil {
		t.Fatalf("BuildIndex at limit: %v", err)
	}
	blob := idx.Marshal()
	maxIndexFrames = 3
	if _, err := UnmarshalIndex(blob); err == nil {
		t.Fatal("UnmarshalIndex should enforce the same maxIndexFrames limit")
	}
}
