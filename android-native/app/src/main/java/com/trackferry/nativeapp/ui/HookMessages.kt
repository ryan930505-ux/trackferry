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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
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

@Composable
internal fun HookMessages(app: TrackFerryApp?, data: JSONObject?, events: List<String>, labels: Map<String, String>,
    drafts: MutableMap<String, String>, keyword: String, json: Boolean, enabled: Boolean) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf("") }
    PwaButton((if (json) "自定义 JSON 与预览" else "自定义消息与预览") + if (drafts.values.any { it.isNotBlank() }) " · 有自定义模板" else "",
        small = true, onClick = { open = !open })
    if (!open) return
    val event = selected.takeIf { it in events } ?: events.firstOrNull()
    if (event == null) { Text("先选一个订阅事件，再编辑消息。", color = p.ink2); return }
    val text = drafts[event].orEmpty()
    val limit = if (json) data?.optInt("json_template_bytes")?.takeIf { it > 0 } else 500
    fun length(s: String) = if (json) s.toByteArray().size else s.length
    var field by remember(event, json) { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    val shown = if (field.text == text) field else TextFieldValue(text, TextRange(text.length))
    fun edit(next: TextFieldValue) {
        if (next.text != text && limit != null && length(next.text) > limit) return
        field = next
        if (next.text != text) drafts[event] = next.text
    }
    SettingPickIndexButton(events.map { labels[it] ?: it }, events.indexOf(event), { selected = events[it] }, enabled = enabled)
    Text((if (json) "JSON 请求体" else "消息内容") + " · 留空使用默认格式", color = p.ink2)
    TokenTextField(shown, ::edit, "输入文案，或点下方变量插入", Modifier.fillMaxWidth(), false, if (json) 7 else 3, enabled)
    val example = if (json) """{"title":"{{event}}","content":"{{message}}","timestamp":"{{at}}","payload":"{{data}}"}""" else "{{title}} · {{artist}}"
    FlowRow {
        PwaButton("填入示例", small = true, enabled = enabled && text.isBlank(), onClick = { edit(TextFieldValue(example, TextRange(example.length))) })
        PwaButton("恢复默认", small = true, enabled = enabled, onClick = { edit(TextFieldValue("")) })
        if (limit != null) Text("${length(text)} / $limit" + if (json) " 字节" else "", color = p.ink3)
    }
    val fields = data?.optJSONObject(if (json) "json_fields" else "fields")?.optJSONArray(event)
    if (fields != null) FlowRow {
        for (i in 0 until fields.length()) {
            val variable = "{{${fields.optString(i)}}}"
            PwaButton(variable, small = true, enabled = enabled, onClick = { edit(insertHookVariable(shown, variable, json)) })
        }
    }
    var preview by remember(event, text, keyword, json) { mutableStateOf("正在生成预览…") }
    LaunchedEffect(event, text, keyword, json) {
        delay(220)
        val body = JSONObject().put("event", event).put("template", text).put("keyword", keyword.trim()).put("json", json)
        AdminApiHelper.requestJson(app, "POST", "/api/hooks/preview", body)
            .onSuccess { preview = it.optString("text") }.onFailure { preview = it.message ?: "预览失败" }
    }
    Text((if (json) "请求体预览" else "消息预览") + " · 示例数据", color = p.ink2)
    Text(preview, color = p.ink)
}

/** 变量放在光标处或替换选中的字；写 JSON 时不在引号里就自己带上引号，同网页 `Hooks.tsx`。 */
internal fun insertHookVariable(value: TextFieldValue, variable: String, json: Boolean): TextFieldValue {
    val start = value.selection.min
    val before = value.text.take(start).replace(Regex("""\\[\s\S]"""), "")
    val token = if (json && before.count { it == '"' } % 2 == 0) "\"$variable\"" else variable
    return TextFieldValue(value.text.replaceRange(start, value.selection.max, token), TextRange(start + token.length))
}

@Composable
internal fun HookActivity(hook: HookTargetItem, data: JSONObject?, labels: Map<String, String>) {
    val p = LocalPalette.current
    if (data == null) return
    val list = data.optJSONArray("hooks")
    val secret = if (hook.provider == "generic" && list != null) (0 until list.length()).firstNotNullOfOrNull { i ->
        list.optJSONObject(i)?.takeIf { it.optString("id") == hook.id }?.optString("secret")
    }.orEmpty() else ""
    if (secret.isNotBlank()) {
        var reveal by remember(hook.id, secret) { mutableStateOf(false) }
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        Text("签名密钥　" + if (reveal) secret else "••••••••••••", color = p.ink2)
        Row {
            PwaButton(if (reveal) "隐藏" else "显示", small = true, onClick = { reveal = !reveal })
            PwaButton("复制", small = true, onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(secret)) })
        }
    }
    val results = data.optJSONArray("results") ?: return
    val rows = (0 until results.length()).mapNotNull(results::optJSONObject).filter { it.optString("hook") == hook.id }
    if (rows.isEmpty()) return
    var expanded by remember(hook.id) { mutableStateOf(false) }
    PwaButton("最近发送", small = true, onClick = { expanded = !expanded })
    if (expanded) for (row in rows) {
        val event = row.optString("event")
        val ok = row.optBoolean("ok")
        val outcome = row.optString("error").ifBlank { if (ok) "已接收" else "发送失败" }
        Text(listOfNotNull(row.optLong("at_ms").takeIf { it > 0 }?.let { com.trackferry.nativeapp.core.agoText(it) },
            if (row.optBoolean("sample")) "测试" else null, labels[event] ?: event, outcome,
            row.optInt("tries").takeIf { it > 1 }?.let { "$it 次尝试" }).joinToString(" · "), color = if (ok) p.ink2 else p.bad, fontSize = T.caption)
    }
}
