package flac

import (
	"bytes"
	"errors"
	"io"
	"sort"
	"sync"
)

const minLegalBlock = 16

type outFrame struct {
	outOffset int64  // 相对单曲文件字节 0 的偏移
	outLen    int64  // 输出帧字节数
	relSample int64  // 相对单曲开头的采样编号
	samples   int    // 输出帧采样数
	origIdx   int    // >= 0 表示复用的中间原帧下标；-1 表示已重建的边界帧
	built     []byte // 仅边界帧非空
}

// Layout 提供给 WebKit MP4 封装（stream/indexed.go）的现成帧表，无需再扫音频流。
type Layout struct {
	StreamInfo []byte
	AudioStart int64
	Sizes      []int64
	Samples    []int64
}

// Track 表示某首本地 FLAC CUE 单曲的只读随机访问视图。
// 只在打开时解码 1～2 个边界帧，中间帧在 ReadAt 命中时按帧按需从母文件读取并重写帧头与 CRC。
type Track struct {
	r       io.ReaderAt
	idx     *Index
	header  []byte
	info    StreamInfo
	frames  []outFrame
	size    int64
	mu      sync.Mutex
	cachedI int
	cachedB []byte
}

func (t *Track) Size() int64 { return t.size }

// Layout 返回本首单曲的 STREAMINFO、首帧偏移和各输出帧字节长/采样数。
func (t *Track) Layout() Layout {
	sizes := make([]int64, len(t.frames))
	samples := make([]int64, len(t.frames))
	for i, f := range t.frames {
		sizes[i] = f.outLen
		samples[i] = int64(f.samples)
	}
	info := t.info
	info.MD5 = [16]byte{}
	if info.MinBlockSize < minLegalBlock {
		info.MinBlockSize = minLegalBlock
	}
	if info.MaxBlockSize < info.MinBlockSize {
		info.MaxBlockSize = info.MinBlockSize
	}
	return Layout{
		StreamInfo: info.marshal(),
		AudioStart: int64(len(t.header)),
		Sizes:      sizes,
		Samples:    samples,
	}
}

func (idx *Index) frameAtSample(sample int64) int {
	if len(idx.starts) != len(idx.Frames)+1 {
		idx.buildStarts()
	}
	// 找最后一个 starts[i] <= sample 的帧。
	i := sort.Search(len(idx.Frames), func(k int) bool { return idx.starts[k+1] > sample })
	if i >= len(idx.Frames) {
		return len(idx.Frames) - 1
	}
	return i
}

func decodeOrigFrame(r io.ReaderAt, info StreamInfo, f Frame) ([][]int64, error) {
	raw := make([]byte, f.Length)
	if _, err := r.ReadAt(raw, f.Offset); err != nil {
		return nil, err
	}
	br := newBitReader(bytes.NewReader(raw), f.Offset)
	fh, pcm, n, err := parseFrame(br, info, true)
	if err != nil || n != int64(f.Length) || fh.blockSize != int(f.Samples) {
		return nil, ErrInvalid
	}
	return pcm, nil
}

// decodeSlice 解码 [fromIdx, toIdx) 范围内的原始帧并裁出绝对采样区间 [cutStart, cutEnd)。
func decodeSlice(r io.ReaderAt, idx *Index, fromIdx, toIdx int, cutStart, cutEnd int64) ([][]int64, error) {
	total := int(cutEnd - cutStart)
	out := make([][]int64, idx.Info.Channels)
	for ch := range idx.Info.Channels {
		out[ch] = make([]int64, 0, total)
	}
	for i := fromIdx; i < toIdx; i++ {
		f := idx.Frames[i]
		fStart := idx.FrameStart(i)
		fEnd := fStart + int64(f.Samples)
		pcm, err := decodeOrigFrame(r, idx.Info, f)
		if err != nil {
			return nil, err
		}
		lo := max(int64(0), cutStart-fStart)
		hi := min(int64(f.Samples), cutEnd-fStart)
		if lo < hi {
			for ch := range idx.Info.Channels {
				out[ch] = append(out[ch], pcm[ch][lo:hi]...)
			}
		}
		_ = fEnd
	}
	if len(out[0]) != total {
		return nil, ErrInvalid
	}
	return out, nil
}

func appendVerbatimFrames(dst []outFrame, info StreamInfo, relSample int64, pcm [][]int64) ([]outFrame, int64) {
	total := len(pcm[0])
	if total == 0 {
		return dst, relSample
	}
	// 单帧上限 65535 采样；若两个大帧合并后超过上限，平分为两帧（均 >= 16 且 <= 65535）。
	if total <= 65535 {
		b := encodeVerbatimFrame(info, relSample, pcm)
		return append(dst, outFrame{outLen: int64(len(b)), relSample: relSample, samples: total, origIdx: -1, built: b}), relSample + int64(total)
	}
	half := total / 2
	left := make([][]int64, info.Channels)
	right := make([][]int64, info.Channels)
	for ch := range info.Channels {
		left[ch] = pcm[ch][:half]
		right[ch] = pcm[ch][half:]
	}
	b1 := encodeVerbatimFrame(info, relSample, left)
	dst = append(dst, outFrame{outLen: int64(len(b1)), relSample: relSample, samples: half, origIdx: -1, built: b1})
	relSample += int64(half)
	b2 := encodeVerbatimFrame(info, relSample, right)
	dst = append(dst, outFrame{outLen: int64(len(b2)), relSample: relSample, samples: total - half, origIdx: -1, built: b2})
	return dst, relSample + int64(total-half)
}

// OpenTrack 根据母文件帧索引构造 [start, end) 采样区间的单曲视图。
// 仅读取并解码切点所在的 1～2 个边界帧，不读取中间帧。
func OpenTrack(r io.ReaderAt, idx *Index, start, end int64, tags Tags) (*Track, error) {
	if idx == nil || len(idx.Frames) == 0 || start < 0 || end <= start || end > idx.TotalSamples {
		return nil, errors.New("FLAC 分轨区间无效")
	}
	firstIdx := idx.frameAtSample(start)
	lastIdx := idx.frameAtSample(end - 1)

	firstStart := idx.FrameStart(firstIdx)
	firstEnd := firstStart + int64(idx.Frames[firstIdx].Samples)
	lastStart := idx.FrameStart(lastIdx)
	lastEnd := lastStart + int64(idx.Frames[lastIdx].Samples)

	// 划分三段：lead [firstIdx, leadEnd)、mid [leadEnd, tailStart)、tail [tailStart, lastIdx+1)。
	leadEnd := firstIdx
	if firstIdx == lastIdx {
		// 首尾落在同一帧：若未完整覆盖该帧则只解码一次。
		if start > firstStart || end < lastEnd {
			leadEnd = lastIdx + 1
		}
	} else if start > firstStart {
		leadEnd = firstIdx + 1
		if firstEnd-start < minLegalBlock {
			leadEnd = firstIdx + 2
		}
	} else if int(idx.Frames[firstIdx].Samples) < minLegalBlock {
		leadEnd = firstIdx + 2
	}

	tailStart := lastIdx + 1
	if leadEnd <= lastIdx {
		if end < lastEnd || int(idx.Frames[lastIdx].Samples) < minLegalBlock {
			tailStart = lastIdx
			if end-lastStart < minLegalBlock {
				if tailStart > leadEnd {
					tailStart = lastIdx - 1
				} else {
					// 与 lead 相接且尾段过短：并入 lead 统一输出，避免极短尾帧。
					leadEnd = lastIdx + 1
					tailStart = lastIdx + 1
				}
			}
		}
	}

	midCount := max(0, tailStart-leadEnd)
	frames := make([]outFrame, 0, midCount+4)
	var relSample int64

	// 1. 首部边界帧（需要时解码重建）。
	if leadEnd > firstIdx {
		cutEnd := min(end, idx.FrameStart(leadEnd-1)+int64(idx.Frames[leadEnd-1].Samples))
		pcm, err := decodeSlice(r, idx, firstIdx, leadEnd, start, cutEnd)
		if err != nil {
			return nil, err
		}
		frames, relSample = appendVerbatimFrames(frames, idx.Info, relSample, pcm)
	}

	// 2. 中间完整帧：不读磁盘，直接由原帧长与新采样号编码长度算出精确输出字节数。
	for i := leadEnd; i < tailStart; i++ {
		f := idx.Frames[i]
		outLen := int64(f.Length) - int64(f.OrigNumLen) + int64(utf8IntLen(relSample))
		frames = append(frames, outFrame{
			outLen:    outLen,
			relSample: relSample,
			samples:   int(f.Samples),
			origIdx:   i,
		})
		relSample += int64(f.Samples)
	}

	// 3. 尾部边界帧（需要时解码重建）。
	if tailStart <= lastIdx {
		cutStart := max(start, idx.FrameStart(tailStart))
		pcm, err := decodeSlice(r, idx, tailStart, lastIdx+1, cutStart, end)
		if err != nil {
			return nil, err
		}
		frames, relSample = appendVerbatimFrames(frames, idx.Info, relSample, pcm)
	}

	if relSample != end-start || len(frames) == 0 {
		return nil, ErrInvalid
	}

	// 汇总 STREAMINFO 范围与相对音频起点的 SEEKTABLE。
	info := idx.Info
	info.TotalSamples = end - start
	info.MinBlockSize = frames[0].samples
	info.MaxBlockSize = frames[0].samples
	info.MinFrameSize = int(frames[0].outLen)
	info.MaxFrameSize = int(frames[0].outLen)

	var audioRel int64
	for i := range frames {
		f := &frames[i]
		if f.samples < info.MinBlockSize {
			info.MinBlockSize = f.samples
		}
		if f.samples > info.MaxBlockSize {
			info.MaxBlockSize = f.samples
		}
		if int(f.outLen) < info.MinFrameSize {
			info.MinFrameSize = int(f.outLen)
		}
		if int(f.outLen) > info.MaxFrameSize {
			info.MaxFrameSize = int(f.outLen)
		}
		audioRel += f.outLen
	}

	// 最多挑 64 个均匀间隔的 seekpoint，供播放器快速跳转。
	const maxSeeks = 64
	step := max(1, len(frames)/maxSeeks)
	seeks := make([]seekPoint, 0, min(len(frames), maxSeeks+1))
	var relByte int64
	for i, f := range frames {
		if i%step == 0 {
			seeks = append(seeks, seekPoint{
				sample:  uint64(f.relSample),
				offset:  uint64(relByte),
				samples: uint16(f.samples),
			})
		}
		relByte += f.outLen
	}

	header := buildHeader(info, seeks, tags)
	off := int64(len(header))
	for i := range frames {
		frames[i].outOffset = off
		off += frames[i].outLen
	}

	return &Track{
		r:       r,
		idx:     idx,
		header:  header,
		info:    info,
		frames:  frames,
		size:    off,
		cachedI: -1,
	}, nil
}

func (t *Track) frameBytes(i int) ([]byte, error) {
	f := t.frames[i]
	if f.origIdx < 0 {
		return f.built, nil
	}
	t.mu.Lock()
	if t.cachedI == i && t.cachedB != nil {
		b := t.cachedB
		t.mu.Unlock()
		return b, nil
	}
	t.mu.Unlock()

	orig := t.idx.Frames[f.origIdx]
	raw := make([]byte, orig.Length)
	if _, err := t.r.ReadAt(raw, orig.Offset); err != nil {
		return nil, err
	}
	rewritten, err := rewriteMiddleFrame(raw, f.relSample)
	if err != nil {
		return nil, err
	}
	if int64(len(rewritten)) != f.outLen {
		return nil, ErrInvalid
	}
	t.mu.Lock()
	t.cachedI = i
	t.cachedB = rewritten
	t.mu.Unlock()
	return rewritten, nil
}

// ReadAt 实现 io.ReaderAt，支持任意位置 Range 请求与二分定位帧。
func (t *Track) ReadAt(p []byte, off int64) (int, error) {
	if off < 0 {
		return 0, errors.New("negative offset")
	}
	if off >= t.size {
		return 0, io.EOF
	}
	written := 0
	for len(p) > 0 && off < t.size {
		if off < int64(len(t.header)) {
			n := copy(p, t.header[off:])
			p = p[n:]
			off += int64(n)
			written += n
			continue
		}
		// 二分查找包含 off 的输出帧。
		i := sort.Search(len(t.frames), func(k int) bool {
			return t.frames[k].outOffset+t.frames[k].outLen > off
		})
		if i >= len(t.frames) {
			break
		}
		fb, err := t.frameBytes(i)
		if err != nil {
			return written, err
		}
		localOff := off - t.frames[i].outOffset
		n := copy(p, fb[localOff:])
		p = p[n:]
		off += int64(n)
		written += n
	}
	if len(p) > 0 {
		return written, io.EOF
	}
	return written, nil
}

// DecodeAll 将完整的 FLAC 字节流解码回逐声道整数 PCM（用于无损一致性测试验证）。
func DecodeAll(r io.ReaderAt, size int64) (StreamInfo, [][]int64, error) {
	info, audioStart, err := ReadInfo(r, size)
	if err != nil {
		return StreamInfo{}, nil, err
	}
	sr := io.NewSectionReader(r, audioStart, size-audioStart)
	br := newBitReader(sr, audioStart)
	out := make([][]int64, info.Channels)
	var total int64
	for {
		fh, pcm, _, err := parseFrame(br, info, true)
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return StreamInfo{}, nil, err
		}
		for ch := range info.Channels {
			out[ch] = append(out[ch], pcm[ch]...)
		}
		total += int64(fh.blockSize)
	}
	if br.pos != size || (info.TotalSamples > 0 && info.TotalSamples != total) {
		return StreamInfo{}, nil, ErrInvalid
	}
	info.TotalSamples = total
	return info, out, nil
}
