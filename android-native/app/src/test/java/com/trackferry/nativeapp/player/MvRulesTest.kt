package com.trackferry.nativeapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 与 web/tests/mv.test.ts 的规则部分一一对应。 */
class MvRulesTest {
    private class Device(private val pictures: Set<String>, private val sounds: Set<String>, private val edge: Int = 4096) : MvAbility {
        override fun picture(codec: String, width: Int, height: Int) = when {
            codec !in pictures -> MvCan.NO
            maxOf(width, height) > edge -> MvCan.OVER
            else -> MvCan.YES
        }
        override fun sound(codec: String) = codec in sounds
    }

    private val plain = Device(setOf("h264", "vp9"), setOf("aac", "mp3", "opus"))
    private val rich = Device(setOf("h264", "vp9", "hevc"), setOf("aac", "mp3", "opus", "ac3"))
    private val base = MvItem(1, "x", "mp4", "h264", "aac", 1920, 1080, 1000)

    @Test
    fun pictureAndSoundMustBothBeKnown() {
        assertEquals(MvFit.YES, MvRules.verdict(base, plain).fit)
        assertEquals(MvFit.NO, MvRules.verdict(base.copy(video = "hevc"), plain).fit)
        assertEquals(MvFit.YES, MvRules.verdict(base.copy(video = "hevc"), rich).fit)
        assertEquals("没有声音的视频照样能放", MvFit.YES, MvRules.verdict(base.copy(audio = ""), plain).fit)
    }

    @Test
    fun silentPlaybackIsRefusedBeforeItStarts() {
        assertEquals(MvVerdict(MvFit.NO, MvPart.SOUND, "AC3"), MvRules.verdict(base.copy(audio = "ac3"), plain))
        assertTrue(Regex("声音.*AC3").containsMatchIn(MvRules.whyNot(base.copy(audio = "ac3"), plain)))
        assertTrue(Regex("画面.*HEVC").containsMatchIn(MvRules.whyNot(base.copy(video = "hevc"), plain)))
        assertTrue("WMV" in MvRules.whyNot(base.copy(container = "wmv", video = "", audio = ""), plain))
    }

    @Test
    fun unreadFormatsAreTried() {
        assertEquals(MvFit.TRY, MvRules.verdict(base.copy(video = "", audio = ""), plain).fit)
        assertEquals(MvFit.TRY, MvRules.verdict(base.copy(audio = "没见过"), plain).fit)
        assertEquals("尺寸超出声明的能力，也先试", MvFit.TRY, MvRules.verdict(base.copy(width = 7680, height = 4320), plain).fit)
    }

    @Test
    fun playableFirstThenSharpestThenServerOrder() {
        val uhd = base.copy(id = 1, video = "hevc", width = 3840, height = 2160)
        val low = base.copy(id = 2, width = 640, height = 360)
        val hd = base.copy(id = 3)
        val hd2 = base.copy(id = 4)
        assertEquals(3L, MvRules.choose(listOf(uhd, low, hd, hd2), plain)?.id)
        assertEquals(1L, MvRules.choose(listOf(uhd, low, hd), rich)?.id)
        assertNull(MvRules.choose(listOf(uhd), plain))
        assertNull(MvRules.choose(emptyList(), plain))
    }

    @Test
    fun sharpnessUsesCommonNames() {
        val sizes = listOf(3840 to 2160, 1920 to 800, 1080 to 1920, 1280 to 720, 640 to 360, 0 to 0)
        assertEquals(listOf("4K", "1080p", "1080p", "720p", "360p", ""), sizes.map { (w, h) -> MvRules.sharpness(w, h) })
    }
}
