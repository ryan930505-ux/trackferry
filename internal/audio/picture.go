package audio

import (
	"bytes"
	"encoding/binary"
	"errors"
	"io"
	"net/http"
	"os"
	"strings"
	"unicode/utf8"
)

// ErrNoPicture means the file carries no cover of its own.
var ErrNoPicture = errors.New("no embedded picture")

// maxPicture bounds an embedded cover; anything larger is not served.
const maxPicture = 8 << 20

// Picture returns the cover embedded in an audio file: the front cover when it is marked,
// otherwise the first picture. ext is lower case with the dot.
func Picture(p, ext string) (mime string, data []byte, err error) {
	f, err := os.Open(p)
	if err != nil {
		return "", nil, err
	}
	defer f.Close()
	fi, err := f.Stat()
	if err != nil {
		return "", nil, err
	}
	switch ext {
	case ".flac":
		data, err = flacPicture(f)
	case ".mp3":
		data, err = mp3Picture(f)
	case ".m4a":
		data, err = mp4Picture(f, fi.Size())
	default:
		err = ErrNoPicture
	}
	if err != nil {
		return "", nil, err
	}
	mime = http.DetectContentType(data)
	switch mime {
	case "image/jpeg", "image/png", "image/webp", "image/gif":
		return mime, data, nil
	}
	return "", nil, ErrNoPicture
}

func flacPicture(f io.ReadSeeker) ([]byte, error) {
	var head [10]byte
	if _, err := io.ReadFull(f, head[:]); err != nil {
		return nil, ErrNoPicture
	}
	start := int64(0)
	if string(head[:3]) == "ID3" {
		start = 10 + int64(syncsafe(head[6:10]))
	}
	if _, err := f.Seek(start, io.SeekStart); err != nil {
		return nil, err
	}
	var magic [4]byte
	if _, err := io.ReadFull(f, magic[:]); err != nil || string(magic[:]) != "fLaC" {
		return nil, ErrNoPicture
	}
	var first []byte
	for range 64 {
		var h [4]byte
		if _, err := io.ReadFull(f, h[:]); err != nil {
			break
		}
		n := int64(h[1])<<16 | int64(h[2])<<8 | int64(h[3])
		if h[0]&0x7f == 6 && n <= maxPicture+4096 {
			b := make([]byte, n)
			if _, err := io.ReadFull(f, b); err != nil {
				break
			}
			if kind, data, ok := flacBlock(b); ok {
				if kind == 3 {
					return data, nil
				}
				if first == nil {
					first = data
				}
			}
		} else if _, err := f.Seek(n, io.SeekCurrent); err != nil {
			break
		}
		if h[0]&0x80 != 0 {
			break
		}
	}
	if first == nil {
		return nil, ErrNoPicture
	}
	return first, nil
}

// flacBlock reads a METADATA_BLOCK_PICTURE (also what Vorbis comments carry).
func flacBlock(b []byte) (kind uint32, data []byte, ok bool) {
	be := binary.BigEndian
	take := func(n int) []byte {
		if n < 0 || n > len(b) {
			return nil
		}
		v := b[:n]
		b = b[n:]
		return v
	}
	u := func() (uint32, bool) {
		v := take(4)
		if v == nil {
			return 0, false
		}
		return be.Uint32(v), true
	}
	kind, ok1 := u()
	ml, ok2 := u()
	if !ok1 || !ok2 || take(int(ml)) == nil {
		return 0, nil, false
	}
	dl, ok3 := u()
	if !ok3 || take(int(dl)) == nil || take(16) == nil {
		return 0, nil, false
	}
	n, ok4 := u()
	if !ok4 || n == 0 || int(n) > len(b) {
		return 0, nil, false
	}
	return kind, b[:n], true
}

func mp3Picture(f io.ReadSeeker) ([]byte, error) {
	var head [10]byte
	if _, err := io.ReadFull(f, head[:]); err != nil || string(head[:3]) != "ID3" {
		return nil, ErrNoPicture
	}
	n := syncsafe(head[6:10])
	b := make([]byte, min(n, maxTag))
	k, _ := io.ReadFull(f, b)
	ver := head[3]
	var first []byte
	id3frames(ver, head[5], b[:k], func(id string, body []byte) bool {
		if id != "APIC" && id != "PIC" || len(body) < 4 {
			return true
		}
		enc := body[0]
		rest := body[1:]
		if id == "PIC" {
			rest = rest[3:] // three-letter image format
		} else {
			i := bytes.IndexByte(rest, 0)
			if i < 0 {
				return true
			}
			rest = rest[i+1:]
		}
		if len(rest) < 1 {
			return true
		}
		kind := rest[0]
		rest = rest[1:]
		// The description ends with one zero byte, or two for UTF-16.
		if enc == 1 || enc == 2 {
			i := 0
			for ; i+1 < len(rest); i += 2 {
				if rest[i] == 0 && rest[i+1] == 0 {
					break
				}
			}
			if i+2 > len(rest) {
				return true
			}
			rest = rest[i+2:]
		} else {
			i := bytes.IndexByte(rest, 0)
			if i < 0 {
				return true
			}
			rest = rest[i+1:]
		}
		if len(rest) == 0 {
			return true
		}
		if kind == 3 {
			first = rest
			return false
		}
		if first == nil {
			first = rest
		}
		return true
	})
	if first == nil {
		return nil, ErrNoPicture
	}
	return first, nil
}

func mp4Picture(f io.ReadSeeker, size int64) ([]byte, error) {
	var out []byte
	var walk func(off, n int64, depth int) error
	walk = func(off, n int64, depth int) error {
		if depth > 6 {
			return nil
		}
		return mp4Boxes(f, off, n, func(kind string, off, n int64) error {
			switch kind {
			case "moov", "udta", "ilst":
				return walk(off, n, depth+1)
			case "meta":
				if n < 4 {
					return nil
				}
				return walk(off+4, n-4, depth+1)
			case "covr":
				return mp4Boxes(f, off, n, func(kind string, off, n int64) error {
					if kind != "data" || out != nil || n <= 8 {
						return nil
					}
					b, err := readAt(f, off, n, maxPicture+8)
					if err != nil {
						return nil
					}
					out = b[8:]
					return nil
				})
			}
			return nil
		})
	}
	if err := walk(0, size, 0); err != nil && out == nil {
		return nil, ErrNoPicture
	}
	if out == nil {
		return nil, ErrNoPicture
	}
	return out, nil
}

// Lyrics returns lyrics stored in an audio file's tags (ID3, Vorbis comments, MP4 ©lyr),
// or "" when there are none.
func Lyrics(p, ext string) (string, error) {
	f, err := os.Open(p)
	if err != nil {
		return "", err
	}
	defer f.Close()
	fi, err := f.Stat()
	if err != nil {
		return "", err
	}
	return ReadLyrics(f, ext, fi.Size())
}

// ReadLyrics reads embedded lyrics from a local file or a seekable view of a remote song.
// The reader starts at the beginning of the file.
func ReadLyrics(f io.ReadSeeker, ext string, size int64) (string, error) {
	switch ext {
	case ".mp3", ".aac":
		return mp3Lyrics(f, true), nil
	case ".wav":
		return wavLyrics(f, size), nil
	case ".ogg", ".opus", ".oga":
		return oggLyrics(f), nil
	case ".flac":
		var head [10]byte
		if _, err := io.ReadFull(f, head[:]); err != nil {
			return "", nil
		}
		if _, err := f.Seek(ID3Size(head[:]), io.SeekStart); err != nil {
			return "", err
		}
		var magic [4]byte
		if _, err := io.ReadFull(f, magic[:]); err != nil || string(magic[:]) != "fLaC" {
			return "", nil
		}
		for range 64 {
			var h [4]byte
			if _, err := io.ReadFull(f, h[:]); err != nil {
				break
			}
			n := int64(h[1])<<16 | int64(h[2])<<8 | int64(h[3])
			if h[0]&0x7f == 4 && n <= maxTag {
				b := make([]byte, n)
				if _, err := io.ReadFull(f, b); err != nil {
					break
				}
				return vorbisLyrics(b), nil
			} else if _, err := f.Seek(n, io.SeekCurrent); err != nil {
				break
			}
			if h[0]&0x80 != 0 {
				break
			}
		}
		return "", nil
	case ".m4a":
		var best lyricPick
		var walk func(off, n int64, depth int) error
		walk = func(off, n int64, depth int) error {
			if depth > 6 {
				return nil
			}
			return mp4Boxes(f, off, n, func(kind string, off, n int64) error {
				switch kind {
				case "moov", "udta", "ilst":
					return walk(off, n, depth+1)
				case "meta":
					if n >= 4 {
						return walk(off+4, n-4, depth+1)
					}
				case "\xa9lyr":
					if b, err := readAt(f, off, n, 512<<10); err == nil && len(b) > 16 && string(b[4:8]) == "data" {
						best.add(string(b[16:]), 1)
					}
				}
				return nil
			})
		}
		walk(0, size, 0)
		return best.text, nil
	}
	return "", nil
}

// ID3 块可能排在 data 后面。按 RIFF 块长度跳转，远程文件也不用读完整段音频。
func wavLyrics(f io.ReadSeeker, size int64) string {
	var h [12]byte
	if _, err := io.ReadFull(f, h[:]); err != nil || string(h[:4]) != "RIFF" || string(h[8:]) != "WAVE" {
		return ""
	}
	end := min(size, 8+int64(binary.LittleEndian.Uint32(h[4:8])))
	for off, chunks := int64(12), 0; off+8 <= end && chunks < 1024; chunks++ {
		if _, err := f.Seek(off, io.SeekStart); err != nil {
			return ""
		}
		if _, err := io.ReadFull(f, h[:8]); err != nil {
			return ""
		}
		n := int64(binary.LittleEndian.Uint32(h[4:8]))
		if n > end-off-8 {
			return ""
		}
		if bytes.EqualFold(h[:4], []byte("id3 ")) {
			return mp3Lyrics(io.LimitReader(f, n), true)
		}
		off += 8 + n + n&1 // 奇数长度的块后面有一个补齐字节。
	}
	return ""
}

func vorbisLyrics(b []byte) string {
	le := binary.LittleEndian
	next := func() ([]byte, bool) {
		if len(b) < 4 {
			return nil, false
		}
		n := uint64(le.Uint32(b))
		if n > uint64(len(b)-4) {
			return nil, false
		}
		v := b[4 : 4+n]
		b = b[4+n:]
		return v, true
	}
	if _, ok := next(); !ok || len(b) < 4 {
		return ""
	}
	count := le.Uint32(b)
	b = b[4:]
	var best lyricPick
	for range min(count, 1000) {
		c, ok := next()
		if !ok {
			break
		}
		k, v, _ := bytes.Cut(c, []byte("="))
		if priority := lyricField(string(k)); priority > 0 && utf8.Valid(v) {
			best.add(string(v), priority)
		}
	}
	return best.text
}

// 标签的顺序不可靠。先比有没有时间，再比字段优先级，相同则保留第一份。
type lyricPick struct {
	text     string
	timed    bool
	priority int
}

func (p *lyricPick) add(text string, priority int) {
	if len(text) > 512<<10 || strings.TrimSpace(text) == "" {
		return
	}
	timed := HasTimedLyrics(text)
	if timed && !p.timed || timed == p.timed && priority > p.priority {
		*p = lyricPick{text, timed, priority}
	}
}

func lyricField(key string) int {
	switch strings.ToUpper(strings.TrimSpace(key)) {
	case "LYRICS":
		return 3
	case "SYNCEDLYRICS":
		return 2
	case "UNSYNCEDLYRICS":
		return 1
	}
	return 0
}

func mp3Lyrics(f io.Reader, playback bool) string {
	var head [10]byte
	if _, err := io.ReadFull(f, head[:]); err != nil || string(head[:3]) != "ID3" {
		return ""
	}
	b := make([]byte, min(syncsafe(head[6:10]), maxTag))
	k, _ := io.ReadFull(f, b)
	var best lyricPick
	id3frames(head[3], head[5], b[:k], func(id string, body []byte) bool {
		if len(body) < 2 || playback && body[0] > 3 {
			return true
		}
		enc := body[0]
		switch id {
		case "USLT", "ULT":
			if len(body) < 5 {
				return true
			}
			_, words, ok := id3Part(body[4:], enc)
			if !ok {
				if enc == 1 || enc == 2 {
					return true
				}
				words = body[4:] // 有些 USLT 省略了描述和分隔符。
			}
			text := id3text(append([]byte{enc}, words...))
			if !playback {
				best.text = text
				return text == ""
			}
			best.add(text, 5)
		case "SYLT", "SLT":
			if playback {
				best.add(syncedLyrics(body), 4)
			}
		case "TXXX", "TXX":
			if !playback {
				return true
			}
			desc, words, ok := id3Part(body[1:], enc)
			if ok {
				if priority := lyricField(id3text(append([]byte{enc}, desc...))); priority > 0 {
					best.add(id3text(append([]byte{enc}, words...)), priority)
				}
			}
		}
		return !(best.timed && best.priority == 5)
	})
	return best.text
}

// UTF-16 的终止符必须对齐到两个字节。
func id3Part(b []byte, enc byte) (part, rest []byte, ok bool) {
	if enc == 1 || enc == 2 {
		for i := 0; i+1 < len(b); i += 2 {
			if b[i] == 0 && b[i+1] == 0 {
				return b[:i], b[i+2:], true
			}
		}
		return nil, nil, false
	}
	return bytes.Cut(b, []byte{0})
}

func syncedLyrics(body []byte) string {
	// 时间单位 1 是 MPEG 帧数，内容类型 1 才是歌词。
	if len(body) < 7 || body[0] > 3 || body[4] != 2 || body[5] != 1 {
		return ""
	}
	enc := body[0]
	_, rest, ok := id3Part(body[6:], enc)
	if !ok {
		return ""
	}
	// 可能读到最后一条才遇到换行，先记下各段及分行位置。
	type part struct {
		text  string
		ms    uint32
		first bool
	}
	var parts []part
	first, hasBreak := true, false
	var size int
	var last uint32
	for len(rest) > 0 {
		raw, next, ok := id3Part(rest, enc)
		if !ok || len(next) < 4 || enc == 3 && !utf8.Valid(raw) {
			return ""
		}
		ms := binary.BigEndian.Uint32(next)
		if ms < last {
			return ""
		}
		last = ms
		rest = next[4:]
		text := strings.TrimPrefix(decodeID3Text(enc, raw), "\ufeff")
		text = strings.ReplaceAll(strings.ReplaceAll(text, "\r\n", "\n"), "\r", "\n")
		for {
			word, tail, more := strings.Cut(text, "\n")
			if word != "" {
				size += len(word) + len("[00:00.000]")
				if size > 512<<10 {
					return ""
				}
				parts = append(parts, part{word, ms, first})
				first = false
			}
			if !more {
				break
			}
			first, hasBreak = true, true
			text = tail
		}
	}
	var out strings.Builder
	for i, p := range parts {
		stamp := lyricTime(int64(p.ms))
		if !hasBreak || p.first {
			if i > 0 {
				out.WriteByte('\n')
			}
			out.WriteString("[" + stamp + "]")
		}
		if hasBreak && (!p.first || i+1 < len(parts) && !parts[i+1].first) {
			out.WriteString("<" + stamp + ">")
		}
		out.WriteString(p.text)
		if out.Len() > 512<<10 {
			return ""
		}
	}
	return out.String()
}

// 只组装同一逻辑流的前两个包。长度为 255 的段后面还有内容，可延续到下一页。
func oggLyrics(f io.Reader) string {
	r := io.LimitReader(f, maxTag)
	var packet []byte
	var comment string
	var serial uint32
	for page := uint32(0); ; page++ {
		var h [27]byte
		if _, err := io.ReadFull(r, h[:]); err != nil || string(h[:5]) != "OggS\x00" {
			return ""
		}
		if page == 0 {
			serial = binary.LittleEndian.Uint32(h[14:])
		}
		if binary.LittleEndian.Uint32(h[14:]) != serial || binary.LittleEndian.Uint32(h[18:]) != page || (h[5]&1 != 0) != (len(packet) > 0) {
			return ""
		}
		sizes := make([]byte, h[26])
		if _, err := io.ReadFull(r, sizes); err != nil {
			return ""
		}
		for _, n := range sizes {
			start := len(packet)
			packet = append(packet, make([]byte, n)...)
			if _, err := io.ReadFull(r, packet[start:]); err != nil {
				return ""
			}
			if n == 255 {
				continue
			}
			if comment != "" {
				if !bytes.HasPrefix(packet, []byte(comment)) {
					return ""
				}
				return vorbisLyrics(packet[len(comment):])
			}
			switch {
			case bytes.HasPrefix(packet, []byte("\x01vorbis")):
				comment = "\x03vorbis"
			case bytes.HasPrefix(packet, []byte("OpusHead")):
				comment = "OpusTags"
			default:
				return ""
			}
			packet = packet[:0]
		}
	}
}
