package com.trackferry.nativeapp.ui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsStatesTest {
    @Test
    fun deckTakesFirstTwoStatesAndTheWorstLight() {
        val tabs = listOf(
            SettingReport("开", SettingLight.Ok),
            SettingReport(null, SettingLight.Off),
            SettingReport("没挂载", SettingLight.Warn),
            SettingReport("可用", SettingLight.Ok),
        )
        assertEquals(SettingReport("开 · 没挂载", SettingLight.Warn), deckReport(tabs))
        assertEquals(SettingReport("2 项", null), deckReport(listOf(SettingReport(), SettingReport())))
    }

    @Test
    fun savingMvFoldersLeavesOutTheOneGivenAtInstall() {
        val folders = mvFolders(
            JSONObject("""{"folders":[{"dir":"/mv/a","videos":3},{"dir":"/mv/b","deploy":true,"error":"missing"}],"auto":[{"dir":"/music","videos":2}]}"""),
        )
        assertEquals(listOf("/mv/a"), folders.custom)
        assertEquals(5, folders.videos)
        assertEquals("现在找不到", MvFolderWords.status(folders.folders[1], folders.auto, false))
    }
}
