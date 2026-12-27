package store

import (
	"path/filepath"
	"testing"
)

// Subsonic songs looked up before their files' own lyrics were read are asked again once.
func TestSubsonicLyricsAreAskedAgainAfterUpgrade(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	s, err := Open(ctx, filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	rows := []struct{ key, text, from string }{
		{"subsonic-demo:1", "", ""},
		{"subsonic-demo:2", "别家补的", "netease"},
		{"subsonic-demo:3", "服务端歌词", "subsonic-demo"},
		{"netease:4", "", ""},
	}
	for _, r := range rows {
		if err := s.KeepOnlineLyrics(ctx, r.key, r.text, r.from); err != nil {
			t.Fatal(err)
		}
	}
	body, err := migrationFS.ReadFile("migrations/0028_subsonic_lyrics_again.sql")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := s.db.ExecContext(ctx, string(body)); err != nil {
		t.Fatal(err)
	}
	for _, r := range rows {
		_, _, _, kept, err := s.OnlineLyrics(ctx, r.key)
		if err != nil {
			t.Fatal(err)
		}
		want := r.key == "subsonic-demo:3" || r.key == "netease:4"
		if kept != want {
			t.Errorf("%s kept=%v, want %v", r.key, kept, want)
		}
	}
}
