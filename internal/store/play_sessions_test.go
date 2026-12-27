package store

import (
	"context"
	"database/sql"
	"errors"
	"path/filepath"
	"testing"
	"time"
)

// 从没有播放会话的旧库升级：原来的登录不受影响，马上能建会话，退出时一起清掉。
func TestUpgradeAddsPlaySessions(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	path := filepath.Join(t.TempDir(), "old.db")
	raw, err := sql.Open("sqlite", "file:"+path+"?_pragma=foreign_keys(ON)")
	if err != nil {
		t.Fatal(err)
	}
	raw.SetMaxOpenConns(1)
	old := &Store{db: raw, rd: raw}
	if _, err := raw.Exec(`CREATE TABLE schema_migrations (version INTEGER PRIMARY KEY, name TEXT NOT NULL, applied_at TEXT NOT NULL)`); err != nil {
		t.Fatal(err)
	}
	migs, err := loadMigrations()
	if err != nil {
		t.Fatal(err)
	}
	for _, m := range migs {
		if m.version < 34 {
			if err := old.apply(ctx, m); err != nil {
				t.Fatal(m.name, err)
			}
		}
	}
	if err := old.SetAdminCredential(ctx, AdminCredential{Hash: []byte("h"), Salt: []byte("s"), Iterations: 1}, false); err != nil {
		t.Fatal(err)
	}
	if err := old.CreateSession(ctx, "网页", time.Now().Add(time.Hour), "书房"); err != nil {
		t.Fatal(err)
	}
	if err := old.CreateClientDevice(ctx, ClientDevice{ID: "手机", UserID: 1, Name: "手机", Platform: "phone"}, []byte("x")); err != nil {
		t.Fatal(err)
	}
	raw.Close()

	s, err := Open(ctx, path)
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	for i, o := range []PlayOwner{WebOwner(1, "网页"), AppOwner(1, "手机")} {
		if _, _, err := s.AddPlaySession(ctx, PlaySession{ID: string(rune('a' + i)), Owner: o, CreateKey: "k", UsedMS: 1, List: []byte("x")}); err != nil {
			t.Fatal(o, err)
		}
	}
	if err := s.DeleteSession(ctx, "网页"); err != nil {
		t.Fatal(err)
	}
	if ids, err := s.AllPlaySessionIDs(ctx); err != nil || len(ids) != 1 || ids[0] != "b" {
		t.Fatal(ids, err)
	}
	if err := s.ResetAdmin(ctx); err != nil {
		t.Fatal(err)
	}
	var left int
	if err := s.rd.QueryRow(`SELECT (SELECT count(*) FROM play_sessions) + (SELECT count(*) FROM play_session_lists) + (SELECT count(*) FROM play_session_creates)`).Scan(&left); err != nil || left != 0 {
		t.Fatal("重置管理员后还有剩的", left, err)
	}
}

// 每天清理：很久没用的会话、已经没有会话的创建记录、很久以前删掉的歌都清掉，还用得着的留下。
func TestPruneKeepsWhatIsStillNeeded(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	s, err := Open(ctx, filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	if err := s.SetAdminCredential(ctx, AdminCredential{Hash: []byte("h"), Salt: []byte("s"), Iterations: 1}, false); err != nil {
		t.Fatal(err)
	}
	if err := s.CreateSession(ctx, "网页", time.Now().Add(time.Hour), "书房"); err != nil {
		t.Fatal(err)
	}
	me := WebOwner(1, "网页")
	for _, id := range []string{"在用", "没用"} {
		if _, _, err := s.AddPlaySession(ctx, PlaySession{ID: id, Owner: me, CreateKey: id, UsedMS: 1000, List: []byte("x")}); err != nil {
			t.Fatal(err)
		}
	}
	if err := s.TouchPlaySessions(ctx, map[string]int64{"在用": 9000, "早没了": 9000}); !errors.Is(err, ErrNotFound) {
		t.Fatal(err)
	}
	if err := s.TouchPlaySessions(ctx, map[string]int64{"在用": 3000}); err != nil { // 不会往回改
		t.Fatal(err)
	}
	if err := s.SaveTracks(ctx, 1, []TrackRow{{Path: "a", Title: "甲"}, {Path: "b", Title: "乙"}, {Path: "c", Title: "丙"}}, nil); err != nil {
		t.Fatal(err)
	}
	// 甲回来了；乙那里换成了别的歌；丙没回来。
	if err := errors.Join(s.DropTracks(ctx, []int64{1, 2, 3}), s.SaveTracks(ctx, 2, []TrackRow{{Path: "a", Title: "甲"}, {Path: "b", Title: "别的"}}, nil)); err != nil {
		t.Fatal(err)
	}
	if to, err := s.MovedTracks(ctx, []int64{1, 2, 3}); err != nil || len(to) != 1 || to[1] != 4 {
		t.Fatal(to, err)
	}
	if err := s.PrunePlaySessions(ctx, time.UnixMilli(5000)); err != nil {
		t.Fatal(err)
	}
	if to, _ := s.MovedTracks(ctx, []int64{1}); len(to) != 1 {
		t.Fatal("刚删的也清了")
	}
	if id, err := s.PlaySessionCreated(ctx, me, "在用"); id != "在用" || err != nil {
		t.Fatal(id, err)
	}
	if id, err := s.PlaySessionCreated(ctx, me, "没用"); id != "" || err != nil {
		t.Fatal("过期的创建记录还在", id, err)
	}
	if err := s.PrunePlaySessions(ctx, time.Now().Add(time.Hour)); err != nil {
		t.Fatal(err)
	}
	var left int
	if err := s.rd.QueryRow(`SELECT (SELECT count(*) FROM play_sessions) + (SELECT count(*) FROM play_session_creates) + (SELECT count(*) FROM lost_tracks)`).Scan(&left); err != nil || left != 0 {
		t.Fatal(left, err)
	}
}
