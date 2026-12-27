package api

import (
	"encoding/json"
	"fmt"
	"slices"
	"strings"
	"testing"

	"trackferry/internal/library"
	"trackferry/internal/listrules"
	"trackferry/internal/sessions"
	"trackferry/internal/takeover"
	"trackferry/internal/tv"
)

const tooMany = "一次最多播放 20,000 首，请选择子目录或较小的歌单"

// Who is handed a list whole is refused one too long, as ever; a speaker and a cast device,
// whose lists stay on this server, play all of it.
func TestListLongerThanADeviceTakes(t *testing.T) {
	t.Parallel()
	const n = listrules.MaxQueue + 40
	step := func(what string, f func(*testing.T)) { t.Log(what); f(t) }
	s, h, tok := listServer(t, n)
	s.Remote = tv.NewRemote()
	h = s.Handler()
	all := library.FolderID("files", "长")
	big := library.FolderID("files", "长/大目录")
	if node, ok := s.Library.Snapshot().FolderNode(all); !ok || node.TotalTracks != n-5 {
		t.Fatal(ok, node.TotalTracks)
	}
	ask := func(method, path, body string, code int) map[string]any {
		t.Helper()
		rec := call(h, method, path, tok, body)
		if rec.Code != code {
			t.Fatalf("%s %s：%d %.300s", method, path, rec.Code, rec.Body)
		}
		out := map[string]any{}
		if rec.Body.Len() > 0 {
			if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
				t.Fatal(err)
			}
		}
		return out
	}
	refused := func(method, path, body string) {
		t.Helper()
		if got := ask(method, path, body, 400); got["error"] != "large_queue" || got["message"] != tooMany {
			t.Fatal(path, got)
		}
	}
	// order is the whole library as the pages of 「全部歌曲」 have it.
	order := func(sort string) (ids []int64) {
		for r := range s.Library.Snapshot().CatalogRows(sort) {
			ids = append(ids, r.ID)
		}
		return
	}
	// on is the list a speaker has, with the song that is to be on now.
	on := func(dev string, now int64) (ids []int64, at int) {
		t.Helper()
		items, at, _ := s.Dispatcher.SnapshotContinuation(dev, takeover.Item{ID: now})
		for _, it := range items {
			ids = append(ids, it.ID)
		}
		return ids, at
	}

	step("整份发给设备的照旧拒绝", func(t *testing.T) {
		for _, src := range []string{"source=folder&id=" + big, "source=folder&id=" + all, "source=library&order=name"} {
			refused("GET", "/api/here?"+src, "")
		}
		online := tv.Heartbeat{Epoch: "e", Sequence: 1}
		s.Remote.Sync("paired", online)
		refused("POST", "/api/tv/outputs/paired/commands", `{"action":"load","source":"library"}`)
		refused("POST", "/api/tv/outputs/paired/commands", `{"action":"load","source":"folder","source_id":"`+big+`"}`)
	})

	step("音箱放整个曲库", func(t *testing.T) {
		for _, sort := range []string{"added", "name"} {
			want := order(sort)
			start := want[12345]
			ask("POST", "/api/devices/d1/play", fmt.Sprintf(`{"source":"library","order":%q,"track_id":%d}`, sort, start), 202)
			if got, at := on("d1", start); !slices.Equal(got, want) || at != 12345 {
				t.Fatal(sort, "顺序或起点不对", len(got), at)
			}
			q := ask("GET", "/api/devices/d1/queue?from=120", "", 200)
			songs := q["songs"].([]any)
			if q["list"] != "全部歌曲" || q["total"] != float64(n) || len(songs) != listrules.Page || songs[0].(map[string]any)["id"] != float64(want[12345+121]) || q["left"] != float64(n-1-120-listrules.Page) {
				t.Fatal(sort, q["list"], q["total"], len(songs), q["left"])
			}
		}
		ask("POST", "/api/devices/d1/play", `{"source":"library","order":"artist"}`, 400)
		ask("POST", "/api/devices/d1/play", `{"source":"library","track_id":999999}`, 409)
		ask("POST", "/api/devices/d1/play", `{"source":"folder","id":"`+big+`"}`, 202)
		if got, _ := on("d1", 6); len(got) != n-5 {
			t.Fatal(len(got))
		}
	})

	// The list on a cast device, as its player would report it.
	want := order("added")
	refs := make([]tv.Ref, n)
	for i, id := range want {
		refs[i] = tv.Ref{ID: id}
	}
	seq := int64(0)
	report := func(id string, queue []tv.Ref, at int) *tv.Command {
		seq++
		return s.Remote.Sync(id, tv.Heartbeat{Epoch: "e", Sequence: seq + 1, Playback: tv.Playback{Revision: "r1", Entry: "e1", Queue: queue, Count: len(queue), Index: at, Current: queue[at], Phase: "playing", Mode: "loop"}}).Command
	}
	report("dlna-a", refs, 700)
	report("dlna-b", refs[:3], 0)

	step("投屏放整个曲库", func(t *testing.T) {
		ask("POST", "/api/tv/outputs/dlna-b/commands", fmt.Sprintf(`{"action":"load","source":"library","order":"added","track_id":%d}`, want[500]), 202)
		if c := report("dlna-b", refs[:3], 0); c == nil || len(c.Items) != n || c.Index != 500 || c.Items[n-1].ID != want[n-1] {
			t.Fatal("投屏没有收到整份")
		}
	})

	step("投屏面板分页", func(t *testing.T) {
		refused("GET", "/api/tv/outputs/dlna-a/snapshot", "")
		page := ask("GET", "/api/tv/outputs/dlna-a/snapshot?from=20000", "", 200)
		items := page["items"].([]any)
		if page["from"] != 20000. || len(items) != 40 || items[39].(map[string]any)["id"] != float64(want[n-1]) || page["playback"].(map[string]any)["count"] != float64(n) {
			t.Fatal(page["from"], len(items))
		}
		if page = ask("GET", "/api/tv/outputs/dlna-a/snapshot?from=999999", "", 200); len(page["items"].([]any)) != 0 {
			t.Fatal("超出末尾还有歌")
		}
		now := ask("GET", "/api/tv/outputs/dlna-a/snapshot?relay=1", "", 200)
		if now["whole"] != false || len(now["items"].([]any)) != 1 || now["items"].([]any)[0].(map[string]any)["id"] != float64(want[700]) {
			t.Fatal(now)
		}
		// A list a device can take is answered whole, asked either way.
		plain, relay := ask("GET", "/api/tv/outputs/dlna-b/snapshot", "", 200), ask("GET", "/api/tv/outputs/dlna-b/snapshot?relay=1", "", 200)
		delete(plain["playback"].(map[string]any), "age_ms")
		delete(relay["playback"].(map[string]any), "age_ms")
		if fmt.Sprint(plain) != fmt.Sprint(relay) || len(plain["items"].([]any)) != 3 {
			t.Fatal(plain, relay)
		}
	})

	step("长列表在音箱和投屏之间接力", func(t *testing.T) {
		at := want[12000]
		ask("POST", "/api/devices/d1/play", fmt.Sprintf(`{"source":"library","order":"added","track_id":%d}`, at), 202)
		sounding(s, "d1", 41, at)
		// The released apps read what plays from this without relay. Windows shows "current" and
		// keeps such a song from being moved; Android finds no song to go on with and says so.
		old := ask("GET", "/api/devices/d1/handoff", "", 200)
		song, _ := s.Library.Track(at)
		if cur, _ := old["current"].(map[string]any); cur["title"] != song.Title || cur["artist"] != song.Artist || cur["duration_ms"] != 200000. {
			t.Fatal("旧客户端看不到正在放的歌", old)
		}
		if old["run_id"] != 41. || old["position_ms"] != 5000. || old["whole"] != false {
			t.Fatal(old)
		}
		if len(old["items"].([]any)) != 0 || len(old["tracks"].([]any)) != 0 || old["index"] != -1. {
			t.Fatal("旧客户端会悄悄只接过去一部分", old)
		}
		now := ask("GET", "/api/devices/d1/handoff?relay=1", "", 200)
		if now["whole"] != false || now["list"] != "全部歌曲" || len(now["items"].([]any)) != 1 || now["position_ms"] != 5000. {
			t.Fatal(now)
		}

		// To another speaker. The made-up one confirms nothing, but has the list by then.
		ask("POST", "/api/devices/d2/handoff", `{"from":{"output":"d1","run_id":41},"position_ms":5000,"mode":"loop","list":"全部歌曲","drift":false}`, 409)
		if got, i := on("d2", at); !slices.Equal(got, want) || i != 12000 {
			t.Fatal("音箱到音箱丢了歌", len(got), i)
		}
		// From a speaker to a cast device, and with another copy of the song in its place.
		ask("POST", "/api/tv/outputs/dlna-b/commands", `{"action":"load","from":{"output":"d1","run_id":41,"swap":{"online":"kuwo:9","title":"换的"}},"mode":"loop","drift":false}`, 202)
		c := report("dlna-b", refs[:3], 0)
		if c == nil || len(c.Items) != n || c.Index != 12000 || c.Items[12000].Online != "kuwo:9" || c.Items[12001].ID != want[12001] {
			t.Fatal("音箱到投屏不对")
		}
		// From a cast device to a speaker.
		ask("POST", "/api/devices/d2/handoff", `{"from":{"output":"tv:dlna-a","revision":"r1","entry":"e1"},"mode":"order","list":"全部歌曲","drift":false}`, 409)
		if got, i := on("d2", want[700]); !slices.Equal(got, want) || i != 700 {
			t.Fatal("投屏到音箱丢了歌", len(got), i)
		}

		// What moved on meanwhile is not handed on, nor both a list and a source.
		for path, bodies := range map[string][]string{
			"/api/devices/d2/handoff": {
				`{"from":{"output":"d1","run_id":40}}`, `{"from":{"output":"d1"}}`,
				`{"from":{"output":"tv:dlna-a","revision":"old","entry":"e1"}}`, `{"from":{"output":"tv:dlna-a","revision":"r1","entry":"old"}}`,
			},
			"/api/tv/outputs/dlna-b/commands": {`{"action":"load","from":{"output":"d1","run_id":40}}`},
		} {
			for _, body := range bodies {
				if got := ask("POST", path, body, 409); got["error"] != "moved" {
					t.Fatal(body, got)
				}
			}
		}
		ask("POST", "/api/devices/d2/handoff", `{"items":[{"id":1}],"from":{"output":"d1","run_id":41}}`, 400)
		ask("POST", "/api/tv/outputs/dlna-b/commands", `{"action":"load","source":"library","from":{"output":"d1","run_id":41}}`, 400)
		ask("POST", "/api/tv/outputs/dlna-b/commands", `{"action":"load","from":{"output":"d1","run_id":41,"swap":{"online":"bad"}}}`, 400)
		// A paired television is handed its list, so not this one.
		s.Remote.Sync("paired", tv.Heartbeat{Epoch: "e", Sequence: 2})
		if got := ask("POST", "/api/tv/outputs/paired/commands", `{"action":"load","from":{"output":"d1","run_id":41}}`, 400); got["error"] != "large_queue" {
			t.Fatal(got)
		}
		// Nor does anybody send one in: the body holds a list a device can take at most.
		many := strings.TrimSuffix(strings.Repeat(`{"id":1},`, listrules.MaxQueue+1), ",")
		ask("POST", "/api/devices/d2/handoff", `{"items":[`+many+`]}`, 400)
	})

	step("长列表在播放会话和别的输出之间接力", func(t *testing.T) {
		s.Sessions = sessions.New(s.Store, s.Library, s.Log)
		t.Cleanup(func() { _ = s.Sessions.Close() })
		setupAdminUser(t, s, "AdminPass123!") // a play session is a login's own: the fixed token has none
		h := s.Handler()
		ck := loginCookie(t, h, "", "AdminPass123!", "")
		ask := func(method, path, body string, code int) map[string]any {
			t.Helper()
			w, out := doJSONReq(t, h, method, path, json.RawMessage(body), ck, "")
			if w.Code != code {
				t.Fatalf("%s %s：%d %.300s", method, path, w.Code, w.Body)
			}
			return out
		}
		at := want[12000]
		mine := ask("POST", sessionsPath, fmt.Sprintf(`{"key":"a","source":{"type":"library","sort":"added"},"mode":"loop","track_id":%d}`, at), 201)
		from := fmt.Sprintf(`"from":{"session":%q}`, mine["id"])
		ask("POST", "/api/devices/d2/handoff", `{`+from+`,"position_ms":5000,"mode":"loop","drift":false}`, 409)
		if got, i := on("d2", at); !slices.Equal(got, want) || i != 12000 {
			t.Fatal("会话到音箱丢了歌", len(got), i)
		}
		ask("POST", "/api/tv/outputs/dlna-b/commands", `{"action":"load",`+from+`,"mode":"loop","drift":false}`, 202)
		if c := report("dlna-b", refs[:3], 0); c == nil || len(c.Items) != n || c.Index != 12000 {
			t.Fatal("会话到投屏不对")
		}
		// A paired television holds its list itself: it gets as much as it can take, with the song that is on.
		ask("POST", "/api/tv/outputs/paired/commands", `{"action":"load",`+from+`,"mode":"loop","drift":false}`, 202)
		c := s.Remote.Sync("paired", tv.Heartbeat{Epoch: "e", Sequence: 3}).Command
		if c == nil || len(c.Items) != tv.MaxQueue || c.Items[c.Index].ID != at {
			t.Fatal("会话到电视不对")
		}
		if got := ask("POST", "/api/devices/d2/handoff", `{"from":{"session":"没有的"}}`, 404); got["error"] != "no_session" {
			t.Fatal(got)
		}

		// And from a speaker or a cast device into a session: the same songs, order and place.
		ask("POST", "/api/devices/d1/play", fmt.Sprintf(`{"source":"library","order":"added","track_id":%d}`, at), 202)
		sounding(s, "d1", 42, at)
		for key, source := range map[string]string{
			"b": `{"type":"output","output":"d1","run_id":42}`,
			"c": `{"type":"output","output":"tv:dlna-a","revision":"r1","entry":"e1"}`,
		} {
			i := map[string]int{"b": 12000, "c": 700}[key]
			got := ask("POST", sessionsPath, `{"key":"`+key+`","source":`+source+`,"mode":"shuffle","position_ms":5000,"list":"接来的"}`, 201)
			next := got["window"].([]any)[windowBefore+1].(map[string]any)
			if got["total"] != float64(n) || got["index"] != float64(i) || got["list"] != "接来的" || got["mode"] != "shuffle" || next["id"] != float64(want[i+1]) {
				t.Fatal(key, got["total"], got["index"], got["mode"], next)
			}
		}
		if got := ask("POST", sessionsPath, `{"key":"d","source":{"type":"output","output":"d1","run_id":1},"mode":"loop"}`, 409); got["error"] != "moved" {
			t.Fatal(got)
		}
	})

	step("随机时整份打乱不丢歌", func(t *testing.T) {
		if err := s.Store.SetSetting(t.Context(), "play.mode.d1", takeover.ModeShuffle); err != nil {
			t.Fatal(err)
		}
		ask("POST", "/api/devices/d1/play", `{"source":"library"}`, 202)
		got, _ := on("d1", 0) // which one is on is not known: it stands as 0
		if slices.Equal(got, want) {
			t.Fatal("随机时没有打乱")
		}
		slices.Sort(got)
		if got = slices.Compact(got); len(got) != n || got[0] != 0 || got[1] < 1 || got[n-1] > n {
			t.Fatal("随机丢了歌", len(got))
		}
	})
}
