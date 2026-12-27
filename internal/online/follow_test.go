package online

import (
	"fmt"
	"testing"
)

// A list as long as the whole library says nothing of online songs: the ones known stay known.
func TestLongLibraryListKeepsWhatFollows(t *testing.T) {
	t.Parallel()
	s := &Service{}
	s.Follow([]Want{{Key: "kuwo:1", Title: "甲"}, {Key: "kuwo:2", Title: "乙"}})
	s.Follow(make([]Want, 171188))
	if got := s.ahead.next["kuwo:1"]; got.Key != "kuwo:2" {
		t.Fatal("曲库的长列表把在线歌的下一首冲掉了", got)
	}
	long := make([]Want, followMost)
	for i := range long {
		long[i] = Want{Key: fmt.Sprint("kuwo:x", i)}
	}
	s.Follow(long)
	if _, kept := s.ahead.next["kuwo:1"]; kept || len(s.ahead.next) > followMost {
		t.Fatal("在线歌太多时仍要清掉旧的", len(s.ahead.next))
	}
}
