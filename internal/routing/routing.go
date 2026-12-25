// Package routing decides who plays a request: the local library, an online platform, or
// Xiao AI. Every layer's answer is kept, so a decision can be explained afterwards.
package routing

import (
	"context"
	"encoding/json"
	"fmt"
	"log/slog"
	"slices"
	"strings"
	"sync/atomic"
	"time"

	"trackferry/internal/intent"
	"trackferry/internal/library"
	"trackferry/internal/listrules"
	"trackferry/internal/lists"
	"trackferry/internal/live"
	"trackferry/internal/names"
	"trackferry/internal/online"
	"trackferry/internal/store"
)

// Decisions.
const (
	Local  = "local"
	Online = "online"
	Native = "native"
)

// Candidate is one song a layer considered.
type Candidate struct {
	Title      string `json:"title"`
	Also       string `json:"also,omitempty"`
	Artist     string `json:"artist"`
	Origin     string `json:"origin,omitempty"`
	Detail     string `json:"detail,omitempty"`
	DurationMS int64  `json:"duration_ms,omitempty"`
	Cover      string `json:"cover,omitempty"`
}

// Layer is one stop on the way.
type Layer struct {
	Name       string      `json:"name"` // library | kuwo | kugou | migu | netease | xiaomi
	State      string      `json:"state"`
	Opinion    bool        `json:"opinion,omitempty"` // only asked who sang it first, not for audio
	MS         int64       `json:"ms"`
	Detail     string      `json:"detail,omitempty"`
	Candidates []Candidate `json:"candidates"`
}

// Route is a decision.
type Route struct {
	Preview    bool     `json:"preview"` // watch-only: nothing was played
	Decision   string   `json:"decision"`
	Reason     string   `json:"reason,omitempty"` // why Xiao AI keeps it
	Source     string   `json:"source,omitempty"` // library | kuwo | kugou | migu | netease | subsonic-*
	Origin     string   `json:"origin,omitempty"` // Subsonic 条目的来源分类标识（如 qq、qishui 等）
	Title      string   `json:"title,omitempty"`
	Artist     string   `json:"artist,omitempty"`
	Path       string   `json:"path,omitempty"`
	TrackID    int64    `json:"track_id,omitempty"`
	Online     string   `json:"online,omitempty"` // key of the online song, to play it again
	Cover      string   `json:"cover,omitempty"`
	Album      string   `json:"album,omitempty"`
	DurationMS int64    `json:"duration_ms,omitempty"`
	List       string   `json:"list,omitempty"` // the list that plays on after it
	PlaylistID string   `json:"playlist_id,omitempty"`
	Ordered    bool     `json:"ordered,omitempty"`
	Shuffled   bool     `json:"shuffled,omitempty"`
	PositionMS int64    `json:"position_ms,omitempty"`
	Others     []string `json:"others,omitempty"` // other singers of the same title in the library
	Basis      []Fact   `json:"basis,omitempty"`
	Layers     []Layer  `json:"layers"`
	MS         int64    `json:"ms"`

	match *library.Match
	found *online.Found
	asked string
	queue []int64
	order []int64
	// outside are the online songs of a list, under the negative ids of queue and order.
	outside map[int64]Outside
	ahead   []online.Candidate // online songs to play on after it

	// The online answer already taken when 先用洛雪 is on, so it is not asked twice.
	triedOnline bool
	preFound    *online.Found
	preOuts     []online.Outcome
}

// SetAhead makes these online songs play on after this one, in order.
func (r *Route) SetAhead(c []online.Candidate) { r.ahead = c }

// Ahead is the online songs that play on after this one, in order.
func (r *Route) Ahead() []online.Candidate { return r.ahead }

// Match is the local file chosen, if any.
func (r *Route) Match() *library.Match { return r.match }

// Found is the online song chosen, if any.
func (r *Route) Found() *online.Found { return r.found }

// Asked names the request the online song answers; the cache remembers it.
func (r *Route) Asked() string { return r.asked }

// askedKey is the same for requests that mean the same song.
func askedKey(in intent.Intent, query string) string {
	return names.Norm(in.Title) + "|" + names.Norm(in.Artist) + "|" + strings.Join(names.Versions(query), ",")
}

// Router is safe for concurrent use.
type Router struct {
	Library *library.Library
	Online  *online.Service // nil: no online layer
	// Cached returns the song kept from the last time this was asked; optional.
	Cached func(asked string) *online.Found
	// CachedKey returns the retained copy of an explicitly selected online song.
	CachedKey func(key string) *online.Found
	// Lists keeps the favourites and playlists; optional.
	Lists *lists.Service
	Log   *slog.Logger
	// Openable reports whether a local file can be read right now (nil: assume so).
	Openable func(rel string) bool
	// Missing hears of the songs of a list that cannot play, as the list is played; optional.
	Missing func(title, artist, list string)
	// Clues asks the model what a phrase may mean, for requests the rules could not place;
	// optional. It must not search or play anything itself. The error is what the model said
	// instead of an answer: the page shows it, so a model nobody configured is not silent.
	Clues func(ctx context.Context, heard string) ([]Clue, error)

	// lxFirst asks the online sources before the library: the owner picked "先用洛雪，曲库排第二".
	lxFirst atomic.Bool
}

// Preference keys.
const settingPrefix = "source."

// LoadSettings applies stored source switches.
func (r *Router) LoadSettings(ctx context.Context, st *store.Store) {
	for _, h := range r.health() {
		if v, err := st.Setting(ctx, settingPrefix+h.Source); err == nil && v != "" {
			r.Online.SetEnabled(h.Source, v == "on")
		}
	}
	if r.Online != nil {
		if v, err := st.Setting(ctx, qualitySetting); err == nil && v != "" {
			r.Online.SetQuality(online.Quality(v))
		}
	}
	// Unset means on: 洛雪 是主人自己接的那台服务器，默认排在曲库前面。
	r.lxFirst.Store(true)
	if v, err := st.Setting(ctx, lxFirstSetting); err == nil && v != "" {
		r.lxFirst.Store(v != "off")
	}
	r.loadSourceOrder(ctx, st)
}

// lxFirstSetting holds whether the online sources are asked before the library.
const lxFirstSetting = "play.lx_first"

// LxFirst reports whether online sources come before the library.
func (r *Router) LxFirst() bool { return r.lxFirst.Load() }

// SetLxFirst chooses whether online sources come before the library, and remembers it.
func (r *Router) SetLxFirst(ctx context.Context, st *store.Store, on bool) error {
	r.lxFirst.Store(on)
	v := "on"
	if !on {
		v = "off"
	}
	return st.SetSetting(ctx, lxFirstSetting, v)
}

const qualitySetting = "online.quality"

// SetQuality changes the online audio quality and remembers it; false for a value that is not one.
func (r *Router) SetQuality(ctx context.Context, st *store.Store, q online.Quality) (bool, error) {
	if r.Online == nil || !r.Online.SetQuality(q) {
		return false, nil
	}
	return true, st.SetSetting(ctx, qualitySetting, string(q))
}

// Quality is the online audio quality asked for first.
func (r *Router) Quality() online.Quality {
	if r.Online == nil {
		return online.High
	}
	return r.Online.Quality()
}

// SetSource switches an online source and remembers it.
func (r *Router) SetSource(ctx context.Context, st *store.Store, name string, on bool) (bool, error) {
	if r.Online == nil || !r.Online.SetEnabled(name, on) {
		return false, nil
	}
	v := "off"
	if on {
		v = "on"
	}
	return true, st.SetSetting(ctx, settingPrefix+name, v)
}

func (r *Router) health() []online.Health {
	if r.Online == nil {
		return nil
	}
	return r.Online.Health()
}

// versionOf is the singer in "刘若英版本的后来"; "" when the words say no such thing ("现场版").
func versionOf(artist string) string {
	for _, tail := range []string{"的版本", "版本", "版"} {
		if a, cut := strings.CutSuffix(artist, tail); cut {
			if a = strings.TrimSpace(a); len([]rune(a)) < 2 || len(names.Versions(artist)) > 0 {
				return ""
			}
			return a
		}
	}
	return ""
}

// Readings lists the ways to understand a song request, most literal last.
func Readings(in intent.Intent) []online.Reading {
	out := []online.Reading{{Title: in.Title, Artist: in.Artist}}
	if in.Artist != "" {
		if a := versionOf(in.Artist); a != "" {
			out = append(out, online.Reading{Title: in.Title, Artist: a})
		}
		// "我的天空" was split at 的; the whole phrase may be the title.
		// online.Find 取最后一项作为整句搜索词，因此字面拼接必须保持在最后。
		out = append(out, online.Reading{Title: in.Artist + "的" + in.Title})
		return out
	}
	if f := strings.Fields(in.Title); len(f) > 1 {
		a, b := strings.Join(f[:len(f)-1], " "), f[len(f)-1]
		out = []online.Reading{{Title: b, Artist: a}, {Title: a, Artist: b}, {Title: in.Title}}
		if len(f) > 2 {
			out = append(out[:2], online.Reading{Title: strings.Join(f[1:], " "), Artist: f[0]}, online.Reading{Title: in.Title})
		}
	}
	// “汪峰的怒放的生命”有两个以上的“的”，听的时候没拆：多试一种，第一个“的”前面是歌手。
	if a, t, ok := strings.Cut(in.Title, "的"); ok && strings.Contains(t, "的") {
		if a, t = strings.TrimSpace(a), strings.TrimSpace(t); a != "" && t != "" {
			out = append([]online.Reading{{Title: t, Artist: a}}, out...)
		}
	}
	return out
}

// Decide routes a recognised command. A song, a singer or an album is first read by the model
// when one is set up — it says what the words point at, which the rules alone cannot tell
// ("荒傻子吗 · 赵本山", "周杰伦最后一张专辑") — and its reading is what gets searched; the words as
// heard carry the request when the model has none or its guess plays nothing.
func (r *Router) Decide(ctx context.Context, in intent.Intent, query string) *Route {
	if ctx.Value(modelKey{}) != nil || !asksMusic(in) {
		return r.decide(ctx, in, query)
	}
	if r.Clues == nil {
		// No model at all: say so on the page, or the owner cannot tell this from a model
		// that read the words and found nothing.
		rt := r.decide(ctx, in, query)
		rt.Because("大模型", "没有接上模型：AI 问答没有启动")
		return rt
	}
	ctx = context.WithValue(ctx, modelKey{}, true)
	asked := time.Now()
	clues, modelErr := r.clues(ctx, query)
	took := time.Since(asked).Round(100 * time.Millisecond)
	var first *Route
	guesses := fromClues(clues, in)
	tried, held := 0, 0
	for i, again := range guesses {
		if i == modelTries {
			break
		}
		if names.Norm(again.Title) == names.Norm(in.Title) && names.Norm(again.Artist) == names.Norm(in.Artist) {
			continue // the words the rules already have
		}
		// 要的是「某某的歌」「某某的专辑」，模型却听成某一首歌：照它放就只放一首，接不上整段。
		if (in.Kind == intent.KindArtist || in.Control == intent.ListAlbum) && again.Kind == intent.KindSong {
			held++
			continue
		}
		tried++
		rt := r.decide(ctx, again, query)
		if rt.Decision != Native {
			rt.putModel(took, clues, i+1)
			rt.toldModel(took, in)
			return rt
		}
		if first == nil {
			first = rt
		}
	}
	rt := r.decide(ctx, in, query)
	rt.putModel(took, clues, 0)
	rt.toldModel(took, in)
	switch {
	case len(guesses) == 0:
		// Nothing came back: the page says why, or this would look like a silent no-op.
		if modelErr != nil {
			why := strings.TrimPrefix(modelErr.Error(), "模型")
			rt.Basis = append(rt.Basis, Fact{"大模型", fmt.Sprintf("问了 %s，它没答上来：%s", took, why)})
			break
		}
		rt.Basis = append(rt.Basis, Fact{"大模型", fmt.Sprintf("问了 %s，它一条歌名或专辑名都没给。到“AI 问答”里确认选了回答模型", took)})
	case rt.Decision == Native && first != nil:
		// Neither reading plays: say what the model thought, so the page tells why.
		rt.Basis = append(rt.Basis, Fact{"大模型", fmt.Sprintf("它的说法都没放上（第一条是 %s），改用原话再试", label(guesses[0]))})
	case held > 0:
		// The owner asked for a singer or an album; one song the model named is not that.
		rt.Basis = append(rt.Basis, Fact{"大模型", fmt.Sprintf("它说的是某一首（%s），没照它放：要的是整段连着放", label(guesses[0]))})
	case tried == 0:
		rt.Basis = append(rt.Basis, Fact{"大模型", fmt.Sprintf("问了 %s，它说的和听出来的原话一样，没有再拿它去查", took)})
	}
	return rt
}

// byModel records what the model did as its own step, right under 听成: the page's first
// question is what the model contributed.
func (r *Route) byModel(text string) {
	if strings.TrimSpace(text) == "" {
		return
	}
	f := Fact{"大模型", text}
	if len(r.Basis) == 0 {
		r.Basis = append(r.Basis, f)
		return
	}
	r.Basis = append(r.Basis[:1], append([]Fact{f}, r.Basis[1:]...)...)
}

// hasModel reports whether the page already says what the model did.
func (r *Route) hasModel() bool {
	for _, f := range r.Basis {
		if f.Name == "大模型" {
			return true
		}
	}
	return false
}

// toldModel says what the model did when no branch has said it yet. A request the model read
// and answered with an album must show that step: the album then is the model's, not the words'.
func (r *Route) toldModel(took time.Duration, heard intent.Intent) {
	if r.hasModel() {
		return
	}
	name := albumOf(r.List)
	if name == "" {
		return
	}
	if names.Norm(name) == names.Norm(heard.Title) || names.Norm(name) == names.Norm(heard.Title+" "+heard.Artist) {
		return // the words already named it
	}
	r.byModel(fmt.Sprintf("问了 %s，它说这是专辑《%s》", took, name))
}

// albumOf is the album a route plays, when it plays one whole.
func albumOf(list string) string {
	const head, tail = "专辑“", "”"
	if !strings.HasPrefix(list, head) || !strings.HasSuffix(list, tail) {
		return ""
	}
	return strings.TrimSpace(strings.TrimSuffix(strings.TrimPrefix(list, head), tail))
}

// putModel writes what the model was asked and what it answered, right under 听成: the page's
// first question is what the model did, and "大模型" alone told nobody anything.
func (r *Route) putModel(took time.Duration, clues []Clue, used int) {
	var parts []string
	for i, c := range clues {
		if i >= maxClues {
			break
		}
		var one []string
		if a := strings.TrimSpace(c.Album); a != "" {
			one = append(one, "专辑《"+a+"》")
		}
		if t := strings.TrimSpace(c.Title); t != "" && names.Norm(t) != names.Norm(c.Album) {
			one = append(one, "歌《"+t+"》")
		}
		if a := strings.TrimSpace(c.Artist); a != "" {
			one = append(one, a)
		}
		if len(one) == 0 {
			continue
		}
		parts = append(parts, fmt.Sprintf("%d) %s", i+1, strings.Join(one, " · ")))
	}
	if len(parts) == 0 {
		return
	}
	text := fmt.Sprintf("问了 %s，它听成 %s", took, strings.Join(parts, "；"))
	if used > 0 {
		text += fmt.Sprintf("。拿第 %d 条去查，查到了", used)
	}
	f := Fact{"大模型", text}
	if len(r.Basis) == 0 {
		r.Basis = append(r.Basis, f)
		return
	}
	// 紧跟“听成”，后面才是各家音源怎么答的。
	r.Basis = append(r.Basis[:1], append([]Fact{f}, r.Basis[1:]...)...)
}

// decide routes a recognised command.
func (r *Router) decide(ctx context.Context, in intent.Intent, query string) *Route {
	start := time.Now()
	tr := live.From(ctx)
	rt := &Route{Decision: Native, Layers: []Layer{}}
	version := in.Kind == intent.KindVersion // "another version" must not find the same one
	rt.Because("听成", "%s", Heard(query, in))
	defer func() {
		final := Layer{Name: "xiaomi", State: online.StateSkipped, Candidates: []Candidate{}}
		if rt.Decision == Native {
			final.State = online.StateHit
		}
		rt.Layers = append(rt.Layers, final)
		rt.MS = time.Since(start).Milliseconds()
		tr.Route(*rt)
	}()
	switch in.Kind {
	case intent.KindControl:
		rt.Reason = "播放控制由小爱处理"
		return rt
	case intent.KindArtist, intent.KindRandom:
		// "范特西的专辑" may be an album by its name.
		if in.Kind == intent.KindArtist && strings.Contains(query, "专辑") && len(r.Library.ArtistIDs(in.Artist)) == 0 {
			if as := r.Library.FindAlbums(in.Artist, ""); len(as) > 0 {
				r.album(ctx, rt, intent.Intent{Kind: intent.KindList, Control: intent.ListAlbum, Title: in.Artist}, 0)
				tr.Layer("library", rt.Layers[0])
				return rt
			}
		}
		// "林俊杰的专辑" is nothing the library can answer with one song: let the model name the
		// album, then play that album whole off the platforms.
		if in.Kind == intent.KindArtist && in.Artist != "" && strings.Contains(query, "专辑") && r.Online != nil {
			name, artist, took, said := r.albumName(ctx, in)
			if artist == "" {
				artist = in.Artist
			}
			if said != "" {
				rt.byModel(fmt.Sprintf("问了 %s，它说这是专辑《%s》·%s", took, said, artist))
			}
			if strings.TrimSpace(name) == "" {
				if a := r.biggestAlbum(ctx, artist); a != "" {
					name = a
					rt.byModel(fmt.Sprintf("问了 %s，它没说出哪张专辑；改问洛雪%s有哪些专辑，挑了曲目最多的《%s》", took, artist, a))
				} else {
					rt.byModel(fmt.Sprintf("问了 %s，它没说出专辑名，洛雪那儿也没拿到%s的专辑列表", took, artist))
				}
			}
			if r.albumOnline(ctx, rt, intent.Intent{Kind: intent.KindList, Control: intent.ListAlbum, Title: name, Artist: artist}, name) {
				return rt
			}
			rt.Layers = rt.Layers[:0]
		}
		r.pick(rt, in)
		tr.Layer("library", rt.Layers[0])
		// A singer the library has only a song or two of: the platforms have their whole run.
		if in.Kind == intent.KindArtist && r.Online != nil {
			switch {
			case rt.Decision != Local:
				r.singer(ctx, rt, in)
			case r.LxFirst() && len(r.Library.ArtistIDs(in.Artist)) < singerLeast:
				was, why, n := rt.Decision, rt.Reason, len(rt.Layers)
				held := len(r.Library.ArtistIDs(in.Artist))
				r.singer(ctx, rt, in)
				if rt.Decision == was {
					rt.Reason, rt.Layers = why, rt.Layers[:n]
				} else if rt.Layers[0].State == online.StateHit {
					rt.Layers[0].State = online.StateSkipped
					rt.Layers[0].Detail = fmt.Sprintf("曲库只有 %d 首，不够连着放", held)
				}
			}
		}
		return rt
	case intent.KindList:
		if in.Control == intent.ListAlbum {
			prev, _ := ctx.Value(prevKey{}).(Previous)
			// 「我要听林俊杰的最后一张专辑」听成「林俊杰最后一张」：没有具体的专辑名，先让模型认。
			in = r.nameAlbum(ctx, rt, in)
			r.album(ctx, rt, in, prev.Track)
			tr.Layer("library", rt.Layers[0])
			return rt
		}
		if in.Control == intent.ListFolder {
			prev, _ := ctx.Value(prevKey{}).(Previous)
			r.folder(ctx, rt, in, prev.Track)
			tr.Layer("library", rt.Layers[0])
			return rt
		}
		tr.Layer("library", Layer{Name: "library", State: online.StateAsking, Candidates: []Candidate{}})
		r.list(ctx, rt, in)
		tr.Layer("library", rt.Layers[0])
		return rt
	case intent.KindVersion:
		var ok bool
		prev, _ := ctx.Value(prevKey{}).(Previous)
		if prev.Title != "" {
			rt.Because("上一首", "%s", strings.TrimSpace(prev.Title+" "+prev.Artist))
		}
		if in, ok = r.version(ctx, in, query); !ok {
			rt.Reason = "没有别的版本"
			return rt
		}
		rt.Because("改成找", "%s", strings.TrimSpace(strings.Join([]string{in.Artist, in.Title}, " ")))
		if in.Kind == intent.KindArtist {
			r.pick(rt, in)
			tr.Layer("library", rt.Layers[0])
			return rt
		}
	case intent.KindSong:
		// A singer the library knows by the name without 版本, and not with it.
		if a := versionOf(in.Artist); a != "" && !r.knows(in.Artist) && r.knows(a) {
			in.Artist = a
		}
	default:
		rt.Reason = "不是点歌"
		return rt
	}
	// 先用洛雪：主人选了"洛雪优先，曲库排第二"，就先问线上，没找到再查曲库。
	if r.LxFirst() && r.Online != nil && !version && in.Title != "" {
		if r.onlineFirst(ctx, rt, in, query, tr) {
			return rt
		}
	}
	tr.Layer("library", Layer{Name: "library", State: online.StateAsking, Candidates: []Candidate{}})
	hit, rivals := r.local(ctx, rt, in, query)
	tr.Layer("library", rt.Layers[0])
	if hit {
		return rt
	}
	if len(rivals) > 0 && (r.Online == nil || r.sure(rivals)) {
		r.settle(rt, rivals, nil)
		return rt
	}
	if r.Online == nil {
		if version || !r.near(ctx, rt, in, query) {
			rt.Reason = "曲库没有这首歌"
		}
		return rt
	}
	if !version {
		rt.asked = askedKey(in, query)
	}
	if rt.asked != "" && len(rivals) == 0 && r.Cached != nil {
		if f := r.Cached(rt.asked); f != nil && r.Online.Enabled(f.Candidate.Source) {
			rt.takeOnline(f)
			l := Layer{Name: rt.Source, State: online.StateHit, Detail: "以前放过，缓存里有", Candidates: []Candidate{}}
			rt.Layers = append(rt.Layers, l)
			tr.Layer(rt.Source, l)
			rt.Because("选它", "以前放过，缓存里有，不用再去找")
			return rt
		}
	}
	misheard := 0
	if len(rivals) == 0 && !version {
		misheard = r.misheard(ctx, in, query)
	}
	// One song of the library is a character off, and by the singer that was named: a title
	// as it was said most likely exists nowhere, so the platforms are not kept waiting for (#32).
	if misheard == 1 && r.near(ctx, rt, in, query) {
		rt.Because("不问线上", "曲库里只有这一首差一个字，歌手也对得上")
		tr.Layer("library", rt.Layers[0])
		return rt
	}
	if len(rivals) > 0 || misheard > 0 {
		// The platforms are only asked for an opinion, or the library has what was likely meant,
		// so they get less time.
		var cancel context.CancelFunc
		ctx, cancel = context.WithTimeout(ctx, 2500*time.Millisecond)
		defer cancel()
	}
	if tr != nil {
		ctx = online.WithProgress(ctx, func(o online.Outcome) { tr.Layer(o.Source, opinion(layer(o), rivals)) })
	}
	var found *online.Found
	var outs []online.Outcome
	if rt.triedOnline {
		// 先用洛雪时已经问过一遍：同一个问题不再问第二次，省掉一次等待。
		found, outs = rt.preFound, rt.preOuts
	} else {
		found, outs = r.Online.Find(ctx, Readings(in), query)
	}
	restricted, exact := false, false
	for _, o := range outs {
		restricted = restricted || o.State == online.StateRestricted
		exact = exact || o.State == online.StateRestricted && !o.Near
		if !rt.triedOnline {
			rt.Layers = append(rt.Layers, opinion(layer(o), rivals))
		}
	}
	if len(rivals) > 0 {
		if found != nil && found.Near {
			found = nil
		}
		r.settle(rt, rivals, found)
		return rt
	}
	// Nothing is as it was said: the library may have what was meant.
	if (found == nil || found.Near) && !exact && !version && r.near(ctx, rt, in, query) {
		tr.Layer("library", rt.Layers[0])
		return rt
	}
	if found != nil && found.Near {
		rt.asked = "" // a guess is not kept as the answer
	}
	if found == nil {
		if again, more := r.titledAgain(ctx, in, query); again != nil {
			found, outs = again, append(outs, more...)
			rt.Because("再搜一次", "带上歌手的说法一家都没搜到，去掉歌手只搜“%s”就找到了", in.Title)
			r.relayer(rt, more)
		} else {
			rt.Reason = reason(outs, restricted)
			return rt
		}
	}
	rt.takeOnline(found)
	rt.online(outs)
	return rt
}

// titledAgain asks once more with the song title alone. A phrase the platforms see as "singer +
// title" makes their own search worse — and a misheard singer name would hide a song they have.
func (r *Router) titledAgain(ctx context.Context, in intent.Intent, query string) (*online.Found, []online.Outcome) {
	if r.Online == nil || strings.TrimSpace(in.Title) == "" || strings.TrimSpace(in.Artist) == "" {
		return nil, nil
	}
	if names.Norm(in.Title) == names.Norm(query) {
		return nil, nil // already only the title
	}
	c, cancel := context.WithTimeout(ctx, 8*time.Second)
	defer cancel()
	r.Log.Info("点歌　只用歌名再搜一次", "歌名", in.Title)
	return r.Online.Find(c, []online.Reading{{Title: in.Title}}, in.Title)
}

// relayer puts what the second search found onto the layers the first one left behind.
func (r *Router) relayer(rt *Route, outs []online.Outcome) {
	for i := range rt.Layers {
		for _, o := range outs {
			if rt.Layers[i].Name == o.Source {
				rt.Layers[i].State, rt.Layers[i].Detail, rt.Layers[i].MS = o.State, o.Detail, rt.Layers[i].MS+o.MS
				rt.Layers[i].Candidates = nil
				for _, c := range o.Candidates {
					rt.Layers[i].Candidates = append(rt.Layers[i].Candidates, Candidate{Title: c.Title, Artist: c.Artist, DurationMS: c.DurationMS})
				}
			}
		}
	}
}

// onlineFirst asks the online sources before the library, as 先用洛雪 does, and plays what it
// found. It reports false when nothing exact came back, so the library is asked next with the
// platforms' answers already in hand.
func (r *Router) onlineFirst(ctx context.Context, rt *Route, in intent.Intent, query string, tr *live.Trace) bool {
	if tr != nil {
		ctx = online.WithProgress(ctx, func(o online.Outcome) { tr.Layer(o.Source, layer(o)) })
	}
	found, outs := r.Online.Find(ctx, Readings(in), query)
	if found == nil {
		if again, more := r.titledAgain(ctx, in, query); again != nil {
			found, outs = again, append(outs, more...)
			rt.Because("再搜一次", "带上歌手的说法一家都没搜到，去掉歌手只搜“%s”就找到了", in.Title)
		}
	}
	rt.triedOnline, rt.preFound, rt.preOuts = true, found, outs
	rt.Because("按设置先问线上", "设置里选了先问洛雪，曲库排在后面")
	for _, o := range outs {
		rt.Layers = append(rt.Layers, layer(o))
	}
	if found == nil || found.Near || (in.Artist != "" && !names.ArtistMatch(found.Candidate.Artist, in.Artist)) {
		return false
	}
	rt.takeOnline(found)
	rt.online(outs)
	rt.Layers = append(rt.Layers, Layer{Name: "library", State: online.StateSkipped, Detail: "线上先找到了，曲库没查", Candidates: []Candidate{}})
	return true
}

func (rt *Route) takeOnline(f *online.Found) {
	c := f.Candidate
	rt.Decision, rt.Source, rt.Origin, rt.Title, rt.Artist, rt.found, rt.Online = Online, c.Source, c.Origin, c.Title, c.Artist, f, c.Key
	rt.DurationMS = f.Stream.Duration.Milliseconds()
	// The platform's own picture and album go with it, so every place that shows the song
	// (此刻, the lock screen, the queue) shows the same cover the list did.
	if rt.Cover == "" {
		rt.Cover = c.Cover
	}
	if rt.Album == "" {
		rt.Album = c.Album
	}
}

func layer(o online.Outcome) Layer {
	l := Layer{Name: o.Source, State: o.State, MS: o.MS, Detail: o.Detail, Candidates: []Candidate{}}
	for _, c := range o.Candidates {
		d := c.Why
		if d == "" && c.Restricted {
			d = "要会员"
		}
		l.Candidates = append(l.Candidates, Candidate{Title: c.Title, Also: c.Also, Artist: c.Artist, Origin: c.Origin, Detail: d, DurationMS: c.DurationMS, Cover: c.Cover})
	}
	return l
}

// opinion turns a platform's answer into who it thinks sang the song first. Whether it would
// let us play it does not matter.
func opinion(l Layer, rivals []library.Match) Layer {
	if len(rivals) == 0 {
		return l
	}
	l.Opinion, l.Detail = true, ""
	if l.State == online.StateAsking || l.State == online.StateDisabled || l.State == online.StateOpen {
		return l
	}
	if who := l.vote(rivals); who != "" {
		l.State, l.Detail = online.StateHit, "原唱是"+who
	} else if l.State != online.StateError && l.State != online.StateTimeout {
		l.State, l.Detail = online.StateMiss, "说不准原唱"
	}
	return l
}

func (l Layer) vote(rivals []library.Match) string {
	for _, c := range l.Candidates {
		for _, m := range rivals {
			sameTitle := names.Norm(c.Title) == names.Norm(m.Title) || (c.Also != "" && names.Norm(c.Also) == names.Norm(m.Title))
			if sameTitle && names.SameArtist(m.Artist, c.Artist) {
				return m.Artist
			}
		}
	}
	return ""
}

// sure reports that the library alone settles it: a favourite, or a singer it has far more of.
func (r *Router) sure(rivals []library.Match) bool {
	count := map[string]int{}
	for _, m := range rivals {
		if m.RecordingFavorite || m.Favorite {
			return true
		}
		count[m.Artist] = r.Library.Count(m.Artist)
	}
	best, next := 0, 0
	for _, n := range count {
		if n > best {
			best, next = n, best
		} else if n > next {
			next = n
		}
	}
	return best >= 6 && best >= next*4
}

// settle picks one of several same-named songs in the library: the singer the platforms agree
// on, else the favourite, else the singer the library has most of. A song that is there is
// always played; the others stay listed so another can be asked for by its singer.
func (r *Router) settle(rt *Route, rivals []library.Match, found *online.Found) {
	play := func(m library.Match, why string) bool {
		if !r.openable(m) {
			return false
		}
		l := &rt.Layers[0]
		l.State, l.Detail = online.StateHit, why
		rt.Reason = ""
		rt.Because("选它", "%s", why)
		rt.take(m)
		for _, o := range rivals {
			if !names.SameArtist(o.Artist, m.Artist) && !slices.Contains(rt.Others, o.Artist) && len(rt.Others) < 4 {
				rt.Others = append(rt.Others, o.Artist)
			}
		}
		return true
	}
	for _, l := range rt.Layers {
		if !l.Opinion {
			continue
		}
		if who := l.vote(rivals); who != "" {
			for _, m := range rivals {
				if m.Artist == who && play(m, "同名歌曲，原唱是"+who) {
					return
				}
			}
		}
	}
	if found != nil {
		for _, m := range rivals {
			if names.SameArtist(m.Artist, found.Candidate.Artist) && play(m, "同名歌曲，线上公认是"+m.Artist) {
				return
			}
		}
	}
	order := slices.Clone(rivals)
	// 先看版本与匹配度、是否收藏（含同录音），再按歌手曲库数量与格式顺序决定。
	slices.SortStableFunc(order, func(a, b library.Match) int {
		if a.FitRank != b.FitRank {
			return a.FitRank - b.FitRank
		}
		af, bf := a.RecordingFavorite || a.Favorite, b.RecordingFavorite || b.Favorite
		if af != bf {
			if af {
				return -1
			}
			return 1
		}
		if d := r.Library.Count(b.Artist) - r.Library.Count(a.Artist); d != 0 {
			return d
		}
		return a.FormatRank - b.FormatRank
	})
	for i, m := range order[:min(4, len(order))] {
		why := "没有更多依据"
		if i == 0 && len(order) > 1 {
			o := order[1]
			mf, of := m.RecordingFavorite || m.Favorite, o.RecordingFavorite || o.Favorite
			switch {
			case m.FitRank != o.FitRank:
				why = "歌名或版本更贴近你说的"
			case mf && !of:
				why = "你收藏了它"
			default:
				if n, k := r.Library.Count(m.Artist), r.Library.Count(o.Artist); n > k {
					why = fmt.Sprintf("曲库里 %d 首，比%s的 %d 首多", n, o.Artist, k)
				}
			}
		}
		if play(m, "几位歌手都唱过，先放"+m.Artist+"的："+why) {
			return
		}
	}
	rt.Layers[0].State, rt.Layers[0].Detail = online.StateError, "文件暂时读不到"
	rt.Reason = "曲库里的文件暂时读不到"
}

func reason(outs []online.Outcome, restricted bool) string {
	n := map[string]int{}
	for _, o := range outs {
		n[o.State]++
	}
	switch {
	case restricted:
		return "曲库没有，线上只有会员或试听版本"
	case n[online.StateDisabled] == len(outs):
		return "曲库没有，在线音源都关着"
	case n[online.StateMiss] == len(outs):
		return "曲库和线上都没有这首歌"
	case n[online.StateMiss] > 0:
		return "曲库没有，线上没找到（有音源没答上来）"
	}
	return "曲库没有，在线音源都没答上来"
}

type preferMP3Key struct{}

// PreferMP3 标记本次点歌目标音箱会转 MP3，强制优先挑选曲库中现成的 MP3 文件。
func PreferMP3(ctx context.Context) context.Context {
	return context.WithValue(ctx, preferMP3Key{}, true)
}

func (r *Router) formatPrefs(ctx context.Context) library.FormatPrefs {
	if mp3, _ := ctx.Value(preferMP3Key{}).(bool); mp3 {
		return library.MP3FormatPrefs()
	}
	return r.Library.FormatPrefs()
}

func (r *Router) local(ctx context.Context, rt *Route, in intent.Intent, query string) (bool, []library.Match) {
	start := time.Now()
	l := Layer{Name: "library", State: online.StateMiss, Candidates: []Candidate{}}
	defer func() { l.MS = time.Since(start).Milliseconds(); rt.Layers = append([]Layer{l}, rt.Layers...) }()
	if r.Library.Size() == 0 {
		l.State, l.Detail = online.StateError, "曲库还没有索引到歌"
		return false, nil
	}
	prefs := r.formatPrefs(ctx)
	res, ok := library.Result{}, false
	for _, rd := range Readings(in) {
		if res = r.Library.SongWithPrefs(rd.Title, rd.Artist, query, prefs); len(res.Matches) > 0 {
			ok = true
			break
		}
	}
	if !ok {
		if in.Artist == "" {
			res, _, _ = r.Library.SplitWithPrefs(in.Title, query, prefs)
		}
		if len(res.Matches) == 0 {
			// Same title by someone else explains the miss.
			if in.Artist != "" {
				if other := r.Library.SongWithPrefs(in.Title, "", query, prefs); len(other.Matches) > 0 {
					l.Detail = fmt.Sprintf("有《%s》，但不是%s唱的", in.Title, in.Artist)
					l.Candidates = show(other.Matches)
				}
			}
			if l.Detail == "" {
				l.Detail = fmt.Sprintf("%d 首里没有歌名叫《%s》的", r.Library.Size(), in.Title)
			}
			return false, nil
		}
	}
	l.Candidates = show(res.Matches)
	if res.Ambiguous {
		l.State = online.StateAmbiguous
		l.Detail = "同名歌曲：" + strings.Join(res.Artists[:min(4, len(res.Artists))], "、")
		return false, res.Matches
	}
	for _, m := range res.Matches[:min(3, len(res.Matches))] {
		if !r.openable(m) {
			l.Detail = "文件暂时读不到"
			continue
		}
		l.State, l.Detail = online.StateHit, ""
		rt.Because("选它", "%s", chose(m, res.Matches, query))
		rt.take(m)
		return true, nil
	}
	l.State = online.StateError
	return false, nil
}

// near plays the song of the library that was meant, if a character of it was misheard.
func (r *Router) near(ctx context.Context, rt *Route, in intent.Intent, query string) bool {
	start := time.Now()
	prefs := r.formatPrefs(ctx)
	for _, rd := range Readings(in) {
		res := r.Library.NearWithPrefs(rd.Title, rd.Artist, query, prefs)
		if len(res.Matches) == 0 {
			continue
		}
		was, basis := rt.Layers[0], len(rt.Basis)
		rt.Layers[0].Candidates = show(res.Matches)
		if res.Ambiguous {
			for i := range rt.Layers {
				rt.Layers[i].Opinion = false
			}
		}
		r.settle(rt, res.Matches, nil)
		if rt.Decision != Local {
			rt.Layers[0], rt.Basis, rt.Reason = was, rt.Basis[:basis], ""
			continue
		}
		why := "按听错一个字，放" + strings.TrimSpace(rt.Artist+"的《"+rt.Title+"》")
		rt.Layers[0].MS += time.Since(start).Milliseconds()
		rt.Layers[0].Detail = why
		rt.Basis = append(rt.Basis[:basis], Fact{"选它", why})
		rt.asked = ""
		return true
	}
	return false
}

// misheard tells what the library has a character off what was said: 0 nothing, 1 a single
// song by the singer that was named, 2 something less certain.
func (r *Router) misheard(ctx context.Context, in intent.Intent, query string) int {
	prefs := r.formatPrefs(ctx)
	for i, rd := range Readings(in) {
		res := r.Library.NearWithPrefs(rd.Title, rd.Artist, query, prefs)
		if len(res.Matches) == 0 {
			continue
		}
		if i > 0 || in.Artist == "" || res.Ambiguous {
			return 2
		}
		title := names.Norm(res.Matches[0].Title)
		for _, m := range res.Matches {
			// Copies of one song in other formats are still the one song.
			if names.Norm(m.Title) != title || names.ArtistMatchTier(m.Artist, in.Artist) < names.MatchHanAlias {
				return 2
			}
		}
		return 1
	}
	return 0
}

// knows reports whether the library has songs by a singer.
func (r *Router) knows(artist string) bool {
	_, n := r.Library.Artist(artist)
	return n > 0
}

func (r *Router) openable(m library.Match) bool {
	return r.Openable == nil || r.Openable(m.Path)
}

func (rt *Route) take(m library.Match) {
	rt.Decision, rt.Source, rt.Title, rt.Artist, rt.Path, rt.DurationMS, rt.match = Local, "library", m.Title, m.Artist, m.Path, m.DurationMS, &m
	rt.TrackID, rt.Cover, rt.Album = m.ID, m.Cover, m.Album
}

func (r *Router) pick(rt *Route, in intent.Intent) {
	start := time.Now()
	l := Layer{Name: "library", State: online.StateMiss, Candidates: []Candidate{}}
	if in.Kind == intent.KindArtist && len(r.Library.ArtistIDs(in.Artist)) == 0 {
		if a := r.Library.NearArtist(in.Artist); a != "" {
			rt.Because("改成找", "曲库里没有%s，按听错一个字找%s", in.Artist, a)
			in.Artist = a
		}
	}
	for range 5 {
		var m library.Match
		n := 0
		if in.Kind == intent.KindArtist {
			m, n = r.Library.Artist(in.Artist)
		} else {
			m, n = r.Library.Random()
		}
		if n == 0 {
			break
		}
		if !r.openable(m) {
			l.State, l.Detail = online.StateError, "文件暂时读不到"
			continue
		}
		l.State, l.Detail = online.StateHit, fmt.Sprintf("从 %d 首里随机", n)
		l.Candidates = show([]library.Match{m})
		rt.Because("选它", "从 %d 首里随机抽到", n)
		rt.take(m)
		if in.Kind == intent.KindRandom {
			// "Play some music" asks for music, not for one song: random songs follow it, whatever
			// the setting for what follows a song picked alone says.
			if ids := r.Library.RandomIDs(listrules.Follow); len(ids) > 1 {
				q := shuffled(ids, m.ID)
				rt.List, rt.queue, rt.order, rt.Shuffled = "随机播放", q, q, true
				l.Detail = fmt.Sprintf("从 %d 首里随机，连着放", n)
				rt.Basis[len(rt.Basis)-1].Text = l.Detail
			}
		}
		if in.Kind == intent.KindArtist {
			if ids := r.Library.ArtistIDs(in.Artist); len(ids) > 1 {
				rt.List, rt.queue, rt.order = in.Artist+"的歌", shuffled(ids, m.ID), ids
				l.Detail = fmt.Sprintf("%s的 %d 首歌，连着放", in.Artist, len(ids))
				rt.Basis[len(rt.Basis)-1].Text = l.Detail
			}
		}
		break
	}
	if l.State != online.StateHit {
		rt.Reason = "曲库里没有可以随机的歌"
		if in.Kind == intent.KindArtist {
			rt.Reason = "曲库里没有" + in.Artist + "的歌"
		}
	}
	l.MS = time.Since(start).Milliseconds()
	rt.Layers = append(rt.Layers, l)
}

func show(ms []library.Match) []Candidate {
	out := []Candidate{}
	for _, m := range ms[:min(6, len(ms))] {
		c := Candidate{Title: m.Title, Artist: m.Artist, Detail: m.Path, DurationMS: m.DurationMS, Cover: m.Cover}
		if m.GUID != "" {
			c.Detail = m.Album
		}
		out = append(out, c)
	}
	return out
}

// JSON encodes the route for storage.
func (r *Route) JSON() []byte {
	b, _ := json.Marshal(r)
	return b
}

// Label names the song for people.
func (r *Route) Label() string {
	s := r.Title
	if r.Artist != "" {
		s = r.Artist + " - " + s
	}
	return s
}

// ForTest is an online route for other packages' tests.
func ForTest(title, artist string) *Route {
	return &Route{Decision: Online, Source: "kuwo", Title: title, Artist: artist, Layers: []Layer{}, found: &online.Found{}}
}

// SetQueueForTest sets queue and order for tests in other packages.
func (r *Route) SetQueueForTest(ids []int64) {
	r.queue, r.order = ids, ids
}
