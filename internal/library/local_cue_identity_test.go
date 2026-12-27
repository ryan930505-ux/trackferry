package library

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"trackferry/internal/store"
)

// discs is a music folder of two-song albums told apart by their audio.
type discs struct {
	*testing.T
	l   *Library
	dir string
}

func newDiscs(t *testing.T) *discs {
	l, dir := newLib(t, map[string][]byte{"other/anchor.mp3": id3("路标", "林原")})
	return &discs{T: t, l: l, dir: dir}
}

func (d *discs) must(err error) {
	d.Helper()
	if err != nil {
		d.Fatal(err)
	}
}

func (d *discs) whole(folder string, seed byte) {
	audio := wave(3)
	audio[80] = seed
	put(d.T, d.dir, folder+"/disc.wav", audio)
}

func (d *discs) album(folder, title string, seed byte) {
	d.whole(folder, seed)
	put(d.T, d.dir, folder+"/disc.cue", []byte(strings.NewReplacer("日出", title, "月落", title+"二").Replace(sheet)))
}

func (d *discs) remove(name string) { d.Helper(); d.must(os.RemoveAll(filepath.Join(d.dir, name))) }
func (d *discs) move(from, to string) {
	d.Helper()
	d.must(os.Rename(filepath.Join(d.dir, from), filepath.Join(d.dir, to)))
}

func (d *discs) song(title string) store.TrackRow {
	d.Helper()
	for _, r := range d.l.AllTracks() {
		if r.Title == title {
			return r
		}
	}
	d.Fatalf("no song %q", title)
	return store.TrackRow{}
}

func (d *discs) list(name string, songs ...store.TrackRow) int64 {
	d.Helper()
	pl, err := d.l.st.CreateList(d.Context(), name)
	d.must(err)
	for _, s := range songs {
		_, err = d.l.st.AddListItems(d.Context(), pl.ID, []store.ListItem{{Ref: "lib:" + s.ListPath(), Title: s.Title}})
		d.must(err)
	}
	return pl.ID
}

// reaches lists the songs a list can play, "-" for a missing one.
func (d *discs) reaches(id int64) string {
	d.Helper()
	items, err := d.l.st.ListItems(d.Context(), id)
	d.must(err)
	var out []string
	for _, it := range items {
		title := "-"
		if t, ok := d.l.ByListPath(strings.TrimPrefix(it.Ref, "lib:")); ok {
			title = t.Title
		}
		out = append(out, title)
	}
	return strings.Join(out, " ")
}

func (d *discs) same(title string, before store.TrackRow, folder string) {
	d.Helper()
	got := d.song(title)
	if got.ID != before.ID || got.Path != before.Path || got.Cue == nil || got.Cue.Local.Path != folder+"/disc.wav" {
		d.Errorf("%s was %d %s, is %d %s", title, before.ID, before.Path, got.ID, got.Path)
	}
}

func TestLocalCueSwappedFolders(t *testing.T) {
	for _, mode := range []string{"direct", "deleted first", "sheets away"} {
		t.Run(mode, func(t *testing.T) {
			d := newDiscs(t)
			d.album("CD1", "晨星", 1)
			d.album("CD2", "山雨", 2)
			scan(t, d.l, 5)
			star, star2, rain := d.song("晨星"), d.song("晨星二"), d.song("山雨")
			list := d.list("常听", star2, rain, star)
			switch mode {
			case "deleted first":
				d.remove("CD1")
				d.remove("CD2")
				scan(t, d.l, 1)
				d.album("CD1", "山雨", 2)
				d.album("CD2", "晨星", 1)
			case "sheets away":
				d.remove("CD1/disc.cue")
				d.remove("CD2/disc.cue")
				scan(t, d.l, 3)
				d.album("CD1", "山雨", 2)
				d.album("CD2", "晨星", 1)
			default:
				d.move("CD1", "swap")
				d.move("CD2", "CD1")
				d.move("swap", "CD2")
			}
			for range 2 {
				scan(t, d.l, 5)
				d.same("晨星", star, "CD2")
				d.same("晨星二", star2, "CD2")
				d.same("山雨", rain, "CD1")
				if got := d.reaches(list); got != "晨星二 山雨 晨星" {
					t.Error(got)
				}
			}
		})
	}
}

// A collapsed album waits under its own name. What takes its place does not
// receive its entries, and it gets them back wherever it returns.
func TestLocalCueReplacedWhileCollapsed(t *testing.T) {
	d := newDiscs(t)
	d.album("CD1", "晨星", 1)
	scan(t, d.l, 3)
	star, star2 := d.song("晨星"), d.song("晨星二")
	picked := d.list("常听", star2)
	fav, err := d.l.st.Favorites(d.Context())
	d.must(err)
	_, err = d.l.st.AddListItems(d.Context(), fav.ID, []store.ListItem{{Ref: "lib:" + star2.ListPath(), Title: star2.Title}})
	d.must(err)
	d.remove("CD1/disc.cue")
	scan(t, d.l, 2)
	whole, _ := d.l.ByPath("CD1/disc.wav")
	added := d.list("新加", whole)
	d.must(d.l.st.SavePlaylistProgress(d.Context(), "long", store.PlaylistProgress{TrackID: whole.ID, TrackPath: whole.ListPath(), Position: 500}))
	d.remove("CD1")
	scan(t, d.l, 1)
	d.album("CD1", "山雨", 2)
	for range 2 {
		scan(t, d.l, 3)
		for _, id := range []int64{picked, fav.ID, added} {
			if got := d.reaches(id); got != "-" {
				t.Fatal(id, got)
			}
		}
		if p, err := d.l.st.PlaylistProgress(d.Context(), "long"); err != nil || p.TrackPath == d.song("山雨").ListPath() {
			t.Fatal(p, err)
		}
	}
	d.album("CD3", "晨星", 1)
	scan(t, d.l, 5)
	d.same("晨星", star, "CD3")
	for id, want := range map[int64]string{picked: "晨星二", fav.ID: "晨星二", added: "晨星 晨星二"} {
		if got := d.reaches(id); got != want {
			t.Error(id, got, want)
		}
	}
}

// Another recording without a sheet is not the album collapsed.
func TestLocalCueReplacedByPlainFile(t *testing.T) {
	d := newDiscs(t)
	d.album("CD1", "晨星", 1)
	scan(t, d.l, 3)
	star := d.song("晨星")
	list := d.list("常听", star)
	d.move("CD1", "CD2")
	d.whole("CD1", 2)
	scan(t, d.l, 4)
	d.same("晨星", star, "CD2")
	if got := d.reaches(list); got != "晨星" {
		t.Fatal(got)
	}
	d.move("CD2", ".away")
	d.whole("CD1", 3)
	scan(t, d.l, 2)
	if got := d.reaches(list); got != "-" {
		t.Fatal(got)
	}
}

func TestLocalCueCopies(t *testing.T) {
	d := newDiscs(t)
	d.album("CD1", "晨星", 1)
	scan(t, d.l, 3)
	star := d.song("晨星")
	list := d.list("常听", star)
	// Two copies in use stay two albums.
	d.album("备份", "晨星", 1)
	for range 2 {
		scan(t, d.l, 5)
		if got, ok := d.l.Track(star.ID); !ok || got.Path != star.Path || got.Cue.Local.Path != "CD1/disc.wav" {
			t.Fatal(got)
		}
	}
	// A former copy must not stand in the way of the album moving on.
	d.remove("备份")
	scan(t, d.l, 3)
	d.move("CD1", "归档")
	scan(t, d.l, 3)
	d.same("晨星", star, "归档")
	d.remove("归档")
	scan(t, d.l, 1)
	d.album("归档", "山雨", 2)
	scan(t, d.l, 3)
	d.album("CD3", "晨星", 1)
	scan(t, d.l, 5)
	d.same("晨星", star, "CD3")
	if got := d.reaches(list); got != "晨星" {
		t.Fatal(got)
	}
	// Overwriting one album with a copy of another is not a new rip of it.
	rain := d.song("山雨")
	d.album("归档", "晨星", 1)
	scan(t, d.l, 5)
	d.same("晨星", star, "CD3")
	if got, ok := d.l.Track(rain.ID); ok {
		t.Fatal(got)
	}
}
