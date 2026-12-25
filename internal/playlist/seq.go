package playlist

import "slices"

// chunk 是一块多少条。17 万首约 170 块，插删只动一块，不搬整份。
const chunk = 1024

// seq 是分块存的一串条目号。
type seq struct {
	blocks [][]int32
	n      int
}

func newSeq(slots []int32) *seq {
	s := &seq{}
	s.insert(0, slots)
	return s
}

// find 找第 i 条在哪一块的哪一格。
func (s *seq) find(i int) (block, k int) {
	for block < len(s.blocks) && i >= len(s.blocks[block]) {
		i -= len(s.blocks[block])
		block++
	}
	return block, i
}

// slice 取 [from, to) 的副本。
func (s *seq) slice(from, to int) []int32 {
	out := make([]int32, 0, to-from)
	for b, k := s.find(from); len(out) < to-from; b, k = b+1, 0 {
		part := s.blocks[b][k:]
		out = append(out, part[:min(len(part), to-from-len(out))]...)
	}
	return out
}

func (s *seq) index(slot int32) int {
	before := 0
	for _, b := range s.blocks {
		if k := slices.Index(b, slot); k >= 0 {
			return before + k
		}
		before += len(b)
	}
	return -1
}

// first 是从第 from 条起第一个符合的位置，没有就是末尾。
func (s *seq) first(from int, ok func(int32) bool) int {
	i := from
	for b, k := s.find(from); b < len(s.blocks); b, k = b+1, 0 {
		for _, slot := range s.blocks[b][k:] {
			if ok(slot) {
				return i
			}
			i++
		}
	}
	return s.n
}

func (s *seq) insert(i int, slots []int32) {
	if len(slots) == 0 {
		return
	}
	s.n += len(slots)
	if len(s.blocks) == 0 {
		s.blocks = [][]int32{nil}
	}
	b, k := 0, 0
	if i > 0 { // 跟在前一条后面，免得在块的边界上多开一块
		b, k = s.find(i - 1)
		k++
	}
	merged := slices.Concat(s.blocks[b][:k], slots, s.blocks[b][k:])
	if len(merged) <= 2*chunk {
		s.blocks[b] = merged
		return
	}
	s.blocks = slices.Replace(s.blocks, b, b+1, slices.Collect(slices.Chunk(merged, chunk))...)
}

// few 以内的条目逐个找，比查表整份过一遍快得多；平时一次只动一两条。
const few = 8

func (s *seq) drop(gone ...int32) {
	if len(gone) <= few {
		for _, slot := range gone {
			for i, b := range s.blocks {
				if k := slices.Index(b, slot); k >= 0 {
					s.blocks[i] = slices.Delete(b, k, k+1)
					s.n--
					break
				}
			}
		}
	} else {
		set := make(map[int32]bool, len(gone))
		for _, slot := range gone {
			set[slot] = true
		}
		s.n = 0
		for i, b := range s.blocks {
			s.blocks[i] = slices.DeleteFunc(b, func(slot int32) bool { return set[slot] })
			s.n += len(s.blocks[i])
		}
	}
	s.blocks = slices.DeleteFunc(s.blocks, func(b []int32) bool { return len(b) == 0 })
}
