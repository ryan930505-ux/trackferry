package flac

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
)

const indexMagic = "TFFI\x01"

// maxIndexFrames 统一约束建表与反序列化的帧数上限（约 25 小时 CD 或 6 小时 192kHz 整轨），
// 防止异常文件在扫描时放行、重启后反序列化失败或耗尽内存。
var maxIndexFrames = 1_000_000

// ErrTooManyFrames 表示 FLAC 帧数超过索引上限，不拆轨并保留整轨。
var ErrTooManyFrames = errors.New("FLAC 帧数过多")

// Frame 记录原 FLAC 文件中单帧的位置、长度、采样数和原编号字节数。
type Frame struct {
	Offset     int64
	Length     uint32
	Samples    uint16
	OrigNumLen uint8
}

// Index 是整张母文件共用的一份帧索引，持久化到 cue_assets.frames。
type Index struct {
	Info         StreamInfo
	AudioStart   int64
	TotalSamples int64
	Frames       []Frame
	// starts[i] 是第 i 帧的起始采样，长度为 len(Frames)+1，starts[len(Frames)] == TotalSamples。
	starts []int64
}

func (idx *Index) buildStarts() {
	starts := make([]int64, len(idx.Frames)+1)
	var cur int64
	for i, f := range idx.Frames {
		starts[i] = cur
		cur += int64(f.Samples)
	}
	starts[len(idx.Frames)] = cur
	idx.starts = starts
}

// FrameStart 返回第 i 帧在整张母文件里的起始采样编号。
func (idx *Index) FrameStart(i int) int64 {
	if len(idx.starts) != len(idx.Frames)+1 {
		idx.buildStarts()
	}
	return idx.starts[i]
}

// BuildIndex 顺序扫描完整 FLAC 音频流，校验每帧 CRC-8/CRC-16、编号连续性与总采样数。
// 全程流式读取，不把整张专辑放进内存。
func BuildIndex(ctx context.Context, r io.ReaderAt, size int64) (*Index, error) {
	info, audioStart, err := ReadInfo(r, size)
	if err != nil {
		return nil, err
	}
	if audioStart >= size {
		return nil, ErrInvalid
	}
	sr := io.NewSectionReader(r, audioStart, size-audioStart)
	br := newBitReader(sr, audioStart)

	var frames []Frame
	var totalSamples int64
	var strategyKnown bool
	var variable bool
	var fixedBlock int

	for {
		if len(frames)&255 == 0 {
			if err := ctx.Err(); err != nil {
				return nil, err
			}
		}
		frameOff := br.pos
		fh, _, frameLen, err := parseFrame(br, info, false)
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return nil, err
		}
		if frameLen <= 0 || frameLen > 16<<20 {
			return nil, ErrInvalid
		}
		if !strategyKnown {
			strategyKnown = true
			variable = fh.variable
			if !variable {
				fixedBlock = fh.blockSize
				if fixedBlock > info.MaxBlockSize {
					return nil, ErrInvalid
				}
			}
		} else if fh.variable != variable {
			// RFC 9639 不允许在同一流中混用固定与可变块长策略。
			return nil, ErrInvalid
		}
		if variable {
			if fh.number != totalSamples {
				return nil, ErrInvalid
			}
		} else {
			if fh.number != int64(len(frames)) {
				return nil, ErrInvalid
			}
			// 固定块长流中，除最后一帧外，每帧块长必须与首帧一致。
			if len(frames) > 0 && int(frames[len(frames)-1].Samples) != fixedBlock {
				return nil, ErrInvalid
			}
			if fh.blockSize > fixedBlock {
				return nil, ErrInvalid
			}
		}
		if len(frames) >= maxIndexFrames {
			return nil, ErrTooManyFrames
		}
		frames = append(frames, Frame{
			Offset:     frameOff,
			Length:     uint32(frameLen),
			Samples:    uint16(fh.blockSize),
			OrigNumLen: uint8(fh.numLen),
		})
		totalSamples += int64(fh.blockSize)
	}
	if len(frames) == 0 || totalSamples <= 0 {
		return nil, errors.New("FLAC 没有有效音频帧")
	}
	if br.pos != size {
		return nil, errors.New("FLAC 文件末尾存在未识别数据或已截断")
	}
	if info.TotalSamples > 0 && info.TotalSamples != totalSamples {
		return nil, errors.New("FLAC 实际采样数与文件头不一致")
	}
	idx := &Index{
		Info:         info,
		AudioStart:   audioStart,
		TotalSamples: totalSamples,
		Frames:       frames,
	}
	idx.buildStarts()
	return idx, nil
}

// Fingerprint 生成跨改名和改标签稳定的母文件音频指纹。
// 优先使用非零 STREAMINFO MD5，缺失 MD5 时回退到音频规格与首中尾帧内容摘要。
func (idx *Index) Fingerprint(r io.ReaderAt) (string, error) {
	h := sha256.New()
	if idx.Info.HasMD5() {
		fmt.Fprintf(h, "flac-md5/%d/%d/%d/%d/%x", idx.Info.SampleRate, idx.Info.Channels, idx.Info.BitsPerSample, idx.TotalSamples, idx.Info.MD5)
		return fmt.Sprintf("%x", h.Sum(nil)), nil
	}
	fmt.Fprintf(h, "flac-frames/%d/%d/%d/%d/%d", idx.Info.SampleRate, idx.Info.Channels, idx.Info.BitsPerSample, idx.TotalSamples, len(idx.Frames))
	sampleIdxs := []int{0, len(idx.Frames) / 2, len(idx.Frames) - 1}
	for _, i := range sampleIdxs {
		f := idx.Frames[i]
		n := min(int64(f.Length), 32768)
		if _, err := io.CopyN(h, io.NewSectionReader(r, f.Offset, n), n); err != nil {
			return "", err
		}
	}
	return fmt.Sprintf("%x", h.Sum(nil)), nil
}

// Marshal 将帧索引编码为紧凑二进制格式（约 3 字节/帧）。
func (idx *Index) Marshal() []byte {
	out := make([]byte, 0, len(indexMagic)+34+32+len(idx.Frames)*4)
	out = append(out, indexMagic...)
	out = append(out, idx.Info.marshal()...)
	out = binary.AppendUvarint(out, uint64(idx.AudioStart))
	out = binary.AppendUvarint(out, uint64(idx.TotalSamples))
	out = binary.AppendUvarint(out, uint64(len(idx.Frames)))
	var prevSamples uint16
	for _, f := range idx.Frames {
		same := f.Samples == prevSamples
		meta := f.OrigNumLen & 0x07
		if same {
			meta |= 0x08
		}
		out = append(out, meta)
		out = binary.AppendUvarint(out, uint64(f.Length))
		if !same {
			out = binary.AppendUvarint(out, uint64(f.Samples))
			prevSamples = f.Samples
		}
	}
	return out
}

// UnmarshalIndex 反序列化 cue_assets.frames 中保存的帧索引。
func UnmarshalIndex(raw []byte) (*Index, error) {
	if len(raw) < len(indexMagic)+34 || !bytes.Equal(raw[:len(indexMagic)], []byte(indexMagic)) {
		return nil, ErrInvalid
	}
	p := raw[len(indexMagic):]
	info, err := parseStreamInfo(p[:34])
	if err != nil {
		return nil, err
	}
	p = p[34:]
	readVar := func() (uint64, bool) {
		v, n := binary.Uvarint(p)
		if n <= 0 {
			return 0, false
		}
		p = p[n:]
		return v, true
	}
	audioStart, ok1 := readVar()
	totalSamples, ok2 := readVar()
	count, ok3 := readVar()
	if !ok1 || !ok2 || !ok3 || count == 0 || count > uint64(maxIndexFrames) {
		return nil, ErrInvalid
	}
	frames := make([]Frame, count)
	off := int64(audioStart)
	var sumSamples int64
	var prevSamples uint16
	for i := range int(count) {
		if len(p) == 0 {
			return nil, ErrInvalid
		}
		meta := p[0]
		p = p[1:]
		origNumLen := meta & 0x07
		if origNumLen < 1 || origNumLen > 7 {
			return nil, ErrInvalid
		}
		length, ok := readVar()
		if !ok || length == 0 || length > 16<<20 {
			return nil, ErrInvalid
		}
		samples := prevSamples
		if meta&0x08 == 0 {
			sv, ok := readVar()
			if !ok || sv == 0 || sv > 65535 {
				return nil, ErrInvalid
			}
			samples = uint16(sv)
			prevSamples = samples
		}
		if samples == 0 {
			return nil, ErrInvalid
		}
		frames[i] = Frame{
			Offset:     off,
			Length:     uint32(length),
			Samples:    samples,
			OrigNumLen: origNumLen,
		}
		off += int64(length)
		sumSamples += int64(samples)
	}
	if len(p) != 0 || sumSamples != int64(totalSamples) {
		return nil, ErrInvalid
	}
	idx := &Index{
		Info:         info,
		AudioStart:   int64(audioStart),
		TotalSamples: int64(totalSamples),
		Frames:       frames,
	}
	idx.buildStarts()
	return idx, nil
}
