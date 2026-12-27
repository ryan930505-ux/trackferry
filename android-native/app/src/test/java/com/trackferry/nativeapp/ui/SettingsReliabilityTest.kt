package com.trackferry.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.network.parseAdminApiException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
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
        fun of(sync: String) = syncNoticeOf(JSONObject(sync), 2)
        assertTrue(of("""{"outcome":"ok","count":2}""").tone == "ok")
        assertTrue("旧服务端没有结果时按成功算", syncNoticeOf(null, 2).tone == "ok")
        val failed = listOf(
            of("""{"outcome":"empty"}"""),
            of("""{"outcome":"relink_required","error_kind":"auth"}"""),
            of("""{"outcome":"error","error_kind":"network"}"""),
            of("""{"outcome":"error"}"""),
        )
        assertTrue(failed.none { it.tone == "ok" })
        assertEquals("每种原因说法不同", failed.size, failed.map { it.title }.toSet().size)
    }

    @Test
    fun homeNoticesFollowWhyNobodyListens() {
        fun texts(paused: String?, watching: Int = 1, hidden: Boolean = false) = homeNotices(VoiceStatus(paused = paused, watching = watching), hidden).map { it.text }
        // 没读到（普通成员一直是这样）和正在听时不提示
        assertTrue(texts(null).isEmpty() && texts("").isEmpty())
        val said = listOf("unlinked", "off", "relink_required", "sleep").map { texts(it).single() } + texts("", watching = 0).single()
        assertEquals("每种原因说法不同", said.size, said.toSet().size)
        // 关掉提示后，登录失效和睡眠时段仍要说
        assertTrue(texts("unlinked", hidden = true).isEmpty() && texts("off", hidden = true).isEmpty())
        assertTrue(texts("relink_required", hidden = true).isNotEmpty() && texts("sleep", hidden = true).isNotEmpty())
    }

    @Test
    fun attentionDotOnlyWhenTheAccountNeedsWork() {
        assertFalse(VoiceStatus().needsAttention)
        assertFalse(VoiceStatus().withAccount(JSONObject("""{"account":{"linked":true}}""")).needsAttention)
        assertTrue(VoiceStatus().withAccount(JSONObject("""{"account":{"linked":false}}""")).needsAttention)
        assertTrue(VoiceStatus().withAccount(JSONObject("""{"account":{"linked":true,"relink_required":true}}""")).needsAttention)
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
    fun editingHookPreservesTemplatesOutsideTheCurrentEvent() {
        val templates = mapOf("song.started" to "{{title}}", "song.failed" to "{{reason}}")
        val payload = buildHookSavePayload("generic", "新名称", "", "", "", 0, "", false, "", true,
            listOf("song.started"), templates)
        val out = payload.getJSONObject("templates")
        templates.forEach { (event, template) -> assertEquals(template, out.getString(event)) }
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

    @Test
    fun lifecycleStopsOnlyCastingAndSwitchingTabsStopsItToo() {
        val owner = object : androidx.lifecycle.LifecycleOwner {
            override val lifecycle = androidx.lifecycle.LifecycleRegistry.createUnsafe(this)
        }
        var active by mutableStateOf(true)
        var seenActive = false
        var polls = 0
        var polling = false
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner) {
                KeepAliveTabSlot(active = active, animateInitialMount = false) {
                    seenActive = LocalTabActive.current
                    CastPolling(true, null, false) {
                        polls++
                        polling = true
                        try { kotlinx.coroutines.awaitCancellation() } finally { polling = false }
                    }
                }
            }
        }
        fun move(state: androidx.lifecycle.Lifecycle.State) {
            rule.runOnIdle { owner.lifecycle.currentState = state }
            rule.waitForIdle()
        }
        move(androidx.lifecycle.Lifecycle.State.STARTED)
        assertTrue(polling)
        move(androidx.lifecycle.Lifecycle.State.CREATED)
        assertTrue(seenActive)
        assertFalse(polling)
        move(androidx.lifecycle.Lifecycle.State.STARTED)
        assertEquals(2, polls)
        active = false
        rule.waitForIdle()
        assertFalse(seenActive)
        assertFalse(polling)
    }

    @Test
    fun failedQualityWriteKeepsSelectionAndCanRetry() = kotlinx.coroutines.runBlocking {
        val writes = QualityWrites()
        var mp3 = false
        writes.save("cast", { Result.failure(Exception("failed")) }) { mp3 = true }
        assertFalse(mp3)
        assertEquals("failed", writes.error)
        writes.save("cast", { Result.success(JSONObject()) }) { mp3 = true }
        assertTrue(mp3)
        assertNull(writes.error)
    }

    @Test
    fun olderSettingsWriteCannotOverwriteNewerChoice() {
        val gate = LatestWriteGate()
        val first = gate.begin()
        val second = gate.begin()
        assertFalse("旧请求的失败不该回滚新值", gate.isCurrent(first))
        assertTrue(gate.isCurrent(second))
        val third = gate.begin()
        assertFalse(gate.isCurrent(second))
        assertTrue(gate.isCurrent(third))
    }

    @Test
    fun settingWritesGoOneAtATimeAndOnlySendTheNewest() = kotlinx.coroutines.runBlocking {
        val writes = SettingWrites<Int>()
        writes.confirm(0)
        val sent = mutableListOf<Int>()
        val firstAnswer = kotlinx.coroutines.CompletableDeferred<Result<Unit>>()
        writes.offer(1)
        val round = async(kotlinx.coroutines.Dispatchers.Unconfined) {
            writes.drain { sent += it; if (it == 1) firstAnswer.await() else Result.success(Unit) }
        }
        writes.offer(2)
        assertNull("已有一轮在发，不能并行再发", writes.drain { Result.failure<Unit>(IllegalStateException("不该发送")) })
        writes.offer(3)
        assertEquals("前一份没回来时不发下一份", listOf(1), sent)
        firstAnswer.complete(Result.failure(Exception("旧的失败")))
        val done = round.await()!!
        assertEquals("中间值合并掉", listOf(1, 3), sent)
        assertNull("旧请求失败不算数", done.error)
        assertEquals(3, writes.confirmed)
    }

    @Test
    fun settingWriteFailureFallsBackToLastConfirmedValue() = kotlinx.coroutines.runBlocking {
        val writes = SettingWrites<Int>()
        writes.confirm(0)
        writes.offer(1)
        val done = writes.drain {
            if (it == 1) {
                writes.offer(2)
                Result.success(Unit)
            } else Result.failure<Unit>(Exception("没存上"))
        }!!
        assertEquals("没存上", done.error?.message)
        assertEquals("前一项已经存上，只退回到它", 1, done.confirmed)
    }

    @Test
    fun lateSettingReadCannotOverwriteAWrite() = kotlinx.coroutines.runBlocking {
        val writes = SettingWrites<Int>()
        writes.confirm(0)
        writes.load({ writes.offer(1); Result.success(9) }) { error("读取开始后有过写入，不该套用") }
        writes.drain {
            writes.load({ Result.success(9) }) { error("写到一半开始的读取可能是旧值，不该套用") }
            Result.success(Unit)
        }
        assertEquals(1, writes.confirmed)
        writes.load({ Result.success(7) }) { it }
        assertEquals("写完再读可以套用", 7, writes.confirmed)
    }

    @Test
    fun settingsCannotBeSubmittedBeforeTheFirstRead() = kotlinx.coroutines.runBlocking {
        val writes = SettingWrites<Int>()
        assertFalse(writes.offer(1))
        assertNull("没读到时什么都不发", writes.drain { Result.failure<Unit>(IllegalStateException("不该发送")) })

        writes.load({ Result.failure<Int>(Exception("连不上")) }) { it }
        assertEquals("连不上", writes.readError)
        assertFalse(writes.offer(1))

        writes.load({ Result.success(5) }) { it }
        assertNull(writes.readError)
        assertTrue(writes.offer(6))
        assertNull(writes.drain { Result.success(Unit) }!!.error)

        writes.load({ Result.failure<Int>(Exception("又断了")) }) { it }
        assertNull("读到过以后，再读失败不收回控件", writes.readError)
        assertEquals(6, writes.confirmed)
    }

    @Test
    fun unreadSettingOffersRetryOnlyAfterFailure() {
        var error by mutableStateOf<String?>(null)
        var retries = 0
        rule.setContent { TrackFerryTheme(ThemePreset.Mist) { SettingUnread(error) { retries++ } } }
        assertEquals(0, rule.onAllNodesWithText("重试").fetchSemanticsNodes().size)
        rule.runOnIdle { error = "连不上" }
        rule.onNodeWithText("连不上").assertExists()
        rule.onNodeWithText("重试").performClick()
        rule.runOnIdle { assertEquals(1, retries) }
    }

    @Test
    fun cancelledSettingWriteCanStartAgain() = kotlinx.coroutines.runBlocking {
        val writes = SettingWrites<Int>()
        writes.confirm(0)
        writes.offer(1)
        val job = launch(kotlinx.coroutines.Dispatchers.Unconfined) { writes.drain { kotlinx.coroutines.awaitCancellation(); Result.success(Unit) } }
        job.cancel()
        job.join()
        writes.offer(2)
        assertNull(writes.drain { Result.success(Unit) }!!.error)
        assertEquals(2, writes.confirmed)
    }

    @Test
    fun openCardTargetsGroupTabAndExpandedCard() {
        val quality = settingsOpenTarget("quality")
        assertEquals("play", quality.group)
        assertEquals(listOf("quality"), quality.expandIds)
        assertEquals("quality_card", quality.listItemKey)

        val storage = settingsOpenTarget("storage")
        assertEquals("device", storage.group)
        assertEquals("ops_storage", storage.deckTabKey)
        assertEquals("storage", storage.deckTab)
        assertTrue("storage" in storage.expandIds && "deck_ops_storage" in storage.expandIds)

        val servers = settingsOpenTarget("servers")
        assertEquals("find", servers.group)
        assertEquals("find_sources", servers.deckTabKey)
        assertEquals("servers", servers.deckTab)
        assertTrue("servers" in servers.expandIds && "deck_find_sources" in servers.expandIds)

        val folders = settingsOpenTarget("folders_view")
        assertEquals("library", folders.group)
        assertEquals("library_folders", folders.listItemKey)
    }

    @Test
    fun speakersToastStaysLongerForErrors() {
        assertEquals(12_000L, speakersToastDurationMs("bad"))
        assertEquals(3_500L, speakersToastDurationMs("ok"))
    }

    @Test
    fun speakerDialogShowsRealWatchState() {
        val base = speaker("a", "takeover", true)
        assertEquals("正在听", speakerWatchLine(base))
        assertEquals("", speakerWatchLine(base.copy(mode = "off")))
        assertEquals("已暂停", speakerWatchLine(base.copy(watchState = "paused")))
        assertEquals("读取失败：超时", speakerWatchLine(base.copy(watchState = "error", error = "超时")))
        assertEquals(
            "正在连接，启动后听到 3 次点歌",
            speakerWatchLine(base.copy(watchState = "starting", recordedCount = 3)),
        )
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
