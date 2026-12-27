package api

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"trackferry/internal/library"
	"trackferry/internal/online"
	"trackferry/internal/routing"
	"trackferry/internal/stream"
)

func TestFolderAddRemove(t *testing.T) {
	t.Parallel()
	s, tok := newServer(t)
	main, other := t.TempDir(), filepath.Join(t.TempDir(), "现场")
	os.Mkdir(other, 0o755)
	os.WriteFile(filepath.Join(other, "后来.mp3"), []byte("sound"), 0o644)
	s.Library = library.New(main, s.Store, s.Log)
	s.Library.FolderBlock = s.Library.FolderCheck(true)
	s.Router = &routing.Router{Library: s.Library, Online: online.New(s.Log, online.Client())}
	s.Stream = stream.New("http://nas", main)
	s.Stream.Place, s.Stream.Extra = s.Library.Place, s.Library.ExtraDirs
	s.Packaged = true
	h := s.Handler()
	call := func(method, path, body string) (int, map[string]any) {
		r := httptest.NewRequest(method, path, strings.NewReader(body))
		r.Header.Set("Authorization", "Bearer "+tok)
		r.Header.Set("Content-Type", "application/json")
		r.Header.Set("X-Requested-With", "trackferry")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		var out map[string]any
		_ = json.Unmarshal(w.Body.Bytes(), &out)
		return w.Code, out
	}
	if code, _ := call("POST", "/api/library/folder/extra", `{"dir":"/etc"}`); code != http.StatusBadRequest {
		t.Fatal(code)
	}
	body, _ := json.Marshal(map[string]string{"dir": other})
	if code, out := call("POST", "/api/library/folder/extra", string(body)); code != 200 || len(out["folder_extra"].([]any)) != 1 {
		t.Fatal(code, out)
	}
	if _, out := call("GET", "/api/library", ""); len(out["folder_extra"].([]any)) != 1 || out["folder_main_dir"] != main {
		t.Fatal(out)
	}

	// What is indexed under the folder's name plays from the folder.
	play, err := s.Stream.File("现场/后来.mp3", "")
	if err != nil {
		t.Fatal(err)
	}
	w := httptest.NewRecorder()
	s.Stream.ServeHTTP(w, httptest.NewRequest("GET", play.Path, nil))
	if w.Body.String() != "sound" {
		t.Fatal(w.Code, w.Body.String())
	}
	if _, err := s.Stream.File("现场/../../x.mp3", ""); err == nil {
		t.Fatal("left the folder")
	}
	if rel, err := s.Stream.RandomFile(); err != nil || rel != "现场/后来.mp3" {
		t.Fatal(rel, err)
	}

	if code, out := call("DELETE", "/api/library/folder/extra/"+url.PathEscape("现场"), ""); code != 200 || len(out["folder_extra"].([]any)) != 0 {
		t.Fatal(code, out)
	}
	if code, _ := call("DELETE", "/api/library/folder/extra/none", ""); code != http.StatusBadRequest {
		t.Fatal(code)
	}
}

func TestFolderBrowse(t *testing.T) {
	t.Parallel()
	dir := t.TempDir()
	got := authorizedFolders(dir + "::/etc:" + dir + ":" + dir + "/none")
	if len(got) != 1 || got[0].Path != dir {
		t.Fatalf("%+v", got)
	}
}
