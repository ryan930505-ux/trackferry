package com.trackferry.nativeapp.core

import com.trackferry.nativeapp.model.Album
import com.trackferry.nativeapp.model.Artist
import com.trackferry.nativeapp.model.LibrarySnapshot
import androidx.compose.ui.graphics.Color
import com.trackferry.nativeapp.model.ArtworkPalette
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryCountsTest {
    @Test
    fun totalsComeFromTheServerNotTheFirstPage() {
        // 第一页是空的或只有一部分，总数都以服务端报的为准
        val live = LibrarySnapshot(trackCount = 65, artistCount = 30)
        assertEquals(65, live.totalTracks())
        assertEquals(30, live.totalArtists())
        assertEquals(0, LibrarySnapshot().totalTracks())
        assertEquals(0, LibrarySnapshot(artists = emptyList<Artist>()).totalArtists())
    }

    @Test
    fun oneSourceIsTheWholeLibrary() {
        assertNull(sourceTracks(null, "files"))
        assertNull(sourceTracks(JSONObject("""{"source":"files","roots":[{"tracks":65}]}"""), "files"))
        assertNull(sourceTracks(JSONObject("""{"source":"feiniu","total":70,"roots":[{"tracks":65}]}"""), "feiniu"))
    }

    @Test
    fun severalSourcesCountTheirOwn() {
        val last = JSONObject(
            """{"source":"many","total":12,"roots":[{"tracks":40},{"tracks":25}],
               "parts":[{"source":"navidrome","roots":[{"tracks":3}]},{"source":"feiniu","total":12,"roots":[{"tracks":9}]}]}""",
        )
        assertEquals(65, sourceTracks(last, "files"))
        assertEquals(9, sourceTracks(last, "feiniu"))
        assertNull(sourceTracks(last, "emby"))
    }

    @Test
    fun headUsesTheServersArtistCountAndNamesTheSource() {
        // 服务端把合唱拆开逐个算，网页显示的就是这个数；不能换成本地镜像的行数
        assertEquals(2434, libraryArtists(JSONObject("""{"library":{"artists":2434}}""")))
        assertNull(libraryArtists(JSONObject("""{"library":{}}""")))
        val two = JSONObject("""{"use":{"order":["navidrome","files"],"servers":[{"kind":"navidrome","name":"Navidrome"}]}}""")
        assertEquals("Navidrome、音乐文件夹", libraryFrom(two, 5))
        assertEquals("飞牛音乐", libraryFrom(JSONObject("""{"feiniu":{"linked":true}}"""), 5))
        assertNull(libraryFrom(null, 5))
        assertEquals("1,200 张专辑，2,434 位歌手，来自飞牛音乐", librarySubtitle(1200, 2434, "飞牛音乐"))
        assertEquals("正在从 Navidrome 同步", librarySubtitle(0, 0, "Navidrome", running = true))
    }

    @Test
    fun coverWallDoesNotRepeatACover() {
        val albums = List(24) { Album("a$it", "专辑$it", "歌手", "r", 2020, emptyList(), ArtworkPalette(Color.Blue, Color.Gray, Color.Gray)) }
        val shown = coverWallRows(albums).flatten().map { it.id }
        assertEquals(24, shown.toSet().size)
        assertEquals(shown.size, shown.toSet().size)
    }

    @Test
    fun serverArtistCountOverridesLocalMirrorRowsWhenCollaborationsSplit() {
        // 本地镜像把“甲/乙”合并成 1 行，服务端拆开计 2 位；显示口径必须用服务端总数而不是本地 artists.size
        val localCombined = listOf(
            Artist("a1", "林间信号 / 白露舟", "", 3, 1, ArtworkPalette(Color.Blue, Color.Gray, Color.Gray)),
            Artist("a2", "雾港乐队", "", 5, 2, ArtworkPalette(Color.Blue, Color.Gray, Color.Gray)),
        )
        val snapshot = LibrarySnapshot(artists = localCombined, artistCount = 3)
        assertEquals(3, snapshot.totalArtists())
        val fromServer = libraryArtists(JSONObject("""{"library":{"artists":3}}"""))
        assertEquals(3, fromServer)
        assertEquals("3 位歌手，来自飞牛音乐", librarySubtitle(0, fromServer!!, "飞牛音乐"))
    }
}
