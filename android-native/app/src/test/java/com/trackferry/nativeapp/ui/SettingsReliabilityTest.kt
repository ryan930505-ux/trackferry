package com.trackferry.nativeapp.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.network.parseAdminApiException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [34])
class SettingsReliabilityTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun aiSavedConfigUsesSubmittedAndServerPayload() {
        val submitted = AiModeConfigState(
            enabled = true,
            phrase = "进入问答",
            triggers = listOf("请问"),
            chat = AiChatCfg(kind = "responses", url = "https://api.example.com/v1", model = "m1", key = "secret-key", hasKey = false),
            speech = AiSpeechCfg(kind = "xiaoai"),
            devices = listOf(AiDeviceTarget("dev-1", continuous = true)),
        )
        val serverResp = JSONObject(
            """
            {
              "config": {
                "enabled": true,
                "phrase": "进入问答",
                "triggers": ["请问", "问一下"],
                "identity": "助手",
                "prompt": "简洁",
                "wait_cue": true,
                "music_skill": false,
                "fallback": "xiaoai",
                "chat": {"kind": "responses", "url": "https://api.example.com/v1", "model": "m1", "has_key": true},
                "speech": {"kind": "xiaoai", "url": "", "model": "", "voice": "", "style": "", "has_key": false},
                "devices": [{"id": "dev-1", "continuous": true}]
              }
            }
            """.trimIndent(),
        )
        val resolved = resolveAiSavedConfig(submitted, serverResp)
        assertEquals(listOf("请问", "问一下"), resolved.triggers)
        assertEquals("", resolved.chat.key)
        assertTrue(resolved.chat.hasKey)
        assertFalse(resolved.musicSkill)
        assertEquals(listOf(AiDeviceTarget("dev-1", true)), resolved.devices)
    }

    @Test
    fun speakerSyncReportsWhatXiaomiAnswered() {
        fun of(sync: String) = syncResultOf(JSONObject("""{"sync":$sync,"devices":[]}"""), 2)
        assertTrue(of("""{"outcome":"ok","count":2}""").first)
        assertTrue("旧服务端没有结果时按成功算", syncResultOf(JSONObject("""{"devices":[]}"""), 2).first)
        val failed = listOf(
            of("""{"outcome":"empty"}"""),
            of("""{"outcome":"relink_required","error_kind":"auth"}"""),
            of("""{"outcome":"error","error_kind":"network"}"""),
            of("""{"outcome":"error"}"""),
        )
        assertTrue(failed.none { it.first })
        assertEquals("每种原因说法不同", failed.size, failed.map { it.second }.toSet().size)
    }

    @Test
    fun aiHistoryPaginationUsesPageAndPages() {
        assertTrue(hasMoreAiHistory(JSONObject("""{"page":1,"pages":3,"items":[]}""")))
        assertFalse(hasMoreAiHistory(JSONObject("""{"page":3,"pages":3,"items":[]}""")))
        assertFalse(hasMoreAiHistory(JSONObject("""{"page":1,"pages":1,"has_more":true,"items":[]}""")))
    }

    @Test
    fun nonMusicWordsBlocksMutationsBeforeLoaded() {
        assertFalse(canMutateNonMusicWords(loaded = false, saving = false))
        assertFalse(canMutateNonMusicWords(loaded = true, saving = true))
        assertTrue(canMutateNonMusicWords(loaded = true, saving = false))
    }

    @Test
    fun hookSavePayloadPreservesDisabledStateClearsSecretAndOmitsTemplates() {
        val payload = buildHookSavePayload(
            provider = "dingtalk",
            name = "群通知",
            url = "",
            botToken = "",
            chatId = "",
            threadId = 0,
            signingSecret = "",
            clearSigningSecret = true,
            keyword = "TrackFerry",
            on = false,
            events = listOf("song.failed"),
        )
        assertFalse(payload.getBoolean("on"))
        assertTrue(payload.getBoolean("clear_signing_secret"))
        assertEquals("", payload.getString("signing_secret"))
        assertFalse(payload.has("templates"))

        val withNewSecret = buildHookSavePayload(
            provider = "feishu",
            name = "飞书群",
            url = "",
            botToken = "",
            chatId = "",
            threadId = 0,
            signingSecret = "new-sec",
            clearSigningSecret = true,
            keyword = "",
            on = false,
            events = listOf("song.missing"),
        )
        assertFalse(withNewSecret.getBoolean("on"))
        assertFalse(withNewSecret.getBoolean("clear_signing_secret"))
        assertEquals("new-sec", withNewSecret.getString("signing_secret"))
    }

    @Test
    fun tvListFiltersOutCastDevicesAndKeepsLegacyWithoutKind() {
        val root = JSONObject(
            """
            {
              "tvs": [
                {"id": "tv1", "name": "客厅电视", "kind": "tv", "online": true},
                {"id": "dlna1", "name": "客厅回音壁", "kind": "dlna", "online": true},
                {"id": "cc1", "name": "书房显示器", "kind": "chromecast", "online": false},
                {"id": "legacy1", "name": "旧版电视", "online": false}
              ]
            }
            """.trimIndent(),
        )
        val parsed = parseTvDevicesJson(root)
        assertEquals(listOf("tv1", "legacy1"), parsed.map { it.id })
    }

    @Test
    fun tvPairPasswordRequiredErrorPreservesCodeAndBuildsPayload() {
        val requiredErr = parseAdminApiException(403, """{"error":"tv_password_required","message":"需要管理员密码"}""")
        assertTrue(isTvPasswordRequired(requiredErr))
        assertEquals(403, requiredErr.statusCode)
        assertEquals("tv_password_required", requiredErr.errorCode)

        val wrongPwErr = parseAdminApiException(403, """{"error":"bad_password","message":"密码错误"}""")
        assertFalse(isTvPasswordRequired(wrongPwErr))

        val withoutPw = buildTvPairPayload("123456", null)
        assertEquals("123456", withoutPw.getString("code"))
        assertFalse(withoutPw.has("password"))

        val withPw = buildTvPairPayload("123456", "admin-pw")
        assertEquals("123456", withPw.getString("code"))
        assertEquals("admin-pw", withPw.getString("password"))
    }

    @Test
    fun folderForgetEmptyVisibilityMatchesServerConditions() {
        val emptyFolder = JSONObject("""{"readable":true,"top_level_entries":0}""")
        val nonEmptyFolder = JSONObject("""{"readable":true,"top_level_entries":5}""")
        val missingFolder = JSONObject("""{"error":"missing","readable":false,"top_level_entries":0}""")
        val libWithEmptySince = JSONObject("""{"tracks":12,"empty_since":"2026-12-22T10:00:00Z"}""")
        val libWithoutEmptySince = JSONObject("""{"tracks":12}""")
        val libZeroTracks = JSONObject("""{"tracks":0,"empty_since":"2026-12-22T10:00:00Z"}""")

        assertTrue(shouldShowForgetEmpty(true, "", emptyFolder, libWithEmptySince, orderSize = 1))
        assertFalse(shouldShowForgetEmpty(false, "", emptyFolder, libWithEmptySince, orderSize = 1))
        assertFalse(shouldShowForgetEmpty(true, "", nonEmptyFolder, libWithEmptySince, orderSize = 1))
        assertFalse(shouldShowForgetEmpty(true, "", missingFolder, libWithEmptySince, orderSize = 1))
        assertFalse(shouldShowForgetEmpty(true, "", emptyFolder, libWithoutEmptySince, orderSize = 1))
        assertFalse(shouldShowForgetEmpty(true, "", emptyFolder, libZeroTracks, orderSize = 1))
        assertFalse(shouldShowForgetEmpty(true, "unconfigured", emptyFolder, libWithEmptySince, orderSize = 1))

        val multiSourceLib = JSONObject(
            """
            {
              "tracks": 100,
              "empty_since": "2026-12-22T10:00:00Z",
              "last": {
                "parts": [
                  {"source": "feiniu", "tracks": 100},
                  {"source": "files", "tracks": 0}
                ]
              }
            }
            """.trimIndent(),
        )
        assertFalse(shouldShowForgetEmpty(true, "", emptyFolder, multiSourceLib, orderSize = 2))
    }

    @Test
    fun alarmSpeakersFilterByAuthorizationAndPickDefaultSafely() {
        val all = listOf(
            speaker("unauth", mode = "takeover", inAccount = true),
            speaker("offline_auth", mode = "off", inAccount = true),
            speaker("active_auth", mode = "takeover", inAccount = true),
            speaker("gone_auth", mode = "takeover", inAccount = false),
        )
        val authorized = filterAuthorizedAlarmSpeakers(all) { it != "unauth" }
        assertEquals(listOf("offline_auth", "active_auth"), authorized.map { it.id })
        assertEquals("active_auth", pickDefaultAlarmSpeaker(authorized)?.id)

        val none = filterAuthorizedAlarmSpeakers(all) { false }
        assertTrue(none.isEmpty())
        assertNull(pickDefaultAlarmSpeaker(none))
    }

    @Test
    fun alarmPreviewRespectsEmptyServerListAndWarning() {
        assertNull(parseAlarmPreviewResponse(JSONObject(), 7, 30))
        val emptyResp = JSONObject("""{"items":[],"warning":"法定调休日历未更新"}""")
        val parsed = parseAlarmPreviewResponse(emptyResp, 7, 30)
        assertNotNull(parsed)
        assertTrue(parsed!!.items.isEmpty())
        assertEquals("法定调休日历未更新", parsed.warning)

        val filledResp = JSONObject("""{"items":[{"date":"01-02","weekday":"周五","time":"07:30"}]}""")
        val parsedFilled = parseAlarmPreviewResponse(filledResp, 7, 30)
        assertEquals(1, parsedFilled!!.items.size)
        assertEquals("", parsedFilled.warning)
    }

    @Test
    fun morePageRowsRespectPermissions() {
        val adminPages = visibleMoreRows(canSettings = true, canManageAnyAlarm = true).mapNotNull { it.page }
        assertEquals(
            listOf(MoreSubPage.Speakers, MoreSubPage.TV, MoreSubPage.Say, MoreSubPage.Flow, MoreSubPage.Settings),
            adminPages,
        )

        val memberWithAlarm = visibleMoreRows(canSettings = false, canManageAnyAlarm = true).mapNotNull { it.page }
        assertEquals(listOf(MoreSubPage.Speakers, MoreSubPage.Say, MoreSubPage.Settings), memberWithAlarm)
        assertFalse(canAccessMoreSubPage(MoreSubPage.TV, canSettings = false, canManageAnyAlarm = true))
        assertFalse(canAccessMoreSubPage(MoreSubPage.Flow, canSettings = false, canManageAnyAlarm = true))

        val memberNoAlarm = visibleMoreRows(canSettings = false, canManageAnyAlarm = false).mapNotNull { it.page }
        assertEquals(listOf(MoreSubPage.Say, MoreSubPage.Settings), memberNoAlarm)
        assertFalse(canAccessMoreSubPage(MoreSubPage.Speakers, canSettings = false, canManageAnyAlarm = false))
    }

    @Test
    fun speakerOutOfAccountIsNeitherOnlineNorConnected() {
        // 旧服务端仍会带着原来的在线和接管
        val gone = speaker("old", mode = "takeover", inAccount = false).asShown()
        assertFalse(gone.isOnline)
        assertEquals("off", gone.mode)
        assertEquals("paused", gone.watchState)
        val present = speaker("new", mode = "takeover", inAccount = true)
        assertEquals(present, present.asShown())
    }

    @Test
    fun settingPickIndexButtonDistinguishesDuplicateLabelsByIndex() {
        var pickedIdx = 0
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                SettingPickIndexButton(
                    options = listOf("同名设备（LX06）", "同名设备（LX06）"),
                    selectedIndex = pickedIdx,
                    onSelectIndex = { pickedIdx = it },
                )
            }
        }
        rule.onNodeWithText("同名设备（LX06）").performClick()
        rule.waitForIdle()
        // 触发按钮 + 弹窗内 2 个选项，点击弹窗中的第二项（索引 2）
        val nodes = rule.onAllNodesWithText("同名设备（LX06）")
        nodes[2].performClick()
        rule.waitForIdle()
        assertEquals(1, pickedIdx)
    }

    @Test
    fun sourceRollbackFollowsKeyAfterRefresh() {
        val a = OnlineSourceItem("a", "A", true)
        val b = OnlineSourceItem("b", "B", true)
        val sources = mutableListOf(b, a.copy(enabled = false, lastMs = 42))
        sources.setSourceEnabled(a.key, true)
        assertEquals(listOf(b, a.copy(lastMs = 42)), sources)
        sources.clear()
        sources.setSourceEnabled(a.key, true)
        assertTrue(sources.isEmpty())
    }

    @Test
    fun hookCallbacksKeepConcurrentChangesAndIgnoreDeletion() {
        val hook = HookTargetItem("a", "generic", "原名", "", true, emptyList())
        val targets = mutableListOf(hook.copy(name = "新名", enabled = false))
        targets.updateHook(hook.id) { it.copy(statusText = "ok", statusOk = true) }
        assertFalse(targets.single().enabled)
        targets.updateHook(hook.id) { it.copy(enabled = true) }
        assertEquals(hook.copy(name = "新名", statusText = "ok", statusOk = true), targets.single())
        val other = hook.copy(id = "b")
        targets[0] = other
        targets.updateHook(hook.id) { it.copy(enabled = false) }
        assertEquals(other, targets.single())
        targets.clear()
        targets.updateHook(hook.id) { it.copy(statusOk = false) }
        assertTrue(targets.isEmpty())
    }

    @Test
    fun nonMusicWordsRequireAnExplicitArray() {
        assertNull(customNonMusicWords(JSONObject()))
        assertNull(customNonMusicWords(JSONObject("""{"custom":{}}""")))
        assertEquals(emptyList<String>(), customNonMusicWords(JSONObject("""{"custom":[]}""")))
        assertEquals(listOf("天气"), customNonMusicWords(JSONObject("""{"custom":["天气"]}""")))
    }

    @Test
    fun scanRetriesUntilCompletionAndReportsFinalError() {
        val failed = folderScanProgress(null)
        assertTrue(failed.running)
        assertNotNull(failed.error)
        val running = folderScanProgress(JSONObject("""{"running":true,"last":{"error":"旧错误"}}"""))
        assertTrue(running.running)
        assertNull(running.error)
        val done = folderScanProgress(JSONObject("""{"running":false,"last":{"source":"many","error":"无法读取"}}"""))
        assertFalse(done.running)
        assertEquals("无法读取", done.error)
        val other = JSONObject("""{"running":false,"last":{"source":"feiniu","error":"连接失败"}}""")
        assertNull(folderScanProgress(other).error)
    }

    @Test
    fun forgetEmptyRequiresStarted() {
        assertFalse(forgetEmptyStarted(JSONObject("""{"started":false}""")))
        assertFalse(forgetEmptyStarted(JSONObject()))
        assertTrue(forgetEmptyStarted(JSONObject("""{"started":true}""")))
    }

    @Test
    fun clearUsesReturnedOccupancyEvenBelowOneMegabyte() {
        val response = JSONObject("""{"parts":[{"kind":"covers","bytes":0,"files":0},{"kind":"mp3","bytes":5,"files":1}]}""")
        assertEquals(5L, cacheUsage(response, "mp3")?.bytes)
        assertEquals(1, cacheUsage(response, "mp3")!!.mb)
        assertEquals(0, cacheUsage(response, "covers")!!.mb)
        assertNull(cacheUsage(response, "thumbs"))
        assertNull(cacheUsage(JSONObject("""{"bytes":0}"""), "songs"))
        assertEquals(1, cacheUsage(JSONObject("""{"bytes":0,"songs":1}"""), "songs")!!.count)
        val songs = cacheUsage(JSONObject("""{"songs":2,"bytes":3145728}"""), "songs")!!
        assertEquals(2, songs.count)
        assertEquals(3, songs.mb)
    }

    @Test
    fun lateFailureOnlyRevertsTheStillVisibleChoice() {
        var limit = 4096
        rollbackIfCurrent(limit, 1024) { limit = 512 }
        assertEquals(4096, limit)
        rollbackIfCurrent(limit, 4096) { limit = 1024 }
        assertEquals(1024, limit)
        rollbackIfCurrent(listOf("a", "b"), listOf("b", "a")) { error("顺序已变") }
        rollbackIfCurrent(false, true) { error("开关已变") }
    }

    private fun speaker(id: String, mode: String, inAccount: Boolean) = SpeakerDeviceState(
        id = id,
        name = "音箱-$id",
        hardware = "LX06",
        modelSubtitle = "",
        isOnline = true,
        mode = mode,
        hush = "normal",
        mp3 = false,
        usesMusicApi = false,
        coverAudioId = "",
        watchState = "listening",
        inAccount = inAccount,
    )
}
