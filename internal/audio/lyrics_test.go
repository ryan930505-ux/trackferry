package audio_test

import (
	"fmt"
	"os"
	"strings"
	"testing"

	"trackferry/internal/audio"
	"trackferry/internal/home"
)

func TestNormalizedLyrics(t *testing.T) {
	t.Parallel()
	data, err := os.ReadFile("../../native-core/testdata/lyrics_normalized.tsv")
	if err != nil {
		t.Fatal(err)
	}
	unescape := strings.NewReplacer("\\n", "\n", "\\r", "\r", "\\uFEFF", "\ufeff")
	for _, row := range strings.Split(strings.TrimSpace(string(data)), "\n") {
		fields := strings.Split(row, "\t")
		if len(fields) != 3 && len(fields) != 4 {
			t.Fatalf("歌词用例列数有误 %q", row)
		}
		raw := unescape.Replace(fields[0])
		normalized := audio.NormalizeLyrics(raw)
		if want := unescape.Replace(fields[1]); normalized != want {
			t.Errorf("%q 整理为 %q，期望 %q", raw, normalized, want)
		}
		if again := audio.NormalizeLyrics(normalized); again != normalized {
			t.Errorf("%q 再次整理变成 %q", normalized, again)
		}
		synced, lines := home.Lyrics(normalized)
		if audio.HasTimedLyrics(raw) != synced {
			t.Errorf("%q 时间判断不一致", raw)
		}
		var shown []string
		for _, line := range lines {
			ms := int64(-1)
			if line.T != nil {
				ms = *line.T
			}
			first, _, _ := strings.Cut(line.Text, "\n")
			shown = append(shown, fmt.Sprintf("%d:%s", ms, first))
		}
		if got := strings.Join(shown, "|"); got != fields[2] {
			t.Errorf("HA %q 显示 %q，期望 %q", raw, got, fields[2])
		}
	}
}

func TestLyricsKeepUnknownText(t *testing.T) {
	t.Parallel()
	for _, raw := range []string{
		"1. 从前 (x2) [Live] <3 12:30",
		"00:01:02,000 --> 损坏\n原文",
		"一行足够长的正文不能截掉[00:01]末尾",
		"保留文字[00:01]",
		"[1,2]正文(3,4)\n另一句(5,6)",
		"[00:78]坏时间\n[00:01.000]好时间",
	} {
		if got := audio.NormalizeLyrics(raw); got != raw {
			t.Errorf("%q 被改为 %q", raw, got)
		}
	}
	if got := audio.NormalizeLyrics("[0:2]句\n[offset: + 250 ]"); got != "[00:01.750]句" {
		t.Error(got)
	}
	if audio.HasTimedLyrics("[00:03]\n纯文本") {
		t.Error("空时间行不能代替同步歌词")
	}
}

func TestNormalizeLyricsReviewFixes(t *testing.T) {
	t.Parallel()
	cases := []struct {
		name  string
		raw   string
		want  string
		timed bool
	}{
		// 1. 双语逐字（YRC/QRC/KRC 与普通时间行各占一半）
		{
			name:  "1_双语YRC各占一半",
			raw:   "[10000,2000](10000,400,0)He(10400,400,0)llo\n[00:10.00]你好",
			want:  "[00:10.000]<00:10.000>He<00:10.400>llo\n[00:10.000]你好",
			timed: true,
		},
		{
			name:  "1_双语KRC含信息标签和JSON",
			raw:   "[ti:歌名]\n{\"t\":0,\"c\":[{\"tx\":\"作词: \"},{\"tx\":\"某人\"}]}\n[10000,1000]<0,500,0>早<500,500,0>安\n[00:10.00]Morning",
			want:  "[00:00.000]作词: 某人\n[00:10.000]<00:10.000>早<00:10.500>安\n[00:10.000]Morning",
			timed: true,
		},
		// 2. 网易 YRC JSON 信息行
		{
			name:  "2_YRC开头JSON信息行",
			raw:   "{\"t\":0,\"c\":[{\"tx\":\"作词: \"},{\"tx\":\"某人\"}]}\n[1000,800](1000,400,0)风(1400,400,0)起",
			want:  "[00:00.000]作词: 某人\n[00:01.000]<00:01.000>风<00:01.400>起",
			timed: true,
		},
		{
			name:  "2_非YRC中的JSON原样保留",
			raw:   "{\"t\":0,\"c\":[{\"tx\":\"作词: \"},{\"tx\":\"某人\"}]}\n普通歌词第一句",
			want:  "{\"t\":0,\"c\":[{\"tx\":\"作词: \"},{\"tx\":\"某人\"}]}\n普通歌词第一句",
			timed: false,
		},
		{
			name:  "2_YRC损坏JSON原样保留",
			raw:   "{\"t\":0,\"c\":损坏\n[1000,800](1000,400,0)风(1400,400,0)起\n[2000,800](2000,400,0)云(2400,400,0)涌",
			want:  "{\"t\":0,\"c\":损坏\n[00:01.000]<00:01.000>风<00:01.400>起\n[00:02.000]<00:02.000>云<00:02.400>涌",
			timed: true,
		},
		// 3. 时间前文字：仅编号或冒号结尾分唱标注
		{
			name:  "3_时间前普通文字不认时间",
			raw:   "我在 [08:30] 等你",
			want:  "我在 [08:30] 等你",
			timed: false,
		},
		// 4. 仅一行带文字时间且两行及以上无时间正文 -> 纯文本一行不丢
		{
			name:  "4_单行时间配多行无时间正文",
			raw:   "[00:00.00] 作词：某人\n第一句\n第二句",
			want:  "作词：某人\n第一句\n第二句",
			timed: false,
		},
		// 5. 无任何带文字时间行时清掉空时间行
		{
			name:  "5_清掉残留空时间行",
			raw:   "[00:00.00]\n第一句\n第二句",
			want:  "第一句\n第二句",
			timed: false,
		},
		// 6. 行内方括号时间收紧：超界或倒退去括号
		{
			name:  "6_行内方括号时间越过下句去括号",
			raw:   "[00:10.00]记得在[03:20]等你\n[00:15.00]好",
			want:  "[00:10.000]记得在03:20等你\n[00:15.000]好",
			timed: true,
		},
		{
			name:  "6_最后一句超过15秒去括号",
			raw:   "[00:10.00]记得在[00:26.00]等你",
			want:  "[00:10.000]记得在00:26.00等你",
			timed: true,
		},
		{
			name:  "6_行内方括号时间倒退去括号",
			raw:   "[00:10.00]一[00:12.00]二[00:11.00]三\n[00:15.00]四",
			want:  "[00:10.000]一00:12.00二00:11.00三\n[00:15.000]四",
			timed: true,
		},
		// 7. 行内同时间两段文字拆成两行；标准逐字不误拆
		{
			name:  "7_同时间原文译文挤在一行拆行",
			raw:   "[00:01.00]Hello [00:01.00]你好",
			want:  "[00:01.000]Hello\n[00:01.000]你好",
			timed: true,
		},
		{
			name:  "7_标准同时间标签不误拆",
			raw:   "[00:01.00][00:01.00]字",
			want:  "[00:01.000][00:01.000]字",
			timed: true,
		},
		{
			name:  "7_标准尖括号逐字不误拆",
			raw:   "[00:01.00]<00:01.00>字",
			want:  "[00:01.000]<00:01.000>字",
			timed: true,
		},
		// 8. 含 <时间> 逐字行，首个 <…> 前有文字时补 <行时间>
		{
			name:  "8_分唱标注后接逐字补行时间",
			raw:   "男：[00:01.00]<00:01.20>你<00:01.50>好",
			want:  "[00:01.000]<00:01.000>男：<00:01.200>你<00:01.500>好",
			timed: true,
		},
		{
			name:  "8_首字在尖括号前补行时间",
			raw:   "[00:01.00]首<00:01.50>字",
			want:  "[00:01.000]<00:01.000>首<00:01.500>字",
			timed: true,
		},
		// 9. 分钟只认 1-4 位，offset 限 ±60000ms
		{
			name:  "9_五位分钟不认时间",
			raw:   "[12345:00.00]超长",
			want:  "[12345:00.00]超长",
			timed: false,
		},
		{
			name:  "9_正offset限60000ms",
			raw:   "[offset:+120000]\n[02:00.00]句",
			want:  "[01:00.000]句",
			timed: true,
		},
		{
			name:  "9_负offset限60000ms",
			raw:   "[offset:-120000]\n[00:10.00]句",
			want:  "[01:10.000]句",
			timed: true,
		},
		// 反例：与现有一致
		{
			name:  "反例_正常LRC",
			raw:   "[00:01.20]第一句\n[00:05.00]第二句",
			want:  "[00:01.200]第一句\n[00:05.000]第二句",
			timed: true,
		},
		{
			name:  "反例_标准逐字",
			raw:   "[00:01.00]<00:01.00>你<00:01.40>好",
			want:  "[00:01.000]<00:01.000>你<00:01.400>好",
			timed: true,
		},
		{
			name:  "反例_重复唱",
			raw:   "[00:01.00][00:20.00]重复唱",
			want:  "[00:01.000][00:20.000]重复唱",
			timed: true,
		},
		{
			name:  "反例_分唱标注",
			raw:   "男：[00:12.00]词",
			want:  "[00:12.000]男：词",
			timed: true,
		},
		{
			name:  "反例_编号前缀",
			raw:   "1. [00:08.00]石",
			want:  "[00:08.000]石",
			timed: true,
		},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			got := audio.NormalizeLyrics(tc.raw)
			if got != tc.want {
				t.Errorf("NormalizeLyrics(%q) = %q，期望 %q", tc.raw, got, tc.want)
			}
			if again := audio.NormalizeLyrics(got); again != got {
				t.Errorf("重复整理变化：%q -> %q", got, again)
			}
			if timed := audio.HasTimedLyrics(tc.raw); timed != tc.timed {
				t.Errorf("HasTimedLyrics(%q) = %v，期望 %v", tc.raw, timed, tc.timed)
			}
		})
	}
}
