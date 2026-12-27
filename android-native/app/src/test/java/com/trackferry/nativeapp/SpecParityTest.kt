package com.trackferry.nativeapp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.trackferry.nativeapp.data.SandboxRepository
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalGlassBlurEnabled
import com.trackferry.nativeapp.design.SpecFont
import com.trackferry.nativeapp.design.SpecLineHeight
import com.trackferry.nativeapp.design.SpecPadLeft
import com.trackferry.nativeapp.design.SpecPadRight
import com.trackferry.nativeapp.design.SpecRadius
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.PerformanceTier
import com.trackferry.nativeapp.model.PlaybackSnapshot
import com.trackferry.nativeapp.model.LyricLine
import com.trackferry.nativeapp.model.SandboxSimulationState
import com.trackferry.nativeapp.ui.FloatingLiquidDock
import com.trackferry.nativeapp.ui.FamilyDialog
import com.trackferry.nativeapp.ui.HomeScreen
import com.trackferry.nativeapp.ui.LibraryScreen
import com.trackferry.nativeapp.ui.MoreHomeContent
import com.trackferry.nativeapp.ui.LocalListening
import com.trackferry.nativeapp.ui.LocalFoldersEntry
import com.trackferry.nativeapp.ui.SheetRoute
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import com.trackferry.nativeapp.ui.RootTab
import com.trackferry.nativeapp.ui.SearchScreen
import com.trackferry.nativeapp.ui.UpdateDialog
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.abs

/**
 * 机器布局比对测试：严格读取仓库根目录 `design/parity/spec.json`（412×915 视口实测基准），
 * 在 JVM Robolectric 环境下逐元素断言位置、宽高、圆角、字号、字重、行高与内边距。
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xhdpi", sdk = [35])
class SpecParityTest {
    @get:Rule
    val rule = createComposeRule()

    private val spec: JSONObject by lazy {
        val candidates = listOf(
            File("../../design/parity/spec.json"),
            File("../design/parity/spec.json"),
            File("design/parity/spec.json"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("找不到 design/parity/spec.json（cwd=${File(".").absolutePath}）")
        JSONObject(file.readText())
    }

    // 与 design/parity/parity.mjs 的 TOL 一致
    private val tol = mapOf(
        "x" to 1f,
        "y" to 1f,
        "w" to 1f,
        "h" to 1f,
        "radius" to 0.5f,
        "fontSize" to 0.5f,
        "fontWeight" to 20f,
        "lineHeight" to 1f,
        "padLeft" to 1f,
        "padRight" to 1f,
    )

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun libraryBatchBarFitsPhoneAndSelectsPage() {
        val selection = com.trackferry.nativeapp.ui.TrackSelection()
        val song = SandboxRepository().library.value.tracks.first()
        selection.enter((1..2001).map { song.copy(id = it.toString(), sourceKey = "library") }, paged = true)
        val layout = DesignTokens.Layout
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                Box(Modifier.width(360.dp).padding(horizontal = layout.dockHorizontalMarginDp)) {
                    if (selection.active) com.trackferry.nativeapp.ui.BatchActionBar(selection)
                }
            }
        }
        val bar = rule.onNodeWithTag("library.batch").assertIsDisplayed()
        bar.assertHeightIsEqualTo(layout.nowBarHeightDp).assertWidthIsEqualTo(360.dp - layout.dockHorizontalMarginDp * 2)
        val attributes = bar.fetchSemanticsNode().config
        assertTrue(attributes.getOrNull(SpecRadius) == layout.nowBarRadiusDp.value)
        assertTrue(attributes.getOrNull(SpecPadLeft) == layout.space3xlDp.value)
        assertTrue(attributes.getOrNull(SpecPadRight) == layout.spaceSmDp.value)
        assertTrue(attributes.getOrNull(SpecFont) == (14f to 520))
        rule.onNodeWithText("加入歌单").assertIsNotEnabled()
        rule.onNodeWithText("全选本页").assertHeightIsEqualTo(layout.chipHeightDp).performClick()
        rule.onNodeWithText("已选 2000 首").assertIsDisplayed()
        rule.onNodeWithText("加入歌单").assertIsEnabled().assertIsDisplayed()
        for (label in listOf("已选 2000 首", "取消全选", "取消", "加入歌单")) {
            val results = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(label, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val result = results.single()
            assertTrue("$label / $result / 文字宽高 ${result.multiParagraph.width} × ${result.multiParagraph.height}",
                result.lineCount == 1 && !result.hasVisualOverflow && result.getLineEnd(0) == label.length)
        }
        rule.onNodeWithText("取消全选").performClick()
        rule.onNodeWithText("已选 0 首").assertIsDisplayed()
        rule.onNodeWithText("取消").performClick()
        bar.assertDoesNotExist()
    }

    @Test
    fun missingEntryOffersSearchAndRemovalWithoutPlayback() {
        val song = SandboxRepository().library.value.tracks.first().copy(sourceKey = "missing", streamUrl = null)
        var removed = false
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                com.trackferry.nativeapp.ui.TrackMenuSheetContent(
                    song, targets = emptyList(), playback = PlaybackSnapshot(), entryMenu = true,
                    onDismiss = {}, onSelectTarget = {}, onPlayNow = {}, onPlayNext = {}, onAddToTail = {},
                    onAddToPlaylist = {}, onToggleFavorite = {}, onViewAlbum = {}, onViewArtist = {}, onSearchTrack = {},
                    fromPlaylistName = "甲", onRemoveFromPlaylist = { removed = true },
                )
            }
        }
        for (action in listOf("从这首开始", "下一首放", "放到队尾", "加入歌单", "看歌手", "看专辑")) {
            rule.onNodeWithText(action).assertDoesNotExist()
        }
        rule.onNodeWithText("去搜一下").assertIsDisplayed()
        rule.onNodeWithText("从这个歌单移除").performClick()
        rule.runOnIdle { assertTrue(removed) }
    }

    @Test
    fun renameKeepsErrorInSheetAndBlocksDuplicateSubmission() = checkPlaylistFailure(com.trackferry.nativeapp.ui.PlaylistEdit.Rename)

    @Test
    fun deleteKeepsErrorInSheetAndBlocksDuplicateSubmission() = checkPlaylistFailure(com.trackferry.nativeapp.ui.PlaylistEdit.Delete)

    private fun checkPlaylistFailure(mode: com.trackferry.nativeapp.ui.PlaylistEdit) {
        val playlist = SandboxRepository().library.value.playlists.first()
        val reply = kotlinx.coroutines.CompletableDeferred<Unit>()
        var submissions = 0
        var closed = false
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                com.trackferry.nativeapp.ui.PlaylistEditDialog(mode, playlist, emptySet(), onClose = { closed = true }) { _, _ ->
                    submissions++
                    reply.await()
                    error("模拟服务器拒绝")
                }
            }
        }
        rule.onNodeWithText(mode.confirm).performClick()
        rule.onNodeWithText("正在处理").assertIsNotEnabled()
        rule.onNodeWithText("取消").assertIsNotEnabled()
        rule.runOnIdle { reply.complete(Unit) }
        rule.onNodeWithText("模拟服务器拒绝").assertIsDisplayed()
        rule.onNodeWithText(mode.confirm).assertIsEnabled()
        rule.runOnIdle { assertTrue(!closed && submissions == 1) }
    }

    @Test
    fun playlistNameKeepsItsValueAcrossDestinationLimits() {
        val sources = listOf(com.trackferry.nativeapp.model.PlaylistSource.Local,
            com.trackferry.nativeapp.model.PlaylistSource("feiniu", "乙", true),
            com.trackferry.nativeapp.model.PlaylistSource("other", "丙", false))
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                com.trackferry.nativeapp.ui.NewPlaylistForm(sources, isOpen = { true }, onCancel = {}, onCreated = {})
            }
        }
        rule.onNodeWithText("丙").assertDoesNotExist()
        rule.onNodeWithTag("lists.name").performTextInput("歌".repeat(40))
        rule.onNodeWithText("创建歌单").assertIsEnabled()
        rule.onNodeWithText("乙").performClick()
        rule.onNodeWithText("创建歌单").assertIsNotEnabled()
        rule.onNodeWithText(sources.first().name).performClick()
        rule.onNodeWithText("创建歌单").assertIsEnabled()
    }

    @Test
    fun listWriteResultsShowOnlyFailedRetryTargets() {
        val report = com.trackferry.nativeapp.network.WriteResults(listOf(
            com.trackferry.nativeapp.network.WriteTarget("a", "甲", "queued"),
            com.trackferry.nativeapp.network.WriteTarget("b", "乙", "failed", "未连接"),
            com.trackferry.nativeapp.network.WriteTarget("c", "丙", "skipped"),
        ))
        var retried = emptyList<String>()
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                Box(Modifier.width(360.dp)) {
                    com.trackferry.nativeapp.ui.WriteResultsPanel(report, false, null) { retried = it }
                }
            }
        }
        report.targets.forEach { rule.onNodeWithText(it.name).assertIsDisplayed() }
        rule.onNodeWithText(report.targets[1].detail).assertIsDisplayed()
        rule.onNodeWithText("重试失败的位置").performClick()
        rule.runOnIdle { assertTrue(retried == listOf("b")) }
    }

    @Test
    fun familyPanelUsesSharedSpacingAndRadius() {
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                FamilyDialog({}) { androidx.compose.material3.Text("家庭成员") }
            }
        }
        val panel = rule.onNodeWithTag("family.manager", useUnmergedTree = true).assertIsDisplayed()
        val attributes = panel.fetchSemanticsNode().config
        assertTrue(attributes.getOrNull(SpecRadius) == DesignTokens.Layout.nowBarRadiusDp.value)
        assertTrue(attributes.getOrNull(SpecPadLeft) == DesignTokens.Layout.gutterDp.value)
        assertTrue(attributes.getOrNull(SpecPadRight) == DesignTokens.Layout.gutterDp.value)
    }

    @Test
    fun updateDialogUsesTheSharedPanelRadius() {
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                UpdateDialog("更新这台设备", {}) {}
            }
        }
        val panel = rule.onNodeWithTag("appUpdate.dialog", useUnmergedTree = true)
        panel.assertIsDisplayed()
        val radius = panel.fetchSemanticsNode().config.getOrNull(SpecRadius)
        assertTrue("更新面板应沿用弹窗圆角", radius == DesignTokens.Layout.nowBarRadiusDp.value)
    }

    @Test
    fun homePageMatchesSpec() = renderHome(false)

    @Test
    fun modeRowAndRecentSongsAreCompactAndActionable() {
        val track = SandboxRepository().library.value.tracks.first()
        var opened = false
        var played = false
        var library = false
        val entries = androidx.compose.runtime.mutableStateOf(listOf(com.trackferry.nativeapp.player.HeardTrack(track, 1L)))
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Mist) {
                androidx.compose.foundation.layout.Column {
                    com.trackferry.nativeapp.ui.ModeRow(false) { opened = true }
                    com.trackferry.nativeapp.ui.RecentSongs(entries.value, track.id, false,
                        library = { library = true }, clear = { entries.value = emptyList() }) { played = it == track }
                }
            }
        }
        val row = rule.onNodeWithTag("listen.mode.row", useUnmergedTree = true)
        assertTrue(row.fetchSemanticsNode().boundsInRoot.height <= with(rule.density) { DesignTokens.Layout.nowBarHeightDp.toPx() + 1 })
        row.performClick()
        rule.onNodeWithText(track.title).performClick()
        rule.onNodeWithText("清空记录").performClick()
        rule.onNodeWithText("确认清空").performClick()
        rule.onNodeWithText("去曲库选歌").performClick()
        rule.runOnIdle { assertTrue(opened && played && library) }
        assertTrue(com.trackferry.nativeapp.ui.platformDrawableRes("library") == R.drawable.fish_mark)
    }

    @Test
    fun listeningAboutIncludesDownloadsAndCredits() {
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                com.trackferry.nativeapp.ui.ListeningAbout {}
            }
        }
        rule.onNodeWithTag("listen.about", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("下载客户端").performClick()
        rule.onNodeWithText("安卓手机").assertExists()
        rule.onNodeWithText("madrays ↗").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun updateReminderStaysClearOfTheBrandAndTheSong() {
        var opened = false
        var dismissed = false
        val track = SandboxRepository().library.value.tracks.first()
        rule.setContent {
            HomeFixture(false, PlaybackSnapshot(queue = listOf(track)), emptyList()) {
                com.trackferry.nativeapp.ui.UpdatePill("服务端可升到 1.100.10", androidx.compose.ui.graphics.Color.Green,
                    onOpen = { opened = true }, onDismiss = { dismissed = true })
            }
        }
        fun bounds(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val pill = bounds("home.updateReminder")
        assertTrue("压住品牌字 $pill", pill.left >= bounds("topbar.wordmark").right)
        assertTrue("伸出顶栏 $pill", pill.top >= bounds("topbar.fish").top && pill.bottom <= bounds("topbar.fish").bottom)
        assertTrue("伸出屏幕 $pill", pill.right <= rule.onRoot().fetchSemanticsNode().boundsInRoot.right)
        rule.onNodeWithText("服务端可升到 1.100.10").performClick()
        rule.onNode(androidx.compose.ui.test.SemanticsMatcher("收起") {
            it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label == "收起更新提醒"
        }).performClick()
        rule.runOnIdle { assertTrue(opened && dismissed) }
    }


    @Test
    fun activeLyricCentersAndControlsClearNavigation() {
        val lines = List(15) { index -> LyricLine(index * 3000L, (index + 1) * 3000L, "示例歌词 $index", "译文") }
        val current = androidx.compose.runtime.mutableIntStateOf(0)
        val track = SandboxRepository().library.value.tracks.first()
        rule.setContent {
            val playback = PlaybackSnapshot(queue = listOf(track), pendingSeekTargetMs = current.intValue * 3000L + 500)
            HomeFixture(false, playback, lines)
        }
        fun bounds(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        for (index in listOf(0, 7, 14)) {
            rule.runOnIdle { current.intValue = index }
            rule.mainClock.advanceTimeBy(900)
            rule.onNodeWithText("示例歌词 $index").assertIsDisplayed()
            assertTrue("第 $index 行未居中", abs(bounds("home.lyrics.active").center.y - bounds("home.lyrics").center.y) <= 2f)
        }
        val clearance = with(rule.density) { (DesignTokens.Layout.dockBottomMarginDp + DesignTokens.Layout.dockHeightDp).toPx() }
        assertTrue(bounds("home.outputChip").bottom <= rule.onRoot().fetchSemanticsNode().boundsInRoot.bottom - clearance)
    }


    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun homePillOn360() = checkHomePill(mvMin = 68, acquireMin = 72)

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun homePillOn320() = checkHomePill(mvMin = 28, acquireMin = 32)

    private fun checkHomePill(mvMin: Int, acquireMin: Int) {
        val quality = "FLAC 24bit 96kHz"
        val local = SandboxRepository().library.value.tracks.first().copy(
            id = "42", sourceKey = "library", qualityLabel = quality, isOfflineCached = false,
        )
        val online = local.copy(id = "kugou:1", sourceKey = "kugou")
        val song = androidx.compose.runtime.mutableStateOf(local)
        val mv = com.trackferry.nativeapp.ui.MvEntry(setOf(42L)) { _, _ -> }
        rule.setContent {
            CompositionLocalProvider(com.trackferry.nativeapp.ui.LocalMv provides mv) {
                HomeFixture(false, PlaybackSnapshot(queue = listOf(song.value)), emptyList())
            }
        }
        // 无歌词时多一个查找键，仍要给来源和音质留下原来的宽度。
        rule.onNodeWithContentDescription("MV", substring = true).assertIsDisplayed()
        val pill = rule.onNodeWithText(quality)
        pill.assertWidthIsAtLeast(mvMin.dp)
        song.value = online
        pill.assertWidthIsAtLeast(acquireMin.dp)
        rule.onNodeWithContentDescription("转存", substring = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHasClickAction()
    }

    private fun renderHome(listen: Boolean) {
        // 基准截图里网页顶上有一条“还没有关联小米账号”，这里也摆上
        val notices = com.trackferry.nativeapp.ui.homeNotices(com.trackferry.nativeapp.ui.VoiceStatus(paused = "unlinked"), hidden = false)
        check("home") {
            HomeFixture(listen, PlaybackSnapshot(), emptyList(), notices = { com.trackferry.nativeapp.ui.HomeNotices(notices, {}, {}) })
        }
    }

    @Composable
    private fun HomeFixture(listen: Boolean, playback: PlaybackSnapshot, lyrics: List<LyricLine>, notices: @Composable () -> Unit = {}, topBarEnd: @Composable () -> Unit = {}) {
        val output = OutputTarget(
            id = "local",
            name = "本机",
            kind = OutputKind.Local,
            subtitle = "",
            isOnline = true,
        )
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(
                    LocalGlassBlurEnabled provides false,
                    LocalListening provides listen,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        HomeScreen(
                            playback = playback,
                            lyrics = lyrics,
                            comments = emptyList(),
                            spectrum = FloatArray(32),
                            activeOutput = output,
                            simulation = SandboxSimulationState(),
                            performanceTier = PerformanceTier.High,
                            onToggleFavorite = {},
                            onOpenAddToPlaylist = {},
                            onOpenQualitySheet = {},
                            onAdjustLyricOffset = {},
                            onResetLyricOffset = {},
                            onOpenQueueSheet = {},
                            onOpenEqSheet = {},
                            onOpenOutputSheet = {},
                            onOpenCommentsSheet = {},
                            onToggleCommentBubbles = {},
                            onOpenHistorySheet = {},
                            onCyclePlayMode = {},
                            onPrev = {},
                            onTogglePlayPause = {},
                            onNext = {},
                            onBeginScrub = {},
                            onUpdateScrub = {},
                            onCommitScrub = {},
                            onSeekToLyric = {},
                            notices = notices,
                            topBarEnd = topBarEnd,
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(
                                    start = DesignTokens.Layout.dockHorizontalMarginDp,
                                    end = DesignTokens.Layout.dockHorizontalMarginDp,
                                    bottom = DesignTokens.Layout.dockBottomMarginDp,
                                ),
                        ) {
                            FloatingLiquidDock(
                                activeTab = RootTab.Home,
                                onHoverHaptic = {},
                                onSelectTab = {},
                            )
                        }
                    }
                }
            }
    }

    @Test
    fun listeningMoreOpensPlayerSettingsFromPlaySettings() {
        var chosen: SheetRoute? = null
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(LocalGlassBlurEnabled provides false, LocalListening provides true) {
                    MoreHomeContent(ThemePreset.Night, onOpenThemeSheet = {}, onOpenSubPage = { error("家庭路由") },
                        onListen = { chosen = it })
                }
            }
        }
        rule.onNodeWithText("音箱").assertDoesNotExist()
        rule.onNodeWithText("播放设置").performClick()
        rule.runOnIdle { assertTrue(chosen == SheetRoute.PlayerSettings) }
    }

    @Test
    fun morePageMatchesSpec() {
        // more.row 在 targets.json 中 selector 命中了 button.theme-pill，与 more.themePill 重合，此处跳过该重复项
        check("more", skipIds = setOf("more.row")) {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(
                    LocalGlassBlurEnabled provides false,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        MoreHomeContent(
                            themePreset = ThemePreset.Night,
                            onOpenThemeSheet = {},
                            onOpenSubPage = {},
                        )
                    }
                }
            }
        }
    }

    @Test
    fun searchPageMatchesSpec() = renderSearch(false)

    private fun renderSearch(listen: Boolean) {
        val repo = SandboxRepository()
        val library = repo.library.value
        val output = OutputTarget(
            id = "local",
            name = "本机",
            kind = OutputKind.Local,
            subtitle = "",
            isOnline = true,
        )
        check("search") {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(
                    LocalGlassBlurEnabled provides false,
                    LocalListening provides listen,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        SearchScreen(
                            library = library,
                            currentTrackId = null,
                            activeOutput = output,
                            onlineSearchProvider = { emptyList() },
                            onOpenOutputSheet = {},
                            onPlayTrack = {},
                            onEnqueueNext = {},
                        )
                    }
                }
            }
        }
    }

    @Test
    fun libraryPageMatchesSpec() = renderLibrary(false)

    private fun renderLibrary(listen: Boolean) {
        val repo = SandboxRepository()
        val raw = repo.library.value
        val library = raw.copy(
            tracks = raw.tracks.map { it.copy(isFavorite = false) },
        )
        val output = OutputTarget(
            id = "local",
            name = "本机",
            kind = OutputKind.Local,
            subtitle = "",
            isOnline = true,
        )
        check("library") {
            TrackFerryTheme(preset = ThemePreset.Night) {
                CompositionLocalProvider(
                    LocalGlassBlurEnabled provides false,
                    LocalListening provides listen,
                    LocalFoldersEntry provides true, // 网页演示曲库有文件夹，入口在搜索框下
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        LibraryScreen(
                            library = library,
                            currentTrackId = null,
                            activeOutput = output,
                            onOpenOutputSheet = {},
                            onOpenSearch = {},
                            onPlayTrack = {},
                            onPlayQueue = { _, _ -> },
                            onToggleFavorite = {},
                            onToggleDownload = {},
                        )
                    }
                }
            }
        }
    }

    private fun check(
        page: String,
        skipIds: Set<String> = emptySet(),
        content: @Composable () -> Unit,
    ) {
        rule.setContent { content() }
        val wrong = mutableListOf<String>()
        val els = spec.getJSONObject("elements")
        assertTrue(els.keys().asSequence().any { els.getJSONObject(it).getString("page") == page })
        val keys = els.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            if (id in skipIds) continue
            val want = els.getJSONObject(id)
            if (want.getString("page") != page) continue
            val node = runCatching {
                rule.onNodeWithTag(id, useUnmergedTree = true).fetchSemanticsNode()
            }.getOrElse {
                wrong += "$id：原生端没有这个 testTag"
                continue
            }
            val bounds = with(rule.density) {
                val r = node.boundsInRoot
                mapOf(
                    "x" to r.left.toDp().value,
                    "y" to r.top.toDp().value,
                    "w" to r.width.toDp().value,
                    "h" to r.height.toDp().value,
                )
            }
            val got = bounds + listOfNotNull(
                node.config.getOrNull(SpecRadius)?.let { "radius" to it },
                node.config.getOrNull(SpecFont)?.let { "fontSize" to it.first },
                node.config.getOrNull(SpecFont)?.let { "fontWeight" to it.second.toFloat() },
                node.config.getOrNull(SpecLineHeight)?.let { "lineHeight" to it },
                node.config.getOrNull(SpecPadLeft)?.let { "padLeft" to it },
                node.config.getOrNull(SpecPadRight)?.let { "padRight" to it },
            )
            val attrKeys = want.keys()
            while (attrKeys.hasNext()) {
                val k = attrKeys.next()
                if (k == "page" || want.isNull(k)) continue
                val v = got[k]
                if (v == null) {
                    wrong += "$id.$k：原生端没带出这个值"
                    continue
                }
                val w = want.getDouble(k).toFloat()
                val allow = tol[k] ?: 0f
                if (abs(v - w) > allow) {
                    wrong += "$id.$k：网页 $w，原生 $v（差 ${"%.1f".format(v - w)}，容差 ±$allow）"
                }
            }
        }
        assertTrue(
            "[$page] 和网页 spec.json 对不上（${wrong.size} 处）：\n" + wrong.joinToString("\n"),
            wrong.isEmpty(),
        )
    }
}
