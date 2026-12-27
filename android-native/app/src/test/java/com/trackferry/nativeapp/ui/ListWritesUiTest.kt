package com.trackferry.nativeapp.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.launch
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.data.NetworkRepository
import com.trackferry.nativeapp.data.SandboxRepository
import com.trackferry.nativeapp.design.LocalGlassBlurEnabled
import com.trackferry.nativeapp.design.LocalHazeState
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.model.PlaylistSource
import com.trackferry.nativeapp.model.ServerConfig
import com.trackferry.nativeapp.model.Track
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 写入发出后，界面换歌、收抽屉、切标签、换地址都不能丢结果。 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [34])
class ListWritesUiTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<TrackFerryApp>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val pool = Executors.newCachedThreadPool()
    private val release = CountDownLatch(1)
    private val writes = CopyOnWriteArrayList<String>()
    private val confirmed = CopyOnWriteArrayList<Pair<String, Boolean>>()
    @Volatile private var failing = false

    @Before fun setUp() {
        server.executor = pool
        server.createContext("/") { ex ->
            val path = ex.requestURI.path.removePrefix("/away").removePrefix("/other")
            val sent = ex.requestBody.bufferedReader().readText()
            var code = 200
            val editing = path == "/api/lists/local~1" || path == "/api/lists/local~1/items"
            val held = editing || path == "/api/client/v1/favorites" || path == "/api/lists" || path.startsWith("/api/lists/playlist-writes")
            if (held) {
                writes += "$path $sent"
                release.await(20, TimeUnit.SECONDS)
            }
            val body = when {
                path == "/api/client/v1/me" -> """{"user":{"id":1,"name":"管理员","role":"admin"},"can":{"settings":true},"server_id":"fake"}"""
                path == "/api/client/v1/favorites" && failing -> { code = 500; """{"message":"曲库没有响应"}""" }
                path == "/api/client/v1/favorites" -> """{"favorite":true,"targets":[{"id":"local","status":"changed"}]}"""
                path == "/api/library/playlists" -> """{"sources":[{"id":"local","name":"TrackFerry 本地","can_create":true}],"playlists":[{"guid":"local~1","name":"测试歌单","local":true}]}"""
                path == "/api/lists" -> """{"guid":"local~2","name":"新歌单","local":true}"""
                editing && failing -> { code = 500; """{"message":"歌单拒绝写入"}""" }
                editing && path.endsWith("/items") -> """{"changed":true}"""
                editing -> """{"name":"改过的歌单"}"""
                held -> {
                    val id = JSONObject(sent).getJSONArray("ids").getString(0)
                    if (failing) """{"targets":[{"id":"$id","name":"测试歌单","status":"failed","message":"写不进去"}]}"""
                    else """{"targets":[{"id":"$id","name":"测试歌单","status":"changed","added":1}]}"""
                }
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
        val store = app.networkRepository.onFavoriteConfirmed
        app.networkRepository.onFavoriteConfirmed = { id, on -> store(id, on); confirmed += id to on }
    }

    @After fun tearDown() {
        release.countDown()
        server.stop(0)
        pool.shutdownNow()
    }

    private fun until(done: () -> Boolean) = rule.waitUntil(10_000) { rule.waitForIdle(); done() }
    private fun notice() = app.playbackStore.state.value.notice?.text.orEmpty()
    private fun song(id: String) = SandboxRepository().library.value.tracks.first()
        .copy(id = id, title = "歌$id", sourceKey = "library", isFavorite = false)

    private fun show(content: @androidx.compose.runtime.Composable (NetworkRepository.ListSession) -> Unit) = rule.setContent {
        TrackFerryTheme(ThemePreset.Mist) {
            val session = remember { app.networkRepository.ListSession() }
            CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false,
                LocalTabActive provides true, LocalListSession provides session) { content(session) }
        }
    }

    private fun favorites(): Pair<(Track) -> Unit, (String) -> Unit> {
        var place by mutableStateOf("一")
        lateinit var tap: (Track) -> Unit
        show { tap = rememberFavoriteAction(app, it, place, currentTrackId = place) }
        rule.waitForIdle()
        return { track: Track -> tap(track) } to { next: String -> place = next }
    }

    @Test fun retryAndTrackChangeDismissOnlyTheFavoriteFailure() {
        failing = true
        release.countDown()
        val (tap, move) = favorites()
        rule.runOnIdle { tap(song("1")) }
        until { "歌1" in notice() }
        rule.runOnIdle { move("二") }
        until { notice().isEmpty() }
        rule.runOnIdle { tap(song("2")) }
        until { "歌2" in notice() }
        failing = false
        rule.runOnIdle { tap(song("2")) }
        until { confirmed.isNotEmpty() }
        assertTrue(notice().isEmpty())
        failing = true
        rule.runOnIdle { tap(song("3")) }
        until { "歌3" in notice() }
        rule.runOnIdle { app.playbackStore.showSuccess("另一项操作"); move("三") }
        rule.waitForIdle()
        assertEquals("另一项操作", notice())
    }

    @Test fun favoriteFinishesAfterTheSongChangesAndTwoSongsBothCount() {
        val (tap, move) = favorites()
        rule.runOnIdle { tap(song("1")); tap(song("1")); tap(song("2")) }
        until { writes.size == 1 }
        rule.runOnIdle { move("二") }
        rule.waitForIdle()
        release.countDown()
        until { confirmed.size == 2 }
        assertEquals("同一首只写一次，两首都生效", setOf("1" to true, "2" to true), confirmed.toSet())
        assertEquals(2, writes.size)
    }

    @Test fun lateFavoriteFailureNamesTheSong() {
        failing = true
        val (tap, move) = favorites()
        rule.runOnIdle { tap(song("1")) }
        until { writes.size == 1 }
        rule.runOnIdle { move("二") }
        release.countDown()
        until { "歌1" in notice() }
        assertTrue(confirmed.isEmpty())
    }

    @Test fun favoriteStillWorksAfterHomeControlIsReconfirmed() {
        release.countDown()
        val (tap, _) = favorites()
        app.networkRepository.setHomeControlAllowed(false)
        app.networkRepository.setHomeControlAllowed(true)
        rule.runOnIdle { tap(song("1")) }
        until { confirmed.isNotEmpty() }
    }

    @Test fun addressPushKeepsTheTypedNameAndTheWriteInFlight() {
        var made = ""
        show { NewPlaylistForm(listOf(PlaylistSource.Local), isOpen = { true }, onCancel = {}, onCreated = { made = it.name }) }
        rule.onNode(hasSetTextAction()).performTextInput("新歌单")
        app.syncServerNetworkUrls("", "http://127.0.0.1:${server.address.port}/away", emptyList())
        until { app.serverConfig.value.wanUrl.endsWith("/away") }
        rule.onNodeWithText("新歌单").assertExists()
        rule.onNodeWithText("创建歌单").performClick()
        until { writes.size == 1 }
        app.syncServerNetworkUrls("", "http://127.0.0.1:${server.address.port}/other", emptyList())
        release.countDown()
        until { made == "新歌单" }
    }

    /** 收起后整条多选栏卸掉，等于切了标签。 */
    private fun batchThenLeave() {
        var shown by mutableStateOf(true)
        val selection = TrackSelection()
        val songs = listOf(song("1"), song("2"))
        selection.enter(songs)
        selection.toggleAll()
        show { if (shown) BatchActionBar(selection) }
        rule.onNodeWithText("加入歌单").performClick()
        until { rule.onAllNodesWithText("测试歌单").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("测试歌单").performClick()
        until { writes.size == 1 }
        rule.onNodeWithText("收起", substring = true).performClick()
        rule.onNodeWithText("查看进度", substring = true).assertExists()
        rule.runOnIdle { selection.exit(); shown = false }
        rule.waitForIdle()
        // 回来又开始选别的，迟到的结果不能把这次多选关掉
        rule.runOnIdle { selection.enter(songs) }
        release.countDown()
        until { "测试歌单" in notice() }
        assertTrue(selection.active)
    }

    @Test fun batchFinishesAfterLeavingTheTab() {
        batchThenLeave()
        assertFalse(app.playbackStore.state.value.notice!!.failed)
    }

    @Test fun batchFailureAfterLeavingNamesThePlaylist() {
        failing = true
        batchThenLeave()
        assertTrue(app.playbackStore.state.value.notice!!.failed)
        assertTrue("写不进去" in notice())
    }

    @Test fun brokenBackupIsRemovedInsteadOfLeftBehind() {
        val uri = android.net.Uri.parse("content://demo.documents/document/1")
        val saved = java.io.ByteArrayOutputStream()
        val deleted = CopyOnWriteArrayList<String>()
        org.robolectric.Robolectric.setupContentProvider(BackupProvider::class.java, "demo.documents").deleted = deleted
        val resolver = app.contentResolver
        org.robolectric.Shadows.shadowOf(resolver).registerOutputStream(uri, saved)
        savePlaylistArchive(resolver, uri) { "PK".byteInputStream() }
        assertEquals("PK", saved.toString())
        assertTrue(deleted.isEmpty())
        val broken = object : java.io.InputStream() {
            var left = 3
            override fun read(): Int = if (left-- > 0) 1 else throw java.io.IOException("空间不足")
        }
        val failure = runCatching { savePlaylistArchive(resolver, uri) { broken } }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("空间不足"))
        assertEquals(1, deleted.size)
    }

    private fun editThenLeave(mode: PlaylistEdit) {
        val playlist = SandboxRepository().library.value.playlists.first().copy(id = "local~1", name = "测试歌单")
        var shown by mutableStateOf(true)
        var completed = false
        show {
            if (shown) PlaylistEditDialog(mode, playlist, emptySet(), onClose = { fail("不能关掉后来打开的页面") }) { name, _ ->
                if (mode == PlaylistEdit.Delete) app.networkRepository.deletePlaylist(playlist.id)
                else app.networkRepository.renamePlaylist(playlist.id, name)
                completed = true
            }
        }
        if (mode == PlaylistEdit.Rename) rule.onNode(hasSetTextAction()).performTextReplacement("改过的歌单")
        rule.onNodeWithText(mode.confirm).performScrollTo().performClick()
        until { writes.size == 1 }
        rule.runOnIdle { shown = false }
        rule.waitForIdle()
        release.countDown()
        until { "测试歌单" in notice() }
        assertEquals(!failing, completed)
        assertEquals(failing, app.playbackStore.state.value.notice?.failed)
    }

    @Test fun renameFinishesAfterLeavingAndReportsTheNewName() {
        editThenLeave(PlaylistEdit.Rename)
        assertTrue("改过的歌单" in notice())
        assertTrue("改过的歌单" in writes.single())
    }

    @Test fun deleteFailureSurvivesLeavingThePage() {
        failing = true
        editThenLeave(PlaylistEdit.Delete)
        assertTrue("歌单拒绝写入" in notice())
    }

    @Test fun removeSongSurvivesLeavingAndUsesThePressedReference() {
        val track = song("1")
        var shown by mutableStateOf(true)
        show { session ->
            if (shown) PwaButton("移除", onClick = {
                app.writeScope.launch { removeSong(app, session, "local~1", "测试歌单", track, "second") }
            })
        }
        rule.onNodeWithText("移除").performClick()
        until { writes.size == 1 }
        rule.runOnIdle { shown = false }
        rule.waitForIdle()
        release.countDown()
        until { "测试歌单" in notice() && track.title in notice() }
        assertEquals(false, app.playbackStore.state.value.notice?.failed)
        assertTrue("second" in writes.single())
    }

    @Test fun newPlaylistFollowsTheSourceFilter() {
        val sources = listOf(PlaylistSource.Local, PlaylistSource("emby", "Emby", false), PlaylistSource("feiniu", "飞牛", true))
        assertEquals("feiniu", createSourceFor("feiniu", sources))
        val twoWritable = sources + PlaylistSource("navidrome", "书房", true)
        assertEquals("navidrome", createSourceFor("navidrome", twoWritable))
        assertEquals("local", createSourceFor("emby", twoWritable))
        assertEquals("local", createSourceFor("all", sources))
        assertEquals("local", createSourceFor("feiniu", sources.take(2)))
    }
}

class BackupProvider : android.content.ContentProvider() {
    var deleted: MutableList<String> = mutableListOf()
    override fun onCreate() = true
    override fun call(method: String, arg: String?, extras: android.os.Bundle?): android.os.Bundle {
        deleted += method
        return android.os.Bundle()
    }
    override fun query(u: android.net.Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(uri: android.net.Uri) = null
    override fun insert(uri: android.net.Uri, values: android.content.ContentValues?) = null
    override fun delete(uri: android.net.Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<String>?) = 0
}
