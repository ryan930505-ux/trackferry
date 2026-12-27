package api

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strconv"
	"sync/atomic"
	"testing"
	"time"

	"trackferry/internal/aimode"
	"trackferry/internal/alarm"
	"trackferry/internal/store"
	"trackferry/internal/takeover"
	"trackferry/internal/xiaomi"
)

// account 是一个假的小米账号：list 是设备列表接口返回的 data，空串表示接口出错，expired 表示登录已失效。
type account struct {
	list  atomic.Value
	calls atomic.Int32
}

func linkAccount(t *testing.T, s *Server, list string) *account {
	t.Helper()
	a := &account{}
	a.list.Store(list)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		a.calls.Add(1)
		v := a.list.Load().(string)
		switch {
		case v == "":
			w.WriteHeader(http.StatusServiceUnavailable)
			return
		case v == expired && r.URL.Path == "/pass/serviceLogin":
			fmt.Fprint(w, `{"code":70016,"desc":"模拟"}`)
			return
		case v == expired:
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		fmt.Fprintf(w, `{"code":0,"data":%s}`, v)
	}))
	t.Cleanup(srv.Close)
	cred := filepath.Join(t.TempDir(), "xiaomi.json")
	sess, err := json.Marshal(xiaomi.Session{UserID: "10001", PassToken: "made-up", ServiceToken: "made-up", ObtainedAt: time.Now()})
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(cred, sess, 0o600); err != nil {
		t.Fatal(err)
	}
	sink := func(ctx context.Context, found []xiaomi.Device) error {
		devs := []store.DiscoveredDevice{}
		for _, d := range found {
			devs = append(devs, store.DiscoveredDevice{DeviceID: d.DeviceID, Name: d.DeviceID, Hardware: "LX06", Presence: "online", Account: d.Account})
		}
		_, err := s.Store.SyncDevices(ctx, devs, time.Now())
		return err
	}
	s.Xiaomi, err = xiaomi.NewManager(xiaomi.NewClient(xiaomi.Endpoints{Account: srv.URL, Mina: srv.URL}), cred, sink, s.Log)
	if err != nil {
		t.Fatal(err)
	}
	return a
}

func removeSpeaker(h http.Handler, tok, id string) (int, string) {
	req := httptest.NewRequest(http.MethodDelete, "/api/devices/"+id, nil)
	req.Header.Set("Authorization", "Bearer "+tok)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	var body struct{ Error string }
	_ = json.Unmarshal(rec.Body.Bytes(), &body)
	return rec.Code, body.Error
}

const onlyD2, bothSpeakers = `[{"deviceID":"d2"}]`, `[{"deviceID":"d1"},{"deviceID":"d2"}]`

const expired = "expired"

// 小米漏报一次不算离开：删除前再问一次，还在就不删；问不到也不删。没删成时什么都不变。
func TestDeleteAsksXiaomiAgain(t *testing.T) {
	t.Parallel()
	s, tok := newServer(t)
	ctx := t.Context()
	acct := linkAccount(t, s, bothSpeakers)
	aiPath := filepath.Join(t.TempDir(), "ai.json")
	if err := os.WriteFile(aiPath, []byte(`{"enabled":true,"phrase":"超级变化形态","devices":[{"id":"d1","continuous":true}]}`), 0o600); err != nil {
		t.Fatal(err)
	}
	var err error
	if s.AI, err = aimode.New(aiPath, nil, nil, s.Store.Device); err != nil {
		t.Fatal(err)
	}
	s.Alarms = alarm.NewService(s.Store, alarm.NewCalendar(t.TempDir()), s.Log)
	ringing := make(chan struct{}, 1)
	var stops atomic.Int32
	s.Alarms.StopDevice = func(context.Context, string) { stops.Add(1) }
	s.Alarms.Play = func(context.Context, store.Alarm, store.Device, int, time.Duration, func(takeover.End)) (string, error) {
		ringing <- struct{}{}
		return "模拟", nil
	}
	h := s.Handler()
	s.Xiaomi.Sync(ctx)
	if _, err := s.Store.SetDeviceMode(ctx, "d1", store.ModeTakeover); err != nil {
		t.Fatal(err)
	}
	a, err := s.Store.CreateAlarm(ctx, store.Alarm{Name: "起床", DeviceID: "d1", Enabled: true, RepeatKind: "once", SourceKind: "favorites", SourceRef: "{}", EndMode: "once"}, time.Now())
	if err != nil {
		t.Fatal(err)
	}
	if err := s.Alarms.Test(ctx, a.ID); err != nil {
		t.Fatal(err)
	}
	select {
	case <-ringing:
	case <-time.After(2 * time.Second):
		t.Fatal("没有响铃")
	}
	acct.list.Store(onlyD2)
	s.Xiaomi.Sync(ctx)

	for _, c := range []struct {
		list string
		code int
		err  string
	}{{"", http.StatusBadGateway, "not_checked"}, {`[{}]`, http.StatusBadGateway, "not_checked"}, {bothSpeakers, http.StatusConflict, "in_account"}} {
		acct.list.Store(c.list)
		if code, e := removeSpeaker(h, tok, "d1"); code != c.code || e != c.err {
			t.Fatalf("%q: %d %s", c.list, code, e)
		}
		d, err := s.Store.Device(ctx, "d1")
		if err != nil || d.Mode != store.ModeTakeover {
			t.Fatalf("%q: %+v %v", c.list, d, err)
		}
		if _, err := s.Store.Alarm(ctx, a.ID); err != nil {
			t.Fatal(err)
		}
		if v := s.AI.View().Config; !v.Enabled || len(v.Devices) != 1 || !s.Alarms.IsRinging("d1") || stops.Load() != 0 {
			t.Fatalf("%q: 没删成却变了：%+v 停铃 %d", c.list, v, stops.Load())
		}
	}

	acct.list.Store(onlyD2)
	s.Xiaomi.Sync(ctx) // 上一次核对让它回到了账号里，这次真的离开
	if code, e := removeSpeaker(h, tok, "d1"); code != http.StatusNoContent {
		t.Fatal(code, e)
	}
	if s.AI.View().Config.Enabled || len(s.Alarms.Active()) != 0 || stops.Load() != 1 {
		t.Fatalf("删除后还有残留：%+v %+v", s.AI.View().Config, s.Alarms.Active())
	}
}

// 没有登录或登录已失效时没法核对：早已不在账号里的可以删，仍标为在账号里的不行。
func TestDeleteWithoutALogin(t *testing.T) {
	t.Parallel()
	for name, lose := range map[string]func(*Server, *account) error{
		"没有登录":  func(s *Server, _ *account) error { return s.Xiaomi.Unlink() },
		"登录已失效": func(_ *Server, a *account) error { a.list.Store(expired); return nil },
	} {
		t.Run(name, func(t *testing.T) {
			s, tok := newServer(t)
			acct := linkAccount(t, s, onlyD2)
			h := s.Handler()
			s.Xiaomi.Sync(t.Context())
			if err := lose(s, acct); err != nil {
				t.Fatal(err)
			}
			if code, e := removeSpeaker(h, tok, "d2"); code != http.StatusConflict || e != "in_account" {
				t.Fatal("还在账号里的：", code, e)
			}
			if _, err := s.Store.Device(t.Context(), "d2"); err != nil {
				t.Fatal(err)
			}
			if code, e := removeSpeaker(h, tok, "d1"); code != http.StatusNoContent {
				t.Fatal("旧音箱：", code, e)
			}
		})
	}
	// 小米刚返回过空列表时，在账号里的也能点删除；这时登录失效就仍然不删。
	s, tok := newServer(t)
	acct := linkAccount(t, s, `[]`)
	s.Xiaomi.Sync(t.Context())
	acct.list.Store(expired)
	if code, e := removeSpeaker(s.Handler(), tok, "d1"); code != http.StatusConflict || e != "not_checked" {
		t.Fatal(code, e)
	}
	if _, err := s.Store.Device(t.Context(), "d1"); err != nil {
		t.Fatal(err)
	}
}

// 最后一台解绑后，小米返回空列表：音箱照旧留着，但可以手动删。
func TestDeleteTheLastSpeakerOfAnAccount(t *testing.T) {
	t.Parallel()
	s, tok := newServer(t)
	acct := linkAccount(t, s, `[{"deviceID":"d1"}]`)
	h := s.Handler()
	deletable := func() (in, can any) {
		_, body := do(t, h, "/api/devices", tok)
		d := body["devices"].([]any)[0].(map[string]any)
		return d["in_account"], d["deletable"]
	}
	s.Xiaomi.Sync(t.Context())
	calls := acct.calls.Load()
	if in, can := deletable(); in != true || can != false {
		t.Fatal(in, can)
	}
	if code, e := removeSpeaker(h, tok, "d1"); code != http.StatusConflict || e != "in_account" || acct.calls.Load() != calls {
		t.Fatal(code, e)
	}
	acct.list.Store(`[]`)
	s.Xiaomi.Sync(t.Context())
	if in, can := deletable(); in != true || can != true {
		t.Fatal(in, can)
	}
	if code, e := removeSpeaker(h, tok, "d1"); code != http.StatusNoContent {
		t.Fatal(code, e)
	}
}

// 正在放歌的音箱删掉后，不再按旧编号读状态和推歌。
func TestDeleteEndsTheSongOnIt(t *testing.T) {
	t.Parallel()
	s, sp, h, tok := announceServer(t)
	acct := linkAccount(t, s, onlyD2)
	s.Xiaomi.Sync(t.Context())
	fetched := make(chan struct{})
	close(fetched)
	if _, err := s.Engine.Start(t.Context(), takeover.Request{DeviceID: "d1", Hardware: "LX06", Kind: "push", Follows: true,
		Track: takeover.Track{URL: "http://127.0.0.1:1/s", Label: "模拟", Fetched: fetched, Duration: time.Minute, Length: time.Minute}}); err != nil {
		t.Fatal(err)
	}
	for deadline := time.Now().Add(5 * time.Second); ; time.Sleep(10 * time.Millisecond) {
		sp.mu.Lock()
		on := sp.playing["d1"]
		sp.mu.Unlock()
		if on {
			break
		}
		if time.Now().After(deadline) {
			t.Fatal("没有开始放")
		}
	}
	if code, e := removeSpeaker(h, tok, "d1"); code != http.StatusNoContent {
		t.Fatal(code, e, acct.calls.Load())
	}
	if s.Engine.Playing("d1") {
		t.Fatal("删除后还在放")
	}
}

func TestDeleteSpeakerThatLeftTheAccount(t *testing.T) {
	t.Parallel()
	s, tok := newServer(t)
	ctx := t.Context()
	linkAccount(t, s, onlyD2)
	aiPath := filepath.Join(t.TempDir(), "ai.json")
	if err := os.WriteFile(aiPath, []byte(`{"enabled":true,"phrase":"超级变化形态","devices":[{"id":"d1","continuous":true}]}`), 0o600); err != nil {
		t.Fatal(err)
	}
	var err error
	if s.AI, err = aimode.New(aiPath, nil, nil, s.Store.Device); err != nil {
		t.Fatal(err)
	}
	s.Alarms = alarm.NewService(s.Store, alarm.NewCalendar(t.TempDir()), s.Log)
	h := s.Handler()
	if _, err := s.Store.SetDeviceMode(ctx, "d1", store.ModeTakeover); err != nil {
		t.Fatal(err)
	}
	old, err := s.Store.CreateAlarm(ctx, store.Alarm{Name: "早安", Enabled: true, DeviceID: "d1", RepeatKind: "once", SourceKind: "favorites", SourceRef: "{}", EndMode: "once"}, time.Now())
	if err != nil {
		t.Fatal(err)
	}

	if rec, body := doJSON(t, h, http.MethodDelete, "/api/devices/d1", tok, nil); rec.Code != http.StatusConflict || body["error"] != "in_account" {
		t.Fatalf("still in the account: %d %v", rec.Code, body)
	}
	if v := s.AI.View(); len(v.Config.Devices) != 1 {
		t.Fatal("a refused deletion changed the AI settings")
	}

	if _, err := s.Store.SyncDevices(ctx, []store.DiscoveredDevice{{DeviceID: "d2", Name: "书房", Hardware: "LX06", Presence: "online"}}, time.Now()); err != nil {
		t.Fatal(err)
	}
	// 旧客户端不看 in_account，也不该把它当成在线、接管。库里的设置不变。
	_, body := do(t, h, "/api/devices", tok)
	for _, x := range body["devices"].([]any) {
		if d := x.(map[string]any); d["device_id"] == "d1" && (d["presence"] != "offline" || d["mode"] != "off" || d["in_account"] != false) {
			t.Fatalf("gone speaker shown as %v", d)
		}
	}
	if d, _ := s.Store.Device(ctx, "d1"); d.Mode != store.ModeTakeover {
		t.Fatalf("kept mode %q", d.Mode)
	}

	// 不能再设为闹钟目标；原来留在上面的可以关掉，也可以换一台。
	set := func(method, path, dev string, on bool) int {
		rec, _ := doJSON(t, h, method, path, tok, map[string]any{"name": "早安", "enabled": on, "device_id": dev, "hour": 7, "repeat_kind": "once", "source_kind": "favorites", "end_mode": "once"})
		return rec.Code
	}
	if c := set(http.MethodPost, "/api/alarms", "d1", true); c != http.StatusConflict {
		t.Fatalf("new alarm on a gone speaker: %d", c)
	}
	path := "/api/alarms/" + strconv.FormatInt(old.ID, 10)
	for _, step := range []struct {
		dev  string
		on   bool
		want int
	}{{"d1", false, 200}, {"d1", true, 409}, {"d2", true, 200}, {"d1", true, 409}} {
		if c := set(http.MethodPut, path, step.dev, step.on); c != step.want {
			t.Fatalf("%+v: %d", step, c)
		}
	}

	if c, _ := removeSpeaker(h, tok, "d1"); c != http.StatusNoContent {
		t.Fatalf("delete: %d", c)
	}
	if v := s.AI.View(); len(v.Config.Devices) != 0 || v.Config.Enabled {
		t.Fatalf("AI settings %+v", v.Config)
	}
	if c, _ := removeSpeaker(h, tok, "d1"); c != http.StatusNotFound {
		t.Fatalf("again: %d", c)
	}
}
