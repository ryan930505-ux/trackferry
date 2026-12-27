package library

import (
	"crypto/sha256"
	"encoding/hex"
	"path"
	"slices"
	"strings"

	"trackferry/internal/store"
)

// FilePlaylist 是从本地音乐文件夹中的 .m3u8 / .m3u 歌单文件解析出的只读歌单。
type FilePlaylist struct {
	ID      string
	Name    string
	Path    string // 相对于音乐文件夹根目录的 .m3u8/.m3u 路径
	Cover   string
	Tracks  []store.TrackRow
	rowIdxs []int // 指向当前 index.rows 的实时行号，读取时动态取最新 Favorite 等状态
}

// FilePlaylistID 为本地歌单文件生成跨重扫稳定的短 ID。
func FilePlaylistID(rel string) string {
	sum := sha256.Sum256([]byte("m3u:" + rel))
	return hex.EncodeToString(sum[:8])
}

// withFilePlaylists 将扫描保存的 .m3u8/.m3u 歌单条目解析为当前曲库索引里的曲目引用。
// 复用 x.byPath（含多源去重合并后的本地路径别名），并仅保留行号引用以确保收藏状态实时一致。
func (x *index) withFilePlaylists(rows []store.FolderPlaylistRow) {
	if len(rows) == 0 {
		return
	}
	lowerPath := make(map[string]int, len(x.byPath))
	byTail2 := make(map[string][]int, len(x.byPath))
	byBase := make(map[string][]int, len(x.byPath))
	addUnique := func(m map[string][]int, k string, idx int) {
		for _, prev := range m[k] {
			if prev == idx {
				return
			}
		}
		m[k] = append(m[k], idx)
	}
	for p, i := range x.byPath {
		if i < 0 || i >= len(x.rows) || p == "" {
			continue
		}
		lp := strings.ToLower(p)
		// 本地曲目优先覆盖同名路径键，避免冲突；多源合并别名已直接指向主记录 i
		if prev, exists := lowerPath[lp]; !exists || x.rows[prev].Remote() {
			lowerPath[lp] = i
		}
		base := strings.ToLower(path.Base(p))
		addUnique(byBase, base, i)
		if dir := path.Dir(p); dir != "." && dir != "/" {
			tail2 := strings.ToLower(path.Base(dir) + "/" + path.Base(p))
			addUnique(byTail2, tail2, i)
		}
	}

	var cueLower map[string][]int
	var cueTail2 map[string][]string
	var cueBase map[string][]string
	if len(x.cuePaths) > 0 {
		cueLower = make(map[string][]int, len(x.cuePaths))
		cueTail2 = make(map[string][]string, len(x.cuePaths))
		cueBase = make(map[string][]string, len(x.cuePaths))
		addCueUnique := func(m map[string][]string, k, p string) {
			if !slices.Contains(m[k], p) {
				m[k] = append(m[k], p)
			}
		}
		for p, ids := range x.cuePaths {
			if p == "" || len(ids) == 0 {
				continue
			}
			lp := strings.ToLower(p)
			cueLower[lp] = ids
			base := strings.ToLower(path.Base(p))
			addCueUnique(cueBase, base, p)
			if dir := path.Dir(p); dir != "." && dir != "/" {
				tail2 := strings.ToLower(path.Base(dir) + "/" + path.Base(p))
				addCueUnique(cueTail2, tail2, p)
			}
		}
	}

	resolve := func(ref string) (int, []int, bool) {
		if ref == "" {
			return -1, nil, false
		}
		// 1. 精确相对路径匹配（O(1)，含多源去重后的本地路径别名与整轨展开表）
		if len(x.cuePaths) > 0 {
			if ids := x.cuePaths[ref]; len(ids) > 0 {
				return -1, ids, true
			}
		}
		if idx, ok := x.byPath[ref]; ok && idx >= 0 && idx < len(x.rows) {
			return idx, nil, true
		}
		// 2. 大小写不敏感相对路径匹配
		lref := strings.ToLower(strings.TrimPrefix(ref, "./"))
		if idx, ok := lowerPath[lref]; ok {
			return idx, nil, true
		}
		if len(cueLower) > 0 {
			if ids := cueLower[lref]; len(ids) > 0 {
				return -1, ids, true
			}
		}
		// 3. 绝对路径后缀逐级剥离匹配（如 /vol1/1000/Music/周杰伦/晴天.flac -> 周杰伦/晴天.flac）
		trimmed := strings.TrimPrefix(lref, "/")
		for slash := strings.IndexByte(trimmed, '/'); slash >= 0; slash = strings.IndexByte(trimmed, '/') {
			trimmed = trimmed[slash+1:]
			if idx, ok := lowerPath[trimmed]; ok {
				return idx, nil, true
			}
			if len(cueLower) > 0 {
				if ids := cueLower[trimmed]; len(ids) > 0 {
					return -1, ids, true
				}
			}
		}
		// 4. 末尾「父目录/文件名」唯一命中兜底
		base := path.Base(lref)
		if dir := path.Dir(lref); dir != "." && dir != "/" {
			tail2 := path.Base(dir) + "/" + base
			ids := byTail2[tail2]
			var cues []string
			if len(cueTail2) > 0 {
				cues = cueTail2[tail2]
			}
			if len(ids)+len(cues) == 1 {
				if len(ids) == 1 {
					return ids[0], nil, true
				}
				return -1, x.cuePaths[cues[0]], true
			}
		}
		// 5. 文件名全局唯一命中兜底
		ids := byBase[base]
		var cues []string
		if len(cueBase) > 0 {
			cues = cueBase[base]
		}
		if len(ids)+len(cues) == 1 {
			if len(ids) == 1 {
				return ids[0], nil, true
			}
			return -1, x.cuePaths[cues[0]], true
		}
		return -1, nil, false
	}

	pls := make([]FilePlaylist, 0, len(rows))
	byID := make(map[string]int, len(rows))
	for _, r := range rows {
		seen := make(map[int64]bool, len(r.Entries))
		idxs := make([]int, 0, len(r.Entries))
		cover := ""
		addIdx := func(idx int) {
			t := x.rows[idx]
			if seen[t.ID] {
				return
			}
			seen[t.ID] = true
			idxs = append(idxs, idx)
			if cover == "" && t.Cover != "" {
				cover = t.Cover
			}
		}
		for _, ref := range r.Entries {
			idx, cueIdxs, ok := resolve(ref)
			if !ok {
				continue
			}
			if len(cueIdxs) > 0 {
				for _, ci := range cueIdxs {
					addIdx(ci)
				}
			} else {
				addIdx(idx)
			}
		}
		if len(idxs) == 0 {
			continue
		}
		id := FilePlaylistID(r.Path)
		byID[id] = len(pls)
		pls = append(pls, FilePlaylist{
			ID:      id,
			Name:    r.Name,
			Path:    r.Path,
			Cover:   cover,
			rowIdxs: idxs,
		})
	}
	x.filePlaylists = pls
	x.filePlaylistByID = byID
}

func materializeFilePlaylist(x *index, pl FilePlaylist) FilePlaylist {
	tracks := make([]store.TrackRow, 0, len(pl.rowIdxs))
	for _, idx := range pl.rowIdxs {
		if idx >= 0 && idx < len(x.rows) {
			tracks = append(tracks, x.rows[idx])
		}
	}
	pl.Tracks = tracks
	pl.rowIdxs = nil
	return pl
}

// FilePlaylistSummary 仅携带文件夹歌单的列表摘要（不含曲目数组），避免列举歌单时在读锁内全量复制曲目。
type FilePlaylistSummary struct {
	ID    string
	Name  string
	Path  string
	Cover string
	Count int
}

// FilePlaylistSummaries 轻量返回所有非空文件夹歌单的摘要（零曲目复制）。
func (l *Library) FilePlaylistSummaries() []FilePlaylistSummary {
	l.mu.RLock()
	defer l.mu.RUnlock()
	if len(l.idx.filePlaylists) == 0 {
		return nil
	}
	out := make([]FilePlaylistSummary, len(l.idx.filePlaylists))
	for i, pl := range l.idx.filePlaylists {
		out[i] = FilePlaylistSummary{
			ID:    pl.ID,
			Name:  pl.Name,
			Path:  pl.Path,
			Cover: pl.Cover,
			Count: len(pl.rowIdxs),
		}
	}
	return out
}

// FilePlaylists 返回当前曲库里扫描到的所有非空本地文件夹歌单（动态同步最新收藏与曲目状态）。
func (l *Library) FilePlaylists() []FilePlaylist {
	l.mu.RLock()
	defer l.mu.RUnlock()
	if len(l.idx.filePlaylists) == 0 {
		return nil
	}
	out := make([]FilePlaylist, len(l.idx.filePlaylists))
	for i, pl := range l.idx.filePlaylists {
		out[i] = materializeFilePlaylist(l.idx, pl)
	}
	return out
}

// FilePlaylist 按 ID 返回单个本地文件夹歌单及其曲目实时快照。
func (l *Library) FilePlaylist(id string) (FilePlaylist, bool) {
	l.mu.RLock()
	defer l.mu.RUnlock()
	idx, ok := l.idx.filePlaylistByID[id]
	if !ok {
		return FilePlaylist{}, false
	}
	return materializeFilePlaylist(l.idx, l.idx.filePlaylists[idx]), true
}
