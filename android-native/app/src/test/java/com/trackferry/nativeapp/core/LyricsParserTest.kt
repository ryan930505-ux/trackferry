package com.trackferry.nativeapp.core

import com.trackferry.nativeapp.model.LyricLine
import com.trackferry.nativeapp.model.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsParserTest {

    @Test
    fun parsesWordByWordAndBilingualLyrics() {
        val mainLrc = """
            [00:02.00]<00:02.00>把<00:02.60>秘<00:03.20>密
            [00:07.20]它从来不回答
        """.trimIndent()
        val transLrc = """
            [00:02.00]Whisper secrets
            [00:07.20]It never replies
        """.trimIndent()

        val lines = LyricsParser.parse(mainLrc, transLrc)
        assertEquals(2, lines.size)
        assertEquals("把秘密", lines[0].text)
        assertEquals("Whisper secrets", lines[0].translation)
        assertEquals(3, lines[0].words.size)
        assertEquals(2_000L, lines[0].words[0].startMs)
        assertEquals(2_600L, lines[0].words[0].endMs)
        assertEquals("It never replies", lines[1].translation)
    }

    @Test
    fun findsActiveLineWithInterludeAndOffset() {
        val lines = LyricsParser.parse(
            """
            [00:05.00]第一句
            [00:12.00]第二句
            [00:20.00]第三句
            """.trimIndent()
        )
        assertEquals(-1, LyricsParser.findActiveLineIndex(lines, positionMs = 3_000L, offsetMs = 0L))
        assertEquals(0, LyricsParser.findActiveLineIndex(lines, positionMs = 5_500L, offsetMs = 0L))
        assertEquals(1, LyricsParser.findActiveLineIndex(lines, positionMs = 11_600L, offsetMs = 500L))
        assertEquals(0, LyricsParser.findActiveLineIndex(lines, positionMs = 12_200L, offsetMs = -500L))
        assertTrue(LyricsParser.lineProgress(lines[0], 8_500L, 0L) in 0.45f..0.55f)
    }

    @Test
    fun keepsThirdLineDeduplicatesAndSupportsLongMinutes() {
        val raw = """
            [00:01.00]原文
            [00:01.00]原文
            [00:01.00]音译
            [00:01.00]音译
            [00:01.00]译文
            [123:04.50]<123:04.50>长<123:05.00>曲
        """.trimIndent()
        val lines = LyricsParser.parse(raw)
        assertEquals(2, lines.size)
        assertEquals("原文", lines[0].text)
        assertEquals("音译\n译文", lines[0].translation)
        assertEquals(7_384_500L, lines[1].startMs)
        assertEquals("长曲", lines[1].text)
        assertEquals(listOf(7_384_500L to "长", 7_385_000L to "曲"), lines[1].words.map { it.startMs to it.text })
    }

    @Test
    fun lineWithoutWordTimesSweepsEvenlyAndWordsHoldThroughPauses() {
        val plain = LyricLine(1_000L, 3_000L, "春风吹过")
        assertEquals(listOf(0f, 0f, 0.25f, 0.5f, 1f, 1f), listOf(0L, 1_000L, 1_500L, 2_000L, 3_000L, 9_000L).map { LyricsParser.lineProgress(plain, it, 0L) })
        assertEquals(0.5f, LyricsParser.lineProgress(plain, 1_800L, 200L), 0f)
        // 按显示宽度算：Hi 占 1.1，空格 0.3，你占 1
        val words = listOf(LyricWord(1_000L, 1_500L, "Hi"), LyricWord(1_500L, 2_000L, " "), LyricWord(2_000L, 2_500L, "你"))
        val mixed = LyricLine(1_000L, 3_000L, "Hi 你", words = words)
        for ((at, want) in listOf(1_500L to 1.1f / 2.4f, 1_750L to 1.1f / 2.4f, 2_000L to 1.4f / 2.4f, 2_500L to 1f))
            assertEquals("$at", want, LyricsParser.lineProgress(mixed, at, 0L), 0.001f)
    }
}
