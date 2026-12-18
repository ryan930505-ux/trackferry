package alarm

import "time"

// 每月“第 N 个 / 最后一个”目标日的集合扩展（定制层，独立于上游单周几逻辑）。
//
// monthly_nth 原本只用 nth_weekday 存一个周几（0=周日 … 6=周六）。除单个周几外，
// 用户还要按一类日子选：周末、周一至周五、法定工作日、法定休息日、整周。
// 这些集合编码从 NthSetCodeBase 开始，继续存在同一个 nth_weekday 字段里，
// 因此不需要数据库迁移，旧的 0..6 数据含义不变。
const (
	NthSetCodeBase = 10

	NthSetWeekend   = 10 // 周末：周六、周日
	NthSetWorkweek  = 11 // 周一至周五（只看星期，不看法定调休）
	NthSetAll       = 12 // 整周：每天
	NthSetCNWorkday = 13 // 法定工作日：周一至周五减去法定放假，加上周末调休补班
	NthSetCNRestday = 14 // 法定休息日：普通周末加上法定放假，调休补班不算
)

// IsNthSetCode 报告 nth_weekday 的取值是否是一个“日期集合”而不是单个周几。
func IsNthSetCode(code int) bool {
	return code >= NthSetCodeBase && code <= NthSetCNRestday
}

// nthSetDay 判断一天是否属于指定集合。
//
// ym 是该年已加载的法定日历（key 为 YYYY-MM-DD）；为 nil 表示没有这一年的数据，
// 法定集合退化为按普通周末判断，并通过 known=false 让上层提示“放假安排还没拿到”。
// note 返回命中的法定日名称（如节假日或调休安排），普通星期集合为空。
func nthSetDay(day time.Time, code int, ym map[string]holidayDay) (member bool, note string, known bool) {
	weekend := day.Weekday() == time.Saturday || day.Weekday() == time.Sunday

	switch code {
	case NthSetWeekend:
		return weekend, "", true
	case NthSetWorkweek:
		return !weekend, "", true
	case NthSetAll:
		return true, "", true
	case NthSetCNWorkday, NthSetCNRestday:
		if ym == nil {
			if code == NthSetCNWorkday {
				return !weekend, "", false
			}
			return weekend, "", false
		}

		hd, special := ym[day.Format("2006-01-02")]
		switch code {
		case NthSetCNWorkday:
			switch {
			case special && !hd.IsOff:
				return true, hd.Name, true // 周末调休补班
			case special:
				return false, "", true // 法定放假
			default:
				return !weekend, "", true
			}
		case NthSetCNRestday:
			switch {
			case special && hd.IsOff:
				return true, hd.Name, true // 法定节假日
			case special:
				return false, "", true // 调休补班的周末不是休息日
			default:
				return weekend, "", true
			}
		}
	}
	return false, "", true
}

// mondayOf 返回某天所在自然周（周一为一周起点）的周一零点。
func mondayOf(day time.Time) time.Time {
	d := time.Date(day.Year(), day.Month(), day.Day(), 0, 0, 0, 0, day.Location())
	off := (int(d.Weekday()) + 6) % 7 // time.Weekday 以周日为 0，换算成周一=0 … 周日=6
	return d.AddDate(0, 0, -off)
}

// nthSetInWeek 判断 day 是否属于 monthly_nth 集合规则指定的“第几周”。
//
// 周以周一为始：第 N 周是当月第 N 个周一所在的周一到周日，Nth=0 是最后一个周一
// 所在周。周一落在上个月的跨月周（月初几天）不算本月的第 N 周；月末跨到下月的
// 周末同理只匹配留在本月的部分。单个周几（nth_weekday 为 0..6）不走这里，仍用
// “第 N 个周几”计数，避免改变既有闹钟。
func nthSetInWeek(day time.Time, nth int) bool {
	mon := mondayOf(day)
	if mon.Year() != day.Year() || mon.Month() != day.Month() {
		return false
	}
	ordinal := nthWeekdayOf(mon, time.Monday) // mon 本身就是周一
	if nth == 0 {
		return ordinal == countWeekdayInMonth(mon, time.Monday)
	}
	return ordinal == nth
}
