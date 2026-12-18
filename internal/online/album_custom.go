package online

// 专辑按名整取 / 歌手专辑列表（旧定制「专辑补全」D 组）。
//
// v1.26 上游没有 Album 类型与 AlbumSource 能力接口，这里以独立文件接入，
// 尽量不改动上游 online.go：专辑曲目复用上游 (*Service).offer 进入候选缓存
// （v1.26 的 offer 还会异步写入 Remember 持久化，等价旧版 remember）。

import (
	"context"
	"slices"
	"strings"
	"time"

	"trackferry/internal/names"
)

// Album is one album as a platform lists it: a source may know the whole tracklist
// before anyone plays.
type Album struct {
	Source   string
	ID       string
	Name     string
	Artist   string
	Songs    int // how many songs the platform says it has
	Cover    string
	Platform string // the source's own platform badge (e.g. kw, tx…), when applicable
}

// AlbumSource is a platform that can find an album by name and list its songs in order.
type AlbumSource interface {
	SearchAlbums(ctx context.Context, query string) ([]Album, error)
	AlbumSongs(ctx context.Context, a Album) ([]Candidate, error)
}

// ArtistAlbumsSource is a platform that can list a singer's albums: “我要听林俊杰的专辑”
// names the singer, not which album, and one of them plays whole.
type ArtistAlbumsSource interface {
	ArtistAlbums(ctx context.Context, artist string) ([]Album, error)
}

// albumWait bounds looking an album up: some sources fetch the tracklist as they search.
const albumWait = 20 * time.Second

// Album finds an album by name on the platforms and returns its songs in the platform's order.
// It answers false when nobody has the album, so the caller can fall back to a search.
func (s *Service) Album(ctx context.Context, name, artist string) ([]Candidate, []Outcome, bool) {
	name, artist = strings.TrimSpace(name), strings.TrimSpace(artist)
	if name == "" {
		return nil, nil, false
	}
	srcs := s.all()
	outs := make([]Outcome, 0, len(srcs))
	query := strings.TrimSpace(artist + " " + name)
	for _, e := range srcs {
		as, ok := e.src.(AlbumSource)
		if !ok {
			continue
		}
		s.mu.Lock()
		on, open := e.enabled, time.Now().Before(e.open)
		s.mu.Unlock()
		if !on {
			outs = append(outs, Outcome{Source: e.src.Name(), State: StateDisabled, Candidates: []Candidate{}})
			continue
		}
		if open {
			outs = append(outs, Outcome{Source: e.src.Name(), State: StateOpen, Detail: "连续失败，暂停询问一会儿", Candidates: []Candidate{}})
			continue
		}
		start := time.Now()
		c, cancel := context.WithTimeout(ctx, albumWait)
		a, err := pickAlbum(c, as, query, name, artist)
		var songs []Candidate
		if err == nil && a != nil {
			songs, err = as.AlbumSongs(c, *a)
		}
		cancel()
		o := Outcome{Source: e.src.Name(), MS: time.Since(start).Milliseconds(), Candidates: []Candidate{}}
		switch {
		case err != nil:
			o.State, o.Detail = StateError, describe(err)
		case a == nil:
			o.State = StateMiss
		case len(songs) == 0:
			o.State, o.Detail = StateMiss, "专辑里没有能放的歌"
		default:
			o.State, o.Found = StateHit, len(songs)
			o.Candidates = slices.Clone(songs[:min(shownPerSource, len(songs))])
			outs = append(outs, o)
			s.offer(songs)
			return songs, outs, true
		}
		outs = append(outs, o)
	}
	return nil, outs, false
}

// pickAlbum keeps the album asked for: the same name, by that singer when one was named.
func pickAlbum(ctx context.Context, as AlbumSource, query, name, artist string) (*Album, error) {
	albums, err := as.SearchAlbums(ctx, query)
	if err != nil {
		return nil, err
	}
	want := names.Norm(name)
	for i := range albums {
		a := albums[i]
		an := names.Norm(a.Name)
		if an == "" || an != want && !strings.Contains(an, want) && !strings.Contains(want, an) {
			continue
		}
		if artist != "" && a.Artist != "" && !names.ArtistMatch(a.Artist, artist) {
			continue
		}
		return &a, nil
	}
	return nil, nil
}

// AlbumsOf lists a singer's albums, the fullest first: asked for “林俊杰的专辑” without a name,
// the one with most songs is the one to play.
func (s *Service) AlbumsOf(ctx context.Context, artist string) []Album {
	artist = strings.TrimSpace(artist)
	if artist == "" {
		return nil
	}
	var out []Album
	for _, e := range s.all() {
		as, ok := e.src.(ArtistAlbumsSource)
		if !ok {
			continue
		}
		s.mu.Lock()
		on, open := e.enabled, time.Now().Before(e.open)
		s.mu.Unlock()
		if !on || open {
			continue
		}
		c, cancel := context.WithTimeout(ctx, albumWait)
		albums, err := as.ArtistAlbums(c, artist)
		cancel()
		if err != nil {
			continue
		}
		out = append(out, albums...)
	}
	slices.SortStableFunc(out, func(a, b Album) int { return b.Songs - a.Songs })
	return out
}
