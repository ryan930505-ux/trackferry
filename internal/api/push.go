package api

import (
	"cmp"
	"context"
	"crypto/rand"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"slices"
	"strings"
	"sync"
	"time"

	"trackferry/internal/audio"
	"trackferry/internal/outside"
	"trackferry/internal/store"
	"trackferry/internal/xiaomi"
)

// Settings of the endpoint that plays audio addresses for other programs.
const (
	pushConfigKey = store.SettingPushConfig
	pushTokenKey  = "push.token_hash"

	pushOwner    = int64(-1)       // nobody's account
	pushLongest  = 3 * time.Minute // of audio played over a song
	pushesMinute = 30
)

type pushConfig struct {
	Enabled   bool     `json:"enabled"`
	Speakers  []string `json:"speakers"`   // empty: every speaker that is connected
	MaxVolume int      `json:"max_volume"` // for audio played over a song; 0: no limit
	QuietFrom string   `json:"quiet_from"` // "23:00"; empty: no quiet hours
	QuietTo   string   `json:"quiet_to"`
	Hosts     []string `json:"hosts"` // addresses at home that may be fetched from, as host:port
}

func (s *Server) pushConfig(ctx context.Context) (c pushConfig, err error) {
	v, err := s.Store.Setting(ctx, pushConfigKey)
	if err == nil && v != "" {
		err = json.Unmarshal([]byte(v), &c)
	}
	if c.Speakers == nil {
		c.Speakers = []string{}
	}
	if c.Hosts == nil {
		c.Hosts = []string{}
	}
	return c, err
}

func clockMinute(v string) (int, bool) {
	t, err := time.Parse("15:04", v)
	return t.Hour()*60 + t.Minute(), err == nil
}

// quiet reports whether now lies in the quiet hours, which may go over midnight.
func (c pushConfig) quiet(now time.Time) bool {
	from, ok1 := clockMinute(c.QuietFrom)
	to, ok2 := clockMinute(c.QuietTo)
	if !ok1 || !ok2 || from == to {
		return false
	}
	at := now.Hour()*60 + now.Minute()
	if from < to {
		return at >= from && at < to
	}
	return at >= from || at < to
}

func (s *Server) pushSettings(w http.ResponseWriter, r *http.Request) {
	c, err := s.pushConfig(r.Context())
	tok, terr := s.Store.Setting(r.Context(), pushTokenKey)
	if err = cmp.Or(err, terr); err != nil {
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, struct {
		pushConfig
		HasToken bool     `json:"has_token"`
		Clock    nasClock `json:"clock"`
	}{c, tok != "", clockNow()})
}

func (s *Server) pushSettingsSave(w http.ResponseWriter, r *http.Request) {
	var c pushConfig
	if !readJSON(w, r, &c) {
		return
	}
	bad := func(msg string) { writeError(w, http.StatusBadRequest, "bad_push", msg) }
	if c.MaxVolume < 0 || c.MaxVolume > 100 {
		bad("音量上限要在 0 到 100 之间，0 是不限")
		return
	}
	if c.QuietFrom != "" || c.QuietTo != "" {
		_, ok1 := clockMinute(c.QuietFrom)
		_, ok2 := clockMinute(c.QuietTo)
		if !ok1 || !ok2 || c.QuietFrom == c.QuietTo {
			bad("免打扰要有开始和结束两个不同的时间，例如 23:00 到 07:00")
			return
		}
	}
	if len(c.Hosts) > 20 || len(c.Speakers) > 64 {
		bad("允许的内网地址最多 20 个")
		return
	}
	hosts := []string{}
	for _, h := range c.Hosts {
		if strings.TrimSpace(h) == "" {
			continue
		}
		hp, err := outside.Host(h)
		if err != nil {
			bad(err.Error())
			return
		}
		if !slices.Contains(hosts, hp) {
			hosts = append(hosts, hp)
		}
	}
	c.Hosts = hosts
	for _, id := range c.Speakers {
		if _, err := s.Store.Device(r.Context(), id); err != nil {
			bad("选中的音箱里有一台已经不在了，刷新再选")
			return
		}
	}
	b, _ := json.Marshal(c)
	if err := s.Store.SetSetting(r.Context(), pushConfigKey, string(b)); err != nil {
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
		return
	}
	s.Log.Info("推送音频　改了设置", "启用", c.Enabled, "允许的内网地址", len(c.Hosts))
	s.pushSettings(w, r)
}

// pushToken makes a new token. It is shown this once; only its hash is kept.
func (s *Server) pushToken(w http.ResponseWriter, r *http.Request) {
	b := make([]byte, 32)
	rand.Read(b)
	tok := "tfpush_" + hex.EncodeToString(b)
	if err := s.Store.SetSetting(r.Context(), pushTokenKey, hashToken(tok)); err != nil {
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
		return
	}
	s.Log.Info("推送音频　换了令牌")
	writeJSON(w, http.StatusOK, map[string]string{"token": tok})
}

type pushConfigCtx struct{}

// pushAuth guards the endpoint with its own token, which opens nothing else.
func (s *Server) pushAuth(next http.HandlerFunc) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		c, err := s.pushConfig(r.Context())
		if err != nil || !c.Enabled {
			writeError(w, http.StatusNotFound, "not_found", "没有这个接口")
			return
		}
		want, err := s.Store.Setting(r.Context(), pushTokenKey)
		got := extractBearerToken(r)
		if err != nil || want == "" || got == "" || subtle.ConstantTimeCompare([]byte(hashToken(got)), []byte(want)) != 1 {
			w.Header().Set("WWW-Authenticate", `Bearer realm="trackferry-push"`)
			writeError(w, http.StatusUnauthorized, "unauthorized", "令牌不对")
			return
		}
		next(w, r.WithContext(context.WithValue(r.Context(), pushConfigCtx{}, c)))
	})
}

func (s *Server) pushable(r *http.Request) ([]announceSpeaker, error) {
	c, _ := r.Context().Value(pushConfigCtx{}).(pushConfig)
	all, err := s.announceSpeakers(r.Context())
	if err != nil || len(c.Speakers) == 0 {
		return all, err
	}
	folded, _ := s.leads(r.Context())
	return slices.DeleteFunc(all, func(x announceSpeaker) bool {
		return !slices.ContainsFunc(c.Speakers, func(id string) bool { return cmp.Or(folded[id], id) == x.ID })
	}), nil
}

func (s *Server) pushSpeakers(w http.ResponseWriter, r *http.Request) {
	list, err := s.pushable(r)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"speakers": list})
}

// pushRate bounds how often a program may push: a loop in an automation is not to fill the house.
type pushRate struct {
	mu   sync.Mutex
	last []time.Time
}

func (p *pushRate) take(now time.Time) bool {
	p.mu.Lock()
	defer p.mu.Unlock()
	p.last = slices.DeleteFunc(p.last, func(t time.Time) bool { return now.Sub(t) >= time.Minute })
	if len(p.last) >= pushesMinute {
		return false
	}
	p.last = append(p.last, now)
	return true
}

// push plays the audio at an address: over what is on ("interrupt"), or as a song is ("play").
func (s *Server) push(w http.ResponseWriter, r *http.Request) {
	c, _ := r.Context().Value(pushConfigCtx{}).(pushConfig)
	var req struct {
		Speakers []string `json:"speakers"` // ids or names
		URL      string   `json:"url"`
		Title    string   `json:"title"`
		Mode     string   `json:"mode"`   // interrupt | play
		Volume   int      `json:"volume"` // interrupt only; 0 leaves the speaker's own
	}
	if !readJSON(w, r, &req) {
		return
	}
	req.Title = strings.TrimSpace(req.Title)
	switch {
	case req.Mode != "interrupt" && req.Mode != "play":
		writeError(w, http.StatusBadRequest, "bad_mode", "mode 要写 interrupt（插播，播完接着放歌）或 play（正常播放）")
		return
	case req.Volume < 0 || req.Volume > 100:
		writeError(w, http.StatusBadRequest, "bad_volume", "音量要在 0 到 100 之间")
		return
	case req.Mode == "play" && req.Volume != 0:
		writeError(w, http.StatusBadRequest, "bad_volume", "volume 只用于 interrupt")
		return
	case len([]rune(req.Title)) > 100:
		writeError(w, http.StatusBadRequest, "bad_title", "标题最多 100 字")
		return
	}
	if err := outside.Check(req.URL); err != nil {
		writeError(w, http.StatusBadRequest, "bad_url", err.Error())
		return
	}
	if c.quiet(time.Now()) {
		writeError(w, http.StatusConflict, "quiet_hours", fmt.Sprintf("现在是免打扰时段（%s 到 %s）", c.QuietFrom, c.QuietTo))
		return
	}
	may, err := s.pushable(r)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "internal", err.Error())
		return
	}
	ids := []string{}
	for _, want := range req.Speakers {
		i := slices.IndexFunc(may, func(x announceSpeaker) bool { return x.ID == want })
		if i < 0 {
			i = slices.IndexFunc(may, func(x announceSpeaker) bool { return x.Name == strings.TrimSpace(want) })
		}
		if i < 0 {
			writeError(w, http.StatusNotFound, "no_device", "没有这台音箱，或者没有允许推送到它")
			return
		}
		ids = append(ids, may[i].ID)
	}
	devs, ok := s.speakersOf(w, r, ids)
	if !ok {
		return
	}
	if !s.pushes.take(time.Now()) {
		writeError(w, http.StatusTooManyRequests, "too_many", fmt.Sprintf("推得太频繁了，每分钟最多 %d 次", pushesMinute))
		return
	}
	from := outside.New(func(hp string) bool {
		now, err := s.pushConfig(context.WithoutCancel(r.Context())) // as it is now: a podcast is fetched for an hour
		return err == nil && now.Enabled && slices.Contains(now.Hosts, hp)
	})
	if req.Mode == "play" {
		s.pushPlay(w, r, from, devs, req.URL, cmp.Or(req.Title, "推送的音频"))
		return
	}
	s.pushOver(w, r, from, c, devs, req.URL, req.Volume)
}

func (s *Server) pushFailed(w http.ResponseWriter, err error) {
	code, kind := http.StatusBadGateway, "fetch"
	switch {
	case errors.Is(err, outside.ErrPrivate):
		code, kind = http.StatusForbidden, "private_address"
	case errors.Is(err, outside.ErrNotAudio):
		code, kind = http.StatusUnsupportedMediaType, "not_audio"
	case errors.Is(err, outside.ErrTooBig):
		code, kind = http.StatusRequestEntityTooLarge, "too_big"
	case errors.Is(err, context.DeadlineExceeded):
		err = errors.New("对方太久没把音频给完")
	}
	writeError(w, code, kind, err.Error())
}

func (s *Server) pushOver(w http.ResponseWriter, r *http.Request, from *outside.Fetcher, c pushConfig, devs []store.Device, url string, volume int) {
	ctx, cancel := context.WithTimeout(r.Context(), 20*time.Second)
	defer cancel()
	b, in, err := from.Clip(ctx, url)
	if err != nil {
		s.pushFailed(w, err)
		return
	}
	// The cap is applied by the speaker's own turn: a clip still playing there has its volume on
	// now, and the volume it puts back is the one to compare.
	v := clipVolume{set: volume, most: c.MaxVolume}
	if c.MaxVolume > 0 && volume > c.MaxVolume {
		v.set = c.MaxVolume
	}
	s.playOver(ctx, w, r, pushOwner, "插播", devs, b, in, v)
}

// playOver plays audio that is here already over what is on.
func (s *Server) playOver(ctx context.Context, w http.ResponseWriter, r *http.Request, owner int64, what string, devs []store.Device, b []byte, in outside.Info, volume clipVolume) {
	if in.Duration > pushLongest { // known already: do not spend a conversion on it
		writeError(w, http.StatusRequestEntityTooLarge, "too_long", "插播最长 3 分钟，更长的用 play")
		return
	}
	if in.Format != "mp3" && in.Format != "wav" {
		// A conversion of its own, bounded: a request's context may wait much longer.
		enc, cancel := context.WithTimeout(ctx, 20*time.Second)
		defer cancel()
		var err error
		if b, err = s.Stream.MP3.Encode(enc, b); err != nil {
			writeError(w, http.StatusUnsupportedMediaType, "format", "插播只支持 MP3 和 WAV；其他格式要用带 ffmpeg 的镜像，或者用 play")
			return
		}
		in.Format = "mp3"
		if in.Duration <= 0 {
			in.Duration = audio.MP3Info(b, int64(len(b))).Duration
		}
	}
	if in.Duration > pushLongest {
		writeError(w, http.StatusRequestEntityTooLarge, "too_long", "插播最长 3 分钟，更长的用 play")
		return
	}
	length := in.Duration
	if length <= 0 {
		length = pushLongest // it ends when the speaker stops or asks for it again
	}
	s.startClip(w, r, owner, what, devs, clipAudio{b, in.Format, length + clipLate}, volume)
}

func (s *Server) pushPlay(w http.ResponseWriter, r *http.Request, from *outside.Fetcher, devs []store.Device, url, title string) {
	if s.Dispatcher == nil {
		writeError(w, http.StatusServiceUnavailable, "unavailable", "这个版本不能推送播放")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 20*time.Second)
	defer cancel()
	in, err := from.Look(ctx, url)
	if err != nil {
		s.pushFailed(w, err)
		return
	}
	type started struct {
		DeviceID string `json:"device_id"`
		Name     string `json:"name"`
		RunID    int64  `json:"run_id,omitempty"`
		Error    string `json:"error,omitempty"`
		Note     string `json:"note,omitempty"`
	}
	out, good := []started{}, 0
	for _, d := range devs {
		x := started{DeviceID: d.DeviceID, Name: firstNonEmpty(d.Alias, d.Name)}
		h, err := s.Stream.ProxyFormat(func(ctx context.Context, rng string) (*http.Response, error) { return from.Open(ctx, url, rng) }, title, in.Duration, in.Format)
		if in.Format != "mp3" && xiaomi.WantsMP3(d.Hardware, d.MP3, d.MP3Off) {
			x.Note = "这台音箱可能放不了 " + strings.ToUpper(in.Format) + "，没出声就换成 MP3 地址"
		}
		if err == nil {
			var run store.TakeoverRun
			if run, err = s.Dispatcher.PlayLink(r.Context(), d, title, h); err == nil {
				x.RunID = run.ID
				good++
			}
		}
		if err != nil {
			x.Error = "没能开始播放"
			s.Log.Warn("推送音频　没能开始", "音箱", x.Name, "原因", err)
		}
		out = append(out, x)
	}
	code := http.StatusAccepted
	if good == 0 {
		code = http.StatusBadGateway
	}
	writeJSON(w, code, map[string]any{"targets": out, "duration_ms": in.Duration.Milliseconds()})
}

func (s *Server) pushState(w http.ResponseWriter, r *http.Request) {
	s.jobView(w, r.PathValue("id"), pushOwner, false, false)
}

func (s *Server) pushStop(w http.ResponseWriter, r *http.Request) {
	s.jobView(w, r.PathValue("id"), pushOwner, false, true)
}
