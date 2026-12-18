package online

import (
	"regexp"
	"testing"
)

func TestNeteaseWeapiSeal(t *testing.T) {
	p1, e1, err := neSeal(map[string]string{"csrf_token": ""})
	if err != nil {
		t.Fatal(err)
	}
	if p1 == "" || len(e1) != 256 {
		t.Fatalf("params=%q encSecKey=%d", p1, len(e1))
	}
	if !regexp.MustCompile(`^[0-9a-f]{256}$`).MatchString(e1) {
		t.Fatalf("encSecKey not hex: %q", e1)
	}
	p2, e2, err := neSeal(map[string]string{"csrf_token": ""})
	if err != nil {
		t.Fatal(err)
	}
	if p1 == p2 || e1 == e2 {
		t.Fatal("seal should be randomized per request")
	}
}
