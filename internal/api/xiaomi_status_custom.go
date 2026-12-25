package api

// 定制：只读诊断接口，返回指定音箱 player_get_play_status 的原始报文，
// 用于核对小米固件实际回传的 audio_id / duration / 曲目标题等字段。
// 仅管理员可访问（路由在 admin 分组注册），不做任何写操作。
//
// media=ios（默认，app_ios）/ common / empty；all=1 时一次返回三种参数结果。

import (
	"encoding/json"
	"net/http"
	"strings"
)

func normalizeStatusMedia(v string) string {
	switch strings.TrimSpace(v) {
	case "common":
		return "common"
	case "empty":
		return "empty"
	default:
		return "ios"
	}
}

func (s *Server) xiaomiPlayStatusRaw(w http.ResponseWriter, r *http.Request) {
	deviceID := strings.TrimSpace(r.URL.Query().Get("device_id"))
	if deviceID == "" {
		writeError(w, http.StatusBadRequest, "no_device", "缺少 device_id")
		return
	}

	if r.URL.Query().Get("all") == "1" {
		out := map[string]json.RawMessage{}
		for _, media := range []string{"ios", "common", "empty"} {
			raw, err := s.Xiaomi.PlayStatusRawMedia(r.Context(), deviceID, media)
			if err != nil {
				errJSON, _ := json.Marshal(map[string]string{"error": err.Error()})
				out[media] = errJSON
				continue
			}
			if len(raw) == 0 {
				raw = json.RawMessage(`{}`)
			}
			out[media] = raw
		}
		writeJSON(w, http.StatusOK, map[string]any{"device_id": deviceID, "variants": out})
		return
	}

	media := normalizeStatusMedia(r.URL.Query().Get("media"))
	raw, err := s.Xiaomi.PlayStatusRawMedia(r.Context(), deviceID, media)
	if err != nil {
		writeError(w, http.StatusBadGateway, "xiaomi_status_failed", err.Error())
		return
	}
	if len(raw) == 0 {
		raw = json.RawMessage(`{}`)
	}
	writeJSON(w, http.StatusOK, map[string]any{"device_id": deviceID, "media": media, "data": raw})
}
