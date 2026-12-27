package api

import (
	"compress/gzip"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"strconv"
	"strings"
	"time"
)

// 只给明确支持 gzip 的请求压缩。客户端可能只接受 identity 或把 gzip 的权重设为零。
func acceptsGzip(h http.Header) bool {
	for _, line := range h.Values("Accept-Encoding") {
		for part := range strings.SplitSeq(line, ",") {
			name, param, has := strings.Cut(part, ";")
			if !strings.EqualFold(strings.TrimSpace(name), "gzip") {
				continue
			}
			if !has {
				return true
			}
			key, value, _ := strings.Cut(param, "=")
			q, err := strconv.ParseFloat(strings.TrimSpace(value), 64)
			return strings.EqualFold(strings.TrimSpace(key), "q") && err == nil && q > 0 && q <= 1
		}
	}
	return false
}

// 放在压缩器之后。整份 Encode 也分小块发送，只有底层写成功才续期。
type listChunks struct {
	dst     io.Writer
	rc      *http.ResponseController
	timeout time.Duration
}

func (c listChunks) Write(p []byte) (int, error) {
	total := 0
	for len(p) > 0 {
		size := min(len(p), 32<<10)
		n, err := c.dst.Write(p[:size])
		total += n
		if err != nil {
			return total, err
		}
		if n != size {
			return total, io.ErrShortWrite
		}
		_ = c.rc.SetWriteDeadline(time.Now().Add(c.timeout))
		p = p[n:]
	}
	return total, nil
}

// 仅用于可能整份返回的大列表，不接管普通 JSON、流媒体或事件连接。
func sendList(w http.ResponseWriter, r *http.Request, send func(io.Writer, func() error) error) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Add("Vary", "Accept-Encoding")
	rc := http.NewResponseController(w)
	timeout := 30 * time.Second
	if server, ok := r.Context().Value(http.ServerContextKey).(*http.Server); ok && server.WriteTimeout > 0 {
		timeout = server.WriteTimeout
	}
	var dst io.Writer = listChunks{w, rc, timeout}
	var z *gzip.Writer
	if acceptsGzip(r.Header) {
		w.Header().Set("Content-Encoding", "gzip")
		z, _ = gzip.NewWriterLevel(dst, gzip.BestSpeed)
		dst = z
	}
	flush := func() error {
		if z != nil {
			if err := z.Flush(); err != nil {
				return err
			}
		}
		err := rc.Flush()
		if errors.Is(err, http.ErrNotSupported) {
			return nil
		}
		return err
	}
	err := send(dst, flush)
	if err == nil && z != nil {
		err = z.Close()
	}
	if err != nil && r.Context().Err() == nil {
		logErr("写入列表响应失败", r.URL.Path, err)
	}
}

// count 只数未分页的部分。保留 writeJSON 的缩进与换行。
func writeListJSON(w http.ResponseWriter, r *http.Request, count int, value any) {
	if count <= folderBatchSize {
		writeJSON(w, http.StatusOK, value)
		return
	}
	sendList(w, r, func(dst io.Writer, _ func() error) error {
		enc := json.NewEncoder(dst)
		enc.SetIndent("", "  ")
		return enc.Encode(value)
	})
}
