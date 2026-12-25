package com.trackferry.tv

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
