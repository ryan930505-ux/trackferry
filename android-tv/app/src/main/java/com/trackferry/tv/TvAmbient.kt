package com.trackferry.tv

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.sin

/**
 * A blur done in software on a small copy of the cover, so every television gets the same soft
 * light (RenderEffect needs Android 12; many sets are older). Three box passes read as Gaussian.
 */
internal fun softened(src: Bitmap, side: Int = 64, radius: Int = 5): Bitmap {
    val small = Bitmap.createScaledBitmap(src, side, side, true)
    val px = IntArray(side * side)
    small.getPixels(px, 0, side, 0, 0, side, side)
    val tmp = IntArray(px.size)
    repeat(3) {
        box(px, tmp, side, radius, horizontal = true)
        box(tmp, px, side, radius, horizontal = false)
    }
    return Bitmap.createBitmap(px, side, side, Bitmap.Config.ARGB_8888)
}

private fun box(src: IntArray, dst: IntArray, side: Int, r: Int, horizontal: Boolean) {
    val span = r * 2 + 1
    for (line in 0 until side) {
        var a = 0; var red = 0; var g = 0; var b = 0
        fun at(i: Int): Int {
            val c = i.coerceIn(0, side - 1)
            return if (horizontal) src[line * side + c] else src[c * side + line]
        }
        for (i in -r..r) { val p = at(i); a += p ushr 24; red += (p shr 16) and 255; g += (p shr 8) and 255; b += p and 255 }
        for (i in 0 until side) {
            val out = ((a / span) shl 24) or ((red / span) shl 16) or ((g / span) shl 8) or (b / span)
            if (horizontal) dst[line * side + i] = out else dst[i * side + line] = out
            val gone = at(i - r); val come = at(i + r + 1)
            a += (come ushr 24) - (gone ushr 24)
            red += ((come shr 16) and 255) - ((gone shr 16) and 255)
            g += ((come shr 8) and 255) - ((gone shr 8) and 255)
            b += (come and 255) - (gone and 255)
        }
    }
}

private object SoftenedCache {
    private val lock = Any()
    private val entries = LinkedHashMap<Bitmap, ImageBitmap>(12, 0.75f, true)

    fun peek(cover: Bitmap): ImageBitmap? = synchronized(lock) { entries[cover] }

    fun put(cover: Bitmap, image: ImageBitmap) {
        synchronized(lock) {
            entries[cover] = image
            while (entries.size > 8) entries.remove(entries.keys.first())
        }
    }
}

/** The softened cover, worked out off the main thread and cached across focus moves. */
@Composable
internal fun rememberSoftened(cover: Bitmap?): ImageBitmap? {
    var soft by remember { mutableStateOf<Pair<Bitmap?, ImageBitmap?>>(null to null) }
    LaunchedEffect(cover) {
        if (cover == null) { soft = null to null; return@LaunchedEffect }
        SoftenedCache.peek(cover)?.let { cached ->
            soft = cover to cached
            return@LaunchedEffect
        }
        val made = withContext(Dispatchers.Default) {
            runCatching { softened(cover).asImageBitmap() }.getOrNull()
        }
        if (made != null) SoftenedCache.put(cover, made)
        soft = cover to made
    }
    return soft.second
}

/**
 * Keeps the motion from costing smoothness. The moving light and the breathing cover are the only
 * things that redraw every frame; when this television cannot keep up with them (frames slower
 * than about 36 a second for two seconds running) they stop for the rest of the run and the stage
 * stays still. Focus, lyrics and the spectrum keep moving: they are what the viewer acts on.
 */
internal object Motion {
    private const val WINDOW = 120
    private const val SLOW_NS = 28_000_000L
    private const val WARMUP_NS = 4_500_000_000L
    private val state = kotlinx.coroutines.flow.MutableStateFlow(false)
    val calm: kotlinx.coroutines.flow.StateFlow<Boolean> = state
    private var frames = 0
    private var total = 0L
    private var warmUpUntil = 0L

    /** 标记应用冷启动时间，启动前 4.5 秒内的偶发帧抖动不误判为低端机降级。 */
    fun markLaunch() {
        warmUpUntil = System.nanoTime() + WARMUP_NS
    }

    /** One frame drawn [ns] after the one before it. */
    fun frame(ns: Long) {
        if (state.value) return
        if (warmUpUntil != 0L && System.nanoTime() < warmUpUntil) return
        if (ns > 250_000_000L) { frames = 0; total = 0; return } // hidden or paused, not slow
        frames++; total += ns
        if (frames < WINDOW) return
        if (total / frames > SLOW_NS) state.value = true
        frames = 0; total = 0
    }

    internal fun reset() { state.value = false; frames = 0; total = 0; warmUpUntil = 0L }
}

private class CachedStageBrushes {
    var size: Size = Size.Zero
    var color: Color = Color.Unspecified
    var primaryGlow: Brush? = null
    var secondaryGlow: Brush? = null

    fun ensure(size: Size, primary: Color) {
        if (this.size == size && this.color == primary && primaryGlow != null) return
        this.size = size
        this.color = primary
        val secondary = shiftHue(primary, 36f)
        primaryGlow = Brush.radialGradient(
            listOf(primary.copy(alpha = .78f), primary.copy(alpha = .34f), Color.Transparent),
            center = Offset(size.width * .84f, size.height * .05f),
            radius = size.width * .88f,
        )
        secondaryGlow = Brush.radialGradient(
            listOf(secondary.copy(alpha = .50f), secondary.copy(alpha = .18f), Color.Transparent),
            center = Offset(size.width * .16f, size.height * .96f),
            radius = size.width * .84f,
        )
    }
}

/**
 * 整屏双色电影舞台背景（全分辨率原生 GPU 矢量渐变，无限清晰、零拉伸色带）：
 * - 颜色过渡、模糊封面淡入淡出与漂移全部在绘制阶段读取，运行期间 0 Composable 重组；
 * - 固定左右/底部文字安全暗幕按尺寸缓存，双色光晕仅在色值变化时更新；
 * - 未播歌时彻底停掉 60fps 空转循环，播歌时按 ~24fps 优雅推进慢速漂移光影。
 */
@Composable
internal fun AmbientStage(cover: Bitmap?, tone: Color, playing: Boolean, modifier: Modifier = Modifier, focus: Offset = Offset(.30f, .40f)) {
    val soft = rememberSoftened(cover)
    val rich = remember(tone) { enrichStageTone(tone) }
    val calm by Motion.calm.collectAsState()
    val washState = animateColorAsState(rich, if (calm) androidx.compose.animation.core.snap() else tween(520), label = "stage tone")

    val driftState = remember { mutableFloatStateOf(0f) }
    val pulseState = remember { mutableFloatStateOf(0f) }

    val prevSoft = remember { mutableStateOf<ImageBitmap?>(null) }
    val currSoft = remember { mutableStateOf<ImageBitmap?>(null) }
    val softFade = remember { Animatable(1f) }
    LaunchedEffect(soft, calm) {
        if (currSoft.value === soft) return@LaunchedEffect
        if ((currSoft.value == null && soft == null) || calm) {
            prevSoft.value = null
            currSoft.value = soft
            softFade.snapTo(1f)
            return@LaunchedEffect
        }
        prevSoft.value = currSoft.value
        currSoft.value = soft
        softFade.snapTo(0f)
        softFade.animateTo(1f, tween(700))
        prevSoft.value = null
    }

    // 仅在正在播放且未降级时运行漂移与低音呼吸，空闲浏览零后台帧开销
    LaunchedEffect(playing, calm) {
        if (calm || !playing) {
            pulseState.floatValue = 0f
            return@LaunchedEffect
        }
        val frame = FloatArray(Spectrum.BANDS)
        var last = 0L
        var lastEmit = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val step = now - last
                    Motion.frame(step)
                    if (now - lastEmit >= 40_000_000L) {
                        val dt = minOf(now - lastEmit, 80_000_000L) / 1e9f
                        driftState.floatValue += dt
                        val low = if (Spectrum.now(frame)) (frame[0] + frame[1] + frame[2] + frame[3]) / 4f else 0f
                        val p = pulseState.floatValue
                        pulseState.floatValue = p + (low - p) * if (low > p) .38f else .10f
                        lastEmit = now
                    }
                } else {
                    lastEmit = now
                }
                last = now
            }
        }
    }

    val glowCache = remember { CachedStageBrushes() }
    Box(
        modifier.fillMaxSize().drawWithCache {
            val leftScrim = Brush.horizontalGradient(
                listOf(StageVoid.copy(alpha = .72f), StageVoid.copy(alpha = .32f), Color.Transparent),
                endX = size.width * .58f,
            )
            val bottomScrim = Brush.verticalGradient(
                listOf(Color.Transparent, StageVoid.copy(alpha = .36f), StageVoid.copy(alpha = .60f)),
                startY = size.height * .55f,
            )
            onDrawBehind {
                drawRect(StageVoid)
                val drift = driftState.floatValue
                val sf = softFade.value
                val ps = prevSoft.value
                val cs = currSoft.value
                if (sf < 1f && ps != null) flow(ps, drift, alpha = .38f * (1f - sf))
                if (cs != null) flow(cs, drift, alpha = .38f * sf)

                val wash = washState.value
                glowCache.ensure(size, wash)
                glowCache.primaryGlow?.let { drawRect(it) }
                glowCache.secondaryGlow?.let { drawRect(it) }

                val pulse = pulseState.floatValue
                if (pulse > 0.02f) {
                    val light = Offset(size.width * focus.x, size.height * focus.y)
                    val radius = size.width * (.44f + .05f * pulse)
                    drawCircle(
                        Brush.radialGradient(listOf(wash.copy(alpha = .20f * pulse), Color.Transparent), light, radius),
                        radius = radius,
                        center = light,
                    )
                }

                drawRect(leftScrim)
                drawRect(bottomScrim)
            }
        },
    )
}

/** Two copies of the soft cover, large and turning slowly against each other. */
private fun DrawScope.flow(image: ImageBitmap, t: Float, alpha: Float = 1f) {
    val side = max(size.width, size.height) * 1.55f
    fun layer(angle: Float, dx: Float, dy: Float, zoom: Float, layerAlpha: Float) {
        val at = Offset(center.x + dx * size.width - side / 2, center.y + dy * size.height - side / 2)
        rotate(angle, center) {
            scale(zoom, center) {
                drawImage(image, IntOffset.Zero, IntSize(image.width, image.height),
                    IntOffset(at.x.toInt(), at.y.toInt()), IntSize(side.toInt(), side.toInt()), alpha = layerAlpha * alpha)
            }
        }
    }
    layer(t * 2.4f, .06f * sin(t * .07f), .05f * sin(t * .05f + 1f), 1.0f + .06f * sin(t * .09f), 1f)
    layer(-t * 3.1f + 140f, -.10f + .07f * sin(t * .06f + 2f), .08f * sin(t * .08f), 1.15f, .55f)
}

/** A cover lifted off the stage: a coloured glow beneath it, a fine light rim. */
@Composable
internal fun GlowCover(seed: String, bitmap: Bitmap?, tone: Color, modifier: Modifier, radius: Int = 18, glow: Dp = 34.dp) {
    Box(modifier.drawBehind {
        val spread = glow.toPx()
        drawRoundRect(Brush.radialGradient(listOf(tone.copy(alpha = .55f), tone.copy(alpha = .18f), Color.Transparent),
            Offset(size.width / 2, size.height * .58f), max(size.width, size.height) * .5f + spread),
            Offset(-spread, -spread * .6f), Size(size.width + spread * 2, size.height + spread * 2.2f))
        // A soft shadow falling below, made of gradient so it has no edge.
        drawOval(Brush.radialGradient(listOf(Color.Black.copy(alpha = .28f), Color.Transparent),
            Offset(size.width / 2, size.height * .96f), size.width * .55f),
            Offset(-size.width * .05f, size.height * .72f), Size(size.width * 1.1f, size.height * .5f))
    }) {
        FerryCover(seed, bitmap, Modifier.fillMaxSize(), radius)
    }
}

/** A small warm light that breathes with the low end of what is heard; a still dot when nothing plays. */
@Composable
internal fun BassDot(modifier: Modifier, playing: Boolean) {
    val level = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        val frame = FloatArray(Spectrum.BANDS)
        while (playing || level.floatValue > .01f) {
            withFrameNanos { }
            val low = if (playing && Spectrum.now(frame)) (frame[0] + frame[1] + frame[2]) / 3f else 0f
            level.floatValue += (low - level.floatValue) * if (low > level.floatValue) .4f else .08f
        }
        level.floatValue = 0f
    }
    Canvas(modifier) {
        val l = level.floatValue
        val r = size.minDimension / 2
        drawCircle(Brush.radialGradient(listOf(Accent.copy(alpha = .30f + .45f * l), Color.Transparent), center, r * (1.0f + .9f * l)), r * (1.0f + .9f * l))
        drawCircle(if (playing) Accent else Muted, r * .34f)
    }
}
