package alarm

import (
	"testing"
	"time"
)

func cnDay(y int, m time.Month, d int, name string, off bool) (string, holidayDay) {
	t := time.Date(y, m, d, 0, 0, 0, 0, time.Local)
	return t.Format("2006-01-02"), holidayDay{Name: name, Date: t.Format("2006-01-02"), IsOff: off}
}

// 每月最后一个周末日：2026-12 的周末为 5/6、12/13、19/20、26/27，最后是 27 日（周日）。
func TestMonthlyNthSetLastWeekend(t *testing.T) {
	c := NewCalendar("")
	rule := Rule{Kind: RepeatMonthlyNth, Nth: 0, NthWeekday: NthSetWeekend}

	if ok, _, _ := c.Matches(time.Date(2026, 12, 27, 8, 0, 0, 0, time.Local), rule); !ok {
		t.Fatal("12-27 应是当月最后一个周末日")
	}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 26, 8, 0, 0, 0, time.Local), rule); ok {
		t.Fatal("12-26 是倒数第二个周末日，不应命中“最后一个”")
	}
}

// 第 N 个集合日按日期排序：第一个周末日是 12-05（周六）。
func TestMonthlyNthSetFirstWeekend(t *testing.T) {
	c := NewCalendar("")
	rule := Rule{Kind: RepeatMonthlyNth, Nth: 1, NthWeekday: NthSetWeekend}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 5, 8, 0, 0, 0, time.Local), rule); !ok {
		t.Fatal("12-05 应是第一个周末日")
	}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 6, 8, 0, 0, 0, time.Local), rule); ok {
		t.Fatal("12-06 是第二个周末日，不应命中“第一个”")
	}
}

// 周一至周五集合的最后一个是 12-31（周四）；整周集合的最后一个就是月末。
func TestMonthlyNthSetWorkweekAndAll(t *testing.T) {
	c := NewCalendar("")

	work := Rule{Kind: RepeatMonthlyNth, Nth: 0, NthWeekday: NthSetWorkweek}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 31, 8, 0, 0, 0, time.Local), work); !ok {
		t.Fatal("12-31 周四应是最后一个周一至周五日")
	}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 30, 8, 0, 0, 0, time.Local), work); ok {
		t.Fatal("12-30 不是最后一个工作日，不应命中")
	}

	all := Rule{Kind: RepeatMonthlyNth, Nth: 0, NthWeekday: NthSetAll}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 31, 8, 0, 0, 0, time.Local), all); !ok {
		t.Fatal("整周集合的最后一天应是月末 12-31")
	}
}

// 法定集合：周末调休补班算工作日，工作日被放假算休息日；“最后一个法定休息日”
// 在月末工作日被放假时可以早于月末。
func TestMonthlyNthSetLegalCalendar(t *testing.T) {
	keyMakeup, makeup := cnDay(2026, 12, 12, "调休补班", false) // 周六补班
	keyOff, off := cnDay(2026, 12, 30, "元旦放假", true)        // 周三放假
	c := &Calendar{years: map[int]map[string]holidayDay{
		2026: {keyMakeup: makeup, keyOff: off},
	}}

	member, _, _, note, known := c.nthSetPosition(time.Date(2026, 12, 12, 8, 0, 0, 0, time.Local), NthSetCNWorkday)
	if !member || !known || note != "调休补班" {
		t.Fatalf("补班周六应属于法定工作日: member=%v known=%v note=%q", member, known, note)
	}
	if m, _, _, _, _ := c.nthSetPosition(time.Date(2026, 12, 5, 8, 0, 0, 0, time.Local), NthSetCNWorkday); m {
		t.Fatal("普通周六不应属于法定工作日")
	}

	restLast := Rule{Kind: RepeatMonthlyNth, Nth: 0, NthWeekday: NthSetCNRestday}
	if ok, gotNote, _ := c.Matches(time.Date(2026, 12, 30, 8, 0, 0, 0, time.Local), restLast); !ok {
		t.Fatalf("12-30 放假且是月末前最后一个休息日，应命中, note=%q", gotNote)
	}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 31, 8, 0, 0, 0, time.Local), restLast); ok {
		t.Fatal("12-31 是普通工作日，不应命中最后一个法定休息日")
	}

	workLast := Rule{Kind: RepeatMonthlyNth, Nth: 0, NthWeekday: NthSetCNWorkday}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 31, 8, 0, 0, 0, time.Local), workLast); !ok {
		t.Fatal("12-31 仍是法定工作日，应是最后一个法定工作日")
	}
}

// 没有当年法定数据时，法定集合按普通周末兜底，并通过 known=false 提示。
func TestMonthlyNthSetLegalUnknownYear(t *testing.T) {
	// 没有当年法定数据（ym=nil）时，法定集合退化为普通周一至周五/周末，并标记 known=false。
	mon := time.Date(2030, 1, 7, 8, 0, 0, 0, time.Local) // 周一
	member, _, known := nthSetDay(mon, NthSetCNWorkday, nil)
	if !member || known {
		t.Fatalf("缺数据时周一应按工作日兜底且 known=false, member=%v known=%v", member, known)
	}

	sat := time.Date(2030, 1, 5, 8, 0, 0, 0, time.Local) // 周六
	member, _, known = nthSetDay(sat, NthSetCNWorkday, nil)
	if member || known {
		t.Fatalf("缺数据时周六不应算工作日且 known=false, member=%v known=%v", member, known)
	}
}

// 单个周几（0..6）仍走旧的“第 N 个周几”逻辑，不受集合扩展影响。
func TestMonthlyNthSingleWeekdayUnchanged(t *testing.T) {
	c := NewCalendar("")
	lastSunday := Rule{Kind: RepeatMonthlyNth, Nth: 0, NthWeekday: 0}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 27, 8, 0, 0, 0, time.Local), lastSunday); !ok {
		t.Fatal("12-27 应是最后一个周日（旧编码 0）")
	}
}
