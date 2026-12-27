package api

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"path/filepath"
	"slices"
	"sort"
	"strconv"
	"strings"
	"time"

	"trackferry/internal/library"
	"trackferry/internal/names"
	"trackferry/internal/online"
	"trackferry/internal/routing"
	"trackferry/internal/store"
	"trackferry/internal/stream"
)

const (
	defaultSyncLimit = 200
	maxSyncLimit     = 1000
)

// clientTrack 是面向客户端脱敏后的曲目结构（不包含服务端本地文件路径）。
type clientTrack struct {
	ID           int64                    `json:"id"`
	Title        string                   `json:"title"`
	Artist       string                   `json:"artist"`
	Album        string                   `json:"album,omitempty"`
	AlbumID      string                   `json:"album_id,omitempty"`
	DurationMS   int64                    `json:"duration_ms"`
	Format       string                   `json:"format,omitempty"`
	SampleRate   int                      `json:"sample_rate,omitempty"`
	Bits         int                      `json:"bits,omitempty"`
	Size         int64                    `json:"size,omitempty"`
	Cover        string                   `json:"cover,omitempty"`
	Favorite     bool                     `json:"favorite,omitempty"`
	AddedMS      int64                    `json:"added_ms,omitempty"`
	TrackNo      int                      `json:"track_no,omitempty"`
	DiscNo       int                      `json:"disc_no,omitempty"`
	MediaVersion string                   `json:"media_version,omitempty"`
	SourceKind   string                   `json:"source_kind,omitempty"`
	FolderRel    string                   `json:"folder_rel,omitempty"`
	AltFolders   []library.TrackFolderRef `json:"alt_folders,omitempty"`
}

// clientAlbumSummary 是同步返回的专辑摘要。
type clientAlbumSummary struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	Artist  string `json:"artist"`
	Cover   string `json:"cover,omitempty"`
	Tracks  int    `json:"tracks"`
	AddedMS int64  `json:"added_ms,omitempty"`
}

// clientArtistSummary 是同步返回的歌手摘要。
type clientArtistSummary struct {
	Name   string `json:"name"`
	Cover  string `json:"cover,omitempty"`
	Tracks int    `json:"tracks"`
	Albums int    `json:"albums"`
}

// clientPlaylistSummary 是同步返回的歌单摘要。
type clientPlaylistSummary struct {
	ID       string `json:"id"`
	Name     string `json:"name"`
	Source   string `json:"source,omitempty"`
	Count    int    `json:"count"`
	Cover    string `json:"cover,omitempty"`
	ReadOnly bool   `json:"read_only,omitempty"`
	// CanManage 与 Managers 同网页歌单：没有管理权时客户端隐藏删歌、改名、删除。
	CanManage bool                `json:"can_manage"`
	Managers  []store.ListManager `json:"managers"`
}

// clientAlbumID 是曲目所属专辑的标识；来源没给专辑标识时按歌手和专辑名生成一个，
// 客户端只凭它就能把歌归到专辑里。
func clientAlbumID(t store.TrackRow) string {
	if t.AlbumID != "" || t.Album == "" {
		return t.AlbumID
	}
	sum := sha256.Sum256([]byte(t.Artist + "\x00" + t.Album))
	return "name-" + hex.EncodeToString(sum[:8])
}

func clientTrackFrom(t store.TrackRow) clientTrack {
	version := ""
	if t.Cue != nil {
		version = t.Cue.Version
	} else if t.MTimeMS > 0 {
		version = fmt.Sprintf("%d:%d", t.Size, t.MTimeMS)
	}
	return clientTrack{
		ID:           t.ID,
		Title:        t.Title,
		Artist:       t.Artist,
		Album:        t.Album,
		AlbumID:      clientAlbumID(t),
		DurationMS:   t.DurationMS,
		Format:       t.Format,
		SampleRate:   t.SampleRate,
		Bits:         t.Bits,
		Size:         t.Size,
		Cover:        t.Cover,
		Favorite:     t.Favorite,
		AddedMS:      t.AddedMS,
		TrackNo:      t.TrackNo,
		DiscNo:       t.DiscNo,
		MediaVersion: version,
	}
}

func (s *Server) clientTrackFrom(t store.TrackRow) clientTrack {
	if s.Library == nil {
		return clientTrackFrom(t)
	}
	return snapshotTrack(s.Library.Snapshot(), t)
}
func snapshotTrack(view library.SyncSnapshot, t store.TrackRow) clientTrack {
	out := clientTrackFrom(t)
	if primary, alts, ok := view.TrackFolderInfo(t.ID); ok {
		out.SourceKind = primary.SourceKind
		out.FolderRel = primary.FolderRel
		out.AltFolders = alts
	}
	return out
}

// clientCatalog 是归好类的全部专辑和歌手，合唱已按人拆开；tag 随内容变化。
func clientCatalog(view library.SyncSnapshot) ([]clientAlbumSummary, []clientArtistSummary, string) {
	grouped, singers := view.Groups()
	albums := make([]clientAlbumSummary, 0, len(grouped))
	for _, a := range grouped {
		albums = append(albums, clientAlbumSummary{ID: a.ID, Name: a.Name, Artist: a.Artist, Cover: a.Cover, Tracks: a.Tracks, AddedMS: a.AddedMS})
	}
	// 曲库只给带专辑标识的歌归类，其余按歌手和专辑名归。
	at := map[string]int{}
	for t := range view.Each {
		if t.AlbumID != "" || t.Album == "" {
			continue
		}
		id := clientAlbumID(t)
		k, ok := at[id]
		if !ok {
			k = len(albums)
			at[id] = k
			albums = append(albums, clientAlbumSummary{ID: id, Name: t.Album, Artist: t.Artist})
		}
		a := &albums[k]
		a.Tracks++
		a.AddedMS = max(a.AddedMS, t.AddedMS)
		if a.Cover == "" {
			a.Cover = t.Cover
		}
	}
	sort.Slice(albums, func(i, j int) bool {
		if albums[i].AddedMS != albums[j].AddedMS {
			return albums[i].AddedMS > albums[j].AddedMS
		}
		return albums[i].ID < albums[j].ID
	})
	count := map[string]int{}
	for _, a := range albums {
		seen := map[string]bool{}
		for _, n := range names.Artists(a.Artist) {
			if !seen[n] {
				seen[n] = true
				count[n]++
			}
		}
	}
	artists := make([]clientArtistSummary, 0, len(singers))
	for _, a := range singers {
		n := 0
		if keys := names.Artists(a.Name); len(keys) > 0 {
			n = count[keys[0]]
		}
		artists = append(artists, clientArtistSummary{Name: a.Name, Cover: a.Cover, Tracks: a.Tracks, Albums: n})
	}
	h := sha256.New()
	_ = json.NewEncoder(h).Encode(albums)
	_ = json.NewEncoder(h).Encode(artists)
	return albums, artists, hex.EncodeToString(h.Sum(nil)[:8])
}

func (s *Server) clientPlaylistSummaries(ctx context.Context) []clientPlaylistSummary {
	if s.Lists == nil {
		return []clientPlaylistSummary{}
	}
	ctx, cancel := context.WithTimeout(ctx, 5*time.Second)
	defer cancel()
	pls, err := s.Lists.BrowsePlaylists(ctx, "all")
	if err != nil {
		return []clientPlaylistSummary{}
	}
	out := make([]clientPlaylistSummary, 0, len(pls))
	for _, d := range s.decorateLists(ctx, principalOrFamily(ctx), pls) {
		out = append(out, clientPlaylistSummary{
			ID:        d.ID,
			Name:      d.Name,
			Source:    firstNonEmpty(d.From, d.Source),
			Count:     d.Tracks,
			Cover:     d.Cover,
			ReadOnly:  d.ReadOnly,
			CanManage: d.CanManage,
			Managers:  d.Managers,
		})
	}
	return out
}

// clientLibrarySync 按曲库版本号增量同步曲目、专辑、歌手、歌单摘要与删除 ID；
// 当 since=0 或过旧时返回 full_sync=true 并提供分页游标。
func (s *Server) clientLibrarySync(w http.ResponseWriter, r *http.Request) {
	if s.Library == nil {
		writeError(w, http.StatusServiceUnavailable, "no_library", "曲库服务暂不可用")
		return
	}
	q := r.URL.Query()
	var since int64
	if raw := strings.TrimSpace(q.Get("since")); raw != "" {
		v, err := strconv.ParseInt(raw, 10, 64)
		if err != nil || v < 0 {
			writeError(w, http.StatusBadRequest, "bad_since", "since 必须为非负整数")
			return
		}
		since = v
	}
	var cursor int64
	if raw := strings.TrimSpace(q.Get("cursor")); raw != "" {
		v, err := strconv.ParseInt(raw, 10, 64)
		if err != nil || v < 0 {
			writeError(w, http.StatusBadRequest, "bad_cursor", "cursor 必须为非负整数")
			return
		}
		cursor = v
	}
	limit := defaultSyncLimit
	if raw := strings.TrimSpace(q.Get("limit")); raw != "" {
		v, err := strconv.Atoi(raw)
		if err != nil || v <= 0 {
			writeError(w, http.StatusBadRequest, "bad_limit", "limit 必须为正整数")
			return
		}
		limit = min(v, maxSyncLimit)
	}

	ctx := r.Context()
	view := s.Library.Snapshot()
	latestVersion := view.Version()
	minVersion, err := s.Store.MinLibraryVersion(ctx)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
		return
	}

	if minVersion > latestVersion {
		writeError(w, 503, "sync_pending", "曲库正在切换，请稍后重试")
		return
	}
	needFull := since == 0 || cursor > 0 || since < minVersion || since > latestVersion
	if needFull {
		rows, hasMore := view.Page(cursor, limit)
		page := make([]clientTrack, 0, len(rows))
		var nextCursor int64
		for _, t := range rows {
			page = append(page, snapshotTrack(view, t))
			nextCursor = t.ID
		}
		if !hasMore {
			nextCursor = 0
		}
		albums := []clientAlbumSummary{}
		artists := []clientArtistSummary{}
		playlists := []clientPlaylistSummary{}
		catalogTag := ""
		if cursor == 0 {
			albums, artists, catalogTag = clientCatalog(view)
			playlists = s.clientPlaylistSummaries(ctx)
		}
		writeListJSON(w, r, len(albums)+len(artists)+len(playlists), map[string]any{
			"version":              latestVersion,
			"latest_version":       latestVersion,
			"full_sync":            true,
			"has_more":             hasMore,
			"next_cursor":          nextCursor,
			"tracks":               page,
			"deleted_track_ids":    []int64{},
			"albums":               albums,
			"artists":              artists,
			"catalog_tag":          catalogTag,
			"playlists":            playlists,
			"deleted_playlist_ids": []string{},
		})
		return
	}

	changes, err := s.Store.LibraryChangesThrough(ctx, since, latestVersion, limit+1)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
		return
	}
	hasMore := false
	if len(changes) > limit {
		hasMore = true
		changes = changes[:limit]
	}

	trackAction := make(map[int64]string)
	playlistDeleted := make(map[string]bool)
	playlistTouched := false
	pageVersion := since
	for _, c := range changes {
		if c.Version > pageVersion {
			pageVersion = c.Version
		}
		switch c.EntityType {
		case store.EntityTrack:
			if id, perr := strconv.ParseInt(c.EntityID, 10, 64); perr == nil && id > 0 {
				trackAction[id] = c.Action
			}
		case store.EntityPlaylist:
			if c.Action == store.ChangeDelete {
				playlistDeleted[c.EntityID] = true
			} else {
				delete(playlistDeleted, c.EntityID)
				playlistTouched = true
			}
		}
	}
	if !hasMore && latestVersion > pageVersion {
		pageVersion = latestVersion
	}

	tracks := []clientTrack{}
	deletedTrackIDs := []int64{}
	seen := make(map[int64]bool, len(trackAction))
	for id, act := range trackAction {
		t, ok := view.Track(id)
		// 分轨可能在后续页恢复原编号。客户端攒齐所有页才删除，
		// 所以当前仍独立存在的编号要发更新，合并到别首歌的仍发删除。
		if act == store.ChangeDelete && (!ok || t.ID != id) {
			deletedTrackIDs = append(deletedTrackIDs, id)
			continue
		}
		// Only emit the canonical copy. Disabled sources are absent from
		// this published view and source changes already force a full reset.
		if ok && !seen[t.ID] {
			seen[t.ID] = true
			tracks = append(tracks, snapshotTrack(view, t))
		}
	}
	sort.Slice(tracks, func(i, j int) bool { return tracks[i].ID < tracks[j].ID })
	slices.Sort(deletedTrackIDs)

	// 最后一页带上归好类的整份专辑和歌手，客户端直接换上；和它手里的一样就不再发。
	albums, artists, catalogTag := []clientAlbumSummary{}, []clientArtistSummary{}, ""
	if !hasMore {
		albums, artists, catalogTag = clientCatalog(view)
		if catalogTag == q.Get("catalog") {
			albums, artists = []clientAlbumSummary{}, []clientArtistSummary{}
		}
	}
	playlists := []clientPlaylistSummary{}
	if playlistTouched {
		playlists = s.clientPlaylistSummaries(ctx)
	}
	deletedPlaylistIDs := make([]string, 0, len(playlistDeleted))
	for id := range playlistDeleted {
		deletedPlaylistIDs = append(deletedPlaylistIDs, id)
	}
	slices.Sort(deletedPlaylistIDs)

	writeListJSON(w, r, len(albums)+len(artists)+len(playlists), map[string]any{
		"version":              pageVersion,
		"latest_version":       latestVersion,
		"full_sync":            false,
		"has_more":             hasMore,
		"next_cursor":          int64(0),
		"tracks":               tracks,
		"deleted_track_ids":    deletedTrackIDs,
		"albums":               albums,
		"artists":              artists,
		"catalog_tag":          catalogTag,
		"playlists":            playlists,
		"deleted_playlist_ids": deletedPlaylistIDs,
	})
}

func parseClientQuality(raw string) (kbps int, quality string, ok bool) {
	q := strings.ToLower(strings.TrimSpace(raw))
	switch q {
	case "", "original":
		return 0, "original", true
	case "320":
		return 320, "320", true
	case "192":
		return 192, "192", true
	case "128":
		return 128, "128", true
	default:
		return 0, "", false
	}
}

func trackETag(t store.TrackRow, quality, codec string) string {
	if t.Cue != nil {
		return `"` + t.Cue.Version + `"`
	}
	raw := fmt.Sprintf("track:%d:%d:%d:%s:%s", t.ID, t.Size, t.MTimeMS, quality, codec)
	sum := sha256.Sum256([]byte(raw))
	return `"` + hex.EncodeToString(sum[:8]) + `"`
}

func ifNoneMatchHit(headerVal, etag string) bool {
	if headerVal == "" || etag == "" {
		return false
	}
	for _, part := range strings.Split(headerVal, ",") {
		p := strings.TrimSpace(part)
		if p == "*" || p == etag || strings.TrimPrefix(p, "W/") == etag {
			return true
		}
	}
	return false
}

func safeDownloadFilename(t store.TrackRow, kbps int, aac bool) string {
	base := strings.TrimSpace(strings.Trim(t.Artist+" - "+t.Title, " -"))
	if base == "" {
		base = fmt.Sprintf("track-%d", t.ID)
	}
	base = strings.NewReplacer("/", "_", "\\", "_", "\"", "'", "\r", "", "\n", "").Replace(base)
	ext := strings.ToLower(filepath.Ext(t.Path))
	if t.Cue != nil && (t.Cue.Local == nil || kbps == 0) {
		return base + "." + t.Format
	}
	if kbps > 0 {
		if aac {
			ext = ".m4a"
		} else {
			ext = ".mp3"
		}
	} else {
		// .strm / .m3u8 是指向/清单占位扩展名，导出原音质时改为实际音频格式后缀
		if ext == ".strm" || ext == ".m3u8" || ext == ".m3u" {
			if ext == ".m3u8" || ext == ".m3u" {
				ext = ".mp3"
			} else if f := strings.ToLower(strings.TrimSpace(t.Format)); f != "" && f != "strm" && f != "m3u8" && f != "m3u" {
				ext = "." + f
			} else {
				ext = ".mp3"
			}
		} else if ext == "" && t.Format != "" {
			ext = "." + strings.ToLower(t.Format)
		}
		if ext == ".alac" { // the codec's name; the file is an M4A
			ext = ".m4a"
		}
	}
	return base + ext
}

// clientStream 提供在线播放流（/stream/{ref}）与离线下载（/download/{ref}），
// 支持 quality=original|320|192|128、标准 HTTP Range 断点续传与 ETag 校验。
func (s *Server) clientStream(download bool) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if s.Stream == nil {
			writeError(w, http.StatusServiceUnavailable, "no_stream", "音频流服务暂不可用")
			return
		}
		ref := strings.TrimSpace(r.PathValue("ref"))
		if ref == "" {
			writeError(w, http.StatusBadRequest, "bad_ref", "缺少曲目引用")
			return
		}
		kbps, quality, ok := parseClientQuality(r.URL.Query().Get("quality"))
		if !ok {
			writeError(w, http.StatusBadRequest, "bad_quality", "quality 仅支持 original、320、192 或 128")
			return
		}
		codec := strings.ToLower(strings.TrimSpace(r.URL.Query().Get("codec")))
		if codec != "" && codec != "mp3" && codec != "aac" {
			writeError(w, http.StatusBadRequest, "bad_codec", "codec 仅支持 mp3 或 aac")
			return
		}

		// 在线音源引用：online:<key>
		if onlineKey, isOnline := strings.CutPrefix(ref, "online:"); isOnline {
			if onlineKey == "" || len(onlineKey) > maxOnlineKey || s.Router == nil || s.Dispatcher == nil || s.Dispatcher.Open == nil {
				writeError(w, http.StatusNotFound, "no_audio", "这首在线歌曲暂不可播")
				return
			}
			sum := sha256.Sum256([]byte("online:" + onlineKey + ":" + quality))
			etag := `"` + hex.EncodeToString(sum[:8]) + `"`
			w.Header().Set("ETag", etag)
			w.Header().Set("Accept-Ranges", "bytes")
			if ifNoneMatchHit(r.Header.Get("If-None-Match"), etag) {
				w.WriteHeader(http.StatusNotModified)
				return
			}
			if download {
				w.Header().Set("Content-Disposition", `attachment; filename="online-track.mp3"`)
			}
			x := s.here.take(onlineKey, func() (stream.Opener, string, error) {
				ctx, cancel := context.WithTimeout(context.WithoutCancel(r.Context()), 20*time.Second)
				defer cancel()
				title, artist := r.URL.Query().Get("title"), r.URL.Query().Get("artist")
				if len(title)+len(artist) > 600 {
					title, artist = "", ""
				}
				f, err := s.Router.TakeOnline(ctx, onlineKey, title, artist)
				if err != nil {
					return nil, "", err
				}
				rt := routing.FromOnline(f)
				return s.Dispatcher.Open(rt, online.Player{Browser: true}), rt.Label(), nil
			})
			switch {
			case errors.Is(x.err, online.ErrGone):
				writeError(w, http.StatusNotFound, "gone", x.err.Error())
			case x.err != nil:
				writeError(w, http.StatusBadGateway, "no_audio", "这首放不了："+x.err.Error())
			default:
				s.Stream.ProxyHere(w, r, func(ctx context.Context, rng string) (*http.Response, error) {
					resp, err := x.open(ctx, rng)
					if err != nil && ctx.Err() == nil {
						s.here.drop(onlineKey, x)
					}
					return resp, err
				}, onlineKey, x.label)
			}
			return
		}

		// 曲库引用：<id> 或 track:<id>
		if s.Library == nil {
			writeError(w, http.StatusServiceUnavailable, "no_library", "曲库服务暂不可用")
			return
		}
		rawID := strings.TrimPrefix(ref, "track:")
		id, err := strconv.ParseInt(rawID, 10, 64)
		if err != nil || id <= 0 {
			writeError(w, http.StatusBadRequest, "bad_ref", "曲目引用格式无效")
			return
		}
		t, found := s.Library.Track(id)
		if !found {
			writeError(w, http.StatusNotFound, "no_track", "曲库里没有这首歌了")
			return
		}

		local := t.Cue != nil && t.Cue.Local != nil
		recovered := s.Library.OriginalOnly(t.Path)
		if (local || recovered) && !s.Stream.FFmpeg() {
			kbps, quality, codec = 0, "original", ""
		}
		aac := codec == "aac"
		etag := trackETag(t, quality, codec)
		if local && kbps > 0 {
			etag = fmt.Sprintf("%q", fmt.Sprintf("%s-%d-%t", t.Cue.Version, kbps, aac && s.Stream.AAC()))
		}
		w.Header().Set("ETag", etag)
		w.Header().Set("Accept-Ranges", "bytes")
		w.Header().Set("Cache-Control", "private, max-age=3600")
		if !local && ifNoneMatchHit(r.Header.Get("If-None-Match"), etag) {
			w.WriteHeader(http.StatusNotModified)
			return
		}

		if download {
			fname := safeDownloadFilename(t, kbps, aac && s.Stream.AAC())
			w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename="%s"; filename*=UTF-8''%s`, fname, url.PathEscape(fname)))
		}

		label := strings.Trim(t.Artist+" - "+t.Title, " -")
		if kbps > 0 && s.smaller(t, kbps) {
			err := s.Stream.SongHereAt(w, r, t.Path, label, kbps, aac)
			switch {
			case err == nil:
				return
			case r.Context().Err() != nil:
				return
			}
			if s.Log != nil {
				s.Log.Warn("客户端　转码失败，回退原文件", "歌", label, "码率", kbps, "原因", err)
			}
		}
		if (local || recovered) && download && kbps > 0 {
			fname := safeDownloadFilename(t, 0, false)
			w.Header().Set("Content-Disposition", fmt.Sprintf("attachment; filename=%q; filename*=UTF-8''%s", fname, url.PathEscape(fname)))
		}
		if err := s.Stream.SongHere(w, r, t.Path, label, r.URL.Query().Get("index") == "1"); err != nil {
			if errors.Is(err, stream.ErrHLSNeedsFFmpeg) {
				writeError(w, http.StatusNotImplemented, "no_ffmpeg", err.Error())
				return
			}
			writeError(w, http.StatusNotFound, "no_audio", "这首歌暂时读不到")
		}
	}
}

// clientCover 复用封面服务，不依赖 s.Feiniu（只要 s.Library != nil 即可服务本地封面与平台封面）。
func (s *Server) clientCover(w http.ResponseWriter, r *http.Request) {
	if s.Library == nil {
		writeError(w, http.StatusNotFound, "no_cover", "没有这张封面")
		return
	}
	s.cover(w, r)
}
