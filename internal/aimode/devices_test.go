package aimode

import (
	"os"
	"path/filepath"
	"testing"
)

func TestChosenSpeakersFollowDeletionAndRebinding(t *testing.T) {
	t.Parallel()
	path := filepath.Join(t.TempDir(), "ai.json")
	if err := os.WriteFile(path, []byte(`{"enabled":true,"devices":[{"id":"old","continuous":true},{"id":"other","continuous":false}]}`), 0o600); err != nil {
		t.Fatal(err)
	}
	s, err := New(path, nil, nil, nil)
	if err != nil {
		t.Fatal(err)
	}
	if err := s.Follow(map[string]string{"old": "new"}); err != nil {
		t.Fatal(err)
	}
	if err := s.Forget("other"); err != nil {
		t.Fatal(err)
	}
	s, err = New(path, nil, nil, nil) // what was written, not only what is held
	if err != nil {
		t.Fatal(err)
	}
	if c := s.View().Config; !c.Enabled || len(c.Devices) != 1 || c.Devices[0] != (DevicePrefs{"new", true}) {
		t.Fatalf("%+v", c)
	}
	s.path = filepath.Join(path, "missing", "ai.json") // cannot be written: nothing changes
	if err := s.Forget("new"); err == nil || !s.View().Config.Enabled {
		t.Fatalf("failed write: %v %+v", err, s.View().Config)
	}
	s.path = path
	if err := s.Forget("new"); err != nil {
		t.Fatal(err)
	}
	if c := s.View().Config; c.Enabled || len(c.Devices) != 0 {
		t.Fatalf("no speaker left, still on: %+v", c)
	}
}
