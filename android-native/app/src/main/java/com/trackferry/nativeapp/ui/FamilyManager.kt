package com.trackferry.nativeapp.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfSwitch
import com.trackferry.nativeapp.design.spec
import com.trackferry.nativeapp.network.AdminApiHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

private fun JSONArray.rows() = List(length()) { getJSONObject(it) }

private fun JSONObject.ids(field: String): Set<String> {
    val values = optJSONArray(field) ?: return emptySet()
    return List(values.length()) { values.getString(it) }.toSet()
}

private fun pathPart(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

@Composable
internal fun FamilyDialog(onDismiss: () -> Unit, title: String = "家庭成员", content: @Composable () -> Unit) {
    UpdateDialog(title, onDismiss) {
        val gutter = DesignTokens.Layout.gutterDp
        Column(Modifier.fillMaxWidth().spec("family.manager", DesignTokens.Layout.nowBarRadiusDp,
            TextStyle(fontSize = DesignTokens.TypeSize.body), gutter, gutter).padding(horizontal = gutter),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp)) {
            content()
        }
    }
}

@Composable
private fun FamilyOption(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp)) {
        Text(label, modifier = Modifier.weight(1f), color = LocalPalette.current.ink, fontSize = DesignTokens.TypeSize.body)
        TfSwitch(checked, change, Modifier.semantics { contentDescription = label }, enabled)
    }
}

@Composable
internal fun FamilyManager(app: TrackFerryApp, grantsOnly: Boolean = false, onDismiss: () -> Unit) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    var users by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var lists by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var speakers by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var devices by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var selected by remember { mutableStateOf<Long?>(null) }
    var tab by remember { mutableStateOf(if (grantsOnly) "闹钟授权" else "资料") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    var revision by remember { mutableStateOf(0) }
    val account = remember { app.serverConfig.value }

    suspend fun request(method: String, path: String, body: JSONObject? = null): JSONObject {
        val current = app.serverConfig.value
        check(current.serverId == account.serverId && current.deviceToken == account.deviceToken &&
            app.currentMe.value.canSettings && app.currentMe.value.isAdmin) { "账号已变化，请重新打开" }
        return AdminApiHelper.requestJson(app, method, path, body).getOrThrow()
    }

    fun select(id: Long?) {
        if (busy) return
        notice = ""
        selected = id
        tab = "资料"
    }

    fun write(message: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        notice = ""
        scope.launch {
            try {
                action()
                failed = false
                notice = message
                revision++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failed = true
                notice = error.message ?: "保存失败"
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(revision, selected, tab) {
        busy = true
        try {
            users = request("GET", "/api/users").getJSONArray("users").rows()
            when (tab) {
                "歌单" -> lists = request("GET", "/api/library/playlists?source=all")
                    .getJSONArray("playlists").rows().filterNot { it.optBoolean("read_only") }
                "闹钟音箱", "闹钟授权" -> speakers = request("GET", "/api/devices").getJSONArray("devices").rows()
                    .filter { it.optBoolean("in_account") && it.optString("device_id").isNotBlank() }
                "设备" -> devices = request("GET", "/api/users/$selected/devices").getJSONArray("devices").rows()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            users = emptyList()
            failed = true
            notice = error.message ?: "读取失败"
        } finally {
            busy = false
        }
    }
    val current = users.firstOrNull { it.optLong("id") == selected }
    val member = current?.optString("role") == "member"

    fun alarms(user: JSONObject, ids: Set<String>) = write("闹钟权限已更新") {
        request("PUT", "/api/users/${user.getLong("id")}/alarm-devices", JSONObject().put("device_ids", JSONArray(ids)))
    }
    FamilyDialog({ if (!busy) onDismiss() }, if (grantsOnly) "闹钟授权" else "家庭成员") {
        if (!grantsOnly && (selected != null || tab == "闹钟授权")) SubActionPill("全部成员") { select(null) }
        if (notice.isNotBlank()) Text(notice, color = if (failed) palette.bad else palette.ok, fontSize = DesignTokens.TypeSize.caption)
        if (busy) Text("正在处理…", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
        if (users.isEmpty()) {
            if (!busy) SubActionPill("重新读取") { notice = ""; revision++ }
            return@FamilyDialog
        }
        if (selected == null && tab != "闹钟授权") {
            for (user in users) {
                val details = if (user.optString("role") == "admin") "全部权限" else
                    "${user.ids("list_ids").size} 张歌单 · ${user.ids("alarm_devices").size} 台闹钟音箱"
                Column(Modifier.fillMaxWidth().background(palette.elevated, RoundedCornerShape(DesignTokens.Layout.spaceLgDp)).padding(horizontal = DesignTokens.Layout.spaceXlDp).clickable(enabled = !busy) { select(user.getLong("id")) }
                    .padding(vertical = DesignTokens.Layout.spaceSmDp)) {
                    Text(user.optString("display_name") + (if (user.optString("role") == "admin" && user.optString("display_name") != "管理员") " · 管理员" else "") + if (user.optBoolean("disabled")) " · 已停用" else "",
                        color = palette.inkBright, fontSize = DesignTokens.TypeSize.body)
                    Text(details, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                }
            }
            SubActionPill("添加成员", accent = true) { select(0L) }
            SubActionPill("闹钟授权") { if (!busy) tab = "闹钟授权" }
            return@FamilyDialog
        }
        if (selected != 0L && tab != "闹钟授权") {
            if (current == null) return@FamilyDialog
            Text(current.optString("display_name"), color = palette.inkBright, fontSize = DesignTokens.TypeSize.bodyLarge)
            Text("用户名 ${current.optString("username")}" + current.optString("created_at").takeIf(String::isNotBlank)?.let { " · ${agoOf(it)}加入" }.orEmpty(), color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
            SegmentedRow(if (member) listOf("资料", "歌单", "闹钟音箱", "设备") else listOf("资料", "设备"), tab) {
                if (!busy) { tab = it; notice = ""; devices = emptyList() }
            }
        }
        key(selected, tab) {
            when (tab) {
                "资料" -> {
                    var name by remember { mutableStateOf(current?.optString("display_name").orEmpty()) }
                    var login by remember { mutableStateOf(current?.optString("username").orEmpty()) }
                    var password by remember { mutableStateOf("") }
                    var confirming by remember { mutableStateOf(false) }
                    var reveal by remember { mutableStateOf(false) }
                    val add = selected == 0L
                    if (add) {
                        SubAddressField("用户名（1 至 20 个字，不含空格）", login) { login = it.take(20) }
                        SubAddressField("显示名", name) { name = it.take(20) }
                    }
                    @Composable fun passwordField() {
                        val label = if (member) "新密码（至少 8 位）" else "初始密码（至少 8 位）"
                        if (reveal) SubAddressField(label, password) { password = it }
                        else SubPasswordField(label, password) { password = it }
                        PwaButton(if (reveal) "隐藏" else "显示", small = true, onClick = { reveal = !reveal })
                    }
                    if (add) passwordField()
                    if (selected == 0L) {
                        SubActionPill("添加成员", accent = true) {
                            write("已添加，可继续分配权限") {
                                require(login.isNotBlank() && login.none(Char::isWhitespace) && password.length >= 8) { "请检查用户名和密码长度" }
                                val result = request("POST", "/api/users", JSONObject().put("username", login).put("display_name", name.trim()).put("password", password))
                                password = ""
                                selected = result.getLong("id")
                            }
                        }
                    } else if (current != null) {
                        SubAddressField("显示名", name) { name = it.take(20) }
                        Text("家里看到的名字，比如歌单「由谁管理」。", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                        SubActionPill("保存", enabled = !busy && name.isNotBlank() && name.trim() != current.optString("display_name")) {
                            write("显示名已保存") { request("PATCH", "/api/users/$selected", JSONObject().put("display_name", name.trim())) }
                        }
                        SettingThinDivider()
                        SubAddressField("用户名", login) { login = it.take(20) }
                        Text("登录时填的名字，不区分大小写。改了以后已登录的设备不受影响，下次登录用新的。", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                        SubActionPill("保存", enabled = !busy && login.isNotBlank() && login.none(Char::isWhitespace) && login != current.optString("username")) {
                            write("用户名已改为 $login") { request("PATCH", "/api/users/$selected", JSONObject().put("username", login)) }
                        }
                        SettingThinDivider()
                        if (!member) Text("管理员拥有全部权限，歌单和闹钟不用单独授权。忘记密码可以在 NAS 上运行 reset-admin 重设。", color = palette.ink2)
                        if (member) {
                            Text("重设后这个成员所有设备都会退出登录，要用新密码重新登录。", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                            passwordField()
                            SubActionPill("重设密码") {
                                write("密码已重设") {
                                    require(password.length >= 8) { "密码至少 8 位" }
                                    request("PUT", "/api/users/$selected/password", JSONObject().put("password", password))
                                    password = ""
                                }
                            }
                            FamilyOption("允许登录", !current.optBoolean("disabled"), !busy) { enabled ->
                                write("登录权限已更新") { request("PATCH", "/api/users/$selected", JSONObject().put("disabled", !enabled)) }
                            }
                            if (confirming) Text("将删除账号和登录设备，歌单与闹钟保留给全家。", color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
                            SubActionPill(if (confirming) "确认删除 ${current.optString("display_name")}" else "删除成员…") {
                                if (!confirming) confirming = true else write("成员已删除") {
                                    request("DELETE", "/api/users/$selected")
                                    selected = null
                                }
                            }
                            if (confirming) SubActionPill("取消") { confirming = false }
                        }
                    }
                }
                "歌单" -> if (current != null && member) {
                    var query by remember { mutableStateOf("") }
                    Text("歌单全家共用，谁都能听、能加歌。打开的歌单 ${current.optString("display_name")} 可以改名、删歌、删歌单。一个歌单没指定管理者时谁都能改；指定了，就只有管理者和管理员能改。", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    if (lists.size > 8) SubAddressField("找歌单", query) { query = it }
                    if (!busy && lists.isEmpty()) Text("还没有可以分配的歌单", color = palette.ink2, fontSize = DesignTokens.TypeSize.body)
                    for (list in lists.filter { it.optString("name").contains(query.trim(), true) }) {
                        val guid = list.optString("guid")
                        val managers = users.filter { guid in it.ids("list_ids") }
                        val others = managers.filterNot { it.optLong("id") == selected }.joinToString("、") { it.optString("display_name") }
                        val names = when { managers.isEmpty() -> "谁都能改"; others.isBlank() -> "只有他管"; else -> "$others 也在管" }
                        Text(listOf("${list.optInt("trackCount")} 首", list.optString("from")).filter(String::isNotBlank).joinToString(" · "), color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                        FamilyOption("${list.optString("name")} · $names", guid in current.ids("list_ids"), !busy && !current.optBoolean("disabled")) { on ->
                            write("歌单权限已保存") {
                                val others = managers.map { it.getLong("id") }.filterNot { it == selected }
                                val ids = if (on) others + current.getLong("id") else others
                                request("PUT", "/api/lists/${pathPart(guid)}/managers", JSONObject().put("user_ids", JSONArray(ids)))
                            }
                        }
                    }
                }
                "闹钟音箱", "闹钟授权" -> {
                    val members = users.filter { it.optString("role") == "member" && (current == null || it == current) }
                    if (!busy && speakers.isEmpty()) Text("还没有关联的音箱", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    if (members.isEmpty()) Text("还没有家庭成员", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    Text(if (current == null) "管理员默认全部能管。闹钟响的时候，谁都能说「停止播放」或点停止、延后。"
                        else "打开的音箱上，${current.optString("display_name")} 可以新建、修改、开关、删除和试听闹钟。响铃时谁都可以停止、延后。", color = palette.ink2)
                    if (current != null && speakers.isNotEmpty()) {
                        Text("${current.ids("alarm_devices").size} 台已授权", color = palette.ink2)
                        val ids = speakers.map { it.getString("device_id") }.toSet()
                        val all = current.ids("alarm_devices").containsAll(ids)
                        SubActionPill(if (all) "全部收回" else "全部授权") { alarms(current, if (all) emptySet() else ids) }
                    }
                    Column(Modifier.horizontalScroll(rememberScrollState())) {
                        if (current == null) Row {
                            Text("音箱", Modifier.width(DesignTokens.Layout.listCoverDp), color = palette.ink2)
                            members.forEach { Text(it.optString("display_name"), Modifier.width(DesignTokens.Layout.dockHeightDp), color = palette.ink2) }
                        }
                        for (speaker in speakers) {
                            val id = speaker.getString("device_id")
                            val name = speaker.optString("alias").ifBlank { speaker.optString("name") }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(name + if (speaker.optString("presence") == "online") " · 在线" else " · 离线",
                                    Modifier.width(DesignTokens.Layout.listCoverDp), color = palette.inkBright, fontSize = DesignTokens.TypeSize.body)
                                for (user in members) {
                                    val ids = user.ids("alarm_devices")
                                    Checkbox(id in ids, { enabled -> alarms(user, if (enabled) ids + id else ids - id) },
                                        modifier = Modifier.width(DesignTokens.Layout.dockHeightDp).semantics {
                                            contentDescription = "${user.optString("display_name")} 在 $name 上设闹钟"
                                        }, enabled = !busy)
                                }
                            }
                        }
                    }
                }
                "设备" -> {
                    if (!busy && devices.isEmpty()) Text("还没有登录设备", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    for (device in devices) {
                        val label = device.optString("name")
                        Text(label + if (device.optBoolean("current")) " · 这台" else "", color = palette.ink)
                        val side = when (val route = device.optString("last_link")) { "lan" -> "局域网"; "wan" -> "公网"; else -> route }
                        val last = device.optString("last_seen_at").takeIf(String::isNotBlank)?.let { agoOf(it) + "在用" }
                            ?: device.optString("created_at").takeIf(String::isNotBlank)?.let { agoOf(it) + "登录" }
                        Text(listOfNotNull(if (device.optString("kind") == "web") "网页" else device.optString("platform").ifBlank { "客户端" }, side, last)
                            .filter(String::isNotBlank).joinToString(" · "), color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                        SubActionPill("踢下线", enabled = !busy && !device.optBoolean("current")) {
                            write("「$label」已下线") {
                                request("DELETE", "/api/users/$selected/devices/${pathPart(device.getString("kind"))}/${pathPart(device.getString("id"))}")
                            }
                        }
                    }
                }
            }
        }
    }
}
