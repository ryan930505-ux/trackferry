package takeover

// 定制：单曲之后优先“在线推荐连播”。
//
// 上游 After/ReceiveContinuation 只会用本地曲库随机补歌；曲库为空或音乐服务器
// 超时的时候，一首在线歌播完队列就结束。这里在不改动切歌/跳过/循环/时长状态机
// 的前提下：第一首照常立即开播，后台按当前歌手/风格搜索在线候选并以负 id 的
// outside 条目追加进同一个队列；在线一条都拿不到时，再回退到原来的本地随机。
// 在线音频地址不持久，真正切到那一首时仍由 outsider 按 key 重新解析。

import (
	"context"
	"strings"
	"time"

	"trackferry/internal/listrules"
	"trackferry/internal/routing"
)

const (
	// SettingFollow 是单曲之后的续播来源：online（在线推荐，本定制默认）| library | favorites。
	SettingFollow = "play.follow"

	FollowOnline    = "online"
	FollowLibrary   = "library"
	FollowFavorites = "favorites"
)

const (
	onlineFollowBatch   = 40
	onlineFollowTimeout = 15 * time.Second
)

// FollowSeed 是在线推荐所用的当前歌曲信息。
type FollowSeed struct {
	Title  string
	Artist string
	List   string
	Online string
}

func normalizeFollow(v string) string {
	switch strings.TrimSpace(v) {
	case FollowOnline, FollowLibrary, FollowFavorites:
		return strings.TrimSpace(v)
	default:
		return ""
	}
}

func seedFromRoute(rt *routing.Route) FollowSeed {
	if rt == nil {
		return FollowSeed{}
	}
	return FollowSeed{Title: rt.Title, Artist: rt.Artist, List: rt.List, Online: onlineKey(rt)}
}

// onlineArmed 判断这首单曲是否要走在线推荐。只做本地设置判断，不发起网络请求。
// 未显式设置 play.follow 时，本定制默认启用在线推荐；显式选择曲库/收藏则关闭。
func (d *Dispatcher) onlineArmed(rt *routing.Route) (FollowSeed, bool) {
	if rt == nil || d.OnlineFollow == nil || d.Store == nil {
		return FollowSeed{}, false
	}
	p := LoadPrefs(context.Background(), d.Store)
	if !p.Single {
		return FollowSeed{}, false
	}
	switch normalizeFollow(p.Follow) {
	case FollowLibrary, FollowFavorites:
		return FollowSeed{}, false
	}
	seed := seedFromRoute(rt)
	if strings.TrimSpace(seed.Title) == "" && strings.TrimSpace(seed.Artist) == "" &&
		strings.TrimSpace(seed.List) == "" {
		return FollowSeed{}, false
	}
	return seed, true
}

// startOnlineFollow 在第一首已经开播后后台补歌，避免在线搜索拖慢起播。
func (d *Dispatcher) startOnlineFollow(q *queue, seed FollowSeed) {
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), onlineFollowTimeout)
		defer cancel()
		if d.appendOnlineFollow(ctx, q, seed) == 0 {
			d.appendLibraryFollow(q)
		}
	}()
}

// nextOutsideID 分配一个队列内尚未使用的负 id（在线歌存在 q.outside）。
func nextOutsideID(q *queue) int64 {
	var min int64
	for id := range q.outside {
		if id < min {
			min = id
		}
	}
	return min - 1
}

// appendOnlineFollow 把在线推荐追加到仍在使用的队列，返回追加数量。
// 搜索在锁外进行；队列已被新请求替换或结束时放弃追加。
func (d *Dispatcher) appendOnlineFollow(ctx context.Context, q *queue, seed FollowSeed) int {
	if d.OnlineFollow == nil || q == nil {
		return 0
	}
	items := d.OnlineFollow(ctx, seed, onlineFollowBatch)
	if len(items) == 0 {
		return 0
	}

	d.mu.Lock()
	defer d.mu.Unlock()
	if d.queues[q.dev] != q {
		return 0
	}
	if q.outside == nil {
		q.outside = map[int64]Item{}
	}
	have := make(map[string]bool)
	for _, it := range q.outside {
		if it.Online != "" {
			have[it.Online] = true
		}
	}
	if seed.Online != "" {
		have[seed.Online] = true
	}

	added := 0
	for _, it := range items {
		key := strings.TrimSpace(it.Online)
		if key == "" || have[key] {
			continue
		}
		have[key] = true
		id := nextOutsideID(q)
		q.outside[id] = Item{Online: key, Title: it.Title, Artist: it.Artist}
		q.ids = append(q.ids, id)
		if q.order != nil {
			q.order = append(q.order, id)
		}
		added++
	}
	if added > 0 {
		q.solo = false
		q.drift = true
		if strings.TrimSpace(q.list) == "" {
			q.list = "在线推荐"
		}
	}
	return added
}

// appendLibraryFollow 在在线推荐一无所获时，按原设置从曲库/收藏随机补歌兜底。
func (d *Dispatcher) appendLibraryFollow(q *queue) {
	if d.Random == nil || q == nil {
		return
	}
	ids := d.Random(listrules.Follow)
	if len(ids) == 0 {
		return
	}

	d.mu.Lock()
	defer d.mu.Unlock()
	if d.queues[q.dev] != q {
		return
	}
	exist := make(map[int64]bool, len(q.ids))
	for _, id := range q.ids {
		exist[id] = true
	}
	cur := int64(-1)
	if q.pos >= 0 && q.pos < len(q.ids) {
		cur = q.ids[q.pos]
	}
	added := 0
	for _, id := range ids {
		if id == 0 || id == cur || exist[id] {
			continue
		}
		exist[id] = true
		q.ids = append(q.ids, id)
		if q.order != nil {
			q.order = append(q.order, id)
		}
		added++
	}
	if added > 0 {
		q.solo = false
		if strings.TrimSpace(q.list) == "" {
			q.list = "接着随机放"
		}
	}
}
