package com.trackferry.nativeapp.ui

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.data.SandboxRepository
import com.trackferry.nativeapp.design.LocalGlassBlurEnabled
import com.trackferry.nativeapp.design.LocalHazeState
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.model.PerformanceTier
import com.trackferry.nativeapp.model.RouteStatus
import com.trackferry.nativeapp.model.SandboxSimulationState
import com.trackferry.nativeapp.model.ServerConfig
import com.trackferry.nativeapp.model.Track
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 设置、测试面板和运行记录显示的要跟得上服务端，结果也不能被紧接着的重读冲掉。 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [34])
class SettingsFreshnessTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<TrackFerryApp>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val pool = Executors.newCachedThreadPool()
    private val release = CountDownLatch(1)
    private val calls = CopyOnWriteArrayList<String>()

    @Before fun setUp() {
        server.executor = pool
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            ex.requestBody.readBytes()
            calls += "${ex.requestMethod} ${ex.requestURI}"
            var code = 200
            val body = when {
                path == "/api/client/v1/me" -> """{"user":{"id":1,"name":"管理员","role":"admin"},"can":{"settings":true},"server_id":"fake"}"""
                path == "/api/playing" -> """{"single":true,"pool":"library","hours":3}"""
                path == "/api/config/import" -> """{"applied_settings":3}"""
                path == "/api/takeover/runs" -> """{"stream_ready":true,"runs":[]}"""
                path.endsWith("/takeover-test") -> { code = 502; """{"message":"音箱没有响应"}""" }
                path == "/api/acquire/tasks" -> { release.await(20, TimeUnit.SECONDS); """{"tasks":[{"status":"queued"}]}""" }
                path == "/api/ai-mode/history" || path.endsWith("/history") -> """{"items":[],"anchor":7,"page":1,"pages":2,"total":7}"""
                "ai" in path -> """{"config":{"enabled":true,"phrase":"进入问答"},"stream_ready":true}"""
                else -> "{}"
            }.toByteArray()
            runCatching {
                ex.sendResponseHeaders(code, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
        }
        server.start()
        app.updateServerConfig(ServerConfig(lanUrl = "http://127.0.0.1:${server.address.port}", serverId = "fake", deviceToken = "test"))
        app.refreshCurrentMe()
        until { app.currentMe.value.canSettings }
    }

    @After fun tearDown() {
        release.countDown()
        server.stop(0)
        pool.shutdownNow()
    }

    private fun until(done: () -> Boolean) = rule.waitUntil(15_000) { rule.waitForIdle(); done() }
    private fun shown(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun count(call: String) = calls.count { it.substringBefore('?') == call }

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) = rule.setContent {
        TrackFerryTheme(ThemePreset.Mist) {
            val session = remember { app.networkRepository.ListSession() }
            CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false,
                LocalTabActive provides true, LocalListSession provides session) { content() }
        }
    }

    @Test fun restoringABackupRereadsEverythingItCarries() {
        val uri = android.net.Uri.parse("content://test/backup.json")
        shadowOf(app.contentResolver).registerInputStream(uri, "{}".byteInputStream())
        val files = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    dispatchResult(requestCode, uri)
                }
            }
        }
        val config = app.serverConfig.value
        show {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides files) {
                SettingsSubPage(PerformanceTier.Low, config, RouteStatus(), emptyList(),
                    SandboxSimulationState(), 0, {}, {}, {}, {}, {}, {}, {}, startGroup = "device", onBack = {})
            }
        }
        val carried = listOf("/api/playing", "/api/acquire", "/api/sources/subsonic", "/api/storage", "/api/devices", "/api/library").map { "GET $it" }
        until { carried.all { count(it) > 0 } }
        rule.onNodeWithText("空间与维护").performClick()
        until { shown("备份与恢复") }
        rule.onAllNodesWithText("备份与恢复")[0].performClick()
        until { rule.onAllNodesWithText("备份与恢复").fetchSemanticsNodes().size > 1 }
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("配置备份与恢复"))
        rule.onAllNodesWithText("备份与恢复")[1].performScrollTo().performClick()
        until { shown("导入恢复") }
        rule.onNodeWithText("导入恢复").performClick()
        rule.onNodeWithText("选择备份文件预检").performClick()
        until { shown("确认覆盖并恢复") }
        val before = carried.associateWith(::count)
        rule.onNodeWithText("确认覆盖并恢复").performClick()
        until { carried.all { count(it) > before.getValue(it) } }
    }

    @Test fun failedSpeakerTestKeepsItsReason() {
        val speaker = SpeakerDeviceState("s1", "客厅", "", "", true, "takeover", "normal", false, false, "", "listening")
        show { androidx.compose.foundation.layout.Column { SpeakerTestPanel(speaker) } }
        until { count("GET /api/takeover/runs") > 0 }
        rule.onNodeWithText("开始测试").performClick()
        until { shown("音箱没有响应") }
        val before = count("GET /api/takeover/runs")
        until { count("GET /api/takeover/runs") >= before + 2 }
        assertTrue(shown("音箱没有响应"))
    }

    @Test fun acquiringOneSongDoesNotBlockAnother() {
        lateinit var acquire: (Track) -> Unit
        show { acquire = rememberEntryAcquire(app, LocalListSession.current!!) }
        rule.waitForIdle()
        val song = SandboxRepository().library.value.tracks.first().copy(sourceKey = "wyy")
        rule.runOnIdle {
            acquire(song.copy(id = "online:wyy:1", title = "甲"))
            acquire(song.copy(id = "online:wyy:1", title = "甲"))
            acquire(song.copy(id = "online:wyy:2", title = "乙"))
        }
        until { count("POST /api/acquire/tasks") == 2 }
        release.countDown()
        until { app.playbackStore.state.value.notice != null }
        assertEquals(2, count("POST /api/acquire/tasks"))
    }

    @Test fun rereadingHooksKeepsTheTestResult() {
        val hooks = JSONArray().put(JSONObject().put("id", "a").put("name", "群")).put(JSONObject().put("id", "b"))
        val tested = hookTargetsOf(hooks, emptyList()).map { if (it.id == "a") it.copy(statusText = "测试发送成功", statusOk = true) else it }
        val again = hookTargetsOf(hooks, tested)
        assertEquals("测试发送成功" to true, again[0].statusText to again[0].statusOk)
        assertEquals("待测试" to null, again[1].statusText to again[1].statusOk)
    }

    @Test fun firstHistoryPageKeepsFollowingTheLatest() {
        show { AiModeConfigSheet(emptyList(), onDismiss = {}, onSaved = { _, _, _ -> }) }
        fun reads() = calls.filter { "/history?" in it }.map { it.substringAfter('?') }
        until { shown("运行记录") }
        rule.onNodeWithText("运行记录").performClick()
        until { reads().size >= 3 }
        assertEquals("第一页一直看最新的", setOf("page=1&anchor=0"), reads().toSet())
        until { rule.onAllNodesWithText("下一页").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("下一页").performScrollTo().performClick()
        until { "page=2&anchor=7" in reads() }
    }
}
