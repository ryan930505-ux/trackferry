package store

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"strconv"
	"strings"
	"time"

	"trackferry/internal/media"
)

// TrackRow is one indexed file of the local library.
type TrackRow struct {
	ID         int64  `json:"id"`
	Path       string `json:"path"`
	Root       string `json:"root"`
	Size       int64  `json:"size"`
	MTimeMS    int64  `json:"-"`
	Title      string `json:"title"`
	Artist     string `json:"artist"`
	Album      string `json:"album"`
	DurationMS int64  `json:"duration_ms"`
	Format     string `json:"format"`
	SampleRate int    `json:"sample_rate"`
	Bits       int    `json:"bits"`
	Tagged     bool   `json:"tagged"`
	// GUID identifies a song on its server. A file without a song there has
	// only a stream handle, never a GUID for lists, favourites or metadata.
	GUID       string `json:"guid,omitempty"`
	StreamGUID string `json:"-"`
	Cover      string `json:"cover,omitempty"`
	AlbumID    string `json:"album_id,omitempty"`
	Favorite   bool   `json:"favorite,omitempty"`
	AddedMS    int64  `json:"added_ms,omitempty"`
	// Where it stands on its album, as a music server numbers it; 0: not said.
	TrackNo int `json:"track_no,omitempty"`
	DiscNo  int `json:"disc_no,omitempty"`
	// FilePath 保存远程曲库服务器上报的原始磁盘/逻辑路径，仅供后端构树与脱敏计算，禁止直接序列化输出。
	FilePath string `json:"-"`
	// Cue is immutable and only present on verified independent songs.
	Cue *media.Cue `json:"-"`
	// ListRoot is populated only on the published index. Physical paths never include it.
	ListRoot string `json:"-"`
	// ListRel is the path within ListRoot, when that is not the physical path.
	ListRel string `json:"-"`
}

const FeiniuFilePrefix = "fn:file:"

func (t TrackRow) Remote() bool { return t.GUID != "" || t.StreamGUID != "" }

// The nonempty guid column separates server and folder rows in SQL. Only
// the file namespace stores a stream handle instead of a song identifier.
func (t *TrackRow) splitStreamGUID() {
	if strings.HasPrefix(t.Path, FeiniuFilePrefix) {
		t.StreamGUID, t.GUID = t.GUID, ""
	}
}

func (t TrackRow) AudioGUID() string {
	if t.StreamGUID != "" {
		return t.StreamGUID
	}
	return t.GUID
}

func (t TrackRow) ListPath() string {
	if !t.Remote() && t.ListRoot != "" && t.ListRel != "" {
		return "/" + t.ListRoot + "/" + t.ListRel
	}
	if !t.Remote() && t.ListRoot != "" {
		return "/" + t.ListRoot + "/" + t.Path
	}
	return t.Path
}

const trackCols = `id, path, root, size, mtime_ms, title, artist, album, duration_ms, format, sample_rate, bits, tagged, guid, cover, album_id, favorite, added_ms, track_no, disc_no, file_path, cue FROM tracks`

func scanTrack(rows *sql.Rows, t *TrackRow) error {
	var tagged, fav int
	var cue string
	if err := rows.Scan(&t.ID, &t.Path, &t.Root, &t.Size, &t.MTimeMS, &t.Title, &t.Artist, &t.Album, &t.DurationMS,
		&t.Format, &t.SampleRate, &t.Bits, &tagged, &t.GUID, &t.Cover, &t.AlbumID, &fav, &t.AddedMS, &t.TrackNo, &t.DiscNo, &t.FilePath, &cue); err != nil {
		return err
	}
	t.Tagged, t.Favorite = tagged == 1, fav == 1

	t.splitStreamGUID()
	if cue != "" {
		t.Cue = &media.Cue{}
		if err := json.Unmarshal([]byte(cue), t.Cue); err != nil {
			return err
		}
	}
	return nil
}

// Tracks reads the whole index.
func (s *Store) Tracks(ctx context.Context) ([]TrackRow, error) {
	rows, _, err := s.TrackSnapshot(ctx)
	return rows, err
}

// TrackSnapshot reads rows and their change-log watermark in the same WAL snapshot.
func (s *Store) TrackSnapshot(ctx context.Context) ([]TrackRow, int64, error) {
	tx, err := s.rd.BeginTx(ctx, &sql.TxOptions{ReadOnly: true})
	if err != nil {
		return nil, 0, err
	}
	defer tx.Rollback()
	var version int64
	if err = tx.QueryRowContext(ctx, `SELECT MAX(COALESCE(MAX(version),0),COALESCE((SELECT CAST(value AS INTEGER) FROM settings WHERE key=?),0)) FROM library_changes`, settingSyncVersion).Scan(&version); err != nil {
		return nil, 0, err
	}
	var count int
	if err = tx.QueryRowContext(ctx, `SELECT COUNT(*) FROM tracks`).Scan(&count); err != nil {
		return nil, 0, err
	}
	rows, err := tx.QueryContext(ctx, `SELECT `+trackCols+` ORDER BY id`)
	if err != nil {
		return nil, 0, err
	}
	out := make([]TrackRow, 0, count)
	defer rows.Close()
	for rows.Next() {
		var t TrackRow
		if err := scanTrack(rows, &t); err != nil {
			return nil, 0, err
		}
		out = append(out, t)
	}
	return out, version, rows.Err()
}

// ServerTracks reads one music server's indexed tracks keyed by path, streaming directly into
// the pre-sized map so large libraries avoid allocating an intermediate full-library slice.
func (s *Store) ServerTracks(ctx context.Context, prefix string) (map[string]TrackRow, error) {
	tx, err := s.rd.BeginTx(ctx, &sql.TxOptions{ReadOnly: true})
	if err != nil {
		return nil, err
	}
	defer tx.Rollback()
	var count int
	if err := tx.QueryRowContext(ctx, `SELECT COUNT(*) FROM tracks WHERE guid <> '' AND substr(path, 1, length(?)) = ?`, prefix, prefix).Scan(&count); err != nil {
		return nil, err
	}
	out := make(map[string]TrackRow, count)
	if count == 0 {
		return out, nil
	}
	rows, err := tx.QueryContext(ctx, `SELECT `+trackCols+` WHERE guid <> '' AND substr(path, 1, length(?)) = ?`, prefix, prefix)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	for rows.Next() {
		var t TrackRow
		if err := scanTrack(rows, &t); err != nil {
			return nil, err
		}
		out[t.Path] = t
	}
	return out, rows.Err()
}

// SaveTracks upserts a batch (changed files) and marks the unchanged paths as seen, in one
// short transaction.
func (s *Store) SaveTracks(ctx context.Context, scanID int64, changed []TrackRow, seen []int64) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if err := saveTracks(ctx, tx, scanID, changed, seen, nil); err != nil {
		return err
	}
	return tx.Commit()
}
func saveTracks(ctx context.Context, tx *sql.Tx, scanID int64, changed []TrackRow, seen []int64, cueIDs map[string]int64) error {
	if len(changed) > 0 {
		upsert, err := tx.PrepareContext(ctx, `INSERT INTO tracks(id, path, root, size, mtime_ms, title, artist, album, duration_ms, format, sample_rate, bits, tagged, scan_id, guid, cover, album_id, favorite, added_ms, track_no, disc_no, file_path, cue)
			VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
			ON CONFLICT(path) DO UPDATE SET root=excluded.root, size=excluded.size, mtime_ms=excluded.mtime_ms, title=excluded.title,
			artist=excluded.artist, album=excluded.album, duration_ms=excluded.duration_ms, format=excluded.format,
			sample_rate=excluded.sample_rate, bits=excluded.bits, tagged=excluded.tagged, scan_id=excluded.scan_id, guid=excluded.guid,
			cover=excluded.cover, album_id=excluded.album_id, favorite=excluded.favorite, added_ms=excluded.added_ms,
			track_no=excluded.track_no, disc_no=excluded.disc_no, file_path=excluded.file_path, cue=excluded.cue
			RETURNING id`)
		if err != nil {
			return err
		}
		defer upsert.Close()
		changeStmt, err := tx.PrepareContext(ctx, `INSERT INTO library_changes(entity_type, entity_id, action, changed_at) VALUES (?, ?, ?, ?)`)
		if err != nil {
			return err
		}
		defer changeStmt.Close()
		nowStr := time.Now().UTC().Format(time.RFC3339Nano)
		var lastV int64
		for _, t := range changed {
			var id int64
			var cue string
			if t.Cue != nil {
				if t.Cue.Version == "" || t.Cue.CacheID == "" {
					return errors.New("未验证的分轨")
				}
				b, err := json.Marshal(t.Cue)
				if err != nil {
					return err
				}
				cue = string(b)
			}
			var restore any
			if old := cueIDs[t.Path]; old > 0 {
				// 旧编号若已有别的归属，只让这一首按路径更新或取新号。
				var occupied bool
				if err := tx.QueryRowContext(ctx, "SELECT EXISTS(SELECT 1 FROM tracks WHERE id=? AND path<>?)", old, t.Path).Scan(&occupied); err != nil {
					return err
				}
				if !occupied {
					restore = old
				}
			}
			if err := upsert.QueryRowContext(ctx,
				restore, t.Path, t.Root, t.Size, t.MTimeMS, t.Title, t.Artist, t.Album, t.DurationMS, t.Format, t.SampleRate, t.Bits, b2i(t.Tagged), scanID, t.AudioGUID(), t.Cover, t.AlbumID, b2i(t.Favorite), t.AddedMS, t.TrackNo, t.DiscNo, t.FilePath, cue).Scan(&id); err != nil {
				return err
			}
			if cueIDs != nil {
				cueIDs[t.Path] = id
			}
			res, err := changeStmt.ExecContext(ctx, EntityTrack, strconv.FormatInt(id, 10), ChangeUpsert, nowStr)
			if err != nil {
				return err
			}
			v, err := res.LastInsertId()
			if err != nil {
				return err
			}
			lastV = v
		}
		if lastV > 0 {
			if _, err := tx.ExecContext(ctx, `INSERT INTO settings(key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value`,
				settingSyncVersion, strconv.FormatInt(lastV, 10)); err != nil {
				return err
			}
		}
	}
	if len(seen) > 0 {
		markSeen, err := tx.PrepareContext(ctx, `UPDATE tracks SET scan_id = ? WHERE id = ?`)
		if err != nil {
			return err
		}
		defer markSeen.Close()
		for _, id := range seen {
			if _, err := markSeen.ExecContext(ctx, scanID, id); err != nil {
				return err
			}
		}
	}
	return nil
}

// SetFavorite marks a track.
func (s *Store) SetFavorite(ctx context.Context, id int64, on bool) error {
	_, err := s.SetFavoriteVersion(ctx, id, on)
	return err
}

func (s *Store) SetFavoriteVersion(ctx context.Context, id int64, on bool) (int64, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	res, err := tx.ExecContext(ctx, `UPDATE tracks SET favorite = ? WHERE id = ?`, b2i(on), id)
	if err != nil {
		return 0, err
	}
	var v int64
	if n, _ := res.RowsAffected(); n > 0 {
		v, err = recordLibraryChangeTx(ctx, tx, EntityTrack, strconv.FormatInt(id, 10), ChangeUpsert)
		if err != nil {
			return 0, err
		}
	}
	return v, tx.Commit()
}

// TrackFavorite reports the last known favorite state of this particular copy.
func (s *Store) TrackFavorite(ctx context.Context, id int64) (bool, error) {
	var on bool
	err := s.rd.QueryRowContext(ctx, `SELECT favorite FROM tracks WHERE id = ?`, id).Scan(&on)
	return on, err
}

// DropUnseen removes a root's tracks the scan did not see. Call it only for roots the scan
// read completely: an unreadable or unmounted folder must not empty the index.
func (s *Store) DropUnseen(ctx context.Context, scanID int64, root string) (int64, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	rows, err := tx.QueryContext(ctx, `SELECT id FROM tracks WHERE root = ? AND scan_id <> ? AND guid = ''`, root, scanID)
	if err != nil {
		return 0, err
	}
	var ids []int64
	for rows.Next() {
		var id int64
		if err := rows.Scan(&id); err != nil {
			rows.Close()
			return 0, err
		}
		ids = append(ids, id)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return 0, err
	}
	res, err := tx.ExecContext(ctx, `DELETE FROM tracks WHERE root = ? AND scan_id <> ? AND guid = ''`, root, scanID)
	if err != nil {
		return 0, err
	}
	for _, id := range ids {
		if _, err := recordLibraryChangeTx(ctx, tx, EntityTrack, strconv.FormatInt(id, 10), ChangeDelete); err != nil {
			return 0, err
		}
	}
	if err := tx.Commit(); err != nil {
		return 0, err
	}
	return res.RowsAffected()
}

// DropRootsExcept removes the tracks and videos of roots that no longer exist in the music directory.
func (s *Store) DropRootsExcept(ctx context.Context, roots []string) error {
	rows, err := s.rd.QueryContext(ctx, `SELECT root FROM tracks WHERE guid = '' UNION SELECT root FROM videos WHERE substr(root, 1, 1) <> '/'`)
	if err != nil {
		return err
	}
	keep := map[string]bool{}
	for _, r := range roots {
		keep[r] = true
	}
	var drop []string
	for rows.Next() {
		var r string
		if err := rows.Scan(&r); err != nil {
			rows.Close()
			return err
		}
		if !keep[r] {
			drop = append(drop, r)
		}
	}
	rows.Close()
	for _, r := range drop {
		tx, err := s.db.BeginTx(ctx, nil)
		if err != nil {
			return err
		}
		rows, err := tx.QueryContext(ctx, `SELECT id FROM tracks WHERE root = ? AND guid = ''`, r)
		if err != nil {
			tx.Rollback()
			return err
		}
		var ids []int64
		for rows.Next() {
			var id int64
			if err := rows.Scan(&id); err != nil {
				rows.Close()
				tx.Rollback()
				return err
			}
			ids = append(ids, id)
		}
		rows.Close()
		if _, err := tx.ExecContext(ctx, `DELETE FROM tracks WHERE root = ? AND guid = ''`, r); err != nil {
			tx.Rollback()
			return err
		}
		if _, err := tx.ExecContext(ctx, `DELETE FROM videos WHERE root = ?`, r); err != nil {
			tx.Rollback()
			return err
		}
		for _, id := range ids {
			if _, err := recordLibraryChangeTx(ctx, tx, EntityTrack, strconv.FormatInt(id, 10), ChangeDelete); err != nil {
				tx.Rollback()
				return err
			}
		}
		if err := tx.Commit(); err != nil {
			return err
		}
	}
	return nil
}

// DropTracks removes tracks by ID.
func (s *Store) DropTracks(ctx context.Context, ids []int64) error {
	if len(ids) == 0 {
		return nil
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	delStmt, err := tx.PrepareContext(ctx, `DELETE FROM tracks WHERE id = ?`)
	if err != nil {
		return err
	}
	defer delStmt.Close()
	changeStmt, err := tx.PrepareContext(ctx, `INSERT INTO library_changes(entity_type, entity_id, action, changed_at) VALUES (?, ?, ?, ?)`)
	if err != nil {
		return err
	}
	defer changeStmt.Close()
	nowStr := time.Now().UTC().Format(time.RFC3339Nano)
	var lastV int64
	for _, id := range ids {
		res, err := delStmt.ExecContext(ctx, id)
		if err != nil {
			return err
		}
		if n, _ := res.RowsAffected(); n > 0 {
			cres, err := changeStmt.ExecContext(ctx, EntityTrack, strconv.FormatInt(id, 10), ChangeDelete, nowStr)
			if err != nil {
				return err
			}
			v, err := cres.LastInsertId()
			if err != nil {
				return err
			}
			lastV = v
		}
	}
	if lastV > 0 {
		if _, err := tx.ExecContext(ctx, `INSERT INTO settings(key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value`,
			settingSyncVersion, strconv.FormatInt(lastV, 10)); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// DropServer removes the tracks of a music server: those whose path starts with its prefix.
func (s *Store) DropServer(ctx context.Context, prefix string) error {
	if prefix == "" {
		return nil
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	rows, err := tx.QueryContext(ctx, `SELECT id FROM tracks WHERE guid <> '' AND substr(path, 1, length(?)) = ?`, prefix, prefix)
	if err != nil {
		return err
	}
	var ids []int64
	for rows.Next() {
		var id int64
		if err := rows.Scan(&id); err != nil {
			rows.Close()
			return err
		}
		ids = append(ids, id)
	}
	rows.Close()
	if _, err := tx.ExecContext(ctx, `DELETE FROM tracks WHERE guid <> '' AND substr(path, 1, length(?)) = ?`, prefix, prefix); err != nil {
		return err
	}
	for _, id := range ids {
		if _, err := recordLibraryChangeTx(ctx, tx, EntityTrack, strconv.FormatInt(id, 10), ChangeDelete); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// StartScan records a scan start and returns its ID; scans a previous process left running
// are marked failed.
func (s *Store) StartScan(ctx context.Context, now time.Time) (int64, error) {
	if _, err := s.db.ExecContext(ctx, `UPDATE library_scans SET state = 'failed' WHERE state = 'running'`); err != nil {
		return 0, err
	}
	res, err := s.db.ExecContext(ctx, `INSERT INTO library_scans(started_ms, state) VALUES (?, 'running')`, now.UnixMilli())
	if err != nil {
		return 0, err
	}
	return res.LastInsertId()
}

// FinishScan stores a scan's result.
func (s *Store) FinishScan(ctx context.Context, id int64, state, report string, now time.Time) error {
	_, err := s.db.ExecContext(ctx, `UPDATE library_scans SET finished_ms = ?, state = ?, report = ? WHERE id = ?`, now.UnixMilli(), state, report, id)
	return err
}

// LastScan returns the newest finished scan's report JSON ("" when there is none).
func (s *Store) LastScan(ctx context.Context) (string, error) {
	var r string
	err := s.rd.QueryRowContext(ctx, `SELECT report FROM library_scans WHERE state <> 'running' AND report <> '{}' ORDER BY id DESC LIMIT 1`).Scan(&r)
	if errors.Is(err, sql.ErrNoRows) {
		return "", nil
	}
	return r, err
}

// A concurrent write after reading the snapshot must not be skipped by a reset.
var ErrSnapshotChanged = errors.New("曲库仍在更新，请稍后重试")

// SwitchMusicRoot invalidates only indexed local rows. A remote twin can
// become canonical, so peers must refresh their complete view after a switch.
func (s *Store) SwitchMusicRoot(ctx context.Context, settings map[string]string, changed bool, expected int64) (int64, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	if changed {
		if _, err = tx.ExecContext(ctx, `DELETE FROM tracks WHERE guid=''`); err != nil {
			return 0, err
		}
		if _, err = tx.ExecContext(ctx, `DELETE FROM folder_playlists`); err != nil {
			return 0, err
		}
		if _, err = tx.ExecContext(ctx, `DELETE FROM videos WHERE substr(root, 1, 1) <> '/'`); err != nil {
			return 0, err
		}
	}
	return commitScope(ctx, tx, settings, changed, expected)
}

func (s *Store) PublishLibraryScope(ctx context.Context, settings map[string]string, reset bool, expected int64) (int64, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	return commitScope(ctx, tx, settings, reset, expected)
}

func commitScope(ctx context.Context, tx *sql.Tx, settings map[string]string, reset bool, expected int64) (int64, error) {
	version := expected
	if reset {
		v, err := recordLibraryChangeTx(ctx, tx, "library", "root", "reset")
		if err != nil {
			return 0, err
		}
		if expected >= 0 && v != expected+1 {
			return 0, ErrSnapshotChanged
		}
		settings[settingMinSyncVersion] = strconv.FormatInt(v, 10)
		version = v
	}
	for k, v := range settings {
		if _, err := tx.ExecContext(ctx, `INSERT INTO settings(key,value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value`, k, v); err != nil {
			return 0, err
		}
	}
	return version, tx.Commit()
}

// Setting reads a setting ("" when unset).
func (s *Store) Setting(ctx context.Context, key string) (string, error) {
	var v string
	err := s.rd.QueryRowContext(ctx, `SELECT value FROM settings WHERE key = ?`, key).Scan(&v)
	if errors.Is(err, sql.ErrNoRows) {
		return "", nil
	}
	return v, err
}

// SetSetting stores a setting.
func (s *Store) SetSetting(ctx context.Context, key, value string) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO settings(key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value`, key, value)
	return err
}

// AllSettings 返回 settings 表中全部键值对（用于配置导出）。
func (s *Store) AllSettings(ctx context.Context) (map[string]string, error) {
	rows, err := s.rd.QueryContext(ctx, `SELECT key, value FROM settings ORDER BY key`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make(map[string]string)
	for rows.Next() {
		var k, v string
		if err := rows.Scan(&k, &v); err != nil {
			return nil, err
		}
		out[k] = v
	}
	return out, rows.Err()
}

// SetSettings 在单事务中原子写入多条设置（用于配置导入）。
func (s *Store) SetSettings(ctx context.Context, kv map[string]string) error {
	if len(kv) == 0 {
		return nil
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for k, v := range kv {
		if _, err := tx.ExecContext(ctx, `INSERT INTO settings(key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value`, k, v); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// CueRejections only includes definite failures, never network errors.
func (s *Store) CueRejections(ctx context.Context) (map[string]string, error) {
	rows, err := s.rd.QueryContext(ctx, "SELECT fingerprint, reason FROM cue_rejections")
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make(map[string]string)
	for rows.Next() {
		var key, reason string
		if err := rows.Scan(&key, &reason); err != nil {
			return nil, err
		}
		out[key] = reason
	}
	return out, rows.Err()
}

// A complete scan forgets failures whose source version disappeared.
func (s *Store) UpdateCueRejections(ctx context.Context, add, forget map[string]string) error {
	if len(add)+len(forget) == 0 {
		return nil
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for key, reason := range add {
		if _, err := tx.ExecContext(ctx, "INSERT OR REPLACE INTO cue_rejections(fingerprint,reason) VALUES(?,?)", key, reason); err != nil {
			return err
		}
	}
	for key := range forget {
		if _, err := tx.ExecContext(ctx, "DELETE FROM cue_rejections WHERE fingerprint=?", key); err != nil {
			return err
		}
	}
	return tx.Commit()
}
