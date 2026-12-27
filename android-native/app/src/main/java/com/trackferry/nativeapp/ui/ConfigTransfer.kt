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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext

@Composable
internal fun ConfigTransfer(app: TrackFerryApp?, close: () -> Unit, changed: (String) -> Unit) {
    val context = LocalContext.current
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val session = LocalListSession.current
    var export by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<JSONObject?>(null) }
    var backup by remember { mutableStateOf<JSONObject?>(null) }
    var restore by remember { mutableStateOf(false) }
    val remap = remember { mutableStateMapOf<String, String>() }
    val opts = remember { mutableStateMapOf("settings" to true, "devices" to true, "subsonic" to true, "alarms" to true, "credentials" to false) }
    val save = rememberDocumentSave("application/json") { result ->
        busy = false
        result?.onSuccess {
            changed(if (opts["credentials"] == true) "已导出含凭据的配置备份，请妥善保管" else "已导出配置备份")
            close()
        }?.onFailure { error = it.message ?: "导出失败" }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        report = null; backup = null; restore = false; remap.clear(); error = null; busy = true
        scope.launch {
            try {
                playbackResult {
                    val parsed = withContext(Dispatchers.IO) {
                        val bytes = java.io.ByteArrayOutputStream()
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val buffer = ByteArray(16384)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                check(bytes.size() + n <= 4 * 1024 * 1024) { "备份文件不能超过 4 MB" }
                                bytes.write(buffer, 0, n)
                            }
                        } ?: error("无法打开备份文件")
                        try { JSONObject(bytes.toString("UTF-8")) } catch (_: org.json.JSONException) { error("备份文件不是合法的 JSON") }
                    }
                    report = checkNotNull(session) { "未连接服务器" }.request("POST", "/api/config/import?dry_run=1", parsed)
                    backup = parsed
                }.onFailure { error = it.message ?: "预检失败" }
            } finally { busy = false }
        }
    }
    @Composable fun option(title: String, detail: String, checked: Boolean, change: (Boolean) -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = p.ink, fontSize = T.body)
                Text(detail, color = p.ink2, fontSize = T.caption)
            }
            TfSwitch(checked, change, enabled = !busy)
        }
    }
    UpdateDialog("配置备份与恢复", { if (!busy) close() }) {
        SegmentedRow(listOf("导出备份", "导入恢复"), if (export) "导出备份" else "导入恢复", !busy) {
            export = it == "导出备份"; error = null
        }
        if (export) {
            listOf(Triple("settings", "应用设置", "听歌识别、连续播放、在线源排序与音质"),
                Triple("devices", "音箱偏好", "接入模式、压住小爱方式、无损转 MP3 与带屏封面"),
                Triple("subsonic", "Subsonic 偏好", "音频缓存、兼容格式与角标"),
                Triple("alarms", "音乐闹钟规则", "时间、法定调休与音源（恢复后默认关闭）"),
                Triple("credentials", "同时包含账号与服务器凭据", "小米、Subsonic、飞牛、网易云等登录态（换机一键迁移）")).forEach { (key, title, detail) ->
                option(title, detail, opts[key] == true) { opts[key] = it }
            }
            if (opts["credentials"] == true) Text("导出的 JSON 将包含私有登录态，请妥善保存在本地，切勿发送给他人或上传到工单。", color = p.bad)
            PwaButton(if (busy) "正在导出…" else "导出备份 JSON", enabled = !busy && opts.values.any { it }, onClick = {
                error = null; busy = true
                val query = opts.entries.joinToString("&") { "${it.key}=${if (it.value) 1 else 0}" }
                save("trackferry-backup.json") { AdminApiHelper.requestBytes(app, "GET", "/api/config/export?$query").getOrThrow() }
            })
        } else {
            Text("选择备份 JSON 后会先做整包预检；若一并恢复凭据且 Subsonic 内网地址变了，可在确认恢复前填写新地址。", color = p.ink2)
            PwaButton(if (busy && backup == null) "正在校验…" else "选择备份文件预检", enabled = !busy, onClick = { pick.launch(arrayOf("application/json", "text/plain")) })
            report?.let { r ->
                fun names(key: String) = r.optJSONArray(key)?.let { a -> (0 until a.length()).joinToString("、") { a.optString(it) } }.orEmpty()
                val preview = backup != null
                Text(if (preview) "导入预检结果（尚未写入）" else "已完成恢复", color = p.ink, fontWeight = FontWeight.Bold)
                SettingKeyValueRow("通用设置", r.optInt("applied_settings").toString())
                for ((key, label) in listOf("applied_devices" to "匹配音箱", "applied_subsonic" to "Subsonic", "imported_alarms" to "闹钟")) {
                    SettingKeyValueRow(label, (r.optJSONArray(key)?.length() ?: 0).toString())
                }
                if (preview && r.optBoolean("has_credentials")) {
                    option("同时恢复备份中的账号凭据", names("credential_items"), restore) { restore = it }
                    if (restore) r.optJSONArray("subsonic_urls")?.let { urls ->
                        Text("Subsonic 换地址（可选，留空保持原地址）", color = p.ink2)
                        for (i in 0 until urls.length()) {
                            val item = urls.getJSONObject(i)
                            val id = item.optString("id")
                            SubAddressField(item.optString("name"), remap[id].orEmpty()) { if (!busy) remap[id] = it }
                        }
                    }
                }
                for ((key, label) in listOf("skipped_devices" to "未在当前账号找到的音箱（将跳过）", "pending_subsonic" to "尚未添加的 Subsonic 服务器",
                    "restored_creds" to "已写入凭据，重启服务后生效", "skipped_settings" to "跳过的设置", "skipped_alarms" to "跳过的闹钟")) {
                    names(key).takeIf { it.isNotBlank() }?.let { Text("$label：$it", color = p.ink2, fontSize = T.caption) }
                }
                if (names("imported_alarms").isNotBlank()) Text("恢复的闹钟默认处于关闭状态，请在「音箱 → 音乐闹钟」核对后开启。", color = p.ink2)
                if (preview) Row {
                    PwaButton(if (busy) "正在写入…" else "确认覆盖并恢复", enabled = !busy, onClick = {
                        val original = backup ?: return@PwaButton
                        busy = true; error = null
                        val options = JSONObject().put("restore_credentials", restore)
                        if (restore) options.put("subsonic_url_map", JSONObject(remap.filterValues(String::isNotBlank)))
                        scope.launch {
                            try {
                                playbackResult { checkNotNull(session).request("POST", "/api/config/import", JSONObject().put("backup", original).put("options", options)) }
                                    .onSuccess {
                                        report = it; backup = null
                                        changed(if (it.optBoolean("restart_recommended")) "配置已恢复，重启服务后全部生效" else "配置备份已恢复")
                                    }.onFailure { error = it.message ?: "恢复失败" }
                            } finally { busy = false }
                        }
                    })
                    PwaButton("取消", enabled = !busy, onClick = { report = null; backup = null })
                }
            }
        }
        error?.let { Text(it, color = p.bad) }
    }
}
