package com.trackferry.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StageMotionTest {
    @Test fun recordCoastsAndArmLiftsWhenPaused() {
        val s = StageMotion()
        repeat(120) { s.advance(null, true, .025f) }
        val angle = s.angle
        assertTrue(angle in 64f..72f && s.arm > .99f)
        s.advance(null, false, .025f)
        assertTrue(s.angle > angle && s.arm in .9f.. .99f)
        repeat(100) { s.advance(null, false, .025f) }
        assertTrue(s.angle - angle in 10f..13f && s.arm < .001f)
        assertEquals(0f, s.energy)
        assertTrue(s.ripples.all { it < 0f })
    }

    @Test fun beatAndPeakDecayWithoutAnotherFrameOfAudio() {
        val s = StageMotion()
        repeat(10) { s.advance(null, true, .03f) }
        s.advance(FloatArray(24) { 1f }, true, .03f)
        assertEquals(1f, s.beat)
        assertTrue(s.ripples.first() > 0f)
        s.advance(null, true, .03f)
        assertTrue(s.peak(0f) > s.band(0f))
        repeat(80) { s.advance(null, true, .03f) }
        assertEquals(0f, s.energy)
        assertEquals(0f, s.peak(0f))
        assertTrue(s.ripples[1] < 0f)
    }
}
