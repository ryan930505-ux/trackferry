package api

import (
	"context"
	"encoding/json"
	"net/http"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"trackferry/internal/audio"
	"trackferry/internal/library"
	"trackferry/internal/names"
	"trackferry/internal/online"
	"trackferry/internal/store"
)

const (
	settingLyricChoice = "lyrics.choice."
	maxSavedLyricsLen  = 256 << 10
)

// LyricCandidate 描述单条可选歌词候选的来源、曲目元信息、格式类型与正文预览。
type LyricCandidate struct {
	ID             string `json:"id"`
	Origin         string `json:"origin"`                    // "builtin" | "online"
	Source         string `json:"source"`                    // "local" | "feiniu" | "navidrome" | "jellyfin" | "emby" | "netease" | "kuwo" | "kugou" | "migu" | "subsonic-..."
	OriginPlatform string `json:"origin_platform,omitempty"` // Subsonic 条目真实平台标识（如 qq / netease / qishui）
	SourceLabel    string `json:"source_label"`
	Title          string `json:"title,omitempty"`
	Artist         string `json:"artist,omitempty"`
	Album          string `json:"album,omitempty"`
	DurationMS     int64  `json:"duration_ms,omitempty"`
	Format         string `json:"format"`       // "yrc" | "lrc" | "plain"
	FormatLabel    string `json:"format_label"` // "逐字时间轴" | "逐行·含翻译" | "逐行时间轴" | "纯文本"
	HasTranslation bool   `json:"has_translation,omitempty"`
	LineCount      int    `json:"line_count"`
	Preview        string `json:"preview,omitempty"`
	Lyrics         string `json:"lyrics"`
	Selected       bool   `json:"selected,omitempty"`
}

type savedLyricChoice struct {
	Mode        string `json:"mode"` // "builtin" | "online"
	CandidateID string `json:"candidate_id,omitempty"`
	Source      string `json:"source,omitempty"`
	SourceLabel string `json:"source_label,omitempty"`
	Lyrics      string `json:"lyrics,omitempty"`
}

var (
	lrcTagRe     = regexp.MustCompile(`\[(\d+):(\d{2})(?:[.:](\d{1,3}))?\]`)
	wordTimingRe = regexp.MustCompile(`<\d+:\d{2}(?:[.:]\d{1,3})?>`)
	lrcMetaRe    = regexp.MustCompile(`^\[[a-zA-Z]{2,8}:.*\]$`)
)

func sourceDisplayLabel(src string) string {
	switch src {
	case "", "local", "library":
		return "本地歌词"
	case library.KindFeiniu:
		return "飞牛音乐"
	case library.KindNavidrome:
		return "Navidrome"
	case library.KindJellyfin:
		return "Jellyfin"
	case library.KindEmby:
		return "Emby"
	case "netease":
		return "网易云音乐"
	case "kuwo":
		return "酷我音乐"
	case "kugou":
		return "酷狗音乐"
	case "migu":
		return "咪咕音乐"
	case "qq":
		return "QQ 音乐"
	case "qishui":
		return "汽水音乐"
	default:
		return src
	}
}

func (s *Server) resolveSourceLabel(source, originPlatform string) string {
	base := sourceDisplayLabel(source)
	if s.Router != nil && s.Router.Online != nil && strings.HasPrefix(source, "subsonic-") {
		for _, h := range s.Router.Online.Health() {
			if h.Source == source {
				if strings.TrimSpace(h.Label) != "" {
					base = strings.TrimSpace(h.Label)
				} else if strings.TrimSpace(h.Brand) != "" {
					base = strings.TrimSpace(h.Brand)
				} else {
					base = "Subsonic"
				}
				break
			}
		}
	}
	if op := strings.TrimSpace(originPlatform); op != "" && !strings.EqualFold(op, source) {
		opLabel := sourceDisplayLabel(op)
		if opLabel != base {
			return opLabel + " · " + base
		}
	}
	return base
}

func trackBuiltinSource(t store.TrackRow) (source, label string) {
	switch {
	case strings.HasPrefix(t.Path, "fn:"):
		return library.KindFeiniu, "飞牛内置歌词"
	case strings.HasPrefix(t.Path, "nd:"):
		return library.KindNavidrome, "Navidrome 内置歌词"
	case strings.HasPrefix(t.Path, "jf:"):
		return library.KindJellyfin, "Jellyfin 内置歌词"
	case strings.HasPrefix(t.Path, "em:"):
		return library.KindEmby, "Emby 内置歌词"
	default:
		return "local", "本地内置歌词"
	}
}

// analyzeLyrics 检测歌词格式（逐字/逐行/含翻译/纯文本）、有效行数及前两行预览。
func analyzeLyrics(raw string) (format, formatLabel string, hasTrans bool, lineCount int, preview string) {
	raw = strings.ReplaceAll(strings.TrimSpace(raw), "\r\n", "\n")
	if raw == "" {
		return "plain", "空歌词", false, 0, ""
	}
	timedLines := 0
	plainLines := 0
	seenTS := map[string]int{}
	hasWordTiming := wordTimingRe.MatchString(raw)
	var previews []string

	for _, line := range strings.Split(raw, "\n") {
		line = strings.TrimSpace(line)
		if line == "" || lrcMetaRe.MatchString(line) {
			continue
		}
		matches := lrcTagRe.FindAllStringSubmatch(line, -1)
		if len(matches) > 0 {
			body := strings.TrimSpace(lrcTagRe.ReplaceAllString(line, ""))
			body = strings.TrimSpace(wordTimingRe.ReplaceAllString(body, ""))
			if body == "" {
				continue
			}
			for _, m := range matches {
				tsKey := m[1] + ":" + m[2] + "." + m[3]
				seenTS[tsKey]++
				if seenTS[tsKey] >= 2 {
					hasTrans = true
				}
			}
			timedLines++
			if len(previews) < 2 {
				previews = append(previews, body)
			}
		} else {
			plainLines++
			if len(previews) < 2 {
				previews = append(previews, line)
			}
		}
	}

	preview = strings.Join(previews, "\n")
	if utf8.RuneCountInString(preview) > 110 {
		preview = string([]rune(preview)[:110]) + "…"
	}
	if timedLines > 0 {
		lineCount = timedLines
		if hasWordTiming {
			if hasTrans {
				return "yrc", "逐字·含翻译", true, lineCount, preview
			}
			return "yrc", "逐字时间轴", false, lineCount, preview
		}
		if hasTrans {
			return "lrc", "逐行·含翻译", true, lineCount, preview
		}
		return "lrc", "逐行时间轴", false, lineCount, preview
	}
	return "plain", "纯文本", false, plainLines, preview
}

func (s *Server) loadLyricChoice(ctx context.Context, trackID int64) (savedLyricChoice, bool) {
	if s.Store == nil || trackID <= 0 {
		return savedLyricChoice{}, false
	}
	raw, err := s.Store.Setting(ctx, settingLyricChoice+strconv.FormatInt(trackID, 10))
	if err != nil || strings.TrimSpace(raw) == "" {
		return savedLyricChoice{}, false
	}
	var c savedLyricChoice
	if err := json.Unmarshal([]byte(raw), &c); err != nil {
		return savedLyricChoice{}, false
	}
	if c.Mode != "builtin" && c.Mode != "online" {
		return savedLyricChoice{}, false
	}
	return c, true
}

func (s *Server) saveLyricChoice(ctx context.Context, trackID int64, c *savedLyricChoice) error {
	if s.Store == nil {
		return nil
	}
	key := settingLyricChoice + strconv.FormatInt(trackID, 10)
	if c == nil {
		return s.Store.SetSetting(ctx, key, "")
	}
	b, err := json.Marshal(c)
	if err != nil {
		return err
	}
	return s.Store.SetSetting(ctx, key, string(b))
}

func buildCandidate(id, origin, source, originPlatform, sourceLabel, title, artist, album string, durationMS int64, text string) LyricCandidate {
	if origin != "builtin" { // 内置候选在 trackLyrics 里整理过
		text = audio.NormalizeLyrics(text)
	}
	format, formatLabel, hasTrans, lines, preview := analyzeLyrics(text)
	return LyricCandidate{
		ID:             id,
		Origin:         origin,
		Source:         source,
		OriginPlatform: originPlatform,
		SourceLabel:    sourceLabel,
		Title:          title,
		Artist:         artist,
		Album:          album,
		DurationMS:     durationMS,
		Format:         format,
		FormatLabel:    formatLabel,
		HasTranslation: hasTrans,
		LineCount:      lines,
		Preview:        preview,
		Lyrics:         text,
	}
}

func lyricMatchScore(wantTitle, wantArtist string, c online.Candidate) int {
	score := 0
	wt, ct := names.Norm(wantTitle), names.Norm(c.Title)
	if wt != "" && ct != "" {
		switch {
		case wt == ct:
			score += 60
		case strings.Contains(ct, wt) || strings.Contains(wt, ct):
			score += 35
		}
	}
	wa, ca := names.Norm(wantArtist), names.Norm(c.Artist)
	if wa != "" && ca != "" {
		switch {
		case wa == ca:
			score += 50
		case strings.Contains(ca, wa) || strings.Contains(wa, ca):
			score += 32
		default:
			score -= 15
		}
	}
	return score
}

// searchOnlineLyricCandidates 向所有已启用在线音源（含 Subsonic 服务器）并发拉取多条候选歌词。
// 对按「歌名 歌手」未命中的音源（尤其是 Subsonic search3 不支持跨字段空格分词的服务）自动用纯歌名补搜并按歌手匹配度排序。
func (s *Server) searchOnlineLyricCandidates(ctx context.Context, query, wantTitle, wantArtist string, maxTotal int) []LyricCandidate {
	if s.Router == nil || s.Router.Online == nil || strings.TrimSpace(query) == "" {
		return nil
	}
	searchCtx, cancel := context.WithTimeout(ctx, 8*time.Second)
	defer cancel()
	hits, outs := s.Router.Online.Search(searchCtx, query)

	// 确定纯歌名补搜词：默认用 track.Title；用户手动输入多词查询时取首段词兜底给未命中的 Subsonic / 音源补搜。
	fallbackTitle := strings.TrimSpace(wantTitle)
	if fallbackTitle == "" {
		fields := strings.Fields(query)
		if len(fields) >= 2 {
			fallbackTitle = fields[0]
		}
	}
	if fallbackTitle != "" && !strings.EqualFold(fallbackTitle, strings.TrimSpace(query)) {
		missed := map[string]bool{}
		for _, o := range outs {
			if o.State == online.StateMiss {
				missed[o.Source] = true
			}
		}
		if len(missed) > 0 {
			fbCtx, fbCancel := context.WithTimeout(ctx, 7*time.Second)
			fbHits, _ := s.Router.Online.SearchOnly(fbCtx, fallbackTitle, missed)
			fbCancel()
			seen := make(map[string]bool, len(hits))
			for _, h := range hits {
				seen[h.Source+":"+h.ID] = true
			}
			for _, h := range fbHits {
				k := h.Source + ":" + h.ID
				if !seen[k] {
					seen[k] = true
					hits = append(hits, h)
				}
			}
		}
	}
	if len(hits) == 0 {
		return nil
	}

	// 每个音源内部按歌名/歌手吻合度排序，避免纯歌名补搜时被翻唱挤掉原唱。
	bySource := map[string][]online.Candidate{}
	srcOrder := []string{}
	for _, c := range hits {
		if _, ok := bySource[c.Source]; !ok {
			srcOrder = append(srcOrder, c.Source)
		}
		bySource[c.Source] = append(bySource[c.Source], c)
	}
	for _, src := range srcOrder {
		list := bySource[src]
		if wantTitle != "" || wantArtist != "" {
			slices.SortStableFunc(list, func(a, b online.Candidate) int {
				return lyricMatchScore(wantTitle, wantArtist, b) - lyricMatchScore(wantTitle, wantArtist, a)
			})
		}
		bySource[src] = list
	}

	// 按音源轮询均衡抽取，保证每个命中的在线平台和 Subsonic 服务器最多展示 3 条、总计最多 maxTotal 条。
	picked := make([]online.Candidate, 0, maxTotal)
	for round := 0; round < 3 && len(picked) < maxTotal; round++ {
		for _, src := range srcOrder {
			list := bySource[src]
			if round < len(list) {
				picked = append(picked, list[round])
				if len(picked) >= maxTotal {
					break
				}
			}
		}
	}

	out := make([]LyricCandidate, len(picked))
	valid := make([]bool, len(picked))
	var wg sync.WaitGroup
	sem := make(chan struct{}, 6)
	for i, c := range picked {
		wg.Add(1)
		go func(idx int, cand online.Candidate) {
			defer wg.Done()
			sem <- struct{}{}
			defer func() { <-sem }()
			lctx, lcancel := context.WithTimeout(ctx, 8*time.Second)
			defer lcancel()
			text, err := s.Router.Online.LyricsOf(lctx, cand)
			if err != nil || strings.TrimSpace(text) == "" {
				return
			}
			id := "online:" + cand.Source + ":" + cand.ID
			label := s.resolveSourceLabel(cand.Source, cand.Origin)
			out[idx] = buildCandidate(id, "online", cand.Source, cand.Origin, label, cand.Title, cand.Artist, cand.Album, cand.Duration.Milliseconds(), text)
			valid[idx] = true
		}(i, c)
	}
	wg.Wait()

	res := make([]LyricCandidate, 0, len(picked))
	for i, ok := range valid {
		if ok {
			res = append(res, out[i])
		}
	}
	formatRank := func(c LyricCandidate) int {
		switch {
		case c.Format == "yrc" && c.HasTranslation:
			return 0
		case c.Format == "yrc":
			return 1
		case c.Format == "lrc" && c.HasTranslation:
			return 2
		case c.Format == "lrc":
			return 3
		default:
			return 4
		}
	}
	slices.SortStableFunc(res, func(a, b LyricCandidate) int {
		return formatRank(a) - formatRank(b)
	})
	return res
}

// trackLyricsCandidates 返回曲库单曲的所有可选歌词（内置歌词 + 在线多条匹配候选）。
func (s *Server) trackLyricsCandidates(w http.ResponseWriter, r *http.Request) {
	if s.Library == nil {
		writeError(w, http.StatusServiceUnavailable, "no_library", "曲库服务暂不可用")
		return
	}
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	t, ok := s.Library.Track(id)
	if !ok {
		writeError(w, http.StatusNotFound, "no_track", "曲库里没有这首歌了")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 18*time.Second)
	defer cancel()

	customQ := strings.TrimSpace(r.URL.Query().Get("q"))
	query := customQ
	if query == "" {
		query = strings.TrimSpace(t.Title + " " + t.Artist)
	}

	choice, hasChoice := s.loadLyricChoice(ctx, id)
	selectedID := "auto"
	if hasChoice {
		if choice.Mode == "builtin" {
			selectedID = "builtin"
		} else if choice.CandidateID != "" {
			selectedID = choice.CandidateID
		} else {
			selectedID = "online:" + choice.Source
		}
	}

	candidates := []LyricCandidate{}
	// 1. 内置歌词（本地 .lrc / 内嵌标签 / 音乐服内置）
	if builtinText, err := s.trackLyrics(ctx, t); err == nil && strings.TrimSpace(builtinText) != "" {
		src, label := trackBuiltinSource(t)
		c := buildCandidate("builtin", "builtin", src, "", label, t.Title, t.Artist, t.Album, t.DurationMS, builtinText)
		if selectedID == "builtin" || !hasChoice {
			c.Selected = true
		}
		candidates = append(candidates, c)
	}

	// 2. 在线多条匹配候选（自动兼容 Subsonic 纯歌名补搜）
	wantTitle, wantArtist := t.Title, t.Artist
	if customQ != "" {
		wantTitle, wantArtist = "", ""
	}
	onlineList := s.searchOnlineLyricCandidates(ctx, query, wantTitle, wantArtist, 12)
	matchedSaved := false
	for i := range onlineList {
		if hasChoice && choice.Mode == "online" && onlineList[i].ID == selectedID {
			onlineList[i].Selected = true
			matchedSaved = true
		}
	}
	// 如果用户之前保存的在线歌词不在本次搜索结果里（比如换词搜索后），也把它置顶保留，避免丢失当前已选态
	if hasChoice && choice.Mode == "online" && !matchedSaved && strings.TrimSpace(choice.Lyrics) != "" {
		savedCand := buildCandidate(selectedID, "online", choice.Source, "", firstNonEmpty(choice.SourceLabel, s.resolveSourceLabel(choice.Source, "")), t.Title, t.Artist, t.Album, t.DurationMS, choice.Lyrics)
		savedCand.Selected = true
		candidates = append(candidates, savedCand)
	}
	candidates = append(candidates, onlineList...)

	writeJSON(w, http.StatusOK, map[string]any{
		"mode":       choice.Mode,
		"selected":   selectedID,
		"query":      query,
		"candidates": candidates,
	})
}

// trackLyricsChoiceSave 保存或清除曲库单曲的手动歌词选用，并立即返回生效后的歌词。
func (s *Server) trackLyricsChoiceSave(w http.ResponseWriter, r *http.Request) {
	if s.Library == nil {
		writeError(w, http.StatusServiceUnavailable, "no_library", "曲库服务暂不可用")
		return
	}
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	t, ok := s.Library.Track(id)
	if !ok {
		writeError(w, http.StatusNotFound, "no_track", "曲库里没有这首歌了")
		return
	}
	var req struct {
		Mode        string `json:"mode"` // "auto" | "builtin" | "online"
		CandidateID string `json:"candidate_id"`
		Source      string `json:"source"`
		SourceLabel string `json:"source_label"`
		Lyrics      string `json:"lyrics"`
	}
	const maxSavedLyricsBodyBytes = 512 << 10
	if !readJSONLimit(w, r, &req, maxSavedLyricsBodyBytes) {
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()

	switch req.Mode {
	case "auto":
		if err := s.saveLyricChoice(ctx, id, nil); err != nil {
			writeError(w, http.StatusInternalServerError, "internal", err.Error())
			return
		}
	case "builtin":
		if err := s.saveLyricChoice(ctx, id, &savedLyricChoice{
			Mode:        "builtin",
			CandidateID: "builtin",
		}); err != nil {
			writeError(w, http.StatusInternalServerError, "internal", err.Error())
			return
		}
	case "online":
		if strings.TrimSpace(req.Lyrics) == "" || len(req.Lyrics) > maxSavedLyricsLen {
			writeError(w, http.StatusBadRequest, "bad_lyrics", "歌词内容为空或超出限制")
			return
		}
		if err := s.saveLyricChoice(ctx, id, &savedLyricChoice{
			Mode:        "online",
			CandidateID: strings.TrimSpace(req.CandidateID),
			Source:      strings.TrimSpace(req.Source),
			SourceLabel: strings.TrimSpace(req.SourceLabel),
			Lyrics:      req.Lyrics,
		}); err != nil {
			writeError(w, http.StatusInternalServerError, "internal", err.Error())
			return
		}
	default:
		writeError(w, http.StatusBadRequest, "bad_mode", "歌词模式只能是 auto、builtin 或 online")
		return
	}

	text, from, origin, choiceID, err := s.resolveTrackLyrics(ctx, t)
	if err != nil {
		writeError(w, http.StatusBadGateway, "no_lyrics", "歌词暂时读不到")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"lyrics":    text,
		"offset_ms": s.offset(r, id),
		"from":      from,
		"origin":    origin,
		"choice":    choiceID,
	})
}

// resolveTrackLyrics 按「手动选用 > 内置歌词 > 自动在线补齐」顺序解析曲库曲目歌词。
func (s *Server) resolveTrackLyrics(ctx context.Context, t store.TrackRow) (text, from, origin, choiceID string, err error) {
	if saved, ok := s.loadLyricChoice(ctx, t.ID); ok {
		if saved.Mode == "online" && strings.TrimSpace(saved.Lyrics) != "" {
			return audio.NormalizeLyrics(saved.Lyrics), saved.Source, "online", firstNonEmpty(saved.CandidateID, "online:"+saved.Source), nil
		}
		if saved.Mode == "builtin" {
			text, err = s.trackLyrics(ctx, t)
			if err != nil {
				return "", "", "builtin", "builtin", err
			}
			return text, "", "builtin", "builtin", nil
		}
	}
	text, err = s.trackLyrics(ctx, t)
	if err != nil {
		return "", "", "", "auto", err
	}
	if strings.TrimSpace(text) != "" {
		return text, "", "builtin", "auto", nil
	}
	if s.Fill != nil {
		text, from = s.Fill.Lyrics(ctx, t)
		if strings.TrimSpace(text) != "" {
			return audio.NormalizeLyrics(text), from, "online", "auto", nil
		}
	}
	return text, from, "", "auto", nil
}

// onlineLyricsCandidates 返回线上曲目的多条歌词候选（含曲库同名内置歌词 + 各在线平台匹配）。
func (s *Server) onlineLyricsCandidates(w http.ResponseWriter, r *http.Request) {
	key := strings.TrimSpace(r.URL.Query().Get("key"))
	if key == "" || len(key) > 300 {
		writeError(w, http.StatusBadRequest, "bad_request", "请提供歌曲 key")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 18*time.Second)
	defer cancel()

	var title, artist string
	var directCand *online.Candidate
	if t, a, ok := online.ByName(key); ok {
		title, artist = t, a
	} else if s.Router != nil && s.Router.Online != nil {
		if c, ok := s.Router.Online.PlayedAs(key); ok {
			title, artist = c.Title, c.Artist
			directCand = &c
		} else if c, ok := s.Router.Online.Song(key); ok {
			title, artist = c.Title, c.Artist
			directCand = &c
		}
	}
	customQ := strings.TrimSpace(r.URL.Query().Get("q"))
	query := customQ
	if query == "" {
		query = strings.TrimSpace(title + " " + artist)
	}

	candidates := []LyricCandidate{}
	seenIDs := map[string]bool{}
	// 1. 曲库里若正好有同名歌曲且自带歌词，列为内置候选
	if s.Library != nil && title != "" {
		if t, ok := s.Library.Locate(title, artist); ok {
			if builtinText, err := s.trackLyrics(ctx, t); err == nil && strings.TrimSpace(builtinText) != "" {
				src, label := trackBuiltinSource(t)
				candidates = append(candidates, buildCandidate("builtin", "builtin", src, "", label, t.Title, t.Artist, t.Album, t.DurationMS, builtinText))
			}
		}
	}
	// 2. 当前线上曲目自身（如正在播放的 Subsonic / 网易云单曲）直查歌词，无需搜也能精准命中共存
	if directCand != nil && s.Router != nil && s.Router.Online != nil {
		lctx, lcancel := context.WithTimeout(ctx, 7*time.Second)
		if text, err := s.Router.Online.LyricsOf(lctx, *directCand); err == nil && strings.TrimSpace(text) != "" {
			id := "online:" + directCand.Source + ":" + directCand.ID
			seenIDs[id] = true
			label := s.resolveSourceLabel(directCand.Source, directCand.Origin)
			candidates = append(candidates, buildCandidate(id, "online", directCand.Source, directCand.Origin, label, directCand.Title, directCand.Artist, directCand.Album, directCand.Duration.Milliseconds(), text))
		}
		lcancel()
	}

	// 3. 在线多条匹配候选（自动兼容 Subsonic 纯歌名补搜）
	wantTitle, wantArtist := title, artist
	if customQ != "" {
		wantTitle, wantArtist = "", ""
	}
	for _, c := range s.searchOnlineLyricCandidates(ctx, query, wantTitle, wantArtist, 12) {
		if !seenIDs[c.ID] {
			seenIDs[c.ID] = true
			candidates = append(candidates, c)
		}
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"query":      query,
		"candidates": candidates,
	})
}

// onlineLyricsChoiceSave 为线上歌曲保存用户手动选定的歌词。
func (s *Server) onlineLyricsChoiceSave(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Key    string `json:"key"`
		Source string `json:"source"`
		Lyrics string `json:"lyrics"`
	}
	const maxSavedLyricsBodyBytes = 512 << 10
	if !readJSONLimit(w, r, &req, maxSavedLyricsBodyBytes) {
		return
	}
	req.Key = strings.TrimSpace(req.Key)
	source, _, ok := strings.Cut(req.Key, ":")
	if !ok || len(req.Key) > 300 {
		writeError(w, http.StatusBadRequest, "bad_request", "请提供有效的歌曲 key")
		return
	}
	if strings.TrimSpace(req.Lyrics) == "" || len(req.Lyrics) > maxSavedLyricsLen {
		writeError(w, http.StatusBadRequest, "bad_lyrics", "歌词内容为空或超出限制")
		return
	}
	from := strings.TrimSpace(req.Source)
	if from == "" {
		from = source
	}
	if s.Store != nil {
		if err := s.Store.KeepOnlineLyrics(r.Context(), req.Key, req.Lyrics, from); err != nil {
			writeError(w, http.StatusInternalServerError, "internal", err.Error())
			return
		}
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"lyrics": audio.NormalizeLyrics(req.Lyrics),
		"from":   elsewhere(from, source),
		"origin": func() string {
			if from == "local" || from == "library" {
				return "builtin"
			}
			return "online"
		}(),
	})
}
