package playlist_test

import (
	"encoding/binary"
	"hash/crc32"
	"testing"

	. "trackferry/internal/playlist"
)

func resum(b []byte) []byte {
	b = b[:len(b)-4]
	return binary.LittleEndian.AppendUint32(b[:len(b):len(b)], crc32.ChecksumIEEE(b))
}

const big = 171188

func library() []Song {
	in := make([]Song, big)
	for i := range in {
		in[i].ID = int64(i + 1)
	}
	return in
}

// 17 万首、已打乱、正放到中间：go test ./internal/playlist -run '^$' -bench . -benchmem
func BenchmarkBig(b *testing.B) {
	in := library()
	fresh := func() *List {
		l, _ := New(in, big/2, Shuffle, 1)
		l.Select(l.Page(big/2, 1)[0].Slot, 0)
		return l
	}
	l := fresh()
	saved := l.Encode()
	b.Logf("存下来 %d 字节", len(saved))
	bench := func(name string, f func(i int)) {
		b.Run(name, func(b *testing.B) {
			b.ReportAllocs()
			for i := 0; b.Loop(); i++ {
				f(i)
			}
		})
	}
	bench("建清单", func(int) { New(in, 5, Loop, 1) })
	bench("建清单并打乱", func(int) { New(in, 5, Shuffle, 1) })
	bench("切歌", func(int) { l.Next(false); l.Previous(0) })
	bench("取250条", func(int) { at, _ := l.Current(); l.Around(at.Slot, 50, 199) })
	bench("插入新歌", func(i int) { l.PlayNext(Song{ID: int64(big + 1 + i)}) })
	l = fresh()
	bench("插播已有的歌", func(i int) { l.PlayNext(Song{ID: int64(i*7919%big + 1)}) })
	bench("移动", func(i int) { l.Move(i*7919%big, (i*7919+big/3)%big) })
	b.Run("删除", func(b *testing.B) {
		b.ReportAllocs()
		for i := 0; b.Loop(); i++ {
			if i%50000 == 0 { // 别把列表删空
				b.StopTimer()
				l = fresh()
				b.StartTimer()
			}
			l.Remove(i % 50000 * 3)
		}
	})
	l = fresh()
	bench("还原再打乱", func(int) { l.SetMode(Loop); l.SetMode(Shuffle) })
	bench("定位末尾并进下一轮", func(int) { l.Next(true); at, _ := l.Current(); l.Select(l.Page(big-1, 1)[0].Slot, at.Round) })
	bench("接力副本", func(int) { l.Clone() })
	bench("编码", func(int) { l.Encode() })
	bench("解码", func(int) { Decode(saved) })
}
