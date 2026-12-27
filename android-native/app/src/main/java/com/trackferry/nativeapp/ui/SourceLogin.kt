package com.trackferry.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.DesignTokens.Layout as L
import com.trackferry.nativeapp.design.DesignTokens.TypeSize as T
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.network.AdminApiHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONObject

internal fun fillHint(fill: JSONObject): String {
    if (!fill.optBoolean("on")) return "关着：缺的封面显示占位图"
    return "到开着的平台上找同一首的封面和歌词" + when {
        fill.optBoolean("running") && fill.has("left") -> "，正在找，还剩 ${fill.optInt("left")} 张专辑"
        fill.optInt("missing") > 0 -> "，还有 ${fill.optInt("missing")} 首没有封面"
        fill.has("missing") -> "，曲库都有封面了"
        else -> ""
    }
}

@Composable
internal fun SourceRate(ok: Int, failed: Int) {
    val total = ok + failed
    if (total <= 0) return
    val p = LocalPalette.current
    Column(Modifier.padding(horizontal = L.spaceMdDp)) {
        Box(Modifier.width(L.nowBarHeightDp).height(L.spaceXsDp).background(p.line)) {
            if (ok > 0) Box(Modifier.fillMaxWidth(ok.toFloat() / total).fillMaxHeight().background(p.ok))
        }
        Text("$ok / $total", color = p.ink2, fontSize = T.micro)
    }
}

private suspend fun decodeLoginImage(bytes: ByteArray) = withContext(Dispatchers.Default) {
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}

@Composable
internal fun rememberCaptcha(bytes: ByteArray?): android.graphics.Bitmap? = key(bytes) {
    produceState<android.graphics.Bitmap?>(null) {
        if (bytes != null) value = playbackResult { decodeLoginImage(bytes) }.getOrNull()
    }.value
}

@Composable
internal fun LocalQr(text: String, label: String) {
    val grid = remember(text) { playbackResult { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 1, 1) }.getOrNull() }
    if (grid == null) { Text("无法生成二维码", color = LocalPalette.current.bad); return }
    Canvas(Modifier.size(L.playerCoverDp).background(Color.White).semantics { contentDescription = label }) {
        val step = kotlin.math.floor(size.minDimension / grid.width)
        val pad = (size.minDimension - step * grid.width) / 2
        for (y in 0 until grid.height) for (x in 0 until grid.width) if (grid[x, y]) {
            drawRect(Color.Black, Offset(pad + x * step, pad + y * step), Size(step, step))
        }
    }
}

@Composable
internal fun NeteaseLogin(app: TrackFerryApp?, close: () -> Unit, done: (JSONObject) -> Unit) {
    val p = LocalPalette.current
    var paste by remember { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    var url by remember(round, paste) { mutableStateOf("") }
    var state by remember(round, paste) { mutableStateOf("") }
    var error by remember(round, paste) { mutableStateOf<String?>(null) }
    var secret by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val session = LocalListSession.current
    val path = "/api/sources/netease/qr"
    LaunchedEffect(paste, round, session) {
        if (paste) return@LaunchedEffect
        playbackResult {
            url = AdminApiHelper.requestJson(app, "POST", path).getOrThrow().getString("url")
            while (state != "expired") {
                delay(2000)
                val reply = AdminApiHelper.requestJson(app, "GET", path).getOrThrow()
                state = reply.getString("state")
                if (state == "done") { done(reply.getJSONObject("account")); break }
            }
        }.onFailure { error = it.message ?: "获取二维码失败" }
    }
    DisposableEffect(session) { onDispose {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { if (session?.current() == true) playbackResult { session.request("DELETE", path) } }
    } }
    Dialog(onDismissRequest = close) {
        Column(Modifier.background(p.elevated, RoundedCornerShape(L.playerCoverRadiusDp)).verticalScroll(rememberScrollState()).padding(L.gutterDp),
            verticalArrangement = Arrangement.spacedBy(L.spaceXlDp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("登录网易云音乐", color = p.inkBright, fontSize = T.sheetTitle)
            if (paste) {
                Text("电脑浏览器打开 music.163.com 并登录\n按 F12，进“应用程序 → Cookie”\n复制 MUSIC_U 那一行的值，贴到这里", color = p.ink2)
                SubPasswordField(label = "MUSIC_U", value = secret, onValueChange = { secret = it }, enabled = !busy)
                PwaButton(if (busy) "正在核对…" else "登录", enabled = !busy && secret.isNotBlank(), onClick = {
                    busy = true
                    scope.launch {
                        AdminApiHelper.requestJson(app, "POST", "/api/sources/netease/account", JSONObject().put("cookie", secret.trim()))
                            .onSuccess(done).onFailure { error = it.message ?: "登录失败" }
                        busy = false
                    }
                })
            } else {
                if (error != null || state == "expired") PwaButton("换一张", onClick = { round++ })
                else if (url.isNotBlank()) {
                    LocalQr(url, "网易云登录二维码")
                    val clipboard = LocalClipboard.current
                    PwaButton("复制链接", kind = PwaBtnKind.Quiet, onClick = {
                        val link = android.content.ClipData.newPlainText("网易云登录二维码", url)
                        scope.launch { clipboard.setClipEntry(ClipEntry(link)) }
                    })
                } else PlaybackSpinner()
                if (error == null) Text(when {
                    state == "expired" -> "二维码过期了"
                    state == "scanned" -> "扫到了，在手机上点确认"
                    url.isBlank() -> "正在取二维码"
                    else -> "用网易云音乐 App 扫一扫"
                }, color = p.ink)
            }
            error?.let { Text(it, color = p.bad) }
            PwaButton(if (paste) "改用扫码" else "扫码登不上？粘贴凭据", enabled = !busy, onClick = { paste = !paste })
            Text("登录凭据只留在这台机器的 data/private", color = p.ink3, fontSize = T.caption)
            PwaButton("关闭", kind = PwaBtnKind.Quiet, onClick = close)
        }
    }
}

@Composable
internal fun XiaomiQr(app: TrackFerryApp?, linked: (JSONObject) -> Unit) {
    val p = LocalPalette.current
    var round by remember { mutableIntStateOf(0) }
    var backup by remember(round) { mutableStateOf(false) }
    var session by remember(round) { mutableStateOf<JSONObject?>(null) }
    var error by remember(round) { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val id = session?.optString("id").orEmpty()
    val state = session?.optString("state")
    val expires = remember(session) { runCatching { java.time.Instant.parse(session?.optString("expires_at")).toEpochMilli() }.getOrNull() }
    val remaining = expires?.let { ((it - now) / 1000).coerceAtLeast(0) }
    val expired = state == "expired" || state == "pending" && remaining == 0L
    LaunchedEffect(round) {
        val path = "/api/xiaomi/qr"
        playbackResult {
            val pending = if (round == 0) AdminApiHelper.requestJson(app, "GET", path).getOrNull() else null
            session = pending?.takeIf { it.optString("state") == "pending" && runCatching {
                java.time.Instant.parse(it.optString("expires_at")).toEpochMilli() > System.currentTimeMillis() + 5000
            }.getOrDefault(false) } ?: AdminApiHelper.requestJson(app, "POST", path).getOrThrow()
        }.onFailure { error = it.message ?: "启动扫码登录失败" }
    }
    LaunchedEffect(id, expired, state) {
        if (id.isBlank() || expired || state == "failed") return@LaunchedEffect
        if (state == "linked") {
            AdminApiHelper.requestJson(app, "GET", "/api/xiaomi").onSuccess { linked(it.optJSONObject("account") ?: it) }
                .onFailure { error = it.message }
            return@LaunchedEffect
        }
        while (true) {
            delay(1500)
            AdminApiHelper.requestJson(app, "GET", "/api/xiaomi/qr").onSuccess {
                session = if (it.optString("id") == id) it else JSONObject().put("state", "expired")
            }.onFailure { if ((it as? com.trackferry.nativeapp.network.AdminApiException)?.statusCode == 404) session = JSONObject().put("state", "expired") }
        }
    }
    LaunchedEffect(id, expired, state) { while (id.isNotBlank() && !expired && state == "pending") { now = System.currentTimeMillis(); delay(1000) } }
    val bitmap by produceState<android.graphics.Bitmap?>(null, id, backup) {
        value = null
        if (id.isBlank()) return@produceState
        val path = "/api/xiaomi/qr.png?id=" + java.net.URLEncoder.encode(id, "UTF-8") + if (backup) "&backup=1" else ""
        value = AdminApiHelper.requestBytes(app, "GET", path).getOrNull()?.let { decodeLoginImage(it) }
        if (value == null) { if (!backup) backup = true else error = "二维码图片加载失败" }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(L.spaceLgDp)) {
        when {
            expired -> Text("二维码已过期", color = p.bad)
            state == "failed" -> Text(session?.optString("error").orEmpty().ifBlank { "扫码成功，但没能完成关联" }, color = p.bad)
            state == "confirming" -> Text("已确认登录，正在换取音箱权限并读取音箱列表…", color = p.ink)
            error != null -> Text(error.orEmpty(), color = p.bad)
            bitmap == null -> PlaybackSpinner()
            else -> androidx.compose.foundation.Image(bitmap!!.asImageBitmap(), "小米登录二维码", Modifier.size(L.playerCoverDp * 2))
        }
        Text("1. 用手机打开米家 App，点首页右上角的＋ → 扫一扫。\n2. 扫描二维码，在手机上点确认登录。\n3. 请用绑定了小爱音箱的那个小米账号，账号不对会找不到音箱。", color = p.ink2, fontSize = T.caption)
        if (!expired && remaining != null && state == "pending") Text("二维码 $remaining 秒后过期", color = p.ink2)
        Row {
            if (state != "confirming") PwaButton(if (expired) "刷新二维码" else "换一张", small = true, onClick = { round++ })
            if (id.isNotBlank() && !expired && !backup) PwaButton("换用备用码", small = true, onClick = { backup = true })
        }
    }
}
