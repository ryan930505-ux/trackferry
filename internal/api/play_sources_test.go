package api

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"slices"
	"strings"
	"testing"
	"time"

	"trackferry/internal/library"
	"trackferry/internal/lists"
	"trackferry/internal/online"
	"trackferry/internal/playlist"
	"trackferry/internal/routing"
	"trackferry/internal/sessions"
	"trackferry/internal/store"
	"trackferry/internal/stream"
	"trackferry/internal/takeover"
)

// madeUpServer 是一台假的曲库服务器，down 时什么都读不到。
type madeUpServer struct {
	library.Server
	down bool
}

func (*madeUpServer) Kind() string   { return library.KindJellyfin }
func (*madeUpServer) Name() string   { return "示例服务器" }
func (*madeUpServer) Prefix() string { return "jf:" }
func (*madeUpServer) Linked() bool   { return true }
func (*madeUpServer) Ready() bool    { return true }

func (m *madeUpServer) songs() ([]library.RemoteSong, error) {
	if m.down {
		return nil, errors.New("连不上")
	}
	return []library.RemoteSong{{GUID: "b", Title: "远方二"}, {GUID: "没有的", Title: "远方零"}, {GUID: "a", Title: "远方一"}, {GUID: "b", Title: "远方二"}}, nil
}
func (m *madeUpServer) Favorites(context.Context) ([]library.RemoteSong, error) { return m.songs() }
func (m *madeUpServer) PlaylistSongs(context.Context, string) ([]library.RemoteSong, error) {
	return m.songs()
}
func (m *madeUpServer) Playlists(context.Context) ([]library.RemoteList, error) {
	if m.down {
		return nil, errors.New("连不上")
	}
	return []library.RemoteList{{GUID: "p", Name: "服务器歌单"}}, nil
}

// madeUpNet 是假的在线平台：一张榜单、一位歌手，其余都连不上。
type madeUpNet struct{}

func (madeUpNet) RoundTrip(r *http.Request) (*http.Response, error) {
	q, body := r.URL.Query(), ""
	switch {
	case q.Get("type") == "bang" && q.Get("data") == "content":
		body = `{"musiclist":[{"id":"1","name":"榜上一","artist":"在线歌手"},{"id":"2","name":"歌05","artist":"歌手甲"},{"id":"1","name":"榜上一","artist":"在线歌手"},{"id":"3","name":"榜上三","artist":"在线歌手"}]}`
	case q.Get("stype") == "artist2music" && q.Get("artistid") == "7":
		body = `{"artist":"在线歌手","total":"2","musiclist":[{"musicrid":"MUSIC_1","name":"榜上一","artist":"在线歌手"},{"musicrid":"MUSIC_9","name":"另一首","artist":"在线歌手"}]}`
	default:
		return nil, &url.Error{Op: "Get", URL: "x", Err: errors.New("连不上")}
	}
	return &http.Response{StatusCode: 200, Header: http.Header{}, Body: io.NopCloser(strings.NewReader(body)), Request: r}, nil
}

type sources struct {
	*Server
	web caller
	srv *madeUpServer
	n   int
}

// sourceServer 有 20 首文件、2 首服务器的歌，和各种列表。
func sourceServer(t *testing.T) *sources {
	t.Helper()
	s, _ := newServer(t)
	setupAdminUser(t, s, "AdminPass123!")
	x := &sources{Server: s, srv: &madeUpServer{}}
	var rows []store.TrackRow
	for i := range 20 {
		dir := []string{"流行", "流行/子目录", "儿歌", "儿歌/更里面"}[i%4]
		r := store.TrackRow{Path: fmt.Sprintf("%s/%02d.mp3", dir, 20-i), Title: fmt.Sprintf("歌%02d", (i*7)%20), Artist: "歌手" + string([]rune("甲乙丙")[i%3]),
			Album: "示例辑", AlbumID: fmt.Sprint("辑", i%2), Cover: "c", DurationMS: 200000, AddedMS: int64(i / 3), Format: "mp3", Tagged: true}
		switch i {
		case 4:
			r.Title = "歌13 (Live)"
		case 5:
			r.Cover = ""
		case 6:
			r.DurationMS = 5000
		}
		rows = append(rows, r)
	}
	rows = append(rows, store.TrackRow{Path: "jf:a", GUID: "a", Title: "远方一", Artist: "远方", DurationMS: 200000, Format: "mp3", Tagged: true},
		store.TrackRow{Path: "jf:b", GUID: "b", Title: "远方二", Artist: "远方", DurationMS: 200000, Format: "mp3", Tagged: true})
	if err := s.Store.SaveTracks(t.Context(), 1, rows, nil); err != nil {
		t.Fatal(err)
	}
	s.Library = library.New(t.TempDir(), s.Store, s.Log)
	s.Library.Servers = []library.Server{x.srv}
	x.set(t, library.SettingOrder, "files,jellyfin")
	x.load(t)
	client := &http.Client{Transport: madeUpNet{}}
	s.Router = &routing.Router{Library: s.Library, Online: online.New(s.Log, client, fakeLyricProvider{name: "kuwo"})}
	s.Stream = stream.New("http://nas", t.TempDir())
	s.Lists = &lists.Service{St: s.Store, Lib: s.Library, Online: s.Router.Online, Log: s.Log,
		Charts: &online.ChartReader{Client: client}, Catalog: &online.Catalog{Kuwo: &online.KuwoCatalog{Client: client}}}
	if err := s.Lists.Start(t.Context()); err != nil {
		t.Fatal(err)
	}
	s.Sessions = sessions.New(s.Store, s.Library, s.Log)
	t.Cleanup(func() { _ = s.Sessions.Close() })
	h := s.Handler()
	x.web = caller{t: t, h: h, ck: loginCookie(t, h, "", "AdminPass123!", "")}
	return x
}

func (x *sources) set(t *testing.T, key, value string) {
	t.Helper()
	if err := x.Store.SetSetting(t.Context(), key, value); err != nil {
		t.Fatal(err)
	}
}

func (x *sources) load(t *testing.T) {
	t.Helper()
	if err := x.Library.Load(t.Context()); err != nil {
		t.Fatal(err)
	}
}

func (x *sources) localList(t *testing.T) string {
	t.Helper()
	l, err := x.Lists.CreateLocal(t.Context(), "混合")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := x.Lists.Add(t.Context(), l.ID, []lists.Song{{Track: 9}, {Title: "只有线上有", Artist: "某人"}, {Track: 3}, {Track: 12}, {Title: "又一首", Artist: "某人"}}); err != nil {
		t.Fatal(err)
	}
	return l.ID
}

func (x *sources) make(source obj, mode string, more obj, code int) sessionReply {
	x.web.t.Helper()
	x.n++
	body := obj{"key": fmt.Sprint("k", x.n), "source": source, "mode": mode}
	for k, v := range more {
		body[k] = v
	}
	return x.web.do("POST", "", body, code)
}

// all 是一份会话这一轮的全部，按播放顺序。
func (x *sources) all(id string) (out []string) {
	x.web.t.Helper()
	r := x.web.do("GET", "/"+id+"/window?from=0&limit=500", nil, 200)
	for _, e := range r.Window[:r.Total] {
		out = append(out, songKey(e.ID, e.Online))
	}
	return out
}

func songKey(id int64, online string) string {
	if id > 0 {
		return fmt.Sprint(id)
	}
	return online
}

type hereReply struct {
	List  string
	Error string
	Songs []struct {
		ID     int64
		Online string
		Ref    string
		Title  string
	}
	Resume *lists.Resume
}

// here 是现有接口对同一来源的展开。
func (x *sources) here(query string) (r hereReply, code int) {
	x.web.t.Helper()
	w, _ := doJSONReq(x.web.t, x.web.h, "GET", "/api/here?"+query, nil, x.web.ck, "")
	if err := json.Unmarshal(w.Body.Bytes(), &r); err != nil {
		x.web.t.Fatal(query, w.Body.String())
	}
	return r, w.Code
}

func (r hereReply) keys() (out []string) {
	for _, s := range r.Songs {
		out = append(out, songKey(s.ID, s.Online))
	}
	return out
}

// 每种来源都和现有接口逐首比对，再从中间一首开始、插到下一首、加到队尾各走一遍。
func TestPlaySourcesMatchHere(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	local := x.localList(t)
	for _, id := range []int64{2, 9, 5} {
		if _, err := x.Lists.WriteFavorites(t.Context(), lists.Song{Track: id}, true, []string{lists.HomeLocal}); err != nil {
			t.Fatal(err)
		}
	}
	pop, kids := library.FolderID("files", "流行"), library.FolderID("files", "儿歌")
	esc := url.QueryEscape
	type both struct {
		here   string
		source obj
	}
	cases := []both{
		{"source=library", obj{"type": "library"}},
		{"source=library&order=added", obj{"type": "library", "sort": "added"}},
		{"source=library&order=name", obj{"type": "library", "sort": "name"}},
		{"source=album&id=" + esc("辑1"), obj{"type": "album", "id": "辑1"}},
		{"source=album&order=title&id=" + esc("辑1"), obj{"type": "album", "id": "辑1", "sort": "title"}},
		{"source=artist&name=" + esc("歌手甲"), obj{"type": "artist", "id": "歌手甲"}},
		{"source=folder&id=" + pop, obj{"type": "folder", "id": pop}},
		{"source=folder&only=direct&id=" + pop, obj{"type": "folder", "id": pop, "recursive": false}},
		{"source=folder&only=recursive&id=" + pop, obj{"type": "folder", "id": pop, "recursive": true}},
		{"source=folder&only=recursive&order=title&id=" + kids, obj{"type": "folder", "id": kids, "recursive": true, "sort": "title"}},
		{"source=folder&only=recursive&order=added&id=" + kids, obj{"type": "folder", "id": kids, "recursive": true, "sort": "added"}},
		{"source=folder&only=recursive", obj{"type": "folder", "recursive": true}},
		{"source=favorites", obj{"type": "favorites"}},
		{"source=favorites&only=library", obj{"type": "favorites", "only": "library"}},
		{"source=favorites&id=local", obj{"type": "favorites", "source": "local"}},
		{"source=favorites&id=jellyfin", obj{"type": "favorites", "source": "jellyfin"}},
		{"source=playlist&id=" + local, obj{"type": "playlist", "id": local}},
		{"source=playlist&only=library&id=" + local, obj{"type": "playlist", "id": local, "only": "library"}},
		{"source=playlist&id=jellyfin~p", obj{"type": "playlist", "id": "jellyfin~p"}},
		{"source=playlist&id=chart:kuwo:hot", obj{"type": "chart", "id": "chart:kuwo:hot"}},
		{"source=playlist&id=artist:kuwo:7", obj{"type": "playlist", "id": "artist:kuwo:7"}},
	}
	compare := func(name string) {
		for _, c := range cases {
			want, code := x.here(c.here)
			if code != 200 || len(want.Songs) < 2 {
				t.Fatal(name, c.here, code, want.Error, len(want.Songs))
			}
			got := x.make(c.source, "order", nil, 201)
			if a, b := x.all(got.ID), want.keys(); !slices.Equal(a, b) || got.List != want.List {
				t.Fatalf("%s %s：\n会话 %s %v\n现有 %s %v", name, c.here, got.List, a, want.List, b)
			}
			mid := want.Songs[len(want.Songs)/2]
			at := obj{"track_id": mid.ID}
			if mid.Online != "" {
				at = obj{"ref": mid.Ref, "online": mid.Online}
			}
			if r := x.make(c.source, "loop", at, 201); r.Index != len(want.Songs)/2 {
				t.Fatal(name, c.here, "起点不对", r.Index)
			}
			one := x.make(ids(1), "order", nil, 201)
			for _, where := range []string{"next", "end"} {
				x.web.do("POST", "/"+one.ID+"/ops", obj{"rev": 0, "ops": []obj{{"op": "insert", "key": where, "where": where, "source": c.source}}}, 200)
				rest := slices.DeleteFunc(want.keys(), func(k string) bool { return k == "1" })
				if a := x.all(one.ID); a[0] != "1" || !slices.Equal(a[1:], rest) {
					t.Fatal(name, c.here, where, a, rest)
				}
			}
		}
	}
	compare("默认")

	// 每张列表自己的播放方式：按名称排、按顺序放一次、接着上次放。
	for _, key := range []string{lists.FolderKey(pop), lists.AlbumKey("辑1"), local} {
		if err := x.Lists.SetPlaylistListening(t.Context(), key, lists.Listening{Ordered: true, Remember: true, ByTitle: true}); err != nil {
			t.Fatal(err)
		}
	}
	compare("改过播放方式")
	for _, c := range []both{cases[3], cases[7], cases[8], cases[16]} {
		want, _ := x.here(c.here)
		id, _, _ := strings.Cut(strings.TrimPrefix(c.here, "source="), "&")
		key := map[string]string{"album": lists.AlbumKey("辑1"), "playlist": local, "folder": lists.FolderPlaybackKey(pop, c.source["recursive"] == true)}[id]
		for _, done := range []bool{false, true} {
			now := time.Now().UnixMilli()
			if err := x.Lists.RecordPlaylistProgress(t.Context(), key, store.PlaylistProgress{TrackID: firstLibrary(want, 1), Position: 23000, Finished: done, SessionMS: now, SampleMS: now}); err != nil {
				t.Fatal(err)
			}
			want, _ = x.here(c.here)
			got := x.make(c.source, "shuffle", nil, 201)
			if !got.Resumed || want.Resume == nil || got.Index != want.Resume.Index || got.PositionMS != want.Resume.Position || got.PlaylistID != key || got.Mode != "order" {
				t.Fatalf("%s 接着上次：%+v %+v", c.here, got.sessionView, want.Resume)
			}
		}
		if r := x.make(c.source, "loop", obj{"start": 0}, 201); r.Resumed || r.Index != 0 || r.PositionMS != 0 {
			t.Fatal("点了哪首就从哪首放", r.Index, r.PositionMS)
		}
	}
	if r := x.make(cases[6].source, "loop", obj{"from_start": true}, 201); r.Resumed || r.Index != 0 || r.Mode != "order" {
		t.Fatalf("从头播放：%+v", r.sessionView)
	}
}

// firstLibrary 是第 n 首起头一首曲库里的歌。
func firstLibrary(r hereReply, n int) int64 {
	for _, s := range r.Songs[n:] {
		if s.ID > 0 {
			return s.ID
		}
	}
	return 0
}

func TestPlaySourceSearch(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	search := func(q string) (out []string) {
		w, _ := doJSONReq(t, x.web.h, "GET", "/api/library/search?q="+url.QueryEscape(q), nil, x.web.ck, "")
		var r struct{ Tracks []store.TrackRow }
		if json.Unmarshal(w.Body.Bytes(), &r) != nil {
			t.Fatal(w.Body.String())
		}
		seen := map[string]bool{}
		for _, row := range r.Tracks {
			if title := bareTitle(row.Title); !seen[title] {
				seen[title] = true
				out = append(out, fmt.Sprint(row.ID))
			}
		}
		return out
	}
	for _, q := range []string{"歌", "歌手甲", "示例辑 乙", "远方", "歌手己"} { // 最后一个一首没有，给差一个字的
		if got, want := x.all(x.make(obj{"type": "search", "q": q}, "order", nil, 201).ID), search(q); len(want) == 0 || !slices.Equal(got, want) {
			t.Fatal(q, got, want)
		}
	}
	// 同名的只留一首，点了哪首就留哪首。
	titles := map[string][]int64{}
	for _, row := range x.Library.AllTracks() {
		titles[bareTitle(row.Title)] = append(titles[bareTitle(row.Title)], row.ID)
	}
	pair := titles["歌13"]
	if len(pair) != 2 {
		t.Fatal(pair)
	}
	for i, id := range pair {
		r := x.make(obj{"type": "search", "q": "歌"}, "order", obj{"track_id": id}, 201)
		if all := x.all(r.ID); all[r.Index] != fmt.Sprint(id) || slices.Contains(all, fmt.Sprint(pair[1-i])) {
			t.Fatal(id, all)
		}
	}
	for in, want := range map[string]string{"晴天 (Live)": "晴天", "晴天 - 现场版": "晴天", "(完整)": "(完整)", "Hello, World": "helloworld", "晴天-《叶惠美》": "晴天"} {
		if got := bareTitle(in); got != want {
			t.Errorf("%s → %s", in, got)
		}
	}
}

// 随手翻到的、随机：不重复，排除的不放；明确点的列表不受排除影响。
// 曲库页随手翻到的一页一页取，和同一个 seed 的播放会话是同一轮；手选的歌说已经打乱好，就照给的顺序放。
func TestShelfPagesAreOneRound(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	shelf := func(query string, code int) (r struct {
		Round int
		Picks []store.TrackRow
	}) {
		w, _ := doJSONReq(t, x.web.h, "GET", "/api/library/shelf"+query, nil, x.web.ck, "")
		if w.Code != code || json.Unmarshal(w.Body.Bytes(), &r) != nil {
			t.Fatal(query, w.Code, w.Body.String())
		}
		return r
	}
	var seen []string
	for from := 0; ; from += 12 {
		r := shelf(fmt.Sprint("?seed=7&from=", from), 200)
		for _, p := range r.Picks {
			seen = append(seen, fmt.Sprint(p.ID))
		}
		if len(seen) >= r.Round || len(r.Picks) == 0 {
			break
		}
	}
	one := x.make(obj{"type": "shelf", "seed": 7}, "order", nil, 201)
	if len(seen) < 13 || !slices.Equal(seen, x.all(one.ID)) {
		t.Fatal(seen, x.all(one.ID))
	}
	if r := shelf("?seed=7&from=9999", 200); len(r.Picks) != 0 || r.Round != len(seen) {
		t.Fatalf("%+v", r)
	}
	shelf("?seed=x", 400)
	if r := shelf("", 200); r.Round != 0 || len(r.Picks) == 0 {
		t.Fatalf("不带 seed 的旧用法变了：%+v", r)
	}

	songs := ids(5, 3, 9, 1, 7)
	songs["dealt"] = true
	dealt := x.make(songs, "shuffle", obj{"start": 2}, 201)
	if got := x.all(dealt.ID); dealt.Index != 2 || dealt.Mode != playlist.Shuffle || !slices.Equal(got, []string{"5", "3", "9", "1", "7"}) {
		t.Fatal(dealt.Index, dealt.Mode, got)
	}
	if e := dealt.Window[0]; e.AlbumID == "" {
		t.Fatalf("少了专辑编号：%+v", e)
	}
}

func TestPlaySourceRandom(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	kids := library.FolderID("files", "儿歌")
	if err := x.Lists.SetRandomExcluded(t.Context(), lists.FolderKey(kids), true); err != nil {
		t.Fatal(err)
	}
	inKids := x.all(x.make(obj{"type": "folder", "id": kids, "recursive": true}, "order", nil, 201).ID)
	if len(inKids) != 10 {
		t.Fatal("明确点的文件夹少了歌", inKids)
	}
	clean := func(name string, got []string, n int) {
		t.Helper()
		if slices.ContainsFunc(got, func(k string) bool { return slices.Contains(inKids, k) }) {
			t.Fatal(name, "放了排除的", got)
		}
		if s := slices.Compact(slices.Sorted(slices.Values(got))); len(s) != len(got) || len(got) != n {
			t.Fatal(name, "重复或数量不对", got)
		}
	}
	random := x.make(obj{"type": "random"}, "order", nil, 201)
	clean("随机", x.all(random.ID), len(x.Library.RandomIDs(1000)))
	if random.Mode != "shuffle" {
		t.Fatal(random.Mode)
	}
	shelf := obj{"type": "shelf", "seed": 5}
	round := x.all(x.make(shelf, "order", nil, 201).ID)
	clean("随手翻到的", round, 12) // 文件夹外 10 首加服务器 2 首，都在 1–12 分钟里
	// 从第 5 首往下，随机模式也沿着这一轮；下一轮重新打乱。
	r := x.make(shelf, "shuffle", obj{"start": 4}, 201)
	if r.Index != 4 || r.Mode != "shuffle" || !slices.Equal(x.all(r.ID), round) || len(r.Window) <= r.Total || r.Window[r.Total].Round != 1 {
		t.Fatal(r.Index, r.Mode, x.all(r.ID), round)
	}
	if other := x.all(x.make(obj{"type": "shelf", "seed": 6}, "order", nil, 201).ID); slices.Equal(other, round) {
		t.Fatal("换一批还是同一轮")
	}
	// 收藏里挑：没有收藏时退回整个曲库。
	clean("从收藏挑", x.all(x.make(obj{"type": "random", "pool": "favorites"}, "loop", nil, 201).ID), len(x.Library.RandomIDs(1000)))
}

// 单首和五首各走一遍：自动接歌、插播、队尾、放到底、恢复。
func TestPlaySessionFollows(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	pool := len(x.Library.RandomIDs(1000))
	for _, n := range []int{1, 5} {
		var picked []int64
		for i := range n {
			picked = append(picked, int64(i+1))
		}
		one := x.make(ids(picked...), "order", obj{"follow": true, "list": "手选"}, 201)
		all := x.all(one.ID)
		extra := 0
		for _, id := range x.Library.RandomIDs(1000) {
			if !slices.Contains(picked, id) {
				extra++
			}
		}
		if one.List != "手选" || len(all) != n+extra || extra < pool-n || one.Window[0].Kind != "listed" || one.Window[n].Kind != "auto" {
			t.Fatal(n, len(all), extra, pool)
		}
		at := "/" + one.ID
		r := x.web.do("POST", at+"/ops", obj{"rev": one.Rev, "ops": []obj{
			{"op": "insert", "key": "a", "where": "end", "source": ids(21)},
			{"op": "insert", "key": "b", "where": "next", "source": ids(22)}}}, 200)
		var kinds []string
		for _, e := range r.Window {
			kinds = append(kinds, e.Kind)
		}
		if r.Window[1].ID != 22 || r.Window[n+1].ID != 21 || slices.Contains(kinds[n+2:], "queued") {
			t.Fatal(n, kinds)
		}
		last := r.Window[len(r.Window)-1]
		r = x.web.do("POST", at+"/ops", obj{"rev": r.Rev, "ops": []obj{{"op": "at", "slot": last.Slot, "round": 0, "position_ms": 1, "seq": 1, "paused": true}}}, 200)
		if r.Index != r.Total-1 {
			t.Fatal(r.Index, r.Total)
		}
		x.Sessions.Close()
		x.Sessions = sessions.New(x.Store, x.Library, x.Log)
		if back := x.web.do("POST", at+"/restore", nil, 200); back.At != last.Slot || back.List != "手选" || len(x.all(one.ID)) != r.Total {
			t.Fatalf("%+v", back.sessionView)
		}
	}
	// 播放中排除：还没轮到的自动接的歌不放，自己点的照放。
	one := x.make(ids(1), "order", obj{"follow": true}, 201)
	if one.List != "接着随机放" {
		t.Fatal(one.List)
	}
	if err := x.Lists.SetRandomExcluded(t.Context(), lists.FolderKey(library.FolderID("files", "流行")), true); err != nil {
		t.Fatal(err)
	}
	skipped := 0
	for i, e := range x.web.do("GET", "/"+one.ID+"/window", nil, 200).Window {
		if e.Playable == x.Library.RandomExcluded(e.ID) && i > 0 || i == 0 && !e.Playable {
			t.Fatalf("%+v", e)
		}
		if !e.Playable {
			skipped++
		}
	}
	if skipped == 0 {
		t.Fatal("没有跳过排除的")
	}
	// 设置里关了就不接。
	x.set(t, takeover.SettingSingle, "off")
	if off := x.make(ids(1), "order", obj{"follow": true}, 201); off.Total != 1 {
		t.Fatal(off.Total)
	}
}

func TestPlaySourceRefusals(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	empty, err := x.Lists.CreateLocal(t.Context(), "空的")
	if err != nil {
		t.Fatal(err)
	}
	refuse := func(source obj, code int, want string) {
		t.Helper()
		if r := x.make(source, "loop", nil, code); r.Error != want {
			t.Fatal(source, r.Error)
		}
		// 插入时同样直说，列表不动。
		one := x.make(ids(1), "order", nil, 201)
		if r := x.web.do("POST", "/"+one.ID+"/ops", obj{"rev": 0, "ops": []obj{{"op": "insert", "key": "x", "where": "end", "source": source}}}, code); r.Error != want || len(x.all(one.ID)) != 1 {
			t.Fatal(source, r.Error)
		}
		x.web.do("DELETE", "/"+one.ID, nil, 204)
	}
	for _, c := range []struct {
		source obj
		code   int
		err    string
	}{
		{obj{"type": "playlist", "id": empty.ID}, 404, "empty"},
		{obj{"type": "favorites", "source": "local"}, 404, "empty"},
		{obj{"type": "search", "q": "没有这样的歌名"}, 404, "empty"},
		{obj{"type": "artist", "id": "没有这个人"}, 404, "empty"},
		{obj{"type": "album", "id": "没有"}, 404, "empty"},
		{obj{"type": "folder", "id": "没有"}, 404, "no_folder"},
		{obj{"type": "playlist", "id": "local:999"}, 404, "no_list"},
		{obj{"type": "chart", "id": "chart:qq:hot"}, 502, "lists"},
		{obj{"type": "playlist", "id": "artist:kuwo:8"}, 502, "lists"},
		{obj{"type": "library", "sort": "artist"}, 400, "bad_order"},
		{obj{"type": "shelf"}, 400, "bad_seed"},
		{obj{"type": "random", "pool": "?"}, 400, "bad_pool"},
		{obj{"type": "search", "q": " "}, 400, "bad_query"},
		{obj{"type": "library", "id": 5}, 400, "bad_list"},
	} {
		refuse(c.source, c.code, c.err)
	}
	x.srv.down = true
	refuse(obj{"type": "playlist", "id": "jellyfin~p"}, 502, "lists")
	refuse(obj{"type": "favorites", "source": "jellyfin"}, 502, "lists")
	refuse(obj{"type": "favorites"}, 502, "lists")
	if r := x.make(obj{"type": "library"}, "loop", obj{"track_id": 999}, 409); r.Error != "track_moved" {
		t.Fatal(r.Error)
	}
	if list := x.web.do("GET", "", nil, 200).Sessions; len(list) != 0 {
		t.Fatal("读不到时留下了空会话", len(list))
	}
	// 没登录的、固定令牌都不能用。
	for _, c := range []caller{{t: t, h: x.web.h}, {t: t, h: x.web.h, token: x.Token}} {
		c.do("POST", "", obj{"key": "k", "source": obj{"type": "library"}, "mode": "loop"}, 401)
	}
	s, _ := newServer(t)
	setupAdminUser(t, s, "AdminPass123!")
	s.Library = library.New(t.TempDir(), s.Store, s.Log)
	s.Sessions = sessions.New(s.Store, s.Library, s.Log)
	h := s.Handler()
	web := caller{t: t, h: h, ck: loginCookie(t, h, "", "AdminPass123!", "")}
	for _, kind := range []obj{{"type": "library"}, {"type": "random"}, {"type": "shelf", "seed": 1}} {
		if r := web.do("POST", "", obj{"key": "k", "source": kind, "mode": "loop"}, 404); r.Error != "empty" {
			t.Fatal("空曲库", kind, r.Error)
		}
	}
}

// 曲库正在扫描：写了一半的不会混进来；扫完以后，失效的找回，过半失效就按来源重新展开。
func TestPlaySessionMends(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	pop := library.FolderID("files", "流行")
	source := obj{"type": "folder", "id": pop, "recursive": true}
	before := x.make(source, "order", obj{"start": 3}, 201)
	on := before.Window[3]
	row, _ := x.Library.Track(on.ID)
	at := "/" + before.ID
	x.web.do("POST", at+"/ops", obj{"rev": 0, "ops": []obj{
		{"op": "insert", "key": "a", "where": "next", "source": ids(21)}, {"op": "insert", "key": "b", "where": "end", "source": ids(22)}}}, 200)
	old := x.all(before.ID)

	// 扫描写到一半：删了又加，还没发布，看到的仍是扫描前的样子。
	var gone []int64
	var again []store.TrackRow
	for _, r := range x.Library.AllTracks() {
		if strings.HasPrefix(r.Path, "流行") {
			gone = append(gone, r.ID)
			r.ID, r.ListRoot, r.ListRel = 0, "", ""
			again = append(again, r)
		}
	}
	if err := x.Store.DropTracks(t.Context(), gone); err != nil {
		t.Fatal(err)
	}
	if err := x.Store.SaveTracks(t.Context(), 2, again, nil); err != nil {
		t.Fatal(err)
	}
	if !slices.Equal(x.all(before.ID), old) || x.make(source, "order", nil, 201).Total != len(gone) {
		t.Fatal("扫描没完就变了")
	}
	x.load(t)
	now := x.web.do("GET", at+"/window", nil, 200)
	fresh, _ := x.Library.ByListPath(row.ListPath())
	if now.At != before.At || now.Rev == before.Rev || now.Total != len(gone)+2 {
		t.Fatalf("%+v", now.sessionView)
	}
	var titles []string
	for i, e := range now.Window {
		if !e.Playable {
			t.Fatalf("%+v", e)
		}
		if i != 4 && i != len(now.Window)-1 {
			titles = append(titles, e.Title)
		}
	}
	var want []string
	for _, e := range before.Window {
		want = append(want, e.Title)
	}
	if now.Window[3].ID != fresh.ID || fresh.ID == on.ID || now.Window[4].ID != 21 || now.Window[len(now.Window)-1].ID != 22 || !slices.Equal(titles, want) {
		t.Fatal(titles, want)
	}
	// 手选的歌没有来源可展开；清空过的也不再展开回来，只找回当前这首。
	for _, clear := range []bool{false, true} {
		s := obj(ids(1, 2, 3, 4))
		if clear {
			s = obj{"type": "library"}
		}
		r := x.make(s, "order", nil, 201)
		if clear {
			r = x.web.do("POST", "/"+r.ID+"/ops", obj{"rev": 0, "ops": []obj{{"op": "clear_upcoming", "key": "c"}}}, 200)
		}
		cur, _ := x.Library.Track(x.web.do("GET", "/"+r.ID+"/window", nil, 200).Window[0].ID)
		if err := x.Store.DropTracks(t.Context(), []int64{cur.ID, 3, 4}); err != nil {
			t.Fatal(err)
		}
		cur.ID, cur.ListRoot, cur.ListRel = 0, "", ""
		if err := x.Store.SaveTracks(t.Context(), 3, []store.TrackRow{cur}, nil); err != nil {
			t.Fatal(err)
		}
		x.load(t)
		if v := x.web.do("GET", "/"+r.ID+"/window", nil, 200); v.Total != r.Total || !v.Window[0].Playable || v.Window[0].Title != cur.Title {
			t.Fatalf("%+v", v)
		}
	}
}

func (x *sources) ops(id string, more obj, ops ...obj) sessionReply {
	x.web.t.Helper()
	body := obj{"rev": 0, "ops": ops}
	for k, v := range more {
		body[k] = v
	}
	return x.web.do("POST", "/"+id+"/ops", body, 200)
}

// 删掉正在放的那首，答复里直接说停下还是换歌；没收到答复重发一次，说的还一样。
func TestPlaySessionSaysWhatToPlay(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	id := x.make(ids(1, 2, 3), "order", obj{"start": 1}, 201).ID
	for range 2 {
		if r := x.ops(id, nil, obj{"op": "remove", "key": "a", "slot": 1}); r.Step != "play" || r.At != 2 || r.PositionMS != 0 {
			t.Fatalf("%+v", r.sessionView)
		}
	}
	if r := x.ops(id, nil, obj{"op": "at", "slot": 2, "round": 0, "seq": 1}); r.Step != "keep" {
		t.Fatal(r.Step)
	}
	for range 2 {
		if r := x.ops(id, nil, obj{"op": "remove", "key": "b", "slot": 2}); r.Step != "stop" || r.At != 0 || r.Total != 1 {
			t.Fatalf("%+v", r.sessionView)
		}
	}
}

// step 只属于删歌的那一次：放回、重启之后做别的，都不会让客户端自己响起来或停下。
func TestPlaySessionStepIsNotSticky(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	reopen := func() {
		t.Helper()
		if err := x.Sessions.Close(); err != nil {
			t.Fatal(err)
		}
		x.Sessions = sessions.New(x.Store, x.Library, x.Log)
	}
	id := x.make(ids(1, 2, 3), "order", nil, 201).ID
	cut := obj{"op": "remove", "key": "删", "slot": 0}
	if r := x.ops(id, nil, cut); r.Step != "play" {
		t.Fatal(r.Step)
	}
	if r := x.ops(id, nil, obj{"op": "mode", "key": "先换", "mode": "loop"}); r.Step != "keep" {
		t.Fatal("换播放模式却说要放：", r.Step)
	}
	x.web.do("POST", "/"+id+"/restore", nil, 200)
	reopen()
	if r := x.ops(id, nil, obj{"op": "mode", "key": "再换", "mode": "one"}); r.Step != "keep" {
		t.Fatal("放回并重启后，换播放模式却说要放：", r.Step)
	}
	if r := x.ops(id, nil, cut); r.Step != "play" || r.Total != 2 {
		t.Fatal("重启后重发同一次删除，要得到同样的结果：", r.Step)
	}

	only := x.make(ids(1), "order", nil, 201).ID
	last := obj{"op": "remove", "key": "删", "slot": 0}
	if r := x.ops(only, nil, last); r.Step != "stop" || r.At != -1 {
		t.Fatal(r.Step, r.At)
	}
	add := obj{"op": "insert", "key": "加", "where": "end", "source": ids(2)}
	if r := x.ops(only, nil, add); r.Step != "keep" || r.At < 0 {
		t.Fatal("删空后插歌还说停下：", r.Step)
	}
	if r := x.ops(only, nil, last, add); r.Step != "stop" || r.Total != 1 {
		t.Fatal("整批重发，要得到删除那次的结果：", r.Step)
	}
}

// 来源断开以后重发：建过的、插过的照样认得，不再去读来源；挤掉的不重新建。
func TestPlaySessionRepeatsWithoutSource(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	far := obj{"type": "playlist", "id": "jellyfin~p"}
	create := obj{"key": "一", "mode": "order", "source": far}
	made := x.web.do("POST", "", create, 201)
	insert := obj{"op": "insert", "key": "i", "where": "end", "source": far}
	was := x.ops(made.ID, nil, obj{"op": "insert", "key": "i0", "where": "end", "source": ids(1)}, insert)
	x.srv.down = true
	if again := x.web.do("POST", "", create, 201); again.ID != made.ID || again.Total != was.Total {
		t.Fatalf("%+v", again.sessionView)
	}
	if r := x.ops(made.ID, obj{"rev": was.Rev}, insert); r.Rev != was.Rev || r.Window != nil {
		t.Fatalf("%+v", r.sessionView)
	}
	for range 3 {
		time.Sleep(2 * time.Millisecond)
		x.make(ids(1), "order", nil, 201)
	}
	if r := x.web.do("POST", "", create, 410); r.Error != "stale_create" || len(x.web.do("GET", "", nil, 200).Sessions) != 3 {
		t.Fatal(r.Error)
	}
}

// 一批里同一份来源只展开一次；整份来源合计有上限，单独一份不受限。改了包级变量，不能并行。
func TestPlaySessionBatchSharesSources(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	made := x.make(ids(1), "order", nil, 201)
	owner := store.WebOwner(1, x.web.ck.Value)
	read := func(sources ...string) []sessions.Op {
		t.Helper()
		var in []sessionOp
		for i, raw := range sources {
			in = append(in, sessionOp{Op: sessions.Insert, Key: fmt.Sprint(i), Where: "end", Source: json.RawMessage(raw)})
		}
		w := httptest.NewRecorder()
		ops, _, ok := x.readOps(w, httptest.NewRequest("POST", sessionsPath, nil), owner, made.ID, in)
		if !ok {
			t.Fatal(w.Body.String())
		}
		return ops
	}
	all, other := `{"type":"library"}`, `{"type":"library","sort":"name"}`
	ops := read(all, other, all, all)
	if &ops[0].Songs[0] != &ops[2].Songs[0] || &ops[0].Songs[0] != &ops[3].Songs[0] || &ops[0].Songs[0] == &ops[1].Songs[0] {
		t.Fatal("同一份来源没有共用")
	}
	r := x.ops(made.ID, nil, obj{"op": "insert", "key": "a", "where": "end", "source": obj{"type": "library"}},
		obj{"op": "insert", "key": "b", "where": "next", "source": ids(3, 99)}, obj{"op": "insert", "key": "c", "where": "end", "source": obj{"type": "library"}})
	if r.Total != x.Library.Snapshot().Len() || r.Skipped != 1 {
		t.Fatal(r.Total, r.Skipped)
	}
	defer func(most int) { sessionOpsSongs = most }(sessionOpsSongs)
	sessionOpsSongs = 5
	x.ops(made.ID, nil, obj{"op": "insert", "key": "d", "where": "end", "source": obj{"type": "library"}}) // 只有一份，多长都收
	for _, second := range []obj{{"type": "library", "sort": "name"}, {"type": "library"}} {               // 和前面一样的那份，同样要再插一遍
		if refused := x.web.do("POST", "/"+made.ID+"/ops", obj{"rev": 0, "ops": []obj{{"op": "clear_upcoming", "key": "f"},
			{"op": "insert", "key": "g", "where": "end", "source": obj{"type": "library"}},
			{"op": "insert", "key": "h", "where": "end", "source": second}}}, 400); refused.Error != "too_many_songs" || len(x.all(made.ID)) != r.Total {
			t.Fatal(second, refused.Error)
		}
	}
	// 接别的输出那一份也是整份，同样算数。
	from := obj{"type": "output", "session": made.ID}
	if refused := x.web.do("POST", "/"+made.ID+"/ops", obj{"rev": 0, "ops": []obj{{"op": "insert", "key": "j", "where": "end", "source": from},
		{"op": "insert", "key": "k", "where": "end", "source": from}}}, 400); refused.Error != "too_many_songs" {
		t.Fatal(refused.Error)
	}
	// 同一个 key 只做一次，第二条不占数。
	same := obj{"op": "insert", "key": "i", "where": "end", "source": obj{"type": "library"}}
	x.ops(made.ID, nil, same, same)
}

// 一批里两条同样的 key：第二条不做，也就不去读它的来源、不数它跳过的歌。
func TestPlaySessionBatchRepeatsKey(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	made := x.make(ids(1), "order", nil, 201)
	add := func(key string, source obj) obj {
		return obj{"op": "insert", "key": key, "where": "end", "source": source}
	}
	if r := x.ops(made.ID, nil, add("a", ids(2)), add("a", ids(98, 99))); r.Total != 2 || r.Skipped != 0 {
		t.Fatal(r.Total, r.Skipped)
	}
	x.srv.down = true
	if r := x.ops(made.ID, nil, add("b", ids(3)), add("b", obj{"type": "playlist", "id": "jellyfin~p"})); r.Total != 3 {
		t.Fatal(r.Total)
	}
}

// 手里的窗口还没过期，里面的歌却变得不能放了：带着核对码报位置，就给新窗口。
func TestPlaySessionNoticesUnplayable(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	one := x.make(ids(21), "order", obj{"follow": true}, 201)
	seq := 0
	at := func(check string) sessionReply {
		seq++
		return x.ops(one.ID, obj{"rev": one.Rev, "check": check}, obj{"op": "at", "slot": 0, "round": 0, "seq": seq})
	}
	if r := at(one.Check); one.Check == "" || r.Window != nil {
		t.Fatal("什么都没变也给了窗口")
	}
	auto := one.Window[1]
	row, _ := x.Library.Track(auto.ID)
	x.Library.SetRandomExcluded(map[string]bool{row.ListPath(): true})
	r := at(one.Check)
	if len(r.Window) == 0 || r.Window[1].Playable || r.Rev != one.Rev {
		t.Fatalf("%+v", r.sessionView)
	}
	if again := at(r.Check); again.Window != nil {
		t.Fatal("拿到新的以后还在给")
	}
	if part := x.web.do("GET", "/"+one.ID+"/window?around="+fmt.Sprint(auto.Slot)+"&before=1&after=2", nil, 200); at(part.Check).Window != nil {
		t.Fatal("自己取的一段也该认得")
	}
	x.Library.SetRandomExcluded(nil)
	if r := at(r.Check); len(r.Window) == 0 || !r.Window[1].Playable {
		t.Fatal("又能放了也要说")
	}
	if r := at("乱写的"); len(r.Window) == 0 {
		t.Fatal("认不出的 check 就给新窗口")
	}
}

// 随机进了下一轮，手里那段的 check 照样管用：没变就不给窗口，变了一定给。按第几首取的也带 check。
func TestPlaySessionCheckAcrossRounds(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	for range 20 {
		one := x.make(ids(21), "shuffle", obj{"follow": true}, 201)
		all := x.web.do("GET", "/"+one.ID+"/window?from=0&limit=500", nil, 200)
		if all.Check == "" {
			t.Fatal("按第几首取的没有 check")
		}
		held := x.web.do("GET", "/"+one.ID+"/window?around=0&before=2&after=1", nil, 200)
		next := all.Window[one.Total]
		if r := x.ops(one.ID, obj{"rev": one.Rev, "check": held.Check}, obj{"op": "at", "slot": next.Slot, "round": 1, "seq": 1}); r.Round != 1 || r.Window != nil {
			t.Fatal("什么都没变，换轮却多给了窗口")
		}
		two := x.make(ids(21), "shuffle", obj{"follow": true}, 201)
		all = x.web.do("GET", "/"+two.ID+"/window?from=0&limit=500", nil, 200)
		held = x.web.do("GET", "/"+two.ID+"/window?around=0&before=0&after=1", nil, 200)
		row, _ := x.Library.Track(held.Window[1].ID)
		x.Library.SetRandomExcluded(map[string]bool{row.ListPath(): true})
		r := x.ops(two.ID, obj{"rev": two.Rev, "check": held.Check}, obj{"op": "at", "slot": all.Window[two.Total].Slot, "round": 1, "seq": 1})
		if x.Library.SetRandomExcluded(nil); len(r.Window) == 0 {
			t.Fatal("手里有一首不能放了，换轮时没说")
		}
	}
}

// check 只在歌真的可能变得能放或不能放时才换：平时每小时重读一遍规则、重读一遍曲库，都不该让各端重取窗口。
func TestPlaySessionCheckChangesOnlyWithReason(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	made := x.make(obj{"type": "songs", "songs": []obj{{"id": 1}, {"id": 21}, {"online": "kuwo:77", "title": "放不了的", "artist": "某人"}}}, "order", nil, 201)
	check, seq := made.Check, 0
	beat := func(want bool, what string) sessionReply {
		t.Helper()
		seq++
		r := x.ops(made.ID, obj{"rev": made.Rev, "check": check}, obj{"op": "at", "slot": 0, "round": 0, "seq": seq})
		if (r.Window != nil) != want || (r.Check != "") != want {
			t.Fatal(what, r.Check, len(r.Window))
		}
		if want {
			check = r.Check
		}
		return r
	}
	rules := func() {
		x.Library.SetRandomRules(map[string]bool{"流行/20.mp3": true}, map[string][]string{"fld:x": {"a", "b"}})
	}
	beat(false, "没变")
	x.load(t)
	beat(false, "重读曲库")
	rules()
	beat(true, "排除随机")
	rules()
	beat(false, "同样的规则")
	x.set(t, library.SettingOrder, "files")
	x.load(t)
	if r := beat(true, "关掉一个来源"); r.Window[1].Playable {
		t.Fatalf("%+v", r.Window[1])
	}
	x.set(t, library.SettingOrder, "files,jellyfin")
	x.load(t)
	if r := beat(true, "又打开"); !r.Window[1].Playable {
		t.Fatalf("%+v", r.Window[1])
	}
	x.Router.Online.SetEnabled("kuwo", false)
	if _, err := x.Router.Online.TakeOr(t.Context(), "kuwo:77", "放不了的", "某人"); !errors.Is(err, online.ErrUnplayable) {
		t.Fatal(err)
	}
	if r := beat(true, "在线歌放不了"); r.Window[2].Playable {
		t.Fatalf("%+v", r.Window[2])
	}
	x.Router.Online.SetEnabled("kuwo", true)
	if r := beat(true, "平台打开，重新能试"); !r.Window[2].Playable {
		t.Fatalf("%+v", r.Window[2])
	}
	beat(false, "之后不再变")
}

// 起点：/api/here 给的 ref 能直接用；明说从 0 秒放，就不接上次。
func TestPlaySessionStart(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	pop := library.FolderID("files", "流行")
	folder, _ := x.here("source=folder&id=" + pop)
	if r := x.make(obj{"type": "folder", "id": pop}, "order", obj{"ref": folder.Songs[1].Ref}, 201); r.Index != 1 || r.Window[1].ID != folder.Songs[1].ID {
		t.Fatalf("%+v", r.sessionView)
	}
	if r := x.make(obj{"type": "folder", "id": pop}, "order", obj{"ref": folder.Songs[1].Ref, "track_id": folder.Songs[0].ID}, 201); r.Index != 1 {
		t.Fatal("和 /api/here 一样先认 ref：", r.Index)
	}
	if r := x.make(obj{"type": "folder", "id": pop}, "order", obj{"ref": "lib:儿歌/18.mp3", "track_id": folder.Songs[1].ID}, 201); r.Index != 1 {
		t.Fatal("ref 不在这份里就看编号：", r.Index)
	}
	if r := x.make(obj{"type": "folder", "id": pop}, "order", obj{"ref": "lib:没有这个.mp3"}, 409); r.Error != "track_moved" {
		t.Fatal(r.Error)
	}
	album, key := obj{"type": "album", "id": "辑1"}, lists.AlbumKey("辑1")
	if err := x.Lists.SetPlaylistListening(t.Context(), key, lists.Listening{Remember: true}); err != nil {
		t.Fatal(err)
	}
	now := time.Now().UnixMilli()
	third := x.make(album, "order", nil, 201).Window[2].ID
	if err := x.Lists.RecordPlaylistProgress(t.Context(), key, store.PlaylistProgress{TrackID: third, Position: 23000, SessionMS: now, SampleMS: now}); err != nil {
		t.Fatal(err)
	}
	if r := x.make(album, "order", obj{"position_ms": 0}, 201); r.Resumed || r.Index != 0 || r.PositionMS != 0 {
		t.Fatalf("%+v", r.sessionView)
	}
	if r := x.make(album, "order", nil, 201); !r.Resumed || r.Index != 2 || r.PositionMS != 23000 {
		t.Fatalf("%+v", r.sessionView)
	}
}

// 重扫换了编号：会话列表、整份顺序和搜索不用先取窗口，看到的就是找回来的。用户改过的列表不变样。
func TestPlaySessionMendsEverywhere(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	source := obj{"type": "folder", "id": library.FolderID("files", "流行"), "recursive": true}
	rescan := func(songs ...int64) {
		t.Helper()
		var rows []store.TrackRow
		for _, id := range songs {
			row, _ := x.Library.Track(id)
			row.ID, row.ListRoot, row.ListRel = 0, "", ""
			rows = append(rows, row)
		}
		if err := errors.Join(x.Store.DropTracks(t.Context(), songs), x.Store.SaveTracks(t.Context(), 2, rows, nil)); err != nil {
			t.Fatal(err)
		}
		x.load(t)
	}
	made := x.make(source, "order", nil, 201)
	edited := x.ops(made.ID, nil, obj{"op": "remove", "key": "删", "slot": 1}, obj{"op": "move", "key": "拖", "slot": 8, "after": 2})
	titles := func(w []sessionEntry) (out []string) {
		for _, e := range w {
			if !e.Playable {
				t.Fatalf("没找回来：%+v", e)
			}
			out = append(out, e.Title)
		}
		return out
	}
	want := titles(edited.Window)
	order := func() *playlist.List {
		t.Helper()
		w, _ := doJSONReq(t, x.web.h, "GET", sessionsPath+"/"+made.ID+"/order", nil, x.web.ck, "")
		l, err := playlist.Decode(w.Body.Bytes())
		if err != nil {
			t.Fatal(err)
		}
		return l
	}
	for _, look := range []func() string{
		func() string { return x.web.do("GET", "", nil, 200).Sessions[0].Current.Title },
		func() string {
			now, _ := order().Current()
			row, _ := x.Library.Track(now.Song.ID)
			return row.Title
		},
		func() string {
			return x.web.do("GET", "/"+made.ID+"/find?q="+url.QueryEscape(want[0]), nil, 200).Songs[0].Title
		},
	} {
		var now []int64
		for _, e := range x.web.do("GET", "/"+made.ID+"/window", nil, 200).Window {
			now = append(now, e.ID)
		}
		rescan(now...)
		if got := look(); got != want[0] {
			t.Fatal(got, want[0])
		}
		if got := titles(x.web.do("GET", "/"+made.ID+"/window", nil, 200).Window); !slices.Equal(got, want) {
			t.Fatal(got, want)
		}
	}
	// 文件真没了：留在原位标成放不了，不拿来源里的补。
	var gone []int64
	for _, e := range x.web.do("GET", "/"+made.ID+"/window", nil, 200).Window[1:] {
		gone = append(gone, e.ID)
	}
	if err := x.Store.DropTracks(t.Context(), gone); err != nil {
		t.Fatal(err)
	}
	x.load(t)
	if r := x.web.do("GET", "/"+made.ID+"/window", nil, 200); r.Total != len(want) || r.Window[1].Playable || !r.Window[0].Playable {
		t.Fatalf("%+v", r.sessionView)
	}
}

// 能进列表的在线歌，标识再长也能去取音频。
func TestLongOnlineKeyReachesAudio(t *testing.T) {
	t.Parallel()
	x := sourceServer(t)
	x.Dispatcher = &takeover.Dispatcher{Open: func(*routing.Route, online.Player) stream.Opener { return nil }}
	for n, refused := range map[int]bool{maxOnlineKey: false, maxOnlineKey + 1: true} {
		key := "kuwo:" + strings.Repeat("1", n-5)
		code := 201
		if refused {
			code = 400
		}
		x.make(obj{"type": "songs", "songs": []obj{{"online": key, "title": "示例"}}}, "order", nil, code)
		// 假的平台没有这首：去找过才会说 gone，没去找就是 no_audio。
		if _, v := doJSONReq(t, x.web.h, "GET", "/api/here/audio?online="+key, nil, x.web.ck, ""); (v["error"] == "no_audio") != refused {
			t.Fatal(n, v)
		}
	}
}

// 17 万首实测：go test ./internal/api -run '^$' -bench PlaySources -benchmem
func BenchmarkPlaySources(b *testing.B) {
	const big = 171188
	s, _ := newServer(b)
	setupAdminUser(b, s, "AdminPass123!")
	rows := make([]store.TrackRow, big)
	for i := range rows {
		rows[i] = store.TrackRow{Path: fmt.Sprintf("大目录/%03d/%06d.mp3", i/500, i), Title: fmt.Sprint("虚构的歌", i), Artist: fmt.Sprint("歌手", i%9000), Album: fmt.Sprint("专辑", i/12), AlbumID: fmt.Sprint(i / 12), Cover: "c", DurationMS: 200000, AddedMS: int64(i), Format: "mp3", Tagged: true}
	}
	if err := s.Store.SaveTracks(b.Context(), 1, rows, nil); err != nil {
		b.Fatal(err)
	}
	s.Library = library.New(b.TempDir(), s.Store, s.Log)
	if err := s.Library.Load(b.Context()); err != nil {
		b.Fatal(err)
	}
	s.Router = &routing.Router{Library: s.Library}
	s.Lists = &lists.Service{St: s.Store, Lib: s.Library, Log: s.Log}
	s.Sessions = sessions.New(s.Store, s.Library, s.Log)
	b.Cleanup(func() { _ = s.Sessions.Close() })
	h := s.Handler()
	x := &sources{Server: s, web: caller{t: b, h: h, ck: loginCookie(b, h, "", "AdminPass123!", "")}}
	folder := library.FolderID("files", "大目录")
	for _, c := range []struct {
		name   string
		source obj
		mode   string
		more   obj
	}{
		{"全部歌曲从中间放", obj{"type": "library"}, "order", obj{"track_id": big / 2}},
		{"全部歌曲随机", obj{"type": "library"}, "shuffle", nil},
		{"大文件夹", obj{"type": "folder", "id": folder, "recursive": true}, "order", obj{"track_id": big / 2}},
		{"大文件夹按名称", obj{"type": "folder", "id": folder, "recursive": true, "sort": "title"}, "order", nil},
		{"随机池", obj{"type": "random"}, "shuffle", nil},
		{"随手翻到的", obj{"type": "shelf", "seed": 3}, "loop", nil},
		{"搜索", obj{"type": "search", "q": "虚构"}, "order", nil},
		{"单首接整池", ids(9), "loop", obj{"follow": true}},
	} {
		b.Run(c.name, func(b *testing.B) {
			b.ReportAllocs()
			for b.Loop() {
				if r := x.make(c.source, c.mode, c.more, 201); r.Total != big {
					b.Fatal(r.Total)
				}
			}
		})
	}
	at := "/" + x.make(obj{"type": "library"}, "shuffle", nil, 201).ID + "/window"
	b.Run("取窗口", func(b *testing.B) {
		b.ReportAllocs()
		for b.Loop() {
			x.web.do("GET", at, nil, 200)
		}
	})
}
