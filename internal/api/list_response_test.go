package api

import (
	"bytes"
	"compress/gzip"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"trackferry/internal/library"
	"trackferry/internal/store"
)

type listRecorder struct {
	*httptest.ResponseRecorder
	deadlines []time.Time
	preview   []byte
}

func (w *listRecorder) SetWriteDeadline(d time.Time) error {
	w.deadlines = append(w.deadlines, d)
	return nil
}
func (w *listRecorder) Flush() {
	if !w.Flushed {
		w.preview = bytes.Clone(w.Body.Bytes())
	}
	w.ResponseRecorder.Flush()
}

func folderSample(t *testing.T, n int) (*Server, string) {
	t.Helper()
	s, _ := newServer(t)
	rows := make([]store.TrackRow, n)
	for i := range rows {
		title := fmt.Sprintf("远山与流云 %05d", i)
		rows[i] = store.TrackRow{Path: "山川/" + title + ".flac", Root: "山川", Title: title, Artist: "云朵", Album: "山谷回声", DurationMS: 180000, Format: "flac", Tagged: true}
	}
	if err := s.Store.SaveTracks(t.Context(), 1, rows, nil); err != nil {
		t.Fatal(err)
	}
	s.Library = library.New(t.TempDir(), s.Store, s.Log)
	if err := s.Library.Load(t.Context()); err != nil {
		t.Fatal(err)
	}
	return s, library.FolderID(library.SourceFiles, "山川")
}

func TestListCompressionAndProgress(t *testing.T) {
	s, id := folderSample(t, 1025)
	for name, handler := range map[string]http.HandlerFunc{"folder": s.clientFolderDetail, "tree": s.writeFoldersTree, "artist": s.libraryArtist, "here": s.hereList, "tv": s.tvQueue} {
		t.Run(name, func(t *testing.T) {
			request := func(accept string) *listRecorder {
				r := httptest.NewRequest("GET", "/?source=artist&name=云朵", nil)
				r.SetPathValue("id", id)
				r.Header.Set("Accept-Encoding", accept)
				w := &listRecorder{ResponseRecorder: httptest.NewRecorder()}
				handler(w, r)
				if w.Code != 200 {
					t.Fatalf("%d: %s", w.Code, w.Body)
				}
				return w
			}
			raw := request("")
			if name != "tree" && (raw.Body.Len() < 100000 || len(raw.deadlines) < 2 || !raw.deadlines[1].After(raw.deadlines[0])) {
				t.Errorf("%d bytes, deadlines %v", raw.Body.Len(), raw.deadlines)
			}
			for _, accept := range []string{"br, gzip;q=0, *;q=1", "xgzip"} {
				w := request(accept)
				if w.Header().Get("Content-Encoding") != "" || !bytes.Equal(w.Body.Bytes(), raw.Body.Bytes()) {
					t.Errorf("identity changed for %q", accept)
				}
			}
			w := request("br, GZip; q=0.8")
			if w.Header().Get("Content-Encoding") != "gzip" || w.Header().Get("Vary") != "Accept-Encoding" || raw.Header().Get("Vary") != "Accept-Encoding" {
				t.Fatalf("wrong negotiation: %v", w.Header())
			}
			z, err := gzip.NewReader(w.Body)
			if err != nil {
				t.Fatal(err)
			}
			defer z.Close()
			got, err := io.ReadAll(z)
			if err != nil || !bytes.Equal(got, raw.Body.Bytes()) {
				t.Fatalf("decoded response differs: %v", err)
			}
			if name == "folder" {
				first, err := gzip.NewReader(bytes.NewReader(w.preview))
				if err != nil {
					t.Fatal(err)
				}
				defer first.Close()
				data, _ := io.ReadAll(first)
				if bytes.Count(data, []byte("远山与流云")) < 64 || len(data) >= len(got) {
					t.Fatal("first flush must include preview")
				}
			}
		})
	}
}
