// Package sessiontest 拿 native-core/testdata/sessions.json 里的共用用例去跑一份播放列表实现，
// 只给测试用。旧实现和用例不同的，要恰好是 known 里写的那些，多了少了都算失败。
package sessiontest

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"runtime"
	"slices"
	"strings"
	"testing"
)

type Start struct{ Songs, At, Mode string }

type Step struct {
	Op, On, Songs, Song, Behind, Mode string
	Ended                             bool
	PositionMS                        int64 `json:"position_ms"`
	Round, Count, From, Limit         int
	Before, After                     int
	Want                              Want
}

type Want struct {
	Do, Heard, Songs  string
	NotAt             string `json:"not_at"`
	At, Order, Window *string
	Round             *int
	First, Same       bool
}

type testCase struct {
	Name  string
	Core  bool
	Start Start
	Want  Want
	Steps []Step
	Known map[string]string
}

// Got 是一步之后的样子。
type Got struct {
	Do     string // play、restart、stop、keep、refused；旧实现没有的操作是 unsupported
	At     string
	Order  []string
	Round  int
	Window string
	Same   bool
}

// Player 是被检查的一份实现。
type Player interface {
	Start(Start) Got
	Do(Step) Got
}

// Core 跑全部用例，一处不同都不行。
func Core(t *testing.T, open func(*testing.T) Player) { run(t, "", open) }

// Known 跑旧实现有的那些操作，差异要恰好是用例里给 who 写的。
func Known(t *testing.T, who string, open func(*testing.T) Player) { run(t, who, open) }

func run(t *testing.T, who string, open func(*testing.T) Player) {
	_, here, _, _ := runtime.Caller(0)
	raw, err := os.ReadFile(filepath.Join(filepath.Dir(here), "../../../native-core/testdata/sessions.json"))
	if err != nil {
		t.Fatal(err)
	}
	var file struct{ Cases []testCase }
	if err := json.Unmarshal(raw, &file); err != nil || len(file.Cases) == 0 {
		t.Fatal("用例读不出来", err)
	}
	for _, c := range file.Cases {
		if who != "" && c.Core {
			continue
		}
		t.Run(c.Name, func(t *testing.T) {
			diff := c.play(open(t))
			known := c.Known[who]
			switch {
			case diff != "" && known == "":
				t.Fatal(diff)
			case diff == "" && known != "":
				t.Fatalf("和用例已经一致，known 里的 %s 该删了：%s", who, known)
			case diff != "":
				t.Logf("已知差异：%s（%s）", known, diff)
			}
		})
	}
}

// play 放一遍，返回第一处不同。
func (c testCase) play(p Player) string {
	got := p.Start(c.Start)
	if d := c.Want.diff(got, nil); d != "" {
		return "开始：" + d
	}
	for i, s := range c.Steps {
		var heard []string
		was := got
		if s.Op == "hear" {
			heard = []string{got.At}
			for range s.Count {
				got = p.Do(Step{Op: "next", On: s.On, Ended: true})
				heard = append(heard, got.At)
			}
		} else {
			got = p.Do(s)
		}
		if (s.Op == "play_next" || s.Op == "append") && got.Do == "keep" && slices.Equal(got.Order, was.Order) {
			got.Do = "refused" // 旧实现没有提示，什么都没变就算
		}
		if got.Do == "unsupported" {
			return "没有这个操作：" + s.Op
		}
		if d := s.Want.diff(got, heard); d != "" {
			return fmt.Sprintf("第 %d 步 %s：%s", i+1, s.Op, d)
		}
	}
	return ""
}

func (w Want) diff(g Got, heard []string) string {
	order := strings.Join(g.Order, " ")
	sorted := func(s []string) string { return strings.Join(slices.Sorted(slices.Values(s)), " ") }
	switch {
	case w.Do != "" && w.Do != g.Do:
		return fmt.Sprintf("要 %s，得到 %s，当前 %q", w.Do, g.Do, g.At)
	case w.At != nil && *w.At != g.At:
		return fmt.Sprintf("当前要 %q，得到 %q", *w.At, g.At)
	case w.NotAt != "" && w.NotAt == g.At:
		return fmt.Sprintf("当前不该是 %q", g.At)
	case w.First && g.At != g.Order[0]:
		return fmt.Sprintf("当前 %q 该排第一，顺序是 %q", g.At, order)
	case w.Order != nil && *w.Order != order:
		return fmt.Sprintf("顺序要 %q，得到 %q", *w.Order, order)
	case w.Songs != "" && sorted(strings.Fields(w.Songs)) != sorted(g.Order):
		return fmt.Sprintf("歌要 %q，得到 %q", w.Songs, order)
	case w.Heard != "" && sorted(strings.Fields(w.Heard)) != sorted(heard):
		return fmt.Sprintf("要听到 %q，得到 %q", w.Heard, strings.Join(heard, " "))
	case w.Window != nil && *w.Window != g.Window:
		return fmt.Sprintf("窗口要 %q，得到 %q", *w.Window, g.Window)
	case w.Round != nil && *w.Round != g.Round:
		return fmt.Sprintf("轮次要 %d，得到 %d", *w.Round, g.Round)
	case w.Same && !g.Same:
		return "副本和原来的不同"
	}
	return ""
}
