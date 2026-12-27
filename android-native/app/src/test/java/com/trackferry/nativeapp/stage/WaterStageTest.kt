package com.trackferry.nativeapp.stage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaterStageTest {
    @Test
    fun waterIsThereWithoutASong() {
        // 没放歌时照主题形象上色，透明的四周垫网页那层底色：上面偏蓝，下面偏暖，不能整片偏绿
        val calm = WaterField.of(IntArray(32 * 32), 32, cutout = true)
        val (topR, _, topB) = calm.at(0.5f, 0.05f).toList()
        val (lowR, _, lowB) = calm.at(0.5f, 0.95f).toList()
        assertTrue(topB > topR * 1.5f)
        assertTrue(lowR > lowB)
    }

    @Test
    fun waterlineFollowsTheRaftAtHomeAndSinksElsewhere() {
        assertEquals(303f, waterlineAt(915f, 303f, 0f), 0.01f)
        assertEquals(915f * 0.86f, waterlineAt(915f, 303f, 1f), 0.01f)
        assertEquals(915f * 0.86f, waterlineAt(915f, null, 1f), 0.01f)
    }

    @Test
    fun stillWaterWithoutSongHasVisibleSkyAndWaterInDarkAndLight() {
        // 没放歌时的简化水面（省电档 / API<33）不能退化成纯黑，深色与浅色都要有明显的水天层次
        val calm = WaterField.of(IntArray(32 * 32), 32, cutout = true)
        val night = StillWater(calm, floatArrayOf(0.012f, 0.016f, 0.021f), skyMix = 0.74f, dark = true)
        val nightSky = night.sky(0.35f, 0.45f)
        val nightWater = night.water(0.4f, 0.45f)
        assertTrue(nightSky.blue > 0.15f && nightSky.green > 0.10f)
        assertTrue(nightWater.blue > 0.10f && nightWater.red + nightWater.green + nightWater.blue > 0.25f)

        val mist = StillWater(calm, floatArrayOf(0.937f, 0.957f, 0.953f), skyMix = 0.24f, dark = false)
        val mistSky = mist.sky(0.2f, 0.45f)
        val mistWater = mist.water(0.5f, 0.45f)
        assertTrue(mistSky.red > 0.75f && mistSky.blue > 0.80f)
        assertTrue(mistWater.red > 0.70f && mistWater.blue > 0.75f)
    }
}
