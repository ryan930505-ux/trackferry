package com.trackferry.nativeapp.data

import com.trackferry.nativeapp.core.EqPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SandboxAndEqTest {

    @Test
    fun eqPresetsCoverEightProfilesAndTenBands() {
        assertTrue(EqPresets.presets.size >= 8)
        val ids = EqPresets.presets.map { it.id }.toSet()
        listOf("flat", "pop", "rock", "vocal", "classical", "electronic", "bass", "stereo").forEach { required ->
            assertTrue("missing official preset: $required", required in ids)
        }
        EqPresets.presets.forEach { preset ->
            assertEquals(10, preset.gainsDb.size)
            val bands = EqPresets.toBands(preset.gainsDb)
            assertEquals(10, bands.size)
            assertTrue(bands.all { it.gainDb in -12f..12f })
        }
    }

    @Test
    fun sandboxRepositorySupportsPlaylistCrudSaveChartAndPlayHistory() = kotlinx.coroutines.runBlocking {
        val repo = SandboxRepository()
        val initialPlaylistCount = repo.library.value.playlists.size

        // 新建歌单 + 加曲 + 移除曲目 + 删除歌单
        val created = repo.createPlaylist("深夜测试单", "用于验证增删改")
        assertEquals(initialPlaylistCount + 1, repo.library.value.playlists.size)
        assertEquals("深夜测试单", created.name)

        repo.addTrackToPlaylist(created.id, "tf-01")
        repo.addTrackToPlaylist(created.id, "tf-02")
        val afterAdd = repo.library.value.playlists.first { it.id == created.id }
        assertEquals(listOf("tf-01", "tf-02"), afterAdd.trackIds)

        repo.removeTrackFromPlaylist(created.id, "tf-01")
        val afterRemove = repo.library.value.playlists.first { it.id == created.id }
        assertEquals(listOf("tf-02"), afterRemove.trackIds)

        repo.deletePlaylist(created.id)
        assertEquals(initialPlaylistCount, repo.library.value.playlists.size)

        // 榜单转存为歌单
        val saved = repo.saveChartAsPlaylist("网易云", "飙升榜")
        assertNotNull(saved)
        assertEquals(8, saved!!.trackIds.size)
        assertTrue(saved.name.contains("飙升榜"))
        assertEquals(initialPlaylistCount + 1, repo.library.value.playlists.size)

        // 点歌 / 播放历史记录
        val track = repo.getTrack("tf-12")!!
        repo.recordPlayHistory(track, "客厅小爱 Pro")
        val topHistory = repo.playHistory.value.first()
        assertEquals("tf-12", topHistory.trackId)
        assertEquals("客厅小爱 Pro", topHistory.outputName)
    }
}
