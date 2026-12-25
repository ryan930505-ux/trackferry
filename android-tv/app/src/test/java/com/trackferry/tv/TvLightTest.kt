package com.trackferry.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 选中和焦点只差颜色就分不清：长短、粗细都要不一样，横排竖排都是。 */
class TvLightTest {
    private val rooms = mapOf(LightAxis.Under to 64f, LightAxis.Beside to 40f)

    @Test
    fun nothingIsDrawnWhenNeitherFocusedNorChosen() {
        for ((axis, room) in rooms) assertEquals(0f, lightShape(axis, room, focus = 0f, chosen = 0f).alpha, 0f)
    }

    @Test
    fun focusIsLongerAndThickerThanChosen() {
        for ((axis, room) in rooms) {
            val chosen = lightShape(axis, room, focus = 0f, chosen = 1f)
            val focused = lightShape(axis, room, focus = 1f, chosen = 0f)
            assertEquals(1f, chosen.alpha, 0f)
            assertEquals(1f, focused.alpha, 0f)
            assertTrue("$axis 的光条长短分不开", focused.length >= chosen.length * 2)
            assertTrue("$axis 的光条粗细分不开", focused.thickness >= chosen.thickness * 1.5f)
        }
    }

    @Test
    fun focusOnTheChosenOneLooksLikeFocus() {
        for ((axis, room) in rooms) assertEquals(lightShape(axis, room, 1f, 0f), lightShape(axis, room, 1f, 1f))
    }

    @Test
    fun barNeverRunsPastWhatItMarks() {
        for (axis in LightAxis.entries) for (focus in listOf(0f, .5f, 1f))
            assertTrue(lightShape(axis, 12f, focus, 1f).length <= 12f)
    }

    @Test
    fun wideThingsBarelyGrow() {
        assertEquals(1f, lightGrow(80f, 0f), 0f)
        assertEquals(1.07f, lightGrow(80f, 1f), .001f)
        for (width in listOf(0f, 120f, 440f, 900f)) assertTrue((lightGrow(width, 1f) - 1f) * width <= 7.01f)
    }
}
