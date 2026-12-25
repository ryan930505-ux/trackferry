package playlist

import (
	"encoding/binary"
	"errors"
	"hash/crc32"
	"slices"
)

// 存取格式：TFPL、版本号、小端数据、CRC32。编号整块存，17 万首一份顺序约 0.7 MB；
// 没打乱过就不存播放顺序。

const (
	magic   = "TFPL"
	version = 1
)

var (
	ErrCorrupt = errors.New("播放列表数据已损坏")
	ErrVersion = errors.New("播放列表数据来自更新的版本")
)

var le = binary.LittleEndian

// Encode 存下整份列表。
func (l *List) Encode() []byte {
	b := make([]byte, 0, 64+4*(len(l.items)+2*l.base.n))
	b = append(append(b, magic...), version)
	num := func(v uint64) { b = binary.AppendUvarint(b, v) }
	ids := func(v []int32) {
		num(uint64(len(v)))
		for _, x := range v {
			b = le.AppendUint32(b, uint32(x))
		}
	}
	num(uint64(slices.Index(modes, l.mode)))
	num(uint64(l.at + 1))
	num(uint64(l.round))
	num(l.seed)
	num(l.rev)
	num(uint64(len(l.online)))
	for _, o := range l.online {
		for _, s := range []string{o.Source, o.Origin, o.Key, o.Title, o.Artist, o.Album, o.Cover} {
			num(uint64(len(s)))
			b = append(b, s...)
		}
		num(uint64(max(o.DurationMS, 0)))
	}
	ids(l.items)
	for i := 0; i < len(l.kinds); { // 来历按区间存
		from, k := i, l.kinds[i]
		for i < len(l.kinds) && l.kinds[i] == k {
			i++
		}
		num(uint64(k))
		num(uint64(i - from))
	}
	ids(l.base.slice(0, l.base.n))
	switch { // 播放顺序：0 和原顺序是同一份，1 打乱过，2 是来源给好的这一轮
	case l.order == l.base:
		num(0)
	case l.dealt:
		num(2)
	default:
		num(1)
	}
	if l.order != l.base {
		ids(l.order.slice(0, l.order.n))
	}
	return le.AppendUint32(b, crc32.ChecksumIEEE(b))
}

// reader 逐项读；读坏了记在 bad 里，之后都给零值。
type reader struct {
	b   []byte
	bad bool
}

// num 读一个不超过 most 的数。
func (r *reader) num(most uint64) uint64 {
	v, n := binary.Uvarint(r.b)
	if n <= 0 || v > most {
		r.b, r.bad = nil, true
		return 0
	}
	r.b = r.b[n:]
	return v
}

func (r *reader) text() string {
	n := r.num(uint64(len(r.b)))
	s := string(r.b[:min(n, uint64(len(r.b)))])
	r.b = r.b[len(s):]
	r.bad = r.bad || uint64(len(s)) != n
	return s
}

func (r *reader) ids() []int32 {
	n := int(r.num(uint64(len(r.b) / 4)))
	if n*4 > len(r.b) {
		r.b, r.bad = nil, true
		return nil
	}
	out := make([]int32, n)
	for i := range out {
		out[i] = int32(le.Uint32(r.b[4*i:]))
	}
	r.b = r.b[4*n:]
	return out
}

// Decode 读回 Encode 存的列表。数据不对就返回错误。
func Decode(b []byte) (*List, error) {
	body := len(b) - 4
	if body < len(magic)+1 || string(b[:len(magic)]) != magic || crc32.ChecksumIEEE(b[:body]) != le.Uint32(b[body:]) {
		return nil, ErrCorrupt
	}
	if b[len(magic)] != version {
		return nil, ErrVersion
	}
	const most = 1<<31 - 1
	r := &reader{b: b[len(magic)+1 : body]}
	l := &List{keys: map[string]int32{}}
	l.mode = modes[r.num(uint64(len(modes)-1))]
	l.at = int32(r.num(most)) - 1
	l.round = int(r.num(most))
	l.seed = r.num(1<<64 - 1)
	l.rev = r.num(1<<64 - 1)
	for n := r.num(uint64(len(r.b) / 8)); n > 0 && !r.bad; n-- { // 每首至少八个数
		o := Online{r.text(), r.text(), r.text(), r.text(), r.text(), r.text(), r.text(), int64(r.num(1<<63 - 1))}
		if o.Key == "" || l.keys[o.Key] != 0 {
			return nil, ErrCorrupt
		}
		l.online = append(l.online, o)
		l.keys[o.Key] = -int32(len(l.online))
	}
	l.items = r.ids()
	for len(l.kinds) < len(l.items) && !r.bad {
		k, n := Kind(r.num(uint64(Auto))), r.num(uint64(len(l.items)-len(l.kinds)))
		if n == 0 {
			return nil, ErrCorrupt
		}
		l.kinds = append(l.kinds, slices.Repeat([]Kind{k}, int(n))...)
	}
	base := r.ids()
	order, how := base, r.num(2)
	apart := how > 0
	if l.dealt = how == 2; apart {
		order = r.ids()
	}
	if r.bad || len(r.b) != 0 || !l.valid(base) || !l.valid(order) {
		return nil, ErrCorrupt
	}
	l.base = newSeq(base)
	l.order = l.base
	if apart {
		l.order = newSeq(order)
	}
	l.pos = l.order.index(l.at)
	// 随机一定另有一份顺序，顺序和列表循环一定没有；有歌就一定有当前这首。
	if l.mode == Shuffle && !apart || (l.mode == Order || l.mode == Loop) && apart || (l.pos < 0) != (l.base.n == 0) || l.base.n == 0 && l.at != -1 {
		return nil, ErrCorrupt
	}
	return l, nil
}

// valid 核对一份顺序：没删的条目各出现一次，不多不少。
func (l *List) valid(order []int32) bool {
	live := 0
	for _, c := range l.items {
		if int(c) < -len(l.online) {
			return false
		}
		if c != 0 {
			live++
		}
	}
	seen := make([]bool, len(l.items))
	for _, slot := range order {
		if !l.has(int(slot)) || seen[slot] {
			return false
		}
		seen[slot] = true
	}
	return len(order) == live
}
