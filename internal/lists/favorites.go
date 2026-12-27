package lists

import (
	"cmp"
	"context"
	"errors"
	"fmt"
	"slices"
	"strings"
	"sync"
	"time"

	"trackferry/internal/feiniu"
	"trackferry/internal/library"
	"trackferry/internal/names"
	"trackferry/internal/online"
	"trackferry/internal/store"
)

const favoriteLocalName = "TrackFerry 本地"

// WriteTarget describes a single independent write to a collection.
type WriteTarget struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	Status  string `json:"status"` // changed | unchanged | queued | skipped | failed
	Message string `json:"message,omitempty"`
}

func (r WriteTarget) OK() bool {
	return r.Status == "changed" || r.Status == "unchanged" || r.Status == "queued"
}

func outcome(id, name string, changed bool, err error) WriteTarget {
	result := WriteTarget{ID: id, Name: name, Status: "unchanged"}
	switch {
	case errors.Is(err, ErrQueued):
		result.Status, result.Message = "queued", err.Error()
	case err != nil:
		result.Status, result.Message = "failed", err.Error()
	case changed:
		result.Status = "changed"
	}
	return result
}

func WriteCounts(results []WriteTarget) (OK, changed int, failed []string) {
	for _, r := range results {
		if r.OK() {
			OK++
		}
		if r.Status == "changed" || r.Status == "queued" {
			changed++
		}
		if r.Status == "failed" {
			failed = append(failed, r.Name)
		}
	}
	return
}

func (s *Service) favoriteMarks(ctx context.Context) error { return s.markLocal(ctx) }

// Favorites includes TrackFerry and each enabled library. Offline libraries do not block
// playback of the other collections.
func (s *Service) Favorites(ctx context.Context) ([]Entry, error) {
	entries, unavailable, err := s.FavoritesView(ctx, "")
	if err == nil && len(entries) == 0 && len(unavailable) != 0 {
		return nil, fmt.Errorf("没能读到%s的收藏", unavailable[0].Name)
	}
	return entries, err
}

// FavoritesView returns the combined collection or one explicitly selected location.
func (s *Service) FavoritesView(ctx context.Context, source string) ([]Entry, []PlaylistSource, error) {
	local := PlaylistSource{ID: HomeLocal, Name: favoriteLocalName}
	if source == HomeLocal {
		rows, err := s.localFavorites(ctx)
		return mergeFavorites(nil, rows, local), nil, err
	}
	servers := s.Lib.On(ctx)
	if source != "" {
		for _, r := range servers {
			if r.Kind() == source {
				rows, err := s.remoteFavorites(ctx, r)
				return mergeFavorites(nil, rows, PlaylistSource{ID: source, Name: r.Name()}), nil, err
			}
		}
		return nil, nil, ErrNotLinked
	}
	rows, err := s.localFavorites(ctx)
	if err != nil {
		return nil, nil, err
	}
	type result struct {
		rows []Entry
		err  error
	}
	got := make([]result, len(servers))
	var wg sync.WaitGroup
	for i, r := range servers {
		wg.Go(func() { got[i].rows, got[i].err = s.remoteFavorites(ctx, r) })
	}
	wg.Wait()
	sets := []favoriteRows{{rows, local}}
	var unavailable []PlaylistSource
	for i, r := range servers {
		from := PlaylistSource{ID: r.Kind(), Name: r.Name()}
		if got[i].err != nil {
			unavailable = append(unavailable, from)
			continue
		}
		sets = append(sets, favoriteRows{got[i].rows, from})
	}
	return mergeFavoriteRows(sets), unavailable, nil
}

type favoriteRows struct {
	rows []Entry
	from PlaylistSource
}

func mergeFavorites(old []favoriteRows, rows []Entry, from PlaylistSource) []Entry {
	return mergeFavoriteRows(append(old, favoriteRows{rows, from}))
}

func mergeFavoriteRows(sets []favoriteRows) []Entry {
	out := []Entry{}
	seen := map[string]int{}
	for _, set := range sets {
		for _, e := range set.rows {
			// 已进入收藏列表的曲目在展示时一律标记为已收藏，避免远端尚未扫盘同步时显示空心。
			if e.Track != nil && !e.Track.Favorite {
				track := *e.Track
				track.Favorite = true
				e.Track = &track
			}
			key := e.Ref
			switch {
			case e.Track != nil:
				key = "track:" + e.Track.Path
			case e.Key != "" && !e.ByName:
				key = "key:" + e.Key
			}
			if i, ok := seen[key]; ok && key != "" {
				if !slices.Contains(out[i].Locations, set.from) {
					out[i].Locations = append(out[i].Locations, set.from)
				}
				continue
			}
			seen[key] = len(out)
			e.Locations = []PlaylistSource{set.from}
			out = append(out, e)
		}
	}
	return out
}

func (s *Service) resolveLocalFavorite(it store.ListItem) Entry {
	e := s.resolve(it)
	if key, byKey := strings.CutPrefix(it.Ref, refOnline); byKey && e.Track != nil && !sameRecording(*e.Track, it) {
		e.Track, e.State, e.Key = nil, StateMissing, key
		e.Source, _, _ = strings.Cut(key, ":")
		if s.Online != nil && s.Online.Enabled(e.Source) {
			e.State = StateOnline
		} else if s.Online != nil && len(s.Online.Order()) > 0 {
			e.State, e.Key, e.ByName = StateOnline, online.NameKey(it.Title, it.Artist), true
		}
	}
	return e
}

func (s *Service) localFavorites(ctx context.Context) ([]Entry, error) {
	fav, err := s.St.Favorites(ctx)
	if err != nil {
		return nil, err
	}
	items, err := s.St.ListItems(ctx, fav.ID)
	if err != nil {
		return nil, err
	}
	out := make([]Entry, 0, len(items))
	for _, it := range items {
		out = append(out, s.resolveLocalFavorite(it))
	}
	return out, nil
}

func sameRecording(t store.TrackRow, it store.ListItem) bool {
	gap := t.DurationMS - it.DurationMS
	return t.DurationMS > 0 && it.DurationMS > 0 && gap >= -3000 && gap <= 3000 &&
		names.Norm(t.Title) == names.Norm(it.Title) && names.Norm(t.Artist) == names.Norm(it.Artist)
}

func (s *Service) remoteFavorites(ctx context.Context, r library.Server) ([]Entry, error) {
	ctx, cancel := context.WithTimeout(ctx, 4*time.Second)
	defer cancel()
	songs, err := r.Favorites(ctx)
	if err != nil {
		return nil, fmt.Errorf("没能读到%s的收藏：%w", r.Name(), err)
	}
	out := make([]Entry, 0, len(songs))
	// Entries from the local store are oldest first. Keep the remote API's ranking
	// when the favourites view reverses the combined queue.
	for i := len(songs) - 1; i >= 0; i-- {
		out = append(out, s.fromRemote(r, songs[i]))
	}
	return out, nil
}

func (s *Service) IsFavorite(ctx context.Context, sg Song) (bool, error) {
	if sg.Track != 0 {
		t, ok := s.Lib.Track(sg.Track)
		return ok && t.Favorite, nil
	}
	it, err := s.item(ctx, sg)
	if err != nil {
		return false, nil
	}
	if strings.TrimSpace(it.Title) != "" {
		if found, ok := s.Lib.Locate(it.Title, it.Artist); ok && found.Favorite {
			return true, nil
		}
	}
	_, matches, err := s.localFavoriteItems(ctx, it)
	return len(matches) != 0, err
}

func (s *Service) FavoriteLocations(ctx context.Context, sg Song) []PlaylistSource {
	var out []PlaylistSource
	trackID := sg.Track
	if it, err := s.item(ctx, sg); err == nil {
		if _, matches, err := s.localFavoriteItems(ctx, it); err == nil && len(matches) != 0 {
			out = append(out, PlaylistSource{ID: HomeLocal, Name: favoriteLocalName})
		}
		if trackID == 0 && strings.TrimSpace(it.Title) != "" {
			if found, ok := s.Lib.Locate(it.Title, it.Artist); ok {
				trackID = found.ID
			}
		}
	}
	for _, r := range s.Lib.On(ctx) {
		if t, ok := s.copyOn(r, trackID); ok {
			if on, err := s.St.TrackFavorite(ctx, t.ID); err == nil && on {
				out = append(out, PlaylistSource{ID: r.Kind(), Name: r.Name()})
			}
		}
	}
	return out
}

func (s *Service) localFavoriteItems(ctx context.Context, it store.ListItem) (int64, []store.ListItem, error) {
	fav, err := s.St.Favorites(ctx)
	if err != nil {
		return 0, nil, err
	}
	items, err := s.St.ListItems(ctx, fav.ID)
	if err != nil {
		return 0, nil, err
	}
	var matches []store.ListItem
	var trackedID int64
	if e := s.resolveLocalFavorite(it); e.Track != nil {
		trackedID = e.Track.ID
	}
	for _, existing := range items {
		if sameItem(existing, it) {
			matches = append(matches, existing)
		} else if trackedID != 0 {
			// 与 localFavorites 共用解析规则：切服务器、改路径或在线转存对应到同一首曲库曲目时一并匹配。
			if e := s.resolveLocalFavorite(existing); e.Track != nil && e.Track.ID == trackedID {
				matches = append(matches, existing)
			}
		}
	}
	return fav.ID, matches, nil
}

func (s *Service) setLocalFavorite(ctx context.Context, it store.ListItem, on bool) (bool, error) {
	id, matches, err := s.localFavoriteItems(ctx, it)
	if err != nil {
		return false, err
	}
	if on {
		if len(matches) != 0 {
			if path, ok := strings.CutPrefix(it.Ref, refLibrary); ok {
				s.Lib.Mark(path, true)
			}
			if e := s.resolveLocalFavorite(it); e.Track != nil {
				s.Lib.Mark(e.Track.ListPath(), true)
			}
			return false, nil
		}
		n, err := s.St.AddListItems(ctx, id, []store.ListItem{it})
		if n > 0 {
			if path, ok := strings.CutPrefix(it.Ref, refLibrary); ok {
				s.Lib.Mark(path, true)
			}
			if e := s.resolveLocalFavorite(it); e.Track != nil {
				s.Lib.Mark(e.Track.ListPath(), true)
			}
		}
		return n > 0, err
	}
	var cleared bool
	for _, item := range matches {
		changed, err := s.St.RemoveListItem(ctx, id, item)
		cleared = cleared || changed
		if err != nil {
			if cleared {
				_ = s.favoriteMarks(context.WithoutCancel(ctx))
			}
			return cleared, err
		}
	}
	if cleared {
		if err := s.favoriteMarks(context.WithoutCancel(ctx)); err != nil {
			for _, item := range matches {
				if path, ok := strings.CutPrefix(item.Ref, refLibrary); ok {
					s.Lib.Mark(path, false)
				}
			}
			if path, ok := strings.CutPrefix(it.Ref, refLibrary); ok {
				s.Lib.Mark(path, false)
			}
		}
	}
	return cleared, nil
}

func (s *Service) SetFavorite(ctx context.Context, sg Song, on bool) (bool, error) {
	report, err := s.WriteFavorites(ctx, sg, on, nil)
	ok, changed, failed := WriteCounts(report)
	if err == nil && ok == 0 && len(failed) > 0 {
		err = fmt.Errorf("%s的收藏没能更新", strings.Join(failed, "、"))
	}
	return changed > 0, err
}

// cutOff: Feiniu's favourites are read up to a limit, and may go on after it.
func cutOff(r library.Server, songs []library.RemoteSong) bool {
	return r.Kind() == library.KindFeiniu && len(songs) >= feiniu.ListMax
}

// Feiniu may hold the real song, its old cuts, or both. Explicit removal takes out
// the listed entries and always a known favourite itself, which the list may not
// show yet; if the list is cut off, every possible entry of a known favourite.
// With an error, only the known favourite itself is left to try.
// What the cuts mean is asked after the read, which a scan may overtake.
func (s *Service) feiniuFavorites(ctx context.Context, r library.Server, t store.TrackRow, was bool) ([]string, error) {
	ctx, cancel := context.WithTimeout(ctx, 4*time.Second)
	defer cancel()
	fav, err := r.Favorites(ctx)
	if err != nil && was {
		return []string{t.GUID}, err
	}
	if err != nil {
		return nil, err
	}
	ids := append([]string{t.GUID}, s.Lib.FeiniuCuts(t.Path)...)
	if was && cutOff(r, fav) {
		return ids, nil
	}
	return slices.DeleteFunc(ids, func(guid string) bool {
		return !(was && guid == t.GUID) && !slices.ContainsFunc(fav, func(song library.RemoteSong) bool { return song.GUID == guid })
	}), nil
}

// WriteFavorites updates TrackFerry and all enabled libraries holding a copy. A target
// list is used for an explicit single-source action or for retrying the failed writes.
func (s *Service) WriteFavorites(ctx context.Context, sg Song, on bool, targets []string) ([]WriteTarget, error) {
	// 下面入队下载时，曲库里已有这首会立刻回调收藏写入，又走到这里；所以入队前先放锁。
	s.favoriteMu.Lock()
	locked := true
	defer func() {
		if locked {
			s.favoriteMu.Unlock()
		}
	}()
	it, err := s.item(ctx, sg)
	if err != nil {
		return nil, err
	}
	servers := s.Lib.On(ctx)
	out := make([]WriteTarget, len(servers)+1)
	requested := func(id string) bool { return len(targets) == 0 || slices.Contains(targets, id) }
	if requested(HomeLocal) {
		changed, err := s.setLocalFavorite(ctx, it, on)
		out[0] = outcome(HomeLocal, favoriteLocalName, changed, err)
	}
	needReload := make([]bool, len(servers))
	trackID := sg.Track
	if trackID == 0 && strings.TrimSpace(it.Title) != "" {
		if found, ok := s.Lib.Locate(it.Title, it.Artist); ok {
			trackID = found.ID
		}
	}
	type pendingFav struct {
		idx int
		srv library.Server
	}
	var pending []pendingFav
	var wg sync.WaitGroup
	for i, r := range servers {
		if !requested(r.Kind()) {
			continue
		}
		t, ok := s.copyOn(r, trackID)
		if !ok {
			if sg.Track == 0 && on && s.Acquire != nil && s.Acquire.CanAutoFavorite(ctx) {
				pending = append(pending, pendingFav{idx: i + 1, srv: r})
				continue
			}
			if len(targets) > 0 {
				out[i+1] = WriteTarget{ID: r.Kind(), Name: r.Name(), Status: "skipped", Message: "这个曲库没有同一录音"}
			}
			continue
		}
		wg.Go(func() {
			c, cancel := context.WithTimeout(ctx, 5*time.Second)
			defer cancel()
			was, err := s.St.TrackFavorite(c, t.ID)
			if err != nil {
				out[i+1] = outcome(r.Kind(), r.Name(), false, err)
				return
			}
			ids := []string{t.GUID}
			if !on && r.Kind() == library.KindFeiniu && len(s.Lib.FeiniuCuts(t.Path)) > 0 {
				ids, err = s.feiniuFavorites(c, r, t, was)
				was = was || len(ids) > 0
			}
			for _, guid := range ids {
				// A second client may already have made the change. If the provider
				// returns a refusal, verify the target state there before reporting it.
				// A list cut off at its limit cannot prove that a favourite is gone.
				failed := r.Favorite(c, guid, on)
				if failed != nil && c.Err() == nil {
					if remote, read := r.Favorites(c); read == nil && (on || !cutOff(r, remote)) && slices.ContainsFunc(remote, func(song library.RemoteSong) bool { return song.GUID == guid }) == on {
						failed = nil
					}
				}
				err = cmp.Or(err, failed)
			}
			if err == nil {
				err = s.St.SetFavorite(context.WithoutCancel(c), t.ID, on)
				needReload[i] = err == nil && was != on
			}
			out[i+1] = outcome(r.Kind(), r.Name(), was != on, err)
		})
	}
	wg.Wait()
	s.favoriteMu.Unlock()
	locked = false
	if len(pending) > 0 {
		wantKinds := make([]string, len(pending))
		for i, p := range pending {
			wantKinds[i] = p.srv.Kind()
		}
		qerr := s.Acquire.EnqueueForLists(ctx, sg.Key, it.Title, it.Artist, it.Album, wantKinds, nil)
		for _, p := range pending {
			if qerr == nil {
				out[p.idx] = WriteTarget{ID: p.srv.Kind(), Name: p.srv.Name(), Status: "queued", Message: "正在转存到曲库，完成后自动同步收藏"}
			} else if len(targets) > 0 {
				out[p.idx] = WriteTarget{ID: p.srv.Kind(), Name: p.srv.Name(), Status: "failed", Message: qerr.Error()}
			}
		}
	}
	if slices.Contains(needReload, true) {
		if err := s.Lib.Load(context.WithoutCancel(ctx)); err != nil && s.Log != nil {
			s.Log.Warn("收藏　没能刷新曲库红心", "原因", err)
		}
	}
	out = slices.DeleteFunc(out, func(x WriteTarget) bool { return x.ID == "" })
	for _, id := range targets {
		if !slices.ContainsFunc(out, func(x WriteTarget) bool { return x.ID == id }) {
			name := id
			if r := s.Lib.ServerKind(id); r != nil {
				name = r.Name()
			}
			out = append(out, outcome(id, name, false, ErrNotLinked))
		}
	}
	return out, nil
}
