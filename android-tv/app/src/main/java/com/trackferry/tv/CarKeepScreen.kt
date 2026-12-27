package com.trackferry.tv

import android.text.format.Formatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/* 车机「存歌上车」的画面。话术和勾选动作在 CarPicks.kt。 */

/** 先用手上的快照画第一帧，不闪空。 */
@Composable
internal fun <T> Flow<T>.collectFrom(first: () -> T): State<T> = collectAsState(remember(this) { first() })

@Composable
internal fun rememberSize(): (Long) -> String {
    val context = LocalContext.current
    return remember(context) { { bytes -> Formatter.formatShortFileSize(context, bytes) } }
}

/** 总状态和它的说法。只收总进度，不收整份快照。 */
@Composable
internal fun rememberKeep(): Pair<KeepSummary, KeepNotice> {
    val summary by CarKeeper.summary.collectFrom { CarKeeper.state.value.summary }
    val faults by keepFaults.collectAsState(KeepFaults())
    val paused by CarMode.keepPaused.collectAsState()
    val size = rememberSize()
    val offline = carOffline()
    return summary to keepNotice(summary, faults, offline, !paused && CarKeepService.timedOut, size)
}

/**
 * 有事要用户处理时，首页顶栏最右边的一枚小胶囊，点开就是「存歌上车」。它占时钟的位置，导航和内容都不动。
 * [room] 是导航右边空着多宽，放不下字就只留图标。[left] 在它自己消失、焦点没处去时调。
 */
@Composable
internal fun CarKeepHint(issue: KeepIssue?, room: Dp, modifier: Modifier, left: () -> Unit, open: () -> Unit) {
    val held = remember { booleanArrayOf(false) }
    val gone = issue == null
    val stranded = remember(gone) { gone && held[0] } // 这时它还没撤走，问得到焦点在不在它上面
    LaunchedEffect(stranded) { if (stranded) { held[0] = false; withFrameNanos {}; left() } }
    if (issue == null) return
    val (focused, light) = rememberFocusLight()
    val shape = RoundedCornerShape(50)
    val wide = room >= 96.dp
    Surface(
        onClick = open,
        modifier = modifier.tapToClick(onClick = open).height(TouchMin).widthIn(min = TouchMin, max = max(TouchMin, room - 8.dp))
            .onFocusChanged { light(it.isFocused); held[0] = it.isFocused }
            .semantics { contentDescription = "存歌上车：${issue.words}" }.glassAppear(),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = clearSurfaceColors(),
        border = clearSurfaceBorder(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .97f),
    ) {
        Row(Modifier.align(Alignment.CenterEnd).height(32.dp).glass(shape, Glass.Dock).clip(shape).lightMark(focused, inset = if (wide) 20.dp else 11.dp).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            StageIcon(TvGlyph.Download, Modifier.size(14.dp), Accent)
            if (wide) FitText(issue.words, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

private class SourceRow(val pick: CarPick, val cover: String, val count: Int, val kind: String)

private val keepKinds = mapOf("album" to "专辑", "artist" to "歌手", "song" to "单曲")

private fun sourceRows(shelf: Shelf?, kept: List<KeptList>): Pair<List<SourceRow>, List<SourceRow>> {
    val offered = shelf?.collections.orEmpty().filter { it.source == "favorites" } + shelf?.collections.orEmpty().filter { it.source == "playlist" }
    val rows = offered.mapNotNull { item -> CarPick.of(item)?.let { SourceRow(it, item.cover, item.count, "") } }
    val shown = rows.mapTo(HashSet()) { it.pick.key }
    val rest = kept.filter { it.key !in shown }.map { SourceRow(CarPick(it.key, it.name), it.cover, it.ids.size, keepKinds[it.key.type].orEmpty()) }
    return (rows + rest.filter { it.kind.isEmpty() }) to rest.filter { it.kind.isNotEmpty() }.sortedBy { keepKinds.keys.indexOf(it.pick.key.type) }
}

@Composable
internal fun CarKeepScreen(nas: NasConnection, shelf: Shelf?, busy: Boolean, gutter: Dp, short: Boolean, songs: () -> Unit, clean: () -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val size = rememberSize()
    val (summary, notice) = rememberKeep()
    val rows by produceState<Pair<List<SourceRow>, List<SourceRow>>?>(null, shelf) {
        keptLists.collect { kept -> value = withContext(Dispatchers.Default) { sourceRows(shelf, kept) } }
    }
    // 看到这一页就算知道了，首页不再提同一件事
    val issue by KeepAlerts.issue.collectAsState()
    LaunchedEffect(issue) { issue?.let { KeepAlerts.saw(context, it) } }
    var room by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(summary.stored / 5, summary.status, summary.total) {
        room = try { CarKeeper.available(context) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    var listing by remember { mutableStateOf(false) }
    if (listing) CarFaultSheet { listing = false }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos {}; first.take() }
    val pad = with(LocalDensity.current) { 8.dp.toPx() }
    val dock = LocalDock.current
    TvAnchorScrolling(keepInViewOnly = true, paddingPx = pad, dock = dock) {
        LazyVerticalGrid(GridCells.Adaptive(300.dp), Modifier.fillMaxSize().padding(horizontal = gutter).focusRequester(dock.list).focusRestorer(first),
            contentPadding = dockPadding(vertical = 4.dp, horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val whole: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
            item("state", whole) {
                KeepStatePanel(summary, notice, first, short, back) { act ->
                    when (act) {
                        KeepAct.Songs -> songs()
                        KeepAct.Clean -> clean()
                        KeepAct.Which -> listing = true
                        else -> { first.take(); CarPicks.act(context, act) } // 别的键随后可能就没了，焦点先回到第一个
                    }
                }
            }
            val (lists, others) = rows ?: return@LazyVerticalGrid
            if (!short || lists.isEmpty()) item("lists", whole) { PartTitle("歌单", if (lists.isNotEmpty()) "勾上就开始存" + room?.let { "，车机还能放 ${size(it)}" }.orEmpty() else if (busy) "正在读取…" else if (shelf == null) "连上后显示" else "还没有歌单") }
            keyedItemsIndexed(lists, key = { _, it -> it.pick.key.toString() }, contentType = { _, _ -> "source" }) { _, row -> SourceTile(nas, row) }
            if (others.isNotEmpty()) {
                item("others", whole) { PartTitle("另外存的", "专辑、歌手和单曲，点一下可以取消") }
                keyedItemsIndexed(others, key = { _, it -> it.pick.key.toString() }, contentType = { _, _ -> "source" }) { _, row -> SourceTile(nas, row) }
            }
        }
    }
}

@Composable
internal fun PartTitle(title: String, note: String) {
    Row(Modifier.padding(top = 14.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, color = Ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        FitText(note, Modifier.padding(bottom = 2.dp), color = Muted, fontSize = 13.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeepStatePanel(summary: KeepSummary, notice: KeepNotice, first: FocusRequester, short: Boolean, back: () -> Unit, act: (KeepAct) -> Unit) {
    val acts: @Composable () -> Unit = {
        notice.acts.forEachIndexed { i, it ->
            TvButton(it.label, if (i == 0) Modifier.focusRequester(first) else Modifier, primary = i == 0) { act(it) }
        }
    }
    if (short) { CarShortHead(notice.title, notice.detail, back, alert = notice.alert, tools = acts); return }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TvButton("返回", Modifier.hang(), glyph = TvGlyph.Back, onClick = back)
            FitText(notice.title, Modifier.weight(1f), color = if (notice.alert) Accent else Ink, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
        }
        if (summary.total > 0) KeepBar(summary.stored.toFloat() / summary.total)
        Text(notice.detail, color = Muted, fontSize = 15.sp, lineHeight = 21.sp)
        FlowRow(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { acts() }
    }
}

@Composable
private fun KeepBar(part: Float) {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).heightIn(min = 5.dp).drawBehind {
        val round = CornerRadius(size.height / 2)
        drawRoundRect(Color.White.copy(alpha = .16f), cornerRadius = round)
        if (part > 0f) drawRoundRect(Brush.horizontalGradient(listOf(FishLow, FishHigh), 0f, size.width),
            size = Size((size.width * part.coerceAtMost(1f)).coerceAtLeast(size.height), size.height), cornerRadius = round)
    })
}

@Composable
private fun rememberKept(key: KeepKey): KeepListState? {
    val flow = remember(key) { CarKeeper.list(key) }
    return flow.collectFrom { CarKeeper.state.value.byKey[key] }.value
}

@Composable
private fun SourceTile(nas: NasConnection, row: SourceRow) {
    val context = LocalContext.current
    val size = rememberSize()
    val state = rememberKept(row.pick.key)
    val busy by CarPicks.busy.collectAsState()
    val kbps by CarMode.keepKbps.collectAsState()
    val reading = row.pick.key in busy
    FerryTile(Modifier.fillMaxWidth().semantics { toggleableState = if (state != null) ToggleableState.On else ToggleableState.Off },
        onClick = { CarPicks.toggle(context, row.pick) }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            KeepMark(state)
            KeepCover(nas, row.pick.key, row.pick.title, row.cover)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FitText(row.pick.title, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                FitText(listOf(row.kind, sourceNote(state, reading, row.count, roughBytes(row.count, kbps)?.let(size))).filter { it.isNotEmpty() }.joinToString(" · "),
                    color = if ((state?.failed ?: 0) > 0) Accent else Muted, fontSize = 13.sp)
            }
        }
    }
}

/** 列表的封面。没网时列表自己的图不在车里，用里面第一首存好的。 */
@Composable
internal fun KeepCover(nas: NasConnection, key: KeepKey, title: String, cover: String) {
    val shape = RoundedCornerShape(8.dp)
    if (key.type == "favorites") {
        Box(Modifier.size(44.dp).clip(shape), contentAlignment = Alignment.Center) { FavoriteBackdrop(Modifier.fillMaxSize()); FavoriteHeart(Modifier.fillMaxSize(.52f)) }
        return
    }
    val offline = carOffline()
    val song = remember(key, offline) {
        val now = CarKeeper.state.value
        now.byKey[key]?.list?.ids?.firstNotNullOfOrNull { id -> now.songs[id]?.takeIf { it.phase == KeepPhase.Stored || it.fallback }?.song }
    }
    val art = if (song != null && (offline || cover.isBlank())) rememberSongArt(nas, song.cover, song.title, song.artist, song.album) else rememberArtwork(nas, cover)
    FerryCover(title, art, Modifier.size(44.dp), radius = 8)
}

/** 没勾是空圈，勾上有对勾，存齐了整个填满。 */
@Composable
private fun KeepMark(state: KeepListState?) {
    val all = state?.list?.ids?.size ?: 0
    val part = if (state == null) 0f else if (all == 0) 1f else state.stored.toFloat() / all
    Canvas(Modifier.size(24.dp)) {
        val line = 2.dp.toPx()
        val box = Size(size.width - line, size.height - line)
        val at = Offset(line / 2, line / 2)
        val done = state != null && part >= 1f
        if (done) drawCircle(Teal) else drawArc(Color.White.copy(alpha = .34f), 0f, 360f, false, at, box, style = Stroke(line))
        if (state == null) return@Canvas
        if (!done) drawArc(Teal, -90f, 360f * part, false, at, box, style = Stroke(line, cap = StrokeCap.Round))
        val tick = Path().apply {
            moveTo(size.width * .29f, size.height * .52f)
            lineTo(size.width * .44f, size.height * .66f)
            lineTo(size.width * .72f, size.height * .36f)
        }
        drawPath(tick, if (done) StageVoid else Teal, style = Stroke(line * 1.15f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** 歌单、收藏、专辑、歌手页工具栏上的「存到车里」。 */
@Composable
internal fun CarKeepButton(item: Collection, tracks: List<NasTrack>?) {
    val pick = remember(item) { CarPick.of(item) } ?: return
    val context = LocalContext.current
    val size = rememberSize()
    val state = rememberKept(pick.key)
    val busy by CarPicks.busy.collectAsState()
    val kbps by CarMode.keepKbps.collectAsState()
    val rough = remember(tracks, kbps) { tracks?.let { bytesOf(it, kbps) } }
    val all = state?.list?.ids?.size ?: 0
    TvButton(when {
        pick.key in busy -> "正在处理…"
        state == null -> "存到车里"
        state.stored == all -> "已存到车里"
        else -> "车里 ${state.stored} / $all 首"
    }, enabled = pick.key in busy || state != null || !tracks.isNullOrEmpty(), selected = state != null, glyph = TvGlyph.Download,
        trailing = if (state == null && pick.key !in busy) rough?.let { "约 ${size(it)}" }.orEmpty() else "") { CarPicks.toggle(context, pick) }
}

/** 歌曲菜单里「存到车里」这一行的说法和动作。单曲取消要点两次，中间说清楚会怎样。 */
@Composable
internal fun rememberCarSong(song: NasTrack, say: (String) -> Unit): Pair<CarSongWords, () -> Unit> {
    val context = LocalContext.current
    val key = remember(song.id) { KeepKey.song(song.id) }
    val task by remember(song.id) { CarKeeper.song(song.id) }.collectFrom { CarKeeper.state.value.songs[song.id] }
    val own = rememberKept(key) != null
    val busy by CarPicks.busy.collectAsState()
    val said by CarPicks.said.collectAsState()
    var sure by remember(song.id, own) { mutableStateOf(false) }
    var asked by remember(song.id) { mutableStateOf(false) }
    LaunchedEffect(said) { if (asked && said.isNotEmpty()) say(said) }
    return carSongWords(task, own, key in busy, sure) to {
        asked = true
        when {
            task != null && !own -> say("这首是跟着歌单存的，要取消请到设置里的「存歌上车」")
            !own -> CarPicks.toggle(context, checkNotNull(CarPick.of(song)))
            !CarKeeper.state.value.current -> Unit
            !sure -> { sure = true; say(if (CarMode.keep.value == CarKeep.Off) "取消后会从车里删掉，再点一次就取消" else "取消后变回自动存的，空间不够时可能被清掉，再点一次就取消") }
            else -> CarPicks.drop(CarKeeper.state.value.owner, key, song.title)
        }
    }
}

/** 放不下、取消勾选时问一句，再加一条会自己收起的提示。整个曲库页只放一份。 */
@Composable
internal fun CarPickHost(modifier: Modifier) {
    val size = rememberSize()
    val said by CarPicks.said.collectAsState()
    LaunchedEffect(said) { if (said.isNotEmpty()) { delay(4_000); CarPicks.hush() } }
    GlassTip(said, modifier)
    val ask by CarPicks.ask.collectAsState()
    when (val it = ask) {
        null -> Unit
        is CarAsk.NoRoom -> CarSheet("「${it.pick.title}」放不下", CarPicks::dismiss) { first ->
            Text("大约要 ${size(it.need)}，" + (if (it.queued > 0) "之前勾的还有 ${size(it.queued)} 没存完，" else "") +
                "车机还能放 ${size(it.room.coerceAtLeast(0))}，差约 ${size(it.need + it.queued - it.room)}。可以先取消几张不听的，或只存放得下的。", color = Muted, fontSize = 16.sp, lineHeight = 23.sp)
            Row(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton("先不存", Modifier.focusRequester(first), primary = true, onClick = CarPicks::dismiss)
                TvButton("存放得下的") { CarPicks.answer(true) }
            }
        }
        is CarAsk.Drop -> CarSheet("不再存「${it.title}」？", CarPicks::dismiss) { first ->
            Text(dropWords(it.only, it.shared, it.gone), color = Muted, fontSize = 16.sp, lineHeight = 23.sp)
            Row(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton("留着", Modifier.focusRequester(first), primary = true, onClick = CarPicks::dismiss)
                TvButton("取消存它") { CarPicks.answer(true) }
            }
        }
    }
}

@Composable
internal fun CarSheet(title: String, close: () -> Unit, scroll: Boolean = true, content: @Composable ColumnScope.(FocusRequester) -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) { CarScaled {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { withFrameNanos {}; first.take() }
        GlassScrim(close) {
            Column(Modifier.widthIn(max = 620.dp).fillMaxWidth(panelPart(.6f)).padding(vertical = 12.dp).glass(RoundedCornerShape(24.dp)).carPanel()
                .padding(horizontal = 26.dp, vertical = 20.dp).then(if (scroll) Modifier.carScroll() else Modifier), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FitText(title, color = Ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                content(first)
            }
        }
    } }
}

/** 没存下的是哪几首。 */
@Composable
private fun CarFaultSheet(close: () -> Unit) {
    val songs by faultySongs.collectAsState(null)
    val summary by CarKeeper.summary.collectFrom { CarKeeper.state.value.summary }
    val offline = carOffline()
    CarSheet("没存下的歌", close, scroll = false) { first ->
        val list = songs
        Text(if (list == null) "正在读取…" else faultNote(list.size, summary, offline), color = Muted, fontSize = 15.sp)
        Row(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton("全部重试", Modifier.focusRequester(first), primary = true, enabled = !list.isNullOrEmpty()) { CarPicks.retry(null); close() }
            TvButton("关闭", glyph = TvGlyph.Close, onClick = close)
        }
        LazyColumn(Modifier.weight(1f, fill = false)) {
            keyedItems(list.orEmpty(), key = { it.song.id }) { fault ->
                FerryTile(Modifier.fillMaxWidth(), onClick = { CarPicks.retry(fault.song.id) }) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            FitText(fault.song.title, color = Ink, fontSize = 17.sp)
                            if (fault.song.artist.isNotBlank()) FitText(fault.song.artist, color = Muted, fontSize = 13.sp)
                        }
                        Text(fault.reason, color = Accent, fontSize = 13.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}
