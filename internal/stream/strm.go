package stream

import (
	"context"
	"errors"
	"fmt"
	"mime"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"

	"trackferry/internal/audio"
)

// ErrHLSNeedsFFmpeg 表示播放本地 HLS .m3u8 音频流必须依赖带 ffmpeg 的运行环境。
var ErrHLSNeedsFFmpeg = errors.New("播放 .m3u8 音频流需要带 ffmpeg 的镜像")

// NeedsTranscode 报告该扩展名无法直接裸播给通用浏览器/音箱，必须先由 ffmpeg 转为连续音频流。
func NeedsTranscode(ext string) bool {
	switch strings.ToLower(ext) {
	case ".m3u8", ".m3u":
		return true
	}
	return false
}

// strmClient 专用于拉取 .strm 指向的网盘/媒体直链：允许跟随 302 跳转、透传 Range，不限制长流读取总时长。
var strmClient = &http.Client{
	Transport: &http.Transport{
		Proxy: http.ProxyFromEnvironment,
		DialContext: (&net.Dialer{
			Timeout:   15 * time.Second,
			KeepAlive: 30 * time.Second,
		}).DialContext,
		TLSHandshakeTimeout:   15 * time.Second,
		ResponseHeaderTimeout: 30 * time.Second,
		MaxIdleConns:          32,
		IdleConnTimeout:       90 * time.Second,
	},
	CheckRedirect: func(req *http.Request, via []*http.Request) error {
		if len(via) >= 10 {
			return errors.New("重定向次数过多")
		}
		prev := via[len(via)-1]
		if rng := prev.Header.Get("Range"); rng != "" && req.Header.Get("Range") == "" {
			req.Header.Set("Range", rng)
		}
		if req.URL.Host != prev.URL.Host {
			req.Header.Del("Authorization")
			req.Header.Del("Cookie")
		}
		return nil
	},
}

func strmOpener(target string) Opener {
	return func(ctx context.Context, rng string) (*http.Response, error) {
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
		if err != nil {
			return nil, err
		}
		req.Header.Set("User-Agent", "TrackFerry/1.0")
		if rng != "" {
			req.Header.Set("Range", rng)
		}
		resp, err := strmClient.Do(req)
		if err != nil {
			return nil, err
		}
		// 要后半段时的 416 是“后面没有了”，不是出错：照原样交出去，播放器才知道已经放完。
		if resp.StatusCode == http.StatusRequestedRangeNotSatisfiable && !fromStart(rng) {
			return resp, nil
		}
		if resp.StatusCode != http.StatusOK && resp.StatusCode != http.StatusPartialContent {
			resp.Body.Close()
			return nil, fmt.Errorf("直链返回状态码 %d", resp.StatusCode)
		}
		return resp, nil
	}
}

// resolveSTRM 解析本地 .strm 文件，返回可代理远程流或本地目标文件的 item 及推断扩展名。
func (s *Server) resolveSTRM(p, label string) (*item, string, error) {
	parsed, err := audio.ParseSTRM(p)
	if err != nil {
		return nil, "", errors.New("无效的 .strm 文件")
	}
	if label == "" {
		label = filepath.Base(p)
	}
	if parsed.Kind == audio.STRMLocal {
		fi, err := os.Stat(parsed.Target)
		if err != nil || !fi.Mode().IsRegular() {
			return nil, "", errors.New("strm 指向的本地文件不可读")
		}
		ext := strings.ToLower(filepath.Ext(parsed.Target))
		// 本地目标可以在曲库外（如外接盘），只放行能播的音频，免得一个 .strm 借播放链接读出配置、密钥等任意文件。
		if audioTypes[ext] == "" {
			return nil, "", errors.New("strm 指向的本地文件不是音频")
		}
		ctype := mime.TypeByExtension(ext)
		if ctype == "" {
			ctype = audioTypes[ext]
		}
		return &item{
			h:     &Handle{Label: label},
			path:  parsed.Target,
			ctype: ctype,
			name:  filepath.Base(parsed.Target),
		}, ext, nil
	}
	ext := audio.STRMInnerExt(p, parsed.Target)
	ctype := audioTypes[ext]
	if ext == "" {
		ext = ".mp3"
	}
	if ctype == "" {
		ctype = "application/octet-stream"
	}
	name := audio.StripMediaExt(filepath.Base(p)) + ext
	return &item{
		h:     &Handle{Label: label},
		open:  strmOpener(parsed.Target),
		ctype: ctype,
		name:  name,
	}, ext, nil
}
