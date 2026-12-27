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
            assertTrue(readA.originalRanks.isEmpty()) // 旧版随机存档没有原序号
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
                sampleTrack("201", "同一首的另一条"),
            )
            archive.save(
                state = PlaybackSnapshot(queue = queue, currentIndex = 2, originalRanks = listOf(1, 2, 0)),
                positionMs = 12_000L,
                playlist = null,
                recent = emptyList(),
            )
            val restored = ListeningArchive(root, "srv-1", 3L).read("http://127.0.0.1:18561")
            assertEquals(listOf("201", "201"), restored.queue.map { it.id })
            assertEquals(listOf(2, 0), restored.originalRanks)
            assertEquals(1, restored.index)
            assertEquals(12_000L, restored.positionMs)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun forgettingQueueRemovesSavedListButKeepsRecentHistory() {
        val root = Files.createTempDirectory("tf-listen-forget").toFile()
        try {
            val archive = ListeningArchive(root, "srv-1", 4L)
            val recent = listOf(HeardTrack(sampleTrack("401", "最近听过"), 1_700_000_000_000L))
            archive.save(
                state = PlaybackSnapshot(
                    queue = listOf(sampleTrack("301", "要清掉的本机列表")),
                    currentIndex = 0,
                ),
                positionMs = 12_000L,
                playlist = "pl-2",
                recent = recent,
            )
            archive.forgetQueue()
            val restarted = ListeningArchive(root, "srv-1", 4L).read("http://127.0.0.1:18561")
            assertTrue(restarted.queue.isEmpty())
            assertEquals(listOf("401"), restarted.recent.map { it.track.id })
            assertEquals(1_700_000_000_000L, restarted.recent.single().time)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun songs(vararg ids: String) = ids.map { sampleTrack(it, "歌$it") }

    private fun ListeningArchive.put(id: String, queue: List<Track>, room: Int = 2, next: List<Track>? = null, without: String? = null) =
        shelve(id, PlaybackSnapshot(queue = queue, currentIndex = queue.lastIndex, positionMs = 45_000L, playMode = PlayMode.Shuffle,
            originalRanks = queue.indices.reversed().toList()), "pl", "歌单", room, next, without)

    @Test
    fun keptListsSurviveRestartAndStayWithTheirAccount() {
        val root = Files.createTempDirectory("tf-kept").toFile()
        try {
            val base = "http://127.0.0.1:18561"
            val id = java.util.UUID.randomUUID().toString()
            ListeningArchive(root, "srv-1", 1L).put(id, songs("1", "2", "3"))
            for (other in listOf(ListeningArchive(root, "srv-1", 2L), ListeningArchive(root, "srv-2", 1L))) {
                other.readKept(base)
                assertTrue(other.kept.isEmpty())
            }
            val again = ListeningArchive(root, "srv-1", 1L).apply { readKept(base) }
            val row = again.kept.single()
            assertEquals(listOf("歌单", "3", 2, 3), listOf(row.list, row.track.id, row.index, row.total))
            val saved = again.openKept(id)
            assertEquals(listOf("1", "2", "3"), saved.queue.map { it.id })
            assertEquals(2, saved.index)
            assertEquals(45_000L, saved.positionMs)
            assertEquals(PlayMode.Shuffle, saved.mode)
            assertEquals("pl", saved.playlist)
            assertEquals(listOf(2, 1, 0), saved.originalRanks)

            again.forgetKept()
            assertTrue(again.kept.isEmpty())
            assertTrue(root.walk().none { it.name.startsWith("kept") })
        } finally { root.deleteRecursively() }
    }

    @Test
    fun keepsTheNewestAndSkipsTheSameSongs() {
        val root = Files.createTempDirectory("tf-kept-room").toFile()
        try {
            val archive = ListeningArchive(root, "srv-1", 1L)
            val ids = List(4) { java.util.UUID.randomUUID().toString() }
            archive.put(ids[0], songs("1", "2"), next = songs("2", "1"))
            assertTrue("换个顺序重新点的不算换下", archive.kept.isEmpty())
            for (i in 0..2) archive.put(ids[i], songs("$i"))
            assertEquals(listOf(ids[2], ids[1]), archive.kept.map { it.id })
            assertEquals(2, root.walk().count { it.name.startsWith("kept-") })
            archive.put(ids[3], songs("9"), room = 3)
            assertEquals(listOf(ids[3], ids[2], ids[1]), archive.kept.map { it.id })
            // 放回 ids[2]：它离开，正在用的留下
            archive.put(ids[0], songs("7"), next = songs("2"), without = ids[2])
            assertEquals(listOf(ids[0], ids[3]), archive.kept.map { it.id })
        } finally { root.deleteRecursively() }
    }

    @Test
    fun singleSongsDoNotPushOutARealList() {
        val root = Files.createTempDirectory("tf-kept-single").toFile()
        try {
            val archive = ListeningArchive(root, "srv-1", 1L)
            val id = java.util.UUID.randomUUID().toString()
            archive.put(id, songs("1", "2"))
            for (at in 3..6) archive.shelve(java.util.UUID.randomUUID().toString(),
                PlaybackSnapshot(queue = songs("$at"), currentIndex = 0), null, "", 2, songs("${at + 1}"), null)
            assertEquals(listOf(id), archive.kept.map { it.id })
        } finally { root.deleteRecursively() }
    }

    @Test
    fun playingOnNeverRewritesABigKeptList() {
        val root = Files.createTempDirectory("tf-kept-big").toFile()
        try {
            val archive = ListeningArchive(root, "srv-1", 1L)
            val id = java.util.UUID.randomUUID().toString()
            archive.put(id, List(12_000) { sampleTrack("$it", "歌$it") })
            val file = root.walk().single { it.name == "kept-$id.json" }
            assertTrue(file.setLastModified(1_000_000L))
            val queue = songs("a", "b")
            for (at in 0..1) archive.save(PlaybackSnapshot(queue = queue, currentIndex = at), 1_000L * at, null, emptyList())
            archive.put(java.util.UUID.randomUUID().toString(), queue)
            assertEquals(1_000_000L, file.lastModified())
            archive.readKept("http://127.0.0.1:18561")
            assertEquals(12_000, archive.openKept(id).queue.size)
        } finally { root.deleteRecursively() }
    }
}
