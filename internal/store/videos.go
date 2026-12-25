package store

import (
	"context"
	"database/sql"
)

// VideoRow.Head 的取值。
const (
	HeadUnread  = 0
	HeadRead    = 1
	HeadBroken  = 2 // 损坏，或者是读不懂的封装
	HeadSkipped = 3 // 在网盘上，不去打开
)

// VideoRow 是扫描时见到的一个视频文件。
type VideoRow struct {
	ID         int64
	Path       string // 曲库路径；以 / 开头的是「MV 文件夹」里的完整路径
	Root       string
	Size       int64
	MTimeMS    int64
	Container  string
	Head       int
	Video      string
	Audio      string
	Width      int
	Height     int
	DurationMS int64
}

// Videos 读出全部视频，按编号排列。
func (s *Store) Videos(ctx context.Context) ([]VideoRow, error) {
	rows, err := s.rd.QueryContext(ctx, `SELECT id, path, root, size, mtime_ms, container, head, video, audio, width, height, duration_ms FROM videos ORDER BY id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []VideoRow
	for rows.Next() {
		var v VideoRow
		if err := rows.Scan(&v.ID, &v.Path, &v.Root, &v.Size, &v.MTimeMS, &v.Container, &v.Head, &v.Video, &v.Audio, &v.Width, &v.Height, &v.DurationMS); err != nil {
			return nil, err
		}
		out = append(out, v)
	}
	return out, rows.Err()
}

// SaveVideos 存下新的或变过的视频，文件头等着重新读。
func (s *Store) SaveVideos(ctx context.Context, vs []VideoRow) error {
	return s.eachTx(ctx, len(vs), `INSERT INTO videos(path, root, size, mtime_ms, container) VALUES (?,?,?,?,?)
		ON CONFLICT(path) DO UPDATE SET root=excluded.root, size=excluded.size, mtime_ms=excluded.mtime_ms, container=excluded.container,
		head=0, video='', audio='', width=0, height=0, duration_ms=0`, func(i int) []any {
		v := vs[i]
		return []any{v.Path, v.Root, v.Size, v.MTimeMS, v.Container}
	})
}

// SaveVideoHeads 存下读到的文件头。读的时候文件又换了的，留给下次。
func (s *Store) SaveVideoHeads(ctx context.Context, vs []VideoRow) error {
	return s.eachTx(ctx, len(vs), `UPDATE videos SET head=?, container=?, video=?, audio=?, width=?, height=?, duration_ms=? WHERE id=? AND size=? AND mtime_ms=?`, func(i int) []any {
		v := vs[i]
		return []any{v.Head, v.Container, v.Video, v.Audio, v.Width, v.Height, v.DurationMS, v.ID, v.Size, v.MTimeMS}
	})
}

// DropVideos 删掉不在了的视频。管理员的选择留着，文件回来后照旧。
func (s *Store) DropVideos(ctx context.Context, ids []int64) error {
	return s.eachTx(ctx, len(ids), `DELETE FROM videos WHERE id = ?`, func(i int) []any { return []any{ids[i]} })
}

// DropVideoRoot 删掉一个文件夹里的全部视频。
func (s *Store) DropVideoRoot(ctx context.Context, root string) error {
	_, err := s.db.ExecContext(ctx, `DELETE FROM videos WHERE root = ?`, root)
	return err
}

// eachTx 在一个事务里把同一条语句执行 n 次；n 为 0 时什么也不写。
func (s *Store) eachTx(ctx context.Context, n int, query string, args func(int) []any) error {
	if n == 0 {
		return nil
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	var stmt *sql.Stmt
	if stmt, err = tx.PrepareContext(ctx, query); err != nil {
		return err
	}
	defer stmt.Close()
	for i := range n {
		if _, err := stmt.ExecContext(ctx, args(i)...); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// MVChoices 是管理员的选择：歌曲身份 → 视频身份，空串表示不要。
func (s *Store) MVChoices(ctx context.Context) (map[string]string, error) {
	rows, err := s.rd.QueryContext(ctx, `SELECT song, video FROM mv_choices`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]string{}
	for rows.Next() {
		var song, video string
		if err := rows.Scan(&song, &video); err != nil {
			return nil, err
		}
		out[song] = video
	}
	return out, rows.Err()
}

// SetMVChoice 记下 songs[0] 的选择；songs 是同一首歌在各处的身份，旧选择一起清掉。video 为 nil：恢复自动。
func (s *Store) SetMVChoice(ctx context.Context, songs []string, video *string) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for _, song := range songs {
		if _, err := tx.ExecContext(ctx, `DELETE FROM mv_choices WHERE song = ?`, song); err != nil {
			return err
		}
	}
	if video != nil {
		if _, err := tx.ExecContext(ctx, `INSERT INTO mv_choices(song, video) VALUES (?, ?)`, songs[0], *video); err != nil {
			return err
		}
	}
	return tx.Commit()
}
