package com.trackferry.nativeapp.core

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

private const val ANR_BYTES = 256 * 1024
private const val MAX_LINES = 32
private const val MAX_CHARS = 8192

/** 系统也可能保留整份进程转储。只读有限的前缀，绝不把原始内容写入日志。 */
internal fun exitTrace(stream: InputStream, native: Boolean, reopen: (() -> InputStream?)? = null): String = stream.use {
    if (native) return@use Tombstone().read(stream, reopen)
    val bytes = ByteArray(ANR_BYTES)
    var used = 0
    while (used < bytes.size) {
        val count = it.read(bytes, used, bytes.size - used)
        if (count <= 0) break
        used += count
    }
    String(bytes, 0, used, Charsets.UTF_8).lineSequence()
        .dropWhile { !it.startsWith("\"main\"") }
        .takeWhile { it.isNotBlank() && (!it.startsWith('"') || it.startsWith("\"main\"")) }
        .take(MAX_LINES).joinToString("\n").take(MAX_CHARS)
}

// AOSP debuggerd/proto/tombstone.proto。按父字段的结束位置读取，不复制整条线程或内存转储。
private const val NATIVE_BYTES = 4 * 1024 * 1024
private class Wire(private val input: InputStream) {
    private var pos = 0

    private fun byte(end: Int): Int {
        if (pos >= end) throw EOFException()
        val b = input.read()
        if (b < 0) throw EOFException()
        pos++
        return b
    }

    private fun number(end: Int): Long {
        var value = 0L
        for (shift in 0..63 step 7) {
            val b = byte(end)
            value = value or ((b and 127).toLong() shl shift)
            if (b < 128) return value
        }
        throw IOException("invalid varint")
    }

    fun text(end: Int, limit: Int): String = ByteArray(minOf(end - pos, limit * 4)) {
        byte(end).toByte()
    }.toString(Charsets.UTF_8).take(limit)

    inline fun fields(end: Int, visit: (tag: Int, until: Int, value: Long) -> Unit) {
        while (pos < end) {
            val tag = number(end).toInt()
            val until = when (tag and 7) {
                0 -> { visit(tag, end, number(end)); continue }
                1 -> pos + 8
                2 -> {
                    val size = number(end)
                    if (size < 0) throw EOFException()
                    pos + minOf(size, (end - pos).toLong()).toInt()
                }
                5 -> pos + 4
                else -> throw IOException("invalid wire type")
            }
            if (until > end) throw EOFException()
            if (tag and 7 == 2) visit(tag, until, 0L)
            while (pos < until) {
                val skipped = input.skip((until - pos).toLong()).toInt()
                if (skipped > 0) pos += skipped else byte(until)
            }
        }
    }
}

private class Tombstone {
    private var tid = 0L
    private var earlyThreads = false
    private var signal = ""
    private var abort = ""
    private val frames = mutableListOf<String>()

    fun read(stream: InputStream, reopen: (() -> InputStream?)?): String {
        // 系统的管道不支持回退。仅当线程表先于 tid 出现时再开一次，不缓存其他线程。
        if (reopen == null && stream.markSupported()) stream.mark(NATIVE_BYTES)
        scan(stream)
        if (earlyThreads && tid != 0L && frames.isEmpty()) {
            try {
                if (reopen != null) reopen()?.use { scan(it) }
                else if (stream.markSupported()) { stream.reset(); scan(stream) }
            } catch (_: IOException) { /* 仍保留首次读到的信号和原因 */ }
        }
        return (listOf(signal, abort) + frames).filter { it.isNotBlank() }.joinToString("\n").take(MAX_CHARS)
    }

    private fun scan(stream: InputStream) = with(Wire(stream.buffered())) {
        try {
            fields(NATIVE_BYTES) { tag, end, value ->
                when (tag) {
                    48 -> tid = value
                    82 -> signal = signalInfo(end)
                    114 -> abort = text(end, 512)
                    130 -> if (tid == 0L) earlyThreads = true else if (frames.isEmpty()) thread(end)
                }
            }
        } catch (_: IOException) { /* 文件截断时保留已经读完的帧 */ }
    }

    private fun Wire.signalInfo(end: Int): String {
        var name = ""
        var code = ""
        var address = ""
        var number = 0
        fields(end) { tag, stop, value ->
            when (tag) {
                8 -> number = value.toInt()
                18 -> name = text(stop, 32)
                34 -> code = text(stop, 64)
                72 -> address = "0x" + value.toULong().toString(16)
            }
        }
        return "signal $number $name $code $address".trim()
    }

    private fun Wire.thread(end: Int) {
        var key = 0L
        fields(end) { tag, stop, value ->
            when (tag) {
                8 -> key = value
                18 -> if (key == tid) fields(stop) { field, limit, _ ->
                    if (field == 34) {
                        frames.add(frame(limit))
                        if (frames.size == MAX_LINES) return
                    }
                }
            }
        }
    }

    private fun Wire.frame(end: Int): String {
        var pc = 0L
        var function = ""
        var library = ""
        fields(end) { tag, stop, value ->
            when (tag) {
                8 -> pc = value
                34 -> function = text(stop, 180)
                50 -> library = text(stop, 1024).substringAfterLast('/').take(80)
            }
        }
        return "#${frames.size} pc ${pc.toULong().toString(16)} $library $function"
    }
}
