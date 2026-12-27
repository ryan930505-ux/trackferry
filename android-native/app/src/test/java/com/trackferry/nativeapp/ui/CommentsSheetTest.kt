package com.trackferry.nativeapp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.GlassBottomSheet
import com.trackferry.nativeapp.design.LocalGlassBlurEnabled
import com.trackferry.nativeapp.design.LocalHazeState
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.model.CommentItem
import com.trackferry.nativeapp.model.ServerConfig
import com.trackferry.nativeapp.network.ClientApiService
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 热评抽屉停在哪一条：先画手里的评论，再换成服务器那一页，画面不能跟着跑到页尾。
 * 评论全是虚构的，服务器是本机的假服务，每一页可以先扣住再放行。
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [34])
open class CommentsSheetTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var server: HttpServer
    private val pool = Executors.newCachedThreadPool()
    private val gates = ConcurrentHashMap<String, CountDownLatch>()
    private val requestCounts = ConcurrentHashMap<String, AtomicInteger>()
    private var shown by mutableStateOf(true)
    private var song by mutableStateOf("纸船")
    private var held by mutableStateOf(emptyList<CommentItem>())
    private var serverHotOrder: List<Int>? = null
    private var stuckNext = false

    /** 服务器的次序不等于点赞或时间的次序：赞最多的排第 18，第 1 条反而最早写。 */
    private fun page(song: String, tab: String, offset: Int): String {
        val ids = if (tab == "hot" && offset == 0 && serverHotOrder != null) serverHotOrder!! else (offset + 1..offset + PAGE).toList()
        val items = ids.joinToString(",") { n ->
            val likes = if (n == 18) 9_000 else 1_000 - n
            val at = 1_600_000_000_000L + n * 86_400_000L
            """{"id":"$song-$tab-$n","user":"听众$n","text":"${text(song, tab, n)}","likes":$likes,"at":$at}"""
        }
        val more = if (stuckNext) true else offset == 0
        val next = if (stuckNext) offset else offset + PAGE
        return """{"on":true,"matched":"id","total":${if (tab == "hot") 321 else 654},"more":$more,"next":$next,"items":[$items]}"""
    }

    private fun text(song: String, tab: String, n: Int) = "$song$tab 第${n}条"

    private fun hold(tab: String, offset: Int = 0) = CountDownLatch(1).also { gates["$tab-$offset"] = it }

    private fun firstPage(song: String) = ClientApiService.parseCommentsPageJson(page(song, "hot", 0)).items

    @Before
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = pool
            createContext("/") { it.sendResponseHeaders(404, -1); it.close() }
            createContext("/api/client/v1/comments") { ex ->
                val q = ex.requestURI.query.split("&").associate { it.substringBefore("=") to it.substringAfter("=") }
                val tab = q.getValue("tab")
                val offset = q.getValue("offset").toInt()
                requestCounts["$tab-$offset"]?.incrementAndGet() ?: requestCounts.putIfAbsent("$tab-$offset", AtomicInteger(1)).let { }
                gates["$tab-$offset"]?.await(20, TimeUnit.SECONDS)
                val body = page(q.getValue("title"), tab, offset).toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            start()
        }
        ApplicationProvider.getApplicationContext<TrackFerryApp>().updateServerConfig(
            ServerConfig(lanUrl = "http://127.0.0.1:${server.address.port}", serverId = "fake", deviceToken = "fake-token"),
        )
    }

    @After
    fun stopServer() {
        gates.values.forEach { it.countDown() }
        server.stop(0)
        pool.shutdownNow()
    }

    private fun open(at: String? = null, initial: List<CommentItem>? = null) {
        held = initial ?: firstPage(song)
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    Box(Modifier.fillMaxSize()) {
                        GlassBottomSheet(visible = shown, title = "热评", onDismiss = {}) {
                            CommentsSheetContent(resetKey = "comments", trackTitle = song, trackArtist = "虚构歌手", startId = at, comments = held)
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun waitText(text: String) {
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    // 抽屉外层可点，合并后的语义树会把整张抽屉当成一个节点，位置都要在未合并的树里量
    private fun list() = rule.onNode(hasScrollToIndexAction(), useUnmergedTree = true)

    private fun drawn(tab: String, n: Int) =
        rule.onAllNodesWithText(text(song, tab, n), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun seen(tab: String, n: Int) = rule.onNodeWithText(text(song, tab, n), useUnmergedTree = true)

    private fun top(tab: String, n: Int): Dp = seen(tab, n).getUnclippedBoundsInRoot().top

    private fun assertAtTop(tab: String) {
        val now = (1..PAGE * 2).filter { drawn(tab, it) }
        assertTrue("应从第 1 条开始，实际画着 $now", 1 in now)
        seen(tab, 1).assertIsDisplayed()
        assertTrue("第 1 条应贴着列表顶", (top(tab, 1) - list().getUnclippedBoundsInRoot().top).value in 0f..60f)
    }

    @Test
    fun opensAtFirstAfterServerPageReplacesHeldOnes() {
        val hot = hold("hot")
        open()
        hot.countDown()
        waitText("共 321 条")
        assertAtTop("hot")
    }

    @Test
    fun switchingTabsStartsAtFirst() {
        open()
        waitText("共 321 条")
        val new = hold("new")
        rule.onNodeWithText("最新", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        new.countDown()
        waitText("共 654 条")
        assertAtTop("new")

        // 往下读过，再切回去也从头开始
        list().performTouchInput { swipeUp() }
        rule.onAllNodesWithText("热评", useUnmergedTree = true)[1].performClick()
        waitText("共 321 条")
        assertAtTop("hot")
    }

    @Test
    fun reopeningForAnotherSongStartsAtFirst() {
        open()
        waitText("共 321 条")
        list().performTouchInput { swipeUp() }
        shown = false
        rule.waitForIdle()
        song = "晚风"
        held = firstPage("晚风")
        val hot = hold("hot")
        shown = true
        rule.waitForIdle()
        hot.countDown()
        waitText("共 321 条")
        assertAtTop("hot")
    }

    @Test
    fun loadingMoreKeepsPlace() {
        open()
        waitText("共 321 条")
        val more = hold("hot", PAGE)
        assertEquals(0, requestCounts["hot-$PAGE"]?.get() ?: 0)
        list().performScrollToIndex(PAGE)
        rule.waitUntil(10_000) { requestCounts["hot-$PAGE"]?.get() == 1 }
        rule.waitForIdle()
        val before = top("hot", 20)
        more.countDown()
        rule.waitUntil(10_000) { drawn("hot", 21) }
        rule.waitForIdle()
        assertEquals(before.value, top("hot", 20).value, 1f)
        assertEquals(1, requestCounts["hot-$PAGE"]?.get())
    }

    @Test
    fun lateServerPageDoesNotPullReaderBack() {
        val hot = hold("hot")
        open()
        list().performTouchInput { swipeUp() }
        rule.waitForIdle()
        val listTop = list().getUnclippedBoundsInRoot().top
        // 正读着的那条：画面里最靠上、露全了的
        val reading = (1..PAGE).filter { drawn("hot", it) }
            .filter { top("hot", it) >= listTop }.minBy { top("hot", it).value }
        assertTrue("还没往下滑开", reading > 1)
        hot.countDown()
        waitText("共 321 条")
        seen("hot", reading).assertIsDisplayed()
        assertTrue("被拽回了顶部", !drawn("hot", 1))
    }

    @Test
    fun openingFromBubbleStopsAtThatOne() {
        val hot = hold("hot")
        open(at = "纸船-hot-9")
        val box = list().getUnclippedBoundsInRoot()
        fun assertCentered() {
            val one = seen("hot", 9).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertEquals((box.top + box.bottom).value / 2, (one.top + one.bottom).value / 2, 30f)
        }
        assertCentered()
        hot.countDown()
        waitText("共 321 条")
        assertCentered()

        // 切走再切回来，不再停在那一条
        rule.onNodeWithText("最新", useUnmergedTree = true).performClick()
        waitText("共 654 条")
        rule.onAllNodesWithText("热评", useUnmergedTree = true)[1].performClick()
        rule.waitForIdle()
        assertAtTop("hot")
    }

    @Test
    fun microScrollStaysNearTopWhenServerPageReordersFirst() {
        val hot = hold("hot")
        open()
        list().performTouchInput {
            swipe(start = androidx.compose.ui.geometry.Offset(centerX, centerY), end = androidx.compose.ui.geometry.Offset(centerX, centerY - 60f), durationMillis = 150)
        }
        rule.waitForIdle()
        assertTrue("轻滑后仍应看到前两条", drawn("hot", 1) && drawn("hot", 2))
        serverHotOrder = (2..18).toList() + listOf(1, 19, 20)
        hot.countDown()
        waitText("共 321 条")
        assertTrue("应留在顶部附近，看到新的第 1 条", drawn("hot", 2))
        assertTrue("不应被甩到页尾", !drawn("hot", 20))
    }

    @Test
    fun bubbleTargetWaitsForPageWhenCacheIsEmpty() {
        val hot = hold("hot")
        open(at = "纸船-hot-9", initial = emptyList())
        hot.countDown()
        waitText("共 321 条")
        val box = list().getUnclippedBoundsInRoot()
        val one = seen("hot", 9).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals((box.top + box.bottom).value / 2, (one.top + one.bottom).value / 2, 30f)
    }

    @Test
    fun bubbleTargetIsNotLocatedAgainAfterUserScrolls() {
        val hot = hold("hot")
        open(at = "纸船-hot-9")
        val box = list().getUnclippedBoundsInRoot()
        val one = seen("hot", 9).getUnclippedBoundsInRoot()
        assertEquals((box.top + box.bottom).value / 2, (one.top + one.bottom).value / 2, 30f)
        list().performTouchInput { swipeUp() }
        rule.waitForIdle()
        hot.countDown()
        waitText("共 321 条")
        assertTrue("用户已经自己滚动过，不应再拉回第 9 条", !drawn("hot", 9))
    }

    @Test
    fun stuckNextOffsetStopsLoadingMore() {
        stuckNext = true
        open()
        waitText("共 321 条")
        list().performScrollToNode(hasText("没有更多了"))
        rule.waitForIdle()
        assertEquals("游标不前进时不应请求第二页", 0, requestCounts["hot-$PAGE"]?.get() ?: 0)
        assertEquals(1, requestCounts["hot-0"]?.get() ?: 0)
    }

    private companion object {
        const val PAGE = 20
    }
}
