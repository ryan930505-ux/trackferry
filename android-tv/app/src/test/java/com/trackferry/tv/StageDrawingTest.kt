package com.trackferry.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StageDrawingTest {
    private val stage = StageMotion()
    private val playing = mutableStateOf(false)
    private val signal = FloatArray(Spectrum.BANDS) { if (it < 6) .95f else .38f }

    private fun <T> drawEach(styles: List<T>, draw: @Composable (T, Modifier) -> Unit) {
        val host = StageHost()
        val style = mutableStateOf(styles.first())
        val boundsState = mutableStateOf(1 to 1)
        var rendered: Pair<T, Pair<Int, Int>>? = null
        host.show {
            val (w, h) = boundsState.value
            val current = style.value
            Box(Modifier.requiredSize(w.dp, h.dp).drawBehind {
                rendered = current to (size.width.toInt() to size.height.toInt())
            }) { draw(current, Modifier.fillMaxSize()) }
        }
        val bitmap = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
        val view = host.activity.window.decorView
        fun render() {
            host.advance(3)
            bitmap.eraseColor(0)
            view.draw(Canvas(bitmap))
            assertEquals(style.value to boundsState.value, rendered)
        }
        try {
            for (option in styles) {
                style.value = option
                for (bounds in listOf(1 to 1, 940 to 24, 300 to 300)) {
                    boundsState.value = bounds
                    playing.value = false
                    repeat(90) { stage.advance(null, false, .033f) }
                    render()
                    playing.value = true
                    stage.advance(null, true, .033f)
                    render()
                    repeat(12) { stage.advance(signal, true, .033f) }
                    render()
                    playing.value = false
                    stage.advance(null, false, .033f)
                    render()
                }
            }
            assertTrue(view.isLaidOut)
        } finally {
            host.close()
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test fun hiddenLibraryStopsReadingPositionAndCatchesUpOnReturn() {
        val host = StageHost()
        var reads = 0L
        val player = object : androidx.media3.common.ForwardingPlayer(androidx.media3.exoplayer.ExoPlayer.Builder(host.activity).build()) {
            override fun getCurrentPosition(): Long = ++reads
        }
        val playing = player.snapshot().copy(playing = true)
        host.show { rememberPosition(player, playing, 50) }
        try {
            host.advance()
            assertTrue(reads > 2)
            host.controller.pause().stop()
            host.advance(3)
            val stopped = reads
            host.advance()
            assertEquals(stopped, reads)
            host.controller.restart().start().resume()
            host.advance()
            assertTrue(reads > stopped)
        } finally {
            host.close()
            player.release()
        }
    }

    @Test fun movingFramesDoNotRecomposeOrLoseStateWhenHiddenOrThrottled() {
        val host = StageHost()
        val covered = mutableStateOf(false)
        lateinit var motion: StageMotion
        var compositions = 0
        host.show {
            motion = rememberStageMotion(stageVisible(covered.value), playing = true, vinyl = true)
            androidx.compose.runtime.SideEffect { compositions++ }
            PlayerCover("Lake", null, Teal, Modifier.requiredSize(240.dp), 20, 40.dp, StageCover.Vinyl, motion)
        }
        try {
            host.advance()
            val before = compositions
            val angle = motion.angle
            host.advance()
            assertTrue(motion.angle > angle)
            assertEquals(before, compositions)
            covered.value = true
            host.advance()
            val paused = motion.time
            host.advance()
            assertTrue(paused > 0f)
            assertEquals(paused, motion.time)
            covered.value = false
            host.advance()
            assertTrue(motion.time > paused)
            val original = motion
            repeat(400) { host.motion.frame(40_000_000L) }
            host.advance()
            assertEquals(MotionTier.Reduced, host.motion.tier)
            assertTrue(motion === original && motion.time > paused)
        } finally {
            host.close()
        }
    }

    @Test fun levelMaskSurvivesToneAndSongChangesButFollowsSize() {
        val host = StageHost()
        val tone = mutableStateOf(Teal)
        val width = mutableStateOf(840.dp)
        lateinit var view: android.view.View
        var mask: Bitmap? = null
        host.show {
            view = LocalView.current
            PlayerWave(Modifier.requiredSize(width.value, 92.dp), StageWave.Blocks, true, true, tone.value, stage, Accent)
        }
        try {
            val canvas = object : Canvas(Bitmap.createBitmap(900, 92, Bitmap.Config.ARGB_8888)) {
                override fun drawBitmap(bitmap: Bitmap, src: android.graphics.Rect?, dst: android.graphics.Rect, paint: Paint?) {
                    if (bitmap.config == Bitmap.Config.ALPHA_8) mask = bitmap
                    super.drawBitmap(bitmap, src, dst, paint)
                }
            }
            fun capture(): Bitmap {
                stage.advance(signal, true, .033f)
                host.advance()
                mask = null
                view.draw(canvas)
                return checkNotNull(mask)
            }
            val first = capture()
            tone.value = Accent
            assertTrue(first === capture())
            width.value = 900.dp
            assertEquals(900, capture().width)
        } finally { host.close() }
    }

    @Test fun recordAt4KUsesOneFullResolutionBodyAcrossSongs() {
        val host = StageHost()
        val tone = mutableStateOf(Teal)
        lateinit var view: android.view.View
        val bodies = mutableListOf<Bitmap>()
        host.show {
            view = LocalView.current
            PlayerCover("Lake", null, tone.value, Modifier.requiredSize(1080.dp), 20, 40.dp, StageCover.Vinyl, stage)
        }
        try {
            val canvas = object : Canvas(Bitmap.createBitmap(1080, 1080, Bitmap.Config.ARGB_8888)) {
                override fun drawBitmap(bitmap: Bitmap, left: Float, top: Float, paint: Paint?) {
                    if (bitmap.width == 1080 && bitmap.height == 1080) bodies += bitmap
                    super.drawBitmap(bitmap, left, top, paint)
                }
            }
            for (color in listOf(Teal, Accent)) {
                tone.value = color
                stage.advance(signal, true, .033f)
                host.advance()
                view.draw(canvas)
            }
            assertEquals(2, bodies.size)
            assertTrue(bodies[0] === bodies[1])
        } finally { host.close() }
    }

    @Test fun sweepingLyricsKeepTheEdgeRowsDuringLineChanges() {
        val host = StageHost()
        lateinit var view: android.view.View
        val position = mutableLongStateOf(3100L)
        val index = mutableStateOf(1)
        val lines = List(15) { LyricLine(it * 2000L, "Gypsy, why so quiet? Déjà vu / gypsy $it") }
        host.show {
            view = LocalView.current
            LyricFlow(lines, index.value, position, 0, false, Teal, Modifier.requiredSize(850.dp, 440.dp), 33.sp, 16.dp, .42f)
        }
        try {
            host.advance(40)
            val image = Bitmap.createBitmap(850, 440, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            fun brightest(from: Int, to: Int): Int {
                var high = 0
                for (y in from until to) for (x in 0 until image.width) high = maxOf(high, image.getPixel(x, y) ushr 24)
                return high
            }
            view.draw(canvas)
            val middle = brightest(180, 232)
            val lower = brightest(345, 397)
            val edge = brightest(400, 440)
            assertTrue("$middle / $lower / $edge", middle > lower && lower > edge && edge > 0)
            index.value = 2
            position.longValue = 4200L
            host.advance(7)
            image.eraseColor(0)
            view.draw(canvas)
            assertTrue("滑动时下方的行仍应可见", brightest(345, 425) > 0)
        } finally { host.close() }
    }

    @Test fun wrappedLyricsAndTranslations() {
        val lines = listOf(LyricLine(0, "Prelude"), LyricLine(2000, "One long line that wraps onto the next row\nTranslation"))
        val position = mutableLongStateOf(3100L)
        drawEach(StageLyrics.entries) { style, modifier ->
            LyricFlow(lines, 1, position, 0, false, Teal, modifier, 33.sp, 16.dp, .42f, style)
        }
    }

    @Test fun scenes() = drawEach(StageScene.entries) { style, modifier ->
        PlayerScene(style, null, Teal, playing.value, modifier)
    }

    @Test fun waves() = drawEach(StageWave.entries) { style, modifier ->
        PlayerWave(modifier, style, playing.value, true, Teal, stage, Accent)
    }

    @Test fun covers() = drawEach(StageCover.entries) { style, modifier ->
        PlayerCover("Lake", null, Teal, modifier, 20, 40.dp, style, stage, playing.value)
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun playerSpectrumDiff(style: StageStyle = StageStyle(), calm: Boolean = false, scale: Float = 1f): Pair<Int, Int> {
        Spectrum.clear()
        val brandField = TvBrand::class.java.getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val brandFlow = brandField.get(TvBrand) as kotlinx.coroutines.flow.MutableStateFlow<TvBrandState>
        val savedBrand = brandFlow.value
        val host = StageHost(scale = scale)
        StagePreferences(host.activity).save(style)
        val fake = object : SimpleBasePlayer(Looper.getMainLooper()) {
            private val item = MediaItemData.Builder("song-1")
                .setMediaItem(MediaItem.Builder().setMediaId("song-1").build())
                .setDurationUs(180_000_000L)
                .build()
            override fun getState(): State = State.Builder()
                .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
                .setPlayWhenReady(true, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setPlaybackState(Player.STATE_READY)
                .setPlaylist(listOf(item))
                .setCurrentMediaItemIndex(0)
                .setContentPositionMs(PositionSupplier.getConstant(10_000L))
                .build()
        }
        val session = MediaSession.Builder(host.activity, fake).setId("stage-test-${System.nanoTime()}").build()
        val future = MediaController.Builder(host.activity, session.token).buildAsync()
        while (!future.isDone) shadowOf(Looper.getMainLooper()).idle()
        val controller = future.get()
        try {
            brandFlow.value = TvBrandState(preset = "custom", custom = true, customMark = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888))
            if (calm) ScreenSettings.choose(host.activity, MotionMode.Simple)
            lateinit var composeView: android.view.View
            host.show {
                composeView = LocalView.current
                PlayerScreen(controller, back = {}, libraryChanged = {})
            }
            host.advance(16)
            val root = composeView as ViewRootForTest
            root.measureAndLayoutForTest()
            fun find(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("播放进度") == true) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            val seek = checkNotNull(find(root.semanticsOwner.unmergedRootSemanticsNode)).boundsInRoot
            val top = (seek.top.toInt() - 72).coerceAtLeast(0)
            val bottom = seek.bottom.toInt().coerceAtMost(composeView.height)
            val left = (seek.left.toInt() + 100).coerceAtLeast(0)
            val right = (seek.right.toInt() - 100).coerceAtMost(composeView.width)

            val quiet = Bitmap.createBitmap(composeView.width, composeView.height, Bitmap.Config.ARGB_8888)
            composeView.draw(Canvas(quiet))

            Spectrum.add(1_000_000L, signal)
            Spectrum.playoutUs = 1_000_000L
            host.advance(16)
            val active = Bitmap.createBitmap(composeView.width, composeView.height, Bitmap.Config.ARGB_8888)
            composeView.draw(Canvas(active))

            var lit = 0
            var minY = Int.MAX_VALUE
            var maxY = -1
            for (y in top until bottom) for (x in left until right) {
                if (active.getPixel(x, y) != quiet.getPixel(x, y)) {
                    lit++
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
            return lit to if (maxY >= minY) maxY - minY else 0
        } finally {
            ScreenSettings.choose(host.activity, MotionMode.Auto)
            brandFlow.value = savedBrand
            controller.release()
            session.release()
            host.close()
            Spectrum.clear()
            Spectrum.playoutUs = Long.MIN_VALUE
        }
    }

    @Test fun switchingWavesAfterSlowFramesStillShowsTheSignal() {
        Spectrum.clear()
        val host = StageHost()
        val style = mutableStateOf(StageWave.Ridge)
        lateinit var view: android.view.View
        host.show {
            view = LocalView.current
            val motion = rememberStageMotion(style.value.usesBands, true, false)
            PlayerWave(Modifier.requiredSize(900.dp, 104.dp), style.value, true, true, Teal, motion, Accent)
        }
        fun capture(): Bitmap {
            host.advance(12)
            return Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        try {
            capture()
            repeat(400) { host.motion.frame(40_000_000L) }
            assertEquals(MotionTier.Reduced, host.motion.tier)
            for (tier in listOf(MotionTier.Reduced, MotionTier.Simple, MotionTier.Full)) {
                if (tier == MotionTier.Simple) repeat(120) { host.motion.frame(110_000_000L) }
                if (tier == MotionTier.Full) {
                    host.motion.interrupt(retry = true)
                    repeat(900) { host.motion.frame(16_666_667L) }
                }
                assertEquals(tier, host.motion.tier)
                for (wave in StageWave.entries.filter { it != StageWave.Off }) {
                    Spectrum.clear()
                    style.value = wave
                    host.advance(48)
                    val quiet = capture()
                    Spectrum.add(1_000_000L, signal)
                    Spectrum.playoutUs = 1_000_000L
                    assertTrue("$tier / $wave", !quiet.sameAs(capture()))
                }
            }
        } finally {
            host.close()
            Spectrum.clear()
            Spectrum.playoutUs = Long.MIN_VALUE
        }
    }

    @Test fun defaultRidgeWaveStillRisesWhenCalm() {
        val (lit, span) = playerSpectrumDiff(calm = true)
        assertTrue("calm 为 true 且有频谱时，默认山影应当有起伏（lit=$lit,span=$span）", lit > 500 && span >= 12)
    }

    @Test fun systemOffAndSimpleStillShowTheSignal() {
        val (lit, span) = playerSpectrumDiff(scale = 0f)
        assertTrue("系统动画关闭时，默认山影仍应有起伏（lit=$lit,span=$span）", lit > 500 && span >= 12)
        val (customLit, _) = playerSpectrumDiff(style = StageStyle(wave = StageWave.Bars), calm = true)
        assertTrue("简化时柱状也应有起伏", customLit > 500)
    }
}
