package com.trackferry.nativeapp.player

import android.view.KeyEvent
import com.trackferry.nativeapp.network.MvList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MvControllerTest {
    private val host = FakeMvHost()

    private fun TestScope.controller() = MvController(host, backgroundScope, StandardTestDispatcher(testScheduler))
    private fun TestScope.opened() = controller().also { it.open(FakeMvHost.track(), 7); runCurrent() }
    private fun TestScope.tick() { advanceTimeBy(300); runCurrent() }

    private class Far(private val halt: suspend () -> Unit = {}) : MvFar {
        val calls = mutableListOf<String>()
        var at = MvFar.State.HELD
        override val name = "客厅小爱"
        override suspend fun stop() { calls += "停"; halt() }
        override fun state() = at
        override suspend fun resume() { calls += "接着放" }
        override suspend fun next() { calls += "下一首" }
    }

    @Test
    fun reopeningWhileTheSpeakerIsAlreadyComingBackStopsItAgain() = runTest {
        val resumed = CompletableDeferred<Unit>()
        val far = object : MvFar {
            val calls = mutableListOf<String>()
            override val name = "客厅小爱"
            override suspend fun stop() { calls += "停" }
            override fun state() = MvFar.State.HELD
            override suspend fun resume() { calls += "接着放"; resumed.await() }
            override suspend fun next() = Unit
        }
        host.song = null
        host.far = far
        val mv = opened()
        mv.close()
        runCurrent()
        host.far = null // 音箱还显示暂停，问不出它正要响
        mv.open(FakeMvHost.track(), 7)
        runCurrent()
        assertEquals(MvPhase.HUSHING, mv.show.value?.phase)
        assertEquals(listOf("停", "接着放"), far.calls)
        resumed.complete(Unit)
        runCurrent()
        assertEquals(MvPhase.ON, mv.show.value?.phase)
        assertEquals("等它办完再停一次", listOf("停", "接着放", "停"), far.calls)
        mv.close()
        runCurrent()
        assertEquals("接着放", far.calls.last())
    }

    @Test
    fun songStopsFirstAndComesBackAfterMvIsReleased() = runTest {
        val mv = opened()
        assertEquals(MvPhase.ON, mv.show.value?.phase)
        assertTrue(host.player.playing)
        mv.close()
        assertNull(mv.show.value)
        assertEquals(listOf("停", "MV", "放开", "放"), host.log)
    }

    @Test
    fun finishingGoesToTheNextSong() = runTest {
        opened()
        host.player.listener.onEnded()
        assertEquals(listOf("停", "MV", "放开", "下一首"), host.log)
    }

    @Test
    fun unplayableMvNeverInterruptsTheSong() = runTest {
        host.videos = listOf(FakeMvHost.video(1, audio = "ac3"))
        val mv = opened()
        assertEquals(MvPhase.BLOCKED, mv.show.value?.phase)
        assertTrue("AC3" in mv.show.value!!.why)
        assertEquals(emptyList<String>(), host.log)
        tick()
        assertEquals("歌在响也不关掉说明", MvPhase.BLOCKED, mv.show.value?.phase)
    }

    @Test
    fun soundFoundUnplayableAfterOpeningIsExplainedInsteadOfPlayedSilently() = runTest {
        host.videos = listOf(FakeMvHost.video(1, audio = ""))
        val mv = opened()
        host.player.listener.onUnplayable(MvVerdict(MvFit.NO, MvPart.SOUND, "DTS"))
        assertEquals(MvPhase.BLOCKED, mv.show.value?.phase)
        assertTrue(Regex("声音.*DTS").containsMatchIn(mv.show.value!!.why))
        assertEquals(listOf("停", "MV", "放开", "放"), host.log)
    }

    @Test
    fun missingOrUnreachableMvIsExplainedAndSongKeepsPlaying() = runTest {
        host.videos = emptyList()
        val mv = opened()
        assertEquals(MvPhase.FAILED, mv.show.value?.phase)
        mv.close()
        host.itemsError = IllegalStateException("连不上")
        mv.open(FakeMvHost.track(), 7)
        runCurrent()
        assertEquals(MvPhase.FAILED, mv.show.value?.phase)
        tick()
        assertEquals("歌一直在放，不算别处抢了声音", MvPhase.FAILED, mv.show.value?.phase)
        assertEquals(emptyList<String>(), host.log)
        host.itemsError = null
        host.videos = listOf(FakeMvHost.video(1))
        mv.retry()
        runCurrent()
        assertEquals(MvPhase.ON, mv.show.value?.phase)
    }

    @Test
    fun retryContinuesTheSameVideoFromWhereItBroke() = runTest {
        host.videos = listOf(FakeMvHost.video(1), FakeMvHost.video(2, width = 640, height = 360))
        val mv = opened()
        mv.swap(host.videos[1])
        runCurrent()
        assertEquals("http://demo.invalid/7/2", host.player.url)
        host.player.clock = MvClock(42_000, 90_000, 50_000)
        host.player.listener.onTrouble(MvTrouble.CUT)
        assertEquals(MvPhase.FAILED, mv.show.value?.phase)
        assertTrue("断了就放开播放器", host.player.gone)
        mv.retry()
        runCurrent()
        assertEquals("http://demo.invalid/7/2", host.player.url)
        assertEquals(42_000, host.player.clock.atMs)
        assertEquals("歌只停一次", 1, host.log.count { it == "停" })
        mv.close()
        assertEquals("放", host.log.last())
    }

    @Test
    fun speakerMustConfirmItStoppedBeforeMvMakesSound() = runTest {
        val stopped = CompletableDeferred<Unit>()
        val far = Far { stopped.await() }
        host.song = null
        host.far = far
        val mv = opened()
        assertEquals(MvPhase.HUSHING, mv.show.value?.phase)
        assertTrue(host.players.isEmpty())
        stopped.complete(Unit)
        runCurrent()
        assertEquals(MvPhase.ON, mv.show.value?.phase)
        mv.close()
        runCurrent()
        assertEquals(listOf("停", "接着放"), far.calls)
    }

    @Test
    fun speakerThatKeepsPlayingHoldsTheMv() = runTest {
        var bad = true
        val far = Far { if (bad) error("小爱没有确认暂停。") }
        host.song = null
        host.far = far
        val mv = opened()
        assertEquals(MvPhase.HELD, mv.show.value?.phase)
        assertTrue("客厅小爱没有停下来：小爱没有确认暂停。两边" in mv.show.value!!.why)
        assertTrue(host.players.isEmpty())
        bad = false
        mv.retry()
        runCurrent()
        assertEquals(MvPhase.ON, mv.show.value?.phase)
    }

    @Test
    fun mvYieldsWhenTheSongStartsElsewhere() = runTest {
        val mv = opened()
        host.song = host.song!!.with(on = true)
        tick()
        assertNull(mv.show.value)
        assertEquals(listOf("停", "MV", "放开"), host.log)

        host.log.clear()
        val far = Far()
        host.song = null
        host.far = far
        mv.open(FakeMvHost.track(), 7)
        runCurrent()
        far.at = MvFar.State.PLAYING // 状态还没更新过来，不能当成又响了
        tick()
        assertEquals(MvPhase.ON, mv.show.value?.phase)
        far.at = MvFar.State.HELD
        tick()
        far.at = MvFar.State.PLAYING
        tick()
        assertNull(mv.show.value)
        assertEquals(listOf("停"), far.calls)
    }

    @Test
    fun sleepTimerStopsMvAndSongStaysSilent() = runTest {
        host.until = 5_000
        val mv = opened()
        tick()
        host.until = 0
        host.clockNow = 5_001
        tick()
        assertFalse(host.player.playing)
        mv.close()
        assertEquals(listOf("停", "MV", "放开"), host.log)
    }

    @Test
    fun speakerThatChangesSongWithoutPausingFirstWins() = runTest {
        val far = Far().apply { at = MvFar.State.PLAYING }
        host.song = null
        host.far = far
        val mv = opened()
        tick()
        far.at = MvFar.State.BUSY
        tick()
        assertEquals("小爱说话时说不准，不关", MvPhase.ON, mv.show.value?.phase)
        far.at = MvFar.State.OTHER
        tick()
        runCurrent()
        assertNull(mv.show.value)
        assertEquals(listOf("停"), far.calls)
    }

    @Test
    fun retryAfterSpeakerWasStoppedByHandPlaysAtOnce() = runTest {
        val far = Far { error("没有回应") }.apply { at = MvFar.State.PLAYING }
        host.song = null
        host.far = far
        val mv = opened()
        assertEquals(MvPhase.HELD, mv.show.value?.phase)
        far.at = MvFar.State.HELD
        mv.retry()
        runCurrent()
        assertEquals(MvPhase.ON, mv.show.value?.phase)
        assertTrue(host.player.playing)
        assertEquals(listOf("停"), far.calls)
    }

    @Test
    fun keysStayWithTheSongUnlessMvCanReallyPlay() = runTest {
        host.song = null
        host.far = Far { error("没有回应") }
        val mv = opened()
        assertEquals(MvPhase.HELD, mv.show.value?.phase)
        assertFalse(mv.takeKey(KeyEvent.KEYCODE_MEDIA_PLAY, true))
        assertTrue(host.players.isEmpty())
        mv.close()
        host.far = null
        host.song = MvDeck.Song("7", 7, true, 3)
        mv.open(FakeMvHost.track(), 7)
        runCurrent()
        host.player.listener.onUnplayable(MvVerdict(MvFit.NO, MvPart.SOUND, "DTS"))
        assertEquals(MvPhase.BLOCKED, mv.show.value?.phase)
        assertFalse(mv.takeKey(KeyEvent.KEYCODE_MEDIA_PLAY, true))
        assertTrue("媒体会话也一起放开", host.player.gone)
    }

    @Test
    fun sleepTimerEndingWhileTheSpeakerStopsKeepsMvSilent() = runTest {
        for (ticked in listOf(true, false)) {
            val stopped = CompletableDeferred<Unit>()
            val far = Far { stopped.await() }
            host.song = null
            host.far = far
            host.until = 5_000
            host.clockNow = 1_000
            val mv = opened()
            host.until = 0
            host.clockNow = 5_001
            if (ticked) tick()
            stopped.complete(Unit)
            runCurrent()
            assertEquals(MvPhase.ON, mv.show.value?.phase)
            assertFalse(host.player.playing)
            mv.close()
            runCurrent()
            assertEquals("音箱也不再响", listOf("停"), far.calls)
        }
    }

    @Test
    fun songSentFromElsewhereWhileOpeningIsNotStopped() = runTest {
        for (was in listOf(MvDeck.Song("7", 7, true, 3, "旧"), MvDeck.Song("7", 7, false, 3, "旧"), null)) {
            for (ticked in listOf(true, false)) {
                host.log.clear()
                host.song = was
                val wait = CompletableDeferred<Unit>().also { host.wait = it }
                val mv = opened()
                host.song = MvDeck.Song("20", 20, true, 9, "新")
                if (ticked) tick()
                wait.complete(Unit)
                runCurrent()
                assertNull(mv.show.value)
                assertEquals(emptyList<String>(), host.log)
                assertTrue(host.song!!.on)
            }
        }
    }

    @Test
    fun sameListMovingOnWhileOpeningIsNotSomeoneElse() = runTest {
        host.song = MvDeck.Song("7", 7, true, 3, "旧")
        val wait = CompletableDeferred<Unit>().also { host.wait = it }
        val mv = opened()
        host.song = MvDeck.Song("8", 8, true, 3, "旧")
        tick()
        wait.complete(Unit)
        runCurrent()
        assertEquals(MvPhase.ON, mv.show.value?.phase)
        assertEquals(listOf("停", "MV"), host.log)
    }

    @Test
    fun songSentHereWhileTheSpeakerStopsIsNotStopped() = runTest {
        val stopped = CompletableDeferred<Unit>()
        host.song = null
        host.far = Far { stopped.await() }
        val mv = opened()
        host.song = MvDeck.Song("20", 20, true, 9, "新")
        stopped.complete(Unit)
        runCurrent()
        assertNull(mv.show.value)
        assertTrue(host.players.isEmpty())
        assertTrue(host.song!!.on)

        host.song = null
        val moved = Far { error("已经换了别的歌") }.apply { at = MvFar.State.OTHER }
        host.far = moved
        mv.open(FakeMvHost.track(), 7)
        runCurrent()
        assertNull("音箱换了歌也让开", mv.show.value)
    }

    @Test
    fun pausingLastMeansNothingPlaysAfterwards() = runTest {
        fun MvController.key(code: Int) = takeKey(code, true)
        val pauses = listOf<(MvController) -> Unit>(
            { it.toggle() }, { it.key(KeyEvent.KEYCODE_HEADSETHOOK) }, { it.key(KeyEvent.KEYCODE_MEDIA_PAUSE) },
            { host.player.listener.onPress(false) },
        )
        for (pause in pauses) for (finish in listOf(true, false)) {
            host.log.clear()
            host.song = MvDeck.Song("7", 7, true, 3)
            val mv = opened()
            pause(mv)
            if (finish) host.player.listener.onEnded() else mv.close()
            assertEquals(listOf("停", "MV", "放开"), host.log)
        }
        host.log.clear()
        host.song = MvDeck.Song("7", 7, true, 3)
        val mv = opened()
        mv.toggle()
        mv.toggle()
        mv.close()
        assertEquals("后来又按了播放", listOf("停", "MV", "放开", "放"), host.log)
    }

    @Test
    fun pausingAfterTheStreamBrokeAlsoCounts() = runTest {
        val far = Far()
        host.far = far
        host.song = null
        val mv = opened()
        host.player.listener.onTrouble(MvTrouble.CUT)
        mv.onPress(false) // 这时按键归歌，歌那边转告一声
        mv.close()
        runCurrent()
        assertEquals(listOf("停"), far.calls)
    }

    @Test
    fun pausingBeforeItStartsKeepsItSilent() = runTest {
        val wait = CompletableDeferred<Unit>().also { host.wait = it }
        val mv = opened()
        mv.onPress(false)
        host.song = host.song!!.with(on = false)
        wait.complete(Unit)
        runCurrent()
        assertEquals(MvPhase.ON, mv.show.value?.phase)
        assertFalse(host.player.playing)
    }

    @Test
    fun songCanBePlayedByKeysAfterTheStreamBroke() = runTest {
        val mv = opened()
        host.player.listener.onTrouble(MvTrouble.CUT)
        assertFalse(mv.takeKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, true))
        host.deck.toggle()
        tick()
        assertNull("歌响了，说明页让开", mv.show.value)
        assertTrue(host.song!!.on)

        val far = Far()
        host.far = far
        host.song = null
        mv.open(FakeMvHost.track(), 7)
        runCurrent()
        tick()
        host.player.listener.onTrouble(MvTrouble.CUT)
        far.at = MvFar.State.PLAYING
        tick()
        assertNull(mv.show.value)
    }

    @Test
    fun lateRetryDoesNotReplaceTheVideoPickedByHand() = runTest {
        host.videos = listOf(FakeMvHost.video(1), FakeMvHost.video(2, width = 640, height = 360))
        for (late in listOf(null, IllegalStateException("连不上"))) {
            host.wait = null
            host.itemsError = null
            host.song = MvDeck.Song("7", 7, true, 3)
            val mv = opened()
            host.player.listener.onTrouble(MvTrouble.CUT)
            val first = CompletableDeferred<Unit>().also { host.wait = it }
            mv.retry()
            runCurrent()
            host.wait = null
            mv.swap(host.videos[1])
            runCurrent()
            assertEquals("http://demo.invalid/7/2", host.player.url)
            val count = host.players.size
            host.itemsError = late
            first.complete(Unit)
            runCurrent()
            assertEquals(count, host.players.size)
            assertEquals(2L, mv.show.value?.item?.id)
            assertEquals(MvPhase.ON, mv.show.value?.phase)
            mv.close()
        }
    }

    @Test
    fun cancelledSleepTimerChangesNothing() = runTest {
        host.until = 5_000
        opened()
        tick()
        host.until = 0
        tick()
        assertTrue(host.player.playing)
    }

    @Test
    fun backgroundPausesAndKeysCannotStartItThere() = runTest {
        val mv = opened()
        assertTrue(host.player.session)
        mv.setVisible(false)
        assertFalse(host.player.playing)
        assertFalse("退到后台释放 MV 媒体会话，按键交给歌", host.player.session)
        assertFalse(mv.takeKey(KeyEvent.KEYCODE_MEDIA_PLAY, true))
        host.player.play()
        assertFalse(host.player.playing)
        mv.setVisible(true)
        assertTrue("回到前台拿回 MV 媒体会话", host.player.session)
        assertFalse("回来以后由用户自己接着放", host.player.playing)
        mv.toggle()
        assertTrue(host.player.playing)
    }

    @Test
    fun skipKeyClosesMvAndPlaysTheNextSong() = runTest {
        opened()
        host.player.listener.onSkip()
        assertEquals(listOf("停", "MV", "放开", "下一首"), host.log)
        host.log.clear()
        host.song = MvDeck.Song("7", 7, true, 1) // 只有这一首
        opened()
        host.player.listener.onSkip()
        assertEquals(listOf("停", "MV", "放开"), host.log)
        host.log.clear()
        host.song = MvDeck.Song("9", 9, true, 3) // 从别处点进来的
        opened()
        host.player.listener.onSkip()
        assertEquals(listOf("停", "MV", "放开", "下一首"), host.log)
    }

    @Test
    fun headsetKeysReachingTheSongAreHandedToTheMvOnlyWhileWatching() = runTest {
        val mv = opened()
        assertTrue(mv.takeKey(KeyEvent.KEYCODE_HEADSETHOOK, true))
        assertTrue("松开那一下也归 MV", mv.takeKey(KeyEvent.KEYCODE_HEADSETHOOK, false))
        assertFalse(host.player.playing)
        assertFalse(host.song!!.on)
        assertFalse("音量键不管", mv.takeKey(KeyEvent.KEYCODE_VOLUME_UP, true))
        mv.close()
        assertFalse("关掉就还给歌", mv.takeKey(KeyEvent.KEYCODE_HEADSETHOOK, true))
    }

    @Test
    fun awayAsksOnceBeforeAnythingStops() = runTest {
        host.away = true
        val mv = opened()
        assertEquals(MvPhase.ASKING, mv.show.value?.phase)
        assertEquals(emptyList<String>(), host.log)
        mv.agree()
        runCurrent()
        assertEquals(MvPhase.ON, mv.show.value?.phase)
        mv.close()
        mv.open(FakeMvHost.track(), 7)
        runCurrent()
        assertEquals(MvPhase.ON, mv.show.value?.phase)
    }

    @Test
    fun listIsKeptWhenOfflineAndClearedForAnotherAccount() = runTest {
        val mv = controller()
        host.lists += Result.success(MvList("\"a\"", setOf(7L)))
        mv.refresh()
        runCurrent()
        assertEquals(setOf(7L), mv.owned.value)
        host.lists += Result.failure(IllegalStateException("断网"))
        mv.refresh()
        runCurrent()
        assertEquals(setOf(7L), mv.owned.value)
        mv.refresh()
        runCurrent()
        assertEquals("没变的清单照旧", setOf(7L), mv.owned.value)
        assertEquals(listOf("", "\"a\"", "\"a\""), host.etags)
        mv.reset()
        assertEquals(emptySet<Long>(), mv.owned.value)
        mv.refresh()
        runCurrent()
        assertEquals("", host.etags.last())
    }

    @Test
    fun reopeningWhileSpeakerIsStillStoppingCancelsTheOldResume() = runTest {
        val stopped = CompletableDeferred<Unit>()
        val far = Far { stopped.await() }
        host.song = null
        host.far = far
        val mv = opened()
        assertEquals(MvPhase.HUSHING, mv.show.value?.phase)
        mv.close()
        assertNull(mv.show.value)
        // 停稳前马上重开；即使音箱随后已停、farOf 不再返回它，也要作废旧恢复并在最后关掉时接着放
        mv.open(FakeMvHost.track(), 7)
        runCurrent()
        host.far = null
        stopped.complete(Unit)
        runCurrent()
        assertEquals(MvPhase.ON, mv.show.value?.phase)
        assertTrue(host.player.playing)
        assertEquals("旧的接着放必须作废，不能把音箱点响", listOf("停"), far.calls)
        mv.close()
        runCurrent()
        assertEquals("最后关掉时原来在放的歌仍要接着放", listOf("停", "接着放"), far.calls)
    }

    @Test
    fun closingReopenedMvBeforeBeginStillResumesTheSpeaker() = runTest {
        val stopped = CompletableDeferred<Unit>()
        val far = Far { stopped.await() }
        host.song = null
        host.far = far
        val mv = opened()
        mv.close()
        host.away = true // 重开后停在流量询问页，还没走到 begin 建新 MvLeave
        mv.open(FakeMvHost.track(), 7)
        runCurrent()
        assertEquals(MvPhase.ASKING, mv.show.value?.phase)
        mv.close()
        stopped.complete(Unit)
        runCurrent()
        assertEquals(listOf("停", "接着放"), far.calls)
    }

    @Test
    fun backgroundSongPlayedThenPausedDoesNotResumeOnClose() = runTest {
        val mv = opened()
        mv.setVisible(false)
        // 后台不再靠 250ms 轮询空转：推进时间不会自己跑 check
        host.song = host.song!!.with(on = true)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals("后台不应靠定时轮询空转", MvPhase.ON, mv.show.value?.phase)
        // 状态流事件到达时才触发 check，歌响起来 MV 立刻让开
        mv.check()
        assertNull("后台歌响起时 MV 应立刻让开", mv.show.value)
        host.song = host.song!!.with(on = false)
        mv.setVisible(true)
        mv.close()
        assertEquals("后台放起来过就不能按打开前续播", listOf("停", "MV", "放开"), host.log)

        // 音箱在后台被放起来又暂停，回前台也不能误续播
        val far = Far().apply { at = MvFar.State.HELD }
        host.song = null
        host.far = far
        mv.open(FakeMvHost.track(), 7)
        runCurrent()
        tick()
        mv.setVisible(false)
        far.at = MvFar.State.PLAYING
        mv.check()
        assertNull("后台音箱响起时 MV 应立刻让开", mv.show.value)
        far.at = MvFar.State.HELD
        mv.setVisible(true)
        mv.close()
        runCurrent()
        assertEquals(listOf("停"), far.calls)
    }

    @Test
    fun retryFailureChecksTheNewSpeakerInsteadOfTheOldOne() = runTest {
        val old = Far { error("没有回应") }.apply { at = MvFar.State.PLAYING }
        val fresh = Far { error("还是没回应") }.apply { at = MvFar.State.PLAYING }
        host.song = null
        host.far = old
        val mv = opened()
        assertEquals(MvPhase.HELD, mv.show.value?.phase)
        old.at = MvFar.State.OTHER
        host.far = fresh
        mv.retry()
        runCurrent()
        assertEquals("应按新对象状态留在说明页而不是误关 MV", MvPhase.HELD, mv.show.value?.phase)
        assertTrue("还是没回应" in mv.show.value!!.why)
    }

    @Test
    fun immediateCheckOnShowEmissionDoesNotMisreadOpeningAsNewcomer() = runTest {
        val mv = controller()
        // 模拟 TrackFerryApp 在 Dispatchers.Main.immediate 上订阅 show，一变非空立刻回调 check()
        val collector = backgroundScope.launch(kotlinx.coroutines.Dispatchers.Unconfined) {
            mv.show.collect { if (it != null) mv.check() }
        }
        mv.open(FakeMvHost.track(), 7)
        runCurrent()
        assertEquals(MvPhase.ON, mv.show.value?.phase)
        assertTrue(host.player.playing)
        collector.cancel()
    }
}
