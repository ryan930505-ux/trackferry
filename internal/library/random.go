package library

import (
	"context"
	"maps"
	"slices"
	"strings"
)

// ScopedFolderID isolates local rules. The public ID stays compatible with
// existing clients and with the offline folder tree.
func ScopedFolderID(id, root string) string {
	if root != "" && (strings.HasPrefix(id, "fld:files:") || id == FolderRootAll) {
		return id + "@" + root
	}
	return id
}

// scopedFolder is the key the rules of a folder are kept under. Those of an extra folder name
// that folder and the place inside it, not the name it shows under: a folder of the same name
// elsewhere does not inherit them, and they hold when it comes back under another name.
func (x *index) scopedFolder(id string) string {
	if n := x.folderTree().nodes[id]; n != nil && n.node.Source == SourceFiles {
		name, inside, _ := strings.Cut(n.node.RelPath, "/")
		if scope := x.extraScopes[name]; scope != "" {
			return ScopedFolderID(FolderID(SourceFiles, inside), scope)
		}
	}
	return ScopedFolderID(id, x.listRoot)
}

// extraName is the name the extra folder of a scope shows under now.
func (x *index) extraName(scope string) (string, bool) {
	for name, s := range x.extraScopes {
		if s == scope {
			return name, true
		}
	}
	return "", false
}

func (x *index) activeFolder(stored string) (string, bool) {
	id, scope, _ := strings.Cut(stored, "@")
	name, extra := x.extraName(scope)
	if !extra {
		return id, x.scopedFolder(id) == stored
	}
	for current, n := range x.folderTree().nodes {
		if n.node.Source == SourceFiles && (n.node.RelPath == name || strings.HasPrefix(n.node.RelPath, name+"/")) && x.scopedFolder(current) == stored {
			return current, true
		}
	}
	return stored, true // no songs in it now; never the music folder's of the same place
}

// ScopeFolder is the key the rules of a folder are kept under.
func (l *Library) ScopeFolder(id string) string { return l.index().scopedFolder(id) }

// ActiveFolder gives the folder a kept rule is for, and whether that folder is in use now.
func (l *Library) ActiveFolder(stored string) (string, bool) { return l.index().activeFolder(stored) }

// RandomRevision changes whenever the songs taken out of random play may have changed.
func (l *Library) RandomRevision() uint64 {
	l.mu.RLock()
	defer l.mu.RUnlock()
	return l.randomRevision
}

// SetRandomRules is called again every hour, mostly with the same rules: those change nothing.
func (l *Library) SetRandomRules(paths map[string]bool, folders map[string][]string) {
	l.mu.Lock()
	defer l.mu.Unlock()
	if maps.Equal(paths, l.randomExcluded) && maps.EqualFunc(folders, l.randomExcludedFolders, slices.Equal) {
		return
	}
	l.randomExcluded, l.randomExcludedFolders = paths, folders
	l.randomRevision++
	l.randomCache.index = nil
}
func (l *Library) SetRandomExcluded(paths map[string]bool) {
	l.mu.Lock()
	defer l.mu.Unlock()
	l.randomExcluded = maps.Clone(paths)
	l.randomRevision++
	l.randomCache.index = nil
}
func (l *Library) SetRandomExcludedFolders(ids map[string]bool) {
	l.mu.Lock()
	defer l.mu.Unlock()
	l.randomExcludedFolders = make(map[string][]string, len(ids))
	for id, on := range ids {
		if on {
			l.randomExcludedFolders[l.idx.scopedFolder(id)] = nil
		}
	}
	l.randomRevision++
	l.randomCache.index = nil
}

func (l *Library) randomBlocked(x *index) map[int]bool {
	l.mu.RLock()
	rev := l.randomRevision
	if l.randomCache.index == x && l.randomCache.revision == rev {
		out := l.randomCache.blocked
		l.mu.RUnlock()
		return out
	}
	paths, folders := l.randomExcluded, l.randomExcludedFolders
	l.mu.RUnlock()
	out := make(map[int]bool, len(paths))
	block := func(path string) {
		if i, ok := x.listIndex(path); ok {
			out[i] = true
		}
	}
	for p := range paths {
		block(p)
	}
	for key, refs := range folders {
		id, active := x.activeFolder(key)
		if !active {
			continue
		}
		if ft := x.folderTree(); ft.nodes[id] != nil {
			for _, idx := range ft.subtree(ft.nodes[id]) {
				out[idx] = true
			}
		} else {
			for _, p := range refs {
				block(p)
			}
		}
	}
	l.mu.Lock()
	if l.idx == x && l.randomRevision == rev {
		l.randomCache.index, l.randomCache.revision, l.randomCache.blocked = x, rev, out
	}
	l.mu.Unlock()
	return out
}

// RandomExcluded reports whether a song was taken out of what plays at random.
func (l *Library) RandomExcluded(id int64) bool {
	x := l.index()
	i, ok := x.byID[id]
	return ok && l.randomBlocked(x)[i]
}

func (l *Library) randomMusic(x *index) []int {
	blocked := l.randomBlocked(x)
	order := l.Sources(context.Background()).Order
	rank := rankOf(order)
	for _, source := range order {
		if server := l.ServerKind(source); server != nil && !server.Ready() {
			rank[source] = len(order) + 1
		}
	}
	best := len(rank) + 1
	var all []int
	for i, t := range x.rows {
		if blocked[i] {
			continue
		}
		source := l.sourceOf(t)
		sourceRank, known := rank[source]
		if !known {
			sourceRank = len(rank)
		}
		if sourceRank < best {
			all, best = all[:0], sourceRank
		}
		if sourceRank == best {
			all = append(all, i)
		}
	}
	return all
}
