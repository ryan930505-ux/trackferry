package api

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"io"
	"log/slog"
	"math"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"trackferry/internal/live"
	"trackferry/internal/store"
	"trackferry/internal/stream"
	"trackferry/internal/takeover"
	"trackferry/internal/xiaomi"
)

// house is a pretend home: speakers that fetch what is pushed to them.
type house struct {
	mu      sync.Mutex
	volume  map[string]int
	loud    map[string]int // the volume something was pushed at
	playing map[string]bool
	got     map[string][]byte
}

func (h *house) PlayStatus(_ context.Context, id string) (xiaomi.PlayStatus, error) {
	h.mu.Lock()
	defer h.mu.Unlock()
	p := xiaomi.PlayStatus{Volume: h.volume[id], Status: 2}
	if h.playing[id] {
		p.Status = 1
	}
	return p, nil
}
func (h *house) PlayerOp(_ context.Context, id, action string) error {
	h.mu.Lock()
	defer h.mu.Unlock()
	h.playing[id] = action == "play"
	return nil
}
func (h *house) SetVolume(_ context.Context, id string, v int) error {
	h.mu.Lock()
	defer h.mu.Unlock()
	h.volume[id] = v
	return nil
}
func (h *house) PlayURL(_ context.Context, id, _, url string) error {
	h.mu.Lock()
	h.playing[id], h.loud[id] = true, h.volume[id]
	h.mu.Unlock()
	go func() {
		resp, err := http.Get(url)
		if err != nil {
			return
		}
		defer resp.Body.Close()
		b, _ := io.ReadAll(resp.Body)
		h.mu.Lock()
		defer h.mu.Unlock()
		h.got[id] = b
	}()
	return nil
}
func (*house) Speak(context.Context, string, string) error { return nil }

func announceServer(t *testing.T) (*Server, *house, http.Handler, string) {
	t.Helper()
	s, tok := newServer(t)
	ctx := context.Background()
	cred := filepath.Join(t.TempDir(), "xiaomi.json")
	if err := os.WriteFile(cred, []byte(`{"user_id":"10001","pass_token":"made-up","device_id":"x"}`), 0o600); err != nil {
		t.Fatal(err)
	}
	log := slog.New(slog.NewTextHandler(io.Discard, nil))
	xm, err := xiaomi.NewManager(xiaomi.NewClient(xiaomi.Endpoints{Account: "http://127.0.0.1:1", Mina: "http://127.0.0.1:1"}), cred, nil, log)
	if err != nil {
		t.Fatal(err)
	}
	s.Xiaomi = xm
	if _, err := s.Store.SyncDevices(ctx, []store.DiscoveredDevice{
		{DeviceID: "d1", Name: "书房", Hardware: "LX06"}, {DeviceID: "d2", Name: "客厅", Hardware: "LX06"}, {DeviceID: "d3", Name: "车库", Hardware: "LX06"},
	}, time.Now()); err != nil {
		t.Fatal(err)
	}
	for id, mode := range map[string]string{"d1": store.ModeObserve, "d2": store.ModeObserve, "d3": store.ModeOff} {
		if _, err := s.Store.SetDeviceMode(ctx, id, mode); err != nil {
			t.Fatal(err)
		}
	}
	var h http.Handler
	front := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { h.ServeHTTP(w, r) }))
	t.Cleanup(front.Close)
	s.Stream = stream.New(front.URL, s.Config.MusicDir)
	sp := &house{volume: map[string]int{"d1": 30, "d2": 55}, loud: map[string]int{}, playing: map[string]bool{}, got: map[string][]byte{}}
	s.Engine = takeover.New(sp, s.Store, log, takeover.DefaultTiming)
	s.Dispatcher = &takeover.Dispatcher{Live: live.New(), Name: func(id string) string { return id }, Engine: s.Engine, Store: s.Store, Streams: s.Stream, Log: log}
	h = s.Handler()
	return s, sp, h, tok
}

func speech(d time.Duration, amp float64) []byte {
	const rate = 24000
	n := int(d.Seconds() * rate)
	le := binary.LittleEndian
	b := make([]byte, 44, 44+2*n)
	copy(b, "RIFF")
	copy(b[8:], "WAVEfmt ")
	le.PutUint32(b[4:], uint32(36+2*n))
	le.PutUint32(b[16:], 16)
	le.PutUint16(b[20:], 1)
	le.PutUint16(b[22:], 1)
	le.PutUint32(b[24:], rate)
	le.PutUint32(b[28:], 2*rate)
	le.PutUint16(b[32:], 2)
	le.PutUint16(b[34:], 16)
	copy(b[36:], "data")
	le.PutUint32(b[40:], uint32(2*n))
	for i := range n {
		b = le.AppendUint16(b, uint16(int16(amp*32767*math.Sin(float64(i)*0.1))))
	}
	return b
}

func ask(t *testing.T, h http.Handler, method, path, token string, body []byte) (int, map[string]any) {
	t.Helper()
	req := httptest.NewRequest(method, path, bytes.NewReader(body))
	req.Header.Set("Authorization", "Bearer "+token)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	var out map[string]any
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatalf("%s %s: %q", method, path, rec.Body.String())
	}
	return rec.Code, out
}

func finished(t *testing.T, h http.Handler, path, token string) []any {
	t.Helper()
	for end := time.Now().Add(20 * time.Second); time.Now().Before(end); time.Sleep(50 * time.Millisecond) {
		if code, v := ask(t, h, "GET", path, token, nil); code != http.StatusOK {
			t.Fatal(code, v)
		} else if v["done"] == true {
			return v["targets"].([]any)
		}
	}
	t.Fatal("never finished")
	return nil
}

func TestAnnounceReachesEverySpeaker(t *testing.T) {
	t.Parallel()
	_, sp, h, tok := announceServer(t)
	code, v := ask(t, h, "GET", "/api/announce", tok, nil)
	if code != http.StatusOK || len(v["speakers"].([]any)) != 2 || v["unavailable"] != "" {
		t.Fatal(code, v)
	}
	code, v = ask(t, h, "POST", "/api/announce?device=d1&device=d2&device=d1&volume=60&chime=0", tok, speech(500*time.Millisecond, 0.2))
	if code != http.StatusAccepted || len(v["targets"].([]any)) != 2 {
		t.Fatal(code, v)
	}
	for _, x := range finished(t, h, "/api/announce/"+v["id"].(string), tok) {
		if x.(map[string]any)["state"] != announceDone {
			t.Fatal(x)
		}
	}
	sp.mu.Lock()
	defer sp.mu.Unlock()
	if sp.volume["d1"] != 30 || sp.volume["d2"] != 55 || sp.loud["d1"] != 60 || sp.loud["d2"] != 60 {
		t.Fatal(sp.volume, sp.loud)
	}
	if !bytes.HasPrefix(sp.got["d1"], []byte("RIFF")) || !bytes.Equal(sp.got["d1"], sp.got["d2"]) || sp.playing["d1"] {
		t.Fatal("not the same recording on both, or still on")
	}
}

// A model that takes nothing but MP3 gets MP3, also without ffmpeg.
func TestAnnounceAsMP3(t *testing.T) {
	t.Parallel()
	s, sp, h, tok := announceServer(t)
	ctx := context.Background()
	if _, err := s.Store.SyncDevices(ctx, []store.DiscoveredDevice{{DeviceID: "d1", Name: "书房", Hardware: "L05B"}, {DeviceID: "d2", Name: "客厅", Hardware: "LX06"}}, time.Now()); err != nil {
		t.Fatal(err)
	}
	_, v := ask(t, h, "POST", "/api/announce?device=d1&device=d2&chime=0", tok, speech(500*time.Millisecond, 0.2))
	for _, x := range finished(t, h, "/api/announce/"+v["id"].(string), tok) {
		if x.(map[string]any)["state"] != announceDone {
			t.Fatal(x)
		}
	}
	sp.mu.Lock()
	defer sp.mu.Unlock()
	if a, b := sp.got["d1"], sp.got["d2"]; len(a) < 2 || a[0] != 0xff || !bytes.HasPrefix(b, []byte("RIFF")) {
		t.Fatal("wrong formats")
	}
}

func TestAnnounceCanBeStopped(t *testing.T) {
	t.Parallel()
	_, sp, h, tok := announceServer(t)
	code, v := ask(t, h, "POST", "/api/announce?device=d1", tok, speech(20*time.Second, 0.2))
	if code != http.StatusAccepted {
		t.Fatal(code, v)
	}
	path := "/api/announce/" + v["id"].(string)
	if code, v = ask(t, h, "DELETE", path, tok, nil); code != http.StatusOK {
		t.Fatal(code, v)
	}
	if x := finished(t, h, path, tok)[0].(map[string]any); x["state"] != announceCancelled {
		t.Fatal(x)
	}
	if p, _ := sp.PlayStatus(context.Background(), "d1"); p.Playing() {
		t.Fatal("still on")
	}
}

func TestAnnounceRefuses(t *testing.T) {
	t.Parallel()
	_, _, h, tok := announceServer(t)
	good := speech(time.Second, 0.2)
	for _, c := range []struct {
		query string
		body  []byte
		kind  string
	}{
		{"", good, "no_speakers"}, {"device=nobody", good, "no_device"}, {"device=d3", good, "device_off"},
		{"device=d1&volume=101", good, "bad_volume"}, {"device=d1", []byte("hello"), "bad_audio"},
		{"device=d1", speech(100*time.Millisecond, 0.2), "bad_audio"}, {"device=d1", speech(time.Second, 0), "bad_audio"},
		{"device=d1", make([]byte, 13<<20), "too_long"},
	} {
		if code, v := ask(t, h, "POST", "/api/announce?"+c.query, tok, c.body); code < 400 || v["error"] != c.kind {
			t.Errorf("%s: %d %v", c.query, code, v)
		}
	}
	if code, _ := ask(t, h, "GET", "/api/announce/0123", tok, nil); code != http.StatusNotFound {
		t.Error(code)
	}
}

// lan is an address of this machine in a private network: the only ones that can be allowed.
func lan(t *testing.T) string {
	addrs, _ := net.InterfaceAddrs()
	for _, a := range addrs {
		if n, ok := a.(*net.IPNet); ok && n.IP.To4() != nil && n.IP.IsPrivate() {
			return n.IP.String()
		}
	}
	t.Skip("this machine has no private address")
	return ""
}

func pushOn(t *testing.T, h http.Handler, tok, settings string) string {
	t.Helper()
	if code, v := ask(t, h, "PUT", "/api/push/settings", tok, []byte(settings)); code != http.StatusOK {
		t.Fatal(code, v)
	}
	_, v := ask(t, h, "POST", "/api/push/settings/token", tok, nil)
	return v["token"].(string)
}

func TestPushTokenOpensOnlyPushing(t *testing.T) {
	t.Parallel()
	s, _, h, tok := announceServer(t)
	if code, _ := ask(t, h, "GET", "/api/push/speakers", tok, nil); code != http.StatusNotFound {
		t.Fatal("on without being turned on", code)
	}
	key := pushOn(t, h, tok, `{"enabled":true,"speakers":["d1"]}`)
	if code, v := ask(t, h, "GET", "/api/push/speakers", key, nil); code != http.StatusOK || len(v["speakers"].([]any)) != 1 {
		t.Fatal(code, v)
	}
	for _, path := range []string{"/api/status", "/api/announce", "/api/push/settings", "/api/devices"} {
		if code, _ := ask(t, h, "GET", path, key, nil); code != http.StatusUnauthorized {
			t.Errorf("%s: %d", path, code)
		}
	}
	if code, _ := ask(t, h, "GET", "/api/push/speakers", tok, nil); code != http.StatusUnauthorized {
		t.Error("the admin token pushes", code)
	}
	all, _ := s.Store.AllSettings(context.Background())
	for k, v := range all {
		if strings.Contains(v, key) || strings.HasPrefix(k, "push.") && portableSetting(k, v) {
			t.Error("the token is stored or exported", k)
		}
	}
	old := key
	if key = pushOn(t, h, tok, `{"enabled":true}`); key == old {
		t.Fatal("same token")
	}
	if code, _ := ask(t, h, "GET", "/api/push/speakers", old, nil); code != http.StatusUnauthorized {
		t.Error("the old token still works", code)
	}
}

func TestPushRefuses(t *testing.T) {
	t.Parallel()
	_, _, h, tok := announceServer(t)
	key := pushOn(t, h, tok, `{"enabled":true,"speakers":["d1"]}`)
	for _, c := range []struct{ body, kind string }{
		{`{"speakers":["d1"],"url":"http://127.0.0.1:1/a.mp3","mode":"interrupt"}`, "private_address"},
		{`{"speakers":["d1"],"url":"http://192.168.0.1/a.mp3","mode":"play"}`, "private_address"},
		{`{"speakers":["d1"],"url":"http://169.254.169.254/a","mode":"play"}`, "private_address"},
		{`{"speakers":["d1"],"url":"file:///etc/passwd","mode":"play"}`, "bad_url"},
		{`{"speakers":["d2"],"url":"http://example.com/a.mp3","mode":"play"}`, "no_device"},
		{`{"speakers":[],"url":"http://example.com/a.mp3","mode":"play"}`, "no_speakers"},
		{`{"speakers":["d1"],"url":"http://example.com/a.mp3","mode":"loud"}`, "bad_mode"},
		{`{"speakers":["d1"],"url":"http://example.com/a.mp3","mode":"play","volume":90}`, "bad_volume"},
	} {
		if code, v := ask(t, h, "POST", "/api/push", key, []byte(c.body)); code < 400 || v["error"] != c.kind {
			t.Errorf("%s: %d %v", c.body, code, v)
		}
	}
	for _, bad := range []string{`{"max_volume":101}`, `{"quiet_from":"25:00","quiet_to":"07:00"}`, `{"quiet_from":"23:00"}`, `{"hosts":["127.0.0.1:80"]}`, `{"speakers":["gone"]}`} {
		if code, _ := ask(t, h, "PUT", "/api/push/settings", tok, []byte(bad)); code != http.StatusBadRequest {
			t.Errorf("%s: %d", bad, code)
		}
	}
}

func TestPushFromAnAllowedAddress(t *testing.T) {
	t.Parallel()
	_, sp, h, tok := announceServer(t)
	l, err := net.Listen("tcp", net.JoinHostPort(lan(t), "0"))
	if err != nil {
		t.Skip(err)
	}
	clip := speech(500*time.Millisecond, 0.3)
	src := &httptest.Server{Listener: l, Config: &http.Server{Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.ServeContent(w, r, "a.wav", time.Time{}, bytes.NewReader(clip))
	})}}
	src.Start()
	defer src.Close()
	body := func(mode string) []byte {
		return []byte(`{"speakers":["书房"],"url":"` + src.URL + `/a.wav?key=secret","title":"门铃","mode":"` + mode + `"}`)
	}
	key := pushOn(t, h, tok, `{"enabled":true}`)
	if code, v := ask(t, h, "POST", "/api/push", key, body("interrupt")); v["error"] != "private_address" {
		t.Fatal(code, v)
	}
	key = pushOn(t, h, tok, `{"enabled":true,"max_volume":20,"hosts":["`+l.Addr().String()+`"]}`)
	code, v := ask(t, h, "POST", "/api/push", key, body("interrupt"))
	if code != http.StatusAccepted {
		t.Fatal(code, v)
	}
	if x := finished(t, h, "/api/push/jobs/"+v["id"].(string), key)[0].(map[string]any); x["state"] != announceDone {
		t.Fatal(x)
	}
	sp.mu.Lock()
	if sp.loud["d1"] != 20 || sp.volume["d1"] != 30 || !bytes.Equal(sp.got["d1"], clip) {
		t.Error(sp.loud, sp.volume, len(sp.got["d1"]))
	}
	delete(sp.got, "d1")
	sp.mu.Unlock()

	if code, v = ask(t, h, "POST", "/api/push", key, body("play")); code != http.StatusAccepted || v["duration_ms"].(float64) != 500 {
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
}

func TestQuietHours(t *testing.T) {
	t.Parallel()
	at := func(h, m int) time.Time { return time.Date(2026, 1, 2, h, m, 0, 0, time.UTC) }
	night, noon := pushConfig{QuietFrom: "23:00", QuietTo: "07:00"}, pushConfig{QuietFrom: "12:00", QuietTo: "14:00"}
	for _, c := range []struct {
		c    pushConfig
		t    time.Time
		want bool
	}{{night, at(23, 0), true}, {night, at(3, 0), true}, {night, at(7, 0), false}, {night, at(22, 59), false}, {noon, at(13, 0), true}, {noon, at(14, 0), false}, {pushConfig{}, at(3, 0), false}} {
		if got := c.c.quiet(c.t); got != c.want {
			t.Error(c.c, c.t, got)
		}
	}
}
