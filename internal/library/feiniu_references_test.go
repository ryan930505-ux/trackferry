package library

import (
	"encoding/json"
	"errors"
	"fmt"
	"slices"
	"strings"
	"testing"
	"time"

	"trackferry/internal/feiniu"
	"trackferry/internal/store"
)

func TestFeiniuUncertainPageKeepsSingle(t *testing.T) {
	f := newRecoveryNAS(t, flac("潮声", "山雀", 267))
	pad := song(40, "小径", "雨燕", "霜桥/小径.flac")
	songs := append([]feiniu.Song{pad}, cueListing(1, "霜桥/潮声.flac", 0, 231000, 499000, 818000)...)
	f.sync(t, songs)
	got, _ := f.ByPath(feiniuFilePath("test", "霜桥/潮声.flac"))
	pl, _ := f.st.CreateList(t.Context(), "长途")
	if _, err := f.st.AddListItems(t.Context(), pl.ID, []store.ListItem{{Ref: "lib:" + got.Path}}); err != nil {
		t.Fatal(err)
	}
	for _, page := range [][]feiniu.Song{{pad, pad, songs[2], songs[3], songs[4]}, {pad, songs[1], pad, songs[3], songs[4]}, {pad, pad}, {pad, pad}, songs} {
		f.sync(t, page)
		if row, ok := f.Track(got.ID); !ok || row.Path != got.Path || !f.OriginalOnly(got.Path) || f.Status().Last.CuePending != 0 {
			t.Fatal(row, f.Status().Last)
		}
		if items, err := f.st.ListItems(t.Context(), pl.ID); err != nil || len(items) != 1 || items[0].Ref != "lib:"+got.Path {
			t.Fatal(items, err)
		}
	}
}

func TestFeiniuSingleSwitchAndRemoval(t *testing.T) {
	ctx := t.Context()
	f := newRecoveryNAS(t, flac("潮声", "山雀", 267))
	songs := cueListing(1, "霜桥/潮声.flac", 0, 231000, 499000, 818000)
	f.sync(t, songs)
	before, _ := f.ByPath(feiniuFilePath("test", "霜桥/潮声.flac"))
	pl, _ := f.st.CreateList(ctx, "长途")
	if _, err := f.st.AddListItems(ctx, pl.ID, []store.ListItem{{Ref: "lib:" + before.Path, Title: before.Title}, {Ref: "lib:fn:g2"}}); err != nil {
		t.Fatal(err)
	}
	if err := f.st.SavePlaylistProgress(ctx, "long", store.PlaylistProgress{TrackID: before.ID, Position: 42000}); err != nil {
		t.Fatal(err)
	}
	alarm := setCueAlarm(t, f, before)
	// g2 is a cut without a certain song. Lending its GUID to the file must not
	// turn the entry into this song.
	check := func(guid string, original bool) {
		t.Helper()
		got, ok := f.Track(before.ID)
		if !ok || got.AudioGUID() != guid || f.OriginalOnly(got.Path) != original {
			t.Fatal(got, guid)
		}
		items, err := f.st.ListItems(ctx, pl.ID)
		if err != nil || len(items) != 2 || items[0].Ref != "lib:"+got.Path || items[0].Title != got.Title {
			t.Fatal(items, err)
		}
		if ref, _ := f.FeiniuListRef(strings.TrimPrefix(items[1].Ref, "lib:")); ref == got.Path {
			t.Fatal(items)
		}
		if p, err := f.st.PlaylistProgress(ctx, "long"); err != nil || p.TrackID != got.ID || p.Position != 42000 {
			t.Fatal(p, err)
		}
		checkCueAlarm(t, f, alarm, got)
	}
	f.sync(t, songs[1:])
	check("g2", true)
	f.sync(t, songs)
	check("g1", true)
	normal := song(50, "潮声", "山雀", songs[0].Audio.Path)
	normal.Duration = 267000
	f.sync(t, []feiniu.Song{normal, normal})
	check("g1", true)
	f.sync(t, []feiniu.Song{normal})
	check("g50", false)
}

func setCueAlarm(t *testing.T, f *recoveryNAS, row store.TrackRow) int64 {
	t.Helper()
	ref, _ := json.Marshal(map[string]any{"track_id": row.ID, "title": row.Title})
	a, err := f.st.CreateAlarm(t.Context(), store.Alarm{SourceKind: "track", SourceRef: string(ref), SourceLabel: row.Title}, time.Now())
	if err != nil {
		t.Fatal(err)
	}
	return a.ID
}

func checkCueAlarm(t *testing.T, f *recoveryNAS, id int64, row store.TrackRow) {
	t.Helper()
	a, err := f.st.Alarm(t.Context(), id)
	if err != nil {
		t.Fatal(err)
	}
	var ref struct {
		ID int64 `json:"track_id"`
	}
	if json.Unmarshal([]byte(a.SourceRef), &ref) != nil || ref.ID != row.ID || !strings.Contains(a.SourceLabel, row.Title) {
		t.Fatal(a, row)
	}
}

func TestFeiniuThirdTrackRecovery(t *testing.T) {
	for _, mode := range []string{"title", "track number", "unknown number"} {
		for _, upgrade := range []bool{false, true} {
			t.Run(fmt.Sprintf("%s/upgrade=%t", mode, upgrade), func(t *testing.T) {
				ctx := t.Context()
				group := cueListing(1, "霜桥/潮声.flac", 426, 209000, 420000, 683195, 916000, 1188000, 1420000, 1690000, 1939000, 2162000)
				var singles []feiniu.Song
				for i, name := range []string{"小径", "白桦", "潮声", "钟楼", "远树", "竹影", "流沙", "孤岛", "山风", "归帆"} {
					group[i].Title = name
					group[i].Created = int64(i + 1)
					if mode != "title" {
						group[i].Title = "���"
					}
					if i == 2 {
						continue
					}
					s := song(41+i, name, "山雀", "霜桥/"+name+".flac")
					s.TrackNo = i + 1
					s.Duration = group[i].Duration
					if i == 9 {
						s.Duration = 188000
					}
					singles = append(singles, s)
				}
				songs := slices.Concat(group, singles)
				head := flacHead("潮声", 263200)
				if mode == "track number" {
					head = flacHead("潮声", 263200, "TRACKNUMBER=3")
				}
				f := newRecoveryNAS(t, head)
				var alarm int64
				var lists []int64
				if upgrade {
					// 1.32 indexed the first virtual track under its own name, alongside all nine files.
					f.offline.Store(true)
					f.sync(t, songs)
					if err := f.verifyCues(ctx, <-f.cueJobs); err != nil {
						t.Fatal(err)
					}
					old, ok := f.ByPath("fn:g1")
					if !ok || old.Cue == nil {
						t.Fatal(old)
					}
					alarm = setCueAlarm(t, f, old)
					pl, _ := f.st.CreateList(ctx, "长途")
					fav, _ := f.st.Favorites(ctx)
					lists = []int64{pl.ID, fav.ID}
					for _, id := range lists {
						if _, err := f.st.AddListItems(ctx, id, []store.ListItem{{Ref: "lib:fn:g1", Title: old.Title}, {Ref: "lib:fn:g3", Title: group[2].Title}}); err != nil {
							t.Fatal(err)
						}
					}
					f.offline.Store(false)
				}
				var before int64
				var probes int32
				for pass := range 3 {
					f.sync(t, songs)
					got, ok := f.ByPath("fn:g3")
					if !ok || got.Cue != nil || got.Title != "潮声" || got.DurationMS != 263200 || !f.OriginalOnly(got.Path) || f.Size() != 10 {
						t.Fatal(got, f.Status().Last)
					}
					if pass > 0 && (got.ID != before || f.Status().Last.Added != 0 || f.Status().Last.Removed != 0) {
						t.Fatal(got, f.Status().Last)
					}
					before = got.ID
					if pass > 0 && f.probes.Load() != probes {
						t.Fatal("repeated header request")
					}
					probes = f.probes.Load()
					first, _ := f.ByPath("fn:g41")
					for _, p := range []struct{ guid, want string }{{"g1", first.Path}, {"g3", got.Path}} {
						if ref, ok := f.FeiniuListRef("fn:" + p.guid); !ok || ref != p.want {
							t.Fatal(p, ref)
						}
					}
					if _, err := f.manager.Open(ctx, "g1", ""); !errors.Is(err, feiniu.ErrCue) {
						t.Fatal(err)
					}
					resp, err := f.manager.Open(ctx, "g3", "")
					if err != nil {
						t.Fatal(err)
					}
					resp.Body.Close()
					if upgrade {
						checkCueAlarm(t, f, alarm, first)
					}
					for _, id := range lists {
						items, err := f.st.ListItems(ctx, id)
						if err != nil || len(items) != 2 || items[0].Ref != "lib:fn:g41" || items[0].Title != first.Title || items[1].Ref != "lib:fn:g3" || items[1].Title != got.Title {
							t.Fatal(items, err)
						}
					}
				}
			})
		}
	}
}

func TestFeiniuSecondTrackAndAmbiguousFirst(t *testing.T) {
	songs := cueListing(1, "霜桥/潮声.flac", 0, 231000, 499000, 818000)
	songs[0].Title, songs[1].Title = "小径", "潮 声"
	real := song(40, "小径", "雨燕", "霜桥/小径.flac")
	real.Duration = 231000
	other := real
	other.GUID, other.Audio.Path = "g41", "霜桥/另版.flac"
	f := newRecoveryNAS(t, flac("潮声", "山雀", 268))
	for _, tc := range []struct {
		rows  []feiniu.Song
		first string
	}{
		{songs, ""}, {slices.Concat(songs, []feiniu.Song{real}), "fn:g40"}, {slices.Concat(songs, []feiniu.Song{real, other}), ""},
	} {
		f.sync(t, tc.rows)
		if ref, ok := resolvedCut(t, f.Library, "fn:g1"); !ok || ref != tc.first {
			t.Fatal(ref, ok)
		}
		if ref, ok := f.FeiniuListRef("fn:g2"); !ok || ref != "fn:g2" || !f.OriginalOnly(ref) {
			t.Fatal(ref, ok)
		}
	}
}

func TestFeiniuRecoveredSingleRejoinsAlbum(t *testing.T) {
	songs := cueListing(1, "霜桥/潮声.flac", 0, 231000, 499000)
	songs = append(songs, song(40, "小径", "山雀", "霜桥/小径.flac"))
	for i := range songs {
		id := "old"
		if !songs[i].Cue {
			id = "real"
		}
		raw, _ := json.Marshal(map[string]string{"guid": id, "name": "霜桥"})
		if err := json.Unmarshal(raw, &songs[i].Album); err != nil {
			t.Fatal(err)
		}
	}
	f := newRecoveryNAS(t, flacHead("潮声", 260000, "ALBUM=霜桥"))
	f.sync(t, songs)
	if _, tracks := f.AlbumTracks("real"); len(tracks) != 2 {
		t.Fatal(tracks)
	}
}
