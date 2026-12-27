package com.trackferry.nativeapp.ui

import com.trackferry.nativeapp.data.SandboxRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SearchParityTest {
    @Test fun specificTitlePlaysAloneAndArtistQueueKeepsOnlyChosenVersion() {
        val a = SandboxRepository().library.value.tracks.first().copy(id = "1", title = "海边")
        val b = a.copy(id = "2", title = "傍晚")
        val live = a.copy(id = "3", title = "海边 (Live)")
        val rows = listOf(a, b, live, b.copy(id = "4", title = "无声", restricted = true))
        assertEquals(listOf(live) to 0, searchQueue("海边", live, rows))
        assertEquals(listOf(b, live) to 1, searchQueue("乐队", live, rows))
    }

    @Test fun partialOutageIsVisible() {
        val list = org.json.JSONArray("""[{"state":"ok","source":"qq"},{"state":"open","source":"kuwo"}]""")
        assertTrue(unansweredSources(list).isNotEmpty())
    }
}
