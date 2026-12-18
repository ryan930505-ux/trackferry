package online

// 定制：单曲之后的“在线推荐连播”。
//
// 上游单曲续播只从本地曲库/收藏随机抽歌；曲库为空或音源（Navidrome/飞牛音乐）
// 响应慢时，一首在线歌播完就没有后续。这里用当前这首歌的歌手/风格关键词，通过
// 已启用的在线音源再搜一批“不同名字”的歌作为续播候选。播放地址不持久化，真正
// 切到那一首时仍由 takeover 的在线解析按 key 重新取流，和普通在线队列一致。

import (
	"context"
	"regexp"
	"strings"
	"time"
)

// FollowQuery 是“一首之后接着放”的种子信息。
type FollowQuery struct {
	Title  string
	Artist string
	List   string // 语音点歌时的风格/歌单名，例如“闽南歌曲”
}

// FollowBatch 是单曲后一次补的在线推荐数量上限。
const FollowBatch = 40

// followSearchTimeout 是单个关键词搜索的最长等待；多源搜索内部已有并发与超时。
const followSearchTimeout = 12 * time.Second

// followEnough：第一个关键词能选出这么多首不同的歌，就不再补第二个关键词。
const followEnough = 15

var (
	followBracketRe = regexp.MustCompile(`\s*[(（【\[][^)）】\]]*[)）】\]]\s*`)
	followFeatRe    = regexp.MustCompile(`(?i)\s+(?:feat|ft|with)\.?\s.*$`)
	followPunctRe   = regexp.MustCompile(`[\s\p{P}\p{S}]+`)
)

// normFollowTitle 把同一首歌的括号备注、feat 后缀、标点和大小写差异归一，
// 便于把“同一首歌的不同版本/翻唱”识别成重复。
func normFollowTitle(s string) string {
	s = strings.TrimSpace(s)
	if s == "" {
		return ""
	}
	s = followBracketRe.ReplaceAllString(s, " ")
	s = followFeatRe.ReplaceAllString(s, "")
	s = strings.ToLower(s)
	s = followPunctRe.ReplaceAllString(s, "")
	return s
}

// unknownFollowArtist 是各源常见的“没有歌手”占位，不适合作为搜索词。
var unknownFollowArtist = map[string]bool{
	"": true, "未知歌手": true, "未知艺术家": true, "未知": true,
	"佚名": true, "anonymous": true, "unknown": true, "various artists": true,
	"various": true, "va": true, "群星": true,
}

func usableFollowWord(s string) bool {
	s = strings.TrimSpace(s)
	if s == "" || len([]rune(s)) > 60 {
		return false
	}
	return true
}

// systemFollowList 是程序自己生成的队列名，不是用户的风格/歌单关键词，不能拿去搜索。
func systemFollowList(list string) bool {
	for _, mark := range []string{
		"接力", "随机", "接着", "曲库", "收藏", "在线推荐", "我的", "播放列表", "顺序",
	} {
		if strings.Contains(list, mark) {
			return true
		}
	}
	return false
}

// followQueries 按“歌手 → 风格/列表名 → 歌名”的优先级给出最多两个搜索词，并去重。
func followQueries(q FollowQuery) []string {
	var out []string
	seen := map[string]bool{}
	add := func(raw string) {
		w := strings.TrimSpace(raw)
		if !usableFollowWord(w) {
			return
		}
		key := normFollowTitle(w)
		if key == "" || seen[key] {
			return
		}
		seen[key] = true
		out = append(out, w)
	}

	if !unknownFollowArtist[strings.ToLower(strings.TrimSpace(q.Artist))] {
		add(q.Artist)
	}
	if list := strings.TrimSpace(q.List); list != "" && !systemFollowList(list) {
		// “叶启田的歌”这类歌手列表名和歌手搜索等价，不必再查一遍；其余如“闽南歌曲”保留。
		if artistKey := normFollowTitle(q.Artist); artistKey == "" ||
			!strings.Contains(normFollowTitle(list), artistKey) {
			add(list)
		}
	}
	if len(out) == 0 {
		add(q.Title)
	}
	if len(out) > 2 {
		out = out[:2]
	}
	return out
}

// PickFollowCandidates 从搜索结果里挑出适合连播的歌：
//   - 必须有可重新取流的 Key 和歌名；
//   - 排除与种子同名的歌（同一首的多版本/翻唱不当成后续多首）；
//   - 按归一化歌名去重，每个歌名只保留最靠前的一个候选（源顺序即排序/优先级）。
func PickFollowCandidates(cands []Candidate, seedTitle string, n int) []Candidate {
	if n <= 0 {
		n = FollowBatch
	}
	seed := normFollowTitle(seedTitle)
	seen := make(map[string]bool)
	out := make([]Candidate, 0, min(n, len(cands)))
	for _, c := range cands {
		if strings.TrimSpace(c.Key) == "" {
			continue
		}
		nt := normFollowTitle(c.Title)
		if nt == "" {
			continue
		}
		if seed != "" && nt == seed {
			continue
		}
		if seen[nt] {
			continue
		}
		seen[nt] = true
		out = append(out, c)
		if len(out) >= n {
			break
		}
	}
	return out
}

// FollowCandidates 按种子的歌手/风格在线搜索，返回去重后的推荐歌曲。
// 搜索服务不可用、关键词为空或全部失败时返回 nil，由调用方回退本地随机。
func (s *Service) FollowCandidates(ctx context.Context, q FollowQuery, n int) []Candidate {
	if s == nil || n <= 0 {
		return nil
	}
	queries := followQueries(q)
	if len(queries) == 0 {
		return nil
	}
	var merged []Candidate
	for i, query := range queries {
		if i > 0 && len(PickFollowCandidates(merged, q.Title, n)) >= followEnough {
			break
		}
		cctx, cancel := context.WithTimeout(ctx, followSearchTimeout)
		found, _ := s.Search(cctx, query)
		cancel()
		merged = append(merged, found...)
	}
	return PickFollowCandidates(merged, q.Title, n)
}
