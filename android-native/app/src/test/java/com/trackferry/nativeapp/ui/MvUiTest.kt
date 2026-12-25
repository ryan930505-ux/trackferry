package com.trackferry.nativeapp.ui

import android.content.pm.ActivityInfo
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.model.CommentItem
import com.trackferry.nativeapp.player.FakeMvHost
import com.trackferry.nativeapp.player.MvController
import com.trackferry.nativeapp.player.MvPhase
import com.trackferry.nativeapp.player.MvTrouble
import com.trackferry.nativeapp.player.PlaybackStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [34], application = android.app.Application::class)
class MvUiTest {
    @get:Rule
    val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val host = FakeMvHost()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mv = MvController(host, scope, Dispatchers.Main.immediate)

    @Before
    fun manualClock() {
        rule.mainClock.autoAdvance = false
    }

    @After
    fun stop() = scope.cancel()

    private fun pump(ms: Long = 400L) {
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun sampleComments(): List<CommentItem> = listOf(
        CommentItem("c1", "渡口的风", "凌晨三点听到这首，窗外真的起雾了。", 130_000, "2017", false),
        CommentItem("c2", "半夏", "前奏一响，整个夏天都回来了", 32_000, "2018", false),
        CommentItem("c3", "阿舟", "那年我们在码头说好一起出发，后来只有我上了船。", 88_000, "2019", false),
    )

    private fun page(
        preset: ThemePreset = ThemePreset.Mist,
        comments: List<CommentItem> = emptyList(),
        store: PlaybackStore? = null,
        safeInsets: PaddingValues? = null,
        seen: Boolean = false,
        motion: Boolean? = null,
    ) {
        rule.setContent {
            val showTalk = if (store != null) store.state.collectAsState().value.showCommentBubbles else true
            TrackFerryTheme(preset) {
                CompositionLocalProvider(
                    LocalMvSafeInsetsOverride provides safeInsets,
                    LocalMvMotionOverride provides motion,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        MvHostLayer(
                            mv = mv,
                            showComments = showTalk,
                            onToggleComments = { store?.toggleCommentBubbles() },
                            commentsFor = { comments },
                        )
                    }
                }
            }
        }
        rule.runOnIdle { mv.open(FakeMvHost.track(), 7) }
        if (seen) {
            rule.runOnIdle { host.player.listener.onFrame() }
        }
        pump()
    }

    @Test
    fun songsWithoutMvLookExactlyAsBefore() {
        val track = FakeMvHost.track()
        var opened = 0
        rule.setContent {
            Column {
                Box(Modifier.testTag("plain")) { Text("雾港乐队") }
                Box(Modifier.testTag("none")) { MvLine(track) { Text("雾港乐队") } }
                CompositionLocalProvider(LocalMv provides MvEntry(setOf(7L)) { _, _ -> opened++ }) {
                    Box(Modifier.testTag("online")) { MvLine(FakeMvHost.track(source = "netease")) { Text("雾港乐队") } }
                    Box(Modifier.testTag("has")) { MvLine(track) { Text("雾港乐队") } }
                }
            }
        }
        pump(64L)
        fun size(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().size
        assertEquals(size("plain"), size("none"))
        assertEquals("在线的歌编号碰巧一样也不算", size("plain"), size("online"))
        rule.onNodeWithContentDescription("看《灯塔》的 MV").performClick()
        pump(64L)
        assertEquals(1, opened)
    }

    @Test
    fun smallTagCanBeHitWithin48Dp() {
        var opened = 0
        var row = 0
        rule.setContent {
            CompositionLocalProvider(LocalMv provides MvEntry(setOf(7L)) { _, _ -> opened++ }) {
                Box(Modifier.fillMaxWidth().height(80.dp).testTag("row").clickable { row++ }.padding(start = 60.dp, top = 31.dp)) {
                    MvTag(FakeMvHost.track())
                }
            }
        }
        pump(64L)
        for ((x, y) in listOf(77f to 18f, 77f to 62f, 55f to 40f)) {
            rule.onNodeWithTag("row").performTouchInput { click(Offset(x * density, y * density)) }
        }
        pump(64L)
        assertEquals(3, opened)
        assertEquals(0, row)
        rule.onNodeWithTag("row").performTouchInput { click(Offset(200 * density, 40 * density)) }
        pump(64L)
        assertEquals("别处还是点歌", 1, row)
    }

    @Test
    fun buttonsAreLargeEnoughAndSpoken() {
        page()
        for (name in listOf("关闭 MV", "后退 10 秒", "暂停", "前进 10 秒", "横屏", "MV 进度")) {
            rule.onNodeWithContentDescription(name).assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
        rule.onNodeWithText("雾港乐队 · MV 1080p").assertIsDisplayed()
        rule.onNodeWithContentDescription("前进 10 秒").performClick()
        pump(100L)
        assertEquals(10_000, host.player.clock.atMs)
        rule.onNodeWithContentDescription("暂停").performClick()
        pump(100L)
        rule.onNodeWithContentDescription("播放").assertIsDisplayed()
        rule.onNodeWithContentDescription("关闭 MV").performClick()
        pump(300L)
        assertNull(mv.show.value)
    }

    @Test
    fun blockedMvExplainsAndReturns() {
        host.videos = listOf(FakeMvHost.video(1, video = "hevc"))
        page(ThemePreset.Night)
        rule.onNodeWithText("这里放不了这个 MV").assertIsDisplayed()
        rule.onNodeWithText("HEVC", substring = true).assertIsDisplayed()
        rule.onNodeWithText("回到歌曲").performClick()
        pump(300L)
        assertNull(mv.show.value)
    }

    @Test
    fun awayShowsTheSizeFirst() {
        host.away = true
        page()
        rule.onNodeWithText("约 52 MB", substring = true).assertIsDisplayed()
        rule.onNodeWithText("看 MV").performClick()
        pump(200L)
        assertEquals(MvPhase.ON, mv.show.value?.phase)
    }

    @Test
    fun anotherVideoCanBeChosenButNotOneThatCannotPlay() {
        host.videos = listOf(FakeMvHost.video(1), FakeMvHost.video(2, width = 640, height = 360), FakeMvHost.video(3, audio = "dts"))
        page()
        rule.onNodeWithText("换一个").performClick()
        pump(300L)
        rule.onNodeWithText("这台手机放不了", substring = true).assertIsDisplayed()
        rule.onNodeWithText("灯塔 2").performClick()
        pump(300L)
        assertEquals("http://demo.invalid/7/2", host.player.url)
    }

    @Test
    fun keysControlTheSongWhenItBreaksWithTheChoicesOpen() {
        host.videos = listOf(FakeMvHost.video(1), FakeMvHost.video(2))
        page()
        rule.onNodeWithText("换一个").performClick()
        pump(300L)
        rule.onNodeWithText("换一个 MV").assertIsDisplayed()
        rule.runOnIdle { host.player.listener.onTrouble(MvTrouble.CUT) }
        pump(100L)
        rule.runOnIdle { assertEquals(false, mv.takeKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, true)) }
        rule.onNodeWithText("灯塔 2").performClick()
        pump(300L)
        assertEquals(MvPhase.ON, mv.show.value?.phase)
        assertEquals(2L, mv.show.value?.item?.id)
    }

    @Test
    fun mvStopsWhenItsPageIsGone() {
        var here by mutableStateOf(true)
        rule.setContent { TrackFerryTheme(ThemePreset.Mist) { if (here) MvHostLayer(mv) } }
        rule.runOnIdle { mv.open(FakeMvHost.track(), 7) }
        pump(200L)
        here = false
        pump(200L)
        assertNull(mv.show.value)
        assertEquals("放开", host.log.last())
    }

    @Test
    fun landscapeLockSwitchesModeBackRestoresPortraitAndCloseRestoresOrientation() {
        val original = rule.activity.requestedOrientation
        page(comments = sampleComments(), seen = true)
        rule.onNodeWithTag("mv.root.portrait").assertIsDisplayed()
        rule.onNodeWithTag("mv.topbar").assertIsDisplayed()

        rule.onNodeWithContentDescription("横屏").performClick()
        pump(200L)
        rule.onNodeWithTag("mv.root.wide").assertIsDisplayed()
        rule.onNodeWithContentDescription("退出横屏").assertIsDisplayed()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, rule.activity.requestedOrientation)
        assertEquals("切横屏不能重新加载播放器", 1, host.players.size)
        assertTrue("切横屏不能停播", host.player.playing)

        // 第一次返回退出横屏回到竖屏
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        pump(200L)
        rule.onNodeWithTag("mv.root.portrait").assertIsDisplayed()
        rule.onNodeWithContentDescription("横屏").assertIsDisplayed()
        assertEquals(original, rule.activity.requestedOrientation)

        // 再点横屏然后直接点关闭，应恢复原始方向
        rule.onNodeWithContentDescription("横屏").performClick()
        pump(200L)
        rule.onNodeWithContentDescription("关闭 MV").performClick()
        pump(300L)
        assertNull(mv.show.value)
        assertEquals(original, rule.activity.requestedOrientation)
    }

    @Test
    fun portraitWithoutCommentsSlidesTitleDownAboveProgressAndHidesTalkButton() {
        var currentComments by mutableStateOf(sampleComments())
        rule.setContent {
            TrackFerryTheme(ThemePreset.Night) {
                Box(Modifier.fillMaxSize()) {
                    MvHostLayer(mv = mv, showComments = true, commentsFor = { currentComments })
                }
            }
        }
        rule.runOnIdle {
            mv.open(FakeMvHost.track(), 7)
            host.player.listener.onFrame()
        }
        pump()

        val withTalkTitleBottom = rule.onNodeWithTag("mv.portrait.title").fetchSemanticsNode().boundsInRoot.bottom
        val withTalkProgressTop = rule.onNodeWithTag("mv.progress").fetchSemanticsNode().boundsInRoot.top
        assertTrue("有热评时歌名与进度条之间应留出气泡区", withTalkProgressTop - withTalkTitleBottom > 120f)
        rule.onNodeWithTag("mv.talkToggle").assertIsDisplayed()

        // 换成没有热评：歌名紧挨进度条上方，没有热评按钮、没有空白胶囊
        currentComments = emptyList()
        pump()
        val noTalkTitleBottom = rule.onNodeWithTag("mv.portrait.title").fetchSemanticsNode().boundsInRoot.bottom
        val noTalkProgressTop = rule.onNodeWithTag("mv.progress").fetchSemanticsNode().boundsInRoot.top
        assertTrue("没热评时歌名应紧贴进度条上方", noTalkProgressTop - noTalkTitleBottom < 40f)
        assertTrue(rule.onAllNodesWithTag("mv.talkToggle").fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithTag("mv.capsule").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun commentsSwitchIsSharedWithPlaybackStoreAcrossPortraitAndLandscape() {
        val store = PlaybackStore()
        assertTrue(store.state.value.showCommentBubbles)
        page(comments = sampleComments(), store = store, seen = true)

        // 竖屏关闭热评开关 -> PlaybackStore 同步变 false，气泡消失，歌名下移
        rule.onNodeWithTag("mv.talkToggle").performClick()
        pump(200L)
        assertFalse(store.state.value.showCommentBubbles)
        assertTrue(rule.onAllNodesWithTag("mv.portrait.bubbles").fetchSemanticsNodes().isEmpty())

        // 进横屏后仍是关闭状态，弹幕不显示；再点开后弹幕出现且 PlaybackStore 同步变 true
        rule.onNodeWithContentDescription("横屏").performClick()
        pump(200L)
        assertTrue(rule.onAllNodesWithTag("mv.drift").fetchSemanticsNodes().isEmpty())

        rule.onNodeWithTag("mv.talkToggle").performClick()
        pump(200L)
        assertTrue(store.state.value.showCommentBubbles)
        rule.onNodeWithTag("mv.drift").assertIsDisplayed()
    }

    @Test
    fun portraitControlsDoNotFadeOutWhileLandscapeControlsFadeAfter3Seconds() {
        page(comments = sampleComments(), seen = true, motion = false)
        // 竖屏 3.5 秒后所有主控件仍完整可见
        pump(3_500L)
        rule.onNodeWithContentDescription("暂停").assertIsDisplayed()
        rule.onNodeWithContentDescription("关闭 MV").assertIsDisplayed()
        rule.onNodeWithTag("mv.progress").assertIsDisplayed()

        // 切横屏后 3.5 秒控件收起，但弹幕仍在
        rule.onNodeWithContentDescription("横屏").performClick()
        pump(200L)
        rule.onNodeWithTag("mv.wide.deck").assertIsDisplayed()
        pump(3_500L)
        assertTrue("横屏 3 秒不动后底部控件应收起", rule.onAllNodesWithTag("mv.wide.deck").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("mv.drift").assertIsDisplayed()

        // 单击唤出控件，暂停后横屏控件不淡出
        rule.onRoot().performTouchInput { click(Offset(centerX, centerY)) }
        pump(400L)
        rule.onNodeWithContentDescription("暂停").performClick()
        pump(4_000L)
        rule.onNodeWithTag("mv.wide.deck").assertIsDisplayed()
    }

    @Test
    fun horizontalSwipeOnVideoStageSeeksByScreenWidthRule() {
        page(seen = true, motion = false)
        val frameNode = rule.onNodeWithTag("mv.frame")
        val bounds = frameNode.fetchSemanticsNode().boundsInRoot
        // 视频总长 90s（< 2 分钟），划过半屏应前进约 45s
        frameNode.performTouchInput {
            swipe(
                start = Offset(bounds.width * 0.2f, bounds.height * 0.5f),
                end = Offset(bounds.width * 0.7f, bounds.height * 0.5f),
                durationMillis = 120,
            )
        }
        pump(200L)
        assertTrue("横划半屏应跳到约 45 秒，实际 ${host.player.clock.atMs}ms", host.player.clock.atMs in 40_000L..50_000L)
    }

    @Test
    fun configurationChangeKeepsMvAlive() {
        page()
        assertEquals(MvPhase.ON, mv.show.value?.phase)
        assertTrue(host.player.playing)
        rule.activityRule.scenario.recreate()
        pump(200L)
        assertEquals("配置变更重建不应把 MV 关掉", MvPhase.ON, mv.show.value?.phase)
        assertFalse("配置变更重建不应释放播放器", host.player.gone)
        assertTrue(host.player.playing)
    }

    @Test
    fun swipeDownClosesInPortraitButNotInFullScreenOrLandscape() {
        page()
        rule.onNodeWithContentDescription("横屏").performClick()
        pump(200L)
        rule.onRoot().performTouchInput { swipeDown(startY = 20f, endY = 600f) }
        pump(200L)
        assertNotNull("横屏全屏时下滑不应误关 MV", mv.show.value)

        rule.onNodeWithContentDescription("退出横屏").performClick()
        pump(200L)
        rule.onRoot().performTouchInput { swipeDown(startY = 100f, endY = 700f) }
        pump(300L)
        assertNull("竖屏下滑关闭保持不变", mv.show.value)
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun physicalLandscapeEntersWideModeAndRespectsCutoutSafeInsets() {
        val cutout = PaddingValues(start = 44.dp, top = 28.dp, end = 20.dp, bottom = 24.dp)
        page(comments = sampleComments(), safeInsets = cutout, seen = true, motion = false)
        rule.onNodeWithTag("mv.root.wide").assertIsDisplayed()
        rule.onRoot().performTouchInput { swipeDown(startY = 20f, endY = 900f) }
        pump(200L)
        assertNotNull("横屏下滑不应误关 MV", mv.show.value)

        val d = rule.density.density
        val close = rule.onNodeWithTag("mv.close").fetchSemanticsNode().boundsInRoot
        assertTrue("关闭键应让开左侧挖孔", close.left >= 44f * d - 1f)
        assertTrue("关闭键应让开顶部安全区", close.top >= 28f * d - 1f)

        val progress = rule.onNodeWithTag("mv.progress").fetchSemanticsNode().boundsInRoot
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("进度条左端应让开左侧挖孔", progress.left >= 44f * d - 1f)
        assertTrue("进度条右端应让开右侧安全区", root.right - progress.right >= 20f * d - 1f)

        val deck = rule.onNodeWithTag("mv.wide.deck").fetchSemanticsNode().boundsInRoot
        assertTrue("底栏应让开底部手势条", root.bottom - deck.bottom >= 24f * d - 1f)

        // 核对横屏无安全区下进度条中线离底距离（矮屏 6 + 54 + 34/2 = 77dp；有 24dp 底安全区时 = 24 + 54 + 17 = 95dp）
        val progressCenterFromBottomDp = (root.bottom - (progress.top + progress.bottom) / 2f) / d
        assertEquals(95f, progressCenterFromBottomDp, 2f)

        pump(1_500L)
        val driftBox = rule.onNodeWithTag("mv.drift").fetchSemanticsNode().boundsInRoot
        assertTrue("弹幕区左端应让开左侧挖孔", driftBox.left >= 44f * d - 1f)
        val firstItem = rule.onNodeWithTag("mv.drift.item.0").fetchSemanticsNode().boundsInRoot
        assertTrue("弹幕首行应让开顶部安全区与关闭键", firstItem.top >= (28f + 50f) * d - 2f)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun smallScreenPortraitKeepsProgressAndMainControlsFullyVisible() {
        host.videos = listOf(FakeMvHost.video(1, width = 1080, height = 1080), FakeMvHost.video(2))
        page(comments = sampleComments(), safeInsets = PaddingValues(top = 24.dp, bottom = 16.dp), seen = true)
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val progress = rule.onNodeWithTag("mv.progress").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val play = rule.onNodeWithTag("mv.playPause").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val capsule = rule.onNodeWithTag("mv.capsule").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("小屏进度条不能被挤出底部", progress.bottom <= root.bottom)
        assertTrue("小屏主播放键必须完整可见", play.bottom <= root.bottom && play.top >= progress.bottom - 2f)
        assertTrue("小屏底部胶囊必须完整可见", capsule.bottom <= root.bottom)
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun pausingVideoFreezesDanmaku() {
        page(comments = sampleComments(), seen = true, motion = true)
        pump(1_200L)
        val xMoving = rule.onNodeWithTag("mv.drift.item.0").fetchSemanticsNode().boundsInRoot.left
        pump(400L)
        val xAfterMove = rule.onNodeWithTag("mv.drift.item.0").fetchSemanticsNode().boundsInRoot.left
        assertTrue("播放时弹幕应从右往左移动 ($xMoving -> $xAfterMove)", xAfterMove < xMoving - 5f)

        rule.onNodeWithContentDescription("暂停").performClick()
        pump(100L)
        val xPaused = rule.onNodeWithTag("mv.drift.item.0").fetchSemanticsNode().boundsInRoot.left
        pump(800L)
        val xStillPaused = rule.onNodeWithTag("mv.drift.item.0").fetchSemanticsNode().boundsInRoot.left
        assertEquals("暂停时弹幕位置不能再变化", xPaused, xStillPaused, 1f)
    }

    @Test
    fun brandTopBarAlignsExactlyWithHomeScreen() {
        val repo = com.trackferry.nativeapp.data.SandboxRepository()
        val track = repo.library.value.tracks.first()
        val output = com.trackferry.nativeapp.model.OutputTarget(
            id = "local",
            name = "本机",
            kind = com.trackferry.nativeapp.model.OutputKind.Local,
            subtitle = "",
            isOnline = true,
        )
        var showMv by mutableStateOf(false)
        rule.setContent {
            TrackFerryTheme(ThemePreset.Night) {
                Box(Modifier.fillMaxSize()) {
                    if (!showMv) {
                        HomeScreen(
                            playback = com.trackferry.nativeapp.model.PlaybackSnapshot(
                                queue = listOf(track),
                                currentIndex = 0,
                                isPlaying = false,
                                durationMs = track.durationMs,
                            ),
                            lyrics = emptyList(),
                            comments = emptyList(),
                            spectrum = FloatArray(0),
                            activeOutput = output,
                            simulation = com.trackferry.nativeapp.model.SandboxSimulationState(),
                            performanceTier = com.trackferry.nativeapp.model.PerformanceTier.Low,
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
                        )
                    } else {
                        MvHostLayer(mv = mv, showComments = true, commentsFor = { sampleComments() })
                    }
                }
            }
        }
        pump(100L)
        val homeFish = rule.onNodeWithTag("topbar.fish", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val homeWordmark = rule.onNodeWithTag("topbar.wordmark", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

        showMv = true
        rule.runOnIdle {
            mv.open(FakeMvHost.track(), 7)
            host.player.listener.onFrame()
        }
        pump(400L)
        val mvBrandNodes = rule.onAllNodesWithContentDescription("TrackFerry", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(2, mvBrandNodes.size)
        val mvFish = mvBrandNodes[0].boundsInRoot
        val mvWordmark = mvBrandNodes[1].boundsInRoot
        assertEquals("品牌图案左边界应与播放页重合", homeFish.left, mvFish.left, 1f)
        assertEquals("品牌图案顶边界应与播放页重合", homeFish.top, mvFish.top, 1f)
        assertEquals("品牌图案宽高应与播放页一致", homeFish.width, mvFish.width, 1f)
        assertEquals("品牌字标左边界应与播放页重合", homeWordmark.left, mvWordmark.left, 1f)
        assertEquals("品牌字标顶边界应与播放页重合", homeWordmark.top, mvWordmark.top, 1f)
        assertEquals("品牌字标宽高应与播放页一致", homeWordmark.width, mvWordmark.width, 1f)
    }

    @Test
    fun disabledServerCommentsPayloadYieldsNoComments() {
        val disabled = com.trackferry.nativeapp.network.ClientApiService.parseCommentsPageJson(
            """{"on":false,"total":10,"items":[{"id":"1","user":"甲","text":"不应显示","likes":99,"at":1700000000000}]}"""
        )
        assertFalse(disabled.on)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun portraitLitCommentDismissesOnFirstBackAndClosesOnSecondBack() {
        page(comments = sampleComments(), seen = true, motion = false)
        pump(300L)
        rule.onNodeWithText("凌晨三点听到这首，窗外真的起雾了。").performClick()
        pump(100L)
        rule.onNodeWithText("全部热评").assertIsDisplayed()

        // 第一次返回只收起展开的热评卡片，不退出 MV
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        pump(150L)
        assertTrue("第一次返回应先收起热评卡片", rule.onAllNodesWithText("全部热评").fetchSemanticsNodes().isEmpty())
        assertNotNull("收起卡片时不应直接退出 MV", mv.show.value)

        // 第二次返回按原规则关闭 MV
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        pump(300L)
        assertNull("第二次返回应正常关闭 MV", mv.show.value)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun togglingOffCommentsWhileCardLitResetsBackAndIdleHiding() {
        val store = PlaybackStore()
        page(comments = sampleComments(), store = store, seen = true, motion = false)
        // 先切到横屏点开弹幕卡片，再点热评开关关掉热评
        rule.onNodeWithContentDescription("横屏").performClick()
        pump(600L)
        rule.onNodeWithTag("mv.drift.item.0").performClick()
        pump(100L)
        rule.onNodeWithText("全部热评").assertIsDisplayed()

        // 卡片开着时直接关掉热评开关
        rule.onNodeWithTag("mv.talkToggle").performClick()
        pump(200L)
        assertFalse(store.state.value.showCommentBubbles)
        assertTrue(rule.onAllNodesWithText("全部热评").fetchSemanticsNodes().isEmpty())

        // commentLit 必须复位：3 秒后控件照常自动收起
        pump(3_500L)
        assertTrue("关掉热评后 commentLit 应复位，横屏控件应能再次自动收起", rule.onAllNodesWithTag("mv.wide.deck").fetchSemanticsNodes().isEmpty())

        // 按一次返回应立刻退回竖屏，而不是被残留的 commentLit 吞掉
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        pump(200L)
        rule.onNodeWithTag("mv.root.portrait").assertIsDisplayed()

        // 竖屏再打开热评并点开气泡，然后关掉热评 -> 按一次返回直接关掉 MV
        rule.onNodeWithTag("mv.talkToggle").performClick()
        pump(300L)
        rule.onNodeWithText("凌晨三点听到这首，窗外真的起雾了。").performClick()
        pump(100L)
        rule.onNodeWithText("全部热评").assertIsDisplayed()
        rule.onNodeWithTag("mv.talkToggle").performClick()
        pump(200L)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        pump(300L)
        assertNull("竖屏卡片开着时关掉热评，返回键不能被吞", mv.show.value)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w412dp-h844dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun shrinkingBubbleAreaBelowMinimumWhileLitResetsBackHandler() {
        host.videos = listOf(
            FakeMvHost.video(1, width = 1920, height = 1080),
            FakeMvHost.video(2, width = 1080, height = 1920),
        )
        page(
            comments = sampleComments(),
            safeInsets = PaddingValues(top = 44.dp, bottom = 34.dp),
            seen = true,
            motion = false,
        )
        pump(300L)
        rule.onNodeWithText("凌晨三点听到这首，窗外真的起雾了。").performClick()
        pump(100L)
        rule.onNodeWithText("全部热评").assertIsDisplayed()

        // 换到 9:16 竖拍视频后热评区矮于 72dp 隐藏，commentLit 应随之复位
        rule.runOnIdle {
            mv.swap(host.videos[1])
            host.player.listener.onFrame()
        }
        pump(300L)
        assertTrue(rule.onAllNodesWithText("全部热评").fetchSemanticsNodes().isEmpty())

        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        pump(300L)
        assertNull("热评区太矮隐藏后返回键应直接关闭 MV", mv.show.value)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun portraitBubblesPauseWhileSwapOrCommentsSheetIsOpen() {
        host.videos = listOf(FakeMvHost.video(1), FakeMvHost.video(2))
        page(comments = sampleComments(), seen = true, motion = true)
        pump(600L)
        val firstBubble = "凌晨三点听到这首，窗外真的起雾了。"
        val y0 = rule.onNodeWithText(firstBubble).fetchSemanticsNode().boundsInRoot.top
        pump(600L)
        val yMoving = rule.onNodeWithText(firstBubble).fetchSemanticsNode().boundsInRoot.top
        assertTrue("正常播放时竖屏气泡应持续上移 ($y0 -> $yMoving)", yMoving < y0 - 5f)

        // 打开「换一个 MV」抽屉时气泡必须停住
        rule.onNodeWithTag("mv.swapBtn").performClick()
        pump(200L)
        rule.onNodeWithText("换一个 MV").assertIsDisplayed()
        val ySwapOpen = rule.onNodeWithText(firstBubble).fetchSemanticsNode().boundsInRoot.top
        pump(1_000L)
        val ySwapLater = rule.onNodeWithText(firstBubble).fetchSemanticsNode().boundsInRoot.top
        assertEquals("换一个 MV 抽屉打开时气泡应停住", ySwapOpen, ySwapLater, 1f)

        // 关闭抽屉，打开「全部热评」抽屉时气泡同样必须停住
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        pump(400L)
        rule.onNodeWithText(firstBubble).performClick()
        pump(100L)
        rule.onNodeWithText("全部热评").performClick()
        pump(200L)
        val yCommentsOpen = rule.onAllNodesWithText(firstBubble).fetchSemanticsNodes().first().boundsInRoot.top
        pump(1_000L)
        val yCommentsLater = rule.onAllNodesWithText(firstBubble).fetchSemanticsNodes().first().boundsInRoot.top
        assertEquals("全部热评抽屉打开时气泡应停住", yCommentsOpen, yCommentsLater, 1f)
    }

    @Test
    @Config(qualifiers = "w412dp-h844dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun verticalVideoPortraitKeepsBottomControlsAboveSafeArea() {
        host.videos = listOf(
            FakeMvHost.video(1, width = 1080, height = 1920),
            FakeMvHost.video(2, width = 1920, height = 1080),
        )
        val safeBottomDp = 34f
        page(
            comments = sampleComments(),
            safeInsets = PaddingValues(top = 44.dp, bottom = safeBottomDp.dp),
            seen = true,
            motion = false,
        )
        val d = rule.density.density
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val safeLimitY = root.bottom - safeBottomDp * d
        val capsule = rule.onNodeWithTag("mv.capsule").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val controls = rule.onNodeWithTag("mv.mainControls").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val play = rule.onNodeWithTag("mv.playPause").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(
            "竖拍视频时底部胶囊不能伸进安全区 (bottom=${capsule.bottom / d}dp, limit=${safeLimitY / d}dp)",
            capsule.bottom <= safeLimitY + 1f,
        )
        assertTrue(
            "竖拍视频时底部胶囊不能被预留不足压扁 (height=${capsule.height / d}dp)",
            capsule.height >= 62f * d - 1f,
        )
        assertTrue(
            "竖拍视频时主按钮不能被预留不足压扁 (height=${play.height / d}dp)",
            play.height >= 60f * d - 1f,
        )
        assertTrue("主按钮行不能压到胶囊上", controls.bottom <= capsule.top + 1f)
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun doubleTapBetween260And300MsDoesNotToggleControlsFirst() {
        page(comments = sampleComments(), seen = true, motion = false)
        rule.onNodeWithTag("mv.wide.deck").assertIsDisplayed()

        val frame = rule.onNodeWithTag("mv.frame")
        val bounds = frame.fetchSemanticsNode().boundsInRoot
        val rightPoint = Offset(bounds.width * 0.78f, bounds.height * 0.5f)

        // 第一次点右半边，推进 270ms（含点击自身耗时后实际间隔约 286ms，介于 260~300ms 之间），不应提前把控件切掉
        frame.performTouchInput { click(rightPoint) }
        rule.mainClock.advanceTimeBy(270L)
        rule.waitForIdle()
        rule.onNodeWithTag("mv.wide.deck").assertIsDisplayed()

        // 紧接着在 ~286ms 处第二次点右半边：应判定为双击进 10 秒，且不触发单击隐藏
        frame.performTouchInput { click(rightPoint) }
        rule.mainClock.advanceTimeBy(400L)
        rule.waitForIdle()
        assertEquals("260~300ms 间隔连点应触发双击前进 10 秒", 10_000L, host.player.clock.atMs)
        rule.onNodeWithTag("mv.wide.deck").assertIsDisplayed()
    }

    @Test
    fun cancelledStageGesturesResetWithoutSeekingOrClosing() {
        page(comments = sampleComments(), seen = true, motion = false)
        val frameNode = rule.onNodeWithTag("mv.frame")
        val initialBounds = frameNode.fetchSemanticsNode().boundsInRoot
        val d = rule.density.density

        // 1. 横划进度途中被系统取消：不跳进度，进度提示复位
        frameNode.performTouchInput {
            down(Offset(initialBounds.width * 0.2f, initialBounds.height * 0.5f))
            moveBy(Offset(initialBounds.width * 0.45f, 0f))
        }
        pump(64L)
        rule.onNodeWithTag("mv.aim").assertIsDisplayed()
        assertEquals("横划未抬手时不应提前跳进度", 0L, host.player.clock.atMs)

        frameNode.performTouchInput { cancel() }
        pump(200L)
        assertEquals("横划被系统取消后不应跳进度", 0L, host.player.clock.atMs)
        assertTrue("横划被系统取消后进度提示应复位", rule.onAllNodesWithTag("mv.aim").fetchSemanticsNodes().isEmpty())

        // 2. 竖屏下拉超过关闭阈值途中被系统取消：不关页面，下拉位移复位
        frameNode.performTouchInput {
            down(Offset(initialBounds.width * 0.5f, initialBounds.height * 0.2f))
            moveBy(Offset(0f, 180f * d))
        }
        pump(64L)
        val pulledTop = rule.onNodeWithTag("mv.frame").fetchSemanticsNode().boundsInRoot.top
        assertTrue("下拉途中画面应明显下移 (${initialBounds.top} -> $pulledTop)", pulledTop > initialBounds.top + 120f * d)

        frameNode.performTouchInput { cancel() }
        pump(300L)
        assertNotNull("竖屏下拉被系统取消后不应关闭 MV", mv.show.value)
        val settledTop = rule.onNodeWithTag("mv.frame").fetchSemanticsNode().boundsInRoot.top
        assertEquals("竖屏下拉被系统取消后下拉位移应复位", initialBounds.top, settledTop, 1f)
    }
}
