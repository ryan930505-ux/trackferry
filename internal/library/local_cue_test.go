package library

import (
	"bytes"
	"context"
	"encoding/binary"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"syscall"
	"testing"
	"time"
	"trackferry/internal/audio"
	mediaflac "trackferry/internal/media/flac"
	"trackferry/internal/store"
)

const sheet = "TITLE 午夜\nPERFORMER 星辰\nFILE disc.flac WAVE\nTRACK 01 AUDIO\nTITLE 日出\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nTITLE 月落\nINDEX 00 00:00:71\nINDEX 01 00:01:00\n"

func wave(seconds int) []byte {
	b := make([]byte, 44+seconds*16000)
	copy(b, "RIFF")
	le := binary.LittleEndian
	le.PutUint32(b[4:], uint32(len(b)-8))
	copy(b[8:], "WAVEfmt ")
	le.PutUint32(b[16:], 16)
	le.PutUint16(b[20:], 1)
	le.PutUint16(b[22:], 1)
	le.PutUint32(b[24:], 8000)
	le.PutUint32(b[28:], 16000)
	le.PutUint16(b[32:], 2)
	le.PutUint16(b[34:], 16)
	copy(b[36:], "data")
	le.PutUint32(b[40:], uint32(len(b)-44))
	for i := 44; i < len(b); i++ {
		b[i] = byte(i*47 + i/977)
	}
	return b
}
func TestLocalCueLifecycle(t *testing.T) {
	ctx := t.Context()
	wav := wave(3)
	l, d := newLib(t, map[string][]byte{"A/disc.wav": wav, "A/disc.lrc": []byte("整轨歌词"), "A/cover.jpg": {1}, "A/list.m3u": []byte("disc.wav\n")})
	scan(t, l, 1)
	original, _ := l.ByPath("A/disc.wav")
	fav, _ := l.st.Favorites(ctx)
	pl, _ := l.st.CreateList(ctx, "清单")
	items := make([]store.ListItem, store.MaxListItems)
	for i := range items {
		items[i].Ref = fmt.Sprintf("on:%d", i)
	}
	items[1].Ref = "lib:" + original.ListPath()
	for _, v := range []store.ListRow{fav, pl} {
		if _, err := l.st.AddListItems(ctx, v.ID, items); err != nil {
			t.Fatal(err)
		}
	}
	put(t, d, "A/x.CUE", []byte(sheet))
	scan(t, l, 2)
	one, _ := l.Track(original.ID)
	if one.Title != "日出" || one.Cue == nil || one.Cover == "" {
		t.Fatal(one)
	}
	two := l.index().rows[1]
	if two.Title != "月落" || len(l.Find("月落", 10)) != 1 {
		t.Fatal(two)
	}
	if ps := l.FilePlaylists(); len(ps) != 1 || len(ps[0].Tracks) != 2 {
		t.Fatal(ps)
	}
	if v, err := l.Lyrics(two.Path); err != nil || v != "" {
		t.Fatal(v, err)
	}
	if paths, ok := l.FolderSubtreePaths(FolderID(SourceFiles, "A")); !ok || len(paths) != 2 {
		t.Fatal(paths)
	}
	l.SetRandomExcludedFolders(map[string]bool{FolderID(SourceFiles, "A"): true})
	if !l.RandomExcluded(two.ID) {
		t.Fatal("folder exclusion")
	}
	var pcm []byte
	for _, row := range []store.TrackRow{one, two} {
		m := l.Media(row.Path)
		r, err := m.Open(ctx)
		if err != nil {
			t.Fatal(err)
		}
		b, err := io.ReadAll(m.View(r, nil, 0))
		r.Close()
		if err != nil || string(b[:4]) != "RIFF" || int(binary.LittleEndian.Uint32(b[40:])) != len(b)-44 {
			t.Fatal(err)
		}
		pcm = append(pcm, b[44:]...)
	}
	if !bytes.Equal(pcm, wav[44:]) {
		t.Fatal("changed samples")
	}
	scan(t, l, 2)
	if l.Status().Last.Added != 0 {
		t.Fatal("unchanged album rewritten")
	}
	if err := os.Rename(filepath.Join(d, "A"), filepath.Join(d, "B")); err != nil {
		t.Fatal(err)
	}
	put(t, d, "B/x.CUE", []byte(strings.ReplaceAll(sheet, "月落", "月光")))
	scan(t, l, 2)
	if moved, ok := l.Track(two.ID); !ok || moved.Title != "月光" || moved.Path != two.Path {
		t.Fatal(moved)
	}
	for _, v := range []store.ListRow{fav, pl} {
		got, err := l.st.ListItems(ctx, v.ID)
		first, second := "lib:"+one.ListPath(), "lib:"+two.ListPath()
		if v.Kind == "favorites" {
			first, second = second, first
		}
		if err != nil || len(got) != len(items)+1 || got[0].Ref != items[0].Ref || got[1].Ref != first || got[2].Ref != second || got[len(got)-1].Ref != items[len(items)-1].Ref {
			t.Fatal(err, v.Kind, len(got))
		}
	}
	if err := os.Remove(filepath.Join(d, "B/x.CUE")); err != nil {
		t.Fatal(err)
	}
	cancelled, cancel := context.WithCancel(ctx)
	cancel()
	if l.Scan(cancelled) == nil || l.Size() != 2 {
		t.Fatal("canceled scan")
	}
	scan(t, l, 1)
	if r, ok := l.Track(original.ID); !ok || r.Path != "B/disc.wav" || r.Cue != nil {
		t.Fatal(r)
	}
	if _, err := l.Media(two.Path).Open(ctx); err == nil {
		t.Fatal("stale virtual path")
	}
	put(t, d, "B/x.CUE", []byte(sheet))
	scan(t, l, 2)
	if got, _ := l.st.ListItems(ctx, pl.ID); len(got) != len(items)+1 {
		t.Fatal(len(got))
	}
}
func TestLocalCueRejectOrPreferSingles(t *testing.T) {
	l, d := newLib(t, map[string][]byte{"disc.wav": wave(270), "x.cue": []byte(strings.ReplaceAll(sheet, "00:01:00", "37:12:00"))})
	scan(t, l, 1)
	if !strings.Contains(fmt.Sprint(l.Status().Last.SkippedBy), "37:12") {
		t.Fatal(l.Status())
	}
	put(t, d, "y.cue", []byte(sheet))
	scan(t, l, 1)
	if len(l.Status().Last.SkippedBy) == 0 {
		t.Fatal("conflict")
	}
	put(t, d, "x.cue", []byte(sheet))
	put(t, d, "disc.wav", wave(3))
	put(t, d, "01 - 日出.wav", wave(1))
	scan(t, l, 2)
	put(t, d, "02 - 月落.wav", wave(2))
	scan(t, l, 2)
	for _, r := range l.index().rows {
		if r.Cue != nil {
			t.Fatal(r)
		}
	}
}

func TestLocalCueExtraFolderAndIsolation(t *testing.T) {
	ctx := t.Context()
	wav := wave(3)
	// 主目录里带一个与整轨同目录的普通歌，验证未变更重扫仍走快路径且不重写。
	l, d := newLib(t, map[string][]byte{
		"A/disc.wav":  wav,
		"A/disc.cue":  []byte(sheet),
		"A/bonus.wav": wave(1),
		"M/song.mp3":  id3("普通歌", "歌手"),
		"M/song.cue":  []byte("FILE song.mp3 MP3\nTRACK 01 AUDIO\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nINDEX 01 00:01:00\n"),
	})
	// 另加一个音乐文件夹，放整轨 WAV + CUE，验证额外目录作用域、收藏展开和目录内改名。
	extraDir := t.TempDir()
	if err := os.MkdirAll(filepath.Join(extraDir, "Live"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(extraDir, "Live", "disc.wav"), wav, 0o644); err != nil {
		t.Fatal(err)
	}
	ef, err := l.AddFolder(ctx, extraDir)
	if err != nil {
		t.Fatal(err)
	}
	scan(t, l, 5) // A:2 + A/bonus + M/song + extra/Live/disc
	if l.Status().Last.SkippedBy["CUE 未分轨 · 暂不支持该格式分轨，已保留整轨"] != 1 {
		t.Fatalf("expected unsupported mp3 cue skip reason, got %+v", l.Status().Last.SkippedBy)
	}
	// 同目录有普通歌时，重扫不应重写未变更的整轨专辑。
	scan(t, l, 5)
	if l.Status().Last.Added != 0 {
		t.Fatalf("unchanged folder with extra wav rewritten: added=%d", l.Status().Last.Added)
	}
	// 给额外目录里的整轨建歌单引用并加 CUE，验证展开后位置和额外目录作用域正确。
	extraWhole, ok := l.ByPath(ef.Name + "/Live/disc.wav")
	if !ok {
		t.Fatal("missing extra whole track")
	}
	pl, _ := l.st.CreateList(ctx, "额外目录清单")
	if _, err := l.st.AddListItems(ctx, pl.ID, []store.ListItem{{Ref: "lib:" + extraWhole.ListPath()}}); err != nil {
		t.Fatal(err)
	}
	// 同时把原整轨加入单曲随机排除，拆分后应指到第一首。
	l.SetRandomExcluded(map[string]bool{extraWhole.ListPath(): true})
	if err := os.WriteFile(filepath.Join(extraDir, "Live", "x.cue"), []byte(sheet), 0o644); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 6)
	first, ok := l.Track(extraWhole.ID)
	if !ok || first.Title != "日出" || first.Cue == nil || !strings.HasPrefix(first.Path, ef.Name+"/@cue/") {
		t.Fatalf("extra first track: %+v", first)
	}
	if !l.RandomExcluded(first.ID) {
		t.Fatal("whole-track random exclusion should point to track 1")
	}
	items, err := l.st.ListItems(ctx, pl.ID)
	if err != nil || len(items) != 2 || items[0].Ref != "lib:"+first.ListPath() {
		t.Fatalf("extra playlist items: %+v %v", items, err)
	}
	// 额外目录内移动整轨所在文件夹，编号保持不变。
	if err := os.Rename(filepath.Join(extraDir, "Live"), filepath.Join(extraDir, "Moved")); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 6)
	if after, ok := l.Track(first.ID); !ok || after.Path != first.Path {
		t.Fatalf("extra move lost track: %+v", after)
	}
	// 单个子目录里的坏权限 .cue 不应打断其他目录扫描，也不应误删已有曲目。
	if os.Geteuid() != 0 {
		badCue := filepath.Join(d, "A", "denied.cue")
		if err := os.WriteFile(badCue, []byte(sheet), 0o000); err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { os.Chmod(badCue, 0o644) })
		if err := l.Scan(ctx); err != nil {
			t.Fatalf("unreadable cue aborted scan: %v", err)
		}
		if l.Size() != 6 {
			t.Fatalf("unreadable cue dropped tracks: %d", l.Size())
		}
	}
	// 第一轨带 INDEX 00/01 前间隙时，从 INDEX 01 起切，所有单曲拼接与原文件 [start0, total) 逐采样一致。
	pregapSheet := "TITLE 序曲\nFILE disc.wav WAVE\nTRACK 01 AUDIO\nTITLE 一\nINDEX 00 00:00:00\nINDEX 01 00:00:30\nTRACK 02 AUDIO\nTITLE 二\nINDEX 01 00:01:45\n"
	l2, _ := newLib(t, map[string][]byte{"P/disc.wav": wav, "P/disc.cue": []byte(pregapSheet)})
	scan(t, l2, 2)
	rows := l2.index().rows
	if len(rows) != 2 || rows[0].Cue.Local.Start != (30*8000+37)/75 {
		t.Fatalf("pregap start: %+v", rows)
	}
	var joined []byte
	for _, r := range rows {
		m := l2.Media(r.Path)
		rd, err := m.Open(ctx)
		if err != nil {
			t.Fatal(err)
		}
		b, err := io.ReadAll(m.View(rd, nil, 0))
		rd.Close()
		if err != nil {
			t.Fatal(err)
		}
		joined = append(joined, b[44:]...)
	}
	wantStart := 44 + rows[0].Cue.Local.Start*2
	if !bytes.Equal(joined, wav[wantStart:]) {
		t.Fatal("pregap tracks pcm mismatch")
	}
}

// buildValidFLAC 用纯 Go 生成带有效 CRC-8/CRC-16、非零 MD5 和可选内嵌封面的真实 FLAC 文件。
func buildValidFLAC(rate, channels, bps, frameSize, frames int, pic []byte) ([]byte, [][]int64) {
	total := frameSize * frames
	pcm := make([][]int64, channels)
	for ch := range channels {
		pcm[ch] = make([]int64, total)
		for i := range total {
			pcm[ch][i] = int64(((i*29 + ch*131) % 6000) - 3000)
		}
	}
	// STREAMINFO (34 bytes)
	info := make([]byte, 34)
	binary.BigEndian.PutUint16(info[0:2], uint16(frameSize))
	binary.BigEndian.PutUint16(info[2:4], uint16(frameSize))
	v := (uint64(rate) << 44) | (uint64(channels-1) << 41) | (uint64(bps-1) << 36) | uint64(total)
	binary.BigEndian.PutUint64(info[10:18], v)
	info[18], info[33] = 0x12, 0x34 // 非零 MD5

	out := append([]byte("fLaC"), 0, 0, 0, 34)
	if len(pic) == 0 {
		out[4] |= 0x80
	}
	out = append(out, info...)
	if len(pic) > 0 {
		// PICTURE block (type 6, last=true)
		var pb []byte
		pb = binary.BigEndian.AppendUint32(pb, 3)
		pb = binary.BigEndian.AppendUint32(pb, uint32(len("image/jpeg")))
		pb = append(pb, "image/jpeg"...)
		pb = binary.BigEndian.AppendUint32(pb, 0)
		pb = binary.BigEndian.AppendUint32(pb, 1)
		pb = binary.BigEndian.AppendUint32(pb, 1)
		pb = binary.BigEndian.AppendUint32(pb, 24)
		pb = binary.BigEndian.AppendUint32(pb, 0)
		pb = binary.BigEndian.AppendUint32(pb, uint32(len(pic)))
		pb = append(pb, pic...)
		n := len(pb)
		out = append(out, 0x80|6, byte(n>>16), byte(n>>8), byte(n))
		out = append(out, pb...)
	}

	crc8 := func(b []byte) byte {
		var c byte
		for _, x := range b {
			c ^= x
			for range 8 {
				if c&0x80 != 0 {
					c = (c << 1) ^ 0x07
				} else {
					c <<= 1
				}
			}
		}
		return c
	}
	crc16 := func(b []byte) uint16 {
		var c uint16
		for _, x := range b {
			c ^= uint16(x) << 8
			for range 8 {
				if c&0x8000 != 0 {
					c = (c << 1) ^ 0x8005
				} else {
					c <<= 1
				}
			}
		}
		return c
	}
	utf8Int := func(n int64) []byte {
		switch {
		case n < 0x80:
			return []byte{byte(n)}
		case n < 0x800:
			return []byte{byte(0xC0 | (n >> 6)), byte(0x80 | (n & 0x3F))}
		default:
			return []byte{byte(0xE0 | (n >> 12)), byte(0x80 | ((n >> 6) & 0x3F)), byte(0x80 | (n & 0x3F))}
		}
	}
	for fi := range frames {
		// 固定块长 frameSize=1024 -> bsCode=10；rate=8000 -> srCode=4；channels=2 -> chAssign=1；bps=16 -> ssCode=4
		hdr := []byte{0xFF, 0xF8, (10 << 4) | 4, (byte(channels-1) << 4) | (4 << 1)}
		hdr = append(hdr, utf8Int(int64(fi))...)
		hdr = append(hdr, crc8(hdr))
		frame := append([]byte{}, hdr...)
		for ch := range channels {
			frame = append(frame, 0x02) // VERBATIM
			base := fi * frameSize
			for i := range frameSize {
				frame = binary.BigEndian.AppendUint16(frame, uint16(int16(pcm[ch][base+i])))
			}
		}
		frame = binary.BigEndian.AppendUint16(frame, crc16(frame))
		out = append(out, frame...)
	}
	return out, pcm
}

func TestLocalCueFLACLifecycle(t *testing.T) {
	ctx := t.Context()
	// 8000 Hz * 3 秒 = 24000 采样（24 帧 * 1024 = 24576 采样，3.072 秒），切点 00:01:10 落在第 9 帧中间。
	pic := picture(4, 4)
	rawFLAC, origPCM := buildValidFLAC(8000, 2, 16, 1024, 24, pic)
	flacSheet := "TITLE 静夜\nPERFORMER 远山\nREM DATE 2025\nFILE disc.wav WAVE\nTRACK 01 AUDIO\nTITLE 初雪\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nTITLE 晨光\nINDEX 00 00:01:05\nINDEX 01 00:01:10\nTRACK 03 AUDIO\nTITLE 归途\nINDEX 01 00:02:15\n"

	l, d := newLib(t, map[string][]byte{"A/disc.flac": rawFLAC})
	scan(t, l, 1)
	whole, _ := l.ByPath("A/disc.flac")
	pl, _ := l.st.CreateList(ctx, "FLAC歌单")
	if _, err := l.st.AddListItems(ctx, pl.ID, []store.ListItem{{Ref: "lib:" + whole.ListPath()}}); err != nil {
		t.Fatal(err)
	}

	// 放入扩展名写成 .wav 的外置 .cue，自动匹配同名 disc.flac 并拆成 3 首。
	put(t, d, "A/album.cue", []byte(flacSheet))
	scan(t, l, 3)

	one, ok := l.Track(whole.ID)
	if !ok || one.Title != "初雪" || one.Format != "flac" || one.Cue == nil || one.Cue.Local == nil || one.Cue.Local.FLAC == nil {
		t.Fatalf("first track: %+v", one)
	}
	// 内嵌封面应正常可读。
	if one.Cover != localCoverID("A/disc.flac") {
		t.Fatalf("cover = %q", one.Cover)
	}
	if mime, data, err := l.Cover(one.Cover); err != nil || mime != "image/jpeg" || len(data) == 0 {
		t.Fatalf("read embedded cover: %q len=%d err=%v", mime, len(data), err)
	}
	// 清空内存帧索引缓存，模拟重启后冷启动按需从 SQLite cue_assets.frames 加载并读取末曲。
	l.flacCache = flacIndexCache{}

	// 全部 3 首单曲读取解码并拼接，必须与原 FLAC 逐采样一致！
	rows := l.index().rows
	if len(rows) != 3 {
		t.Fatalf("rows = %d", len(rows))
	}
	joined := make([][]int64, 2)
	for _, r := range rows {
		m := l.Media(r.Path)
		if m == nil || m.FLACLayout == nil {
			t.Fatalf("missing media/layout for %+v", r)
		}
		rd, err := m.Open(ctx)
		if err != nil {
			t.Fatalf("open %s: %v", r.Title, err)
		}
		b, err := io.ReadAll(m.View(rd, nil, 0))
		rd.Close()
		if err != nil || int64(len(b)) != r.Size {
			t.Fatalf("read %s: len=%d want=%d err=%v", r.Title, len(b), r.Size, err)
		}
		_, subPCM, err := mediaflac.DecodeAll(bytes.NewReader(b), int64(len(b)))
		if err != nil {
			t.Fatalf("decode %s: %v", r.Title, err)
		}
		for ch := range 2 {
			joined[ch] = append(joined[ch], subPCM[ch]...)
		}
	}
	for ch := range 2 {
		if len(joined[ch]) != len(origPCM[ch]) {
			t.Fatalf("ch %d len=%d want=%d", ch, len(joined[ch]), len(origPCM[ch]))
		}
		for i := range origPCM[ch] {
			if joined[ch][i] != origPCM[ch][i] {
				t.Fatalf("ch %d sample %d: got=%d want=%d", ch, i, joined[ch][i], origPCM[ch][i])
			}
		}
	}

	// 歌单展开为 3 首且保持曲序。
	items, err := l.st.ListItems(ctx, pl.ID)
	if err != nil || len(items) != 3 || items[0].Title != "初雪" || items[1].Title != "晨光" || items[2].Title != "归途" {
		t.Fatalf("playlist items: %+v %v", items, err)
	}

	// 未变动重扫不重写。
	scan(t, l, 3)
	if l.Status().Last.Added != 0 {
		t.Fatalf("unchanged flac rewritten: added=%d", l.Status().Last.Added)
	}

	// 挪动整个目录并微调第 2 首切点与歌名：ID 保持不变，版本号变化，且复用已存帧索引。
	two := rows[1]
	if err := os.Rename(filepath.Join(d, "A"), filepath.Join(d, "B")); err != nil {
		t.Fatal(err)
	}
	edited := strings.ReplaceAll(strings.ReplaceAll(flacSheet, "晨光", "微光"), "00:01:10", "00:01:12")
	put(t, d, "B/album.cue", []byte(edited))
	scan(t, l, 3)
	movedTwo, ok := l.Track(two.ID)
	if !ok || movedTwo.Title != "微光" || movedTwo.Path != two.Path || movedTwo.Cue.Version == two.Cue.Version {
		t.Fatalf("moved/edited track2: %+v", movedTwo)
	}

	// 删除 CUE 后退回整轨一首，旧首轨 ID 保留。
	if err := os.Remove(filepath.Join(d, "B/album.cue")); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 1)
	if back, ok := l.Track(whole.ID); !ok || back.Path != "B/disc.flac" || back.Cue != nil {
		t.Fatalf("restored whole flac: %+v", back)
	}

	// 损坏的 FLAC（尾字节 CRC-16 错误）与越界 CUE 均不拆，保留整轨并写清原因。
	badFLAC := bytes.Clone(rawFLAC)
	badFLAC[len(badFLAC)-1] ^= 0xFF
	lBad, _ := newLib(t, map[string][]byte{
		"Bad/disc.flac": badFLAC,
		"Bad/disc.cue":  []byte(flacSheet),
		"OOB/disc.flac": rawFLAC,
		"OOB/disc.cue":  []byte(strings.ReplaceAll(flacSheet, "00:02:15", "37:12:00")),
	})
	scan(t, lBad, 2)
	if lBad.Status().Last.Skipped < 2 || !strings.Contains(fmt.Sprint(lBad.Status().Last.SkippedBy), "37:12") {
		t.Fatalf("expected bad flac + oob cue warnings: %+v", lBad.Status().Last)
	}
}

// 1. CUE 里 TITLE 写成“歌手 - 歌名”被索引精简后，播放重建 FLAC 标签仍须使用存下来的原值。
func TestLocalCueFLACCreditedTitleOpens(t *testing.T) {
	ctx := t.Context()
	rawFLAC, origPCM := buildValidFLAC(8000, 2, 16, 1024, 24, nil)
	creditedSheet := "TITLE 静夜\nPERFORMER 远山\nFILE disc.flac WAVE\nTRACK 01 AUDIO\nTITLE \"远山 - 初雪\"\nPERFORMER 远山\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nTITLE \"远山 - 晨光\"\nPERFORMER 远山\nINDEX 01 00:01:00\n"
	l, _ := newLib(t, map[string][]byte{"A/disc.flac": rawFLAC, "A/disc.cue": []byte(creditedSheet)})
	scan(t, l, 2)

	rows := l.index().rows
	if len(rows) != 2 || rows[0].Title != "初雪" || rows[1].Title != "晨光" {
		t.Fatalf("expected credited titles in index, got %+v", rows)
	}
	joined := make([][]int64, 2)
	for _, r := range rows {
		m := l.Media(r.Path)
		if m == nil {
			t.Fatalf("missing media for %+v", r)
		}
		rd, err := m.Open(ctx)
		if err != nil {
			t.Fatalf("open credited flac track %s: %v", r.Title, err)
		}
		b, err := io.ReadAll(m.View(rd, nil, 0))
		rd.Close()
		if err != nil || int64(len(b)) != r.Size {
			t.Fatalf("read credited flac track %s: len=%d want=%d err=%v", r.Title, len(b), r.Size, err)
		}
		_, subPCM, err := mediaflac.DecodeAll(bytes.NewReader(b), int64(len(b)))
		if err != nil {
			t.Fatalf("decode %s: %v", r.Title, err)
		}
		for ch := range 2 {
			joined[ch] = append(joined[ch], subPCM[ch]...)
		}
	}
	for ch := range 2 {
		if !slices.Equal(joined[ch], origPCM[ch]) {
			t.Fatalf("ch %d pcm mismatch", ch)
		}
	}
}

// 2. 连续微调起点（[0,100,200,300] -> [0,110,200,300] -> [0,90,100,200]）不得产出重复虚拟路径；
// 补入的歌不能因为起点碰巧与旧路径相同就接管别人的引用。
func TestLocalCueNoDuplicateVirtualPaths(t *testing.T) {
	makeSheet := func(t1, t2, t3, t4 string) []byte {
		return []byte(fmt.Sprintf(
			"TITLE 辑\nFILE disc.wav WAVE\nTRACK 01 AUDIO\nTITLE 一\nINDEX 01 %s\nTRACK 02 AUDIO\nTITLE 二\nINDEX 01 %s\nTRACK 03 AUDIO\nTITLE 三\nINDEX 01 %s\nTRACK 04 AUDIO\nTITLE 四\nINDEX 01 %s\n",
			t1, t2, t3, t4,
		))
	}
	l, d := newLib(t, map[string][]byte{
		"A/disc.wav": wave(5),
		"A/disc.cue": makeSheet("00:00:00", "00:01:00", "00:02:00", "00:03:00"),
	})
	scan(t, l, 4)

	// 第二轮把第 2 首从 00:01:00 微调到 00:01:10，第 2 首沿用旧路径 @8000.wav。
	put(t, d, "A/disc.cue", makeSheet("00:00:00", "00:01:10", "00:02:00", "00:03:00"))
	scan(t, l, 4)

	oldTwo, oldThree := l.index().rows[1], l.index().rows[2]
	// 第三轮第 3 首占用第 2 首的旧切点。第 4 首仍从原第 3 首的真实起点开始。
	put(t, d, "A/disc.cue", makeSheet("00:00:00", "00:00:65", "00:01:00", "00:02:00"))
	scan(t, l, 4)

	rows := l.index().rows
	if len(rows) != 4 {
		t.Fatalf("expected 4 tracks without overwrite, got %d: %+v", len(rows), rows)
	}
	seen := map[string]bool{}
	var third, fourth store.TrackRow
	for _, r := range rows {
		if seen[r.Path] {
			t.Fatalf("duplicate virtual path %q", r.Path)
		}
		seen[r.Path] = true
		if r.TrackNo == 3 {
			third = r
		} else if r.TrackNo == 4 {
			fourth = r
		}
	}
	if third.Path == oldTwo.Path || third.ID == oldTwo.ID || third.Cue.Local.Start != 8000 {
		t.Fatalf("new track inherited a corrected cut: %+v", third)
	}
	if fourth.Path != oldThree.Path || fourth.ID != oldThree.ID {
		t.Fatalf("unchanged start lost identity: %+v", fourth)
	}
}

// 3. loadFLACIndex 读出旧帧表期间扫描发布了新帧表，旧请求回写缓存不得盖掉新表。
func TestLocalCueFLACCacheStaleReadDoesNotOverwriteNew(t *testing.T) {
	ctx := t.Context()
	raw1, _ := buildValidFLAC(8000, 2, 16, 1024, 24, nil)
	raw2, pcm2 := buildValidFLAC(8000, 2, 16, 1024, 30, nil)
	flacSheet := "TITLE 静夜\nFILE disc.flac WAVE\nTRACK 01 AUDIO\nTITLE 初雪\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nTITLE 晨光\nINDEX 01 00:01:00\n"

	l, d := newLib(t, map[string][]byte{"A/disc.flac": raw1, "A/disc.cue": []byte(flacSheet)})
	scan(t, l, 2)
	oldRow := l.index().rows[0]
	assetID := oldRow.Cue.CacheID
	oldSize, oldMod := oldRow.Cue.Local.Size, oldRow.Cue.Local.Modified
	l.flacCache = flacIndexCache{}

	readOld := make(chan struct{})
	releaseOld := make(chan struct{})
	oldDone := make(chan error, 1)
	go func() {
		_, err := l.loadFLACIndexWith(ctx, assetID, oldSize, oldMod, func(c context.Context, id string) ([]byte, int64, int64, error) {
			raw, sz, mod, err := l.st.CueFrames(c, id)
			close(readOld)
			<-releaseOld
			return raw, sz, mod, err
		})
		oldDone <- err
	}()
	<-readOld

	// 替换整轨为新版（大小和修改时间均不同），扫描发布新帧表到数据库和缓存。
	put(t, d, "A/disc.flac", raw2)
	later := time.Now().Add(5 * time.Second)
	if err := os.Chtimes(filepath.Join(d, "A/disc.flac"), later, later); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 2)

	// 放行旧请求完成回写。
	close(releaseOld)
	if err := <-oldDone; err != nil {
		t.Fatalf("stale loadFLACIndexWith: %v", err)
	}

	// 新版本两首单曲必须都能打开且解码 PCM 与 raw2 完全一致。
	joined := make([][]int64, 2)
	for _, r := range l.index().rows {
		m := l.Media(r.Path)
		rd, err := m.Open(ctx)
		if err != nil {
			t.Fatalf("open new flac track after stale cache put: %v", err)
		}
		b, err := io.ReadAll(m.View(rd, nil, 0))
		rd.Close()
		if err != nil || int64(len(b)) != r.Size {
			t.Fatalf("read new flac track: len=%d want=%d err=%v", len(b), r.Size, err)
		}
		_, subPCM, err := mediaflac.DecodeAll(bytes.NewReader(b), int64(len(b)))
		if err != nil {
			t.Fatalf("decode new flac track: %v", err)
		}
		for ch := range 2 {
			joined[ch] = append(joined[ch], subPCM[ch]...)
		}
	}
	for ch := range 2 {
		if !slices.Equal(joined[ch], pcm2[ch]) {
			t.Fatalf("ch %d pcm mismatch with new flac", ch)
		}
	}
}

// 之前拆过轨的整轨遇到 EIO/ESTALE 等读错时不放进 cs.restore，保留原有单曲；仅标签解析失败仍可恢复。
func TestLocalCueReadErrorKeepsVirtualTracks(t *testing.T) {
	ctx := t.Context()
	l, d := newLib(t, map[string][]byte{"A/disc.wav": wave(3), "A/disc.cue": []byte(sheet)})
	scan(t, l, 2)
	if err := os.Remove(filepath.Join(d, "A/disc.cue")); err != nil {
		t.Fatal(err)
	}

	origRead := readAudioFile
	t.Cleanup(func() { readAudioFile = origRead })
	for _, errno := range []syscall.Errno{syscall.EIO, syscall.ESTALE} {
		readAudioFile = func(p, ext string) (audio.Meta, error) {
			if filepath.Base(p) == "disc.wav" {
				return audio.Meta{}, &os.PathError{Op: "read", Path: p, Err: errno}
			}
			return origRead(p, ext)
		}
		if err := l.Scan(ctx); err != nil {
			t.Fatal(err)
		}
		rows := l.index().rows
		if len(rows) != 2 || rows[0].Cue == nil || rows[1].Cue == nil {
			t.Fatalf("errno %v should keep 2 virtual tracks, got %+v", errno, rows)
		}
	}

	// 文件能正常打开读取、只是头部/标签解析不了时，仍可恢复为整轨。
	readAudioFile = origRead
	put(t, d, "A/disc.wav", []byte("not-a-valid-wav-header"))
	scan(t, l, 1)
	if row, ok := l.ByPath("A/disc.wav"); !ok || row.Cue != nil {
		t.Fatalf("unparseable but readable whole file should restore, got ok=%v row=%+v", ok, row)
	}
}

// 11. CUE 增删曲目且微调起点后，歌单里旧单曲应映射到新切法中包含旧起点的那一首，不全部指到第一首去重丢歌。
func TestLocalCueEditTrackCountKeepsPlaylistTracks(t *testing.T) {
	ctx := t.Context()
	sheet4 := "TITLE 辑\nFILE disc.wav WAVE\nTRACK 01 AUDIO\nTITLE 一\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nTITLE 二\nINDEX 01 00:01:00\nTRACK 03 AUDIO\nTITLE 三\nINDEX 01 00:02:00\nTRACK 04 AUDIO\nTITLE 四\nINDEX 01 00:03:00\n"
	l, d := newLib(t, map[string][]byte{"A/disc.wav": wave(5), "A/disc.cue": []byte(sheet4)})
	scan(t, l, 4)

	rows := l.index().rows
	pl, err := l.st.CreateList(ctx, "增删曲目清单")
	if err != nil {
		t.Fatal(err)
	}
	// 歌单里放入第 1、3、4 首。
	if _, err := l.st.AddListItems(ctx, pl.ID, []store.ListItem{
		{Ref: "lib:" + rows[0].ListPath(), Title: rows[0].Title},
		{Ref: "lib:" + rows[2].ListPath(), Title: rows[2].Title},
		{Ref: "lib:" + rows[3].ListPath(), Title: rows[3].Title},
	}); err != nil {
		t.Fatal(err)
	}

	// 删除第 2 首，并微调第 3、4 首起点：新 3 轨区间分别为 [0, 00:01:60), [00:01:60, 00:02:60), [00:02:60, 00:05:00)。
	// 旧第 3 首起点 00:02:00 落在新第 2 首，旧第 4 首起点 00:03:00 落在新第 3 首。
	sheet3 := "TITLE 辑\nFILE disc.wav WAVE\nTRACK 01 AUDIO\nTITLE 一\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nTITLE 三改\nINDEX 01 00:01:60\nTRACK 03 AUDIO\nTITLE 四改\nINDEX 01 00:02:60\n"
	put(t, d, "A/disc.cue", []byte(sheet3))
	scan(t, l, 3)

	rows3 := l.index().rows
	items, err := l.st.ListItems(ctx, pl.ID)
	if err != nil {
		t.Fatal(err)
	}
	if len(items) != 3 || items[0].Ref != "lib:"+rows3[0].ListPath() || items[1].Ref != "lib:"+rows3[1].ListPath() || items[2].Ref != "lib:"+rows3[2].ListPath() {
		t.Fatalf("expected playlist tracks [一 三改 四改] after track deletion, got %+v", items)
	}

	// 再增加一首并微调起点（3 -> 4 轨）：旧第 2 首（00:01:60）落在新第 2 首，旧第 3 首（00:02:60）落在新第 4 首。
	sheet4b := "TITLE 辑\nFILE disc.wav WAVE\nTRACK 01 AUDIO\nTITLE 一\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nTITLE 二新\nINDEX 01 00:01:40\nTRACK 03 AUDIO\nTITLE 间奏\nINDEX 01 00:02:10\nTRACK 04 AUDIO\nTITLE 四新\nINDEX 01 00:02:50\n"
	put(t, d, "A/disc.cue", []byte(sheet4b))
	scan(t, l, 4)

	rows4 := l.index().rows
	items, err = l.st.ListItems(ctx, pl.ID)
	if err != nil {
		t.Fatal(err)
	}
	if len(items) != 3 || items[0].Ref != "lib:"+rows4[0].ListPath() || items[1].Ref != "lib:"+rows4[1].ListPath() || items[2].Ref != "lib:"+rows4[3].ListPath() {
		t.Fatalf("expected playlist tracks [一 二新 四新] after track insertion, got %+v", items)
	}
}

// 12. 文件夹歌单用绝对路径、大小写不同、或全局唯一文件名引用整轨时，应宽松匹配并展开为单曲。
func TestLocalCueFolderPlaylistLooseMatch(t *testing.T) {
	l, _ := newLib(t, map[string][]byte{
		"A/disc.wav": wave(3),
		"A/disc.cue": []byte(sheet),
		"abs.m3u":    []byte("/vol1/1000/Music/A/disc.wav\n"),
		"case.m3u":   []byte("a/DISC.WAV\n"),
		"P/base.m3u": []byte("disc.wav\n"),
	})
	scan(t, l, 2)

	pls := l.FilePlaylists()
	if len(pls) != 3 {
		t.Fatalf("expected 3 file playlists, got %d: %+v", len(pls), pls)
	}
	for _, pl := range pls {
		if len(pl.Tracks) != 2 || pl.Tracks[0].Title != "日出" || pl.Tracks[1].Title != "月落" {
			t.Fatalf("playlist %s did not expand whole cue track: %+v", pl.Path, pl.Tracks)
		}
	}
}

// 13. 整轨旁边已有部分实体单曲时，未变动重扫应走快路径不重写也不虚报新增；删掉实体单曲后应重新补回虚拟单曲。
func TestLocalCueWithPartialPhysicalSinglesFastPath(t *testing.T) {
	l, d := newLib(t, map[string][]byte{
		"A/disc.wav":    wave(3),
		"A/disc.cue":    []byte(sheet),
		"A/01 - 日出.wav": wave(1),
	})
	scan(t, l, 2)

	// 无变化重扫：不得重写，也不得虚报新增。
	scan(t, l, 2)
	if l.Status().Last.Added != 0 {
		t.Fatalf("unchanged album with partial physical single rewritten: added=%d", l.Status().Last.Added)
	}

	// 删掉实体单曲后重扫：必须识别变化，补回第 1 首虚拟单曲。
	if err := os.Remove(filepath.Join(d, "A/01 - 日出.wav")); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 2)
	for _, r := range l.index().rows {
		if r.Cue == nil {
			t.Fatalf("expected both tracks to be virtual after removing physical single: %+v", r)
		}
	}
}

// 14. 删掉 CUE 后，只要专辑所在目录这次读全了即可恢复整轨，不受同根其他不可读目录拖累；
// 但专辑自己目录有不可读 CUE 时仍不恢复。
func TestLocalCueDeleteCueRestoresDespiteUnrelatedUnreadableDir(t *testing.T) {
	if os.Geteuid() == 0 {
		t.Skip("root ignores chmod 000")
	}
	ctx := t.Context()
	l, d := newLib(t, map[string][]byte{
		"A/Album/disc.wav": wave(3),
		"A/Album/disc.cue": []byte(sheet),
		"A/Keep/disc.wav":  wave(3),
		"A/Keep/disc.cue":  []byte(sheet),
		"A/Other/song.wav": wave(1),
	})
	scan(t, l, 5)
	albumFirst, _ := l.Find("日出", 10)[0], true
	for _, r := range l.index().rows {
		if r.Cue != nil && r.Cue.Local != nil && r.Cue.Local.Path == "A/Album/disc.wav" && r.TrackNo == 1 {
			albumFirst = Match{TrackRow: r}
		}
	}

	// 删掉 A/Album/disc.cue；让 A/Keep/disc.cue 不可读；同时在同根制造无关不可读子目录 A/Other/locked。
	if err := os.Remove(filepath.Join(d, "A/Album/disc.cue")); err != nil {
		t.Fatal(err)
	}
	keepCue := filepath.Join(d, "A/Keep/disc.cue")
	if err := os.Chmod(keepCue, 0o000); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { os.Chmod(keepCue, 0o644) })
	locked := filepath.Join(d, "A/Other/locked")
	if err := os.MkdirAll(locked, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(locked, 0o000); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { os.Chmod(locked, 0o755) })

	if err := l.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	// A/Album 已读全，应退回整轨（保留首轨 ID）；A/Keep 因自身 CUE 不可读，仍保持 2 首虚拟单曲。
	restored, ok := l.Track(albumFirst.ID)
	if !ok || restored.Path != "A/Album/disc.wav" || restored.Cue != nil {
		t.Fatalf("expected A/Album/disc.wav restored to whole track, got ok=%v row=%+v", ok, restored)
	}
	keepVirtual := 0
	for _, r := range l.index().rows {
		if r.Cue != nil && r.Cue.Local != nil && r.Cue.Local.Path == "A/Keep/disc.wav" {
			keepVirtual++
		}
	}
	if keepVirtual != 2 {
		t.Fatalf("expected A/Keep to remain 2 virtual tracks when its cue is unreadable, got %d", keepVirtual)
	}
}

// 15. 三份指向同一音频的 CUE（A != B，B == C）不得让 C 覆盖冲突标记。
func TestLocalCueThreeSheetConflict(t *testing.T) {
	sheetB := strings.ReplaceAll(sheet, "日出", "暮色")
	l, _ := newLib(t, map[string][]byte{
		"A/disc.wav": wave(3),
		"A/a.cue":    []byte(sheet),
		"A/b.cue":    []byte(sheetB),
		"A/c.cue":    []byte(sheetB),
	})
	scan(t, l, 1)
	row, ok := l.ByPath("A/disc.wav")
	if !ok || row.Cue != nil {
		t.Fatalf("expected conflicting 3 cues to keep whole track, got ok=%v row=%+v", ok, row)
	}
	if !strings.Contains(fmt.Sprint(l.Status().Last.SkippedBy), "多份 CUE 内容冲突") {
		t.Fatalf("expected conflict warning, got %+v", l.Status().Last.SkippedBy)
	}
}

// 收藏按“新的在前”倒序展示播放，展开整轨应倒序落库使反转后保持曲序；歌单原样保持曲序；重复执行不变。
func TestLocalCueFavoritesExpandReversedOrder(t *testing.T) {
	ctx := t.Context()
	sheet3 := "TITLE 辑\nFILE disc.wav WAVE\nTRACK 01 AUDIO\nTITLE 一\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nTITLE 二\nINDEX 01 00:01:00\nTRACK 03 AUDIO\nTITLE 三\nINDEX 01 00:02:00\n"
	l, d := newLib(t, map[string][]byte{"A/disc.wav": wave(4)})
	scan(t, l, 1)
	whole, _ := l.ByPath("A/disc.wav")
	fav, err := l.st.Favorites(ctx)
	if err != nil {
		t.Fatal(err)
	}
	pl, err := l.st.CreateList(ctx, "顺序歌单")
	if err != nil {
		t.Fatal(err)
	}
	for _, list := range []store.ListRow{fav, pl} {
		if _, err := l.st.AddListItems(ctx, list.ID, []store.ListItem{
			{Ref: "on:before"},
			{Ref: "lib:" + whole.ListPath()},
			{Ref: "on:after"},
		}); err != nil {
			t.Fatal(err)
		}
	}

	put(t, d, "A/disc.cue", []byte(sheet3))
	scan(t, l, 3)

	rows := l.index().rows
	wantTrackRefs := []string{"lib:" + rows[0].ListPath(), "lib:" + rows[1].ListPath(), "lib:" + rows[2].ListPath()}
	check := func() {
		t.Helper()
		// 收藏反转展示：on:after, 第1首, 第2首, 第3首, on:before
		favItems, err := l.st.ListItems(ctx, fav.ID)
		if err != nil {
			t.Fatal(err)
		}
		slices.Reverse(favItems)
		gotFav := make([]string, len(favItems))
		for i, it := range favItems {
			gotFav[i] = it.Ref
		}
		wantFav := []string{"on:after", wantTrackRefs[0], wantTrackRefs[1], wantTrackRefs[2], "on:before"}
		if !slices.Equal(gotFav, wantFav) {
			t.Fatalf("reversed favorites = %v, want %v", gotFav, wantFav)
		}
		// 歌单原样展示：on:before, 第1首, 第2首, 第3首, on:after
		plItems, err := l.st.ListItems(ctx, pl.ID)
		if err != nil {
			t.Fatal(err)
		}
		gotPL := make([]string, len(plItems))
		for i, it := range plItems {
			gotPL[i] = it.Ref
		}
		wantPL := []string{"on:before", wantTrackRefs[0], wantTrackRefs[1], wantTrackRefs[2], "on:after"}
		if !slices.Equal(gotPL, wantPL) {
			t.Fatalf("playlist = %v, want %v", gotPL, wantPL)
		}
	}
	check()

	// 重复执行 PublishCue / 重扫，收藏和歌单顺序保持不变。
	if err := l.st.PublishCue(ctx, 1, store.CueChange{Replace: map[string][]store.TrackRow{whole.ListPath(): rows}}); err != nil {
		t.Fatal(err)
	}
	check()
}

func TestLocalCueVacatedPath(t *testing.T) {
	for _, mode := range []string{"new", "whole first", "move", "return", "rerip"} {
		t.Run(mode, func(t *testing.T) {
			l, d := newLib(t, map[string][]byte{"other/anchor.mp3": id3("路标", "林原")})
			album := func(folder, title string, seed byte) {
				audio := wave(3)
				audio[80] = seed
				put(t, d, folder+"/disc.wav", audio)
				put(t, d, folder+"/disc.cue", []byte(strings.ReplaceAll(sheet, "日出", title)))
			}
			first := func(title string) store.TrackRow {
				t.Helper()
				for _, r := range l.index().rows {
					if r.Title == title {
						return r
					}
				}
				t.Fatal(title)
				return store.TrackRow{}
			}
			album("CD1", "晨星", 1)
			count := 3
			if mode == "move" {
				album("CD2", "山雨", 2)
				count += 2
			}
			scan(t, l, count)
			old := first("晨星")
			var moved store.TrackRow
			if mode == "move" {
				moved = first("山雨")
			}
			if mode != "rerip" {
				if err := os.RemoveAll(filepath.Join(d, "CD1")); err != nil {
					t.Fatal(err)
				}
				scan(t, l, count-2)
			}
			switch mode {
			case "move":
				if err := os.Rename(filepath.Join(d, "CD2"), filepath.Join(d, "CD1")); err != nil {
					t.Fatal(err)
				}
			case "whole first":
				audio := wave(3)
				audio[80] = 2
				put(t, d, "CD1/disc.wav", audio)
				scan(t, l, 2)
				fallthrough
			case "new":
				album("CD1", "山雨", 2)
			case "return":
				album("CD1", "晨星", 1)
			case "rerip":
				album("CD1", "晨星", 3)
			}
			scan(t, l, 3)
			if mode == "return" || mode == "rerip" {
				if got := first("晨星"); got.ID != old.ID || got.Path != old.Path {
					t.Fatal(old, got)
				}
				return
			}
			got := first("山雨")
			if _, ok := l.Track(old.ID); ok || got.Path == old.Path {
				t.Errorf("replacement inherited absent album: %v -> %v", old, got)
			}
			if mode == "move" && (got.ID != moved.ID || got.Path != moved.Path) {
				t.Errorf("moved album lost identity: %v -> %v", moved, got)
			}
			album("CD3", "晨星", 1)
			scan(t, l, 5)
			if back := first("晨星"); back.ID != old.ID || back.Path != old.Path {
				t.Fatal(old, back)
			}
		})
	}
}
