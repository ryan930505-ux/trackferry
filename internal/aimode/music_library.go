package aimode

import (
	"context"
	"errors"
	"fmt"
	"slices"
	"strings"

	"trackferry/internal/cast"
	"trackferry/internal/library"
	"trackferry/internal/listrules"
	"trackferry/internal/names"
	"trackferry/internal/online"
	"trackferry/internal/routing"
	"trackferry/internal/store"
	"trackferry/internal/stream"
	"trackferry/internal/takeover"
	"trackferry/internal/tv"
	"trackferry/internal/xiaomi"
)

// MusicTools connects the model's read-only lookup to the same catalog and queues as the UI.
type MusicTools struct {
	Store      *store.Store
	Router     *routing.Router
	Dispatcher *takeover.Dispatcher
	Remote     *tv.Remote
	Cast       *cast.Manager
	Streams    *stream.Server
	TV         bool
}

type musicBackend interface {
	lookup(context.Context, []songGuess, bool) searchResult
	outputs(context.Context) ([]musicOutput, error)
	submit(context.Context, musicAction) error
}

type MusicTrack struct {
	Title  string `json:"title"`
	Artist string `json:"artist"`
	Album  string `json:"album,omitempty"`
	Source string `json:"source"`
	id     int64
	route  *routing.Route
	// ahead are the album's other songs, played on after this one: an album asked for by name
	// is one request, and stopping after the first song is not what was asked for.
	ahead []online.Candidate
}

type musicOutput struct {
	id, name, alias, kind string
	ready                 bool
}

type searchResult struct {
	tracks            []MusicTrack
	albumVague        string // an album named only relatively ("最后一张"), which cannot be looked up
	unreadable        bool
	onlineFailed      bool
	onlineUnavailable bool
	onlineChecks      []string
}

func (m *MusicTools) lookup(ctx context.Context, guesses []songGuess, allowOnline bool) searchResult {
	var result searchResult
	seen := map[string]bool{}
	for _, g := range guesses {
		if ctx.Err() != nil {
			return result
		}
		if g.Title == "" {
			continue
		}
		found := m.Router.Library.Song(g.Title, g.Artist, g.Title+" "+g.Version)
		for _, song := range found.Matches {
			if !sameVersion(song, g) {
				continue
			}
			route, ok := m.Router.Next(song.ID, "")
			if !ok {
				result.unreadable = true
				continue
			}
			identity := names.Norm(song.Title) + "\x00" + names.Norm(song.Artist) + "\x00" + names.Norm(song.Album)
			if seen[identity] {
				continue
			}
			seen[identity] = true
			result.tracks = append(result.tracks, MusicTrack{Title: song.Title, Artist: song.Artist, Album: song.Album, Source: "library", id: song.ID, route: route})
			if len(result.tracks) >= 5 {
				return result
			}
		}
	}
	// An album asked for by name: its songs are the ones wanted, in the library's own order.
	for _, g := range guesses {
		if g.Album == "" || ctx.Err() != nil {
			continue
		}
		if relativeAlbum(g.Album) {
			// "最后一张专辑" is not a name: searching it finds nothing, so the listener is asked.
			result.albumVague = g.Album
			continue
		}
		for _, al := range m.Router.Library.FindAlbums(g.Album, g.Artist) {
			_, tracks := m.Router.Library.AlbumTracks(al.ID)
			for _, song := range tracks {
				route, ok := m.Router.Next(song.ID, "")
				if !ok {
					result.unreadable = true
					continue
				}
				identity := names.Norm(song.Title) + "\x00" + names.Norm(song.Artist) + "\x00" + names.Norm(song.Album)
				if seen[identity] {
					continue
				}
				seen[identity] = true
				result.tracks = append(result.tracks, MusicTrack{Title: song.Title, Artist: song.Artist, Album: song.Album, Source: "library", id: song.ID, route: route})
				if len(result.tracks) >= 5 {
					return result
				}
			}
		}
	}
	if len(result.tracks) > 0 || !allowOnline {
		return result
	}
	if m.Router.Online == nil || !slices.ContainsFunc(m.Router.Online.Health(), func(h online.Health) bool { return h.Enabled }) {
		result.onlineUnavailable = true
		result.onlineChecks = []string{"没有启用的在线音源"}
		return result
	}
	for _, g := range guesses {
		if ctx.Err() != nil {
			return result
		}
		if g.Title == "" && g.Album != "" && !relativeAlbum(g.Album) {
			// Only 洛雪 and the other servers are asked this way: a platform search for an album's
			// name answers with its songs, which Find would then judge against that name and drop.
			result.onlineChecks = append(result.onlineChecks, m.albumOnline(ctx, g, &result, seen)...)
			continue
		}
		found, outcomes := m.Router.Online.Find(ctx, []online.Reading{{Title: g.Title, Artist: g.Artist}}, g.Version)
		for _, outcome := range outcomes {
			if outcome.State != online.StateDisabled {
				result.onlineChecks = append(result.onlineChecks, fmt.Sprintf("%s · %s · %s · %d 毫秒", onlineName(outcome.Source), g.Title, onlineStatus(outcome.State), outcome.MS))
			}
			switch outcome.State {
			case online.StateRestricted, online.StateError, online.StateTimeout, online.StateOpen:
				result.onlineFailed = true
			}
		}
		if found == nil || found.Near || g.Artist != "" && !names.ArtistMatch(found.Candidate.Artist, g.Artist) {
			continue
		}
		c := found.Candidate
		if !sameVersion(library.Match{TrackRow: store.TrackRow{Title: c.Title, Album: c.Album}}, g) {
			continue
		}
		key := names.Norm(c.Title) + "\x00" + names.Norm(c.Artist) + "\x00" + names.Norm(c.Album)
		if seen[key] {
			continue
		}
		seen[key] = true
		result.tracks = append(result.tracks, MusicTrack{Title: c.Title, Artist: c.Artist, Album: c.Album, Source: c.Source, route: routing.FromOnline(found)})
	}
	return result
}

// relativeAlbum tells a phrase that points at an album from one that names it.
func relativeAlbum(s string) bool {
	// 小爱常把"最后一张"听成"最后首""最后章"，也常说"最新那张""上一个专辑"。
	return mentions(s, "最后一张", "最后一首", "最后首", "最后张", "最后章", "最后那个专辑", "最后那张",
		"最新专辑", "最新的专辑", "最新的一张", "最新首", "最新那张", "最新的那张",
		"上一张", "上一个专辑", "上次那个专辑", "新专辑", "最近的专辑", "最近那张",
		"这一张", "那张专辑", "这张专辑", "第一张", "头一张", "首张")
}

// albumOnline looks an album up on the online sources and keeps its songs. The songs play on
// one after another: an album asked for by name is one request, not one song.
func (m *MusicTools) albumOnline(ctx context.Context, g songGuess, result *searchResult, seen map[string]bool) []string {
	var checks []string
	var songs []online.Candidate
	// 歌源自己有专辑对象时先问它——按歌名搜"歌手 专辑名"只能碰运气，专辑不是歌名。
	if found, outs, ok := m.Router.Online.Album(ctx, g.Album, g.Artist); ok {
		for _, o := range outs {
			if o.State != online.StateDisabled {
				checks = append(checks, fmt.Sprintf("%s · %s · %s · %d 毫秒", onlineName(o.Source), g.Album, onlineStatus(o.State), o.MS))
			}
		}
		songs = found
	}
	if len(songs) == 0 {
		q := strings.TrimSpace(strings.TrimSpace(g.Artist) + " " + g.Album)
		cands, outcomes := m.Router.Online.Search(ctx, q)
		for _, outcome := range outcomes {
			if outcome.State != online.StateDisabled {
				checks = append(checks, fmt.Sprintf("%s · %s · %s · %d 毫秒", onlineName(outcome.Source), g.Album, onlineStatus(outcome.State), outcome.MS))
			}
		}
		for _, c := range cands {
			if c.Album == "" || names.Norm(c.Album) != names.Norm(g.Album) && !strings.Contains(names.Norm(c.Album), names.Norm(g.Album)) {
				continue
			}
			if g.Artist != "" && !names.ArtistMatch(c.Artist, g.Artist) {
				continue
			}
			if c.Restricted {
				continue
			}
			songs = append(songs, c)
		}
	}
	var keep []online.Candidate
	for _, c := range songs {
		if c.Restricted {
			continue
		}
		key := names.Norm(c.Title) + "\x00" + names.Norm(c.Artist) + "\x00" + names.Norm(c.Album)
		if seen[key] {
			continue
		}
		seen[key] = true
		keep = append(keep, c)
	}
	for i, c := range keep {
		if len(result.tracks) >= 5 {
			break
		}
		// 在这首之后接着放这张专辑的其余歌，从头绕回来。
		var ahead []online.Candidate
		for _, rest := range append(append([]online.Candidate{}, keep[i+1:]...), keep[:i]...) {
			ahead = append(ahead, rest)
		}
		if len(ahead) > 11 {
			ahead = ahead[:11]
		}
		result.tracks = append(result.tracks, MusicTrack{Title: c.Title, Artist: c.Artist, Album: c.Album, Source: c.Source,
			route: routing.FromOnline(&online.Found{Candidate: c}), ahead: ahead})
	}
	return checks
}

func onlineName(source string) string {
	switch source {
	case "kuwo":
		return "酷我"
	case "kugou":
		return "酷狗"
	case "migu":
		return "咪咕"
	case "netease":
		return "网易云音乐"
	}
	return source
}

func onlineStatus(state string) string {
	switch state {
	case online.StateHit:
		return "已找到可播版本"
	case online.StateMiss:
		return "未匹配"
	case online.StateRestricted:
		return "受限或仅试听"
	case online.StateTimeout:
		return "超时"
	case online.StateOpen, online.StateSkipped:
		return "暂未查询"
	case online.StateError:
		return "请求失败"
	}
	return state
}

func sameVersion(song library.Match, guess songGuess) bool {
	plain, _ := names.SplitTitle(song.Title)
	if names.Norm(song.Title) != names.Norm(guess.Title) && names.Norm(plain) != names.Norm(guess.Title) {
		return false
	}
	version := names.Norm(guess.Version)
	if version == "" {
		return true
	}
	label := song.Title + " " + song.Album
	if version == "原唱" || version == "原版" || version == "录音室版" {
		return names.VersionPenalty(label, "原唱") == 0
	}
	switch version {
	case "live", "现场版", "现场", "演唱会版", "演唱会":
		return mentions(label, "live", "现场", "演唱会")
	default:
		return strings.Contains(names.Norm(label), strings.TrimSuffix(version, "版"))
	}
}

func (m *MusicTools) outputs(ctx context.Context) ([]musicOutput, error) {
	devices, err := m.Store.Devices(ctx)
	if err != nil {
		return nil, err
	}
	out := make([]musicOutput, 0, len(devices))
	for _, d := range devices {
		if !d.InAccount {
			continue
		}
		name := d.Alias
		if name == "" {
			name = d.Name
		}
		out = append(out, musicOutput{d.DeviceID, name, d.Name, "speaker", d.Mode != store.ModeOff && d.Presence == "online"})
	}
	if m.TV && m.Remote != nil {
		tvs, err := m.Store.TVs(ctx)
		if err != nil {
			return nil, err
		}
		for _, d := range tvs {
			_, on := m.Remote.State(d.ID, false)
			out = append(out, musicOutput{d.ID, d.Name, "", "tv", on})
		}
	}
	if m.Cast != nil && m.Remote != nil {
		for _, d := range m.Cast.On() {
			_, on := m.Remote.State(d.ID, false)
			out = append(out, musicOutput{d.ID, d.Name, "", d.Kind, on})
		}
	}
	return out, nil
}

var (
	errMusicQueue  = errors.New("目标设备没有正在播放的队列")
	errMusicOutput = errors.New("目标设备未接入或已离线")
)

func (m *MusicTools) submit(ctx context.Context, a musicAction) error {
	if err := ctx.Err(); err != nil {
		return err
	}
	track, output := a.track, a.output
	route := track.route
	if track.id > 0 {
		var ok bool
		route, ok = m.Router.Next(track.id, "")
		if !ok {
			return errors.New("这首歌现在读不到")
		}
	} else {
		if route == nil || route.Online == "" || m.Router.Online == nil || !m.Router.Online.Enabled(route.Source) {
			return errors.New("这个在线音源暂时不可用")
		}
		found, err := m.Router.Online.Take(ctx, route.Online)
		if err != nil {
			return err
		}
		route = routing.FromOnline(found)
	}
	// 整张专辑点下来时，把其余的歌接在这首后面一起排好，否则音箱放完一首就停。
	if len(track.ahead) > 0 && route != nil {
		route.SetAhead(track.ahead)
	}
	if output.kind == "speaker" {
		d, err := m.Store.Device(ctx, output.id)
		if err != nil || !d.InAccount || d.Mode == store.ModeOff || d.Presence != "online" {
			return errMusicOutput
		}
		if err = m.Streams.Ready(); err != nil {
			return errors.New("音箱还没有可用的 NAS 取流地址")
		}
		// 会转 MP3 的音箱优先换成同一录音的现成 MP3，避免不必要的实时转码。
		if track.id > 0 && xiaomi.WantsMP3(d.Hardware, d.MP3, d.MP3Off) {
			if alt, ok := m.Router.Library.FindRecordingMP3(track.id, m.Router.Openable); ok && alt.ID != track.id {
				if altRoute, ok := m.Router.Next(alt.ID, ""); ok {
					track.id, route = alt.ID, altRoute
				}
			}
		}
		if a.next {
			if err := ctx.Err(); err != nil {
				return err
			}
			if track.id > 0 {
				if m.Dispatcher.QueueTrack(output.id, track.id, true) {
					return nil
				}
				return errMusicQueue
			}
			queued, err := m.Dispatcher.Want(output.id, takeover.Wish{Title: track.Title, Artist: track.Artist, Route: func(ctx context.Context) (*routing.Route, error) { return m.Dispatcher.Online(ctx, route.Online) }})
			if err == nil && !queued {
				return errMusicQueue
			}
			return err
		}
		_, err = m.Dispatcher.Push(ctx, d, route)
		return err
	}
	if m.Remote == nil {
		return errMusicOutput
	}
	p, on := m.Remote.State(output.id, false)
	if !on {
		return errMusicOutput
	}
	items := []tv.Ref{{ID: track.id, Online: route.Online, Title: track.Title, Artist: track.Artist}}
	command := tv.Command{Action: "load", Items: items}
	if a.next {
		if p.Count == 0 || p.Entry == "" {
			return errMusicQueue
		}
		command.Action, command.QueueMode, command.Revision, command.Entry = "insert", "next", p.Revision, p.Entry
	} else {
		for _, id := range takeover.Following(ctx, m.Store, m.Router.Library, listrules.Follow) {
			if id != track.id {
				command.Items = append(command.Items, tv.Ref{ID: id})
			}
		}
	}
	if err := ctx.Err(); err != nil {
		return err
	}
	_, err := m.Remote.Submit(output.id, command)
	if errors.Is(err, tv.ErrOffline) {
		return errMusicOutput
	}
	return err
}
