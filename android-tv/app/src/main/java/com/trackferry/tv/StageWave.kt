package com.trackferry.tv

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class StageWave(override val id: String, override val label: String) : StageChoice {
    Ridge("ridge", "山影"), Flow("flow", "流光"), Bars("bars", "柱状"), Blocks("blocks", "电平"),
    Mirror("mirror", "镜像"), Dots("dots", "点阵"), Off("off", "关闭");

    val usesBands get() = this != Ridge && this != Off
}

@Composable
internal fun PlayerWave(
    modifier: Modifier, style: StageWave, playing: Boolean, animate: Boolean, tone: Color,
    motion: StageMotion, originalTone: Color, points: Int = 28,
) {
    val mask = if (style == StageWave.Blocks) remember { LevelMask() } else null
    when (style) {
        StageWave.Off -> return
        StageWave.Ridge -> SpectrumWave(modifier, playing, originalTone, points, animate)
        else -> Box(modifier.graphicsLayer().drawWithCache {
            if (size.isEmpty()) return@drawWithCache onDrawBehind {}
            // 进度条上方原有的 72% 高度。其余的空间留给小鱼，短屏也不侵占歌词。
            val width = size.width.coerceAtLeast(1f)
            val height = (size.height * .72f).coerceAtLeast(1f)
            val draw = when {
                mask != null -> blocks(mask, width, height, density, tone, motion)
                style == StageWave.Flow -> ribbons(width, height, density, tone, motion)
                else -> columns(style, width, height, density, tone, motion)
            }
            onDrawBehind {
                motion.observe()
                draw()
            }
        })
    }
}

private fun columns(style: StageWave, w: Float, h: Float, dp: Float, tone: Color, s: StageMotion): DrawScope.() -> Unit {
    val count = when (style) {
        StageWave.Bars -> (w / dp / 8).toInt().coerceIn(42, 192)
        StageWave.Mirror -> (w / dp / 10).toInt().coerceIn(52, 180)
        else -> (w / dp / 7).toInt().coerceIn(64, 220)
    }
    val step = w / count
    fun colors() = IntArray(count) { spectral(tone, it / (count - 1f)).toArgb() }
    return when (style) {
        StageWave.Mirror -> mirror(count, step, h, dp, colors(), s)
        StageWave.Dots -> dots(count, step, h, colors(), s)
        else -> {
            val colors = Array(count) { spectral(tone, it / (count - 1f)) }
            val bar = minOf(step * .21f, 2.4f * dp)
            val round = CornerRadius(bar)
            val draw: DrawScope.() -> Unit = {
                for (i in 0 until count) {
                    val level = sqrt(s.band(i / (count - 1f)))
                    val y = if (s.energy == 0f) minOf(2 * bar, h) else h * level
                    if (y >= 1f) drawRoundRect(colors[i], Offset(step * (i + .5f) - bar, h - y),
                        Size(2 * bar, y), round, alpha = .38f + .6f * level)
                }
            }
            draw
        }
    }
}

/** 每列一个固定颜色。创建着色器后不再碰像素，亮度和点径随绘制命令送给渲染线程。 */
private fun columnPaint(colors: IntArray, step: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    strokeCap = Paint.Cap.ROUND
    isFilterBitmap = false
    val strip = Bitmap.createBitmap(colors, colors.size, 1, Bitmap.Config.ARGB_8888)
    shader = BitmapShader(strip, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        setLocalMatrix(Matrix().apply { setScale(step, 1f) })
    }
}

private fun mirror(count: Int, step: Float, h: Float, dp: Float, colors: IntArray, s: StageMotion): DrawScope.() -> Unit {
    val radius = minOf(step * .18f, 1.75f * dp)
    val rows = (h / (radius * 5.2f)).toInt().coerceIn(1, 14)
    val pitch = minOf(radius * 2.6f, h / (2 * rows + 1))
    val paint = columnPaint(colors, step)
    val levels = FloatArray(count)
    val points = FloatArray(count * 2)
    return {
        val canvas = drawContext.canvas.nativeCanvas
        for (i in levels.indices) levels[i] = s.band(abs(2 * (i / (count - 1f)) - 1)) * rows
        for (k in -rows..rows) {
            val row = abs(k)
            val fall = 1 - row * .7f / rows
            val alpha = when { k == 0 -> .9f; k < 0 -> fall; else -> fall * .8f }
            val y = h / 2 + k * pitch
            paint.strokeWidth = radius * 2 * (.55f + .45f * fall)
            var n = 0
            for (i in levels.indices) {
                val on = levels[i] - row + 1
                if (on <= .02f) continue
                val x = step * (i + .5f)
                if (on < 1f) {
                    paint.alpha = (255 * alpha * on).roundToInt()
                    canvas.drawPoint(x, y, paint)
                } else {
                    points[n++] = x
                    points[n++] = y
                }
            }
            if (n > 0) {
                paint.alpha = (255 * alpha).roundToInt()
                canvas.drawPoints(points, 0, n, paint)
            }
        }
    }
}

private fun dots(count: Int, step: Float, h: Float, colors: IntArray, s: StageMotion): DrawScope.() -> Unit {
    val dot = minOf(step, h / 8) * .36f
    val paint = columnPaint(colors, step).apply { strokeWidth = dot * 2 }
    val background = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ink.toArgb()
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dot * .64f
    }
    val lit = FloatArray(count * 16)
    val dim = FloatArray(lit.size)
    return {
        val canvas = drawContext.canvas.nativeCanvas
        var n = 0
        var m = 0
        val sweep = s.time * .35f % 1f
        for (i in 0 until count) {
            val x = step * (i + .5f)
            val t = i / (count - 1f)
            val level = s.band(t) * 8
            val shine = (1 - abs(t - sweep) * 9).coerceAtLeast(0f) * .25f * (s.energy * 10).coerceAtMost(1f)
            val start = m
            for (k in 0..7) {
                val on = level - k
                val y = h - h / 8 * (k + .5f)
                when {
                    on <= .04f -> { dim[m++] = x; dim[m++] = y }
                    on >= 1f -> { lit[n++] = x; lit[n++] = y }
                    else -> {
                        paint.alpha = ((.4f + .6f * on) * 255).roundToInt()
                        canvas.drawCircle(x, y, dot * (.55f + .45f * on), paint)
                    }
                }
            }
            // 只有扫光经过的几列需要不同的亮度。其余暗点留到最后一次画。
            if (shine > 0 && m > start) {
                background.alpha = ((.035f + shine) * 255).roundToInt()
                canvas.drawPoints(dim, start, m - start, background)
                m = start
            }
        }
        paint.alpha = 255
        if (n > 0) canvas.drawPoints(lit, 0, n, paint)
        background.alpha = (.035f * 255).roundToInt()
        if (m > 0) canvas.drawPoints(dim, 0, m, background)
    }
}

/** 电平轮廓只跟像素尺寸和密度有关，换歌或封面取色只换画笔。 */
private class LevelMask {
    private var size = Size.Zero
    private var density = 0f
    private lateinit var bitmap: Bitmap

    fun forSize(w: Float, h: Float, dp: Float, count: Int): Bitmap {
        if (size != Size(w, h) || density != dp) {
            size = Size(w, h)
            density = dp
            bitmap = levelMask(count, w / count, h, dp)
        }
        return bitmap
    }
}

private fun levelMask(count: Int, step: Float, h: Float, dp: Float): Bitmap {
    val bw = minOf(11 * dp, step * .65f)
    val bh = h / 9f * .68f
    val corner = minOf(2.2f * dp, bw / 2, bh / 2)
    val mask = createBitmap((count * step).roundToInt(), h.roundToInt(), Bitmap.Config.ALPHA_8)
    val cells = android.graphics.Path()
    for (i in 0 until count) for (k in 0..8) {
        val x = step * (i + .5f) - bw / 2
        val y = h - h / 9 * (k + .5f) - bh / 2
        cells.addRoundRect(x, y, x + bw, y + bh, corner, corner, android.graphics.Path.Direction.CW)
    }
    android.graphics.Canvas(mask).drawPath(cells, Paint(Paint.ANTI_ALIAS_FLAG))
    return mask
}

private fun blocks(cache: LevelMask, w: Float, h: Float, dp: Float, tone: Color, s: StageMotion): DrawScope.() -> Unit {
    val count = (w / dp / 14).toInt().coerceIn(32, 148)
    val step = w / count
    val mask = cache.forSize(w, h, dp, count)
    val colors = IntArray(9) { spectral(tone, .05f + it / 8f * .9f).toArgb() }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val rect = Rect()
    val levels = FloatArray(count)
    val peaks = IntArray(count)
    return {
        val canvas = drawContext.canvas.nativeCanvas
        for (i in levels.indices) {
            val t = i / (count - 1f)
            levels[i] = s.band(t) * 9
            peaks[i] = minOf(8, (s.peak(t) * 9).toInt())
        }
        for (k in colors.indices) {
            val top = (h - h / 9 * (k + 1)).roundToInt()
            val bottom = (h - h / 9 * k).roundToInt()
            var i = 0
            while (i < count) {
                val start = i++
                val on = levels[start] - k
                paint.color = colors[k]
                when {
                    on >= 1 -> while (i < count && levels[i] - k >= 1) i++
                    on > .05f -> paint.alpha = ((.35f + .65f * on) * 255).roundToInt()
                    k > 0 && k == peaks[start] -> {
                        paint.color = android.graphics.Color.WHITE
                        paint.alpha = (.75f * 255).roundToInt()
                        while (i < count && peaks[i] == k && levels[i] - k <= .05f) i++
                    }
                    k == 0 && s.energy == 0f -> { paint.alpha = (.24f * 255).roundToInt(); i = count }
                    else -> continue
                }
                rect.set((step * start).roundToInt(), top, (step * i).roundToInt(), bottom)
                canvas.drawBitmap(mask, rect, rect, paint)
            }
        }
    }
}

private class Ribbon(val speed: Float, val freq: Float, val phase: Float, val scale: Float, val fill: Float, val line: Float, width: Float) {
    val top = Stroke(width)
    val bottom = Stroke(width * .55f)
}

private const val POINTS = 48

/** 与桌面一致的三层谐波。只更新上下两条边的纵坐标，Catmull-Rom 切线连接相邻采样点。 */
private fun ribbons(w: Float, h: Float, dp: Float, tone: Color, s: StageMotion): DrawScope.() -> Unit {
    val layers = arrayOf(
        Ribbon(1.15f, 2.2f, 2.1f, .72f, .14f, .34f, 1.1f * dp),
        Ribbon(-1.55f, 3.1f, 4.4f, .86f, .20f, .56f, 1.5f * dp),
        Ribbon(2.05f, 2.6f, 0f, 1f, .30f, .94f, 2.2f * dp),
    )
    val mid = h * .56f
    val core = Offset(w / 2, mid)
    val glow = Brush.radialGradient(listOf(Color.White, Color.Transparent), core, w * .36f)
    val brush = Brush.horizontalGradient(List(7) { i ->
        spectral(tone, i / 6f).copy(sin(PI * i / 6).toFloat().coerceAtLeast(0f).pow(.85f))
    })
    val envelope = FloatArray(POINTS) { sin(PI * it / (POINTS - 1)).toFloat().coerceAtLeast(0f).pow(1.65f) }
    val spec = FloatArray(POINTS)
    val upper = FloatArray(POINTS)
    val lower = FloatArray(POINTS)
    val edge = Path()
    val fill = Path()
    val dx = w / (POINTS - 1)
    fun curve(path: Path, y: FloatArray, reverse: Boolean) {
        val step = if (reverse) -1 else 1
        var i = if (reverse) POINTS - 1 else 0
        if (reverse) path.lineTo(w, y[i]) else path.moveTo(0f, y[i])
        repeat(POINTS - 1) {
            val j = i + step
            path.cubicTo(dx * (i + step / 3f), y[i] + (y[j] - y[(i - step).coerceIn(0, y.lastIndex)]) / 6,
                dx * (j - step / 3f), y[j] - (y[(j + step).coerceIn(0, y.lastIndex)] - y[i]) / 6, dx * j, y[j])
            i = j
        }
    }
    return draw@{
        drawLine(brush, Offset(0f, mid), Offset(w, mid), dp, alpha = .32f + s.beat * .28f)
        if (s.energy == 0f) return@draw
        val bass = sqrt(s.bass)
        val low = sqrt(s.mean(6, 18))
        val high = sqrt(s.mean(18, 36))
        val treble = sqrt(s.mean(36, 56))
        val energy = sqrt(s.energy)
        // Windows 静音时仍有基础波形。电视没有频谱时连基础振幅也一起落平。
        val half = h * .48f * (1 + s.beat * .24f) * minOf(1f, energy * 5)
        for (i in spec.indices) {
            val t = i / (POINTS - 1f)
            spec[i] = sqrt(s.band(t) * .34f + (s.band(t - .035f) + s.band(t + .035f)) * .23f +
                (s.band(t - .075f) + s.band(t + .075f)) * .10f)
        }
        for (layer in layers) {
            val phase = s.time * layer.speed
            for (i in spec.indices) {
                val f = PI.toFloat() * i / (POINTS - 1) * layer.freq
                val a = sin(f + phase + layer.phase) * (.42f + bass * .58f)
                val b = sin(f * 1.85f - phase * 1.32f + layer.phase * 1.4f) * (.28f + low * .48f)
                val c = cos(f * 2.9f + phase * 1.8f) * (.14f + high * .32f + treble * .18f)
                val amp = envelope[i] * half * layer.scale
                val crest = (a * .52f + b * .32f + c * .16f) * amp * (.38f + energy * .72f)
                val thick = (.12f + spec[i] * .44f + energy * .24f) * amp
                val asym = (b - c) * .26f * thick
                upper[i] = (mid + crest - thick + asym).coerceIn(0f, h)
                lower[i] = (mid + crest * .55f + thick * .82f + asym * .4f).coerceIn(0f, h)
            }
            edge.reset()
            curve(edge, upper, false)
            fill.reset()
            fill.addPath(edge)
            curve(fill, lower, true)
            fill.close()
            drawPath(fill, brush, layer.fill)
            drawPath(edge, brush, layer.line, layer.top)
            edge.reset()
            curve(edge, lower, false)
            drawPath(edge, brush, layer.line * .48f, layer.bottom)
        }
        if (s.beat > .08f) scale(1f, h * .31f / (w * .36f), core) {
            drawCircle(glow, w * .36f, core, .28f * s.beat)
        }
    }
}
