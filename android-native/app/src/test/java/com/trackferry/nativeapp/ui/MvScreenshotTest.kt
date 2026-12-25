package com.trackferry.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.trackferry.nativeapp.data.SandboxRepository
import com.trackferry.nativeapp.design.LocalGlassBlurEnabled
import com.trackferry.nativeapp.design.LocalHazeState
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.model.CommentItem
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.PerformanceTier
import com.trackferry.nativeapp.model.PlaybackSnapshot
import com.trackferry.nativeapp.model.SandboxSimulationState
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.player.FakeMvHost
import com.trackferry.nativeapp.player.MvClock
import com.trackferry.nativeapp.player.MvController
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * MV 播放页离线像素渲染验收测试：
 * 平时跑完所有形态的布局与渲染断言；传入 `-Dtrackferry.mv.screenshots=<目录>` 时同步输出高清 PNG 截图用于人工逐张对照。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [34], application = android.app.Application::class)
class MvScreenshotTest {
    @get:Rule
    val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val host = FakeMvHost()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mv = MvController(host, scope, Dispatchers.Main.immediate)

    @org.junit.Before
    fun manualClock() {
        rule.mainClock.autoAdvance = false
    }

    @After
    fun stop() = scope.cancel()

    private fun outDir(): File? =
        (System.getProperty("trackferry.mv.screenshots") ?: System.getenv("TRACKFERRY_MV_SHOTS"))
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it).apply { mkdirs() } }

    private fun reflectionOutDir(): File? =
        (System.getProperty("trackferry.mv.reflectionShots") ?: System.getenv("TRACKFERRY_MV_REFLECTION_SHOTS"))
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it).apply { mkdirs() } }

    private fun demoTrack() = Track(
        id = "7",
        title = "雾里的灯塔",
        artist = "林渡舟",
        artistId = "a1",
        album = "夜海",
        albumId = "al1",
        durationMs = 90_000L,
        artwork = ArtworkPalette(Color(0xFF1F2752), Color(0xFF2B4659), Color(0xFFF4C95D)),
        sourceKey = "library",
    )

    private fun demoComments(): List<CommentItem> = listOf(
        CommentItem("c1", "渡口的风", "凌晨三点听到这首，窗外真的起雾了。", 130_000, "2017", false),
        CommentItem("c2", "半夏", "前奏一响，整个夏天都回来了", 32_000, "2018", false),
        CommentItem(
            "c3",
            "阿舟",
            "那年我们在码头说好一起出发，后来只有我上了船。船开的时候我一直没回头，怕看见你还站在那里，也怕看见你已经走了。",
            88_000,
            "2019",
            false,
        ),
    )

    private fun savePng(bitmap: Bitmap, fileName: String) {
        val dir = outDir() ?: return
        FileOutputStream(File(dir, fileName)).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
    }

    private fun capture(view: View): Bitmap {
        val w = view.width.coerceAtLeast(1)
        val h = view.height.coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        return bmp
    }

    private fun renderMv(
        preset: ThemePreset = ThemePreset.Night,
        comments: List<CommentItem> = demoComments(),
        showComments: Boolean = true,
        safeInsets: PaddingValues? = null,
        blocked: Boolean = false,
        twoVideos: Boolean = true,
        videoWidth: Int = 1920,
        videoHeight: Int = 1080,
        advanceMs: Long = 1_600L,
        wakeAfterAdvance: Boolean = false,
    ): View {
        host.videos = if (blocked) {
            listOf(FakeMvHost.video(1, video = "hevc", audio = "ac3"), FakeMvHost.video(2, video = "hevc"))
        } else if (twoVideos) {
            listOf(FakeMvHost.video(1, width = videoWidth, height = videoHeight), FakeMvHost.video(2, width = 1280, height = 720))
        } else {
            listOf(FakeMvHost.video(1, width = videoWidth, height = videoHeight))
        }
        lateinit var rootView: View
        rule.setContent {
            rootView = LocalView.current
            TrackFerryTheme(preset) {
                CompositionLocalProvider(
                    LocalHazeState provides null,
                    LocalGlassBlurEnabled provides false,
                    LocalMvPreviewFrame provides { LighthousePreviewFrame() },
                    LocalMvPreviewAmbient provides { LighthouseAmbientGlow() },
                    LocalMvSafeInsetsOverride provides safeInsets,
                    LocalMvMotionOverride provides true,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        MvHostLayer(
                            mv = mv,
                            showComments = showComments,
                            commentsFor = { comments },
                        )
                    }
                }
            }
        }
        rule.runOnIdle {
            mv.open(demoTrack(), 7)
            if (!blocked) {
                host.player.clock = MvClock(atMs = 10_000L, totalMs = 90_000L, loadedMs = 42_000L)
                host.player.listener.onChanged()
                host.player.listener.onFrame()
                mv.check()
            }
        }
        rule.mainClock.advanceTimeBy(maxOf(400L, advanceMs))
        rule.waitForIdle()
        if (wakeAfterAdvance) {
            val target = rule.onNodeWithTag("mv.frame")
            target.performTouchInput { click(Offset(centerX, centerY)) }
            rule.mainClock.advanceTimeBy(700L)
            rule.waitForIdle()
        }
        return rootView
    }

    @Test
    fun render01PortraitDark() {
        val view = renderMv(
            preset = ThemePreset.Night,
            safeInsets = PaddingValues(top = 24.dp, bottom = 16.dp),
            advanceMs = 5_200L,
            wakeAfterAdvance = true,
        )
        rule.onNodeWithTag("mv.topbar").assertIsDisplayed()
        rule.onNodeWithTag("mv.progress").assertIsDisplayed()
        rule.onNodeWithTag("mv.capsule").assertIsDisplayed()
        savePng(rule.runOnIdle { capture(view) }, "01-竖屏.png")
    }

    @Test
    fun render02PortraitLight() {
        val view = renderMv(preset = ThemePreset.Mist, safeInsets = PaddingValues(top = 24.dp, bottom = 16.dp), advanceMs = 5_200L)
        rule.onNodeWithTag("mv.topbar").assertIsDisplayed()
        rule.onNodeWithTag("mv.capsule").assertIsDisplayed()
        savePng(rule.runOnIdle { capture(view) }, "02-浅色竖屏.png")
    }

    @Test
    fun render03PortraitNoComments() {
        val view = renderMv(
            preset = ThemePreset.Night,
            comments = emptyList(),
            safeInsets = PaddingValues(top = 24.dp, bottom = 16.dp),
            advanceMs = 800L,
        )
        rule.onNodeWithTag("mv.portrait.title").assertIsDisplayed()
        assertTrue(rule.onAllNodesWithTag("mv.talkToggle").fetchSemanticsNodes().isEmpty())
        savePng(rule.runOnIdle { capture(view) }, "03-没有热评.png")
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun render04LandscapeControlsVisible() {
        val view = renderMv(preset = ThemePreset.Night, advanceMs = 5_200L, wakeAfterAdvance = true)
        rule.onNodeWithTag("mv.wide.deck").assertIsDisplayed()
        rule.onNodeWithTag("mv.drift").assertIsDisplayed()
        savePng(rule.runOnIdle { capture(view) }, "04-横屏-控件显示.png")
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun render05LandscapeHiddenWithDanmaku() {
        val view = renderMv(preset = ThemePreset.Night, advanceMs = 6_400L)
        assertTrue(rule.onAllNodesWithTag("mv.wide.deck").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("mv.drift").assertIsDisplayed()
        savePng(rule.runOnIdle { capture(view) }, "05-横屏-收起加弹幕.png")
    }

    @Test
    fun render06BlockedPortrait() {
        val view = renderMv(preset = ThemePreset.Night, blocked = true, safeInsets = PaddingValues(top = 24.dp, bottom = 16.dp), advanceMs = 400L)
        rule.onNodeWithText("这里放不了这个 MV").assertIsDisplayed()
        savePng(rule.runOnIdle { capture(view) }, "06-放不了-竖屏.png")
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun render07BlockedLandscape() {
        val view = renderMv(preset = ThemePreset.Night, blocked = true, advanceMs = 400L)
        rule.onNodeWithText("这里放不了这个 MV").assertIsDisplayed()
        savePng(rule.runOnIdle { capture(view) }, "07-放不了-横屏.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun render08SmallScreenPortrait() {
        val view = renderMv(
            preset = ThemePreset.Night,
            safeInsets = PaddingValues(top = 24.dp, bottom = 16.dp),
            advanceMs = 2_200L,
        )
        rule.onNodeWithTag("mv.progress").assertIsDisplayed()
        rule.onNodeWithTag("mv.playPause").assertIsDisplayed()
        rule.onNodeWithTag("mv.capsule").assertIsDisplayed()
        savePng(rule.runOnIdle { capture(view) }, "08-小屏竖屏.png")
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun render09LandscapeWithCutout() {
        val cutout = PaddingValues(start = 44.dp, top = 24.dp, end = 16.dp, bottom = 20.dp)
        val view = renderMv(preset = ThemePreset.Night, safeInsets = cutout, advanceMs = 5_200L, wakeAfterAdvance = true)
        rule.onNodeWithTag("mv.wide.deck").assertIsDisplayed()
        rule.onNodeWithTag("mv.drift").assertIsDisplayed()
        val bmp = rule.runOnIdle { capture(view) }
        // 在副本上标出挖孔与底部手势条示意，便于肉眼核对避让
        val d = rule.density.density
        val c = Canvas(bmp)
        val cutoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(220, 0, 0, 0) }
        c.drawCircle(20f * d, bmp.height / 2f, 12f * d, cutoutPaint)
        val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(110, 244, 201, 93)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        c.drawRect(RectF(0f, 0f, 44f * d, bmp.height.toFloat()), guidePaint)
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(180, 255, 255, 255) }
        c.drawRoundRect(
            RectF(bmp.width * 0.42f, bmp.height - 9f * d, bmp.width * 0.58f, bmp.height - 5f * d),
            3f * d,
            3f * d,
            pillPaint,
        )
        savePng(bmp, "09-带挖孔的横屏.png")
    }

    @Test
    fun render10SideBySideHomeAndMvBrandAlignment() {
        val repo = SandboxRepository()
        val track = demoTrack()
        val output = OutputTarget("local", "本机", "", OutputKind.Local, true)
        var showMv by mutableStateOf(false)
        lateinit var rootView: View
        rule.setContent {
            rootView = LocalView.current
            TrackFerryTheme(ThemePreset.Night) {
                CompositionLocalProvider(
                    LocalHazeState provides null,
                    LocalGlassBlurEnabled provides false,
                    LocalMvPreviewFrame provides { LighthousePreviewFrame() },
                    LocalMvPreviewAmbient provides { LighthouseAmbientGlow() },
                    LocalMvMotionOverride provides true,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        if (!showMv) {
                            HomeScreen(
                                playback = PlaybackSnapshot(
                                    queue = listOf(track),
                                    currentIndex = 0,
                                    isPlaying = false,
                                    positionMs = 10_000L,
                                    durationMs = 90_000L,
                                ),
                                lyrics = repo.getLyrics(repo.library.value.tracks.first().id),
                                comments = demoComments(),
                                spectrum = FloatArray(0),
                                activeOutput = output,
                                simulation = SandboxSimulationState(),
                                performanceTier = PerformanceTier.Low,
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
                            MvHostLayer(mv = mv, showComments = true, commentsFor = { demoComments() })
                        }
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(200L)
        rule.waitForIdle()
        val homeFishBounds = rule.onNodeWithTag("topbar.fish", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val homeBmp = rule.runOnIdle { capture(rootView) }

        host.videos = listOf(FakeMvHost.video(1), FakeMvHost.video(2))
        showMv = true
        rule.runOnIdle {
            mv.open(track, 7)
            host.player.clock = MvClock(atMs = 10_000L, totalMs = 90_000L, loadedMs = 42_000L)
            host.player.listener.onChanged()
            host.player.listener.onFrame()
            mv.check()
        }
        rule.mainClock.advanceTimeBy(4_800L)
        rule.waitForIdle()
        val mvBmp = rule.runOnIdle { capture(rootView) }

        val gap = 24
        val combined = Bitmap.createBitmap(homeBmp.width * 2 + gap, maxOf(homeBmp.height, mvBmp.height), Bitmap.Config.ARGB_8888)
        val c = Canvas(combined)
        c.drawColor(android.graphics.Color.rgb(20, 24, 28))
        c.drawBitmap(homeBmp, 0f, 0f, null)
        c.drawBitmap(mvBmp, (homeBmp.width + gap).toFloat(), 0f, null)
        // 品牌栏顶边和底边水平参考线，一眼看出完全重合
        val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(140, 244, 201, 93)
            strokeWidth = 2f
        }
        c.drawLine(0f, homeFishBounds.top, combined.width.toFloat(), homeFishBounds.top, guide)
        c.drawLine(0f, homeFishBounds.bottom, combined.width.toFloat(), homeFishBounds.bottom, guide)
        savePng(combined, "10-播放页与MV竖屏并排.png")
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun render11BrightLandscape() {
        host.videos = listOf(FakeMvHost.video(1, width = 1920, height = 1080), FakeMvHost.video(2, width = 1280, height = 720))
        lateinit var rootView: View
        rule.setContent {
            rootView = LocalView.current
            TrackFerryTheme(ThemePreset.Night) {
                CompositionLocalProvider(
                    LocalHazeState provides null,
                    LocalGlassBlurEnabled provides false,
                    LocalMvPreviewFrame provides { BrightMistPreviewFrame() },
                    LocalMvPreviewAmbient provides { BrightMistPreviewFrame() },
                    LocalMvMotionOverride provides true,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        MvHostLayer(mv = mv, showComments = true, commentsFor = { demoComments() })
                    }
                }
            }
        }
        rule.runOnIdle {
            mv.open(demoTrack(), 7)
            host.player.clock = MvClock(atMs = 13_000L, totalMs = 40_000L, loadedMs = 26_000L)
            host.player.listener.onChanged()
            host.player.listener.onFrame()
            mv.check()
        }
        rule.mainClock.advanceTimeBy(5_200L)
        rule.waitForIdle()
        rule.onNodeWithTag("mv.frame").performTouchInput { click(Offset(centerX, centerY)) }
        rule.mainClock.advanceTimeBy(700L)
        rule.waitForIdle()
        rule.onNodeWithTag("mv.wide.deck").assertIsDisplayed()
        rule.onNodeWithTag("mv.drift").assertIsDisplayed()
        savePng(rule.runOnIdle { capture(rootView) }, "11-亮画面-横屏.png")
    }

    @Test
    @Config(qualifiers = "w412dp-h844dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun render12VerticalVideoPortrait() {
        val view = renderMv(
            preset = ThemePreset.Night,
            safeInsets = PaddingValues(top = 44.dp, bottom = 34.dp),
            videoWidth = 1080,
            videoHeight = 1920,
            advanceMs = 1_600L,
        )
        rule.onNodeWithTag("mv.topbar").assertIsDisplayed()
        rule.onNodeWithTag("mv.progress").assertIsDisplayed()
        rule.onNodeWithTag("mv.capsule").assertIsDisplayed()
        savePng(rule.runOnIdle { capture(view) }, "12-竖拍视频-竖屏.png")
    }

    private fun renderFixedSampleReflection(
        preset: ThemePreset,
        videoWidth: Int,
        videoHeight: Int,
        fileName: String,
    ) {
        val sampled = fixed48x27SeamSampleBitmap()
        host.videos = listOf(FakeMvHost.video(1, width = videoWidth, height = videoHeight))
        lateinit var rootView: View
        rule.setContent {
            rootView = LocalView.current
            TrackFerryTheme(preset) {
                CompositionLocalProvider(
                    LocalHazeState provides null,
                    LocalGlassBlurEnabled provides false,
                    LocalMvPreviewFrame provides {
                        Image(
                            bitmap = sampled,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize(),
                        )
                    },
                    LocalMvPreviewAmbient provides null,
                    LocalMvPreviewSampledFrame provides sampled,
                    LocalMvSafeInsetsOverride provides PaddingValues(top = 44.dp, bottom = 34.dp),
                    LocalMvMotionOverride provides false,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        MvHostLayer(
                            mv = mv,
                            showComments = false,
                            commentsFor = { emptyList() },
                        )
                    }
                }
            }
        }
        rule.runOnIdle {
            mv.open(demoTrack(), 7)
            host.player.clock = MvClock(atMs = 10_000L, totalMs = 90_000L, loadedMs = 42_000L)
            host.player.listener.onChanged()
            host.player.listener.onFrame()
            mv.check()
        }
        rule.mainClock.advanceTimeBy(400L)
        rule.waitForIdle()

        val frame = rule.onNodeWithTag("mv.frame").fetchSemanticsNode().boundsInRoot
        val bmp = rule.runOnIdle { capture(rootView) }
        reflectionOutDir()?.let { dir ->
            FileOutputStream(File(dir, fileName)).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
        }

        val cx = ((frame.left + frame.right) / 2f).toInt().coerceIn(0, bmp.width - 1)
        val skyY = (frame.top - 4f).toInt().coerceIn(0, bmp.height - 1)
        val waterY = (frame.bottom + 4f).toInt().coerceIn(0, bmp.height - 1)
        val skyPx = bmp.getPixel(cx, skyY)
        val waterPx = bmp.getPixel(cx, waterY)
        val skyR = android.graphics.Color.red(skyPx)
        val skyB = android.graphics.Color.blue(skyPx)
        val waterR = android.graphics.Color.red(waterPx)
        val waterG = android.graphics.Color.green(waterPx)
        assertTrue(
            "$fileName 天空接缝处应呈顶边橙红色，实际 rgb($skyR, ${android.graphics.Color.green(skyPx)}, $skyB)",
            skyR > skyB + 30,
        )
        assertTrue(
            "$fileName 水面接缝处应呈底边翠绿色，实际 rgb($waterR, $waterG, ${android.graphics.Color.blue(waterPx)})",
            waterG > waterR + 30,
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h844dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun render13ReflectionSeamHorizontalDark() {
        renderFixedSampleReflection(ThemePreset.Night, 1920, 1080, "横向-深色.png")
    }

    @Test
    @Config(qualifiers = "w412dp-h844dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun render14ReflectionSeamHorizontalLight() {
        renderFixedSampleReflection(ThemePreset.Mist, 1920, 1080, "横向-浅色.png")
    }

    @Test
    @Config(qualifiers = "w412dp-h844dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun render15ReflectionSeamVerticalDark() {
        renderFixedSampleReflection(ThemePreset.Night, 1080, 1920, "竖拍-深色.png")
    }

    @Test
    @Config(qualifiers = "w412dp-h844dp-xxhdpi", sdk = [34], application = android.app.Application::class)
    fun render16ReflectionSeamVerticalLight() {
        renderFixedSampleReflection(ThemePreset.Mist, 1080, 1920, "竖拍-浅色.png")
    }
}

/** 48×27 固定采样图：顶 3 行珊瑚橙红、底 3 行亮翠绿、中部深蓝/深青并带左右参考竖带，用于核验接缝与比例。 */
private fun fixed48x27SeamSampleBitmap(): ImageBitmap {
    val bmp = Bitmap.createBitmap(48, 27, Bitmap.Config.ARGB_8888)
    for (y in 0 until 27) {
        for (x in 0 until 48) {
            val c = when {
                y <= 2 -> android.graphics.Color.rgb(255, 77, 46)
                y >= 24 -> android.graphics.Color.rgb(24, 224, 160)
                y == 13 -> android.graphics.Color.rgb(244, 201, 93)
                x in 7..10 -> android.graphics.Color.rgb(77, 163, 255)
                x in 37..40 -> android.graphics.Color.rgb(198, 120, 255)
                y < 13 -> android.graphics.Color.rgb(26, 47, 107)
                else -> android.graphics.Color.rgb(18, 64, 74)
            }
            bmp.setPixel(x, y, c)
        }
    }
    return bmp.asImageBitmap()
}

/** 离线渲染用的 16:9 虚构海面灯塔画面（对标网页演示视频），仅测试使用。 */
@Composable
private fun LighthousePreviewFrame() {
    ComposeCanvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val horizon = h * 0.62f
        // 夜空
        drawRect(
            brush = Brush.verticalGradient(
                0.0f to Color(0xFF171E45),
                0.6f to Color(0xFF3E3B6E),
                1.0f to Color(0xFF6B657F),
                startY = 0f,
                endY = horizon,
            ),
            size = Size(w, horizon),
        )
        // 落日辉光
        val sun = Offset(w * 0.67f, horizon - h * 0.08f)
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color(0xFFFFF2C6),
                0.22f to Color(0xFFE5B582).copy(alpha = 0.62f),
                0.6f to Color(0xFF7D5C72).copy(alpha = 0.25f),
                1.0f to Color.Transparent,
                center = sun,
                radius = h * 0.56f,
            ),
            radius = h * 0.56f,
            center = sun,
        )
        // 海面
        drawRect(
            brush = Brush.verticalGradient(
                0.0f to Color(0xFF5A6577),
                0.5f to Color(0xFF283A4E),
                1.0f to Color(0xFF11263B),
                startY = horizon,
                endY = h,
            ),
            topLeft = Offset(0f, horizon),
            size = Size(w, h - horizon),
        )
        // 水面波光横线
        for (i in 0..14) {
            val f = i / 14f
            val y = horizon + 6f + f * (h - horizon - 10f)
            val span = w * (0.10f + 0.14f * kotlin.math.sin(i * 1.1f + 1.2f).toFloat().let { kotlin.math.abs(it) })
            drawLine(
                color = Color(0xFFFFE7B3).copy(alpha = 0.42f * (1f - f * 0.55f)),
                start = Offset(sun.x - span / 2f, y),
                end = Offset(sun.x + span / 2f, y),
                strokeWidth = 2f,
            )
        }
        // 远岸与灯塔剪影
        val island = Path().apply {
            moveTo(0f, horizon)
            quadraticTo(w * 0.14f, horizon - h * 0.13f, w * 0.32f, horizon)
            close()
        }
        drawPath(island, Color(0xFF0E1324))
        val towerX = w * 0.15f
        drawRect(
            color = Color(0xFF0B1020),
            topLeft = Offset(towerX - w * 0.015f, horizon - h * 0.36f),
            size = Size(w * 0.03f, h * 0.32f),
        )
        // 灯塔光束
        val beam = Path().apply {
            moveTo(towerX + w * 0.01f, horizon - h * 0.34f)
            lineTo(w * 0.35f, horizon - h * 0.14f)
            lineTo(w * 0.25f, horizon - h * 0.05f)
            close()
        }
        drawPath(beam, Color.White.copy(alpha = 0.22f))
        drawCircle(Color(0xFFFFF4C2), radius = h * 0.015f, center = Offset(towerX, horizon - h * 0.33f))
        // 前景剪影
        val person = Path().apply {
            moveTo(w * 0.36f, h)
            quadraticTo(w * 0.45f, horizon - h * 0.22f, w * 0.54f, h)
            close()
        }
        drawPath(person, Color(0xFF0C1022))
        drawCircle(Color(0xFF0C1022), radius = h * 0.068f, center = Offset(w * 0.45f, horizon - h * 0.16f))
    }
}

/** 模拟真机低分辨率模糊采样后的柔和氛围光与倒影色场（避开软件渲染 blur 不生效的锐边）。 */
@Composable
private fun LighthouseAmbientGlow() {
    ComposeCanvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drawRect(
            brush = Brush.verticalGradient(
                0.0f to Color(0xFF1F2752),
                0.45f to Color(0xFF423D6B),
                0.70f to Color(0xFF394B5E),
                1.0f to Color(0xFF15273B),
            ),
        )
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color(0xFFE7BA86).copy(alpha = 0.58f),
                0.45f to Color(0xFF836073).copy(alpha = 0.32f),
                1.0f to Color.Transparent,
                center = Offset(w * 0.68f, h * 0.52f),
                radius = maxOf(w, h) * 0.65f,
            ),
            radius = maxOf(w, h) * 0.65f,
            center = Offset(w * 0.68f, h * 0.52f),
        )
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color(0xFF131932).copy(alpha = 0.55f),
                1.0f to Color.Transparent,
                center = Offset(w * 0.35f, h * 0.72f),
                radius = maxOf(w, h) * 0.45f,
            ),
            radius = maxOf(w, h) * 0.45f,
            center = Offset(w * 0.35f, h * 0.72f),
        )
    }
}

/** 模拟极亮白雾画面（对标网页 16-亮画面.png），检验顶部/底部渐暗、字影与无描边弹幕可读性。 */
@Composable
private fun BrightMistPreviewFrame() {
    ComposeCanvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val horizon = h * 0.62f
        drawRect(
            brush = Brush.verticalGradient(
                0.0f to Color(0xFFD8D9DC),
                0.6f to Color(0xFFEAEAE8),
                1.0f to Color(0xFFF3F2EC),
            ),
        )
        val sun = Offset(w * 0.67f, horizon - h * 0.08f)
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color(0xFFFFFCEB),
                0.45f to Color(0xFFF3EFE4),
                1.0f to Color.Transparent,
                center = sun,
                radius = h * 0.56f,
            ),
            radius = h * 0.56f,
            center = sun,
        )
        drawRect(
            brush = Brush.verticalGradient(
                0.0f to Color(0xFFE3E4E2),
                1.0f to Color(0xFFD6D8D9),
                startY = horizon,
                endY = h,
            ),
            topLeft = Offset(0f, horizon),
            size = Size(w, h - horizon),
        )
        val person = Path().apply {
            moveTo(w * 0.38f, h)
            quadraticTo(w * 0.45f, horizon - h * 0.22f, w * 0.52f, h)
            close()
        }
        drawPath(person, Color(0xFFCBCBC8))
        drawCircle(Color(0xFFCBCBC8), radius = h * 0.062f, center = Offset(w * 0.45f, horizon - h * 0.16f))
    }
}
