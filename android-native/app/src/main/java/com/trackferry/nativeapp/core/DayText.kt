package com.trackferry.nativeapp.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToLong

/** 全应用的日期写法都走这里，规则同网页 `copy.ts` 的 `day`：今天、昨天，再早写“12月19日周六”。 */
fun dayText(ms: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
    fun dateOf(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val date = dateOf(ms)
    return when (ChronoUnit.DAYS.between(date, dateOf(now))) {
        0L -> "今天"
        1L -> "昨天"
        else -> "${date.monthValue}月${date.dayOfMonth}日周${"一二三四五六日"[date.dayOfWeek.value - 1]}"
    }
}

/** “HH:mm”。 */
fun clockText(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(ms).atZone(zone).run { "%02d:%02d".format(java.util.Locale.US, hour, minute) }

/** 多久以前；满一天改写日期，[days] 为假时一直写小时（榜单每天更新，不写日期）。同网页两处 `ago`。 */
fun agoText(
    ms: Long,
    days: Boolean = true,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    if (ms <= 0L) return ""
    val minutes = ((now - ms) / 60_000.0).roundToLong()
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "$minutes 分钟前"
        days && minutes >= 24 * 60 -> dayText(ms, now, zone)
        else -> "${(minutes / 60.0).roundToLong()} 小时前"
    }
}
