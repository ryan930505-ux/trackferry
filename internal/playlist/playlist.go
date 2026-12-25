// Package playlist 是播放列表的纯逻辑核心：有哪些歌、按什么顺序放、放到哪一首。
// 不碰网络、数据库和时钟；随机种子由调用方传入，同一个种子得到同样的顺序。
//
// 每首歌进列表时得到一个固定条目号，之后不变也不重用，所有操作都按条目号指认。
//
// List 自己不加锁，由外层保证同一时刻只有一个调用。取窗口也算：它会记下算好的下一轮。
package playlist

import (
	"errors"
	"fmt"
	"math"
	"slices"
)

// Mode 是播放模式，取值和各端现有的一致。
type Mode string

const (
	Order   Mode = "order"   // 按顺序放一遍，到底就停
	Loop    Mode = "loop"    // 列表循环
	Shuffle Mode = "shuffle" // 整份打乱，放完一轮重新打乱
	One     Mode = "one"     // 单曲循环；手动仍能切歌
)

var modes = []Mode{Order, Loop, Shuffle, One}

func (m Mode) Valid() bool { return slices.Contains(modes, m) }

// Kind 是一条的来历。
type Kind uint8

const (
	Listed Kind = iota // 点播放时就在列表里
	Queued             // 手动排进来或拖动过
	Auto               // 自动接的
)

// Step 说明一次操作之后该怎么出声。
type Step uint8

const (
	Keep    Step = iota // 正在放的不受影响
	Play                // 换到新的当前这首，从头放
	Restart             // 还是这首，从头放
	Stop                // 后面没有了
)

// RestartAfterMS：放了超过这么久，按「上一首」是回到这首开头。
const RestartAfterMS = 4000

var (
	ErrEmpty   = errors.New("没有能放的歌")
	ErrSong    = errors.New("歌曲编号无效")
	ErrMode    = errors.New("没有这种播放模式")
	ErrGone    = errors.New("这首已经不在列表里了")
	ErrPlaying = errors.New("这首正在放")
)

// Online 是不在曲库里的歌。Key 带来源前缀，相同就是同一首。
type Online struct {
	Source, Origin, Key, Title, Artist, Album, Cover string
	DurationMS                                       int64
}

// Song 是曲库里的歌（ID 大于 0），或一首在线歌。
type Song struct {
	ID     int64
	Online *Online
}

// Entry 是列表里的一条。Index 从 0 数；Round 比当前轮大 1 的，是下一轮的歌。
type Entry struct {
	Index, Round, Slot int
	Song               Song
	Kind               Kind
}

// List 是一份播放列表。
type List struct {
	items  []int32          // 条目号 → 歌：正数是曲库编号，负数是第几首在线歌，0 是已删除
	kinds  []Kind           // 条目号 → 来历
	online []Online         // 旁挂的在线歌
	keys   map[string]int32 // 在线歌的 Key → items 里的负数

	base  *seq // 原顺序
	order *seq // 播放顺序；没打乱时和 base 是同一份
	at    int32
	pos   int // at 在 order 里的位置
	mode  Mode
	round int
	seed  uint64 // 下一次打乱用
	rev   uint64
	ahead *seq // 算好的下一轮，列表一变就作废
	dealt bool // 这一轮是 Dealt 给的，还没重新打乱过
}

// New 建一份列表，从 songs 的第 start 首开始；start 为 -1 时由模式决定。
// 重复的歌只留第一份。随机时选中的那首先放，其余打乱。
func New(songs []Song, start int, mode Mode, seed uint64) (*List, error) {
	if len(songs) == 0 {
		return nil, ErrEmpty
	}
	if !mode.Valid() {
		return nil, ErrMode
	}
	if start < -1 || start >= len(songs) {
		return nil, ErrGone
	}
	l := &List{keys: map[string]int32{}, mode: mode, seed: seed}
	codes, err := l.codes(songs)
	if err != nil {
		return nil, err
	}
	l.items, l.kinds = codes, make([]Kind, len(codes))
	slots := make([]int32, len(codes))
	for i := range slots {
		slots[i] = int32(i)
	}
	l.base = newSeq(slots)
	l.order = l.base
	if start >= 0 {
		one, _ := l.codes(songs[start : start+1])
		l.at = int32(slices.Index(codes, one[0]))
	}
	if mode == Shuffle {
		l.arrange(start >= 0)
	}
	l.pos = l.order.index(l.at)
	return l, nil
}

// codes 把歌换成 items 里的数，去掉重复的。编号装不下就报错，不截断。
func (l *List) codes(songs []Song) ([]int32, error) {
	for _, s := range songs {
		if s.Online == nil && (s.ID <= 0 || s.ID > math.MaxInt32) || s.Online != nil && (s.ID != 0 || s.Online.Key == "") {
			return nil, fmt.Errorf("%w：%d", ErrSong, s.ID)
		}
	}
	out, seen := make([]int32, 0, len(songs)), make(map[int32]struct{}, len(songs))
	for _, s := range songs {
		c := int32(s.ID)
		if s.Online != nil {
			if c = l.keys[s.Online.Key]; c == 0 {
				l.online = append(l.online, *s.Online)
				c = -int32(len(l.online))
				l.keys[s.Online.Key] = c
			}
		}
		if _, dup := seen[c]; !dup {
			seen[c] = struct{}{}
			out = append(out, c)
		}
	}
	return out, nil
}

func (l *List) Len() int   { return l.order.n }
func (l *List) Mode() Mode { return l.mode }

// Rev 在歌或顺序被改动时变大；切歌和进入下一轮不变，手里的窗口仍然能用。
func (l *List) Rev() uint64 { return l.rev }

// Current 是当前这首；列表空了是 false。
func (l *List) Current() (Entry, bool) {
	if l.at < 0 {
		return Entry{}, false
	}
	return l.entry(l.pos, l.round, l.at), true
}

func (l *List) entry(index, round int, slot int32) Entry {
	e := Entry{Index: index, Round: round, Slot: int(slot), Kind: l.kinds[slot]}
	if c := l.items[slot]; c > 0 {
		e.Song.ID = int64(c)
	} else {
		o := l.online[-c-1]
		e.Song.Online = &o
	}
	return e
}

func (l *List) has(slot int) bool { return slot >= 0 && slot < len(l.items) && l.items[slot] != 0 }

// wraps 说放到底之后还有没有下一轮。
func (l *List) wraps() bool { return l.mode != Order && l.order.n > 1 }

func (l *List) goTo(pos int) { l.pos, l.at = pos, l.order.slice(pos, pos+1)[0] }

// Next 去下一首。ended：上一首自己放完的，不是人按的。
func (l *List) Next(ended bool) Step {
	switch {
	case l.at < 0:
		return Stop
	case ended && l.mode == One:
		return Restart
	case l.pos+1 < l.order.n:
		l.goTo(l.pos + 1)
	case l.wraps():
		l.turn()
	case ended || l.mode == Order:
		return Stop
	default: // 只有一首，人按了下一首
		return Restart
	}
	return Play
}

// Previous 去上一首。拿不到可靠秒数时 positionMS 传 0。
func (l *List) Previous(positionMS int64) Step {
	switch {
	case l.at < 0:
		return Stop
	case positionMS > RestartAfterMS:
		return Restart
	case l.pos > 0:
		l.goTo(l.pos - 1)
	case l.wraps():
		l.goTo(l.order.n - 1)
	default:
		return Restart
	}
	return Play
}

// Select 换到指定条目。设备可能已经自己放进了下一轮，所以要连轮次一起给。
// 不打乱时每轮都一样，断网时设备可能自己转了好几轮，都接受。
func (l *List) Select(slot, round int) error {
	ahead := round - l.round
	if !l.has(slot) || ahead < 0 || round > math.MaxInt32 || ahead > 0 && !l.wraps() || ahead > 1 && l.mode == Shuffle {
		return ErrGone
	}
	if ahead > 0 {
		l.turn()
		l.round = round
	}
	l.at = int32(slot)
	l.pos = l.order.index(l.at)
	return nil
}

// SetMode 换播放模式，正在放的不变。打开随机时当前这首排第一，其余打乱；
// 换回顺序或列表循环时回到原顺序；单曲循环不动顺序。
func (l *List) SetMode(mode Mode) error {
	if !mode.Valid() {
		return ErrMode
	}
	if mode == l.mode {
		return nil
	}
	l.mode = mode
	switch mode {
	case Shuffle:
		l.arrange(true)
	case Order, Loop:
		l.order, l.dealt = l.base, false
	}
	l.changed()
	return nil
}

// arrange 从原顺序打乱出播放顺序。keep：当前这首排第一；否则从打乱后的第一首开始。
func (l *List) arrange(keep bool) {
	slots := l.base.slice(0, l.base.n)
	first := 0
	if i := slices.Index(slots, l.at); keep && i >= 0 {
		copy(slots[1:i+1], slots[:i])
		slots[0], first = l.at, 1
	}
	shuffle(slots[first:], l.seed)
	l.seed = random(l.seed).next()
	l.order, l.dealt = newSeq(slots), false
	if !keep {
		l.at = slots[0]
	}
}

// next 是下一轮的顺序。随机时重新打乱，刚放完的那首不排第一；换过版本后同一首可能有两条，所以按歌比。
func (l *List) next() *seq {
	if l.mode != Shuffle {
		return l.order
	}
	if l.ahead == nil {
		slots := l.base.slice(0, l.base.n)
		shuffle(slots, l.seed)
		n := len(slots)
		last := l.items[l.order.slice(n-1, n)[0]]
		for i := uint64(0); l.items[slots[0]] == last && i < uint64(n-1); i++ {
			k := 1 + (l.seed%uint64(n-1)+i)%uint64(n-1)
			slots[0], slots[k] = slots[k], slots[0]
		}
		l.ahead = newSeq(slots)
	}
	return l.ahead
}

// turn 进入下一轮的第一首。
func (l *List) turn() {
	l.order = l.next()
	if l.mode == Shuffle {
		l.seed, l.dealt = random(l.seed).next(), false
	}
	l.ahead = nil
	l.round++
	l.goTo(0)
}

// changed 在歌或顺序变了之后调用。
func (l *List) changed() {
	l.ahead = nil
	l.pos = l.order.index(l.at)
	l.rev++
}

// orders 是要一起改的顺序：没打乱时只有一份。
func (l *List) orders() []*seq {
	if l.base == l.order {
		return []*seq{l.base}
	}
	return []*seq{l.base, l.order}
}

// PlayNext 把歌排到当前这首后面，已在列表里的挪过来。正在放的那首不动。
func (l *List) PlayNext(songs ...Song) error {
	return l.add(songs, Queued, func(s *seq) int { return s.index(l.at) + 1 })
}

// Append 把歌加到队尾，已在列表里的挪过去。队尾在自动接的歌之前。
func (l *List) Append(songs ...Song) error {
	return l.add(songs, Queued, func(s *seq) int {
		return s.first(s.index(l.at)+1, func(slot int32) bool { return l.kinds[slot] == Auto })
	})
}

// Follow 在最后接上自动放的歌，按给的顺序；已在列表里的略过。
func (l *List) Follow(songs ...Song) error {
	return l.add(songs, Auto, func(s *seq) int { return s.n })
}

func (l *List) add(songs []Song, kind Kind, spot func(*seq) int) error {
	codes, err := l.codes(songs)
	if err != nil {
		return err
	}
	have := l.find(codes)
	var slots, moved []int32
	playing := false
	for _, c := range codes {
		slot, ok := have[c]
		switch {
		case ok && slot == l.at:
			playing = true
			continue
		case ok && kind == Auto:
			continue
		case ok:
			moved, l.kinds[slot] = append(moved, slot), kind
		default:
			slot = int32(len(l.items))
			l.items, l.kinds = append(l.items, c), append(l.kinds, kind)
		}
		slots = append(slots, slot)
	}
	if len(slots) == 0 {
		if playing && kind != Auto {
			return ErrPlaying
		}
		return nil
	}
	for _, s := range l.orders() {
		s.drop(moved...)
		s.insert(spot(s), slots)
	}
	if l.at < 0 {
		l.at = slots[0]
	}
	l.changed()
	return nil
}

// find 找出这些歌现在的条目号。换过版本后同一首可能有两条，这时认不在放的、靠前加进来的那条。
func (l *List) find(codes []int32) map[int32]int32 {
	have := make(map[int32]int32, len(codes))
	note := func(c, slot int32) {
		if was, ok := have[c]; !ok || was == l.at {
			have[c] = slot
		}
	}
	if len(codes) <= few {
		for _, c := range codes {
			for from := 0; ; { // 最多看两条
				i := slices.Index(l.items[from:], c)
				if i < 0 {
					break
				}
				from += i + 1
				if note(c, int32(from-1)); have[c] != l.at {
					break
				}
			}
		}
		return have
	}
	want := make(map[int32]bool, len(codes))
	for _, c := range codes {
		want[c] = true
	}
	for slot, c := range l.items {
		if want[c] {
			note(c, int32(slot))
		}
	}
	return have
}

// Find 找这首歌现在的条目号，不在列表里返回 false。
func (l *List) Find(song Song) (int, bool) {
	c := int32(song.ID)
	if song.Online != nil {
		c = l.keys[song.Online.Key]
	}
	slot, ok := l.find([]int32{c})[c]
	return int(slot), ok && c != 0
}

// Dealt 用在歌已经打乱好的时候：改成随机，但这一轮就按现在的顺序放，下一轮起才重新打乱。
func (l *List) Dealt() {
	l.mode = Shuffle
	l.asDealt()
}

func (l *List) asDealt() {
	l.order, l.dealt = newSeq(l.base.slice(0, l.base.n)), true
	l.ahead = nil
}

// Missing 是已经不在曲库的歌；在线歌不算。
func (l *List) Missing(has func(id int64) bool) (gone []int64) {
	for _, c := range l.items {
		if c > 0 && !has(int64(c)) {
			gone = append(gone, int64(c))
		}
	}
	return gone
}

// Relink 把曲库里换了编号的歌改成新编号，条目、顺序和当前这首都不变。
func (l *List) Relink(to map[int64]int64) {
	for slot, c := range l.items {
		if id := to[int64(c)]; c > 0 && id > 0 && id <= math.MaxInt32 {
			l.items[slot] = int32(id)
		}
	}
	l.changed()
}

// Renew 用重新展开的来源换掉列表：点播放时就在的换成 listed，自动接的换成 auto，给 nil 的不换。
// 正在放的接着放，还在的歌条目号不变；随机时其余的重新打乱，还在放 Dealt 给的那一轮时照来源的新顺序。
// 手动排过的列表不能用它，手动排的会丢。
func (l *List) Renew(listed, auto []Song) error {
	want, err := l.codes(listed)
	if err != nil {
		return err
	}
	more, err := l.codes(auto)
	if err != nil || l.at < 0 {
		return err
	}
	var old [Auto + 1][]int32 // 原顺序里各种来历的，不含当前这首
	at := -1                  // 当前这首前面有几首是点播放时就在的
	for _, slot := range l.base.slice(0, l.base.n) {
		if slot == l.at {
			at = len(old[Listed])
		} else {
			old[l.kinds[slot]] = append(old[l.kinds[slot]], slot)
		}
	}
	have, placed := l.find(slices.Concat(want, more)), map[int32]bool{}
	put := func(codes []int32, kind Kind) (out []int32) {
		for _, c := range codes {
			slot, ok := have[c]
			if !ok {
				slot = int32(len(l.items))
				l.items, l.kinds = append(l.items, c), append(l.kinds, kind)
				have[c] = slot
			}
			if slot == l.at {
				if kind == Listed && l.kinds[slot] == Listed {
					at = len(out)
				}
			} else if !placed[slot] {
				placed[slot], l.kinds[slot] = true, kind
				out = append(out, slot)
			}
		}
		return out
	}
	if listed != nil {
		old[Listed] = put(want, Listed)
	}
	for _, slot := range old[Listed] {
		placed[slot] = true
	}
	if auto != nil {
		old[Auto] = put(more, Auto)
	} else { // 有的已经算进 listed 了
		old[Auto] = slices.DeleteFunc(old[Auto], func(slot int32) bool { return placed[slot] })
	}
	at = min(at, len(old[Listed])) // 来源里没有当前这首时，停在原来的位置
	if l.kinds[l.at] == Auto {
		at = len(old[Listed])
	}
	shuffled := l.order != l.base
	l.base = newSeq(slices.Concat(old[Listed][:at], []int32{l.at}, old[Listed][at:], old[Auto]))
	if l.dealt { // 单曲循环时也留着这一轮，模式不变
		l.asDealt()
	} else if shuffled {
		l.arrange(true)
	} else {
		l.order = l.base
	}
	keep := make([]bool, len(l.items))
	for _, slot := range l.base.slice(0, l.base.n) {
		keep[slot] = true
	}
	for slot := range l.items {
		if !keep[slot] {
			l.items[slot] = 0
		}
	}
	l.tidy()
	l.changed()
	return nil
}

// tidy 丢掉已经没有条目在用的在线歌，免得加了又删的资料一直存着；以后再加，用的是新资料。
func (l *List) tidy() {
	if len(l.online) == 0 {
		return
	}
	to := make([]int32, len(l.online)+1) // 第几首在线歌 → 新的负数，0 是没人用
	for _, c := range l.items {
		if c < 0 {
			to[-c] = c
		}
	}
	kept := make([]Online, 0, len(l.online))
	for i, o := range l.online {
		if to[i+1] == 0 {
			delete(l.keys, o.Key)
			continue
		}
		kept = append(kept, o)
		to[i+1] = -int32(len(kept))
		l.keys[o.Key] = to[i+1]
	}
	l.online = kept
	for slot, c := range l.items {
		if c < 0 {
			l.items[slot] = to[-c]
		}
	}
}

// Swap 把一条换成同一首歌的另一个版本，位置、来历、轮次和当前这首都不变。
// 那个版本已在列表别处时不动它，和网页现在的做法一样。
func (l *List) Swap(slot int, song Song) error {
	if !l.has(slot) {
		return ErrGone
	}
	codes, err := l.codes([]Song{song})
	if err != nil || codes[0] == l.items[slot] {
		return err
	}
	l.items[slot] = codes[0]
	l.tidy()
	l.changed()
	return nil
}

// Move 把一条挪到另一条后面；after 为 -1 时挪到最前。
// 随机时只改这一轮，关掉随机仍回原顺序。
func (l *List) Move(slot, after int) error {
	if !l.has(slot) || after != -1 && !l.has(after) {
		return ErrGone
	}
	if slot == after {
		return nil
	}
	l.order.drop(int32(slot))
	to := 0
	if after >= 0 {
		to = l.order.index(int32(after)) + 1
	}
	l.order.insert(to, []int32{int32(slot)})
	l.kinds[slot] = Queued
	l.changed()
	return nil
}

// Remove 删掉一条。删的是正在放的那首时先按「下一首」走，返回值说明接着怎么放。
func (l *List) Remove(slot int) (Step, error) {
	if !l.has(slot) {
		return Keep, ErrGone
	}
	gone, step := int32(slot), Keep
	if gone == l.at {
		if step = l.Next(false); step != Play {
			step = Stop
			if l.at = -1; l.pos > 0 {
				l.goTo(l.pos - 1)
			}
		}
	}
	for _, s := range l.orders() {
		s.drop(gone)
	}
	online := l.items[slot] < 0
	if l.items[slot] = 0; online {
		l.tidy()
	}
	l.changed()
	return step, nil
}

// ClearUpcoming 只留下正在放的这首。
func (l *List) ClearUpcoming() {
	if l.at < 0 {
		return
	}
	for slot := range l.items {
		if int32(slot) != l.at {
			l.items[slot] = 0
		}
	}
	for _, s := range l.orders() {
		*s = *newSeq([]int32{l.at})
	}
	l.tidy()
	l.changed()
}

// Around 取某一条前面 before 首、后面 after 首，连它自己。
// 会循环时后面接着给下一轮的，最多到下一轮末尾。那条已不在时以当前这首为准，返回 false。
func (l *List) Around(slot, before, after int) ([]Entry, bool) {
	i, ok := l.pos, l.has(slot)
	if ok {
		i = l.order.index(int32(slot))
	}
	from := i - min(max(before, 0), i)
	return l.Page(from, i-from+1+min(max(after, 0), 2*l.order.n)), ok
}

// Page 从第 from 首起取 limit 首。会循环时，超过总数的部分是下一轮的。
func (l *List) Page(from, limit int) []Entry {
	n := l.order.n
	end := n
	if l.wraps() {
		end = 2 * n
	}
	if from < 0 || from >= end || limit <= 0 {
		return nil
	}
	to := from + min(limit, end-from)
	out := make([]Entry, 0, to-from)
	for i, slot := range l.order.slice(min(from, n), min(to, n)) {
		out = append(out, l.entry(from+i, l.round, slot))
	}
	if to > n {
		start := max(from-n, 0)
		for i, slot := range l.next().slice(start, to-n) {
			out = append(out, l.entry(start+i, l.round+1, slot))
		}
	}
	return out
}

// Clone 给接力的目标一份副本：同一轮顺序、同一位置，之后各改各的。
func (l *List) Clone() *List {
	c := *l
	c.items, c.kinds, c.online = slices.Clone(l.items), slices.Clone(l.kinds), slices.Clone(l.online)
	c.keys = make(map[string]int32, len(l.keys))
	for k, v := range l.keys {
		c.keys[k] = v
	}
	c.base = newSeq(l.base.slice(0, l.base.n))
	c.order = c.base
	if l.order != l.base {
		c.order = newSeq(l.order.slice(0, l.order.n))
	}
	c.ahead = nil // 用到时会算出同样的
	return &c
}

// random 是 SplitMix64，和 native-core 的队列用的是同一种。
type random uint64

func (r random) next() uint64 { return (&r).step() }

func (r *random) step() uint64 {
	*r += 0x9e3779b97f4a7c15
	x := uint64(*r)
	x = (x ^ x>>30) * 0xbf58476d1ce4e5b9
	x = (x ^ x>>27) * 0x94d049bb133111eb
	return x ^ x>>31
}

func shuffle(slots []int32, seed uint64) {
	r := random(seed)
	for k := len(slots) - 1; k > 0; k-- {
		j := int(r.step() % uint64(k+1))
		slots[k], slots[j] = slots[j], slots[k]
	}
}
