package library

import (
	"cmp"
	"math/rand/v2"
	"slices"
	"strings"

	"trackferry/internal/names"
)

// Round 是「随手翻到的」一整轮的歌曲编号。同一个 seed 总是同一轮；曲库多了几首、少了几首，
// 其余的先后大体不变。
//
// 先放有封面的原版，再放没封面或没写歌手的，最后放其他版本。每一段里先每位歌手一首，再每位
// 歌手第二首，依次往下。排除随机的始终不给；时长和格式的条件和随机播放一样。
func (l *Library) Round(seed uint64) []int64 {
	r := &l.round
	r.mu.Lock()
	defer r.mu.Unlock()
	x, rev := l.index(), l.RandomRevision()
	if r.born == x.born && r.revision == rev && r.seed == seed {
		return slices.Clone(r.ids)
	}
	blocked := l.randomBlocked(x)
	type card struct {
		key    uint64
		id     int64
		artist string
		stage  int8
		turn   int32 // 这位歌手在这一段里的第几首
	}
	deal := func(all bool) []card {
		var out []card
		for i := range x.rows {
			t := &x.rows[i]
			if blocked[i] || !all && !lasting(*t) {
				continue
			}
			_, rest, _ := strings.Cut(x.hay[i], "\x00")
			artist, _, _ := strings.Cut(rest, "\x00")
			c := card{key: rand.NewPCG(seed, uint64(t.ID)).Uint64(), id: t.ID, artist: artist}
			switch {
			case names.VersionPenalty(t.Title, "") > 0:
				c.stage = 2
			case t.Cover == "" || artist == "":
				c.stage = 1
			}
			out = append(out, c)
		}
		return out
	}
	cards := deal(false)
	if len(cards) == 0 { // 一首合适的都没有时不挑，和随机播放一样
		cards = deal(true)
	}
	slices.SortFunc(cards, func(a, b card) int { return cmp.Or(cmp.Compare(a.key, b.key), cmp.Compare(a.id, b.id)) })
	turns := [3]map[string]int32{{}, {}, {}}
	for i := range cards {
		c := &cards[i]
		c.turn = turns[c.stage][c.artist]
		turns[c.stage][c.artist]++
	}
	slices.SortStableFunc(cards, func(a, b card) int { return cmp.Or(cmp.Compare(a.stage, b.stage), cmp.Compare(a.turn, b.turn)) })
	out := make([]int64, len(cards))
	for i, c := range cards {
		out[i] = c.id
	}
	r.born, r.revision, r.seed, r.ids = x.born, rev, seed, out
	return slices.Clone(out)
}
