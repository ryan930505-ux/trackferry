package library

import (
	"encoding/binary"
	"errors"
	"io"
	"math"
	"os"
	"strings"

	"trackferry/internal/store"
)

// 只读文件头，不依赖 ffmpeg：MP4、MOV 找 moov，MKV、WebM 找 Info 和 Tracks。
// 其他封装读不懂，时长和编码留空。

var errVideoHead = errors.New("读不出视频信息")

// 一个文件最多读这么多块。正常的视频几块就够，损坏的或故意造的到这里为止。
const (
	headBlock  = 32 << 10
	headBlocks = 64
)

// headFile 按块读，记着最近一块，免得零碎地读磁盘。
type headFile struct {
	r    io.ReaderAt
	size int64
	at   int64
	buf  []byte
	left int
}

// bytes 取 at 处的 n 个字节，n 不超过半块。
func (h *headFile) bytes(at int64, n int) ([]byte, error) {
	if at < 0 || n < 0 || n > headBlock/2 || at > h.size-int64(n) {
		return nil, errVideoHead
	}
	if at < h.at || at+int64(n) > h.at+int64(len(h.buf)) {
		if h.left--; h.left < 0 {
			return nil, errVideoHead
		}
		h.at, h.buf = at, make([]byte, min(headBlock, h.size-at))
		if _, err := h.r.ReadAt(h.buf, at); err != nil && err != io.EOF {
			return nil, err
		}
	}
	return h.buf[at-h.at:][:n], nil
}

// readVideoHead 把文件头里的信息填进 v。
func readVideoHead(p string, v *store.VideoRow) error {
	// 打开管道会一直等，先看清是普通文件。
	if fi, err := os.Stat(p); err != nil {
		return err
	} else if !fi.Mode().IsRegular() {
		return errVideoHead
	}
	f, err := os.Open(p)
	if err != nil {
		return err
	}
	defer f.Close()
	fi, err := f.Stat()
	if err != nil {
		return err
	}
	h := &headFile{r: f, size: fi.Size(), left: headBlocks}
	magic, err := h.bytes(0, 8)
	if err != nil {
		return err
	}
	got := store.VideoRow{Container: v.Container}
	switch {
	case binary.BigEndian.Uint32(magic) == ebmlHead:
		err = readMatroska(h, &got)
	case v.Container == "mp4" || v.Container == "mov" || string(magic[4:]) == "ftyp":
		err = (&mp4Reader{h: h, v: &got}).walk(0, h.size, 0)
	default:
		return errVideoHead
	}
	if err != nil {
		return err
	}
	if got.Video == "" && got.Audio == "" {
		return errVideoHead
	}
	v.Container, v.Video, v.Audio, v.Width, v.Height, v.DurationMS = got.Container, got.Video, got.Audio, got.Width, got.Height, got.DurationMS
	return nil
}

// millis 把时长换成毫秒，不合理的当作不知道。
func millis(v float64) int64 {
	if math.IsNaN(v) || v <= 0 || v > 7*24*3600*1000 {
		return 0
	}
	return int64(v)
}

// 正常的文件只套五六层。
const headDepth = 10

type mp4Reader struct {
	h    *headFile
	v    *store.VideoRow
	kind string // 正在读的这条轨：vide 是画面，soun 是声音
}

// walk 走一层 box，要找的几种才进去。
func (m *mp4Reader) walk(at, end int64, depth int) error {
	if depth > headDepth {
		return errVideoHead
	}
	h, v := m.h, m.v
	for at+8 <= end {
		b, err := h.bytes(at, 8)
		if err != nil {
			return err
		}
		size, name, head := int64(binary.BigEndian.Uint32(b)), string(b[4:]), int64(8)
		switch size {
		case 0:
			size = end - at
		case 1:
			if b, err = h.bytes(at+8, 8); err != nil {
				return err
			}
			size, head = int64(binary.BigEndian.Uint64(b)), 16
		}
		if size < head || size > end-at {
			return errVideoHead
		}
		body, room := at+head, size-head // 截断的箱子只读到它自己的结尾
		switch name {
		case "moov":
			return m.walk(body, at+size, depth+1) // 后面不用看了
		case "trak", "mdia", "minf", "stbl":
			if name == "trak" {
				m.kind = ""
			}
			if err := m.walk(body, at+size, depth+1); err != nil {
				return err
			}
		case "hdlr": // MOV 在 minf 里还有一个，写的不是这两种
			if room < 12 {
				break
			}
			if b, err = h.bytes(body, 12); err != nil {
				return err
			}
			if k := string(b[8:]); k == "vide" || k == "soun" {
				m.kind = k
			}
		case "mvhd":
			if room < 32 {
				break
			}
			if b, err = h.bytes(body, 32); err != nil {
				return err
			}
			scale, length := binary.BigEndian.Uint32(b[12:]), uint64(binary.BigEndian.Uint32(b[16:]))
			if b[0] == 1 {
				scale, length = binary.BigEndian.Uint32(b[20:]), binary.BigEndian.Uint64(b[24:])
			}
			if scale > 0 && length != math.MaxUint32 {
				v.DurationMS = millis(float64(length) * 1000 / float64(scale))
			}
		case "stsd":
			if m.kind == "" || room < 16 {
				break
			}
			if b, err = h.bytes(body, 16); err != nil {
				return err
			}
			codec := mp4Codec(string(b[12:]))
			if m.kind == "soun" {
				if v.Audio == "" {
					v.Audio = codec
				}
			} else if v.Video == "" && codec != "jpeg" && codec != "png" { // 这两种是封面图
				if v.Video = codec; room < 44 {
					break
				}
				if b, err = h.bytes(body+40, 4); err != nil {
					return err
				}
				v.Width, v.Height = int(binary.BigEndian.Uint16(b)), int(binary.BigEndian.Uint16(b[2:]))
			}
		}
		at += size
	}
	return nil
}

func mp4Codec(tag string) string {
	switch tag {
	case "avc1", "avc3":
		return "h264"
	case "hvc1", "hev1", "dvh1", "dvhe":
		return "hevc"
	case "av01":
		return "av1"
	case "vp08":
		return "vp8"
	case "vp09":
		return "vp9"
	case "mp4v":
		return "mpeg4"
	case "mp4a":
		return "aac"
	case "ac-3":
		return "ac3"
	case "ec-3":
		return "eac3"
	case ".mp3":
		return "mp3"
	case "dtsc", "dtsh", "dtsl", "dtse":
		return "dts"
	case "sowt", "twos", "lpcm", "in24", "ipcm":
		return "pcm"
	}
	return codecName(tag)
}

// codecName 只留字母和数字，文件里写什么都能放心给出去。
func codecName(s string) string {
	return strings.Map(func(r rune) rune {
		if r >= 'a' && r <= 'z' || r >= '0' && r <= '9' {
			return r
		}
		return -1
	}, strings.ToLower(s[:min(len(s), 32)]))
}

const (
	ebmlHead     = 0x1A45DFA3
	mkvDocType   = 0x4282
	mkvSegment   = 0x18538067
	mkvInfo      = 0x1549A966
	mkvScale     = 0x2AD7B1
	mkvDuration  = 0x4489
	mkvTracks    = 0x1654AE6B
	mkvEntry     = 0xAE
	mkvCodec     = 0x86
	mkvPicture   = 0xE0
	mkvWidth     = 0xB0
	mkvHeight    = 0xBA
	mkvCluster   = 0x1F43B675
	mkvUnknown   = -1
	mkvTickNanos = 1000000
)

// vint 读一个变长整数。keep：保留长度标记，编号就是这样写的。
func (h *headFile) vint(at int64, keep bool) (int64, int64, error) {
	b, err := h.bytes(at, 1)
	if err != nil {
		return 0, 0, err
	}
	n, mark := 1, byte(0x80)
	for ; n <= 8 && b[0]&mark == 0; n++ {
		mark >>= 1
	}
	if n > 8 {
		return 0, 0, errVideoHead
	}
	if b, err = h.bytes(at, n); err != nil {
		return 0, 0, err
	}
	v := int64(b[0])
	ones := b[0]&(mark-1) == mark-1
	if !keep {
		v = int64(b[0] & (mark - 1))
	}
	for _, c := range b[1:] {
		v, ones = v<<8|int64(c), ones && c == 0xff
	}
	if !keep && ones {
		v = mkvUnknown
	}
	return v, int64(n), nil
}

type mkvInfoOf struct {
	scale, length float64
	info, tracks  bool
}

func readMatroska(h *headFile, v *store.VideoRow) error {
	m := mkvInfoOf{scale: mkvTickNanos}
	if err := m.walk(h, 0, h.size, 0, v); err != nil {
		return err
	}
	v.DurationMS = millis(m.length * m.scale / 1e6)
	return nil
}

// walk 走一层元素。画面数据开始，或者要的都有了，就不再往后读。
func (m *mkvInfoOf) walk(h *headFile, at, end int64, depth int, v *store.VideoRow) error {
	if depth > headDepth {
		return errVideoHead
	}
	for at < end && !(m.info && m.tracks) {
		id, n, err := h.vint(at, true)
		if err != nil {
			return err
		}
		size, k, err := h.vint(at+n, false)
		if err != nil {
			return err
		}
		at += n + k
		if size == mkvUnknown {
			size = end - at
		}
		if id == mkvCluster {
			return nil
		}
		if size < 0 || size > end-at {
			return errVideoHead
		}
		switch id {
		case ebmlHead, mkvSegment, mkvInfo, mkvTracks, mkvPicture:
			if err := m.walk(h, at, at+size, depth+1, v); err != nil {
				return err
			}
			m.info, m.tracks = m.info || id == mkvInfo, m.tracks || id == mkvTracks
		case mkvEntry:
			var track store.VideoRow
			if err := m.walk(h, at, at+size, depth+1, &track); err != nil {
				return err
			}
			if v.Video == "" && track.Video != "" {
				v.Video, v.Width, v.Height = track.Video, track.Width, track.Height
			}
			if v.Audio == "" {
				v.Audio = track.Audio
			}
		case mkvDocType, mkvCodec, mkvScale, mkvDuration, mkvWidth, mkvHeight:
			b, err := h.bytes(at, int(min(size, 64)))
			if err != nil {
				return err
			}
			var num uint64
			for _, c := range b[:min(len(b), 8)] {
				num = num<<8 | uint64(c)
			}
			switch id {
			case mkvDocType:
				v.Container = "mkv"
				if strings.TrimRight(string(b), "\x00") == "webm" {
					v.Container = "webm"
				}
			case mkvCodec:
				mkvCodecInto(string(b), v)
			case mkvScale:
				m.scale = float64(num)
			case mkvDuration:
				if m.length = math.Float64frombits(num); len(b) == 4 {
					m.length = float64(math.Float32frombits(uint32(num)))
				}
			case mkvWidth:
				v.Width = int(num & 0xffff)
			case mkvHeight:
				v.Height = int(num & 0xffff)
			}
		}
		at += size
	}
	return nil
}

func mkvCodecInto(id string, v *store.VideoRow) {
	id = strings.TrimRight(id, "\x00")
	if name, ok := strings.CutPrefix(id, "V_"); ok {
		switch {
		case strings.HasPrefix(name, "MPEG4/ISO/AVC"):
			v.Video = "h264"
		case strings.HasPrefix(name, "MPEGH/ISO/HEVC"):
			v.Video = "hevc"
		case strings.HasPrefix(name, "MPEG4/"):
			v.Video = "mpeg4"
		default:
			v.Video = codecName(name)
		}
	} else if name, ok := strings.CutPrefix(id, "A_"); ok {
		base, _, _ := strings.Cut(name, "/")
		if v.Audio = codecName(base); base == "MPEG" {
			v.Audio = "mp3"
		}
	}
}
