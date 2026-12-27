package library

import (
	"log/slog"
	"testing"
)

// A music folder moved outside the page (another mount point) keeps its records;
// a folder switched to in the page keeps its own, and a later move carries those.
func TestStartupMoveKeepsRecords(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	l, _ := newLib(t, nil)
	if err := l.BindMusicRoot(ctx); err != nil {
		t.Fatal(err)
	}
	start := func(dir string) string {
		t.Helper()
		n := New(dir, l.st, slog.New(slog.DiscardHandler))
		if err := n.BindMusicRoot(ctx); err != nil {
			t.Fatal(err)
		}
		root, err := n.listRoot(ctx, dir)
		if err != nil {
			t.Fatal(err)
		}
		return root
	}
	if root := start(t.TempDir()); root != "" {
		t.Fatalf("moved mount got its own records %q", root)
	}
	other := t.TempDir()
	if err := l.SwitchDir(ctx, other, other, nil); err != nil {
		t.Fatal(err)
	}
	own, err := l.listRoot(ctx, other)
	if err != nil || own == "" {
		t.Fatalf("switched folder should have its own records: %q %v", own, err)
	}
	if root := start(t.TempDir()); root != own {
		t.Fatalf("moving the switched folder: %q, want %q", root, own)
	}
}
