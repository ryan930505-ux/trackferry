package com.trackferry.nativeapp.player

import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun autoCropFollowsWebRule() {
        // 16:9 视频在 20:9 (915x412) 手机横屏：裁掉约 20% <= 25%，默认铺满
        assertTrue(MvRules.autoCropMV(16f / 9f, 915f / 412f))
        assertTrue(MvRules.autoCropMV(16f / 9f, 16f / 9f))
        // 4:3、竖拍、裁掉超过四分之一、竖屏视口或非法比例：默认完整画面
        assertFalse(MvRules.autoCropMV(4f / 3f, 915f / 412f))
        assertFalse(MvRules.autoCropMV(9f / 16f, 915f / 412f))
        assertFalse(MvRules.autoCropMV(16f / 9f, 2.5f))
        assertFalse(MvRules.autoCropMV(2.5f, 16f / 9f))
        assertFalse(MvRules.autoCropMV(16f / 9f, 412f / 915f))
        assertFalse(MvRules.autoCropMV(Float.NaN, 2f))
    }

    @Test
    fun manageEntryRespectsRoleServerModeAndTrack() {
        val libTrack = FakeMvHost.track(id = "7", source = "library")
        val onlineTrack = FakeMvHost.track(id = "7", source = "netease")
        val onlineIdTrack = FakeMvHost.track(id = "online:netease:123", source = "library")

        // 管理员 + 支持管理的新服务端 + 非纯听 + 非沙盒 + 曲库歌
        assertTrue(MvManagePolicy.canManageTrack(libTrack, canSettings = true, listeningMode = false, sandboxMode = false, adminSupported = true))
        assertTrue(MvManagePolicy.showTrackMenuManage(libTrack, hasMv = false, anyVideo = true, canSettings = true, listeningMode = false, sandboxMode = false, adminSupported = true))
        assertFalse("没扫到视频且这首歌没 MV 时不显示指定入口", MvManagePolicy.showTrackMenuManage(libTrack, hasMv = false, anyVideo = false, canSettings = true, listeningMode = false, sandboxMode = false, adminSupported = true))

        // 旧服务端、普通成员、纯听模式、沙盒模式、在线歌：均不显示管理入口
        assertFalse(MvManagePolicy.canManageTrack(libTrack, canSettings = true, listeningMode = false, sandboxMode = false, adminSupported = false))
        assertFalse(MvManagePolicy.canManageTrack(libTrack, canSettings = false, listeningMode = false, sandboxMode = false, adminSupported = true))
        assertFalse(MvManagePolicy.canManageTrack(libTrack, canSettings = true, listeningMode = true, sandboxMode = false, adminSupported = true))
        assertFalse(MvManagePolicy.canManageTrack(libTrack, canSettings = true, listeningMode = false, sandboxMode = true, adminSupported = true))
        assertFalse(MvManagePolicy.canManageTrack(onlineTrack, canSettings = true, listeningMode = false, sandboxMode = false, adminSupported = true))
        assertFalse(MvManagePolicy.canManageTrack(onlineIdTrack, canSettings = true, listeningMode = false, sandboxMode = false, adminSupported = true))

        // 多视频时普通成员/旧服务端/纯听模式仍可换着看；单视频时只有可管理才显示
        assertTrue(MvManagePolicy.showPlayerSwap(itemCount = 2, canManageCurrentTrack = false))
        assertFalse(MvManagePolicy.showPlayerSwap(itemCount = 1, canManageCurrentTrack = false))
        assertTrue(MvManagePolicy.showPlayerSwap(itemCount = 1, canManageCurrentTrack = true))
    }

    @Test
    fun pipPolicyDismissesWhenMvEndsAndShowsFailureHint() {
        assertTrue(MvPipPolicy.shouldDismissPictureInPicture(inPictureInPicture = true, hasActiveMv = false))
        assertFalse(MvPipPolicy.shouldDismissPictureInPicture(inPictureInPicture = true, hasActiveMv = true))
        assertFalse(MvPipPolicy.shouldDismissPictureInPicture(inPictureInPicture = false, hasActiveMv = false))

        assertTrue(MvPipPolicy.showFailureHint(inPictureInPicture = true, phase = MvPhase.FAILED))
        assertTrue(MvPipPolicy.showFailureHint(inPictureInPicture = true, phase = MvPhase.BLOCKED))
        assertTrue(MvPipPolicy.showFailureHint(inPictureInPicture = true, phase = MvPhase.HUSHING))
        assertTrue(MvPipPolicy.showFailureHint(inPictureInPicture = true, phase = MvPhase.HELD))
        assertTrue(MvPipPolicy.showFailureHint(inPictureInPicture = true, phase = MvPhase.ASKING))
        assertFalse(MvPipPolicy.showFailureHint(inPictureInPicture = true, phase = MvPhase.ON))
        assertFalse(MvPipPolicy.showFailureHint(inPictureInPicture = false, phase = MvPhase.FAILED))
        assertFalse(MvPipPolicy.showFailureHint(inPictureInPicture = false, phase = MvPhase.HELD))
        assertEquals("放不了，点开看看", MvPipPolicy.hintText(MvPhase.FAILED))
        assertEquals("等客厅音箱停下，点开看看", MvPipPolicy.hintText(MvPhase.HUSHING, "客厅音箱"))
        assertEquals("客厅音箱没停下，点开看看", MvPipPolicy.hintText(MvPhase.HELD, "客厅音箱"))
        assertEquals("音箱没停下，点开看看", MvPipPolicy.hintText(MvPhase.HELD))
        assertEquals("用流量看 MV？点开看看", MvPipPolicy.hintText(MvPhase.ASKING))
    }

    @Test
    fun orientationPolicyLocksPortraitOnPhoneExitWithoutAffectingTabletOrNaturalRotation() {
        val orig = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        // 手机（最短边 < 600dp）点过横屏再退出：先固定竖屏，离开 MV 恢复进入前方向
        assertTrue(MvOrientationPolicy.shouldLockPortraitAfterExit(wasLockedWide = true, tallVideo = false, widthDp = 915f, heightDp = 412f))
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            MvOrientationPolicy.targetOrientation(orig, lockedWide = false, forcedPortrait = true, tallVideo = false, leaving = false),
        )
        assertEquals(
            orig,
            MvOrientationPolicy.targetOrientation(orig, lockedWide = false, forcedPortrait = true, tallVideo = false, leaving = true),
        )
        // 手机没点过横屏（仅自然旋转）或竖拍全屏退出：不固定竖屏
        assertFalse(MvOrientationPolicy.shouldLockPortraitAfterExit(wasLockedWide = false, tallVideo = false, widthDp = 915f, heightDp = 412f))
        assertFalse(MvOrientationPolicy.shouldLockPortraitAfterExit(wasLockedWide = true, tallVideo = true, widthDp = 412f, heightDp = 915f))
        assertEquals(
            orig,
            MvOrientationPolicy.targetOrientation(orig, lockedWide = false, forcedPortrait = false, tallVideo = false, leaving = false),
        )
        // 平板（最短边 >= 600dp）维持原状
        assertFalse(MvOrientationPolicy.shouldLockPortraitAfterExit(wasLockedWide = true, tallVideo = false, widthDp = 1280f, heightDp = 800f))
    }
}
