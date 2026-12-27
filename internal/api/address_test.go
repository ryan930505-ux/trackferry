package api

import (
	"cmp"
	"database/sql"
	"maps"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"trackferry/internal/store"
	"trackferry/internal/stream"
	"trackferry/internal/takeover"
)

const (
	addrHome = "http://192.168.1.10:18561"
	addrAway = "https://music.example.com"
	addrLAN  = "http://nas.local:18561"
	addrWAN  = "https://speaker.example.com"
	addrPrev = "https://old.example.com"
)

func TestSpeakerAndClientAddresses(t *testing.T) {
	t.Parallel()
	const home, away, lan, wan, prev = addrHome, addrAway, addrLAN, addrWAN, addrPrev
	const newHome = "http://192.168.1.11:18561"
	const changeIP = `{"url":"` + newHome + `"}`
	type addresses struct{ public, home, away string }
	type clients struct{ home, away string }
	type bases struct{ base, home, away string }
	dual := func(public string) map[string]string {
		return map[string]string{SettingPublicURL: public, SettingHomeURL: home, SettingAwayURL: away,
			SettingAwayClientOK: "1", SettingAwayStreamOK: "1", SettingAwayVerified: "1"}
	}
	pending := dual(lan)
	pending[SettingAwayVerified], pending[settingAwayPrevURL], pending[settingAwayPrevOK] = "", prev, "client,stream"
	clientOnly := dual("")
	clientOnly[SettingAwayStreamOK] = ""
	local := map[string]string{SettingPublicURL: lan}
	public := map[string]string{SettingPublicURL: wan}
	both := clients{home, away}
	for _, tc := range []struct {
		name               string
		seed               map[string]string
		deploy, path, body string
		saved              addresses
		client             clients
		speaker            bases
	}{
		{"都没设", nil, "", "", "", addresses{}, clients{}, bases{}},
		{"只有局域网取歌", local, "", "", "", addresses{lan, "", ""}, clients{lan, ""}, bases{lan, lan, ""}},
		{"只有公网取歌", public, "", "", "", addresses{wan, "", ""}, clients{}, bases{wan, "", wan}},
		{"取歌同在家", dual(home), "", "", "", addresses{home, home, away}, both, bases{home, home, away}},
		{"取歌同在外", dual(away), "", "", "", addresses{away, home, away}, both, bases{away, home, away}},
		{"另用局域网取歌", dual(lan), "", "", "", addresses{lan, home, away}, both, bases{lan, lan, away}},
		{"另用公网取歌", dual(wan), "", "", "", addresses{wan, home, away}, both, bases{wan, home, wan}},
		{"在外仅客户端", clientOnly, "", "", "", addresses{"", home, away}, both, bases{home, home, ""}},
		{"在外待验证", pending, "", "", "", addresses{lan, home, away}, clients{home, prev}, bases{lan, lan, prev}},
		{"只有部署地址", nil, lan, "", "", addresses{}, clients{lan, ""}, bases{lan, lan, ""}},
		{"首次保存公网取歌", nil, "", "public-url", `{"url":"` + wan + `"}`, addresses{wan, "", ""}, clients{}, bases{wan, "", wan}},
		{"保存公网取歌", pending, "", "public-url", `{"url":"` + wan + `"}`, addresses{wan, home, away}, clients{home, prev}, bases{wan, home, wan}},
		{"保存局域网取歌", dual(wan), "", "public-url", `{"url":"` + lan + `"}`, addresses{lan, home, away}, both, bases{lan, lan, away}},
		{"清空取歌", dual(wan), "", "public-url", `{"empty":true}`, addresses{"", home, away}, both, bases{home, home, away}},
		{"清空回到部署地址", dual(lan), wan, "public-url", `{"empty":true}`, addresses{"", home, away}, both, bases{wan, home, wan}},
		{"保存在家", public, "", "network/home", `{"url":"` + home + `"}`, addresses{wan, home, ""}, clients{home, ""}, bases{wan, home, wan}},
		{"取歌同在家时换IP", dual(home), "", "network/home", changeIP, addresses{newHome, newHome, away}, clients{newHome, away}, bases{newHome, newHome, away}},
		{"另填取歌时换IP", dual(lan), "", "network/home", changeIP, addresses{lan, newHome, away}, clients{newHome, away}, bases{lan, lan, away}},
		{"只有局域网取歌时换IP", local, "", "network/home", changeIP, addresses{newHome, newHome, ""}, clients{newHome, ""}, bases{newHome, newHome, ""}},
		{"只有局域网部署地址时换IP", nil, lan, "network/home", changeIP, addresses{newHome, newHome, ""}, clients{newHome, ""}, bases{newHome, newHome, ""}},
		{"清空在家", dual(lan), "", "network/home", `{"empty":true}`, addresses{lan, "", away}, clients{"", away}, bases{lan, lan, away}},
		{"保存在外", local, "", "network/away", `{"url":"` + away + `","client_ok":true,"stream_ok":true,"verified":true}`, addresses{lan, lan, away}, clients{lan, away}, bases{lan, lan, away}},
		{"只有局域网部署地址时保存在外", nil, lan, "network/away", `{"url":"` + away + `","client_ok":true,"stream_ok":true,"verified":true}`, addresses{"", lan, away}, clients{lan, away}, bases{lan, lan, away}},
		{"推断地址不存为上一条", public, "", "network/away", `{"url":"` + away + `","force_unverified":true}`, addresses{wan, "", away}, clients{"", away}, bases{wan, "", wan}},
		{"删除同取歌的在外", dual(away), "", "network/away", "", addresses{away, home, ""}, clients{home, ""}, bases{away, home, away}},
		{"删除推断的在外", public, "", "network/away", "", addresses{wan, "", ""}, clients{}, bases{wan, "", wan}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			ctx := t.Context()
			s, tok := newServer(t)
			s.Stream, s.DeployURL = stream.New("", ""), tc.deploy
			if err := s.Store.SetSettings(ctx, tc.seed); err != nil {
				t.Fatal(err)
			}
			s.SyncStreamBases(ctx)
			if tc.path != "" {
				method := "PUT"
				if tc.body == "" {
					method = "DELETE"
				}
				if r := call(s.Handler(), method, "/api/"+tc.path, tok, tc.body); r.Code != 200 {
					t.Fatal(r.Code, r.Body)
				}
			}
			cfg := s.LoadNetworkConfig(ctx)
			client := s.clientNetwork(cfg)
			if client["home_url"] != tc.client.home || client["away_url"] != tc.client.away || client["away_client_ok"] != (tc.client.away != "") {
				t.Errorf("客户端 %v，期望 %+v", client, tc.client)
			}
			if tc.path == "network/away" && tc.body == "" && (cfg.AwayURL != "" || !slices.Contains(cfg.Removed, tc.saved.public)) {
				t.Errorf("删除后又推断出在外地址或漏记删除：%+v", cfg)
			}
			if tc.path == "network/away" && tc.seed[SettingAwayURL] == "" && cfg.Prev != nil {
				t.Errorf("推断地址被存为上一条：%+v", cfg.Prev)
			}
			got, err := s.Store.AllSettings(ctx)
			if err != nil {
				t.Fatal(err)
			}
			if a := (addresses{got[SettingPublicURL], got[SettingHomeURL], got[SettingAwayURL]}); a != tc.saved {
				t.Errorf("落盘 %+v，期望 %+v", a, tc.saved)
			}
			if tc.path == "" || tc.path == "public-url" {
				unrelated := func(k, v string) bool { return !strings.HasPrefix(k, "network.") }
				before := maps.Clone(tc.seed)
				maps.DeleteFunc(before, unrelated)
				maps.DeleteFunc(got, unrelated)
				if !maps.Equal(got, before) {
					t.Errorf("连接设置被改写 %v → %v", before, got)
				}
			}
			b := tc.speaker
			if got := (bases{s.Stream.Base(), s.Stream.HomeBase(), s.Stream.AwayBase()}); got != b {
				t.Errorf("音箱 %+v，期望 %+v", got, b)
			}
			if got := s.Stream.PreferredHomeBase(); got != cmp.Or(b.home, b.base) {
				t.Errorf("投放 %q", got)
			}
			check := func(dev store.Device, route, base, alt, backup string) {
				t.Helper()
				r, p, a, q := takeover.ResolveSpeakerRoute(dev, s.Stream)
				if r != route || p != base || a != alt || q != backup {
					t.Errorf("固定 %q 记住 %q：得到 %q %q %q %q，期望 %q %q %q %q", dev.RoutePin, dev.RouteLearned, r, p, a, q, route, base, alt, backup)
				}
			}
			if b.home == "" || b.away == "" {
				for _, pin := range []string{store.RouteAuto, store.RouteHome, store.RouteAway} {
					check(store.Device{RoutePin: pin}, "", b.base, "", "")
				}
				return
			}
			check(store.Device{RoutePin: store.RouteHome, RouteLearned: store.RouteAway}, "home", b.home, "", "")
			check(store.Device{RoutePin: store.RouteAway, RouteLearned: store.RouteHome}, "away", b.away, "", "")
			check(store.Device{RouteLearned: store.RouteHome}, "home", b.home, "away", b.away)
			check(store.Device{RouteLearned: store.RouteAway}, "away", b.away, "home", b.home)
			if b.base == b.away {
				check(store.Device{}, "away", b.away, "home", b.home)
			} else {
				check(store.Device{}, "home", b.home, "away", b.away)
			}
		})
	}
}

func TestSpeakerAddressUpgrade(t *testing.T) {
	t.Parallel()
	const home, away, lan, wan, prev = addrHome, addrAway, addrLAN, addrWAN, addrPrev
	for _, tc := range []struct {
		name               string
		seed               map[string]string
		deploy, wantPublic string
	}{
		{"空库", nil, "", ""},
		{"只有部署地址", nil, wan, ""},
		{"仅取歌", map[string]string{SettingPublicURL: lan}, wan, lan},
		{"在家优先", map[string]string{SettingHomeURL: home, SettingAwayURL: away, SettingAwayStreamOK: "1", SettingPublicURL: wan}, "", home},
		{"部署地址被在家覆盖", map[string]string{SettingHomeURL: home}, wan, home},
		{"已验证在外", map[string]string{SettingAwayURL: away, SettingAwayVerified: "1", SettingAwayStreamOK: "1", settingAwayPrevURL: prev, settingAwayPrevOK: "stream"}, lan, away},
		{"未验证用上一条", map[string]string{SettingAwayURL: away, settingAwayPrevURL: prev, settingAwayPrevOK: "client,stream"}, wan, prev},
		{"未验证无上一条", map[string]string{SettingAwayURL: away, SettingAwayStreamOK: "1"}, "", away},
		{"上一条仅客户端", map[string]string{SettingAwayURL: away, SettingAwayStreamOK: "1", settingAwayPrevURL: prev, settingAwayPrevOK: "client"}, "", ""},
		{"在外仅客户端", map[string]string{SettingAwayURL: away, SettingAwayClientOK: "1", SettingAwayVerified: "1"}, "", ""},
	} {
		t.Run(tc.name, func(t *testing.T) {
			ctx := t.Context()
			path := filepath.Join(t.TempDir(), "upgrade.db")
			open := func() *store.Store {
				st, err := store.Open(ctx, path)
				if err != nil {
					t.Fatal(err)
				}
				return st
			}
			// 第 32 号迁移只改设置。在空库撤掉这一条迁移记录，填入旧值再按正式启动路径打开。
			st := open()
			if err := st.SetSettings(ctx, tc.seed); err != nil {
				t.Fatal(err)
			}
			s := &Server{Options: Options{Store: st, DeployURL: tc.deploy, Stream: stream.New("", "")}}
			cfg := s.LoadNetworkConfig(ctx)
			old := cmp.Or(cfg.HomeURL, cfg.StreamAwayURL())
			if err := st.Close(); err != nil {
				t.Fatal(err)
			}
			db, err := sql.Open("sqlite", path)
			if err != nil {
				t.Fatal(err)
			}
			if _, err := db.ExecContext(ctx, "DELETE FROM schema_migrations WHERE version = 32"); err != nil {
				t.Fatal(err)
			}
			if err := db.Close(); err != nil {
				t.Fatal(err)
			}
			s.Store = open()
			s.SyncStreamBases(ctx)
			_, primary, _, _ := takeover.ResolveSpeakerRoute(store.Device{}, s.Stream)
			if primary != old {
				t.Errorf("升级前 %q，升级后 %q", old, primary)
			}
			if v, err := s.Store.Setting(ctx, SettingPublicURL); err != nil || v != tc.wantPublic {
				t.Errorf("取歌设置 %q，期望 %q，错误 %v", v, tc.wantPublic, err)
			}
			if err := s.Store.SetSetting(ctx, SettingPublicURL, "https://changed.example.com"); err != nil {
				t.Fatal(err)
			}
			if err := s.Store.Close(); err != nil {
				t.Fatal(err)
			}
			st = open()
			defer st.Close()
			if v, err := st.Setting(ctx, SettingPublicURL); err != nil || v != "https://changed.example.com" {
				t.Fatalf("再次启动改写了取歌地址 %q，错误 %v", v, err)
			}
		})
	}
}
