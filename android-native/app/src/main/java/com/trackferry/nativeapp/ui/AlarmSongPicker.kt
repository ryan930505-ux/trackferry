package com.trackferry.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.DesignTokens.Layout as L
import com.trackferry.nativeapp.design.DesignTokens.TypeSize as T
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfSwitch
import com.trackferry.nativeapp.network.AdminApiHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import com.trackferry.nativeapp.core.SourceCatalog
import com.trackferry.nativeapp.network.ClientApiService

internal fun chartRef(raw: String) = JSONObject().put("platform", raw.substringBefore(':')).put("chart_key", raw.substringAfter(':')).toString()
internal fun alarmSourceProblem(kind: String, ref: String): String? {
    val data = runCatching { JSONObject(ref) }.getOrNull() ?: JSONObject()
    return when {
        kind == "list" && data.optString("list_id").isBlank() -> "请先选择一张歌单"
        kind == "chart" && (data.optString("platform").isBlank() || data.optString("chart_key").isBlank()) -> "请先选择平台榜单"
        kind == "track" && data.optLong("track_id") <= 0 -> "请先搜索并选定一首单曲"
        kind == "online" && data.optString("key").isBlank() && data.optString("title").isBlank() -> "请先搜索并选定一首单曲"
        else -> null
    }
}

@Composable
internal fun AlarmSongPicker(app: TrackFerryApp?, selected: String, preparing: Boolean, note: String, error: String?,
    retry: () -> Unit, pick: (String, String, String) -> Unit) {
    val p = LocalPalette.current
    var query by remember { mutableStateOf("") }
    var turn by remember(query) { mutableIntStateOf(0) }
    val hits = remember(query) { mutableStateMapOf<String, List<com.trackferry.nativeapp.model.Track>>() }
    val errors = remember(query) { mutableStateMapOf<String, String>() }
    val searching = turn > 0 && hits.size + errors.size < 2
    LaunchedEffect(turn, query) {
        if (turn == 0) return@LaunchedEffect
        val q = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        for (source in listOf("search", "online")) launch {
            playbackResult {
                val data = AdminApiHelper.requestJson(app, "GET", "/api/library/$source?q=$q&page=1").getOrThrow()
                ClientApiService.parseSearchJson(data.toString())
            }.onSuccess { hits[source] = it }.onFailure { errors[source] = it.message ?: "搜索失败" }
        }
    }
    TokenTextField(query, { query = it }, "同时搜索曲库、Subsonic 与在线单曲…", Modifier.fillMaxWidth())
    PwaButton(if (searching) "搜索中…" else "搜索", enabled = !searching && query.isNotBlank(), onClick = { hits.clear(); errors.clear(); turn++ })
    if (selected.isNotBlank()) {
        if (preparing) PlaybackSpinner()
        val status = if (preparing) "正在核验并缓存音源到本地，确保响铃稳定可用…" else error ?: note
        Text(listOf("已选：$selected", status).filter(String::isNotBlank).joinToString(" · "), color = if (error == null) p.ink2 else p.bad)
        if (error != null) PwaButton("重试", small = true, onClick = retry)
    }
    errors.values.forEach { Text(it, color = p.bad, fontSize = T.caption) }
    for (source in listOf("search", "online")) {
        val online = source == "online"
        for (song in hits[source].orEmpty().take(if (online) 10 else 8)) {
            val origin = if (online) SourceCatalog.sourceDisplayName(song.sourceKey, song.origin).ifBlank { song.sourceKey } else "曲库"
            val label = listOf(song.title, song.artist).filter(String::isNotBlank).joinToString(" - ") + if (online) "（$origin）" else ""
            Row(Modifier.fillMaxWidth().clickable {
                val ref = JSONObject().put("title", song.title).put("artist", song.artist)
                if (online) ref.put("source", song.sourceKey).put("key", song.id.removePrefix("online:"))
                else ref.put("track_id", song.id.toLongOrNull())
                pick(if (online) "online" else "track", ref.toString(), label)
            }.padding(vertical = L.spaceMdDp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(song.title, color = if (selected == label) p.stone else p.ink)
                    Text(listOf(song.artist, song.album).filter(String::isNotBlank).joinToString(" · "), color = p.ink2, fontSize = T.caption)
                }
                if (online) SourceBadgeIcon(song.sourceKey, size = L.gutterDp)
                Text(origin, color = p.ink2, fontSize = T.caption)
            }
        }
    }
}
