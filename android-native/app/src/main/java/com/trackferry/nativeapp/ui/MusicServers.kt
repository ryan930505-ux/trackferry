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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.trackferry.nativeapp.core.SourceCatalog
import com.trackferry.nativeapp.design.GlassBottomSheet

internal fun serverRoot(raw: String): String? = runCatching {
    val url = java.net.URI(raw.trim().let { if ("://" in it) it else "http://$it" })
    require(url.scheme in setOf("http", "https") && !url.host.isNullOrBlank() && url.userInfo == null)
    "${url.scheme}://${url.rawAuthority}" + url.rawPath.trimEnd('/').replace(Regex("/rest$", RegexOption.IGNORE_CASE), "")
}.getOrNull()

internal fun MutableList<SubsonicServerItem>.replaceServers(root: JSONObject) {
    val list = root.optJSONArray("servers") ?: return
    SourceCatalog.learnFromSubsonicJson(list, whole = true)
    val next = (0 until list.length()).mapNotNull { index ->
        val s = list.optJSONObject(index) ?: return@mapNotNull null
        val h = s.optJSONObject("health") ?: JSONObject()
        SubsonicServerItem(s.optString("id"), s.optString("name").ifBlank { "Subsonic 服务器" }, s.optString("type"),
            s.optString("url"), s.optString("user"), h.optBoolean("enabled", s.optBoolean("enabled", true)),
            s.optBoolean("keep"), s.optBoolean("keep_mp3"), s.optBoolean("cast_mp3"),
            sourceDown(h) || h.optBoolean("enabled") && h.optString("last_error").isNotBlank(), s)
    }
    androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { clear(); addAll(next) }
}

private const val serversPath = "/api/sources/subsonic"

@Composable
internal fun MusicServerRows(app: TrackFerryApp?, rows: MutableList<SubsonicServerItem>, storage: JSONObject?, libs: JSONObject?,
    goStorage: () -> Unit, refreshStorage: (JSONObject) -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<SubsonicServerItem?>(null) }
    fun change(method: String, path: String, body: JSONObject? = null) {
        if (busy) return
        error = null
        busy = true
        scope.launch {
            try {
                val reply = AdminApiHelper.requestJson(app, method, path, body)
                reply.onFailure { error = it.message ?: "保存失败" }
                val data = reply.getOrNull()?.takeIf { it.has("servers") }
                    ?: AdminApiHelper.requestJson(app, "GET", serversPath).getOrNull()
                data?.let(rows::replaceServers)
                if (path.endsWith("/keep")) AdminApiHelper.requestJson(app, "GET", "/api/storage").onSuccess(refreshStorage)
                if (reply.isSuccess) SourceCatalog.notifySourcesChanged()
            } finally { busy = false }
        }
    }
    for (srv in rows) key(srv.id) {
        var expanded by remember { mutableStateOf(false) }
        var dropping by remember { mutableStateOf(false) }
        val src = "subsonic-${srv.id}"
        val path = "$serversPath/${srv.id}"
        val h = srv.info.optJSONObject("health")
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) scope.launch {
                playbackResult {
                    val badge = withContext(Dispatchers.IO) {
                        val bitmap = context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) }
                            ?: error("这张图读不出来，换一张试试")
                        val icon = android.media.ThumbnailUtils.extractThumbnail(bitmap, 96, 96)
                        val data = java.io.ByteArrayOutputStream()
                        icon.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, data)
                        var fmt = "png"
                        if (data.size() > 29970) {
                            data.reset(); fmt = "jpeg"
                            icon.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, data)
                        }
                        "data:image/$fmt;base64," + android.util.Base64.encodeToString(data.toByteArray(), android.util.Base64.NO_WRAP)
                    }
                    change("PUT", "$path/badge", JSONObject().put("badge", badge))
                }.onFailure { error = it.message }
            }
        }
        Column(Modifier.fillMaxWidth().background(p.elevated, RoundedCornerShape(L.spaceXlDp)).padding(L.spaceXlDp),
            verticalArrangement = Arrangement.spacedBy(L.spaceLgDp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(L.spaceMdDp)) {
                SourceBadgeIcon(source = src, brand = srv.type, size = L.nowBarCoverSizeDp,
                    modifier = Modifier.clickable(enabled = !busy, onClickLabel = "换角标") { picker.launch("image/*") })
                Column(Modifier.weight(1f).clickable(enabled = rows.size > 1) { expanded = !expanded }) {
                    Text(listOf(srv.name, srv.type).filter(String::isNotBlank).distinct().joinToString(" · "), color = p.ink, fontWeight = FontWeight.SemiBold)
                    Text(listOf(srv.url.substringAfter("://"), srv.user, srv.info.optString("server_version"),
                        if (srv.info.optBoolean("password")) "存了密码" else "").filter(String::isNotBlank).joinToString(" · "), color = p.ink2, fontSize = T.caption)
                }
                TfSwitch(srv.enabled, { change("PATCH", "/api/sources/$src", JSONObject().put("enabled", it)) }, enabled = !busy)
            }
            if (srv.info.optString("badge").isNotBlank()) PwaButton("还原", small = true, enabled = !busy,
                onClick = { change("PUT", "$path/badge", JSONObject().put("badge", "")) })
            if (h != null) Row(verticalAlignment = Alignment.CenterVertically) {
                val until = h.optLong("open_until_ms")
                Text(when {
                    !srv.enabled -> "关着，不问它"
                    until > System.currentTimeMillis() -> "连续失败，" + java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(until)) + " 后再试"
                    h.optString("last_error").isNotBlank() -> "上次出错：${h.optString("last_error")}"
                    h.optLong("last_at_ms") > 0 -> "${com.trackferry.nativeapp.core.agoText(h.optLong("last_at_ms"))}用过 · ${h.optLong("last_ms")}ms"
                    else -> "还没搜过"
                }, modifier = Modifier.weight(1f), color = if (srv.down) p.bad else p.ink2, fontSize = T.caption)
                SourceRate(h.optInt("ok"), h.optInt("failed"))
            }
            if (rows.size == 1 || expanded) {
                val linked = libs?.optJSONArray("libraries")
                if (linked != null) for (i in 0 until linked.length()) {
                    val other = linked.optJSONObject(i) ?: continue
                    if (other.optBoolean("linked") && serverRoot(srv.url) == serverRoot(other.optString("url")) && other.optString("user") == srv.user)
                        Text("和曲库里的 ${other.optString("kind")} 是同一台、同一个账号", color = p.ink2)
                }
                val songs = storage?.optJSONObject("songs")
                val cached = songs?.optJSONObject("by")?.optJSONObject(src)
                val off = songs?.optBoolean("on", true) == false
                val place = storage?.optJSONObject("songs_place")
                fun prefs(field: String, value: Boolean) = change("PUT", "$path/keep", JSONObject().put(field, value))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("听过的存到本机", color = p.ink)
                        Text(when {
                            !srv.keep -> "不存，每次都从服务器取"
                            off -> "「缓存与空间」里线上歌留一份关着，打开后才会存"
                            cached != null -> "已存 ${cached.optInt("songs")} 首 · ${sizeText(cached.optLong("bytes"))}"
                            else -> "音箱放过约 20 秒整首存下"
                        }, color = p.ink2, fontSize = T.caption)
                    }
                    TfSwitch(srv.keep, { prefs("keep", it) }, enabled = !busy)
                }
                if (srv.keep) {
                    if (place != null) Text("存在" + (if (place.optString("place") == "cache") "缓存目录" else "数据目录") + "，和线上平台的歌共用缓存上限，超了先删最久没听的", color = p.ink2, fontSize = T.caption)
                    if (off || place?.optBoolean("can_cache") == true) PwaButton(if (off) "去打开" else "换位置", small = true, onClick = goStorage)
                    Text("存成", color = p.ink)
                    SegmentedRow(listOf("原文件", "MP3"), if (srv.keepMp3) "MP3" else "原文件", !busy) { prefs("mp3", it == "MP3") }
                }
                Text("投屏", color = p.ink)
                SegmentedRow(listOf("原文件", "MP3"), if (srv.castMp3) "MP3" else "原文件", !busy) { prefs("cast_mp3", it == "MP3") }
                Row {
                    PwaButton("编辑地址和账号", small = true, enabled = !busy, onClick = { edit = srv })
                    PwaButton("移除", small = true, enabled = !busy, onClick = { dropping = true })
                }
                if (dropping) SettingConfirmBox("移除后不再问「${srv.name}」，保存的令牌或密码一并删掉。服务器上的歌不受影响；收藏和歌单里它的歌会显示为暂时放不了。",
                    "移除", onConfirm = { dropping = false; change("DELETE", path) }, onCancel = { dropping = false })
            }
        }
    }
    error?.let { Text(it, color = p.bad) }
    edit?.let { MusicServerSheet(app, it, { edit = null }) { result -> rows.replaceServers(result); edit = null } }
}

@Composable
internal fun MusicServerSheet(app: TrackFerryApp?, server: SubsonicServerItem?, close: () -> Unit, saved: (JSONObject) -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(server?.url.orEmpty()) }
    var user by remember { mutableStateOf(server?.user.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(server?.name.orEmpty()) }
    var reveal by remember { mutableStateOf(false) }
    var round by remember(address, user, password) { mutableIntStateOf(0) }
    var report by remember(address, user, password) { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember(address, user, password) { mutableStateOf<String?>(null) }
    val root = serverRoot(address)
    val ready = root != null && user.isNotBlank() && (password.isNotBlank() || server != null)
    val same = server != null && root == server.url && user.trim() == server.user && password.isBlank()
    fun body() = JSONObject().put("url", root).put("user", user.trim()).put("password", password).put("name", name.trim())
    LaunchedEffect(address, user, password, round) {
        busy = false
        if (!ready || same && round == 0) return@LaunchedEffect
        if (round == 0) delay(850)
        busy = true
        error = null
        AdminApiHelper.requestJson(app, "POST", "$serversPath/try", body().put("id", server?.id))
            .onSuccess { report = it }.onFailure { error = it.message }
        busy = false
    }
    val dismiss = { if (!saving) close() }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        GlassBottomSheet(visible = true, title = server?.let { "编辑「${it.name}」" } ?: "添加音乐服务器", onDismiss = dismiss) {
            Column(verticalArrangement = Arrangement.spacedBy(L.spaceXlDp)) {
                Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(L.spaceLgDp)) {
                    SubAddressField("地址", address) { if (!saving) address = it }
                    Text(root?.let { "会问 $it" } ?: "服务器网页的地址，带端口；反向代理有子路径的，子路径也写上", color = p.ink2, fontSize = T.caption)
                    val host = runCatching { java.net.URI(app?.activeBaseUrl().orEmpty()).host }.getOrNull()
                    if (server == null && host != null) {
                        Text("也装在这台 NAS 上？", color = p.ink2)
                        FlowRow { for ((brand, port) in listOf("Navidrome" to 4533, "Gonic" to 4747, "Airsonic" to 4040)) {
                            PwaButton("$brand :$port", small = true, enabled = !saving, onClick = { address = "http://$host:$port" })
                        } }
                    }
                    SubAddressField("用户名", user) { if (!saving) user = it }
                    if (reveal) SubAddressField("密码", password) { if (!saving) password = it }
                    else SubPasswordField(if (server == null) "密码" else "密码（不改就留空）", password, !saving) { password = it }
                    PwaButton(if (reveal) "隐藏密码" else "显示密码", small = true, onClick = { reveal = !reveal })
                    SubAddressField("名字（可不填）", name) { if (!saving) name = it }
                    if (same && report == null) Text("地址和账号没改，只改名字不用再试", color = p.ink2)
                    else if (!ready) Text("填好地址、用户名和密码，就自动连上试一遍", color = p.ink2)
                    else ServerSteps(report, busy)
                    error?.let { Text(it, color = p.bad) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(L.spaceMdDp)) {
                    PwaButton(if (busy) "正在试" else if (report == null) "试一下" else "再试一次", enabled = ready && !saving && !busy, onClick = { round++ })
                    PwaButton(if (saving) "正在保存" else if (server == null) "加入音源" else "保存", kind = PwaBtnKind.Primary,
                        enabled = ready && !busy && !saving && (same || report?.optBoolean("ok") == true), onClick = {
                            saving = true
                            scope.launch {
                                AdminApiHelper.requestJson(app, if (server == null) "POST" else "PUT", serversPath + (server?.let { "/${it.id}" } ?: ""), body())
                                    .onSuccess { saved(it); SourceCatalog.notifySourcesChanged() }.onFailure { error = it.message }
                                saving = false
                            }
                        })
                }
            }
        }
    }
}

@Composable
internal fun ServerSteps(report: JSONObject?, busy: Boolean, library: Boolean = false) {
    val p = LocalPalette.current
    val steps = report?.optJSONArray("steps")
    if (busy) PlaybackSpinner()
    val order = listOf("address" to "地址", "connect" to "连接", "signin" to "登录", "library" to "曲库", "search" to "搜歌")
    var shown by remember(report) { mutableIntStateOf(0) }
    LaunchedEffect(report) { repeat(steps?.length() ?: 0) { delay(120); shown++ } }
    for ((key, label) in if (library) order.take(4) else order) {
        val step = (0 until shown).mapNotNull { steps?.optJSONObject(it) }.find { it.optString("name") == key }
        Text(listOfNotNull(label, step?.optString("detail"), step?.let { "${it.optInt("ms")} ms" }).joinToString(" · "),
            color = if (step == null) p.ink3 else if (step.optBoolean("ok")) p.ok else p.bad, fontSize = T.caption)
        if (step?.optBoolean("ok") == false) Text(when (key) {
            "address" -> "地址要像 http://192.168.1.10:4533，或者服务器的域名。"
            "connect" -> "容器里的 localhost 指的是容器自己。请填局域网地址、端口和反向代理子路径。"
            "signin" -> "请用服务器网页的用户名和密码，只有单点登录的账号接不进来。"
            "library" -> "登录成功了，但读不到歌：等服务器扫完曲库，或者看看这个账号有没有音乐库的权限。"
            else -> "等它扫完曲库再试。"
        }, color = p.ink2, fontSize = T.caption)
    }
    report?.optString("error")?.takeIf { it.isNotBlank() }?.let { Text(it, color = p.bad) }
    report?.optJSONObject("info")?.let { info ->
        Text(listOf(info.optString("type"), info.optString("server_version"), info.optString("api"),
            if (info.has("songs")) "${info.optInt("songs")} 首歌" else "").filter(String::isNotBlank).joinToString(" · "), color = p.ink)
    }
    report?.optJSONArray("samples")?.let { samples ->
        if (samples.length() > 0) Text("服务器里的几首歌", color = p.ink)
        for (i in 0 until samples.length()) samples.optJSONObject(i)?.let { Text("${it.optString("title")} · ${it.optString("artist")}", color = p.ink2) }
    }
}
