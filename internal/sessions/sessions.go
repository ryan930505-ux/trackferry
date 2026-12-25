// Package sessions 保管播放会话：每台设备自己的播放列表和放到哪，存在数据库里，用到时才读进内存。
// 排队规则都在 internal/playlist；这里只管归谁、什么时候写、什么时候放掉。
//
// 同一份会话的操作排队做，不同会话互不等待。写数据库不占着会话，曲库扫描占住写连接时照样能切歌。
package sessions

import (
	"cmp"
	"context"
	crand "crypto/rand"
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"maps"
	"slices"
	"sync"
	"time"

	"trackferry/internal/library"
	"trackferry/internal/logx"
	"trackferry/internal/playlist"
	"trackferry/internal/store"
)

const (
	listDelay = 2 * time.Second  // 清单变了，等这么久一起写
	turnDelay = time.Second      // 换歌、暂停，等这么久一起写：连按几下下一首只写一次
	tickEvery = 15 * time.Second // 只是秒数在走，最多这么久写一次；写失败也隔这么久再试
	sweepTime = time.Minute      // 多久收拾一次内存
	idleAfter = 10 * time.Minute // 这么久没用就从内存放掉
	keepOpen  = 24               // 内存里最多留几份；打乱的 17 万首一份约 2.5 MB
	keepFor   = 30 * 24 * time.Hour
	closeWait = 5 * time.Second // 停服时最多重试这么久；整个停服容器只给 20 秒
	// 记住做过的多少个操作。会话还在就可能有晚到的重发，所以按一份会话一辈子够用来定：
	// 每天改 600 多次、连着 30 天也不会忘。一个 8 字节，最多 160 KB，平常几十个。
	keepDone = 20000
)

// ErrNotFound：没有这份会话，或者它不是你的。两种情况不区分。
var ErrNotFound = errors.New("这份播放列表已经不在了")

// ErrStale：这个 key 建过的那份已经不在了。是晚到的重发，丢掉就好。
var ErrStale = store.ErrStaleCreate

// Owner 是会话归谁：账号加上哪一次登录。
type Owner = store.PlayOwner

// Origin 是一份列表从哪来。
type Origin struct {
	List       string          `json:"list,omitempty"`        // 显示的名字
	PlaylistID string          `json:"playlist_id,omitempty"` // 记着进度的歌单、专辑或文件夹，上报进度用
	Source     json.RawMessage `json:"source,omitempty"`      // 能重新展开的来源；手选的歌和手动改过的列表没有
	Follow     bool            `json:"follow,omitempty"`      // 后面接了随机的歌，也能重新挑；手动改过就不再挑
}

// Service 管着全部会话。
type Service struct {
	st  *store.Store
	lib *library.Library
	log *slog.Logger

	mu   sync.Mutex
	open map[string]*session
}

// session 是读进内存的一份会话。list 为 nil 表示还没读，或者已经被删掉。
type session struct {
	id   string
	pins int // 正在用它的请求数，归 Service.mu 管

	saving sync.Mutex // 一次只写一份，先后不乱
	mu     sync.Mutex // 以下归它管
	owner  Owner
	list   *playlist.List
	done   []uint64 // 做过的操作：keyMark，加上最低两位的 playlist.Step
	// 放到哪一首在 list 里
	position, seq int64
	used          time.Time
	origin        Origin
	checked       int64 // 按哪一版曲库找回过失效的歌
	asked         int64 // 按哪一版曲库看过要不要重新展开

	touched time.Time // 最近一次访问，只用来决定什么时候放掉
	saved   time.Time
	listNew bool // 清单还没写
	posNew  bool // 位置还没写
	writing bool
	failed  bool
	timer   *time.Timer
	due     time.Time
}

func New(st *store.Store, lib *library.Library, log *slog.Logger) *Service {
	return &Service{st: st, lib: lib, log: log, open: map[string]*session{}}
}

// State 是一份会话现在的样子。
type State struct {
	ID         string
	Rev        uint64
	Total      int
	Mode       playlist.Mode
	Current    playlist.Entry // 列表空了时 Slot 是 -1
	PositionMS int64
	Seq        int64
	UsedAt     time.Time
	Saved      bool // 最近一次写盘是成功的
	Origin     Origin
}

func (e *session) state() State {
	now, ok := e.list.Current()
	if !ok {
		now.Slot, now.Index = -1, -1
	}
	return State{e.id, e.list.Rev(), e.list.Len(), e.list.Mode(), now, e.position, e.seq, e.used, !e.failed, e.origin}
}

// Create 用排好的列表建一份会话，成为这台设备当前的列表，原来的留作「上一张」。
// 同一个 key 重发时返回已经建好的那份；那份已经不在了就返回 ErrStale，不再建。登录已经失效返回 ErrNotFound。
func (s *Service) Create(ctx context.Context, owner Owner, key string, list *playlist.List, positionMS int64, from Origin) (id string, err error) {
	raw := make([]byte, 16)
	crand.Read(raw)
	now := time.Now()
	e := &session{id: hex.EncodeToString(raw), owner: owner, list: list, position: positionMS, used: now, touched: now, saved: now, origin: from}
	// 正在用的、刚放回来的可能还没写盘，先记下，才不会被当成最久没用的挤掉。
	if err := s.touch(ctx, owner.User); err != nil {
		return "", err
	}
	row := e.row(true)
	row.CreateKey = key
	id, dropped, err := s.st.AddPlaySession(ctx, row)
	if errors.Is(err, store.ErrNotFound) {
		return "", ErrNotFound
	}
	if err != nil {
		return "", err
	}
	s.forget(dropped)
	s.mu.Lock()
	if id == e.id && s.open[id] == nil { // 同一个 key 的重发可能已经先把它读进来了
		s.open[id] = e
	}
	s.mu.Unlock()
	for _, old := range s.sweep() {
		_ = s.save(context.WithoutCancel(ctx), old)
	}
	s.sweepLater()
	return id, nil
}

// Created 是用这个 key 建过的会话，没建过是空的；建过但已经不在了，返回 ErrStale。
func (s *Service) Created(ctx context.Context, owner Owner, key string) (string, error) {
	return s.st.PlaySessionCreated(ctx, owner, key)
}

// held 是现在内存里的。
func (s *Service) held() []*session {
	s.mu.Lock()
	defer s.mu.Unlock()
	return slices.Collect(maps.Values(s.open))
}

// touch 把内存里的使用时间记进数据库，要按最久没用来清理之前调用。user 为 0 是所有账号。
func (s *Service) touch(ctx context.Context, user int64) error {
	used := map[string]int64{}
	for _, e := range s.held() {
		e.mu.Lock()
		if e.list != nil && (user == 0 || e.owner.User == user) {
			used[e.id] = e.used.UnixMilli()
		}
		e.mu.Unlock()
	}
	if err := s.st.TouchPlaySessions(ctx, used); !errors.Is(err, store.ErrNotFound) {
		return err
	}
	return nil // 有的刚被删掉
}

// row 是要写进数据库的样子。
func (e *session) row(withList bool) store.PlaySession {
	now := e.state()
	p := store.PlaySession{ID: e.id, Owner: e.owner, Slot: now.Current.Slot, Round: now.Current.Round, Position: e.position, Seq: e.seq, UsedMS: e.used.UnixMilli()}
	if withList {
		origin, _ := json.Marshal(e.origin)
		p.List, p.Origin = e.list.Encode(), string(origin)
		for _, mark := range e.done {
			p.Done = binary.LittleEndian.AppendUint64(p.Done, mark)
		}
	}
	return p
}

// stepBits 是 session.done 里留给 playlist.Step 的位。
const stepBits = 3

// keyMark 是一个操作的键存下来的样子，stepBits 那两位空着。
func keyMark(key string) uint64 {
	sum := sha256.Sum256([]byte(key))
	return binary.LittleEndian.Uint64(sum[:]) &^ stepBits
}

// did 说这个键的操作做过没有，做过的话当时该怎么出声。
func (e *session) did(mark uint64) (playlist.Step, bool) {
	i := slices.IndexFunc(e.done, func(was uint64) bool { return was&^stepBits == mark })
	if i < 0 {
		return playlist.Keep, false
	}
	return playlist.Step(e.done[i] & stepBits), true
}

// View 看一份会话。look 里不能留着 list 不还。
func (s *Service) View(ctx context.Context, owner Owner, id string, look func(State, *playlist.List)) error {
	return s.with(ctx, owner, id, func(e *session) { look(e.state(), e.list) })
}

// Restore 把留着的一张放回来，成为当前这张，歌和进度都是原来的。
func (s *Service) Restore(ctx context.Context, owner Owner, id string) error {
	var used time.Time
	if err := s.with(ctx, owner, id, func(e *session) {
		e.used = time.Now()
		used = e.used
		e.posNew = true
		s.later(e, turnDelay)
	}); err != nil {
		return err
	}
	// 当场记下：同时在建新的一张时，要么它不会被挤掉，要么在这里就知道已经被挤掉了。
	// 数据库正忙就不等，和别的改动一样稍后再写。
	ctx, cancel := context.WithTimeout(ctx, 2*time.Second)
	defer cancel()
	if errors.Is(s.st.TouchPlaySessions(ctx, map[string]int64{id: used.UnixMilli()}), store.ErrNotFound) {
		return ErrNotFound
	}
	return nil
}

// IDs 是这台设备留着的会话。大致是最近用的在前，准确的先后看各自的 UsedAt。
func (s *Service) IDs(ctx context.Context, owner Owner) ([]string, error) {
	return s.st.PlaySessionIDs(ctx, owner)
}

// Delete 删掉一份会话；id 为空时清掉这台设备的全部。
func (s *Service) Delete(ctx context.Context, owner Owner, id string) error {
	ids, err := s.st.DeletePlaySession(ctx, owner, id)
	s.forget(ids)
	return err
}

// with 独占一份会话去做 do，不在内存就先读回来。
func (s *Service) with(ctx context.Context, owner Owner, id string, do func(*session)) error {
	s.mu.Lock()
	e := s.open[id]
	if e == nil {
		e = &session{id: id}
		s.open[id] = e
	}
	e.pins++
	s.mu.Unlock()
	e.mu.Lock()
	loaded := false
	defer func() {
		empty := e.list == nil
		e.mu.Unlock()
		s.mu.Lock()
		if e.pins--; e.pins == 0 && empty && s.open[id] == e {
			delete(s.open, id)
		}
		s.mu.Unlock()
		if loaded {
			s.sweepLater()
		}
	}()
	if e.list == nil {
		if err := s.load(ctx, e, owner); err != nil {
			return err
		}
		loaded = true
	}
	if e.owner != owner {
		return ErrNotFound
	}
	e.touched = time.Now()
	s.heal(ctx, e)
	do(e)
	return nil
}

// load 从数据库读回一份。读坏了的当作没有，并删掉；更新版本写的留着，升级回去还能用。
func (s *Service) load(ctx context.Context, e *session, owner Owner) error {
	p, err := s.st.PlaySession(ctx, owner, e.id)
	if errors.Is(err, store.ErrNotFound) {
		return ErrNotFound
	}
	if err != nil {
		return err
	}
	list, err := playlist.Decode(p.List)
	if err != nil {
		s.log.Warn("播放列表　存的数据读不出来", "原因", err)
		if errors.Is(err, playlist.ErrCorrupt) {
			_, _ = s.st.DeletePlaySession(ctx, owner, e.id)
		}
		return ErrNotFound
	}
	if _, ok := list.Current(); ok && (p.Slot < 0 || list.Select(p.Slot, p.Round) != nil) {
		p.Position = 0 // 对不上就停在清单自己记的那首，秒数是别的歌的，不能用
	}
	e.origin, e.checked, e.asked = Origin{}, 0, 0
	_ = json.Unmarshal([]byte(p.Origin), &e.origin)
	e.done = nil
	for b := p.Done; len(b) >= 8; b = b[8:] {
		e.done = append(e.done, binary.LittleEndian.Uint64(b))
	}
	e.owner, e.list, e.position, e.seq = owner, list, p.Position, p.Seq
	e.used, e.saved = time.UnixMilli(p.UsedMS), time.Now()
	e.listNew, e.posNew, e.failed = false, false, false
	return nil
}

// later 约好最迟 wait 之后写盘；已经约了更早的就不动。
func (s *Service) later(e *session, wait time.Duration) {
	due := time.Now().Add(wait)
	if !e.due.IsZero() && !due.Before(e.due) {
		return
	}
	e.due = due
	if e.timer != nil {
		e.timer.Stop()
	}
	e.timer = time.AfterFunc(max(wait, 0), func() {
		defer logx.Recover(s.log, "播放列表")
		_ = s.save(context.Background(), e)
		s.sweepLater()
	})
}

// save 把没写的写下去。清单没写时位置和它一起写，两边不会对不上。没写成会自动再试，也返回错误。
func (s *Service) save(ctx context.Context, e *session) error {
	e.saving.Lock()
	defer e.saving.Unlock()
	e.mu.Lock()
	e.due = time.Time{}
	if e.list == nil || !e.listNew && !e.posNew {
		e.mu.Unlock()
		return nil
	}
	withList := e.listNew
	row := e.row(withList)
	e.listNew, e.posNew, e.writing = false, false, true
	e.mu.Unlock()

	ctx, cancel := context.WithTimeout(ctx, 30*time.Second)
	err := s.st.SavePlaySession(ctx, row)
	cancel()

	e.mu.Lock()
	defer e.mu.Unlock()
	e.writing = false
	switch {
	case err == nil:
		e.saved, e.failed = time.Now(), false
	case errors.Is(err, store.ErrNotFound): // 已经退出登录或清掉了
		e.list, err = nil, nil
	default:
		if !e.failed {
			s.log.Warn("播放列表　没存进数据库，稍后再试", "原因", err)
		}
		e.failed, e.posNew, e.listNew = true, true, e.listNew || withList
		s.later(e, tickEvery)
	}
	return err
}

// forget 把已经删掉的从内存拿走。
func (s *Service) forget(ids []string) {
	for _, id := range ids {
		s.mu.Lock()
		e := s.open[id]
		delete(s.open, id)
		s.mu.Unlock()
		if e != nil {
			e.mu.Lock()
			e.list = nil
			e.mu.Unlock()
		}
	}
}

// 写完再查时，最久没用的可能换了，仍超出的也要安排写盘。
func (s *Service) sweepLater() {
	for _, old := range s.sweep() {
		old.mu.Lock()
		// 正在写的写完会再查，失败的按原定时间重试。
		if !old.writing && !old.failed && (old.listNew || old.posNew) {
			s.later(old, 0)
		}
		old.mu.Unlock()
	}
}

// sweep 放掉很久没用的，再多就从最久没用的放起。正在用的留着。
// 该放掉却还没写完的，返回给调用方：写完再来一次才能放。
func (s *Service) sweep() (unsaved []*session) {
	s.mu.Lock()
	defer s.mu.Unlock()
	type idle struct {
		*session
		at   time.Time
		busy bool
	}
	var rest []idle
	for id, e := range s.open {
		if e.pins > 0 || !e.mu.TryLock() {
			continue
		}
		x, empty := idle{e, e.touched, e.listNew || e.posNew || e.writing}, e.list == nil
		e.mu.Unlock()
		if empty || !x.busy && time.Since(x.at) > idleAfter {
			delete(s.open, id)
		} else {
			rest = append(rest, x)
		}
	}
	if over := len(s.open) - keepOpen; over > 0 {
		slices.SortFunc(rest, func(a, b idle) int { return a.at.Compare(b.at) })
		for _, x := range rest[:min(over, len(rest))] {
			if x.busy {
				unsaved = append(unsaved, x.session)
			} else {
				delete(s.open, x.id)
			}
		}
	}
	return unsaved
}

// Run 定时收拾内存，每天清一次很久没用的，直到 ctx 结束。
func (s *Service) Run(ctx context.Context) {
	tick := time.NewTicker(sweepTime)
	defer tick.Stop()
	var pruned time.Time
	for {
		if time.Since(pruned) >= 24*time.Hour {
			pruned = time.Now()
			err := s.touch(ctx, 0)
			if err == nil {
				err = s.st.PrunePlaySessions(ctx, pruned.Add(-keepFor))
			}
			if err != nil && ctx.Err() == nil {
				s.log.Warn("播放列表　没清掉很久没用的", "原因", err)
			}
		}
		s.dropDeleted(ctx)
		s.sweep()
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		}
	}
}

// dropDeleted 放掉数据库里已经没有的：退出登录时由数据库的触发器删，内存在这里跟上。
func (s *Service) dropDeleted(ctx context.Context) {
	s.mu.Lock()
	held := make([]string, 0, len(s.open))
	for id := range s.open {
		held = append(held, id)
	}
	s.mu.Unlock()
	if len(held) == 0 {
		return
	}
	ids, err := s.st.AllPlaySessionIDs(ctx)
	if err != nil {
		return
	}
	s.forget(slices.DeleteFunc(held, func(id string) bool { return slices.Contains(ids, id) }))
}

// Close 写完所有没写的，写不进去就再试几次；还是不行，返回有几份没存下。要在数据库关闭之前调用。
func (s *Service) Close() error {
	ctx, cancel := context.WithTimeout(context.Background(), closeWait)
	defer cancel()
	for {
		var bad []*session
		var why error
		for _, e := range s.held() {
			if err := s.save(ctx, e); err != nil {
				bad, why = append(bad, e), cmp.Or(why, err)
			}
		}
		if len(bad) == 0 {
			return nil
		}
		select {
		case <-time.After(closeWait / 10):
			continue
		case <-ctx.Done():
		}
		for _, e := range bad { // 数据库就要关了，别再定时去写
			e.mu.Lock()
			if e.timer != nil {
				e.timer.Stop()
			}
			e.due = time.Time{}
			e.mu.Unlock()
		}
		return fmt.Errorf("%d 份播放列表最后的改动没存下：%w", len(bad), why)
	}
}
