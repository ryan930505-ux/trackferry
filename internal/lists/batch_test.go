package lists

import (
	"context"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"

	"trackferry/internal/library"
	"trackferry/internal/store"
)

type batchFakeServer struct {
	playlistLibrary
	mu    sync.Mutex
	have  map[string]bool
	added []string
}

func (f *batchFakeServer) Prefix() string { return "nd:" }

func (f *batchFakeServer) PutInPlaylist(_ context.Context, listGUID, songGUID string, on bool) (bool, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if !on {
		return false, nil
	}
	key := listGUID + ":" + songGUID
	if f.have[key] {
		return false, nil
	}
	f.have[key] = true
	f.added = append(f.added, songGUID)
	return true, nil
}

func TestWritePlaylistsBatchLocalAndRemote(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	s := service(t, nil)
	root := s.Lib.Dir()
	for _, name := range []string{"b.flac", "c.mp3"} {
		if err := os.WriteFile(filepath.Join(root, name), []byte("x"), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	if err := s.St.SaveTracks(ctx, 2, []store.TrackRow{
		{Path: "a.flac", Title: "示例曲甲", Artist: "示例歌手", DurationMS: 200000},
		{Path: "b.flac", Title: "示例曲乙", Artist: "示例歌手", DurationMS: 210000},
		{Path: "c.mp3", Title: "示例曲丙", Artist: "示例歌手", DurationMS: 220000},
		{Path: "nd:r1", GUID: "r1", Title: "示例曲甲", Artist: "示例歌手", DurationMS: 200000},
		{Path: "nd:r2", GUID: "r2", Title: "示例曲乙", Artist: "示例歌手", DurationMS: 210000},
	}, nil); err != nil {
		t.Fatal(err)
	}
	remote := &batchFakeServer{
		playlistLibrary: playlistLibrary{kind: library.KindNavidrome},
		have:            map[string]bool{"pl1:r1": true},
	}
	s.Lib.Servers = []library.Server{remote}
	if err := s.St.SetSetting(ctx, library.SettingOrder, "files,navidrome"); err != nil {
		t.Fatal(err)
	}
	if err := s.Lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	t1, ok1 := s.Lib.ByPath("a.flac")
	t2, ok2 := s.Lib.ByPath("b.flac")
	t3, ok3 := s.Lib.ByPath("c.mp3")
	if !ok1 || !ok2 || !ok3 {
		t.Fatalf("missing test tracks: %v %v %v", ok1, ok2, ok3)
	}

	localList, err := s.CreateLocal(ctx, "通勤列表")
	if err != nil {
		t.Fatal(err)
	}

	// 1. 本地批量写入（含重复输入），自动去重并一次性写入
	res := s.WritePlaylistsBatch(ctx, []Song{
		{Track: t1.ID},
		{Track: t2.ID},
		{Track: t1.ID},
	}, []string{localList.ID})
	if len(res) != 1 || res[0].Status != "changed" || res[0].Added != 2 || res[0].Unchanged != 0 || res[0].Failed != 0 {
		t.Fatalf("first local batch: %+v", res)
	}

	// 2. 再次写入重叠曲目：1 首新加、1 首已在歌单中
	res = s.WritePlaylistsBatch(ctx, []Song{
		{Track: t2.ID},
		{Track: t3.ID},
	}, []string{localList.ID})
	if len(res) != 1 || res[0].Status != "changed" || res[0].Added != 1 || res[0].Unchanged != 1 || res[0].Failed != 0 {
		t.Fatalf("second local batch: %+v", res)
	}

	// 3. 全部已存在时返回 unchanged
	res = s.WritePlaylistsBatch(ctx, []Song{{Track: t1.ID}, {Track: t3.ID}}, []string{localList.ID})
	if len(res) != 1 || res[0].Status != "unchanged" || res[0].Added != 0 || res[0].Unchanged != 2 {
		t.Fatalf("unchanged local batch: %+v", res)
	}

	// 4. 同时写入本地 + 远端 + 只读目标：
	//    远端中 t1 已存在(unchanged)，t2 新加(added)，t3 远端没有(failed)；只读镜像失败；三者互不阻塞
	multi := s.WritePlaylistsBatch(ctx, []Song{
		{Track: t1.ID},
		{Track: t2.ID},
		{Track: t3.ID},
	}, []string{localList.ID, "navidrome~pl1", "mirror:9"})
	if len(multi) != 3 {
		t.Fatalf("expected 3 targets, got %+v", multi)
	}
	byID := map[string]BatchWriteTarget{}
	for _, r := range multi {
		byID[r.ID] = r
	}
	if got := byID[localList.ID]; got.Status != "unchanged" || got.Unchanged != 3 {
		t.Fatalf("local target in multi: %+v", got)
	}
	if got := byID["navidrome~pl1"]; got.Status != "failed" || got.Added != 1 || got.Unchanged != 1 || got.Failed != 1 || !strings.Contains(got.Message, "新增 1 首") {
		t.Fatalf("remote target in multi: %+v", got)
	}
	if got := byID["mirror:9"]; got.Status != "failed" || got.Failed != 3 {
		t.Fatalf("readonly target in multi: %+v", got)
	}
	if len(remote.added) != 1 || remote.added[0] != "r2" {
		t.Fatalf("remote added = %v, want [r2]", remote.added)
	}
}

// bulkFakeServer adds many songs per call, as Navidrome, Jellyfin and 飞牛音乐 do.
type bulkFakeServer struct {
	playlistLibrary
	held     []string
	calls    int
	gets     int
	failFrom int // songs after this many go in with an error; 0: none fail
	puts     int
}

func (f *bulkFakeServer) Prefix() string { return "nd:" }

func (f *bulkFakeServer) PlaylistSongs(context.Context, string) ([]library.RemoteSong, error) {
	f.gets++
	out := make([]library.RemoteSong, 0, len(f.held))
	for _, g := range f.held {
		out = append(out, library.RemoteSong{GUID: g})
	}
	return out, nil
}

func (f *bulkFakeServer) PutInPlaylist(context.Context, string, string, bool) (bool, error) {
	f.puts++
	return true, nil
}

func (f *bulkFakeServer) AddToPlaylist(_ context.Context, _ string, guids []string) (int, error) {
	f.calls++
	if f.failFrom > 0 && len(guids) > f.failFrom {
		f.held = append(f.held, guids[:f.failFrom]...)
		return f.failFrom, context.DeadlineExceeded
	}
	f.held = append(f.held, guids...)
	return len(guids), nil
}

func TestWritePlaylistsBatchBulkRemote(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	s := service(t, nil)
	rows := []store.TrackRow{}
	for _, g := range []string{"r1", "r2", "r3", "r4"} {
		rows = append(rows, store.TrackRow{Path: "nd:" + g, GUID: g, Title: "示例曲" + g, Artist: "示例歌手", DurationMS: 200000})
	}
	if err := s.St.SaveTracks(ctx, 2, rows, nil); err != nil {
		t.Fatal(err)
	}
	remote := &bulkFakeServer{playlistLibrary: playlistLibrary{kind: library.KindNavidrome}, held: []string{"r2"}}
	s.Lib.Servers = []library.Server{remote}
	if err := s.St.SetSetting(ctx, library.SettingOrder, "navidrome"); err != nil {
		t.Fatal(err)
	}
	if err := s.Lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	var songs []Song
	for _, g := range []string{"r4", "r2", "r1", "r3"} {
		tr, ok := s.Lib.ByPath("nd:" + g)
		if !ok {
			t.Fatalf("missing %s", g)
		}
		songs = append(songs, Song{Track: tr.ID})
	}

	res := s.WritePlaylistsBatch(ctx, songs, []string{"navidrome~pl1"})
	if len(res) != 1 || res[0].Status != "changed" || res[0].Added != 3 || res[0].Unchanged != 1 {
		t.Fatalf("bulk batch: %+v", res)
	}
	if remote.gets != 1 || remote.calls != 1 || remote.puts != 0 {
		t.Fatalf("reads %d, bulk calls %d, single puts %d; want 1, 1, 0", remote.gets, remote.calls, remote.puts)
	}
	if got := strings.Join(remote.held, ","); got != "r2,r4,r1,r3" {
		t.Fatalf("playlist order = %s", got)
	}

	// 两端一起写同一目标，后来的请求要看到前一个请求确认的成员。
	remote.held = nil
	var wg sync.WaitGroup
	results := make([]BatchWriteTarget, 8)
	for i := range results {
		wg.Go(func() { results[i] = s.WritePlaylistsBatch(ctx, songs, []string{"navidrome~pl1"})[0] })
	}
	wg.Wait()
	total := 0
	for _, r := range results {
		total += r.Added
		if r.Added+r.Unchanged != len(songs) {
			t.Fatalf("inconsistent: %+v", r)
		}
	}
	if total != len(songs) || len(remote.held) != len(songs) {
		t.Fatalf("duplicate writes: %d, %v", total, remote.held)
	}

	// 中途断掉：已加入的照实算，其余算失败，提示用中文说清楚。
	remote.held, remote.failFrom = nil, 2
	res = s.WritePlaylistsBatch(ctx, songs, []string{"navidrome~pl1"})
	if res[0].Status != "failed" || res[0].Added != 2 || res[0].Failed != 2 || !strings.Contains(res[0].Message, "新增 2 首") || !strings.Contains(res[0].Message, "太慢") {
		t.Fatalf("partial bulk batch: %+v", res)
	}
}

type rejectBatchServer struct{ bulkFakeServer }

func (r *rejectBatchServer) AddToPlaylist(_ context.Context, _ string, ids []string) (int, error) {
	return 0, context.DeadlineExceeded
}
func TestBatchCountsAtCapacityAndRemoteAliases(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	s := service(t, nil)
	l, e := s.CreateLocal(ctx, "模拟满歌单")
	if e != nil {
		t.Fatal(e)
	}
	n, _ := localID(l.ID)
	items := []store.ListItem{}
	for i := 0; i < 1999; i++ {
		items = append(items, store.ListItem{Title: fmt.Sprint("虚构歌", i), Artist: "虚构歌手"})
	}
	if _, e = s.St.AddListItems(ctx, n, items); e != nil {
		t.Fatal(e)
	}
	res := s.WritePlaylistsBatch(ctx, []Song{{Key: "fixture:1", Title: "虚构歌0", Artist: "虚构歌手"}, {Key: "fixture:2", Title: "新增甲", Artist: "虚构歌手"}, {Key: "fixture:3", Title: "新增乙", Artist: "虚构歌手"}}, []string{l.ID})[0]
	actual, _ := s.St.ListItems(ctx, n)
	t.Logf("local size=%d: %+v", len(actual), res)
	if res.Unchanged != 1 || res.Failed != 1 || res.Added != 1 {
		t.Error("want 1 existing, 1 added, 1 failed")
	}
	if e = s.St.SaveTracks(ctx, 2, []store.TrackRow{{Path: "nd:r1", GUID: "r1", Title: "示例曲甲", Artist: "示例歌手", DurationMS: 200000}}, nil); e != nil {
		t.Fatal(e)
	}
	r := &rejectBatchServer{bulkFakeServer{playlistLibrary: playlistLibrary{kind: library.KindNavidrome}}}
	s.Lib.Servers = []library.Server{r}
	if e = s.St.SetSetting(ctx, library.SettingOrder, "navidrome"); e != nil {
		t.Fatal(e)
	}
	if e = s.Lib.Load(ctx); e != nil {
		t.Fatal(e)
	}
	tr, _ := s.Lib.ByPath("nd:r1")
	res = s.WritePlaylistsBatch(ctx, []Song{{Track: tr.ID}, {Key: "fixture:4", Title: "示例曲甲", Artist: "示例歌手"}}, []string{"navidrome~pl1"})[0]
	t.Logf("remote held=%v: %+v", r.held, res)
	if res.Unchanged != 0 || res.Failed != 2 || res.Added != 0 {
		t.Error("empty remote playlist, no existing songs")
	}
}

func TestPlaylistLockIsCancellableAndPerTarget(t *testing.T) {
	t.Parallel()
	s := &Service{}
	release, err := s.lockPlaylist(t.Context(), "test~a")
	if err != nil {
		t.Fatal(err)
	}
	defer release()
	other, err := s.lockPlaylist(t.Context(), "test~b")
	if err != nil {
		t.Fatal(err)
	}
	other()
	ctx, cancel := context.WithCancel(t.Context())
	cancel()
	if _, err := s.lockPlaylist(ctx, "test~a"); err != context.Canceled {
		t.Fatal(err)
	}
}
