package com.trackferry.nativeapp.player

import android.app.Application
import android.content.ComponentName
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.core.TfCoreBridge
import com.trackferry.nativeapp.data.AudioCacheManager
import com.trackferry.nativeapp.data.InMemoryCacheIndexStore
import com.trackferry.nativeapp.data.NetworkRepository
import com.trackferry.nativeapp.data.SandboxAudioGenerator
import com.trackferry.nativeapp.model.ClientMeInfo
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.PlayMode
import com.trackferry.nativeapp.model.ServerConfig
import com.trackferry.nativeapp.network.ClientApiService
import com.trackferry.nativeapp.network.RouteSelector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.ConnectException
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LocalHandoffTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val me = ClientMeInfo(serverId = "demo")
    private val base = "http://127.0.0.1:1"
    private val writes = ConcurrentLinkedQueue<JSONObject>()
    private val handoffs = ConcurrentLinkedQueue<JSONObject>()
    @Volatile private var tvPhase = "playing"
    /** 关着时 missing 一直取不到流，打开才报错。 */
    @Volatile private var fetching = CountDownLatch(0)
    /** 关着时 POST handoff 暂停等待，模拟目标音箱/电视确认过程。 */
    @Volatile private var handoffGate = CountDownLatch(0)
    @Volatile private var handoffSent = CountDownLatch(0)
    private val api = ClientApiService(OkHttpClient.Builder().addInterceptor { chain ->
        val body = when (chain.request().url.pathSegments.last()) {
            "outputs" -> """{"tvs":[{"id":"tv","online":true}],"speakers":[{"id":"speaker","online":true}]}"""
            "commands", "progress", "control" -> {
                if (chain.request().method == "GET") """{"state":"playing"}""" else {
                    val buffer = Buffer().also { chain.request().body!!.writeTo(it) }
                    writes.add(JSONObject(buffer.readUtf8()))
                    """{"confirmed":true}"""
                }
            }
            "snapshot" -> """{"playback":{"count":2,"index":0,"position_ms":81000,"phase":"$tvPhase",
                "mode":"loop","playlist_id":"tv-list","revision":"r"},
                "items":[{"id":99,"duration_ms":180000},{"id":98,"duration_ms":180000}]}"""
            "handoff" -> {
                if (chain.request().method == "GET") """{"run_id":5,"index":0,"position_ms":81000,"mode":"loop",
                    "items":[{"id":99},{"id":98}],"tracks":[{"id":99,"duration_ms":180000},{"id":98,"duration_ms":180000}]}"""
                else {
                    val buffer = Buffer().also { chain.request().body!!.writeTo(it) }
                    handoffs.add(JSONObject(buffer.readUtf8()))
                    handoffSent.countDown()
                    handoffGate.await()
                    """{"confirmed":true}"""
                }
            }
            else -> """{"confirmed":true}"""
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody()).build()
    }.build())
    // 不启动后台实时流，电视快照和命令全部在本地应答。
    private val repository = NetworkRepository(context, api, RouteSelector(api),
        { ServerConfig(lanUrl = base, deviceToken = "demo") }, scope = CoroutineScope(Job().apply { cancel() }))

    private fun controller() = PlaybackController(context, PlaybackStore(), AudioDspController(), repository,
        SandboxAudioGenerator(context.cacheDir))

    // 静音源由 ExoPlayer 自己计时，保留真实的准备、播完、清空和错误回调。
    private fun player(): ExoPlayer {
        shadowOf(context).declareComponentUnbindable(ComponentName(context, TrackFerryPlaybackService::class.java))
        val offline = OkHttpClient.Builder().addInterceptor { fetching.await(); throw ConnectException() }.build()
        val network = DefaultMediaSourceFactory(OkHttpDataSource.Factory(offline))
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(0))
        val sources = object : MediaSource.Factory by network {
            override fun createMediaSource(mediaItem: MediaItem): MediaSource {
                if (mediaItem.localConfiguration?.uri?.lastPathSegment == "missing") return network.createMediaSource(mediaItem)
                val short = mediaItem.localConfiguration?.uri?.lastPathSegment == "short"
                return SilenceMediaSource(if (short) 10_000_000L else 200_000_000L).apply { updateMediaItem(mediaItem) }
            }
        }
        return ExoPlayer.Builder(context).setMediaSourceFactory(sources).build().apply {
            trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        }
    }

    private suspend fun waitForPlayer(done: () -> Boolean) = withTimeout(5_000L) {
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            delay(2)
        }
    }

    private fun withSession(test: suspend (PlaybackController, Player) -> Unit) = runBlocking {
        val app = context as TrackFerryApp
        val original = app.playbackController
        val phone = PlaybackController(app, app.playbackStore, AudioDspController(), repository,
            SandboxAudioGenerator(app.cacheDir))
        phone.attachExternalPlayer(player())
        val field = TrackFerryApp::class.java.getDeclaredField("playbackController").apply { isAccessible = true }
        field.set(app, phone)
        val service = Robolectric.buildService(TrackFerryPlaybackService::class.java).create()
        try {
            val info = MediaSession.ControllerInfo.createTestOnlyControllerInfo(app.packageName, 1, 1, 1, 1, true, Bundle.EMPTY, false)
            test(phone, service.get().onGetSession(info)!!.player)
        } finally {
            service.destroy()
            field.set(app, original)
            phone.release()
        }
    }

    @Test @Config(application = TrackFerryApp::class)
    fun sessionStopWhileBufferingWaitsForPlayToRestart() = withSession { phone, session ->
        phone.playQueue(listOf(FakeMvHost.track("11").copy(streamUrl = "$base/song")))
        assertEquals(Player.STATE_BUFFERING, session.playbackState)
        assertTrue(session.playWhenReady)
        session.stop()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        assertEquals(Player.STATE_IDLE, session.playbackState)
        assertFalse(session.playWhenReady)
        assertFalse(phone.store.state.value.isPlaying)
        assertFalse(phone.store.state.value.isBuffering)

        session.play()
        waitForPlayer { session.isPlaying }
        assertEquals("11", session.currentMediaItem?.mediaId)
        assertTrue(phone.store.state.value.isPlaying)
    }

    @Test @Config(application = TrackFerryApp::class)
    fun sessionStopCancelsPendingLoadBeforePlayerStarts() = withSession { phone, session ->
        repository.updateSimulation { it.copy(slowNetworkMs = 500L) }
        phone.playQueue(listOf(FakeMvHost.track("11").copy(streamUrl = "$base/song")))
        assertTrue(phone.store.state.value.isBuffering)
        session.stop()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals(0, session.mediaItemCount)
        assertFalse(phone.store.state.value.isPlaying)
        assertFalse(phone.store.state.value.isBuffering)
    }

    @Test @Config(application = TrackFerryApp::class)
    fun sessionStopLeavesSpeakerPlayingButPauseStillControlsIt() = withSession { phone, session ->
        repository.refreshOutputs().getOrThrow()
        phone.selectOutputForControl("speaker")
        waitForPlayer { phone.store.state.value.isPlaying }
        session.stop()
        assertTrue(phone.store.state.value.isPlaying)
        assertTrue(writes.isEmpty())

        session.pause()
        waitForPlayer { writes.isNotEmpty() }
        assertEquals(listOf("pause"), writes.map { it.getString("action") })
    }

    @Test @Config(application = TrackFerryApp::class)
    fun localReplayWhileViewingTvReturnsToThePhoneAndPlaysThatSong() = withSession { phone, session ->
        repository.refreshOutputs().getOrThrow()
        val store = phone.store
        store.setQueue(listOf(FakeMvHost.track("11"), FakeMvHost.track("12")), 1, false)
        phone.selectOutputForControl("tv")
        waitForPlayer { store.state.value.currentTrack?.id == "99" }
        phone.replayLocal(FakeMvHost.track("17").copy(streamUrl = "$base/replay"))
        waitForPlayer { session.isPlaying }
        assertEquals("local", store.state.value.outputTargetId)
        assertEquals("17", store.state.value.currentTrack?.id)
        assertEquals("17", session.currentMediaItem?.mediaId)
        assertTrue(store.state.value.queue.none { it.id == "11" || it.id == "12" })
        phone.togglePlayPause()
        waitForPlayer { !session.playWhenReady }
        assertFalse(store.state.value.isPlaying)

        phone.selectOutputForControl("tv")
        waitForPlayer { store.state.value.currentTrack?.id == "99" }
        phone.replayLocal(FakeMvHost.track("18").copy(streamUrl = "$base/missing"))
        waitForPlayer { session.playerError != null }
        phone.routeStillLost() // 重新选线路后仍连不上
        waitForPlayer { store.state.value.notice?.failed == true }
        assertEquals("local", store.state.value.outputTargetId)
        assertEquals("18", store.state.value.currentTrack?.id)
        assertFalse(store.state.value.isPlaying)
        assertFalse(store.state.value.isBuffering)
        assertTrue(writes.isEmpty() && handoffs.isEmpty())
    }

    @Test fun removingCurrentReloadsItsSuccessorAndPreservesPause() = runBlocking {
        val phone = controller()
        val exo = player()
        phone.attachExternalPlayer(exo)
        try {
            val songs = (11..14).map { FakeMvHost.track(it.toString()).copy(streamUrl = "$base/song") }
            phone.playQueue(songs, startFromMs = 23_000L)
            waitForPlayer { exo.isPlaying }
            phone.removeQueueItem(0)
            assertEquals("12", exo.currentMediaItem?.mediaId)
            waitForPlayer { exo.isPlaying }
            phone.pauseFromSession()
            phone.seekTo(12_000L)
            phone.removeQueueItem(2)
            assertEquals(12_000L, exo.currentPosition)
            phone.removeQueueItem(0)
            assertEquals("13", exo.currentMediaItem?.mediaId)
            assertEquals(0L, exo.currentPosition)
            assertEquals(0L, phone.store.currentPositionMs())
            assertFalse(exo.playWhenReady)
        } finally { phone.release() }
    }

    @Test fun newRouteRetriesInterruptedPlaybackUnlessPaused() = runBlocking {
        val phone = controller()
        val exo = player()
        phone.attachExternalPlayer(exo)
        try {
            phone.playQueue(listOf(FakeMvHost.track("11").copy(streamUrl = "$base/missing")), startFromMs = 23_000L)
            waitForPlayer { exo.playerError != null }
            assertFalse(phone.store.state.value.isPlaying)
            phone.resumeAfterRoute()
            assertEquals(Player.STATE_BUFFERING, exo.playbackState)
            assertEquals(23_000L, exo.currentPosition)
            waitForPlayer { exo.playerError != null }
            phone.pauseFromSession()
            phone.resumeAfterRoute()
            assertEquals(Player.STATE_IDLE, exo.playbackState)
            assertFalse(exo.playWhenReady)
        } finally { phone.release() }
    }

    @Test fun waitingRecoveryUpdatesSeekPositionAndStopsAtEndOfQueue() = runBlocking {
        val phone = controller()
        val exo = player()
        phone.attachExternalPlayer(exo)
        try {
            phone.store.setPlayMode(PlayMode.Sequential)
            phone.playQueue(listOf(FakeMvHost.track("11").copy(streamUrl = "$base/missing")), startFromMs = 23_000L)
            waitForPlayer { exo.playerError != null }
            assertFalse(phone.store.state.value.isPlaying)

            // 拖进度和按上一首回开头不撤销续播，续播从新位置开始
            phone.seekTo(45_000L)
            phone.resumeAfterRoute()
            assertEquals(Player.STATE_BUFFERING, exo.playbackState)
            assertEquals(45_000L, exo.currentPosition)
            waitForPlayer { exo.playerError != null }

            phone.prevTrack()
            phone.resumeAfterRoute()
            assertEquals(Player.STATE_BUFFERING, exo.playbackState)
            assertEquals(0L, exo.currentPosition)
            waitForPlayer { exo.playerError != null }

            // 顺序播放无下一首时按下一首停下，线路恢复后不再自动出声
            phone.nextTrack()
            phone.resumeAfterRoute()
            assertEquals(Player.STATE_IDLE, exo.playbackState)
            assertFalse(exo.playWhenReady)
            assertFalse(phone.store.state.value.isBuffering)
        } finally { phone.release() }
    }

    @Test fun stopLocalAndAudioRemovalCancelPendingRecovery() = runBlocking {
        val phone = controller()
        val exo = player()
        phone.attachExternalPlayer(exo)
        try {
            val missing = FakeMvHost.track("11").copy(streamUrl = "$base/missing")
            phone.playQueue(listOf(missing), startFromMs = 15_000L)
            waitForPlayer { exo.playerError != null }
            // 队列页本机停止分支（等待时 isPlaying 为 false）：必须撤销续播并归零
            phone.stopLocalPlayback()
            assertEquals(0L, phone.store.currentPositionMs())
            phone.resumeAfterRoute()
            assertEquals(Player.STATE_IDLE, exo.playbackState)
            assertFalse(exo.playWhenReady)
            assertFalse(phone.store.state.value.isBuffering)

            // 等待续播期间耳机/蓝牙断开：撤销续播，线路恢复后不再外放
            phone.playQueue(listOf(missing), startFromMs = 15_000L)
            waitForPlayer { exo.playerError != null }
            phone.onAudioOutputRemoved()
            phone.resumeAfterRoute()
            assertEquals(Player.STATE_IDLE, exo.playbackState)
            assertFalse(exo.playWhenReady)
            assertFalse(phone.store.state.value.isBuffering)
        } finally { phone.release() }
    }

    @Test fun localChangeDuringRemoteHandoffCancelsTakeoverAndPausesTarget() = runBlocking {
        repository.refreshOutputs().getOrThrow()
        val phone = controller()
        val exo = player()
        phone.attachExternalPlayer(exo)
        handoffSent = CountDownLatch(1)
        handoffGate = CountDownLatch(1)
        fetching = CountDownLatch(1)
        try {
            val first = FakeMvHost.track("11").copy(streamUrl = "$base/song")
            val second = FakeMvHost.track("12").copy(streamUrl = "$base/missing")
            phone.playQueue(listOf(first, second))
            waitForPlayer { exo.isPlaying }

            val move = async { phone.switchOutputTo("speaker") }
            waitForPlayer { handoffSent.count == 0L }
            // 等音箱确认途中切到下一首（正在缓冲取流）
            phone.nextTrack()
            waitForPlayer { exo.currentMediaItem?.mediaId == "12" }
            assertTrue(phone.store.state.value.isBuffering)

            handoffGate.countDown()
            waitForPlayer { move.isCompleted }
            assertTrue(move.await().isFailure)
            assertEquals("local", phone.store.state.value.outputTargetId)
            assertEquals("12", phone.store.state.value.currentTrack?.id)
            assertTrue("新歌加载缓冲态不能被过期接力清掉", phone.store.state.value.isBuffering)
            assertEquals(listOf("pause"), writes.map { it.getString("action") })

            // 再测等待音箱确认途中从通知栏/耳机暂停：不切输出且让刚启动的音箱暂停
            writes.clear()
            fetching.countDown()
            phone.playQueue(listOf(first))
            waitForPlayer { exo.isPlaying }
            handoffSent = CountDownLatch(1)
            handoffGate = CountDownLatch(1)
            val pausedMove = async { phone.switchOutputTo("speaker") }
            waitForPlayer { handoffSent.count == 0L }
            phone.pauseFromSession()
            handoffGate.countDown()
            waitForPlayer { pausedMove.isCompleted }
            assertTrue(pausedMove.await().isFailure)
            assertEquals("local", phone.store.state.value.outputTargetId)
            assertFalse(phone.store.state.value.isPlaying)
            assertFalse(phone.store.state.value.isBuffering)
            assertEquals(listOf("pause"), writes.map { it.getString("action") })
        } finally {
            handoffGate.countDown()
            fetching.countDown()
            phone.release()
        }
    }

    @Test fun pausedPhoneCanMoveToTvAndStartsThere() = runBlocking {
        repository.refreshOutputs().getOrThrow()
        val phone = controller()
        try {
            phone.store.setQueue(listOf(FakeMvHost.track("11")), autoPlay = false)
            phone.store.reconcileClock(23_000L)
            val move = async { phone.switchOutputTo("tv") }
            waitForPlayer { move.isCompleted }
            assertTrue(move.await().isSuccess)
            assertEquals("tv", phone.store.state.value.outputTargetId)
            assertTrue(phone.store.state.value.isPlaying)
            assertEquals(listOf(23_000L), handoffs.map { it.getLong("position_ms") })
        } finally { phone.release() }
    }

    @Test fun pausedTvCanMoveToThePhoneAndStartsHere() = runBlocking {
        tvPhase = "paused"
        repository.refreshOutputs().getOrThrow()
        val phone = controller()
        val exo = player()
        phone.attachExternalPlayer(exo)
        try {
            phone.selectOutputForControl("tv")
            waitForPlayer { phone.store.state.value.currentTrack?.id == "99" }
            assertFalse(phone.store.state.value.isPlaying)
            val move = async { phone.switchOutputTo("local") }
            waitForPlayer { move.isCompleted }
            assertTrue(move.await().isSuccess)
            assertEquals("local", phone.store.state.value.outputTargetId)
            assertTrue(exo.isPlaying)
        } finally { phone.release() }
    }

    @Test fun pausedTvCanChangeVersion() = pausedRemoteVersion("tv", OutputKind.Tv)
    @Test fun pausedSpeakerCanChangeVersion() = pausedRemoteVersion("speaker", OutputKind.XiaoAi)

    private fun pausedRemoteVersion(id: String, kind: OutputKind) = runBlocking {
        tvPhase = "paused"
        repository.refreshOutputs().getOrThrow()
        val phone = controller()
        try {
            phone.selectOutputForControl(id)
            val base = FakeMvHost.track("99")
            phone.store.setQueue(listOf(base), autoPlay = false)
            phone.store.setErrorMessage("之前的失败")
            phone.switchVersion(base, base.copy(id = "13"), OutputTarget(id, "那台", "", kind))
            val sent = handoffs.single()
            val items = sent.getJSONArray("items")
            assertEquals(listOf(13L, 98L), List(items.length()) { items.getJSONObject(it).getLong("id") })
            assertEquals(0, sent.getInt("index"))
            assertEquals(81_000L, sent.getLong("position_ms"))
            assertEquals(null, phone.store.state.value.notice)
        } finally { phone.release() }
    }

    @Test fun pausedVersionChangePreservesPositionAndUpcomingSongs() = runBlocking {
        val phone = controller()
        val exo = player()
        phone.attachExternalPlayer(exo)
        try {
            val local = OutputTarget("local", "本机", "", OutputKind.Local)
            val first = FakeMvHost.track("11").copy(streamUrl = "$base/first")
            val second = first.copy(id = "12", streamUrl = "$base/second")
            val version = first.copy(id = "13", streamUrl = "$base/other")
            phone.playQueue(listOf(first, second), playlistId = "list")
            waitForPlayer { exo.isPlaying }
            phone.togglePlayPause()
            waitForPlayer { !exo.playWhenReady }
            phone.seekTo(23_000L)
            var restarted = false
            exo.addListener(object : Player.Listener {
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (playWhenReady) restarted = true
                }
            })
            val switch = launch { phone.switchVersion(first, version, local) }
            waitForPlayer { switch.isCompleted }
            assertFalse(restarted)
            assertFalse(exo.isPlaying)
            assertFalse(phone.store.state.value.isPlaying)
            assertEquals("13", exo.currentMediaItem?.mediaId)
            assertEquals(23_000L, exo.currentPosition)
            assertEquals(listOf("13", "12"), phone.store.state.value.queue.map { it.id })
            assertEquals("list", phone.playlist)
        } finally { phone.release() }
    }

    /** 在放的 11 停在 23 秒附近，换成 next；during 在取流途中做，做完才让取流有结果。 */
    private fun switching(
        path: String, durationMs: Long = 180_000L,
        during: suspend (PlaybackController, ExoPlayer, Job) -> Unit = { _, _, _ -> },
        after: suspend (PlaybackController, ExoPlayer, Throwable?) -> Unit,
    ) = runBlocking {
        val phone = controller()
        val exo = player()
        phone.attachExternalPlayer(exo)
        fetching = CountDownLatch(1)
        try {
            val first = FakeMvHost.track("11").copy(streamUrl = "$base/first", durationMs = 180_000L)
            val second = first.copy(id = "12", streamUrl = "$base/second")
            phone.playQueue(listOf(first, second), startFromMs = 23_000L)
            waitForPlayer { exo.isPlaying }
            var failure: Throwable? = null
            val switch = launch {
                try {
                    phone.switchVersion(first, first.copy(id = "13", streamUrl = "$base/$path", durationMs = durationMs),
                        OutputTarget("local", "本机", "", OutputKind.Local))
                } catch (e: IllegalStateException) { if (e !is kotlinx.coroutines.CancellationException) failure = e }
            }
            waitForPlayer { exo.currentMediaItem?.mediaId == "13" }
            during(phone, exo, switch)
            fetching.countDown()
            waitForPlayer { switch.isCompleted }
            after(phone, exo, failure)
        } finally {
            fetching.countDown()
            phone.release()
        }
    }

    @Test fun failedVersionGoesBackToTheOldOneAndKeepsPlaying() = switching("missing") { phone, exo, failure ->
        assertTrue(failure != null)
        waitForPlayer { exo.isPlaying }
        assertEquals("11", exo.currentMediaItem?.mediaId)
        assertEquals(listOf("11", "12"), phone.store.state.value.queue.map { it.id })
        assertTrue(phone.store.state.value.isPlaying)
        assertTrue(exo.currentPosition in 23_000L..30_000L)
    }

    @Test fun pausingWhileFetchingKeepsAFailedVersionSilent() = switching("missing", during = { phone, exo, _ ->
        phone.togglePlayPause()
        exo.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = assertFalse(playWhenReady)
        })
    }) { phone, exo, failure ->
        assertTrue(failure != null)
        waitForPlayer { exo.playbackState == Player.STATE_READY }
        assertEquals("11", exo.currentMediaItem?.mediaId)
        assertFalse(exo.playWhenReady)
        assertFalse(phone.store.state.value.isPlaying)
        assertTrue(phone.store.currentPositionMs() in 23_000L..30_000L)
    }

    @Test fun pausingWhileFetchingStillFinishesTheVersion() = switching("other", during = { phone, _, _ ->
        phone.pauseFromSession()
    }) { phone, exo, failure ->
        assertEquals(null, failure)
        assertEquals("13", exo.currentMediaItem?.mediaId)
        assertEquals(Player.STATE_READY, exo.playbackState)
        assertFalse(exo.playWhenReady)
        assertEquals("13", phone.store.state.value.currentTrack?.id)
        assertFalse(phone.store.state.value.isPlaying)
    }

    @Test fun choosingAnotherSongWhileFetchingEndsTheSwitchQuietly() = switching("missing", during = { phone, _, switch ->
        phone.selectQueueIndex(1)
        waitForPlayer { switch.isCompleted }
        phone.store.setErrorMessage("新歌自己的失败")
    }) { phone, exo, failure ->
        assertEquals(null, failure)
        waitForPlayer { exo.isPlaying }
        assertEquals("12", exo.currentMediaItem?.mediaId)
        assertEquals("新歌自己的失败", phone.store.state.value.notice?.text)
    }

    @Test fun closingTheSheetStillRecoversAndSaysSo() = switching("missing", during = { _, _, switch ->
        switch.cancel()
    }) { phone, exo, _ ->
        waitForPlayer { exo.isPlaying && phone.store.state.value.notice?.failed == true }
        assertEquals("11", exo.currentMediaItem?.mediaId)
    }

    @Test fun shorterVersionDoesNotEndAtOnce() = switching("short", durationMs = 10_000L) { phone, exo, failure ->
        assertEquals(null, failure)
        assertEquals("13", phone.store.state.value.currentTrack?.id)
        assertTrue(exo.currentPosition in 9_950L until 10_000L)
    }

    @Test fun pausedFailedSongCanStillChangeVersion() = runBlocking {
        val phone = controller()
        val exo = player()
        phone.attachExternalPlayer(exo)
        try {
            val broken = FakeMvHost.track("11").copy(streamUrl = "$base/missing")
            phone.playQueue(listOf(broken))
            waitForPlayer { exo.playerError != null }
            val switch = launch {
                phone.switchVersion(broken, broken.copy(id = "13", streamUrl = "$base/other"),
                    OutputTarget("local", "本机", "", OutputKind.Local))
            }
            waitForPlayer { switch.isCompleted }
            assertEquals("13", exo.currentMediaItem?.mediaId)
            assertEquals(Player.STATE_READY, exo.playbackState)
            assertFalse(exo.playWhenReady)
        } finally { phone.release() }
    }

    @Test fun endOfListParksAtStartUntilPlay() = runBlocking {
        val phone = controller()
        val exo = player()
        phone.attachExternalPlayer(exo)
        try {
            phone.listening.bind(me, base) { true }
            val archive = ListeningArchive(context.filesDir, me.serverId, me.userId)
            phone.playQueue(listOf(FakeMvHost.track("11")), startFromMs = 23_000L, playlistId = "phone-list")
            waitForPlayer { exo.isPlaying }
            waitForPlayer { archive.read(base).positionMs > 0 }
            // 进度请求体由 JNI 生成，普通 JVM 测试只检查播放器和本机存档。
            if (TfCoreBridge.isNativeAvailable) waitForPlayer { writes.isNotEmpty() }
            exo.seekTo(exo.duration)
            waitForPlayer { !exo.playWhenReady }
            assertEquals(0L, exo.currentPosition)
            assertEquals(0L, phone.store.currentPositionMs())
            waitForPlayer { exo.playbackState == Player.STATE_READY }
            assertEquals(false, phone.store.state.value.isPlaying)
            assertEquals(false, exo.isPlaying)
            waitForPlayer { archive.read(base).let { it.queue.singleOrNull()?.id == "11" && it.positionMs == 0L } }
            if (TfCoreBridge.isNativeAvailable) {
                waitForPlayer { writes.size >= 2 }
                assertEquals(listOf(false, true), writes.map { it.getBoolean("finished") })
                assertTrue(writes.last().getLong("position_ms") > 0)
            }
            phone.togglePlayPause()
            assertTrue(exo.isPlaying)
        } finally { phone.release() }
    }

    @Test fun forcedReturnDoesNotAdvanceTheLocalQueue() = interruptHandoff(force = true)
    @Test fun sessionPauseCancelsIncomingPlayback() = interruptHandoff(force = false)

    private fun interruptHandoff(force: Boolean) = runBlocking {
        repository.refreshOutputs().getOrThrow()
        val phone = controller()
        val exo = player()
        phone.attachExternalPlayer(exo)
        try {
            phone.store.setQueue(listOf(FakeMvHost.track("11"), FakeMvHost.track("12")), autoPlay = false)
            phone.selectOutputForControl("tv")
            waitForPlayer { phone.store.state.value.isPlaying }
            val attempt = async { phone.switchOutputTo("local") }
            withTimeout(5_000) { while (!exo.playWhenReady) delay(2) }
            assertEquals(Player.STATE_BUFFERING, exo.playbackState)
            if (force) phone.forceLocalExperience() else phone.pauseFromSession()
            assertEquals(false, exo.playWhenReady)
            waitForPlayer { attempt.isCompleted }
            assertTrue(attempt.await().isFailure)
            assertEquals(if (force) "local" else "tv", phone.store.state.value.outputTargetId)
            if (force) assertEquals("11", phone.store.state.value.currentTrack?.id)
            else {
                waitForPlayer { writes.isNotEmpty() }
                assertEquals(listOf("pause"), writes.map { it.getString("action") })
            }
            assertEquals(false, phone.store.state.value.isPlaying)
            assertEquals(0, exo.mediaItemCount)
        } finally { phone.release() }
    }

    @Test fun playButtonRetriesFailedMediaAtLastPosition() = retryAfterError(session = false)
    @Test fun sessionRetriesFailedMediaAtLastPosition() = retryAfterError(session = true)

    private fun retryAfterError(session: Boolean) = runBlocking {
        val cache = AudioCacheManager(context.cacheDir, InMemoryCacheIndexStore())
        val store = PlaybackStore(clockMs = android.os.SystemClock::elapsedRealtime)
        val phone = PlaybackController(context, store, AudioDspController(), repository,
            SandboxAudioGenerator(context.cacheDir), cache)
        val exo = player()
        phone.attachExternalPlayer(exo)
        try {
            phone.playQueue(listOf(FakeMvHost.track("11").copy(streamUrl = "$base/missing")), startFromMs = 23_000L)
            waitForPlayer { exo.playerError != null }
            assertEquals(Player.STATE_IDLE, exo.playbackState)
            assertEquals(23_000L, phone.store.currentPositionMs())
            val downloaded = cache.putLocalFile("11", byteArrayOf(1), "192", isPinned = true)
            if (session) phone.playFromSession() else phone.togglePlayPause()
            assertEquals(Player.STATE_BUFFERING, exo.playbackState)
            assertEquals(downloaded.path, exo.currentMediaItem?.localConfiguration?.uri?.path)
            assertEquals(23_000L, exo.currentPosition)
            val loading = exo.currentMediaItem
            phone.playFromSession()
            assertTrue(loading === exo.currentMediaItem)
            waitForPlayer { exo.isPlaying }
        } finally { phone.release() }
    }

    @Test fun clearingPhoneWhileViewingTvKeepsPhoneMode() {
        val phone = controller()
        try {
            phone.store.setPlayMode(PlayMode.Shuffle)
            phone.selectOutputForControl("tv")
            phone.store.setPlayMode(PlayMode.Loop)
            phone.forgetLocalQueue()
            assertEquals(PlayMode.Loop, phone.store.state.value.playMode)
            phone.selectOutputForControl("local")
            assertEquals(PlayMode.Shuffle, phone.store.state.value.playMode)
            assertTrue(phone.store.state.value.queue.isEmpty())
        } finally { phone.release() }
    }

    @Test
    fun viewingAnotherDevicePreservesThePausedPhoneWithoutAPlayer() {
        val phone = controller()
        val store = phone.store
        store.setQueue(listOf(FakeMvHost.track("11"), FakeMvHost.track("12")), 1, false)
        store.setPlayMode(PlayMode.Shuffle)
        phone.restorePlaylist("phone-list")
        store.advanceClock(23_000) // 只走了播放时钟，界面快照里的位置还在 0
        for (forced in listOf(false, true)) {
            phone.selectOutputForControl("tv")
            store.setQueue(listOf(FakeMvHost.track("99")))
            store.setPlayMode(PlayMode.Loop)
            store.reconcileClock(81_000)
            phone.restorePlaylist("tv-list")
            if (forced) phone.forceLocalExperience() else phone.selectOutputForControl("local")
            assertEquals("12", store.state.value.currentTrack?.id)
            assertEquals(PlayMode.Shuffle, store.state.value.playMode)
            assertEquals(23_000L, store.currentPositionMs())
            assertEquals("phone-list", phone.playlist)
            assertEquals(false, store.state.value.isPlaying)
        }
        phone.release()
    }

    @Test fun failedStartKeepsLocalSessionAfterRestart() = handoff(clear = false, starts = false)
    @Test fun failedStartKeepsClearedSessionEmptyAfterRestart() = handoff(clear = true, starts = false)
    @Test fun confirmedStartSavesTheIncomingPlaylist() = handoff(clear = false, starts = true)

    private fun handoff(clear: Boolean, starts: Boolean) = runBlocking {
        repository.refreshOutputs().getOrThrow()
        val phone = controller()
        val store = phone.store
        phone.restorePlaylist("phone-list")
        store.setQueue(listOf(FakeMvHost.track("11"), FakeMvHost.track("12")), 1, false)
        store.setPlayMode(PlayMode.RepeatOne)
        store.reconcileClock(23_000)
        phone.listening.bind(me, base) { true }
        phone.selectOutputForControl("tv")
        if (clear) phone.forgetLocalQueue()
        var tried = false
        phone.attachExternalPlayer(object : ExoPlayer by ExoPlayer.Builder(context).build() {
            override fun prepare() = Unit
            override fun play() {
                tried = true
                phone.listening.save(periodic = true)
                phone.setForeground(false)
            }
            override fun getPlayWhenReady() = starts
            override fun isPlaying() = starts
        })
        val result = phone.switchOutputTo("local")
        assertTrue(tried)
        assertEquals(starts, result.isSuccess)
        assertEquals(if (starts) "local" else "tv", store.state.value.outputTargetId)
        // 同一写盘队列再写一个独立账号，读到它时前面的保存、清空都已完成。
        phone.listening.detach()
        store.clearQueue()
        store.setQueue(listOf(FakeMvHost.track("88")), autoPlay = false)
        phone.listening.bind(me.copy(userId = 2), base) { true }
        val marker = ListeningArchive(context.filesDir, me.serverId, 2)
        withTimeout(5_000) { while (marker.read(base).queue.isEmpty()) delay(10) }
        phone.listening.detach()
        phone.release()

        val reopened = controller()
        reopened.listening.bind(me, base) { true }
        val restored = reopened.store.state.value
        when {
            starts -> {
                assertEquals("99", restored.currentTrack?.id)
                assertEquals(PlayMode.Loop, restored.playMode)
                assertTrue(restored.positionMs in 81_000L..82_000L)
                assertEquals("tv-list", reopened.playlist)
            }
            clear -> assertTrue(restored.queue.isEmpty())
            else -> {
                assertEquals(listOf("11", "12"), restored.queue.map { it.id })
                assertEquals(1, restored.currentIndex)
                assertEquals(23_000L, reopened.store.currentPositionMs())
                assertEquals(PlayMode.RepeatOne, restored.playMode)
                assertEquals("phone-list", reopened.playlist)
            }
        }
        reopened.release()
    }

    @Test fun failedPositionWriteLeavesTheKeptListAvailable() = runBlocking {
        val phone = controller()
        phone.attachExternalPlayer(player())
        try {
            phone.listening.bind(me.copy(userId = 7), base) { true }
            val songs = listOf(FakeMvHost.track("11"), FakeMvHost.track("12"))
            phone.store.setQueue(songs, autoPlay = false)
            phone.playQueue(listOf(FakeMvHost.track("21").copy(streamUrl = "$base/song")))
            waitForPlayer { phone.listening.kept.value.size == 1 }
            val id = phone.listening.kept.value.single().id
            phone.listening.openKept(id) // 等之前的写入完成
            val directory = context.filesDir.resolve("listen").listFiles()!!.single()
            val block = directory.resolve("position.json.new")
            assertTrue(block.mkdir())
            phone.putBack(id)
            waitForPlayer { phone.store.state.value.currentTrack?.id == "11" && phone.store.state.value.notice?.failed == true }
            val read = async { phone.listening.openKept(id) }
            waitForPlayer { read.isCompleted }
            assertEquals(songs.map { it.id }, read.await().queue.map { it.id })
        } finally { phone.release() }
    }

    @Test fun playingInOrderKeepsPreviousShuffleAndRanks() = runBlocking {
        val phone = controller()
        phone.attachExternalPlayer(player())
        try {
            phone.listening.bind(me.copy(userId = 7), base) { true }
            val shuffled = listOf(FakeMvHost.track("12"), FakeMvHost.track("11"))
            phone.store.setQueue(shuffled, autoPlay = false, originalRanks = listOf(1, 0))
            phone.store.setPlayMode(PlayMode.Shuffle)
            phone.playInOrder(listOf(FakeMvHost.track("21").copy(streamUrl = "$base/song")))
            assertEquals(PlayMode.Loop, phone.store.state.value.playMode)
            waitForPlayer { phone.listening.kept.value.size == 1 }
            phone.putBack(phone.listening.kept.value.single().id)
            waitForPlayer { phone.store.state.value.currentTrack?.id == "12" }
            val restored = phone.store.state.value
            assertEquals(PlayMode.Shuffle, restored.playMode)
            assertEquals(listOf("12", "11"), restored.queue.map { it.id })
            assertEquals(listOf(1, 0), restored.originalRanks)
        } finally { phone.release() }
    }

    @Test fun replacedListComesBackWhereItStoppedWithoutPlaying() = runBlocking {
        val phone = controller()
        val exo = player()
        phone.attachExternalPlayer(exo)
        try {
            phone.listening.bind(me.copy(userId = 7), base) { true }
            fun song(id: String) = FakeMvHost.track(id).copy(streamUrl = "$base/$id", durationMs = 180_000L)
            phone.playQueue(listOf(song("11"), song("12")), 1, startFromMs = 23_000L, playlistId = "first")
            waitForPlayer { exo.isPlaying }
            phone.playQueue(listOf(song("21"), song("22")), playlistId = "second")
            waitForPlayer { phone.listening.kept.value.size == 1 && exo.isPlaying }
            assertEquals("普通换列表不弹提示", null, phone.store.state.value.notice)
            val row = phone.listening.kept.value.single()
            assertEquals("12", row.track.id)

            phone.putBack(row.id)
            waitForPlayer { phone.store.state.value.currentTrack?.id == "12" }
            waitForPlayer { phone.listening.kept.value.singleOrNull()?.track?.id == "21" }
            assertFalse(phone.store.state.value.isPlaying)
            assertFalse(exo.isPlaying)
            assertTrue(phone.store.currentPositionMs() in 23_000L..30_000L)
            assertEquals("first", phone.playlist)
            assertEquals(listOf("11", "12"), phone.store.state.value.queue.map { it.id })

            phone.stopAndClear()
            waitForPlayer { phone.listening.kept.value.size == 2 }
            phone.listening.detach()
            assertTrue("换账号后看不到", phone.listening.kept.value.isEmpty())
            phone.listening.bind(me.copy(userId = 8), base) { true }
            assertTrue(phone.listening.kept.value.isEmpty())
        } finally { phone.release() }
    }

    @Test fun returningWithTheSameSongsKeepsNothing() = runBlocking {
        repository.refreshOutputs().getOrThrow()
        val phone = controller()
        phone.attachExternalPlayer(player())
        try {
            phone.listening.bind(me.copy(userId = 10), base) { true }
            phone.store.setQueue(listOf(FakeMvHost.track("98"), FakeMvHost.track("99")), 1, false)
            phone.selectOutputForControl("tv")
            waitForPlayer { phone.store.state.value.currentTrack?.id == "99" }
            val move = async { phone.switchOutputTo("local") }
            waitForPlayer { move.isCompleted }
            assertTrue(move.await().isSuccess)
            assertEquals(null, phone.store.state.value.notice)
            assertTrue(phone.listening.kept.value.isEmpty())
        } finally { phone.release() }
    }

    @Test fun returningToThePhoneOffersItsOldList() = runBlocking {
        repository.refreshOutputs().getOrThrow()
        val phone = controller()
        val exo = player()
        phone.attachExternalPlayer(exo)
        try {
            phone.listening.bind(me.copy(userId = 9), base) { true }
            phone.store.setQueue(listOf(FakeMvHost.track("11"), FakeMvHost.track("12")), 1, false)
            phone.selectOutputForControl("tv")
            waitForPlayer { phone.store.state.value.currentTrack?.id == "99" }
            val move = async { phone.switchOutputTo("local") }
            waitForPlayer { move.isCompleted }
            assertTrue(move.await().isSuccess)
            val notice = phone.store.state.value.notice!!
            assertEquals("放回", notice.action?.label)
            notice.action!!.run()
            waitForPlayer { phone.store.state.value.currentTrack?.id == "12" }
            waitForPlayer { phone.listening.kept.value.singleOrNull()?.track?.id == "99" }
            assertFalse(phone.store.state.value.isPlaying)
        } finally { phone.release() }
    }
}
