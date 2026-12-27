package com.trackferry.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTest {
    private val motion = Motion()
    private fun runFrames(count: Int, step: Long) = repeat(count) { motion.frame(step) }
    private fun display(hz: Int) = motion.configure(MotionMode.Auto, false, true, hz.toFloat())
    private fun stable(hz: Int) {
        display(hz)
        runFrames(hz * 30, 1_000_000_000L / hz)
        assertEquals("$hz Hz", MotionTier.Full, motion.tier)
    }

    @Test fun steady30Hz() = stable(30)
    @Test fun steady24Hz() = stable(24)
    @Test fun otherOutputs() = listOf(25, 50, 60, 120).forEach(::stable)

    @Test fun aSingleSlowWindowAt60HzDoesNotStick() {
        runFrames(360, 16_666_667L)
        runFrames(120, 40_000_000L)
        assertEquals(MotionTier.Full, motion.tier)
        runFrames(600, 16_666_667L)
        assertEquals(MotionTier.Full, motion.tier)
    }

    @Test fun pauseAndLongGapsSeparateSlowWindows() {
        repeat(6) {
            runFrames(130, 40_000_000L)
            if (it % 2 == 0) motion.interrupt() else motion.frame(2_000_000_000L)
        }
        assertEquals(MotionTier.Full, motion.tier)
    }

    @Test fun modeSwitchDropsOldSamples() {
        runFrames(220, 40_000_000L)
        display(24)
        runFrames(500, 41_666_667L)
        assertEquals(MotionTier.Full, motion.tier)
        display(60)
        runFrames(240, 41_666_667L)
        assertEquals(MotionTier.Reduced, motion.tier)
    }

    @Test fun sustainedSlownessReducesRateAndRecoveryTakesLonger() {
        runFrames(1013, 40_000_000L)
        assertEquals(MotionTier.Reduced, motion.tier)
        runFrames(500, 16_666_667L)
        assertEquals(MotionTier.Reduced, motion.tier)
        runFrames(120, 16_666_667L)
        assertEquals(MotionTier.Full, motion.tier)
    }

    @Test fun severeStallsNeedTwoStagesAndCanRetry() {
        runFrames(120, 100_000_000L)
        assertEquals(MotionTier.Reduced, motion.tier)
        runFrames(70, 100_000_000L)
        assertEquals(MotionTier.Simple, motion.tier)
        motion.interrupt(retry = true)
        assertEquals(MotionTier.Reduced, motion.tier)
        runFrames(800, 16_666_667L)
        assertEquals(MotionTier.Full, motion.tier)
    }

    @Test fun preferencesAndSystemOverride() {
        motion.configure(MotionMode.Auto, true, true, 60f)
        motion.interrupt(retry = true)
        assertEquals(MotionTier.Simple, motion.tier)
        motion.configure(MotionMode.Full, true, true, 60f)
        runFrames(600, 150_000_000L)
        assertEquals(MotionTier.Full, motion.tier)
        for (mode in MotionMode.entries) {
            motion.configure(mode, false, false, 60f)
            assertEquals(MotionTier.Simple, motion.tier)
        }
        motion.configure(MotionMode.Simple, false, true, 60f)
        assertEquals(MotionTier.Simple, motion.tier)
    }

    @Test fun pausedListenersAndLargeGapsNeverAdvanceTheAnimation() {
        val frames = MotionFrames(motion)
        var seconds = 0f
        val tick = MotionFrames.Tick(0L, true) { seconds += it }
        frames.add(tick)
        frames.frame(1L)
        frames.frame(40_000_001L)
        frames.pause()
        frames.frame(5_000_000_001L)
        frames.frame(8_000_000_001L)
        assertEquals(.04f, seconds, .0001f)
        frames.remove(tick)
        repeat(1000) { frames.frame(8_000_000_001L + (it + 1) * 40_000_000L) }
        assertEquals(MotionTier.Full, motion.tier)
        assertEquals(.04f, seconds, .0001f)
    }

    @Test fun fewerDrawsKeepTheSameElapsedTimeAndRecordSpeed() {
        fun play(reduce: Boolean): Pair<StageMotion, Int> {
            val pace = Motion()
            if (reduce) repeat(400) { pace.frame(40_000_000L) }
            val frames = MotionFrames(pace)
            val stage = StageMotion()
            var draws = 0
            frames.add(MotionFrames.Tick(31_000_000L, false) { stage.advance(null, true, it); draws++ })
            for (n in 1..361) frames.frame(n * 16_666_667L)
            return stage to draws
        }
        val (full, before) = play(false)
        val (reduced, after) = play(true)
        assertTrue(after in 1..before / 2)
        assertEquals(full.time, reduced.time, .001f)
        assertEquals(full.angle, reduced.angle, .5f)
    }

    @Test fun highRefreshAcceptsStableVideoCadenceAndRecovers() {
        for (fps in listOf(50, 60)) {
            val pace = Motion()
            pace.configure(MotionMode.Auto, false, true, 120f)
            repeat(20 * fps) { pace.frame(1_000_000_000L / fps) }
            assertEquals(MotionTier.Full, pace.tier)
            repeat(320) { pace.frame(40_000_000L) }
            assertEquals(MotionTier.Reduced, pace.tier)
            repeat(13 * fps) { pace.frame(1_000_000_000L / fps) }
            assertEquals(MotionTier.Full, pace.tier)
        }
    }

    @Test fun changingRefreshDoesNotOverrideThrottling() {
        runFrames(320, 40_000_000L)
        display(120)
        assertEquals(MotionTier.Reduced, motion.tier)
        runFrames(90, 100_000_000L)
        display(24)
        assertEquals(MotionTier.Simple, motion.tier)
    }

    @Test fun reducedUsesOneIntervalEvenWhenVsyncIsLate() {
        runFrames(320, 40_000_000L)
        val frames = MotionFrames(motion)
        var fast = 0
        var slow = 0
        frames.add(MotionFrames.Tick(0, false) { fast++ })
        frames.add(MotionFrames.Tick(40_000_000, false) { slow++ })
        repeat(121) { frames.frame(1 + it * 16_666_667L) }
        assertEquals(60, fast)
        assertEquals(24, slow)
        slow = 0
        repeat(60) { frames.frame(2_000_000_041L + (it + 1) * 35_000_000L) }
        assertEquals(20, slow)
    }

    @Test fun recoveryBacksOffWhenOnlyReducedCanKeepUp() {
        var switches = 0
        val pace = Motion { switches++ }
        var time = 0L
        while (time < 90_000_000_000L) {
            val step = if (pace.tier == MotionTier.Full) 33_333_333L else 16_666_667L
            pace.frame(step)
            time += step
        }
        assertTrue("90 秒内切换了 $switches 次", switches in 1..3)
        assertEquals(MotionTier.Reduced, pace.tier)
    }

    @Test fun switchingTracksDoesNotRestartTheWholeBackoff() {
        runFrames(300, 40_000_000L)
        runFrames(720, 16_666_667L)
        runFrames(300, 40_000_000L)
        assertEquals(MotionTier.Reduced, motion.tier)
        repeat(5) {
            motion.interrupt(retry = true)
            runFrames(1500, 16_666_667L)
        }
        assertEquals(MotionTier.Full, motion.tier)
    }

    @Test fun mediaKeepsItsCadenceAt60And120HzEvenInSimple() {
        for (hz in listOf(60, 120)) {
            motion.configure(MotionMode.Simple, false, true, hz.toFloat())
            val frames = MotionFrames(motion)
            val media = mutableListOf<Long>()
            var draws = 0
            frames.add(MotionFrames.Tick(31_000_000L, false, media = true) { media += now })
            frames.add(MotionFrames.Tick(0L, false) { draws++ })
            repeat(hz * 2 + 1) { frames.frame(1L + it * 1_000_000_000L / hz) }
            assertEquals(60, media.size)
            assertTrue(media.zipWithNext().all { (a, b) -> b - a in 33_333_333L..33_333_334L })
            assertEquals(if (hz == 60) 15 else 16, draws)
        }
    }

    @Test fun sparseBackgroundUsesRealTimeForWarmupAndRecoveryBackoff() {
        val frames = MotionFrames(motion)
        frames.add(MotionFrames.Tick(80_000_000L, true) {})
        var time = 1L
        fun play(seconds: Int, step: Long) {
            val end = time + seconds * 1_000_000_000L
            while (time < end) { time += step; frames.frame(time) }
        }
        play(12, 40_000_000L)
        assertEquals(MotionTier.Reduced, motion.tier)
        play(14, 16_666_667L)
        assertEquals(MotionTier.Full, motion.tier)
        play(10, 40_000_000L)
        assertEquals(MotionTier.Reduced, motion.tier)
        play(60, 16_666_667L)
        assertEquals(MotionTier.Reduced, motion.tier)
        play(120, 16_666_667L)
        assertEquals(MotionTier.Full, motion.tier)
    }

    @Test fun decorationCannotDiluteSlowBackgroundSamples() {
        val frames = MotionFrames(motion)
        var redraw = false
        frames.add(MotionFrames.Tick(80_000_000L, true) { redraw = true })
        frames.add(MotionFrames.Tick(0, false) {})
        var time = 1L
        repeat(800) {
            time += if (redraw) 40_000_000L else 16_666_667L
            redraw = false
            frames.frame(time)
        }
        assertEquals(MotionTier.Reduced, motion.tier)
        assertEquals(40_000_000L, motion.averageNs)
    }

    @Test fun isolatedSamplesCannotDecideATier() {
        val frames = MotionFrames(motion)
        frames.add(MotionFrames.Tick(1_000_000_000L, true) {})
        repeat(3200) { frames.frame(1L + it * 100_000_000L) }
        assertEquals(MotionTier.Full, motion.tier)
    }

    @Test fun emptyFramesDoNotCountAsSmoothAfterDrawing() {
        runFrames(320, 40_000_000L)
        val frames = MotionFrames(motion)
        var drawn = false
        frames.add(MotionFrames.Tick(80_000_000L, true) { drawn = true })
        var time = 1L
        repeat(1800) {
            time += if (drawn) 40_000_000L else 16_666_667L
            drawn = false
            frames.frame(time)
        }
        assertEquals(MotionTier.Reduced, motion.tier)
    }

    @Test fun repeatedRemovalDoesNotDisableTheNextSampler() {
        val frames = MotionFrames(motion)
        val listener = MotionFrames.Tick(0, true) {}
        frames.add(listener)
        frames.remove(listener)
        frames.remove(listener)
        frames.add(listener)
        repeat(400) { frames.frame(it * 40_000_000L + 1) }
        assertEquals(MotionTier.Reduced, motion.tier)
    }

    @Test fun stuttersDoNotTeleportAndSimpleStillKeepsTime() {
        val frames = MotionFrames(motion)
        var seconds = 0f
        frames.add(MotionFrames.Tick(0, false) { seconds += it })
        frames.frame(1)
        frames.frame(200_000_001L)
        assertTrue(seconds in .04f.. .05f)
        motion.configure(MotionMode.Simple, false, true, 120f)
        seconds = 0f
        repeat(120) { frames.frame(200_000_001L + (it + 1) * 16_666_667L) }
        assertEquals(2f, seconds, .002f)
    }

    @Test fun fastTrackChangesCannotRepeatedlyRestartAStrugglingDevice() {
        runFrames(200, 100_000_000L)
        motion.interrupt(retry = true, now = 0L)
        assertEquals(MotionTier.Reduced, motion.tier)
        runFrames(90, 100_000_000L)
        motion.interrupt(retry = true, now = 9_000_000_000L)
        assertEquals(MotionTier.Simple, motion.tier)
        motion.interrupt(retry = true, now = 31_000_000_000L)
        assertEquals(MotionTier.Reduced, motion.tier)
    }

    @Test fun spectrumShadersNeverReadPixelsRewrittenByTheNextFrame() {
        // 软件 Canvas 不复现 RenderThread 缓存旧纹理的现象。着色器的输入必须在构造时定下来。
        val source = java.io.File("src/main/java/com/trackferry/tv/StageWave.kt").readText()
        assertTrue("频谱不能改写着色器引用的位图", !source.contains("BitmapShader") || !source.contains(".setPixel"))
    }
}
