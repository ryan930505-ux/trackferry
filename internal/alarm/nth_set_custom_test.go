package alarm

import (
	"testing"
	"time"
)

func cnDay(y int, m time.Month, d int, name string, off bool) (string, holidayDay) {
	t := time.Date(y, m, d, 0, 0, 0, 0, time.Local)
	return t.Format("2006-01-02"), holidayDay{Name: name, Date: t.Format("2006-01-02"), IsOff: off}
}

// 周以周一为始。2026-12 的周一是 7/14/21/28：第 1 周周末是 12-12/13；
// 月初的 12-05/06 属于上一个周一（11-30）所在周，不算 12 月第 1 周。
func TestMonthlyNthSetFirstWeekend(t *testing.T) {
	c := NewCalendar("")
	rule := Rule{Kind: RepeatMonthlyNth, Nth: 1, NthWeekday: NthSetWeekend}

	if ok, _, _ := c.Matches(time.Date(2026, 12, 12, 8, 0, 0, 0, time.Local), rule); !ok {
		t.Fatal("12-12 周六应属于 12 月第 1 周周末")
	}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 13, 8, 0, 0, 0, time.Local), rule); !ok {
		t.Fatal("12-13 周日应属于 12 月第 1 周周末")
	}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 6, 8, 0, 0, 0, time.Local), rule); ok {
		t.Fatal("12-06 的周一锚在上月，不应算 12 月第 1 周")
	}
}

// 最后一周周末：2027-02 最后一个周一是 22 号，周末为 27/28；20/21 属于上一周。
func TestMonthlyNthSetLastWeekend(t *testing.T) {
	c := NewCalendar("")
	rule := Rule{Kind: RepeatMonthlyNth, Nth: 0, NthWeekday: NthSetWeekend}

	if ok, _, _ := c.Matches(time.Date(2027, 2, 27, 8, 0, 0, 0, time.Local), rule); !ok {
		t.Fatal("02-27 周六应属于 2 月最后一周周末")
	}
	if ok, _, _ := c.Matches(time.Date(2027, 2, 28, 8, 0, 0, 0, time.Local), rule); !ok {
		t.Fatal("02-28 周日应属于 2 月最后一周周末")
	}
	if ok, _, _ := c.Matches(time.Date(2027, 2, 21, 8, 0, 0, 0, time.Local), rule); ok {
		t.Fatal("02-21 属于倒数第二周，不应命中最后一周")
	}
}

// 最后一周的工作日/整周：2026-12 最后一个周一是 28 号，月内为 28-31。
func TestMonthlyNthSetLastWorkweekAndAll(t *testing.T) {
	c := NewCalendar("")

	work := Rule{Kind: RepeatMonthlyNth, Nth: 0, NthWeekday: NthSetWorkweek}
	for _, d := range []int{28, 29, 30, 31} {
		if ok, _, _ := c.Matches(time.Date(2026, 12, d, 8, 0, 0, 0, time.Local), work); !ok {
			t.Fatalf("12-%d 应属于最后一周周一至周五", d)
		}
	}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 25, 8, 0, 0, 0, time.Local), work); ok {
		t.Fatal("12-25 属于上一周，不应命中最后一周工作日")
	}

	all := Rule{Kind: RepeatMonthlyNth, Nth: 0, NthWeekday: NthSetAll}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 30, 8, 0, 0, 0, time.Local), all); !ok {
		t.Fatal("整周类型下 12-30 应命中最后一周")
	}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 27, 8, 0, 0, 0, time.Local), all); ok {
		t.Fatal("12-27 属于上一周，不应命中最后一周整周")
	}
}

// 用户截图场景：2027-01 第 4 周（也是最后一周）为 25-31。
// “第 4 个 + 整周”应是这一周每天，而不是每月 4 号。
func TestMonthlyNthSetFourthWeekAll(t *testing.T) {
	c := NewCalendar("")

	all4 := Rule{Kind: RepeatMonthlyNth, Nth: 4, NthWeekday: NthSetAll}
	if ok, _, _ := c.Matches(time.Date(2027, 1, 25, 10, 0, 0, 0, time.Local), all4); !ok {
		t.Fatal("01-25 周一应属于 1 月第 4 周")
	}
	if ok, _, _ := c.Matches(time.Date(2027, 1, 31, 10, 0, 0, 0, time.Local), all4); !ok {
		t.Fatal("01-31 周日应属于 1 月第 4 周整周")
	}
	if ok, _, _ := c.Matches(time.Date(2027, 1, 24, 10, 0, 0, 0, time.Local), all4); ok {
		t.Fatal("01-24 属于第 3 周，不应命中第 4 周")
	}
	if ok, _, _ := c.Matches(time.Date(2027, 1, 4, 10, 0, 0, 0, time.Local), all4); ok {
		t.Fatal("01-04 是第 1 周，不应命中第 4 周（旧实现会误成每月 4 号）")
	}

	work4 := Rule{Kind: RepeatMonthlyNth, Nth: 4, NthWeekday: NthSetWorkweek}
	if ok, _, _ := c.Matches(time.Date(2027, 1, 29, 10, 0, 0, 0, time.Local), work4); !ok {
		t.Fatal("01-29 周五应属于第 4 周工作日")
	}
	if ok, _, _ := c.Matches(time.Date(2027, 1, 30, 10, 0, 0, 0, time.Local), work4); ok {
		t.Fatal("01-30 周六不属于周一至周五")
	}
}

// 法定集合：周末调休补班算工作日，工作日被放假算休息日；周过滤同样生效。
func TestMonthlyNthSetLegalCalendar(t *testing.T) {
	keyMakeup, makeup := cnDay(2026, 12, 12, "调休补班", false) // 周六补班（第 1 周）
	keyOff, off := cnDay(2026, 12, 30, "元旦放假", true)        // 周三放假（最后一周）
	c := &Calendar{years: map[int]map[string]holidayDay{
		2026: {keyMakeup: makeup, keyOff: off},
	}}

	member, note, known := nthSetDay(time.Date(2026, 12, 12, 8, 0, 0, 0, time.Local), NthSetCNWorkday, c.years[2026])
	if !member || !known || note != "调休补班" {
		t.Fatalf("补班周六应属于法定工作日: member=%v known=%v note=%q", member, known, note)
	}

	// 第 1 周的补班周六应被“第 1 周法定工作日”命中。
	makeupFirst := Rule{Kind: RepeatMonthlyNth, Nth: 1, NthWeekday: NthSetCNWorkday}
	if ok, gotNote, _ := c.Matches(time.Date(2026, 12, 12, 8, 0, 0, 0, time.Local), makeupFirst); !ok {
		t.Fatalf("12-12 补班且在第 1 周，应命中, note=%q", gotNote)
	}

	restLast := Rule{Kind: RepeatMonthlyNth, Nth: 0, NthWeekday: NthSetCNRestday}
	if ok, gotNote, _ := c.Matches(time.Date(2026, 12, 30, 8, 0, 0, 0, time.Local), restLast); !ok {
		t.Fatalf("12-30 放假且在最后一周，应命中, note=%q", gotNote)
	}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 31, 8, 0, 0, 0, time.Local), restLast); ok {
		t.Fatal("12-31 是普通工作日，不属于法定休息日")
	}

	workLast := Rule{Kind: RepeatMonthlyNth, Nth: 0, NthWeekday: NthSetCNWorkday}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 31, 8, 0, 0, 0, time.Local), workLast); !ok {
		t.Fatal("12-31 是最后一周的法定工作日，应命中")
	}
}

// 没有当年法定数据时，法定集合按普通周末兜底，并通过 known=false 提示。
func TestMonthlyNthSetLegalUnknownYear(t *testing.T) {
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

// 单个周几（0..6）仍走旧的“第 N 个周几”逻辑，不受集合周模型影响。
func TestMonthlyNthSingleWeekdayUnchanged(t *testing.T) {
	c := NewCalendar("")
	lastSunday := Rule{Kind: RepeatMonthlyNth, Nth: 0, NthWeekday: 0}
	if ok, _, _ := c.Matches(time.Date(2026, 12, 27, 8, 0, 0, 0, time.Local), lastSunday); !ok {
		t.Fatal("12-27 应是最后一个周日（旧编码 0）")
	}

	fourthThursday := Rule{Kind: RepeatMonthlyNth, Nth: 4, NthWeekday: 4} // 周四
	if ok, _, _ := c.Matches(time.Date(2027, 1, 28, 10, 0, 0, 0, time.Local), fourthThursday); !ok {
		t.Fatal("2027-01-28 应是 1 月第 4 个周四")
	}
}
