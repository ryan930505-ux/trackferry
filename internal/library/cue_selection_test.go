package library

import (
	"os"
	"path/filepath"
	"slices"
	"testing"

	"trackferry/internal/store"
)

func TestCueRestoresEachListSelection(t *testing.T) {
	ctx := t.Context()
	l, dir := newLib(t, map[string][]byte{"disc.wav": wave(3), "disc.cue": []byte(sheet)})
	scan(t, l, 2)
	one, two := l.index().rows[0], l.index().rows[1]
	first, second := "lib:"+one.ListPath(), "lib:"+two.ListPath()
	must := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}
	fav, err := l.st.Favorites(ctx)
	must(err)
	create := func(name string) int64 {
		p, err := l.st.CreateList(ctx, name)
		must(err)
		return p.ID
	}
	mixed, moved, removed, added, again := create("穿插"), create("调序"), create("删掉"), create("新加"), create("重新加")
	movedPair := create("整轨挪到最后")
	add := func(id int64, refs ...string) {
		var items []store.ListItem
		for _, ref := range refs {
			items = append(items, store.ListItem{Ref: ref})
		}
		_, err := l.st.AddListItems(ctx, id, items)
		must(err)
	}
	check := func(id int64, want ...string) {
		t.Helper()
		rows, err := l.st.ListItems(ctx, id)
		must(err)
		var got []string
		for _, it := range rows {
			got = append(got, it.Ref)
		}
		if !slices.Equal(got, want) {
			t.Fatalf("list %d = %v, want %v", id, got, want)
		}
	}
	add(fav.ID, "on:x", second, "on:y")
	add(mixed, "on:x", second, "on:y", first, "on:z")
	add(moved, second, "on:y")
	add(movedPair, second, "on:y", first, "on:z")
	add(removed, first)
	add(again, second)
	p := store.PlaylistProgress{TrackID: two.ID, TrackPath: two.ListPath(), Position: 500, SessionMS: 11, SampleMS: 12}
	must(l.st.SavePlaylistProgress(ctx, "leaf", p))
	for round := range 2 {
		must(os.Remove(filepath.Join(dir, "disc.cue")))
		scan(t, l, 1)
		whole := "lib:disc.wav"
		check(fav.ID, "on:x", whole, "on:y")
		if round == 0 {
			check(mixed, "on:x", whole, "on:y", "on:z")
			for _, id := range []int64{removed, again} {
				ok, err := l.st.RemoveListItem(ctx, id, store.ListItem{Ref: whole})
				must(err)
				if !ok {
					t.Fatal("missing whole")
				}
			}
			add(added, whole)
			add(again, whole)
			for _, id := range []int64{moved, movedPair} {
				items, err := l.st.ListItems(ctx, id)
				must(err)
				slices.Reverse(items)
				_, err = l.st.ReplaceListItems(ctx, id, items)
				must(err)
			}
			add(mixed, "on:new")
		} else {
			check(mixed, "on:x", whole, "on:y", "on:z", "on:new")
		}
		scan(t, l, 1)
		put(t, dir, "disc.cue", []byte(sheet))
		scan(t, l, 2)
		check(fav.ID, "on:x", second, "on:y")
		check(mixed, "on:x", second, "on:y", first, "on:z", "on:new")
		check(moved, "on:y", second)
		check(movedPair, "on:z", "on:y", second, first)
		check(removed)
		check(added, first, second)
		check(again, first, second)
		got, err := l.st.PlaylistProgress(ctx, "leaf")
		must(err)
		if got != p {
			t.Fatalf("progress after round %d = %+v, want %+v", round, got, p)
		}
	}
}

// 首轨是实体单曲时，退回整轨借用的是第二首的编号。恢复时不能给首轨。
func TestCueRestoresNumberAfterPhysicalSingle(t *testing.T) {
	l, dir := newLib(t, map[string][]byte{"disc.wav": wave(3), "disc.cue": []byte(sheet), "01 - 日出.wav": wave(1)})
	scan(t, l, 2)
	original := l.AllTracks()
	if err := os.Remove(filepath.Join(dir, "disc.cue")); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 2)
	put(t, dir, "disc.cue", []byte(sheet))
	scan(t, l, 2)
	for _, song := range original {
		if got, ok := l.Track(song.ID); !ok || got.Path != song.Path || got.Title != song.Title {
			t.Fatalf("track %d %q became %+v", song.ID, song.Title, got)
		}
	}
}

func TestCueRestoresAfterWholeMoved(t *testing.T) {
	ctx := t.Context()
	l, dir := newLib(t, map[string][]byte{"a/disc.wav": wave(3), "a/disc.cue": []byte(sheet)})
	scan(t, l, 2)
	original := l.AllTracks()
	fav, err := l.st.Favorites(ctx)
	if err != nil {
		t.Fatal(err)
	}
	ref := "lib:" + original[1].ListPath()
	if _, err := l.st.AddListItems(ctx, fav.ID, []store.ListItem{{Ref: ref}}); err != nil {
		t.Fatal(err)
	}
	if err := os.Remove(filepath.Join(dir, "a/disc.cue")); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 1)
	if err := os.Rename(filepath.Join(dir, "a"), filepath.Join(dir, "b")); err != nil {
		t.Fatal(err)
	}
	put(t, dir, "b/disc.cue", []byte(sheet))
	scan(t, l, 2)
	for _, song := range original {
		if got, ok := l.Track(song.ID); !ok || got.Path != song.Path || got.Title != song.Title {
			t.Fatalf("track %d %q became %+v", song.ID, song.Title, got)
		}
	}
	items, err := l.st.ListItems(ctx, fav.ID)
	if err != nil || len(items) != 1 || items[0].Ref != ref {
		t.Fatal(items, err)
	}
}

// 先复制整轨、扫描，再删除旧文件。两处整轨都已入库时也要归还原编号。
func TestCueRestoresAfterWholeCopiedThenMoved(t *testing.T) {
	wav := wave(3)
	l, dir := newLib(t, map[string][]byte{"a/disc.wav": wav, "a/disc.cue": []byte(sheet)})
	scan(t, l, 2)
	original := l.AllTracks()
	if err := os.Remove(filepath.Join(dir, "a/disc.cue")); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 1)
	put(t, dir, "b/disc.wav", wav)
	scan(t, l, 2)
	if err := os.Remove(filepath.Join(dir, "a/disc.wav")); err != nil {
		t.Fatal(err)
	}
	put(t, dir, "b/disc.cue", []byte(sheet))
	for range 3 {
		scan(t, l, 2)
		for _, song := range original {
			if got, ok := l.Track(song.ID); !ok || got.Path != song.Path || got.Cue == nil || got.Cue.Local.Path != "b/disc.wav" {
				t.Fatalf("track %d became %+v", song.ID, got)
			}
		}
	}
}

func TestCueRestoresInterleavedAlbums(t *testing.T) {
	ctx := t.Context()
	l, dir := newLib(t, map[string][]byte{
		"a/disc.wav": wave(3), "a/disc.cue": []byte(sheet),
		"b/disc.wav": wave(3), "b/disc.cue": []byte(sheet),
	})
	scan(t, l, 4)
	var a, b [3]string
	for _, r := range l.AllTracks() {
		if r.Cue.Local.Path == "a/disc.wav" {
			a[r.TrackNo] = "lib:" + r.ListPath()
		} else {
			b[r.TrackNo] = "lib:" + r.ListPath()
		}
	}
	for _, tc := range []struct {
		name                 string
		before, remove, want []string
		first                string
	}{
		{"同时恢复", []string{a[1], a[2], b[1], "on:x", b[2]}, nil, []string{a[1], a[2], b[1], "on:x", b[2]}, ""},
		{"先恢复前一张", []string{a[1], b[1], b[2], a[2]}, nil, []string{a[1], b[1], b[2], a[2]}, "a"},
		{"先恢复后一张", []string{a[1], b[1], a[2], b[2]}, nil, []string{a[1], b[1], a[2], b[2]}, "b"},
		{"删掉前面和中间的歌", []string{"on:x", a[1], "on:y", b[1], "on:z", a[2], b[2]}, []string{"on:x", "on:y"}, []string{a[1], b[1], "on:z", a[2], b[2]}, ""},
		{"删掉穿插的整轨", []string{a[1], b[1], "on:y", b[2], a[2], "on:z"}, []string{"lib:b/disc.wav"}, []string{a[1], "on:y", a[2], "on:z"}, ""},
	} {
		t.Run(tc.name, func(t *testing.T) {
			pl, err := l.st.CreateList(ctx, tc.name)
			if err != nil {
				t.Fatal(err)
			}
			var add []store.ListItem
			for _, ref := range tc.before {
				add = append(add, store.ListItem{Ref: ref})
			}
			if _, err := l.st.AddListItems(ctx, pl.ID, add); err != nil {
				t.Fatal(err)
			}
			for _, name := range []string{"a", "b"} {
				if err := os.Remove(filepath.Join(dir, name, "disc.cue")); err != nil {
					t.Fatal(err)
				}
			}
			scan(t, l, 2)
			for _, ref := range tc.remove {
				if ok, err := l.st.RemoveListItem(ctx, pl.ID, store.ListItem{Ref: ref}); err != nil || !ok {
					t.Fatalf("remove %s: %v, %v", ref, ok, err)
				}
			}
			if tc.first != "" {
				put(t, dir, tc.first+"/disc.cue", []byte(sheet))
				scan(t, l, 3)
			}
			for _, name := range []string{"a", "b"} {
				put(t, dir, name+"/disc.cue", []byte(sheet))
			}
			scan(t, l, 4)
			items, err := l.st.ListItems(ctx, pl.ID)
			if err != nil {
				t.Fatal(err)
			}
			var got []string
			for _, it := range items {
				got = append(got, it.Ref)
			}
			if !slices.Equal(got, tc.want) {
				t.Fatalf("got %v, want %v", got, tc.want)
			}
		})
	}
}

func TestCueFirstPregapWithTrackCountChange(t *testing.T) {
	ctx := t.Context()
	const before = "FILE disc.wav WAVE\nTRACK 01 AUDIO\nTITLE 序\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nTITLE 尾\nINDEX 01 00:02:00\n"
	const intro = "FILE disc.wav WAVE\nTRACK 01 AUDIO\nTITLE 序改\nINDEX 00 00:00:00\nINDEX 01 00:00:30\n"
	const tail = "TRACK 02 AUDIO\nTITLE 尾\nINDEX 01 00:02:00\nTRACK 03 AUDIO\nTITLE 加\nINDEX 01 00:03:00\n"
	for _, tc := range []struct {
		name, after string
		follow      bool
	}{
		{"首轨只改前隙", intro + tail, true},
		{"首轨拆成两首", intro + "TRACK 02 AUDIO\nTITLE 间奏\nINDEX 01 00:01:00\nTRACK 03 AUDIO\nTITLE 尾\nINDEX 01 00:02:00\n", false},
		{"已有旧歌占用首轨", "FILE disc.wav WAVE\nTRACK 01 AUDIO\nTITLE 尾\nINDEX 01 00:02:00\n", false},
		{"首轨合并两首", intro, false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			l, dir := newLib(t, map[string][]byte{"disc.wav": wave(4), "disc.cue": []byte(before)})
			first := func() store.TrackRow {
				t.Helper()
				for _, r := range l.AllTracks() {
					if r.TrackNo == 1 {
						return r
					}
				}
				t.Fatal("first track missing")
				return store.TrackRow{}
			}
			scan(t, l, 2)
			old := first()
			fav, err := l.st.Favorites(ctx)
			if err != nil {
				t.Fatal(err)
			}
			pl, err := l.st.CreateList(ctx, "首轨")
			if err != nil {
				t.Fatal(err)
			}
			for _, id := range []int64{fav.ID, pl.ID} {
				if _, err := l.st.AddListItems(ctx, id, []store.ListItem{{Ref: "lib:" + old.ListPath(), Title: old.Title}}); err != nil {
					t.Fatal(err)
				}
			}
			put(t, dir, "disc.cue", []byte(tc.after))
			if err := l.Scan(ctx); err != nil {
				t.Fatal(err)
			}
			got := first()
			want := "lib:" + old.ListPath()
			if tc.follow {
				want = "lib:" + got.ListPath()
			}
			for _, id := range []int64{fav.ID, pl.ID} {
				items, err := l.st.ListItems(ctx, id)
				if err != nil || len(items) != 1 || items[0].Ref != want {
					t.Fatalf("items = %+v, err = %v, want %q", items, err, want)
				}
			}
		})
	}
}

func TestCueWholeAddedDuringGapThenMoved(t *testing.T) {
	ctx := t.Context()
	l, dir := newLib(t, map[string][]byte{"a/disc.wav": wave(3), "a/disc.cue": []byte(sheet)})
	scan(t, l, 2)
	if err := os.Remove(filepath.Join(dir, "a/disc.cue")); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 1)
	pl, err := l.st.CreateList(ctx, "退回期间新加")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := l.st.AddListItems(ctx, pl.ID, []store.ListItem{{Ref: "lib:a/disc.wav"}}); err != nil {
		t.Fatal(err)
	}
	if err := os.Rename(filepath.Join(dir, "a"), filepath.Join(dir, "b")); err != nil {
		t.Fatal(err)
	}
	put(t, dir, "b/disc.cue", []byte(sheet))
	scan(t, l, 2)
	items, err := l.st.ListItems(ctx, pl.ID)
	if err != nil || len(items) != 2 {
		t.Fatalf("items = %+v, err = %v", items, err)
	}
	for _, r := range l.AllTracks() {
		if items[r.TrackNo-1].Ref != "lib:"+r.ListPath() {
			t.Fatalf("items = %+v, missing track %d", items, r.TrackNo)
		}
	}
}

func TestCueCollapseWithoutAlbumDescription(t *testing.T) {
	ctx := t.Context()
	wav := wave(3)
	source, _ := newLib(t, map[string][]byte{"disc.wav": wav, "disc.cue": []byte(sheet)})
	scan(t, source, 2)
	// 只带回曲目，模拟查不到对应专辑描述。
	l, _ := newLib(t, map[string][]byte{"disc.wav": wav})
	if err := l.st.SaveTracks(ctx, 1, source.AllTracks(), nil); err != nil {
		t.Fatal(err)
	}
	if err := l.Load(ctx); err != nil {
		t.Fatal(err)
	}
	scan(t, l, 1)
	if r, ok := l.ByPath("disc.wav"); !ok || r.Cue != nil {
		t.Fatalf("whole = %+v, found = %v", r, ok)
	}
	if albums, err := l.st.CueAlbums(ctx); err != nil || len(albums) != 0 {
		t.Fatalf("unexpected albums = %+v, err = %v", albums, err)
	}
}
