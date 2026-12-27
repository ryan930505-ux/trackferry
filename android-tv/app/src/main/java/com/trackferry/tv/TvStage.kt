package com.trackferry.tv

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text

internal enum class TvGlyph {
    Back, Play, Pause, Previous, Next, Shuffle, Repeat, RepeatOne, Order, Volume,
    Queue, Favorite, Home, Discover, Search, Profile, Add, Lyrics, Lock, Settings,
    About, Close, Talk, Speaker, Screen, Download,
    Folder, FolderTree, Chart, Library, Globe, Filter, Sort, SaveList, ChevronLeft, ChevronRight, ChevronUp, More, Film, Back10, Ahead10, Swap,
}

/** 只有图标的按钮。[main] 是播放键：和网页一样没有底，靠图标大一圈；记号同 [lightMark]。 */
@Composable
internal fun GlyphButton(label: String, glyph: TvGlyph, modifier: Modifier = Modifier, size: Dp = 38.dp, main: Boolean = false,
                         selected: Boolean = false, enabled: Boolean = true, icon: Dp = if (main) size * .62f else if (size >= 44.dp) 23.dp else 18.dp, onClick: () -> Unit) {
    val (focused, light) = rememberFocusLight()
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .tapToClick(enabled = enabled, onClick = onClick)
            .requiredSize(size.forTouch(LocalCarFrame.current))
            .onFocusChanged { light(it.isFocused) }
            .semantics { contentDescription = label }
            .lightMark(focused, enabled = enabled, inset = size * .2f),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = clearSurfaceColors(),
        border = clearSurfaceBorder(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .95f),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val tint = when {
                !enabled -> Ink.copy(alpha = if (focused) .5f else .26f)
                selected -> Accent
                focused || main -> Ink
                else -> Ink.copy(alpha = .72f)
            }
            StageIcon(glyph, Modifier.size(icon), tint)
        }
    }
}

/**
 * 统一 24×24 光学网格的 SVG 级精致矢量图标（全圆头、全圆拐角，视觉对齐 Lucide / SF Symbols）。
 */
@Composable
internal fun StageIcon(glyph: TvGlyph, modifier: Modifier = Modifier, color: Color = Ink) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val stroke = Stroke(width = 1.75f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val thinStroke = Stroke(width = 1.55f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)

        fun path(vararg points: Float, close: Boolean = false, filled: Boolean = false, s: Stroke = stroke) {
            val p = Path().apply {
                moveTo(points[0] * u, points[1] * u)
                for (i in 2 until points.size step 2) lineTo(points[i] * u, points[i + 1] * u)
                if (close) close()
            }
            if (filled) drawPath(p, color) else drawPath(p, color, style = s)
        }
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, s: Stroke = stroke) =
            drawLine(color, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), strokeWidth = s.width, cap = StrokeCap.Round)
        fun circle(x: Float, y: Float, r: Float, fill: Boolean = false, s: Stroke = thinStroke) {
            if (fill) drawCircle(color, r * u, Offset(x * u, y * u))
            else drawCircle(color, r * u, Offset(x * u, y * u), style = s)
        }
        fun roundRect(x: Float, y: Float, w: Float, h: Float, r: Float, fill: Boolean = false, s: Stroke = stroke) {
            if (fill) drawRoundRect(color, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u))
            else drawRoundRect(color, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u), style = s)
        }

        when (glyph) {
            TvGlyph.Play -> drawPath(Path().apply {
                moveTo(8.1f * u, 6.72f * u)
                cubicTo(8.1f * u, 5.46f * u, 9.48f * u, 4.68f * u, 10.56f * u, 5.34f * u)
                lineTo(19.22f * u, 10.62f * u)
                cubicTo(20.26f * u, 11.25f * u, 20.26f * u, 12.75f * u, 19.22f * u, 13.38f * u)
                lineTo(10.56f * u, 18.66f * u)
                cubicTo(9.48f * u, 19.32f * u, 8.1f * u, 18.54f * u, 8.1f * u, 17.28f * u)
                close()
            }, color)

            TvGlyph.Pause -> {
                roundRect(6.2f, 4.8f, 4.1f, 14.4f, 1.4f, fill = true)
                roundRect(13.7f, 4.8f, 4.1f, 14.4f, 1.4f, fill = true)
            }

            TvGlyph.Previous -> {
                roundRect(5.2f, 6.2f, 2.1f, 11.6f, 1.05f, fill = true)
                drawPath(Path().apply {
                    moveTo(18.6f * u, 7.65f * u)
                    cubicTo(18.6f * u, 6.52f * u, 17.36f * u, 5.84f * u, 16.40f * u, 6.44f * u)
                    lineTo(9.78f * u, 10.79f * u)
                    cubicTo(8.92f * u, 11.35f * u, 8.92f * u, 12.65f * u, 9.78f * u, 13.21f * u)
                    lineTo(16.40f * u, 17.56f * u)
                    cubicTo(17.36f * u, 18.16f * u, 18.6f * u, 17.48f * u, 18.6f * u, 16.35f * u)
                    close()
                }, color)
            }

            TvGlyph.Next -> {
                drawPath(Path().apply {
                    moveTo(5.4f * u, 7.65f * u)
                    cubicTo(5.4f * u, 6.52f * u, 6.64f * u, 5.84f * u, 7.60f * u, 6.44f * u)
                    lineTo(14.22f * u, 10.79f * u)
                    cubicTo(15.08f * u, 11.35f * u, 15.08f * u, 12.65f * u, 14.22f * u, 13.21f * u)
                    lineTo(7.60f * u, 17.56f * u)
                    cubicTo(6.64f * u, 18.16f * u, 5.4f * u, 17.48f * u, 5.4f * u, 16.35f * u)
                    close()
                }, color)
                roundRect(16.7f, 6.2f, 2.1f, 11.6f, 1.05f, fill = true)
            }

            TvGlyph.Back, TvGlyph.ChevronLeft -> path(15f, 5.5f, 8.5f, 12f, 15f, 18.5f)
            TvGlyph.ChevronRight -> path(9f, 5.5f, 15.5f, 12f, 9f, 18.5f)
            TvGlyph.ChevronUp -> path(5.5f, 15f, 12f, 8.5f, 18.5f, 15f)

            TvGlyph.Shuffle -> {
                drawPath(Path().apply {
                    moveTo(3.5f * u, 7f * u)
                    lineTo(7.2f * u, 7f * u)
                    cubicTo(10.5f * u, 7f * u, 13.2f * u, 17f * u, 16.8f * u, 17f * u)
                    lineTo(20.5f * u, 17f * u)
                }, color, style = stroke)
                drawPath(Path().apply {
                    moveTo(3.5f * u, 17f * u)
                    lineTo(7.2f * u, 17f * u)
                    cubicTo(10.5f * u, 17f * u, 13.2f * u, 7f * u, 16.8f * u, 7f * u)
                    lineTo(20.5f * u, 7f * u)
                }, color, style = stroke)
                path(18f, 4.5f, 20.8f, 7f, 18f, 9.5f)
                path(18f, 14.5f, 20.8f, 17f, 18f, 19.5f)
            }

            TvGlyph.Repeat, TvGlyph.RepeatOne -> {
                drawPath(Path().apply {
                    moveTo(4f * u, 10.5f * u)
                    lineTo(4f * u, 8.5f * u)
                    quadraticTo(4f * u, 6f * u, 6.5f * u, 6f * u)
                    lineTo(19.5f * u, 6f * u)
                }, color, style = stroke)
                path(17f, 3.5f, 19.8f, 6f, 17f, 8.5f)
                drawPath(Path().apply {
                    moveTo(20f * u, 13.5f * u)
                    lineTo(20f * u, 15.5f * u)
                    quadraticTo(20f * u, 18f * u, 17.5f * u, 18f * u)
                    lineTo(4.5f * u, 18f * u)
                }, color, style = stroke)
                path(7f, 15.5f, 4.2f, 18f, 7f, 20.5f)
                if (glyph == TvGlyph.RepeatOne) {
                    path(11f, 10.4f, 12.2f, 9.4f, 12.2f, 14.6f, s = thinStroke)
                    line(11f, 14.6f, 13.4f, 14.6f, s = thinStroke)
                }
            }

            TvGlyph.Order -> {
                line(3.5f, 7f, 14.5f, 7f)
                line(3.5f, 12f, 20f, 12f)
                path(17f, 9f, 20.2f, 12f, 17f, 15f)
                line(3.5f, 17f, 14.5f, 17f)
            }

            TvGlyph.Volume -> {
                path(3.5f, 9.5f, 7.2f, 9.5f, 11.8f, 5.5f, 11.8f, 18.5f, 7.2f, 14.5f, 3.5f, 14.5f, close = true)
                drawPath(Path().apply {
                    moveTo(15.4f * u, 8.8f * u)
                    quadraticTo(17.5f * u, 12f * u, 15.4f * u, 15.2f * u)
                }, color, style = stroke)
                drawPath(Path().apply {
                    moveTo(18.5f * u, 6.2f * u)
                    quadraticTo(21.5f * u, 12f * u, 18.5f * u, 17.8f * u)
                }, color, style = stroke)
            }

            TvGlyph.Queue -> {
                line(3.5f, 6f, 19.5f, 6f)
                line(3.5f, 11.5f, 13f, 11.5f)
                line(3.5f, 17f, 10.5f, 17f)
                path(16.5f, 17.5f, 16.5f, 10.5f, 20.8f, 12f)
                circle(14.7f, 17.8f, 2f, fill = true)
            }

            TvGlyph.Favorite -> drawPath(Path().apply {
                moveTo(12f * u, 20f * u)
                cubicTo(7.8f * u, 16.4f * u, 3f * u, 12.6f * u, 3f * u, 8.4f * u)
                cubicTo(3f * u, 5.4f * u, 5.3f * u, 3.6f * u, 7.9f * u, 3.6f * u)
                cubicTo(9.6f * u, 3.6f * u, 11.1f * u, 4.5f * u, 12f * u, 5.9f * u)
                cubicTo(12.9f * u, 4.5f * u, 14.4f * u, 3.6f * u, 16.1f * u, 3.6f * u)
                cubicTo(18.7f * u, 3.6f * u, 21f * u, 5.4f * u, 21f * u, 8.4f * u)
                cubicTo(21f * u, 12.6f * u, 16.2f * u, 16.4f * u, 12f * u, 20f * u)
                close()
            }, color, style = stroke)

            TvGlyph.Home -> {
                path(3.5f, 10.8f, 12f, 3.8f, 20.5f, 10.8f)
                drawPath(Path().apply {
                    moveTo(5.8f * u, 9.8f * u)
                    lineTo(5.8f * u, 18.2f * u)
                    quadraticTo(5.8f * u, 20f * u, 7.6f * u, 20f * u)
                    lineTo(16.4f * u, 20f * u)
                    quadraticTo(18.2f * u, 20f * u, 18.2f * u, 18.2f * u)
                    lineTo(18.2f * u, 9.8f * u)
                }, color, style = stroke)
                line(10f, 20f, 10f, 14.5f)
                line(14f, 20f, 14f, 14.5f)
                line(10f, 14.5f, 14f, 14.5f)
            }

            TvGlyph.Folder -> drawPath(Path().apply {
                moveTo(3.2f * u, 7.2f * u)
                quadraticTo(3.2f * u, 5.2f * u, 5.2f * u, 5.2f * u)
                lineTo(9.4f * u, 5.2f * u)
                lineTo(11.4f * u, 7.5f * u)
                lineTo(18.8f * u, 7.5f * u)
                quadraticTo(20.8f * u, 7.5f * u, 20.8f * u, 9.5f * u)
                lineTo(20.8f * u, 17.2f * u)
                quadraticTo(20.8f * u, 19.2f * u, 18.8f * u, 19.2f * u)
                lineTo(5.2f * u, 19.2f * u)
                quadraticTo(3.2f * u, 19.2f * u, 3.2f * u, 17.2f * u)
                close()
            }, color, style = stroke)

            TvGlyph.FolderTree -> {
                drawPath(Path().apply {
                    moveTo(3f * u, 8.2f * u)
                    quadraticTo(3f * u, 6.8f * u, 4.4f * u, 6.8f * u)
                    lineTo(8.4f * u, 6.8f * u)
                    lineTo(10.1f * u, 8.8f * u)
                    lineTo(17.6f * u, 8.8f * u)
                    quadraticTo(19f * u, 8.8f * u, 19f * u, 10.2f * u)
                    lineTo(19f * u, 17.8f * u)
                    quadraticTo(19f * u, 19.2f * u, 17.6f * u, 19.2f * u)
                    lineTo(4.4f * u, 19.2f * u)
                    quadraticTo(3f * u, 19.2f * u, 3f * u, 17.8f * u)
                    close()
                }, color, style = stroke)
                drawPath(Path().apply {
                    moveTo(6.5f * u, 4.4f * u)
                    lineTo(11f * u, 4.4f * u)
                    lineTo(12.6f * u, 6.2f * u)
                    lineTo(19.8f * u, 6.2f * u)
                    quadraticTo(21.2f * u, 6.2f * u, 21.2f * u, 7.6f * u)
                    lineTo(21.2f * u, 15.6f * u)
                }, color.copy(alpha = color.alpha * 0.72f), style = thinStroke)
            }

            TvGlyph.Chart -> {
                roundRect(4f, 12.2f, 3.6f, 7.6f, 1.3f, fill = false)
                roundRect(10.2f, 5.2f, 3.6f, 14.6f, 1.3f, fill = false)
                roundRect(16.4f, 9.2f, 3.6f, 10.6f, 1.3f, fill = false)
            }

            TvGlyph.Library -> {
                circle(12f, 12f, 8.6f, s = stroke)
                circle(12f, 12f, 2.7f, s = thinStroke)
                drawPath(Path().apply {
                    moveTo(7.2f * u, 12f * u)
                    quadraticTo(7.4f * u, 8.6f * u, 10.2f * u, 7.5f * u)
                }, color, style = thinStroke)
            }

            TvGlyph.Globe -> {
                circle(12f, 12f, 8.6f, s = stroke)
                line(3.6f, 12f, 20.4f, 12f, s = thinStroke)
                drawPath(Path().apply {
                    moveTo(12f * u, 3.4f * u)
                    cubicTo(8.2f * u, 7.5f * u, 8.2f * u, 16.5f * u, 12f * u, 20.6f * u)
                    cubicTo(15.8f * u, 16.5f * u, 15.8f * u, 7.5f * u, 12f * u, 3.4f * u)
                }, color, style = thinStroke)
            }

            TvGlyph.Filter -> {
                line(4f, 6.8f, 20f, 6.8f)
                line(6.8f, 12f, 17.2f, 12f)
                line(10f, 17.2f, 14f, 17.2f)
            }

            TvGlyph.Sort -> {
                line(8f, 5.5f, 8f, 18.5f)
                path(5f, 8.5f, 8f, 5.2f, 11f, 8.5f)
                line(16f, 5.5f, 16f, 18.5f)
                path(13f, 15.5f, 16f, 18.8f, 19f, 15.5f)
            }

            TvGlyph.SaveList, TvGlyph.Add -> {
                line(4f, 6.5f, 19f, 6.5f)
                line(4f, 12f, 12f, 12f)
                line(4f, 17.5f, 10.5f, 17.5f)
                line(17f, 11.5f, 17f, 20.5f)
                line(12.5f, 16f, 21.5f, 16f)
            }

            TvGlyph.Discover -> {
                circle(12f, 12f, 8.8f, s = stroke)
                path(8.5f, 15.5f, 10.2f, 10.2f, 15.5f, 8.5f, 13.8f, 13.8f, close = true, s = thinStroke)
            }

            TvGlyph.Search -> {
                circle(10.5f, 10.5f, 6.5f, s = stroke)
                line(15.3f, 15.3f, 20.5f, 20.5f)
            }

            TvGlyph.Profile -> {
                circle(12f, 7.5f, 3.8f, s = stroke)
                drawPath(Path().apply {
                    moveTo(4.5f * u, 20.2f * u)
                    cubicTo(5.2f * u, 15.8f * u, 8.2f * u, 14f * u, 12f * u, 14f * u)
                    cubicTo(15.8f * u, 14f * u, 18.8f * u, 15.8f * u, 19.5f * u, 20.2f * u)
                }, color, style = stroke)
            }

            TvGlyph.Lyrics -> {
                line(4.5f, 6f, 16.5f, 6f)
                line(4.5f, 10.5f, 19.5f, 10.5f)
                line(4.5f, 15f, 13.5f, 15f)
                line(4.5f, 19.2f, 16.5f, 19.2f)
            }

            TvGlyph.Lock -> {
                drawPath(Path().apply {
                    moveTo(7.5f * u, 10.5f * u)
                    lineTo(7.5f * u, 7.8f * u)
                    cubicTo(7.5f * u, 5f * u, 9.5f * u, 3.8f * u, 12f * u, 3.8f * u)
                    cubicTo(14.5f * u, 3.8f * u, 16.5f * u, 5f * u, 16.5f * u, 7.8f * u)
                    lineTo(16.5f * u, 10.5f * u)
                }, color, style = stroke)
                roundRect(5f, 10.5f, 14f, 9.8f, 2.5f)
                line(12f, 14.2f, 12f, 16.8f)
            }

            TvGlyph.Settings -> {
                line(3.5f, 6.5f, 20.5f, 6.5f)
                line(3.5f, 12f, 20.5f, 12f)
                line(3.5f, 17.5f, 20.5f, 17.5f)
                circle(9f, 6.5f, 2.1f, fill = true)
                circle(15.2f, 12f, 2.1f, fill = true)
                circle(9.5f, 17.5f, 2.1f, fill = true)
            }

            TvGlyph.About -> {
                circle(12f, 12f, 8.8f, s = stroke)
                circle(12f, 8.2f, 1.1f, fill = true)
                line(12f, 11.6f, 12f, 16.6f)
            }

            TvGlyph.Close -> {
                line(6.2f, 6.2f, 17.8f, 17.8f)
                line(17.8f, 6.2f, 6.2f, 17.8f)
            }

            TvGlyph.Speaker -> {
                roundRect(5.5f, 3.2f, 13f, 17.6f, 2.8f)
                circle(12f, 14.3f, 3.2f, s = thinStroke)
                circle(12f, 7.4f, 1.2f, fill = true)
            }

            TvGlyph.Screen -> {
                roundRect(3.2f, 4.5f, 17.6f, 11.5f, 2.2f)
                line(12f, 16f, 12f, 19.6f)
                line(8f, 19.6f, 16f, 19.6f)
            }

            TvGlyph.Download -> {
                line(12f, 4f, 12f, 15.2f)
                path(7.5f, 11f, 12f, 15.5f, 16.5f, 11f)
                line(4.5f, 19.6f, 19.5f, 19.6f)
            }

            TvGlyph.More -> {
                circle(5.5f, 12f, 1.55f, fill = true)
                circle(12f, 12f, 1.55f, fill = true)
                circle(18.5f, 12f, 1.55f, fill = true)
            }

            TvGlyph.Film -> {
                roundRect(3.4f, 5.4f, 17.2f, 13.2f, 2.6f)
                path(10.2f, 9.2f, 14.8f, 12f, 10.2f, 14.8f, close = true)
            }

            TvGlyph.Back10, TvGlyph.Ahead10 -> {
                // 绕一圈的箭头，中间写着 10；往前跳的是往后跳的镜像
                val ahead = glyph == TvGlyph.Ahead10
                fun x(v: Float) = if (ahead) 24f - v else v
                drawArc(color, if (ahead) 0f else 180f, if (ahead) 317f else -317f, false, Offset(3f * u, 3f * u), Size(18f * u, 18f * u), style = thinStroke)
                path(x(5.42f), 5.86f, x(3f), 8f, s = thinStroke)
                path(x(3f), 3.2f, x(3f), 8f, x(7.8f), 8f, s = thinStroke)
                val digit = Stroke(1.35f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
                path(8.4f, 10.4f, 9.7f, 9.5f, 9.7f, 14.7f, s = digit)
                roundRect(11.9f, 9.5f, 3.6f, 5.2f, 1.8f, s = digit)
            }

            TvGlyph.Swap -> {
                line(4f, 8f, 19.5f, 8f)
                path(16.2f, 4.7f, 19.7f, 8f, 16.2f, 11.3f)
                line(20f, 16f, 4.5f, 16f)
                path(7.8f, 12.7f, 4.3f, 16f, 7.8f, 19.3f)
            }

            TvGlyph.Talk -> {
                drawPath(Path().apply {
                    moveTo(5.8f * u, 5f * u)
                    lineTo(18.2f * u, 5f * u)
                    quadraticTo(20.2f * u, 5f * u, 20.2f * u, 7f * u)
                    lineTo(20.2f * u, 14.2f * u)
                    quadraticTo(20.2f * u, 16.2f * u, 18.2f * u, 16.2f * u)
                    lineTo(11.6f * u, 16.2f * u)
                    lineTo(7.4f * u, 19.8f * u)
                    lineTo(7.4f * u, 16.2f * u)
                    lineTo(5.8f * u, 16.2f * u)
                    quadraticTo(3.8f * u, 16.2f * u, 3.8f * u, 14.2f * u)
                    lineTo(3.8f * u, 7f * u)
                    quadraticTo(3.8f * u, 5f * u, 5.8f * u, 5f * u)
                    close()
                }, color, style = stroke)
                line(8f, 10.6f, 16f, 10.6f)
            }
        }
    }
}

/**
 * 响应电视遥控器「菜单键」(KEYCODE_MENU / KEYCODE_INFO / KEYCODE_BOOKMARK / KEYCODE_BUTTON_X)，
 * 焦点停在任意歌曲行或卡片上按菜单键即直接弹出更多操作，无需长按。
 */
internal fun Modifier.onMenuKey(action: (() -> Unit)?): Modifier {
    if (action == null) return this
    return this.onKeyEvent { event ->
        if (event.type == KeyEventType.KeyUp) {
            when (event.nativeKeyEvent.keyCode) {
                AndroidKeyEvent.KEYCODE_MENU,
                AndroidKeyEvent.KEYCODE_INFO,
                AndroidKeyEvent.KEYCODE_BOOKMARK,
                AndroidKeyEvent.KEYCODE_BUTTON_X -> {
                    action()
                    true
                }
                else -> false
            }
        } else {
            false
        }
    }
}

/** 列表行尾直达操作小键（下载 / 更多 ⋯）：遥控器往右一按直达，适配无独立菜单键的极简遥控器。 */
@Composable
internal fun RowActionIcon(
    label: String,
    glyph: TvGlyph,
    tint: Color = Ink.copy(alpha = 0.78f),
    text: String = "",
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val (focused, light) = rememberFocusLight()
    val fg = if (focused) Ink else tint
    Surface(
        onClick = onClick,
        modifier = modifier
            .tapToClick(onClick = onClick)
            .onFocusChanged { light(it.isFocused) }
            .semantics { contentDescription = label }
            .lightMark(focused, inset = 8.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(9.dp)),
        colors = clearSurfaceColors(content = fg, focusedContent = fg),
        border = clearSurfaceBorder(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .96f),
    ) {
        Row(
            Modifier.height(38.dp.forTouch(LocalCarFrame.current)).widthIn(min = 38.dp.forTouch(LocalCarFrame.current)).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StageIcon(glyph, Modifier.size(17.dp), fg)
            if (text.isNotEmpty()) Text(text, color = Ink.copy(alpha = if (focused) 1f else .8f), fontSize = 12.sp, maxLines = 1, softWrap = false)
        }
    }
}

private fun heartPath(x: Float, y: Float, width: Float, height: Float) = Path().apply {
    fun at(rx: Float, ry: Float) = Offset(x + width * rx, y + height * ry)
    fun curve(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float) {
        val a = at(ax,ay); val b = at(bx,by); val c = at(cx,cy)
        cubicTo(a.x,a.y,b.x,b.y,c.x,c.y)
    }
    moveTo(x+width*.50f, y+height*.95f)
    curve(.36f,.84f,.03f,.62f,.03f,.32f)
    curve(.03f,.08f,.29f,-.03f,.50f,.18f)
    curve(.71f,-.03f,.97f,.08f,.97f,.32f)
    curve(.97f,.62f,.64f,.84f,.50f,.95f)
    close()
}

@Composable
internal fun FavoriteBackdrop(modifier: Modifier) {
    Canvas(modifier) {
        drawRect(Brush.linearGradient(listOf(Color(0xFF765367), Color(0xFF45566B), Color(0xFF835C7B))))
        drawRect(Brush.radialGradient(listOf(Color(0xBBF39498), Color(0x447B5E73), Color.Transparent),
            center = Offset(size.width*.17f, size.height*.22f), radius = size.width*.33f))
        drawRect(Brush.radialGradient(listOf(Color(0xAAC08CB2), Color.Transparent),
            center = Offset(size.width*.92f, size.height*.22f), radius = size.width*.6f))
        val silhouette = heartPath(size.width*.72f, size.height*.17f, size.width*.47f, size.height*1.16f)
        drawPath(silhouette, Brush.linearGradient(listOf(Color(0x3CF7D3ED), Color(0x80FFACC4), Color(0xE2FFC2AD)),
            start = Offset(size.width*.75f, size.height*.25f), end = Offset(size.width, size.height)))
        val edge = Path().apply {
            moveTo(size.width*.70f,size.height)
            cubicTo(size.width*.79f,size.height*.79f,size.width*.90f,size.height*.67f,size.width,size.height*.61f)
            lineTo(size.width,size.height); close()
        }
        drawPath(edge, Brush.horizontalGradient(listOf(Color.Transparent,Color(0xB4FFD2C2))))
    }
}

@Composable
internal fun FavoriteHeart(modifier: Modifier) {
    Canvas(modifier) {
        drawCircle(Brush.radialGradient(listOf(Color(0xC8FF9FAD), Color.Transparent), radius = size.width*.5f))
        val heart = heartPath(size.width*.13f, size.height*.19f, size.width*.74f, size.height*.66f)
        drawPath(heart, Brush.verticalGradient(listOf(Color(0xFFF77E90), Color(0xFFFFACC0), Color(0xFFFFF0F2)),
            startY = size.height*.19f, endY = size.height*.86f))
        drawPath(heart, Color(0x86FFE2E2), style = Stroke(1.25.dp.toPx()))
    }
}
