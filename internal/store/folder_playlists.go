package store

import (
	"context"
	"encoding/json"
	"strings"
)

// FolderPlaylistRow 保存扫描本地音乐文件夹发现的 .m3u8 / .m3u 歌单文件。
type FolderPlaylistRow struct {
	Path    string
	Root    string
	Name    string
	Size    int64
	MTimeMS int64
	Entries []string
}

// FolderPlaylists 读取所有已扫描的文件夹歌单，按路径升序排列。
func (s *Store) FolderPlaylists(ctx context.Context) ([]FolderPlaylistRow, error) {
	rows, err := s.rd.QueryContext(ctx, `SELECT path, root, name, size, mtime_ms, entries_json FROM folder_playlists ORDER BY path`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []FolderPlaylistRow{}
	for rows.Next() {
		var r FolderPlaylistRow
		var raw string
		if err := rows.Scan(&r.Path, &r.Root, &r.Name, &r.Size, &r.MTimeMS, &raw); err != nil {
			return nil, err
		}
		if raw != "" {
			_ = json.Unmarshal([]byte(raw), &r.Entries)
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

// SaveFolderPlaylists 批量写入新增或变更的文件夹歌单，并为本次扫描仍存在的歌单刷新 scan_id。
func (s *Store) SaveFolderPlaylists(ctx context.Context, scanID int64, changed []FolderPlaylistRow, seen []string) error {
	if len(changed) == 0 && len(seen) == 0 {
		return nil
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if len(changed) > 0 {
		stmt, err := tx.PrepareContext(ctx, `INSERT INTO folder_playlists(path, root, name, size, mtime_ms, entries_json, scan_id)
			VALUES (?, ?, ?, ?, ?, ?, ?)
			ON CONFLICT(path) DO UPDATE SET
				root = excluded.root,
				name = excluded.name,
				size = excluded.size,
				mtime_ms = excluded.mtime_ms,
				entries_json = excluded.entries_json,
				scan_id = excluded.scan_id`)
		if err != nil {
			return err
		}
		defer stmt.Close()
		for _, r := range changed {
			raw, err := json.Marshal(r.Entries)
			if err != nil {
				return err
			}
			if _, err := stmt.ExecContext(ctx, r.Path, r.Root, r.Name, r.Size, r.MTimeMS, string(raw), scanID); err != nil {
				return err
			}
		}
	}
	if len(seen) > 0 {
		stmt, err := tx.PrepareContext(ctx, `UPDATE folder_playlists SET scan_id = ? WHERE path = ?`)
		if err != nil {
			return err
		}
		defer stmt.Close()
		for _, p := range seen {
			if _, err := stmt.ExecContext(ctx, scanID, p); err != nil {
				return err
			}
		}
	}
	return tx.Commit()
}

// DropUnseenFolderPlaylists 删除指定根目录下在本次完整扫描中已消失的文件夹歌单。
func (s *Store) DropUnseenFolderPlaylists(ctx context.Context, scanID int64, root string) error {
	_, err := s.db.ExecContext(ctx, `DELETE FROM folder_playlists WHERE root = ? AND scan_id != ?`, root, scanID)
	return err
}

// DropFolderPlaylistsExceptRoots 删除不再存在的根目录对应的文件夹歌单。
func (s *Store) DropFolderPlaylistsExceptRoots(ctx context.Context, keep []string) error {
	if len(keep) == 0 {
		_, err := s.db.ExecContext(ctx, `DELETE FROM folder_playlists`)
		return err
	}
	placeholders := strings.Repeat("?,", len(keep))
	placeholders = placeholders[:len(placeholders)-1]
	args := make([]any, len(keep))
	for i, r := range keep {
		args[i] = r
	}
	_, err := s.db.ExecContext(ctx, `DELETE FROM folder_playlists WHERE root NOT IN (`+placeholders+`)`, args...)
	return err
}
