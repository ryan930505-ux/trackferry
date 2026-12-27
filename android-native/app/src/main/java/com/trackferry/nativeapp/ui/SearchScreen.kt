package com.trackferry.nativeapp.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import com.trackferry.nativeapp.network.AdminApiHelper
import com.trackferry.nativeapp.network.ClientApiService
import java.net.URLEncoder
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.core.PinyinSearch
import com.trackferry.nativeapp.core.SourceCatalog
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LiquidGlassSurface
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfMotion
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.design.rememberIosFlingBehavior
import com.trackferry.nativeapp.design.spec
import com.trackferry.nativeapp.model.Album
import com.trackferry.nativeapp.model.Artist
import com.trackferry.nativeapp.model.LibrarySnapshot
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.model.titleWithAlso
import com.trackferry.nativeapp.stage.CoverArtwork

@Composable
fun SearchScreen(
    library: LibrarySnapshot,
    currentTrackId: String?,
    activeOutput: OutputTarget,
    onlineSearchProvider: (String) -> List<Track>,
    onOpenOutputSheet: () -> Unit,
    onPlayTrack: (Track) -> Unit,
    onEnqueueNext: (Track) -> Unit,
    initialQuery: String = "",
    onConsumeInitialQuery: () -> Unit = {},
    onOpenArtist: (Artist) -> Boolean = { false },
    onOpenAlbum: (Album) -> Boolean = { false },
    onOpenOnlineShelf: (OnlineShelf) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val app = LocalContext.current.applicationContext as? TrackFerryApp
    val listen = LocalListening.current
    val owner = if (listen) app?.playbackController?.listening?.partition.orEmpty() else ""
    val recent = if (listen) app?.playbackController?.listening?.recent?.collectAsState()?.value.orEmpty() else emptyList()
    var query by rememberSaveable { mutableStateOf("") }
    var asked by rememberSaveable { mutableStateOf("") }
    var scopeTab by rememberSaveable { mutableIntStateOf(0) }
    var filterTab by rememberSaveable { mutableIntStateOf(0) }
    val session = LocalListSession.current
    val active = LocalTabActive.current
    var onlineSubmitNonce by remember { mutableIntStateOf(0) }
    val searchScope = androidx.compose.runtime.key(session, query, active, scopeTab, onlineSubmitNonce) { rememberCoroutineScope() }
    var sending by remember(searchScope) { mutableStateOf("") }
    val feedback = rememberEntryPlayback("search:$scopeTab:$query", app?.playbackStore?.state)
    val busy = sending.isNotEmpty() || feedback.waiting != null
    var localReady by remember(query.trim()) { mutableStateOf(false) }
    var localError by remember(query.trim()) { mutableStateOf<String?>(null) }
    var down by remember(query.trim()) { mutableStateOf("") }
    var artistError by remember(query.trim()) { mutableStateOf<String?>(null) }
    var albumError by remember(query.trim()) { mutableStateOf<String?>(null) }
    var fetchingArtists by remember(query.trim()) { mutableStateOf(false) }
    var fetchingAlbums by remember(query.trim()) { mutableStateOf(false) }
    var answered by remember(query.trim()) { mutableStateOf(false) }
    var localSearchNear by remember { mutableStateOf(false) }
    var onlineExtraTracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var onlinePage by remember { mutableIntStateOf(1) }
    var onlineHasMore by remember { mutableStateOf(false) }
    var onlinePaging by remember(searchScope) { mutableStateOf(false) }
    var onlineArtistsTotal by remember { mutableIntStateOf(0) }
    var onlineArtistsPage by remember { mutableIntStateOf(1) }
    var onlineArtistsMore by remember { mutableStateOf(false) }
    var onlineArtistsPaging by remember(searchScope) { mutableStateOf(false) }
    var onlineExtraArtists by remember { mutableStateOf<List<Artist>>(emptyList()) }
    var onlineAlbumsTotal by remember { mutableIntStateOf(0) }
    var onlineAlbumsPage by remember { mutableIntStateOf(1) }
    var onlineAlbumsMore by remember { mutableStateOf(false) }
    var onlineAlbumsPaging by remember(searchScope) { mutableStateOf(false) }
    var onlineExtraAlbums by remember { mutableStateOf<List<Album>>(emptyList()) }
    var onlineSearching by remember { mutableStateOf(false) }
    val sourceCatalog by SourceCatalog.state.collectAsState()
    val singers = rememberCommonSingers(app, library.artists)
    var onlineSearchError by remember { mutableStateOf<String?>(null) }
    val history = remember(app) {
        mutableStateListOf<String>().apply {
            addAll(app?.preferences?.loadSearchHistory(owner).orEmpty())
        }
    }
    // 歌曲编号只在自己的服务器和账号里有意义。身份未确认时不读写历史。
    val sentOwner = app?.playbackController?.listening?.partition.orEmpty()
    val recentSent = remember(app, session, sentOwner, listen) {
        mutableStateListOf<Track>().apply {
            if (!listen) addAll(app?.preferences?.loadRecentSentTracks(sentOwner).orEmpty())
        }
    }

    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank()) {
            query = initialQuery
            asked = initialQuery.trim()
            scopeTab = 1
            onlineSubmitNonce++
            onConsumeInitialQuery()
        }
    }

    val isLive = AdminApiHelper.rememberIsLive(app)
    val trimmed = query.trim()

    val localSearchState by produceState(
        initialValue = Triple(emptyList<Track>(), emptyList<Artist>(), emptyList<Album>()),
        key1 = trimmed,
        key2 = isLive,
        key3 = library.catalogRevision to library.tracks,
    ) {
        if (trimmed.isEmpty()) {
            localSearchNear = false
            value = Triple(emptyList(), emptyList(), emptyList())
            return@produceState
        }
        localSearchNear = false
        val indexed = withContext(Dispatchers.Default) {
            val tracks = if (app != null && (isLive || library.trackCount != null)) {
                app.networkRepository.searchLocalTracks(trimmed, limit = 200)
            } else {
                PinyinSearch.searchTracks(library.tracks, trimmed)
            }
            val artists = library.artists.filter {
                it.name.contains(trimmed, ignoreCase = true) || PinyinSearch.matches(it.name, trimmed)
            }
            val albums = library.albums.filter {
                it.title.contains(trimmed, ignoreCase = true) ||
                    it.artist.contains(trimmed, ignoreCase = true) ||
                    PinyinSearch.matches(it.title, trimmed)
            }
            Triple(tracks, artists, albums)
        }
        value = indexed
        if (isLive && app != null) {
            delay(160L)
            val baseUrl = app.activeBaseUrl()
            val qualityKey = app.playbackStore.state.value.qualityTier.key
            val qEnc = URLEncoder.encode(trimmed, "UTF-8")
            val remote = AdminApiHelper.requestJson(app, "GET", "/api/library/search?q=$qEnc")
            if (remote.isSuccess) {
                val root = remote.getOrThrow()
                val rawTracksArr = root.optJSONArray("tracks")
                var anyNear = false
                if (rawTracksArr != null) {
                    for (i in 0 until rawTracksArr.length()) {
                        if (rawTracksArr.optJSONObject(i)?.optBoolean("near", false) == true) {
                            anyNear = true
                            break
                        }
                    }
                }
                localSearchNear = anyNear
                val tracks = ClientApiService.parseSearchJson(root.toString(), baseUrl = baseUrl, qualityKey = qualityKey)
                val artistsArr = root.optJSONArray("artists")
                val artists = buildList {
                    if (artistsArr != null) {
                        for (i in 0 until artistsArr.length()) {
                            val o = artistsArr.optJSONObject(i) ?: continue
                            val name = o.optString("name").ifBlank { continue }
                            val cov = o.optString("cover")
                            add(
                                Artist(
                                    id = "art-${abs(name.hashCode())}",
                                    name = name,
                                    bio = "",
                                    trackCount = o.optInt("tracks", 0),
                                    albumCount = o.optInt("albums", 1),
                                    artwork = ClientApiService.paletteForSeed(name),
                                    coverUrl = if (cov.isNotBlank() && baseUrl.isNotBlank()) app.apiService.coverUrl(baseUrl, cov) else null,
                                ),
                            )
                        }
                    }
                }
                val albumsArr = root.optJSONArray("albums")
                val albums = buildList {
                    if (albumsArr != null) {
                        for (i in 0 until albumsArr.length()) {
                            val o = albumsArr.optJSONObject(i) ?: continue
                            val name = o.optString("name").ifBlank { o.optString("album") }.ifBlank { continue }
                            val artist = o.optString("artist")
                            val aid = o.optString("id").ifBlank { "alb-${abs((name + artist).hashCode())}" }
                            val cov = o.optString("cover")
                            add(
                                Album(
                                    id = aid,
                                    title = name,
                                    artist = artist,
                                    artistId = "art-${abs(artist.hashCode())}",
                                    year = 0,
                                    trackIds = tracks.filter { it.album == name }.map { it.id },
                                    artwork = ClientApiService.paletteForSeed(aid + name),
                                    coverUrl = if (cov.isNotBlank() && baseUrl.isNotBlank()) app.apiService.coverUrl(baseUrl, cov) else null,
                                ),
                            )
                        }
                    }
                }
                value = Triple(
                    tracks.distinctBy(Track::id).take(200),
                    artists.ifEmpty { indexed.second },
                    albums.ifEmpty { indexed.third },
                )
            } else localError = remote.exceptionOrNull()?.message
        }
        localReady = true
    }

    // 2. 在线搜索：先并行发起请求并在歌曲回来后立刻展示，不阻塞等待歌手/专辑；监听音源开关修订号自动重搜
    val onlineSearchState by produceState(
        initialValue = Triple(emptyList<Track>(), emptyList<Artist>(), emptyList<Album>()),
        key1 = trimmed,
        key2 = asked to session,
        key3 = Triple(onlineSubmitNonce, isLive, sourceCatalog.revision),
    ) {
        if (trimmed.isEmpty() || trimmed != asked) {
                onlineExtraTracks = emptyList()
                onlinePage = 1
                onlineHasMore = false
                onlineExtraArtists = emptyList()
                onlineArtistsTotal = 0
                onlineArtistsPage = 1
                onlineArtistsMore = false
                onlineExtraAlbums = emptyList()
                onlineAlbumsTotal = 0
                onlineAlbumsPage = 1
                onlineAlbumsMore = false
                onlineSearching = false
                onlineSearchError = null
                value = Triple(emptyList(), emptyList(), emptyList())
            return@produceState
        }
        onlineExtraTracks = emptyList()
        onlinePage = 1
        onlineHasMore = false
        onlineExtraArtists = emptyList()
        onlineArtistsTotal = 0
        onlineArtistsPage = 1
        onlineArtistsMore = false
        onlineExtraAlbums = emptyList()
        onlineAlbumsTotal = 0
        onlineAlbumsPage = 1
        onlineAlbumsMore = false
        onlineSearchError = null
        artistError = null
        albumError = null
        down = ""
        answered = false
        onlineSearching = true
        fetchingArtists = true
        fetchingAlbums = true
        value = Triple(emptyList(), emptyList(), emptyList())
        try {
            if (isLive && app != null) {
                val baseUrl = app.activeBaseUrl()
                val token = app.serverConfig.value.deviceToken
                val qualityKey = app.playbackStore.state.value.qualityTier.key
                val qEnc = URLEncoder.encode(trimmed, "UTF-8")
                coroutineScope {
                    // 歌曲、歌手、专辑并行发出，歌曲回来立刻先上屏
                    val artistsDeferred = async {
                        AdminApiHelper.requestJson(app, "GET", "/api/library/online/artists?q=$qEnc")
                    }
                    val albumsDeferred = async {
                        AdminApiHelper.requestJson(app, "GET", "/api/library/online/albums?q=$qEnc")
                    }
                    val onlineJsonRes = AdminApiHelper.requestJson(app, "GET", "/api/library/online?q=$qEnc&page=1")
                    var songError: String? = null
                    val oTracks: List<Track> = if (onlineJsonRes.isSuccess) {
                        val root = onlineJsonRes.getOrThrow()
                        onlinePage = root.optInt("page", 1).coerceAtLeast(1)
                        onlineHasMore = root.optBoolean("more", false)
                        val parsed = ClientApiService.parseSearchJson(root.toString(), baseUrl = baseUrl, qualityKey = qualityKey)
                            down = unansweredSources(root.optJSONArray("sources"))
                        parsed
                    } else {
                        val primaryErr = onlineJsonRes.exceptionOrNull()?.message
                        val fallbackRes = app.apiService.search(baseUrl, token, trimmed, scope = "online", qualityKey = qualityKey)
                        if (fallbackRes.isSuccess) {
                            fallbackRes.getOrThrow()
                        } else {
                            songError = primaryErr?.takeIf { it.isNotBlank() }
                                ?: fallbackRes.exceptionOrNull()?.message
                                ?: "无法连接在线音源"
                            emptyList()
                        }
                    }

                    // 歌曲一回来立刻更新列表并结束主搜索态，无需等歌手和专辑
                    onlineSearchError = songError
                    answered = songError == null
                    value = Triple(oTracks, emptyList(), emptyList())
                    onlineSearching = false

                    val oArtists = artistsDeferred.await().onFailure { artistError = it.message }.getOrNull()?.let { obj ->
                        onlineArtistsTotal = obj.optInt("total", 0)
                        onlineArtistsPage = obj.optInt("page", 1).coerceAtLeast(1)
                        onlineArtistsMore = obj.optBoolean("more", false)
                        val arr = obj.optJSONArray("items") ?: obj.optJSONArray("artists")
                        buildList {
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val a = arr.optJSONObject(i) ?: continue
                                    val name = a.optString("name").ifBlank { continue }
                                    val cov = a.optString("cover")
                                    val srcKey = a.optString("source")
                                    val origin = a.optString("origin")
                                    add(
                                        Artist(
                                            id = a.optString("id").ifBlank { "on_art_${srcKey}_$name" },
                                            name = name,
                                            bio = srcKey,
                                            trackCount = a.optInt("songs", a.optInt("tracks", 0)),
                                            albumCount = a.optInt("albums", 0),
                                            artwork = ClientApiService.paletteForSeed(name),
                                            coverUrl = if (cov.isNotBlank()) app.apiService.coverUrl(baseUrl, cov) else null,
                                            sourceKey = srcKey,
                                            origin = origin,
                                        ),
                                    )
                                }
                            }
                        }
                    }.orEmpty().also { list ->
                        if (onlineArtistsTotal <= 0) onlineArtistsTotal = list.size
                    }
                    value = value.copy(second = oArtists)
                    fetchingArtists = false
                    val oAlbums = albumsDeferred.await().onFailure { albumError = it.message }.getOrNull()?.let { obj ->
                        onlineAlbumsTotal = obj.optInt("total", 0)
                        onlineAlbumsPage = obj.optInt("page", 1).coerceAtLeast(1)
                        onlineAlbumsMore = obj.optBoolean("more", false)
                        val arr = obj.optJSONArray("items") ?: obj.optJSONArray("albums")
                        buildList {
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val a = arr.optJSONObject(i) ?: continue
                                    val title = a.optString("name").ifBlank { a.optString("title") }.ifBlank { continue }
                                    val artist = a.optString("artist")
                                    val cov = a.optString("cover")
                                    val srcKey = a.optString("source")
                                    val origin = a.optString("origin")
                                    val releasedMs = a.optLong("released_ms", 0L)
                                    val year = if (releasedMs > 0L) {
                                        runCatching {
                                            java.time.Instant.ofEpochMilli(releasedMs).atZone(java.time.ZoneId.systemDefault()).year
                                        }.getOrDefault(0)
                                    } else a.optInt("year", 0)
                                    add(
                                        Album(
                                            id = a.optString("id").ifBlank { "on_alb_${srcKey}_$title" },
                                            title = title,
                                            artist = artist,
                                            artistId = "on_art_$artist",
                                            year = year,
                                            trackIds = emptyList(),
                                            artwork = ClientApiService.paletteForSeed(title + artist),
                                            coverUrl = if (cov.isNotBlank()) app.apiService.coverUrl(baseUrl, cov) else null,
                                            sourceKey = srcKey,
                                            origin = origin,
                                            songCount = a.optInt("songs", a.optInt("tracks", 0)),
                                        ),
                                    )
                                }
                            }
                        }
                    }.orEmpty().also { list ->
                        if (onlineAlbumsTotal <= 0) onlineAlbumsTotal = list.size
                    }
                    value = value.copy(third = oAlbums)
                }
                return@produceState
            }
            localSearchNear = false
            value = withContext(Dispatchers.Default) {
                val oTracks = onlineSearchProvider(trimmed)
                val oArtists = oTracks.groupBy { it.artist }.map { (name, songs) ->
                    Artist(
                        id = "on_art_$name",
                        name = name,
                        bio = "",
                        trackCount = songs.size,
                        albumCount = songs.map { it.album }.distinct().size,
                        artwork = songs.first().artwork,
                    )
                }
                val oAlbums = oTracks.filter { it.album.isNotBlank() }.groupBy { it.album }.map { (name, songs) ->
                    Album(
                        id = "on_alb_$name",
                        title = name,
                        artist = songs.first().artist,
                        artistId = songs.first().artistId,
                        year = 0,
                        trackIds = songs.map { it.id },
                        artwork = songs.first().artwork,
                    )
                }
                Triple(oTracks, oArtists, oAlbums)
            }
            answered = true
        } finally {
            onlineSearching = false
            fetchingArtists = false
            fetchingAlbums = false
        }
    }

    val localTracks = if (localReady) localSearchState.first else emptyList()
    val localArtists = if (localReady) localSearchState.second else emptyList()
    val localAlbums = if (localReady) localSearchState.third else emptyList()
    val onlineTracks = remember(onlineSearchState.first, onlineExtraTracks, trimmed, asked) {
        if (asked != trimmed) return@remember emptyList()
        if (onlineExtraTracks.isEmpty()) onlineSearchState.first
        else {
            val seen = HashSet<String>(onlineSearchState.first.size + onlineExtraTracks.size)
            buildList {
                onlineSearchState.first.forEach { if (seen.add(it.id)) add(it) }
                onlineExtraTracks.forEach { if (seen.add(it.id)) add(it) }
            }
        }
    }
    val onlineArtists = remember(onlineSearchState.second, onlineExtraArtists) {
        if (onlineExtraArtists.isEmpty()) onlineSearchState.second
        else (onlineSearchState.second + onlineExtraArtists).distinctBy { "${it.sourceKey}:${it.id}:${it.name}" }
    }
    val onlineAlbums = remember(onlineSearchState.third, onlineExtraAlbums) {
        if (onlineExtraAlbums.isEmpty()) onlineSearchState.third
        else (onlineSearchState.third + onlineExtraAlbums).distinctBy { "${it.sourceKey}:${it.id}:${it.title}" }
    }

    val activeTracks = if (scopeTab == 0) localTracks else onlineTracks
    val activeArtists = if (scopeTab == 0) localArtists else if (asked == trimmed) onlineArtists else emptyList()
    val activeAlbums = if (scopeTab == 0) localAlbums else if (asked == trimmed) onlineAlbums else emptyList()

    val recordHistory: (String) -> Unit = { word ->
        val w = word.trim()
        if (w.isNotEmpty()) {
            history.remove(w)
            history.add(0, w)
            if (history.size > 12) history.removeAt(history.lastIndex)
            app?.preferences?.saveSearchHistory(history.toList(), owner)
        }
    }
    val recordSent: (Track) -> Unit = record@{ track ->
        if (listen) return@record
        recentSent.removeAll { it.id == track.id }
        recentSent.add(0, track)
        if (recentSent.size > 12) recentSent.removeAt(recentSent.lastIndex)
        app?.preferences?.saveRecentSentTracks(sentOwner, recentSent.toList())
    }
    fun ask(word: String = trimmed) {
        if (word.isBlank()) return
        asked = word.trim()
        recordHistory(word)
        onlineSubmitNonce++
    }
    fun playHit(track: Track, all: List<Track>) {
        if (busy) return
        val (queue, at) = searchQueue(trimmed, track, all)
        feedback.play(track.id, track.id) {
            if (queue.size > 1 && app != null) {
                app.haptics.lightTick()
                app.playbackController.playQueue(queue, at)
            } else onPlayTrack(track)
            recordSent(track)
            recordHistory(trimmed)
        }
    }
    fun sendGroup(id: String, songs: () -> List<Track>) {
        if (busy) return
        sending = id
        searchScope.launch {
            try {
                playbackResult {
                    val tracks = withContext(Dispatchers.IO) {
                        if (scopeTab == 1 && isLive && session != null && app != null) {
                            val detail = session.request("GET", "/api/lists/" + URLEncoder.encode(id, "UTF-8").replace("+", "%20"))
                            ClientApiService.parsePlaylistEntries(detail, app.activeBaseUrl(),
                                qualityKey = app.playbackStore.state.value.qualityTier.key).map { it.first }
                        } else songs()
                    }.filterNot { it.sourceKey == "missing" || it.dead.isNotBlank() || it.restricted }
                    check(tracks.isNotEmpty()) { "没有可以播放的歌曲" }
                    feedback.play(id, tracks.first().id) {
                        app?.haptics?.mediumClick()
                        app?.playbackController?.playQueue(tracks, 0) ?: onPlayTrack(tracks.first())
                    }
                    recordHistory(trimmed)
                }.onFailure { app?.playbackStore?.setErrorMessage(it.message ?: "播放失败") }
            } finally { sending = "" }
        }
    }
    val loadMoreOnlineSongs: () -> Unit = {
        if (isLive && app != null && trimmed.isNotEmpty() && onlineHasMore && !onlinePaging) {
            onlineSearchError = null
            onlinePaging = true
            val nextPage = onlinePage + 1
            val currentQ = trimmed
            searchScope.launch {
                val baseUrl = app.activeBaseUrl()
                val qualityKey = app.playbackStore.state.value.qualityTier.key
                val qEnc = URLEncoder.encode(currentQ, "UTF-8")
                AdminApiHelper.requestJson(app, "GET", "/api/library/online?q=$qEnc&page=$nextPage")
                    .onSuccess { root ->
                        if (query.trim() == currentQ) {
                            val pageTracks = ClientApiService.parseSearchJson(root.toString(), baseUrl = baseUrl, qualityKey = qualityKey)
                            val existingIds = onlineTracks.map { it.id }.toSet()
                            val fresh = pageTracks.filterNot { it.id in existingIds }
                            onlineExtraTracks = onlineExtraTracks + fresh
                            onlinePage = root.optInt("page", nextPage)
                            onlineHasMore = root.optBoolean("more", false) && fresh.isNotEmpty()
                        }
                    }.onFailure { onlineSearchError = it.message }
                onlinePaging = false
            }
        }
    }

    val loadMoreOnlineArtists: () -> Unit = {
        if (isLive && app != null && trimmed.isNotEmpty() && onlineArtistsMore && !onlineArtistsPaging) {
            artistError = null
            onlineArtistsPaging = true
            val nextPage = onlineArtistsPage + 1
            val currentQ = trimmed
            searchScope.launch {
                val baseUrl = app.activeBaseUrl()
                val qEnc = URLEncoder.encode(currentQ, "UTF-8")
                AdminApiHelper.requestJson(app, "GET", "/api/library/online/artists?q=$qEnc&page=$nextPage")
                    .onSuccess { obj ->
                        if (query.trim() == currentQ) {
                            val arr = obj.optJSONArray("items") ?: obj.optJSONArray("artists")
                            val fresh = buildList {
                                if (arr != null) {
                                    for (i in 0 until arr.length()) {
                                        val a = arr.optJSONObject(i) ?: continue
                                        val name = a.optString("name").ifBlank { continue }
                                        val cov = a.optString("cover")
                                        val srcKey = a.optString("source")
                                        add(
                                            Artist(
                                                id = a.optString("id").ifBlank { "on_art_${srcKey}_$name" },
                                                name = name,
                                                bio = srcKey,
                                                trackCount = a.optInt("songs", a.optInt("tracks", 0)),
                                                albumCount = a.optInt("albums", 0),
                                                artwork = ClientApiService.paletteForSeed(name),
                                                coverUrl = if (cov.isNotBlank()) app.apiService.coverUrl(baseUrl, cov) else null,
                                                sourceKey = srcKey,
                                                origin = a.optString("origin"),
                                            ),
                                        )
                                    }
                                }
                            }
                            onlineExtraArtists = onlineExtraArtists + fresh
                            onlineArtistsPage = obj.optInt("page", nextPage)
                            onlineArtistsMore = obj.optBoolean("more", false) && fresh.isNotEmpty()
                        }
                    }.onFailure { artistError = it.message }
                onlineArtistsPaging = false
            }
        }
    }
    val loadMoreOnlineAlbums: () -> Unit = {
        if (isLive && app != null && trimmed.isNotEmpty() && onlineAlbumsMore && !onlineAlbumsPaging) {
            albumError = null
            onlineAlbumsPaging = true
            val nextPage = onlineAlbumsPage + 1
            val currentQ = trimmed
            searchScope.launch {
                val baseUrl = app.activeBaseUrl()
                val qEnc = URLEncoder.encode(currentQ, "UTF-8")
                AdminApiHelper.requestJson(app, "GET", "/api/library/online/albums?q=$qEnc&page=$nextPage")
                    .onSuccess { obj ->
                        if (query.trim() == currentQ) {
                            val arr = obj.optJSONArray("items") ?: obj.optJSONArray("albums")
                            val fresh = buildList {
                                if (arr != null) {
                                    for (i in 0 until arr.length()) {
                                        val a = arr.optJSONObject(i) ?: continue
                                        val title = a.optString("name").ifBlank { a.optString("title") }.ifBlank { continue }
                                        val artist = a.optString("artist")
                                        val cov = a.optString("cover")
                                        val srcKey = a.optString("source")
                                        val releasedMs = a.optLong("released_ms", 0L)
                                        val year = if (releasedMs > 0L) {
                                            runCatching {
                                                java.time.Instant.ofEpochMilli(releasedMs).atZone(java.time.ZoneId.systemDefault()).year
                                            }.getOrDefault(0)
                                        } else a.optInt("year", 0)
                                        add(
                                            Album(
                                                id = a.optString("id").ifBlank { "on_alb_${srcKey}_$title" },
                                                title = title,
                                                artist = artist,
                                                artistId = "on_art_$artist",
                                                year = year,
                                                trackIds = emptyList(),
                                                artwork = ClientApiService.paletteForSeed(title + artist),
                                                coverUrl = if (cov.isNotBlank()) app.apiService.coverUrl(baseUrl, cov) else null,
                                                sourceKey = srcKey,
                                                origin = a.optString("origin"),
                                                songCount = a.optInt("songs", a.optInt("tracks", 0)),
                                            ),
                                        )
                                    }
                                }
                            }
                            onlineExtraAlbums = onlineExtraAlbums + fresh
                            onlineAlbumsPage = obj.optInt("page", nextPage)
                            onlineAlbumsMore = obj.optBoolean("more", false) && fresh.isNotEmpty()
                        }
                    }.onFailure { albumError = it.message }
                onlineAlbumsPaging = false
            }
        }
    }

    val fling = rememberIosFlingBehavior()
    // 键盘的高度由外层页面统一让出
    val bottomClearance = contentBottomClearance(hasNowBar = currentTrackId != null)
    val keyboard = LocalSoftwareKeyboardController.current
    val inputStyle = TextStyle(color = palette.inkBright, fontSize = DesignTokens.TypeSize.bodyLarge)
    val sectionTitleStyle = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold)

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = DesignTokens.Layout.gutterDp),
        ) {
            Spacer(Modifier.height(DesignTokens.Layout.chipRadiusDp))

            // 顶部：与 PWA Search.tsx:267 一致，左侧「搜索」大标题 + 右侧「播放到 本机 ▾」液态玻璃胶囊（y=22, h=44, r=22）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DesignTokens.Layout.chipHeightDp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "搜索",
                    color = palette.inkBright,
                    fontSize = DesignTokens.TypeSize.displayLarge,
                    fontWeight = FontWeight.Bold,
                )
                Box(
                    modifier = Modifier
                        .height(DesignTokens.Layout.chipHeightDp)
                        .spec(id = "search.outputChip", radius = DesignTokens.Layout.chipRadiusDp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (listen) ListenPill("最近播放", "M12 7v5l4 2M4 9a8 8 0 1 1 0 6M4 4v5h5", "listen.search.history", onOpenOutputSheet)
                    else OutputPillBadge(activeOutput = activeOutput, onClick = onOpenOutputSheet)
                }
            }

            Spacer(Modifier.height(16.dp))

            // 圆角液态玻璃搜索框（x=18, y=82, w=376, h=52, r=26）
            LiquidGlassSurface(
                shape = RoundedCornerShape(DesignTokens.Layout.searchBoxRadiusDp),
                elevation = DesignTokens.Layout.dockCapsulePaddingDp * 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DesignTokens.Layout.searchBoxHeightDp)
                    .spec(id = "search.box", radius = DesignTokens.Layout.searchBoxRadiusDp),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .width(DesignTokens.Layout.trackCoverSizeDp)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        TfVectorIcon(icon = TfIcon.Search, tint = palette.ink2, size = 19.dp)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .spec(id = "search.input", font = inputStyle),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (query.isEmpty()) {
                            Text(
                                text = "歌名、歌手、专辑",
                                color = palette.ink3,
                                style = inputStyle.copy(color = palette.ink3),
                            )
                        }
                        BasicTextField(
                            value = query,
                                    onValueChange = { query = it.take(100) },
                            singleLine = true,
                            textStyle = inputStyle,
                            cursorBrush = SolidColor(palette.stone),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    keyboard?.hide()
                                            ask()
                                            if (localReady && localTracks.isEmpty()) scopeTab = 1
                                }
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (query.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(DesignTokens.Layout.folderTouchDp)
                                .clip(CircleShape)
                                .iconButton("清空搜索") {
                                    query = ""
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            TfVectorIcon(icon = TfIcon.Close, tint = palette.ink2, size = DesignTokens.Layout.spaceXlDp)
                        }
                    } else {
                        Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                    }
                }
            }

            AnimatedContent(
                targetState = trimmed.isEmpty(),
                transitionSpec = {
                    (fadeIn(tween(200, easing = FastOutSlowInEasing)) + slideInVertically(
                        animationSpec = tween(200, easing = FastOutSlowInEasing),
                        initialOffsetY = { 14 },
                    )) togetherWith fadeOut(tween(140))
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                label = "SearchModeTransition",
            ) { isEmptyQuery ->
            if (isEmptyQuery) {
                // 空态：搜索框底边 y=134，往下 32dp 是第一段的标题行（高 44，字垂直居中）
                LazyColumn(
                    flingBehavior = fling,
                    contentPadding = PaddingValues(top = DesignTokens.Layout.folderResumeHeightDp, bottom = bottomClearance),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.deviceIconDp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (recent.isNotEmpty()) item {
                        Column {
                            Row(Modifier.fillMaxWidth().height(DesignTokens.Layout.chipHeightDp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("最近播放", color = palette.inkBright, fontWeight = FontWeight.SemiBold, fontSize = DesignTokens.TypeSize.versionNumber)
                                Text("查看全部", color = palette.ink2, fontSize = DesignTokens.TypeSize.body,
                                    modifier = Modifier.clickable(onClick = onOpenOutputSheet).padding(vertical = DesignTokens.Layout.spaceXlDp))
                            }
                            val active = recent.indexOfFirst { it.track.id == currentTrackId }
                            recent.take(5).forEachIndexed { index, entry ->
                                RecentSongRow(entry, index == active, app?.playbackStore?.state?.value?.isPlaying == true,
                                    first = index == 0, preview = true) { onPlayTrack(entry.track) }
                            }
                        }
                    }
                    if (history.isNotEmpty()) {
                        item {
                            Column {
                                SearchSectionHead("最近搜过", sectionTitleStyle) {
                                    history.clear()
                                    app?.preferences?.saveSearchHistory(emptyList(), owner)
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                                ) {
                                    history.forEach { item ->
                                        Box(
                                            modifier = Modifier
                                                .heightIn(min = DesignTokens.Layout.folderTouchDp)
                                                .clip(CircleShape)
                                                .background(palette.ink.copy(alpha = 0.13f))
                                            .clickable { keyboard?.hide(); query = item; ask(item) }
                                                .padding(horizontal = DesignTokens.Layout.gutterDp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                item,
                                                color = palette.ink,
                                                fontSize = DesignTokens.TypeSize.body,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (recentSent.isNotEmpty()) {
                        item(key = "recent_sent") {
                            Column {
                                SearchSectionHead("最近送过", sectionTitleStyle) {
                                    recentSent.clear()
                                    app?.preferences?.saveRecentSentTracks(sentOwner, emptyList())
                                }
                                recentSent.forEachIndexed { idx, track ->
                                    SearchHit(track, track.sourceKey != "library", track.id == currentTrackId, idx < recentSent.lastIndex,
                                        feedback.waiting == track.id, busy, onEnqueueNext) { playHit(track, emptyList()) }
                                }
                            }
                        }
                    }

                    if (singers.isNotEmpty()) {
                        item(key = "singers") {
                            Column {
                                Box(
                                    modifier = Modifier.heightIn(min = DesignTokens.Layout.chipHeightDp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .heightIn(min = DesignTokens.Layout.controlIconDp)
                                            .spec(id = "search.sectionTitle", font = sectionTitleStyle),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Text(text = "歌手", color = palette.inkBright, style = sectionTitleStyle)
                                    }
                                }
                                val artistCols = adaptiveGridColumns(phone = 3, tablet = 5, largeTablet = 6)
                                val artistRows = remember(singers, artistCols) {
                                    singers.chunked(artistCols)
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp)) {
                                    artistRows.forEachIndexed { rowIdx, row ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
                                        ) {
                                            row.forEachIndexed { colIdx, artist ->
                                                val isSecond = rowIdx == 0 && colIdx == 1
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .then(if (isSecond) Modifier.spec(id = "search.singer") else Modifier)
                                                        .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                                                        .clickable {
                                                            query = artist.name
                                                        ask(artist.name)
                                                        },
                                                ) {
                                                    Box(
                                                        modifier = if (isSecond) {
                                                            Modifier.spec(
                                                                id = "search.singerCover",
                                                                radius = DesignTokens.Layout.sheetHandleWidthDp,
                                                            )
                                                        } else {
                                                            Modifier
                                                        },
                                                    ) {
                                                        CoverArtwork(
                                                            artwork = artist.artwork,
                                                            size = DesignTokens.Layout.playerCoverDp,
                                                            cornerRadius = DesignTokens.Layout.sheetHandleWidthDp,
                                                            coverUrl = artist.coverUrl,
                                                        )
                                                    }
                                                    Spacer(Modifier.height(DesignTokens.Layout.folderTagRadiusDp))
                                                    Text(
                                                        text = artist.name,
                                                        color = palette.inkBright,
                                                        fontSize = DesignTokens.TypeSize.folderNote,
                                                        lineHeight = DesignTokens.TypeSize.folderNote * 1.6f,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        textAlign = TextAlign.Center,
                                                    )
                                                }
                                            }
                                            repeat(artistCols - row.size) { Spacer(Modifier.weight(1f)) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (history.isEmpty() && recentSent.isEmpty()) {
                        item(key = "search_tip") {
                            Text(
                                text = "搜到后点一下就放。",
                                color = palette.ink3,
                                fontSize = DesignTokens.TypeSize.body,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(top = DesignTokens.Layout.deviceIconDp),
                            )
                        }
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                Spacer(Modifier.height(14.dp))
                // 浮雕二段滑动胶囊：曲库 N | 在线音源 M（浅色纯白微投影，深色顶光液态玻璃）
                val scopeTrackShape = RoundedCornerShape(DesignTokens.Layout.chipRadiusDp)
                val scopeThumbShape = RoundedCornerShape(DesignTokens.Layout.gutterDp)
                val scopeTrackBg = if (palette.isDark) Color.Black.copy(alpha = 0.24f) else palette.ink.copy(alpha = 0.065f)
                val scopeThumbBrush = if (palette.isDark) {
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.11f)))
                } else {
                    Brush.verticalGradient(listOf(Color.White, Color.White.copy(alpha = 0.94f)))
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DesignTokens.Layout.folderTouchDp)
                        .clip(scopeTrackShape)
                        .background(scopeTrackBg)
                        .border(
                            DesignTokens.Glass.borderWidth * 0.7f,
                            if (palette.isDark) Color.White.copy(alpha = 0.08f) else palette.ink.copy(alpha = 0.08f),
                            scopeTrackShape,
                        ),
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(DesignTokens.Layout.folderBarDp),
                    ) {
                        val halfW = maxWidth / 2
                        val lensXState = animateDpAsState(
                            targetValue = halfW * scopeTab,
                            animationSpec = TfMotion.jellySpring(),
                            label = "SearchScopeLens",
                        )
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(lensXState.value.roundToPx(), 0) }
                                .width(halfW)
                                .fillMaxHeight()
                                .shadow(
                                    elevation = if (palette.isDark) 4.dp else 3.dp,
                                    shape = scopeThumbShape,
                                    ambientColor = Color.Black.copy(alpha = if (palette.isDark) 0.28f else 0.09f),
                                    spotColor = Color.Black.copy(alpha = if (palette.isDark) 0.34f else 0.12f),
                                )
                                .clip(scopeThumbShape)
                                .background(scopeThumbBrush)
                                .border(
                                    DesignTokens.Glass.borderWidth * 0.7f,
                                    if (palette.isDark) Color.White.copy(alpha = 0.22f) else Color.White,
                                    scopeThumbShape,
                                ),
                        )
                        Row(modifier = Modifier.fillMaxSize()) {
                            val localCountLabel = if (localReady) "${localTracks.size}${if (localTracks.size >= 200) "+" else ""}" else ""
                            val onlineCountLabel = if (answered) "${onlineTracks.size}${if (onlineHasMore) "+" else ""}" else ""
                            listOf(
                                "曲库" to localCountLabel,
                                "在线音源" to onlineCountLabel,
                            ).forEachIndexed { idx, (label, countText) ->
                                val selected = scopeTab == idx
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(19.dp))
                                        .clickable {
                                            scopeTab = idx
                                            if (idx == 1 && !answered && !onlineSearching) ask()
                                        },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) palette.inkBright else palette.ink2,
                                        fontSize = DesignTokens.TypeSize.body,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    if (idx == 1 && onlineSearching) PlaybackSpinner() else Text(
                                        text = countText,
                                        color = palette.ink2,
                                        fontSize = DesignTokens.TypeSize.caption,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))

                // 二级过滤小胶囊行：全部 | 歌曲 N(+) | 歌手 M | 专辑 K（对齐 Search.tsx:204, 291-297）
                val songsMoreFlag = if (scopeTab == 0) localTracks.size >= 200 else onlineHasMore
                val artistsTotalDisplay = if (scopeTab == 0) localArtists.size else maxOf(onlineArtistsTotal, onlineArtists.size)
                val albumsTotalDisplay = if (scopeTab == 0) localAlbums.size else maxOf(onlineAlbumsTotal, onlineAlbums.size)
                val filterSpecs = listOf(
                    Triple(0, "全部", null as String?),
                    Triple(1, "歌曲", "${activeTracks.size}${if (songsMoreFlag) "+" else ""}"),
                    Triple(2, "歌手", artistsTotalDisplay.toString()),
                    Triple(3, "专辑", albumsTotalDisplay.toString()),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
                ) {
                    filterSpecs.forEach { (idx, label, countText) ->
                        val selected = filterTab == idx
                        val known = if (scopeTab == 0) localReady else answered && when (idx) {
                            2 -> !fetchingArtists && artistError == null
                            3 -> !fetchingAlbums && albumError == null
                            else -> true
                        }
                        val disabled = !selected && known && countText == "0"
                        Row(
                            modifier = Modifier
                                .clickable(enabled = !disabled) { filterTab = idx }
                                .padding(vertical = DesignTokens.Layout.spaceSmDp)
                                .heightIn(min = DesignTokens.Layout.folderResumeHeightDp)
                                .alpha(if (disabled) 0.45f else 1f)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        selected -> palette.ink.copy(alpha = 0.16f)
                                        disabled -> palette.elevated.copy(alpha = 0.25f)
                                        else -> palette.elevated.copy(alpha = 0.55f)
                                    }
                                )
                                .border(
                                    width = 0.6.dp,
                                    color = if (selected) palette.glassRimStart.copy(alpha = 0.35f) else palette.lineSoft,
                                    shape = CircleShape,
                                )
                                .padding(horizontal = DesignTokens.Layout.folderGlyphSmallDp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = label,
                                color = if (selected) palette.inkBright else palette.ink2,
                                fontSize = DesignTokens.TypeSize.folderBody,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            if (countText != null) {
                                Spacer(Modifier.width(DesignTokens.Layout.folderChipPadDp))
                                Text(
                                    text = if (known) countText else "\u2007",
                                    color = palette.ink2,
                                    fontSize = DesignTokens.TypeSize.folderTiny,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(DesignTokens.Layout.spaceSmDp))

                val showArtists = (filterTab == 0 || filterTab == 2) && activeArtists.isNotEmpty()
                val showAlbums = (filterTab == 0 || filterTab == 3) && activeAlbums.isNotEmpty()
                val showSongs = (filterTab == 0 || filterTab == 1) && activeTracks.isNotEmpty()

                    val resultListState = rememberLazyListState()
                    LaunchedEffect(scopeTab, filterTab, trimmed) {
                        resultListState.scrollToItem(0)
                    }
                    LaunchedEffect(onlineArtists.firstOrNull()?.id, onlineAlbums.firstOrNull()?.id) {
                        if (scopeTab == 1 && (filterTab == 0 || filterTab == 2 || filterTab == 3)) {
                            resultListState.scrollToItem(0)
                        }
                    }
                    LazyColumn(
                        state = resultListState,
                        flingBehavior = fling,
                        contentPadding = PaddingValues(bottom = bottomClearance),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (scopeTab == 1 && !answered && !onlineSearching) item {
                            SearchOnlineButton(if (onlineSearchError != null) "再搜一次" else "在线搜“$trimmed”", onClick = { ask(); keyboard?.hide() })
                        }
                        val message = if (scopeTab == 0) localError else onlineSearchError
                        if (message != null) item { Text(message, color = palette.bad) }
                        if (showArtists) {
                            val list = if (filterTab == 0) activeArtists.take(3) else activeArtists
                            keyedItemsIndexed(list, key = { idx, it -> "art_${scopeTab}_${it.id}_$idx" }) { idx, artist ->
                                val srcName = if (scopeTab == 1 && artist.sourceKey.isNotBlank()) {
                                    SourceCatalog.sourceDisplayName(artist.sourceKey, artist.origin, sourceCatalog)
                                } else ""
                                val tailParts = buildList {
                                    if (artist.trackCount > 0) add("${artist.trackCount} 首")
                                    if (scopeTab == 1 && artist.albumCount > 0) add("${artist.albumCount} 张专辑")
                                }.joinToString("　")
                                SearchGroupRow(
                                    title = artist.name,
                                    leadLabel = "歌手",
                                    sourceKey = if (scopeTab == 1) artist.sourceKey else "",
                                    origin = if (scopeTab == 1) artist.origin else "",
                                    sourceName = srcName,
                                    tailText = tailParts,
                                    artwork = artist.artwork,
                                    coverUrl = artist.coverUrl,
                                    isCircle = true,
                                    showDivider = idx < list.lastIndex || showAlbums || showSongs,
                                    onClick = {
                                        recordHistory(artist.name)
                                        if (scopeTab == 1 && artist.sourceKey.isNotBlank() && !artist.id.startsWith("on_art_")) {
                                            // 在线歌手：同网页，打开它的热门歌曲页，不再拿名字重搜
                                            onOpenOnlineShelf(
                                                OnlineShelf("artist", artist.sourceKey, artist.id, artist.name, "", artist.coverUrl, artist.artwork),
                                            )
                                        } else if (scopeTab != 0 || !onOpenArtist(artist)) {
                                            query = artist.name
                                        }
                                    },
                                    waiting = sending == "artist:${artist.sourceKey}:${artist.id}" || feedback.waiting == "artist:${artist.sourceKey}:${artist.id}",
                                    busy = busy,
                                    onPlay = { sendGroup("artist:${artist.sourceKey}:${artist.id}") {
                                        if (scopeTab == 0 && app != null && !app.switchingRepository.isSandboxMode())
                                            app.networkRepository.tracksForArtist(artist.name, artist.id)
                                        else com.trackferry.nativeapp.data.NetworkRepository.filterTracksForArtist(
                                            if (scopeTab == 1) onlineTracks else library.tracks, artist.name, artist.id)
                                    } },
                                )
                            }
                            if (filterTab == 2 && scopeTab == 1 && onlineArtistsMore) {
                                item(key = "online_artists_load_more") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = DesignTokens.Layout.playerCoverRadiusDp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        PwaButton(
                                            text = if (onlineArtistsPaging) "正在加载…" else "加载更多",
                                            kind = PwaBtnKind.Quiet,
                                            enabled = !onlineArtistsPaging,
                                            onClick = loadMoreOnlineArtists,
                                        )
                                    }
                                }
                            }
                        }

                        // 专辑结果行（1:1 复刻 Search.tsx:68：专辑 [歌手] [来源图标+来源名] [N 首] [年份]）
                        if (showAlbums) {
                            val list = if (filterTab == 0) activeAlbums.take(4) else activeAlbums
                            keyedItemsIndexed(list, key = { idx, it -> "alb_${scopeTab}_${it.id}_$idx" }) { idx, album ->
                                val srcName = if (scopeTab == 1 && album.sourceKey.isNotBlank()) {
                                    SourceCatalog.sourceDisplayName(album.sourceKey, album.origin, sourceCatalog)
                                } else ""
                                val leadLabel = listOf("专辑", album.artist).filter { it.isNotBlank() }.joinToString("　")
                                val tailParts = buildList {
                                    if (album.songCount > 0) add("${album.songCount} 首")
                                    if (album.year > 0) add(album.year.toString())
                                }.joinToString("　")
                                SearchGroupRow(
                                    title = album.title,
                                    leadLabel = leadLabel,
                                    sourceKey = if (scopeTab == 1) album.sourceKey else "",
                                    origin = if (scopeTab == 1) album.origin else "",
                                    sourceName = srcName,
                                    tailText = tailParts,
                                    artwork = album.artwork,
                                    coverUrl = album.coverUrl,
                                    isCircle = false,
                                    showDivider = idx < list.lastIndex || showSongs,
                                    onClick = {
                                        recordHistory(album.title)
                                        if (scopeTab == 1 && album.sourceKey.isNotBlank() && !album.id.startsWith("on_alb_")) {
                                            // 在线专辑：同网页，打开专辑曲目页，不再拿专辑名重搜
                                            onOpenOnlineShelf(
                                                OnlineShelf("album", album.sourceKey, album.id, album.title, album.artist, album.coverUrl, album.artwork),
                                            )
                                        } else if (scopeTab != 0 || !onOpenAlbum(album)) {
                                            query = album.title
                                        }
                                    },
                                    waiting = sending == "album:${album.sourceKey}:${album.id}" || feedback.waiting == "album:${album.sourceKey}:${album.id}",
                                    busy = busy,
                                    onPlay = { sendGroup("album:${album.sourceKey}:${album.id}") {
                                        if (scopeTab == 1) onlineTracks.filter { it.album == album.title }
                                        else app?.networkRepository?.tracksForAlbum(album.id)?.takeIf { it.isNotEmpty() }
                                            ?: album.trackIds.mapNotNull { id -> app?.repository?.getTrack(id) ?: library.tracks.find { it.id == id } }
                                    } },
                                )
                            }
                            if (filterTab == 3 && scopeTab == 1 && onlineAlbumsMore) {
                                item(key = "online_albums_load_more") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = DesignTokens.Layout.playerCoverRadiusDp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        PwaButton(
                                            text = if (onlineAlbumsPaging) "正在加载…" else "加载更多",
                                            kind = PwaBtnKind.Quiet,
                                            enabled = !onlineAlbumsPaging,
                                            onClick = loadMoreOnlineAlbums,
                                        )
                                    }
                                }
                            }
                        }

                        if (filterTab == 0 && (artistsTotalDisplay > 3 || albumsTotalDisplay > 4)) item {
                            FlowRow {
                                if (artistsTotalDisplay > 3) PwaButton("全部 $artistsTotalDisplay 位歌手", kind = PwaBtnKind.Quiet, small = true, onClick = { filterTab = 2 })
                                if (albumsTotalDisplay > 4) PwaButton("全部 $albumsTotalDisplay 张专辑", kind = PwaBtnKind.Quiet, small = true, onClick = { filterTab = 3 })
                            }
                        }
                        if (filterTab >= 2) {
                            val artist = filterTab == 2
                            val error = if (scopeTab == 0) localError else if (artist) artistError else albumError
                            val loading = if (scopeTab == 0) !localReady else if (artist) fetchingArtists else fetchingAlbums
                            if (loading) item { PlaybackSpinner() }
                            else if (error != null && scopeTab == 1) item {
                                Text(error, color = palette.bad)
                                PwaButton("再搜一次", onClick = { ask() })
                            } else if (error == null && !showArtists && !showAlbums && (if (scopeTab == 0) localReady else asked == trimmed)) item {
                                Text("${if (scopeTab == 0) "曲库里" else "在线"}没有名字带“$trimmed”的${if (artist) "歌手" else "专辑"}。", modifier = Modifier.fillMaxWidth(), color = palette.ink2, textAlign = TextAlign.Center)
                            }
                        } else if (!showSongs) item {
                            when {
                                scopeTab == 0 && !localReady || scopeTab == 1 && onlineSearching -> PlaybackSpinner()
                                scopeTab == 0 && localError == null -> Column {
                                    Text("曲库里没有“$trimmed”", modifier = Modifier.fillMaxWidth(), color = palette.ink2, textAlign = TextAlign.Center)
                                    SearchOnlineButton("在线找", onClick = { scopeTab = 1; if (!answered && !onlineSearching) ask() })
                                }
                                scopeTab == 1 && answered -> Text(if (listen) "换个歌名或歌手试试" else "在线音源也没有找到。", modifier = Modifier.fillMaxWidth(), color = palette.ink2, textAlign = TextAlign.Center)
                            }
                        }
                        if (filterTab == 0 && activeTracks.size > 8) item {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("歌曲", style = sectionTitleStyle, color = palette.inkBright)
                                PwaButton("看全部 ${activeTracks.size}${if (songsMoreFlag) "+" else ""}", kind = PwaBtnKind.Quiet, small = true, onClick = { filterTab = 1 })
                            }
                        }
                        if (showSongs) {
                            if (scopeTab == 0 && localSearchNear) {
                                item(key = "search_near_notice") {
                                    Text(
                                        text = "曲库里没有“$trimmed”，下面是差一个字的，看看是不是要找的",
                                        color = palette.ink3,
                                        fontSize = DesignTokens.TypeSize.caption,
                                        modifier = Modifier.padding(bottom = DesignTokens.Layout.trackCoverRadiusDp),
                                    )
                                }
                            }
                            val shown = if (filterTab == 0) activeTracks.take(8) else activeTracks
                            keyedItemsIndexed(shown, "hit", Track::id) { idx, track ->
                                SearchHit(track, scopeTab == 1, track.id == currentTrackId, idx < shown.lastIndex,
                                    feedback.waiting == track.id, busy, onEnqueueNext) { playHit(track, activeTracks) }
                            }
                            if (filterTab == 1 && scopeTab == 1 && onlineHasMore) {
                                item(key = "online_load_more") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = DesignTokens.Layout.playerCoverRadiusDp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        PwaButton(
                                            text = if (onlinePaging) "正在加载…" else "加载更多",
                                            kind = PwaBtnKind.Quiet,
                                            enabled = !onlinePaging,
                                            onClick = loadMoreOnlineSongs,
                                        )
                                    }
                                }
                            }
                        }
                        if (scopeTab == 1 && !onlineSearching && down.isNotEmpty()) item {
                            Text("${down}这次没有回应。", color = palette.ink2)
                            PwaButton("再搜一次", small = true, kind = PwaBtnKind.Quiet, onClick = { ask() })
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun SearchOnlineButton(label: String, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Box(Modifier.fillMaxWidth().padding(top = DesignTokens.Layout.spaceXlDp), contentAlignment = Alignment.Center) {
        Box(Modifier.heightIn(min = DesignTokens.Layout.folderTouchDp)
            .clip(RoundedCornerShape(DesignTokens.Layout.chipRadiusDp))
            .background(palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f))
            .clickable(onClick = onClick)
            .padding(horizontal = DesignTokens.Layout.gutterDp, vertical = DesignTokens.Layout.spaceSmDp),
            contentAlignment = Alignment.Center) {
            Text(label, color = palette.inkBright, fontSize = DesignTokens.TypeSize.body, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun SearchGroupRow(
    title: String,
    leadLabel: String,
    sourceKey: String = "",
    origin: String = "",
    sourceName: String = "",
    tailText: String = "",
    artwork: com.trackferry.nativeapp.model.ArtworkPalette,
    coverUrl: String? = null,
    isCircle: Boolean,
    showDivider: Boolean,
    waiting: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    onPlay: () -> Unit,
) {
    val palette = LocalPalette.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = DesignTokens.Layout.trackRowMinHeightDp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onClick)
                .padding(vertical = 7.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverArtwork(
                artwork = artwork,
                size = DesignTokens.Layout.hitCoverDp,
                cornerRadius = if (isCircle) DesignTokens.Layout.hitCoverDp / 2 else DesignTokens.Layout.spaceMdDp,
                coverUrl = coverUrl,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = palette.inkBright,
                    fontSize = DesignTokens.TypeSize.body,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                ) {
                    if (leadLabel.isNotBlank()) {
                        Text(
                            text = leadLabel,
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.caption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (sourceKey.isNotBlank() && sourceName.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
                        ) {
                            SourceBadgeIcon(
                                source = sourceKey,
                                origin = origin.ifBlank { null },
                                size = DesignTokens.Layout.gutterDp - DesignTokens.Layout.dockCapsulePaddingDp,
                            )
                            Text(
                                text = sourceName,
                                color = palette.ink2,
                                fontSize = DesignTokens.TypeSize.caption,
                                maxLines = 1,
                            )
                        }
                    }
                    if (tailText.isNotBlank()) {
                        Text(
                            text = tailText,
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.caption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(palette.elevated2.copy(alpha = 0.85f))
                    .border(0.6.dp, palette.lineSoft, CircleShape)
                    .iconButton("播放$title", enabled = !busy, onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                if (waiting) PlaybackSpinner() else TfVectorIcon(icon = TfIcon.Play, tint = palette.inkBright, size = 15.dp)
            }
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 64.dp)
                    .height(0.5.dp)
                    .background(palette.lineSoft),
            )
        }
    }
}

@Composable
private fun SearchHit(track: Track, online: Boolean, isPlaying: Boolean, divider: Boolean,
    waiting: Boolean, busy: Boolean, onEnqueueNext: (Track) -> Unit, onPlay: () -> Unit) {
    val actions = LocalTrackFerryActions.current
    val palette = LocalPalette.current
    val sourceCatalog by SourceCatalog.state.collectAsState()
    val isUnavailable = online && (track.restricted || track.dead.isNotBlank())
    val noteText = when {
        track.dead.isNotBlank() -> "放不了"
        track.restricted -> "要会员"
        else -> track.note
    }
    val displaySourceName = if (online) {
        SourceCatalog.sourceDisplayName(track.sourceKey, track.origin, sourceCatalog)
            .ifBlank { track.sourcePlatform }
    } else ""
    Column(modifier = Modifier.fillMaxWidth().alpha(if (isUnavailable) 0.50f else 1f)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = DesignTokens.Layout.trackRowMinHeightDp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(enabled = !isUnavailable && !busy) {
                    onPlay()
                }
                .padding(vertical = 7.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(DesignTokens.Layout.hitCoverDp),
                contentAlignment = Alignment.Center,
            ) {
                if (online && track.coverUrl.isNullOrBlank()) {
                    SourceBadgeIcon(
                        source = track.sourceKey,
                        origin = track.origin,
                        size = DesignTokens.Layout.trackCoverSizeDp,
                    )
                } else {
                    CoverArtwork(artwork = track.artwork, size = DesignTokens.Layout.hitCoverDp, cornerRadius = DesignTokens.Layout.spaceMdDp, coverUrl = track.coverUrl)
                }
                if (waiting || isPlaying) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(DesignTokens.Layout.spaceMdDp))
                            .background(Color.Black.copy(alpha = 0.48f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (waiting) PlaybackSpinner(Color.White)
                        else PlayingEqBars(color = Color.White, barWidth = 2.5.dp, maxHeight = 15.dp)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.titleWithAlso,
                    color = if (isPlaying) palette.stone else palette.inkBright,
                    fontSize = DesignTokens.TypeSize.body,
                    fontWeight = if (isPlaying) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                ) {
                    Text(
                        text = artistCredits(track.artist).second.joinToString(" / ").ifBlank { "没有歌手信息" },
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (online && displaySourceName.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
                        ) {
                            SourceBadgeIcon(
                                source = track.sourceKey,
                                origin = track.origin,
                                size = DesignTokens.Layout.gutterDp - DesignTokens.Layout.dockCapsulePaddingDp,
                            )
                            Text(
                                text = displaySourceName,
                                color = palette.ink2,
                                fontSize = DesignTokens.TypeSize.dockLabel,
                                maxLines = 1,
                            )
                        }
                    }
                    if (track.album.isNotBlank()) Text(track.album, color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false))
                    if (online && noteText.isNotBlank()) {
                        Text(
                            text = noteText,
                            color = if (isUnavailable) palette.bad else palette.ink2,
                            fontSize = DesignTokens.TypeSize.dockLabel,
                            fontWeight = if (isUnavailable) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
            if (!online) MvTag(track, Modifier.padding(horizontal = DesignTokens.Layout.spaceSmDp))
            // 对齐 Search.tsx:252：不可播（要会员/放不了）曲目隐藏右侧 ··· 菜单按钮
            if (!isUnavailable) {
                Box(
                    modifier = Modifier
                        .size(DesignTokens.Layout.folderChildArtDp, DesignTokens.Layout.searchBoxHeightDp)
                        .clip(CircleShape)
                        .iconButton("${track.title}，更多操作") {
                            actions?.openSearchMenu(track, online) ?: onEnqueueNext(track)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    TfVectorIcon(icon = TfIcon.MoreDots, tint = palette.ink2, size = DesignTokens.Layout.deviceIconDp)
                }
            }
        }
        if (divider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 64.dp)
                    .height(0.5.dp)
                    .background(palette.lineSoft),
            )
        }
    }
}

internal fun searchQueue(query: String, chosen: Track, rows: List<Track>): Pair<List<Track>, Int> {
    fun bare(s: String): String {
        val low = s.lowercase()
        val short = low.replace(Regex("""[(（\[【《〈<].*$|\s[-–—~～].*$|[-–—]\s*[《(（].*$"""), "")
        return short.filter { it.isLetterOrDigit() }.ifBlank { low.filterNot(Char::isWhitespace) }
    }
    val k = bare(query)
    val title = bare(chosen.title)
    if (k.isBlank() || listOf(title, bare(chosen.also)).any { k in it || it.length >= 2 && it in k }) return listOf(chosen) to 0
    val seen = hashSetOf(title)
    val queue = rows.filter { it.id == chosen.id || !it.restricted && it.dead.isBlank() && seen.add(bare(it.title)) }
    val at = queue.indexOfFirst { it.id == chosen.id }
    return if (at < 0) listOf(chosen) to 0 else queue to at
}

internal fun unansweredSources(sources: org.json.JSONArray?) = buildList {
    if (sources != null) for (i in 0 until sources.length()) {
        val item = sources.optJSONObject(i) ?: continue
        if (item.optString("state") in setOf("error", "open")) add(SourceCatalog.stopLabel(item.optString("source")))
    }
}.distinct().joinToString("、")

/** 空态每段的标题行，同网页 `.search-head`：20 号标题，右边「清空」。 */
@Composable
private fun SearchSectionHead(title: String, style: TextStyle, onClear: () -> Unit) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = DesignTokens.Layout.chipHeightDp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = palette.inkBright, style = style)
        Text(
            "清空",
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.body,
            modifier = Modifier
                .clickable(onClick = onClear)
                .padding(vertical = DesignTokens.Layout.spaceLgDp),
        )
    }
}

/** 和网页一样最多列 12 位。 */
private const val COMMON_SINGERS = 12

/**
 * 没输入时列的歌手：取服务端 `/api/library/shelf`，歌多的更常出现，和网页同一个取法。
 * 连不上时用本机曲库里歌最多的几位顶上，不按字母排。
 */
@Composable
private fun rememberCommonSingers(app: TrackFerryApp?, local: List<Artist>): List<Artist> {
    val live = AdminApiHelper.rememberIsLive(app)
    val base = app?.activeBaseUrl().orEmpty()
    var drawn by remember(base) { mutableStateOf<List<Artist>>(emptyList()) }
    LaunchedEffect(app, live, base) {
        if (app == null || !live || drawn.isNotEmpty()) return@LaunchedEffect
        AdminApiHelper.requestJson(app, "GET", "/api/library/shelf").onSuccess { obj ->
            drawn = ClientApiService.parseShelfArtists(obj, base).take(COMMON_SINGERS)
        }
    }
    val fallback = remember(local) { local.sortedByDescending { it.trackCount }.take(COMMON_SINGERS) }
    return drawn.ifEmpty { fallback }
}
