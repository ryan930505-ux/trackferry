package com.trackferry.nativeapp.ui

import com.trackferry.nativeapp.core.SourceCatalog
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.network.ClientApiService
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.exp
import kotlin.math.roundToInt

// 流转页的数据：把口令、接管记录和实时流转整理成同一种记录（对应网页 story.ts）。

internal data class FlowLayerProbe(
    val sourceKey: String,
    val name: String,
    val stateLabel: String,
    val ms: Int,
    val isHit: Boolean,
    /** 真的去问过，不是跳过或关掉的。 */
    val asked: Boolean = isHit || ms > 0,
    val trouble: Boolean = false,
    /** 命中的是哪首，外文歌带译名。 */
    val song: String = "",
    /** 服务端给的状态：hit、miss、asking…… */
    val state: String = if (isHit) "hit" else "",
    /** 只问了原唱是谁，没有取歌。 */
    val opinion: Boolean = false,
    /** 音乐服务器里有哪些平台的歌。 */
    val origins: List<String> = emptyList(),
    val candidates: List<FlowCandidate> = emptyList(),
) {
    val showsTime: Boolean get() = state != "skipped" && state != "disabled" && state.isNotEmpty()
}

/** 一个来源给出的一首歌。detail 是没用它的原因。 */
internal data class FlowCandidate(
    val song: String,
    val coverUrl: String?,
    val artwork: ArtworkPalette,
    val origin: String,
    val detail: String,
    val durationMs: Long,
)

internal data class FlowTakeoverStep(
    val atSec: String,
    val label: String,
    val ok: Boolean = true,
    val detail: String = "",
    val atMs: Int = ((atSec.removeSuffix("s").toFloatOrNull() ?: 0f) * 1000f).roundToInt(),
    /** 服务端的步骤名：play、confirmed…… */
    val key: String = "",
)

internal data class FlowRecord(
    val id: String,
    val said: String,
    val deviceId: String,
    val device: String,
    val timeLabel: String,
    val songTitle: String,
    val artist: String,
    val artwork: ArtworkPalette,
    val coverUrl: String? = null,
    /** library、subsonic-*、kuwo、kugou、migu、netease、xiaomi；link 是外部网址，online 是平台还不清楚的在线歌。 */
    val hitSourceKey: String,
    val hitSourceName: String,
    val hitOrigin: String = "",
    val kind: String = "command", // command | push | try | test
    val listName: String = "",
    val by: String = "",
    /** 音箱自己接着放的，没有人点。 */
    val auto: Boolean = false,
    /** 只用来断开连播，不显示。 */
    val cut: Boolean = false,
    val seenMs: Long = 0L,
    val startMs: Long = seenMs,
    val heardMs: Int,
    val lookupMs: Int,
    val takeoverMs: Int,
    val soundMs: Int,
    /** 从开始接管算起，什么时候把音频推给音箱。 */
    val playAtMs: Int = 0,
    val basis: String,
    val xiaoaiAnswer: String,
    val probes: List<FlowLayerProbe>,
    val steps: List<FlowTakeoverStep>,
    val isTry: Boolean = false,
    val open: Boolean = false,
    val failed: Boolean = false,
    val fetchedMs: Int? = null,
    val outcome: String = "",
    val decided: Boolean = true,
    /** 音箱现在的状态：playing、paused、talking、resuming，空的表示没在放。 */
    val phase: String = "",
    val elapsedMs: Long = 0L,
    val phaseAtMs: Long = 0L,
    val durationMs: Long = 0L,
    /** 有没有接管记录；没有的就没动过音箱。 */
    val hasRun: Boolean = takeoverMs > 0,
    /** 想好之后隔了多久才开始接管。 */
    val leadMs: Int = 0,
    /** 没出声的，最后一步之后留的一段。 */
    val tailMs: Int = 0,
    val note: String = "",
    /** 为什么交给小爱。 */
    val reason: String = "",
    /** 只观察，没有出声。 */
    val previewOnly: Boolean = false,
    /** 曲库里还有谁唱过。 */
    val others: List<String> = emptyList(),
    /** 决定的依据，一条一条：名字和内容。 */
    val basisItems: List<Pair<String, String>> = emptyList(),
    /** 开始接管多久后放上；没放上是空。 */
    val landedAfterMs: Int? = null,
    /** 从小爱听清到开始接管。 */
    val sinceHeardMs: Int = 0,
    val runDetail: String = "",
    /** 小爱自己也放了音频。 */
    val answeredAudio: Boolean = false,
    val trackId: Long = 0,
    val onlineKey: String = "",
    val album: String = "",
) {
    val totalMs: Int get() = (heardMs + lookupMs + takeoverMs + soundMs + tailMs).coerceAtLeast(1)
    val runAtMs: Int get() = heardMs + lookupMs + leadMs
    /** 有歌可说：没有交给小爱，也已经想好。 */
    val hasSong: Boolean get() = decided && !isNative
    val isNative: Boolean get() = hitSourceKey == "xiaomi"
    val isPush: Boolean get() = kind == "push"
    val landed: Boolean get() = !isNative && soundMs > 0
    val landedMs: Int get() = heardMs + lookupMs + takeoverMs
    /** 还没出声的实时记录，画面跟着时钟走。 */
    val pending: Boolean get() = open && !landed && !failed && outcome != "cancelled" && !isNative
}

/** 流转列表里的一格。chain 是收起来的一段连播的名字，inChain 是展开后的每一首，more 是末尾那句“只显示最近 500 条”。 */
internal data class FlowRow(val key: String, val record: FlowRecord, val chain: String? = null, val open: Boolean = false, val inChain: Boolean = false, val more: Boolean = false, val songs: List<FlowRecord> = listOf(record))

/** 点开一段连播时读这台音箱多少条。 */
internal const val FLOW_OLDER = 500

private class FlowGroup(var key: String, var list: String, val songs: MutableList<FlowRecord>)

/** 同一台音箱接连自动放的歌收成一组，中间有口令、手动点歌或换了来源就断开（对应网页 chain.ts）。records 从新到旧。 */
private fun flowGroups(records: List<FlowRecord>): List<FlowGroup> {
    val groups = mutableListOf<FlowGroup>()
    val chains = mutableMapOf<String, FlowGroup>()
    // 接管可能晚于下一首连播。已有口令时，只按听到口令的时间断开。
    val shown = records.filterNot { it.cut }.mapTo(mutableSetOf()) { it.id }
    for (r in records) {
        if (r.cut && r.id in shown) continue
        val chain = if (r.isTry) null else chains[r.deviceId]
        // 刚开始的歌还没有来源，跟着相邻的走
        if (r.auto && chain != null && (r.listName.isBlank() || chain.list.isBlank() || r.listName == chain.list)) {
            chain.songs += r
            if (chain.list.isBlank()) chain.list = r.listName
            continue
        }
        if (chain != null) {
            chain.key = "+${r.id}"
            chains.remove(r.deviceId)
        }
        if (r.cut) continue
        val group = FlowGroup(if (r.auto) "+${r.deviceId}" else r.id, r.listName, mutableListOf(r))
        if (r.auto) chains[r.deviceId] = group
        groups += group
    }
    return groups
}

/**
 * 流转列表，最多 24 格，展开的不算。opened 是展开的那段里的一首。
 * older 是点开后读到的这台音箱更早的记录，只补进展开的那段。
 */
internal fun flowRows(records: List<FlowRecord>, opened: String? = null, older: List<FlowRecord> = emptyList()): List<FlowRow> =
    flowGroups(records).take(24).flatMap { g ->
        val newest = g.songs.first()
        if (!newest.auto) return@flatMap listOf(FlowRow(g.key, newest))
        val open = g.songs.any { it.id == opened }
        val whole = if (!open) g else {
            val have = records.mapTo(mutableSetOf()) { it.id }
            flowGroups((records + older.filter { it.id !in have }).sortedByDescending { it.seenMs }).firstOrNull { w -> w.songs.any { it.id == opened } } ?: g
        }
        buildList {
            add(FlowRow(g.key, newest, "连播${whole.list}", open, songs = whole.songs))
            if (!open) return@buildList
            whole.songs.mapTo(this) { FlowRow(it.id, it, inChain = true) }
            // 读满了还没到这段的开头
            if (older.size >= FLOW_OLDER && whole.key == "+${newest.deviceId}") add(FlowRow("more", whole.songs.last(), more = true))
        }
    }

/** 选定了一台音箱时，只看它的和试一句。 */
internal fun flowShown(r: FlowRecord, ear: String) = ear.isEmpty() || r.isTry || r.deviceId == ear

/** 每段线亮了多少，0 到 1。 */
internal data class FlowLight(val hear: Float, val into: Float, val out: Float, val trunk: Float)

private fun part(t: Float, from: Float, to: Float) = ((t - from) / (to - from).coerceAtLeast(1f)).coerceIn(0f, 1f)
private fun smooth(x: Float) = x * x * (3f - 2f * x)

private class FlowTimes(r: FlowRecord) {
    val hearEnd = if (r.isPush) 200f else r.heardMs.toFloat()
    val intoFrom = if (r.isPush) 160f else hearEnd
    val leaves = maxOf((r.heardMs + r.lookupMs).toFloat(), intoFrom + 260f)
    val atGate = leaves + 380f
    val trunkFrom = maxOf((r.heardMs + r.lookupMs + r.playAtMs).toFloat(), atGate)
    val trunkTo = maxOf(r.landedMs.toFloat(), trunkFrom + 240f)
}

/** t 是从头算起的毫秒数。后一段总等前一段走完，音箱再快也不会跳着亮。 */
internal fun flowLight(r: FlowRecord, t: Float): FlowLight {
    val w = FlowTimes(r)
    val hear = if (w.hearEnd <= 0f) 1f else smooth(part(t, 0f, w.hearEnd))
    if (!r.decided) return FlowLight(hear, 0f, 0f, 0f)
    val out = smooth(part(t, w.leaves, w.atGate))
    val trunk = when {
        r.isNative -> 0f
        r.landed -> smooth(part(t, w.trunkFrom, w.trunkTo))
        r.pending && r.takeoverMs > 0 && t > w.trunkFrom -> minOf(0.86f, 1f - exp(-(t - w.trunkFrom) / 1500f))
        else -> 0f
    }
    // 只看不放的，线停在半路。
    val reach = if (r.isNative || r.landed || r.takeoverMs > 0) 1f else 0.5f
    return FlowLight(hear, smooth(part(t, w.intoFrom, w.leaves)), out * reach, trunk)
}

/** 根据启用的音源和本次流经的节点生成河道，对应网页 River.tsx 的 buildLanes。 */
internal fun buildFlowLanes(activeOnline: List<String>, record: FlowRecord?): List<Pair<String, String>> {
    val builtins = listOf("kuwo", "kugou", "migu", "netease")
    val hit = record?.hitSourceKey?.takeIf { it.isNotBlank() && it != "xiaomi" && it != "library" }
    val visited = record?.probes.orEmpty().filter { it.asked }.map { it.sourceKey }
    val servers = (activeOnline + visited + listOfNotNull(hit)).filter { SourceCatalog.isServer(it) }.distinct()
    val wanted = (activeOnline + visited + listOfNotNull(hit)).toSet()
    val kept = builtins.filter { it in wanted || (servers.isEmpty() && activeOnline.isEmpty()) }
        .ifEmpty { if (servers.isEmpty()) builtins else emptyList() }
    val other = listOfNotNull(hit).filter { it !in servers && it !in kept }
    return (listOf("library") + servers + kept + other + "xiaomi").map { it to SourceCatalog.stopLabel(it) }
}

internal val flowPhaseText = mapOf("playing" to "正在播放", "paused" to "停着", "talking" to "小爱在说话", "resuming" to "正在接着放")

/** 第 t 毫秒正在问谁：曲库先问，其余一起问。 */
private fun flowAsking(r: FlowRecord, t: Float): List<FlowLayerProbe> {
    val libraryMs = r.probes.firstOrNull { it.sourceKey == "library" }?.ms ?: 0
    return r.probes.filter { p ->
        val from = r.heardMs + if (p.sourceKey == "library") 0 else libraryMs
        p.asked && t >= from && (p.state == "asking" || t < from + p.ms.coerceAtLeast(1))
    }.sortedBy { if (it.sourceKey == "library") 0 else if (SourceCatalog.isServer(it.sourceKey)) 1 else 2 }
}

/** 一句话说清第 t 毫秒在做什么，先后和说法同网页 story.ts 的 phase。 */
internal fun flowPhase(r: FlowRecord, t: Float): String {
    if (t < r.heardMs) return "等小爱的对话记录"
    if (r.kind != "test" && !r.isPush && (!r.decided || t < r.heardMs + r.lookupMs)) {
        val asking = flowAsking(r, t)
        if (asking.any { it.opinion }) return "曲库里有同名歌，正在问原唱是谁"
        return if (asking.isEmpty()) "正在想" else "正在问${asking.joinToString("和") { it.name }}"
    }
    if (r.isNative) return r.reason.ifBlank { "交给小爱" }
    if (!r.hasRun) return r.note.ifBlank { if (r.previewOnly) "只观察，没有出声" else if (r.open) "准备音频" else "没有接管" }
    val landed = r.landed && t >= r.landedMs
    if (landed && r.open) flowPhaseText[r.phase]?.let { return it }
    val done = r.steps.filter { it.ok && r.heardMs + r.lookupMs + it.atMs <= t }.mapTo(mutableSetOf()) { it.key }
    val settled = !r.pending && t >= r.landedMs
    return when {
        "ended" in done -> "放完了"
        "stopped" in done -> "停下了"
        "cancelled" in done -> "被新口令取代"
        "released" in done -> "让给小爱"
        landed -> if (r.open) "已经放上" else "放过了"
        r.failed && settled -> "没有接管成功"
        r.outcome == "cancelled" && settled -> "已取消"
        "fetched" in done -> if (r.open) "音箱在取歌" else "已取流，播放未确认"
        !r.open && r.outcome == "dispatched" && settled -> "已下发，播放未确认"
        "play" in done -> "已推给音箱，等它来取"
        "mute" in done -> "小爱已静音，正在停下"
        else -> "正在接管"
    }
}

/** 时间条上的一段：从第几毫秒到第几毫秒。 */
internal data class FlowPart(val label: String, val fromMs: Int, val toMs: Int)

/** 接管从开始动手算到确认在播，没放上的算到最后一步；出声是剩下的。同网页 FlowPage.tsx 的 Scrub。 */
internal fun flowParts(r: FlowRecord): List<FlowPart> = listOfNotNull(
    FlowPart("听到", 0, r.heardMs),
    if (r.decided) FlowPart("查找", r.heardMs, r.heardMs + r.lookupMs) else null,
    if (r.hasRun) FlowPart("接管", r.runAtMs, r.landedMs) else null,
    if (r.landed) FlowPart("出声", r.landedMs, r.totalMs) else null,
).filter { it.toMs > it.fromMs }

internal fun flowSecs(ms: Int): String = String.format(Locale.US, "%.1f", ms / 1000f)

/** 时间条上标出来的步骤，歌开始放之后的不算。 */
internal fun flowMarks(r: FlowRecord): List<Int> =
    r.steps.filter { it.key !in afterwards }.map { r.heardMs + r.lookupMs + it.atMs }.filter { it <= r.totalMs }

/** 歌曲之后才发生的事，不算接管。 */
private val afterwards = setOf("ended", "paused", "continued", "talked", "resume", "clip", "stopped")

private val stepNames = mapOf(
    "status" to "读取状态", "mute" to "静音", "stop1" to "停止小爱", "stop2" to "再停一次", "wait" to "等小爱说完",
    "play" to "推送音频", "fetched" to "音箱取流", "foreign" to "小爱抢回，再停", "replay" to "重新推送",
    "confirmed" to "确认在播", "restore" to "恢复音量", "cancelled" to "被新口令取代", "ended" to "放完", "paused" to "停了",
    "continued" to "又响了", "talked" to "有人和小爱说话", "resume" to "接着放", "stopped" to "停下了", "released" to "让给小爱",
    "seek" to "换到另一处", "clip" to "停下来播一段话",
)

internal fun flowProbes(layers: JSONArray?, cover: (String) -> String? = { null }): List<FlowLayerProbe> = layers.objects().map { l ->
    val name = l.text("name").ifBlank { "library" }
    val state = l.text("state")
    val ms = l.optInt("ms", 0)
    val server = SourceCatalog.isServer(name)
    val candidates = l.optJSONArray("candidates").objects().map { c ->
        FlowCandidate(
            song = flowSong(c),
            coverUrl = c.text("cover").takeIf { it.isNotBlank() }?.let(cover),
            artwork = ClientApiService.paletteForSeed(c.text("title") + c.text("artist")),
            origin = if (server) SourceCatalog.resolveOrigin(c.text("origin")).orEmpty() else "",
            detail = c.text("detail"),
            durationMs = c.optLong("duration_ms", 0L),
        )
    }
    FlowLayerProbe(
        sourceKey = name,
        name = SourceCatalog.stopLabel(name),
        stateLabel = l.text("detail").ifBlank {
            when (state) {
                "hit" -> "命中"
                "miss" -> "没有这首歌"
                "ambiguous" -> "有同名歌曲，分不清"
                "restricted" -> "只有会员或试听版本"
                "timeout" -> "超时没答上来"
                "error" -> "出错了"
                "disabled" -> "已关闭"
                "open" -> "连续失败，暂停使用"
                "asking" -> "正在问"
                else -> "没有查"
            }
        },
        ms = ms,
        isHit = state == "hit",
        asked = state !in setOf("skipped", "disabled", "open", "") || ms > 0,
        trouble = state in setOf("restricted", "timeout", "error"),
        song = if (state == "hit") flowCandidate(l.optJSONArray("candidates")) else "",
        state = state,
        opinion = l.optBoolean("opinion", false),
        origins = candidates.map { it.origin }.filter { it.isNotBlank() }.distinct(),
        candidates = candidates,
    )
}

private fun flowSong(c: JSONObject): String {
    val also = c.text("also")
    return listOf(c.text("title") + if (also.isBlank()) "" else "（$also）", c.text("artist")).filter { it.isNotBlank() }.joinToString(" · ")
}

/** 没有写不合适原因的第一首，就是这一家给出的歌。 */
private fun flowCandidate(list: JSONArray?): String {
    return list.objects().firstOrNull { it.text("detail").isBlank() }?.let(::flowSong).orEmpty()
}

internal fun flowBasis(route: JSONObject?): String = route?.optJSONArray("basis").objects().mapNotNull { f ->
    listOf(f.text("name"), f.text("text")).filter { it.isNotBlank() }.joinToString("：").ifBlank { null }
}.joinToString(" · ")

internal fun flowBasisItems(route: JSONObject?): List<Pair<String, String>> =
    route?.optJSONArray("basis").objects().map { it.text("name") to it.text("text") }

/** 决定停在哪里。没有来源时不猜成曲库。 */
internal fun flowLane(route: JSONObject?): String = when {
    route == null || route.text("decision") == "native" -> "xiaomi"
    route.text("source").isNotBlank() -> route.text("source")
    route.text("decision") == "online" -> "online"
    else -> "library"
}

/** 手动点播没有路由，来源写在接管记录的 song 里。 */
internal fun flowLaneOfSong(song: JSONObject): String = when {
    song.text("online").isNotBlank() -> SourceCatalog.onlineFrom(song.text("online"), song.text("source")).ifBlank { "online" }
    song.optLong("track_id", 0L) > 0L -> "library"
    else -> "link"
}

/** 走完之后再留一小段，看得清停在哪里。 */
private const val FLOW_TAIL_MS = 900

private fun flowRecord(
    id: String, kind: String, said: String, deviceId: String, device: String, startMs: Long, seenMs: Long,
    route: JSONObject?, run: JSONObject?, probes: List<FlowLayerProbe>, cover: (String) -> String?,
    clock: (Long) -> String, answer: String = "", fallbackBasis: String = "", by: String = "", auto: Boolean = false,
    open: Boolean = false, player: JSONObject? = null, nowMs: Long = 0L, note: String = "", answeredAudio: Boolean = false,
): FlowRecord {
    val song = run?.optJSONObject("song")
    val lane = if (route == null && song != null) flowLaneOfSong(song) else if (route == null && (kind == "push" || open)) "" else flowLane(route)
    val info = if (route != null && lane != "xiaomi") route else song
    val origin = info?.text("origin").orEmpty()
    val title = info?.text("title").orEmpty()
    val list = info?.text("list").orEmpty()
    val heard = (seenMs - startMs).coerceIn(0L, 60_000L).toInt()
    val lookup = route?.optInt("ms", 0) ?: 0
    // 接管记录按自己的开始时间计时，换算到这条流转的时间轴上。
    val runStarted = run?.optLong("started_ms", 0L) ?: 0L
    val lead = if (runStarted > 0L) (runStarted - startMs - heard - lookup).coerceIn(0L, 60_000L).toInt() else 0
    val steps = run?.optJSONArray("steps").objects()
    fun at(name: String) = steps.firstOrNull { it.optBoolean("ok", false) && it.text("step") == name }?.optInt("at_ms", 0)
    val landedAt = at("confirmed")
    val outcome = run?.text("outcome").orEmpty()
    val takeover = when {
        run == null || lane == "xiaomi" -> 0
        landedAt != null -> lead + landedAt
        open && outcome != "failed" && outcome != "cancelled" -> (nowMs - startMs - heard - lookup).coerceIn(1L, 600_000L).toInt()
        else -> lead + (steps.filter { it.text("step") !in afterwards }.maxOfOrNull { it.optInt("at_ms", 0) } ?: 0).coerceAtLeast(1)
    }
    val base = FlowRecord(
        id = id,
        said = said.ifBlank { title.ifBlank { if (kind == "push") "推送音频" else "语音点歌" } },
        deviceId = deviceId,
        device = device.ifBlank { "音箱" },
        timeLabel = clock(seenMs),
        songTitle = title,
        artist = info?.text("artist").orEmpty(),
        artwork = ClientApiService.paletteForSeed("$id-$title"),
        coverUrl = info?.text("cover")?.takeIf { it.isNotBlank() }?.let(cover),
        hitSourceKey = lane,
        hitSourceName = if (lane == "xiaomi") "小爱原声" else SourceCatalog.sourceDisplayName(lane, origin),
        hitOrigin = if (lane == "xiaomi") "" else SourceCatalog.resolveOrigin(origin).orEmpty(),
        kind = kind,
        listName = list,
        by = by,
        auto = auto,
        seenMs = seenMs,
        startMs = startMs,
        heardMs = heard,
        lookupMs = lookup,
        takeoverMs = takeover,
        soundMs = if (landedAt != null && lane != "xiaomi") FLOW_TAIL_MS else 0,
        playAtMs = lead + (at("play") ?: 0),
        basis = flowBasis(route).ifBlank { route?.text("reason").orEmpty() }.ifBlank { fallbackBasis },
        xiaoaiAnswer = answer,
        probes = probes,
        steps = steps.map {
            val ms = it.optInt("at_ms", 0)
            FlowTakeoverStep(
                atSec = String.format(Locale.US, "%.1fs", ms / 1000f),
                label = stepNames[it.text("step")] ?: it.text("step"),
                ok = it.optBoolean("ok", true),
                detail = it.text("detail"),
                atMs = lead + ms,
                key = it.text("step"),
            )
        },
        isTry = kind == "try",
        open = open,
        failed = outcome == "failed",
        outcome = outcome,
        fetchedMs = at("fetched")?.let { heard + lookup + lead + it },
        decided = lane.isNotEmpty(),
        phase = player?.text("phase").orEmpty(),
        elapsedMs = player?.optLong("elapsed", 0L) ?: 0L,
        phaseAtMs = player?.optLong("at_ms", 0L) ?: 0L,
        durationMs = info?.optLong("duration_ms", 0L) ?: 0L,
        hasRun = run != null,
        leadMs = lead,
        note = note,
        reason = route?.text("reason").orEmpty(),
        previewOnly = route?.optBoolean("preview", false) ?: false,
        others = route?.optJSONArray("others")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty(),
        basisItems = flowBasisItems(route),
        landedAfterMs = listOf("confirmed", "fetched").firstNotNullOfOrNull { name -> steps.firstOrNull { it.text("step") == name }?.optInt("at_ms", 0) },
        sinceHeardMs = run?.optLong("upstream_ms", 0L)?.takeIf { it > 0L }?.let { (runStarted - it).coerceIn(0L, 600_000L).toInt() } ?: 0,
        runDetail = run?.text("detail").orEmpty(),
        answeredAudio = answeredAudio,
        trackId = route?.optLong("track_id") ?: 0,
        onlineKey = route?.text("online").orEmpty().takeIf { !route?.text("source").isNullOrBlank() }.orEmpty(),
        album = route?.text("album").orEmpty(),
    )
    if (base.pending) return base
    // 留够时间让最后一段线走完。
    val times = FlowTimes(base)
    val end = if (base.landed) times.trunkTo + 300f else if (base.isNative) times.atGate + 300f else times.atGate
    val spare = maxOf(FLOW_TAIL_MS, (end - base.landedMs).roundToInt())
    if (!base.landed) return base.copy(tailMs = spare)
    // 刚放上之后的收尾步骤（恢复音量）也算进去，最多往后看 1.5 秒
    val last = steps.filter { it.text("step") !in afterwards }.map { it.optInt("at_ms", 0) }.filter { it <= landedAt!! + 1_500 }.max()
    return base.copy(soundMs = maxOf(spare, last - landedAt!! + FLOW_TAIL_MS))
}

internal fun flowOfPush(run: JSONObject, cover: (String) -> String?, clock: (Long) -> String): FlowRecord {
    val started = run.optLong("started_ms", 0L)
    return flowRecord(
        "r${run.optLong("id")}", "push", run.optJSONObject("song")?.text("title").orEmpty().ifBlank { run.text("source") },
        run.text("device_id"), run.text("device_name"), started, started, null, run, emptyList(), cover, clock, auto = run.optJSONObject("song")?.optBoolean("auto") == true,
        open = run.text("outcome") == "running" && run.optLong("finished_ms", 0L) == 0L, nowMs = started,
    )
}

/** 口令和试音的接管记录。口令本身可能已经排到读取范围之外，留着断开前后两段连播。 */
internal fun flowOfRun(run: JSONObject, cover: (String) -> String?, clock: (Long) -> String): FlowRecord {
    val r = flowOfPush(run, cover, clock)
    if (run.text("kind") == "push") return r
    val command = run.optLong("command_id", 0L)
    return r.copy(id = if (command > 0L) "c$command" else r.id, auto = false, cut = true)
}

internal fun flowOfCommand(c: JSONObject, run: JSONObject?, cover: (String) -> String?, clock: (Long) -> String): FlowRecord {
    val seen = c.optLong("seen_ms", 0L)
    val up = c.optLong("upstream_ms", 0L)
    val route = c.optJSONObject("route")
    return flowRecord(
        "c${c.optLong("id")}", "command", c.text("query").ifBlank { c.text("text") }, c.text("device_id"), c.text("device_name"),
        if (up in 1 until seen) up else seen, seen, route, run, flowProbes(route?.optJSONArray("layers"), cover), cover, clock,
        answer = c.text("answer"),
        answeredAudio = c.optJSONArray("answer_types")?.let { a -> (0 until a.length()).any { a.optString(it) == "AUDIO" } } == true,
        fallbackBasis = when (c.text("stage")) {
            "taken_over" -> "已接管播放"
            "observed" -> "仅观察记录"
            "native" -> "交回小爱原声"
            "skipped" -> "已跳过"
            else -> "已记录"
        },
    )
}

/** 实时流转。nowMs 用服务端的钟。 */
internal fun flowOfLive(f: JSONObject, nowMs: Long, cover: (String) -> String?, clock: (Long) -> String): FlowRecord {
    val seen = f.optLong("seen_ms", 0L)
    val up = f.optLong("upstream_ms", 0L)
    val route = f.optJSONObject("route")
    val run = f.optJSONObject("run")
    val kind = f.text("kind").ifBlank { "command" }
    val cmd = f.optLong("command_id", 0L)
    val live = f.optJSONObject("layers")
    val layers = route?.optJSONArray("layers")?.takeIf { it.length() > 0 } ?: JSONArray().apply {
        live?.keys()?.forEach { name -> live.optJSONObject(name)?.let { put(JSONObject(it.toString()).put("name", name)) } }
    }
    return flowRecord(
        when {
            cmd > 0L -> "c$cmd"
            kind == "push" && run != null -> "r${run.optLong("id")}"
            else -> "f${f.optLong("id")}"
        },
        kind, f.text("said"), f.text("device_id"), f.text("device"), if (up in 1 until seen) up else seen, seen,
        route, run, flowProbes(layers, cover), cover, clock, note = f.text("note"), by = f.text("by"), auto = f.optBoolean("auto", false), open = !f.optBoolean("done", false),
        player = f.optJSONObject("player"), nowMs = nowMs,
    )
}

/** JSON null 读成空，不读成字符串 "null"。 */
private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)
private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
