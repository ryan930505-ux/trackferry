package routing

import (
	"slices"
	"testing"

	"trackferry/internal/intent"
	"trackferry/internal/online"
)

func TestReadingsSplitAtFirstDe(t *testing.T) {
	t.Parallel()
	for q, want := range map[string]online.Reading{
		"播放汪峰的怒放的生命":     {Title: "怒放的生命", Artist: "汪峰"},
		"播放Beyond的真的爱你":  {Title: "真的爱你", Artist: "Beyond"},
		"播放Beyond 的真的爱你": {Title: "真的爱你", Artist: "Beyond"},
		"播放陈奕迅的你的背包":     {Title: "你的背包", Artist: "陈奕迅"},
	} {
		in := intent.Parse(q)
		rds := Readings(in)
		if rds[0] != want {
			t.Errorf("%s 先试的是 %+v，应为 %+v", q, rds[0], want)
		}
		// 最后一项是整句：既是去平台搜的词，也让本身带两个“的”的歌名照旧能找到。
		if last := rds[len(rds)-1]; last != (online.Reading{Title: in.Title}) {
			t.Errorf("%s 最后没有按整句找：%+v", q, last)
		}
	}
	for _, q := range []string{"播放怒放的生命", "播放晴天"} {
		in := intent.Parse(q)
		if slices.ContainsFunc(Readings(in), func(r online.Reading) bool { return r.Artist != in.Artist && r.Artist != "" }) {
			t.Errorf("%s 不该多拆出歌手：%+v", q, Readings(in))
		}
	}
}
