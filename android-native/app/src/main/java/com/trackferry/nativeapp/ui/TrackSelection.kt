package com.trackferry.nativeapp.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.trackferry.nativeapp.data.libraryNumber
import com.trackferry.nativeapp.model.Track

internal const val selectionLimit = 2000

/** 同一首歌可能在歌单里出现多次，加入时只取第一次，顺序跟着当前列表走。 */
internal fun libraryRows(tracks: List<Track>): Map<Long, Track> = buildMap {
    for (track in tracks) track.libraryNumber()?.let { putIfAbsent(it, track) }
}

@Stable
internal class TrackSelection(restored: LongArray? = null) {
    private var selected by mutableStateOf(restored?.toSet().orEmpty())
    private var source: List<Track>? = null
    private var rows = emptyMap<Long, Track>()
    var active by mutableStateOf(restored != null)
        private set
    var total by mutableIntStateOf(0)
        private set
    var paged by mutableStateOf(false)
        private set
    val count get() = selected.size
    val full get() = count > 0 && count == minOf(total, selectionLimit)

    fun save() = if (active) selected.toLongArray() else null
    fun contains(id: Long) = id in selected
    fun ordered() = rows.filterKeys { it in selected }.values.toList()

    // 仅进入多选后建索引。刷新或筛选时剔除不再显示的歌，排序只影响加入顺序。
    fun update(tracks: List<Track>, paged: Boolean) {
        this.paged = paged
        if (source === tracks) return
        source = tracks
        rows = libraryRows(tracks)
        total = rows.size
        selected = selected.intersect(rows.keys)
    }

    fun enter(tracks: List<Track>, paged: Boolean = false): Boolean {
        update(tracks, paged)
        active = total > 0
        return active
    }

    fun exit() {
        active = false
        selected = emptySet()
        source = null
        rows = emptyMap()
        total = 0
    }

    /** 返回 false 表示触及上限，调用处按单选或全选提示。 */
    fun toggle(id: Long): Boolean {
        if (!active || id !in rows) return true
        selected = when {
            id in selected -> selected - id
            count >= selectionLimit -> return false
            else -> selected + id
        }
        return true
    }

    fun toggleAll(): Boolean {
        if (!active || full) {
            selected = emptySet()
            return true
        }
        val next = selected.toMutableSet()
        for (id in rows.keys) {
            if (next.size == selectionLimit) break
            next.add(id)
        }
        selected = next
        return total <= selectionLimit
    }
}
