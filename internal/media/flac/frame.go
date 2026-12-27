package flac

import (
	"bufio"
	"encoding/binary"
	"errors"
	"io"
	"math/bits"
)

var (
	sampleRateTable = [16]int{
		0, 88200, 176400, 192000,
		8000, 16000, 22050, 24000,
		32000, 44100, 48000, 96000,
		0, 0, 0, 0,
	}
	sampleSizeTable = [8]int{0, 8, 12, 0, 16, 20, 24, 32}
)

type frameHeader struct {
	variable   bool
	blockSize  int
	sampleRate int
	channels   int
	chAssign   int
	bps        int
	number     int64
	numLen     int
	headerLen  int
}

// bitReader 按位读取 FLAC 帧流，同时累加 CRC-8（帧头）与 CRC-16（整帧）。
type bitReader struct {
	r      *bufio.Reader
	pos    int64
	acc    uint64
	nbits  uint8
	crc8   byte
	crc16  uint16
	inHead bool
}

func newBitReader(r io.Reader, start int64) *bitReader {
	br, ok := r.(*bufio.Reader)
	if !ok {
		br = bufio.NewReaderSize(r, 128<<10)
	}
	return &bitReader{r: br, pos: start}
}

func (b *bitReader) readByte() (byte, error) {
	if b.nbits != 0 {
		return 0, ErrInvalid
	}
	c, err := b.r.ReadByte()
	if err != nil {
		return 0, err
	}
	b.pos++
	b.crc16 = crc16Table[byte(b.crc16>>8)^c] ^ (b.crc16 << 8)
	if b.inHead {
		b.crc8 = crc8Table[b.crc8^c]
	}
	return c, nil
}

func (b *bitReader) readRawByte() (byte, error) {
	if b.nbits != 0 {
		return 0, ErrInvalid
	}
	c, err := b.r.ReadByte()
	if err != nil {
		return 0, err
	}
	b.pos++
	return c, nil
}

func (b *bitReader) refill(need uint8) error {
	for b.nbits < need {
		c, err := b.r.ReadByte()
		if err != nil {
			return err
		}
		b.pos++
		b.crc16 = crc16Table[byte(b.crc16>>8)^c] ^ (b.crc16 << 8)
		b.acc = (b.acc << 8) | uint64(c)
		b.nbits += 8
	}
	return nil
}

func (b *bitReader) readBits(n uint8) (uint64, error) {
	if n == 0 {
		return 0, nil
	}
	if n > 56 {
		hi, err := b.readBits(n - 32)
		if err != nil {
			return 0, err
		}
		lo, err := b.readBits(32)
		if err != nil {
			return 0, err
		}
		return (hi << 32) | lo, nil
	}
	if b.nbits < n {
		if err := b.refill(n); err != nil {
			return 0, err
		}
	}
	b.nbits -= n
	v := (b.acc >> b.nbits) & ((uint64(1) << n) - 1)
	return v, nil
}

func (b *bitReader) readSigned(n uint8) (int64, error) {
	u, err := b.readBits(n)
	if err != nil {
		return 0, err
	}
	shift := 64 - n
	return int64(u<<shift) >> shift, nil
}

// readUnary 读取 0 的个数直到遇到第一个 1（含结束的 1）。
func (b *bitReader) readUnary() (uint64, error) {
	var zeros uint64
	for {
		if b.nbits == 0 {
			if err := b.refill(8); err != nil {
				return 0, err
			}
		}
		// 取当前高位对齐的 b.nbits 位。
		rem := b.acc & ((uint64(1) << b.nbits) - 1)
		if rem != 0 {
			lz := uint8(bits.LeadingZeros64(rem)) - (64 - b.nbits)
			zeros += uint64(lz)
			b.nbits -= lz + 1
			return zeros, nil
		}
		zeros += uint64(b.nbits)
		b.nbits = 0
		if zeros > 1<<24 {
			return 0, ErrInvalid
		}
	}
}

func (b *bitReader) alignZero() error {
	if b.nbits == 0 {
		return nil
	}
	rem := b.acc & ((uint64(1) << b.nbits) - 1)
	b.nbits = 0
	if rem != 0 {
		return ErrInvalid
	}
	return nil
}

// parseFrame 解析完整一帧并校验 CRC-8 与 CRC-16。
// decode 为 false 时仅推进比特流（跳过 LPC/FIXED 累加重建与声道还原），用于高速建索引。
func parseFrame(b *bitReader, info StreamInfo, decode bool) (frameHeader, [][]int64, int64, error) {
	startPos := b.pos
	b.crc8, b.crc16, b.inHead, b.nbits, b.acc = 0, 0, true, 0, 0

	var hdr [4]byte
	for i := range 4 {
		c, err := b.readByte()
		if err != nil {
			if i == 0 && errors.Is(err, io.EOF) {
				return frameHeader{}, nil, 0, io.EOF
			}
			return frameHeader{}, nil, 0, ErrInvalid
		}
		hdr[i] = c
	}
	if hdr[0] != 0xFF || hdr[1]&0xFE != 0xF8 || hdr[3]&0x01 != 0 {
		return frameHeader{}, nil, 0, ErrInvalid
	}
	fh := frameHeader{
		variable: hdr[1]&0x01 != 0,
	}
	bsCode := hdr[2] >> 4
	srCode := hdr[2] & 0x0F
	chAssign := int(hdr[3] >> 4)
	ssCode := (hdr[3] >> 1) & 0x07
	if bsCode == 0 || srCode == 15 || chAssign > 10 || ssCode == 3 {
		return frameHeader{}, nil, 0, ErrInvalid
	}
	fh.chAssign = chAssign
	if chAssign < 8 {
		fh.channels = chAssign + 1
	} else {
		fh.channels = 2
	}
	fh.bps = sampleSizeTable[ssCode]
	if fh.bps == 0 {
		fh.bps = info.BitsPerSample
	}
	if fh.channels != info.Channels || fh.bps != info.BitsPerSample {
		return frameHeader{}, nil, 0, ErrInvalid
	}

	// 读取变长帧号或采样号。
	var numBuf [7]byte
	firstNum, err := b.readByte()
	if err != nil {
		return frameHeader{}, nil, 0, ErrInvalid
	}
	numBuf[0] = firstNum
	numLen := 1
	if firstNum >= 0x80 {
		w := 0
		for m := byte(0x80); firstNum&m != 0; m >>= 1 {
			w++
		}
		if w < 2 || w > 7 || (!fh.variable && w > 6) {
			return frameHeader{}, nil, 0, ErrInvalid
		}
		numLen = w
		for i := 1; i < w; i++ {
			c, err := b.readByte()
			if err != nil {
				return frameHeader{}, nil, 0, ErrInvalid
			}
			numBuf[i] = c
		}
	}
	num, gotLen := decodeUTF8Int(numBuf[:numLen])
	if gotLen != numLen {
		return frameHeader{}, nil, 0, ErrInvalid
	}
	fh.number = num
	fh.numLen = numLen

	// 块长
	switch {
	case bsCode == 1:
		fh.blockSize = 192
	case bsCode >= 2 && bsCode <= 5:
		fh.blockSize = 576 << (bsCode - 2)
	case bsCode == 6:
		c, err := b.readByte()
		if err != nil {
			return frameHeader{}, nil, 0, ErrInvalid
		}
		fh.blockSize = int(c) + 1
	case bsCode == 7:
		hi, err := b.readByte()
		if err != nil {
			return frameHeader{}, nil, 0, ErrInvalid
		}
		lo, err := b.readByte()
		if err != nil {
			return frameHeader{}, nil, 0, ErrInvalid
		}
		val := int(hi)<<8 | int(lo)
		if val == 0xFFFF { // RFC 9639 禁止 65536
			return frameHeader{}, nil, 0, ErrInvalid
		}
		fh.blockSize = val + 1
	default:
		fh.blockSize = 256 << (bsCode - 8)
	}
	if fh.blockSize <= 0 || fh.blockSize > 65535 {
		return frameHeader{}, nil, 0, ErrInvalid
	}

	// 采样率
	switch srCode {
	case 0:
		fh.sampleRate = info.SampleRate
	case 12:
		c, err := b.readByte()
		if err != nil {
			return frameHeader{}, nil, 0, ErrInvalid
		}
		fh.sampleRate = int(c) * 1000
	case 13, 14:
		hi, err := b.readByte()
		if err != nil {
			return frameHeader{}, nil, 0, ErrInvalid
		}
		lo, err := b.readByte()
		if err != nil {
			return frameHeader{}, nil, 0, ErrInvalid
		}
		val := int(hi)<<8 | int(lo)
		if srCode == 14 {
			val *= 10
		}
		fh.sampleRate = val
	default:
		fh.sampleRate = sampleRateTable[srCode]
	}
	if fh.sampleRate != info.SampleRate {
		return frameHeader{}, nil, 0, ErrInvalid
	}

	// 帧头 CRC-8：读完校验字节后关闭 inHead，CRC-8 字节本身仍计入整帧 CRC-16。
	wantCRC8 := b.crc8
	b.inHead = false
	gotCRC8, err := b.readByte()
	if err != nil || gotCRC8 != wantCRC8 {
		return frameHeader{}, nil, 0, ErrInvalid
	}
	fh.headerLen = int(b.pos - startPos)

	// 逐声道解析子帧。
	var pcm [][]int64
	if decode {
		pcm = make([][]int64, fh.channels)
		for ch := range fh.channels {
			pcm[ch] = make([]int64, fh.blockSize)
		}
	}
	for ch := range fh.channels {
		sbps := fh.bps
		if (chAssign == 8 && ch == 1) || (chAssign == 9 && ch == 0) || (chAssign == 10 && ch == 1) {
			sbps++
		}
		var out []int64
		if decode {
			out = pcm[ch]
		}
		if err := parseSubframe(b, fh.blockSize, sbps, out); err != nil {
			return frameHeader{}, nil, 0, err
		}
	}

	// 字节对齐并验证整帧 CRC-16。
	if err := b.alignZero(); err != nil {
		return frameHeader{}, nil, 0, err
	}
	gotCRC16 := b.crc16
	hi, err := b.readRawByte()
	if err != nil {
		return frameHeader{}, nil, 0, ErrInvalid
	}
	lo, err := b.readRawByte()
	if err != nil {
		return frameHeader{}, nil, 0, ErrInvalid
	}
	if gotCRC16 != uint16(hi)<<8|uint16(lo) {
		return frameHeader{}, nil, 0, ErrInvalid
	}

	if decode {
		decorrelate(pcm, chAssign)
	}
	return fh, pcm, b.pos - startPos, nil
}

func parseSubframe(b *bitReader, blockSize, bps int, out []int64) error {
	h, err := b.readBits(8)
	if err != nil {
		return ErrInvalid
	}
	if h&0x80 != 0 { // 保留位必须为 0
		return ErrInvalid
	}
	st := byte((h >> 1) & 0x3F)
	wasted := 0
	if h&0x01 != 0 {
		z, err := b.readUnary()
		if err != nil {
			return ErrInvalid
		}
		wasted = int(z) + 1
		if wasted >= bps {
			return ErrInvalid
		}
	}
	sbps := uint8(bps - wasted)

	switch {
	case st == 0: // CONSTANT
		v, err := b.readSigned(sbps)
		if err != nil {
			return ErrInvalid
		}
		if out != nil {
			for i := range blockSize {
				out[i] = v
			}
		}
	case st == 1: // VERBATIM
		for i := range blockSize {
			v, err := b.readSigned(sbps)
			if err != nil {
				return ErrInvalid
			}
			if out != nil {
				out[i] = v
			}
		}
	case st >= 8 && st <= 12: // FIXED
		order := int(st - 8)
		if order > blockSize {
			return ErrInvalid
		}
		for i := range order {
			v, err := b.readSigned(sbps)
			if err != nil {
				return ErrInvalid
			}
			if out != nil {
				out[i] = v
			}
		}
		if err := readResidual(b, blockSize, order, out); err != nil {
			return err
		}
		if out != nil {
			switch order {
			case 1:
				for i := 1; i < blockSize; i++ {
					out[i] += out[i-1]
				}
			case 2:
				for i := 2; i < blockSize; i++ {
					out[i] += 2*out[i-1] - out[i-2]
				}
			case 3:
				for i := 3; i < blockSize; i++ {
					out[i] += 3*out[i-1] - 3*out[i-2] + out[i-3]
				}
			case 4:
				for i := 4; i < blockSize; i++ {
					out[i] += 4*out[i-1] - 6*out[i-2] + 4*out[i-3] - out[i-4]
				}
			}
		}
	case st >= 32: // LPC
		order := int(st - 31)
		if order > blockSize {
			return ErrInvalid
		}
		for i := range order {
			v, err := b.readSigned(sbps)
			if err != nil {
				return ErrInvalid
			}
			if out != nil {
				out[i] = v
			}
		}
		precBits, err := b.readBits(4)
		if err != nil || precBits == 15 {
			return ErrInvalid
		}
		prec := uint8(precBits + 1)
		shift, err := b.readSigned(5)
		if err != nil || shift < 0 {
			return ErrInvalid
		}
		var coeffs [32]int64
		for i := range order {
			c, err := b.readSigned(prec)
			if err != nil {
				return ErrInvalid
			}
			coeffs[i] = c
		}
		if err := readResidual(b, blockSize, order, out); err != nil {
			return err
		}
		if out != nil {
			sh := uint(shift)
			for i := order; i < blockSize; i++ {
				var sum int64
				for j := range order {
					sum += coeffs[j] * out[i-1-j]
				}
				out[i] += sum >> sh
			}
		}
	default:
		return ErrInvalid
	}

	if out != nil && wasted > 0 {
		sh := uint(wasted)
		for i := range blockSize {
			out[i] <<= sh
		}
	}
	return nil
}

func readResidual(b *bitReader, blockSize, order int, out []int64) error {
	method, err := b.readBits(2)
	if err != nil || method > 1 {
		return ErrInvalid
	}
	paramBits := uint8(4)
	escape := uint64(15)
	if method == 1 {
		paramBits = 5
		escape = 31
	}
	partOrder, err := b.readBits(4)
	if err != nil {
		return ErrInvalid
	}
	partitions := 1 << partOrder
	if blockSize%partitions != 0 {
		return ErrInvalid
	}
	partSamples := blockSize / partitions
	if partSamples < order {
		return ErrInvalid
	}
	pos := order
	for p := range partitions {
		count := partSamples
		if p == 0 {
			count -= order
		}
		param, err := b.readBits(paramBits)
		if err != nil {
			return ErrInvalid
		}
		if param == escape {
			rawBits, err := b.readBits(5)
			if err != nil {
				return ErrInvalid
			}
			if rawBits == 0 {
				if out != nil {
					for range count {
						out[pos] = 0
						pos++
					}
				}
				continue
			}
			rb := uint8(rawBits)
			for range count {
				v, err := b.readSigned(rb)
				if err != nil {
					return ErrInvalid
				}
				if out != nil {
					out[pos] = v
					pos++
				}
			}
			continue
		}
		rp := uint8(param)
		for range count {
			q, err := b.readUnary()
			if err != nil {
				return ErrInvalid
			}
			r, err := b.readBits(rp)
			if err != nil {
				return ErrInvalid
			}
			if out != nil {
				u := (q << rp) | r
				if u&1 != 0 {
					out[pos] = -int64(u>>1) - 1
				} else {
					out[pos] = int64(u >> 1)
				}
				pos++
			}
		}
	}
	return nil
}

func decorrelate(pcm [][]int64, chAssign int) {
	switch chAssign {
	case 8: // left / side
		left, side := pcm[0], pcm[1]
		for i := range left {
			side[i] = left[i] - side[i]
		}
	case 9: // side / right
		side, right := pcm[0], pcm[1]
		for i := range right {
			side[i] = side[i] + right[i]
		}
	case 10: // mid / side
		mid, side := pcm[0], pcm[1]
		for i := range mid {
			m := (mid[i] << 1) | (side[i] & 1)
			s := side[i]
			mid[i] = (m + s) >> 1
			side[i] = (m - s) >> 1
		}
	}
}

// bitWriter 按高位优先写入比特流，用于生成 VERBATIM 边界帧。
type bitWriter struct {
	buf   []byte
	acc   uint64
	nbits uint8
}

func (w *bitWriter) writeBits(v uint64, n uint8) {
	if n == 0 {
		return
	}
	mask := uint64(1)<<n - 1
	if n == 64 {
		mask = ^uint64(0)
	}
	w.acc = (w.acc << n) | (v & mask)
	w.nbits += n
	for w.nbits >= 8 {
		w.nbits -= 8
		w.buf = append(w.buf, byte(w.acc>>w.nbits))
	}
}

func (w *bitWriter) flushZero() {
	if w.nbits > 0 {
		w.buf = append(w.buf, byte(w.acc<<(8-w.nbits)))
		w.acc = 0
		w.nbits = 0
	}
}

func blockSizeCode(n int) (code byte, extra []byte) {
	switch n {
	case 192:
		return 1, nil
	case 576:
		return 2, nil
	case 1152:
		return 3, nil
	case 2304:
		return 4, nil
	case 4608:
		return 5, nil
	case 256:
		return 8, nil
	case 512:
		return 9, nil
	case 1024:
		return 10, nil
	case 2048:
		return 11, nil
	case 4096:
		return 12, nil
	case 8192:
		return 13, nil
	case 16384:
		return 14, nil
	case 32768:
		return 15, nil
	}
	if n <= 256 {
		return 6, []byte{byte(n - 1)}
	}
	return 7, []byte{byte((n - 1) >> 8), byte(n - 1)}
}

func sampleRateCode(rate int) (code byte, extra []byte) {
	for i := 1; i <= 11; i++ {
		if sampleRateTable[i] == rate {
			return byte(i), nil
		}
	}
	if rate%1000 == 0 && rate/1000 <= 255 {
		return 12, []byte{byte(rate / 1000)}
	}
	if rate <= 65535 {
		return 13, []byte{byte(rate >> 8), byte(rate)}
	}
	if rate%10 == 0 && rate/10 <= 65535 {
		v := rate / 10
		return 14, []byte{byte(v >> 8), byte(v)}
	}
	return 0, nil
}

func sampleSizeCode(bps int) byte {
	for i := 1; i < len(sampleSizeTable); i++ {
		if sampleSizeTable[i] == bps {
			return byte(i)
		}
	}
	return 0
}

// encodeVerbatimFrame 把边界切片后的整数 PCM 编码为标准可变块长 VERBATIM FLAC 帧（无损未压缩）。
func encodeVerbatimFrame(info StreamInfo, relSample int64, pcm [][]int64) []byte {
	n := len(pcm[0])
	bsCode, bsExtra := blockSizeCode(n)
	srCode, srExtra := sampleRateCode(info.SampleRate)
	ssCode := sampleSizeCode(info.BitsPerSample)
	chAssign := byte(info.Channels - 1)

	header := make([]byte, 0, 16)
	header = append(header, 0xFF, 0xF9, (bsCode<<4)|srCode, (chAssign<<4)|(ssCode<<1))
	header = appendUTF8Int(header, relSample)
	header = append(header, bsExtra...)
	header = append(header, srExtra...)
	header = append(header, crc8(header))

	est := len(header) + info.Channels*(1+(n*info.BitsPerSample+7)/8) + 4
	bw := bitWriter{buf: make([]byte, len(header), est)}
	copy(bw.buf, header)
	bps := uint8(info.BitsPerSample)
	for ch := range info.Channels {
		// 子帧头：0(1位) + VERBATIM=1(6位) + wasted=0(1位) = 0x02
		bw.writeBits(0x02, 8)
		s := pcm[ch]
		for i := range n {
			bw.writeBits(uint64(s[i]), bps)
		}
	}
	bw.flushZero()
	sum := crc16(bw.buf)
	return binary.BigEndian.AppendUint16(bw.buf, sum)
}

// rewriteMiddleFrame 原样保留中间帧压缩子帧，只重写为可变块长策略、新相对采样编号、CRC-8 与 CRC-16。
func rewriteMiddleFrame(raw []byte, relSample int64) ([]byte, error) {
	if len(raw) < 10 || raw[0] != 0xFF || raw[1]&0xFE != 0xF8 {
		return nil, ErrInvalid
	}
	_, origNumLen := decodeUTF8Int(raw[4:])
	if origNumLen == 0 {
		return nil, ErrInvalid
	}
	tail := 0
	switch raw[2] >> 4 {
	case 6:
		tail++
	case 7:
		tail += 2
	}
	switch raw[2] & 0x0F {
	case 12:
		tail++
	case 13, 14:
		tail += 2
	}
	origHeaderLen := 4 + origNumLen + tail + 1
	if origHeaderLen+2 > len(raw) {
		return nil, ErrInvalid
	}
	if crc8(raw[:origHeaderLen-1]) != raw[origHeaderLen-1] {
		return nil, ErrInvalid
	}
	wantCRC16 := binary.BigEndian.Uint16(raw[len(raw)-2:])
	if crc16(raw[:len(raw)-2]) != wantCRC16 {
		return nil, ErrInvalid
	}

	payload := raw[origHeaderLen : len(raw)-2]
	newNumLen := utf8IntLen(relSample)
	newHeaderLen := 4 + newNumLen + tail + 1
	out := make([]byte, 0, newHeaderLen+len(payload)+2)
	out = append(out, raw[0], raw[1]|0x01, raw[2], raw[3])
	out = appendUTF8Int(out, relSample)
	out = append(out, raw[4+origNumLen:origHeaderLen-1]...)
	out = append(out, crc8(out))
	out = append(out, payload...)
	sum := crc16(out)
	return binary.BigEndian.AppendUint16(out, sum), nil
}
