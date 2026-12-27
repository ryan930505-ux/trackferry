package com.trackferry.tv

import com.trackferry.tv.CarPageKit.list
import com.trackferry.tv.CarPageKit.progress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 每种状态都说得清、都有下一步。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class CarKeepWordsTest {
    private val lists = listOf(list("playlist", "p", "路上", (1L..10L).toList()))
    private val half = (6L..10L).associateWith { KeepPhase.Pending }
    private fun say(p: KeepProgress, offline: Boolean = false, rested: Boolean = false) =
        keepNotice(p.summary, faultsOf(p.songs.values), offline, rested) { "${it / 1_000_000} MB" }

    @Test fun everyStateNamesItsNextStep() {
        val next = mapOf(
            KeepStatus.StorageError to KeepAct.Again, KeepStatus.Saving to KeepAct.Pause, KeepStatus.Paused to KeepAct.Resume,
            KeepStatus.Metered to KeepAct.Once, KeepStatus.NoSpace to KeepAct.Clean, KeepStatus.Failed to KeepAct.Retry,
        )
        for (status in KeepStatus.entries) {
            val notice = say(progress(status, lists, half))
            assertTrue("$status", notice.title.isNotBlank() && notice.detail.isNotBlank())
            assertEquals("$status", next[status] ?: KeepAct.Songs, notice.acts.first())
            assertEquals("$status 都能去听歌", KeepAct.Songs, notice.acts.last())
            assertFalse("$status 不提视频", (notice.title + notice.detail).contains("MV"))
        }
    }

    @Test fun onlyThingsForTheUserAreIssues() {
        val asks = setOf(KeepStatus.StorageError, KeepStatus.Metered, KeepStatus.NoSpace, KeepStatus.Failed)
        for (status in KeepStatus.entries) {
            val now = progress(status, lists, half)
            assertEquals("$status", status in asks, issueOf(now) != null)
            assertEquals("$status 和存歌页的醒目提示一致", say(now).alert, issueOf(now) != null)
        }
    }

    @Test fun seenIssuesComeBackOnlyWhenSomethingIsNew() {
        fun at(status: KeepStatus, phases: Map<Long, KeepPhase> = emptyMap()) = progress(status, lists, phases)
        fun seen(now: KeepProgress) = KeepSeen().plus(issueOf(now)!!)
        fun KeepSeen.shows(now: KeepProgress) = !covers(issueOf(now)!!)
        val space = at(KeepStatus.NoSpace, half)
        assertFalse(seen(space).shows(space))
        assertFalse("腾出一点、还差几首", seen(space).settle(at(KeepStatus.Saving, half - 6L)).shows(at(KeepStatus.NoSpace, half - 6L)))
        assertTrue("又勾了放不下的", seen(space).shows(at(KeepStatus.NoSpace, half + (1L to KeepPhase.Pending))))
        assertTrue("存齐后再放不下是新的", seen(space).settle(at(KeepStatus.Complete)).shows(space))
        val failed = at(KeepStatus.Failed, mapOf(1L to KeepPhase.Failed, 2L to KeepPhase.Missing))
        assertFalse("别的歌在存，不算解决", seen(failed).settle(failed.copy(status = KeepStatus.Saving)).shows(failed))
        assertTrue("重试后还是没存下", seen(failed).settle(at(KeepStatus.Saving, mapOf(1L to KeepPhase.Pending, 2L to KeepPhase.Missing))).shows(failed))
        assertFalse("还没读出来不算解决", seen(failed).settle(KeepProgress()).shows(failed))
        assertTrue("换了服务器", seen(failed).shows(failed.copy(owner = "x")))
        val check = at(KeepStatus.Metered) // 歌都齐了，只是要查歌单更新
        assertFalse("断网又连上", seen(check).settle(at(KeepStatus.Complete)).shows(check))
        val broken = at(KeepStatus.StorageError)
        assertFalse(seen(broken).settle(KeepProgress()).shows(broken))
        assertTrue(seen(broken).settle(at(KeepStatus.Complete)).shows(broken))
    }

    @Test fun meteredGivesThreeChoicesAndTheTraffic() {
        val notice = say(progress(KeepStatus.Metered, lists, half))
        assertEquals(listOf(KeepAct.Once, KeepAct.Always, KeepAct.NotNow), notice.acts.take(3))
        assertTrue(notice.detail, notice.detail.contains("36 MB 流量"))
    }

    @Test fun savingTellsTimeAndWhatWentWrong() {
        assertTrue(say(progress(KeepStatus.Saving, lists, half, left = 480)).detail.contains("大约还要 8 分钟"))
        assertTrue(say(progress(KeepStatus.Saving, lists, half)).detail.contains("还在算要多久"))
        val rough = say(progress(KeepStatus.Saving, lists, half + (6L to KeepPhase.Missing), short = 2, shortBytes = 9_000_000))
        assertTrue(rough.detail, rough.detail.contains("2 首放不下，还差 9 MB") && rough.detail.contains("1 首没存下"))
        assertTrue(KeepAct.Which in rough.acts)
        assertEquals("不到 1 分钟", timeLeft(20))
        assertEquals("大约还要 1 小时", timeLeft(3_600))
        assertEquals("大约还要 1 小时 20 分钟", timeLeft(4_800))
    }

    @Test fun allStoredWhileBackfillingSaysSafeToListen() {
        val saving = progress(KeepStatus.Saving, lists)
        val savingNotice = say(saving)
        assertEquals("10 首都存好了", savingNotice.title)
        assertEquals("没网也能听。还在补封面和歌词。", savingNotice.detail)
        assertEquals(listOf(KeepAct.Pause, KeepAct.Songs), savingNotice.acts)
        assertEquals("10 首都存好了", keepLine(saving.summary, savingNotice))
        val offline = progress(KeepStatus.Offline, lists)
        val offlineNotice = say(offline)
        assertEquals("10 首都存好了", offlineNotice.title)
        assertEquals("没网也能听。", offlineNotice.detail)
        assertEquals(listOf(KeepAct.Songs), offlineNotice.acts)
        assertEquals("10 首都存好了", keepLine(offline.summary, offlineNotice))
        val one = progress(KeepStatus.Saving, listOf(list("song", "1", "歌 1", listOf(1L))))
        assertEquals("1 首存好了", say(one).title)
    }

    @Test fun oneSongShortKeepsTheOldWords() {
        val saving = progress(KeepStatus.Saving, lists, mapOf(10L to KeepPhase.Pending), left = 480)
        val notice = say(saving)
        assertEquals("存好 9 首，共 10 首", notice.title)
        assertEquals("正在存，大约还要 8 分钟。", notice.detail)
        assertEquals("正在存歌，存好 9 首，共 10 首", keepLine(saving.summary, notice))
        val offline = progress(KeepStatus.Offline, lists, mapOf(10L to KeepPhase.Pending))
        val offlineNotice = say(offline)
        assertEquals("没网了，存好 9 / 10 首", offlineNotice.title)
        assertEquals("存好的现在就能听，连上后自动接着存。", offlineNotice.detail)
        assertEquals("没网了，存好 9 / 10 首", keepLine(offline.summary, offlineNotice))
        val failed = progress(KeepStatus.Saving, lists, mapOf(10L to KeepPhase.Failed))
        assertEquals("存好 9 首，共 10 首", say(failed).title)
        assertTrue(say(failed).detail.contains("1 首没存下"))
    }

    @Test fun failuresAreToldApart() {
        val p = progress(KeepStatus.Failed, lists, mapOf(1L to KeepPhase.Missing, 2L to KeepPhase.Failed, 3L to KeepPhase.Failed, 4L to KeepPhase.Failed),
            mapOf(2L to "这台车机放不了", 3L to "暂时无法存下", 4L to "HTTP 403"))
        assertEquals("曲库里没有了 1 首，这台车机放不了 1 首，暂时没存下 2 首。", say(p).detail)
        assertNull(faultOf(p.songs.getValue(5)))
    }

    @Test fun pauseByTheSystemIsNotCalledPausedByYou() {
        val p = progress(KeepStatus.Paused, lists, half)
        assertFalse(say(p).detail == say(p, rested = true).detail)
    }

    @Test fun sourcesTellSizeBeforeAndProgressAfter() {
        assertEquals("100 首 · 约 960 MB", sourceNote(null, false, 100, "${roughBytes(100, 320)!! / 1_000_000} MB"))
        assertNull("原文件不猜大小", roughBytes(100, 0))
        val p = progress(KeepStatus.Saving, listOf(list("playlist", "p", "路上", (1L..10L).toList(), skipped = 3)), half + (6L to KeepPhase.Missing))
        assertEquals("存好 5 / 10 首 · 1 首没存下 · 3 首在线歌不存", sourceNote(p.lists[0], false, 13, null))
        assertEquals("10 首都存好了", sourceNote(progress(KeepStatus.Complete, lists).lists[0], false, 10, null))
    }

    @Test fun droppingTellsWhatHappens() {
        assertTrue(dropWords(3, 2, false).let { it.contains("3 首") && it.contains("变回自动存的") && it.contains("2 首别处也勾了") })
        assertTrue(dropWords(3, 0, true).contains("从车里删掉"))
        assertTrue(dropWords(0, 5, false).contains("都会留着"))
    }

    @Test fun songMenuTellsOwnFromList() {
        val stored = KeepTask(CarPageKit.song(1), 320, KeepPhase.Stored)
        assertEquals("存到车里", carSongWords(null, false, false, false).label)
        assertEquals("已存到车里" to "点一下取消", carSongWords(stored, true, false, false).let { it.label to it.note })
        assertEquals("再点一次就取消", carSongWords(stored, true, false, true).note)
        assertEquals("已随歌单存到车里", carSongWords(stored, false, false, false).label)
        assertEquals("没存到车里：曲库里没有了", carSongWords(stored.copy(phase = KeepPhase.Missing), true, false, false).label)
    }

    @Test fun shelfSplitsHeardFromChosenAndIsQuickForFiveThousand() {
        val songs = (1L..5_000L).map { CarPageKit.song(it) }
        val single = list("song", "7", "歌 7", listOf(7))
        val began = System.nanoTime()
        val shelf = carShelf(songs, (1L..4_000L).toSet(), listOf(single, list("playlist", "p", "路上", (1L..4_000L).toList())))
        assertTrue((System.nanoTime() - began) / 1_000_000 < 500)
        assertEquals(1_000, shelf.heard.size)
        assertEquals(listOf(7L), shelf.alone.map { it.id })
        assertTrue(4_001L in shelf.auto && 7L !in shelf.auto)
        assertEquals("存好 5 首，共 10 首", partNote(5, 10))
    }
}
