package api

import (
	"bytes"
	"cmp"
	"encoding/json"
	"errors"
	"fmt"
	"math/rand/v2"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"time"

	"trackferry/internal/library"
	"trackferry/internal/names"
	"trackferry/internal/playlist"
	"trackferry/internal/sessions"
	"trackferry/internal/store"
)

// 播放会话：这台设备自己的播放列表，存在服务端，设备只拿眼前一段。

const (
	// 一次传完：要么整份建好，要么什么都没有，断了重发也不会剩半份。只传编号时 17 万首约 2.5 MB。
	sessionBody   = 16 << 20
	sessionOpsMax = 200
	// 在线歌标识最长多少字节；取音频的接口收同样长的，能进列表的就能去取。
	maxOnlineKey  = 512
	windowMax     = 500
	windowBefore  = 50
	windowAfter   = 200
	findMax       = 100
	maxPositionMS = int64(7 * 24 * time.Hour / time.Millisecond)
)

// sessionOpsSongs：一批操作要插入的整份来源合计最多这么多首，约 16 MB；17 万首的曲库能放五份。
// 只有一份时不管多长都收。测试会改小。
var sessionOpsSongs = 1_000_000

// sessionSong 是列表里的一首歌：曲库的只有 id，在线的带 online 和自己的资料。请求和返回用同一种写法。
type sessionSong struct {
	ID         int64  `json:"id,omitempty"`
	Online     string `json:"online,omitempty"`
	Source     string `json:"source,omitempty"`
	Origin     string `json:"origin,omitempty"`
	Title      string `json:"title,omitempty"`
	Artist     string `json:"artist,omitempty"`
	Album      string `json:"album,omitempty"`
	Cover      string `json:"cover,omitempty"`
	DurationMS int64  `json:"duration_ms,omitempty"`
}

type sessionEntry struct {
	Slot  int    `json:"slot"`
	Index int    `json:"index"`
	Round int    `json:"round"`
	Kind  string `json:"kind"` // listed | queued | auto
	sessionSong
	AlbumID  string `json:"album_id,omitempty"` // 只有曲库的歌有，去专辑页用
	Playable bool   `json:"playable"`
	Why      string `json:"why,omitempty"`
}

type sessionView struct {
	ID         string         `json:"id"`
	Rev        uint64         `json:"rev"`
	Total      int            `json:"total"`
	Mode       playlist.Mode  `json:"mode"`
	At         int            `json:"at"`    // 当前条目号；列表空了是 -1
	Index      int            `json:"index"` // 当前是第几首，从 0 数
	Round      int            `json:"round"`
	PositionMS int64          `json:"position_ms"`
	Seq        int64          `json:"seq"`
	Saved      bool           `json:"saved"`
	UsedAt     time.Time      `json:"used_at"`
	Step       string         `json:"step,omitempty"`  // 只在操作的答复里，说的是这一次请求：keep | play | stop
	Window     []sessionEntry `json:"window,omitzero"` // 没有这一项表示手里的不用换
	Check      string         `json:"check,omitempty"` // 有 window 就有，见 songsCheck；下次操作时带回来
	Current    *sessionEntry  `json:"current,omitempty"`
	Gone       []int          `json:"gone,omitempty"`
	Playing    []string       `json:"playing,omitempty"`
	Skipped    int            `json:"skipped,omitempty"`
	List       string         `json:"list,omitempty"`        // 列表叫什么
	PlaylistID string         `json:"playlist_id,omitempty"` // 有它就按它上报歌单进度
	Resumed    bool           `json:"resumed,omitempty"`     // 接着上次放的
	Source     any            `json:"source,omitempty"`      // 只在放回的答复里：照它和 follow 能重建整份
	Follow     bool           `json:"follow,omitempty"`
}

func sessionViewOf(st sessions.State) sessionView {
	return sessionView{ID: st.ID, Rev: st.Rev, Total: st.Total, Mode: st.Mode, At: st.Current.Slot, Index: st.Current.Index,
		Round: st.Current.Round, PositionMS: st.PositionMS, Seq: st.Seq, Saved: st.Saved, UsedAt: st.UsedAt.UTC(),
		List: st.Origin.List, PlaylistID: st.Origin.PlaylistID}
}

// sessionOwner 是请求来自哪个账号的哪次登录。固定令牌不是一台设备，没有自己的播放列表。
func (s *Server) sessionOwner(w http.ResponseWriter, r *http.Request) (sessions.Owner, bool) {
	if s.Sessions == nil || s.Library == nil {
		writeError(w, http.StatusServiceUnavailable, "no_sessions", "播放列表服务暂不可用")
		return sessions.Owner{}, false
	}
	p, _ := principalFromContext(r.Context())
	switch {
	case p.Kind == PrincipalUser && p.DeviceID != "":
		return store.AppOwner(p.UserID, p.DeviceID), true
	case p.Kind == PrincipalUser && p.SessionToken != "":
		return store.WebOwner(p.UserID, p.SessionToken), true
	}
	writeError(w, http.StatusForbidden, "forbidden", "只有登录的浏览器或客户端有自己的播放列表")
	return sessions.Owner{}, false
}

func sessionError(w http.ResponseWriter, err error) {
	switch {
	case errors.Is(err, sessions.ErrNotFound):
		writeError(w, http.StatusNotFound, "no_session", err.Error())
	case errors.Is(err, sessions.ErrStale):
		writeError(w, http.StatusGone, "stale_create", err.Error())
	case errors.Is(err, playlist.ErrMode):
		writeError(w, http.StatusBadRequest, "bad_mode", err.Error())
	case errors.Is(err, errSource):
		writeError(w, http.StatusBadRequest, "unsupported_source", err.Error())
	case errors.Is(err, errSessionSong):
		writeError(w, http.StatusBadRequest, "bad_list", err.Error())
	default:
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
	}
}

var (
	errSource      = errors.New("这个版本的 TrackFerry 还不能从这里建播放列表")
	errSessionSong = errors.New("列表里有一首歌说不清是哪首")
)

// songList 边读边收成编号：整个数组先读成 sessionSong 的话，一个 16 MB 的请求会占掉几百 MB 内存。
type songList []playlist.Song

func (l *songList) UnmarshalJSON(b []byte) error {
	dec := json.NewDecoder(bytes.NewReader(b))
	dec.DisallowUnknownFields()
	if open, err := dec.Token(); err != nil || open != json.Delim('[') {
		return errSessionSong
	}
	for dec.More() {
		var x sessionSong
		if dec.Decode(&x) != nil {
			return errSessionSong
		}
		song, err := x.song()
		if err != nil {
			return err
		}
		*l = append(*l, song)
	}
	return nil
}

func (x sessionSong) song() (playlist.Song, error) {
	switch {
	case x.ID > 0 && x.Online == "":
		return playlist.Song{ID: x.ID}, nil
	case x.ID == 0 && x.Online != "" && len(x.Online) <= maxOnlineKey && len(x.Source)+len(x.Origin) <= 200 &&
		len(x.Title) <= 300 && len(x.Artist) <= 300 && len(x.Album) <= 300 && len(x.Cover) <= 2000 && x.DurationMS >= 0:
		return playlist.Song{Online: &playlist.Online{Source: x.Source, Origin: x.Origin, Key: x.Online, Title: x.Title, Artist: x.Artist, Album: x.Album, Cover: x.Cover, DurationMS: x.DurationMS}}, nil
	}
	return playlist.Song{}, errSessionSong
}

// songFrom 是 song 的反过来：曲库的只有编号。
func songFrom(x playlist.Song) sessionSong {
	if o := x.Online; o != nil {
		return sessionSong{Online: o.Key, Source: o.Source, Origin: o.Origin, Title: o.Title, Artist: o.Artist, Album: o.Album, Cover: o.Cover, DurationMS: o.DurationMS}
	}
	return sessionSong{ID: x.ID}
}

// pickSongs 核对直接点名的歌。曲库里没有的换成空位。
func (s *Server) pickSongs(in []playlist.Song) []playlist.Song {
	view := s.Library.Snapshot()
	for i, x := range in {
		if _, ok := view.Track(x.ID); x.Online == nil && !ok {
			in[i] = playlist.Song{}
		}
	}
	return in
}

func noSong(x playlist.Song) bool { return x == playlist.Song{} }

// showSongs 给出条目现在的资料。每次都从曲库现查，会话里不留曲库歌的资料：这首不再对他开放时，
// 旧会话里也只剩一个放不了的空条目。以后按成员限制歌曲范围，也加在这里和 pickSongs。
// 自动接的歌在这里再看一次「排除随机」，用户自己点的不看。
func (s *Server) showSongs(in []playlist.Entry) []sessionEntry {
	out := make([]sessionEntry, len(in))
	view := s.Library.Snapshot()
	for i, e := range in {
		x := sessionEntry{Slot: e.Slot, Index: e.Index, Round: e.Round, Playable: true,
			Kind: [...]string{playlist.Listed: "listed", playlist.Queued: "queued", playlist.Auto: "auto"}[e.Kind]}
		if o := e.Song.Online; o != nil {
			x.sessionSong = songFrom(e.Song)
			if s.Router == nil || s.Router.Online == nil {
				x.Playable, x.Why = false, "没有开线上音源"
			} else if why, dead := s.Router.Online.Dead(o.Key, o.Title, o.Artist); dead {
				x.Playable, x.Why = false, why
			}
		} else if t, ok := view.Track(e.Song.ID); ok {
			x.sessionSong = sessionSong{ID: t.ID, Title: t.Title, Artist: t.Artist, Album: t.Album, Cover: t.Cover, DurationMS: t.DurationMS}
			x.AlbumID = t.AlbumID
		} else {
			x.Playable, x.Why = false, "曲库里没有这首歌了"
		}
		if e.Kind == playlist.Auto && e.Song.ID > 0 && s.Library.RandomExcluded(e.Song.ID) {
			x.Playable, x.Why = false, "已设为不参与随机"
		}
		out[i] = x
	}
	return out
}

// started 让重启前给出的 check 都作废：后两个版本号只在内存里，重启后从头数。
var started = strconv.FormatInt(time.Now().UnixNano(), 36)

// songsCheck 是 showSongs 会给出什么的版本：曲库、排除随机、线上放不了的歌，变一样就换一个。
// 列表本身变了由 rev 管。要在 showSongs 之前取：中间变了，下次对不上，会再给一次。
func (s *Server) songsCheck() string {
	dead := uint64(0)
	if s.Router != nil && s.Router.Online != nil {
		dead = s.Router.Online.DeadRevision()
	}
	return fmt.Sprintf("%s.%d.%d.%d", started, s.Library.Snapshot().Version(), s.Library.RandomRevision(), dead)
}

// answerSession 返回一份会话和当前这首前后的窗口。whole 时带上能重建整份的来源。
func (s *Server) answerSession(w http.ResponseWriter, r *http.Request, code int, owner sessions.Owner, id string, skipped int, resumed, whole bool) {
	var st sessions.State
	var window []playlist.Entry
	var source any
	if err := s.Sessions.View(r.Context(), owner, id, func(now sessions.State, l *playlist.List) {
		st = now
		window, _ = l.Around(now.Current.Slot, windowBefore, windowAfter)
		if whole {
			source = sourceOf(now.Origin, l)
		}
	}); err != nil {
		if code == http.StatusCreated && errors.Is(err, sessions.ErrNotFound) { // 建过，但刚被挤掉或读不出来
			err = sessions.ErrStale
		}
		sessionError(w, err)
		return
	}
	out := sessionViewOf(st)
	out.Check = s.songsCheck()
	out.Window, out.Skipped, out.Resumed = s.showSongs(window), skipped, resumed
	if whole {
		out.Source, out.Follow = source, st.Origin.Follow
		if st.Origin.Source == nil {
			writeListJSON(w, r, out.Total, out)
			return
		}
	}
	writeJSON(w, code, out)
}

func (s *Server) playSessionCreate(w http.ResponseWriter, r *http.Request) {
	owner, ok := s.sessionOwner(w, r)
	if !ok {
		return
	}
	var req struct {
		Key       string          `json:"key"` // 重发时不会建两份
		Source    json.RawMessage `json:"source"`
		Start     *int            `json:"start"` // 从来源的第几首开始，从 0 数；也可以用下面的 songAt 指明是哪首
		songAt                    // 都不给就接着上次放，没有上次就由模式决定
		FromStart bool            `json:"from_start"` // folder：不接上次，按顺序从头放
		Mode      playlist.Mode   `json:"mode"`       // 列表自己定了播放方式时以列表的为准
		Position  *int64          `json:"position_ms"`
		Follow    bool            `json:"follow"` // 单首：放完按设置接随机的一整轮
		List      string          `json:"list"`   // 手选的歌叫什么
	}
	if !readJSONLimit(w, r, &req, sessionBody) {
		return
	}
	position := int64(0)
	if req.Position != nil {
		position = *req.Position
	}
	if !goodKey(req.Key) || position < 0 || position > maxPositionMS || len(req.List) > 300 {
		writeError(w, http.StatusBadRequest, "bad_request", "请求少了 key，或播放进度无效")
		return
	}
	if !req.Mode.Valid() {
		sessionError(w, playlist.ErrMode)
		return
	}
	// 重发的先认出来：来源这时可能已经读不到了。
	if id, err := s.Sessions.Created(r.Context(), owner, req.Key); err != nil {
		sessionError(w, err)
		return
	} else if id != "" {
		s.answerSession(w, r, http.StatusCreated, owner, id, 0, false, false)
		return
	}
	x, ok := s.expandSource(w, r, req.Source, req.songAt)
	if !ok {
		return
	}
	if path, ok := strings.CutPrefix(req.Ref, "lib:"); ok && x.refs == nil { // 文件夹里的歌，/api/here 给的 ref 就是路径
		if t, ok := s.Library.ByListPath(path); ok && slices.Contains(x.songs, playlist.Song{ID: t.ID}) {
			req.Track = t.ID
		}
	}
	if req.Start == nil && req.songAt == (songAt{}) {
		req.Start = x.at
	}
	songs, start, resumed := x.songs, -1, false
	switch {
	case req.Start != nil:
		if start = *req.Start; start < 0 || start >= len(songs) {
			writeError(w, http.StatusBadRequest, "bad_list", "要从哪首开始说不清")
			return
		}
	case req.songAt != songAt{}:
		if start = x.find(req.songAt); start < 0 {
			writeError(w, http.StatusConflict, "track_moved", "这首已不在播放列表里，刷新后再试")
			return
		}
	}
	if start >= 0 {
		if noSong(songs[start]) {
			writeError(w, http.StatusConflict, "track_moved", "这首已不在曲库里，刷新后再试")
			return
		}
		for _, x := range songs[:start] {
			if noSong(x) {
				start--
			}
		}
	}
	asked := len(songs)
	songs = slices.DeleteFunc(songs, noSong)
	if len(songs) == 0 {
		writeError(w, http.StatusNotFound, "empty", "这里面没有能放的歌")
		return
	}

	// 从哪放、怎么放：和 playOn、网页的 listHere 一样。
	source, sourceID, only := x.scope()
	key, rules := s.playlistScope(r, source, sourceID, only)
	restart := req.FromStart && x.Type == "folder"
	if start < 0 && restart {
		start = 0
	} else if start < 0 && req.Position == nil {
		if at, ms, found := s.resumeAt(r.Context(), key, rules, songs); found {
			start, position, resumed = at, ms, true
		}
	}
	if rules.Ordered || restart {
		req.Mode = playlist.Order
	} else if x.Type == "random" {
		req.Mode = playlist.Shuffle
	}
	from := sessions.Origin{List: cmp.Or(req.List, x.list), Source: x.raw}
	if rules.Remember {
		from.PlaylistID = key
	}
	list, err := newList(songs, start, req.Mode, x.dealt)
	if err != nil {
		sessionError(w, err)
		return
	}
	if req.Follow {
		if more := s.followSongs(); len(more) > 0 {
			from.Follow, from.List = true, cmp.Or(from.List, "接着随机放")
			if err := list.Follow(more...); err != nil {
				sessionError(w, err)
				return
			}
		}
	}
	id, err := s.Sessions.Create(r.Context(), owner, req.Key, list, position, from)
	if err != nil {
		sessionError(w, err)
		return
	}
	s.answerSession(w, r, http.StatusCreated, owner, id, asked-len(songs), resumed, false)
}

// newList 排好一份列表。dealt 的已经打乱过：随机时这一轮就按它放，点的那首后面接着它原来后面的。
func newList(songs []playlist.Song, start int, mode playlist.Mode, dealt bool) (*playlist.List, error) {
	if !dealt || mode != playlist.Shuffle {
		return playlist.New(songs, start, mode, rand.Uint64())
	}
	l, err := playlist.New(songs, start, playlist.Order, rand.Uint64())
	if err == nil {
		l.Dealt()
	}
	return l, err
}

func goodKey(key string) bool { return key != "" && len(key) <= 64 }

func (s *Server) playSessionList(w http.ResponseWriter, r *http.Request) {
	owner, ok := s.sessionOwner(w, r)
	if !ok {
		return
	}
	ids, err := s.Sessions.IDs(r.Context(), owner)
	if err != nil {
		sessionError(w, err)
		return
	}
	out := []sessionView{}
	for _, id := range ids {
		var st sessions.State
		if err := s.Sessions.View(r.Context(), owner, id, func(now sessions.State, _ *playlist.List) { st = now }); errors.Is(err, sessions.ErrNotFound) {
			continue // 刚删掉，或者存的数据坏了
		} else if err != nil {
			sessionError(w, err)
			return
		}
		v := sessionViewOf(st)
		if v.At >= 0 {
			v.Current = &s.showSongs([]playlist.Entry{st.Current})[0]
		}
		out = append(out, v)
	}
	// 刚用过的可能还没写盘，数据库给的先后不算数。
	slices.SortStableFunc(out, func(a, b sessionView) int { return b.UsedAt.Compare(a.UsedAt) })
	writeJSON(w, http.StatusOK, map[string]any{"sessions": out})
}

// playSessionDelete 删掉一份；没给编号时清掉这台设备的全部。
func (s *Server) playSessionDelete(w http.ResponseWriter, r *http.Request) {
	owner, ok := s.sessionOwner(w, r)
	if !ok {
		return
	}
	if err := s.Sessions.Delete(r.Context(), owner, r.PathValue("id")); err != nil {
		sessionError(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) playSessionRestore(w http.ResponseWriter, r *http.Request) {
	owner, ok := s.sessionOwner(w, r)
	if !ok {
		return
	}
	id := r.PathValue("id")
	if err := s.mendSession(r, owner, id); err != nil {
		sessionError(w, err)
		return
	}
	if err := s.Sessions.Restore(r.Context(), owner, id); err != nil {
		sessionError(w, err)
		return
	}
	s.answerSession(w, r, http.StatusOK, owner, id, 0, false, true)
}

// sourceOf 是能重建这份列表的来源。手选的和改过的没有别的来源，照现在的顺序给出全部歌，删掉的不会回来。
func sourceOf(from sessions.Origin, l *playlist.List) any {
	if from.Source != nil {
		return from.Source
	}
	songs := make([]sessionSong, 0, l.Len())
	for _, e := range l.Page(0, l.Len()) {
		if from.Follow && e.Kind == playlist.Auto { // 重建时会重新接
			continue
		}
		songs = append(songs, songFrom(e.Song))
	}
	return map[string]any{"type": "songs", "songs": songs, "dealt": l.Mode() == playlist.Shuffle}
}

// queryInt 读一个不小于 0 的整数，没给时用 fallback。
func queryInt(r *http.Request, name string, fallback int) (int, bool) {
	v := r.URL.Query().Get(name)
	if v == "" {
		return fallback, true
	}
	n, err := strconv.Atoi(v)
	return n, err == nil && n >= 0
}

func (s *Server) playSessionWindow(w http.ResponseWriter, r *http.Request) {
	owner, ok := s.sessionOwner(w, r)
	if !ok {
		return
	}
	q := r.URL.Query()
	around, ok1 := queryInt(r, "around", -1)
	before, ok2 := queryInt(r, "before", windowBefore)
	after, ok3 := queryInt(r, "after", windowAfter)
	from, ok4 := queryInt(r, "from", 0)
	limit, ok5 := queryInt(r, "limit", 100)
	if !ok1 || !ok2 || !ok3 || !ok4 || !ok5 || q.Has("from") && q.Has("around") {
		writeError(w, http.StatusBadRequest, "bad_window", "要取哪一段说不清")
		return
	}
	before = min(before, windowMax-1)
	after = min(after, windowMax-1-before)
	if err := s.mendSession(r, owner, r.PathValue("id")); err != nil {
		sessionError(w, err)
		return
	}
	var st sessions.State
	var window []playlist.Entry
	var gone []int
	if err := s.Sessions.View(r.Context(), owner, r.PathValue("id"), func(now sessions.State, l *playlist.List) {
		st = now
		switch {
		case q.Has("from"):
			window = l.Page(from, min(limit, windowMax))
		case around < 0:
			window, _ = l.Around(now.Current.Slot, before, after)
		default:
			found := false
			if window, found = l.Around(around, before, after); !found {
				gone = []int{around}
			}
		}
	}); err != nil {
		sessionError(w, err)
		return
	}
	out := sessionViewOf(st)
	out.Check = s.songsCheck()
	out.Window, out.Gone = s.showSongs(window), gone
	writeJSON(w, http.StatusOK, out)
}

// playSessionFind 在整份列表里按歌名、歌手和专辑找，返回在第几首。规则和曲库搜索一样。
func (s *Server) playSessionFind(w http.ResponseWriter, r *http.Request) {
	owner, ok := s.sessionOwner(w, r)
	if !ok {
		return
	}
	q := r.URL.Query().Get("q")
	terms := library.Terms(q)
	if len(terms) == 0 || len(q) > 300 {
		writeError(w, http.StatusBadRequest, "bad_query", "输入歌名或歌手再找")
		return
	}
	if err := s.mendSession(r, owner, r.PathValue("id")); err != nil {
		sessionError(w, err)
		return
	}
	var all []playlist.Entry
	var rev uint64
	if err := s.Sessions.View(r.Context(), owner, r.PathValue("id"), func(now sessions.State, l *playlist.List) {
		rev, all = now.Rev, l.Page(0, l.Len())
	}); err != nil {
		sessionError(w, err)
		return
	}
	view, total := s.Library.Snapshot(), 0
	var hits []playlist.Entry
	for i, e := range all {
		if i%1000 == 0 && r.Context().Err() != nil {
			return
		}
		var fits bool
		if o := e.Song.Online; o == nil {
			fits = view.Fits(e.Song.ID, terms)
		} else {
			hay := names.Norm(o.Title + o.Artist + o.Album)
			fits = !slices.ContainsFunc(terms, func(term string) bool { return !strings.Contains(hay, term) })
		}
		if fits {
			if total++; len(hits) < findMax {
				hits = append(hits, e)
			}
		}
	}
	writeJSON(w, http.StatusOK, map[string]any{"rev": rev, "total": total, "songs": s.showSongs(hits)})
}

// playSessionOrder 给出整份顺序，设备断网后靠它接着放。格式就是 internal/playlist 的存取格式。
func (s *Server) playSessionOrder(w http.ResponseWriter, r *http.Request) {
	owner, ok := s.sessionOwner(w, r)
	if !ok {
		return
	}
	if err := s.mendSession(r, owner, r.PathValue("id")); err != nil {
		sessionError(w, err)
		return
	}
	var body []byte
	if err := s.Sessions.View(r.Context(), owner, r.PathValue("id"), func(_ sessions.State, l *playlist.List) { body = l.Encode() }); err != nil {
		sessionError(w, err)
		return
	}
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("Content-Length", strconv.Itoa(len(body)))
	w.Header().Set("Cache-Control", "no-store")
	_, _ = w.Write(body)
}

type sessionOp struct {
	Op         string          `json:"op"`
	Key        string          `json:"key"`
	Slot       *int            `json:"slot"`
	Round      *int            `json:"round"`
	PositionMS int64           `json:"position_ms"`
	Seq        int64           `json:"seq"`
	Paused     bool            `json:"paused"`
	Where      string          `json:"where"` // next | end
	Source     json.RawMessage `json:"source"`
	Song       *sessionSong    `json:"song"`
	After      *int            `json:"after"`
	Entry      *sessionSong    `json:"entry"`       // 不知道 slot 时说是哪首，只要 id 或 online
	AfterEntry *sessionSong    `json:"after_entry"` // 同上，代替 after
	Mode       playlist.Mode   `json:"mode"`
}

var errOp = errors.New("有一个操作说不清")

// named 是操作里用歌指认的那条，没说清是 nil。
func (x *sessionSong) named() *playlist.Song {
	if x == nil {
		return nil
	}
	song, err := x.song()
	if err != nil {
		return nil
	}
	return &song
}

// readOp 核对一个操作，还不展开要插的来源。
func readOp(x sessionOp) (op sessions.Op, err error) {
	op = sessions.Op{Do: x.Op, Key: x.Key, PositionMS: x.PositionMS, Seq: x.Seq, Paused: x.Paused, Last: x.Where == "end", Mode: x.Mode}
	bad := x.Op != sessions.At && !goodKey(x.Key)
	switch x.Op {
	case sessions.At, sessions.Remove, sessions.Move, sessions.Swap:
		if x.Slot != nil {
			op.Slot = *x.Slot
		} else if op.Song = x.Entry.named(); op.Song == nil {
			return op, errOp
		}
	}
	switch x.Op {
	case sessions.At:
		if bad = x.Round == nil || x.Seq <= 0 || x.PositionMS < 0 || x.PositionMS > maxPositionMS; !bad {
			op.Round = *x.Round
		}
	case sessions.Move:
		if x.After != nil {
			op.After = *x.After
		} else {
			op.AfterSong = x.AfterEntry.named()
			bad = bad || op.AfterSong == nil
		}
	case sessions.Mode:
		if !x.Mode.Valid() {
			return op, playlist.ErrMode
		}
	case sessions.Insert:
		bad = bad || x.Where != "next" && x.Where != "end"
	case sessions.Swap:
		if bad = bad || x.Song == nil; !bad {
			var song playlist.Song
			song, err = x.Song.song()
			op.Songs = []playlist.Song{song}
		}
	case sessions.Remove, sessions.Clear:
	default:
		bad = true
	}
	if bad {
		return op, errOp
	}
	return op, err
}

// readOps 核对一批操作，备好要插、要换的歌；做过的不再展开来源。有一个不对就答复原因，一个都不做。
// skipped 是曲库里已经没有、所以没带上的歌。
func (s *Server) readOps(w http.ResponseWriter, r *http.Request, owner sessions.Owner, id string, in []sessionOp) (ops []sessions.Op, skipped int, ok bool) {
	var keys []string
	for _, x := range in {
		op, err := readOp(x)
		if errors.Is(err, errOp) {
			writeError(w, http.StatusBadRequest, "bad_ops", err.Error())
			return nil, 0, false
		} else if err != nil {
			sessionError(w, err)
			return nil, 0, false
		}
		ops, keys = append(ops, op), append(keys, op.Key)
	}
	done, err := s.Sessions.Done(r.Context(), owner, id, keys)
	if err != nil {
		sessionError(w, err)
		return nil, 0, false
	}
	whole, total := map[string][]playlist.Song{}, 0 // 这一批里展开过的整份来源，一样的只展开一次
	for i := range ops {
		op := &ops[i]
		if op.Do == sessions.At || done[op.Key] {
			op.Songs = nil
			continue
		}
		done[op.Key] = true // 这一批里再有同样的 key 也不做
		switch op.Do {
		case sessions.Swap:
			op.Songs = s.pickSongs(op.Songs)
		case sessions.Insert:
			raw, long := string(in[i].Source), true
			if op.Songs = whole[raw]; op.Songs == nil {
				x, ok := s.expandSource(w, r, in[i].Source, songAt{})
				if !ok {
					return nil, 0, false
				}
				if op.Songs = x.songs; x.raw != nil {
					whole[raw] = x.songs
				}
				long = x.Type != "songs" // 手选的歌已经受请求体大小限制，不算
			}
			if long {
				if total > 0 && total+len(op.Songs) > sessionOpsSongs {
					writeError(w, http.StatusBadRequest, "too_many_songs", "一次要插入的歌太多，分几次来")
					return nil, 0, false
				}
				total += len(op.Songs) // 一样的来源也要再插一遍，照样算
			}
			if whole[raw] != nil { // 展开的来源里没有空位，后面的操作还共用这一份
				continue
			}
		}
		asked := len(op.Songs)
		op.Songs = slices.DeleteFunc(op.Songs, noSong)
		skipped += asked - len(op.Songs)
	}
	return ops, skipped, true
}

func (s *Server) playSessionOps(w http.ResponseWriter, r *http.Request) {
	owner, ok := s.sessionOwner(w, r)
	if !ok {
		return
	}
	var req struct {
		Rev   uint64      `json:"rev"`
		Check string      `json:"check"` // 和手里的窗口一起来的
		Ops   []sessionOp `json:"ops"`
	}
	if !readJSONLimit(w, r, &req, sessionBody) {
		return
	}
	if len(req.Ops) == 0 || len(req.Ops) > sessionOpsMax {
		writeError(w, http.StatusBadRequest, "bad_ops", "一次要有 1 到 200 个操作")
		return
	}
	id := r.PathValue("id")
	ops, skipped, ok := s.readOps(w, r, owner, id, req.Ops)
	if !ok {
		return
	}
	if err := s.mendSession(r, owner, id); err != nil {
		sessionError(w, err)
		return
	}
	res, err := s.Sessions.Apply(r.Context(), owner, id, req.Rev, ops, windowBefore, windowAfter)
	if err != nil {
		sessionError(w, err)
		return
	}
	out := sessionViewOf(res.State)
	out.Gone, out.Playing, out.Skipped = res.Gone, res.Playing, skipped
	out.Step = [...]string{playlist.Keep: "keep", playlist.Play: "play", playlist.Restart: "restart", playlist.Stop: "stop"}[res.Step]
	if check := s.songsCheck(); res.Changed || req.Check != "" && req.Check != check {
		out.Check = check
		out.Window = s.showSongs(res.Window)
	}
	writeJSON(w, http.StatusOK, out)
}
