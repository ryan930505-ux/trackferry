package com.trackferry.tv

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max

class TvGlassTest {
    private fun contrast(fg: Color, bg: Color): Float {
        val l1 = maxOf(fg.luminance(), bg.luminance())
        val l2 = minOf(fg.luminance(), bg.luminance())
        return (l1 + 0.05f) / (l2 + 0.05f)
    }

    @Test
    fun enrichStageToneKeepsWhiteInkReadableAcrossExtremes() {
        val samples = listOf(
            Color.White,
            Color.Black,
            Color(0xFF808080),
            Color(0xFFFFEE00),
            Color(0xFF00FF88),
            Color(0xFFFF3B30),
            Color(0xFF1A1E24),
        )
        for (raw in samples) {
            val tone = enrichStageTone(raw)
            val base = lerp(StageVoid, tone, 0.40f)
            val ratio = contrast(Ink, base)
            assertTrue("封面色 $raw 染底后与白字对比度偏低: $ratio", ratio >= 4.5f)
            // 保证不是死灰（最大通道与最小通道有明确色差）
            val spread = maxOf(tone.red, tone.green, tone.blue) - minOf(tone.red, tone.green, tone.blue)
            assertTrue("封面色 $raw 染色后应具备饱和度: spread=$spread", spread >= 0.18f)
        }
    }

    /** 各种极端的封面和页面：灰阶加整个色轮，浓淡、明暗都取到头。 */
    private val everyColor: List<Color> = buildList {
        for (r in 0..8) for (g in 0..8) for (b in 0..8) add(Color(r / 8f, g / 8f, b / 8f))
    }
    /** 半透明底只会来自封面主色和它的邻近色。 */
    private val everyTint: List<Color> = everyColor.map(::enrichStageTone).map { glassTint(shiftHue(it, 12f)) }.distinct()
    /** 半透明底右边最亮的那一头，焦点柔光照不到。 */
    private val brightTint: List<Color> = everyColor.map(::enrichStageTone).map { glassTint(it, TINT_BRIGHT) }.distinct()

    // 焦点落在这一行时，光条托起的柔光会把底提亮。首字离左边越近越亮，这里取各处实际版式里最亮的。
    private val sheetGlow = Color.White.copy(alpha = .325f)
    private val sheetNoteGlow = Color.White.copy(alpha = .27f)
    private val dockGlow = Color.White.copy(alpha = .235f)

    private var worstInk = 99f
    private var worstNote = 99f

    private fun check(where: String, base: Color, ink: Color, note: Color, inkGlow: Color? = null, noteGlow: Color? = inkGlow) {
        val under = if (inkGlow == null) base else inkGlow.compositeOver(base)
        val noteUnder = if (noteGlow == null) base else noteGlow.compositeOver(base)
        val a = contrast(ink.compositeOver(under), under)
        val b = contrast(note.compositeOver(noteUnder), noteUnder)
        worstInk = minOf(worstInk, a)
        worstNote = minOf(worstNote, b)
        assertTrue("$where：正文对比度 $a，底 $base", a >= 4.5f)
        assertTrue("$where：次要文字对比度 $b，底 $base", b >= 3f)
    }

    private fun report(where: String) {
        println("[对比度] $where：正文 %.2f，次要文字 %.2f".format(java.util.Locale.ROOT, worstInk, worstNote))
        worstInk = 99f
        worstNote = 99f
    }

    @Test
    fun frostKeepsTextReadableOverAnyPage() {
        for (page in everyColor) {
            val base = frost(page)
            check("弹窗", base, Ink, Muted.copy(alpha = .72f))
            for (warm in listOf(Accent, Teal, CurrentTrackInk)) assertTrue(contrast(warm, base) >= 4.5f)
        }
        report("弹窗，平时")
        for (page in everyColor) check("弹窗焦点行", frost(page), Ink, Muted, sheetGlow, sheetNoteGlow)
        report("弹窗，焦点行")
        // 越往右底越亮、柔光越弱，一路都要看得清。左边缘和宽度取四种弹窗的实际版式
        for ((left, width) in listOf(.23f to .54f, .19f to .62f, .25f to .50f, .07f to .86f)) for (step in 0..20) {
            val d = (.035f + .965f * step / 20f) / .62f // 离左边多远，按柔光半径算
            val glow = when {
                d < .35f -> .34f - .17f * d / .35f
                d < .7f -> .17f - .125f * (d - .35f) / .35f
                d < 1f -> .045f * (1f - d) / .3f
                else -> 0f
            }
            val x = left + width * (.03f + .94f * d * .62f)
            for (page in listOf(Color.White, Color.Yellow, Color.Cyan, Color.Red, Color.Blue, Color.Black)) {
                val base = frost(page, frostLimit(x))
                check("弹窗焦点行 x=$x", base, Ink, Muted, Color.White.copy(alpha = glow), Color.White.copy(alpha = minOf(glow, .27f)))
            }
        }
        report("弹窗，焦点行从左到右")
    }

    @Test
    fun plainSheetKeepsTextReadableWhenThePageCannotBeShot() {
        for (car in listOf(false, true)) for (page in listOf(Color.White, Color.Yellow, Color.Black)) {
            val behind = Color.Black.copy(alpha = scrimOpacity(car)).compositeOver(page)
            for (tint in everyTint) {
                val base = tint.copy(alpha = Glass.Sheet.opacity(car)).compositeOver(behind)
                check("半透明弹窗", base, Ink, Muted.copy(alpha = .72f))
                check("半透明弹窗焦点行", base, Ink, Muted, sheetGlow, sheetNoteGlow)
            }
            for (tint in brightTint) check("半透明弹窗右边", tint.copy(alpha = Glass.Sheet.opacity(car)).compositeOver(behind), Ink, Muted.copy(alpha = .72f))
        }
        report("弹窗，拍不到页面")
        // 提示条底下没有压暗
        for (tint in everyTint + brightTint) check("提示条", tint.copy(alpha = Glass.Sheet.opacity(false)).compositeOver(Color.White), Ink, Ink)
        report("提示条")
    }

    /** 按 AmbientStage 的画法算出页面背景在 ([x], [y]) 的颜色，封面取纯色，低音的光取最亮。 */
    private fun page(cover: Color, tone: Color, x: Float, y: Float, ratio: Float = 9f / 16): Color {
        fun glow(c: Color, inner: Float, mid: Float, cx: Float, cy: Float, reach: Float): Color {
            val t = kotlin.math.hypot(x - cx, (y - cy) * ratio) / reach
            return c.copy(alpha = if (t < .5f) inner + (mid - inner) * t * 2 else (mid * (2 - t * 2)).coerceAtLeast(0f))
        }
        val left = if (x < .29f) .72f - .40f * x / .29f else (.32f * (.58f - x) / .29f).coerceAtLeast(0f)
        val down = ((y - .55f) / .45f).coerceIn(0f, 1f).let { if (it < .5f) .72f * it else .36f + .48f * (it - .5f) }
        return listOf(cover.copy(alpha = .38f), cover.copy(alpha = .38f * .55f), glow(tone, .78f, .34f, .84f, .05f, .88f),
            glow(shiftHue(tone, 36f), .50f, .18f, .16f, .96f, .84f), glow(tone, .20f, .10f, .24f, .42f, .49f),
            StageVoid.copy(alpha = left), StageVoid.copy(alpha = down)).fold(StageVoid) { under, c -> c.compositeOver(under) }
    }

    @Test
    fun capsuleStaysReadableOnAnyPageLight() {
        for (cover in everyColor) for (raw in listOf(cover, Color.White, Color.Yellow, Color.Cyan)) {
            val tone = enrichStageTone(raw)
            // 车机屏幕矮，胶囊的位置相对更高，背景压得没那么暗
            for ((car, y) in listOf(false to .87f, true to .78f)) {
                fun at(x: Float, tint: Color) = tint.copy(alpha = Glass.Dock.opacity(car)).compositeOver(page(cover, tone, x, y))
                // 歌名、歌手从胶囊左端起，车机窄屏时胶囊铺满，更靠左
                for (x in listOf(.10f, .20f, .30f)) check("胶囊", at(x, glassTint(shiftHue(tone, 12f))), Ink, Muted, dockGlow)
                for (x in listOf(.65f, .75f, .85f)) check("胶囊按钮", at(x, glassTint(tone, TINT_BRIGHT)), Ink, Ink.copy(alpha = .72f), Color.White.copy(alpha = .2f), null)
            }
        }
        report("胶囊，任何封面")
        // 亮封面单独报
        for (cover in listOf(Color.White, Color.Yellow)) {
            val tone = enrichStageTone(cover)
            check("胶囊", glassTint(shiftHue(tone, 12f)).copy(alpha = Glass.Dock.opacity(false)).compositeOver(page(cover, tone, .30f, .87f)), Ink, Muted, dockGlow)
        }
        report("胶囊，纯白和亮黄封面")
    }

    @Test
    fun commentBubbleStaysReadableOnAnyCover() {
        for (tint in everyTint + brightTint) check("热评气泡", tint.copy(alpha = Glass.Thin.opacity(false)).compositeOver(Color.White), Ink.copy(alpha = .93f), Ink.copy(alpha = .55f))
        for (tint in everyTint + brightTint) check("热评气泡", tint.copy(alpha = Glass.Thin.opacity(false)).compositeOver(Color.White), Ink, Color(0xFFF28B95))
        report("热评气泡，白封面")
    }

    @Test
    fun stagePanelStaysReadableWithAlmostNoScrim() {
        assertTrue("舞台面板应几乎不压暗页面：$STAGE_SCRIM", STAGE_SCRIM <= .1f)
        assertTrue("其他弹窗压暗不应被改小", scrimOpacity(false) == .45f && scrimOpacity(true) == .58f)
        val stageTints = everyColor.map(::enrichStageTone).flatMap {
            listOf(glassTint(shiftHue(it, 12f), TINT_LIGHT), glassTint(it, TINT_LIGHT))
        }.distinct()
        val buttonGlow = Color.White.copy(alpha = .2f)
        for (car in listOf(false, true)) for (page in listOf(Color.White, Color.Yellow, Color.Black)) {
            val behind = Color.Black.copy(alpha = STAGE_SCRIM).compositeOver(page)
            for (tint in stageTints) {
                val base = tint.copy(alpha = Glass.Sheet.opacity(car)).compositeOver(behind)
                check("舞台面板", base, Ink, Ink.copy(alpha = .74f))
                check("舞台面板焦点按钮", base, Ink, Ink.copy(alpha = .72f), buttonGlow, null)
                check("舞台面板已选焦点", base, Accent, Ink.copy(alpha = .74f), buttonGlow, null)
            }
        }
        report("舞台面板，几乎不压暗页面")
    }

    @Test
    fun glassFollowsThePageInsteadOfAFixedTint() {
        val warm = frost(Color(0xFF6A3A1C))
        val cold = frost(Color(0xFF1C3A6A))
        assertTrue("暖色页面的弹窗应当偏暖：$warm", warm.red > warm.blue * 1.5f)
        assertTrue("冷色页面的弹窗应当偏冷：$cold", cold.blue > cold.red * 1.5f)
        // 纯黑的页面上也看得出弹窗的边界
        val black = frost(Color.Black)
        assertTrue(max(black.red, black.blue) > .04f)
    }
}
