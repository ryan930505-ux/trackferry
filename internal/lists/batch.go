package lists

import (
	"context"
	"errors"
	"fmt"
	"slices"
	"strings"
	"sync"
	"time"

	"trackferry/internal/library"
	"trackferry/internal/store"
)

// BatchWriteTarget describes the outcome of adding a batch of songs to one playlist.
type BatchWriteTarget struct {
	ID        string `json:"id"`
	Name      string `json:"name"`
	Status    string `json:"status"` // changed | unchanged | queued | failed
	Added     int    `json:"added,omitempty"`
	Unchanged int    `json:"unchanged,omitempty"`
	Queued    int    `json:"queued,omitempty"`
	Failed    int    `json:"failed,omitempty"`
	Message   string `json:"message,omitempty"`
}

func dedupBatchSongs(songs []Song) []Song {
	out := make([]Song, 0, len(songs))
	seenTrack := make(map[int64]bool, len(songs))
	seenKey := make(map[string]bool, len(songs))
	for _, sg := range songs {
		if sg.Track > 0 {
			if seenTrack[sg.Track] {
				continue
			}
			seenTrack[sg.Track] = true
			out = append(out, sg)
			continue
		}
		key := strings.TrimSpace(sg.Key)
		if key == "" {
			continue
		}
		if seenKey[key] {
			continue
		}
		seenKey[key] = true
		sg.Key = key
		out = append(out, sg)
	}
	return out
}

// WritePlaylistsBatch adds a batch of songs to one or more playlists, isolating failures per target.
func (s *Service) WritePlaylistsBatch(ctx context.Context, songs []Song, ids []string) []BatchWriteTarget {
	songs = dedupBatchSongs(songs)
	ids = slices.Compact(slices.Sorted(slices.Values(ids)))
	out := make([]BatchWriteTarget, len(ids))
	var wg sync.WaitGroup
	for i, id := range ids {
		if err := readOnly(id); err != nil {
			out[i] = BatchWriteTarget{
				ID:      id,
				Name:    s.playlistLocation(id),
				Status:  "failed",
				Failed:  len(songs),
				Message: err.Error(),
			}
			continue
		}
		if n, local := localID(id); local {
			out[i] = s.writeLocalPlaylistBatch(ctx, id, n, songs)
			continue
		}
		wg.Go(func() {
			budget := time.Duration(len(songs)) * 2 * time.Second
			if budget < 15*time.Second {
				budget = 15 * time.Second
			}
			if budget > 90*time.Second {
				budget = 90 * time.Second
			}
			c, cancel := context.WithTimeout(ctx, budget)
			defer cancel()
			out[i] = s.writeRemotePlaylistBatch(c, id, songs)
		})
	}
	wg.Wait()
	return out
}

func (s *Service) writeLocalPlaylistBatch(ctx context.Context, id string, n int64, songs []Song) BatchWriteTarget {
	res := BatchWriteTarget{ID: id, Name: favoriteLocalName, Status: "unchanged"}
	l, err := s.St.List(ctx, n)
	if errors.Is(err, store.ErrNoList) || err == nil && l.Kind != store.ListPlaylist {
		res.Status, res.Failed, res.Message = "failed", len(songs), ErrNoList.Error()
		return res
	}
	if err != nil {
		res.Status, res.Failed, res.Message = "failed", len(songs), err.Error()
		return res
	}
	items := make([]store.ListItem, 0, len(songs))
	var firstErr error
	for _, sg := range songs {
		it, ierr := s.item(ctx, sg)
		if ierr != nil {
			res.Failed++
			if firstErr == nil {
				firstErr = ierr
			}
			continue
		}
		items = append(items, it)
	}
	if len(items) == 0 {
		if res.Failed > 0 {
			res.Status = "failed"
			res.Message = firstErr.Error()
		}
		return res
	}
	added, unchanged, err := s.St.AddListItemsCounted(ctx, n, items)
	if added > 0 {
		s.refreshRandomRule(ctx, id)
	}
	if errors.Is(err, store.ErrListFull) {
		res.Added, res.Unchanged = added, unchanged
		res.Failed += len(items) - added - unchanged
		return finalizeBatchTarget(res, err)
	}
	if err != nil {
		res.Status, res.Failed, res.Message = "failed", len(songs), err.Error()
		return res
	}
	res.Added = added
	res.Unchanged = unchanged
	return finalizeBatchTarget(res, firstErr)
}

func (s *Service) writeRemotePlaylistBatch(ctx context.Context, id string, songs []Song) BatchWriteTarget {
	res := BatchWriteTarget{ID: id, Name: s.playlistLocation(id), Status: "unchanged"}
	if s.local() && !strings.Contains(id, "~") {
		res.Status, res.Failed, res.Message = "failed", len(songs), ErrNoList.Error()
		return res
	}
	r, raw, err := s.listOn(ctx, id)
	if err != nil {
		res.Status, res.Failed, res.Message = "failed", len(songs), err.Error()
		return res
	}
	res.Name = r.Name()
	var firstErr error
	note := func(err error) {
		if firstErr == nil {
			firstErr = batchErr(err)
		}
	}
	// 先解析本地副本及转存任务，不能拿着写入锁等待转存回写同一歌单。
	adder, bulk := r.(library.PlaylistAdder)
	// 不同引用可能映射到同一首远端歌曲。只有成功写入，后续引用才算已存在。
	pendingCount := make(map[string]int)
	var pending []string
	for i, sg := range songs {
		if ctx.Err() != nil {
			res.Failed += len(songs) - i
			note(ctx.Err())
			break
		}
		guid, err := s.remoteCopy(ctx, r, raw, sg, true)
		changed := false
		if err == nil {
			if bulk {
				if pendingCount[guid] == 0 {
					pending = append(pending, guid)
				}
				pendingCount[guid]++
				continue
			}
			changed, err = s.putRemote(ctx, r, raw, guid, true)
		}
		switch {
		case errors.Is(err, ErrQueued):
			res.Queued++
		case err != nil:
			res.Failed++
			note(err)
		case changed:
			res.Added++
		default:
			res.Unchanged++
		}
	}
	if len(pending) > 0 {
		err := s.addMissing(ctx, r, adder, raw, pending, pendingCount, &res)
		if err != nil {
			note(err)
		}
	}
	if res.Added > 0 {
		s.refreshRandomRule(ctx, id)
	}
	return finalizeBatchTarget(res, firstErr)
}

// addMissing checks membership and writes under one lock. Only a confirmed
// prefix can make aliases of pending songs count as already present.
func (s *Service) addMissing(ctx context.Context, r library.Server, adder library.PlaylistAdder, raw string, pending []string, counts map[string]int, res *BatchWriteTarget) error {
	// 任何提前退出时，未获确认的引用均不能计为已存在。
	remaining := 0
	for _, n := range counts {
		remaining += n
	}
	defer func() { res.Failed += remaining }()
	unlock, err := s.lockPlaylist(ctx, r.Kind()+"~"+raw)
	if err != nil {
		return err
	}
	defer unlock()
	held, err := r.PlaylistSongs(ctx, raw)
	if err != nil {
		return err
	}
	have := make(map[string]bool, len(held))
	for _, song := range held {
		have[song.GUID] = true
	}
	missing := pending[:0]
	for _, guid := range pending {
		if have[guid] {
			res.Unchanged += counts[guid]
			remaining -= counts[guid]
		} else {
			missing = append(missing, guid)
		}
	}
	if len(missing) == 0 {
		return nil
	}
	if err := ctx.Err(); err != nil {
		return err
	}
	added, err := adder.AddToPlaylist(ctx, raw, missing)
	added = min(max(added, 0), len(missing))
	res.Added += added
	for _, guid := range missing[:added] {
		res.Unchanged += counts[guid] - 1
		remaining -= counts[guid]
	}
	if err == nil && added < len(missing) {
		return errors.New("曲库没有确认全部写入，请刷新后重试")
	}
	return err
}

// errBatchSlow: the playlist's server took too long for the rest of a batch.
var errBatchSlow = errors.New("曲库响应太慢，剩下的没来得及加入，可以稍后再加一次")

func batchErr(err error) error {
	if errors.Is(err, context.DeadlineExceeded) || errors.Is(err, context.Canceled) {
		return errBatchSlow
	}
	return err
}

func finalizeBatchTarget(res BatchWriteTarget, firstErr error) BatchWriteTarget {
	if res.Failed > 0 {
		res.Status = "failed"
		var parts []string
		if res.Added > 0 {
			parts = append(parts, fmt.Sprintf("新增 %d 首", res.Added))
		}
		if res.Unchanged > 0 {
			parts = append(parts, fmt.Sprintf("%d 首已在歌单", res.Unchanged))
		}
		if res.Queued > 0 {
			parts = append(parts, fmt.Sprintf("%d 首正在转存", res.Queued))
		}
		tail := fmt.Sprintf("%d 首未加入", res.Failed)
		if firstErr != nil {
			tail += "：" + firstErr.Error()
		}
		res.Message = strings.Join(append(parts, tail), "，")
		return res
	}
	var parts []string
	if res.Added > 0 {
		parts = append(parts, fmt.Sprintf("新增 %d 首", res.Added))
	}
	if res.Queued > 0 {
		parts = append(parts, fmt.Sprintf("%d 首正在转存，完成后自动同步", res.Queued))
	}
	if res.Unchanged > 0 {
		parts = append(parts, fmt.Sprintf("%d 首已在歌单中", res.Unchanged))
	}
	switch {
	case res.Added > 0:
		res.Status = "changed"
	case res.Queued > 0:
		res.Status = "queued"
	default:
		res.Status = "unchanged"
	}
	res.Message = strings.Join(parts, "，")
	return res
}
