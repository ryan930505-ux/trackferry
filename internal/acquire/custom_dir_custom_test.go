package acquire

import (
	"context"
	"log/slog"
	"path/filepath"
	"testing"

	"trackferry/internal/store"
)

func TestNormalizeCustomDir(t *testing.T) {
	cases := []struct {
		name    string
		in      string
		want    string
		wantErr bool
	}{
		{"blank clears", "   ", "", false},
		{"absolute", "/vol1/1000/Music", "/vol1/1000/Music", false},
		{"backslash from windows", `\vol1\1000\Music`, "/vol1/1000/Music", false},
		{"relative rejected", "Music", "", true},
		{"parent traversal rejected", "/vol1/../etc", "", true},
		{"storage root rejected", "/", "", true},
		{"system dir rejected", "/etc", "", true},
		{"system child rejected", "/var/lib/app", "", true},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			got, err := NormalizeCustomDir(c.in)
			if c.wantErr {
				if err == nil {
					t.Fatalf("expected error, got %q", got)
				}
				return
			}
			if err != nil {
				t.Fatalf("unexpected error: %v", err)
			}
			if got != c.want {
				t.Fatalf("normalize = %q, want %q", got, c.want)
			}
		})
	}
}

func TestChosenCustomDir(t *testing.T) {
	dir := t.TempDir()
	s := &Service{Places: []Place{{ID: "data", Root: filepath.Join(t.TempDir(), "downloads"), Make: true}}}
	p := s.chosen(Settings{Place: CustomPlaceID, CustomDir: dir}, look)
	if p == nil || p.ID != CustomPlaceID || p.Root != dir {
		t.Fatalf("unexpected chosen place: %+v", p)
	}
}

func newCustomDirService(t *testing.T) (*Service, context.Context) {
	t.Helper()
	ctx := context.Background()
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "tf.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = st.Close() })
	s := New("", st, nil, nil, nil, slog.Default())
	// 与 cmd/trackferry/main.go 的装配保持一致：至少有 data 位置。
	s.Places = []Place{{ID: "data", Label: "数据目录", Root: filepath.Join(t.TempDir(), "downloads"), Make: true}}
	return s, ctx
}

func TestSetCustomDirAndStatus(t *testing.T) {
	s, ctx := newCustomDirService(t)
	dir := t.TempDir()

	if _, err := s.SetCustomDir(ctx, dir, true); err != nil {
		t.Fatal(err)
	}
	if got := s.CustomDir(ctx); got != dir {
		t.Fatalf("CustomDir = %q, want %q", got, dir)
	}
	cfg := s.Settings(ctx)
	if cfg.Place != CustomPlaceID || cfg.CustomDir != dir {
		t.Fatalf("settings not persisted: %+v", cfg)
	}

	info := s.DirStatusWithContext(ctx)
	var found bool
	for _, p := range info.Places {
		if p.ID != CustomPlaceID {
			continue
		}
		found = true
		if !p.Mounted || !p.Writable {
			t.Fatalf("temp dir should be mounted and writable: %+v", p)
		}
	}
	if !found {
		t.Fatalf("custom place card missing: %+v", info.Places)
	}
	if info.Place != CustomPlaceID || info.EffectiveDir != dir {
		t.Fatalf("status mismatch: place=%q effective=%q, want custom/%q", info.Place, info.EffectiveDir, dir)
	}

	// 清除后目录与选中位置都复位。
	if _, err := s.SetCustomDir(ctx, "", false); err != nil {
		t.Fatal(err)
	}
	if s.CustomDir(ctx) != "" {
		t.Fatal("custom dir should be cleared")
	}
	if s.Settings(ctx).Place != "" {
		t.Fatalf("place should reset to default, got %q", s.Settings(ctx).Place)
	}
}

func TestSetCustomDirRejectsSystemPath(t *testing.T) {
	s, ctx := newCustomDirService(t)
	if _, err := s.SetCustomDir(ctx, "/etc", true); err == nil {
		t.Fatal("expected system directory to be rejected")
	}
}
