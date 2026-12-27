package com.trackferry.nativeapp.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import com.trackferry.nativeapp.model.ServerConfig
import com.trackferry.nativeapp.network.LiveFlow
import com.trackferry.nativeapp.network.LiveSnapshot
import com.trackferry.nativeapp.network.LyricsPayload
import com.trackferry.nativeapp.player.FakeMvHost
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [34])
class LyricsAndHistoryRefreshTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<TrackFerryApp>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val pool = Executors.newCachedThreadPool()
    private val saving = CountDownLatch(1)
    @Volatile private var asked = false
    @Volatile private var online = true
    @Volatile private var newest = 60

    @Before fun setUp() {
        server.executor = pool
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            val query = ex.requestURI.query.orEmpty()
            var code = 200
            fun fail(text: String) = """{"message":"$text"}""".also { code = 503 }
            val body = when {
                path == "/api/client/v1/me" ->
                    """{"user":{"id":1,"name":"管理员","role":"admin"},"can":{"settings":true},"server_id":"fake"}"""
                path.endsWith("/lyrics/candidates") -> if ("q=" in query) fail("搜不到") else
                    """{"selected":"auto","candidates":[{"id":"c1","origin":"online","source":"kuwo","title":"候选甲","lyrics":"[00:01.00]新词"}]}"""
                path.endsWith("/lyrics/choice") -> {
                    asked = true
                    saving.await()
                    if (online) """{"lyrics":"[00:01.00]新词","from":"kuwo","choice":"c1"}""" else fail("断了")
                }
                path == "/api/commands" -> if (!online) fail("断了") else {
                    val top = Regex("before=(\\d+)").find(query)?.groupValues?.get(1)?.toInt()?.minus(1) ?: newest
                    (top downTo maxOf(1, top - 49)).joinToString(",", """{"commands":[""", "]}") {
                        """{"id":$it,"query":"第${it}条","seen_ms":${1_700_000_000_000L + it * 1000L},"route":{"decision":"local","title":"第${it}条"}}"""
                    }
                }
                else -> "{}"
            }.toByteArray()
            ex.sendResponseHeaders(code, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        app.updateServerConfig(ServerConfig(lanUrl = "http://127.0.0.1:" + server.address.port, serverId = "fake", deviceToken = "test"))
        app.refreshCurrentMe()
        waitFor { app.currentMe.value.canSettings }
    }

    @After fun tearDown() {
        saving.countDown()
        server.stop(0)
        pool.shutdownNow()
    }

    private fun waitFor(done: () -> Boolean) = rule.waitUntil(10_000) { rule.waitForIdle(); done() }
    private fun shown(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun closeWhileSaving(): List<LyricsPayload> {
        val applied = mutableListOf<LyricsPayload>()
        var open by mutableStateOf(true)
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    if (open) LyricsPickerDialog(app, FakeMvHost.track("11"), onApplied = { applied += it }, onDismiss = { open = false })
                }
            }
        }
        waitFor { shown("采用") }
        rule.onNodeWithText("采用").performClick()
        waitFor { asked }
        open = false
        rule.waitForIdle()
        saving.countDown()
        return applied
    }

    @Test fun closingThePickerStillAppliesTheChosenLyrics() {
        val applied = closeWhileSaving()
        waitFor { applied.isNotEmpty() }
        assertEquals(listOf("kuwo"), applied.map { it.from })
    }

    @Test fun failureAfterClosingThePickerShowsANotice() {
        online = false
        val applied = closeWhileSaving()
        waitFor { app.playbackStore.state.value.notice?.failed == true }
        assertTrue(applied.isEmpty())
    }

    @Test fun failedSearchDropsThePreviousCandidates() {
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    LyricsPickerDialog(app, FakeMvHost.track("11"), onApplied = {}, onDismiss = {})
                }
            }
        }
        waitFor { shown("候选甲") }
        rule.onNodeWithText("搜索").performClick()
        waitFor { shown("搜不到") }
        assertTrue(!shown("候选甲"))
    }

    @Test fun openHistoryPicksUpNewRecordsAndKeepsOlderPages() {
        val state = HistoryState()
        var live by mutableStateOf(LiveSnapshot())
        online = false
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                HistorySheetContent(emptyList(), liveSnapshot = live, state = state, onSelectEntry = {})
            }
        }
        waitFor { state.error != null }
        online = true
        live = LiveSnapshot(flows = listOf(LiveFlow(id = 1)))
        waitFor { state.entries.size == 50 && state.error == null }
        state.page.intValue = 4
        waitFor { state.entries.size == 60 }
        newest = 62
        live = LiveSnapshot(flows = listOf(LiveFlow(id = 2)))
        waitFor { state.entries.size == 62 }
        assertEquals((62 downTo 1).map { "cmd-$it" }, state.entries.map { it.id })
        assertEquals(4, state.page.intValue)
    }
}
