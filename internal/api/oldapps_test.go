package api

import (
	"encoding/json"
	"fmt"
	"strings"
	"sync"
	"testing"
	"time"

	"trackferry/internal/listrules"
	"trackferry/internal/tv"
)

// castDevice plays a list as a cast device's player does, and reports it.
type castDevice struct {
	mu       sync.Mutex
	remote   *tv.Remote
	queue    []tv.Ref
	index    int
	entries  int
	revision int
	phase    string
	epoch    string
	seq      int64
	taken    string
	result   *tv.Result
	heard    []tv.Command
}

func (d *castDevice) report() {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.seq++
	u := d.remote.Sync("dlna-old", tv.Heartbeat{Epoch: d.epoch, Sequence: d.seq, Result: d.result, Playback: tv.Playback{
		Revision: fmt.Sprint("r", d.revision), Entry: fmt.Sprint("r", d.revision, "-", d.entries), Current: d.queue[d.index], Index: d.index, Count: len(d.queue),
		Queue: d.queue, Phase: d.phase, Mode: "loop", Position: 42000, Duration: 200000, List: "全部歌曲"}})
	c := u.Command
	if c == nil || c.ID == d.taken {
		return
	}
	d.taken, d.heard, d.result = c.ID, append(d.heard, *c), &tv.Result{ID: c.ID, State: "done"}
	n, was := len(d.queue), d.index
	switch c.Action {
	case "next":
		d.index = (d.index + 1) % n
	case "previous":
		d.index = (d.index - 1 + n) % n
	case "jump":
		d.index = c.Index
	case "pause":
		d.phase = "paused"
	case "play":
		d.phase = "playing"
	case "remove":
		d.queue = append(append([]tv.Ref{}, d.queue[:c.Index]...), d.queue[c.Index+1:]...)
		if d.revision++; c.Index < d.index {
			d.index--
		}
		return
	}
	if d.index != was {
		d.entries++
	}
}

func (d *castDevice) put(index int) {
	d.mu.Lock()
	d.index, d.entries = index, d.entries+1
	d.mu.Unlock()
	d.report()
}

func (d *castDevice) now() string {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.queue[d.index].Title
}

// What the released apps (1.30.0) read of a cast device, and send back, word for word: Android's
// NetworkRepository.tvSnapshot and tvQueueCommand, Windows' GetRemotePlaybackSnapshotAsync and
// TvQueueCommandAsync. They know nothing of pages.
type oldSnapshot struct {
	Whole    *bool `json:"whole"`
	Playback struct {
		Revision string `json:"revision"`
		Entry    string `json:"entry"`
		Index    int    `json:"index"`
		Count    int    `json:"count"`
		Phase    string `json:"phase"`
		Position int64  `json:"position_ms"`
		Duration int64  `json:"duration_ms"`
		Current  tv.Ref `json:"current"`
	} `json:"playback"`
	Items []struct {
		Title string `json:"title"`
	} `json:"items"`
}

func TestReleasedAppsFollowACastList(t *testing.T) {
	t.Parallel()
	const n = listrules.MaxQueue + 40
	s, admin, _ := setupClientTestServer(t)
	h := s.Handler()
	var pair struct{ ID, Code, Token string }
	for _, c := range []struct{ method, path, token, body string }{
		{"POST", "/pair", "", `{"device_name":"旧手机","platform":"phone","app_version":"1.30.0"}`},
		{"POST", "/pair/approve", admin, `{"code":"%s"}`},
		{"GET", "/pair/%s", "", ""},
	} {
		path, body := strings.Replace(c.path, "%s", pair.ID, 1), strings.Replace(c.body, "%s", pair.Code, 1)
		id := pair.ID
		if rec := call(h, c.method, clientAPI+path, c.token, body); rec.Code >= 300 || json.Unmarshal(rec.Body.Bytes(), &pair) != nil {
			t.Fatal(path, rec.Code, rec.Body)
		}
		if id != "" {
			pair.ID = id // approving answers with the device's own
		}
	}
	tok := pair.Token
	const path = clientAPI + "/outputs/dlna-old"

	all := make([]tv.Ref, n) // online songs: a library as long takes the race detector half a minute
	for i := range all {
		all[i] = tv.Ref{Online: fmt.Sprint("kuwo:", i+1), Title: fmt.Sprint("虚构歌曲", i+1)}
	}
	read := func(t *testing.T) (o oldSnapshot) {
		t.Helper()
		rec := call(h, "GET", path+"/snapshot", tok, "")
		if err := json.Unmarshal(rec.Body.Bytes(), &o); rec.Code != 200 || err != nil {
			t.Fatalf("%d %.200s %v", rec.Code, rec.Body, err)
		}
		// Android takes a list only whole, with the song that is on in it.
		if o.Playback.Count != len(o.Items) || o.Playback.Index < 0 || o.Playback.Index >= len(o.Items) {
			t.Fatal("安卓会当成还没同步", o.Playback.Count, len(o.Items), o.Playback.Index)
		}
		if at := o.Items[o.Playback.Index]; at.Title != o.Playback.Current.Title || at.Title == "" {
			t.Fatal("下标指的不是正在放的那首", at, o.Playback.Current)
		}
		return o
	}
	for _, c := range []struct {
		name string
		n    int
	}{{"长列表", n}, {"短列表", 5}} {
		t.Run(c.name, func(t *testing.T) {
			d := &castDevice{remote: s.Remote, queue: all[:c.n], phase: "playing", epoch: c.name}
			d.report()
			stop, stopped := make(chan struct{}), make(chan struct{})
			defer func() { close(stop); <-stopped }()
			go func() {
				defer close(stopped)
				for {
					select {
					case <-stop:
						return
					case <-time.After(5 * time.Millisecond):
						d.report()
					}
				}
			}()
			send := func(body string, code int) {
				t.Helper()
				if rec := call(h, "POST", path+"/commands", tok, body); rec.Code != code || code == 200 && !jsonTrue(rec.Body.Bytes(), "confirmed") {
					t.Fatalf("%s：%d %.200s", body, rec.Code, rec.Body)
				}
				d.report()
			}
			row := func(o oldSnapshot, action string, index int) string {
				b, _ := json.Marshal(map[string]any{"action": action, "index": index, "revision": o.Playback.Revision, "entry": o.Playback.Entry, "wait_for_confirmation": true})
				return string(b)
			}
			plain := func(action string) string { return `{"action":"` + action + `","wait_for_confirmation":true}` }

			for _, at := range []int{0, 1, c.n / 2, c.n - 2, c.n - 1} {
				d.put(at)
				o := read(t)
				if o.Playback.Current.Title != all[at].Title || o.Playback.Phase != "playing" || o.Playback.Position != 42000 || o.Playback.Duration != 200000 {
					t.Fatal(at, o.Playback)
				}
				if c.n == 5 && (len(o.Items) != 5 || o.Playback.Index != at || o.Playback.Revision != "r0") {
					t.Fatal("短列表变了", o.Playback)
				}
				if c.n > 5 && len(o.Items) != stretchMost {
					t.Fatal("长列表应给附近的一段", len(o.Items))
				}
				if whole := o.Whole == nil || *o.Whole; whole != (c.n == 5) {
					t.Fatal("要说清是不是整份", c.n, whole)
				}
				// Any row picked plays the song it shows.
				for _, i := range []int{0, len(o.Items) / 2, len(o.Items) - 1} {
					d.put(at)
					o = read(t)
					send(row(o, "jump", i), 200)
					if song := d.now(); song != o.Items[i].Title {
						t.Fatalf("在第 %d 首时点第 %d 行，放成了别的歌", at, i)
					}
				}
			}

			d.put(c.n / 2)
			send(plain("next"), 200)
			if o := read(t); o.Playback.Current.Title != all[c.n/2+1].Title {
				t.Fatal("下一首不对")
			}
			send(plain("previous"), 200)
			o := read(t)
			if o.Playback.Current.Title != all[c.n/2].Title {
				t.Fatal("上一首不对")
			}
			// How moving on to another device pauses this one: with the place, which says nothing.
			send(row(o, "pause", o.Playback.Index), 200)
			if o = read(t); o.Playback.Phase != "paused" || o.Playback.Current.Title != all[c.n/2].Title || o.Playback.Position != 42000 {
				t.Fatal("暂停后不对", o.Playback)
			}
			send(plain("play"), 200)

			// The song moved on since the app looked: refused, nothing else plays.
			o = read(t)
			d.put(c.n/2 + 1)
			send(row(o, "jump", 0), 409)
			if song := d.now(); song != all[c.n/2+1].Title {
				t.Fatal("旧画面上点的那下放了别的歌")
			}
			o = read(t)
			gone := o.Items[0].Title
			send(row(o, "remove", 0), 200)
			d.mu.Lock()
			left := d.queue
			d.mu.Unlock()
			for _, r := range left {
				if r.Title == gone {
					t.Fatal("移出的不是点的那首")
				}
			}
			if len(left) != c.n-1 || read(t).Playback.Current.Title != all[c.n/2+1].Title {
				t.Fatal("移出后不对")
			}
			if c.n > 5 { // a place the app was never shown
				send(row(read(t), "jump", stretchMost), 400)
				send(row(read(t), "jump", -1), 400)
			}
		})
	}
}

func jsonTrue(body []byte, key string) bool {
	var m map[string]any
	return json.Unmarshal(body, &m) == nil && m[key] == true
}
