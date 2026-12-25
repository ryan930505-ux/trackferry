package com.trackferry.nativeapp.player

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.model.ServerConfig
import java.io.IOException
import java.net.ConnectException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MvTroubleTest {
    private fun of(code: Int, cause: Throwable? = null) = ExoMvPlayer.troubleOf(PlaybackException("x", cause, code))
    private fun status(code: Int) =
        HttpDataSource.InvalidResponseCodeException(code, null, null, emptyMap(), DataSpec.Builder().setUri("http://demo.invalid/1").build(), ByteArray(0))

    @Test
    fun eachKindOfFailureHasItsOwnExplanation() {
        val http = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        assertEquals(MvTrouble.GONE, of(http, status(404)))
        assertEquals(MvTrouble.OFFLINE, of(http, status(502)))
        assertEquals(MvTrouble.OFFLINE, of(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, IOException(ConnectException())))
        assertEquals(MvTrouble.CUT, of(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, IOException("unexpected end")))
        assertEquals(MvTrouble.UNDECODABLE, of(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
        assertEquals(MvTrouble.UNDECODABLE, of(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED))
        assertEquals(MvTrouble.STOPPED, of(PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED))
    }

    @Test
    fun transientAudioFocusLossStillCountsAsPlaying() {
        val ctx = ApplicationProvider.getApplicationContext<TrackFerryApp>()
        val base = ExoPlayer.Builder(ctx).build()
        try {
            val suppressed = object : ForwardingPlayer(base) {
                override fun getPlayWhenReady() = true
                override fun getPlaybackState() = Player.STATE_READY
                override fun getPlaybackSuppressionReason() = Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
            }
            assertTrue("短暂失焦时用户仍想放，按暂停不应被当成播放", ExoMvPlayer.isPlaying(suppressed))
        } finally {
            base.release()
        }
    }

    @Test
    fun sessionForwardingPlayClearsPauseBeforeMvOpens() {
        val app = ApplicationProvider.getApplicationContext<TrackFerryApp>()
        app.updateServerConfig(ServerConfig(isSandboxMode = true))
        val host = FakeMvHost()
        val wait = CompletableDeferred<Unit>().also { host.wait = it }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val mvField = TrackFerryApp::class.java.getDeclaredField("mv").apply { isAccessible = true }
        val origMv = app.mv
        val testMv = MvController(host, scope, Dispatchers.Main.immediate)
        mvField.set(app, testMv)
        val svcCtrl = Robolectric.buildService(TrackFerryPlaybackService::class.java).create()
        try {
            val sessionField = TrackFerryPlaybackService::class.java.getDeclaredField("mediaLibrarySession").apply { isAccessible = true }
            val session = sessionField.get(svcCtrl.get()) as MediaSession
            val forwarding = session.player
            testMv.open(FakeMvHost.track(), 7)
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            // 打开途中先按暂停，再按播放
            forwarding.pause()
            forwarding.play()
            wait.complete(Unit)
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(MvPhase.ON, testMv.show.value?.phase)
            assertTrue("先暂停再播放后，MV 应该正常出声打开", host.player.playing)
        } finally {
            svcCtrl.destroy()
            mvField.set(app, origMv)
            scope.cancel()
        }
    }

    @Test
    fun backgroundMvReleasesItsMediaSessionSoKeysGoToTheSong() {
        val ctx = ApplicationProvider.getApplicationContext<TrackFerryApp>()
        var visible = true
        val listener = object : MvPlayer.Listener {
            override fun onChanged() = Unit
            override fun onFrame() = Unit
            override fun onUnplayable(verdict: MvVerdict) = Unit
            override fun onEnded() = Unit
            override fun onTrouble(trouble: MvTrouble) = Unit
            override fun onPress(play: Boolean) = Unit
            override fun onSkip() = Unit
        }
        val mvPlayer = ExoMvPlayer(ctx, OkHttpClient(), { "" }, FakeMvHost.track(), listener) { visible }
        val probe = ExoPlayer.Builder(ctx).build()
        try {
            visible = false
            mvPlayer.pause()
            mvPlayer.setSession(false)
            // 若 MV 已经释放它的 "mv" 媒体会话，此时用同 id 建探针会话不会冲突
            val probeSession = MediaSession.Builder(ctx, probe).setId("mv").build()
            probeSession.release()
            assertFalse(mvPlayer.playing)
            // 回到前台再拿回会话，再建探针会冲突
            visible = true
            mvPlayer.setSession(true)
            assertTrue(runCatching { MediaSession.Builder(ctx, probe).setId("mv").build().release() }.isFailure)
        } finally {
            mvPlayer.release()
            probe.release()
        }
    }
}
