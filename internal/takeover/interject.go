package takeover

import (
	"context"
	"errors"
	"time"

	"trackferry/internal/xiaomi"
)

// Clip is a short recording played over whatever a speaker is doing.
type Clip struct {
	Track   Track // URL, the other route's URL, Fetched, Restarted; Length includes the silence at its end
	AudioID string
	Volume  int // while it plays; 0 leaves the speaker's own
	// MaxVolume turns the speaker's own volume down to it for the clip, when it is louder; 0
	// leaves it. It is looked at on the speaker's turn, so a clip before it cannot mislead it.
	MaxVolume int
	Ready     func(context.Context) // called right before the push, so that several speakers start together; optional
	Started   func()                // the speaker came for it; optional
	Over      func()                // it is over: what the speaker still asks for is to be silence; optional
	// Fresh gives the clip anew for another try (a new address, Fetched and Over): the last
	// try's Over has silenced its own. Optional; without it a try is not repeated once pushed.
	Fresh func() (Track, func(), error)
}

// ClipResult is what became of an announcement that reached its speaker.
type ClipResult struct {
	Confirmed bool // the speaker was seen playing
	Cut       bool // it ended early: somebody spoke to the speaker or paused it
	Resumed   bool // the song that was on goes on
}

// Why an announcement was not heard.
var (
	ErrClipCancelled = errors.New("已取消")
	ErrClipStopped   = errors.New("音箱上按了停止")
	ErrClipNoFetch   = errors.New("音箱收到了指令，但没有来取声音")
	ErrClipReplaced  = errors.New("音箱一直在换歌，没能插进去")
	errRunOver       = errors.New("run over")
)

// runEnded is why an announcement handed to a run that ended was not heard: a press of stop
// ends it for good; anything else (a new song) leaves it to be tried again.
func runEnded(ctx context.Context) error {
	if context.Cause(ctx) == errStopped {
		return ErrClipStopped
	}
	return errRunOver
}

type interjection struct {
	ctx  context.Context
	clip Clip
	done chan aired // buffered
}

type aired struct {
	ClipResult
	err error
}

const (
	clipFetch = 4 * time.Second        // how long a speaker may take to come for an announcement
	clipLook  = 600 * time.Millisecond // between status reads while it plays
	clipSlack = 300 * time.Millisecond
	// turnover is how long the next song of a list gets to start: an announcement put on in
	// between would be cut off by it.
	turnover = 700 * time.Millisecond
)

// Interject plays a clip on a speaker. A song of ours is paused for it and goes on from where it
// was; a song that was paused stays paused. What Xiao AI plays by herself ends, because speakers
// cannot be told to go back to it. It returns once the clip is over.
func (e *Engine) Interject(ctx context.Context, dev, hardware string, c Clip) (ClipResult, error) {
	d := e.device(dev)
	// Waiting for the clip before this one gives up as soon as this one is cancelled.
	select {
	case d.airing <- struct{}{}:
	case <-ctx.Done():
		return ClipResult{}, ErrClipCancelled
	}
	defer func() { <-d.airing }()
	pushed := false
	for try := range 4 {
		if ctx.Err() != nil {
			return ClipResult{}, ErrClipCancelled
		}
		if try > 0 && pushed {
			if c.Fresh == nil {
				return ClipResult{}, ErrClipReplaced
			}
			t, over, err := c.Fresh()
			if err != nil {
				return ClipResult{}, err
			}
			c.Track, c.Over = t, over
		}
		pushed = true // a try may push before it learns the run is over; next time is a new clip
		x := interjection{ctx: ctx, clip: c, done: make(chan aired, 1)}
		e.mu.Lock()
		on, sent := d.cancel != nil, false
		if on && d.clips != nil {
			select {
			case d.clips <- x:
				sent = true
				d.handOver() // a song that is on need not be guarded to the end first
			default:
			}
		}
		e.mu.Unlock()
		var a aired
		switch {
		case sent:
			a = <-x.done // the run answers, whatever becomes of it
		case on:
			a.err, pushed = errRunOver, false
		default:
			a = e.alone(ctx, dev, hardware, d, x)
		}
		if !errors.Is(a.err, errRunOver) {
			return a.ClipResult, a.err
		}
		e.sleep(ctx, turnover)
	}
	return ClipResult{}, ErrClipReplaced
}

// alone plays a clip on a speaker that plays nothing of ours. It takes the place of a run, so a
// song that starts meanwhile ends it and a press of stop reaches it.
func (e *Engine) alone(ctx context.Context, dev, hardware string, d *device, x interjection) aired {
	d.control.Lock()
	e.mu.Lock()
	if d.cancel != nil {
		e.mu.Unlock()
		d.control.Unlock()
		return aired{err: errRunOver}
	}
	runCtx, cancel := context.WithCancelCause(context.WithoutCancel(ctx))
	defer cancel(nil)
	heard := make(chan Heard, 8)
	d.gen++
	gen := d.gen
	d.cancel, d.runID, d.heard, d.watching, d.cut = cancel, 0, heard, false, false
	e.mu.Unlock()
	d.control.Unlock()
	if e.BeforeStart != nil {
		e.BeforeStart(dev)
	}
	d.run.Lock()
	defer d.run.Unlock()
	defer func() {
		e.mu.Lock()
		if d.gen == gen {
			d.cancel, d.heard = nil, nil
		}
		e.mu.Unlock()
	}()
	res, _, err := e.air(runCtx, dev, hardware, x, heard, func() bool {
		e.mu.Lock()
		defer e.mu.Unlock()
		return d.gen != gen
	})
	if runCtx.Err() != nil {
		err = runEnded(runCtx)
	} else {
		e.settle(runCtx, dev, x.clip.AudioID)
	}
	return aired{res, err}
}

// settle makes sure a speaker that played a clip on its own is stopped afterwards: not still
// going and not merely paused. Some firmware takes the pause after the stop, or goes on with
// the address, by then silence: its light stays on, and a resume later plays nothing again.
func (e *Engine) settle(ctx context.Context, dev, audioID string) {
	ours := xiaomi.EffectiveAudioID(audioID)
	for range 2 {
		if e.sleep(ctx, e.timing.LookClose) != nil {
			return
		}
		p, err := e.sp.PlayStatus(ctx, dev)
		if err != nil || p.AudioID != ours || !p.Playing() && p.Status != xiaomi.PlayPaused {
			return
		}
		if p.Playing() {
			e.sp.PlayerOp(ctx, dev, "pause")
		}
		e.sp.PlayerOp(ctx, dev, "stop") // after the pause, so stopped is where it ends
	}
}

// EndStray stops a speaker that came back for a clip once it was over, unless a run of ours has
// it now or it reports playing something else. It tells whether it stopped it.
func (e *Engine) EndStray(ctx context.Context, dev, audioID string) bool {
	d := e.device(dev)
	e.mu.Lock()
	busy := d.cancel != nil
	e.mu.Unlock()
	if busy {
		return false
	}
	if p, err := e.sp.PlayStatus(ctx, dev); err == nil && p.AudioID != "" && p.AudioID != xiaomi.EffectiveAudioID(audioID) {
		return false
	}
	e.sp.PlayerOp(ctx, dev, "pause")
	e.sp.PlayerOp(ctx, dev, "stop")
	return true
}

// air has the speaker play a clip and stops it afterwards. ctx is the run's; replaced tells that a
// newer run owns the speaker. later is what was said meanwhile, for the song that was on.
func (e *Engine) air(ctx context.Context, dev, hardware string, x interjection, heard <-chan Heard, replaced func() bool) (res ClipResult, later Heard, err error) {
	c := x.clip
	letGo := e.hold(dev)
	defer letGo()
	if c.Over != nil {
		defer c.Over()
	}

	// Quiet first: the song must not be heard at the announcement's volume.
	stopped := make(chan struct{})
	go func() { defer close(stopped); e.halt(ctx, dev) }()
	defer e.volumeFor(ctx, dev, c.Volume, c.MaxVolume, stopped, replaced)()
	<-stopped
	if c.Ready != nil {
		c.Ready(x.ctx)
	}

	if !e.offer(ctx, x, dev, hardware) {
		switch {
		case ctx.Err() != nil:
			return res, later, errRunOver
		case x.ctx.Err() != nil:
			err = ErrClipCancelled
		default:
			err = ErrClipNoFetch
		}
		e.halt(ctx, dev) // it may still come
		return res, later, err
	}
	began := e.now()
	if c.Started != nil {
		c.Started()
	}
	end := time.NewTimer(c.Track.Length + clipSlack)
	defer end.Stop()
	look := time.NewTicker(clipLook)
	defer look.Stop()
	quiet := 0
	for over := false; !over; {
		select {
		case <-ctx.Done():
			return res, later, errRunOver
		case <-x.ctx.Done():
			err, over = ErrClipCancelled, true
		case <-end.C:
			over = true
		case <-c.Track.Restarted: // it loops: a pushed address is a list of one
			over = true
		case h := <-heard:
			switch {
			case h.Control == "resume" || h.Quiet:
			case h.Control != "" || h.Stop || h.Audio:
				later, res.Cut, over = h, true, true
			default: // she answers over it: let her finish before anything else is put on
				left := began.Add(c.Track.Length + clipSlack).Sub(e.now())
				end.Reset(max(left, e.timing.Pause+min(longestAnswer, time.Duration(h.Answer)*e.timing.Speak)))
			}
		case <-look.C:
			p, serr := e.sp.PlayStatus(ctx, dev)
			switch {
			case serr != nil:
			case p.Playing():
				res.Confirmed, quiet = true, 0
			case res.Confirmed:
				if quiet++; quiet >= 2 {
					over = true
					res.Cut = e.now().Sub(began) < c.Track.Length*7/10
				}
			}
		}
	}
	if replaced() {
		return res, later, errRunOver
	}
	if later.Audio || later.Control == "next" || later.Control == "previous" {
		return res, later, err // what comes next is already on its way
	}
	if herr := e.halt(ctx, dev); herr != nil && ctx.Err() == nil {
		e.halt(ctx, dev)
	}
	return res, later, err
}

// offer pushes a clip and waits until the speaker comes for it, trying the model's other
// interface and the other route when it does not.
func (e *Engine) offer(ctx context.Context, x interjection, dev, hardware string) bool {
	api, alt := ResolvePlayAPI(hardware, "")
	if e.st != nil {
		if v, err := e.st.Device(ctx, dev); err == nil {
			api, alt = ResolvePlayAPI(hardware, v.PlayAPILearned)
		}
		if pair, ok, err := e.st.StereoPairForDevice(ctx, dev); err == nil && ok && pair.Active() && pair.LeadDeviceID == dev && xiaomi.ValidPlayAPI(pair.PlayAPI) {
			api, alt = pair.PlayAPI, "" // anything else may sound on one side only
		}
	}
	if !e.canSwitchAPI() {
		alt = ""
	}
	t := x.clip.Track
	for _, url := range []string{t.URL, t.AltURL} {
		for _, via := range []string{api, alt} {
			if url == "" || via == "" {
				continue
			}
			if ctx.Err() != nil || x.ctx.Err() != nil {
				return false
			}
			err := e.playURLWithAPI(ctx, dev, hardware, via, url, x.clip.AudioID)
			if err != nil && refused(err) {
				continue
			}
			wait := time.NewTimer(clipFetch)
			select {
			case <-t.Fetched:
				wait.Stop()
				return true
			case <-ctx.Done():
			case <-x.ctx.Done():
			case <-wait.C:
			}
			wait.Stop()
		}
	}
	return false
}

// volumeFor sets a speaker's volume for an announcement once it is silent, and returns what puts
// the old one back. The volume to come back to is stored, as it is for a mute. With no volume
// asked for, most turns a louder speaker down to it.
func (e *Engine) volumeFor(ctx context.Context, dev string, want, most int, silent <-chan struct{}, replaced func() bool) func() {
	bg := context.WithoutCancel(ctx)
	back, pending, err := e.st.PendingVolume(bg, dev)
	if err != nil {
		return func() {}
	}
	if !pending {
		if want <= 0 && most <= 0 {
			return func() {}
		}
		// 0 is a speaker that was muted: it is muted again after. -1 is a volume not reported.
		back = -1
		if p, err := e.sp.PlayStatus(ctx, dev); err == nil && p.Volume >= 0 {
			back = p.Volume
		} else if v := e.volume(dev); v > 0 {
			back = v
		}
		if want <= 0 && back > most {
			want = most
		}
		if back < 0 || want <= 0 || back == want || e.st.SetPendingVolume(bg, dev, back, e.now()) != nil {
			return func() {}
		}
	} else if want <= 0 {
		want = back // muted by a song that did not get to start
		if most > 0 && want > most {
			want = most
		}
	}
	if want <= 0 {
		return func() { // a speaker muted on purpose stays so
			if !replaced() {
				e.putBack(dev, back)
			}
		}
	}
	e.touch(dev)
	<-silent
	if e.sp.SetVolume(ctx, dev, want) != nil && ctx.Err() == nil {
		e.sp.SetVolume(ctx, dev, want)
	}
	return func() {
		if !replaced() { // else the newer run finds the stored volume and restores it
			e.putBack(dev, back)
		}
	}
}
