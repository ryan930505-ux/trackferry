package store

import (
	"cmp"
	"context"
	"database/sql"
	"errors"
	"path/filepath"
	"testing"
	"time"
)

type speakerRefs struct {
	alarm Alarm
	pair  StereoPair
}

func openTest(t *testing.T) *Store {
	t.Helper()
	s, err := Open(t.Context(), filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { s.Close() })
	return s
}

func must(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}

func syncOf(t *testing.T, s *Store, at time.Time, found ...DiscoveredDevice) SyncResult {
	t.Helper()
	for i := range found {
		found[i].Account = cmp.Or(found[i].Account, "home")
	}
	res, err := s.SyncDevices(t.Context(), found, at)
	must(t, err)
	return res
}

// refer gives a speaker everything that can point at one.
func refer(t *testing.T, s *Store, id, peer string) (r speakerRefs) {
	t.Helper()
	ctx, now := t.Context(), time.Now()
	_, err := s.SetDeviceMode(ctx, id, ModeTakeover)
	must(t, err)
	must(t, s.SetDeviceHush(ctx, id, "wait"))
	must(t, s.SetDeviceRouteLearned(ctx, id, RouteAway, 2))
	must(t, s.SetDevicePlayAPILearned(ctx, id, PlayAPIURL, 1))
	r.alarm, err = s.CreateAlarm(ctx, Alarm{Name: "早安", Enabled: true, DeviceID: id, RepeatKind: "once", SourceKind: "favorites", SourceRef: "{}"}, now)
	must(t, err)
	r.pair, err = s.SaveStereoPair(ctx, StereoPair{Name: "客厅", LeadDeviceID: id, PeerDeviceID: peer, PlayAPI: "url", Verified: true}, now)
	must(t, err)
	must(t, s.SetAlarmGrants(ctx, 1, []string{id}))
	must(t, s.SetPendingVolume(ctx, id, 30, now))
	must(t, s.SetSetting(ctx, SettingPlayMode+id, "shuffle"))
	must(t, s.SetSetting(ctx, SettingPushConfig, `{"enabled":true,"speakers":["`+id+`"],"max_volume":40,"hosts":[]}`))
	if ok, err := s.AddCommand(ctx, &Command{DeviceID: id, RequestKey: "r1", Query: "播放晴天", UpstreamMS: 1, SeenMS: now.UnixMilli(), IntentKind: "song", Stage: StageObserved}); !ok || err != nil {
		t.Fatal(ok, err)
	}
	must(t, s.StartRun(ctx, &TakeoverRun{DeviceID: id, Kind: "push", Source: "晴天", StartedMS: now.UnixMilli(), Steps: []Step{}}))
	return r
}

func count(t *testing.T, s *Store, q string, args ...any) (n int) {
	t.Helper()
	must(t, s.rd.QueryRowContext(t.Context(), q, args...).Scan(&n))
	return n
}

func seedUser(t *testing.T, s *Store) {
	t.Helper()
	must(t, s.SetAdminCredential(t.Context(), AdminCredential{Hash: []byte("h"), Salt: []byte("s"), Iterations: 1}, true))
}

func TestDeleteDeviceClearsReferencesAndKeepsHistory(t *testing.T) {
	t.Parallel()
	s, ctx, now := openTest(t), t.Context(), time.Now()
	seedUser(t, s)
	old := DiscoveredDevice{DeviceID: "old", Name: "音箱", Alias: "客厅", Hardware: "L05C", MiotDID: "11", Presence: "online"}
	peer := DiscoveredDevice{DeviceID: "peer", Name: "音箱", Hardware: "L05C", MiotDID: "12", Presence: "online"}
	syncOf(t, s, now, old, peer)
	r := refer(t, s, "old", "peer")

	if err := s.DeleteDevice(ctx, "old", time.Time{}, now, nil); !errors.Is(err, ErrInAccount) {
		t.Fatalf("in the account: %v", err)
	}
	if err := s.DeleteDevice(ctx, "nobody", time.Time{}, now, nil); !errors.Is(err, ErrNotFound) {
		t.Fatalf("unknown: %v", err)
	}
	if _, err := s.StereoPairByID(ctx, r.pair.ID); err != nil {
		t.Fatalf("a refused deletion changed something: %v", err)
	}

	syncOf(t, s, now, peer)
	must(t, s.DeleteDevice(ctx, "old", time.Time{}, now, nil))
	for _, q := range []string{
		"SELECT COUNT(*) FROM devices WHERE device_id = ?", "SELECT COUNT(*) FROM alarms WHERE device_id = ?",
		"SELECT COUNT(*) FROM alarm_grants WHERE device_id = ?", "SELECT COUNT(*) FROM pending_volume WHERE device_id = ?",
		"SELECT COUNT(*) FROM stereo_pairs WHERE lead_device_id = ?", "SELECT COUNT(*) FROM settings WHERE key = 'play.mode.' || ?",
	} {
		if n := count(t, s, q, "old"); n != 0 {
			t.Errorf("%s: %d left", q, n)
		}
	}
	// 只允许推到这一台时，删掉后不能变成“所有音箱都能推”。
	if v, _ := s.Setting(ctx, SettingPushConfig); v != `{"enabled":false,"hosts":[],"max_volume":40,"speakers":[]}` {
		t.Errorf("push config %s", v)
	}
	cmds, err := s.Commands(ctx, "", 0, 10)
	if err != nil || len(cmds) != 1 || cmds[0].DeviceName != "客厅" || cmds[0].DeviceID != "old" {
		t.Fatalf("history %+v %v", cmds, err)
	}
	runs, err := s.Runs(ctx, 10)
	if err != nil || len(runs) != 1 || runs[0].DeviceName != "客厅" {
		t.Fatalf("runs %+v %v", runs, err)
	}

	// 以后又回到账号里：是一台新音箱。
	if res := syncOf(t, s, now, old, peer); res.Added != 1 || len(res.Rejoined) != 0 {
		t.Fatalf("back again: %+v", res)
	}
	d, err := s.Device(ctx, "old")
	if err != nil || d.Mode != ModeOff || d.Hush != "" || d.RouteLearned != "" {
		t.Fatalf("back again: %+v %v", d, err)
	}
}

func TestSpeakerLeftOutOnceKeepsEverything(t *testing.T) {
	t.Parallel()
	s, ctx, now := openTest(t), t.Context(), time.Now()
	seedUser(t, s)
	a := DiscoveredDevice{DeviceID: "a", Name: "音箱", Hardware: "L05C", MiotDID: "11", Presence: "online"}
	b := DiscoveredDevice{DeviceID: "b", Name: "音箱", Hardware: "L05C", MiotDID: "12", Presence: "online"}
	syncOf(t, s, now, a, b)
	r := refer(t, s, "a", "b")
	if res := syncOf(t, s, now, b); res.Missing != 1 || len(res.Rejoined) != 0 {
		t.Fatalf("%+v", res)
	}
	syncOf(t, s, now, a, b)
	d, err := s.Device(ctx, "a")
	if err != nil || !d.InAccount || d.Mode != ModeTakeover || d.Hush != "wait" {
		t.Fatalf("%+v %v", d, err)
	}
	if got, err := s.Alarm(ctx, r.alarm.ID); err != nil || !got.Enabled || got.DeviceID != "a" {
		t.Fatalf("%+v %v", got, err)
	}
	if _, err := s.StereoPairByID(ctx, r.pair.ID); err != nil {
		t.Fatal(err)
	}
}

func TestSameHardwareLinkedAgainTakesItsSettings(t *testing.T) {
	t.Parallel()
	s, ctx, now := openTest(t), t.Context(), time.Now()
	seedUser(t, s)
	peer := DiscoveredDevice{DeviceID: "peer", Name: "音箱", Hardware: "L05C", MiotDID: "12"}
	syncOf(t, s, now, DiscoveredDevice{DeviceID: "old", Name: "音箱", Hardware: "L05C", MiotDID: "11"}, peer)
	r := refer(t, s, "old", "peer")
	res := syncOf(t, s, now.Add(time.Hour), DiscoveredDevice{DeviceID: "new", Name: "音箱", Hardware: "L05C", MiotDID: "11"}, peer)
	if res.Rejoined["old"] != "new" || res.Added != 1 {
		t.Fatalf("%+v", res)
	}
	if _, err := s.Device(ctx, "old"); !errors.Is(err, ErrNotFound) {
		t.Fatalf("old still there: %v", err)
	}
	d, err := s.Device(ctx, "new")
	if err != nil || d.Mode != ModeTakeover || d.Hush != "wait" || d.RouteLearned != RouteAway || d.PlayAPILearned != PlayAPIURL {
		t.Fatalf("%+v %v", d, err)
	}
	if a, err := s.Alarm(ctx, r.alarm.ID); err != nil || a.DeviceID != "new" || !a.Enabled {
		t.Fatalf("%+v %v", a, err)
	}
	if p, err := s.StereoPairByID(ctx, r.pair.ID); err != nil || p.LeadDeviceID != "new" || !p.Verified {
		t.Fatalf("%+v %v", p, err)
	}
	if v, _ := s.Setting(ctx, SettingPlayMode+"new"); v != "shuffle" {
		t.Fatalf("play mode %q", v)
	}
	if v, _ := s.Setting(ctx, SettingPushConfig); v != `{"enabled":true,"hosts":[],"max_volume":40,"speakers":["new"]}` {
		t.Fatalf("push config %s", v)
	}
	if v, ok, _ := s.PendingVolume(ctx, "new"); !ok || v != 30 {
		t.Fatalf("pending volume %d %v", v, ok)
	}
	if n := count(t, s, "SELECT COUNT(*) FROM alarm_grants"); n != 0 {
		t.Fatalf("grants came along: %d", n)
	}
	if cmds, err := s.Commands(ctx, "new", 0, 10); err != nil || len(cmds) != 1 {
		t.Fatalf("%+v %v", cmds, err)
	}

	// 又绑定了一次：编号沿着走到最新的那台。
	syncOf(t, s, now.Add(2*time.Hour), DiscoveredDevice{DeviceID: "newer", Name: "音箱", Hardware: "L05C", MiotDID: "11"}, peer)
	if m, err := s.MovedDevices(ctx); err != nil || m["old"] != "newer" || m["new"] != "newer" {
		t.Fatalf("%v %v", m, err)
	}
}

// 新记录第一次没带标识，之后才补上：没人动过就完整搬过去，动过就两条都留着。
func TestIdentityArrivingLaterMovesOnlyOntoAnUntouchedSpeaker(t *testing.T) {
	t.Parallel()
	mk := func(id, did string) DiscoveredDevice {
		return DiscoveredDevice{DeviceID: id, Name: "音箱", Hardware: "M03A", Model: "m", MiotDID: did}
	}
	for name, touch := range map[string]func(*testing.T, *Store){
		"没动过": nil,
		"改了模式": func(t *testing.T, s *Store) {
			_, err := s.SetDeviceMode(t.Context(), "new", ModeObserve)
			must(t, err)
		},
		"关了转码": func(t *testing.T, s *Store) { must(t, s.SetDeviceMP3(t.Context(), "new", false)) },
		"建了闹钟": func(t *testing.T, s *Store) {
			_, err := s.CreateAlarm(t.Context(), Alarm{Name: "午睡", DeviceID: "new", RepeatKind: "once", SourceKind: "favorites", SourceRef: "{}"}, time.Now())
			must(t, err)
		},
		"组了立体声": func(t *testing.T, s *Store) {
			_, err := s.SaveStereoPair(t.Context(), StereoPair{Name: "书房", LeadDeviceID: "new", PeerDeviceID: "third", PlayAPI: "url"}, time.Now())
			must(t, err)
		},
		"授权了闹钟":  func(t *testing.T, s *Store) { must(t, s.SetAlarmGrants(t.Context(), 1, []string{"new"})) },
		"选了播放模式": func(t *testing.T, s *Store) { must(t, s.SetSetting(t.Context(), SettingPlayMode+"new", "one")) },
		"允许推送": func(t *testing.T, s *Store) {
			must(t, s.SetSetting(t.Context(), SettingPushConfig, `{"enabled":true,"speakers":["old","new"]}`))
		},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			s, ctx, now := openTest(t), t.Context(), time.Now()
			seedUser(t, s)
			peer, third := mk("peer", "12"), mk("third", "13")
			syncOf(t, s, now, mk("old", "11"), peer, third)
			r := refer(t, s, "old", "peer")
			syncOf(t, s, now.Add(time.Minute), mk("new", ""), peer, third)
			if touch != nil {
				touch(t, s)
			}
			before, err := s.Device(ctx, "new")
			must(t, err)
			res := syncOf(t, s, now.Add(2*time.Minute), mk("new", "11"), peer, third)
			d, err := s.Device(ctx, "new")
			must(t, err)
			a, err := s.Alarm(ctx, r.alarm.ID)
			must(t, err)
			if touch == nil {
				if res.Rejoined["old"] != "new" || d.Mode != ModeTakeover || d.Hush != "wait" || a.DeviceID != "new" || !a.Enabled {
					t.Fatalf("%+v %+v %+v", res, d, a)
				}
				return
			}
			if old, err := s.Device(ctx, "old"); err != nil || old.Mode != ModeTakeover {
				t.Fatalf("old record: %+v %v", old, err)
			}
			if len(res.Rejoined) != 0 || d.Mode != before.Mode || d.Hush != "" || a.DeviceID != "old" || !a.Enabled {
				t.Fatalf("%+v %+v %+v", res, d, a)
			}
		})
	}
}

func TestLookalikesAreNeverMerged(t *testing.T) {
	t.Parallel()
	old := DiscoveredDevice{DeviceID: "old", Name: "音箱", Alias: "客厅", Hardware: "L05C", Model: "m", MiotDID: "11"}
	with := func(f func(*DiscoveredDevice)) DiscoveredDevice {
		d := old
		d.DeviceID = "new"
		f(&d)
		return d
	}
	same := with(func(*DiscoveredDevice) {})
	other := with(func(d *DiscoveredDevice) { d.DeviceID = "new2" })
	did := func(v string) DiscoveredDevice { return with(func(d *DiscoveredDevice) { d.MiotDID = v }) }
	oldDID := func(v string) DiscoveredDevice { d := old; d.MiotDID = v; return d }
	for name, c := range map[string]struct{ before, after []DiscoveredDevice }{
		"同名同型号":    {[]DiscoveredDevice{old}, []DiscoveredDevice{did("22")}},
		"没给编号":     {[]DiscoveredDevice{old}, []DiscoveredDevice{did("")}},
		"都没有编号":    {[]DiscoveredDevice{oldDID("")}, []DiscoveredDevice{did("")}},
		"编号是零":     {[]DiscoveredDevice{oldDID("0")}, []DiscoveredDevice{did("0")}},
		"编号是空格":    {[]DiscoveredDevice{oldDID(" ")}, []DiscoveredDevice{did(" ")}},
		"硬件型号不同":   {[]DiscoveredDevice{old}, []DiscoveredDevice{with(func(d *DiscoveredDevice) { d.Hardware = "LX06" })}},
		"产品型号不同":   {[]DiscoveredDevice{old}, []DiscoveredDevice{with(func(d *DiscoveredDevice) { d.Model = "m2" })}},
		"换了小米账号":   {[]DiscoveredDevice{old}, []DiscoveredDevice{with(func(d *DiscoveredDevice) { d.Account = "work" })}},
		"两台报同一编号":  {[]DiscoveredDevice{old}, []DiscoveredDevice{same, other}},
		"一台报两个编号":  {[]DiscoveredDevice{old}, []DiscoveredDevice{did("22"), same}},
		"一台报两个编号反": {[]DiscoveredDevice{old}, []DiscoveredDevice{same, did("22")}},
		"两条旧记录":    {[]DiscoveredDevice{old, other}, []DiscoveredDevice{same}},
		"原本同在账号里":  {[]DiscoveredDevice{old, same}, []DiscoveredDevice{same}},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			s, now := openTest(t), time.Now()
			syncOf(t, s, now, c.before...)
			_, err := s.SetDeviceMode(t.Context(), "old", ModeTakeover)
			must(t, err)
			if res := syncOf(t, s, now.Add(time.Minute), c.after...); len(res.Rejoined) != 0 {
				t.Fatalf("%+v", res)
			}
			if d, err := s.Device(t.Context(), "old"); err != nil || d.InAccount || d.Mode != ModeTakeover {
				t.Fatalf("%+v %v", d, err)
			}
			if d, err := s.Device(t.Context(), "new"); err != nil || d.Mode != ModeOff {
				t.Fatalf("%+v %v", d, err)
			}
		})
	}
}

// 推送名单里同一台写了两次，删除后不能剩一条，也不能还开着。
func TestDeleteDeviceClearsRepeatedPushEntries(t *testing.T) {
	t.Parallel()
	s, ctx, now := openTest(t), t.Context(), time.Now()
	old, other := DiscoveredDevice{DeviceID: "old"}, DiscoveredDevice{DeviceID: "other"}
	syncOf(t, s, now, old, other)
	must(t, s.SetSetting(ctx, SettingPushConfig, `{"enabled":true,"speakers":["old","old"]}`))
	syncOf(t, s, now, other)
	must(t, s.DeleteDevice(ctx, "old", time.Time{}, now, nil))
	if v, _ := s.Setting(ctx, SettingPushConfig); v != `{"enabled":false,"speakers":[]}` {
		t.Fatalf("push config %s", v)
	}
}

// 小米说账号里一台都没有时可以删最后一台；那之后又同步到的不行。库外的部分没清掉，就什么都不删。
func TestDeleteDeviceFromAnEmptyAccount(t *testing.T) {
	t.Parallel()
	s, ctx, now := openTest(t), t.Context(), time.Now()
	d := DiscoveredDevice{DeviceID: "last", Hardware: "L05C"}
	syncOf(t, s, now, d)
	if err := s.DeleteDevice(ctx, "last", now.Add(-time.Second), now, nil); !errors.Is(err, ErrInAccount) {
		t.Fatalf("seen again after the empty list: %v", err)
	}
	full := errors.New("disk full")
	if err := s.DeleteDevice(ctx, "last", now.Add(time.Second), now, func() error { return full }); !errors.Is(err, full) {
		t.Fatal(err)
	}
	if _, err := s.Device(ctx, "last"); err != nil {
		t.Fatalf("a failed deletion removed it: %v", err)
	}
	must(t, s.DeleteDevice(ctx, "last", now.Add(time.Second), now, nil))
	if _, err := s.Device(ctx, "last"); !errors.Is(err, ErrNotFound) {
		t.Fatal(err)
	}
}

// 从第 32 号迁移的库升级：旧音箱、设置和历史都在，删除后历史仍有名字。
func TestUpgradeAddsRemovedDevices(t *testing.T) {
	t.Parallel()
	ctx, path := context.Background(), filepath.Join(t.TempDir(), "old.db")
	raw, err := sql.Open("sqlite", "file:"+path+"?_pragma=foreign_keys(ON)")
	must(t, err)
	raw.SetMaxOpenConns(1)
	_, err = raw.Exec(`CREATE TABLE schema_migrations (version INTEGER PRIMARY KEY, name TEXT NOT NULL, applied_at TEXT NOT NULL)`)
	must(t, err)
	migs, err := loadMigrations()
	must(t, err)
	for _, m := range migs {
		if m.version <= 32 {
			must(t, (&Store{db: raw}).apply(ctx, m))
		}
	}
	at := ts(time.Now())
	_, err = raw.Exec(`INSERT INTO devices(device_id, name, presence, mode, first_seen_at, last_seen_at, in_account) VALUES ('old', '旧音箱', 'online', 'takeover', ?, ?, 0)`, at, at)
	must(t, err)
	_, err = raw.Exec(`INSERT INTO takeover_runs(device_id, kind, source, started_ms) VALUES ('old', 'test', '提示音', 1)`)
	must(t, err)
	must(t, raw.Close())

	s, err := Open(ctx, path)
	must(t, err)
	defer s.Close()
	if d, err := s.Device(ctx, "old"); err != nil || d.Mode != ModeTakeover || d.InAccount {
		t.Fatalf("%+v %v", d, err)
	}
	must(t, s.DeleteDevice(ctx, "old", time.Time{}, time.Now(), nil))
	if runs, err := s.Runs(ctx, 10); err != nil || len(runs) != 1 || runs[0].DeviceName != "旧音箱" {
		t.Fatalf("%+v %v", runs, err)
	}
}
