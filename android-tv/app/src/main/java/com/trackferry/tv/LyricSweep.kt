package com.trackferry.tv

import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Shader
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection

/** 折行后的一行：左右边界、从哪边开始扫，以及它在整段里排在多远（[from]，单位像素）；[total] 是整段的长度。 */
internal data class SweepRow(val left: Float, val right: Float, val rtl: Boolean, val from: Float = 0f, val total: Float = 0f) {
    /** 整段唱到 [progress] 时，扫亮的前沿在这一行的横坐标；还没轮到或已经唱完就落在这一行外面。 */
    fun frontAt(progress: Float): Float {
        val along = total * progress - from
        return if (rtl) right - along else left + along
    }

    /** 这一行是否已经轮到（前沿进入或越过这一行的起点）。 */
    internal fun hasStarted(progress: Float): Boolean {
        val at = frontAt(progress)
        return if (rtl) at <= right else at >= left
    }
}

/** 开头和结尾把过渡带移出文字两端；[total] 取最短一段，所有折行都能移出去。 */
internal fun edgeProgress(progress: Float, total: Float, behind: Float, ahead: Float): Float = when {
    progress in 0f..0.001f -> -ahead / total
    progress in 0.999f..1f -> 1f + behind / total
    else -> progress
}

/** 折行后的各行，从左到右或从右到左看这一行自己的文字。 */
internal fun sweepRows(layout: TextLayoutResult): List<SweepRow> {
    val text = layout.layoutInput.text
    val rows = List(layout.lineCount) { i ->
        // 段落方向跟界面走，从右往左的歌词要看文字本身
        val letter = (layout.getLineStart(i) until layout.getLineEnd(i, visibleEnd = true)).firstOrNull { text[it].isLetter() }
        val rtl = letter != null && layout.getBidiRunDirection(letter) == ResolvedTextDirection.Rtl
        SweepRow(layout.getLineLeft(i), layout.getLineRight(i), rtl)
    }
    return chainRows(rows) { i -> text.getOrNull(layout.getLineEnd(i) - 1) == '\n' }
}

/**
 * 把各行首尾相接：先扫完上一行，再扫下一行。
 * 原文、音译、译文用换行符隔开（[breaksAfter]），各自从头扫到尾，同时唱完。
 */
internal fun chainRows(rows: List<SweepRow>, breaksAfter: (Int) -> Boolean): List<SweepRow> {
    val chained = ArrayList<SweepRow>(rows.size)
    var from = 0f
    var first = 0
    rows.forEachIndexed { i, row ->
        chained += row.copy(from = from)
        from += row.right - row.left
        if (i == rows.lastIndex || breaksAfter(i)) {
            for (k in first..i) chained[k] = chained[k].copy(total = from)
            first = i + 1
            from = 0f
        }
    }
    return chained
}

/** 软边宽度比固定。每个高亮句只做一支画笔，用矩阵移动、缩放和反转，折行也能复用。 */
internal class SweepInk(sung: Color) {
    private val waiting = Color(0xFFEAF1F3).copy(alpha = .55f)
    val unsung = SolidColor(waiting)
    private val matrix = Matrix()
    private val shader = LinearGradient(0f, 0f, 1f, 0f,
        intArrayOf(sung.toArgb(), Color(0xFFFFFBF6).toArgb(), waiting.toArgb()),
        floatArrayOf(0f, 2.5f / 3.5f, 1f), Shader.TileMode.CLAMP)
    private val gradient = ShaderBrush(shader)

    fun at(start: Float, end: Float): Brush {
        matrix.setScale(end - start, 1f)
        matrix.postTranslate(start, 0f)
        shader.setLocalMatrix(matrix)
        return gradient
    }
}

/** 首页单行扫色。前沿贴近首尾时，两侧过渡带各自收窄到文字边界。 */
internal class HeroInk(sung: Color, waiting: Color) {
    private val left = LinearGradient(0f, 0f, 1f, 0f, sung.toArgb(), Color.White.toArgb(), Shader.TileMode.CLAMP)
    private val right = LinearGradient(0f, 0f, 1f, 0f, Color.White.toArgb(), waiting.toArgb(), Shader.TileMode.CLAMP)
    private val past = ShaderBrush(left)
    private val next = ShaderBrush(right)
    private val matrix = Matrix()

    fun draw(scope: DrawScope, progress: Float) = with(scope) {
        val w = size.width
        val front = w * progress.coerceIn(0f, 1f)
        val soft = w * .08f + 22f
        if (front > 0f) {
            val span = minOf(front, soft * 2.2f)
            matrix.setScale(span, 1f)
            matrix.postTranslate(front - span, 0f)
            left.setLocalMatrix(matrix)
            clipRect(right = front) { drawRect(past, blendMode = BlendMode.SrcIn) }
        }
        if (front < w) {
            matrix.setScale(minOf(w - front, soft), 1f)
            matrix.postTranslate(front, 0f)
            right.setLocalMatrix(matrix)
            clipRect(left = front) { drawRect(next, blendMode = BlendMode.SrcIn) }
        }
    }
}

/**
 * 按进度给文字上色。只重画，不重新排版；用渐变画笔写字，表情保留原来的颜色。
 * [behind]、[ahead] 是前沿后面和前面的过渡宽度。
 */
internal fun DrawScope.drawSweep(
    layout: TextLayoutResult, rows: List<SweepRow>, progress: Float,
    ink: SweepInk, behind: Float, ahead: Float,
) {
    rows.forEachIndexed { i, row ->
        val way = if (row.rtl) -1f else 1f
        val at = row.frontAt(progress)
        val brush = if (!row.hasStarted(progress)) ink.unsung else ink.at(at - way * behind, at + way * ahead)
        // 首尾两行放宽到文字框外，伸出行高的笔画不会被切掉
        clipRect(
            left = -size.width, right = size.width * 2,
            top = if (i == 0) -size.height else layout.getLineTop(i),
            bottom = if (i == rows.lastIndex) size.height * 2 else layout.getLineBottom(i),
        ) { drawText(layout, brush) }
    }
}
