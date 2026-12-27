package com.trackferry.nativeapp.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.LocalGlassBlurEnabled
import com.trackferry.nativeapp.design.LocalHazeState
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.model.ServerConfig
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [34])
class AlarmSaveFlowTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<TrackFerryApp>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val pool = Executors.newCachedThreadPool()
    private val refreshStarted = CountDownLatch(1)
    private val refreshGate = CountDownLatch(1)
    @Volatile private var holdingRefresh = false
    @Volatile private var refreshBody = alarmJson("服端改名")

    private fun alarmJson(name: String) = """
        {"alarms":[{"id":1,"name":"$name","enabled":true,"device_id":"spk1","device_name":"客厅音箱",
        "hour":7,"minute":30,"repeat_kind":"cn_workday","weekdays_mask":62,"source_kind":"favorites",
        "source_ref":"{}","source_label":"我的收藏","shuffle":true,"end_mode":"once","end_value":1,
        "volume":35,"restore_volume":true,"conflict_mode":"interrupt","fallback_tone":true,"can_edit":true}],
        "years":[2025,2026],"calendar":{"checked_at":"2026-01-01T00:00:00Z"}}
    """.trimIndent()

    @Before
    fun setUp() {
        server.executor = pool
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            var code = 200
            val body = when {
                path == "/api/client/v1/me" ->
                    """{"user":{"id":1,"name":"管理员","role":"admin"},"can":{"settings":true,"alarm_devices":"*"},"server_id":"fake"}"""
                path == "/api/devices" ->
                    """{"devices":[{"device_id":"spk1","alias":"客厅音箱","hardware":"LX06","presence":"online","in_account":true,"mode":"takeover"}]}"""
                path == "/api/alarms" && ex.requestMethod == "GET" -> {
                    if (holdingRefresh) {
                        refreshStarted.countDown()
                        refreshGate.await(15, TimeUnit.SECONDS)
                        refreshBody
                    } else alarmJson("晨间音乐")
                }
                path == "/api/alarms/1" && ex.requestMethod == "PUT" -> {
                    holdingRefresh = true
                    "{}"
                }
                path == "/api/alarms/1" && ex.requestMethod == "DELETE" -> {
                    holdingRefresh = true
                    "{}"
                }
                path == "/api/alarms/preview" -> """{"items":[]}"""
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
            app.currentMe.value.canSettings && app.currentMe.value.canManageAnyAlarm
        }
    }

    @After
    fun tearDown() {
        refreshGate.countDown()
        server.stop(0)
        pool.shutdownNow()
    }

    private fun showAlarmEditor() {
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    SpeakersAlarmsPage(onBack = {})
                }
            }
        }
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("音乐闹钟", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText("音乐闹钟", substring = true)[0].performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("编辑").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText("编辑")[0].performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("编辑音乐闹钟").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun saveClosesImmediatelyAndLateRefreshKeepsNextEditor() {
        showAlarmEditor()
        rule.onNodeWithText("保存闹钟").performScrollTo().performClick()
        rule.waitUntil(10_000) { refreshStarted.count == 0L }
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("编辑音乐闹钟").fetchSemanticsNodes().isEmpty()
        }
        assertTrue(rule.onAllNodesWithText("已保存闹钟修改").fetchSemanticsNodes().isNotEmpty())

        rule.onAllNodesWithText("编辑")[0].performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("编辑音乐闹钟").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(rule.onAllNodesWithText("保存闹钟").fetchSemanticsNodes().isNotEmpty())
        assertFalse(rule.onAllNodesWithText("正在保存…").fetchSemanticsNodes().isNotEmpty())

        refreshGate.countDown()
        Thread.sleep(200)
        rule.waitForIdle()
        assertTrue("刷新晚回来不能关掉后来打开的编辑窗口", rule.onAllNodesWithText("编辑音乐闹钟").fetchSemanticsNodes().isNotEmpty())
        assertTrue("刷新不能改掉新窗口里的内容", rule.onAllNodesWithText("晨间音乐").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun deleteClosesImmediatelyBeforeRefresh() {
        showAlarmEditor()
        rule.onNodeWithText("删除").performScrollTo().performClick()
        rule.waitUntil(10_000) { refreshStarted.count == 0L }
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("编辑音乐闹钟").fetchSemanticsNodes().isEmpty()
        }
        assertTrue(rule.onAllNodesWithText("已删除闹钟").fetchSemanticsNodes().isNotEmpty())
        refreshBody = """{"alarms":[],"years":[2025,2026],"calendar":{}}"""
        refreshGate.countDown()
        rule.waitUntil(10_000) {
            rule.waitForIdle()
            rule.onAllNodesWithText("还没有音乐闹钟", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
