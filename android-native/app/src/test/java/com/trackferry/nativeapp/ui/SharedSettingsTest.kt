package com.trackferry.nativeapp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.LocalGlassBlurEnabled
import com.trackferry.nativeapp.design.LocalHazeState
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.model.*
import com.trackferry.nativeapp.player.MvController.MvFolderSnapshot
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w400dp-h900dp-xxhdpi")
class SharedSettingsTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<TrackFerryApp>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    private val folderRead = CountDownLatch(1)
    private val trackRequests = java.util.concurrent.atomic.AtomicInteger()
    private val submitted = java.util.concurrent.atomic.AtomicReference<String>()

    private val viewSaved = java.util.concurrent.atomic.AtomicBoolean()
    private val reply = CountDownLatch(1)
    @Volatile private var putStatus = 200
    @Volatile private var readStatus = 200
    @Volatile private var folders = """{"folders":[{"dir":"/old"},{"dir":"/new"}]}"""
    @Volatile private var identify = true
    @Volatile private var online = false

    private fun login(admin: Boolean) {
        val role = if (admin) "admin" else "member"
        server.createContext("/") { exchange ->
            var code = 200
            val json = when (exchange.requestURI.path) {
                "/api/library/tracks" -> {
                    check(exchange.requestURI.query.contains("sort=name"))
                    if (trackRequests.incrementAndGet() == 1) code = 503
                    """{"items":[{"id":"7","title":"曲目"}],"total":5001,"pages":251}"""
                }
                "/api/cast/scan" -> {
                    code = 503
                    """{"message":"scan failed"}"""
                }
                "/api/cast" -> """{"error":"poll ok","devices":[]}"""
                "/api/client/v1/ping" -> if (online) """{"server_id":"fake"}""" else "{}"
                "/api/client/v1/me" -> if (!identify) {
                    code = 503
                    "{}"
                } else """{"user":{"id":2,"name":"test","role":"$role"},"can":{"settings":$admin}}"""
                "/api/lists/mirror" -> """{"can_manage":false,"items":[]}"""
                "/api/library/folder/browse" -> """{"dir":"/extra"}"""
                "/api/library/folders/setting" -> {
                    viewSaved.set(true)
                    "{}"
                }
                "/api/sources/quality" -> {
                    if (exchange.requestMethod == "PUT") reply.await(15, TimeUnit.SECONDS)
                    "{}"
                }
                "/api/client/v1/mv/folders" -> if (exchange.requestMethod == "PUT") {
                    submitted.set(exchange.requestBody.bufferedReader().readText())
                    if (putStatus != 200) reply.await(15, TimeUnit.SECONDS)
                    code = putStatus
                    if (code == 200) """{"folders":[{"dir":"/new"}]}""" else """{"message":"put failed"}"""
                } else {
                    folderRead.await(10, TimeUnit.SECONDS)
                    code = readStatus
                    if (code == 200) folders else """{"message":"read failed"}"""
                }
                "/api/devices" -> """{"devices":[{"device_id":"speaker","name":"测试音箱"}]}"""
                else -> "{}"
            }.toByteArray()
            exchange.sendResponseHeaders(code, json.size.toLong())
            exchange.responseBody.use { it.write(json) }
        }
        server.start()
        app.updateServerConfig(ServerConfig(lanUrl = "http://127.0.0.1:" + server.address.port, serverId = "fake", deviceToken = "test"))
        app.refreshCurrentMe()
        rule.waitUntil(10_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            app.currentMe.value.role == role && app.currentMe.value.userId == 2L
        }
    }

    @After fun close() {
        folderRead.countDown()
        reply.countDown()
        server.stop(0)
    }

    private fun showFolders() {
        login(true)
        folderRead.countDown()
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    val scope = rememberCoroutineScope()
                    val view = remember { FolderViewState() }
                    val mv = remember { MvFoldersState() }
                    Column {
                        FoldersViewCard(app, view, Unit, false, {}, {}, scope)
                        MvFoldersCard(app, mv, true, {}, scope)
                    }
                }
            }
        }
    }

    private fun awaitText(text: String) {
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun addFolder() {
        awaitText("添加文件夹")
        rule.onNodeWithText("添加文件夹").performClick()
        awaitText("添加这个文件夹")
        rule.onNodeWithText("添加这个文件夹").performClick()
        rule.waitUntil(10_000) { submitted.get() != null }
    }

    @Test fun rejectedAdditionShowsReasonAndLeavesSettingsScopeUsable() {
        putStatus = 400
        showFolders()
        reply.countDown()
        addFolder()
        awaitText("put failed")
        rule.onNode(hasText("put failed") and hasAnyAncestor(isDialog())).assertExists()
        rule.onNodeWithText("添加这个文件夹").assertIsEnabled()
        rule.onNodeWithContentDescription("关闭").performClick()
        rule.onNodeWithText("添加文件夹").assertIsEnabled()
        rule.onNode(isToggleable()).performClick()
        rule.waitUntil(10_000) { viewSaved.get() }
    }

    @Test fun closedPickerReportsFailureAndRequiresFreshListAfterUncertainPut() {
        putStatus = 503
        showFolders()
        addFolder()
        rule.onNodeWithContentDescription("关闭").performClick()
        rule.waitForIdle()
        reply.countDown()
        awaitText("put failed")
        rule.onNodeWithText("添加文件夹").assertIsNotEnabled()
        rule.onAllNodesWithText("移除")[0].assertIsNotEnabled()
        folders = """{"folders":[{"dir":"/old"},{"dir":"/extra"}]}"""
        putStatus = 200
        submitted.set(null)
        rule.onNodeWithText("put failed", substring = true).performClick()
        awaitText("/extra")
        rule.onAllNodesWithText("移除")[0].performClick()
        rule.waitUntil(10_000) { submitted.get() != null }
        assertEquals("/extra", org.json.JSONObject(submitted.get()).getJSONArray("folders").getString(0))
    }

    @Test fun uncertainAdditionBlocksPickerAndFailedRetryKeepsCardLocked() {
        putStatus = 503
        showFolders()
        reply.countDown()
        addFolder()
        awaitText("put failed")
        rule.onNodeWithText("添加这个文件夹").assertIsNotEnabled()
        rule.onNodeWithContentDescription("关闭").performClick()
        readStatus = 503
        rule.onNodeWithText("put failed", substring = true).performClick()
        awaitText("read failed")
        rule.onNodeWithText("添加文件夹").assertIsNotEnabled()
        rule.onAllNodesWithText("移除")[0].assertIsNotEnabled()
    }

    @Test fun failedRemovalRequiresReadBeforeEditingAgain() {
        putStatus = 503
        showFolders()
        reply.countDown()
        awaitText("移除")
        rule.onAllNodesWithText("移除")[0].performClick()
        awaitText("put failed")
        rule.onNodeWithText("添加文件夹").assertIsNotEnabled()
        rule.onAllNodesWithText("移除")[0].assertIsNotEnabled()
    }

    @Test fun failedFirstReadCanBeRetriedInPlace() {
        readStatus = 503
        showFolders()
        awaitText("read failed")
        rule.onNodeWithText("添加文件夹").assertIsNotEnabled()
        readStatus = 200
        rule.onNodeWithText("read failed", substring = true).performClick()
        awaitText("移除")
        rule.onNodeWithText("添加文件夹").assertIsEnabled()
    }

    @Test fun pendingIdentityPreservesInFlightSaveAndScanUntilConfirmed() {
        login(true)
        val put = CompletableDeferred<Unit>()
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate).launch {
            app.mv.saveFolders({ put.await(); MvFolderSnapshot(true, 0, "saved") }) { MvFolderSnapshot(false, 1, "done") }
        }
        rule.waitForIdle()
        identify = false
        app.refreshCurrentMe()
        rule.waitUntil(10_000) { rule.waitForIdle(); app.currentMe.value.userId == 0L }
        put.complete(Unit)
        rule.waitForIdle()
        org.junit.Assert.assertFalse(job.isCancelled)
        assertEquals("saved", app.mv.folderScanPayload.value)
        identify = true
        app.refreshCurrentMe()
        rule.waitUntil(10_000) { rule.waitForIdle(); app.mv.folderScanPayload.value == "done" }
    }

    @Test fun routeRecoveryRestartsExhaustedFolderScan() {
        login(true)
        var polls = 0
        app.mv.trackFolderScan(MvFolderSnapshot(true, 0, "start"), waitsMs = longArrayOf(1)) {
            if (++polls <= 3) error("offline")
            MvFolderSnapshot(false, 1, "done")
        }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
        assertEquals(3, polls)
        online = true
        kotlinx.coroutines.runBlocking { app.probeRoute(true) }
        rule.waitForIdle()
        assertEquals(RouteKind.Lan, app.routeStatus.value.kind)
        assertEquals("done", app.mv.folderScanPayload.value)
    }

    @Test fun sharedQualityDisablesOnlyTheSavingSetting() {
        login(true)
        val config = app.serverConfig.value
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    SettingsSubPage(PerformanceTier.Low, config, RouteStatus(), emptyList(),
                        SandboxSimulationState(), 0, {}, {}, {}, {}, {}, {}, {}, startGroup = "play", onBack = {})
                }
            }
        }
        rule.onNodeWithText("音质").performClick()
        rule.onNodeWithText("省流量").performClick()
        rule.onNodeWithText("要最高").assertIsNotEnabled()
        rule.onNodeWithText("省流量").assertIsNotEnabled()
        rule.onNodeWithText("320k").assertIsEnabled()
        reply.countDown()
        rule.waitUntil(10_000) { rule.onAllNodes(isEnabled() and hasText("要最高")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun reopeningFoldersRequiresCurrentGetBeforeReplacingList() {
        login(true)
        val cached = mvFolders(org.json.JSONObject("""{"folders":[{"dir":"/old"}]}"""))
        app.mv.trackFolderScan(com.trackferry.nativeapp.player.MvController.MvFolderSnapshot(false, 0, cached)) { error("idle") }
        val state = MvFoldersState()
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    MvFoldersCard(app, state, true, {})
                }
            }
        }
        rule.onNodeWithText("添加文件夹").assertIsNotEnabled()
        rule.onNodeWithText("移除").assertIsNotEnabled()
        folderRead.countDown()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("移除").fetchSemanticsNodes().size == 2 }
        rule.onNodeWithText("添加文件夹").assertIsEnabled()
        rule.onAllNodesWithText("移除")[0].performClick()
        rule.waitUntil(10_000) { submitted.get() != null }
        val dirs = org.json.JSONObject(submitted.get()).getJSONArray("folders")
        org.junit.Assert.assertEquals(1, dirs.length())
        org.junit.Assert.assertEquals("/new", dirs.getString(0))
    }

    @Test fun adminCanStopReadOnlyMirror() {
        login(true)
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    NeteasePlaylistDetailScreen(
                        NeteasePlaylist("mirror", "副本", 0, artwork = ArtworkPalette(Color.Red, Color.Blue, Color.Gray)),
                        null, OutputTarget("local", "本机", "", OutputKind.Local), {}, {}, { _, _ -> },
                        { Result.success(Unit) }, { Result.success(Unit) }, {},
                    )
                }
            }
        }
        rule.onNodeWithText("现在刷新").assertExists()
        rule.onNodeWithText("不再同步").performClick()
        rule.onNodeWithText("取消").assertExists()
    }

    @Test fun membersOnlySeeLocalQualityChoices() {
        login(false)
        val config = app.serverConfig.value
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    SettingsSubPage(PerformanceTier.Low, config, RouteStatus(), emptyList(),
                        SandboxSimulationState(), 0, {}, {}, {}, {}, {}, {}, {}, startGroup = "play", onBack = {})
                }
            }
        }
        rule.onNodeWithText("音质").performClick()
        rule.onNodeWithText("320k").assertExists()
        for (text in listOf("投屏", "测试音箱", "在线音源", "音乐服务器", "还没加服务器")) {
            rule.onNodeWithText(text).assertDoesNotExist()
        }
    }

    @Test fun onlineRetryReallyRequestsTheSameSort() {
        login(false)
        val state = AllSongsState()
        state.sortBy("name")
        rule.setContent {
            androidx.compose.runtime.LaunchedEffect(state.request) {
                state.load(app, null, LibrarySnapshot(trackCount = 5001), true)
            }
        }
        rule.waitUntil(10_000) { rule.waitForIdle(); state.error != null }
        org.junit.Assert.assertEquals(1, trackRequests.get())
        rule.runOnIdle { state.sortBy("name") }
        rule.waitUntil(10_000) { rule.waitForIdle(); state.loaded }
        org.junit.Assert.assertEquals(2, trackRequests.get())
        org.junit.Assert.assertEquals("曲目", state.items.single().title)
    }

    @Test fun manualScanFailureSurvivesSuccessfulPoll() {
        login(true)
        val active = androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(LocalTabActive provides active.value, LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    TVSubPage {}
                }
            }
        }
        rule.onNodeWithText("重新搜索").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("scan failed").fetchSemanticsNodes().isNotEmpty() }
        active.value = true
        rule.waitUntil(10_000) { rule.onAllNodesWithText("poll ok").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("scan failed").assertExists()
    }
}
