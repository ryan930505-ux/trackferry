package api

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"trackferry/internal/library"
	"trackferry/internal/lists"
	"trackferry/internal/routing"
	"trackferry/internal/store"
	"trackferry/internal/stream"
)

func TestFoldersAPIAndInheritanceAndPlayback(t *testing.T) {
	t.Parallel()
	s, tok := newServer(t)
	ctx := context.Background()
	rows := []store.TrackRow{
		{Path: "有声书/三体/02_第二章.flac", Root: "有声书", Title: "第二章", Artist: "演播", DurationMS: 180000, Format: "flac", Tagged: true},
		{Path: "有声书/三体/10_第十章.flac", Root: "有声书", Title: "第十章", Artist: "演播", DurationMS: 180000, Format: "flac", Tagged: true},
		{Path: "流行/晴天.flac", Root: "流行", Title: "晴天", Artist: "周杰伦", DurationMS: 240000, Format: "flac", Tagged: true},
	}
	if err := s.Store.SaveTracks(ctx, 1, rows, nil); err != nil {
		t.Fatal(err)
	}
	musicDir := t.TempDir()
	s.Library = library.New(musicDir, s.Store, s.Log)
	if err := s.Library.Load(ctx); err != nil {
		t.Fatal(err)
	}
	s.Router = &routing.Router{Library: s.Library}
	s.Stream = stream.New("http://nas", musicDir)
	s.Lists = &lists.Service{Lib: s.Library, St: s.Store, Log: s.Log}

	h := s.Handler()
	reqJSON := func(method, url string, body any) *httptest.ResponseRecorder {
		var buf bytes.Buffer
		if body != nil {
			_ = json.NewEncoder(&buf).Encode(body)
		}
		r := httptest.NewRequest(method, url, &buf)
		r.Header.Set("Authorization", "Bearer "+tok)
		if body != nil {
			r.Header.Set("Content-Type", "application/json")
			r.Header.Set("X-Requested-With", "trackferry")
		}
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w
	}

	// 1. 拉取目录树
	w := reqJSON(http.MethodGet, "/api/library/folders/tree", nil)
	if w.Code != http.StatusOK {
		t.Fatalf("tree status=%d body=%s", w.Code, w.Body.String())
	}
	var tree struct {
		Enabled   bool                 `json:"enabled"`
		Available bool                 `json:"available"`
		RootID    string               `json:"root_id"`
		Nodes     []folderTreeNodeView `json:"nodes"`
	}
	if err := json.Unmarshal(w.Body.Bytes(), &tree); err != nil {
		t.Fatal(err)
	}
	if !tree.Enabled || !tree.Available || len(tree.Nodes) < 4 {
		t.Fatalf("unexpected tree: %+v", tree)
	}

	parentID := library.FolderID(library.SourceFiles, "有声书")
	childID := library.FolderID(library.SourceFiles, "有声书/三体")

	// 2. 在父目录开启「排除随机」，子目录自动继承；在子目录单独开启「顺序播一次 + 记住进度」
	w = reqJSON(http.MethodPut, "/api/lists/"+lists.FolderKey(parentID)+"/random-exclusion", map[string]bool{"exclude": true})
	if w.Code != http.StatusOK {
		t.Fatalf("random-exclusion status=%d body=%s", w.Code, w.Body.String())
	}
	w = reqJSON(http.MethodPut, "/api/lists/"+lists.FolderKey(childID)+"/listening", lists.Listening{Ordered: true, Remember: true})
	if w.Code != http.StatusOK {
		t.Fatalf("listening status=%d body=%s", w.Code, w.Body.String())
	}

	// 写入断点，验证目录详情返回继承关系与续播信息
	_, childTracks, _ := s.Library.FolderTracks(childID, false, "")
	now := time.Now().UnixMilli()
	if err := s.Lists.RecordPlaylistProgress(ctx, lists.FolderKey(childID), store.PlaylistProgress{
		TrackID: childTracks[1].ID, Position: 15000, SessionMS: now - 50, SampleMS: now,
	}); err != nil {
		t.Fatal(err)
	}

	w = reqJSON(http.MethodGet, "/api/library/folders/"+childID, nil)
	if w.Code != http.StatusOK {
		t.Fatalf("detail status=%d body=%s", w.Code, w.Body.String())
	}
	var detail struct {
		Folder        folderTreeNodeView        `json:"folder"`
		Tracks        []store.TrackRow          `json:"tracks"`
		RandomSelf    bool                      `json:"random_excluded"`
		InheritedFrom *library.FolderBreadcrumb `json:"inherited_random_excluded_from"`
		Listening     lists.Listening           `json:"listening"`
		Resume        *lists.Resume             `json:"resume"`
	}
	if err := json.Unmarshal(w.Body.Bytes(), &detail); err != nil {
		t.Fatal(err)
	}
	if detail.RandomSelf || detail.InheritedFrom == nil || detail.InheritedFrom.ID != parentID {
		t.Fatalf("expected inherited random exclusion from %s, got self=%v from=%+v", parentID, detail.RandomSelf, detail.InheritedFrom)
	}
	if !detail.Listening.Ordered || !detail.Listening.Remember || detail.Resume == nil || detail.Resume.Position != 15000 {
		t.Fatalf("expected listening & resume, got %+v %+v", detail.Listening, detail.Resume)
	}

	// 3. 智能播放：纯分类父目录自动递归播放全部子目录；直属子目录播放直属曲目并带上续播起点
	w = reqJSON(http.MethodGet, "/api/here?source=folder&id="+parentID, nil)
	if w.Code != http.StatusOK {
		t.Fatalf("here parent status=%d body=%s", w.Code, w.Body.String())
	}
	var hereParent struct {
		Songs []struct {
			Title string `json:"title"`
		} `json:"songs"`
	}
	if err := json.Unmarshal(w.Body.Bytes(), &hereParent); err != nil {
		t.Fatal(err)
	}
	if len(hereParent.Songs) != 2 || hereParent.Songs[0].Title != "第二章" {
		t.Fatalf("smart recursive playback failed: %+v", hereParent.Songs)
	}

	// A mixed folder must remember the chosen scope even on its last direct track.
	if err := s.Store.SaveTracks(ctx, 2, []store.TrackRow{{Path: "有声书/开篇.mp3", Root: "有声书", Title: "开篇", Format: "mp3"}}, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Library.Load(ctx); err != nil {
		t.Fatal(err)
	}
	if err := s.Lists.SetPlaylistListening(ctx, lists.FolderKey(parentID), lists.Listening{Remember: true}); err != nil {
		t.Fatal(err)
	}
	_, all, _ := s.Library.FolderTracks(parentID, true, "")
	if len(all) != 3 {
		t.Fatal(len(all))
	}
	for i, sample := range []struct {
		at                  int
		recursive, finished bool
		want                int
	}{{1, false, false, 1}, {0, true, true, 1}, {0, false, false, 0}} {
		key := lists.FolderPlaybackKey(parentID, sample.recursive)
		stamp := now + int64(i)
		if err := s.Lists.RecordPlaylistProgress(ctx, key, store.PlaylistProgress{TrackID: all[sample.at].ID, Position: 1234, SessionMS: stamp, SampleMS: stamp, Finished: sample.finished}); err != nil {
			t.Fatal(err)
		}
		w = reqJSON("GET", "/api/library/folders/"+parentID, nil)
		detail.Resume = nil
		if err := json.Unmarshal(w.Body.Bytes(), &detail); err != nil || detail.Resume == nil || detail.Resume.TrackID != all[sample.want].ID || detail.Resume.Recursive != (i != 2) || len(detail.Tracks) != 1 {
			t.Fatalf("scope %d: %s", i, w.Body)
		}
		// Progress reported with the playback_id given goes to the scope the latest session plays.
		var scope struct {
			PlaybackID string `json:"playback_id"`
		}
		if err := json.Unmarshal(w.Body.Bytes(), &scope); err != nil || scope.PlaybackID != lists.FolderPlaybackKey(parentID, i != 2) {
			t.Fatalf("scope %d playback_id: %s", i, scope.PlaybackID)
		}
	}
	w = reqJSON("GET", "/api/library/folders/"+parentID+"?only=recursive", nil)
	var recursive struct {
		PlaybackID string           `json:"playback_id"`
		Tracks     []store.TrackRow `json:"tracks"`
	}
	if err := json.Unmarshal(w.Body.Bytes(), &recursive); err != nil || recursive.PlaybackID != lists.FolderPlaybackKey(parentID, true) || len(recursive.Tracks) != 3 {
		t.Fatal(w.Body.String())
	}

	// 4. 管理员关闭文件夹视图开关，并验证 ping 能力位联动
	w = reqJSON(http.MethodPut, "/api/library/folders/setting", map[string]bool{"enabled": false})
	if w.Code != http.StatusOK {
		t.Fatalf("setting status=%d body=%s", w.Code, w.Body.String())
	}
	w = reqJSON(http.MethodGet, "/api/client/v1/ping", nil)
	var ping struct {
		Capabilities map[string]bool `json:"capabilities"`
	}
	if err := json.Unmarshal(w.Body.Bytes(), &ping); err != nil {
		t.Fatal(err)
	}
	if ping.Capabilities["folders"] {
		t.Fatal("expected capabilities.folders=false after disabling")
	}

	// 5. 飞牛商店版热切换音乐文件夹路径（拒绝系统目录，接受合法目录）
	w = reqJSON(http.MethodPut, "/api/library/folder/dir", map[string]string{"dir": "/etc"})
	if w.Code != http.StatusBadRequest {
		t.Fatalf("expected 400 for /etc, got %d", w.Code)
	}
	w = reqJSON("PUT", "/api/library/folder/dir", map[string]string{"dir": t.TempDir() + "/missing"})
	if w.Code != 400 || s.Library.Dir() != musicDir || s.Stream.MusicDir() != musicDir || s.Library.Size() != 4 {
		t.Fatal("invalid switch changed live music root")
	}
	newDir := t.TempDir()
	w = reqJSON(http.MethodPut, "/api/library/folder/dir", map[string]string{"dir": newDir})
	if w.Code != http.StatusOK {
		t.Fatalf("set folder dir status=%d body=%s", w.Code, w.Body.String())
	}
	if s.Library.Size() != 0 || s.Library.FoldersAvailable() {
		t.Fatal("stale index")
	}
	if err := s.Library.Load(ctx); err != nil || s.Library.Size() != 0 {
		t.Fatal("stale persisted rows", err)
	}
	s.ready.Store(true)
	s.Config.DataDir = t.TempDir()
	s.Packaged = true
	if w = reqJSON("GET", "/healthz/ready", nil); w.Code != 200 {
		t.Fatal(w.Body.String())
	}
	s.Packaged = false
	if w = reqJSON("GET", "/healthz/ready", nil); w.Code != 503 {
		t.Fatal("Docker must still check read-only mount")
	}
	if s.Library.Dir() != newDir || s.Stream.MusicDir() != newDir {
		t.Fatalf("dir not hot updated: lib=%q stream=%q want=%q", s.Library.Dir(), s.Stream.MusicDir(), newDir)
	}
}

func TestFolderSwitchRoundTrip(t *testing.T) {
	t.Parallel()
	s, _, _ := setupClientTestServer(t)
	ctx := t.Context()
	a, b := s.Library.Dir(), t.TempDir()
	key := lists.FolderKey(library.FolderID("files", "虚构专辑"))
	list, err := s.Lists.CreateLocal(ctx, "测试歌单")
	if err != nil {
		t.Fatal(err)
	}
	old, _ := s.Library.Track(1)
	if n, err := s.Lists.Add(ctx, list.ID, []lists.Song{{Track: 1}}); err != nil || n != 1 {
		t.Fatal(n, err)
	}
	if _, err = s.Lists.SetFavorite(ctx, lists.Song{Track: 1}, true); err != nil {
		t.Fatal(err)
	}
	if err = s.Lists.SetRandomExcluded(ctx, key, true); err != nil {
		t.Fatal(err)
	}
	rules := lists.Listening{Ordered: true, Remember: true}
	if err = s.Lists.SetPlaylistListening(ctx, key, rules); err != nil {
		t.Fatal(err)
	}
	now := time.Now().UnixMilli()
	if err = s.Lists.RecordPlaylistProgress(ctx, key, store.PlaylistProgress{TrackID: 1, Position: 12345, SessionMS: now, SampleMS: now}); err != nil {
		t.Fatal(err)
	}
	load := func(dir string, row store.TrackRow) store.TrackRow {
		t.Helper()
		if err := s.Library.SwitchDir(ctx, dir, dir, s.Stream.SetMusicDir); err != nil {
			t.Fatal(err)
		}
		if err := s.Store.SaveTracks(ctx, 42, []store.TrackRow{row}, nil); err != nil {
			t.Fatal(err)
		}
		if err := s.Library.Load(ctx); err != nil {
			t.Fatal(err)
		}
		item, ok := s.Library.ByPath(row.Path)
		if !ok {
			t.Fatal("missing row")
		}
		return item
	}
	other := load(b, store.TrackRow{Path: old.Path, Title: "另一首歌", Artist: "演播员", Format: "wav"})
	if other.Favorite || s.Lists.RandomExcluded(ctx, key) || s.Lists.PlaylistListening(ctx, key) != (lists.Listening{}) || len(s.Library.RandomIDs(3)) != 1 {
		t.Fatal("inherited old rules or favorite")
	}
	_, entries, err := s.Lists.Playlist(ctx, list.ID)
	if err != nil || len(entries) != 1 || entries[0].Track != nil {
		t.Fatalf("old playlist attached to unrelated track: %+v %v", entries, err)
	}
	// Same title and artist in another root must not activate name fallback.
	load(b, old)
	_, entries, err = s.Lists.Playlist(ctx, list.ID)
	if err != nil || len(entries) != 1 || entries[0].Track != nil {
		t.Fatal("namesake in another root attached to playlist")
	}
	if err = s.Lists.SetPlaylistListening(ctx, key, lists.Listening{ByTitle: true}); err != nil {
		t.Fatal(err)
	}
	back := load(a, old)
	if !back.Favorite || !s.Lists.RandomExcluded(ctx, key) || s.Lists.PlaylistListening(ctx, key) != rules || len(s.Library.RandomIDs(3)) != 0 {
		t.Fatal("old root's rules or favorites lost")
	}
	_, entries, err = s.Lists.Playlist(ctx, list.ID)
	if err != nil || len(entries) != 1 || entries[0].Track == nil || entries[0].Track.ID != back.ID {
		t.Fatalf("old playlist did not recover: %+v %v", entries, err)
	}
	if resume := s.Lists.ResumePlaylist(ctx, key, entries); resume == nil || resume.Position != 12345 || resume.TrackID != back.ID {
		t.Fatalf("lost progress %+v", resume)
	}
}

func TestFolderMovePreservesOnlyExplicitIdentity(t *testing.T) {
	t.Parallel()
	s, _, _ := setupClientTestServer(t)
	ctx := t.Context()
	old, _ := s.Library.Track(1)
	key := lists.FolderKey(library.FolderID("files", "虚构专辑"))
	if err := s.Lists.SetPlaylistListening(ctx, key, lists.Listening{Ordered: true}); err != nil {
		t.Fatal(err)
	}
	dst := t.TempDir()
	if err := s.Library.ChangeMusicDir(ctx, dst, dst, true, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Store.SaveTracks(ctx, 8, []store.TrackRow{old}, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Library.Load(ctx); err != nil {
		t.Fatal(err)
	}
	if !s.Lists.PlaylistListening(ctx, key).Ordered {
		t.Fatal("lost rules after move")
	}
	if row, ok := s.Library.ByListPath(old.ListPath()); !ok || row.Title != old.Title {
		t.Fatal("lost moved reference")
	}
	second := t.TempDir()
	if err := s.Library.SwitchDir(ctx, second, second, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Library.ChangeMusicDir(ctx, dst, dst, true, nil); err == nil || s.Library.Dir() != second {
		t.Fatal("move overwrote existing identity")
	}
}

func TestFolderSettingsRequireExplicitValues(t *testing.T) {
	t.Parallel()
	s, _, _ := setupClientTestServer(t)
	h := s.Handler()
	tok := issueTestClientToken(t, h)
	ctx := t.Context()
	root := s.Library.Dir()
	put := func(path, body string, want int) {
		t.Helper()
		w := clientCall(h, "PUT", "/api/library/"+path, tok, body, map[string]string{csrfHeader: csrfValue}, "")
		if w.Code != want {
			t.Fatalf("%s %s = %d, want %d", path, body, w.Code, want)
		}
	}
	for _, body := range []string{"{}", "null", `{"dir":null}`, `{"dir":"   "}`} {
		put("folder/dir", body, 400)
	}
	for _, body := range []string{"{}", "null", `{"enabled":null}`} {
		put("folders/setting", body, 400)
	}
	if s.Library.Dir() != root || s.Library.Size() != 2 || !s.Library.FoldersEnabled(ctx) {
		t.Fatal("invalid request changed settings")
	}
	put("folders/setting", `{"enabled":false}`, 200)
	put("folder/dir", `{"dir":""}`, 200)
	if s.Library.FoldersEnabled(ctx) || s.Library.Dir() != s.Config.MusicDir {
		t.Fatal("explicit reset failed")
	}
}

func TestFolderSyncWaitsForPublishedRows(t *testing.T) {
	t.Parallel()
	s, _, _ := setupClientTestServer(t)
	ctx := t.Context()
	h := s.Handler()
	token := issueTestClientToken(t, h)
	type delta struct {
		Version int64         `json:"version"`
		Tracks  []clientTrack `json:"tracks"`
		Deleted []int64       `json:"deleted_track_ids"`
	}
	get := func() delta {
		t.Helper()
		w := clientCall(h, "GET", clientAPI+"/library/sync?since=2", token, "", nil, "")
		var page delta
		if err := json.Unmarshal(w.Body.Bytes(), &page); err != nil || w.Code != 200 {
			t.Fatal(w.Body.String())
		}
		return page
	}
	old := s.Library.Snapshot()
	if err := s.Store.SaveTracks(ctx, 2, []store.TrackRow{{Path: "虚构专辑/song3.wav", Title: "新歌", Format: "wav"}}, nil); err != nil {
		t.Fatal(err)
	}
	if p := get(); p.Version != 2 || len(p.Tracks)+len(p.Deleted) != 0 {
		t.Fatal(p)
	}
	if err := s.Library.Load(ctx); err != nil {
		t.Fatal(err)
	}
	if p := get(); p.Version != 3 || len(p.Deleted) != 0 || len(p.Tracks) != 1 || p.Tracks[0].Title != "新歌" {
		t.Fatal(p)
	}
	if rows, more := old.Page(1, 1); len(rows) != 1 || more || rows[0].ID != 2 {
		t.Fatal("published page changed")
	}
}

func TestFolderQueueLimit(t *testing.T) {
	t.Parallel()
	for _, n := range []int{19999, 20000, 20001} {
		node := library.FolderNode{DirectTracks: 1, TotalTracks: n}
		w := httptest.NewRecorder()
		if !checkFolderQueue(w, node, false) || checkFolderQueue(w, node, true) != (n <= 20000) {
			t.Fatal(n, w.Code)
		}
	}
}

func TestFolderExplicitScope(t *testing.T) {
	t.Parallel()
	s, _, _ := setupClientTestServer(t)
	ctx := t.Context()
	if err := s.Store.SaveTracks(ctx, 2, []store.TrackRow{{Path: "虚构专辑/编外/3.wav", Title: "附录", Format: "wav"}}, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Library.Load(ctx); err != nil {
		t.Fatal(err)
	}
	id := library.FolderID("files", "虚构专辑")
	k := lists.FolderKey(id)
	if err := s.Lists.SetPlaylistListening(ctx, k, lists.Listening{Remember: true}); err != nil {
		t.Fatal(err)
	}
	now := time.Now().UnixMilli()
	for _, p := range []struct {
		recursive        bool
		track, pos, sess int64
	}{{true, 3, 12000, now - 100}, {false, 1, 1000, now}} {
		if err := s.Lists.RecordPlaylistProgress(ctx, lists.FolderPlaybackKey(id, p.recursive), store.PlaylistProgress{TrackID: p.track, Position: p.pos, SessionMS: p.sess, SampleMS: p.sess}); err != nil {
			t.Fatal(err)
		}
	}
	h := s.Handler()
	tok := issueTestClientToken(t, h)
	for _, u := range []string{clientAPI + "/folders/" + id + "?only=recursive", "/api/here?source=folder&id=" + id + "&only=recursive"} {
		w := clientCall(h, "GET", u, tok, "", nil, "")
		var r map[string]any
		if err := json.Unmarshal(w.Body.Bytes(), &r); err != nil {
			t.Fatal(err)
		}
		if w.Code != 200 {
			t.Fatal(w.Code)
		}
		if resume, ok := r["resume"].(map[string]any); !ok || resume["track_id"] != float64(3) {
			t.Errorf("expected recursive track 3, got %v", r["resume"])
		}
	}
	for _, only := range []string{"", "direct"} {
		w := clientCall(h, "GET", clientAPI+"/folders/"+id+"?only="+only, tok, "", nil, "")
		var r struct {
			Resume lists.Resume `json:"resume"`
		}
		if err := json.Unmarshal(w.Body.Bytes(), &r); err != nil || r.Resume.TrackID != 1 || r.Resume.Recursive || r.Resume.Position != 1000 {
			t.Fatal(w.Body.String())
		}
	}
	w := clientCall(h, "GET", clientAPI+"/folders/tree?summary=1", tok, "", nil, "")
	if w.Code != 200 || bytes.Contains(w.Body.Bytes(), []byte("nodes")) || !bytes.Contains(w.Body.Bytes(), []byte("available")) {
		t.Fatal(w.Body.String())
	}
}

func TestLargeFolderSendsFirstTracksBeforeMappingTheRest(t *testing.T) {
	s, _ := newServer(t)
	rows := make([]store.TrackRow, 4451)
	for i := range rows {
		title := fmt.Sprintf("山谷 <晨光> %05d", i)
		rows[i] = store.TrackRow{Path: "山川/" + title + ".flac", Root: "山川", Title: title, Artist: "云朵", DurationMS: 180000, Format: "flac", Tagged: true}
	}
	if err := s.Store.SaveTracks(t.Context(), 1, rows, nil); err != nil {
		t.Fatal(err)
	}
	s.Library = library.New(t.TempDir(), s.Store, s.Log)
	if err := s.Library.Load(t.Context()); err != nil {
		t.Fatal(err)
	}
	r := httptest.NewRequest("GET", "/folders/id?sort=title", nil)
	r.SetPathValue("id", library.FolderID(library.SourceFiles, "山川"))
	w := httptest.NewRecorder()
	early := false
	s.writeFolderDetail(w, r, func(_ library.SyncSnapshot, batch []store.TrackRow) any {
		if bytes.Contains(w.Body.Bytes(), []byte("00000")) {
			early = w.Flushed
		}
		return tvTracks(batch)
	})
	if !early {
		t.Error("整份映射完才开始发送")
	}
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	batches := 0
	s.writeFolderDetail(httptest.NewRecorder(), r.WithContext(ctx), func(_ library.SyncSnapshot, batch []store.TrackRow) any {
		batches++
		cancel()
		return tvTracks(batch)
	})
	if batches != 1 {
		t.Errorf("断开后仍映射了 %d 批", batches-1)
	}
	var obj map[string]json.RawMessage
	if err := json.Unmarshal(w.Body.Bytes(), &obj); err != nil {
		t.Fatal(err)
	}
	detail, _ := s.Library.Folder(r.PathValue("id"), "", "title")
	want, err := json.Marshal(tvTracks(detail.Tracks))
	if err != nil {
		t.Fatal(err)
	}
	obj["tracks"] = want
	var old bytes.Buffer
	if err := json.NewEncoder(&old).Encode(obj); err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(w.Body.Bytes(), old.Bytes()) {
		t.Fatal("分段写出的内容与原接口不同")
	}
}
