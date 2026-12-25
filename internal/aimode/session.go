package aimode

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"os"
	"slices"
	"strings"
	"sync"
	"time"
	"unicode"
	"unicode/utf8"

	"trackferry/internal/store"
	"trackferry/internal/stream"
	"trackferry/internal/takeover"
	"trackferry/internal/xiaomi"
)

type Speaker interface {
	Speak(context.Context, string, string) error
	Wake(context.Context, string, string) error
	PlaySpeechURL(context.Context, string, string, string, string) error
	PlayerOp(context.Context, string, string) error
	PlayStatus(context.Context, string) (xiaomi.PlayStatus, error)
}

type Event struct {
	At     int64  `json:"at"`
	Device string `json:"device"`
	Stage  string `json:"stage"`
	Note   string `json:"note"`
}

type View struct {
	Config      Config   `json:"config"`
	StreamReady bool     `json:"stream_ready"`
	Events      []Event  `json:"events"`
	Active      []string `json:"active"`
}

type turn struct {
	cancel    context.CancelFunc
	ctx       context.Context
	lifetime  context.Context
	armed     bool
	working   bool
	once      bool // one question by a trigger word: no greeting, no farewell
	since     int64
	until     time.Time
	messages  []Message
	music     musicState
	sessionID int64
	sessionAt int64
	number    int
	trace     *TurnDetail
}

type Service struct {
	path    string
	speaker Speaker
	streams *stream.Server
	device  func(context.Context, string) (store.Device, error)
	// Idle guards submission against a concurrent TrackFerry playback start.
	Idle func(string, func() error) error
	// InterruptVoice attempts to suppress native audio on the speaker for an accepted AI turn.
	InterruptVoice func(context.Context, string) (bool, error)
	// Yield ends a TrackFerry song and its list for the conversation, and reports whether there was one.
	Yield func(context.Context, string) (bool, error)
	// Log 把每一轮的过程同步写进运行日志（events.jsonl），离线也能排查；nil 时只留在管理页。
	Log *slog.Logger
	// Store 用于读取立体声组合推流接口并落盘自适应学习到的线路与接口；nil 时跳过持久化。
	Store     *store.Store
	fetchWait time.Duration // 仅用于测试缩短单次取流等待
	music     musicBackend
	mu        sync.Mutex
	cfg       Config
	sessions  map[string]*turn
	events    []Event
	workers   chan struct{}
	history   []*TurnDetail
	historyID int64
	exits     map[string]*exitNotice
	lastClips map[string]string // 每台音箱最近一次播报的语音 clipID，用于清理残余循环
}

func New(path string, speaker Speaker, streams *stream.Server, device func(context.Context, string) (store.Device, error)) (*Service, error) {
	s := &Service{path: path, speaker: speaker, streams: streams, device: device, cfg: defaults(), sessions: map[string]*turn{}, workers: make(chan struct{}, 4), exits: map[string]*exitNotice{}, lastClips: map[string]string{}, historyID: time.Now().UnixMilli()}
	data, err := os.ReadFile(path)
	if errors.Is(err, os.ErrNotExist) {
		return s, nil
	}
	if err != nil {
		return nil, err
	}
	if err = json.Unmarshal(data, &s.cfg); err != nil {
		return nil, err
	}
	// The offline Kokoro voice pack is gone: whoever chose it hears 小爱's own voice.
	if s.cfg.Speech.Kind == "kokoro" {
		s.cfg.Speech = Voice{Provider: Provider{Kind: "xiaoai"}}
	}
	if s.cfg.Fallback == "kokoro" {
		s.cfg.Fallback = "xiaoai"
	}
	return s, nil
}

func (s *Service) View() View {
	s.mu.Lock()
	defer s.mu.Unlock()
	return View{s.cfg.public(), s.streams != nil && s.streams.Ready() == nil, append([]Event{}, s.events...), s.activeLocked()}
}

func (s *Service) Save(c Config) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	c.Phrase = strings.TrimSpace(c.Phrase)
	if c.Triggers == nil {
		c.Triggers = s.cfg.Triggers
	}
	c.Triggers = cleanTriggers(c.Triggers)
	c.Chat = c.Chat.withKey(s.cfg.Chat)
	c.Speech.Provider = c.Speech.Provider.withKey(s.cfg.Speech.Provider)
	if err := c.validate(); err != nil {
		return err
	}
	if err := writeConfig(s.path, c); err != nil {
		return errors.New("无法保存 AI 配置")
	}
	s.cfg = c
	for id, t := range s.sessions {
		s.logLocked(id, "结束", "AI 问答配置已更新")
		t.cancel()
		delete(s.sessions, id)
	}
	for id := range s.exits {
		s.cancelExitLocked(id)
	}
	return nil
}

// Forget takes a deleted speaker off the chosen ones. Without any left the answers are switched off.
func (s *Service) Forget(id string) error {
	if err := s.replaceDevices(func(p DevicePrefs) (DevicePrefs, bool) { return p, p.ID != id }); err != nil {
		return err
	}
	s.Stop(id)
	return nil
}

// Follow gives the choices of speakers that were linked again to the ids they have now.
func (s *Service) Follow(moved map[string]string) error {
	return s.replaceDevices(func(p DevicePrefs) (DevicePrefs, bool) {
		if to := moved[p.ID]; to != "" {
			p.ID = to
		}
		return p, true
	})
}

func (s *Service) replaceDevices(f func(DevicePrefs) (DevicePrefs, bool)) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	c := s.cfg
	c.Devices = []DevicePrefs{}
	for _, p := range s.cfg.Devices {
		if q, keep := f(p); keep && !slices.ContainsFunc(c.Devices, func(x DevicePrefs) bool { return x.ID == q.ID }) {
			c.Devices = append(c.Devices, q)
		}
	}
	if slices.Equal(c.Devices, s.cfg.Devices) {
		return nil
	}
	if len(c.Devices) == 0 {
		c.Enabled = false
	}
	if err := writeConfig(s.path, c); err != nil {
		return errors.New("无法保存 AI 配置")
	}
	s.cfg = c
	return nil
}

func (s *Service) Chat(p Provider) Provider {
	s.mu.Lock()
	defer s.mu.Unlock()
	if p.Kind == "" && p.URL == "" && p.Model == "" {
		// An empty provider means the configured one: the takeover path has no request body
		// to read it from. Asking with nothing at all is how "请先选择语言模型" used to win
		// every song, with the model picked in the page all along.
		p = s.cfg.Chat
	}
	return p.withKey(s.cfg.Chat)
}
func (s *Service) Voice(v Voice) Voice {
	s.mu.Lock()
	defer s.mu.Unlock()
	if v.Provider.Kind == "" && v.Provider.URL == "" && v.Provider.Model == "" {
		v.Provider = s.cfg.Speech.Provider // same: nothing said means what is configured
	}
	v.Provider = v.Provider.withKey(s.cfg.Speech.Provider)
	return v
}

func phrase(s string) string {
	return strings.Map(func(r rune) rune {
		if unicode.IsSpace(r) || unicode.IsPunct(r) {
			return -1
		}
		return unicode.ToLower(r)
	}, s)
}

func (s *Service) logLocked(id, stage, note string) {
	var entry *TurnDetail
	if t := s.sessions[id]; t != nil {
		entry = t.trace
	}
	s.recordEventLocked(entry, id, stage, note, nil)
}

// plainNotes are the stages whose notes are always our own fixed words, with at most a count, an
// error code or a delay in them. A stage that may quote a name or an upstream error stays out.
var plainNotes = map[string]bool{
	"进入": true, "一句话提问": true, "收到问题": true, "模型": true, "回答就绪": true, "等待提示": true,
	"停止音乐": true, "打断原生回复": true, "打断": true, "保留当前播放": true, "进入播报": true, "合成": true,
	"投放": true, "取流": true, "切换推流": true, "清理残余语音": true, "停止语音循环": true, "预计播完": true,
	"播放确认": true, "播放器活动": true, "播报结束": true, "续听未确认": true, "续听": true, "等待首问": true,
	"等待追问": true, "等待手动续听": true, "找歌工具": true, "曲库核对": true, "等待确认": true,
	"结束": true, "退出 AI 模式": true, "音箱已收到退出播报": true,
}

func (s *Service) recordEventLocked(entry *TurnDetail, id, stage, note string, cause error) {
	event := Event{time.Now().UnixMilli(), id, stage, note}
	s.events = append(s.events, event)
	if len(s.events) > 30 {
		s.events = append([]Event(nil), s.events[len(s.events)-30:]...)
	}
	if entry != nil {
		entry.Events = append(entry.Events, event)
		entry.Stage, entry.Note, entry.Elapsed = stage, note, event.At-entry.At
	}
	if s.Log != nil {
		// note 可能含曲名、设备信息和上游错误，只留在内存中的本轮详情。写进日志的只有
		// plainNotes 里的固定句子，和 failureKind 给出的分类。
		var args []any
		if entry != nil {
			args = append(args, "轮次", entry.ID, "用时ms", entry.Elapsed)
		}
		if cause != nil {
			args = append(args, "原因", failureKind(cause))
		} else if plainNotes[stage] {
			args = append(args, "经过", note)
		}
		level := slog.LevelInfo
		if strings.Contains(stage, "失败") || strings.Contains(stage, "未确认") {
			level = slog.LevelWarn
		}
		s.Log.Log(context.Background(), level, "AI 问答　"+stage, args...)
	}
}

// detail adds a line of plain facts about the current turn to the run log. Never words that were
// said, names or track IDs: the log leaves the house with a bug report.
func (s *Service) detail(id, stage string, args ...any) {
	if s.Log == nil {
		return
	}
	s.mu.Lock()
	if t := s.sessions[id]; t != nil && t.trace != nil {
		args = append([]any{"轮次", t.trace.ID, "用时ms", time.Now().UnixMilli() - t.trace.At}, args...)
	}
	s.mu.Unlock()
	s.Log.Info("AI 问答　"+stage, args...)
}

func (s *Service) Stop(id string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.cancelExitLocked(id)
	if t := s.sessions[id]; t != nil {
		s.logLocked(id, "结束", "会话已关闭")
		t.cancel()
		delete(s.sessions, id)
	}
}

// Listening reports whether a speaker is waiting for an AI question.
func (s *Service) Listening(id string) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	t := s.sessions[id]
	return t != nil && t.armed && !t.working && time.Now().Before(t.until)
}

// missed writes down that a chosen speaker heard something that did not start a conversation.
// Not a word of it: how long it was and whether the phrase is somewhere in it tell a phrase Xiaomi
// heard differently from a speaker nothing is heard from.
func (s *Service) missed(why string, c Config, r xiaomi.Record) {
	if s.Log == nil {
		return
	}
	s.Log.Info("AI 问答　没进入", "原因", why, "字数", utf8.RuneCountInString(phrase(r.Query)), "口令字数", utf8.RuneCountInString(phrase(c.Phrase)),
		"含口令", strings.Contains(phrase(r.Query), phrase(c.Phrase)), "延迟ms", max(0, time.Now().UnixMilli()-r.Time))
}

// Accept runs in the existing observer and schedules work only for a selected speaker.
// Ordinary records continue through the normal music/voice handler.
func (s *Service) Accept(ctx context.Context, id string, r xiaomi.Record) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	c := s.cfg
	if !c.Enabled {
		return false
	}
	i := slices.IndexFunc(c.Devices, func(d DevicePrefs) bool { return d.ID == id })
	if i < 0 {
		return false
	}
	if r.Time < time.Now().Add(-18*time.Second).UnixMilli() {
		s.missed("这句话读到时已超过 18 秒", c, r)
		return false
	}
	key := phrase(r.Query)
	t := s.sessions[id]
	if t != nil && !t.working && time.Now().After(t.until) {
		if c.IdleExit {
			s.endSpeakingLocked(id, t, "等待问题超时", "没听到新的问题，已退出 AI 模式。", false)
			t = nil
		} else {
			t.until = time.Now().Add(stayWindow)
			s.logLocked(id, "保持", "仍在 AI 模式，等新的问题；说“退出 AI 模式”才结束")
		}
	}
	if isExit(key) && t != nil && r.Time >= t.since {
		s.endSpeakingLocked(id, t, "收到退出口令", "已退出 AI 模式。", true)
		return true
	}
	if t != nil && c.Music && s.music != nil && noMusic(r.Query) && r.Time >= t.since {
		s.logLocked(id, "结束", "已取消当前问答和待播放请求")
		t.cancel()
		delete(s.sessions, id)
		return true
	}
	said := strings.TrimSpace(r.Query)
	question, entry := questionAfter(said, c.Phrase)
	if entry {
		s.cancelExitLocked(id)
		if t != nil && !t.working && (t.music.task || t.armed) && question != "" && r.Time >= t.since {
			t.working, t.armed, t.once, t.since = true, false, false, r.Time
			s.newTurnLocked(t, id, question)
			s.logLocked(id, "收到问题", "带进入口令继续会话")
			go s.run(t, id, c, c.Devices[i].Continuous, question)
			return true
		}
		if t != nil {
			s.logLocked(id, "结束", "被新的进入口令替代")
			t.cancel()
		}
		turnCtx, cancel := context.WithCancel(ctx)
		t = &turn{ctx: turnCtx, lifetime: ctx, cancel: cancel, working: true, since: r.Time}
		s.sessions[id] = t
		s.newTurnLocked(t, id, question)
		s.logLocked(id, "进入", fmt.Sprintf("口令已命中（小米识别记录延迟 %d 毫秒）", max(0, time.Now().UnixMilli()-r.Time)))
		go s.run(t, id, c, c.Devices[i].Continuous, question)
		return true
	}
	// A trigger starts one question. Inside a conversation that is waiting for one it is a question
	// like any other, below.
	if q := triggered(said, c.Triggers); q != "" && (t == nil || r.Time > t.since && (t.working || !t.armed)) {
		s.cancelExitLocked(id)
		if t != nil && !t.working {
			t.working, t.since = true, r.Time
			s.newTurnLocked(t, id, q)
			s.logLocked(id, "收到问题", "带提问开头，接着上一句")
			go s.run(t, id, c, c.Devices[i].Continuous, q)
			return true
		}
		once := true
		if t != nil {
			once = t.once
			s.logLocked(id, "结束", "被新的问题替代")
			t.cancel()
		}
		turnCtx, cancel := context.WithCancel(ctx)
		t = &turn{ctx: turnCtx, lifetime: ctx, cancel: cancel, working: true, once: once, since: r.Time}
		s.sessions[id] = t
		s.newTurnLocked(t, id, q)
		s.logLocked(id, "一句话提问", fmt.Sprintf("提问开头已命中（小米识别记录延迟 %d 毫秒）", max(0, time.Now().UnixMilli()-r.Time)))
		go s.run(t, id, c, c.Devices[i].Continuous, q)
		return true
	}
	if t == nil && key != "" {
		s.missed("没对上进入口令或提问开头", c, r)
	}
	if key == "" || t == nil || !t.armed || t.working || r.Time < t.since || time.Now().After(t.until) {
		return false
	}
	t.working, t.armed = true, false
	t.since = r.Time
	s.newTurnLocked(t, id, said)
	s.logLocked(id, "收到问题", fmt.Sprintf("小米识别记录已到达（%d 毫秒）", max(0, time.Now().UnixMilli()-r.Time)))
	go s.run(t, id, c, c.Devices[i].Continuous, said)
	return true
}

func questionAfter(s, trigger string) (string, bool) {
	s = strings.TrimPrefix(s, "小爱同学")
	s = strings.TrimLeftFunc(s, separators)
	want := phrase(trigger)
	if want == "" {
		return "", false
	}
	for i, r := range s {
		if !separators(r) && phrase(s[:i]) == want {
			return s[i:], true
		}
	}
	return "", phrase(s) == want
}

// triggered returns the question after the longest trigger s begins with.
func triggered(s string, triggers []string) string {
	question, longest := "", 0
	for _, t := range triggers {
		if n := utf8.RuneCountInString(phrase(t)); n > longest {
			if q, ok := questionAfter(s, t); ok && q != "" {
				question, longest = q, n
			}
		}
	}
	return question
}

func separators(r rune) bool { return unicode.IsPunct(r) || unicode.IsSpace(r) }

func (s *Service) run(t *turn, id string, c Config, continuous bool, question string) {
	ctx, cancel := context.WithTimeout(t.ctx, 100*time.Second)
	defer cancel()
	ctx = s.traceContext(ctx, t, id)
	record := func(stage, note string, err error) {
		s.mu.Lock()
		defer s.mu.Unlock()
		if s.sessions[id] == t {
			s.recordEventLocked(t.trace, id, stage, note, err)
		}
	}
	step := func(stage, note string) { record(stage, note, nil) }
	finish := func(note string) {
		s.mu.Lock()
		defer s.mu.Unlock()
		if s.sessions[id] == t {
			s.logLocked(id, "结束", note)
			delete(s.sessions, id)
			t.cancel()
		}
	}
	select {
	case s.workers <- struct{}{}:
		defer func() { <-s.workers }()
	default:
		finish("问答任务忙，请稍后再试")
		return
	}
	d, err := s.device(ctx, id)
	if err != nil || !d.InAccount || d.Mode == store.ModeOff {
		finish("音箱未启用听歌识别")
		return
	}
	entering := question == ""
	canWake := xiaomi.CanWake(d.Hardware, d.MiotDID)
	s.detail(id, "音箱", "型号", d.Hardware, "模式", d.Mode, "只问一句", t.once, "直接提问", !entering, "模型", c.Chat.Kind, "声音", c.Speech.Kind, "备用声音", c.Fallback,
		"能开麦", canWake, "续听", continuous)
	text := "已进入。"
	// 小爱's own reply is stopped while the model thinks; nothing is said or played before it is.
	interrupted := make(chan bool, 1)
	go func() { interrupted <- s.interruptReply(ctx, id, step) }()
	quiet := sync.OnceValue(func() bool { return <-interrupted })
	replaceNative := false
	var current musicTurn
	if question != "" {
		step("模型", "正在生成回答")
		t.messages = append(t.messages, Message{"user", truncate(question, 1000)})
		if c.Music && s.music != nil {
			text, err = s.awaitReply(ctx, d, c.WaitCue, func() { quiet() }, step, func(ctx context.Context) (string, error) {
				planned, err := s.musicTurn(ctx, c.Chat, Instructions(c.Identity, c.Prompt), t.messages, id, &t.music, step)
				current = planned
				return planned.Text, err
			})
		} else {
			text, err = s.answer(ctx, d, c, t.messages, func() { quiet() }, step)
		}
		replaceNative = quiet()
		if errors.Is(err, errCue) {
			finish("没能确认等待提示结束，请重新问一次")
			return
		}
		if err != nil {
			record("模型失败", err.Error(), err)
			_, _ = s.say(ctx, d, Voice{Provider: Provider{Kind: "xiaoai"}}, "刚才没能连上问答服务。", nil, replaceNative, step)
			finish("本轮未完成")
			return
		}
		step("回答就绪", "已完成本轮问答处理")
		if a := current.action; a != nil {
			step("投放音乐", "正在提交到 "+a.output.name)
			if err = s.music.submit(ctx, *a); err == nil {
				if !a.next && a.output.id == id {
					finish("已让音箱播放，等它确认")
					return
				}
				if a.next && a.output.kind == "speaker" {
					text = "已排到" + a.output.name + "的下一首。"
				} else if a.next {
					text = "已向" + a.output.name + "提交排队请求。"
				} else {
					text = "已向" + a.output.name + "提交播放。"
				}
				_, _ = s.say(ctx, d, c.Speech, SpokenAnswer(text), nil, replaceNative, step)
				finish("已提交到目标设备")
				return
			}
			if errors.Is(err, errMusicQueue) {
				text = a.output.name + "当前没有播放队列。要直接放这首吗？"
				startNow := *a
				startNow.next = false
				t.music.pending = &startNow
			} else if errors.Is(err, errMusicOutput) && a.output.id != id {
				text = a.output.name + "现在不可用。要改在这里放吗？"
				t.music.useHere = true
			} else {
				text = a.output.name + "没能接收这首歌。请检查设备和音源后再试。"
				t.music = musicState{}
			}
		}
		t.messages = append(t.messages, Message{"assistant", text})
		if len(t.messages) > 12 {
			t.messages = t.messages[len(t.messages)-12:]
		}
	}
	replaceNative = quiet()
	voice := c.Speech
	fallback := c.Fallback
	if entering {
		// 有的固件刚被打断、停在暂停时，小爱原声会哑掉：进入提示也遵守用户选择的主声音和备用声音。
		if voice.Kind == "" || voice.Kind == "xiaoai" {
			voice = Voice{Provider: Provider{Kind: "xiaoai"}}
			step("进入播报", "用小爱原声回复「已进入」")
		} else {
			step("进入播报", "用设置的播报声音回复「已进入」")
		}
	}
	// A single question ends with its answer, unless the answer asks whether to play the song found.
	wakeAfter := canWake && (entering || continuous && (!t.once || t.music.task))
	var wait *speechWait
	if wakeAfter {
		wait = &speechWait{}
	}
	played, err := s.say(ctx, d, voice, text, wait, replaceNative, step)
	if errors.Is(err, errSynthesis) && fallback != "" && fallback != voice.Kind && ctx.Err() == nil {
		record("备用声音", "主声音未开始播放，切换备用声音", err)
		played, err = s.say(ctx, d, Voice{Provider: Provider{Kind: fallback}}, text, wait, replaceNative, step)
	}
	if err != nil {
		if entering && errors.Is(err, errSpeechEnd) {
			s.listen(t, id, time.Now(), 25*time.Second, true, "等待首问", "已发送进入播报，未能确认播完；请手动唤醒后提问")
			return
		}
		if errors.Is(err, errSpeechEnd) && wakeAfter && ctx.Err() == nil {
			s.listen(t, id, time.Now(), 25*time.Second, true, "等待手动续听", "已提交播报，播放器未确认结束；手动唤醒可继续")
			return
		}
		record("播报失败", err.Error(), err)
		finish("这一轮未能完成音箱播报")
		return
	}
	if !wakeAfter || !played {
		if entering {
			s.listen(t, id, time.Now(), 25*time.Second, true, "等待首问", "已发送进入播报，请手动唤醒后直接提问")
			return
		}
		if t.music.task {
			s.keepMusic(t, id, "已提交找歌回复，可重喊暗号继续")
			return
		}
		finish("本轮已提交播报")
		return
	}
	if ctx.Err() != nil {
		finish("本轮已取消")
		return
	}
	start := time.Now()
	if err := s.withIdle(id, func() error {
		if ctx.Err() != nil {
			return ctx.Err()
		}
		state, err := s.speaker.PlayStatus(ctx, id)
		if err != nil {
			return because{errors.New("开麦前读不到播放器状态"), errStatusUnread}
		}
		if !wait.quiet(state) {
			s.detail(id, "开麦前播放器", playerAttrs(state)...)
			return because{fmt.Errorf("开麦前播放器未空闲（%s）", describeStatus(state)), errSpeakerBusy}
		}
		start = time.Now()
		if err := s.speaker.Wake(ctx, d.Hardware, d.MiotDID); err != nil {
			return fmt.Errorf("小米唤醒指令失败：%w", err)
		}
		return nil
	}); err != nil {
		record("开麦失败", err.Error(), err)
		if entering && ctx.Err() == nil {
			s.listen(t, id, time.Now(), 25*time.Second, true, "等待首问", "请手动唤醒后直接提问")
			return
		}
		if t.music.task && ctx.Err() == nil {
			s.keepMusic(t, id, "无法自动续听，可重喊暗号继续")
			return
		}
		finish("音箱未能重新开麦")
		return
	}
	stage := "续听"
	if entering {
		stage = "等待首问"
	}
	s.listen(t, id, start, 20*time.Second, true, stage, "已唤醒音箱，等你开口")
}

var errSynthesis = errors.New("语音合成失败")
var errSpeechEnd = errors.New("无法确认播报结束，请重新喊暗号")
var errSpeakerBusy = errors.New("播放器未空闲")
var errNoFetch = errors.New("播报已提交，但音箱没有请求语音音频")

// because gives an error with its own wording the kind the run log may name.
type because struct {
	error
	kind error
}

func (b because) Unwrap() error { return b.kind }

// failureKind names a failure in the run log. The full text may hold track IDs and what a
// provider answered, so only these fixed words leave memory.
func failureKind(err error) string {
	var device *xiaomi.DeviceError
	var status *providerHTTPError
	kind := "其他原因，详情见 AI 问答的运行记录"
	switch {
	case errors.Is(err, context.DeadlineExceeded):
		kind = "超时"
	case errors.Is(err, context.Canceled):
		kind = "已取消"
	case errors.Is(err, takeover.ErrOccupied):
		kind = "音箱正在处理音乐播放"
	case errors.Is(err, errStatusUnread):
		kind = "读不到音箱播放状态"
	case errors.Is(err, errSpeakerBusy):
		kind = "音箱一直在放别的"
	case errors.Is(err, errNoFetch):
		kind = "音箱没有来取语音"
	case errors.Is(err, errConnect):
		kind = "连不上服务"
	case errors.Is(err, errDenied):
		kind = "服务拒绝访问"
	case errors.Is(err, errMissing):
		kind = "接口或模型不存在"
	case errors.Is(err, errLimited):
		kind = "服务限流或额度用完"
	case errors.As(err, &status):
		kind = fmt.Sprintf("服务返回 HTTP %d", status.code)
	case errors.As(err, &device):
		kind = fmt.Sprintf("音箱拒收 %d", device.Code)
	default:
		if why, ok := xiaomi.Brief(err); ok {
			kind = "小米接口：" + why
		}
	}
	if errors.Is(err, errSynthesis) {
		return "语音合成：" + kind
	}
	return kind
}

// yield ends a TrackFerry song for the conversation on its speaker.
func (s *Service) yield(ctx context.Context, id string, step func(string, string)) {
	if s.Yield == nil {
		return
	}
	ended, err := s.Yield(ctx, id)
	switch {
	case err != nil:
		step("停止音乐未确认", err.Error())
		s.detail(id, "停止音乐出错", "原因", failureKind(err))
	case ended:
		step("停止音乐", "已停止正在放的歌和连播，不会自己续上")
	}
}

func (s *Service) interruptReply(ctx context.Context, id string, step func(string, string)) bool {
	// The history's answer labels describe the native response, not the current player.
	ctx, cancel := context.WithTimeout(ctx, 6*time.Second)
	defer cancel()
	s.yield(ctx, id, step)
	if s.InterruptVoice == nil {
		return false
	}
	step("打断原生回复", "正在请求暂停和停止")
	sent, err := s.InterruptVoice(ctx, id)
	switch {
	case err != nil:
		step("打断原生回复失败", "打断或恢复音量失败，继续检查播放器："+err.Error())
		s.detail(id, "打断出错", "已发送", sent, "原因", failureKind(err))
	case sent:
		step("打断", "音箱已停下，接着播报回答")
	default:
		step("保留当前播放", "音箱正在处理新的点歌，没有打断")
	}
	return sent && err == nil
}

// stayWindow is how long AI mode listens once it is meant to stay: long enough that only a
// 退出口令 takes the speaker out of it.
const stayWindow = 10 * 365 * 24 * time.Hour

func (s *Service) keepMusic(t *turn, id, note string) {
	if t.once {
		note = "已提交找歌回复，用提问开头接着说就能继续"
	}
	s.listen(t, id, time.Now(), 45*time.Second, false, "等待追问", note)
}

func (s *Service) listen(t *turn, id string, since time.Time, window time.Duration, acceptUnprefixed bool, stage, note string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.sessions[id] != t {
		return
	}
	t.working, t.armed = false, acceptUnprefixed
	if !s.cfg.IdleExit {
		// "进入 AI 问答后就保持 AI 模式"：不再因为一阵没说话就退出，只有退出口令才结束。
		acceptUnprefixed, window = true, stayWindow
	}
	t.since, t.until = since.UnixMilli(), time.Now().Add(window)
	s.logLocked(id, stage, note)
	until := t.until
	time.AfterFunc(time.Until(until), func() {
		s.mu.Lock()
		defer s.mu.Unlock()
		if s.sessions[id] == t && t.until == until && !t.working {
			s.endSpeakingLocked(id, t, "等待问题超时", "没听到新的问题，已退出 AI 模式。", false)
		}
	})
}

func (s *Service) withIdle(id string, f func() error) error {
	if s.Idle != nil {
		return s.Idle(id, f)
	}
	return f()
}

func (s *Service) say(ctx context.Context, d store.Device, v Voice, text string, wait *speechWait, replaceNative bool, step func(string, string)) (bool, error) {
	var h *stream.Handle
	var clipID string
	var clipDone <-chan bool
	clipEstimated := false
	if v.Kind != "xiaoai" {
		if s.streams == nil || s.streams.Ready() != nil {
			return false, errors.Join(errSynthesis, errors.New("NAS 未配置音箱可访问的地址"))
		}
		step("合成", "正在生成语音")
		a, err := Synthesize(ctx, v, text)
		if err != nil {
			return false, errors.Join(errSynthesis, err)
		}
		h, err = s.streams.Speech(a.Data, a.Format)
		clipID = speechID()
		if err != nil {
			return false, err
		}
		if xiaomi.ProbesFirst(d.Hardware) {
			h.ExpectProbe()
		}
	}
	var sent time.Time
	if h == nil {
		if err := s.submitSpeech(ctx, d, wait, replaceNative, step, func() error {
			return s.speak(ctx, d, text)
		}); err != nil {
			return false, err
		}
		sent = time.Now()
		recordSpeech(ctx, v, text, sent)
		step("投放", "音箱已收到播报")
	} else {
		var err error
		sent, err = s.deliverSpeech(ctx, d, v, text, h, clipID, wait, replaceNative, step)
		if err != nil {
			h.SilenceSpeech()
			return false, err
		}
		s.rememberClip(d.DeviceID, clipID)
		clipDone = s.finishClip(d, h, clipID, text)
	}
	if wait == nil {
		return false, nil
	}
	seen := false
	// Some firmware does not expose native TTS in playback status. For bounded replies
	// give it a conservative speech interval, then require consecutive idle reads.
	nativeEnd := sent.Add(2*time.Second + time.Duration(utf8.RuneCountInString(text))*300*time.Millisecond)
	idleReads, unread := 0, 0
	var last xiaomi.PlayStatus
	maxWait := 32 * time.Second
	if h != nil {
		maxWait = max(maxWait, h.Duration+6*time.Second)
	}
	deadline := time.NewTimer(maxWait)
	defer deadline.Stop()
	tick := time.NewTicker(650 * time.Millisecond)
	defer tick.Stop()
	for {
		select {
		case <-ctx.Done():
			return false, ctx.Err()
		case <-deadline.C:
			s.detail(d.DeviceID, "等不到播完", append(playerAttrs(last), "是这段语音", clipID != "" && last.AudioID == clipID, "放过", seen, "读失败", unread)...)
			return false, errSpeechEnd
		case stopped := <-clipDone:
			clipDone = nil
			if stopped {
				wait.over = clipID
				step("停止语音循环", "只停了这段语音")
				return true, nil
			}
			if h.SpeechDelivered() {
				clipEstimated = true
				step("预计播完", "语音数据已传完，后续重播只返回静音")
			}
		case <-tick.C:
			readCtx, cancel := context.WithTimeout(ctx, 3*time.Second)
			p, err := s.speaker.PlayStatus(readCtx, d.DeviceID)
			cancel()
			if err != nil {
				idleReads = 0
				unread++
				continue
			}
			last = p
			// The clip is over and only silence is left of its address: a speaker that still names
			// it, looping or paused on it, has nothing more to say.
			if clipEstimated && p.AudioID == clipID && (p.Playing() || p.Status == xiaomi.PlayPaused) {
				if p.Playing() && !s.stopOwnClip(ctx, d.DeviceID, clipID, false) {
					continue
				}
				wait.over = clipID
				step("播报结束", "语音已播完，音箱还停在这段语音上")
				return true, nil
			}
			if p.Playing() {
				idleReads = 0
				if clipEstimated && p.AudioID == "" {
					step("续听未确认", "语音已送出，但没法确认音箱放的是它，等你手动唤醒")
					return false, errSpeechEnd
				}
				if p.AudioID != "" && p.AudioID != clipID {
					if h != nil && !seen && time.Since(sent) < 3*time.Second {
						continue
					}
					s.detail(d.DeviceID, "播报后在放别的", playerAttrs(p)...)
					step("续听未确认", "音箱在放别的，不打断")
					return false, errSpeechEnd
				}
				if h != nil && !seen {
					if p.AudioID == clipID {
						step("播放确认", "音箱正在放这段语音")
					} else {
						step("播放器活动", "音箱在放东西，但没法确认是这段语音")
					}
				}
				seen = true
			} else if wait.quiet(p) {
				if seen {
					step("播报结束", "播放器由播放回到空闲")
					return true, nil
				}
				// 外置声音须完整取流且过了预计结束时刻，尾部探测和重取流不能提早开麦。
				ready := h == nil && !time.Now().Before(nativeEnd)
				if h != nil && clipEstimated {
					length := h.Duration
					if length <= 0 {
						length = nativeEnd.Sub(sent)
					}
					ready = !time.Now().Before(h.SpeechFinishAt(length))
				}
				if ready {
					idleReads++
					if idleReads == 2 {
						step("预计播完", "未回报播放过程，已等过估算时长并连续两次读到空闲")
						return true, nil
					}
				}
			} else {
				idleReads = 0
			}
		}
	}
}

// speak has 小爱's own voice say text, the way the model takes it best.
func (s *Service) speak(ctx context.Context, d store.Device, text string) error {
	to, ok := s.speaker.(interface {
		SpeakTo(ctx context.Context, deviceID, hardware, did, text string) (string, error)
	})
	if !ok {
		return s.speaker.Speak(ctx, d.DeviceID, text)
	}
	began := time.Now()
	how, err := to.SpeakTo(ctx, d.DeviceID, d.Hardware, d.MiotDID, text)
	args := []any{"方式", how, "字数", utf8.RuneCountInString(text), "请求ms", time.Since(began).Milliseconds()}
	if err != nil {
		args = append(args, "原因", failureKind(err))
	}
	s.detail(d.DeviceID, "小爱原声", args...)
	return err
}

func speakerIdle(p xiaomi.PlayStatus) bool {
	// Idle firmware can leave a paused flag after native speech without any track detail.
	return !p.Playing() && (p.Status != xiaomi.PlayPaused || p.AudioID == "" && p.Duration <= 0 && p.Position <= 0)
}

type speechAPISpeaker interface {
	PlayURLWithAPI(context.Context, string, string, string, string) error
}

type speechCandidate struct {
	api   string
	url   string
	route string
}

func speechDeviceErrorCode(err error) int {
	var de *xiaomi.DeviceError
	if errors.As(err, &de) {
		return de.Code
	}
	return 0
}

func (s *Service) speechRoutePlan(ctx context.Context, d store.Device, h *stream.Handle) (primaryRoute, primaryAPI string, forcedAPI, canSwitchAPI bool, primary speechCandidate, fallbacks []speechCandidate) {
	route, primaryBase, altRoute, altBase := takeover.ResolveSpeakerRoute(d, s.streams)
	primaryURL := h.URLWithBase(primaryBase)
	altURL := ""
	if altBase != "" && altBase != primaryBase {
		altURL = h.URLWithBase(altBase)
	}
	primaryAPI, altAPI := takeover.ResolvePlayAPI(d.Hardware, d.PlayAPILearned)
	if s.Store != nil {
		if pair, ok, err := s.Store.StereoPairForDevice(ctx, d.DeviceID); err == nil && ok && pair.Active() && pair.LeadDeviceID == d.DeviceID && xiaomi.ValidPlayAPI(pair.PlayAPI) {
			primaryAPI, altAPI, forcedAPI = pair.PlayAPI, "", true
		}
	}
	_, hasAPISpeaker := s.speaker.(speechAPISpeaker)
	canSwitchAPI = hasAPISpeaker && !forcedAPI && altAPI != ""
	primary = speechCandidate{api: primaryAPI, url: primaryURL, route: route}
	// 与 takeover 一致：超时未取流时先切备选线路（保留主接口），再切备选接口。
	if altURL != "" {
		fallbacks = append(fallbacks, speechCandidate{api: primaryAPI, url: altURL, route: altRoute})
	}
	if canSwitchAPI {
		if primaryURL != "" {
			fallbacks = append(fallbacks, speechCandidate{api: altAPI, url: primaryURL, route: route})
		}
		if altURL != "" {
			fallbacks = append(fallbacks, speechCandidate{api: altAPI, url: altURL, route: altRoute})
		}
	}
	return route, primaryAPI, forcedAPI, canSwitchAPI, primary, fallbacks
}

func (s *Service) pushSpeechCandidate(ctx context.Context, d store.Device, c speechCandidate, clipID string) error {
	began := time.Now()
	var err error
	if apiSp, ok := s.speaker.(speechAPISpeaker); ok && c.api != "" {
		err = apiSp.PlayURLWithAPI(ctx, d.DeviceID, c.api, c.url, clipID)
	} else {
		err = s.speaker.PlaySpeechURL(ctx, d.DeviceID, d.Hardware, c.url, clipID)
	}
	args := []any{"接口", c.api, "线路", c.route, "请求ms", time.Since(began).Milliseconds()}
	if err != nil {
		args = append(args, "原因", failureKind(err))
	}
	if xiaomi.Unanswered(err) {
		// 音箱可能已经收下：换接口重推会放两遍。来没来取流自会说明。
		args, err = append(args, "没有回执", true), nil
	}
	s.detail(d.DeviceID, "推送语音", args...)
	return err
}

func (s *Service) speechWaitDuration(hasMore bool) time.Duration {
	if s.fetchWait > 0 {
		return s.fetchWait
	}
	if hasMore {
		return 3500 * time.Millisecond
	}
	return 5 * time.Second
}

func (s *Service) deliverSpeech(ctx context.Context, d store.Device, v Voice, text string, h *stream.Handle, clipID string, playback *speechWait, replaceNative bool, step func(string, string)) (time.Time, error) {
	primaryRoute, primaryAPI, forcedAPI, canSwitchAPI, primary, fallbacks := s.speechRoutePlan(ctx, d, h)
	tried := map[string]bool{}
	markTried := func(c speechCandidate) { tried[c.api+"\x00"+c.url] = true }
	nextFallback := func() (speechCandidate, bool) {
		for _, c := range fallbacks {
			if c.url != "" && !tried[c.api+"\x00"+c.url] {
				return c, true
			}
		}
		return speechCandidate{}, false
	}

	cur := primary
	hardRefusal := false
	var sent time.Time

	onFetched := func() (time.Time, error) {
		note := "音箱已请求语音音频"
		if cur.route != primaryRoute || cur.api != primaryAPI {
			note = fmt.Sprintf("音箱已请求语音音频（%s）", xiaomi.PlayAPIMethod(cur.api))
		}
		step("取流", note)
		if s.Store != nil {
			bg := context.WithoutCancel(ctx)
			takeover.RecordSpeakerRouteOutcome(bg, s.Store, d.DeviceID, cur.route, cur.route != primaryRoute)
			if !forcedAPI && canSwitchAPI {
				takeover.RecordPlayAPIOutcome(bg, s.Store, d.DeviceID, d.Hardware, cur.api, cur.api != primaryAPI, hardRefusal)
			}
		}
		return sent, nil
	}

	// 首推在 submitSpeech 内等待音箱空闲后执行；若音箱硬拒收（如 -32768）则立刻改用互补接口。
	err := s.submitSpeech(ctx, d, playback, replaceNative, step, func() error {
		markTried(cur)
		err := s.pushSpeechCandidate(ctx, d, cur, clipID)
		if err != nil && ctx.Err() == nil && canSwitchAPI {
			if code := speechDeviceErrorCode(err); code != 0 {
				alt := speechCandidate{api: xiaomi.AlternatePlayAPI(cur.api), url: cur.url, route: cur.route}
				step("切换推流", fmt.Sprintf("%s 音箱拒收（%d），改用 %s", xiaomi.PlayAPIMethod(cur.api), code, xiaomi.PlayAPIMethod(alt.api)))
				cur = alt
				hardRefusal = true
				markTried(cur)
				err = s.pushSpeechCandidate(ctx, d, cur, clipID)
			}
		}
		return err
	})
	if err != nil {
		return time.Time{}, err
	}
	sent = time.Now()
	recordSpeech(ctx, v, text, sent)
	step("投放", "音箱已收到播报")

	for {
		next, hasMore := nextFallback()
		wait := time.NewTimer(s.speechWaitDuration(hasMore))
		select {
		case <-h.Fetched():
			wait.Stop()
			return onFetched()
		case <-ctx.Done():
			wait.Stop()
			return time.Time{}, ctx.Err()
		case <-wait.C:
		}
		if !hasMore {
			return time.Time{}, errNoFetch
		}
		// 逐个尝试备选线路/接口，硬拒收时立刻继续下一个候选，不再空等。
		for {
			select {
			case <-h.Fetched():
				return onFetched()
			default:
			}
			markTried(next)
			if next.route != cur.route && next.route != "" {
				step("切换推流", fmt.Sprintf("主线路未取流，改用备选线路（%s）", xiaomi.PlayAPIMethod(next.api)))
			} else {
				step("切换推流", fmt.Sprintf("%s 未取流，改用 %s", xiaomi.PlayAPIMethod(cur.api), xiaomi.PlayAPIMethod(next.api)))
			}
			perr := s.withIdle(d.DeviceID, func() error {
				if ctx.Err() != nil {
					return ctx.Err()
				}
				return s.pushSpeechCandidate(ctx, d, next, clipID)
			})
			if perr == nil {
				cur = next
				sent = time.Now()
				break
			}
			if ctx.Err() != nil {
				return time.Time{}, ctx.Err()
			}
			if speechDeviceErrorCode(perr) != 0 && next.api == primaryAPI {
				hardRefusal = true
			}
			var ok bool
			next, ok = nextFallback()
			if !ok {
				return time.Time{}, errNoFetch
			}
		}
	}
}

func (s *Service) submitSpeech(ctx context.Context, d store.Device, playback *speechWait, replaceNative bool, step func(string, string), send func() error) error {
	wait := time.Now().Add(7 * time.Second)
	var busy, last xiaomi.PlayStatus
	var readErr error
	steady, failures := 0, 0
	toldBusy := false
	began := time.Now()
	judged := func(how string, p xiaomi.PlayStatus, reads int) {
		s.detail(d.DeviceID, "播报前播放器", append(playerAttrs(p), "判断", how, "已打断", replaceNative, "读数", reads, "等待ms", time.Since(began).Milliseconds())...)
	}
	if playback != nil {
		playback.paused = xiaomi.PlayStatus{} // 换备用声音再投时，不沿用上一次的暂停读数
	}
	for attempt := 0; ; attempt++ {
		err := s.withIdle(d.DeviceID, func() error {
			if ctx.Err() != nil {
				return ctx.Err()
			}
			readCtx, cancel := context.WithTimeout(ctx, 3*time.Second)
			p, err := s.speaker.PlayStatus(readCtx, d.DeviceID)
			cancel()
			if err != nil {
				readErr = err
				return errStatusUnread
			}
			// Some firmware (L05C) stays "paused" with the last track's detail long after it went
			// quiet. A pause that does not move is nothing playing: announce over it rather than
			// wait for a change that never comes. Only a speaker that says it is playing is waited for.
			// 调音量本身不代表歌曲有进展。
			p.Volume = 0
			if p.Status == xiaomi.PlayPaused && attempt > 0 && p == last {
				steady++
			} else {
				steady = 0
			}
			last = p
			stale := steady >= 2
			// 若播放器仍停在上一次 AI 语音循环里，直接停止这段残余语音并继续新播报。
			if p.Playing() && p.AudioID != "" && p.AudioID == s.lastClip(d.DeviceID) {
				stopCtx, stopCancel := context.WithTimeout(ctx, 3*time.Second)
				_ = s.speaker.PlayerOp(stopCtx, d.DeviceID, "stop")
				stopCancel()

				judged("上一段语音还在放", p, attempt+1)
				step("清理残余语音", "检测到上一段 AI 语音仍在循环，已先停止")
				return send()
			}
			if !speakerIdle(p) && !stale && !(replaceNative && !p.HasMedia()) {
				busy = p
				return errSpeakerBusy
			}
			switch {
			case stale:
				judged("暂停不动，当空闲", p, attempt+1)
				step("接管播报", fmt.Sprintf("播放器一直停在暂停没变化（%s），按空闲处理，直接播报", describeStatus(p)))
			case !speakerIdle(p):
				judged("已打断，直接播", p, attempt+1)
				step("接管播报", "已打断，没法确认音箱在放什么，直接播报回答")
			default:
				judged("空闲", p, attempt+1)
			}
			if playback != nil && stale {
				playback.paused = p
			}
			return send()
		})
		switch {
		case errors.Is(err, errStatusUnread):
			failures++
			if failures == 1 {
				step("等待音箱", fmt.Sprintf("读取播放状态失败（%v），稍后重试", readErr))
			}
			if time.Now().After(wait) {
				return because{fmt.Errorf("读取音箱播放状态失败（连续 %d 次）：%v", failures, readErr), errStatusUnread}
			}
		case errors.Is(err, errSpeakerBusy):
			if !toldBusy {
				toldBusy = true
				step("等待音箱", fmt.Sprintf("播放器暂未空闲（%s），短暂等待回空闲", describeStatus(busy)))
			}
			if time.Now().After(wait) {
				judged("一直在忙，放弃", busy, attempt+1)
				return because{fmt.Errorf("等待后播放器仍有音频任务，本轮已停止（%s）", describeStatus(busy)), errSpeakerBusy}
			}
		default:
			return err
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(450 * time.Millisecond):
		}
	}
}

var errStatusUnread = errors.New("status unread")

// describeStatus spells out a player reading for the diagnostic record.
// playerAttrs is what a speaker reports, for the run log: whether there is a track, not which.
func playerAttrs(p xiaomi.PlayStatus) []any {
	return []any{"状态", p.Status, "有曲目", p.AudioID != "", "时长ms", p.Duration, "进度ms", p.Position}
}

func describeStatus(p xiaomi.PlayStatus) string {
	name := map[int]string{0: "空闲", xiaomi.PlayPlaying: "播放中", xiaomi.PlayPaused: "暂停", xiaomi.PlayIdle3: "被打断"}[p.Status]
	if name == "" {
		name = "未知"
	}
	parts := []string{fmt.Sprintf("状态 %d %s", p.Status, name)}
	if p.AudioID != "" {
		parts = append(parts, "曲目 "+p.AudioID)
	} else {
		parts = append(parts, "无曲目编号")
	}
	if p.Position >= 0 {
		parts = append(parts, fmt.Sprintf("进度 %.1f 秒", float64(p.Position)/1000))
	}
	if p.Duration > 0 {
		parts = append(parts, fmt.Sprintf("时长 %.1f 秒", float64(p.Duration)/1000))
	}
	return strings.Join(parts, "，")
}

// 一次播报只认自己投出前连续不动的暂停读数。试听、退出提示和新会话
// 不得改变旧播报用于判定结束及开麦的依据。
type speechWait struct {
	paused xiaomi.PlayStatus
	over   string // 已播完的这段语音：音箱停在它上面就是空闲
}

func (w *speechWait) quiet(p xiaomi.PlayStatus) bool {
	if speakerIdle(p) {
		return true
	}
	p.Volume = 0
	return w != nil && p.Status == xiaomi.PlayPaused && (p == w.paused || w.over != "" && p.AudioID == w.over)
}

func (s *Service) rememberClip(deviceID, clipID string) {
	if deviceID == "" || clipID == "" {
		return
	}
	s.mu.Lock()
	if s.lastClips == nil {
		s.lastClips = map[string]string{}
	}
	s.lastClips[deviceID] = clipID
	s.mu.Unlock()
}

func (s *Service) lastClip(deviceID string) string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.lastClips[deviceID]
}

func (s *Service) Preview(ctx context.Context, id string, v Voice, text string) error {
	d, err := s.device(ctx, id)
	if err != nil || !d.InAccount {
		return errors.New("找不到这台音箱")
	}
	_, err = s.say(ctx, d, s.Voice(v), text, nil, false, func(string, string) {})
	return err
}
