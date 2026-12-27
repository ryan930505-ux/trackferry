package com.trackferry.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import androidx.media3.common.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class ChartShow(val label: String) { All("全榜"), Library("只看曲库"), Plays("仅可播放") }

/** 榜单页记住的东西：离开再回来还在原来那张榜、原来那一行。 */
internal class TvChartsState {
    var platforms by mutableStateOf<List<ChartPlatform>?>(null)
    var platform by mutableStateOf("netease")
    var chart by mutableStateOf("")
    var page by mutableStateOf<ChartPage?>(null)
    var loaded: String? = null
    val counts = mutableStateMapOf<String, Map<String, Int>>()
    var show by mutableStateOf(ChartShow.All)
    /** 上次停在榜上第几行；停在顶栏时是 -1。 */
    var focused by mutableStateOf(-1)
}

/**
 * 榜单：紧凑双行顶栏（第 1 行带真平台 Logo 的平台切换 + 右侧主操作；第 2 行精炼子榜单标签条），
 * 把最大屏面积留给清晰的表格式榜单歌曲列表。
 */
@Composable
internal fun TvChartsScreen(nas: NasConnection, player: Player, state: TvChartsState, gutter: Dp, short: Boolean,
                            revoked: () -> Unit, play: (List<NasTrack>, Int) -> Unit, look: (String) -> Unit, saved: () -> Unit) {
    val now = rememberPlayback(player, withItems = false)
    val nowPlaying = mediaRef(now.mediaId)
    var error by remember { mutableStateOf("") }
    var retry by remember { mutableStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val tabFocus = remember { FocusRequester() } // 选中的平台
    val rowFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val list = rememberLazyListState()

    fun fail(e: Exception, what: String) {
        if (!e.handedOver(revoked)) error = e.tvMessage(what)
    }
    LaunchedEffect(nas, retry) {
        if (state.platforms != null) return@LaunchedEffect
        try {
            val ps = withContext(Dispatchers.IO) { nas.charts() }
            state.platforms = ps
            if (ps.none { it.key == state.platform }) state.platform = ps.firstOrNull()?.key.orEmpty()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { fail(e, "暂时读不到榜单") }
    }
    val platforms = state.platforms
    val p = platforms?.firstOrNull { it.key == state.platform } ?: platforms?.firstOrNull()
    val charts = p?.charts.orEmpty()
    val key = if (charts.any { it.key == state.chart }) state.chart else charts.firstOrNull()?.key.orEmpty()
    val id = if (p != null && key.isNotEmpty()) "${p.key}/$key" else ""
    var said by remember(id) { mutableStateOf("") }
    val title = charts.firstOrNull { it.key == key }?.title.orEmpty()

    LaunchedEffect(nas, p?.key) {
        val pk = p?.key ?: return@LaunchedEffect
        if (state.counts.containsKey(pk)) return@LaunchedEffect
        try { state.counts[pk] = withContext(Dispatchers.IO) { nas.chartCounts(pk) } }
        catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }
    LaunchedEffect(nas, id, retry) {
        if (id.isEmpty() || state.loaded == id) return@LaunchedEffect
        // 还没读完就切回原来那张榜时也要重读，不能当成已经读好
        state.page = null; state.loaded = null; error = ""; said = ""
        try {
            state.page = withContext(Dispatchers.IO) { nas.chart(p!!.key, key) }
            state.loaded = id
            state.focused = -1
            state.show = ChartShow.All
        } catch (e: CancellationException) { throw e } catch (e: Exception) { fail(e, "暂时读不到$title") }
    }
    val page = state.page.takeIf { state.loaded == id }
    val rows = remember(page, state.show) {
        val all = page?.entries.orEmpty()
        when (state.show) {
            ChartShow.All -> all
            ChartShow.Library -> all.filter { it.state == "library" }
            ChartShow.Plays -> all.filter { it.playable != null }
        }
    }
    var acting by remember { mutableStateOf<NasTrack?>(null) }
    acting?.let { t -> TvSongActions(nas, t, onDismiss = { acting = null }, look = { q -> acting = null; look(q) }, changed = saved) }

    // 榜单页在线歌支持行尾直接下载与顶栏一键全部转存（与搜索/专辑页同一份队列）
    var acquire by remember(nas) { mutableStateOf<TvAcquire?>(null) }
    var acquirePoll by remember { mutableStateOf(0) }
    var batchAcquiring by remember(id) { mutableStateOf(false) }
    val missed = remember(id) { mutableStateMapOf<String, Boolean>() }
    val hasOnline = remember(rows) { rows.any { it.state == "online" && it.playable != null } }
    LaunchedEffect(nas, id, hasOnline, acquirePoll) {
        if (!hasOnline) return@LaunchedEffect
        var retries = 0
        while (true) {
            try {
                acquire = withContext(Dispatchers.IO) { nas.acquire() }
                retries = 0
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (acquire == null && retries < 2) {
                    retries++
                    kotlinx.coroutines.delay(2_000)
                    continue
                }
                return@LaunchedEffect
            }
            if (acquire?.tasks?.any { it.active } != true) return@LaunchedEffect
            kotlinx.coroutines.delay(3_000)
        }
    }
    fun taskOf(t: NasTrack): TvAcquireTask? = acquire?.tasks?.let { tasks ->
        tasks.firstOrNull { t.online.isNotBlank() && it.key == t.online }
            ?: tasks.firstOrNull { it.title.equals(t.title, true) && it.artist.equals(t.artist, true) }
    }
    fun download(t: NasTrack) {
        val task = taskOf(t)
        if (task != null && task.status != "failed") return
        val k = t.online.ifBlank { "${t.title}\u0000${t.artist}" }
        missed.remove(k)
        scope.launch {
            try {
                val (_, a) = withContext(Dispatchers.IO) { nas.enqueueAcquire(t) }
                acquire = a
                acquirePoll++
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (e is TvHttpError && e.status == 401) revoked() else missed[k] = true }
        }
    }
    fun downloadAllOnline() {
        val listOnline = rows.mapNotNull { it.playable?.takeIf { _ -> it.state == "online" } }
            .filter { taskOf(it)?.status.let { st -> st == null || st == "failed" } }
        if (listOnline.isEmpty() || batchAcquiring) {
            if (listOnline.isEmpty()) said = "榜上可转存的在线歌都已在队列或曲库中"
            return
        }
        batchAcquiring = true
        scope.launch {
            try {
                val result = runInterruptible(Dispatchers.IO) { nas.enqueueAcquireBatch(listOnline) }
                acquire = result.overview
                acquirePoll++
                said = result.message
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (e is TvHttpError && e.status == 401) revoked() else said = e.tvMessage("暂时无法批量转存") }
            finally { batchAcquiring = false }
        }
    }

    fun playFrom(entry: ChartEntry?) {
        val ok = rows.filter { it.playable != null }
        if (ok.isEmpty()) return
        val start = if (entry == null) 0 else ok.indexOfFirst { it.rank == entry.rank }.coerceAtLeast(0)
        play(ok.mapNotNull { it.playable }, start)
    }

    // 从播放页或搜索回来，落回刚才那一首；第一次进来落在选中的平台上
    val restore = remember(page) { state.focused }
    LaunchedEffect(!platforms.isNullOrEmpty()) {
        if (platforms.isNullOrEmpty()) return@LaunchedEffect
        withFrameNanos {}
        if (page != null && restore in rows.indices) {
            list.scrollToItem(restore)
            withFrameNanos {}
            if (rowFocus.take()) return@LaunchedEffect
        }
        tabFocus.take()
    }
    LaunchedEffect(error) {
        if (error.isEmpty() || !platforms.isNullOrEmpty()) return@LaunchedEffect
        withFrameNanos {}
        retryFocus.take()
    }
    val canScrollTop by remember { derivedStateOf { list.firstVisibleItemIndex >= 3 } }
    BackHandler(canScrollTop) {
        scope.launch {
            list.smoothScrollToTop()
            withFrameNanos {}
            tabFocus.take()
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = gutter), verticalArrangement = Arrangement.spacedBy(if (short) 6.dp else 8.dp)) {
        // 第 1 行：带平台真 Logo 的平台切换 + 右侧紧凑主操作
        if (platforms != null) {
            Row(Modifier.fillMaxWidth().onFocusChanged { if (it.hasFocus) state.focused = -1 }, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                TvAnchorScrolling(anchorOffsetPx = with(LocalDensity.current) { FocusBleed.toPx() }) {
                    LazyRow(Modifier.weight(1f).hang().focusBleed(), contentPadding = PaddingValues(horizontal = FocusBleed), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        keyedItems(platforms, key = { it.key }) { x ->
                            TvButton(
                                x.name,
                                if (x.key == p?.key) Modifier.focusRequester(tabFocus) else Modifier,
                                selected = x.key == p?.key,
                                icon = { SourceIcon(x.key, "", size = 18.dp) },
                            ) {
                                if (state.platform != x.key) { state.platform = x.key; state.chart = "" }
                            }
                        }
                    }
                }
                if (page != null) {
                    CarRow(6.dp) {
                        val nextShow = ChartShow.entries[(state.show.ordinal + 1) % ChartShow.entries.size]
                        TvButton(state.show.label, selected = state.show != ChartShow.All, glyph = TvGlyph.Filter) {
                            state.show = nextShow
                            state.focused = -1
                        }
                        TvButton("按名次放", enabled = rows.any { it.playable != null }, glyph = TvGlyph.Play) { playFrom(null) }
                        if (hasOnline && acquire?.let { it.on && it.ready } == true) {
                            TvButton(if (batchAcquiring) "加入中…" else "全部转存", enabled = !batchAcquiring, glyph = TvGlyph.Download, onClick = ::downloadAllOnline)
                        }
                        TvButton(if (saving) "正在存…" else "存成歌单", enabled = !saving, glyph = TvGlyph.SaveList) {
                            saving = true; said = ""
                            scope.launch {
                                try {
                                    val (name, added) = withContext(Dispatchers.IO) { nas.saveChart(p!!.key, key) }
                                    said = "存好了：歌单「$name」，$added 首"
                                    saved()
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) { if (e is TvHttpError && e.status == 401) revoked() else said = e.tvMessage("没存上") }
                                finally { saving = false }
                            }
                        }
                    }
                }
            }
        }

        // 第 2 行：这个平台的几张榜
        if (charts.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().onFocusChanged { if (it.hasFocus) state.focused = -1 }) {
                TvAnchorScrolling(anchorOffsetPx = with(LocalDensity.current) { FocusBleed.toPx() }) {
                    LazyRow(Modifier.fillMaxWidth().hang(ButtonLook.Nav).focusBleed(), contentPadding = PaddingValues(horizontal = FocusBleed), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        keyedItems(charts, key = { it.key }) { c ->
                            val mine = state.counts[p?.key]?.get(c.key) ?: 0
                            TvButton(c.title, selected = c.key == key, look = ButtonLook.Nav,
                                trailing = if (mine > 0) "$mine" else "", trailingTone = Gold) { state.chart = c.key }
                        }
                    }
                }
            }
        }

        when {
            error.isNotEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(error, color = Accent, fontSize = 16.sp)
                TvButton("再试一次", Modifier.hang().focusRequester(retryFocus), primary = true) { tabFocus.take(); error = ""; state.loaded = null; retry++ }
            }
            page == null -> Text(if (platforms == null) "正在读榜单…" else "正在读${p?.name.orEmpty()}$title…", color = Muted, fontSize = 16.sp)
            else -> {
                val more = handText("菜单键或行尾 ⋯ 可收藏/加歌单/转存", "长按或点行尾 ⋯ 可收藏/加歌单/转存")
                val summary = buildString {
                    append("共 ${page.total} 首 · 曲库有 ${page.library} 首")
                    val named = page.entries.count { it.state == "online" && it.byName }
                    val direct = page.online - named
                    if (direct > 0) append(" · 平台 $direct 首")
                    if (named > 0) append(" · 按歌名找 $named 首")
                    val extra = listOfNotNull(
                        if (p?.plays == false) "QQ 音乐按歌名找" else null,
                        ago(page.synced),
                        more,
                    )
                    if (extra.isNotEmpty()) append("  ·  ").append(extra.joinToString(" · "))
                }
                if (said.isNotBlank()) Text(said, color = Teal, fontSize = 14.sp, maxLines = 2)
                else FitText(summary, color = Muted, fontSize = 12.sp)
                if (rows.isEmpty()) Text(if (state.show == ChartShow.Library) "这张榜上的歌，曲库里一首都还没有。" else "没有。", color = Muted, fontSize = 16.sp)
                val padPx = with(androidx.compose.ui.platform.LocalDensity.current) { 8.dp.toPx() }
                TvAnchorScrolling(keepInViewOnly = true, paddingPx = padPx, dock = LocalDock.current) {
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize().focusRequester(LocalDock.current.list).focusRestorer(),
                        contentPadding = dockPadding(vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                    ) {
                        keyedItemsIndexed(
                            rows,
                            key = { _, e -> "${id}/${state.show}/${e.rank}" },
                            contentType = { _, _ -> "chart_row" },
                        ) { i, e ->
                            val onlineTrack = e.playable?.takeIf { e.state == "online" }
                            val canGet = onlineTrack != null && acquire?.let { it.on && it.ready } == true
                            val task = onlineTrack?.let(::taskOf)
                            val missKey = onlineTrack?.let { it.online.ifBlank { "${it.title}\u0000${it.artist}" } }.orEmpty()
                            val dl = when {
                                onlineTrack == null -> null
                                missed[missKey] == true -> "重试"
                                task != null -> task.label
                                canGet -> ""
                                else -> null
                            }
                            val moreAction: () -> Unit = {
                                e.playable?.let { acting = it } ?: look("${e.title} ${e.artist}".trim())
                            }
                            ChartRow(
                                nas = nas,
                                e = e,
                                short = short,
                                current = nowPlaying != null && e.playable?.identity == nowPlaying,
                                playing = now.playing,
                                modifier = Modifier.then(if (i == restore) Modifier.focusRequester(rowFocus) else Modifier)
                                    .onFocusChanged { if (it.isFocused) state.focused = i },
                                download = dl,
                                onDownload = { onlineTrack?.let(::download) },
                                onMore = moreAction,
                            ) {
                                state.focused = i
                                if (e.playable != null) playFrom(e) else look("${e.title} ${e.artist}".trim())
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun ago(ms: Long): String {
    if (ms <= 0) return "每半小时同步"
    val m = ((System.currentTimeMillis() - ms) / 60_000).toInt()
    return (if (m < 1) "刚刚" else if (m < 60) "$m 分钟前" else "${(m + 30) / 60} 小时前") + "同步"
}

@Composable
private fun ChartRow(nas: NasConnection, e: ChartEntry, short: Boolean, current: Boolean, playing: Boolean, modifier: Modifier,
                     download: String? = null, onDownload: () -> Unit = {}, onMore: () -> Unit, open: () -> Unit) {
    val bitmap = rememberSongArt(nas, e.track?.cover?.ifBlank { null } ?: e.cover, e.title, e.artist, e.album)
    val top = e.rank <= 3
    val narrow = LocalCarFrame.current?.narrow == true
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        FerryTile(modifier.weight(1f), onLongClick = onMore, selected = current, onClick = open) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (short) 5.dp else 7.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    e.rank.toString().padStart(2, '0'),
                    Modifier.width(38.dp),
                    color = if (top) Accent else Muted,
                    fontSize = if (top) 21.sp else 15.sp,
                    fontWeight = if (top) FontWeight.Bold else FontWeight.Medium,
                    textAlign = TextAlign.End,
                )
                FerryCover(e.title, bitmap, Modifier.size(if (short) 34.dp else 38.dp), radius = 6)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    // 金色歌名只留给正在放的那首，和手机、网页一致；是不是曲库的看右边的小标
                    val size = if (top) 17.sp else 15.5.sp
                    val weight = if (top) FontWeight.SemiBold else FontWeight.Medium
                    if (e.playable == null) FitText(e.title, color = Ink.copy(alpha = .58f), fontSize = size, fontWeight = weight)
                    else TrackTitle(e.title, current, current && playing, size, weight)
                    FitText(singers(e.artist).joinToString(" / ").ifBlank { "没有歌手信息" }, color = Muted, fontSize = 12.sp)
                }
                val playable = e.playable
                when {
                    playable == null -> Text("放不了", color = Muted, fontSize = 12.sp)
                    !narrow -> TrackOrigin(playable, Modifier.widthIn(max = 150.dp))
                }
                if (!narrow) {
                    val d = e.track?.duration?.takeIf { it > 0 } ?: e.duration
                    Text(if (d > 0) clock(d) else "", Modifier.width(44.dp), color = Muted, fontSize = 12.sp, textAlign = TextAlign.End)
                }
                StageIcon(if (e.playable == null) TvGlyph.Search else TvGlyph.Play, Modifier.size(14.dp), if (e.playable == null) Muted else Teal)
            }
        }
        if (download != null) {
            RowActionIcon(
                label = if (download.isEmpty()) "转存到曲库" else download,
                glyph = TvGlyph.Download,
                tint = if (download == "没下成" || download == "重试") Accent else Teal,
                text = download,
                onClick = onDownload,
            )
        }
        RowActionIcon(
            label = if (e.playable == null) "去在线搜" else "更多操作",
            glyph = if (e.playable == null) TvGlyph.Search else TvGlyph.More,
            tint = Ink.copy(alpha = 0.72f),
            onClick = onMore,
        )
    }
}

internal val Gold = Color(0xFFE8C468)
