package library

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"slices"
	"strings"
	"testing"

	"trackferry/internal/feiniu"
)

type fakeRemote struct {
	FeiniuAPI
	linked bool
	songs  []feiniu.Song
	total  int
	err    error
}

func (f *fakeRemote) Linked() bool { return f.linked }
func (f *fakeRemote) Ready() bool  { return f.linked }
func (f *fakeRemote) Songs(_ context.Context, page, size int) ([]feiniu.Song, int, error) {
	if f.err != nil {
		return nil, 0, f.err
	}
	a := min((page-1)*size, len(f.songs))
	return f.songs[a:min(a+size, len(f.songs))], f.total, nil
}

func song(id int, title, artist, file string) feiniu.Song {
	var s feiniu.Song
	raw := fmt.Sprintf("g%d", id)
	s.GUID, s.Title, s.Audio.Path, s.CoverID = raw, title, file, "c"+raw
	s.Artists = append(s.Artists, struct {
		GUID    string `json:"guid"`
		Name    string `json:"name"`
		CoverID string `json:"coverId"`
	}{Name: artist})
	return s
}

func TestRemoteReplacesFiles(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	l, _ := newLib(t, map[string][]byte{"a/甲 - 旧歌.mp3": id3("旧歌", "甲")})
	if err := l.Scan(ctx); err != nil || l.Size() != 1 {
		t.Fatal(err, l.Size())
	}
	f := &fakeRemote{linked: true}
	for i := range 450 {
		f.songs = append(f.songs, song(i, fmt.Sprint("歌", i), "甲", "/vol1/1000/音乐/x.flac"))
	}
	f.songs = append(f.songs, song(900, "不支持", "甲", "/vol1/1000/音乐/x.dsf"))
	f.total = len(f.songs)
	l.Servers = []Server{Feiniu{f}}
	f.err = errors.New("down")
	if err := l.Scan(ctx); err == nil || l.Size() != 1 {
		t.Fatalf("a failed sync must keep the index: %v %d", err, l.Size())
	}
	f.err = nil
	if err := l.Scan(ctx); err != nil || l.Size() != 450 {
		t.Fatal(err, l.Size())
	}
	st := l.Status().Last
	if st.Source != "feiniu" || st.Skipped != 1 || st.Added != 450 || st.Roots[0].Name != "音乐" {
		t.Errorf("%+v", st)
	}
	if err := l.Scan(ctx); err != nil || l.Status().Last.Added != 0 {
		t.Errorf("unchanged songs rewritten: %+v", l.Status().Last)
	}
	f.songs, f.total = f.songs[:449], 451 // a short read
	if err := l.Scan(ctx); err == nil || l.Size() != 450 {
		t.Errorf("short read: %v %d", err, l.Size())
	}
	f.linked = false
	if err := l.Scan(ctx); err != nil || l.Size() != 1 {
		t.Errorf("after unlinking: %v %d", err, l.Size())
	}
}

func TestUnchangedSyncWritesNothingAndCutShortSyncHeals(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	l, _ := newLib(t, nil)
	f := &fakeRemote{linked: true}
	for i := range 450 {
		f.songs = append(f.songs, song(i, fmt.Sprint("歌", i), "甲", "/vol1/1000/音乐/x.flac"))
	}
	f.total = 450
	l.Servers = []Server{Feiniu{f}}
	if err := l.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	idx := l.idx
	if err := l.Scan(ctx); err != nil || l.idx != idx {
		t.Fatalf("index rebuilt for nothing: %v", err)
	}
	// Two new songs are written, then the sync breaks off; they are gone the next time.
	f.songs = append([]feiniu.Song{song(700, "新", "乙", "/vol1/1000/音乐/x.flac"), song(701, "新二", "乙", "/vol1/1000/音乐/x.flac")}, f.songs...)
	f.total = 500
	if err := l.Scan(ctx); err == nil {
		t.Fatal("short read accepted")
	}
	f.songs, f.total = f.songs[2:], 450
	if err := l.Scan(ctx); err != nil || l.Size() != 450 {
		t.Fatal(err, l.Size())
	}
	if n := l.Status().Last.Removed; n != 2 {
		t.Fatalf("removed %d", n)
	}
}

func TestFailedLoadWithUnchangedSecondServer(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	l, _ := newLib(t, nil)
	f := &fakeRemote{linked: true, songs: makeSongs(1), total: 1}
	l.Servers = []Server{Feiniu{f}, &fakeServer{linked: true, titles: []string{"另一首"}}}
	if err := l.Linked(ctx, KindNavidrome); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 2)

	// A bad folder mapping lets the new song reach SQLite but prevents Load.
	const key = "library.folder_roots"
	roots, err := l.st.Setting(ctx, key)
	if err != nil {
		t.Fatal(err)
	}
	if err := l.st.SetSetting(ctx, key, "{"); err != nil {
		t.Fatal(err)
	}
	f.songs, f.total = makeSongs(2), 3
	scan(t, l, 2)
	if parts := l.Status().Last.Parts; parts[0].Error == "" || parts[1].Error != "" {
		t.Fatalf("expected only the first server to fail: %+v", parts)
	}
	if err := l.st.SetSetting(ctx, key, roots); err != nil {
		t.Fatal(err)
	}
	f.total = 2
	scan(t, l, 3) // neither server needs to write anything now
}

// A 飞牛 song left out says why; one without a title comes in under its file's name.
func TestRemoteSaysWhyASongIsLeftOut(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	l, _ := newLib(t, nil)
	cue := song(1, "第一轨", "甲", "/vol1/1000/音乐/专辑.flac")
	cue.Cue = true
	f := &fakeRemote{linked: true, songs: []feiniu.Song{
		cue,
		song(2, "", "甲", "/vol1/1000/音乐/乙 - 没标签.flac"),
		song(3, "不支持", "甲", "/vol1/1000/音乐/x.dsf"),
		song(4, "", "甲", ""),
	}}
	f.total = len(f.songs)
	l.Servers = []Server{Feiniu{f}}
	if err := l.Scan(ctx); err != nil || l.Size() != 1 {
		t.Fatal(err, l.Size())
	}
	st := l.Status().Last
	if st.Skipped != 3 || st.SkippedBy[cueNoDuration] != 1 || st.SkippedBy["format"] != 1 || st.SkippedBy["broken"] != 1 {
		t.Errorf("%+v", st.SkippedBy)
	}
	if got := st.SkippedSome[cueNoDuration]; len(got) != 1 || got[0] != cue.Title {
		t.Errorf("named %v", got)
	}
	if r, why := remoteRow(f.songs[1]); why != "" || r.Title != "乙 - 没标签" || r.Tagged {
		t.Errorf("untitled: %q %+v", why, r)
	}
}

// Switching 飞牛音乐 off with the account still linked hides its songs; switching it on again
// brings back the same rows, IDs and all. Only logging out drops them, and the folder scan in
// between never touches them.
func TestFeiniuOffKeepsItsSongs(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	l, _ := newLib(t, map[string][]byte{"a/甲 - 本地.mp3": id3("本地", "甲")})
	f := &fakeRemote{linked: true, songs: []feiniu.Song{song(1, "一", "乙", "/vol1/1000/音乐/x.flac"), song(2, "二", "乙", "/vol1/1000/音乐/x.flac")}, total: 2}
	l.Servers = []Server{Feiniu{f}}
	if err := l.Scan(ctx); err != nil || l.Size() != 2 {
		t.Fatal(err, l.Size())
	}
	ids := func() []int64 {
		var out []int64
		for _, r := range l.index().rows {
			out = append(out, r.ID)
		}
		slices.Sort(out)
		return out
	}
	before := ids()
	if err := l.SetFeiniu(ctx, false); err != nil {
		t.Fatal(err)
	}
	if err := l.SetFolder(ctx, true); err != nil {
		t.Fatal(err)
	}
	if err := l.Scan(ctx); err != nil || l.Size() != 1 {
		t.Fatalf("飞牛 off, folder on: %v %d", err, l.Size())
	}
	if err := l.SetFolder(ctx, false); err != nil {
		t.Fatal(err)
	}
	if err := l.SetFeiniu(ctx, true); err != nil {
		t.Fatal(err)
	}
	if err := l.Scan(ctx); err != nil || !slices.Equal(ids(), before) || l.Status().Last.Added != 0 {
		t.Fatalf("switched on again: %v %v→%v added %d", err, before, ids(), l.Status().Last.Added)
	}
	f.linked = false
	if err := l.SetFolder(ctx, true); err != nil {
		t.Fatal(err)
	}
	if err := l.Scan(ctx); err != nil || l.Size() != 1 {
		t.Fatalf("after logging out: %v %d", err, l.Size())
	}
}

type pagedFeiniuRemote struct {
	FeiniuAPI
	songs       []feiniu.Song
	maxSize     int   // 0 = honor requested size; >0 = clamp returned count per page
	rejectAbove int   // >0 = return rejectErr (default APIError) when requested size > rejectAbove
	rejectErr   error // error returned when rejectAbove triggers
	maxPage     int   // >0 = cap page number; beyond it return empty or pageErr
	pageErr     bool  // true = return APIError beyond maxPage instead of empty list
	shortPage2  int   // >0 = return fewer rows on forward page 2 while keeping offset aligned
	dupOnPage2  bool  // true = repeat the last song of page 1 at the start of page 2 (total stays raw count)
	enableDesc  bool
	ascSizes    []int
	descCalls   int
	beforePage  func(desc bool, page, size int) error
	reportTotal func(page, total int) int
}

func (f *pagedFeiniuRemote) Linked() bool { return true }
func (f *pagedFeiniuRemote) Ready() bool  { return true }

func (f *pagedFeiniuRemote) Songs(_ context.Context, page, size int) ([]feiniu.Song, int, error) {
	f.ascSizes = append(f.ascSizes, size)
	if f.beforePage != nil {
		if err := f.beforePage(false, page, size); err != nil {
			return nil, 0, err
		}
	}
	if f.rejectAbove > 0 && size > f.rejectAbove {
		if f.rejectErr != nil {
			return nil, 0, f.rejectErr
		}
		return nil, 0, &feiniu.APIError{Code: 400, Msg: "size too large"}
	}
	if f.maxPage > 0 && page > f.maxPage {
		if f.pageErr {
			return nil, 0, &feiniu.APIError{Code: 400, Msg: "page out of range"}
		}
		return nil, 0, nil
	}
	// Use requested size for offset calculation so failing to adapt page size after a clamp
	// skips songs and gets caught immediately.
	start := (page - 1) * size
	if f.shortPage2 > 0 && page > 2 {
		start -= size - f.shortPage2
	}
	if start >= len(f.songs) {
		return nil, len(f.songs), nil
	}
	take := size
	if f.maxSize > 0 && take > f.maxSize {
		take = f.maxSize
	}
	if f.shortPage2 > 0 && page == 2 && take > f.shortPage2 {
		take = f.shortPage2
	}
	end := min(start+take, len(f.songs))
	out := slices.Clone(f.songs[start:end])
	if f.dupOnPage2 && page == 2 && start > 0 && len(out) > 0 {
		// Simulate same-createdAt tie shifting across page boundary: page 2 starts with the last
		// song of page 1, so raw rows across all pages still equal len(f.songs) == total.
		out[0] = f.songs[start-1]
	}
	total := len(f.songs)
	if f.reportTotal != nil {
		total = f.reportTotal(page, total)
	}
	return out, total, nil
}

func (f *pagedFeiniuRemote) SongsDesc(_ context.Context, page, size int) ([]feiniu.Song, int, error) {
	if !f.enableDesc {
		return nil, 0, errors.New("desc disabled")
	}
	f.descCalls++
	if f.beforePage != nil {
		if err := f.beforePage(true, page, size); err != nil {
			return nil, 0, err
		}
	}
	if f.rejectAbove > 0 && size > f.rejectAbove {
		if f.rejectErr != nil {
			return nil, 0, f.rejectErr
		}
		return nil, 0, &feiniu.APIError{Code: 400, Msg: "size too large"}
	}
	if f.maxPage > 0 && page > f.maxPage {
		if f.pageErr {
			return nil, 0, &feiniu.APIError{Code: 400, Msg: "page out of range"}
		}
		return nil, 0, nil
	}
	start := (page - 1) * size
	if start >= len(f.songs) {
		return nil, len(f.songs), nil
	}
	take := size
	if f.maxSize > 0 && take > f.maxSize {
		take = f.maxSize
	}
	n := len(f.songs)
	out := make([]feiniu.Song, 0, min(take, n-start))
	for i := start; i < min(start+take, n); i++ {
		out = append(out, f.songs[n-1-i])
	}
	return out, n, nil
}

type fakeTimeoutError struct{}

func (fakeTimeoutError) Error() string   { return "i/o timeout" }
func (fakeTimeoutError) Timeout() bool   { return true }
func (fakeTimeoutError) Temporary() bool { return true }

func makeSongs(n int) []feiniu.Song {
	out := make([]feiniu.Song, n)
	for i := range n {
		s := song(i, fmt.Sprintf("歌%d", i), "甲", fmt.Sprintf("/vol1/1000/音乐/t%d.flac", i))
		s.Created = int64(1700000000 + i)
		out[i] = s
	}
	return out
}

func TestFeiniuChangingTotal(t *testing.T) {
	t.Parallel()
	for _, change := range []string{"shrink", "grow"} {
		t.Run(change, func(t *testing.T) {
			l, _ := newLib(t, nil)
			songs := makeSongs(8)
			f := &pagedFeiniuRemote{songs: songs[:7], enableDesc: true}
			if change == "grow" {
				f.songs = songs[:6] // Without updating total, the first reverse page would seem enough.
			}
			l.Servers = []Server{Feiniu{f}}
			scan(t, l, len(f.songs))
			f.maxPage, f.maxSize = 2, 2
			f.beforePage = func(desc bool, page, size int) error {
				if desc && page == 1 {
					if change == "shrink" {
						f.songs = songs[1:7] // g0 was already read, g4 is on the second reverse page.
					} else {
						f.songs = songs
					}
				}
				return nil
			}
			want := 7
			if change == "grow" {
				want = 8
			}
			scan(t, l, want)
			if _, ok := l.ByPath("fn:g4"); !ok || f.descCalls != 2 {
				t.Fatalf("did not reach the middle song, reverse pages %d", f.descCalls)
			}
			f.beforePage = nil
			if change == "shrink" {
				// Four forward and two reverse results no longer overlap.
				scan(t, l, 7) // g0 was still seen in the changing scan
			}
			scan(t, l, len(f.songs))
			if _, ok := l.ByPath("fn:g0"); ok != (change == "grow") {
				t.Fatal("stable scan did not reconcile the deleted song")
			}
		})
	}
	t.Run("first total on a repeated page", func(t *testing.T) {
		l, _ := newLib(t, nil)
		songs := makeSongs(4)
		f := &pagedFeiniuRemote{songs: songs, maxSize: 2, enableDesc: true}
		l.Servers = []Server{Feiniu{f}}
		scan(t, l, 4)
		f.reportTotal = func(page, total int) int {
			if page == 1 {
				return 0
			}
			return total
		}
		f.beforePage = func(desc bool, page, size int) error {
			if !desc && page == 2 {
				f.songs = slices.Repeat(songs[:2], 2)
			} else {
				f.songs = songs
			}
			return nil
		}
		scan(t, l, 4)
		if f.descCalls != 1 || l.Status().Last.Total != 4 {
			t.Fatal("missing tail after a repeated page")
		}
	})
	t.Run("deletion shifts forward pages", func(t *testing.T) {
		l, _ := newLib(t, nil)
		f := &pagedFeiniuRemote{songs: makeSongs(7), maxSize: 2}
		l.Servers = []Server{Feiniu{f}}
		scan(t, l, 7)
		f.beforePage = func(desc bool, page, size int) error {
			if !desc && page == 2 {
				f.songs = f.songs[1:]
			}
			return nil
		}
		if err := l.Scan(t.Context()); err == nil || l.Size() != 7 {
			t.Fatalf("shifted page must be incomplete and keep g2: %v, size %d", err, l.Size())
		}
	})
	for _, zero := range []int{1, 2} {
		t.Run(fmt.Sprintf("zero on page %d", zero), func(t *testing.T) {
			l, _ := newLib(t, nil)
			f := &pagedFeiniuRemote{songs: makeSongs(7), maxSize: 2, maxPage: 2, enableDesc: true}
			f.reportTotal = func(page, total int) int {
				if page == zero {
					return 0
				}
				return total
			}
			l.Servers = []Server{Feiniu{f}}
			scan(t, l, 7)
		})
	}
}

func TestFeiniuMidPageTimeout(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct {
		name                   string
		count, cap, firstSmall int
		desc                   bool
		err                    error
	}{
		{"forward", 1301, 0, 6, false, fakeTimeoutError{}},
		{"clamped", 701, 300, 2, false, fmt.Errorf("read: %w", context.DeadlineExceeded)},
		{"reverse", 3201, 0, 6, true, fakeTimeoutError{}},
		{"gateway", 1301, 0, 6, false, &feiniu.HTTPError{Status: http.StatusGatewayTimeout}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			l, _ := newLib(t, nil)
			f := &pagedFeiniuRemote{songs: makeSongs(tc.count), maxSize: tc.cap, enableDesc: true}
			l.Servers = []Server{Feiniu{f}}
			firstSmall := 0
			f.beforePage = func(desc bool, page, size int) error {
				if tc.desc && !desc && page == 3 {
					return &feiniu.APIError{Code: 400, Msg: "page limit"}
				}
				if desc == tc.desc && page == 2 && size > pageSize {
					return tc.err
				}
				if size == pageSize && firstSmall == 0 {
					firstSmall = page
				}
				return nil
			}
			scan(t, l, tc.count)
			if firstSmall != tc.firstSmall || l.Status().Last.Added != tc.count {
				t.Fatalf("resumed on page %d, added %d", firstSmall, l.Status().Last.Added)
			}
		})
	}
	for _, fail := range []error{feiniu.ErrAuth, context.Canceled, &feiniu.HTTPError{Status: http.StatusInternalServerError}, fakeTimeoutError{}} {
		t.Run(fail.Error(), func(t *testing.T) {
			l, _ := newLib(t, nil)
			f := &pagedFeiniuRemote{songs: makeSongs(1001)}
			l.Servers = []Server{Feiniu{f}}
			ctx, cancel := context.WithCancel(t.Context())
			defer cancel()
			f.beforePage = func(desc bool, page, size int) error {
				if page == 1 {
					return nil
				}
				if _, timeout := fail.(fakeTimeoutError); timeout {
					cancel()
				}
				return fail
			}
			if err := l.Scan(ctx); err == nil || len(f.ascSizes) != 2 {
				t.Fatalf("unexpected retry or success: %v %v", err, f.ascSizes)
			}
		})
	}
}

func TestFeiniuAdaptivePaging(t *testing.T) {
	t.Parallel()
	ctx := context.Background()

	t.Run("honors 1000", func(t *testing.T) {
		l, _ := newLib(t, nil)
		f := &pagedFeiniuRemote{songs: makeSongs(2300), enableDesc: true}
		l.Servers = []Server{Feiniu{f}}
		if err := l.Scan(ctx); err != nil || l.Size() != 2300 {
			t.Fatalf("scan: err=%v size=%d", err, l.Size())
		}
		if len(f.ascSizes) != 3 || f.ascSizes[0] != 1000 || f.descCalls != 0 {
			t.Fatalf("expected 3 pages of 1000 and 0 desc calls, got asc=%v desc=%d", f.ascSizes, f.descCalls)
		}
	})

	t.Run("clamped to 200 or 300 adapts page size", func(t *testing.T) {
		for _, capSize := range []int{200, 300} {
			l, _ := newLib(t, nil)
			f := &pagedFeiniuRemote{songs: makeSongs(750), maxSize: capSize, enableDesc: true}
			l.Servers = []Server{Feiniu{f}}
			if err := l.Scan(ctx); err != nil || l.Size() != 750 {
				t.Fatalf("cap=%d: err=%v size=%d asc=%v", capSize, err, l.Size(), f.ascSizes)
			}
			if len(f.ascSizes) < 2 || f.ascSizes[0] != 1000 || f.ascSizes[1] != capSize || f.descCalls != 0 {
				t.Fatalf("cap=%d: expected [1000, %d, ...] and 0 desc calls, got asc=%v desc=%d", capSize, capSize, f.ascSizes, f.descCalls)
			}
		}
	})

	t.Run("page 1 oversized error fallback matrix", func(t *testing.T) {
		cases := []struct {
			name        string
			err         error
			wantSuccess bool
		}{
			{"http 500 falls back to 200", &feiniu.HTTPError{Status: http.StatusInternalServerError}, true},
			{"http 413 falls back to 200", &feiniu.HTTPError{Status: http.StatusRequestEntityTooLarge}, true},
			{"business api error falls back to 200", &feiniu.APIError{Code: 100001, Msg: "size invalid"}, true},
			{"timeout falls back to 200", fakeTimeoutError{}, true},
			{"auth error does not retry", feiniu.ErrAuth, false},
		}
		for _, tc := range cases {
			t.Run(tc.name, func(t *testing.T) {
				l, _ := newLib(t, nil)
				f := &pagedFeiniuRemote{songs: makeSongs(520), rejectAbove: 200, rejectErr: tc.err, enableDesc: true}
				l.Servers = []Server{Feiniu{f}}
				err := l.Scan(ctx)
				if tc.wantSuccess {
					if err != nil || l.Size() != 520 {
						t.Fatalf("expected fallback to succeed: err=%v size=%d asc=%v", err, l.Size(), f.ascSizes)
					}
					if len(f.ascSizes) != 4 || f.ascSizes[0] != 1000 || f.ascSizes[1] != 200 || f.descCalls != 0 {
						t.Fatalf("expected [1000 200 200 200] and 0 desc calls, got asc=%v desc=%d", f.ascSizes, f.descCalls)
					}
					return
				}
				if !errors.Is(err, tc.err) {
					t.Fatalf("expected %v, got %v", tc.err, err)
				}
				if len(f.ascSizes) != 1 || f.ascSizes[0] != 1000 {
					t.Fatalf("expected no retry on %v, got asc=%v", tc.err, f.ascSizes)
				}
			})
		}
	})

	t.Run("short middle page does not stop early", func(t *testing.T) {
		l, _ := newLib(t, nil)
		f := &pagedFeiniuRemote{songs: makeSongs(520), rejectAbove: 200, shortPage2: 120, enableDesc: true}
		l.Servers = []Server{Feiniu{f}}
		if err := l.Scan(ctx); err != nil || l.Size() != 520 {
			t.Fatalf("short middle page: err=%v size=%d asc=%v", err, l.Size(), f.ascSizes)
		}
		if f.descCalls != 0 {
			t.Fatalf("unexpected desc calls: %d", f.descCalls)
		}
	})

	t.Run("cross-page duplicate still completes when raw reaches total", func(t *testing.T) {
		l, _ := newLib(t, nil)
		songs := makeSongs(450)
		// The displaced song and a genuinely deleted song are both in the old index.
		seed := append(slices.Clone(songs), song(9999, "已删", "甲", "/vol1/1000/音乐/gone.flac"))
		f := &pagedFeiniuRemote{songs: seed, enableDesc: false}
		l.Servers = []Server{Feiniu{f}}
		if err := l.Scan(ctx); err != nil || l.Size() != 451 {
			t.Fatalf("seed: err=%v size=%d", err, l.Size())
		}
		before, _ := l.ByPath("fn:g200")

		// Server clamps to 200 and repeats one boundary song on page 2: raw rows = 450 == total,
		// unique songs = 449. No page limit was hit, so sync must succeed without tail backfill
		// and keep both missing tracks until the next scan.
		f.songs = songs
		f.maxSize = 200
		f.dupOnPage2 = true
		f.ascSizes = nil
		f.descCalls = 0
		if err := l.Scan(ctx); err != nil {
			t.Fatalf("cross-page duplicate should succeed: %v", err)
		}
		if f.descCalls != 0 {
			t.Fatalf("should not enter tail backfill when raw reached total, got descCalls=%d", f.descCalls)
		}
		if st := l.Status().Last; st.Removed != 0 || l.Size() != 451 {
			t.Fatalf("one ambiguous scan removed %d tracks", st.Removed)
		}
		// The next tie displaces a different song. Only the actual deletion is still missing.
		songs[200], songs[201] = songs[201], songs[200]
		scan(t, l, 450)
		if st := l.Status().Last; st.Removed != 1 {
			t.Fatalf("expected removed track to be cleaned up, got removed=%d", st.Removed)
		}
		if _, ok := l.ByPath("fn:g9999"); ok {
			t.Fatal("deleted song still present")
		}
		if after, ok := l.ByPath("fn:g200"); !ok || after.ID != before.ID {
			t.Fatal("displaced song lost its original ID")
		}
		songs[200], songs[201] = songs[201], songs[200]
		scan(t, l, 450) // seeing g200 again reset its absence
		f.dupOnPage2 = false
		f.songs = songs[:449]
		scan(t, l, 449) // an unambiguous deletion is immediate
		if _, ok := l.ByPath("fn:g449"); ok || f.descCalls != 0 {
			t.Fatal("clean scan did not remove the right song or used reverse pages")
		}
	})
}

// Navidrome omits the total. Jellyfin and Emby provide it. All three request 200 rows.
type fixedPages struct {
	fakeServer
	kind, prefix string
	pages        *pagedFeiniuRemote
}

func (s *fixedPages) Kind() string   { return s.kind }
func (s *fixedPages) Prefix() string { return s.prefix }
func (s *fixedPages) Rows(ctx context.Context, page, size int) ([]Row, int, error) {
	if size != pageSize {
		return nil, 0, fmt.Errorf("unexpected size %d", size)
	}
	songs, total, err := s.pages.Songs(ctx, page, size)
	rows := feiniuRows(songs)
	for i := range rows {
		rows[i].Track.Path = s.prefix + rows[i].GUID
	}
	if s.kind == KindNavidrome {
		total = -1
	}
	return rows, total, err
}

func TestFixedPagesDisplacedSongs(t *testing.T) {
	t.Parallel()
	for kind, prefix := range map[string]string{KindNavidrome: "nd:", KindJellyfin: "jf:", KindEmby: "em:"} {
		t.Run(kind, func(t *testing.T) {
			l, _ := newLib(t, nil)
			f := &pagedFeiniuRemote{songs: makeSongs(203)}
			l.Servers = []Server{&fixedPages{fakeServer: fakeServer{linked: true}, kind: kind, prefix: prefix, pages: f}}
			if err := l.Linked(t.Context(), kind); err != nil {
				t.Fatal(err)
			}
			scan(t, l, 203)
			f.songs, f.dupOnPage2 = f.songs[:202], true
			scan(t, l, 203)
			f.songs[200], f.songs[201] = f.songs[201], f.songs[200]
			scan(t, l, 202)
			if _, ok := l.ByPath(prefix + "g202"); ok {
				t.Fatal("deleted song still present")
			}
		})
	}
}

func TestRestartResetsMissing(t *testing.T) {
	t.Parallel()
	for _, when := range []string{"between scans", "during scan"} {
		t.Run(when, func(t *testing.T) {
			l, _ := newLib(t, nil)
			f := &pagedFeiniuRemote{songs: makeSongs(1)}
			l.Servers = []Server{Feiniu{f}}
			scan(t, l, 1)
			f.songs = nil
			if when == "during scan" {
				f.beforePage = func(bool, int, int) error { l.Restart(); return nil }
			}
			scan(t, l, 1)
			f.beforePage = nil
			if when == "between scans" {
				l.Restart()
			}
			scan(t, l, 1) // first empty result under the new account
			scan(t, l, 0)
		})
	}
}

func TestFeiniuEmptyPageNeedsConfirmation(t *testing.T) {
	t.Parallel()
	l, _ := newLib(t, nil)
	f := &pagedFeiniuRemote{songs: makeSongs(3)}
	l.Servers = []Server{Feiniu{f}}
	scan(t, l, 3)
	f.songs = nil
	scan(t, l, 3)
	f.songs = makeSongs(3)
	scan(t, l, 3)
	f.songs = nil
	scan(t, l, 3)
	scan(t, l, 0)
}

func TestFeiniuTailBackfillAndPartialRead(t *testing.T) {
	t.Parallel()
	ctx := context.Background()

	t.Run("tail backfill finishes sync after page cap", func(t *testing.T) {
		for _, pageErr := range []bool{false, true} {
			l, _ := newLib(t, nil)
			songs := makeSongs(520)
			// Put a skipped .dsf track in the overlap window and tie timestamps at the boundary.
			songs[395] = song(395, "跳过", "甲", "/vol1/1000/音乐/skip.dsf")
			songs[395].Created = 1700000399
			for i := 396; i <= 405; i++ {
				songs[i].Created = 1700000399
			}
			// Seed one old song that was later deleted from 飞牛; it must be removed once complete.
			f := &pagedFeiniuRemote{songs: append(slices.Clone(songs), song(9999, "已删", "甲", "/vol1/1000/音乐/gone.flac")), enableDesc: true}
			l.Servers = []Server{Feiniu{f}}
			if err := l.Scan(ctx); err != nil || l.Size() != 520 {
				t.Fatalf("seed: err=%v size=%d", err, l.Size())
			}

			// Now simulate 飞牛 clamping to 200 and capping at 2 pages (400 songs per direction).
			f.songs = songs
			f.maxSize = 200
			f.maxPage = 2
			f.pageErr = pageErr
			f.ascSizes = nil
			f.descCalls = 0
			if err := l.Scan(ctx); err != nil || l.Size() != 519 {
				t.Fatalf("pageErr=%v: err=%v size=%d desc=%d", pageErr, err, l.Size(), f.descCalls)
			}
			st := l.Status().Last
			if st.Removed != 1 || st.Skipped != 1 || f.descCalls == 0 {
				t.Fatalf("pageErr=%v: removed=%d skipped=%d desc=%d", pageErr, st.Removed, st.Skipped, f.descCalls)
			}
		}
	})

	t.Run("equal additions and deletions between passes", func(t *testing.T) {
		l, _ := newLib(t, nil)
		songs := makeSongs(7)
		f := &pagedFeiniuRemote{songs: songs[:6], enableDesc: true}
		l.Servers = []Server{Feiniu{f}}
		scan(t, l, 6)
		middle, _ := l.ByPath("fn:g4")
		f.maxSize, f.maxPage = 2, 2
		f.beforePage = func(desc bool, page, size int) error {
			if desc {
				f.songs = songs[1:] // forward g0–g3, reverse g6 and g5, total still six
			}
			return nil
		}
		scan(t, l, 7)
		scan(t, l, 7) // first absence of g0
		scan(t, l, 6)
		if current, ok := l.ByPath("fn:g4"); !ok || current.ID != middle.ID {
			t.Fatal("middle song lost its original ID")
		}
	})

	t.Run("still incomplete keeps existing songs and exposes read tracks", func(t *testing.T) {
		l, _ := newLib(t, nil)
		// First sync 1 existing track that is absent from the capped read window later.
		f := &pagedFeiniuRemote{songs: []feiniu.Song{song(8888, "老歌", "甲", "/vol1/1000/音乐/old.flac")}, enableDesc: true}
		l.Servers = []Server{Feiniu{f}}
		if err := l.Scan(ctx); err != nil || l.Size() != 1 {
			t.Fatalf("seed: err=%v size=%d", err, l.Size())
		}

		// Library now has 900 songs, capped to 200 × 2 pages = 400 per direction (800 total < 900).
		f.songs = makeSongs(900)
		f.maxSize = 200
		f.maxPage = 2
		f.pageErr = true
		err := l.Scan(ctx)
		if err == nil {
			t.Fatal("expected partial read error")
		}
		if got := err.Error(); !strings.Contains(got, "900") || !strings.Contains(got, "800") || !strings.Contains(got, "page out of range") {
			t.Fatalf("error should state total, read counts and original server error, got: %s", got)
		}
		// Existing track was not deleted, and the 800 newly read tracks are immediately usable.
		if _, ok := l.ByPath("fn:g8888"); !ok {
			t.Fatal("existing track must not be deleted on incomplete sync")
		}
		if _, ok := l.ByPath("fn:g0"); !ok {
			t.Fatal("forward-read track must be usable immediately")
		}
		if _, ok := l.ByPath("fn:g899"); !ok {
			t.Fatal("tail-read track must be usable immediately")
		}
		if l.Size() != 801 {
			t.Fatalf("expected 801 usable tracks (1 kept + 800 read), got %d", l.Size())
		}
	})
}
