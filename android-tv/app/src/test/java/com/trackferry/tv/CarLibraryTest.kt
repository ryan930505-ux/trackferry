package com.trackferry.tv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], manifest = Config.NONE)
class CarLibraryTest {
    @Test fun largeListsRetainMissingSourcesAndShareTasksAcrossPairings() = runBlocking(Dispatchers.IO) {
        val app = RuntimeEnvironment.getApplication()
        val link = TvLink(Server("https://music.example.com/".toHttpUrl(), "家", "a", true), "first")
        CarMode.choose(app, CarKeep.Half)
        CarMode.choose(app, true)
        val songs = (1L..5000L).map { NasTrack(it, "歌$it", "歌手", "专辑", "abc", 120000, "cover") }
        val key = KeepKey.of(Collection("歌手", "artist", name = "歌手"))
        val id = carOwner("a", "first")
        try {
            CarLibrary.open(app, link)
            val queue = ListeningQueue(listOf(songs[0].copy(id = 0, online = "online")) + songs, "p", ordered = true, resumeIndex = 2, resumePosition = 5000)
            assertEquals(1, CarLibrary.select(id, key, "歌手", "", queue, 320))
            assertEquals(1, CarLibrary.lists(id).single().resumeIndex)
            val before = CarLibrary.lists(id).single()
            CarLibrary.select(id, key, "歌手", "", ListeningQueue(emptyList()), 192)
            val retained = CarLibrary.lists(id).single()
            assertEquals(before.ids, retained.ids)
            assertEquals(before.resumeIndex, retained.resumeIndex)
            assertEquals(before.resumePosition, retained.resumePosition)
            assertEquals(before.ordered, retained.ordered)
            assertEquals(before.playlist, retained.playlist)
            CarLibrary.select(id, KeepKey.song(1), "歌1", "", ListeningQueue(songs.take(1)), 0)
            CarLibrary.select(id, key, "歌手", "", ListeningQueue(listOf(songs[0].copy(id = 5001))), 192)
            CarLibrary.close()
            val paired = link.copy(token = "second")
            CarLibrary.open(app, paired)
            assertEquals(id, CarLibrary.owner(paired))
            val tasks = CarLibrary.tasks(id)
            assertEquals(5001, tasks.size)
            assertEquals(320, tasks.getValue(1).kbps)
            assertEquals(192, tasks.getValue(5001).kbps)
            assertEquals(songs.last(), tasks.getValue(5000).song)
            CarLibrary.remove(id, key)
            assertEquals(setOf(1L), CarLibrary.kept(id))
            assertEquals(setOf(1L), CarLibrary.tasks(id).keys)
        } finally {
            CarLibrary.close()
            CarMode.choose(app, false)
        }
    }
}
