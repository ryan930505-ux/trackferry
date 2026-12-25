package com.trackferry.nativeapp.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 与 web/tests/mv.test.ts 的停和接部分一一对应。 */
@OptIn(ExperimentalCoroutinesApi::class)
class MvLeaveTest {
    private val said = mutableListOf<String>()

    private class Deck(track: Long?, on: Boolean = true, count: Int = 3) : MvDeck {
        val calls = mutableListOf<String>()
        var now = track?.let { MvDeck.Song("a", it, on, count) }
        override fun song() = now
        override fun toggle() {
            now = now!!.with(on = !now!!.on)
            calls += if (now!!.on) "放" else "停"
        }
        override fun next() {
            now = now!!.with(key = "b", on = true)
            calls += "下一首"
        }
    }

    private class Speaker(
        var at: MvFar.State = MvFar.State.HELD,
        private val halt: suspend () -> Unit = {}
    ) : MvFar {
        val calls = mutableListOf<String>()
        override val name = "客厅小爱"
        override suspend fun stop() { calls += "停"; halt() }
        override fun state() = at
        override suspend fun resume() { calls += "接着放" }
        override suspend fun next() { calls += "下一首" }
    }

    private fun TestScope.leave(deck: MvDeck, far: MvFar? = null, again: () -> MvFar? = { null }) =
        MvLeave(1, deck, far, backgroundScope, again) { said += it }

    @Test
    fun closingResumesAndFinishingGoesOnOnlyOnce() = runTest {
        val a = Deck(1)
        leave(a).back()
        assertEquals(listOf("停", "放"), a.calls)
        val b = Deck(1)
        leave(b).run { done(); back() }
        assertEquals(listOf("停", "下一首"), b.calls)
    }

    @Test
    fun anotherSongComesBackWhenFinished() = runTest {
        val a = Deck(2)
        leave(a).done()
        assertEquals(listOf("停", "放"), a.calls)
    }

    @Test
    fun pausedSongStaysPausedAndSingleSongStops() = runTest {
        val a = Deck(1, on = false)
        leave(a).back()
        assertEquals(emptyList<String>(), a.calls)
        val b = Deck(1, count = 1)
        leave(b).done()
        assertEquals(listOf("停"), b.calls)
    }

    @Test
    fun songThatWasAlreadyPausedStaysPausedWhenFinished() = runTest {
        val a = Deck(1, on = false)
        leave(a).done()
        assertEquals(emptyList<String>(), a.calls)
    }

    @Test
    fun whetherThereIsANextSongIsDecidedAtTheEnd() = runTest {
        val a = Deck(1, count = 1)
        val x = leave(a)
        a.now = a.now!!.with(count = 31)
        x.done()
        assertEquals(listOf("停", "下一首"), a.calls)
        val b = Deck(1, count = 3)
        val y = leave(b)
        b.now = b.now!!.with(count = 1)
        y.done()
        assertEquals(listOf("停"), b.calls)
    }

    @Test
    fun retryLooksAtTheSpeakerAgainFirst() = runTest {
        val held = Speaker(MvFar.State.PLAYING) { error("没有回应") }
        val x = leave(Deck(null), held)
        assertTrue(runCatching { x.hush() }.isFailure)
        held.at = MvFar.State.HELD // 有人在音箱那边停了它
        x.hush()
        x.back()
        runCurrent()
        assertEquals(listOf("停", "接着放"), held.calls)

        for (now in listOf(MvFar.State.GONE, MvFar.State.OTHER)) {
            val a = Speaker(MvFar.State.PLAYING) { error("没有回应") }
            val y = leave(Deck(null), a)
            assertTrue(runCatching { y.hush() }.isFailure)
            a.at = now
            y.hush()
            y.done()
            runCurrent()
            assertEquals(listOf("停"), a.calls)
        }
        assertEquals(emptyList<String>(), said)

        val old = Speaker(MvFar.State.PLAYING) { error("没有回应") }
        val new = Speaker(MvFar.State.PLAYING)
        val z = leave(Deck(null), old) { new }
        assertTrue(runCatching { z.hush() }.isFailure)
        old.at = MvFar.State.OTHER
        z.hush()
        assertEquals("重新点了同一首，还得请它停", listOf("停"), new.calls)
    }

    @Test
    fun changedOrAlreadyPlayingSongIsLeftAlone() = runTest {
        val a = Deck(1)
        val x = leave(a)
        a.now = a.now!!.with(key = "z")
        x.back()
        assertEquals(listOf("停"), a.calls)
        val b = Deck(1)
        val y = leave(b)
        b.now = b.now!!.with(on = true)
        y.back()
        assertEquals(listOf("停"), b.calls)
        val c = Deck(1)
        leave(c).run { drop(); back() }
        assertEquals("睡眠定时到了以后不再响", listOf("停"), c.calls)
    }

    @Test
    fun speakerStopsThenResumesOrGoesOn() = runTest {
        val a = Speaker()
        leave(Deck(null), a).run { hush(); back() }
        runCurrent()
        assertEquals(listOf("停", "接着放"), a.calls)
        val b = Speaker()
        leave(Deck(null), b).run { hush(); done() }
        runCurrent()
        assertEquals(listOf("停", "下一首"), b.calls)
    }

    @Test
    fun speakerThatDidNotStopCanBeAskedAgainAndIsNotResumed() = runTest {
        var bad = true
        val a = Speaker(MvFar.State.PLAYING) { if (bad) error("没有回应") }
        val x = leave(Deck(null), a)
        assertEquals("没有回应", runCatching { x.hush() }.exceptionOrNull()?.message)
        x.back()
        runCurrent()
        assertEquals(listOf("停"), a.calls)
        val y = leave(Deck(null), a)
        assertTrue(runCatching { y.hush() }.isFailure)
        bad = false
        y.hush()
        y.back()
        runCurrent()
        assertEquals(listOf("停", "停", "停", "接着放"), a.calls)
    }

    @Test
    fun closingBeforeSpeakerSettlesWaitsForIt() = runTest {
        val stopped = CompletableDeferred<Unit>()
        val a = Speaker { stopped.await() }
        val x = leave(Deck(null), a)
        val page = backgroundScope.launch { x.hush() }
        runCurrent()
        x.back()
        page.cancel() // 播放页关了，等待停稳的事还要做完
        runCurrent()
        assertEquals(listOf("停"), a.calls)
        stopped.complete(Unit)
        runCurrent()
        assertEquals(listOf("停", "接着放"), a.calls)
    }

    @Test
    fun missingSpeakerSongIsToldAndOtherSongIsNotDisturbed() = runTest {
        val a = Speaker(MvFar.State.GONE)
        leave(Deck(null), a).run { hush(); back() }
        runCurrent()
        assertEquals(listOf("停"), a.calls)
        assertTrue(Regex("客厅小爱.*重新点").containsMatchIn(said.single()))
        val b = Speaker(MvFar.State.OTHER)
        leave(Deck(null), b).run { hush(); done() }
        runCurrent()
        assertEquals(listOf("停"), b.calls)
        assertEquals(1, said.size)
    }
}
