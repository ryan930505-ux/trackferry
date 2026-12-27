package api

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"testing"

	"trackferry/internal/library"
	"trackferry/internal/online"
	"trackferry/internal/playlist"
	"trackferry/internal/routing"
	"trackferry/internal/sessions"
	"trackferry/internal/store"
)

const sessionsPath = clientAPI + "/play-sessions"

type sessionReply struct {
	sessionView
	Error    string         `json:"error"`
	Songs    []sessionEntry `json:"songs"`
	Sessions []sessionView  `json:"sessions"`
}

// caller 用一次登录去调接口：网页带 Cookie，客户端带令牌。
type caller struct {
	t     testing.TB
	h     http.Handler
	ck    *http.Cookie
	token string
}

func (c caller) do(method, path string, body any, code int) sessionReply {
	c.t.Helper()
	w, _ := doJSONReq(c.t, c.h, method, sessionsPath+path, body, c.ck, c.token)
	var out sessionReply
	if w.Body.Len() > 0 && json.Unmarshal(w.Body.Bytes(), &out) != nil {
		c.t.Fatal(method, path, w.Body.String())
	}
	if w.Code != code {
		c.t.Fatalf("%s %s：要 %d，得到 %d %s", method, path, code, w.Code, w.Body.String())
	}
	return out
}

type obj = map[string]any

func ids(songs ...int64) obj {
	list := []obj{}
	for _, id := range songs {
		list = append(list, obj{"id": id})
	}
	return obj{"type": "songs", "songs": list}
}

func sessionServer(t *testing.T) (s *Server, web, app caller) {
	t.Helper()
	s, _ = newServer(t)
	setupAdminUser(t, s, "AdminPass123!")
	var rows []store.TrackRow
	for i := range 6 {
		rows = append(rows, store.TrackRow{Path: fmt.Sprintf("%d.mp3", i), Title: fmt.Sprintf("示例歌%d", i+1), Artist: "虚拟歌手", Album: "示例辑", DurationMS: 1000, Tagged: true})
	}
	if err := s.Store.SaveTracks(t.Context(), 1, rows, nil); err != nil {
		t.Fatal(err)
	}
	s.Library = library.New(t.TempDir(), s.Store, s.Log)
	if err := s.Library.Load(t.Context()); err != nil {
		t.Fatal(err)
	}
	s.Router = &routing.Router{Library: s.Library, Online: online.New(s.Log, &http.Client{Transport: noNet{}})}
	s.Sessions = sessions.New(s.Store, s.Library, s.Log)
	t.Cleanup(func() { _ = s.Sessions.Close() })
	h := s.Handler()
	web = caller{t: t, h: h, ck: loginCookie(t, h, "", "AdminPass123!", "")}
	doJSONReq(t, h, "POST", "/api/users", obj{"username": "mama", "password": "MamaPass123!", "experience_policy": "local_only"}, web.ck, "")
	_, auth := doJSONReq(t, h, "POST", clientAPI+"/auth", obj{"username": "mama", "password": "MamaPass123!", "device_name": "手机", "platform": "phone"}, nil, "")
	token, _ := auth["token"].(string)
	return s, web, caller{t: t, h: h, token: token}
}

func TestPlaySessionFlow(t *testing.T) {
	t.Parallel()
	s, web, app := sessionServer(t)
	on := obj{"online": "kuwo:1", "source": "kuwo", "title": "在线示例", "artist": "甲", "album": "辑", "duration_ms": 5}
	source := ids(1, 99, 2, 3, 4)
	source["songs"] = append(source["songs"].([]obj), on)
	// 纯听模式的成员也能用；曲库里没有的跳过，开始的那首不会错位。
	made := app.do("POST", "", obj{"key": "k", "source": source, "start": 3, "mode": "loop", "position_ms": 700}, 201)
	if made.Total != 5 || made.Skipped != 1 || made.Index != 2 || made.PositionMS != 700 || made.Window[2].Title != "示例歌3" ||
		made.Window[4].Online != "kuwo:1" || made.Window[4].DurationMS != 5 || made.Window[5].Round != 1 || !made.Saved {
		t.Fatalf("%+v", made)
	}
	at := "/" + made.ID
	if again := app.do("POST", "", obj{"key": "k", "source": source, "mode": "loop"}, 201); again.ID != made.ID {
		t.Fatal("重发建了第二份")
	}

	if w := app.do("GET", at+"/window?from=3&limit=1", nil, 200).Window; len(w) != 1 || w[0].Title != "示例歌4" || w[0].Index != 3 {
		t.Fatalf("%+v", w)
	}
	if w := app.do("GET", at+"/window?around=0&before=0&after=1", nil, 200).Window; len(w) != 2 || w[0].Slot != 0 {
		t.Fatalf("%+v", w)
	}
	if x := app.do("GET", at+"/window?around=77", nil, 200); len(x.Gone) != 1 || len(x.Window) == 0 {
		t.Fatalf("%+v", x)
	}
	for _, q := range []string{"from=-1", "from=1&around=1", "limit=x"} {
		app.do("GET", at+"/window?"+q, nil, 400)
	}
	if x := app.do("GET", at+"/find?q=示例歌4", nil, 200); len(x.Songs) != 1 || x.Songs[0].Index != 3 {
		t.Fatalf("%+v", x)
	}
	if x := app.do("GET", at+"/find?q=在线", nil, 200); len(x.Songs) != 1 || x.Songs[0].Online != "kuwo:1" {
		t.Fatalf("%+v", x)
	}
	app.do("GET", at+"/find?q=", nil, 400)
	w, _ := doJSONReq(t, app.h, "GET", sessionsPath+at+"/order", nil, nil, app.token)
	if l, err := playlist.Decode(w.Body.Bytes()); err != nil || l.Len() != 5 || l.Rev() != 0 {
		t.Fatal(err)
	}

	r := app.do("POST", at+"/ops", obj{"rev": 0, "ops": []obj{{"op": "at", "slot": 3, "round": 0, "position_ms": 9, "seq": 1, "paused": true}}}, 200)
	if r.At != 3 || r.Window != nil || r.PositionMS != 9 {
		t.Fatalf("只报位置不该给窗口：%+v", r)
	}
	r = app.do("POST", at+"/ops", obj{"rev": 0, "ops": []obj{
		{"op": "insert", "key": "1", "where": "next", "source": ids(5, 99)},
		{"op": "insert", "key": "2", "where": "end", "source": ids(6)},
		{"op": "remove", "key": "3", "slot": 0},
		{"op": "move", "key": "4", "slot": 1, "after": -1},
		{"op": "swap", "key": "5", "slot": 2, "song": obj{"id": 1}},
		{"op": "swap", "key": "6", "slot": 2, "song": obj{"id": 99}},
		{"op": "mode", "key": "7", "mode": "order"},
	}}, 200)
	var titles []string
	for _, e := range r.Window {
		titles = append(titles, e.Title)
	}
	if got := strings.Join(titles, " "); got != "示例歌2 示例歌1 示例歌4 示例歌5 在线示例 示例歌6" || r.Skipped != 2 || r.Mode != "order" || r.At != 3 {
		t.Fatalf("%s %+v", got, r)
	}
	if r = app.do("POST", at+"/ops", obj{"rev": r.Rev, "ops": []obj{{"op": "clear_upcoming", "key": "8"}}}, 200); r.Total != 1 {
		t.Fatalf("%+v", r)
	}

	// 有一个操作说不清，整批都不做。
	for _, bad := range []obj{
		{"op": "remove", "slot": 3}, {"op": "remove", "key": "x"}, {"op": "at", "slot": 3, "seq": 9}, {"op": "at", "slot": 3, "round": 0},
		{"op": "insert", "key": "x", "where": "?", "source": ids(1)}, {"op": "insert", "key": "x", "where": "end", "source": obj{"type": "songs", "songs": []obj{{}}}},
		{"op": "mode", "key": "x", "mode": "?"}, {"op": "swap", "key": "x", "slot": 3}, {"op": "跳舞", "key": "x"}, {"op": "remove", "key": strings.Repeat("x", 65), "slot": 3},
	} {
		app.do("POST", at+"/ops", obj{"rev": 0, "ops": []obj{{"op": "insert", "key": "先", "where": "end", "source": ids(2)}, bad}}, 400)
	}
	app.do("POST", at+"/ops", obj{"rev": 0, "ops": []obj{}}, 400)
	if x := app.do("GET", at+"/window", nil, 200); x.Total != 1 || x.Rev != r.Rev {
		t.Fatalf("%+v", x)
	}

	// 开新的，旧的留着，能放回。
	second := app.do("POST", "", obj{"key": "k2", "source": ids(2), "mode": "order"}, 201)
	if l := app.do("GET", "", nil, 200).Sessions; len(l) != 2 || l[0].ID != second.ID || l[1].Current.Title != "示例歌4" {
		t.Fatalf("%+v", l)
	}
	if back := app.do("POST", at+"/restore", nil, 200); back.At != 3 || back.PositionMS != 9 {
		t.Fatalf("%+v", back)
	}
	s.Sessions.Close()
	if l := app.do("GET", "", nil, 200).Sessions; l[0].ID != made.ID {
		t.Fatalf("%+v", l)
	}
	app.do("DELETE", at, nil, 204)
	app.do("GET", at+"/window", nil, 404)
	app.do("DELETE", "", nil, 204)
	if l := app.do("GET", "", nil, 200).Sessions; len(l) != 0 {
		t.Fatal(l)
	}
	web.do("GET", "", nil, 200)
}

// 放回时带上能重建整份的来源；会话重建后不知道条目号，按歌指认也能改。
func TestPlaySessionRebuilds(t *testing.T) {
	t.Parallel()
	_, web, _ := sessionServer(t)
	made := web.do("POST", "", obj{"key": "k", "source": obj{"type": "library"}, "track_id": 1, "mode": "order"}, 201)
	at := "/" + made.ID
	source := func() string { b, _ := json.Marshal(web.do("POST", at+"/restore", nil, 200).Source); return string(b) }
	if got := source(); got != `{"type":"library"}` || made.Source != nil {
		t.Fatal(got, made.Source)
	}
	on := obj{"online": "kuwo:1", "title": "在线示例"}
	r := web.do("POST", at+"/ops", obj{"rev": 0, "ops": []obj{
		{"op": "at", "entry": obj{"id": 2}, "round": 0, "position_ms": 0, "seq": 1},
		{"op": "insert", "key": "1", "where": "next", "source": obj{"type": "songs", "songs": []obj{on}}},
		{"op": "remove", "key": "2", "entry": obj{"id": 5}},
		{"op": "move", "key": "3", "entry": obj{"id": 6}, "after_entry": obj{"online": "kuwo:1"}},
		{"op": "move", "key": "4", "entry": obj{"id": 1}, "after_entry": obj{"id": 5}}, // 不在了，不能当成挪到最前
	}}, 200)
	var got []string
	for _, e := range r.Window {
		got = append(got, songKey(e.ID, e.Online))
	}
	want := map[string]bool{}
	for _, k := range got {
		want[k] = true
	}
	i := slices.Index(got, "kuwo:1")
	if len(got) != 6 || want[songKey(5, "")] || got[i-1] != songKey(2, "") || got[i+1] != songKey(6, "") || len(r.Gone) != 1 {
		t.Fatal(got, r.Gone)
	}
	if s := source(); !strings.Contains(s, `"songs"`) || !strings.Contains(s, "kuwo:1") || strings.Contains(s, `"id":5}`) || strings.Count(s, "{") != 7 {
		t.Fatal(s)
	}
	web.do("POST", at+"/ops", obj{"rev": 0, "ops": []obj{{"op": "remove", "key": "x", "entry": obj{}}}}, 400)
}

func TestPlaySessionRefusals(t *testing.T) {
	t.Parallel()
	s, web, app := sessionServer(t)
	for _, kind := range []string{"history", ""} {
		if r := web.do("POST", "", obj{"key": "k", "source": obj{"type": kind}, "mode": "loop"}, 400); r.Error != "unsupported_source" {
			t.Fatal(kind, r.Error)
		}
	}
	web.do("POST", "", obj{"source": ids(1), "mode": "loop"}, 400)
	web.do("POST", "", obj{"key": "k", "source": ids(1), "mode": "?"}, 400)
	web.do("POST", "", obj{"key": "k", "source": ids(1), "mode": "loop", "start": 1}, 400)
	web.do("POST", "", obj{"key": "k", "source": ids(1, 99), "mode": "loop", "start": 1}, 409)
	web.do("POST", "", obj{"key": "k", "source": ids(99), "mode": "loop"}, 404)
	web.do("POST", "", obj{"key": "k", "source": ids(), "mode": "loop"}, 404)
	// 固定令牌没有自己的设备；没登录的进不来；网页写操作要带防跨站的头。
	caller{t: t, h: web.h, token: s.Token}.do("GET", "", nil, 401)
	caller{t: t, h: web.h}.do("GET", "", nil, 401)
	req := httptest.NewRequest("DELETE", sessionsPath, nil)
	req.AddCookie(web.ck)
	w := httptest.NewRecorder()
	web.h.ServeHTTP(w, req)
	if w.Code != 403 {
		t.Fatal(w.Code)
	}
	// 另一个账号拿到会话号也没用，和不存在一个样。
	id := "/" + web.do("POST", "", obj{"key": "k", "source": ids(1, 2), "mode": "loop"}, 201).ID
	for _, p := range []string{"/window", "/find?q=1", "/order"} {
		if r := app.do("GET", id+p, nil, 404); r.Error != "no_session" {
			t.Fatal(r.Error)
		}
	}
	app.do("POST", id+"/ops", obj{"rev": 0, "ops": []obj{{"op": "clear_upcoming", "key": "x"}}}, 404)
	app.do("POST", id+"/restore", nil, 404)
	app.do("DELETE", id, nil, 204)
	if web.do("GET", id+"/window", nil, 200).Total != 2 {
		t.Fatal("被别人删了")
	}
	if _, ping := doJSONReq(t, web.h, "GET", clientAPI+"/ping", nil, nil, ""); ping["capabilities"].(map[string]any)["play_sessions"] != true {
		t.Fatal("没告诉客户端有这个能力")
	}
}

// 收回之后，旧会话不能接着看：歌不再开放就只剩空条目，账号停用就连会话一起没了。
func TestPlaySessionAfterAccessIsTakenBack(t *testing.T) {
	t.Parallel()
	s, web, app := sessionServer(t)
	id := "/" + app.do("POST", "", obj{"key": "k", "source": ids(1, 2, 3), "mode": "loop"}, 201).ID
	if err := s.Store.DropTracks(t.Context(), []int64{2}); err != nil {
		t.Fatal(err)
	}
	if err := s.Library.Load(t.Context()); err != nil {
		t.Fatal(err)
	}
	x := app.do("GET", id+"/window", nil, 200)
	if e := x.Window[1]; x.Total != 3 || e.Playable || e.Title != "" || e.ID != 0 || e.Why == "" || !x.Window[2].Playable {
		t.Fatalf("%+v", x)
	}
	if r := app.do("GET", id+"/find?q=示例歌2", nil, 200); len(r.Songs) != 0 {
		t.Fatal(r.Songs)
	}
	user := "/api/users/2"
	for _, off := range []bool{true, false} {
		if w, _ := doJSONReq(t, web.h, "PATCH", user, obj{"disabled": off}, web.ck, ""); w.Code != 200 {
			t.Fatal(w.Body.String())
		}
	}
	app.do("GET", id+"/window", nil, 401)
	back := caller{t: t, h: app.h, ck: loginCookie(t, app.h, "mama", "MamaPass123!", "")}
	back.do("GET", id+"/window", nil, 404)
	if left, err := s.Store.AllPlaySessionIDs(t.Context()); err != nil || len(left) != 0 {
		t.Fatal(left, err)
	}
	// 退出登录也一样。
	back.do("POST", "", obj{"key": "k", "source": ids(1), "mode": "loop"}, 201)
	doJSONReq(t, app.h, "POST", "/api/logout", nil, back.ck, "")
	if left, _ := s.Store.AllPlaySessionIDs(t.Context()); len(left) != 0 {
		t.Fatal(left)
	}
}
