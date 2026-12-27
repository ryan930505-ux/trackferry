package com.trackferry.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.trackferry.nativeapp.network.ClientApiService
import org.json.JSONArray

internal val LocalLibraryOpen = staticCompositionLocalOf<((LibraryRoute) -> Unit)?> { null }
internal val LocalLibraryBackLabel = staticCompositionLocalOf { "曲库" }
internal data class LibraryVisit(val key: Int, val route: LibraryRoute)

/** 保存入口和每次访问的编号。列表、封面和网络结果不写入 Activity 状态。 */
internal class LibraryHistory {
    private var stack by mutableStateOf(listOf(LibraryVisit(0, LibraryRoute.Root)))
    private var serial = 0
    val current get() = stack.last()
    val previous get() = stack.getOrNull(stack.lastIndex - 1)?.route
    var origin: RootTab? = null
        private set

    fun open(next: LibraryRoute, replace: Boolean = false, from: RootTab? = null, discard: (Int) -> Unit = {}) {
        val base = when {
            next == LibraryRoute.Root || from != null -> 1
            replace -> maxOf(1, stack.lastIndex)
            else -> stack.size
        }
        stack.drop(base).forEach { discard(it.key) }
        if (base == 1) origin = from
        stack = if (next == LibraryRoute.Root) stack.take(1) else stack.take(base) + LibraryVisit(++serial, next)
    }

    fun back(discard: (Int) -> Unit = {}): RootTab? {
        if (stack.size == 1) return null
        discard(current.key)
        stack = stack.dropLast(1)
        return if (stack.size == 1) origin.also { origin = null } else null
    }

    fun save(): String {
        val out = JSONArray().put(origin?.name.orEmpty())
        for ((key, route) in stack.drop(1)) {
            val row = JSONArray().put(key)
            when (route) {
                LibraryRoute.Root -> continue
                LibraryRoute.AlbumsCatalog -> row.put("albums")
                LibraryRoute.ArtistsCatalog -> row.put("artists")
                LibraryRoute.TracksCatalog -> row.put("songs")
                LibraryRoute.PlaylistsCatalog -> row.put("lists")
                LibraryRoute.Favorites -> row.put("favorites")
                LibraryRoute.Missing -> row.put("missing")
                is LibraryRoute.Folders -> row.put("folder").put(route.folderId.orEmpty())
                is LibraryRoute.AlbumDetail -> row.put("album").put(route.albumId)
                is LibraryRoute.ArtistDetail -> row.put("artist").put(route.artistId).put(route.name)
                is LibraryRoute.PlaylistDetail -> row.put("list").put(route.playlistId)
                is LibraryRoute.NeteasePlaylistDetail -> row.put("netease").put(route.playlistId)
                is LibraryRoute.OnlineShelfDetail -> with(route.shelf) {
                    row.put("online").put(kind).put(source).put(rawId).put(name).put(from)
                }
            }
            out.put(row)
        }
        return out.toString()
    }

    companion object {
        val saver = Saver<LibraryHistory, String>(save = { it.save() }, restore = { restore(it) })
        fun restore(raw: String) = LibraryHistory().apply {
            val rows = JSONArray(raw)
            origin = RootTab.entries.find { it.name == rows.optString(0) }
            for (index in 1 until rows.length()) {
                val row = rows.getJSONArray(index)
                val id = row.optString(2)
                val route = when (row.getString(1)) {
                    "albums" -> LibraryRoute.AlbumsCatalog
                    "artists" -> LibraryRoute.ArtistsCatalog
                    "songs" -> LibraryRoute.TracksCatalog
                    "lists" -> LibraryRoute.PlaylistsCatalog
                    "favorites" -> LibraryRoute.Favorites
                    "missing" -> LibraryRoute.Missing
                    "folder" -> LibraryRoute.Folders(id.ifBlank { null })
                    "album" -> LibraryRoute.AlbumDetail(id)
                    "artist" -> LibraryRoute.ArtistDetail(id, name = row.optString(3))
                    "list" -> LibraryRoute.PlaylistDetail(id)
                    "netease" -> LibraryRoute.NeteasePlaylistDetail(id)
                    "online" -> LibraryRoute.OnlineShelfDetail(OnlineShelf(id, row.getString(3), row.getString(4),
                        row.getString(5), row.getString(6), null, ClientApiService.paletteForSeed(row.getString(4))))
                    else -> continue
                }
                serial = row.getInt(0)
                stack = stack + LibraryVisit(serial, route)
            }
        }
    }
}
