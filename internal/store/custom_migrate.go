package store

import (
	"context"
	"database/sql"
	"fmt"
	"strings"
	"time"
)

// 闹钟定制 schema 的迁移编号与名称。
//
// 定制迁移接在上游当前最大迁移号之后：v1.33 上游到 0039，因此这里是 0040。
// 同步上游若出现同号新迁移，把定制 SQL 顺延到新的末尾号并更新这两个常量，
// 必要时仿照 legacyCustomAlarmMigrations 增加按文件名认领的一次性逻辑。
// 0040 对应旧定制包的 0021~0024 四组闹钟扩展列、1.26 定制包占用的 0027，
// 以及 1.31 定制包占用的 0037。
const (
	customAlarmMigrationVersion = 40
	customAlarmMigrationName    = "0040_alarm_custom_rules.sql"
)

// legacyCustomAlarmMigrations 是早期定制包曾占用的迁移号及其文件名。
// 这些编号与上游 v1.23+ 的渠道/多用户迁移撞车。只有 schema_migrations 中的
// 文件名与这里完全一致时才认领并腾空版本号；上游自己的同号记录绝不能删除。
var legacyCustomAlarmMigrations = map[int]string{
	21: "0021_alarm_repeat.sql",
	22: "0022_alarm_nth_lunar.sql",
	23: "0023_alarm_month_days.sql",
	24: "0024_alarm_interval.sql",
	27: "0027_alarm_custom_rules.sql",
	37: "0037_alarm_custom_rules.sql",
}

// alarmCustomColumns 是闹钟定制功能需要的全部扩展列，与
// migrations/0040_alarm_custom_rules.sql 保持一致。
//
// 对已经存在 alarms 表的存量库（无论来自上游还是旧定制包），启动时按
// PRAGMA 检查后缺啥补啥，保证升级可重复执行、不因重复 ALTER 失败。
var alarmCustomColumns = []struct {
	name string
	ddl  string // 列类型与约束（不含列名）
}{
	{"skip_holiday", "INTEGER NOT NULL DEFAULT 0"},
	{"skip_weekend", "INTEGER NOT NULL DEFAULT 0"},
	{"month_day", "INTEGER NOT NULL DEFAULT 0"},
	{"max_runs", "INTEGER NOT NULL DEFAULT 0"},
	{"runs", "INTEGER NOT NULL DEFAULT 0"},
	{"nth", "INTEGER NOT NULL DEFAULT 0"},
	{"nth_weekday", "INTEGER NOT NULL DEFAULT 0"},
	{"lunar_month", "INTEGER NOT NULL DEFAULT 0"},
	{"lunar_day", "INTEGER NOT NULL DEFAULT 0"},
	{"lunar_leap", "INTEGER NOT NULL DEFAULT 0"},
	{"month_days", "TEXT NOT NULL DEFAULT ''"},
	{"month_last", "INTEGER NOT NULL DEFAULT 0"},
	{"interval", "INTEGER NOT NULL DEFAULT 1"},
}

func quoteIdent(name string) string {
	return `"` + strings.ReplaceAll(name, `"`, `""`) + `"`
}

func tableExists(ctx context.Context, db *sql.DB, table string) (bool, error) {
	var n int
	if err := db.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name=?`, table,
	).Scan(&n); err != nil {
		return false, err
	}
	return n > 0, nil
}

func alarmColumnExists(ctx context.Context, db *sql.DB, col string) (bool, error) {
	rows, err := db.QueryContext(ctx, `PRAGMA table_info(alarms)`)
	if err != nil {
		return false, err
	}
	defer rows.Close()
	for rows.Next() {
		var (
			cid      int
			name     string
			ctype    string
			notNull  int
			defaultV sql.NullString
			pk       int
		)
		if err := rows.Scan(&cid, &name, &ctype, &notNull, &defaultV, &pk); err != nil {
			return false, err
		}
		if strings.EqualFold(name, col) {
			return true, nil
		}
	}
	return false, rows.Err()
}

// repairLegacyCustomAlarms 在常规迁移循环之前处理闹钟定制 schema：
//
//   - 全新库（alarms 尚未由 0020 创建）：不做任何事，交给 0040 SQL 迁移。
//   - 存量库：幂等补齐定制列，并直接登记 0040，避免随后执行 0040 裸 ALTER。
//   - 若发现旧定制包占用的 0021~0024、0027 或 1.31 定制包占用的 0037 记录（按文件名确认），
//     删除这些版本行，把编号让还给上游迁移；列已经补齐，数据不受影响。
//
// 整个函数可重复执行；任何一步失败都会在下次启动时安全重试。
func (s *Store) repairLegacyCustomAlarms(ctx context.Context) error {
	exists, err := tableExists(ctx, s.db, "alarms")
	if err != nil {
		return fmt.Errorf("inspect alarms table: %w", err)
	}
	if !exists {
		return nil
	}

	for _, c := range alarmCustomColumns {
		ok, err := alarmColumnExists(ctx, s.db, c.name)
		if err != nil {
			return fmt.Errorf("inspect alarms.%s: %w", c.name, err)
		}
		if ok {
			continue
		}
		if _, err := s.db.ExecContext(ctx,
			fmt.Sprintf(`ALTER TABLE alarms ADD COLUMN %s %s`, quoteIdent(c.name), c.ddl),
		); err != nil {
			return fmt.Errorf("add alarms.%s: %w", c.name, err)
		}
	}

	rows, err := s.db.QueryContext(ctx,
		`SELECT version, name FROM schema_migrations WHERE version IN (21, 22, 23, 24, 27, 37)`)
	if err != nil {
		return fmt.Errorf("scan legacy migrations: %w", err)
	}
	type applied struct {
		version int
		name    string
	}
	var candidates []applied
	for rows.Next() {
		var m applied
		if err := rows.Scan(&m.version, &m.name); err != nil {
			_ = rows.Close()
			return err
		}
		candidates = append(candidates, m)
	}
	if err := rows.Close(); err != nil {
		return err
	}
	if err := rows.Err(); err != nil {
		return err
	}

	for _, m := range candidates {
		want, isLegacy := legacyCustomAlarmMigrations[m.version]
		if !isLegacy || m.name != want {
			// 上游自己的 0021~0024（如 0021_client_channel.sql），保持不动。
			continue
		}
		if _, err := s.db.ExecContext(ctx,
			`DELETE FROM schema_migrations WHERE version = ? AND name = ?`,
			m.version, m.name,
		); err != nil {
			return fmt.Errorf("reclaim migration %d (%s): %w", m.version, m.name, err)
		}
	}

	if _, err := s.db.ExecContext(ctx,
		`INSERT OR IGNORE INTO schema_migrations(version, name, applied_at) VALUES (?, ?, ?)`,
		customAlarmMigrationVersion, customAlarmMigrationName,
		time.Now().UTC().Format(time.RFC3339Nano),
	); err != nil {
		return fmt.Errorf("mark %s applied: %w", customAlarmMigrationName, err)
	}
	return nil
}
