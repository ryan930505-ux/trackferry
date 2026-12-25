package stream

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"net/http"
	"sync"
	"time"
)

// 来源声明的长度偶尔比实际音频长（多见于转码估算）。播放器按声明的长度一直等，歌就停在
// 最后几秒。只有同时满足下面几条才算播完，真正的断网不会走到这里：
//   - 少的部分在整首的最后 5%，且不超过 tailBytes；
//   - 断开后当场续传，来源有应答，但给不出后面的数据；
//   - 播放器再从同一字节来要，来源仍然没有更多数据。
//
// “没有更多数据”要由来源说出来：答 416 或空内容。不理会 Range 的来源只会从头重发，说不出来，
// 就看它是不是两次都在同一字节正常关闭连接：偶然的断线不会两次停在同一处，而来源自己就发到
// 这里为止，再试也不会更多。超时、连接重置和 5xx 都是传输出错，停在哪里都不算。
//
// 512 KiB 在 320k 下约 13 秒，够盖住估算误差。再往前断的，一律按断线处理。
const tailBytes = 512 << 10

// tails 记住各首歌上一次在结尾附近断开的位置，等播放器从那里再要一次时核对。
type tails struct {
	mu sync.Mutex
	at map[string]tail
}

type tail struct{ off, total int64 }

func (t *tails) remember(key string, off, total int64) {
	if left := total - off; left <= 0 || left > total/20 || left > tailBytes {
		return
	}
	t.mu.Lock()
	defer t.mu.Unlock()
	if t.at == nil || len(t.at) >= 64 { // 丢了也只是多试一次
		t.at = map[string]tail{}
	}
	t.at[key] = tail{off, total}
}

// take 取走记下的断点，并报告播放器是否正从那个字节继续要。断点只管紧接着的这一次：
// 播放器去要了别处，或已经问出结果，之后的拖动和重放就与它无关。
func (t *tails) take(key, rng string) (tail, bool) {
	t.mu.Lock()
	defer t.mu.Unlock()
	x, ok := t.at[key]
	delete(t.at, key)
	return x, ok && rng == fmt.Sprintf("bytes=%d-", x.off)
}

// closed 报告读取是否因来源正常关闭连接而结束，尽管声明的长度还没发完。
func closed(err error) bool { return err == io.ErrUnexpectedEOF }

// noMore 报告来源是否答了“后面没有数据”，又没说明实际总长。说明了总长的照原样转给播放器。
func noMore(resp *http.Response) bool {
	return resp.Header.Get("Content-Range") == "" && (resp.StatusCode == http.StatusRequestedRangeNotSatisfiable ||
		resp.StatusCode < 300 && resp.ContentLength == 0)
}

// more 报告来源在 last.off 之后还有没有数据。不理会 Range、从头重发的来源，在这里读过前面的部分，
// 再把 resp 改成从断点开始的 206：浏览器不接受用整首来答一段。传输出错时改成 502，断点留给下一次。
func more(resp *http.Response, cancel context.CancelFunc, last tail) bool {
	if noMore(resp) {
		return false
	}
	if resp.StatusCode != http.StatusOK || resp.ContentLength != last.total {
		return true
	}
	t := time.AfterFunc(stallAfter, cancel)
	defer t.Stop()
	failed := func() bool {
		resp.StatusCode = http.StatusBadGateway
		resp.Header = http.Header{}
		return true
	}
	buf := make([]byte, 32<<10)
	for left := last.off; left > 0; {
		n, err := resp.Body.Read(buf[:min(int64(len(buf)), left)])
		left -= int64(n)
		if err != nil && left > 0 { // 断在了更前面：说明不了什么，照原来的断线处理
			return failed()
		}
		t.Reset(stallAfter)
	}
	n, err := io.ReadAtLeast(resp.Body, buf, 1)
	if n == 0 {
		return !closed(err) && failed()
	}
	resp.StatusCode = http.StatusPartialContent
	resp.Header.Set("Content-Range", fmt.Sprintf("bytes %d-%d/%d", last.off, last.total-1, last.total))
	resp.Header.Set("Content-Length", fmt.Sprint(last.total-last.off))
	resp.Body = struct {
		io.Reader
		io.Closer
	}{io.MultiReader(bytes.NewReader(buf[:n]), resp.Body), resp.Body}
	return true
}
