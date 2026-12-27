package com.trackferry.nativeapp.ui

import com.trackferry.nativeapp.stage.WaterPicture
import com.trackferry.nativeapp.stage.WaterBackdrop
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import com.trackferry.nativeapp.model.ClientMeInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import com.trackferry.nativeapp.design.TfSwitch
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.data.NetworkRepository
import com.trackferry.nativeapp.network.AdminApiHelper
import com.trackferry.nativeapp.network.ClientApiService
import com.trackferry.nativeapp.network.ListAbout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import com.trackferry.nativeapp.core.PinyinSearch
import com.trackferry.nativeapp.core.SourceCatalog
import com.trackferry.nativeapp.core.agoText
import com.trackferry.nativeapp.core.grouped
import com.trackferry.nativeapp.core.TitleOrder
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.GlassBottomSheet
import com.trackferry.nativeapp.design.LiquidGlassSurface
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.design.rememberIosFlingBehavior
import com.trackferry.nativeapp.model.Album
import com.trackferry.nativeapp.model.Artist
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.model.CatalogSort
import com.trackferry.nativeapp.model.LibrarySnapshot
import com.trackferry.nativeapp.model.NeteaseAccountPlaylist
import com.trackferry.nativeapp.model.NeteasePlaylist
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.Playlist
import com.trackferry.nativeapp.model.PlaylistSource
import com.trackferry.nativeapp.model.SyncedPlaylistEntry
import com.trackferry.nativeapp.model.SyncedPlaylistSummary
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.stage.CoverArtwork
import com.trackferry.nativeapp.stage.formatDuration

internal enum class PwaBtnKind { Default, Primary, Quiet, Danger }

/**
 * 1:1 复刻 PWA `.back`（`app.css:508` + `library-catalog.css:36-43`）：
 * 纯返回箭头 + 文字，无背景、无边框、无胶囊。
 */
@Composable
internal fun LibraryBackLink(
    label: String,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier
            .heightIn(min = DesignTokens.Layout.chipHeightDp)
            .clickable(onClick = onClick)
            .padding(end = DesignTokens.Layout.playerCoverRadiusDp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
    ) {
        TfVectorIcon(icon = TfIcon.Back, tint = palette.ink2, size = DesignTokens.Layout.gutterDp)
        Text(
            text = label,
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.body,
            fontWeight = FontWeight(520),
        )
    }
}

/**
 * 1:1 复刻 PWA `.btn` / `.btn-primary` / `.btn-quiet` / `.btn-danger` / `.btn-small`（`app.css:403-407`）：
 * 圆角固定 6dp，`.btn-quiet` 完全无背景，`.btn` 使用柔和底色而非硬反黑/白。
 */
@Composable
internal fun PwaButton(
    text: String,
    onClick: () -> Unit,
    kind: PwaBtnKind = PwaBtnKind.Default,
    small: Boolean = false,
    enabled: Boolean = true,
    icon: TfIcon? = null,
    minHeight: Dp? = null,
) {
    val palette = LocalPalette.current
    val radius = DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2
    val shape = RoundedCornerShape(radius)
    val bg = when (kind) {
        PwaBtnKind.Primary -> palette.stone
        PwaBtnKind.Danger -> palette.heart
        PwaBtnKind.Quiet -> Color.Transparent
        PwaBtnKind.Default -> palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f)
    }
    val fg = when (kind) {
        PwaBtnKind.Primary -> palette.inkOnStone
        PwaBtnKind.Danger -> Color.White
        PwaBtnKind.Quiet -> palette.ink2
        PwaBtnKind.Default -> palette.inkBright
    }
    val minH = minHeight ?: if (small) DesignTokens.Layout.sheetHandleWidthDp else DesignTokens.Layout.chipHeightDp
    val hPad = if (kind == PwaBtnKind.Quiet) DesignTokens.Layout.dockBottomMarginDp else DesignTokens.Layout.gutterDp
    Row(
        modifier = Modifier
            .heightIn(min = minH)
            .alpha(if (enabled) 1f else 0.42f)
            .clip(shape)
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = hPad),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
    ) {
        if (icon != null) {
            TfVectorIcon(icon = icon, tint = fg, size = DesignTokens.Layout.dockBottomMarginDp)
        }
        Text(
            text = text,
            color = fg,
            fontSize = if (small) DesignTokens.TypeSize.caption else DesignTokens.TypeSize.body,
            fontWeight = FontWeight(520),
            maxLines = 1,
        )
    }
}

/**
 * 1:1 复刻 PWA `.kind-chips`（`app.css:1449-1454` + `AddTo.tsx:58-63 ListSourcePicker`）。
 */
@Composable
private fun PwaKindChips(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    val palette = LocalPalette.current
    val chipShape = RoundedCornerShape(DesignTokens.Layout.gutterDp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, opt ->
            val isSelected = index == selected
            Box(
                modifier = Modifier
                    .heightIn(min = DesignTokens.Layout.dockLensRadiusDp)
                    .clip(chipShape)
                    .background(if (isSelected) palette.ink.copy(alpha = 0.16f) else Color.Transparent)
                    .then(
                        if (isSelected) Modifier
                        else Modifier.border(
                            width = DesignTokens.Glass.borderWidth,
                            color = palette.ink.copy(alpha = 0.14f),
                            shape = chipShape,
                        )
                    )
                    .clickable { onSelect(index) }
                    .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = opt,
                    color = palette.inkBright.copy(alpha = if (isSelected) 1f else 0.78f),
                    fontSize = DesignTokens.TypeSize.caption,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 用来源标识选中当前可写服务器。全部、只读或已停用的来源默认回到本地。 */
internal fun createSourceFor(filter: String, sources: List<PlaylistSource>): String =
    sources.firstOrNull { it.id == filter && it.canCreate }?.id ?: "local"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaylistsCatalogScreenV2(
    library: LibrarySnapshot,
    activeOutput: OutputTarget,
    onOpenOutputSheet: () -> Unit,
    onBack: () -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onPlayPlaylist: (Playlist) -> Unit,
    onOpenNeteasePlaylist: (String) -> Unit,
    onPlayNeteasePlaylist: (NeteasePlaylist) -> Unit,
    onFollowNetease: suspend (String?, Boolean) -> Result<NeteasePlaylist>,
    onOpenCreatePlaylist: (String) -> Unit,
) {
    val app = LocalContext.current.applicationContext as? TrackFerryApp
    RefreshListCovers(app)
    val palette = LocalPalette.current
    val isLive = AdminApiHelper.rememberIsLive(app)
    val currentMe by (app?.currentMe?.collectAsState() ?: remember { mutableStateOf(ClientMeInfo()) })
    val canManageNetease = !isLive || currentMe.canSettings
    var query by rememberSaveable { mutableStateOf("") }
    var sourceFilter by rememberSaveable { mutableStateOf("all") }
    var addingNetease by remember { mutableStateOf(false) }
    val sources = library.playlistSources
    val session = LocalListSession.current
    val active = LocalTabActive.current
    val live = songsOnline(app, isLive) && session != null
    var selectedLists by remember(sourceFilter, session, live) { mutableStateOf<List<Playlist>?>(null) }
    var readError by remember(sourceFilter, session, live) { mutableStateOf<String?>(null) }
    var retry by remember { mutableStateOf(0) }
    LaunchedEffect(sourceFilter, session, active, live, retry) {
        if (!active || !live || app == null) return@LaunchedEffect
        readError = null
        playbackResult {
            if (sourceFilter == "all") app.networkRepository.refreshPlaylists().getOrThrow()
            else withContext(Dispatchers.IO) {
                val id = URLEncoder.encode(sourceFilter, "UTF-8")
                val result = session.request("GET", "/api/library/playlists?source=$id")
                ClientApiService.parsePlaylistsJson(result.toString(), app.activeBaseUrl())
            }
        }.onSuccess { selectedLists = it }.onFailure { readError = it.message ?: "读取歌单失败" }
    }
    val sourceFiltered = remember(library.playlists, sourceFilter, selectedLists, live) {
        when {
            sourceFilter == "all" -> library.playlists
            live -> selectedLists.orEmpty()
            sourceFilter == "local" -> library.playlists.filter { it.isLocal }
            else -> library.playlists.filter { it.guid.substringBefore('~') == sourceFilter }
        }
    }
    val waiting = live && selectedLists == null && sourceFiltered.isEmpty()
    val filtered = remember(sourceFiltered, query) {
        val k = query.trim().lowercase()
        if (k.isEmpty()) sourceFiltered
        else sourceFiltered.filter { it.name.lowercase().contains(k) || PinyinSearch.matches(it.name, k) }
    }
    val bottomClearance = DesignTokens.Layout.dockHeightDp + DesignTokens.Layout.nowBarHeightDp + DesignTokens.Layout.sheetHandleWidthDp + navBarBottom()
    val playlistCols = adaptiveGridColumns(phone = 2, tablet = 4, largeTablet = 4)

    val list = rememberLazyListState()
    LazyColumn(
        state = if (waiting) rememberLazyListState() else list,
        flingBehavior = rememberIosFlingBehavior(),
        contentPadding = PaddingValues(
            start = DesignTokens.Layout.gutterDp,
            end = DesignTokens.Layout.gutterDp,
            top = DesignTokens.Layout.trackCoverRadiusDp,
            bottom = bottomClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        item(key = "pls_top") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LibraryBackLink(label = LocalLibraryBackLabel.current, onClick = onBack)
                OutputPillBadge(activeOutput = activeOutput, onClick = onOpenOutputSheet)
            }
        }
        item(key = "pls_head") {
            val session = LocalListSession.current
            val active = LocalTabActive.current
            var toolsOpen by remember(session, active) { mutableStateOf(false) }
            var importOpen by remember { mutableStateOf(false) }
            val ctxApp = LocalContext.current.applicationContext as? TrackFerryApp
            val importScope = rememberCoroutineScope()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
                ) {
                    Text(
                        text = "歌单",
                        color = palette.inkBright,
                        fontSize = DesignTokens.TypeSize.displayLarge,
                        lineHeight = DesignTokens.TypeSize.displayLargeLineHeight,
                        fontWeight = FontWeight(520),
                    )
                    Text(
                        text = "${sourceFiltered.size} 个",
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.body,
                        modifier = Modifier.padding(bottom = DesignTokens.Layout.dockCapsulePaddingDp / 2),
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(DesignTokens.Layout.chipHeightDp)
                            .clip(CircleShape)
                            .semantics { contentDescription = createPlaylistTitle(library.playlistSources) }
                            .clickable { onOpenCreatePlaylist(createSourceFor(sourceFilter, library.playlistSources)) },
                        contentAlignment = Alignment.Center,
                    ) {
                        TfVectorIcon(
                            icon = TfIcon.Plus,
                            tint = palette.ink2,
                            size = DesignTokens.Layout.gutterDp + DesignTokens.Layout.dockCapsulePaddingDp / 2,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(DesignTokens.Layout.chipHeightDp)
                            .clip(CircleShape)
                            .semantics { contentDescription = "更多歌单操作" }
                            .clickable { toolsOpen = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        TfVectorIcon(
                            icon = TfIcon.MoreDots,
                            tint = palette.ink2,
                            size = DesignTokens.Layout.gutterDp + DesignTokens.Layout.dockCapsulePaddingDp / 2,
                        )
                    }
                }
            }
            if (toolsOpen && active) {
                PlaylistToolsDialog(ctxApp, canExport = isLive && sourceFiltered.isNotEmpty(),
                    onImport = { toolsOpen = false; importOpen = true }, onDismiss = { toolsOpen = false })
            }
            if (importOpen) {
                PlaylistImportDialog(
                    app = ctxApp,
                    onImported = { importScope.launch { ctxApp?.networkRepository?.refreshPlaylists() } },
                    onDismiss = { importOpen = false },
                )
            }
        }
        if (sources.size > 1) {
            item(key = "pls_sources") {
                PwaKindChips(
                    options = listOf("全部歌单") + sources.map { it.name },
                    selected = sources.indexOfFirst { it.id == sourceFilter } + 1,
                    onSelect = {
                        sourceFilter = sources.getOrNull(it - 1)?.id ?: "all"
                        query = ""
                    },
                )
            }
        }
        readError?.let { error -> item(key = "pls_error") {
            ListMessage(error, failed = true) { PwaButton("重试", small = true, onClick = { retry++ }) }
        } }
        if (sourceFilter == "all" && library.unavailablePlaylists.isNotEmpty()) item(key = "pls_unavailable") {
            ListMessage("${library.unavailablePlaylists.joinToString("、")}的歌单暂时读不到")
        }
        if (sourceFiltered.size > 12) {
            item(key = "pls_filter") {
                CatalogFilterBar(query = query, onQueryChange = { query = it }, placeholder = "找歌单")
            }
        }
        if (waiting) {
            if (readError == null) item { LoadingState("正在加载歌单…") }
        } else if (sourceFiltered.isEmpty()) {
            if (readError == null && (sourceFilter != "all" || library.unavailablePlaylists.isEmpty())) item(key = "pls_empty") {
                Text(
                    text = when (sourceFilter) {
                        "local" -> "还没有本地歌单。"
                        "all" -> "还没有歌单，点上方的「＋」新建。"
                        else -> "这个曲库还没有歌单。"
                    },
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.body,
                )
            }
        } else if (filtered.isEmpty()) {
            item(key = "pls_nomatch") {
                Text(
                    text = "没有叫这个名字的歌单。",
                    color = palette.ink3,
                    fontSize = DesignTokens.TypeSize.body,
                )
            }
        } else {
            val rows = filtered.chunked(playlistCols)
            keyedItems(
                items = rows,
                key = { row -> "pls_row_" + row.joinToString("|") { it.id } },
                contentType = { "grid_row" },
            ) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
                ) {
                    row.forEach { pl ->
                        PlaylistSquareTile(
                            playlist = pl,
                            onOpen = { onOpenPlaylist(pl) },
                            onPlay = { onPlayPlaylist(pl) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(playlistCols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        // 1:1 移植 Library.tsx:240 + 955-1019 `NeteaseShelf`（网易云歌单）
        if ((sourceFilter == "all" || sourceFilter == "local") && (canManageNetease || library.neteasePlaylists.isNotEmpty())) {
            item(key = "ne_shelf_head") {
                Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "网易云歌单",
                        color = palette.inkBright,
                        fontSize = DesignTokens.TypeSize.titleHero,
                        fontWeight = FontWeight(520),
                    )
                    if (library.neteasePlaylists.isNotEmpty()) {
                        Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                        Text(
                            text = library.neteasePlaylists.size.toString(),
                            color = palette.ink3,
                            fontSize = DesignTokens.TypeSize.body,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (canManageNetease) {
                        Text(
                            text = if (addingNetease) "收起" else "添加",
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.caption,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                                .clickable { addingNetease = !addingNetease }
                                .padding(horizontal = DesignTokens.Layout.trackCoverRadiusDp, vertical = DesignTokens.Layout.sheetHandleHeightDp),
                        )
                    }
                }
            }

            if (canManageNetease) {
                item(key = "ne_follow_panel") {
                    AnimatedVisibility(
                        visible = addingNetease,
                        enter = expandVertically(spring(dampingRatio = 0.86f, stiffness = 420f)) + fadeIn(tween(180)),
                        exit = shrinkVertically(spring(dampingRatio = 0.90f, stiffness = 460f)) + fadeOut(tween(140)),
                    ) {
                        FollowNeteasePanel(
                            linked = library.neteaseLinked,
                            accountPlaylists = library.neteaseAccountPlaylists,
                            onFollow = { link, liked, openAfter ->
                                val res = onFollowNetease(link, liked)
                                res.onSuccess { created ->
                                    if (openAfter) {
                                        addingNetease = false
                                        onOpenNeteasePlaylist(created.id)
                                    }
                                }
                                res
                            },
                        )
                    }
                }
            }

            if (library.neteasePlaylists.isEmpty() && !addingNetease) {
                item(key = "ne_empty") {
                    Text(
                        text = "把网易云的歌单同步过来：只读，每天自动刷新，曲库有的歌放曲库的。",
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.body,
                    )
                }
            } else if (library.neteasePlaylists.isNotEmpty()) {
                val neRows = library.neteasePlaylists.chunked(playlistCols)
                keyedItems(
                    items = neRows,
                    key = { row -> "ne_row_" + row.joinToString("|") { it.id } },
                    contentType = { "ne_grid_row" },
                ) { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
                    ) {
                        row.forEach { ne ->
                            NeteasePlaylistTile(
                                playlist = ne,
                                onOpen = { onOpenNeteasePlaylist(ne.id) },
                                onPlay = { onPlayNeteasePlaylist(ne) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(playlistCols - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun NeteasePlaylistTile(
    playlist: NeteasePlaylist,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val customCover = rememberListCover(LocalContext.current.applicationContext as? TrackFerryApp, playlist.id)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
            .clickable(onClick = onOpen),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
        ) {
            CoverArtwork(
                artwork = playlist.artwork,
                size = DesignTokens.Layout.playerCoverDp + DesignTokens.Layout.dockHeightDp,
                cornerRadius = DesignTokens.Layout.trackCoverRadiusDp,
                coverUrl = customCover ?: playlist.coverUrl,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(DesignTokens.Layout.trackCoverRadiusDp)
                    .size(DesignTokens.Layout.sheetHandleWidthDp)
                    .clip(CircleShape)
                    .background(palette.bg.copy(alpha = 0.72f))
                    .clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                TfVectorIcon(icon = TfIcon.Play, tint = palette.inkBright, size = DesignTokens.Layout.dockBottomMarginDp)
            }
        }
        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
        Text(
            text = playlist.name,
            color = palette.inkBright,
            fontSize = DesignTokens.TypeSize.body,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = if (playlist.syncError != null) "上次没刷新成" else "${grouped(playlist.trackCount)} 首",
            color = if (playlist.syncError != null) palette.heart else palette.ink3,
            fontSize = DesignTokens.TypeSize.caption,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 1:1 移植 `web/src/pages/Library.tsx:980-1019` 的 `FollowNetease`。
 */
@Composable
private fun FollowNeteasePanel(
    linked: Boolean,
    accountPlaylists: List<NeteaseAccountPlaylist>,
    onFollow: suspend (String?, Boolean, Boolean) -> Result<NeteasePlaylist>,
) {
    val palette = LocalPalette.current
    var link by remember { mutableStateOf("") }
    val followScope = rememberCoroutineScope()
    var following by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val cardShape = RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp)
    val inputShape = RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(palette.ink.copy(alpha = if (palette.isDark) 0.06f else 0.045f))
            .border(DesignTokens.Glass.borderWidth * 0.75f, palette.lineSoft, cardShape)
            .padding(DesignTokens.Layout.gutterDp),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = DesignTokens.Layout.nowBarCoverSizeDp)
                    .clip(inputShape)
                    .background(palette.ink.copy(alpha = if (palette.isDark) 0.09f else 0.065f))
                    .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (link.isEmpty()) {
                    Text(
                        text = "网易云歌单的分享链接或 ID",
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = link,
                    onValueChange = {
                        link = it
                        errorMsg = null
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = palette.inkBright, fontSize = DesignTokens.TypeSize.body),
                    cursorBrush = SolidColor(palette.stone),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            PwaButton(
                text = "同步",
                kind = PwaBtnKind.Default,
                small = true,
                enabled = link.trim().isNotEmpty() && !following,
                onClick = {
                    following = true
                    errorMsg = null
                    followScope.launch {
                        onFollow(link.trim(), false, true).onSuccess { link = "" }
                            .onFailure { errorMsg = it.message ?: "同步失败" }
                        following = false
                    }
                },
            )
        }

        if (errorMsg != null) {
            Text(text = errorMsg!!, color = palette.heart, fontSize = DesignTokens.TypeSize.caption)
        }

        if (linked) {
            Text(
                text = "已连接的网易云账号里的歌单：",
                color = palette.ink3,
                fontSize = DesignTokens.TypeSize.caption,
            )
            Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                accountPlaylists.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = DesignTokens.Layout.nowBarHeightDp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
                    ) {
                        CoverArtwork(
                            artwork = item.artwork,
                            size = DesignTokens.Layout.nowBarCoverSizeDp,
                            cornerRadius = DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2,
                            coverUrl = item.coverUrl,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (item.liked) "我喜欢的音乐" else item.name,
                                color = palette.inkBright,
                                fontSize = DesignTokens.TypeSize.body,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val sub = buildString {
                                append("${item.count} 首")
                                if (!item.mine && item.owner.isNotBlank()) append("　${item.owner}")
                            }
                            Text(
                                text = sub,
                                color = palette.ink3,
                                fontSize = DesignTokens.TypeSize.micro,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (item.followed) {
                            Text(
                                text = "已同步",
                                color = palette.stone,
                                fontSize = DesignTokens.TypeSize.caption,
                                modifier = Modifier.padding(horizontal = DesignTokens.Layout.dockBottomMarginDp),
                            )
                        } else {
                            PwaButton(
                                text = "同步",
                                kind = PwaBtnKind.Quiet,
                                small = true,
                                enabled = !following,
                                onClick = {
                                    following = true
                                    errorMsg = null
                                    followScope.launch {
                                        onFollow(if (item.liked) null else item.id, item.liked, false)
                                            .onFailure { errorMsg = it.message ?: "同步失败" }
                                        following = false
                                    }
                                },
                            )
                        }
                    }
                }
            }
        } else {
            Text(
                text = "在设置里连上网易云账号，就能直接从账号里挑，也能同步“我喜欢的音乐”。",
                color = palette.ink3,
                fontSize = DesignTokens.TypeSize.caption,
            )
        }

        Text(
            text = "只从网易云单向同步，每天刷新一次；这里只能看、不能改。",
            color = palette.ink3,
            fontSize = DesignTokens.TypeSize.caption,
        )
    }
}

/**
 * 在线歌手页里的「专辑」横排，同网页 `OnlineAlbums`：一页页往后加载，点开是在线专辑页。
 */
@Composable
private fun OnlineArtistAlbumsRail(app: TrackFerryApp?, artist: OnlineShelf, onOpen: (OnlineShelf) -> Unit) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    var items by remember(artist.id) { mutableStateOf<List<OnlineShelf>>(emptyList()) }
    var info by remember(artist.id) { mutableStateOf(Triple(0, false, 1)) } // total, more, page
    var busy by remember(artist.id) { mutableStateOf(false) }
    var years by remember(artist.id) { mutableStateOf<Map<String, String>>(emptyMap()) }
    fun load(page: Int) {
        if (app == null || busy) return
        busy = true
        scope.launch {
            val src = URLEncoder.encode(artist.source, "UTF-8").replace("+", "%20")
            val rid = URLEncoder.encode(artist.rawId, "UTF-8").replace("+", "%20")
            AdminApiHelper.requestJson(app, "GET", "/api/library/online/artists/$src/$rid/albums?page=$page").onSuccess { obj ->
                val base = app.activeBaseUrl()
                val arr = obj.optJSONArray("items")
                val got = buildList {
                    if (arr != null) for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val name = o.optString("name").ifBlank { continue }
                        val id = o.optString("id").ifBlank { continue }
                        val cov = o.optString("cover")
                        add(
                            OnlineShelf(
                                kind = "album",
                                source = o.optString("source").ifBlank { artist.source },
                                rawId = id,
                                name = name,
                                from = o.optString("artist"),
                                coverUrl = if (cov.isNotBlank() && base.isNotBlank()) app.apiService.coverUrl(base, cov) else null,
                                artwork = ClientApiService.paletteForSeed(name + id),
                            ) to listOf(
                                o.optLong("released_ms", 0L).takeIf { it > 0L }?.let { java.util.Calendar.getInstance().apply { timeInMillis = it }.get(java.util.Calendar.YEAR).toString() },
                                o.optInt("songs", 0).takeIf { it > 0 }?.let { "$it 首" },
                            ).filterNotNull().joinToString(" · "),
                        )
                    }
                }
                years = years + got.associate { it.first.id to it.second }
                val fresh = got.map { it.first }
                items = if (page > 1) items + fresh.filter { f -> items.none { it.id == f.id } } else fresh
                info = Triple(obj.optInt("total", 0), obj.optBoolean("more", false), obj.optInt("page", page).coerceAtLeast(page))
            }
            busy = false
        }
    }
    LaunchedEffect(artist.id) { load(1) }
    if (items.isEmpty()) return
    val tile = DesignTokens.Layout.playerCoverDp
    Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(text = "专辑", color = palette.inkBright, fontSize = DesignTokens.TypeSize.sheetTitle, fontWeight = FontWeight.SemiBold)
            if (info.first > 0) {
                Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                Text(text = info.first.toString(), color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp)) {
            keyedItems(items, key = { it.id }) { alb ->
                Column(
                    modifier = Modifier
                        .width(tile)
                        .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                        .clickable { onOpen(alb) },
                ) {
                    CoverArtwork(
                        artwork = alb.artwork,
                        size = tile,
                        cornerRadius = DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2,
                        coverUrl = alb.coverUrl,
                    )
                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                    Text(text = alb.name, color = palette.inkBright, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val sub = years[alb.id].orEmpty()
                    if (sub.isNotBlank()) Text(text = sub, color = palette.ink3, fontSize = DesignTokens.TypeSize.micro, maxLines = 1)
                }
            }
            if (info.second) {
                item(key = "online_albums_more") {
                    Box(
                        modifier = Modifier
                            .size(tile)
                            .clip(RoundedCornerShape(DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2))
                            .background(palette.ink.copy(alpha = if (palette.isDark) 0.08f else 0.06f))
                            .clickable(enabled = !busy) { load(info.third + 1) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = if (busy) "加载中…" else "加载更多", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    }
                }
            }
        }
    }
}

/**
 * 1:1 移植 `web/src/pages/Library.tsx:1069-1162` 的 `FixedListPage`（网易云同步歌单只读详情页）：
 * - 封面 + `网易云 · 只读` + 歌单名 + `SumLine` + `Meter` 双色占比条 + 同步时间说明；
 * - `.fixed-acts`：播放全部 / 只看曲库有的 / 现在刷新 / 导出曲库没有的 / 不再同步（确认抽屉）；
 * - `随机播放设置` 折叠区；
 * - 曲目列表（来源状态：曲库 / 平台名 / 放不了 / 没找到）+ 折叠区「暂时放不了的 N 首」。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NeteasePlaylistDetailScreen(
    playlist: NeteasePlaylist,
    currentTrackId: String?,
    activeOutput: OutputTarget,
    onOpenOutputSheet: () -> Unit,
    onBack: () -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onSyncNow: suspend () -> Result<Unit>,
    onUnfollow: suspend () -> Result<Unit>,
    onOpenSearch: (String) -> Unit,
    online: OnlineShelf? = null,
    onlineBackLabel: String = "搜索",
    onOpenOnlineShelf: (OnlineShelf) -> Unit = {},
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? TrackFerryApp }
    val isLive = AdminApiHelper.rememberIsLive(app)
    val currentMe by (app?.currentMe?.collectAsState() ?: remember { mutableStateOf(ClientMeInfo()) })
    val canSyncNetease = !isLive || currentMe.canSettings
    val scope = rememberCoroutineScope()
    val bottomClearance = DesignTokens.Layout.dockHeightDp + DesignTokens.Layout.nowBarHeightDp + DesignTokens.Layout.sheetHandleWidthDp + navBarBottom()
    val shuffling = rememberShuffling(app)
    var onlyLibrary by rememberSaveable(playlist.id) { mutableStateOf(false) }
    var query by rememberSaveable(playlist.id) { mutableStateOf("") }
    var statusNotice by remember(playlist.id) { mutableStateOf<String?>(null) }
    val saveCsv = rememberDocumentSave("text/csv") { result ->
        result?.onSuccess { statusNotice = "已导出缺失曲目 CSV" }?.onFailure { statusNotice = it.message ?: "导出失败" }
    }
    var confirmDrop by remember { mutableStateOf(false) }
    var showMissingExpanded by remember(playlist.id) { mutableStateOf(false) }
    var syncNonce by remember(playlist.id) { mutableStateOf(0) }
    var syncing by remember(playlist.id) { mutableStateOf(false) }
    var remoteEntries by remember(playlist.id) { mutableStateOf<List<SyncedPlaylistEntry>?>(null) }
    var remoteSummary by remember(playlist.id) { mutableStateOf<SyncedPlaylistSummary?>(null) }
    var remoteSyncedAtMs by remember(playlist.id) { mutableStateOf(playlist.syncedAtMs) }
    var canManage by remember(playlist.id, isLive) { mutableStateOf(!isLive) }
    val rules = remember(playlist.id) { LibraryRules() }
    val orderedOnce = rules.value.ordered
    val sortByTitle = rules.value.byTitle
    // 在线专辑、歌手页以服务端给的名字、出处、封面为准（同网页 FixedListPage 读 list）
    var shownName by remember(playlist.id) { mutableStateOf(playlist.name) }
    var shownFrom by remember(playlist.id) { mutableStateOf(online?.from.orEmpty()) }
    var shownCover by remember(playlist.id) { mutableStateOf(playlist.coverUrl) }
    var shownSource by remember(playlist.id) { mutableStateOf(online?.source.orEmpty()) }
    var about by remember(playlist.id) { mutableStateOf<ListAbout?>(null) }
    WaterBackdrop(shownCover?.takeIf { it.isNotBlank() }?.let { WaterPicture.Cover(it, playlist.artwork) })

    val session = LocalListSession.current
    val active = LocalTabActive.current
    var readError by remember(playlist.id, session) { mutableStateOf<String?>(null) }
    var syncError by remember(playlist.id, playlist.syncError) { mutableStateOf(playlist.syncError) }
    var reading by remember(playlist.id, session) { mutableStateOf(isLive && session != null) }
    LaunchedEffect(playlist.id, isLive, syncNonce, session, active) {
        if (!active || !isLive || app == null || session == null) return@LaunchedEffect
        val readRevision = rules.revision
        reading = true
        readError = null
        val encId = URLEncoder.encode(playlist.id, "UTF-8").replace("+", "%20")
        playbackResult {
            val root = session.request("GET", "/api/lists/$encId")
            check(root.has("entries") || root.has("summary")) { "没有读到曲目" }
            about = ListAbout.from(root)
            canManage = root.optBoolean("can_manage", false)
            rules.read(root, readRevision)
            val listObj = root.optJSONObject("list") ?: root
            syncError = listObj.optString("sync_error").takeIf { it.isNotBlank() }
            if (online != null) {
                listObj.optString("name").takeIf { it.isNotBlank() }?.let { shownName = it }
                listObj.optString("from").takeIf { it.isNotBlank() }?.let { shownFrom = it }
                listObj.optString("source").takeIf { it.isNotBlank() }?.let { shownSource = it }
                val cov = listObj.optString("coverId").ifBlank { listObj.optString("cover") }
                val base = app.activeBaseUrl()
                if (cov.isNotBlank() && base.isNotBlank()) shownCover = app.apiService.coverUrl(base, cov)
            }
            val synced = listObj.optLong("synced_ms", root.optLong("synced_ms", remoteSyncedAtMs))
            if (synced > 0L) remoteSyncedAtMs = synced
            val sumObj = root.optJSONObject("summary") ?: listObj.optJSONObject("summary")
            val entriesArr = root.optJSONArray("entries")
            val baseUrl = app.activeBaseUrl()
            val qualityKey = app.playbackStore.state.value.qualityTier.key
            val parsedEntries = withContext(Dispatchers.Default) { buildList {
                if (entriesArr != null) {
                    for (i in 0 until entriesArr.length()) {
                        val e = entriesArr.optJSONObject(i) ?: continue
                        val state = e.optString("state", "missing")
                        val title = e.optString("title").ifBlank { continue }
                        val artist = e.optString("artist")
                        val album = e.optString("album")
                        val ref = e.optString("ref").ifBlank { "ne-$i" }
                        val trackObj = e.optJSONObject("track")
                        val onlineObj = e.optJSONObject("online")
                        // 曲库歌的时长在 track 里，条目本身常不带；都没有就留空，不显示假的 3:00
                        val knownDurMs = e.optLong("duration_ms", 0L).takeIf { it > 0L }
                            ?: trackObj?.optLong("duration_ms", 0L)?.takeIf { it > 0L }
                            ?: onlineObj?.optLong("duration_ms", 0L)?.takeIf { it > 0L }
                            ?: 0L
                        val durMs = knownDurMs.takeIf { it > 0L } ?: 180_000L
                        val srcRaw = e.optString("source").ifBlank { onlineObj?.optString("source").orEmpty() }
                        val originRaw = e.optString("origin").ifBlank { onlineObj?.optString("origin").orEmpty() }.trim()
                        val srcKey = if (srcRaw.isNotBlank()) ClientApiService.normalizeSourceKey(srcRaw) else ""
                        val byName = e.optBoolean("by_name", false) // 自己的平台放不了，播放时按歌名去别处找
                        val srcLabel = if (srcKey.isNotBlank()) SourceCatalog.sourceDisplayName(srcKey, originRaw) else null
                        val onlineKey = e.optString("key")
                            .ifBlank { onlineObj?.optString("key").orEmpty() }
                            .ifBlank { ref.removePrefix("on:").takeIf { ref.startsWith("on:") }.orEmpty() }
                        val builtTrack = when {
                            trackObj != null -> {
                                val tid = trackObj.optLong("id", 0L).takeIf { it > 0L }?.toString() ?: ref
                                val cov = trackObj.optString("cover")
                                Track(
                                    id = tid,
                                    title = trackObj.optString("title", title),
                                    artist = trackObj.optString("artist", artist),
                                    artistId = "",
                                    album = trackObj.optString("album", album),
                                    albumId = trackObj.optString("album_id"),
                                    durationMs = trackObj.optLong("duration_ms", durMs).coerceAtLeast(1_000L),
                                    coverUrl = if (cov.isNotBlank() && baseUrl.isNotBlank()) app.apiService.coverUrl(baseUrl, cov) else null,
                                    artwork = ClientApiService.paletteForSeed(tid + title),
                                    streamUrl = if (baseUrl.isNotBlank()) app.apiService.streamUrl(baseUrl, tid, qualityKey) else null,
                                    sourcePlatform = "曲库",
                                    sourceKey = "library",
                                )
                            }
                            state != "missing" && onlineKey.isNotBlank() -> {
                                val cov = e.optString("cover").ifBlank { onlineObj?.optString("cover").orEmpty() }
                                val cleanKey = onlineKey.removePrefix("online:")
                                Track(
                                    id = "online:$cleanKey",
                                    title = onlineObj?.optString("title").orEmpty().ifBlank { title },
                                    artist = onlineObj?.optString("artist").orEmpty().ifBlank { artist },
                                    artistId = "",
                                    album = onlineObj?.optString("album").orEmpty().ifBlank { album },
                                    albumId = "",
                                    durationMs = onlineObj?.optLong("duration_ms", durMs)?.coerceAtLeast(1_000L) ?: durMs,
                                    coverUrl = if (cov.isNotBlank() && baseUrl.isNotBlank()) app.apiService.coverUrl(baseUrl, cov) else null,
                                    artwork = ClientApiService.paletteForSeed(cleanKey + title),
                                    streamUrl = if (baseUrl.isNotBlank()) app.apiService.streamUrl(baseUrl, "online:$cleanKey", qualityKey,
                                        onlineObj?.optString("title").orEmpty().ifBlank { title }, onlineObj?.optString("artist").orEmpty().ifBlank { artist }) else null,
                                    sourcePlatform = srcLabel ?: "在线",
                                    sourceKey = if (byName) "online" else srcKey.ifBlank { ClientApiService.normalizeSourceKey(cleanKey.substringBefore(':')) },
                                    origin = originRaw,
                                )
                            }
                            else -> null
                        }
                        add(
                            SyncedPlaylistEntry(
                                ref = ref,
                                title = title,
                                artist = artist,
                                album = album,
                                durationMs = knownDurMs,
                                state = state,
                                sourcePlatform = if (byName) "按歌名找" else srcLabel,
                                sourceKey = if (byName) "" else srcKey,
                                origin = if (byName) "" else originRaw,
                                why = e.optString("why").ifBlank { null },
                                track = builtTrack,
                            ),
                        )
                    }
                }
            } }
            if (parsedEntries.isNotEmpty() || entriesArr != null) {
                remoteEntries = parsedEntries
            }
            if (sumObj != null) {
                remoteSummary = SyncedPlaylistSummary(
                    total = sumObj.optInt("total", parsedEntries.size),
                    library = sumObj.optInt("library", parsedEntries.count { it.state == "library" }),
                    online = sumObj.optInt("online", parsedEntries.count { it.state == "online" }),
                    byName = sumObj.optInt("by_name", 0),
                    missing = sumObj.optInt("missing", parsedEntries.count { it.state == "missing" }),
                )
            } else if (entriesArr != null) {
                remoteSummary = SyncedPlaylistSummary(
                    total = parsedEntries.size,
                    library = parsedEntries.count { it.state == "library" },
                    online = parsedEntries.count { it.state == "online" },
                    missing = parsedEntries.count { it.state == "missing" },
                )
            }
        }.onFailure { readError = it.message ?: "读取失败" }
        reading = false
    }

    val changeRule = rememberRuleChange(playlist.id, rules) { syncNonce++ }
    val rowPlayback = rememberEntryPlayback(playlist.id, app?.playbackStore?.state)
    val effectiveEntries = remoteEntries ?: playlist.entries
    val effectiveSummary = remoteSummary ?: playlist.summary

    val k = query.trim().lowercase()
    val filteredEntries = remember(effectiveEntries, onlyLibrary, k, sortByTitle) {
        val base = effectiveEntries.filter { e ->
            (!onlyLibrary || e.state == "library") &&
                (k.isEmpty() || "${e.title} ${e.artist} ${e.album}".lowercase().contains(k) || PinyinSearch.matches(e.title, k))
        }
        if (sortByTitle) TitleOrder.sorted(base) { it.title } else base
    }
    val playableEntries = remember(filteredEntries) {
        filteredEntries.filter { it.state != "missing" || it.why != null }
    }
    val missingEntries = remember(filteredEntries) {
        filteredEntries.filter { it.state == "missing" && it.why == null }
    }
    val playableTracks = remember(playableEntries) {
        playableEntries.mapNotNull { it.track }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            flingBehavior = rememberIosFlingBehavior(),
            contentPadding = PaddingValues(
                start = DesignTokens.Layout.gutterDp,
                end = DesignTokens.Layout.gutterDp,
                top = DesignTokens.Layout.trackCoverRadiusDp,
                bottom = bottomClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            item(key = "ne_nav") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LibraryBackLink(label = if (online != null) onlineBackLabel else LocalLibraryBackLabel.current, onClick = onBack)
                    OutputPillBadge(activeOutput = activeOutput, onClick = onOpenOutputSheet)
                }
            }

            readError?.let { message -> item(key = "ne_error") {
                ListMessage(message, failed = true) { PwaButton("重试", small = true, onClick = { syncNonce++ }) }
            } }
            if (remoteEntries == null && playlist.entries.isEmpty() && (reading || readError != null)) {
                if (reading) item { LoadingState("正在加载…") }
                return@LazyColumn
            }
            item(key = "ne_head") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
                ) {
                    val headCover = DesignTokens.Layout.playerCoverDp + DesignTokens.Layout.dockHeightDp
                    if (online == null) EditableListCover(playlist.id, playlist.artwork, shownCover, headCover)
                    else CoverArtwork(
                        artwork = playlist.artwork,
                        size = headCover,
                        // 在线歌手是圆头像（网页 .list-art.is-artist）
                        cornerRadius = if (online?.kind == "artist") headCover / 2 else DesignTokens.Layout.dockBottomMarginDp,
                        coverUrl = shownCover,
                    )
                    Text(
                        text = when {
                            online?.kind == "album" -> "在线专辑" + shownFrom.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                            online != null -> "在线歌手 · 最热的在前"
                            playlist.liked -> "网易云 · 我喜欢的音乐 · 只读"
                            else -> "网易云 · 只读"
                        },
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.caption,
                    )
                    Text(
                        text = shownName,
                        color = palette.inkBright,
                        fontSize = DesignTokens.TypeSize.displayLarge,
                        lineHeight = DesignTokens.TypeSize.displayLargeLineHeight,
                        fontWeight = FontWeight(520),
                    )
                    SumLineRow(summary = effectiveSummary)
                    SummaryMeterBar(summary = effectiveSummary)
                    Text(
                        text = if (online != null) {
                            "曲目来自${ClientApiService.sourcePlatformLabel(shownSource).ifBlank { "在线平台" }}；曲库有的放曲库的，放不了的换一家在线音源"
                        } else "${agoText(remoteSyncedAtMs).ifEmpty { "还没" }}同步，每天自动刷新",
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.caption,
                    )
                    ListAboutBlock(about)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (online != null && !onlyLibrary) {
                            AcquireAll(effectiveEntries.filter { it.state == "online" && it.why.isNullOrBlank() }.mapNotNull { it.track })
                        }
                        val playCount = if (onlyLibrary) effectiveSummary.library else (effectiveSummary.library + effectiveSummary.online)
                        if (playCount > 0 && playableTracks.isNotEmpty()) {
                            PwaButton(
                                text = if (onlyLibrary) "播放这 $playCount 首" else "播放全部 $playCount 首",
                                kind = PwaBtnKind.Default,
                                icon = TfIcon.Play,
                                onClick = {
                                    app?.playbackController?.playQueue(playableTracks, 0, playlistId = playlist.id, ordered = orderedOnce)
                                        ?: onPlayTracks(playableTracks, 0)
                                },
                            )
                        }
                        if (shuffling && playCount > 0 && playableTracks.isNotEmpty()) PwaButton(
                            text = if (online?.kind == "artist") "按热度" else "按顺序",
                            kind = PwaBtnKind.Quiet,
                            small = true,
                            onClick = { app?.playbackController?.playInOrder(playableTracks, playlist.id) },
                        )
                        if (effectiveSummary.library > 0 && effectiveSummary.library < effectiveSummary.library + effectiveSummary.online) {
                            PwaButton(
                                text = if (onlyLibrary) "看全部" else "只看曲库有的",
                                kind = PwaBtnKind.Quiet,
                                small = true,
                                onClick = { onlyLibrary = !onlyLibrary },
                            )
                        }
                        if (online == null && canSyncNetease) PwaButton(
                            text = if (syncing) "正在刷新…" else "现在刷新",
                            enabled = !syncing,
                            kind = PwaBtnKind.Quiet,
                            small = true,
                            onClick = {
                                syncing = true
                                statusNotice = null
                                scope.launch {
                                    try {
                                        onSyncNow()
                                            .onSuccess {
                                                statusNotice = "刷新好了"
                                                syncNonce += 1
                                            }
                                            .onFailure {
                                                statusNotice = it.message ?: "刷新失败"
                                                syncNonce++
                                            }
                                    } finally {
                                        syncing = false
                                    }
                                }
                            },
                        )
                        if (!LocalListening.current && effectiveSummary.library < effectiveSummary.total) {
                            PwaButton("导出曲库没有的", kind = PwaBtnKind.Quiet, small = true, onClick = {
                                saveCsv("$shownName-缺歌.csv") {
                                    val id = URLEncoder.encode(playlist.id, "UTF-8").replace("+", "%20")
                                    AdminApiHelper.requestBytes(app, "GET", "/api/lists/$id/missing.csv").getOrThrow()
                                }
                            })
                        }
                        if (effectiveSummary.total > 0) {
                            var exporting by remember { mutableStateOf(false) }
                            PwaButton("导出", kind = PwaBtnKind.Quiet, small = true, onClick = { exporting = true })
                            if (exporting) PlaylistExportDialog(app, playlist.id, shownName) { exporting = false }
                        }
                        if (online == null && canSyncNetease) PwaButton(
                            text = "不再同步",
                            kind = PwaBtnKind.Quiet,
                            small = true,
                            onClick = { confirmDrop = true },
                        )
                    }
                }
            }

            if (online?.kind == "artist") {
                item(key = "ne_online_albums") {
                    OnlineArtistAlbumsRail(app = app, artist = online, onOpen = onOpenOnlineShelf)
                }
                item(key = "ne_hot_songs") {
                    Text(
                        text = "热门歌曲",
                        color = palette.inkBright,
                        fontSize = DesignTokens.TypeSize.sheetTitle,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            if (statusNotice != null) {
                item(key = "ne_notice") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2))
                            .background(palette.ink.copy(alpha = if (palette.isDark) 0.08f else 0.06f))
                            .padding(horizontal = DesignTokens.Layout.gutterDp, vertical = DesignTokens.Layout.playerCoverRadiusDp),
                    ) {
                        Text(text = statusNotice!!, color = palette.inkBright, fontSize = DesignTokens.TypeSize.caption)
                    }
                }
            }

            if (online == null && canManage) item(key = "ne_random_rule") {
                LibraryRandomRuleSection("歌单", rules, changeRule, randomOnly = true)
            }

            syncError?.takeIf { it.isNotBlank() }?.let { error -> item(key = "ne_sync_error") {
                ListMessage("上次刷新没成，先用着之前同步的", error)
            } }
            val deadCount = effectiveEntries.count { it.why != null }
            if (deadCount > 0) {
                item(key = "ne_dead") {
                    SkippedSongs(deadCount)
                }
            }

            if (effectiveSummary.total > 30) {
                item(key = "ne_filter") {
                    CatalogFilterBar(query = query, onQueryChange = { query = it }, placeholder = "在这里面找")
                }
            }

            keyedItemsIndexed(playableEntries, "ne_e", SyncedPlaylistEntry::ref) { idx, entry ->
                SyncedEntryRow(
                    entry = entry,
                    isCurrent = entry.track?.id != null && entry.track.id == currentTrackId,
                    busy = rowPlayback.waiting == entry.ref,
                    failed = rowPlayback.failed(entry.ref),
                    onClick = {
                        val trackIdx = playableTracks.indexOfFirst { it === entry.track }
                        if (trackIdx >= 0) {
                            rowPlayback.play(entry.ref, playableTracks[trackIdx].id) {
                                app?.playbackController?.playQueue(playableTracks, trackIdx, playlistId = playlist.id, ordered = orderedOnce)
                                    ?: onPlayTracks(playableTracks, trackIdx)
                            }
                        } else {
                            onOpenSearch("${entry.title} ${entry.artist}".trim())
                        }
                    },
                )
            }

            if (missingEntries.isNotEmpty()) {
                item(key = "ne_missing_fold") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = DesignTokens.Layout.trackCoverRadiusDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showMissingExpanded = !showMissingExpanded }
                                .padding(vertical = DesignTokens.Layout.trackCoverRadiusDp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "暂时放不了的 ${missingEntries.size} 首",
                                color = palette.ink2,
                                fontSize = DesignTokens.TypeSize.caption,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = if (showMissingExpanded) "收起" else "展开",
                                color = palette.ink3,
                                fontSize = DesignTokens.TypeSize.micro,
                            )
                        }
                        AnimatedVisibility(visible = showMissingExpanded) {
                            Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                                Text(
                                    text = "在线的平台都找不到能放的版本。补进曲库就能放，或者点放大镜去搜一下。",
                                    color = palette.ink3,
                                    fontSize = DesignTokens.TypeSize.caption,
                                )
                            }
                        }
                    }
                }
                if (showMissingExpanded) keyedItemsIndexed(missingEntries, "ne_missing", SyncedPlaylistEntry::ref) { _, entry ->
                    SyncedEntryRow(entry, isCurrent = false, onClick = { onOpenSearch("${entry.title} ${entry.artist}".trim()) })
                }
            }
        }

        if (confirmDrop && canSyncNetease) {
            Dialog(
                onDismissRequest = { confirmDrop = false },
                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            ) {
                GlassBottomSheet(
                    visible = true,
                    title = "不再同步",
                    onDismiss = { confirmDrop = false },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp)) {
                        Text(
                            text = "不再同步“${playlist.name}”？只删掉这里的副本，网易云那边不动。",
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.body,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PwaButton(text = "取消", kind = PwaBtnKind.Quiet, small = true, onClick = { confirmDrop = false })
                            Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                            PwaButton(
                                text = "不再同步",
                                kind = PwaBtnKind.Danger,
                                small = true,
                                onClick = {
                                    confirmDrop = false
                                    scope.launch {
                                        onUnfollow().onSuccess { onBack() }
                                            .onFailure { statusNotice = it.message ?: "取消同步失败" }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SkippedSongs(count: Int) = ListMessage(
    "有 $count 首刚试过放不了，放的时候会自动跳过",
    "多是会员歌，或者平台下架了，别家也找不到。半天后会再试；点那一首可以去搜别的版本，补进曲库也能放。",
)

@Composable
private fun ListMessage(title: String, detail: String? = null, failed: Boolean = false, action: @Composable () -> Unit = {}) {
    val palette = LocalPalette.current
    Column(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2))
            .background(palette.ink.copy(alpha = if (palette.isDark) 0.08f else 0.06f))
            .padding(horizontal = DesignTokens.Layout.gutterDp, vertical = DesignTokens.Layout.playerCoverRadiusDp),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
    ) {
        Text(title, color = if (failed) palette.bad else palette.inkBright, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.Medium)
        if (detail != null) Text(detail, color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
        action()
    }
}

@Composable
private fun SumLineRow(summary: SyncedPlaylistSummary) {
    val palette = LocalPalette.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
    ) {
        Text("共 ${summary.total} 首", color = palette.ink2, fontSize = DesignTokens.TypeSize.body)
        Text("曲库有 ${summary.library}", color = palette.stone, fontSize = DesignTokens.TypeSize.body)
        val onlineExact = (summary.online - summary.byName).coerceAtLeast(0)
        if (onlineExact > 0) {
            Text("平台有 $onlineExact", color = palette.inkBright, fontSize = DesignTokens.TypeSize.body)
        }
        if (summary.byName > 0) {
            Text("按歌名找 ${summary.byName}", color = palette.inkBright, fontSize = DesignTokens.TypeSize.body)
        }
        if (summary.missing > 0) {
            Text("暂时放不了 ${summary.missing}", color = palette.ink3, fontSize = DesignTokens.TypeSize.body)
        }
    }
}

@Composable
private fun SummaryMeterBar(summary: SyncedPlaylistSummary) {
    val palette = LocalPalette.current
    val total = summary.total.coerceAtLeast(1).toFloat()
    val libFrac = (summary.library / total).coerceIn(0f, 1f)
    val onFrac = (summary.online / total).coerceIn(0f, 1f - libFrac)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(DesignTokens.Layout.sheetHandleHeightDp)
            .clip(CircleShape)
            .background(palette.ink.copy(alpha = 0.10f)),
    ) {
        if (libFrac > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .weight(libFrac)
                    .background(palette.stone),
            )
        }
        if (onFrac > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .weight(onFrac)
                    .background(palette.ink.copy(alpha = 0.38f)),
            )
        }
        val rest = (1f - libFrac - onFrac).coerceAtLeast(0f)
        if (rest > 0f) {
            Spacer(Modifier.weight(rest))
        }
    }
}

@Composable
private fun SyncedEntryRow(
    entry: SyncedPlaylistEntry,
    isCurrent: Boolean,
    busy: Boolean = false,
    failed: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val actions = LocalTrackFerryActions.current
    val track = entry.track?.takeIf { entry.state != "missing" }?.copy(durationMs = entry.durationMs) ?: Track(
        id = entry.ref, title = entry.title, artist = entry.artist, artistId = "", album = entry.album, albumId = "",
        durationMs = entry.durationMs, artwork = ArtworkPalette(palette.elevated, palette.bg, palette.stone),
        sourceKey = "missing", sourcePlatform = "暂时放不了",
    )
    FavoriteEntryRow(
        row = ClientApiService.FavoriteRow(track, entry.state, emptyList(), entry.sourceKey.isBlank(),
            entry.why.orEmpty(), entry.state == "library", entry.ref),
        isCurrent = isCurrent, busy = busy, playFailed = failed, onClick = onClick,
        onOpenMenu = { actions?.openEntryMenu(track, onClick, null, null) },
    )
}

/** 曲库目录的三类，顺序就是切换栏的顺序。 */
internal enum class CatalogKind(val title: String, val unit: String) {
    Artists("歌手", "位歌手"),
    Albums("专辑", "张专辑"),
    Tracks("歌曲", "首歌"),
}

/** 曲目数会晚到，按网页给六位首数预留 6.5 个字宽。过窄时整项换行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CatalogHeading(kind: CatalogKind, count: Int?, narrow: Boolean, drawing: Boolean, random: (() -> Unit)?) {
    val palette = LocalPalette.current
    val tracks = kind == CatalogKind.Tracks
    val font = DesignTokens.TypeSize.folderNote
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = DesignTokens.Layout.folderChipPadDp, bottom = DesignTokens.Layout.spaceXlDp),
        horizontalArrangement = Arrangement.spacedBy(if (tracks && narrow) DesignTokens.Layout.spaceMdDp else DesignTokens.Layout.space3xlDp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "全部${kind.title}", color = palette.inkBright,
            fontSize = DesignTokens.TypeSize.catalogHeading, lineHeight = DesignTokens.TypeSize.catalogHeadingLineHeight,
            fontWeight = FontWeight(520),
        )
        if (tracks || count != null) Text(
            text = count?.let { "${grouped(it)} ${kind.unit}" }.orEmpty(), color = palette.ink2, fontSize = font,
            maxLines = if (tracks) 1 else Int.MAX_VALUE,
            modifier = if (tracks) Modifier
                .widthIn(min = with(LocalDensity.current) { font.toDp() * 6.5f })
                .width(IntrinsicSize.Max)
            else Modifier,
        )
        if (random != null) PwaButton(
            text = if (drawing) "取歌中" else "随机播放", icon = TfIcon.Play, enabled = !drawing,
            small = narrow, minHeight = DesignTokens.Layout.chipHeightDp, onClick = random,
        )
    }
}

private const val CATALOG_PAGE = 50
private const val GRID_PAGE = 24

internal data class CatalogGrid(
    val page: Int, val pages: Int, val total: Int,
    val artists: List<Artist> = emptyList(), val albums: List<Album> = emptyList(),
)

internal fun catalogGrid(root: JSONObject, artists: Boolean, base: String): CatalogGrid {
    val items = root.getJSONArray("items")
    val total = root.getInt("total")
    val page = root.getInt("page")
    val pages = root.getInt("pages")
    check(page in 1..pages && (total == 0 || items.length() > 0)) { "目录读取不完整" }
    return if (artists) CatalogGrid(page, pages, total,
        artists = ClientApiService.parseShelfArtists(JSONObject().put("artists", items), base))
    else CatalogGrid(page, pages, total, albums = List(items.length()) { i ->
        val row = items.getJSONObject(i)
        ClientApiService.parseMirrorAlbum(row.put("title", row.getString("name"))
            .put("cover_url", row.optString("cover")).put("track_count", row.optInt("tracks")), base)
    })
}

/**
 * 1:1 移植 `web/src/pages/Library.tsx:569-670` + `library-catalog.css` 的 `Catalog`（全部专辑 / 全部歌手统一目录页）：
 * - 顶行：纯文字 `< 曲库` + 输出设备胶囊；
 * - `.catalog-head`：`全部专辑` / `全部歌手` / `全部歌曲` + 总数；歌曲多一个「随机播放」；
 * - `.catalog-bar`（底部细线）：左 `.catalog-switch` 下划线 Tab（`歌手` | `专辑` | `歌曲` 互相直切）+ 右 `.catalog-sort` 排序文字按钮（点击弹出底部排序 `Sheet`）；
 * - 网格：专辑 2～3 列（封面 6dp 圆角 + 标题最多 2 行 + 歌手），歌手 3～4 列（圆形头像 + 居中歌手名 + `N 首`）；歌曲是分页列表。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LibraryCatalogScreen(
    kind: CatalogKind,
    albums: List<Album>,
    artists: List<Artist>,
    activeOutput: OutputTarget,
    onOpenOutputSheet: () -> Unit,
    onSwitchKind: (CatalogKind) -> Unit,
    onBack: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (Artist) -> Unit,
    repository: NetworkRepository? = null,
    catalogRevision: Long = 0,
    total: Int? = null,
    library: LibrarySnapshot,
    currentTrackId: String?,
    onPlayQueue: (List<Track>, Int) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onOpenTrackMenu: (Track) -> Unit,
) {
    val palette = LocalPalette.current
    val isArtists = kind == CatalogKind.Artists
    val isTracks = kind == CatalogKind.Tracks
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? TrackFerryApp }
    val live = AdminApiHelper.rememberIsLive(app)
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    // 一页 50 首，同网页的「全部歌曲」目录
    val songs = rememberAllSongs(CATALOG_PAGE)
    val selection = rememberSongsSelection(songs)
    var drawing by remember { mutableStateOf(false) }
    if (isTracks) {
        val online = songsOnline(app, live)
        LaunchedEffect(songs, songs.request, catalogRevision, library.trackCount, online) { songs.load(app, repository, library, online) }
    }
    var albumSort by rememberSaveable { mutableStateOf(CatalogSort.Added) }
    var artistSort by rememberSaveable { mutableStateOf(CatalogSort.Tracks) }
    var sortSheetOpen by remember { mutableStateOf(false) }

    val activeSort = when (kind) {
        CatalogKind.Artists -> artistSort
        CatalogKind.Albums -> albumSort
        CatalogKind.Tracks -> if (songs.sort == "name") CatalogSort.Name else CatalogSort.Added
    }
    val order = when (activeSort) {
        CatalogSort.Added -> "default"
        CatalogSort.Tracks -> "count"
        CatalogSort.Name -> "name"
    }
    var requested by rememberSaveable(kind, activeSort) { mutableStateOf(1) }
    var retry by remember { mutableStateOf(0) }
    val session = LocalListSession.current
    val online = songsOnline(app, live) && session != null
    val cursors = remember(repository, kind, activeSort, catalogRevision) { hashMapOf<Int, JSONObject>() }
    var grid by remember(kind, activeSort, requested, retry, catalogRevision, online, session) { mutableStateOf<CatalogGrid?>(null) }
    var error by remember(kind, activeSort, requested, retry, catalogRevision, online, session) { mutableStateOf<String?>(null) }
    if (!isTracks) LaunchedEffect(kind, activeSort, requested, retry, catalogRevision, online, session, repository) {
        val target = requested
        val next = HashMap(cursors)
        playbackResult {
            withContext(Dispatchers.IO) {
                if (online) {
                    val path = if (isArtists) "artists" else "albums"
                    val sort = activeSort.name.lowercase()
                    val root = checkNotNull(session).request("GET", "/api/library/$path?page=$target&sort=$sort")
                    return@withContext catalogGrid(root, isArtists, app?.activeBaseUrl().orEmpty())
                }
                val count = if (isArtists) library.artistCount ?: artists.size else library.albumCount ?: albums.size
                val pages = maxOf(1, (count + GRID_PAGE - 1) / GRID_PAGE)
                val page = target.coerceIn(1, pages)
                val start = (page - 1) * GRID_PAGE
                if (count == 0) return@withContext CatalogGrid(1, 1, 0)
                if (isArtists) {
                    val rows = if (repository != null) walkMirror(GRID_PAGE, { after, size ->
                        repository.artistPage(after, size, order)
                    }, next, page, count) else (if (activeSort == CatalogSort.Name) artists.sortedBy { it.name }
                        else artists.sortedByDescending { it.trackCount }).drop(start).take(GRID_PAGE)
                    CatalogGrid(page, pages, count, artists = checkNotNull(rows) { "没取到歌手列表" })
                } else {
                    val rows = if (repository != null) walkMirror(GRID_PAGE, { after, size ->
                        repository.albumPage(after, size, order)
                    }, next, page, count) else when (activeSort) {
                        CatalogSort.Added -> albums.sortedByDescending { if (it.addedMs > 0L) it.addedMs else it.year.toLong() }
                        CatalogSort.Tracks -> albums.sortedByDescending { maxOf(it.songCount, it.trackIds.size) }
                        CatalogSort.Name -> albums.sortedBy { it.title }
                    }.drop(start).take(GRID_PAGE)
                    CatalogGrid(page, pages, count, albums = checkNotNull(rows) { "没取到专辑列表" })
                }
            }
        }.onSuccess {
            cursors.clear()
            cursors.putAll(next)
            grid = it
        }.onFailure {
            error = if ((it as? com.trackferry.nativeapp.network.AdminApiException)?.statusCode == 404) "当前服务端还不支持完整目录。更新服务端后可重试。"
                else it.message ?: "没取到${kind.title}列表"
        }
    }
    val sortLabel: (CatalogSort) -> String = { s ->
        when (s) {
            CatalogSort.Added -> "最近收录"
            CatalogSort.Tracks -> "歌曲数最多"
            CatalogSort.Name -> "名称顺序"
        }
    }
    val sortedAlbums = grid?.albums.orEmpty()
    val sortedArtists = grid?.artists.orEmpty()
    val title = kind.title
    val bottomClearance = DesignTokens.Layout.dockHeightDp + DesignTokens.Layout.nowBarHeightDp + DesignTokens.Layout.sheetHandleWidthDp + navBarBottom()
    // 420 以下专辑两列、歌手三列，同网页
    val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp <= 420
    val artistCols = adaptiveGridColumns(phone = if (narrow) 3 else 4, tablet = 6, largeTablet = 7)
    val albumCols = adaptiveGridColumns(phone = if (narrow) 2 else 3, tablet = 5, largeTablet = 5)

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = if (if (isTracks) songs.loaded else grid != null) listState else rememberLazyListState(),
            flingBehavior = rememberIosFlingBehavior(),
            contentPadding = PaddingValues(
                start = DesignTokens.Layout.gutterDp,
                end = DesignTokens.Layout.gutterDp,
                top = DesignTokens.Layout.spaceXlDp,
                bottom = bottomClearance,
            ),
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            item(key = "cat_top") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LibraryBackLink(label = LocalLibraryBackLabel.current, onClick = onBack)
                    OutputPillBadge(activeOutput = activeOutput, onClick = onOpenOutputSheet)
                }
            }
            item(key = "cat_head") {
                val count = when (kind) {
                    CatalogKind.Artists, CatalogKind.Albums -> grid?.total
                    CatalogKind.Tracks -> if (songs.loaded) songs.total else total ?: library.trackCount ?: library.tracks.size
                }
                CatalogHeading(kind, count, narrow, drawing, random = if (isTracks && songs.items.isNotEmpty()) ({
                    scope.launch {
                        drawing = true
                        try { playLibraryRandom(context, app, live, library, onPlayQueue) } finally { drawing = false }
                    }
                }) else null)
            }
            item(key = "cat_bar") {
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = DesignTokens.Layout.space3xlDp)) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        itemVerticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.folderTreeToggleDp)) {
                            CatalogKind.entries.forEach { tab ->
                                val selected = tab == kind
                                Box(
                                    modifier = Modifier
                                        .size(DesignTokens.Layout.trackCoverSizeDp)
                                        .clickable { if (!selected) onSwitchKind(tab) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = tab.title,
                                        color = if (selected) palette.stone else palette.ink2,
                                        fontSize = DesignTokens.TypeSize.body,
                                        fontWeight = if (selected) FontWeight(520) else FontWeight.Normal,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .height(DesignTokens.Layout.dockCapsulePaddingDp / 2)
                                            .background(if (selected) palette.stone else Color.Transparent),
                                    )
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isTracks) BatchSelectButton(selection, songs.items, songs.pages > 1)
                            Row(
                                modifier = Modifier
                                    .heightIn(min = DesignTokens.Layout.chipHeightDp)
                                    .clip(RoundedCornerShape(DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2))
                                    .clickable { sortSheetOpen = true }
                                    .padding(horizontal = DesignTokens.Layout.trackCoverRadiusDp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.folderTagRadiusDp),
                            ) {
                                SortGlyph(palette.ink2)
                                Text(
                                    text = sortLabel(activeSort),
                                    color = palette.ink2,
                                    fontSize = DesignTokens.TypeSize.folderNote,
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(DesignTokens.Glass.borderWidth)
                            .background(palette.line),
                    )
                }
            }

            if (isTracks) {
                songs.error?.let { item(key = "cat_songs_error") { ListMessage(it, failed = true) { PwaButton("重试", small = true, onClick = songs::retry) } } }
                if (songs.items.isEmpty() && songs.error == null) item(key = "cat_songs_empty") {
                    if (songs.loading) LoadingState("正在加载歌曲…") else Text("曲库里还没有歌曲。", color = palette.ink3, fontSize = DesignTokens.TypeSize.body)
                }
                allSongsRows(songs, selection, DesignTokens.Layout.hairlineDp * 0, currentTrackId, onPlayQueue, onToggleFavorite, onOpenTrackMenu) { page ->
                    scope.launch { listState.scrollToItem(0) }
                    selection.exit()
                    songs.go(page)
                }
            } else if (grid == null) {
                item(key = "cat_state") {
                    val message = error
                    if (message == null) LoadingState("正在加载$title…") else Column {
                        Text(message, color = palette.bad, fontSize = DesignTokens.TypeSize.body)
                        PwaButton(text = "重试", onClick = { retry++ })
                    }
                }
            } else if (isArtists) {
                if (sortedArtists.isEmpty()) {
                    item(key = "cat_art_empty") {
                        Text("曲库里还没有歌手。", color = palette.ink3, fontSize = DesignTokens.TypeSize.body)
                    }
                } else {
                    val rows = sortedArtists.chunked(artistCols)
                    keyedItems(
                        items = rows,
                        key = { row -> "cat_art_" + row.joinToString("|") { it.id } },
                        contentType = { "cat_artist_row" },
                    ) { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = DesignTokens.Layout.folderTreeToggleDp),
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXlDp),
                        ) {
                            row.forEach { artist ->
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                                        .clickable { onOpenArtist(artist) },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    CoverArtwork(
                                        artwork = artist.artwork,
                                        size = DesignTokens.Layout.dockHeightDp + DesignTokens.Layout.gutterDp,
                                        cornerRadius = DesignTokens.Layout.albumTileDp,
                                        coverUrl = artist.coverUrl,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f),
                                    )
                                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                                    Text(
                                        text = artist.name,
                                        color = palette.inkBright,
                                        fontSize = DesignTokens.TypeSize.body,
                                        lineHeight = DesignTokens.TypeSize.bodyMediumLineHeight,
                                        fontWeight = FontWeight.Medium,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${grouped(artist.trackCount)} 首",
                                        color = palette.ink2,
                                        fontSize = DesignTokens.TypeSize.caption,
                                        modifier = Modifier.padding(top = DesignTokens.Layout.folderBarDp),
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                    )
                                }
                            }
                            repeat(artistCols - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            } else {
                if (sortedAlbums.isEmpty()) {
                    item(key = "cat_alb_empty") {
                        Text("曲库里还没有专辑。", color = palette.ink3, fontSize = DesignTokens.TypeSize.body)
                    }
                } else {
                    val rows = sortedAlbums.chunked(albumCols)
                    keyedItems(
                        items = rows,
                        key = { row -> "cat_alb_" + row.joinToString("|") { it.id } },
                        contentType = { "cat_album_row" },
                    ) { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = DesignTokens.Layout.folderTreeToggleDp),
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXlDp),
                        ) {
                            row.forEach { album ->
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                                        .clickable { onOpenAlbum(album.id) },
                                ) {
                                    CoverArtwork(
                                        artwork = album.artwork,
                                        size = DesignTokens.Layout.playerCoverDp,
                                        cornerRadius = DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2,
                                        coverUrl = album.coverUrl,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f),
                                    )
                                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                                    Text(
                                        text = album.title,
                                        color = palette.inkBright,
                                        fontSize = DesignTokens.TypeSize.body,
                                        lineHeight = DesignTokens.TypeSize.bodyMediumLineHeight,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = album.artist,
                                        color = palette.ink2,
                                        fontSize = DesignTokens.TypeSize.caption,
                                        modifier = Modifier.padding(top = DesignTokens.Layout.folderBarDp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            repeat(albumCols - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            grid?.takeIf { it.pages > 1 }?.let { data ->
                item(key = "catalog_pager") {
                    AllSongsPager(data.page, data.pages) {
                        listState.requestScrollToItem(0)
                        requested = it
                    }
                }
            }
        }

        if (sortSheetOpen) {
            val options = when (kind) {
                CatalogKind.Artists -> listOf(CatalogSort.Tracks, CatalogSort.Name)
                CatalogKind.Albums -> listOf(CatalogSort.Added, CatalogSort.Tracks, CatalogSort.Name)
                CatalogKind.Tracks -> listOf(CatalogSort.Added, CatalogSort.Name)
            }
            Dialog(
                onDismissRequest = { sortSheetOpen = false },
                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            ) {
                GlassBottomSheet(
                    visible = true,
                    title = "${title}排序",
                    onDismiss = { sortSheetOpen = false },
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        options.forEachIndexed { idx, opt ->
                            val enabled = !(isTracks && opt == CatalogSort.Name && !songs.nameSortAvailable)
                            val selected = opt == activeSort && enabled
                            if (idx > 0) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(DesignTokens.Glass.borderWidth * 0.6f)
                                        .background(palette.line),
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = DesignTokens.Layout.trackCoverSizeDp)
                                    .clickable(enabled = enabled) {
                                        if (!selected) listState.requestScrollToItem(0)
                                        when (kind) {
                                            CatalogKind.Artists -> artistSort = opt
                                            CatalogKind.Albums -> albumSort = opt
                                            CatalogKind.Tracks -> songs.sortBy(if (opt == CatalogSort.Name) "name" else "added")
                                        }
                                        sortSheetOpen = false
                                    }
                                    .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = sortLabel(opt),
                                    color = when {
                                        selected -> palette.stone
                                        enabled -> palette.inkBright
                                        else -> palette.ink3.copy(alpha = 0.5f)
                                    },
                                    fontSize = DesignTokens.TypeSize.body,
                                    fontWeight = if (selected) FontWeight(520) else FontWeight.Normal,
                                )
                                when {
                                    !enabled -> Text(
                                        text = "断网不可用",
                                        color = palette.ink3,
                                        fontSize = DesignTokens.TypeSize.caption,
                                    )
                                    selected -> TfVectorIcon(icon = TfIcon.Check, tint = palette.stone, size = DesignTokens.Layout.gutterDp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 排序按钮上的图标，路径同网页 `.catalog-sort`。 */
@Composable
private fun SortGlyph(tint: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(DesignTokens.Layout.gutterDp)) {
        val s = size.minDimension / 20f
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
            tint, androidx.compose.ui.geometry.Offset(x1 * s, y1 * s), androidx.compose.ui.geometry.Offset(x2 * s, y2 * s),
            strokeWidth = 1.5f * s, cap = androidx.compose.ui.graphics.StrokeCap.Round,
        )
        line(3f, 5f, 12f, 5f); line(3f, 9f, 9f, 9f); line(3f, 13f, 7f, 13f)
        line(15f, 5f, 15f, 15f); line(12f, 12f, 15f, 15f); line(18f, 12f, 15f, 15f)
    }
}

internal fun playlistResumeIndex(sorted: List<Track>, resumeIdx: Int, resumeTrackId: String): Int =
    if (resumeTrackId.isBlank() || sorted.getOrNull(resumeIdx)?.id == resumeTrackId) resumeIdx
    else sorted.indexOfFirst { it.id == resumeTrackId }.takeIf { it >= 0 } ?: resumeIdx

private class PlaylistView(
    val sorted: List<Track>, val shown: List<Track>, val playable: List<Track>,
    val positions: Map<Track, Int>, val resume: Int,
)

private fun Track.asEntryRow() = ClientApiService.FavoriteRow(
    this, when (sourceKey) { "library", "missing" -> sourceKey; else -> "online" },
    emptyList(), sourceKey == "online", dead, sourceKey == "library",
)

internal fun canManagePlaylist(allowed: Boolean, localPlayer: Boolean, readOnly: Boolean): Boolean =
    allowed && (!localPlayer || !readOnly)

/**
 * 1:1 移植 `web/src/pages/Library.tsx:344-420` 的 `PlaylistPage`（歌单详情页）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaylistDetailScreen(
    playlist: Playlist,
    tracks: List<Track>?,
    currentTrackId: String?,
    activeOutput: OutputTarget,
    onOpenOutputSheet: () -> Unit,
    onBack: () -> Unit,
    onPlayFromIndex: (List<Track>, Int) -> Unit,
    onOpenTrackMenu: (Track) -> Unit,
    onRenamePlaylist: suspend (String) -> Unit = {},
    onDeletePlaylist: suspend () -> Unit = {},
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? TrackFerryApp }
    val bottomClearance = DesignTokens.Layout.dockHeightDp + DesignTokens.Layout.nowBarHeightDp + DesignTokens.Layout.sheetHandleWidthDp + navBarBottom()
    var query by rememberSaveable(playlist.id) { mutableStateOf("") }
    var displayName by remember(playlist.id, playlist.name) { mutableStateOf(playlist.name) }
    val session = LocalListSession.current
    val listen = LocalListening.current
    var detailPermission by remember(session, playlist.id) { mutableStateOf<Boolean?>(null) }
    val canManage = canManagePlaylist(detailPermission ?: playlist.canManage, listen, playlist.readOnly)
    var entryRows by remember(session, playlist.id) {
        mutableStateOf(java.util.IdentityHashMap<Track, ClientApiService.FavoriteRow>(), androidx.compose.runtime.referentialEqualityPolicy())
    }
    var entriesRevision by remember(session, playlist.id) { mutableStateOf(0) }
    var failedCount by remember(session, playlist.id) { mutableStateOf(0) }
    val hearts = remember(session, playlist.id) { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(session, playlist.id) {
        app?.networkRepository?.favoriteChanges?.collect { (id, enabled) -> hearts[id] = enabled }
    }
    val me = app?.currentMe?.collectAsState()?.value
    var managerIds by remember(session, playlist.id) { mutableStateOf<Set<Long>?>(null) }
    var managerLabel by remember(session, playlist.id, playlist.managersLabel) { mutableStateOf(playlist.managersLabel) }
    val allowManagers = me?.isAdmin == true && !me.isLocalPlayer && managerIds != null
    val rules = remember(playlist.id, session) { LibraryRules() }
    val orderedOnce = rules.value.ordered
    val sortByTitle = rules.value.byTitle
    var remoteTracks by remember(session, playlist.id) { mutableStateOf<List<Track>?>(null, androidx.compose.runtime.referentialEqualityPolicy()) }
    var resumeIdx by remember(playlist.id) { mutableStateOf(playlist.lastPlayedIndex) }
    var resumePosMs by remember(playlist.id) { mutableStateOf(playlist.lastPlayedPositionMs) }
    var resumeTrackId by remember(playlist.id) { mutableStateOf("") }
    // remoteTracks 到手时服务端是否已按标题排好：排好的直接用，进度里的序号才对得上
    var remoteByTitle by remember(playlist.id) { mutableStateOf(false) }
    var about by remember(playlist.id) { mutableStateOf<ListAbout?>(null) }

    val listGuid = playlist.guid.ifBlank { playlist.id }
    val actions = LocalTrackFerryActions.current
    val isLive = AdminApiHelper.rememberIsLive(app)
    val tabActive = LocalTabActive.current
    var editingMode by remember(listGuid, tabActive, session) { mutableStateOf<PlaylistEdit?>(null) }
    val pageScope = androidx.compose.runtime.key(listGuid, tabActive, session) { rememberCoroutineScope() }
    var removing by remember(listGuid, session) { mutableStateOf(false) }
    val reads = remember(listGuid, session) { LatestWriteGate() }

    suspend fun refreshPlaylist() {
        val readRevision = rules.revision
        if (!isLive || app == null || session == null) return
        val turn = reads.begin()
        val encId = URLEncoder.encode(listGuid, "UTF-8").replace("+", "%20")
        playbackResult { session.request("GET", "/api/library/playlists/$encId") }.onSuccess { root ->
            if (!reads.isCurrent(turn)) return@onSuccess
            about = ListAbout.from(root)
            val listName = root.optJSONObject("list")?.optString("name").orEmpty().ifBlank { root.optString("name") }
            listName.takeIf { it.isNotBlank() }?.let { displayName = it }
            detailPermission = root.opt("can_manage") as? Boolean
            managerIds = playlistManagerIds(root)
            if (managerIds != null) managerLabel = ClientApiService.managersLabelOf(root)
            rules.read(root, readRevision)
            val r = root.optJSONObject("resume")
            if (r != null) {
                resumeIdx = r.optInt("index", 0)
                resumePosMs = r.optLong("position_ms", 0L)
                resumeTrackId = r.optLong("track_id", 0L).takeIf { it > 0L }?.toString().orEmpty()
            } else {
                resumeIdx = 0
                resumeTrackId = ""
                resumePosMs = 0L
            }
            val baseUrl = app.activeBaseUrl()
            val qualityKey = app.playbackStore.state.value.qualityTier.key
            val (parsedTracks, rows, dead) = withContext(Dispatchers.Default) {
                val entries = ClientApiService.parsePlaylistEntries(root, baseUrl = baseUrl, qualityKey = qualityKey)
                val raw = root.optJSONArray("entries")
                val byTrack = java.util.IdentityHashMap<Track, ClientApiService.FavoriteRow>()
                val parsed = entries.mapIndexed { index, (track, ref) ->
                    val entry = raw?.optJSONObject(index)
                    byTrack[track] = if (entry == null) track.asEntryRow().copy(ref = ref)
                        else ClientApiService.entryRow(entry, track, ref)
                    track
                }
                Triple(parsed, byTrack, byTrack.values.count { it.why.isNotBlank() })
            }
            if (!reads.isCurrent(turn) || !session.current()) return@onSuccess
            if (parsedTracks.isNotEmpty() || root.optInt("total", -1) == 0 || root.has("entries")) {
                remoteTracks = parsedTracks
                entryRows = rows
                entriesRevision++
                remoteByTitle = root.optJSONObject("listening")?.optBoolean("by_title") == true
                failedCount = dead
                withContext(Dispatchers.IO) {
                    if (!session.current()) return@withContext
                    rows.forEach { (track, row) ->
                        app.networkRepository.rememberPlaylistEntryRef(listGuid, track.id, row.ref)
                    }
                    app.networkRepository.cachePlaylistTracks(listGuid, parsedTracks, root.optInt("total", parsedTracks.size))
                }
            }
        }
    }

    // 标签页一直保活：切回来时重新读一次，别处听过的进度才是新的
    LaunchedEffect(listGuid, isLive, playlist.trackIds, tabActive, session) {
        if (tabActive) refreshPlaylist()
    }

    fun remove(track: Track, ref: String) {
        if (removing || !canManage || app == null || session == null || !session.current()) return
        removing = true
        val name = displayName
        app.writeScope.launch {
            try {
                val changed = removeSong(app, session, listGuid, name, track, ref) ?: return@launch
                reads.begin()
                pageScope.launch {
                    if (changed) remoteTracks = remoteTracks?.filterNot { it === track }
                    refreshPlaylist()
                }
            } finally { removing = false }
        }
    }

    val effectiveTracks = (remoteTracks ?: tracks).orEmpty()
    // 过滤、排序和播放定位共用这一份结果，按行实例区分同一首歌的多次出现。
    val rows = entryRows
    val view = androidx.compose.runtime.produceState<PlaylistView?>(
        null, entriesRevision, effectiveTracks, sortByTitle, remoteByTitle, query, resumeIdx, resumeTrackId,
    ) {
        value = withContext(Dispatchers.Default) {
            val sorted = if (!sortByTitle || remoteTracks != null && remoteByTitle) effectiveTracks
                else TitleOrder.sorted(effectiveTracks) { it.title }
            val k = query.trim().lowercase()
            val shown = if (k.isEmpty()) sorted else sorted.filter {
                it.title.lowercase().contains(k) || it.artist.lowercase().contains(k) ||
                    it.album.lowercase().contains(k) || PinyinSearch.matches(it.title, k)
            }
            val resume = playlistResumeIndex(sorted, resumeIdx, resumeTrackId)
            val positions = java.util.IdentityHashMap<Track, Int>()
            val playable = sorted.filter {
                val row = rows[it]
                (it.sourceKey != "missing" && row?.state != "missing" && row?.why.isNullOrBlank()).also { valid ->
                    if (valid) positions[it] = positions.size
                }
            }
            PlaylistView(sorted, shown, playable, positions, resume)
        }
    }.value
    val loadingTracks = remoteTracks == null && tracks == null || view == null
    val sortedTracks = view?.sorted.orEmpty()
    val filteredTracks = view?.shown.orEmpty()
    val resumeAt = view?.resume ?: 0
    val playableSorted = view?.playable.orEmpty()
    val hasResume = (resumeAt > 0 || resumePosMs > 0L) && resumeAt in sortedTracks.indices
    val resumeTrack = if (hasResume) sortedTracks[resumeAt] else null

    val changeRule = rememberRuleChange(listGuid, rules) { refreshPlaylist() }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            flingBehavior = rememberIosFlingBehavior(),
            contentPadding = PaddingValues(
                start = DesignTokens.Layout.gutterDp,
                end = DesignTokens.Layout.gutterDp,
                top = DesignTokens.Layout.trackCoverRadiusDp,
                bottom = bottomClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            item(key = "pl_nav") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LibraryBackLink(label = LocalLibraryBackLabel.current, onClick = onBack)
                    OutputPillBadge(activeOutput = activeOutput, onClick = onOpenOutputSheet)
                }
            }

            item(key = "pl_head") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
                ) {
                    val headCover = DesignTokens.Layout.playerCoverDp + DesignTokens.Layout.dockHeightDp
                    val ownCover = playlist.coverUrl ?: effectiveTracks.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl
                    // 能管理的才摆“自定义封面”，其他人只看，同网页
                    if (canManage) EditableListCover(listGuid, playlist.artwork, ownCover, headCover)
                    else {
                        RefreshListCovers(app)
                        CoverArtwork(
                            artwork = playlist.artwork,
                            size = headCover,
                            cornerRadius = DesignTokens.Layout.dockBottomMarginDp,
                            coverUrl = rememberListCover(app, listGuid) ?: ownCover,
                        )
                    }
                    Text(
                        text = if (playlist.isLocal) "TrackFerry 本地歌单" else playlist.fromLabel.ifBlank { "曲库歌单" },
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.caption,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = displayName,
                            color = palette.inkBright,
                            fontSize = DesignTokens.TypeSize.displayLarge,
                            lineHeight = DesignTokens.TypeSize.displayLargeLineHeight,
                            fontWeight = FontWeight(520),
                        )
                        if (!loadingTracks) {
                            Text(
                                text = "${effectiveTracks.size} 首",
                                color = palette.ink2,
                                fontSize = DesignTokens.TypeSize.body,
                            )
                        }
                        if (playableSorted.isNotEmpty()) {
                            PwaButton(
                                text = if (hasResume) "继续播放" else "播放歌单",
                                kind = PwaBtnKind.Default,
                                icon = TfIcon.Play,
                                onClick = {
                                    if (hasResume) {
                                        val startIdx = view?.positions?.get(resumeTrack) ?: 0
                                        app?.playbackController?.playQueue(playableSorted, startIdx, startFromMs = resumePosMs, playlistId = listGuid, ordered = orderedOnce)
                                            ?: onPlayFromIndex(playableSorted, startIdx)
                                    } else {
                                        app?.playbackController?.playQueue(playableSorted, 0, playlistId = listGuid, ordered = orderedOnce)
                                            ?: onPlayFromIndex(playableSorted, 0)
                                    }
                                },
                            )
                        }
                    }
                    if (resumeTrack != null) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "上次听到第 ${resumeAt + 1} 首 · ${resumeTrack.title} · ${formatDuration(resumePosMs)}",
                                color = palette.ink3,
                                fontSize = DesignTokens.TypeSize.caption,
                            )
                            PwaButton(
                                text = "从头播放",
                                kind = PwaBtnKind.Quiet,
                                small = true,
                                onClick = {
                                    if (playableSorted.isNotEmpty()) {
                                        app?.playbackController?.playQueue(playableSorted, 0, playlistId = listGuid, ordered = orderedOnce)
                                            ?: onPlayFromIndex(playableSorted, 0)
                                    }
                                },
                            )
                        }
                    }
                    if (about != null) {
                        ListAboutBlock(about)
                    } else if (managerLabel.isNotBlank()) {
                        Text(
                            text = "由 $managerLabel 管理",
                            color = palette.ink3,
                            fontSize = DesignTokens.TypeSize.caption,
                        )
                    }
                    var exportOpen by remember { mutableStateOf(false) }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        PwaButton(
                            text = "导出",
                            kind = PwaBtnKind.Quiet,
                            small = true,
                            onClick = { exportOpen = true },
                        )
                        if ((playlist.isLocal || playlist.deletable) && canManage) {
                            if (playlist.isLocal) {
                                PwaButton(
                                    text = "重命名",
                                    kind = PwaBtnKind.Quiet,
                                    small = true,
                                    onClick = { editingMode = PlaylistEdit.Rename },
                                )
                            }
                            PwaButton(
                                text = "删除歌单",
                                kind = PwaBtnKind.Quiet,
                                small = true,
                                onClick = { editingMode = PlaylistEdit.Delete },
                            )
                        }
                        if (allowManagers) {
                            PwaButton("管理者", kind = PwaBtnKind.Quiet, small = true,
                                onClick = { editingMode = PlaylistEdit.Managers })
                        }
                    }
                    if (exportOpen) {
                        PlaylistExportDialog(
                            app = app,
                            guid = playlist.id,
                            name = displayName,
                            onDismiss = { exportOpen = false },
                        )
                    }
                }
            }

            if (canManage) {
                item(key = "pl_random_rule") {
                    LibraryRandomRuleSection("歌单", rules, changeRule)
                }
            }

            if (failedCount > 0) item(key = "pl_dead") { SkippedSongs(failedCount) }
            if (effectiveTracks.size > 30) {
                item(key = "pl_filter") {
                    CatalogFilterBar(
                        query = query,
                        onQueryChange = { query = it },
                        placeholder = "在这个歌单里找",
                    )
                }
            }

            if (loadingTracks) {
                item(key = "pl_loading") {
                    LoadingState(title = "正在读取歌单…")
                }
            } else if (effectiveTracks.isEmpty()) {
                item(key = "pl_empty") {
                    Text(
                        text = "这个歌单还是空的。",
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.body,
                        modifier = Modifier.padding(vertical = DesignTokens.Layout.controlSecondaryIconDp),
                    )
                }
            } else if (filteredTracks.isEmpty()) {
                item(key = "pl_no_match") {
                    Text(
                        text = "这个歌单里没有找到。",
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.body,
                        modifier = Modifier.padding(vertical = DesignTokens.Layout.controlSecondaryIconDp),
                    )
                }
            } else {
                keyedItemsIndexed(filteredTracks, "pl", Track::id) { _, track ->
                    val row = entryRows[track] ?: track.asEntryRow()
                    val shownTrack = hearts[track.id]?.let { track.copy(isFavorite = it) } ?: track
                    val start: () -> Unit = {
                        val at = view?.positions?.get(track)
                        if (at == null) actions?.searchFor("${track.title} ${track.artist}".trim())
                        else app?.playbackController?.playQueue(playableSorted, at, playlistId = listGuid, ordered = orderedOnce)
                            ?: onPlayFromIndex(playableSorted, at)
                    }
                    FavoriteEntryRow(
                        row = row.copy(track = shownTrack),
                        isCurrent = track.id == currentTrackId,
                        onClick = start,
                        onOpenMenu = {
                            val removable = canManage && !removing && (row.ref.isNotBlank() || app?.serverConfig?.value?.isSandboxMode == true)
                            if (actions == null) onOpenTrackMenu(track)
                            else actions.openEntryMenu(shownTrack, start, displayName,
                                if (removable) ({ remove(track, row.ref) }) else null)
                        },
                    )
                }
            }
        }

        editingMode?.takeIf { if (it == PlaylistEdit.Managers) allowManagers else canManage }?.let { mode ->
            androidx.compose.runtime.key(session, listGuid, mode) {
                PlaylistEditDialog(mode, playlist.copy(name = displayName), managerIds.orEmpty(), onClose = { editingMode = null }) { name, picked ->
                    when (mode) {
                        PlaylistEdit.Delete -> {
                            onDeletePlaylist()
                            reads.begin()
                        }
                        PlaylistEdit.Rename -> {
                            onRenamePlaylist(name)
                            reads.begin()
                            if (session?.current() != false) displayName = app?.networkRepository?.library?.value?.playlists?.find { it.id == playlist.id }?.name ?: name
                        }
                        PlaylistEdit.Managers -> {
                            check(session != null && app != null && app.currentMe.value.let { it.isAdmin && !it.isLocalPlayer }) { "账号已变化，请重新打开" }
                            val id = URLEncoder.encode(listGuid, "UTF-8").replace("+", "%20")
                            val response = session.request("PUT", "/api/lists/$id/managers", JSONObject().put("user_ids", org.json.JSONArray(picked)))
                            managerIds = playlistManagerIds(response) ?: error("服务器未确认歌单管理者")
                            managerLabel = ClientApiService.managersLabelOf(response)
                            pageScope.launch { refreshPlaylist(); if (session.current()) app.networkRepository.refreshPlaylists() }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 1:1 移植 `web/src/pages/Library.tsx:251-299` 的 `FavoritesPage`（收藏页）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FavoritesDetailScreen(
    page: ClientApiService.FavoritePage,
    source: String,
    onSource: (String) -> Unit,
    onOpenSearch: (String) -> Unit,
    status: String?,
    fallbackArtwork: ArtworkPalette,
    currentTrackId: String?,
    activeOutput: OutputTarget,
    onOpenOutputSheet: () -> Unit,
    onBack: () -> Unit,
    busy: Boolean,
    local: Boolean,
    onMore: () -> Unit,
    onRetry: () -> Unit,
    onPlay: (Track?) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onOpenTrackMenu: (Track) -> Unit,
) {
    val actions = LocalTrackFerryActions.current
    val favoriteAction = actions?.toggleFavorite
    val palette = LocalPalette.current
    val tracks = page.tracks
    val sources = remember(page.sources) { listOf("" to "全部收藏") + page.sources }
    val list = rememberLazyListState()
    val active = LocalTabActive.current
    if (active && !busy && (status == null || local) && page.next < page.total) LaunchedEffect(page.next, source) {
        androidx.compose.runtime.snapshotFlow {
            val layout = list.layoutInfo
            (layout.visibleItemsInfo.lastOrNull()?.index ?: -1) >= layout.totalItemsCount - 10 && layout.totalItemsCount > 0
        }.first { it }
        onMore()
    }
    val bottomClearance = DesignTokens.Layout.dockHeightDp + DesignTokens.Layout.nowBarHeightDp + DesignTokens.Layout.sheetHandleWidthDp + navBarBottom()

    LazyColumn(
        state = list,
        flingBehavior = rememberIosFlingBehavior(),
        contentPadding = PaddingValues(
            start = DesignTokens.Layout.gutterDp,
            end = DesignTokens.Layout.gutterDp,
            top = DesignTokens.Layout.folderEmptyPadDp,
            bottom = bottomClearance,
        ),
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        item(key = "fav_nav") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = DesignTokens.Layout.gutterDp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LibraryBackLink(label = LocalLibraryBackLabel.current, onClick = onBack)
                OutputPillBadge(activeOutput = activeOutput, onClick = onOpenOutputSheet)
            }
        }
        item(key = "fav_head") {
            Column(
                modifier = Modifier.fillMaxWidth().padding(bottom = DesignTokens.Layout.space5xlDp),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
            ) {
                EditableListCover(
                    id = "favorites",
                    artwork = tracks.firstOrNull()?.artwork ?: fallbackArtwork,
                    size = DesignTokens.Layout.listCoverDp,
                    coverUrl = tracks.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space4xlDp),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "收藏的",
                        color = palette.inkBright,
                        fontSize = DesignTokens.TypeSize.listHeading,
                        lineHeight = DesignTokens.TypeSize.listHeadingLineHeight,
                        fontWeight = FontWeight(520),
                    )
                    if ((!local || page.total == page.next) && (!busy || tracks.isNotEmpty())) Text(
                        text = "${grouped(page.total)} 首",
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.body,
                    )
                    if (page.total > 0) {
                        PwaButton(
                            text = "播放收藏",
                            kind = PwaBtnKind.Default,
                            icon = TfIcon.Play,
                            onClick = { onPlay(null) },
                        )
                    }
                    if (tracks.isNotEmpty()) {
                        var favExportOpen by remember { mutableStateOf(false) }
                        val favApp = LocalContext.current.applicationContext as? TrackFerryApp
                        PwaButton(
                            text = "导出",
                            kind = PwaBtnKind.Quiet,
                            small = true,
                            onClick = { favExportOpen = true },
                        )
                        if (favExportOpen) {
                            PlaylistExportDialog(
                                app = favApp,
                                guid = "favorites",
                                name = "我的收藏",
                                onDismiss = { favExportOpen = false },
                            )
                        }
                    }
                }
                ListAboutBlock(page.about)
            }
        }
        if (page.sources.size > 1) item(key = "fav_sources") {
            val at = sources.indexOfFirst { it.first == source }.coerceAtLeast(0)
            Box(Modifier.padding(bottom = DesignTokens.Layout.spaceXlDp)) {
                PwaKindChips(
                    options = sources.map { it.second },
                    selected = at,
                    onSelect = { list.requestScrollToItem(0); onSource(sources[it].first) },
                )
            }
        }
        if (page.unavailable.isNotEmpty()) item(key = "fav_unavailable") {
            Text("${page.unavailable.joinToString("、")}的收藏暂时读不到", color = palette.ink2, fontSize = DesignTokens.TypeSize.body,
                modifier = Modifier.padding(bottom = DesignTokens.Layout.spaceXlDp))
        }
        if (tracks.isEmpty() && busy) item { LoadingState("正在读取收藏…") }
        if (tracks.isEmpty() && !busy && status == null && page.unavailable.isEmpty() && page.total == 0) {
            item(key = "fav_empty") {
                Text(
                    text = if (source.isEmpty()) "在曲库里点歌曲旁的红心，就能在这里找到它。" else "这个曲库还没有收藏。",
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.body,
                    modifier = Modifier.padding(vertical = DesignTokens.Layout.controlSecondaryIconDp),
                )
            }
        } else {
            keyedItemsIndexed(tracks, "fav", Track::id) { idx, track ->
                val play = { onPlay(track) }
                val menu = { actions?.openEntryMenu?.invoke(track, play, null, null) ?: onOpenTrackMenu(track) }
                if (page.mixed) FavoriteEntryRow(
                    row = page.rows[idx],
                    isCurrent = track.id == currentTrackId,
                    onClick = {
                        if (page.rows[idx].state == "missing") onOpenSearch("${track.title} ${track.artist}".trim()) else play()
                    },
                    onOpenMenu = menu,
                ) else DetailTrackRow(
                    track = track,
                    indexNumber = null,
                    showAlbum = true,
                    isCurrent = track.id == currentTrackId,
                    showDivider = idx < tracks.lastIndex,
                    onClick = play,
                    onToggleFavorite = { favoriteAction?.invoke(track) ?: onToggleFavorite(track.id) },
                    onOpenMenu = menu,
                )
            }
        }
        if (status != null) item(key = "fav_status") {
            Column {
                Text(status, color = palette.bad, fontSize = DesignTokens.TypeSize.body)
                PwaButton(text = "重试", enabled = !busy, onClick = onRetry)
            }
        } else if (busy && tracks.isNotEmpty()) item { PlaybackSpinner() }
    }
}

/** 收藏里带来源的一行：歌手 · 收藏在哪，右边是曲库、平台或放不了。取消收藏在右边的菜单里，同网页。 */
@Composable
internal fun FavoriteEntryRow(
    row: ClientApiService.FavoriteRow,
    isCurrent: Boolean,
    busy: Boolean = false,
    playFailed: Boolean = false,
    onClick: () -> Unit,
    onOpenMenu: () -> Unit,
) {
    val palette = LocalPalette.current
    val track = row.track
    val failed = playFailed || row.why.isNotBlank()
    val missing = row.state == "missing"
    val platform = !failed && row.state == "online" && !row.byName && track.sourceKey !in setOf("", "library", "online", "missing")
    val dim = if (missing || failed) 0.45f else 1f
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = DesignTokens.Layout.dockHeightDp)
                .combinedClickable(onClick = onClick, onLongClick = onOpenMenu)
                .padding(vertical = DesignTokens.Layout.folderTagRadiusDp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp),
        ) {
            if (busy) Box(Modifier.size(DesignTokens.Layout.nowBarCoverSizeDp), contentAlignment = Alignment.Center) {
                PlaybackSpinner()
            } else CoverArtwork(
                artwork = track.artwork,
                size = DesignTokens.Layout.nowBarCoverSizeDp,
                cornerRadius = DesignTokens.Layout.spaceSmDp,
                coverUrl = track.coverUrl,
                modifier = Modifier.alpha(dim),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = if (isCurrent) palette.stone else if (missing) palette.ink2 else palette.inkBright,
                    fontSize = DesignTokens.TypeSize.body,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.alpha(if (failed) dim else 1f),
                )
                MvLine(track.takeIf { row.linked }) {
                    val actions = LocalTrackFerryActions.current
                    LibraryCredits(track.artist, track, extra = favoriteMeta(row, includeArtist = false),
                        search = if (row.linked) null else ({ actions?.searchFor("${track.title} ${track.artist}".trim()) }))
                }
            }
            Row(
                modifier = Modifier
                    .widthIn(max = DesignTokens.Layout.updateGateRingInnerDp)
                    .clip(RoundedCornerShape(DesignTokens.Layout.spaceLgDp))
                    .background(
                        when {
                            failed || missing -> Color.Transparent
                            row.state == "library" -> palette.stone.copy(alpha = 0.12f)
                            else -> palette.ink.copy(alpha = 0.08f)
                        },
                    )
                    .padding(horizontal = DesignTokens.Layout.spaceMdDp, vertical = DesignTokens.Layout.space2xsDp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
            ) {
                if (platform) SourceBadgeIcon(source = track.sourceKey.orEmpty(), origin = track.origin, size = DesignTokens.Layout.space3xlDp)
                Text(
                    text = when {
                        failed -> "放不了"
                        row.state == "library" -> "曲库"
                        platform -> SourceCatalog.sourceDisplayName(track.sourceKey, track.origin)
                        row.state == "online" -> "按歌名找"
                        else -> "没找到"
                    },
                    color = if (failed || missing) palette.ink3 else if (row.state == "library") palette.stone else palette.ink2,
                    fontSize = if (platform) DesignTokens.TypeSize.caption else DesignTokens.TypeSize.micro,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (track.durationMs > 0L && androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp > DesignTokens.Layout.folderWideDp.value) {
                Text(formatDuration(track.durationMs), color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
            }
            Box(
                modifier = Modifier
                    .size(DesignTokens.Layout.nowBarCoverSizeDp)
                    .clip(CircleShape)
                    .iconButton("${track.title}，更多操作", onClick = onOpenMenu),
                contentAlignment = Alignment.Center,
            ) {
                TfVectorIcon(icon = TfIcon.MoreDots, tint = palette.ink3, size = DesignTokens.Layout.gutterDp)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(DesignTokens.Glass.borderWidth * 0.5f)
                .background(palette.lineSoft),
        )
    }
}

/** “歌手 · 来源、来源”，放不了的接着写原因。 */
internal fun favoriteMeta(row: ClientApiService.FavoriteRow, includeArtist: Boolean = true): String = listOfNotNull(
    row.track.artist.takeIf { includeArtist && it.isNotBlank() },
    row.places.joinToString("、").ifBlank { null },
    row.why.ifBlank { null }?.let { "$it，放的时候跳过" },
).joinToString(" · ")

/**
 * 1:1 移植 `web/src/pages/Library.tsx:677-728` + `app.css:509-511, 593` 的 `AlbumPage`（专辑详情页）：
 * - 移动端单列纵向：全宽大正方形封面在上方独立一行；
 * - 下方大标题 `<h1>` + `.album-by`（歌手链接 + `N 首，M 分钟` + 标准 `.btn`「播放专辑」+ 右侧无底「专辑顺序 / 按标题」）；
 * - 简洁「顺序与进度」折叠行 + 编号曲目列表。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlbumDetailScreen(
    album: Album,
    tracks: List<Track>,
    currentTrackId: String?,
    activeOutput: OutputTarget,
    onOpenOutputSheet: () -> Unit,
    onBack: () -> Unit,
    onPlayFromIndex: (List<Track>, Int) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onOpenTrackMenu: (Track) -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? TrackFerryApp }
    val isLive = AdminApiHelper.rememberIsLive(app)
    val bottomClearance = DesignTokens.Layout.dockHeightDp + DesignTokens.Layout.nowBarHeightDp + DesignTokens.Layout.sheetHandleWidthDp + navBarBottom()
    val session = LocalListSession.current
    val rules = remember(album.id, session) { LibraryRules() }
    val orderedOnce = rules.value.ordered
    val rememberProgress = rules.value.remember
    val sortByTitle = rules.value.byTitle
    var resumeTrackId by remember(album.id) { mutableStateOf("") }
    var resumeIdx by remember(album.id) { mutableStateOf(-1) }
    var resumePosMs by remember(album.id) { mutableStateOf(0L) }
    val albumListId = remember(album.id) { "libalbum:${album.id}" }
    var about by remember(album.id) { mutableStateOf<ListAbout?>(null) }

    suspend fun refreshAlbumMeta() {
        val readRevision = rules.revision
        if (!isLive || session == null) return
        val encAlbId = URLEncoder.encode(album.id, "UTF-8").replace("+", "%20")
        playbackResult { session.request("GET", "/api/library/albums/$encAlbId") }.onSuccess { root ->
            about = ListAbout.from(root)
            rules.read(root, readRevision)
            val r = root.optJSONObject("resume")
            if (r != null) {
                val tid = r.optLong("track_id", 0L)
                resumeTrackId = if (tid > 0L) tid.toString() else ""
                resumeIdx = r.optInt("index", -1)
                resumePosMs = r.optLong("position_ms", 0L)
            } else {
                resumeTrackId = ""
                resumeIdx = -1
                resumePosMs = 0L
            }
        }
    }

    // 标签页一直保活：切回来时重新读一次，别处听过的进度才是新的
    val tabActive = LocalTabActive.current
    LaunchedEffect(album.id, isLive, tabActive) {
        if (tabActive) refreshAlbumMeta()
    }

    val changeRule = rememberRuleChange(albumListId, rules) { refreshAlbumMeta() }

    val orderedTracks by androidx.compose.runtime.produceState(tracks, tracks, sortByTitle) {
        value = if (!sortByTitle) tracks else withContext(Dispatchers.Default) { TitleOrder.sorted(tracks) { it.title } }
    }
    val resolvedResumeIdx = remember(orderedTracks, rememberProgress, resumeTrackId, resumeIdx) {
        if (!rememberProgress) -1
        else {
            val byId = if (resumeTrackId.isNotBlank()) orderedTracks.indexOfFirst { it.id == resumeTrackId } else -1
            when {
                orderedTracks.getOrNull(resumeIdx)?.id == resumeTrackId -> resumeIdx // 同一首重复出现时认服务端给的那一处
                byId >= 0 -> byId
                resumeIdx in orderedTracks.indices -> resumeIdx
                else -> -1
            }
        }
    }
    val hasResume = resolvedResumeIdx in orderedTracks.indices && (resolvedResumeIdx > 0 || resumePosMs > 0L)
    val resumeTrack = if (hasResume) orderedTracks[resolvedResumeIdx] else null
    val activeAlbumListId = if (rememberProgress) albumListId else null
    val totalMinutes by androidx.compose.runtime.produceState(0L, tracks) {
        value = withContext(Dispatchers.Default) { (tracks.sumOf { it.durationMs } / 60_000L).coerceAtLeast(1L) }
    }

    val albumCoverUrl = album.coverUrl ?: tracks.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl
    WaterBackdrop(WaterPicture.Cover(albumCoverUrl.orEmpty(), album.artwork))
    val tabletAlbum = isTabletWidth()

    val selection = rememberTrackSelection("album:" + album.id, orderedTracks)

    @Composable
    fun AlbumMetaBlock(modifier: Modifier = Modifier) {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
        ) {
            Text(
                text = album.title,
                color = palette.inkBright,
                fontSize = DesignTokens.TypeSize.displayLarge,
                lineHeight = DesignTokens.TypeSize.displayLargeLineHeight,
                fontWeight = FontWeight(520),
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                LibraryCredits(album.artist)
                Text(
                    text = "${tracks.size} 首，${totalMinutes} 分钟",
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.body,
                )
                if (orderedTracks.isNotEmpty()) {
                    PwaButton(
                        text = if (hasResume) "继续播放" else "播放专辑",
                        kind = PwaBtnKind.Default,
                        icon = TfIcon.Play,
                        onClick = {
                            app?.haptics?.mediumClick()
                            if (hasResume) {
                                app?.playbackController?.playQueue(
                                    orderedTracks,
                                    resolvedResumeIdx,
                                    startFromMs = resumePosMs,
                                    playlistId = activeAlbumListId,
                                    ordered = orderedOnce,
                                ) ?: onPlayFromIndex(orderedTracks, resolvedResumeIdx)
                            } else {
                                app?.playbackController?.playQueue(
                                    orderedTracks,
                                    0,
                                    playlistId = activeAlbumListId,
                                    ordered = orderedOnce,
                                ) ?: onPlayFromIndex(orderedTracks, 0)
                            }
                        },
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (orderedTracks.size > 1 && rules.listening) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = DesignTokens.Layout.chipHeightDp)
                                .clip(RoundedCornerShape(DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2))
                                .clickable(enabled = !rules.busy) { changeRule(rules.value.copy(byTitle = !sortByTitle)) }
                                .padding(horizontal = DesignTokens.Layout.trackCoverRadiusDp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                        ) {
                            TfVectorIcon(icon = TfIcon.Queue, tint = palette.ink2, size = DesignTokens.Layout.gutterDp)
                            Text(
                                text = if (sortByTitle) "按标题" else "专辑顺序",
                                color = palette.ink2,
                                fontSize = DesignTokens.TypeSize.caption,
                            )
                        }
                    }
                    BatchSelectButton(selection, orderedTracks)
                }
            }
            ListAboutBlock(about)
            if (resumeTrack != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "上次听到第 ${resolvedResumeIdx + 1} 首 · ${resumeTrack.title} · ${formatDuration(resumePosMs)}",
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.caption,
                    )
                    PwaButton(
                        text = "从头播放",
                        kind = PwaBtnKind.Quiet,
                        small = true,
                        onClick = {
                            if (orderedTracks.isNotEmpty()) {
                                app?.playbackController?.playQueue(
                                    orderedTracks,
                                    0,
                                    playlistId = activeAlbumListId,
                                    ordered = orderedOnce,
                                ) ?: onPlayFromIndex(orderedTracks, 0)
                            }
                        },
                    )
                }
            }
        }
    }

    LazyColumn(
        flingBehavior = rememberIosFlingBehavior(),
        contentPadding = PaddingValues(
            start = DesignTokens.Layout.gutterDp,
            end = DesignTokens.Layout.gutterDp,
            top = DesignTokens.Layout.trackCoverRadiusDp,
            bottom = bottomClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        item(key = "alb_nav") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LibraryBackLink(label = LocalLibraryBackLabel.current, onClick = onBack)
                OutputPillBadge(activeOutput = activeOutput, onClick = onOpenOutputSheet)
            }
        }
        if (tabletAlbum) {
            // 平板宽屏双栏专辑头：左 210dp 精致方封面 + 右大标题与播放操作，彻底消除 1000dp 巨屏封面
            item(key = "alb_tablet_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = DesignTokens.Layout.spaceMdDp),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space5xlDp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverArtwork(
                        artwork = album.artwork,
                        size = DesignTokens.Layout.updateGateRingDp + DesignTokens.Layout.dockHeightDp,
                        cornerRadius = DesignTokens.Layout.space2xlDp,
                        coverUrl = albumCoverUrl,
                    )
                    AlbumMetaBlock(modifier = Modifier.weight(1f))
                }
            }
        } else {
            item(key = "alb_hero") {
                CoverArtwork(
                    artwork = album.artwork,
                    size = DesignTokens.Layout.playerCoverDp + DesignTokens.Layout.playerCoverDp,
                    cornerRadius = DesignTokens.Layout.trackCoverRadiusDp,
                    coverUrl = albumCoverUrl,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f),
                )
            }
            item(key = "alb_meta") {
                AlbumMetaBlock(modifier = Modifier.fillMaxWidth())
            }
        }
        item(key = "alb_random_rule") {
            LibraryRandomRuleSection("专辑", rules, changeRule)
        }
        keyedItemsIndexed(orderedTracks, "alb", Track::id) { idx, track ->
            DetailTrackRow(
                selection = selection,
                track = track,
                indexNumber = idx + 1,
                showAlbum = false,
                besides = album.artist,
                isCurrent = track.id == currentTrackId,
                showDivider = idx < orderedTracks.lastIndex,
                onClick = {
                    app?.haptics?.mediumClick()
                    app?.playbackController?.playQueue(orderedTracks, idx, playlistId = activeAlbumListId, ordered = orderedOnce)
                        ?: onPlayFromIndex(orderedTracks, idx)
                },
                onToggleFavorite = { onToggleFavorite(track.id) },
                onOpenMenu = { onOpenTrackMenu(track) },
            )
        }
    }
}

/**
 * 1:1 移植 `web/src/pages/Library.tsx:730-771` + `app.css:512` 的 `ArtistPage`（歌手详情页）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ArtistDetailScreen(
    artist: Artist,
    albums: List<Album>,
    tracks: List<Track>,
    currentTrackId: String?,
    activeOutput: OutputTarget,
    onOpenOutputSheet: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    onBack: () -> Unit,
    onPlayFromIndex: (List<Track>, Int) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onOpenTrackMenu: (Track) -> Unit,
) {
    val palette = LocalPalette.current
    val bottomClearance = DesignTokens.Layout.dockHeightDp + DesignTokens.Layout.nowBarHeightDp + DesignTokens.Layout.sheetHandleWidthDp + navBarBottom()
    var query by rememberSaveable(artist.id) { mutableStateOf("") }
    val lead = remember(albums) { albums.firstOrNull { !it.coverUrl.isNullOrBlank() } }
    if (lead != null) WaterBackdrop(WaterPicture.Cover(lead.coverUrl.orEmpty(), lead.artwork))
    val filteredTracks by androidx.compose.runtime.produceState(if (query.isBlank()) tracks else emptyList(), tracks, query) {
        val k = query.trim().lowercase()
        value = if (k.isEmpty()) tracks else withContext(Dispatchers.Default) {
            tracks.filter {
                it.title.lowercase().contains(k) || it.album.lowercase().contains(k) || PinyinSearch.matches(it.title, k)
            }
        }
    }

    val selection = rememberTrackSelection("artist:" + artist.id, filteredTracks)
    LazyColumn(
        flingBehavior = rememberIosFlingBehavior(),
        contentPadding = PaddingValues(
            top = DesignTokens.Layout.trackCoverRadiusDp,
            bottom = bottomClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        item(key = "art_nav") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DesignTokens.Layout.gutterDp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LibraryBackLink(label = LocalLibraryBackLabel.current, onClick = onBack)
                OutputPillBadge(activeOutput = activeOutput, onClick = onOpenOutputSheet)
            }
        }
        item(key = "art_head") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DesignTokens.Layout.gutterDp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.controlSecondaryIconDp),
            ) {
                CoverArtwork(
                    artwork = artist.artwork,
                    size = DesignTokens.Layout.playerCoverDp + DesignTokens.Layout.controlSecondaryIconDp,
                    cornerRadius = DesignTokens.Layout.trackCoverSizeDp,
                    coverUrl = artist.coverUrl ?: tracks.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                ) {
                    Text(
                        text = artist.name,
                        color = palette.inkBright,
                        fontSize = DesignTokens.TypeSize.displayLarge,
                        lineHeight = DesignTokens.TypeSize.displayLargeLineHeight,
                        fontWeight = FontWeight(520),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${tracks.size} 首，${albums.size} 张专辑",
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.body,
                        )
                        if (tracks.isNotEmpty()) {
                            PwaButton(
                                text = "播放这位歌手",
                                kind = PwaBtnKind.Default,
                                icon = TfIcon.Play,
                                onClick = { onPlayFromIndex(tracks, 0) },
                            )
                        }
                    }
                }
            }
        }

        if (albums.isNotEmpty()) {
            item(key = "art_albums") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "专辑",
                        color = palette.inkBright,
                        fontSize = DesignTokens.TypeSize.titleHero,
                        fontWeight = FontWeight(520),
                        modifier = Modifier.padding(horizontal = DesignTokens.Layout.gutterDp),
                    )
                    Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = DesignTokens.Layout.gutterDp),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
                    ) {
                        keyedItems(albums, key = { it.id }, contentType = { "art_album" }) { alb ->
                            Column(
                                modifier = Modifier
                                    .width(DesignTokens.Layout.playerCoverDp + DesignTokens.Layout.nowBarHeightDp)
                                    .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                                    .clickable { onOpenAlbum(alb.id) },
                            ) {
                                CoverArtwork(
                                    artwork = alb.artwork,
                                    size = DesignTokens.Layout.playerCoverDp + DesignTokens.Layout.nowBarHeightDp,
                                    cornerRadius = DesignTokens.Layout.sheetHandleHeightDp + DesignTokens.Layout.dockCapsulePaddingDp / 2,
                                    coverUrl = alb.coverUrl,
                                )
                                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                                Text(
                                    text = alb.title,
                                    color = palette.inkBright,
                                    fontSize = DesignTokens.TypeSize.caption,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = alb.artist,
                                    color = palette.ink2,
                                    fontSize = DesignTokens.TypeSize.micro,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "art_songs_title") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DesignTokens.Layout.gutterDp),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "歌曲",
                        color = palette.inkBright,
                        fontSize = DesignTokens.TypeSize.titleHero,
                        fontWeight = FontWeight(520),
                    )
                    BatchSelectButton(selection, filteredTracks)
                }
                if (tracks.size > 30) {
                    CatalogFilterBar(
                        query = query,
                        onQueryChange = { query = it },
                        placeholder = "在${artist.name}的歌里找",
                    )
                }
            }
        }

        if (tracks.isEmpty()) {
            item(key = "art_empty") {
                Text(
                    text = "曲库里没有这位歌手的歌。",
                    color = palette.ink3,
                    fontSize = DesignTokens.TypeSize.body,
                    modifier = Modifier.padding(horizontal = DesignTokens.Layout.gutterDp, vertical = DesignTokens.Layout.gutterDp),
                )
            }
        } else if (filteredTracks.isEmpty()) {
            item(key = "art_no_match") {
                Text(
                    text = "没找到，换个歌名或专辑名试试。",
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.body,
                    modifier = Modifier.padding(horizontal = DesignTokens.Layout.gutterDp, vertical = DesignTokens.Layout.gutterDp),
                )
            }
        } else {
            keyedItemsIndexed(filteredTracks, "art", Track::id) { idx, track ->
                Box(modifier = Modifier.padding(horizontal = DesignTokens.Layout.gutterDp)) {
                    DetailTrackRow(
                        selection = selection,
                        track = track,
                        indexNumber = null,
                        showAlbum = true,
                        besides = artist.name,
                        isCurrent = track.id == currentTrackId,
                        showDivider = idx < filteredTracks.lastIndex,
                        onClick = { onPlayFromIndex(filteredTracks, idx) },
                        onToggleFavorite = { onToggleFavorite(track.id) },
                        onOpenMenu = { onOpenTrackMenu(track) },
                    )
                }
            }
        }
    }
}

/**
 * 1:1 复刻 PWA `<details className="st-more playlist-listening">`（`Library.tsx:302-342`）：
 * 简洁无厚重卡片壳，点击展开/收起。
 */
@Composable
private fun LibraryRandomRuleSection(
    noun: String,
    state: LibraryRules,
    change: (ListRulesValue) -> Unit,
    randomOnly: Boolean = false,
) {
    val palette = LocalPalette.current
    val value = state.value
    val listeningEnabled = state.listening && !randomOnly
    val defaultOpen = listeningEnabled && (value.ordered || value.remember)
    var expanded by rememberSaveable(defaultOpen) { mutableStateOf(defaultOpen) }
    LaunchedEffect(state.error) { if (state.error != null) expanded = true }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = DesignTokens.Layout.trackCoverRadiusDp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
        ) {
            Text(
                text = if (expanded) "▾" else "▸",
                color = palette.ink3,
                fontSize = DesignTokens.TypeSize.caption,
            )
            Text(
                text = if (listeningEnabled) "顺序与进度" else "随机播放设置",
                color = palette.ink2,
                fontSize = DesignTokens.TypeSize.caption,
                fontWeight = FontWeight.Medium,
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(spring(dampingRatio = 0.86f, stiffness = 420f)) + fadeIn(tween(180)),
            exit = shrinkVertically(spring(dampingRatio = 0.90f, stiffness = 460f)) + fadeOut(tween(140)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = DesignTokens.Layout.trackCoverRadiusDp),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
            ) {
                RuleSwitchItem(
                    title = "其中的曲目不参与音乐随机",
                    subtitle = "适合故事、有声书等${noun}。主动播放这张${noun}照常。",
                    checked = value.excluded,
                    enabled = !state.busy,
                    onCheckedChange = { change(value.copy(excluded = it)) },
                )
                if (listeningEnabled) {
                    RuleSwitchItem(
                        title = "按顺序播放一次",
                        subtitle = "播放到这张${noun}的最后一首就停。",
                        checked = value.ordered,
                        enabled = !state.busy,
                        onCheckedChange = { change(value.copy(ordered = it)) },
                    )
                    RuleSwitchItem(
                        title = "跨设备记住播放进度",
                        subtitle = "记住上次的曲目和位置，听完一集就从下一集继续。",
                        checked = value.remember,
                        enabled = !state.busy,
                        onCheckedChange = { change(value.copy(remember = it)) },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "曲目排序",
                            color = palette.inkBright,
                            fontSize = DesignTokens.TypeSize.caption,
                            fontWeight = FontWeight.Medium,
                        )
                        SettingPickIndexButton(
                            options = listOf("${noun}原顺序", "按名称和集数"),
                            selectedIndex = if (value.byTitle) 1 else 0,
                            enabled = !state.busy,
                            onSelectIndex = { change(value.copy(byTitle = it == 1)) },
                        )
                    }
                }
                state.error?.let { Text(it, color = palette.bad, fontSize = DesignTokens.TypeSize.caption) }
            }
        }
    }
}

@Composable
private fun RuleSwitchItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = palette.inkBright,
                fontSize = DesignTokens.TypeSize.caption,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                color = palette.ink3,
                fontSize = DesignTokens.TypeSize.micro,
            )
        }
        Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
        TfSwitch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
internal fun DetailTrackRow(
    selection: TrackSelection? = null,
    track: Track,
    indexNumber: Int?,
    showAlbum: Boolean,
    besides: String = "",
    isCurrent: Boolean,
    showDivider: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenMenu: () -> Unit,
) {
    val palette = LocalPalette.current
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp > DesignTokens.Layout.folderWideDp.value
    val actions = LocalTrackFerryActions.current
    val menu = { actions?.openEntryMenu?.invoke(track, onClick, null, null) ?: onOpenMenu() }
    val batch = selection?.let { batchRow(it, track) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = DesignTokens.Layout.dockHeightDp)
                .then(batch?.modifier ?: Modifier
                    .clip(RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                    .combinedClickable(onClick = onClick, onLongClick = menu))
                .padding(vertical = DesignTokens.Layout.trackCoverRadiusDp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (indexNumber != null) {
                Box(
                    modifier = Modifier.width(DesignTokens.Layout.trackCoverSizeDp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isCurrent) {
                        PlayingEqBars(color = palette.stone)
                    } else if (batch != null) {
                        Text(indexNumber.toString(), color = palette.ink3, fontSize = DesignTokens.TypeSize.folderNote)
                    } else {
                        // 1:1 对齐 PWA app.css:687 `.play-btn { background: var(--ink); color: var(--ink-inv); }`
                        Box(
                            modifier = Modifier
                                .size(DesignTokens.Layout.chipHeightDp * 0.75f)
                                .clip(CircleShape)
                                .background(palette.ink)
                                .clickable(onClick = onClick),
                            contentAlignment = Alignment.Center,
                        ) {
                            TfVectorIcon(
                                icon = TfIcon.Play,
                                tint = palette.inkInv,
                                size = DesignTokens.Layout.dockBottomMarginDp + DesignTokens.Layout.dockCapsulePaddingDp / 2,
                            )
                        }
                    }
                }
            } else {
                Box(modifier = Modifier.size(DesignTokens.Layout.trackCoverSizeDp)) {
                    CoverArtwork(
                        artwork = track.artwork,
                        size = DesignTokens.Layout.trackCoverSizeDp,
                        cornerRadius = DesignTokens.Layout.spaceXsDp,
                        coverUrl = track.coverUrl,
                    )
                    if (isCurrent) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(DesignTokens.Layout.spaceXsDp))
                                .background(palette.bg.copy(alpha = 0.55f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            PlayingEqBars(color = palette.stone)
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
                            size = DesignTokens.Layout.playerCoverRadiusDp + DesignTokens.Layout.dockCapsulePaddingDp / 2,
                        )
                    }
                }
            }
            Spacer(Modifier.width(DesignTokens.Layout.playerCoverRadiusDp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = if (isCurrent) {
                        if (batch?.checked == true) palette.stoneHi else palette.stone
                    } else palette.inkBright,
                    fontSize = DesignTokens.TypeSize.body,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp / 2))
                MvLine(track, interactive = batch == null) {
                    LibraryCredits(track.artist, track, besides, showAlbum, batch == null,
                        if (wide) formatDuration(track.durationMs) else "")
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
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DesignTokens.Glass.borderWidth * 0.5f)
                    .background(palette.lineSoft),
            )
        }
    }
}
