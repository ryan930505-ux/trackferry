package names

import (
	"strings"
	"unicode"

	"github.com/mozillazg/go-pinyin"
)

// LooseTitle reports whether two titles of four or more characters differ only in homophones:
// 小爱 hears 「慌啥子嘛」 as 「荒傻子吗」, and 慌/荒, 傻/啥 and 吗/嘛 are each the same sound. Up to
// three characters may differ, at least one has to match — a title of the same length whose
// every character is read the same way is the same song, however many of them were written down
// wrong.
//
// 定制逻辑：上游 near.go 提供字形/别名近似，这里额外提供“谐音听错”判定。独立成文件，
// 避免与上游同名文件整体合并时互相覆盖。
func LooseTitle(a, b string) bool {
	x, y := []rune(a), []rune(b)
	if len(x) != len(y) || len(x) < 4 {
		return false
	}
	limit := 3
	if len(x)-1 < limit {
		limit = len(x) - 1
	}
	diff := 0
	for i := range x {
		if x[i] == y[i] {
			continue
		}
		if !sameSound(x[i], y[i]) {
			return false
		}
		diff++
	}
	return diff > 0 && diff <= limit
}

// sameSound reports whether two Chinese characters are read the same, tone aside.
func sameSound(a, b rune) bool {
	if !unicode.Is(unicode.Han, a) || !unicode.Is(unicode.Han, b) {
		return false
	}
	args := pinyin.NewArgs()
	args.Heteronym = true
	args.Style = pinyin.Normal
	for _, one := range pinyin.Pinyin(string(a), args) {
		for _, two := range pinyin.Pinyin(string(b), args) {
			for _, p := range one {
				for _, q := range two {
					if p != "" && strings.EqualFold(p, q) {
						return true
					}
				}
			}
		}
	}
	return false
}
