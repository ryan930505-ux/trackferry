package api

import "net/http"

// sourceOrderUpdate 保存在线音源顺序并立即生效：
// PUT /api/sources/order  {"order": ["kuwo", "kugou", ...]}
//
// 返回重排后的健康列表，前端直接用它刷新，和 PATCH /api/sources/{name} 一致。
func (s *Server) sourceOrderUpdate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Order []string `json:"order"`
	}
	if !readJSON(w, r, &req) {
		return
	}
	if s.Router == nil || s.Store == nil {
		writeError(w, http.StatusServiceUnavailable, "unavailable", "路由或存储还没准备好")
		return
	}
	if err := s.Router.SetSourceOrder(r.Context(), s.Store, req.Order); err != nil {
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"sources": s.lxHealth()})
}
