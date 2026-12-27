package com.trackferry.tv

import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import androidx.media3.exoplayer.analytics.PlayerId
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import javax.net.ssl.SSLHandshakeException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], manifest = Config.NONE)
@androidx.annotation.OptIn(UnstableApi::class)
class CarServiceTest {
    @Test fun identityFailureBlocksDerivedClientsUntilVerified() {
        assertFalse(needsVerification(java.net.ConnectException()))
        for (code in listOf(302, 403, 404, 503)) assertTrue(needsVerification(TvHttpError(code, "")))
        assertTrue(needsVerification(SSLHandshakeException("tls")))
        assertTrue(needsVerification(IdentityMismatch()))
        val server = Server("https://music.example.com/".toHttpUrl(), "家", "a", web = true)
        server.verifyBeforeUse = true
        var sent = 0
        val http = server.guarded(OkHttpClient()).newBuilder().addInterceptor { chain ->
            sent++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("OK").code(200).body("".toResponseBody()).build()
        }.build()
        val request = Request.Builder().url(server.address).header("Authorization", "test").build()
        assertThrows(IOException::class.java) { http.newCall(request).execute().close() }
        assertEquals(0, sent)
        server.verifyBeforeUse = false
        http.newCall(request).execute().close()
        assertEquals(1, sent)
    }

    @Test fun wrappedShuffleStartsWithTheFirstPlayableSong() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            TvOrder.keepListOrder(player)
            player.setMediaItems((1..5).map { MediaItem.Builder().setMediaId(it.toString()).setUri(MEDIA_ORIGIN).build() }, 4, 0)
            player.startMode("shuffle", arranged = true)
            player.seekToDefaultPosition(2)
            TvOrder.roundOver(player, 4, 2)
            assertEquals("3", player.currentMediaItem?.mediaId)
            assertEquals(1, player.currentMediaItemIndex)
            assertEquals("5", player.getMediaItemAt(0).mediaId)
            assertEquals((1..5).toSet(), List(5) { player.getMediaItemAt(it).mediaId.toInt() }.toSet())
        } finally { player.release() }
    }

    // 让每一次取流直接报给播放器。Media3 内部三次重试的预算由下面的 CarRetry 测试覆盖。
    private fun streamFailure(status: Int, check: (ExoPlayer, List<Long>) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val attempts = CopyOnWriteArrayList<Long>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val audio = chain.request().url.encodedPath.endsWith("/audio")
            if (audio) {
                attempts += SystemClock.elapsedRealtime()
                if (status == 0) throw java.net.ConnectException()
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("test")
                .code(if (audio) status else 200).body("{}".toResponseBody()).build()
        }.build()
        CarMode.choose(app, true)
        NasPlayback.connection = NasConnection(TvLink(Server("https://music.example.com/".toHttpUrl(), "家", "a", true), "test"), http)
        val player = ExoPlayer.Builder(app).setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(http))
            .setLoadErrorHandlingPolicy(object : DefaultLoadErrorHandlingPolicy() {
                override fun getRetryDelayMsFor(info: LoadErrorInfo) = C.TIME_UNSET
            })).build()
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        val remote = TvRemote(app, player, scope) {}
        try {
            remote.begin()
            player.setMediaItem(MediaItem.fromUri(MEDIA_ORIGIN))
            player.play()
            player.prepare()
            pumpUntil { player.playerError != null }
            check(player, attempts)
        } finally {
            remote.close()
            scope.cancel()
            player.release()
            NasPlayback.connection = null
            CarMode.choose(app, false)
            CarNet.reset()
        }
    }

    private fun pumpUntil(limit: Long = 3000, done: () -> Boolean) {
        val start = SystemClock.elapsedRealtime()
        while (!done() && SystemClock.elapsedRealtime() - start < limit) {
            shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)
            Thread.sleep(2)
        }
        assertTrue("播放器在 $limit ms 内没有到达预期状态", done())
    }

    @Test fun backgroundRetriesTemporaryHttpErrorsButNotMissingSongs() {
        for (status in listOf(502, 408, 429, 500, 404)) streamFailure(status) { player, attempts ->
            if (status != 404) {
                pumpUntil { attempts.size == 2 && player.playerError != null }
                assertFalse(CarNet.stuck.value)
                player.togglePlayback(player.snapshot(), car = true)
                assertFalse(player.playWhenReady)
            } else {
                val scope = CoroutineScope(Dispatchers.Main.immediate)
                try { CarDriver(player, scope).online() } finally { scope.cancel() }
                assertEquals(Player.STATE_IDLE, player.playbackState)
                assertNotNull(player.playerError)
            }
            shadowOf(Looper.getMainLooper()).idleFor(35, TimeUnit.SECONDS)
            assertEquals(if (status == 404) 1 else 2, attempts.size)
        }
    }

    @Test fun backgroundRetryStartsSoonThenBacksOff() = streamFailure(0) { player, attempts ->
        for ((i, delay) in listOf(1000L, 2000L, 4000L, 8000L, 15000L, 30000L, 30000L).withIndex()) {
            shadowOf(Looper.getMainLooper()).idleFor(delay - 100, TimeUnit.MILLISECONDS)
            assertEquals(i + 1, attempts.size)
            pumpUntil { attempts.size == i + 2 && player.playerError != null }
            assertTrue(attempts[i + 1] - attempts[i] >= delay)
        }
    }

    @Test fun repeatedStreamFailuresStopUntilANewLoad() {
        val context = RuntimeEnvironment.getApplication()
        CarMode.choose(context, true)
        val policy = CarRetry()
        val spec = DataSpec(android.net.Uri.parse(MEDIA_ORIGIN))
        fun retry(count: Int) = policy.getRetryDelayMsFor(LoadErrorInfo(LoadEventInfo(1, spec, 0),
            MediaLoadData(C.DATA_TYPE_MEDIA), IOException(), count))
        assertEquals(listOf(1000L, 2000L, 4000L, C.TIME_UNSET), (1..4).map(::retry))
        assertEquals(1000L, retry(1))
        CarMode.choose(context, false)
        assertEquals(0L, retry(1))
        CarNet.reset()
    }

    @Test fun backBufferUsesStartupModeThenStaysWithThePreparedPlayer() {
        val app = RuntimeEnvironment.getApplication()
        val id = PlayerId.UNSET
        val car = DefaultLoadControl.Builder().setBackBuffer(1000, true).build()
        CarMode.choose(app, true)
        val control = ModeLoadControl(car)
        assertEquals(1_000_000L, control.getBackBufferDurationUs(id))
        assertTrue(control.retainBackBufferFromKeyframe(id))
        control.onPrepared(id)
        CarMode.choose(app, false)
        assertEquals(1_000_000L, control.getBackBufferDurationUs(id))
        control.onStopped(id)
        control.onPrepared(id)
        val tv = DefaultLoadControl()
        assertEquals(tv.getBackBufferDurationUs(id), control.getBackBufferDurationUs(id))
        assertEquals(tv.retainBackBufferFromKeyframe(id), control.retainBackBufferFromKeyframe(id))
        control.onReleased(id)
    }

    @Test fun samePlayerSwitchesBufferAndRetryOnEachPrepare() {
        val context = RuntimeEnvironment.getApplication()
        val control = ModeLoadControl(carLoadControl(context))
        val retry = CarRetry()
        val failure = LoadErrorInfo(LoadEventInfo(1, DataSpec(android.net.Uri.parse(MEDIA_ORIGIN)), 0),
            MediaLoadData(C.DATA_TYPE_MEDIA), IOException(), 1)
        val id = PlayerId.UNSET
        val timeline = SinglePeriodTimeline(200_000_000, true, false, false, null, MediaItem.fromUri(MEDIA_ORIGIN))
        val params = LoadControl.Parameters(id, timeline, MediaSource.MediaPeriodId(timeline.getUidOfPeriod(0)),
            0, 55_000_000L, 1f, true, false, C.TIME_UNSET, C.TIME_UNSET)
        for (car in listOf(false, true, false)) {
            CarMode.choose(context, car)
            control.onPrepared(id)
            assertEquals(car, control.shouldContinueLoading(params))
            assertEquals(!car, control.shouldContinuePreloading(id, timeline, params.mediaPeriodId, 0))
            assertEquals(3, retry.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA))
            assertEquals(if (car) 1000L else 0L, retry.getRetryDelayMsFor(failure))
            control.onStopped(id)
        }
        control.onReleased(id)
    }
}
