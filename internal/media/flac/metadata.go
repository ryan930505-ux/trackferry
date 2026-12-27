package flac

import (
	"encoding/binary"
	"errors"
	"io"
	"strconv"
)

var ErrInvalid = errors.New("FLAC 文件头或帧数据无效")

// StreamInfo 对应 FLAC 规范的 34 字节 STREAMINFO 元数据块。
type StreamInfo struct {
	MinBlockSize  int
	MaxBlockSize  int
	MinFrameSize  int
	MaxFrameSize  int
	SampleRate    int
	Channels      int
	BitsPerSample int
	TotalSamples  int64
	MD5           [16]byte
}

// Tags 是写进单曲 VORBIS_COMMENT 的标签字段。
type Tags struct {
	Title       string
	Artist      string
	Album       string
	AlbumArtist string
	Date        string
	Genre       string
	TrackNo     int
	DiscNo      int
}

func parseStreamInfo(b []byte) (StreamInfo, error) {
	if len(b) != 34 {
		return StreamInfo{}, ErrInvalid
	}
	var s StreamInfo
	s.MinBlockSize = int(binary.BigEndian.Uint16(b[0:2]))
	s.MaxBlockSize = int(binary.BigEndian.Uint16(b[2:4]))
	s.MinFrameSize = int(b[4])<<16 | int(b[5])<<8 | int(b[6])
	s.MaxFrameSize = int(b[7])<<16 | int(b[8])<<8 | int(b[9])
	v := binary.BigEndian.Uint64(b[10:18])
	s.SampleRate = int(v >> 44)
	s.Channels = int((v>>41)&0x7) + 1
	s.BitsPerSample = int((v>>36)&0x1f) + 1
	s.TotalSamples = int64(v & ((1 << 36) - 1))
	copy(s.MD5[:], b[18:34])
	if s.MinBlockSize < 16 || s.MaxBlockSize < s.MinBlockSize || s.SampleRate <= 0 || s.SampleRate > 655350 || s.Channels < 1 || s.Channels > 8 || s.BitsPerSample < 4 || s.BitsPerSample > 32 {
		return StreamInfo{}, ErrInvalid
	}
	return s, nil
}

func (s StreamInfo) marshal() []byte {
	b := make([]byte, 34)
	binary.BigEndian.PutUint16(b[0:2], uint16(s.MinBlockSize))
	binary.BigEndian.PutUint16(b[2:4], uint16(s.MaxBlockSize))
	minF := min(s.MinFrameSize, 0xFFFFFF)
	maxF := min(s.MaxFrameSize, 0xFFFFFF)
	b[4], b[5], b[6] = byte(minF>>16), byte(minF>>8), byte(minF)
	b[7], b[8], b[9] = byte(maxF>>16), byte(maxF>>8), byte(maxF)
	v := (uint64(s.SampleRate) << 44) | (uint64(s.Channels-1) << 41) | (uint64(s.BitsPerSample-1) << 36) | (uint64(s.TotalSamples) & ((1 << 36) - 1))
	binary.BigEndian.PutUint64(b[10:18], v)
	copy(b[18:34], s.MD5[:])
	return b
}

func (s StreamInfo) HasMD5() bool {
	for _, x := range s.MD5 {
		if x != 0 {
			return true
		}
	}
	return false
}

// ReadInfo 只读 FLAC 文件头与元数据块边界，返回 STREAMINFO 和首个音频帧字节偏移。
func ReadInfo(r io.ReaderAt, size int64) (StreamInfo, int64, error) {
	if size < 42 {
		return StreamInfo{}, 0, ErrInvalid
	}
	var head [10]byte
	if _, err := r.ReadAt(head[:], 0); err != nil {
		return StreamInfo{}, 0, err
	}
	pos := int64(0)
	if string(head[:3]) == "ID3" {
		if head[6]|head[7]|head[8]|head[9] >= 0x80 {
			return StreamInfo{}, 0, ErrInvalid
		}
		pos = 10 + int64(head[6])<<21 + int64(head[7])<<14 + int64(head[8])<<7 + int64(head[9])
		if head[5]&0x10 != 0 { // ID3v2 footer
			pos += 10
		}
	}
	if pos+42 > size {
		return StreamInfo{}, 0, ErrInvalid
	}
	var magic [4]byte
	if _, err := r.ReadAt(magic[:], pos); err != nil {
		return StreamInfo{}, 0, err
	}
	if string(magic[:]) != "fLaC" {
		return StreamInfo{}, 0, ErrInvalid
	}
	pos += 4
	var info StreamInfo
	gotInfo := false
	for blocks := 0; blocks < 1024; blocks++ {
		if pos+4 > size {
			return StreamInfo{}, 0, ErrInvalid
		}
		var bh [4]byte
		if _, err := r.ReadAt(bh[:], pos); err != nil {
			return StreamInfo{}, 0, err
		}
		pos += 4
		last := bh[0]&0x80 != 0
		kind := bh[0] & 0x7f
		if kind == 127 {
			return StreamInfo{}, 0, ErrInvalid
		}
		length := int64(bh[1])<<16 | int64(bh[2])<<8 | int64(bh[3])
		if pos+length > size {
			return StreamInfo{}, 0, ErrInvalid
		}
		if blocks == 0 {
			if kind != 0 || length != 34 {
				return StreamInfo{}, 0, ErrInvalid
			}
			var raw [34]byte
			if _, err := r.ReadAt(raw[:], pos); err != nil {
				return StreamInfo{}, 0, err
			}
			var err error
			info, err = parseStreamInfo(raw[:])
			if err != nil {
				return StreamInfo{}, 0, err
			}
			gotInfo = true
		}
		pos += length
		if last {
			if !gotInfo {
				return StreamInfo{}, 0, ErrInvalid
			}
			return info, pos, nil
		}
	}
	return StreamInfo{}, 0, ErrInvalid
}

type seekPoint struct {
	sample  uint64
	offset  uint64
	samples uint16
}

func appendMetadataBlock(dst []byte, kind byte, last bool, body []byte) []byte {
	h := kind & 0x7f
	if last {
		h |= 0x80
	}
	n := len(body)
	dst = append(dst, h, byte(n>>16), byte(n>>8), byte(n))
	return append(dst, body...)
}

func buildSeekTable(points []seekPoint) []byte {
	b := make([]byte, 0, len(points)*18)
	for _, p := range points {
		b = binary.BigEndian.AppendUint64(b, p.sample)
		b = binary.BigEndian.AppendUint64(b, p.offset)
		b = binary.BigEndian.AppendUint16(b, p.samples)
	}
	return b
}

func buildVorbisComment(tags Tags) []byte {
	const vendor = "TrackFerry"
	var entries []string
	add := func(k, v string) {
		if v != "" {
			entries = append(entries, k+"="+v)
		}
	}
	add("TITLE", tags.Title)
	add("ARTIST", tags.Artist)
	add("ALBUM", tags.Album)
	add("ALBUMARTIST", tags.AlbumArtist)
	if tags.TrackNo > 0 {
		add("TRACKNUMBER", strconv.Itoa(tags.TrackNo))
	}
	if tags.DiscNo > 0 {
		add("DISCNUMBER", strconv.Itoa(tags.DiscNo))
	}
	add("DATE", tags.Date)
	add("GENRE", tags.Genre)
	if len(entries) == 0 {
		return nil
	}
	size := 4 + len(vendor) + 4
	for _, e := range entries {
		size += 4 + len(e)
	}
	b := make([]byte, 0, size)
	b = binary.LittleEndian.AppendUint32(b, uint32(len(vendor)))
	b = append(b, vendor...)
	b = binary.LittleEndian.AppendUint32(b, uint32(len(entries)))
	for _, e := range entries {
		b = binary.LittleEndian.AppendUint32(b, uint32(len(e)))
		b = append(b, e...)
	}
	return b
}

func buildHeader(info StreamInfo, seeks []seekPoint, tags Tags) []byte {
	// 单曲不沿用整轨 MD5，按规范置零表示未知。
	info.MD5 = [16]byte{}
	if info.MinBlockSize < 16 {
		info.MinBlockSize = 16
	}
	if info.MaxBlockSize < info.MinBlockSize {
		info.MaxBlockSize = info.MinBlockSize
	}
	seekBody := buildSeekTable(seeks)
	commentBody := buildVorbisComment(tags)
	out := make([]byte, 0, 4+38+len(seekBody)+len(commentBody)+16)
	out = append(out, "fLaC"...)
	out = appendMetadataBlock(out, 0, len(seekBody) == 0 && len(commentBody) == 0, info.marshal())
	if len(seekBody) > 0 {
		out = appendMetadataBlock(out, 3, len(commentBody) == 0, seekBody)
	}
	if len(commentBody) > 0 {
		out = appendMetadataBlock(out, 4, true, commentBody)
	}
	return out
}
