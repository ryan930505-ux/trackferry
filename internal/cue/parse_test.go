package cue

import (
	"slices"
	"testing"

	"golang.org/x/text/encoding"
	"golang.org/x/text/encoding/simplifiedchinese"
	"golang.org/x/text/encoding/traditionalchinese"
	"golang.org/x/text/encoding/unicode"
)

func TestSheets(t *testing.T) {
	sheet := "TITLE \"春天\"\r\nfile \"音樂 A.wav\" WAVE\nTRACK 1 AUDIO\nTITLE 雨天\nINDEX 01 00:00:00\nTRACK 2 AUDIO\nPREGAP 00:02:00\nINDEX 00 00:01:00\nINDEX 01 00:01:01\nFILE b.wav WAVE\nTRACK 3 AUDIO\nINDEX 01 00:00:00"
	for _, enc := range []encoding.Encoding{
		encoding.Nop,
		unicode.UTF8BOM,
		simplifiedchinese.GBK,
		traditionalchinese.Big5,
		unicode.UTF16(unicode.BigEndian, unicode.UseBOM),
		unicode.UTF16(unicode.BigEndian, unicode.IgnoreBOM),
		unicode.UTF16(unicode.LittleEndian, unicode.UseBOM),
		unicode.UTF16(unicode.LittleEndian, unicode.IgnoreBOM),
	} {
		b, err := enc.NewEncoder().Bytes([]byte(sheet))
		if err != nil {
			t.Fatal(err)
		}
		names := []string{"音樂 A.FLAC", "b.wav"}
		g := Parse(b, names)
		if len(g) != 2 || Resolve(g[0].Name, names) != names[0] || g[0].Album != "春天" || g[0].Tracks[0].Title != "雨天" || g[1].Tracks[0].Frame != 0 {
			t.Fatal(enc, g)
		}
		starts, err := g[0].Starts(44100, 90000)
		if err != nil || !slices.Equal(starts, []int64{0, 44688, 90000}) {
			t.Fatal(starts, err)
		}
	}
	for _, p := range []string{"../a.wav", "/a.wav", "a.wav"} {
		if Resolve(p, []string{"A.FLAC", "a.flac"}) != "" {
			t.Fatal(p)
		}
	}
	// 扩展名写成 .ape 等其他无损格式时，同目录同主名唯一匹配仍可使用。
	if got := Resolve("Album.ape", []string{"Album.flac", "other.wav"}); got != "Album.flac" {
		t.Fatalf("resolve ape->flac = %q", got)
	}
	if got := ExactMatch("Album.mp3", []string{"album.MP3", "Album.flac"}); got != "album.MP3" {
		t.Fatalf("exact match = %q", got)
	}
	for _, pos := range []string{"00:00:75", "00:60:01", "00:00:00", "37:12:00"} {
		g := Parse([]byte("FILE a.wav WAVE\nTRACK 1 AUDIO\nINDEX 01 00:00:00\nTRACK 2 AUDIO\nINDEX 01 "+pos), nil)
		if _, err := g[0].Starts(44100, 270*44100); err == nil {
			t.Fatal(pos)
		}
	}
}

func TestSheetEdgeCases(t *testing.T) {
	// FILE 之后（TRACK 之前）出现的 TITLE/PERFORMER/REM 也要生效，并清理控制字符。
	raw := "FILE \"disc.wav\" WAVE\nTITLE \"专辑\x01名\"\nPERFORMER \"歌手\"\nREM DATE 2024\nREM GENRE 民谣\nREM DISCNUMBER 2\nTRACK 01 AUDIO\nTITLE \"开场\"\nINDEX 00 00:00:00\nINDEX 01 00:00:32\nTRACK 02 AUDIO\nTITLE \"尾声\"\nINDEX 01 00:02:00\nINDEX 02 00:04:00\n"
	g := Parse([]byte(raw), []string{"disc.wav"})
	if len(g) != 1 || g[0].Album != "专辑名" || g[0].Artist != "歌手" || g[0].Date != "2024" || g[0].Genre != "民谣" || g[0].Disc != 2 {
		t.Fatalf("meta: %+v", g)
	}
	// 音频 3 秒：INDEX 02 在 00:04:00，差 1 秒（< 2 秒），按音频实际结尾收。
	starts, err := g[0].Starts(44100, 3*44100)
	if err != nil || !slices.Equal(starts, []int64{32 * 588, 2 * 44100, 3 * 44100}) {
		t.Fatalf("within 2s tail: %v %v", starts, err)
	}
	// 音频 2 秒整：INDEX 02 在 00:04:00，差 2 秒及以上，拒绝分轨。
	if _, err := g[0].Starts(44100, 2*44100); err == nil {
		t.Fatal("expected reject when INDEX 02 >= total+2s")
	}
	// INDEX 00 晚于 INDEX 01：拒绝。
	badPregap := Parse([]byte("FILE a.wav WAVE\nTRACK 01 AUDIO\nINDEX 00 00:01:00\nINDEX 01 00:00:30\n"), nil)
	if _, err := badPregap[0].Starts(44100, 10*44100); err == nil {
		t.Fatal("expected reject for INDEX 00 > INDEX 01")
	}
}
