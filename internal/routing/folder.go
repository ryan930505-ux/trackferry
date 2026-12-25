package routing

import (
	"context"
	"fmt"
	"slices"
	"time"

	"trackferry/internal/intent"
	"trackferry/internal/library"
	"trackferry/internal/lists"
	"trackferry/internal/online"
)

// folder plays a folder of the library with its subfolders: the one named, or the one the song
// playing lies in. Its order, progress and 按歌名 rules are the ones the page keeps for playing
// it with its subfolders, so voice and page pick up where the other left off.
func (r *Router) folder(ctx context.Context, rt *Route, in intent.Intent, song int64) {
	start := time.Now()
	l := Layer{Name: "library", State: online.StateMiss, Candidates: []Candidate{}}
	defer func() { l.MS = time.Since(start).Milliseconds(); rt.Layers = append(rt.Layers, l) }()
	if !r.Library.FoldersEnabled(ctx) {
		rt.Reason = "文件夹视图没有打开"
		return
	}
	view := r.Library.Snapshot()
	var node library.FolderNode
	if in.Title == "" {
		t, ok := r.Library.Track(song)
		if !ok {
			rt.Reason = "不知道说的是哪个文件夹"
			return
		}
		if node, ok = view.FolderOfTrack(t.ID); !ok {
			rt.Reason = "《" + t.Title + "》不在文件夹里"
			return
		}
	} else {
		found := view.FindFolders(in.Title)
		if len(found) == 0 {
			rt.Reason = "曲库里没有文件夹“" + in.Title + "”"
			return
		}
		node = found[0]
		if len(found) > 1 {
			rt.Because("同名", "%d 个文件夹叫这个名字，放层级最浅、歌最多的那个", len(found))
		}
	}
	// 说「文件夹」就是连子文件夹一起放，和网页、意图指南说的一样。列表留在服务端给音箱放，多长都行。
	const recursive = true
	key := lists.FolderPlaybackKey(node.ID, recursive)
	sortMode := "source"
	var rules lists.Listening
	if r.Lists != nil {
		rules = r.Lists.PlaylistListening(ctx, key)
		if rules.ByTitle {
			sortMode = "title"
		}
	}
	rows := make([]int64, 0, node.Count(recursive))
	var entries []lists.Entry
	for t := range view.FolderRows(node.ID, recursive, sortMode) {
		rows = append(rows, t.ID)
		if rules.Remember {
			entries = append(entries, lists.Entry{Title: t.Title, Artist: t.Artist, Album: t.Album, DurationMS: t.DurationMS, State: lists.StateLibrary, Track: &t})
		}
	}
	if len(rows) == 0 {
		rt.Reason = "文件夹“" + node.Name + "”里没有歌"
		return
	}
	rt.Ordered = rules.Ordered
	var resume *lists.Resume
	if rules.Remember && r.Lists != nil {
		rt.PlaylistID = key
		resume = r.Lists.ResumePlaylist(ctx, key, entries)
	}
	from := 0
	if resume != nil && resume.TrackID > 0 {
		if idx := slices.Index(rows, resume.TrackID); idx >= 0 {
			from = idx
		}
	}
	first := -1
	var m library.Match
	tries := len(rows)
	if rt.Ordered { // 按顺序放一次：到尾就停，不绕回第一首
		tries -= from
	}
	for step := range min(tries, 50) { // a folder gone missing should not stall the answer
		i := (from + step) % len(rows)
		if got, ok := r.Track(rows[i]); ok {
			first, m = i, got
			break
		}
	}
	if first < 0 {
		l.State, l.Detail, rt.Reason = online.StateError, "文件暂时读不到", "文件夹“"+node.Name+"”里的歌暂时读不到"
		return
	}
	rt.take(m)
	if resume != nil && resume.TrackID > 0 && rt.TrackID == resume.TrackID {
		rt.PositionMS = resume.Position
	}
	rt.List, rt.order = "文件夹“"+node.Name+"”", rows
	rt.queue = append(append([]int64{}, rows[first:]...), rows[:first]...)
	l.State, l.Detail = online.StateHit, fmt.Sprintf("%s，%d 首连着放", rt.List, len(rows))
	l.Candidates = show([]library.Match{m})
	rt.Because("选它", "%s", l.Detail)
}
