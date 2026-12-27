package com.trackferry.tv

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.roundToInt

internal enum class StageCover(override val id: String, override val label: String, val side: Float) : StageChoice {
    Original("cover", "原封面", 320f), Vinyl("vinyl", "黑胶", 206f), Pulse("pulse", "律动", 270f),
    Ripple("ripple", "水波", 264f), Print("print", "相纸", 304f), Glass("glass", "玻璃封套", 320f),
}

internal fun spectral(tone: Color, t: Float): Color = lerp(lerp(Teal, tone, .62f), lerp(Accent, shiftHue(tone, 36f), .64f), t)

/** 特效都收在原封面的槽位内。以 Windows 的 380 方形画布为坐标系，唱片给配重多留一点空间。 */
@Composable
internal fun PlayerCover(
    seed: String, bitmap: Bitmap?, tone: Color, modifier: Modifier, radius: Int, glow: Dp,
    style: StageCover, motion: StageMotion, breathe: Boolean? = null,
) {
    if (style == StageCover.Original) {
        val breath = if (breathe != null) rememberBreath(breathe) else null
        GlowCover(seed, bitmap, tone, if (breath == null) modifier else modifier.graphicsLayer {
            scaleX = breath.floatValue
            scaleY = scaleX
        }, radius, glow)
        return
    }
    // 简化时封面保持原有静态构图，音波继续用实时频谱，恢复后沿用同一份运动状态。
    val moving = LocalGlassEffects.current
    val cover = if (moving) motion else remember { StageMotion() }
    val side = if (style == StageCover.Vinyl) 400f else 380f
    val record = if (style == StageCover.Vinyl) remember { VinylBody() } else null
    Box(modifier.graphicsLayer().drawWithCache {
        val halo = Brush.radialGradient(.55f to tone, 1f to Color.Transparent, center = Offset.Zero, radius = side / 2)
        val drawArt = when (style) {
            StageCover.Vinyl -> vinyl(tone, cover, checkNotNull(record).forSize(if (moving) size.minDimension.roundToInt() else 0))
            StageCover.Pulse -> pulse(tone, cover)
            StageCover.Ripple -> ripple(tone, cover)
            else -> null
        }
        val arm = if (style == StageCover.Vinyl) tonearm(cover) else null
        onDrawWithContent {
            cover.observe()
            val factor = size.minDimension / side
            if (factor <= 0f) return@onDrawWithContent
            translate(center.x, center.y) {
                scale(factor, Offset.Zero) {
                    drawCircle(halo, side / 2, Offset.Zero, alpha = .26f + cover.bass * .34f + cover.beat * .12f)
                    drawArt?.invoke(this)
                }
            }
            drawContent()
            if (arm != null) translate(center.x, center.y) {
                scale(factor, Offset.Zero) { arm() }
            }
        }
    }, contentAlignment = Alignment.Center) {
        val art = Modifier.layout { measurable, constraints ->
            val px = (minOf(constraints.maxWidth, constraints.maxHeight) * style.side / side).roundToInt()
            val photo = measurable.measure(Constraints.fixed(px, px))
            layout(px, px) { photo.place(0, 0) }
        }
        when (style) {
            StageCover.Print -> Box(art.graphicsLayer { rotationZ = -4f }.clip(RoundedCornerShape(2)).background(Color(0xFFECE7DE))) {
                FerryCover(seed, bitmap, Modifier.align(Alignment.TopCenter).fillMaxSize().layoutPrint(), 0)
            }
            StageCover.Glass -> FerryCover(seed, bitmap, art.clip(RoundedCornerShape(8)).crystal(cover).graphicsLayer(), 0)
            else -> FerryCover(seed, bitmap, art.graphicsLayer {
                cover.observe()
                if (style == StageCover.Vinyl) rotationZ = cover.angle else {
                    scaleX = 1f + cover.beat * .012f
                    scaleY = scaleX
                }
            }.clip(CircleShape), 0)
        }
    }
}

private fun Modifier.layoutPrint() = layout { measurable, c ->
    val x = c.maxWidth * 12 / 304
    val y = c.maxHeight * 12 / 304
    val photo = measurable.measure(Constraints.fixed(c.maxWidth - 2 * x, c.maxHeight - c.maxHeight * 50 / 304))
    layout(c.maxWidth, c.maxHeight) { photo.place(x, y) }
}

private fun Modifier.crystal(motion: StageMotion) = drawWithCache {
    val d = size.minDimension.coerceAtLeast(1f)
    val dome = Brush.radialGradient(listOf(Color.White.copy(.46f), Color.Transparent), Offset(d * .43f, d * .04f), d * .56f)
    val edge = Brush.linearGradient(listOf(Color.White, Color.White.copy(.12f), Color.Black.copy(.32f), Color.White.copy(.8f)))
    val bevel = Stroke(d * .031f)
    val hair = Stroke(d * .009f)
    onDrawWithContent {
        drawContent()
        motion.observe()
        drawRect(dome, alpha = .8f + motion.energy * .2f)
        drawRoundRect(edge, cornerRadius = CornerRadius(d * .08f), alpha = .72f, style = bevel)
        drawRoundRect(Color.White.copy(.75f), cornerRadius = CornerRadius(d * .08f), style = hair)
    }
}

/** 沟槽与曲目和封面色无关。只保留当前尺寸，4K 的 1080 像素唱片也按原分辨率缓存。 */
private class VinylBody {
    private var side = -1
    private lateinit var disc: DrawScope.() -> Unit

    fun forSize(pixels: Int): DrawScope.() -> Unit {
        if (side != pixels) {
            side = pixels
            disc = vinylBody(pixels)
        }
        return disc
    }
}

private fun vinylBody(pixels: Int): DrawScope.() -> Unit {
    val body = Brush.radialGradient(listOf(Color(0xFF1E1E22), Color(0xFF121215), Color(0xFF08080A)), Offset.Zero, 180f)
    val thin = Stroke(.65f)
    val track = Stroke(2.4f)
    val grooves = FloatArray(26) { .06f + .02f * sin(it * 2.34f) }
    val draw: DrawScope.() -> Unit = {
        drawCircle(body, 180f, Offset.Zero)
        repeat(26) { i -> drawCircle(Color.White.copy(grooves[i]), 109f + i * 2.6f, Offset.Zero, style = thin) }
        drawCircle(Color.Black.copy(.24f), 132f, Offset.Zero, style = track)
        drawCircle(Color.Black.copy(.24f), 157f, Offset.Zero, style = track)
    }
    if (pixels !in 1..1080) return draw
    val disc = ImageBitmap(pixels, pixels)
    val side = pixels.toFloat()
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(disc), Size(side, side)) {
        translate(side / 2, side / 2) { scale(side / 400f, Offset.Zero) { draw() } }
    }
    return { scale(400f / side, Offset.Zero) { drawImage(disc, Offset(-side / 2, -side / 2)) } }
}

private fun vinyl(tone: Color, s: StageMotion, disc: DrawScope.() -> Unit): DrawScope.() -> Unit {
    val sheen = Brush.radialGradient(.3f to Color.Transparent, .75f to spectral(tone, .72f).copy(.21f), 1f to Color.White.copy(.024f), center = Offset.Zero, radius = 180f)
    val rim = Stroke(1.2f)
    val track = Stroke(2.4f)
    return {
        disc()
        repeat(3) { i ->
            val r = 122f + 17f * i
            drawArc(Color.White.copy(.09f), s.angle + 120f * i, 52f, false, Offset(-r, -r), Size(2*r, 2*r), style = rim)
        }
        repeat(2) { i -> drawArc(sheen, -61f + 180f * i, 36f, true, Offset(-178f, -178f), Size(356f, 356f)) }
        drawCircle(Color.White.copy(.24f), 179f, Offset.Zero, style = rim)
        drawCircle(tone.copy(s.beat * .45f), 183f, Offset.Zero, style = track)
    }
}

private fun tonearm(s: StageMotion): DrawScope.() -> Unit {
    val metal = Brush.verticalGradient(listOf(Color(0xFFEEF0F4), Color(0xFFA8ACB4), Color(0xFFDEE0E6)), -162f, 24f)
    val pivot = Offset(167f, -162f)
    val hub = Brush.radialGradient(listOf(Color.White, Color(0xFF848892)), pivot - Offset(4f, 5f), 18f)
    return {
        rotate(-6.88f + 24.8f * s.arm, pivot) {
            val bend = pivot + Offset(0f, 150f)
            val weight = pivot - Offset(0f, 24f)
            drawLine(Color.Black.copy(.3f), weight + Offset(4f, 6f), bend + Offset(4f, 6f), 7f)
            drawLine(metal, weight, bend, 4.4f, StrokeCap.Round)
            drawCircle(Color.DarkGray, 8f, weight)
            drawCircle(Color.Gray, 5f, weight)
            rotate(25.8f, bend) {
                drawLine(metal, bend, bend + Offset(0f, 43f), 4f, StrokeCap.Round)
                drawRoundRect(Color(0xFF3A3C42), bend + Offset(-6f, 38f), Size(12f, 16f), CornerRadius(2f))
                drawRoundRect(Accent, bend + Offset(-4.5f, 50f), Size(9f, 5f), CornerRadius(1f))
            }
        }
        drawCircle(hub, 15f, pivot)
        drawCircle(Color.DarkGray, 5f, pivot)
    }
}

private fun pulse(tone: Color, s: StageMotion): DrawScope.() -> Unit {
    val dirs = Array(90) { i ->
        val rad = (i / 45f - .5f) * PI.toFloat()
        Offset(cos(rad), sin(rad))
    }
    val bands = FloatArray(90) { i -> minOf(i, 90 - i) / 45f }
    val colors = Array(90) { spectral(tone, bands[it]) }
    // 角度从三点钟起算，正好位于相邻两点之间。每个扇区都是该点的原色。
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = android.graphics.Paint.Cap.ROUND
        shader = android.graphics.SweepGradient(0f, 0f,
            IntArray(180) { colors[(23 + it / 2) % 90].toArgb() },
            FloatArray(180) { (it / 2 + it % 2 * .999f) / 90f })
    }
    val points = Array(5) { FloatArray(180) }
    val counts = IntArray(5)
    return {
        rotate(s.time * 3.438f, Offset.Zero) {
            counts.fill(0)
            for (i in dirs.indices) {
                val level = s.band(bands[i]) * 5f
                for (k in 0..4) {
                    val on = (level - k + 1).coerceIn(0f, 1f)
                    if (on < .03f) break
                    val p = dirs[i] * (145f + k * 7.2f)
                    if (on < 1f) {
                        val fall = 1 - k * .11f
                        drawCircle(colors[i], 2.3f * fall, p, alpha = on * fall)
                        break
                    }
                    points[k][counts[k]++] = p.x
                    points[k][counts[k]++] = p.y
                }
            }
            for (k in 0..4) {
                if (counts[k] == 0) continue
                val fall = 1 - k * .11f
                paint.strokeWidth = 2 * if (k == 0) 1.7f else 2.3f * fall
                paint.alpha = ((if (k == 0) .55f + s.beat * .3f else fall) * 255).roundToInt()
                drawContext.canvas.nativeCanvas.drawPoints(points[k], 0, counts[k], paint)
            }
        }
    }
}

private fun ripple(tone: Color, s: StageMotion): DrawScope.() -> Unit {
    val thin = Stroke(1f)
    val widths = Array(16) { Stroke(2.2f - it * .1f) }
    val rim = Brush.linearGradient(listOf(Color.White.copy(.67f), Color.White.copy(.08f), Color.White.copy(.36f)), Offset(-132f,-132f), Offset(132f,132f))
    return {
        for (born in s.ripples) {
            val p = (s.time - born) / 2.6f
            if (p !in 0f..1f) continue
            val r = 186f - (1 - p).pow(2.4f) * 54f
            val alpha = (1 - p).pow(1.6f)
            drawCircle(Color.White.copy(.75f * alpha), r, Offset.Zero, style = widths[(p * 15).toInt()])
            drawCircle(tone.copy(.45f * alpha), r - 5f, Offset.Zero, style = thin)
        }
        drawCircle(Color.White.copy(.18f + s.bass * .25f), 138f, Offset.Zero, style = thin)
        drawCircle(rim, 133f, Offset.Zero, style = thin)
    }
}
