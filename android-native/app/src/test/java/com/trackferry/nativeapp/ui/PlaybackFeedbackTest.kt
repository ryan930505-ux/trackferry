package com.trackferry.nativeapp.ui

import androidx.compose.ui.graphics.Color
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.model.PlayHistoryEntry
import com.trackferry.nativeapp.model.PlaybackNotice
import com.trackferry.nativeapp.model.PlaybackSnapshot
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.network.LiveFlow
import com.trackferry.nativeapp.network.LiveSnapshot
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class PlaybackFeedbackTest {
    private val song = Track("1", "歌", "", "", "", "", 1000L,
        artwork = ArtworkPalette(Color.Red, Color.White, Color.Black))

    @Test fun nextRequiresTwoLocalSongsButRemoteListsCanBePartial() {
        val single = PlaybackSnapshot(queue = listOf(song))
        assertFalse(single.canSkipFromBar())
        assertTrue(single.copy(queue = listOf(song, song.copy(id = "2"))).canSkipFromBar())
        assertTrue(single.copy(outputTargetId = "speaker").canSkipFromBar())
    }

    @Test fun pausedSongsCanMoveButBufferingOrForeignOnesCannot() {
        val tv = OutputTarget("tv", "电视", "", OutputKind.Tv)
        val speaker = OutputTarget("speaker", "音箱", "", OutputKind.XiaoAi)
        val phone = tv.copy(id = "local", kind = OutputKind.Local)
        val paused = PlaybackSnapshot(queue = listOf(song), remotePhase = "paused")
        fun live(phase: String, ours: Boolean) =
            LiveSnapshot(flows = listOf(LiveFlow(id = 1, deviceId = "speaker", phase = phase, ours = ours, trackId = 1)))
        assertTrue(paused.canMoveFrom(phone, LiveSnapshot(), false))
        assertTrue(paused.canMoveFrom(tv, LiveSnapshot(), false))
        assertTrue(paused.canMoveFrom(speaker, live("paused", false), false))
        assertTrue(paused.canMoveFrom(speaker, live("playing", true), false))
        assertFalse(paused.canMoveFrom(speaker, live("playing", false), false))
        assertFalse(paused.copy(isBuffering = true).canMoveFrom(phone, LiveSnapshot(), false))
        assertFalse(paused.copy(remotePhase = "idle").canMoveFrom(tv, LiveSnapshot(), false))
        assertFalse(PlaybackSnapshot().canMoveFrom(phone, LiveSnapshot(), false))
    }

    @Test fun errorsAndActionsStayLongerThanSuccess() {
        val action = PlaybackNotice.Action("重试") {}
        assertEquals(3_500L, PlaybackNotice("", false).durationMs)
        assertEquals(12_000L, PlaybackNotice("", true).durationMs)
        assertEquals(12_000L, PlaybackNotice("", false, action).durationMs)
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNeverShownAsAnError() {
        playbackResult { throw CancellationException() }
    }

    @Test fun historyReadsAheadEvenWhenTheFilterOnlyMatchesOnePage() {
        assertTrue(historyNeedsMore(0, 0, true))
        assertTrue(historyNeedsMore(12, 0, true))
        assertFalse(historyNeedsMore(13, 0, true))
        assertTrue(historyNeedsMore(13, 1, true))
        assertFalse(historyNeedsMore(0, 0, false))
    }

    @Test fun recordPrefersTheOriginalOnlineSpeakerById() {
        val local = OutputTarget("local", "本机", "", OutputKind.Local)
        val first = OutputTarget("first", "音箱", "", OutputKind.XiaoAi)
        val second = first.copy(id = "second")
        val targets = listOf(local, first, second, second.copy(id = "off", isOnline = false))
        assertEquals("second", replayTargetId(targets, "second", "first"))
        assertEquals("first", replayTargetId(targets, "off", "first"))
        assertEquals("local", replayTargetId(targets, "off", "gone"))
    }

    @Test fun flowUsesTheCommandOrRunInsteadOfTheLiveEventNumber() {
        val event = LiveFlow(id = 7, commandId = 15, runId = 31)
        assertEquals("c15", event.flowKey())
        assertEquals("r31", event.copy(commandId = 0).flowKey())
        assertEquals("f7", event.copy(commandId = 0, runId = 0).flowKey())
    }

    @Test fun queryPreparationOnlyForOnlineSongs() {
        assertEquals("", song.prepKey())
        assertEquals("", song.copy(sourceKey = "emby").prepKey())
        assertEquals("netease:1", song.copy(sourceKey = "netease").prepKey())
        assertEquals("kuwo:2", song.copy(id = "online:kuwo:2").prepKey())
    }

    @Test fun seekableSongsCanBeDraggedEvenWhileBuffering() {
        val tv = OutputKind.Tv
        for (waiting in listOf(false, true)) {
            assertNull(seekBlockReason(tv, waiting, 1000L, true))
            assertNull(seekBlockReason(OutputKind.XiaoAi, waiting, 1000L, true))
            assertNull(seekBlockReason(OutputKind.Local, waiting, 1000L, null)) // 播放器还没就绪
            assertNotNull(seekBlockReason(tv, waiting, 1000L, null)) // 电视没报
            assertNotNull(seekBlockReason(OutputKind.Local, waiting, 0L, null))
        }
        // 本来就不能拖的，缓冲时也说真正的原因；电视缓冲中同网页，先说在缓冲
        for (kind in listOf(OutputKind.Local, OutputKind.XiaoAi))
            assertEquals(seekBlockReason(kind, false, 1000L, false), seekBlockReason(kind, true, 1000L, false))
        assertTrue(seekBlockReason(tv, false, 1000L, false) != seekBlockReason(tv, true, 1000L, false))
    }

    @Test fun replayKeepsTheRecordedSourceAndNeverCallsNameASource() {
        val entry = PlayHistoryEntry("cmd-1", "", "歌", "", "", "", "", 0L, song.artwork, onlineKey = "name:abc")
        assertEquals("online", entry.replayTrack().sourceKey)
        assertEquals("kuwo", entry.copy(sourceKey = "kuwo").replayTrack().sourceKey)
        assertEquals("netease", entry.copy(onlineKey = "netease:1", sourceKey = "library").replayTrack().sourceKey)
        assertEquals("library", entry.copy(trackId = "7").replayTrack().sourceKey)
    }

    @Test fun commentAttributionNamesOnlyTheMatchedCoverSinger() {
        assertTrue(talkFrom("cover", "甲").contains("甲"))
        assertFalse(talkFrom("original", "甲").contains("甲"))
        assertEquals(talkFrom("", ""), talkFrom("cover", ""))
    }

    @Test fun actualPreloadedCopyOverridesTheRequestedSource() {
        val ready = queuePrep(JSONObject("""{"state":"ready","as":{"source":"subsonic","origin":"netease"}}"""))!!
        assertFalse(ready.dead)
        assertEquals("subsonic", ready.source)
        assertEquals("netease", ready.origin)
        assertTrue(queuePrep(JSONObject("""{"state":"dead"}"""))!!.dead)
        assertNull(queuePrep(JSONObject()))
    }

    @Test fun observedSpeakersRetainTheFailureDetail() {
        val state = VoiceStatus().withObserver(JSONObject("""{"devices":[
            {"name":"甲","state":"error","error":"网络断开"},{"name":"乙","state":"listening"}
        ]}"""))
        assertEquals(2, state.watching)
        assertEquals("网络断开", state.devices.first().error)
        assertEquals("listening", state.devices.last().state)
    }
}
