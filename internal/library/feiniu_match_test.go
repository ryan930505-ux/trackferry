package library

import (
	"fmt"
	"math/rand"
	"slices"
	"testing"

	"trackferry/internal/store"
)

func TestMatchCue(t *testing.T) {
	type cut = store.FeiniuCueTrack
	song := func(title string, no int, ms int64) *store.TrackRow {
		return &store.TrackRow{Title: title, Tagged: true, TrackNo: no, DurationMS: ms, FilePath: title}
	}
	for _, tc := range []struct {
		name  string
		cuts  []cut
		songs []*store.TrackRow // the first is the file under the sheet
		want  []int
	}{
		{"nearest length", []cut{{Title: "囧璺", DurationMS: 200000}, {Title: "猋曂", DurationMS: 200140}, {Title: "淼骉", DurationMS: 300000}, {Title: "焱叕", DurationMS: 250000}},
			[]*store.TrackRow{song("潮声", 2, 200005), song("小径", 1, 200155), song("白桦", 1, 300010), song("远山", 3, 250008)}, []int{0, 1, 2, 3}},
		{"too close to tell", []cut{{Title: "囧璺", DurationMS: 200000}, {Title: "猋曂", DurationMS: 200040}, {Title: "淼骉", DurationMS: 300000}, {Title: "焱叕", DurationMS: 250000}, {Title: "垚犇", DurationMS: 280000}},
			[]*store.TrackRow{song("潮声", 0, 200020), song("白桦", 0, 300010), song("远山", 0, 250008), song("小径", 0, 280004)}, []int{-1, -1, 1, 2, 3}},
		{"length alone in an unrelated folder", []cut{{Title: "囧璺", DurationMS: 200000}, {Title: "猋曂", DurationMS: 240000}},
			[]*store.TrackRow{song("潮声", 0, 200005), song("白桦", 5, 300000)}, []int{-1, -1}},
		{"numbers with near lengths", []cut{{Title: "囧璺", TrackNo: 1, DurationMS: 200000}, {Title: "猋曂", TrackNo: 2, DurationMS: 240000}, {Title: "淼骉", TrackNo: 3, DurationMS: 300000}, {Title: "焱叕", TrackNo: 4, DurationMS: 260000}},
			[]*store.TrackRow{song("潮声", 1, 200105), song("白桦", 2, 241000), song("远山", 3, 300200), song("小径", 4, 259800)}, []int{0, -1, 2, 3}},
		{"one number with a near length", []cut{{Title: "囧璺", TrackNo: 1, DurationMS: 200000}, {Title: "猋曂", TrackNo: 2, DurationMS: 240000}},
			[]*store.TrackRow{song("潮声", 1, 200005), song("白桦", 2, 241000)}, []int{-1, -1}},
		{"two lengths and a stranger", []cut{{Title: "囧璺", DurationMS: 180000}, {Title: "淼焱", DurationMS: 210000}, {Title: "麤鱻", DurationMS: 240003}},
			[]*store.TrackRow{song("晨雾", 0, 180005), song("月夜", 0, 210010), song("红叶", 0, 240210)}, []int{-1, -1, -1}},
		{"whole seconds prove no length", []cut{{Title: "囧璺", DurationMS: 180000}, {Title: "淼焱", DurationMS: 210000}, {Title: "麤鱻", DurationMS: 240000}},
			[]*store.TrackRow{song("晨雾", 0, 180005), song("月夜", 0, 210010), song("红叶", 0, 240010)}, []int{-1, -1, -1}},
		{"one title, two rounded lengths", []cut{{Title: "冬日", TrackNo: 1, DurationMS: 200000}, {Title: "冬日", TrackNo: 2, DurationMS: 201000}},
			[]*store.TrackRow{song("冬日", 1, 200910), song("冬日", 2, 201980)}, []int{0, 1}},
		{"one title, no numbers", []cut{{Title: "冬日", TrackNo: 1, DurationMS: 200000}, {Title: "冬日", TrackNo: 2, DurationMS: 201000}},
			[]*store.TrackRow{song("冬日", 0, 200910), song("冬日", 0, 201980)}, []int{-1, -1}},
		{"title guessed from a file name", []cut{{Title: "冬日", DurationMS: 195000}, {Title: "Story", DurationMS: 231000}},
			[]*store.TrackRow{song("冬日", 0, 195000), {FilePath: "a/Love-Story.flac", DurationMS: 232800}}, []int{0, -1}},
		{"readable titles differ", []cut{{Title: "潮声", TrackNo: 1, DurationMS: 200000}, {Title: "白桦", TrackNo: 2, DurationMS: 240000}, {Title: "远山", TrackNo: 3}},
			[]*store.TrackRow{song("潮声", 1, 200005), song("白桦 (Live)", 2, 240000), song("红叶", 3, 250000)}, []int{0, -1, -1}},
		// Encoding damage spares ASCII, so one English title proves nothing about the rest.
		{"ASCII title in a damaged sheet", []cut{{Title: "Intro", DurationMS: 60000}, {Title: "猋曂", DurationMS: 240000}, {Title: "Outro", DurationMS: 90000}, {Title: "淼骉", DurationMS: 200003}},
			[]*store.TrackRow{song("Intro", 0, 60010), song("白桦", 0, 240010), song("Coda", 0, 90000), song("远山", 0, 200008)}, []int{0, 1, -1, 3}},
		{"one title and a stranger", []cut{{Title: "Intro", DurationMS: 60000}, {Title: "猋曂", DurationMS: 200003}},
			[]*store.TrackRow{song("Intro", 0, 60030), song("红叶", 0, 200010)}, []int{0, -1}},
		{"same title, known length first", []cut{{Title: "潮声", DurationMS: 200000}, {Title: "潮声"}},
			[]*store.TrackRow{song("潮声", 0, 200100)}, []int{0, -1}},
		{"a copy is not pushed on", []cut{{Title: "潮声", DurationMS: 200000}, {DurationMS: 200200}},
			[]*store.TrackRow{song("潮声", 0, 200000), song("白桦", 0, 200000)}, []int{0, -1}},
		{"last number alone", []cut{{Title: "囧璺", TrackNo: 1, DurationMS: 200000}, {Title: "猋曂", TrackNo: 2}},
			[]*store.TrackRow{song("潮声", 2, 260000)}, []int{-1, -1}},
		{"last title of another disc", []cut{{Title: "冬日", TrackNo: 1, DiscNo: 1, DurationMS: 195000}, {Title: "黄昏", TrackNo: 2, DiscNo: 1}},
			[]*store.TrackRow{song("冬日", 1, 195000), {Title: "黄昏", Tagged: true, TrackNo: 2, DiscNo: 2, DurationMS: 501000}}, []int{0, -1}},
		{"last number of a stray file", []cut{{Title: "囧璺", TrackNo: 1, DurationMS: 200000}, {Title: "猋曂", TrackNo: 2}},
			[]*store.TrackRow{song("潮声", 0, 230000), song("白桦", 2, 260000)}, []int{-1, -1}},
		{"last number, numbers contradicted", []cut{{Title: "潮声", TrackNo: 1, DurationMS: 200000}, {TrackNo: 2, Title: ""}},
			[]*store.TrackRow{song("潮声", 7, 200000), song("白桦", 2, 260000)}, []int{0, -1}},
		{"last number of another disc", []cut{{Title: "潮声", TrackNo: 1, DiscNo: 1, DurationMS: 200000}, {TrackNo: 2, DiscNo: 1}},
			[]*store.TrackRow{song("潮声", 1, 200000), {Title: "白桦", Tagged: true, TrackNo: 2, DiscNo: 2, DurationMS: 260000}}, []int{0, -1}},
		{"last by number", []cut{{Title: "潮声", TrackNo: 1, DurationMS: 200000}, {Title: "远山", TrackNo: 2, DurationMS: 220000}, {TrackNo: 3}},
			[]*store.TrackRow{song("潮声", 1, 200000), song("远山", 2, 220000), song("白桦", 3, 260000)}, []int{0, 1, 2}},
		{"file name for a title", []cut{{Title: "潮声", DurationMS: 200000}, {Title: "白桦", DurationMS: 240000}},
			[]*store.TrackRow{song("潮声", 0, 200000), {Title: "02. 白桦", FilePath: "a/02. 白桦.wav", DurationMS: 240000}}, []int{0, 1}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			if got := matchCue(tc.cuts, tc.songs); !slices.Equal(got, tc.want) {
				t.Fatalf("got %v, want %v", got, tc.want)
			}
		})
	}
}

// Random albums whose real pairs are known, each with a hole filled by a stranger
// about as long. Nothing may be paired wrongly, and what is certain is found.
func TestMatchCueRandomAlbums(t *testing.T) {
	const albums, n = 3000, 8
	names := []string{"Intro", "回声", "冬日", "冬日", "7 Years", "1874", "Blue 42", "黄昏"}
	for _, tc := range []struct {
		name             string
		readable         int // titles that survived the encoding
		rounded, numbers bool
		badNumbers       bool
		unknown, discs   bool
		most             int // cuts of an album that may be missing on average
	}{
		{name: "readable", readable: n, rounded: true, numbers: true, most: 1},
		{name: "unknown end", readable: n, rounded: true, numbers: true, unknown: true, most: 1},
		{name: "two discs", readable: n, numbers: true, discs: true, most: 1},
		{name: "damaged", most: 2},
		{name: "damaged but one", readable: 1, most: 2},
		{name: "damaged, unknown end", numbers: true, unknown: true, most: 2},
		{name: "damaged, wrong numbers", readable: 1, rounded: true, badNumbers: true, unknown: true, most: n},
	} {
		t.Run(tc.name, func(t *testing.T) {
			rng := rand.New(rand.NewSource(52317))
			missing := 0
			for range albums {
				cuts := make([]store.FeiniuCueTrack, n)
				var songs []*store.TrackRow
				truth := map[*store.TrackRow]int{}
				hole := 1 + rng.Intn(n-1)
				for i, title := range names {
					ms := int64(150000 + rng.Intn(160000))
					if i == 3 {
						ms = cuts[2].DurationMS + int64(rng.Intn(1101)-550)
					}
					cuts[i] = store.FeiniuCueTrack{Title: title, TrackNo: i + 1, DiscNo: 1, DurationMS: ms}
					if i >= tc.readable {
						cuts[i].Title = fmt.Sprintf("淼焱垚%d", i)
					}
					if tc.rounded {
						cuts[i].DurationMS = (ms + 500) / 1000 * 1000
					}
					if tc.unknown && i == n-1 {
						cuts[i].DurationMS = 0
					}
					row := store.TrackRow{Title: title, Tagged: true, Album: "霜桥", DiscNo: 1, FilePath: fmt.Sprintf("a/%d.flac", i), DurationMS: ms + int64(rng.Intn(81)-40)}
					if tc.numbers {
						row.TrackNo = i + 1
					} else if tc.badNumbers {
						row.TrackNo = rng.Intn(n + 1)
					}
					if tc.discs {
						other := row
						other.DiscNo = 2
						other.DurationMS += int64(rng.Intn(6501) - 3250)
						songs = append(songs, &other)
						truth[&other] = -1
					}
					truth[&row] = i
					if i == hole {
						row.Title, row.Album, truth[&row] = "红叶", "远行", -1
						row.DurationMS = ms + int64(rng.Intn(2001)-1000)
					}
					songs = append(songs, &row)
				}
				rng.Shuffle(len(songs), func(i, j int) { songs[i], songs[j] = songs[j], songs[i] })
				for i, j := range matchCue(cuts, songs) {
					if j < 0 {
						missing++
					} else if truth[songs[j]] != i {
						t.Fatalf("cut %d became %+v of\n%+v", i, *songs[j], cuts)
					}
				}
			}
			if missing > tc.most*albums {
				t.Fatalf("%d of %d missing", missing, n*albums)
			}
		})
	}
}
