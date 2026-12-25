package audio

import (
	"encoding/json"
	"fmt"
	"html"
	"regexp"
	"strconv"
	"strings"
	"unicode/utf8"
)

// 三段只有最后一段另带小数才是时分秒，否则最后一段是冒号分隔的小数。
const clockPattern = `(\d{1,4})\s*:\s*([0-5]?\d)(?:\s*:\s*([0-5]?\d)\s*[.,]\s*(\d+)|\s*[.,:]\s*(\d+))?`

var (
	lineClock    = regexp.MustCompile(`\[\s*` + clockPattern + `\s*\]`)
	leadingClock = regexp.MustCompile("^" + lineClock.String())
	lineNumber   = regexp.MustCompile(`^[（(]?\s*\p{Nd}+\s*[.．、)）:：-]?$`)
	wordClock    = regexp.MustCompile(`<\s*` + clockPattern + `\s*>`)
	lyricOffset  = regexp.MustCompile(`(?i)\[\s*offset\s*:\s*([+-]?)\s*(\d{1,12})\s*\]`)
	lyricInfo    = regexp.MustCompile(`(?i)\[\s*(?:ti|ar|al|by|au|length|re|ve|tool|language|id|kana|ver)\s*:[^\]]*\]`)
	sectionLabel = regexp.MustCompile(`^\[[^\[\]]*\]$`)
	karaokeLine  = regexp.MustCompile(`^\[(\d{1,12}),\d+\]`)
	karaokeWord  = regexp.MustCompile(`\((\d{1,12}),\d+(,\d+)?\)|<(\d{1,12}),\d+,\d+>`)
)

func millis(s string) int64 {
	n, _ := strconv.ParseInt(s, 10, 64)
	return n
}

func clockMS(m []string) int64 {
	min, sec, fraction := millis(m[1]), millis(m[2]), m[5]
	if m[3] != "" {
		min, sec, fraction = min*60+sec, millis(m[3]), m[4]
	}
	return min*60000 + sec*1000 + millis((fraction + "000")[:3])
}

func lyricTime(ms int64) string {
	ms = max(ms, 0)
	return fmt.Sprintf("%02d:%02d.%03d", ms/60000, ms/1000%60, ms%1000)
}

func validTimePrefix(prefix, rest string) (ok, keep bool) {
	label := strings.TrimSpace(prefix)
	if label == "" {
		return true, false
	}
	if strings.TrimSpace(rest) == "" || utf8.RuneCountInString(label) > 8 || strings.ContainsAny(label, "[]<>") {
		return false, false
	}
	if lineNumber.MatchString(label) {
		return true, false
	}
	if strings.HasSuffix(label, ":") || strings.HasSuffix(label, "：") {
		return strings.TrimRight(label, ":：") != "", true
	}
	return false, false
}

func hasNormalTime(row string) bool {
	first := lineClock.FindStringIndex(row)
	if first == nil {
		return false
	}
	ok, _ := validTimePrefix(row[:first[0]], row[first[1]:])
	return ok
}

func yrcInfoLine(trimmed string) (string, bool) {
	if !strings.HasPrefix(trimmed, "{") || !strings.HasSuffix(trimmed, "}") {
		return "", false
	}
	var info struct {
		T *int64 `json:"t"`
		C []struct {
			TX string `json:"tx"`
		} `json:"c"`
	}
	if json.Unmarshal([]byte(trimmed), &info) != nil || info.T == nil || *info.T < 0 || *info.T >= 10000*60000 || len(info.C) == 0 {
		return "", false
	}
	var b strings.Builder
	for _, part := range info.C {
		b.WriteString(part.TX)
	}
	if b.Len() == 0 {
		return "", false
	}
	return "[" + lyricTime(*info.T) + "]" + b.String(), true
}

// NormalizeLyrics 只供播放和预览，保留重复时间、空时间行和原来的行序。
func NormalizeLyrics(text string) string {
	out, _ := normalizeLyrics(text)
	return out
}

// HasTimedLyrics 和播放使用同一套识别规则，只有带文字的时间行才值得优先选用。
func HasTimedLyrics(text string) bool {
	_, timed := normalizeLyrics(text)
	return timed
}

func normalizeLyrics(text string) (string, bool) {
	text = strings.ReplaceAll(strings.ReplaceAll(text, "\r\n", "\n"), "\r", "\n")
	text = strings.TrimLeft(text, "\ufeff")
	if !strings.Contains(text, "[") && !strings.Contains(text, "-->") {
		return text, false
	}
	if strings.Contains(text, "-->") {
		if lrc, ok := subtitleLyrics(text); ok {
			text = lrc
		}
	}
	rows := strings.Split(text, "\n")
	kept := rows[:0]
	var offset int64
	count, karaoke := 0, 0
	for _, raw := range rows {
		row := strings.TrimLeft(raw, "\ufeff")
		if strings.Contains(row, "[") {
			row = lyricOffset.ReplaceAllStringFunc(row, func(tag string) string {
				m := lyricOffset.FindStringSubmatch(tag)
				offset = max(-60000, min(60000, millis(m[1]+m[2])))
				return ""
			})
			row = lyricInfo.ReplaceAllString(row, "")
		}
		trimmed := strings.TrimSpace(row)
		if trimmed == "" && row != raw {
			continue
		}
		if karaokeLine.MatchString(trimmed) {
			karaoke++
			count++
		} else if trimmed != "" && !sectionLabel.MatchString(trimmed) {
			if _, ok := yrcInfoLine(trimmed); !ok && !hasNormalTime(row) {
				count++
			}
		}
		kept = append(kept, row)
	}

	type parsedRow struct {
		raw       string
		hasTime   bool
		firstRaw  int64
		firstTime string
		tags      string
		body      string
	}
	parsed := make([]parsedRow, len(kept))
	isKaraoke := karaoke*2 > count
	for i, row := range kept {
		if isKaraoke {
			trimmed := strings.TrimSpace(row)
			if m := karaokeLine.FindStringSubmatch(trimmed); m != nil {
				start := millis(m[1])
				row = "[" + lyricTime(start) + "]" + karaokeWords(trimmed[len(m[0]):], start)
			} else if line, ok := yrcInfoLine(trimmed); ok {
				row = line
			}
		}
		first := lineClock.FindStringIndex(row)
		if first == nil {
			parsed[i] = parsedRow{raw: row}
			continue
		}
		ok, keep := validTimePrefix(row[:first[0]], row[first[1]:])
		if !ok {
			parsed[i] = parsedRow{raw: row}
			continue
		}
		prefix := ""
		if keep {
			prefix = row[:first[0]]
		}
		// 只有行首相连的时间才是重复唱，其余方括号时间属于这句里的字或同时间译文。
		var tags strings.Builder
		var firstRaw int64
		var firstTime string
		rest := row[first[0]:]
		for {
			next := strings.TrimLeft(rest, " \t")
			m := leadingClock.FindStringSubmatch(next)
			if m == nil {
				break
			}
			rawMS := clockMS(m)
			stamp := lyricTime(rawMS - offset)
			if tags.Len() == 0 {
				firstRaw = rawMS
				firstTime = stamp
			}
			tags.WriteString("[" + stamp + "]")
			rest = next[len(m[0]):]
		}
		parsed[i] = parsedRow{
			raw:       row,
			hasTime:   true,
			firstRaw:  firstRaw,
			firstTime: firstTime,
			tags:      tags.String(),
			body:      prefix + rest,
		}
	}

	type outRow struct {
		text      string
		plainBody string
		hasTime   bool
		hasText   bool
	}
	out := make([]outRow, 0, len(parsed))
	timedTextLines, plainTextLines := 0, 0
	emitTimed := func(tags, firstTime, body string) {
		body = shiftWords(body, offset)
		if fw := wordClock.FindStringIndex(body); fw != nil && strings.TrimSpace(body[:fw[0]]) != "" {
			body = "<" + firstTime + ">" + body
		}
		plainBody := strings.TrimSpace(wordClock.ReplaceAllString(body, ""))
		hasText := plainBody != ""
		if hasText {
			timedTextLines++
		}
		out = append(out, outRow{text: tags + body, plainBody: plainBody, hasTime: true, hasText: hasText})
	}

	for i, p := range parsed {
		if !p.hasTime {
			if trimmed := strings.TrimSpace(p.raw); trimmed != "" && !sectionLabel.MatchString(trimmed) {
				plainTextLines++
			}
			out = append(out, outRow{text: p.raw})
			continue
		}
		matches := lineClock.FindAllStringSubmatchIndex(p.body, -1)
		if len(matches) == 0 {
			emitTimed(p.tags, p.firstTime, p.body)
			continue
		}
		// 判定行内方括号时间是同时间原文/译文挤在一行，还是合法逐字，否则只去方括号。
		sameSplit := true
		var segs []string
		prevPos := 0
		for _, loc := range matches {
			m := lineClock.FindStringSubmatch(p.body[loc[0]:loc[1]])
			if clockMS(m) != p.firstRaw {
				sameSplit = false
				break
			}
			seg := strings.TrimSpace(p.body[prevPos:loc[0]])
			if strings.TrimSpace(wordClock.ReplaceAllString(seg, "")) == "" {
				sameSplit = false
				break
			}
			segs = append(segs, seg)
			prevPos = loc[1]
		}
		if sameSplit {
			tail := strings.TrimSpace(p.body[prevPos:])
			if strings.TrimSpace(wordClock.ReplaceAllString(tail, "")) == "" {
				sameSplit = false
			} else {
				segs = append(segs, tail)
			}
		}
		if sameSplit {
			for _, seg := range segs {
				emitTimed(p.tags, p.firstTime, seg)
			}
			continue
		}

		nextLimit := p.firstRaw + 15000
		for j := i + 1; j < len(parsed); j++ {
			if parsed[j].hasTime && parsed[j].firstRaw > p.firstRaw {
				nextLimit = parsed[j].firstRaw
				break
			}
		}
		validInline := true
		prevMS := p.firstRaw
		for _, loc := range matches {
			ms := clockMS(lineClock.FindStringSubmatch(p.body[loc[0]:loc[1]]))
			if ms < prevMS || ms > nextLimit {
				validInline = false
				break
			}
			prevMS = ms
		}
		var body string
		if validInline {
			body = lineClock.ReplaceAllStringFunc(p.body, func(tag string) string { return "<" + tag[1:len(tag)-1] + ">" })
		} else {
			body = lineClock.ReplaceAllStringFunc(p.body, func(tag string) string { return tag[1 : len(tag)-1] })
		}
		emitTimed(p.tags, p.firstTime, body)
	}

	demote := timedTextLines == 0 || (timedTextLines == 1 && plainTextLines >= 2)
	res := make([]string, 0, len(out))
	for _, r := range out {
		if !demote {
			res = append(res, r.text)
			continue
		}
		if r.hasTime {
			if r.hasText {
				res = append(res, r.plainBody)
			}
			continue
		}
		if !sectionLabel.MatchString(strings.TrimSpace(r.text)) {
			res = append(res, r.text)
		}
	}
	return strings.Join(res, "\n"), !demote
}

func shiftWords(s string, offset int64) string {
	return wordClock.ReplaceAllStringFunc(s, func(tag string) string {
		return "<" + lyricTime(clockMS(wordClock.FindStringSubmatch(tag))-offset) + ">"
	})
}

// QRC 把绝对时间放在字后，YRC 放在字前，KRC 则从行首开始计时。
func karaokeWords(s string, start int64) string {
	var b strings.Builder
	pos := 0
	for _, m := range karaokeWord.FindAllStringSubmatchIndex(s, -1) {
		words := s[pos:m[0]]
		if m[6] >= 0 {
			b.WriteString(words + "<" + lyricTime(start+millis(s[m[6]:m[7]])) + ">")
		} else {
			tag := "<" + lyricTime(millis(s[m[2]:m[3]])) + ">"
			if m[4] >= 0 {
				b.WriteString(words + tag)
			} else {
				b.WriteString(tag + words)
			}
		}
		pos = m[1]
	}
	b.WriteString(s[pos:])
	return b.String()
}

const subtitleTime = `(?:\d{2,4}:)?[0-5]\d:[0-5]\d[.,]\d{3}`

var (
	cueTimes  = regexp.MustCompile(`^(` + subtitleTime + `)\s+-->\s+(` + subtitleTime + `)(?:\s+.*)?$`)
	cueBreak  = regexp.MustCompile(`\n[ \t]*\n+`)
	cueMarkup = regexp.MustCompile(`(?i)</?(?:b|i|u|s|font|c|v|ruby|rt|lang)(?:[.\s][^<>]*)?>|<` + subtitleTime + `>`)
)

// 只在整份字幕能按块读取时转换，避免误吞歌词中的序号和箭头。
func subtitleLyrics(text string) (string, bool) {
	var out []string
	var lastEnd int64
	blocks := cueBreak.Split(strings.TrimSpace(text), -1)
	vtt := strings.HasPrefix(blocks[0], "WEBVTT")
	for i, block := range blocks {
		if vtt {
			if i == 0 {
				if !strings.Contains(block, "-->") {
					continue
				}
				_, block, _ = strings.Cut(block, "\n")
			}
			if strings.HasPrefix(block, "NOTE ") || strings.HasPrefix(block, "NOTE\n") || strings.HasPrefix(block, "STYLE\n") || strings.HasPrefix(block, "REGION\n") {
				continue
			}
		}
		line, words, _ := strings.Cut(block, "\n")
		if !strings.Contains(line, "-->") {
			if _, err := strconv.Atoi(strings.TrimSpace(line)); !vtt && err != nil {
				return "", false
			}
			line, words, _ = strings.Cut(words, "\n")
		}
		m := cueTimes.FindStringSubmatch(strings.TrimSpace(line))
		if m == nil || words == "" || strings.Contains(words, "-->") {
			return "", false
		}
		start := clockMS(lineClock.FindStringSubmatch("[" + m[1] + "]"))
		end := clockMS(lineClock.FindStringSubmatch("[" + m[2] + "]"))
		if end < start {
			return "", false
		}
		// 网页和电视把至少 4 秒的空档显示为间奏。
		if len(out) > 0 && start-lastEnd >= 4000 {
			out = append(out, "["+lyricTime(lastEnd)+"]")
		}
		for row := range strings.SplitSeq(words, "\n") {
			out = append(out, "["+lyricTime(start)+"]"+html.UnescapeString(cueMarkup.ReplaceAllString(row, "")))
		}
		lastEnd = end
	}
	return strings.Join(out, "\n"), len(out) > 0
}
