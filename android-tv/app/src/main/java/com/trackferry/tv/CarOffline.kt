package com.trackferry.tv

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

/** 车机现在没网。电视上总是 false。 */
@Composable
internal fun carOffline(): Boolean {
    val on by CarMode.on.collectAsState()
    val offline by CarNet.offline.collectAsState()
    return on && offline
}

/** 没网又没有缓冲可放了，就关掉 MV 回去听歌。先等一下，免得刚好在这时连上。 */
@Composable
internal fun CarMvWatch(show: MvShow) {
    val context = LocalContext.current
    val offline = carOffline()
    val stuck = offline && show.stranded
    LaunchedEffect(show, stuck) {
        if (!stuck) return@LaunchedEffect
        delay(1_500)
        show.cut()
        Toast.makeText(context, "没网了，MV 先关掉", Toast.LENGTH_SHORT).show()
    }
}

/** 没网时顶上的一行字，连上就没了。 */
@Composable
internal fun CarOfflineLine(gutter: Dp, action: String, onAction: () -> Unit) {
    val stuck by CarNet.stuck.collectAsState()
    Row(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        FitText(if (stuck) "没网，这些歌没存，连上就接着放" else "现在没网，能放存在车机里的歌，连上后自动恢复",
            Modifier.weight(1f, fill = false), color = Muted, fontSize = 15.sp)
        if (action.isNotEmpty()) TvButton(action, onClick = onAction)
    }
}

/** 车机自己的几页，盖在首页上，一层层返回。 */
internal sealed interface CarPage {
    /** 存歌上车。 */
    data object Keep : CarPage
    /** 车里的歌。没网时它就是首页。 */
    data object Songs : CarPage
    data object All : CarPage
    /** 听过自动存下的。 */
    data object Heard : CarPage
    /** 一首首单独存的。 */
    data object Alone : CarPage
    data class Of(val key: KeepKey, val title: String) : CarPage
}

/** [listening] 带着歌单的规则和续播位置，直接交给播放器。 */
internal typealias CarPlay = (tracks: List<NasTrack>, index: Int, listening: ListeningQueue?, position: Long) -> Unit

internal fun CarPlay.shuffled(tracks: List<NasTrack>, title: String) {
    if (tracks.isNotEmpty()) this(tracks, tracks.indices.random(), ListeningQueue(tracks, title = title, shuffled = true), 0)
}

private val partNames = listOf("favorites" to "收藏", "playlist" to "歌单", "album" to "专辑", "artist" to "歌手")

/** 「车里的歌」：接着听、随机放、全部，下面按收藏、歌单、专辑、歌手分组。[back] 是 null 时它就是首页。 */
@Composable
internal fun CarSongs(nas: NasConnection, player: Player, state: TvBrowseState, gutter: Dp, short: Boolean, now: () -> Unit, play: CarPlay, open: (CarPage) -> Unit, back: (() -> Unit)?) {
    val songs by CarStore.songs.collectAsState()
    val shelf by carSongShelf.collectAsState(null)
    val lists by keptLists.collectAsState(null)
    val summary by CarKeeper.summary.collectFrom { CarKeeper.state.value.summary }
    val heard = rememberPlayback(player, withItems = false)
    val offline = carOffline()
    val first = remember { FocusRequester() }
    val current = mediaRef(heard.mediaId)?.toLongOrNull()
    val resume = heard.title.isNotBlank() && (heard.playing || remember(songs, current) { songs.any { it.track == current } } &&
        PlaybackService.canResume?.invoke() == true)
    val dock = LocalDock.current
    LaunchedEffect(songs.isEmpty(), resume) { withFrameNanos {}; focusFirst(first, dock.list) }
    val grid = rememberLazyGridState(state.carIndex, state.carOffset)
    DisposableEffect(Unit) { onDispose { state.carIndex = grid.firstVisibleItemIndex; state.carOffset = grid.firstVisibleItemScrollOffset } }
    val pad = with(LocalDensity.current) { 8.dp.toPx() }
    TvAnchorScrolling(keepInViewOnly = true, paddingPx = pad, dock = dock) {
        LazyVerticalGrid(GridCells.Adaptive(300.dp), Modifier.fillMaxSize().padding(horizontal = gutter).focusRequester(dock.list).focusRestorer(first), state = grid,
            contentPadding = dockPadding(vertical = 4.dp, horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val whole: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
            item("head", whole) {
                CarHead("车里的歌", when {
                    songs.isNotEmpty() -> "${songs.size} 首，没网也能听"
                    summary.status == KeepStatus.Loading -> "正在读取…"
                    summary.status == KeepStatus.StorageError -> "车机的存储打不开，再试一次，还不行就重启车机"
                    offline -> "还没有歌。连上网后到「设置 → 车机模式」的「存歌上车」勾几张歌单"
                    else -> "还没有歌。去「存歌上车」勾几张歌单，路上没网也能听"
                }, back, short) {
                    var taken = false
                    fun lead(): Modifier = if (taken) Modifier else { taken = true; Modifier.focusRequester(first) }
                    if (resume) TvButton(if (heard.playing) "正在播放：${heard.title}" else "接着听：${heard.title}", lead().widthIn(max = if (short) 200.dp else 420.dp), primary = true, glyph = TvGlyph.Play) {
                        if (!heard.playing) {
                            if (player.playbackState == Player.STATE_IDLE) player.prepare()
                            if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
                            player.play()
                        }
                        now()
                    }
                    if (songs.isNotEmpty()) {
                        TvButton("随机放", lead(), glyph = TvGlyph.Shuffle) { play.shuffled(songs.map { it.song }, "车里的歌") }
                        TvButton("全部 ${songs.size} 首", glyph = TvGlyph.Queue) { open(CarPage.All) }
                    } else if (summary.status == KeepStatus.StorageError) TvButton("再试一次", lead()) { CarKeeper.changed() }
                    if (back == null || songs.isEmpty()) TvButton("存歌上车", lead(), glyph = TvGlyph.Download) { open(CarPage.Keep) }
                }
            }
            for ((type, name) in partNames) {
                val part = lists.orEmpty().filter { it.key.type == type }
                if (part.isEmpty()) continue
                if (!short) item("part/$type", whole) { PartTitle(name, "") }
                keyedItemsIndexed(part, key = { _, it -> it.key.toString() }, contentType = { _, _ -> "group" }) { _, list ->
                    CarGroupTile(nas, list, if (short) name else "") { open(CarPage.Of(list.key, list.name)) }
                }
            }
            val alone = shelf?.alone.orEmpty()
            val auto = shelf?.heard.orEmpty()
            if (!short && (alone.isNotEmpty() || auto.isNotEmpty())) item("part/other", whole) { PartTitle("其他", "") }
            if (alone.isNotEmpty()) item("alone") { CarPlainTile(nas, alone.first(), "单独存的歌", "${alone.size} 首") { open(CarPage.Alone) } }
            if (auto.isNotEmpty()) item("heard") { CarPlainTile(nas, auto.first(), "听过的歌", "${auto.size} 首 · 自动存的，空间不够会先清") { open(CarPage.Heard) } }
        }
    }
}

/** 矮屏的页头只占一行：返回、标题和说明、按钮从左到右，按钮放不下就横着滑。没网的那句也并在说明里。 */
@Composable
internal fun CarShortHead(title: String, note: String, back: (() -> Unit)?, leave: Modifier = Modifier, alert: Boolean = false, tools: @Composable () -> Unit) {
    val stuck by CarNet.stuck.collectAsState()
    val lost = if (!carOffline()) "" else if (stuck) "没网，这些歌没存，连上就接着放 · " else "现在没网 · "
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) TvButton("返回", Modifier.hang().then(leave), glyph = TvGlyph.Back, onClick = back)
        Column(Modifier.weight(1f)) {
            FitText(title, color = if (alert) Accent else Ink, fontSize = 18.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
            Text(lost + note, color = Muted, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        val car = LocalCarFrame.current
        // 窄屏多留点给说明，要用多少流量不能被省掉
        Row(Modifier.widthIn(max = (car?.width ?: 960.dp) * (if (car?.slim == true) .4f else .5f)).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) { tools() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CarHead(title: String, note: String, back: (() -> Unit)?, short: Boolean, tools: @Composable () -> Unit) {
    if (short) { CarShortHead(title, note, back, tools = tools); return }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (back != null) TvButton("返回", Modifier.hang(), glyph = TvGlyph.Back, onClick = back)
            FitText(title, color = Ink, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(note, color = Muted, fontSize = 15.sp, lineHeight = 21.sp)
        FlowRow(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { tools() }
    }
}

@Composable
private fun CarGroupTile(nas: NasConnection, list: KeptList, kind: String, open: () -> Unit) {
    val flow = remember(list.key) { CarKeeper.list(list.key) }
    val state by flow.collectFrom { CarKeeper.state.value.byKey[list.key] }
    CarTile(list.name, listOf(kind, partNote(state?.playable ?: 0, list.ids.size)).filter { it.isNotEmpty() }.joinToString(" · "), open) { KeepCover(nas, list.key, list.name, list.cover) }
}

@Composable
private fun CarPlainTile(nas: NasConnection, song: NasTrack, title: String, note: String, open: () -> Unit) =
    CarTile(title, note, open) { FerryCover(title, rememberSongArt(nas, song.cover, song.title, song.artist, song.album), Modifier.size(44.dp), radius = 8) }

@Composable
private fun CarTile(title: String, note: String, open: () -> Unit, cover: @Composable () -> Unit) {
    FerryTile(Modifier.fillMaxWidth(), onClick = open) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            cover()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FitText(title, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                FitText(note, color = Muted, fontSize = 13.sp)
            }
            StageIcon(TvGlyph.ChevronRight, Modifier.size(14.dp), Muted)
        }
    }
}

/** 没存完的也能放，写明存了几首。 */
internal fun partNote(stored: Int, all: Int): String = when {
    all == 0 -> "没有能存的歌"
    stored == 0 -> "一首都还没存好，共 $all 首"
    stored == all -> "$all 首"
    else -> "存好 $stored 首，共 $all 首"
}

/** 车里的一组歌，点哪首从哪首放。 */
@Composable
internal fun CarGroup(nas: NasConnection, player: Player, page: CarPage, gutter: Dp, short: Boolean, play: CarPlay, back: () -> Unit) {
    val shelf by carSongShelf.collectAsState(null)
    val key = (page as? CarPage.Of)?.key
    val kept = if (key == null) null else remember(key) { carQueue(key) }.collectAsState(null).value
    val whole = if (key == null) null else remember(key) { CarKeeper.list(key) }.collectFrom { CarKeeper.state.value.byKey[key] }.value
    val title = when (page) { CarPage.All -> "车里的全部歌曲"; CarPage.Heard -> "听过的歌"; CarPage.Alone -> "单独存的歌"; is CarPage.Of -> page.title; else -> "" }
    val queue = if (key != null) kept else remember(shelf, page) {
        when (page) { CarPage.All -> shelf?.all; CarPage.Heard -> shelf?.heard; else -> shelf?.alone }?.let { ListeningQueue(it, title = title) }
    }
    val tracks = queue?.tracks.orEmpty()
    val songKeys = remember(tracks) { distinctKeys(tracks) { _, song -> song.id } }
    val auto = shelf?.auto.orEmpty()
    val heard = rememberPlayback(player, withItems = false)
    val current = mediaRef(heard.mediaId)
    val first = remember { FocusRequester() }
    val leave = remember { FocusRequester() }
    LaunchedEffect(tracks.isEmpty()) { withFrameNanos {}; focusFirst(first, leave) }
    val dock = LocalDock.current
    val pad = with(LocalDensity.current) { 8.dp.toPx() }
    Column(Modifier.fillMaxSize().padding(horizontal = gutter)) {
        val note = when {
            whole != null -> partNote(whole.playable, whole.list.ids.size)
            queue == null -> if (key == null) "正在读取…" else "这里没有存好的歌"
            page == CarPage.All && auto.isNotEmpty() -> "${tracks.size} 首，标「自动存」的空间不够会先清"
            page == CarPage.Heard -> "${tracks.size} 首，自动存的，空间不够会先清"
            else -> "${tracks.size} 首"
        }
        val tools: @Composable () -> Unit = {
            val at = queue?.resumeIndex ?: -1
            val lead = if (short) Modifier else Modifier.hang()
            if (at >= 0) TvButton("从第 ${at + 1} 首继续", lead, primary = true, glyph = TvGlyph.Play) { play(tracks, at, queue, queue?.resumePosition ?: 0) }
            TvButton(if (at < 0) "全部播放" else "从头播放", if (at < 0) lead else Modifier, primary = at < 0, glyph = TvGlyph.Play) { play(tracks, 0, queue, 0) }
            TvButton("随机放", glyph = TvGlyph.Shuffle) { play.shuffled(tracks, title) }
        }
        if (short) CarShortHead(title, note, back, Modifier.focusRequester(leave)) { if (tracks.isNotEmpty()) tools() }
        else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TvButton("返回", Modifier.hang().focusRequester(leave), glyph = TvGlyph.Back, onClick = back)
            Column(Modifier.weight(1f)) {
                FitText(title, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                FitText(note, color = Muted, fontSize = 14.sp)
            }
        }
        if (!short && tracks.isNotEmpty()) Row(Modifier.fillMaxWidth().focusBleed().horizontalScroll(rememberScrollState()).padding(horizontal = FocusBleed), horizontalArrangement = Arrangement.spacedBy(8.dp)) { tools() }
        TvAnchorScrolling(keepInViewOnly = true, paddingPx = pad, dock = dock) {
            LazyColumn(Modifier.fillMaxSize().focusRequester(dock.list).focusRestorer(), contentPadding = dockPadding(vertical = 4.dp, horizontal = 2.dp)) {
                keyedItemsIndexed(tracks, keys = songKeys, contentType = { _, _ -> "song" }) { i, song ->
                    CarSongRow(nas, song, i, song.identity == current, heard.playing, page == CarPage.All && song.id in auto,
                        if (i == 0) Modifier.focusRequester(first) else Modifier) { play(tracks, i, queue, 0) }
                }
            }
        }
    }
}

@Composable
private fun CarSongRow(nas: NasConnection, song: NasTrack, index: Int, current: Boolean, playing: Boolean, auto: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FerryTile(modifier.fillMaxWidth(), onClick = onClick, selected = current) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${index + 1}", Modifier.widthIn(min = 26.dp), color = Muted, fontSize = 13.sp, maxLines = 1)
            FerryCover(song.album.ifBlank { song.title }, rememberSongArt(nas, song.cover, song.title, song.artist, song.album), Modifier.size(44.dp), radius = 8)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TrackTitle(song.title, current, current && playing, 17.sp, FontWeight.Medium)
                FitText(listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" · "), color = Muted, fontSize = 13.sp)
            }
            if (auto) Text("自动存", color = Muted, fontSize = 12.sp, maxLines = 1)
        }
    }
}
