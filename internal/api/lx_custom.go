package api

// 洛雪自建音源的管理接口（旧定制 B 组）。
//
// 与旧版的差异：不再往 config.yaml 增加 Lx 段，连接信息只保存在数据目录的
// lx.json（online.LxFile），运行时通过 online.Service 的 Put/Drop 热挂载；
// “先用洛雪”开关复用 routing.Router 的 play.lx_first 设置。

import (
	"context"
	"net/http"
	"strings"
	"time"

	"trackferry/internal/online"
)

// lxSetting is what the page shows: the address and the account, never the password.
type lxSetting struct {
	URL     string `json:"url"`
	User    string `json:"user"`
	HasPass bool   `json:"has_password"`
	Ready   bool   `json:"ready"`
}

func (s *Server) lxShow() lxSetting {
	f, ok := online.LoadLx(s.LxFile)
	if !ok {
		return lxSetting{}
	}
	// The stored URL carries /rest; the page asks for the plain address.
	u := strings.TrimRight(f.URL, "/")
	u = strings.TrimSuffix(u, "/rest")
	return lxSetting{
		URL:     u,
		User:    f.User,
		HasPass: f.Password != "",
		Ready:   f.URL != "" && f.User != "" && f.Password != "",
	}
}

// lxStatus reports the 洛雪 server in use.
func (s *Server) lxStatus(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{"lx": s.lxShow()})
}

// lxSave stores a 洛雪 server, tries it once, and keeps it only if it answers. The source is
// swapped in place, so it is asked without a restart. An empty address removes it.
func (s *Server) lxSave(w http.ResponseWriter, r *http.Request) {
	var in struct {
		URL      string `json:"url"`
		User     string `json:"user"`
		Password string `json:"password"`
	}
	if !readJSON(w, r, &in) {
		return
	}

	url := strings.TrimSpace(in.URL)
	user := strings.TrimSpace(in.User)

	// A blank address forgets the server. A blank password keeps the stored one.
	old, _ := online.LoadLx(s.LxFile)
	password := old.Password
	if in.Password != "" {
		password = in.Password
	}

	if url == "" {
		if s.LxFile != "" {
			if err := online.RemoveLx(s.LxFile); err != nil {
				writeError(w, http.StatusInternalServerError, "internal", err.Error())
				return
			}
		}
		if s.Router != nil && s.Router.Online != nil {
			s.Router.Online.Drop("lx")
		}
		writeJSON(w, http.StatusOK, map[string]any{"lx": lxSetting{}, "sources": s.lxHealth()})
		return
	}

	// The page may be given the plain address; the Subsonic endpoint is what is asked.
	if !strings.HasSuffix(strings.TrimRight(url, "/"), "/rest") {
		url = strings.TrimRight(url, "/") + "/rest"
	}
	if user == "" || password == "" {
		writeError(w, http.StatusBadRequest, "lx_incomplete", "地址、账号和密码都要填（已保存过密码时可留空密码）")
		return
	}

	hp := online.LxHostPort(url)
	if hp != "" {
		online.AllowServer(hp)
	}
	lx := &online.Lx{BaseURL: url, User: user, Password: password, Client: online.Client()}

	tctx, cancel := context.WithTimeout(r.Context(), 20*time.Second)
	defer cancel()
	if err := lx.Check(tctx); err != nil {
		if hp != "" {
			online.ForgetServer(hp)
		}
		writeJSON(w, http.StatusBadGateway, map[string]string{"error": "lx_refused", "message": err.Error()})
		return
	}

	if s.LxFile != "" {
		if err := online.SaveLx(s.LxFile, online.LxFile{URL: url, User: user, Password: password}); err != nil {
			writeError(w, http.StatusInternalServerError, "internal", err.Error())
			return
		}
	}
	if s.Router != nil && s.Router.Online != nil {
		s.Router.Online.Put(lx)
	}
	if s.Log != nil {
		s.Log.Info("洛雪　已连接", "地址", url, "账号", user)
	}
	writeJSON(w, http.StatusOK, map[string]any{"lx": s.lxShow(), "sources": s.lxHealth()})
}

func (s *Server) lxHealth() []online.Health {
	if s.Router == nil || s.Router.Online == nil {
		return []online.Health{}
	}
	return s.Router.Online.Health()
}

// lxFirstGet reports whether online sources are asked before the local library.
func (s *Server) lxFirstGet(w http.ResponseWriter, _ *http.Request) {
	on := s.Router != nil && s.Router.LxFirst()
	writeJSON(w, http.StatusOK, map[string]any{"lx_first": on})
}

// lxFirstUpdate chooses whether online sources are asked before the local library.
func (s *Server) lxFirstUpdate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		On bool `json:"on"`
	}
	if !readJSON(w, r, &req) {
		return
	}
	if s.Router == nil || s.Store == nil {
		writeError(w, http.StatusServiceUnavailable, "unavailable", "路由或存储还没准备好")
		return
	}
	if err := s.Router.SetLxFirst(r.Context(), s.Store, req.On); err != nil {
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"lx_first": s.Router.LxFirst()})
}
