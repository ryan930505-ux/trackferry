package com.trackferry.tv

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarModeTest {
    private fun full(w: Int, h: Int, size: CarSize = CarSize.Auto) = carDensity(w, h, w, h, size)
    private fun frame(w: Int, h: Int, size: CarSize = CarSize.Auto) = full(w, h, size).let { CarFrame((w / it).dp, (h / it).dp, Density(it)) }

    @Test fun televisionsStayAsTheyWere() {
        for (tv in listOf(isTelevision(true, false, false), isTelevision(false, true, false), isTelevision(false, false, true))) {
            assertTrue(tv)
            assertFalse(carByDefault(tv, touch = true))
            assertFalse(carOffered(tv, touch = true, on = false))
        }
        val before = listOf(SettingItem.Server, SettingItem.Sound, SettingItem.HomeQuality, SettingItem.AwayQuality, SettingItem.Screen, SettingItem.Update, SettingItem.About)
        assertEquals(before, settingItems(both = true, car = false))
        assertEquals(before - SettingItem.AwayQuality, settingItems(both = false, car = false))
        for (size in listOf(32.dp, 38.dp, 58.dp)) assertEquals(size, size.forTouch(null))
        assertEquals(960.dp * .075f, gutterOf(960.dp, .075f, null))
    }

    @Test fun carsStartOnOnlyWithATouchscreen() {
        assertTrue(carByDefault(isTelevision(false, false, false), touch = true))
        assertFalse(carByDefault(false, touch = false))
        assertTrue(carOffered(television = false, touch = true, on = false))
        assertFalse(carOffered(television = false, touch = false, on = false))
        assertTrue(carOffered(television = false, touch = false, on = true))
        assertTrue(carOffered(television = true, touch = false, on = true)) // 错报成电视、手动打开过的
    }

    /** 9 寸 2K 屏报 160 dpi 时原来有 2560dp 宽，字小得看不清。 */
    @Test fun sizeFollowsThePixelsNotTheReportedDensity() {
        for ((w, h) in listOf(1024 to 600, 1280 to 720, 1920 to 1080, 2000 to 1200, 2560 to 1440, 2560 to 1600)) {
            val f = frame(w, h)
            assertTrue("$w x $h: $f", f.width in 760.dp..900.dp && f.height >= 455.dp && !f.slim && !f.tall)
        }
    }

    @Test fun longScreensKeepEnoughHeightAndGatherInTheMiddle() {
        for ((w, h) in listOf(1920 to 720, 2560 to 720, 1920 to 480)) {
            val f = frame(w, h)
            assertTrue("$w x $h: $f", f.height in 355.dp..465.dp)
            val room = f.width - gutterOf(f.width, .075f, f) * 2
            assertTrue("$w x $h: $room", room <= f.height * 3.01f && room >= 800.dp)
        }
    }

    @Test fun uprightScreensStack() {
        for ((w, h) in listOf(1080 to 1920, 1200 to 1920)) assertTrue(frame(w, h).let { it.tall && it.slim && it.width >= 600.dp })
        assertFalse(frame(1080, 1080).tall)
    }

    @Test fun onlyWindowsShortOfRoomDropSongDetailsOrSpectrum() {
        for ((w, h) in listOf(1920 to 1080, 2560 to 1440, 1920 to 720, 2560 to 720,
            1920 to 480, 1080 to 1920, 1024 to 600)) {
            val auto = frame(w, h)
            assertFalse("$w x $h: $auto", auto.narrow || auto.low)
        }
        val portrait = frame(1080, 1920, CarSize.Huge)
        assertTrue(portrait.narrow && !portrait.low)
        for (wide in listOf(frame(1920, 480, CarSize.Large), frame(2560, 720, CarSize.Huge))) {
            assertTrue(wide.low && !wide.narrow)
        }
    }

    @Test fun anySizeStillFitsThePages() {
        for ((w, h) in listOf(800 to 480, 1024 to 600, 1920 to 480, 1920 to 1080, 1080 to 1920, 2560 to 1600)) for (size in CarSize.entries) {
            val f = frame(w, h, size)
            assertTrue("$w x $h $size: $f", f.width >= 479.dp && f.height >= 319.dp)
        }
        assertTrue(full(1920, 1080, CarSize.Small) < full(1920, 1080) && full(1920, 1080) < full(1920, 1080, CarSize.Large))
    }

    /** 分屏后字和按钮差不多还是那么大，放不下才收小。 */
    @Test fun splittingTheScreenKeepsTheSize() {
        val whole = full(1920, 1080)
        assertTrue(carDensity(1920, 1080, 1280, 1080, CarSize.Auto) == whole)
        assertEquals(960 / 480f, carDensity(1920, 1080, 960, 1080, CarSize.Auto), .01f)
    }

    @Test fun aFingerOnTheBarFindsItsPlace() {
        assertEquals(0L, seekTarget(-20f, 1000, 200_000))
        assertEquals(50_000L, seekTarget(250f, 1000, 200_000))
        assertEquals(199_500L, seekTarget(1200f, 1000, 200_000))
        assertEquals(0L, seekTarget(10f, 0, 0))
    }
}
