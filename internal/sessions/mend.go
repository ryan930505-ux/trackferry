package sessions

import (
	"context"

	"trackferry/internal/playlist"
)

// heal 在曲库变过之后，把换了编号的歌按原来的路径找回来，每一版曲库只做一次。
// 找不回的留在原位，由接口标成放不了。用到会话的地方都先走这里，看到的才一致。
func (s *Service) heal(ctx context.Context, e *session) {
	if s.lib == nil {
		return
	}
	view := s.lib.Snapshot()
	if e.checked == view.Version() {
		return
	}
	has := func(id int64) bool { _, ok := view.Track(id); return ok }
	if gone := e.list.Missing(has); len(gone) > 0 {
		to, err := s.st.MovedTracks(ctx, gone)
		if err != nil {
			s.log.Warn("播放列表　没能找回换了编号的歌，下次再试", "原因", err)
			return
		}
		for was, now := range to {
			if !has(now) { // 刚写进数据库，曲库还没换到这一版
				delete(to, was)
			}
		}
		if len(to) > 0 {
			e.list.Relink(to)
			e.listNew = true
			s.later(e, listDelay)
		}
	}
	e.checked = view.Version()
}

// Mend 在曲库变过之后，看这份会话还剩多少能放的：没手动改过的列表，按路径找回后仍有一半以上不在，
// 就用 again 按来源重新展开，从当前这首接着放。每一版曲库只问一次。
//
// again 可能要等外面的服务器，所以不占着会话；等的时候列表被改过就不换，留给下一版。
// 展开出来的还不如现在剩的多（比如服务器连不上），也不换。
func (s *Service) Mend(ctx context.Context, owner Owner, id string, again func(Origin) (listed, auto []playlist.Song)) error {
	var from Origin
	var rev uint64
	left, half := 0, false
	if err := s.with(ctx, owner, id, func(e *session) {
		if s.lib == nil || e.origin.Source == nil && !e.origin.Follow {
			return
		}
		view := s.lib.Snapshot()
		if e.asked == view.Version() {
			return
		}
		e.asked = view.Version()
		gone := len(e.list.Missing(func(id int64) bool { _, ok := view.Track(id); return ok }))
		from, rev, left, half = e.origin, e.list.Rev(), e.list.Len()-gone, 2*gone > e.list.Len()
	}); err != nil || !half {
		return err
	}
	listed, auto := again(from)
	if len(listed)+len(auto) <= left {
		return nil
	}
	return s.with(ctx, owner, id, func(e *session) {
		if e.list.Rev() != rev {
			return
		}
		if err := e.list.Renew(listed, auto); err != nil {
			s.log.Warn("播放列表　没能按来源重新展开", "原因", err)
			return
		}
		e.listNew = true
		s.later(e, listDelay)
	})
}
