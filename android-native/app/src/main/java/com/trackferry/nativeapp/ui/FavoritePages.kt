package com.trackferry.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.trackferry.nativeapp.data.NetworkRepository
import com.trackferry.nativeapp.model.LibrarySnapshot
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.network.ClientApiService.FavoritePage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 接着读用服务端偏移，翻页途中被置顶的收藏不重复显示。 */
internal fun FavoritePage.append(nextPage: FavoritePage): FavoritePage {
    val mixedRows = rows.size == tracks.size && nextPage.rows.size == nextPage.tracks.size
    val seen = if (mixedRows) rows.mapTo(hashSetOf()) { it.ref.ifBlank { it.track.id } }
        else tracks.mapTo(hashSetOf()) { it.id }
    val extra = nextPage.tracks.indices.filter { i ->
        seen.add(if (mixedRows) nextPage.rows[i].ref.ifBlank { nextPage.tracks[i].id } else nextPage.tracks[i].id)
    }
    return nextPage.copy(
        tracks = tracks + extra.map(nextPage.tracks::get),
        rows = if (mixedRows) rows + extra.map(nextPage.rows::get) else emptyList(),
        about = nextPage.about ?: about, sources = nextPage.sources.ifEmpty { sources },
        unavailable = nextPage.unavailable.ifEmpty { unavailable },
    )
}

internal class FavoritePages(sources: List<Pair<String, String>>) {
    var page by mutableStateOf(FavoritePage(emptyList(), 0, sources = sources))
    var loading by mutableStateOf(true)
    var status by mutableStateOf<String?>(null)
    var local by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var request by mutableIntStateOf(0)
    private var append = false
    fun more() {
        if (loading || page.next >= page.total) return
        append = true
        retry()
    }
    fun retry() { loading = true; request++ }

    suspend fun load(repository: NetworkRepository?, library: LibrarySnapshot, source: String) {
        loading = true
        val previous = page
        val from = if (append) previous.next else 0
        val limit = if (append) 60 else maxOf(60, previous.next)
        if (repository == null) {
            page = withContext(Dispatchers.Default) {
                val all = library.tracks.filter { it.isFavorite }
                FavoritePage(all.take(from + limit), all.size)
            }
            append = false
            loading = false
            return
        }
        suspend fun localPage() {
            val take = from + limit
            val rows = withContext(Dispatchers.IO) { repository.favoriteTracks(take + 1).orEmpty() }
            page = FavoritePage(rows.take(take), rows.size, sources = previous.sources)
            append = false
            local = true
        }
        if (local && append) {
            localPage()
            loading = false
            return
        }
        repository.readFavorites(limit, source, from).onSuccess { result ->
            local = false
            page = withContext(Dispatchers.Default) {
                if (from > 0) previous.append(result) else result.copy(sources = result.sources.ifEmpty { previous.sources })
            }
            append = false
            status = null
        }.onFailure {
            status = it.message ?: "收藏读取失败"
            if (source.isEmpty() && previous.tracks.isEmpty()) {
                localPage()
                status = "$status，仅显示本地曲库中的收藏"
            }
        }
        loading = false
    }
}

/** 只有明确播放才需要为原生队列分批取齐，按所选歌曲定位，避免收藏变动后播错。 */
internal suspend fun favoriteQueue(page: FavoritePage, song: Track?, readAll: suspend () -> List<Track>) =
    withContext(Dispatchers.IO) {
        val all = if (page.next < page.total) readAll() else page.tracks
        val playable = all.filterNot { it.sourceKey == "missing" || it.dead.isNotBlank() }
        val index = if (song == null) 0 else playable.indexOfFirst { it.id == song.id }
        check(index in playable.indices) { "这首歌暂时无法播放" }
        playable to index
    }
