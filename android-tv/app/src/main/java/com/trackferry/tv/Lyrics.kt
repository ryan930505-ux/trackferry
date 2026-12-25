package com.trackferry.tv

/** Word timing of the primary line, with normalized cumulative width [from]..[to] in 0..1 precomputed at parse time. */
internal data class LyricWord(
    val atMs: Long,
    val text: String,
    val endMs: Long? = null,
    val from: Double = 0.0,
    val to: Double = 1.0,
)

/** endMs: when the line is over, if the LRC marks it with an empty timed line; -1 when it does not say. */
internal data class LyricLine(
    val atMs: Long,
    val text: String,
    val endMs: Long = -1,
    val words: List<LyricWord> = emptyList(),
    val plain: Boolean = false,
)
/** An interlude: the music is heading for line [next], from [fromMs] to [toMs]. */
internal data class LyricRest(val next: Int, val fromMs: Long, val toMs: Long)

private val timeTag = Regex("""\[(\d{1,4}):([0-5]?\d)(?:[.:](\d{1,3}))?]""")
private val wordTimeTag = Regex("""<(\d{1,4}):([0-5]?\d)(?:[.:](\d{1,3}))?>""")
private val rawWordTag = Regex("""<\d+:[\d.:]+>""")
private val metaTag = Regex("""\[[a-zA-Z]+:[^\]]*]""")
private val offsetTag = Regex("""\[offset:([+-]?\d+)]""", RegexOption.IGNORE_CASE)

private fun charWidth(cp: Int): Double = when {
    cp == 0x20 || cp == 0x09 || cp == 0xA0 -> 0.3
    cp in 0x1100..0x115F ||
        cp in 0x2E80..0xA4CF ||
        cp in 0xAC00..0xD7A3 ||
        cp in 0xF900..0xFAFF ||
        cp in 0xFE10..0xFE6F ||
        cp in 0xFF01..0xFF60 ||
        cp in 0xFFE0..0xFFE6 ||
        cp in 0x1F000..0x3FFFF -> 1.0
    else -> 0.55
}

private fun textWidth(s: String): Double {
    var w = 0.0
    var i = 0
    while (i < s.length) {
        val cp = Character.codePointAt(s, i)
        w += charWidth(cp)
        i += Character.charCount(cp)
    }
    return w
}

private fun parseWords(body: String, lineAtMs: Long, offset: Long): List<LyricWord> {
    val matches = wordTimeTag.findAll(body).toList()
    if (matches.isEmpty()) return emptyList()
    val pieces = ArrayList<Pair<Long, String>>(matches.size + 1)
    val prefix = body.substring(0, matches.first().range.first).replace(rawWordTag, "").trimStart()
    if (prefix.isNotEmpty()) pieces.add(lineAtMs to prefix)
    for (i in matches.indices) {
        val m = matches[i]
        val (_, minutes, seconds, fraction) = m.groupValues
        val at = minutes.toLong() * 60_000 + seconds.toLong() * 1_000 +
            fraction.padEnd(3, '0').toLong() - offset
        val start = m.range.last + 1
        val end = matches.getOrNull(i + 1)?.range?.first ?: body.length
        pieces.add(at to body.substring(start, end).replace(rawWordTag, ""))
    }
    for (i in pieces.indices) {
        val trimmed = pieces[i].second.trimStart()
        pieces[i] = pieces[i].first to trimmed
        if (trimmed.isNotEmpty()) break
    }
    for (i in pieces.indices.reversed()) {
        val trimmed = pieces[i].second.trimEnd()
        pieces[i] = pieces[i].first to trimmed
        if (trimmed.isNotEmpty()) break
    }
    var prev = lineAtMs
    var cursor = 0.0
    val raw = ArrayList<LyricWord>(pieces.size)
    for ((rawAt, text) in pieces) {
        if (text.isBlank()) {
            if (raw.isNotEmpty()) {
                val at = maxOf(prev, rawAt)
                prev = at
                val last = raw.last()
                if (last.endMs == null) raw[raw.lastIndex] = last.copy(endMs = at)
                if (text.isNotEmpty()) cursor += textWidth(text)
            }
            continue
        }
        val at = maxOf(prev, rawAt)
        prev = at
        val from = cursor
        cursor += textWidth(text)
        raw.add(LyricWord(atMs = at, text = text, from = from, to = cursor))
    }
    if (raw.isEmpty() || cursor <= 0.0) return emptyList()
    return raw.map { it.copy(from = it.from / cursor, to = it.to / cursor) }
}

internal fun parseLyrics(text: String): List<LyricLine> {
    val offset = offsetTag.findAll(text).lastOrNull()?.groupValues?.get(1)?.toLongOrNull()
        ?.coerceIn(-60_000, 60_000) ?: 0
    val groups = sortedMapOf<Long, MutableSet<String>>()
    val wordGroups = hashMapOf<Long, List<LyricWord>>()
    val ends = sortedSetOf<Long>()
    for (line in text.lineSequence()) {
        val tags = timeTag.findAll(line).toList()
        if (tags.isEmpty()) continue
        val body = line.substring(tags.last().range.last + 1).replace(metaTag, "")
        val words = body.replace(rawWordTag, "").trim()
        for (tag in tags) {
            val (_, minutes, seconds, fraction) = tag.groupValues
            val ms = minutes.toLong() * 60_000 + seconds.toLong() * 1_000 +
                fraction.padEnd(3, '0').toLong() - offset
            // An empty timed line marks where the singing stops, so an interlude is known, not guessed.
            if (words.isEmpty()) {
                ends += ms
            } else {
                val first = ms !in groups
                groups.getOrPut(ms) { linkedSetOf() }.add(words)
                if (first && tags.size == 1) {
                    val timed = parseWords(body, ms, offset)
                    if (timed.isNotEmpty()) wordGroups[ms] = timed
                }
            }
        }
    }
    val starts = groups.keys.toList()
    return groups.entries.mapIndexed { i, (ms, words) ->
        val next = starts.getOrNull(i + 1) ?: Long.MAX_VALUE
        val end = ends.higher(ms)?.takeIf { it < next } ?: -1
        LyricLine(ms, words.joinToString("\n"), end, wordGroups[ms].orEmpty())
    }
}

/** Words as the browser shows them: timed lines when there are any, else the plain text, unlit (but marked [LyricLine.plain]). */
internal fun readLyrics(text: String): List<LyricLine> = parseLyrics(text).ifEmpty {
    text.removePrefix("\uFEFF").lineSequence().map { it.replace(anyTag, "").trim() }.filter { it.isNotEmpty() }.map { LyricLine(-1, it, plain = true) }.toList()
}
private val anyTag = Regex("""\[[^\]]*]""")

/** How long line [i] is sung: to its marked end, else to the next line, never through a long interlude. */
internal fun spanOf(lines: List<LyricLine>, i: Int): Long {
    val line = lines[i]
    if (line.endMs >= 0) return (line.endMs - line.atMs).coerceAtLeast(400)
    val next = lines.getOrNull(i + 1)?.atMs ?: (line.atMs + 4_000)
    return (next - line.atMs).coerceIn(400L, 600L + line.text.length * 420L)
}

/** How far line [i] has been sung (0f..1f): follows real word timings when present, else matches spanOf linearly. */
internal fun progressOf(lines: List<LyricLine>, i: Int, atMs: Long): Float {
    val line = lines.getOrNull(i) ?: return 0f
    val words = line.words
    if (words.isEmpty()) return ((atMs - line.atMs).toFloat() / spanOf(lines, i)).coerceIn(0f, 1f)
    if (atMs < words[0].atMs) return 0f
    var left = 0
    var right = words.size
    while (left < right) {
        val mid = (left + right) ushr 1
        if (words[mid].atMs <= atMs) left = mid + 1 else right = mid
    }
    val j = left - 1
    val w = words[j]
    val end = when {
        w.endMs != null -> w.endMs
        j + 1 < words.size -> words[j + 1].atMs
        else -> line.atMs + spanOf(lines, i)
    }
    if (atMs >= end || end <= w.atMs) return w.to.toFloat().coerceIn(0f, 1f)
    val frac = (atMs - w.atMs).toDouble() / (end - w.atMs).toDouble()
    return (w.from + (w.to - w.from) * frac).toFloat().coerceIn(0f, 1f)
}

/** The interlude at [atMs], if any: before the first line, or after a line marked as over. */
internal fun restAt(lines: List<LyricLine>, index: Int, atMs: Long): LyricRest? {
    val rest = 4_000L
    if (index < 0) return lines.firstOrNull()?.takeIf { it.atMs >= rest }?.let { LyricRest(0, 0, it.atMs) }
    val line = lines.getOrNull(index) ?: return null
    val next = lines.getOrNull(index + 1) ?: return null
    if (line.endMs < 0 || atMs < line.endMs || next.atMs - line.endMs < rest) return null
    return LyricRest(index + 1, line.endMs, next.atMs)
}

internal fun lineIndex(lines: List<LyricLine>, positionMs: Long): Int {
    if (lines.firstOrNull()?.plain == true) return -1 // words without times: none is lit
    val index = lines.binarySearchBy(positionMs) { it.atMs }
    return if (index >= 0) index else -index - 2
}
