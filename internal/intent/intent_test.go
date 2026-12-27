package intent

import "testing"

func TestParse(t *testing.T) {
	t.Parallel()
	cases := []struct {
		in   string
		want Intent
	}{
		{"播放晴天", Intent{Kind: KindSong, Title: "晴天"}},
		{"播放周杰伦的晴天", Intent{Kind: KindSong, Title: "晴天", Artist: "周杰伦"}},
		{"我想听周杰伦唱的稻香。", Intent{Kind: KindSong, Title: "稻香", Artist: "周杰伦"}},
		{"播放周杰伦演唱的晴天", Intent{Kind: KindSong, Title: "晴天", Artist: "周杰伦"}},
		{"播放周杰伦演唱的歌", Intent{Kind: KindArtist, Artist: "周杰伦"}},
		{"播放周杰伦演唱的歌曲", Intent{Kind: KindArtist, Artist: "周杰伦"}},
		{"播放刘若英版本的后来", Intent{Kind: KindSong, Title: "后来", Artist: "刘若英版本"}},
		{"播放刘若英的版本的后来", Intent{Kind: KindSong, Title: "后来", Artist: "刘若英的版本"}},
		{"换成刘若英版本的", Intent{Kind: KindVersion, Artist: "刘若英", Follow: true}},
		{"换成刘若英版本", Intent{Kind: KindVersion, Artist: "刘若英", Follow: true}},
		{"换成刘若英演唱的", Intent{Kind: KindVersion, Artist: "刘若英", Follow: true}},
		{"放刘若英版本的", Intent{Kind: KindVersion, Artist: "刘若英", Title: "刘若英版本的"}},
		{"放刘若英演唱的", Intent{Kind: KindVersion, Artist: "刘若英", Title: "刘若英演唱的"}},
		{"来一首后来", Intent{Kind: KindSong, Title: "后来"}},
		{"小爱同学，放一首七里香吧", Intent{Kind: KindSong, Title: "七里香"}},
		{"播放歌曲夜曲", Intent{Kind: KindSong, Title: "夜曲"}},
		{"播放晴天这首歌", Intent{Kind: KindSong, Title: "晴天"}},
		{"播放周杰伦的歌", Intent{Kind: KindArtist, Artist: "周杰伦"}},
		{"我要听陈奕迅的歌曲", Intent{Kind: KindArtist, Artist: "陈奕迅"}},
		{"放点音乐", Intent{Kind: KindRandom}},
		{"播放音乐", Intent{Kind: KindRandom}},
		{"来点好听的歌", Intent{Kind: KindRandom}},
		{"随便放一首歌", Intent{Kind: KindRandom}},
		{"随机播放", Intent{Kind: KindRandom}},
		{"随机播放一下", Intent{Kind: KindRandom}},
		{"随机播放本地音乐", Intent{Kind: KindRandom}},
		{"随机播放本地歌曲", Intent{Kind: KindRandom}},
		{"随机播放本地的歌", Intent{Kind: KindRandom}},
		{"随机播放本地里的歌", Intent{Kind: KindRandom}},
		{"随机播放本地里随机的歌", Intent{Kind: KindRandom}},
		{"播放本地音乐", Intent{Kind: KindRandom}},
		{"播放曲库里的歌", Intent{Kind: KindRandom}},
		{"随机播放曲库", Intent{Kind: KindRandom}},
		{"随机播放飞牛音乐", Intent{Kind: KindRandom}},
		{"随机播放飞牛里的歌", Intent{Kind: KindRandom}},
		{"随机放首歌", Intent{Kind: KindRandom}},
		{"随机来一首", Intent{Kind: KindRandom}},
		{"随机听听", Intent{Kind: KindRandom}},
		{"给我随机播放", Intent{Kind: KindRandom}},
		{"帮我随机播放", Intent{Kind: KindRandom}},
		{"播放本地人", Intent{Kind: KindSong, Title: "本地人"}},
		{"播放飞牛音乐的收藏", Intent{Kind: KindList, Control: ListFavorites}},
		{"播放飞牛音乐的测试歌单", Intent{Kind: KindList, Control: ListPlaylist, Title: "测试"}},
		{"暂停", Intent{Kind: KindControl, Control: "pause"}},
		{"下一首", Intent{Kind: KindControl, Control: "next"}},
		{"播放新闻", Intent{}},
		{"播放郭德纲的相声", Intent{}},
		{"放假安排", Intent{}},
		{"今天天气怎么样", Intent{}},
		{"给我讲个故事", Intent{}},
		{"", Intent{}},
	}
	for _, c := range cases {
		if got := Parse(c.in); got != c.want {
			t.Errorf("Parse(%q) = %+v, want %+v", c.in, got, c.want)
		}
	}
}
