package com.trackferry.tv

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 来源的名字和取法要和网页 route.ts、手机 SourceCatalog 一样。 */
class TvSourcesTest {
    @After fun reset() { tvLabels = emptyMap() }

    @Test fun namesMatchTheWeb() {
        tvLabels = mapOf("subsonic-a" to "家里的曲库")
        assertEquals("QQ 音乐", tvSourceName("subsonic-a", "QQ"))
        assertEquals("家里的曲库", tvSourceName("Subsonic-A"))
        assertEquals("我的服务器", tvSourceName("subsonic-b"))
        assertEquals("外部音频", tvSourceName("link"))
        assertEquals("在线音源", tvSourceName("online"))
        assertEquals("QQ 音乐", tvSourceName("qq"))
        assertEquals("音乐文件夹", tvSourceName("files"))
        assertEquals("", tvSourceName(""))
        assertEquals("QQ 音乐（家里的曲库）", tvSourceVia("subsonic-a", "qq"))
    }

    @Test fun onlineSourceComesFromTheKey() {
        assertEquals("subsonic-a", onlineSource("subsonic-a:x:1"))
        assertEquals("kuwo", onlineSource("online:kuwo:1"))
        assertEquals("migu", onlineSource("kuwo:1", "migu"))
        assertEquals("", onlineSource("name:歌:人"))
        assertEquals("", onlineSource("bare"))
    }

    @Test fun playedFromSaysWhereTheSongIs() {
        val stored = TvTech("FLAC", "lossless", true, origin = "server", originName = "家里的曲库", brand = "navidrome")
        assertEquals(PlayedFrom("server", brand = "navidrome", label = "家里的曲库"), playedFrom(null, "", "", stored))
        assertEquals(PlayedFrom("library"), playedFrom(null, "", "", TvTech("MP3", "high", true)))
        assertNull("还没问到音质时不写", playedFrom(null, "", "", null))
        assertNull("按歌名找的还没找到时不写", playedFrom("name:歌:人", "", "", null))
        // 换了别家代放时以实际放的为准
        assertEquals(PlayedFrom("subsonic-a", "qq"), playedFrom("kuwo:1", "kuwo", "", TvTech("MP3", "high", true, source = "subsonic-a", upstream = "qq")))
    }

    @Test fun libraryIsMarkedOnlyInMixedLists() {
        val mine = NasTrack(1, "甲", "", "", "", 0)
        val other = NasTrack(0, "乙", "", "", "", 0, online = "kuwo:1")
        assertFalse(listOf(mine).mixed()); assertFalse(listOf(other).mixed())
        assertTrue(listOf(mine, other).mixed())
    }
}
