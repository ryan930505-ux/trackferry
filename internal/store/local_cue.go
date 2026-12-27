package store

import (
	"context"
	"database/sql"
	"encoding/json"
	"slices"
	"strconv"
	"strings"
	"time"
)

// CueAsset describes one album, including physical singles which already exist.
type CueAsset struct {
	ID, Scope, Path, Fingerprint string
	Size, Modified               int64
	ParkedScan                   int64 `json:",omitempty"`
	Members                      []string
	Starts                       []int64
	TrackIDs                     map[string]int64     `json:",omitempty"`
	Selections                   map[int64][]ListItem `json:",omitempty"`
}

// ParkedPath names, in lists, the whole file of an album that lost its place.
func (a CueAsset) ParkedPath() string {
	return TrackRow{Path: "@cue/" + a.ID, ListRoot: a.Scope}.ListPath()
}

func (s *Store) CueAsset(ctx context.Context, scope, path string) (a CueAsset, err error) {
	all, err := s.cueAssets(ctx, "scope=? AND path=?", scope, path)
	if len(all) > 0 {
		a = all[0]
	}
	return a, err
}

// CueAssetsByAudio lists the albums made from the same audio, the oldest first.
func (s *Store) CueAssetsByAudio(ctx context.Context, scope, fingerprint string) ([]CueAsset, error) {
	return s.cueAssets(ctx, "scope=? AND fingerprint=? ORDER BY rowid", scope, fingerprint)
}

func (s *Store) cueAssets(ctx context.Context, where string, args ...any) ([]CueAsset, error) {
	rows, err := s.rd.QueryContext(ctx, "SELECT description FROM cue_assets WHERE "+where, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []CueAsset
	for rows.Next() {
		var a CueAsset
		var raw []byte
		if err := rows.Scan(&raw); err != nil {
			return nil, err
		}
		if err := json.Unmarshal(raw, &a); err != nil {
			return nil, err
		}
		out = append(out, a)
	}
	return out, rows.Err()
}

func (s *Store) CueFrames(ctx context.Context, id string) ([]byte, int64, int64, error) {
	var raw, data []byte
	err := s.rd.QueryRowContext(ctx, "SELECT description, frames FROM cue_assets WHERE id=?", id).Scan(&raw, &data)
	if err != nil {
		return nil, 0, 0, err
	}
	var a CueAsset
	if err := json.Unmarshal(raw, &a); err != nil {
		return nil, 0, 0, err
	}
	return data, a.Size, a.Modified, nil
}

// PublishCue switches a group and its list references in the same transaction.
// Rename the whole track to the first virtual song, retaining numeric references.
type CueChange struct {
	Asset     *CueAsset
	Displaced *CueAsset // gives up its path to Asset
	Vacated   string    // that path in lists, whose collapsed entries follow Displaced
	VacateAll bool      // and so do the plain entries of the whole file
	MovedFrom string    // where Asset was before
	Collapse  bool
	Frames    []byte
	From, To  string
	Rows      []TrackRow
	Drop      []int64
	Replace   map[string][]TrackRow
}

func (s *Store) PublishCue(ctx context.Context, scanID int64, c CueChange) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if c.From != "" {
		if _, err = tx.ExecContext(ctx, "UPDATE tracks SET path=? WHERE path=? AND guid=''", c.To, c.From); err != nil {
			return err
		}
	}
	// 只给仍是同一路径的虚拟单曲带回编号。实体单曲和整轨照常由 SQLite 分配。
	var ids map[string]int64
	if a := c.Asset; a != nil && !c.Collapse {
		ids = make(map[string]int64, len(c.Rows))
		for _, t := range c.Rows {
			ids[t.Path] = a.TrackIDs[t.Path]
		}
		a.TrackIDs = ids
	}
	if err = saveTracks(ctx, tx, scanID, c.Rows, nil, ids); err != nil {
		return err
	}
	for _, id := range c.Drop {
		if _, err = tx.ExecContext(ctx, "DELETE FROM tracks WHERE id=?", id); err != nil {
			return err
		}
		if _, err = recordLibraryChangeTx(ctx, tx, EntityTrack, strconv.FormatInt(id, 10), ChangeDelete); err != nil {
			return err
		}
	}
	if old := c.Displaced; old != nil {
		to := old.ParkedPath()
		if _, err = tx.ExecContext(ctx, "UPDATE list_items SET ref=? WHERE ref=? AND (? OR song LIKE '{\"cue\":%')", "lib:"+to, "lib:"+c.Vacated, c.VacateAll); err != nil {
			return err
		}
		if c.VacateAll {
			if _, err = tx.ExecContext(ctx, "UPDATE playlist_progress SET track_path=? WHERE track_path=?", to, c.Vacated); err != nil {
				return err
			}
		}
	}
	if err = rewriteCueLists(ctx, tx, c); err != nil {
		return err
	}
	// Scanned paths are relative. Park an absent album under an absolute
	// key so the replacement can claim (scope,path) in this transaction.
	// Keep its fingerprint, virtual paths, saved IDs and frame data intact.
	if old := c.Displaced; old != nil {
		old.Path = ""
		old.ParkedScan = scanID
		raw, err := json.Marshal(old)
		if err != nil {
			return err
		}
		if _, err = tx.ExecContext(ctx, "UPDATE cue_assets SET path='/'||id,description=? WHERE id=?", raw, old.ID); err != nil {
			return err
		}
	}
	// 退回整轨时可能只剩曲目，没有能回写的专辑描述。
	if a := c.Asset; a != nil && a.ID != "" {
		if a.Path != "" {
			a.ParkedScan = 0
		}
		raw, err := json.Marshal(a)
		if err != nil {
			return err
		}
		if _, err = tx.ExecContext(ctx, "INSERT INTO cue_assets(id,scope,path,fingerprint,description,frames) VALUES(?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET path=excluded.path,fingerprint=excluded.fingerprint,description=excluded.description,frames=COALESCE(excluded.frames,cue_assets.frames)", a.ID, a.Scope, a.Path, a.Fingerprint, raw, c.Frames); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// 本地条目不带在线歌曲数据。只在合并出来的整轨上留标记，用户删除后
// 重新加入的是一张新整轨，即使两次操作发生在同一毫秒也能区分。
const cuePlaceholder = `{"cue":true}`

func cueListItem(t TrackRow, added int64) ListItem {
	return ListItem{Ref: "lib:" + t.ListPath(), Title: t.Title, Artist: t.Artist, Album: t.Album, DurationMS: t.DurationMS, AddedMS: added}
}

// 每张整轨只显示一次，标记里记下其余单曲在完整列表中的位置。
// 先补齐所有专辑的空位，再改列表，恢复顺序就不依赖各张专辑的扫描顺序。
const cueSlotsPrefix = `{"cue":[`

func expandCueSlots(items []ListItem) []ListItem {
	hidden := map[int]ListItem{}
	for i, it := range items {
		if !strings.HasPrefix(it.Song, cueSlotsPrefix) {
			continue
		}
		var slots struct{ Cue []int }
		if json.Unmarshal([]byte(it.Song), &slots) != nil {
			continue
		}
		items[i].Song = cuePlaceholder
		for _, pos := range slots.Cue {
			hidden[pos] = items[i]
		}
	}
	if len(hidden) == 0 {
		return items
	}
	out := make([]ListItem, len(items)+len(hidden))
	for i := range out {
		if it, ok := hidden[i]; ok {
			out[i] = it
		} else if len(items) > 0 {
			out[i], items = items[0], items[1:]
		} else {
			return out[:i]
		}
	}
	return out
}

func foldCueSlots(items []ListItem) []ListItem {
	first := map[string]int{}
	hidden := map[int][]int{}
	out := items[:0]
	for pos, it := range items {
		if it.Song == cuePlaceholder {
			if i, ok := first[it.Ref]; ok {
				hidden[i] = append(hidden[i], pos)
				continue
			}
			first[it.Ref] = len(out)
		}
		out = append(out, it)
	}
	for i, slots := range hidden {
		raw, _ := json.Marshal(slots)
		out[i].Song = `{"cue":` + string(raw) + "}"
	}
	return out
}

func restoreCueSelection(items, saved []ListItem, replace map[string][]TrackRow) []ListItem {
	var positions []int
	for i, it := range items {
		if it.Song == cuePlaceholder && len(replace[strings.TrimPrefix(it.Ref, "lib:")]) > 0 {
			positions = append(positions, i)
		}
	}
	if len(positions) == 0 {
		return items
	}
	first := positions[0]
	current := map[string]TrackRow{}
	for _, t := range replace[strings.TrimPrefix(items[first].Ref, "lib:")] {
		current["lib:"+t.ListPath()] = t
	}
	for i, pick := range saved {
		if t, ok := current[pick.Ref]; ok {
			saved[i] = cueListItem(t, pick.AddedMS)
		}
	}
	if len(positions) == 1 {
		// 用户重新排过整轨时，按新的位置一起展开。
		return slices.Replace(items, first, first+1, saved...)
	}
	for i, pos := range positions[:min(len(positions), len(saved))] {
		items[pos] = saved[i]
	}
	return items
}

// A migration may exceed the normal add limit. Keep the entire tail editable,
// with subsequent additions still checked by AddListItemsCounted.
func rewriteCueLists(ctx context.Context, tx *sql.Tx, c CueChange) error {
	replace := c.Replace
	var selections map[int64][]ListItem
	if c.Asset != nil {
		selections = c.Asset.Selections
		c.Asset.Selections = nil
		if c.Collapse {
			selections = map[int64][]ListItem{}
			c.Asset.Selections = selections
		}
	}
	kinds := map[int64]string{}
	for p, tracks := range replace {
		rows, err := tx.QueryContext(ctx, "SELECT i.list_id, l.kind FROM list_items i JOIN lists l ON l.id = i.list_id WHERE i.ref=? AND l.kind IN ('favorites','playlist')", "lib:"+p)
		if err != nil {
			return err
		}
		for rows.Next() {
			var id int64
			var kind string
			if err := rows.Scan(&id, &kind); err != nil {
				rows.Close()
				return err
			}
			kinds[id] = kind
		}
		rows.Close()
		if err := rows.Err(); err != nil {
			return err
		}
		// 退回整轨期间保留单曲进度。用户若继续听，新的进度会照常覆盖它。
		if c.Collapse || strings.HasPrefix(p, "fn:") {
			continue
		}
		if _, err = tx.ExecContext(ctx, "UPDATE playlist_progress SET track_path=?, position_ms=0 WHERE track_path=?", tracks[0].ListPath(), p); err != nil {
			return err
		}
	}
	for id, kind := range kinds {
		items, err := listItems(ctx, tx, id)
		if err != nil {
			return err
		}
		items = expandCueSlots(items)
		if saved := selections[id]; len(saved) > 0 {
			items = restoreCueSelection(items, saved, replace)
		}
		var out []ListItem
		seen := map[string]bool{}
		add := func(item ListItem) {
			if item.Ref != "" && seen[item.Ref] && item.Song != cuePlaceholder {
				return
			}
			seen[item.Ref] = true
			out = append(out, item)
		}
		for _, it := range items {
			p, lib := strings.CutPrefix(it.Ref, "lib:")
			tracks := replace[p]
			if !lib || len(tracks) == 0 {
				add(it)
				continue
			}
			if tracks[0].Title == "" { // missing for now, under a name of its own
				it.Ref = "lib:" + tracks[0].Path
				add(it)
				continue
			}
			if c.Collapse {
				selections[id] = append(selections[id], it)
				whole := cueListItem(tracks[0], it.AddedMS)
				whole.Song = cuePlaceholder
				add(whole)
				continue
			}
			// 收藏按“新的在前”倒序展示和播放，展开整轨时倒序落库使第 1 首排在前。
			for i := range tracks {
				if kind == ListFavorites {
					i = len(tracks) - 1 - i
				}
				add(cueListItem(tracks[i], it.AddedMS))
			}
		}
		if err := writeCueList(ctx, tx, id, out); err != nil {
			return err
		}
	}
	return nil
}

func writeCueList(ctx context.Context, tx *sql.Tx, id int64, items []ListItem) error {
	out := foldCueSlots(items)
	if _, err := tx.ExecContext(ctx, "DELETE FROM list_items WHERE list_id=?", id); err != nil {
		return err
	}
	stmt, err := tx.PrepareContext(ctx, "INSERT INTO list_items(list_id,pos,ref,title,artist,album,duration_ms,song,added_ms) VALUES(?,?,?,?,?,?,?,?,?)")
	if err != nil {
		return err
	}
	for i, it := range out {
		if _, err = stmt.ExecContext(ctx, id, i, it.Ref, it.Title, it.Artist, it.Album, it.DurationMS, it.Song, it.AddedMS); err != nil {
			stmt.Close()
			return err
		}
	}
	stmt.Close()
	if _, err = tx.ExecContext(ctx, "UPDATE lists SET updated_ms=? WHERE id=?", time.Now().UnixMilli(), id); err != nil {
		return err
	}
	return nil
}

// CueAlbums reads only descriptions, never the frame blobs.
func (s *Store) CueAlbums(ctx context.Context) ([]CueAsset, error) {
	return s.cueAssets(ctx, "substr(scope,1,3) <> 'fn:' AND path NOT GLOB '/*'")
}
