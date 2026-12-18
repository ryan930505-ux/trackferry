package online

import (
	"context"
	"io"
	"net/http"
	"time"
)

// 洛雪取流码率回退与音频头探测（定制功能，独立于上游取流主流程）。
//
// 洛雪聚合的各平台会按歌曲和码率返回加密容器（如 .mflac）或被截断的文件：HTTP 200、
// Content-Type 也可能标成音频，但开头不是任何可播放容器。v1.26 通用的 check 只按 MP3
// 时长判定，会把真 FLAC/M4A 误判成“没有音频”。因此洛雪通过 Trusted 扩展点自行探测：
// 按码率阶梯逐个读取首字节，只认容器魔数，选中第一个确实是音频的地址再交给播放器。

// 编译期保证 Lx 走的是上游预留的 Trusted 扩展点，而不是改动 tryAt 主流程。
var _ Trusted = (*Lx)(nil)

const (
	// lxProbeTimeout 是单个码率首字节探测的时间上限；内网回源通常很快，
	// 某个平台挂住时不应拖垮整首轮询。
	lxProbeTimeout = 8 * time.Second
	// lxHeadBytes 足以覆盖 ID3 头之后的容器标记；这里只判断“是不是音频”，不计算时长。
	lxHeadBytes = 64 << 10
)

// lxFalls 是高音质下的尝试顺序：平台自有最佳形式（空码率）→ 320k → 128k。
// 哪一档会坏因歌而异（酷我某首可能是加密 flac、小码率反而能播，另一首正好相反），
// 所以逐档尝试，直到有一档是真音频。
var lxFalls = []string{"", "320", "128"}

// lxRates 按听众选择给出一次取流要尝试的码率：标准音质直接请求小码率 128，
// 阶梯是用来“找到能播的那一档”的，不是在已选标准音质时再逐级问一遍。
func lxRates(q Quality) []string {
	if q == Standard {
		return []string{"128"}
	}
	return lxFalls
}

// Trust implements Trusted for 洛雪. It probes each rate's first bytes itself; once one is
// recognised audio the generic MP3-duration check is skipped, since 洛雪 may hand over FLAC,
// M4A or another container. When no rate holds audio it returns ok=false and the caller falls
// back to the ordinary probe/error path, so the song is skipped rather than played as silence.
func (l *Lx) Trust(ctx context.Context, _ string, c Candidate) (Stream, bool) {
	for _, rate := range lxRates(QualityOf(ctx)) {
		u, err := l.ResolveAt(ctx, c, rate)
		if err != nil || ctx.Err() != nil {
			continue
		}
		if ok, err := l.plays(ctx, u); err != nil || !ok {
			continue
		}
		// 时长沿用搜索结果自带值；洛雪聚合源不保证探测得到真实时长，与旧版行为一致。
		return Stream{URL: u, Duration: c.Duration, Type: "audio/mpeg"}, true
	}
	return Stream{}, false
}

// plays reports whether u starts with bytes of a playable audio container. Only the first
// bytes are read. The response Content-Type is deliberately not trusted: an encrypted file
// can still be served as audio/mpeg.
func (l *Lx) plays(ctx context.Context, u string) (bool, error) {
	ctx, cancel := context.WithTimeout(ctx, lxProbeTimeout)
	defer cancel()

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return false, err
	}
	req.Header.Set("User-Agent", userAgent)

	resp, err := l.Client.Do(req)
	if err != nil {
		return false, err
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK && resp.StatusCode != http.StatusPartialContent {
		return false, httpError(resp.StatusCode)
	}

	head, _ := io.ReadAll(io.LimitReader(resp.Body, lxHeadBytes))
	return AudioHead(head), nil
}

// AudioHead reports whether b begins with a recognised audio container marker. It only looks
// at magic bytes, never at the declared content type or a claimed length.
func AudioHead(b []byte) bool {
	if len(b) >= 4 {
		switch string(b[:4]) {
		case "fLaC", "OggS", "RIFF", "FORM": // FLAC / Ogg / WAV / AIFF
			return true
		}
		if len(b) >= 12 && string(b[4:8]) == "ftyp" { // MP4/M4A box: size, then "ftyp"
			return true
		}
	}
	if len(b) >= 3 && string(b[:3]) == "ID3" { // MP3 with an ID3 tag
		return true
	}
	if len(b) >= 2 && b[0] == 0xff && b[1]&0xe0 == 0xe0 { // bare MPEG frame: MP3 or ADTS AAC
		return true
	}
	return false
}
