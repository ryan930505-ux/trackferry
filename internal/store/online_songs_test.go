package store

import (
	"context"
	"path/filepath"
	"testing"
)

func TestOnlineSongsSurviveReopen(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	path := filepath.Join(t.TempDir(), "t.db")
	s, err := Open(ctx, path)
	if err != nil {
		t.Fatal(err)
	}
	if err := s.RememberOnline(ctx, map[string]string{"kuwo:1": `{"source":"kuwo","id":"1"}`}); err != nil {
		t.Fatal(err)
	}
	if err := s.RememberOnline(ctx, map[string]string{"kuwo:1": `{"source":"kuwo","id":"1","title":"晴天"}`}); err != nil {
		t.Fatal(err)
	}
	s.Close()
	s, err = Open(ctx, path)
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	song, ok, err := s.RecallOnline(ctx, "kuwo:1")
	if err != nil || !ok || song != `{"source":"kuwo","id":"1","title":"晴天"}` {
		t.Fatalf("recall = %q %v %v", song, ok, err)
	}
	if _, ok, err := s.RecallOnline(ctx, "kuwo:2"); ok || err != nil {
		t.Fatalf("unknown key: %v %v", ok, err)
	}
}

func TestListedOnlineFindsASongOfASyncedList(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	s, err := Open(ctx, filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	row, err := s.CreateMirror(ctx, "netease", "77", "", "晚间歌单", "")
	if err != nil {
		t.Fatal(err)
	}
	song := `{"source":"netease","id":"101","title":"晚风","artist":"某人"}`
	if err := s.SetMirror(ctx, row.ID, "晚间歌单", "", []ListItem{
		{Ref: "on:netease:101", Title: "晚风", Artist: "某人", Song: song},
		{Ref: "on:netease:102", Title: "只有名字", Artist: "某人"},
	}); err != nil {
		t.Fatal(err)
	}
	if got, ok, err := s.ListedOnline(ctx, "netease:101"); err != nil || !ok || got != song {
		t.Fatalf("listed = %q %v %v", got, ok, err)
	}
	if _, ok, err := s.ListedOnline(ctx, "netease:102"); err != nil || ok {
		t.Fatalf("a song kept by name only should not be found: %v %v", ok, err)
	}
	if _, ok, err := s.ListedOnline(ctx, "netease:999"); err != nil || ok {
		t.Fatalf("unknown song found: %v %v", ok, err)
	}
}
