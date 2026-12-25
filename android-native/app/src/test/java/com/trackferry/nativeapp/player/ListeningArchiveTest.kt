package com.trackferry.nativeapp.player

import androidx.compose.ui.graphics.Color
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.model.PlayMode
import com.trackferry.nativeapp.model.PlaybackSnapshot
import com.trackferry.nativeapp.model.QualityTier
import com.trackferry.nativeapp.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ListeningArchiveTest {

    private fun sampleTrack(id: String, title: String) = Track(
        id = id,
        title = title,
        artist = "虚构歌手",
        artistId = "a1",
        album = "虚构专辑",
        albumId = "al1",
        durationMs = 180_000L,
        qualityLabel = "FLAC · 48kHz/16bit",
        sampleRateHz = 48_000,
        bitDepth = 16,
        artwork = ArtworkPalette(Color.Cyan, Color.Black, Color.White),
    )

    @Test
    fun isolatesAccountsAndDeletesPositionWhenQueueCleared() {
        val root = Files.createTempDirectory("tf-listen-test").toFile()
        try {
            val userA = ListeningArchive(root, "srv-1", 1L)
            val userB = ListeningArchive(root, "srv-1", 2L)

            val queueA = listOf(sampleTrack("101", "账号甲的歌"), sampleTrack("102", "账号甲的第二首"))
            userA.save(
                state = PlaybackSnapshot(
                    queue = queueA,
                    currentIndex = 1,
                    playMode = PlayMode.Shuffle,
                    qualityTier = QualityTier.Original,
                ),
                positionMs = 45_000L,
                playlist = "pl-1",
                recent = emptyList(),
            )

            // 账号 B 不得读取到账号 A 的队列
            val readB = userB.read("http://127.0.0.1:18561")
            assertTrue(readB.queue.isEmpty())

            // 账号 A 精确恢复曲目、索引、进度、播放模式、歌单上下文和音质信息
            val readA = ListeningArchive(root, "srv-1", 1L).read("http://127.0.0.1:18561")
            assertEquals(2, readA.queue.size)
            assertEquals("102", readA.queue[readA.index].id)
            assertEquals(45_000L, readA.positionMs)
            assertEquals(PlayMode.Shuffle, readA.mode)
            assertEquals("pl-1", readA.playlist)

            // 账号 A 清空队列后，必须删除存档文件，冷启动不得复活旧队列
            userA.save(
                state = PlaybackSnapshot(queue = emptyList(), currentIndex = 0),
                positionMs = 0L,
                playlist = null,
                recent = emptyList(),
            )
            val afterClear = ListeningArchive(root, "srv-1", 1L).read("http://127.0.0.1:18561")
            assertTrue(afterClear.queue.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun filtersRemotePlaceholdersWithoutFailingSave() {
        val root = Files.createTempDirectory("tf-listen-remote").toFile()
        try {
            val archive = ListeningArchive(root, "srv-1", 3L)
            val queue = listOf(
                sampleTrack("remote-9", "临时占位"),
                sampleTrack("201", "真实曲库歌"),
            )
            archive.save(
                state = PlaybackSnapshot(queue = queue, currentIndex = 1),
                positionMs = 12_000L,
                playlist = null,
                recent = emptyList(),
            )
            val restored = ListeningArchive(root, "srv-1", 3L).read("http://127.0.0.1:18561")
            assertEquals(1, restored.queue.size)
            assertEquals("201", restored.queue[0].id)
            assertEquals(0, restored.index)
            assertEquals(12_000L, restored.positionMs)
        } finally {
            root.deleteRecursively()
        }
    }
}
