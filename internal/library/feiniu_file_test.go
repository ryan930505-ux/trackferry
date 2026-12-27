package library

import (
	"bytes"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"sync/atomic"
	"testing"

	"trackferry/internal/feiniu"
)

func cueListing(base int, file string, starts ...int) []feiniu.Song {
	var songs []feiniu.Song
	for i, start := range starts {
		s := song(base+i, fmt.Sprintf("云舟%d", base+i), "虚构乐队", file)
		s.Cue, s.TrackNo = true, i+1
		s.Audio.Size, s.Audio.SampleRate, s.Audio.Codec = 28<<20, 44100, "flac"
		if i+1 < len(starts) {
			s.Duration = float64(starts[i+1] - start)
		}
		songs = append(songs, s)
	}
	return songs
}

func TestFeiniuSinglesAndAlbums(t *testing.T) {
	ctx := t.Context()
	l, dir := newLib(t, nil)
	a := cueListing(1, "唱片/灯塔.flac", 0, 231000, 499000, 818000, 1082000, 1297000, 1514000, 1766000, 1958000, 2225000)
	b := cueListing(11, "别册/03. 溪谷 - 夜渡.flac", 426, 231000, 499000, 818000)
	pair := cueListing(21, "双曲/同路.flac", 0, 231000)
	pair[1].Duration = 268000
	short := cueListing(31, "短碟/白帆.flac", 0, 231000, 499000, 818000, 1082000)
	single := song(41, a[1].Title, "岸边", "唱片/真单曲.flac")
	single.Duration = a[1].Duration + 2000
	duplicate := song(42, a[2].Title, "重名", "唱片/甲.flac")
	duplicate.Duration = a[2].Duration
	other := duplicate
	other.GUID, other.Audio.Path = "g43", "唱片/乙.flac"
	outside := song(44, a[3].Title, "别处", "别处/真单曲.flac")
	outside.Duration = a[3].Duration
	far := song(45, a[4].Title, "旧版", "唱片/旧版.flac")
	far.Duration = a[4].Duration + 2001
	songs := slices.Concat(a, b, pair, short, []feiniu.Song{single, duplicate, other, outside, far})
	slices.Reverse(songs)
	headers := map[string][]byte{"g1": flac("灯塔", "河狸", 267), "g11": flac("", "", 263), "g21": flac("双曲", "松果", 499), "g31": flac("短碟", "松果", 522)}
	binary.BigEndian.PutUint64(headers["g1"][18:], 44100<<44|1<<41|15<<36|uint64(44100*2676/10))
	// Add one album tag to the synthetic Vorbis comment block.
	h := headers["g1"]
	album := "ALBUM=雾港"
	h[45] += byte(4 + len(album))
	h[51] = 3
	headers["g1"] = append(binary.LittleEndian.AppendUint32(h, uint32(len(album))), album...)
	var probes, originals atomic.Int32
	var fail atomic.Bool
	fail.Store(true)
	nas := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		reply := func(v any) { json.NewEncoder(w).Encode(map[string]any{"code": 0, "data": v}) }
		switch strings.TrimPrefix(r.URL.Path, "/music/api/v1") {
		case "/track/list":
			page, _ := strconv.Atoi(r.URL.Query().Get("page"))
			n := min(len(songs), (page-1)*3)
			reply(map[string]any{"list": songs[n:min(n+3, len(songs))], "total": len(songs)})
		case "/favorite-track/list", "/track/playlist-detail/list":
			reply(map[string]any{"list": songs, "total": len(songs)})
		case "/lyric/list":
			reply(map[string]any{"list": []any{}})
		case "/track/stream":
			guid := r.URL.Query().Get("guid")
			if r.Header.Get("Range") == "bytes=0-32767" {
				probes.Add(1)
				if fail.Load() {
					if guid == "g1" {
						http.Error(w, "unavailable", 503)
						return
					}
					w.Write([]byte("bad header"))
					return
				}
				head := headers[guid]
				if len(head) == 0 {
					t.Errorf("unexpected probe for %s", guid)
					return
				}
				w.Header().Set("Content-Range", fmt.Sprintf("bytes 0-32767/%d", 28<<20))
				w.WriteHeader(206)
				w.Write(append(bytes.Clone(head), make([]byte, 32768-len(head))...))
				return
			}
			if guid != "g1" && guid != "replacement" {
				originals.Add(1)
			}
			w.Write([]byte("original single"))
		default:
			t.Errorf("unexpected call %s", r.URL.Path)
			http.NotFound(w, r)
		}
	}))
	defer nas.Close()
	session := filepath.Join(t.TempDir(), "session.json")
	data, _ := json.Marshal(feiniu.Session{Base: nas.URL, Token: "fake"})
	if err := os.WriteFile(session, data, 0600); err != nil {
		t.Fatal(err)
	}
	cache := &fakeCueCache{failures: map[string]error{"g2": feiniu.ErrCueLength, "g3": feiniu.ErrCueStart, "g33": feiniu.ErrCueLength, "g34": feiniu.ErrCueStart}}
	attach := func(lib *Library) *feiniu.Manager {
		m, err := feiniu.NewManager(session)
		if err != nil {
			t.Fatal(err)
		}
		lib.Servers = []Server{Feiniu{m}}
		lib.CueCache = cache
		m.IndexedCue, m.IndexedSingle = lib.IsCue, lib.IsFeiniuSingle
		return m
	}
	attach(l)
	scanAll := func() {
		t.Helper()
		if err := l.Scan(ctx); err != nil {
			t.Fatal(err)
		}
		if l.Status().Last.CuePending > 0 {
			if err := l.verifyCues(ctx, <-l.cueJobs); err != nil {
				t.Fatal(err)
			}
		}
	}
	// An unreadable header leaves the old per-track behaviour in place.
	scanAll()
	wrong, ok := l.ByPath("fn:g1")
	if !ok || wrong.Cue == nil || probes.Load() != 4 {
		t.Fatal(wrong, probes.Load())
	}
	old, _ := l.st.CueRejections(ctx)
	if len(old) != 4 {
		t.Fatal(old)
	}
	fail.Store(false)
	scanAll()
	// No cut is this file, so the song that streams by g1 is not the first cut.
	got, ok := l.ByPath(feiniuFilePath("test", a[0].Audio.Path))
	if !ok || got.Cue != nil || got.ID == wrong.ID || got.Title != "灯塔" || got.Artist != "河狸" || got.Album != "雾港" || got.DurationMS != 267600 || got.Size != 28<<20 || got.SampleRate != 44100 || got.Bits != 16 || got.Format != "flac" || got.Cover != "cg1" {
		t.Fatal(got)
	}
	if t2, ok := l.ByPath(feiniuFilePath("test", b[0].Audio.Path)); !ok || t2.Title != "夜渡" || t2.Artist != "溪谷" || t2.DurationMS != 263000 || t2.Tagged {
		t.Fatal(t2)
	}
	if stale, err := l.st.CueRejections(ctx); err != nil || len(stale) != 2 {
		t.Fatal(err, stale)
	}
	rep := l.Status().Last
	if rep.Skipped != 3 || rep.SkippedBy[cueNoDuration] != 1 || rep.SkippedBy[cueBadLength] != 1 || rep.SkippedBy[cueBadStart] != 1 || l.Size() != 11 {
		t.Fatal(rep, l.Size())
	}
	for _, id := range []string{"g21", "g22", "g31", "g32"} {
		if !l.IsCue(id) {
			t.Fatal("lost real track", id)
		}
	}
	for id, want := range map[string]string{"g1": "", "g2": "fn:g41", "g3": "", "g4": "", "g5": "", "g10": ""} {
		if p, found := resolvedCut(t, l, "fn:"+id); !found || p != want {
			t.Fatal(id, p, found)
		}
	}
	l = New(dir, l.st, l.log)
	m := attach(l)
	if err := l.Load(ctx); err != nil {
		t.Fatal(err)
	}
	play := func() {
		t.Helper()
		for _, g := range []string{"g21", "g31", "g2"} {
			if _, err := m.Open(ctx, g, ""); !errors.Is(err, feiniu.ErrCue) {
				t.Fatal(g, err)
			}
			if _, err := m.Lyrics(ctx, g); err != nil {
				t.Fatal(err)
			}
		}
		resp, err := m.Open(ctx, "g1", "")
		if err != nil {
			t.Fatal(err)
		}
		data, err := io.ReadAll(resp.Body)
		resp.Body.Close()
		if err != nil || string(data) != "original single" {
			t.Fatal(err, string(data))
		}
		if _, err := m.MP3(ctx, "g1", 320, 44100, io.Discard); !errors.Is(err, feiniu.ErrCue) {
			t.Fatal(err)
		}
	}
	play()
	if _, err := m.Favorites(ctx); err != nil {
		t.Fatal(err)
	}
	if _, err := m.PlaylistSongs(ctx, "set"); err != nil {
		t.Fatal(err)
	}
	play()
	scanAll()
	if probes.Load() != 8 || l.Status().Last.Added != 0 || originals.Load() != 0 {
		t.Fatal(probes.Load(), originals.Load(), l.Status().Last)
	}
	for i := range songs {
		if songs[i].GUID == "g1" {
			songs[i].GUID = "replacement"
		}
	}
	scanAll()
	if row, ok := l.Track(got.ID); !ok || row.StreamGUID != "replacement" || row.GUID != "" || l.Size() != 11 {
		t.Fatal(row, l.Size())
	}
	// A normal rescan and a replacement album must both displace the exception.
	normal := song(50, "灯塔", "河狸", a[0].Audio.Path)
	normal.Duration = 267600
	songs = []feiniu.Song{normal}
	scanAll()
	if row, ok := l.ByPath("fn:g50"); !ok || row.Cue != nil || l.Size() != 1 || l.OriginalOnly(row.Path) {
		t.Fatal(row, l.Size())
	}
	songs = a
	scanAll()
	if !l.OriginalOnly(got.Path) {
		t.Fatal("single not restored")
	}
	headers["g1"] = flac("唱片", "河狸", 2400)
	for i := range songs {
		songs[i].Created = 123
	}
	if err := l.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	if _, err := m.Open(ctx, "g1", ""); !errors.Is(err, feiniu.ErrCue) {
		t.Fatal(err)
	}
	if _, ok := l.ByPath(got.Path); ok {
		t.Fatal("unverified original still indexed")
	}
	if err := l.verifyCues(ctx, <-l.cueJobs); err != nil || !l.IsCue("g1") || l.Size() != 7 {
		t.Fatal(err, l.Size())
	}
}
