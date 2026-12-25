package com.trackferry.nativeapp

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.ui.MusicFolders
import com.trackferry.nativeapp.ui.musicFolderState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [34])
class MusicFoldersTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun browseAddAndRemove() {
        val calls = mutableListOf<String>()
        val changes = mutableListOf<Boolean>()
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                MusicFolders({ method, path, body ->
                    calls += "$method $path" + body?.let { " " + it.getString("dir") }.orEmpty()
                    JSONObject(when {
                        path == "/api/library" -> """{"folder_main_dir":"/music","folder":{"path":"/music"},"folder_extra":[]}"""
                        path == "/api/library/folder/browse" -> """{"dir":"","parent":"","authorized":[],"dirs":[{"name":"music live","path":"/music live"}]}"""
                        path.startsWith("/api/library/folder/browse") -> """{"dir":"/music live","parent":"","authorized":[],"dirs":[]}"""
                        method == "POST" -> """{"folder_extra":[{"name":"现场 1","dir":"/music live","readable":true}]}"""
                        else -> """{"folder_extra":[]}"""
                    })
                }, { changes += it })
            }
        }
        rule.onNodeWithText("主文件夹").assertIsDisplayed()
        rule.onNodeWithText("添加文件夹").performClick()
        rule.onNodeWithText("music live").performScrollTo().performClick()
        rule.onNodeWithText("里面没有文件夹了。").assertExists()
        rule.onNodeWithText("添加这个文件夹").performScrollTo().performClick()
        rule.onNodeWithText("现场 1").assertIsDisplayed()
        rule.onNodeWithContentDescription("移除 现场 1").performClick()
        rule.onNodeWithText("确认移除").performClick()
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithText("现场 1").fetchSemanticsNodes().size)
        assertEquals(listOf(
            "GET /api/library", "GET /api/library/folder/browse", "GET /api/library/folder/browse?dir=%2Fmusic+live",
            "POST /api/library/folder/extra /music live", "DELETE /api/library/folder/extra/%E7%8E%B0%E5%9C%BA%201",
        ), calls)
        assertEquals(listOf(true, false), changes)
    }

    @Test
    fun oldServerHasNoFolderList() {
        assertFalse(musicFolderState(JSONObject("""{"use":{"folder":true}}""")).supported)
        assertEquals("", musicFolderState(JSONObject("""{"packaged":true,"folder_main_dir":"/music","folder_extra":[]}""")).main)
    }
}
