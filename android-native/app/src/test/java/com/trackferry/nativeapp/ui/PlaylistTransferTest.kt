package com.trackferry.nativeapp.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistTransferTest {
    @Test fun renamedListCannotReuseOriginalReplacementTarget() {
        assertFalse(importMatch("其他", "原名"))
        assertTrue(importMatch(" abc ", "ABC"))
        assertTrue(importMatch("", "原名"))
    }
}
