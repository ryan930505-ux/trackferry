package feiniu

import (
	"fmt"
	"path/filepath"
	"testing"
)

func TestPlaylistBatchPreservesOrder(t *testing.T) {
	valid := true
	s := nas(t, &valid)
	m, e := NewManager(filepath.Join(t.TempDir(), "mock.json"))
	if e != nil {
		t.Fatal(e)
	}
	if err := m.Login(t.Context(), s.URL, "me", "pw", ""); err != nil {
		t.Fatal(err)
	}
	var ids []string
	for i := 0; i < 205; i++ {
		ids = append(ids, fmt.Sprintf("song%03d", i))
	}
	n, err := m.AddToPlaylist(t.Context(), "p1", ids)
	if n != 205 || err != nil {
		t.Fatal(n, err)
	}
	songs, err := m.PlaylistSongs(t.Context(), "p1")
	if err != nil || len(songs) < 205 {
		t.Fatal(err, len(songs))
	}
	for i, id := range ids {
		if songs[len(songs)-205+i].GUID != id {
			t.Fatal("wrong position", i)
		}
	}
	t.Log(n, "in order")
}
