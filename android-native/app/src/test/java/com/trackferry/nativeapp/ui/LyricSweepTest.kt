package com.trackferry.nativeapp.ui

import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi", sdk = [35])
class LyricSweepTest {
    @get:Rule
    val rule = createComposeRule()

    private fun layout(text: String, align: TextAlign = TextAlign.Start, scale: Float = 1f): TextLayoutResult {
        lateinit var result: TextLayoutResult
        rule.setContent {
            Text(text, Modifier.width(200.dp), fontSize = 24.sp * scale, lineHeight = 32.sp * scale, textAlign = align, onTextLayout = { result = it })
        }
        rule.waitForIdle()
        return result
    }

    /** 每一行里，唱过（红）和没唱（蓝）的像素数。 */
    private fun paint(layout: TextLayoutResult, progress: Float): List<Pair<Int, Int>> {
        val size = Size(layout.size.width.toFloat(), layout.size.height.toFloat())
        val image = ImageBitmap(layout.size.width, layout.size.height)
        CanvasDrawScope().draw(Density(2f), LayoutDirection.Ltr, Canvas(image), size) {
            drawSweep(layout, sweepRows(layout), progress, Color.Red, Color.Red, Color.Blue, behind = 1f, ahead = 1f)
        }
        val pixels = image.toPixelMap()
        return List(layout.lineCount) { row ->
            var sung = 0
            var unsung = 0
            for (y in layout.getLineTop(row).toInt() until layout.getLineBottom(row).toInt()) for (x in 0 until pixels.width) {
                val color = pixels[x, y]
                if (color.alpha > .5f) { if (color.red > .8f) sung++ else if (color.blue > .8f) unsung++ }
            }
            sung to unsung
        }
    }

    private fun assertOneRowAtATime(layout: TextLayoutResult) {
        assertTrue("没有折行", layout.lineCount >= 2)
        val rows = sweepRows(layout)
        for (row in 0 until layout.lineCount) {
            val middle = (rows[row].from + (rows[row].right - rows[row].left) / 2) / rows[row].total
            paint(layout, middle).forEachIndexed { i, (sung, unsung) ->
                val where = "扫第 $row 行时第 $i 行：唱过 $sung 没唱 $unsung"
                when {
                    i < row -> assertTrue(where, sung > 0 && unsung == 0)
                    i > row -> assertTrue(where, sung == 0 && unsung > 0)
                    else -> assertTrue(where, sung > 0 && unsung > 0)
                }
            }
        }
        assertTrue(paint(layout, 1.01f).all { it.second == 0 })
        assertTrue(paint(layout, -.01f).all { it.first == 0 })
    }

    @Test
    fun wrappedLineSweepsRowByRow() = assertOneRowAtATime(layout("晚风把 little boat 轻轻推向远处还没有亮灯的码头"))

    @Test
    fun centeredAndEnlargedLineSweepsRowByRow() =
        assertOneRowAtATime(layout("晚风把 little boat 轻轻推向远处还没有亮灯的码头", TextAlign.Center, 1.5f))

    @Test
    fun rightToLeftLineSweepsFromTheRight() {
        val layout = layout("היום הסירה שטה לאט לעבר המזח הרחוק")
        assertOneRowAtATime(layout)
        assertTrue(sweepRows(layout).all { it.rtl && it.frontAt(.01f) > it.frontAt(.02f) })
    }

    @Test
    fun translationSweepsAlongsideTheOriginal() {
        val rows = sweepRows(layout("夜渡\nNight ferry"))
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.from == 0f && kotlin.math.abs(it.frontAt(1f) - it.right) < .01f })
    }
}
