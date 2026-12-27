package com.trackferry.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MotionHostTest {
    private fun View.capture() = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }

    @Test fun attachedCompositionReadsActualDisplayOnFirstLaunch() {
        val host = StageHost()
        val display = host.activity.window.decorView.display
        val before = display.refreshRate
        try {
            shadowOf(display).setRefreshRate(30f)
            var attached = false
            host.show { attached = LocalView.current.display?.refreshRate == 30f }
            host.advance()
            assertTrue(attached)
            assertEquals(30f, host.motion.hz, .1f)
        } finally {
            shadowOf(display).setRefreshRate(before)
            host.close()
        }
    }

    @Test fun unattachedViewUsesDefaultDisplay() {
        val host = StageHost()
        val display = host.activity.getSystemService(android.hardware.display.DisplayManager::class.java)
            .getDisplay(android.view.Display.DEFAULT_DISPLAY)
        val before = display.refreshRate
        try {
            shadowOf(display).setRefreshRate(25f)
            val view = View(host.activity)
            assertEquals(null, view.display)
            assertEquals(25f, view.motionRefresh(), .1f)
        } finally {
            shadowOf(display).setRefreshRate(before)
            host.close()
        }
    }

    @Test fun visibleSplitScreenKeepsTimeButStoppedPageSleeps() {
        val host = StageHost()
        var ticks = 0
        host.show { MotionTick(true, media = true) { ticks++ } }
        try {
            host.advance()
            host.controller.pause()
            host.advance(3)
            val visible = ticks
            host.advance()
            assertTrue(ticks > visible)
            host.controller.stop()
            host.advance(3)
            val stopped = ticks
            host.advance()
            assertEquals(stopped, ticks)
            host.controller.restart().start().resume()
            host.advance()
            assertTrue(ticks > stopped)
        } finally { host.close() }
    }

    @Test fun dialogsExcludeSlowFramesWithoutStoppingThePage() {
        val host = StageHost()
        val open = mutableStateOf(false)
        var ticks = 0
        host.show {
            MotionTick(true, sample = true) { ticks++ }
            if (open.value) GlassScrim({}) {}
        }
        try {
            host.advance()
            open.value = true
            host.advance(4)
            val before = ticks
            host.advance(320)
            assertTrue(ticks > before)
            assertEquals(MotionTier.Full, host.motion.tier)
            open.value = false
            host.advance(320)
            assertEquals(MotionTier.Reduced, host.motion.tier)
        } finally { host.close() }
    }

    @Test fun onlyTheVisibleSeekBarMovesDuringVideo() {
        val host = StageHost()
        val mv = MvHost(host.activity, host.activity.lifecycleScope, MvTest.Deck(1)) { null }
        val buffering = mutableStateOf(true)
        var behind = 0
        lateinit var view: View
        host.show {
            view = LocalView.current
            CompositionLocalProvider(LocalMvHost provides mv) {
                MotionTick(true) { behind++ }
                if (mv.show != null) {
                    FishSeekBar(remember { mutableLongStateOf(15_000) }, 60_000, false, Modifier.requiredSize(700.dp, 64.dp),
                        { 15_000 }, {}, playing = !buffering.value, buffering = buffering.value, video = true)
                }
            }
        }
        try {
            host.advance()
            mv.open(MvSong(1, "lake", "test"))
            host.advance(16)
            val before = behind
            val frame = view.capture()
            host.advance(8)
            assertEquals(before, behind)
            assertTrue(!frame.sameAs(view.capture()))
            // 进度不变、流光已停，画面只剩小鱼在第十秒末眨眼。
            buffering.value = false
            host.advance(4)
            val still = view.capture()
            host.advance(238)
            assertTrue(!still.sameAs(view.capture()))
            assertEquals(before, behind)
            mv.show!!.close()
            host.advance()
            assertTrue(behind > before)
        } finally { mv.show?.close(); host.close() }
    }

    @Test fun simpleBubbleFadesAtBothEnds() = bubbles(true)
    @Test fun bubblesFinishAfterPauseAndResumeOnPlay() = bubbles(false)

    private fun bubbles(simple: Boolean) {
        val host = StageHost(if (simple) 0f else 1f)
        val playing = mutableStateOf(true)
        lateinit var view: View
        host.show {
            view = LocalView.current
            CommentBubbles(listOf(TvComment(1, "Ferry", "Lake", 5, 0)), Modifier.requiredSize(400.dp), playing.value)
        }
        try {
            host.advance(10)
            val early = view.capture()
            host.advance(26)
            val bright = view.capture()
            if (simple) assertTrue(!early.sameAs(bright))
            playing.value = false
            host.advance(200)
            assertTrue(!bright.sameAs(view.capture()))
            host.advance(80)
            assertTrue("Lake" !in CarPageKit.texts(host))
            playing.value = true
            host.advance(16)
            assertTrue("Lake" in CarPageKit.texts(host))
        } finally { host.close() }
    }

    @Test fun simpleTrackBarsKeepTime() = indicator(true)
    @Test fun simpleBassFollowsSignal() = indicator(false)

    private fun indicator(bars: Boolean) {
        val host = StageHost(0f)
        lateinit var view: View
        host.show {
            view = LocalView.current
            if (bars) TrackTitle("Lake", true, true, 15.sp)
            else BassDot(Modifier.requiredSize(18.dp), true)
        }
        try {
            host.advance(10)
            val quiet = view.capture()
            Spectrum.add(1_000_000L, FloatArray(Spectrum.BANDS) { .8f })
            Spectrum.playoutUs = 1_000_000L
            host.advance(10)
            assertTrue(!quiet.sameAs(view.capture()))
        } finally {
            Spectrum.clear()
            Spectrum.playoutUs = Long.MIN_VALUE
            host.close()
        }
    }

    @Test fun retryFollowsTrackIdentityOutsidePlayer() {
        val host = StageHost()
        val track = mutableStateOf("one")
        host.show { RetryMotion(track.value) }
        try {
            host.advance()
            repeat(200) { host.motion.frame(100_000_000L) }
            host.advance()
            assertEquals(MotionTier.Simple, host.motion.tier)
            track.value = "two"
            host.advance()
            assertEquals(MotionTier.Reduced, host.motion.tier)
        } finally { host.close() }
    }

    @Test fun followClampsTheFirstVisiblePositionAndRemovesHiddenBubbles() {
        val host = StageHost()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val body = if (chain.request().url.encodedPath.endsWith("/follow/test")) {
                """{"state":"playing","song":{"title":"Lake"},"position_ms":29000,"duration_ms":30000}"""
            } else "{}"
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        val nas = NasConnection(CarPageKit.link(), http)
        val bubble = TvComment(1, "Guest", "Ripple", 0, 0)
        nas.commentCache.put("Lake\u0001\u0001", TvComments.None.copy(items = listOf(bubble)))
        host.show { TvFollowScreen(nas, FollowTarget("test", "Dock", "tv"), {}, {}) }
        try {
            repeat(20) {
                if (bubble.text !in CarPageKit.texts(host)) {
                    Thread.sleep(10)
                    host.advance(2)
                }
            }
            assertTrue(bubble.text in CarPageKit.texts(host))
            host.controller.pause().stop()
            host.advance(3)
            val hidden = CarPageKit.texts(host)
            host.advance(1, 8_000_000_000L)
            host.controller.restart().start().resume()
            // 逐帧查回到前台的第一小段，不能等下一次 33ms 更新把错误的首帧盖掉。
            repeat(6) {
                host.advance(1, 5_000_000L)
                val times = CarPageKit.texts(host).filter { it.matches(Regex("0:[0-9]{2}")) }
                assertTrue("$times", times.size == 2 && times.all { it <= clock(30_000L) })
            }
            assertTrue(bubble.text !in hidden)
        } finally { host.close() }
    }

    @Test fun mediaDeadlineDoesNotSlipAt60Or120Hz() {
        for (hz in listOf(60, 120)) {
            val host = StageHost()
            val display = host.activity.window.decorView.display
            val before = display.refreshRate
            shadowOf(display).setRefreshRate(hz.toFloat())
            val media = mutableListOf<Long>()
            host.show { MotionTick(true, interval = 31_000_000L, media = true) { media += now } }
            try {
                host.advance(hz * 2, 1_000_000_000L / hz)
                assertTrue("$hz Hz", media.size >= 57)
                assertTrue("$hz Hz", media.zipWithNext().all { (a, b) -> b - a in 33_333_330L..33_333_334L })
            } finally {
                shadowOf(display).setRefreshRate(before)
                host.close()
            }
        }
    }

    @Test fun switchingFromSimpleToFullDoesNotWaitForTheOldDeadline() {
        val host = StageHost()
        ScreenSettings.choose(host.activity, MotionMode.Simple)
        var ticks = 0
        host.show { MotionTick(true) { ticks++ } }
        try {
            val period = 16_666_667L
            repeat(14) { if (ticks == 0) host.advance(1, period) }
            assertEquals(1, ticks)
            assertEquals(MotionTier.Simple, host.motion.tier)
            val before = ticks
            ScreenSettings.choose(host.activity, MotionMode.Full)
            host.advance(2, period)
            assertEquals(MotionTier.Full, host.motion.tier)
            assertTrue(ticks > before)
        } finally {
            ScreenSettings.choose(host.activity, MotionMode.Auto)
            host.close()
        }
    }

    @Test fun moderateStallDuringReducedBackgroundDoesNotSwallowTheNextDraw() {
        val host = StageHost()
        var ticks = 0
        host.show { MotionTick(true, interval = 80_000_000L) { ticks++ } }
        try {
            host.advance()
            repeat(300) { host.motion.frame(40_000_000L) }
            assertEquals(MotionTier.Reduced, host.motion.tier)
            val before = ticks
            repeat(12) { if (ticks == before) host.advance(1, 16_666_667L) }
            assertEquals(before + 1, ticks)
            host.advance(9, 16_666_667L)
            host.advance(1, 110_000_000L)
            assertEquals(before + 2, ticks)
        } finally { host.close() }
    }

    @Test fun pausedGlintLeavesPlainText() = clearGlint(false)
    @Test fun simplifyingDuringGlintLeavesPlainText() = clearGlint(true)

    private fun clearGlint(simplify: Boolean) {
        val host = StageHost()
        val playing = mutableStateOf(false)
        lateinit var view: View
        host.show { view = LocalView.current; LivingBrand(running = playing.value) }
        try {
            fun letters(): Bitmap = Bitmap.createBitmap(view.capture(), 48, 0, view.width - 48, view.height)
            host.advance()
            val plain = letters()
            playing.value = true
            host.advance(11)
            assertTrue(!plain.sameAs(letters()))
            if (simplify) ScreenSettings.choose(host.activity, MotionMode.Simple) else playing.value = false
            host.advance()
            assertTrue(plain.sameAs(letters()))
        } finally {
            ScreenSettings.choose(host.activity, MotionMode.Auto)
            host.close()
        }
    }

    @Test fun zeroSizedBackgroundBuildsNoShader() {
        val host = StageHost()
        lateinit var view: View
        host.show { view = LocalView.current; Box(Modifier.requiredSize(20.dp)) { AmbientStage(null, Teal, false, Modifier.requiredSize(0.dp)) } }
        try { host.advance(); view.capture() } finally { host.close() }
    }
}
