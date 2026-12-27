package com.trackferry.tv

import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/*
 * 「设置 → 车机模式」里存歌的那一组，和解除配对、换服务器时怎么处理车里的歌。
 * 只在车机模式里出现。特意存的歌只有在这里明确选了删才删。
 */

// ——— 话术 ———

internal val keepRates = listOf(
    Triple(320, "320k", "够好听，一首约 10 MB"),
    Triple(192, "192k", "省地方，一首约 6 MB"),
    Triple(0, "原音质", "和曲库里的文件一样，占得最多"),
)
internal fun rateName(kbps: Int) = keepRates.first { it.first == kbps }.second

private fun KeepUsage.label() = name.ifBlank { "另一台服务器" }

/** 已经存好的 [songs] 首要不要也换过去。[unknown] 是还不知道多大的首数，[pending] 是早先勾了还没存好的。 */
internal fun swapWords(songs: Int, bytes: Long, unknown: Int, pending: Int, size: (Long) -> String): String = listOfNotNull(
    "已经存好的 $songs 首要重新下载，" + when {
        unknown == 0 -> "大约 ${size(bytes)}。"
        bytes > 0 -> "大约 ${size(bytes)}，另有 $unknown 首下载时才知道多大。"
        else -> "多大要下载时才知道，一般比现在大不少。"
    },
    "换好之前，旧的照样能听。",
    "还没存好的 $pending 首照原来的音质存完。".takeIf { pending > 0 },
).joinToString("")

internal fun usageNote(usage: KeepUsage?, size: (Long) -> String): String = when {
    usage == null || usage.total == 0 -> "还没有"
    usage.stored < usage.total -> "存好 ${usage.stored} / ${usage.total} 首，占 ${size(usage.bytes)}"
    else -> "${usage.stored} 首，占 ${size(usage.bytes)}"
}

internal fun autoNote(songs: Int, bytes: Long, size: (Long) -> String): String = when {
    bytes <= 0 -> "还没有"
    songs == 0 -> "都没存完整，占 ${size(bytes)}"
    else -> "$songs 首，占 ${size(bytes)}"
}

/** 删之前说清会删掉哪些。[names] 是歌单、专辑这些的名字，[singles] 是单独存的几首。 */
internal fun goneWords(usage: KeepUsage, names: List<String>, singles: Int, here: Boolean, size: (Long) -> String): String {
    val lists = names.take(3).joinToString("") { "「$it」" } + if (names.size > 3) "等 ${names.size} 份" else ""
    val what = listOf(lists, if (singles > 0) "$singles 首单独存的歌" else "").filter { it.isNotEmpty() }.joinToString("，还有 ")
    return "会从车里删掉$what，一共 ${usage.total} 首，占 ${size(usage.bytes)}。删掉后没网就听不了，想听要连上网重新" +
        (if (here) "勾" else "配对那台服务器再勾") + "。曲库里的歌不动。"
}

/** 解除配对时问的那一句。 */
internal fun forgetWords(usage: KeepUsage, size: (Long) -> String): String =
    "车里有特意存的 ${usage.stored} 首歌，占 ${size(usage.bytes)}。留着存的歌，还是一起删掉？\n" +
        "留着：重新配对它就能接着听。换别的服务器也行，两边的歌单分开，想腾地方再到「设置 → 车机模式」里删。\n一起删掉：没网就听不了，要重新配对再存。"

/** 配对时说一句车里已有的歌会怎样。[same] 是正要配的这台，[others] 是别的服务器。没有就不说。 */
internal fun pairWords(same: KeepUsage?, others: List<KeepUsage>, size: (Long) -> String): String {
    if (same != null) return "车里存的 ${same.stored} 首还在，配好就能接着听。"
    val songs = others.sumOf { it.stored }
    if (songs == 0) return ""
    val whose = others.singleOrNull()?.let { "「${it.label()}」" } ?: "其他服务器"
    return "这台的歌单和${whose}的分开。${whose}的 $songs 首还留在车里，占 ${size(others.sumOf { it.bytes })}，想腾地方可以在「设置 → 车机模式」里删。"
}

/** 服务器那边撤销了配对。 */
internal fun partedWords(name: String, usage: KeepUsage?): String =
    "「$name」取消了和这台车机的配对。" + if (usage == null) "重新配对就能接着用。" else "特意存的 ${usage.stored} 首歌没有删，重新配对它就能接着听。"

// ——— 占了多少 ———

internal data class CarSpace(val mine: KeepUsage?, val others: List<KeepUsage>, val autoSongs: Int, val autoBytes: Long, val room: Long)

private suspend fun carSpace(context: Context, nas: NasConnection): CarSpace {
    val all = CarKeeper.usage(context)
    val me = CarLibrary.owner(nas.link)
    val songs = withContext(Dispatchers.Default) { CarStore.songs.value.count { !CarStore.kept(it.track) } }
    return CarSpace(all.firstOrNull { it.owner == me }, all.filter { it.owner != me && it.bytes > 0 }, songs,
        (CarStore.used.value - all.sumOf { it.bytes }).coerceAtLeast(0), CarKeeper.available(context))
}

/** 车里为各台服务器特意存着的歌。没开车机模式或读不出来是 null；[turn] 变了就重读，免得还列着刚删掉的。 */
@Composable
internal fun rememberKeptSongs(turn: Any?): List<KeepUsage>? {
    val context = LocalContext.current
    val car = LocalCarFrame.current != null
    val kept by produceState<List<KeepUsage>?>(null, car, turn) {
        value = if (!car) null else try { CarKeeper.usage(context).filter { it.stored > 0 } }
            catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    return kept
}
internal fun List<KeepUsage>?.of(server: Server?): KeepUsage? =
    if (server == null) null else this?.firstOrNull { it.owner == CarLibrary.owner(TvLink(server, "")) }

// ——— 设置里的一组 ———

private sealed interface SpaceAsk {
    /** 记下估算时的那批歌，确认后只换它们。 */
    data class Swap(val owner: String, val tracks: List<Long>, val kbps: Int, val words: String) : SpaceAsk
    /** [off] 是清空后不再自动存。 */
    data class Auto(val words: String, val off: Boolean = false) : SpaceAsk
    data class Kept(val usage: KeepUsage, val here: Boolean, val words: String) : SpaceAsk
}

/** 打开设置时直接落在哪一行：从「存歌上车」返回，或从「去设置里清理」过来。 */
internal enum class CarSpot { Keep, Space }

/** [spot] 是 [CarSpot.Space] 时滚到「占用和清理」并放上焦点，落好了回 [landed]。 */
@Composable
internal fun CarKeepSettings(nas: NasConnection, scroll: ScrollState, short: Boolean, spot: CarSpot?, landed: () -> Unit,
                             option: @Composable (label: String, desc: String, chosen: Boolean, onClick: () -> Unit) -> Unit) {
    val context = LocalContext.current
    val size = rememberSize()
    val scope = rememberCoroutineScope()
    val kbps by CarMode.keepKbps.collectAsState()
    val metered by CarMode.keepMetered.collectAsState()
    val keep by CarMode.keep.collectAsState()
    val busy by CarPicks.busy.collectAsState()
    val chore = CarPicks.CHORE in busy
    var ask by remember { mutableStateOf<SpaceAsk?>(null) }
    var broken by remember { mutableStateOf(false) }
    val space by produceState<CarSpace?>(null, nas, chore) {
        if (chore) return@produceState // 正在删，删完再数
        combine(CarStore.used, CarKeeper.summary.map { it.total to it.stored }) { used, songs -> used to songs }.distinctUntilChanged().unhurried().collect {
            try { value = carSpace(context, nas); broken = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { broken = true }
        }
    }
    val counting = remember { arrayOf<Job?>(null) }
    fun choose(want: Int) {
        if (want == CarMode.keepKbps.value) return
        CarMode.keepQuality(context, want)
        counting[0]?.cancel()
        counting[0] = scope.launch {
            val now = CarKeeper.state.value
            val owner = CarLibrary.owner(nas.link)
            if (now.owner != owner) return@launch // 刚换完服务器，快照还是上一台的
            val (old, pending) = withContext(Dispatchers.Default) {
                val (have, wait) = now.songs.values.partition { it.phase == KeepPhase.Stored || it.fallback }
                have.map { it.song }.filter { want !in CarStore.stored(it.id, owner) } to wait.count { it.phase == KeepPhase.Pending || it.phase == KeepPhase.Saving }
            }
            if (old.isEmpty()) return@launch
            val need = try { CarKeeper.estimate(context, old, want) } catch (e: CancellationException) { throw e } catch (_: Exception) { KeepEstimate(0, old.size) }
            ask = SpaceAsk.Swap(owner, old.map { it.id }, want, swapWords(old.size, need.bytes, need.unknownSongs, pending, size))
        }
    }

    Column {
        GroupTitle("存歌音质", "改了只管以后勾的歌", short)
        keepRates.forEach { (rate, label, note) -> option(label, note, rate == kbps) { choose(rate) } }
    }
    Column {
        GroupTitle("用热点或在外网络存歌", "会用掉流量", short)
        option("每次问", "先问你一声，答应了才存", !metered) { CarKeeper.allowMetered(context, false) }
        option("一直允许", "不再问，直接存", metered) { KeepAlerts.answer(); CarKeeper.allowMetered(context, true) }
    }
    Column {
        GroupTitle("自动存听过的歌", "和特意存的分开算", short)
        CarKeep.entries.forEach { k ->
            option(k.label, if (k == CarKeep.Off) "只留特意存的歌，已经自动存的会清掉" else k.note, k == keep) {
                // 关掉会清掉已经存的，触屏容易误点，有就先问
                val now = space
                if (k == CarKeep.Off && keep != CarKeep.Off && now?.autoBytes != 0L)
                    ask = SpaceAsk.Auto("${if (now == null) "" else autoNote(now.autoSongs, now.autoBytes, size) + "。"}关掉后会清空，没网就听不了这些，以后听到也不再存。特意存的不动。", off = true)
                else CarMode.choose(context, k)
            }
        }
        Text("放过的和接下来的几首会顺手存下，没网也能放。空间不够时先清它们，特意存的不动。在线歌不存。",
            Modifier.padding(start = 16.dp, top = 8.dp), color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
    }

    val top = remember { intArrayOf(0) }
    val row = remember { FocusRequester() }
    LaunchedEffect(spot, space != null || broken) {
        if (spot != CarSpot.Space || space == null && !broken) return@LaunchedEffect
        scroll.land(row) { top[0] }
        landed()
    }
    Column(Modifier.onPlaced { top[0] = it.positionInParent().y.roundToInt() }) {
        val now = space
        GroupTitle("占用和清理", when {
            broken -> "车机的存储打不开，重启车机再看"
            chore -> "正在处理…"
            now == null -> "正在读取…"
            else -> "车机还能放 ${size(now.room)}"
        }, short)
        SpaceRow("自动存的歌", now?.let { autoNote(it.autoSongs, it.autoBytes, size) }.orEmpty(), "清空".takeIf { now != null && now.autoBytes > 0 && !chore }, short, Modifier.focusRequester(row)) {
            ask = SpaceAsk.Auto("${autoNote(now!!.autoSongs, now.autoBytes, size)}。清空后没网就听不了这些，以后听到会再自动存。特意存的不动。")
        }
        fun remove(usage: KeepUsage, mine: Boolean) {
            scope.launch {
                val lists = try { withContext(Dispatchers.IO) { CarLibrary.lists(usage.owner) } } catch (e: CancellationException) { throw e } catch (_: Exception) { return@launch }
                val (alone, named) = lists.partition { it.key.type == "song" }
                ask = SpaceAsk.Kept(usage, mine, goneWords(usage, named.map { it.name }, alone.size, mine, size))
            }
        }
        val mine = now?.mine
        SpaceRow("特意存的歌", if (now == null) "" else usageNote(mine, size), "删掉".takeIf { mine != null && !chore }, short) { mine?.let { remove(it, true) } }
        if (!now?.others.isNullOrEmpty()) {
            GroupTitle("其他服务器留下的歌", "重新配对那台就能接着听", short)
            for (usage in now.others) SpaceRow(usage.label(), usageNote(usage, size), "删掉".takeIf { !chore }, short) { remove(usage, false) }
        }
    }

    val close = { ask = null }
    fun run(failed: String, act: suspend () -> String) {
        row.take() // 要删的那一行可能就没了
        close()
        CarPicks.chore(failed, act)
    }
    when (val it = ask) {
        null -> Unit
        is SpaceAsk.Swap -> AskSheet("存好的歌也换成 ${rateName(it.kbps)}？", it.words, "先不换", "都换掉", close) {
            close()
            CarPicks.chore("没换成，稍后再试") {
                CarKeeper.rekeep(it.owner, it.tracks, it.kbps)
                "换成 ${rateName(it.kbps)}：" + when {
                    CarMode.keepPaused.value -> "存歌暂停着，点「继续」才会开始"
                    CarNet.offline.value -> "连上后开始"
                    else -> "开始了，旧的照样能听"
                }
            }
        }
        is SpaceAsk.Auto -> if (it.off) AskSheet("关掉自动存歌？", it.words, "留着", "关掉并清空", close) { close(); CarMode.choose(context, CarKeep.Off) }
        else AskSheet("清空自动存的歌？", it.words, "留着", "清空", close) {
            run("没清掉，稍后再试") { CarKeeper.clearAutomatic(); "自动存的歌清空了" }
        }
        is SpaceAsk.Kept -> AskSheet(if (it.here) "删掉特意存的歌？" else "删掉「${it.usage.label()}」留下的歌？", it.words, "留着", "删掉", close) {
            run("没删掉，稍后再试") { CarKeeper.deleteKept(context, it.usage.owner); if (it.here) "特意存的歌删掉了" else "「${it.usage.label()}」留下的歌删掉了" }
        }
    }
}

internal suspend fun ScrollState.land(row: FocusRequester, top: () -> Int) {
    snapshotFlow { maxValue }.first { it != Int.MAX_VALUE } // 排好版才知道在哪
    withFrameNanos {}
    withFrameNanos {} // 左栏先拿一次焦点，等它拿完
    row.take()
    withFrameNanos {}
    scrollTo(top())
}

/** 「车机模式」页最上面、进「存歌上车」的那一行，小字是现在存得怎么样。进度每秒都变，单独一个函数，不连累整栏。 */
@Composable
internal fun KeepEntry(short: Boolean, modifier: Modifier, open: () -> Unit) {
    val (summary, notice) = rememberKeep()
    SpaceRow("存歌上车", keepLine(summary, notice), null, short, modifier, alert = notice.alert, go = true, onClick = open)
}

@Composable
private fun GroupTitle(title: String, note: String, short: Boolean) {
    Row(Modifier.padding(start = 16.dp, top = 6.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, color = Muted, fontSize = if (short) 13.sp else 15.sp, maxLines = 1)
        FitText(note, color = Muted.copy(alpha = .78f), fontSize = if (short) 12.sp else 13.sp)
    }
}

/** 一行占用。没东西可清时也能停焦点，按了没反应，免得删完焦点没处去。[go] 是点了去别的页，右边画箭头。 */
@Composable
private fun SpaceRow(title: String, note: String, action: String?, short: Boolean, modifier: Modifier = Modifier, alert: Boolean = false, go: Boolean = false, onClick: () -> Unit) {
    FerryTile(modifier.fillMaxWidth(), onClick = { if (action != null || go) onClick() }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (short) 8.dp else 13.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FitText(title, color = Ink, fontSize = if (short) 16.sp else 19.sp, fontWeight = FontWeight.Medium)
                FitText(note, color = if (alert) Accent else Muted, fontSize = if (short) 12.sp else 14.sp)
            }
            if (go) StageIcon(TvGlyph.ChevronRight, Modifier.size(14.dp), Muted)
            if (action != null) Text(action, color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/** 问一句，焦点先停在不动任何东西的那个键上。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AskSheet(title: String, words: String, stay: String, go: String, close: () -> Unit, act: () -> Unit) = CarSheet(title, close) { first ->
    Text(words, color = Muted, fontSize = 16.sp, lineHeight = 23.sp)
    FlowRow(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TvButton(stay, Modifier.focusRequester(first), primary = true, onClick = close)
        TvButton(go, onClick = act)
    }
}

// ——— 解除配对 ———

/** 车里有特意存的歌时，断开前的那一问。默认留着。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CarForgetAsk(kept: KeepUsage, first: FocusRequester, forget: (deleteKept: Boolean) -> Unit, cancel: () -> Unit) {
    Text(forgetWords(kept, rememberSize()), color = Muted, fontSize = 16.sp, lineHeight = 24.sp)
    FlowRow(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TvButton("留着歌，断开", Modifier.focusRequester(first), primary = true) { forget(false) }
        TvButton("断开，歌一起删掉") { forget(true) }
        TvButton("取消", onClick = cancel)
    }
}
