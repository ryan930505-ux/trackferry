package playlist_test

import (
	"errors"
	"fmt"
	"maps"
	"math"
	"math/rand/v2"
	"reflect"
	"slices"
	"strings"
	"testing"

	. "trackferry/internal/playlist"
	"trackferry/internal/playlist/sessiontest"
)

// player 让共用用例按歌名操作核心。
type player struct {
	t     *testing.T
	lists map[string]*List
}

func song(name string) Song {
	if strings.HasPrefix(name, "@") {
		return Song{Online: &Online{Source: "test", Key: name, Origin: "源", Title: "歌" + name, Artist: "人", Album: "辑", Cover: "图", DurationMS: 200000}}
	}
	return Song{ID: int64(name[0])}
}

func songs(names string) (out []Song) {
	for _, n := range strings.Fields(names) {
		out = append(out, song(n))
	}
	return out
}

func name(e Entry) string {
	if e.Song.Online != nil {
		return e.Song.Online.Key
	}
	return string(rune(e.Song.ID))
}

func order(l *List) (out []string) {
	for _, e := range l.Page(0, l.Len()) {
		out = append(out, name(e))
	}
	return out
}

func slot(l *List, song string) int {
	for _, e := range l.Page(0, l.Len()) {
		if name(e) == song {
			return e.Slot
		}
	}
	return -1
}

func look(l *List, do Step) sessiontest.Got {
	g := sessiontest.Got{Do: []string{Keep: "keep", Play: "play", Restart: "restart", Stop: "stop"}[do], Order: order(l)}
	if e, ok := l.Current(); ok {
		g.At, g.Round = name(e), e.Round
	}
	return g
}

func (p *player) Start(s sessiontest.Start) sessiontest.Got {
	names := strings.Fields(s.Songs)
	l, err := New(songs(s.Songs), slices.Index(names, s.At), Mode(s.Mode), 7)
	if err != nil {
		p.t.Fatal(err)
	}
	p.lists = map[string]*List{"": l}
	return look(l, Keep)
}

func (p *player) Do(s sessiontest.Step) sessiontest.Got {
	l := p.lists[s.On]
	do, err := Keep, error(nil)
	var window []Entry
	switch s.Op {
	case "next":
		do = l.Next(s.Ended)
	case "previous":
		do = l.Previous(s.PositionMS)
	case "play_next":
		err = l.PlayNext(songs(s.Songs)...)
	case "append":
		err = l.Append(songs(s.Songs)...)
	case "follow":
		err = l.Follow(songs(s.Songs)...)
	case "remove":
		do, err = l.Remove(slot(l, s.Song))
	case "move":
		behind := -1
		if s.Behind != "" {
			behind = slot(l, s.Behind)
		}
		err = l.Move(slot(l, s.Song), behind)
	case "swap":
		err = l.Swap(slot(l, s.Song), song(s.Songs))
	case "clear":
		l.ClearUpcoming()
	case "mode":
		err = l.SetMode(Mode(s.Mode))
	case "select":
		now, _ := l.Current()
		err = l.Select(slot(l, s.Song), now.Round+s.Round)
	case "window":
		now, _ := l.Current()
		window, _ = l.Around(now.Slot, s.Before, s.After)
	case "page":
		window = l.Page(s.From, s.Limit)
	case "reload":
		l = reload(p.t, l)
		p.lists[s.On] = l
	case "copy":
		c := l.Clone()
		p.lists["copy"] = c
		g := look(c, Keep)
		g.Same = reflect.DeepEqual(look(l, Keep), g)
		g.Same = g.Same && reflect.DeepEqual(l.Page(0, 2*l.Len()), c.Page(0, 2*l.Len()))
		return g
	case "follow_window":
		followWindow(p.t, l, s.Count)
	default:
		p.t.Fatal("不认识的操作", s.Op)
	}
	if err != nil && !errors.Is(err, ErrPlaying) {
		p.t.Fatal(s.Op, err)
	}
	g := look(l, do)
	if err != nil {
		g.Do = "refused"
	}
	now, _ := l.Current()
	var parts []string
	for i, e := range window {
		if e.Round > now.Round && (i == 0 || window[i-1].Round == now.Round) {
			parts = append(parts, "|")
		}
		parts = append(parts, name(e))
	}
	g.Window = strings.Join(parts, " ")
	return g
}

func reload(t *testing.T, l *List) *List {
	t.Helper()
	back, err := Decode(l.Encode())
	if err != nil {
		t.Fatal(err)
	}
	return back
}

func followWindow(t *testing.T, l *List, count int) {
	t.Helper()
	now, _ := l.Current()
	window, _ := l.Around(now.Slot, 0, count)
	again, _ := l.Around(now.Slot, 0, count)
	saved, _ := reload(t, l).Around(now.Slot, 0, count)
	if !reflect.DeepEqual(window, again) || !reflect.DeepEqual(window, saved) || len(window) != count+1 {
		t.Fatal("重取的窗口不一样", window, again, saved)
	}
	for _, want := range window[1:] {
		jumped := l.Clone()
		if err := jumped.Select(want.Slot, want.Round); err != nil {
			t.Fatal(err)
		}
		l.Next(true)
		if got, _ := l.Current(); !reflect.DeepEqual(got, want) {
			t.Fatal("放的和窗口不一样", got, want)
		}
		if got, _ := jumped.Current(); !reflect.DeepEqual(got, want) {
			t.Fatal("设备报上来的位置不一样", got, want)
		}
	}
}

func TestSessions(t *testing.T) {
	t.Parallel()
	sessiontest.Core(t, func(t *testing.T) sessiontest.Player { return &player{t: t} })
}

// 随便怎么操作：该在的歌不丢、不重，当前这首始终有效，存取后完全一样。
func TestRandomEditsKeepEverySong(t *testing.T) {
	t.Parallel()
	for seed := range uint64(300) {
		r := rand.New(rand.NewPCG(seed, 1))
		pick := func(l *List) int { return l.Page(r.IntN(l.Len()), 1)[0].Slot }
		var first []Song
		want := map[int64]bool{} // 该在列表里的歌；负数是在线歌
		id := func(s Song) int64 {
			if s.Online != nil {
				return -int64(len(s.Online.Key))
			}
			return s.ID
		}
		some := func(n int) (out []Song) {
			for range n {
				if n := r.IntN(60) + 1; n > 50 {
					out = append(out, Song{Online: &Online{Key: strings.Repeat("k", n)}})
				} else {
					out = append(out, Song{ID: int64(n)})
				}
			}
			return out
		}
		put := func(s []Song) []Song {
			for _, x := range s {
				want[id(x)] = true
			}
			return s
		}
		all := []Mode{Order, Loop, Shuffle, One}
		first = put(some(1 + r.IntN(40)))
		l, err := New(first, r.IntN(len(first)+1)-1, all[r.IntN(4)], seed)
		if err != nil {
			t.Fatal(err)
		}
		var log []string
		for range 120 {
			op := r.IntN(14)
			if l.Len() == 0 {
				op = 0
			}
			now, _ := l.Current()
			log = append(log, fmt.Sprint(op))
			err := error(nil)
			switch op {
			case 0:
				err = l.PlayNext(put(some(1 + r.IntN(12)))...)
			case 1:
				err = l.Append(put(some(1 + r.IntN(3)))...)
			case 2:
				err = l.Follow(put(some(r.IntN(20)))...)
			case 3, 4:
				gone := pick(l)
				i := slices.IndexFunc(l.Page(0, l.Len()), func(e Entry) bool { return e.Slot == gone })
				delete(want, id(l.Page(i, 1)[0].Song))
				_, err = l.Remove(gone)
				if e := l.Select(gone, now.Round); !errors.Is(e, ErrGone) {
					t.Fatal("删掉的还能选", e)
				}
			case 5:
				after := pick(l)
				if r.IntN(4) == 0 {
					after = -1
				}
				err = l.Move(pick(l), after)
			case 6:
				err = l.SetMode(all[r.IntN(4)])
			case 7:
				l.Previous(int64(r.IntN(8000)))
			case 8:
				err = l.Select(pick(l), now.Round)
			case 9:
				l.Next(false)
			case 10:
				l.Next(true)
			case 12:
				if x := some(1); !want[id(x[0])] {
					i := r.IntN(l.Len())
					e := l.Page(i, 1)[0]
					delete(want, id(e.Song))
					err = l.Swap(e.Slot, put(x)[0])
				}
			case 13:
				queued := slices.ContainsFunc(l.Page(0, l.Len()), func(e Entry) bool { return e.Kind == Queued })
				if !queued { // 手动排过的不能重新展开
					var in [Auto + 1][]Song
					for _, k := range []Kind{Listed, Auto} {
						if r.IntN(3) > 0 {
							in[k] = some(1 + r.IntN(30))
						}
					}
					for _, e := range l.Page(0, l.Len()) {
						if in[e.Kind] != nil && e.Slot != now.Slot {
							delete(want, id(e.Song))
						}
					}
					put(in[Listed])
					put(in[Auto])
					err = l.Renew(in[Listed], in[Auto])
					if e, _ := l.Current(); e.Slot != now.Slot {
						t.Fatal(seed, log, "换了当前这首")
					}
				}
			case 11:
				if r.IntN(10) == 0 {
					l.ClearUpcoming()
					clear(want)
					want[id(now.Song)] = true
				}
			}
			if err != nil && !errors.Is(err, ErrPlaying) {
				t.Fatal(seed, log, err)
			}
			got := map[int64]bool{}
			page := l.Page(0, l.Len())
			for _, e := range page {
				got[id(e.Song)] = true
			}
			if len(page) != l.Len() || len(got) != len(page) || !maps.Equal(got, want) {
				t.Fatal(seed, log, "丢了或重了", len(page), len(got), len(want))
			}
			at, ok := l.Current()
			if ok != (l.Len() > 0) || ok && !reflect.DeepEqual(page[at.Index], at) {
				t.Fatal(seed, log, "当前这首不对", at)
			}
			back := reload(t, l)
			if !reflect.DeepEqual(back.Page(0, 2*l.Len()), l.Page(0, 2*l.Len())) || !slices.Equal(back.Encode(), l.Encode()) {
				t.Fatal(seed, log, "存取后不一样")
			}
		}
	}
}

// 按重新展开的来源换列表：当前这首不动，还在的歌条目号不变。
func TestRenew(t *testing.T) {
	t.Parallel()
	make := func(mode Mode) *List {
		l, err := New(songs("a b c d"), 1, mode, 7)
		if err != nil {
			t.Fatal(err)
		}
		if err := l.Follow(songs("x y")...); err != nil {
			t.Fatal(err)
		}
		return l
	}
	for _, c := range []struct{ at, listed, auto, want string }{
		{"b", "a b c d", "x y", "a b c d x y"},
		{"b", "e a b f d", "y w", "e a b f d y w"},
		{"b", "c d e", "", "c b d e x y"}, // 来源里没有当前这首：停在原来第几首的位置
		{"b", "", "w b c", "a b c d w"},
		{"b", "b x", "", "b x y"},
		{"y", "a e", "", "a e y x"}, // 正在放自动接的：点播放时就在的都算放过了
		{"y", "", "w x y z", "a b c d y w x z"},
	} {
		l := make(Order)
		if err := l.Select(slot(l, c.at), 0); err != nil {
			t.Fatal(err)
		}
		was := map[string]int{}
		for _, n := range order(l) {
			was[n] = slot(l, n)
		}
		rev := l.Rev()
		if err := l.Renew(songs(c.listed), songs(c.auto)); err != nil {
			t.Fatal(err)
		}
		now, _ := l.Current()
		if got := strings.Join(order(l), " "); got != c.want || l.Rev() == rev || name(now) != c.at {
			t.Fatalf("%q %q：要 %s，得到 %s，当前 %s", c.listed, c.auto, c.want, got, name(now))
		}
		for _, n := range order(l) {
			if old, ok := was[n]; ok && slot(l, n) != old {
				t.Fatal(n, "换了条目号")
			}
		}
	}
	l := make(Shuffle)
	if err := l.Renew(songs("e a b f d"), songs("y w")); err != nil {
		t.Fatal(err)
	}
	if got := order(l); got[0] != "b" || len(got) != 7 {
		t.Fatal(got)
	}
	if err := l.SetMode(Order); err != nil || strings.Join(order(l), " ") != "e a b f d y w" {
		t.Fatal(order(l), err)
	}
}

// 曲库里换了编号：只换编号，条目、顺序和当前这首都不动。
func TestRelink(t *testing.T) {
	t.Parallel()
	l, _ := New(songs("a b @m c d"), 1, Loop, 7)
	if gone := l.Missing(func(id int64) bool { return id == 'a' || id == 'd' }); !slices.Equal(gone, []int64{'b', 'c'}) {
		t.Fatal(gone)
	}
	at, _ := l.Current()
	l.Relink(map[int64]int64{'b': 'x', 'z': 'y', 0: 5, 'd': math.MaxInt32 + 1})
	now, _ := l.Current()
	if strings.Join(order(l), " ") != "a x @m c d" || now.Slot != at.Slot || name(now) != "x" || l.Rev() != 1 {
		t.Fatal(order(l), now)
	}
}

// 换过版本后同一首有两条：放完一条，下一轮不从另一条开始。
func TestNewRoundStartsWithAnotherSong(t *testing.T) {
	t.Parallel()
	for seed := range uint64(60) {
		l, err := New(songs("a b c d"), -1, Order, seed)
		if err != nil {
			t.Fatal(err)
		}
		l.Dealt()
		if err := errors.Join(l.Swap(3, song("a")), l.Swap(1, song("a"))); err != nil { // a a c a
			t.Fatal(err)
		}
		if w := l.Page(3, 2); name(w[0]) != "a" || name(w[1]) != "c" {
			t.Fatal(seed, name(w[0]), name(w[1]))
		}
	}
	l, _ := New(songs("a b"), 0, Shuffle, 7) // 只剩同一首也不能卡住
	if err := l.Swap(1, song("a")); err != nil || len(l.Page(0, 4)) != 4 {
		t.Fatal(err)
	}
}

// 在线歌加了又删：资料不越积越多，再加时用新的。
func TestRemovedOnlineSongsLeaveNothing(t *testing.T) {
	t.Parallel()
	online := func(key, title string) Song { return Song{Online: &Online{Key: key, Title: title}} }
	l, _ := New(songs("a @keep"), 0, Order, 7)
	for i := range 300 {
		if err := l.PlayNext(online(fmt.Sprint("k", i), "删掉的歌名")); err != nil {
			t.Fatal(err)
		}
		if _, err := l.Remove(i + 2); err != nil {
			t.Fatal(err)
		}
	}
	if b := l.Encode(); strings.Contains(string(b), "删掉的歌名") || len(b) > 2000 {
		t.Fatal("还留着删掉的", len(b))
	}
	if err := l.Append(online("k1", "新歌名")); err != nil {
		t.Fatal(err)
	}
	if w := reload(t, l).Page(1, 2); name(w[0]) != "@keep" || w[1].Song.Online.Title != "新歌名" {
		t.Fatal(w)
	}
	if err := l.Swap(slot(l, "k1"), song("b")); err != nil {
		t.Fatal(err)
	}
	if l.ClearUpcoming(); strings.Contains(string(l.Encode()), "@keep") {
		t.Fatal("清空后还留着")
	}
}

// 已经打乱好的：这一轮照给的顺序，下一轮重新打乱。
func TestDealt(t *testing.T) {
	t.Parallel()
	names := strings.Split("a b c d e f g h i j k l", " ")
	l, err := New(songs(strings.Join(names, " ")), 3, Order, 7)
	if err != nil {
		t.Fatal(err)
	}
	l.Dealt()
	if now, _ := l.Current(); l.Mode() != Shuffle || name(now) != "d" || !slices.Equal(order(l), names) {
		t.Fatal(l.Mode(), order(l))
	}
	var next []string
	for _, e := range l.Page(len(names), len(names)) {
		next = append(next, name(e))
	}
	if slices.Equal(next, names) || !slices.Equal(slices.Sorted(slices.Values(next)), names) {
		t.Fatal("下一轮", next)
	}
}

// 已经打乱好的重新展开：这一轮还按来源给的顺序；自己打乱过的才重新打乱。
func TestRenewKeepsDealtOrder(t *testing.T) {
	t.Parallel()
	names := strings.Split("a b c d e f g h i j k l", " ")
	l, err := New(songs(strings.Join(names, " ")), 3, Order, 7)
	if err != nil {
		t.Fatal(err)
	}
	l.Dealt()
	want := strings.Split("a c d m e f g h i j k l n", " ")
	if err := l.Renew(songs(strings.Join(want, " ")), nil); err != nil {
		t.Fatal(err)
	}
	if now, _ := l.Current(); name(now) != "d" || l.Mode() != Shuffle || !slices.Equal(order(l), want) {
		t.Fatal(name(now), order(l))
	}
	l = reload(t, l)
	next := l.Page(l.Len(), 1)[0]
	if err := l.Select(next.Slot, 1); err != nil {
		t.Fatal(err)
	}
	if err := l.Renew(songs(strings.Join(names, " ")), nil); err != nil {
		t.Fatal(err)
	}
	if got := order(l); slices.Equal(got, names) || got[0] != name(next) {
		t.Fatal("第二轮本来就是打乱的", got)
	}
}

// 来源给好的这一轮切到单曲循环后重新展开：还是单曲循环，这一轮也还在；存取之后一样。
func TestRenewKeepsModeAndRound(t *testing.T) {
	t.Parallel()
	names := strings.Split("a b c d e f g h i j k l", " ")
	l, err := New(songs(strings.Join(names, " ")), 2, Order, 7)
	if err != nil {
		t.Fatal(err)
	}
	l.Dealt()
	if err := l.SetMode(One); err != nil {
		t.Fatal(err)
	}
	l = reload(t, l)
	want := strings.Split("a b c m e f g h i j k l n", " ")
	if err := l.Renew(songs(strings.Join(want, " ")), nil); err != nil {
		t.Fatal(err)
	}
	if l = reload(t, l); l.Mode() != One || !slices.Equal(order(l), want) {
		t.Fatal(l.Mode(), order(l))
	}
}

// 只有一两首的随机列表，顺序和原来碰巧一样，也算打乱过：加歌后要重新打乱。
func TestRenewShufflesSmallLists(t *testing.T) {
	t.Parallel()
	want := strings.Split("a b c d e f g h i j k l", " ")
	for _, few := range []string{"a", "a b", "a b c"} {
		for seed := range uint64(20) {
			l, err := New(songs(few), 0, Shuffle, seed)
			if err != nil {
				t.Fatal(err)
			}
			l = reload(t, l)
			if err := l.Renew(songs(strings.Join(want, " ")), nil); err != nil {
				t.Fatal(err)
			}
			if got := order(l); slices.Equal(got, want) || got[0] != "a" {
				t.Fatal(few, seed, got)
			}
		}
	}
}

func TestEveryRoundPlaysEachSongOnce(t *testing.T) {
	t.Parallel()
	const n = 3000 // 超过两块，也测到分块
	in := make([]Song, n)
	for i := range in {
		in[i].ID = int64(i + 1)
	}
	l, _ := New(in, 5, Shuffle, 3)
	var rounds [][]string
	last := ""
	for round := range 5 {
		at, _ := l.Current()
		if at.Index != 0 || at.Round != round || fmt.Sprint(at.Song.ID) == last {
			t.Fatal("新一轮的开头不对", at)
		}
		seen := map[int64]bool{}
		var heard []string
		for range n {
			at, _ = l.Current()
			seen[at.Song.ID] = true
			last = fmt.Sprint(at.Song.ID)
			heard = append(heard, last)
			l.Next(true)
		}
		if len(seen) != n {
			t.Fatal("一轮没放全", len(seen))
		}
		rounds = append(rounds, heard)
	}
	if slices.Equal(rounds[0], rounds[1]) || slices.Equal(rounds[1], rounds[2]) {
		t.Fatal("新一轮没有重新打乱")
	}
}

func TestRefusesWhatItCannotHold(t *testing.T) {
	t.Parallel()
	for _, bad := range []Song{{}, {ID: -1}, {ID: math.MaxInt32 + 1}, {Online: &Online{}}, {ID: 1, Online: &Online{Key: "k"}}} {
		if _, err := New([]Song{{ID: 1}, bad}, 0, Loop, 1); !errors.Is(err, ErrSong) {
			t.Fatal(bad, err)
		}
	}
	if _, err := New(nil, -1, Loop, 1); !errors.Is(err, ErrEmpty) {
		t.Fatal(err)
	}
	if _, err := New(songs("a"), 1, Loop, 1); !errors.Is(err, ErrGone) {
		t.Fatal(err)
	}
	if _, err := New(songs("a"), 0, "", 1); !errors.Is(err, ErrMode) {
		t.Fatal(err)
	}
	l, _ := New(songs("a b"), 0, Order, 1)
	before := l.Encode()
	_, gone := l.Remove(9)
	for _, err := range []error{gone, l.Swap(9, Song{ID: 3}), l.Swap(0, Song{}), l.Move(9, 0), l.Move(0, 9), l.Select(9, 0), l.Select(1, 1), l.SetMode("x"), l.Append(Song{ID: 3}, Song{})} {
		if err == nil {
			t.Fatal("该拒绝的没有拒绝")
		}
	}
	if !slices.Equal(before, l.Encode()) {
		t.Fatal("拒绝之后列表变了")
	}
	if got, ok := l.Around(9, 0, 0); ok || len(got) != 1 || got[0].Slot != 0 {
		t.Fatal("条目不在时要给当前这首", got, ok)
	}
}

func saved(t testing.TB) []byte {
	l, err := New(songs("a @m b c d"), 1, Shuffle, 9)
	if err != nil {
		t.Fatal(err)
	}
	l.Follow(songs("p q")...)
	l.PlayNext(songs("@n")...)
	return l.Encode()
}

func TestDecodeRefusesDamage(t *testing.T) {
	t.Parallel()
	good := saved(t)
	for i := range good {
		bad := slices.Clone(good)
		bad[i] ^= 0x41
		if _, err := Decode(bad); err == nil {
			t.Fatal("改坏了还能读", i)
		}
		if _, err := Decode(good[:i]); err == nil {
			t.Fatal("截断了还能读", i)
		}
	}
	if _, err := Decode(resum(slices.Replace(slices.Clone(good), 4, 5, 2))); !errors.Is(err, ErrVersion) {
		t.Fatal(err)
	}
}

// 校验和对、内容乱的数据也不能崩溃；读得出来的必须是能用的列表。
func FuzzDecode(f *testing.F) {
	f.Add(saved(f))
	l, _ := New(songs("a b"), 0, Order, 1)
	f.Add(l.Encode())
	f.Fuzz(func(t *testing.T, b []byte) {
		if len(b) < 4 {
			return
		}
		l, err := Decode(resum(b))
		if err != nil {
			return
		}
		for range 3 {
			l.Next(false)
			l.Append(Song{ID: 1 << 30})
			l.Page(0, 2*l.Len())
		}
		if at, ok := l.Current(); ok {
			l.Remove(at.Slot)
		}
		reload(t, l)
	})
}
