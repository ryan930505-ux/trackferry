package api

import (
	"testing"

	"trackferry/internal/library"
	shelf "trackferry/internal/lists"
	"trackferry/internal/store"
)

// A playlist of the first library server has a bare ID in the default view and "feiniu~ID" in
// the per-server one. Its managers are the same under either: the other member may manage it
// in neither.
func TestListManagersFollowBothIDs(t *testing.T) {
	t.Parallel()
	s, _ := newServer(t)
	ctx := t.Context()
	s.Library = library.New(t.TempDir(), s.Store, s.Log)
	if err := s.Library.Load(ctx); err != nil {
		t.Fatal(err)
	}
	s.Library.Servers = []library.Server{library.Feiniu{FeiniuAPI: &tvTestLists{}}}
	s.Lists = &shelf.Service{St: s.Store, Lib: s.Library, Log: s.Log}
	mama, err := s.Store.CreateMember(ctx, "mama", "妈妈", store.AdminCredential{Hash: []byte("fixture"), Salt: []byte("sample"), Iterations: 1})
	if err != nil {
		t.Fatal(err)
	}
	dad, err := s.Store.CreateMember(ctx, "dad", "爸爸", store.AdminCredential{Hash: []byte("fixture"), Salt: []byte("sample"), Iterations: 1})
	if err != nil {
		t.Fatal(err)
	}
	if err := s.Store.SetListManagers(ctx, "feiniu~commute", []int64{mama.ID}); err != nil {
		t.Fatal(err)
	}
	other := Principal{Kind: PrincipalUser, UserID: dad.ID, Role: "member"}
	owner := Principal{Kind: PrincipalUser, UserID: mama.ID, Role: "member"}
	for _, id := range []string{"commute", "feiniu~commute"} {
		if ok, _, err := s.canManageList(ctx, other, id); err != nil || ok {
			t.Fatalf("%s: another member may manage it: %v %v", id, ok, err)
		}
		if ok, _, err := s.canManageList(ctx, owner, id); err != nil || !ok {
			t.Fatalf("%s: its manager may not: %v %v", id, ok, err)
		}
	}
	// Managers kept under the bare ID before are kept to as well.
	if err := s.Store.SetListManagers(ctx, "dinner", []int64{mama.ID}); err != nil {
		t.Fatal(err)
	}
	if ok, _, _ := s.canManageList(ctx, other, "feiniu~dinner"); ok {
		t.Fatal("managers under the bare ID were missed")
	}
}
