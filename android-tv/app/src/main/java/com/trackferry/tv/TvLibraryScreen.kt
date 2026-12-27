package com.trackferry.tv

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

internal enum class TvSection { Home, Folders, Search, Charts, Mine }

/** The three ways in on the home page. The tile plays at once; 更多 opens the page with 换一批. */
internal enum class Discover(val title: String, val note: String, val source: String) {
    Picks("随便听听", "曲库里随手挑的十二首，每位歌手一首", ""),
    Albums("随机专辑", "从曲库里随手翻出的专辑", "album"),
    Artists("随机歌手", "今天听听谁", "artist"),
}

internal class TvBrowseState {
    var shelf by mutableStateOf<Shelf?>(null)
    var section by mutableStateOf(TvSection.Home)
    var discover by mutableStateOf<Discover?>(null)
    var collection by mutableStateOf<Collection?>(null)
    var tracks by mutableStateOf<List<NasTrack>?>(null)
    var listening by mutableStateOf<ListeningQueue?>(null)
    val search = TvSearchState()
    val charts = TvChartsState()
    val folders = TvFoldersState()
    var batch by mutableLongStateOf(Random.nextLong(1, Long.MAX_VALUE))
    var shelfBatch = 0L
    var listRevision by mutableIntStateOf(0)
    var loadedListRevision = 0
    fun listsChanged() { listRevision++ }
    var focus = CatalogFocus()
    var discoverFocus = 0
    var trackFocus = 0
    /** Where the home page was scrolled to, kept while another page is open. */
    var homeIndex = 0
    var homeOffset = 0
    /** Which album and which singer the entries put on next; they move on with every press. */
    var albumTurn by mutableIntStateOf(0)
    var artistTurn by mutableIntStateOf(0)

    /** 首页最下方「全部歌曲」：只留当前这一页 50 首，翻页才换。 */
    var allSort by mutableStateOf("added")
    var allPage by mutableIntStateOf(1)
    var allSongs by mutableStateOf<TrackCatalog?>(null)
    var allSortLoaded = ""

    /** 当前聚焦内容驱动的整屏染色来源（封面、种子或主题色）。 */
    var spotCover by mutableStateOf("")
    var spotSeed by mutableStateOf("")
    var spotColor by mutableStateOf<Color?>(null)

    fun spotlight(cover: String = "", seed: String = "", color: Color? = null) {
        spotCover = cover
        spotSeed = seed
        spotColor = color
    }

    /** 车机盖在首页上的页，最上面的在最后。电视上总是空的。 */
    var carPages by mutableStateOf(emptyList<CarPage>())
    /** 下次打开设置要直接落在车机的哪一行。 */
    var spot by mutableStateOf<CarSpot?>(null)
    /** 「车里的歌」滚到哪了。 */
    var carIndex = 0
    var carOffset = 0

    fun closeCollection() {
        collection = null
        tracks = null
        listening = null
    }

    fun entries(kind: Discover) = shelf?.collections.orEmpty().filter { it.source == kind.source }
    fun nextOf(kind: Discover): Collection? {
        val list = entries(kind)
        if (list.isEmpty()) return null
        return list[(if (kind == Discover.Albums) albumTurn else artistTurn) % list.size]
    }
}

internal data class CatalogFocus(val rail: String = "now", val index: Int = 0)

@Composable
internal fun TvLibraryScreen(
    nas: NasConnection,
    state: TvBrowseState,
    start: (List<NasTrack>, Int, Boolean, Boolean, ListeningQueue?, Long) -> Boolean,
    player: Player,
    now: () -> Unit,
    reconnect: () -> Unit,
    revoked: () -> Unit,
    follow: () -> Unit = {},
) {
    var refresh by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val selected = state.collection
    val section = state.section
    val discover = state.discover
    val carPage = state.carPages.lastOrNull()
    val atHome = selected == null && discover == null && carPage == null && section == TvSection.Home
    val navFocus = remember { FocusRequester() }
    fun land(to: TvSection) {
        if (section == to && selected == null && discover == null && carPage == null) return
        state.spot = null
        state.closeCollection()
        state.carPages = emptyList()
        state.discover = null
        state.section = to
        state.spotlight()
        if (to == TvSection.Home) { state.focus = CatalogFocus(); state.homeIndex = 0; state.homeOffset = 0 }
        error = ""
    }
    // Only an artist, an album, the favourites or a playlist is a list of its own; anything
    // else (one song, today's picks) goes on with the library at random, on every output alike.
    fun play(tracks: List<NasTrack>, index: Int, fullscreen: Boolean = true, drift: Boolean = false, listening: ListeningQueue? = null, position: Long = 0) {
        if (!start(tracks, index, fullscreen, drift, listening, position)) error = if (tracks.size > MAX_QUEUE) "队列超过 ${MAX_QUEUE} 首，请选一个较短的列表" else "无法开始播放，请重试"
    }
    fun open(item: Collection) {
        state.trackFocus = 0
        state.tracks = null
        state.listening = null
        state.collection = item
    }
    fun playList(item: Collection, tag: String) {
        if (starting != null) return
        starting = tag
        error = ""
        scope.launch {
            try {
                val queue = withContext(Dispatchers.IO) { nas.listeningQueue(item) }
                if (queue.tracks.isEmpty()) error = "「${item.title}」里没有能放的歌" else play(queue.tracks, queue.resumeIndex.coerceAtLeast(0), listening = queue, position = queue.resumePosition.takeIf { queue.resumeIndex >= 0 } ?: 0)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (!e.handedOver(revoked)) error = e.tvMessage("暂时放不了「${item.title}」") }
            finally { starting = null }
        }
    }
    fun playEntry(kind: Discover) {
        val shelf = state.shelf ?: return
        if (kind == Discover.Picks) { if (shelf.picks.isNotEmpty()) play(shelf.picks, 0, drift = true); return }
        val next = state.nextOf(kind) ?: return
        if (kind == Discover.Albums) state.albumTurn++ else state.artistTurn++
        playList(next, kind.name)
    }
    fun openCar(page: CarPage) {
        if (page == CarPage.Songs) { state.carIndex = 0; state.carOffset = 0 }
        state.carPages = state.carPages.filter { it != page } + page
    }
    fun closeCar() { state.carPages = state.carPages.dropLast(1) }
    fun playInCar(tracks: List<NasTrack>, index: Int, listening: ListeningQueue?, position: Long) = play(tracks, index, listening = listening, position = position)
    fun openKeep() { state.carPages = listOf(CarPage.Keep) }
    // 车机没网：上面一行字说明，首页改列存在本机的歌；连上后自己恢复
    val offline = carOffline()
    val wasOffline = remember { booleanArrayOf(offline) }
    LaunchedEffect(offline) {
        if (offline == wasOffline[0]) return@LaunchedEffect
        wasOffline[0] = offline
        error = ""
        if (!offline && (state.shelf == null || selected != null && state.tracks == null)) refresh++
    }
    val batch = state.batch
    val revision = state.listRevision
    LaunchedEffect(nas, selected, section, refresh, batch, revision) {
        error = ""
        busy = false
        if (if (selected != null) state.tracks != null else state.shelf != null && state.shelfBatch == batch && state.loadedListRevision == revision) return@LaunchedEffect
        if (selected == null && CarMode.on.value && CarNet.offline.value) return@LaunchedEffect
        busy = true
        try {
            if (selected != null) {
                val queue = withContext(Dispatchers.IO) { nas.listeningQueue(selected) }
                state.listening = queue
                state.tracks = queue.tracks
            }
            else {
                state.shelf = withContext(Dispatchers.IO) { nas.shelf(batch) }
                state.shelfBatch = batch
                state.loadedListRevision = revision
                state.albumTurn = 0
                state.artistTurn = 0
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (!e.handedOver(revoked) && (selected != null || section != TvSection.Search)) error = e.tvMessage("读不到曲库，请检查服务器连接")
        } finally { busy = false }
    }
    BackHandler(!atHome) {
        when {
            selected != null -> state.closeCollection()
            discover != null -> state.discover = null
            carPage != null -> state.carPages = state.carPages.dropLast(1)
            else -> land(TvSection.Home)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val car = LocalCarFrame.current
        val gutter = gutterOf(maxWidth, .048f, car)
        val short = maxHeight < 450.dp
        val innerEnd = maxWidth - gutter
        val art = rememberArtwork(nas, selected?.cover.orEmpty(), large = true)
        LibraryAmbientBackdrop(nas, player, state, selected, section, art)
        val context = LocalContext.current
        if (car != null) LaunchedEffect(Unit) { KeepAlerts.watch(context.applicationContext) }
        val fresh by KeepAlerts.hint.collectAsState()
        val hint = fresh.takeIf { car != null && !offline && atHome }
        // 导航右边空着多宽，存歌的提醒只用这一块
        var navEnd by remember { mutableIntStateOf(0) }
        val head = remember { arrayOfNulls<LayoutCoordinates>(1) }
        Column(Modifier.fillMaxSize()) {
            Box(if (car == null) Modifier else Modifier.onPlaced { head[0] = it }, contentAlignment = Alignment.CenterEnd) {
            Row(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = if (short) 9.dp else 14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                if (car?.slim != true) FerryBrand()
                // 焦点请求器跟着当前页签走；从内容往上进来先落在当前页签，不按位置就近跳到别的页签
                fun at(tab: TvSection) = if (section == tab) Modifier.focusRequester(navFocus) else Modifier
                Row(Modifier.then(if (car == null) Modifier else Modifier.onGloballyPositioned { nav -> head[0]?.let { navEnd = it.localPositionOf(nav, Offset(nav.size.width.toFloat(), 0f)).x.toInt() } })
                    .then(if (car?.slim == true) Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()) else Modifier)
                    .focusProperties { onEnter = { if (requestedFocusDirection == FocusDirection.Up) navFocus.requestFocus() } }.focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(if (short) 4.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    StageNav("首页", TvGlyph.Home, at(TvSection.Home), selected = section == TvSection.Home) { land(TvSection.Home) }
                    if (state.shelf?.foldersEnabled == true && state.shelf?.foldersAvailable == true) {
                        StageNav("文件夹", TvGlyph.Folder, at(TvSection.Folders), selected = section == TvSection.Folders) { land(TvSection.Folders) }
                    }
                    StageNav("搜索", TvGlyph.Search, at(TvSection.Search), selected = section == TvSection.Search) { land(TvSection.Search) }
                    StageNav("榜单", TvGlyph.Chart, at(TvSection.Charts), selected = section == TvSection.Charts) { land(TvSection.Charts) }
                    StageNav("跟随", TvGlyph.Speaker, onClick = follow)
                    StageNav("设置", TvGlyph.Settings, at(TvSection.Mine), selected = section == TvSection.Mine) { land(TvSection.Mine) }
                }
                // 提醒占着时钟的位置。时钟仍在原处排版，导航不会跟着挪
                if (hint == null) StageClock()
                else Box(Modifier.widthIn(min = if (car?.slim == true) TouchMin else 0.dp).alpha(0f).clearAndSetSemantics { }) { StageClock() }
            }
            if (car != null) CarKeepHint(hint, innerEnd - with(LocalDensity.current) { navEnd.toDp() },
                Modifier.padding(end = gutter), left = { if (atHome) navFocus.take() }, open = ::openKeep)
            }
            // 矮屏上车机的几页把这句并进页头，省出一行给列表
            val merged = short && selected == null && discover == null && (carPage != null || section == TvSection.Home && state.shelf == null)
            if (offline && !merged) CarOfflineLine(gutter, if (!atHome || state.shelf == null) "" else "看存下的歌") { openCar(CarPage.Songs) }
            if (error.isNotBlank()) {
                Row(Modifier.padding(horizontal = gutter, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(error, color = Accent, fontSize = 15.sp)
                    // 按下后这个键就没了，先把焦点放回导航；读到以后各页会自己接过去
                    TvButton("重试") { navFocus.take(); error = ""; refresh++ }
                }
            }
            // 列表铺到屏幕底，到胶囊上沿淡完；首页没有胶囊，不用让。设置页整个停在胶囊上面，不用淡
            val settings = selected == null && discover == null && carPage == null && section == TvSection.Mine
            val dock = remember { DockRoom() }
            Box(Modifier.weight(1f).fillMaxWidth()) {
            CompositionLocalProvider(LocalDock provides dock) { BoxWithConstraints(Modifier.fillMaxSize().then(if (settings) Modifier else Modifier.dockClear(dock))) {
                when {
                    selected != null -> TrackBrowser(nas, player, selected, state, busy, art, gutter) { tracks, index, at -> play(tracks, index, listening = state.listening, position = at) }
                    discover != null -> DiscoverPage(nas, state, discover, busy, starting, gutter, short, player,
                        play = { tracks, index -> play(tracks, index, drift = discover == Discover.Picks) }, playEntry = { playEntry(discover) }, open = ::open,
                        shuffle = { if (!busy) state.batch = Random.nextLong(1, Long.MAX_VALUE) }, back = { state.discover = null })
                    section == TvSection.Folders -> TvFoldersScreen(
                        nas = nas,
                        state = state.folders,
                        gutter = gutter,
                        short = short,
                        revoked = revoked,
                        onPlayFolderQueue = { q, idx, pos -> play(q.tracks, idx, listening = q, position = pos) },
                        onExitToHome = { land(TvSection.Home) },
                        changed = state::listsChanged,
                    )
                    section == TvSection.Search -> TvSearchScreen(nas, state.search, gutter, short, revoked, ::open,
                        playOne = { play(listOf(it), 0, drift = true) }, playInOrder = { list, i -> play(list, i) },
                        changed = state::listsChanged)
                    section == TvSection.Charts -> TvChartsScreen(nas, player, state.charts, gutter, short, revoked,
                        play = { list, i -> play(list, i) },
                        look = { text -> state.search.lookOnline(text); land(TvSection.Search) },
                        saved = state::listsChanged)
                    carPage == CarPage.Keep -> CarKeepScreen(nas, state.shelf, busy, gutter, short, songs = { openCar(CarPage.Songs) }, clean = { land(TvSection.Mine); state.spot = CarSpot.Space }, back = ::closeCar)
                    carPage == CarPage.Songs || offline && atHome && state.shelf == null -> CarSongs(nas, player, state, gutter, short, now, ::playInCar, ::openCar, if (carPage == null) null else ::closeCar)
                    carPage != null -> CarGroup(nas, player, carPage, gutter, short, ::playInCar, ::closeCar)
                    section == TvSection.Mine -> Box(Modifier.aboveDock(dock)) { TvMineScreen(nas, state.shelf, busy, gutter, short, ::open, reconnect, state.spot, { state.spot = null }) { openKeep(); state.spot = CarSpot.Keep } }
                    else -> Catalog(nas, state, gutter, short, maxHeight, busy, starting, player, now, navFocus,
                        playEntry = ::playEntry, more = { state.discoverFocus = 0; state.discover = it }, open = ::open,
                        startPicks = { playEntry(Discover.Picks) }, playPick = { i -> state.shelf?.picks?.let { play(it, i, drift = true) } },
                        search = { land(TvSection.Search) }, playSongs = { list, i -> play(list, i) },
                        playRandom = { playList(Collection("曲库随机播放", "library_random"), "library_random") })
                }
            } }
            if (!atHome) NowCapsule(player, nas, gutter, dock, Modifier.align(Alignment.BottomCenter), now)
            if (car != null) CarPickHost(Modifier.align(Alignment.BottomCenter).aboveDock(dock).padding(bottom = 12.dp))
            }
        }
    }
}

@Composable
private fun LibraryAmbientBackdrop(
    nas: NasConnection,
    player: Player,
    state: TvBrowseState,
    selected: Collection?,
    section: TvSection,
    selectedArt: android.graphics.Bitmap?,
) {
    // 焦点染色防抖（180ms）：遥控器快速翻卡片时不解码、不切色；停稳后仅切换全分辨率双色光晕，
    // 不反复对焦点封面跑 3 轮 CPU 模糊与旋转大图淡入淡出，切卡顺滑且零掉帧。
    var spotCover by remember { mutableStateOf(state.spotCover) }
    var spotSeed by remember { mutableStateOf(state.spotSeed) }
    var spotColor by remember { mutableStateOf(state.spotColor) }
    val rawCover = state.spotCover
    val rawSeed = state.spotSeed
    val rawColor = state.spotColor
    LaunchedEffect(rawCover, rawSeed, rawColor) {
        delay(180)
        spotCover = rawCover
        spotSeed = rawSeed
        spotColor = rawColor
    }

    val sectionTone = when (section) {
        TvSection.Home -> Color(0xFF4F87A6)
        TvSection.Folders -> Color(0xFFB87A4A)
        TvSection.Search -> Color(0xFF6B5BA8)
        TvSection.Charts -> Color(0xFFC05E68)
        TvSection.Mine -> Color(0xFF477D7B)
    }
    val spotArt = rememberArtwork(nas, if (selected == null && section == TvSection.Home) spotCover else "", large = false)
    val heard = rememberPlayback(player, withItems = false)
    RetryMotion(heard.mediaId, heard.itemIndex)
    val playingArt = rememberSongArt(nas, heard.cover, heard.title, heard.artist, heard.album, large = false, quick = false)
    // 柔光模糊底层只跟歌单详情或正在播放的歌走，避免首页切卡时频繁重算 64×64 模糊图
    val coverBackdrop = when {
        selected != null -> selectedArt ?: playingArt
        else -> playingArt
    }
    val tone = remember(coverBackdrop, spotArt, selected, section, spotSeed, spotColor, heard.album) {
        when {
            selected != null -> coverTone(coverBackdrop, selected.title)
            section == TvSection.Home && spotArt != null -> coverTone(spotArt, spotSeed.ifBlank { "曲库" })
            section == TvSection.Home && spotColor != null -> enrichStageTone(spotColor!!)
            section == TvSection.Home && spotSeed.isNotBlank() -> coverTone(null, spotSeed)
            coverBackdrop != null -> coverTone(coverBackdrop, heard.album.ifBlank { section.name })
            else -> enrichStageTone(sectionTone)
        }
    }
    AmbientStage(coverBackdrop, tone, heard.playing, focus = Offset(.24f, .42f))
}

// ——— Home ———

/**
 * The home page reads like a stage: what plays (or an invitation to start) fills the top, large; the
 * ways in, the playlists and today's picks follow below and come up as the focus moves down.
 */
@Composable
private fun Catalog(
    nas: NasConnection, state: TvBrowseState, gutter: Dp, short: Boolean, height: Dp, busy: Boolean, starting: String?,
    player: Player, now: () -> Unit, navFocus: FocusRequester,
    playEntry: (Discover) -> Unit, more: (Discover) -> Unit, open: (Collection) -> Unit, startPicks: () -> Unit,
    playPick: (Int) -> Unit, search: () -> Unit, playSongs: (List<NasTrack>, Int) -> Unit,
    playRandom: () -> Unit,
) {
    val shelf = state.shelf
    val picks = shelf?.picks.orEmpty()
    val collections = shelf?.collections.orEmpty()
    val lists = collections.filter { it.source == "favorites" } + collections.filter { it.source == "playlist" }
    val nowFocus = remember { FocusRequester() }
    val entryFocus = remember { Discover.entries.associateWith { FocusRequester() } }
    val listFocus = remember { FocusRequester() }
    val pickFocus = remember { FocusRequester() }
    val target = remember { state.focus }
    val column = rememberLazyListState(state.homeIndex, state.homeOffset)
    val firstSong = remember { FocusRequester() }
    val songFocus = remember { FocusRequester() }
    var requested by remember { mutableStateOf(state.allSongs != null) }
    var pageFailure by remember { mutableStateOf("") }
    var pageRetry by remember { mutableIntStateOf(0) }
    var loadingPage by remember { mutableStateOf(false) }
    // 标题首次出现才读第一页。之后由页面持有请求，页尾翻页不依赖标题是否可见。
    LaunchedEffect(nas, requested, state.allSort, state.allPage, pageRetry) {
        if (!requested) return@LaunchedEffect
        val shown = state.allSongs
        val page = state.allPage
        val sort = state.allSort
        pageFailure = ""
        if (shown?.page == page && sort == state.allSortLoaded) return@LaunchedEffect
        loadingPage = true
        try {
            val result = withContext(Dispatchers.IO) { nas.allTracks(page, sort) }
            state.allSongs = result
            state.allSortLoaded = sort
            if (shown != null && result.items.isNotEmpty()) {
                withFrameNanos {}
                // hero、发现、歌单、可选的随手挑，随后是全部歌曲标题。
                column.scrollToItem(if (picks.isEmpty()) 3 else 4)
                withFrameNanos {}
                firstSong.take()
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { pageFailure = e.tvMessage("读不到全部歌曲") }
        finally { loadingPage = false }
    }
    DisposableEffect(Unit) { onDispose { state.homeIndex = column.firstVisibleItemIndex; state.homeOffset = column.firstVisibleItemScrollOffset } }
    val touching = carTouching()
    LaunchedEffect(shelf != null) {
        withFrameNanos {}
        val to = when {
            shelf == null -> navFocus
            target.rail == "list" && lists.isNotEmpty() -> listFocus
            target.rail == "song" && state.allSongs != null -> songFocus
            target.rail == "pick" && picks.isNotEmpty() -> pickFocus
            target.rail.startsWith("entry:") -> entryFocus[runCatching { Discover.valueOf(target.rail.removePrefix("entry:")) }.getOrNull()]
            else -> nowFocus
        } ?: nowFocus
        if (!to.take() && !touching) { column.scrollToItem(0); withFrameNanos {}; focusFirst(nowFocus, navFocus) }
    }
    // 首屏给「主卡 + 发现行」留足呼吸余量，且 top padding >= verticalPadPx，首屏内左右/上下切换垂直滚动严格为 0，绝不抖屏。
    // 「发现」与「我的歌单」严格共用同一卡片净高（shelfCardHeight）与圆角（14.dp），保持品牌视觉秩序。
    val car = LocalCarFrame.current
    val slim = car?.slim == true
    val hero = if (car == null) (height * if (short) .55f else .56f).coerceAtLeast(216.dp)
        else (height * if (car.tall) .3f else .62f).coerceIn(if (short) 216.dp else 240.dp, 330.dp)
    val shelfCardHeight = if (short) 96.dp else 116.dp
    val heading = if (short) 15.sp else 19.sp
    val sectionGap = if (short) 14.dp else 20.dp
    val density = androidx.compose.ui.platform.LocalDensity.current
    val verticalPadPx = with(density) { 8.dp.toPx() }
    val gutterPx = with(density) { gutter.toPx() }
    val navScope = rememberCoroutineScope()
    var heroHasFocus by remember { mutableStateOf(false) }
    var discoverHasFocus by remember { mutableStateOf(false) }
    val canScrollTop by remember {
        derivedStateOf { column.firstVisibleItemIndex >= 2 || column.firstVisibleItemScrollOffset > 260 }
    }
    // 首页「全部歌曲」和「随手挑」同样支持菜单键或行尾 ⋯ 弹出收藏/加歌单
    var actingSong by remember { mutableStateOf<NasTrack?>(null) }
    actingSong?.let { t -> TvSongActions(nas, t, onDismiss = { actingSong = null }, changed = state::listsChanged) }
    fun scrollToTop() {
        navScope.launch {
            column.smoothScrollToTop()
            withFrameNanos {}
            runCatching { nowFocus.requestFocus() }
        }
    }
    BackHandler(canScrollTop, onBack = ::scrollToTop)

    TvAnchorScrolling(keepInViewOnly = true, paddingPx = verticalPadPx) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = column,
            contentPadding = PaddingValues(top = 12.dp, bottom = 44.dp),
        ) {
            item("hero") {
                HomeHero(
                    player, nas, picks, short,
                    Modifier.fillMaxWidth().padding(bottom = sectionGap).height(hero).padding(horizontal = gutter)
                        .onFocusChanged { st ->
                            // 仅在从外部（下方）进入主区时顺滑归顶，主区内部左右切换绝不触发、零抖动
                            val entering = st.hasFocus && !heroHasFocus
                            heroHasFocus = st.hasFocus
                            if (entering && (column.firstVisibleItemIndex > 0 || column.firstVisibleItemScrollOffset > 0)) {
                                navScope.launch { column.animateScrollToItem(0) }
                            }
                        },
                    nowFocus,
                    onFocus = { state.focus = CatalogFocus("now"); state.spotlight() },
                    open = now, startPicks = startPicks, search = search,
                )
            }
            item("discover") {
                Column(
                    Modifier.padding(horizontal = gutter).padding(bottom = sectionGap)
                        .onFocusChanged { st ->
                            // 仅在从下方歌单行按上键回到「发现」行时把首屏一并归顶，行内左右切换绝不触发
                            val entering = st.hasFocus && !discoverHasFocus
                            discoverHasFocus = st.hasFocus
                            if (entering && (column.firstVisibleItemIndex > 0 || column.firstVisibleItemScrollOffset > 0)) {
                                navScope.launch { column.animateScrollToItem(0) }
                            }
                        },
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ShelfHeading("发现", handText("按确认键就放，往右到「更多」看全部", "点一下就放，点「更多」看全部"), heading)
                    Row(Modifier.fillMaxWidth().then(if (slim) Modifier.horizontalScroll(rememberScrollState()) else Modifier).height(shelfCardHeight), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Discover.entries.forEach { kind ->
                            val next = state.nextOf(kind)
                            val covers = when (kind) {
                                Discover.Picks -> picks.map { it.cover }
                                else -> state.entries(kind).let { all -> if (all.isEmpty()) emptyList() else List(minOf(3, all.size)) { all[(all.indexOf(next) + it) % all.size].cover } }
                            }
                            val line = when {
                                starting == kind.name -> "正在取歌…"
                                shelf == null -> if (busy) "正在读取曲库…" else "曲库暂时读不到"
                                kind == Discover.Picks -> if (picks.isEmpty()) "曲库还是空的" else "${picks.size} 首 · ${picks.take(2).joinToString("、") { it.title }}"
                                next == null -> "曲库里还没有"
                                kind == Discover.Albums -> "下一张 · ${next.title}"
                                else -> "下一位 · ${next.title}"
                            }
                            EntryTile(
                                nas, kind, line, covers,
                                enabled = shelf != null && (kind == Discover.Picks && picks.isNotEmpty() || next != null),
                                (if (slim) Modifier.width(220.dp) else Modifier.weight(1f)).fillMaxHeight(), entryFocus.getValue(kind), short,
                                onFocus = {
                                    state.focus = CatalogFocus("entry:${kind.name}")
                                    state.spotlight(cover = covers.firstOrNull { it.isNotBlank() }.orEmpty(), seed = next?.title ?: kind.title, color = entryTones[kind])
                                },
                                play = { playEntry(kind) }, more = { more(kind) },
                            )
                        }
                    }
                }
            }
            item("lists") {
                PlaylistShelf(
                    nas, lists, shelf == null && busy, short, heading, gutter, gutterPx, shelfCardHeight,
                    Modifier.fillMaxWidth().padding(bottom = sectionGap), listFocus,
                    restore = target.index.takeIf { target.rail == "list" },
                    keep = { idx ->
                        state.focus = CatalogFocus("list", idx)
                        lists.getOrNull(idx)?.let { item ->
                            state.spotlight(
                                cover = item.cover,
                                seed = item.title,
                                color = if (item.source == "favorites") Color(0xFFC45B7A) else null,
                            )
                        }
                    },
                    open = open,
                )
            }
            if (picks.isNotEmpty()) item("picks") {
                val at = target.index.takeIf { target.rail == "pick" }?.coerceIn(picks.indices) ?: 0
                val row = rememberLazyListState(initialFirstVisibleItemIndex = at)
                var picksHasFocus by remember { mutableStateOf(false) }
                Column(
                    Modifier
                        .padding(bottom = sectionGap)
                        .onFocusChanged { st ->
                            val leaving = picksHasFocus && !st.hasFocus
                            picksHasFocus = st.hasFocus
                            // 上下切离「随手挑」时自动平滑归回第 1 张，避免留在中途乱跳
                            if (leaving && (row.firstVisibleItemIndex > 0 || row.firstVisibleItemScrollOffset > 0)) {
                                navScope.launch { row.animateScrollToItem(0) }
                            }
                        },
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ShelfHeading("今天随手挑的", "${picks.size} 首 · 从哪首开始都行", heading, Modifier.padding(horizontal = gutter))
                    TvAnchorScrolling(keepInViewOnly = true, paddingPx = verticalPadPx) {
                        LazyRow(
                            Modifier.fillMaxWidth(),
                            state = row,
                            contentPadding = PaddingValues(horizontal = gutter, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            keyedItemsIndexed(picks, key = { i, t -> "${t.id}/$i" }) { i, track ->
                                PickCard(
                                    nas, track, if (short) 104.dp else 136.dp,
                                    Modifier.then(if (i == at) Modifier.focusRequester(pickFocus) else Modifier)
                                        .onMenuKey { actingSong = track }
                                        .onFocusChanged {
                                            if (it.isFocused) {
                                                state.focus = CatalogFocus("pick", i)
                                                state.spotlight(cover = track.cover, seed = track.album.ifBlank { track.title })
                                                if (i == 0 && (row.firstVisibleItemIndex > 0 || row.firstVisibleItemScrollOffset > 0)) {
                                                    navScope.launch { row.animateScrollToItem(0) }
                                                }
                                            }
                                        },
                                    hold = { actingSong = track },
                                ) { playPick(i) }
                            }
                        }
                    }
                }
            }
            allSongsRows(nas, state, gutter, heading, playSongs, playRandom, starting != null || busy || loadingPage,
                firstSong, songFocus, target.index.takeIf { target.rail == "song" } ?: -1, loadingPage, pageFailure, { requested = true }, { pageRetry++ }, scrollToTop = ::scrollToTop, onMore = { actingSong = it })
        }
    }
}

/**
 * 首页最下方「全部歌曲」：与网页同一份服务端分页，一页 50 首，遥控器往下翻到底是翻页按钮。
 * 几万首的曲库也只有这一页在内存里。
 */
private fun androidx.compose.foundation.lazy.LazyListScope.allSongsRows(
    nas: NasConnection, state: TvBrowseState, gutter: Dp, heading: androidx.compose.ui.unit.TextUnit,
    playSongs: (List<NasTrack>, Int) -> Unit,
    playRandom: () -> Unit, busy: Boolean, firstSong: FocusRequester, songFocus: FocusRequester, restore: Int, loading: Boolean, failed: String,
    request: () -> Unit, retry: () -> Unit, scrollToTop: () -> Unit, onMore: (NasTrack) -> Unit,
) {
    item("all-head") {
        LaunchedEffect(Unit) { request() }
        val data = state.allSongs
        Row(Modifier.fillMaxWidth().padding(horizontal = gutter).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ShelfHeading("全部歌曲", when {
                failed.isNotBlank() -> failed
                data == null -> "正在读取…"
                else -> "%,d 首 · 第 %d / %d 页".format(data.total, data.page, data.pages)
            }, heading, if (LocalCarFrame.current?.slim == true && failed.isBlank()) Modifier else Modifier.weight(1f))
            Row(Modifier.weight(2.5f).focusBleed().horizontalScroll(rememberScrollState()).padding(horizontal = FocusBleed), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (failed.isNotBlank()) TvButton("重试", onClick = retry)
                TvButton("最近收录", selected = state.allSort != "name", glyph = TvGlyph.Sort) { if (state.allSort == "name") { state.allSort = "added"; state.allPage = 1 } }
                TvButton("按歌名", selected = state.allSort == "name", glyph = TvGlyph.Sort) { if (state.allSort != "name") { state.allSort = "name"; state.allPage = 1 } }
                TvButton("随机播放", enabled = !busy && !data?.items.isNullOrEmpty(), glyph = TvGlyph.Shuffle, onClick = playRandom)
                TvButton("播放本页", enabled = !busy && !data?.items.isNullOrEmpty(), glyph = TvGlyph.Play) { data?.items?.let { playSongs(it, 0) } }
                if (data != null) TvBatchAction(nas, data.items, paged = true) { state.listsChanged() }
            }
        }
    }
    val data = state.allSongs ?: return
    val first = (data.page - 1) * 50
    keyedItemsIndexed(
        data.items,
        key = { i, t -> "all/${data.page}/${t.id}/$i" },
        contentType = { _, _ -> "all_song" },
    ) { i, track ->
        Box(Modifier.fillMaxWidth().padding(horizontal = gutter)) {
            TvTrackRow(nas, track, Modifier
                .then(if (i == 0) Modifier.focusRequester(firstSong) else Modifier)
                .then(if (i == restore) Modifier.focusRequester(songFocus) else Modifier)
                .onFocusChanged { if (it.isFocused) state.focus = CatalogFocus("song", i) }, index = first + i + 1, onMore = { onMore(track) }) { playSongs(data.items, i) }
        }
    }
    if (data.pages > 1 || data.items.size > 8) item("all-pager") {
        Row(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 12.dp).then(if (LocalCarFrame.current == null) Modifier else Modifier.horizontalScroll(rememberScrollState())),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            if (failed.isNotBlank()) TvButton("读取失败，重试", onClick = retry)
            if (loading) Text("正在翻页…", color = Muted, fontSize = 14.sp)
            if (data.pages > 10) TvButton("前翻 10 页", enabled = !loading && data.page > 1) { state.allPage = (data.page - 10).coerceAtLeast(1) }
            if (data.pages > 1) {
                TvButton("上一页", enabled = !loading && data.page > 1, glyph = TvGlyph.ChevronLeft) { state.allPage = data.page - 1 }
                Text("第 ${data.page} / ${data.pages} 页", color = Muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 6.dp))
                TvButton("下一页", enabled = !loading && data.page < data.pages, glyph = TvGlyph.ChevronRight) { state.allPage = data.page + 1 }
            }
            if (data.pages > 10) TvButton("后翻 10 页", enabled = !loading && data.page < data.pages) { state.allPage = (data.page + 10).coerceAtMost(data.pages) }
            TvButton("回到顶部", glyph = TvGlyph.ChevronUp, onClick = scrollToTop)
        }
    }
}

@Composable
private fun ShelfHeading(title: String, note: String, size: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, color = Ink, fontSize = size, fontWeight = FontWeight.SemiBold, letterSpacing = .5.sp)
        Text(note, Modifier.padding(bottom = 2.dp), color = Muted.copy(alpha = .8f), fontSize = 12.sp, maxLines = 1)
    }
}

/** 首页主区品牌小鱼进度条：铺满右侧全宽，时间紧贴两端，独立读取进度零父级重组。 */
@Composable
private fun HeroProgressBar(position: LongState, duration: Long, playing: Boolean, short: Boolean, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        val seconds by remember(position) { derivedStateOf { position.longValue / 1000 } }
        Text(
            clock(seconds * 1000),
            color = Ink.copy(alpha = .66f),
            fontSize = if (short) 11.5.sp else 13.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
        FishTrack(
            playing = playing,
            position = position,
            duration = duration,
            modifier = Modifier.weight(1f),
            fish = if (short) 22.dp else 27.dp,
        )
        Text(
            clock(duration),
            color = Ink.copy(alpha = .54f),
            fontSize = if (short) 11.5.sp else 13.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}

/** 首页主区三行实时同步歌词：上句 / 当前逐字扫光高亮句（扫字色随背景主色动态变化）/ 下句，零父级重组。 */
@Composable
private fun HeroLyricsStrip(
    nas: NasConnection,
    mediaId: String?,
    position: LongState,
    tone: Color,
    short: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val local = remember(mediaId) { Tracks.firstOrNull { it.id == mediaId } }
    val nasKey = remember(mediaId) { mediaRef(mediaId) }
    val nasTrack = remember(nasKey) { nasKey?.toLongOrNull() }
    var remote by remember(nasKey, nas) { mutableStateOf(nasKey?.let { nas.lyricCache.get(it) }) }
    var loading by remember(nasKey, nas) { mutableStateOf(nasKey != null && local == null && remote == null) }

    LaunchedEffect(nasKey, nas) {
        if (nasKey == null || local != null) {
            loading = false
            return@LaunchedEffect
        }
        loading = remote == null
        try {
            val fetched = withContext(Dispatchers.IO) {
                if (nasTrack != null) nas.lyrics(nasTrack) else nas.onlineLyrics(nasKey)
            }
            nas.lyricCache.put(nasKey, fetched)
            remote = fetched
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 歌词读取失败不打扰首页浏览
        } finally {
            loading = false
        }
    }

    val lines = if (local != null) remember(context, local.id) { loadLyrics(context, local) } else remote?.lines.orEmpty()
    val offset = remote?.offset ?: 0L
    val activeIdx by remember(lines, position, offset) {
        derivedStateOf {
            if (lines.isEmpty()) -1 else lineIndex(lines, position.longValue + offset)
        }
    }

    fun cleanLine(i: Int): String = lines.getOrNull(i)?.text?.lineSequence()?.firstOrNull { it.isNotBlank() }.orEmpty().trim()

    val timed = lines.firstOrNull()?.atMs?.let { it >= 0L } == true
    val activeLine = if (timed && activeIdx in lines.indices) lines[activeIdx] else null
    // 扫字高光色柔和跟随封面主色：既有鲜明的专辑氛围色，又保持高对比清晰易读
    val sungTint = remember(tone) { lerp(Color.White, enrichStageTone(tone), 0.42f) }
    val unsungTint = Color(0xFFEAF1F3).copy(alpha = 0.48f)

    val prevText: String
    val currText: String
    val nextText: String
    when {
        lines.isEmpty() -> {
            prevText = ""
            currText = if (loading) "正在载入歌词…" else "暂无歌词"
            nextText = if (loading) "" else "按封面或右侧进入沉浸播放页"
        }
        !timed -> {
            prevText = cleanLine(0)
            currText = cleanLine(1).ifBlank { prevText }
            nextText = cleanLine(2)
        }
        activeIdx < 0 -> {
            prevText = ""
            currText = cleanLine(0)
            nextText = cleanLine(1)
        }
        else -> {
            prevText = cleanLine(activeIdx - 1)
            currText = cleanLine(activeIdx)
            nextText = cleanLine(activeIdx + 1)
        }
    }

    val sideSize = if (short) 13.sp else 14.5.sp
    val mainSize = if (short) 18.sp else 21.5.sp
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (short) 3.dp else 5.dp),
    ) {
        Text(
            prevText.ifEmpty { " " },
            Modifier.fillMaxWidth(),
            color = Ink.copy(alpha = if (prevText.isEmpty()) 0f else .38f),
            fontSize = sideSize,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // 当前句按文字真实宽度居中包裹（不填满空边），扫字进度 0..1 严格贴合首字到末字
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val sweepMod = if (activeLine != null && currText.isNotEmpty()) {
                val ink = remember(sungTint, unsungTint) { HeroInk(sungTint, unsungTint) }
                Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        ink.draw(this, progressOf(lines, activeIdx, position.longValue + offset))
                    }
            } else {
                Modifier
            }
            Text(
                currText.ifEmpty { " " },
                modifier = sweepMod,
                color = if (lines.isNotEmpty()) Ink else Muted,
                fontSize = mainSize,
                fontWeight = if (lines.isNotEmpty()) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            nextText.ifEmpty { " " },
            Modifier.fillMaxWidth(),
            color = Ink.copy(alpha = if (nextText.isEmpty()) 0f else .50f),
            fontSize = sideSize,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 首页播放主区：左侧大封面，右侧顶区左对齐（歌名紧贴来源 Logo 与音质）、中区居中随色扫字三行歌词、底区全宽小鱼进度条与居中真圆播控。 */
@Composable
private fun HomeHero(player: Player, nas: NasConnection, picks: List<NasTrack>, short: Boolean, modifier: Modifier, focus: FocusRequester,
                     onFocus: () -> Unit, open: () -> Unit, startPicks: () -> Unit, search: () -> Unit) {
    val playback = rememberPlayback(player, withItems = false)
    val position = rememberPosition(player, playback, 50)
    val active = playback.mediaId != null
    val nasKey = remember(playback.mediaId) { mediaRef(playback.mediaId) }
    val onlineKey = remember(nasKey) { nasKey?.takeIf { it.toLongOrNull() == null } }
    var tech by remember(nasKey, nas) { mutableStateOf(nasKey?.let { nas.techCache.get(it) }) }
    LaunchedEffect(nasKey, nas) {
        if (nasKey == null) { tech = null; return@LaunchedEffect }
        nas.techCache.get(nasKey)?.let { cached ->
            tech = cached
            if (cached.known || nasKey.toLongOrNull() != null) return@LaunchedEffect
        }
        repeat(4) {
            try {
                val fetched = withContext(Dispatchers.IO) { nas.tech(nasKey) }
                nas.techCache.put(nasKey, fetched)
                tech = fetched
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
            if (tech?.known == true || nasKey.toLongOrNull() != null) return@LaunchedEffect
            delay(4_000)
        }
    }
    val bitmap = rememberSongArt(nas, playback.cover, playback.title, playback.artist, playback.album, large = true, quick = false)
    val seed = playback.album.ifBlank { playback.title.ifBlank { "TrackFerry" } }
    val tone = remember(bitmap, seed) { coverTone(bitmap, seed) }
    val playing = playback.wantsPlay && playback.state != Player.STATE_ENDED
    BoxWithConstraints(modifier) {
        val car = LocalCarFrame.current
        val slim = car?.slim == true
        val side = (maxHeight * .92f).coerceAtMost(maxWidth * .30f)
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(if (short) 24.dp else 38.dp), verticalAlignment = Alignment.CenterVertically) {
            val (focused, light) = rememberFocusLight()
            val breath = rememberBreath(playback.playing)
            val heroShape = RoundedCornerShape(16.dp)
            Surface(onClick = if (active) open else startPicks, enabled = active || picks.isNotEmpty(),
                modifier = Modifier.tapToClick(enabled = active || picks.isNotEmpty(), onClick = if (active) open else startPicks).size(side)
                    .graphicsLayer { val b = breath.floatValue; scaleX = b; scaleY = b }
                    .coverFocus(focused, heroShape, scaleTarget = 1.03f)
                    .focusRequester(focus).onFocusChanged { light(it.isFocused); if (it.isFocused) onFocus() },
                shape = ClickableSurfaceDefaults.shape(heroShape),
                colors = clearSurfaceColors(),
                border = clearSurfaceBorder(),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .99f),
                glow = ClickableSurfaceDefaults.glow()) {
                Box(Modifier.fillMaxSize()) {
                    if (active) GlowCover(seed, bitmap, tone, Modifier.fillMaxSize(), radius = 16)
                    else PickMosaic(nas, picks, Modifier.fillMaxSize())
                    if (focused) Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.62f)))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                            StageIcon(if (active) TvGlyph.Lyrics else TvGlyph.Play, Modifier.size(12.dp), Ink.copy(alpha = 0.90f))
                            Text(if (active) "进入播放页" else "随便听听", color = Ink.copy(alpha = 0.92f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            if (active) {
                // 解析来源 Logo 与真实音质徽标（与播放页保持完全一致）
                val stored = tech
                val quality = stored?.takeIf { it.label.isNotBlank() }
                val from = playedFrom(onlineKey, playback.source, playback.origin, stored)

                Column(
                    Modifier.weight(1f).fillMaxHeight(),
                ) {
                    // 1. 顶区：歌名贴左，来源真 Logo 与音质徽标紧贴歌名右侧同行展示；下方左对齐歌手·专辑
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FitText(
                                playback.title,
                                Modifier.weight(1f, fill = false),
                                color = Ink,
                                fontFamily = FontFamily.SansSerif,
                                fontSize = if (short) 24.sp else 30.sp,
                                lineHeight = if (short) 28.sp else 35.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-.4).sp,
                            )
                            from?.let {
                                SourceTag(
                                    it.source,
                                    it.origin,
                                    modifier = Modifier.widthIn(max = if (short) 130.dp else 175.dp),
                                    size = if (short) 15.dp else 17.dp,
                                    text = if (short) 11.5.sp else 13.sp,
                                    color = Ink.copy(alpha = .76f),
                                    brand = it.brand,
                                    label = it.label,
                                )
                            }
                            quality?.let { q ->
                                val badgeShape = RoundedCornerShape(6.dp)
                                Text(
                                    q.shown,
                                    Modifier
                                        .clip(badgeShape)
                                        .border(1.dp, Ink.copy(alpha = .24f), badgeShape)
                                        .padding(horizontal = 6.dp, vertical = 1.5.dp),
                                    color = when (q.tier) { "hires", "lossless" -> Accent; else -> Ink.copy(alpha = .74f) },
                                    fontSize = if (short) 10.5.sp else 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        val meta = listOf(playback.artist, playback.album).filter { it.isNotBlank() }.joinToString("  ·  ")
                        if (meta.isNotEmpty()) {
                            FitText(
                                meta,
                                color = Ink.copy(alpha = .60f),
                                fontSize = if (short) 12.sp else 13.5.sp,
                            )
                        }
                        Box(
                            Modifier
                                .padding(top = if (short) 4.dp else 6.dp)
                                .fillMaxWidth(.62f)
                                .height(1.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        0f to Color.White.copy(alpha = 0.16f),
                                        0.65f to Color.White.copy(alpha = 0.05f),
                                        1f to Color.Transparent,
                                    ),
                                ),
                        )
                    }

                    // 2. 中区：弹性居中承载三行随背景主色精准扫字歌词，与左上歌曲信息拉开空间与光影层次
                    Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = if (short) 2.dp else 4.dp), contentAlignment = Alignment.Center) {
                        HeroLyricsStrip(nas, playback.mediaId, position, tone, short, Modifier.fillMaxWidth())
                    }

                    // 3. 底区：全宽品牌小鱼进度条 + 左右对称播控行（左：播放状态，中：居中真圆三联媒体键，右：无框进入播放页）
                    Column(verticalArrangement = Arrangement.spacedBy(if (short) 4.dp else 8.dp)) {
                        HeroProgressBar(position, playback.duration, playback.playing, short, Modifier.fillMaxWidth())
                        Box(Modifier.fillMaxWidth()) {
                            Row(
                                Modifier.align(Alignment.CenterStart),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                BassDot(Modifier.size(10.dp), playback.playing)
                                if (!slim) Text(
                                    when {
                                        playback.failed -> "播放出错"
                                        playback.state == Player.STATE_BUFFERING -> "缓冲中"
                                        playback.playing -> "正在播放"
                                        playback.state == Player.STATE_ENDED -> "已播完"
                                        else -> "已暂停"
                                    },
                                    color = Ink.copy(alpha = .66f),
                                    fontSize = if (short) 11.5.sp else 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                            Row(
                                Modifier.align(Alignment.Center),
                                horizontalArrangement = Arrangement.spacedBy(if (car?.narrow == true) 6.dp else if (short) 14.dp else 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GlyphButton(
                                    label = "上一首",
                                    glyph = TvGlyph.Previous,
                                    size = if (short) 40.dp else 44.dp,
                                    enabled = playback.items.isNotEmpty() || !playback.mediaId.isNullOrBlank(),
                                ) { TvOrder.previous(player) }
                                GlyphButton(
                                    label = if (playing) "暂停" else "播放",
                                    glyph = if (playing) TvGlyph.Pause else TvGlyph.Play,
                                    size = if (short) 48.dp else 54.dp,
                                    main = true,
                                ) {
                                    player.togglePlayback(playback, car != null)
                                }
                                GlyphButton(
                                    label = "下一首",
                                    glyph = TvGlyph.Next,
                                    size = if (short) 40.dp else 44.dp,
                                    enabled = player.hasNextMediaItem() || player.mediaItemCount > 1,
                                ) { TvOrder.next(player) }
                            }
                            Box(Modifier.align(Alignment.CenterEnd)) {
                                if (slim) GlyphButton("进入播放页", TvGlyph.Lyrics, onClick = open)
                                else TvButton("进入播放页", glyph = TvGlyph.Lyrics, trailing = "›", onClick = open)
                            }
                        }
                    }
                }
            } else {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                    Text("TRACKFERRY · 你的曲库", color = Accent, fontSize = if (short) 12.sp else 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp)
                    FitText(
                        "今晚，听点什么？",
                        Modifier.padding(top = 8.dp),
                        color = Ink,
                        fontFamily = FontFamily.SansSerif,
                        fontSize = if (short) 28.sp else 38.sp,
                        lineHeight = if (short) 34.sp else 44.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-.5).sp,
                    )
                    FitText(
                        handText("按一下封面，随手挑十二首；或直接搜索想听的歌", "点一下封面，随手挑十二首；或直接搜索想听的歌"),
                        Modifier.padding(top = 6.dp).widthIn(max = 580.dp),
                        color = Ink.copy(alpha = .68f),
                        fontSize = if (short) 13.5.sp else 16.sp,
                    )
                    val heroLook = if (short) ButtonLook.Plain else ButtonLook.Large
                    Row(Modifier.padding(top = if (short) 14.dp else 18.dp).hang(heroLook), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TvButton("随便听听", glyph = TvGlyph.Play, primary = true, enabled = picks.isNotEmpty(), look = heroLook, onClick = startPicks)
                        TvButton("搜索", glyph = TvGlyph.Search, look = heroLook, onClick = search)
                    }
                }
            }
        }
    }
}

/** Four of today's picks as one cover, while nothing plays. */
@Composable
private fun PickMosaic(nas: NasConnection, picks: List<NasTrack>, modifier: Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.clip(shape)) {
        for (r in 0..1) Row(Modifier.weight(1f)) {
            for (c in 0..1) {
                val track = picks.getOrNull(r * 2 + c)
                val bitmap = rememberSongArt(nas, track?.cover.orEmpty(), track?.title.orEmpty(), track?.artist.orEmpty(), track?.album.orEmpty())
                FerryCover(track?.title ?: "TrackFerry ${r * 2 + c}", bitmap, Modifier.weight(1f).fillMaxHeight(), radius = 0)
            }
        }
    }
}

/** One of today's picks: its cover, and the song below it. */
@Composable
private fun PickCard(nas: NasConnection, track: NasTrack, side: Dp, modifier: Modifier, hold: () -> Unit, play: () -> Unit) {
    val car = LocalCarFrame.current != null
    val bitmap = rememberSongArt(nas, track.cover, track.title, track.artist, track.album)
    val (focused, light) = rememberFocusLight()
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.width(side).tapToClick(enabled = car, onLongClick = hold, onClick = play), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(onClick = play, modifier = modifier.tapToClick(enabled = !car, onClick = play).size(side).coverFocus(focused, shape).onFocusChanged { light(it.isFocused) },
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = clearSurfaceColors(),
            border = clearSurfaceBorder(),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .98f)) {
            Box(Modifier.fillMaxSize()) {
                FerryCover(track.title, bitmap, Modifier.fillMaxSize(), radius = 14)
                if (focused) Box(Modifier.align(Alignment.Center).size(side * .32f)
                    .clip(CircleShape)
                    .background(Color(0xA80B1218)), contentAlignment = Alignment.Center) {
                    StageIcon(TvGlyph.Play, Modifier.size(side * .13f))
                }
            }
        }
        Column {
            FitText(track.title, color = if (focused) Ink else Ink.copy(alpha = .88f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (track.artist.isNotBlank()) FitText(track.artist, color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable private fun Spacer(height: Dp) = Box(Modifier.height(height))

/** 停在哪个入口上，背景就往哪个颜色走。 */
private val entryTones = mapOf(Discover.Picks to Color(0xFF5FA8B4), Discover.Albums to Color(0xFFD08C6C), Discover.Artists to Color(0xFF9A86C8))

/** 封面往左淡出，融进背景。 */
private val EntryFade = Brush.horizontalGradient(0f to Color.Transparent, .2f to Color.Black.copy(alpha = .16f), .7f to Color.Black.copy(alpha = .9f), 1f to Color.Black)

/**
 * One way in, straight on the stage: the next cover sits at the right and fades out towards the
 * words, with no card behind it; OK plays at once. 更多 is its own narrow button right beside it, one press of → away:
 * a long press on a remote repeats OK, so the page it opened took the release as a click.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun EntryTile(nas: NasConnection, kind: Discover, line: String, covers: List<String>, enabled: Boolean, modifier: Modifier,
                      focus: FocusRequester, short: Boolean, onFocus: () -> Unit, play: () -> Unit, more: () -> Unit) {
    val (focused, light) = rememberFocusLight()
    val (moreFocused, moreLight) = rememberFocusLight()
    val near = animateFloatAsState(if (focused) 1.06f else 1f, tween(500), label = "entry cover")
    val lead = covers.firstOrNull { it.isNotBlank() }
    val bitmap = rememberArtwork(nas, lead.orEmpty(), large = false)

    // 左侧播放、右侧「更多」是两个独立可聚焦的按钮，下面垫着同一张往左淡出的封面。
    Box(modifier) {
        if (lead != null) {
            Box(
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.6f)
                    .graphicsLayer {
                        shape = RoundedCornerShape(14.dp); clip = true
                        alpha = if (enabled) 1f else .5f
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                    .drawWithContent {
                        drawContent()
                        drawRect(Brush.horizontalGradient(0f to Color.Transparent, .6f to Color.Transparent, 1f to Color.Black.copy(alpha = .5f)))
                        drawRect(EntryFade, blendMode = BlendMode.DstIn)
                    },
            ) {
                FerryCover(lead, bitmap, Modifier.fillMaxSize().graphicsLayer {
                    scaleX = near.value; scaleY = near.value; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.7f, .5f)
                }, radius = 0)
            }
        }

        Row(Modifier.fillMaxSize()) {
            Surface(
                onClick = play,
                enabled = enabled,
                modifier = Modifier
                    .tapToClick(enabled = enabled, onClick = play)
                    .weight(1f)
                    .fillMaxHeight()
                    .focusRequester(focus)
                    .onFocusChanged { light(it.isFocused); if (it.isFocused) onFocus() }
                    .lightMark(focused, axis = LightAxis.Beside, enabled = enabled),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
                colors = clearSurfaceColors(),
                border = clearSurfaceBorder(),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .99f),
            ) {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = if (short) 14.dp else 18.dp, vertical = if (short) 10.dp else 14.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(kind.title, color = Ink, fontFamily = FontFamily.SansSerif, fontSize = if (short) 19.sp else 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    FitText(
                        if (focused && enabled) "按确认键播放" else line,
                        Modifier.padding(top = 4.dp),
                        color = if (focused && enabled) Ink else Ink.copy(alpha = .72f),
                        fontSize = if (short) 11.sp else 13.sp,
                        fontWeight = if (focused) FontWeight.Medium else FontWeight.Normal,
                    )
                }
            }

            Surface(
                onClick = more,
                enabled = enabled,
                modifier = Modifier
                    .tapToClick(enabled = enabled, onClick = more)
                    .width(if (short) 48.dp else 54.dp)
                    .fillMaxHeight()
                    .onFocusChanged { moreLight(it.isFocused); if (it.isFocused) onFocus() }
                    .lightMark(moreFocused, enabled = enabled, inset = 8.dp),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
                colors = clearSurfaceColors(),
                border = clearSurfaceBorder(),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .98f),
            ) {
                val moreInk = Ink.copy(alpha = if (moreFocused) 1f else .8f)
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("›", color = moreInk, fontSize = if (short) 20.sp else 24.sp, fontWeight = FontWeight.Light)
                    Text("更多", color = moreInk, fontSize = if (short) 10.sp else 11.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

private val playlistFallbacks = listOf(R.drawable.tv_playlist_1, R.drawable.tv_playlist_2, R.drawable.tv_playlist_3, R.drawable.tv_playlist_4)

/**
 * 我的歌单 for any number of lists: up to four fill the row as wide cards, more go into a row that
 * shows a part of the next card so it reads as one to scroll.
 */
@Composable
private fun PlaylistShelf(nas: NasConnection, lists: List<Collection>, loading: Boolean, short: Boolean, heading: androidx.compose.ui.unit.TextUnit,
                          gutter: Dp, gutterPx: Float, cardHeight: Dp, modifier: Modifier,
                          focus: FocusRequester, restore: Int?, keep: (Int) -> Unit, open: (Collection) -> Unit) {
    val playlists = lists.count { it.source == "playlist" }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        ShelfHeading("我的歌单", if (playlists > 0) "$playlists 个歌单 · 收藏排在最前" else "收藏排在最前", heading, Modifier.padding(horizontal = gutter))
        if (lists.isEmpty()) {
            Text(if (loading) "正在读取…" else "暂无内容", Modifier.padding(horizontal = gutter, vertical = 6.dp), color = Muted, fontSize = 14.sp)
            return@Column
        }
        BoxWithConstraints(Modifier.fillMaxWidth().height(cardHeight + 16.dp)) {
            val gap = if (short) 10.dp else 14.dp
            val at = restore?.coerceIn(lists.indices) ?: 0
            val innerWidth = maxWidth - gutter * 2
            val half = innerWidth * .5f
            val car = LocalCarFrame.current
            if (lists.size <= 4 && car?.slim != true) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = gutter, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    lists.forEachIndexed { i, item ->
                        ListCard(
                            nas, item, i, wide = true, short = short,
                            modifier = Modifier.weight(1f).fillMaxHeight().widthIn(max = half)
                                .then(if (i == at) Modifier.focusRequester(focus) else Modifier)
                                .onFocusChanged { if (it.isFocused) keep(i) },
                        ) { open(item) }
                    }
                    if (lists.size == 1) Box(
                        Modifier.weight(1.3f).fillMaxHeight().padding(16.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text("在手机或网页新建歌单后，会显示在这里。", color = Muted, fontSize = 14.sp)
                    }
                }
            } else {
                val row = rememberLazyListState(initialFirstVisibleItemIndex = at)
                val rowScope = rememberCoroutineScope()
                var listsHasFocus by remember { mutableStateOf(false) }
                val width = ((innerWidth - gap * 5) / 5.4f).let { if (car == null) it else it.coerceIn(cardHeight, cardHeight * 1.5f) }
                TvAnchorScrolling(keepInViewOnly = true, paddingPx = 8f) {
                    LazyRow(
                        Modifier.fillMaxSize().onFocusChanged { st ->
                            val leaving = listsHasFocus && !st.hasFocus
                            listsHasFocus = st.hasFocus
                            if (leaving && (row.firstVisibleItemIndex > 0 || row.firstVisibleItemScrollOffset > 0)) {
                                rowScope.launch { row.animateScrollToItem(0) }
                            }
                        },
                        state = row,
                        contentPadding = PaddingValues(horizontal = gutter, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        keyedItemsIndexed(lists, key = { _, it -> "${it.source}/${it.id}" }) { i, item ->
                            ListCard(
                                nas, item, i, wide = false, short = short,
                                modifier = Modifier.width(width).fillMaxHeight()
                                    .then(if (i == at) Modifier.focusRequester(focus) else Modifier)
                                    .onFocusChanged {
                                        if (it.isFocused) {
                                            keep(i)
                                            if (i == 0 && (row.firstVisibleItemIndex > 0 || row.firstVisibleItemScrollOffset > 0)) {
                                                rowScope.launch { row.animateScrollToItem(0) }
                                            }
                                        }
                                    },
                            ) { open(item) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ListCard(nas: NasConnection, item: Collection, index: Int, wide: Boolean, short: Boolean, modifier: Modifier, open: () -> Unit) {
    val favorite = item.source == "favorites"
    val bitmap = rememberArtwork(nas, item.cover)
    val count = if (item.count > 0) "${item.count} 首" else ""
    val (focused, light) = rememberFocusLight()
    val shape = RoundedCornerShape(if (wide) 10.dp else 14.dp)
    @Composable
    fun Art(modifier: Modifier) {
        if (favorite) Box(modifier, contentAlignment = Alignment.Center) {
            FavoriteBackdrop(Modifier.fillMaxSize())
            FavoriteHeart(Modifier.fillMaxSize(.52f))
        } else ListArt(item, bitmap, index, modifier)
    }
    val title = if (favorite) "我喜欢的音乐" else item.title
    val note = count.ifBlank { if (favorite) "还没有收藏" else "" }
    Surface(
        onClick = open,
        modifier = modifier
            .tapToClick(onClick = open)
            .onFocusChanged { light(it.isFocused) }
            .then(if (wide) Modifier else Modifier.coverFocus(focused, shape)),
        shape = ClickableSurfaceDefaults.shape(if (wide) OpenShape else shape),
        colors = clearSurfaceColors(),
        border = clearSurfaceBorder(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .98f),
    ) {
        // 少的时候横着排：图是图，字直接写在背景上，不再套一层底
        if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Art(Modifier.fillMaxHeight().aspectRatio(1f).coverFocus(focused, shape).clip(shape))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FitText(title, color = if (focused) Ink else Ink.copy(alpha = .88f), fontSize = if (short) 15.sp else 18.sp, fontWeight = FontWeight.SemiBold)
                if (note.isNotEmpty()) Text(note, color = if (focused) Ink.copy(alpha = .85f) else Muted, fontSize = 13.sp)
            }
        } else Box(Modifier.fillMaxSize().clip(shape)) {
            Art(Modifier.fillMaxSize())
            val base = remember(bitmap, item.title) { lerp(Color(0xFF1D2937), coverTone(bitmap, item.title), .21f) }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .45f to Color.Transparent, 1f to base.copy(alpha = .96f))))
            Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 9.dp, vertical = 7.dp)) {
                FitText(title, color = Ink, fontSize = if (short) 12.sp else 14.sp, fontWeight = FontWeight.SemiBold)
                if (note.isNotEmpty()) Text(note, color = Ink.copy(alpha = if (focused) .90f else .70f), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun ListArt(item: Collection, bitmap: android.graphics.Bitmap?, index: Int, modifier: Modifier) {
    if (bitmap == null && item.source == "playlist") Image(painterResource(playlistFallbacks[index % playlistFallbacks.size]), null, modifier,
        contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
    else FerryCover(item.title, bitmap, modifier, radius = 0)
}

// ——— 更多: the page behind an entry, with 换一批 ———

@Composable
private fun DiscoverPage(
    nas: NasConnection, state: TvBrowseState, kind: Discover, busy: Boolean, starting: String?, gutter: Dp, short: Boolean, player: Player,
    play: (List<NasTrack>, Int) -> Unit, playEntry: () -> Unit, open: (Collection) -> Unit, shuffle: () -> Unit, back: () -> Unit,
) {
    val shelf = state.shelf
    val picks = shelf?.picks.orEmpty()
    val items = state.entries(kind)
    val first = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val restore = remember(shelf) { state.discoverFocus.coerceIn(0, maxOf(0, (if (kind == Discover.Picks) picks.size else items.size) - 1)) }
    val current = rememberPlayback(player, withItems = false)
    val grid = rememberLazyGridState()
    var actingPick by remember { mutableStateOf<NasTrack?>(null) }
    actingPick?.let { t -> TvSongActions(nas, t, onDismiss = { actingPick = null }, changed = state::listsChanged) }
    // 换了一批以后焦点还留在「换一批」上，不满意可以接着换
    var shuffled by remember { mutableStateOf(false) }
    LaunchedEffect(shelf) {
        withFrameNanos {}
        if (shuffled) { shuffled = false; grid.scrollToItem(0) }
        else if (shelf == null || (if (kind == Discover.Picks) picks.isEmpty() else items.isEmpty())) playFocus.take()
        else { grid.scrollToItem(restore); withFrameNanos {}; focusFirst(first, playFocus) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = gutter), verticalArrangement = Arrangement.spacedBy(if (short) 8.dp else 14.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(kind.title, color = Ink, fontFamily = FontFamily.SansSerif, fontSize = if (short) 26.sp else 34.sp, fontWeight = FontWeight.SemiBold)
                Text(if (busy && shelf == null) "正在换…" else kind.note, color = Muted, fontSize = 14.sp)
            }
            CarTools(12.dp) {
            TvButton(
                when (kind) { Discover.Picks -> "全部播放"; Discover.Albums -> if (starting == kind.name) "正在取歌…" else "随机放一张"; Discover.Artists -> if (starting == kind.name) "正在取歌…" else "随机放一位" },
                Modifier.focusRequester(playFocus),
                enabled = shelf != null && starting == null && (if (kind == Discover.Picks) picks.isNotEmpty() else items.isNotEmpty()),
                glyph = TvGlyph.Play,
                onClick = playEntry,
            )
            TvButton(if (busy) "正在换…" else "换一批", enabled = !busy, glyph = TvGlyph.Shuffle) { shuffled = true; shuffle() }
            TvButton("返回首页", glyph = TvGlyph.Back, onClick = back)
            }
        }
        val padPx = with(androidx.compose.ui.platform.LocalDensity.current) { 8.dp.toPx() }
        val car = LocalCarFrame.current
        TvAnchorScrolling(keepInViewOnly = true, paddingPx = padPx, dock = LocalDock.current) {
        if (kind == Discover.Picks) {
            LazyVerticalGrid(GridCells.Fixed(if (car?.slim == true) 1 else 2), Modifier.fillMaxSize().focusRequester(LocalDock.current.list).focusRestorer(), state = grid,
                contentPadding = dockPadding(vertical = 4.dp, horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                keyedItemsIndexed(picks, key = { i, t -> "${t.id}/$i" }, contentType = { _, _ -> "pick_row" }) { i, track ->
                    val here = mediaRef(current.mediaId) == track.identity
                    TvTrackRow(nas, track, Modifier.then(if (i == restore) Modifier.focusRequester(first) else Modifier)
                        .onFocusChanged { if (it.isFocused) state.discoverFocus = i },
                        index = i + 1, current = here, playing = here && current.playing, onMore = { actingPick = track }) { if (car != null) state.discoverFocus = i; play(picks, i) }
                }
            }
        } else {
            LazyVerticalGrid(GridCells.Fixed(if (car == null) 6 else ((car.width - gutter * 2) / 140.dp).toInt().coerceIn(3, 9)), Modifier.fillMaxSize().focusRequester(LocalDock.current.list).focusRestorer(), state = grid,
                contentPadding = dockPadding(vertical = 4.dp, horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                keyedItemsIndexed(items, key = { i, c -> "${c.id}/${c.name}/$i" }, contentType = { _, _ -> "cover_card" }) { i, item ->
                    CoverCard(nas, item, round = kind == Discover.Artists, Modifier.then(if (i == restore) Modifier.focusRequester(first) else Modifier)
                        .onFocusChanged { if (it.isFocused) state.discoverFocus = i }) { if (car != null) state.discoverFocus = i; open(item) }
                }
            }
        }
        }
    }
}

@Composable
private fun CoverCard(nas: NasConnection, item: Collection, round: Boolean, modifier: Modifier, open: () -> Unit) {
    val bitmap = rememberArtwork(nas, item.cover)
    val (focused, light) = rememberFocusLight()
    val artShape = if (round) CircleShape else RoundedCornerShape(10.dp)
    Surface(onClick = open, modifier = modifier.tapToClick(onClick = open).onFocusChanged { light(it.isFocused) },
        shape = ClickableSurfaceDefaults.shape(OpenShape),
        colors = clearSurfaceColors(),
        border = clearSurfaceBorder(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .99f)) {
        Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f).coverFocus(focused, artShape).clip(artShape)) {
                FerryCover(item.title, bitmap, Modifier.fillMaxSize(), radius = 0)
            }
            FitText(item.title, color = if (focused) Ink else Ink.copy(alpha = .90f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
            val by = listOf(if (round) "" else item.artist, if (item.count > 0) "${item.count} 首" else "").filter { it.isNotBlank() }.joinToString(" · ")
            if (by.isNotEmpty()) FitText(by, color = Muted, fontSize = 11.sp)
        }
    }
}

// ——— The capsule at the bottom of the other pages ———

@Composable
private fun NowCapsule(player: Player, nas: NasConnection, gutter: Dp, dock: DockRoom, modifier: Modifier, open: () -> Unit) {
    val playback = rememberPlayback(player, withItems = false)
    if (playback.mediaId == null) return
    val position = rememberPosition(player, playback, 500)
    val bitmap = rememberSongArt(nas, playback.cover, playback.title, playback.artist, playback.album, quick = false)
    val active = playback.wantsPlay && playback.state != Player.STATE_ENDED
    DisposableEffect(dock) { onDispose { dock.gone() } }
    val shape = RoundedCornerShape(30.dp)
    val (focused, light) = rememberFocusLight()
    var modeTip by remember { mutableStateOf("") }
    LaunchedEffect(modeTip) { if (modeTip.isNotEmpty()) { delay(2_200); modeTip = "" } }
    val mode = playback.mode
    val modeGlyph = when (mode) {
        "one" -> TvGlyph.RepeatOne
        "shuffle" -> TvGlyph.Shuffle
        "order" -> TvGlyph.Order
        else -> TvGlyph.Repeat
    }
    Box(modifier.fillMaxWidth().dockBar(dock).glassAppear().padding(horizontal = gutter, vertical = DockEdge), contentAlignment = Alignment.Center) {
        Row(Modifier.widthIn(max = 800.dp).fillMaxWidth(if (LocalCarFrame.current?.slim == true) 1f else .76f).glass(shape, Glass.Dock).clip(shape).carPanel()
            .drawWithContent {
                drawContent()
                val f = if (playback.duration > 0) (position.longValue.toFloat() / playback.duration).coerceIn(0f, 1f) else 0f
                val y = size.height - 1.5.dp.toPx()
                val inset = 26.dp.toPx()
                val w = size.width - inset * 2
                drawLine(Color.White.copy(alpha = .10f), Offset(inset, y), Offset(inset + w, y), 2.dp.toPx())
                drawLine(Brush.horizontalGradient(listOf(FishLow, FishHigh), inset, inset + w), Offset(inset, y), Offset(inset + w * f, y), 2.dp.toPx())
            }
            .padding(horizontal = 6.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(onClick = open, modifier = Modifier.tapToClick(onClick = open).weight(1f).onFocusChanged { light(it.isFocused) }.lightMark(focused, axis = LightAxis.Beside),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(26.dp)),
                colors = clearSurfaceColors(),
                border = clearSurfaceBorder(),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .99f)) {
                Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 14.dp, top = 3.dp, bottom = 3.dp), horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically) {
                    FerryCover(playback.title, bitmap, Modifier.size(38.dp).clip(CircleShape), radius = 19)
                    Column(Modifier.weight(1f)) {
                        FitText(playback.title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        FitText(when {
                            modeTip.isNotEmpty() -> modeTip
                            playback.failed -> "播放出错了，按一下去看看"
                            playback.state == Player.STATE_BUFFERING -> "正在缓冲"
                            focused -> "打开播放页"
                            else -> playback.artist.ifBlank { "TrackFerry" }
                        }, color = if (modeTip.isNotEmpty()) Teal else Muted, fontSize = 12.sp)
                    }
                    BassDot(Modifier.size(14.dp), playback.playing)
                }
            }
            GlyphButton(playModeLabel(mode), modeGlyph, size = 34.dp) {
                val next = nextPlayMode(mode)
                player.setMode(next)
                modeTip = playModeNotice(next)
            }
            GlyphButton("上一首", TvGlyph.Previous, size = 34.dp, enabled = playback.items.isNotEmpty() || !playback.mediaId.isNullOrBlank()) {
                TvOrder.previous(player)
            }
            GlyphButton(if (active) "暂停" else "播放", if (active) TvGlyph.Pause else TvGlyph.Play, size = 40.dp, main = true) {
                if (active) player.pause() else {
                    if (playback.failed || playback.state == Player.STATE_IDLE) player.prepare()
                    if (playback.state == Player.STATE_ENDED) player.seekToDefaultPosition()
                    player.play()
                }
            }
            GlyphButton("下一首", TvGlyph.Next, size = 34.dp, enabled = player.hasNextMediaItem() || player.mediaItemCount > 1) { TvOrder.next(player) }
        }
    }
}

// ——— A list's songs ———

@Composable
private fun TrackBrowser(
    nas: NasConnection, player: Player, selected: Collection, state: TvBrowseState, busy: Boolean, art: android.graphics.Bitmap?,
    gutter: Dp, start: (List<NasTrack>, Int, Long) -> Unit,
) {
    val tracks = state.tracks
    val about = state.listening?.about
    var aboutOpen by remember(selected) { mutableStateOf(false) }
    var currentTrack by remember(player) { mutableStateOf(player.currentMediaItem?.identity) }
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { currentTrack = mediaItem?.identity }
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
        }
        player.addListener(listener)
        currentTrack = player.currentMediaItem?.identity
        playing = player.isPlaying
        onDispose { player.removeListener(listener) }
    }
    val currentIndex = remember(tracks, currentTrack) { tracks?.indexOfFirst { it.identity == currentTrack } ?: -1 }
    val back = remember { FocusRequester() }
    val prior = remember { FocusRequester() }
    val list = rememberLazyListState()
    val scrollScope = rememberCoroutineScope()
    val canScrollTop by remember { derivedStateOf { list.firstVisibleItemIndex >= 3 } }
    BackHandler(canScrollTop) {
        scrollScope.launch {
            list.smoothScrollToTop()
            withFrameNanos {}
            runCatching { back.requestFocus() }
        }
    }
    val restore = remember(tracks) { state.trackFocus.coerceIn(0, (tracks?.lastIndex ?: 0).coerceAtLeast(0)) }
    // 在线歌手/专辑列表支持行尾直接转存到曲库（与搜索结果页同一份队列与实时状态）
    var acquire by remember(nas, selected) { mutableStateOf<TvAcquire?>(null) }
    var acquirePoll by remember(selected) { mutableIntStateOf(0) }
    val missed = remember(selected) { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
    val hasOnline = remember(tracks) { tracks?.any { it.id <= 0 } == true }
    val mixed = remember(tracks) { tracks?.mixed() == true }
    LaunchedEffect(nas, selected, hasOnline, acquirePoll) {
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
        val k = t.online.ifBlank { "${t.title}\u0000${t.artist}" }
        missed.remove(k)
        scrollScope.launch {
            try {
                val (_, a) = withContext(Dispatchers.IO) { nas.enqueueAcquire(t) }
                acquire = a
                acquirePoll++
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { missed[k] = true }
        }
    }
    var batchAcquiring by remember(selected) { mutableStateOf(false) }
    var batchNote by remember(selected) { mutableStateOf("") }
    LaunchedEffect(batchNote) { if (batchNote.isNotEmpty()) { delay(4_000); batchNote = "" } }
    fun downloadAllOnline() {
        val onlineList = tracks.orEmpty().filter { it.id <= 0 && (taskOf(it)?.status.let { st -> st == null || st == "failed" }) }
        if (onlineList.isEmpty() || batchAcquiring) {
            if (onlineList.isEmpty()) batchNote = "列表里的在线歌曲都已在队列或曲库中"
            return
        }
        batchAcquiring = true
        scrollScope.launch {
            try {
                val result = runInterruptible(Dispatchers.IO) { nas.enqueueAcquireBatch(onlineList) }
                acquire = result.overview
                acquirePoll++
                batchNote = result.message
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { batchNote = e.tvMessage("暂时无法批量转存") }
            finally { batchAcquiring = false }
        }
    }
    // 长按一首：收藏、加入歌单、转存到曲库
    var acting by remember { mutableStateOf<NasTrack?>(null) }
    // 收藏、加歌单以后，回到首页时「我喜欢的音乐」这些数要重读
    acting?.let { t -> TvSongActions(nas, t, onDismiss = { acting = null }, changed = state::listsChanged) }
    LaunchedEffect(selected) {
        withFrameNanos {}
        if (tracks.isNullOrEmpty()) runCatching { back.requestFocus() }
    }
    LaunchedEffect(tracks) {
        if (!tracks.isNullOrEmpty()) {
            list.scrollToItem(restore)
            withFrameNanos {}
            runCatching { prior.requestFocus() }
        }
    }
    val canAcquireAll = hasOnline && acquire?.let { it.on && it.ready } == true
    val padPx = with(androidx.compose.ui.platform.LocalDensity.current) { 8.dp.toPx() }
    Column(Modifier.fillMaxSize().padding(horizontal = gutter), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            FerryCover(selected.title, art, Modifier.size(86.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FitText(selected.title, color = Ink, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                FitText(listOf(selected.artist, tracks?.let { "${it.size} 首" }.orEmpty(), if (!tracks.isNullOrEmpty()) handText("菜单键或行尾 ⋯ 可收藏/加歌单/转存", "长按或点行尾 ⋯ 可收藏/加歌单/转存") else "")
                    .filter { it.isNotBlank() }.joinToString("  ·  "), color = Muted, fontSize = 15.sp)
                about?.let { Text(it.summary, color = Muted, fontSize = 14.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            Row(Modifier.weight(1.6f).focusBleed().horizontalScroll(rememberScrollState()).padding(horizontal = FocusBleed), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvButton(when {
                    state.discover != null -> "返回"
                    state.section == TvSection.Mine -> "返回设置"
                    state.section == TvSection.Search -> "返回搜索"
                    else -> "返回首页"
                }, Modifier.focusRequester(back), glyph = TvGlyph.Back, onClick = state::closeCollection)
                val saved = state.listening?.takeIf { it.resumeIndex >= 0 }
                if (saved != null) TvButton("从第 ${saved.resumeIndex + 1} 首继续", glyph = TvGlyph.Play) { start(tracks.orEmpty(), saved.resumeIndex, saved.resumePosition) }
                TvButton(if (saved == null) "全部播放" else "从头播放", enabled = !tracks.isNullOrEmpty(), glyph = TvGlyph.Play) { start(tracks.orEmpty(), 0, 0) }
                if (selected.source == "album" || selected.source == "artist") TvBatchAction(nas, tracks.orEmpty()) { state.listsChanged() }
                if (LocalCarFrame.current != null) CarKeepButton(selected, tracks)
                if (canAcquireAll) TvButton(if (batchAcquiring) "加入中…" else "全部转存", enabled = !batchAcquiring, glyph = TvGlyph.Download, onClick = ::downloadAllOnline)
                if (!about?.points.isNullOrEmpty()) TvButton(if (aboutOpen) "收起" else "怎么来的") { aboutOpen = !aboutOpen }
            }
        }
        if (aboutOpen) about?.let { TvListAboutPoints(it) }
        if (batchNote.isNotEmpty()) Text(batchNote, color = Teal, fontSize = 14.sp, maxLines = 2)
        if (busy) Text("正在读取…", color = Muted, fontSize = 17.sp)
        if (tracks?.isEmpty() == true && !busy) Text("没有可播放的歌曲", color = Muted, fontSize = 17.sp)
        TvAnchorScrolling(keepInViewOnly = true, paddingPx = padPx, dock = LocalDock.current) {
            LazyColumn(state = list, modifier = Modifier.focusRequester(LocalDock.current.list).focusRestorer(), contentPadding = dockPadding(vertical = 4.dp, horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                val listTracks = tracks.orEmpty()
                keyedItemsIndexed(listTracks, "track_row", NasTrack::identity) { i, track ->
                    val canGet = track.id <= 0 && acquire?.let { it.on && it.ready } == true
                    val task = if (track.id <= 0) taskOf(track) else null
                    val missKey = track.online.ifBlank { "${track.title}\u0000${track.artist}" }
                    val dl = when {
                        missed[missKey] == true -> "重试"
                        task != null -> task.label
                        canGet -> ""
                        else -> null
                    }
                    TvTrackRow(nas, track, Modifier.then(if (i == restore) Modifier.focusRequester(prior) else Modifier).onFocusChanged {
                        if (it.isFocused) state.trackFocus = i
                    }, index = i + 1, current = i == currentIndex, playing = i == currentIndex && playing,
                        mixed = mixed, besides = when (selected.source) { "artist" -> selected.name.ifBlank { selected.title }; "album" -> selected.artist; else -> "" },
                        download = dl, onDownload = { download(track) },
                        onMore = { acting = track }) { state.trackFocus = i; start(listTracks, i, 0) }
                }
            }
        }
    }
}

@Composable
internal fun TvTrackRow(nas: NasConnection, track: NasTrack, modifier: Modifier = Modifier, index: Int? = null,
                        current: Boolean = false, playing: Boolean = false, besides: String = "", mixed: Boolean = false,
                        download: String? = null, onDownload: () -> Unit = {},
                        onMore: (() -> Unit)? = null, onClick: () -> Unit) {
    val bitmap = rememberSongArt(nas, track.cover, track.title, track.artist, track.album)
    val narrow = LocalCarFrame.current?.narrow == true
    val rowContent: @Composable (Modifier) -> Unit = { tileMod ->
        FerryTile(tileMod, onClick = onClick, onLongClick = onMore, selected = current) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (index != null) Text(index.toString().padStart(2, '0'), Modifier.width(30.dp), color = Muted.copy(alpha = .80f), fontSize = 13.sp)
                FerryCover(track.title, bitmap, Modifier.size(38.dp), radius = 6)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    TrackTitle(track.title, current, playing, 16.sp, FontWeight.Medium)
                    // 歌手、专辑自己的页上不再重复这一页的主人，合唱的写「和 某某」
                    val subtitle = listOf(creditBesides(track.artist, besides), track.album).filter { it.isNotBlank() }.joinToString(" · ")
                    if (subtitle.isNotEmpty()) FitText(subtitle, color = Muted, fontSize = 12.5.sp)
                }
                MvTag(track.id)
                // 在线歌标出自哪家；混着放的列表里曲库歌也标一下
                if (!narrow) {
                    TrackOrigin(track, Modifier.widthIn(max = 160.dp), mixed = mixed)
                    if (track.duration > 0) Text(clock(track.duration), color = Muted, fontSize = 13.sp)
                }
                if (index == null) StageIcon(TvGlyph.Play, Modifier.size(14.dp), Teal)
            }
        }
    }
    if (download == null && onMore == null) {
        rowContent(modifier.fillMaxWidth())
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            rowContent(modifier.weight(1f))
            if (download != null) {
                RowActionIcon(
                    label = if (download.isEmpty()) "转存到曲库" else download,
                    glyph = TvGlyph.Download,
                    tint = if (download == "没下成" || download == "重试") Accent else Teal,
                    text = download,
                    onClick = onDownload,
                )
            }
            if (onMore != null) {
                RowActionIcon(
                    label = "更多操作",
                    glyph = TvGlyph.More,
                    tint = Ink.copy(alpha = 0.72f),
                    onClick = onMore,
                )
            }
        }
    }
}

/** 列表来历的细节，一条一行，和网页、手机展开后的一样。 */
@Composable
internal fun TvListAboutPoints(about: ListAbout, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        about.points.forEach { Text("·  $it", color = Muted, fontSize = 15.sp) }
    }
}
