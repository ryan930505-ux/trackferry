package library

import (
	"context"
	"maps"
	"slices"
	"strconv"
	"strings"

	"trackferry/internal/store"
)

// Marks are the favourites when they are kept here rather than in 飞牛音乐: the paths of the
// songs marked. Nil leaves each song's own mark. The index shows the marks; what the database
// holds stays as it was, so turning them off again brings it back.
func (l *Library) SetMarks(paths map[string]bool) {
	l.setMarks(paths, false)
}

// SetCombinedMarks shows TrackFerry's favourites together with the linked libraries' marks.
func (l *Library) SetCombinedMarks(paths map[string]bool) {
	l.setMarks(paths, true)
}

func (l *Library) setMarks(paths map[string]bool, combined bool) {
	l.mu.Lock()
	defer l.mu.Unlock()
	l.marks = paths
	l.combinedMarks = combined
	x := *l.idx
	x.rows = slices.Clone(x.rows)
	x.stored = maps.Clone(x.stored)
	l.idx = x.mark(paths, combined)
}

// ListPath references of a different music root must never match by relative path.
func (x *index) listIndex(ref string) (int, bool) {
	scope := ""
	path := ref
	if strings.HasPrefix(path, "/") {
		// Whose folder it names is settled by comparing the whole reference below.
		var inside string
		var ok bool
		scope, inside, ok = strings.Cut(path[1:], "/")
		if !ok {
			return 0, false
		}
		path = inside
		if name, extra := x.extraName(scope); extra {
			path = name + "/" + inside
		}
	}
	i, ok := x.byPath[path]
	if !ok && len(x.cuePaths[path]) > 0 {
		want := x.listRoot
		if top, _, ok := strings.Cut(path, "/"); ok && x.extraScopes[top] != "" {
			want = x.extraScopes[top]
		}
		if scope == want {
			return x.cuePaths[path][0], true
		}
	}
	if !ok {
		return 0, false
	}
	t := x.rows[i]
	if t.ListPath() == ref {
		return i, true
	}
	for _, twin := range x.twins[t.ID] {
		if twin.ListPath() == ref {
			return i, true
		}
	}
	return 0, false
}

func (l *Library) OtherMusicRoot(ref string) bool {
	x := l.index()
	root := x.listRoot
	if strings.HasPrefix(ref, "/") {
		if scope, _, _ := strings.Cut(ref[1:], "/"); scope != "" {
			if _, extra := x.extraName(scope); extra {
				return false
			}
		}
		return root == "" || !strings.HasPrefix(ref, "/"+root+"/")
	}
	return root != "" && l.ServerOf(ref) == nil && defaultSourceOf(store.TrackRow{GUID: "remote", Path: ref}) == ""
}

func (l *Library) ByListPath(ref string) (store.TrackRow, bool) {
	x := l.index()
	i, ok := x.listIndex(ref)
	if !ok {
		return store.TrackRow{}, false
	}
	return x.rows[i], true
}

// Mark marks one song of the library, or takes the mark off, while the marks are in use.
func (l *Library) Mark(path string, on bool) {
	if id, changed := l.mark(path, on); changed {
		l.noteMark(id)
	}
}

// noteMark tells the clients' sync that a song's heart changed: an online favourite that
// is a song of the library lights it too, and only this says so.
func (l *Library) noteMark(id int64) {
	if l.st == nil {
		return
	}
	version, err := l.st.RecordLibraryChange(context.Background(), store.EntityTrack, strconv.FormatInt(id, 10), store.ChangeUpsert)
	if err == nil {
		l.PublishFavorite(version)
	}
}

func (l *Library) mark(path string, on bool) (int64, bool) {
	l.mu.Lock()
	defer l.mu.Unlock()
	if l.marks == nil {
		return 0, false
	}
	l.marks = maps.Clone(l.marks)
	if on {
		l.marks[path] = true
	} else {
		delete(l.marks, path)
	}
	x := *l.idx
	i, ok := x.listIndex(path)
	if !ok {
		return 0, false
	}
	was := x.rows[i].Favorite
	x.rows = slices.Clone(x.rows)
	x.stored = maps.Clone(x.stored)
	x.markRow(i, x.marked(i, l.marks) || l.combinedMarks && x.originalMark(i, true))
	l.idx = &x
	return x.rows[i].ID, x.rows[i].Favorite != was
}

// mark shows marks on the index's rows; with nil, the rows as saved come back.
func (x *index) mark(paths map[string]bool, combined bool) *index {
	for i := range x.rows {
		on := x.marked(i, paths)
		if paths == nil || combined {
			on = on || x.originalMark(i, combined)
		}
		x.markRow(i, on)
	}
	return x
}

func (x *index) originalMark(i int, remoteOnly bool) bool {
	row := x.rows[i]
	if original, ok := x.stored[i]; ok {
		row = original
	}
	if row.Favorite && (!remoteOnly || row.GUID != "") {
		return true
	}
	for _, twin := range x.twins[row.ID] {
		if twin.Favorite && (!remoteOnly || twin.GUID != "") {
			return true
		}
	}
	return false
}

func (x *index) marked(i int, paths map[string]bool) bool {
	row := x.rows[i]
	if paths[row.ListPath()] {
		return true
	}
	for _, twin := range x.twins[row.ID] {
		if paths[twin.ListPath()] {
			return true
		}
	}
	return false
}

func (x *index) markRow(i int, on bool) {
	if x.rows[i].Favorite == on {
		return
	}
	if _, ok := x.stored[i]; !ok {
		if x.stored == nil {
			x.stored = map[int]store.TrackRow{}
		}
		x.stored[i] = x.rows[i] // a scan compares with what is saved, not with the marks
	}
	x.rows[i].Favorite = on
}
