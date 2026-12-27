package com.trackferry.nativeapp.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.data.SandboxRepository
import com.trackferry.nativeapp.design.LocalGlassBlurEnabled
import com.trackferry.nativeapp.design.LocalHazeState
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.model.ClientMeInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 播放列表里的“原来的列表”：有歌在放时点开，没有时直接列出。 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [34])
class KeptListsUiTest {
    @get:Rule val rule = createComposeRule()

    @Test fun oldListOpensFromTheQueueAndGoesBack() {
        val app = ApplicationProvider.getApplicationContext<TrackFerryApp>()
        val phone = app.playbackController
        val store = app.playbackStore
        val first = SandboxRepository().library.value.tracks.first()
        fun songs(vararg ids: String) = ids.map { first.copy(id = it, title = "歌$it", album = "专辑$it") }
        rule.runOnUiThread { phone.stopAndClear(keep = false) }
        runBlocking { phone.listening.bind(ClientMeInfo(serverId = "kept-ui", userId = 1), "http://127.0.0.1:1") { true } }
        rule.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    val playback by store.state.collectAsState()
                    QueueSheetContent(null, playback, onDismiss = {}, onSelectIndex = {}, onMoveItem = { _, _ -> },
                        onRemoveItem = {}, onKeepCurrentOnly = {}, onStopPlayback = {})
                }
            }
        }
        rule.runOnUiThread { store.setQueue(songs("11", "12"), 1, false); phone.stopAndClear() }
        rule.waitUntil(10_000) { rule.waitForIdle(); phone.listening.kept.value.size == 1 }
        rule.onNodeWithText("第 2 首，共 2 首　歌12").assertExists()

        rule.runOnUiThread { store.setQueue(songs("21", "22"), 0, false) }
        rule.onNodeWithText("第 2 首，共 2 首　歌12").assertDoesNotExist()
        rule.onNodeWithText("原来的列表").performClick()
        rule.onNodeWithText("第 2 首，共 2 首　歌12").performClick()
        rule.waitUntil(10_000) { rule.waitForIdle(); store.state.value.currentTrack?.id == "12" }
        rule.waitUntil(10_000) { rule.waitForIdle(); phone.listening.kept.value.singleOrNull()?.track?.id == "21" }
        assertFalse(store.state.value.isPlaying)
        assertEquals(listOf("11", "12"), store.state.value.queue.map { it.id })
    }
}
