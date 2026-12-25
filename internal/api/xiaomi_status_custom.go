package api

// 定制：只读诊断接口，返回指定音箱 player_get_play_status 的原始报文，
// 用于核对小米固件实际回传的 audio_id / duration / 曲目标题等字段。
// 仅管理员可访问（路由在 admin 分组注册），不做任何写操作。

import (
	"net/http"
	"strings"
)

func (s *Server) xiaomiPlayStatusRaw(w http.ResponseWriter, r *http.Request) {
	deviceID := strings.TrimSpace(r.URL.Query().Get("device_id"))
	if deviceID == "" {
		writeError(w, http.StatusBadRequest, "no_device", "缺少 device_id")
		return
	}
	raw, err := s.Xiaomi.PlayStatusRaw(r.Context(), deviceID)
	if err != nil {
		writeError(w, http.StatusBadGateway, "xiaomi_status_failed", err.Error())
		return
	}
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(http.StatusOK)
	if len(raw) == 0 {
		_, _ = w.Write([]byte("{}"))
		return
	}
	_, _ = w.Write(raw)
}
