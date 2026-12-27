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
import androidx.compose.runtime.Composable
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
        inPip: Boolean = false,
        previewFrame: (@Composable () -> Unit)? = null,
        canPip: Boolean? = null,
        onUpdatePipRatio: ((Float) -> Unit)? = null,
    ) {
        rule.setContent {
            val showTalk = if (store != null) store.state.collectAsState().value.showCommentBubbles else true
            TrackFerryTheme(preset) {
                CompositionLocalProvider(
                    LocalMvSafeInsetsOverride provides safeInsets,
                    LocalMvMotionOverride provides motion,
                    LocalMvPreviewFrame provides previewFrame,
                    LocalMvPipAvailableOverride provides canPip,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        MvHostLayer(
                            mv = mv,
                            showComments = showTalk,
                            onToggleComments = { store?.toggleCommentBubbles() },
                            commentsFor = { comments },
                            inPictureInPicture = inPip,
                            onUpdatePictureInPictureRatio = onUpdatePipRatio,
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

        // 第一次返回退出横屏回到竖屏；手机先固定竖屏，避免横拿且开自动旋转时退不回来
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        pump(200L)
        rule.onNodeWithTag("mv.root.portrait").assertIsDisplayed()
        rule.onNodeWithContentDescription("横屏").assertIsDisplayed()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, rule.activity.requestedOrientation)

        // 再点横屏然后直接点关闭，应恢复原始方向
        rule.onNodeWithContentDescription("横屏").performClick()
        pump(200L)
        rule.onNodeWithContentDescription("关闭 MV").performClick()
        pump(300L)
        assertNull(mv.show.value)
        assertEquals(original, rule.activity.requestedOrientation)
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

    @Test
    @Config(qualifiers = "w320dp-h180dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun pipUpdatesAspectRatioWhenDimensionsArriveAndCentersPortraitVideoWithLetterbox() {
        // 先以未知宽高进入小窗（服务端条目未带尺寸，播放器也尚未上报尺寸）
        host.videos = listOf(FakeMvHost.video(1, width = 0, height = 0))
        val updatedRatios = mutableListOf<Float>()
        page(
            inPip = true,
            previewFrame = { Box(Modifier.fillMaxSize()) },
            onUpdatePipRatio = { updatedRatios += it },
            motion = false,
        )
        assertTrue("未拿到尺寸前不应上报小窗比例", updatedRatios.isEmpty())

        // 播放器解出竖版 9:16 尺寸：既通知系统更新小窗比例，也在横版小窗内按 9:16 居中留黑边
        val portraitRatio = 9f / 16f
        rule.runOnIdle {
            host.player.ratio = portraitRatio
            host.player.listener.onChanged()
            host.player.listener.onFrame()
        }
        pump()

        assertEquals(listOf(portraitRatio), updatedRatios)
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val surface = rule.onNodeWithTag("mv.video.surface").fetchSemanticsNode().boundsInRoot
        assertEquals("竖版视频在横版小窗中应保持 9:16 真实比例", portraitRatio, surface.width / surface.height, 0.03f)
        assertEquals("竖版视频应水平居中留黑边", root.left + root.right, surface.left + surface.right, 2f)
        assertTrue("竖版视频左右应留黑边，不被拉伸满宽", surface.left > root.left + 10f && surface.right < root.right - 10f)

        // 超出系统允许比例的极窄/极宽视频：系统小窗比例被限幅，画面仍按真实比例居中留黑边
        assertEquals(0.42f, com.trackferry.nativeapp.mvPipAspectRational(0.25f).toFloat(), 0.005f)
        assertEquals(2.38f, com.trackferry.nativeapp.mvPipAspectRational(3.5f).toFloat(), 0.005f)
        val ultrawide = mvVideoFitRect(containerW = 238, containerH = 100, videoRatio = 3.5f, cropped = false)
        assertEquals(238, ultrawide.width)
        assertEquals(68, ultrawide.height)
        assertEquals(16, ultrawide.top)
    }

    @Test
    @Config(qualifiers = "w300dp-h220dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun narrowLandscapeWindowKeepsPlayAndExitButtonsInsideBounds() {
        host.videos = listOf(FakeMvHost.video(1), FakeMvHost.video(2))
        page(
            comments = sampleComments(),
            seen = true,
            motion = false,
            canPip = true,
        )
        rule.onNodeWithTag("mv.root.wide").assertIsDisplayed()
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val play = rule.onNodeWithTag("mv.playPause").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val grow = rule.onNodeWithTag("mv.growBtn").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("300dp 宽横屏播放键必须完整可见", play.left >= root.left - 1f && play.right <= root.right + 1f)
        assertTrue("300dp 宽横屏最右侧退出/全屏键不能被挤出屏幕", grow.left >= root.left - 1f && grow.right <= root.right + 1f)
        assertTrue("退出键应仍在播放键右侧", grow.left >= play.right - 1f)
    }

    private fun checkRightButtons(width: Int, expected: Int) {
        host.videos = listOf(FakeMvHost.video(1), FakeMvHost.video(2))
        page(comments = sampleComments(), seen = true, motion = false, canPip = true)
        val density = rule.density.density
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals(width.toFloat(), root.width / density, 1f)
        val center = rule.onNodeWithTag("mv.mainControls").fetchSemanticsNode().boundsInRoot
        assertEquals(root.center.x, center.center.x, 1f)
        var edge = center.right
        for (tag in listOf("mv.swapBtn", "mv.pipBtn", "mv.fitBtn", "mv.growBtn")) {
            val bounds = rule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.left >= edge - 1f)
            assertEquals(expected.toFloat(), bounds.width / density, 0.5f)
            edge = bounds.right
        }
        assertTrue(edge <= root.right)
        if (width == 720) rule.onNodeWithContentDescription("收起热评弹幕").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w600dp-h360dp-xhdpi", sdk = [34], application = android.app.Application::class)
    fun wideControls600() = checkRightButtons(600, 40)

    @Test
    @Config(qualifiers = "w641dp-h360dp-xhdpi", sdk = [34], application = android.app.Application::class)
    fun wideControls641() = checkRightButtons(641, 48)

    @Test
    @Config(qualifiers = "w720dp-h360dp-xhdpi", sdk = [34], application = android.app.Application::class)
    fun wideControls720() = checkRightButtons(720, 48)

}
