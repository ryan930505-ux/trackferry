package com.trackferry.nativeapp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.trackferry.nativeapp.design.GlassBottomSheet
import com.trackferry.nativeapp.design.LocalGlassBlurEnabled
import com.trackferry.nativeapp.design.LocalHazeState
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.PlayHistoryEntry
import com.trackferry.nativeapp.model.PlaybackSnapshot
import com.trackferry.nativeapp.network.LiveSnapshot
import com.trackferry.nativeapp.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 矮屏上歌曲菜单内容比抽屉高时，要能滚到最后一项「去搜一下」并点到。 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h600dp-xxhdpi", sdk = [34])
class TrackMenuSheetTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun replayPicksInlineAndKeepsTheSelectedDeviceOnFailure() {
        val speaker = OutputTarget("speaker", "客厅", "", OutputKind.XiaoAi)
        val local = OutputTarget("local", "本机", "", OutputKind.Local)
        val entry = PlayHistoryEntry("cmd-8", "1", "风铃", "", "", "曲库", speaker.name, 0L,
            ArtworkPalette(Color.Blue, Color.White, Color.Black), deviceId = speaker.id)
        val sent = mutableListOf<String>()
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(LocalHazeState provides null, LocalGlassBlurEnabled provides false) {
                    GlassBottomSheet(visible = true, title = "这条点歌", onDismiss = {}) {
                        RecordDetailSheetContent(entry, listOf(local, speaker), PlaybackSnapshot(), LiveSnapshot(),
                            onReplay = { _, target -> sent.add(target.id); error("测试断网") })
                    }
                }
            }
        }
        fun node(text: String) = rule.onNodeWithText(text, useUnmergedTree = true)
        node("在客厅再放一次").performScrollTo().performClick()
        node("测试断网").performScrollTo().assertIsDisplayed()
        node("换地方").performScrollTo().performClick()
        node("本机").performScrollTo()
        assertTrue(node("换地方").getUnclippedBoundsInRoot().bottom <= node("本机").getUnclippedBoundsInRoot().top)
        node("本机").performClick()
        node("在本机再放一次").performScrollTo().performClick()
        node("测试断网").performScrollTo().assertIsDisplayed()
        assertEquals(listOf("speaker", "local"), sent)
    }

    @Test fun onlineSearchHasImmediatePlayAndArtistSearchWithoutTail() {
        val track = com.trackferry.nativeapp.data.SandboxRepository().library.value.tracks.first()
            .copy(artist = "甲 & 乙", sourceKey = "netease")
        var searched = ""
        var played = false
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                TrackMenuSheetContent(track, emptyList(), PlaybackSnapshot(), entryMenu = true, searchOnline = true,
                    onDismiss = {}, onSelectTarget = {}, onPlayNow = { played = true }, onPlayNext = {}, onAddToTail = {},
                    onAddToPlaylist = {}, onViewAlbum = {}, onViewArtist = {}, onSearchTrack = { searched = it.artist })
            }
        }
        rule.onNodeWithText("放到队尾").assertDoesNotExist()
        rule.onNodeWithText("现在放").performClick()
        rule.onNodeWithText("乙").performScrollTo().performClick()
        rule.runOnIdle { assertTrue(played); assertEquals("乙", searched) }
    }

    @Test fun localListeningEntryMenuStillOffersDownloadForLibrarySongs() {
        val song = com.trackferry.nativeapp.data.SandboxRepository().library.value.tracks.first().copy(id = "42", sourceKey = "library")
        val shown = androidx.compose.runtime.mutableStateOf(Triple(song, true, null as Boolean?))
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                val (track, listen, online) = shown.value
                CompositionLocalProvider(LocalListening provides listen) {
                    TrackMenuSheetContent(track, emptyList(), PlaybackSnapshot(), entryMenu = true, searchOnline = online,
                        onDismiss = {}, onSelectTarget = {}, onPlayNow = {}, onPlayNext = {}, onAddToTail = {},
                        onAddToPlaylist = {}, onViewAlbum = {}, onViewArtist = {})
                }
            }
        }
        rule.onNodeWithText("下载").assertExists()
        shown.value = Triple(song, true, false)
        rule.onNodeWithText("下载").assertExists()
        shown.value = Triple(song, false, null)
        rule.onNodeWithText("下载").assertDoesNotExist()
        shown.value = Triple(song.copy(id = "online:wyy:1", sourceKey = "wyy"), true, true)
        rule.onNodeWithText("下载").assertDoesNotExist()
    }

    @Test
    fun shortScreenScrollsToSearchActionAndClicksIt() {
        val track = Track(
            id = "42",
            title = "海边的信",
            artist = "阿潮 / 小舟 / 南风",
            artistId = "",
            album = "潮汐集",
            albumId = "",
            durationMs = 245_000L,
            artwork = ArtworkPalette(Color(0xFF4F7B82), Color(0xFF28464E), Color(0xFFD8B898)),
            sourcePlatform = "网易云",
            sourceKey = "wyy",
        )
        var searched: Track? = null
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(
                    LocalHazeState provides null,
                    LocalGlassBlurEnabled provides false,
                    LocalListening provides false,
                    LocalMv provides MvEntry(setOf(42L), { _, _ -> }),
                ) {
                    Box(Modifier.fillMaxSize()) {
                        GlassBottomSheet(
                            visible = true,
                            title = track.title,
                            subtitle = "${track.artist}　4:05",
                            onDismiss = {},
                        ) {
                            TrackMenuSheetContent(
                                track = track,
                                targets = emptyList(),
                                playback = PlaybackSnapshot(),
                                onDismiss = {},
                                onSelectTarget = {},
                                onPlayNow = {},
                                onPlayNext = {},
                                onAddToTail = {},
                                onAddToPlaylist = {},
                                onWatchMv = {},
                                onToggleFavorite = {},
                                onOpenVersions = {},
                                onSearchTrack = { searched = it },
                                onViewAlbum = {},
                                onViewArtist = {},
                            )
                        }
                    }
                }
            }
        }
        rule.waitForIdle()

        val search = rule.onNodeWithText("去搜一下", useUnmergedTree = true)
        val rootBottom = rule.onRoot().getUnclippedBoundsInRoot().bottom
        assertTrue("矮屏上「去搜一下」起初应在屏幕外", search.getUnclippedBoundsInRoot().top >= rootBottom)

        search.performScrollTo()
        rule.waitForIdle()
        search.assertIsDisplayed()
        assertTrue("滚到底后应完整露出", search.getUnclippedBoundsInRoot().bottom <= rootBottom)

        search.performClick()
        rule.waitForIdle()
        assertEquals(track.id, searched?.id)
    }
}
