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
import androidx.compose.ui.platform.LocalContext

@Composable
internal fun TestRunDetails(run: StereoTestRunState) {
    val p = LocalPalette.current
    var open by remember(run.id) { mutableStateOf(false) }
    if (run.steps.isEmpty() && run.detail.isBlank()) return
    PwaButton(if (open) "收起" else "查看推流步骤与诊断", small = true, onClick = { open = !open })
    if (open) {
        if (run.detail.isNotBlank()) Text(run.detail, color = p.ink2, fontSize = T.caption)
        run.steps.forEach { Text(it, color = p.ink2, fontSize = T.caption) }
    }
}

@Composable
internal fun SpeakerTestPanel(speaker: SpeakerDeviceState) {
    val app = LocalContext.current.applicationContext as? TrackFerryApp
    val scope = rememberCoroutineScope()
    val p = LocalPalette.current
    var runs by remember(speaker.id) { mutableStateOf(emptyList<JSONObject>()) }
    var ready by remember(speaker.id) { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf("提示音") }
    var error by remember(speaker.id) { mutableStateOf<String?>(null) }
    var readError by remember(speaker.id) { mutableStateOf<String?>(null) }
    val running = runs.any { it.optString("outcome") == "running" }
    LaunchedEffect(speaker.id, running, busy) {
        if (busy || !AdminApiHelper.isLive(app)) return@LaunchedEffect
        while (true) {
            AdminApiHelper.requestJson(app, "GET", "/api/takeover/runs?limit=30").onSuccess { result ->
                ready = result.optBoolean("stream_ready")
                val items = result.optJSONArray("runs") ?: JSONArray()
                runs = (0 until items.length()).mapNotNull(items::optJSONObject).filter {
                    it.optString("kind") == "test" && it.optString("device_id") == speaker.id
                }.take(3)
                readError = null
            }.onFailure { readError = it.message }
            delay(if (running) 700 else 4000)
        }
    }
    Text("接管测试", color = p.ink, fontWeight = FontWeight.SemiBold)
    Text("会打断音箱并出声，在家时再试。", color = p.ink2)
    if (ready == false) Text("还没填取歌地址。在「设置 → 小爱音箱 → 取歌地址」填上音箱能访问的地址。", color = p.bad)
    else {
        SegmentedRow(listOf("提示音", "曲库随机一首"), source, !busy && !running) { source = it }
        if (busy || running) PlaybackSpinner()
        PwaButton(if (busy || running) "正在接管…" else "开始测试", enabled = !busy && !running && ready == true, onClick = {
            busy = true
            error = null
            scope.launch {
                val body = JSONObject().put("source", if (source == "提示音") "tone" else "library")
                AdminApiHelper.requestJson(app, "POST", "/api/devices/${speaker.id}/takeover-test", body)
                    .onSuccess { runs = (listOf(it) + runs).take(3) }.onFailure { error = it.message ?: "接管测试失败" }
                busy = false
            }
        })
    }
    (error ?: readError)?.let { Text(it, color = p.bad) }
    runs.forEach { row ->
        val run = parseStereoTestRunJson(row)
        val outcome = when (run.outcome) {
            "running" -> "正在接管…"
            "confirmed" -> "确认在播"
            "fetched" -> "音箱已取流"
            "dispatched" -> "已下发，未确认取流"
            "failed" -> "推送失败"
            "cancelled" -> "被新口令取代"
            else -> run.outcome
        }
        Text("${com.trackferry.nativeapp.core.agoText(row.optLong("started_ms"))} · ${speaker.name} · ${row.optString("source")} · $outcome", color = p.ink2, fontSize = T.caption)
        TestRunDetails(run)
    }
}
