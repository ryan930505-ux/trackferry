package listrules

import (
	"slices"
	"testing"
)

func TestUpcomingFollowsSharedCases(t *testing.T) {
	t.Parallel()
	for _, c := range Cases {
		if got := Upcoming(c.Count, c.Pos, c.Mode); !slices.Equal(got, c.Want) {
			t.Errorf("Upcoming(%d, %d, %q) = %v, want %v", c.Count, c.Pos, c.Mode, got, c.Want)
		}
	}
}

// Pages put together are the whole of what comes, wherever they are cut.
func TestUpcomingPagesMakeTheWhole(t *testing.T) {
	t.Parallel()
	for _, mode := range []string{"loop", "order", "one", "shuffle"} {
		for count := range 9 {
			for pos := -1; pos <= count; pos++ {
				whole := Upcoming(count, pos, mode)
				for limit := 1; limit < 5; limit++ {
					var got []int
					for from := 0; from < len(whole); from += limit {
						page, total := UpcomingPage(count, pos, mode, from, limit)
						if total != len(whole) {
							t.Fatal(mode, count, pos, from, total, whole)
						}
						got = append(got, page...)
					}
					if !slices.Equal(got, whole) {
						t.Fatal(mode, count, pos, limit, got, whole)
					}
				}
				if page, _ := UpcomingPage(count, pos, mode, len(whole)+3, 5); len(page) != 0 {
					t.Fatal("超出末尾还有歌", page)
				}
				if page, _ := UpcomingPage(count, pos, mode, -3, 2); !slices.Equal(page, whole[:min(2, len(whole))]) {
					t.Fatal("开头之前应从头给", page, whole)
				}
			}
		}
	}
}
