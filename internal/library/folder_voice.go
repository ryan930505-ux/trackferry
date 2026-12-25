package library

import (
	"path"
	"slices"
	"strings"
	"unicode"
)

// FindFolders finds folders by what was said, for 「播放 XX 文件夹」. Names equal to it come
// first, then names containing it; among those, the shallower folder, then the larger one.
// Empty folders and the source roots are left out: a root is not what anyone calls by name.
func (v SyncSnapshot) FindFolders(name string) []FolderNode {
	want := folderSpoken(name)
	if want == "" {
		return nil
	}
	ft := v.x.folderTree()
	if !ft.available {
		return nil
	}
	type hit struct {
		node  FolderNode
		exact bool
		depth int
	}
	var hits []hit
	for _, id := range ft.order {
		n := ft.nodes[id].node
		if n.TotalTracks == 0 || n.RelPath == "" {
			continue
		}
		got := folderSpoken(n.Name)
		exact := got == want
		if !exact && !strings.Contains(got, want) {
			continue
		}
		hits = append(hits, hit{n, exact, strings.Count(n.RelPath, "/")})
	}
	slices.SortStableFunc(hits, func(a, b hit) int {
		switch {
		case a.exact != b.exact:
			if a.exact {
				return -1
			}
			return 1
		case a.depth != b.depth:
			return a.depth - b.depth
		}
		return b.node.TotalTracks - a.node.TotalTracks
	})
	out := make([]FolderNode, len(hits))
	for i, h := range hits {
		out[i] = h.node
	}
	return out
}

// FolderOfTrack is the folder a song lies directly in, for 「播放这个文件夹」.
func (v SyncSnapshot) FolderOfTrack(trackID int64) (FolderNode, bool) {
	ref, _, ok := v.TrackFolderInfo(trackID)
	if !ok {
		return FolderNode{}, false
	}
	dir := path.Dir(ref.FolderRel)
	if dir == "." || dir == "/" {
		dir = ""
	}
	return v.FolderNode(FolderID(ref.SourceKind, dir))
}

// folderSpoken compares a folder name with speech: no case, spaces or punctuation.
func folderSpoken(s string) string {
	return strings.Map(func(r rune) rune {
		if unicode.IsSpace(r) || unicode.IsPunct(r) || unicode.IsSymbol(r) {
			return -1
		}
		return unicode.ToLower(r)
	}, s)
}
