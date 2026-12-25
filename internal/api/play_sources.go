package api

import (
	"bytes"
	"context"
	"encoding/json"
	"math"
	"net/http"
	"regexp"
	"slices"
	"strings"
	"time"
	"unicode"

	"trackferry/internal/library"
	"trackferry/internal/lists"
	"trackferry/internal/playlist"
	"trackferry/internal/sessions"
	"trackferry/internal/store"
)

// playSource 是播放会话的一种来源。展开规则和 /api/here、音箱播放是同一套函数；曲库里的歌只取编号。
type playSource struct {
	Type      string   `json:"type"`
	ID        string   `json:"id"`        // 专辑、歌单、榜单、文件夹的编号，或歌手名
	Sort      string   `json:"sort"`      // library：added | name；album：title；folder：source | title | added
	Recursive *bool    `json:"recursive"` // folder：省略时，本层没有歌才含子文件夹
	Only      string   `json:"only"`      // playlist、chart、favorites：library 只要曲库里有的
	Source    string   `json:"source"`    // favorites：只看一处的收藏
	Q         string   `json:"q"`         // search
	Seed      *uint64  `json:"seed"`      // shelf：同一个 seed 是同一轮
	Pool      string   `json:"pool"`      // random：library | favorites
	Songs     songList `json:"songs"`     // songs
	Dealt     bool     `json:"dealt"`     // songs：已经打乱好了，随机时这一轮就按给的顺序放
	relayed            // output：别的输出正在放的那一份
}

// scope 是 playlistScope 认的写法。
func (x playSource) scope() (source, id, only string) {
	switch {
	case x.Type == "chart":
		return "playlist", x.ID, x.Only
	case x.Type == "folder" && x.Recursive != nil && *x.Recursive:
		return x.Type, x.ID, "recursive"
	case x.Type == "folder" && x.Recursive != nil:
		return x.Type, x.ID, "direct"
	}
	return x.Type, x.ID, x.Only
}

// expanded 是展开好的来源。
type expanded struct {
	playSource
	raw   json.RawMessage
	list  string
	songs []playlist.Song // 用不了的是空位，这样「从第几首开始」不会错位；只有手选的歌会有
	refs  []string        // 歌单里的每首在歌单里叫什么；曲库里的来源没有
	dealt bool            // 已经打乱好了
	at    *int            // 来源自己说了从第几首开始
}

// songAt 指明一首歌，三种写法给一种就行；都没给是整份。
type songAt struct {
	Track  int64  `json:"track_id"`
	Ref    string `json:"ref"`
	Online string `json:"online"`
}

// find 找这首在第几首，规则和 startOf 一样：先认 ref，再认编号。没有就是 -1。
func (x expanded) find(at songAt) int {
	i := -1
	if at.Ref != "" {
		i = slices.Index(x.refs, at.Ref)
	}
	if i < 0 && at.Track > 0 {
		i = slices.Index(x.songs, playlist.Song{ID: at.Track})
	}
	if i < 0 && at.Online != "" {
		i = slices.IndexFunc(x.songs, func(s playlist.Song) bool { return s.Online != nil && s.Online.Key == at.Online })
	}
	return i
}

func idsOf(ids []int64) []playlist.Song {
	out := make([]playlist.Song, len(ids))
	for i, id := range ids {
		out[i].ID = id
	}
	return out
}

// expandSource 展开一个来源，展不开时已经答复了原因。start 只有搜索要用。
func (s *Server) expandSource(w http.ResponseWriter, r *http.Request, raw json.RawMessage, start songAt) (out expanded, ok bool) {
	bad := func(err error) (expanded, bool) { sessionError(w, err); return expanded{}, false }
	var kind struct {
		Type string `json:"type"`
	}
	if json.Unmarshal(raw, &kind) != nil {
		return bad(errSessionSong)
	}
	if !slices.Contains([]string{"songs", "library", "album", "artist", "folder", "favorites", "playlist", "chart", "search", "shelf", "random", "output"}, kind.Type) {
		return bad(errSource)
	}
	x := &out.playSource
	dec := json.NewDecoder(bytes.NewReader(raw))
	dec.DisallowUnknownFields()
	if dec.Decode(x) != nil {
		return bad(errSessionSong)
	}
	if x.Type != "songs" && x.Type != "output" { // 手选的歌太长，也没有别处可以再展开；别的输出之后会换歌
		out.raw = raw
	}
	source, id, only := x.scope()
	switch x.Type {
	case "songs":
		out.songs = s.pickSongs(x.Songs)
		out.Songs, out.dealt = nil, x.Dealt
		return out, true
	case "output":
		if !s.requireHomeControl(w, r) {
			return out, false
		}
		items, index, ok := s.relay(w, r, x.relayed)
		if !ok {
			return out, false
		}
		out.dealt, out.at, out.songs = true, &index, make([]playlist.Song, len(items))
		for i, it := range items {
			if out.songs[i].ID = it.ID; it.ID == 0 {
				out.songs[i].Online = &playlist.Online{Key: it.Online, Title: it.Title, Artist: it.Artist}
			}
		}
		out.songs = s.pickSongs(out.songs)
		return out, true
	case "library", "folder":
		list, n, rows, ok := s.libraryRows(w, r, source, id, only, x.Sort, true)
		if !ok {
			return out, false
		}
		out.list, out.songs = list, make([]playlist.Song, 0, n)
		for t := range rows {
			out.songs = append(out.songs, playlist.Song{ID: t.ID})
		}
	case "search":
		if q := strings.TrimSpace(x.Q); len(library.Terms(q)) == 0 || len([]rune(q)) > 100 {
			writeError(w, http.StatusBadRequest, "bad_query", "输入歌名或歌手再找")
			return out, false
		}
		out.list, out.songs = "搜“"+strings.TrimSpace(x.Q)+"”", s.searchSongs(x.Q, start.Track)
	case "shelf":
		if x.Seed == nil {
			writeError(w, http.StatusBadRequest, "bad_seed", "没说是随手翻到的哪一轮")
			return out, false
		}
		out.list, out.songs, out.dealt = "随手翻到的", idsOf(s.Library.Round(*x.Seed)), true
	case "random":
		out.list, out.dealt = "曲库随机播放", true
		switch x.Pool {
		case "", "library":
			out.songs = idsOf(s.Library.RandomIDs(math.MaxInt))
		case "favorites":
			out.songs = idsOf(s.Library.RandomFavoriteIDs(math.MaxInt))
		default:
			writeError(w, http.StatusBadRequest, "bad_pool", "只能从整个曲库或我的收藏里挑")
			return out, false
		}
	default:
		var songs []listSong
		if x.Type == "favorites" && s.Lists != nil {
			out.list, songs, ok = s.favoriteSongs(w, r, x.Source, only)
		} else {
			out.list, songs, _, ok = s.collectList(w, r, source, id, id, nil, only, x.Sort, true)
		}
		if !ok {
			return out, false
		}
		out.songs, out.refs = make([]playlist.Song, len(songs)), make([]string, len(songs))
		for i, t := range songs {
			out.refs[i], out.songs[i].ID = t.Ref, t.ID
			if t.ID == 0 {
				out.songs[i].Online = &playlist.Online{Source: t.Source, Origin: t.Origin, Key: t.Online, Title: t.Title, Artist: t.Artist, Album: t.Album, Cover: t.Cover, DurationMS: t.DurationMS}
			}
		}
	}
	if len(out.songs) == 0 {
		writeError(w, http.StatusNotFound, "empty", out.list+"里没有可放的歌")
		return out, false
	}
	return out, true
}

// favoriteSongs 是收藏，新收藏的在前。曲库服务器全都读不到、手里又一首没有时直说，不当成空的。
func (s *Server) favoriteSongs(w http.ResponseWriter, r *http.Request, source, only string) (string, []listSong, bool) {
	es, unavailable, err := s.Lists.FavoritesView(r.Context(), source)
	if err != nil {
		listError(w, err)
		return "", nil, false
	}
	if len(es) == 0 && len(unavailable) > 0 {
		writeError(w, http.StatusBadGateway, "lists", "没能读到"+unavailable[0].Name+"的收藏")
		return "", nil, false
	}
	slices.Reverse(es)
	list := "我的收藏"
	if only == "library" {
		list += "里曲库有的"
	}
	songs, ok := s.entrySongs(w, r, list, es, only)
	return list, songs, ok
}

var (
	titleTail = regexp.MustCompile(`(?s)[(（[【《〈<].*$`)
	titleDash = regexp.MustCompile(`(?s)\s[-–—~～].*$|[-–—]\s*[《(（].*$`)
)

// bareTitle 和网页 Search.tsx 的 bare 一样：去掉括号、横线后面的和标点。
func bareTitle(title string) string {
	fold := func(t string, drop func(rune) bool) string {
		return strings.Map(func(r rune) rune {
			if unicode.IsSpace(r) || drop(r) {
				return -1
			}
			return r
		}, strings.ToLower(t))
	}
	if t := fold(titleDash.ReplaceAllString(titleTail.ReplaceAllString(title, ""), ""), func(r rune) bool { return unicode.IsPunct(r) || unicode.IsSymbol(r) }); t != "" {
		return t
	}
	return fold(title, func(rune) bool { return false })
}

// searchSongs 是搜到的全部歌，和网页点搜索结果时一样：同名的版本、翻唱只留第一首，点了哪首就留哪首。
func (s *Server) searchSongs(q string, start int64) []playlist.Song {
	view := s.Library.Snapshot()
	seen := map[string]bool{}
	if t, ok := view.Track(start); ok {
		seen[bareTitle(t.Title)] = true
	}
	var out []playlist.Song
	for t := range view.FindRows(q) {
		title := bareTitle(t.Title)
		if t.ID == start || !seen[title] {
			seen[title] = true
			out = append(out, playlist.Song{ID: t.ID})
		}
	}
	return out
}

// followSongs 是单首放完后自动接的一整轮，接不接、从哪挑看设置。
func (s *Server) followSongs() []playlist.Song { return idsOf(s.following(math.MaxInt)) }

// resumeAt 是这份列表上次放到第几首、几毫秒。
func (s *Server) resumeAt(ctx context.Context, key string, rules lists.Listening, songs []playlist.Song) (int, int64, bool) {
	if key == "" || !rules.Remember {
		return 0, 0, false
	}
	at := s.Lists.ResumeEntries(ctx, key, func(yield func(lists.Entry) bool) {
		var track store.TrackRow // 只看编号，整份共用一行
		for _, x := range songs {
			e := lists.Entry{State: lists.StateLibrary, Track: &track}
			if track.ID = x.ID; x.Online != nil {
				e = lists.Entry{State: lists.StateOnline, Key: x.Online.Key}
			}
			if !yield(e) {
				return
			}
		}
	})
	if at == nil {
		return 0, 0, false
	}
	return at.Index, at.Position, true
}

// quiet 接住没人要看的答复。
type quiet struct{}

func (quiet) Header() http.Header         { return http.Header{} }
func (quiet) Write(b []byte) (int, error) { return len(b), nil }
func (quiet) WriteHeader(int)             {}

// mendTime 是重新展开时最多等多久：来源可能在外面的服务器上。
const mendTime = 5 * time.Second

// mendSession 在给出会话之前，把曲库变过后失效的歌找回来。
func (s *Server) mendSession(r *http.Request, owner sessions.Owner, id string) error {
	return s.Sessions.Mend(r.Context(), owner, id, func(from sessions.Origin) (listed, auto []playlist.Song) {
		ctx, cancel := context.WithTimeout(r.Context(), mendTime)
		defer cancel()
		if from.Source != nil {
			if x, ok := s.expandSource(quiet{}, r.WithContext(ctx), from.Source, songAt{}); ok {
				listed = x.songs
			}
		}
		if from.Follow {
			auto = s.followSongs()
		}
		return listed, auto
	})
}
