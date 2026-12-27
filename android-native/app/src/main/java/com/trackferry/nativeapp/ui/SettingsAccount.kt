package com.trackferry.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.SvgPathIcon
import com.trackferry.nativeapp.model.ClientMeInfo
import com.trackferry.nativeapp.network.AdminApiHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.URLEncoder

/** 「我的账号」卡片的状态，放在设置页里，滚出屏幕也不丢填到一半的密码。 */
internal class MyAccountState {
    var devices by mutableStateOf<List<JSONObject>?>(null) // 还没读到时是 null
    var devicesError by mutableStateOf("")
    var kicking by mutableStateOf("")
    var editing by mutableStateOf(false)
    var current by mutableStateOf("")
    var next by mutableStateOf("")
    var busy by mutableStateOf(false)
    var message by mutableStateOf<Pair<Boolean, String>?>(null)

    suspend fun load(app: TrackFerryApp?) {
        AdminApiHelper.requestJson(app, "GET", "/api/me/devices").onSuccess { root ->
            val arr = root.optJSONArray("devices")
            devices = (0 until (arr?.length() ?: 0)).mapNotNull { arr?.optJSONObject(it) }
            devicesError = ""
        }.onFailure { devicesError = it.message ?: "读取设备失败" }
    }

    fun closeForm() {
        editing = false
        current = ""
        next = ""
    }
}

internal fun accountReport(me: ClientMeInfo) =
    SettingReport(if (me.role == "unknown") null else if (me.isAdmin) "管理员" else "成员")

private fun platformText(d: JSONObject) = when {
    d.optString("kind") == "web" -> "网页浏览器"
    d.optString("platform") == "desktop" -> "桌面客户端"
    d.optString("platform") == "phone" -> "手机客户端"
    d.optString("platform") == "tv" -> "电视客户端"
    else -> "原生客户端"
}

/** 名字、修改密码和登录着的设备。同网页 `MyAccount.tsx`。 */
@Composable
internal fun MyAccountCard(
    app: TrackFerryApp?,
    me: ClientMeInfo,
    state: MyAccountState,
    actionScope: CoroutineScope = rememberCoroutineScope(),
) {
    val palette = LocalPalette.current
    val known = me.role != "unknown"
    val who = if (me.isAdmin) "管理员" else "家庭成员"
    val name = if (me.username.isBlank()) "" else "（${me.username}）"

    fun changePassword() {
        if (state.busy) return
        if (state.current.isBlank() || state.next.length < 8) {
            state.message = false to "请填写当前密码，且新密码至少 8 位"
            return
        }
        if (!AdminApiHelper.isLive(app)) {
            state.closeForm()
            state.message = true to "密码已修改（演示）。"
            return
        }
        state.busy = true
        state.message = null
        actionScope.launch {
            try {
                AdminApiHelper.requestJson(app, "PUT", "/api/me/password", JSONObject().put("current", state.current).put("new", state.next))
                    .onSuccess {
                        state.closeForm()
                        state.message = true to "密码已修改。你的其他设备和浏览器已退出登录。"
                        state.load(app)
                    }
                    .onFailure { state.message = false to (it.message ?: "修改密码失败") }
            } finally {
                state.busy = false
            }
        }
    }

    fun kick(device: JSONObject, key: String) {
        if (state.kicking.isNotEmpty()) return
        if (device.optBoolean("current")) {
            app?.signOut()
            return
        }
        state.kicking = key
        state.message = null
        actionScope.launch {
            try {
                val id = URLEncoder.encode(device.optString("id"), "UTF-8").replace("+", "%20")
                AdminApiHelper.requestJson(app, "DELETE", "/api/me/devices/${device.optString("kind")}/$id")
                    .onSuccess {
                        state.message = true to "已将「${device.optString("name")}」踢下线"
                        state.load(app)
                    }
                    .onFailure { state.message = false to (it.message ?: "没能踢下线，请重试") }
            } finally {
                state.kicking = ""
            }
        }
    }

    SettingActionCard(
        title = if (known) "我的账号 · ${me.displayName}" else "我的账号",
        says = if (known) "$who$name${state.devices?.let { " · ${it.size} 台设备在线" }.orEmpty()}"
            else "修改密码后，你的其他浏览器和客户端会退出登录",
        icon = {
            SvgPathIcon(
                pathData = "M5 10.5h14a2 2 0 0 1 2 2V18a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-5.5a2 2 0 0 1 2-2zm3 0V8a4 4 0 0 1 8 0v2.5M12 14.5v2",
                tint = palette.ink2,
                size = DesignTokens.Layout.chipRadiusDp,
            )
        },
        stateLabel = accountReport(me).state,
        actions = {
            if (!state.editing) SubActionPill("修改密码", modifier = Modifier.weight(1f)) {
                state.editing = true
                state.message = null
            }
            SubActionPill("退出登录", modifier = Modifier.weight(1f)) { app?.signOut() }
        },
        footer = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp)) {
                if (known) {
                    SettingKeyValueRow("显示名", me.displayName + if (me.isAdmin) "" else "（由管理员修改）")
                    if (me.username.isNotBlank()) SettingKeyValueRow("用户名", me.username)
                }
                state.message?.let { (ok, text) ->
                    Text(text, color = if (ok) palette.ok else palette.bad, fontSize = DesignTokens.TypeSize.caption)
                }
                if (state.editing) {
                    SubPasswordField(label = "当前密码", value = state.current, onValueChange = { state.current = it })
                    SubPasswordField(label = "新密码（至少 8 位）", value = state.next, onValueChange = { state.next = it })
                    Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp)) {
                        SubActionPill(if (state.busy) "正在保存…" else "保存新密码", accent = true, enabled = !state.busy) { changePassword() }
                        SubActionPill("取消", enabled = !state.busy) {
                            state.closeForm()
                            state.message = null
                        }
                    }
                }
                val devices = state.devices
                if (devices != null || state.devicesError.isNotEmpty()) {
                    SettingThinDivider()
                    Text("我的设备", color = palette.ink, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium)
                    Text("点击踢下线会立即作废该设备的登录状态", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                    if (state.devicesError.isNotEmpty()) Text(state.devicesError, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
                    else if (devices.isNullOrEmpty()) Text("暂无在线设备", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                    devices.orEmpty().forEach { device ->
                        val key = "${device.optString("kind")}:${device.optString("id")}"
                        val mine = device.optBoolean("current")
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXlDp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp)) {
                                    Text(
                                        device.optString("name"),
                                        color = palette.inkBright,
                                        fontSize = DesignTokens.TypeSize.body,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (mine) Text(
                                        "当前设备",
                                        color = palette.ink2,
                                        fontSize = DesignTokens.TypeSize.micro,
                                        maxLines = 1,
                                        modifier = Modifier.clip(CircleShape).background(palette.ink.copy(alpha = 0.08f))
                                            .padding(horizontal = DesignTokens.Layout.spaceMdDp, vertical = DesignTokens.Layout.spaceXsDp),
                                    )
                                }
                                val seen = device.optString("last_seen_at")
                                val since = device.optString("created_at")
                                Text(
                                    platformText(device) + when {
                                        seen.isNotBlank() -> " · 最近活跃 ${agoOf(seen)}"
                                        since.isNotBlank() -> " · 登录于 ${agoOf(since)}"
                                        else -> ""
                                    },
                                    color = palette.ink3,
                                    fontSize = DesignTokens.TypeSize.micro,
                                )
                            }
                            SubActionPill(
                                if (state.kicking == key) "处理中…" else if (mine) "退出" else "踢下线",
                                enabled = state.kicking.isEmpty(),
                            ) { kick(device, key) }
                        }
                    }
                }
            }
        },
    )
}
