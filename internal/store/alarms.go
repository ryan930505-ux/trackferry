package store

import (
	"context"
	"database/sql"
	"errors"
	"strconv"
	"strings"
	"time"
)

// Alarm 表示一条服务端音乐闹钟 / 定时播单规则。
type Alarm struct {
	ID            int64    `json:"id"`
	Name          string   `json:"name"`
	Enabled       bool     `json:"enabled"`
	DeviceID      string   `json:"device_id"`  // 兼容单值：首台音箱；多选时以 DeviceIDs 为准
	DeviceIDs     []string `json:"device_ids"` // 目标音箱多选（可多台），落库为 device_id 列里的 CSV
	Hour          int      `json:"hour"`
	Minute        int      `json:"minute"`
	RepeatKind    string   `json:"repeat_kind"` // once | daily | weekly | workweek | monthly_day | monthly_nth | monthly_last | lunar_year | lunar_month | cn_workday | cn_restday | cn_holiday
	WeekdaysMask  int      `json:"weekdays_mask"`
	SkipHoliday   bool     `json:"skip_holiday"` // 法定节假日当天不响
	SkipWeekend   bool     `json:"skip_weekend"` // 双休日当天不响
	MonthDay      int      `json:"month_day"`    // 旧版单几号（1..31），兼容老数据；新规则看 MonthDays/MonthLast
	MonthDays     []int    `json:"month_days"`   // monthly_day：每月多选几号（1..31）
	MonthLast     bool     `json:"month_last"`   // 每月最后一天
	Interval      int      `json:"interval"`     // 步长：每 N 天/周/月/年（1 表示不间隔）
	MaxRuns       int      `json:"max_runs"`     // 响满 N 次后自动停，0 不限
	Runs          int      `json:"runs"`         // 已响次数（MaxRuns 用）
	Nth           int      `json:"nth"`          // monthly_nth：当月第几个周几（1..5，5 可表示最后一个）
	NthWeekday    int      `json:"nth_weekday"`  // monthly_nth：周几（0=周日..6=周六）
	LunarMonth    int      `json:"lunar_month"`  // 农历月（1..12）
	LunarDay      int      `json:"lunar_day"`    // 农历日（1..30）
	LunarLeap     bool     `json:"lunar_leap"`   // 是否闰月
	SourceKind    string   `json:"source_kind"`  // track | online | list | favorites | chart
	SourceRef     string   `json:"source_ref"`   // JSON
	SourceLabel   string   `json:"source_label"`
	Shuffle       bool     `json:"shuffle"`
	EndMode       string   `json:"end_mode"`  // once | repeat_count | duration
	EndValue      int      `json:"end_value"` // 次数或分钟数
	Volume        int      `json:"volume"`    // 0 沿用当前音量，1-100 指定音量
	RestoreVolume bool     `json:"restore_volume"`
	ConflictMode  string   `json:"conflict_mode"` // interrupt | skip
	FallbackTone  bool     `json:"fallback_tone"`
	LastRunAt     string   `json:"last_run_at,omitempty"`
	LastStatus    string   `json:"last_status,omitempty"` // "" | ok | skipped | failed | stopped
	LastError     string   `json:"last_error,omitempty"`
	CreatedBy     int64    `json:"created_by,omitempty"` // 上游多用户：创建人，仅用于显示/授权，不参与调度
	CreatedAt     string   `json:"created_at,omitempty"`
	UpdatedAt     string   `json:"updated_at,omitempty"`
}

// alarmCols 的列顺序必须与 scanAlarm 的 Scan 顺序严格一致。
const alarmCols = `id, name, enabled, device_id, hour, minute, repeat_kind, weekdays_mask,
	skip_holiday, skip_weekend, month_day, month_days, month_last, interval, max_runs, runs,
	nth, nth_weekday, lunar_month, lunar_day, lunar_leap,
	source_kind, source_ref, source_label, shuffle, end_mode, end_value,
	volume, restore_volume, conflict_mode, fallback_tone,
	last_run_at, last_status, last_error, created_by, created_at, updated_at`

func scanAlarm(r scanner) (Alarm, error) {
	var a Alarm
	var en, sh, rv, fb, hd, sw, md, ml, iv, mr, runs, nth, nthWd, lm, ld, leap int
	var mdRaw string
	err := r.Scan(
		&a.ID, &a.Name, &en, &a.DeviceID, &a.Hour, &a.Minute, &a.RepeatKind, &a.WeekdaysMask,
		&hd, &sw, &md, &mdRaw, &ml, &iv, &mr, &runs,
		&nth, &nthWd, &lm, &ld, &leap,
		&a.SourceKind, &a.SourceRef, &a.SourceLabel, &sh, &a.EndMode, &a.EndValue,
		&a.Volume, &rv, &a.ConflictMode, &fb,
		&a.LastRunAt, &a.LastStatus, &a.LastError, &a.CreatedBy, &a.CreatedAt, &a.UpdatedAt,
	)
	if err != nil {
		return a, err
	}
	a.Enabled = en == 1
	a.Shuffle = sh == 1
	a.RestoreVolume = rv == 1
	a.FallbackTone = fb == 1
	a.SkipHoliday = hd == 1
	a.SkipWeekend = sw == 1
	a.MonthDay = md
	a.MonthDays = parseCSVInts(mdRaw)
	if len(a.MonthDays) == 0 && md >= 1 && md <= 31 {
		a.MonthDays = []int{md}
	}
	a.MonthLast = ml == 1
	a.Interval = iv
	if a.Interval < 1 {
		a.Interval = 1
	}
	a.MaxRuns = mr
	a.Runs = runs
	a.Nth = nth
	a.NthWeekday = nthWd
	a.LunarMonth = lm
	a.LunarDay = ld
	a.LunarLeap = leap == 1
	a.DeviceIDs = normalizeDeviceIDs(a.DeviceID)
	if len(a.DeviceIDs) > 0 {
		a.DeviceID = a.DeviceIDs[0]
	}
	return a, nil
}

// normalizeDeviceIDs 把逗号分隔的设备 ID 串去空去重，保持出现顺序。
func normalizeDeviceIDs(raw string) []string {
	out := []string{}
	seen := map[string]bool{}
	for _, part := range strings.Split(raw, ",") {
		part = strings.TrimSpace(part)
		if part == "" || seen[part] {
			continue
		}
		seen[part] = true
		out = append(out, part)
	}
	return out
}

// NormalizeDevices 以 device_ids 为准回填单值 device_id，去空去重；device_ids 为空时回退到 device_id。
// 新建、更新与导入备份前调用，保证落库的 device_id 列存的是逗号分隔的多选 ID。
func (a *Alarm) NormalizeDevices() {
	ids := normalizeDeviceIDs(strings.Join(a.DeviceIDs, ","))
	if len(ids) == 0 {
		ids = normalizeDeviceIDs(a.DeviceID)
	}
	a.DeviceIDs = ids
	if len(ids) > 0 {
		a.DeviceID = ids[0]
	} else {
		a.DeviceID = ""
	}
}

// parseCSVInts 解析逗号分隔的日号，忽略空项与非法值。
func parseCSVInts(raw string) []int {
	out := []int{}
	for _, part := range strings.Split(raw, ",") {
		part = strings.TrimSpace(part)
		if part == "" {
			continue
		}
		n, err := strconv.Atoi(part)
		if err != nil || n < 1 || n > 31 {
			continue
		}
		out = append(out, n)
	}
	return out
}

// monthDaysCSV 把多选日号拼成逗号分隔字符串。
func monthDaysCSV(days []int) string {
	parts := make([]string, 0, len(days))
	for _, d := range days {
		if d >= 1 && d <= 31 {
			parts = append(parts, strconv.Itoa(d))
		}
	}
	return strings.Join(parts, ",")
}

func boolInt(b bool) int {
	if b {
		return 1
	}
	return 0
}

// Alarms 返回所有音乐闹钟，按时间升序排列。
func (s *Store) Alarms(ctx context.Context) ([]Alarm, error) {
	rows, err := s.rd.QueryContext(ctx, `SELECT `+alarmCols+` FROM alarms ORDER BY hour, minute, id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Alarm{}
	for rows.Next() {
		a, err := scanAlarm(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, a)
	}
	return out, rows.Err()
}

// Alarm 返回指定 ID 的音乐闹钟。
func (s *Store) Alarm(ctx context.Context, id int64) (Alarm, error) {
	a, err := scanAlarm(s.rd.QueryRowContext(ctx, `SELECT `+alarmCols+` FROM alarms WHERE id = ?`, id))
	if errors.Is(err, sql.ErrNoRows) {
		return a, ErrNotFound
	}
	return a, err
}

// CreateAlarm 创建一条音乐闹钟。
func (s *Store) CreateAlarm(ctx context.Context, a Alarm, now time.Time) (Alarm, error) {
	a.NormalizeDevices()
	at := ts(now)
	createdBy := a.CreatedBy
	if createdBy <= 0 {
		createdBy = 1
	}
	res, err := s.db.ExecContext(ctx, `INSERT INTO alarms(
		name, enabled, device_id, hour, minute, repeat_kind, weekdays_mask,
		skip_holiday, skip_weekend, month_day, month_days, month_last, interval, max_runs, runs,
		nth, nth_weekday, lunar_month, lunar_day, lunar_leap,
		source_kind, source_ref, source_label, shuffle, end_mode, end_value,
		volume, restore_volume, conflict_mode, fallback_tone,
		last_run_at, last_status, last_error, created_by, created_at, updated_at
	) VALUES (
		?,?,?,?,?,?,?,
		?,?,?,?,?,?,?,?,
		?,?,?,?,?,
		?,?,?,?,?,?,
		?,?,?,?,
		?,?,?,?,?,?
	)`,
		a.Name, boolInt(a.Enabled), strings.Join(a.DeviceIDs, ","), a.Hour, a.Minute, a.RepeatKind, a.WeekdaysMask,
		boolInt(a.SkipHoliday), boolInt(a.SkipWeekend), a.MonthDay, monthDaysCSV(a.MonthDays), boolInt(a.MonthLast), a.Interval, a.MaxRuns, 0,
		a.Nth, a.NthWeekday, a.LunarMonth, a.LunarDay, boolInt(a.LunarLeap),
		a.SourceKind, a.SourceRef, a.SourceLabel, boolInt(a.Shuffle), a.EndMode, a.EndValue,
		a.Volume, boolInt(a.RestoreVolume), a.ConflictMode, boolInt(a.FallbackTone),
		"", "", "", createdBy, at, at,
	)
	if err != nil {
		return Alarm{}, err
	}
	id, _ := res.LastInsertId()
	return s.Alarm(ctx, id)
}

// UpdateAlarm 更新一条音乐闹钟的配置（不改变 created_by 归属与已响次数 runs）。
func (s *Store) UpdateAlarm(ctx context.Context, a Alarm, now time.Time) (Alarm, error) {
	a.NormalizeDevices()
	res, err := s.db.ExecContext(ctx, `UPDATE alarms SET
		name = ?, enabled = ?, device_id = ?, hour = ?, minute = ?, repeat_kind = ?, weekdays_mask = ?,
		skip_holiday = ?, skip_weekend = ?, month_day = ?, month_days = ?, month_last = ?, interval = ?, max_runs = ?,
		nth = ?, nth_weekday = ?, lunar_month = ?, lunar_day = ?, lunar_leap = ?,
		source_kind = ?, source_ref = ?, source_label = ?, shuffle = ?, end_mode = ?, end_value = ?,
		volume = ?, restore_volume = ?, conflict_mode = ?, fallback_tone = ?, updated_at = ?
		WHERE id = ?`,
		a.Name, boolInt(a.Enabled), strings.Join(a.DeviceIDs, ","), a.Hour, a.Minute, a.RepeatKind, a.WeekdaysMask,
		boolInt(a.SkipHoliday), boolInt(a.SkipWeekend), a.MonthDay, monthDaysCSV(a.MonthDays), boolInt(a.MonthLast), a.Interval, a.MaxRuns,
		a.Nth, a.NthWeekday, a.LunarMonth, a.LunarDay, boolInt(a.LunarLeap),
		a.SourceKind, a.SourceRef, a.SourceLabel, boolInt(a.Shuffle), a.EndMode, a.EndValue,
		a.Volume, boolInt(a.RestoreVolume), a.ConflictMode, boolInt(a.FallbackTone), ts(now), a.ID,
	)
	if err != nil {
		return Alarm{}, err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return Alarm{}, ErrNotFound
	}
	return s.Alarm(ctx, a.ID)
}

// DeleteAlarm 删除一条音乐闹钟。
func (s *Store) DeleteAlarm(ctx context.Context, id int64) error {
	res, err := s.db.ExecContext(ctx, `DELETE FROM alarms WHERE id = ?`, id)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

// RecordAlarmRun 记录闹钟最近一次执行结果；disableOnce 为 true 时自动关闭单次闹钟。
func (s *Store) RecordAlarmRun(ctx context.Context, id int64, at time.Time, status, errMsg string, disableOnce bool) error {
	if disableOnce {
		_, err := s.db.ExecContext(ctx, `UPDATE alarms SET last_run_at = ?, last_status = ?, last_error = ?, enabled = 0, updated_at = ? WHERE id = ?`,
			ts(at), status, errMsg, ts(at), id)
		return err
	}
	_, err := s.db.ExecContext(ctx, `UPDATE alarms SET last_run_at = ?, last_status = ?, last_error = ?, updated_at = ? WHERE id = ?`,
		ts(at), status, errMsg, ts(at), id)
	return err
}

// IncrementAlarmRun 累加一次响铃计数；返回累加后的次数。
func (s *Store) IncrementAlarmRun(ctx context.Context, id int64) (int, error) {
	res, err := s.db.ExecContext(ctx, `UPDATE alarms SET runs = runs + 1, updated_at = ? WHERE id = ?`, ts(time.Now()), id)
	if err != nil {
		return 0, err
	}
	_ = res
	var runs int
	if err := s.db.QueryRowContext(ctx, `SELECT runs FROM alarms WHERE id = ?`, id).Scan(&runs); err != nil {
		return 0, err
	}
	return runs, nil
}

// DisableAlarm 关闭一条闹钟（响满次数后自动停）。
func (s *Store) DisableAlarm(ctx context.Context, id int64) error {
	_, err := s.db.ExecContext(ctx, `UPDATE alarms SET enabled = 0, updated_at = ? WHERE id = ?`, ts(time.Now()), id)
	return err
}
