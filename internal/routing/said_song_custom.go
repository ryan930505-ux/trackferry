package routing

import (
	"strings"
	"unicode/utf8"
)

// SaidSong 从小爱实际播报的那句话里提取她念出的歌名。
// 转录经常把歌名听错（例如“刘老根”），而她念的内容更接近真实请求；
// 提取不到明确的“播放引导语 + 歌名”结构时返回空串，交由其它规则处理。
//
// 该函数为定制逻辑，从旧版 clues.go 中独立成文件，便于跟随上游更新时减少冲突。
func SaidSong(answer string) string {
	s := strings.TrimSpace(answer)
	if s == "" {
		return ""
	}
	found := false
	for _, lead := range []string{"一起听", "为你播放", "为您播放", "为你放", "给您放", "送上一首", "送上", "放一首", "来听", "播放"} {
		if i := strings.Index(s, lead); i >= 0 {
			s, found = s[i+len(lead):], true
			break
		}
	}
	if !found {
		return ""
	}
	for _, cut := range []string{"，", "。", "！", "？", ",", "!", "?", "；", ";", "\n", "试听", "完整版", "超清", "无损", "（", "(", "手机", "开通"} {
		if i := strings.Index(s, cut); i >= 0 {
			s = s[:i]
		}
	}
	s = strings.TrimSpace(strings.Trim(s, "《》「」\"'“” "))
	if n := utf8.RuneCountInString(s); n < 2 || n > 20 {
		return ""
	}
	if strings.ContainsAny(s, "会员开通小爱") {
		return ""
	}
	return s
}
