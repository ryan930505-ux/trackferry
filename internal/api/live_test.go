package api

import (
	"bufio"
	"crypto/sha256"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"trackferry/internal/live"
	"trackferry/internal/store"
)

func TestLiveFlowPrivacy(t *testing.T) {
	t.Parallel()
	s, _, _ := setupClientTestServer(t)
	member, err := s.Store.CreateMember(t.Context(), "listener", "听众", store.AdminCredential{Hash: []byte{1}, Salt: []byte{1}, Iterations: 1})
	if err != nil {
		t.Fatal(err)
	}
	server := httptest.NewServer(s.Handler())
	defer server.Close()
	server.Client().Timeout = 5 * time.Second

	tr := s.Live.Begin(live.Flow{Kind: "command", DeviceID: "d1", Said: "语音原话", Intent: "识别文字"})
	tr.Layer("library", "搜索词")
	tr.Route(map[string]string{"reason": "路由说明"})
	tr.Run(store.TakeoverRun{ID: 42, Outcome: store.OutcomeRunning, Source: "音频标签", Detail: "接管详情",
		Steps: []store.Step{{Step: "play", Detail: "步骤详情"}},
		Song:  &store.Song{TrackID: 7, Title: "在播曲目", List: "口述歌单"}})

	for _, user := range []struct {
		role string
		id   int64
	}{{store.RoleMember, member.ID}, {store.RoleAdmin, 1}} {
		if err := s.Store.CreateSessionForUser(t.Context(), user.id, user.role, time.Now().Add(time.Hour), "网页"); err != nil {
			t.Fatal(err)
		}
		digest := sha256.Sum256([]byte(user.role))
		if err := s.Store.CreateClientDevice(t.Context(), store.ClientDevice{ID: user.role, UserID: user.id}, digest[:]); err != nil {
			t.Fatal(err)
		}
		for _, path := range []string{"/api/live", clientAPI + "/live"} {
			t.Run(user.role+path, func(t *testing.T) {
				tr.Player(live.Player{Phase: "playing", Elapsed: 1234})
				req, _ := http.NewRequest("GET", server.URL+path, nil)
				if path == "/api/live" {
					req.AddCookie(&http.Cookie{Name: sessionCookie, Value: user.role})
				} else {
					req.Header.Set("Authorization", "Bearer "+user.role)
				}
				res, err := server.Client().Do(req)
				if err != nil {
					t.Fatal(err)
				}
				defer res.Body.Close()
				reader := bufio.NewScanner(res.Body)
				check := func(event, phase string) {
					t.Helper()
					if !reader.Scan() || reader.Text() != "event: "+event || !reader.Scan() {
						t.Fatalf("expected %s, got %q (%v)", event, reader.Text(), reader.Err())
					}
					data := reader.Text()
					for _, want := range []string{phase, "在播曲目", "d1", "running", `"id":42`, `"elapsed":1234`} {
						if !strings.Contains(data, want) {
							t.Errorf("%s missing %s", event, want)
						}
					}
					for _, private := range []string{"语音原话", "识别文字", "搜索词", "路由说明", "音频标签", "接管详情", "步骤详情", "口述歌单"} {
						if strings.Contains(data, private) != (user.role == store.RoleAdmin) {
							t.Errorf("%s wrong visibility for %s", event, private)
						}
					}
					reader.Scan() // blank line between events
				}
				check("hello", "playing")
				tr.Player(live.Player{Phase: "paused", Elapsed: 1234})
				check("flow", "paused")
			})
		}
	}
}
