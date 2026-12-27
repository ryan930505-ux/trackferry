package com.trackferry.nativeapp.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.data.NetworkRepository
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.RouteKind
import com.trackferry.nativeapp.model.RouteStatus
import com.trackferry.nativeapp.model.ServerConfig
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.network.ClientApiService
import com.trackferry.nativeapp.network.RouteSelector
import java.io.ByteArrayInputStream
import java.io.SequenceInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer
import okio.source
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi", application = android.app.Application::class)
class FolderBrowseTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun tappingBeforeEofWaitsForTheWholeFolderInOriginalOrder() {
        val rest = CountDownLatch(1)
        val calls = AtomicInteger()
        val child = """{"id":"fld:files:d","parent_id":"fld:files:root","name":"星河","direct_tracks":4451,"total_tracks":4451,"child_count":0}"""
        val songs = (1..4451).map { """{"id":$it,"title":"山谷第${it}首","artist":"云朵","duration_ms":90000,"folder_rel":"星河/$it.flac"}""" }
        val prefix = """{"breadcrumbs":[{"id":"fld:files:root","name":"音乐文件夹"},{"id":"fld:files:d","name":"星河"}],"children":[],"folder":$child,"list_id":"libfolder:fld:files:d","tracks":[""" +
            songs.take(300).joinToString(",") + ","
        val suffix = object : ByteArrayInputStream((songs.drop(300).joinToString(",") + "]}").toByteArray()) {
            override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                check(rest.await(15, TimeUnit.SECONDS))
                return super.read(bytes, off, len)
            }
        }
        val api = ClientApiService(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.pathSegments.last()) {
                "tree" -> """{"available":true,"enabled":true,"missing_sources":null}""".toResponseBody()
                "root" -> """{"children":[$child],"folder":{"id":"fld:files:root","name":"音乐文件夹","direct_tracks":0,"total_tracks":4451,"child_count":1},"tracks":[]}""".toResponseBody()
                else -> {
                    calls.incrementAndGet()
                    SequenceInputStream(prefix.byteInputStream(), suffix).source().buffer().asResponseBody()
                }
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body).build()
        }.build())
        val repo = NetworkRepository(rule.activity.filesDir, api, RouteSelector(api), {
            ServerConfig(lanUrl = "http://127.0.0.1", deviceToken = "demo")
        })
        var played: Pair<List<Track>, Int>? = null
        rule.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                FolderBrowseScreen(repo, null, "1", OutputTarget("local", "本机", "", OutputKind.Local), {}, {},
                    { queue, index, _, _, _ -> played = queue to index }, {})
            }
        }
        fun waitFor(text: String) = rule.waitUntil(5000) {
            rule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        try {
            waitFor("星河")
            rule.onNodeWithText("星河").performClick()
            waitFor("本层歌曲")
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("山谷第2首"))
            rule.onNodeWithText("山谷第2首").performClick()
            rule.runOnIdle { assertNull(played) }
        } finally {
            rest.countDown()
        }
        rule.waitUntil(5000) { played != null }
        val (tracks, index) = checkNotNull(played)
        assertEquals(1, calls.get())
        assertEquals(1, index)
        assertEquals((1..4451).map(Int::toString), tracks.map { it.id })
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(4452)
        rule.onNodeWithText("山谷第4451首").assertExists()
    }

    @Test fun failureAndRetryStayInTheChildAndDoNotFetchTheWholeTree() {
        val calls = AtomicInteger()
        val trees = java.util.concurrent.CopyOnWriteArrayList<String?>()
        val api = ClientApiService(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.pathSegments.last()) {
                "tree" -> {
                    trees.add(request.url.queryParameter("summary"))
                    """{"available":true,"enabled":true}"""
                }
                "child" -> {
                    if (calls.incrementAndGet() == 1) throw java.net.SocketTimeoutException()
                    """{"folder":{"id":"child","name":"春日","direct_tracks":1,"total_tracks":1},"tracks":[{"id":8,"title":"远行"}]}"""
                }
                else -> error("重试跳到了其他目录")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build())
        val repo = NetworkRepository(rule.activity.filesDir, api, RouteSelector(api), {
            ServerConfig(lanUrl = "http://127.0.0.1", deviceToken = "demo")
        })
        rule.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                FolderBrowseScreen(repo, "child", "1", OutputTarget("local", "本机", "", OutputKind.Local), {}, {},
                    { _, _, _, _, _ -> }, {})
            }
        }
        rule.waitUntil(5000) { rule.onAllNodesWithText("重试").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("重试").performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText("远行").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(2, calls.get())
        assertEquals(listOf("1"), trees.toList())
    }

    private val rest = CountDownLatch(1)
    private val calls = AtomicInteger()
    private val trees = AtomicInteger()
    private var played: Pair<List<Track>, Int>? = null
    private val wide = androidx.compose.runtime.mutableStateOf(false)

    @org.junit.After fun release() { rest.countDown() }

    private val host = mutableStateOf<TrackSelection?>(null)

    private fun openLarge(failWide: Boolean = false, replaceTracks: Boolean = false, count: Int = 600,
                          restore: StateRestorationTester? = null) {
        val songs = (1..count).map { """{"id":$it,"title":"星光第${it}首","duration_ms":180000}""" }
        val prefix = """{"folder":{"id":"child","name":"星河","direct_tracks":$count,"total_tracks":$count},"tracks":[""" +
            songs.take(200).joinToString(",") + ","
        val tail = songs.drop(200).joinToString(",") + "]" +
            (if (replaceTracks) ""","tracks":[${songs.reversed().joinToString(",")}]""" else "") + "}"
        val api = ClientApiService(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = if (request.url.pathSegments.last() == "tree") {
                if (trees.incrementAndGet() > 1 && failWide) throw java.net.SocketTimeoutException()
                if (request.url.queryParameter("summary") != null) """{"available":true,"enabled":true}""".toResponseBody()
                else """{"available":true,"enabled":true,"root_id":"r","nodes":[{"id":"r"}]}""".toResponseBody()
            } else {
                val attempt = calls.incrementAndGet()
                val suffix = object : ByteArrayInputStream(tail.toByteArray()) {
                    override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                        if (restore == null || attempt == 2) check(rest.await(15, TimeUnit.SECONDS))
                        if (restore != null && attempt == 2) throw java.io.EOFException()
                        return super.read(bytes, off, len)
                    }
                }
                val start = if (request.url.queryParameter("sort") == "title") prefix.replace("星光", "晨光") else prefix
                SequenceInputStream(start.byteInputStream(), suffix).source().buffer().asResponseBody()
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body).build()
        }.build())
        val repo = NetworkRepository(rule.activity.filesDir, api, RouteSelector(api), {
            ServerConfig(lanUrl = "http://127.0.0.1", deviceToken = "demo")
        })
        val content: @androidx.compose.runtime.Composable () -> Unit = {
            val actual = androidx.compose.ui.platform.LocalWindowInfo.current
            val window = object : androidx.compose.ui.platform.WindowInfo by actual {
                override val containerSize get() = androidx.compose.ui.unit.IntSize(if (wide.value) 8000 else 400, 800)
            }
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalWindowInfo provides window) {
                TrackFerryTheme(ThemePreset.Mist) {
                    FolderBrowseScreen(repo, "child", "1", OutputTarget("local", "本机", "", OutputKind.Local), {}, {},
                        { queue, index, _, _, _ -> played = queue to index }, {})
                }
            }
        }
        if (restore == null) rule.setContent(content) else {
            // 仅提供已连接的本地假服务状态，让多选按钮可用，不启动真实应用服务。
            val app = TrackFerryApp()
            fun <T> setFlow(name: String, value: T) {
                val field = TrackFerryApp::class.java.getDeclaredField(name).apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                (field.get(app) as MutableStateFlow<T>).value = value
            }
            setFlow("_serverConfig", ServerConfig(lanUrl = "http://127.0.0.1", deviceToken = "demo"))
            setFlow("_routeStatus", RouteStatus(RouteKind.Lan, "http://127.0.0.1"))
            val context = object : android.content.ContextWrapper(rule.activity) {
                override fun getApplicationContext() = app
            }
            restore.setContent {
                CompositionLocalProvider(LocalContext provides context, LocalBatchBar provides host, content = content)
            }
        }
        waitFor("本层歌曲")
    }

    @Test fun selectingCurrentOrderKeepsPreviewAndPendingPlay() {
        openLarge()
        rule.onNodeWithText("星光第2首").performClick()
        rule.onNodeWithText("目录原序").performClick()
        rule.onNode(hasText("目录原序") and hasAnyAncestor(isPopup())).performClick()
        rest.countDown()
        waitFor("定位歌曲，按本层顺序连播")
        assertEquals(1, calls.get())
        rule.waitUntil(5000) { played != null }
        assertEquals("2", played!!.first[played!!.second].id)
    }

    @Test fun restoredPicksSurviveInterruptedPreviewAndRetry() {
        val restore = StateRestorationTester(rule)
        openLarge(restore = restore)
        waitFor("定位歌曲，按本层顺序连播")
        rule.onNodeWithText("多选").performClick()
        rule.runOnIdle {
            checkNotNull(host.value).apply { toggle(2); toggle(500) }
        }
        restore.emulateSavedInstanceStateRestore()
        waitFor("本层歌曲")
        rule.runOnIdle { assertNull(host.value) }
        rest.countDown()
        waitFor("重试")
        rule.onNodeWithText("重试").performClick()
        waitFor("定位歌曲，按本层顺序连播")
        rule.runOnIdle { assertEquals(listOf("2", "500"), host.value?.ordered()?.map { it.id }) }
    }

    @Test fun previewGroupsThousands() {
        openLarge(count = 4451)
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(65)
        rule.onNodeWithText("4,387", substring = true).assertExists()
    }

    private fun waitFor(text: String) = rule.waitUntil(5000) {
        rule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun playLayerReusesPreviewRequest() {
        openLarge()
        rule.onNodeWithText("播放文件夹").performClick()
        rule.runOnIdle { assertNull(played) }
        rest.countDown()
        rule.waitUntil(5000) { played != null }
        assertEquals(600, played!!.first.size)
        assertEquals(1, calls.get())
    }

    @Test fun replacedRowsStillPlayTheTappedId() {
        openLarge(replaceTracks = true)
        rule.onNodeWithText("星光第2首").performClick()
        rest.countDown()
        rule.waitUntil(5000) { played != null }
        val (tracks, index) = played!!
        assertEquals(598, index)
        assertEquals("2", tracks[index].id)
    }

    @Test fun changingOrderReplacesTheOldPreview() {
        openLarge()
        rule.onNodeWithText("目录原序").performClick()
        rule.onNodeWithText("按歌名排序").performClick()
        waitFor("晨光第2首")
        rule.onNodeWithText("星光第2首").assertDoesNotExist()
        rule.onNodeWithText("晨光第2首").performClick()
        rest.countDown()
        rule.waitUntil(5000) { played != null }
        assertEquals("2", played!!.first[played!!.second].id)
    }

    @Test fun previewShowsRemainingCountAndKeepsSongPosition() {
        openLarge()
        val list = rule.onNode(hasScrollToIndexAction())
        val song = rule.onNodeWithText("星光第2首")
        val top = song.fetchSemanticsNode().boundsInRoot.top
        list.performScrollToIndex(65)
        rule.onNodeWithText("正在读取其余 536 首…").assertExists()
        list.performScrollToIndex(0)
        rest.countDown()
        waitFor("定位歌曲，按本层顺序连播")
        assertEquals(top, song.fetchSemanticsNode().boundsInRoot.top, 1f)
    }

    @Test fun resizingDoesNotReloadReadySongs() {
        rest.countDown()
        openLarge()
        waitFor("定位歌曲，按本层顺序连播")
        rule.runOnIdle { wide.value = true }
        rule.waitForIdle()
        rule.waitUntil(5000) { trees.get() == 2 }
        rule.waitForIdle()
        assertEquals(1, calls.get())
    }

    @Test fun treeFailureDoesNotUnlockPartialPlayback() {
        openLarge(failWide = true)
        rule.runOnIdle { wide.value = true }
        rule.waitForIdle()
        rule.waitUntil(5000) { trees.get() == 2 }
        rule.waitForIdle()
        rule.onNodeWithText("定位歌曲，按本层顺序连播").assertDoesNotExist()
        rule.onNodeWithText("星光第2首").performClick()
        rule.runOnIdle { assertNull(played) }
        rest.countDown()
        rule.waitUntil(5000) { played != null }
        assertEquals(600, played!!.first.size)
    }

    @Test fun folderLogHasCountTimeAndSourceOnly() {
        rest.countDown()
        openLarge()
        waitFor("定位歌曲，按本层顺序连播")
        val line = com.trackferry.nativeapp.core.DiagLog.entries.value.last { it.tag == "文件夹" }.message
        assertTrue("600" in line && "ms" in line && "在线" in line)
        assertFalse("child" in line || "星河" in line)
    }
}
