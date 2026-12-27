package library

import (
	"cmp"
	"context"
	"crypto/sha1"
	"encoding/hex"
	"io/fs"
	"iter"
	"slices"
	"strings"
	"sync"

	"golang.org/x/text/collate"
	"golang.org/x/text/language"

	"trackferry/internal/store"
)

// SettingFoldersEnabled 控制全局是否展示文件夹视图（默认开启，仅 "0" 关闭）。
const SettingFoldersEnabled = "library.folders_enabled"

// FolderRootAll 是启用多个曲库来源时的虚拟总根标识。
const FolderRootAll = "fld:all"

// FolderSourceInfo 描述文件夹树中的一个曲库来源。
type FolderSourceInfo struct {
	Kind string
	Name string
}

// FolderNode 是目录树中的一个节点摘要。
type FolderNode struct {
	ID            string   `json:"id"`
	ParentID      string   `json:"parent_id,omitempty"`
	Name          string   `json:"name"`
	Source        string   `json:"source,omitempty"`
	SourceName    string   `json:"source_name,omitempty"`
	RelPath       string   `json:"rel_path,omitempty"`
	Cover         string   `json:"cover,omitempty"`
	PreviewCovers []string `json:"preview_covers,omitempty"`
	DirectTracks  int      `json:"direct_tracks"`
	TotalTracks   int      `json:"total_tracks"`
	ChildCount    int      `json:"child_count"`
	AddedMS       int64    `json:"added_ms,omitempty"`
}

// FolderTreeView 是完整轻量目录树视图，供双栏左侧树和离线初始化使用。
type FolderTreeView struct {
	Available      bool         `json:"available"`
	RootID         string       `json:"root_id,omitempty"`
	MultiSource    bool         `json:"multi_source,omitempty"`
	Nodes          []FolderNode `json:"nodes"`
	MissingSources []string     `json:"missing_sources,omitempty"`
}

// FolderBreadcrumb 是面包屑导航中的一级目录。
type FolderBreadcrumb struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

// FolderDetail 是单个文件夹的完整展示内容。
type FolderDetail struct {
	Folder      FolderNode         `json:"folder"`
	Breadcrumbs []FolderBreadcrumb `json:"breadcrumbs"`
	Children    []FolderNode       `json:"children"`
	Tracks      []store.TrackRow   `json:"tracks"`
}

// TrackFolderRef 是面向原生客户端的脱敏逻辑路径信息（不含宿主机绝对路径）。
type TrackFolderRef struct {
	SourceKind string `json:"source_kind"`
	FolderRel  string `json:"folder_rel"`
}

type folderEntry struct {
	rowIdx   int
	fileName string
}

type folderNodeData struct {
	node     FolderNode
	children []string // 已按中文自然序排好的子目录 ID
	direct   []folderEntry
	rowSet   map[int]bool
	lo, hi   int // 整棵子树的曲目在 folderTree.flat 里的区间，用于子树随机排除
}

type folderTree struct {
	available      bool
	rootID         string
	multiSource    bool
	missingSources []string
	nodes          map[string]*folderNodeData
	order          []string // 前序遍历顺序，便于返回紧凑树数组
	flat           []int    // 按前序接起来的各目录直属曲目 rowIdx；同一首歌在几个目录里就出现几次
}

// subtree 是目录及其全部子目录的曲目 rowIdx，可能有重复。
func (t *folderTree) subtree(n *folderNodeData) []int { return t.flat[n.lo:n.hi] }

// FolderID 计算稳定的目录标识；Go 后端与 Rust tf-core 必须保持逐字节一致。
func FolderID(source, relDir string) string {
	if source == "" && relDir == "" {
		return FolderRootAll
	}
	if relDir == "" {
		return "fld:" + source + ":root"
	}
	sum := sha1.Sum([]byte(source + "\x00" + relDir))
	return "fld:" + source + ":" + hex.EncodeToString(sum[:6])
}

func isASCIIAlpha(b byte) bool {
	return (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z')
}

// cleanFolderFilePath 清洗不同平台与曲库服务器上报的路径，拆分为目录段与文件名。
func cleanFolderFilePath(raw string) (dirs []string, fileName string, ok bool) {
	s := raw
	if strings.TrimSpace(s) == "" {
		return nil, "", false
	}
	s = strings.ReplaceAll(s, "\\", "/")
	if len(s) >= 2 && isASCIIAlpha(s[0]) && s[1] == ':' {
		s = s[2:]
	}
	var segs []string
	for part := range strings.SplitSeq(s, "/") {
		if part == "" || part == "." {
			continue
		}
		if strings.TrimSpace(part) == ".." {
			return nil, "", false
		}
		segs = append(segs, part)
	}
	if len(segs) == 0 {
		return nil, "", false
	}
	return segs[:len(segs)-1], segs[len(segs)-1], true
}

func defaultSourceName(kind string) string {
	switch kind {
	case SourceFiles:
		return "音乐文件夹"
	case KindFeiniu:
		return "飞牛音乐"
	case KindNavidrome:
		return "Navidrome"
	case KindJellyfin:
		return "Jellyfin"
	case KindEmby:
		return "Emby"
	default:
		return kind
	}
}

func defaultSourceOf(t store.TrackRow) string {
	if !t.Remote() {
		return SourceFiles
	}
	switch {
	case strings.HasPrefix(t.Path, RemotePrefix):
		return KindFeiniu
	case strings.HasPrefix(t.Path, "nd:"):
		return KindNavidrome
	case strings.HasPrefix(t.Path, "jf:"):
		return KindJellyfin
	case strings.HasPrefix(t.Path, "em:"):
		return KindEmby
	default:
		return ""
	}
}

func folderTreeFor(x *index, sources []FolderSourceInfo, sourceOf func(store.TrackRow) string) func() *folderTree {
	if sourceOf == nil {
		sourceOf = defaultSourceOf
	}
	return sync.OnceValue(func() *folderTree {
		return buildFolderTree(x, sources, sourceOf)
	})
}

func buildFolderTree(x *index, configured []FolderSourceInfo, sourceOf func(store.TrackRow) string) *folderTree {
	tree := &folderTree{
		nodes: map[string]*folderNodeData{},
	}
	if len(x.rows) == 0 {
		return tree
	}

	type rawCopy struct {
		rowIdx   int
		dirs     []string
		fileName string
	}

	// 收集各来源下的全部曲目副本（包含孪生副本，保证每个来源的文件树完整不残缺）。
	sourceNames := map[string]string{}
	var sourceOrder []string
	seenOrder := map[string]bool{}
	for _, s := range configured {
		if s.Kind == "" || seenOrder[s.Kind] {
			continue
		}
		seenOrder[s.Kind] = true
		sourceOrder = append(sourceOrder, s.Kind)
		if s.Name != "" {
			sourceNames[s.Kind] = s.Name
		} else {
			sourceNames[s.Kind] = defaultSourceName(s.Kind)
		}
	}

	bySource := map[string][]rawCopy{}
	sourceHasAny := map[string]bool{}
	addCopy := func(rowIdx int, t store.TrackRow) {
		src := sourceOf(t)
		if src == "" {
			return
		}
		sourceHasAny[src] = true
		if !seenOrder[src] {
			seenOrder[src] = true
			sourceOrder = append(sourceOrder, src)
			sourceNames[src] = defaultSourceName(src)
		}
		rawPath := displayPath(t)
		if t.Remote() {
			rawPath = x.folderPath(t)
		}
		dirs, fileName, ok := cleanFolderFilePath(rawPath)
		if !ok {
			return
		}
		bySource[src] = append(bySource[src], rawCopy{
			rowIdx:   rowIdx,
			dirs:     dirs,
			fileName: fileName,
		})
	}

	for i, row := range x.rows {
		addCopy(i, row)
		for _, twin := range x.twins[row.ID] {
			addCopy(i, twin)
		}
	}

	var activeSources []string
	for _, src := range sourceOrder {
		if len(bySource[src]) > 0 {
			activeSources = append(activeSources, src)
		} else if sourceHasAny[src] {
			tree.missingSources = append(tree.missingSources, sourceNames[src])
		}
	}
	if len(activeSources) == 0 {
		return tree
	}

	tree.available = true
	tree.multiSource = len(activeSources) > 1
	if tree.multiSource {
		tree.rootID = FolderRootAll
		tree.nodes[FolderRootAll] = &folderNodeData{
			node: FolderNode{
				ID:   FolderRootAll,
				Name: "全部曲库",
			},
			rowSet: map[int]bool{},
		}
	} else {
		tree.rootID = FolderID(activeSources[0], "")
	}

	ensureNode := func(id, parentID, name, src, srcName, relPath string) *folderNodeData {
		if n, ok := tree.nodes[id]; ok {
			return n
		}
		n := &folderNodeData{
			node: FolderNode{
				ID:         id,
				ParentID:   parentID,
				Name:       name,
				Source:     src,
				SourceName: srcName,
				RelPath:    relPath,
			},
			rowSet: map[int]bool{},
		}
		tree.nodes[id] = n
		if parentID != "" {
			if p, ok := tree.nodes[parentID]; ok {
				p.children = append(p.children, id)
			}
		}
		return n
	}

	// 按来源的稳定逻辑路径建树。
	for _, src := range activeSources {
		items := bySource[src]
		srcName := sourceNames[src]
		parentOfRoot := ""
		if tree.multiSource {
			parentOfRoot = FolderRootAll
		}
		rootID := FolderID(src, "")
		ensureNode(rootID, parentOfRoot, srcName, src, srcName, "")

		for _, item := range items {
			relDirs := item.dirs
			curID := rootID
			var built []string
			for _, seg := range relDirs {
				built = append(built, seg)
				relPath := strings.Join(built, "/")
				nextID := FolderID(src, relPath)
				ensureNode(nextID, curID, seg, src, srcName, relPath)
				curID = nextID
			}
			folder := tree.nodes[curID]
			if !folder.rowSet[item.rowIdx] {
				folder.rowSet[item.rowIdx] = true
				folder.direct = append(folder.direct, folderEntry{
					rowIdx:   item.rowIdx,
					fileName: item.fileName,
				})
			}
		}
	}

	order := collate.New(language.Chinese, collate.IgnoreCase, collate.Numeric)
	byName := func(a, b string) int {
		if r := order.CompareString(a, b); r != 0 {
			return r
		}
		return strings.Compare(a, b)
	}

	// 排序子节点、排序目录内默认曲目顺序，并自底向上汇总最近时间与封面。
	// 子树曲目不再逐层合并集合（那是 曲目数×深度）：前序遍历时把每个目录的直属曲目接到
	// tree.flat 上，目录记下自己在 flat 里的起止 [lo, hi)，子树就是这一段。
	depth := map[*folderNodeData]int{}
	var finalize func(id string, d int)
	finalize = func(id string, d int) {
		n := tree.nodes[id]
		depth[n] = d
		tree.order = append(tree.order, id)
		if id != FolderRootAll {
			slices.SortFunc(n.children, func(a, b string) int {
				na, nb := tree.nodes[a].node, tree.nodes[b].node
				return cmp.Or(byName(na.Name, nb.Name), cmp.Compare(na.ID, nb.ID))
			})
		}
		sortFolderEntries(x, n.direct, "source", order)

		n.lo = len(tree.flat)
		var cover string
		var previews []string
		seenCover := map[string]bool{}
		addPreview := func(c string) {
			if c == "" || seenCover[c] || len(previews) >= 4 {
				return
			}
			seenCover[c] = true
			previews = append(previews, c)
		}

		var addedMS int64
		for _, e := range n.direct {
			tree.flat = append(tree.flat, e.rowIdx)
			t := x.rows[e.rowIdx]
			if t.AddedMS > addedMS {
				addedMS = t.AddedMS
			}
			if cover == "" && t.Cover != "" {
				cover = t.Cover
			}
			addPreview(t.Cover)
		}

		for _, cid := range n.children {
			finalize(cid, d+1)
			cn := tree.nodes[cid].node
			if cn.AddedMS > addedMS {
				addedMS = cn.AddedMS
			}
			if cover == "" && cn.Cover != "" {
				cover = cn.Cover
			}
			if cn.Cover != "" {
				addPreview(cn.Cover)
			}
			for _, pc := range cn.PreviewCovers {
				addPreview(pc)
			}
		}
		n.hi = len(tree.flat)

		n.rowSet = nil
		n.node.DirectTracks = len(n.direct)
		n.node.ChildCount = len(n.children)
		n.node.AddedMS = addedMS
		n.node.Cover = cover
		if len(previews) > 0 {
			n.node.PreviewCovers = previews
		}
	}
	finalize(tree.rootID, 0)

	// 同一首歌可能落在几个目录里（多个来源各有一份）。子树里不重复计数：按前序看这首歌
	// 相邻的两次出现，在两处的最近公共祖先上减一，子树求和就正好每首算一次。
	at := make([]*folderNodeData, len(x.rows))
	extra := map[*folderNodeData]int{}
	lca := func(a, b *folderNodeData) *folderNodeData {
		for depth[a] > depth[b] {
			a = tree.nodes[a.node.ParentID]
		}
		for depth[b] > depth[a] {
			b = tree.nodes[b.node.ParentID]
		}
		for a != b {
			a, b = tree.nodes[a.node.ParentID], tree.nodes[b.node.ParentID]
		}
		return a
	}
	for _, id := range tree.order {
		n := tree.nodes[id]
		for _, e := range n.direct {
			if prev := at[e.rowIdx]; prev != nil {
				extra[lca(prev, n)]++
			}
			at[e.rowIdx] = n
		}
	}
	for i := len(tree.order) - 1; i >= 0; i-- { // 倒着走前序：子目录先于父目录
		n := tree.nodes[tree.order[i]]
		total := len(n.direct) - extra[n]
		for _, cid := range n.children {
			total += tree.nodes[cid].node.TotalTracks
		}
		n.node.TotalTracks = total
	}
	return tree
}

func sortFolderEntries(x *index, entries []folderEntry, mode string, order *collate.Collator) {
	if len(entries) <= 1 {
		return
	}
	if order == nil {
		order = collate.New(language.Chinese, collate.IgnoreCase, collate.Numeric)
	}
	byStr := func(a, b string) int {
		if r := order.CompareString(a, b); r != 0 {
			return r
		}
		return strings.Compare(a, b)
	}
	switch mode {
	case "title":
		slices.SortStableFunc(entries, func(a, b folderEntry) int {
			ta, tb := x.rows[a.rowIdx], x.rows[b.rowIdx]
			return cmp.Or(byStr(ta.Title, tb.Title), byStr(a.fileName, b.fileName), cmp.Compare(ta.ID, tb.ID))
		})
	case "added":
		slices.SortStableFunc(entries, func(a, b folderEntry) int {
			ta, tb := x.rows[a.rowIdx], x.rows[b.rowIdx]
			return cmp.Or(cmp.Compare(tb.AddedMS, ta.AddedMS), cmp.Compare(tb.ID, ta.ID))
		})
	default:
		// 默认按目录原序：若全部带曲序且属同一专辑，则按盘号+曲序，否则按原始文件名自然排序。
		sameAlbum := true
		albumID := ""
		for _, e := range entries {
			t := x.rows[e.rowIdx]
			if t.TrackNo <= 0 || t.AlbumID == "" {
				sameAlbum = false
				break
			}
			if albumID == "" {
				albumID = t.AlbumID
			} else if albumID != t.AlbumID {
				sameAlbum = false
				break
			}
		}
		if sameAlbum && albumID != "" {
			slices.SortStableFunc(entries, func(a, b folderEntry) int {
				ta, tb := x.rows[a.rowIdx], x.rows[b.rowIdx]
				return cmp.Or(cmp.Compare(ta.DiscNo, tb.DiscNo), cmp.Compare(ta.TrackNo, tb.TrackNo), byStr(a.fileName, b.fileName), cmp.Compare(ta.ID, tb.ID))
			})
			return
		}
		slices.SortStableFunc(entries, func(a, b folderEntry) int {
			ta, tb := x.rows[a.rowIdx], x.rows[b.rowIdx]
			return cmp.Or(byStr(a.fileName, b.fileName), byStr(ta.Title, tb.Title), cmp.Compare(ta.ID, tb.ID))
		})
	}
}

// FoldersEnabled 返回全局是否开启文件夹视图（默认开启）。
func (l *Library) FoldersEnabled(ctx context.Context) bool {
	if l.st == nil {
		return true
	}
	v, _ := l.st.Setting(ctx, SettingFoldersEnabled)
	return strings.TrimSpace(v) != "0"
}

// SetFoldersEnabled 设置全局文件夹视图开关。
func (l *Library) SetFoldersEnabled(ctx context.Context, on bool) error {
	v := "0"
	if on {
		v = "1"
	}
	return l.st.SetSetting(ctx, SettingFoldersEnabled, v)
}

func (x *index) folderTree() *folderTree {
	if x.folders == nil {
		return &folderTree{nodes: map[string]*folderNodeData{}}
	}
	return x.folders()
}

// FoldersAvailable 报告当前曲库是否存在可用于构建目录树的路径数据。
func (l *Library) FoldersAvailable() bool {
	return l.index().foldersAvailable
}

// MissingFolderSources is computed during index publication, without expanding the tree.
func (l *Library) MissingFolderSources() []string {
	return slices.Clone(l.index().missingFolderSources)
}

// FolderTree 返回完整轻量目录树（前序排列）。
func (l *Library) FolderTree() FolderTreeView {
	ft := l.index().folderTree()
	out := FolderTreeView{
		Available:      ft.available,
		RootID:         ft.rootID,
		MultiSource:    ft.multiSource,
		Nodes:          make([]FolderNode, 0, len(ft.order)),
		MissingSources: slices.Clone(ft.missingSources),
	}
	for _, id := range ft.order {
		node := ft.nodes[id].node
		// 封面仅随目录详情返回。
		node.Cover = ""
		node.PreviewCovers = nil
		out.Nodes = append(out.Nodes, node)
	}
	return out
}

// FolderAncestors 返回从根节点到指定目录（含自身）的祖先链路。
func (l *Library) FolderAncestors(id string) []FolderBreadcrumb {
	return l.index().folderTree().ancestors(id)
}
func (ft *folderTree) ancestors(id string) []FolderBreadcrumb {
	if !ft.available {
		return nil
	}
	if id == "" {
		id = ft.rootID
	}
	if _, ok := ft.nodes[id]; !ok {
		return nil
	}
	var chain []FolderBreadcrumb
	for cur := id; cur != ""; {
		n, ok := ft.nodes[cur]
		if !ok {
			break
		}
		chain = append(chain, FolderBreadcrumb{ID: n.node.ID, Name: n.node.Name})
		cur = n.node.ParentID
	}
	slices.Reverse(chain)
	return chain
}

// Folder 返回指定目录的详情（id 为空时返回根目录）。
func (l *Library) Folder(id, childSort, trackSort string) (FolderDetail, bool) {
	return l.Snapshot().Folder(id, childSort, trackSort)
}

func (v SyncSnapshot) FolderNode(id string) (FolderNode, bool) {
	ft := v.x.folderTree()
	if id == "" {
		id = ft.rootID
	}
	if n := ft.nodes[id]; n != nil {
		return n.node, true
	}
	return FolderNode{}, false
}

func (v SyncSnapshot) Folder(id, childSort, trackSort string) (FolderDetail, bool) {
	x := v.x
	ft := x.folderTree()
	if id == "" {
		id = ft.rootID
	}
	n := ft.nodes[id]
	if n == nil {
		return FolderDetail{}, false
	}
	children := make([]FolderNode, 0, len(n.children))
	for _, cid := range n.children {
		children = append(children, ft.nodes[cid].node)
	}
	if id != FolderRootAll {
		switch childSort {
		case "added":
			slices.SortStableFunc(children, func(a, b FolderNode) int {
				return cmp.Compare(b.AddedMS, a.AddedMS)
			})
		case "tracks":
			slices.SortStableFunc(children, func(a, b FolderNode) int {
				return cmp.Compare(b.TotalTracks, a.TotalTracks)
			})
		}
	}

	tracks := make([]store.TrackRow, 0, len(n.direct))
	for t := range v.FolderRows(id, false, trackSort) {
		tracks = append(tracks, t)
	}
	return FolderDetail{
		Folder:      n.node,
		Breadcrumbs: ft.ancestors(id),
		Children:    children,
		Tracks:      tracks,
	}, true
}

// FolderTracks 返回文件夹内的曲目列表（recursive 为 true 时按目录树顺序递归收集全部子目录曲目）。
func (l *Library) FolderTracks(id string, recursive bool, trackSort string) (FolderNode, []store.TrackRow, bool) {
	v := l.Snapshot()
	node, ok := v.FolderNode(id)
	if !ok {
		return FolderNode{}, nil, false
	}
	out := make([]store.TrackRow, 0, node.Count(recursive))
	for row := range v.FolderRows(node.ID, recursive, trackSort) {
		out = append(out, row)
	}
	return node, out, true
}

func (n FolderNode) Count(recursive bool) int {
	if recursive {
		return n.TotalTracks
	}
	return n.DirectTracks
}

// FolderRows streams one immutable tree in playback order. Resume lookup
// can stop on the saved song without allocating all remaining track rows.
func (v SyncSnapshot) FolderRows(id string, recursive bool, trackSort string) iter.Seq[store.TrackRow] {
	return func(yield func(store.TrackRow) bool) {
		x := v.x
		ft := x.folderTree()
		if id == "" {
			id = ft.rootID
		}
		if ft.nodes[id] == nil {
			return
		}
		var seen map[int]bool
		if recursive && ft.multiSource && id == FolderRootAll {
			seen = map[int]bool{}
		}
		var order *collate.Collator
		if trackSort == "title" || trackSort == "added" {
			order = collate.New(language.Chinese, collate.IgnoreCase, collate.Numeric)
		}
		var walk func(string) bool
		walk = func(nid string) bool {
			n := ft.nodes[nid]
			entries := n.direct
			if order != nil && len(entries) > 1 {
				entries = slices.Clone(entries)
				sortFolderEntries(x, entries, trackSort, order)
			}
			for _, e := range entries {
				if seen != nil {
					if seen[e.rowIdx] {
						continue
					}
					seen[e.rowIdx] = true
				}
				if !yield(x.rows[e.rowIdx]) {
					return false
				}
			}
			if recursive {
				for _, child := range n.children {
					if !walk(child) {
						return false
					}
				}
			}
			return true
		}
		walk(id)
	}
}

// FolderSubtreePaths 返回目录及其全部子目录下所有曲目的 Path（含孪生路径），供排除随机持久化快照使用。
func (l *Library) FolderSubtreePaths(id string) ([]string, bool) {
	x := l.index()
	ft := x.folderTree()
	if !ft.available {
		return nil, false
	}
	n, ok := ft.nodes[id]
	if !ok {
		return nil, false
	}
	seen := map[string]bool{}
	var out []string
	for _, idx := range ft.subtree(n) {
		t := x.rows[idx]
		if p := t.ListPath(); !seen[p] {
			seen[p] = true
			out = append(out, p)
		}
		for _, tw := range x.twins[t.ID] {
			if p := tw.ListPath(); !seen[p] {
				seen[p] = true
				out = append(out, p)
			}
		}
	}
	return out, true
}

func (x *index) folderPath(t store.TrackRow) string {
	if !t.Remote() {
		if t.Cue != nil && t.Cue.Local != nil {
			return displayPath(t)
		}
		if fs.ValidPath(t.Path) && t.Path != "." && !strings.ContainsAny(t.Path, "\\:") {
			return t.Path
		}
		dirs, file, ok := cleanFolderFilePath(t.Path)
		if !ok {
			return ""
		}
		return strings.Join(append(dirs, file), "/")
	}
	if x.folderPaths != nil {
		return x.folderPaths[t.Path]
	}
	_, rel := remoteFolderPath(t.FilePath)
	return rel
}

// TrackFolderInfo reads just the requested song and its twins. A search or
// sync page must not initialize the whole navigation tree.
func (l *Library) TrackFolderInfo(trackID int64) (TrackFolderRef, []TrackFolderRef, bool) {
	return l.Snapshot().TrackFolderInfo(trackID)
}
func (v SyncSnapshot) TrackFolderInfo(trackID int64) (TrackFolderRef, []TrackFolderRef, bool) {
	x := v.x
	i, found := x.byID[trackID]
	if !found {
		return TrackFolderRef{}, nil, false
	}
	var primary TrackFolderRef
	var other []TrackFolderRef
	add := func(t store.TrackRow) {
		rel := x.folderPath(t)
		if rel == "" {
			return
		}
		src := x.folderSource(t)
		if src == "" {
			return
		}
		ref := TrackFolderRef{SourceKind: src, FolderRel: rel}
		if primary.SourceKind == "" {
			primary = ref
		} else if ref != primary && !slices.Contains(other, ref) {
			other = append(other, ref)
		}
	}
	t := x.rows[i]
	add(t)
	for _, tw := range x.twins[t.ID] {
		add(tw)
	}
	return primary, other, primary.SourceKind != ""
}
