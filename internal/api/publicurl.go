package api

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"slices"
	"strings"
	"sync"
	"time"

	"trackferry/internal/config"
)

// SettingPublicURL is where speakers are told to fetch audio. It is kept as a setting rather
// than only in the config file so it can be corrected from the page the listener is already
// looking at — which is also the only place that knows the address they actually reached us by.
const SettingPublicURL = "public_url"

// publicURL is the address speakers must be able to reach: the setting first, then whatever the
// deployment put in the config file.
func (s *Server) publicURL(ctx context.Context) string {
	if s.Store != nil {
		if v, err := s.Store.Setting(ctx, SettingPublicURL); err == nil {
			if v = strings.TrimSpace(v); v != "" {
				return strings.TrimRight(v, "/")
			}
		}
	}
	return s.deployURL()
}

// deployURL is the address the deployment wrote (TRACKFERRY_URL), not the page's.
func (s *Server) deployURL() string {
	// Only what main kept aside: Config.PublicBaseURL already holds the page's value when
	// one was saved, and going back to it would undo the reset.
	return strings.TrimRight(s.DeployURL, "/")
}

// normalisePublicURL accepts what a person would type in an address bar and returns the form the
// speakers need, or an error explaining what is wrong.
func normalisePublicURL(raw string) (string, error) {
	v := strings.TrimSpace(raw)
	if v == "" {
		return "", errors.New("填一个音箱能打开的地址，例如 http://192.168.1.10:18561")
	}
	if !strings.Contains(v, "://") {
		v = "http://" + v
	}
	u, err := url.Parse(v)
	if err != nil {
		return "", errors.New("这个地址读不出来：" + raw)
	}
	if u.Scheme != "http" && u.Scheme != "https" {
		return "", errors.New("只支持 http:// 或 https:// 开头的地址")
	}
	if u.Host == "" || u.Hostname() == "" {
		return "", errors.New("地址里缺少主机名：" + raw)
	}
	if h := u.Hostname(); h == "127.0.0.1" || h == "localhost" || h == "::1" {
		return "", errors.New("不能是 127.0.0.1 或 localhost——音箱会去连它自己，要填这台 NAS 在局域网里的地址")
	}
	if kind := relayAddressLabel(u.Hostname()); kind != "" {
		return "", errors.New("不能填" + kind + "地址——中继地址会变动，音箱和客户端无法直接取歌；请填 NAS 的局域网地址或固定反向代理网址")
	}
	u.Path = strings.TrimRight(u.Path, "/")
	u.RawQuery, u.Fragment = "", ""
	return u.String(), nil
}

// relayHostSuffixes 列出常见 NAS 官方临时中继域名：端口或入口会变动、且不适合给音箱或客户端直接取流。
var relayHostSuffixes = []struct {
	suffix string
	label  string
}{
	{suffix: "5ddd.com", label: "飞牛中继"},
	{suffix: "fnos.net", label: "飞牛中继"},
	{suffix: "fnnas.com", label: "飞牛中继"},
	{suffix: "quickconnect.to", label: "NAS 中继"},
	{suffix: "quickconnect.cn", label: "NAS 中继"},
	{suffix: "ug.link", label: "NAS 中继"},
}

func relayAddressLabel(host string) string {
	h := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(host), "."))
	if h == "" {
		return ""
	}
	for _, r := range relayHostSuffixes {
		if h == r.suffix || strings.HasSuffix(h, "."+r.suffix) {
			return r.label
		}
	}
	return ""
}

// IsRelayAddress 报告地址是否属于 NAS 官方临时中继域名（如飞牛 FN Connect 的 *.5ddd.com）。
func IsRelayAddress(raw string) bool {
	s := strings.TrimSpace(raw)
	if s == "" {
		return false
	}
	if !strings.Contains(s, "://") {
		s = "http://" + s
	}
	u, err := url.Parse(s)
	if err != nil {
		return false
	}
	return relayAddressLabel(u.Hostname()) != ""
}

// suggestedLANURLs 返回这台 NAS 上可供局域网音箱访问的候选地址（跳过 Docker 桥接与回环地址）。
func (s *Server) suggestedLANURLs() []string {
	var out []string
	add := func(raw string) {
		clean, err := normalisePublicURL(raw)
		if err != nil || !IsHomeAddress(clean) || slices.Contains(out, clean) {
			return
		}
		out = append(out, clean)
	}
	if d := s.deployURL(); d != "" {
		add(d)
	}
	if port, err := config.ListenPort(s.Config.Listen); err == nil && port > 0 {
		for _, ip := range localLANIPs() {
			add(fmt.Sprintf("http://%s:%d", ip, port))
		}
	}
	return out
}

// The page asks what address the speakers are using, and offers the one the browser reached us
// by as the default: the browser is the only party that knows it for certain.
func (s *Server) publicURLState(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, s.publicURLBody(r.Context()))
}

// urlParts 将地址拆成 scheme/host/port/path，避免飞牛等中继代理改写响应体里的内网 URL 时把地址清空。
type urlParts struct {
	Scheme string `json:"scheme"`
	Host   string `json:"host"`
	Port   string `json:"port,omitempty"`
	Path   string `json:"path,omitempty"`
}

func splitURLParts(raw string) *urlParts {
	s := strings.TrimSpace(raw)
	if s == "" {
		return nil
	}
	u, err := url.Parse(s)
	if err != nil || u.Scheme == "" || u.Hostname() == "" {
		return nil
	}
	return &urlParts{
		Scheme: u.Scheme,
		Host:   u.Hostname(),
		Port:   u.Port(),
		Path:   strings.TrimRight(u.EscapedPath(), "/"),
	}
}

func splitURLPartsList(urls []string) []urlParts {
	out := make([]urlParts, 0, len(urls))
	for _, raw := range urls {
		if p := splitURLParts(raw); p != nil {
			out = append(out, *p)
		}
	}
	return out
}

// publicURLBody says the address and where it comes from: "page" (set here), "config" (the
// deployment's TRACKFERRY_URL) or "" (nothing yet).
func (s *Server) publicURLBody(ctx context.Context) map[string]any {
	cur := s.publicURL(ctx)
	from := ""
	if s.Store != nil {
		if v, _ := s.Store.Setting(ctx, SettingPublicURL); strings.TrimSpace(v) != "" {
			from = "page"
		}
	}
	if from == "" && cur != "" {
		from = "config"
	}
	deploy := s.deployURL()
	body := map[string]any{"url": cur, "ok": cur != "", "from": from, "config": deploy}
	if p := splitURLParts(cur); p != nil {
		body["url_parts"] = p
	}
	if p := splitURLParts(deploy); p != nil {
		body["config_parts"] = p
	}
	if lan := s.suggestedLANURLs(); len(lan) > 0 {
		body["lan_urls"] = lan
		if lp := splitURLPartsList(lan); len(lp) > 0 {
			body["lan_url_parts"] = lp
		}
	}
	return body
}

// publicURLCheck opens an address the way a speaker would — under /stream/ — and sees whether
// this very TrackFerry answers. It proves the address and any proxy in front of it carry the
// audio path, not only the page. From the NAS itself a public address can fail where a speaker
// would not (routers that do not loop back), so the page words a failure as a doubt.
func (s *Server) publicURLCheck(w http.ResponseWriter, r *http.Request) {
	var req struct {
		URL string `json:"url"`
	}
	if !readJSON(w, r, &req) {
		return
	}
	clean, err := normalisePublicURL(req.URL)
	if err != nil {
		writeError(w, http.StatusBadRequest, "bad_url", err.Error())
		return
	}
	nonce := newProbe()
	defer dropProbe(nonce)
	ctx, cancel := context.WithTimeout(r.Context(), 6*time.Second)
	defer cancel()
	start := time.Now()
	out := map[string]any{"url": clean}
	if p := splitURLParts(clean); p != nil {
		out["url_parts"] = p
	}
	hr, _ := http.NewRequestWithContext(ctx, http.MethodGet, clean+"/stream/_probe/"+nonce, nil)
	res, err := probeClient.Do(hr)
	switch {
	case err != nil:
		out["ok"], out["why"] = false, "unreachable"
		out["detail"] = err.Error()
	default:
		body, _ := io.ReadAll(io.LimitReader(res.Body, 256))
		res.Body.Close()
		switch {
		case res.StatusCode == http.StatusOK && strings.TrimSpace(string(body)) == "trackferry:"+nonce:
			out["ok"] = true
		case res.StatusCode == http.StatusOK:
			out["ok"], out["why"] = false, "other" // something answers, but not this TrackFerry
		default:
			out["ok"], out["why"] = false, "status"
			out["status"] = res.StatusCode // the page goes through, /stream/ does not
		}
	}
	out["ms"] = time.Since(start).Milliseconds()
	writeJSON(w, http.StatusOK, out)
}

// probeServe answers publicURLCheck's request, and only for a nonce it handed out.
func (s *Server) probeServe(w http.ResponseWriter, r *http.Request) {
	n := r.PathValue("nonce")
	probeMu.Lock()
	_, ok := probes[n]
	probeMu.Unlock()
	if !ok {
		http.NotFound(w, r)
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	_, _ = io.WriteString(w, "trackferry:"+n)
	markVerifyStream(n)
}

var (
	probeMu     sync.Mutex
	probes      = map[string]time.Time{}
	probeClient = &http.Client{Timeout: 6 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
)

func newProbe() string {
	b := make([]byte, 12)
	_, _ = rand.Read(b)
	n := hex.EncodeToString(b)
	probeMu.Lock()
	probes[n] = time.Now()
	probeMu.Unlock()
	return n
}

func dropProbe(n string) {
	probeMu.Lock()
	delete(probes, n)
	probeMu.Unlock()
}

func (s *Server) publicURLSave(w http.ResponseWriter, r *http.Request) {
	var req struct {
		URL   string `json:"url"`
		Empty bool   `json:"empty"` // 清空，回到配置文件里的值
	}
	if !readJSON(w, r, &req) {
		return
	}
	if req.Empty {
		if err := s.Store.SetSetting(r.Context(), SettingPublicURL, ""); err != nil {
			writeError(w, http.StatusInternalServerError, "internal", err.Error())
			return
		}
		s.SyncStreamBases(r.Context())
		s.broadcastNetworkChanged(r.Context())
		writeJSON(w, http.StatusOK, s.publicURLBody(r.Context()))
		return
	}
	clean, err := normalisePublicURL(req.URL)
	if err != nil {
		writeError(w, http.StatusBadRequest, "bad_url", err.Error())
		return
	}
	if err := s.Store.SetSetting(r.Context(), SettingPublicURL, clean); err != nil {
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
		return
	}
	s.SyncStreamBases(r.Context())
	s.broadcastNetworkChanged(r.Context())
	writeJSON(w, http.StatusOK, s.publicURLBody(r.Context()))
}

// 供其它包构造 JSON 时复用，避免各写一遍。
var _ = json.Marshal
var _ = bytes.MinRead
