package com.trackferry.nativeapp.data

import com.trackferry.nativeapp.model.CommentItem
import com.trackferry.nativeapp.model.TalkLoadStatus
import com.trackferry.nativeapp.model.TalkUiState
import com.trackferry.nativeapp.network.CommentsPagePayload
import java.util.concurrent.atomic.AtomicLong

/** 热评内存缓存与在途去重：带代次号，清缓存或切账号后迟到的旧请求既不写回结果也不误删新请求的在途标记。 */
internal class CommentsCacheStore {
    private val generation = AtomicLong(0L)
    private val lock = Any()
    private val itemsCache = HashMap<String, List<CommentItem>>()
    private val stateCache = HashMap<String, CommentsPagePayload>()
    private val failedKeys = HashSet<String>()
    private val inflight = HashMap<String, Long>()

    fun cachedItems(key: String): List<CommentItem>? = synchronized(lock) { itemsCache[key] }

    fun stateOf(key: String): TalkUiState? = synchronized(lock) {
        stateCache[key]?.let { page ->
            return if (page.on && page.items.isNotEmpty()) {
                TalkUiState(
                    status = TalkLoadStatus.Ready,
                    items = page.items,
                    off = false,
                    total = maxOf(page.total, page.items.size.toLong()),
                )
            } else {
                TalkUiState(
                    status = TalkLoadStatus.Empty,
                    items = emptyList(),
                    off = !page.on,
                    total = 0L,
                )
            }
        }
        if (key in failedKeys) {
            return TalkUiState(status = TalkLoadStatus.Failed, items = emptyList(), off = false)
        }
        null
    }

    /** 开始拉取前登记在途并返回当前代次号；已有缓存、已失败（需手动重试）或同代次已在途时返回 null。 */
    fun tryBeginFetch(key: String): Long? = synchronized(lock) {
        if (key in itemsCache || key in stateCache || key in failedKeys) return null
        val gen = generation.get()
        if (inflight[key] == gen) return null
        inflight[key] = gen
        gen
    }

    /** 手动重试失败的热评：清掉失败标记并登记新一轮在途，返回代次号或 null。 */
    fun retry(key: String): Long? = synchronized(lock) {
        failedKeys.remove(key)
        val gen = generation.get()
        if (inflight[key] == gen) return null
        inflight[key] = gen
        gen
    }

    /** 仅当代次仍匹配时写入成功结果；返回 true 表示写入生效。 */
    fun recordSuccess(key: String, gen: Long, page: CommentsPagePayload): Boolean = synchronized(lock) {
        if (generation.get() != gen) return false
        failedKeys.remove(key)
        stateCache[key] = page
        itemsCache[key] = if (page.on) page.items else emptyList()
        true
    }

    /** 仅当代次仍匹配时记录失败：断网/超时/5xx 记为可重试 Failed，404 等 4xx 记为无热评 Empty。 */
    fun recordFailure(key: String, gen: Long, retryable: Boolean): Boolean = synchronized(lock) {
        if (generation.get() != gen) return false
        if (retryable) {
            failedKeys.add(key)
        } else {
            failedKeys.remove(key)
            stateCache[key] = CommentsPagePayload(on = true, items = emptyList())
            itemsCache[key] = emptyList()
        }
        true
    }

    /** 收尾移除在途标记：只删匹配自己代次的标记，绝不误删新代次的在途请求。 */
    fun finishFetch(key: String, gen: Long) = synchronized(lock) {
        if (inflight[key] == gen) {
            inflight.remove(key)
        }
    }

    /** 清空缓存与在途并递增代次号，使所有在途旧请求自动失效。 */
    fun clear(): Long = synchronized(lock) {
        val next = generation.incrementAndGet()
        itemsCache.clear()
        stateCache.clear()
        failedKeys.clear()
        inflight.clear()
        next
    }

    internal fun isInflight(key: String): Boolean = synchronized(lock) { key in inflight }
}
