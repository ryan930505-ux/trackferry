package com.trackferry.tv

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.view.KeyEvent
import androidx.media3.common.Player
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], manifest = Config.NONE, qualifiers = "finger")
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackServiceTest {
    private fun start(touch: Boolean, on: Boolean, check: PlaybackService.(MediaSession) -> Unit = {}) {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, touch)
        // 同一个进程里入口一旦显示就不会再隐藏。每次模拟冷启动。
        (CarMode.offered as MutableStateFlow).value = false
        app.getSharedPreferences("car", 0).edit().putBoolean("on", on).putString("keep", CarKeep.Off.key).apply()
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            val controller = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                app.packageName, 1, 1, 1, 1, true, Bundle.EMPTY, false)
            val session = requireNotNull(service.get().onGetSession(controller))
            assertTrue(session.player is ExoPlayer)
            assertEquals(touch, CarMode.offered.value)
            assertEquals(on, CarMode.on.value)
            service.get().check(session)
        } finally {
            service.destroy()
            CarMode.choose(app, false)
            CarStore.release()
        }
    }

    @Test fun ordinaryTvCreatesNoCarStorageOrKeeperAndSendsNoTraffic() {
        val app = RuntimeEnvironment.getApplication()
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val fake = okhttp3.OkHttpClient.Builder().addInterceptor {
            requests.incrementAndGet()
            throw java.io.IOException("不应请求")
        }.build()
        val server = Server(checkNotNull(serverAddress("music.example.com")), "家", "a", true)
        NasPlayback.connection = NasConnection(TvLink(server, "test"), fake)
        try {
            start(touch = true, on = false) {
                shadowOf(Looper.getMainLooper()).idleFor(5, java.util.concurrent.TimeUnit.SECONDS)
                assertTrue(app.noBackupFilesDir.list().orEmpty().none { it.startsWith("car_") })
                assertNull(shadowOf(app).nextStartedService)
                assertEquals(0, requests.get())
            }
        } finally { NasPlayback.connection = null }
    }

    @Test fun dataSyncStartsOnlyWhenVisibleAndTimeoutReleasesWakeLock() {
        val app = RuntimeEnvironment.getApplication()
        CarMode.choose(app, CarKeep.Off)
        CarMode.choose(app, true)
        val controller = Robolectric.buildService(CarKeepService::class.java).create()
        try {
            CarKeepService.update(app, true, true)
            assertNull(shadowOf(app).nextStartedService)
            NasPlayback.visible = true
            CarKeepService.update(app, true, true)
            val intent = shadowOf(app).nextStartedService
            assertEquals(CarKeepService::class.java.name, intent.component?.className)
            val service = controller.get()
            service.onStartCommand(intent, 0, 1)
            assertEquals(PlaybackService::class.java.name, shadowOf(app).nextStartedService.component?.className)
            val lock = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()
            assertTrue(lock.isHeld)
            service.onTimeout(1, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            assertFalse(lock.isHeld)
            CarKeepService.update(app, true, true)
            assertNull(shadowOf(app).nextStartedService)
            CarKeepService.opened()
            CarKeepService.update(app, true, true)
            assertNotNull(shadowOf(app).nextStartedService)
        } finally {
            CarKeepService.update(app, false, false)
            CarKeepService.opened()
            NasPlayback.visible = false
            CarMode.choose(app, false)
            controller.destroy()
        }
    }

    @Test fun restartRestoresLocalPositionAndOnlyResumesIfPlaying() {
        val app = RuntimeEnvironment.getApplication()
        val requested = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val fake = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath.substringAfterLast('/')
            requested.add(path)
            val audio = path == "audio"
            val bytes = if (audio) ByteArray(160044) else "{}".toByteArray()
            if (audio) java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(bytes.size - 8); put("WAVEfmt ".toByteArray())
                putInt(16); putShort(1); putShort(1); putInt(8000); putInt(16000)
                putShort(2); putShort(16); put("data".toByteArray()); putInt(bytes.size - 44)
            }
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .message("OK").code(200).header("Content-Length", bytes.size.toString())
                .body(bytes.toResponseBody((if (audio) "audio/wav" else "application/json").toMediaType())).build()
        }.build()
        val server = Server(checkNotNull(serverAddress("music.example.com")), "家", "a", true)
        NasPlayback.connection = NasConnection(TvLink(server, "test"), fake)
        val song = NasTrack(42, "路上", "", "", "abc", 10000)
        CarMode.choose(app, CarKeep.Off)
        CarMode.choose(app, true)
        runBlocking(Dispatchers.IO) {
            CarKeeper.select(app, song)
            CarStore.describe(song)
            CarStore.writer(song.id, 192)!!.cache()
            CarStore.release()
        }
        fun restored(player: Player) {
            waitForQueue(player)
            assertEquals(2345L, player.currentPosition)
        }
        try {
            start(true, true) {
                assertTrue(PlaybackService.playCatalog!!.invoke(listOf(song), 0, false, null, 2345))
            }
            start(true, true) { session ->
                restored(session.player)
                assertTrue(session.player.playWhenReady)
                session.player.pause()
            }
            start(true, true) { session ->
                restored(session.player)
                assertFalse(session.player.playWhenReady)
            }
            assertFalse("存过的列表不应等待服务器", "resolve" in requested)
            assertEquals(1, requested.count { it == "audio" })
        } finally { NasPlayback.connection = null }
    }

    @Test fun idleWhileWaitingForNetworkStillResumesAfterRestart() {
        val server = Server(checkNotNull(serverAddress("music.example.com")), "家", "a", true)
        val fake = okhttp3.OkHttpClient.Builder().addInterceptor { throw java.io.IOException("断网") }.build()
        NasPlayback.connection = NasConnection(TvLink(server, "test"), fake)
        try {
            start(true, true) { session ->
                val player = session.player
                player.setMediaItem(NasTrack(42, "路上", "", "", "", 10000).mediaItem(true), 2345)
                player.play()
                CarNet.lost()
                player.stop()
                assertTrue(player.playWhenReady)
                assertEquals(Player.STATE_IDLE, player.playbackState)
            }
            CarNet.lost()
            start(true, true) { session ->
                waitForQueue(session.player)
                assertTrue(session.player.playWhenReady)
                assertEquals(2345L, session.player.currentPosition)
            }
        } finally { NasPlayback.connection = null; CarNet.reset() }
    }

    @Test fun pausedPairingOverridesPreviousPlayersIntent() {
        val app = RuntimeEnvironment.getApplication()
        val server = Server(checkNotNull(serverAddress("music.example.com")), "家", "a", true)
        val fake = okhttp3.OkHttpClient.Builder().addInterceptor { throw java.io.IOException("断网") }.build()
        app.getSharedPreferences("tv_playback", 0).edit().putString("a",
            """{"revision":"saved","car_playing":false,"queue":[{"id":42}]}""").apply()
        try {
            start(true, true) { session ->
                session.player.play()
                CarNet.lost()
                NasPlayback.connection = NasConnection(TvLink(server, "test"), fake)
                waitForQueue(session.player)
                assertFalse(session.player.playWhenReady)
            }
        } finally { NasPlayback.connection = null; CarNet.reset() }
    }

    @Test fun stoppingAnEndedQueueDoesNotSaveAPlayingSnapshot() {
        val server = Server(checkNotNull(serverAddress("music.example.com")), "家", "a", true)
        val fake = okhttp3.OkHttpClient.Builder().addInterceptor { throw java.io.IOException("断网") }.build()
        NasPlayback.connection = NasConnection(TvLink(server, "test"), fake)
        try {
            start(true, true) { session ->
                val player = session.player
                val song = NasTrack(42, "路上", "", "", "", 10000)
                player.setMediaItems(listOf(song.mediaItem(true), song.copy(id = 43).mediaItem(true)), 1, 0)
                player.play()
                player.prepare()
                player.removeMediaItem(1)
                assertEquals(Player.STATE_ENDED, player.playbackState)
                player.stop()
                assertEquals(Player.STATE_IDLE, player.playbackState)
            }
            CarNet.lost()
            start(true, true) { session ->
                waitForQueue(session.player)
                assertFalse(session.player.playWhenReady)
            }
        } finally { NasPlayback.connection = null; CarNet.reset() }
    }

    private fun withController(context: Context, session: MediaSession, check: (MediaController) -> Unit) {
        val future = MediaController.Builder(context, session.token).buildAsync()
        val main = shadowOf(Looper.getMainLooper())
        try {
            for (i in 1..100) { main.idle(); if (future.isDone) break; Thread.sleep(5) }
            check(future.get(1, java.util.concurrent.TimeUnit.SECONDS))
        } finally { MediaController.releaseFuture(future) }
    }

    @Test fun appControllerStopsAndClearsWithoutLeavingPlayIntent() = start(true, true) { session ->
        withController(this, session) { controller ->
            val main = shadowOf(Looper.getMainLooper())
            val player = session.player
            player.setMediaItem(MediaItem.fromUri("asset:///song"))
            player.play()
            main.idle()
            controller.stop()
            controller.clearMediaItems()
            main.idle()
            assertEquals(0, player.mediaItemCount)
            assertFalse(player.playWhenReady)
        }
    }

    private fun PlaybackService.externalStop(session: MediaSession) {
        // 在测试系统里注册另一个受信任的包，让停止命令走真实的 MediaSession。
        val remote = object : ContextWrapper(this) {
            override fun getPackageName() = "com.example.wheel"
        }
        shadowOf(packageManager).installPackage(PackageInfo().apply {
            packageName = remote.packageName
            applicationInfo = ApplicationInfo().apply {
                packageName = remote.packageName
                uid = android.os.Process.myUid()
            }
        })
        withController(remote, session) { controller ->
            assertTrue(session.connectedControllers.any { it.packageName == remote.packageName })
            assertTrue(controller.isCommandAvailable(Player.COMMAND_STOP))
            assertTrue(session.player.playWhenReady)
            controller.stop()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(Player.STATE_IDLE, session.player.playbackState)
        }
    }

    @Test fun externalStopStaysSilentAfterRestart() {
        val server = Server(checkNotNull(serverAddress("music.example.com")), "家", "a", true)
        val fake = okhttp3.OkHttpClient.Builder().addInterceptor { throw java.io.IOException("断网") }.build()
        NasPlayback.connection = NasConnection(TvLink(server, "test"), fake)
        try {
            start(true, true) { session ->
                val player = session.player
                player.setMediaItem(NasTrack(42, "路上", "", "", "", 10000).mediaItem(true), 2345)
                player.play()
                externalStop(session)
                assertFalse(player.playWhenReady)
            }
            CarNet.lost()
            start(true, true) { session ->
                waitForQueue(session.player)
                assertEquals(2345L, session.player.currentPosition)
                assertFalse(session.player.playWhenReady)
            }
        } finally { NasPlayback.connection = null; CarNet.reset() }
    }

    @Test fun externalStopOnOrdinaryTvKeepsPlayerBehavior() = start(false, false) { session ->
        session.player.setMediaItem(MediaItem.fromUri("asset:///song"))
        session.player.play()
        externalStop(session)
        assertTrue(session.player.playWhenReady)
    }

    @Test fun pauseWhileQueueIsStillResolvingOverridesSavedPlaybackIntent() {
        val app = RuntimeEnvironment.getApplication()
        val server = Server(checkNotNull(serverAddress("music.example.com")), "家", "a", true)
        val fake = okhttp3.OkHttpClient.Builder().addInterceptor { throw java.io.IOException("断网") }.build()
        NasPlayback.connection = NasConnection(TvLink(server, "test"), fake)
        app.getSharedPreferences("tv_playback", 0).edit().putString("a",
            """{"revision":"saved","car_playing":true,"queue":[{"id":42}]}""").apply()
        CarNet.lost()
        try {
            start(true, true) { session ->
                assertEquals(0, session.player.mediaItemCount)
                session.player.pause()
                waitForQueue(session.player)
                assertFalse(session.player.playWhenReady)
            }
        } finally { NasPlayback.connection = null; CarNet.reset() }
    }

    private fun waitForQueue(player: Player) {
        for (i in 1..200) {
            shadowOf(Looper.getMainLooper()).idleFor(20, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (player.currentMediaItem != null) break
            Thread.sleep(5)
        }
        assertEquals("42", player.currentMediaItem?.identity)
    }

    @Test fun hiddenEntryCanBeUnlockedWhileRunning() = start(touch = false, on = false) { session ->
        val original = session.player
        original.setMediaItem(MediaItem.fromUri("asset:///song"), 1234)
        CarMode.offer()
        CarMode.choose(RuntimeEnvironment.getApplication(), true)
        shadowOf(Looper.getMainLooper()).idle()
        assertNotSame(original, session.player)
        assertEquals(1234L, session.player.currentPosition)
    }

    @Test fun touchWithCarModeOffKeepsPlayerAcrossSwitches() = start(touch = true, on = false) { session ->
        val original = session.player
        original.setMediaItem(MediaItem.fromUri("asset:///song"), 1234)
        for (on in listOf(true, false)) {
            CarMode.choose(RuntimeEnvironment.getApplication(), on)
            shadowOf(Looper.getMainLooper()).idle()
            assertSame(original, session.player)
            assertEquals(1234L, session.player.currentPosition)
        }
    }

    @Test fun switchAfterEndStopsWithoutStartingAgain() = start(touch = true, on = true) { session ->
        val player = session.player
        player.setMediaItems(listOf(MediaItem.fromUri("asset:///one"), MediaItem.fromUri("asset:///two")), 1, 0)
        player.play()
        player.prepare()
        player.removeMediaItem(1) // 移除最后一首正在加载的歌，真实播放器进入 ENDED，队列仍有歌
        assertEquals(Player.STATE_ENDED, player.playbackState)
        assertTrue(player.playWhenReady)
        CarMode.choose(RuntimeEnvironment.getApplication(), false)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertFalse(player.playWhenReady)
        assertEquals(1, player.mediaItemCount)
        player.prepare()
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        assertFalse(player.playWhenReady)
    }

    @Test fun legacyMediaTogglePausesAnOfflineWait() = start(touch = true, on = true) { session ->
        val player = session.player
        player.setMediaItem(MediaItem.fromUri("asset:///song"))
        player.play()
        CarNet.lost()
        CarNet.stuck(true)
        // Robolectric 不分发平台按键。直接把旧控制器的事件交给服务回调和 Media3 的默认处理。
        val remote = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            packageName, 1, applicationInfo.uid, 0, 0, true, Bundle.EMPTY, false)
        val event = Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT,
            KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        if (!Controls().onMediaButtonEvent(session, remote, event)) androidx.media3.common.util.Util.handlePlayPauseButtonAction(player)
        assertFalse(player.playWhenReady)
        assertEquals(Player.STATE_IDLE, player.playbackState)
    }

    @Test fun notificationTogglePausesAnOfflineWait() = start(touch = true, on = true) { session ->
        val player = session.player
        player.setMediaItem(MediaItem.fromUri("asset:///song"))
        for (code in listOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK)) {
            player.play()
            CarNet.lost()
            CarNet.stuck(true)
            onStartCommand(Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT,
                KeyEvent(KeyEvent.ACTION_DOWN, code)), 0, 1)
            shadowOf(Looper.getMainLooper()).idleFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            assertFalse(player.playWhenReady)
            assertEquals(Player.STATE_IDLE, player.playbackState)
        }
    }

    @Test fun touchWithCarModeOn() = start(touch = true, on = true)

    @Test fun forwardsEveryCurrentLoadControlMethod() {
        for (method in LoadControl::class.java.methods) {
            if (method.isAnnotationPresent(java.lang.Deprecated::class.java)) continue
            ModeLoadControl::class.java.getDeclaredMethod(method.name, *method.parameterTypes)
        }
    }
}
