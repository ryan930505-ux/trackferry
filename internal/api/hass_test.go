package api

import (
	"bytes"
	"context"
	"encoding/json"
	"net"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"trackferry/internal/feiniu"
	"trackferry/internal/fill"
	"trackferry/internal/home"
	"trackferry/internal/library"
	"trackferry/internal/lists"
	"trackferry/internal/online"
	"trackferry/internal/routing"
)

// haServer is a pretend home with a small library, and Home Assistant switched on.
func haServer(t *testing.T) (s *Server, sp *house, h http.Handler, admin, key string) {
	t.Helper()
	s, sp, _, admin = announceServer(t)
	ctx := context.Background()
	dir := s.Config.MusicDir
	for _, n := range []string{"青岚 - 渡口.wav", "青岚 - 晚潮.wav", "松风 - 灯塔.wav"} {
		if err := os.WriteFile(filepath.Join(dir, n), speech(300*time.Millisecond, 0.2), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	s.Library = library.New(dir, s.Store, s.Log)
	if err := s.Library.Scan(ctx); err != nil || s.Library.Size() != 3 {
		t.Fatal(err, s.Library.Size())
	}
	s.Lists = &lists.Service{St: s.Store, Lib: s.Library, Log: s.Log}
	s.Lists.Start(ctx)
	s.Router = &routing.Router{Library: s.Library, Lists: s.Lists, Online: online.New(s.Log, &http.Client{Transport: noNet{}})}
	s.Dispatcher.Router, s.Dispatcher.Next = s.Router, s.Router.Next
	s.Home = home.New(home.Source{Hub: s.Dispatcher.Live, Devices: s.Store.Devices, Pending: s.Store.PendingVolumes, Status: sp.PlayStatus, Queue: HomeQueue(s.Dispatcher)}, s.Log, home.DefaultCadence)
	h = s.Handler()
	if code, v := ask(t, h, "PUT", "/api/home", admin, []byte(`{"enabled":true}`)); code != http.StatusOK {
		t.Fatal(code, v)
	}
	_, v := ask(t, h, "POST", "/api/home/token", admin, nil)
	return s, sp, h, admin, v["token"].(string)
}

type noNet struct{}

func (noNet) RoundTrip(*http.Request) (*http.Response, error) { return nil, http.ErrHandlerTimeout }

func rowsOf(v map[string]any, key string) map[string]string {
	out := map[string]string{}
	rows, _ := v[key].([]any)
	for _, x := range rows {
		n := x.(map[string]any)
		out[n["title"].(string)] = n["id"].(string)
	}
	return out
}

func speakerOf(t *testing.T, h http.Handler, key, id string) home.Speaker {
	t.Helper()
	rec := call(h, "GET", "/api/ha/state", key, "")
	var snap home.Snapshot
	if err := json.Unmarshal(rec.Body.Bytes(), &snap); err != nil {
		t.Fatal(err, rec.Body)
	}
	for _, x := range snap.Speakers {
		if x.ID == id {
			return x
		}
	}
	t.Fatal("no speaker", id)
	return home.Speaker{}
}

func TestHomeAssistantLyrics(t *testing.T) {
	t.Parallel()
	s, _, _, admin, key := haServer(t)
	s.Feiniu = &feiniu.Manager{} // 注册 HA 歌词路由，测试只读本地曲库。
	h := s.Handler()
	s.Fill = fill.New(s.Library, s.Store, nil, s.Log)
	if err := s.Store.LyricsTried(t.Context(), 1, "[0:1,00]在线补齐", "netease"); err != nil {
		t.Fatal(err)
	}
	const path = "/api/library/tracks/1/lyrics"
	if code, v := ask(t, h, "PUT", path, admin, []byte(`{"offset_ms":500}`)); code != http.StatusOK {
		t.Fatal(code, v)
	}
	check := func(want string) {
		t.Helper()
		code, v := ask(t, h, "GET", "/api/ha/lyrics/1", key, nil)
		lines, _ := v["lines"].([]any)
		if code != http.StatusOK || v["track_id"] != float64(1) || v["offset_ms"] != float64(500) || v["synced"] != true || len(lines) != 1 {
			t.Errorf("%s: %d %v", want, code, v)
			return
		}
		if line := lines[0].(map[string]any); line["text"] != want || line["t"] != float64(1000) {
			t.Errorf("want %s at 1000 ms, got %v", want, line)
		}
	}
	check("在线补齐")
	track, _ := s.Library.Track(1)
	lrc := strings.TrimSuffix(s.Library.File(track.Path), ".wav") + ".lrc"
	if err := os.WriteFile(lrc, []byte("[1000,500]内置歌词(1000,500)"), 0o600); err != nil {
		t.Fatal(err)
	}
	check("内置歌词")
	choice := []byte(`{"mode":"online","source":"netease","lyrics":"[0:1,25]手选歌词\n[offset:+250]"}`)
	if code, v := ask(t, h, "PUT", path+"/choice", admin, choice); code != http.StatusOK || v["lyrics"] != "[00:01.000]手选歌词" || v["offset_ms"] != float64(500) {
		t.Fatal(code, v)
	}
	check("手选歌词")
	if kept, ok := s.loadLyricChoice(t.Context(), 1); !ok || kept.Lyrics != "[0:1,25]手选歌词\n[offset:+250]" {
		t.Errorf("读歌词不应改写手选原文 %q", kept.Lyrics)
	}
}

func TestHomeAssistantBrowsesAndPlays(t *testing.T) {
	t.Parallel()
	s, _, h, _, key := haServer(t)
	open := func(id string) map[string]string {
		t.Helper()
		code, v := ask(t, h, "GET", "/api/ha/browse?id="+url.QueryEscape(id), key, nil)
		if code != http.StatusOK {
			t.Fatal(id, code, v)
		}
		return rowsOf(v, "children")
	}
	top := open("")
	for _, want := range []string{"我的收藏", "歌单", "专辑", "歌手", "榜单"} {
		if top[want] == "" {
			t.Error("missing", want, top)
		}
	}
	songs := open(open(top["歌手"])["青岚"])
	if len(songs) != 2 || songs["渡口"] == "" {
		t.Fatal(songs)
	}
	if len(open(top["榜单"])) == 0 || len(open(top["最近加入的歌"])) != 3 {
		t.Error("charts or songs missing")
	}
	play := func(body map[string]any, want int) map[string]any {
		t.Helper()
		b, _ := json.Marshal(body)
		code, v := ask(t, h, "POST", "/api/ha/speakers/d1/play", key, b)
		if code != want {
			t.Fatal(body, code, v)
		}
		return v
	}
	// A song of an artist starts there, and the others follow.
	play(map[string]any{"id": songs["渡口"]}, http.StatusAccepted)
	on := func(title, artist string) (x home.Speaker) {
		t.Helper()
		for end := time.Now().Add(5 * time.Second); time.Now().Before(end); time.Sleep(20 * time.Millisecond) {
			if x = speakerOf(t, h, key, "d1"); x.Title != nil && x.Artist != nil && (title == "" || *x.Title == title) && *x.Artist == artist {
				return x
			}
		}
		t.Fatalf("not on: %s %+v", title, x)
		return
	}
	x := on("渡口", "青岚")
	if x.Queue == nil || x.Queue.Total != 2 || x.PlayMode == nil || *x.PlayMode != "loop" {
		t.Fatalf("%+v %+v", x, x.Queue)
	}
	for _, c := range []string{"next", "previous", "mode", "media", "announce", "say"} {
		if !strings.Contains(strings.Join(x.Controls, " "), c) {
			t.Error("no", c, x.Controls)
		}
	}
	_, v := ask(t, h, "GET", "/api/ha/search?q="+url.QueryEscape("灯塔"), key, nil)
	one := rowsOf(v, "results")["灯塔"]
	if one == "" {
		t.Fatal(v)
	}
	if v := play(map[string]any{"id": one, "next": true}, http.StatusOK); v["queued"] != true {
		t.Fatal(v)
	}
	if q := s.Dispatcher.Queue("d1"); q == nil || q.Total != 3 {
		t.Fatalf("%+v", q)
	}
	// By what is said, also a bare name.
	play(map[string]any{"text": "灯塔"}, http.StatusAccepted)
	on("灯塔", "松风")
	play(map[string]any{"text": "播放青岚的歌"}, http.StatusAccepted)
	if x = on("", "青岚"); x.Queue == nil {
		t.Fatalf("%+v", x)
	}
	play(map[string]any{"text": "灯塔", "id": one}, http.StatusBadRequest)
	play(map[string]any{"id": "playlists"}, http.StatusBadRequest)
	play(map[string]any{"id": "picks:x"}, http.StatusBadRequest)
	play(map[string]any{"text": "暂停"}, http.StatusConflict)
}

func TestHomeAssistantRefs(t *testing.T) {
	t.Parallel()
	for _, x := range []haRef{{kind: "favorites"}, {kind: "artist", value: "甲?乙:丙&丁/ +"}, {kind: "online", value: "netease:1", title: "a&b=c", artist: "歌手"}, {kind: "playlist", value: "l:1", ref: "netease:9?x"}, {kind: "album", value: "fn:a", track: 12}} {
		if got, ok := parseHARef(x.String()); !ok || got != x {
			t.Errorf("%s: %+v", x, got)
		}
	}
	for _, bad := range []string{"album:%zz", "track?track=x", strings.Repeat("a", 5000)} {
		if _, ok := parseHARef(bad); ok {
			t.Error(bad[:10])
		}
	}
}

func TestHomeAssistantTokenOpensOnlyItsEndpoint(t *testing.T) {
	t.Parallel()
	s, _, h, admin, key := haServer(t)
	for _, c := range [][2]string{{"GET", "/api/push/speakers"}, {"POST", "/api/push"}, {"GET", "/api/status"}, {"GET", "/api/library/search?q=a"}, {"POST", "/api/devices/d1/play"}, {"POST", "/api/announce"}, {"PUT", "/api/home"}} {
		if rec := call(h, c[0], c[1], key, "{}"); rec.Code != http.StatusUnauthorized && rec.Code != http.StatusNotFound {
			t.Error(c, rec.Code)
		}
	}
	// And nothing else opens the endpoint, whatever is asked of it.
	for pattern, role := range s.RegisteredRoutes() {
		if role != RouteHA {
			continue
		}
		method, path := fillRoutePattern(pattern)
		for _, tok := range []string{admin, "", "tfha_wrong"} {
			if rec := call(h, method, path, tok, "{}"); rec.Code != http.StatusUnauthorized {
				t.Error(pattern, rec.Code)
			}
		}
	}
	ask(t, h, "PUT", "/api/home", admin, []byte(`{"enabled":false}`))
	if rec := call(h, "POST", "/api/ha/speakers/d1/say", key, `{"text":"x"}`); rec.Code != http.StatusNotFound {
		t.Error("still there when switched off", rec.Code)
	}
}

func TestHomeAssistantAnnounces(t *testing.T) {
	t.Parallel()
	_, sp, h, _, key := haServer(t)
	clip := speech(400*time.Millisecond, 0.3)
	code, v := ask(t, h, "POST", "/api/ha/announce?device=d1&device=d2&volume=44", key, clip)
	if code != http.StatusAccepted {
		t.Fatal(code, v)
	}
	for _, x := range finished(t, h, "/api/ha/announce/"+v["id"].(string), key) {
		if x.(map[string]any)["state"] != announceDone {
			t.Error(x)
		}
	}
	sp.mu.Lock()
	if sp.loud["d1"] != 44 || sp.loud["d2"] != 44 || sp.volume["d1"] != 30 || sp.volume["d2"] != 55 || !bytes.Equal(sp.got["d2"], clip) {
		t.Error(sp.loud, sp.volume)
	}
	sp.mu.Unlock()
	if code, v := ask(t, h, "POST", "/api/ha/announce?device=d1", key, []byte("<html>not audio at all</html>")); code != http.StatusUnsupportedMediaType {
		t.Error(code, v)
	}
	if code, v := ask(t, h, "POST", "/api/ha/announce?device=d3", key, clip); code != http.StatusConflict {
		t.Error(code, v)
	}
	if rec := call(h, "POST", "/api/ha/speakers/d1/say", key, `{"text":"快递到了"}`); rec.Code != http.StatusNoContent {
		t.Error(rec.Code, rec.Body)
	}
	if rec := call(h, "POST", "/api/ha/speakers/d1/say", key, `{"text":" "}`); rec.Code != http.StatusBadRequest {
		t.Error(rec.Code, rec.Body)
	}
}

// What stands on the machine that asks may be fetched from, nothing else at home.
func TestHomeAssistantPlaysAnAddress(t *testing.T) {
	t.Parallel()
	s, sp, h, _, key := haServer(t)
	ip := lan(t)
	l, err := net.Listen("tcp", net.JoinHostPort(ip, "0"))
	if err != nil {
		t.Skip(err)
	}
	clip := speech(500*time.Millisecond, 0.3)
	src := &httptest.Server{Listener: l, Config: &http.Server{Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.(http.Flusher).Flush() // no length, like music made as it is heard
		w.Write(clip)
	})}}
	src.Start()
	defer src.Close()
	play := func(from string, head ...string) (int, map[string]any) {
		r := httptest.NewRequest("POST", "/api/ha/speakers/d1/play", strings.NewReader(`{"url":"`+src.URL+`/flow.wav","title":"夜航"}`))
		r.Header.Set("Authorization", "Bearer "+key)
		r.RemoteAddr = from
		for _, x := range head {
			r.Header.Set(x, ip)
		}
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, r)
		var v map[string]any
		json.Unmarshal(rec.Body.Bytes(), &v)
		return rec.Code, v
	}
	if code, v := play("203.0.113.9:4000"); v["error"] != "private_address" {
		t.Fatal(code, v)
	}
	if code, v := play(ip+":4000", "X-Forwarded-For"); v["error"] != "private_address" {
		t.Fatal("a proxy is taken for the machine", code, v)
	}
	if code, v := play(ip + ":4000"); code != http.StatusAccepted || v["duration_ms"].(float64) != 0 {
		t.Fatal(code, v)
	}
	for end := time.Now().Add(10 * time.Second); ; time.Sleep(20 * time.Millisecond) {
		sp.mu.Lock()
		ok := bytes.Equal(sp.got["d1"], clip)
		sp.mu.Unlock()
		if ok {
			break
		}
		if time.Now().After(end) {
			t.Fatal("not played")
		}
	}
	if x := speakerOf(t, h, key, "d1"); x.Title == nil || *x.Title != "夜航" || x.Queue != nil {
		t.Errorf("%+v", x)
	}
	// An announcement by address goes by the same rules: Home Assistant cannot open the home for it.
	announce := func(from string) (int, map[string]any) {
		r := httptest.NewRequest("POST", "/api/ha/announce?device=d2&url="+url.QueryEscape(src.URL+"/ding.wav"), nil)
		r.Header.Set("Authorization", "Bearer "+key)
		r.RemoteAddr = from
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, r)
		var v map[string]any
		json.Unmarshal(rec.Body.Bytes(), &v)
		return rec.Code, v
	}
	if code, v := announce("203.0.113.9:4000"); v["error"] != "private_address" {
		t.Fatal(code, v)
	}
	if code, v := announce(ip + ":4000"); code != http.StatusAccepted {
		t.Fatal(code, v)
	}
	for range pushesMinute {
		s.haPushes.take(time.Now())
	}
	if code, v := play(ip + ":4000"); code != http.StatusTooManyRequests {
		t.Error(code, v)
	}
}

func TestSameMachine(t *testing.T) {
	t.Parallel()
	nets := func(list ...string) (out []net.Addr) {
		for _, x := range list {
			i, n, err := net.ParseCIDR(x)
			if err != nil {
				t.Fatal(err)
			}
			n.IP = i
			out = append(out, n)
		}
		return
	}
	nas := netip.MustParseAddr("192.168.1.10")
	for _, c := range []struct {
		name, caller string
		own          []net.Addr
		want         bool
	}{
		{"itself", "127.0.0.1", nets("127.0.0.1/8", "192.168.1.10/24"), true},
		{"by its own address", "192.168.1.10", nets("192.168.1.10/24"), true},
		{"another one at home", "192.168.1.50", nets("192.168.1.10/24"), false},
		{"the gateway of a container", "172.18.0.1", nets("172.18.0.3/16"), true},
		{"a neighbour in the container network", "172.18.0.5", nets("172.18.0.3/16"), true},
		{"one at home, seen from a container", "192.168.1.50", nets("172.18.0.3/16"), false},
		{"a container with an address at home", "192.168.1.50", nets("192.168.1.77/24"), false},
	} {
		if got := len(sameMachine(netip.MustParseAddr(c.caller), nas, c.own)) == 1; got != c.want {
			t.Errorf("%s: %v", c.name, got)
		}
	}
}
