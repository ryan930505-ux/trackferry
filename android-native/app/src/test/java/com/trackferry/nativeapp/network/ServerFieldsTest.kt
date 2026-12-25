package com.trackferry.nativeapp.network

import com.trackferry.nativeapp.core.SourceCatalog
import com.trackferry.nativeapp.model.byName
import com.trackferry.nativeapp.ui.alarmChartChoices
import com.trackferry.nativeapp.ui.alarmPlaylistChoices
import com.trackferry.nativeapp.ui.calendarCheckedLabel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** 照服务器真正返回的样子写（数据虚构）：字段读错名字、来源认错，这里就过不去。 */
class ServerFieldsTest {
    @Test fun onlyLibrarySongsAreCalledLibrary() {
        assertEquals("library", ClientApiService.normalizeSourceKey(""))
        assertEquals("library", ClientApiService.normalizeSourceKey("曲库"))
        assertEquals("folder", ClientApiService.normalizeSourceKey("files"))
        assertEquals("link", ClientApiService.normalizeSourceKey("link"))
        assertEquals("online", ClientApiService.normalizeSourceKey("name"))
        assertEquals("newplatform", ClientApiService.normalizeSourceKey("newplatform"))
        assertEquals("library", SourceCatalog.sourceKeyOf(""))
        assertEquals("kuwo", SourceCatalog.sourceKeyOf("kuwo:1"))
        assertEquals("online", SourceCatalog.sourceKeyOf("name:歌\t人"))
    }

    @Test fun chartSongFoundByNameIsNotLibrary() {
        val body = """{"name":"热歌榜","platform":"qq","key":"26","entries":[
            {"ref":"a","title":"甲","artist":"某人","state":"online","key":"name:甲\t某人","by_name":true},
            {"ref":"b","title":"乙","artist":"某人","state":"library","track":{"id":7,"title":"乙","artist":"某人","duration_ms":1000}},
            {"ref":"c","title":"丙","artist":"某人","state":"online","key":"subsonic-a:x","source":"subsonic-a","origin":"qq"}]}"""
        val items = ClientApiService.parseChartsJson(body, "qq").single().items
        assertEquals(listOf("online", "library", "subsonic-a"), items.map { it.track.sourceKey })
        assertTrue(items[0].track.byName)
        assertFalse(items[2].track.byName)
    }

    @Test fun alarmChoicesUseTheRealNames() {
        assertEquals(listOf("l1" to "晨跑（12 首）"),
            alarmPlaylistChoices(JSONObject("""{"playlists":[{"guid":"l1","name":"晨跑","trackCount":12}]}""")))
        assertEquals(listOf("netease:100" to "网易云 · 热歌榜"),
            alarmChartChoices(JSONObject("""{"platforms":[{"key":"netease","name":"网易云","charts":[{"platform":"netease","key":"100","title":"热歌榜"}]}]}""")))
    }

    @Test fun calendarTimeIsLocal() {
        assertEquals("03/16 01:20", calendarCheckedLabel("2026-03-15T17:20:00Z", ZoneId.of("Asia/Shanghai")))
        assertEquals("", calendarCheckedLabel(""))
    }
}
