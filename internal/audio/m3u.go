package audio

import (
	"bufio"
	"errors"
	"io"
	"net/url"
	"os"
	"path"
	"strconv"
	"strings"
	"time"
)

// M3UKind 区分 .m3u8/.m3u 文件是 HLS 分片音频流，还是普通歌曲列表歌单。
type M3UKind int

const (
	M3UKindPlaylist M3UKind = iota + 1
	M3UKindHLS
)

// M3UEntry 是 M3U/M3U8 文件里的一条有效条目。
type M3UEntry struct {
	Location string
	Title    string
	Duration time.Duration
}

// M3U 是解析 .m3u8/.m3u 文件后的结构化结果。
type M3U struct {
	Kind     M3UKind
	Duration time.Duration // HLS 音频流时为所有分片 #EXTINF 累加的估算总时长
	Entries  []M3UEntry
}

const maxM3UBytes = 2 << 20

var errInvalidM3U = errors.New("invalid m3u file")

// hlsTags 覆盖标准 HLS 主播放列表与媒体分片播放列表的特征标签。
var hlsTags = []string{
	"#EXT-X-TARGETDURATION",
	"#EXT-X-STREAM-INF",
	"#EXT-X-MEDIA-SEQUENCE",
	"#EXT-X-VERSION",
	"#EXT-X-PLAYLIST-TYPE",
	"#EXT-X-MAP",
	"#EXT-X-ENDLIST",
	"#EXT-X-BYTERANGE",
	"#EXT-X-KEY",
	"#EXT-X-MEDIA",
	"#EXT-X-INDEPENDENT-SEGMENTS",
	"#EXT-X-DISCONTINUITY",
}

// ParseM3U 读取并解析本地 .m3u8 / .m3u 文件，自动判别 HLS 音频流与普通歌单。
func ParseM3U(p string) (M3U, error) {
	f, err := os.Open(p)
	if err != nil {
		return M3U{}, err
	}
	defer f.Close()
	raw, err := io.ReadAll(io.LimitReader(f, maxM3UBytes+1))
	if err != nil {
		return M3U{}, err
	}
	if len(raw) > maxM3UBytes {
		return M3U{}, errInvalidM3U
	}
	return ParseM3UContent(string(raw))
}

// ParseM3UContent 解析 M3U/M3U8 文本内容。
func ParseM3UContent(text string) (M3U, error) {
	text = strings.TrimPrefix(text, "\ufeff")
	text = strings.ReplaceAll(text, "\r\n", "\n")
	text = strings.ReplaceAll(text, "\r", "\n")

	var out M3U
	out.Kind = M3UKindPlaylist
	var pendingTitle string
	var pendingDur time.Duration
	var totalSeconds float64

	sc := bufio.NewScanner(strings.NewReader(text))
	// 允许较长的 URL/属性行（默认 64KB 可能不够超长签名直链）。
	sc.Buffer(make([]byte, 0, 64*1024), 512*1024)
	for sc.Scan() {
		line := strings.TrimSpace(sc.Text())
		if line == "" {
			continue
		}
		if strings.HasPrefix(line, "#") {
			upper := strings.ToUpper(line)
			if isHLSTag(upper) {
				out.Kind = M3UKindHLS
			}
			if strings.HasPrefix(upper, "#EXTINF:") {
				sec, title := parseExtInf(line[len("#EXTINF:"):])
				if sec > 0 {
					pendingDur = time.Duration(sec * float64(time.Second))
					totalSeconds += sec
				} else {
					pendingDur = 0
				}
				pendingTitle = title
			}
			continue
		}
		out.Entries = append(out.Entries, M3UEntry{
			Location: line,
			Title:    pendingTitle,
			Duration: pendingDur,
		})
		pendingTitle = ""
		pendingDur = 0
	}
	if err := sc.Err(); err != nil {
		return M3U{}, err
	}
	if len(out.Entries) == 0 {
		return M3U{}, errInvalidM3U
	}
	if out.Kind == M3UKindHLS && totalSeconds > 0 {
		out.Duration = time.Duration(totalSeconds * float64(time.Second))
	}
	return out, nil
}

func isHLSTag(upper string) bool {
	for _, tag := range hlsTags {
		if upper == tag || strings.HasPrefix(upper, tag+":") {
			return true
		}
	}
	return false
}

func parseExtInf(rest string) (float64, string) {
	numStr, title, _ := strings.Cut(rest, ",")
	// 兼容 EXTINF 中附带属性（如 "#EXTINF:123 tvg-name=...,歌名"）。
	numStr = strings.TrimSpace(numStr)
	if sp := strings.IndexAny(numStr, " \t"); sp > 0 {
		numStr = numStr[:sp]
	}
	sec, err := strconv.ParseFloat(numStr, 64)
	if err != nil {
		sec = 0
	}
	return sec, strings.TrimSpace(title)
}

// NormalizePlaylistRef 将 M3U/M3U8 歌单里的单条路径规范化为以 "/" 分隔的曲库相对路径或原始路径，
// 供匹配曲库中的本地曲目；忽略远程 http(s):// 链接返回空字符串。
func NormalizePlaylistRef(m3uRelDir, raw string) string {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return ""
	}
	lower := strings.ToLower(raw)
	if strings.HasPrefix(lower, "http://") || strings.HasPrefix(lower, "https://") {
		return ""
	}
	if strings.HasPrefix(lower, "file://") {
		if u, err := url.Parse(raw); err == nil && u.Path != "" {
			if decoded, derr := url.PathUnescape(u.Path); derr == nil {
				raw = decoded
			} else {
				raw = u.Path
			}
		}
	} else if strings.Contains(raw, "%") {
		// 许多播放器导出的相对 M3U8 会对中文和空格做 URL 编码（如 %E6%99%B4%E5%A4%A9.flac）。
		if decoded, err := url.PathUnescape(raw); err == nil {
			raw = decoded
		}
	}
	// 统一 Windows 路径分隔符。
	raw = strings.ReplaceAll(raw, "\\", "/")
	// 去掉 Windows 盘符前缀（如 C:/Music/a.mp3 → /Music/a.mp3）以便后续做后缀匹配。
	if len(raw) >= 2 && raw[1] == ':' && ((raw[0] >= 'a' && raw[0] <= 'z') || (raw[0] >= 'A' && raw[0] <= 'Z')) {
		raw = raw[2:]
		if !strings.HasPrefix(raw, "/") {
			raw = "/" + raw
		}
	}
	if strings.HasPrefix(raw, "/") {
		return path.Clean(raw)
	}
	// 相对路径：相对于该 .m3u8 所在的曲库相对目录解析。
	if m3uRelDir == "" || m3uRelDir == "." {
		return path.Clean(raw)
	}
	return path.Clean(m3uRelDir + "/" + raw)
}
