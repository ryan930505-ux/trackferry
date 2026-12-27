package store

import (
	"context"
	"database/sql"
	"path/filepath"
	"testing"
)

func newRepairStore(t *testing.T) (*Store, context.Context) {
	t.Helper()
	db, err := sql.Open("sqlite", filepath.Join(t.TempDir(), "repair.db"))
	if err != nil {
		t.Fatalf("open sqlite: %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })
	ctx := context.Background()
	if _, err := db.ExecContext(ctx, `CREATE TABLE schema_migrations (
		version INTEGER PRIMARY KEY,
		name TEXT NOT NULL,
		applied_at TEXT NOT NULL
	)`); err != nil {
		t.Fatalf("create schema_migrations: %v", err)
	}
	return &Store{db: db, rd: db}, ctx
}

func mustExec(t *testing.T, ctx context.Context, s *Store, q string, args ...any) {
	t.Helper()
	if _, err := s.db.ExecContext(ctx, q, args...); err != nil {
		t.Fatalf("exec %q: %v", q, err)
	}
}

func migrationCount(t *testing.T, ctx context.Context, s *Store, where string, args ...any) int {
	t.Helper()
	var n int
	if err := s.db.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM schema_migrations WHERE `+where, args...).Scan(&n); err != nil {
		t.Fatalf("count migrations: %v", err)
	}
	return n
}

func TestRepairLegacyCustomAlarms_ReclaimsOldVersions(t *testing.T) {
	s, ctx := newRepairStore(t)
	mustExec(t, ctx, s, `CREATE TABLE alarms (
		id INTEGER PRIMARY KEY, device_id TEXT NOT NULL, hour INTEGER, minute INTEGER)`)
	mustExec(t, ctx, s,
		`INSERT INTO schema_migrations(version,name,applied_at) VALUES (20,'0020_cover_and_alarms.sql','')`)
	for v, name := range legacyCustomAlarmMigrations {
		mustExec(t, ctx, s,
			`INSERT INTO schema_migrations(version,name,applied_at) VALUES (?,?, '')`, v, name)
	}

	if err := s.repairLegacyCustomAlarms(ctx); err != nil {
		t.Fatalf("repair: %v", err)
	}

	for _, c := range alarmCustomColumns {
		ok, err := alarmColumnExists(ctx, s.db, c.name)
		if err != nil {
			t.Fatalf("column %s: %v", c.name, err)
		}
		if !ok {
			t.Errorf("expected column alarms.%s to be added", c.name)
		}
	}
	for v, name := range legacyCustomAlarmMigrations {
		if n := migrationCount(t, ctx, s, "version=? AND name=?", v, name); n != 0 {
			t.Errorf("legacy migration %d (%s) should be reclaimed, count=%d", v, name, n)
		}
	}
	if n := migrationCount(t, ctx, s, "version=20"); n != 1 {
		t.Errorf("unrelated migration 0020 must remain, count=%d", n)
	}
	if n := migrationCount(t, ctx, s, "version=? AND name=?",
		customAlarmMigrationVersion, customAlarmMigrationName); n != 1 {
		t.Errorf("custom migration 0040 should be marked once, count=%d", n)
	}

	// 幂等：再跑一次不报错，0040 仍只有一行，列不重复添加。
	if err := s.repairLegacyCustomAlarms(ctx); err != nil {
		t.Fatalf("second repair: %v", err)
	}
	if n := migrationCount(t, ctx, s, "version=?", customAlarmMigrationVersion); n != 1 {
		t.Errorf("0040 should remain exactly one row after rerun, count=%d", n)
	}
}

func TestRepairLegacyCustomAlarms_KeepsUpstreamVersions(t *testing.T) {
	s, ctx := newRepairStore(t)
	mustExec(t, ctx, s, `CREATE TABLE alarms (
		id INTEGER PRIMARY KEY, device_id TEXT NOT NULL, hour INTEGER, minute INTEGER)`)
	mustExec(t, ctx, s,
		`INSERT INTO schema_migrations(version,name,applied_at) VALUES
		 (21,'0021_client_channel.sql',''),
		 (22,'0022_users.sql','')`)

	if err := s.repairLegacyCustomAlarms(ctx); err != nil {
		t.Fatalf("repair: %v", err)
	}

	if n := migrationCount(t, ctx, s, "version=21 AND name='0021_client_channel.sql'"); n != 1 {
		t.Errorf("upstream 0021 record must be kept, count=%d", n)
	}
	if n := migrationCount(t, ctx, s, "version=22 AND name='0022_users.sql'"); n != 1 {
		t.Errorf("upstream 0022 record must be kept, count=%d", n)
	}
	for _, c := range alarmCustomColumns {
		ok, err := alarmColumnExists(ctx, s.db, c.name)
		if err != nil || !ok {
			t.Errorf("expected column alarms.%s (ok=%v err=%v)", c.name, ok, err)
		}
	}
	if n := migrationCount(t, ctx, s, "version=?", customAlarmMigrationVersion); n != 1 {
		t.Errorf("0040 should be marked for existing alarm table, count=%d", n)
	}
}

func TestRepairLegacyCustomAlarms_FreshDatabaseNoAlarms(t *testing.T) {
	s, ctx := newRepairStore(t)
	// 全新库：0020 尚未执行，alarms 表不存在。
	if err := s.repairLegacyCustomAlarms(ctx); err != nil {
		t.Fatalf("repair without alarms table: %v", err)
	}
	if n := migrationCount(t, ctx, s, "version=?", customAlarmMigrationVersion); n != 0 {
		t.Errorf("0040 must not be marked before 0020 creates alarms, count=%d", n)
	}
}

func TestMigrateUpgrades131CustomMigration37(t *testing.T) {
	s, ctx := newRepairStore(t)
	migs, err := loadMigrations()
	if err != nil {
		t.Fatal(err)
	}
	for _, m := range migs {
		if m.version > 36 {
			continue
		}
		if err := s.apply(ctx, m); err != nil {
			t.Fatalf("apply baseline migration %s: %v", m.name, err)
		}
	}

	// 模拟 1.31.1：闹钟定制列由启动修复补齐，版本表占用 37。
	mustExec(t, ctx, s,
		`INSERT INTO schema_migrations(version,name,applied_at) VALUES (37,'0037_alarm_custom_rules.sql','')`)

	if err := s.migrate(ctx); err != nil {
		t.Fatalf("migrate from custom 1.31.1: %v", err)
	}

	if n := migrationCount(t, ctx, s,
		"version=37 AND name='0037_alarm_custom_rules.sql'"); n != 0 {
		t.Errorf("old custom 0037 row should be reclaimed, count=%d", n)
	}
	if n := migrationCount(t, ctx, s,
		"version=37 AND name='0037_feiniu_cue.sql'"); n != 1 {
		t.Errorf("upstream 0037 should be applied, count=%d", n)
	}
	for _, v := range []int{38, 39, customAlarmMigrationVersion} {
		if n := migrationCount(t, ctx, s, "version=?", v); n != 1 {
			t.Errorf("migration %d should be applied exactly once, count=%d", v, n)
		}
	}
	for _, c := range alarmCustomColumns {
		ok, err := alarmColumnExists(ctx, s.db, c.name)
		if err != nil || !ok {
			t.Fatalf("alarms.%s missing after upgrade (ok=%v err=%v)", c.name, ok, err)
		}
	}
	version, err := s.SchemaVersion(ctx)
	if err != nil || version != customAlarmMigrationVersion {
		t.Fatalf("schema version = %d, %v; want %d", version, err, customAlarmMigrationVersion)
	}

	// 再次启动必须幂等，不能重复执行上游迁移或定制迁移。
	if err := s.migrate(ctx); err != nil {
		t.Fatalf("rerun migrate: %v", err)
	}
	for _, v := range []int{37, 38, 39, customAlarmMigrationVersion} {
		if n := migrationCount(t, ctx, s, "version=?", v); n != 1 {
			t.Errorf("migration %d should remain one row after rerun, count=%d", v, n)
		}
	}
}
