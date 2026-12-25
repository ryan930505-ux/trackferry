package lists

import (
	"archive/zip"
	"bufio"
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/csv"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/url"
	"path"
	"path/filepath"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"trackferry/internal/audio"
	"trackferry/internal/names"
	"trackferry/internal/online"
	"trackferry/internal/store"
)

// TransferSchemaVersion 标识 TrackFerry 歌单导出 JSON 的结构版本，便于跨机无损迁移与向后兼容。
const TransferSchemaVersion = 1

// 冲突处理策略。
const (
	ConflictMerge   = "merge"   // 合并去重（默认推荐）
	ConflictCopy    = "copy"    // 新建副本
	ConflictReplace = "replace" // 覆盖替换
)

// ExportBundle 是结构化 JSON 导出的顶层格式（严格脱敏，不含服务器地址、凭据或网盘签名直链）。
type ExportBundle struct {
	SchemaVersion int              `json:"schema_version"`
	App           string           `json:"app"`
	ExportedAt    string           `json:"exported_at"`
	Playlists     []ExportPlaylist `json:"playlists"`
}

// ExportPlaylist 表示单个导出的歌单（或收藏）。
type ExportPlaylist struct {
	Name        string        `json:"name"`
	IsFavorites bool          `json:"is_favorites,omitempty"`
	Tracks      []ExportTrack `json:"tracks"`
}

// ExportTrack 表示单首导出曲目的脱敏元信息。
type ExportTrack struct {
	Path       string `json:"path,omitempty"`
	GUID       string `json:"guid,omitempty"`
	Online     string `json:"online,omitempty"`
	Title      string `json:"title"`
	Artist     string `json:"artist,omitempty"`
	Album      string `json:"album,omitempty"`
	DurationMS int64  `json:"duration_ms,omitempty"`
}

// ParsedPlaylist 是从任意支持格式（M3U8 / JSON / CSV / 纯文本）解析出的原始歌单。
type ParsedPlaylist struct {
	Name        string        `json:"name"`
	IsFavorites bool          `json:"is_favorites,omitempty"`
	Tracks      []ExportTrack `json:"tracks"`
}

// ImportPreviewReq 为导入预检请求。
type ImportPreviewReq struct {
	Format       string `json:"format,omitempty"` // auto | json | m3u8 | csv | text
	Filename     string `json:"filename,omitempty"`
	Content      string `json:"content"`
	PlaylistName string `json:"playlist_name,omitempty"`
}

// MatchAlt 是 L3 元数据匹配时提供给用户手动换版本的备选曲库曲目。
type MatchAlt struct {
	TrackID    int64  `json:"track_id"`
	Title      string `json:"title"`
	Artist     string `json:"artist"`
	Album      string `json:"album,omitempty"`
	Format     string `json:"format,omitempty"`
	DurationMS int64  `json:"duration_ms,omitempty"`
	Path       string `json:"path,omitempty"`
}

// PreviewItem 是四级漏斗匹配后的单条预检结果。
type PreviewItem struct {
	Index         int        `json:"index"`
	RawTitle      string     `json:"raw_title"`
	RawArtist     string     `json:"raw_artist,omitempty"`
	RawAlbum      string     `json:"raw_album,omitempty"`
	RawPath       string     `json:"raw_path,omitempty"`
	DurationMS    int64      `json:"duration_ms,omitempty"`
	Status        string     `json:"status"`                // "library" | "online" | "fallback" | "unmatched"
	MatchLevel    string     `json:"match_level,omitempty"` // "L1" | "L2" | "L3" | "L4"
	TrackID       int64      `json:"track_id,omitempty"`
	MatchedTitle  string     `json:"matched_title,omitempty"`
	MatchedArtist string     `json:"matched_artist,omitempty"`
	MatchedAlbum  string     `json:"matched_album,omitempty"`
	MatchedFormat string     `json:"matched_format,omitempty"`
	OnlineKey     string     `json:"online_key,omitempty"`
	Alternatives  []MatchAlt `json:"alternatives,omitempty"`
}

// PreviewStats 汇总单个歌单预检后的各级别命中数量。
type PreviewStats struct {
	Total          int `json:"total"`
	MatchedLibrary int `json:"matched_library"`
	MatchedOnline  int `json:"matched_online"`
	FallbackName   int `json:"fallback_name"`
	Unmatched      int `json:"unmatched"`
}

// PreviewPlaylist 是单个歌单的完整预检报告。
type PreviewPlaylist struct {
	Name          string        `json:"name"`
	IsFavorites   bool          `json:"is_favorites,omitempty"`
	ExistingID    string        `json:"existing_id,omitempty"`
	ExistingCount int           `json:"existing_count,omitempty"`
	ExistingHash  string        `json:"existing_hash,omitempty"`
	Stats         PreviewStats  `json:"stats"`
	Items         []PreviewItem `json:"items"`
}

// ImportPreview 为两阶段导入第一步（Dry-Run 预检）的返回结果。
type ImportPreview struct {
	DetectedFormat string            `json:"detected_format"`
	Playlists      []PreviewPlaylist `json:"playlists"`
}

// CommitItem 为用户确认后的单条写入曲目。
type CommitItem struct {
	TrackID    int64  `json:"track_id,omitempty"`
	OnlineKey  string `json:"online_key,omitempty"`
	Title      string `json:"title,omitempty"`
	Artist     string `json:"artist,omitempty"`
	Album      string `json:"album,omitempty"`
	DurationMS int64  `json:"duration_ms,omitempty"`
	Skip       bool   `json:"skip,omitempty"`
}

// CommitPlaylist 为用户确认后的单个待写入歌单。
type CommitPlaylist struct {
	Name         string       `json:"name"`
	IsFavorites  bool         `json:"is_favorites,omitempty"`
	ExpectedID   string       `json:"expected_id,omitempty"`
	ExpectedHash string       `json:"expected_hash,omitempty"`
	Items        []CommitItem `json:"items"`
}

// ImportRejectedError 表示提交前校验拦截的明确业务错误（如零条覆盖、超限、目标变化或权限不足）。
type ImportRejectedError struct {
	Code    string
	Message string
}

func (e *ImportRejectedError) Error() string { return e.Message }

// ImportCommitReq 为两阶段导入第二步（确认落库）的请求。
type ImportCommitReq struct {
	Conflict        string           `json:"conflict"` // merge | copy | replace
	IncludeFallback bool             `json:"include_fallback"`
	Playlists       []CommitPlaylist `json:"playlists"`
}

// CommittedPlaylist 记录单个歌单落库后的统计。
type CommittedPlaylist struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	Action  string `json:"action"` // created | merged | replaced | copied | favorites
	Added   int    `json:"added"`
	Skipped int    `json:"skipped"`
	Total   int    `json:"total"`
	Warning string `json:"warning,omitempty"`
}

// ImportCommitResult 返回本次确认导入的汇总。
type ImportCommitResult struct {
	Imported []CommittedPlaylist `json:"imported"`
}

var (
	safeOnlinePrefix = map[string]bool{"netease": true, "kuwo": true, "kugou": true, "migu": true}
	leadingIndexRe   = regexp.MustCompile(`^\s*\d{1,4}\s*[\.\)、\-\s]\s*`)
	bracketTitleRe   = regexp.MustCompile(`^《([^》]+)》\s*[-—–·\s]*(.*)$`)
	drivePrefixRe    = regexp.MustCompile(`^[A-Za-z]:[\\/]`)
)

// sanitizeOnlineKey 仅保留公开平台歌曲标识（过滤任何带 URL、凭据或未知前缀的键）。
func sanitizeOnlineKey(key string) string {
	key = strings.TrimSpace(key)
	src, id, ok := strings.Cut(key, ":")
	if !ok || !safeOnlinePrefix[src] || id == "" || strings.ContainsAny(id, " \t\r\n/?#&") {
		return ""
	}
	return src + ":" + id
}

// sanitizeRelPath 确保导出路径是安全相对路径，绝不泄露本机绝对目录、内网地址或 URL 参数。
func sanitizeRelPath(p string) string {
	p = strings.TrimSpace(strings.ReplaceAll(p, "\\", "/"))
	if p == "" {
		return ""
	}
	low := strings.ToLower(p)
	if strings.Contains(low, "://") || strings.HasPrefix(p, "/") || drivePrefixRe.MatchString(p) {
		return ""
	}
	// 跳过带虚拟音乐服前缀的路径（改由 GUID / 元数据标识）
	for _, pref := range []string{"fn:", "nd:", "jf:", "em:"} {
		if strings.HasPrefix(p, pref) {
			return ""
		}
	}
	cleaned := path.Clean(p)
	if cleaned == "." || strings.HasPrefix(cleaned, "../") || cleaned == ".." {
		return ""
	}
	return cleaned
}

// BuildExportPlaylist 将一组 Entry 转换为脱敏的 ExportPlaylist。
func BuildExportPlaylist(name string, isFavorites bool, entries []Entry) ExportPlaylist {
	tracks := make([]ExportTrack, 0, len(entries))
	for _, e := range entries {
		et := ExportTrack{
			Title:      strings.TrimSpace(e.Title),
			Artist:     strings.TrimSpace(e.Artist),
			Album:      strings.TrimSpace(e.Album),
			DurationMS: e.DurationMS,
		}
		if e.Track != nil {
			if rel := sanitizeRelPath(e.Track.Path); rel != "" {
				et.Path = rel
			}
			if e.Track.GUID != "" {
				et.GUID = e.Track.GUID
			}
			if et.Title == "" {
				et.Title = e.Track.Title
			}
			if et.Artist == "" {
				et.Artist = e.Track.Artist
			}
			if et.Album == "" {
				et.Album = e.Track.Album
			}
			if et.DurationMS == 0 {
				et.DurationMS = e.Track.DurationMS
			}
		}
		if e.Key != "" && !e.ByName {
			if safe := sanitizeOnlineKey(e.Key); safe != "" {
				et.Online = safe
			}
		}
		if et.Title == "" && et.Path == "" && et.Online == "" {
			continue
		}
		tracks = append(tracks, et)
	}
	return ExportPlaylist{
		Name:        strings.TrimSpace(name),
		IsFavorites: isFavorites,
		Tracks:      tracks,
	}
}

// MarshalBundleJSON 将一个或多个歌单序列化为带 schema_version 的 TrackFerry 脱敏 JSON。
func MarshalBundleJSON(playlists []ExportPlaylist) ([]byte, error) {
	b := ExportBundle{
		SchemaVersion: TransferSchemaVersion,
		App:           "TrackFerry",
		ExportedAt:    time.Now().UTC().Format(time.RFC3339),
		Playlists:     playlists,
	}
	return json.MarshalIndent(b, "", "  ")
}

// MarshalM3U8 导出标准 UTF-8 M3U8 歌单：始终写 #EXTINF:<秒数>,<歌手> - <歌名>，路径仅写脱敏相对路径。
func MarshalM3U8(pl ExportPlaylist) string {
	var b strings.Builder
	b.WriteString("#EXTM3U\n")
	if pl.Name != "" {
		b.WriteString("#PLAYLIST:")
		b.WriteString(strings.ReplaceAll(pl.Name, "\n", " "))
		b.WriteByte('\n')
	}
	for _, t := range pl.Tracks {
		sec := int(t.DurationMS / 1000)
		if sec <= 0 {
			sec = -1
		}
		label := strings.TrimSpace(t.Title)
		if t.Artist != "" && label != "" {
			label = t.Artist + " - " + label
		} else if label == "" {
			label = t.Artist
		}
		label = strings.NewReplacer("\r", "", "\n", " ").Replace(label)
		fmt.Fprintf(&b, "#EXTINF:%d,%s\n", sec, label)
		if t.Online != "" {
			fmt.Fprintf(&b, "#EXT-X-TF-ONLINE:%s\n", t.Online)
		}
		if t.Album != "" {
			fmt.Fprintf(&b, "#EXTALB:%s\n", strings.NewReplacer("\r", "", "\n", " ").Replace(t.Album))
		}
		if t.Path != "" {
			b.WriteString(t.Path)
			b.WriteByte('\n')
		} else {
			// 非本地路径（如音乐服或在线歌曲）写出干净虚拟名，确保第三方解析器也能配合 #EXTINF 识别
			virtual := safeFilename(label)
			if virtual == "" {
				virtual = "track"
			}
			b.WriteString(virtual + ".mp3\n")
		}
	}
	return b.String()
}

// MarshalExportZip 将全部歌单（含收藏）打包为 ZIP：根目录含无损 JSON 备份 + 各歌单独立 .m3u8。
func MarshalExportZip(playlists []ExportPlaylist) ([]byte, error) {
	return MarshalExportZipWithManifest(playlists, nil)
}

func MarshalExportZipWithManifest(playlists []ExportPlaylist, skipped []string) ([]byte, error) {
	var buf bytes.Buffer
	zw := zip.NewWriter(&buf)

	jsonBytes, err := MarshalBundleJSON(playlists)
	if err != nil {
		return nil, err
	}
	if w, err := zw.Create("trackferry-playlists.json"); err != nil {
		return nil, err
	} else if _, err := w.Write(jsonBytes); err != nil {
		return nil, err
	}

	var manifest strings.Builder
	manifest.WriteString("TrackFerry 歌单备份清单\n")
	manifest.WriteString("导出时间: " + time.Now().UTC().Format(time.RFC3339) + "\n")
	manifest.WriteString(fmt.Sprintf("已导出歌单数: %d\n", len(playlists)))
	for _, pl := range playlists {
		manifest.WriteString(fmt.Sprintf("  - %s (%d 首)\n", pl.Name, len(pl.Tracks)))
	}
	if len(skipped) > 0 {
		manifest.WriteString(fmt.Sprintf("\n未能导出的项 (%d):\n", len(skipped)))
		for _, s := range skipped {
			manifest.WriteString("  - " + s + "\n")
		}
	}
	if w, err := zw.Create("manifest.txt"); err != nil {
		return nil, err
	} else if _, err := io.WriteString(w, manifest.String()); err != nil {
		return nil, err
	}

	usedNames := map[string]int{}
	for _, pl := range playlists {
		base := safeFilename(pl.Name)
		if pl.IsFavorites && base == "" {
			base = "我的收藏"
		}
		if base == "" {
			base = "未命名歌单"
		}
		usedNames[strings.ToLower(base)]++
		if n := usedNames[strings.ToLower(base)]; n > 1 {
			base = fmt.Sprintf("%s (%d)", base, n)
		}
		entryPath := "m3u8/" + base + ".m3u8"
		w, err := zw.Create(entryPath)
		if err != nil {
			return nil, err
		}
		if _, err := io.WriteString(w, MarshalM3U8(pl)); err != nil {
			return nil, err
		}
	}
	if err := zw.Close(); err != nil {
		return nil, err
	}
	return buf.Bytes(), nil
}

func safeFilename(name string) string {
	name = strings.TrimSpace(name)
	repl := strings.NewReplacer("/", "_", "\\", "_", ":", "_", "*", "_", "?", "_", "\"", "_", "<", "_", ">", "_", "|", "_", "\r", "", "\n", " ")
	out := strings.TrimSpace(repl.Replace(name))
	if utf8.RuneCountInString(out) > 64 {
		out = string([]rune(out)[:64])
	}
	return out
}

// ParseTransfer 自动识别并解析 M3U8/M3U、TrackFerry JSON、CSV 或纯文本歌单内容。
func ParseTransfer(format, filename, content, defaultName string) (string, []ParsedPlaylist, error) {
	content = strings.TrimPrefix(content, "\xef\xbb\xbf")
	if strings.TrimSpace(content) == "" {
		return "", nil, errors.New("导入内容为空")
	}
	fallbackName := strings.TrimSpace(defaultName)
	if fallbackName == "" && filename != "" {
		base := filepath.Base(strings.ReplaceAll(filename, "\\", "/"))
		fallbackName = strings.TrimSpace(strings.TrimSuffix(base, filepath.Ext(base)))
	}
	if fallbackName == "" {
		fallbackName = "导入歌单"
	}

	detected := detectTransferFormat(format, filename, content)
	switch detected {
	case "json":
		pls, err := parseJSONTransfer(content, fallbackName)
		return "json", pls, err
	case "m3u8":
		pl, err := parseM3UTransfer(content, fallbackName)
		if err != nil {
			return "m3u8", nil, err
		}
		return "m3u8", []ParsedPlaylist{pl}, nil
	case "csv":
		pls, err := parseCSVTransfer(content, fallbackName)
		return "csv", pls, err
	default:
		pl := parseTextTransfer(content, fallbackName)
		if len(pl.Tracks) == 0 {
			return "text", nil, errors.New("未识别到有效歌曲条目")
		}
		return "text", []ParsedPlaylist{pl}, nil
	}
}

func detectTransferFormat(hint, filename, content string) string {
	switch strings.ToLower(strings.TrimSpace(hint)) {
	case "json":
		return "json"
	case "m3u", "m3u8":
		return "m3u8"
	case "csv":
		return "csv"
	case "text", "txt":
		return "text"
	}
	ext := strings.ToLower(filepath.Ext(strings.TrimSpace(filename)))
	switch ext {
	case ".json":
		return "json"
	case ".m3u", ".m3u8":
		return "m3u8"
	case ".csv":
		return "csv"
	}
	trimmed := strings.TrimSpace(content)
	if strings.HasPrefix(trimmed, "{") || strings.HasPrefix(trimmed, "[") {
		if json.Valid([]byte(trimmed)) {
			return "json"
		}
	}
	if strings.HasPrefix(trimmed, "#EXTM3U") || strings.Contains(trimmed, "\n#EXTINF:") || strings.HasPrefix(trimmed, "#EXTINF:") {
		return "m3u8"
	}
	// 检查首行是否像 CSV 表头（包含逗号且至少出现一个常见列名）
	firstLine, _, _ := strings.Cut(trimmed, "\n")
	if strings.Count(firstLine, ",") >= 1 && looksLikeCSVHeader(firstLine) {
		return "csv"
	}
	return "text"
}

func looksLikeCSVHeader(line string) bool {
	r := csv.NewReader(strings.NewReader(line))
	cols, err := r.Read()
	if err != nil || len(cols) < 2 {
		return false
	}
	for _, c := range cols {
		if classifyCSVColumn(c) != "" {
			return true
		}
	}
	return false
}

func parseJSONTransfer(content, fallbackName string) ([]ParsedPlaylist, error) {
	var bundle ExportBundle
	if err := json.Unmarshal([]byte(content), &bundle); err == nil && len(bundle.Playlists) > 0 {
		out := make([]ParsedPlaylist, 0, len(bundle.Playlists))
		for _, p := range bundle.Playlists {
			name := strings.TrimSpace(p.Name)
			if name == "" {
				if p.IsFavorites {
					name = "我的收藏"
				} else {
					name = fallbackName
				}
			}
			out = append(out, ParsedPlaylist{Name: name, IsFavorites: p.IsFavorites, Tracks: p.Tracks})
		}
		return out, nil
	}
	var single ExportPlaylist
	if err := json.Unmarshal([]byte(content), &single); err == nil && len(single.Tracks) > 0 {
		name := strings.TrimSpace(single.Name)
		if name == "" {
			name = fallbackName
		}
		return []ParsedPlaylist{{Name: name, IsFavorites: single.IsFavorites, Tracks: single.Tracks}}, nil
	}
	var bare []ExportTrack
	if err := json.Unmarshal([]byte(content), &bare); err == nil && len(bare) > 0 {
		return []ParsedPlaylist{{Name: fallbackName, Tracks: bare}}, nil
	}
	return nil, errors.New("JSON 歌单格式无法识别，请确认包含 playlists 或 tracks 字段")
}

func parseM3UTransfer(content, fallbackName string) (ParsedPlaylist, error) {
	pl := ParsedPlaylist{Name: fallbackName}
	sc := bufio.NewScanner(strings.NewReader(content))
	sc.Buffer(make([]byte, 4096), 2<<20)

	var pendingTitle, pendingArtist, pendingAlbum, pendingOnline string
	var pendingDurMS int64

	for sc.Scan() {
		line := strings.TrimSpace(sc.Text())
		if line == "" {
			continue
		}
		if strings.HasPrefix(line, "#") {
			if rest, ok := strings.CutPrefix(line, "#PLAYLIST:"); ok {
				if n := strings.TrimSpace(rest); n != "" {
					pl.Name = n
				}
			} else if rest, ok := strings.CutPrefix(line, "#EXTINF:"); ok {
				durPart, label, _ := strings.Cut(rest, ",")
				durPart = strings.TrimSpace(durPart)
				if sp := strings.IndexAny(durPart, " \t"); sp > 0 {
					durPart = durPart[:sp]
				}
				if sec, err := strconv.ParseFloat(durPart, 64); err == nil && sec > 0 {
					pendingDurMS = int64(sec * 1000)
				}
				pendingArtist, pendingTitle = splitArtistTitle(strings.TrimSpace(label))
			} else if rest, ok := strings.CutPrefix(line, "#EXTALB:"); ok {
				pendingAlbum = strings.TrimSpace(rest)
			} else if rest, ok := strings.CutPrefix(line, "#EXT-X-TF-ONLINE:"); ok {
				pendingOnline = sanitizeOnlineKey(rest)
			}
			continue
		}

		// 跳过明显是 HLS 分片 URL（如 .ts / .m4s）
		cleanPath := decodeM3UPath(line)
		t := ExportTrack{
			Path:       cleanPath,
			Online:     pendingOnline,
			Title:      pendingTitle,
			Artist:     pendingArtist,
			Album:      pendingAlbum,
			DurationMS: pendingDurMS,
		}
		if t.Title == "" && cleanPath != "" {
			base := filepath.Base(strings.ReplaceAll(cleanPath, "\\", "/"))
			title, artist := audio.FromName(base)
			t.Title = title
			if t.Artist == "" {
				t.Artist = artist
			}
		}
		if t.Title != "" || t.Path != "" || t.Online != "" {
			pl.Tracks = append(pl.Tracks, t)
		}
		pendingTitle, pendingArtist, pendingAlbum, pendingOnline, pendingDurMS = "", "", "", "", 0
	}
	if len(pl.Tracks) == 0 {
		return pl, errors.New("M3U8 文件中没有解析到歌曲条目")
	}
	return pl, nil
}

func decodeM3UPath(raw string) string {
	raw = strings.TrimSpace(raw)
	if rest, ok := strings.CutPrefix(raw, "file://"); ok {
		if u, err := url.PathUnescape(rest); err == nil {
			raw = u
		} else {
			raw = rest
		}
	}
	if strings.HasPrefix(strings.ToLower(raw), "http://") || strings.HasPrefix(strings.ToLower(raw), "https://") {
		return ""
	}
	return strings.ReplaceAll(raw, "\\", "/")
}

func classifyCSVColumn(col string) string {
	k := strings.ToLower(strings.TrimSpace(strings.TrimPrefix(col, "\xef\xbb\xbf")))
	switch k {
	case "title", "track", "track name", "song", "song name", "name", "歌名", "歌曲", "歌曲名", "曲名", "标题":
		return "title"
	case "artist", "artists", "artist name", "artist name(s)", "singer", "performer", "歌手", "艺术家", "演唱者", "艺人":
		return "artist"
	case "album", "album name", "专辑", "专辑名":
		return "album"
	case "duration", "duration_ms", "duration (ms)", "track duration (ms)", "length", "时长":
		return "duration"
	case "path", "file", "filepath", "file path", "路径", "文件路径":
		return "path"
	case "online", "key", "online_key", "平台标识":
		return "online"
	case "playlist", "playlist name", "歌单", "歌单名":
		return "playlist"
	default:
		return ""
	}
}

func parseCSVDurationMS(raw string) int64 {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return 0
	}
	if strings.Contains(raw, ":") {
		parts := strings.Split(raw, ":")
		if len(parts) == 2 {
			m, err1 := strconv.Atoi(strings.TrimSpace(parts[0]))
			s, err2 := strconv.Atoi(strings.TrimSpace(parts[1]))
			if err1 == nil && err2 == nil {
				return int64(m*60+s) * 1000
			}
		}
		return 0
	}
	n, err := strconv.ParseInt(raw, 10, 64)
	if err != nil || n <= 0 {
		return 0
	}
	// 小于 3600 视为秒，否则视为毫秒
	if n < 3600 {
		return n * 1000
	}
	return n
}

func parseCSVTransfer(content, fallbackName string) ([]ParsedPlaylist, error) {
	r := csv.NewReader(strings.NewReader(content))
	r.FieldsPerRecord = -1
	r.LazyQuotes = true
	rows, err := r.ReadAll()
	if err != nil || len(rows) == 0 {
		return nil, errors.New("CSV 解析失败，请检查分隔符和编码")
	}
	colMap := map[string]int{}
	startRow := 0
	for i, col := range rows[0] {
		if role := classifyCSVColumn(col); role != "" {
			if _, exists := colMap[role]; !exists {
				colMap[role] = i
			}
		}
	}
	if len(colMap) > 0 {
		startRow = 1
	} else {
		// 无表头 CSV：默认第 1 列歌名、第 2 列歌手、第 3 列专辑
		colMap["title"] = 0
		if len(rows[0]) > 1 {
			colMap["artist"] = 1
		}
		if len(rows[0]) > 2 {
			colMap["album"] = 2
		}
	}
	get := func(row []string, role string) string {
		idx, ok := colMap[role]
		if !ok || idx < 0 || idx >= len(row) {
			return ""
		}
		return strings.TrimSpace(row[idx])
	}

	byName := map[string]*ParsedPlaylist{}
	order := []string{}
	for _, row := range rows[startRow:] {
		title := get(row, "title")
		artist := get(row, "artist")
		album := get(row, "album")
		p := decodeM3UPath(get(row, "path"))
		on := sanitizeOnlineKey(get(row, "online"))
		dur := parseCSVDurationMS(get(row, "duration"))
		if title == "" && p == "" && on == "" {
			continue
		}
		// Exportify 等导出的多歌手常用分号分隔，统一转为 /
		artist = strings.ReplaceAll(artist, ";", " / ")
		plName := get(row, "playlist")
		if plName == "" {
			plName = fallbackName
		}
		pl, ok := byName[plName]
		if !ok {
			pl = &ParsedPlaylist{Name: plName}
			byName[plName] = pl
			order = append(order, plName)
		}
		pl.Tracks = append(pl.Tracks, ExportTrack{
			Path:       p,
			Online:     on,
			Title:      title,
			Artist:     artist,
			Album:      album,
			DurationMS: dur,
		})
	}
	if len(order) == 0 {
		return nil, errors.New("CSV 中没有解析到有效歌曲行")
	}
	out := make([]ParsedPlaylist, 0, len(order))
	for _, n := range order {
		out = append(out, *byName[n])
	}
	return out, nil
}

func parseTextTransfer(content, fallbackName string) ParsedPlaylist {
	pl := ParsedPlaylist{Name: fallbackName}
	sc := bufio.NewScanner(strings.NewReader(content))
	sc.Buffer(make([]byte, 4096), 1<<20)
	for sc.Scan() {
		line := strings.TrimSpace(sc.Text())
		if line == "" || strings.HasPrefix(line, "#") || strings.HasPrefix(line, "//") {
			continue
		}
		line = leadingIndexRe.ReplaceAllString(line, "")
		line = strings.TrimSpace(line)
		if line == "" {
			continue
		}
		var artist, title string
		if m := bracketTitleRe.FindStringSubmatch(line); len(m) == 3 {
			title = strings.TrimSpace(m[1])
			artist = strings.TrimSpace(m[2])
		} else if strings.Contains(line, "\t") {
			parts := strings.Split(line, "\t")
			title = strings.TrimSpace(parts[0])
			if len(parts) > 1 {
				artist = strings.TrimSpace(parts[1])
			}
		} else {
			artist, title = splitArtistTitle(line)
		}
		if title == "" {
			continue
		}
		pl.Tracks = append(pl.Tracks, ExportTrack{Title: title, Artist: artist})
	}
	return pl
}

// splitArtistTitle 把 "周杰伦 - 晴天" 拆成 (artist, title)；无分隔符时整体作为 title。
func splitArtistTitle(s string) (artist, title string) {
	s = strings.TrimSpace(s)
	for _, sep := range []string{" - ", " — ", " – ", " / ", " | "} {
		if a, t, ok := strings.Cut(s, sep); ok {
			a, t = strings.TrimSpace(a), strings.TrimSpace(t)
			if a != "" && t != "" {
				return a, t
			}
		}
	}
	if a, t, ok := strings.Cut(s, "-"); ok {
		a, t = strings.TrimSpace(a), strings.TrimSpace(t)
		if a != "" && t != "" {
			return a, t
		}
	}
	return "", s
}

// trackMatcher 为预检构建轻量行号倒排索引，仅存下标避免复制多份 TrackRow，支撑 L1/L2/L3/L4 四级漏斗匹配。
type trackMatcher struct {
	rows       []store.TrackRow
	byPath     map[string]int
	byGUID     map[string]int
	bySuffix2  map[string][]int
	byBase     map[string][]int
	byTitle    map[string][]int
	byCoreName map[string][]int
}

type cachedTrackMatcher struct {
	version int64
	count   int
	firstID int64
	lastID  int64
	matcher *trackMatcher
}

var parensRe = regexp.MustCompile(`\s*[\(\[（【][^\)\]）】]{1,40}[\)\]）】]`)

func coreTitle(s string) string {
	return names.Norm(parensRe.ReplaceAllString(s, ""))
}

func newTrackMatcher(rows []store.TrackRow) *trackMatcher {
	m := &trackMatcher{
		rows:       rows,
		byPath:     make(map[string]int, len(rows)),
		byGUID:     make(map[string]int, len(rows)/2),
		bySuffix2:  make(map[string][]int, len(rows)),
		byBase:     make(map[string][]int, len(rows)),
		byTitle:    make(map[string][]int, len(rows)),
		byCoreName: make(map[string][]int, len(rows)),
	}
	for idx, r := range rows {
		if p := strings.ToLower(strings.ReplaceAll(r.Path, "\\", "/")); p != "" {
			m.byPath[p] = idx
			parts := strings.Split(p, "/")
			base := parts[len(parts)-1]
			if base != "" {
				m.byBase[base] = append(m.byBase[base], idx)
			}
			if len(parts) >= 2 {
				suf2 := parts[len(parts)-2] + "/" + base
				m.bySuffix2[suf2] = append(m.bySuffix2[suf2], idx)
			}
		}
		if r.GUID != "" {
			m.byGUID[r.GUID] = idx
		}
		if nt := names.Norm(r.Title); nt != "" {
			m.byTitle[nt] = append(m.byTitle[nt], idx)
		}
		if ct := coreTitle(r.Title); ct != "" {
			m.byCoreName[ct] = append(m.byCoreName[ct], idx)
		}
	}
	return m
}

func (s *Service) getTrackMatcher(ctx context.Context) (*trackMatcher, error) {
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	if s.Lib == nil {
		return newTrackMatcher(nil), nil
	}
	ver := s.Lib.IndexVersion()
	size := s.Lib.Size()
	s.matcherMu.Lock()
	if s.matcherCache != nil && ver > 0 && s.matcherCache.version == ver && s.matcherCache.count == size {
		m := s.matcherCache.matcher
		s.matcherMu.Unlock()
		return m, nil
	}
	s.matcherMu.Unlock()

	// 合并并发冷启动索引构建，避免多个并发预检各自复制一遍全库并分配多份索引
	s.matcherBuildMu.Lock()
	defer s.matcherBuildMu.Unlock()
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	ver = s.Lib.IndexVersion()
	size = s.Lib.Size()
	s.matcherMu.Lock()
	if s.matcherCache != nil && ver > 0 && s.matcherCache.version == ver && s.matcherCache.count == size {
		m := s.matcherCache.matcher
		s.matcherMu.Unlock()
		return m, nil
	}
	s.matcherMu.Unlock()

	rows := s.Lib.AllTracks()
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	var firstID, lastID int64
	if len(rows) > 0 {
		firstID, lastID = rows[0].ID, rows[len(rows)-1].ID
	}
	s.matcherMu.Lock()
	if s.matcherCache != nil && s.matcherCache.version == ver && s.matcherCache.count == len(rows) &&
		s.matcherCache.firstID == firstID && s.matcherCache.lastID == lastID {
		m := s.matcherCache.matcher
		s.matcherMu.Unlock()
		return m, nil
	}
	s.matcherMu.Unlock()

	m := newTrackMatcher(rows)
	s.matcherMu.Lock()
	s.matcherCache = &cachedTrackMatcher{
		version: ver,
		count:   len(rows),
		firstID: firstID,
		lastID:  lastID,
		matcher: m,
	}
	s.matcherMu.Unlock()
	return m, nil
}

func formatQualityBonus(format string) int {
	switch strings.ToLower(format) {
	case "flac", "wav", "alac", "aiff", "dsf", "dff", "ape":
		return 8
	case "m4a", "aac", "ogg", "opus":
		return 4
	default:
		return 2
	}
}

func scoreCandidate(want ExportTrack, row store.TrackRow) int {
	score := 0
	wt := names.Norm(want.Title)
	rt := names.Norm(row.Title)
	if wt != "" && wt == rt {
		score += 50
	} else if coreTitle(want.Title) != "" && coreTitle(want.Title) == coreTitle(row.Title) {
		score += 35
	}
	wa := names.Norm(want.Artist)
	ra := names.Norm(row.Artist)
	if wa != "" && ra != "" {
		switch {
		case wa == ra:
			score += 40
		case strings.Contains(ra, wa) || strings.Contains(wa, ra):
			score += 28
		default:
			score -= 25
		}
	}
	if want.Album != "" && row.Album != "" {
		if names.Norm(want.Album) == names.Norm(row.Album) {
			score += 12
		}
	}
	if want.DurationMS > 0 && row.DurationMS > 0 {
		diff := want.DurationMS - row.DurationMS
		if diff < 0 {
			diff = -diff
		}
		switch {
		case diff <= 3000:
			score += 12
		case diff <= 5000:
			score += 7
		case diff > 30000:
			score -= 10
		}
	}
	score += formatQualityBonus(row.Format)
	return score
}

// hasMetadataConflict 检查待导入曲目明确给出的标题或歌手是否与候选曲目冲突；
// 只要标题或歌手任意一项在双方均有值时明确不匹配，即拒绝 L1/L2 自动命中，留给 L3/L4 或用户确认。
func hasMetadataConflict(want ExportTrack, row store.TrackRow) bool {
	wt, rt := names.Norm(want.Title), names.Norm(row.Title)
	if wt != "" && rt != "" {
		wCore, rCore := coreTitle(want.Title), coreTitle(row.Title)
		titleMatch := wt == rt || (wCore != "" && wCore == rCore) || strings.Contains(rt, wt) || strings.Contains(wt, rt)
		if !titleMatch {
			return true
		}
	}
	wa, ra := names.Norm(want.Artist), names.Norm(row.Artist)
	if wa != "" && ra != "" {
		artistMatch := wa == ra || strings.Contains(ra, wa) || strings.Contains(wa, ra)
		if !artistMatch {
			return true
		}
	}
	return false
}

// listItemsHash 计算本地歌单当前条目集合的内容指纹，用于在覆盖替换前检测并发增删改。
func listItemsHash(items []store.ListItem) string {
	h := sha256.New()
	for _, it := range items {
		_, _ = fmt.Fprintf(h, "%s|%s|%s|%s|%d\n", it.Ref, it.Title, it.Artist, it.Album, it.DurationMS)
	}
	return hex.EncodeToString(h.Sum(nil)[:8])
}

func (m *trackMatcher) match(want ExportTrack) (row store.TrackRow, level string, alts []MatchAlt, ok bool) {
	// L1：精确音乐服 GUID 或精确路径命中（路径命中但标题/歌手明显冲突时不自动认作同一首）
	if want.GUID != "" {
		if idx, hit := m.byGUID[want.GUID]; hit {
			r := m.rows[idx]
			if !hasMetadataConflict(want, r) {
				return r, "L1", nil, true
			}
		}
	}
	normPath := strings.ToLower(strings.TrimPrefix(strings.ReplaceAll(strings.TrimSpace(want.Path), "\\", "/"), "./"))
	if normPath != "" {
		if idx, hit := m.byPath[normPath]; hit {
			r := m.rows[idx]
			if !hasMetadataConflict(want, r) {
				return r, "L1", nil, true
			}
		}
		// L2：路径尾段兜底（父目录/文件名 → 唯一文件名），存在元数据冲突时拒绝误配
		parts := strings.Split(normPath, "/")
		base := parts[len(parts)-1]
		if len(parts) >= 2 {
			suf2 := parts[len(parts)-2] + "/" + base
			if cands := m.bySuffix2[suf2]; len(cands) > 0 {
				if best, lvl, a, matched := m.pickBest(want, cands, "L2"); matched {
					return best, lvl, a, true
				}
			}
		}
		if base != "" {
			if cands := m.byBase[base]; len(cands) == 1 {
				r := m.rows[cands[0]]
				if !hasMetadataConflict(want, r) {
					return r, "L2", nil, true
				}
			} else if len(cands) > 1 && want.Title != "" {
				if best, lvl, a, matched := m.pickBest(want, cands, "L2"); matched {
					return best, lvl, a, true
				}
			}
		}
	}

	// L3：规范化元数据模糊匹配（跨曲库来源迁移核心）
	var pool []int
	seen := map[int]bool{}
	addPool := func(idxs []int) {
		for _, idx := range idxs {
			if !seen[idx] {
				seen[idx] = true
				pool = append(pool, idx)
			}
		}
	}
	if nt := names.Norm(want.Title); nt != "" {
		addPool(m.byTitle[nt])
	}
	if ct := coreTitle(want.Title); ct != "" {
		addPool(m.byCoreName[ct])
	}
	// 兜底：当文本行是「歌名 - 歌手」反序时，尝试把 artist 当 title 查一次
	if len(pool) == 0 && want.Artist != "" && want.Title != "" {
		swapped := ExportTrack{Title: want.Artist, Artist: want.Title, Album: want.Album, DurationMS: want.DurationMS}
		if nt := names.Norm(swapped.Title); nt != "" {
			if cands := m.byTitle[nt]; len(cands) > 0 {
				if best, lvl, a, matched := m.pickBest(swapped, cands, "L3"); matched {
					return best, lvl, a, true
				}
			}
		}
	}
	if len(pool) > 0 {
		return m.pickBest(want, pool, "L3")
	}
	return store.TrackRow{}, "", nil, false
}

func (m *trackMatcher) pickBest(want ExportTrack, cands []int, level string) (store.TrackRow, string, []MatchAlt, bool) {
	type scored struct {
		row   store.TrackRow
		score int
	}
	list := make([]scored, 0, len(cands))
	for _, idx := range cands {
		r := m.rows[idx]
		if level == "L2" && hasMetadataConflict(want, r) {
			continue
		}
		list = append(list, scored{row: r, score: scoreCandidate(want, r)})
	}
	if len(list) == 0 {
		return store.TrackRow{}, "", nil, false
	}
	slices.SortFunc(list, func(a, b scored) int {
		if a.score != b.score {
			return b.score - a.score
		}
		return int(a.row.ID - b.row.ID)
	})
	// 若指定了歌手但完全不匹配（分数过低），不强行乱配，交由 L4 优雅降级
	if level == "L3" && want.Artist != "" && list[0].score < 45 {
		return store.TrackRow{}, "", nil, false
	}
	if level == "L2" && want.Title != "" && want.Artist != "" && list[0].score < 40 {
		return store.TrackRow{}, "", nil, false
	}
	alts := make([]MatchAlt, 0, min(3, len(list)-1))
	for i := 1; i < len(list) && len(alts) < 3; i++ {
		r := list[i].row
		alts = append(alts, MatchAlt{
			TrackID:    r.ID,
			Title:      r.Title,
			Artist:     r.Artist,
			Album:      r.Album,
			Format:     r.Format,
			DurationMS: r.DurationMS,
			Path:       sanitizeRelPath(r.Path),
		})
	}
	return list[0].row, level, alts, true
}

// PreviewImport 解析上传/粘贴内容并执行四级漏斗匹配预检（只读不写库）。
func (s *Service) PreviewImport(ctx context.Context, req ImportPreviewReq) (ImportPreview, error) {
	detected, parsed, err := ParseTransfer(req.Format, req.Filename, req.Content, req.PlaylistName)
	if err != nil {
		return ImportPreview{}, err
	}

	matcher, err := s.getTrackMatcher(ctx)
	if err != nil {
		return ImportPreview{}, err
	}

	// 查现有本地歌单用于冲突提示
	existingByName := map[string]store.ListRow{}
	if s.St != nil {
		if rows, err := s.St.Lists(ctx); err == nil {
			for _, r := range rows {
				existingByName[strings.ToLower(strings.TrimSpace(r.Name))] = r
			}
		}
	}

	out := ImportPreview{
		DetectedFormat: detected,
		Playlists:      make([]PreviewPlaylist, 0, len(parsed)),
	}
	for _, pl := range parsed {
		pp := PreviewPlaylist{
			Name:        pl.Name,
			IsFavorites: pl.IsFavorites,
			Items:       make([]PreviewItem, 0, len(pl.Tracks)),
		}
		if !pl.IsFavorites {
			if ex, ok := existingByName[strings.ToLower(strings.TrimSpace(pl.Name))]; ok {
				pp.ExistingID = fmt.Sprintf("%s%d", localPrefix, ex.ID)
				pp.ExistingCount = ex.Count
				if curItems, ierr := s.St.ListItems(ctx, ex.ID); ierr == nil {
					pp.ExistingHash = listItemsHash(curItems)
				}
			}
		}
		for i, tr := range pl.Tracks {
			item := PreviewItem{
				Index:      i,
				RawTitle:   tr.Title,
				RawArtist:  tr.Artist,
				RawAlbum:   tr.Album,
				RawPath:    tr.Path,
				DurationMS: tr.DurationMS,
			}
			if row, lvl, alts, hit := matcher.match(tr); hit {
				item.Status = "library"
				item.MatchLevel = lvl
				item.TrackID = row.ID
				item.MatchedTitle = row.Title
				item.MatchedArtist = row.Artist
				item.MatchedAlbum = row.Album
				item.MatchedFormat = row.Format
				item.Alternatives = alts
				pp.Stats.MatchedLibrary++
			} else if safeKey := sanitizeOnlineKey(tr.Online); safeKey != "" {
				item.Status = "online"
				item.MatchLevel = "L1"
				item.OnlineKey = safeKey
				item.MatchedTitle = tr.Title
				item.MatchedArtist = tr.Artist
				pp.Stats.MatchedOnline++
			} else if strings.TrimSpace(tr.Title) != "" {
				item.Status = "fallback"
				item.MatchLevel = "L4"
				item.OnlineKey = online.NameKey(tr.Title, tr.Artist)
				item.MatchedTitle = tr.Title
				item.MatchedArtist = tr.Artist
				pp.Stats.FallbackName++
			} else {
				item.Status = "unmatched"
				pp.Stats.Unmatched++
			}
			pp.Stats.Total++
			pp.Items = append(pp.Items, item)
		}
		out.Playlists = append(out.Playlists, pp)
	}
	return out, nil
}

// CommitImport 按用户确认的冲突策略与勾选明细原子写入本地歌单（或我的收藏）。
func (s *Service) CommitImport(ctx context.Context, req ImportCommitReq) (ImportCommitResult, error) {
	return s.CommitImportWithHooks(ctx, req, nil, nil)
}

// CommitImportWithGuard 在写入前先完成全批条目解析、覆盖防呆与管理权限校验，任何一项未通过均不写库。
func (s *Service) CommitImportWithGuard(ctx context.Context, req ImportCommitReq, canManage func(listID string) error) (ImportCommitResult, error) {
	return s.CommitImportWithHooks(ctx, req, canManage, nil)
}

// CommitImportWithHooks 在 CommitImportWithGuard 基础上支持每张新建/复制歌单落库后立即回调 onCreated（如登记管理人）。
func (s *Service) CommitImportWithHooks(ctx context.Context, req ImportCommitReq, canManage func(listID string) error, onCreated func(listID string)) (ImportCommitResult, error) {
	if s.St == nil {
		return ImportCommitResult{}, ErrNotLinked
	}
	if len(req.Playlists) == 0 {
		return ImportCommitResult{}, &ImportRejectedError{Code: "empty_playlists", Message: "没有可导入的歌单"}
	}
	conflict := strings.ToLower(strings.TrimSpace(req.Conflict))
	if conflict == "" {
		conflict = ConflictMerge
	}
	if conflict != ConflictMerge && conflict != ConflictCopy && conflict != ConflictReplace {
		return ImportCommitResult{}, &ImportRejectedError{Code: "bad_conflict", Message: "冲突策略只能是 merge、copy 或 replace"}
	}

	existingRows, err := s.St.Lists(ctx)
	if err != nil {
		return ImportCommitResult{}, err
	}
	existingByName := make(map[string]store.ListRow, len(existingRows))
	usedNames := make(map[string]bool, len(existingRows))
	for _, r := range existingRows {
		k := strings.ToLower(strings.TrimSpace(r.Name))
		existingByName[k] = r
		usedNames[k] = true
	}

	type preparedPlan struct {
		pl                 CommitPlaylist
		items              []store.ListItem
		skipped            int
		failedItems        int
		missingOnlineCache int
		name               string
		nameKey            string
		existing           store.ListRow
		exists             bool
		willModify         bool
	}

	plans := make([]preparedPlan, 0, len(req.Playlists))
	batchReplaceNames := map[string]bool{}
	for _, pl := range req.Playlists {
		if err := ctx.Err(); err != nil {
			return ImportCommitResult{}, err
		}
		items := make([]store.ListItem, 0, len(pl.Items))
		skipped := 0
		failedItems := 0
		missingOnlineCache := 0
		for _, ci := range pl.Items {
			if ci.Skip {
				skipped++
				continue
			}
			sg := Song{
				Track:      ci.TrackID,
				Key:        ci.OnlineKey,
				Title:      strings.TrimSpace(ci.Title),
				Artist:     strings.TrimSpace(ci.Artist),
				Album:      strings.TrimSpace(ci.Album),
				DurationMS: ci.DurationMS,
			}
			safeOnlineKey := sanitizeOnlineKey(sg.Key)
			// 跳过无曲库/精确在线标识的纯歌名条目（当用户关闭在线兜底时）
			if sg.Track == 0 && safeOnlineKey == "" && !req.IncludeFallback {
				skipped++
				continue
			}
			it, err := s.item(ctx, sg)
			if err != nil {
				skipped++
				failedItems++
				continue
			}
			// 用户关闭兜底时，带精确在线键但目标机无缓存而降级成空引用的条目不得静默保存为纯歌名
			if !req.IncludeFallback && sg.Track == 0 && safeOnlineKey != "" && it.Ref == "" {
				skipped++
				missingOnlineCache++
				continue
			}
			items = append(items, it)
		}

		if pl.IsFavorites {
			plans = append(plans, preparedPlan{
				pl:                 pl,
				items:              items,
				skipped:            skipped,
				failedItems:        failedItems,
				missingOnlineCache: missingOnlineCache,
			})
			continue
		}

		name := strings.TrimSpace(pl.Name)
		if name == "" {
			name = "导入歌单"
		}
		if utf8.RuneCountInString(name) > 40 {
			name = string([]rune(name)[:40])
		}
		key := strings.ToLower(name)
		ex, exists := existingByName[key]

		if conflict == ConflictReplace {
			if batchReplaceNames[key] {
				return ImportCommitResult{}, &ImportRejectedError{
					Code:    "duplicate_replace",
					Message: fmt.Sprintf("本次导入包含多张同名歌单「%s」，已取消覆盖以免互相清空，请改名或改为合并/新建副本", name),
				}
			}
			batchReplaceNames[key] = true
		}

		if exists && (conflict == ConflictReplace || conflict == ConflictMerge) {
			localID := fmt.Sprintf("%s%d", localPrefix, ex.ID)
			if conflict == ConflictReplace {
				wantID := strings.TrimSpace(pl.ExpectedID)
				if wantID == "" || wantID != localID {
					return ImportCommitResult{}, &ImportRejectedError{
						Code:    "target_changed",
						Message: fmt.Sprintf("目标歌单「%s」未经当前预检确认或已发生变化，请重新预检后再覆盖替换", name),
					}
				}
				if wantHash := strings.TrimSpace(pl.ExpectedHash); wantHash != "" {
					curItems, ierr := s.St.ListItems(ctx, ex.ID)
					if ierr != nil {
						return ImportCommitResult{}, ierr
					}
					if listItemsHash(curItems) != wantHash {
						return ImportCommitResult{}, &ImportRejectedError{
							Code:    "target_changed",
							Message: fmt.Sprintf("目标歌单「%s」在预检后已被其他操作修改，请重新预检后再覆盖替换", name),
						}
					}
				}
				if failedItems > 0 || missingOnlineCache > 0 {
					return ImportCommitResult{}, &ImportRejectedError{
						Code:    "partial_invalid",
						Message: fmt.Sprintf("「%s」有 %d 首选中曲目已失效或缺少在线缓存，已取消覆盖替换以防丢失原歌单内容", name, failedItems+missingOnlineCache),
					}
				}
				if len(items) == 0 {
					return ImportCommitResult{}, &ImportRejectedError{
						Code:    "empty_replace",
						Message: fmt.Sprintf("「%s」没有可写入的有效曲目，已取消覆盖以保护原歌单内容", name),
					}
				}
				if len(items) > store.MaxListItems {
					return ImportCommitResult{}, &ImportRejectedError{
						Code:    "too_many_items",
						Message: fmt.Sprintf("「%s」包含 %d 首曲目，超出单歌单 %d 首上限，已取消覆盖以防截断丢失", name, len(items), store.MaxListItems),
					}
				}
			}
			if canManage != nil {
				if err := canManage(localID); err != nil {
					return ImportCommitResult{}, err
				}
			}
		} else if !exists && conflict == ConflictReplace {
			if wantID := strings.TrimSpace(pl.ExpectedID); wantID != "" {
				return ImportCommitResult{}, &ImportRejectedError{
					Code:    "target_changed",
					Message: fmt.Sprintf("预检时对应的旧歌单「%s」已不存在或已改名，请重新预检后再提交", name),
				}
			}
		}

		plans = append(plans, preparedPlan{
			pl:                 pl,
			items:              items,
			skipped:            skipped,
			failedItems:        failedItems,
			missingOnlineCache: missingOnlineCache,
			name:               name,
			nameKey:            key,
			existing:           ex,
			exists:             exists,
			willModify:         exists && (conflict == ConflictReplace || conflict == ConflictMerge),
		})
	}

	uniqueCopyName := func(base string) string {
		base = strings.TrimSpace(base)
		if base == "" {
			base = "导入歌单"
		}
		cand := base + " (导入)"
		for i := 2; usedNames[strings.ToLower(cand)]; i++ {
			cand = fmt.Sprintf("%s (导入 %d)", base, i)
		}
		usedNames[strings.ToLower(cand)] = true
		return cand
	}

	res := ImportCommitResult{Imported: make([]CommittedPlaylist, 0, len(plans))}
	for _, plan := range plans {
		var warns []string
		if plan.missingOnlineCache > 0 {
			warns = append(warns, fmt.Sprintf("已跳过 %d 首目标机缺少在线缓存的曲目（已关闭歌名兜底）", plan.missingOnlineCache))
		}
		if plan.failedItems > 0 {
			warns = append(warns, fmt.Sprintf("已跳过 %d 首已失效或无法解析的曲目", plan.failedItems))
		}
		if plan.pl.IsFavorites {
			fav, err := s.St.Favorites(ctx)
			if err != nil {
				return res, err
			}
			added, addErr := s.St.AddListItems(ctx, fav.ID, plan.items)
			if errors.Is(addErr, store.ErrListFull) {
				warns = append(warns, addErr.Error())
			} else if addErr != nil {
				return res, addErr
			}
			// 同步刷新曲库爱心标记，确保收藏页、曲库行和播放页立即一致
			if added > 0 || len(plan.items) > 0 {
				_ = s.favoriteMarks(context.WithoutCancel(ctx))
			}
			res.Imported = append(res.Imported, CommittedPlaylist{
				ID:      "favorites",
				Name:    "我的收藏",
				Action:  "favorites",
				Added:   added,
				Skipped: plan.skipped + (len(plan.items) - added),
				Total:   len(plan.items),
				Warning: strings.Join(warns, "；"),
			})
			continue
		}

		ex, exists := existingByName[plan.nameKey]
		var targetID int64
		var targetName, action string
		var added int
		var writeErr error

		switch {
		case !exists:
			row, err := s.St.CreateList(ctx, plan.name)
			if err != nil {
				return res, err
			}
			targetID, targetName, action = row.ID, row.Name, "created"
			if onCreated != nil {
				onCreated(fmt.Sprintf("%s%d", localPrefix, targetID))
			}
			usedNames[strings.ToLower(row.Name)] = true
			existingByName[strings.ToLower(row.Name)] = row
			added, writeErr = s.St.AddListItems(ctx, targetID, plan.items)
		case conflict == ConflictCopy:
			copyName := uniqueCopyName(plan.name)
			row, err := s.St.CreateList(ctx, copyName)
			if err != nil {
				return res, err
			}
			targetID, targetName, action = row.ID, row.Name, "copied"
			if onCreated != nil {
				onCreated(fmt.Sprintf("%s%d", localPrefix, targetID))
			}
			existingByName[strings.ToLower(row.Name)] = row
			added, writeErr = s.St.AddListItems(ctx, targetID, plan.items)
		case conflict == ConflictReplace:
			targetID, targetName, action = ex.ID, ex.Name, "replaced"
			added, writeErr = s.St.ReplaceListItems(ctx, targetID, plan.items)
		default: // ConflictMerge
			targetID, targetName, action = ex.ID, ex.Name, "merged"
			added, writeErr = s.St.AddListItems(ctx, targetID, plan.items)
		}

		if errors.Is(writeErr, store.ErrListFull) {
			warns = append(warns, writeErr.Error())
		} else if writeErr != nil {
			return res, writeErr
		}
		listID := fmt.Sprintf("%s%d", localPrefix, targetID)
		// 同步刷新随机排除规则缓存，避免已设为不参与随机的歌单替换/增删后沿用过期集合
		if action == "replaced" || action == "merged" {
			s.refreshRandomRule(context.WithoutCancel(ctx), listID)
		}
		res.Imported = append(res.Imported, CommittedPlaylist{
			ID:      listID,
			Name:    targetName,
			Action:  action,
			Added:   added,
			Skipped: plan.skipped + (len(plan.items) - added),
			Total:   len(plan.items),
			Warning: strings.Join(warns, "；"),
		})
	}
	return res, nil
}
