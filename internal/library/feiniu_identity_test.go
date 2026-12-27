package library

import (
	"context"
	"encoding/json"
	"errors"
	"math/rand/v2"
	"reflect"
	"slices"
	"strconv"
	"strings"
	"testing"
	"time"

	"trackferry/internal/feiniu"
	"trackferry/internal/store"
)

func autumnSongs() ([]feiniu.Song, feiniu.Song) {
	cuts := numbered(cueSong{"松林", 0, 200000}, cueSong{"薄雾", 0, 220000})
	songs := leftoverAlbum("雾谷/秋水.flac", cuts, []cueSong{{"松林", 1, 200000}})
	plain := song(1, "秋水", "山雀", songs[0].Audio.Path)
	plain.Duration = 210000
	return songs, plain
}

func TestFeiniuSingleSurvivesAbsenceAndSheetReturn(t *testing.T) {
	songs, plain := autumnSongs()
	for _, start := range []string{"sheet", "plain", "plain with other GUID"} {
		t.Run(start, func(t *testing.T) {
			f := newRecoveryNAS(t, flacHead("秋水", 210000))
			if start == "sheet" {
				f.sync(t, songs)
			} else {
				single := plain
				if start == "plain with other GUID" {
					single.GUID = "g9"
				}
				f.sync(t, []feiniu.Song{single, songs[2]})
			}
			before, ok := f.Locate("秋水", "山雀")
			if !ok {
				t.Fatal(before)
			}
			k := keepRow(t, f, before)
			for _, listing := range [][]feiniu.Song{songs, songs[2:], songs, {plain, songs[2]}, songs} {
				f.sync(t, listing)
				if len(listing) == 1 {
					if _, found := f.Track(k.id); found {
						t.Fatal("absent file still indexed")
					}
					continue
				}
				got, found := f.Track(k.id)
				if !found || got.Title != "秋水" || got.FilePath != plain.Audio.Path || (listing[0].Cue && (got.GUID != "" || got.Path == "fn:g1")) {
					t.Fatal(before, got)
				}
				k.check(t, f, 0, got.Path)
				checkCueAlarm(t, f, k.alarm, got)
			}
		})
	}
}

func TestFeiniuMissingCutAfterSheetRemoval(t *testing.T) {
	songs, plain := autumnSongs()
	for _, fill := range []bool{false, true} {
		f := newRecoveryNAS(t, flacHead("秋水", 210000))
		f.indexCuts(t, songs[:2])
		first := keep(t, f, "g1")
		f.sync(t, songs[:2])
		first.check(t, f, 0, "")
		want := ""
		listing := []feiniu.Song{plain}
		if fill {
			f.sync(t, songs)
			want = "fn:g41"
			listing = append(listing, songs[2])
			first.check(t, f, 0, want)
		}
		f.sync(t, listing)
		first.check(t, f, 0, want)
		for _, id := range first.lists {
			items, err := f.st.ListItems(t.Context(), id)
			if err != nil || len(items) != 1 || items[0].Title != "松林" {
				t.Fatal(items, err)
			}
			got, ok := f.ByListPath(strings.TrimPrefix(items[0].Ref, "lib:"))
			if ok != fill || got.Path != want {
				t.Fatal("wrong persisted reference", items, got)
			}
		}
		f.sync(t, songs)
		first.check(t, f, 0, "fn:g41")
	}
}

func TestFeiniuFileOnlyUsesStream(t *testing.T) {
	ctx := t.Context()
	songs, _ := autumnSongs()
	f := newRecoveryNAS(t, flacHead("秋水", 210000, "LYRICS=[00:01.00]秋水映星河"))
	f.sync(t, songs[:2])
	got, ok := f.Locate("秋水", "山雀")
	if !ok || got.GUID != "" || got.StreamGUID != "g1" {
		t.Fatal(got)
	}
	if _, ok := f.CopyOn(got.ID, KindFeiniu); ok {
		t.Fatal("stream counted as an imported song")
	}
	if _, per, indexed := f.AwaitImportedTrack(ctx, got.Title, got.Artist, "", []string{KindFeiniu}, time.Nanosecond); indexed || len(per) != 0 {
		t.Fatal(per)
	}
	if _, err := f.SetFavorite(ctx, got.ID, true); !errors.Is(err, ErrNotRemote) || f.writes.Load() != 0 {
		t.Fatal("wrote a cut favourite", err, f.writes.Load())
	}
	text, remote, err := f.RemoteLyrics(ctx, got)
	if err != nil || !remote || !strings.Contains(text, "秋水映星河") || strings.Contains(text, "松林深处起清风") || f.lyricRequests.Load() != 0 {
		t.Fatal(text, remote, err, f.lyricRequests.Load())
	}
}

// Start with real 1.32-style references to the virtual cuts, then keep a
// second set pointing to the file itself. Check persisted and live references
// separately, including between an interrupted scan and its retry.
func TestFeiniuRandomSheetChanges(t *testing.T) {
	ctx := t.Context()
	rng := rand.New(rand.NewPCG(1320, 712))
	songs, plain := autumnSongs()
	f := newRecoveryNAS(t, flacHead("秋水", 210000))
	f.indexCuts(t, songs[:2])
	first, second := keep(t, f, "g1"), keep(t, f, "g2")
	f.sync(t, songs[:2])
	original, ok := f.Locate("秋水", "山雀")
	if !ok {
		t.Fatal(original)
	}
	file := keepRow(t, f, original)
	pad := []feiniu.Song{song(70, "山岚", "云杉", "林间/山岚.flac"), song(71, "雁阵", "云杉", "林间/雁阵.flac"), song(72, "溪水", "云杉", "林间/溪水.flac")}
	type state struct{ present, sheet, other, real bool }
	now := state{present: true, sheet: true}
	next := now
	matched := false
	for step := range 512 {
		switch rng.IntN(4) {
		case 0:
			next.present = !next.present
		case 1:
			next.sheet = !next.sheet
		case 2:
			next.other = !next.other
		case 3:
			next.real = !next.real
		}
		var listing []feiniu.Song
		if next.present {
			listing = []feiniu.Song{plain}
			if next.sheet {
				listing = slices.Clone(songs[:2])
			}
			if next.other {
				listing[0].GUID = "g9"
				if next.sheet {
					listing[1].GUID = "g10"
				}
			}
		}
		if next.real {
			listing = append(listing, songs[2])
		}
		listing = append(listing, pad...)
		interrupt := rng.IntN(6) == 0
		f.interrupted.Store(interrupt)
		f.list.Store(listing)
		if err := f.Scan(ctx); (err != nil) != interrupt {
			t.Fatalf("step %d interrupt=%v: %v", step, interrupt, err)
		}
		if !interrupt {
			now = next
			matched = matched || now.present && now.sheet && now.real
		}
		if step%13 == 0 {
			if err := f.Load(ctx); err != nil {
				t.Fatal(err)
			}
		}
		got, found := f.Track(file.id)
		if found != now.present || found && (got.Title != "秋水" || got.FilePath != plain.Audio.Path || (got.GUID == "") != now.sheet) {
			t.Fatalf("step %d %+v: file became %+v", step, now, got)
		}
		if found && now.sheet {
			if got.Path != original.Path || !f.OriginalOnly(got.Path) {
				t.Fatal(step, got)
			}
			if _, err := f.SetFavorite(ctx, got.ID, true); !errors.Is(err, ErrNotRemote) {
				t.Fatal(step, err)
			}
		}
		for n, k := range []kept{first, second, file} {
			title := []string{"松林", "薄雾", "秋水"}[n]
			a, err := f.st.Alarm(ctx, k.alarm)
			var ref struct {
				ID int64 `json:"track_id"`
			}
			if err != nil || json.Unmarshal([]byte(a.SourceRef), &ref) != nil || ref.ID == 0 {
				t.Fatal(step, a, err)
			}
			progress, err := f.st.PlaylistProgress(ctx, k.progress)
			if err != nil || progress.Position != 42000 || progress.TrackID != ref.ID {
				t.Fatal(step, progress, ref, err)
			}
			if row, ok := f.Track(ref.ID); ok && row.Title != title || n == 2 && ref.ID != file.id {
				t.Fatal(step, title, ref, row)
			}
			for i, id := range k.lists {
				items, err := f.st.ListItems(ctx, id)
				if err != nil || len(items) != 1+2*i {
					t.Fatal(step, items, err)
				}
				it := items[n*i]
				path := strings.TrimPrefix(it.Ref, "lib:")
				target, _ := f.FeiniuListRef(path)
				row, ok := f.ByListPath(target)
				want := n == 2 && now.present || n == 0 && matched && now.real
				if it.Title != title || ok && (row.Title != title || row.Path != path) || !interrupt && want != ok {
					t.Fatalf("step %d %+v %s: %+v -> %+v", step, now, title, it, row)
				}
			}
		}
		if f.writes.Load() != 0 {
			t.Fatalf("step %d: wrote to Feiniu", step)
		}
	}
}

func TestFeiniuUnrelatedUpgradeKeepsLibrary(t *testing.T) {
	ctx := t.Context()
	for _, album := range []bool{false, true} {
		f := newRecoveryNAS(t, flacHead("长夜", 420000))
		songs, plain := autumnSongs()
		if album {
			f.indexCuts(t, songs[:2])
			songs = songs[:2]
		} else {
			songs = []feiniu.Song{plain}
			f.sync(t, songs)
		}
		row, ok := f.ByPath("fn:g1")
		if !ok {
			t.Fatal(row)
		}
		k := keepRow(t, f, row)
		before, version, err := f.st.TrackSnapshot(ctx)
		if err != nil {
			t.Fatal(err)
		}
		for range 2 {
			f.sync(t, songs)
			after, v, err := f.st.TrackSnapshot(ctx)
			if err != nil || v != version || !reflect.DeepEqual(before, after) || f.Status().Last.CuePending != 0 {
				t.Fatal(before, after, v, version, err)
			}
			k.check(t, f, 0, row.Path)
			files, err := f.st.FeiniuCueFiles(ctx, f.CueCache.Scope())
			if err != nil || !album && len(files) != 0 || files[row.FilePath].SongPath != "" {
				t.Fatal(files, err)
			}
		}
	}
}

func TestFeiniuUpgradeWithRenumberedCuts(t *testing.T) {
	songs, plain := autumnSongs()
	f := newRecoveryNAS(t, flacHead("秋水", 210000))
	f.indexCuts(t, songs[:2])
	first, second := keep(t, f, "g1"), keep(t, f, "g2")
	songs[0].GUID, songs[1].GUID = "g9", "g10"
	f.sync(t, songs)
	first.check(t, f, 0, "fn:g41")
	second.check(t, f, 1, "")
	plain.GUID = "g2"
	f.sync(t, []feiniu.Song{plain, songs[2]})
	first.check(t, f, 0, "fn:g41")
	second.check(t, f, 1, "")
}

// A favourited cut lights its song like the song's own heart, whichever is listed first.
func TestFeiniuCutFavoriteLightsItsSong(t *testing.T) {
	for _, songFirst := range []bool{false, true} {
		songs, _ := autumnSongs()
		cut, own := &songs[0], &songs[2]
		if songFirst {
			songs[0], songs[2] = songs[2], songs[0]
			cut, own = own, cut
		}
		f := newRecoveryNAS(t, flacHead("秋水", 210000))
		f.sync(t, songs)
		check := func(want, changed bool) {
			t.Helper()
			before := f.IndexVersion()
			f.sync(t, songs)
			real, ok := f.ByPath("fn:g41")
			saved, err := f.st.TrackFavorite(t.Context(), real.ID)
			if err != nil || !ok || real.Favorite != want || saved != want {
				t.Fatalf("song first %v: %+v, saved %v, %v", songFirst, real, saved, err)
			}
			log, err := f.st.LibraryChangesThrough(t.Context(), before, f.IndexVersion(), 100)
			if err != nil {
				t.Fatal(err)
			}
			told := slices.ContainsFunc(log, func(c store.LibraryChange) bool {
				return c.EntityType == store.EntityTrack && c.EntityID == strconv.FormatInt(real.ID, 10) && c.Action == store.ChangeUpsert
			})
			if told != changed || f.Status().Last.Added > 0 != changed {
				t.Fatalf("song first %v: changes %+v, status %+v", songFirst, log, f.Status().Last)
			}
		}
		check(false, false)
		cut.Favorite = true
		check(true, true)
		check(true, false)
		f.interrupted.Store(true)
		if f.Scan(t.Context()) == nil {
			t.Fatal("the listing was not interrupted")
		}
		f.interrupted.Store(false)
		check(true, false)
		own.Favorite = true
		check(true, false)
		cut.Favorite = false
		check(true, false)
		own.Favorite = false
		check(false, true)
		cut.Favorite = true
		check(true, true)
		cut.Favorite = false
		check(false, true)
	}
}

type recentServer struct{ *fakeServer }

func (recentServer) RecentRows(context.Context, string, int) ([]Row, error) { return []Row{}, nil }

// The page of recent songs shows a song without the heart of its cut.
func TestFeiniuImportKeepsHeartOfCut(t *testing.T) {
	for _, copied := range []bool{false, true} {
		songs, _ := autumnSongs()
		songs[0].Favorite = !copied
		f := newRecoveryNAS(t, flacHead("秋水", 210000))
		f.sync(t, songs)
		saved := func() bool {
			t.Helper()
			rows, err := f.st.TracksAt(t.Context(), []string{"fn:g41"})
			if err != nil || len(rows) != 1 {
				t.Fatal(rows, err)
			}
			return rows[0].Favorite
		}
		if saved() == copied {
			t.Fatal("the song does not follow its cut")
		}
		if copied { // shown as the copy of another server, whose heart is its own
			real, _ := f.ByPath("fn:g41")
			real.ID, real.Path, real.GUID, real.Favorite = 0, "nd:n41", "n41", true
			f.Servers = append([]Server{recentServer{&fakeServer{linked: true}}}, f.Servers...)
			if err := f.st.SaveTracks(t.Context(), 1, []store.TrackRow{real}, nil); err != nil {
				t.Fatal(err)
			}
			if err := f.st.SetSetting(t.Context(), SettingOrder, "navidrome,"+KindFeiniu); err != nil {
				t.Fatal(err)
			}
			if err := f.Load(t.Context()); err != nil {
				t.Fatal(err)
			}
			if shown, _ := f.ByPath("fn:g41"); shown.Path != "nd:n41" {
				t.Fatalf("shown as %s", shown.Path)
			}
		}
		added := song(70, "新雨", "云杉", "新歌/新雨.flac")
		added.Duration = 180000
		f.list.Store([]feiniu.Song{added, songs[2], songs[0], songs[1]})
		f.interrupted.Store(true) // the full scan that follows must not repair it
		got, _, ok := f.AwaitImportedTrack(t.Context(), "新雨", "云杉", "新歌/新雨.flac", []string{KindFeiniu}, 3*time.Second)
		if !ok || got.GUID != "g70" || saved() == copied {
			t.Errorf("copied %v: imported %+v, heart %v", copied, got, saved())
		}
	}
}
