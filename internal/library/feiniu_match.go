package library

import (
	"slices"
	"unicode"

	"trackferry/internal/audio"
	"trackferry/internal/names"
	"trackferry/internal/store"
)

const (
	cueLengthGap   = 2000 // a cut and its file never differ by more
	cueLengthNear  = 250  // close enough beside a track number or a file name
	cueLengthExact = 50   // what splitting an album usually leaves
)

// matchCue pairs the cuts of a leftover sheet with the songs of its directory, at
// most one to one; -1 is a cut without a certain song. In order of trust:
//  1. the same title and about the same length;
//  2. a length nearer than any other, when at least two other songs fit the sheet:
//     within cueLengthExact, or within cueLengthNear if the track numbers agree;
//  3. for a cut of unknown length, a track number, when at least two other songs
//     are numbered like the sheet and this one is not as long as another cut.
//
// Another disc, another title on a readable sheet, the only song here from another
// album, or another number where most agree rules a pair out. A missing song is only missing, while a wrong
// one replaces what somebody chose.
func matchCue(tracks []store.FeiniuCueTrack, songs []*store.TrackRow) []int {
	match := make([]int, len(tracks))
	taken := make([]bool, len(songs))
	cuts, titles := make([]string, len(tracks)), make([]string, len(songs))
	for i, t := range tracks {
		match[i], cuts[i] = -1, names.Norm(t.Title)
	}
	for j, s := range songs {
		title := s.Title
		if !s.Tagged {
			title, _ = audio.FromName(s.FilePath)
		}
		titles[j] = names.Norm(title)
	}
	// A sheet in the wrong encoding reads as ordinary characters, and only its
	// ASCII titles survive. One title found here vouches for others of its kind.
	var plain, wide bool
	for _, c := range cuts {
		for _, s := range titles {
			if c != "" && c == s {
				plain = true
				wide = wide || !ascii(c)
			}
		}
	}
	conflict := func(i, j int) bool {
		return cuts[i] != "" && titles[j] != "" && cuts[i] != titles[j] && (wide || plain && ascii(cuts[i]))
	}
	otherDisc := func(i, j int) bool {
		return tracks[i].DiscNo > 0 && songs[j].DiscNo > 0 && tracks[i].DiscNo != songs[j].DiscNo
	}
	numbered := func(i, j int) bool {
		return tracks[i].TrackNo > 0 && tracks[i].TrackNo == songs[j].TrackNo && !otherDisc(i, j)
	}
	gap := func(i, j int) int64 {
		if songs[j].DurationMS <= 0 || otherDisc(i, j) {
			return -1
		}
		if tracks[i].DurationMS <= 0 {
			return cueLengthGap
		}
		d := max(tracks[i].DurationMS-songs[j].DurationMS, songs[j].DurationMS-tracks[i].DurationMS)
		if d > cueLengthGap {
			return -1
		}
		return d
	}
	titled := func(i, j int) int64 {
		d := gap(i, j)
		if cuts[i] == "" || cuts[i] != titles[j] || !songs[j].Tagged && d > cueLengthNear {
			return -1 // a title guessed from a file name does not excuse a poor length
		}
		return d
	}
	// Lengths may be rounded, so between songs of one title only the number tells.
	rival := func(i, j int) bool {
		for k := range tracks {
			if k != i && tracks[k].DurationMS > 0 && titled(k, j) >= 0 {
				return true
			}
		}
		for k := range songs {
			if k != j && titled(i, k) >= 0 {
				return true
			}
		}
		return false
	}
	var fits []cuePair // what speaks for this sheet belonging here
	for _, p := range nearest(len(tracks), len(songs), func(i, j int) int64 {
		if !numbered(i, j) && rival(i, j) {
			return -1
		}
		return titled(i, j)
	}) {
		match[p.cut], taken[p.song] = p.song, true
		fits = append(fits, p)
	}
	// Songs already placed still compete, so that a second copy is not pushed on
	// to the next best cut.
	lengths := nearest(len(tracks), len(songs), func(i, j int) int64 {
		if tracks[i].DurationMS <= 0 || conflict(i, j) {
			return -1
		}
		return gap(i, j)
	})
	lengths = slices.DeleteFunc(lengths, func(p cuePair) bool { return match[p.cut] >= 0 || taken[p.song] })
	// Lengths listed in whole seconds come this near by chance.
	precise := slices.ContainsFunc(tracks, func(t store.FeiniuCueTrack) bool { return t.DurationMS%1000 != 0 })
	exact := func(p cuePair) bool { return precise && p.gap <= cueLengthExact }
	for _, p := range lengths {
		if exact(p) {
			fits = append(fits, p)
		}
	}
	// Track numbers can be wrong, or those of other albums.
	numbers := true
	holders := map[int]bool{}
	for _, s := range songs {
		if s.TrackNo <= 0 || !slices.ContainsFunc(tracks, func(t store.FeiniuCueTrack) bool { return t.DiscNo <= 0 || s.DiscNo <= 0 || t.DiscNo == s.DiscNo }) {
			continue
		}
		numbers = numbers && !holders[s.TrackNo]
		holders[s.TrackNo] = true
	}
	for i, p := range slices.Concat(fits, lengths) {
		if (i < len(fits) || p.gap <= cueLengthNear) && tracks[p.cut].TrackNo > 0 && songs[p.song].TrackNo > 0 && !numbered(p.cut, p.song) {
			numbers = false
		}
	}
	byNumber := func(p cuePair) bool { return numbers && p.gap <= cueLengthNear && numbered(p.cut, p.song) }
	for _, p := range lengths {
		if !exact(p) && byNumber(p) {
			fits = append(fits, p)
		}
	}
	// others counts the pairs besides song j, and those with the same number too.
	others := func(j int) (all, same int, stranger bool) {
		albums := map[string]int{}
		for _, p := range fits {
			if p.song == j {
				continue
			}
			all++
			if numbered(p.cut, p.song) {
				same++
			}
			if a := songs[p.song].Album; a != "" {
				albums[a]++
			}
		}
		if a := songs[j].Album; a != "" && len(albums) == 1 && albums[a] == 0 {
			for _, n := range albums {
				stranger = n >= 2
			}
		}
		return all, same, stranger
	}
	for _, p := range lengths {
		all, same, stranger := others(p.song)
		misnumbered := 2*same > all && tracks[p.cut].TrackNo > 0 && songs[p.song].TrackNo > 0 && !numbered(p.cut, p.song)
		if !stranger && !misnumbered && (exact(p) && all >= 2 || byNumber(p) && same >= 2) {
			match[p.cut], taken[p.song] = p.song, true
		}
	}
	for i := range tracks {
		for j, s := range songs {
			if !numbers || tracks[i].DurationMS > 0 || match[i] >= 0 || taken[j] || s.DurationMS <= 0 || !numbered(i, j) || conflict(i, j) {
				continue
			}
			near := false
			for k := range tracks {
				near = near || tracks[k].DurationMS > 0 && !conflict(k, j) && gap(k, j) >= 0
			}
			if _, same, stranger := others(j); !near && !stranger && same >= 2 {
				match[i], taken[j] = j, true
			}
		}
	}
	return match
}

type cuePair struct {
	cut, song int
	gap       int64
}

// nearest gives the pairs in which each is clearly the closest to the other.
// gap < 0 rules a pair out.
func nearest(cuts, songs int, gap func(i, j int) int64) []cuePair {
	clearly := func(n int, gap func(int) int64) (int, int64) {
		at, best, next := -1, int64(0), int64(-1)
		for k := range n {
			d := gap(k)
			switch {
			case d < 0:
			case at < 0:
				at, best = k, d
			case d < best:
				at, best, next = k, d, best
			case next < 0 || d < next:
				next = d
			}
		}
		if next >= 0 && next <= 2*best+cueLengthExact {
			return -1, 0
		}
		return at, best
	}
	var out []cuePair
	for i := range cuts {
		j, d := clearly(songs, func(j int) int64 { return gap(i, j) })
		if j < 0 {
			continue
		}
		if back, _ := clearly(cuts, func(i int) int64 { return gap(i, j) }); back == i {
			out = append(out, cuePair{i, j, d})
		}
	}
	return out
}

func ascii(s string) bool {
	for _, r := range s {
		if r > unicode.MaxASCII {
			return false
		}
	}
	return true
}
