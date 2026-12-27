package com.trackferry.tv

import androidx.media3.common.Player
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import java.io.IOException

class CarStoreTest {
    private fun link(web: Boolean) = TvLink(Server("https://music.example.com/".toHttpUrl(), "家", "a", web), "t", homeKbps = 0, awayKbps = 320)

    @Test fun offTheOriginalRateAndRetriesStay() {
        assertFalse(CarMode.on.value)
        assertEquals(320, link(web = true).kbpsFor(car = false, weak = true))
        assertEquals(320, link(web = true).kbpsNow())
        assertEquals(androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy().getMinimumLoadableRetryCount(1), CarRetry().getMinimumLoadableRetryCount(1))
    }

    @Test fun weakSignalLowersOneStepOnlyAway() {
        assertEquals(192, link(web = true).kbpsFor(car = true, weak = true))
        assertEquals(320, link(web = true).kbpsFor(car = true, weak = false))
        assertEquals(0, link(web = false).kbpsFor(car = true, weak = true))
        assertEquals(listOf(320, 192, 128, 128), listOf(0, 320, 192, 128).map(::lowerRate))
    }

    @Test fun signalTurnsWeakOnTroubleAndComesBackOnlyWhenSteady() {
        val s = CarSignal()
        s.broke(0); assertFalse(s.weak)            // 断一次不算
        s.broke(90_000); assertFalse(s.weak)
        s.broke(100_000); assertTrue(s.weak)       // 一分钟内两次
        repeat(3) { s.speed(5_000, 320, 110_000) }
        s.settle(150_000); assertTrue(s.weak)
        s.settle(220_000); assertFalse(s.weak)
        s.speed(300, 320, 0); assertFalse(s.weak)
        s.speed(300, 320, 0); assertTrue(s.weak)   // 连着两次太慢
        s.settle(600_000); assertFalse(s.weak)
    }

    @Test fun keysTellServersPairingsSongsAndRatesApart() {
        val keys = listOf(carKey(carOwner("a", "t"), 1, 0), carKey(carOwner("b", "t"), 1, 0), carKey(carOwner("a", "u"), 1, 0),
            carKey(carOwner("a", "t"), 2, 0), carKey(carOwner("a", "t"), 1, 320))
        assertEquals(keys.size, keys.toSet().size)
        assertFalse("令牌不能写进键里", carOwner("a", "secret-token").contains("secret"))
    }

    @Test fun onlyAudioOfAKnownLengthCounts() {
        for (bad in listOf("text/html; charset=utf-8", "application/json", "application/xml", "text/plain")) assertFalse(bad, audioType(bad))
        for (good in listOf("audio/flac", "application/octet-stream", "", null)) assertTrue(audioType(good))
        assertNull(versionOf(200, null, null, null, 0))
        assertNull(versionOf(206, "bytes 0-9/*", "10", null, 0))
        assertNull(versionOf(500, null, "10", null, 0))
        assertEquals(CarVersion(900, "x"), versionOf(206, "bytes 100-899/900", "800", "x", 0))
        assertEquals("转码文件的修改时间每次都变", CarVersion(900, ""), versionOf(200, null, "900", "x", 320))
    }

    @Test fun aReplacedFileIsNoticed() {
        val old = CarVersion(900, "monday")
        assertTrue(old.same(CarVersion(900, "monday")))
        assertFalse(old.same(CarVersion(901, "monday")))
        assertFalse(old.same(CarVersion(900, "friday")))
        assertTrue(old.same(CarVersion(900, "")))
    }

    @Test fun offlineTakesAnyCopyButOnlineNeverAWorseOne() {
        assertEquals(0, pickCopy(320, setOf(0, 128), offline = false))
        assertEquals(320, pickCopy(320, setOf(0, 320), offline = false))
        assertEquals(320, pickCopy(320, setOf(128, 192), offline = false))
        assertEquals(192, pickCopy(320, setOf(128, 192), offline = true))
        assertEquals(0, pickCopy(0, emptySet(), offline = true))
    }

    @Test fun roomComesFromHalvesThenTheLongestUnheard() {
        fun copy(track: Long, full: Boolean, used: Long) = CarCopy("k$track", track, 0, 100, full, used, NasTrack(track, "", "", "", "", 0))
        val copies = listOf(copy(1, true, 10), copy(2, true, 5), copy(3, false, 99), copy(4, true, 1))
        fun room(need: Long, free: Long = 10_000, keep: Set<Long> = setOf(4)) = makeRoom(copies, need, 400, 500, free, 1_000, keep)
        assertEquals(CarRoom(emptyList(), true), room(100))
        assertEquals(CarRoom(listOf("k3", "k2"), true), room(300))
        assertEquals("车机空间紧也要腾", CarRoom(listOf("k3"), true), room(50, free = 1_000))
        assertFalse("正在放的不删，放不下就不存", room(500).fits)
        assertEquals(CarKeep.Off, keepByDefault(1L shl 30))
        assertTrue(keepByDefault(12L shl 30).bytes < (12L shl 30) / 4)
    }

    @Test fun skippingFindsAStoredSongAndNeverSpins() {
        val stored = setOf(1, 4)
        assertEquals(4, nextStored(6, 2, 1, wrap = true) { it in stored })
        assertEquals(1, nextStored(6, 4, 1, wrap = true) { it in stored })
        assertEquals(-1, nextStored(6, 4, 1, wrap = false) { it in stored })
        assertEquals(1, nextStored(6, 3, -1, wrap = false) { it in stored })
        assertEquals(-1, nextStored(6, 0, 1, wrap = true) { false })
        assertEquals(-1, nextStored(1, 0, 1, wrap = true) { true })
        assertEquals(0L, skipAfter(0))
        assertTrue(skipAfter(60_000) >= 10_000)
    }

    @Test fun songsStoredAheadFollowThePlayMode() {
        assertEquals(listOf(5, 0, 1), aheadOf(6, 4, Player.REPEAT_MODE_ALL))
        assertEquals(listOf(5), aheadOf(6, 4, Player.REPEAT_MODE_OFF))
        assertEquals(emptyList<Int>(), aheadOf(6, 4, Player.REPEAT_MODE_ONE))
        assertEquals(emptyList<Int>(), aheadOf(1, 0, Player.REPEAT_MODE_ALL))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun homeGetsAHeadStartThenEitherRouteCanWin() = runTest {
        val home = link(false).server
        val away = link(true).server.copy(address = "https://music.example.com:4430/".toHttpUrl())
        val previous = link(false).copy(alternate = away)
        suspend fun race(local: Long, remote: Long, elapsed: Long): Server? {
            val start = testScheduler.currentTime
            val selected = carRoute(previous) { delay(if (it.web) remote else local); it }
            assertEquals(elapsed, testScheduler.currentTime - start)
            return selected.server
        }
        assertEquals(home, race(1_400, 100, 1_400))
        assertEquals(away, race(7_000, 100, 1_500))
        assertEquals(home, race(1_600, 7_000, 1_600))
        assertEquals(away, race(3_000, 2_000, 2_000))
        assertEquals(home, race(7_000, 8_000, 6_000))
        assertTrue(CarNet.offline.value)
        val saved = link(true)
        assertEquals(saved, carRoute(saved) { throw IdentityMismatch() })
        assertTrue(saved.server.verifyBeforeUse)
        CarNet.reset()
    }

    @Test fun failedInfoResponsesRequireVerificationInsteadOfRevoking() = runTest {
        for (status in listOf(401, 302, 403, 404, 500, 502)) {
            val route = link(true)
            CarNet.reset()
            assertEquals(route, carRoute(route) { throw TvHttpError(status, "") })
            assertTrue(CarNet.offline.value)
            assertTrue(route.server.verifyBeforeUse)
        }
        CarNet.reset()
    }

    @Test fun retriesSpreadOut() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 30_000L, 30_000L), (1..7).map { retryDelay(it) })
        assertEquals(15_000L, retryDelay(50, 15_000))
    }

    @Test fun aRefusedPairingIsNotAMissingNetwork() {
        assertEquals(LinkState.Rejected, linkState(TvHttpError(401, "")))
        assertEquals(LinkState.Lost, linkState(TvHttpError(502, "")))
        assertEquals(LinkState.Answered, linkState(TvHttpError(404, "")))
        assertEquals(LinkState.Lost, linkState(java.net.SocketTimeoutException()))
        assertEquals(LinkState.Lost, linkState(IOException()))
        assertNotEquals(LinkState.Rejected, linkState(javax.net.ssl.SSLException("别人家的路由器")))
    }
}
