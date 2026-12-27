package com.trackferry.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** MV 上飘的热评：不叠、不追尾、不连着冒，停下来就原地不动。 */
class DriftTest {
    private fun said(n: Int, length: Int = 10) = List(n) { TvComment(it.toLong(), "听众$it", "雾".repeat(length), 5, 0) }
    /** 走 [seconds] 秒，新出来的都量成 [wide] 宽；每一步都交给 [look] 看一眼。 */
    private fun DriftRun.go(seconds: Int, wide: Float = 300f, look: (DriftRun) -> Unit = {}) = repeat(seconds * 50) {
        tick(20f)
        up.forEach { if (it.wide == 0f) it.wide = wide }
        look(this)
    }

    @Test
    fun oneCrossesTheScreenInAboutFifteenSeconds() {
        assertEquals(64f, driftSpeed(960f), 0f)
        assertEquals(56f, driftSpeed(400f), 0f)
        assertEquals(128f, driftSpeed(3000f), 0f)
    }

    @Test
    fun standingLinesLeaveRoomForTheirLikes() {
        val width = 960f
        for (lane in 0..2) {
            val start = width * driftStart(lane)
            val max = driftMaxWidth(width, lane, stay = true)
            assertTrue("第 ${lane + 1} 行右边会被裁", start + max <= width + .001f)
        }
        assertEquals(width * .33f, driftMaxWidth(width, 2, stay = true), .001f)
        assertEquals("两行时不变", driftMaxWidth(width, 0, stay = false), driftMaxWidth(width, 0, stay = true), 0f)
        assertEquals("两行时不变", driftMaxWidth(width, 1, stay = false), driftMaxWidth(width, 1, stay = true), 0f)
        assertEquals("窄屏也不超出去", 600f * .33f, driftMaxWidth(600f, 2, stay = true), .001f)
        assertEquals("飘着时不变", driftMaxWidth(width, 2, stay = false), minOf(494f, width * .62f), 0f)
    }

    @Test
    fun theFirstComesAtOnceAndTheNextOnlyAfterAPause() {
        val run = DriftRun(said(5), 960f, 2, stay = false)
        run.tick(20f)
        assertEquals(1, run.up.size)
        run.go(3)
        assertEquals(1, run.up.size)
        run.go(1)
        assertEquals(2, run.up.size)
        assertEquals(listOf(0, 1), run.up.map { it.lane })
    }

    @Test
    fun noneTouchesTheOneBeforeItInItsLane() {
        for (wide in listOf(120f, 494f)) DriftRun(said(9), 960f, 2, stay = false).go(90, wide) { run ->
            for (lane in run.up.groupBy { it.lane }.values) lane.zipWithNext { a, b ->
                assertTrue("前后贴上了", a.far.floatValue - a.wide - b.far.floatValue >= 71.9f)
            }
        }
    }

    @Test
    fun oneLeavesOnlyWhenItIsAllTheWayOut() {
        val run = DriftRun(said(1), 960f, 1, stay = false)
        run.tick(20f)
        val first = run.up.single().also { it.wide = 320f }
        run.go(19)
        assertTrue(first in run.up)
        run.go(2)
        assertFalse(first in run.up)
        assertTrue("一条也会轮着再来", run.up.isNotEmpty())
    }

    @Test
    fun oneNotMeasuredYetWaitsOutside() {
        val run = DriftRun(said(3), 960f, 2, stay = false)
        repeat(100) { run.tick(20f) }
        assertEquals(0f, run.up.single().far.floatValue, 0f)
    }

    @Test
    fun standingOnesFadeInPlaceAndNeverShareALane() {
        val run = DriftRun(said(9), 960f, 2, stay = true)
        run.go(60) { r ->
            assertEquals(r.up.size, r.up.map { it.lane }.toSet().size)
            assertTrue(r.up.all { it.far.floatValue == 0f })
        }
        assertEquals(0f, driftShade(0f), 0f)
        assertEquals(1f, driftShade(.5f), 0f)
        assertEquals(0f, driftShade(1f), 0f)
    }

    @Test
    fun shortOnesComeFirst() {
        val long = TvComment(99, "长", "潮".repeat(200), 9, 0)
        val run = DriftRun(listOf(long) + said(2), 960f, 2, stay = false)
        run.go(4)
        assertEquals(listOf(0L, 1L), run.up.map { it.c.id })
    }

    @Test
    fun onlyAScreenThatCannotKeepUpReducesDriftRate() {
        val usual = 16_666_667L
        fun after(step: Long, period: Long = usual) = Motion().apply {
            configure(MotionMode.Auto, false, true, 1e9f / period)
            repeat(400) { frame(step) }
        }.tier != MotionTier.Full
        assertFalse(after(usual))
        assertTrue(after(40_000_000L))
        assertFalse("24 帧的输出本来就这么慢", after(41_666_667L, 41_666_667L))
        assertFalse("停在后台不算慢", after(400_000_000L))
    }
}
