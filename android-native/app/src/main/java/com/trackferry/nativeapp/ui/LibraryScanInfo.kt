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

internal fun sourceReport(root: JSONObject?, kind: String): JSONObject? {
    val lib = root?.optJSONObject("library") ?: return null
    val raw = (if (lib.optBoolean("running")) lib.optJSONObject("progress") else null) ?: lib.optJSONObject("last") ?: return null
    if (raw.optString("source") == kind || raw.optString("source").isBlank()) return raw
    if (raw.optString("source") == "many" && kind == "files") return JSONObject().put("roots", raw.optJSONArray("roots"))
    val parts = raw.optJSONArray("parts") ?: return null
    return (0 until parts.length()).firstNotNullOfOrNull { i -> parts.optJSONObject(i)?.takeIf { it.optString("source") == kind } }
}

internal fun rootCount(root: JSONObject?, name: String): Int? {
    val roots = sourceReport(root, "files")?.optJSONArray("roots") ?: return null
    return (0 until roots.length()).firstNotNullOfOrNull { index ->
        roots.optJSONObject(index)?.takeIf { it.optString("name") == name && it.has("tracks") }?.optInt("tracks")
    }
}

@Composable
internal fun LibraryScanInfo(root: JSONObject?, kind: String) {
    val p = LocalPalette.current
    val lib = root?.optJSONObject("library") ?: return
    val row = sourceReport(root, kind)
    val running = lib.optBoolean("running")
    val roots = row?.optJSONArray("roots")
    val total = if (root.optJSONObject("use")?.optJSONArray("order")?.length()?.let { it > 1 } == true) {
        roots?.let { (0 until it.length()).sumOf { index -> it.optJSONObject(index)?.optInt("tracks") ?: 0 } }
    } else if (running) lib.optInt("seen") else lib.optInt("tracks").takeIf { lib.has("tracks") }
    val whenMs = row?.optLong("finished_ms") ?: 0L
    Text(listOfNotNull(total?.let { if (running) "$it 首已读" else "$it 首歌" },
        lib.optInt("artists").takeIf { lib.has("artists") }?.let { "$it 位歌手" },
        whenMs.takeIf { !running && it > 0 }?.let { "${com.trackferry.nativeapp.core.agoText(it)}同步" },
        row?.optInt("added")?.takeIf { !running && it > 0 }?.let { "新读到 $it 首" },
        row?.optInt("cue_pending")?.takeIf { kind == "feiniu" && !running && it > 0 }?.let { "正在核对 $it 首需要转码的歌，通过后会自动加入曲库" },
        row?.optInt("skipped")?.takeIf { !running && it > 0 }?.let { if (kind == "files") "跳过 $it 个不支持文件" else "$it 首音箱放不了" }
    ).joinToString(" · "), color = p.ink2, fontSize = T.caption)
    if (roots != null && kind in listOf("feiniu", "files")) for (i in 0 until roots.length()) {
        val r = roots.optJSONObject(i) ?: continue
        val details = listOfNotNull(r.optInt("tracks").takeIf { r.has("tracks") }?.let { "$it 首" },
            r.optInt("unreadable").takeIf { it > 0 }?.let { "$it 个读不到" }, r.optInt("damaged").takeIf { it > 0 }?.let { "$it 个损坏" },
            r.optString("error").takeIf { it.isNotBlank() })
        SettingKeyValueRow(r.optString("name").ifBlank { "根目录" }, details.joinToString(" · "))
    }
    row?.optString("error")?.takeIf(String::isNotBlank)?.let { Text(it, color = p.bad) }
    val skipped = row?.optJSONObject("skipped_by") ?: return
    for (why in skipped.keys()) {
        val examples = row.optJSONObject("skipped_some")?.optJSONArray(why)
        val reason = when (why) {
            "cue" -> if (kind == "feiniu") "上次同步跳过了 CUE 分轨。再同步一次，飞牛能提供完整单曲的歌会自动加入曲库" else "CUE 分轨，拆成一首一个文件后再同步"
            "format" -> "暂不支持的音频格式"
            "dts" -> if (kind == "feiniu") "上次同步跳过了 DTS 歌曲。再同步一次，飞牛能转成完整 MP3 的歌会自动加入曲库" else "DTS 编码，音箱放不出声"
            "broken" -> "缺少文件和歌名，请在来源重新扫描后再同步"
            else -> why
        }
        Text("${skipped.optInt(why)} 首 · $reason" + if (examples == null) "" else "，例如 " + (0 until examples.length()).joinToString("、") { examples.optString(it) }, color = p.ink2, fontSize = T.caption)
    }
}

@Composable
internal fun MusicMainFolder(root: JSONObject?, state: MusicFolderState,
    request: suspend (String, String, JSONObject?) -> JSONObject, saved: (JSONObject) -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var edit by remember { mutableStateOf(false) }
    var path by remember(state.main) { mutableStateOf(state.main) }
    var move by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val folder = root?.optJSONObject("folder")
    if (folder?.optBoolean("readable") == true && !folder.optBoolean("read_only", true)) {
        Text(if (state.packaged) "当前为可写权限，不需要转存时建议在飞牛授权目录改为只读。" else "挂载成了可写，建议在挂载路径末尾加上 :ro。", color = p.ink2)
    }
    LibraryScanInfo(root, "files")
    fun save(dir: String) {
        if (busy) return
        busy = true
        scope.launch {
            playbackResult {
                val res = request("PUT", "/api/library/folder/dir", JSONObject().put("dir", dir).put("move", move && dir.isNotBlank()))
                val loaded = request("GET", "/api/library", null)
                saved(loaded)
                move = false
                val checked = res.optJSONObject("folder")
                note = when {
                    dir.isEmpty() -> if (state.packaged) "已恢复应用设置路径" else "已清空自定义路径"
                    checked?.optBoolean("readable") == true -> "路径检测通过"
                    else -> "目录不可用，请检查挂载和读取权限"
                }
            }.onFailure { note = it.message ?: "保存失败" }
            busy = false
        }
    }
    PwaButton("更换主文件夹", small = true, onClick = { edit = !edit })
    if (edit) {
        SubAddressField("主文件夹路径", path) { if (!busy) { path = it; note = "" } }
        if (state.main.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("原曲库整体搬迁，沿用收藏、文件夹规则和进度。仅在歌曲与相对路径都没变时勾选。", color = p.ink2, fontSize = T.caption, modifier = Modifier.weight(1f))
                TfSwitch(move, { move = it }, enabled = !busy)
            }
        }
        PwaButton(if (busy) "正在检测…" else "保存并检测", enabled = !busy && path.isNotBlank(), onClick = { save(path.trim()) })
        if (root?.optString("folder_configured_dir")?.isNotBlank() == true) PwaButton(if (state.packaged) "恢复应用设置路径" else "清空", enabled = !busy, onClick = { save("") })
        Text(if (state.packaged) "在飞牛应用中心的应用设置里添加授权目录，设为只读，再选择音乐文件夹。" else "在 compose.yaml 的 volumes 添加 /你的路径:/music:ro，执行 docker compose up -d。网盘目录用 :ro,rslave。", color = p.ink2, fontSize = T.caption)
        if (note.isNotEmpty()) Text(note, color = p.ink)
    }
}
