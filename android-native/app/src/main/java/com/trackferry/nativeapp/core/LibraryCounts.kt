package com.trackferry.nativeapp.core

import com.trackferry.nativeapp.model.Album
import com.trackferry.nativeapp.model.LibrarySnapshot
import org.json.JSONObject
import java.util.Locale

/** 数字带千分位，写法同网页 `n()`。 */
fun grouped(n: Int): String = String.format(Locale.CHINA, "%,d", n)

/** 整个曲库的歌数。接上服务端后 [LibrarySnapshot.tracks] 只是第一页，不能拿它的长度当总数。 */
fun LibrarySnapshot.totalTracks(): Int = trackCount ?: tracks.size

/** 整个曲库的歌手数，同样不能用第一页的长度。 */
fun LibrarySnapshot.totalArtists(): Int = artistCount ?: artists.size

/**
 * 同时开着几个来源时，某个来源自己读进来的歌数（合并重复之前），和网页 songsIn/reportOf 一致。
 * 只开一个来源时返回 null：那时它的歌数就是整个曲库的歌数。
 */
fun sourceTracks(last: JSONObject?, kind: String): Int? {
    if (last?.optString("source") != "many") return null
    val report = if (kind == "files") last else {
        val parts = last.optJSONArray("parts") ?: return null
        (0 until parts.length()).firstNotNullOfOrNull { i ->
            parts.optJSONObject(i)?.takeIf { it.optString("source") == kind }
        } ?: return null
    }
    val roots = report.optJSONArray("roots") ?: return 0
    return (0 until roots.length()).sumOf { roots.optJSONObject(it)?.optInt("tracks", 0) ?: 0 }
}

/** 曲库页标题下那行字要用的、只有服务端知道的几项。 */
data class LibraryHead(val artists: Int?, val from: String?, val running: Boolean, val expired: Boolean = false)

/**
 * 歌手数以服务端 `/api/library` 的 `library.artists` 为准：合唱拆开逐个算，和网页同一个数。
 * 本地镜像的歌手表把“甲/乙”当一位，数目会少，只在没连上服务端时用。
 */
fun libraryArtists(status: JSONObject?): Int? =
    status?.optJSONObject("library")?.takeIf { it.has("artists") }?.optInt("artists")

/** 曲库的来源，按先后，几个用顿号连；`feiniu` 是 `/api/feiniu` 的回答，没拿到就不写来源。 */
fun libraryFrom(feiniu: JSONObject?, tracks: Int): String? {
    if (feiniu == null) return null
    val use = feiniu.optJSONObject("use")
    val order = use?.optJSONArray("order")
    val servers = use?.optJSONArray("servers")
    val names = (0 until (order?.length() ?: 0)).map { order!!.optString(it) }.map { kind ->
        if (kind == "files") FILES else (0 until (servers?.length() ?: 0))
            .firstNotNullOfOrNull { i -> servers!!.optJSONObject(i)?.takeIf { it.optString("kind") == kind } }
            ?.optString("name")?.ifBlank { null } ?: kind
    }
    return when {
        names.isNotEmpty() -> names.joinToString("、")
        use == null && feiniu.optJSONObject("feiniu")?.optBoolean("linked") == true -> "飞牛音乐"
        tracks > 0 -> FILES
        else -> null
    }
}

/** “32 张专辑，1,024 位歌手，来自飞牛音乐”，说法同网页曲库页。 */
fun librarySubtitle(albums: Int, artists: Int, from: String?, running: Boolean = false, listening: Boolean = false): String {
    if (running) {
        val syncing = from.orEmpty().split("、").filter { it.isNotBlank() && it != FILES }
        return when {
            listening -> "正在读取曲库"
            syncing.isNotEmpty() -> "正在从${pad(syncing.joinToString("、"))}同步"
            else -> "正在扫描音乐文件夹"
        }
    }
    return buildString {
        if (albums > 0) append("%,d 张专辑，".format(Locale.CHINA, albums))
        append("%,d 位歌手".format(Locale.CHINA, artists))
        if (!listening && from != null) append("，来自${pad(from)}")
    }.trimEnd()
}

private const val FILES = "音乐文件夹"

/** 字母开头的名字前后空一格。 */
private fun pad(name: String): String =
    if (name.firstOrNull()?.let { it in 'A'..'Z' || it in 'a'..'z' } == true) " $name " else name

/** 封面墙的三行：轮流分，各行不重样；有封面的够一墙时，不拿没封面的凑。 */
fun coverWallRows(albums: List<Album>): List<List<Album>> {
    val covered = albums.filter { !it.coverUrl.isNullOrBlank() }
    val use = if (covered.size > 11) covered else albums
    return (0..2).map { r -> use.take(24).filterIndexed { i, _ -> i % 3 == r } }.filter { it.isNotEmpty() }
}
