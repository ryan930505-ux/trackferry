package com.trackferry.nativeapp.ui

import com.trackferry.nativeapp.stage.WaterPicture
import com.trackferry.nativeapp.stage.WaterBackdrop
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import com.trackferry.nativeapp.data.NetworkRepository
import com.trackferry.nativeapp.network.AdminApiHelper
import com.trackferry.nativeapp.network.ClientApiService
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.R
import com.trackferry.nativeapp.core.ListRules
import com.trackferry.nativeapp.core.PinyinSearch
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LiquidGlassSurface
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.design.rememberIosFlingBehavior
import com.trackferry.nativeapp.design.spec
import com.trackferry.nativeapp.model.Album
import com.trackferry.nativeapp.model.Artist
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.model.CatalogSort
import com.trackferry.nativeapp.model.LibrarySnapshot
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.Playlist
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.stage.CoverArtwork
import com.trackferry.nativeapp.stage.formatDuration
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.trackferry.nativeapp.core.coverWallRows
import com.trackferry.nativeapp.core.librarySubtitle
import com.trackferry.nativeapp.core.totalArtists
import com.trackferry.nativeapp.design.SvgPathIcon
import kotlin.math.roundToInt

/**
 * 单行大标题按写的行高占位（同网页）。中文字体自己的高度要高出一截：照它占位会把下面的内容往下推，
 * 定死高度又会把字裁掉，所以只占行高、字照样画全；跟着系统字号一起变大。
 */
@Composable
internal fun Modifier.wholeLine(style: TextStyle): Modifier =
    height(with(LocalDensity.current) { style.lineHeight.toDp() }).wrapContentHeight(unbounded = true)

/** 在线专辑或在线歌手：id 形如 `album:来源:平台 id`，服务端按歌单接口 `/api/lists/{id}` 给曲目。 */
@androidx.compose.runtime.Immutable
data class OnlineShelf(
    val kind: String,
    val source: String,
    val rawId: String,
    val name: String,
    val from: String,
    val coverUrl: String?,
    val artwork: com.trackferry.nativeapp.model.ArtworkPalette,
) {
    val id: String get() = "$kind:$source:$rawId"
}

sealed interface LibraryRoute {
    data object Root : LibraryRoute
    data class AlbumDetail(val albumId: String, val result: Album? = null) : LibraryRoute
    data class ArtistDetail(val artistId: String, val result: Artist? = null, val name: String = result?.name.orEmpty()) : LibraryRoute
    data class PlaylistDetail(val playlistId: String, val result: Playlist? = null) : LibraryRoute
    data class NeteasePlaylistDetail(val playlistId: String) : LibraryRoute
    /** 在线专辑、在线歌手（搜索页里点开的），只读，同网页 FixedListPage。 */
    data class OnlineShelfDetail(val shelf: OnlineShelf) : LibraryRoute
    data object Favorites : LibraryRoute
    data object PlaylistsCatalog : LibraryRoute
    data object AlbumsCatalog : LibraryRoute
    data object ArtistsCatalog : LibraryRoute
    data object TracksCatalog : LibraryRoute
    data class Folders(val folderId: String? = null) : LibraryRoute
    data object Missing : LibraryRoute
}

@Composable
fun LibraryScreen(
    library: LibrarySnapshot,
    currentTrackId: String?,
    activeOutput: OutputTarget,
    onOpenOutputSheet: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onPlayTrack: (Track) -> Unit,
    onPlayQueue: (List<Track>, Int) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onToggleDownload: (String) -> Unit,
    pendingRoute: LibraryRoute? = null,
    onConsumePendingRoute: () -> Unit = {},
    pendingOrigin: RootTab? = null,
    onReturnToTab: (RootTab) -> Unit = {},
    onPageChange: (LibraryRoute) -> Unit = {},
    onLibrarySettings: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val actions = LocalTrackFerryActions.current
    val history = rememberSaveable(saver = LibraryHistory.saver) { LibraryHistory() }
    val pages = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val libraryActive by androidx.compose.runtime.rememberUpdatedState(LocalTabActive.current)
    val current = history.current
    val route = current.route
    fun back() {
        if (history.current.key == current.key) history.back(pages::removeState)?.takeIf { libraryActive }?.let(onReturnToTab)
    }
    val tracksById = remember(library.tracks) { library.tracks.associateBy { it.id } }
    val application = LocalContext.current.applicationContext as? TrackFerryApp
    val mirrorRepository = application?.networkRepository?.takeIf { library.trackCount != null }

    LaunchedEffect(route) { onPageChange(route) }
    LaunchedEffect(pendingRoute) {
        if (pendingRoute != null && (application?.currentMe?.value?.isLocalPlayer != true || pendingRoute != LibraryRoute.Missing)) {
            history.open(pendingRoute, from = pendingOrigin, discard = pages::removeState)
            onConsumePendingRoute()
        }
    }

    val openMenu: (Track) -> Unit = { track ->
        actions?.openTrackMenu(track) ?: onPlayTrack(track)
    }
    val openCreate: (String) -> Unit = { source ->
        actions?.openCreatePlaylist(source)
    }

    BackHandler(enabled = LocalTabActive.current && route != LibraryRoute.Root) { back() }

    Box(modifier = modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = current,
            transitionSpec = {
                if (targetState.key > initialState.key) {
                    (slideInHorizontally(
                        animationSpec = spring(dampingRatio = 0.88f, stiffness = 420f),
                        initialOffsetX = { (it * 0.26f).toInt() },
                    ) + fadeIn(tween(220, easing = FastOutSlowInEasing))) togetherWith
                        (slideOutHorizontally(
                            animationSpec = tween(220, easing = FastOutSlowInEasing),
                            targetOffsetX = { -(it * 0.10f).toInt() },
                        ) + fadeOut(tween(180)))
                } else {
                    (slideInHorizontally(
                        animationSpec = spring(dampingRatio = 0.88f, stiffness = 420f),
                        initialOffsetX = { -(it * 0.12f).toInt() },
                    ) + fadeIn(tween(220, easing = FastOutSlowInEasing))) togetherWith
                        (slideOutHorizontally(
                            animationSpec = tween(210, easing = FastOutSlowInEasing),
                            targetOffsetX = { (it * 0.28f).toInt() },
                        ) + fadeOut(tween(170)))
                }
            },
            label = "LibraryRouteTransition",
        ) { visit ->
            val r = visit.route
            val active = LocalTabActive.current && visit.key == current.key
            fun open(next: LibraryRoute, replace: Boolean = false) {
                if (active && history.current.key == visit.key) history.open(next, replace, discard = pages::removeState)
            }
            val label = when (val previous = history.previous) {
                LibraryRoute.ArtistsCatalog -> "全部歌手"
                LibraryRoute.AlbumsCatalog -> "全部专辑"
                LibraryRoute.TracksCatalog -> "全部歌曲"
                LibraryRoute.PlaylistsCatalog -> "歌单"
                LibraryRoute.Favorites -> "收藏的"
                is LibraryRoute.ArtistDetail -> previous.name.ifBlank { "歌手" }
                is LibraryRoute.AlbumDetail -> "专辑"
                is LibraryRoute.PlaylistDetail, is LibraryRoute.NeteasePlaylistDetail -> "歌单"
                is LibraryRoute.OnlineShelfDetail -> previous.shelf.name
                else -> history.origin?.label ?: "曲库"
            }
            pages.SaveableStateProvider(visit.key) {
            CompositionLocalProvider(LocalTabActive provides active, LocalLibraryBackLabel provides label,
                LocalLibraryOpen provides { open(it) }) {
            when (r) {
            LibraryRoute.Root -> LibraryHomeContent(
                library = library,
                mirrorRepository = mirrorRepository,
                currentTrackId = currentTrackId,
                activeOutput = activeOutput,
                onOpenOutputSheet = onOpenOutputSheet,
                onOpenSearch = onOpenSearch,
                onOpenAlbum = { open(LibraryRoute.AlbumDetail(it)) },
                onOpenArtist = { open(LibraryRoute.ArtistDetail(it.id, it)) },
                onOpenPlaylist = { open(LibraryRoute.PlaylistDetail(it)) },
                onOpenNeteasePlaylist = { open(LibraryRoute.NeteasePlaylistDetail(it)) },
                onOpenFavorites = { open(LibraryRoute.Favorites) },
                onLibrarySettings = onLibrarySettings,
                onOpenPlaylistsCatalog = { open(LibraryRoute.PlaylistsCatalog) },
                onOpenAlbumsCatalog = { open(LibraryRoute.AlbumsCatalog) },
                onOpenArtistsCatalog = { open(LibraryRoute.ArtistsCatalog) },
                onOpenTracksCatalog = { open(LibraryRoute.TracksCatalog) },
                onOpenFolders = { open(LibraryRoute.Folders()) },
                onOpenMissing = { open(LibraryRoute.Missing) },
                onOpenCreatePlaylist = { openCreate("local") },
                onPlayQueue = onPlayQueue,
                onToggleFavorite = onToggleFavorite,
                onOpenTrackMenu = openMenu,
            )

            is LibraryRoute.AlbumDetail -> {
                // 曲库还没读完时找不到不算数
                val known = !library.isSyncing && (library.trackCount != null || library.tracks.isNotEmpty() || library.syncError != null)
                var missing by remember(r.albumId) { mutableStateOf(false) }
                val data by androidx.compose.runtime.produceState<Pair<Album, List<Track>>?>(null,
                    library.albums, library.tracks, library.catalogRevision, mirrorRepository, known) {
                    value = withContext(Dispatchers.IO) {
                        val album = library.albums.firstOrNull { it.id == r.albumId }
                            ?: mirrorRepository?.findAlbum(r.albumId) ?: r.result ?: return@withContext null
                        val indexed = mirrorRepository?.tracksForAlbum(album.id)?.ifEmpty {
                            mirrorRepository.tracksForAlbum(album.title).orEmpty()
                        }
                        album to (indexed?.takeIf { it.isNotEmpty() }
                            ?: album.trackIds.mapNotNull { id -> tracksById[id] ?: mirrorRepository?.getTrack(id) })
                    }
                    missing = value == null && known
                }
                data?.let { (album, tracks) ->
                    AlbumDetailScreen(
                        album = album,
                        tracks = tracks,
                        currentTrackId = currentTrackId,
                        activeOutput = activeOutput,
                        onOpenOutputSheet = onOpenOutputSheet,
                        onBack = { if (active) back() },
                        onPlayFromIndex = { list, idx -> onPlayQueue(list, idx) },
                        onToggleFavorite = onToggleFavorite,
                        onOpenTrackMenu = openMenu,
                    )
                } ?: if (missing) LibraryNotFound("找不到这张专辑") { if (active) back() } else LoadingState("正在加载…")
            }

            is LibraryRoute.ArtistDetail -> {
                val data by androidx.compose.runtime.produceState<Triple<Artist, List<Track>, List<Album>>?>(null,
                    library.artists, library.tracks, library.albums, library.catalogRevision, mirrorRepository) {
                    value = withContext(Dispatchers.IO) {
                        val artist = library.artists.firstOrNull {
                            if (r.name.isNotBlank()) it.name.equals(r.name, true) else it.id == r.artistId
                        } ?: (if (r.name.isNotBlank()) mirrorRepository?.findArtistByName(r.name) else mirrorRepository?.findArtist(r.artistId))
                            ?: r.result ?: r.name.takeIf { it.isNotBlank() }?.let {
                                Artist(r.artistId, it, "", 0, 0, ClientApiService.paletteForSeed(it))
                            } ?: return@withContext null
                        val tracks = mirrorRepository?.tracksForArtist(artist.name, artist.id)
                            ?: NetworkRepository.filterTracksForArtist(library.tracks, artist.name, artist.id)
                        val albums = if (mirrorRepository != null) tracks.map { it.albumId }.distinct().mapNotNull(mirrorRepository::findAlbum)
                            else NetworkRepository.filterAlbumsForArtist(library.albums, artist.name, artist.id)
                        Triple(artist, tracks, albums.sortedByDescending { it.songCount })
                    }
                }
                data?.let { (artist, tracks, artistAlbums) ->
                    ArtistDetailScreen(
                        artist = artist,
                        albums = artistAlbums,
                        tracks = tracks,
                        currentTrackId = currentTrackId,
                        activeOutput = activeOutput,
                        onOpenOutputSheet = onOpenOutputSheet,
                        onOpenAlbum = { open(LibraryRoute.AlbumDetail(it)) },
                        onBack = { if (active) back() },
                        onPlayFromIndex = { list, idx -> onPlayQueue(list, idx) },
                        onToggleFavorite = onToggleFavorite,
                        onOpenTrackMenu = openMenu,
                    )
                } ?: LoadingState("正在加载…")
            }

            is LibraryRoute.PlaylistDetail -> {
                val pl = remember(library.playlists, r.playlistId) {
                    library.playlists.firstOrNull { it.id == r.playlistId || it.guid == r.playlistId } ?: r.result
                }
                if (pl != null) {
                    val cachedTracks = application?.networkRepository?.getCachedPlaylistTracks(pl.guid.ifBlank { pl.id }).orEmpty()
                    var localTracks by remember(pl.id, pl.trackIds, tracksById, mirrorRepository) {
                        mutableStateOf<List<Track>?>(when {
                            pl.trackIds.isEmpty() -> emptyList()
                            mirrorRepository == null -> pl.trackIds.mapNotNull(tracksById::get)
                            else -> null
                        })
                    }
                    LaunchedEffect(pl.id, pl.trackIds, cachedTracks.isEmpty(), mirrorRepository, library.catalogRevision) {
                        if (cachedTracks.isEmpty() && mirrorRepository != null && pl.trackIds.isNotEmpty()) {
                            localTracks = mirrorRepository.tracksForPlaylist(pl.trackIds)
                        }
                    }
                    val tracks = cachedTracks.takeIf { it.isNotEmpty() } ?: localTracks
                    PlaylistDetailScreen(
                        playlist = pl,
                        tracks = tracks,
                        currentTrackId = currentTrackId,
                        activeOutput = activeOutput,
                        onOpenOutputSheet = onOpenOutputSheet,
                        onBack = { if (active) back() },
                        onPlayFromIndex = { list, idx -> onPlayQueue(list, idx) },
                        onOpenTrackMenu = openMenu,
                        onRenamePlaylist = { nextName -> checkNotNull(actions).renamePlaylist(pl.guid.ifBlank { pl.id }, nextName) },
                        onDeletePlaylist = {
                            checkNotNull(actions).deletePlaylist(pl.guid.ifBlank { pl.id })
                            if (history.current.key == visit.key) back()
                        },
                    )
                } else if (route == r) {
                    MissingPlaylist(r.playlistId, { application?.networkRepository?.refreshPlaylists() }) { if (active) back() }
                }
            }

            is LibraryRoute.NeteasePlaylistDetail -> {
                val ne = library.neteasePlaylists.firstOrNull { it.id == r.playlistId }
                if (ne != null) {
                    NeteasePlaylistDetailScreen(
                        playlist = ne,
                        currentTrackId = currentTrackId,
                        activeOutput = activeOutput,
                        onOpenOutputSheet = onOpenOutputSheet,
                        onBack = { if (active) back() },
                        onPlayTracks = { list, idx -> onPlayQueue(list, idx) },
                        onSyncNow = { actions?.syncNeteasePlaylist(ne.id) ?: Result.failure(IllegalStateException("未连接服务器")) },
                        onUnfollow = { actions?.unfollowNeteasePlaylist(ne.id) ?: Result.failure(IllegalStateException("未连接服务器")) },
                        onOpenSearch = onOpenSearch,
                    )
                } else {
                    MissingPlaylist(r.playlistId, { application?.networkRepository?.refreshNeteasePlaylists() }) { if (active) back() }
                }
            }

            is LibraryRoute.OnlineShelfDetail -> {
                val sh = r.shelf
                val asList = remember(sh) {
                    com.trackferry.nativeapp.model.NeteasePlaylist(
                        id = sh.id,
                        name = sh.name,
                        trackCount = 0,
                        coverUrl = sh.coverUrl,
                        artwork = sh.artwork,
                    )
                }
                NeteasePlaylistDetailScreen(
                    playlist = asList,
                    currentTrackId = currentTrackId,
                    activeOutput = activeOutput,
                    onOpenOutputSheet = onOpenOutputSheet,
                    onBack = { if (active) back() },
                    onPlayTracks = { list, idx -> onPlayQueue(list, idx) },
                    onSyncNow = { Result.success(Unit) },
                    onUnfollow = { Result.failure(UnsupportedOperationException()) },
                    onOpenSearch = onOpenSearch,
                    online = sh,
                    onlineBackLabel = label,
                    onOpenOnlineShelf = { open(LibraryRoute.OnlineShelfDetail(it)) },
                )
            }

            LibraryRoute.Favorites -> {
                var source by rememberSaveable { mutableStateOf("") }
                var sources by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
                val active = LocalTabActive.current
                val session = LocalListSession.current
                val state = remember(source, mirrorRepository, session) { FavoritePages(sources) }
                val scope = androidx.compose.runtime.key(state, active) { rememberCoroutineScope() }
                LaunchedEffect(state, active, library.tracks, library.catalogRevision, state.request) {
                    if (!active) return@LaunchedEffect
                    state.load(mirrorRepository, library, source)
                    sources = state.page.sources
                }
                FavoritesDetailScreen(
                    page = state.page,
                    source = source,
                    onSource = { source = it },
                    onOpenSearch = onOpenSearch,
                    status = state.status,
                    busy = state.loading,
                    local = state.local,
                    onMore = { state.more() },
                    onRetry = { state.retry() },
                    onPlay = { song ->
                        if (!state.playing && active) scope.launch {
                            state.playing = true
                            try {
                                playbackResult {
                                    val (queue, start) = favoriteQueue(state.page, song) {
                                        when {
                                            mirrorRepository == null -> library.tracks.filter { it.isFavorite }
                                            state.local -> mirrorRepository.favoriteTracks().orEmpty()
                                            else -> mirrorRepository.readFavorites(source = source).getOrThrow().tracks
                                        }
                                    }
                                    session?.checkCurrent()
                                    onPlayQueue(queue, start)
                                }.onFailure { application?.playbackStore?.setErrorMessage(it.message ?: "收藏读取失败") }
                            } finally { state.playing = false }
                        }
                    },
                    fallbackArtwork = library.tracks.firstOrNull()?.artwork
                        ?: ArtworkPalette(Color(0xFF3E2628), Color(0xFF1F1619), Color(0xFFEC6A5C)),
                    currentTrackId = currentTrackId,
                    activeOutput = activeOutput,
                    onOpenOutputSheet = onOpenOutputSheet,
                    onBack = { if (active) back() },
                    onToggleFavorite = onToggleFavorite,
                    onOpenTrackMenu = openMenu,
                )
            }

            LibraryRoute.PlaylistsCatalog -> {
                val scope = rememberCoroutineScope()
                PlaylistsCatalogScreenV2(
                    library = library,
                    activeOutput = activeOutput,
                    onOpenOutputSheet = onOpenOutputSheet,
                    onBack = { if (active) back() },
                    onOpenPlaylist = { open(LibraryRoute.PlaylistDetail(it.id, it)) },
                    onPlayPlaylist = { pl ->
                        scope.launch {
                            loadPlayablePlaylist(application, mirrorRepository, tracksById, pl)
                                .takeIf { it.isNotEmpty() }?.let { onPlayQueue(it, 0) }
                        }
                    },
                    onOpenNeteasePlaylist = { open(LibraryRoute.NeteasePlaylistDetail(it)) },
                    onPlayNeteasePlaylist = { ne ->
                        // 列表接口只给歌单信息，曲目要另外读；沙盒数据自带曲目。
                        val playable = ne.entries.mapNotNull { it.track }
                        if (playable.isNotEmpty()) onPlayQueue(playable, 0) else scope.launch {
                            loadPlayablePlaylist(application, mirrorRepository, tracksById, ne.asPlaylist())
                                .takeIf { it.isNotEmpty() }?.let { onPlayQueue(it, 0) }
                        }
                    },
                    onFollowNetease = { link, liked ->
                        actions?.followNeteasePlaylist(link, liked) ?: Result.failure(UnsupportedOperationException())
                    },
                    onOpenCreatePlaylist = openCreate,
                )
            }

            LibraryRoute.AlbumsCatalog, LibraryRoute.ArtistsCatalog, LibraryRoute.TracksCatalog -> {
                val live = AdminApiHelper.rememberIsLive(application)
                val serverArtists = rememberLibraryHead(application, live, library.catalogRevision, LocalListening.current)?.artists
                val kind = when (r) {
                    LibraryRoute.ArtistsCatalog -> CatalogKind.Artists
                    LibraryRoute.TracksCatalog -> CatalogKind.Tracks
                    else -> CatalogKind.Albums
                }
                LibraryCatalogScreen(
                    kind = kind,
                    albums = library.albums,
                    artists = library.artists,
                    activeOutput = activeOutput,
                    onOpenOutputSheet = onOpenOutputSheet,
                    onSwitchKind = { next ->
                        open(when (next) {
                            CatalogKind.Artists -> LibraryRoute.ArtistsCatalog
                            CatalogKind.Albums -> LibraryRoute.AlbumsCatalog
                            CatalogKind.Tracks -> LibraryRoute.TracksCatalog
                        }, replace = true)
                    },
                    onBack = { if (active) back() },
                    onOpenAlbum = { open(LibraryRoute.AlbumDetail(it)) },
                    onOpenArtist = { open(LibraryRoute.ArtistDetail(it.id, it)) },
                    repository = mirrorRepository,
                    catalogRevision = library.catalogRevision,
                    // 歌手数和曲库页同一口径，见 LibraryCounts
                    total = when (kind) {
                        CatalogKind.Artists -> serverArtists ?: library.artistCount
                        CatalogKind.Albums -> library.albumCount
                        CatalogKind.Tracks -> library.trackCount
                    },
                    library = library,
                    currentTrackId = currentTrackId,
                    onPlayQueue = onPlayQueue,
                    onToggleFavorite = onToggleFavorite,
                    onOpenTrackMenu = openMenu,
                )
            }

            is LibraryRoute.Folders -> FolderBrowseScreen(
                repository = application?.networkRepository,
                initialFolderId = r.folderId,
                currentTrackId = currentTrackId,
                activeOutput = activeOutput,
                onOpenOutputSheet = onOpenOutputSheet,
                onBack = { if (active) back() },
                onPlayFolderQueue = { tracks, startIndex, startFromMs, listId, ordered ->
                    val ctrl = application?.playbackController
                    if (ctrl != null) {
                        ctrl.playQueue(
                            tracks = tracks,
                            startIndex = startIndex,
                            startFromMs = startFromMs,
                            playlistId = listId,
                            ordered = ordered,
                        )
                    } else {
                        onPlayQueue(tracks, startIndex)
                    }
                },
                onOpenTrackMenu = openMenu,
            )

            LibraryRoute.Missing -> MissingTracksScreen(
                onBack = { if (active) back() },
                onSearchTrack = { q -> onOpenSearch(q) },
            )
            }
            }
            }
        }
    }
}

internal suspend fun loadPlayablePlaylist(
    app: TrackFerryApp?,
    mirrorRepository: NetworkRepository?,
    tracksById: Map<String, Track>,
    playlist: Playlist,
    networkRepository: NetworkRepository? = app?.networkRepository,
    online: Boolean = app != null && AdminApiHelper.isLive(app) && networkRepository?.isOffline != true,
    fetchRemote: (suspend (String) -> JSONObject?)? = null,
): List<Track> {
    val guid = playlist.guid.ifBlank { playlist.id }
    val stale = networkRepository?.isPlaylistTracksStale(guid) == true ||
        networkRepository?.isPlaylistTracksStale(playlist.id) == true
    val cached = networkRepository?.getCachedPlaylistTracks(guid).orEmpty()
        .ifEmpty { networkRepository?.getCachedPlaylistTracks(playlist.id).orEmpty() }
        .filterNot { it.sourceKey == "missing" }
    suspend fun localTracks(): List<Track> = mirrorRepository?.tracksForPlaylist(playlist.trackIds)
        ?: playlist.trackIds.mapNotNull { id -> tracksById[id] ?: app?.repository?.getTrack(id) ?: networkRepository?.getTrack(id) }
    if (!stale) {
        if (cached.isNotEmpty()) return cached
        val local = localTracks()
        if (local.isNotEmpty() || !online) return local
    }
    if (online) {
        val encId = URLEncoder.encode(guid, "UTF-8").replace("+", "%20")
        val root = if (fetchRemote != null) fetchRemote(guid)
            else AdminApiHelper.requestJson(app, "GET", "/api/library/playlists/$encId").getOrNull()
        if (root != null) {
            val tracks = withContext(Dispatchers.Default) {
                ClientApiService.parsePlaylistEntries(
                    json = root,
                    baseUrl = app?.activeBaseUrl().orEmpty(),
                    qualityKey = app?.playbackStore?.state?.value?.qualityTier?.key ?: "original",
                ).map { it.first }
            }
            val playable = tracks.filterNot { it.sourceKey == "missing" }
            if (tracks.isNotEmpty() || root.optInt("total", -1) == 0 || root.has("entries")) {
                networkRepository?.cachePlaylistTracks(guid, tracks, root.optInt("total", tracks.size))
            }
            return playable
        }
    }
    return cached.ifEmpty { localTracks() }
}

@Composable
private fun LibraryHomeContent(
    library: LibrarySnapshot,
    mirrorRepository: NetworkRepository?,
    currentTrackId: String?,
    activeOutput: OutputTarget,
    onOpenOutputSheet: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (Artist) -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onOpenNeteasePlaylist: (String) -> Unit,
    onOpenFavorites: () -> Unit,
    onLibrarySettings: () -> Unit,
    onOpenPlaylistsCatalog: () -> Unit,
    onOpenAlbumsCatalog: () -> Unit,
    onOpenArtistsCatalog: () -> Unit,
    onOpenTracksCatalog: () -> Unit,
    onOpenFolders: () -> Unit,
    onOpenMissing: () -> Unit,
    onOpenCreatePlaylist: () -> Unit,
    onPlayQueue: (List<Track>, Int) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onOpenTrackMenu: (Track) -> Unit,
) {
    val palette = LocalPalette.current
    val app = LocalContext.current.applicationContext as? TrackFerryApp
    val isLive = AdminApiHelper.rememberIsLive(app)
    val fling = rememberIosFlingBehavior()
    var missingCount by remember { mutableStateOf(0) }
    val foldersEntry = LocalFoldersEntry.current
    var foldersReady by remember { mutableStateOf(foldersEntry ?: false) }
    val listen = LocalListening.current
    RefreshListCovers(app)
    val folderView by folderViewChanges.collectAsState()
    LaunchedEffect(app, isLive, library.catalogRevision, folderView) {
        if (isLive && app != null) {
            launch { app.networkRepository.refreshPlaylists() }
        }
        if (app != null && foldersEntry == null) {
            launch {
                val tree = app.networkRepository.loadFoldersTree(summary = true).getOrNull()
                foldersReady = tree != null && tree.enabled && tree.available
            }
        }
        if (listen) return@LaunchedEffect
        val (loaded, _) = loadMissingTracks(app)
        missingCount = loaded.size
    }
    val head = rememberLibraryHead(app, isLive, library.catalogRevision, listen)
    val canConfigure = !listen && app?.currentMe?.collectAsState()?.value?.canSettings == true
    var favorites by remember(mirrorRepository) { mutableStateOf(library.tracks.filter { it.isFavorite }) }
    var favoriteTotal by remember(mirrorRepository) { mutableStateOf<Int?>(null) }
    val favoriteAction = LocalTrackFerryActions.current?.toggleFavorite
    var preview by remember(mirrorRepository) { mutableStateOf<ClientApiService.FavoritePage?>(null) }
    val actions = LocalTrackFerryActions.current
    val active = LocalTabActive.current
    val favoriteScope = androidx.compose.runtime.key(active) { rememberCoroutineScope() }
    LaunchedEffect(mirrorRepository, library.tracks, library.catalogRevision, isLive) {
        if (mirrorRepository == null) {
            favorites = library.tracks.filter { it.isFavorite }
            favoriteTotal = favorites.size
        } else {
            mirrorRepository.readFavorites(12).onSuccess {
                preview = it
                favorites = it.tracks
                favoriteTotal = it.total
            }.onFailure {
                preview = null
                favorites = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { mirrorRepository.favoriteTracks(12).orEmpty() }
                favoriteTotal = null
            }
        }
    }
    fun playFavorites(index: Int? = null) {
        val selected = index?.let(favorites::getOrNull)
        if (selected?.sourceKey == "missing") {
            onOpenSearch("${selected.title} ${selected.artist}".trim())
            return
        }
        if (!active) return
        favoriteScope.launch {
            playbackResult {
                val shown = preview ?: ClientApiService.FavoritePage(favorites, favoriteTotal ?: (favorites.size + 1))
                val (queue, start) = favoriteQueue(shown, selected) {
                    if (preview == null) mirrorRepository?.favoriteTracks().orEmpty()
                    else checkNotNull(mirrorRepository).readFavorites().getOrThrow().tracks
                }
                onPlayQueue(queue, start)
            }.onFailure { app?.playbackStore?.setErrorMessage(it.message ?: "收藏读取失败") }
        }
    }
    var drawRequest by remember { mutableStateOf(0) }
    var shelf by remember(mirrorRepository) { mutableStateOf<NetworkRepository.LibraryShelf?>(null) }
    var drawing by remember { mutableStateOf(false) }
    var seed by rememberSaveable { mutableStateOf(kotlin.random.Random.nextLong(1L shl 48)) }
    var from by rememberSaveable { mutableIntStateOf(0) }
    var round by rememberSaveable { mutableIntStateOf(0) }
    val connected = songsOnline(app, isLive)
    val session = LocalListSession.current
    var lastDrawRequest by remember(mirrorRepository) { mutableStateOf(0) }
    LaunchedEffect(mirrorRepository, library.catalogRevision, drawRequest, connected, session) {
        val advance = drawRequest != lastDrawRequest
        drawing = true
        try {
            if (connected && app != null && session != null) {
                val over = advance && from + 12 >= round
                val nextSeed = if (over) kotlin.random.Random.nextLong(1L shl 48) else seed
                val offset = if (over) 0 else if (advance) from + 12 else from
                playbackResult {
                    val result = session.request("GET", "/api/library/shelf?seed=$nextSeed&from=$offset")
                    val next = withContext(Dispatchers.Default) {
                        val base = app.activeBaseUrl()
                        val picks = result.getJSONArray("picks")
                        val wall = result.getJSONArray("wall")
                        NetworkRepository.LibraryShelf(List(picks.length()) { i ->
                            ClientApiService.parseTrackObject(picks.getJSONObject(i), base, "", app.playbackStore.state.value.qualityTier.key)
                        }, List(wall.length()) { i ->
                            val row = wall.getJSONObject(i)
                            ClientApiService.parseMirrorAlbum(row.put("title", row.optString("name")).put("cover_url", row.optString("cover")), base)
                        })
                    }
                    if (over && round > 0) app.playbackStore.showSuccess("这一轮翻完了，换了一轮新的")
                    shelf = next
                    seed = nextSeed
                    from = offset
                    round = result.optInt("round")
                }.onSuccess { return@LaunchedEffect }.onFailure {
                    if (advance) app.playbackStore.setErrorMessage(it.message ?: "换一批失败")
                }
            }
            mirrorRepository?.randomLibraryShelf(shelf.takeIf { advance })?.let { shelf = it }
        } finally {
            lastDrawRequest = drawRequest
            drawing = false
        }
    }
    val wallAlbums = shelf?.albums ?: remember(library.albums, drawRequest) {
        if (drawRequest == 0 || mirrorRepository != null) library.albums else library.albums.shuffled()
    }
    val lead = remember(library.albums, wallAlbums) {
        library.albums.take(15).firstOrNull { !it.coverUrl.isNullOrBlank() } ?: wallAlbums.firstOrNull()
    }
    WaterBackdrop(lead?.let { WaterPicture.Cover(it.coverUrl.orEmpty(), it.artwork) })
    val pickTracks = shelf?.tracks ?: remember(library.tracks, drawRequest) {
        (if (drawRequest == 0 || mirrorRepository != null) library.tracks else library.tracks.shuffled()).take(12)
    }
    val tracksById = remember(library.tracks) { library.tracks.associateBy(Track::id) }

    val allSongs = rememberAllSongs()
    val selection = rememberSongsSelection(allSongs)
    val bottomClearance = contentBottomClearance(hasNowBar = currentTrackId != null || selection.active)
    val homeListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val online = songsOnline(app, isLive)
    LaunchedEffect(allSongs, allSongs.request, library.catalogRevision, library.trackCount, online) {
        allSongs.load(app, mirrorRepository, library, online)
    }
    val allSongsScope = rememberCoroutineScope()
    var drawingSongs by remember { mutableStateOf(false) }
    val context = LocalContext.current

    LazyColumn(
        state = homeListState,
        flingBehavior = fling,
        contentPadding = PaddingValues(top = DesignTokens.Layout.controlSecondaryIconDp, bottom = bottomClearance),
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        // 顶行：与 PWA 曲库页一致，左对齐「播放到 本机 ▾」液态玻璃胶囊（x=18, y=24, h=44, r=22）
        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (!listen) Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DesignTokens.Layout.chipHeightDp)
                        .padding(horizontal = DesignTokens.Layout.gutterDp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .height(DesignTokens.Layout.chipHeightDp)
                            .spec(id = "library.outputChip", radius = DesignTokens.Layout.chipRadiusDp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        OutputPillBadge(activeOutput = activeOutput, onClick = onOpenOutputSheet)
                    }
                }
                if (library.tracks.isEmpty() && library.isSyncing) {
                    LoadingState(
                        title = "正在同步曲库…",
                        hint = "第一次打开要把曲库同步到这台手机，歌多的话需要一会儿",
                    )
                } else if (head?.expired == true || library.tracks.isEmpty() && head?.running != true && head?.from.isNullOrBlank()) {
                    val expired = head?.expired == true
                    val radius = DesignTokens.Layout.trackCoverRadiusDp
                    Column(Modifier.fillMaxWidth().spec(id = "library.notice", radius = radius)
                        .background(palette.elevated, RoundedCornerShape(radius)).padding(DesignTokens.Layout.gutterDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp)) {
                        Text(if (expired) "飞牛音乐的登录已失效" else "曲库还是空的", color = if (expired) palette.bad else palette.ink)
                        if (!expired) Text(when {
                            library.syncError != null -> "曲库没同步下来：${library.syncError}"
                            listen -> "曲库里还没有歌，可以去搜索已接入的音乐。"
                            canConfigure -> "连接飞牛音乐、Navidrome、Jellyfin 或 Emby，或者把音乐文件夹只读挂载到容器的 /music。"
                            else -> "请管理员在设置里连接曲库。"
                        }, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                        if (canConfigure) PwaButton(if (expired) "重新登录" else "去设置", small = true, onClick = onLibrarySettings)
                    }
                }
            }
        }

        // 曲库标题 + 副标题 + 搜索入口条（对齐 Library.tsx .lib-head 与 spec.json）
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DesignTokens.Layout.gutterDp),
            ) {
                if (!listen || library.tracks.isEmpty()) Spacer(Modifier.height(DesignTokens.Layout.space2xlDp))
                val titleStyle = TextStyle(
                    fontSize = DesignTokens.TypeSize.lyricIdleLineHeight,
                    lineHeight = 36.sp,
                    fontWeight = FontWeight(480),
                )
                val count = library.trackCount ?: library.tracks.size
                if (listen) Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXlDp),
                ) {
                    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f)) {
                        val label = "%,d 首歌".format(java.util.Locale.CHINA, count)
                        val compact = maxWidth < DesignTokens.Layout.gutterDp * label.length
                        val style = if (compact) titleStyle.copy(fontSize = DesignTokens.TypeSize.lyricActive) else titleStyle
                        Text(label, color = palette.inkBright, style = style, maxLines = 1,
                            modifier = Modifier.spec("library.title", font = style))
                    }
                    RandomPlay(app, count > 0)
                } else Box(
                    modifier = Modifier
                        .heightIn(min = DesignTokens.Layout.folderGlyphLargeDp)
                        .spec(id = "library.title", font = titleStyle),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = "%,d 首歌".format(java.util.Locale.CHINA, count),
                        color = palette.inkBright,
                        style = titleStyle,
                        modifier = Modifier.wholeLine(titleStyle),
                    )
                }
                Spacer(Modifier.height(DesignTokens.Layout.spaceLgDp))
                Box(
                    modifier = Modifier.heightIn(min = DesignTokens.Layout.controlSecondaryIconDp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    val subText = when {
                        library.tracks.isEmpty() -> "0 位歌手"
                        // 这台手机自己的首次同步，网页没有这一步
                        library.isSyncing && library.artists.isEmpty() -> "正在同步，歌手和专辑稍后出现"
                        else -> librarySubtitle(
                            albums = library.albumCount ?: library.albums.size,
                            artists = head?.artists ?: library.totalArtists(),
                            from = head?.from,
                            running = head?.running == true,
                            listening = listen,
                        )
                    }
                    Text(
                        text = subText,
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.body,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(DesignTokens.Layout.controlSecondaryIconDp))
                LiquidGlassSurface(
                    shape = RoundedCornerShape(DesignTokens.Layout.searchBoxRadiusDp),
                    elevation = DesignTokens.Layout.dockCapsulePaddingDp * 0,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DesignTokens.Layout.searchBoxHeightDp)
                        .spec(id = "library.search", radius = DesignTokens.Layout.searchBoxRadiusDp)
                        .clickable { onOpenSearch("") },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = DesignTokens.Layout.gutterDp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TfVectorIcon(icon = TfIcon.Search, tint = palette.ink2, size = DesignTokens.Layout.gutterDp)
                        Spacer(Modifier.width(DesignTokens.Layout.dockBottomMarginDp))
                        Text(
                            text = "歌名、歌手、专辑",
                            color = palette.ink3,
                            fontSize = DesignTokens.TypeSize.bodyLarge,
                        )
                    }
                }
                if (foldersReady) {
                    // 网页是标题区 6px 行距加入口上边距 10px
                    Spacer(Modifier.height(DesignTokens.Layout.space3xlDp))
                    LiquidGlassSurface(
                        shape = RoundedCornerShape(DesignTokens.Layout.folderToolbarRadiusDp),
                        elevation = 0.dp,
                        modifier = Modifier
                            .height(DesignTokens.Layout.folderToolbarHeightDp)
                            .clickable(onClick = onOpenFolders),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxHeight()
                                .padding(start = DesignTokens.Layout.space2xlDp, end = DesignTokens.Layout.folderPillRadiusDp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.folderTagRadiusDp),
                        ) {
                            FolderGlyphIcon(tint = palette.ink2, size = DesignTokens.Layout.space3xlDp)
                            Text(
                                text = "按文件夹浏览",
                                color = palette.inkBright,
                                fontSize = DesignTokens.TypeSize.folderBody,
                                fontWeight = FontWeight(520),
                                maxLines = 1,
                            )
                            TfVectorIcon(icon = TfIcon.ChevronRight, tint = palette.ink3, size = DesignTokens.Layout.spaceXlDp)
                        }
                    }
                }
            }
        }

        // 倾斜 -2.2° 三行缓慢横向自动漂移专辑封面墙 + 「换一批」（同网页：不到 12 张不摆墙）
        val showWall = wallAlbums.size > 11
        if (showWall) {
            item(key = "library_cover_wall") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(DesignTokens.Layout.space7xlDp))
                    DriftingCoverWall(
                        albums = wallAlbums,
                        onOpenAlbum = onOpenAlbum,
                    )
                    Spacer(Modifier.height(DesignTokens.Layout.folderRowIconDp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = DesignTokens.Layout.gutterDp),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LibraryMissingPill(
                            count = missingCount,
                            onClick = onOpenMissing,
                        )
                        RedrawPill(drawing, onClick = { drawRequest += 1 })
                    }
                }
            }
        } else if (missingCount > 0 && pickTracks.isEmpty()) {
            item(key = "library_missing_bar") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = DesignTokens.Layout.gutterDp,
                            end = DesignTokens.Layout.gutterDp,
                            top = DesignTokens.Layout.gutterDp,
                        ),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LibraryMissingPill(
                        count = missingCount,
                        onClick = onOpenMissing,
                    )
                }
            }
        }

        // 「收藏的」货架（4 行一页横滑分页）
        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 上面有“换一批”时，网页的留白小一些
                Spacer(Modifier.height(if (showWall) DesignTokens.Layout.folderRowIconDp else DesignTokens.Layout.chipHeightDp))
                ShelfHead(more = { ShelfMoreLink(text = "看全部", onClick = onOpenFavorites) }) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                            .clickable(onClick = onOpenFavorites),
                    ) {
                        CoverArtwork(
                            artwork = favorites.firstOrNull()?.artwork
                                ?: library.tracks.firstOrNull()?.artwork
                                ?: ArtworkPalette(palette.waterTop, palette.waterBot, palette.teal),
                            size = DesignTokens.Layout.folderGlyphLargeDp,
                            cornerRadius = DesignTokens.Layout.trackCoverRadiusDp,
                            coverUrl = rememberListCover(app, "favorites")
                                ?: favorites.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl
                                ?: library.tracks.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl,
                        )
                        Spacer(Modifier.width(DesignTokens.Layout.spaceLgDp))
                        ShelfTitle("收藏的", favoriteTotal?.toString() ?: "离线")
                    }
                    if (favorites.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = DesignTokens.Layout.folderGlyphLargeDp)
                                .clip(CircleShape)
                                .background(palette.ink.copy(alpha = if (palette.isDark) 0.15f else 0.10f))
                                .clickable { playFavorites() }
                                .padding(horizontal = DesignTokens.Layout.space3xlDp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        ) {
                            TfVectorIcon(
                                icon = TfIcon.Play,
                                tint = palette.ink,
                                size = DesignTokens.Layout.dockBottomMarginDp,
                            )
                            Text(
                                text = "播放收藏",
                                color = palette.ink,
                                fontSize = DesignTokens.TypeSize.folderNote,
                                fontWeight = FontWeight(520),
                                maxLines = 1,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(DesignTokens.Layout.space2xlDp))
                if (favorites.isNotEmpty()) {
                    val pages = remember(favorites) { favorites.take(12).chunked(4) }
                    val pagerState = rememberPagerState(pageCount = { pages.size })
                    HorizontalPager(
                        state = pagerState,
                        contentPadding = PaddingValues(horizontal = DesignTokens.Layout.gutterDp),
                        pageSpacing = DesignTokens.Layout.dockBottomMarginDp,
                        modifier = Modifier.fillMaxWidth(),
                    ) { pageIndex ->
                        val pageTracks = pages[pageIndex]
                        Column(modifier = Modifier.fillMaxWidth()) {
                            pageTracks.forEachIndexed { localIdx, track ->
                                val globalIdx = pageIndex * 4 + localIdx
                                val row = preview?.takeIf { page -> page.rows.any { !it.linked } }?.rows?.getOrNull(globalIdx)
                                val start = { playFavorites(globalIdx) }
                                if (row != null) FavoriteEntryRow(
                                    row = row, isCurrent = track.id == currentTrackId, onClick = start,
                                    onOpenMenu = { actions?.openEntryMenu?.invoke(track, start, null, null) ?: onOpenTrackMenu(track) },
                                ) else LibraryPagedTrackRow(
                                    track = track,
                                    isPlayingCurrent = track.id == currentTrackId,
                                    showDivider = localIdx < pageTracks.lastIndex,
                                    onClick = { playFavorites(globalIdx) },
                                    onToggleFavorite = { favoriteAction?.invoke(track) ?: onToggleFavorite(track.id) },
                                    onOpenMenu = { onOpenTrackMenu(track) },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 「歌单」货架（library.shelfTitle y=382.5, library.listTile x=18 y=436 w=136 h=172）
        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(DesignTokens.Layout.chipHeightDp))
                var importOpen by remember { mutableStateOf(false) }
                val importScope = rememberCoroutineScope()
                ShelfHead(
                    more = { ShelfMoreLink(text = "看全部", onClick = onOpenPlaylistsCatalog) },
                    gap = DesignTokens.Layout.spaceLgDp,
                ) {
                    ShelfTitle(
                        text = "歌单",
                        count = (library.playlists.size + library.neteasePlaylists.size).toString(),
                        specId = "library.shelfTitle",
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp)) {
                        ShelfQuietButton(createPlaylistTitle(library.playlistSources), onOpenCreatePlaylist)
                        ShelfQuietButton("导入") { importOpen = true }
                    }
                }
                if (importOpen) {
                    PlaylistImportDialog(
                        app = app,
                        onImported = { importScope.launch { app?.networkRepository?.refreshPlaylists() } },
                        onDismiss = { importOpen = false },
                    )
                }
                Spacer(Modifier.height(DesignTokens.Layout.gutterDp))
                val homeScope = rememberCoroutineScope()
                LazyRow(
                    contentPadding = PaddingValues(
                        start = DesignTokens.Layout.gutterDp,
                        end = DesignTokens.Layout.gutterDp,
                        bottom = DesignTokens.Layout.spaceXlDp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xlDp),
                ) {
                    keyedItemsIndexed(library.playlists.take(12), key = { _, it -> "pl_${it.id}" }) { idx, pl ->
                        PlaylistSquareTile(
                            playlist = pl,
                            markSpec = idx == 0,
                            onOpen = { onOpenPlaylist(pl.id) },
                            onPlay = {
                                homeScope.launch {
                                    loadPlayablePlaylist(app, mirrorRepository, tracksById, pl)
                                        .takeIf { it.isNotEmpty() }?.let { onPlayQueue(it, 0) }
                                }
                            },
                        )
                    }
                    // 同步来的网易云歌单不在曲库各来源的清单里，接在后面（同网页 `Playlists`）
                    keyedItemsIndexed(library.neteasePlaylists.take(12), key = { _, it -> "ne_${it.id}" }) { _, ne ->
                        PlaylistSquareTile(
                            playlist = ne.asPlaylist(),
                            subtitle = "网易云 · ${com.trackferry.nativeapp.core.grouped(ne.trackCount)} 首",
                            onOpen = { onOpenNeteasePlaylist(ne.id) },
                            onPlay = {
                                val ready = ne.entries.mapNotNull { it.track }
                                if (ready.isNotEmpty()) onPlayQueue(ready, 0) else homeScope.launch {
                                    loadPlayablePlaylist(app, mirrorRepository, tracksById, ne.asPlaylist())
                                        .takeIf { it.isNotEmpty() }?.let { onPlayQueue(it, 0) }
                                }
                            },
                        )
                    }
                }
            }
        }

        // 「随手翻到的」货架（对齐 Library.tsx:523-525，4 行一页横滑分页；无封面墙时把「缺歌 + 换一批」放在标题行右侧）
        if (pickTracks.isNotEmpty()) {
            item(key = "library_picks") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(DesignTokens.Layout.chipHeightDp))
                    if (showWall) {
                        // 没有按钮的标题行，网页只有字高
                        Box(
                            modifier = Modifier
                                .heightIn(min = DesignTokens.Layout.space6xlDp)
                                .padding(horizontal = DesignTokens.Layout.gutterDp),
                            contentAlignment = Alignment.CenterStart,
                        ) { ShelfTitle("随手翻到的") }
                        Spacer(Modifier.height(DesignTokens.Layout.gutterDp))
                    } else {
                        ShelfHead(
                            more = {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    LibraryMissingPill(count = missingCount, onClick = onOpenMissing)
                                    RedrawPill(drawing, onClick = { drawRequest += 1 }, compact = true)
                                }
                            },
                        ) { ShelfTitle("随手翻到的") }
                        Spacer(Modifier.height(DesignTokens.Layout.space2xlDp))
                    }
                    val pickPages = remember(pickTracks) { pickTracks.chunked(4) }
                    val pickPagerState = rememberPagerState(pageCount = { pickPages.size })
                    HorizontalPager(
                        state = pickPagerState,
                        contentPadding = PaddingValues(horizontal = DesignTokens.Layout.gutterDp),
                        pageSpacing = DesignTokens.Layout.dockBottomMarginDp,
                        modifier = Modifier.fillMaxWidth(),
                    ) { pageIndex ->
                        val pageTracks = pickPages[pageIndex]
                        Column(modifier = Modifier.fillMaxWidth()) {
                            pageTracks.forEachIndexed { localIdx, track ->
                                val globalIdx = pageIndex * 4 + localIdx
                                LibraryPagedTrackRow(
                                    track = track,
                                    isPlayingCurrent = track.id == currentTrackId,
                                    showDivider = localIdx < pageTracks.lastIndex,
                                    onClick = { onPlayQueue(pickTracks, globalIdx) },
                                    onToggleFavorite = { onToggleFavorite(track.id) },
                                    onOpenMenu = { onOpenTrackMenu(track) },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 「新到的专辑」货架（对齐 Library.tsx:529）
        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(DesignTokens.Layout.chipHeightDp))
                ShelfHead(
                    more = { ShelfMoreLink("看全部", label = "看全部专辑", arrow = true, onClick = onOpenAlbumsCatalog) },
                ) { ShelfTitle("新到的专辑") }
                Spacer(Modifier.height(DesignTokens.Layout.space3xlDp))
                val newest = remember(library.albums) { library.albums.take(15) }
                LazyRow(
                    contentPadding = PaddingValues(
                        start = DesignTokens.Layout.gutterDp,
                        end = DesignTokens.Layout.gutterDp,
                        bottom = DesignTokens.Layout.spaceMdDp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xlDp),
                ) {
                    keyedItems(newest, key = { it.id }) { album ->
                        AlbumSquareTile(
                            album = album,
                            size = DesignTokens.Layout.albumTileDp,
                            onClick = { onOpenAlbum(album.id) },
                        )
                    }
                }
            }
        }

        // 「歌手」货架：手机两行横滑（同网页），平板保留按宽度排的网格
        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(DesignTokens.Layout.chipHeightDp))
                ShelfHead(
                    more = { ShelfMoreLink("看全部", label = "看全部歌手", arrow = true, onClick = onOpenArtistsCatalog) },
                ) { ShelfTitle("歌手") }
                Spacer(Modifier.height(DesignTokens.Layout.space3xlDp))
                val artistCols = adaptiveGridColumns(phone = 3, tablet = 5, largeTablet = 6)
                if (artistCols <= 3) {
                    ArtistRail(library.artists, onOpenArtist)
                } else {
                    val artistRows = remember(library.artists, artistCols) {
                        library.artists.take(artistCols * 2).chunked(artistCols)
                    }
                    Column(
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space3xlDp),
                        modifier = Modifier.padding(horizontal = DesignTokens.Layout.gutterDp),
                    ) {
                        artistRows.forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXlDp),
                            ) {
                                rowItems.forEach { artist ->
                                    ArtistCircleTile(
                                        artist = artist,
                                        coverSize = 78.dp,
                                        onClick = { onOpenArtist(artist) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(artistCols - rowItems.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }

        allSongsSection(
            state = allSongs,
            selection = selection,
            knownTotal = library.trackCount,
            drawingSongs = drawingSongs,
            onRandom = {
                if (!drawingSongs) allSongsScope.launch {
                    drawingSongs = true
                    try { playLibraryRandom(context, app, isLive, library, onPlayQueue) } finally { drawingSongs = false }
                }
            },
            currentTrackId = currentTrackId,
            onPlayQueue = onPlayQueue,
            onToggleFavorite = onToggleFavorite,
            onOpenTrackMenu = onOpenTrackMenu,
            onSeeAll = onOpenTracksCatalog,
            onTurnPage = { page ->
                // 全部歌曲是最后一块：翻页时把标题行滚回顶部，再换这一页
                val head = homeListState.layoutInfo.totalItemsCount - allSongs.items.size - 2
                allSongsScope.launch { if (head >= 0) homeListState.scrollToItem(head) }
                selection.exit()
                allSongs.go(page)
            },
        )
    }
}

/** 从整个曲库随机取一批来放；连不上服务器时从本机已同步的里取。 */
internal suspend fun playLibraryRandom(
    context: android.content.Context,
    app: TrackFerryApp?,
    live: Boolean,
    library: LibrarySnapshot,
    onPlayQueue: (List<Track>, Int) -> Unit,
) {
    val songs = if (live && app != null) {
        app.apiService.getHereRandomList(
            app.activeBaseUrl(), app.serverConfig.value.deviceToken,
            app.playbackStore.state.value.qualityTier.key, libraryRandom = true,
        ).getOrNull()?.second.orEmpty()
    } else library.tracks.shuffled().take(ListRules.FOLLOW)
    if (songs.isEmpty()) {
        app?.playbackStore?.setErrorMessage("暂时没有可随机播放的歌曲")
    } else if (app != null) {
        app.haptics.mediumClick()
        app.playbackController.playQueue(songs, 0, shuffled = true)
    } else {
        onPlayQueue(songs, 0)
    }
}

// 已经填过服务器地址时，离线也有备用地址。恢复线路后要重新请求当前排序。
@Composable
internal fun songsOnline(app: TrackFerryApp?, live: Boolean): Boolean =
    live && app != null && app.routeStatus.collectAsState().value.kind != com.trackferry.nativeapp.model.RouteKind.Offline

private const val LOCAL_NAME_LIMIT = 5000
internal suspend fun <T> walkMirror(pageSize: Int, fetch: (JSONObject?, Int) -> NetworkRepository.CatalogPage<T>?, cursors: MutableMap<Int, JSONObject>, goal: Int, count: Int): List<T>? {
    var retriedReset = false
    var at = cursors.keys.filter { it <= goal }.maxOrNull() ?: 1
    while (true) {
        currentCoroutineContext().ensureActive()
        val got = fetch(cursors[at], pageSize) ?: return null
        if (got.reset) {
            if (retriedReset || at == 1) return null
            cursors.clear()
            at = 1
            retriedReset = true
            continue
        }
        if (got.rows.size != minOf(pageSize, count - (at - 1) * pageSize)) return null
        if (at == goal) return got.rows
        at++
        cursors[at] = got.next ?: return null
    }
}

private typealias TrackPageReader = (JSONObject?, Int) -> NetworkRepository.CatalogPage<Track>?

/**
 * 曲库最下方「全部歌曲」：与网页同一份服务端分页，手机一页 20 首，翻页只换这一页。
 * 几万首的曲库也只有一页在内存里；连不上服务器时退回本地已同步的曲库。
 */
internal class AllSongsState(private val pageSize: Int = PAGE_SIZE) {
    private var preferredSort by mutableStateOf("added")
    val sort get() = if (nameSortAvailable) preferredSort else "added"
    var page by mutableStateOf(1)
    var pages by mutableStateOf(1)
    var total by mutableStateOf(0)
    /** 已经读到过一页；没读到前先用曲库已知的总数。 */
    var loaded by mutableStateOf(false)
    var items by mutableStateOf<List<Track>>(emptyList())
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var nameSortAvailable by mutableStateOf(true)
        private set
    var request by mutableStateOf(0)
    private var wanted = 1
    private var retryRemote = false
    private var cursorRevision: Long? = null
    private var mirrorCursors = HashMap<Int, JSONObject>()

    fun go(target: Int) {
        wanted = target.coerceIn(1, pages.coerceAtLeast(1))
        request += 1
    }

    fun retry() { request++ }

    fun sortBy(next: String) {
        if (next == "name" && !nameSortAvailable) return
        if (next == preferredSort) {
            if (error != null || retryRemote) request++
            return
        }
        preferredSort = next
        wanted = 1
        request++
    }

    suspend fun load(
        app: TrackFerryApp?,
        mirror: NetworkRepository?,
        library: LibrarySnapshot,
        live: Boolean,
        fetchMirrorPage: TrackPageReader? = mirror?.let { it::trackPage },
    ) {
        loading = true
        val count = library.trackCount ?: library.tracks.size
        if (!live && count > LOCAL_NAME_LIMIT && sort == "name") wanted = 1
        nameSortAvailable = live || count <= LOCAL_NAME_LIMIT
        val target = wanted
        val sortKey = sort
        retryRemote = false
        if (live && app != null) {
            val result = AdminApiHelper.requestJson(app, "GET", "/api/library/tracks?page=$target&size=$pageSize&sort=$sortKey")
            val root = result.getOrNull()
            if (root != null && root.has("items")) {
                show(
                    ClientApiService.parseSearchJson(root.toString(), baseUrl = app.activeBaseUrl(), qualityKey = app.playbackStore.state.value.qualityTier.key),
                    root.optInt("page", target), root.optInt("pages", 1), root.optInt("total", 0),
                )
                return
            }
        }
        retryRemote = live
        val pageCount = ((count + pageSize - 1) / pageSize).coerceAtLeast(1)
        val goal = target.coerceIn(1, pageCount)
        // 只在成功回到主线程后提交游标。取消、失败时丢掉这次走过的部分。
        var cursors = if (cursorRevision == library.catalogRevision) mirrorCursors else hashMapOf()
        val rows = withContext(Dispatchers.IO) {
            when {
                count == 0 -> if (live) null else emptyList()
                sortKey == "name" && count > LOCAL_NAME_LIMIT -> null
                library.trackCount == null -> slice(library.tracks, goal, sortKey == "name")
                fetchMirrorPage == null -> null
                sortKey == "name" -> readByName(fetchMirrorPage, count, goal)
                else -> {
                    cursors = HashMap(cursors)
                    walkMirror(pageSize, fetchMirrorPage, cursors, goal, count)
                }
            }
        }
        if (rows == null) {
            if (!loaded) {
                total = count
                pages = pageCount
            }
            loading = false
            error = "没取到歌曲列表，点这里重试。"
            return
        }
        mirrorCursors = cursors
        cursorRevision = library.catalogRevision
        show(rows, goal, pageCount, count)
    }

    companion object {
        fun saver(size: Int) = androidx.compose.runtime.saveable.listSaver<AllSongsState, Any>(
            save = { listOf(it.page, it.preferredSort) },
            restore = { data -> AllSongsState(size).apply {
                page = data[0] as Int
                wanted = page
                preferredSort = data[1] as String
            } },
        )
        /** 手机一页 20 首，完整目录一页 50 首。 */
        const val PAGE_SIZE = ListRules.LIBRARY_PAGE
    }

    private fun slice(tracks: List<Track>, goal: Int, byName: Boolean): List<Track> {
        val ordered = if (byName) {
            val collator = java.text.Collator.getInstance(java.util.Locale.CHINA)
            tracks.sortedWith { a, b -> collator.compare(a.title, b.title) }
        } else tracks
        val start = (goal - 1) * pageSize
        return ordered.subList(start, minOf(start + pageSize, ordered.size)).toList()
    }

    private suspend fun readByName(fetch: TrackPageReader, count: Int, goal: Int): List<Track>? {
        val tracks = ArrayList<Track>(count)
        var after: JSONObject? = null
        while (tracks.size < count) {
            currentCoroutineContext().ensureActive()
            val limit = minOf(1000, count - tracks.size, LOCAL_NAME_LIMIT - tracks.size)
            val got = fetch(after, limit) ?: return null
            if (got.reset || got.rows.isEmpty() || got.rows.size > limit) return null
            tracks.addAll(got.rows)
            if (got.next == null) break
            if (tracks.size == count || got.next.toString() == after?.toString()) return null
            after = got.next
        }
        if (tracks.size != count) return null
        return slice(tracks, goal, true)
    }

    private fun show(rows: List<Track>, at: Int, pageCount: Int, count: Int) {
        items = rows
        page = at
        wanted = at
        pages = pageCount.coerceAtLeast(1)
        total = count
        loaded = true
        error = null
        loading = false
    }
}

@Composable
internal fun rememberAllSongs(size: Int = ListRules.LIBRARY_PAGE) =
    rememberSaveable(size, saver = AllSongsState.saver(size)) { AllSongsState(size) }

@Composable
internal fun rememberSongsSelection(state: AllSongsState) = rememberTrackSelection(
    "songs:" + state.sort + "/" + state.page, state.items, state.pages > 1,
)

private fun androidx.compose.foundation.lazy.LazyListScope.allSongsSection(
    state: AllSongsState,
    selection: TrackSelection,
    knownTotal: Int? = null,
    drawingSongs: Boolean,
    onRandom: () -> Unit,
    currentTrackId: String?,
    onPlayQueue: (List<Track>, Int) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onOpenTrackMenu: (Track) -> Unit,
    onSeeAll: () -> Unit,
    onTurnPage: (Int) -> Unit,
) {
    val nameSortAvailable = state.nameSortAvailable
    val shownTotal = if (state.loaded) state.total else knownTotal ?: state.total
    if (shownTotal == 0 && state.items.isEmpty() && state.error == null) return
    item(key = "all_songs_head") {
        val palette = LocalPalette.current
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = DesignTokens.Layout.gutterDp)) {
            Spacer(Modifier.height(DesignTokens.Layout.chipHeightDp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "全部歌曲",
                    color = palette.inkBright,
                    fontSize = DesignTokens.TypeSize.titleHero,
                    fontWeight = FontWeight(520),
                )
                Spacer(Modifier.width(DesignTokens.Layout.spaceSmDp))
                Text(
                    text = "%,d".format(shownTotal),
                    color = palette.ink3,
                    fontSize = DesignTokens.TypeSize.dockLabelLineHeight,
                )
                Spacer(Modifier.weight(1f))
                if (state.items.isNotEmpty()) {
                    Text(
                        text = if (drawingSongs) "取歌中" else "随机播放",
                        color = palette.stone,
                        fontSize = DesignTokens.TypeSize.caption,
                        modifier = Modifier
                            .clip(RoundedCornerShape(DesignTokens.Layout.spaceMdDp))
                            .clickable(enabled = !drawingSongs, onClick = onRandom)
                            .padding(horizontal = DesignTokens.Layout.spaceMdDp, vertical = DesignTokens.Layout.spaceSmDp),
                    )
                    Text(
                        text = "播放本页",
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption,
                        modifier = Modifier
                            .clip(RoundedCornerShape(DesignTokens.Layout.spaceMdDp))
                            .clickable { onPlayQueue(state.items, 0) }
                            .padding(horizontal = DesignTokens.Layout.spaceMdDp, vertical = DesignTokens.Layout.spaceSmDp),
                    )
                }
            }
            Spacer(Modifier.height(DesignTokens.Layout.spaceLgDp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BatchSelectButton(selection, state.items, state.pages > 1, DesignTokens.Layout.spaceLgDp)
                    // 排序：分段选择，选中项墨色实底
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(DesignTokens.Layout.spaceLgDp))
                            .background(palette.ink.copy(alpha = if (palette.isDark) 0.10f else 0.055f))
                            .padding(DesignTokens.Layout.spaceXsDp),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xsDp),
                    ) {
                        listOf("added" to "最近收录", "name" to "歌名").forEach { (key, label) ->
                            val enabled = key != "name" || nameSortAvailable
                            val on = state.sort == key && enabled
                            Text(
                                text = label,
                                color = when {
                                    on -> palette.bg
                                    enabled -> palette.ink2
                                    else -> palette.ink3.copy(alpha = 0.5f)
                                },
                                fontSize = DesignTokens.TypeSize.caption,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(DesignTokens.Layout.spaceSmDp))
                                    .background(if (on) palette.ink else Color.Transparent)
                                    .clickable(enabled = enabled) { state.sortBy(key) }
                                    .padding(horizontal = DesignTokens.Layout.space2xlDp, vertical = DesignTokens.Layout.spaceSmDp),
                            )
                        }
                    }
                }
                ShelfMoreLink("看全部", label = "看全部歌曲", arrow = true, onClick = onSeeAll)
            }
            if (!nameSortAvailable) {
                Text(
                    text = "断网时按名称排序不可用",
                    color = palette.ink3,
                    fontSize = DesignTokens.TypeSize.caption,
                    modifier = Modifier.padding(top = DesignTokens.Layout.spaceXsDp),
                )
            }
            Spacer(Modifier.height(DesignTokens.Layout.spaceSmDp))
            state.error?.let {
                Text(text = it, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
                PwaButton("重试", small = true, onClick = state::retry)
            }
            if (state.items.isEmpty() && state.error == null) {
                LoadingState("正在加载歌曲…")
            }
        }
    }
    allSongsRows(state, selection, DesignTokens.Layout.gutterDp, currentTrackId, onPlayQueue, onToggleFavorite, onOpenTrackMenu, onTurnPage)
}

/** 当前页的歌和下面的翻页条；曲库页最下方和「全部歌曲」目录页共用。 */
internal fun androidx.compose.foundation.lazy.LazyListScope.allSongsRows(
    state: AllSongsState,
    selection: TrackSelection,
    side: androidx.compose.ui.unit.Dp,
    currentTrackId: String?,
    onPlayQueue: (List<Track>, Int) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onOpenTrackMenu: (Track) -> Unit,
    onTurnPage: (Int) -> Unit,
) {
    val rows = state.items
    keyedItemsIndexed(rows, key = { _, it -> "all_songs_" + it.id }) { idx, track ->
        Box(
            modifier = Modifier
                .padding(horizontal = side)
                .graphicsLayer { alpha = if (state.loading) 0.55f else 1f },
        ) {
            LibraryPagedTrackRow(
                selection = selection,
                track = track,
                isPlayingCurrent = track.id == currentTrackId,
                showDivider = idx < rows.lastIndex,
                onClick = { onPlayQueue(rows, idx) },
                onToggleFavorite = { onToggleFavorite(track.id) },
                onOpenMenu = { onOpenTrackMenu(track) },
            )
        }
    }
    item(key = "all_songs_pager") {
        if (state.pages > 1) AllSongsPager(state.page, state.pages, onTurnPage)
    }
}

@Composable
internal fun AllSongsPager(page: Int, pages: Int, onTurnPage: (Int) -> Unit) {
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val palette = LocalPalette.current
    var draft by remember(page) { mutableStateOf(page.toString()) }
    val well = palette.ink.copy(alpha = if (palette.isDark) 0.10f else 0.055f)
    @Composable
    fun PagerButton(label: String, enabled: Boolean, target: Int) {
        Text(
            text = label,
            color = if (enabled) palette.ink else palette.ink3.copy(alpha = 0.5f),
            fontSize = DesignTokens.TypeSize.caption,
            fontWeight = FontWeight(520),
            modifier = Modifier
                .clip(RoundedCornerShape(DesignTokens.Layout.spaceLgDp))
                .background(well)
                .clickable(enabled = enabled) { keyboard?.hide(); onTurnPage(target) }
                .padding(horizontal = DesignTokens.Layout.spaceMdDp, vertical = DesignTokens.Layout.spaceMdDp),
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = DesignTokens.Layout.space3xlDp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp, Alignment.CenterHorizontally),
    ) {
        PagerButton("上一页", page > 1, page - 1)
        // 页码框：输入页码后按键盘上的「前往」跳页
        BasicTextField(
            value = draft,
            onValueChange = { v -> draft = v.filter(Char::isDigit).take(6) },
            singleLine = true,
            textStyle = TextStyle(color = palette.ink, fontSize = DesignTokens.TypeSize.caption, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(palette.ink),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                imeAction = androidx.compose.ui.text.input.ImeAction.Go,
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = {
                keyboard?.hide()
                val target = draft.toIntOrNull()
                if (target != null && target in 1..pages && target != page) onTurnPage(target)
                else draft = page.toString()
            }),
            modifier = Modifier
                .weight(1f, fill = false).width(DesignTokens.Layout.nowBarHeightDp)
                .semantics { contentDescription = "跳转到页码" }
                .clip(RoundedCornerShape(DesignTokens.Layout.spaceMdDp))
                .background(well)
                .padding(vertical = DesignTokens.Layout.spaceMdDp),
        )
        Text(text = "/ ${pages}", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
        PagerButton("跳转", draft.toIntOrNull()?.let { it in 1..pages && it != page } == true, draft.toIntOrNull() ?: page)
        PagerButton("下一页", page < pages, page + 1)
    }
}

/**
 * 倾斜 -2.2° 三行缓慢横向自动漂移专辑封面墙（对齐 Library.tsx 的 Wall）。
 * 每行各摆自己的一批，同一张封面只为接上循环才在行尾重复；屏上最多三十来张，不随曲库变大。
 */
@Composable
private fun DriftingCoverWall(
    albums: List<Album>,
    onOpenAlbum: (String) -> Unit,
) {
    val palette = LocalPalette.current
    val density = LocalDensity.current
    val tileSizeDp = DesignTokens.Layout.coverWallTileDp
    val spacingDp = DesignTokens.Layout.space2xlDp
    val stepPx = with(density) { (tileSizeDp + spacingDp).toPx() }
    val rows = remember(albums) { coverWallRows(albums) }
    val tabActive = LocalTabActive.current
    val infinite = if (tabActive) rememberInfiniteTransition(label = "CoverWallDrift") else null

    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(DesignTokens.Layout.coverWallHeightDp)
            .clipToBounds(),
    ) {
        val wallWidth = maxWidth
        Column(
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp),
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.Center)
                .graphicsLayer {
                    rotationZ = -2.2f
                    scaleX = 1.03f
                    scaleY = 1.03f
                },
        ) {
            rows.forEachIndexed { rowIndex, rowAlbums ->
                // 每张走 6 秒，和网页一样快
                val progress = infinite?.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = rowAlbums.size * 6000, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart,
                    ),
                    label = "CoverWallOffset",
                )
                val cyclePx = stepPx * rowAlbums.size
                val copies = kotlin.math.ceil(wallWidth / ((tileSizeDp + spacingDp) * rowAlbums.size)).toInt() + 1
                val reverse = rowIndex % 2 == 1
                Row(
                    horizontalArrangement = Arrangement.spacedBy(spacingDp),
                    modifier = Modifier
                        .wrapContentWidth(align = Alignment.Start, unbounded = true)
                        .graphicsLayer {
                            val p = progress?.value ?: 0f
                            translationX = if (reverse) -(1f - p) * cyclePx else -p * cyclePx
                        },
                ) {
                    repeat(copies) { copy ->
                        rowAlbums.forEach { album ->
                            Box(
                                modifier = Modifier
                                    .requiredSize(tileSizeDp)
                                    .clip(RoundedCornerShape(DesignTokens.Layout.spaceXsDp))
                                    // 接循环用的那几份不重复念
                                    .then(if (copy > 0) Modifier.clearAndSetSemantics {} else Modifier)
                                    .semantics { contentDescription = "${album.title}，${album.artist}" }
                                    .clickable { onOpenAlbum(album.id) },
                            ) {
                                CoverArtwork(
                                    artwork = album.artwork,
                                    size = tileSizeDp,
                                    cornerRadius = DesignTokens.Layout.spaceXsDp,
                                    coverUrl = album.coverUrl,
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .align(Alignment.BottomCenter)
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)),
                                            ),
                                        )
                                        .padding(horizontal = 5.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        text = album.title,
                                        color = Color.White.copy(alpha = 0.92f),
                                        fontSize = 9.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.clearAndSetSemantics {},
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        // 左右柔边渐隐
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(18.dp)
                .align(Alignment.CenterStart)
                .background(Brush.horizontalGradient(listOf(palette.bg.copy(alpha = 0.72f), Color.Transparent))),
        )
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(18.dp)
                .align(Alignment.CenterEnd)
                .background(Brush.horizontalGradient(listOf(Color.Transparent, palette.bg.copy(alpha = 0.72f)))),
        )
    }
}

@Composable
private fun LibraryPagedTrackRow(
    selection: TrackSelection? = null,
    track: Track,
    isPlayingCurrent: Boolean,
    showDivider: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenMenu: () -> Unit,
) {
    val palette = LocalPalette.current
    val actions = LocalTrackFerryActions.current
    val menu = { actions?.openEntryMenu?.invoke(track, onClick, null, null) ?: onOpenMenu() }
    val batch = selection?.let { batchRow(it, track) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = DesignTokens.Layout.dockHeightDp)
                .then(batch?.modifier ?: Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .combinedClickable(onClick = onClick, onLongClick = menu))
                .padding(vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.size(DesignTokens.Layout.trackCoverSizeDp)) {
                CoverArtwork(
                    artwork = track.artwork,
                    size = DesignTokens.Layout.trackCoverSizeDp,
                    cornerRadius = DesignTokens.Layout.spaceXsDp,
                    coverUrl = track.coverUrl,
                )
                if (isPlayingCurrent) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(DesignTokens.Layout.spaceXsDp))
                            .background(Color.Black.copy(alpha = 0.48f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        PlayingEqBars(
                            color = Color.White,
                            barWidth = DesignTokens.Layout.dockCapsulePaddingDp * 0.6f,
                            maxHeight = DesignTokens.Layout.dockBottomMarginDp,
                        )
                    }
                }
                // 1:1 对齐 PWA app.css:687 `.play-btn { background: var(--ink); color: var(--ink-inv); }`
                if (batch == null) Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(
                            x = DesignTokens.Layout.spaceSmDp,
                            y = DesignTokens.Layout.spaceSmDp,
                        )
                        .size(DesignTokens.Layout.dockLensRadiusDp)
                        .clip(CircleShape)
                        .background(palette.ink)
                        .clickable(onClick = onClick),
                    contentAlignment = Alignment.Center,
                ) {
                    TfVectorIcon(
                        icon = TfIcon.Play,
                        tint = palette.inkInv,
                        size = DesignTokens.Layout.playerCoverRadiusDp,
                        modifier = Modifier.offset(x = DesignTokens.Glass.borderWidth),
                    )
                }
            }
            Spacer(Modifier.width(DesignTokens.Layout.spaceLgDp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = if (isPlayingCurrent) {
                        if (batch?.checked == true) palette.stoneHi else palette.stone
                    } else palette.inkBright,
                    fontSize = DesignTokens.TypeSize.body,
                    fontWeight = if (isPlayingCurrent) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                MvLine(track, interactive = batch == null) {
                    LibraryCredits(track.artist, track, showAlbum = true, interactive = batch == null)
                }
            }
            if (batch != null) {
                Spacer(Modifier.width(DesignTokens.Layout.folderTouchDp))
                BatchCheck(batch, DesignTokens.Layout.folderTouchDp)
            } else {
                Box(
                    modifier = Modifier
                        .size(DesignTokens.Layout.folderTouchDp)
                        .clip(CircleShape)
                        .iconButton((if (track.isFavorite) "取消收藏" else "收藏") + track.title, onClick = onToggleFavorite),
                    contentAlignment = Alignment.Center,
                ) {
                    TfVectorIcon(
                        icon = if (track.isFavorite) TfIcon.HeartFilled else TfIcon.HeartOutline,
                        tint = if (track.isFavorite) palette.heart else palette.ink3,
                        size = DesignTokens.Layout.gutterDp,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(DesignTokens.Layout.folderTouchDp)
                        .clip(CircleShape)
                        .iconButton("${track.title}，更多操作", onClick = menu),
                    contentAlignment = Alignment.Center,
                ) {
                    TfVectorIcon(icon = TfIcon.MoreDots, tint = palette.ink3, size = DesignTokens.Layout.deviceIconDp)
                }
            }
        }
        // 分隔线占 1，最后一行也留着，和网页每行一样高
        Box(modifier = Modifier.fillMaxWidth().height(DesignTokens.Layout.hairlineDp)) {
            if (showDivider) Box(Modifier.fillMaxWidth().height(DesignTokens.Layout.folderDividerDp).background(palette.lineSoft))
        }
    }
}

@Composable
internal fun PlaylistSquareTile(
    playlist: Playlist,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    markSpec: Boolean = false,
    subtitle: String = playlist.fromLabel,
) {
    val palette = LocalPalette.current
    val coverRadius = 14.dp
    val customCover = rememberListCover(LocalContext.current.applicationContext as? TrackFerryApp, playlist.guid.ifBlank { playlist.id })
    Column(
        modifier = modifier
            .width(136.dp)
            .heightIn(min = 172.dp)
            .then(if (markSpec) Modifier.spec(id = "library.listTile") else Modifier)
            .clickable(onClick = onOpen),
    ) {
        Box(
            modifier = Modifier
                .size(136.dp)
                .then(if (markSpec) Modifier.spec(id = "library.listCover", radius = coverRadius) else Modifier),
        ) {
            CoverArtwork(artwork = playlist.artwork, size = 136.dp, cornerRadius = coverRadius, coverUrl = customCover ?: playlist.coverUrl)
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(DesignTokens.Layout.folderSearchHeightDp)
                    .clip(CircleShape)
                    .background(palette.bg.copy(alpha = 0.72f))
                    .semantics { contentDescription = "播放歌单${playlist.name}" }
                    .clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                TfVectorIcon(icon = TfIcon.Play, tint = palette.ink, size = 14.dp)
            }
        }
        Spacer(Modifier.height(DesignTokens.Layout.spaceLgDp))
        Text(
            text = playlist.name,
            color = palette.inkBright,
            fontSize = DesignTokens.TypeSize.body,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) Text(
            text = subtitle, color = palette.ink3, fontSize = DesignTokens.TypeSize.caption,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AlbumSquareTile(
    album: Album,
    size: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    Column(
        modifier = modifier
            .width(size)
            .clickable(onClick = onClick),
    ) {
        CoverArtwork(artwork = album.artwork, size = size, cornerRadius = DesignTokens.Layout.spaceXsDp, coverUrl = album.coverUrl)
        Spacer(Modifier.height(DesignTokens.Layout.spaceXlDp))
        Text(
            text = album.title,
            color = palette.inkBright,
            fontSize = DesignTokens.TypeSize.body,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = album.artist,
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.caption,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 歌手两行横滑：先上后下、再往右；不到 7 位时一屏三列，多了露出半个提示还能划。 */
@Composable
private fun ArtistRail(artists: List<Artist>, onOpenArtist: (Artist) -> Unit) {
    val shown = remember(artists) { artists.take(24) }
    val columns = remember(shown) { if (shown.size <= 3) shown.map(::listOf) else shown.chunked(2) }
    val gap = DesignTokens.Layout.space3xlDp
    val room = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp - DesignTokens.Layout.gutterDp * 2
    val tile = if (shown.size > 6) (room - gap * 3) / 3.4f else (room - gap * 2) / 3
    LazyRow(
        contentPadding = PaddingValues(
            start = DesignTokens.Layout.gutterDp,
            end = DesignTokens.Layout.gutterDp,
            bottom = DesignTokens.Layout.spaceMdDp,
        ),
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        keyedItems(columns, key = { it.first().id }) { pair ->
            Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp)) {
                pair.forEach { artist ->
                    ArtistCircleTile(artist, tile, { onOpenArtist(artist) }, Modifier.width(tile))
                }
            }
        }
    }
}

@Composable
private fun ArtistCircleTile(
    artist: Artist,
    coverSize: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.clickable(onClick = onClick),
    ) {
        CoverArtwork(artwork = artist.artwork, size = coverSize, cornerRadius = coverSize / 2, coverUrl = artist.coverUrl)
        Spacer(Modifier.height(DesignTokens.Layout.spaceMdDp))
        Text(
            text = artist.name,
            color = palette.inkBright,
            fontSize = DesignTokens.TypeSize.body,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Text(
            text = "%,d 首".format(java.util.Locale.CHINA, artist.trackCount),
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.folderSmall,
            lineHeight = DesignTokens.TypeSize.folderSmallLineHeight,
            maxLines = 1,
        )
    }
}

/** 货架标题行：左边标题和按钮，右边「看全部」。大字号下左边换行，右边的入口始终在屏内。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ShelfHead(
    more: @Composable () -> Unit,
    gap: Dp = DesignTokens.Layout.space2xlDp,
    content: @Composable androidx.compose.foundation.layout.FlowRowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DesignTokens.Layout.chipHeightDp)
            .padding(horizontal = DesignTokens.Layout.gutterDp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        androidx.compose.foundation.layout.FlowRow(
            modifier = Modifier.weight(1f),
            itemVerticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap),
            content = content,
        )
        more()
    }
}

@Composable
private fun ShelfTitle(text: String, count: String? = null, specId: String? = null) {
    val palette = LocalPalette.current
    val style = TextStyle(
        fontSize = DesignTokens.TypeSize.titleHero,
        fontWeight = FontWeight(520),
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text,
            color = palette.inkBright,
            style = style,
            // 字盒和网页一样 27 高，换字体也不挪位置
            modifier = Modifier
                .then(if (specId != null) Modifier.spec(id = specId, font = style) else Modifier)
                .heightIn(min = DesignTokens.Layout.dockLensRadiusDp)
                .wrapContentHeight(),
        )
        if (count != null) {
            Spacer(Modifier.width(DesignTokens.Layout.spaceLgDp))
            Text(text = count, color = palette.ink3, fontSize = DesignTokens.TypeSize.body, maxLines = 1)
        }
    }
}

/** 标题行里没有底色的小按钮（网页 .btn-quiet.btn-small）。 */
@Composable
private fun ShelfQuietButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = DesignTokens.Layout.folderGlyphLargeDp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = DesignTokens.Layout.space3xlDp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = LocalPalette.current.ink2,
            fontSize = DesignTokens.TypeSize.folderNote,
            fontWeight = FontWeight(520),
            maxLines = 1,
        )
    }
}

/** 「换一批」。放在标题行里时用小一号的 [compact]，和网页一样。 */
@Composable
private fun RedrawPill(drawing: Boolean, onClick: () -> Unit, compact: Boolean = false) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier
            .heightIn(min = if (compact) DesignTokens.Layout.folderSearchHeightDp else DesignTokens.Layout.chipHeightDp)
            .clip(CircleShape)
            .background(palette.ink.copy(alpha = 0.10f))
            .border(DesignTokens.Glass.borderWidth * 0.65f, palette.ink.copy(alpha = 0.16f), CircleShape)
            .clickable(enabled = !drawing, onClick = onClick)
            .padding(horizontal = if (compact) DesignTokens.Layout.folderGlyphSmallDp else DesignTokens.Layout.gutterDp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(
            if (compact) DesignTokens.Layout.spaceSmDp else DesignTokens.Layout.folderIndentDp,
        ),
    ) {
        if (drawing) PlaybackSpinner() else TfVectorIcon(icon = TfIcon.Refresh, tint = palette.ink2, size = DesignTokens.Layout.space3xlDp)
        Text(
            text = "换一批",
            color = palette.ink,
            fontSize = if (compact) DesignTokens.TypeSize.folderNote else DesignTokens.TypeSize.body,
            fontWeight = FontWeight(520),
            maxLines = 1,
        )
    }
}

/** 按得到的范围有 44 高，看得见的只有字。 */
@Composable
private fun ShelfMoreLink(text: String, label: String = text, arrow: Boolean = false, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier
            .heightIn(min = DesignTokens.Layout.chipHeightDp)
            .semantics { contentDescription = label }
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXsDp),
    ) {
        Text(
            text = text,
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.body,
            maxLines = 1,
            modifier = Modifier.clearAndSetSemantics {},
        )
        if (arrow) TfVectorIcon(icon = TfIcon.ChevronRight, tint = palette.ink2, size = DesignTokens.Layout.space3xlDp)
    }
}

@Composable
internal fun CatalogFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
) {
    val palette = LocalPalette.current
    LiquidGlassSurface(
        shape = RoundedCornerShape(20.dp),
        elevation = 3.dp,
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TfVectorIcon(icon = TfIcon.Search, tint = palette.ink3, size = 16.dp)
            Spacer(Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(placeholder, color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = palette.inkBright, fontSize = DesignTokens.TypeSize.caption),
                    cursorBrush = SolidColor(palette.stone),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .clickable { onQueryChange("") },
                    contentAlignment = Alignment.Center,
                ) {
                    TfVectorIcon(icon = TfIcon.Close, tint = palette.ink2, size = 13.dp)
                }
            }
        }
    }
}

/**
 * 统一液态玻璃返回胶囊：`‹ 更多` / `‹ 曲库`，内容严格垂直居中。
 */
@Composable
fun GlassBackPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    LiquidGlassSurface(
        shape = RoundedCornerShape(DesignTokens.Layout.folderToolbarRadiusDp),
        elevation = DesignTokens.Layout.spaceXsDp,
        modifier = modifier
            .height(DesignTokens.Layout.folderToolbarHeightDp)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .padding(start = DesignTokens.Layout.spaceLgDp, end = DesignTokens.Layout.space2xlDp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TfVectorIcon(icon = TfIcon.Back, tint = palette.ink, size = DesignTokens.Layout.space3xlDp)
            Spacer(Modifier.width(DesignTokens.Layout.spaceXsDp))
            Text(
                text = label,
                color = palette.ink,
                fontSize = DesignTokens.TypeSize.folderNote,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/**
 * 用 [SubPageFloatingTopBar] 的页面，列表都要加上它：滚到顶栏后面的内容自己淡出，露出原来的水面背景。
 * 网页在这里叠模糊；页面里不开实时模糊，盖底色又和水面接不上，所以不画底，只让内容消失。
 * 返回键底边以上全透明，到内容静止时的起点（状态栏下 64）恢复，没滚动时什么都不变。
 */
@Composable
internal fun Modifier.fadeUnderTopBar(): Modifier {
    val status = WindowInsets.statusBars
    return drawWithContent {
        val top = status.getTop(this)
        val gone = top + (DesignTokens.Layout.spaceMdDp + DesignTokens.Layout.folderToolbarHeightDp).toPx()
        val whole = top + (DesignTokens.Layout.updateBadgeDp + DesignTokens.Layout.spaceMdDp).roundToPx().toFloat()
        clipRect(top = whole) { this@drawWithContent.drawContent() }
        // 只有顶上这一条进离屏图层，不为它把整页都录一遍
        drawContext.canvas.saveLayer(Rect(0f, 0f, size.width, whole), Paint())
        clipRect(bottom = whole) { this@drawWithContent.drawContent() }
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, gone / whole to Color.Transparent, 1f to Color.Black, endY = whole),
            size = Size(size.width, whole),
            blendMode = BlendMode.DstIn,
        )
        drawContext.canvas.restore()
    }
}

/**
 * 移动端二级页固定悬浮顶栏（复刻 PWA `.topbar` + `.crumb` + `.topbar-sub-title`）：
 * - 左侧固定悬浮 `< 更多` 液态玻璃返回胶囊，绝不随列表滚飞；
 * - 页面向下滚动后，正中央平滑淡入上浮居中页名，点击页名一键平滑回顶；
 * - 自己不画底色，页面的列表用 [fadeUnderTopBar] 让出位置。
 */
@Composable
fun SubPageFloatingTopBar(
    title: String,
    scrolled: Boolean,
    backLabel: String = "更多",
    onBack: () -> Unit,
    onScrollTop: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val solidAlpha by animateFloatAsState(
        targetValue = if (scrolled) 1f else 0f,
        animationSpec = tween(220),
        label = "SubTopBarSolid",
    )
    val titleShiftPx = with(LocalDensity.current) { DesignTokens.Layout.spaceXsDp.toPx() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(
                start = DesignTokens.Layout.space3xlDp,
                end = DesignTokens.Layout.space3xlDp,
                top = DesignTokens.Layout.spaceMdDp,
                bottom = DesignTokens.Layout.spaceLgDp,
            ),
    ) {
        GlassBackPill(
            label = backLabel,
            onClick = onBack,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        if (title.isNotBlank() && solidAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .height(DesignTokens.Layout.folderToolbarHeightDp)
                    .clip(RoundedCornerShape(DesignTokens.Layout.folderToolbarRadiusDp))
                    .graphicsLayer {
                        alpha = solidAlpha
                        translationY = (1f - solidAlpha) * titleShiftPx
                    }
                    .then(
                        if (scrolled && onScrollTop != null) {
                            Modifier.clickable(onClick = onScrollTop)
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = DesignTokens.Layout.spaceXlDp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = title,
                    color = palette.ink,
                    fontSize = DesignTokens.TypeSize.body,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 顶行输出胶囊：`播放到 本机 ▾`，内容严格垂直居中。
 */
@Composable
fun OutputPillBadge(
    activeOutput: OutputTarget,
    onClick: () -> Unit,
) {
    if (LocalListening.current) {
        val app = LocalContext.current.applicationContext as? TrackFerryApp
        if (app?.playbackStore?.state?.collectAsState()?.value?.currentTrack != null)
            ListenPill("播放列表", "M4 6h10M4 11h8M4 16h5M19 4v12a3 3 0 1 1-3-3h3M19 4l3 1", "listen.detail.queue", onClick)
        return
    }
    val palette = LocalPalette.current
    LiquidGlassSurface(
        shape = RoundedCornerShape(DesignTokens.Layout.chipRadiusDp),
        elevation = DesignTokens.Layout.spaceXsDp,
        modifier = Modifier
            .height(DesignTokens.Layout.chipHeightDp)
            .semantics { contentDescription = "播放到：${activeOutput.name}" }
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = DesignTokens.Layout.space3xlDp)
                .clearAndSetSemantics {},
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.folderIndentDp),
        ) {
            OutputDeviceGlyph(
                kind = activeOutput.kind,
                tint = palette.ink2,
                iconSize = DesignTokens.Layout.deviceIconDp,
            )
            Text(text = "播放到", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption, maxLines = 1)
            Text(
                text = activeOutput.name,
                color = palette.inkBright,
                fontSize = DesignTokens.TypeSize.body,
                fontWeight = FontWeight(520),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // 音箱名字很长时收住，不把整个按钮顶出屏幕
                modifier = Modifier.widthIn(max = DesignTokens.Layout.albumTileDp),
            )
            SvgPathIcon(
                pathData = "M2 7l10 10 10-10",
                tint = palette.ink2.copy(alpha = 0.6f),
                size = DesignTokens.Layout.folderPillRadiusDp,
            )
        }
    }
}

/**
 * 正在播三柱跳动 EQ 动画组件（供曲库、榜单、搜索共用）。
 */
@Composable
fun PlayingEqBars(
    color: Color,
    barWidth: Dp = 2.5.dp,
    maxHeight: Dp = 14.dp,
    modifier: Modifier = Modifier,
) {
    if (!LocalTabActive.current) return
    val infinite = rememberInfiniteTransition(label = "PlayingEq")
    // 只拿 State，不在组合阶段读值：柱高在绘制阶段取，跳动时零重组零重排
    val h1 = infinite.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(420), RepeatMode.Reverse),
        label = "EqBar1",
    )
    val h2 = infinite.animateFloat(
        initialValue = 0.9f,
        targetValue = 0.28f,
        animationSpec = infiniteRepeatable(tween(340), RepeatMode.Reverse),
        label = "EqBar2",
    )
    val h3 = infinite.animateFloat(
        initialValue = 0.4f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(500), RepeatMode.Reverse),
        label = "EqBar3",
    )
    Row(
        modifier = modifier.height(maxHeight),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        listOf(h1, h2, h3).forEach { frac ->
            Box(
                modifier = Modifier
                    .width(barWidth)
                    .fillMaxHeight()
                    .drawBehind {
                        val h = size.height * frac.value
                        val r = 1.dp.toPx()
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(0f, size.height - h),
                            size = Size(size.width, h),
                            cornerRadius = CornerRadius(r, r),
                        )
                    },
            )
        }
    }
}

/**
 * 正版彩色平台与 Subsonic 服务器图标（委托给全局统一 `SourceBadgeIcon`）。
 */
@Composable
fun PlatformDrawableIcon(
    platformKeyOrName: String,
    size: Dp = 16.dp,
    modifier: Modifier = Modifier,
    origin: String? = null,
    brand: String? = null,
) {
    SourceBadgeIcon(
        source = platformKeyOrName,
        origin = origin,
        brand = brand,
        size = size,
        modifier = modifier,
    )
}

@Composable
fun TrackListRow(
    track: Track,
    isPlayingCurrent: Boolean,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(DesignTokens.Layout.trackCoverSizeDp)) {
            CoverArtwork(
                artwork = track.artwork,
                size = DesignTokens.Layout.trackCoverSizeDp,
                cornerRadius = DesignTokens.Layout.trackCoverRadiusDp,
                coverUrl = track.coverUrl,
            )
            if (isPlayingCurrent) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                        .background(Color.Black.copy(alpha = 0.48f)),
                    contentAlignment = Alignment.Center,
                ) {
                    PlayingEqBars(color = Color.White, barWidth = 2.5.dp, maxHeight = 14.dp)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = if (isPlayingCurrent) palette.stone else palette.inkBright,
                fontSize = DesignTokens.TypeSize.body,
                fontWeight = if (isPlayingCurrent) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (track.durationMs > 0L) "${track.artist} · ${formatDuration(track.durationMs)}" else track.artist,
                color = palette.ink2,
                fontSize = DesignTokens.TypeSize.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailing != null) {
            trailing()
        } else {
            TfVectorIcon(icon = TfIcon.MoreDots, tint = palette.ink3, size = 18.dp)
        }
    }
}

/** 列表里没有这张歌单：先去服务端读一遍，读完还没有才说找不到。 */
@Composable
private fun MissingPlaylist(id: String, read: suspend () -> Result<*>?, onBack: () -> Unit) {
    var done by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id) {
        read()
        done = true
    }
    if (done) LibraryNotFound("找不到这张歌单", onBack) else LoadingState("正在读取歌单…")
}

@Composable
private fun LibraryNotFound(text: String, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = DesignTokens.Layout.gutterDp),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space3xlDp),
    ) {
        LibraryBackLink(label = LocalLibraryBackLabel.current, onClick = onBack)
        Text(text, color = LocalPalette.current.ink2, fontSize = DesignTokens.TypeSize.body)
    }
}
