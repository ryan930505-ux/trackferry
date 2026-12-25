package com.trackferry.tv

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class TvAcquireBatchTest {
    @Test
    fun failedChunkKeepsConfirmedTasksSeparateFromUnsentSongs() {
        val tasks = listOf("queued", "existed", "done", "failed").mapIndexed { i, status ->
            TvAcquireTask("task-i" + i, "demo:" + i, "示例曲", "示例歌手", status, "", 0L)
        }
        val overview = TvAcquire(true, true, false, "", tasks)
        val result = AcquireBatchResult(tasks, overview, uncertain = 3, remaining = 6, problem = IOException())
        assertEquals("队列中 1 首，曲库已有 2 首，失败 1 首，未确认 3 首，未提交 6 首，请核对队列后重试", result.message)
    }
}
