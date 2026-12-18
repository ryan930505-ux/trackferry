package routing

import (
	"context"
	"fmt"
	"strings"

	"trackferry/internal/intent"
	"trackferry/internal/names"
)

// albumWords are the ways people point at an album without naming it: 「最后一张」「最新那张」.
var albumWords = []string{"最后一张", "最新一张", "上一张", "下一张", "第一张", "首张", "新专辑", "最新专辑", "那张", "这张", "同名的"}

// vagueAlbum reports whether an album is asked for by something other than its name.
func vagueAlbum(t string) bool {
	t = names.Norm(t)
	if t == "" {
		return true
	}
	for _, w := range albumWords {
		if strings.Contains(t, w) {
			return true
		}
	}
	return false
}

// artistOf splits 「林俊杰最后一张」 into the singer the library knows and the rest, since the
// rules leave a phrase with no 的 in it whole.
func (r *Router) artistOf(title string) (string, string) {
	rs := []rune(strings.TrimSpace(title))
	for n := len(rs) - 1; n >= 2; n-- {
		a := strings.TrimSpace(string(rs[:n]))
		if a == "" || len(r.Library.ArtistIDs(a)) == 0 {
			continue
		}
		rest := strings.TrimSpace(string(rs[n:]))
		if rest != "" {
			return a, rest
		}
	}
	return "", title
}

// firstAlbum is what 洛雪 lists first for a singer: the newest it has, when the model could not
// name the album asked for.
func (r *Router) firstAlbum(ctx context.Context, artist string) string {
	if r.Online == nil || strings.TrimSpace(artist) == "" {
		return ""
	}
	c, cancel := context.WithTimeout(ctx, albumWait)
	defer cancel()
	for _, a := range r.Online.AlbumsOf(c, artist) {
		if strings.TrimSpace(a.Name) != "" {
			return a.Name
		}
	}
	return ""
}

// nameAlbum turns 「林俊杰最后一张」 into an album the platforms can be asked for: the model names
// it, and when it cannot, 洛雪's own album list decides.
func (r *Router) nameAlbum(ctx context.Context, rt *Route, in intent.Intent) intent.Intent {
	if in.Artist == "" {
		if a, rest := r.artistOf(in.Title); a != "" {
			in.Artist, in.Title = a, rest
		}
	}
	if !vagueAlbum(in.Title) {
		return in
	}
	name, artist, took, said := r.albumName(ctx, in)
	if said != "" && names.Norm(name) != names.Norm(in.Title) {
		if artist != "" {
			in.Artist = artist
		}
		in.Title = name
		in.Kind, in.Control = intent.KindList, intent.ListAlbum
		rt.byModel(fmt.Sprintf("问了 %s，它说这是专辑《%s》·%s", took, name, in.Artist))
		return in
	}
	if in.Artist != "" {
		if a := r.firstAlbum(ctx, in.Artist); a != "" {
			in.Title = a
			in.Kind, in.Control = intent.KindList, intent.ListAlbum
			rt.byModel(fmt.Sprintf("问了 %s，它没说出哪张；照洛雪列的%s专辑《%s》放", took, in.Artist, a))
			return in
		}
	}
	rt.byModel(fmt.Sprintf("问了 %s，它没说出是哪张专辑", took))
	return in
}
