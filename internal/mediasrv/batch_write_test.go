package mediasrv

import (
	"fmt"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"sync"
	"testing"
)

func TestPlaylistBatchPreservesOrder(t *testing.T) {
	t.Parallel()
	for _, platform := range []string{"emby", "jellyfin", "navidrome"} {
		t.Run(platform, func(t *testing.T) {
			var mu sync.Mutex
			var chunks []int
			var got []string
			var expected []string
			for i := 0; i < 205; i++ {
				expected = append(expected, fmt.Sprintf("%032x", i+1))
			}
			fake := &fakeJellyfin{emby: platform == "emby"}
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if platform == "navidrome" {
					if strings.HasSuffix(r.URL.Path, "/updatePlaylist.view") {
						mu.Lock()
						defer mu.Unlock()
						ids := r.URL.Query()["songIdToAdd"]
						got = append(got, ids...)
						chunks = append(chunks, len(ids))
					}
					fmt.Fprintln(w, `{"subsonic-response":{"status":"ok","version":"1.16.1","type":"navidrome","scanStatus":{"count":1},"searchResult3":{"song":[{"id":"test","title":"模拟"}]}}}`)
					return
				}
				if r.Method == "POST" && strings.HasSuffix(r.URL.Path, "/Playlists/pl1/Items") {
					mu.Lock()
					defer mu.Unlock()
					ids := strings.Split(r.URL.Query().Get("ids"), ",")
					got = append(got, ids...)
					chunks = append(chunks, len(ids))
					w.WriteHeader(204)
					return
				}
				fake.ServeHTTP(w, r)
			}))
			defer srv.Close()
			var n int
			var err error
			if platform == "navidrome" {
				r, _ := NewNavidrome(t.TempDir())
				if rep := r.Login(t.Context(), srv.URL, "me", "mock"); !rep.OK {
					t.Fatal(rep.Error)
				}
				n, err = r.AddToPlaylist(t.Context(), "pl1", expected)
			} else {
				newJ := NewJellyfin
				if platform == "emby" {
					newJ = NewEmby
				}
				j, _ := newJ(t.TempDir(), "test")
				if rep := j.Login(t.Context(), srv.URL, "me", secret); !rep.OK {
					t.Fatal(rep.Error)
				}
				n, err = j.AddToPlaylist(t.Context(), "pl1", expected)
			}
			mu.Lock()
			defer mu.Unlock()
			t.Log(platform, n, chunks)
			if err != nil || n != len(expected) || !slices.Equal(expected, got) {
				t.Errorf("order or size mismatch %v", err)
			}
		})
	}
}
