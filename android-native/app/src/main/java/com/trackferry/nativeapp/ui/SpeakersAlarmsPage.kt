package com.trackferry.nativeapp.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.core.PinyinSearch
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.GlassBottomSheet
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfSwitch
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.design.rememberIosFlingBehavior
import com.trackferry.nativeapp.network.AdminApiHelper
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

internal data class SpeakerDeviceState(
    val id: String,
    val name: String,
    val hardware: String,
    val modelSubtitle: String,
    val isOnline: Boolean,
    val mode: String, // "off" | "observe" | "takeover"
    val hush: String, // "normal" | "strong" | "wait"
    val mp3: Boolean,
    val usesMusicApi: Boolean,
    val coverAudioId: String,
    val watchState: String, // "listening" | "starting" | "paused"
    val playingSong: String? = null,
    val recordedCount: Int = 0,
    /** 一阵没人说话，读得慢些。 */
    val idle: Boolean = false,
    /** 读不到音箱的原因。 */
    val error: String = "",
    val inAccount: Boolean = true,
    val deletable: Boolean = false, // 已离开账号，或小米说账号里一台都没有
    val takeoverAllowed: Boolean = true,
    val canHush: Boolean = true,
    val canWake: Boolean = true,
    val canMp3: Boolean = true,
    val notes: String = "",
    val bothRoutes: Boolean = false,
    val routePin: String = "",
    val learned: String = "",
    val serverMp3: Boolean = false,
)

/** 不在账号里的音箱只剩保留的设置：不在线，也没有接入。旧服务端仍会带着原来的在线和模式。 */
internal fun SpeakerDeviceState.asShown(): SpeakerDeviceState =
    if (inAccount) this else copy(isOnline = false, mode = "off", watchState = "paused", playingSong = null)

/** 音箱在忙什么，几个字说清，同网页 Speaker.tsx 的 rowStatus。第二项为真时标红。 */
internal fun speakerStatus(s: SpeakerDeviceState): Pair<String, Boolean>? = when {
    !s.inAccount -> "已不在账号中" to false
    s.mode == "off" -> null
    s.mode == "takeover" && !s.takeoverAllowed -> "接管未放行，语音点歌只记录" to true
    s.watchState == "error" -> "读不到音箱，会自动重试${if (s.error.isBlank()) "" else "：${s.error}"}" to true
    !s.playingSong.isNullOrBlank() -> "在放 ${s.playingSong}" to false
    s.watchState == "listening" && s.idle -> "正在听 · 一阵没人说话，读得慢些" to false
    else -> watchText(s.watchState) to false
}

/** 音箱设置抽屉标题下那行真实状态，同网页 Speaker.tsx:288。 */
internal fun speakerWatchLine(s: SpeakerDeviceState): String {
    if (!s.inAccount || s.mode == "off") return ""
    val tail = when {
        s.error.isNotBlank() -> "：${s.error}"
        s.recordedCount > 0 -> "，启动后听到 ${s.recordedCount} 次点歌"
        else -> ""
    }
    return watchText(s.watchState) + tail
}

/** 操作结果提示：报错停久一些，同网页 Toast.tsx:11-15。 */
internal fun speakersToastDurationMs(tone: String): Long = if (tone == "bad") 12_000L else 3_500L

private data class SpeakerToast(val id: Int, val text: String, val tone: String)

internal enum class SpeakerNoticeGo { Link, Settings }

/** 音箱页顶上的一条提示，网页的 Notice。 */
internal data class SpeakerNotice(
    val title: String,
    val body: String = "",
    val act: String = "",
    val go: SpeakerNoticeGo = SpeakerNoticeGo.Link,
    /** ok、info、warn、error */
    val tone: String = "info",
)

/** 上次从小米同步的结果，说法同网页 copy.ts 的 explainSync。没读到音箱时同步接口也回 200，结果在 outcome 里。 */
internal fun syncNoticeOf(sync: JSONObject?, inAccount: Int): SpeakerNotice = when (sync?.optString("outcome") ?: "ok") {
    "ok" -> SpeakerNotice("找到 ${sync?.optInt("count", inAccount) ?: inAccount} 台音箱", tone = "ok")
    "empty" -> SpeakerNotice(
        "这个小米账号下没有小爱音箱",
        "登录本身是成功的，但小米返回的音箱列表是空的。最常见的原因是登录用的小米账号，和在「小爱音箱」App 里绑定音箱的不是同一个账号。请换那个账号重新扫码。",
        "换个账号登录", tone = "warn",
    )
    "relink_required" -> SpeakerNotice(
        "小米登录已失效", "小米不再接受这次登录（可能在别处修改了密码或退出了登录）。重新登录即可，音箱的设置会保留。", "换个账号登录", tone = "error",
    )
    else -> SpeakerNotice(
        when (sync?.optString("error_kind")) {
            "network" -> "连不上小米服务器，请检查 NAS 的外网连接"
            "upstream" -> "小米服务器拒绝了获取音箱的请求"
            "protocol" -> "小米返回了看不懂的内容，接口可能变了"
            else -> "获取音箱列表失败"
        },
        sync?.optString("error").orEmpty().let { if (it.isBlank()) "" else "详细信息：$it" }, tone = "error",
    )
}

private data class AlarmActiveState(
    val status: String, // "ringing" | "snoozed"
    val currentLabel: String = "",
    val round: Int = 1,
    val snoozeLabel: String = "",
)

private data class MusicAlarmRecord(
    val id: Long,
    val name: String,
    val enabled: Boolean,
    val deviceId: String,
    val deviceName: String,
    val hour: Int,
    val minute: Int,
    val repeatKind: String, // "cn_workday" | "cn_restday" | "cn_holiday" | "weekdays" | "once"
    val weekdaysMask: Int, // bit 1..6 = Mon..Sat, bit 0 = Sun
    val sourceKind: String, // "favorites" | "list" | "chart" | "track" | "online"
    val sourceRef: String,
    val sourceLabel: String,
    val shuffle: Boolean,
    val endMode: String, // "once" | "repeat_count" | "duration"
    val endValue: Int,
    val volume: Int,
    val restoreVolume: Boolean,
    val conflictMode: String, // "interrupt" | "skip"
    val fallbackTone: Boolean,
    val active: AlarmActiveState? = null,
    val lastStatus: String = "",
    val lastError: String = "",
    val calendarWarning: String = "",
    val nextItems: List<AlarmPreviewEntry> = emptyList(),
    val canEdit: Boolean = true,
    val createdByName: String = "",
)

internal data class AlarmPreviewEntry(
    val dateLabel: String,
    val weekday: String,
    val time: String,
    val note: String? = null,
)

internal fun filterAuthorizedAlarmSpeakers(
    speakers: List<SpeakerDeviceState>,
    canManageSpeakerAlarm: (String) -> Boolean,
): List<SpeakerDeviceState> = speakers.filter { it.inAccount && canManageSpeakerAlarm(it.id) }

internal fun pickDefaultAlarmSpeaker(
    authorizedSpeakers: List<SpeakerDeviceState>,
): SpeakerDeviceState? = authorizedSpeakers.firstOrNull { it.mode != "off" } ?: authorizedSpeakers.firstOrNull()

internal data class AlarmPreviewResult(
    val items: List<AlarmPreviewEntry>,
    val warning: String,
)

internal fun parseAlarmPreviewResponse(
    obj: JSONObject,
    fallbackHour: Int,
    fallbackMinute: Int,
): AlarmPreviewResult? {
    val arr = obj.optJSONArray("items") ?: obj.optJSONArray("next") ?: return null
    val remote = buildList {
        for (i in 0 until minOf(arr.length(), 3)) {
            val item = arr.optJSONObject(i) ?: continue
            val at = item.optString("at")
            val date = item.optString("date").ifBlank { if (at.length >= 10) at.substring(5, 10) else at }
            val wk = item.optString("weekday")
            val tm = item.optString("time").ifBlank { "${pad2(fallbackHour)}:${pad2(fallbackMinute)}" }
            val note = item.optString("note").takeIf { it.isNotBlank() }
            add(AlarmPreviewEntry(dateLabel = date, weekday = wk, time = tm, note = note))
        }
    }
    return AlarmPreviewResult(
        items = remote,
        warning = obj.optString("warning").trim(),
    )
}

private val ALARM_REPEAT_OPTIONS = listOf(
    "cn_workday" to "法定工作日（含调休）",
    "cn_restday" to "法定休息日",
    "cn_holiday" to "仅法定节假日",
    "weekdays" to "自定义星期",
    "once" to "仅响一次",
)

private val ALARM_WEEKDAYS = listOf(
    (1 shl 1) to "一",
    (1 shl 2) to "二",
    (1 shl 3) to "三",
    (1 shl 4) to "四",
    (1 shl 5) to "五",
    (1 shl 6) to "六",
    (1 shl 0) to "日",
)

private val ALARM_SOURCE_TABS = listOf(
    "favorites" to "我的收藏",
    "list" to "歌单",
    "chart" to "平台榜单",
    "single" to "指定单曲",
)

private val ALARM_END_OPTIONS = listOf(
    "once" to "整首播完即停",
    "repeat_count" to "循环指定次数",
    "duration" to "按时长播放",
)

private val ALARM_CHART_CHOICES = listOf(
    "netease:hot" to "网易云 · 热歌榜",
    "netease:soar" to "网易云 · 飙升榜",
    "netease:new" to "网易云 · 新歌榜",
    "qq:hot" to "QQ 音乐 · 热歌榜",
    "kuwo:hot" to "酷我 · 热歌榜",
    "kugou:top500" to "酷狗 · TOP500",
)

private val ALARM_SAMPLE_PLAYLISTS = listOf(
    "pl-1" to "夜渡听海 · 深夜常驻（6 首）",
    "pl-2" to "晨雾清茶 · 无损精选（5 首）",
    "pl-3" to "代码与雨声（4 首）",
    "pl-4" to "海滨公路 · 车载巡航（4 首）",
)

private fun pad2(v: Int): String = v.toString().padStart(2, '0')

private fun alarmRepeatSummary(a: MusicAlarmRecord): String = when (a.repeatKind) {
    "cn_workday" -> "法定工作日 · 含调休"
    "cn_restday" -> "法定休息日"
    "cn_holiday" -> "法定节假日"
    "once" -> "仅响一次"
    else -> {
        val names = ALARM_WEEKDAYS.filter { (a.weekdaysMask and it.first) != 0 }.map { it.second }
        when {
            names.size == 7 -> "每天"
            names.isEmpty() -> "未选日期"
            else -> "周${names.joinToString("、")}"
        }
    }
}

private fun alarmEndSummary(a: MusicAlarmRecord): String = when (a.endMode) {
    "repeat_count" -> "循环 ${a.endValue} 次"
    "duration" -> "最多 ${a.endValue} 分钟"
    else -> "播完即停"
}

private fun computeAlarmPreviews(
    hour: Int,
    minute: Int,
    repeatKind: String,
    weekdaysMask: Int,
    limit: Int = 3,
): List<AlarmPreviewEntry> {
    val result = mutableListOf<AlarmPreviewEntry>()
    val now = Calendar.getInstance()
    val probe = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        if (!after(now)) add(Calendar.DAY_OF_YEAR, 1)
    }
    val wdNames = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
    var guard = 0
    while (result.size < limit && guard < 45) {
        guard++
        val dow = probe.get(Calendar.DAY_OF_WEEK) - 1 // 0=Sun..6=Sat
        val isWeekend = dow == 0 || dow == 6
        val match = when (repeatKind) {
            "once" -> true
            "cn_workday" -> !isWeekend
            "cn_restday" -> isWeekend
            "cn_holiday" -> probe.get(Calendar.MONTH) == Calendar.JANUARY && probe.get(Calendar.DAY_OF_MONTH) <= 3
            "weekdays" -> (weekdaysMask and (1 shl dow)) != 0
            else -> true
        }
        if (match) {
            val month = pad2(probe.get(Calendar.MONTH) + 1)
            val day = pad2(probe.get(Calendar.DAY_OF_MONTH))
            result.add(
                AlarmPreviewEntry(
                    dateLabel = "$month-$day",
                    weekday = wdNames[dow],
                    time = "${pad2(hour)}:${pad2(minute)}",
                    note = if (repeatKind == "cn_holiday") "节假日" else null,
                )
            )
            if (repeatKind == "once") break
        }
        probe.add(Calendar.DAY_OF_YEAR, 1)
    }
    return result
}

/**
 * 1:1 移植 PWA `web/src/pages/Speakers.tsx` + `web/src/components/Speaker.tsx` + `web/src/components/Alarms.tsx`：
 * - 顶栏：纯文字 `< 更多` + `音箱` + 右侧操作按钮（设备 Tab：`刚刚同步` + `从小米同步`；音乐闹钟 Tab：`新建闹钟`）；
 * - `.spk-tabs` 二段浮雕切换：`设备 N` / `音乐闹钟 N`；
 * - 设备列表 + 完整音箱设置抽屉（模式切换、压住小爱、无损转 MP3、带屏默认封面、AI 问答配置、测试接管）；
 * - 音乐闹钟完整卡片（响铃/延后状态条、大号时间、重复规则、音源/结束/音量元信息、下次响铃日期预览、试听/编辑/开关）+ 法定调休日历状态栏；
 * - 完整新建/编辑闹钟抽屉（名称、小时/分钟下拉、目标音箱、5 种重复规则 + 7 天圆形星期选择 + 实时预览、4 种响铃音源 + 单曲搜索、结束方式/次数/时长、音量、4 个高级开关、删除/取消/保存）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeakersAlarmsPage(onBack: () -> Unit, onLinkAccount: () -> Unit = {}, onOpenSettings: () -> Unit = {}) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? TrackFerryApp }
    val scope = rememberCoroutineScope()
    val currentMe by (app?.currentMe?.collectAsState() ?: remember { mutableStateOf(com.trackferry.nativeapp.model.ClientMeInfo()) })
    var activeTab by remember(currentMe.canSettings) { mutableStateOf(if (currentMe.canSettings) "speakers" else "alarms") } // "speakers" | "alarms"
    var toastSeq by remember { mutableIntStateOf(0) }
    var pageToast by remember { mutableStateOf<SpeakerToast?>(null) }
    fun say(text: String, tone: String = "ok") {
        toastSeq += 1
        pageToast = SpeakerToast(toastSeq, text, tone)
    }
    LaunchedEffect(pageToast) {
        val current = pageToast ?: return@LaunchedEffect
        if (current.tone == "busy") return@LaunchedEffect
        delay(speakersToastDurationMs(current.tone))
        if (pageToast?.id == current.id) pageToast = null
    }
    // 小米账号有没有关联、要不要重新登录；没读到时是空，不乱提示
    var accountLinked by remember { mutableStateOf<Boolean?>(null) }
    var accountRelink by remember { mutableStateOf(false) }
    var lastSync by remember { mutableStateOf<JSONObject?>(null) }
    var justSynced by remember { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) }
    var devicesRead by remember { mutableStateOf(false) }
    var listenPaused by remember { mutableStateOf("") }
    var calYearsLabel by remember { mutableStateOf("") }
    var calCheckedLabel by remember { mutableStateOf("") }
    var calendarError by remember { mutableStateOf("") }
    var refreshingCalendar by remember { mutableStateOf(false) }
    var grantsOpen by remember { mutableStateOf(false) }
    var aiSheetOpen by remember { mutableStateOf(false) }
    var aiEnabled by remember { mutableStateOf(false) }
    var aiEnabledCount by remember { mutableStateOf(0) }
    var aiPhrase by remember { mutableStateOf("超级变化形态") }
    var speakerPatchBusy by remember { mutableStateOf(false) }
    var speakerDialogError by remember { mutableStateOf<String?>(null) }
    val stereoPairs = remember { mutableStateListOf<StereoPairRecord>() }
    var stereoStreamReady by remember { mutableStateOf(true) }
    var stereoLabOpen by remember { mutableStateOf(false) }
    var stereoEditingPair by remember { mutableStateOf<StereoPairRecord?>(null) }
    var stereoDeletingId by remember { mutableStateOf<String?>(null) }
    var alarmsLoading by remember { mutableStateOf(app != null && AdminApiHelper.isLive(app)) }
    var alarmsError by remember { mutableStateOf<String?>(null) }
    var alarmSaving by remember { mutableStateOf(false) }
    var alarmEditorError by remember { mutableStateOf<String?>(null) }

    val speakers = remember {
        demoSeed(app) { listOf(
            SpeakerDeviceState(
                id = "spk-living",
                name = "客厅小爱",
                hardware = "LX06",
                modelSubtitle = "小爱音箱 Pro · LX06",
                isOnline = true,
                mode = "takeover",
                hush = "normal",
                mp3 = false,
                usesMusicApi = false,
                coverAudioId = "",
                watchState = "listening",
                playingSong = "树洞",
                recordedCount = 18,
            ),
            SpeakerDeviceState(
                id = "spk-bedroom",
                name = "卧室小爱",
                hardware = "L09A",
                modelSubtitle = "小爱触屏音箱 Pro 8 · L09A",
                isOnline = true,
                mode = "takeover",
                hush = "strong",
                mp3 = true,
                usesMusicApi = true,
                coverAudioId = "",
                watchState = "listening",
                recordedCount = 9,
            ),
            SpeakerDeviceState(
                id = "spk-study",
                name = "书房音箱",
                hardware = "L06A",
                modelSubtitle = "小爱音箱 Play · L06A",
                isOnline = true,
                mode = "observe",
                hush = "normal",
                mp3 = false,
                usesMusicApi = false,
                coverAudioId = "",
                watchState = "listening",
                recordedCount = 4,
            ),
        ) }
    }

    var alarms by remember { mutableStateOf<List<MusicAlarmRecord>>(
        demoSeed(app) { listOf(
            MusicAlarmRecord(
                id = 1L,
                name = "早安音乐",
                enabled = true,
                deviceId = "spk-bedroom",
                deviceName = "卧室小爱",
                hour = 7,
                minute = 30,
                repeatKind = "cn_workday",
                weekdaysMask = 0b0111110,
                sourceKind = "favorites",
                sourceRef = "{}",
                sourceLabel = "我的收藏",
                shuffle = true,
                endMode = "once",
                endValue = 1,
                volume = 35,
                restoreVolume = true,
                conflictMode = "interrupt",
                fallbackTone = true,
            ),
            MusicAlarmRecord(
                id = 2L,
                name = "周末咖啡时光",
                enabled = false,
                deviceId = "spk-living",
                deviceName = "客厅小爱",
                hour = 9,
                minute = 15,
                repeatKind = "cn_restday",
                weekdaysMask = 0b1000001,
                sourceKind = "list",
                sourceRef = """{"list_id":"pl-2"}""",
                sourceLabel = "歌单：晨雾清茶 · 无损精选",
                shuffle = true,
                endMode = "duration",
                endValue = 15,
                volume = 40,
                restoreVolume = true,
                conflictMode = "skip",
                fallbackTone = true,
            ),
        ) }.toList()
    ) }
    fun replaceAlarm(record: MusicAlarmRecord) {
        alarms = alarms.map { if (it.id == record.id) record else it }
    }

    var editingSpeakerId by remember { mutableStateOf<String?>(null) }
    var editingAlarm by remember { mutableStateOf<MusicAlarmRecord?>(null) }
    var creatingAlarm by remember { mutableStateOf(false) }
    var aiSpeakerId by remember { mutableStateOf<String?>(null) }

    fun formatSnoozeUntil(raw: String): String {
        if (raw.isBlank()) return ""
        return runCatching {
            val instant = java.time.Instant.parse(raw)
            val diffMin = ((instant.toEpochMilli() - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0L)
            val localTime = instant.atZone(java.time.ZoneId.systemDefault()).toLocalTime()
            val hm = "${pad2(localTime.hour)}:${pad2(localTime.minute)}"
            if (diffMin in 1..60) "${diffMin} 分钟后（$hm）" else hm
        }.getOrElse { raw.take(16) }
    }

    fun applyDevicesJson(root: JSONObject) {
        val arr = root.optJSONArray("devices") ?: return
        val existingById = speakers.associateBy { it.id }
        val parsed = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("device_id").ifBlank { obj.optString("id") }
                if (id.isBlank()) continue
                val prev = existingById[id]
                val hw = obj.optString("hardware").ifBlank { "LX06" }
                val alias = obj.optString("alias").ifBlank { obj.optString("name", id) }
                val model = obj.optString("model").ifBlank { hw }
                val presence = obj.optString("presence")
                val online = presence.equals("online", ignoreCase = true)
                add(
                    SpeakerDeviceState(
                        id = id,
                        name = alias,
                        hardware = hw,
                        modelSubtitle = if (model.contains(hw)) model else "$model · $hw",
                        isOnline = online,
                        mode = obj.optString("mode", "off"),
                        hush = obj.optString("hush").ifBlank { "normal" },
                        mp3 = obj.optBoolean("mp3", false),
                        usesMusicApi = obj.optBoolean("uses_music_api", false),
                        coverAudioId = obj.optString("cover_audio_id", ""),
                        watchState = prev?.watchState ?: if (obj.optString("mode", "off") == "off") "paused" else "starting",
                        playingSong = prev?.playingSong,
                        recordedCount = prev?.recordedCount ?: 0,
                        idle = prev?.idle ?: false,
                        error = prev?.error.orEmpty(),
                        inAccount = obj.optBoolean("in_account", true),
                        deletable = !obj.optBoolean("in_account", true) || obj.optBoolean("deletable", false),
                        takeoverAllowed = obj.optBoolean("takeover_allowed", root.optBoolean("takeover_supported", true)),
                        canHush = obj.optBoolean("can_hush", true),
                        canWake = obj.optBoolean("can_wake", false),
                        canMp3 = obj.optBoolean("can_mp3", true),
                        serverMp3 = obj.optBoolean("server_mp3"),
                        bothRoutes = obj.optBoolean("has_both_routes"),
                        routePin = obj.optString("route_pin"),
                        learned = obj.optString("route_learned"),
                        notes = run {
                            val arr = obj.optJSONArray("notes")
                            if (arr != null) {
                                buildList {
                                    for (j in 0 until arr.length()) {
                                        val noteObj = arr.optJSONObject(j)
                                        val txt = noteObj?.optString("text").orEmpty().ifBlank { arr.optString(j) }
                                        if (txt.isNotBlank() && !txt.startsWith("{")) add(txt)
                                    }
                                }.joinToString("\n")
                            } else {
                                obj.optString("notes", "").takeUnless { it == "[]" } ?: ""
                            }
                        },
                    ),
                )
            }
        }
        speakers.clear()
        speakers.addAll(parsed.map { it.asShown() })
        devicesRead = true
    }

    fun applyObserverJson(root: JSONObject) {
        val arr = root.optJSONArray("devices") ?: return
        val map = mutableMapOf<String, JSONObject>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("device_id")
            if (id.isNotBlank()) {
                map[id] = o
            }
        }
        for (i in speakers.indices) {
            val spk = speakers[i]
            if (!spk.inAccount) continue
            val st = map[spk.id] ?: continue
            speakers[i] = spk.copy(
                watchState = st.optString("state", "listening"),
                recordedCount = st.optInt("recorded", 0),
                idle = st.optBoolean("idle", false),
                error = if (st.isNull("error")) "" else st.optString("error"),
            )
        }
        listenPaused = root.optString("paused")
    }

    fun applyAccountJson(root: JSONObject) {
        val account = root.optJSONObject("account") ?: return
        accountLinked = account.optBoolean("linked", false)
        accountRelink = account.optBoolean("relink_required", false)
        lastSync = account.optJSONObject("last_sync")
    }

    fun applyAlarmsJson(root: JSONObject) {
        val arr = root.optJSONArray("alarms") ?: return
        val parsed = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val activeObj = obj.optJSONObject("active")
                val active = activeObj?.let {
                    AlarmActiveState(
                        status = it.optString("status", "ringing"),
                        currentLabel = it.optString("current_label", ""),
                        round = it.optInt("round", 1),
                        snoozeLabel = formatSnoozeUntil(it.optString("snooze_until")),
                    )
                }
                val nextArr = obj.optJSONArray("next")
                val nextItems = buildList {
                    if (nextArr != null) {
                        for (j in 0 until nextArr.length()) {
                            val p = nextArr.optJSONObject(j) ?: continue
                            val dateStr = p.optString("date")
                            if (dateStr.isBlank()) continue
                            val shortDate = if (dateStr.length >= 10) dateStr.substring(5, 10) else dateStr
                            add(
                                AlarmPreviewEntry(
                                    dateLabel = shortDate,
                                    weekday = p.optString("weekday"),
                                    time = p.optString("time"),
                                    note = p.optString("day_note").ifBlank { p.optString("note") }.ifBlank { null },
                                ),
                            )
                        }
                    }
                }
                add(
                    MusicAlarmRecord(
                        id = obj.optLong("id"),
                        name = obj.optString("name", "音乐闹钟"),
                        enabled = obj.optBoolean("enabled", true),
                        deviceId = obj.optString("device_id"),
                        deviceName = obj.optString("device_name").ifBlank { obj.optString("device_id") },
                        hour = obj.optInt("hour", 7),
                        minute = obj.optInt("minute", 30),
                        repeatKind = obj.optString("repeat_kind", "cn_workday"),
                        weekdaysMask = obj.optInt("weekdays_mask", 0b0111110),
                        sourceKind = obj.optString("source_kind", "favorites"),
                        sourceRef = obj.optString("source_ref", "{}"),
                        sourceLabel = obj.optString("source_label", "我的收藏"),
                        shuffle = obj.optBoolean("shuffle", true),
                        endMode = obj.optString("end_mode", "once"),
                        endValue = obj.optInt("end_value", 1),
                        volume = obj.optInt("volume", 35),
                        restoreVolume = obj.optBoolean("restore_volume", true),
                        conflictMode = obj.optString("conflict_mode", "interrupt"),
                        fallbackTone = obj.optBoolean("fallback_tone", true),
                        active = active,
                        lastStatus = obj.optString("last_status", ""),
                        lastError = obj.optString("last_error", ""),
                        calendarWarning = obj.optString("calendar_warning", ""),
                        nextItems = nextItems,
                        canEdit = obj.optBoolean("can_edit", true),
                        createdByName = obj.optString("created_by_name", ""),
                    ),
                )
            }
        }
        alarms = parsed
        val calendar = root.optJSONObject("calendar")
        val years = root.optJSONArray("years") ?: calendar?.optJSONArray("years")
        calYearsLabel = List(years?.length() ?: 0) { years!!.optInt(it) }.filter { it > 0 }.joinToString(" / ")
        calCheckedLabel = calendar?.optString("checked_at")?.let(::calendarCheckedLabel).orEmpty()
        calendarError = calendar?.optString("error").orEmpty()
    }

    fun alarmPayload(record: MusicAlarmRecord): JSONObject = JSONObject()
        .put("name", record.name)
        .put("enabled", record.enabled)
        .put("device_id", record.deviceId)
        .put("hour", record.hour)
        .put("minute", record.minute)
        .put("repeat_kind", record.repeatKind)
        .put("weekdays_mask", record.weekdaysMask)
        .put("source_kind", record.sourceKind)
        .put("source_ref", record.sourceRef)
        .put("source_label", record.sourceLabel)
        .put("shuffle", record.shuffle)
        .put("end_mode", record.endMode)
        .put("end_value", record.endValue)
        .put("volume", record.volume)
        .put("restore_volume", record.restoreVolume)
        .put("conflict_mode", record.conflictMode)
        .put("fallback_tone", record.fallbackTone)

    fun applyStereoJson(root: JSONObject) {
        val (parsed, ready) = parseStereoPairsJson(root)
        stereoPairs.clear()
        stereoPairs.addAll(parsed)
        stereoStreamReady = ready
    }

    suspend fun fetchAlarms() {
        val res = AdminApiHelper.requestJson(app, "GET", "/api/alarms")
        res.onSuccess {
            alarmsError = null
            applyAlarmsJson(it)
        }.onFailure { err ->
            alarmsError = err.message?.takeIf { it.isNotBlank() } ?: "读取音乐闹钟失败"
        }
        alarmsLoading = false
    }

    // 非沙盒模式并发拉取真实 NAS 音箱、监听状态、立体声组合、音乐闹钟与 AI 问答配置
    fun act(alarm: MusicAlarmRecord, action: String) {
        val next = when (action) {
            "test" -> AlarmActiveState(status = "ringing", currentLabel = alarm.sourceLabel, round = 1)
            "snooze" -> AlarmActiveState(status = "snoozed", currentLabel = alarm.sourceLabel, snoozeLabel = "5 分钟后")
            else -> null
        }
        fun success() {
            say(when (action) { "test" -> "正在向音箱推送试听…"; "snooze" -> "已延后 5 分钟再次响铃"; else -> "已停止闹钟" }, "ok")
        }
        if (!AdminApiHelper.isLive(app)) { replaceAlarm(alarm.copy(active = next)); success(); return }
        scope.launch {
            AdminApiHelper.requestJson(app, "POST", "/api/alarms/${alarm.id}/$action")
                .onSuccess { success(); fetchAlarms() }.onFailure { say(it.message ?: "操作失败", "bad") }
        }
    }

    LaunchedEffect(app) {
        if (!AdminApiHelper.isLive(app)) {
            alarmsLoading = false
            return@LaunchedEffect
        }
        alarmsLoading = true
        coroutineScope {
            val devicesDeferred = async { AdminApiHelper.requestJson(app, "GET", "/api/devices") }
            val observerDeferred = async { AdminApiHelper.requestJson(app, "GET", "/api/observer") }
            launch {
                if (currentMe.canSettings) AdminApiHelper.requestJson(app, "GET", "/api/xiaomi").onSuccess { applyAccountJson(it) }
            }
            launch {
                devicesDeferred.await().onSuccess { applyDevicesJson(it) }
                observerDeferred.await().onSuccess { applyObserverJson(it) }
            }
            launch {
                AdminApiHelper.requestJson(app, "GET", "/api/stereo").onSuccess { applyStereoJson(it) }
            }
            launch {
                fetchAlarms()
            }
            launch {
                AdminApiHelper.requestJson(app, "GET", "/api/ai-mode").onSuccess { root ->
                    val cfg = root.optJSONObject("config") ?: root
                    aiEnabled = cfg.optBoolean("enabled", false)
                    cfg.optString("phrase").takeIf { it.isNotBlank() }?.let { aiPhrase = it }
                    val devs = cfg.optJSONArray("devices") ?: JSONArray()
                    aiEnabledCount = devs.length()
                }
            }
        }
    }

    // 音乐闹钟页每 4 秒轮询刷新活跃响铃状态（对齐 Alarms.tsx）
    LaunchedEffect(activeTab, app) {
        if (activeTab != "alarms" || !AdminApiHelper.isLive(app)) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(4000L)
            fetchAlarms()
        }
    }

    // 每台在听什么、读得快慢，每 4 秒看一次，同网页 Speakers.tsx
    val pageActive = LocalTabActive.current
    LaunchedEffect(activeTab, app, pageActive, currentMe.canSettings) {
        if (activeTab != "speakers" || !pageActive || !currentMe.canSettings || !AdminApiHelper.isLive(app)) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(4000L)
            AdminApiHelper.requestJson(app, "GET", "/api/observer").onSuccess { applyObserverJson(it) }
        }
    }
    // 正在放哪首跟着实时事件走
    val liveNow = app?.networkRepository?.liveState?.collectAsState()?.value
    fun shown(s: SpeakerDeviceState): SpeakerDeviceState =
        if (!s.inAccount || liveNow?.connected != true) s
        else s.copy(playingSong = liveNow.onDeck(s.id)?.takeIf { it.phase == "playing" }?.title)

    val bottomClearance = DesignTokens.Layout.dockHeightDp + DesignTokens.Layout.nowBarHeightDp + DesignTokens.Layout.sheetHandleWidthDp + navBarBottom()
    val tabLabels = listOf(
        "设备" + speakers.count { it.inAccount }.let { if (it > 0) " $it" else "" },
        "音乐闹钟" + if (alarms.isEmpty()) "" else " ${alarms.size}",
    )
    val selectedTabLabel = if (activeTab == "speakers") tabLabels[0] else tabLabels[1]

    val listState = rememberLazyListState()
    val scrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 48 }
    }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            flingBehavior = rememberIosFlingBehavior(),
            contentPadding = PaddingValues(
                start = DesignTokens.Layout.gutterDp,
                end = DesignTokens.Layout.gutterDp,
                // 对齐网页 .at-speakers .content 手机版 padding-top: safe-top + 64px
                top = statusTop + DesignTokens.Layout.updateBadgeDp + DesignTokens.Layout.spaceMdDp,
                bottom = bottomClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
            modifier = Modifier.fillMaxSize().fadeUnderTopBar(),
        ) {
            item(key = "spk_head") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (currentMe.canSettings) "音箱" else "音乐闹钟",
                        color = palette.inkBright,
                        fontSize = DesignTokens.TypeSize.displayLarge,
                        lineHeight = DesignTokens.TypeSize.displayLargeLineHeight,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (activeTab == "speakers") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        ) {
                            // 上次同步的时间只在宽屏写，窄屏让给标题，同网页
                            val syncedMs = lastSync?.optString("at")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
                            if (syncedMs != null && LocalConfiguration.current.screenWidthDp > 760) Text(
                                text = "${com.trackferry.nativeapp.core.agoText(syncedMs)}同步",
                                color = palette.ink3,
                                fontSize = DesignTokens.TypeSize.caption,
                            )
                            SpeakerSquareBtn(
                                text = if (syncing) "正在同步…" else "从小米同步",
                                primary = false,
                                small = true,
                                enabled = !syncing && accountLinked != false,
                                onClick = {
                                    pageToast = null
                                    if (!AdminApiHelper.isLive(app)) {
                                        justSynced = true
                                    } else {
                                        syncing = true
                                        scope.launch {
                                            AdminApiHelper.requestJson(app, "POST", "/api/devices/sync")
                                                .onSuccess {
                                                    applyDevicesJson(it)
                                                    lastSync = it.optJSONObject("sync")
                                                    justSynced = true
                                                }
                                                .onFailure { err ->
                                                    say(err.message?.takeIf { it.isNotBlank() } ?: "同步失败", "bad")
                                                }
                                            syncing = false
                                        }
                                    }
                                },
                            )
                        }
                    } else if (currentMe.canManageAnyAlarm && filterAuthorizedAlarmSpeakers(speakers, currentMe::canManageSpeakerAlarm).isNotEmpty()) {
                        SpeakerSquareBtn(
                            text = "新建闹钟",
                            primary = true,
                            small = true,
                            onClick = { alarmEditorError = null; creatingAlarm = true },
                        )
                    }
                }
            }

            if (currentMe.canSettings) {
                item(key = "spk_tabs") {
                    SegmentedRow(
                        options = tabLabels,
                        selected = selectedTabLabel,
                        onSelect = { picked ->
                            activeTab = if (picked.startsWith("设备")) "speakers" else "alarms"
                        },
                    )
                }
            }

            if (activeTab == "speakers" && currentMe.canSettings) {
                val present = speakers.filter { it.inAccount }
                val synced = if (lastSync != null || justSynced) syncNoticeOf(lastSync, present.size) else null
                val notices = listOfNotNull(
                    SpeakerNotice("还没有关联小米账号", "关联之前列表不会更新，也收不到点歌。", "关联账号", tone = "warn")
                        .takeIf { accountLinked == false && !accountRelink && present.isNotEmpty() },
                    SpeakerNotice("小米登录已失效", "重新登录后自动恢复，音箱设置会保留。", "重新登录", tone = "error").takeIf { accountRelink },
                    synced?.takeIf { !accountRelink && (it.tone != "ok" || justSynced) },
                    SpeakerNotice("听歌识别已关闭", "说话点歌没反应；从这里送歌照常。", "去打开", SpeakerNoticeGo.Settings).takeIf { listenPaused == "off" },
                    SpeakerNotice("在睡眠时段", "这段时间不读对话记录，说话点歌没反应；从这里送歌照常。").takeIf { listenPaused == "sleep" },
                )
                if (notices.isNotEmpty()) item(key = "spk_notices") {
                    Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp)) {
                        for (n in notices) SpeakerNoticeCard(n) { if (n.go == SpeakerNoticeGo.Link) onLinkAccount() else onOpenSettings() }
                    }
                }
                item(key = "spk_ai_mode") {
                    AiModeEntryCard(
                        enabled = aiEnabled,
                        enabledCount = aiEnabledCount,
                        phrase = aiPhrase,
                        onConfigure = {
                            aiSpeakerId = null
                            aiSheetOpen = true
                        },
                    )
                }

                if (present.isNotEmpty()) item(key = "spk_list") {
                    SpeakerRows(present.map(::shown), stereoPairs) { editingSpeakerId = it }
                } else if (devicesRead && accountLinked != null) item(key = "spk_empty") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = DesignTokens.Layout.updateBadgeDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
                    ) {
                        Text(
                            text = if (accountLinked == true) "这个小米账号里没有音箱。" else "还没有关联小米账号。",
                            color = palette.ink,
                            fontSize = DesignTokens.TypeSize.bodyLarge,
                            lineHeight = DesignTokens.TypeSize.bodyLargeLineHeight,
                        )
                        SpeakerSquareBtn(text = if (accountLinked == true) "换个账号登录" else "关联小米账号", primary = true, small = false, onClick = onLinkAccount)
                    }
                }

                item(key = "spk_stereo_pairs") {
                    StereoPairsSectionCard(
                        speakers = speakers,
                        pairs = stereoPairs,
                        deletingId = stereoDeletingId,
                        onCreate = {
                            stereoEditingPair = null
                            stereoLabOpen = true
                        },
                        onEdit = { pair ->
                            stereoEditingPair = pair
                            stereoLabOpen = true
                        },
                        onDelete = { pair ->
                            if (!AdminApiHelper.isLive(app)) {
                                stereoPairs.removeAll { it.id == pair.id }
                                say("已解散「${pair.name}」，两台音箱恢复独立接管", "ok")
                            } else {
                                stereoDeletingId = pair.id
                                scope.launch {
                                    AdminApiHelper.requestJson(app, "DELETE", "/api/stereo/${pair.id}")
                                        .onSuccess {
                                            stereoPairs.removeAll { it.id == pair.id }
                                            say("已解散「${pair.name}」，两台音箱恢复独立接管", "ok")
                                            AdminApiHelper.requestJson(app, "GET", "/api/stereo").onSuccess { applyStereoJson(it) }
                                        }
                                        .onFailure { err ->
                                            say(err.message?.takeIf { it.isNotBlank() } ?: "解散组合失败", "bad")
                                        }
                                    stereoDeletingId = null
                                }
                            }
                        },
                    )
                }

                // 已不在账号中的单独一组（对齐 Speakers.tsx）
                val gone = speakers.filter { !it.inAccount }
                if (gone.isNotEmpty()) {
                    item(key = "spk_gone_head") {
                        Text(
                            text = "已不在账号中",
                            color = palette.inkBright,
                            fontSize = DesignTokens.TypeSize.body,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    item(key = "spk_gone") { SpeakerRows(gone, stereoPairs) { editingSpeakerId = it } }
                }

                if (accountLinked == true) item(key = "spk_foot") {
                    Text(
                        text = buildAnnotatedString {
                            append("多久读一次音箱、没人说话时放慢、夜里睡眠时段，在")
                            withStyle(SpanStyle(color = palette.ink2, textDecoration = TextDecoration.Underline)) { append("设置 → 听歌识别") }
                            append("。常被小米限流时调长间隔。")
                        },
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.caption,
                        lineHeight = DesignTokens.TypeSize.captionLineHeight,
                        modifier = Modifier
                            .clickable(role = Role.Button, onClickLabel = "打开设置", onClick = onOpenSettings)
                            .padding(vertical = DesignTokens.Layout.trackCoverRadiusDp),
                    )
                }
            } else {
                if (!alarmsError.isNullOrBlank()) {
                    item(key = "alarm_error") {
                        SpeakerNoticeCard(
                            SpeakerNotice(alarmsError.orEmpty(), act = "重试", tone = "error"),
                        ) {
                            alarmsError = null
                            alarmsLoading = true
                            scope.launch { fetchAlarms() }
                        }
                    }
                }

                if (alarmsLoading && alarms.isEmpty()) {
                    item(key = "alarm_loading") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = DesignTokens.Layout.playerCoverRadiusDp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(DesignTokens.Layout.sheetHandleHeightDp),
                                color = palette.stone,
                                trackColor = palette.line,
                                strokeWidth = DesignTokens.Layout.hairlineDp,
                            )
                            Text(
                                text = "正在加载…",
                                color = palette.ink3,
                                fontSize = DesignTokens.TypeSize.caption,
                            )
                        }
                    }
                } else if (alarms.isEmpty() && alarmsError.isNullOrBlank()) {
                    item(key = "alarm_empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = DesignTokens.Layout.controlSecondaryIconDp),
                            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
                        ) {
                            Text(
                                text = "还没有音乐闹钟。可按中国法定工作日自动叫醒，直接选用收藏、歌单、榜单或 Subsonic 单曲。",
                                color = palette.ink2,
                                fontSize = DesignTokens.TypeSize.body,
                            )
                            if (currentMe.canManageAnyAlarm && filterAuthorizedAlarmSpeakers(speakers, currentMe::canManageSpeakerAlarm).isNotEmpty()) {
                                SpeakerSquareBtn(
                                    text = "新建闹钟",
                                    primary = true,
                                    small = false,
                                    onClick = { alarmEditorError = null; creatingAlarm = true },
                                )
                            }
                        }
                    }
                } else if (alarms.isNotEmpty()) {
                    keyedItems(alarms, key = { "alarm_${it.id}" }) { alarm ->
                        val canEditThis = alarm.canEdit && currentMe.canManageSpeakerAlarm(alarm.deviceId)
                        AlarmFullCard(
                            alarm = alarm,
                            canEdit = canEditThis,
                            onToggle = { nextEnabled ->
                                val updated = alarm.copy(enabled = nextEnabled, active = if (nextEnabled) alarm.active else null)
                                replaceAlarm(updated)
                                if (AdminApiHelper.isLive(app)) {
                                    scope.launch {
                                        AdminApiHelper.requestJson(app, "PUT", "/api/alarms/${alarm.id}", alarmPayload(updated))
                                            .onFailure { err ->
                                                if (alarms.any { it == updated }) replaceAlarm(alarm)
                                                say(err.message?.takeIf { it.isNotBlank() } ?: "更新闹钟开关失败", "bad")
                                            }
                                    }
                                }
                            },
                            onTest = { act(alarm, "test") },
                            onSnooze = { act(alarm, "snooze") },
                            onStop = { act(alarm, "stop") },
                            onEdit = { alarmEditorError = null; editingAlarm = alarm },
                        )
                    }
                }

                item(key = "alarm_foot_1") {
                    Text(
                        text = "独立于小爱自带闹钟，需 NAS 与音箱在线；响铃时说「停止播放」或「关闭闹钟」即可停播，不触发随机连播。",
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.caption,
                    )
                }

                if (currentMe.canSettings && app != null) item(key = "alarm_grants") {
                    Text("家庭成员只能在你授权的音箱上设闹钟；响铃时谁都能停止、延后。", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    PwaButton("谁能设闹钟", small = true, onClick = { grantsOpen = true })
                }
                item(key = "alarm_foot_cal") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
                    ) {
                        Text(
                            text = (if (calYearsLabel.isBlank()) "还没拿到法定调休日历，法定工作日闹钟暂按普通周一到周五响" else "法定调休日历：已有 $calYearsLabel 年") +
                                (if (calCheckedLabel.isNotBlank()) "，$calCheckedLabel 查过" else "") + "。数据来自开源项目 holiday-cn，跟着国务院放假通知自动更新。" +
                                if (calendarError.isNotBlank()) "上次更新没成功：$calendarError" else "",
                            color = palette.ink3,
                            fontSize = DesignTokens.TypeSize.caption,
                            modifier = Modifier.weight(1f),
                        )
                        if (currentMe.canSettings) {
                            SpeakerSquareBtn(
                                text = if (refreshingCalendar) "更新中…" else "立即更新", enabled = !refreshingCalendar,
                                primary = false,
                                small = true,
                                onClick = {
                                    if (!AdminApiHelper.isLive(app)) {
                                        calCheckedLabel = "刚刚"
                                        say("法定调休日历已是最新", "ok")
                                    } else {
                                        say("正在刷新法定调休日历…", "busy")
                                        refreshingCalendar = true
                                        scope.launch {
                                            AdminApiHelper.requestJson(app, "POST", "/api/alarms/calendar/refresh")
                                                .onSuccess { obj ->
                                                    val yearsArr = obj.optJSONArray("years")
                                                    if (yearsArr != null && yearsArr.length() > 0) {
                                                        calYearsLabel = (0 until yearsArr.length()).map { yearsArr.optInt(it) }.filter { it > 0 }.joinToString(" / ")
                                                    }
                                                    calCheckedLabel = calendarCheckedLabel(obj.optString("checked_at")).ifEmpty { "刚刚" }
                                                    val errText = obj.optString("error")
                                                    calendarError = errText
                                                    if (errText.isNotBlank()) {
                                                        say("日历刷新失败：$errText", "bad")
                                                    } else {
                                                        say("法定调休日历已更新", "ok")
                                                    }
                                                }
                                                .onFailure { err -> say(err.message?.takeIf { it.isNotBlank() } ?: "日历刷新失败", "bad") }
                                            refreshingCalendar = false
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    if (grantsOpen && currentMe.canSettings && app != null) FamilyManager(app, grantsOnly = true) { grantsOpen = false }
        // 1:1 音箱设置抽屉（Speaker.tsx:200-218）
        val activeSpeaker = speakers.firstOrNull { it.id == editingSpeakerId }
        if (activeSpeaker != null) {
            SpeakerSettingsDialog(
                speaker = activeSpeaker,
                busy = speakerPatchBusy,
                errorText = speakerDialogError,
                onDismiss = {
                    editingSpeakerId = null
                    speakerDialogError = null
                },
                onPatchField = { field, value, optimistic, onDone ->
                    val idx = speakers.indexOfFirst { it.id == activeSpeaker.id }
                    if (idx < 0 || speakerPatchBusy) {
                        onDone(false, "正在保存，请稍候")
                        return@SpeakerSettingsDialog
                    }
                    val prev = speakers[idx]
                    speakers[idx] = optimistic
                    speakerDialogError = null
                    if (AdminApiHelper.isLive(app)) {
                        speakerPatchBusy = true
                        scope.launch {
                            val body = JSONObject().put(field, value)
                            try {
                                AdminApiHelper.requestJson(app, "PATCH", "/api/devices/${activeSpeaker.id}", body)
                                    .onSuccess { onDone(true, "") }
                                    .onFailure { err ->
                                        val ri = speakers.indexOfFirst { it.id == activeSpeaker.id }
                                        if (ri >= 0) speakers[ri] = prev
                                        val msg = err.message?.takeIf { it.isNotBlank() } ?: "保存音箱设置失败"
                                        // 抽屉已经关了，或换成了另一台
                                        if (editingSpeakerId != activeSpeaker.id) say("「${activeSpeaker.name}」没有保存：$msg", "bad")
                                        else if (field != "cover_audio_id") speakerDialogError = msg
                                        onDone(false, msg)
                                    }
                            } finally {
                                speakerPatchBusy = false
                            }
                        }
                    } else {
                        onDone(true, "")
                    }
                },
                onDelete = {
                    if (AdminApiHelper.isLive(app) && !speakerPatchBusy) {
                        speakerPatchBusy = true
                        speakerDialogError = null
                        scope.launch {
                            AdminApiHelper.requestJson(app, "DELETE", "/api/devices/${activeSpeaker.id}")
                                .onSuccess {
                                    speakers.removeAll { it.id == activeSpeaker.id }
                                    if (editingSpeakerId == activeSpeaker.id) editingSpeakerId = null
                                    say("已删除「${activeSpeaker.name}」", "ok")
                                    // 它的闹钟、立体声组合和 AI 问答选择也一起没了
                                    AdminApiHelper.requestJson(app, "GET", "/api/stereo").onSuccess { applyStereoJson(it) }
                                    AdminApiHelper.requestJson(app, "GET", "/api/alarms").onSuccess { applyAlarmsJson(it) }
                                    AdminApiHelper.requestJson(app, "GET", "/api/ai-mode").onSuccess { root ->
                                        val cfg = root.optJSONObject("config") ?: root
                                        aiEnabled = cfg.optBoolean("enabled", false)
                                        aiEnabledCount = cfg.optJSONArray("devices")?.length() ?: 0
                                    }
                                }
                                .onFailure { err ->
                                    val msg = err.message ?: "删除音箱失败"
                                    if (editingSpeakerId == activeSpeaker.id) speakerDialogError = msg
                                    else say("「${activeSpeaker.name}」没有删除：$msg", "bad")
                                }
                            speakerPatchBusy = false
                        }
                    }
                },
                onOpenAI = {
                    editingSpeakerId = null
                    speakerDialogError = null
                    aiSpeakerId = activeSpeaker.id
                    aiSheetOpen = true
                },
            )
        }

        // 1:1 完整 AI 问答配置 + 运行记录抽屉（AIMode.tsx + AIHistory.tsx）
        SubPageFloatingTopBar(
            title = if (currentMe.canSettings) "音箱" else "音乐闹钟",
            scrolled = scrolled,
            onBack = onBack,
            onScrollTop = { scope.launch { listState.scrollToPageItem(0) } },
            modifier = Modifier.align(Alignment.TopCenter),
        )

        if (aiSheetOpen) {
            AiModeConfigSheet(
                speakers = speakers,
                initialSpeakerId = aiSpeakerId.orEmpty(),
                onDismiss = {
                    aiSheetOpen = false
                    aiSpeakerId = null
                },
                onSaved = { enabled, count, phrase ->
                    aiEnabled = enabled
                    aiEnabledCount = count
                    aiPhrase = phrase
                },
            )
        }

        // 1:1 音乐闹钟新建/编辑抽屉（Alarms.tsx:344-818）
        if (creatingAlarm || editingAlarm != null) {
            val isNew = creatingAlarm && editingAlarm == null
            val authorizedAlarmSpeakers = filterAuthorizedAlarmSpeakers(speakers, currentMe::canManageSpeakerAlarm)
            val firstSpeaker = pickDefaultAlarmSpeaker(authorizedAlarmSpeakers)
            if (isNew && firstSpeaker == null) {
                creatingAlarm = false
                say("当前没有已授权可建闹钟的音箱", "bad")
            } else {
                val editorSpeakers = if (isNew) {
                    authorizedAlarmSpeakers
                } else {
                    val curId = editingAlarm!!.deviceId
                    if (authorizedAlarmSpeakers.any { it.id == curId }) {
                        authorizedAlarmSpeakers
                    } else {
                        val curSpk = speakers.firstOrNull { it.id == curId }
                        if (curSpk != null) listOf(curSpk) + authorizedAlarmSpeakers else authorizedAlarmSpeakers
                    }
                }
                val initial = editingAlarm ?: MusicAlarmRecord(
                    id = 0L,
                    name = "早安音乐",
                    enabled = true,
                    deviceId = firstSpeaker!!.id,
                    deviceName = firstSpeaker.name,
                    hour = 7,
                    minute = 30,
                    repeatKind = "cn_workday",
                    weekdaysMask = 0b0111110,
                    sourceKind = "favorites",
                    sourceRef = "{}",
                    sourceLabel = "我的收藏",
                    shuffle = true,
                    endMode = "once",
                    endValue = 1,
                    volume = 35,
                    restoreVolume = true,
                    conflictMode = "interrupt",
                    fallbackTone = true,
                )
                AlarmEditorDialog(
                    initial = initial,
                    isNew = isNew,
                    speakers = editorSpeakers,
                    saving = alarmSaving,
                    errorText = alarmEditorError,
                    onDismiss = {
                        // 保存或删除还没有结果时不关，免得结果落到后来打开的闹钟上
                        if (!alarmSaving) {
                            creatingAlarm = false
                            editingAlarm = null
                            alarmEditorError = null
                        }
                    },
                    onSave = { saved ->
                        if (!AdminApiHelper.isLive(app)) {
                            if (isNew) {
                                val nextId = (alarms.maxOfOrNull { it.id } ?: 0L) + 1L
                                alarms = listOf(saved.copy(id = nextId)) + alarms
                                say("已创建音乐闹钟", "ok")
                            } else {
                                replaceAlarm(saved)
                                say("已保存闹钟修改", "ok")
                            }
                            creatingAlarm = false
                            editingAlarm = null
                            alarmEditorError = null
                        } else if (!alarmSaving) {
                            alarmSaving = true
                            alarmEditorError = null
                            scope.launch {
                                try {
                                    val res = if (isNew) {
                                        AdminApiHelper.requestJson(app, "POST", "/api/alarms", alarmPayload(saved))
                                    } else {
                                        AdminApiHelper.requestJson(app, "PUT", "/api/alarms/${saved.id}", alarmPayload(saved))
                                    }
                                    res.onSuccess {
                                        say(if (isNew) "已创建音乐闹钟" else "已保存闹钟修改", "ok")
                                        creatingAlarm = false
                                        editingAlarm = null
                                        alarmEditorError = null
                                        alarmSaving = false
                                        scope.launch {
                                            AdminApiHelper.requestJson(app, "GET", "/api/alarms").onSuccess { applyAlarmsJson(it) }
                                        }
                                    }.onFailure { err ->
                                        alarmEditorError = err.message?.takeIf { it.isNotBlank() } ?: "保存闹钟失败"
                                    }
                                } finally {
                                    alarmSaving = false
                                }
                            }
                        }
                    },
                    onDelete = { id ->
                        if (!AdminApiHelper.isLive(app)) {
                            alarms = alarms.filterNot { it.id == id }
                            creatingAlarm = false
                            editingAlarm = null
                            alarmEditorError = null
                            say("已删除闹钟", "ok")
                        } else if (!alarmSaving) {
                            alarmSaving = true
                            alarmEditorError = null
                            scope.launch {
                                try {
                                    AdminApiHelper.requestJson(app, "DELETE", "/api/alarms/$id")
                                        .onSuccess {
                                            alarms = alarms.filterNot { it.id == id }
                                            say("已删除闹钟", "ok")
                                            creatingAlarm = false
                                            editingAlarm = null
                                            alarmEditorError = null
                                            alarmSaving = false
                                            scope.launch {
                                                AdminApiHelper.requestJson(app, "GET", "/api/alarms").onSuccess { applyAlarmsJson(it) }
                                            }
                                        }
                                        .onFailure { err ->
                                            alarmEditorError = err.message?.takeIf { it.isNotBlank() } ?: "删除闹钟失败"
                                        }
                                } finally {
                                    alarmSaving = false
                                }
                            }
                        }
                    },
                )
            }
        }

        if (stereoLabOpen) {
            StereoLabDialog(
                app = app,
                speakers = speakers,
                pairs = stereoPairs,
                initial = stereoEditingPair,
                streamReady = stereoStreamReady,
                onDismiss = { stereoLabOpen = false },
                onSaved = { saved, msg ->
                    stereoLabOpen = false
                    say(msg, "ok")
                    if (saved != null) {
                        val idx = stereoPairs.indexOfFirst { it.id == saved.id }
                        if (idx >= 0) stereoPairs[idx] = saved else stereoPairs.add(saved)
                    }
                    if (AdminApiHelper.isLive(app)) {
                        scope.launch {
                            AdminApiHelper.requestJson(app, "GET", "/api/stereo").onSuccess { applyStereoJson(it) }
                        }
                    }
                },
                onDeleted = { deletedId, msg ->
                    stereoLabOpen = false
                    say(msg, "ok")
                    stereoPairs.removeAll { it.id == deletedId }
                    if (AdminApiHelper.isLive(app)) {
                        scope.launch {
                            AdminApiHelper.requestJson(app, "GET", "/api/stereo").onSuccess { applyStereoJson(it) }
                        }
                    }
                },
            )
        }

        AnimatedVisibility(
            visible = pageToast != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(
                    start = DesignTokens.Layout.gutterDp,
                    end = DesignTokens.Layout.gutterDp,
                    bottom = bottomClearance + DesignTokens.Layout.dockBottomMarginDp,
                ),
        ) {
            pageToast?.let { toast ->
                val toneColor = when (toast.tone) {
                    "bad" -> palette.bad
                    "ok" -> palette.ok
                    else -> palette.stone
                }
                val shape = RoundedCornerShape(DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(palette.elevated.copy(alpha = if (palette.isDark) 0.96f else 0.94f))
                        .border(DesignTokens.Glass.borderWidth, toneColor.copy(alpha = 0.35f), shape)
                        .clickable(enabled = toast.tone != "busy") {
                            if (toast.tone != "busy") pageToast = null
                        }
                        .padding(horizontal = DesignTokens.Layout.gutterDp, vertical = DesignTokens.Layout.playerCoverRadiusDp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(DesignTokens.Layout.sheetHandleHeightDp)
                            .clip(CircleShape)
                            .background(toneColor),
                    )
                    Text(
                        text = toast.text,
                        color = if (toast.tone == "bad") palette.bad else palette.inkBright,
                        fontSize = DesignTokens.TypeSize.caption,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeakerSquareBtn(
    text: String,
    primary: Boolean,
    small: Boolean,
    quiet: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2)
    val bg = when {
        danger -> palette.heart
        primary -> palette.stone
        quiet -> Color.Transparent
        else -> palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f)
    }
    val fg = when {
        danger -> Color.White
        primary -> palette.inkOnStone
        quiet -> palette.ink2
        else -> palette.inkBright
    }
    Box(
        modifier = Modifier
            .heightIn(min = if (small) DesignTokens.Layout.sheetHandleWidthDp else DesignTokens.Layout.chipHeightDp)
            .alpha(if (enabled) 1f else 0.42f)
            .clip(shape)
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (quiet) DesignTokens.Layout.playerCoverRadiusDp else DesignTokens.Layout.gutterDp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = if (small) DesignTokens.TypeSize.caption else DesignTokens.TypeSize.body,
            fontWeight = FontWeight(520),
            maxLines = 1,
        )
    }
}

/** 闹钟能选的歌单：编号和「名字（几首）」。 */
internal fun alarmPlaylistChoices(root: JSONObject): List<Pair<String, String>> {
    val arr = root.optJSONArray("playlists") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val p = arr.optJSONObject(i) ?: return@mapNotNull null
        val id = p.optString("guid")
        val name = p.optString("name")
        if (id.isBlank() || name.isBlank()) null else id to "$name（${p.optInt("trackCount")} 首）"
    }
}

/** 闹钟能选的榜单：「平台:榜单」和「平台名 · 榜单名」。 */
internal fun alarmChartChoices(root: JSONObject): List<Pair<String, String>> {
    val plats = root.optJSONArray("platforms") ?: return emptyList()
    return (0 until plats.length()).flatMap { i ->
        val p = plats.optJSONObject(i) ?: return@flatMap emptyList()
        val key = p.optString("key")
        val charts = p.optJSONArray("charts") ?: return@flatMap emptyList()
        (0 until charts.length()).mapNotNull { j ->
            val c = charts.optJSONObject(j) ?: return@mapNotNull null
            val chart = c.optString("key")
            if (key.isBlank() || chart.isBlank()) null
            else "$key:$chart" to "${p.optString("name").ifBlank { key }} · ${c.optString("title").ifBlank { chart }}"
        }
    }
}

/** 服务器记的是 UTC 时间，换成手机所在时区再写成「03/15 09:20」。读不懂时返回空。 */
internal fun calendarCheckedLabel(raw: String, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String = runCatching {
    java.time.OffsetDateTime.parse(raw).atZoneSameInstant(zone).format(java.time.format.DateTimeFormatter.ofPattern("MM/dd HH:mm"))
}.getOrDefault("")

/** 一组音箱，行与行只隔一条线。 */
@Composable
private fun SpeakerRows(list: List<SpeakerDeviceState>, pairs: List<StereoPairRecord>, onOpen: (String) -> Unit) {
    Column {
        Box(Modifier.fillMaxWidth().height(DesignTokens.Layout.hairlineDp).background(LocalPalette.current.lineSoft))
        for (s in list) SpeakerDeviceRow(speaker = s, stereoBadge = stereoRoleBadgeOf(s.id, pairs), onClick = { onOpen(s.id) })
    }
}

@Composable
private fun SpeakerNoticeCard(notice: SpeakerNotice, onGo: () -> Unit) {
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(layout.spaceSmDp))
            .background(palette.panel)
            .padding(horizontal = layout.folderTreeToggleDp, vertical = layout.space3xlDp),
    ) {
        Text(
            notice.title,
            color = when (notice.tone) { "error" -> palette.bad; "warn" -> palette.stone; else -> palette.ink },
            fontSize = DesignTokens.TypeSize.body, lineHeight = DesignTokens.TypeSize.bodyLineHeight, fontWeight = FontWeight(520),
        )
        if (notice.body.isNotBlank()) Text(notice.body, color = palette.ink2, fontSize = DesignTokens.TypeSize.body, lineHeight = DesignTokens.TypeSize.bodyLineHeight)
        if (notice.act.isNotBlank()) Box(Modifier.padding(top = layout.spaceXlDp)) {
            SpeakerSquareBtn(text = notice.act, primary = false, small = true, onClick = onGo)
        }
    }
}

@Composable
private fun SpeakerDeviceRow(
    speaker: SpeakerDeviceState,
    stereoBadge: Pair<String, Boolean>? = null,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val modeLabel = when (speaker.mode) {
        "takeover" -> "接管"
        "observe" -> "观察"
        else -> "不接入"
    }
    val modeColor = when (speaker.mode) {
        "takeover" -> palette.stone
        "observe" -> palette.teal
        else -> palette.ink3
    }
    val status = speakerStatus(speaker)
    Column(modifier = Modifier.fillMaxWidth().alpha(if (speaker.inAccount) 1f else 0.55f)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = DesignTokens.Layout.announceTileLowDp + DesignTokens.Layout.space2xsDp)
                .clickable(onClick = onClick)
                .padding(vertical = DesignTokens.Layout.space2xlDp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xlDp),
        ) {
            SpeakerBodyIcon(
                mode = speaker.mode,
                listening = speaker.watchState == "listening",
                modifier = Modifier.size(width = DesignTokens.Layout.folderRowIconDp, height = DesignTokens.Layout.trackCoverSizeDp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXsDp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
                ) {
                    Text(
                        text = speaker.name,
                        color = palette.ink,
                        fontSize = DesignTokens.TypeSize.bodyLarge,
                        lineHeight = DesignTokens.TypeSize.bodyLargeLineHeight,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (stereoBadge != null) {
                        val badgeShape = RoundedCornerShape(DesignTokens.Layout.chipRadiusDp)
                        val badgeColor = if (stereoBadge.second) palette.stone else palette.ink2
                        Box(
                            modifier = Modifier
                                .clip(badgeShape)
                                .background(badgeColor.copy(alpha = if (stereoBadge.second) 0.14f else 0.08f))
                                .border(DesignTokens.Layout.hairlineDp, badgeColor.copy(alpha = if (stereoBadge.second) 0.35f else 0.2f), badgeShape)
                                .padding(horizontal = DesignTokens.Layout.spaceSmDp, vertical = DesignTokens.Layout.space2xsDp),
                        ) {
                            Text(
                                text = stereoBadge.first,
                                color = badgeColor,
                                fontSize = DesignTokens.TypeSize.tag,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(DesignTokens.Layout.trackCoverRadiusDp)
                            .clip(CircleShape)
                            .background(if (speaker.isOnline) palette.ok else palette.ink3),
                    )
                    Text(
                        text = if (!speaker.inAccount) "不在账号中" else if (speaker.isOnline) "在线" else "离线",
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption,
                        lineHeight = DesignTokens.TypeSize.folderNoteLineHeight,
                    )
                    Text(
                        text = speaker.modelSubtitle,
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.caption,
                        lineHeight = DesignTokens.TypeSize.folderNoteLineHeight,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (status != null) {
                    Text(
                        text = status.first,
                        color = if (status.second) palette.bad else palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption,
                        lineHeight = DesignTokens.TypeSize.folderNoteLineHeight,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = if (speaker.inAccount) modeLabel else "设置",
                color = modeColor,
                fontSize = DesignTokens.TypeSize.folderNote,
                fontWeight = FontWeight.Medium,
            )
            TfVectorIcon(icon = TfIcon.ChevronRight, tint = palette.ink3, size = DesignTokens.Layout.dockBottomMarginDp)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(DesignTokens.Glass.borderWidth * 0.6f)
                .background(palette.lineSoft),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlarmFullCard(
    alarm: MusicAlarmRecord,
    canEdit: Boolean = true,
    onToggle: (Boolean) -> Unit,
    onTest: () -> Unit,
    onSnooze: () -> Unit,
    onStop: () -> Unit,
    onEdit: () -> Unit,
) {
    val palette = LocalPalette.current
    val isRinging = alarm.active?.status == "ringing"
    val isSnoozed = alarm.active?.status == "snoozed"
    val cardShape = RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp)
    val previews = remember(alarm.nextItems, alarm.hour, alarm.minute, alarm.repeatKind, alarm.weekdaysMask) {
        alarm.nextItems.ifEmpty {
            computeAlarmPreviews(alarm.hour, alarm.minute, alarm.repeatKind, alarm.weekdaysMask, limit = 3)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (alarm.enabled || alarm.active != null) 1f else 0.62f)
            .clip(cardShape)
            .background(palette.ink.copy(alpha = if (palette.isDark) 0.065f else 0.05f))
            .border(
                width = if (isRinging) DesignTokens.Glass.borderWidth * 1.5f else DesignTokens.Glass.borderWidth * 0.8f,
                color = if (isRinging) palette.stone.copy(alpha = 0.55f) else palette.lineSoft,
                shape = cardShape,
            )
            .padding(DesignTokens.Layout.gutterDp),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
    ) {
        // 响铃中 / 延后中状态条（Alarms.tsx:234-248）
        if (alarm.active != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                    .background(palette.stone.copy(alpha = 0.12f))
                    .border(DesignTokens.Glass.borderWidth, palette.stone.copy(alpha = 0.28f), RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                    .padding(DesignTokens.Layout.playerCoverRadiusDp),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
            ) {
                Text(
                    text = if (isRinging) {
                        val roundText = if (alarm.active.round > 1) "（第 ${alarm.active.round} 轮）" else ""
                        "正在响铃$roundText · ${alarm.active.currentLabel}"
                    } else {
                        "已延后，将在 ${alarm.active.snoozeLabel} 再次响铃"
                    },
                    color = palette.inkBright,
                    fontSize = DesignTokens.TypeSize.caption,
                    fontWeight = FontWeight.Medium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                    if (isRinging) {
                        SpeakerSquareBtn(text = "延后 5 分钟", primary = false, small = true, onClick = onSnooze)
                    }
                    SpeakerSquareBtn(text = "立即停止", primary = true, small = true, onClick = onStop)
                }
            }
        }

        // 时间 + 重复规则行（alarms.css:167 移动端横向 baseline）
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
        ) {
            Text(
                text = "${pad2(alarm.hour)}:${pad2(alarm.minute)}",
                color = palette.inkBright,
                fontSize = DesignTokens.TypeSize.displayLarge,
                fontWeight = FontWeight.Light,
            )
            Text(
                text = alarmRepeatSummary(alarm),
                color = if (alarm.enabled) palette.stone else palette.ink3,
                fontSize = DesignTokens.TypeSize.caption,
                modifier = Modifier.padding(bottom = DesignTokens.Layout.sheetHandleHeightDp),
            )
        }

        // 名称 + 音箱胶囊 + 状态胶囊
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = alarm.name,
                color = palette.inkBright,
                fontSize = DesignTokens.TypeSize.body,
                fontWeight = FontWeight.Medium,
            )
            AlarmPillBadge(text = alarm.deviceName, tone = "normal")
            if (alarm.createdByName.isNotBlank()) AlarmPillBadge(text = "${alarm.createdByName}建的", tone = "normal")
            if (isRinging) AlarmPillBadge(text = "响铃中", tone = "ring")
            if (isSnoozed) AlarmPillBadge(text = "延后中", tone = "ring")
            if (!isRinging && !isSnoozed && alarm.lastStatus == "failed") AlarmPillBadge(text = "上次失败", tone = "warn")
            if (!isRinging && !isSnoozed && alarm.lastStatus == "skipped") AlarmPillBadge(text = "上次已跳过", tone = "normal")
        }
        if (alarm.lastError.isNotBlank()) {
            Text(
                text = "上次异常：${alarm.lastError}",
                color = palette.bad,
                fontSize = DesignTokens.TypeSize.micro,
            )
        }
        if (alarm.calendarWarning.isNotBlank()) {
            Text(
                text = alarm.calendarWarning,
                color = palette.stone,
                fontSize = DesignTokens.TypeSize.micro,
            )
        }

        // 音源 / 结束方式 / 音量元信息行（Alarms.tsx:264-268）
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
        ) {
            Text("音源：${alarm.sourceLabel}", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
            Text(alarmEndSummary(alarm), color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
            Text(
                text = if (alarm.volume > 0) "音量 ${alarm.volume}%${if (alarm.restoreVolume) "（结束后恢复）" else ""}" else "沿用当前音量",
                color = palette.ink2,
                fontSize = DesignTokens.TypeSize.caption,
            )
        }

        // 下次响铃日期 chips（Alarms.tsx:273-282）
        if (alarm.enabled && previews.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
            ) {
                previews.forEach { p ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(DesignTokens.Layout.sheetHandleHeightDp))
                            .background(palette.ink.copy(alpha = if (palette.isDark) 0.08f else 0.06f))
                            .padding(horizontal = DesignTokens.Layout.trackCoverRadiusDp, vertical = DesignTokens.Layout.dockCapsulePaddingDp / 2),
                    ) {
                        Text(
                            text = "${p.dateLabel} ${p.weekday}${if (p.note != null) " ${p.note}" else ""}",
                            color = palette.ink3,
                            fontSize = DesignTokens.TypeSize.micro,
                        )
                    }
                }
            }
        }

        // 底部操作行：试听 + 编辑 + 开关（Alarms.tsx:285-299）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(DesignTokens.Glass.borderWidth * 0.6f)
                .background(palette.lineSoft),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            if (canEdit) {
                SpeakerSquareBtn(text = "试听", primary = false, small = true, quiet = true, onClick = onTest)
                Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                SpeakerSquareBtn(text = "编辑", primary = false, small = true, onClick = onEdit)
                Spacer(Modifier.width(DesignTokens.Layout.playerCoverRadiusDp))
                TfSwitch(
                    checked = alarm.enabled,
                    onCheckedChange = onToggle,
                )
            } else {
                Text(
                    text = if (alarm.enabled) "已开启 · 只读" else "已关闭 · 只读",
                    color = palette.ink3,
                    fontSize = DesignTokens.TypeSize.caption,
                )
            }
        }
    }
}

@Composable
private fun AlarmPillBadge(text: String, tone: String) {
    val palette = LocalPalette.current
    val bg = when (tone) {
        "ring" -> palette.stone.copy(alpha = 0.18f)
        "ok" -> palette.ok.copy(alpha = 0.15f)
        "warn" -> palette.bad.copy(alpha = 0.16f)
        else -> palette.ink.copy(alpha = 0.09f)
    }
    val fg = when (tone) {
        "ring" -> palette.stone
        "ok" -> palette.ok
        "warn" -> palette.bad
        else -> palette.ink2
    }
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = DesignTokens.Layout.trackCoverRadiusDp, vertical = DesignTokens.Layout.dockCapsulePaddingDp / 2),
    ) {
        Text(text = text, color = fg, fontSize = DesignTokens.TypeSize.micro, fontWeight = FontWeight.Medium)
    }
}

/**
 * 1:1 复刻 `web/src/components/Alarms.tsx:344-818` 的完整闹钟新建/编辑抽屉。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlarmEditorDialog(
    initial: MusicAlarmRecord,
    isNew: Boolean,
    speakers: List<SpeakerDeviceState>,
    saving: Boolean = false,
    errorText: String? = null,
    onDismiss: () -> Unit,
    onSave: (MusicAlarmRecord) -> Unit,
    onDelete: (Long) -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? TrackFerryApp }
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var hour by remember(initial.id) { mutableIntStateOf(initial.hour) }
    var minute by remember(initial.id) { mutableIntStateOf(initial.minute) }
    var deviceId by remember(initial.id) { mutableStateOf(initial.deviceId) }
    var repeatKind by remember(initial.id) { mutableStateOf(initial.repeatKind) }
    var weekdaysMask by remember(initial.id) { mutableIntStateOf(initial.weekdaysMask) }
    var sourceKind by remember(initial.id) { mutableStateOf(initial.sourceKind) }
    var sourceRef by remember(initial.id) { mutableStateOf(initial.sourceRef) }
    var sourceLabel by remember(initial.id) { mutableStateOf(initial.sourceLabel) }
    var shuffle by remember(initial.id) { mutableStateOf(initial.shuffle) }
    var endMode by remember(initial.id) { mutableStateOf(initial.endMode) }
    var endValueText by remember(initial.id) { mutableStateOf(initial.endValue.toString()) }
    var volumeText by remember(initial.id) { mutableStateOf(initial.volume.toString()) }
    var restoreVolume by remember(initial.id) { mutableStateOf(initial.restoreVolume) }
    var fallbackTone by remember(initial.id) { mutableStateOf(initial.fallbackTone) }
    var skipIfPlaying by remember(initial.id) { mutableStateOf(initial.conflictMode == "skip") }

    val remotePlaylists = remember { mutableStateListOf<Pair<String, String>>() }
    val remoteCharts = remember { mutableStateListOf<Pair<String, String>>() }
    var preparing by remember { mutableStateOf(false) }
    var prepError by remember { mutableStateOf<String?>(null) }
    var prepNote by remember { mutableStateOf("") }
    var prepareTurn by remember { mutableIntStateOf(0) }
    var chartError by remember { mutableStateOf<String?>(null) }
    var readingCharts by remember { mutableStateOf(true) }
    LaunchedEffect(prepareTurn, sourceKind, sourceRef) {
        if (prepareTurn == 0 || sourceKind != "online" || sourceRef.isBlank()) return@LaunchedEffect
        val body = JSONObject().put("source_kind", sourceKind).put("source_ref", sourceRef)
        playbackResult {
            val reply = AdminApiHelper.requestJson(app, "POST", "/api/alarms/prepare", body).getOrThrow()
            check(reply.optBoolean("ok", true)) { reply.optString("detail").ifBlank { "音源暂不可用" } }
            prepNote = reply.optString("detail").ifBlank { "音源已缓存就绪" }
        }.onFailure { prepError = it.message ?: "音源预检失败" }
        preparing = false
    }
    LaunchedEffect(app) {
        if (!AdminApiHelper.isLive(app)) return@LaunchedEffect
        AdminApiHelper.requestJson(app, "GET", "/api/library/playlists?source=all").onSuccess { root ->
            remotePlaylists.clear()
            remotePlaylists.addAll(alarmPlaylistChoices(root))
        }
        AdminApiHelper.requestJson(app, "GET", "/api/charts").onSuccess { root ->
            remoteCharts.clear()
            remoteCharts.addAll(alarmChartChoices(root))
        }.onFailure { chartError = it.message ?: "读取平台榜单失败" }
        readingCharts = false
    }
    var formError by remember { mutableStateOf<String?>(null) }

    val sourceTab = if (sourceKind == "track" || sourceKind == "online") "single" else sourceKind
    val hourChoices = remember { (0..23).map { pad2(it) } }
    val minuteChoices = remember { (0..59).map { pad2(it) } }
    val speakerChoices = speakers.map { "${it.name}（${it.hardware}）" }
    val selectedSpeakerIdx = speakers.indexOfFirst { it.id == deviceId }.let { if (it >= 0) it else 0 }
    val isLive = AdminApiHelper.rememberIsLive(app)
    var preview by remember(hour, minute, repeatKind, weekdaysMask, isLive) {
        mutableStateOf(
            if (isLive) null else AlarmPreviewResult(computeAlarmPreviews(hour, minute, repeatKind, weekdaysMask, limit = 3), ""),
        )
    }
    var previewFailed by remember(hour, minute, repeatKind, weekdaysMask, isLive) { mutableStateOf(false) }
    // 非沙盒模式实调 POST /api/alarms/preview 获取精准中国法定节假日/调休预览（最多 3 条）
    LaunchedEffect(hour, minute, repeatKind, weekdaysMask, app, isLive) {
        if (!isLive) return@LaunchedEffect
        val req = JSONObject()
            .put("hour", hour)
            .put("minute", minute)
            .put("repeat_kind", repeatKind)
            .put("weekdays_mask", weekdaysMask)
        preview = AdminApiHelper.requestJson(app, "POST", "/api/alarms/preview", req)
            .getOrNull()?.let { parseAlarmPreviewResponse(it, hour, minute) }
        previewFailed = preview == null
    }
    val inputShape = RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // 保存中不收触摸，抽屉不会被拖下去停在半空
        Box(
            Modifier.pointerInput(saving) {
                if (saving) awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            },
        ) {
        GlassBottomSheet(
            visible = true,
            title = if (isNew) "新建音乐闹钟" else "编辑音乐闹钟",
            onDismiss = onDismiss,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
            ) {
                // 1. 闹钟名称
                Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp)) {
                    Text("闹钟名称", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = DesignTokens.Layout.chipHeightDp)
                            .clip(inputShape)
                            .background(palette.ink.copy(alpha = if (palette.isDark) 0.08f else 0.055f))
                            .border(DesignTokens.Glass.borderWidth, palette.line, inputShape)
                            .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        BasicTextField(
                            value = name,
                            onValueChange = { if (it.length <= 32) name = it },
                            singleLine = true,
                            textStyle = TextStyle(color = palette.inkBright, fontSize = DesignTokens.TypeSize.body),
                            cursorBrush = SolidColor(palette.stone),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                // 2. 响铃时间（小时 : 分钟 双液态玻璃下拉）
                Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp)) {
                    Text("响铃时间", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        SettingPickButton(
                            selected = pad2(hour),
                            options = hourChoices,
                            onSelect = { picked -> hour = picked.toIntOrNull() ?: hour },
                            modifier = Modifier.width(DesignTokens.Layout.playerCoverDp),
                        )
                        Text(":", color = palette.ink3, fontSize = DesignTokens.TypeSize.titleHero, fontWeight = FontWeight.SemiBold)
                        SettingPickButton(
                            selected = pad2(minute),
                            options = minuteChoices,
                            onSelect = { picked -> minute = picked.toIntOrNull() ?: minute },
                            modifier = Modifier.width(DesignTokens.Layout.playerCoverDp),
                        )
                    }
                }

                // 3. 目标音箱
                Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp)) {
                    Text("目标音箱", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    SettingPickIndexButton(
                        selectedIndex = selectedSpeakerIdx,
                        options = speakerChoices,
                        onSelectIndex = { idx ->
                            if (idx in speakers.indices) deviceId = speakers[idx].id
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // 4. 重复规则（5 个胶囊 + 自定义星期 7 个圆钮 + 接下来预计响铃日期预览）
                Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                    Text("重复规则", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        ALARM_REPEAT_OPTIONS.forEach { (key, label) ->
                            val on = repeatKind == key
                            Box(
                                modifier = Modifier
                                    .heightIn(min = DesignTokens.Layout.sheetHandleWidthDp)
                                    .clip(CircleShape)
                                    .background(if (on) palette.stone else palette.ink.copy(alpha = 0.055f))
                                    .border(DesignTokens.Glass.borderWidth, if (on) palette.stone else palette.line, CircleShape)
                                    .clickable { repeatKind = key }
                                    .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    color = if (on) palette.inkOnStone else palette.ink2,
                                    fontSize = DesignTokens.TypeSize.caption,
                                    fontWeight = if (on) FontWeight(520) else FontWeight.Normal,
                                )
                            }
                        }
                    }

                    if (repeatKind == "weekdays") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                        ) {
                            ALARM_WEEKDAYS.forEach { (bit, label) ->
                                val on = (weekdaysMask and bit) != 0
                                Box(
                                    modifier = Modifier
                                        .size(DesignTokens.Layout.nowBarCoverSizeDp)
                                        .clip(CircleShape)
                                        .background(if (on) palette.stone else palette.ink.copy(alpha = 0.055f))
                                        .border(DesignTokens.Glass.borderWidth, if (on) palette.stone else palette.line, CircleShape)
                                        .clickable { weekdaysMask = weekdaysMask xor bit },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        color = if (on) palette.inkOnStone else palette.ink2,
                                        fontSize = DesignTokens.TypeSize.caption,
                                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    }

                    // 接下来预计响铃日期预览（Alarms.tsx:601-616）
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                            .background(palette.ink.copy(alpha = if (palette.isDark) 0.06f else 0.045f))
                            .border(DesignTokens.Glass.borderWidth * 0.7f, palette.lineSoft, RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                            .padding(DesignTokens.Layout.playerCoverRadiusDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        Text("接下来预计响铃日期", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                        val previews = preview?.items
                        preview?.warning?.takeIf { it.isNotBlank() }?.let {
                            Text(it, color = palette.bad, fontSize = DesignTokens.TypeSize.micro)
                        }
                        if (previewFailed) {
                            Text("读取响铃日期失败", color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
                        } else if (previews == null) {
                            Text("正在读取响铃日期…", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                        } else if (previews.isEmpty()) {
                            Text("当前规则下暂无匹配的响铃日期", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                            ) {
                                previews.forEach { p ->
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2))
                                            .background(palette.ink.copy(alpha = 0.075f))
                                            .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp, vertical = DesignTokens.Layout.dockCapsulePaddingDp),
                                    ) {
                                        Text(
                                            text = "${p.dateLabel} ${p.weekday} ${p.time}${if (p.note != null) " ${p.note}" else ""}",
                                            color = palette.inkBright,
                                            fontSize = DesignTokens.TypeSize.micro,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 5. 响铃音源（我的收藏 / 歌单 / 平台榜单 / 指定单曲）
                Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                    Text("响铃音源", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        ALARM_SOURCE_TABS.forEach { (tabKey, label) ->
                            val on = sourceTab == tabKey
                            Box(
                                modifier = Modifier
                                    .heightIn(min = DesignTokens.Layout.sheetHandleWidthDp)
                                    .clip(CircleShape)
                                    .background(if (on) palette.stone else palette.ink.copy(alpha = 0.055f))
                                    .border(DesignTokens.Glass.borderWidth, if (on) palette.stone else palette.line, CircleShape)
                                    .clickable {
                                        if (on) return@clickable
                                        formError = null
                                        preparing = false
                                        prepError = null
                                        prepNote = ""
                                        when (tabKey) {
                                            "favorites" -> {
                                                sourceKind = "favorites"
                                                sourceRef = "{}"
                                                sourceLabel = "我的收藏"
                                            }
                                            "list" -> {
                                                sourceKind = "list"
                                                val firstPl = if (AdminApiHelper.isLive(app)) {
                                                    remotePlaylists.firstOrNull()
                                                } else {
                                                    remotePlaylists.firstOrNull() ?: ALARM_SAMPLE_PLAYLISTS.firstOrNull()
                                                }
                                                if (firstPl != null) {
                                                    sourceRef = JSONObject().put("list_id", firstPl.first).toString()
                                                    sourceLabel = "歌单：${firstPl.second.substringBefore('（')}"
                                                } else {
                                                    sourceRef = ""
                                                    sourceLabel = ""
                                                }
                                            }
                                            "chart" -> {
                                                sourceKind = "chart"
                                                val first = (if (isLive) remoteCharts.toList() else ALARM_CHART_CHOICES).firstOrNull()
                                                sourceRef = first?.let { chartRef(it.first) }.orEmpty()
                                                sourceLabel = first?.second.orEmpty()
                                            }
                                            else -> {
                                                sourceKind = "track"
                                                sourceRef = ""
                                                sourceLabel = ""
                                            }
                                        }
                                    }
                                    .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    color = if (on) palette.inkOnStone else palette.ink2,
                                    fontSize = DesignTokens.TypeSize.caption,
                                    fontWeight = if (on) FontWeight(520) else FontWeight.Normal,
                                )
                            }
                        }
                    }

                    if (sourceKind == "list") {
                        val effectivePlaylists = if (AdminApiHelper.isLive(app)) {
                            remotePlaylists.toList()
                        } else {
                            if (remotePlaylists.isNotEmpty()) remotePlaylists.toList() else ALARM_SAMPLE_PLAYLISTS
                        }
                        if (effectivePlaylists.isEmpty()) {
                            Text(
                                text = "当前曲库暂无可选歌单，请先在曲库页新建歌单或同步网易云歌单。",
                                color = palette.ink3,
                                fontSize = DesignTokens.TypeSize.caption,
                            )
                        } else {
                            LaunchedEffect(effectivePlaylists, sourceKind) {
                                if (sourceRef.isBlank()) {
                                    sourceRef = JSONObject().put("list_id", effectivePlaylists.first().first).toString()
                                    sourceLabel = "歌单：${effectivePlaylists.first().second.substringBefore('（')}"
                                }
                            }
                            val labels = effectivePlaylists.map { it.second }
                            val currentListId = runCatching { JSONObject(sourceRef).optString("list_id") }.getOrDefault(sourceRef)
                            val selectedPlaylistIdx = effectivePlaylists.indexOfFirst { it.first == currentListId }.let { if (it >= 0) it else 0 }
                            SettingPickIndexButton(
                                selectedIndex = selectedPlaylistIdx,
                                options = labels,
                                onSelectIndex = { idx ->
                                    val item = effectivePlaylists.getOrNull(idx)
                                    if (item != null) {
                                        sourceRef = JSONObject().put("list_id", item.first).toString()
                                        sourceLabel = "歌单：${item.second.substringBefore('（')}"
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    } else if (sourceKind == "chart") {
                        val chartChoices = if (isLive) remoteCharts.toList() else ALARM_CHART_CHOICES
                        if (chartChoices.isEmpty()) Text(chartError ?: if (readingCharts) "正在读取平台榜单…" else "没有可用的平台榜单", color = palette.ink2)
                        else {
                        LaunchedEffect(chartChoices, sourceKind) {
                            if (sourceRef.isBlank()) { sourceRef = chartRef(chartChoices.first().first); sourceLabel = chartChoices.first().second }
                        }
                        val labels = chartChoices.map { it.second }
                        val currentKey = runCatching {
                            val o = JSONObject(sourceRef)
                            "${o.optString("platform")}:${o.optString("chart_key")}"
                        }.getOrDefault(sourceRef)
                        val selectedChartIdx = chartChoices.indexOfFirst { it.first == currentKey }.let { if (it >= 0) it else 0 }
                        SettingPickIndexButton(
                            selectedIndex = selectedChartIdx,
                            options = labels,
                            onSelectIndex = { idx ->
                                val item = chartChoices.getOrNull(idx)
                                if (item != null) {
                                    val parts = item.first.split(":", limit = 2)
                                    sourceRef = JSONObject()
                                        .put("platform", parts.getOrElse(0) { "netease" })
                                        .put("chart_key", parts.getOrElse(1) { item.first })
                                        .toString()
                                    sourceLabel = item.second
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        }
                    } else if (sourceTab == "single") {
                        AlarmSongPicker(app, sourceLabel, preparing, prepNote, prepError,
                            retry = { preparing = true; prepError = null; prepareTurn++ }) { kind, ref, label ->
                            formError = null
                            sourceKind = kind
                            sourceRef = ref
                            sourceLabel = label
                            prepError = null
                            preparing = kind == "online"
                            prepNote = if (preparing) "" else "曲库曲目已就绪，可直接保存"
                            if (preparing) prepareTurn++
                        }
                    }
                }

                // 6. 结束方式 + 次数/时长 + 响铃音量
                Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp)) {
                    Text("结束方式", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    val endLabels = ALARM_END_OPTIONS.map { it.second }
                    val curEndLabel = ALARM_END_OPTIONS.firstOrNull { it.first == endMode }?.second ?: endLabels.first()
                    SettingPickButton(
                        selected = curEndLabel,
                        options = endLabels,
                        onSelect = { picked ->
                            val key = ALARM_END_OPTIONS.firstOrNull { it.second == picked }?.first ?: "once"
                            endMode = key
                            endValueText = when (key) {
                                "duration" -> "10"
                                "repeat_count" -> "3"
                                else -> "1"
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (endMode != "once") {
                    Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp)) {
                        Text(
                            text = if (endMode == "repeat_count") "循环次数（1–20）" else "最长分钟数（1–60）",
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.caption,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = DesignTokens.Layout.chipHeightDp)
                                .clip(inputShape)
                                .background(palette.ink.copy(alpha = if (palette.isDark) 0.08f else 0.055f))
                                .border(DesignTokens.Glass.borderWidth, palette.line, inputShape)
                                .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            BasicTextField(
                                value = endValueText,
                                onValueChange = { endValueText = it.filter(Char::isDigit).take(2) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                textStyle = TextStyle(color = palette.inkBright, fontSize = DesignTokens.TypeSize.body),
                                cursorBrush = SolidColor(palette.stone),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp)) {
                    Text("响铃音量（0 表示沿用音箱当前音量）", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = DesignTokens.Layout.chipHeightDp)
                            .clip(inputShape)
                            .background(palette.ink.copy(alpha = if (palette.isDark) 0.08f else 0.055f))
                            .border(DesignTokens.Glass.borderWidth, palette.line, inputShape)
                            .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        BasicTextField(
                            value = volumeText,
                            onValueChange = { volumeText = it.filter(Char::isDigit).take(3) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = TextStyle(color = palette.inkBright, fontSize = DesignTokens.TypeSize.body),
                            cursorBrush = SolidColor(palette.stone),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                // 7. 4 个高级开关卡片（Alarms.tsx:781-800）
                Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                    AlarmSwitchCard(
                        title = "响铃后恢复原音量",
                        subtitle = "停止后还回原来的音量",
                        checked = restoreVolume,
                        onCheckedChange = { restoreVolume = it },
                    )
                    AlarmSwitchCard(
                        title = "拉取失败时兜底",
                        subtitle = "回退曲库随机或提示音",
                        checked = fallbackTone,
                        onCheckedChange = { fallbackTone = it },
                    )
                    AlarmSwitchCard(
                        title = "正在播放时跳过",
                        subtitle = "音箱在播歌时不打断",
                        checked = skipIfPlaying,
                        onCheckedChange = { skipIfPlaying = it },
                    )
                    if (sourceKind == "favorites" || sourceKind == "list" || sourceKind == "chart") {
                        AlarmSwitchCard(
                            title = "随机挑一首",
                            subtitle = "每次响铃换不同的歌",
                            checked = shuffle,
                            onCheckedChange = { shuffle = it },
                        )
                    }
                }

                val shownError = formError?.takeIf { it.isNotBlank() } ?: errorText?.takeIf { it.isNotBlank() }
                if (shownError != null) {
                    Text(shownError, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
                }

                // 8. 底部操作栏（删除 / 取消 / 创建闹钟）
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DesignTokens.Glass.borderWidth * 0.7f)
                        .background(palette.line),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = DesignTokens.Layout.trackCoverRadiusDp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (!isNew) {
                        SpeakerSquareBtn(
                            text = "删除",
                            primary = false,
                            small = true,
                            danger = true,
                            enabled = !saving,
                            onClick = { onDelete(initial.id) },
                        )
                    } else {
                        Spacer(Modifier.width(DesignTokens.Layout.dockCapsulePaddingDp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                        SpeakerSquareBtn(text = "取消", primary = false, small = true, quiet = true, enabled = !saving, onClick = onDismiss)
                        SpeakerSquareBtn(
                            text = if (saving) "正在保存…" else if (preparing) "等待缓存就绪…" else "保存闹钟",
                            primary = true,
                            small = true,
                            enabled = !saving && !preparing && prepError == null,
                            onClick = {
                                if (saving) return@SpeakerSquareBtn
                                val cleanName = name.trim()
                                if (cleanName.isEmpty()) {
                                    formError = "请填写闹钟名称"
                                    return@SpeakerSquareBtn
                                }
                                if (repeatKind == "weekdays" && weekdaysMask <= 0) {
                                    formError = "请至少选择一个响铃星期"
                                    return@SpeakerSquareBtn
                                }
                                val invalid = alarmSourceProblem(sourceKind, sourceRef)
                                if (invalid != null || preparing || prepError != null) {
                                    formError = invalid ?: "当前所选音源未能准备成功，请重试或换一首歌"
                                    return@SpeakerSquareBtn
                                }
                                val targetSpk = speakers.firstOrNull { it.id == deviceId } ?: speakers.firstOrNull()
                                if (targetSpk == null) {
                                    formError = "请选择目标音箱"
                                    return@SpeakerSquareBtn
                                }
                                val maxEnd = if (endMode == "repeat_count") 20 else 60
                                val parsedEnd = (endValueText.toIntOrNull() ?: 1).coerceIn(1, maxEnd)
                                val parsedVol = (volumeText.toIntOrNull() ?: 0).coerceIn(0, 100)
                                val normalizedRef = if (sourceRef.trim().startsWith("{")) sourceRef else "{}"
                                formError = null
                                onSave(
                                    initial.copy(
                                        name = cleanName.take(32),
                                        deviceId = targetSpk.id,
                                        deviceName = targetSpk.name,
                                        hour = hour,
                                        minute = minute,
                                        repeatKind = repeatKind,
                                        weekdaysMask = weekdaysMask,
                                        sourceKind = sourceKind,
                                        sourceRef = normalizedRef,
                                        sourceLabel = sourceLabel.ifBlank { "我的收藏" },
                                        shuffle = shuffle,
                                        endMode = endMode,
                                        endValue = parsedEnd,
                                        volume = parsedVol,
                                        restoreVolume = restoreVolume,
                                        conflictMode = if (skipIfPlaying) "skip" else "interrupt",
                                        fallbackTone = fallbackTone,
                                    )
                                )
                            },
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun AlarmSwitchCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.ink.copy(alpha = if (palette.isDark) 0.06f else 0.045f))
            .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp, vertical = DesignTokens.Layout.trackCoverRadiusDp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = palette.inkBright, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.Medium)
            Text(subtitle, color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
        }
        Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
        TfSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

/**
 * 1:1 复刻 `web/src/components/Speaker.tsx:200-218` 的音箱设置抽屉。
 */
/** 已不在账号中、或账号里一台都没有时的音箱：设置留着，或确认一次后删除（对齐 Speaker.tsx 的 DeleteSpeaker）。 */
@Composable
private fun DeleteSpeakerPart(speakerId: String, inAccount: Boolean, busy: Boolean, onDelete: () -> Unit) {
    val palette = LocalPalette.current
    var confirming by remember(speakerId) { mutableStateOf(false) }
    Text(
        text = if (confirming) {
            "它的设置、闹钟和立体声组合会一起删除，点歌记录保留。以后再回到账号里，按新音箱处理。"
        } else if (inAccount) {
            "小米说这个账号里没有音箱。已经解绑的可以删除；登录错了账号就先换回来，设置都还在。"
        } else {
            "设置会保留，回到账号里就恢复。重新绑定后多出一台新的，这台就可以删除。"
        },
        color = palette.ink2,
        fontSize = DesignTokens.TypeSize.caption,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
        SpeakerSquareBtn(
            text = if (busy) "正在删除…" else if (confirming) "确认删除" else "删除这台音箱",
            primary = false,
            small = true,
            danger = true,
            enabled = !busy,
            onClick = { if (confirming) onDelete() else confirming = true },
        )
        if (confirming) {
            SpeakerSquareBtn(text = "取消", primary = false, small = true, quiet = true, enabled = !busy, onClick = { confirming = false })
        }
    }
}

@Composable
private fun SpeakerSettingsDialog(
    speaker: SpeakerDeviceState,
    busy: Boolean = false,
    errorText: String? = null,
    onDismiss: () -> Unit,
    onPatchField: (field: String, value: Any, optimistic: SpeakerDeviceState, onDone: (Boolean, String) -> Unit) -> Unit,
    onOpenAI: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalPalette.current
    // 不跟着已保存的编号重建：没存上时编号会退回，填的内容要留着
    var coverDraft by remember(speaker.id) { mutableStateOf(speaker.coverAudioId) }
    var coverMsg by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val modeLabelMap = mapOf("off" to "不接入", "observe" to "观察", "takeover" to "接管")
    val modeHintMap = mapOf(
        "off" to "不读对话记录，也不插手这台音箱。",
        "observe" to "只记下听到的点歌，不替小爱放歌。",
        "takeover" to "听到点歌后压住小爱，改从你的曲库和音源放歌。",
    )
    val hushOptions = buildList {
        add("normal" to "普通")
        if (speaker.canHush) add("strong" to "加强")
        add("wait" to "等小爱说完")
    }
    val hushSays = mapOf(
        "normal" to "音量调到零并打断，出歌最快",
        "strong" to "再加一道米家静音和暂停，适合压不住的型号",
        "wait" to "一直静音，估计小爱说完了再放歌，出歌慢一些",
    )
    val inputShape = RoundedCornerShape(DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val watchLine = speakerWatchLine(speaker)
        GlassBottomSheet(
            visible = true,
            title = speaker.name,
            subtitle = speaker.modelSubtitle + if (watchLine.isNotBlank()) " · $watchLine" else "",
            subtitleColor = if (watchLine.isNotBlank() && speaker.watchState == "error") palette.bad else null,
            onDismiss = onDismiss,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
            ) {
                if (!errorText.isNullOrBlank()) {
                    Text(errorText, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
                }
                if (speaker.deletable) DeleteSpeakerPart(speaker.id, speaker.inAccount, busy, onDelete)
                if (!speaker.inAccount) return@Column
                if (speaker.notes.isNotBlank()) {
                    Text(speaker.notes, color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                }

                // 模式切换（对齐 Speaker.tsx: 不接入 / 观察 / 接管）
                Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                    val locked = !speaker.takeoverAllowed && speaker.mode != "takeover"
                    val modeOptions = listOf("不接入", "观察", if (locked) "接管（未放行）" else "接管")
                    SegmentedRow(
                        options = modeOptions,
                        enabled = !busy, disabledOption = modeOptions.last().takeIf { locked },
                        selected = modeLabelMap[speaker.mode] ?: "不接入",
                        onSelect = { picked ->
                            if (busy) return@SegmentedRow
                            val key = modeLabelMap.entries.firstOrNull { it.value == picked }?.key ?: "off"
                            onPatchField("mode", key, speaker.copy(mode = key)) { _, _ -> }
                        },
                    )
                    if (speaker.takeoverAllowed) Text(modeHintMap[speaker.mode].orEmpty(), color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    else {
                        Text(if (locked) "还不能打开语音接管" else "语音接管还没有生效", color = palette.bad)
                        Text(if (locked) "这台音箱还没有在部署配置中放行，接管按钮暂时不能使用。" else "模式已经记住了，但当前配置没有放行。语音点歌会被记录，小爱不会被打断。", color = palette.ink2)
                        Text("1. 在 config.yaml 的 takeover_speakers 中加入 ${speaker.name}。\n2. 保存配置并重启 TrackFerry。\n3. 回来确认音箱显示“接管”，再说“随机播放”验证。", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                        Text("下面的接管测试只检查音箱能否播放测试音频，不检查语音放行。", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                    }
                }
                if (speaker.mode != "off" && speaker.bothRoutes) {
                    val routes = listOf("", "home", "away")
                    Text("取歌线路", color = palette.ink)
                    SettingPickIndexButton(listOf("自动（${if (speaker.learned == "away") "在外" else "在家"}）", "在家", "在外"),
                        routes.indexOf(speaker.routePin).coerceAtLeast(0), { i ->
                            onPatchField("route_pin", routes[i], speaker.copy(routePin = routes[i])) { _, _ -> }
                        }, enabled = !busy)
                    Text(when (speaker.routePin) {
                        "away" -> "固定走在外地址，无损歌默认先转成 320k MP3"
                        "home" -> "固定走在家地址"
                        else -> "默认自动：没取到歌时约 3 秒自动换另一条线路，连续两次后记住"
                    }, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                }

                // 压住小爱的回答
                if (speaker.mode == "takeover" && speaker.takeoverAllowed) {
                    Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp)) {
                        Text("压住小爱的回答", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                        SettingPickButton(
                            selected = hushOptions.firstOrNull { it.first == speaker.hush }?.second ?: "普通",
                            options = hushOptions.map { it.second },
                            onSelect = { picked ->
                                if (busy) return@SettingPickButton
                                val key = hushOptions.firstOrNull { it.second == picked }?.first ?: "normal"
                                onPatchField("hush", key, speaker.copy(hush = key)) { _, _ -> }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(hushSays[speaker.hush].orEmpty(), color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                    }
                }

                // 无损转 MP3
                if (speaker.mode != "off" && (speaker.canMp3 || speaker.serverMp3 || speaker.mp3 || speaker.notes.contains("无损"))) {
                    AlarmSwitchCard(
                        title = "无损转 MP3",
                        subtitle = if (speaker.mp3) {
                            "无损歌先转成 320k MP3 再放（曲库服务器的歌由服务器自己转），转不成就放原文件"
                        } else {
                            "音箱放无损不出声时打开"
                        },
                        checked = speaker.mp3,
                        onCheckedChange = { next ->
                            if (!busy) onPatchField("mp3", next, speaker.copy(mp3 = next)) { _, _ -> }
                        },
                    )
                }

                // 带屏默认封面（可选）（Speaker.tsx:104-145）
                if (speaker.mode != "off" && speaker.usesMusicApi) {
                    Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp)) {
                        Text("带屏默认封面（可选）", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = DesignTokens.Layout.sheetHandleWidthDp)
                                    .clip(inputShape)
                                    .background(palette.ink.copy(alpha = if (palette.isDark) 0.08f else 0.055f))
                                    .border(DesignTokens.Glass.borderWidth, palette.line, inputShape)
                                    .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (coverDraft.isEmpty()) {
                                    Text("留空使用默认编号", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                                }
                                BasicTextField(
                                    value = coverDraft,
                                    onValueChange = { coverDraft = it.filter(Char::isDigit).take(32) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    textStyle = TextStyle(color = palette.inkBright, fontSize = DesignTokens.TypeSize.body),
                                    cursorBrush = SolidColor(palette.stone),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            SpeakerSquareBtn(
                                text = "保存",
                                primary = false,
                                small = true,
                                enabled = !busy && coverDraft != speaker.coverAudioId,
                                onClick = {
                                    val next = coverDraft
                                    coverMsg = null
                                    onPatchField("cover_audio_id", next, speaker.copy(coverAudioId = next)) { ok, err ->
                                        coverMsg = if (ok) {
                                            true to (if (next.isNotBlank()) "已保存，下一首生效" else "已恢复默认封面")
                                        } else {
                                            false to (err.ifBlank { "保存封面失败" })
                                        }
                                    }
                                },
                            )
                            if (speaker.coverAudioId.isNotBlank()) {
                                SpeakerSquareBtn(
                                    text = "恢复默认",
                                    primary = false,
                                    small = true,
                                    quiet = true,
                                    enabled = !busy,
                                    onClick = {
                                        val typed = coverDraft
                                        coverDraft = ""
                                        coverMsg = null
                                        onPatchField("cover_audio_id", "", speaker.copy(coverAudioId = "")) { ok, err ->
                                            if (!ok) coverDraft = typed
                                            coverMsg = if (ok) true to "已恢复默认封面" else false to err.ifBlank { "恢复默认封面失败" }
                                        }
                                    },
                                )
                            }
                        }
                        Text(
                            text = "填一个不常用的纯数字小米曲库 audio_id 可更换带屏默认背景，不影响接管判定。",
                            color = palette.ink3,
                            fontSize = DesignTokens.TypeSize.micro,
                        )
                        coverMsg?.let { (ok, msg) ->
                            Text(msg, color = if (ok) palette.ok else palette.bad, fontSize = DesignTokens.TypeSize.micro)
                        }
                    }
                }

                SpeakerSquareBtn(text = "配置这台音箱的 AI 问答", primary = false, small = true, onClick = onOpenAI)
                if (speaker.mode != "off" && speaker.watchState != "unsupported") SpeakerTestPanel(speaker)
            }
        }
    }
}
