package library

import (
	"fmt"
	"path"
	"slices"
	"strings"
	"testing"
	"time"

	"trackferry/internal/store"
)

// 方案里的例子表：曲库和视频都是虚构的路径，歌手歌名只用来核对规则。
func matchIndex() *index {
	rows := []store.TrackRow{}
	for _, s := range []struct {
		path, title, artist, album string
		secs                       int64
	}{
		{"周杰伦/叶惠美/03 晴天.flac", "晴天", "周杰伦", "叶惠美", 269},
		{"合集/晴天.mp3", "晴天", "周杰伦", "华语精选", 268},
		{"周杰伦/现场/晴天 (Live).flac", "晴天 (Live)", "周杰伦", "现场", 290},
		{"周杰伦/叶惠美/05 七里香.flac", "七里香", "周杰伦", "叶惠美", 299},
		{"刘瑞琦/晴天.mp3", "晴天", "刘瑞琦", "翻唱集", 250},
		{"Beyond/海阔天空.flac", "海阔天空", "Beyond", "乐与怒", 326},
		{"信乐团/海阔天空.flac", "海阔天空", "信乐团", "海阔天空", 330},
		{"周杰伦/依然范特西/千里之外.flac", "千里之外", "周杰伦/费玉清", "依然范特西", 255},
		{"刘若英/后来.flac", "后来", "刘若英", "我等你", 341},
		{"刘若英/后来 (伴奏).flac", "后来 (伴奏)", "刘若英", "我等你", 341},
		{"五月天/倔强.flac", "倔强", "五月天", "神的孩子都在跳舞", 262},
		{"A-Lin/给我一个理由忘记.flac", "给我一个理由忘记", "A-Lin", "寂寞不痛", 283},
		{"邓紫棋/泡沫.flac", "泡沫", "G.E.M.邓紫棋", "Xposed", 258},
		{"张学友/吻别.flac", "吻别", "张学友", "吻别", 300},
		{"Imagine Dragons/Demons.flac", "Demons", "Imagine Dragons", "Night Visions", 177},
		// 表以外的几种
		{"Daft Punk/One More Time.flac", "One More Time", "Daft Punk", "Discovery", 320},
		{"某某/双语(国语).flac", "双语(国语)", "某某", "", 200},
		{"某某/双语(粤语).flac", "双语(粤语)", "某某", "", 200},
		{"甲/01 同名.flac", "同名", "歌手甲", "合辑", 200},
		{"甲/09 同名.flac", "同名", "歌手乙", "合辑", 200},
		{"现场/倔强.flac", "倔强", "五月天", "诺亚方舟演唱会", 262},
		{"DJ小鱼/夜路.flac", "夜路", "DJ小鱼", "", 200},
		{"DJ小鱼/夜路 (DJ).flac", "夜路 (DJ)", "DJ小鱼", "", 200},
		{"MC小鱼/夜路.flac", "夜路", "MC小鱼", "", 200},
		{"群星/祝福.flac", "祝福", "群星", "", 200},
		{"互换/a.flac", "南风", "北岸", "", 200},
		{"互换/b.flac", "北岸", "南风", "", 200},
		{"影视/远山.flac", "远山 (电视剧《虚构》主题曲)", "歌手甲", "", 200},
		// 数字歌手和歌名、写在括号外的版本和 feat.
		{"911/痴情玫瑰花.flac", "痴情玫瑰花", "911", "", 230},
		{"周杰伦/365.flac", "365", "周杰伦", "", 210},
		{"歌手丙/海风.flac", "海风", "歌手丙", "", 240},
		{"歌手丙/海风 伴奏.flac", "海风 伴奏", "歌手丙", "", 240},
		{"歌手丙/潮汐.flac", "潮汐 (Instrumental)", "歌手丙", "", 240},
		{"The Chainsmokers/Closer.flac", "Closer feat. Halsey", "The Chainsmokers", "Collage", 244},
		{"组合/某夜.flac", "某夜", "小鬼-王琳凯", "", 200},
		// 版本只写在文件夹上，别处还有同一歌手的录音室版。
		{"五月天/诺亚方舟演唱会/02 温柔.flac", "温柔", "五月天", "", 240},
		{"五月天/录音室/温柔.flac", "温柔", "五月天", "爱情万岁", 240},
		{"Eason/DUO Live/03 K歌之王.flac", "K歌之王", "陈奕迅", "DUO", 240},
		{"Live/单曲.flac", "单曲", "甲乙", "", 240},
		{"现场/张三/平凡.flac", "平凡", "张三", "平凡", 240},
		{"翻唱合集/李四 - 小路.flac", "小路", "李四", "", 240},
		{"伴奏/王五 - 大海 (伴奏).flac", "大海 (伴奏)", "王五", "", 240},
		{"DJ/赵六/夜.flac", "夜", "赵六", "", 240},
		{"普通/陈七/山.flac", "山", "陈七", "专辑", 240},
		{"Live/晴天.flac", "晴天", "歌手丁", "", 240},
	} {
		rows = append(rows, store.TrackRow{ID: int64(len(rows) + 1), Path: s.path, Root: path.Dir(s.path), Title: s.title, Artist: s.artist, Album: s.album, DurationMS: s.secs * 1000, Tagged: true})
	}
	return newIndex(rows)
}

func TestMatchVideos(t *testing.T) {
	t.Parallel()
	x := matchIndex()
	min := int64(60 * 1000)
	for _, c := range []struct {
		video  string
		length int64
		want   []string
	}{
		{"周杰伦/叶惠美/03 晴天.mp4", 0, []string{"周杰伦/叶惠美/03 晴天.flac", "合集/晴天.mp3"}},
		{"周杰伦/叶惠美/MV/03 晴天.mkv", 0, []string{"周杰伦/叶惠美/03 晴天.flac", "合集/晴天.mp3"}},
		{"五月天/诺亚方舟演唱会/02 温柔.mp4", 0, []string{"五月天/诺亚方舟演唱会/02 温柔.flac"}},
		{"五月天/诺亚方舟演唱会/MV/02 温柔.mp4", 0, []string{"五月天/诺亚方舟演唱会/02 温柔.flac"}},
		{"Eason/DUO Live/03 K歌之王.mp4", 0, []string{"Eason/DUO Live/03 K歌之王.flac"}},
		{"Live/单曲.mp4", 0, []string{"Live/单曲.flac"}},
		{"现场/张三/平凡.mp4", 0, []string{"现场/张三/平凡.flac"}},
		{"翻唱合集/李四 - 小路.mp4", 0, []string{"翻唱合集/李四 - 小路.flac"}},
		{"伴奏/王五 - 大海 (伴奏).mp4", 0, []string{"伴奏/王五 - 大海 (伴奏).flac"}},
		{"DJ/赵六/夜.mp4", 0, []string{"DJ/赵六/夜.flac"}},
		{"MV/演唱会/陈七 - 山.mp4", 0, nil},
		{"普通/陈七/山.mp4", 0, []string{"普通/陈七/山.flac"}},
		{"Live/晴天 (Live).mp4", 0, nil},
		{"MV/周杰伦 - 晴天.mp4", 5 * min, []string{"周杰伦/叶惠美/03 晴天.flac", "合集/晴天.mp3"}},
		{"MV/晴天-周杰伦【官方MV】1080P.mp4", 0, []string{"周杰伦/叶惠美/03 晴天.flac", "合集/晴天.mp3"}},
		{"MV/周杰伦/晴天.mp4", 0, []string{"周杰伦/叶惠美/03 晴天.flac", "合集/晴天.mp3"}},
		{"MV/周杰伦 - 晴天 (Live).mp4", 0, []string{"周杰伦/现场/晴天 (Live).flac"}},
		{"合集/晴天 (Live).mp4", 0, nil},
		{"MV/晴天.mp4", 0, nil},
		{"MV/海阔天空.mp4", 0, nil},
		{"MV/刘瑞琦 - 晴天.mp4", 0, []string{"刘瑞琦/晴天.mp3"}},
		{"MV/A-Lin-给我一个理由忘记.mp4", 0, []string{"A-Lin/给我一个理由忘记.flac"}},
		{"MV/Beyond - 海阔天空 4K 60fps.mkv", 0, []string{"Beyond/海阔天空.flac"}},
		{"MV/费玉清 - 千里之外.mp4", 0, []string{"周杰伦/依然范特西/千里之外.flac"}},
		{"MV/邓紫棋 - 泡沫 Official Music Video.webm", 0, []string{"邓紫棋/泡沫.flac"}},
		{"KTV/张学友-吻别-国语-流行.mpg", 0, []string{"张学友/吻别.flac"}},
		{"MV/刘若英 - 后来 (伴奏).mp4", 0, []string{"刘若英/后来 (伴奏).flac"}},
		{"MV/刘若英 - 后来 钢琴版.mp4", 0, nil},
		{"MV/Imagine Dragons - Demons (Official Video).mp4", 0, []string{"Imagine Dragons/Demons.flac"}},
		{"MV/五月天 - 倔强.mp4", 130 * min, nil},
		{"MV/五月天 - 倔强.mp4", 20 * 1000, nil},
		{"演唱会/五月天 诺亚方舟演唱会.mkv", 0, nil},
		{"MV/周杰伦 - 晴天+七里香.mp4", 0, nil},
		{"MV/周杰伦 - 七里香 预告.mp4", 0, nil},
		{"MV/五月天 - 倔犟.mp4", 0, nil},
		// 表以外：容易配错的几种
		{"MV/Daft Punk - One More Time.mp4", 0, []string{"Daft Punk/One More Time.flac"}},
		{"MV/某某 - 双语.mp4", 0, nil},
		{"MV/某某 - 双语 粤语.mp4", 0, []string{"某某/双语(粤语).flac"}},
		{"甲/同名.mp4", 0, nil},
		{"甲/09 同名.mp4", 0, []string{"甲/09 同名.flac"}},
		{"现场/倔强.mp4", 0, []string{"现场/倔强.flac"}},
		{"MV/五月天 - 倔强.mp4", 0, []string{"五月天/倔强.flac"}},
		{"MV/小鱼 - 夜路.mp4", 0, nil},
		{"MV/群星 - 祝福.mp4", 0, nil},
		{"MV/南风 - 北岸.mp4", 0, nil},
		{"MV/歌手甲 - 远山.mp4", 0, []string{"影视/远山.flac"}},
		{"/vol1/我的视频/周杰伦/晴天.mp4", 0, []string{"周杰伦/叶惠美/03 晴天.flac", "合集/晴天.mp3"}},
		{"翻唱/周杰伦/晴天.mp4", 0, nil},
		{"伴奏/周杰伦/晴天.mp4", 0, nil},
		{"演唱会/周杰伦/晴天.mp4", 0, []string{"周杰伦/现场/晴天 (Live).flac"}},
		{"翻唱/精选/周杰伦 - 晴天.mp4", 0, nil},
		{"伴奏/刘若英/后来.mp4", 0, []string{"刘若英/后来 (伴奏).flac"}},
		{"MV/DJ小鱼 - 夜路 (DJ).mp4", 0, []string{"DJ小鱼/夜路 (DJ).flac"}},
		{"DJ/精选/DJ小鱼 - 夜路.mp4", 0, []string{"DJ小鱼/夜路 (DJ).flac"}},
		{"MV/DJ小鱼 - DJ - 夜路.mp4", 0, []string{"DJ小鱼/夜路 (DJ).flac"}},
		{"MV/DJ小鱼 (DJ) - 夜路.mp4", 0, []string{"DJ小鱼/夜路 (DJ).flac"}},
		{"MV/[MV] 01 - 周杰伦 - 晴天 [1080P].mp4", 0, []string{"周杰伦/叶惠美/03 晴天.flac", "合集/晴天.mp3"}},
		{"MV/[MV] 01 - 别人 - 周杰伦 - 晴天.mp4", 0, nil},
		{"MV/A-Lin(黄丽玲)-给我一个理由忘记.mp4", 0, []string{"A-Lin/给我一个理由忘记.flac"}},
		{"MV/A-Lin(黄丽玲)-其他-给我一个理由忘记.mp4", 0, nil},
		{"MV/A-Lin(黄丽玲)-给我一个理由忘记 (未知).mp4", 0, nil},
		// 版本写在歌手那一段、中间一段或上级文件夹里
		{"MV/Live - 周杰伦 - 晴天.mp4", 0, []string{"周杰伦/现场/晴天 (Live).flac"}},
		{"MV/周杰伦 - 现场 - 晴天.mp4", 0, []string{"周杰伦/现场/晴天 (Live).flac"}},
		{"MV/周杰伦 (Live) - 晴天.mp4", 0, []string{"周杰伦/现场/晴天 (Live).flac"}},
		{"MV/周杰伦 (伴奏) - 晴天.mp4", 0, nil},
		{"MV/翻唱 - 周杰伦 - 晴天.mp4", 0, nil},
		{"MV/预告 - 周杰伦 - 晴天.mp4", 0, nil},
		{"MV/周杰伦 (片段) - 晴天.mp4", 0, nil},
		{"MV/周杰伦 (幕后花絮) - 晴天.mp4", 0, nil},
		{"MV/周杰伦 - 2024演唱会 - 晴天.mp4", 0, nil},
		{"周杰伦 (演唱会)/晴天.mp4", 0, []string{"周杰伦/现场/晴天 (Live).flac"}},
		{"周杰伦 - 翻唱/晴天.mp4", 0, nil},
		{"演唱会/周杰伦 - 晴天.mp4", 0, []string{"周杰伦/现场/晴天 (Live).flac"}},
		{"翻唱/MV/周杰伦 - 晴天.mp4", 0, nil},
		{"翻唱/刘瑞琦 - 晴天.mp4", 0, []string{"刘瑞琦/晴天.mp3"}}, // 专辑本来就叫翻唱集
		{"抖音热歌/周杰伦 - 晴天.mp4", 0, []string{"周杰伦/叶惠美/03 晴天.flac", "合集/晴天.mp3"}},
		{"MV/DJ小鱼 - 夜路.mp4", 0, []string{"DJ小鱼/夜路.flac"}},
		{"DJ小鱼/MV/DJ小鱼 - 夜路 1080p.mp4", 0, []string{"DJ小鱼/夜路.flac"}},
		// 多出来的一段：专辑可以，认不得的不行
		{"MV/晴天 - 七里香 - 周杰伦.mp4", 0, nil},
		{"MV/晴天-七里香-周杰伦.mp4", 0, nil},
		{"MV/刘瑞琦 - 周杰伦 - 晴天.mp4", 0, nil},
		{"MV/周杰伦 - 叶惠美 - 七里香.mp4", 0, []string{"周杰伦/叶惠美/05 七里香.flac"}},
		{"MV/周杰伦-费玉清-千里之外.mp4", 0, []string{"周杰伦/依然范特西/千里之外.flac"}},
		{"MV/A-Lin - 给我一个理由忘记 - 国语.mp4", 0, []string{"A-Lin/给我一个理由忘记.flac"}},
		{"MV/小鬼-王琳凯 - 某夜.mp4", 0, []string{"组合/某夜.flac"}},
		{"MV/小鬼-王琳凯-某夜.mp4", 0, []string{"组合/某夜.flac"}},
		{"MV/邓紫棋 (G.E.M.) - 泡沫.mp4", 0, []string{"邓紫棋/泡沫.flac"}},
		{"周杰伦 - 精选/七里香.mp4", 0, []string{"周杰伦/叶惠美/05 七里香.flac"}},
		{"群星 - 精选/祝福.mp4", 0, nil},
		// 歌手/专辑/歌名：专辑要对得上
		{"影音/周杰伦/叶惠美/七里香.mp4", 0, []string{"周杰伦/叶惠美/05 七里香.flac"}},
		{"影音/周杰伦/别的/七里香.mp4", 0, nil},
		{"MV/周杰伦 - 叶惠美 - 晴天.mp4", 0, []string{"周杰伦/叶惠美/03 晴天.flac", "合集/晴天.mp3"}},
		{"影音/周杰伦/叶惠美/晴天.mp4", 0, []string{"周杰伦/叶惠美/03 晴天.flac", "合集/晴天.mp3"}},
		// 数字不一定是曲号
		{"MV/911 - 痴情玫瑰花.mp4", 0, []string{"911/痴情玫瑰花.flac"}},
		{"MV/365 - 周杰伦.mp4", 0, []string{"周杰伦/365.flac"}},
		{"MV/05 - 周杰伦 - 七里香.mp4", 0, []string{"周杰伦/叶惠美/05 七里香.flac"}},
		{"周杰伦/05 - 七里香.mp4", 0, []string{"周杰伦/叶惠美/05 七里香.flac"}},
		{"甲/09 同名 1080p.mp4", 0, []string{"甲/09 同名.flac"}},
		// 曲库里的版本和 feat. 写在括号里外都认
		{"MV/歌手丙 - 海风 (Instrumental).mp4", 0, []string{"歌手丙/海风 伴奏.flac"}},
		{"MV/歌手丙 - 海风.mp4", 0, []string{"歌手丙/海风.flac"}},
		{"MV/歌手丙 - 潮汐 伴奏.mp4", 0, []string{"歌手丙/潮汐.flac"}},
		{"MV/歌手丙 - 潮汐.mp4", 0, nil},
		{"MV/The Chainsmokers - Closer.mp4", 0, []string{"The Chainsmokers/Closer.flac"}},
		{"MV/.mp4", 0, nil},
		{"MV/ - .mp4", 0, nil},
	} {
		v := store.VideoRow{Path: c.video, DurationMS: c.length}
		var got []string
		for _, i := range newMVMatcher(x, []store.VideoRow{v}).match(v) {
			got = append(got, x.rows[i].Path)
		}
		if !slices.Equal(got, c.want) {
			t.Errorf("%s（%d 秒）\n  配到 %s\n  应是 %s", c.video, c.length/1000, strings.Join(got, "、"), strings.Join(c.want, "、"))
		}
	}
	t.Run("专辑标明演唱会时仍配给另一份现场版", func(t *testing.T) {
		v := store.VideoRow{Path: "五月天/诺亚方舟演唱会/01 倔强.mp4"}
		live := x.rows[x.byPath["现场/倔强.flac"]]
		live.ID, live.Path, live.Root = int64(len(x.rows)+1), "五月天/诺亚方舟演唱会/01 倔强.flac", path.Dir(v.Path)
		both := newIndex(append(slices.Clone(x.rows), live))
		got := newMVMatcher(both, []store.VideoRow{v}).match(v)
		if !slices.Equal(got, []int{both.byPath["现场/倔强.flac"], both.byPath[live.Path]}) {
			t.Errorf("%s 配到 %v", v.Path, got)
		}
	})
}

// 跳过正则的判断不能漏掉任何一种字样。
func TestNoiseHints(t *testing.T) {
	t.Parallel()
	for _, s := range []string{"a Official Video", "a Official HD MV", "a Lyric Video", "a official", "a mv", "a 官方版", "a 完整版", "a 高清", "a 超清", "a 蓝光", "a 字幕版", "a 中字",
		"a 1920x1080", "a 1080P", "a 576i", "a 4K", "a 60 FPS", "a UHD", "a HDR10", "a x.265", "a H264", "a HEVC", "a AVC", "a AV1", "a VP9", "a AAC", "a E-AC3", "a eac3", "a DTS", "a FLAC", "a 10bit", "a WEB-DL", "a webrip", "a Blu-Ray"} {
		if videoNoise.ReplaceAllString(s, "") == s || !maybeNoisy(s) {
			t.Errorf("%q", s)
		}
	}
	if maybeNoisy("歌手甲 - 远山") || maybeNoisy("05 Somebody - Hello") {
		t.Error("普通名字不用跑正则")
	}
}

// 两万首歌平铺在一个文件夹、两百个视频：以前要两分多钟，现在不到一秒。上限放得很宽，只拦住退回去。
func TestMatchFlatFolder(t *testing.T) {
	t.Parallel()
	rows := make([]store.TrackRow, 20000)
	for i := range rows {
		rows[i] = store.TrackRow{ID: int64(i + 1), Path: fmt.Sprintf("华语/%05d 歌手%04d - 曲目%05d.flac", i, i/10, i), Root: "华语",
			Title: fmt.Sprintf("曲目%05d", i), Artist: fmt.Sprintf("歌手%04d", i/10), DurationMS: 220000, Tagged: true}
	}
	x := newIndex(rows)
	vs := make([]store.VideoRow, 200)
	for i := range vs {
		vs[i] = store.VideoRow{Path: fmt.Sprintf("华语/MV/对不上的视频_%04d_1080p.mp4", i)}
	}
	vs[0].Path = "华语/MV/歌手0007 - 曲目00070 1080p.mp4"
	start, m := time.Now(), newMVMatcher(x, vs)
	for i, v := range vs {
		if got := m.match(v); len(got) != 0 && i > 0 || i == 0 && !slices.Equal(got, []int{70}) {
			t.Fatal(v.Path, got)
		}
	}
	d := time.Since(start)
	t.Logf("两万首歌配两百个视频耗时 %v", d)
	if d > 20*time.Second {
		t.Fatal(d)
	}
}
