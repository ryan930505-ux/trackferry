package api

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"

	"trackferry/internal/lists"
	"trackferry/internal/store"
)

const maxPlaylistImportBytes = 10 << 20

func contentDispositionFilename(name string) string {
	clean := strings.NewReplacer("\r", "", "\n", "", `"`, "_", "/", "_", "\\", "_").Replace(strings.TrimSpace(name))
	if clean == "" {
		clean = "playlist"
	}
	return fmt.Sprintf(`attachment; filename="trackferry-playlist"; filename*=UTF-8''%s`, url.PathEscape(clean))
}

// listExport 导出单个歌单（或 favorites）为标准 M3U8 或结构化 JSON（严格脱敏）。
func (s *Server) listExport(w http.ResponseWriter, r *http.Request) {
	if !s.hasLists(w) {
		return
	}
	id := r.PathValue("guid")
	format := strings.ToLower(strings.TrimSpace(r.URL.Query().Get("format")))
	if format == "" {
		format = "m3u8"
	}
	if format != "m3u8" && format != "json" {
		writeError(w, http.StatusBadRequest, "bad_format", "导出格式只支持 m3u8 或 json")
		return
	}

	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()

	var pl lists.ExportPlaylist
	if id == "favorites" {
		es, _, err := s.Lists.FavoritesView(ctx, r.URL.Query().Get("source"))
		if err != nil {
			listError(w, err)
			return
		}
		pl = lists.BuildExportPlaylist("我的收藏", true, es)
	} else {
		l, es, err := s.Lists.Playlist(ctx, id)
		if err != nil {
			listError(w, err)
			return
		}
		pl = lists.BuildExportPlaylist(l.Name, false, es)
	}

	if format == "json" {
		raw, err := lists.MarshalBundleJSON([]lists.ExportPlaylist{pl})
		if err != nil {
			writeError(w, http.StatusInternalServerError, "internal", err.Error())
			return
		}
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		w.Header().Set("Content-Disposition", contentDispositionFilename(pl.Name+".json"))
		w.Header().Set("Cache-Control", "no-store")
		_, _ = w.Write(raw)
		return
	}

	text := lists.MarshalM3U8(pl)
	w.Header().Set("Content-Type", "audio/x-mpegurl; charset=utf-8")
	w.Header().Set("Content-Disposition", contentDispositionFilename(pl.Name+".m3u8"))
	w.Header().Set("Cache-Control", "no-store")
	_, _ = io.WriteString(w, text)
}

// listsExportZip 一键导出全部本地歌单 + 我的收藏为 ZIP（同时包含无损 JSON 与各歌单独立 M3U8）。
func (s *Server) listsExportZip(w http.ResponseWriter, r *http.Request) {
	if !s.hasLists(w) {
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
	defer cancel()

	var bundle []lists.ExportPlaylist
	var skipped []string
	if favEntries, unavail, err := s.Lists.FavoritesView(ctx, ""); err != nil {
		skipped = append(skipped, "我的收藏（读取失败）")
	} else {
		if len(favEntries) > 0 {
			bundle = append(bundle, lists.BuildExportPlaylist("我的收藏", true, favEntries))
		}
		for _, u := range unavail {
			skipped = append(skipped, fmt.Sprintf("我的收藏·%s（来源离线）", u.Name))
		}
	}
	allLists, listWarnings, err := s.Lists.PlaylistsWithWarnings(ctx)
	if err != nil {
		listError(w, err)
		return
	}
	skipped = append(skipped, listWarnings...)
	for _, l := range allLists {
		// 榜单/外部只读镜像与文件歌单不作为可写个人歌单备份导出
		if l.Kind == "chart" || l.Kind == "mirror" || l.Kind == "m3u" || l.Kind == "folder_m3u" {
			continue
		}
		_, es, err := s.Lists.Playlist(ctx, l.ID)
		if err != nil {
			skipped = append(skipped, fmt.Sprintf("%s（读取失败）", l.Name))
			continue
		}
		bundle = append(bundle, lists.BuildExportPlaylist(l.Name, false, es))
	}
	if len(bundle) == 0 && len(skipped) > 0 {
		writeError(w, http.StatusBadGateway, "export_failed", "所有歌单读取均失败，请确认曲库来源在线后重试")
		return
	}

	zipBytes, err := lists.MarshalExportZipWithManifest(bundle, skipped)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
		return
	}
	stamp := time.Now().Format("20060102")
	w.Header().Set("Content-Type", "application/zip")
	w.Header().Set("Content-Disposition", contentDispositionFilename("trackferry-playlists-"+stamp+".zip"))
	if len(skipped) > 0 {
		w.Header().Set("X-TrackFerry-Export-Skipped", url.QueryEscape(strings.Join(skipped, "; ")))
	}
	w.Header().Set("Cache-Control", "no-store")
	_, _ = w.Write(zipBytes)
}

type listLockedErr struct {
	managers []store.ListManager
	action   string
}

func (e *listLockedErr) Error() string { return "没有管理这个歌单的权限" }

// listImportPreview 解析上传或粘贴的歌单文本并执行四级漏斗匹配预检（Dry-Run，不落库）。
func (s *Server) listImportPreview(w http.ResponseWriter, r *http.Request) {
	if !s.hasLists(w) {
		return
	}
	var req lists.ImportPreviewReq
	if !readJSONLimit(w, r, &req, maxPlaylistImportBytes) {
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()
	preview, err := s.Lists.PreviewImport(ctx, req)
	if err != nil {
		writeError(w, http.StatusBadRequest, "bad_playlist", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, preview)
}

// listImportCommit 按用户确认的冲突策略与勾选条目原子落库，并执行与常规编辑一致的管理权限与新建归属规则。
func (s *Server) listImportCommit(w http.ResponseWriter, r *http.Request) {
	if !s.hasLists(w) {
		return
	}
	var req lists.ImportCommitReq
	if !readJSONLimit(w, r, &req, maxPlaylistImportBytes) {
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 20*time.Second)
	defer cancel()
	p := principalOrFamily(r.Context())
	actionName := "修改这个歌单"
	if strings.EqualFold(strings.TrimSpace(req.Conflict), lists.ConflictReplace) {
		actionName = "覆盖替换这个歌单"
	}
	var onCreated func(listID string)
	if p.IsMember() && s.Store != nil {
		onCreated = func(listID string) {
			_ = s.Store.SetListManagers(context.WithoutCancel(ctx), listID, []int64{p.UserID})
		}
	}
	res, err := s.Lists.CommitImportWithHooks(ctx, req, func(listID string) error {
		if listID == "" || listID == "favorites" {
			return nil
		}
		ok, managers, checkErr := s.canManageList(ctx, p, listID)
		if checkErr != nil {
			return checkErr
		}
		if !ok {
			return &listLockedErr{managers: managers, action: actionName}
		}
		return nil
	}, onCreated)
	if err != nil {
		var locked *listLockedErr
		if errors.As(err, &locked) {
			writeListLocked(w, locked.managers, locked.action)
			return
		}
		var rejected *lists.ImportRejectedError
		if errors.As(err, &rejected) {
			code := http.StatusBadRequest
			if rejected.Code == "target_changed" || rejected.Code == "duplicate_replace" || rejected.Code == "partial_invalid" {
				code = http.StatusConflict
			}
			writeError(w, code, rejected.Code, rejected.Message)
			return
		}
		listError(w, err)
		return
	}
	s.favs.mu.Lock()
	s.favs.es = nil
	s.favs.mu.Unlock()
	writeJSON(w, http.StatusOK, res)
}
