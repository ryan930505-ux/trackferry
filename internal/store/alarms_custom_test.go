package store

import (
	"testing"
	"time"
)

func TestAlarmMultiDeviceAndRulesRoundTrip(t *testing.T) {
	s, ctx := newRepairStore(t)
	// 该测试需要完整 alarms 表（含上游 created_by 与全部定制列），直接跑 0020+0022+0027。
	if err := s.migrate(ctx); err != nil {
		t.Fatalf("migrate: %v", err)
	}

	in := Alarm{
		Name:         "早安音乐",
		Enabled:      true,
		DeviceIDs:    []string{"dev-a", "dev-b", "dev-a"}, // 去重
		Hour:         8,
		Minute:       30,
		RepeatKind:   "monthly_day",
		MonthDays:    []int{1, 15, 32}, // 非法日号被过滤
		MonthLast:    false,
		Interval:     2,
		MaxRuns:      10,
		Nth:          1,
		NthWeekday:   1,
		LunarMonth:   0,
		LunarDay:     0,
		SourceKind:   "track",
		EndMode:      "once",
		EndValue:     1,
		ConflictMode: "skip",
		CreatedBy:    7,
	}
	created, err := s.CreateAlarm(ctx, in, time.Now())
	if err != nil {
		t.Fatalf("CreateAlarm: %v", err)
	}
	if created.DeviceID != "dev-a" {
		t.Errorf("primary DeviceID = %q, want dev-a", created.DeviceID)
	}
	if got := created.DeviceIDs; len(got) != 2 || got[0] != "dev-a" || got[1] != "dev-b" {
		t.Errorf("DeviceIDs = %v, want [dev-a dev-b]", got)
	}
	if got := created.MonthDays; len(got) != 2 || got[0] != 1 || got[1] != 15 {
		t.Errorf("MonthDays = %v, want [1 15]", got)
	}
	if created.Interval != 2 || created.MaxRuns != 10 || created.Nth != 1 || created.NthWeekday != 1 {
		t.Errorf("rules not persisted: %+v", created)
	}
	if created.CreatedBy != 7 {
		t.Errorf("CreatedBy = %d, want 7", created.CreatedBy)
	}

	// 更新为单设备 + 月末规则，确认 CSV 覆盖写与 created_by 不变。
	created.DeviceIDs = []string{"dev-c"}
	created.MonthDays = nil
	created.MonthLast = true
	updated, err := s.UpdateAlarm(ctx, created, time.Now())
	if err != nil {
		t.Fatalf("UpdateAlarm: %v", err)
	}
	if updated.DeviceID != "dev-c" || len(updated.DeviceIDs) != 1 {
		t.Errorf("after update devices = %q / %v, want dev-c only", updated.DeviceID, updated.DeviceIDs)
	}
	if !updated.MonthLast {
		t.Errorf("MonthLast should be true")
	}
	if updated.CreatedBy != 7 {
		t.Errorf("CreatedBy changed by update: %d, want 7", updated.CreatedBy)
	}

	// 计数与停用。
	n, err := s.IncrementAlarmRun(ctx, created.ID)
	if err != nil || n != 1 {
		t.Fatalf("IncrementAlarmRun = %d, %v; want 1", n, err)
	}
	if err := s.DisableAlarm(ctx, created.ID); err != nil {
		t.Fatalf("DisableAlarm: %v", err)
	}
	disabled, _ := s.Alarm(ctx, created.ID)
	if disabled.Enabled {
		t.Errorf("alarm should be disabled")
	}
}

func TestAlarmLegacySingleDeviceFallback(t *testing.T) {
	s, ctx := newRepairStore(t)
	if err := s.migrate(ctx); err != nil {
		t.Fatalf("migrate: %v", err)
	}
	// 老数据只有单值 device_id，没有 device_ids 数组。
	a, err := s.CreateAlarm(ctx, Alarm{
		Name: "old", DeviceID: "solo", Hour: 7, Minute: 0,
		RepeatKind: "daily", SourceKind: "track", EndMode: "once", EndValue: 1,
	}, time.Now())
	if err != nil {
		t.Fatalf("CreateAlarm: %v", err)
	}
	if a.DeviceID != "solo" || len(a.DeviceIDs) != 1 || a.DeviceIDs[0] != "solo" {
		t.Errorf("legacy fallback wrong: %q %v", a.DeviceID, a.DeviceIDs)
	}
}
