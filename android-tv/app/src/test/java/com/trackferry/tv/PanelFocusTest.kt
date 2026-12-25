package com.trackferry.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 打开面板后焦点去哪：内容在就停在内容上，没来先停在返回键，用户挪过就不抢。 */
class PanelFocusTest {
    private val focus = PanelFocus()
    private var ready = false
    private var at = "按钮"
    private fun move(to: String) { focus.holding(to == "返回"); at = to }
    private val content = { if (ready) move("内容"); ready }
    private fun open() = focus.open(content) { move("返回"); true }

    @Test
    fun contentThatIsThereIsFocusedAtOnce() {
        ready = true
        open()
        assertEquals("内容", at)
    }

    @Test
    fun focusWaitsOnBackUntilTheContentComes() {
        open()
        assertEquals("返回", at)
        assertFalse(focus.land(content))
        assertEquals("返回", at)
        ready = true
        assertTrue(focus.land(content))
        assertEquals("内容", at)
    }

    @Test
    fun aUserWhoMovedAwayIsLeftAlone() {
        open()
        move("别处")
        ready = true
        assertFalse(focus.land(content))
        assertEquals("别处", at)
    }

    @Test
    fun itMovesOnlyOnce() {
        open()
        ready = true
        focus.land(content)
        move("返回") // 用户自己回到返回键
        assertFalse(focus.land(content))
        assertEquals("返回", at)
    }

    @Test
    fun aClosedPanelDoesNotPullFocusBack() {
        open()
        focus.close()
        ready = true
        assertFalse(focus.land(content))
    }

    @Test
    fun contentThatStartsOverIsWaitedForAgain() {
        ready = true
        open()
        ready = false
        open()
        assertEquals("返回", at)
        ready = true
        assertTrue(focus.land(content))
        assertEquals("内容", at)
    }
}
