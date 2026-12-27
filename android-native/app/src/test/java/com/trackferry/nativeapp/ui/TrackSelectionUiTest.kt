package com.trackferry.nativeapp.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.trackferry.nativeapp.data.SandboxRepository
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalGlassBlurEnabled
import com.trackferry.nativeapp.design.LocalHazeState
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.model.Track
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = android.app.Application::class)
class TrackSelectionUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun linkedCreditsOpenTheRightDetailAndSelectionOwnsTheWholeRow() {
        val track = SandboxRepository().library.value.tracks.first().copy(id = "1", artist = "甲 / 乙",
            album = "合集", albumId = "album", sourceKey = "library")
        val songs = AllSongsState().apply { items = listOf(track); loading = false }
        val opened = mutableListOf<LibraryRoute>()
        lateinit var selection: TrackSelection
        rule.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                CompositionLocalProvider(LocalLibraryOpen provides { opened.add(it) }) {
                    selection = rememberSongsSelection(songs)
                    LazyColumn {
                        allSongsRows(songs, selection, DesignTokens.Layout.gutterDp, null,
                            { _, _ -> fail() }, {}, {}, {})
                    }
                }
            }
        }
        fun tap(value: String) = rule.onNodeWithText(value, useUnmergedTree = true).performTouchInput { click() }
        tap(track.artist.substringAfter(" / "))
        tap(track.album)
        rule.runOnIdle {
            assertEquals("乙", (opened[0] as LibraryRoute.ArtistDetail).name)
            assertEquals(LibraryRoute.AlbumDetail(track.albumId), opened[1])
            selection.enter(songs.items)
        }
        tap(track.album)
        rule.runOnIdle { assertEquals(1, selection.count); assertEquals(2, opened.size) }
    }

    @Test fun returningFromAlbumPreservesCatalogPageAndScroll() {
        val original = SandboxRepository().library.value
        val albums = List(48) { i -> original.albums.first().copy(id = "test-$i", title = "第${i + 1}张", addedMs = 100L - i) }
        val library = original.copy(albums = albums, albumCount = null, trackCount = null)
        val pending = mutableStateOf<LibraryRoute?>(LibraryRoute.AlbumsCatalog)
        val restore = StateRestorationTester(rule)
        restore.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    LibraryScreen(library, null, com.trackferry.nativeapp.model.OutputTarget("local", "本机", "",
                        com.trackferry.nativeapp.model.OutputKind.Local), {}, {}, {}, { _, _ -> }, {}, {},
                        pendingRoute = pending.value, onConsumePendingRoute = { pending.value = null })
                }
            }
        }
        fun waitFor(title: String) = rule.waitUntil(5000) {
            rule.onAllNodesWithText(title, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        waitFor(albums.first().title)
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("下一页"))
        rule.onNodeWithText("下一页").performClick()
        waitFor(albums[24].title)
        val target = albums.last().title
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(target))
        fun tile() = rule.onNodeWithText(target, useUnmergedTree = true)
        val top = tile().fetchSemanticsNode().boundsInRoot.top
        tile().performTouchInput { click() }
        rule.waitForIdle()
        restore.emulateSavedInstanceStateRestore()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor(target)
        rule.waitForIdle()
        assertEquals(top, tile().fetchSemanticsNode().boundsInRoot.top, 1f)
    }

    @Test fun restoredLibraryOpensTheSameDetailBeforeHandlingBack() {
        val snapshot = SandboxRepository().library.value
        val start = mutableStateOf<LibraryRoute?>(LibraryRoute.ArtistDetail(snapshot.artists.first().id, snapshot.artists.first()))
        var current: LibraryRoute = LibraryRoute.Root
        val restore = StateRestorationTester(rule)
        restore.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    LibraryScreen(snapshot, null, com.trackferry.nativeapp.model.OutputTarget("local", "本机", "",
                        com.trackferry.nativeapp.model.OutputKind.Local), {}, {}, {}, { _, _ -> }, {}, {},
                        pendingRoute = start.value, onConsumePendingRoute = { start.value = null }, onPageChange = { current = it })
                }
            }
        }
        rule.runOnIdle { start.value = LibraryRoute.AlbumDetail(snapshot.albums.first().id) }
        rule.waitForIdle()
        restore.emulateSavedInstanceStateRestore()
        rule.runOnIdle {
            assertEquals(LibraryRoute.AlbumDetail(snapshot.albums.first().id), current)
            rule.activity.onBackPressedDispatcher.onBackPressed()
        }
        rule.runOnIdle { assertEquals(snapshot.artists.first().name, (current as LibraryRoute.ArtistDetail).name) }
    }

    @Test fun rowOwnsTapIncludingMvAndBackOnlyExitsSelection() {
        val track = SandboxRepository().library.value.tracks.first().copy(id = "1", sourceKey = "library")
        val songs = AllSongsState().apply {
            items = listOf(track, track.copy(id = "online:2", title = "在线条目", sourceKey = "online"))
            loading = false
        }
        var otherActions = 0
        val host = mutableStateOf<TrackSelection?>(null)
        val visible = mutableStateOf(true)
        val mv = MvEntry(setOf(1L)) { _, _ -> otherActions++ }
        lateinit var selection: TrackSelection
        val restore = StateRestorationTester(rule)
        restore.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                CompositionLocalProvider(LocalMv provides mv, LocalBatchBar provides host, LocalTabActive provides visible.value) {
                    BackHandler { otherActions++ }
                    val batch = rememberSongsSelection(songs)
                    selection = batch
                    LazyColumn {
                        allSongsRows(songs, batch, DesignTokens.Layout.gutterDp, null,
                            { _, _ -> otherActions++ }, { otherActions++ }, { otherActions++ }, {})
                    }
                }
            }
        }
        val title = rule.onNodeWithText(track.title, useUnmergedTree = true)
        val original = title.fetchSemanticsNode().boundsInRoot
        rule.runOnIdle { selection.enter(songs.items) }
        rule.onNode(isToggleable()).assertIsOff()
        assertEquals(original, title.fetchSemanticsNode().boundsInRoot)
        rule.onNodeWithText("MV", useUnmergedTree = true).performTouchInput { click() }
        rule.onNode(isToggleable()).assertIsOn()
        rule.onNodeWithText("在线条目").performTouchInput { click() }
        rule.runOnIdle { assertEquals(1, host.value?.count) }
        restore.emulateSavedInstanceStateRestore()
        rule.onNode(isToggleable()).assertIsOn()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.runOnIdle {
            assertNull(host.value)
            assertFalse(selection.active)
            assertEquals(0, otherActions)
        }
        title.performTouchInput { click() }
        rule.runOnIdle {
            assertEquals(1, otherActions)
            selection.enter(songs.items)
        }
        rule.onNode(isToggleable()).performClick()
        rule.runOnIdle { songs.page++ }
        rule.runOnIdle {
            assertNull(host.value)
            assertEquals(0, selection.count)
            selection.enter(songs.items)
        }
        rule.onNode(isToggleable()).performClick()
        rule.runOnIdle { visible.value = false }
        rule.runOnIdle {
            assertNull(host.value)
            assertFalse(selection.active)
        }
    }

    @Test fun restoredPicksWaitForTheListToLoad() {
        val track = SandboxRepository().library.value.tracks.first().copy(id = "1", sourceKey = "library")
        val all = listOf(track, track.copy(id = "2"))
        var firstRows = all
        lateinit var rows: MutableState<List<Track>>
        lateinit var selection: TrackSelection
        val restore = StateRestorationTester(rule)
        restore.setContent {
            CompositionLocalProvider(LocalTabActive provides true) {
                rows = remember { mutableStateOf(firstRows) }
                selection = rememberTrackSelection("album:1", rows.value)
            }
        }
        rule.runOnIdle {
            selection.enter(all)
            selection.toggleAll()
        }
        rule.waitForIdle()
        firstRows = emptyList() // 重建时列表还没读到
        restore.emulateSavedInstanceStateRestore()
        rule.runOnIdle {
            assertTrue(selection.active)
            assertEquals("还没加载完，不能清掉已选", 2, selection.count)
            rows.value = listOf(track)
        }
        rule.runOnIdle {
            assertEquals("加载完再剔除", listOf(track), selection.ordered())
            assertEquals(1, selection.count)
            rows.value = emptyList()
        }
        rule.runOnIdle {
            assertEquals("加载过以后，清空照旧剔除", 0, selection.count)
            assertTrue(selection.active)
        }
    }

    @Test fun restoredPicksStayUntilAddToPlaylistFindsNothing() {
        val track = SandboxRepository().library.value.tracks.first().copy(id = "1", sourceKey = "library")
        val all = listOf(track, track.copy(id = "2"))
        var firstRows = all
        lateinit var selection: TrackSelection
        val restore = StateRestorationTester(rule)
        restore.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false, LocalTabActive provides true) {
                    val rows = remember { mutableStateOf(firstRows) }
                    selection = rememberTrackSelection("songs:1", rows.value)
                    BatchActionBar(selection)
                }
            }
        }
        rule.runOnIdle {
            selection.enter(all)
            selection.toggleAll()
        }
        rule.waitForIdle()
        firstRows = emptyList()
        restore.emulateSavedInstanceStateRestore()
        rule.runOnIdle {
            assertTrue(selection.active)
            assertEquals(2, selection.count)
        }
        rule.onNodeWithText("加入歌单").performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertFalse(selection.active)
            assertEquals(0, selection.count)
        }
    }

    @Test fun filteringToNoMatchesKeepsSelectionActive() {
        val track = SandboxRepository().library.value.tracks.first().copy(id = "1", sourceKey = "library")
        val all = listOf(track, track.copy(id = "2"))
        lateinit var rows: MutableState<List<Track>>
        lateinit var selection: TrackSelection
        rule.setContent {
            CompositionLocalProvider(LocalTabActive provides true) {
                rows = remember { mutableStateOf(all) }
                selection = rememberTrackSelection("artist:1", rows.value)
            }
        }
        rule.runOnIdle {
            selection.enter(all)
            selection.toggleAll()
            assertEquals(2, selection.count)
        }
        rule.waitForIdle()
        rule.runOnIdle { rows.value = emptyList() }
        rule.waitForIdle()
        rule.runOnIdle {
            assertTrue("筛选没有结果仍留在多选", selection.active)
            assertEquals(0, selection.count)
        }
    }

    @Test fun restoredFolderSelectionIsUnavailableUntilComplete() {
        val track = SandboxRepository().library.value.tracks.first()
        val all = (1..600).map { track.copy(id = it.toString(), sourceKey = "library") }
        val host = mutableStateOf<TrackSelection?>(null)
        val preview = mutableStateOf(false)
        lateinit var selection: TrackSelection
        val restore = StateRestorationTester(rule)
        restore.setContent {
            CompositionLocalProvider(LocalBatchBar provides host, LocalTabActive provides true) {
                selection = rememberTrackSelection("folder:d", if (preview.value) all.take(64) else all, ready = !preview.value)
            }
        }
        rule.runOnIdle {
            selection.enter(all)
            selection.toggle(500)
        }
        rule.waitForIdle()
        preview.value = true
        restore.emulateSavedInstanceStateRestore()
        rule.runOnIdle {
            assertNull(host.value)
            assertFalse(selection.active)
            preview.value = false
        }
        rule.runOnIdle {
            assertSame(selection, host.value)
            assertEquals(listOf(all[499]), selection.ordered())
        }
    }
}
