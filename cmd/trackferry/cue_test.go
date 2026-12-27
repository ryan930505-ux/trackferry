package main

import (
	"context"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"trackferry/internal/api"
	"trackferry/internal/feiniu"
	"trackferry/internal/library"
	"trackferry/internal/media"
	"trackferry/internal/store"
	"trackferry/internal/stream"
)

type twinServer struct {
	library.Server
	kind, prefix       string
	opens, conversions int
	opened             string
}

func (s *twinServer) Kind() string   { return s.kind }
func (s *twinServer) Name() string   { return s.kind }
func (s *twinServer) Prefix() string { return s.prefix }
func (s *twinServer) Ready() bool    { return true }
func (s *twinServer) Linked() bool   { return true }
func (s *twinServer) Open(_ context.Context, guid, _ string) (*http.Response, error) {
	s.opened = guid
	s.opens++
	return nil, io.ErrUnexpectedEOF
}
func (s *twinServer) MP3(context.Context, string, int, int, io.Writer) (time.Duration, error) {
	s.conversions++
	return 0, io.ErrUnexpectedEOF
}

type cueReader struct{ *strings.Reader }

func (cueReader) Close() error { return nil }

type castCache struct {
	library.CueCache
	broken bool
}

func (*castCache) Scope() string              { return "test" }
func (*castCache) NeedsCheck(*media.Cue) bool { return false }
func (c *castCache) Open(context.Context, string, *media.Cue, int64) (media.Reader, error) {
	if c.broken {
		return nil, feiniu.ErrCueLength
	}
	return cueReader{strings.NewReader("song")}, nil
}

func TestCastCueAndOrdinaryTwin(t *testing.T) {
	ctx := t.Context()
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "library.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	if err := st.SetSetting(ctx, library.SettingOrder, "navidrome,feiniu"); err != nil {
		t.Fatal(err)
	}
	normal := store.TrackRow{GUID: "a", Path: "nd:a", Title: "云", Artist: "甲", DurationMS: 90000, Format: "mp3", Size: 4}
	cue := normal
	cue.GUID, cue.Path = "b", "fn:b"
	cue.Cue = &media.Cue{Source: media.CueSource{Scope: "test"}, CacheID: "entry", Version: "one"}
	if err := st.SaveTracks(ctx, 0, []store.TrackRow{normal, cue}, nil); err != nil {
		t.Fatal(err)
	}
	log := slog.Default()
	lib := library.New(t.TempDir(), st, log)
	fn := &twinServer{kind: "feiniu", prefix: "fn:"}
	nd := &twinServer{kind: "navidrome", prefix: "nd:"}
	lib.Servers = []library.Server{fn, nd}
	streams := stream.New("http://music.example.com", t.TempDir())
	streams.MP3 = stream.NewMP3("", t.TempDir(), 0)
	libraryStreams(lib, streams, &feiniu.Manager{}, log)
	cache := &castCache{}
	lib.CueCache = cache
	if err := lib.Load(ctx); err != nil || lib.Size() != 1 || !lib.IsCue(cue.GUID) {
		t.Fatal(err, lib.Size())
	}
	if streams.Openable(normal.Path) {
		t.Fatal("unavailable original was playable")
	}
	if err := streams.Transcode(ctx, normal.Path, 192, io.Discard); !errors.Is(err, io.ErrUnexpectedEOF) {
		t.Fatal(err)
	}
	if nd.opens != 1 || nd.conversions != 1 || fn.opens != 0 || fn.conversions != 0 {
		t.Fatal(nd, fn)
	}
	if err := lib.SetOrder(ctx, []string{"feiniu", "navidrome"}); err != nil {
		t.Fatal(err)
	}
	if err := lib.Load(ctx); err != nil {
		t.Fatal(err)
	}
	track, ok := lib.ByPath(cue.Path)
	if !ok || track.Cue == nil {
		t.Fatal(track)
	}
	for _, setting := range []string{"0", "1"} {
		if err := st.SetSetting(ctx, api.CastMP3Setting, setting); err != nil {
			t.Fatal(err)
		}
		m, err := castTrack(ctx, track, st, streams, log)
		if err != nil || m.Type != "audio/mpeg" || m.Duration != 90*time.Second {
			t.Fatal(m, err)
		}
		w := httptest.NewRecorder()
		req := httptest.NewRequest("GET", m.URL, nil)
		req.Header.Set("Range", "bytes=1-2")
		streams.ServeHTTP(w, req)
		if w.Code != 206 || w.Body.String() != "on" {
			t.Fatal(w.Code, w.Body.String())
		}
	}
	cache.broken = true
	if _, err := castTrack(ctx, track, st, streams, log); !errors.Is(err, feiniu.ErrCueLength) {
		t.Fatal(err)
	}
	if nd.opens != 1 || nd.conversions != 1 || fn.opens != 0 || fn.conversions != 0 {
		t.Fatal(nd, fn)
	}
}

func TestFeiniuFileStreamFallback(t *testing.T) {
	ctx := t.Context()
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "library.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	if err := st.SetSetting(ctx, library.SettingOrder, "navidrome,feiniu"); err != nil {
		t.Fatal(err)
	}
	other := store.TrackRow{GUID: "n1", Path: "nd:n1", Title: "秋水", Artist: "山雀", DurationMS: 210000, Format: "flac"}
	file := other
	file.GUID, file.StreamGUID, file.Path = "", "g1", "fn:file:autumn"
	if err := st.SaveTracks(ctx, 1, []store.TrackRow{other, file}, nil); err != nil {
		t.Fatal(err)
	}
	fn := &twinServer{kind: "feiniu", prefix: "fn:"}
	nd := &twinServer{kind: "navidrome", prefix: "nd:"}
	lib := library.New(t.TempDir(), st, slog.Default())
	lib.Servers = []library.Server{fn, nd}
	streams := stream.New("http://music.example.com", t.TempDir())
	libraryStreams(lib, streams, &feiniu.Manager{}, slog.Default())
	if err := lib.Load(ctx); err != nil || lib.Size() != 1 {
		t.Fatal(err, lib.Size())
	}
	primary, _ := lib.ByPath(other.Path)
	if _, ok := lib.CopyOn(primary.ID, library.KindFeiniu); ok {
		t.Fatal("unexpected writable copy")
	}
	open, _ := streams.Remote(primary.Path)
	if open == nil {
		t.Fatal("no audio")
	}
	if _, err := open(ctx, ""); err == nil || nd.opened != "n1" || fn.opened != "g1" {
		t.Fatal(err, nd, fn)
	}
	if err := streams.Transcode(ctx, primary.Path, 192, io.Discard); err == nil || fn.conversions != 0 || nd.conversions != 1 {
		t.Fatal(err, nd, fn)
	}
}
