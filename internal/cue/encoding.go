package cue

import (
	"bytes"
	"strings"
	"unicode/utf8"

	"golang.org/x/text/encoding/simplifiedchinese"
	"golang.org/x/text/encoding/traditionalchinese"
	"golang.org/x/text/encoding/unicode"
)

func detectUTF16(raw []byte) (unicode.Endianness, bool) {
	if len(raw) < 2 {
		return unicode.LittleEndian, false
	}
	if bytes.HasPrefix(raw, []byte{0xff, 0xfe}) {
		return unicode.LittleEndian, true
	}
	if bytes.HasPrefix(raw, []byte{0xfe, 0xff}) {
		return unicode.BigEndian, true
	}
	if len(raw)%2 != 0 {
		return unicode.LittleEndian, false
	}
	// 无 BOM 的 UTF-16：CUE 含大量 ASCII 关键字，按奇偶字节 0x00 分布判断端序。
	var evenZero, oddZero int
	limit := min(len(raw), 4096)
	for i := 0; i+1 < limit; i += 2 {
		if raw[i] == 0 && raw[i+1] != 0 {
			evenZero++
		} else if raw[i+1] == 0 && raw[i] != 0 {
			oddZero++
		}
	}
	pairs := limit / 2
	if evenZero >= 4 && evenZero > oddZero*4 && evenZero*5 >= pairs {
		return unicode.BigEndian, true
	}
	if oddZero >= 4 && oddZero > evenZero*4 && oddZero*5 >= pairs {
		return unicode.LittleEndian, true
	}
	return unicode.LittleEndian, false
}

func Parse(raw []byte, names []string) []File {
	raw = bytes.TrimPrefix(raw, []byte{0xef, 0xbb, 0xbf})
	if order, ok := detectUTF16(raw); ok {
		b, _ := unicode.UTF16(order, unicode.UseBOM).NewDecoder().Bytes(raw)
		return parse(string(b))
	}
	if utf8.Valid(raw) {
		return parse(string(raw))
	}
	gb, _ := simplifiedchinese.GBK.NewDecoder().Bytes(raw)
	big, _ := traditionalchinese.Big5.NewDecoder().Bytes(raw)
	score := func(b []byte) int {
		n := 0
		for _, f := range parse(string(b)) {
			if Resolve(f.Name, names) != "" {
				n += 1000
			}
		}
		for _, r := range string(b) {
			switch {
			case r == utf8.RuneError || r >= 0xe000 && r <= 0xf8ff:
				n -= 10
			case strings.ContainsRune("的一是在不了有我人你他她这這那愛爱歌曲音乐樂心夢梦年月日风風雨夜天海山水花第专專輯辑时時光無无與与", r):
				n++
			}
		}
		return n
	}
	if score(big) > score(gb) {
		return parse(string(big))
	}
	return parse(string(gb))
}
