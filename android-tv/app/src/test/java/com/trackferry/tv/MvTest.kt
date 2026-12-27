package com.trackferry.tv

import android.view.KeyEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 前半部分和网页 web/tests/mv.test.ts 是同一批情况；电视没有「歌在别的设备上放」这一种。
class MvTest {
    private class Can(val formats: Set<String>, val tall: Int = 2160) : MvCan {
        override fun picture(mime: String, width: Int, height: Int) = mime in formats && height <= tall
        override fun sound(mime: String) = mime in formats
    }
    private val plain = Can(setOf("video/avc", "video/x-vnd.on2.vp9", "audio/mp4a-latm", "audio/opus"))
    private val rich = Can(plain.formats + setOf("video/hevc", "audio/ac3"))

    private fun item(id: Long = 1, container: String = "mp4", video: String = "h264", audio: String = "aac", width: Int = 1920, height: Int = 1080) =
        MvItem(id, "x$id", container, video, audio, width, height, 240_000)

    // ---- 放不放得了、选哪一个

    @Test fun pictureAndSoundMustBothBeKnown() {
        assertEquals(MvFit.Yes, mvVerdict(item(), plain).fit)
        assertEquals(MvFit.No, mvVerdict(item(video = "hevc"), plain).fit)
        assertEquals(MvFit.Yes, mvVerdict(item(video = "hevc"), rich).fit)
        assertEquals("没有声音的视频照样能放", MvFit.Yes, mvVerdict(item(audio = ""), plain).fit)
    }

    @Test fun unheardSoundIsSaidBeforehand() {
        assertEquals(MvVerdict(MvFit.No, MvPart.Sound, "AC3"), mvVerdict(item(audio = "ac3"), plain))
        assertTrue(mvWhyNot(mvVerdict(item(audio = "ac3"), plain)).contains(Regex("声音.*AC3")))
        assertTrue(mvWhyNot(mvVerdict(item(video = "hevc"), plain)).contains(Regex("画面.*HEVC")))
        assertTrue(mvWhyNot(mvVerdict(item(container = "wmv", video = "", audio = ""), plain)).contains("WMV"))
    }

    @Test fun unknownFormatsAreTried() {
        assertEquals(MvFit.Try, mvVerdict(item(video = "", audio = ""), plain).fit)
        assertEquals(MvFit.Try, mvVerdict(item(audio = "没见过"), plain).fit)
        assertEquals("比系统报的能力大，排在后面但不判死", MvFit.Try, mvVerdict(item(width = 3840, height = 2160), Can(plain.formats, 1080)).fit)
    }

    @Test fun playableFirstThenSharpest() {
        val uhd = item(1, video = "hevc", width = 3840, height = 2160)
        val low = item(2, width = 640, height = 360)
        val hd = item(3)
        val hd2 = item(4)
        assertEquals(3L, mvChoose(listOf(uhd, low, hd, hd2), plain)?.id)
        assertEquals(1L, mvChoose(listOf(uhd, low, hd), rich)?.id)
        assertEquals("解不动 4K 就放 1080p", 3L, mvChoose(listOf(uhd, low, hd), Can(rich.formats, 1080))?.id)
        assertNull(mvChoose(listOf(uhd), plain))
        assertNull(mvChoose(emptyList(), plain))
    }

    @Test fun sharpnessReadsAsPeopleSayIt() = assertEquals(listOf("4K", "1080p", "1080p", "720p", "360p", ""),
        listOf(3840 to 2160, 1920 to 800, 1080 to 1920, 1280 to 720, 640 to 360, 0 to 0).map { (w, h) -> mvSharpness(w, h) })

    // ---- 歌怎么停、怎么接

    internal class Deck(var track: Long?, var on: Boolean = true, var count: Int = 3) : MvDeck {
        val did = mutableListOf<String>()
        var key = "a"
        var free = false
        var entries = listOf("1", "2", "3")
        var at = 0
        var late: (() -> Unit)? = null
        override val volume = 1f
        override fun song() = track?.let { MvOn(key, it, on, count, entries[at]) }
        override fun holds(entry: String) = entry in entries
        override fun later(then: () -> Unit) { late = then }
        override fun pause() { on = false; did += "停" }
        override fun free() { free = true }
        override fun ready() { free = false }
        override fun resume() { on = true; free = false; did += "放" }
        override fun seek(ms: Long) { did += "到${ms / 1000}秒" }
        override fun next() { key = "b"; track = 99; on = true; free = false; did += "下一首" }
    }

    @Test fun closingGoesOnWithTheSongAndTheEndWithTheNext() {
        val a = Deck(1)
        val x = MvLeave(1, a)
        assertTrue("看的时候歌不占着解码器", a.free)
        x.back()
        assertEquals(listOf("停", "放"), a.did)
        val b = Deck(1)
        MvLeave(1, b).run { done(); back() }
        assertEquals("只接一次", listOf("停", "下一首"), b.did)
    }

    @Test fun anotherSongsMvGoesBackToTheSong() {
        val a = Deck(2)
        MvLeave(1, a).done()
        assertEquals(listOf("停", "放"), a.did)
    }

    @Test fun aStoppedSongStaysStoppedAndALoneOneStops() {
        val a = Deck(1, on = false)
        MvLeave(1, a).back()
        assertEquals(emptyList<String>(), a.did)
        assertFalse("解码器要还回去", a.free)
        val b = Deck(1, count = 1)
        MvLeave(1, b).done()
        assertEquals(listOf("停"), b.did)
        val c = Deck(null)
        MvLeave(1, c).done()
        assertEquals(emptyList<String>(), c.did)
    }

    @Test fun theEndOnlyGoesOnWhenTheSongWasPlaying() {
        val a = Deck(1, on = false)
        MvLeave(1, a).done()
        assertEquals("本来停着的，看完也停着", emptyList<String>(), a.did)
        assertFalse(a.free)
        val b = Deck(2, on = false)
        MvLeave(1, b).done()
        assertEquals(emptyList<String>(), b.did)
    }

    @Test fun whetherItIsTheOnlySongIsAskedAtTheEnd() {
        val a = Deck(1, count = 1)
        MvLeave(1, a).run { a.count = 2; done() }
        assertEquals("看的时候加了歌，就有下一首", listOf("停", "下一首"), a.did)
        val b = Deck(1, count = 3)
        MvLeave(1, b).run { b.count = 1; done() }
        assertEquals(listOf("停"), b.did)
    }

    @Test fun aSongChangedOrStartedElsewhereIsLeftAlone() {
        val a = Deck(1)
        val x = MvLeave(1, a)
        a.key = "z"
        x.back()
        assertEquals(listOf("停"), a.did)
        val b = Deck(1)
        val y = MvLeave(1, b)
        b.on = true
        y.back()
        assertEquals(listOf("停"), b.did)
        val c = Deck(1)
        MvLeave(1, c).run { drop(); back() }
        assertEquals(listOf("停"), c.did)
    }

    // ---- 从点开到关掉

    private class Video(val item: MvItem, val from: Long) : MvVideo {
        override var on = false
        override var position = from
        var asleep = false
        var released = false
        override fun seek(ms: Long) { position = ms }
        override fun sleep() { asleep = true }
        override fun wake() { asleep = false }
        override fun release() { released = true }
    }
    private inner class Stage(val deck: Deck, var found: List<MvItem>, can: MvCan = plain, ask: (suspend () -> List<MvItem>)? = null) {
        val opened = mutableListOf<Video>()
        var closed = false
        val show = MvShow(MvSong(1, "夜航船", "雾港乐队"), deck, can, CoroutineScope(Dispatchers.Unconfined), ask ?: { found },
            { _, item, at -> Video(item, at).also { opened += it } }, { closed = true })
        val now get() = opened.last()
    }

    @Test fun playsFromTheStartWithTheSongStopped() {
        val s = Stage(Deck(1), listOf(item()))
        s.show.start()
        assertEquals(MvPhase.On, s.show.phase)
        assertEquals(listOf("停"), s.deck.did)
        assertTrue(s.now.on)
        assertEquals(0L, s.now.from)
        s.show.close()
        assertTrue(s.now.released && s.closed)
        assertEquals(listOf("停", "放"), s.deck.did)
    }

    @Test fun theSongNeverStopsForAnUnplayableMv() {
        val s = Stage(Deck(1), listOf(item(audio = "ac3")))
        s.show.start()
        assertEquals(MvPhase.Blocked, s.show.phase)
        assertTrue(s.show.why.contains("AC3") && s.show.songOn)
        s.show.songStarted()
        assertFalse("歌在放是应该的，说明还要留着", s.closed)
        s.show.close()
        assertEquals(emptyList<String>(), s.deck.did)
    }

    @Test fun aFormatFoundOutLateFallsBackThenGivesTheSongBack() {
        val s = Stage(Deck(1), listOf(item(1, audio = ""), item(2, width = 640, height = 360, audio = "")))
        s.show.start()
        val first = s.now
        s.show.refused(first, MvVerdict(MvFit.No, MvPart.Sound, "DTS"))
        assertTrue(first.released)
        assertEquals("还有别的就换着放", 2L, s.now.item.id)
        s.show.refused(first, MvVerdict(MvFit.No, MvPart.Sound, "DTS"))
        assertEquals("旧的那个再说什么都不算", MvPhase.On, s.show.phase)
        s.show.refused(s.now, MvVerdict(MvFit.No, MvPart.Sound, "DTS"))
        assertEquals(MvPhase.Blocked, s.show.phase)
        assertTrue(s.show.why.contains("DTS"))
        assertEquals(listOf("停", "放"), s.deck.did)
    }

    @Test fun aBreakCanBeRetriedFromWhereItWas() {
        val s = Stage(Deck(1), listOf(item(1), item(2)))
        s.show.start()
        s.show.swap(item(2))
        assertEquals("换一个从头放，歌不再动", 0L, s.now.from)
        s.show.drawn(s.now)
        s.now.position = 61_000
        s.show.broke(s.now, MvFault.Broken)
        assertEquals(MvPhase.Failed, s.show.phase)
        assertTrue(s.now.released)
        assertEquals("断了不自动接歌", listOf("停"), s.deck.did)
        assertTrue("断了也能换另一个", s.show.another)
        s.show.retry()
        assertEquals(2L to 61_000L, s.now.item.id to s.now.from)
        s.show.broke(s.now, MvFault.Gone)
        s.found = emptyList()
        s.show.retry()
        assertTrue(s.show.why.contains("不在了"))
        s.show.close()
        assertEquals(listOf("停", "放"), s.deck.did)
    }

    // ---- 车机没网，退回听歌

    /** 放到 83 秒、缓冲见底的一个 MV。 */
    private fun drained(deck: Deck) = Stage(deck, listOf(item())).also {
        it.show.start()
        it.show.drawn(it.now)
        it.now.position = 83_000
        it.show.state(it.now, wants = true, buffering = true, length = 240_000)
    }

    @Test fun withoutNetworkTheSongGoesOnFromWhereTheMvWas() {
        val s = drained(Deck(1))
        s.show.cut()
        assertTrue(s.closed && s.now.released)
        assertEquals(listOf("停", "到83秒", "放"), s.deck.did)
        s.show.cut()
        assertEquals("只退一次", 3, s.deck.did.size)
        val idle = drained(Deck(1, on = false))
        idle.show.cut()
        assertEquals("看的就是这首的 MV，声音接着响", listOf("到83秒", "放"), idle.deck.did)
        val other = drained(Deck(2))
        other.show.cut()
        assertEquals("别的歌的 MV：回到原来那首自己的秒数", listOf("停", "放"), other.deck.did)
        val still = drained(Deck(2, on = false))
        still.show.cut()
        assertEquals("原来停着的别的歌不会响", emptyList<String>(), still.deck.did)
    }

    @Test fun aBufferedMvStaysAndAPausedOneStaysSilent() {
        val s = drained(Deck(1))
        s.show.state(s.now, wants = true, buffering = false, length = 240_000)
        s.show.cut()
        assertFalse("还有缓冲就接着看", s.closed)
        s.show.hold(false)
        s.show.state(s.now, wants = false, buffering = true, length = 240_000)
        s.show.cut()
        assertTrue(s.closed)
        assertEquals("按过暂停：挪到位置，不出声", listOf("停", "到83秒"), s.deck.did)
        assertFalse("解码器还给歌", s.deck.free)
        val away = drained(Deck(1))
        away.show.pause(); away.show.resumed()
        away.show.cut()
        assertEquals("离开过前台的也等人按", listOf("停", "到83秒"), away.deck.did)
    }

    @Test fun aMvThatNeverShowedLeavesTheSongWhereItWas() {
        val s = Stage(Deck(1), listOf(item()))
        s.show.start()
        s.show.cut()
        assertEquals(listOf("停", "放"), s.deck.did)
        val asking = Stage(Deck(1), emptyList(), ask = { kotlinx.coroutines.awaitCancellation() })
        asking.show.start()
        asking.show.cut()
        assertTrue(asking.closed)
        assertEquals("歌一直没停过", emptyList<String>(), asking.deck.did)
    }

    @Test fun onlyABrokenLineCountsAsStranded() {
        val broken = drained(Deck(1))
        broken.show.broke(broken.now, MvFault.Broken)
        assertTrue(broken.show.stranded)
        broken.show.cut()
        assertEquals(listOf("停", "到83秒", "放"), broken.deck.did)
        val gone = drained(Deck(1))
        gone.show.broke(gone.now, MvFault.Gone)
        assertFalse("文件没了要让人看到原因", gone.show.stranded)
        val unfit = Stage(Deck(1), listOf(item(audio = "ac3")))
        unfit.show.start()
        assertFalse(unfit.show.stranded)
    }

    @Test fun aSongStartedFromAPhoneClosesTheMv() {
        val s = Stage(Deck(1), listOf(item()))
        s.show.start()
        s.deck.on = true
        s.show.songStarted()
        assertTrue(s.closed && s.now.released)
        assertEquals("不再替它停或放", listOf("停"), s.deck.did)
    }

    @Test fun theEndPlaysTheNextSongOnce() {
        val s = Stage(Deck(1), listOf(item()))
        s.show.start()
        val v = s.now
        s.show.ended(v)
        s.show.ended(v)
        assertEquals(listOf("停", "下一首"), s.deck.did)
    }

    @Test fun nextLeavesTheMvForTheNextSong() {
        val a = Stage(Deck(2), listOf(item()))
        a.show.start()
        a.show.next()
        assertEquals("从别处点开的也是放列表里的下一首", listOf("停", "下一首"), a.deck.did)
        val b = Stage(Deck(2, count = 1), listOf(item()))
        b.show.start()
        b.show.next()
        assertEquals("没有下一首就回到原来的歌", listOf("停", "放"), b.deck.did)
        val c = Stage(Deck(1, count = 1), listOf(item()))
        c.show.start()
        c.show.next()
        assertEquals(listOf("停"), c.deck.did)
        assertTrue(a.closed && b.closed && c.closed)
    }

    @Test fun leavingTheScreenPausesUntilAskedAgain() {
        val s = Stage(Deck(1), listOf(item()))
        s.show.start()
        s.show.pause()
        s.show.sleep()
        assertTrue(!s.now.on && s.now.asleep)
        s.show.wake()
        s.show.resumed()
        assertTrue("回来停在原处，等人按", !s.now.on && !s.now.asleep && !s.closed)
        s.show.toggle()
        assertTrue(s.now.on)
    }

    @Test fun leavingBeforeItOpensKeepsTheSong() {
        val reply = CompletableDeferred<List<MvItem>>()
        val s = Stage(Deck(1), emptyList(), ask = { reply.await() })
        s.show.start()
        s.show.pause()
        reply.complete(listOf(item()))
        assertTrue(s.closed && s.opened.isEmpty())
        assertEquals(emptyList<String>(), s.deck.did)
    }

    @Test fun closingWhileItOpensNeverStartsTheVideo() {
        for (stop in listOf<(MvShow) -> Unit>({ it.close() }, { it.close(MvEnd.Away) }, { it.next() }, { it.pause(); it.resumed() })) {
            // 不理会取消的回答，晚到了也不算
            val late = mutableListOf<kotlin.coroutines.Continuation<List<MvItem>>>()
            val s = Stage(Deck(1), emptyList(), ask = { kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn { late += it; kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED } })
            s.show.start()
            stop(s.show)
            late.single().resumeWith(Result.success(listOf(item())))
            assertTrue(s.closed && s.opened.isEmpty())
        }
    }

    @Test fun pausedWhileOpeningStaysPaused() {
        var reply = CompletableDeferred<List<MvItem>>()
        val s = Stage(Deck(1), emptyList(), ask = { reply.await() })
        s.show.start()
        s.show.toggle()
        reply.complete(listOf(item()))
        assertTrue("打开途中按了暂停", !s.now.on && !s.show.on)
        s.show.broke(s.now, MvFault.Broken)
        reply = CompletableDeferred()
        s.show.retry()
        s.show.pause()
        s.show.resumed()
        reply.complete(listOf(item()))
        assertFalse("重试途中离开过，回来等人按", s.now.on)
        s.show.toggle()
        assertTrue(s.now.on)
    }

    @Test fun pausingWhileItOpensStopsTheSongRightAway() {
        for (stop in listOf<(MvShow) -> Unit>({ it.hold(false) }, { it.toggle() }, { it.songPaused() })) {
            fun stage(reply: CompletableDeferred<List<MvItem>>) = Stage(Deck(1), emptyList(), ask = { reply.await() }).also { it.show.start(); stop(it.show) }
            val slow = CompletableDeferred<List<MvItem>>()
            val a = stage(slow)
            assertEquals("不等 MV 打开", listOf("停"), a.deck.did)
            slow.complete(listOf(item()))
            assertFalse("打开后也停着", a.now.on || a.show.on)
            a.show.close()
            assertEquals("退出也不响", listOf("停"), a.deck.did)
            assertFalse(a.deck.free)

            val broken = CompletableDeferred<List<MvItem>>()
            val b = stage(broken)
            broken.completeExceptionally(java.io.IOException("断了"))
            assertEquals(MvPhase.Failed, b.show.phase)
            assertFalse("没能打开，不是停下了", b.show.started)
            b.show.close()
            assertEquals("打不开也停着", listOf("停"), b.deck.did)

            val c = stage(CompletableDeferred())
            c.show.cut()
            assertEquals("没网退回来也停着", listOf("停"), c.deck.did)

            val again = CompletableDeferred<List<MvItem>>()
            val d = stage(again)
            d.show.hold(true)
            again.complete(listOf(item()))
            assertTrue(d.now.on)
            d.show.close()
            assertEquals("又按了播放，看完接着放歌", listOf("停", "放"), d.deck.did)

            val e = stage(CompletableDeferred())
            e.show.pause()
            assertTrue("离开时还没打开就算了", e.closed)
            assertEquals(listOf("停"), e.deck.did)
        }
    }

    @Test fun pausingWhileItOpensLeavesANewlySentSongAlone() {
        val reply = CompletableDeferred<List<MvItem>>()
        val s = Stage(Deck(1), emptyList(), ask = { reply.await() })
        s.show.start()
        s.deck.run { key = "n"; track = 9; entries = listOf("8", "9") }
        s.show.hold(false)
        assertTrue("刚接力过来的歌不能停", s.deck.on)
        reply.complete(listOf(item()))
        assertTrue(s.closed && s.opened.isEmpty() && s.deck.on)
        assertEquals(emptyList<String>(), s.deck.did)
    }

    @Test fun playKeysBelongToTheSongOnceTheMvIsOut() {
        val a = Stage(Deck(1), listOf(item(audio = "ac3")))
        a.show.start()
        a.show.songHold(null)
        a.show.songHold(null)
        assertEquals("放不了时管的是歌，说明还留着", listOf("停", "放"), a.deck.did)
        assertFalse(a.closed)

        val b = Stage(Deck(1), listOf(item()))
        b.show.start()
        b.show.broke(b.now, MvFault.Broken)
        b.show.hold(true)
        assertFalse("断了以后视频不能再动", b.show.songOn || b.now.on && !b.now.released)
        b.show.songHold(true)
        assertTrue("按播放就回到歌", b.closed && b.deck.on && !b.deck.free)
        assertEquals(listOf("停", "放"), b.deck.did)

        val c = Stage(Deck(1), listOf(item()))
        c.show.start()
        c.show.close()
        c.show.toggle()
        c.show.songHold(false)
        assertEquals("关掉后马上归歌", listOf("停", "放", "停"), c.deck.did)
    }

    @Test fun aNewListSentWhileOpeningWinsOverTheMv() {
        fun opening(deck: Deck, change: (Stage) -> Unit): Stage {
            val reply = CompletableDeferred<List<MvItem>>()
            val s = Stage(deck, emptyList(), ask = { reply.await() })
            s.show.start()
            change(s)
            reply.complete(listOf(item()))
            return s
        }
        fun Deck.load() { key = "n"; track = 9; entries = listOf("8", "9"); at = 0; on = true }
        for (told in listOf(true, false)) for (deck in listOf(Deck(1), Deck(1, on = false), Deck(null))) {
            val s = opening(deck) { it.deck.load(); if (told) it.show.songStarted() }
            assertTrue(s.closed && s.opened.isEmpty())
            assertEquals("新歌不能被停", emptyList<String>(), deck.did)
        }
        val same = opening(Deck(1)) { it.show.songStarted() }
        assertTrue("打开前就在放的不算", !same.closed && same.now.on)
        val onward = opening(Deck(1)) { it.deck.at = 1; it.deck.key = "b"; it.show.songStarted() }
        assertTrue("同一份列表自己放到下一首不算", !onward.closed && onward.now.on)
        val again = opening(Deck(1)) { it.deck.on = false; it.show.songPaused(); it.deck.on = true; it.show.songStarted() }
        assertTrue("遥控停了又放，听最后一次的", again.closed && again.deck.on)
    }

    @Test fun aPauseByTheUserKeepsTheSongQuietAfterwards() {
        fun stage(track: Long = 1) = Stage(Deck(track), listOf(item(), item(2))).also { it.show.start() }
        for (stop in listOf<(MvShow) -> Unit>({ it.hold(false) }, { it.songPaused() })) {
            val a = stage()
            stop(a.show)
            assertFalse("MV 也停住", a.now.on || a.show.on)
            a.show.close()
            assertEquals("退出不接着放", listOf("停"), a.deck.did)
            assertFalse("解码器照样还回去", a.deck.free)
            for (track in listOf(1L, 2L)) {
                val b = stage(track)
                stop(b.show)
                b.show.ended(b.now)
                assertEquals("看完也不放", listOf("停"), b.deck.did)
            }
            val c = stage()
            stop(c.show)
            c.show.hold(true)
            c.show.close()
            assertEquals("又按了播放，以最后一次为准", listOf("停", "放"), c.deck.did)
            val d = stage()
            stop(d.show)
            d.show.refused(d.now.also { d.show.drawn(it) }, MvVerdict(MvFit.No, MvPart.Sound, "DTS"))
            assertEquals("放不了时也不接", listOf("停"), d.deck.did)
        }
        for (stop in listOf<(MvShow) -> Unit>({ it.songHold(false) }, { it.songPaused() })) {
            val a = stage()
            a.show.broke(a.now, MvFault.Broken)
            stop(a.show)
            a.show.close()
            assertFalse("断流后按过暂停", a.deck.on)
            val b = stage()
            b.show.broke(b.now, MvFault.Broken)
            stop(b.show)
            b.show.songHold(true)
            assertTrue(b.closed && b.deck.on)
            val c = stage()
            c.show.broke(c.now, MvFault.Broken)
            stop(c.show)
            c.show.retry()
            c.show.close()
            assertTrue("重试就是要放", c.deck.on)
        }
        val away = stage()
        away.show.pause()
        away.show.resumed()
        away.show.close()
        assertTrue("按主页键不算用户按了暂停", away.deck.on)
    }

    @Test fun aLateRetryDoesNotReplaceWhatWasPicked() {
        val replies = ArrayDeque(listOf(CompletableDeferred(listOf(item(1), item(2))), CompletableDeferred<List<MvItem>>()))
        val late = replies.last()
        val s = Stage(Deck(1), emptyList(), ask = { replies.removeFirst().await() })
        s.show.start()
        s.show.broke(s.now, MvFault.Broken)
        s.show.retry()
        s.show.swap(item(2))
        late.complete(listOf(item(1), item(2)))
        assertEquals(2L, s.now.item.id)
        assertEquals(2, s.opened.size)
        assertEquals(MvPhase.On, s.show.phase)
    }

    @Test fun closingBeforeTheSongPlayerIsBackStillGoesOn() {
        val s = Stage(Deck(1), listOf(item()))
        s.show.start()
        s.show.pause()
        s.deck.track = null // 回来时歌的播放器还没接上
        s.show.resumed()
        s.show.close()
        assertEquals(listOf("停"), s.deck.did)
        s.deck.track = 1
        s.deck.late?.invoke()
        assertEquals("接上以后再接着放", listOf("停", "放"), s.deck.did)
        val none = Deck(null)
        MvLeave(1, none).back()
        assertNull("本来就没歌，不用等", none.late)
    }

    @Test fun nothingPlaysInTheBackground() {
        val s = Stage(Deck(1), listOf(item()))
        s.show.start()
        s.show.pause()
        s.show.sleep()
        s.show.hold(true)
        assertFalse(s.now.on || s.show.on)
        s.show.wake()
        s.show.resumed()
        s.show.hold(true)
        assertTrue(s.now.on)
    }

    @Test fun playKeysAreTheSongsWhilePickingAfterTheMvStopped() {
        val a = Stage(Deck(1), listOf(item()))
        a.show.start()
        assertFalse(a.show.out)
        a.show.broke(a.now, MvFault.Broken)
        assertTrue("断了", a.show.out)
        val b = Stage(Deck(1), listOf(item(audio = "ac3")))
        b.show.start()
        assertTrue("放不了", b.show.out)
    }

    @Test fun restingWaitsForTheFingerToLift() {
        for (mode in listOf(MvMode.Buttons, MvMode.Stage)) {
            assertFalse(mvRests(true, true, mode, holding = true))
            assertTrue(mvRests(true, true, mode, holding = false))
        }
    }

    @Test fun puttingTheButtonsAwayIsNotATouch() {
        assertEquals(mvRests(true, true, MvMode.Buttons), mvRests(true, true, MvMode.Stage))
        for (still in listOf(mvRests(false, true, MvMode.Stage), mvRests(true, false, MvMode.Buttons), mvRests(true, true, MvMode.Pick), mvRests(true, true, MvMode.Notice)))
            assertEquals("这些时候不收", false, still)
    }

    @Test fun seekingNeverFallsOffTheEnd() {
        val s = Stage(Deck(1), listOf(item()))
        s.show.start()
        s.show.seek(999_000)
        assertEquals(239_000L, s.now.position)
        s.show.seek(-5)
        assertEquals(0L, s.now.position)
    }

    // ---- 遥控器

    private fun press(code: Int, mode: MvMode, repeat: Int = 0) = mvKey(code, mode, true, repeat)

    @Test fun arrowsSeekUntilTheButtonsAreOut() {
        assertEquals(MvDo.Rewind, press(KeyEvent.KEYCODE_DPAD_LEFT, MvMode.Stage))
        assertEquals(MvDo.Forward, press(KeyEvent.KEYCODE_DPAD_RIGHT, MvMode.Stage, 7))
        assertEquals(MvDo.Pass, press(KeyEvent.KEYCODE_DPAD_RIGHT, MvMode.Buttons))
        for (key in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)) assertEquals(MvDo.Show, press(key, MvMode.Stage))
        assertEquals(MvDo.Hide, press(KeyEvent.KEYCODE_DPAD_UP, MvMode.Buttons))
        assertEquals("焦点不能掉到按钮外面", MvDo.None, press(KeyEvent.KEYCODE_DPAD_DOWN, MvMode.Buttons))
    }

    @Test fun okPausesAndHoldingItDoesNotFlicker() {
        assertEquals(MvDo.Toggle, press(KeyEvent.KEYCODE_DPAD_CENTER, MvMode.Stage))
        assertEquals(MvDo.None, press(KeyEvent.KEYCODE_DPAD_CENTER, MvMode.Stage, 1))
        assertEquals("按钮打开时交给按钮", MvDo.Pass, press(KeyEvent.KEYCODE_DPAD_CENTER, MvMode.Buttons))
    }

    @Test fun mediaKeysWorkEverywhereAndNeverReachTheSong() {
        for (mode in listOf(MvMode.Stage, MvMode.Buttons, MvMode.Pick)) {
            assertEquals(MvDo.Toggle, press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, mode))
            assertEquals(MvDo.Play, press(KeyEvent.KEYCODE_MEDIA_PLAY, mode))
            assertEquals(MvDo.Pause, press(KeyEvent.KEYCODE_MEDIA_PAUSE, mode))
            assertEquals(MvDo.Restart, press(KeyEvent.KEYCODE_MEDIA_PREVIOUS, mode))
            assertEquals("停止当暂停，关掉 MV 会让歌响起来", MvDo.Pause, press(KeyEvent.KEYCODE_MEDIA_STOP, mode))
            assertEquals(MvDo.None, mvKey(KeyEvent.KEYCODE_MEDIA_STOP, mode, false))
            assertEquals("按住时后面几下会落到歌上，松手才关", MvDo.None, press(KeyEvent.KEYCODE_MEDIA_NEXT, mode, 3))
            assertEquals(MvDo.Next, mvKey(KeyEvent.KEYCODE_MEDIA_NEXT, mode, false))
        }
        for ((key, act) in listOf(
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to MvDo.SongToggle,
            KeyEvent.KEYCODE_MEDIA_PLAY to MvDo.SongPlay,
            KeyEvent.KEYCODE_MEDIA_PAUSE to MvDo.SongPause,
            KeyEvent.KEYCODE_MEDIA_STOP to MvDo.SongPause,
        )) {
            assertEquals("说原因时 MV 不占声音，播放和停止键都归歌", act, press(key, MvMode.Notice))
            assertEquals(MvDo.None, press(key, MvMode.Notice, 1))
            assertEquals(MvDo.None, mvKey(key, MvMode.Notice, false))
        }
    }

    @Test fun thereIsAlwaysAButtonToHoldFocusUntilThePictureIsOut() {
        for (phase in listOf(MvPhase.Opening, MvPhase.On)) assertEquals(MvMode.Buttons, mvMode(phase, seen = false, buttons = false, picking = false))
        assertEquals(MvMode.Stage, mvMode(MvPhase.On, seen = true, buttons = false, picking = false))
        for (phase in listOf(MvPhase.Blocked, MvPhase.Failed)) for (seen in listOf(true, false))
            assertEquals(MvMode.Notice, mvMode(phase, seen, buttons = true, picking = false))
        assertNull("还没出画面时返回就是不看了", mvBack(MvMode.Buttons, seen = false))
    }

    @Test fun backPutsThingsAwayBeforeLeaving() {
        assertEquals(MvMode.Buttons, mvBack(MvMode.Pick))
        assertEquals(MvMode.Stage, mvBack(MvMode.Buttons))
        assertNull(mvBack(MvMode.Stage))
        assertNull(mvBack(MvMode.Notice))
    }

    @Test fun holdingAnArrowSpeedsUp() {
        val jump = MvJump()
        assertEquals(10_000L, jump.step(0, 1_000))
        assertEquals("按住时系统一秒发二十下，不能每下都跳", 0L, jump.step(1, 1_050))
        assertEquals(10_000L, jump.step(2, 1_400))
        assertEquals(20_000L, jump.step(30, 3_500))
        assertEquals(30_000L, jump.step(80, 6_500))
        assertEquals("松开再按从头来", 10_000L, jump.step(0, 6_600))
    }

    // ---- 取流地址

    @Test fun onlyTheMvAddressIsLetThrough() {
        assertEquals(12L to 7L, mvOf(mvUrl(12, 7).toHttpUrl()))
        val at = "https://trackferry.invalid/api/tv/v1"
        for (bad in listOf("$at/mv", "$at/mv/12", "$at/mv/12/stream", "$at/mv/12/stream?v=x", "$at/mv/12/stream?v=7&token=1", "$at/mv/../audio?v=7",
            "$at/mv/12%2F..%2F..%2Fapp/stream?v=7", "$at/audio?track=12", "$at/sync?v=7", "https://music.example.com/api/tv/v1/mv/12/stream?v=7"))
            assertNull(bad, mvOf(bad.toHttpUrl()))
    }
}
