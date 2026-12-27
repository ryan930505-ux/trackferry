package api

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"trackferry/internal/audio"
	"trackferry/internal/feiniu"
	"trackferry/internal/library"
	"trackferry/internal/media/flac"
	"trackferry/internal/store"
	"trackferry/internal/stream"
	"trackferry/internal/takeover"
)

func TestFeiniuCuePlayback(t *testing.T) { testFeiniuVerifiedPlayback(t, false) }
func TestFeiniuDTSPlayback(t *testing.T) { testFeiniuVerifiedPlayback(t, true) }

func testFeiniuVerifiedPlayback(t *testing.T, dts bool) {
	// The original would serve an entire album. No playback path may ask for it.
	var originals, starts atomic.Int32
	var broken, changed atomic.Bool
	frame := make([]byte, 960)
	copy(frame, []byte{0xff, 0xfb, 0xe4, 0x64})
	audio := bytes.Repeat(frame, 80)
	segment := binary.BigEndian.AppendUint32(nil, uint32(8+len(audio)))
	segment = append(append(segment, "mdat"...), audio...)
	nas := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		reply := func(data any) {
			w.Header().Set("Content-Type", "application/json")
			json.NewEncoder(w).Encode(map[string]any{"code": 0, "data": data})
		}
		switch strings.TrimPrefix(r.URL.Path, "/music/api/v1") {
		case "/track/list":
			song := feiniu.Song{GUID: "cue", Cue: true, Title: "第十首", TrackNo: 10, Duration: 2880}
			song.Audio.Path, song.Audio.Size, song.Audio.SampleRate, song.Audio.Bits = "disc.flac", 500000000, 48000, 24
			if dts {
				song.Title, song.Cue = "远山飞鸟", false
				song.Audio.Path, song.Audio.Codec = "音轨.wav", "DTS"
			}
			reply(map[string]any{"list": []feiniu.Song{song}, "total": 1})
		case "/track/transcode":
			starts.Add(1)
			if broken.Load() {
				reply(map[string]any{"status": "error", "errno": 8192})
				return
			}
			reply(map[string]any{"status": "success", "url": "/music/api/v1/track/hls/cue/index.m3u8"})
		case "/track/hls/cue/index.m3u8":
			fmt.Fprint(w, "#EXTM3U\n#EXTINF:1.92,\n1.m4s\n#EXTINF:0.96,\n2.m4s\n#EXT-X-ENDLIST\n")
		case "/track/hls/cue/1.m4s":
			if changed.Load() {
				other := bytes.Clone(segment)
				other[len(other)-1]++ // different encoding, same frame count, size and bitrate
				w.Write(other)
				return
			}
			w.Write(segment)
		case "/track/hls/cue/2.m4s":
			http.NotFound(w, r)
		case "/track/transcode/quit", "/track/transcode/heartbeat":
			reply(nil)
		case "/lyric/list":
			reply(map[string]any{"list": []map[string]string{{"content": "本首歌词"}}})
		case "/track/stream":
			originals.Add(1)
			w.Write([]byte("fLaC entire album"))
		default:
			http.NotFound(w, r)
		}
	}))
	defer nas.Close()
	file := filepath.Join(t.TempDir(), "fake.json")
	data, _ := json.Marshal(feiniu.Session{Base: nas.URL, Token: "fake"})
	if err := os.WriteFile(file, data, 0600); err != nil {
		t.Fatal(err)
	}
	fn, err := feiniu.NewManager(file)
	if err != nil {
		t.Fatal(err)
	}
	s, _, _ := setupClientTestServer(t)
	lib := s.Library
	lib.Servers = []library.Server{library.Feiniu{FeiniuAPI: fn}}
	s.Stream.SetBase("http://music.example.com")
	s.Stream.MP3 = stream.NewMP3("unused", t.TempDir(), 1<<20)
	lib.CueCache = &feiniu.CueCache{Manager: fn, MP3: s.Stream.MP3}
	fn.IndexedCue = lib.IsCue
	s.Stream.Media = lib.Media
	s.Stream.RemotePrefixes = []string{library.RemotePrefix}
	s.Stream.Remote = func(string) (stream.Opener, string) { t.Error("attempted album playback"); return nil, "" }
	s.Router.Openable = s.Stream.Openable
	ctx, cancel := context.WithCancel(t.Context())
	done := make(chan struct{})
	go func() { defer close(done); lib.Run(ctx) }()
	defer func() { cancel(); <-done }()
	deadline := time.Now().Add(10 * time.Second)
	for lib.Status().Last == nil || lib.Status().Last.CuePending > 0 {
		if time.Now().After(deadline) {
			t.Fatalf("scan: %+v", lib.Status())
		}
		time.Sleep(5 * time.Millisecond)
	}
	song, ok := lib.ByPath("fn:cue")
	if !ok || song.Size != int64(len(audio)) || song.DurationMS != 1920 || song.Format != "mp3" || song.Bits != 0 {
		t.Fatalf("track %+v report %+v", song, lib.Status().Last)
	}
	if _, err := fn.Open(ctx, song.GUID, ""); !errors.Is(err, feiniu.ErrCue) {
		t.Fatal(err)
	}
	if l, _, err := lib.RemoteLyrics(ctx, song); err != nil || l != "本首歌词" {
		t.Fatal(l, err)
	}
	// Restart without a listing. The persisted entry must serve only the
	// verified audio, even before markCue sees this GUID again.
	restarted, err := feiniu.NewManager(file)
	if err != nil {
		t.Fatal(err)
	}
	reopened := library.New(t.TempDir(), s.Store, s.Log)
	reopened.Servers = []library.Server{library.Feiniu{FeiniuAPI: restarted}}
	reopened.CueCache = &feiniu.CueCache{Manager: restarted, MP3: s.Stream.MP3}
	restarted.IndexedCue, restarted.IndexedSingle = reopened.IsCue, reopened.IsFeiniuSingle
	if err := reopened.Load(ctx); err != nil {
		t.Fatal(err)
	}
	if _, err := restarted.Open(ctx, song.GUID, ""); !errors.Is(err, feiniu.ErrCue) {
		t.Fatal(err)
	}
	m := reopened.Media(song.Path)
	if m == nil {
		t.Fatal("lost media on restart")
	}
	reader, err := m.Open(ctx)
	if err != nil {
		t.Fatal(err)
	}
	body, err := io.ReadAll(io.NewSectionReader(reader, 0, m.Size))
	reader.Close()
	if err != nil || !bytes.Equal(body, audio) {
		t.Fatal(err, len(body))
	}
	id := strconv.FormatInt(song.ID, 10)
	h := s.Handler()
	token := issueTestClientToken(t, h)
	etag := `"` + s.clientTrackFrom(song).MediaVersion + `"`
	if etag == `""` {
		t.Fatal("missing media version")
	}
	if r := clientCall(h, "GET", clientAPI+"/stream/"+id, "", "", nil, ""); r.Code != 401 {
		t.Fatalf("no login: %d", r.Code)
	}
	raw, err := os.ReadFile("../../native-core/testdata/feiniu_cue.json")
	if err != nil {
		t.Fatal(err)
	}
	var choices []struct {
		Quality, Codec, Format string
		Kbps                   int
	}
	if err := json.Unmarshal(raw, &choices); err != nil || len(choices) != 4 {
		t.Fatal(err)
	}
	for _, choice := range choices {
		query := "?quality=" + choice.Quality + "&codec=" + choice.Codec
		for _, action := range []string{"/download/", "/stream/"} {
			path := clientAPI + action + id + query
			w := clientCall(h, "GET", path, token, "", map[string]string{"Range": "bytes=123-456", "If-Range": etag}, "")
			if w.Code != 206 || !bytes.Equal(w.Body.Bytes(), audio[123:457]) || w.Header().Get("ETag") != etag || w.Header().Get("Content-Type") != "audio/mpeg" || w.Header().Get("Content-Range") != "bytes 123-456/76800" {
				t.Fatal(path, w.Code, w.Header(), w.Body.Len())
			}
			if action == "/download/" && !strings.Contains(w.Header().Get("Content-Disposition"), ".mp3") {
				t.Fatal(w.Header())
			}
			w = clientCall(h, "HEAD", path, token, "", nil, "")
			if w.Code != 200 || w.Header().Get("Content-Length") != "76800" || w.Body.Len() != 0 {
				t.Fatal(w.Code, w.Header())
			}
			if r := clientCall(h, "GET", path, token, "", map[string]string{"If-None-Match": etag}, ""); r.Code != 304 {
				t.Fatal(r.Code)
			}
		}
		for _, handler := range []http.HandlerFunc{s.hereAudio, s.tvAudio} {
			rec := httptest.NewRecorder()
			handler(rec, httptest.NewRequest("GET", "/"+query+"&track="+id+"&index=1&kbps=128", nil))
			if rec.Code != 200 || !bytes.Equal(rec.Body.Bytes(), audio) || rec.Header().Get("ETag") != etag {
				t.Fatal(rec.Code, rec.Header())
			}
		}
		w := httptest.NewRecorder()
		s.tech(w, httptest.NewRequest("GET", "/api/tech?track="+id+"&kbps="+choice.Quality+"&codec="+choice.Codec, nil))
		var v techView
		if err := json.Unmarshal(w.Body.Bytes(), &v); err != nil || v.Format != choice.Format || v.Kbps != choice.Kbps || v.Cue == dts || v.DTS != dts || !v.Known || v.From == "" || v.Origin != "feiniu" || v.MissingTailMS != 960 {
			t.Fatal(v, err)
		}
	}
	d := takeover.Dispatcher{Streams: s.Stream, Log: s.Log, MP3: func(string) bool { return true }}
	route, ok := s.Router.Next(song.ID, "")
	if !ok {
		t.Fatal("song not playable")
	}
	tr, ok, err := d.TrackOf("fake", route, nil)
	if err != nil || !ok || !strings.HasSuffix(tr.URL, ".mp3") || !tr.Seekable {
		t.Fatal(ok, err, tr.URL)
	}
	w := httptest.NewRecorder()
	s.Stream.ServeHTTP(w, httptest.NewRequest("GET", tr.URL, nil))
	if w.Code != 200 || !bytes.Equal(w.Body.Bytes(), audio) {
		t.Fatal(w.Code, w.Body.Len())
	}
	if starts.Load() != 1 {
		t.Fatal(starts.Load())
	}
	// Rebuilding different bytes must not mix versions across a ranged download.
	changed.Store(true)
	s.Stream.MP3.SetDir(t.TempDir())
	path := clientAPI + "/download/" + id
	if r := clientCall(h, "GET", path, token, "", nil, ""); r.Code != 502 || s.Stream.Openable(song.Path) {
		t.Fatal("old version still available", r.Code)
	}
	if err := lib.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	deadline = time.Now().Add(5 * time.Second)
	for lib.Status().Last.CuePending != 0 {
		if time.Now().After(deadline) {
			t.Fatal("reverification did not finish")
		}
		time.Sleep(5 * time.Millisecond)
	}
	next, ok := lib.Track(song.ID)
	if !ok || !s.Stream.Openable(song.Path) || next.Cue.Version == song.Cue.Version {
		t.Fatal("next scan did not publish a new version")
	}
	w = clientCall(h, "GET", path, token, "", map[string]string{"Range": "bytes=123-456", "If-Range": etag}, "")
	want := bytes.Clone(audio)
	want[len(want)-1]++
	if w.Code != 200 || !bytes.Equal(w.Body.Bytes(), want) || w.Header().Get("ETag") != strconv.Quote(next.Cue.Version) {
		t.Fatal(w.Code, w.Header())
	}
	w = httptest.NewRecorder()
	s.Stream.ServeHTTP(w, httptest.NewRequest("GET", tr.URL, nil))
	if w.Code != 502 {
		t.Fatal("old speaker token served new audio", w.Code)
	}
	// Eviction followed by failure must not reach a fallback even with ffmpeg configured.
	broken.Store(true)
	s.Stream.MP3.SetDir(t.TempDir())
	w = clientCall(h, "GET", clientAPI+"/download/"+id+"?quality=128&codec=aac", token, "", nil, "")
	if w.Code != 502 || bytes.Contains(w.Body.Bytes(), audio) || w.Header().Get("Content-Disposition") != "" || w.Header().Get("ETag") != "" {
		t.Fatal(w.Code)
	}
	if _, ok, err := d.TrackOf("fake", route, nil); ok || err == nil {
		t.Fatal(ok, err)
	}
	if originals.Load() != 0 {
		t.Fatal("requested whole album", originals.Load())
	}
}

func TestLocalCueDownload(t *testing.T) {
	s, _, dir := setupClientTestServer(t)
	s.Stream.Media = s.Library.Media
	b := make([]byte, 44+32000)
	copy(b, "RIFF")
	le := binary.LittleEndian
	le.PutUint32(b[4:], uint32(len(b)-8))
	copy(b[8:], "WAVEfmt ")
	le.PutUint32(b[16:], 16)
	le.PutUint16(b[20:], 1)
	le.PutUint16(b[22:], 1)
	le.PutUint32(b[24:], 8000)
	le.PutUint32(b[28:], 16000)
	le.PutUint16(b[32:], 2)
	le.PutUint16(b[34:], 16)
	copy(b[36:], "data")
	le.PutUint32(b[40:], 32000)
	for i := 16044; i < len(b); i++ {
		b[i] = 7
	}
	for name, data := range map[string][]byte{"x.wav": b, "x.cue": []byte(`FILE x.wav WAVE
TRACK 01 AUDIO
INDEX 01 00:00:00
TRACK 02 AUDIO
TITLE Dawn
INDEX 01 00:01:00`)} {
		if err := os.WriteFile(filepath.Join(dir, name), data, 0600); err != nil {
			t.Fatal(err)
		}
	}
	if err := s.Library.Scan(t.Context()); err != nil {
		t.Fatal(err)
	}
	m := s.Library.Find("Dawn", 1)
	if len(m) != 1 {
		t.Fatal(m)
	}
	song, _ := s.Library.Track(m[0].ID)
	h := s.Handler()
	token := issueTestClientToken(t, h)
	for _, endpoint := range []string{"stream", "download"} {
		p := fmt.Sprintf("%s/%s/%d?quality=128", clientAPI, endpoint, song.ID)
		r := clientCall(h, "GET", p, token, "", nil, "")
		if r.Code != 200 || r.Body.Len() != 16044 || !bytes.Equal(r.Body.Bytes()[44:], b[16044:]) || r.Header().Get("ETag") != strconv.Quote(song.Cue.Version) || endpoint == "download" && !strings.Contains(r.Header().Get("Content-Disposition"), ".wav") {
			t.Fatal(r.Code, r.Header(), r.Body.Len())
		}
		head := clientCall(h, "HEAD", p, token, "", nil, "")
		if head.Code != 200 || head.Header().Get("Content-Length") != "16044" || head.Body.Len() != 0 {
			t.Fatal(head.Code, head.Header())
		}
		if notMod := clientCall(h, "GET", p, token, "", map[string]string{"If-None-Match": strconv.Quote(song.Cue.Version)}, ""); notMod.Code != 304 {
			t.Fatal(notMod.Code)
		}
		part := clientCall(h, "GET", p, token, "", map[string]string{"Range": "bytes=42-50", "If-Range": strconv.Quote(song.Cue.Version)}, "")
		if part.Code != 206 || !bytes.Equal(part.Body.Bytes(), r.Body.Bytes()[42:51]) {
			t.Fatal(part.Code)
		}
		if oob := clientCall(h, "GET", p, token, "", map[string]string{"Range": "bytes=99999-"}, ""); oob.Code != 416 {
			t.Fatal(oob.Code)
		}
	}
	// 音箱取流和续播拖进度都不能越出当前单曲。
	s.Stream.SetBase("http://music.example.com")
	sh, err := s.Stream.Song(song.Path, song.Title, time.Duration(song.DurationMS)*time.Millisecond)
	if err != nil || !sh.Seekable() {
		t.Fatalf("speaker song: %v %v", sh, err)
	}
	resumed, _, err := sh.Resume(t.Context(), 500*time.Millisecond)
	if err != nil {
		t.Fatal(err)
	}
	rec := httptest.NewRecorder()
	s.Stream.ServeHTTP(rec, httptest.NewRequest("GET", resumed.URL, nil))
	if rec.Code != 200 || rec.Body.Len() != 8044 || !bytes.Equal(rec.Body.Bytes()[44:], b[16044+8000:]) {
		t.Fatalf("speaker resume: code=%d len=%d", rec.Code, rec.Body.Len())
	}
	// 原文件被删除后 Openable 应立即返回 false，请求返回 502 且不泄漏整轨。
	if !s.Stream.Openable(song.Path) {
		t.Fatal("expected openable before removal")
	}
	if err := os.Remove(filepath.Join(dir, "x.wav")); err != nil {
		t.Fatal(err)
	}
	if s.Stream.Openable(song.Path) {
		t.Fatal("expected unopenable after removal")
	}
	if gone := clientCall(h, "GET", fmt.Sprintf("%s/stream/%d", clientAPI, song.ID), token, "", nil, ""); gone.Code != 502 {
		t.Fatalf("removed file status = %d", gone.Code)
	}
}

func TestLocalCueFLACStreamDownloadAndWebKitMP4(t *testing.T) {
	s, _, dir := setupClientTestServer(t)
	s.Stream.Media = s.Library.Media

	// 生成 20 帧 * 1024 采样 @ 8000 Hz 双声道 16-bit 有效 FLAC（约 2.56 秒）
	const rate, channels, frameSize, frames = 8000, 2, 1024, 20
	total := frameSize * frames
	pcm := make([][]int64, channels)
	for ch := range channels {
		pcm[ch] = make([]int64, total)
		for i := range total {
			pcm[ch][i] = int64(((i*31 + ch*73) % 5000) - 2500)
		}
	}
	info := make([]byte, 34)
	binary.BigEndian.PutUint16(info[0:2], frameSize)
	binary.BigEndian.PutUint16(info[2:4], frameSize)
	binary.BigEndian.PutUint64(info[10:18], (uint64(rate)<<44)|(uint64(channels-1)<<41)|(15<<36)|uint64(total))
	info[18] = 0x5A
	raw := append([]byte("fLaC\x80\x00\x00\x22"), info...)
	crc8 := func(b []byte) byte {
		var c byte
		for _, x := range b {
			c ^= x
			for range 8 {
				if c&0x80 != 0 {
					c = (c << 1) ^ 0x07
				} else {
					c <<= 1
				}
			}
		}
		return c
	}
	crc16 := func(b []byte) uint16 {
		var c uint16
		for _, x := range b {
			c ^= uint16(x) << 8
			for range 8 {
				if c&0x8000 != 0 {
					c = (c << 1) ^ 0x8005
				} else {
					c <<= 1
				}
			}
		}
		return c
	}
	for fi := range frames {
		hdr := []byte{0xFF, 0xF8, (10 << 4) | 4, (1 << 4) | (4 << 1), byte(fi)}
		hdr = append(hdr, crc8(hdr))
		frame := append([]byte{}, hdr...)
		for ch := range channels {
			frame = append(frame, 0x02)
			for i := range frameSize {
				frame = binary.BigEndian.AppendUint16(frame, uint16(int16(pcm[ch][fi*frameSize+i])))
			}
		}
		frame = binary.BigEndian.AppendUint16(frame, crc16(frame))
		raw = append(raw, frame...)
	}

	cueText := "TITLE 专辑\nPERFORMER 歌手\nFILE album.wav WAVE\nTRACK 01 AUDIO\nTITLE First\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nTITLE Second\nINDEX 01 00:01:05\n"
	for name, data := range map[string][]byte{"album.flac": raw, "album.cue": []byte(cueText)} {
		if err := os.WriteFile(filepath.Join(dir, name), data, 0o600); err != nil {
			t.Fatal(err)
		}
	}
	if err := s.Library.Scan(t.Context()); err != nil {
		t.Fatal(err)
	}
	m := s.Library.Find("Second", 1)
	if len(m) != 1 {
		t.Fatalf("find Second: %+v", m)
	}
	song, _ := s.Library.Track(m[0].ID)
	h := s.Handler()
	token := issueTestClientToken(t, h)
	etag := strconv.Quote(song.Cue.Version)

	// 1. 验证原音质 stream 与 download（含 200/HEAD/304/206/416）及无损逐采样核对。
	var singleFLAC []byte
	for _, endpoint := range []string{"stream", "download"} {
		p := fmt.Sprintf("%s/%s/%d?quality=original", clientAPI, endpoint, song.ID)
		r := clientCall(h, "GET", p, token, "", nil, "")
		if r.Code != 200 || int64(r.Body.Len()) != song.Size || r.Header().Get("ETag") != etag || r.Header().Get("Content-Type") != "audio/flac" {
			t.Fatalf("%s: code=%d len=%d want=%d hdr=%v", endpoint, r.Code, r.Body.Len(), song.Size, r.Header())
		}
		if endpoint == "download" && !strings.Contains(r.Header().Get("Content-Disposition"), ".flac") {
			t.Fatalf("download header: %v", r.Header())
		}
		singleFLAC = r.Body.Bytes()
		if head := clientCall(h, "HEAD", p, token, "", nil, ""); head.Code != 200 || head.Header().Get("Content-Length") != strconv.FormatInt(song.Size, 10) {
			t.Fatalf("HEAD %s: %d %v", endpoint, head.Code, head.Header())
		}
		if notMod := clientCall(h, "GET", p, token, "", map[string]string{"If-None-Match": etag}, ""); notMod.Code != 304 {
			t.Fatalf("304 %s: %d", endpoint, notMod.Code)
		}
		part := clientCall(h, "GET", p, token, "", map[string]string{"Range": "bytes=100-599", "If-Range": etag}, "")
		if part.Code != 206 || !bytes.Equal(part.Body.Bytes(), singleFLAC[100:600]) {
			t.Fatalf("206 %s: %d len=%d", endpoint, part.Code, part.Body.Len())
		}
		if oob := clientCall(h, "GET", p, token, "", map[string]string{"Range": "bytes=9999999-"}, ""); oob.Code != 416 {
			t.Fatalf("416 %s: %d", endpoint, oob.Code)
		}
	}
	wantStart := (80*rate + 37) / 75 // 00:01:05 = 80 CD 帧
	_, decPCM, err := flac.DecodeAll(bytes.NewReader(singleFLAC), int64(len(singleFLAC)))
	if err != nil {
		t.Fatalf("DecodeAll downloaded FLAC: %v", err)
	}
	for ch := range channels {
		if len(decPCM[ch]) != total-wantStart {
			t.Fatalf("ch %d len=%d want=%d", ch, len(decPCM[ch]), total-wantStart)
		}
		for i := range decPCM[ch] {
			if decPCM[ch][i] != pcm[ch][wantStart+i] {
				t.Fatalf("ch %d sample %d mismatch", ch, i)
			}
		}
	}

	// 2. 验证 WebKit index=1 直接复用帧表封装为 MP4（audio/mp4）且 Range 正确。
	rec := httptest.NewRecorder()
	s.hereAudio(rec, httptest.NewRequest("GET", fmt.Sprintf("/api/here?track=%d&index=1", song.ID), nil))
	if rec.Code != 200 || rec.Header().Get("Content-Type") != "audio/mp4" || string(rec.Body.Bytes()[4:8]) != "ftyp" {
		t.Fatalf("webkit index=1: code=%d ct=%q len=%d", rec.Code, rec.Header().Get("Content-Type"), rec.Body.Len())
	}
	mp4Full := rec.Body.Bytes()
	_, audioStart, err := flac.ReadInfo(bytes.NewReader(singleFLAC), int64(len(singleFLAC)))
	if err != nil || !bytes.HasSuffix(mp4Full, singleFLAC[audioStart:]) {
		t.Fatalf("mp4 mdat does not match single FLAC frames: err=%v", err)
	}
	reqRange := httptest.NewRequest("GET", fmt.Sprintf("/api/here?track=%d&index=1", song.ID), nil)
	reqRange.Header.Set("Range", "bytes=64-319")
	recRange := httptest.NewRecorder()
	s.hereAudio(recRange, reqRange)
	if recRange.Code != 206 || !bytes.Equal(recRange.Body.Bytes(), mp4Full[64:320]) {
		t.Fatalf("webkit index=1 range: code=%d len=%d", recRange.Code, recRange.Body.Len())
	}

	// 3. 验证 /api/tech 展示本地无损规格，音箱取流返回完整单曲。
	techRec := httptest.NewRecorder()
	s.tech(techRec, httptest.NewRequest("GET", fmt.Sprintf("/api/tech?track=%d", song.ID), nil))
	var tv techView
	if err := json.Unmarshal(techRec.Body.Bytes(), &tv); err != nil || tv.Format != "flac" || tv.Tier != "lossless" || tv.Origin != "folder" || !tv.Known {
		t.Fatalf("tech: %+v err=%v", tv, err)
	}
	s.Stream.SetBase("http://music.example.com")
	sh, err := s.Stream.Song(song.Path, song.Title, time.Duration(song.DurationMS)*time.Millisecond)
	if err != nil || !sh.Seekable() {
		t.Fatalf("speaker song: %v %v", sh, err)
	}
	spRec := httptest.NewRecorder()
	s.Stream.ServeHTTP(spRec, httptest.NewRequest("GET", sh.URL, nil))
	if spRec.Code != 200 || !bytes.Equal(spRec.Body.Bytes(), singleFLAC) {
		t.Fatalf("speaker serve: code=%d len=%d", spRec.Code, spRec.Body.Len())
	}
}

type recoveredCache struct{ library.CueCache }

func (recoveredCache) Scope() string { return "fixture" }

type recoveredServer struct{ library.FeiniuAPI }

func (recoveredServer) Ready() bool  { return true }
func (recoveredServer) Linked() bool { return true }

func TestFeiniuRecoveredPlayback(t *testing.T) {
	ctx := t.Context()
	s, _, _ := setupClientTestServer(t)
	lib := s.Library
	lib.Servers = []library.Server{library.Feiniu{FeiniuAPI: recoveredServer{}}}
	lib.CueCache = recoveredCache{}
	row := store.TrackRow{GUID: "whole", Path: "fn:whole", FilePath: "霜桥/潮声.flac", Title: "潮声", Format: "flac", DurationMS: 263200, Size: 28 << 20}
	file := store.FeiniuCueFile{Key: "header", Single: row.GUID, Meta: audio.Meta{Duration: 263200 * time.Millisecond}, Tracks: []store.FeiniuCueTrack{{GUID: "part"}}}
	if err := s.Store.SaveFeiniuCues(ctx, 1, lib.CueCache.Scope(), store.FeiniuCueChanges{Files: map[string]store.FeiniuCueFile{row.FilePath: file}}, []store.TrackRow{row}, nil); err != nil {
		t.Fatal(err)
	}
	if err := lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	if !lib.OriginalOnly(row.Path) {
		t.Fatal("not recovered")
	}
	got, _ := lib.ByPath(row.Path)
	id := strconv.FormatInt(got.ID, 10)
	s.Stream.OriginalOnly = lib.OriginalOnly
	s.Stream.RemotePrefixes = []string{library.RemotePrefix}
	s.Stream.Remote = func(string) (stream.Opener, string) {
		return func(context.Context, string) (*http.Response, error) {
			return &http.Response{StatusCode: 200, Header: http.Header{"Content-Type": {"audio/flac"}}, Body: io.NopCloser(strings.NewReader("whole")), ContentLength: 5}, nil
		}, ".flac"
	}
	s.Stream.Transcode = func(context.Context, string, int, io.Writer) error {
		t.Error("requested cut")
		return errors.New("cut")
	}
	tool := filepath.Join(t.TempDir(), "ffmpeg")
	if err := os.WriteFile(tool, []byte("#!/bin/sh\nfor out do :; done\n{ printf 'converted:'; cat; } > \"$out\"\n"), 0755); err != nil {
		t.Fatal(err)
	}
	raw, err := os.ReadFile("../../native-core/testdata/feiniu_recovered.json")
	if err != nil {
		t.Fatal(err)
	}
	var cases []struct {
		FFmpeg                 bool
		Quality, Codec, Format string
	}
	if err := json.Unmarshal(raw, &cases); err != nil {
		t.Fatal(err)
	}
	for _, tc := range cases {
		bin := ""
		if tc.FFmpeg {
			bin = tool
		}
		s.Stream.MP3 = stream.NewMP3(bin, t.TempDir(), 1<<20)
		query := "?track=" + id + "&quality=" + tc.Quality + "&kbps=" + tc.Quality + "&codec=" + tc.Codec
		want, ext := "converted:whole", ".mp3"
		if tc.Format == "flac" {
			want, ext = "whole", ".flac"
		} else if tc.Format == "aac" {
			ext = ".m4a"
		}
		for _, handler := range []http.HandlerFunc{s.hereAudio, s.clientStream(true)} {
			w := httptest.NewRecorder()
			r := httptest.NewRequest("GET", "/"+query, nil)
			r.SetPathValue("ref", id)
			handler(w, r)
			if w.Code != 200 || w.Body.String() != want {
				t.Errorf("%v: %d %q", tc, w.Code, w.Body.String())
			}
			if name := w.Header().Get("Content-Disposition"); name != "" && !strings.Contains(name, ext) {
				t.Error(tc, name)
			}
		}
		w := httptest.NewRecorder()
		s.tech(w, httptest.NewRequest("GET", "/api/tech"+query, nil))
		var v struct {
			Format       string
			OriginalOnly bool `json:"original_only"`
		}
		if err := json.Unmarshal(w.Body.Bytes(), &v); err != nil || v.Format != tc.Format || v.OriginalOnly == tc.FFmpeg {
			t.Error(tc, w.Body.String(), err)
		}
	}
}
