package xiaomi

import (
	"context"
	"errors"
	"fmt"
	"net"
	"strings"
	"time"
)

// speakActions is "play text" by model, from the MIoT specification of each: siid, aiid.
var speakActions = map[string][2]int{
	"07G": {5, 3}, "16B": {7, 3}, "ASX4B": {5, 3}, "L04M": {5, 1}, "L05B": {5, 3}, "L05C": {5, 3},
	"L05G": {5, 3}, "L06A": {5, 1}, "L09A": {3, 1}, "L09B": {7, 3}, "L15A": {7, 3}, "L16A": {7, 3},
	"L17A": {7, 3}, "L7A": {5, 1}, "LX01": {5, 1}, "LX04": {5, 1}, "LX05": {5, 1}, "LX06": {5, 1},
	"LX5A": {5, 1}, "M03A": {7, 3}, "OH11": {7, 3}, "OH1M": {7, 3}, "OH1P": {7, 3}, "OH2": {5, 3},
	"OH27": {7, 3}, "OH2P": {7, 3}, "OH8": {7, 3}, "S12": {5, 1}, "X08A": {5, 1}, "X08C": {3, 1},
	"X08E": {7, 3}, "X10A": {7, 3}, "X4B": {5, 3}, "X6A": {7, 3}, "X8F": {7, 3}, "X8S": {7, 3},
}

// homeRest is how long Mi Home is left alone after it would not give a token: asking again
// before every sentence would only hold the sentence up.
const homeRest = 10 * time.Minute

// SpeakTo has a speaker say text through Mi Home, which some models obey when they swallow
// text_to_speech in silence, and through text_to_speech otherwise. how names the way taken,
// for the run log. A sentence that may already have been said is not sent again; when only the
// speaker's receipt is missing it counts as said, and the player's state tells the rest.
func (m *Manager) SpeakTo(ctx context.Context, deviceID, hardware, did, text string) (how string, err error) {
	at, ok := speakActions[strings.ToUpper(hardware)]
	why := ""
	switch {
	case !ok:
		why = "型号没有米家播报命令"
	case did == "":
		why = "音箱没有米家编号"
	case time.Now().UnixNano() < m.homeRests.Load():
		why = "米家登录刚失败过"
	default:
		sent, err := m.speakHome(ctx, did, at, text)
		if err == nil {
			return "米家命令", nil
		}
		if Unanswered(err) {
			return "米家命令（没有回执，可能已播出）", nil
		}
		if sent || ctx.Err() != nil {
			return "米家命令", err
		}
		why = "米家命令没成：" + brief(err)
	}
	if err = m.Speak(ctx, deviceID, text); Unanswered(err) {
		why, err = why+"；没有回执，可能已播出", nil
	}
	return "原接口（" + why + "）", err
}

// speakHome reports, along with an error, whether the speaker may have got the text anyway.
func (m *Manager) speakHome(ctx context.Context, did string, at [2]int, text string) (sent bool, err error) {
	// The action takes the text as a command line: at a space some models stop reading.
	a := wakeAction{siid: at[0], aiid: at[1], text: true, say: strings.Join(strings.Fields(text), "，")}
	refused := ""
	for try := 0; ; try++ {
		s, err := m.homeSession(ctx, refused)
		if err != nil {
			if ctx.Err() == nil && !errors.Is(err, errSlowHome) {
				m.homeRests.Store(time.Now().Add(homeRest).UnixNano())
			}
			return false, err
		}
		err = m.client.miotAction(ctx, *s, did, a)
		if errors.Is(err, ErrUnauthorized) && try == 0 {
			refused = s.ServiceToken
			continue
		}
		return err != nil && !refusedOutright(err), err
	}
}

var errSlowHome = errors.New("the Mi Home login takes long")

// homeSession is miotSession for a sentence that cannot wait: a slow login finishes on its own
// and serves the next one.
func (m *Manager) homeSession(ctx context.Context, refused string) (*Session, error) {
	type answer struct {
		s   *Session
		err error
	}
	got := make(chan answer, 1)
	go func() {
		s, err := m.miotSession(ctx, refused)
		got <- answer{s, err}
	}()
	late := time.NewTimer(5 * time.Second)
	defer late.Stop()
	select {
	case a := <-got:
		return a.s, a.err
	case <-ctx.Done():
		return nil, ctx.Err()
	case <-late.C:
		return nil, errSlowHome
	}
}

// Mi Home's way of saying that the speaker did not answer in time.
var miotTimeouts = map[int]bool{-704083036: true, -704053036: true}

// refusedOutright reports an error after which the speaker has certainly said nothing.
func refusedOutright(err error) bool {
	var de *DeviceError
	var e *Error
	switch {
	case errors.Is(err, ErrUnauthorized), errors.Is(err, errUnsent):
		return true
	case errors.As(err, &de):
		return !miotTimeouts[de.Code]
	case errors.As(err, &e):
		return e.Code != 0 && !miotTimeouts[e.Code]
	}
	return false
}

// errUnsent marks a call that never reached Xiaomi.
var errUnsent = errors.New("no connection")

func unsent(err error) bool {
	var op *net.OpError
	return errors.As(err, &op) && op.Op == "dial"
}

// brief names a failure without what Xiaomi wrote, so it can go into a log.
func brief(err error) string {
	var de *DeviceError
	var e *Error
	switch {
	case errors.As(err, &de):
		return fmt.Sprintf("音箱拒收 %d", de.Code)
	case errors.Is(err, ErrUnauthorized):
		return "登录被拒"
	case errors.Is(err, ErrNotLinked):
		return "没连接小米账号"
	case errors.Is(err, context.DeadlineExceeded):
		return "超时"
	case errors.Is(err, errSlowHome):
		return "米家登录太慢"
	case errors.As(err, &e) && e.Code != 0:
		return fmt.Sprintf("小米返回 %d", e.Code)
	}
	return "连不上小米"
}

// Brief is brief for other packages' logs. ok is false when the error is not Xiaomi's.
func Brief(err error) (string, bool) {
	var de *DeviceError
	var e *Error
	if errors.As(err, &de) || errors.As(err, &e) || errors.Is(err, ErrUnauthorized) || errors.Is(err, ErrNotLinked) {
		return brief(err), true
	}
	return "", false
}
