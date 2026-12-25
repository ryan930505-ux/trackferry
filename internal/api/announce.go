package api

import (
	"cmp"
	"context"
	"crypto/rand"
	"encoding/hex"
	"errors"
	"io"
	"net/http"
	"slices"
	"strconv"
	"sync"
	"time"

	"trackferry/internal/logx"
	"trackferry/internal/store"
	"trackferry/internal/stream"
	"trackferry/internal/takeover"
	"trackferry/internal/voice"
	"trackferry/internal/xiaomi"
)

// How an announcement stands on one speaker.
const (
	announceWaiting   = "waiting"
	announcePlaying   = "playing"
	announceDone      = "done"
	announceFailed    = "failed"
	announceCancelled = "cancelled"
)

const (
	announceKeep = 10 * time.Minute // how long the result of one can be asked for
	announceMost = 8                // at once
	announceWait = 90 * time.Second // for speakers that are busy, besides the recording itself
	clipLate     = 1200 * time.Millisecond
)

type announceTarget struct {
	DeviceID string `json:"device_id"`
	Name     string `json:"name"`
	State    string `json:"state"`
	Detail   string `json:"detail,omitempty"`
	Resumed  bool   `json:"resumed"` // the song that was on goes on
}

type announceJob struct {
	id      string
	owner   int64 // pushOwner: the push token
	began   time.Time
	length  time.Duration
	cancel  context.CancelFunc
	targets []announceTarget
	left    int
}

type announceJobs struct {
	sync.Mutex
	jobs map[string]*announceJob
}

type announceView struct {
	ID       string           `json:"id"`
	Done     bool             `json:"done"`
	LengthMS int64            `json:"length_ms"`
	Targets  []announceTarget `json:"targets"`
}

func (j *announceJob) view() announceView {
	return announceView{j.id, j.left == 0, j.length.Milliseconds(), slices.Clone(j.targets)}
}

func (a *announceJobs) find(id string, owner int64, any bool) *announceJob {
	if j := a.jobs[id]; j != nil && (any || j.owner == owner) {
		return j
	}
	return nil
}

// leads folds the second speaker of a stereo pair into the one that plays for both.
func (s *Server) leads(ctx context.Context) (folded map[string]string, names map[string]string) {
	folded, names = map[string]string{}, map[string]string{}
	pairs, err := s.Store.StereoPairs(ctx)
	if err != nil {
		return
	}
	for _, p := range pairs {
		if p.Active() {
			folded[p.PeerDeviceID] = p.LeadDeviceID
			if p.Name != "" {
				names[p.LeadDeviceID] = p.Name
			}
		}
	}
	return
}

type announceSpeaker struct {
	ID       string `json:"id"`
	Name     string `json:"name"`
	Hardware string `json:"hardware"`
	Playing  bool   `json:"playing"` // a song of ours is on; it goes on afterwards
	Stereo   bool   `json:"stereo"`
}

func (s *Server) announceSpeakers(ctx context.Context) ([]announceSpeaker, error) {
	devs, err := s.Store.Devices(ctx)
	if err != nil {
		return nil, err
	}
	folded, names := s.leads(ctx)
	out := []announceSpeaker{}
	for _, d := range devs {
		if !d.InAccount || d.Mode == store.ModeOff || folded[d.DeviceID] != "" {
			continue
		}
		name, stereo := names[d.DeviceID]
		out = append(out, announceSpeaker{d.DeviceID, cmp.Or(name, firstNonEmpty(d.Alias, d.Name)), d.Hardware, s.Engine != nil && s.Engine.Playing(d.DeviceID), stereo || slicesHas(folded, d.DeviceID)})
	}
	return out, nil
}

func slicesHas(m map[string]string, want string) bool {
	for _, v := range m {
		if v == want {
			return true
		}
	}
	return false
}

// announceTargets lists the speakers a voice can be sent to.
func (s *Server) announceTargets(w http.ResponseWriter, r *http.Request) {
	list, err := s.announceSpeakers(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
		return
	}
	why := ""
	switch {
	case s.Engine == nil || s.Stream == nil:
		why = "这个版本不能传声"
	case !s.Xiaomi.Status().Linked:
		why = "还没有关联小米账号"
	case s.Stream.Ready() != nil:
		why = "还没填音箱取歌地址，音箱取不到声音"
	case len(list) == 0:
		why = "还没有接入的音箱，先在音箱页打开一台"
	}
	writeJSON(w, http.StatusOK, map[string]any{"speakers": list, "max_seconds": int(voice.Longest / time.Second), "unavailable": why})
}

// speakersOf resolves the speakers that were asked for, each once.
func (s *Server) speakersOf(w http.ResponseWriter, r *http.Request, ids []string) ([]store.Device, bool) {
	if len(ids) == 0 || len(ids) > 32 {
		writeError(w, http.StatusBadRequest, "no_speakers", "先选至少一台音箱")
		return nil, false
	}
	folded, names := s.leads(r.Context())
	seen := map[string]bool{}
	var out []store.Device
	for _, id := range ids {
		id = cmp.Or(folded[id], id)
		if seen[id] {
			continue
		}
		seen[id] = true
		d, ok := s.speaker(w, r, id)
		if !ok {
			return nil, false
		}
		d.Alias = cmp.Or(names[id], d.Alias)
		out = append(out, d)
	}
	return out, true
}

// announce plays a recording on the chosen speakers: POST a WAV, with ?device= for each speaker,
// ?volume= for this recording only and ?chime=0 to leave the chime out.
func (s *Server) announce(w http.ResponseWriter, r *http.Request) {
	if !s.requireHomeControl(w, r) {
		return
	}
	if s.Engine == nil || s.Stream == nil {
		writeError(w, http.StatusServiceUnavailable, "unavailable", "这个版本不能传声")
		return
	}
	q := r.URL.Query()
	volume := 0
	if v := q.Get("volume"); v != "" {
		n, err := strconv.Atoi(v)
		if err != nil || n < 0 || n > 100 {
			writeError(w, http.StatusBadRequest, "bad_volume", "音量要在 0 到 100 之间")
			return
		}
		volume = n
	}
	devs, ok := s.speakersOf(w, r, q["device"])
	if !ok {
		return
	}
	// A minute of speech over a slow connection takes longer than other requests may.
	rc := http.NewResponseController(w)
	rc.SetReadDeadline(time.Now().Add(2 * time.Minute))
	rc.SetWriteDeadline(time.Now().Add(150 * time.Second))
	body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, voice.MaxBytes))
	if err != nil {
		var big *http.MaxBytesError
		if errors.As(err, &big) {
			writeError(w, http.StatusRequestEntityTooLarge, "too_long", voice.ErrLong.Error())
			return
		}
		writeError(w, http.StatusBadRequest, "upload", "录音没传完，再试一次")
		return
	}
	clip, err := voice.Prepare(body, q.Get("chime") != "0")
	if err != nil {
		writeError(w, http.StatusBadRequest, "bad_audio", err.Error())
		return
	}
	if !s.requireHomeControl(w, r) { // it may have been taken away during the upload
		return
	}
	s.startClip(w, r, principalOrFamily(r.Context()).UserID, "传声", devs, clipAudio{clip.WAV, "wav", clip.Length}, clipVolume{set: volume})
}

type clipAudio struct {
	data   []byte
	format string
	length time.Duration // until it is certainly over
}

// startClip plays a clip on several speakers and answers with the job to ask about.
// clipVolume is the volume a clip plays at: set, or else the speaker's own, turned down to most
// when that is set and the speaker is louder. 0 is neither.
type clipVolume struct{ set, most int }

func (s *Server) startClip(w http.ResponseWriter, r *http.Request, owner int64, what string, devs []store.Device, a clipAudio, volume clipVolume) {
	b := make([]byte, 12)
	rand.Read(b)
	ctx, cancel := context.WithTimeout(context.WithoutCancel(r.Context()), 2*a.length+announceWait)
	j := &announceJob{id: hex.EncodeToString(b), owner: owner, began: time.Now(), length: a.length, cancel: cancel, left: len(devs)}
	for _, d := range devs {
		j.targets = append(j.targets, announceTarget{DeviceID: d.DeviceID, Name: firstNonEmpty(d.Alias, d.Name), State: announceWaiting})
	}
	jobs := &s.announces
	jobs.Lock()
	busy := 0
	for id, o := range jobs.jobs {
		if o.left > 0 {
			busy++
		} else if time.Since(o.began) > announceKeep {
			delete(jobs.jobs, id)
		}
	}
	if busy >= announceMost {
		jobs.Unlock()
		cancel()
		writeError(w, http.StatusTooManyRequests, "busy", "还有好几段没播完，等一下再发")
		return
	}
	if jobs.jobs == nil {
		jobs.jobs = map[string]*announceJob{}
	}
	jobs.jobs[j.id] = j
	out := j.view()
	jobs.Unlock()

	// A speaker that takes lossless as MP3 may not play WAV either.
	mp3 := sync.OnceValues(func() ([]byte, error) {
		if b, err := voice.MP3(a.data, pushLongest+time.Second); err == nil {
			return b, nil
		}
		return s.Stream.MP3.Encode(ctx, a.data) // a WAV of a rarer kind
	})
	together := newBarrier(len(devs), 3*time.Second)
	for i, d := range devs {
		go func() {
			defer logx.Recover(s.Log, what)
			arrived := sync.OnceFunc(together.arrive)
			defer arrived()
			set := func(f func(*announceTarget)) {
				jobs.Lock()
				defer jobs.Unlock()
				f(&j.targets[i])
			}
			res, note, err := s.playClip(ctx, d, what, a, mp3, volume, func(ctx context.Context) { arrived(); together.wait(ctx) },
				func() { set(func(t *announceTarget) { t.State = announcePlaying }) })
			set(func(t *announceTarget) {
				t.Resumed = res.Resumed
				switch {
				case errors.Is(err, takeover.ErrClipCancelled) && ctx.Err() == context.DeadlineExceeded:
					t.State, t.Detail = announceFailed, "音箱一直没空出来"
				case errors.Is(err, takeover.ErrClipCancelled), errors.Is(err, takeover.ErrClipStopped):
					t.State, t.Detail = announceCancelled, err.Error()
				case err != nil:
					t.State, t.Detail = announceFailed, takeover.Describe(err)
				case res.Cut:
					t.State, t.Detail = announceDone, "没播完就被打断了"
				case !res.Confirmed:
					t.State, t.Detail = announceDone, cmp.Or(note, "音箱取走了声音，但没有回报在播放")
				default:
					t.State = announceDone
				}
				if j.left--; j.left == 0 {
					cancel()
				}
			})
			if err != nil {
				s.Log.Warn(what+"　没播成", "音箱", firstNonEmpty(d.Alias, d.Name), "原因", takeover.Describe(err))
			} else {
				s.Log.Info(what+"　播完了", "音箱", firstNonEmpty(d.Alias, d.Name), "确认", res.Confirmed, "接着放歌", res.Resumed)
			}
		}()
	}
	writeJSON(w, http.StatusAccepted, out)
}

func (s *Server) playClip(ctx context.Context, d store.Device, label string, a clipAudio, mp3 func() ([]byte, error), volume clipVolume, ready func(context.Context), started func()) (res takeover.ClipResult, note string, err error) {
	data, format := a.data, a.format
	if format == "wav" && xiaomi.WantsMP3(d.Hardware, d.MP3, d.MP3Off) {
		if b, err := mp3(); err == nil {
			data, format = b, "mp3"
		} else {
			note = "这台音箱可能放不了这种 WAV，没出声就换成 MP3"
			s.Log.Warn(label+"　没转成 MP3，发 WAV", "原因", err)
		}
	}
	h, err := s.Stream.Clip(label, data, format)
	if err != nil {
		return res, note, err
	}
	handles := []*stream.Handle{h}
	track := func(h *stream.Handle) takeover.Track {
		t := takeover.Track{URL: h.URL, Label: label, Fetched: h.Fetched(), Restarted: h.Restarted(), Length: a.length}
		takeover.ApplyTrackRoute(&t, h, d, s.Stream)
		return t
	}
	// Another try gets a clip of its own: the last one's address answers with silence by now.
	fresh := func() (takeover.Track, func(), error) {
		h, err := s.Stream.Clip(label, data, format)
		if err != nil {
			return takeover.Track{}, nil, err
		}
		handles = append(handles, h)
		return track(h), h.SilenceSpeech, nil
	}
	res, err = s.Engine.Interject(ctx, d.DeviceID, d.Hardware, takeover.Clip{Track: track(h), AudioID: d.CoverAudioID, Volume: volume.set, MaxVolume: volume.most,
		Ready: ready, Started: started, Over: h.SilenceSpeech, Fresh: fresh})
	for _, h := range handles {
		h.SilenceSpeech()
		h.AfterOver(func() {
			ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
			defer cancel()
			if s.Engine.EndStray(ctx, d.DeviceID, d.CoverAudioID) {
				s.Log.Info(label+"　播完了音箱还在放，已让它停下", "音箱", firstNonEmpty(d.Alias, d.Name))
			}
		})
	}
	return res, note, err
}

// barrier lets several speakers be pushed to at the same moment. A slow one is not waited for long.
type barrier struct {
	mu   sync.Mutex
	left int
	all  chan struct{}
	max  time.Duration
}

func newBarrier(n int, max time.Duration) *barrier {
	return &barrier{left: n, all: make(chan struct{}), max: max}
}

func (b *barrier) arrive() {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.left--; b.left == 0 {
		close(b.all)
	}
}

func (b *barrier) wait(ctx context.Context) {
	t := time.NewTimer(b.max)
	defer t.Stop()
	select {
	case <-b.all:
	case <-t.C:
	case <-ctx.Done():
	}
}

func (s *Server) jobView(w http.ResponseWriter, id string, owner int64, any, stop bool) {
	s.announces.Lock()
	j := s.announces.find(id, owner, any)
	if j == nil {
		s.announces.Unlock()
		writeError(w, http.StatusNotFound, "no_job", "没有这次播放的记录了")
		return
	}
	v, cancel := j.view(), j.cancel
	s.announces.Unlock()
	if stop {
		cancel()
	}
	writeJSON(w, http.StatusOK, v)
}

func (s *Server) announceState(w http.ResponseWriter, r *http.Request) {
	p := principalOrFamily(r.Context())
	s.jobView(w, r.PathValue("id"), p.UserID, p.IsAdmin(), false)
}

func (s *Server) announceStop(w http.ResponseWriter, r *http.Request) {
	p := principalOrFamily(r.Context())
	s.jobView(w, r.PathValue("id"), p.UserID, p.IsAdmin(), true)
}
