package library

import (
	"encoding/json"
	"fmt"
	"slices"
	"strings"
	"testing"
	"time"

	"trackferry/internal/feiniu"
	"trackferry/internal/store"
)

type cueSong struct {
	title string
	no    int
	ms    float64
}

// album lists a leftover sheet over file as g1, g2…, and the songs beside it as g41….
func leftoverAlbum(file string, cuts, songs []cueSong) (listed []feiniu.Song) {
	for i, c := range cuts {
		s := song(1+i, c.title, "山雀", file)
		s.Cue, s.TrackNo, s.Duration = true, c.no, c.ms
		s.Audio.Size, s.Audio.SampleRate, s.Audio.Codec = 28<<20, 44100, "flac"
		listed = append(listed, s)
	}
	for i, c := range songs {
		s := song(41+i, c.title, "山雀", fmt.Sprintf("%s/%s.flac", strings.Split(file, "/")[0], c.title))
		s.TrackNo, s.Duration = c.no, c.ms
		listed = append(listed, s)
	}
	return listed
}

func numbered(cuts ...cueSong) []cueSong {
	for i := range cuts {
		cuts[i].no = i + 1
	}
	return cuts
}

// kept is what a user has pointing at one song: an entry in a playlist and in the
// favourites, an alarm, and where a playlist stopped.
type kept struct {
	id, alarm int64
	lists     []int64
	progress  string
}

func keep(t *testing.T, f *recoveryNAS, guid string) kept {
	t.Helper()
	row, ok := f.ByPath("fn:" + guid)
	if !ok || row.Cue == nil {
		t.Fatal(guid, row)
	}
	return keepRow(t, f, row)
}

func keepRow(t *testing.T, f *recoveryNAS, row store.TrackRow) kept {
	t.Helper()
	guid := row.ListPath()
	pl, err := f.st.CreateList(t.Context(), "歌单"+guid)
	if err != nil {
		t.Fatal(err)
	}
	fav, err := f.st.Favorites(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	k := kept{row.ID, setCueAlarm(t, f, row), []int64{pl.ID, fav.ID}, "at" + guid}
	for _, id := range k.lists {
		if _, err := f.st.AddListItems(t.Context(), id, []store.ListItem{{Ref: "lib:" + guid, Title: row.Title}}); err != nil {
			t.Fatal(err)
		}
	}
	if err := f.st.SavePlaylistProgress(t.Context(), k.progress, store.PlaylistProgress{TrackID: row.ID, Position: 42000}); err != nil {
		t.Fatal(err)
	}
	return k
}

// check follows every reference to the song it reaches now; "" is a missing song.
func (k kept) check(t *testing.T, f *recoveryNAS, at int, want string) {
	t.Helper()
	row, found := f.ByPath(want)
	if want != "" && !found {
		t.Fatal("no song", want)
	}
	a, err := f.st.Alarm(t.Context(), k.alarm)
	if err != nil {
		t.Fatal(err)
	}
	var ref struct {
		ID int64 `json:"track_id"`
	}
	if err := json.Unmarshal([]byte(a.SourceRef), &ref); err != nil {
		t.Fatal(err)
	}
	p, err := f.st.PlaylistProgress(t.Context(), k.progress)
	if err != nil || p.Position != 42000 {
		t.Fatal(p, err)
	}
	for _, id := range []int64{ref.ID, p.TrackID} {
		if got, ok := f.Track(id); ok != found || got.Path != row.Path {
			t.Errorf("number %d reaches %q %v, want %q", id, got.Path, ok, want)
		}
	}
	for n, id := range k.lists {
		items, err := f.st.ListItems(t.Context(), id)
		if err != nil || len(items) <= n*at {
			t.Fatal(items, err)
		}
		it := items[n*at] // alone in the playlist, in order in the favourites
		if got, _ := resolvedCut(t, f.Library, strings.TrimPrefix(it.Ref, "lib:")); got != want || found && it.Title != row.Title {
			t.Errorf("list entry %+v reaches %q, want %q", it, got, want)
		}
	}
}

func (f *recoveryNAS) indexCuts(t *testing.T, songs []feiniu.Song) {
	t.Helper()
	f.offline.Store(true)
	f.sync(t, songs)
	if err := f.verifyCues(t.Context(), <-f.cueJobs); err != nil {
		t.Fatal(err)
	}
	f.offline.Store(false)
}

// Two albums already split into songs, with one song still under the sheet of the
// whole. The lengths are those a splitter really leaves.
func TestFeiniuLeftoverAlbums(t *testing.T) {
	damaged := numbered(cueSong{"囧璺曂", 0, 231413}, cueSong{"猋骉", 0, 267600}, cueSong{"淼焱垚", 0, 319040}, cueSong{"犇羴", 0, 264640}, cueSong{"鱻麤", 0, 214667},
		cueSong{"掱叒", 0, 216707}, cueSong{"叕芔茻", 0, 251894}, cueSong{"赑飍", 0, 192440}, cueSong{"馫驫", 0, 267467}, cueSong{"雥灥", 0, 0})
	names := []string{"小径", "白桦", "潮声", "钟楼", "远树", "竹影", "流沙", "孤岛", "山风", "归帆"}
	var clean, split []cueSong
	for i, ms := range []float64{208934, 210960, 263200, 232987, 271587, 232720, 269694, 249200, 222240, 0} {
		clean = append(clean, cueSong{names[i], i + 1, ms})
		if i == 9 {
			ms = 192271
		} else {
			ms += float64(4 + i*14/8)
		}
		if i != 2 {
			split = append(split, cueSong{names[i], i + 1, ms})
		}
	}
	for _, tc := range []struct {
		name        string
		cuts, songs []cueSong
		head        []byte
		ms          int64
		want        []string // the song of every cut
	}{
		{"damaged titles", damaged, []cueSong{{"晨雾", 1, 231418}, {"渡口", 1, 251911}, {"长桥", 3, 319045}, {"石阶", 7, 264658}, {"芦花", 2, 216725}, {"灯影", 5, 192458}, {"旧巷", 6, 239218}, {"秋池", 1, 267485}, {"野火", 3, 214685}},
			flacHead("听雨", 267605), 267605, []string{"g41", "g2", "g43", "g44", "g49", "g45", "g42", "g46", "g48", ""}},
		{"clean titles", clean, split, flacHead("潮声", 263205), 263205, []string{"g41", "g42", "g3", "g43", "g44", "g45", "g46", "g47", "g48", "g49"}},
	} {
		own := slices.IndexFunc(tc.want, func(g string) bool { return len(g) == 2 })
		for _, upgrade := range []bool{false, true} {
			t.Run(fmt.Sprintf("%s/upgrade=%t", tc.name, upgrade), func(t *testing.T) {
				songs := leftoverAlbum("霜桥/合辑.flac", tc.cuts, tc.songs)
				f := newRecoveryNAS(t, tc.head)
				var first, mine kept
				if upgrade {
					f.indexCuts(t, songs)
					first, mine = keep(t, f, "g1"), keep(t, f, tc.want[own])
				}
				var number int64
				for pass := range 3 {
					f.sync(t, songs)
					rep := f.Status().Last
					got, ok := f.ByPath("fn:" + tc.want[own])
					if !ok || got.Cue != nil || got.DurationMS != tc.ms || f.Size() != 1+len(tc.songs) || rep.CuePending != 0 {
						t.Fatal(got, f.Size(), rep)
					}
					if pass > 0 && (got.ID != number || rep.Added != 0 || rep.Removed != 0 || f.probes.Load() > 2) {
						t.Fatal(got, rep, f.probes.Load())
					}
					number = got.ID
					for i, guid := range tc.want {
						want := ""
						if guid != "" {
							want = "fn:" + guid
						}
						if ref, ok := resolvedCut(t, f.Library, fmt.Sprintf("fn:g%d", i+1)); !ok || ref != want {
							t.Errorf("cut %d is %q, want %q", i+1, ref, want)
						}
					}
					if upgrade {
						first.check(t, f, 0, "fn:g41")
						mine.check(t, f, 1, got.Path)
						if got.ID != mine.id {
							t.Fatal("the song lost its number", mine.id, got.ID)
						}
					}
				}
			})
		}
	}
}

// A file that is none of the cuts still plays, but the cut whose GUID it borrows
// keeps its own meaning.
func TestFeiniuUnknownCutLeavesFirstAlone(t *testing.T) {
	for _, beside := range []bool{false, true} {
		t.Run(fmt.Sprintf("first beside=%t", beside), func(t *testing.T) {
			cuts := numbered(cueSong{"小径", 0, 200000}, cueSong{"白桦", 0, 220000}, cueSong{"潮声", 0, 210000}, cueSong{"远山", 0, 330000})
			// The number and title of another disc, 100 seconds off.
			songs := leftoverAlbum("双碟/月落.flac", cuts, []cueSong{{"潮声", 3, 210000}, {"红叶", 2, 220500}, {"小径", 1, 200000}})
			if !beside {
				songs = songs[:len(songs)-1]
			}
			f := newRecoveryNAS(t, flacHead("月落", 310000, "TRACKNUMBER=3"))
			f.indexCuts(t, songs)
			refs := []kept{keep(t, f, "g1"), keep(t, f, "g2"), keep(t, f, "g3")}
			first := ""
			if beside {
				first = "fn:g43"
			}
			var number int64
			for range 2 {
				f.sync(t, songs)
				got, ok := f.ByPath(feiniuFilePath("test", songs[0].Audio.Path))
				if !ok || got.Title != "月落" || got.ID == refs[0].id || number != 0 && got.ID != number || got.GUID != "" || got.StreamGUID != "g1" {
					t.Fatal(got)
				}
				number = got.ID
				resp, err := f.manager.Open(t.Context(), "g1", "")
				if err != nil {
					t.Fatal(err)
				}
				resp.Body.Close()
				for i, want := range []string{first, "", "fn:g41"} {
					refs[i].check(t, f, i, want)
					if ref, ok := resolvedCut(t, f.Library, fmt.Sprintf("fn:g%d", i+1)); !ok || ref != want {
						t.Fatal(i, ref, want)
					}
				}
				// An entry made from now on is the song itself.
				if ref, _ := resolvedCut(t, f.Library, got.Path); ref != got.Path {
					t.Fatal(ref)
				}
			}
			// The file's tags are corrected later: the song and its number move to the right cut.
			f.heads = map[string][]byte{"g1": flacHead("远山", 330004)}
			for i := range cuts {
				songs[i].Created = 9
			}
			f.sync(t, songs)
			if got, ok := f.Track(number); !ok || got.Path != "fn:g4" || got.GUID != "g4" {
				t.Fatal(got)
			}
			refs[0].check(t, f, 0, first)
		})
	}
}

func TestFeiniuLeftoverSheetsShareDirectory(t *testing.T) {
	names := []string{"小径", "潮声", "远山"}
	var songs []feiniu.Song
	var cuts []cueSong
	for i, name := range names {
		cuts = append(cuts, cueSong{name, i, float64(200000 + i*20000)}) // numbered from 0
	}
	heads := map[string][]byte{}
	for i := range 2 {
		group := leftoverAlbum("霜桥/"+names[i]+".flac", cuts, nil)
		for j := range group {
			group[j].GUID = fmt.Sprintf("g%d", i*10+j+1)
			heads[group[j].GUID] = flacHead(names[i], uint64(cuts[i].ms)+5)
		}
		songs = append(songs, group...)
	}
	f := newRecoveryNAS(t, nil)
	f.indexCuts(t, songs)
	refs := []kept{keep(t, f, "g2"), keep(t, f, "g11"), keep(t, f, "g3")}
	f.heads = heads
	for range 2 {
		f.sync(t, songs)
		if f.Size() != 2 {
			t.Fatal(f.Size(), f.Status().Last)
		}
		for i, want := range []string{"fn:g12", "fn:g1", ""} {
			refs[i].check(t, f, i, want)
		}
	}
}

func TestFeiniuUnreadableHeaderKeepsSingle(t *testing.T) {
	songs := leftoverAlbum("霜桥/潮声.flac", []cueSong{{"小径", 1, 200000}, {"潮声", 3, 263200}, {"归帆", 4, 0}}, nil) // no second cut
	f := newRecoveryNAS(t, flacHead("潮声", 263205))
	f.indexCuts(t, songs)
	mine := keep(t, f, "g2")
	f.sync(t, songs)
	mine.check(t, f, 0, "fn:g2")
	touch := func(at int64) {
		for i := range songs {
			songs[i].Created = at
		}
	}
	touch(7)
	f.offline.Store(true)
	for range 2 {
		f.sync(t, songs)
		mine.check(t, f, 0, "fn:g2")
		if f.Size() != 1 || f.Status().Last.CuePending != 0 {
			t.Fatal(f.Size(), f.Status().Last)
		}
	}
	f.offline.Store(false)
	f.sync(t, songs)
	mine.check(t, f, 0, "fn:g2")
	if got, ok := f.Track(mine.id); !ok || !f.OriginalOnly(got.Path) {
		t.Fatal(got)
	}
	// A readable file that is something else ends the exception.
	touch(8)
	f.heads = map[string][]byte{"g2": []byte("not a song")}
	f.sync(t, songs)
	if f.OriginalOnly("fn:g2") || f.Status().Last.CuePending != 2 {
		t.Fatal(f.Status().Last)
	}
}

// An import can save the plain file before the full scan sees that the sheet is gone.
func TestFeiniuImportBeforeSheetRemoval(t *testing.T) {
	songs := leftoverAlbum("霜桥/潮声.flac", numbered(cueSong{"小径", 0, 200000}, cueSong{"潮声", 0, 263200}), nil)
	f := newRecoveryNAS(t, flacHead("潮声", 263205))
	f.indexCuts(t, songs)
	mine := keep(t, f, "g2")
	f.sync(t, songs)
	plain := song(50, "潮声", "山雀", songs[0].Audio.Path)
	plain.Duration = 263205
	row := feiniuRows([]feiniu.Song{plain})[0].Track
	if err := f.st.SaveTracks(t.Context(), 0, []store.TrackRow{row}, nil); err != nil {
		t.Fatal(err)
	}
	if err := f.Load(t.Context()); err != nil {
		t.Fatal(err)
	}
	imported, _ := f.ByPath("fn:g50")
	alarm, err := f.st.CreateAlarm(t.Context(), store.Alarm{SourceKind: "track", SourceRef: fmt.Sprintf(`{"track_id":%d}`, imported.ID)}, time.Now())
	if err != nil {
		t.Fatal(err)
	}
	for range 2 {
		f.sync(t, []feiniu.Song{plain})
		mine.check(t, f, 0, "fn:g50")
		got, ok := f.Track(mine.id)
		if !ok || f.Size() != 1 {
			t.Fatal(got, f.Size())
		}
		checkCueAlarm(t, f, alarm.ID, got)
	}
}

func TestFeiniuRecoveredAlbumID(t *testing.T) {
	for _, format := range []string{"flac", "mp4"} {
		t.Run(format, func(t *testing.T) {
			songs := leftoverAlbum("霜桥/潮声."+format, numbered(cueSong{"小径", 0, 200000}, cueSong{"潮声", 0, 260000}), []cueSong{{"白桦", 1, 100000}, {"远山", 1, 110000}})
			for i, id := range []string{"sheet", "sheet", "one", "two"} {
				if err := json.Unmarshal(fmt.Appendf(nil, `{"guid":%q,"name":"霜桥"}`, id), &songs[i].Album); err != nil {
					t.Fatal(err)
				}
				if i < 2 && format == "mp4" {
					songs[i].Audio.Codec, songs[i].Audio.Format = "aac", format
				}
			}
			head, want := flacHead("潮声", 260000, "ALBUM=霜桥"), "flac"
			if format == "mp4" {
				head, want = recoveryM4A(260), "m4a"
			}
			f := newRecoveryNAS(t, head)
			f.sync(t, songs)
			// Two albums here share the name, and the sheet's own is neither.
			if got, ok := f.ByPath("fn:g2"); !ok || got.Cue != nil || got.Format != want || got.AlbumID != "" {
				t.Fatal(got, f.Status().Last)
			}
		})
	}
}

// Check the actual destination, including that a missing entry cannot be played.
func resolvedCut(t *testing.T, l *Library, p string) (string, bool) {
	t.Helper()
	dest, ok := l.FeiniuListRef(p)
	if strings.HasPrefix(dest, missingCutPrefix) {
		if song, found := l.ByListPath(dest); found {
			t.Fatal("missing cut played", song)
		}
		return "", ok
	}
	return dest, ok
}
