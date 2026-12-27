package api

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"time"

	"trackferry/internal/cast"
	"trackferry/internal/listrules"
	"trackferry/internal/store"
	"trackferry/internal/tv"
)

type tvDeviceKey struct{}

// Snapshots carry track IDs; larger catalogs still fit beneath this separate body limit.
func tvJSON(w http.ResponseWriter, r *http.Request, v any) bool {
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 2<<20))
	dec.DisallowUnknownFields()
	if err := dec.Decode(v); err != nil {
		writeError(w, 400, "bad_json", "电视播放数据无效或过大")
		return false
	}
	return true
}

func (s *Server) tvSync(w http.ResponseWriter, r *http.Request) {
	id, _ := r.Context().Value(tvDeviceKey{}).(string)
	var h tv.Heartbeat
	if !tvJSON(w, r, &h) {
		return
	}
	p := h.Playback
	if len(h.Epoch) == 0 || len(h.Epoch) > 80 || h.Sequence < 1 || len(p.Revision) > 80 || len(p.Entry) > 150 || len(p.List) > 300 || len(p.PlaylistID) > 512 ||
		p.Position < 0 || p.Duration < 0 || p.Count < 0 || p.Count > tv.MaxQueue || p.Index < 0 || (p.Count > 0 && p.Index >= p.Count) ||
		(p.Queue != nil && len(p.Queue) != p.Count) || !slices.Contains([]string{"idle", "paused", "buffering", "playing", "ended", "error"}, p.Phase) ||
		!validTVRefs(p.Queue) || !validTVRefs([]tv.Ref{p.Current}) ||
		(h.Result != nil && (len(h.Result.ID) > 30 || len(h.Result.Message) > 400 || !slices.Contains([]string{"done", "failed"}, h.Result.State))) {
		writeError(w, 400, "bad_report", "电视播放状态无效")
		return
	}
	update := s.Remote.Sync(id, h)
	if update.PlaybackNew && s.Lists != nil && p.PlaylistID != "" && p.SessionMS > 0 && (p.Phase == "playing" || p.Phase == "paused" || p.Phase == "ended") {
		s.recordTVProgress(r.Context(), p)
	}
	if update.ResultNew {
		s.Log.Info("电视　操作回报", "指令", h.Result.ID, "结果", h.Result.State, "播放", p.Phase, "队列长度", p.Count)
	}
	writeJSON(w, 200, update)
}

func (s *Server) recordTVProgress(ctx context.Context, p tv.Playback) {
	_ = s.Lists.RecordPlaylistProgress(ctx, p.PlaylistID, store.PlaylistProgress{
		TrackID: p.Current.ID, Online: p.Current.Online, Position: p.Position, Finished: p.Phase == "ended", SessionMS: p.SessionMS, SampleMS: time.Now().UnixMilli(),
	})
}

func validTVRefs(refs []tv.Ref) bool {
	for _, x := range refs {
		if x.ID < 0 || len(x.Online) > 200 || len(x.Title) > 400 || len(x.Artist) > 400 {
			return false
		}
	}
	return true
}

type tvOutput struct {
	store.TVDevice
	Kind     string      `json:"kind,omitempty"` // dlna | chromecast; "" for a TrackFerry TV
	Online   bool        `json:"online"`
	Playback tv.Playback `json:"playback"`
}

func (s *Server) tvOutputs(w http.ResponseWriter, r *http.Request) {
	var devs []store.TVDevice
	var prompt *tv.PairPrompt
	if s.TV != nil {
		var err error
		if devs, err = s.Store.TVs(r.Context()); err != nil {
			tvError(w, err)
			return
		}
		prompt = s.TV.Prompt()
	}
	out := make([]tvOutput, 0, len(devs))
	for _, d := range devs {
		p, online := s.Remote.State(d.ID, false)
		out = append(out, tvOutput{TVDevice: d, Online: online, Playback: p})
	}
	if s.Cast != nil {
		for _, d := range s.Cast.On() {
			p, online := s.Remote.State(d.ID, false)
			out = append(out, tvOutput{TVDevice: store.TVDevice{ID: d.ID, Name: d.Name}, Kind: d.Kind, Online: online, Playback: p})
		}
	}
	writeJSON(w, 200, map[string]any{"devices": out, "now_ms": time.Now().UnixMilli(), "pairing": prompt})
}

// stretchBefore and stretchMost are how much of a long list a client gets that knows only whole
// lists: some songs before the one that is on, and all of them together.
const (
	stretchBefore = 20
	stretchMost   = 200
)

// stretch makes p a list of its own out of the songs around the one that is on. Where it begins
// goes into the revision, which a client sends back as it got it along with a place in the list:
// unstretch then finds the very song, wherever the stretch of a later answer begins.
func stretch(p tv.Playback) tv.Playback {
	from := min(max(p.Index-stretchBefore, 0), max(len(p.Queue)-stretchMost, 0))
	p.Queue = p.Queue[from:min(from+stretchMost, len(p.Queue))]
	p.Index, p.Count, p.Revision = p.Index-from, len(p.Queue), p.Revision+"@"+strconv.Itoa(from)
	return p
}

// unstretch puts a command for a stretch into terms of the whole list; false: no such place.
func unstretch(c *tv.Command) bool {
	revision, at, ok := strings.Cut(c.Revision, "@")
	if !ok {
		return true
	}
	from, err := strconv.Atoi(at)
	if err != nil || from < 0 || c.Index < 0 || c.Index >= stretchMost {
		return false
	}
	c.Revision = revision
	if c.Action == "jump" || c.Action == "remove" {
		c.Index += from
	}
	return true
}

func (s *Server) tvSnapshot(w http.ResponseWriter, r *http.Request) { s.outputSnapshot(w, r, false) }

// outputSnapshot tells what an output plays. app: a list too long is answered with a stretch of
// it, for the apps, which know nothing of pages.
func (s *Server) outputSnapshot(w http.ResponseWriter, r *http.Request, app bool) {
	p, ok := s.Remote.State(r.PathValue("id"), true)
	if !ok {
		writeError(w, 409, "offline", tv.ErrOffline.Error())
		return
	}
	q := r.URL.Query()
	if q.Has("from") { // one page of the list, as it stands on the device
		queue := p.Queue
		from, _ := strconv.Atoi(q.Get("from"))
		from = min(max(from, 0), len(queue))
		p.Queue = nil
		writeJSON(w, 200, map[string]any{"playback": p, "from": from, "items": s.tvMetadata(queue[from:min(from+listrules.Page, len(queue))])})
		return
	}
	if len(p.Queue) > tv.MaxQueue {
		if q.Get("relay") != "1" {
			if !app {
				checkQueue(w, len(p.Queue))
				return
			}
			p = stretch(p)
			writeJSON(w, 200, map[string]any{"playback": p, "items": s.tvMetadata(p.Queue), "whole": false})
			return
		}
		p.Queue = nil
		writeJSON(w, 200, map[string]any{"playback": p, "items": s.tvMetadata([]tv.Ref{p.Current}), "whole": false})
		return
	}
	rows := s.tvMetadata(p.Queue)
	writeListJSON(w, r, len(rows), map[string]any{"playback": p, "items": rows})
}

func (s *Server) tvMetadata(refs []tv.Ref) []tvTrack {
	rows := make([]tvTrack, 0, len(refs))
	for _, ref := range refs {
		if t, ok := s.Library.Track(ref.ID); ok && ref.ID > 0 {
			rows = append(rows, tvTrackFrom(t))
			continue
		}
		rows = append(rows, tvTrack{ID: ref.ID, Online: ref.Online, Title: ref.Title, Artist: ref.Artist})
	}
	return rows
}

type tvCommandRequest struct {
	tv.Command
	Wait      bool     `json:"wait_for_confirmation"`
	Source    string   `json:"source"`
	SourceID  string   `json:"source_id"`
	Name      string   `json:"name"`
	TrackID   int64    `json:"track_id"`
	Ref       string   `json:"ref"` // the song of a list to begin with, when it is not in the library
	FromStart bool     `json:"from_start"`
	Only      string   `json:"only"`
	Order     string   `json:"order"`
	Picks     []int64  `json:"track_ids"`
	From      *relayed `json:"from"` // load what another output plays, instead of items
}

func (s *Server) tvCommand(w http.ResponseWriter, r *http.Request) {
	var req tvCommandRequest
	if !tvJSON(w, r, &req) {
		return
	}
	c := req.Command
	if len(c.Items) > tv.MaxQueue || !validTVRefs(c.Items) || c.Position < 0 || c.Position > (7*24*time.Hour).Milliseconds() ||
		len(c.Revision) > 80 || len(c.Entry) > 150 || len(c.List) > 300 || len(c.PlaylistID) > 512 || !slices.Contains([]string{"", "loop", "shuffle", "one", "order"}, c.Mode) ||
		!slices.Contains([]string{"play", "pause", "stop", "next", "previous", "seek", "jump", "mode", "remove", "load", "insert", "volume"}, c.Action) ||
		c.Action == "volume" && (c.Volume == nil || *c.Volume < 0 || *c.Volume > 100) {
		writeError(w, 400, "bad_command", "播放指令无效")
		return
	}
	id := r.PathValue("id")
	kept := cast.Is(id) // this server plays it on the device: the list never leaves here
	if kept && !unstretch(&c) {
		writeError(w, 400, "bad_command", "播放指令无效")
		return
	}
	if req.From != nil {
		if c.Action != "load" || len(c.Items) != 0 || req.Source != "" {
			writeError(w, 400, "bad_command", "每次只发送一个队列")
			return
		}
		items, index, ok := s.relay(w, r, *req.From)
		if !ok {
			return
		}
		if !kept && len(items) > tv.MaxQueue {
			if req.From.Session == "" {
				writeError(w, 400, "large_queue", "队列超过电视支持的长度")
				return
			}
			// 电视自己存列表，装不下整份：从正在放的那首起能带多少带多少，快到末尾时往前补
			at := min(index, len(items)-tv.MaxQueue)
			items, index = items[at:at+tv.MaxQueue], index-at
		}
		c.Items, c.Index = refsOf(items), index
	}
	if req.Source != "" {
		if c.Action != "load" || len(c.Items) != 0 {
			writeError(w, 400, "bad_command", "每次只发送一个队列")
			return
		}
		list, songs, ok := s.collectSongs(w, r, req.Source, req.SourceID, req.Name, req.Picks, req.Only, req.Order, kept)
		if !ok {
			return
		}
		drift := req.Source == "picks" && strings.TrimSpace(req.Name) == ""
		c.Drift, c.List = &drift, list
		key, rules := s.playlistScope(r, req.Source, req.SourceID, req.Only)
		if rules.Ordered || req.Source == "folder" && req.FromStart {
			c.Mode = "order"
		} else if req.Source == "library_random" {
			c.Mode = "shuffle"
		}
		if rules.Remember {
			c.PlaylistID, c.SessionMS = key, time.Now().UnixMilli()
		}
		at, found := startOf(songs, req.Ref, req.TrackID)
		switch {
		case !found:
			c.Index = -1
		case at >= 0:
			c.Index = at
		case req.FromStart && req.Source == "folder":
			c.Index, c.Position = 0, 0
		case c.Position == 0 && c.Index == 0:
			if idx, savedPos, ok := resumeStart(songs, s.resumeOf(r.Context(), key, rules, songs)); ok {
				c.Index, c.Position = idx, savedPos
			}
		}
		if !kept && len(songs) > tv.MaxQueue {
			writeError(w, 400, "large_queue", "队列超过电视支持的长度")
			return
		}
		c.Items = make([]tv.Ref, 0, len(songs))
		for _, x := range songs {
			c.Items = append(c.Items, tv.Ref{ID: x.ID, Online: x.Online, Title: x.Title, Artist: x.Artist})
		}
	}
	if req.Source == "" && req.From == nil && c.Action == "load" {
		if c.Drift == nil {
			legacy := len(c.Items) == 1
			c.Drift = &legacy
		}
		if *c.Drift && len(c.Items) == 1 && c.Index == 0 {
			for _, id := range s.withRandom(c.Items[0].ID)[1:] {
				c.Items = append(c.Items, tv.Ref{ID: id})
			}
		}
	}
	if c.Action == "load" || c.Action == "insert" {
		if len(c.Items) == 0 || c.Action == "load" && (c.Index < 0 || c.Index >= len(c.Items)) || c.Action == "insert" && (len(c.Items) != 1 || c.QueueMode != "next" && c.QueueMode != "last") {
			writeError(w, 409, "bad_queue", "没有可播放的队列，或选中的曲目已移走")
			return
		}
		check := c.Items
		if req.Source != "" || req.From != nil { // taken from here just now
			check = c.Items[c.Index : c.Index+1]
		}
		for _, song := range check {
			if song.ID > 0 {
				if _, ok := s.Library.Track(song.ID); !ok {
					writeError(w, 404, "no_track", "队列中有曲目已离开曲库")
					return
				}
			} else if !strings.Contains(song.Online, ":") {
				writeError(w, 400, "bad_track", "队列中有无法识别的曲目")
				return
			}
		}
	}
	if !s.requireHomeControl(w, r) {
		return
	}
	result, err := s.Remote.Submit(id, c)
	if errors.Is(err, tv.ErrOffline) || errors.Is(err, tv.ErrMoved) {
		writeError(w, 409, "tv_unavailable", err.Error())
		return
	}
	s.Log.Info("电视　接收操作", "指令", result.ID, "动作", c.Action, "曲目数", len(c.Items))
	if req.Wait {
		s.confirmTVHandoff(w, r, id, result.ID)
		return
	}
	writeJSON(w, 202, result)
}

func (s *Server) tvCommandStatus(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, 200, s.Remote.Status(r.PathValue("id"), r.PathValue("command")))
}

func (s *Server) tvCommandCancel(w http.ResponseWriter, r *http.Request) {
	s.Remote.Cancel(r.PathValue("id"), r.PathValue("command"))
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) tvResolve(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Items []tv.Ref `json:"items"`
	}
	if !tvJSON(w, r, &req) {
		return
	}
	if len(req.Items) > tv.MaxQueue || !validTVRefs(req.Items) {
		writeError(w, 400, "bad_queue", "队列无效")
		return
	}
	writeListJSON(w, r, len(req.Items), map[string]any{"tracks": s.tvMetadata(req.Items)})
}

func (s *Server) tvPending(w http.ResponseWriter, r *http.Request) {
	id, _ := r.Context().Value(tvDeviceKey{}).(string)
	result := s.Remote.Status(id, r.URL.Query().Get("command"))
	writeJSON(w, 200, map[string]bool{"pending": result.State == "pending"})
}
