package routing

import (
	"context"
	"fmt"
	"strings"
	"time"

	"trackferry/internal/intent"
	"trackferry/internal/live"
	"trackferry/internal/names"
	"trackferry/internal/online"
)

const (
	// albumWait bounds looking an album up on the platforms: 洛雪 fetches as it searches.
	albumWait = 20 * time.Second
	// albumSongs is how many songs of an online album play on, in the platform's order.
	albumSongs = 12
	// albumTries is how many of them may fail to play before the album is given up.
	albumTries = 3
)

// albumOnline plays an album the library does not have from the platforms, when they are on.
// It answers whether it took one: the caller's reason is then cleared by takeOnline.
// biggestAlbum names an album of a singer the phrase did not name: "我要听林俊杰的专辑" says the
// singer, not which album, and a full album is a run of songs rather than one.
func (r *Router) biggestAlbum(ctx context.Context, artist string) string {
	if r.Online == nil || strings.TrimSpace(artist) == "" {
		return ""
	}
	c, cancel := context.WithTimeout(ctx, albumWait)
	defer cancel()
	albums := r.Online.AlbumsOf(c, artist)
	best, songs := "", 0
	for _, a := range albums {
		if a.Songs <= songs || a.Songs < 4 {
			continue
		}
		best, songs = a.Name, a.Songs
	}
	if best != "" {
		r.Log.Info("点歌　按歌手挑专辑", "歌手", artist, "专辑", best, "首数", songs)
	}
	return best
}

func (r *Router) albumOnline(ctx context.Context, rt *Route, in intent.Intent, name string) bool {
	if r.Online == nil || strings.TrimSpace(name) == "" {
		return false
	}
	start := time.Now()
	tr := live.From(ctx)
	ctx, cancel := context.WithTimeout(ctx, albumWait)
	defer cancel()
	// 先按专辑问：歌源自己有专辑对象（洛雪的专辑列表）时就问它，只有按歌名搜来的歌才退回去
	// 比对专辑名——按歌名搜"歌手 专辑名"，等于指望有首歌刚好跟专辑同名。
	songs, outs, _ := r.Online.Album(ctx, name, in.Artist)
	cands := songs
	if len(songs) == 0 {
		cands, outs = r.Online.Search(ctx, strings.TrimSpace(in.Artist+" "+name))
		songs = albumSongsOf(cands, name, in.Artist)
	}
	for _, o := range outs {
		l := Layer{Name: o.Source, State: o.State, MS: o.MS, Detail: o.Detail, Candidates: []Candidate{}}
		n := 0
		for _, c := range songs {
			if c.Source == o.Source {
				if n < 6 {
					l.Candidates = append(l.Candidates, Candidate{Title: c.Title, Artist: c.Artist, DurationMS: c.DurationMS})
				}
				n++
			}
		}
		if l.State == online.StateHit && n == 0 {
			l.State, l.Detail = online.StateMiss, "搜到的不是这张专辑里的歌"
		}
		rt.Layers = append(rt.Layers, l)
		tr.Layer(o.Source, l)
	}
	for i, c := range songs[:min(albumTries, len(songs))] {
		f, err := r.Online.Take(ctx, c.Key)
		if err != nil {
			continue
		}
		rt.takeOnline(f)
		rt.Reason = ""
		rest := append(append([]online.Candidate{}, songs[i+1:]...), songs[:i]...)
		rt.ahead = rest[:min(albumSongs-1, len(rest))]
		rt.List = "专辑“" + name + "”"
		why := fmt.Sprintf("曲库没有专辑“%s”，线上找到 %d 首，连着放", name, len(rt.ahead)+1)
		if len(rt.ahead) == 0 {
			why = "曲库没有专辑“" + name + "”，线上只找到这一首"
		}
		for j := range rt.Layers {
			if rt.Layers[j].Name == c.Source {
				rt.Layers[j].State, rt.Layers[j].Detail = online.StateHit, why
			}
		}
		rt.Because("选它", "%s", why)
		r.Log.Info("点歌　按专辑找线上", "专辑", name, "首数", len(rt.ahead)+1, "耗时", time.Since(start).Round(time.Millisecond))
		return true
	}
	switch {
	case len(songs) > 0:
		rt.Reason = "曲库没有专辑“" + name + "”，线上的歌暂时放不了"
	case len(cands) > 0:
		rt.Reason = "曲库没有专辑“" + name + "”，线上只有会员或别人的同名专辑"
	default:
		rt.Reason = "曲库和线上都没有专辑“" + name + "”"
	}
	return false
}

// albumSongsOf keeps the songs of one platform album: the same album by name, that singer,
// playable in full first, each title once.
func albumSongsOf(cands []online.Candidate, name, artist string) []online.Candidate {
	want := names.Norm(name)
	if want == "" {
		return nil
	}
	var out []online.Candidate
	seen := map[string]bool{}
	for _, c := range cands {
		if c.Restricted || c.Album == "" {
			continue
		}
		if n := names.Norm(c.Album); n != want && !strings.Contains(n, want) {
			continue
		}
		if artist != "" && !names.ArtistMatch(c.Artist, artist) {
			continue
		}
		key := names.Norm(c.Title) + "\x00" + names.Norm(c.Artist)
		if seen[key] {
			continue
		}
		seen[key] = true
		out = append(out, c)
	}
	return out
}
