package com.trackferry.nativeapp.core

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class DayTextTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0) =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun daysFollowTheCalendarNotTwentyFourHours() {
        val now = at(2026, 1, 1, 0, 30)
        assertEquals("今天", dayText(at(2026, 1, 1, 0, 1), now, zone))
        assertEquals("昨天", dayText(at(2025, 12, 31, 23, 59), now, zone))
        assertEquals("12月30日周二", dayText(at(2025, 12, 30, 23, 59), now, zone))
    }

    @Test
    fun agoSwitchesToTheDayOnlyWhereAsked() {
        val now = at(2026, 12, 21, 12)
        assertEquals("刚刚", agoText(now, now = now, zone = zone))
        assertEquals("5 分钟前", agoText(at(2026, 12, 21, 11, 55), now = now, zone = zone))
        assertEquals("昨天", agoText(at(2026, 12, 20, 11), now = now, zone = zone))
        assertEquals("25 小时前", agoText(at(2026, 12, 20, 11), days = false, now = now, zone = zone))
        assertEquals("", agoText(0, now = now, zone = zone))
    }
}
