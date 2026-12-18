// 定制功能：转存到用户指定的音乐库文件夹。
// 网页填写绝对路径 -> acquire 包校验并持久化 -> 飞牛侧在「授权目录」放行后即可写。
package api

import (
	"errors"
	"net/http"
	"path/filepath"

	"trackferry/internal/acquire"
)

// acquireCustomDirSave 保存并（可选）选用自定义音乐库转存目录。
func (s *Server) acquireCustomDirSave(w http.ResponseWriter, r *http.Request) {
	if s.Acquire == nil {
		writeError(w, http.StatusNotFound, "no_acquire", "转存服务未启用")
		return
	}
	var req struct {
		Dir string `json:"dir"`
		Use *bool  `json:"use"`
	}
	if !readJSON(w, r, &req) {
		return
	}
	dir, err := acquire.NormalizeCustomDir(req.Dir)
	if err != nil {
		writeCustomDirError(w, err)
		return
	}
	if dir != "" {
		// 与内置位置（音乐文件夹 / 缓存目录 / 数据目录 downloads）重合时不必重复添加。
		for _, p := range s.Acquire.Places {
			if p.Root != "" && filepath.Clean(p.Root) == dir {
				writeError(w, http.StatusBadRequest, "bad_custom_dir",
					"这就是已有的「"+p.Label+"」位置，直接在上面的位置卡片里选择即可")
				return
			}
		}
		dataDownloads := filepath.Join(s.Config.DataDir, "downloads")
		if filepath.Clean(s.Config.DataDir) == dir || filepath.Clean(dataDownloads) == dir {
			writeError(w, http.StatusBadRequest, "bad_custom_dir",
				"这是应用数据目录（或它的 downloads），转存位置已经内置，不用重复添加")
			return
		}
	}
	use := true
	if req.Use != nil {
		use = *req.Use
	}
	if _, err := s.Acquire.SetCustomDir(r.Context(), dir, use); err != nil {
		writeCustomDirError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, s.Acquire.Overview(r.Context()))
}

// acquireCustomDirClear 移除自定义目录；若正选用它，位置交还给默认选择。
func (s *Server) acquireCustomDirClear(w http.ResponseWriter, r *http.Request) {
	if s.Acquire == nil {
		writeError(w, http.StatusNotFound, "no_acquire", "转存服务未启用")
		return
	}
	if _, err := s.Acquire.SetCustomDir(r.Context(), "", false); err != nil {
		writeCustomDirError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, s.Acquire.Overview(r.Context()))
}

func writeCustomDirError(w http.ResponseWriter, err error) {
	var ce *acquire.CustomDirError
	if errors.As(err, &ce) {
		writeError(w, http.StatusBadRequest, ce.Code, ce.Msg)
		return
	}
	writeError(w, http.StatusInternalServerError, "internal", err.Error())
}
