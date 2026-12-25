package aimode

import (
	"context"
	"strconv"
	"sync/atomic"
	"time"
	"unicode/utf8"

	"trackferry/internal/store"
	"trackferry/internal/stream"
)

var speechSequence atomic.Int64

func speechID() string {
	speechSequence.CompareAndSwap(0, time.Now().UnixNano())
	return strconv.FormatInt(speechSequence.Add(1), 10)
}

// stopOwnClip 仅在音箱仍播放这段指定语音时发送停止指令，避免误停用户正在听的歌。
// fetching 表示音箱刚来取过这段语音：两遍之间它会报空闲或暂停，只要没在放别的就停。
func (s *Service) stopOwnClip(ctx context.Context, deviceID, id string, fetching bool) bool {
	stopped := false
	_ = s.withIdle(deviceID, func() error {
		status, err := s.speaker.PlayStatus(ctx, deviceID)
		if err != nil || ctx.Err() != nil {
			return err
		}
		if own := status.Playing() && status.AudioID == id; !own && !(fetching && (!status.Playing() || status.AudioID == "")) {
			if fetching {
				s.detail(deviceID, "语音循环没停", playerAttrs(status)...)
			}
			return nil
		}
		err = s.speaker.PlayerOp(ctx, deviceID, "stop")
		stopped = err == nil
		return err
	})
	return stopped
}

// A clip can loop in the speaker's playlist even when the HTTP request has ended.
// The URL has a bounded lifetime. A stop is sent only if the player identifies this clip.
func (s *Service) finishClip(d store.Device, h *stream.Handle, id, text string) <-chan bool {
	done := make(chan bool, 1)
	length := h.Duration
	if length <= 0 {
		length = 2*time.Second + time.Duration(utf8.RuneCountInString(text))*300*time.Millisecond
	}
	go func() {
		for {
			wait := time.Until(h.SpeechFinishAt(length))
			if wait <= 0 {
				break
			}
			timer := time.NewTimer(wait)
			select {
			case <-timer.C:
			case <-h.Restarted():
				timer.Stop()
				goto retire
			}
		}
	retire:
		h.CompleteSpeech()
		h.AfterOver(func() {
			ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
			defer cancel()
			if s.stopOwnClip(ctx, d.DeviceID, id, true) {
				s.detail(d.DeviceID, "停掉还在循环的语音")
			}
		})
		if !h.SpeechDelivered() {
			done <- false
			return
		}
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		done <- s.stopOwnClip(ctx, d.DeviceID, id, false)
	}()
	return done
}
