package com.trackferry.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.SvgPathIcon
import com.trackferry.nativeapp.design.TfSlider
import com.trackferry.nativeapp.design.TfSwitch
import com.trackferry.nativeapp.network.AdminApiHelper
import com.trackferry.nativeapp.voice.AnnounceSpeaker
import com.trackferry.nativeapp.voice.announceServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class PushConfig(
    val enabled: Boolean = false,
    val hasToken: Boolean = false,
    val speakers: List<String> = emptyList(),
    val maxVolume: Int = 0,
    val quietFrom: String = "",
    val quietTo: String = "",
    val hosts: List<String> = emptyList(),
    /** NAS 的时区（东偏分钟）；免打扰按它执行。不知道时为 null。 */
    val nasOffset: Int? = null,
) {
    fun json(): JSONObject = JSONObject().put("enabled", enabled).put("speakers", JSONArray(speakers)).put("max_volume", maxVolume)
        .put("quiet_from", quietFrom).put("quiet_to", quietTo).put("hosts", JSONArray(hosts))

    companion object {
        fun of(o: JSONObject): PushConfig {
            fun words(key: String) = (o.optJSONArray(key) ?: JSONArray()).let { a -> List(a.length()) { a.getString(it) } }
            val clock = o.optJSONObject("clock")
            return PushConfig(o.optBoolean("enabled"), o.optBoolean("has_token"), words("speakers"), o.optInt("max_volume"), o.optString("quiet_from"), o.optString("quiet_to"), words("hosts"),
                clock?.takeIf { it.has("offset_min") }?.optInt("offset_min"))
        }
    }
}

private const val DAY = 24 * 60
private const val STEP = 15

/** 推送设置的写入不跟着卡片走：改完立刻返回或滚走，等手停的那一笔照样写进去。 */
private val pushSaves = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

internal fun clockMinutes(t: String): Int = t.split(":").let { (it[0].toIntOrNull() ?: 0) * 60 + (it.getOrNull(1)?.toIntOrNull() ?: 0) }
internal fun clockText(m: Int): String = ((m % DAY + DAY) % DAY).let { "%02d:%02d".format(java.util.Locale.ROOT, it / 60, it % 60) }

/** 这台设备比 NAS 快多少分钟；免打扰按设备时间填写、按 NAS 时间保存。 */
internal fun nasShift(nasOffset: Int?): Int =
    if (nasOffset == null) 0 else java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000 - nasOffset

/** 时间条从中午到中午，夜里那一段在上面是连着的。 */
internal fun clockPlace(m: Int): Int = (m + DAY / 2) % DAY

/** 拖动时间条得到的时间，按一刻钟取整。 */
internal fun clockAt(fraction: Float): Int = ((fraction.coerceIn(0f, 1f) * DAY / STEP).roundToInt() * STEP + DAY / 2) % DAY

/** 推送音频：让别的程序把一个音频网址推到音箱上播（1:1 对齐 PushAudio.tsx）。改一处存一处，没有保存按钮。 */
@Composable
internal fun PushAudioCard(app: TrackFerryApp?, expanded: Boolean, onExpand: (Boolean) -> Unit, onReport: (SettingReport) -> Unit = {}) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    val live = AdminApiHelper.isLive(app)

    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var status by remember { mutableStateOf<PushConfig?>(null) }
    var form by remember { mutableStateOf(PushConfig()) }
    var speakers by remember { mutableStateOf(emptyList<AnnounceSpeaker>()) }
    var token by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var play by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var old by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf<Job?>(null) }
    val writing = remember { Mutex() } // 一次只写一个，后改的一定后落库
    var turn by remember { mutableIntStateOf(0) }

    fun take(c: PushConfig) {
        status = c
        form = c
    }
    LaunchedEffect(live) {
        if (!live) take(PushConfig()) else AdminApiHelper.requestJson(app, "GET", "/api/push/settings").onSuccess { take(PushConfig.of(it)) }.onFailure {
            if (it.message == "没有这个接口") old = true else error = it.message.orEmpty()
        }
        runCatching { announceServer(app).targets() }.onSuccess { speakers = it.speakers }
    }
    LaunchedEffect(copied) {
        if (copied.isNotEmpty()) {
            delay(1_600)
            copied = ""
        }
    }

    fun copy(what: String, text: String) {
        clipboard.setText(AnnotatedString(text))
        copied = what
    }

    /** 滑块和时间条等手停下来再存；新的改动会顶掉还没发出去的。 */
    fun change(next: PushConfig, wait: Long = 0, done: () -> Unit = {}) {
        form = next
        error = ""
        saving?.cancel()
        if (!live) {
            take(next)
            return done()
        }
        val mine = ++turn
        saving = pushSaves.launch {
            delay(wait)
            writing.withLock {
                if (mine != turn) return@withLock
                AdminApiHelper.requestJson(app, "PUT", "/api/push/settings", next.json()).onSuccess {
                    // 存成功的都是服务端现在的样子：后面那次失败要退回这里
                    if (mine == turn) take(PushConfig.of(it)) else status = PushConfig.of(it)
                    done()
                }.onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    if (mine == turn) {
                        error = it.message.orEmpty()
                        status?.let { s -> form = s }
                    }
                }
            }
        }
    }

    fun make() {
        fun got(t: String) {
            token = t
            asking = false
            status = status?.copy(hasToken = true)
            form = form.copy(hasToken = true)
        }
        if (busy) return
        error = ""
        if (!live) return got("tfpush_demo_${(100000..999999).random()}")
        busy = true
        scope.launch {
            AdminApiHelper.requestJson(app, "POST", "/api/push/settings/token").onSuccess { got(it.optString("token")) }.onFailure { error = it.message.orEmpty() }
            busy = false
        }
    }

    val st = status
    val on = st?.enabled == true
    LaunchedEffect(st?.enabled, st?.hasToken) { if (st != null) onReport(pushReport(st.enabled, st.hasToken)) }
    SettingSwitchedCard(
        title = "推送音频",
        says = "让别的程序把一个音频网址推到音箱上播，比如提醒、门铃、播客",
        icon = { SvgPathIcon("M12.5 4.5h6a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2h-6M3.5 10.5v3M6.8 8v8M10.1 10v4M13.4 11.2v1.6M17 8.2h.01", tint = palette.ink2, size = DesignTokens.Layout.chipRadiusDp) },
        light = if (!on) SettingLight.Off else if (st?.hasToken == true) SettingLight.Ok else SettingLight.Warn,
        stateLabel = when { old -> "服务器需要更新"; st == null -> null; !on -> "已关闭"; st.hasToken -> "已启用"; else -> "还没有令牌" },
        checked = on,
        onCheckedChange = { want ->
            if (st != null) change(form.copy(enabled = want)) {
                if (!want) token = ""
                onExpand(want)
            }
        },
        expanded = on && expanded,
        onToggleExpand = { if (on) onExpand(!expanded) },
    ) {
        val layout = DesignTokens.Layout
        Column(verticalArrangement = Arrangement.spacedBy(layout.space5xlDp)) {
            if (error.isNotBlank()) Text(error, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
            val address = "${AdminApiHelper.activeBaseUrl(app).ifBlank { "http://服务器地址" }}/api/push"
            Part {
                Group {
                    Line("推送地址", address) { Act(if (copied == "address") "已复制" else "复制") { copy("address", address) } }
                    Hair()
                    when {
                        token.isNotBlank() -> Line("新令牌，只显示这一次", token) { Act(if (copied == "token") "已复制" else "复制", main = true) { copy("token", token) } }
                        asking -> Line("换新后旧令牌立即失效，用它的程序都要重新填", "") {
                            Act("取消") { asking = false }
                            Act("换新", bad = true, onClick = ::make)
                        }
                        else -> Line("令牌", if (form.hasToken) "tfpush_••••••••" else "还没有生成") {
                            Act(if (form.hasToken) "换新" else "生成", main = !form.hasToken) { if (form.hasToken) asking = true else make() }
                        }
                    }
                }
                Says("令牌只能推音频，看不到也改不了别的东西。")
            }
            if (speakers.isNotEmpty()) Part {
                Head("能推到的音箱") {
                    if (form.speakers.isEmpty()) Says("全部，以后新添的也算")
                    else Text("全选", color = palette.ink, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium, modifier = Modifier.clip(RoundedCornerShape(layout.spaceMdDp)).clickable { change(form.copy(speakers = emptyList())) }.padding(layout.spaceXsDp))
                }
                fun has(s: AnnounceSpeaker) = form.speakers.isEmpty() || s.id in form.speakers
                SpeakerTiles(speakers, true, ::has, { s ->
                    val now = speakers.filter { if (it.id == s.id) !has(it) else has(it) }.map { it.id }
                    if (now.isEmpty()) error = "至少留一台音箱；不想再收推送就关掉上面的开关"
                    else change(form.copy(speakers = if (now.size == speakers.size) emptyList() else now))
                }) { (if (has(it)) "可以推" else "不接收") to palette.ink2 }
            }
            Part {
                Head("插播音量上限") { Text(if (form.maxVolume == 0) "不限" else "${form.maxVolume}", color = palette.ink2, fontSize = DesignTokens.TypeSize.body) }
                TfSlider((if (form.maxVolume == 0) 100 else form.maxVolume).toFloat(), { change(form.copy(maxVolume = (it / 5).roundToInt() * 5 % 100), 400) }, valueRange = 5f..100f)
                Says("推送的一方要求再响，也不会超过这里。拉到最右是不限。")
            }
            Part {
                val quiet = form.quietFrom.isNotEmpty()
                // 按这台设备的时间填和看，按 NAS 的时间存
                val shift = nasShift(form.nasOffset)
                fun local(nas: String) = clockText(clockMinutes(nas) + shift)
                fun nasTime(here: String) = clockText(clockMinutes(here) - shift)
                Head("免打扰") { TfSwitch(checked = quiet, onCheckedChange = { change(if (it) form.copy(quietFrom = nasTime("23:00"), quietTo = nasTime("07:00")) else form.copy(quietFrom = "", quietTo = "")) }) }
                if (quiet) {
                    QuietHours(local(form.quietFrom), local(form.quietTo)) { from, to -> change(form.copy(quietFrom = nasTime(from), quietTo = nasTime(to)), 400) }
                    if (shift != 0) Says("按你这台设备的时间填。NAS 不在你这个时区，会存成它的 ${form.quietFrom}–${form.quietTo} 执行" + if (form.nasOffset == 0) "；NAS 用的是 UTC，多半是容器没设 TZ。" else "。")
                } else Says("打开后可以选一段时间，这段时间里的推送一律不播。")
            }
            Part {
                Head("允许的内网地址")
                val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
                fun add() {
                    val more = host.split(Regex("[\\s,，]+")).filter(String::isNotBlank)
                    if (more.isNotEmpty()) {
                        change(form.copy(hosts = (form.hosts + more).distinct()))
                        host = ""
                    }
                }
                Group {
                    form.hosts.forEach { h ->
                        Line("", h) { Act("移除", quiet = true) { change(form.copy(hosts = form.hosts - h)) } }
                        Hair()
                    }
                    Row(Modifier.fillMaxWidth().heightIn(min = layout.nowBarHeightDp).padding(start = layout.space3xlDp, end = layout.spaceMdDp), verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(
                            host, { host = it }, Modifier.weight(1f), singleLine = true, cursorBrush = SolidColor(palette.ink),
                            textStyle = TextStyle(color = palette.ink, fontSize = DesignTokens.TypeSize.body),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { if (host.isBlank()) keyboard?.hide() else add() },
                        ) { field ->
                            if (host.isEmpty()) Text("地址和端口，如 192.168.1.10:8123", color = palette.ink3, fontSize = DesignTokens.TypeSize.body, maxLines = 1)
                            field()
                        }
                        Act("添加", quiet = host.isBlank(), onClick = ::add)
                    }
                }
                Says("公网上的音频可以直接推。音频放在家里的设备上，要先把它的地址和端口加进来，免得有人借推送打探家里的网络。Home Assistant 放音频也按这份名单。")
            }
            Part {
                Head("怎么推")
                Choice(listOf("插播", "像放歌一样"), if (play) 1 else 0) { play = it == 1 }
                val name = speakers.firstOrNull { form.speakers.isEmpty() || it.id in form.speakers }?.name ?: "音箱名字"
                // 先按 JSON 规矩拼好（名字里有引号、反斜杠也不坏），再按 shell 单引号转义
                val body = JSONObject().put("speakers", JSONArray(listOf(name))).put("url", "https://example.com/${if (play) "news" else "ding"}.mp3")
                    .put("title", if (play) "早间播客" else "门铃").put("mode", if (play) "play" else "interrupt").toString(2).replace("\\/", "/")
                val example = "curl $address \\\n  -H \"Authorization: Bearer ${token.ifBlank { "你的令牌" }}\" \\\n  -H \"Content-Type: application/json\" \\\n  -d '${body.replace("'", "'\\''")}'"
                Group {
                    Text(example, color = palette.ink2, fontSize = DesignTokens.TypeSize.micro, lineHeight = DesignTokens.TypeSize.bodyLineHeight, fontFamily = FontFamily.Monospace, softWrap = false,
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(layout.space3xlDp))
                    Row(Modifier.fillMaxWidth().padding(start = layout.space3xlDp, end = layout.spaceMdDp, bottom = layout.spaceMdDp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Says(if (play) "从头播到尾，会换掉正在放的歌" else "先停下正在放的歌，播完接着放") }
                        Act(if (copied == "example") "已复制" else "复制") { copy("example", example) }
                    }
                }
            }
        }
    }
    if (!on && error.isNotBlank()) Text(error, color = palette.bad, fontSize = DesignTokens.TypeSize.caption, modifier = Modifier.padding(DesignTokens.Layout.spaceMdDp))
}

/** 一天的时间条，免打扰那段亮着，两头都能拖。 */
@Composable
internal fun QuietHours(from: String, to: String, onChange: (String, String) -> Unit) {
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    val ends = listOf(clockMinutes(from), clockMinutes(to))
    val now by rememberUpdatedState(ends)
    val tell by rememberUpdatedState(onChange)
    var held by remember { mutableIntStateOf(0) }
    Group(Modifier.padding(layout.space3xlDp)) {
        // 两个时间各是一个滑块：读屏能读出、上下滑可调，键盘左右键一刻钟一步（同网页 role="slider"）
        fun end(which: Int, label: String): Modifier = Modifier
            .semantics {
                contentDescription = label
                stateDescription = clockText(now[which])
                progressBarRangeInfo = ProgressBarRangeInfo(now[which].toFloat(), 0f..(DAY - STEP).toFloat(), DAY / STEP - 1)
                setProgress { v ->
                    val m = (v.roundToInt() / STEP * STEP).coerceIn(0, DAY - STEP)
                    if (m == now[1 - which]) false else {
                        tell(clockText(if (which == 0) m else now[0]), clockText(if (which == 1) m else now[1]))
                        true
                    }
                }
            }
            .onKeyEvent { e ->
                val d = when (e.key) { Key.DirectionRight, Key.DirectionUp -> STEP; Key.DirectionLeft, Key.DirectionDown -> -STEP; else -> 0 }
                if (d == 0 || e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val m = ((now[which] + d) % DAY + DAY) % DAY
                if (m != now[1 - which]) tell(clockText(if (which == 0) m else now[0]), clockText(if (which == 1) m else now[1]))
                true
            }
            .focusable()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            MinutePicker(from, end(0, "免打扰开始")) { if (it != to) tell(it, to) }
            Says(if (ends[0] > ends[1]) "到次日" else "到")
            MinutePicker(to, end(1, "免打扰结束")) { if (it != from) tell(from, it) }
        }
        val track = palette.ink.copy(alpha = 0.10f)
        val lit = Brush.horizontalGradient(listOf(Color(0.36f, 0.33f, 0.84f), Color(0.23f, 0.48f, 0.84f)))
        Box(
            Modifier.padding(vertical = layout.spaceXlDp).fillMaxWidth().height(layout.sheetRadiusDp)
                .pointerInput(Unit) {
                    fun put(x: Float) {
                        val m = clockAt(x / size.width)
                        if (m != now[held] && m != now[1 - held]) tell(clockText(if (held == 0) m else now[0]), clockText(if (held == 1) m else now[1]))
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val m = down.position.x / size.width * DAY
                        held = if (abs(m - clockPlace(now[0])) <= abs(m - clockPlace(now[1]))) 0 else 1
                        down.consume()
                        put(down.position.x)
                        horizontalDrag(down.id) { it.consume(); put(it.position.x) }
                    }
                }
                .clip(RoundedCornerShape(layout.sheetRadiusDp))
                .drawBehind {
                    drawRect(track)
                    val (a, b) = ends.map { clockPlace(it) / DAY.toFloat() * size.width }
                    if (a < b) drawRect(lit, Offset(a, 0f), Size(b - a, size.height)) else {
                        drawRect(lit, Offset.Zero, Size(b, size.height))
                        drawRect(lit, Offset(a, 0f), Size(size.width - a, size.height))
                    }
                    for (x in listOf(a, b)) drawCircle(Color.White, size.height * 0.41f, Offset(x.coerceIn(size.height / 2, size.width - size.height / 2), center.y))
                },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("12", "18", "0", "6", "12").forEach { Text(it, color = palette.ink3, fontSize = DesignTokens.TypeSize.micro) }
        }
    }
}

@Composable
private fun Part(content: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp), content = content)

@Composable
private fun Head(text: String, end: @Composable () -> Unit = {}) = Row(Modifier.fillMaxWidth().padding(horizontal = DesignTokens.Layout.spaceXsDp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
    Text(text, color = LocalPalette.current.ink, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.SemiBold)
    end()
}

@Composable
private fun Says(text: String) = Text(text, color = LocalPalette.current.ink2, fontSize = DesignTokens.TypeSize.caption, lineHeight = DesignTokens.TypeSize.captionLineHeight, modifier = Modifier.padding(horizontal = DesignTokens.Layout.spaceXsDp))

@Composable
private fun Group(inner: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(DesignTokens.Layout.chipRadiusDp)).background(LocalPalette.current.ink.copy(alpha = 0.055f)).then(inner), content = content)

@Composable
private fun Hair() = Box(Modifier.fillMaxWidth().height(DesignTokens.Layout.hairlineDp).background(LocalPalette.current.ink.copy(alpha = 0.07f)))

@Composable
private fun Line(label: String, value: String, acts: @Composable () -> Unit) {
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    Row(
        Modifier.fillMaxWidth().heightIn(min = layout.nowBarHeightDp).padding(start = layout.space3xlDp, end = layout.spaceMdDp, top = layout.spaceMdDp, bottom = layout.spaceMdDp),
        horizontalArrangement = Arrangement.spacedBy(layout.spaceMdDp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            if (label.isNotEmpty()) Text(label, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
            if (value.isNotEmpty()) Text(value, color = palette.ink, fontSize = DesignTokens.TypeSize.caption, fontFamily = FontFamily.Monospace)
        }
        acts()
    }
}

@Composable
private fun Act(label: String, main: Boolean = false, bad: Boolean = false, quiet: Boolean = false, onClick: () -> Unit) {
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    Box(
        Modifier.height(layout.controlMainIconDp).clip(RoundedCornerShape(layout.chipRadiusDp)).background(if (main) palette.ink else palette.ink.copy(alpha = if (quiet) 0f else 0.09f))
            .clickable(onClick = onClick).padding(horizontal = layout.space2xlDp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (main) palette.inkInv else if (bad) palette.bad else if (quiet) palette.ink2 else palette.ink, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun Choice(names: List<String>, at: Int, onPick: (Int) -> Unit) {
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    val shape = RoundedCornerShape(layout.chipRadiusDp)
    Row(Modifier.fillMaxWidth().clip(shape).background(palette.ink.copy(alpha = 0.08f)).padding(layout.spaceXsDp)) {
        names.forEachIndexed { i, name ->
            Box(
                Modifier.weight(1f).height(layout.updateBadgeFishDp).clip(shape)
                    .background(if (i != at) Color.Transparent else if (palette.isDark) palette.ink.copy(alpha = 0.18f) else Color.White).clickable { onPick(i) },
                contentAlignment = Alignment.Center,
            ) { Text(name, color = if (i == at) palette.ink else palette.ink2, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.Medium) }
        }
    }
}

@Composable
internal fun MinutePicker(value: String, modifier: Modifier = Modifier, change: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val time = clockMinutes(value)
    val current by androidx.compose.runtime.rememberUpdatedState(change)
    var show by remember { mutableStateOf(false) }
    Text(value, color = LocalPalette.current.ink, fontSize = DesignTokens.TypeSize.updateHero, fontWeight = FontWeight.SemiBold,
        modifier = modifier.clickable { show = true }.padding(DesignTokens.Layout.spaceMdDp))
    if (show) androidx.compose.runtime.DisposableEffect(context) {
        val dialog = android.app.TimePickerDialog(context, { _, hour, minute -> current(clockText(hour * 60 + minute)) }, time / 60, time % 60, true)
        dialog.setOnDismissListener { show = false }
        dialog.show()
        onDispose { dialog.dismiss() }
    }
}
