package api

import (
	"encoding/json"
	cmdflag "flag"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"testing"

	"trackferry/internal/library"
	"trackferry/internal/live"
	"trackferry/internal/online"
	"trackferry/internal/routing"
	"trackferry/internal/store"
	"trackferry/internal/stream"
	"trackferry/internal/takeover"
)

var recordShortList = cmdflag.Bool("record-short-list", false, "把五首歌的列表现在的表现记成基准")

// listServer has a library of n made-up songs, the first five in a folder of their own, and
// speakers that take whatever is sent to them.
func listServer(t *testing.T, n int) (*Server, http.Handler, string) {
	t.Helper()
	s, _, _, tok := announceServer(t)
	rows := make([]store.TrackRow, n)
	for i := range rows {
		dir := "长/大目录"
		if i < 5 {
			dir = "短/五首"
		}
		rows[i] = store.TrackRow{Path: fmt.Sprintf("%s/%06d.flac", dir, i+1), Title: fmt.Sprintf("虚构歌曲%06d", (i*7919)%n+1), Artist: fmt.Sprintf("虚构歌手%d", i%50),
			Format: "flac", DurationMS: 200000, AddedMS: int64(1 + i/3)}
	}
	if err := s.Store.SaveTracks(t.Context(), 1, rows, nil); err != nil {
		t.Fatal(err)
	}
	s.Library = library.New(t.TempDir(), s.Store, s.Log)
	if err := s.Library.Load(t.Context()); err != nil {
		t.Fatal(err)
	}
	s.Router = &routing.Router{Library: s.Library}
	s.Live = live.New()
	s.Dispatcher = &takeover.Dispatcher{Engine: queueSpeaker{}, Store: s.Store, Streams: stream.New("http://nas", t.TempDir()), Log: s.Log,
		Open: func(*routing.Route, online.Player) stream.Opener { return nil },
		Next: func(int64, string) (*routing.Route, bool) { return routing.ForTest("歌", "人"), true }}
	return s, s.Handler(), tok
}

// sounding has a speaker report that it plays a song of the library.
func sounding(s *Server, dev string, run, track int64) {
	tr := s.Live.Begin(live.Flow{Kind: "push", DeviceID: dev})
	tr.Run(store.TakeoverRun{ID: run, DeviceID: dev, Song: &store.Song{TrackID: track, DurationMS: 200000}})
	tr.Player(live.Player{Phase: "paused", Ours: true, Elapsed: 5000})
}

// The same operations on a list of five songs give what they always gave: the answers were
// recorded before long lists were let through (1.30.0).
func TestShortListStaysAsItWas(t *testing.T) {
	t.Parallel()
	s, h, tok := listServer(t, 12)
	var log []map[string]any
	do := func(method, path, body string) {
		t.Helper()
		rec := call(h, method, path, tok, body)
		var v any
		if rec.Body.Len() > 0 {
			if err := json.Unmarshal(rec.Body.Bytes(), &v); err != nil {
				t.Fatal(method, path, rec.Body)
			}
		}
		if m, ok := v.(map[string]any); ok {
			for _, k := range []string{"run_id", "session_ms", "started_ms", "id"} {
				delete(m, k)
			}
		}
		log = append(log, map[string]any{"do": method + " " + path + " " + body, "code": rec.Code, "said": v})
	}
	queue := func() { t.Helper(); do("GET", "/api/devices/d1/queue", "") }
	folder := library.FolderID("files", "短/五首")
	play := func(more string) {
		t.Helper()
		do("POST", "/api/devices/d1/play", `{"source":"folder","id":"`+folder+`"`+more+`}`)
		queue()
	}
	skip := func(by int) {
		t.Helper()
		log = append(log, map[string]any{"do": fmt.Sprint("skip ", by), "said": fmt.Sprint(s.Dispatcher.Skip(t.Context(), "d1", by))})
		queue()
	}
	mode := func(m string) {
		t.Helper()
		if err := s.Dispatcher.SetPlayMode(t.Context(), "d1", m); err != nil {
			t.Fatal(err)
		}
		queue()
	}
	play("")
	play(`,"track_id":3`)
	play(`,"track_id":99`)
	do("POST", "/api/devices/d1/play", `{"source":"folder","id":"nowhere"}`)
	do("POST", "/api/devices/d1/play", `{"source":"unknown"}`)
	do("GET", "/api/devices/d1/queue?from=2", "")
	do("GET", "/api/devices/d1/queue?from=-3", "")
	do("GET", "/api/devices/d1/queue?from=99", "")
	skip(1)
	skip(1)
	skip(1)
	skip(-1)
	do("POST", "/api/devices/d1/play", `{"source":"track","track_id":8,"next":true}`)
	do("POST", "/api/devices/d1/play", `{"source":"track","track_id":9,"last":true}`)
	do("POST", "/api/devices/d1/play", `{"source":"track","track_id":2,"next":true}`)
	queue()
	do("POST", "/api/devices/d1/queue", `{"action":"play","at":1,"id":2}`)
	queue()
	do("POST", "/api/devices/d1/queue", `{"action":"remove","at":3,"id":4}`)
	do("POST", "/api/devices/d1/queue", `{"action":"remove","at":3,"id":77}`)
	do("POST", "/api/devices/d1/queue", `{"action":"remove","now":true}`)
	mode("order")
	mode("one")
	mode("loop")
	sounding(s, "d1", 41, 8)
	do("GET", "/api/devices/d1/handoff", "")
	do("POST", "/api/devices/d2/handoff", `{"items":[{"id":1},{"id":2},{"id":3},{"id":4},{"id":5}],"index":2,"position_ms":1000,"mode":"order","list":"五首","drift":false}`)
	do("GET", "/api/devices/d2/queue", "")
	do("GET", "/api/here?source=folder&id="+folder, "")
	do("GET", "/api/here?source=album&id=none", "")

	got, _ := json.MarshalIndent(log, "", " ")
	path := filepath.Join("testdata", "short_list.json")
	if *recordShortList {
		if err := os.WriteFile(path, append(got, '\n'), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	want, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	if string(want) != string(got)+"\n" {
		var was []map[string]any
		_ = json.Unmarshal(want, &was)
		for i := range min(len(was), len(log)) {
			a, _ := json.Marshal(was[i])
			b, _ := json.Marshal(log[i])
			if string(a) != string(b) {
				t.Fatalf("第 %d 步变了\n原来 %s\n现在 %s", i, a, b)
			}
		}
		t.Fatalf("步数变了：%d，原来 %d", len(log), len(was))
	}
}
