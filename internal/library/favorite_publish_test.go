package library

import (
	"context"
	"strconv"
	"testing"

	"trackferry/internal/store"
)

// Saves finishing together may publish their versions out of order; none may be lost, or
// the clients' sync stays on an old version.
func TestFavoritesPublishedOutOfOrder(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	l, _ := newLib(t, map[string][]byte{"A/晴天.flac": flac("晴天", "周杰伦", 269)})
	if err := l.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	base := l.index().version
	v1, _ := l.st.RecordLibraryChange(ctx, store.EntityTrack, "1", store.ChangeUpsert)
	v2, _ := l.st.RecordLibraryChange(ctx, store.EntityTrack, "1", store.ChangeUpsert)
	if v1 != base+1 || v2 != base+2 {
		t.Fatalf("versions %d %d after %d", v1, v2, base)
	}
	l.PublishFavorite(v2)
	if got := l.index().version; got != base {
		t.Fatalf("went past a version not yet published: %d", got)
	}
	l.PublishFavorite(v1)
	if got := l.index().version; got != v2 {
		t.Fatalf("the later one was lost: at %d, want %d", got, v2)
	}
}

// An online favourite that is a song of the library lights its heart; the sync must hear it.
func TestMarkTellsTheSync(t *testing.T) {
	t.Parallel()
	ctx := context.Background()
	l, _ := newLib(t, map[string][]byte{"A/晴天.flac": flac("晴天", "周杰伦", 269)})
	if err := l.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	l.SetMarks(map[string]bool{})
	row := l.index().rows[0]
	before := l.index().version
	l.Mark(row.ListPath(), true)
	after := l.index().version
	if after != before+1 || !l.index().rows[0].Favorite {
		t.Fatalf("version %d → %d, favourite %v", before, after, l.index().rows[0].Favorite)
	}
	ch, _ := l.st.LibraryChangesSince(ctx, before, 10)
	if len(ch) != 1 || ch[0].EntityID != strconv.FormatInt(row.ID, 10) {
		t.Fatalf("changes %+v", ch)
	}
	l.Mark(row.ListPath(), true) // already lit: nothing new to tell
	if l.index().version != after {
		t.Fatal("a mark that changed nothing moved the version")
	}
}
