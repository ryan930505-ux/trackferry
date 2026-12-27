package com.trackferry.tv

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** MV 打开途中，放歌的是真的 ExoPlayer。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class MvSongWatchTest {
    private class Video : MvVideo {
        override var on = false
        override val position = 0L
        override fun seek(ms: Long) {}
        override fun sleep() {}
        override fun wake() {}
        override fun release() {}
    }
    private object Can : MvCan {
        override fun picture(mime: String, width: Int, height: Int) = true
        override fun sound(mime: String) = true
    }

    private val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
    private val reply = CompletableDeferred<List<MvItem>>()
    private val video = Video()
    private val show = MvShow(MvSong(1, "夜航船", "雾港乐队"), TvMvDeck { player }, Can, CoroutineScope(Dispatchers.Unconfined),
        { reply.await() }, { _, _, _ -> video }, {})

    @After fun stop() = player.release()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun load() {
        // 文件不存在，准备以后就是出错停着、还想接着放的样子
        player.setMediaItem(MediaItem.Builder().setMediaId("1").setUri("file:///no/such/song.mp3").build())
        player.play()
        idle()
    }
    private fun open() { show.start(); player.addListener(MvSongWatch(show)) }
    private fun arrive() { reply.complete(listOf(MvItem(1, "x", "mp4", "h264", "aac", 1920, 1080, 240_000))); idle() }

    @Test fun aPauseSentToTheSongWhileOpeningKeepsTheMvQuiet() {
        load()
        open()
        player.pause() // 蓝牙、方向盘走歌的会话，到这里只看得到播放意愿变了
        idle()
        arrive()
        assertEquals(MvPhase.On, show.phase)
        assertFalse("歌停了，MV 也不能自己出声", video.on || show.on)
        show.close()
        idle()
        assertFalse(player.playWhenReady)
    }

    @Test fun theMvStoppingTheSongIsNotAPauseByTheUser() {
        load()
        open()
        arrive()
        assertFalse(player.playWhenReady)
        assertTrue(video.on && show.on)
        show.close()
        assertTrue("关掉后歌接着放", player.playWhenReady)
    }

    @Test fun playingAgainRightAfterAPauseWhileOpeningStillPlays() {
        load()
        open()
        show.hold(false)
        show.hold(true)
        idle()
        arrive()
        assertTrue(video.on)
    }

    @Test fun pausingWhileOpeningAlsoStopsASongWaitingForTheNetwork() {
        load()
        player.prepare()
        val end = System.nanoTime() + 10_000_000_000L
        while (player.playerError == null) { assertTrue("没出错", System.nanoTime() < end); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)); Thread.sleep(5) }
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertTrue("还想接着放", player.playWhenReady)
        open()
        show.hold(false)
        assertFalse("连上以后不能自己响", player.playWhenReady)
        reply.completeExceptionally(java.io.IOException("断了"))
        idle()
        show.close()
        assertFalse(player.playWhenReady)
    }
}
