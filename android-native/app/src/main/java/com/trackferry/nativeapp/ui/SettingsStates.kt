package com.trackferry.nativeapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.trackferry.nativeapp.core.agoText
import com.trackferry.nativeapp.core.grouped
import com.trackferry.nativeapp.core.sourceTracks
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToLong

/** 设置里一张卡（或一个页签）右边的状态字和小灯。规则和用词同网页各卡片的 `state` / `light`。 */
internal data class SettingReport(val state: String? = null, val light: SettingLight? = null)

/** 几盏灯里最差的一盏；关着的不算。 */
internal fun worstLight(lights: List<SettingLight?>): SettingLight? =
    listOf(SettingLight.Bad, SettingLight.Warn, SettingLight.Ok).firstOrNull { it in lights }

/** 合并卡的状态：按页签顺序取头两个，一个都没有时写“N 项”。同网页 `SettingDeck`。 */
internal fun deckReport(tabs: List<SettingReport>): SettingReport = SettingReport(
    tabs.mapNotNull { it.state?.ifBlank { null } }.take(2).ifEmpty { listOf("${tabs.size} 项") }.joinToString(" · "),
    worstLight(tabs.map { it.light }),
)

/** 曲库来源：灯没灭的都算开着，两个以内写名字。 */
internal fun librarySourcesReport(sources: List<Pair<String, SettingLight?>>): SettingReport {
    val names = sources.filter { it.second != null && it.second != SettingLight.Off }.map { it.first }
    return SettingReport(
        when {
            names.isEmpty() -> "未启用"
            names.size <= 2 -> names.joinToString(" · ")
            else -> "${names.first()} 等 ${names.size} 个"
        },
        worstLight(sources.map { it.second }) ?: SettingLight.Off,
    )
}

/** `/api/library` 里几张卡共用的几项。 */
internal class LibraryFacts(val root: JSONObject) {
    private val lib = root.optJSONObject("library")
    private val last = lib?.optJSONObject("last")
    private val many = (root.optJSONObject("use")?.optJSONArray("order")?.length() ?: 0) > 1
    val running = lib?.optBoolean("running") == true
    val tracks = lib?.optInt("tracks", 0) ?: 0
    val packaged = root.optBoolean("packaged")
    val folder: JSONObject? = root.optJSONObject("folder")

    /** 这个来源自己读进来的歌；只开着一个来源时就是整个曲库。 */
    fun own(kind: String): Int = when {
        !many || last?.optString("source") == kind -> tracks
        else -> sourceTracks(last, kind) ?: 0
    }

    /** 几处都有、合成一份的歌有多少。 */
    fun merged(order: List<String>): Int =
        if (order.size < 2 || running) 0 else (order.sumOf(::own) - tracks).coerceAtLeast(0)

    /** 音乐文件夹里有几处读得不全。 */
    val folderTrouble: Boolean get() {
        val report = last?.takeIf { it.optString("source") in listOf("many", "files", "") }
        val roots = report?.optJSONArray("roots") ?: return false
        return roots.rows().any { it.optInt("unreadable") > 0 || it.optInt("damaged") > 0 || it.optString("error").isNotBlank() }
    }
}

private fun JSONArray.rows(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

/** `/api/library/servers` 里一台曲库服务器。 */
internal data class LibraryServerView(val serverName: String, val byKey: Boolean, val error: String)

internal fun libraryServerViews(root: JSONObject): Map<String, LibraryServerView> =
    root.optJSONArray("libraries")?.rows().orEmpty().associate {
        it.optString("kind") to LibraryServerView(it.optString("server_name"), it.optBoolean("key"), it.optString("error"))
    }

/** 飞牛音乐和另外几种曲库服务器。[songs] 为空表示还没读到。 */
internal fun libraryServerReport(
    connecting: Boolean,
    linked: Boolean,
    expired: Boolean,
    serving: Boolean,
    error: String,
    running: Boolean,
    songs: Int?,
) = SettingReport(
    when {
        connecting && !linked -> "连上后打开"
        !linked -> "未连接"
        expired -> "登录已失效"
        !serving -> "已关，账号还连着"
        error.isNotBlank() -> "连不上"
        running -> "正在同步"
        else -> songs?.let { "${grouped(it)} 首" }
    },
    when {
        expired -> SettingLight.Bad
        linked && error.isNotBlank() -> SettingLight.Warn
        serving -> SettingLight.Ok
        else -> SettingLight.Off
    },
)

/** 音乐文件夹：状态、灯和标题下那句话。 */
internal fun musicFolderReport(why: String, serving: Boolean, songs: Int?, facts: LibraryFacts?): Pair<SettingReport, String> {
    val packaged = facts?.packaged == true
    val folder = facts?.folder
    val unconfigured = why == "unconfigured" || why == "packaged"
    val notDocker = why == "not_docker" && !packaged
    // 读到了曲库却没有文件夹这一项，就是没挂上
    val missing = why == "missing" || (facts != null && folder == null) || folder?.optString("error") == "missing"
    val unreadable = folder?.optBoolean("readable", true) == false
    val empty = folder != null && !unreadable && folder.optInt("top_level_entries", -1) == 0
    val state = when {
        unconfigured -> "待设置路径"
        notDocker -> "仅限 Docker / 飞牛"
        missing -> if (packaged) "目录不存在" else "没有挂载"
        !serving -> "已关"
        unreadable -> "未授权读取"
        empty -> "目录是空的"
        facts?.running == true -> "正在扫描"
        else -> songs?.let { "${grouped(it)} 首" }
    }
    val light = when {
        !serving -> SettingLight.Off
        unconfigured || missing || empty -> SettingLight.Warn
        unreadable -> SettingLight.Bad
        facts?.folderTrouble == true -> SettingLight.Warn
        folder != null && !packaged && !folder.optBoolean("read_only", true) -> SettingLight.Warn
        else -> SettingLight.Ok
    }
    val says = when {
        unconfigured -> "先在飞牛「应用设置 → 授权目录」授予只读权限，再在下方添加文件夹"
        notDocker -> "音乐文件夹支持 Docker 挂载或飞牛商店版配置路径后打开"
        missing -> if (packaged) "填写的音乐目录当前不存在，请核对路径，或在下方添加别的文件夹" else "在 compose.yaml 里挂上音乐文件夹后即可打开"
        !serving -> "打开后扫描音乐文件夹，读取标签、曲目序、封面与歌词，支持文件夹视图浏览"
        unreadable -> if (packaged) "目录存在但没有读取权限，请到飞牛「应用设置 → 授权目录」添加该目录" else "目录在，但程序没有读取权限"
        empty -> "目录已连通，放进音频文件就会自动扫到"
        else -> ""
    }
    return SettingReport(state, light) to says
}

/** 上次读音箱列表的结果，一句话。同网页 `explainSync`。 */
internal fun syncTitle(sync: JSONObject): String = when (sync.optString("outcome")) {
    "ok" -> "找到 ${sync.optInt("count")} 台音箱"
    "empty" -> "这个小米账号下没有小爱音箱"
    "relink_required" -> "小米登录已失效"
    else -> when (sync.optString("error_kind")) {
        "network" -> "连不上小米服务器，请检查 NAS 的外网连接"
        "upstream" -> "小米服务器拒绝了获取音箱的请求"
        "protocol" -> "小米返回了看不懂的内容，接口可能变了"
        else -> "获取音箱列表失败"
    }
}

/** 服务端给的时间写成“3 分钟前”；没有或认不出时是空的，同网页 `timeAgo`，不把原文摆给用户看。 */
internal fun agoOf(iso: String): String =
    runCatching { agoText(java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli()) }.getOrDefault("")

internal fun xiaomiReport(known: Boolean, linked: Boolean, relink: Boolean) = if (!known) SettingReport() else SettingReport(
    if (!linked) "未关联" else if (relink) "登录已失效" else "已关联",
    if (!linked) SettingLight.Warn else if (relink) SettingLight.Bad else SettingLight.Ok,
)

internal fun streamAddressReport(url: String, relay: Boolean, from: String) = SettingReport(
    if (url.isBlank()) "还没设置" else if (relay) "需修改" else if (from == "config") "安装时填的" else "已设置",
    if (url.isBlank() || relay) SettingLight.Warn else SettingLight.Ok,
)

/** 在线音源、Subsonic：[on] 台开着，[down] 表示有开着的正连不上。 */
internal fun sourcesReport(total: Int, on: Int, down: Boolean, label: (Int) -> String) = SettingReport(
    if (total == 0) null else if (on > 0) label(on) else "都关着",
    if (total == 0) SettingLight.Off else if (down) SettingLight.Warn else if (on > 0) SettingLight.Ok else SettingLight.Off,
)

/** 开着、但歇着没在问（刚连不上过）。 */
internal fun sourceDown(health: JSONObject, now: Long = System.currentTimeMillis()): Boolean =
    health.optBoolean("enabled", true) && health.optLong("open_until_ms") > now

/** 转存。[status] 是 `/api/acquire` 的 `status`。 */
internal fun acquireReport(status: JSONObject, active: Int): SettingReport {
    val mounted = status.optBoolean("mounted")
    val writable = status.optBoolean("writable")
    if (status.optBoolean("ready")) return SettingReport(if (active > 0) "$active 首处理中" else "可用", SettingLight.Ok)
    return SettingReport(
        when {
            status.optString("place").isBlank() -> "没选位置"
            !mounted -> "没挂载"
            !writable -> "写不进去"
            else -> "没有可用服务器"
        },
        if (!mounted) SettingLight.Off else if (!writable) SettingLight.Bad else SettingLight.Warn,
    )
}

internal fun homeReport(enabled: Boolean, hasToken: Boolean, connected: Int) = SettingReport(
    if (!enabled) "已关闭" else if (!hasToken) "还没有令牌" else if (connected > 0) "已连接 $connected 个" else "等待连接",
    if (!enabled) SettingLight.Off else if (hasToken) SettingLight.Ok else SettingLight.Warn,
)

internal fun pushReport(enabled: Boolean, hasToken: Boolean) = SettingReport(
    if (!enabled) "已关闭" else if (hasToken) "已启用" else "还没有令牌",
    if (!enabled) SettingLight.Off else if (hasToken) SettingLight.Ok else SettingLight.Warn,
)

/** 事件推送：[total] 个目标、[active] 个开着，其中 [failing] 个最近一次没送到。 */
internal fun hooksReport(total: Int, active: Int, failing: Int) = SettingReport(
    if (total == 0) "未设置" else if (failing > 0) "$failing 个目标发送失败" else "$active 个目标已启用",
    if (failing > 0) SettingLight.Warn else if (active > 0) SettingLight.Ok else SettingLight.Off,
)

/** `/api/hooks` 里最近一次没送到的目标：看 `last`，没有就看最近一次测试。 */
internal fun failingHooks(root: JSONObject): Set<String> {
    val last = root.optJSONObject("last")
    val tests = root.optJSONArray("results")?.rows().orEmpty().filter { it.optString("event") == "test" || it.optBoolean("sample") }
    return root.optJSONArray("hooks")?.rows().orEmpty().map { it.optString("id") }.filter { id ->
        val result = last?.optJSONObject(id) ?: tests.firstOrNull { it.optString("hook") == id }
        result != null && result.has("ok") && !result.optBoolean("ok")
    }.toSet()
}

/** 占用大小，写法同网页 `Storage.tsx` 的 `size`。 */
internal fun sizeText(bytes: Long): String {
    val mb = bytes / 1048576.0
    if (mb < 1) return if (bytes > 0) "不到 1 MB" else "0 MB"
    if (mb < 1024) return "${mb.roundToLong()} MB"
    return String.format(Locale.US, "%.1f", mb / 1024).removeSuffix(".0") + " GB"
}

/** 缓存与空间：状态和说明。[limitMb] 不大于 0 就是不限；[fallback] 表示选的目录写不进去，歌暂时存在 [songsPlace]。 */
internal fun storageReport(usedBytes: Long, limitMb: Int, fallback: Boolean, songsPlace: String): Pair<SettingReport, String> {
    val limit = limitMb.coerceAtLeast(0) * 1048576L
    val state = if (limit > 0) "${(usedBytes * 100.0 / limit).roundToLong().coerceAtMost(100)}%" else sizeText(usedBytes)
    val says = when {
        !fallback -> "缓存用了 ${sizeText(usedBytes)}，${if (limit > 0) "上限 ${sizeText(limit)}" else "不限大小"}"
        songsPlace == "cache" -> "数据目录写不进去，听过的歌暂时存在缓存目录"
        else -> "缓存目录写不进去，听过的歌暂时存在数据目录"
    }
    return SettingReport(state, if (fallback) SettingLight.Warn else SettingLight.Ok) to says
}

/** 连上服务端时“连接”一项的状态和说明，同网页 `ConnectionCard.tsx`。[route] 是“在家”或“在外”。 */
internal fun connectionReport(homeUrl: String, awayUrl: String, route: String): Pair<String, String> {
    fun bare(url: String) = url.removePrefix("https://").removePrefix("http://").trimEnd('/')
    val hasBoth = homeUrl.isNotBlank() && awayUrl.isNotBlank() && homeUrl != awayUrl
    val one = homeUrl.ifBlank { awayUrl }
    return when {
        hasBoth -> "现在走：$route" to "在家 ${bare(homeUrl)} · 在外 ${bare(awayUrl)}"
        one.isNotBlank() -> bare(one) to "这台设备现在走：$route"
        else -> "还没设置" to "填上地址后，音箱、手机和电脑就能连接这台 TrackFerry"
    }
}

/** 一项设置连续改动时，只有最后一次写还能改界面；旧请求晚到的失败不能盖掉新值。 */
internal class LatestWriteGate {
    private var latest = 0L
    fun begin(): Long = ++latest
    fun latest(): Long = latest
    fun isCurrent(token: Long): Boolean = token == latest
}

/**
 * 整份提交的一组设置。没读到服务器的真实值之前不接受改动，免得把默认值整份交上去。
 * 一次只发一份，等待时只留最新的一份。每次成功都记下已确认值，
 * 只有最后发出的那份失败才让界面退回去。
 */
internal class SettingWrites<T : Any> {
    /** 连续改动全部发完后的结果。失败时界面退回 [confirmed]。 */
    class Settled<T>(val error: Throwable?, val confirmed: T)

    /** 服务器上的样子；空就是还没读到。 */
    var confirmed: T? by mutableStateOf(null)
        private set
    /** 一次都没读到时的原因。 */
    var readError: String? by mutableStateOf(null)
        private set
    private var pending: T? = null
    private var sending = false
    private var version = 0L

    fun confirm(value: T) {
        confirmed = value
        readError = null
    }

    /** 读一次。期间有过写入，或开始时正在写，读到的可能是旧值，就不套用。 */
    suspend fun <R> load(fetch: suspend () -> Result<R>, apply: (R) -> T) {
        readError = null
        val seen = version
        val quiet = !sending && pending == null
        fetch().onSuccess { if (quiet && seen == version) confirm(apply(it)) }
            .onFailure { if (confirmed == null) readError = it.message?.ifBlank { null } ?: "读取设置失败" }
    }

    /** 点下去就登记，这之前开始的读取从此作废。还没读到时返回 false，不能改。 */
    fun offer(value: T): Boolean {
        if (confirmed == null) return false
        version++
        pending = value
        return true
    }

    /** 逐份发出去。已经有一轮在发时返回空，由那一轮带上最新值。 */
    suspend fun drain(send: suspend (T) -> Result<*>): Settled<T>? {
        if (sending || pending == null) return null
        sending = true
        var error: Throwable? = null
        try {
            while (true) {
                val next = pending ?: break
                pending = null
                error = send(next).onSuccess { confirmed = next }.exceptionOrNull()
            }
        } finally {
            sending = false
            pending = null
        }
        return confirmed?.let { Settled(error, it) }
    }
}

internal data class CommentsPrefsValues(val on: Boolean, val covers: Boolean)

internal data class ListeningPrefsValues(
    val on: Boolean,
    val intervalLabel: String,
    val idleOn: Boolean,
    val quietMin: Int,
    val idleLabel: String,
    val together: Boolean,
    val sleepOn: Boolean,
    val sleepFrom: String,
    val sleepTo: String,
)

internal data class PlayingPrefsValues(
    val singleRandom: Boolean,
    val pool: String,
    val hoursLabel: String,
)

/** 设置里“去改 / 去看看 / 去添加”要跳到的分组、页签、展开项和列表项。 */
internal data class SettingOpenTarget(
    val group: String?,
    val deckTabKey: String? = null,
    val deckTab: String? = null,
    val expandIds: List<String>,
    val listItemKey: String,
)

internal fun settingsOpenTarget(id: String): SettingOpenTarget = when (id) {
    "quality" -> SettingOpenTarget("play", expandIds = listOf("quality"), listItemKey = "quality_card")
    "acquire" -> SettingOpenTarget("find", "find_extra", "acquire", listOf("deck_find_extra", "acquire"), "deck_find_extra")
    "storage" -> SettingOpenTarget(
        "device",
        deckTabKey = "ops_storage",
        deckTab = "storage",
        expandIds = listOf("deck_ops_storage", "storage"),
        listItemKey = "deck_ops_storage",
    )
    "servers" -> SettingOpenTarget(
        "find",
        deckTabKey = "find_sources",
        deckTab = "servers",
        expandIds = listOf("deck_find_sources", "servers"),
        listItemKey = "deck_find_sources",
    )
    "folders_view" -> SettingOpenTarget("library", expandIds = listOf("folders_view"), listItemKey = "library_folders")
    else -> SettingOpenTarget(null, expandIds = listOf(id), listItemKey = id)
}
