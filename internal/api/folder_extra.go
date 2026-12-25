package api

import (
	"errors"
	"net/http"
	"os"
	"path/filepath"
	"slices"
	"strings"

	"trackferry/internal/library"
)

// libraryFolderAdd adds one more folder to the library: {"dir": "/vol2/1000/Live"}.
func (s *Server) libraryFolderAdd(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Dir string `json:"dir"`
	}
	if !readJSON(w, r, &req) {
		return
	}
	if !s.Packaged && s.Library.Sources(r.Context()).FolderWhy == library.FolderNotDocker {
		writeError(w, http.StatusConflict, "not_docker", "音乐文件夹只在 Docker 部署或飞牛应用包里能用。")
		return
	}
	added, err := s.Library.AddFolder(r.Context(), req.Dir)
	if err != nil {
		s.folderError(w, err, "文件夹没有加上，请重试")
		return
	}
	s.Log.Info("曲库　添加了文件夹", "名字", added.Name)
	s.folderChanged(w, r)
}

// libraryFolderRemove takes an added folder out of the library. Its files are not touched.
func (s *Server) libraryFolderRemove(w http.ResponseWriter, r *http.Request) {
	name := r.PathValue("name")
	if err := s.Library.RemoveFolder(r.Context(), name); err != nil {
		s.folderError(w, err, "文件夹没有移除，请重试")
		return
	}
	s.Log.Info("曲库　移除了文件夹", "名字", name)
	s.folderChanged(w, r)
}

func (s *Server) folderError(w http.ResponseWriter, err error, other string) {
	var rule library.ErrSourceRule
	if errors.As(err, &rule) {
		writeError(w, http.StatusBadRequest, "bad_dir", rule.Error())
		return
	}
	s.Log.Warn("曲库　改文件夹出错", "原因", err)
	writeError(w, http.StatusInternalServerError, "internal", other)
}

func (s *Server) folderChanged(w http.ResponseWriter, r *http.Request) {
	s.resetFolderCache()
	writeJSON(w, http.StatusOK, map[string]any{
		"folder_extra": s.Library.ExtraStates(),
		"folder":       s.folder(),
		"use":          s.Library.Sources(r.Context()),
		"library":      s.Library.Status(),
	})
}

// libraryFolderBrowse lists the folders inside ?dir= for picking one. Without dir it tells where
// to start: on fnOS the folders the user authorised and the volumes, else the top level.
func (s *Server) libraryFolderBrowse(w http.ResponseWriter, r *http.Request) {
	dir := strings.TrimSpace(r.URL.Query().Get("dir"))
	if dir != "" && !filepath.IsAbs(dir) {
		writeError(w, http.StatusBadRequest, "bad_dir", "请填写以 / 开头的完整路径。")
		return
	}
	start := dir == ""
	if start {
		dir = "/"
	}
	dirs, err := library.Browse(dir)
	if err != nil {
		s.folderError(w, err, "文件夹列不出来，请重试")
		return
	}
	resp := map[string]any{"dir": "", "parent": "", "authorized": []library.FolderChoice{}}
	if start {
		if s.Packaged {
			dirs = slices.DeleteFunc(dirs, func(d library.FolderChoice) bool { return !strings.HasPrefix(d.Name, "vol") })
			resp["authorized"] = authorizedFolders(os.Getenv("TRIM_DATA_ACCESSIBLE_PATHS"))
		}
	} else {
		clean := filepath.Clean(dir)
		resp["dir"] = clean
		if p := filepath.Dir(clean); p != "/" {
			resp["parent"] = p
		}
	}
	resp["dirs"] = dirs
	writeJSON(w, http.StatusOK, resp)
}

// authorizedFolders reads fnOS's list of the folders the user authorised for the app.
func authorizedFolders(list string) []library.FolderChoice {
	out := []library.FolderChoice{}
	for _, p := range strings.Split(list, ":") {
		clean, err := library.ValidateFolderDir(p)
		if err != nil || clean == "" {
			continue
		}
		if fi, err := os.Stat(clean); err != nil || !fi.IsDir() {
			continue
		}
		c := library.FolderChoice{Name: filepath.Base(clean), Path: clean}
		if !slices.Contains(out, c) {
			out = append(out, c)
		}
	}
	return out
}
