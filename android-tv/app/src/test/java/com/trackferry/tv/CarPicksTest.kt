package com.trackferry.tv

import android.os.Looper
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 勾选走真的 CarKeeper，服务器是本机假的。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], manifest = Config.NONE)
class CarPicksTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val pool = Executors.newFixedThreadPool(4)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val work = CoroutineScope(Dispatchers.Default + Job())
    private val list = checkNotNull(CarPick.of(Collection("路上听", "playlist", "p")))
    @Volatile private var tracks = """{"id":1,"title":"一","duration_ms":180000},{"id":2,"title":"二","duration_ms":180000},{"id":0,"title":"在线","online":"x"}"""
    @Volatile private var status = 200
    /** 这张歌单读不出来。 */
    @Volatile private var broken = ""
    private val asked = CopyOnWriteArrayList<String>()
    /** 哪张歌单要等一等才答。 */
    private val held = java.util.concurrent.ConcurrentHashMap<String, CountDownLatch>()
    private val realSpace = CarStore.freeSpace

    @Before fun start() {
        server.executor = pool
        server.createContext("/") { exchange ->
            exchange.use {
                val path = it.requestURI.path
                if (path.endsWith("/queue")) {
                    val id = it.requestURI.query.substringAfter("id=").substringBefore('&')
                    asked += id
                    held[id]?.await(15, TimeUnit.SECONDS)
                }
                val bad = broken.isNotEmpty() && it.requestURI.query.orEmpty().contains("id=$broken")
                val bytes = when {
                    path.endsWith("/queue") -> """{"tracks":[$tracks]}""".toByteArray()
                    path.endsWith("/audio") -> ByteArray(512)
                    else -> "{}".toByteArray()
                }
                it.responseHeaders.add("Content-Type", if (path.endsWith("/audio")) "audio/mpeg" else "application/json")
                it.sendResponseHeaders(if (path.endsWith("/queue")) (if (bad) 500 else status) else 200, bytes.size.toLong())
                it.responseBody.write(bytes)
            }
        }
        server.start()
        NasPlayback.connection = nas("a")
        CarMode.choose(app, CarKeep.Off)
        CarMode.choose(app, true)
        CarKeeper.grant(true)
        work.launch { CarKeeper.monitor(app) { _, _ -> } }
    }

    @After fun stop() {
        held.values.forEach { it.countDown() }
        CarPicks.dismiss()
        idle() // 用例之间主线程会重置，没做完的协程会丢，勾选就一直算忙着
        work.cancel()
        CarKeeper.grant(false)
        CarStore.freeSpace = realSpace
        CarStore.release()
        CarPicks.hush()
        CarMode.pauseKeep(app, false)
        CarMode.choose(app, false)
        NasPlayback.connection = null
        CarNet.reset()
        server.stop(0)
        pool.shutdownNow()
    }

    private fun nas(pin: String) = NasConnection(TvLink(Server("http://127.0.0.1:${server.address.port}/".toHttpUrl(), "家", pin), "test"))
    private fun kept(pin: String) = CarLibrary.lists(CarLibrary.owner(nas(pin).link)).map { it.key }

    private fun await(what: String, ready: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!ready()) {
            assertTrue("$what；说了「${CarPicks.said.value}」，问了 ${CarPicks.ask.value}", System.nanoTime() < end)
            ShadowSystemClock.advanceBy(Duration.ofMillis(100))
            shadowOf(Looper.getMainLooper()).idle()
            CarKeeper.wake()
            Thread.sleep(10)
        }
    }

    private fun idle() = await("没忙完") { CarPicks.busy.value.isEmpty() }

    @Test fun tickingKeepsAndUntickingAsksFirst() {
        CarPicks.toggle(app, list)
        await("没勾上") { CarKeeper.state.value.byKey[list.key]?.stored == 2 }
        idle()
        assertTrue(CarPicks.said.value, CarPicks.said.value.contains("1 首在线歌不存"))
        CarPicks.toggle(app, list)
        await("没问") { CarPicks.ask.value != null }
        assertEquals(CarAsk.Drop(CarLibrary.owner(nas("a").link), list.key, "路上听", 2, 0, true), CarPicks.ask.value)
        assertTrue("只是问，还没取消", CarKeeper.state.value.byKey.containsKey(list.key))
        CarPicks.answer(true)
        await("没取消") { CarKeeper.state.value.byKey.isEmpty() }
        assertNull(CarPicks.ask.value)
    }

    @Test fun tooBigIsSaidBeforeAnythingIsTicked() {
        CarStore.freeSpace = { spareSpace(it.totalSpace) + 1_000_000 }
        val song = checkNotNull(CarPick.of(NasTrack(9, "小", "", "", "", 1_000)))
        CarPicks.toggle(app, song) // 40 KB，放得下，顺带把目录建好
        await("小的没存上") { CarKeeper.state.value.byKey.containsKey(song.key) }
        idle()
        CarPicks.toggle(app, list)
        await("没问") { CarPicks.ask.value is CarAsk.NoRoom }
        assertTrue((CarPicks.ask.value as CarAsk.NoRoom).need == 14_400_000L)
        assertTrue(!CarKeeper.state.value.byKey.containsKey(list.key))
        CarPicks.answer(true)
        await("坚持要存也没勾上") { CarKeeper.state.value.byKey.containsKey(list.key) }
    }

    @Test fun nothingIsTickedWhenTheListCannotBeReadOrHasOnlyOnlineSongs() {
        status = 500
        CarPicks.toggle(app, list)
        await("没报错") { CarPicks.said.value.isNotEmpty() }
        idle()
        status = 200
        tracks = """{"id":0,"title":"在线","online":"x"}"""
        CarPicks.toggle(app, list)
        await("没说明") { CarPicks.said.value.contains("没有能存的歌") }
        idle()
        CarNet.lost()
        CarPicks.toggle(app, list)
        await("没说没网") { CarPicks.said.value.contains("现在没网") }
        assertTrue(CarKeeper.state.value.byKey.isEmpty())
    }

    @Test fun roomIsKnownBeforeTheFirstSong() {
        var room = 0L
        work.launch { room = CarKeeper.available(app) }
        await("还没存过歌时说成了没空间") { room > 0 }
    }

    @Test fun cancellingActsOnTheServerThatWasAskedAbout() {
        CarPicks.toggle(app, list)
        await("家里的没勾上") { CarKeeper.state.value.byKey.containsKey(list.key) }
        idle()
        CarPicks.toggle(app, list)
        await("没问") { CarPicks.ask.value != null }
        NasPlayback.connection = nas("b")
        runBlocking { CarKeeper.select(app, checkNotNull(list.item)) }
        await("还没换到另一台") { CarKeeper.state.value.owner == CarLibrary.owner(nas("b").link) && CarKeeper.state.value.byKey.containsKey(list.key) }
        CarPicks.answer(true)
        idle()
        assertEquals("取消的是问的那台", emptyList<KeepKey>(), kept("a"))
        assertEquals("另一台的同名歌单不动", listOf(list.key), kept("b"))
    }

    @Test fun aSnapshotOfThePreviousServerIsNotAskedAbout() {
        CarPicks.toggle(app, list)
        await("没勾上") { CarKeeper.state.value.byKey[list.key]?.stored == 2 }
        idle()
        NasPlayback.connection = nas("b")
        CarPicks.toggle(app, list)
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertEquals("快照应当还是上一台的", CarLibrary.owner(nas("a").link), CarKeeper.state.value.owner)
        assertNull(CarPicks.ask.value)
    }

    @Test fun picksThatEndEarlyDoNotLetLaterOnesOvertake() {
        CarMode.pauseKeep(app, true)
        CarStore.freeSpace = { spareSpace(it.totalSpace) + 10_000_000 }
        CarPicks.toggle(app, list) // 14.4 MB，放不下
        await("第一张没问") { CarPicks.ask.value != null }
        CarNet.lost()
        CarPicks.toggle(app, checkNotNull(CarPick.of(Collection("没网时勾的", "playlist", "q"))))
        CarNet.back()
        broken = "r"
        CarPicks.toggle(app, checkNotNull(CarPick.of(Collection("读不出的", "playlist", "r"))))
        await("没去读") { "r" in asked }
        val song = checkNotNull(CarPick.of(NasTrack(9, "单曲", "", "", "", 180_000))) // 7.2 MB，单看放得下
        CarPicks.toggle(app, song)
        repeat(100) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertEquals("第一张还没答，后面的不能先落库", emptyList<KeepKey>(), kept("a"))
        CarPicks.answer(true)
        await("单曲没算上第一张占的") { (CarPicks.ask.value as? CarAsk.NoRoom)?.pick?.key == song.key }
        assertEquals(14_400_000L, (CarPicks.ask.value as CarAsk.NoRoom).queued)
        CarPicks.answer(false)
        idle()
        assertEquals(listOf(list.key), kept("a"))
    }

    @Test fun switchingServersDropsQuestionsAndHalfDonePicks() {
        CarPicks.toggle(app, list)
        await("没勾上") { CarKeeper.state.value.byKey.containsKey(list.key) }
        idle()
        CarPicks.toggle(app, list)
        await("没问") { CarPicks.ask.value != null }
        val slow = checkNotNull(CarPick.of(Collection("慢的", "playlist", "slow")))
        held["slow"] = CountDownLatch(1)
        CarPicks.toggle(app, slow)
        await("没去读") { "slow" in asked }
        NasPlayback.connection = nas("b")
        CarPicks.reset()
        assertNull(CarPicks.ask.value)
        held.getValue("slow").countDown()
        idle()
        assertEquals("换了服务器，不替用户勾到新的那台上", emptyList<KeepKey>(), kept("b"))
        assertEquals("没答应取消，原来的还在", listOf(list.key), kept("a"))
        assertEquals("", CarPicks.said.value)
    }

    @Test fun quickPicksReadTogetherButAreWeighedInTurn() {
        CarMode.pauseKeep(app, true)
        CarStore.freeSpace = { spareSpace(it.totalSpace) + 20_000_000 }
        val next = checkNotNull(CarPick.of(Collection("第二张", "playlist", "q")))
        val third = checkNotNull(CarPick.of(Collection("第三张", "playlist", "r")))
        held["p"] = CountDownLatch(1)
        CarPicks.toggle(app, list)
        await("没去读") { "p" in asked }
        tracks = """{"id":11,"title":"三","duration_ms":180000},{"id":12,"title":"四","duration_ms":180000}"""
        CarPicks.toggle(app, next)
        CarPicks.toggle(app, third)
        await("前一张没读完就不读后面的") { asked.toSet() == setOf("p", "q", "r") }
        tracks = """{"id":1,"title":"一","duration_ms":180000},{"id":2,"title":"二","duration_ms":180000}"""
        held.getValue("p").countDown()
        await("第二张放不下，没问") { CarPicks.ask.value != null }
        assertEquals("先勾的先占地方", listOf(list.key), kept("a"))
        val ask = CarPicks.ask.value as CarAsk.NoRoom
        assertEquals(next.key to 14_400_000L, ask.pick.key to ask.queued)
        CarPicks.answer(false)
        await("第三张也要问") { (CarPicks.ask.value as? CarAsk.NoRoom)?.pick?.key == third.key }
        CarPicks.answer(true)
        idle()
        assertEquals(setOf(list.key, third.key), kept("a").toSet())
        assertEquals("每张只读一遍", listOf("p", "q", "r"), asked.sorted())
    }
}
