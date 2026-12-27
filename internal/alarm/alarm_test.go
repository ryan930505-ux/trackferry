package alarm

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"trackferry/internal/intent"
	"trackferry/internal/store"
	"trackferry/internal/takeover"
)

// mkRule 用最简单的规则构造测试匹配条件。
func mkRule(kind string) Rule { return Rule{Kind: kind} }

// fixture2026 是测试用的一小段放假安排（与来源同样的 JSON 格式）。
const fixture2026 = `{"year":2026,"days":[
{"name":"元旦","date":"2026-01-01","isOffDay":true},
{"name":"元旦","date":"2026-01-02","isOffDay":true},
{"name":"元旦","date":"2026-01-03","isOffDay":true},
{"name":"元旦","date":"2026-01-04","isOffDay":false}]}`

func TestCalendarWorkdayHolidayAndPreview(t *testing.T) {
	t.Parallel()
	cal := NewCalendar("")
	if err := cal.Load(2026, []byte(fixture2026)); err != nil {
		t.Fatal(err)
	}
	loc := time.FixedZone("CST", 8*3600)

	// 2026-01-01 元旦放假，不是法定工作日，是法定节假日和休息日
	ny := time.Date(2026, 1, 1, 7, 30, 0, 0, loc)
	if ok, _, known := cal.Matches(ny, mkRule(RepeatCNWorkday)); !known || ok {
		t.Fatalf("2026-01-01 不应命中法定工作日")
	}
	if ok, note, known := cal.Matches(ny, mkRule(RepeatCNHoliday)); !known || !ok || note != "元旦" {
		t.Fatalf("2026-01-01 应命中元旦节假日，实际 ok=%v note=%q", ok, note)
	}

	// 2026-01-04 周日调休补班，应命中法定工作日，不命中休息日
	makeup := time.Date(2026, 1, 4, 7, 30, 0, 0, loc)
	if ok, note, known := cal.Matches(makeup, mkRule(RepeatCNWorkday)); !known || !ok || note == "" {
		t.Fatalf("2026-01-04 调休补班应命中法定工作日，实际 ok=%v note=%q", ok, note)
	}
	if ok, _, _ := cal.Matches(makeup, mkRule(RepeatCNRestday)); ok {
		t.Fatalf("2026-01-04 调休补班不应命中休息日")
	}

	// 预览接下来 3 次工作日响铃（从 2026-01-01 07:00 开始：应跳过 1/1、1/2、1/3，首日为 1/4 调休补班）
	items, warn := cal.PreviewNext(time.Date(2026, 1, 1, 7, 0, 0, 0, loc), 7, 30, mkRule(RepeatCNWorkday), 3)
	if warn != "" || len(items) != 3 {
		t.Fatalf("预览结果异常 items=%+v warn=%q", items, warn)
	}
	if items[0].Date != "2026-01-04" || items[1].Date != "2026-01-05" || items[2].Date != "2026-01-06" {
		t.Fatalf("预览日期不符合调休规则：%+v", items)
	}
}

func TestAlarmDismissByVoiceAndConflictSkip(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()

	_, _ = st.SyncDevices(ctx, []store.DiscoveredDevice{{DeviceID: "d1", Name: "卧室", Hardware: "LX06"}}, time.Now())
	created, err := st.CreateAlarm(ctx, store.Alarm{
		Name:         "早安",
		Enabled:      true,
		DeviceID:     "d1",
		Hour:         7,
		Minute:       30,
		RepeatKind:   RepeatWeekdays,
		WeekdaysMask: 0b1111111,
		SourceKind:   "favorites",
		SourceRef:    "{}",
		EndMode:      "once",
		EndValue:     1,
		ConflictMode: "interrupt",
	}, time.Now())
	if err != nil {
		t.Fatal(err)
	}

	svc := NewService(st, NewCalendar(""), nil)
	started := make(chan struct{}, 1)
	stopped := make(chan struct{}, 1)
	svc.StopDevice = func(context.Context, string) {
		select {
		case stopped <- struct{}{}:
		default:
		}
	}
	svc.Play = func(ctx context.Context, a store.Alarm, d store.Device, _ int, _ time.Duration, onEnd func(takeover.End)) (string, error) {
		started <- struct{}{}
		<-ctx.Done()
		onEnd(takeover.EndOther)
		return "测试曲目", nil
	}

	if err := svc.Test(ctx, created.ID); err != nil {
		t.Fatal(err)
	}
	<-started
	if !svc.IsRinging("d1") {
		t.Fatal("响铃中 IsRinging 应为 true")
	}
	if !intent.IsAlarmDismiss("小爱同学关闭闹钟") {
		t.Fatal("IsAlarmDismiss 应识别关闭闹钟")
	}
	if !svc.DismissByVoice("d1") {
		t.Fatal("语音关闭闹钟应返回 true")
	}
	<-stopped
	if svc.IsRinging("d1") {
		t.Fatal("关闭后 IsRinging 应为 false")
	}
}

func TestCalendarUnknownYearFallsBackToPlainWeek(t *testing.T) {
	t.Parallel()
	cal := NewCalendar("")
	loc := time.FixedZone("CST", 8*3600)
	mon := time.Date(2027, 3, 1, 7, 30, 0, 0, loc) // 周一
	sat := time.Date(2027, 3, 6, 7, 30, 0, 0, loc) // 周六
	if ok, note, known := cal.Matches(mon, mkRule(RepeatCNWorkday)); known || !ok || note == "" {
		t.Fatalf("未收录年份的周一应按工作日兜底并提示，ok=%v known=%v note=%q", ok, known, note)
	}
	if ok, _, _ := cal.Matches(sat, mkRule(RepeatCNWorkday)); ok {
		t.Fatalf("未收录年份的周六不应按工作日响")
	}
	if ok, _, _ := cal.Matches(sat, mkRule(RepeatCNRestday)); !ok {
		t.Fatalf("未收录年份的周六应按休息日兜底")
	}
	if ok, _, _ := cal.Matches(mon, mkRule(RepeatCNHoliday)); ok {
		t.Fatalf("未收录年份无法判断法定节假日，不应响")
	}
	items, warn := cal.PreviewNext(time.Date(2026, 12, 30, 8, 0, 0, 0, loc), 7, 30, mkRule(RepeatCNWorkday), 3)
	if warn == "" || len(items) != 3 {
		t.Fatalf("跨年预览应给出兜底提示并照常列出日期 items=%+v warn=%q", items, warn)
	}
}

// 拉取只连本地假服务：第一个来源坏掉时换下一个，明年没公布（404）不算错，结果写进缓存目录，
// 下次启动直接读得到。
func TestCalendarRefreshFromSourcesAndCache(t *testing.T) {
	t.Parallel()
	var broken atomic.Int32
	bad := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		broken.Add(1)
		http.Error(w, "boom", http.StatusBadGateway)
	}))
	defer bad.Close()
	good := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/2026.json":
			fmt.Fprint(w, fixture2026)
		default:
			http.NotFound(w, r)
		}
	}))
	defer good.Close()

	dir := t.TempDir()
	cal := NewCalendar(dir)
	cal.Sources = []string{bad.URL + "/{year}.json", good.URL + "/{year}.json"}
	cal.Now = func() time.Time { return time.Date(2026, 12, 9, 10, 0, 0, 0, time.UTC) }
	err := cal.Refresh(context.Background())
	// 2026 从第二个来源拿到；2027 第一个来源报 502，第二个 404，算拉取失败要报出来
	if err == nil || !strings.Contains(err.Error(), "2027") {
		t.Fatalf("2027 的来源故障应报出来，实际 %v", err)
	}
	if !cal.HasYear(2026) || cal.HasYear(2027) || broken.Load() != 2 {
		t.Fatalf("年份 %v，坏来源被问 %d 次", cal.Years(), broken.Load())
	}
	if _, err := os.Stat(filepath.Join(dir, "2026.json")); err != nil {
		t.Fatalf("应写入缓存：%v", err)
	}
	if st := cal.Status(); st.Error == "" || st.CheckedAt.IsZero() {
		t.Fatalf("状态应记下检查时间与错误：%+v", st)
	}

	// 只剩好来源：明年 404 = 还没公布，不算错
	cal.Sources = []string{good.URL + "/{year}.json"}
	if err := cal.Refresh(context.Background()); err != nil {
		t.Fatalf("明年还没公布不应报错：%v", err)
	}
	if cal.Status().Error != "" {
		t.Fatal("成功后应清掉上次的错误")
	}

	// 重启后从缓存读回
	again := NewCalendar(dir)
	if ok, note, known := again.Matches(time.Date(2026, 1, 4, 7, 0, 0, 0, time.UTC), mkRule(RepeatCNWorkday)); !known || !ok || note == "" {
		t.Fatalf("缓存应在重启后生效 ok=%v known=%v", ok, known)
	}
}

func TestCalendarRejectsBadData(t *testing.T) {
	t.Parallel()
	cal := NewCalendar(t.TempDir())
	for name, raw := range map[string]string{
		"年份不对":    `{"year":2025,"days":[{"name":"元旦","date":"2025-01-01","isOffDay":true}]}`,
		"日期跨年":    `{"year":2026,"days":[{"name":"元旦","date":"2027-01-01","isOffDay":true}]}`,
		"没有安排":    `{"year":2026,"days":[]}`,
		"不是 JSON": `<html>`,
	} {
		if err := cal.Load(2026, []byte(raw)); err == nil {
			t.Fatalf("%s 的数据应被拒绝", name)
		}
	}
	if cal.HasYear(2026) {
		t.Fatal("坏数据不应留下")
	}
	cal.Sources = nil
	if err := cal.Refresh(context.Background()); err == nil {
		t.Fatal("没有来源时应报错")
	}
}

// 音箱重新绑定后编号变了：正在响的停掉，延后中的到点在新编号上响。
func TestAlarmFollowsASpeakerLinkedAgain(t *testing.T) {
	t.Parallel()
	for _, snoozed := range []bool{false, true} {
		ctx := t.Context()
		st, err := store.Open(ctx, filepath.Join(t.TempDir(), "t.db"))
		if err != nil {
			t.Fatal(err)
		}
		defer st.Close()
		sync := func(id string, at time.Time) {
			t.Helper()
			if _, err := st.SyncDevices(ctx, []store.DiscoveredDevice{{DeviceID: id, Name: "卧室", Hardware: "LX06", MiotDID: "11", Account: "home"}}, at); err != nil {
				t.Fatal(err)
			}
		}
		now := time.Now()
		sync("old", now)
		a, err := st.CreateAlarm(ctx, store.Alarm{Name: "早安", Enabled: true, DeviceID: "old", RepeatKind: "once", SourceKind: "favorites", SourceRef: "{}", EndMode: "once"}, now)
		if err != nil {
			t.Fatal(err)
		}
		svc := NewService(st, NewCalendar(""), nil)
		svc.StopDevice = func(context.Context, string) {}
		played := make(chan string, 4)
		svc.Play = func(_ context.Context, _ store.Alarm, d store.Device, _ int, _ time.Duration, _ func(takeover.End)) (string, error) {
			played <- d.DeviceID
			return "测试曲目", nil
		}
		on := func(want string) {
			t.Helper()
			select {
			case got := <-played:
				if got != want {
					t.Fatalf("在 %s 上响，应为 %s", got, want)
				}
			case <-time.After(2 * time.Second):
				t.Fatal("没有响")
			}
		}
		if err := svc.Test(ctx, a.ID); err != nil {
			t.Fatal(err)
		}
		on("old")
		if snoozed {
			if err := svc.Snooze(ctx, a.ID, 200*time.Millisecond); err != nil {
				t.Fatal(err)
			}
		}
		sync("new", now.Add(time.Minute))
		svc.Forget(ctx, "old", "new")
		state, active := svc.Active()[a.ID]
		if active != snoozed || snoozed && state.DeviceID != "new" || svc.IsRinging("old") {
			t.Fatalf("延后=%v：%+v %v", snoozed, state, active)
		}
		if snoozed {
			on("new")
			svc.Forget(ctx, "new", "") // 删除：不留下任何一条
			if n := len(svc.Active()); n != 0 {
				t.Fatalf("删除后还剩 %d 条", n)
			}
		}
	}
}

// 延后期间把闹钟关掉，到点不应再响。
func TestSnoozedAlarmHonoursLatestSettings(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	_, _ = st.SyncDevices(ctx, []store.DiscoveredDevice{{DeviceID: "d1", Name: "卧室", Hardware: "LX06"}}, time.Now())
	a, err := st.CreateAlarm(ctx, store.Alarm{
		Name: "早安", Enabled: true, DeviceID: "d1", Hour: 7, Minute: 30, RepeatKind: RepeatWeekdays, WeekdaysMask: 0b1111111,
		SourceKind: "favorites", SourceRef: "{}", EndMode: "once", EndValue: 1, ConflictMode: "interrupt",
	}, time.Now())
	if err != nil {
		t.Fatal(err)
	}
	svc := NewService(st, NewCalendar(""), nil)
	var plays atomic.Int32
	svc.StopDevice = func(context.Context, string) {}
	svc.Play = func(ctx context.Context, _ store.Alarm, _ store.Device, _ int, _ time.Duration, onEnd func(takeover.End)) (string, error) {
		plays.Add(1)
		go func() { <-ctx.Done(); onEnd(takeover.EndOther) }()
		return "测试曲目", nil
	}
	go svc.trigger(ctx, a, false)
	waitFor := func(what string, cond func() bool) {
		t.Helper()
		for deadline := time.Now().Add(2 * time.Second); !cond(); time.Sleep(5 * time.Millisecond) {
			if time.Now().After(deadline) {
				t.Fatalf("等不到：%s", what)
			}
		}
	}
	waitFor("开始响铃", func() bool { return svc.IsRinging("d1") })
	if err := svc.Snooze(ctx, a.ID, 40*time.Millisecond); err != nil {
		t.Fatal(err)
	}
	a.Enabled = false
	if _, err := st.UpdateAlarm(ctx, a, time.Now()); err != nil {
		t.Fatal(err)
	}
	waitFor("延后到点后清掉", func() bool { _, ok := svc.Active()[a.ID]; return !ok })
	time.Sleep(50 * time.Millisecond)
	if plays.Load() != 1 {
		t.Fatalf("关掉的闹钟延后到点不应再响，实际响了 %d 次", plays.Load())
	}
	if _, ok := svc.Active()[a.ID]; ok {
		t.Fatal("不再响的闹钟应从响铃列表里清掉")
	}
}

func TestSolarYearMatch(t *testing.T) {
	cal := NewCalendar("")
	// 公历每年 12 月 13 日：月份、日号复用 LunarMonth / LunarDay 字段。
	rule := Rule{Kind: RepeatSolarYear, LunarMonth: 12, LunarDay: 13}
	loc := time.FixedZone("CST", 8*3600)
	if ok, _, known := cal.Matches(time.Date(2026, 12, 13, 7, 30, 0, 0, loc), rule); !known || !ok {
		t.Fatal("2026-12-13 应命中公历年规则")
	}
	if ok, _, _ := cal.Matches(time.Date(2026, 12, 14, 7, 30, 0, 0, loc), rule); ok {
		t.Fatal("2026-12-14 不应命中")
	}
	if ok, _, _ := cal.Matches(time.Date(2027, 12, 13, 7, 30, 0, 0, loc), rule); !ok {
		t.Fatal("2027-12-13 应命中公历年规则")
	}
}

func TestIntervalMatch(t *testing.T) {
	cal := NewCalendar("")
	loc := time.FixedZone("CST", 8*3600)

	// 每 2 个月：2026-12 月序号为奇，跳过；2027-01 月序号为偶，命中。
	monthly := Rule{Kind: RepeatMonthlyDay, MonthDays: []int{15}, Interval: 2}
	if ok, _, _ := cal.Matches(time.Date(2026, 12, 15, 7, 30, 0, 0, loc), monthly); ok {
		t.Fatal("每 2 个月时 2026-12 不应命中")
	}
	if ok, _, _ := cal.Matches(time.Date(2027, 1, 15, 7, 30, 0, 0, loc), monthly); !ok {
		t.Fatal("每 2 个月时 2027-01 应命中")
	}

	// 每 2 年：偶数年命中。
	yearly := Rule{Kind: RepeatSolarYear, LunarMonth: 12, LunarDay: 13, Interval: 2}
	if ok, _, _ := cal.Matches(time.Date(2026, 12, 13, 7, 30, 0, 0, loc), yearly); !ok {
		t.Fatal("每 2 年时 2026 应命中")
	}
	if ok, _, _ := cal.Matches(time.Date(2027, 12, 13, 7, 30, 0, 0, loc), yearly); ok {
		t.Fatal("每 2 年时 2027 不应命中")
	}

	// 每天不间隔：间隔 1 始终命中。
	daily := Rule{Kind: RepeatDaily, Interval: 1}
	if ok, _, _ := cal.Matches(time.Date(2026, 12, 13, 7, 30, 0, 0, loc), daily); !ok {
		t.Fatal("每天规则应命中")
	}
}

func TestMonthlyNthLastWeekday(t *testing.T) {
	cal := NewCalendar("")
	loc := time.FixedZone("CST", 8*3600)

	// Nth=0 表示当月最后一个周日。2026-12 的周日为 13、20、27，最后一个是 27 日。
	lastSunday := Rule{Kind: RepeatMonthlyNth, Nth: 0, NthWeekday: 0}
	if ok, _, _ := cal.Matches(time.Date(2026, 12, 27, 7, 30, 0, 0, loc), lastSunday); !ok {
		t.Fatal("12-27 应是最后一个周日，应命中")
	}
	if ok, _, _ := cal.Matches(time.Date(2026, 12, 20, 7, 30, 0, 0, loc), lastSunday); ok {
		t.Fatal("12-20 不是最后一个周日，不应命中")
	}

	// 第 2 个周日仍是 12-13（第二个），12-20 是第三个不命中。
	secondSunday := Rule{Kind: RepeatMonthlyNth, Nth: 2, NthWeekday: 0}
	if ok, _, _ := cal.Matches(time.Date(2026, 12, 13, 7, 30, 0, 0, loc), secondSunday); !ok {
		t.Fatal("12-13 应是第二个周日，应命中")
	}
	if ok, _, _ := cal.Matches(time.Date(2026, 12, 20, 7, 30, 0, 0, loc), secondSunday); ok {
		t.Fatal("12-20 是第三个周日，不应命中")
	}
}

// 选中多台音箱时，到点应在每台音箱上同时响铃；停止后两台都退出响铃。
func TestAlarmMultiDeviceTriggersAll(t *testing.T) {
	ctx := context.Background()
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()

	_, _ = st.SyncDevices(ctx, []store.DiscoveredDevice{
		{DeviceID: "d1", Name: "卧室", Hardware: "LX06"},
		{DeviceID: "d2", Name: "客厅", Hardware: "OH2P"},
	}, time.Now())
	created, err := st.CreateAlarm(ctx, store.Alarm{
		Name:         "早安",
		Enabled:      true,
		DeviceIDs:    []string{"d1", "d2"},
		Hour:         7,
		Minute:       30,
		RepeatKind:   RepeatWeekdays,
		WeekdaysMask: 0b1111111,
		SourceKind:   "favorites",
		SourceRef:    "{}",
		EndMode:      "once",
		EndValue:     1,
		ConflictMode: "interrupt",
	}, time.Now())
	if err != nil {
		t.Fatal(err)
	}
	if len(created.DeviceIDs) != 2 || created.DeviceID != "d1" {
		t.Fatalf("多选设备落库后应保留两台：%+v", created.DeviceIDs)
	}

	svc := NewService(st, NewCalendar(""), nil)
	var mu sync.Mutex
	played := map[string]int{}
	svc.StopDevice = func(context.Context, string) {}
	svc.Play = func(ctx context.Context, _ store.Alarm, d store.Device, _ int, _ time.Duration, onEnd func(takeover.End)) (string, error) {
		mu.Lock()
		played[d.DeviceID]++
		mu.Unlock()
		<-ctx.Done()
		onEnd(takeover.EndOther)
		return "测试曲目", nil
	}

	if err := svc.Test(ctx, created.ID); err != nil {
		t.Fatal(err)
	}
	waitFor := func(what string, cond func() bool) {
		t.Helper()
		for deadline := time.Now().Add(2 * time.Second); !cond(); time.Sleep(5 * time.Millisecond) {
			if time.Now().After(deadline) {
				t.Fatalf("等不到：%s", what)
			}
		}
	}
	waitFor("两台音箱都开始响铃", func() bool {
		mu.Lock()
		defer mu.Unlock()
		return played["d1"] >= 1 && played["d2"] >= 1
	})
	if !svc.IsRinging("d1") || !svc.IsRinging("d2") {
		t.Fatal("两台音箱都应处于响铃状态")
	}
	if !svc.Stop(ctx, created.ID) {
		t.Fatal("停止闹钟应返回 true")
	}
	if svc.IsRinging("d1") || svc.IsRinging("d2") {
		t.Fatal("停止后两台音箱都应退出响铃")
	}
}
