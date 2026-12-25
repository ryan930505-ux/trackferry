package com.trackferry.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayModeTest {
    @Test
    fun cyclesAllFourModesInOrder() {
        assertEquals("one", nextPlayMode("loop"))
        assertEquals("shuffle", nextPlayMode("one"))
        assertEquals("order", nextPlayMode("shuffle"))
        assertEquals("loop", nextPlayMode("order"))
        assertEquals("loop", nextPlayMode("unknown"))
    }
}
