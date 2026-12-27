package audio

import (
	"bytes"
	"context"
	"encoding/binary"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestEmbeddedLyrics(t *testing.T) {
	t.Parallel()
	check := func(ext string, file []byte, want string) {
		t.Helper()
		if got, err := ReadLyrics(bytes.NewReader(file), ext, int64(len(file))); err != nil || got != want {
			t.Errorf("%s 歌词 %q, %v，期望 %q", ext, got, err, want)
		}
	}
	flac := func(fields ...string) []byte {
		b := binary.LittleEndian.AppendUint32(make([]byte, 4), uint32(len(fields)))
		for _, field := range fields {
			b = binary.LittleEndian.AppendUint32(b, uint32(len(field)))
			b = append(b, field...)
		}
		return append([]byte{'f', 'L', 'a', 'C', 0x84, 0, 0, byte(len(b))}, b...)
	}
	const timed = "[0:2,125]潮"
	check(".flac", flac("UNSYNCEDLYRICS=纯文", "LYRICS="+timed), timed)
	check(".flac", flac("UNSYNCEDLYRICS="+timed, "LYRICS=纯文"), timed)
	check(".flac", flac("LYRICS=纯文", "syncedlyrics="+timed), timed)
	check(".flac", flac("UNSYNCEDLYRICS=丙", "SYNCEDLYRICS=乙", "LYRICS=甲"), "甲")
	check(".flac", flac("LYRICS= ", "UNSYNCEDLYRICS=丙", "SYNCEDLYRICS=乙"), "乙")
	check(".flac", flac("SYNCEDLYRICS=[00:01]乙", "LYRICS="+timed), timed)
	check(".flac", flac("LYRICS=甲", "LYRICS=[2000,500]乙(2000,500)"), "[2000,500]乙(2000,500)")

	check(".flac", append([]byte("ID3\x03\x00\x00\x00\x00\x00\x03xxx"), flac("LYRICS="+timed)...), timed)
	// 第二个包在第 255 字节处跨页，两种容器共用相同的注释。
	ogg := func(head, comment string, fields ...string) []byte {
		page := func(flags, seq byte, data []byte) []byte {
			h := make([]byte, 28)
			copy(h, "OggS")
			h[5], h[18], h[26], h[27] = flags, seq, 1, byte(len(data))
			return append(h, data...)
		}
		b := flac(append([]string{"PAD=" + strings.Repeat("x", 246)}, fields...)...)[8:]
		packet := append([]byte(comment), b...)
		return bytes.Join([][]byte{page(2, 0, []byte(head)), page(0, 1, packet[:255]), page(1, 2, packet[255:])}, nil)
	}
	for _, format := range []struct {
		ext  string
		file func(...string) []byte
	}{
		{".flac", flac},
		{".ogg", func(fields ...string) []byte { return ogg("\x01vorbis", "\x03vorbis", fields...) }},
		{".opus", func(fields ...string) []byte { return ogg("OpusHead", "OpusTags", fields...) }},
	} {
		for _, tc := range []struct {
			fields []string
			want   string
		}{
			{[]string{"LYRICS=" + timed, "UNSYNCEDLYRICS=文"}, timed},
			{[]string{"LYRICS=文", "SYNCEDLYRICS=" + timed}, timed},
			{[]string{"UNSYNCEDLYRICS=文"}, "文"},
			{[]string{"TITLE=题"}, ""},
		} {
			check(format.ext, format.file(tc.fields...), tc.want)
		}
		b := format.file("LYRICS=" + timed)
		check(format.ext, b[:len(b)-1], "")
	}

	for _, ext := range []string{"ogg", "opus", ""} {
		data := ogg("OpusHead", "OpusTags", "LYRICS="+timed)
		got, ok := RemoteLyrics(t.Context(), ext, 0, func(_ context.Context, rng string) (*http.Response, error) {
			if rng == "" {
				t.Error("缺少 Range")
			}
			return &http.Response{StatusCode: 200, Body: io.NopCloser(bytes.NewReader(data))}, nil
		})
		if got != timed || !ok {
			t.Errorf("远程 %s %q ok=%v", ext, got, ok)
		}
	}
	box := func(kind string, b []byte) []byte {
		return append(append(binary.BigEndian.AppendUint32(nil, uint32(len(b)+8)), kind...), b...)
	}
	atom := func(text string) []byte { return box("\xa9lyr", box("data", append(make([]byte, 8), text...))) }
	for _, tc := range []struct {
		atoms []byte
		want  string
	}{
		{append(atom(timed), atom("文")...), timed}, {append(atom("文"), atom(timed)...), timed},
		{atom("文"), "文"}, {nil, ""}, {atom(timed)[:10], ""},
	} {
		check(".m4a", box("moov", box("ilst", tc.atoms)), tc.want)
	}

	frame := func(id string, body []byte) []byte {
		b := binary.BigEndian.AppendUint32([]byte(id), uint32(len(body)))
		return append(append(b, 0, 0), body...)
	}
	mp3 := func(frames ...[]byte) []byte {
		b := bytes.Join(frames, nil)
		header := []byte{'I', 'D', '3', 3, 0, 0, 0, 0, 0, 0}
		putSyncsafe(header[6:], len(b))
		return append(header, b...)
	}
	plain := frame("USLT", encodeID3USLT("纯文"))
	lrc := frame("USLT", encodeID3USLT(timed))
	sylt := binary.BigEndian.AppendUint32([]byte("\x03und\x02\x01\x00一\x00"), 1250)
	sylt = binary.BigEndian.AppendUint32(append(sylt, "\n二\x00"...), 3012)
	sync := frame("SYLT", sylt)
	for _, tc := range []struct {
		data []byte
		want string
	}{
		{mp3(plain, lrc), timed}, {mp3(lrc, plain), timed}, {mp3(plain), "纯文"},
		{mp3(frame("TIT2", encodeID3UTF16Text("题"))), ""}, {mp3(lrc)[:15], ""},
		{mp3(frame("TXXX", []byte("\x03artist\x00"+timed)), plain), "纯文"},
	} {
		check(".mp3", tc.data, tc.want)
	}
	for _, key := range []string{"lYrIcS", "syncedlyrics", "UNSYNCEDLYRICS"} {
		check(".mp3", mp3(plain, frame("TXXX", []byte("\x03"+key+"\x00"+timed))), timed)
	}
	path := filepath.Join(t.TempDir(), "song.mp3")
	if err := os.WriteFile(path, append(mp3(plain, lrc), 0xff, 0xfb, 0x90, 0x64), 0600); err != nil {
		t.Fatal(err)
	}
	if err := WriteTags(path, ".mp3", TagData{Title: "改名"}); err != nil {
		t.Fatal(err)
	}
	if got, err := Lyrics(path, ".mp3"); err != nil || got != "纯文" {
		t.Fatalf("写标签改变了原有歌词 %q %v", got, err)
	}
	check(".mp3", mp3(sync, plain, lrc), timed)
	check(".mp3", mp3(plain, sync), "[00:01.250]一\n[00:03.012]二")
	check(".mp3", mp3(frame("SYLT", sylt[:len(sylt)-1]), plain), "纯文")
	check(".mp3", mp3(frame("SYLT", []byte{1, 2})), "")
	sylt[4] = 1 // MPEG 帧数，不能当毫秒读
	check(".mp3", mp3(frame("SYLT", sylt), plain), "纯文")
	wide := append([]byte("\x01und\x02\x01\x00\x00"), encodeUTF16LEWithBOM("河")...)
	wide = binary.BigEndian.AppendUint32(append(wide, 0, 0), 60500)
	check(".mp3", mp3(frame("SYLT", wide)), "[01:00.500]河")

	// WAV 的音频数据可以在标签之前，奇数长度的块另有一个补齐字节。
	chunk := func(name string, data []byte) []byte {
		b := binary.LittleEndian.AppendUint32([]byte(name), uint32(len(data)))
		b = append(b, data...)
		if len(data)%2 != 0 {
			b = append(b, 0)
		}
		return b
	}
	wav := func(chunks ...[]byte) []byte {
		return chunk("RIFF", append([]byte("WAVE"), bytes.Join(chunks, nil)...))
	}
	id3 := mp3(lrc)
	data := chunk("data", make([]byte, 3<<20+1))
	song := wav(data, chunk("id3 ", id3))
	check(".wav", song, timed)
	check(".wav", wav(chunk("JUNK", []byte{1}), chunk("ID3 ", id3)), timed)
	check(".wav", wav(chunk("data", id3)), "")
	check(".wav", wav([]byte("data\xff\xff\xff\xff"), chunk("id3 ", id3)), "")
	check(".wav", wav([]byte("id3 \xff\xff\xff\xff"), id3), "")
	check(".wav", wav(chunk("id3 ", id3[:10]), chunk("data", id3[10:])), "")
	check(".aac", append(id3, 0xff, 0xf1), timed)
	check(".aac", []byte{0xff, 0xf1}, "")
	for _, tc := range []struct {
		ext  string
		file []byte
	}{{"wav", song}, {"", song}, {"aac", id3}, {"", id3}} {
		requests, total := 0, 0
		got, ok := RemoteLyrics(t.Context(), tc.ext, 0, func(_ context.Context, rng string) (*http.Response, error) {
			var start, end int
			if n, _ := fmt.Sscanf(rng, "bytes=%d-%d", &start, &end); n != 2 || start >= len(tc.file) {
				t.Fatalf("请求越界 %s", rng)
			}
			end = min(end, len(tc.file)-1)
			requests++
			total += end - start + 1
			h := http.Header{}
			h.Set("Content-Range", fmt.Sprintf("bytes %d-%d/%d", start, end, len(tc.file)))
			return &http.Response{StatusCode: 206, Header: h, Body: io.NopCloser(bytes.NewReader(tc.file[start : end+1]))}, nil
		})
		if got != timed || !ok || requests > 4 || total > 2<<20 {
			t.Errorf("远程格式 %q 歌词 %q ok=%v，%d 次请求共 %d 字节", tc.ext, got, ok, requests, total)
		}
	}
}

func TestSYLTLineBreaks(t *testing.T) {
	t.Parallel()
	const want = "[00:01.000]<00:01.000>Hel<00:01.300>lo <00:01.600>you\n[00:04.000]Bye"
	for _, tc := range []struct {
		name  string
		enc   byte
		parts []string
		want  string
	}{
		{"行首换行", 3, []string{"\nHel", "lo ", "you", "\nBye"}, want},
		{"仅末尾换行", 3, []string{"Hel", "lo ", "you\n", "Bye"}, want},
		{"首个换行在后面", 3, []string{"Hel", "lo ", "you", "\rBye"}, want},
		{"UTF16", 1, []string{"\r\nHel", "lo ", "you", "\r\nBye"}, want},
		{"保留前导空格", 1, []string{"\n山", " 风", "吹\r", "来"}, "[00:01.000]<00:01.000>山<00:01.300> 风<00:01.600>吹\n[00:04.000]来"},
		{"没有换行", 3, []string{"甲", "乙"}, "[00:01.000]甲\n[00:01.300]乙"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			body := []byte{tc.enc, 'u', 'n', 'd', 2, 1, 0}
			if tc.enc == 1 {
				body = append(body, 0)
			}
			for i, part := range tc.parts {
				if tc.enc == 1 {
					body = append(body, encodeUTF16LEWithBOM(part)...)
					body = append(body, 0, 0)
				} else {
					body = append(body, part...)
					body = append(body, 0)
				}
				body = binary.BigEndian.AppendUint32(body, []uint32{1000, 1300, 1600, 4000}[i])
			}
			if got := syncedLyrics(body); got != tc.want {
				t.Errorf("得到 %q，期望 %q", got, tc.want)
			}
		})
	}
}

type zeroWAVReader struct {
	size  int64
	pos   int64
	seeks int
}

func (z *zeroWAVReader) Read(p []byte) (int, error) {
	if z.pos >= z.size {
		return 0, io.EOF
	}
	hdr := []byte{'R', 'I', 'F', 'F', 0xff, 0xff, 0xff, 0x7f, 'W', 'A', 'V', 'E'}
	n := int(min(int64(len(p)), z.size-z.pos))
	clear(p[:n])
	if z.pos < int64(len(hdr)) {
		copy(p[:n], hdr[z.pos:])
	}
	z.pos += int64(n)
	return n, nil
}

func (z *zeroWAVReader) Seek(offset int64, whence int) (int64, error) {
	z.seeks++
	var next int64
	switch whence {
	case io.SeekStart:
		next = offset
	case io.SeekCurrent:
		next = z.pos + offset
	case io.SeekEnd:
		next = z.size + offset
	}
	z.pos = next
	return next, nil
}

func TestWAVLyricsChunkLimit(t *testing.T) {
	t.Parallel()
	r := &zeroWAVReader{size: 1 << 20}
	if got, err := ReadLyrics(r, ".wav", r.size); err != nil || got != "" {
		t.Fatalf("损坏全零 WAV 应返回空，实际 %q %v", got, err)
	}
	if r.seeks > 1024 {
		t.Fatalf("全零 WAV 块循环次数过多：%d（期望 <= 1024）", r.seeks)
	}
}

func TestRemoteOggLargeCoverLyrics(t *testing.T) {
	t.Parallel()
	const want = "[00:02.00]大封面后"
	buildOgg := func(head, comment string) []byte {
		var body bytes.Buffer
		body.Write(make([]byte, 4)) // vendor len 0
		body.Write(binary.LittleEndian.AppendUint32(nil, 2))
		bigCover := "METADATA_BLOCK_PICTURE=" + strings.Repeat("A", 300<<10)
		lyric := "LYRICS=" + want
		for _, field := range []string{bigCover, lyric} {
			body.Write(binary.LittleEndian.AppendUint32(nil, uint32(len(field))))
			body.WriteString(field)
		}
		packet := append([]byte(comment), body.Bytes()...)
		var out bytes.Buffer
		writePage := func(flags byte, seq uint32, data []byte, segs []byte) {
			h := make([]byte, 27)
			copy(h, "OggS")
			h[5] = flags
			binary.LittleEndian.PutUint32(h[18:], seq)
			h[26] = byte(len(segs))
			out.Write(h)
			out.Write(segs)
			out.Write(data)
		}
		writePage(2, 0, []byte(head), []byte{byte(len(head))})
		seq := uint32(1)
		for pos := 0; pos < len(packet); {
			var segs []byte
			chunkStart := pos
			for len(segs) < 255 && pos < len(packet) {
				rem := len(packet) - pos
				if rem >= 255 {
					segs = append(segs, 255)
					pos += 255
				} else {
					segs = append(segs, byte(rem))
					pos += rem
				}
			}
			flags := byte(0)
			if seq > 1 {
				flags = 1
			}
			writePage(flags, seq, packet[chunkStart:pos], segs)
			seq++
		}
		if len(packet)%255 == 0 {
			writePage(1, seq, nil, []byte{0})
		}
		return out.Bytes()
	}
	for _, tc := range []struct {
		ext, head, comment string
	}{
		{"ogg", "\x01vorbis", "\x03vorbis"},
		{"opus", "OpusHead", "OpusTags"},
	} {
		t.Run(tc.ext, func(t *testing.T) {
			file := buildOgg(tc.head, tc.comment)
			requests, total := 0, 0
			got, ok := RemoteLyrics(t.Context(), tc.ext, int64(len(file)), func(_ context.Context, rng string) (*http.Response, error) {
				var start, end int
				if n, _ := fmt.Sscanf(rng, "bytes=%d-%d", &start, &end); n != 2 || start >= len(file) {
					t.Fatalf("越界 Range %s", rng)
				}
				end = min(end, len(file)-1)
				requests++
				total += end - start + 1
				h := http.Header{}
				h.Set("Content-Range", fmt.Sprintf("bytes %d-%d/%d", start, end, len(file)))
				return &http.Response{StatusCode: 206, Header: h, Body: io.NopCloser(bytes.NewReader(file[start : end+1]))}, nil
			})
			if got != want || !ok || requests > 4 || total > 2<<20 {
				t.Errorf("%s 读到 %q ok=%v（期望 %q），%d 次请求共 %d 字节", tc.ext, got, ok, want, requests, total)
			}
		})
	}
}

func TestRemoteLyricsDistinguishesTransientFailure(t *testing.T) {
	t.Parallel()
	if got, ok := RemoteLyrics(t.Context(), "mp3", 0, func(context.Context, string) (*http.Response, error) {
		return nil, context.DeadlineExceeded
	}); got != "" || ok {
		t.Errorf("超时应返回 ok=false，得到 %q %v", got, ok)
	}
	if got, ok := RemoteLyrics(t.Context(), "mp3", 0, func(context.Context, string) (*http.Response, error) {
		return &http.Response{StatusCode: http.StatusBadGateway, Body: io.NopCloser(strings.NewReader("bad gateway"))}, nil
	}); got != "" || ok {
		t.Errorf("502 应返回 ok=false，得到 %q %v", got, ok)
	}
	if got, ok := RemoteLyrics(t.Context(), "mp3", 0, func(context.Context, string) (*http.Response, error) {
		return &http.Response{StatusCode: http.StatusOK, Body: io.NopCloser(bytes.NewReader([]byte{0xff, 0xfb, 0x90, 0x64}))}, nil
	}); got != "" || !ok {
		t.Errorf("正常读到无歌词应返回 ok=true，得到 %q %v", got, ok)
	}
}
