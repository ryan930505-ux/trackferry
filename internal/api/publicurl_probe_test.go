package api

import (
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// 「试一下」只认自己发出的暗号：别人的请求、过期的暗号都是 404。
func TestProbeAnswersOnlyItsOwnNonce(t *testing.T) {
	t.Parallel()
	s := &Server{}
	mux := http.NewServeMux()
	mux.HandleFunc("GET /stream/_probe/{nonce}", s.probeServe)
	srv := httptest.NewServer(mux)
	defer srv.Close()

	n := newProbe()
	res, err := http.Get(srv.URL + "/stream/_probe/" + n)
	if err != nil {
		t.Fatal(err)
	}
	body, _ := io.ReadAll(res.Body)
	res.Body.Close()
	if res.StatusCode != 200 || string(body) != "trackferry:"+n {
		t.Fatalf("own nonce: %d %q", res.StatusCode, body)
	}
	dropProbe(n)
	for _, p := range []string{n, "guess"} {
		res, err := http.Get(srv.URL + "/stream/_probe/" + p)
		if err != nil {
			t.Fatal(err)
		}
		res.Body.Close()
		if res.StatusCode != 404 {
			t.Fatalf("%s: %d", p, res.StatusCode)
		}
	}
}

func TestRelayAddressDetectionAndRejection(t *testing.T) {
	t.Parallel()
	relays := []struct {
		raw  string
		want string
	}{
		{"https://office.app.5ddd.com:40117", "飞牛中继"},
		{"office.app.5ddd.com:40117", "飞牛中继"},
		{"https://demo.5ddd.com", "飞牛中继"},
		{"https://demo.fnos.net", "飞牛中继"},
		{"https://demo.fnnas.com", "飞牛中继"},
		{"https://demo.quickconnect.to", "NAS 中继"},
		{"https://demo.quickconnect.cn", "NAS 中继"},
		{"https://demo.ug.link", "NAS 中继"},
	}
	for _, tc := range relays {
		if !IsRelayAddress(tc.raw) {
			t.Errorf("IsRelayAddress(%q) = false, want true", tc.raw)
		}
		if _, err := normalisePublicURL(tc.raw); err == nil || !strings.Contains(err.Error(), tc.want) {
			t.Errorf("normalisePublicURL(%q) err = %v, want contains %q", tc.raw, err, tc.want)
		}
	}

	allowed := []string{
		"192.168.31.31:18561",
		"http://192.168.1.10:18561",
		"https://music.example.com",
		"https://not5ddd.com",
	}
	for _, raw := range allowed {
		if IsRelayAddress(raw) {
			t.Errorf("IsRelayAddress(%q) = true, want false", raw)
		}
		if _, err := normalisePublicURL(raw); err != nil {
			t.Errorf("normalisePublicURL(%q) unexpected error: %v", raw, err)
		}
	}
}

func TestSuggestedLANURLsExcludesRelayAndLoopback(t *testing.T) {
	t.Parallel()
	s := &Server{DeployURL: "http://192.168.31.31:18561"}
	got := s.suggestedLANURLs()
	if len(got) != 1 || got[0] != "http://192.168.31.31:18561" {
		t.Fatalf("suggestedLANURLs() = %v, want [http://192.168.31.31:18561]", got)
	}

	for _, bad := range []string{"http://127.0.0.1:18561", "https://office.app.5ddd.com:40117", "https://music.example.com"} {
		s2 := &Server{DeployURL: bad}
		if got2 := s2.suggestedLANURLs(); len(got2) != 0 {
			t.Fatalf("suggestedLANURLs(%q) = %v, want empty", bad, got2)
		}
	}
}

func TestPrefillAwaySkipsRelayOrigin(t *testing.T) {
	t.Parallel()
	s := &Server{}
	req := httptest.NewRequest(http.MethodGet, "https://office.app.5ddd.com:40117/api/network", nil)
	req.Host = "office.app.5ddd.com:40117"
	if got := s.prefillAwayCandidate(req, NetworkConfig{}); got != "" {
		t.Fatalf("prefillAwayCandidate(relay) = %q, want empty", got)
	}

	req2 := httptest.NewRequest(http.MethodGet, "https://music.example.com/api/network", nil)
	req2.Header.Set("X-Forwarded-Proto", "https")
	req2.Header.Set("X-Forwarded-Host", "music.example.com")
	if got := s.prefillAwayCandidate(req2, NetworkConfig{}); got != "https://music.example.com" {
		t.Fatalf("prefillAwayCandidate(custom) = %q, want https://music.example.com", got)
	}
}

func TestAddressPartsKeepEscapedPath(t *testing.T) {
	t.Parallel()
	const prefix = "/a%23b/c%3Fd/e%2Ff"
	raw, err := normalisePublicURL("https://music.example.test" + prefix)
	if err != nil {
		t.Fatal(err)
	}
	if p := splitURLParts(raw); p == nil || p.Path != prefix {
		t.Fatalf("escaped path lost: %+v", p)
	}
}

func TestPublicURLPartsSurviveRelayOriginStrip(t *testing.T) {
	t.Parallel()
	s := &Server{DeployURL: "http://192.168.31.31:18561"}
	body := s.publicURLBody(t.Context())
	raw, err := json.Marshal(body)
	if err != nil {
		t.Fatal(err)
	}
	// 模拟飞牛中继把响应体里的 http://192.168.31.31:18561 字面替换为 ""。
	rewritten := strings.ReplaceAll(string(raw), "http://192.168.31.31:18561", "")
	var parsed struct {
		URL         string     `json:"url"`
		URLParts    *urlParts  `json:"url_parts"`
		ConfigParts *urlParts  `json:"config_parts"`
		LANURLParts []urlParts `json:"lan_url_parts"`
	}
	if err := json.Unmarshal([]byte(rewritten), &parsed); err != nil {
		t.Fatal(err)
	}
	if parsed.URL != "" {
		t.Fatalf("expected rewritten url to be stripped, got %q", parsed.URL)
	}
	if parsed.URLParts == nil || parsed.URLParts.Scheme != "http" || parsed.URLParts.Host != "192.168.31.31" || parsed.URLParts.Port != "18561" {
		t.Fatalf("url_parts corrupted: %+v", parsed.URLParts)
	}
	if parsed.ConfigParts == nil || parsed.ConfigParts.Host != "192.168.31.31" || parsed.ConfigParts.Port != "18561" {
		t.Fatalf("config_parts corrupted: %+v", parsed.ConfigParts)
	}
	if len(parsed.LANURLParts) != 1 || parsed.LANURLParts[0].Host != "192.168.31.31" || parsed.LANURLParts[0].Port != "18561" {
		t.Fatalf("lan_url_parts corrupted: %+v", parsed.LANURLParts)
	}
}
