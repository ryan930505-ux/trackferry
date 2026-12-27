package com.trackferry.nativeapp.ui

import android.animation.ValueAnimator
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.trackferry.nativeapp.data.SandboxRepository
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.GlassBottomSheet
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.PlaybackSnapshot
import com.trackferry.nativeapp.network.FolderNodePayload
import com.trackferry.nativeapp.network.FolderTreePayload
import com.trackferry.nativeapp.stage.Aurora
import com.trackferry.nativeapp.stage.AuroraMood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi", sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneLayoutFixesTest {
    @get:Rule val rule = createComposeRule()

    @Test fun quickTapInAListIsVisibleButScrollCancellationIsNotATap() {
        rule.mainClock.autoAdvance = false
        lateinit var view: android.view.View
        var calls = 0
        rule.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            TrackFerryTheme(ThemePreset.Night) {
                LazyColumn(Modifier.fillMaxSize()) {
                    item {
                        Box(Modifier.testTag("button").clickable { calls++ }
                            .size(DesignTokens.Layout.trackCoverSizeDp).background(Color.White))
                    }
                }
            }
        }
        fun frame(): android.graphics.Bitmap {
            val side = with(rule.density) { DesignTokens.Layout.trackCoverSizeDp.roundToPx() }
            val b = android.graphics.Bitmap.createBitmap(side, side, android.graphics.Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { view.draw(android.graphics.Canvas(b)) }
            return b
        }
        val button = rule.onNodeWithTag("button")
        rule.mainClock.advanceTimeBy(100)
        val initial = frame()
        button.performTouchInput { click() }
        rule.mainClock.advanceTimeBy(64)
        assertEquals(1, calls)
        assertTrue("轻点没有按下反馈", !initial.sameAs(frame()))
        rule.mainClock.advanceTimeBy(800)
        assertTrue("松手后没有恢复", initial.sameAs(frame()))
        button.performTouchInput { down(center); cancel() }
        rule.mainClock.advanceTimeBy(64)
        assertTrue("手势取消不应触发轻点反馈", initial.sameAs(frame()))
        assertEquals(1, calls)
    }

    @Test fun searchLongWordWrapsAndClearRemainsReachable() {
        val query = "LongWord".repeat(12)
        val output = OutputTarget("local", "本机", "", OutputKind.Local)
        val library = SandboxRepository().library.value
        rule.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                SearchScreen(library, null, output, { emptyList() }, {}, {}, {})
            }
        }
        val field = rule.onNode(hasSetTextAction())
        field.performTextInput(query)
        val result = hasText(query, substring = true) and !hasSetTextAction()
        rule.waitUntil { rule.onAllNodes(result).fetchSemanticsNodes().isNotEmpty() }
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNode(result).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue(layouts.single().lineCount > 1 && !layouts.single().hasVisualOverflow)
        rule.onNodeWithContentDescription("清空搜索").assertWidthIsAtLeast(44.dp).performTouchInput { click() }
        field.assertTextEquals("")
    }

    @Test fun miniBarKeepsActionsReachableBesideLongText() {
        val track = SandboxRepository().library.value.tracks.first().copy(title = "海边的信".repeat(16), coverUrl = null)
        val output = OutputTarget("local", "客厅的播放设备".repeat(8), "", OutputKind.Local)
        val state = mutableStateOf(PlaybackSnapshot(queue = listOf(track)))
        val listening = mutableStateOf(false)
        val calls = mutableListOf<String>()
        rule.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                CompositionLocalProvider(LocalListening provides listening.value) {
                    MiniNowBar(state.value, output, onExpandToHome = { calls.add("home") }, canSwitch = true,
                        onOpenOutput = { calls.add("output") }, onPrev = { calls.add("prev") },
                        onTogglePlayPause = { calls.add("toggle") }, onNext = { calls.add("next") })
                }
            }
        }
        for (value in listOf(track.title, output.name)) {
            val laid = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(value, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
            assertTrue(laid.single().isLineEllipsized(0))
        }
        rule.onNodeWithContentDescription("下一首").assertIsNotEnabled()
        rule.onNodeWithContentDescription("切换输出").performClick()
        rule.onNodeWithContentDescription("播放").performTouchInput { click() }
        rule.runOnIdle {
            state.value = state.value.copy(isPlaying = true, queue = listOf(track, track.copy(id = "other")))
            listening.value = true
        }
        rule.onNodeWithContentDescription("播放列表").performClick()
        rule.onNodeWithContentDescription("暂停").performClick()
        rule.onNodeWithContentDescription("下一首").assertIsEnabled().performTouchInput { click() }
        rule.runOnIdle { assertEquals(listOf("output", "toggle", "output", "toggle", "next"), calls) }
    }

    @Test fun foldedMiniBarKeepsBothLinesAtLargeFontScale() {
        val track = SandboxRepository().library.value.tracks.first().copy(title = "海边", coverUrl = null)
        val output = OutputTarget("local", "本机", "", OutputKind.Local)
        rule.setContent {
            TrackFerryTheme(ThemePreset.Paper) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    MiniNowBar(PlaybackSnapshot(queue = listOf(track)), output, {}, true, {}, {}, {}, {},
                        folded = true, foldProgress = 1f)
                }
            }
        }
        for (value in listOf(track.title, output.name)) {
            val laid = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(value, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
            assertTrue("$value 图文高度 ${laid.single().multiParagraph.height}，可用 ${laid.single().size.height}", !laid.single().didOverflowHeight)
        }
    }

    @Test fun touchAboveTheHeartAndMenuDoesNotPlayTheRow() {
        val track = SandboxRepository().library.value.tracks.first().copy(id = "1", isFavorite = false, coverUrl = null)
        val songs = AllSongsState().apply { items = listOf(track); loading = false }
        val calls = mutableListOf<String>()
        rule.setContent {
            TrackFerryTheme(ThemePreset.Night) {
                val selection = rememberSongsSelection(songs)
                LazyColumn {
                    allSongsRows(songs, selection, DesignTokens.Layout.gutterDp, null,
                        { _, _ -> calls.add("play") }, { calls.add("heart") }, { calls.add("more") }, {})
                }
            }
        }
        for (label in listOf("收藏" + track.title, "${track.title}，更多操作")) {
            rule.onNodeWithContentDescription(label).assertWidthIsAtLeast(44.dp).performTouchInput {
                // 图形上方、系统 48dp 触区以内。
                click(center - Offset(0f, DesignTokens.Layout.chipHeightDp.toPx() / 2))
            }
        }
        rule.runOnIdle { assertEquals(listOf("heart", "more"), calls) }
    }

    @Test fun largeTextFitsBothPlayActionsOnNarrowScreens() {
        val track = SandboxRepository().library.value.tracks.first()
        val credit = "Artist".repeat(25)
        rule.setContent {
            TrackFerryTheme(ThemePreset.Paper) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    Box(Modifier.width(320.dp)) {
                        GlassBottomSheet(visible = true, title = track.title, subtitle = credit,
                            subtitleMaxLines = 2, onDismiss = {}) {
                            TrackMenuSheetContent(track, emptyList(), PlaybackSnapshot(), onDismiss = {},
                                onSelectTarget = {}, onPlayNow = {}, onPlayNext = {}, onAddToTail = {},
                                onAddToPlaylist = {}, onViewAlbum = {}, onViewArtist = {})
                        }
                    }
                }
            }
        }
        val lines = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(credit, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(lines) }
        assertEquals(2, lines.single().lineCount)
        for (label in listOf("从这首开始", "下一首放")) {
            val text = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(label, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(text) }
            assertTrue(label, !text.single().hasVisualOverflow)
        }
    }

    @Test
    @Config(qualifiers = "w740dp-h360dp-land-xhdpi")
    fun landscapeQueueReachesLastSongAndMovesIt() {
        val base = SandboxRepository().library.value.tracks.first()
        val songs = List(20) { base.copy(id = "id$it", title = "歌$it", coverUrl = null) }
        var moved: Pair<Int, Int>? = null
        rule.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                GlassBottomSheet(visible = true, title = "列表", onDismiss = {}) {
                    QueueSheetContent(null, PlaybackSnapshot(queue = songs, currentIndex = 0),
                        onDismiss = {}, onSelectIndex = {}, onMoveItem = { from, to -> moved = from to to },
                        onRemoveItem = {}, onKeepCurrentOnly = {}, onStopPlayback = {})
                }
            }
        }
        rule.onNodeWithText("调整顺序").performClick()
        val up = "上移" + songs.last().title
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription(up))
        rule.onNodeWithContentDescription(up).assertIsDisplayed().performTouchInput { click() }
        rule.runOnIdle { assertEquals(songs.lastIndex to songs.lastIndex - 1, moved) }
    }

    @Test fun waitingForQueueEditKeepsTheSongColumnInPlace() {
        val track = SandboxRepository().library.value.tracks.first()
        val title = "长长的歌名".repeat(15)
        val waiting = mutableStateOf(false)
        rule.setContent {
            TrackFerryTheme(ThemePreset.Obsidian) {
                QueueSongRow(track.artwork, null, title, track.artist, busy = waiting.value,
                    enabled = !waiting.value, onRemove = {})
            }
        }
        fun titleBounds() = rule.onNodeWithText(title, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val before = titleBounds()
        rule.runOnIdle { waiting.value = true }
        rule.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertIsDisplayed()
        assertEquals(before, titleBounds())
    }

    @Test @Config(sdk = [28])
    fun staticAnnouncementStillIndicatesLiveVolumeAndCancel() {
        // 旧系统走位图绘制，可以直接比帧，不依赖图形芯片的着色器。
        val scale = ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType)
        val before = ValueAnimator.getDurationScale()
        rule.mainClock.autoAdvance = false
        val mood = mutableStateOf(AuroraMood.Idle)
        var level = 0.1f
        lateinit var view: android.view.View
        try {
            scale.invoke(null, 0f)
            rule.setContent {
                view = androidx.compose.ui.platform.LocalView.current
                TrackFerryTheme(ThemePreset.Night) {
                    Aurora(DesignTokens.Layout.auroraButtonDp, mood = mood.value, level = { level })
                }
            }
            fun frame(): android.graphics.Bitmap {
                rule.mainClock.advanceTimeBy(400)
                val b = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
                rule.runOnUiThread { view.draw(android.graphics.Canvas(b)) }
                return b
            }
            assertTrue(frame().sameAs(frame()))
            mood.value = AuroraMood.Live
            val quiet = frame()
            level = 1f
            val loud = frame()
            assertTrue(!quiet.sameAs(loud))
            mood.value = AuroraMood.Cancel
            assertTrue(!loud.sameAs(frame()))
        } finally {
            scale.invoke(null, before)
        }
    }

    @Test fun changingCustomBadgesAndCaptchaDoesNotReuseAnOldPicture() {
        fun picture(color: Int): ByteArray {
            val bitmap = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(color)
            return java.io.ByteArrayOutputStream().apply {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, this)
            }.toByteArray()
        }
        val bytes = mutableStateOf<ByteArray?>(picture(android.graphics.Color.RED))
        lateinit var view: android.view.View
        var captcha: android.graphics.Bitmap? = null
        rule.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            TrackFerryTheme(ThemePreset.Night) {
                val data = bytes.value?.let { "data:image/png;base64," + android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }
                ServerBadgeIcon("demo", data, size = DesignTokens.Layout.trackCoverSizeDp)
                val current = rememberCaptcha(bytes.value)
                androidx.compose.runtime.SideEffect { captcha = current }
            }
        }
        fun pixel(): Int {
            val size = with(rule.density) { DesignTokens.Layout.trackCoverSizeDp.roundToPx() }
            val b = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { view.draw(android.graphics.Canvas(b)) }
            return b.getPixel(size / 2, size / 2)
        }
        fun awaitBoth(color: Int) {
            rule.waitForIdle()
            rule.waitUntil(5000) {
                rule.waitForIdle()
                captcha?.getPixel(0, 0) == color && pixel() == color
            }
        }
        awaitBoth(android.graphics.Color.RED)
        bytes.value = picture(android.graphics.Color.BLUE)
        awaitBoth(android.graphics.Color.BLUE)
        bytes.value = null
        rule.waitForIdle()
        assertTrue(captcha == null && pixel() != android.graphics.Color.BLUE)
    }

    @Test fun narrowBatchBarShowsTheWholeCountAndAllActionsWithLargeText() {
        val track = SandboxRepository().library.value.tracks.first()
        val selection = TrackSelection().apply {
            enter((1..selectionLimit).map { track.copy(id = it.toString(), sourceKey = "library") }, paged = true)
            toggleAll()
        }
        val scale = mutableStateOf(1f)
        rule.setContent {
            TrackFerryTheme(ThemePreset.Night) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.value)) {
                    Box(Modifier.width(320.dp - DesignTokens.Layout.dockHorizontalMarginDp * 2)) { BatchActionBar(selection) }
                }
            }
        }
        for (factor in listOf(1f, 1.6f, 2f)) {
            scale.value = factor
            for (label in listOf("已选 $selectionLimit 首", "取消全选", "取消", "加入歌单")) {
                val laid = mutableListOf<TextLayoutResult>()
                rule.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
                val text = laid.single()
                assertTrue("$label × $factor", !text.hasVisualOverflow && text.getLineEnd(0) == label.length)
            }
        }
        rule.onNodeWithText("取消全选").performTouchInput { click() }
        rule.runOnIdle { assertEquals(0, selection.count) }
    }

    @Test fun disabledMotionJumpsToThePageWithoutAnimationFrames() {
        val scale = ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType)
        val before = ValueAnimator.getDurationScale()
        try {
            scale.invoke(null, 0f)
            val state = androidx.compose.foundation.lazy.LazyListState()
            rule.setContent { LazyColumn(state = state) { items(100) { Box(Modifier.size(80.dp)) } } }
            rule.mainClock.autoAdvance = false
            rule.runOnIdle { kotlinx.coroutines.runBlocking { state.scrollToPageItem(50) } }
            assertEquals(50, state.firstVisibleItemIndex)
        } finally { scale.invoke(null, before) }
    }

    @Test fun retainedPartnersPageStopsMovingAndResumesWhenVisible() {
        rule.mainClock.autoAdvance = false
        val active = mutableStateOf(true)
        val funding = sandboxFundingData()
        lateinit var view: android.view.View
        rule.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            TrackFerryTheme(ThemePreset.Mist) {
                CompositionLocalProvider(LocalTabActive provides active.value) {
                    PartnersFullScreen(funding, onBack = {})
                }
            }
        }
        fun frame(): android.graphics.Bitmap {
            rule.mainClock.advanceTimeBy(500)
            val b = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { view.draw(android.graphics.Canvas(b)) }
            return b
        }
        assertTrue(!frame().sameAs(frame()))
        active.value = false
        assertTrue(frame().sameAs(frame()))
        active.value = true
        assertTrue(!frame().sameAs(frame()))
    }

    @Test fun catalogCountDoesNotMoveTheRandomAction() {
        val count = mutableStateOf<Int?>(null)
        var clicked = false
        rule.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                Box(Modifier.width(360.dp - DesignTokens.Layout.gutterDp * 2)) {
                    CatalogHeading(CatalogKind.Tracks, count.value, narrow = true, drawing = false) { clicked = true }
                }
            }
        }
        val action = rule.onNode(hasClickAction())
        val bounds = action.getUnclippedBoundsInRoot()
        for (value in listOf(12, 170000)) {
            count.value = value
            val laid = mutableListOf<TextLayoutResult>()
            val number = rule.onNodeWithText(com.trackferry.nativeapp.core.grouped(value), substring = true)
            number.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
            assertTrue(laid.single().lineCount == 1 && !laid.single().hasVisualOverflow)
            assertEquals(bounds, action.getUnclippedBoundsInRoot())
            assertTrue(number.getUnclippedBoundsInRoot().bottom in bounds.top..bounds.bottom)
            assertTrue(number.getUnclippedBoundsInRoot().right <= bounds.left)
        }
        action.performClick()
        rule.runOnIdle { assertTrue(clicked) }
    }

    @Test fun songCreditsStayOnOneTightLine() {
        val base = SandboxRepository().library.value.tracks.first()
        val short = base.copy(id = "1", artist = "阿木", album = "不染", albumId = "a")
        val long = base.copy(id = "2", artist = "Ann / 云舟", album = "很长很长的现场专辑名".repeat(6), albumId = "b")
        val opened = mutableListOf<LibraryRoute>()
        rule.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                androidx.compose.runtime.CompositionLocalProvider(LocalLibraryOpen provides { opened.add(it) }) {
                    Column(Modifier.width(220.dp)) {
                        listOf(short, long).forEach { Box(Modifier.testTag(it.id)) { LibraryCredits(it.artist, it, showAlbum = true) } }
                    }
                }
            }
        }
        fun text(value: String) = rule.onNodeWithText(value, useUnmergedTree = true)
        fun line(tag: String) = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertEquals(line("1").height.value, line("2").height.value, 0.5f)
        val gap = text(short.album).getUnclippedBoundsInRoot().left - text(short.artist).getUnclippedBoundsInRoot().right
        assertEquals(DesignTokens.Layout.spaceXlDp.value, gap.value, 1f)
        val laid = mutableListOf<TextLayoutResult>()
        text(long.album).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
        assertTrue(laid.single().lineCount == 1 && laid.single().isLineEllipsized(0))
        text(short.artist).performClick()
        text(short.album).performClick()
        rule.runOnIdle {
            assertEquals(short.artist, (opened[0] as LibraryRoute.ArtistDetail).name)
            assertEquals(LibraryRoute.AlbumDetail("a"), opened[1])
        }
    }

    @Test fun largeFolderSortWrapsWithItsControlsInsteadOfClipping() {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.15f)) {
                TrackFerryTheme(ThemePreset.Mist) {
                    Box(Modifier.width(360.dp - DesignTokens.Layout.gutterDp * 2)) {
                        ChildFolderHeading(12, true, "tracks", true, {}, {})
                    }
                }
            }
        }
        val sort = rule.onNodeWithText("曲目数最多", useUnmergedTree = true)
        val layout = mutableListOf<TextLayoutResult>()
        sort.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        assertTrue(!layout.single().hasVisualOverflow)
        val bounds = sort.getUnclippedBoundsInRoot()
        assertTrue(bounds.top >= rule.onNodeWithText("子文件夹").getUnclippedBoundsInRoot().bottom)
        val toggle = rule.onNodeWithContentDescription("列表视图").assertWidthIsAtLeast(44.dp).getUnclippedBoundsInRoot()
        assertTrue(bounds.top in toggle.top..toggle.bottom)
    }

    @Test fun largeCatalogCountStaysOnOneLineWithoutMovingRandom() {
        val count = mutableStateOf<Int?>(null)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.15f)) {
                TrackFerryTheme(ThemePreset.Mist) {
                    Box(Modifier.width(360.dp - DesignTokens.Layout.gutterDp * 2)) {
                        CatalogHeading(CatalogKind.Tracks, count.value, narrow = true, drawing = false) {}
                    }
                }
            }
        }
        val action = rule.onNode(hasClickAction())
        val before = action.getUnclippedBoundsInRoot()
        count.value = 12_345_678
        val number = rule.onNodeWithText(com.trackferry.nativeapp.core.grouped(count.value!!), substring = true)
        val layout = mutableListOf<TextLayoutResult>()
        number.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        assertTrue(layout.single().lineCount == 1 && !layout.single().hasVisualOverflow)
        assertEquals(before, action.getUnclippedBoundsInRoot())
    }

    @Test fun folderViewSwitchSharesOneLineWithSortAndHeading() {
        val taps = mutableListOf<Boolean>()
        rule.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                Box(Modifier.width(360.dp - DesignTokens.Layout.gutterDp * 2)) {
                    ChildFolderHeading(12, true, "tracks", true, {}, { taps.add(it) })
                }
            }
        }
        val heading = rule.onNodeWithText("子文件夹").getUnclippedBoundsInRoot()
        for (name in listOf("列表视图", "画廊视图")) {
            val icon = rule.onNodeWithContentDescription(name).assertWidthIsAtLeast(44.dp)
            val bounds = icon.getUnclippedBoundsInRoot()
            assertTrue(heading.top in bounds.top..bounds.bottom)
            icon.performTouchInput { click(center) }
        }
        rule.runOnIdle { assertEquals(listOf(false, true), taps) }
    }

    @Test fun swipeAfterChangingSheetUsesTheCurrentDismissAction() {
        val nested = mutableStateOf(false)
        val closed = mutableListOf<Boolean>()
        rule.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                val layer = nested.value
                GlassBottomSheet(visible = true, title = if (layer) "第二层" else "第一层",
                    showBack = layer, onBack = { nested.value = false }, onDismiss = { closed.add(layer) }) {
                    Box(Modifier.size(240.dp).testTag("body").clickable { nested.value = true })
                }
            }
        }
        // 先点第一层进入下一层，让同一个手势监听器接过两次触摸。
        rule.onNodeWithTag("body").performTouchInput { click() }
        rule.onNodeWithText("第二层", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("body").performTouchInput {
            down(topCenter + Offset(0f, 8.dp.toPx()))
            moveBy(Offset(0f, 120.dp.toPx()))
        }
        rule.waitForIdle()
        rule.onRoot().performTouchInput { up() }
        rule.runOnIdle { assertEquals(listOf(true), closed) }
    }

    /** 抽屉开在自己的窗口里，后画的底栏也盖不住；返回键只关抽屉。 */
    @Test fun folderTreeCoversTheDockAndBackClosesIt() {
        val nodes = listOf(FolderNodePayload("root", name = "音乐")) +
            (1..30).map { FolderNodePayload("n$it", parentId = "root", name = "目录 $it") }
        val open = androidx.compose.runtime.mutableStateOf(true)
        var picked = ""
        var dock = 0
        rule.setContent {
            TrackFerryTheme(ThemePreset.Mist) {
                Box(Modifier.fillMaxSize()) {
                    if (open.value) FolderTreeSheet(FolderTreePayload(available = true, rootId = "root", nodes = nodes), "n30",
                        { open.value = false }, { picked = it }, {})
                    Box(Modifier.align(Alignment.BottomCenter)) { FloatingLiquidDock(RootTab.Library, {}, { dock++ }) }
                }
            }
        }
        rule.onNodeWithText("目录 30").assertIsDisplayed().performTouchInput { click() }
        rule.runOnIdle { assertEquals("n30", picked); assertEquals(0, dock) }
        rule.runOnIdle { (org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.activity.ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        rule.runOnIdle { assertTrue(!open.value) }
    }

    @Test fun scrolledContentLeavesTheTopBarClear() {
        lateinit var view: android.view.View
        rule.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            Box(Modifier.fillMaxSize().background(Color.Blue)) {
                LazyColumn(Modifier.fillMaxSize().fadeUnderTopBar()) {
                    item { Box(Modifier.fillParentMaxSize().background(Color.White)) }
                }
            }
        }
        rule.waitForIdle()
        val shot = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(android.graphics.Canvas(shot)) }
        fun at(y: Int) = shot.getPixel(shot.width / 2, (y * 2).coerceAtMost(shot.height - 1))
        assertEquals(android.graphics.Color.BLUE, at(40))
        assertEquals(android.graphics.Color.WHITE, at(100))
        // 从背景到内容逐点过渡，没有一条硬边
        val reds = (44..66).map { android.graphics.Color.red(at(it)) }
        assertTrue(reds.toString(), reds.zipWithNext().all { (a, b) -> b - a in 0..24 })
    }

    @Test fun serverTimesNeverShowTheRawText() {
        val now = java.time.Instant.now()
        assertEquals("5 分钟前", agoOf(now.minusSeconds(300).toString()))
        assertTrue('T' !in agoOf("2026-12-19T03:07:40.846736763Z"))
        assertEquals("", agoOf("0001-01-01T00:00:00Z"))
        assertEquals("", agoOf("看不懂"))
    }
}
