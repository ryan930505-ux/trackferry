package com.trackferry.nativeapp.player

import com.trackferry.nativeapp.data.NetworkRepository
import com.trackferry.nativeapp.network.AdminApiException
import com.trackferry.nativeapp.network.LiveFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppMvHostTest {
    private fun flow(phase: String, run: Long = 5, track: Long = 7) = LiveFlow(id = 1, runId = run, phase = phase, trackId = track)
    private fun tv(phase: String, entry: String = "a", id: String = "7") =
        NetworkRepository.TvSnapshot("tv", "1", entry, listOf(FakeMvHost.track(id)), 0, 0, phase, "", null, "", null, false)

    @Test
    fun onlyTheDevicePlayingThisVerySongIsAskedToStop() {
        assertTrue(AppMvHost.plays(flow("playing"), 7))
        assertTrue("小爱说完话还会接着放", AppMvHost.plays(flow("talking"), 7))
        assertFalse(AppMvHost.plays(flow("playing", track = 8), 7))
        assertFalse(AppMvHost.plays(flow("paused"), 7))
        assertTrue(AppMvHost.plays(tv("playing"), 7))
        assertFalse(AppMvHost.plays(tv("playing", id = "8"), 7))
        assertFalse(AppMvHost.plays(tv("paused"), 7))
    }

    @Test
    fun deviceStateIsReadWithoutGuessing() {
        assertEquals(MvFar.State.GONE, AppMvHost.stateOf(null as LiveFlow?, 5))
        assertEquals(MvFar.State.OTHER, AppMvHost.stateOf(flow("playing", run = 6), 5))
        assertEquals(MvFar.State.PLAYING, AppMvHost.stateOf(flow("playing"), 5))
        assertEquals(MvFar.State.HELD, AppMvHost.stateOf(flow("paused"), 5))
        for (phase in listOf("talking", "resuming", "")) assertEquals(MvFar.State.BUSY, AppMvHost.stateOf(flow(phase), 5))
        assertEquals(MvFar.State.GONE, AppMvHost.stateOf(tv("ended"), "a"))
        assertEquals(MvFar.State.OTHER, AppMvHost.stateOf(tv("playing", entry = "b"), "a"))
        assertEquals(MvFar.State.HELD, AppMvHost.stateOf(tv("paused"), "a"))
    }

    @Test
    fun tvWithOneSongIsNotAskedForTheNext() {
        val one = tv("paused")
        assertFalse(AppMvHost.hasNext(one))
        assertTrue(AppMvHost.hasNext(one.copy(tracks = one.tracks + FakeMvHost.track("8"))))
    }

    @Test
    fun speakerWithNothingNextIsNotAnError() {
        assertTrue(AppMvHost.nothingNext(AdminApiException(409, "no_song", "后面没有歌了")))
        assertFalse(AppMvHost.nothingNext(AdminApiException(409, "device_off", "没有接入")))
        assertFalse(AppMvHost.nothingNext(IllegalStateException("no_song")))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun tvChangingSongWhileStoppingYieldsMvInsteadOfHolding() = runTest {
        val stale = tv("playing", entry = "a", id = "7")
        val moved = tv("playing", entry = "b", id = "8")
        var cached = stale
        val host = FakeMvHost().apply {
            song = null
            far = AppMvHost.TvFar(
                name = "客厅电视",
                entry = "a",
                latest = { cached },
                fetch = { moved },
                command = { _, _, _ -> error("换了歌不该发暂停") },
            )
        }
        val mv = MvController(host, backgroundScope, StandardTestDispatcher(testScheduler))
        mv.open(FakeMvHost.track(), 7)
        runCurrent()
        assertNull("电视已换别的歌，MV 应当让开而不是停在说明页", mv.show.value)
        assertTrue(host.players.isEmpty())
    }
}
