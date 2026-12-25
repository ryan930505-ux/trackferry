package api

import (
	"context"
	"net/http"
	"strings"
	"time"

	"trackferry/internal/lists"
	"trackferry/internal/store"
)

func (s *Server) writePlaylistsBatch(w http.ResponseWriter, r *http.Request) {
	var req struct {
		IDs   []string     `json:"ids"`
		Songs []lists.Song `json:"songs"`
	}
	// 2000 首带歌名、歌手的在线歌约几百 KB，给 2 MB 留足余量。
	if !readJSONLimit(w, r, &req, 2<<20) || !s.hasLists(w) {
		return
	}
	if len(req.IDs) == 0 || len(req.IDs) > 30 {
		writeError(w, http.StatusBadRequest, "bad_playlist_write", "请选择要加入的歌单")
		return
	}
	if len(req.Songs) == 0 || len(req.Songs) > store.MaxListItems {
		writeError(w, http.StatusBadRequest, "bad_playlist_write", "一次请选择 1 到 2000 首歌曲")
		return
	}
	for _, id := range req.IDs {
		if len(id) > 512 || id == "" {
			writeError(w, http.StatusBadRequest, "bad_playlist_id", "歌单标识不正确")
			return
		}
	}
	for _, sg := range req.Songs {
		if sg.Track <= 0 && strings.TrimSpace(sg.Key) == "" {
			writeError(w, http.StatusBadRequest, "bad_playlist_write", "包含无效的歌曲标识")
			return
		}
	}
	// 写远端歌单可能要等满 90 秒：服务器默认的写超时只有 30 秒，这里放宽，免得结果没送回去。
	_ = http.NewResponseController(w).SetWriteDeadline(time.Now().Add(100 * time.Second))
	ctx, cancel := context.WithTimeout(r.Context(), 90*time.Second)
	defer cancel()
	writeJSON(w, http.StatusOK, map[string]any{
		"targets": s.Lists.WritePlaylistsBatch(ctx, req.Songs, req.IDs),
	})
}
