package sessions_test

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"path/filepath"
	"reflect"
	"slices"
	"sync"
	"testing"
	"testing/synctest"
	"time"

	. "trackferry/internal/sessions"

	"trackferry/internal/library"
	"trackferry/internal/playlist"
	"trackferry/internal/store"
	"trackferry/internal/store/storetest"
)

var quiet = slog.New(slog.NewTextHandler(io.Discard, nil))

// home 是一台服务器：一个管理员、一个成员，各登录几次。
type home struct {
	t   testing.TB
	dir string
	st  *store.Store
	lib *library.Library // 只有核对失效的歌时才有
	*Service
	member int64
}

func newHome(t testing.TB) *home {
	h := &home{t: t, dir: t.TempDir()}
	h.st = storetest.Open(t, h.dir)
	h.Service = New(h.st, h.lib, quiet)
	cred := store.AdminCredential{Hash: []byte("h"), Salt: []byte("s"), Iterations: 1}
	if err := h.st.SetAdminCredential(t.Context(), cred, false); err != nil {
		t.Fatal(err)
	}
	u, err := h.st.CreateMember(t.Context(), "mama", "妈妈", cred)
	if err != nil {
		t.Fatal(err)
	}
	h.member = u.ID
	return h
}

func (h *home) login(user int64, token string) Owner {
	h.t.Helper()
	if err := h.st.CreateSessionForUser(h.t.Context(), user, token, time.Now().Add(90*24*time.Hour), token); err != nil {
		h.t.Fatal(err)
	}
	return store.WebOwner(user, token)
}

func (h *home) app(user int64, id string) Owner {
	h.t.Helper()
	if err := h.st.CreateClientDevice(h.t.Context(), store.ClientDevice{ID: id, UserID: user, Name: id, Platform: "phone"}, []byte(id)); err != nil {
		h.t.Fatal(err)
	}
	return store.AppOwner(user, id)
}

func songs(n int) []playlist.Song {
	out := make([]playlist.Song, n)
	for i := range out {
		out[i].ID = int64(i + 1)
	}
	return out
}

func list(t testing.TB, in []playlist.Song, start int, mode playlist.Mode) *playlist.List {
	t.Helper()
	l, err := playlist.New(in, start, mode, 7)
	if err != nil {
		t.Fatal(err)
	}
	return l
}

func (h *home) create(o Owner, key string, n int, mode playlist.Mode) string {
	h.t.Helper()
	id, err := h.Create(h.t.Context(), o, key, list(h.t, songs(n), 0, mode), 0, Origin{})
	if err != nil {
		h.t.Fatal(err)
	}
	return id
}

type look struct {
	State
	Order []int64
}

func (h *home) look(o Owner, id string) (l look, err error) {
	err = h.View(context.Background(), o, id, func(st State, list *playlist.List) {
		l.State = st
		for _, e := range list.Page(0, list.Len()) {
			l.Order = append(l.Order, e.Song.ID)
		}
	})
	return l, err
}

func (h *home) see(o Owner, id string) look {
	h.t.Helper()
	l, err := h.look(o, id)
	if err != nil {
		h.t.Fatal(err)
	}
	return l
}

func (h *home) do(o Owner, id string, rev uint64, ops ...Op) Result {
	h.t.Helper()
	r, err := h.Apply(context.Background(), o, id, rev, ops, 50, 200)
	if err != nil {
		h.t.Fatal(err)
	}
	return r
}

func (h *home) rows() (n int) {
	h.t.Helper()
	ids, err := h.st.AllPlaySessionIDs(h.t.Context())
	if err != nil {
		h.t.Fatal(err)
	}
	return len(ids)
}

// restart 模拟服务重启：写完、关掉、用同一个数据库重新开。
func (h *home) restart() {
	h.t.Helper()
	if err := h.Close(); err != nil {
		h.t.Fatal(err)
	}
	h.Service = New(h.st, h.lib, quiet)
}

// raw 绕过服务直接改数据库，用来造坏数据和写入失败。
func (h *home) raw(queries ...string) {
	h.t.Helper()
	db, err := sql.Open("sqlite", "file:"+filepath.Join(h.dir, "t.db")+"?_pragma=busy_timeout(5000)")
	if err != nil {
		h.t.Fatal(err)
	}
	defer db.Close()
	for _, q := range queries {
		if _, err := db.Exec(q); err != nil {
			h.t.Fatal(q, err)
		}
	}
}

func insert(key string, last bool, ids ...int64) Op {
	op := Op{Do: Insert, Key: key, Last: last}
	for _, id := range ids {
		op.Songs = append(op.Songs, playlist.Song{ID: id})
	}
	return op
}

func TestOnlyItsOwnLoginSeesASession(t *testing.T) {
	t.Parallel()
	h := newHome(t)
	mine, other, mama := h.login(1, "a"), h.login(1, "b"), h.login(h.member, "c")
	id := h.create(mine, "k", 3, playlist.Loop)
	for _, loaded := range []bool{true, false} {
		if !loaded {
			h.restart()
		}
		for _, o := range []Owner{other, mama, h.app(h.member, fmt.Sprint("p", loaded)), {User: h.member, Device: mine.Device}, {}} {
			if _, err := h.look(o, id); !errors.Is(err, ErrNotFound) {
				t.Fatal("别人看得到", o, err)
			}
			if _, err := h.Apply(t.Context(), o, id, 0, []Op{{Do: Clear, Key: "x"}}, 0, 0); !errors.Is(err, ErrNotFound) {
				t.Fatal("别人改得了", o, err)
			}
			if err := h.Restore(t.Context(), o, id); !errors.Is(err, ErrNotFound) {
				t.Fatal(err)
			}
			if err := h.Delete(t.Context(), o, id); err != nil {
				t.Fatal(err)
			}
			if ids, err := h.IDs(t.Context(), o); err != nil || len(ids) != 0 {
				t.Fatal(ids, err)
			}
		}
		if got := h.see(mine, id); got.Total != 3 {
			t.Fatal("被别人动过", got)
		}
	}
	if _, err := h.look(mine, "没有这个编号"); !errors.Is(err, ErrNotFound) {
		t.Fatal(err)
	}
}

func TestRestartKeepsListPlaceAndRound(t *testing.T) {
	t.Parallel()
	h := newHome(t)
	me := h.login(1, "a")
	online := playlist.Online{Source: "s", Origin: "o", Key: "s:1", Title: "歌", Artist: "人", Album: "辑", Cover: "图", DurationMS: 9}
	id := h.create(me, "k", 50, playlist.Shuffle)
	h.do(me, id, 0, Op{Do: Insert, Key: "i", Songs: []playlist.Song{{Online: &online}}})
	var next playlist.Entry
	_ = h.View(t.Context(), me, id, func(_ State, l *playlist.List) { next = l.Page(l.Len()+3, 1)[0] }) // 下一轮的第 4 首
	r := h.do(me, id, 1, Op{Do: At, Slot: next.Slot, Round: next.Round, PositionMS: 42000, Seq: 7, Paused: true})
	if r.Changed || r.State.Current != next {
		t.Fatal("进下一轮后不对", r.State, next)
	}
	was := h.see(me, id)
	h.restart()
	got := h.see(me, id)
	got.UsedAt, was.UsedAt = time.Time{}, time.Time{}
	if !reflect.DeepEqual(got, was) || got.PositionMS != 42000 || got.Seq != 7 || got.Current.Round != 1 {
		t.Fatal("重启后不一样", got, was)
	}
	// 重启前做过的插入，重发时不再做。
	if r := h.do(me, id, got.Rev, insert("i", false, 999)); r.Changed || r.State.Total != 51 {
		t.Fatal("重发又插了一次", r.State)
	}
}

func TestRepeatedLateAndStaleOps(t *testing.T) {
	t.Parallel()
	h := newHome(t)
	me := h.login(1, "a")
	id := h.create(me, "k", 5, playlist.Loop)
	if again := h.create(me, "k", 9, playlist.Order); again != id || h.rows() != 1 {
		t.Fatal("同一个 key 建了两份")
	}
	r := h.do(me, id, 0, insert("a", false, 10))
	if !r.Changed || r.State.Rev != 1 || len(r.Window) == 0 {
		t.Fatal("插入后要给新窗口", r)
	}
	h.do(me, id, 1, insert("b", true, 11))
	if r = h.do(me, id, 2, insert("a", false, 10)); r.Changed || r.State.Rev != 2 {
		t.Fatal("重发改了列表", r.State)
	}
	// 清空的重发晚到，不能把后来加的清掉。
	h.do(me, id, 2, Op{Do: Clear, Key: "c"}, insert("d", true, 12))
	h.do(me, id, 2, Op{Do: Clear, Key: "c"})
	if got := h.see(me, id).Order; !slices.Equal(got, []int64{1, 12}) {
		t.Fatal(got)
	}

	id = h.create(me, "k2", 5, playlist.Loop)
	h.do(me, id, 0, Op{Do: At, Slot: 3, PositionMS: 100, Seq: 5})
	r = h.do(me, id, 0, Op{Do: At, Slot: 1, PositionMS: 900, Seq: 4}, Op{Do: At, Slot: 1, PositionMS: 900, Seq: 5})
	if r.Changed || r.State.Current.Slot != 3 || r.State.PositionMS != 100 {
		t.Fatal("旧位置盖掉了新的", r.State)
	}
	// 删正在放的：换到下一首，从头放；之后还报那首的位置，就说它不在了。
	r = h.do(me, id, 0, Op{Do: Remove, Key: "r", Slot: 3})
	if r.State.Current.Slot != 4 || r.State.PositionMS != 0 {
		t.Fatal(r.State)
	}
	r = h.do(me, id, 1, Op{Do: At, Slot: 3, Seq: 6}, Op{Do: Move, Key: "m", Slot: 3, After: 0}, Op{Do: Swap, Key: "s", Slot: 3, Songs: songs(1)})
	if !slices.Equal(r.Gone, []int{3, 3, 3}) || !r.Changed || len(r.Window) == 0 || r.State.Current.Slot != 4 || r.State.Rev != 1 {
		t.Fatal(r)
	}
	if r = h.do(me, id, 1, Op{Do: Move, Key: "m2", Slot: 1, After: 3}); !slices.Equal(r.Gone, []int{3}) {
		t.Fatal("不在的是 3，不是 1", r.Gone)
	}
	// 手里的旧了：操作照做，同时给新窗口。
	r = h.do(me, id, 0, Op{Do: At, Slot: 0, Seq: 7})
	if !r.Changed || r.State.Current.Slot != 0 || len(r.Window) == 0 {
		t.Fatal(r)
	}
	if r = h.do(me, id, 1, insert("p", false, 1)); !slices.Equal(r.Playing, []string{"p"}) || r.Changed {
		t.Fatal(r)
	}
}

func TestConcurrentOpsOnOneSession(t *testing.T) {
	t.Parallel()
	h := newHome(t)
	me := h.login(1, "a")
	id, other := h.create(me, "k", 1, playlist.Loop), h.create(me, "k2", 1, playlist.Loop)
	var wg sync.WaitGroup
	for w := range 8 {
		wg.Go(func() {
			for i := range 25 {
				song := int64(100 + w*25 + i)
				for range 2 { // 每个都重发一次
					if _, err := h.Apply(context.Background(), me, id, 0, []Op{insert(fmt.Sprint(song), i%2 == 0, song)}, 5, 5); err != nil {
						t.Error(err)
					}
				}
				h.look(me, other)
				if i%10 == 0 {
					h.Close() // 边改边写
				}
			}
		})
	}
	wg.Wait()
	h.restart()
	got := h.see(me, id)
	slices.Sort(got.Order)
	if len(got.Order) != 201 || len(slices.Compact(got.Order)) != 201 || got.Rev != 200 {
		t.Fatal("丢了或重了", len(got.Order), got.Rev)
	}
}

func TestKeepsThreePerDeviceForThirtyDays(t *testing.T) {
	t.Parallel()
	synctest.Test(t, func(t *testing.T) {
		h := newHome(t)
		me, phone := h.login(1, "a"), h.app(1, "p")
		h.create(phone, "k", 2, playlist.Loop)
		var ids []string
		for i := range 4 {
			ids = append(ids, h.create(me, fmt.Sprint(i), i+2, playlist.Loop))
			time.Sleep(time.Minute)
			if i == 2 { // 放回最早那张：该被挤掉的变成第二张
				if err := h.Restore(t.Context(), me, ids[0]); err != nil {
					t.Fatal(err)
				}
				time.Sleep(time.Minute)
			}
		}
		if got, _ := h.IDs(t.Context(), me); !slices.Equal(got, []string{ids[3], ids[0], ids[2]}) {
			t.Fatal("留下的不对", got, ids)
		}
		if _, err := h.look(me, ids[1]); !errors.Is(err, ErrNotFound) || h.rows() != 4 {
			t.Fatal(err)
		}

		ctx, stop := context.WithCancel(t.Context())
		go h.Run(ctx)
		time.Sleep(29 * 24 * time.Hour)
		h.do(me, ids[3], 0, Op{Do: At, Slot: 1, Seq: 1})
		time.Sleep(3 * 24 * time.Hour)
		if got, _ := h.IDs(t.Context(), me); !slices.Equal(got, ids[3:]) || h.rows() != 1 {
			t.Fatal("30 天没用的没删，或删多了", got)
		}
		stop()
		h.Close()
		synctest.Wait()
	})
}

// 退出、踢下线、改密码、停用、删成员、登录过期，走哪条路都立即清空，内存里的也写不回去。
func TestSignedOutMeansGone(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	yes := true
	for name, out := range map[string]func(h *home) error{
		"网页退出": func(h *home) error { return h.st.DeleteSession(ctx, "web") },
		"踢网页": func(h *home) error {
			l, _ := h.st.ListUserSessions(ctx, h.member, time.Now())
			return h.st.DeleteSessionByHashHex(ctx, h.member, l[0].ID)
		},
		"登录过期":  func(h *home) error { return h.st.PruneSessions(ctx, time.Now().Add(100*24*time.Hour)) },
		"原生端退出": func(h *home) error { return h.st.RevokeClientDevice(ctx, "app", time.Now()) },
		"改密码":   func(h *home) error { return h.st.RevokeUserClientDevices(ctx, h.member, time.Now()) },
		"停用":    func(h *home) error { _, err := h.st.UpdateUser(ctx, h.member, nil, nil, &yes); return err },
		"删成员":   func(h *home) error { return h.st.DeleteUser(ctx, h.member) },
	} {
		t.Run(name, func(t *testing.T) {
			h := newHome(t)
			admin := h.app(1, "admin")
			keep := h.create(admin, "k", 2, playlist.Loop)
			owners := []Owner{h.login(h.member, "web"), h.app(h.member, "app")}
			gone := 0
			for _, o := range owners {
				id := h.create(o, "k", 3, playlist.Loop)
				h.do(o, id, 0, insert("i", true, 9)) // 还没写盘
			}
			if err := out(h); err != nil {
				t.Fatal(err)
			}
			h.Close()
			for _, o := range owners {
				if ids, _ := h.IDs(ctx, o); len(ids) == 0 {
					gone++
					if _, err := h.Create(ctx, o, "k9", list(t, songs(2), 0, playlist.Loop), 0, Origin{}); !errors.Is(err, ErrNotFound) {
						t.Fatal("退出之后还能建", err)
					}
				}
			}
			want := 1
			if name == "停用" || name == "删成员" {
				want = 2
			}
			if gone != want || h.rows() != 3-want || h.see(admin, keep).Total != 2 {
				t.Fatal("清得不对", gone, h.rows())
			}
		})
	}
}

func TestUserClearsThisDevice(t *testing.T) {
	t.Parallel()
	h := newHome(t)
	me, phone := h.login(1, "a"), h.app(1, "p")
	a, b := h.create(me, "1", 2, playlist.Loop), h.create(me, "2", 2, playlist.Loop)
	kept := h.create(phone, "1", 2, playlist.Loop)
	if err := h.Delete(t.Context(), me, a); err != nil || h.rows() != 2 {
		t.Fatal(err)
	}
	if err := h.Delete(t.Context(), me, ""); err != nil || h.rows() != 1 {
		t.Fatal(err)
	}
	for _, id := range []string{a, b} {
		if _, err := h.look(me, id); !errors.Is(err, ErrNotFound) {
			t.Fatal(err)
		}
	}
	h.see(phone, kept)
}

func TestDamagedRowsOnlyLoseThemselves(t *testing.T) {
	t.Parallel()
	h := newHome(t)
	me := h.login(1, "a")
	var ids []string
	for i := range 3 {
		ids = append(ids, h.create(me, fmt.Sprint(i), 3, playlist.Loop))
	}
	h.Close()
	h.raw(
		`UPDATE play_session_lists SET list = x'00112233' WHERE id = '`+ids[0]+`'`,
		`UPDATE play_session_lists SET done = '{坏的' WHERE id = '`+ids[1]+`'`,
		`UPDATE play_sessions SET slot = 99, round = 7, position_ms = 5 WHERE id = '`+ids[2]+`'`,
	)
	h.Service = New(h.st, h.lib, quiet)
	if _, err := h.look(me, ids[0]); !errors.Is(err, ErrNotFound) || h.rows() != 2 {
		t.Fatal("坏的那份该当作没有并删掉", err, h.rows())
	}
	for _, id := range ids[1:] {
		// 对不上的条目号退回清单记的那首时，不能套用别的歌的秒数。
		if got := h.see(me, id); got.Total != 3 || got.Current.Slot != 0 || got.PositionMS != 0 {
			t.Fatal(got)
		}
		h.do(me, id, 0, insert("x", true, 9))
	}
}

// 写盘次数：清单合并写，位置只写小行，断电最多丢两秒。
func TestWritesAreMerged(t *testing.T) {
	t.Parallel()
	synctest.Test(t, func(t *testing.T) {
		h := newHome(t)
		me := h.login(1, "a")
		id := h.create(me, "k", 100, playlist.Loop)
		raw, err := sql.Open("sqlite", "file:"+filepath.Join(h.dir, "t.db")+"?_pragma=busy_timeout(5000)")
		if err != nil {
			t.Fatal(err)
		}
		if _, err := raw.Exec(`CREATE TABLE writes(what TEXT);
			CREATE TRIGGER w1 AFTER UPDATE ON play_sessions BEGIN INSERT INTO writes VALUES ('pos'); END;
			CREATE TRIGGER w2 AFTER UPDATE ON play_session_lists BEGIN INSERT INTO writes VALUES ('list'); END;`); err != nil {
			t.Fatal(err)
		}
		writes := func() (pos, list int) {
			synctest.Wait()
			if err := raw.QueryRow(`SELECT count(*) FILTER (WHERE what='pos'), count(*) FILTER (WHERE what='list') FROM writes`).Scan(&pos, &list); err != nil {
				t.Fatal(err)
			}
			_, _ = raw.Exec(`DELETE FROM writes`)
			return
		}
		seq := int64(0)
		at := func(slot int, ms int64) {
			seq++
			h.do(me, id, 0, Op{Do: At, Slot: slot, PositionMS: ms, Seq: seq})
		}
		for i := range 40 { // 两秒内连着插 40 首
			h.do(me, id, 0, insert(fmt.Sprint(i), true, int64(1000+i)))
			time.Sleep(40 * time.Millisecond)
		}
		time.Sleep(3 * time.Second)
		if pos, list := writes(); pos != 1 || list != 1 {
			t.Fatal("连续编辑写了", pos, list)
		}
		for i := range 10 { // 连按十下下一首
			at(i+1, 0)
			time.Sleep(50 * time.Millisecond)
		}
		time.Sleep(2 * time.Second)
		if pos, list := writes(); pos != 1 || list != 0 {
			t.Fatal("连着切歌写了", pos, list)
		}
		for i := range 60 { // 一分钟，每秒报一次
			at(10, int64(i)*1000)
			time.Sleep(time.Second)
		}
		time.Sleep(20 * time.Second)
		if pos, list := writes(); pos < 4 || pos > 5 || list != 0 {
			t.Fatal("一分钟的进度写了", pos, list)
		}
		// 很久没用就从内存放掉，再用时读回来。
		ctx, stop := context.WithCancel(t.Context())
		go h.Run(ctx)
		time.Sleep(20 * time.Minute)
		if n := h.InMemory(); n != 0 {
			t.Fatal("没有放掉", n)
		}
		if got := h.see(me, id); got.Current.Slot != 10 || got.PositionMS != 59000 || got.Total != 140 {
			t.Fatal(got.State)
		}
		stop()
		raw.Close()
		synctest.Wait()
	})
}

// scan 让曲库里只有这些路径的歌；换过的编号都比原来大。
func (h *home) scan(drop []int64, add ...string) {
	h.t.Helper()
	var rows []store.TrackRow
	for _, p := range add {
		rows = append(rows, store.TrackRow{Path: p, Title: p, DurationMS: 1000, Tagged: true})
	}
	if err := errors.Join(h.st.DropTracks(h.t.Context(), drop), h.st.SaveTracks(h.t.Context(), 1, rows, nil), h.lib.Load(h.t.Context())); err != nil {
		h.t.Fatal(err)
	}
}

// 曲库变了：换了编号的都按路径找回；还是少了一半以上，没动过手的才按来源重新展开。
func TestMend(t *testing.T) {
	t.Parallel()
	h := newHome(t)
	h.lib = library.New(t.TempDir(), h.st, quiet)
	h.scan(nil, "1", "2", "3", "4", "5", "6")
	h.restart()
	me := h.login(1, "a")
	from := Origin{List: "一份", PlaylistID: "p", Source: []byte(`{"type":"library"}`)}
	id, err := h.Create(t.Context(), me, "k", list(t, songs(6), 1, playlist.Order), 0, from)
	if err != nil {
		t.Fatal(err)
	}
	asked := 0
	var give []int64
	mend := func() []int64 {
		t.Helper()
		if err := h.Mend(t.Context(), me, id, func(o Origin) ([]playlist.Song, []playlist.Song) {
			asked++
			if !reflect.DeepEqual(o, from) {
				t.Fatalf("%+v", o)
			}
			var out []playlist.Song
			for _, id := range give {
				out = append(out, playlist.Song{ID: id})
			}
			return out, nil
		}); err != nil {
			t.Fatal(err)
		}
		return h.see(me, id).Order
	}
	mend()
	h.do(me, id, 0, Op{Do: Mode, Key: "m", Mode: playlist.Loop}) // 换播放模式不算动过手
	h.restart()
	h.scan([]int64{2, 5}, "2", "5")
	if got := h.see(me, id).Order; !slices.Equal(got, []int64{1, 7, 3, 4, 8, 6}) {
		t.Fatal("看一眼就该找回来", got)
	}
	h.scan([]int64{1, 3, 4, 8})
	give = []int64{7} // 展开出来的还不如剩的多
	if got := mend(); len(got) != 6 || asked != 1 {
		t.Fatal(got, asked)
	}
	if mend(); asked != 1 {
		t.Fatal("同一版曲库又问了一次")
	}
	h.restart()
	h.scan(nil, "1", "3", "同一处换了别的歌")
	if got := mend(); !slices.Equal(got, []int64{9, 7, 10, 4, 8, 6}) || asked != 1 {
		t.Fatal("隔一版再回来的也要找回", got, asked)
	}
	h.scan([]int64{9, 10, 6})
	give = []int64{11, 7}
	if got := mend(); !slices.Equal(got, give) || asked != 2 || h.see(me, id).Current.Song.ID != 7 {
		t.Fatal(got, asked)
	}
	h.restart()
	if got := h.see(me, id); !slices.Equal(got.Order, give) || !reflect.DeepEqual(got.Origin, from) {
		t.Fatalf("%+v", got)
	}
	// 等来源的时候列表被改过：不换。
	h.scan([]int64{7, 11})
	if err := h.Mend(t.Context(), me, id, func(Origin) ([]playlist.Song, []playlist.Song) {
		h.do(me, id, 0, insert("x", true, 99))
		return songs(20), nil
	}); err != nil {
		t.Fatal(err)
	}
	if got := h.see(me, id).Order; len(got) != 3 {
		t.Fatal(got)
	}
}

// 用户动过手的列表：换了编号的照样找回，找不到的留在原位，删掉的和挪过的都不变，也不再问来源。
func TestEditedListIsNeverRebuilt(t *testing.T) {
	t.Parallel()
	h := newHome(t)
	h.lib = library.New(t.TempDir(), h.st, quiet)
	h.scan(nil, "1", "2", "3", "4", "5", "6")
	h.restart()
	me := h.login(1, "a")
	for i, c := range []struct {
		op   Op
		want []int64
	}{
		{Op{Do: Remove, Slot: 2}, []int64{1, 2, 4, 5, 6}},
		{Op{Do: Move, Slot: 5, After: 0}, []int64{1, 6, 2, 3, 4, 5}},
		{insert("", false, 6), []int64{1, 6, 2, 3, 4, 5}},
		{Op{Do: Swap, Slot: 1, Songs: songs(1)}, []int64{1, 1, 3, 4, 5, 6}},
		{Op{Do: Clear}, []int64{1}},
	} {
		id, err := h.Create(t.Context(), me, fmt.Sprint(i), list(t, songs(6), 0, playlist.Order), 0, Origin{Source: []byte(`{}`), Follow: true})
		if err != nil {
			t.Fatal(err)
		}
		c.op.Key = "x"
		h.do(me, id, 0, c.op)
		h.restart()
		old := h.see(me, id)
		if o := old.Origin; !slices.Equal(old.Order, c.want) || o.Source != nil || o.Follow {
			t.Fatal(c.op.Do, old.Order, o)
		}
	}
	id := h.create(me, "删和挪", 6, playlist.Order)
	h.do(me, id, 0, Op{Do: Remove, Key: "r", Slot: 1}, Op{Do: Move, Key: "m", Slot: 5, After: 0})
	h.scan([]int64{1, 2, 3, 4, 5, 6}, "2", "3", "5", "6")
	if err := h.Mend(t.Context(), me, id, func(Origin) (a, b []playlist.Song) { t.Fatal("又去问来源了"); return }); err != nil {
		t.Fatal(err)
	}
	if got := h.see(me, id).Order; !slices.Equal(got, []int64{1, 10, 8, 4, 9}) {
		t.Fatal(got)
	}
}

// 刚放回的、正在用的，使用时间还没写盘，也不能当成最久没用的清掉。
func TestCleanupUsesLatestUse(t *testing.T) {
	t.Parallel()
	synctest.Test(t, func(t *testing.T) {
		h := newHome(t)
		me := h.login(1, "a")
		var ids []string
		for i := range 3 {
			ids = append(ids, h.create(me, fmt.Sprint(i), 3, playlist.Loop))
			time.Sleep(time.Second)
		}
		if err := h.Restore(t.Context(), me, ids[0]); err != nil {
			t.Fatal(err)
		}
		time.Sleep(10 * time.Millisecond)
		h.do(me, ids[1], 0, Op{Do: At, Slot: 1, Seq: 1})
		h.create(me, "新的", 1, playlist.Loop)
		h.see(me, ids[0])
		h.see(me, ids[1])
		if _, err := h.look(me, ids[2]); !errors.Is(err, ErrNotFound) {
			t.Fatal("该挤掉的是没再用过的那张", err)
		}
		// 每天清理的前一刻还在用。
		ctx, stop := context.WithCancel(t.Context())
		go h.Run(ctx)
		time.Sleep(30*24*time.Hour - 100*time.Millisecond)
		h.do(me, ids[1], 0, Op{Do: At, Slot: 2, Seq: 2})
		time.Sleep(200 * time.Millisecond)
		h.see(me, ids[1])
		stop()
		h.Close()
		synctest.Wait()
	})
}

// 做过的操作、建过的列表，隔很久、重启后、被挤掉后再重发，都不再做一遍。
func TestLateRepeatsDoNothing(t *testing.T) {
	t.Parallel()
	h := newHome(t)
	me := h.login(1, "a")
	id := h.create(me, "k", 2, playlist.Loop)
	h.do(me, id, 0, Op{Do: Clear, Key: "清空"})
	for i := range 700 {
		h.do(me, id, 0, insert(fmt.Sprint(i), true, int64(i+2)))
	}
	h.restart()
	if r := h.do(me, id, 701, Op{Do: Clear, Key: "清空"}, insert("0", true, 9999)); r.Changed || r.State.Total != 701 {
		t.Fatal("晚到的重发又做了一遍", r.State)
	}
	if done, err := h.Done(t.Context(), me, id, []string{"清空", "没做过"}); err != nil || !done["清空"] || done["没做过"] {
		t.Fatal(done, err)
	}

	again := func(key string, want string) {
		t.Helper()
		got, err := h.Created(t.Context(), me, key)
		made, err2 := h.Create(t.Context(), me, key, list(t, songs(1), 0, playlist.Loop), 0, Origin{})
		if want == "" && (!errors.Is(err, ErrStale) || !errors.Is(err2, ErrStale)) || got != want || made != want {
			t.Fatal(key, got, made, err, err2)
		}
	}
	for i := range 2 {
		time.Sleep(2 * time.Millisecond)
		h.create(me, fmt.Sprint(i), 1, playlist.Loop)
	}
	again("k", id)
	time.Sleep(2 * time.Millisecond)
	last := h.create(me, "2", 1, playlist.Loop)
	h.restart()
	again("k", "") // 挤掉了
	if err := h.Delete(t.Context(), me, last); err != nil {
		t.Fatal(err)
	}
	again("2", "") // 自己删的
	if id, err := h.Created(t.Context(), h.login(1, "b"), "k"); id != "" || err != nil {
		t.Fatal("别的设备用同样的 key 不相干", id, err)
	}
}

// 删掉正在放的那首：该停还是换歌，重发、重启后再重发都还是同一个结果；别的请求不受它影响。
func TestRemovingCurrentSaysWhatToPlay(t *testing.T) {
	t.Parallel()
	h := newHome(t)
	me := h.login(1, "a")
	id := h.create(me, "k", 4, playlist.Order)
	remove := func(slot int) Op { return Op{Do: Remove, Key: fmt.Sprint(slot), Slot: slot} }
	step := func(want playlist.Step, at int, ops ...Op) {
		t.Helper()
		for range 2 {
			if r := h.do(me, id, 0, ops...); r.Step != want || r.State.Current.Slot != at {
				t.Fatal(r.Step, r.State.Current)
			}
			h.restart()
		}
	}
	step(playlist.Keep, 0, remove(1))
	step(playlist.Play, 2, remove(0))
	step(playlist.Keep, 2, Op{Do: At, Slot: 0, Seq: 1}) // 换歌只在删的那次说；旧的还在报，得到 gone
	step(playlist.Play, 2, remove(0), Op{Do: At, Slot: 0, Seq: 1})
	step(playlist.Keep, 2, remove(0), Op{Do: At, Slot: 2, Seq: 1}) // 设备自己换过来了
	step(playlist.Keep, 3, Op{Do: At, Slot: 3, Seq: 2})
	step(playlist.Stop, 2, remove(3))
	step(playlist.Keep, 2, insert("i", true, 8))
	step(playlist.Stop, 4, remove(3), remove(2)) // 没收到停下的答复又删一首：已经停了，不自己响
	step(playlist.Play, 4, remove(2))
	step(playlist.Stop, -1, remove(4), Op{Do: At, Slot: 0, Seq: 3}) // 空了以后，0 号不算当前这首
}

// 该怎么出声只看这一批新说的：过时的位置和同一批里重复的键都不能改掉它。
func TestStepIgnoresStaleAndRepeated(t *testing.T) {
	t.Parallel()
	h := newHome(t)
	me := h.login(1, "a")
	id := h.create(me, "k", 2, playlist.Order)
	h.do(me, id, 0, Op{Do: At, Slot: 0, Seq: 1})
	h.do(me, id, 0, Op{Do: At, Slot: 1, Seq: 2})
	stop := []Op{{Do: Remove, Key: "last", Slot: 1}, {Do: At, Slot: 0, Seq: 1}}
	for range 2 { // 第二次是重发
		if r := h.do(me, id, 0, stop...); r.Step != playlist.Stop || r.State.Current.Slot != 0 {
			t.Fatal("过时的位置抹掉了停下", r.Step, r.State.Current)
		}
		h.restart()
	}

	id = h.create(me, "k2", 3, playlist.Order)
	twice := []Op{{Do: Remove, Key: "k1", Slot: 0}, {Do: At, Slot: 1, Seq: 1}, {Do: Remove, Key: "k1", Slot: 0}}
	for range 2 {
		if r := h.do(me, id, 0, twice...); r.Step != playlist.Keep || r.State.Current.Slot != 1 {
			t.Fatal("设备已经换过去了，不该再放一次", r.Step, r.State.Current)
		}
		h.restart()
	}
}

// 不在的条目也算收过序号，重启后更早的位置不能再顶上来。
func TestRejectedPositionKeepsItsSeq(t *testing.T) {
	t.Parallel()
	h := newHome(t)
	me := h.login(1, "a")
	id := h.create(me, "k", 4, playlist.Loop)
	h.do(me, id, 0, Op{Do: At, Seq: 7, Slot: 1}, Op{Do: Remove, Key: "r", Slot: 3})
	h.restart()
	if r := h.do(me, id, 1, Op{Do: At, Seq: 9, Slot: 3}); !slices.Equal(r.Gone, []int{3}) {
		t.Fatal(r.Gone)
	}
	h.restart()
	if st := h.do(me, id, 1, Op{Do: At, Seq: 8, Slot: 0}).State; st.Current.Slot != 1 || st.Seq != 9 {
		t.Fatal(st)
	}
}

// 停服时写不进去：先重试，还不行就报错，不能悄悄丢。
func TestCloseReportsWhatIsNotSaved(t *testing.T) {
	t.Parallel()
	synctest.Test(t, func(t *testing.T) {
		h := newHome(t)
		me := h.login(1, "a")
		id := h.create(me, "k", 2, playlist.Order)
		broken := `CREATE TRIGGER broken BEFORE UPDATE ON play_sessions BEGIN SELECT RAISE(ABORT, '写不进去'); END`
		h.raw(broken)
		h.do(me, id, 0, insert("a", true, 3))
		go func() {
			time.Sleep(2 * time.Second)
			h.raw(`DROP TRIGGER broken`)
		}()
		h.restart() // 两秒后好了，重试要接得上
		if got := h.see(me, id); got.Total != 3 {
			t.Fatal(got.State)
		}
		h.raw(broken)
		h.do(me, id, 1, insert("b", true, 4))
		if err := h.Close(); err == nil || h.see(me, id).Saved {
			t.Fatal("没写成却没说", err)
		}
		h.raw(`DROP TRIGGER broken`)
		h.restart()
		if got := h.see(me, id); got.Total != 4 {
			t.Fatal(got.State)
		}
	})
}

// 内存里的份数有上限，放掉的读回来还是原样。
func TestMemoryIsBounded(t *testing.T) {
	t.Parallel()
	h := newHome(t)
	ids := map[string]Owner{}
	for i := range 20 {
		o := h.login(1, fmt.Sprint("t", i))
		for k := range 2 {
			ids[h.create(o, fmt.Sprint(k), 3, playlist.Loop)] = o
		}
	}
	if n := h.InMemory(); n > 24 {
		t.Fatal(n)
	}
	for id, o := range ids {
		h.see(o, id)
	}
	if n := h.InMemory(); n > 24 {
		t.Fatal(n)
	}
}

// 改过还没写盘的也算数：新建时当场写完再放，其他时候写完就放。
func TestUnsavedSessionsAreBoundedToo(t *testing.T) {
	t.Parallel()
	synctest.Test(t, func(t *testing.T) {
		h := newHome(t)
		ids := map[string]Owner{}
		for i := range 40 {
			o := h.login(1, fmt.Sprint("t", i))
			id := h.create(o, "k", 2, playlist.Order)
			h.do(o, id, 0, insert("i", true, 3))
			time.Sleep(time.Millisecond)
			if ids[id] = o; h.InMemory() > 24 {
				t.Fatal(i, h.InMemory())
			}
		}
		for id, o := range ids {
			h.do(o, id, 1, insert("j", true, 4))
		}
		time.Sleep(3 * time.Second)
		synctest.Wait()
		if n := h.InMemory(); n > 24 {
			t.Fatal("写完了还没放", n)
		}
		for id, o := range ids {
			if got := h.see(o, id); got.Total != 4 {
				t.Fatal("放掉的丢了改动", got.State)
			}
		}
		h.Close()
	})
}

// 17 万首实测：go test ./internal/sessions -run '^$' -bench . -benchmem
// 读回来就报位置的也算：一读进来就超了，不等 15 秒，马上写完放掉。
func TestReadingBackIsBoundedToo(t *testing.T) {
	t.Parallel()
	synctest.Test(t, func(t *testing.T) {
		h := newHome(t)
		ids := map[string]Owner{}
		for i := range 40 {
			o := h.login(1, fmt.Sprint("t", i))
			ids[h.create(o, "k", 2, playlist.Order)] = o
			time.Sleep(time.Millisecond)
		}
		h.restart()
		for id, o := range ids {
			h.do(o, id, 0, Op{Do: At, Slot: 0, Seq: 1, PositionMS: 5000})
		}
		synctest.Wait()
		if n := h.InMemory(); n > 24 {
			t.Fatal(n)
		}
		for id, o := range ids {
			if got := h.see(o, id); got.PositionMS != 5000 {
				t.Fatal("放掉的丢了位置", got.State)
			}
		}
		h.Close()
	})
}

// 最旧的一份写失败后又被使用，重试写完时该放的是另一份。
func TestSweepAfterSavePicksNewOldest(t *testing.T) {
	t.Parallel()
	synctest.Test(t, func(t *testing.T) {
		h := newHome(t)
		var owners [25]Owner
		var ids [25]string
		for i := range ids {
			owners[i] = h.login(1, fmt.Sprint("t", i))
			ids[i] = h.create(owners[i], "k", 2, playlist.Order)
		}
		h.restart()
		h.raw(`CREATE TRIGGER broken BEFORE UPDATE ON play_sessions BEGIN SELECT RAISE(ABORT, '写不进去'); END`)
		for i, id := range ids {
			h.do(owners[i], id, 0, Op{Do: At, Seq: 1, PositionMS: 5000})
			time.Sleep(time.Millisecond) // 让访问先后确定
		}
		synctest.Wait()
		if h.see(owners[0], ids[0]).Saved {
			t.Fatal("最旧的一份应该已尝试写盘并失败")
		}
		h.raw(`DROP TRIGGER broken`)
		h.do(owners[0], ids[0], 0, insert("i", true, 3))
		time.Sleep(2 * time.Second) // 清单写完，其余位置还没到 15 秒
		synctest.Wait()
		if n := h.InMemory(); n > 24 {
			t.Fatal("写完没接着放下一份", n)
		}
		if got := h.see(owners[1], ids[1]); got.PositionMS != 5000 {
			t.Fatal("放掉的丢了位置", got.State)
		}
		h.Close()
	})
}

func BenchmarkBig(b *testing.B) {
	const big = 171188
	h := newHome(b)
	me := h.login(1, "a")
	in := songs(big)
	bench := func(name string, f func(i int)) {
		b.Run(name, func(b *testing.B) {
			b.ReportAllocs()
			for i := 0; b.Loop(); i++ {
				f(i)
			}
		})
	}
	n := 0
	bench("创建并打乱", func(int) {
		n++
		if _, err := h.Create(b.Context(), me, fmt.Sprint("n", n), list(b, in, 5, playlist.Shuffle), 0, Origin{}); err != nil {
			b.Fatal(err)
		}
	})
	id, err := h.Create(b.Context(), me, "k", list(b, in, big/2, playlist.Shuffle), 0, Origin{})
	if err != nil {
		b.Fatal(err)
	}
	bench("取窗口250", func(int) {
		_ = h.View(b.Context(), me, id, func(st State, l *playlist.List) { l.Around(st.Current.Slot, 50, 199) })
	})
	bench("插入一首", func(i int) { h.do(me, id, 0, insert(fmt.Sprint("i", i), false, int64(big+i+1))) })
	bench("报位置", func(i int) { h.do(me, id, 0, Op{Do: At, Slot: 7 * i % big, Seq: int64(i + 1)}) })
	h.Close()
	bench("从库里读回", func(int) {
		h.Service = New(h.st, h.lib, quiet)
		_ = h.View(b.Context(), me, id, func(State, *playlist.List) {})
	})
	i := 0
	bench("插入后写整份", func(int) {
		i++
		h.do(me, id, 0, insert(fmt.Sprint("w", i), false, int64(2*big+i)))
		h.Close()
	})
	bench("换歌后写小行", func(i int) {
		h.do(me, id, 0, Op{Do: At, Slot: i % big, Seq: int64(1<<40 + i)})
		h.Close()
	})
}
