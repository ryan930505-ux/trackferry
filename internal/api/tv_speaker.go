package api

import (
	"context"
	"errors"
	"net/http"
	"strings"
	"time"

	"trackferry/internal/live"
	"trackferry/internal/playlist"
	"trackferry/internal/sessions"
	"trackferry/internal/store"
	"trackferry/internal/takeover"
	"trackferry/internal/tv"
)

func (s *Server) speakerPlayback(id string, runID int64) (live.Flow, store.TakeoverRun, bool) {
	flows := s.Live.Flows()
	for i := len(flows) - 1; i >= 0; i-- {
		f := flows[i]
		run, ok := f.Run.(store.TakeoverRun)
		if f.DeviceID != id || f.Done || !ok || run.Song == nil {
			continue
		}
		if runID != 0 && run.ID != runID {
			break
		}
		return f, run, true
	}
	return live.Flow{}, store.TakeoverRun{}, false
}

// speakerClockFresh bounds how old the runner's clock may be: it is read every few seconds.
const speakerClockFresh = 15 * time.Second

func (s *Server) speakerSnapshot(w http.ResponseWriter, r *http.Request) {
	d, ok := s.target(w, r)
	if !ok {
		return
	}
	f, run, ok := s.speakerPlayback(d.DeviceID, 0)
	if !ok || f.Player == nil || (run.Song.TrackID == 0 && run.Song.Online == "") || (f.Player.Phase != "paused" && (!f.Player.Ours || f.Player.Phase != "playing")) {
		writeError(w, 409, "no_song", "小爱当前没有可接续的歌")
		return
	}
	current := playedItem(run.Song)
	var queued []takeover.Item
	var index int
	var c takeover.Continuation
	// A list too long to send is not even copied: this is asked for every few seconds.
	q := s.Dispatcher.Queue(d.DeviceID)
	long := q != nil && q.Total > tv.MaxQueue
	if !long {
		queued, index, c = s.Dispatcher.SnapshotContinuation(d.DeviceID, current)
		long = len(queued) > tv.MaxQueue // with the songs asked for by hand
	}
	pos, ok := speakerPosition(w, f, run)
	if !ok {
		return
	}
	if !long {
		writeListJSON(w, r, len(queued), s.handoffBody(r, d.DeviceID, run.ID, refsOf(queued), index, pos, c))
		return
	}
	c = s.Dispatcher.Scope(d.DeviceID)
	items, index := refsOf([]takeover.Item{current}), 0
	song := s.tvMetadata(items)[0]
	relay := r.URL.Query().Get("relay") == "1"
	if !relay {
		// The released apps take what is in the list for all of it and would go on with that one
		// song. So it is told beside an empty list: Windows shows it from there, and neither
		// Windows nor Android moves it elsewhere.
		items, index = []tv.Ref{}, -1
	}
	body := s.handoffBody(r, d.DeviceID, run.ID, items, index, pos, c)
	body["whole"] = false
	if !relay {
		if song.DurationMS == 0 {
			song.DurationMS = run.Song.DurationMS
		}
		body["current"] = song
	}
	writeJSON(w, 200, body)
}

// handoffBody is what a speaker plays, to go on elsewhere. tracks: the same queue with what the
// page needs to play it itself.
func (s *Server) handoffBody(r *http.Request, dev string, runID int64, items []tv.Ref, index int, pos int64, c takeover.Continuation) map[string]any {
	return map[string]any{"run_id": runID, "items": items, "tracks": s.tvMetadata(items), "index": index, "position_ms": pos, "mode": s.Dispatcher.PlayMode(r.Context(), dev), "list": c.List, "drift": c.Drift, "playlist_id": c.PlaylistID, "session_ms": c.SessionMS}
}

func playedItem(song *store.Song) takeover.Item {
	if song.TrackID != 0 {
		return takeover.Item{ID: song.TrackID}
	}
	return takeover.Item{Online: song.Online, Title: song.Title, Artist: song.Artist}
}

func refsOf(items []takeover.Item) []tv.Ref {
	out := make([]tv.Ref, len(items))
	for i, it := range items {
		out[i] = tv.Ref{ID: it.ID, Online: it.Online, Title: it.Title, Artist: it.Artist}
	}
	return out
}

// speakerPosition is where the song on a speaker is now; it answers the request when that is
// not known.
func speakerPosition(w http.ResponseWriter, f live.Flow, run store.TakeoverRun) (int64, bool) {
	// Elapsed is the runner's own clock at AtMS, not a guess: it runs on from there while the
	// song plays. A clock that has not been read for long belongs to a runner that is stuck, and
	// a position taken from it would be wrong; the page asks again instead.
	pos := f.Player.Elapsed
	if f.Player.Phase == "playing" && !f.Player.Held {
		since := time.Now().UnixMilli() - f.Player.AtMS
		if since > speakerClockFresh.Milliseconds() {
			writeError(w, 409, "stale_clock", "小爱的进度暂时读不到，稍后再试")
			return 0, false
		}
		pos += max(0, since)
	}
	if run.Song.DurationMS > 0 {
		pos = min(pos, max(0, run.Song.DurationMS-100))
	}
	return max(0, pos), true
}

// relayed names what another output plays, for a list too long to go through the page: it is
// read here and handed on as it stands. Run, or revision and entry, say which song the page saw.
type relayed struct {
	Output   string  `json:"output"`  // a speaker, or tv:<id>
	Session  string  `json:"session"` // instead of output: a play session of the device that asks
	RunID    int64   `json:"run_id"`
	Revision string  `json:"revision"`
	Entry    string  `json:"entry"`
	Swap     *tv.Ref `json:"swap"` // another copy of the song that is on, to play in its place
}

// relay reads the list of from and where it stands.
func (s *Server) relay(w http.ResponseWriter, r *http.Request, from relayed) (items []takeover.Item, index int, ok bool) {
	if from.Session != "" {
		if items, index, ok = s.sessionItems(w, r, from.Session); !ok {
			return
		}
	} else if id, isTV := strings.CutPrefix(from.Output, "tv:"); isTV {
		p, online := s.Remote.State(id, true)
		if !online || len(p.Queue) == 0 || len(p.Queue) != p.Count || p.Index >= len(p.Queue) {
			writeError(w, 409, "offline", tv.ErrOffline.Error())
			return
		}
		if p.Revision != from.Revision || p.Entry != from.Entry {
			writeError(w, 409, "moved", tv.ErrMoved.Error())
			return
		}
		items, index = make([]takeover.Item, len(p.Queue)), p.Index
		for i, x := range p.Queue {
			items[i] = takeover.Item{ID: x.ID, Online: x.Online, Title: x.Title, Artist: x.Artist}
		}
	} else {
		_, run, on := s.speakerPlayback(from.Output, from.RunID)
		if !on || from.RunID == 0 || run.Song.TrackID == 0 && run.Song.Online == "" {
			writeError(w, 409, "moved", tv.ErrMoved.Error())
			return
		}
		items, index = s.Dispatcher.Snapshot(from.Output, playedItem(run.Song))
	}
	if x := from.Swap; x != nil {
		if !validTVRefs([]tv.Ref{*x}) || x.ID == 0 && !strings.Contains(x.Online, ":") {
			writeError(w, 400, "bad_track", "队列中有无法识别的曲目")
			return
		}
		items[index] = takeover.Item{ID: x.ID, Online: x.Online, Title: x.Title, Artist: x.Artist}
	}
	return items, index, true
}

// sessionItems is the round of a play session that is on, in the order it plays.
func (s *Server) sessionItems(w http.ResponseWriter, r *http.Request, id string) (items []takeover.Item, index int, ok bool) {
	owner, ok := s.sessionOwner(w, r)
	if !ok {
		return nil, 0, false
	}
	if err := s.mendSession(r, owner, id); err != nil {
		sessionError(w, err)
		return nil, 0, false
	}
	index = -1
	if err := s.Sessions.View(r.Context(), owner, id, func(now sessions.State, l *playlist.List) {
		if now.Current.Slot >= 0 {
			index = now.Current.Index
		}
		items = make([]takeover.Item, 0, l.Len())
		for _, e := range l.Page(0, l.Len()) {
			it := takeover.Item{ID: e.Song.ID}
			if o := e.Song.Online; o != nil {
				it = takeover.Item{Online: o.Key, Title: o.Title, Artist: o.Artist}
			}
			items = append(items, it)
		}
	}); err != nil {
		sessionError(w, err)
		return nil, 0, false
	}
	if index < 0 || index >= len(items) {
		writeError(w, http.StatusConflict, "moved", tv.ErrMoved.Error())
		return nil, 0, false
	}
	return items, index, true
}

func (s *Server) speakerPauseRun(w http.ResponseWriter, r *http.Request) {
	d, ok := s.target(w, r)
	if !ok {
		return
	}
	var req struct {
		RunID int64 `json:"run_id"`
	}
	if !readJSON(w, r, &req) {
		return
	}
	if !s.requireHomeControl(w, r) {
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 6*time.Second)
	defer cancel()
	if err := s.Engine.PauseRun(ctx, d.DeviceID, d.Hardware, req.RunID); errors.Is(err, takeover.ErrSeekMoved) {
		writeError(w, 409, "moved", "小爱已经换歌，保留当前播放")
		return
	} else if err != nil {
		writeError(w, 502, "not_done", "小爱没有确认暂停")
		return
	}
	w.WriteHeader(204)
}

func (s *Server) speakerReceive(w http.ResponseWriter, r *http.Request) {
	d, ok := s.target(w, r)
	if !ok {
		return
	}
	var req struct {
		TrackIDs   []int64  `json:"track_ids"` // library songs only, as before
		Items      []tv.Ref `json:"items"`
		Index      int      `json:"index"`
		Position   int64    `json:"position_ms"`
		Drift      *bool    `json:"drift"`
		Mode       string   `json:"mode"`
		List       string   `json:"list"`
		PlaylistID string   `json:"playlist_id"`
		SessionMS  int64    `json:"session_ms"`
		From       *relayed `json:"from"` // what another output plays, instead of items
	}
	if !tvJSON(w, r, &req) {
		return
	}
	items := make([]takeover.Item, 0, len(req.Items)+len(req.TrackIDs))
	for _, ref := range req.Items {
		items = append(items, takeover.Item{ID: ref.ID, Online: ref.Online, Title: ref.Title, Artist: ref.Artist})
	}
	if len(req.Items) == 0 {
		for _, id := range req.TrackIDs {
			items = append(items, takeover.Item{ID: id})
		}
	}
	check := items
	if req.From != nil {
		if len(items) != 0 {
			writeError(w, 400, "bad_queue", "每次只发送一个队列")
			return
		}
		if items, req.Index, ok = s.relay(w, r, *req.From); !ok {
			return
		}
		check = items[req.Index : req.Index+1] // the rest was taken from here
	}
	if req.Index < 0 || req.Index >= len(items) || req.From == nil && len(items) > tv.MaxQueue || req.Position < 0 || req.Position > (7*24*time.Hour).Milliseconds() || len(req.List) > 300 || len(req.PlaylistID) > 512 ||
		req.Mode != "" && req.Mode != takeover.ModeLoop && req.Mode != takeover.ModeShuffle && req.Mode != takeover.ModeOne && req.Mode != takeover.ModeOrder {
		writeError(w, 400, "bad_queue", "队列或进度无效")
		return
	}
	for _, it := range check {
		if it.ID < 0 {
			writeError(w, 400, "bad_queue", "队列里有无法识别的曲目")
			return
		} else if it.ID > 0 {
			if _, ok := s.Library.Track(it.ID); !ok {
				writeError(w, 404, "no_track", "队列中有曲目已离开曲库")
				return
			}
		} else if it.Online == "" || len(it.Online) > 512 || len(it.Title) > 300 || len(it.Artist) > 300 {
			writeError(w, 400, "bad_queue", "队列里有一首歌说不清是哪首")
			return
		}
	}
	if !s.requireHomeControl(w, r) {
		return
	}
	me, had := s.who(r), s.Dispatcher.By(d.DeviceID)
	drift := len(items) == 1
	if req.Drift != nil {
		drift = *req.Drift
	}
	run, err := s.Dispatcher.ReceiveContinuation(r.Context(), d, items, req.Index, time.Duration(req.Position)*time.Millisecond,
		takeover.Continuation{Drift: drift, Mode: req.Mode, List: req.List, PlaylistID: req.PlaylistID, SessionMS: req.SessionMS})
	if err != nil {
		writeError(w, 409, "cannot_handoff", err.Error())
		return
	}
	s.confirmSpeakerHandoff(w, r, d, run, me, had)
}

func (s *Server) confirmSpeakerHandoff(w http.ResponseWriter, r *http.Request, d store.Device, run store.TakeoverRun, me, had string) {
	confirmed := false
	defer func() {
		if !confirmed {
			s.Engine.CancelRun(d.DeviceID, run.ID)
		}
	}()
	ctx, cancel := context.WithTimeout(r.Context(), 18*time.Second)
	defer cancel()
	tick := time.NewTicker(230 * time.Millisecond)
	defer tick.Stop()
	for {
		if !s.Engine.IsRun(d.DeviceID, run.ID) {
			writeError(w, 409, "unconfirmed", "音箱未确认本次接力，源设备继续播放")
			return
		}
		f, cur, ok := s.speakerPlayback(d.DeviceID, run.ID)
		if ok && f.Player != nil && f.Player.Phase == "playing" && f.Player.Ours {
			for _, step := range cur.Steps {
				if step.Step == takeover.StepConfirmed && step.OK && ctx.Err() == nil {
					if !s.requireHomeControl(w, r) {
						return
					}
					confirmed = true
					s.Dispatcher.Tag(d.DeviceID, me)
					writeJSON(w, 200, map[string]any{"run_id": run.ID, "took": took(me, had), "confirmed": true})
					return
				}
			}
		}
		select {
		case <-tick.C:
		case <-ctx.Done():
			writeError(w, 504, "unconfirmed", "音箱没有确认播放，源设备继续播放")
			return
		}
	}
}
