package com.trackferry.nativeapp.data

import com.trackferry.nativeapp.model.CommentItem
import com.trackferry.nativeapp.model.TalkLoadStatus
import com.trackferry.nativeapp.network.CommentsPagePayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentsCacheStoreTest {
    private fun samplePage(text: String = "海风吹过码头") = CommentsPagePayload(
        on = true,
        total = 1,
        items = listOf(CommentItem("c1", "听众甲", text, 10, "2024", false)),
    )

    @Test
    fun clearDropsStaleInflightResultAndPreservesNewInflightMarker() {
        val store = CommentsCacheStore()
        val oldGen = store.tryBeginFetch("7")
        assertNotNull(oldGen)

        // 清缓存（如设置关闭热评或切换账号）后，新代次请求发出
        store.clear()
        val newGen = store.tryBeginFetch("7")
        assertNotNull(newGen)
        assertNotEquals(oldGen, newGen)

        // 旧请求迟到：既不能写回旧结果，收尾时也不能误删新请求的在途标记
        assertFalse(store.recordSuccess("7", oldGen!!, samplePage("旧账号热评")))
        assertNull(store.stateOf("7"))
        assertNull(store.cachedItems("7"))
        store.finishFetch("7", oldGen)
        assertTrue("旧请求收尾不能删掉新请求的在途标记", store.isInflight("7"))
        assertNull("新请求仍在途时不重复发请求", store.tryBeginFetch("7"))

        // 新请求遇到 5xx/断网记为可重试 Failed；手动重试成功后就绪；404 记为 Empty
        assertTrue(store.recordFailure("7", newGen!!, retryable = true))
        store.finishFetch("7", newGen)
        assertEquals(TalkLoadStatus.Failed, store.stateOf("7")?.status)
        val retryGen = store.retry("7")
        assertNotNull(retryGen)
        assertTrue(store.recordSuccess("7", retryGen!!, samplePage("新热评")))
        store.finishFetch("7", retryGen)
        assertEquals(TalkLoadStatus.Ready, store.stateOf("7")?.status)
        assertEquals("新热评", store.stateOf("7")?.items?.single()?.content)

        val emptyGen = store.tryBeginFetch("8")!!
        assertTrue(store.recordFailure("8", emptyGen, retryable = false))
        store.finishFetch("8", emptyGen)
        assertEquals(TalkLoadStatus.Empty, store.stateOf("8")?.status)
    }
}
