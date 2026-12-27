package playlist_test

import (
	"errors"
	"fmt"
	"math/rand/v2"
	"slices"
	"testing"

	. "trackferry/internal/playlist"
)

// flat 是同样的规则用普通数组写成的样子，慢但一眼看得懂，拿来和分块存的核心逐步对照。
// 打乱的结果不规定，只规定成员和开头，记下第一次看到的；之后重取、换轮和存取都要和它一样。
type flat struct {
	base, now []int   // 条目号
	ids       []int64 // 条目号 → 歌，0 是已删除
	kinds     []Kind
	at, round int
	mode      Mode
	apart     bool // 打乱过，两份顺序分开
	next      []int
}

func without(a []int, gone ...int) []int {
	return slices.DeleteFunc(slices.Clone(a), func(k int) bool { return slices.Contains(gone, k) })
}

func sorted(a []int) []int { return slices.Sorted(slices.Values(a)) }

func slotsOf(in []Entry) (out []int) {
	for _, e := range in {
		out = append(out, e.Slot)
	}
	return out
}

// add 排进几首：where 是 0 下一首、1 队尾、2 自动接在最后。
func (m *flat) add(ids []int64, where int) {
	var picked []int
	for i, id := range ids {
		if slices.Contains(ids[:i], id) {
			continue
		}
		slot := slices.Index(m.ids, id)
		if slot >= 0 && slot == m.at { // 有两条时认不在放的那条
			if other := slices.Index(m.ids[slot+1:], id); other >= 0 {
				slot += 1 + other
			}
		}
		if slot >= 0 && (where == 2 || slot == m.at) {
			continue
		}
		if slot < 0 {
			slot = len(m.ids)
			m.ids, m.kinds = append(m.ids, id), append(m.kinds, Listed)
		}
		m.kinds[slot] = []Kind{Queued, Queued, Auto}[where]
		picked = append(picked, slot)
	}
	for _, list := range []*[]int{&m.base, &m.now} {
		a := without(*list, picked...)
		i := slices.Index(a, m.at) + 1
		for where == 1 && i < len(a) && m.kinds[a[i]] != Auto {
			i++
		}
		if where == 2 {
			i = len(a)
		}
		*list = slices.Insert(a, i, picked...)
	}
	if m.at < 0 && len(picked) > 0 {
		m.at = picked[0]
	}
}

// step 去下一首，返回该怎么出声。
func (m *flat) step(ended bool) Step {
	i := slices.Index(m.now, m.at)
	switch {
	case ended && m.mode == One:
		return Restart
	case i+1 < len(m.now):
		m.at = m.now[i+1]
	case len(m.next) > 0:
		m.now, m.at = m.next, m.next[0]
		m.round++
	case ended || m.mode == Order:
		return Stop
	default:
		return Restart
	}
	return Play
}

func (m *flat) remove(slot int) Step {
	step := Keep
	if slot == m.at {
		i := slices.Index(m.now, slot)
		if step = m.step(false); step != Play {
			step, m.at = Stop, -1
			if i > 0 {
				m.at = m.now[i-1]
			}
		}
	}
	m.base, m.now, m.ids[slot] = without(m.base, slot), without(m.now, slot), 0
	return step
}

// check 核对整份、随便一段、随便一个窗口和存取，并记下看到的下一轮。
func (m *flat) check(l *List, r *rand.Rand) error {
	n, all := len(m.now), len(m.now)
	if m.mode != Order && n > 1 {
		all = 2 * n
	}
	at, ok := l.Current()
	if ok != (n > 0) || ok && (at.Slot != m.at || at.Round != m.round || at.Index != slices.Index(m.now, m.at)) {
		return fmt.Errorf("当前 %+v，要条目 %d 第 %d 轮", at, m.at, m.round)
	}
	full := l.Page(0, 2*n+1)
	if l.Len() != n || l.Mode() != m.mode || len(full) != all {
		return fmt.Errorf("一共 %d 首、取到 %d 首，要 %d、%d", l.Len(), len(full), n, all)
	}
	m.next = slotsOf(full[n:])
	want := slices.Concat(m.now, m.next)
	for i, e := range full {
		if e.Slot != want[i] || e.Index != i%n || e.Round != m.round+i/n || e.Song.ID != m.ids[e.Slot] || e.Kind != m.kinds[e.Slot] {
			return fmt.Errorf("第 %d 首是 %+v", i, e)
		}
	}
	if all > n {
		last := m.ids[m.now[n-1]]
		other := slices.ContainsFunc(m.now, func(k int) bool { return m.ids[k] != last })
		if !slices.Equal(sorted(m.next), sorted(m.now)) || m.mode == Shuffle && other && m.ids[m.next[0]] == last || m.mode != Shuffle && !slices.Equal(m.next, m.now) {
			return fmt.Errorf("下一轮 %v，这一轮 %v", m.next, m.now)
		}
	}
	from, limit := r.IntN(all+1), r.IntN(n+3)
	if !slices.Equal(l.Page(from, limit), full[from:min(from+limit, all)]) {
		return fmt.Errorf("从第 %d 首取 %d 首不对", from, limit)
	}
	if n > 0 {
		i := r.IntN(n)
		if w, ok := l.Around(m.now[i], from, limit); !ok || !slices.Equal(w, full[max(0, i-from):min(all, i+limit+1)]) {
			return fmt.Errorf("第 %d 首前后的窗口不对", i)
		}
	}
	if r.IntN(9) == 0 {
		back, err := Decode(l.Encode())
		if err != nil || !slices.Equal(full, back.Page(0, all)) {
			return fmt.Errorf("存取后不一样：%w", err)
		}
		if _ = back.SetMode(Order); m.mode != One && !slices.Equal(slotsOf(back.Page(0, n)), m.base) {
			return errors.New("还原打乱后不是原顺序")
		}
	}
	return nil
}

// 随便怎么操作，都和普通数组逐步一致。
func TestMatchesPlainArrays(t *testing.T) {
	t.Parallel()
	for seed := range uint64(24) {
		r := rand.New(rand.NewPCG(seed, 9))
		n, steps := 1+r.IntN(20), 800
		if seed%8 == 7 { // 超过两块，也走到拆块
			n, steps = 2200, 150
		}
		m := &flat{mode: Loop}
		var in []Song
		for i := range n {
			in = append(in, Song{ID: int64(i + 1)})
			m.ids, m.kinds = append(m.ids, int64(i+1)), append(m.kinds, Listed)
			m.base, m.now = append(m.base, i), append(m.now, i)
		}
		l, err := New(in, 0, Loop, seed)
		if err != nil {
			t.Fatal(err)
		}
		if err := m.check(l, r); err != nil {
			t.Fatal(seed, err)
		}
		for i := range steps {
			op := r.IntN(13)
			if len(m.now) == 0 {
				op = r.IntN(3)
			}
			pick := func() int { return m.now[r.IntN(len(m.now))] }
			var err error
			switch op {
			case 0, 1, 2:
				var ids []int64
				var batch []Song
				for range 1 + r.IntN(12) {
					id := int64(r.IntN(n+20) + 1)
					ids, batch = append(ids, id), append(batch, Song{ID: id})
				}
				m.add(ids, op)
				if err = []func(...Song) error{l.PlayNext, l.Append, l.Follow}[op](batch...); errors.Is(err, ErrPlaying) {
					err = nil
				}
			case 3:
				slot, after := pick(), pick()
				if r.IntN(4) == 0 {
					after = -1
				}
				if err = l.Move(slot, after); slot != after {
					rest := without(m.now, slot)
					m.now, m.kinds[slot] = slices.Insert(rest, slices.Index(rest, after)+1, slot), Queued
					if !m.apart {
						m.base = slices.Clone(m.now)
					}
				}
			case 4: // 可能换成列表里已有的，这时同一首有两条
				slot, id := pick(), int64(r.IntN(n+20)+1)
				if n < 100 || r.IntN(3) == 0 {
					m.ids[slot], err = id, l.Swap(slot, Song{ID: id})
				}
			case 5, 6:
				slot := pick()
				if op == 6 {
					slot = m.at
				}
				want := m.remove(slot)
				var got Step
				if got, err = l.Remove(slot); got != want {
					t.Fatal(seed, i, "删掉以后该", want, "得到", got)
				}
			case 7:
				mode := []Mode{Order, Loop, Shuffle, One}[r.IntN(4)]
				if err = l.SetMode(mode); mode == m.mode {
					break
				}
				switch m.mode = mode; mode {
				case Shuffle:
					m.apart, m.now = true, slotsOf(l.Page(0, len(m.base)))
					if m.now[0] != m.at || !slices.Equal(sorted(m.now), sorted(m.base)) {
						t.Fatal(seed, i, "打乱后丢了歌，或当前这首不在最前")
					}
				case Order, Loop:
					m.apart, m.now = false, slices.Clone(m.base)
				}
			case 8:
				slot, ahead := pick(), r.IntN(4)
				err = l.Select(slot, m.round+ahead)
				if ahead > 0 && (len(m.next) == 0 || m.mode == Shuffle && ahead > 1) {
					if !errors.Is(err, ErrGone) {
						t.Fatal(seed, i, "到不了的轮次也收了")
					}
					err = nil
					break
				}
				if m.at = slot; ahead > 0 {
					m.now, m.round = m.next, m.round+ahead
				}
			case 9:
				ended := r.IntN(2) == 0
				if want := m.step(ended); l.Next(ended) != want {
					t.Fatal(seed, i, "下一首该", want)
				}
			case 10:
				if at := slices.Index(m.now, m.at); at > 0 {
					m.at = m.now[at-1]
				} else if len(m.next) > 0 {
					m.at = m.now[len(m.now)-1]
				}
				l.Previous(0)
			case 11:
				if n > 100 || r.IntN(4) > 0 {
					break
				}
				l.ClearUpcoming()
				m.base, m.now = []int{m.at}, []int{m.at}
				for slot := range m.ids {
					if slot != m.at {
						m.ids[slot] = 0
					}
				}
			case 12:
				l, err = Decode(l.Encode())
			}
			if err == nil {
				err = m.check(l, r)
			}
			if err != nil {
				t.Fatalf("种子 %d 第 %d 步，操作 %d：%v", seed, i, op, err)
			}
		}
	}
}
