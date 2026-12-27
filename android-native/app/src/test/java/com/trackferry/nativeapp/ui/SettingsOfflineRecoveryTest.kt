package com.trackferry.nativeapp.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.LocalGlassBlurEnabled
import com.trackferry.nativeapp.design.LocalHazeState
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.model.PerformanceTier
import com.trackferry.nativeapp.model.RouteKind
import com.trackferry.nativeapp.model.RouteStatus
import com.trackferry.nativeapp.model.SandboxSimulationState
import com.trackferry.nativeapp.model.ServerConfig
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [34])
class SettingsOfflineRecoveryTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<TrackFerryApp>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val pool = Executors.newCachedThreadPool()
    private val counts = ConcurrentHashMap<String, AtomicInteger>()
    private val release = java.util.concurrent.CountDownLatch(1)
    @Volatile private var user = 1
    @Volatile private var online = false

    private val watched = listOf("/api/listening", "/api/playing", "/api/comments/settings", "/api/acquire", "/api/library")

    private fun count(path: String): Int = counts[path]?.get() ?: 0

    @Before
    fun setUp() {
        server.executor = pool
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            var code = 200
            val body = when {
                path == "/api/client/v1/me" ->
                    """{"user":{"id":$user,"name":"管理员","role":"admin"},"can":{"settings":true},"server_id":"fake"}"""
                path in watched && path != "/api/listening" -> {
                    counts.getOrPut(path) { AtomicInteger() }.incrementAndGet()
                    if (!online) {
                        code = 503
                        """{"message":"offline"}"""
                    } else when (path) {
                        "/api/playing" -> """{"single":false,"pool":"favorites","hours":5}"""
                        "/api/comments/settings" -> """{"on":false,"covers":false}"""
                        "/api/acquire" -> """{"settings":{"place":"music"},"status":{}}"""
                        else -> """{"use":{"order":["feiniu"],"feiniu":true},"library":{"tracks":0}}"""
                    }
                }
                path == "/api/listening" && ex.requestMethod == "PUT" -> {
                    counts.getOrPut("writes") { AtomicInteger() }.incrementAndGet()
                    release.await(15, java.util.concurrent.TimeUnit.SECONDS)
                    "{}"
                }
                path == "/api/listening" -> {
                    counts.getOrPut(path) { AtomicInteger() }.incrementAndGet()
                    """{"listen":false,"interval_ms":1500,"idle":true,"quiet_min":10,"idle_ms":6000,"together":true,"sleep":false,"sleep_from":"01:00","sleep_to":"07:00"}"""
                }
                else -> "{}"
            }.toByteArray()
            ex.sendResponseHeaders(code, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        app.updateServerConfig(
            ServerConfig(lanUrl = "http://127.0.0.1:" + server.address.port, serverId = "fake", deviceToken = "test"),
        )
        app.refreshCurrentMe()
        rule.waitUntil(10_000) {
            rule.waitForIdle()
            app.currentMe.value.canSettings
        }
    }

    @After
    fun tearDown() {
        release.countDown()
        server.stop(0)
        pool.shutdownNow()
    }

    private fun showListening(route: () -> RouteStatus) {
        val config = app.serverConfig.value
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    SettingsSubPage(
                        PerformanceTier.Low, config, route(), emptyList(),
                        SandboxSimulationState(), 0, {}, {}, {}, {}, {}, {}, {},
                        startGroup = "speaker", onBack = {},
                    )
                }
            }
        }
        rule.waitUntil(10_000) {
            rule.waitForIdle()
            watched.all { count(it) >= 1 }
        }
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("语音与点歌").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText("语音与点歌")[0].performClick()
        rule.waitUntil(10_000) {
            rule.waitForIdle()
            rule.onAllNodesWithText("听音箱说的话").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun queuedSettingDoesNotFollowAnotherAccountOnTheSameServer() {
        showListening { RouteStatus() }
        val toggle = isToggleable() and hasAnySibling(hasText("听音箱说的话"))
        rule.onAllNodes(toggle)[0].performClick()
        rule.waitUntil(10_000) { count("writes") == 1 }
        rule.onAllNodes(toggle)[0].performClick()
        rule.runOnIdle {
            user = 2
            app.updateServerConfig(app.serverConfig.value.copy(deviceToken = "other"))
            app.refreshCurrentMe()
        }
        rule.waitUntil(10_000) { rule.waitForIdle(); app.currentMe.value.userId == 2L }
        release.countDown()
        // 等到第二笔被拒绝、开关退回已确认值，或错误地发出了第二笔。
        rule.waitUntil(10_000) { count("writes") > 1 || rule.onAllNodes(toggle and isOn()).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, count("writes"))
    }

    @Test
    fun reconnectReadsOnlyUnreadItemsAndRouteSwitchDoesNotReread() {
        val baseUrl = "http://127.0.0.1:" + server.address.port
        var route by mutableStateOf(RouteStatus(kind = RouteKind.Offline, serverId = "fake"))
        showListening { route }
        assertEquals("离线时已读到的听歌识别不该被算作未读", 1, count("/api/listening"))

        online = true
        route = RouteStatus(kind = RouteKind.Lan, activeUrl = baseUrl, serverId = "fake")
        val unread = listOf("/api/playing", "/api/comments/settings", "/api/acquire", "/api/library")
        rule.waitUntil(10_000) {
            rule.waitForIdle()
            unread.all { count(it) >= 2 }
        }
        assertEquals("已经读到的听歌识别自动重连时不重读", 1, count("/api/listening"))

        route = RouteStatus(kind = RouteKind.Wan, activeUrl = baseUrl, serverId = "fake")
        Thread.sleep(200)
        rule.waitForIdle()
        assertEquals(1, count("/api/listening"))
        unread.forEach { assertEquals("在家/在外切换不重读 $it", 2, count(it)) }
    }
}
