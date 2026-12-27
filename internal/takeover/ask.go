package takeover

import (
	"context"
	"errors"
	"math/rand/v2"
	"slices"
	"time"

	"trackferry/internal/intent"
	"trackferry/internal/live"
	"trackferry/internal/routing"
	"trackferry/internal/store"
)

// Ask plays what a sentence asks for, as if it had been said to the speaker. A bare name is a
// song or an artist. Buttons and favourites are not asked for this way.
func (d *Dispatcher) Ask(ctx context.Context, dev store.Device, text string) (store.TakeoverRun, error) {
	in := intent.Parse(text)
	if !in.Music() {
		in = intent.Parse("播放" + text)
	}
	if !in.Music() {
		return store.TakeoverRun{}, errors.New("没听懂要放什么，直接写歌名、歌手或歌单名")
	}
	tr := d.Live.Begin(live.Flow{Kind: "push", DeviceID: dev.DeviceID, Device: d.name(dev.DeviceID), Said: text, Intent: in})
	ctx = live.With(ctx, tr)
	if p, ok := d.previous(dev.DeviceID); ok {
		ctx = routing.After(ctx, p)
	}
	if d.MP3 != nil && d.MP3(dev.DeviceID) {
		ctx = routing.PreferMP3(ctx)
	}
	rt := d.Router.Decide(ctx, in, text)
	tr.Route(*rt)
	if rt.Decision == routing.Native {
		tr.Done(rt.Reason)
		return store.TakeoverRun{}, errors.New("没有放：" + rt.Reason)
	}
	t, ok, err := d.trackOf(ctx, dev.DeviceID, rt, tr)
	if err == nil && !ok {
		err = errors.New("没有可放的音频")
	}
	if err != nil {
		tr.Done("准备音频失败")
		return store.TakeoverRun{}, err
	}
	unlock := d.lockStart(dev.DeviceID)
	defer unlock()
	if err := ctx.Err(); err != nil {
		tr.Done("有了更新的播放请求")
		return store.TakeoverRun{}, err
	}
	d.Halt(dev.DeviceID)
	d.Remember(dev.DeviceID, rt.Title, rt.Artist, rt.TrackID, onlineKey(rt))
	req := Request{DeviceID: dev.DeviceID, Hardware: dev.Hardware, Kind: "push", Track: t, Trace: tr, Song: songOf(rt, t), PlaybackEvent: d.playbackEvents(dev.DeviceID, rt, rt.List)}
	d.goesOn(&req, rt, in, true)
	run, err := d.Engine.Start(ctx, req)
	if err != nil {
		d.Drop(dev.DeviceID)
		tr.Done("没能开始")
		return run, err
	}
	d.started(dev.DeviceID, rt, rt.List)
	return run, nil
}

func songOf(rt *routing.Route, t Track) *store.Song {
	return &store.Song{TrackID: rt.TrackID, Title: rt.Title, Artist: rt.Artist, Album: rt.Album, Cover: rt.Cover, DurationMS: rt.DurationMS, List: rt.List, Online: onlineKey(rt), Source: onlineSource(rt), Origin: rt.Origin, MP3: t.MP3}
}

// goesOn sets what follows the song of a request: the rest of its list, or what the settings say.
// web: asked for by hand, which also plays on a speaker that is only observed.
func (d *Dispatcher) goesOn(req *Request, rt *routing.Route, in intent.Intent, web bool) {
	dev, hardware := req.DeviceID, req.Hardware
	if ids := rt.Queue(); len(ids) > 0 && d.Next != nil {
		q := &queue{dev: dev, hardware: hardware, list: rt.List, ids: ids, order: rt.Order(), playlistID: rt.PlaylistID, sessionMS: time.Now().UnixMilli(), web: web}
		if rt.Ordered {
			q.mode = ModeOrder
		} else if rt.Shuffled {
			q.mode = ModeShuffle
		} else if in.InOrder {
			q.mode = ModeLoop // 只管这次点的文件夹，换轮时也按原顺序放
		}
		for id, o := range rt.Outside() {
			if q.outside == nil {
				q.outside = map[int64]Item{}
			}
			q.outside[id] = Item{Online: o.Key, Title: o.Title, Artist: o.Artist}
		}
		if !rt.Shuffled {
			mode := q.mode
			if mode == "" {
				mode = d.savedMode(context.Background(), dev)
			}
			if at := slices.Index(q.order, ids[0]); at >= 0 && (rt.Ordered || mode == ModeLoop) {
				q.ids, q.pos = slices.Clone(q.order), at
			} else if in.Control == intent.ListFolder && mode == ModeShuffle {
				q.ids = slices.Clone(ids)
				rest := q.ids[1:]
				rand.Shuffle(len(rest), func(i, j int) { rest[i], rest[j] = rest[j], rest[i] })
			}
		}
		req.Progress = d.progressOf(q, rt)
		req.Ended = d.follow(q)
	} else if more := rt.Ahead(); len(more) > 0 && d.Next != nil && d.Online != nil {
		q := onlineQueue(dev, hardware, rt, more)
		q.web = web
		req.Ended = d.follow(q)
	} else {
		req.Ended = d.After(dev, hardware, rt.TrackID, rt, web)
	}
}
