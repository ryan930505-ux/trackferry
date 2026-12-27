package library

import (
	"context"
	"fmt"
	"path"
	"strings"
	"testing"

	"trackferry/internal/feiniu"
)

func TestFolderIDAndPathCleaning(t *testing.T) {
	t.Parallel()
	if got := FolderID("", ""); got != FolderRootAll {
		t.Fatalf("root all = %q", got)
	}
	if got := FolderID(KindFeiniu, ""); got != "fld:feiniu:root" {
		t.Fatalf("source root = %q", got)
	}
	id1 := FolderID(KindFeiniu, "有声书/三体")
	id2 := FolderID(KindFeiniu, "有声书/三体")
	if id1 != id2 || len(id1) != len("fld:feiniu:")+12 {
		t.Fatalf("unexpected folder id: %q", id1)
	}

	dirs, file, ok := cleanFolderFilePath(`D:\Music\有声书\第2章\01.flac`)
	if !ok || file != "01.flac" || len(dirs) != 3 || dirs[0] != "Music" || dirs[2] != "第2章" {
		t.Fatalf("windows path: dirs=%v file=%q ok=%v", dirs, file, ok)
	}
	if _, _, ok := cleanFolderFilePath("../secret/a.mp3"); ok {
		t.Fatal("path traversal must be rejected")
	}
}

func TestFolderTreeSingleRemoteSourceStripsCommonPrefixAndSorts(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	l, _ := newLib(t, nil)
	s1 := song(1, "第10集", "演播", "/vol1/1000/音乐/有声书/三体/10_第10集.flac")
	s1.CoverID = "c10"
	s2 := song(2, "第2集", "演播", "/vol1/1000/音乐/有声书/三体/2_第2集.flac")
	s2.CoverID = "c2"
	s3 := song(3, "晴天", "周杰伦", "/vol1/1000/音乐/华语/周杰伦/晴天.flac")
	s3.CoverID = "c3"
	fn := &fakeRemote{
		linked: true,
		songs:  []feiniu.Song{s1, s2, s3},
		total:  3,
	}
	l.Servers = []Server{Feiniu{fn}}
	if err := l.SetFeiniu(ctx, true); err != nil {
		t.Fatal(err)
	}
	if err := l.SetFolder(ctx, false); err != nil {
		t.Fatal(err)
	}
	if err := l.Scan(ctx); err != nil {
		t.Fatal(err)
	}

	tree := l.FolderTree()
	if !tree.Available || tree.MultiSource || tree.RootID != FolderID(KindFeiniu, "") {
		t.Fatalf("tree header = %+v", tree)
	}
	root, ok := l.Folder("", "", "")
	if !ok || len(root.Children) != 2 {
		t.Fatalf("root = %+v ok=%v", root, ok)
	}
	// 公共前缀 /vol1/1000/音乐 已被自动剥离，顶层直接看到 华语 和 有声书。
	names := []string{root.Children[0].Name, root.Children[1].Name}
	if !(names[0] == "华语" && names[1] == "有声书" || names[0] == "有声书" && names[1] == "华语") {
		t.Fatalf("unexpected top children: %v", names)
	}

	threeBodyID := FolderID(KindFeiniu, "有声书/三体")
	detail, ok := l.Folder(threeBodyID, "", "")
	if !ok {
		t.Fatal("三体 folder missing")
	}
	if len(detail.Tracks) != 2 || detail.Tracks[0].Title != "第2集" || detail.Tracks[1].Title != "第10集" {
		t.Fatalf("natural filename order failed: %+v", detail.Tracks)
	}
	if len(detail.Breadcrumbs) != 3 || detail.Breadcrumbs[1].Name != "有声书" || detail.Breadcrumbs[2].Name != "三体" {
		t.Fatalf("breadcrumbs = %+v", detail.Breadcrumbs)
	}

	// 封面冒泡到纯分类目录「有声书」。
	audiobook, ok := l.Folder(FolderID(KindFeiniu, "有声书"), "", "")
	if !ok || audiobook.Folder.Cover == "" || audiobook.Folder.DirectTracks != 0 || audiobook.Folder.TotalTracks != 2 {
		t.Fatalf("audiobook folder = %+v", audiobook.Folder)
	}
	// 递归播放纯分类目录。
	_, rec, ok := l.FolderTracks(audiobook.Folder.ID, true, "")
	if !ok || len(rec) != 2 || rec[0].Title != "第2集" {
		t.Fatalf("recursive tracks = %+v", rec)
	}

	// 排除父目录「有声书」自动向下继承到子目录曲目。
	l.SetRandomExcludedFolders(map[string]bool{audiobook.Folder.ID: true})
	ids := l.RandomIDs(10)
	if len(ids) != 1 {
		t.Fatalf("expected only 1 non-excluded track, got %v", ids)
	}
	tr, _ := l.Track(ids[0])
	if tr.Title != "晴天" {
		t.Fatalf("expected 晴天, got %q", tr.Title)
	}

	// 脱敏同步信息不含 /vol1/1000/音乐 前缀。
	primary, alts, ok := l.TrackFolderInfo(detail.Tracks[0].ID)
	if !ok || len(alts) != 0 || primary.SourceKind != KindFeiniu || primary.FolderRel != "有声书/三体/2_第2集.flac" {
		t.Fatalf("track folder ref = %+v alts=%+v ok=%v", primary, alts, ok)
	}
}

func TestFolderTreeMultiSourceAndTwins(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	l, _ := newLib(t, map[string][]byte{
		"现场/晴天.mp3": id3("晴天", "周杰伦"),
		"独有/夜曲.mp3": id3("夜曲", "周杰伦"),
	})
	// 飞牛也有同一首《晴天》（时长一致，形成孪生副本），但次来源本地文件夹的「现场」目录仍应完整展示它。
	if err := l.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	localSong, _ := l.ByPath("现场/晴天.mp3")
	fnSong := song(1, "晴天", "周杰伦", "/vol1/1000/Music/流行/晴天.flac")
	fnSong.Duration = float64(localSong.DurationMS)
	fn := &fakeRemote{
		linked: true,
		songs:  []feiniu.Song{fnSong},
		total:  1,
	}
	l.Servers = []Server{Feiniu{fn}}
	if err := l.SetFeiniu(ctx, true); err != nil {
		t.Fatal(err)
	}
	if err := l.SetFolder(ctx, true); err != nil {
		t.Fatal(err)
	}
	if err := l.SetOrder(ctx, []string{KindFeiniu, SourceFiles}); err != nil {
		t.Fatal(err)
	}
	if err := l.Scan(ctx); err != nil {
		t.Fatal(err)
	}

	tree := l.FolderTree()
	if !tree.Available || !tree.MultiSource || tree.RootID != FolderRootAll {
		t.Fatalf("multi source tree = %+v", tree)
	}
	root, ok := l.Folder("", "", "")
	if !ok || len(root.Children) != 2 || root.Children[0].Source != KindFeiniu || root.Children[1].Source != SourceFiles {
		t.Fatalf("multi source roots = %+v", root.Children)
	}
	// 《晴天》在两个来源下各出现一次：每个来源各算一首，总根只算一首。
	if root.Folder.TotalTracks != 2 || root.Children[0].TotalTracks != 1 || root.Children[1].TotalTracks != 2 {
		t.Fatalf("counts: all=%d feiniu=%d files=%d", root.Folder.TotalTracks, root.Children[0].TotalTracks, root.Children[1].TotalTracks)
	}
	if paths, ok := l.FolderSubtreePaths(FolderRootAll); !ok || len(paths) != 3 {
		t.Fatalf("subtree paths = %v", paths)
	}
	// 次来源本地目录「现场」不能因为去重而变空。
	liveFolder, ok := l.Folder(FolderID(SourceFiles, "现场"), "", "")
	if !ok || len(liveFolder.Tracks) != 1 || liveFolder.Tracks[0].Title != "晴天" {
		t.Fatalf("twin folder lost song: %+v ok=%v", liveFolder, ok)
	}
}

func TestFolderPathPrivacy(t *testing.T) {
	t.Parallel()
	for path, want := range map[string]string{
		"/home/demo/Music/Home/录音/01.mp3":         "Home/录音/01.mp3",
		"/vol1/demo/Books/A/a.mp3":                "A/a.mp3",
		"Album/Disc A/01.mp3":                     "Album/Disc A/01.mp3",
		"D:\\Users\\example\\Music\\Album\\1.mp3": "Album/1.mp3",
		"//demo/share/Music/A/1.mp3":              "A/1.mp3",
		"/home/demo/01.mp3":                       "01.mp3",
		"https://demo.invalid/private/song.mp3":   "",
		"../private/1.mp3":                        "",
	} {
		if _, got := remoteFolderPath(path); got != want {
			t.Errorf("%q: got %q, want %q", path, got, want)
		}
	}
}

// Without a known music folder, an album's own songs and its disc subfolder share one root.
func TestUnknownLayoutKeepsOneRoot(t *testing.T) {
	t.Parallel()
	r1, rel1 := remoteFolderPath("/home/demo/Custom/Artist/Record/a.mp3")
	r2, rel2 := remoteFolderPath("/home/demo/Custom/Artist/Record/CD1/b.mp3")
	if r1 == "" || r1 != r2 || rel1 != "Artist/Record/a.mp3" || rel2 != "Artist/Record/CD1/b.mp3" {
		t.Fatalf("%q %q / %q %q", r1, rel1, r2, rel2)
	}
	r3, _ := remoteFolderPath("/home/demo/Custom/Other/c.mp3")
	if r3 != r1 {
		t.Fatalf("one collection split into roots %q and %q", r1, r3)
	}
}

func TestFolderMountIdentity(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	l, _ := newLib(t, nil)
	fn := &fakeRemote{linked: true, songs: []feiniu.Song{song(1, "第一章", "演播", "/vol1/demo-private/Books/A/1.mp3")}, total: 1}
	l.Servers = []Server{Feiniu{fn}}
	if err := l.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	id := FolderID(KindFeiniu, "A")
	first, ok := l.Folder(id, "", "")
	if !ok || len(first.Tracks) != 1 {
		t.Fatal(first)
	}
	fn.songs = append(fn.songs, song(2, "第二章", "演播", "/vol2/other-private/Books/A/2.mp3"))
	fn.total++
	if err := l.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	check := func() {
		n, ok := l.Folder(id, "", "")
		if !ok || len(n.Tracks) != 1 || n.Tracks[0].ID != first.Tracks[0].ID {
			t.Fatal("folder moved", n)
		}
		for _, node := range l.FolderTree().Nodes {
			if strings.Contains(node.RelPath, "private") || strings.Contains(node.RelPath, "vol") {
				t.Fatal(node)
			}
		}
	}
	check()
	l = New(l.Dir(), l.st, l.log)
	l.Servers = []Server{Feiniu{fn}}
	if err := l.Load(ctx); err != nil {
		t.Fatal(err)
	}
	l.idx.folders = func() *folderTree { t.Fatal("availability built the tree"); return nil }
	if _, _, ok := l.TrackFolderInfo(first.Tracks[0].ID); !ok {
		t.Fatal("missing path without tree")
	}
	if !l.FoldersAvailable() {
		t.Fatal("missing folders")
	}
	if err := l.Load(ctx); err != nil {
		t.Fatal(err)
	}
	check()
}

func TestValidateFolderDir(t *testing.T) {
	t.Parallel()
	for _, bad := range []string{"relative/path", "/", "/etc", "/proc/1", "/sys/kernel", "/usr"} {
		if _, err := ValidateFolderDir(bad); err == nil {
			t.Errorf("expected error for %q", bad)
		}
	}
	for _, good := range []string{"", "/vol1/1000/Music", "/vol2/share/音乐/"} {
		if _, err := ValidateFolderDir(good); err != nil {
			t.Errorf("unexpected error for %q: %v", good, err)
		}
	}
}

func TestFolderDistinctNames(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	for _, paths := range [][]string{
		{"/mnt/demo/Custom/Artist A/Record/1.mp3", "/mnt/demo/Custom/Artist B/Record/2.mp3", "/mnt/demo/Custom/Artist C/Record/3.mp3"},
		{"/vol1/demo/Music/媒体库 2/流行/a.mp3", "/vol2/demo/Music/流行/b.mp3"},
		{"/vol1/demo/Music/Show/a.mp3", "/vol1/demo/Music/Show /b.mp3"},
	} {
		l, _ := newLib(t, nil)
		fn := &fakeRemote{linked: true, songs: []feiniu.Song{}}
		for i, p := range paths {
			fn.songs = append(fn.songs, song(i, fmt.Sprint("章节", i), "虚构演播", p))
		}
		fn.total = len(paths)
		l.Servers = []Server{Feiniu{fn}}
		if err := l.Scan(ctx); err != nil {
			t.Fatal(err)
		}
		seen := map[string]bool{}
		for _, r := range l.AllTracks() {
			ref, _, ok := l.TrackFolderInfo(r.ID)
			if !ok {
				t.Fatal("missing folder reference")
			}
			folder := path.Dir(ref.FolderRel)
			if seen[folder] {
				t.Errorf("two distinct folders merged under %s", folder)
			}
			seen[folder] = true
		}
	}
}
