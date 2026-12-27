package api

import (
	"context"
	"crypto/sha256"
	"net"
	"net/http"
	"net/netip"
	"os"
	"regexp"
	"strings"
	"time"
	"unicode/utf8"

	"trackferry/internal/store"
)

const (
	clientAPI             = "/api/client/v1"
	clientProtocolVersion = 1
	clientTouchInterval   = 30 * time.Second
)

type clientDeviceKey struct{}

type clientSeenEntry struct {
	at   time.Time
	link string
}

var clientContainerIDRe = regexp.MustCompile(`^[0-9a-f]{12}([0-9a-f]{52})?$`)

// mountClientV1 在主端口（默认 18561）挂载通用原生客户端通道 /api/client/v1。
func (s *Server) mountClientV1(mux *http.ServeMux) {
	// 免登录探活与配对/密码换令牌入口
	pub := func(pattern string, h http.HandlerFunc) {
		s.recordRoute(pattern, RoutePublic)
		mux.HandleFunc(pattern, h)
	}
	pub("GET "+clientAPI+"/ping", s.clientPing)
	pub("POST "+clientAPI+"/pair", s.clientPairStart)
	pub("GET "+clientAPI+"/pair/{id}", s.clientPairStatus)
	pub("POST "+clientAPI+"/pair/qr", s.clientPairQRRedeem)
	pub("POST "+clientAPI+"/auth", s.clientPasswordAuth)

	// 成员可批准配对、扫码及管理设备，处理函数按角色限制操作范围。
	member := func(pattern string, h http.HandlerFunc) {
		s.recordRoute(pattern, RouteMember)
		mux.Handle(pattern, s.requireRole(RouteMember, h))
	}
	admin := func(pattern string, h http.HandlerFunc) {
		s.recordRoute(pattern, RouteAdmin)
		mux.Handle(pattern, s.requireRole(RouteAdmin, h))
	}
	member("POST "+clientAPI+"/pair/approve", s.clientPairApprove)
	member("POST "+clientAPI+"/pair/{id}/approve", s.clientPairApprove)
	admin("POST "+clientAPI+"/pair/{id}/reject", s.clientPairReject)
	member("POST "+clientAPI+"/pair/qr/create", s.clientPairQRCreate)
	member("GET "+clientAPI+"/devices", s.clientDevicesList)
	member("PATCH "+clientAPI+"/devices/{id}", s.clientDeviceRename)
	member("DELETE "+clientAPI+"/devices/{id}", s.clientDeviceRevoke)

	// 客户端设备鉴权接口（Authorization: Bearer <device_token>）
	dev := func(pattern string, h http.HandlerFunc) {
		s.recordRoute(pattern, RouteClient)
		mux.Handle(pattern, s.clientAuth(h))
	}
	dev("GET "+clientAPI+"/me", s.clientMe)
	dev("PUT "+clientAPI+"/me/experience", s.experienceUpdate)
	dev("POST "+clientAPI+"/network/ack", s.clientNetworkAck)
	dev("POST "+clientAPI+"/logout", s.clientLogout)
	// 网页会话和原生端设备都能用
	either := func(pattern string, h http.HandlerFunc) {
		s.recordRoute(pattern, RouteMember)
		device, web := s.clientAuth(h), s.requireRole(RouteMember, h)
		mux.HandleFunc(pattern, func(w http.ResponseWriter, r *http.Request) {
			if r.Header.Get("Authorization") != "" {
				device.ServeHTTP(w, r)
				return
			}
			web.ServeHTTP(w, r)
		})
	}
	either("GET "+clientAPI+"/update", s.clientUpdateStatus)
	either("POST "+clientAPI+"/update/app", s.clientUpdatePrepare)
	either("GET "+clientAPI+"/update/app/file", s.clientUpdateFile)
	either("POST "+clientAPI+"/play-sessions", s.playSessionCreate)
	either("GET "+clientAPI+"/play-sessions", s.playSessionList)
	either("DELETE "+clientAPI+"/play-sessions", s.playSessionDelete)
	either("DELETE "+clientAPI+"/play-sessions/{id}", s.playSessionDelete)
	either("POST "+clientAPI+"/play-sessions/{id}/restore", s.playSessionRestore)
	either("GET "+clientAPI+"/play-sessions/{id}/window", s.playSessionWindow)
	either("GET "+clientAPI+"/play-sessions/{id}/find", s.playSessionFind)
	either("GET "+clientAPI+"/play-sessions/{id}/order", s.playSessionOrder)
	either("POST "+clientAPI+"/play-sessions/{id}/ops", s.playSessionOps)
	dev("POST "+clientAPI+"/update/server/check", s.clientUpdateServerCheck)
	dev("POST "+clientAPI+"/update/server/install", s.clientUpdateServerInstall)

	// SSE 实时事件流（支持 Bearer Header 与 ?token= 查询参数兼容）
	s.recordRoute("GET "+clientAPI+"/live", RouteClient)
	mux.Handle("GET "+clientAPI+"/live", s.clientAuthWithQuery(http.HandlerFunc(s.clientLive)))

	// 曲库同步、音频流/下载与封面（封面不依赖 s.Feiniu，只要 s.Library != nil 即可服务本地封面）
	dev("GET "+clientAPI+"/library/sync", s.clientLibrarySync)
	dev("GET "+clientAPI+"/folders/tree", s.clientFoldersTree)
	dev("GET "+clientAPI+"/folders/{id}", s.clientFolderDetail)
	dev("GET "+clientAPI+"/stream/{ref}", s.clientStream(false))
	dev("GET "+clientAPI+"/download/{ref}", s.clientStream(true))
	dev("GET "+clientAPI+"/cover/{id...}", s.clientCover)
	dev("GET "+clientAPI+"/mv", s.mvList)
	dev("GET "+clientAPI+"/mv/{track}", s.mvOf)
	dev("GET "+clientAPI+"/mv/{track}/stream", s.mvStream)
	// 管理 MV 文件夹和改配：复用网页的处理函数和管理员权限检查，普通成员 403。
	clientAdmin := func(pattern string, h http.HandlerFunc) {
		s.recordRoute(pattern, RouteClient)
		mux.Handle(pattern, s.clientAuth(s.requireRole(RouteAdmin, h)))
	}
	clientAdmin("PUT "+clientAPI+"/mv/{track}", s.mvSave)
	clientAdmin("GET "+clientAPI+"/mv/pool", s.mvPool)
	clientAdmin("GET "+clientAPI+"/mv/folders", s.mvFolders)
	clientAdmin("PUT "+clientAPI+"/mv/folders", s.mvFoldersSave)

	// 复用现有业务层：搜索、歌词、收藏、歌单与进度记忆、榜单、热评、输出设备与播放接力
	dev("GET "+clientAPI+"/search", s.clientSearch)
	dev("GET "+clientAPI+"/lyrics", s.clientLyrics)
	dev("GET "+clientAPI+"/tracks/{id}/lyrics", s.clientTrackLyrics)
	dev("GET "+clientAPI+"/tracks/{id}/lyrics/candidates", s.trackLyricsCandidates)
	dev("PUT "+clientAPI+"/tracks/{id}/lyrics/choice", s.trackLyricsChoiceSave)
	dev("GET "+clientAPI+"/online/lyrics/candidates", s.onlineLyricsCandidates)
	dev("PUT "+clientAPI+"/online/lyrics/choice", s.onlineLyricsChoiceSave)
	dev("PUT "+clientAPI+"/lyrics/offset", s.clientLyricsOffset)
	dev("PUT "+clientAPI+"/tracks/{id}/lyrics/offset", s.clientTrackLyricsOffset)

	dev("GET "+clientAPI+"/favorites", s.clientFavorites)
	dev("POST "+clientAPI+"/favorites", s.clientFavoriteAdd)
	dev("DELETE "+clientAPI+"/favorites", s.clientFavoriteRemove)

	dev("GET "+clientAPI+"/playlists", s.clientPlaylists)
	dev("GET "+clientAPI+"/playlists/export.zip", s.listsExportZip)
	dev("GET "+clientAPI+"/playlists/{guid}/export", s.listExport)
	dev("POST "+clientAPI+"/playlists/import/preview", s.listImportPreview)
	dev("POST "+clientAPI+"/playlists/import/commit", s.listImportCommit)
	dev("GET "+clientAPI+"/playlists/{id}", s.clientPlaylistDetail)
	dev("GET "+clientAPI+"/lists/{id}/about", s.clientListAbout)
	dev("PUT "+clientAPI+"/playlists/{id}/progress", s.clientPlaylistProgress)
	dev("PUT "+clientAPI+"/lists/{id}/listening", s.listListening)
	dev("PUT "+clientAPI+"/lists/{id}/random-exclusion", s.listRandomExclusion)

	dev("GET "+clientAPI+"/charts", s.clientCharts)
	dev("GET "+clientAPI+"/charts/{platform}", s.clientChartsOf)
	dev("GET "+clientAPI+"/charts/{platform}/{key}", s.clientChartDetail)

	dev("GET "+clientAPI+"/comments", s.clientComments)
	dev("GET "+clientAPI+"/outputs", s.clientOutputs)
	dev("GET "+clientAPI+"/outputs/{id}/snapshot", s.clientTVSnapshot)
	dev("POST "+clientAPI+"/outputs/{id}/commands", s.clientTVCommand)
	dev("POST "+clientAPI+"/handoff", s.clientHandoff)

	// 传声：把录音播到选中的音箱
	dev("GET "+clientAPI+"/announce", s.announceTargets)
	dev("POST "+clientAPI+"/announce", s.announce)
	dev("GET "+clientAPI+"/announce/{id}", s.announceState)
	dev("DELETE "+clientAPI+"/announce/{id}", s.announceStop)
}

// clientServerName 返回面向客户端展示的实例名称。
func (s *Server) clientServerName() string {
	if s.TV != nil && strings.TrimSpace(s.TV.Name) != "" {
		return s.TV.Name
	}
	name, err := os.Hostname()
	name = strings.TrimSuffix(strings.TrimSpace(name), ".local")
	if err != nil || name == "" || strings.EqualFold(name, "localhost") || clientContainerIDRe.MatchString(name) || utf8.RuneCountInString(name) > 40 {
		return "TrackFerry"
	}
	return name
}

// clientPing 免登录极简探活，供客户端 400ms 内外网选路与防串服校验。
func (s *Server) clientPing(w http.ResponseWriter, r *http.Request) {
	serverID, err := s.Store.ServerID(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
		return
	}
	foldersEnabled, foldersAvailable := s.foldersVisible(r)
	capabilities := map[string]bool{
		"library":       s.Library != nil,
		"folders":       foldersEnabled && foldersAvailable,
		"live":          s.Live != nil,
		"stream":        s.Stream != nil,
		"transcode":     s.canMP3(),
		"aac":           s.Stream != nil && s.Stream.AAC(),
		"online":        s.Router != nil && s.Router.Online != nil,
		"lists":         s.Lists != nil,
		"comments":      s.Comments != nil,
		"outputs":       s.Xiaomi != nil || s.Remote != nil || s.Cast != nil,
		"users":         true,
		"update":        s.Update != nil,
		"announce":      s.Engine != nil && s.Stream != nil,
		"mv":            s.Library != nil,
		"play_sessions": s.Sessions != nil && s.Library != nil,
	}
	multiUser := false
	if s.Store != nil {
		if has, herr := s.Store.HasMembers(r.Context()); herr == nil {
			multiUser = has
		}
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"server_id":           serverID,
		"name":                s.clientServerName(),
		"version":             s.Build.Version,
		"protocol_version":    clientProtocolVersion,
		"min_client_protocol": 1,
		"multi_user":          multiUser,
		"time":                time.Now().UTC().Format(time.RFC3339),
		"capabilities":        capabilities,
	})
}

// clientMe 返回当前原生客户端所属用户身份、权限矩阵与设备摘要。
func (s *Server) clientMe(w http.ResponseWriter, r *http.Request) {
	dev, ok := clientDeviceFromContext(r.Context())
	if !ok {
		writeError(w, http.StatusUnauthorized, "client_unauthorized", "未识别的设备")
		return
	}
	p, ok := principalFromContext(r.Context())
	if !ok {
		writeError(w, http.StatusUnauthorized, "client_unauthorized", "账号无效或已停用")
		return
	}
	multiUser := false
	if has, err := s.Store.HasMembers(r.Context()); err == nil {
		multiUser = has
	}
	userObj, canObj := s.buildUserCapabilities(r.Context(), p)
	netCfg := s.LoadNetworkConfig(r.Context())
	s.maybeVerifyAwayFromRequest(r, &netCfg)
	resp := map[string]any{
		"multi_user": multiUser,
		"user":       userObj,
		"can":        canObj,
		"device":     dev,
		"network":    s.clientNetwork(netCfg),
	}
	s.writeIdentity(w, r, p, resp)
}

// clientAuth 校验客户端专属 Bearer Token，并异步刷新设备活跃时间与链路来源。
func (s *Server) clientAuth(next http.Handler) http.Handler {
	return s.clientAuthCore(next, false)
}

// clientAuthWithQuery 除 Authorization: Bearer 外，也接受 ?token= 查询参数（供 SSE 使用）。
func (s *Server) clientAuthWithQuery(next http.Handler) http.Handler {
	return s.clientAuthCore(next, true)
}

func (s *Server) clientAuthCore(next http.Handler, allowQuery bool) http.Handler {
	next = s.guardExperience(next)
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		token := extractBearerToken(r)
		if token == "" && allowQuery {
			token = strings.TrimSpace(r.URL.Query().Get("token"))
		}
		if token == "" {
			w.Header().Set("WWW-Authenticate", `Bearer realm="trackferry-client"`)
			writeError(w, http.StatusUnauthorized, "client_unauthorized", "缺少客户端设备令牌")
			return
		}
		sum := sha256.Sum256([]byte(token))
		dev, u, err := s.Store.ClientUserByToken(r.Context(), sum[:])
		if err != nil {
			w.Header().Set("WWW-Authenticate", `Bearer realm="trackferry-client"`)
			writeError(w, http.StatusUnauthorized, "client_unauthorized", "设备令牌无效或已被吊销")
			return
		}
		link := detectClientLink(r)
		s.touchClientAsync(dev.ID, link)
		p := userPrincipal(u, dev.ID, "")
		ctx := withPrincipal(context.WithValue(r.Context(), clientDeviceKey{}, dev), p)
		next.ServeHTTP(w, r.WithContext(ctx))
	})
}

func extractBearerToken(r *http.Request) string {
	tok, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	if !ok {
		return ""
	}
	return strings.TrimSpace(tok)
}

func clientDeviceFromContext(ctx context.Context) (store.ClientDevice, bool) {
	dev, ok := ctx.Value(clientDeviceKey{}).(store.ClientDevice)
	return dev, ok
}

// detectClientLink 根据请求 IP 判断当前访问来自局域网（lan）还是公网（wan）。
func detectClientLink(r *http.Request) string {
	remoteIP, ok := parseAddr(r.RemoteAddr)
	// 若直连来自回环或私网反代，优先解析 X-Forwarded-For / X-Real-IP 中的真实客户端地址。
	if ok && (remoteIP.IsLoopback() || remoteIP.IsPrivate()) {
		if xff := strings.TrimSpace(r.Header.Get("X-Forwarded-For")); xff != "" {
			first, _, _ := strings.Cut(xff, ",")
			if fwd, fwdOK := parseAddr(strings.TrimSpace(first)); fwdOK {
				remoteIP = fwd
			}
		} else if xri := strings.TrimSpace(r.Header.Get("X-Real-IP")); xri != "" {
			if fwd, fwdOK := parseAddr(xri); fwdOK {
				remoteIP = fwd
			}
		}
	}
	if !ok {
		return store.LinkWAN
	}
	if remoteIP.IsLoopback() || remoteIP.IsPrivate() || remoteIP.IsLinkLocalUnicast() {
		return store.LinkLAN
	}
	return store.LinkWAN
}

func parseAddr(raw string) (netip.Addr, bool) {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return netip.Addr{}, false
	}
	if host, _, err := net.SplitHostPort(raw); err == nil {
		raw = host
	}
	raw = strings.Trim(raw, "[]")
	addr, err := netip.ParseAddr(raw)
	if err != nil {
		return netip.Addr{}, false
	}
	return addr.Unmap(), true
}

// touchClientAsync 节流异步更新客户端最近活跃时间与链路来源，避免每次请求阻塞主链路。
func (s *Server) touchClientAsync(deviceID, link string) {
	now := time.Now().UTC()
	s.clientTouchMu.Lock()
	if s.clientSeen == nil {
		s.clientSeen = make(map[string]clientSeenEntry)
	}
	prev, ok := s.clientSeen[deviceID]
	if ok && prev.link == link && now.Sub(prev.at) < clientTouchInterval {
		s.clientTouchMu.Unlock()
		return
	}
	s.clientSeen[deviceID] = clientSeenEntry{at: now, link: link}
	s.clientTouchMu.Unlock()

	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
		defer cancel()
		_ = s.Store.TouchClientDevice(ctx, deviceID, link, now)
	}()
}

// clientLive 复用现有 SSE 实时事件流服务。
func (s *Server) clientLive(w http.ResponseWriter, r *http.Request) {
	if s.Live == nil {
		writeError(w, http.StatusServiceUnavailable, "no_live", "实时事件流暂不可用")
		return
	}
	s.liveEventsWithUpdates(w, r, s.clientUpdateEvents(r))
}
