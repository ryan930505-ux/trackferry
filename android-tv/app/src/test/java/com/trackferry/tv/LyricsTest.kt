package com.trackferry.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTest {
    @Test
    fun normalizedLyricsMatchSharedTimeline() {
        val fixtures = java.io.File(requireNotNull(System.getProperty("trackferry.lyrics.fixtures")))
        fixtures.resolveSibling("lyrics_normalized.tsv").forEachLine { line ->
            val fields = line.split('\t')
            val (raw, normalized, expected) = fields
            val lines = readLyrics(normalized.replace("\\n", "\n"))
            val actual = lines.joinToString("|") { it.atMs.toString() + ":" + it.text.substringBefore('\n') }
            assertEquals(raw, expected, actual)
            fields.getOrNull(3)?.let { expectedWords ->
                val actualWords = lines.flatMap { it.words }.joinToString("|") { "${it.atMs}:${it.text}" }
                assertEquals(raw, expectedWords, actualWords)
            }
        }
    }

    @Test
    fun wordProgressMatchesSharedCases() {
        val fixtures = java.io.File(requireNotNull(System.getProperty("trackferry.lyrics.fixtures")))
        fixtures.resolveSibling("lyrics_progress.tsv").forEachLine { row ->
            val (name, raw, indexStr, probes) = row.split('\t')
            val lines = parseLyrics(raw.replace("\\n", "\n"))
            val idx = indexStr.toInt()
            var prev = -1f
            for (entry in probes.split('|')) {
                val (atStr, wantStr) = entry.split('=')
                val at = atStr.toLong()
                val want = wantStr.toFloat()
                val got = progressOf(lines, idx, at)
                assertTrue("$name@$at invalid $got", !got.isNaN() && got in 0f..1f)
                assertTrue("$name@$at went backwards $prev -> $got", got + 1e-6f >= prev)
                prev = got
                assertEquals("$name@$at", want, got, 0.001f)
                if (lines[idx].words.isEmpty()) {
                    val legacy = ((at - lines[idx].atMs).toFloat() / spanOf(lines, idx)).coerceIn(0f, 1f)
                    assertEquals("$name@$at legacy", legacy, got, 0f)
                }
            }
        }
        assertEquals(0f, progressOf(emptyList(), 0, 1000L), 0f)
    }

    @Test
    fun commonTimeline() {
        java.io.File(requireNotNull(System.getProperty("trackferry.lyrics.fixtures"))).readLines().forEach { line ->
            val (source, at, text) = line.split('\t')
            val first = parseLyrics(source.replace("\\n", "\n")).first()
            assertEquals(line, at.toLong(), first.atMs)
            assertEquals(line, text.replace("\\n", "\n"), first.text)
        }
    }

    @Test
    fun `timestamps follow seeks in either direction and join translations`() {
        val lines = parseLyrics(
            """
            [00:01.25][00:02.5]原文
            [00:01:250]译文
            [00:02.5]原文
            [offset:+150]
            """.trimIndent(),
        )
        assertEquals(
            listOf(LyricLine(1100, "原文\n译文"), LyricLine(2350, "原文")),
            lines,
        )
        assertEquals(listOf(-1, 0, 0, 1, 0, -1), listOf(0L, 1100L, 2349L, 2350L, 1200L, 0L).map { lineIndex(lines, it) })
    }

    @Test
    fun `an interlude is known from an empty timed line, never guessed`() {
        val lines = parseLyrics("[00:06.00]第一句\n[00:09.00]\n[00:20.00]第二句\n[00:22.00]第三句")
        assertEquals(listOf(9000L, -1L, -1L), lines.map { it.endMs })
        assertEquals(3000L, spanOf(lines, 0))
        assertEquals(LyricRest(0, 0, 6000), restAt(lines, -1, 1000))
        assertEquals(null, restAt(lines, 0, 8000))
        assertEquals(LyricRest(1, 9000, 20000), restAt(lines, 0, 12000))
        assertEquals(null, restAt(lines, 1, 21000))
    }

    @Test
    fun wordTimingsAndShortSecondsReadLikeTheWeb() {
        val lines = parseLyrics("[00:5.00]<00:05.00>逐<00:05.40>字\n[00:07.00]")
        assertEquals(1, lines.size)
        assertEquals(5000L, lines[0].atMs)
        assertEquals("逐字", lines[0].text)
        assertEquals(7000L, lines[0].endMs)
        assertEquals(listOf(5000L to "逐", 5400L to "字"), lines[0].words.map { it.atMs to it.text })
    }

    @Test
    fun plainWordsShowUnlitAsInTheBrowser() {
        val lines = readLyrics("\uFEFF[ti:晴天]\n故事的小黄花\n\n从出生那年就飘着\n")
        assertEquals(listOf("故事的小黄花", "从出生那年就飘着"), lines.map { it.text })
        assertEquals(-1, lineIndex(lines, 60_000))
        assertEquals(2, readLyrics("[00:01.00]一\n[00:02.00]二").size)
    }

    @Test
    fun positiveOffsetBeforeZeroStillLightsTheSong() {
        val lines = parseLyrics("[offset:+500]\n[00:00.200]首句\n[00:04.200]次句\n[00:08.000]三句")
        assertEquals(-300L, lines.first().atMs)
        assertEquals(listOf(0, 0, 1, 2), listOf(0L, 1_000L, 5_000L, 9_000L).map { lineIndex(lines, it) })
    }
}
