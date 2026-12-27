package api

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"strings"

	"trackferry/internal/library"
	"trackferry/internal/lists"
	"trackferry/internal/store"
)

func writeFolderJSON(w http.ResponseWriter, r *http.Request, value any) {
	sendList(w, r, func(dst io.Writer, _ func() error) error { return json.NewEncoder(dst).Encode(value) })
}

type folderTreeNodeView struct {
	library.FolderNode
	RandomExcluded    bool `json:"random_excluded,omitempty"`
	InheritedExcluded bool `json:"inherited_excluded,omitempty"`
}

func (s *Server) foldersVisible(r *http.Request) (enabled, available bool) {
	if s.Library == nil {
		return false, false
	}
	return s.Library.FoldersEnabled(r.Context()), s.Library.FoldersAvailable()
}

func (s *Server) writeFoldersTree(w http.ResponseWriter, r *http.Request) {
	if s.Library == nil {
		writeError(w, http.StatusServiceUnavailable, "no_library", "曲库服务暂不可用")
		return
	}
	enabled := s.Library.FoldersEnabled(r.Context())
	if r.URL.Query().Get("summary") == "1" {
		writeJSON(w, 200, map[string]any{"enabled": enabled, "available": s.Library.FoldersAvailable(), "missing_sources": s.Library.MissingFolderSources()})
		return
	}
	ft := s.Library.FolderTree()
	excluded := map[string]bool{}
	if s.Lists != nil {
		excluded = s.Lists.ExcludedFolderIDs()
	}
	effective := make(map[string]bool, len(ft.Nodes))
	nodes := make([]folderTreeNodeView, 0, len(ft.Nodes))
	for _, n := range ft.Nodes {
		self := excluded[n.ID]
		inherited := n.ParentID != "" && effective[n.ParentID]
		if self || inherited {
			effective[n.ID] = true
		}
		nodes = append(nodes, folderTreeNodeView{
			FolderNode:        n,
			RandomExcluded:    self,
			InheritedExcluded: inherited,
		})
	}
	writeFolderJSON(w, r, map[string]any{
		"enabled":         enabled,
		"available":       ft.Available,
		"root_id":         ft.RootID,
		"multi_source":    ft.MultiSource,
		"nodes":           nodes,
		"missing_sources": ft.MissingSources,
	})
}

func (s *Server) libraryFoldersTree(w http.ResponseWriter, r *http.Request) {
	s.writeFoldersTree(w, r)
}

func (s *Server) tvFoldersTree(w http.ResponseWriter, r *http.Request) {
	s.writeFoldersTree(w, r)
}

func (s *Server) clientFoldersTree(w http.ResponseWriter, r *http.Request) {
	s.writeFoldersTree(w, r)
}

func (s *Server) writeFolderDetail(w http.ResponseWriter, r *http.Request, mapTracks func(library.SyncSnapshot, []store.TrackRow) any) {
	if s.Library == nil {
		writeError(w, http.StatusServiceUnavailable, "no_library", "曲库服务暂不可用")
		return
	}
	id := strings.TrimSpace(r.PathValue("id"))
	if id == "root" {
		id = ""
	}
	q := r.URL.Query()
	childSort := strings.TrimSpace(q.Get("child_sort"))
	trackSort := strings.TrimSpace(q.Get("sort"))

	only := q.Get("only")
	if only != "" && only != "direct" && only != "recursive" {
		writeError(w, 400, "bad_scope", "请选择本层歌曲或包含子目录")
		return
	}
	view := s.Library.Snapshot()
	node, ok := view.FolderNode(id)
	if !ok {
		writeError(w, 404, "no_folder", "找不到这个文件夹")
		return
	}
	recursive := only == "recursive"
	if only != "" && !checkFolderQueue(w, node, recursive) {
		return
	}
	ctx := r.Context()
	listID := lists.FolderKey(node.ID)
	var listening lists.Listening
	var selfExcluded bool
	var inheritedFrom *library.FolderBreadcrumb
	var resume *lists.Resume
	if s.Lists != nil {
		listening = s.Lists.PlaylistListening(ctx, listID)
		if trackSort == "" && listening.ByTitle {
			trackSort = "title"
		}
		selfExcluded, inheritedFrom = s.Lists.FolderRandomExcluded(ctx, node.ID)
	}
	detail := library.FolderDetail{Folder: node}
	if only == "" {
		detail, _ = view.Folder(node.ID, childSort, trackSort)
	} else {
		detail.Tracks = make([]store.TrackRow, 0, node.Count(recursive))
		for t := range view.FolderRows(node.ID, recursive, trackSort) {
			detail.Tracks = append(detail.Tracks, t)
		}
	}
	if listening.Remember {
		resume = s.Lists.FolderResume(ctx, view, detail, only, trackSort)
	}

	excluded := map[string]bool{}
	if s.Lists != nil {
		excluded = s.Lists.ExcludedFolderIDs()
	}
	parentBlocked := selfExcluded || inheritedFrom != nil
	children := make([]folderTreeNodeView, 0, len(detail.Children))
	for _, c := range detail.Children {
		children = append(children, folderTreeNodeView{
			FolderNode:        c,
			RandomExcluded:    excluded[c.ID],
			InheritedExcluded: parentBlocked,
		})
	}

	// 省略 only 时，进度要记在默认会放的范围上：纯分类目录默认连子目录放；有最近会话就接着它的范围。
	playbackRecursive := folderRecursive(node, only)
	if only == "" && resume != nil {
		playbackRecursive = resume.Recursive
	}

	folderView := folderTreeNodeView{
		FolderNode:        detail.Folder,
		RandomExcluded:    selfExcluded,
		InheritedExcluded: inheritedFrom != nil,
	}

	fields := map[string]any{
		"folder":                         folderView,
		"breadcrumbs":                    detail.Breadcrumbs,
		"children":                       children,
		"list_id":                        listID,
		"playback_id":                    lists.FolderPlaybackKey(detail.Folder.ID, playbackRecursive),
		"listening":                      listening,
		"random_excluded":                selfExcluded,
		"inherited_random_excluded_from": inheritedFrom,
		"resume":                         resume,
		"about":                          s.listAbout(ctx, lists.List{ID: listID}, nil, nil),
	}
	if len(detail.Tracks) <= folderBatchSize {
		fields["tracks"] = mapTracks(view, detail.Tracks)
		writeFolderJSON(w, r, fields)
		return
	}
	// 整层只取一次快照。tracks 是原来按键名排序的最后一项，分批编码后仍与旧响应逐字节相同。
	sendList(w, r, func(dst io.Writer, flush func() error) error {
		return writeFolderBatches(ctx, dst, flush, fields, detail.Tracks, func(rows []store.TrackRow) any { return mapTracks(view, rows) })
	})
}

const folderBatchSize = 256

func writeFolderBatches(ctx context.Context, w io.Writer, flush func() error, fields map[string]any, rows []store.TrackRow, convert func([]store.TrackRow) any) error {
	header, err := json.Marshal(fields)
	if err != nil {
		return err
	}
	prefix := append(header[:len(header)-1], `,"tracks":[`...)
	if _, err = w.Write(prefix); err != nil {
		return err
	}
	for first := true; len(rows) > 0; first = false {
		if err := ctx.Err(); err != nil {
			return err
		}
		size := min(folderBatchSize, len(rows))
		data, err := json.Marshal(convert(rows[:size]))
		if err != nil {
			return err
		}
		rows = rows[size:]
		if len(rows) > 0 {
			data[len(data)-1] = ','
		}
		if _, err = w.Write(data[1:]); err != nil {
			return err
		}
		if first {
			if err := flush(); err != nil {
				return err
			}
		}
	}
	_, err = io.WriteString(w, "}\n")
	return err
}

func (s *Server) libraryFolderDetail(w http.ResponseWriter, r *http.Request) {
	s.writeFolderDetail(w, r, func(_ library.SyncSnapshot, ts []store.TrackRow) any { return ts })
}

func (s *Server) tvFolderDetail(w http.ResponseWriter, r *http.Request) {
	s.writeFolderDetail(w, r, func(_ library.SyncSnapshot, ts []store.TrackRow) any { return tvTracks(ts) })
}

func (s *Server) clientFolderDetail(w http.ResponseWriter, r *http.Request) {
	s.writeFolderDetail(w, r, func(view library.SyncSnapshot, ts []store.TrackRow) any {
		out := make([]clientTrack, 0, len(ts))
		for _, t := range ts {
			out = append(out, snapshotTrack(view, t))
		}
		return out
	})
}

// libraryFoldersSetting 切换全局是否展示文件夹视图（仅管理员）。
func (s *Server) libraryFoldersSetting(w http.ResponseWriter, r *http.Request) {
	if s.Library == nil {
		writeError(w, http.StatusServiceUnavailable, "no_library", "曲库服务暂不可用")
		return
	}
	var req struct {
		Enabled *bool `json:"enabled"`
	}
	if !readJSON(w, r, &req) {
		return
	}
	if req.Enabled == nil {
		writeError(w, 400, "bad_setting", "请明确选择开启或关闭文件夹视图")
		return
	}
	if err := s.Library.SetFoldersEnabled(r.Context(), *req.Enabled); err != nil {
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
		return
	}
	s.Log.Info("曲库　文件夹视图开关已更新", "开启", *req.Enabled)
	writeJSON(w, http.StatusOK, map[string]any{
		"folders_enabled":   *req.Enabled,
		"folders_available": s.Library.FoldersAvailable(),
	})
}

// libraryFolderDir 配置并热更新音乐文件夹路径（主要供飞牛商店版在应用设置中直接配置路径）。
func (s *Server) libraryFolderDir(w http.ResponseWriter, r *http.Request) {
	if s.Library == nil {
		writeError(w, http.StatusServiceUnavailable, "no_library", "曲库服务暂不可用")
		return
	}
	var req struct {
		Dir  *string `json:"dir"`
		Move bool    `json:"move"`
	}
	if !readJSON(w, r, &req) {
		return
	}
	if req.Dir == nil || *req.Dir != "" && strings.TrimSpace(*req.Dir) == "" {
		writeError(w, 400, "bad_dir", "请填写目录，或明确选择恢复默认目录")
		return
	}
	clean, err := library.ValidateFolderDir(*req.Dir)
	if err != nil {
		writeError(w, http.StatusBadRequest, "bad_dir", err.Error())
		return
	}
	effective := clean
	if effective == "" {
		effective = s.Config.MusicDir
	}
	var setStream func(string)
	if s.Stream != nil {
		setStream = s.Stream.SetMusicDir
	}
	if err := s.Library.ChangeMusicDir(r.Context(), clean, effective, req.Move, setStream); err != nil {
		var rule library.ErrSourceRule
		if errors.As(err, &rule) {
			writeError(w, http.StatusBadRequest, "bad_dir", rule.Error())
		} else if errors.Is(err, store.ErrSnapshotChanged) {
			writeError(w, 409, "sync_pending", err.Error())
		} else {
			writeError(w, http.StatusInternalServerError, "internal", "音乐文件夹未切换，请重试")
		}
		return
	}
	s.resetFolderCache()
	s.Log.Info("曲库　音乐文件夹路径已更新")
	writeJSON(w, http.StatusOK, map[string]any{
		"dir":                   effective,
		"folder_configured_dir": clean,
		"folder":                s.folder(),
		"use":                   s.Library.Sources(r.Context()),
		"library":               s.Library.Status(),
	})
}
