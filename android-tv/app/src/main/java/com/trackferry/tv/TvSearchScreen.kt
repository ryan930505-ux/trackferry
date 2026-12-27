package com.trackferry.tv

import androidx.compose.foundation.Image
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.SolidColor
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class TvSearchSource(val label: String) { Library("曲库"), Online("在线音源") }
internal data class TvSearchRequest(val text: String, val source: TvSearchSource)

internal class TvSearchState {
    var query by mutableStateOf("")
    var source by mutableStateOf(TvSearchSource.Library)
    var request by mutableStateOf<TvSearchRequest?>(null)
    var loaded: TvSearchRequest? = null
    var results by mutableStateOf(SearchResults(emptyList()))
    var recent by mutableStateOf(emptyList<TvSearchRequest>())
    var focused by mutableStateOf(0)
    /** 在线搜到的歌手、专辑：和网页一样直接问平台要，一页 20 个往后翻，不再从搜到的歌里凑。 */
    val artistsOnline = OnlineShelves("artist")
    val albumsOnline = OnlineShelves("album")

    /** 从别处（榜单上放不了的歌）带着歌名过来，直接到在线音源里找。 */
    fun lookOnline(text: String) {
        val term = text.trim().take(100)
        if (term.isEmpty()) return
        query = term; source = TvSearchSource.Online; focused = 0; loaded = null
        request = TvSearchRequest(term, TvSearchSource.Online)
    }
}

/** 在线搜到的歌手或专辑，一页页往后加；同一张（同名同主唱）只留先到的那份，和网页一样。 */
internal class OnlineShelves(val kind: String) {
    var items by mutableStateOf(emptyList<OnlineShelf>())
    var total by mutableStateOf(0)
    var more by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var page = 0

    fun reset() { items = emptyList(); total = 0; more = false; busy = false; page = 0 }

    fun add(p: OnlinePage) {
        fun key(x: OnlineShelf) = "${x.name}\u0000${singers(x.artist).firstOrNull().orEmpty()}".lowercase().filterNot(Char::isWhitespace)
        val seen = items.flatMap { listOf(it.list, key(it)) }.toHashSet()
        items = items + p.items.filter { it.list !in seen && key(it) !in seen }
        if (p.page <= 1) total = p.total
        page = p.page
        more = p.more
    }
}

@Composable
internal fun TvSearchScreen(nas: NasConnection, state: TvSearchState, gutter: Dp, short: Boolean,
                            revoked: () -> Unit, open: (Collection) -> Unit, playOne: (NasTrack) -> Unit,
                            playInOrder: (List<NasTrack>, Int) -> Unit, changed: () -> Unit = {}) {
    var retry by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(state.request != null && state.loaded != state.request) }
    var error by remember { mutableStateOf("") }
    val resultFocus = remember { FocusRequester() }
    val scopeFocus = remember { FocusRequester() } // 当前选中的那个音源
    val listFocus = remember { FocusRequester() } // 整片结果，落到最上面那一项
    val nextFocus = remember { FocusRequester() } // 没搜到或出错时的下一步按钮
    val inputFocus = remember { FocusRequester() }
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val request = state.request
    val result = state.results.takeIf { state.loaded == request && request != null }
    val results = result?.tracks.orEmpty()
    fun submit(text: String = state.query, source: TvSearchSource = state.source) {
        val term = text.trim()
        if (term.isEmpty()) return
        state.query = term
        state.source = source
        error = ""
        state.focused = 0
        state.loaded = null
        state.request = TvSearchRequest(term, source)
        retry++
    }
    fun clear() {
        state.query = ""
        state.request = null
        state.loaded = null
        state.focused = 0
        error = ""
        busy = false
        runCatching { inputFocus.requestFocus() }
    }
    // 搜的时候焦点停在音源上，有结果再落下去；这期间用户自己走开了就不抢回来
    var waiting by remember { mutableStateOf(request != null) }
    var scopeFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos {}
        if (request == null) runCatching { inputFocus.requestFocus() }
        else if (state.loaded != request) runCatching { scopeFocus.requestFocus() }
    }
    LaunchedEffect(retry) {
        if (retry == 0) return@LaunchedEffect
        waiting = true
        withFrameNanos {}
        runCatching { scopeFocus.requestFocus() }
    }
    LaunchedEffect(nas, request, retry) {
        if (request == null || request == state.loaded) return@LaunchedEffect
        busy = true
        error = ""
        try {
            val online = request.source == TvSearchSource.Online
            state.artistsOnline.reset()
            state.albumsOnline.reset()
            val (matches, artists, albums) = withContext(Dispatchers.IO) {
                coroutineScope {
                    // 歌、歌手、专辑一起问；歌手、专辑没回应只是少了那一排，不算搜失败
                    fun shelf(kind: String) = async { if (online) try { nas.onlineShelves(kind, request.text) } catch (e: CancellationException) { throw e } catch (e: Exception) { null } else null }
                    val artists = shelf("artist")
                    val albums = shelf("album")
                    val songs = nas.search(request.text, online)
                    Triple(songs, artists.await(), albums.await())
                }
            }
            // 回到主线程再改界面状态
            artists?.let(state.artistsOnline::add)
            albums?.let(state.albumsOnline::add)
            state.results = matches
            state.loaded = request
            state.recent = (listOf(request) + state.recent.filterNot { it == request }).take(6)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (!e.handedOver(revoked)) error = e.tvMessage(if (request.source == TvSearchSource.Online) "暂时无法搜索在线音源" else "暂时无法搜索曲库")
        } finally { busy = false }
    }
    val collections = remember(request, results) {
        if (request?.source != TvSearchSource.Library) emptyList() else searchCollections(request.text, results)
    }
    val artists = collections.filter { it.source == "artist" }
    val albums = collections.filter { it.source == "album" }
    // 在线那边也先列歌手和专辑，点开和曲库的一样是一张歌单
    val singersOnline = state.artistsOnline.items.takeIf { request?.source == TvSearchSource.Online }.orEmpty()
    val albumsOnline = state.albumsOnline.items.takeIf { request?.source == TvSearchSource.Online }.orEmpty()
    var moreFocused by remember { mutableStateOf("") }
    var fresh by remember(request) { mutableStateOf<Pair<String, Int>?>(null) }
    val freshFocus = remember { FocusRequester() }
    LaunchedEffect(fresh) { if (fresh != null) { withFrameNanos {}; freshFocus.take() } }
    fun more(shelves: OnlineShelves) {
        val r = request ?: return
        if (shelves.busy || !shelves.more) return
        shelves.busy = true
        scope.launch {
            try {
                val page = withContext(Dispatchers.IO) { nas.onlineShelves(shelves.kind, r.text, shelves.page + 1) }
                val at = shelves.items.size
                val waitingHere = moreFocused == shelves.kind
                shelves.add(page)
                // 还停在「加载更多」上，就落到新来的第一张；没有新的，这张卡片又要没了，就落到最后一张
                if (waitingHere) fresh = shelves.kind to (if (shelves.items.size > at) at else at - 1)
            }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (e is TvHttpError && e.status == 401) revoked() else shelves.more = false }
            finally { shelves.busy = false }
        }
    }
    // Songs come after the full-width rows (a heading and a row for each kind, and the songs heading).
    val lead = (if (artists.isNotEmpty() || singersOnline.isNotEmpty()) 2 else 0) + (if (albums.isNotEmpty() || albumsOnline.isNotEmpty()) 2 else 0) + 1
    val landing = remember(request, retry, results) { state.focused.coerceIn(0, (results.size - 1).coerceAtLeast(0)) }
    val nothing = result != null && results.isEmpty() && singersOnline.isEmpty() && albumsOnline.isEmpty()
    LaunchedEffect(request, retry, result) {
        if (result == null || nothing || !waiting) return@LaunchedEffect
        waiting = false
        grid.scrollToItem(if (landing == 0) 0 else lead + landing)
        withFrameNanos {}
        // 前面有歌手、专辑时第一首还在屏幕外，拿不到焦点
        runCatching { (if (landing == 0) listFocus else resultFocus).requestFocus() }
    }
    LaunchedEffect(request, retry, nothing, error) {
        if (!waiting || !nothing && error.isEmpty()) return@LaunchedEffect
        waiting = false
        withFrameNanos {}
        runCatching { nextFocus.requestFocus() }
    }
    val gap = if (short) 8.dp else 12.dp
    val canScrollTop by remember { derivedStateOf { grid.firstVisibleItemIndex >= 3 } }
    BackHandler(canScrollTop) {
        scope.launch {
            grid.smoothScrollToTop()
            withFrameNanos {}
            runCatching { inputFocus.requestFocus() }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = gutter), verticalArrangement = Arrangement.spacedBy(gap)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TvInput(state.query, { state.query = it.take(100) }, "歌名、歌手、专辑",
                    Modifier.focusRequester(inputFocus).focusProperties { down = scopeFocus },
                    glyph = TvGlyph.Search, ime = ImeAction.Search) { submit() }
            }
            if (state.query.isNotEmpty()) GlyphButton("清空搜索", TvGlyph.Close, Modifier.focusProperties { down = scopeFocus }) { clear() }
        }
        // 在哪里找：单独一行放在搜索框下面，从搜索框往下、从结果往上都先到这里
        Row(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.onFocusChanged { if (scopeFocused && !it.hasFocus) waiting = false; scopeFocused = it.hasFocus },
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TvSearchSource.entries.forEach { source ->
                    TvButton(
                        source.label,
                        Modifier
                            .then(if (source == state.source) Modifier.focusRequester(scopeFocus) else Modifier)
                            .focusProperties { up = inputFocus },
                        selected = source == state.source,
                        glyph = if (source == TvSearchSource.Library) TvGlyph.Library else TvGlyph.Globe,
                    ) {
                        // 有字就直接去搜，没按输入法上的搜索也一样
                        if (state.query.isBlank()) state.source = source
                        else if (source != state.source || !busy) submit(source = source)
                    }
                }
            }
            val typed = state.query.trim()
            if (typed.isNotEmpty() && typed != request?.text) FitText(handText("选一个，按确认搜「$typed」", "点一个，搜「$typed」"), color = Muted, fontSize = 14.sp)
        }
        // 在线歌行尾的下载键：能下时才出现，按下后键上写这首到了哪一步
        var acquire by remember { mutableStateOf<TvAcquire?>(null) }
        var acquirePoll by remember { mutableStateOf(0) }
        val missed = remember { mutableStateMapOf<String, Boolean>() } // 没加进队列的，键上写「重试」
        val hasOnline = results.any { it.id <= 0 } || singersOnline.isNotEmpty() || albumsOnline.isNotEmpty()
        LaunchedEffect(nas, hasOnline, acquirePoll) {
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
                        delay(2_000)
                        continue
                    }
                    return@LaunchedEffect
                }
                if (acquire?.tasks?.any { it.active } != true) return@LaunchedEffect
                delay(3_000)
            }
        }
        fun taskOf(t: NasTrack): TvAcquireTask? = acquire?.tasks?.let { tasks ->
            tasks.firstOrNull { t.online.isNotBlank() && it.key == t.online }
                ?: tasks.firstOrNull { it.title.equals(t.title, true) && it.artist.equals(t.artist, true) }
        }
        fun download(t: NasTrack) {
            val task = taskOf(t)
            if (task != null && task.status != "failed") return
            missed.remove(t.online)
            scope.launch {
                try {
                    val (_, a) = withContext(Dispatchers.IO) { nas.enqueueAcquire(t) }
                    acquire = a
                    acquirePoll++
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { if (e is TvHttpError && e.status == 401) revoked() else missed[t.online] = true }
            }
        }
        // 长按一首：收藏、加入歌单、转存到曲库
        var acting by remember { mutableStateOf<NasTrack?>(null) }
        acting?.let { t -> TvSongActions(nas, t, onDismiss = { acting = null }, changed = changed) }
        // 长按在线歌手/专辑卡片：打开、直接播放全部、或全部转存到曲库（与单曲行为对齐）
        var actingShelf by remember { mutableStateOf<OnlineShelf?>(null) }
        actingShelf?.let { shelf ->
            TvOnlineShelfActions(
                nas = nas,
                shelf = shelf,
                canAcquire = acquire?.let { it.on && it.ready } == true,
                onOpen = { actingShelf = null; open(shelf.collection) },
                onPlay = { tracks -> actingShelf = null; playInOrder(tracks, 0) },
                onAcquired = { a -> acquire = a; acquirePoll++ },
                onDismiss = { actingShelf = null },
            )
        }
        val padPx = with(androidx.compose.ui.platform.LocalDensity.current) { 8.dp.toPx() }
        when {
            request == null -> SearchLanding(state.recent) { submit(it.text, it.source) }
            error.isNotEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(error, color = Accent, fontSize = 16.sp)
                TvButton("再搜一次", Modifier.hang().focusRequester(nextFocus), primary = true) { submit(request.text, request.source) }
            }
            busy || result == null -> Text("正在${if (request.source == TvSearchSource.Online) "在线音源" else "曲库"}里找「${request.text}」…", color = Muted, fontSize = 16.sp)
            nothing -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (request.source == TvSearchSource.Library) "曲库里没有找到「${request.text}」" else "在线音源也没有找到「${request.text}」", color = Ink, fontSize = 20.sp)
                if (request.source == TvSearchSource.Library) TvButton("去在线音源找", Modifier.hang().focusRequester(nextFocus), primary = true) { submit(request.text, TvSearchSource.Online) }
            }
            // 从最上面一排往上，不管在左列还是右列都回到音源那一行
            else -> Box(Modifier.focusRequester(listFocus).focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Up) scopeFocus.requestFocus() } }.focusGroup()) {
            TvAnchorScrolling(keepInViewOnly = true, paddingPx = padPx, dock = LocalDock.current) {
            val hint = handText("点开看歌曲与下载 · 菜单键快捷播放或全部转存", "点开看歌曲与下载 · 长按快捷播放或全部转存")
            LazyVerticalGrid(GridCells.Fixed(if (LocalCarFrame.current?.slim == true) 1 else 2), Modifier.fillMaxSize().focusRequester(LocalDock.current.list).focusRestorer(), state = grid,
                contentPadding = dockPadding(vertical = 4.dp, horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (shelves in listOf(state.artistsOnline, state.albumsOnline)) {
                    val shown = if (shelves.kind == "artist") singersOnline else albumsOnline
                    if (shown.isEmpty()) continue
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "head") {
                        SearchHeading(
                            if (shelves.kind == "artist") "歌手" else "专辑",
                            listOfNotNull(
                                if (shelves.total > 0) "共 ${shelves.total} ${if (shelves.kind == "artist") "位" else "张"}" else null,
                                hint,
                            ).joinToString(" · "),
                        )
                    }
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "shelf_row") {
                        TvAnchorScrolling(keepInViewOnly = true, paddingPx = padPx) {
                            LazyRow(Modifier.focusBleed(), horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 9.dp, horizontal = FocusBleed)) {
                                keyedItemsIndexed(shown, key = { _, it -> "o/${it.list}" }) { i, it ->
                                    OnlineShelfCard(nas, it, short, if (fresh == shelves.kind to i) Modifier.focusRequester(freshFocus) else Modifier, hold = { actingShelf = it }) { open(it.collection) }
                                }
                                if (shelves.more) item(key = "o/${shelves.kind}/more") { MoreCard(short, shelves.busy, { on -> if (on) moreFocused = shelves.kind else if (moreFocused == shelves.kind) moreFocused = "" }) { more(shelves) } }
                            }
                        }
                    }
                }
                if (artists.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "head") { SearchHeading("歌手") }
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "shelf_row") {
                        TvAnchorScrolling(keepInViewOnly = true, paddingPx = padPx) {
                            LazyRow(Modifier.focusBleed(), horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 9.dp, horizontal = FocusBleed)) {
                                keyedItems(artists, key = { "a/${it.name}" }) { SearchCollection(nas, it, round = true, short = short) { open(it) } }
                            }
                        }
                    }
                }
                if (albums.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "head") { SearchHeading("专辑") }
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "shelf_row") {
                        TvAnchorScrolling(keepInViewOnly = true, paddingPx = padPx) {
                            LazyRow(Modifier.focusBleed(), horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 9.dp, horizontal = FocusBleed)) {
                                keyedItems(albums, key = { "b/${it.id}" }) { SearchCollection(nas, it, round = false, short = short) { open(it) } }
                            }
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }, contentType = "head") {
                    val count = if (results.size == 50 && request.source == TvSearchSource.Library) "50+" else results.size.toString()
                    val unavailable = result.unavailable
                    SearchHeading("歌曲  $count", if (unavailable.isNotEmpty()) "${unavailable.joinToString("、", transform = { tvSourceName(it) })}这次没有回应" else "")
                }
                keyedItemsIndexed(
                    results,
                    key = { index, track -> "${track.online}/${track.id}/$index" },
                    contentType = { _, _ -> "search_hit" },
                ) { index, track ->
                    val canGet = track.id <= 0 && acquire?.let { it.on && it.ready } == true
                    val task = if (track.id <= 0) taskOf(track) else null
                    val key = when {
                        missed[track.online] == true -> "重试"
                        task != null -> task.label
                        canGet -> ""
                        else -> null
                    }
                    SearchHit(nas, track, Modifier.then(if (index == landing) Modifier.focusRequester(resultFocus) else Modifier)
                        .onFocusChanged { if (it.isFocused) state.focused = index }, hold = { acting = track },
                        download = key, onDownload = { download(track) }) {
                        if (!track.restricted) { state.focused = index; playOne(track) }
                    }
                }
            }
            }
            }
        }
    }
}

@Composable
private fun SearchHeading(title: String, note: String = "") {
    Row(Modifier.padding(top = 6.dp, bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        if (note.isNotEmpty()) Text(note, color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun SearchLanding(recent: List<TvSearchRequest>, again: (TvSearchRequest) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("先在曲库里找，没有的再选「在线音源」", color = Muted, fontSize = 15.sp)
        if (recent.isNotEmpty()) {
            Text("最近搜过", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            LazyRow(Modifier.hang().focusBleed(), horizontalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(horizontal = FocusBleed)) {
                keyedItems(recent, key = { "${it.source}/${it.text}" }) { entry ->
                    TvButton(
                        label = "${entry.text.take(16)}${if (entry.source == TvSearchSource.Online) " · 在线" else ""}",
                        glyph = TvGlyph.Search,
                    ) { again(entry) }
                }
            }
        }
    }
}

@Composable
private fun SearchCollection(nas: NasConnection, item: Collection, round: Boolean, short: Boolean, open: () -> Unit) {
    val bitmap = rememberArtwork(nas, item.cover)
    val (focused, light) = rememberFocusLight()
    val side = if (short) 84.dp else 112.dp
    val artShape = if (round) CircleShape else RoundedCornerShape(10.dp)
    Surface(onClick = open, modifier = Modifier.tapToClick(onClick = open).width(side + 12.dp).onFocusChanged { light(it.isFocused) },
        shape = ClickableSurfaceDefaults.shape(OpenShape),
        colors = clearSurfaceColors(),
        border = clearSurfaceBorder(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .99f)) {
        Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(side).coverFocus(focused, artShape).clip(artShape)) {
                FerryCover(item.title, bitmap, Modifier.fillMaxSize(), radius = 0)
            }
            FitText(item.title, color = if (focused) Ink else Ink.copy(alpha = .90f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
            if (!round && item.artist.isNotBlank()) FitText(item.artist, color = Muted, fontSize = 11.sp)
        }
    }
}

private fun searchCollections(query: String, tracks: List<NasTrack>): List<Collection> {
    fun String.normalized() = lowercase().filterNot(Char::isWhitespace)
    val term = query.normalized()
    val artists = tracks.flatMap { t -> singers(t.artist)
        .filter { it.normalized().contains(term) }.map { Collection(it, "artist", name = it, cover = t.cover) } }
        .distinctBy { it.title.normalized() }.take(3)
    val albums = tracks.filter { it.albumId.isNotBlank() && it.album.normalized().contains(term) }
        .distinctBy { it.albumId }.take(4).map { Collection(it.album, "album", it.albumId, artist = it.artist, cover = it.cover) }
    return artists + albums
}

/** 自己加的音乐服务器的名字，最近一次从 NAS 读到的；读到新的，用到它的地方跟着重画。 */
internal var tvLabels: Map<String, String> by mutableStateOf(emptyMap())

/** 搜到的歌都画封面；出自哪家在右侧用来源图标加名字标出。 */
@Composable
private fun ResultArtwork(nas: NasConnection, track: NasTrack, modifier: Modifier) {
    FerryCover(track.title, rememberSongArt(nas, track.cover, track.title, track.artist, track.album), modifier, radius = 8)
}

@Composable
private fun SearchHit(nas: NasConnection, track: NasTrack, modifier: Modifier, hold: () -> Unit,
                      download: String? = null, onDownload: () -> Unit = {}, open: () -> Unit) {
    val narrow = LocalCarFrame.current?.narrow == true
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            FerryTile(modifier.weight(1f), quiet = true, onLongClick = hold, onClick = open) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    ResultArtwork(nas, track, Modifier.size(36.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        FitText(track.title + if (track.also.isBlank()) "" else "（${track.also}）", color = Ink.copy(alpha = if (track.restricted) .68f else 1f), fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        FitText(listOf(track.artist.ifBlank { "没有歌手信息" }, track.album, if (track.dead.isNotEmpty()) "放不了" else if (track.restricted) "要会员" else track.note)
                            .filter { it.isNotBlank() }.joinToString(" · "), color = Muted, fontSize = 12.sp)
                    }
                    MvTag(track.id)
                    // 曲库和在线分开搜：曲库结果不用再标，在线歌写出自哪家
                    TrackOrigin(track, Modifier.widthIn(max = if (narrow) 76.dp else 150.dp), mixed = false)
                    if (!narrow && track.duration > 0) Text(clock(track.duration), color = Muted, fontSize = 12.sp)
                    StageIcon(if (track.restricted) TvGlyph.Lock else TvGlyph.Play, Modifier.size(14.dp), if (track.restricted) Accent else Teal)
                }
            }
            // 转存到曲库 + 更多操作（遥控器往右一按直达，或直接按菜单键）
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
                label = "更多操作",
                glyph = TvGlyph.More,
                tint = Ink.copy(alpha = 0.72f),
                onClick = hold,
            )
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(0.75.dp).background(Color.White.copy(alpha = .07f)))
    }
}

/** 在线搜到的歌手、专辑卡片：点开进列表，长按可直接播放或整张转存到曲库。 */
@Composable
private fun OnlineShelfCard(nas: NasConnection, shelf: OnlineShelf, short: Boolean, modifier: Modifier = Modifier, hold: () -> Unit, open: () -> Unit) {
    val bitmap = rememberArtwork(nas, shelf.cover)
    val (focused, light) = rememberFocusLight()
    val side = if (short) 84.dp else 112.dp
    val artist = shelf.kind == "artist"
    val artShape = if (artist) CircleShape else RoundedCornerShape(10.dp)
    Surface(onClick = open, onLongClick = hold, modifier = modifier.tapToClick(onLongClick = hold, onClick = open).onMenuKey(hold).width(side + 12.dp).onFocusChanged { light(it.isFocused) },
        shape = ClickableSurfaceDefaults.shape(OpenShape),
        colors = clearSurfaceColors(),
        border = clearSurfaceBorder(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .99f)) {
        Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(side).coverFocus(focused, artShape).clip(artShape)) {
                FerryCover(shelf.name, bitmap, Modifier.fillMaxSize(), radius = 0)
            }
            FitText(shelf.name, color = if (focused) Ink else Ink.copy(alpha = .90f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
            if (!artist && shelf.artist.isNotBlank()) FitText(shelf.artist, color = Muted, fontSize = 11.sp)
            val year = if (shelf.released > 0) java.util.Calendar.getInstance().apply { timeInMillis = shelf.released }.get(java.util.Calendar.YEAR).toString() else ""
            SourceTag(shelf.source, shelf.origin, size = 13.dp, text = 11.sp)
            val facts = listOf(if (shelf.songs > 0) "${shelf.songs} 首" else "", if (artist) "" else year).filter { it.isNotBlank() }.joinToString("  ")
            if (facts.isNotEmpty()) FitText(facts, color = Muted, fontSize = 11.sp)
        }
    }
}

/** 长按在线歌手/专辑卡片弹出的快捷操作：打开列表、直接播放全部、整张转存到曲库。 */
@Composable
private fun TvOnlineShelfActions(
    nas: NasConnection,
    shelf: OnlineShelf,
    canAcquire: Boolean,
    onOpen: () -> Unit,
    onPlay: (List<NasTrack>) -> Unit,
    onAcquired: (TvAcquire) -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) { CarScaled {
        val first = remember { FocusRequester() }
        val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf(false) }
        var said by remember { mutableStateOf("") }
        LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
        GlassScrim(onDismiss) {
            val shape = RoundedCornerShape(24.dp)
            Column(
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth(panelPart(.50f))
                    .glass(shape).carPanel()
                    .padding(horizontal = 26.dp, vertical = 22.dp).carScroll(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    FitText(shelf.name, color = Ink, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                    FitText(
                        listOf(
                            if (shelf.kind == "artist") "在线歌手" else "在线专辑",
                            shelf.artist.takeIf { shelf.kind != "artist" }.orEmpty(),
                            tvSourceName(shelf.source, shelf.origin),
                            if (shelf.songs > 0) "${shelf.songs} 首" else "",
                        ).filter { it.isNotBlank() }.joinToString(" · "),
                        color = Muted,
                        fontSize = 13.5.sp,
                    )
                }
                FerryTile(Modifier.fillMaxWidth().focusRequester(first), enabled = !busy, onClick = onOpen) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 11.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        StageIcon(TvGlyph.Queue, Modifier.size(18.dp), Ink)
                        FitText("打开歌曲列表", Modifier.weight(1f), color = Ink, fontSize = 17.sp)
                    }
                }
                FerryTile(Modifier.fillMaxWidth(), enabled = !busy, onClick = {
                    busy = true; said = ""
                    scope.launch {
                        try {
                            val tracks = withContext(Dispatchers.IO) { nas.listeningQueue(shelf.collection).tracks }
                            if (tracks.isEmpty()) said = "里面没有可播放的歌曲" else onPlay(tracks)
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { said = e.tvMessage("暂时取不到歌曲") }
                        finally { busy = false }
                    }
                }) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 11.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        StageIcon(TvGlyph.Play, Modifier.size(18.dp), Ink)
                        FitText("直接播放全部", Modifier.weight(1f), color = Ink, fontSize = 17.sp)
                    }
                }
                if (canAcquire) {
                    FerryTile(Modifier.fillMaxWidth(), enabled = !busy, onClick = {
                        busy = true; said = ""
                        scope.launch {
                            try {
                                val tracks = withContext(Dispatchers.IO) { nas.listeningQueue(shelf.collection).tracks }
                                val online = tracks.filter { it.id <= 0 }
                                if (online.isEmpty()) {
                                    said = "里面没有可转存的在线歌曲"
                                } else {
                                    val result = runInterruptible(Dispatchers.IO) { nas.enqueueAcquireBatch(online) }
                                    onAcquired(result.overview)
                                    said = result.message
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { said = e.tvMessage("暂时无法转存") }
                            finally { busy = false }
                        }
                    }) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 11.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            StageIcon(TvGlyph.Download, Modifier.size(18.dp), Teal)
                            FitText("全部转存到曲库", Modifier.weight(1f), color = Ink, fontSize = 17.sp)
                        }
                    }
                }
                FerryTile(Modifier.fillMaxWidth(), onClick = onDismiss) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 11.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        StageIcon(TvGlyph.Close, Modifier.size(18.dp), Ink)
                        FitText("关闭", Modifier.weight(1f), color = Ink, fontSize = 17.sp)
                    }
                }
                if (said.isNotBlank() || busy) Text(if (busy) "正在处理…" else said, color = if (busy) Muted else Ink, fontSize = 14.sp)
            }
        }
    } }
}

/** 一排最后的「加载更多」：按下接着要下一页，和网页的加载更多一样。 */
@Composable
private fun MoreCard(short: Boolean, busy: Boolean, onFocus: (Boolean) -> Unit, load: () -> Unit) {
    val side = if (short) 84.dp else 112.dp
    val (focused, light) = rememberFocusLight()
    Surface(onClick = load, modifier = Modifier.tapToClick(onClick = load).width(side + 12.dp).onFocusChanged { light(it.isFocused); onFocus(it.isFocused) },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = clearSurfaceColors(),
        border = clearSurfaceBorder(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .99f)) {
        Box(Modifier.padding(6.dp).height(side), contentAlignment = Alignment.Center) {
            Box(Modifier.height(36.dp).lightMark(focused).padding(horizontal = 11.dp), contentAlignment = Alignment.Center) {
                Text(if (busy) "正在加载…" else "加载更多", color = if (focused) Ink else Ink.copy(alpha = .74f), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            }
        }
    }
}
