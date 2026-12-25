package com.trackferry.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricSweepTest {
    @Test
    fun wrappedRowsSweepOneAfterAnotherAndTranslationKeepsPace() {
        // 原文折成 300 + 100 两行（第二行居中），译文自己一行，从右往左
        val rows = chainRows(listOf(SweepRow(0f, 300f, false), SweepRow(100f, 200f, false), SweepRow(50f, 250f, true))) { it == 1 }
        fun fronts(progress: Float) = rows.map { it.frontAt(progress) }
        assertEquals(listOf(0f, -200f, 250f), fronts(0f))
        // 第一行没扫完，第二行还没开始
        assertEquals(200f, fronts(.5f)[0], 0f)
        assertTrue(fronts(.5f)[1] < rows[1].left)
        assertEquals(150f, fronts(.5f)[2], 0f)
        // 第一行刚扫完，第二行从头开始
        assertEquals(listOf(300f, 100f, 100f), fronts(.75f))
        assertEquals(listOf(400f, 200f, 50f), fronts(1f))
    }

    @Test
    fun sweepMovesTheSoftEdgeOutAtBothEndsAndWaitsForTheNextRow() {
        val rows = chainRows(listOf(SweepRow(0f, 800f, false), SweepRow(0f, 800f, false))) { false }
        val soft = 800f * 0.08f + 24f
        val behind = soft * 2.5f
        val total = rows.minOf { it.total }

        val atStart = edgeProgress(0f, total, behind, soft)
        assertTrue("没开唱时第一行不应开始", !rows[0].hasStarted(atStart))
        assertTrue("没开唱时整行都应落在前沿之外", rows[0].frontAt(atStart) + soft <= rows[0].left)

        val mid = edgeProgress(0.46f, total, behind, soft)
        assertTrue("第一行还在扫", rows[0].hasStarted(mid))
        assertTrue("第一行没扫完，第二行不应提前亮", !rows[1].hasStarted(mid))

        val atEnd = edgeProgress(1f, total, behind, soft)
        assertTrue("唱完后行尾不应留着过渡色", rows[1].frontAt(atEnd) - behind >= rows[1].right)
    }
}
