package com.trackferry.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.tv.material3.LocalTextStyle
import com.trackferry.tv.CarPageKit.tap
import com.trackferry.tv.CarPageKit.texts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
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

/** 设置里存歌的一组、解除配对和换服务器。歌真的存进临时目录，取流是假的。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@androidx.annotation.OptIn(UnstableApi::class)
class CarSettingsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var host: StageHost
    private lateinit var player: ExoPlayer
    private lateinit var focus: FocusManager
    private lateinit var input: InputModeManager
    private val state = TvBrowseState()
    private val fake = OkHttpClient.Builder().addInterceptor { chain ->
        val path = chain.request().url.encodedPath
        if (path.endsWith("/audio")) return@addInterceptor Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(206).message("OK")
            .header("Content-Type", "audio/mpeg").header("Content-Length", "200000").header("Content-Range", "bytes 0-199999/200000")
            .body(ByteArray(200_000).toResponseBody("audio/mpeg".toMediaType())).build()
        val body = when {
            path.endsWith("/queue") -> """{"tracks":[${(1..6).joinToString(",") { """{"id":$it,"title":"歌$it","duration_ms":180000}""" }}]}""".toResponseBody("application/json".toMediaType())
            else -> "{}".toResponseBody("application/json".toMediaType())
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body).build()
    }.build()
    private val home = server("a", "家")
    private val old = server("b", "旧家")

    private fun server(pin: String, name: String) = NasConnection(TvLink(Server("http://127.0.0.1:1/".toHttpUrl(), name, pin), "test"), fake)

    @Before fun start() {
        CarMode.choose(app, CarKeep.One)
        CarMode.choose(app, true)
        player = ExoPlayer.Builder(app).build()
        NasPlayback.connection = home
        CarStore.open(app)
    }

    @After fun stop() {
        runCatching { if (::host.isInitialized) { idle(); host.close() } }
        player.release()
        CarStore.release()
        NasPlayback.connection = null
        CarNet.reset()
        CarPageKit.reset()
        CarMode.keepQuality(app, 320)
        CarMode.allowMetered(app, false)
        CarMode.pauseKeep(app, false)
        CarMode.choose(app, CarSize.Auto)
        CarMode.choose(app, false)
    }

    private fun write(vararg ids: Long) = ids.forEach { CarStore.writer(it, 320)!!.cache() }

    /** 旧家单独存 2 首，家里存一张 6 首的歌单、1 首单曲，另有 2 首自动存的。 */
    private fun fill() = runBlocking(Dispatchers.IO) {
        NasPlayback.connection = old
        for (id in listOf(1L, 2L)) CarKeeper.select(app, CarPageKit.song(id))
        write(1, 2)
        NasPlayback.connection = home
        CarStore.resetOwner()
        CarKeeper.select(app, Collection("路上听", "playlist", "p"))
        CarKeeper.select(app, CarPageKit.song(20))
        for (id in listOf(31L, 32L)) CarStore.describe(CarPageKit.song(id))
        write(1, 2, 3, 4, 5, 6, 20, 31, 32)
    }
    private fun usage() = runBlocking { CarKeeper.usage(app).associate { it.name to it.stored } }

    private fun open(car: Boolean = true, content: (@Composable () -> Unit)? = null) {
        host = StageHost(scale = 0f)
        val face = File("/System/Library/Fonts/STHeiti Medium.ttc").takeIf { it.exists() }?.let { FontFamily(Font(it)) }
        host.show {
            focus = LocalFocusManager.current
            input = LocalInputModeManager.current
            CompositionLocalProvider(LocalGlassEffects provides false, LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = face)) {
                val page = content ?: { TvLibraryScreen(home, state, { _, _, _, _, _, _ -> true }, player, {}, {}, {}) }
                if (car) CarScreen(page) else page()
            }
        }
        settle()
    }
    private fun settings() { state.section = TvSection.Mine; state.spot = CarSpot.Space; open(); settle() }

    /** 这里没有真的屏幕刷新，每一帧都催它排一次版，不然滚动的长度一直是旧的。 */
    private fun settle() = repeat(24) { Thread.sleep(8); host.advance(1); texts(host) }
    private fun idle() { repeat(200) { if (CarPicks.busy.value.isEmpty()) return; Thread.sleep(10); host.advance(2) } }
    private fun shows(part: String) = assertTrue("没有「$part」：${texts(host)}", texts(host).any { it.contains(part) })
    private fun hides(part: String) = assertFalse("不该有「$part」", texts(host).any { it.contains(part) })

    /** 设置那一栏很长，用方向键把它滚出来。 */
    private fun reveal(label: String, way: FocusDirection = FocusDirection.Up) {
        input.requestInputMode(InputMode.Keyboard)
        repeat(30) {
            if (texts(host).any { it == label } && CarPageKit.nodes(host.activity.window).first { it.text == label }.clickable.let { it == null || it.height >= 47 }) return
            focus.moveFocus(way); host.advance(4)
        }
        shows(label)
    }

    private fun focused(): String {
        fun words(node: SemanticsNode): String = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty() + node.children.joinToString("") { words(it) }
        fun find(node: SemanticsNode): SemanticsNode? = node.children.firstNotNullOfOrNull(::find) ?: node.takeIf { it.config.getOrNull(SemanticsProperties.Focused) == true }
        return CarPageKit.nodes(CarPageKit.window(host)).map { it.view }.distinct()
            .firstNotNullOfOrNull { find((it as androidx.compose.ui.node.RootForTest).semanticsOwner.unmergedRootSemanticsNode) }?.let(::words).orEmpty()
    }

    @Test fun defaultsAreShownAndEachChoiceIsKept() {
        settings()
        assertEquals(320, CarMode.keepKbps.value)
        assertFalse(CarMode.keepMetered.value)
        reveal("自动存听过的歌"); reveal("用热点或在外网络存歌"); reveal("存歌音质"); reveal("320k"); reveal("界面大小")
        reveal("192k", FocusDirection.Down)
        tap(host, "192k")
        assertEquals(192, CarMode.keepKbps.value)
        hides("存好的歌也换成")
        reveal("原音质", FocusDirection.Down)
        tap(host, "原音质")
        assertEquals(0, CarMode.keepKbps.value)
        reveal("一直允许", FocusDirection.Down)
        tap(host, "一直允许")
        assertTrue(CarMode.keepMetered.value)
        reveal("500 MB", FocusDirection.Down)
        tap(host, "500 MB")
        assertEquals(CarKeep.Half, CarMode.keep.value)
        CarMode.load(app)
        assertEquals("重开后还在", listOf<Any>(0, true, CarKeep.Half), listOf(CarMode.keepKbps.value, CarMode.keepMetered.value, CarMode.keep.value))
        reveal("每次问")
        tap(host, "每次问")
        assertFalse(CarMode.keepMetered.value)
    }

    @Test fun changingQualityAsksAboutStoredSongsAndOnlySwapsWhenTold() {
        fill()
        val list = CarPageKit.list("playlist", "p", "路上听", (1L..8L).toList())
        CarPageKit.show(CarPageKit.progress(KeepStatus.Saving, listOf(list), mapOf(7L to KeepPhase.Pending, 8L to KeepPhase.Pending)))
        settings()
        reveal("192k")
        tap(host, "192k"); settle()
        shows("存好的歌也换成 192k？"); shows("已经存好的 6 首要重新下载，大约"); shows("旧的照样能听"); shows("还没存好的 2 首照原来的")
        assertTrue("焦点先停在不换上：${focused()}", focused().contains("先不换"))
        tap(host, "先不换"); settle()
        assertEquals(320, CarLibrary.target(CarLibrary.owner(home.link), 1)?.kbps)
        reveal("320k")
        tap(host, "320k"); settle()
        hides("存好的歌也换成")
        tap(host, "192k"); settle()
        tap(host, "都换掉"); settle(); idle()
        assertEquals(192, CarLibrary.target(CarLibrary.owner(home.link), 1)?.kbps)
        assertEquals("没提到的照原来的存完", 320, CarLibrary.target(CarLibrary.owner(home.link), 20)?.kbps)
        assertEquals("旧的还能放", setOf(320), CarStore.stored(1))
    }

    @Test fun changingQualityDoesNotAskFromThePreviousServersSnapshot() {
        fill()
        NasPlayback.connection = old
        CarPageKit.show(CarPageKit.progress(KeepStatus.Complete, listOf(CarPageKit.list("playlist", "p", "路上听", (1L..6L).toList()))))
        NasPlayback.connection = home
        settings()
        reveal("192k")
        tap(host, "192k"); settle()
        assertEquals(192, CarMode.keepKbps.value)
        hides("存好的歌也换成")
    }

    @Test fun clearingAutomaticLeavesKeptSongsAlone() {
        fill()
        settings()
        shows("2 首，占"); shows("7 首，占"); shows("其他服务器留下的歌"); shows("旧家")
        tap(host, "清空"); settle()
        shows("清空自动存的歌？"); shows("特意存的不动")
        assertTrue(focused(), focused().contains("留着"))
        tap(host, "留着"); settle()
        assertTrue(32L in CarStore.tracks())
        tap(host, "清空"); settle()
        tap(host, "清空"); settle(); idle(); settle()
        assertEquals((1L..6L).toSet() + 20L, CarStore.tracks())
        assertEquals(mapOf("家" to 7, "旧家" to 2), usage())
        shows("自动存的歌清空了")
    }

    @Test fun turningAutomaticOffAsksOnlyWhenSomethingWouldBeCleared() {
        settings()
        reveal(CarKeep.Off.label)
        tap(host, CarKeep.Off.label); settle()
        assertEquals("没有可清的就直接关", CarKeep.Off, CarMode.keep.value)
        host.close()
        CarMode.choose(app, CarKeep.One)
        fill()
        settings()
        reveal(CarKeep.Off.label)
        tap(host, CarKeep.Off.label); settle()
        shows("关掉自动存歌？"); shows("2 首，占")
        assertTrue(focused(), focused().contains("留着"))
        assertEquals("还没答应", CarKeep.One, CarMode.keep.value)
        tap(host, "留着"); settle()
        assertEquals(CarKeep.One, CarMode.keep.value)
        tap(host, CarKeep.Off.label); settle()
        tap(host, "关掉并清空"); settle()
        assertEquals(CarKeep.Off, CarMode.keep.value)
    }

    @Test fun deletingKeptSongsNamesThemAndLeavesTheRest() {
        fill()
        settings()
        val bottom = CarPageKit.nodes(host.activity.window).filter { it.text == "删掉" }
        assertEquals(2, bottom.size)
        tap(host, "删掉"); settle()
        shows("删掉特意存的歌？"); shows("「路上听」，还有 1 首单独存的歌，一共 7 首"); shows("没网就听不了")
        assertTrue(focused(), focused().contains("留着"))
        tap(host, "留着"); settle()
        assertEquals(7, usage()["家"])
        tap(host, "删掉"); settle()
        tap(host, "删掉"); settle(); idle(); settle()
        assertEquals(mapOf("旧家" to 2), usage())
        assertEquals("自动存的不受影响", setOf(31L, 32L), CarStore.tracks())
        tap(host, "删掉"); settle()
        shows("删掉「旧家」留下的歌？"); shows("配对那台服务器")
        tap(host, "删掉"); settle(); idle(); settle()
        assertTrue(usage().isEmpty())
        assertTrue("删完焦点还在：「${focused()}」", focused().contains("自动存的歌"))
    }

    @Test fun cleanUpLandsOnTheRightRowAndArrowsMoveOn() {
        fill()
        CarPageKit.show(CarPageKit.progress(KeepStatus.NoSpace, listOf(CarPageKit.list("playlist", "p", "路上听", (1L..6L).toList())), mapOf(6L to KeepPhase.Pending), short = 1, shortBytes = 7_200_000))
        state.carPages = listOf(CarPage.Keep)
        open()
        tap(host, "去设置里清理"); settle(); settle()
        shows("占用和清理")
        assertEquals(null, state.spot)
        assertTrue("落点不对：${focused()}", focused().contains("自动存的歌"))
        val row = CarPageKit.nodes(host.activity.window).first { it.text == "自动存的歌" }
        assertTrue("没滚到眼前 ${row.bounds}", row.bounds.top > 100 && row.bounds.bottom < 1080)
        input.requestInputMode(InputMode.Keyboard); settle()
        focus.moveFocus(FocusDirection.Down); host.advance()
        assertTrue(focused(), focused().contains("特意存的歌"))
        focus.moveFocus(FocusDirection.Down); host.advance()
        assertTrue(focused(), focused().contains("旧家"))
        repeat(24) { focus.moveFocus(FocusDirection.Up); host.advance() }
        assertTrue("往上能回到头：${focused()}", focused().startsWith("存歌上车"))
    }

    // ——— 解除配对和换服务器 ———

    private val forgot = mutableListOf<Boolean>()
    private fun connection(car: Boolean = true) {
        forgot.clear()
        open(car) { TvConnectionScreen(home, {}, {}, {}, { forgot += it }) }
        reveal("换一台服务器", FocusDirection.Down)
        tap(host, "换一台服务器"); settle()
    }

    @Test fun unpairingAsksOnlyWhenSongsWereKept() {
        connection()
        shows("断开「家」？"); shows("要再连得重新配对"); hides("特意存")
        tap(host, "断开")
        assertEquals(listOf(false), forgot)
        host.close()
        fill()
        connection()
        shows("特意存的 7 首歌"); shows("留着存的歌，还是一起删掉？"); shows("两边的歌单分开")
        assertTrue(focused(), focused().contains("留着歌，断开"))
        tap(host, "留着歌，断开")
        assertEquals(listOf(false), forgot)
        tap(host, "断开，歌一起删掉")
        assertEquals(listOf(false, true), forgot)
    }

    @Test fun lostServerPageAsksTheSame() {
        fill()
        forgot.clear()
        open { TvSetupScreen({}, {}, home.link, { forgot += it }) }
        tap(host, "换一台服务器"); settle()
        shows("特意存的 7 首歌")
        assertTrue(focused(), focused().contains("留着歌，断开"))
        tap(host, "断开，歌一起删掉")
        assertEquals(listOf(true), forgot)
    }

    @Test fun revokedPairingSaysSongsAreStillHere() {
        fill()
        open { TvSetupScreen({}, {}, parted = home.link.server) }
        shows("「家」取消了和这台车机的配对"); shows("特意存的 7 首歌没有删")
    }

    @Test fun pairingSaysWhatHappensToSongsInTheCar() {
        val size = { bytes: Long -> "$bytes B" }
        val a = KeepUsage("a", 7, 7, 700, "家")
        val b = KeepUsage("b", 2, 2, 200, "旧家")
        assertEquals("", pairWords(null, emptyList(), size))
        assertTrue(pairWords(a, listOf(a, b), size).contains("7 首还在"))
        assertEquals("这台的歌单和「旧家」的分开。「旧家」的 2 首还留在车里，占 200 B，想腾地方可以在「设置 → 车机模式」里删。", pairWords(null, listOf(b), size))
        assertTrue(pairWords(null, listOf(a, b), size).contains("其他服务器的 9 首"))
        assertTrue(swapWords(3, 0, 3, 0, size).contains("下载时才知道"))
        assertTrue(goneWords(a, listOf("一", "二", "三", "四"), 0, true, size).startsWith("会从车里删掉「一」「二」「三」等 4 份，一共 7 首"))
    }

    @Test fun televisionIsUntouched() {
        fill()
        CarMode.choose(app, false)
        connection(car = false)
        shows("这台电视会忘掉它，要再连得重新配对。"); hides("特意存")
        tap(host, "断开")
        assertEquals(listOf(false), forgot)
        host.close()
        open(car = false) { TvSetupScreen({}, {}, home.link, {}) }
        tap(host, "换一台服务器"); settle()
        shows("忘掉它，重新找"); hides("特意存")
        host.close()
        CarMode.offer()
        CarMode.choose(app, true); CarMode.choose(app, false) // 停在「车机模式」这一项
        state.section = TvSection.Mine
        open(car = false)
        shows("和电视上一样"); hides("存歌上车"); hides("存歌音质"); hides("占用和清理")
    }

    /** 四种屏、两档大小都看一遍，图在 build/car-pages。 */
    @Test fun fitsEveryScreen() {
        fill()
        for ((w, h) in listOf(2560 to 1440, 1920 to 1080, 1920 to 720, 1080 to 1920)) for (size in listOf(CarSize.Auto, CarSize.Huge)) {
            RuntimeEnvironment.setQualifiers("w${w}dp-h${h}dp-${if (w > h) "land" else "port"}-mdpi")
            CarMode.choose(app, size)
            fun check(name: String) {
                val window = CarPageKit.window(host)
                CarPageKit.shoot(window, "$w×$h-${size.key}-$name")
                val scale = carDensity(w, h, w, h, size)
                for (node in CarPageKit.nodes(window)) {
                    assertTrue("$w×$h ${size.key} $name「${node.text}」出屏 ${node.bounds}", node.bounds.left >= -1 && node.bounds.right <= w + 1f)
                    if (node.text in listOf("清空", "删掉", "留着", "留着歌，断开", "断开，歌一起删掉", "取消"))
                        assertTrue("$w×$h ${size.key}「${node.text}」太矮 ${node.clickable}", (node.clickable?.height ?: 0f) >= 48 * scale - 2)
                }
            }
            settings()
            check("设置占用")
            tap(host, "删掉"); settle()
            check("设置删除")
            tap(host, "留着"); settle()
            repeat(5) { focus.moveFocus(FocusDirection.Up); host.advance() }
            check("设置存歌")
            host.close()
            connection()
            check("断开")
            host.close()
            open { TvSetupScreen({}, {}, parted = home.link.server) }
            check("撤销")
            host.close()
            val words = pairWords(null, listOf(KeepUsage("b", 320, 320, 2_300_000_000, "旧家")), { "2.3 GB" })
            open { androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.carPage()) { PairCode(PairAttempt(home.link.server, "i", "s", "t"), "", words, androidx.compose.ui.Modifier) {} } }
            shows("320 首还留在车里")
            check("配对码")
            host.close()
        }
    }
}
