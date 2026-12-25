package alarm

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"strings"
	"sync"
	"time"

	"trackferry/internal/store"
	"trackferry/internal/takeover"
)

// SourceRef 统一描述闹钟音源引用（涵盖曲库单曲、Subsonic/在线单曲、歌单、收藏、榜单）。
type SourceRef struct {
	TrackID  int64  `json:"track_id,omitempty"`  // source_kind=track
	Source   string `json:"source,omitempty"`    // source_kind=online（含 subsonic-<id>）
	Key      string `json:"key,omitempty"`       // source_kind=online
	Title    string `json:"title,omitempty"`     // 展示或兜底查歌
	Artist   string `json:"artist,omitempty"`    // 展示或兜底查歌
	ListID   string `json:"list_id,omitempty"`   // source_kind=list
	Platform string `json:"platform,omitempty"`  // source_kind=chart
	ChartKey string `json:"chart_key,omitempty"` // source_kind=chart
}

// ParseSourceRef 解析闹钟的 source_ref JSON。
func ParseSourceRef(raw string) SourceRef {
	var ref SourceRef
	_ = json.Unmarshal([]byte(raw), &ref)
	return ref
}

// ActiveState 表示一个正在响铃或贪睡中的闹钟实时状态。
type ActiveState struct {
	AlarmID      int64     `json:"alarm_id"`
	DeviceID     string    `json:"device_id"`
	DeviceIDs    []string  `json:"device_ids"` // 选中的全部目标音箱
	Status       string    `json:"status"`     // ringing | snoozed
	StartedAt    time.Time `json:"started_at"`
	SnoozeUntil  time.Time `json:"snooze_until,omitempty"`
	Round        int       `json:"round"`
	Test         bool      `json:"test,omitempty"`
	CurrentLabel string    `json:"current_label,omitempty"`
}

// PlayFunc 由主程序组装：根据闹钟音源与轮次解析并推流（不触发单曲自动随机连播），返回实际推送的曲目标签与错误。
type PlayFunc func(ctx context.Context, a store.Alarm, d store.Device, round int, maxDur time.Duration, onEnd func(takeover.End)) (label string, err error)

// Service 管理音乐闹钟的定时调度、响铃生命周期、停止与贪睡。
type Service struct {
	Store      *store.Store
	Calendar   *Calendar
	Log        *slog.Logger
	IsPlaying  func(deviceID string) bool
	GetVolume  func(ctx context.Context, deviceID string) (int, error)
	SetVolume  func(ctx context.Context, deviceID string, v int) error
	StopDevice func(ctx context.Context, deviceID string)
	Play       PlayFunc
	Now        func() time.Time

	mu     sync.Mutex
	fired  map[string]struct{} // "<alarm_id>@2006-01-02T15:04" 防同分钟重触发
	active map[int64]*ringRun
	byDev  map[string]int64
}

// ringDevice 记录单台目标音箱的响铃状态与响铃前音量，便于停止/贪睡时逐台处理。
type ringDevice struct {
	deviceID   string
	prevVolume int
	hasPrevVol bool
	restore    bool // 结束后是否需要把音量恢复到响铃前
}

type ringRun struct {
	state   ActiveState
	alarm   store.Alarm
	cancel  context.CancelFunc
	snooze  *time.Timer
	devices []ringDevice
	stopped bool
}

// NewService 创建音乐闹钟服务。
func NewService(st *store.Store, cal *Calendar, log *slog.Logger) *Service {
	return &Service{
		Store:    st,
		Calendar: cal,
		Log:      log,
		Now:      time.Now,
		fired:    make(map[string]struct{}),
		active:   make(map[int64]*ringRun),
		byDev:    make(map[string]int64),
	}
}

func (s *Service) now() time.Time {
	if s.Now != nil {
		return s.Now()
	}
	return time.Now()
}

// Run 启动后台调度循环，每 15 秒检查一次当前分钟是否有到期闹钟。
func (s *Service) Run(ctx context.Context) {
	ticker := time.NewTicker(15 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			s.tick(ctx, s.now())
		}
	}
}

func (s *Service) tick(ctx context.Context, now time.Time) {
	if s.Store == nil || s.Calendar == nil {
		return
	}
	alarms, err := s.Store.Alarms(ctx)
	if err != nil {
		return
	}
	minuteKey := now.Format("2006-01-02T15:04")
	// 清理过期的分钟防重键
	s.mu.Lock()
	for k := range s.fired {
		if !strings.HasSuffix(k, minuteKey) {
			delete(s.fired, k)
		}
	}
	s.mu.Unlock()

	for _, a := range alarms {
		if !a.Enabled || a.Hour != now.Hour() || a.Minute != now.Minute() {
			continue
		}
		// 响满设定次数后自动停，不再接着响。
		if a.MaxRuns > 0 && a.Runs >= a.MaxRuns {
			_ = s.Store.DisableAlarm(ctx, a.ID)
			continue
		}
		ok, _, known := s.Calendar.Matches(now, RuleFromAlarm(a))
		if !known && s.Log != nil {
			s.Log.Warn("闹钟　法定日历缺少当年数据，按普通周末兜底", "闹钟", a.Name, "年份", now.Year(), "响铃", ok)
		}
		if !ok {
			continue
		}
		fkey := fmt.Sprintf("%d@%s", a.ID, minuteKey)
		s.mu.Lock()
		if _, dup := s.fired[fkey]; dup {
			s.mu.Unlock()
			continue
		}
		s.fired[fkey] = struct{}{}
		s.mu.Unlock()

		go s.trigger(ctx, a, false)
	}
}

// Test 立即试听指定闹钟。
func (s *Service) Test(ctx context.Context, id int64) error {
	a, err := s.Store.Alarm(ctx, id)
	if err != nil {
		return err
	}
	go s.trigger(context.WithoutCancel(ctx), a, true)
	return nil
}

// Stop 立即停止正在响铃或贪睡的闹钟。
func (s *Service) Stop(ctx context.Context, id int64) bool {
	s.mu.Lock()
	run, ok := s.active[id]
	if !ok {
		s.mu.Unlock()
		return false
	}
	run.stopped = true
	if run.snooze != nil {
		run.snooze.Stop()
	}
	cancel := run.cancel
	devs := append([]ringDevice(nil), run.devices...)
	restore := run.alarm.RestoreVolume
	delete(s.active, id)
	for _, rd := range devs {
		if s.byDev[rd.deviceID] == id {
			delete(s.byDev, rd.deviceID)
		}
	}
	s.mu.Unlock()

	if cancel != nil {
		cancel()
	}
	for _, rd := range devs {
		if s.StopDevice != nil {
			s.StopDevice(ctx, rd.deviceID)
		}
		if restore && rd.hasPrevVol && s.SetVolume != nil {
			_ = s.SetVolume(ctx, rd.deviceID, rd.prevVolume)
		}
	}
	if !run.state.Test && s.Store != nil {
		_ = s.Store.RecordAlarmRun(ctx, id, s.now(), "stopped", "", false)
	}
	if s.Log != nil {
		s.Log.Info("闹钟　已停止", "闹钟", run.alarm.Name)
	}
	return true
}

// Forget 放开一台已删除的音箱；to 不为空时是它重新绑定后的新编号。
// 正在响的停掉，旧编号已经连不上；延后中的跟到新编号，到点照常响。
func (s *Service) Forget(ctx context.Context, dev, to string) {
	var stop []int64
	s.mu.Lock()
	for id, run := range s.active {
		if run.state.DeviceID != dev {
			continue
		}
		if to != "" && run.state.Status == "snoozed" {
			run.state.DeviceID = to
			s.byDev[to] = id
		} else {
			stop = append(stop, id)
		}
	}
	delete(s.byDev, dev)
	s.mu.Unlock()
	for _, id := range stop {
		s.Stop(ctx, id)
	}
}

// Snooze 停止当前响铃并在 5 分钟后再次响铃。
func (s *Service) Snooze(ctx context.Context, id int64, delay time.Duration) error {
	if delay <= 0 {
		delay = 5 * time.Minute
	}
	s.mu.Lock()
	run, ok := s.active[id]
	if !ok {
		s.mu.Unlock()
		return errors.New("这个闹钟当前没有在响铃")
	}
	run.stopped = true
	if run.snooze != nil {
		run.snooze.Stop()
	}
	cancel := run.cancel
	devs := append([]ringDevice(nil), run.devices...)
	var devID string
	if len(devs) > 0 {
		devID = devs[0].deviceID
	}
	a := run.alarm
	isTest := run.state.Test
	until := s.now().Add(delay)
	nextRun := &ringRun{
		state: ActiveState{
			AlarmID:     id,
			DeviceID:    devID,
			DeviceIDs:   append([]string(nil), run.state.DeviceIDs...),
			Status:      "snoozed",
			StartedAt:   run.state.StartedAt,
			SnoozeUntil: until,
			Test:        isTest,
		},
		alarm:   a,
		devices: devs,
	}
	nextRun.snooze = time.AfterFunc(delay, func() {
		// 延后期间闹钟可能被改过、关掉或删掉：再响前按最新的设置来
		cur := a
		if s.Store != nil {
			latest, err := s.Store.Alarm(context.Background(), id)
			if err != nil || !latest.Enabled && !isTest {
				s.mu.Lock()
				if s.active[id] == nextRun {
					delete(s.active, id)
					for _, rd := range devs {
						if s.byDev[rd.deviceID] == id {
							delete(s.byDev, rd.deviceID)
						}
					}
				}
				s.mu.Unlock()
				if s.Log != nil {
					s.Log.Info("闹钟　延后期间已关闭或删除，不再响", "闹钟", a.Name)
				}
				return
			}
			cur = latest
		}
		s.trigger(context.Background(), cur, isTest)
	})
	s.active[id] = nextRun
	for _, rd := range devs {
		s.byDev[rd.deviceID] = id
	}
	s.mu.Unlock()

	if cancel != nil {
		cancel()
	}
	for _, rd := range devs {
		if s.StopDevice != nil {
			s.StopDevice(ctx, rd.deviceID)
		}
	}
	if s.Log != nil {
		s.Log.Info("闹钟　已延后", "闹钟", a.Name, "下次响铃", until.Format("15:04"))
	}
	return nil
}

// IsRinging 报告某台音箱当前是否处于闹钟响铃窗口期（用于语音“关闭闹钟”口令兜底）。
func (s *Service) IsRinging(deviceID string) bool {
	if s == nil {
		return false
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	id, ok := s.byDev[deviceID]
	if !ok {
		return false
	}
	run, ok := s.active[id]
	return ok && run.state.Status == "ringing"
}

// DismissByVoice 在用户通过语音停止或关闭闹钟时终止当前音箱上的闹钟。
func (s *Service) DismissByVoice(deviceID string) bool {
	if s == nil {
		return false
	}
	s.mu.Lock()
	id, ok := s.byDev[deviceID]
	s.mu.Unlock()
	if !ok {
		return false
	}
	return s.Stop(context.Background(), id)
}

// Active 返回所有正在响铃或贪睡中的闹钟状态快照。
func (s *Service) Active() map[int64]ActiveState {
	out := map[int64]ActiveState{}
	if s == nil {
		return out
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	for id, r := range s.active {
		out[id] = r.state
	}
	return out
}

func (s *Service) trigger(parentCtx context.Context, a store.Alarm, isTest bool) {
	ctx, cancel := context.WithCancel(parentCtx)
	defer cancel()

	a.NormalizeDevices()
	if len(a.DeviceIDs) == 0 {
		if !isTest {
			_ = s.Store.RecordAlarmRun(ctx, a.ID, s.now(), "failed", "未选择目标音箱", a.RepeatKind == RepeatOnce)
		}
		return
	}

	// 逐台取设备：找不到的跳过，一台都不可用才记失败。
	targets := make([]store.Device, 0, len(a.DeviceIDs))
	for _, id := range a.DeviceIDs {
		d, err := s.Store.Device(ctx, id)
		if err != nil {
			if s.Log != nil {
				s.Log.Warn("闹钟　找不到目标音箱", "闹钟", a.Name, "音箱", id, "原因", err)
			}
			continue
		}
		// 冲突跳过：在播的那台不打断，其余空闲音箱照常响。
		if !isTest && a.ConflictMode == "skip" && s.IsPlaying != nil && s.IsPlaying(d.DeviceID) {
			if s.Log != nil {
				s.Log.Info("闹钟　音箱正在播放，跳过该台", "闹钟", a.Name, "音箱", d.Name)
			}
			continue
		}
		targets = append(targets, d)
	}
	if len(targets) == 0 {
		if !isTest {
			_ = s.Store.RecordAlarmRun(ctx, a.ID, s.now(), "failed", "找不到可用的目标音箱", a.RepeatKind == RepeatOnce)
		}
		return
	}

	// 若某台已有旧闹钟在响，先停掉。
	s.mu.Lock()
	for _, d := range targets {
		if oldID, ok := s.byDev[d.DeviceID]; ok && oldID != a.ID {
			s.mu.Unlock()
			s.Stop(ctx, oldID)
			s.mu.Lock()
		}
	}
	s.mu.Unlock()

	run := &ringRun{
		state: ActiveState{
			AlarmID:   a.ID,
			DeviceID:  targets[0].DeviceID,
			Status:    "ringing",
			StartedAt: s.now(),
			Round:     1,
			Test:      isTest,
		},
		alarm:  a,
		cancel: cancel,
	}
	devIDs := make([]string, 0, len(targets))
	for _, d := range targets {
		rd := ringDevice{deviceID: d.DeviceID, restore: true}
		if a.Volume > 0 && s.GetVolume != nil {
			if v, err := s.GetVolume(ctx, d.DeviceID); err == nil && v >= 0 {
				rd.prevVolume, rd.hasPrevVol = v, true
			}
		}
		run.devices = append(run.devices, rd)
		devIDs = append(devIDs, d.DeviceID)
	}
	run.state.DeviceIDs = devIDs

	s.mu.Lock()
	var oldCancel context.CancelFunc
	if old, ok := s.active[a.ID]; ok {
		if old.snooze != nil {
			old.snooze.Stop()
		}
		// 同一闹钟正在响（如响铃中又点了试听）：结束旧的一轮，免得两路循环同时推歌
		old.stopped = true
		oldCancel = old.cancel
	}
	s.active[a.ID] = run
	for _, rd := range run.devices {
		s.byDev[rd.deviceID] = a.ID
	}
	s.mu.Unlock()
	if oldCancel != nil {
		oldCancel()
	}

	var wg sync.WaitGroup
	for i := range targets {
		wg.Add(1)
		go func(d store.Device, first bool) {
			defer wg.Done()
			s.ringOne(ctx, a, d, run, isTest, first)
		}(targets[i], i == 0)
	}
	wg.Wait()

	// 清理并逐台恢复响铃前音量。
	s.mu.Lock()
	if cur, ok := s.active[a.ID]; ok && cur == run {
		delete(s.active, a.ID)
		for _, rd := range run.devices {
			if s.byDev[rd.deviceID] == a.ID {
				delete(s.byDev, rd.deviceID)
			}
		}
	}
	wasStopped := run.stopped
	s.mu.Unlock()
	if a.RestoreVolume && s.SetVolume != nil {
		for _, rd := range run.devices {
			if rd.hasPrevVol && (rd.restore || wasStopped) {
				_ = s.SetVolume(context.Background(), rd.deviceID, rd.prevVolume)
			}
		}
	}
}

// ringOne 在单台音箱上完成音量设置与整轮响铃循环；first 为第一台，负责记录首轮成功与响铃计数。
func (s *Service) ringOne(ctx context.Context, a store.Alarm, d store.Device, run *ringRun, isTest bool, first bool) {
	var rd *ringDevice
	for i := range run.devices {
		if run.devices[i].deviceID == d.DeviceID {
			rd = &run.devices[i]
			break
		}
	}

	if a.Volume > 0 && s.SetVolume != nil {
		if err := s.SetVolume(ctx, d.DeviceID, a.Volume); err == nil {
			// 给小米云端状态留一点生效窗口，避免紧接着的接管状态回读读到旧音量。
			select {
			case <-ctx.Done():
				return
			case <-time.After(300 * time.Millisecond):
			}
		}
	}

	var maxDur time.Duration
	maxRounds := 1
	switch a.EndMode {
	case "repeat_count":
		maxRounds = max(1, min(20, a.EndValue))
	case "duration":
		mins := max(1, min(60, a.EndValue))
		maxDur = time.Duration(mins) * time.Minute
	default:
		maxRounds = 1
	}

	deadline := time.Time{}
	if maxDur > 0 {
		deadline = s.now().Add(maxDur)
	}

	if s.Play == nil {
		if !isTest {
			_ = s.Store.RecordAlarmRun(ctx, a.ID, s.now(), "failed", "未配置播放器", a.RepeatKind == RepeatOnce)
		}
		return
	}

	for round := 1; ; round++ {
		if ctx.Err() != nil {
			return
		}
		var rem time.Duration
		if !deadline.IsZero() {
			rem = time.Until(deadline)
			if rem <= 2*time.Second {
				break
			}
		}
		s.mu.Lock()
		run.state.Round = round
		s.mu.Unlock()

		done := make(chan takeover.End, 1)
		label, err := s.Play(ctx, a, d, round, rem, func(end takeover.End) {
			select {
			case done <- end:
			default:
			}
		})
		if err != nil {
			if !isTest {
				_ = s.Store.RecordAlarmRun(ctx, a.ID, s.now(), "failed", err.Error(), a.RepeatKind == RepeatOnce)
			}
			if s.Log != nil {
				s.Log.Warn("闹钟　响铃失败", "闹钟", a.Name, "音箱", d.Name, "原因", err)
			}
			return
		}
		s.mu.Lock()
		run.state.CurrentLabel = label
		s.mu.Unlock()
		if round == 1 && first {
			if !isTest {
				_ = s.Store.RecordAlarmRun(ctx, a.ID, s.now(), "ok", "", a.RepeatKind == RepeatOnce)
				// 重复闹钟累加响铃次数，响满设定次数就自动停。
				if a.MaxRuns > 0 && a.RepeatKind != RepeatOnce {
					if runs, err := s.Store.IncrementAlarmRun(ctx, a.ID); err == nil && runs >= a.MaxRuns {
						_ = s.Store.DisableAlarm(ctx, a.ID)
					}
				}
			}
			if s.Log != nil {
				s.Log.Info("闹钟　开始响铃", "闹钟", a.Name, "音箱", d.Name, "曲目", label, "试听", isTest)
			}
		}

		// 等待本轮播放结束或被停止
		select {
		case <-ctx.Done():
			return
		case end := <-done:
			if end != takeover.EndPlayed {
				if rd != nil {
					rd.restore = false // 被新指令取代或外部中断，不强行改回旧音量
				}
				return
			}
		}

		if a.EndMode == "duration" {
			if !deadline.IsZero() && !s.now().Before(deadline) {
				break
			}
			continue
		}
		if round >= maxRounds {
			break
		}
	}
}
