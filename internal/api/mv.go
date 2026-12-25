package api

import (
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"os"
	"strconv"
	"time"

	"trackferry/internal/library"
)

// 歌曲的 MV。歌曲数据里不加字段：客户端先取一份「哪些歌有 MV」的编号清单，点开时再问那一首。

type mvView struct {
	ID         int64  `json:"id"`
	Name       string `json:"name"` // 文件名，不含目录和后缀
	Container  string `json:"container"`
	Video      string `json:"video"` // 编码；空：不知道
	Audio      string `json:"audio"`
	Width      int    `json:"width"`
	Height     int    `json:"height"`
	DurationMS int64  `json:"duration_ms"`
	Size       int64  `json:"size"`
	Auto       bool   `json:"auto"` // 自动配上的；管理员指定的为 false
}

func mvViews(mvs []library.MV) []mvView {
	out := []mvView{}
	for _, v := range mvs {
		out = append(out, mvView{v.ID, v.Name(), v.Container, v.Video, v.Audio, v.Width, v.Height, v.DurationMS, v.Size, v.Auto})
	}
	return out
}

func (s *Server) mvError(w http.ResponseWriter, err error) {
	var rule library.ErrSourceRule
	switch {
	case errors.Is(err, library.ErrNoMV):
		writeError(w, http.StatusNotFound, "no_mv", err.Error())
	case errors.As(err, &rule):
		writeError(w, http.StatusBadRequest, "bad_dir", rule.Error())
	default:
		s.Log.Warn("MV　读取出错", "原因", err)
		writeError(w, http.StatusInternalServerError, "internal", "MV 暂时读不出来，请稍后重试")
	}
}

// mvTrack 取地址里的歌曲编号，曲库里没有时已经回了 404。
func (s *Server) mvTrack(w http.ResponseWriter, r *http.Request) (int64, bool) {
	id, err := strconv.ParseInt(r.PathValue("track"), 10, 64)
	if err == nil && s.Library != nil {
		if _, ok := s.Library.Track(id); ok {
			return id, true
		}
	}
	writeError(w, http.StatusNotFound, "no_track", "曲库里没有这首歌了")
	return 0, false
}

func (s *Server) mvList(w http.ResponseWriter, r *http.Request) {
	rev, ids := "0", []int64{}
	if s.Library != nil {
		var err error
		if rev, ids, err = s.Library.MVTracks(r.Context()); err != nil {
			s.mvError(w, err)
			return
		}
	}
	etag := `"` + rev + `"`
	w.Header().Set("ETag", etag)
	w.Header().Set("Cache-Control", "private, no-cache")
	if ifNoneMatchHit(r.Header.Get("If-None-Match"), etag) {
		w.WriteHeader(http.StatusNotModified)
		return
	}
	// writeJSON 会改成 no-store，浏览器就不留 ETag 了。
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	_ = json.NewEncoder(w).Encode(map[string]any{"rev": rev, "tracks": ids})
}

func (s *Server) mvOf(w http.ResponseWriter, r *http.Request) {
	track, ok := s.mvTrack(w, r)
	if !ok {
		return
	}
	mvs, err := s.Library.MVOf(r.Context(), track)
	if err != nil {
		s.mvError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": mvViews(mvs)})
}

// mvSave 是管理员的选择：{"video":7} 指定，0 不要，null 恢复自动。
func (s *Server) mvSave(w http.ResponseWriter, r *http.Request) {
	track, ok := s.mvTrack(w, r)
	if !ok {
		return
	}
	var req struct {
		Video json.RawMessage `json:"video"`
	}
	if !readJSON(w, r, &req) {
		return
	}
	var video *int64
	if req.Video == nil || json.Unmarshal(req.Video, &video) != nil || video != nil && *video < 0 {
		writeError(w, http.StatusBadRequest, "bad_video", "video 要写视频编号、0 或 null")
		return
	}
	if err := s.Library.SetMV(r.Context(), track, video); err != nil {
		s.mvError(w, err)
		return
	}
	s.mvOf(w, r)
}

func (s *Server) mvPool(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query().Get("q")
	if len([]rune(q)) > 100 {
		writeError(w, http.StatusBadRequest, "too_long", "搜索词太长了")
		return
	}
	found, total, err := s.Library.MVPool(r.Context(), q, 50)
	if err != nil {
		s.mvError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": mvViews(found), "total": total})
}

func (s *Server) mvFolders(w http.ResponseWriter, r *http.Request) { s.mvFoldersReply(w, r, nil) }

// mvFoldersReply 的 covered 只在保存后有：没有单独存下的那些；scanning 只在后台仍在扫描或读视频信息时带出。
func (s *Server) mvFoldersReply(w http.ResponseWriter, r *http.Request, covered []string) {
	scanning := s.Library.MVScanning()
	folders, auto, err := s.Library.MVFolders(r.Context())
	if err != nil {
		s.mvError(w, err)
		return
	}
	out := map[string]any{"folders": folders, "auto": auto}
	if scanning || s.Library.MVScanning() {
		out["scanning"] = true
	}
	if covered != nil {
		out["covered"] = covered
		s.Log.Info("MV　改了文件夹", "个数", len(folders))
	}
	writeJSON(w, http.StatusOK, out)
}

func (s *Server) mvFoldersSave(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Folders []string `json:"folders"`
	}
	if !readJSON(w, r, &req) {
		return
	}
	if req.Folders == nil {
		writeError(w, http.StatusBadRequest, "bad_dir", "folders 要写全部 MV 文件夹，清空时写 []")
		return
	}
	covered, err := s.Library.SetMVFolders(r.Context(), req.Folders)
	if err != nil {
		s.mvError(w, err)
		return
	}
	s.mvFoldersReply(w, r, covered)
}

var videoTypes = map[string]string{"mp4": "video/mp4", "mov": "video/quicktime", "mkv": "video/x-matroska", "webm": "video/webm", "avi": "video/x-msvideo",
	"ts": "video/mp2t", "mpeg": "video/mpeg", "wmv": "video/x-ms-wmv", "flv": "video/x-flv"}

// mvStream 边读边发原文件，支持分段。只给配给这首歌的视频，只认编号。
func (s *Server) mvStream(w http.ResponseWriter, r *http.Request) {
	track, ok := s.mvTrack(w, r)
	if !ok {
		return
	}
	var id int64
	if v := r.URL.Query().Get("v"); v != "" {
		var err error
		if id, err = strconv.ParseInt(v, 10, 64); err != nil || id <= 0 {
			writeError(w, http.StatusBadRequest, "bad_video", "视频编号无效")
			return
		}
	}
	f, mv, err := s.Library.OpenMV(r.Context(), track, id)
	if err != nil {
		s.mvError(w, err)
		return
	}
	defer f.Close()
	fi, err := f.Stat()
	if err != nil {
		s.mvError(w, library.ErrNoMV)
		return
	}
	// 视频比普通接口的写超时长得多，和音频取流一样放宽。
	_ = http.NewResponseController(w).SetWriteDeadline(time.Now().Add(3 * time.Hour))
	h := w.Header()
	h.Set("Content-Type", videoTypes[mv.Container])
	h.Set("ETag", fmt.Sprintf(`"mv-%d-%x-%x"`, mv.ID, fi.Size(), fi.ModTime().UnixMilli()))
	h.Set("Cache-Control", "private, no-store")
	h.Set("X-Accel-Buffering", "no") // 反向代理不要先把整个视频存到磁盘
	http.ServeContent(w, r, "", fi.ModTime(), &mvFile{File: f, next: time.Now().Add(mvRecheck), allowed: func() bool { return s.stillAllowed(r) }})
}

// mvRecheck 是取流途中隔多久再核对一次登录。浏览器可能一个请求就取完整个视频，只在开头查不够。
var mvRecheck = 10 * time.Second

type mvFile struct {
	*os.File
	next    time.Time
	allowed func() bool
}

func (f *mvFile) Read(p []byte) (int, error) {
	if now := time.Now(); now.After(f.next) {
		if !f.allowed() {
			return 0, errors.New("登录已失效")
		}
		f.next = now.Add(mvRecheck)
	}
	return f.File.Read(p)
}
