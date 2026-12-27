package library

import (
	"bytes"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"trackferry/internal/feiniu"
	"trackferry/internal/store"
)

// Two songs per page, with a single 32 KiB header window per file. Favorites
// and playlists deliberately omit audioSpec and creation times.
type recoveryNAS struct {
	*Library
	manager       *feiniu.Manager
	list          atomic.Value
	probes        atomic.Int32
	offline       atomic.Bool
	interrupted   atomic.Bool
	writes        atomic.Int32
	lyricRequests atomic.Int32
	heads         map[string][]byte // by GUID, instead of the common one
}

func flacHead(title string, ms uint64, tags ...string) []byte {
	head := flac(title, "山雀", 0)
	binary.BigEndian.PutUint64(head[18:], 44100<<44|1<<41|15<<36|44100*ms/1000)
	for _, tag := range tags {
		head[45] += byte(4 + len(tag))
		head[51]++
		head = append(binary.LittleEndian.AppendUint32(head, uint32(len(tag))), tag...)
	}
	return head
}

func newRecoveryNAS(t *testing.T, head []byte) *recoveryNAS {
	t.Helper()
	lib, _ := newLib(t, nil)
	f := &recoveryNAS{Library: lib}
	nas := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet && !strings.HasSuffix(r.URL.Path, "/shared-library/scan-all") {
			f.writes.Add(1)
		}
		songs := f.list.Load().([]feiniu.Song)
		reply := func(page []feiniu.Song) {
			json.NewEncoder(w).Encode(map[string]any{"code": 0, "data": map[string]any{"list": page, "total": len(songs)}})
		}
		switch strings.TrimPrefix(r.URL.Path, "/music/api/v1") {
		case "/track/list":
			page, _ := strconv.Atoi(r.URL.Query().Get("page"))
			if page > 1 && f.interrupted.Load() {
				http.Error(w, "interrupted", 503)
				return
			}
			i := min(len(songs), (page-1)*2)
			reply(songs[i:min(i+2, len(songs))])
		case "/favorite-track/list", "/track/playlist-detail/list":
			var partial []feiniu.Song
			for _, s := range songs {
				partial = append(partial, feiniu.Song{GUID: s.GUID, Cue: s.Cue, Title: s.Title})
			}
			reply(partial)
		case "/lyric/list":
			f.lyricRequests.Add(1)
			json.NewEncoder(w).Encode(map[string]any{"code": 0, "data": map[string]any{"list": []map[string]string{{"guid": "l1", "content": "[00:01.00]松林深处起清风"}}, "preferred": "l1"}})
		case "/track/stream":
			if r.Header.Get("Range") == "" {
				w.Write([]byte("whole"))
				return
			}
			f.probes.Add(1)
			if f.offline.Load() {
				http.Error(w, "offline", 503)
				return
			}
			if r.Header.Get("Range") != "bytes=0-32767" {
				t.Errorf("unexpected range %s", r.Header.Get("Range"))
				return
			}
			for _, s := range songs {
				if s.GUID == r.URL.Query().Get("guid") {
					w.Header().Set("Content-Range", fmt.Sprintf("bytes 0-32767/%d", s.Audio.Size))
					w.WriteHeader(206)
					data := make([]byte, 32768)
					copy(data, head)
					if own := f.heads[s.GUID]; own != nil {
						copy(data, own)
					}
					w.Write(data)
					return
				}
			}
			http.NotFound(w, r)
		default:
			http.NotFound(w, r)
		}
	}))
	t.Cleanup(nas.Close)
	session := filepath.Join(t.TempDir(), "session.json")
	data, _ := json.Marshal(feiniu.Session{Base: nas.URL, Token: "fake"})
	if err := os.WriteFile(session, data, 0600); err != nil {
		t.Fatal(err)
	}
	m, err := feiniu.NewManager(session)
	if err != nil {
		t.Fatal(err)
	}
	lib.Servers = []Server{Feiniu{m}}
	lib.CueCache = &fakeCueCache{}
	m.IndexedCue, m.IndexedSingle = lib.IsCue, lib.IsFeiniuSingle
	f.manager = m
	return f
}

func (f *recoveryNAS) sync(t *testing.T, songs []feiniu.Song) {
	t.Helper()
	f.list.Store(slices.Clone(songs))
	if err := f.Scan(t.Context()); err != nil {
		t.Fatal(err)
	}
}

func TestFeiniuCueDurationBounds(t *testing.T) {
	for _, tc := range []struct {
		name    string
		seconds int
		lengths []int
		last    string
		single  bool
	}{
		{"intro", 265, []int{45000, 200000, 240000, 240000, 0}, "", true},
		{"long last single", 420, []int{190000, 200000, 240000, 0}, "潮声", true},
		{"long unknown", 420, []int{190000, 200000, 240000, 0}, "", false},
		{"two with missing end", 265, []int{300000, 0}, "", true},
		{"short pair", 497, []int{231000, 268000}, "", false},
		{"short album", 2393, slices.Repeat([]int{240000}, 10), "", false},
		{"pair rounded", 499, []int{232000, 268000}, "", false},
		{"short tail", 500, []int{231000, 268000, 1000}, "", false},
		{"pregap", 500, []int{231000, 268574}, "", false},
		{"short long pair", 801, []int{800000, 13000}, "", false},
		{"short unknown end", 898, []int{800000, 100000, 0}, "", false},
		{"short by five", 1095, []int{900000, 200000, 0}, "", false},
		{"long album rounded", 4990, slices.Repeat([]int{232000, 268000}, 10), "", false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			songs := cueListing(1, "霜桥/潮声.flac", make([]int, len(tc.lengths))...)
			for i, n := range tc.lengths {
				songs[i].Duration = float64(n)
			}
			want := feiniuFilePath("test", songs[0].Audio.Path)
			if tc.last != "" {
				last := &songs[len(songs)-1]
				last.Title, want = tc.last, "fn:"+last.GUID
			}
			f := newRecoveryNAS(t, flac("潮声", "山雀", tc.seconds))
			f.sync(t, songs)
			if tc.single {
				row, ok := f.ByPath(want)
				if !ok || row.Cue != nil || row.DurationMS != int64(tc.seconds*1000) || f.Size() != 1 || f.Status().Last.CuePending != 0 {
					t.Fatal(row, f.Status().Last)
				}
				return
			}
			pending := len(songs)
			if tc.lengths[len(tc.lengths)-1] == 0 {
				pending--
			}
			resp, err := f.manager.Open(t.Context(), "g1", "")
			if resp != nil {
				resp.Body.Close()
			}
			if f.Status().Last.CuePending != pending || f.OriginalOnly("fn:g1") || !errors.Is(err, feiniu.ErrCue) {
				t.Fatal(f.Status().Last, err)
			}
		})
	}
}

func recoveryWAV(dataChunkBytes int64, payload []byte) []byte {
	b := make([]byte, 44+len(payload))
	copy(b[0:4], "RIFF")
	binary.LittleEndian.PutUint32(b[4:8], uint32(36+dataChunkBytes))
	copy(b[8:16], "WAVEfmt ")
	binary.LittleEndian.PutUint32(b[16:20], 16)
	binary.LittleEndian.PutUint16(b[20:22], 1)      // PCM
	binary.LittleEndian.PutUint16(b[22:24], 2)      // stereo
	binary.LittleEndian.PutUint32(b[24:28], 44100)  // rate
	binary.LittleEndian.PutUint32(b[28:32], 176400) // byte rate
	binary.LittleEndian.PutUint16(b[32:34], 4)      // align
	binary.LittleEndian.PutUint16(b[34:36], 16)     // bits
	copy(b[36:40], "data")
	binary.LittleEndian.PutUint32(b[40:44], uint32(dataChunkBytes))
	copy(b[44:], payload)
	return b
}

func recoveryM4A(secs uint32) []byte {
	var b bytes.Buffer
	// ftyp (16 bytes)
	binary.Write(&b, binary.BigEndian, uint32(16))
	b.WriteString("ftypM4A \x00\x00\x00\x00")
	// moov (8 + 28) -> mvhd v0 (28 bytes: 8 hdr + 20 body)
	binary.Write(&b, binary.BigEndian, uint32(36))
	b.WriteString("moov")
	binary.Write(&b, binary.BigEndian, uint32(28))
	b.WriteString("mvhd")
	mvhd := make([]byte, 20)
	binary.BigEndian.PutUint32(mvhd[12:16], 1000)      // timescale
	binary.BigEndian.PutUint32(mvhd[16:20], secs*1000) // duration
	b.Write(mvhd)
	return b.Bytes()
}

func TestFeiniuCueWAVGuard(t *testing.T) {
	const size = 260 * 176400
	for _, tc := range []struct {
		name   string
		format uint16
		length int64
		data   []byte
		allow  bool
	}{
		{"truncated", 1, 600 * 176400, nil, false},
		{"encoded", 6, size, nil, false},
		{"DTS-CD", 1, size, []byte{0x7f, 0xfe, 0x80, 0x01}, false},
		{"PCM", 1, size, nil, true},
	} {
		t.Run(tc.name, func(t *testing.T) {
			head := recoveryWAV(tc.length, tc.data)
			binary.LittleEndian.PutUint16(head[20:], tc.format)
			songs := cueListing(1, "霜桥/潮声.wav", 0, 231000, 499000)
			for i := range songs {
				songs[i].Audio.Size, songs[i].Audio.Codec = 44+size, "pcm_s16le"
			}
			f := newRecoveryNAS(t, head)
			f.sync(t, songs)
			resp, err := f.manager.Open(t.Context(), "g1", "")
			if resp != nil {
				resp.Body.Close()
			}
			if f.probes.Load() != 1 || f.OriginalOnly(feiniuFilePath("test", songs[0].Audio.Path)) != tc.allow || tc.allow && err != nil || !tc.allow && !errors.Is(err, feiniu.ErrCue) {
				t.Fatal(tc.name, f.probes.Load(), err)
			}
		})
	}
}

func TestFeiniuRecoveredMetadata(t *testing.T) {
	for _, codec := range []string{"alac", "aac"} {
		t.Run(codec, func(t *testing.T) {
			songs := cueListing(1, "霜桥/潮声.m4a", 0, 231000, 499000)
			for i := range songs {
				songs[i].Audio.Codec, songs[i].Audio.SampleRate, songs[i].Audio.Bits = codec, 44100, 16
			}
			f := newRecoveryNAS(t, recoveryM4A(260))
			f.sync(t, songs)
			got, ok := f.ByPath(feiniuFilePath("test", songs[0].Audio.Path))
			if !ok || got.Cue != nil || codec == "alac" && got.Format != "alac" || got.DurationMS != 260000 || got.SampleRate != 44100 || got.Bits != 16 {
				t.Fatal(got)
			}
		})
	}
	songs := cueListing(1, "霜桥/潮声.flac", 0, 231000, 499000)
	for i := range songs {
		if err := json.Unmarshal([]byte(`{"guid":"old","name":"旧专辑"}`), &songs[i].Album); err != nil {
			t.Fatal(err)
		}
	}
	f := newRecoveryNAS(t, flac("", "", 263))
	f.sync(t, songs)
	got, ok := f.ByPath(feiniuFilePath("test", songs[0].Audio.Path))
	if !ok || got.Album != "" || got.AlbumID != "" {
		t.Fatal(got)
	}
	if albums, _ := f.Groups(); len(albums) != 0 {
		t.Fatal(albums)
	}
}

func TestFeiniuPartialListsKeepHeader(t *testing.T) {
	ctx := t.Context()
	f := newRecoveryNAS(t, flac("潮声", "山雀", 260))
	f.sync(t, cueListing(1, "霜桥/潮声.flac", 0, 231000, 499000))
	if _, err := f.manager.Favorites(ctx); err != nil {
		t.Fatal(err)
	}
	if _, err := f.manager.PlaylistSongs(ctx, "set"); err != nil {
		t.Fatal(err)
	}
	resp, err := f.manager.Open(ctx, "g1", "")
	if err != nil {
		t.Error(err)
	} else {
		resp.Body.Close()
	}
	if albums, err := f.st.CueAlbums(ctx); err != nil || len(albums) != 0 {
		t.Error(albums, err)
	}
}

func TestFeiniuWAVBeforeStrictHeaderCheck(t *testing.T) {
	ctx := t.Context()
	const size = 260 * 176400
	f := newRecoveryNAS(t, recoveryWAV(size, []byte{0x7f, 0xfe, 0x80, 0x01}))
	songs := cueListing(1, "霜桥/潮声.wav", 0, 231000, 499000)
	for i := range songs {
		songs[i].Audio.Size, songs[i].Audio.Codec = 44+size, "pcm_s16le"
	}
	f.list.Store(songs)
	// A cached duration from the permissive tag reader cannot prove this is PCM.
	row := store.TrackRow{Path: "fn:g1", GUID: "g1", Title: "潮声", Format: "wav", FilePath: songs[0].Audio.Path, DurationMS: 260000}
	old := store.FeiniuCueFile{Key: songs[0].CueFileKey(), Single: row.GUID, Tracks: []store.FeiniuCueTrack{{GUID: "g2"}, {GUID: "g3"}}}
	old.Meta.Duration = 260 * time.Second
	if err := f.st.SaveFeiniuCues(ctx, 1, f.CueCache.Scope(), store.FeiniuCueChanges{Files: map[string]store.FeiniuCueFile{row.FilePath: old}}, []store.TrackRow{row}, nil); err != nil {
		t.Fatal(err)
	}
	if err := f.Load(ctx); err != nil {
		t.Fatal(err)
	}
	check := func() {
		t.Helper()
		for _, s := range songs {
			resp, err := f.manager.Open(ctx, s.GUID, "")
			if resp != nil {
				resp.Body.Close()
			}
			if !errors.Is(err, feiniu.ErrCue) || f.OriginalOnly("fn:"+s.GUID) {
				t.Error("unsafe cached WAV", s.GUID, err)
			}
		}
	}
	check()
	f.sync(t, songs)
	check()
	if f.probes.Load() != 1 {
		t.Fatal(f.probes.Load())
	}
}
