package com.trackferry.tv

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.media3.exoplayer.ExoPlayer
import androidx.tv.material3.LocalTextStyle
import com.trackferry.tv.CarPageKit.list
import com.trackferry.tv.CarPageKit.progress
import com.trackferry.tv.CarPageKit.song
import com.trackferry.tv.CarPageKit.tap
import com.trackferry.tv.CarPageKit.texts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
import okio.source
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 整个曲库页在假数据上走一遍，不连任何服务器。图在 build/car-pages。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CarPagesTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var host: StageHost
    private lateinit var player: ExoPlayer
    private lateinit var focus: FocusManager
    private lateinit var input: InputModeManager
    private val state = TvBrowseState()
    private val played = mutableListOf<Triple<List<NasTrack>, Int, ListeningQueue?>>()
    private val road = list("playlist", "p1", "路上听", (1L..40L).toList(), skipped = 2)
    private val kids = list("playlist", "p2", "孩子的歌", (31L..60L).toList())
    private val album = list("album", "a1", "范特西", (61L..70L).toList())
    private val single = list("song", "71", "歌 71", listOf(71L))
    private val everything = listOf(road, kids, album, single)

    @Before fun start() {
        CarMode.choose(app, CarKeep.Off)
        CarMode.choose(app, true)
        player = ExoPlayer.Builder(app).build()
        NasPlayback.connection = NasConnection(CarPageKit.link())
        shelve()
    }

    private fun shelve() {
        state.shelf = Shelf((1L..12L).map { song(it) }, listOf(Collection("我喜欢的音乐", "favorites", count = 320),
            Collection("路上听", "playlist", "p1", count = 42), Collection("孩子的歌", "playlist", "p2", count = 30),
            Collection("周末自驾去海边的时候放的很长很长的歌单名字", "playlist", "p3", count = 1280), Collection("跑步", "playlist", "p4", count = 65),
            Collection("老歌", "playlist", "p5", count = 210)))
        state.shelfBatch = state.batch
    }

    @After fun stop() {
        runCatching { if (::host.isInitialized) host.close() }
        player.release()
        NasPlayback.connection = null
        CarNet.reset()
        CarPageKit.reset()
        CarPageKit.unseen(app)
        CarMode.choose(app, CarSize.Auto)
        CarMode.choose(app, false)
        CarMode.pauseKeep(app, false)
    }

    private fun open(car: Boolean = true, content: (@Composable () -> Unit)? = null) {
        host = StageHost(scale = 0f)
        val nas = NasConnection(CarPageKit.link())
        // 测试环境没有中文字体，本机有就用本机的，只影响截图
        val face = File("/System/Library/Fonts/STHeiti Medium.ttc").takeIf { it.exists() }?.let { FontFamily(Font(it)) }
        host.show {
            focus = LocalFocusManager.current
            input = LocalInputModeManager.current
            CompositionLocalProvider(LocalGlassEffects provides false, LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = face)) {
                val page = content ?: {
                    TvLibraryScreen(nas, state, { tracks, i, _, _, listening, _ -> played += Triple(tracks, i, listening); true }, player, {}, {}, {})
                }
                if (car) CarScreen(page) else page()
            }
        }
        settle()
    }

    /** 分组在后台线程算，等它回来。 */
    private fun settle() = repeat(6) { Thread.sleep(25); host.advance(4) }
    /** 设置要滚到那一行才停。这里没有真的屏幕刷新，每一帧都催它排一次版。 */
    private fun land() = repeat(24) { Thread.sleep(8); host.advance(1); texts(host) }
    private fun shows(part: String) = assertTrue("没有「$part」：${texts(host)}", texts(host).any { it.contains(part) })
    private fun hides(part: String) = assertFalse("不该有「$part」", texts(host).any { it.contains(part) })

    @Test fun televisionHasNoWayIn() {
        CarMode.choose(app, false)
        CarPageKit.show(progress(KeepStatus.Saving, everything))
        open(car = false)
        hides("存歌"); hides("车里")
        CarPageKit.show(progress(KeepStatus.Failed, everything, mapOf(1L to KeepPhase.Failed))); settle()
        hides("没存下")
        state.tracks = (1L..5L).map { song(it) }
        state.collection = Collection("路上听", "playlist", "p1")
        settle()
        shows("全部播放"); hides("车里")
        host.close()
        open(car = false) { TvSongActions(NasConnection(CarPageKit.link()), song(1), {}) }
        shows("加入歌单"); hides("车里")
    }

    @Test fun homeLeadsToSourcesAndSongs() {
        CarPageKit.show(progress(KeepStatus.Saving, everything, (31L..60L).associateWith { KeepPhase.Pending }, left = 480))
        CarPageKit.stored((1L..30L).map { song(it) })
        state.section = TvSection.Mine
        open()
        tap(host, "车机模式"); land()
        shows("正在存歌，存好 41 首，共 71 首")
        tap(host, "存歌上车"); settle()
        shows("存好 41 首，共 71 首"); shows("大约还要 8 分钟"); shows("我喜欢的音乐"); shows("320 首 · 约")
        shows("存好 30 / 40 首 · 2 首在线歌不存")
        tap(host, "听车里的歌"); settle()
        shows("30 首，没网也能听"); shows("存好 30 首，共 40 首")
        tap(host, "返回"); settle()
        shows("存好 41 首，共 71 首")
        tap(host, "返回"); settle()
        land()
        assertTrue(state.carPages.isEmpty())
        shows("正在存歌，存好 41 首，共 71 首")
        assertTrue("回到设置里的这一行：${focused()}", focused().startsWith("存歌上车"))
        assertEquals(null, state.spot)
    }

    private val hints = listOf("存歌待确认", "空间不够", "首没存下", "存储打不开")
    private fun hint() = texts(host).firstOrNull { text -> hints.any { text.endsWith(it) } && !text.startsWith("存歌上车：") }
    private fun back() { host.activity.onBackPressedDispatcher.onBackPressed(); settle() }

    @Test fun homeStaysCleanUnlessSomethingNeedsTheUser() {
        val waiting = (31L..60L).associateWith { KeepPhase.Pending }
        val quiet = listOf(KeepProgress(), progress(KeepStatus.Idle, emptyList()), progress(KeepStatus.Saving, everything, waiting), progress(KeepStatus.Paused, everything, waiting), progress(KeepStatus.Complete, everything))
        open()
        for (now in quiet) { CarPageKit.show(now); settle(); hides("存歌"); hides("存好"); assertEquals("${now.status}", null, hint()) }
        CarPageKit.show(progress(KeepStatus.Metered, everything, waiting)); settle()
        assertEquals("存歌待确认", hint())
        CarNet.lost(); settle()
        assertEquals("没网时首页照旧", null, hint())
        CarNet.back(); settle()
        assertEquals("存歌待确认", hint())
        CarPageKit.show(progress(KeepStatus.Saving, everything, waiting)); settle()
        assertEquals("处理完自己消失", null, hint())
        CarPageKit.show(progress(KeepStatus.NoSpace, everything, waiting, short = 30, shortBytes = 9)); settle()
        assertEquals("空间不够", hint())
        CarPageKit.show(progress(KeepStatus.StorageError, emptyList())); settle()
        assertEquals("存储打不开", hint())
    }

    @Test fun aProblemIsRaisedOnceAndANewOneAgain() {
        fun failed(vararg ids: Long) = progress(KeepStatus.Failed, everything, ids.associateWith { KeepPhase.Failed })
        CarPageKit.show(failed(1, 2))
        open()
        assertEquals("2 首没存下", hint())
        tap(host, "2 首没存下"); settle()
        assertEquals(listOf(CarPage.Keep), state.carPages)
        shows("看是哪几首")
        back()
        assertTrue(state.carPages.isEmpty())
        assertEquals("看过就不再挂着", null, hint())
        CarPageKit.show(failed(2)); settle()
        assertEquals("少了不算新的", null, hint())
        host.close()
        open()
        assertEquals("重开也不再提", null, hint())
        CarPageKit.show(failed(2, 3)); settle()
        assertEquals("又有一首没存下", "2 首没存下", hint())
    }

    @Test fun answeringTheNetworkQuestionLetsTheNextOneShow() {
        val asking = progress(KeepStatus.Metered, everything, (31L..60L).associateWith { KeepPhase.Pending })
        CarPageKit.show(asking)
        open()
        tap(host, "存歌待确认"); settle()
        back()
        assertEquals("没答也不再挂着", null, hint())
        CarPageKit.show(progress(KeepStatus.Offline, everything, (31L..60L).associateWith { KeepPhase.Pending })); settle()
        CarPageKit.show(asking); settle()
        assertEquals("过隧道又连上还是同一个问题", null, hint())
        state.carPages = listOf(CarPage.Keep); settle()
        tap(host, "这次允许"); back()
        assertEquals("刚答完不闪出来", null, hint())
        CarPageKit.show(progress(KeepStatus.Saving, everything, (31L..60L).associateWith { KeepPhase.Pending })); settle()
        CarPageKit.show(asking); settle()
        assertEquals("换了网络再问是新的", "存歌待确认", hint())
    }

    @Test fun keysReachTheHintAndFocusSurvivesWhenItGoes() {
        CarPageKit.show(progress(KeepStatus.Failed, everything, mapOf(1L to KeepPhase.Failed)))
        open()
        input.requestInputMode(InputMode.Keyboard); settle()
        repeat(12) { focus.moveFocus(FocusDirection.Up); host.advance(4) }
        assertEquals("从内容往上先到当前页签", "首页", focused())
        repeat(8) { if (!focused().contains("没存下")) { focus.moveFocus(FocusDirection.Right); host.advance(4) } }
        assertEquals("1 首没存下", focused())
        CarPageKit.shoot(host.activity.window, "首页-提示选中")
        focus.moveFocus(FocusDirection.Left); host.advance(4)
        assertEquals("设置", focused())
        focus.moveFocus(FocusDirection.Next); host.advance(4)
        assertEquals("旋钮也转得到", "1 首没存下", focused())
        focus.moveFocus(FocusDirection.Down); host.advance(4)
        assertFalse("往下回到内容：${focused()}", focused().contains("没存下") || focused().isEmpty())
        repeat(12) { focus.moveFocus(FocusDirection.Up); host.advance(4) }
        repeat(8) { if (!focused().contains("没存下")) { focus.moveFocus(FocusDirection.Right); host.advance(4) } }
        CarPageKit.show(progress(KeepStatus.Complete, everything)); settle()
        assertEquals(null, hint())
        assertEquals("提醒没了，焦点回到导航", "首页", focused())
        focus.moveFocus(FocusDirection.Down); host.advance(4)
        val content = focused()
        CarPageKit.show(progress(KeepStatus.Failed, everything, mapOf(2L to KeepPhase.Failed))); settle()
        assertEquals("出现时不抢焦点", content, focused())
        CarPageKit.show(progress(KeepStatus.Complete, everything)); settle()
        assertEquals("焦点不在提醒上就不动", content, focused())
        CarPageKit.show(progress(KeepStatus.Failed, everything, mapOf(2L to KeepPhase.Failed))); settle()
        repeat(12) { focus.moveFocus(FocusDirection.Up); host.advance(4) }
        repeat(8) { if (!focused().contains("没存下")) { focus.moveFocus(FocusDirection.Right); host.advance(4) } }
        state.carPages = listOf(CarPage.Keep); land()
        assertEquals("进存歌页后焦点在页里", "全部重试", focused())
    }

    // 两次测量之间可能跨分钟。只固定这个测试里的 HH:mm，保留真实字体和精确的边界断言。
    @org.robolectric.annotation.Implements(android.text.format.DateFormat::class)
    class FixedClock {
        companion object {
            @JvmStatic @org.robolectric.annotation.Implementation
            fun format(pattern: CharSequence, time: Long): CharSequence = "12:34"
        }
    }

    /** 有没有提醒，导航和内容都在原处；提醒不碰到导航。带「文件夹」时最挤。 */
    @Config(shadows = [FixedClock::class])
    @Test fun hintLeavesNavigationAndContentWhereTheyWere() {
        for ((w, h) in listOf(1920 to 1080, 1920 to 720, 2560 to 720, 1080 to 1920)) for (size in listOf(CarSize.Auto, CarSize.Huge)) for (folders in listOf(false, true)) {
            RuntimeEnvironment.setQualifiers("w${w}dp-h${h}dp-${if (w > h) "land" else "port"}-mdpi")
            CarMode.choose(app, size)
            shelve()
            state.shelf = state.shelf!!.copy(foldersEnabled = folders, foldersAvailable = folders)
            CarPageKit.show(progress(KeepStatus.Complete, everything))
            open()
            val name = "$w×$h-${size.key}${if (folders) "-文件夹" else ""}"
            fun places() = CarPageKit.nodes(host.activity.window).filter { it.text in listOf("首页", "文件夹", "搜索", "榜单", "跟随", "设置", "随便听听", "发现") }.map { it.text to it.bounds }
            val calm = places()
            CarPageKit.shoot(host.activity.window, "$name-首页-平时")
            CarPageKit.show(progress(KeepStatus.Metered, everything, (31L..60L).associateWith { KeepPhase.Pending })); settle()
            CarPageKit.shoot(host.activity.window, "$name-首页-有提示")
            val scale = carDensity(w, h, w, h, size)
            val pill = CarPageKit.nodes(host.activity.window).first { it.text == "存歌上车：存歌待确认" }.clickable!!
            assertEquals(name, calm.map { it.first }, places().map { it.first })
            for ((was, now) in calm zip places()) if (was.first != "设置") assertEquals("$name ${was.first}", was, now)
            val last = places().filter { it.first in listOf("跟随", "设置") }.maxOf { it.second.right }
            assertTrue("$name 碰到导航 $pill $last", pill.left >= last - 1)
            assertTrue("$name 太小或出屏 $pill", pill.height >= 48 * scale - 2 && pill.width >= 48 * scale - 2 && pill.right <= w)
            host.close()
        }
    }

    @Test fun meteredAsksAndEachChoiceDoesWhatItSays() {
        CarPageKit.show(progress(KeepStatus.Metered, everything, (31L..60L).associateWith { KeepPhase.Pending }))
        state.carPages = listOf(CarPage.Keep)
        open()
        shows("要用现在的网络存吗？"); shows("流量"); shows("这次允许")
        assertFalse(CarMode.keepMetered.value)
        tap(host, "先不存")
        assertTrue(CarMode.keepPaused.value)
        assertFalse(CarMode.keepMetered.value)
        tap(host, "以后都允许")
        assertTrue(CarMode.keepMetered.value)
        CarMode.allowMetered(app, false)
    }

    @Test fun faultsAreListedWithReasons() {
        CarPageKit.show(progress(KeepStatus.Failed, everything, mapOf(1L to KeepPhase.Missing, 2L to KeepPhase.Failed, 3L to KeepPhase.Failed), mapOf(2L to "这台车机放不了")))
        state.carPages = listOf(CarPage.Keep)
        open()
        shows("3 首没存下")
        tap(host, "看是哪几首"); settle()
        shows("曲库里没有了"); shows("这台车机放不了"); shows("暂时没存下"); shows("全部重试")
    }

    @Test fun droppingAsksFirstAndSaysWhichSongsAreShared() {
        CarPageKit.show(progress(KeepStatus.Complete, everything))
        state.carPages = listOf(CarPage.Keep)
        open()
        tap(host, "孩子的歌"); settle()
        shows("不再存「孩子的歌」？"); shows("有 20 首只在这里用到"); shows("另外 10 首别处也勾了")
        tap(host, "留着"); settle()
        assertEquals(null, CarPicks.ask.value)
        assertTrue(CarKeeper.state.value.byKey.containsKey(kids.key))
    }

    @Test fun offlineHomeGroupsWhatIsStoredAndPlaysFromAnySong() {
        state.shelf = null
        CarNet.lost()
        CarPageKit.show(progress(KeepStatus.Offline, everything, (31L..60L).associateWith { KeepPhase.Pending }))
        CarPageKit.stored(((1L..30L) + (61L..71L) + (100L..104L)).map { song(it) })
        open()
        shows("46 首，没网也能听"); shows("歌单"); shows("专辑"); shows("单独存的歌"); shows("5 首 · 自动存的")
        tap(host, "路上听"); settle()
        shows("存好 30 首，共 40 首")
        tap(host, "歌 3"); settle()
        val (tracks, index, rules) = played.last()
        assertEquals((1L..30L).toList(), tracks.map { it.id })
        assertEquals(2, index)
        assertEquals("路上听", rules?.title)
        tap(host, "返回"); settle()
        tap(host, "随机放")
        assertEquals(46, played.last().first.size)
        assertTrue(played.last().third!!.shuffled)
        tap(host, "全部 46 首"); settle()
        shows("标「自动存」的空间不够会先清")
    }

    @Test fun savedSongsOpenOverHomeAndBackGoesOneStepAtATime() {
        CarPageKit.show(progress(KeepStatus.Offline, everything))
        CarPageKit.stored((1L..71L).map { song(it) })
        open()
        CarNet.lost(); settle()
        fun back() { host.activity.onBackPressedDispatcher.onBackPressed(); settle() }
        tap(host, "看存下的歌"); settle()
        shows("71 首，没网也能听")
        tap(host, "路上听"); settle()
        assertEquals(listOf(CarPage.Songs, CarPage.Of(road.key, road.name)), state.carPages)
        back()
        shows("71 首，没网也能听")
        back()
        shows("看存下的歌"); hides("71 首，没网也能听")
        assertFalse(host.activity.isFinishing)
    }

    @Test fun listsBeingSwappedStillCountAsPlayableOffline() {
        state.shelf = null
        CarNet.lost()
        val now = progress(KeepStatus.Offline, listOf(road), road.ids.associateWith { KeepPhase.Pending })
        CarPageKit.show(now.copy(songs = now.songs.mapValues { it.value.copy(fallback = true) }, lists = now.lists.map { it.copy(playable = 40) }))
        CarPageKit.stored(road.ids.map { song(it) })
        open()
        shows("40 首"); hides("一首都还没存好")
        tap(host, "路上听"); settle()
        shows("歌 3"); hides("一首都还没存好")
    }

    @Test fun retriedSongsAreNotSaidToBeStored() {
        CarPageKit.show(progress(KeepStatus.Failed, everything, mapOf(1L to KeepPhase.Failed)))
        state.carPages = listOf(CarPage.Keep)
        open()
        tap(host, "看是哪几首"); settle()
        shows("1 首。点一首只重试它")
        CarPageKit.show(progress(KeepStatus.Saving, everything, mapOf(1L to KeepPhase.Pending))); settle()
        shows("已重新排队"); hides("都存下了")
        CarNet.lost(); settle()
        shows("连上后重试"); hides("都存下了")
        CarNet.back()
        CarPageKit.show(progress(KeepStatus.Complete, everything)); settle()
        shows("都存下了")
    }

    @Test fun collectionPageAndSongMenuOfferKeeping() {
        CarPageKit.show(progress(KeepStatus.Complete, listOf(single)))
        state.tracks = (1L..5L).map { song(it) }
        state.collection = Collection("跑步", "playlist", "p4")
        open()
        shows("存到车里"); shows("约 ")
        CarPageKit.show(progress(KeepStatus.Complete, listOf(list("playlist", "p4", "跑步", (1L..5L).toList()))))
        settle()
        shows("已存到车里")
        host.close()
        open { TvSongActions(NasConnection(CarPageKit.link()), song(1), {}) }
        shows("已随歌单存到车里")
        CarPageKit.show(progress(KeepStatus.Complete, listOf(list("song", "1", "歌 1", listOf(1L)))))
        settle()
        tap(host, "已存到车里")
        shows("再点一次就取消"); shows("从车里删掉")
    }

    /** 车机的 401 只是去核对，页面不能停在「正在读取」；电视马上回配对页，不闪出错提示。 */
    @Test fun aRejectedPageInTheCarOffersARetry() {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(401).message("no").body("{}".toResponseBody()).build()
        }.build()
        val nas = NasConnection(CarPageKit.link(), http)
        var told = 0
        val pages = listOf<Pair<String, @Composable () -> Unit>>(
            "再搜一次" to { TvSearchScreen(nas, remember { TvSearchState().apply { query = "歌"; request = TvSearchRequest("歌", TvSearchSource.Library) } }, 24.dp, false, { told++ }, {}, {}, { _, _ -> }) },
            "再试一次" to { TvChartsScreen(nas, player, remember { TvChartsState() }, 24.dp, false, { told++ }, { _, _ -> }, {}, {}) },
            "重试" to { TvFoldersScreen(nas, remember { TvFoldersState() }, 24.dp, false, { told++ }, { _, _, _ -> }, {}, {}) },
        )
        for (car in listOf(true, false)) {
            CarMode.choose(app, car)
            for ((again, page) in pages) {
                told = 0
                open(car, page)
                settle()
                assertEquals("$again 没交给核对", 1, told)
                if (car) shows(again) else hides(again)
                host.close()
            }
        }
    }

    private class SilentDeck : MvDeck {
        val did = mutableListOf<String>()
        private var on = true
        override val volume = 1f
        override fun song() = MvOn("a", 1, on, 3)
        override fun holds(entry: String) = true
        override fun later(then: () -> Unit) {}
        override fun pause() { on = false }
        override fun free() {}
        override fun ready() {}
        override fun resume() { on = true; did += "放" }
        override fun seek(ms: Long) { did += "到$ms" }
        override fun next() {}
    }
    private class StillVideo : MvVideo {
        override var on = true
        override val position = 83_000L
        override fun seek(ms: Long) {}
        override fun sleep() {}
        override fun wake() {}
        override fun release() {}
    }
    private val anything = object : MvCan {
        override fun picture(mime: String, width: Int, height: Int) = true
        override fun sound(mime: String) = true
    }

    @Test fun mvEntriesHideWithoutNetworkAndComeBack() {
        CarPageKit.movies(1)
        val host1 = MvHost(app, CoroutineScope(Dispatchers.Unconfined), SilentDeck()) { null }
        val nas = NasConnection(CarPageKit.link())
        val entries: @Composable () -> Unit = {
            CompositionLocalProvider(LocalMvHost provides host1) { Column { MvTag(1); TvSongActions(nas, song(1), {}) } }
        }
        open(content = entries)
        shows("看 MV")
        assertTrue(CarPageKit.nodes(host.activity.window).any { it.text == "MV" || it.text == "有 MV" })
        CarNet.lost(); settle()
        hides("看 MV"); shows("加入歌单")
        assertFalse(CarPageKit.nodes(host.activity.window).any { it.text.contains("MV") })
        CarNet.back(); settle()
        shows("看 MV")
        host.close()
        CarMode.choose(app, false)
        CarNet.lost()
        open(car = false, content = entries)
        shows("看 MV")
    }

    @Test fun mvFallsBackToTheSongOnlyWhenItRunsDryOffline() {
        val deck = SilentDeck()
        val video = StillVideo()
        var closed = false
        val item = MvItem(1, "x", "mp4", "h264", "aac", 1920, 1080, 240_000)
        val show = MvShow(MvSong(1, "歌", "歌手"), deck, anything, CoroutineScope(Dispatchers.Unconfined), { listOf(item) }, { _, _, _ -> video }, { closed = true })
        show.start()
        show.drawn(video)
        show.state(video, wants = true, buffering = false, length = 240_000)
        open { CarMvWatch(show) }
        CarNet.lost(); host.advance(100)
        assertFalse("缓冲还在放", closed)
        CarNet.back(); host.advance()
        show.state(video, wants = true, buffering = true, length = 240_000); host.advance(100)
        assertFalse("有网时卡一下是正常缓冲", closed)
        CarNet.lost(); host.advance(20)
        assertFalse(closed)
        CarNet.back(); host.advance(100)
        assertFalse("抖一下又好了", closed)
        CarNet.lost(); host.advance(60)
        assertTrue(closed)
        assertEquals(listOf("到83000", "放"), deck.did)
        CarNet.back(); host.advance(60)
        assertTrue("连上也不自己跳回 MV", closed && deck.did.size == 2)
    }

    @Test fun arrowKeysReachButtonsAndSources() {
        CarPageKit.show(progress(KeepStatus.Failed, everything, mapOf(1L to KeepPhase.Missing)))
        state.carPages = listOf(CarPage.Keep)
        open()
        input.requestInputMode(InputMode.Keyboard)
        settle()
        repeat(12) { focus.moveFocus(FocusDirection.Down); host.advance(4) }
        repeat(3) { focus.moveFocus(FocusDirection.Right); host.advance(4) }
        assertTrue("往下走不到头", !focus.moveFocus(FocusDirection.Down) || texts(host).any { it.contains("范特西") })
        repeat(12) { focus.moveFocus(FocusDirection.Up); host.advance(4) }
        shows("首页")
    }

    /** 底部有播放条时，三页都至少完整露出两行，没网时也一样。 */
    @Test fun shortScreensStillShowTwoWholeRows() {
        player.setMediaItem(song(1).mediaItem(true))
        CarPageKit.stored((1L..71L).map { song(it) })
        for ((w, h, size) in listOf(Triple(1920, 720, CarSize.Huge), Triple(1920, 720, CarSize.Large), Triple(1920, 1080, CarSize.Huge))) for (lost in listOf(false, true)) {
            RuntimeEnvironment.setQualifiers("w${w}dp-h${h}dp-land-mdpi")
            CarMode.choose(app, size)
            CarPageKit.show(progress(if (lost) KeepStatus.Offline else KeepStatus.Metered, everything, (31L..60L).associateWith { KeepPhase.Pending }))
            state.carPages = listOf(CarPage.Keep)
            open()
            if (lost) CarNet.lost()
            val pages = listOf(
                Triple("存歌", CarPage.Keep, if (h == 720) "孩子的歌" else "路上听"), Triple("车里的歌", CarPage.Songs, if (h == 720) "范特西" else "孩子的歌"), Triple("歌单", CarPage.Of(road.key, road.name), "歌 2"))
            for ((name, page, second) in pages) {
                state.carPages = listOf(page); settle()
                val window = host.activity.window
                CarPageKit.shoot(window, "$w×$h-${size.key}-${if (lost) "没网" else "有网"}-$name-播放条")
                val nodes = CarPageKit.nodes(window)
                val scale = carDensity(w, h, w, h, size)
                val dock = nodes.last { it.text == "歌手 1" || it.text.startsWith("歌手 1 ") && it.bounds.top > h * .75f }.clickable!!.top
                val row = nodes.last { it.text == second && it.bounds.top < dock }.clickable!!
                assertTrue("$w×$h ${size.key} $name 没网=$lost 第二行 $row 被播放条 $dock 挡住", row.height >= 48 * scale && row.bottom <= dock)
                val back = nodes.first { it.text == "返回" }.clickable!!
                assertTrue("返回太矮 $back", back.height >= 48 * scale - 2)
                if (lost) assertTrue("没说没网：${texts(host)}", texts(host).any { it.contains("没网") })
            }
            CarNet.back()
            host.close()
        }
    }

    @Test fun shortHeadersGoLeftToRightThenIntoTheList() {
        RuntimeEnvironment.setQualifiers("w1920dp-h720dp-land-mdpi")
        CarMode.choose(app, CarSize.Huge)
        CarPageKit.show(progress(KeepStatus.Complete, everything))
        CarPageKit.stored((1L..71L).map { song(it) })
        state.carPages = listOf(CarPage.Of(road.key, road.name))
        open()
        input.requestInputMode(InputMode.Keyboard); settle()
        focus.moveFocus(FocusDirection.Up); host.advance()
        repeat(4) { focus.moveFocus(FocusDirection.Left); host.advance() }
        val seen = mutableListOf(focused())
        repeat(2) { focus.moveFocus(FocusDirection.Right); host.advance(); seen += focused() }
        assertEquals(listOf("返回", "全部播放", "随机放"), seen)
        focus.moveFocus(FocusDirection.Down); host.advance()
        assertTrue(focused(), focused().contains("歌 "))
    }

    private fun focused(): String {
        fun words(node: SemanticsNode): String = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty() + node.children.joinToString("") { words(it) }
        fun find(node: SemanticsNode): SemanticsNode? = node.children.firstNotNullOfOrNull(::find) ?: node.takeIf { it.config.getOrNull(SemanticsProperties.Focused) == true }
        return CarPageKit.nodes(host.activity.window).map { it.view }.distinct()
            .firstNotNullOfOrNull { find((it as androidx.compose.ui.node.RootForTest).semanticsOwner.unmergedRootSemanticsNode) }?.let(::words).orEmpty()
    }

    /** 四种屏、两档大小：字不出屏，能点的够大，按钮不被切。 */
    @Test fun fitsEveryScreen() {
        for ((w, h) in listOf(2560 to 1440, 1920 to 1080, 1920 to 720, 1080 to 1920)) for (size in listOf(CarSize.Auto, CarSize.Huge)) {
            RuntimeEnvironment.setQualifiers("w${w}dp-h${h}dp-${if (w > h) "land" else "port"}-mdpi")
            CarMode.choose(app, size)
            state.closeCollection()
            fun check(name: String) {
                settle()
                val window = CarPageKit.window(host)
                CarPageKit.shoot(window, "$w×$h-${size.key}-$name")
                val scale = carDensity(w, h, w, h, size)
                for (node in CarPageKit.nodes(window)) {
                    assertTrue("$w×$h ${size.key} $name「${node.text}」出屏 ${node.bounds}", node.bounds.left >= -1 && node.bounds.right <= w + 1f)
                }
                for (label in listOf("返回", "继续", "这次允许", "以后都允许", "先不存", "听车里的歌", "随机放", "全部重试"))
                    CarPageKit.nodes(window).filter { it.text == label }.forEach { assertTrue("$label 太矮 ${it.clickable}", (it.clickable?.height ?: 0f) >= 48 * scale - 2) }
            }
            CarPageKit.stored(((1L..30L) + (61L..71L) + (100L..104L)).map { song(it) })
            CarPageKit.show(progress(KeepStatus.Metered, everything, (31L..60L).associateWith { KeepPhase.Pending }))
            state.carPages = emptyList()
            CarPageKit.unseen(app)
            open()
            check("首页")
            state.section = TvSection.Mine
            land()
            tap(host, "车机模式"); land()
            // 不滚动就整行都在屏里，排在开关前面
            val page = CarPageKit.nodes(host.activity.window)
            val entry = page.first { it.text == "存歌上车" }.clickable!!
            assertTrue("$w×$h ${size.key} 入口要滚才看得全 $entry", entry.height >= 48 * carDensity(w, h, w, h, size) - 2 && entry.bottom < h * .95f)
            assertTrue("入口在开关前面", entry.bottom <= page.first { it.text == "打开" }.bounds.top)
            shows("存歌在等你确认网络")
            check("设置入口")
            state.section = TvSection.Home
            state.carPages = listOf(CarPage.Keep)
            check("存歌")
            CarPageKit.show(progress(KeepStatus.NoSpace, everything, (31L..60L).associateWith { KeepPhase.Pending }, short = 30, shortBytes = 216_000_000))
            CarPicks.askDrop(kids.key, kids.name)
            check("询问")
            CarPicks.dismiss()
            check("空间")
            state.carPages = listOf(CarPage.Songs)
            check("车里的歌")
            state.carPages = listOf(CarPage.Of(road.key, road.name))
            check("歌单")
            host.close()
        }
    }

    @Test fun rootFolderReturnsToSongBeyondPreview() {
        CarMode.choose(app, false)
        val folders = TvFoldersState().apply { track["r"] = 500L }
        val songs = (1..600).map { """{"id":$it,"title":"星光第${it}首"}""" }
        val start = """{"folder":{"id":"r","name":"星河","direct_tracks":600,"total_tracks":600},"tracks":[""" +
            songs.take(200).joinToString(",") + ","
        val rest = java.util.concurrent.CountDownLatch(1)
        val suffix = object : java.io.ByteArrayInputStream((songs.drop(200).joinToString(",") + "]}").toByteArray()) {
            override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                check(rest.await(10, java.util.concurrent.TimeUnit.SECONDS))
                return super.read(bytes, off, len)
            }
        }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val body = java.io.SequenceInputStream(start.byteInputStream(), suffix).source().buffer().asResponseBody()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body).build()
        }.build()
        val nas = NasConnection(CarPageKit.link(), http)
        try {
            open(false) { TvFoldersScreen(nas, folders, 24.dp, false, {}, { _, _, _ -> }, {}, {}) }
            settle()
        } finally { rest.countDown() }
        land()
        shows("星光第500首")
    }

    @Test fun cancelledVisitCannotOverwriteReopenedFolderPreview() {
        CarMode.choose(app, false)
        val folders = TvFoldersState().apply { activeId = "a" }
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val old = java.util.concurrent.CountDownLatch(1)
        val fresh = java.util.concurrent.CountDownLatch(1)
        val rest = java.util.concurrent.CountDownLatch(1)
        val songs = (1..600).map { """{"id":$it,"title":"星光第${it}首"}""" }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val n = calls.incrementAndGet()
            if (n == 1) old.await(10, java.util.concurrent.TimeUnit.SECONDS)
            if (n == 3) fresh.await(10, java.util.concurrent.TimeUnit.SECONDS)
            val name = listOf("旧目录", "中转", "新目录")[n - 1]
            val start = """{"folder":{"id":"a","name":"$name","direct_tracks":600,"total_tracks":600},"tracks":[""" +
                songs.take(200).joinToString(",") + ","
            val suffix = object : java.io.ByteArrayInputStream((songs.drop(200).joinToString(",") + "]}").toByteArray()) {
                override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                    if (n == 3) check(rest.await(10, java.util.concurrent.TimeUnit.SECONDS))
                    return super.read(bytes, off, len)
                }
            }
            val body = java.io.SequenceInputStream(start.byteInputStream(), suffix).source().buffer().asResponseBody()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body).build()
        }.build()
        val nas = NasConnection(CarPageKit.link(), http)
        try {
            open(false) { TvFoldersScreen(nas, folders, 24.dp, false, {}, { _, _, _ -> }, {}, {}) }
            folders.activeId = "b"
            settle()
            folders.activeId = "a"
            settle()
            assertEquals(3, calls.get())
            old.countDown()
            settle()
            fresh.countDown()
            settle()
            shows("新目录")
            hides("旧目录")
        } finally {
            old.countDown()
            fresh.countDown()
            rest.countDown()
        }
    }
}
