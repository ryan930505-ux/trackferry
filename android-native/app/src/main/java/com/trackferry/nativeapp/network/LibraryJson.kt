package com.trackferry.nativeapp.network

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.Reader

// 网络和 SQLite 镜像共用。大数组逐条交给现有的单曲/目录解析器，只保留当前行的 JSONObject。
internal fun <T> Reader.libraryJson(mirror: Boolean = false, read: (JsonReader) -> T): T = JsonReader(this).use { input ->
    val result = if (mirror) {
        var ok = false
        var data: T? = null
        input.beginObject()
        while (input.hasNext()) when (input.nextName()) {
            "ok" -> ok = input.nextBoolean()
            "data" -> data = if (input.peek() == JsonToken.NULL) { input.nextNull(); null } else read(input)
            else -> input.skipValue()
        }
        input.endObject()
        check(ok) { "无法读取本地曲库" }
        checkNotNull(data) { "本地曲库暂无数据" }
    } else read(input)
    check(input.peek() == JsonToken.END_DOCUMENT) { "曲库数据不完整" }
    result
}

internal fun JsonReader.rows(consume: (JSONObject) -> Unit) {
    if (peek() == JsonToken.NULL) return skipValue()
    beginArray()
    while (hasNext()) if (peek() == JsonToken.BEGIN_OBJECT) consume(fields()) else skipValue()
    endArray()
}

internal fun JsonReader.fields(array: (String, JSONObject) -> Boolean = { _, _ -> false }): JSONObject {
    val obj = JSONObject()
    beginObject()
    while (hasNext()) {
        val key = nextName()
        if (!array(key, obj)) obj.put(key, fieldValue())
    }
    endObject()
    return obj
}

private fun JsonReader.fieldValue(): Any = when (peek()) {
    JsonToken.BEGIN_OBJECT -> fields()
    JsonToken.BEGIN_ARRAY -> JSONArray().also { values ->
        beginArray()
        while (hasNext()) values.put(fieldValue())
        endArray()
    }
    JsonToken.BOOLEAN -> nextBoolean()
    JsonToken.NUMBER -> nextString().let { it.toLongOrNull() ?: it.toDouble() }
    JsonToken.NULL -> { nextNull(); JSONObject.NULL }
    else -> nextString()
}
