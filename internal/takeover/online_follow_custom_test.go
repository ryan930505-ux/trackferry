package takeover

import (
	"context"
	"slices"
	"testing"
	"time"

	"trackferry/internal/routing"
)

func singleFollowQueue(d *Dispatcher) *queue {
	q := &queue{dev: "d1", hardware: "LX06", ids: []int64{0}, solo: true, drift: true}
	q.order = slices.Clone(q.ids)
	d.enqueue(q)
	return q
}

func TestOnlineFollowAppendsOutsideItems(t *testing.T) {
	d, _, _, _ := queueSetup(t)
	q := singleFollowQueue(d)
	d.OnlineFollow = func(_ context.Context, _ FollowSeed, n int) []Item {
		return []Item{
			{Online: "k1", Title: "浪子的心情", Artist: "叶启田"},
			{Online: "k2", Title: "杯中影", Artist: "叶启田"},
			{Online: "seed", Title: "爱拼才会赢", Artist: "叶启田"}, // 与种子同 key，排除
			{Online: "k1", Title: "重复 key"},                 // 批内去重
			{Online: "", Title: "没有 key"},                   // 排除
		}
	}

	added := d.appendOnlineFollow(context.Background(), q, FollowSeed{Online: "seed"})
	if added != 2 {
		t.Fatalf("added = %d, want 2", added)
	}
	if q.solo || q.list != "在线推荐" || !q.drift {
		t.Fatalf("queue not opened: solo=%v list=%q drift=%v", q.solo, q.list, q.drift)
	}
	if len(q.ids) != 3 || len(q.order) != 3 { // 种子占位 + 2
		t.Fatalf("ids/order len = %d/%d", len(q.ids), len(q.order))
	}
	var neg int
	for _, id := range q.ids[1:] {
		if id >= 0 {
			t.Fatalf("new online ids must be negative, got %d", id)
		}
		if _, ok := q.outside[id]; !ok {
			t.Fatalf("outside missing for %d", id)
		}
		neg++
	}
	if neg != 2 {
		t.Fatalf("want 2 negative slots, got %d", neg)
	}
}

func TestOnlineFollowDroppedWhenQueueReplaced(t *testing.T) {
	d, _, q, _ := queueSetup(t)
	d.OnlineFollow = func(context.Context, FollowSeed, int) []Item {
		return []Item{{Online: "k1", Title: "歌"}}
	}
	other := &queue{dev: "d1", ids: []int64{1}}
	d.enqueue(other) // 新的播放请求替换了旧队列

	if added := d.appendOnlineFollow(context.Background(), q, FollowSeed{}); added != 0 {
		t.Fatalf("stale queue must not be appended, added=%d", added)
	}
	if len(q.ids) != 4 || q.outside != nil {
		t.Fatal("stale queue was mutated")
	}
}

func TestLibraryFallbackWhenOnlineEmpty(t *testing.T) {
	d, _, _, _ := queueSetup(t)
	q := singleFollowQueue(d)
	d.Random = func(int) []int64 { return []int64{8, 9, 0} } // 0 是种子占位，排除

	d.appendLibraryFollow(q)
	if q.solo || q.list != "接着随机放" {
		t.Fatalf("fallback did not open queue: solo=%v list=%q", q.solo, q.list)
	}
	last := q.ids[len(q.ids)-2:]
	if !slices.Equal(last, []int64{8, 9}) {
		t.Fatalf("want 8,9 appended, got %v", q.ids)
	}
	if len(q.order) != len(q.ids) {
		t.Fatalf("order/ids length mismatch: %d/%d", len(q.order), len(q.ids))
	}
}

func TestOnlineArmedBySettings(t *testing.T) {
	d, _, _, _ := queueSetup(t)
	ctx := context.Background()
	rt := routing.ForTest("爱拼才会赢", "叶启田")

	// 未设置 follow：本定制默认在线（provider 已装配）。
	d.OnlineFollow = func(context.Context, FollowSeed, int) []Item { return nil }
	if _, ok := d.onlineArmed(rt); !ok {
		t.Fatal("default should arm online follow")
	}

	if err := d.Store.SetSetting(ctx, SettingFollow, FollowLibrary); err != nil {
		t.Fatal(err)
	}
	if _, ok := d.onlineArmed(rt); ok {
		t.Fatal("library choice must not arm online")
	}

	if err := d.Store.SetSetting(ctx, SettingFollow, FollowOnline); err != nil {
		t.Fatal(err)
	}
	if _, ok := d.onlineArmed(rt); !ok {
		t.Fatal("explicit online should arm")
	}

	if err := d.Store.SetSetting(ctx, SettingSingle, "off"); err != nil {
		t.Fatal(err)
	}
	if _, ok := d.onlineArmed(rt); ok {
		t.Fatal("single-off must not arm")
	}

	// 没有注入 provider（如测试/demo）时不启用，回退旧行为。
	d2, _, _, _ := queueSetup(t)
	if _, ok := d2.onlineArmed(rt); ok {
		t.Fatal("nil provider must not arm")
	}
}

func TestAfterAppendsOnlineFollowAsynchronously(t *testing.T) {
	d, _, _, _ := queueSetup(t)
	ctx := context.Background()
	if err := d.Store.SetSetting(ctx, SettingFollow, FollowOnline); err != nil {
		t.Fatal(err)
	}
	d.OnlineFollow = func(context.Context, FollowSeed, int) []Item {
		return []Item{{Online: "a", Title: "甲歌"}, {Online: "b", Title: "乙歌"}}
	}

	d.After("d1", "LX06", 0, routing.ForTest("种子", "歌手"), false)

	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		d.mu.Lock()
		q := d.queues["d1"]
		ready := q != nil && len(q.ids) >= 3 && !q.solo && q.list == "在线推荐"
		d.mu.Unlock()
		if ready {
			return
		}
		time.Sleep(5 * time.Millisecond)
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	q := d.queues["d1"]
	t.Fatalf("online follow not appended: %#v", q)
}
