package library

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"os"
	"path/filepath"
	"reflect"
	"slices"
	"strings"
	"syscall"
	"testing"
	"time"

	"trackferry/internal/store"
)

func box(name string, parts ...[]byte) []byte {
	body := bytes.Join(parts, nil)
	return append(append(binary.BigEndian.AppendUint32(nil, uint32(8+len(body))), name...), body...)
}

// mp4 只有文件头，没有真的画面。
func mp4(secs int, video, audio string, w, h int) []byte {
	mvhd := make([]byte, 100)
	binary.BigEndian.PutUint32(mvhd[12:], 1000)
	binary.BigEndian.PutUint32(mvhd[16:], uint32(secs*1000))
	track := func(kind, codec string, w, h int) []byte {
		if codec == "" {
			return nil
		}
		entry := make([]byte, 78)
		binary.BigEndian.PutUint16(entry[24:], uint16(w))
		binary.BigEndian.PutUint16(entry[26:], uint16(h))
		return box("trak", box("mdia", box("hdlr", make([]byte, 8), []byte(kind), make([]byte, 12)),
			box("minf", box("stbl", box("stsd", []byte{0, 0, 0, 0, 0, 0, 0, 1}, box(codec, entry))))))
	}
	return slices.Concat(box("ftyp", []byte("isom0000")), box("free", make([]byte, 50)), box("mdat", make([]byte, 300)),
		box("moov", box("mvhd", mvhd), track("soun", audio, 0, 0), track("vide", video, w, h)))
}

func ebml(id uint32, parts ...[]byte) []byte {
	head := bytes.TrimLeft(binary.BigEndian.AppendUint32(nil, id), "\x00")
	body := bytes.Join(parts, nil)
	return slices.Concat(head, binary.BigEndian.AppendUint32(nil, 0x10000000|uint32(len(body))), body)
}

func mkv(secs int) []byte {
	return slices.Concat(ebml(ebmlHead, ebml(mkvDocType, []byte("matroska"))),
		// Segment 的长度写成不知道，边录边存的文件就是这样。
		[]byte{0x18, 0x53, 0x80, 0x67, 0x01, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff},
		ebml(mkvInfo, ebml(mkvScale, []byte{0x0f, 0x42, 0x40}), ebml(mkvDuration, binary.BigEndian.AppendUint64(nil, math.Float64bits(float64(secs*1000))))),
		ebml(mkvTracks, ebml(mkvEntry, ebml(mkvCodec, []byte("V_MPEGH/ISO/HEVC")), ebml(mkvPicture, ebml(mkvWidth, []byte{0x0f, 0}), ebml(mkvHeight, []byte{0x08, 0x70}))),
			ebml(mkvEntry, ebml(mkvCodec, []byte("A_AC3")))),
		ebml(mkvCluster, make([]byte, 100)))
}

func TestVideoHead(t *testing.T) {
	t.Parallel()
	dir := t.TempDir()
	read := func(name string, data []byte) (store.VideoRow, error) {
		p := filepath.Join(dir, name)
		if err := os.WriteFile(p, data, 0o644); err != nil {
			t.Fatal(err)
		}
		v := store.VideoRow{Container: videoExts[filepath.Ext(name)]}
		err := readVideoHead(p, &v)
		return v, err
	}
	if v, err := read("a.mp4", mp4(269, "avc1", "mp4a", 1920, 1080)); err != nil || v != (store.VideoRow{Container: "mp4", Video: "h264", Audio: "aac", Width: 1920, Height: 1080, DurationMS: 269000}) {
		t.Fatalf("%+v %v", v, err)
	}
	if v, err := read("a.mov", mp4(10, "hvc1", "ec-3", 3840, 2160)); err != nil || v.Container != "mov" || v.Video != "hevc" || v.Audio != "eac3" {
		t.Fatalf("%+v %v", v, err)
	}
	want := store.VideoRow{Container: "mkv", Video: "hevc", Audio: "ac3", Width: 3840, Height: 2160, DurationMS: 200000}
	if v, err := read("a.mkv", mkv(200)); err != nil || v != want {
		t.Fatalf("%+v %v", v, err)
	}
	if v, err := read("wrong.mp4", mkv(200)); err != nil || v != want { // 后缀写错的按内容认
		t.Fatalf("%+v %v", v, err)
	}
	// 截断、乱写和套娃的都要很快说读不出来，不能崩。
	good := [][]byte{mp4(269, "avc1", "mp4a", 1920, 1080), mkv(200)}
	for n, data := range good {
		name := []string{"cut.mp4", "cut.mkv"}[n]
		for i := range data {
			_, _ = read(name, data[:i])
			bad := bytes.Clone(data)
			bad[i] ^= 0xff
			_, _ = read(name, bad)
		}
	}
	// 箱子比该有的短：后面那个箱子里的字节不能当成时长和宽高。
	junk := box("free", bytes.Repeat([]byte{1}, 60))
	short := slices.Concat(box("ftyp", []byte("isom0000")), box("moov", box("mvhd", make([]byte, 8)), junk, box("trak", box("mdia",
		box("hdlr", make([]byte, 8), []byte("vide"), make([]byte, 12)), box("minf", box("stbl", box("stsd", []byte{0, 0, 0, 0, 0, 0, 0, 1}, box("avc1")), junk))))))
	if v, err := read("short.mp4", short); err != nil || v != (store.VideoRow{Container: "mp4", Video: "h264"}) {
		t.Fatalf("%+v %v", v, err)
	}
	webm := slices.Concat(ebml(ebmlHead, ebml(mkvDocType, []byte("webm\x00\x00"))), ebml(mkvSegment, ebml(mkvTracks, ebml(mkvEntry, ebml(mkvCodec, []byte("V_VP9"))))))
	if v, err := read("a.mkv", webm); err != nil || v.Container != "webm" {
		t.Fatalf("%+v %v", v, err)
	}
	pipe := filepath.Join(dir, "pipe.mp4")
	if err := syscall.Mkfifo(pipe, 0o600); err == nil {
		if err := readVideoHead(pipe, &store.VideoRow{Container: "mp4"}); err == nil { // 打开了就会一直等
			t.Fatal("管道不是视频")
		}
	}
	deep := []byte{}
	for range 2000 {
		deep = box("trak", deep)
	}
	for name, data := range map[string][]byte{"empty.mp4": nil, "text.mp4": []byte(strings.Repeat("hello ", 500)), "deep.mp4": deep, "a.avi": []byte("RIFF0000AVI LIST")} {
		if v, err := read(name, data); err == nil {
			t.Fatalf("%s: %+v", name, v)
		}
	}
}

// 几十 GB 的文件只读开头几块；每个 box 都小、数量极多的，读到上限为止。
func TestVideoHeadIsBounded(t *testing.T) {
	t.Parallel()
	p := filepath.Join(t.TempDir(), "huge.mp4")
	f, err := os.Create(p)
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	head := []byte{0, 0, 0, 1, 'm', 'd', 'a', 't', 0, 0, 0, 8, 0, 0, 0, 0} // 32 GB
	if _, err := f.Write(head); err != nil {
		t.Fatal(err)
	}
	if _, err := f.WriteAt(mp4(269, "avc1", "mp4a", 1920, 1080), 32<<30); err != nil {
		t.Skip("这个磁盘不支持稀疏文件", err)
	}
	v := store.VideoRow{Container: "mp4"}
	if err := readVideoHead(p, &v); err != nil || v.DurationMS != 269000 {
		t.Fatalf("%+v %v", v, err)
	}
	count := &countingReader{r: bytes.NewReader(bytes.Repeat([]byte{0, 0, 0, 8, 'f', 'r', 'e', 'e'}, 4<<20))}
	h := &headFile{r: count, size: 32 << 20, left: headBlocks}
	if err := (&mp4Reader{h: h, v: &v}).walk(0, h.size, 0); err == nil || count.n > headBlocks*headBlock {
		t.Fatal(err, count.n)
	}
}

type countingReader struct {
	r io.ReaderAt
	n int64
}

func (c *countingReader) ReadAt(p []byte, at int64) (int, error) {
	n, err := c.r.ReadAt(p, at)
	c.n += int64(n)
	return n, err
}

// mvNames 是一首歌现在的 MV，文件名不带后缀；手动指定的前面加 *。
func mvNames(t *testing.T, l *Library, song string) []string {
	t.Helper()
	if err := l.ReadVideoHeads(t.Context()); err != nil {
		t.Fatal(err)
	}
	track, ok := at(l, song)
	if !ok {
		t.Fatal("没有这首歌", song)
	}
	mvs, err := l.MVOf(t.Context(), track.ID)
	if err != nil {
		t.Fatal(err)
	}
	_, ids, err := l.MVTracks(t.Context())
	if err != nil || slices.Contains(ids, track.ID) != (len(mvs) > 0) {
		t.Fatal("清单和单首的不一致", ids, mvs, err)
	}
	out := []string{}
	for _, v := range mvs {
		name := v.Name()
		if !v.Auto {
			name = "*" + name
		}
		out = append(out, name)
	}
	return out
}

func wantMV(t *testing.T, l *Library, song string, want ...string) {
	t.Helper()
	if got := mvNames(t, l, song); !slices.Equal(got, append([]string{}, want...)) {
		t.Fatalf("%s 的 MV 是 %q，应是 %q", song, got, want)
	}
}

func TestVideosFollowTheFiles(t *testing.T) {
	t.Parallel()
	const song = "歌手甲/专辑/01 远山.flac"
	clip := mp4(200, "avc1", "mp4a", 1920, 1080)
	l, dir := newLib(t, map[string][]byte{song: flac("远山", "歌手甲", 200), "歌手甲/专辑/01 远山.mp4": clip, "歌手乙 - 夜路.mp4": clip})
	scan(t, l, 1)
	wantMV(t, l, song, "01 远山")
	track, _ := at(l, song)
	first, _ := l.MVOf(t.Context(), track.ID)
	if v := first[0]; v.Video != "h264" || v.Height != 1080 || v.DurationMS != 200000 {
		t.Fatalf("%+v", v)
	}
	scan(t, l, 1) // 没变的不再动
	if again, _ := l.MVOf(t.Context(), track.ID); !reflect.DeepEqual(again, first) {
		t.Fatalf("%+v", again)
	}

	// 改名、换目录、删除。
	mv := filepath.Join(dir, "MV")
	os.Mkdir(mv, 0o755)
	os.Rename(filepath.Join(dir, "歌手甲/专辑/01 远山.mp4"), filepath.Join(mv, "歌手甲 - 远山 1080p.mp4"))
	scan(t, l, 1)
	wantMV(t, l, song, "歌手甲 - 远山 1080p")
	if f, _, err := l.OpenMV(t.Context(), track.ID, first[0].ID); err == nil {
		f.Close()
		t.Fatal("旧编号还能用")
	}
	os.Rename(filepath.Join(mv, "歌手甲 - 远山 1080p.mp4"), filepath.Join(mv, "歌手甲 - 别的.mp4"))
	scan(t, l, 1)
	wantMV(t, l, song)
	os.Rename(filepath.Join(mv, "歌手甲 - 别的.mp4"), filepath.Join(mv, "歌手甲 - 远山.mp4"))
	scan(t, l, 1)
	wantMV(t, l, song, "歌手甲 - 远山")
	os.RemoveAll(mv)
	scan(t, l, 1)
	wantMV(t, l, song)

	// 顶层只有散放的视频、没有散放的歌，也要看到；歌的数量不受影响。
	put(t, dir, "歌手甲 - 远山.mp4", clip)
	scan(t, l, 1)
	wantMV(t, l, song, "歌手甲 - 远山")
	if _, total, _ := l.MVPool(t.Context(), "", 50); total != 2 {
		t.Fatal(total)
	}
	// 换了内容要重新读：两小时的是整场，不配。
	put(t, dir, "歌手甲 - 远山.mp4", append(mp4(7800, "avc1", "mp4a", 1920, 1080), 0, 0, 0, 0))
	scan(t, l, 1)
	wantMV(t, l, song)
	// 只有声音的 mp4 不是 MV。
	put(t, dir, "歌手甲 - 远山.mp4", mp4(200, "", "mp4a", 0, 0))
	scan(t, l, 1)
	wantMV(t, l, song)
}

// 还没读过文件头时不知道多长，先不给，免得把整场演唱会当成 MV。
func TestVideoWaitsForItsHead(t *testing.T) {
	t.Parallel()
	l, _ := newLib(t, map[string][]byte{"a.flac": flac("远山", "歌手甲", 200), "歌手甲 - 远山.mp4": mp4(200, "avc1", "mp4a", 1280, 720)})
	scan(t, l, 1)
	if _, ids, _ := l.MVTracks(t.Context()); len(ids) != 0 {
		t.Fatal(ids)
	}
	wantMV(t, l, "a.flac", "歌手甲 - 远山")
}

func TestReadVideoHeadsKeepsSnapshot(t *testing.T) {
	t.Parallel()
	l, _ := newLib(t, map[string][]byte{"a.flac": flac("远山", "歌手甲", 200), "a.mp4": mp4(200, "avc1", "mp4a", 1280, 720)})
	scan(t, l, 1)
	table, err := l.mvTableNow(t.Context())
	if err != nil || len(table.unread) != 1 {
		t.Fatal(table, err)
	}
	before := slices.Clone(table.unread)
	wantMV(t, l, "a.flac", "a")
	if !slices.Equal(table.unread, before) {
		t.Fatal("读文件头改写了其他读者持有的清单", table.unread)
	}
}

func TestBrokenAndRemoteVideos(t *testing.T) {
	l, _ := newLib(t, map[string][]byte{"a.flac": flac("远山", "歌手甲", 200), "歌手甲 - 远山.mp4": []byte("坏的")})
	scan(t, l, 1)
	wantMV(t, l, "a.flac", "歌手甲 - 远山") // 读不出时长，名字对得上就给

	was := isRemoteFS
	isRemoteFS = func(string) bool { return true }
	defer func() { isRemoteFS = was }()
	// 内容是整场的长度，读了就不会配；还在，说明没有打开过。
	l, _ = newLib(t, map[string][]byte{"a.flac": flac("远山", "歌手甲", 200), "歌手甲 - 远山.mp4": mp4(7800, "avc1", "mp4a", 1280, 720)})
	scan(t, l, 1)
	wantMV(t, l, "a.flac", "歌手甲 - 远山")
	vs, _ := l.st.Videos(t.Context())
	if len(vs) != 1 || vs[0].Head != store.HeadSkipped || vs[0].DurationMS != 0 {
		t.Fatalf("%+v", vs)
	}
}

// 本地的链接指向网盘上的文件，也算网盘。
func TestLinkToRemoteVideo(t *testing.T) {
	cloud := realDir(t.TempDir())
	put(t, cloud, "x.mp4", mp4(7800, "avc1", "mp4a", 1280, 720))
	was := isRemoteFS
	isRemoteFS = func(p string) bool { return strings.HasPrefix(p, cloud) }
	defer func() { isRemoteFS = was }()
	l, dir := newLib(t, map[string][]byte{"a.flac": flac("远山", "歌手甲", 200)})
	if err := os.Symlink(filepath.Join(cloud, "x.mp4"), filepath.Join(dir, "歌手甲 - 远山.mp4")); err != nil {
		t.Skip(err)
	}
	scan(t, l, 1)
	wantMV(t, l, "a.flac", "歌手甲 - 远山")
	if vs, _ := l.st.Videos(t.Context()); len(vs) != 1 || vs[0].Head != store.HeadSkipped {
		t.Fatalf("%+v", vs)
	}
}

// 正在重配时，读清单的先拿上一份，不等。
func TestReadersDoNotWaitForMatching(t *testing.T) {
	t.Parallel()
	l, _ := newLib(t, map[string][]byte{"a.flac": flac("远山", "歌手甲", 200), "歌手甲 - 远山.mp4": mp4(200, "avc1", "mp4a", 1280, 720)})
	scan(t, l, 1)
	wantMV(t, l, "a.flac", "歌手甲 - 远山")
	l.mvs.work.Lock()
	defer l.mvs.work.Unlock()
	l.videosChanged()
	done := make(chan int, 1)
	go func() {
		_, ids, _ := l.MVTracks(context.Background())
		done <- len(ids)
	}()
	select {
	case n := <-done:
		if n != 1 {
			t.Fatal(n)
		}
	case <-time.After(5 * time.Second):
		t.Fatal("被挡住了")
	}
}

func TestMVAccessDuringRematch(t *testing.T) {
	t.Parallel()
	for _, change := range []string{"关闭音源", "移除目录", "更换目录"} {
		t.Run(change, func(t *testing.T) {
			ctx := t.Context()
			l, _ := newLib(t, map[string][]byte{"a.flac": flac("远山", "歌手甲", 200)})
			dir := t.TempDir()
			put(t, dir, "歌手甲 - 远山.mp4", mp4(200, "avc1", "mp4a", 1280, 720))
			if _, err := l.SetMVFolders(ctx, []string{dir}); err != nil {
				t.Fatal(err)
			}
			scan(t, l, 1)
			wantMV(t, l, "a.flac", "歌手甲 - 远山")
			track, _ := at(l, "a.flac")
			if change == "关闭音源" {
				if err := l.SetFolder(ctx, false); err != nil {
					t.Fatal(err)
				}
				if err := l.Load(ctx); err != nil {
					t.Fatal(err)
				}
			} else {
				var dirs []string
				if change == "更换目录" {
					dirs = []string{t.TempDir()}
				}
				if _, err := l.SetMVFolders(ctx, dirs); err != nil {
					t.Fatal(err)
				}
			}
			l.mvs.work.Lock()
			defer l.mvs.work.Unlock()
			if _, ids, err := l.MVTracks(ctx); err != nil || len(ids) != 0 {
				t.Error("旧清单", ids, err)
			}
			if f, _, err := l.OpenMV(ctx, track.ID, 0); !errors.Is(err, ErrNoMV) {
				if f != nil {
					f.Close()
				}
				t.Error("仍能打开旧视频", err)
			}
			if change != "关闭音源" {
				if _, total, err := l.MVPool(ctx, "", 10); err != nil || total != 0 {
					t.Error("还能搜到已移除的视频", total, err)
				}
			}
		})
	}
}

func TestChooseMV(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	clip := mp4(200, "avc1", "mp4a", 1920, 1080)
	l, dir := newLib(t, map[string][]byte{"歌/a.flac": flac("远山", "歌手甲", 200), "MV/歌手甲 - 远山.mp4": clip, "MV/现场片段.mp4": clip})
	scan(t, l, 1)
	const song = "歌/a.flac"
	wantMV(t, l, song, "歌手甲 - 远山")
	id := func() int64 { track, _ := at(l, song); return track.ID }
	pool, _, err := l.MVPool(ctx, "片段", 50)
	if err != nil || len(pool) != 1 {
		t.Fatal(pool, err)
	}
	set := func(v int64) {
		t.Helper()
		if err := l.SetMV(ctx, id(), &v); err != nil {
			t.Fatal(err)
		}
	}
	set(pool[0].ID)
	wantMV(t, l, song, "*现场片段")
	unknown := int64(999)
	if err := l.SetMV(ctx, id(), &unknown); !errors.Is(err, ErrNoMV) {
		t.Fatal(err)
	}

	// 重扫、重启、文件丢了又回来，选择都在；丢了的时候先用自动配的。
	scan(t, l, 1)
	wantMV(t, l, song, "*现场片段")
	l = New(dir, l.st, l.log)
	scan(t, l, 1)
	wantMV(t, l, song, "*现场片段")
	away := filepath.Join(t.TempDir(), "x.mp4")
	os.Rename(filepath.Join(dir, "MV/现场片段.mp4"), away)
	scan(t, l, 1)
	wantMV(t, l, song, "歌手甲 - 远山")
	os.Rename(away, filepath.Join(dir, "MV/现场片段.mp4"))
	scan(t, l, 1)
	wantMV(t, l, song, "*现场片段")
	// 歌的编号换了也认得。
	if err := l.st.DropTracks(ctx, []int64{id()}); err != nil {
		t.Fatal(err)
	}
	old := id()
	l = New(dir, l.st, l.log)
	scan(t, l, 1)
	if id() == old {
		t.Fatal("编号没有换")
	}
	wantMV(t, l, song, "*现场片段")

	set(0)
	wantMV(t, l, song)
	scan(t, l, 1)
	wantMV(t, l, song)
	if err := l.SetMV(ctx, id(), nil); err != nil {
		t.Fatal(err)
	}
	wantMV(t, l, song, "歌手甲 - 远山")
}

func TestMVFolders(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	clip := mp4(200, "avc1", "mp4a", 1920, 1080)
	l, main := newLib(t, map[string][]byte{"歌/a.flac": flac("远山", "歌手甲", 200), "MV/b.mp4": clip})
	scan(t, l, 1)
	const song = "歌/a.flac"
	mv := t.TempDir()
	put(t, mv, "歌手甲/远山.mp4", clip)
	put(t, mv, "歌手甲/远山.flac", flac("远山", "歌手甲", 200)) // 里面的歌不收
	set := func(want []string, raw ...string) {
		t.Helper()
		covered, err := l.SetMVFolders(ctx, raw)
		if err != nil || !slices.Equal(covered, want) {
			t.Fatalf("%q：%q %v", raw, covered, err)
		}
	}
	for _, bad := range [][]string{{""}, {"MV"}, {"/etc"}, {mv + "/none"}} {
		if _, err := l.SetMVFolders(ctx, bad); err == nil {
			t.Fatalf("%q 应该拒绝", bad)
		}
	}
	// 已经会自动找的、和名单里别的重叠的，不单独存，也不耽误其余的。
	inner := filepath.Join(mv, "歌手甲")
	for _, c := range []struct{ raw, covered []string }{
		{[]string{main, mv}, []string{main}},
		{[]string{filepath.Join(main, "MV"), mv}, []string{filepath.Join(main, "MV")}},
		{[]string{mv, inner, mv}, []string{inner}},
		{[]string{inner, mv + "/"}, []string{inner}},
	} {
		set(c.covered, c.raw...)
		if dirs, _ := l.mvFolders(ctx); !slices.Equal(dirs, []string{mv}) {
			t.Fatalf("%q 存成了 %q", c.raw, dirs)
		}
	}
	scan(t, l, 1)
	wantMV(t, l, song, "远山")
	added, auto, err := l.MVFolders(ctx)
	if err != nil || !slices.Equal(added, []MVFolder{{Dir: mv, Videos: 1}}) || !slices.Equal(auto, []MVFolder{{Dir: main, Videos: 1}}) {
		t.Fatalf("%+v %+v %v", added, auto, err)
	}
	track, _ := at(l, song)
	f, _, err := l.OpenMV(ctx, track.ID, 0)
	if err != nil {
		t.Fatal(err)
	}
	f.Close()

	// 整个空了先留着；移除文件夹就没有了；选择按完整路径记，加回来还在。
	pool, _, _ := l.MVPool(ctx, "远山", 50)
	if err := l.SetMV(ctx, track.ID, &pool[0].ID); err != nil {
		t.Fatal(err)
	}
	away := filepath.Join(t.TempDir(), "歌手甲")
	os.Rename(filepath.Join(mv, "歌手甲"), away)
	scan(t, l, 1)
	wantMV(t, l, song, "*远山")
	if f, _, err := l.OpenMV(ctx, track.ID, 0); !errors.Is(err, ErrNoMV) {
		f.Close()
		t.Fatal(err)
	}
	os.Rename(away, filepath.Join(mv, "歌手甲"))
	set([]string{})
	wantMV(t, l, song)
	scan(t, l, 1)
	if vs, _ := l.st.Videos(ctx); len(vs) != 1 {
		t.Fatalf("%+v", vs)
	}
	set([]string{}, mv)
	scan(t, l, 1)
	wantMV(t, l, song, "*远山")
}

// serverLib 是用音乐服务器当曲库的，歌手都是「乙」；音乐文件夹没有打开。
func serverLib(t *testing.T, files map[string][]byte, titles ...string) (*Library, string) {
	t.Helper()
	l, dir := newLib(t, files)
	l.Servers = []Server{&fakeServer{linked: true, titles: titles}}
	if err := l.Linked(t.Context(), KindNavidrome); err != nil {
		t.Fatal(err)
	}
	if err := l.SetFolder(t.Context(), false); err != nil {
		t.Fatal(err)
	}
	return l, dir
}

// 用音乐服务器当曲库时，音乐文件夹和另加的文件夹里的视频也自动找；里面的歌不进曲库，同步结果不变。
func TestMusicFolderVideosWithServerLibrary(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	clip := mp4(200, "avc1", "mp4a", 1920, 1080)
	l, main := serverLib(t, map[string][]byte{"乙/专辑/01 本地才有.flac": flac("本地才有", "乙", 200), "歌单.m3u": []byte("乙/专辑/01 本地才有.flac")}, "远山", "夜路", "海风")
	scan(t, l, 3)
	before, version := *l.Status().Last, l.IndexVersion()
	put(t, main, "乙 - 远山.mp4", clip)
	put(t, main, "乙/夜路.mp4", clip)
	put(t, main, "@eaDir/乙 - 海风.mp4", clip)
	extra := t.TempDir()
	put(t, extra, "现场/乙 - 海风 (Live).mp4", clip)
	put(t, extra, "MV/乙 - 海风 4K.mp4", clip)
	put(t, extra, "a.flac", flac("另加的歌", "乙", 200))
	if _, err := l.AddFolder(ctx, extra); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 3)
	wantMV(t, l, "nd:a", "乙 - 远山")
	wantMV(t, l, "nd:b", "夜路")
	wantMV(t, l, "nd:c", "乙 - 海风 4K")
	after := *l.Status().Last
	before.StartedMS, before.FinishedMS, before.Added, after.StartedMS, after.FinishedMS = 0, 0, 0, 0, 0
	if !reflect.DeepEqual(before, after) || l.IndexVersion() != version || len(l.FilePlaylists()) != 0 || l.Status().EmptySince != 0 {
		t.Fatalf("找视频影响了曲库：\n%+v\n%+v", before, after)
	}
	rows, _, err := l.st.TrackSnapshot(ctx)
	if err != nil || len(rows) != 3 {
		t.Fatal("音乐文件夹里的歌进了数据库", len(rows), err)
	}
	if _, auto, err := l.MVFolders(ctx); err != nil || !slices.Equal(auto, []MVFolder{{Dir: main, Videos: 2}, {Dir: extra, Videos: 2}}) {
		t.Fatalf("%+v %v", auto, err)
	}

	os.Remove(filepath.Join(main, "乙 - 远山.mp4"))
	os.RemoveAll(filepath.Join(main, "乙"))
	scan(t, l, 3)
	wantMV(t, l, "nd:a")
	wantMV(t, l, "nd:b")
}

// 音乐文件夹当不当曲库来回切换：同一个视频还是同一个编号，手选的不丢。
func TestSwitchingTheFolderSourceKeepsVideos(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	clip := mp4(200, "avc1", "mp4a", 1920, 1080)
	l, main := serverLib(t, map[string][]byte{"歌/a.flac": flac("别的", "丙", 200), "散放.mp4": clip, "MV/乙 - 远山.mp4": clip}, "远山")
	extra := t.TempDir()
	put(t, extra, "手选.mp4", clip)
	if _, err := l.AddFolder(ctx, extra); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 1)
	wantMV(t, l, "nd:a", "乙 - 远山")
	before, _ := l.st.Videos(ctx)
	pool, _, _ := l.MVPool(ctx, "手选", 50)
	track, _ := at(l, "nd:a")
	if len(before) != 3 || len(pool) != 1 {
		t.Fatalf("%+v %+v", before, pool)
	}
	if err := l.SetMV(ctx, track.ID, &pool[0].ID); err != nil {
		t.Fatal(err)
	}
	for _, on := range []bool{true, false, true, false} {
		if err := l.SetFolder(ctx, on); err != nil {
			t.Fatal(err)
		}
		songs := 1
		if on {
			songs = 2
		}
		scan(t, l, songs)
		wantMV(t, l, "nd:a", "*手选")
		vs, _ := l.st.Videos(ctx)
		if len(vs) != len(before) {
			t.Fatalf("%+v", vs)
		}
		for i := range vs {
			if vs[i].ID != before[i].ID || vs[i].Path != before[i].Path || vs[i].Root != before[i].Root {
				t.Fatalf("%+v\n%+v", vs[i], before[i])
			}
		}
	}

	// 共享掉线、整个空了：先留着，回来照旧；读不到时也不删。
	away := filepath.Join(t.TempDir(), "main")
	if err := os.Rename(main, away); err != nil {
		t.Fatal(err)
	}
	for _, empty := range []bool{false, true} {
		if empty {
			os.Mkdir(main, 0o755)
		}
		scan(t, l, 1)
		if vs, _ := l.st.Videos(ctx); len(vs) != len(before) {
			t.Fatalf("空=%v 误删了 %+v", empty, vs)
		}
	}
	if l.Status().EmptySince != 0 {
		t.Fatal("歌曲没有掉线")
	}
	// 一直空着，满了时间才清掉。
	long := fmt.Sprint(time.Now().Add(-EmptyGrace - time.Hour).UnixMilli())
	if err := l.st.SetSetting(ctx, settingEmptySince+"."+main, long); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 1)
	if vs, _ := l.st.Videos(ctx); len(vs) != 1 {
		t.Fatalf("%+v", vs)
	}
	os.Remove(main)
	os.Rename(away, main)
	scan(t, l, 1)
	wantMV(t, l, "nd:a", "*手选")
}

// 只找配置过或挂载进来的音乐文件夹。
func TestWhichMusicFoldersAreSearched(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	clip := mp4(200, "avc1", "mp4a", 1920, 1080)
	l, main := serverLib(t, map[string][]byte{"乙 - 远山.mp4": clip}, "远山")
	sub := filepath.Join(main, "MV")
	put(t, sub, "乙 - 远山 4K.mp4", clip)
	why := FolderNotDocker // 直接安装，在配置里写了音乐文件夹
	l.FolderBlock = func() string { return why }
	auto := func(want ...MVFolder) {
		t.Helper()
		if _, got, err := l.MVFolders(ctx); err != nil || !slices.Equal(got, want) {
			t.Fatalf("%s：%+v，应是 %+v %v", why, got, want, err)
		}
	}
	scan(t, l, 1)
	wantMV(t, l, "nd:a", "乙 - 远山", "乙 - 远山 4K")
	auto(MVFolder{Dir: main, Videos: 2})

	// 没有挂载：不扫，设置页提示挂载；这时单独加一个 MV 文件夹照样有用。
	why = FolderMissing
	if covered, err := l.SetMVFolders(ctx, []string{sub}); err != nil || len(covered) != 0 {
		t.Fatal(covered, err)
	}
	scan(t, l, 1)
	wantMV(t, l, "nd:a", "乙 - 远山 4K")
	auto(MVFolder{Dir: main, Error: "missing"})
	why = FolderUnconfigured
	l.videosChanged()
	wantMV(t, l, "nd:a", "乙 - 远山 4K")
	auto()

	for _, c := range []struct{ dir, want string }{{"/", ""}, {"/etc", ""}, {"", ""}, {main, main}} {
		l.dir, why = c.dir, FolderNotDocker
		if got := l.musicFolder(false); got != c.want {
			t.Fatalf("%q 会扫 %q", c.dir, got)
		}
	}
	link := filepath.Join(t.TempDir(), "音乐")
	if err := os.Symlink("/usr", link); err != nil {
		t.Skip(err)
	}
	if l.dir = link; l.musicFolder(false) != "" {
		t.Fatal("链接指向系统目录")
	}
}

// 视频和另加的文件夹、换主文件夹。
func TestVideosOfExtraAndSwitchedFolders(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	clip := mp4(200, "avc1", "mp4a", 1920, 1080)
	l, main := newLib(t, map[string][]byte{"歌/a.flac": flac("远山", "歌手甲", 200), "MV/歌手甲 - 远山.mp4": clip})
	other := filepath.Join(t.TempDir(), "另一处")
	put(t, other, "MV/歌手甲 - 远山 4K.mkv", mkv(200))
	added, err := l.AddFolder(ctx, other)
	if err != nil {
		t.Fatal(err)
	}
	scan(t, l, 1)
	const song = "歌/a.flac"
	wantMV(t, l, song, "歌手甲 - 远山", "歌手甲 - 远山 4K") // 各端都能放的在前
	if err := l.RemoveFolder(ctx, added.Name); err != nil {
		t.Fatal(err)
	}
	wantMV(t, l, song, "歌手甲 - 远山")

	next := t.TempDir()
	put(t, next, "歌/a.flac", flac("远山", "歌手甲", 200))
	if err := l.SwitchDir(ctx, next, next, nil); err != nil {
		t.Fatal(err)
	}
	if vs, _ := l.st.Videos(ctx); len(vs) != 0 {
		t.Fatalf("换了文件夹还留着旧的视频 %+v", vs)
	}
	scan(t, l, 1)
	wantMV(t, l, song)
	if err := l.SwitchDir(ctx, main, main, nil); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 1)
	wantMV(t, l, song, "歌手甲 - 远山")
	// 整个空了先留着，和歌一样；一个目录没了就删。
	os.RemoveAll(filepath.Join(main, "MV"))
	scan(t, l, 1)
	wantMV(t, l, song)
}

func TestOpenMVStaysInside(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	l, dir := newLib(t, map[string][]byte{"歌/a.flac": flac("远山", "歌手甲", 200), "MV/歌手甲 - 远山.mp4": mp4(200, "avc1", "mp4a", 1920, 1080)})
	scan(t, l, 1)
	wantMV(t, l, "歌/a.flac", "歌手甲 - 远山")
	track, _ := at(l, "歌/a.flac")
	p := filepath.Join(dir, "MV/歌手甲 - 远山.mp4")
	secret := filepath.Join(t.TempDir(), "secret.txt")
	os.WriteFile(secret, []byte("x"), 0o600)
	os.Remove(p)
	if err := os.Symlink(secret, p); err != nil {
		t.Skip(err)
	}
	if _, _, err := l.OpenMV(ctx, track.ID, 0); !errors.Is(err, ErrNoMV) {
		t.Fatal("视频换成了指向别的文件的链接", err)
	}
	for _, bad := range []store.VideoRow{{Path: "../x.mp4", Root: "MV"}, {Path: "MV/x.txt", Root: "MV"}, {Path: "/vol1/MV/../../etc/x.mp4", Root: "/vol1/MV"}, {Path: "/etc/x.mp4", Root: "/vol1/MV"}} {
		if p, ok := l.videoFile(bad); ok {
			t.Fatal(p)
		}
	}
}

// 没有视频时，曲库、同步记录和扫描报告与只有歌时逐项一致，也不往新表里写。
func TestNoVideosChangeNothing(t *testing.T) {
	t.Parallel()
	files := map[string][]byte{"歌手甲/a.flac": flac("远山", "歌手甲", 200), "歌手甲/b.mp3": id3("夜路", "歌手乙"), "歌手甲/c.ape": []byte("x"), "歌手甲/readme.txt": []byte("x")}
	// 加这个功能之前的程序，对同样的文件给出的报告。
	const wantReport = `{"started_ms":0,"added":2,"removed":0,"source":"files","skipped":1,"skipped_by":{"format":1},"skipped_some":{"format":["c.ape"]},"roots":[{"name":"歌手甲","tracks":2,"by_name":0,"unreadable":0,"damaged":0,"samples":[]}]}`
	run := func(extra map[string][]byte) (Report, []store.TrackRow, int64) {
		all := map[string][]byte{}
		for _, m := range []map[string][]byte{files, extra} {
			for k, v := range m {
				all[k] = v
			}
		}
		l, dir := newLib(t, all)
		when := time.UnixMilli(1700000000000)
		for name := range all {
			os.Chtimes(filepath.Join(dir, name), when, when)
		}
		scan(t, l, 2)
		rep := *l.Status().Last
		rep.StartedMS, rep.FinishedMS = 0, 0
		return rep, l.index().rows, l.IndexVersion()
	}
	rep, rows, version := run(nil)
	raw, _ := json.Marshal(rep)
	if string(raw) != wantReport {
		t.Fatal(string(raw))
	}
	rep2, rows2, version2 := run(map[string][]byte{"歌手甲/a.mp4": mp4(200, "avc1", "mp4a", 1920, 1080)})
	if !reflect.DeepEqual(rep, rep2) || !reflect.DeepEqual(rows, rows2) || version != version2 {
		t.Fatalf("视频影响了歌曲：\n%+v\n%+v", rep, rep2)
	}
}

func TestServerMVChoiceFollowsExtra(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	l, main := serverLib(t, nil, "远山")
	scan(t, l, 1)
	extra := filepath.Join(t.TempDir(), "合集")
	put(t, extra, "手选.mp4", mp4(200, "avc1", "mp4a", 1280, 720))
	first, err := l.AddFolder(ctx, extra)
	if err != nil {
		t.Fatal(err)
	}
	scan(t, l, 1)
	track, _ := at(l, "nd:a")
	pool, _, err := l.MVPool(ctx, "手选", 1)
	if err != nil || len(pool) != 1 {
		t.Fatal(pool, err)
	}
	if err := l.SetMV(ctx, track.ID, &pool[0].ID); err != nil {
		t.Fatal(err)
	}
	if err := l.Load(ctx); err != nil {
		t.Fatal(err)
	}
	wantMV(t, l, "nd:a", "*手选")
	if err := l.RemoveFolder(ctx, first.Name); err != nil {
		t.Fatal(err)
	}
	wantMV(t, l, "nd:a")
	if err := os.Mkdir(filepath.Join(main, first.Name), 0o755); err != nil {
		t.Fatal(err)
	}
	second, err := l.AddFolder(ctx, extra)
	if err != nil || second.Name == first.Name {
		t.Fatal(second, err)
	}
	scan(t, l, 1)
	wantMV(t, l, "nd:a", "*手选")
}

func TestMVParentSkipsMusic(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	clip := mp4(200, "avc1", "mp4a", 1280, 720)
	l, main := serverLib(t, map[string][]byte{"MV/主.mp4": clip}, "远山")
	parent := filepath.Dir(main)
	extra := filepath.Join(parent, "另加")
	put(t, extra, "内层/另.mp4", clip)
	put(t, parent, "其他/乙 - 远山.mp4", clip)
	link := func(path, target string) string {
		t.Helper()
		name := filepath.Join(parent, path)
		if err := os.Symlink(target, name); err != nil {
			t.Fatal(err)
		}
		return name
	}
	if _, err := l.AddFolder(ctx, link("音乐链接", extra)); err != nil {
		t.Fatal(err)
	}
	link("主目录链接", main)
	link("内层链接", filepath.Join(extra, "内层"))
	link("视频链接.mp4", filepath.Join(main, "MV/主.mp4"))
	link("乙 - 远山.mp4", filepath.Join(parent, "其他/乙 - 远山.mp4"))
	other := filepath.Join(parent, "其他")
	covered, err := l.SetMVFolders(ctx, []string{other, parent, main, extra})
	if err != nil || !slices.Equal(covered, []string{other, main, extra}) {
		t.Fatal(covered, err)
	}
	for _, on := range []bool{false, true} {
		if err := l.SetFolder(ctx, on); err != nil {
			t.Fatal(err)
		}
		scan(t, l, 1)
		wantMV(t, l, "nd:a", "乙 - 远山")
		added, auto, err := l.MVFolders(ctx)
		if err != nil || !slices.Equal(added, []MVFolder{{Dir: parent, Videos: 1}}) || len(auto) != 2 || auto[0].Videos != 1 || auto[1].Videos != 1 {
			t.Fatal(added, auto, err)
		}
		if vs, err := l.st.Videos(ctx); err != nil || len(vs) != 3 {
			t.Fatal(vs, err)
		}
	}
}

type failingServer struct {
	fakeServer
	err error
}

func (f *failingServer) Rows(ctx context.Context, page, size int) ([]Row, int, error) {
	if f.err != nil {
		return nil, 0, f.err
	}
	return f.fakeServer.Rows(ctx, page, size)
}

func TestMVScanningStopsOnErrorAndEmpty(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	l, _ := newLib(t, map[string][]byte{"a.flac": flac("远山", "歌手甲", 200)})
	srv := &failingServer{fakeServer: fakeServer{linked: true, titles: []string{"云海"}}, err: errors.New("boom")}
	l.Servers = []Server{srv}
	if err := l.Linked(ctx, KindNavidrome); err != nil {
		t.Fatal(err)
	}
	if err := l.SetFolder(ctx, false); err != nil {
		t.Fatal(err)
	}
	if l.MVScanning() {
		t.Fatal("初始不应在扫描")
	}
	if err := l.Scan(ctx); err == nil {
		t.Fatal("应返回服务器同步错误")
	}
	if l.MVScanning() {
		t.Fatal("扫描出错后不应一直处于 scanning")
	}
	srv.err = nil
	if err := l.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	if l.MVScanning() {
		t.Fatal("扫完为空后不应处于 scanning")
	}
}

func TestDeployKeepsManualMVFolders(t *testing.T) {
	t.Parallel()
	for _, parent := range []bool{false, true} {
		t.Run(map[bool]string{false: "same", true: "parent"}[parent], func(t *testing.T) {
			ctx := t.Context()
			l, _ := newLib(t, nil)
			a, b := filepath.Join(t.TempDir(), "manual"), t.TempDir()
			put(t, a, "video.mp4", mp4(200, "avc1", "mp4a", 1280, 720))
			deploy := a
			if parent {
				deploy = filepath.Dir(a)
			}
			save := func(dirs ...string) {
				t.Helper()
				if _, err := l.SetMVFolders(ctx, dirs); err != nil {
					t.Fatal(err)
				}
			}
			setDeploy := func(dir string) {
				t.Helper()
				if err := l.SetDeployMVDir(dir); err != nil {
					t.Fatal(err)
				}
			}
			save(a)
			setDeploy(deploy)
			// Clients PUT the full list except for entries marked deploy.
			folders, _, err := l.MVFolders(ctx)
			if err != nil {
				t.Fatal(err)
			}
			var custom []string
			for _, f := range folders {
				if !f.Deploy {
					custom = append(custom, f.Dir)
				}
			}
			save(append(custom, b)...)
			if active := l.activeMVFolders(ctx); !slices.Equal(active, []string{deploy, b}) {
				t.Fatalf("covered directory still scanned separately: %v", active)
			}
			setDeploy("")
			scan(t, l, 0)
			folders, _, err = l.MVFolders(ctx)
			if err != nil || !slices.Equal(folders, []MVFolder{{Dir: a, Videos: 1}, {Dir: b, Error: "empty"}}) {
				t.Fatalf("manual directories after removing deployment: %+v %v", folders, err)
			}
			if parent {
				setDeploy(deploy)
			} // a visible child can still be removed explicitly
			save(b)
			setDeploy("")
			if dirs, err := l.mvFolders(ctx); err != nil || !slices.Equal(dirs, []string{b}) {
				t.Fatal(dirs, err)
			}
		})
	}
}

func TestDeployMVDir(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	clip := mp4(200, "avc1", "mp4a", 1920, 1080)
	l, _ := newLib(t, map[string][]byte{"歌/a.flac": flac("远山", "歌手甲", 200)})
	scan(t, l, 1)
	// 老用户没设 TRACKFERRY_MV_DIR：列表为空、行为不变。
	if added, _, err := l.MVFolders(ctx); err != nil || len(added) != 0 {
		t.Fatalf("未设置时不应有 MV 文件夹：%v %+v", err, added)
	}
	// 目录不存在时报错且不启用，不影响已有状态。
	if err := l.SetDeployMVDir(filepath.Join(t.TempDir(), "missing")); err == nil {
		t.Fatal("不存在的目录不应生效")
	}
	// 填了有效目录后生效，并标明 deploy；网页另加、移除其他目录互不影响。
	deployDir := filepath.Join(t.TempDir(), "install-mv")
	put(t, deployDir, "歌手甲 - 远山.mp4", clip)
	if err := l.SetDeployMVDir(deployDir); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 1)
	wantMV(t, l, "歌/a.flac", "歌手甲 - 远山")
	added, _, err := l.MVFolders(ctx)
	if err != nil || len(added) != 1 || added[0].Dir != deployDir || !added[0].Deploy || added[0].Videos != 1 {
		t.Fatalf("安装指定的 MV 文件夹返回不对：%v %+v", err, added)
	}
	extraDir := filepath.Join(t.TempDir(), "web-mv")
	put(t, extraDir, "歌手甲 - 远山 4K.mkv", mkv(200))
	if covered, err := l.SetMVFolders(ctx, []string{deployDir, extraDir}); err != nil || len(covered) != 1 || covered[0] != deployDir {
		t.Fatalf("重复提交安装目录应标为 covered：%v %+v", err, covered)
	}
	scan(t, l, 1)
	wantMV(t, l, "歌/a.flac", "歌手甲 - 远山", "歌手甲 - 远山 4K")
	if _, err := l.SetMVFolders(ctx, []string{}); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 1)
	wantMV(t, l, "歌/a.flac", "歌手甲 - 远山")
}
