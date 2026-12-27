// Package flac 提供纯 Go 的 FLAC 帧索引、元数据重封与采样级无损切轨能力，不依赖第三方库。
package flac

var (
	crc8Table  [256]byte
	crc16Table [256]uint16
)

func init() {
	// FLAC CRC-8 多项式：x^8 + x^2 + x^1 + x^0 (0x07)
	for i := range 256 {
		c := byte(i)
		for range 8 {
			if c&0x80 != 0 {
				c = (c << 1) ^ 0x07
			} else {
				c <<= 1
			}
		}
		crc8Table[i] = c
	}
	// FLAC CRC-16 多项式：x^16 + x^15 + x^2 + x^0 (0x8005)
	for i := range 256 {
		c := uint16(i) << 8
		for range 8 {
			if c&0x8000 != 0 {
				c = (c << 1) ^ 0x8005
			} else {
				c <<= 1
			}
		}
		crc16Table[i] = c
	}
}

func crc8(b []byte) byte {
	var c byte
	for _, x := range b {
		c = crc8Table[c^x]
	}
	return c
}

func updateCRC16(c uint16, b []byte) uint16 {
	for _, x := range b {
		c = crc16Table[byte(c>>8)^x] ^ (c << 8)
	}
	return c
}

func crc16(b []byte) uint16 {
	return updateCRC16(0, b)
}

// utf8IntLen 返回 FLAC 帧头变长整数（最多 36 位采样编号）所需的编码字节数。
func utf8IntLen(v int64) int {
	switch {
	case v < 0x80:
		return 1
	case v < 0x800:
		return 2
	case v < 0x10000:
		return 3
	case v < 0x200000:
		return 4
	case v < 0x4000000:
		return 5
	case v < 0x80000000:
		return 6
	default:
		return 7
	}
}

// appendUTF8Int 按 RFC 9639 变长规则编码帧号（31 位）或采样号（36 位）。
func appendUTF8Int(dst []byte, v int64) []byte {
	switch {
	case v < 0x80:
		return append(dst, byte(v))
	case v < 0x800:
		return append(dst, byte(0xC0|(v>>6)), byte(0x80|(v&0x3F)))
	case v < 0x10000:
		return append(dst, byte(0xE0|(v>>12)), byte(0x80|((v>>6)&0x3F)), byte(0x80|(v&0x3F)))
	case v < 0x200000:
		return append(dst, byte(0xF0|(v>>18)), byte(0x80|((v>>12)&0x3F)), byte(0x80|((v>>6)&0x3F)), byte(0x80|(v&0x3F)))
	case v < 0x4000000:
		return append(dst, byte(0xF8|(v>>24)), byte(0x80|((v>>18)&0x3F)), byte(0x80|((v>>12)&0x3F)), byte(0x80|((v>>6)&0x3F)), byte(0x80|(v&0x3F)))
	case v < 0x80000000:
		return append(dst, byte(0xFC|(v>>30)), byte(0x80|((v>>24)&0x3F)), byte(0x80|((v>>18)&0x3F)), byte(0x80|((v>>12)&0x3F)), byte(0x80|((v>>6)&0x3F)), byte(0x80|(v&0x3F)))
	default:
		return append(dst, 0xFE, byte(0x80|((v>>30)&0x3F)), byte(0x80|((v>>24)&0x3F)), byte(0x80|((v>>18)&0x3F)), byte(0x80|((v>>12)&0x3F)), byte(0x80|((v>>6)&0x3F)), byte(0x80|(v&0x3F)))
	}
}

// decodeUTF8Int 从切片头部解出 FLAC 变长编号，返回数值和字节数；失败返回 (0, 0)。
func decodeUTF8Int(b []byte) (int64, int) {
	if len(b) == 0 {
		return 0, 0
	}
	c := b[0]
	if c < 0x80 {
		return int64(c), 1
	}
	w := 0
	for m := byte(0x80); c&m != 0; m >>= 1 {
		w++
	}
	if w < 2 || w > 7 || len(b) < w {
		return 0, 0
	}
	n := int64(c & (0x7F >> w))
	for k := 1; k < w; k++ {
		if b[k]&0xC0 != 0x80 {
			return 0, 0
		}
		n = (n << 6) | int64(b[k]&0x3F)
	}
	return n, w
}
