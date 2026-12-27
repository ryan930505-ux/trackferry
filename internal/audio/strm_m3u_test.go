package audio

import (
	"os"
	"path/filepath"
	"testing"
	"time"
)

func TestParseSTRM(t *testing.T) {
	t.Parallel()
	dir := t.TempDir()

	// 1. 远程 HTTPS 直链（带 UTF-8 BOM 与注释行）
	remotePath := filepath.Join(dir, "周杰伦 - 晴天.flac.strm")
	if err := os.WriteFile(remotePath, []byte("\ufeff# 注释\n\nhttps://cdn.example.invalid/music/song.flac?token=1\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	got, err := ParseSTRM(remotePath)
	if err != nil {
		t.Fatal(err)
	}
	if got.Kind != STRMRemote || got.Target != "https://cdn.example.invalid/music/song.flac?token=1" {
		t.Fatalf("remote strm = %+v", got)
	}
	if f := STRMFormat(remotePath, got.Target); f != "flac" {
		t.Fatalf("format = %q, want flac", f)
	}
	title, artist := FromName("网盘/周杰伦 - 晴天.flac.strm")
	if title != "晴天" || artist != "周杰伦" {
		t.Fatalf("FromName = (%q, %q), want (晴天, 周杰伦)", title, artist)
	}

	// 2. 裸 .strm 无内层后缀，应兜底识别为 "strm"
	barePath := filepath.Join(dir, "夜曲.strm")
	if err := os.WriteFile(barePath, []byte("http://127.0.0.1:19798/dav/track?id=99\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	bare, err := ParseSTRM(barePath)
	if err != nil || bare.Kind != STRMRemote {
		t.Fatalf("bare strm = %+v, %v", bare, err)
	}
	if f := STRMFormat(barePath, bare.Target); f != "strm" {
		t.Fatalf("bare format = %q, want strm", f)
	}

	// 3. 本地相对路径与 Windows 反斜杠
	localPath := filepath.Join(dir, "sub.strm")
	if err := os.WriteFile(localPath, []byte("sub\\track.mp3\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	loc, err := ParseSTRM(localPath)
	if err != nil || loc.Kind != STRMLocal || loc.Target != filepath.Join(dir, "sub", "track.mp3") {
		t.Fatalf("local strm = %+v, %v", loc, err)
	}

	// 4. 非法协议与空文件
	badPath := filepath.Join(dir, "bad.strm")
	if err := os.WriteFile(badPath, []byte("ftp://example.invalid/a.mp3\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := ParseSTRM(badPath); err == nil {
		t.Fatal("expected error for ftp strm")
	}
	emptyPath := filepath.Join(dir, "empty.strm")
	if err := os.WriteFile(emptyPath, []byte("# only comment\n  \n"), 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := ParseSTRM(emptyPath); err == nil {
		t.Fatal("expected error for empty strm")
	}
}

func TestParseM3UContent(t *testing.T) {
	t.Parallel()
	// 1. HLS 媒体分片播放列表
	hlsText := "\ufeff#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:10\n#EXTINF:10.5,\nseg0.ts\n#EXTINF:9.5,\nseg1.ts\n#EXT-X-ENDLIST\n"
	hls, err := ParseM3UContent(hlsText)
	if err != nil {
		t.Fatal(err)
	}
	if hls.Kind != M3UKindHLS {
		t.Fatalf("want HLS kind, got %v", hls.Kind)
	}
	if hls.Duration != 20*time.Second {
		t.Fatalf("duration = %v, want 20s", hls.Duration)
	}
	if len(hls.Entries) != 2 {
		t.Fatalf("entries = %d, want 2", len(hls.Entries))
	}

	// 2. HLS Master 播放列表
	master, err := ParseM3UContent("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=128000\naudio/high.m3u8\n")
	if err != nil || master.Kind != M3UKindHLS {
		t.Fatalf("master = %+v, %v", master, err)
	}

	// 3. 普通 M3U8 歌单
	plText := "#EXTM3U\n#EXTINF:240,周杰伦 - 晴天\n../周杰伦/%E6%99%B4%E5%A4%A9.flac\nC:\\Music\\王菲\\红豆.mp3\n"
	pl, err := ParseM3UContent(plText)
	if err != nil {
		t.Fatal(err)
	}
	if pl.Kind != M3UKindPlaylist || len(pl.Entries) != 2 {
		t.Fatalf("playlist = %+v", pl)
	}
	if got := NormalizePlaylistRef("歌单", pl.Entries[0].Location); got != "周杰伦/晴天.flac" {
		t.Fatalf("norm relative = %q", got)
	}
	if got := NormalizePlaylistRef("歌单", pl.Entries[1].Location); got != "/Music/王菲/红豆.mp3" {
		t.Fatalf("norm windows abs = %q", got)
	}
}
