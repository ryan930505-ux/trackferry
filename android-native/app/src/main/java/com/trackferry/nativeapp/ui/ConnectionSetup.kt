package com.trackferry.nativeapp.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.model.RouteKind
import com.trackferry.nativeapp.network.AdminApiHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 跨越关 Wi-Fi / 离线重组的流量验证草稿存储（按 serverId 隔离）。
 * 解决关掉 Wi-Fi 用流量验证时，父级切换离线视图把 ConnectionSetup 销毁导致验证编号丢失的问题（#06）。
 */
internal object ConnectionSetupDraftStore {
    data class Draft(
        val net: JSONObject? = null,
        val editing: Boolean = false,
        val awayDraft: String = "",
        val check: JSONObject? = null,
        val verify: JSONObject? = null,
        val phoneOk: Boolean = false,
        val httpOk: Boolean = false,
        val notice: String? = null,
    )

    private val drafts = mutableMapOf<String, Draft>()

    fun get(serverKey: String): Draft = drafts[serverKey] ?: Draft()

    fun save(serverKey: String, draft: Draft) {
        drafts[serverKey] = draft
    }

    fun hasActiveFlow(serverKey: String): Boolean {
        val d = drafts[serverKey] ?: return false
        return d.editing || d.verify != null || d.check != null
    }
}

/** 管理员设置在家、在外地址：填网址 → 检测 → 连不上时用手机流量验证 → 看各设备是否就绪。 */
@Composable
internal fun ConnectionSetup(app: TrackFerryApp, picked: String?, onPicked: () -> Unit, onDiscover: () -> Unit) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val serverConfig by app.serverConfig.collectAsState()
    val routeStatus by app.routeStatus.collectAsState()
    val isOffline = routeStatus.kind == RouteKind.Offline
    val serverKey = serverConfig.serverId.ifBlank { serverConfig.lanUrl.ifBlank { "default" } }
    val initialDraft = remember(serverKey) { ConnectionSetupDraftStore.get(serverKey) }

    var net by remember(serverKey) { mutableStateOf(initialDraft.net) }
    var editing by remember(serverKey) { mutableStateOf(initialDraft.editing) }
    var awayDraft by remember(serverKey) { mutableStateOf(initialDraft.awayDraft) }
    var check by remember(serverKey) { mutableStateOf(initialDraft.check) }
    var verify by remember(serverKey) { mutableStateOf(initialDraft.verify) }
    var phoneOk by remember(serverKey) { mutableStateOf(initialDraft.phoneOk) }
    var httpOk by remember(serverKey) { mutableStateOf(initialDraft.httpOk) }
    var homeOpen by remember(serverKey) { mutableStateOf(false) }
    var homeDraft by remember(serverKey) { mutableStateOf("") }
    var deleting by remember(serverKey) { mutableStateOf(false) }
    var busy by remember(serverKey) { mutableStateOf(false) }
    var notice by remember(serverKey) { mutableStateOf(initialDraft.notice) }

    fun persistDraft() {
        ConnectionSetupDraftStore.save(
            serverKey,
            ConnectionSetupDraftStore.Draft(
                net = net,
                editing = editing,
                awayDraft = awayDraft,
                check = check,
                verify = verify,
                phoneOk = phoneOk,
                httpOk = httpOk,
                notice = notice,
            ),
        )
    }

    LaunchedEffect(net, editing, awayDraft, check, verify, phoneOk, httpOk, notice) {
        persistDraft()
    }

    suspend fun load() {
        if (isOffline) return
        AdminApiHelper.requestJson(app, "GET", "/api/network", null).onSuccess { net = it }
    }
    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        notice = null
        scope.launch { try { block() } finally { busy = false } }
    }
    suspend fun saved(next: JSONObject, message: String) {
        net = next
        check = null
        verify = null
        phoneOk = false
        httpOk = false
        editing = false
        homeOpen = false
        notice = message
        app.refreshCurrentMe()
    }

    // 点了发现的实例：填进去，直接打开“修改”
    LaunchedEffect(picked) {
        if (picked != null) {
            homeDraft = picked
            homeOpen = true
            onPicked()
        }
    }

    // 在线时定期拉取网络状态与各设备就绪清单；离线切回在线时自动继续
    LaunchedEffect(serverKey, isOffline) {
        if (isOffline) return@LaunchedEffect
        while (true) {
            load()
            delay(5_000)
        }
    }

    // 在线且仍有原 verify_id 时继续轮询手机流量验证结果（关 Wi-Fi 期间暂停，连回 Wi-Fi 后自动继续查原编号）
    LaunchedEffect(verify, phoneOk, isOffline) {
        val id = verify?.optString("id").orEmpty()
        while (id.isNotBlank() && !phoneOk && !isOffline) {
            AdminApiHelper.requestJson(app, "GET", "/api/network/verify-status/$id", null).onSuccess {
                if (it.optBoolean("verified")) phoneOk = true
                else if (it.optBoolean("expired")) { verify = null; notice = "验证已过期，请重新检测" }
            }
            if (!phoneOk && verify != null) delay(2_000)
        }
    }

    val away = net?.optString("away_url").orEmpty()
    val awayClientOk = net?.optBoolean("away_client_ok", false) == true
    val awayVerified = net?.optBoolean("away_verified", false) == true
    val gap = DesignTokens.Layout.trackCoverRadiusDp

    @Composable
    fun note(text: String, color: Color = palette.ink2) = Text(text, color = color, fontSize = DesignTokens.TypeSize.micro)

    @Composable
    fun actions(content: @Composable () -> Unit) = Row(
        Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(gap),
    ) { content() }

    suspend fun save(force: Boolean) {
        val c = check ?: return
        val body = JSONObject().put("url", c.optString("url"))
            .put("client_ok", phoneOk || c.optBoolean("client_ok")).put("stream_ok", c.optBoolean("stream_ok"))
            .put("verified", phoneOk || c.optBoolean("can_save")).put("allow_http", httpOk).put("force_unverified", force)
        if (phoneOk) body.put("verify_id", verify?.optString("id").orEmpty())
        AdminApiHelper.requestJson(app, "PUT", "/api/network/away", body)
            .onSuccess {
                val resVerified = it.optBoolean("away_verified", false)
                val resClientOk = it.optBoolean("away_client_ok", false)
                val resStreamOk = it.optBoolean("away_stream_ok", false)
                val resInUse = it.optString("away_in_use")
                val resCanTranscode = it.optBoolean("can_transcode", true)
                val msg = when {
                    resInUse.isNotBlank() -> "新网址还没验证，各设备先继续用原来的"
                    !resVerified -> "已记下新网址（还没验证），请改用流量或外网打开一次完成验证"
                    !resClientOk && resStreamOk -> "已保存：这个网址目前只开放了取歌路径（可供外地音箱取流），手机和电脑还不能直接连接"
                    resClientOk && !resStreamOk -> if (!resCanTranscode) {
                        "已保存：手机和电脑在外面可用（当前转不了码，在外放原文件）；音箱取歌路径暂不可用"
                    } else {
                        "已保存：手机和电脑在外面可用，会自动切换；音箱取歌路径暂不可用"
                    }
                    !resCanTranscode -> "设好了，会自动切换。现在转不了码，在外也放原文件，比较费流量"
                    else -> "设好了。在家听原文件，在外最高 320k，会自动切换。其他手机和电脑出门前，在家打开一次就能用"
                }
                saved(it, msg)
            }
            .onFailure { notice = it.message ?: "保存失败" }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
        if (isOffline) {
            note("当前已断开家里网络：若正在用手机流量验证，打开下方「用流量打开」看到「能打开」后，连回 Wi-Fi 即可自动继续。", palette.stone)
        }
        val canEdit = net?.optBoolean("can_edit", true) != false
        val home = net?.optString("home_url").orEmpty().ifBlank { serverConfig.lanUrl }
        note((if (away.isBlank()) "地址　" else "在家　") + home.ifBlank { "还没有设置" }, palette.ink)
        if (canEdit) actions {
            SubActionPill("修改", enabled = !busy) { homeDraft = home; homeOpen = true }
            SubActionPill("查找家里服务器") { onDiscover() }
        }
        if (canEdit) for ((field, action) in listOf("suggest_home_url" to "使用", "ip_changed_url" to "更新")) {
            val next = net?.optString(field).orEmpty()
            if (next.isNotEmpty()) {
                note(if (field == "suggest_home_url") "建议把在家地址设为 $next" else "在家地址似乎已不是本机当前 IP，建议改用 $next")
                SubActionPill(action, enabled = !busy && !isOffline) { run {
                    AdminApiHelper.requestJson(app, "PUT", "/api/network/home", JSONObject().put("url", next))
                        .onSuccess { saved(it, "已保存") }.onFailure { notice = it.message }
                } }
            }
        }
        if (homeOpen) UpdateDialog("在家地址", { if (!busy) homeOpen = false }) {
        SubAddressField(label = "填家里局域网里打开 TrackFerry 的地址", value = homeDraft, onValueChange = { homeDraft = it })
        actions {
            SubActionPill("保存", enabled = !busy && !isOffline) {
                run {
                    AdminApiHelper.requestJson(app, "PUT", "/api/network/home", JSONObject().put("url", homeDraft.trim()))
                        .onSuccess { saved(it, "已保存。连得上这个地址时，这台手机会自动换过去") }
                        .onFailure { notice = it.message ?: "保存失败" }
                }
            }
        }
        notice?.let { note(it) }
        }

        if (!editing && net != null && canEdit) {
            if (away.isBlank()) {
                actions { SubActionPill("在外面也想听？", enabled = !isOffline) { awayDraft = net?.optString("prefill_away").orEmpty(); editing = true } }
            } else {
                note("在外　" + away.substringAfter("://"), palette.ink)
                if (!awayVerified) {
                    note("还没验证", palette.teal)
                    net?.optString("away_in_use")?.takeIf { it.isNotBlank() }?.let { note("新网址还没验证，各设备先继续用 $it") }
                    SubActionPill("去验证", enabled = !isOffline) { awayDraft = away; editing = true }
                }
                else if (!awayClientOk) note("这个网址只开放了取歌，手机和电脑还用不了", palette.teal)
                // 服务端只在 IPv4 上监听、在外地址只能走 IPv6 时，服务端给出打开办法和风险。
                net?.optString("ipv6_hint")?.takeIf { it.isNotBlank() }?.let { note(it, palette.bad) }
                actions {
                    SubActionPill("修改", enabled = !isOffline) { awayDraft = away; editing = true }
                    SubActionPill("删除在外地址", enabled = !isOffline) { deleting = true }
                }
            }
        }
        if (deleting) {
            note(if (net?.optBoolean("using_away") == true) "你现在就在用它，删除后这台设备会断开。" else "删除后，在外面就打不开了。", palette.bad)
            actions {
                SubActionPill("确认删除", enabled = !busy && !isOffline) {
                    run {
                        deleting = false
                        AdminApiHelper.requestJson(app, "DELETE", "/api/network/away", null)
                            .onSuccess { saved(it, "已删除在外地址") }
                            .onFailure { notice = it.message ?: "删除失败" }
                    }
                }
                SubActionPill("取消") { deleting = false }
            }
        }

        if (editing) UpdateDialog("在外面也想听", {
            if (!busy) { editing = false; check = null; verify = null; phoneOk = false; httpOk = false }
        }) {
            if (check == null) {
            SubAddressField(label = "在外面用哪个网址打开 TrackFerry？例如 https://music.example.com", value = awayDraft) {
                awayDraft = it
                check = null
                verify = null
                phoneOk = false
                httpOk = false
            }
            actions {
                SubActionPill(if (busy) "正在检测…" else "检测并继续", accent = check == null, enabled = !busy && !isOffline && awayDraft.isNotBlank()) {
                    run {
                        check = null
                        verify = null
                        phoneOk = false
                        httpOk = false
                        AdminApiHelper.requestJson(app, "POST", "/api/network/check", JSONObject().put("url", awayDraft.trim()))
                            .onSuccess { c ->
                                check = c
                                if (c.optString("status") == "unreachable") {
                                    AdminApiHelper.requestJson(app, "POST", "/api/network/verify/start", JSONObject().put("url", c.optString("url")))
                                        .onSuccess { verify = it }
                                }
                            }
                            .onFailure { notice = it.message ?: "检测失败" }
                    }
                }
                SubActionPill("取消") { editing = false; check = null; verify = null; phoneOk = false; httpOk = false }
            }
            note("还没有网址？先给 NAS 配好公网域名、DDNS 或内网穿透，把整个网址转发到 TrackFerry 的端口，并尽量开启 HTTPS。")
        }

        check?.let { c ->
            val usable = phoneOk || c.optBoolean("can_save")
            val needsHttpOk = c.optBoolean("insecure_http") && !httpOk
            note(if (phoneOk) "手机已经打开，可以用" else c.optString("message"), if (usable) palette.ok else palette.ink)
            c.optString("ipv6_hint").takeIf { it.isNotBlank() && !phoneOk }?.let { note(it, palette.bad) }
            verify?.takeIf { !phoneOk }?.let { v ->
                v.optString("verify_url").takeIf { it.isNotBlank() }?.let { LocalQr(it, "手机流量验证二维码") }
                note("关掉手机 Wi-Fi，点「用流量打开」，看到「能打开」后连回 Wi-Fi 回到这里。")
                actions {
                    SubActionPill("用流量打开", accent = true) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(v.optString("verify_url"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { notice = "没有可用的浏览器" }
                    }
                }
            }
            if (c.optString("status") != "other_service") actions {
                when {
                    needsHttpOk -> SubActionPill("没有加密，密码可能被看到，仍要用") { httpOk = true }
                    usable -> SubActionPill("保存在外地址", accent = true, enabled = !busy && !isOffline) { run { save(false) } }
                    else -> SubActionPill("仍然保存", enabled = !busy && !isOffline) { run { save(true) } }
                }
            }
            if (verify == null && !phoneOk && c.optString("status") != "other_service") {
                PwaButton("用手机流量再验证一次", enabled = !busy && !isOffline, onClick = { run {
                    AdminApiHelper.requestJson(app, "POST", "/api/network/verify/start", JSONObject().put("url", c.optString("url")))
                        .onSuccess { verify = it }.onFailure { notice = it.message }
                } })
            }
            SubActionPill("换个网址", enabled = !busy) { check = null; verify = null; phoneOk = false; httpOk = false }
        }
        notice?.let { note(it) }
        }

        val devices = net?.optJSONArray("devices")
        // 仅在客户端在外地址真正可用（或已验证且客户端可用）时展示「手机和电脑」就绪列表（#15）
        if (away.isNotBlank() && awayClientOk && devices != null && devices.length() > 0) {
            note("手机和电脑")
            for (i in 0 until devices.length()) {
                val d = devices.optJSONObject(i) ?: continue
                val state = when (d.optString("status")) {
                    "ready" -> "已就绪"
                    "need_update" -> "需要更新"
                    else -> "在家打开一次"
                }
                note(d.optString("name") + "　" + state, palette.ink)
            }
        }
        notice?.let { note(it, palette.teal) }
    }
}
