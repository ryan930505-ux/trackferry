package lists

import (
	"archive/zip"
	"bytes"
	"encoding/json"
	"io"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"trackferry/internal/library"
	"trackferry/internal/store"
)

func newTransferTestService(t *testing.T) *Service {
	t.Helper()
	st, err := store.Open(t.Context(), filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { st.Close() })
	lib := library.New(t.TempDir(), st, nil)
	ctx := t.Context()
	if err := st.SaveTracks(ctx, 1, []store.TrackRow{
		{Path: "华语/周杰伦 - 晴天.flac", Title: "晴天", Artist: "周杰伦", Album: "叶惠美", Format: "flac", DurationMS: 269000},
		{Path: "华语/周杰伦 - 晴天 (Live).mp3", Title: "晴天 (Live)", Artist: "周杰伦", Album: "演唱会", Format: "mp3", DurationMS: 295000},
		{Path: "欧美/Adele - Hello.mp3", Title: "Hello", Artist: "Adele", Album: "25", Format: "mp3", DurationMS: 295000},
		{GUID: "em-guid-1", Path: "em:em-guid-1", Title: "后来", Artist: "刘若英", Album: "我等你", Format: "flac", DurationMS: 341000},
	}, nil); err != nil {
		t.Fatal(err)
	}
	if err := lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	return &Service{St: st, Lib: lib}
}

func TestParseTransferFormatsAndFourLevelMatch(t *testing.T) {
	t.Parallel()
	svc := newTransferTestService(t)
	ctx := t.Context()

	// 1. M3U8：包含精确路径(L1)、换机 Windows 路径尾段(L2)、纯元数据跨源(L3) 与曲库没有的歌(L4)
	m3u := strings.Join([]string{
		"#EXTM3U",
		"#PLAYLIST:我的通勤",
		"#EXTINF:269,周杰伦 - 晴天",
		"华语/周杰伦 - 晴天.flac",
		"#EXTINF:295,Adele - Hello",
		`D:\MusicBackup\欧美\Adele - Hello.mp3`,
		"#EXTINF:341,刘若英 - 后来",
		"/mnt/old-nas/刘若英 - 后来.flac",
		"#EXTINF:210,陈奕迅 - 十年",
		"不存在/十年.mp3",
	}, "\n")

	prev, err := svc.PreviewImport(ctx, ImportPreviewReq{Filename: "commute.m3u8", Content: m3u})
	if err != nil {
		t.Fatal(err)
	}
	if prev.DetectedFormat != "m3u8" || len(prev.Playlists) != 1 {
		t.Fatalf("unexpected preview meta: %+v", prev)
	}
	pl := prev.Playlists[0]
	if pl.Name != "我的通勤" || pl.Stats.MatchedLibrary != 3 || pl.Stats.FallbackName != 1 {
		t.Fatalf("unexpected stats: %+v", pl.Stats)
	}
	if pl.Items[0].MatchLevel != "L1" || pl.Items[1].MatchLevel != "L2" || pl.Items[2].MatchLevel != "L3" || pl.Items[3].MatchLevel != "L4" {
		t.Fatalf("unexpected match levels: %+v", pl.Items)
	}

	// 2. CSV（Exportify 风格表头）
	csvContent := "Track Name,Artist Name(s),Album Name,Track Duration (ms)\n晴天,周杰伦,叶惠美,269000\n未知新歌,某歌手,新专辑,200000\n"
	csvPrev, err := svc.PreviewImport(ctx, ImportPreviewReq{Filename: "spotify.csv", Content: csvContent})
	if err != nil {
		t.Fatal(err)
	}
	if csvPrev.DetectedFormat != "csv" || csvPrev.Playlists[0].Stats.MatchedLibrary != 1 || csvPrev.Playlists[0].Stats.FallbackName != 1 {
		t.Fatalf("unexpected csv preview: %+v", csvPrev)
	}
	// 晴天同时有原版 FLAC 和 Live MP3，L3 应优先选原版 FLAC 并给出 Live 作为备选
	if csvPrev.Playlists[0].Items[0].MatchedFormat != "flac" || len(csvPrev.Playlists[0].Items[0].Alternatives) == 0 {
		t.Fatalf("expected flac winner with live alternative: %+v", csvPrev.Playlists[0].Items[0])
	}

	// 3. 纯文本粘贴（带编号与《歌名》格式）
	txt := "1. 周杰伦 - 晴天\n2. 《后来》 刘若英\n3. 虚构歌手 - 虚构歌曲\n"
	txtPrev, err := svc.PreviewImport(ctx, ImportPreviewReq{Content: txt, PlaylistName: "随手贴的"})
	if err != nil {
		t.Fatal(err)
	}
	if txtPrev.DetectedFormat != "text" || txtPrev.Playlists[0].Stats.MatchedLibrary != 2 || txtPrev.Playlists[0].Stats.FallbackName != 1 {
		t.Fatalf("unexpected text preview: %+v", txtPrev)
	}
}

func TestCommitImportConflictsAndExportZipSanitization(t *testing.T) {
	t.Parallel()
	svc := newTransferTestService(t)
	ctx := t.Context()

	t1, _ := svc.Lib.ByPath("华语/周杰伦 - 晴天.flac")
	t2, _ := svc.Lib.ByPath("欧美/Adele - Hello.mp3")

	// 首次导入创建歌单
	r1, err := svc.CommitImport(ctx, ImportCommitReq{
		Conflict:        ConflictMerge,
		IncludeFallback: true,
		Playlists: []CommitPlaylist{{
			Name: "夜跑",
			Items: []CommitItem{
				{TrackID: t1.ID, Title: t1.Title, Artist: t1.Artist},
				{Title: "夜空中最亮的星", Artist: "逃跑计划"},
			},
		}},
	})
	if err != nil || len(r1.Imported) != 1 || r1.Imported[0].Action != "created" || r1.Imported[0].Added != 2 {
		t.Fatalf("first commit failed: %+v err=%v", r1, err)
	}

	// 合并去重：t1 重复跳过，t2 追加成功
	r2, err := svc.CommitImport(ctx, ImportCommitReq{
		Conflict:        ConflictMerge,
		IncludeFallback: false,
		Playlists: []CommitPlaylist{{
			Name: "夜跑",
			Items: []CommitItem{
				{TrackID: t1.ID},
				{TrackID: t2.ID},
				{Title: "应被忽略的纯歌名", Artist: "无"},
			},
		}},
	})
	if err != nil || r2.Imported[0].Action != "merged" || r2.Imported[0].Added != 1 {
		t.Fatalf("merge commit failed: %+v err=%v", r2, err)
	}

	// 新建副本
	r3, err := svc.CommitImport(ctx, ImportCommitReq{
		Conflict: ConflictCopy,
		Playlists: []CommitPlaylist{{
			Name:  "夜跑",
			Items: []CommitItem{{TrackID: t2.ID}},
		}},
	})
	if err != nil || r3.Imported[0].Action != "copied" || r3.Imported[0].Name != "夜跑 (导入)" {
		t.Fatalf("copy commit failed: %+v err=%v", r3, err)
	}

	// 覆盖替换（需携带已确认的 ExpectedID）
	r4, err := svc.CommitImport(ctx, ImportCommitReq{
		Conflict: ConflictReplace,
		Playlists: []CommitPlaylist{{
			Name:       "夜跑",
			ExpectedID: r1.Imported[0].ID,
			Items:      []CommitItem{{TrackID: t2.ID}},
		}},
	})
	if err != nil || r4.Imported[0].Action != "replaced" || r4.Imported[0].Added != 1 {
		t.Fatalf("replace commit failed: %+v err=%v", r4, err)
	}

	// 导出并验证脱敏 + ZIP 结构 + JSON 往返解析
	_, entries, err := svc.Playlist(ctx, r1.Imported[0].ID)
	if err != nil {
		t.Fatal(err)
	}
	ep := BuildExportPlaylist("夜跑", false, entries)
	m3uText := MarshalM3U8(ep)
	if !strings.Contains(m3uText, "#EXTM3U") || !strings.Contains(m3uText, "#PLAYLIST:夜跑") || !strings.Contains(m3uText, "欧美/Adele - Hello.mp3") {
		t.Fatalf("unexpected m3u8:\n%s", m3uText)
	}
	zipBytes, err := MarshalExportZip([]ExportPlaylist{ep})
	if err != nil {
		t.Fatal(err)
	}
	zr, err := zip.NewReader(bytes.NewReader(zipBytes), int64(len(zipBytes)))
	if err != nil {
		t.Fatal(err)
	}
	foundJSON, foundM3U := false, false
	for _, f := range zr.File {
		if f.Name == "trackferry-playlists.json" {
			foundJSON = true
			rc, _ := f.Open()
			raw, _ := io.ReadAll(rc)
			rc.Close()
			var bundle ExportBundle
			if err := json.Unmarshal(raw, &bundle); err != nil || bundle.SchemaVersion != TransferSchemaVersion || len(bundle.Playlists) != 1 {
				t.Fatalf("invalid json in zip: %s", string(raw))
			}
		}
		if f.Name == "m3u8/夜跑.m3u8" {
			foundM3U = true
		}
	}
	if !foundJSON || !foundM3U {
		t.Fatalf("zip missing expected files: json=%v m3u=%v", foundJSON, foundM3U)
	}
}

// 零条覆盖、超 2000 首覆盖、ExpectedID 漂移、同批重名覆盖均必须整批拒绝且保留原歌单。
func TestImportGuardRejectsEmptyReplaceOverCapExpectedIDAndDuplicates(t *testing.T) {
	t.Parallel()
	svc := newTransferTestService(t)
	ctx := t.Context()
	t1, _ := svc.Lib.ByPath("华语/周杰伦 - 晴天.flac")

	created, err := svc.CommitImport(ctx, ImportCommitReq{
		Conflict: ConflictMerge,
		Playlists: []CommitPlaylist{{
			Name:  "保护歌单",
			Items: []CommitItem{{TrackID: t1.ID, Title: t1.Title, Artist: t1.Artist}},
		}},
	})
	if err != nil || len(created.Imported) != 1 {
		t.Fatalf("seed playlist failed: %+v err=%v", created, err)
	}
	plID := created.Imported[0].ID

	// 1. 取消全部勾选（零条有效曲目）覆盖替换 → 必须拒绝，原歌单仍剩 1 首
	_, err = svc.CommitImport(ctx, ImportCommitReq{
		Conflict: ConflictReplace,
		Playlists: []CommitPlaylist{{
			Name:       "保护歌单",
			ExpectedID: plID,
			Items:      []CommitItem{{TrackID: t1.ID, Skip: true}},
		}},
	})
	var rej *ImportRejectedError
	if err == nil || !errAs(err, &rej) || rej.Code != "empty_replace" {
		t.Fatalf("expected empty_replace rejection, got err=%v", err)
	}
	_, entries, _ := svc.Playlist(ctx, plID)
	if len(entries) != 1 {
		t.Fatalf("expected original playlist untouched (1 track), got %d", len(entries))
	}

	// 2. ExpectedID 不一致 → 必须拒绝
	_, err = svc.CommitImport(ctx, ImportCommitReq{
		Conflict: ConflictReplace,
		Playlists: []CommitPlaylist{{
			Name:       "保护歌单",
			ExpectedID: "wrong-id",
			Items:      []CommitItem{{TrackID: t1.ID}},
		}},
	})
	if err == nil {
		t.Fatal("expected mismatch expected_id rejection")
	}
	if ok := errAs(err, &rej); !ok || rej.Code != "target_changed" {
		t.Fatalf("expected target_changed error, got %v", err)
	}

	// 3. 超过 MaxListItems(2000) 首覆盖替换 → 必须拒绝且原歌单未改动
	tooMany := make([]CommitItem, store.MaxListItems+1)
	for i := range tooMany {
		tooMany[i] = CommitItem{Title: "虚构曲目", Artist: "虚构歌手" + string(rune('A'+i%26))}
	}
	_, err = svc.CommitImport(ctx, ImportCommitReq{
		Conflict:        ConflictReplace,
		IncludeFallback: true,
		Playlists: []CommitPlaylist{{
			Name:       "保护歌单",
			ExpectedID: plID,
			Items:      tooMany,
		}},
	})
	if err == nil {
		t.Fatal("expected over-cap replace rejection")
	}
	if ok := errAs(err, &rej); !ok || rej.Code != "too_many_items" {
		t.Fatalf("expected too_many_items error, got %v", err)
	}

	// 4. 同批包含重名歌单覆盖替换 → 必须拒绝
	_, err = svc.CommitImport(ctx, ImportCommitReq{
		Conflict: ConflictReplace,
		Playlists: []CommitPlaylist{
			{Name: "保护歌单", ExpectedID: plID, Items: []CommitItem{{TrackID: t1.ID}}},
			{Name: "保护歌单", ExpectedID: plID, Items: []CommitItem{{TrackID: t1.ID}}},
		},
	})
	if err == nil {
		t.Fatal("expected duplicate replace rejection")
	}
	if ok := errAs(err, &rej); !ok || rej.Code != "duplicate_replace" {
		t.Fatalf("expected duplicate_replace error, got %v", err)
	}

	// 5. 漏传 ExpectedID（如改名撞到另一张已有歌单）→ 必须拒绝
	_, err = svc.CommitImport(ctx, ImportCommitReq{
		Conflict: ConflictReplace,
		Playlists: []CommitPlaylist{{
			Name:  "保护歌单",
			Items: []CommitItem{{TrackID: t1.ID}},
		}},
	})
	if err == nil || !errAs(err, &rej) || rej.Code != "target_changed" {
		t.Fatalf("expected missing expected_id rejected with target_changed, got %v", err)
	}

	// 6. 选中两条中有一条已失效（TrackID 不存在）→ 覆盖替换必须整单拒绝，不静默替换成 1 首
	_, err = svc.CommitImport(ctx, ImportCommitReq{
		Conflict: ConflictReplace,
		Playlists: []CommitPlaylist{{
			Name:       "保护歌单",
			ExpectedID: plID,
			Items: []CommitItem{
				{TrackID: t1.ID},
				{TrackID: 999999, Title: "已失效的歌"},
			},
		}},
	})
	if err == nil || !errAs(err, &rej) || rej.Code != "partial_invalid" {
		t.Fatalf("expected partial_invalid when selected item is gone, got %v", err)
	}

	// 7. 预检拿到 ExistingHash 后，其他操作向目标新增一首，再拿旧哈希覆盖 → 必须拒绝
	prev, err := svc.PreviewImport(ctx, ImportPreviewReq{Content: "周杰伦 - 晴天", PlaylistName: "保护歌单"})
	if err != nil || prev.Playlists[0].ExistingHash == "" {
		t.Fatalf("expected existing_hash in preview: %+v err=%v", prev, err)
	}
	t2, _ := svc.Lib.ByPath("欧美/Adele - Hello.mp3")
	if _, err := svc.Add(ctx, plID, []Song{{Track: t2.ID}}); err != nil {
		t.Fatal(err)
	}
	_, err = svc.CommitImport(ctx, ImportCommitReq{
		Conflict: ConflictReplace,
		Playlists: []CommitPlaylist{{
			Name:         "保护歌单",
			ExpectedID:   plID,
			ExpectedHash: prev.Playlists[0].ExistingHash,
			Items:        []CommitItem{{TrackID: t1.ID}},
		}},
	})
	if err == nil || !errAs(err, &rej) || rej.Code != "target_changed" {
		t.Fatalf("expected target_changed when target modified after preview, got %v", err)
	}
	_, entries, _ = svc.Playlist(ctx, plID)
	if len(entries) != 2 {
		t.Fatalf("playlist should retain both entries after stale-hash rejection, got %d", len(entries))
	}
}

func errAs(err error, target **ImportRejectedError) bool {
	if e, ok := err.(*ImportRejectedError); ok {
		*target = e
		return true
	}
	return false
}

// 不同目录的同名文件 01.mp3 且标题/歌手冲突时，不得按 L1/L2 自动误命中。
func TestImportConflictBasenameDoesNotAutoMatch(t *testing.T) {
	t.Parallel()
	st, err := store.Open(t.Context(), filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { st.Close() })
	lib := library.New(t.TempDir(), st, nil)
	ctx := t.Context()
	if err := st.SaveTracks(ctx, 1, []store.TrackRow{
		{Path: "专辑甲/01.mp3", Title: "春风", Artist: "歌手甲", Album: "甲辑", Format: "mp3", DurationMS: 200000},
		{Path: "专辑乙/01.mp3", Title: "夏雨", Artist: "歌手乙", Album: "乙辑", Format: "mp3", DurationMS: 210000},
	}, nil); err != nil {
		t.Fatal(err)
	}
	if err := lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	svc := &Service{St: st, Lib: lib}

	m3u := strings.Join([]string{
		"#EXTM3U",
		"#EXTINF:220,歌手丙 - 秋月",
		"专辑丙/01.mp3",
		"#EXTINF:220,歌手丙 - 冬雪",
		"专辑甲/01.mp3",
	}, "\n")
	prev, err := svc.PreviewImport(ctx, ImportPreviewReq{Filename: "conflict.m3u8", Content: m3u})
	if err != nil {
		t.Fatal(err)
	}
	items := prev.Playlists[0].Items
	if items[0].Status == "library" {
		t.Fatalf("L2 conflict basename must not auto-match library track: %+v", items[0])
	}
	if items[1].Status == "library" {
		t.Fatalf("L1 path hit with metadata conflict must not auto-match library track: %+v", items[1])
	}

	// 单项冲突也必须拦截：单文件名 02.mp3 唯一存在时，同歌手不同歌名、同歌名不同歌手均不得按 L2 误配
	if err := st.SaveTracks(ctx, 1, []store.TrackRow{
		{Path: "专辑甲/02.mp3", Title: "春风", Artist: "歌手甲", Album: "甲辑", Format: "mp3", DurationMS: 200000},
	}, nil); err != nil {
		t.Fatal(err)
	}
	if err := lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	m3uSingle := strings.Join([]string{
		"#EXTM3U",
		"#EXTINF:200,歌手甲 - 完全不同的歌名",
		"专辑丙/02.mp3",
		"#EXTINF:200,完全不同的歌手 - 春风",
		"专辑丁/02.mp3",
	}, "\n")
	prevSingle, err := svc.PreviewImport(ctx, ImportPreviewReq{Filename: "single-conflict.m3u8", Content: m3uSingle})
	if err != nil {
		t.Fatal(err)
	}
	for i, it := range prevSingle.Playlists[0].Items {
		if it.Status == "library" {
			t.Fatalf("single-field metadata conflict #%d must not auto-match library track: %+v", i, it)
		}
	}
}

// 无缓存的精确在线条目关闭兜底时跳过；导入替换后实时刷新随机排除范围。
func TestImportOnlineNoCacheSkippedAndRandomExclusionRefreshed(t *testing.T) {
	t.Parallel()
	svc := newTransferTestService(t)
	ctx := t.Context()
	t1, _ := svc.Lib.ByPath("华语/周杰伦 - 晴天.flac")
	t2, _ := svc.Lib.ByPath("欧美/Adele - Hello.mp3")

	// 1. 关闭兜底时，无本机缓存的精确在线键不得静默保存为纯歌名，必须跳过并在 Warning 明示
	rOnline, err := svc.CommitImport(ctx, ImportCommitReq{
		Conflict:        ConflictMerge,
		IncludeFallback: false,
		Playlists: []CommitPlaylist{{
			Name: "精确在线测试",
			Items: []CommitItem{
				{TrackID: t1.ID, Title: t1.Title, Artist: t1.Artist},
				{OnlineKey: "netease:missing-cache-99", Title: "缺缓存的在线歌", Artist: "某歌手"},
			},
		}},
	})
	if err != nil || len(rOnline.Imported) != 1 {
		t.Fatalf("commit failed: %+v err=%v", rOnline, err)
	}
	if rOnline.Imported[0].Added != 1 || !strings.Contains(rOnline.Imported[0].Warning, "缺少在线缓存") {
		t.Fatalf("expected missing online cache skipped with warning, got %+v", rOnline.Imported[0])
	}
	_, es, _ := svc.Playlist(ctx, rOnline.Imported[0].ID)
	if len(es) != 1 || es[0].Track == nil || es[0].Track.ID != t1.ID {
		t.Fatalf("unexpected entries saved when fallback disabled: %+v", es)
	}

	// 2. 已设为不参与随机的歌单，通过导入覆盖替换曲目后，随机排除集合必须同步刷新
	plID := rOnline.Imported[0].ID
	if err := svc.SetRandomExcluded(ctx, plID, true); err != nil {
		t.Fatal(err)
	}
	if _, err := svc.CommitImport(ctx, ImportCommitReq{
		Conflict: ConflictReplace,
		Playlists: []CommitPlaylist{{
			Name:       "精确在线测试",
			ExpectedID: plID,
			Items:      []CommitItem{{TrackID: t2.ID, Title: t2.Title, Artist: t2.Artist}},
		}},
	}); err != nil {
		t.Fatal(err)
	}
	svc.randomMu.Lock()
	paths := append([]string(nil), svc.randomRules[plID]...)
	svc.randomMu.Unlock()
	if !slices.Contains(paths, t2.ListPath()) || slices.Contains(paths, t1.ListPath()) {
		t.Fatalf("expected random exclusion refreshed to contain %q and drop %q after import replace, got %v", t2.ListPath(), t1.ListPath(), paths)
	}
}

// 导入收藏后立即点亮曲库内存爱心标记。
func TestImportFavoritesRefreshesLibraryMarks(t *testing.T) {
	t.Parallel()
	svc := newTransferTestService(t)
	ctx := t.Context()
	t1, _ := svc.Lib.ByPath("华语/周杰伦 - 晴天.flac")
	if t1.Favorite {
		t.Fatal("precondition failed: track should not be favorite yet")
	}

	_, err := svc.CommitImport(ctx, ImportCommitReq{
		Conflict: ConflictMerge,
		Playlists: []CommitPlaylist{{
			Name:        "收藏",
			IsFavorites: true,
			Items:       []CommitItem{{TrackID: t1.ID, Title: t1.Title, Artist: t1.Artist}},
		}},
	})
	if err != nil {
		t.Fatal(err)
	}
	got, ok := svc.Lib.Track(t1.ID)
	if !ok || !got.Favorite {
		t.Fatalf("expected library Favorite=true right after favorites import, got ok=%v fav=%v", ok, got.Favorite)
	}
}

// 同版本曲库连续预检复用 matcher 缓存，曲库重载后失效重建。
func TestImportMatcherCacheReusesAcrossPreviews(t *testing.T) {
	t.Parallel()
	svc := newTransferTestService(t)
	ctx := t.Context()
	m1, err := svc.getTrackMatcher(ctx)
	if err != nil {
		t.Fatal(err)
	}
	m2, err := svc.getTrackMatcher(ctx)
	if err != nil {
		t.Fatal(err)
	}
	if m1 != m2 {
		t.Fatal("expected trackMatcher cache hit for unchanged library")
	}
	// 曲库新增曲目后重载，版本号递增，matcher 必须失效重建
	if err := svc.St.SaveTracks(ctx, 1, []store.TrackRow{
		{Path: "华语/周杰伦 - 晴天.flac", Title: "晴天", Artist: "周杰伦", Album: "叶惠美", Format: "flac", DurationMS: 269000},
		{Path: "华语/新歌.flac", Title: "新歌", Artist: "新歌手", Album: "新辑", Format: "flac", DurationMS: 200000},
	}, nil); err != nil {
		t.Fatal(err)
	}
	if err := svc.Lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	m3, err := svc.getTrackMatcher(ctx)
	if err != nil {
		t.Fatal(err)
	}
	if m3 == m1 {
		t.Fatal("expected trackMatcher rebuilt after library update")
	}
}
