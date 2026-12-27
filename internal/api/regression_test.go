package api

import (
	"archive/zip"
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"trackferry/internal/auth"
	"trackferry/internal/library"
	"trackferry/internal/lists"
	"trackferry/internal/routing"
	"trackferry/internal/store"
)

func setupTransferAPIServer(t *testing.T) (*Server, string, string, int64) {
	t.Helper()
	ctx := t.Context()
	s, admin := newServer(t)
	setupAdminUser(t, s, "AdminPass123!")
	s.Library = library.New(t.TempDir(), s.Store, s.Log)
	if err := s.Store.SaveTracks(ctx, 1, []store.TrackRow{
		{Path: "华语/示例歌手 - 测试歌甲.flac", Title: "测试歌甲", Artist: "示例歌手", Album: "示例专辑", Format: "flac", DurationMS: 210000},
		{Path: "华语/示例歌手 - 测试歌乙.mp3", Title: "测试歌乙", Artist: "示例歌手", Album: "示例专辑", Format: "mp3", DurationMS: 220000},
	}, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Library.Load(ctx); err != nil {
		t.Fatal(err)
	}
	s.Lists = &lists.Service{St: s.Store, Lib: s.Library}
	s.Router = &routing.Router{Library: s.Library}

	hash, salt, err := auth.Hash("MemberPass123!")
	if err != nil {
		t.Fatal(err)
	}
	member, err := s.Store.CreateMember(ctx, "member1", "普通成员", store.AdminCredential{
		Hash: hash, Salt: salt, Iterations: auth.Iterations,
	})
	if err != nil {
		t.Fatal(err)
	}
	h := s.Handler()
	loginRes := clientCall(h, http.MethodPost, clientAPI+"/auth", "", `{"username":"member1","password":"MemberPass123!","device_name":"test-member","platform":"phone"}`, nil, "192.168.1.50:12345")
	if loginRes.Code != http.StatusOK {
		t.Fatalf("member login failed: %d %s", loginRes.Code, loginRes.Body.String())
	}
	var loginOut struct {
		Token string `json:"token"`
	}
	if err := json.Unmarshal(loginRes.Body.Bytes(), &loginOut); err != nil || loginOut.Token == "" {
		t.Fatalf("decode member login: %v %s", err, loginRes.Body.String())
	}
	return s, admin, loginOut.Token, member.ID
}

// 受限歌单普通成员导入替换返回 403 且原曲目未变；普通成员新建歌单自动登记管理人。
func TestImportPermissionAndManagerOwnership(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	s, _, memberTok, memberID := setupTransferAPIServer(t)
	h := s.Handler()

	t1, _ := s.Library.ByPath("华语/示例歌手 - 测试歌甲.flac")
	t2, _ := s.Library.ByPath("华语/示例歌手 - 测试歌乙.mp3")

	// 管理员创建歌单并限定仅管理员（userID=1）可管理
	locked, err := s.Lists.Create(ctx, "管理员私藏")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := s.Lists.Add(ctx, locked.ID, []lists.Song{{Track: t1.ID}}); err != nil {
		t.Fatal(err)
	}
	if err := s.Store.SetListManagers(ctx, locked.ID, []int64{1}); err != nil {
		t.Fatal(err)
	}

	// 普通成员尝试用导入替换覆盖该受限歌单 → 必须 403 且原曲目仍为 t1
	body, _ := json.Marshal(lists.ImportCommitReq{
		Conflict: lists.ConflictReplace,
		Playlists: []lists.CommitPlaylist{{
			Name:       "管理员私藏",
			ExpectedID: locked.ID,
			Items:      []lists.CommitItem{{TrackID: t2.ID}},
		}},
	})
	req := httptest.NewRequest(http.MethodPost, "/api/lists/import/commit", bytes.NewReader(body))
	req.Header.Set("Authorization", "Bearer "+memberTok)
	res := httptest.NewRecorder()
	h.ServeHTTP(res, req)
	if res.Code != http.StatusForbidden {
		t.Fatalf("expected 403 for locked list import replace, got %d body=%s", res.Code, res.Body.String())
	}
	_, entries, _ := s.Lists.Playlist(ctx, locked.ID)
	if len(entries) != 1 || entries[0].Track == nil || entries[0].Track.ID != t1.ID {
		t.Fatalf("locked playlist mutated after 403: %+v", entries)
	}

	// 普通成员导入新建歌单 → 应成功并登记其为管理人
	body2, _ := json.Marshal(lists.ImportCommitReq{
		Conflict: lists.ConflictMerge,
		Playlists: []lists.CommitPlaylist{{
			Name:  "成员自建歌单",
			Items: []lists.CommitItem{{TrackID: t1.ID}},
		}},
	})
	req2 := httptest.NewRequest(http.MethodPost, "/api/lists/import/commit", bytes.NewReader(body2))
	req2.Header.Set("Authorization", "Bearer "+memberTok)
	res2 := httptest.NewRecorder()
	h.ServeHTTP(res2, req2)
	if res2.Code != http.StatusOK {
		t.Fatalf("member create via import failed: %d %s", res2.Code, res2.Body.String())
	}
	var committed lists.ImportCommitResult
	if err := json.Unmarshal(res2.Body.Bytes(), &committed); err != nil || len(committed.Imported) != 1 {
		t.Fatalf("decode import result: %v %s", err, res2.Body.String())
	}
	mgrs, err := s.Store.ListManagers(ctx, committed.Imported[0].ID)
	if err != nil || len(mgrs) != 1 || mgrs[0].ID != memberID {
		t.Fatalf("expected member %d recorded as list manager, got %+v err=%v", memberID, mgrs, err)
	}
}

// >16 KiB 的结构化歌单提交、>50 KiB 的长歌词保存均放行 200；超过各自上限返回 413。
func TestLargeImportCommitAndLongLyricsAcceptedAndOverCap413(t *testing.T) {
	t.Parallel()
	s, admin, _, _ := setupTransferAPIServer(t)
	h := s.Handler()

	// 1. 构造 150 首结构化导入提交（约 22 KiB > 16 KiB）
	items := make([]lists.CommitItem, 150)
	for i := range items {
		items[i] = lists.CommitItem{
			Title:  fmt.Sprintf("虚构长清单歌曲标题第%03d首", i+1),
			Artist: "示例乐队成员名字",
			Album:  "示例专辑标题",
		}
	}
	commitBody, _ := json.Marshal(lists.ImportCommitReq{
		Conflict:        lists.ConflictMerge,
		IncludeFallback: true,
		Playlists:       []lists.CommitPlaylist{{Name: "百首大歌单", Items: items}},
	})
	if len(commitBody) <= 16<<10 {
		t.Fatalf("test fixture too small: %d bytes", len(commitBody))
	}
	req := httptest.NewRequest(http.MethodPost, "/api/lists/import/commit", bytes.NewReader(commitBody))
	req.Header.Set("Authorization", "Bearer "+admin)
	res := httptest.NewRecorder()
	h.ServeHTTP(res, req)
	if res.Code != http.StatusOK {
		t.Fatalf("large commit (%d B) should return 200, got %d body=%s", len(commitBody), res.Code, res.Body.String())
	}

	// 2. 构造 ~55 KiB 长歌词保存（> 16 KiB，<= 256 KiB）
	var sb strings.Builder
	for i := 0; i < 1200; i++ {
		fmt.Fprintf(&sb, "[%02d:%02d.00]这是一行很长的双语测试歌词内容用于回归校验第%04d行\n", i/60, i%60, i)
	}
	lyricsBody, _ := json.Marshal(map[string]any{
		"mode":         "online",
		"candidate_id": "long-1",
		"source":       "demo",
		"source_label": "示例源",
		"lyrics":       sb.String(),
	})
	if len(lyricsBody) <= 50<<10 {
		t.Fatalf("lyrics fixture too small: %d bytes", len(lyricsBody))
	}
	lreq := httptest.NewRequest(http.MethodPut, "/api/library/tracks/1/lyrics/choice", bytes.NewReader(lyricsBody))
	lreq.Header.Set("Authorization", "Bearer "+admin)
	lres := httptest.NewRecorder()
	h.ServeHTTP(lres, lreq)
	if lres.Code != http.StatusOK {
		t.Fatalf("long lyrics (%d B) should return 200, got %d body=%s", len(lyricsBody), lres.Code, lres.Body.String())
	}

	// 3. 超过 512 KiB 的合法 JSON 歌词包体应返回 413
	hugeLyrics, _ := json.Marshal(map[string]any{
		"mode":   "online",
		"lyrics": strings.Repeat("a", 520<<10),
	})
	overReq := httptest.NewRequest(http.MethodPut, "/api/library/tracks/1/lyrics/choice", bytes.NewReader(hugeLyrics))
	overReq.Header.Set("Authorization", "Bearer "+admin)
	overRes := httptest.NewRecorder()
	h.ServeHTTP(overRes, overReq)
	if overRes.Code != http.StatusRequestEntityTooLarge {
		t.Fatalf("over-limit lyrics payload should return 413, got %d body=%s", overRes.Code, overRes.Body.String())
	}
}

// 同一普通成员明确切换纯听歌模式后，可访问 Web 与客户端的全部歌词候选、ZIP 导出与导入预检，全部返 200。
func TestLocalPlayerExperienceAllowsPickerAndTransfer(t *testing.T) {
	t.Parallel()
	s, _, memberTok, _ := setupTransferAPIServer(t)
	h := s.Handler()

	// 对同一普通成员账号切换为纯听歌模式（确保不是用管理员切换后测成员）
	sw := clientCall(h, http.MethodPut, clientAPI+"/me/experience", memberTok, `{"mode":"local_player"}`, map[string]string{experienceHeader: "1"}, "")
	if sw.Code != http.StatusOK {
		t.Fatalf("member switch to local_player failed: %d %s", sw.Code, sw.Body.String())
	}

	checks := []struct {
		method string
		path   string
		body   string
	}{
		{http.MethodGet, "/api/library/tracks/1/lyrics/candidates", ""},
		{http.MethodGet, "/api/client/v1/tracks/1/lyrics/candidates", ""},
		{http.MethodGet, "/api/lists/export.zip", ""},
		{http.MethodGet, "/api/client/v1/playlists/export.zip", ""},
		{http.MethodPost, "/api/lists/import/preview", `{"content":"示例歌手 - 测试歌甲","playlist_name":"试听"}`},
		{http.MethodPost, "/api/client/v1/playlists/import/preview", `{"content":"示例歌手 - 测试歌甲","playlist_name":"试听"}`},
	}
	for _, tc := range checks {
		var r io.Reader
		if tc.body != "" {
			r = strings.NewReader(tc.body)
		}
		req := httptest.NewRequest(tc.method, tc.path, r)
		req.Header.Set("Authorization", "Bearer "+memberTok)
		res := httptest.NewRecorder()
		h.ServeHTTP(res, req)
		if res.Code != http.StatusOK {
			t.Fatalf("same member in local_player mode should return 200 for %s %s, got %d body=%s", tc.method, tc.path, res.Code, res.Body.String())
		}
	}
}

// 200 条各 32 字（29 汉字 + 3 数字，约 18.6 KiB）的合法非音乐放行词提交必须返 200（不被 16 KiB 默认上限 413 拦截）。
func TestNonMusicWordsMax200EntriesOf32RunesAccepted(t *testing.T) {
	t.Parallel()
	s, admin, _, _ := setupTransferAPIServer(t)
	h := s.Handler()

	words := make([]string, 200)
	base := strings.Repeat("放", 29)
	for i := range words {
		words[i] = fmt.Sprintf("%s%03d", base, i)
	}
	body, _ := json.Marshal(map[string]any{"words": words})
	if len(body) <= 16<<10 {
		t.Fatalf("fixture should exceed 16 KiB default limit, got %d bytes", len(body))
	}
	req := httptest.NewRequest(http.MethodPut, "/api/intent/non-music", bytes.NewReader(body))
	req.Header.Set("Authorization", "Bearer "+admin)
	res := httptest.NewRecorder()
	h.ServeHTTP(res, req)
	if res.Code != http.StatusOK {
		t.Fatalf("200x32-rune non-music words (%d B) should return 200, got %d body=%s", len(body), res.Code, res.Body.String())
	}
}

// 缺少 mode 的空对象返回 400 且保留原有手动歌词选择；显式 mode="auto" 才清除。
func TestLyricsChoiceRejectsEmptyModePreservesSelection(t *testing.T) {
	t.Parallel()
	s, admin, _, _ := setupTransferAPIServer(t)
	h := s.Handler()

	saveBody := `{"mode":"online","candidate_id":"c1","source":"demo","source_label":"示例","lyrics":"[00:01.00]手动歌词第一行"}`
	req1 := httptest.NewRequest(http.MethodPut, "/api/library/tracks/1/lyrics/choice", strings.NewReader(saveBody))
	req1.Header.Set("Authorization", "Bearer "+admin)
	res1 := httptest.NewRecorder()
	h.ServeHTTP(res1, req1)
	if res1.Code != http.StatusOK {
		t.Fatalf("save online lyrics failed: %d %s", res1.Code, res1.Body.String())
	}

	// 空对象（缺 mode）必须返 400
	req2 := httptest.NewRequest(http.MethodPut, "/api/library/tracks/1/lyrics/choice", strings.NewReader(`{}`))
	req2.Header.Set("Authorization", "Bearer "+admin)
	res2 := httptest.NewRecorder()
	h.ServeHTTP(res2, req2)
	if res2.Code != http.StatusBadRequest {
		t.Fatalf("empty mode should return 400, got %d body=%s", res2.Code, res2.Body.String())
	}

	// 验证原手动歌词选择仍保留在 store 中
	choice, ok := s.loadLyricChoice(t.Context(), 1)
	if !ok || choice.Mode != "online" {
		t.Fatalf("expected online lyrics choice preserved after empty mode, got ok=%v %+v", ok, choice)
	}

	// 显式传 mode="auto" 才恢复自动并清空自定义选择
	req3 := httptest.NewRequest(http.MethodPut, "/api/library/tracks/1/lyrics/choice", strings.NewReader(`{"mode":"auto"}`))
	req3.Header.Set("Authorization", "Bearer "+admin)
	res3 := httptest.NewRecorder()
	h.ServeHTTP(res3, req3)
	if res3.Code != http.StatusOK && res3.Code != http.StatusBadGateway {
		// 本地无歌词文件时 auto 解析可能返回 502 no_lyrics，但此时 choice 必须已清除
		t.Fatalf("explicit auto mode returned unexpected status: %d %s", res3.Code, res3.Body.String())
	}
	if choice2, ok2 := s.loadLyricChoice(t.Context(), 1); ok2 {
		t.Fatalf("expected lyrics choice cleared after explicit auto, got %+v", choice2)
	}
}

// ZIP 导出附带 manifest.txt 并在存在跳过项时明示清单。
func TestExportZipIncludesManifestWithSkippedNotes(t *testing.T) {
	t.Parallel()
	zipBytes, err := lists.MarshalExportZipWithManifest(
		[]lists.ExportPlaylist{{Name: "示例歌单", Tracks: []lists.ExportTrack{{Title: "测试歌甲", Artist: "示例歌手"}}}},
		[]string{"坏掉的远端歌单: connection reset"},
	)
	if err != nil {
		t.Fatal(err)
	}
	zr, err := zip.NewReader(bytes.NewReader(zipBytes), int64(len(zipBytes)))
	if err != nil {
		t.Fatal(err)
	}
	var manifest string
	for _, f := range zr.File {
		if f.Name == "manifest.txt" {
			rc, _ := f.Open()
			raw, _ := io.ReadAll(rc)
			rc.Close()
			manifest = string(raw)
		}
	}
	if !strings.Contains(manifest, "坏掉的远端歌单") {
		t.Fatalf("expected skipped warning in manifest.txt, got %q", manifest)
	}
}
