package com.trackferry.nativeapp.ui

import com.trackferry.nativeapp.stage.WaterPicture
import com.trackferry.nativeapp.stage.WaterBackdrop
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.trackferry.nativeapp.network.AdminApiHelper
import com.trackferry.nativeapp.network.ClientApiService
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import com.trackferry.nativeapp.core.agoText
import java.net.URLEncoder
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.trackferry.nativeapp.R
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LiquidGlassSurface
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.design.rememberIosFlingBehavior
import com.trackferry.nativeapp.model.ChartBoard
import com.trackferry.nativeapp.model.PlayMode
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.model.byName
import com.trackferry.nativeapp.stage.CoverArtwork

private data class ChartPlatformSpec(
    val key: String,
    val name: String,
    val drawableRes: Int,
    val playsDirectly: Boolean = true,
)

/**
 * 榜单页（1:1 复刻 `web/src/pages/Charts.tsx` + `web/src/app.css` `.bd-*` 移动端布局）：
 * 1. 顶部平台切换栏 `.bd-plats`（未选中图标灰度降透明、选中全彩高亮 + 平滑弹簧滑块）；
 * 2. 榜单 Tab `.bd-charts`（大号粗字 + 圆胶囊曲库命中数徽章 + 琥珀金 3dp 下划线）；
 * 3. 统计数字行 `.bd-stats`（在榜 / 曲库有 / 平台有）；
 * 4. 主操作行 `.bd-acts`（实心高对比「播放全榜 N 首 / 播放这 N 首」+ 描边「存成歌单」）；
 * 5. 更新时间与说明 `.bd-when`（含 QQ 音乐提示与存成歌单成功反馈）；
 * 6. 纯文字底划线过滤 Tab `.bd-filter`（「全榜」/「只看曲库有的」）+ 榜单歌曲行 `.bd-row`。
 */
/** 现在选中的设备是不是在随机放。只盯这一样，进度走动时页面不重画。 */
@Composable
internal fun rememberShuffling(app: TrackFerryApp?): Boolean {
    val store = app?.playbackStore ?: return false
    val playback = store.state.collectAsState()
    return remember(playback) { derivedStateOf { playback.value.playMode == PlayMode.Shuffle } }.value
}

@Composable
fun ChartsScreen(
    currentTrackId: String?,
    boardsProvider: (String) -> List<ChartBoard>,
    onPlayTrack: (Track) -> Unit,
    onEnqueueNext: (Track) -> Unit,
    onSearchTrack: ((String) -> Unit)? = null,
    onOpenPlaylist: (com.trackferry.nativeapp.model.Playlist) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val app = context.applicationContext as? TrackFerryApp
    val shuffling = rememberShuffling(app)
    val libraryState = app?.repository?.library?.collectAsState()
    val libraryTrackIds = remember(libraryState?.value?.tracks) {
        libraryState?.value?.tracks?.map { it.id }?.toSet().orEmpty()
    }

    val platforms = remember {
        listOf(
            ChartPlatformSpec("netease", "网易云", R.drawable.src_netease, playsDirectly = true),
            ChartPlatformSpec("kuwo", "酷我", R.drawable.src_kuwo, playsDirectly = true),
            ChartPlatformSpec("kugou", "酷狗", R.drawable.src_kugou, playsDirectly = true),
            ChartPlatformSpec("qq", "QQ 音乐", R.drawable.src_qq, playsDirectly = false),
        )
    }
    val session = LocalListSession.current
    val active = LocalTabActive.current
    val owner = remember(session) { app?.let {
        val saved = it.serverConfig.value
        "${saved.serverId.ifBlank { saved.lanUrl.hashCode().toString() }}:${it.currentMe.value.userId}:${saved.isSandboxMode}"
    }.orEmpty() }
    val last = remember(owner) { app?.preferences?.lastChart(owner).orEmpty() }
    var selectedPlatformKey by remember(owner) { mutableStateOf(platforms.firstOrNull { it.key == last.substringBefore('/') }?.key ?: platforms.first().key) }
    var selectedKey by remember(owner) { mutableStateOf(last.substringAfter('/', "")) }
    var selectedBoardIdx by remember(owner) { mutableIntStateOf(0) }
    var onlyLibrary by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.key(selectedPlatformKey, selectedBoardIdx, selectedKey, active, session) { rememberCoroutineScope() }
    var savedNotice by remember(scope) { mutableStateOf<String?>(null) }
    var savedList by remember(scope) { mutableStateOf<Pair<String, com.trackferry.nativeapp.model.Playlist>?>(null) }
    val saveCsv = rememberDocumentSave("text/csv") { result ->
        result?.onSuccess { savedNotice = "已导出缺失曲目 CSV" }?.onFailure { savedNotice = it.message ?: "导出失败" }
    }
    var saving by remember(scope) { mutableStateOf(false) }
    var loadingBoard by remember(selectedPlatformKey, selectedBoardIdx, selectedKey, session) { mutableStateOf(false) }
    var boardError by remember(selectedPlatformKey, selectedBoardIdx, selectedKey, session) { mutableStateOf<String?>(null) }
    var retryTick by remember { mutableIntStateOf(0) }

    // 正式模式下缓存服务端返回的各平台榜单列表与单榜详情，彻底解决正式模式 100% 空白
    val livePlatformBoards = remember(session) { mutableStateMapOf<String, List<ChartBoard>>() }
    val liveBoardDetails = remember(session) { mutableStateMapOf<String, ChartBoard>() }

    val activePlatform = platforms.firstOrNull { it.key == selectedPlatformKey } ?: platforms.first()
    val isLive = AdminApiHelper.rememberIsLive(app)

    LaunchedEffect(selectedPlatformKey, isLive, retryTick, session) {
        if (!isLive || app == null) return@LaunchedEffect
        if (livePlatformBoards[selectedPlatformKey].isNullOrEmpty()) {
            loadingBoard = true
            boardError = null
            AdminApiHelper.requestJson(app, "GET", "/api/charts/$selectedPlatformKey")
                .onSuccess { obj ->
                    val arr = obj.optJSONArray("charts") ?: obj.optJSONArray("items")
                    val list = buildList {
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val c = arr.optJSONObject(i) ?: continue
                                val cKey = c.optString("key").ifBlank { c.optString("id") }
                                val cName = c.optString("title").ifBlank { c.optString("name", cKey) }
                                val sumObj = c.optJSONObject("summary")
                                val summary = sumObj?.let { s ->
                                    com.trackferry.nativeapp.model.SyncedPlaylistSummary(
                                        total = s.optInt("total", c.optInt("trackCount", 0)),
                                        library = s.optInt("library", c.optInt("library", 0)),
                                        online = s.optInt("online", 0),
                                        byName = s.optInt("by_name", 0),
                                        missing = s.optInt("missing", 0),
                                    )
                                }
                                val syncedMs = c.optLong("synced_ms", 0L)
                                val updatedLbl = updatedText(syncedMs)
                                if (cKey.isNotBlank()) {
                                    add(
                                        ChartBoard(
                                            platform = activePlatform.name,
                                            boardName = cName,
                                            updatedLabel = updatedLbl,
                                            items = emptyList(),
                                            key = cKey,
                                            summary = summary,
                                        )
                                    )
                                }
                            }
                        }
                    }
                    if (list.isNotEmpty()) {
                        livePlatformBoards[selectedPlatformKey] = list
                    }
                }
                .onFailure { err ->
                    boardError = err.message ?: "获取榜单列表失败"
                }
            loadingBoard = false
        }
    }

    val boards = if (isLive) {
        livePlatformBoards[selectedPlatformKey].orEmpty().map { b ->
            liveBoardDetails["$selectedPlatformKey:${b.key}"] ?: b
        }
    } else {
        remember(activePlatform.name) { boardsProvider(activePlatform.name) }
    }
    val boardIndex = boards.indexOfFirst { it.key.isNotBlank() && it.key == selectedKey }
        .takeIf { it >= 0 } ?: selectedBoardIdx.takeIf { it in boards.indices } ?: 0
    val activeBoard = boards.getOrNull(boardIndex)
    LaunchedEffect(active, owner, selectedPlatformKey, activeBoard?.key) {
        if (active && activeBoard != null && activeBoard.key.isNotBlank()) {
            app?.preferences?.saveLastChart(owner, selectedPlatformKey, activeBoard.key)
        }
    }

    LaunchedEffect(selectedPlatformKey, activeBoard?.key, isLive, retryTick, session) {
        if (!isLive || app == null) return@LaunchedEffect
        val key = activeBoard?.key.orEmpty()
        if (key.isBlank()) return@LaunchedEffect
        val cacheKey = "$selectedPlatformKey:$key"
        if (liveBoardDetails[cacheKey] != null) return@LaunchedEffect
        loadingBoard = true
        boardError = null
        val baseUrl = app.activeBaseUrl()
        val token = app.serverConfig.value.deviceToken
        val qualityKey = app.playbackStore.state.value.qualityTier.key
        app.apiService.getCharts(
            baseUrl = baseUrl,
            token = token,
            platform = selectedPlatformKey,
            chartKey = key,
            qualityKey = qualityKey,
        ).onSuccess { loaded ->
            loaded.firstOrNull()?.let { detail ->
                liveBoardDetails[cacheKey] = detail.copy(
                    platform = activePlatform.name,
                    boardName = activeBoard?.boardName?.ifBlank { detail.boardName } ?: detail.boardName,
                    key = key,
                    updatedLabel = detail.updatedLabel.ifBlank { activeBoard?.updatedLabel.orEmpty() },
                )
            }
        }.onFailure { err ->
            boardError = err.message ?: "加载榜单曲目失败"
        }
        loadingBoard = false
    }

    activeBoard?.items?.firstOrNull()?.track?.let { WaterBackdrop(WaterPicture.Cover(it.coverUrl.orEmpty(), it.artwork)) }

    val fling = rememberIosFlingBehavior()
    val actions = LocalTrackFerryActions.current
    val bottomClearance = contentBottomClearance(hasNowBar = currentTrackId != null, extra = DesignTokens.Layout.gutterDp)

    val totalCount = activeBoard?.summary?.total ?: activeBoard?.items?.size ?: 0
    val libraryHitCount = remember(activeBoard, libraryTrackIds) {
        activeBoard?.summary?.library
            ?: activeBoard?.items?.count { it.state == "library" || it.track.id in libraryTrackIds || it.track.sourceKey == "library" }
            ?: 0
    }
    val directOnlineCount = activeBoard?.summary?.let { (it.online - it.byName).coerceAtLeast(0) }
        ?: if (activePlatform.playsDirectly) (totalCount - libraryHitCount).coerceAtLeast(0) else 0
    val byNameCount = activeBoard?.summary?.byName
        ?: if (!activePlatform.playsDirectly) (totalCount - libraryHitCount).coerceAtLeast(0) else 0
    val missingCount = activeBoard?.summary?.missing ?: 0
    val visibleItems = remember(activeBoard, onlyLibrary, libraryTrackIds) {
        val all = activeBoard?.items.orEmpty()
        if (!onlyLibrary) all
        else all.filter {
            it.state != "missing" && (it.state == "library" || it.track.id in libraryTrackIds || it.track.sourceKey == "library")
        }
    }
    val rowPlayback = rememberEntryPlayback("$selectedPlatformKey:$selectedBoardIdx:${activeBoard?.key}", app?.playbackStore?.state)
    val playableVisible = remember(visibleItems) {
        visibleItems.filterNot { it.state == "missing" || it.track.sourceKey == "missing" }
    }
    val playableTracks = remember(playableVisible) { playableVisible.map { it.track } }
    val dimIconFilter = remember {
        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.28f) })
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            flingBehavior = fling,
            contentPadding = PaddingValues(
                start = DesignTokens.Layout.gutterDp,
                end = DesignTokens.Layout.gutterDp,
                top = DesignTokens.Layout.gutterDp,
                bottom = bottomClearance,
            ),
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            item(key = "charts_header") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // 1. 顶部平台切换栏 `.bd-plats`（对齐网页 flex: 1 0 auto 按名字长短分宽 + 放不下整行缩放到 0.72 + 液态玻璃滑块）
            val selectedPlatformIdx = platforms.indexOfFirst { it.key == activePlatform.key }.coerceAtLeast(0)
            val platBarShape = RoundedCornerShape(DesignTokens.Layout.folderGlyphDp)
            val platPillShape = RoundedCornerShape(DesignTokens.Layout.nowBarCoverRadiusDp)
            val trackBg = if (palette.isDark) Color.Black.copy(alpha = 0.24f) else palette.ink.copy(alpha = 0.065f)
            val thumbBrush = if (palette.isDark) {
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.11f)))
            } else {
                Brush.verticalGradient(listOf(Color.White, Color.White.copy(alpha = 0.94f)))
            }
            val platMeasurer = rememberTextMeasurer()
            val platDensity = LocalDensity.current
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DesignTokens.Layout.chipHeightDp)
                    .clip(platBarShape)
                    .background(trackBg)
                    .border(
                        DesignTokens.Glass.borderWidth * 0.7f,
                        if (palette.isDark) Color.White.copy(alpha = 0.08f) else palette.ink.copy(alpha = 0.08f),
                        platBarShape,
                    ),
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(DesignTokens.Layout.dockCapsulePaddingDp),
                ) {
                    val platGap = DesignTokens.Layout.space2xsDp
                    val platBase = DesignTokens.TypeSize.caption
                    val roomPx = with(platDensity) { maxWidth.toPx() }
                    val gapPx = with(platDensity) { platGap.toPx() }
                    val layout = remember(platforms, roomPx, platDensity) {
                        with(platDensity) {
                            fun itemWidthAt(name: String, scale: Float): Float {
                                val fs = platBase * scale
                                val textW = platMeasurer.measure(
                                    text = name,
                                    style = TextStyle(fontSize = fs, fontWeight = FontWeight(560)),
                                    maxLines = 1,
                                ).size.width.toFloat()
                                val iconW = fs.toPx() * 1.38f
                                val innerGap = fs.toPx() * 0.40f
                                val sidePad = fs.toPx() * 0.60f * 2f
                                return iconW + innerGap + textW + sidePad
                            }
                            fun totalAt(scale: Float): Float =
                                platforms.sumOf { itemWidthAt(it.name, scale).toDouble() }.toFloat() +
                                    gapPx * (platforms.size - 1).coerceAtLeast(0)
                            val scale = if (totalAt(1f) <= roomPx + 1f) {
                                1f
                            } else {
                                var lo = TAB_MIN_SCALE
                                var hi = 1f
                                if (totalAt(lo) <= roomPx + 1f) {
                                    repeat(10) {
                                        val mid = (lo + hi) * 0.5f
                                        if (totalAt(mid) > roomPx + 1f) hi = mid else lo = mid
                                    }
                                }
                                lo
                            }
                            val intrinsics = platforms.map { itemWidthAt(it.name, scale) }
                            val totalNeeded = intrinsics.sum() + gapPx * (platforms.size - 1).coerceAtLeast(0)
                            val extraEach = ((roomPx - totalNeeded) / platforms.size.coerceAtLeast(1)).coerceAtLeast(0f)
                            val widthsPx = if (totalNeeded > roomPx && totalNeeded > 0f) {
                                val k = (roomPx - gapPx * (platforms.size - 1).coerceAtLeast(0)).coerceAtLeast(1f) /
                                    intrinsics.sum().coerceAtLeast(1f)
                                intrinsics.map { it * k }
                            } else {
                                intrinsics.map { it + extraEach }
                            }
                            val widths = widthsPx.map { it.toDp() }
                            val offsets = buildList {
                                var x = 0f
                                widthsPx.forEach { w ->
                                    add(x.toDp())
                                    x += w + gapPx
                                }
                            }
                            Triple(scale, widths, offsets)
                        }
                    }
                    val platScale = layout.first
                    val slotWidths = layout.second
                    val slotOffsets = layout.third
                    val platFontSize = platBase * platScale
                    val platIconSize = with(platDensity) { (platFontSize * 1.38f).toDp() }
                    val platIconGap = with(platDensity) { (platFontSize * 0.40f).toDp() }
                    val sliderOffsetState = animateDpAsState(
                        targetValue = slotOffsets.getOrElse(selectedPlatformIdx) { DesignTokens.Layout.space2xsDp * 0f },
                        animationSpec = spring(dampingRatio = 0.80f, stiffness = 460f),
                        label = "ChartPlatformSliderOffset",
                    )
                    val sliderWidthState = animateDpAsState(
                        targetValue = slotWidths.getOrElse(selectedPlatformIdx) { maxWidth / platforms.size.coerceAtLeast(1) },
                        animationSpec = spring(dampingRatio = 0.80f, stiffness = 460f),
                        label = "ChartPlatformSliderWidth",
                    )
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(sliderOffsetState.value.roundToPx(), 0) }
                            .width(sliderWidthState.value)
                            .fillMaxHeight()
                            .shadow(
                                elevation = if (palette.isDark) DesignTokens.Layout.spaceXsDp else DesignTokens.Layout.folderBarDp,
                                shape = platPillShape,
                                ambientColor = Color.Black.copy(alpha = if (palette.isDark) 0.30f else 0.09f),
                                spotColor = Color.Black.copy(alpha = if (palette.isDark) 0.36f else 0.12f),
                            )
                            .clip(platPillShape)
                            .background(thumbBrush)
                            .border(
                                DesignTokens.Glass.borderWidth * 0.7f,
                                if (palette.isDark) Color.White.copy(alpha = 0.22f) else Color.White,
                                platPillShape,
                            ),
                    )
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(platGap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        platforms.forEachIndexed { idx, spec ->
                            val selected = spec.key == activePlatform.key
                            val labelColor by animateColorAsState(
                                targetValue = if (selected) palette.inkBright else palette.ink2,
                                animationSpec = tween(180),
                                label = "ChartPlatText",
                            )
                            Row(
                                modifier = Modifier
                                    .width(slotWidths[idx])
                                    .fillMaxHeight()
                                    .clip(platPillShape)
                                    .clickable {
                                        selectedPlatformKey = spec.key
                                        selectedKey = ""
                                        selectedBoardIdx = 0
                                        onlyLibrary = false
                                        savedNotice = null
                                        boardError = null
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Image(
                                    painter = painterResource(id = spec.drawableRes),
                                    contentDescription = spec.name,
                                    contentScale = ContentScale.Crop,
                                    colorFilter = if (selected) null else dimIconFilter,
                                    alpha = if (selected) 1f else 0.68f,
                                    modifier = Modifier
                                        .size(platIconSize)
                                        .clip(RoundedCornerShape(DesignTokens.Layout.sheetHandleHeightDp)),
                                )
                                Spacer(Modifier.width(platIconGap))
                                Text(
                                    text = spec.name,
                                    color = labelColor,
                                    fontSize = platFontSize,
                                    fontWeight = if (selected) FontWeight(560) else FontWeight.Normal,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Clip,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(DesignTokens.Layout.spaceXlDp))

            // 2. 榜单 Tab `.bd-charts`
            ChartTabs(
                boards = boards,
                hits = boards.map { board ->
                    board.summary?.library
                        ?: board.items.count { it.state != "missing" && (it.state == "library" || it.track.id in libraryTrackIds || it.track.sourceKey == "library") }
                },
                selectedIdx = boardIndex,
                onSelect = { idx ->
                    if (boardIndex == idx && boardError != null) retryTick++
                    selectedKey = boards.getOrNull(idx)?.key.orEmpty()
                    selectedBoardIdx = idx
                    onlyLibrary = false
                    savedNotice = null
                    boardError = null
                },
            )

            if (activeBoard != null) {
                Spacer(Modifier.height(DesignTokens.Layout.space2xlDp))

                // 3. 统计数字行 `.bd-stats`（大数字在上，标签在下）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space4xlDp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BoardStatItem(label = "在榜", value = totalCount.toString(), valueColor = palette.ink2)
                    BoardStatItem(label = "曲库有", value = libraryHitCount.toString(), valueColor = palette.stone)
                    if (directOnlineCount > 0) {
                        BoardStatItem(label = "平台有", value = directOnlineCount.toString(), valueColor = palette.ink2)
                    }
                    if (byNameCount > 0) {
                        BoardStatItem(label = "按歌名找", value = byNameCount.toString(), valueColor = palette.ink2)
                    }
                    if (missingCount > 0) {
                        BoardStatItem(label = "放不了", value = missingCount.toString(), valueColor = palette.ink3)
                    }
                }

                Spacer(Modifier.height(DesignTokens.Layout.spaceXlDp))

                // 4. 主操作按钮行 `.bd-acts`（严格对齐 app.css .btn border-radius: 6px 圆角方块）
                val btnShape = RoundedCornerShape(6.dp)
                val deadCount = remember(activeBoard) { activeBoard.items.count { !it.why.isNullOrBlank() } }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                ) {
                    val playLabel = when {
                        onlyLibrary -> "播放这 ${playableVisible.size} 首"
                        playableVisible.size < totalCount -> "播放 ${playableVisible.size} 首"
                        else -> "播放全榜 ${playableVisible.size} 首"
                    }
                    // 一首能放的都没有时不摆播放键，同网页
                    if (playableVisible.isNotEmpty()) Row(
                        modifier = Modifier
                            .heightIn(min = DesignTokens.Layout.nowBarCoverSizeDp)
                            .clip(btnShape)
                            .background(palette.ink)
                            .clickable {
                                val tracks = playableTracks
                                if (tracks.isNotEmpty()) {
                                    app?.playbackController?.playQueue(tracks, 0) ?: onPlayTrack(tracks.first())
                                }
                            }
                            .padding(horizontal = DesignTokens.Layout.space3xlDp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TfVectorIcon(
                            icon = TfIcon.Play,
                            tint = palette.bg,
                            size = DesignTokens.Layout.folderGlyphDp,
                        )
                        Spacer(Modifier.width(DesignTokens.Layout.spaceLgDp))
                        Text(
                            text = playLabel,
                            color = palette.bg,
                            fontSize = DesignTokens.TypeSize.folderNote,
                            fontWeight = FontWeight(520),
                            maxLines = 1,
                        )
                    }

                    // 选中的设备在随机放时才摆：照榜上的名次从头放，同网页
                    if (shuffling && playableVisible.isNotEmpty()) PwaButton(
                        text = "按名次",
                        kind = PwaBtnKind.Quiet,
                        small = true,
                        minHeight = DesignTokens.Layout.nowBarCoverSizeDp,
                        onClick = { app?.playbackController?.playInOrder(playableTracks) },
                    )

                    if (!onlyLibrary) {
                        AcquireAll(
                            playableVisible.filter { it.state == "online" && it.why.isNullOrBlank() }.map { it.track },
                            minHeight = DesignTokens.Layout.nowBarCoverSizeDp,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .heightIn(min = DesignTokens.Layout.nowBarCoverSizeDp)
                            .clip(btnShape)
                            .border(DesignTokens.Glass.borderWidth, palette.ink.copy(alpha = 0.22f), btnShape)
                            .alpha(if (saving) 0.42f else 1f)
                            .clickable(enabled = !saving) {
                                if (saving || !active) return@clickable
                                savedList = null
                                savedNotice = null
                                saving = true
                                val platform = selectedPlatformKey
                                scope.launch {
                                    try {
                                        playbackResult {
                                            checkNotNull(app) { "未能连接榜单，无法保存" }
                                            if (isLive && session != null && activeBoard.key.isNotBlank()) {
                                                val res = session.request("POST", "/api/charts/$platform/${activeBoard.key}/save")
                                                val row = res.optJSONObject("list") ?: res
                                                check(row.optString("guid").isNotBlank() || row.optString("id").isNotBlank()) { "没有收到新歌单" }
                                                val created = com.trackferry.nativeapp.network.ClientApiService.parsePlaylistObject(row, app.activeBaseUrl())
                                                app.networkRepository.invalidatePlaylistTracks(setOf(created.guid, created.id))
                                                created to res.optInt("added", activeBoard.items.size)
                                            } else {
                                                check(app.switchingRepository.isSandboxMode()) { "未能连接榜单，无法保存" }
                                                val repo = app.repository
                                                val created = repo.createPlaylist("${activeBoard.platform}·${activeBoard.boardName}", "")
                                                activeBoard.items.forEach { repo.addTrackToPlaylist(created.id, it.track.id) }
                                                created to activeBoard.items.size
                                            }
                                        }.onSuccess { (created, added) ->
                                            val message = "存好了：歌单“${created.name}”，$added 首"
                                            savedList = message to created
                                            savedNotice = message
                                            if (isLive) app?.networkRepository?.refreshPlaylists()
                                        }.onFailure { savedNotice = it.message ?: "保存歌单失败" }
                                    } finally { saving = false }
                                }
                            }
                            .padding(horizontal = DesignTokens.Layout.space3xlDp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (saving) "正在存…" else "存成歌单",
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.folderNote,
                            fontWeight = FontWeight(520),
                            maxLines = 1,
                        )
                    }
                }

                // 5. 更新时间与平台说明 `.bd-when`
                val canExport = isLive && app != null && !LocalListening.current &&
                    activeBoard.key.isNotBlank() && libraryHitCount < totalCount
                ChartWhen(
                    text = listOf(activeBoard.platform, activeBoard.updatedLabel).filter { it.isNotBlank() }.joinToString(" · "),
                    link = if (canExport) "导出曲库没有的" else null,
                    onLink = {
                        val id = URLEncoder.encode("chart:$selectedPlatformKey:${activeBoard.key}", "UTF-8").replace("+", "%20")
                        saveCsv("${activeBoard.boardName}-缺歌.csv") {
                            AdminApiHelper.requestBytes(app, "GET", "/api/lists/$id/missing.csv").getOrThrow()
                        }
                    },
                )
                activeBoard.about?.let {
                    Spacer(Modifier.height(DesignTokens.Layout.spaceSmDp))
                    ListAboutBlock(it)
                }
                if (!activePlatform.playsDirectly) {
                    ChartWhen("QQ 音乐的歌这里放不了：曲库没有的，按歌名到开着的平台上找。")
                }
                if (deadCount > 0) {
                    ChartWhen("$deadCount 首刚试过放不了（多是会员歌，别家也没有），放的时候自动跳过，半天后再试；点一下去搜别的版本。")
                }
                if (missingCount > deadCount) {
                    ChartWhen("${missingCount - deadCount} 首在开着的音源上都没找到，放的时候跳过；点一下去搜。")
                }

                if (loadingBoard && activeBoard.items.isEmpty() && boardError.isNullOrBlank()) {
                    LoadingState(title = "正在读取榜单…")
                } else if (!savedNotice.isNullOrBlank() || !boardError.isNullOrBlank() || loadingBoard) {
                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                    val noticeText = when {
                        !boardError.isNullOrBlank() -> boardError.orEmpty()
                        else -> savedNotice.orEmpty()
                    }
                    if (noticeText.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                                .background(palette.stone.copy(alpha = 0.14f))
                                .border(
                                    DesignTokens.Glass.borderWidth * 0.7f,
                                    palette.stone.copy(alpha = 0.35f),
                                    RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp),
                                )
                                .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp, vertical = DesignTokens.Layout.trackCoverRadiusDp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        ) {
                            Text(
                                text = noticeText,
                                color = if (!boardError.isNullOrBlank()) palette.bad else palette.stoneSoft,
                                fontSize = DesignTokens.TypeSize.micro,
                                modifier = Modifier.weight(1f),
                            )
                            if (boardError.isNullOrBlank()) savedList?.takeIf { it.first == noticeText }?.let { (_, created) ->
                                PwaButton(text = "去看看", small = true, onClick = { onOpenPlaylist(created) })
                            }
                            if (!boardError.isNullOrBlank()) {
                                PwaButton(
                                    text = "重试",
                                    kind = PwaBtnKind.Default,
                                    small = true,
                                    onClick = {
                                        boardError = null
                                        retryTick++
                                    },
                                )
                            }
                            TfVectorIcon(
                                icon = TfIcon.Close,
                                tint = palette.ink3,
                                size = DesignTokens.Layout.dockBottomMarginDp,
                                modifier = Modifier.clickable {
                                    savedNotice = null
                                    boardError = null
                                },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(DesignTokens.Layout.spaceLgDp))

                // 6. 纯文字底划线过滤 Tab `.bd-filter`（「全榜」/「只看曲库有的」）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space4xlDp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChartUnderlineFilterTab(
                        label = "全榜",
                        selected = !onlyLibrary,
                        onClick = { onlyLibrary = false },
                    )
                    ChartUnderlineFilterTab(
                        label = "只看曲库有的",
                        selected = onlyLibrary,
                        onClick = { onlyLibrary = true },
                    )
                }

                Spacer(Modifier.height(DesignTokens.Layout.space2xlDp))

                // `.bd-list` 顶部分割线
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DesignTokens.Glass.borderWidth * 0.7f)
                        .background(palette.line),
                )
            } else {
                Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                when {
                    loadingBoard -> LoadingState(title = "正在读取榜单…")
                    !boardError.isNullOrBlank() -> Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                            .background(palette.stone.copy(alpha = 0.10f))
                            .border(
                                DesignTokens.Glass.borderWidth * 0.7f,
                                palette.stone.copy(alpha = 0.30f),
                                RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp),
                            )
                            .padding(DesignTokens.Layout.gutterDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        horizontalAlignment = Alignment.Start,
                    ) {
                        Text(
                            text = boardError.orEmpty(),
                            color = palette.bad,
                            fontSize = DesignTokens.TypeSize.caption,
                        )
                        PwaButton(
                            text = "重试",
                            kind = PwaBtnKind.Default,
                            small = true,
                            onClick = {
                                boardError = null
                                retryTick++
                            },
                        )
                    }
                    isLive -> Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = DesignTokens.Layout.gutterDp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "暂无榜单数据。",
                            color = palette.ink3,
                            fontSize = DesignTokens.TypeSize.body,
                        )
                        PwaButton(
                            text = "重试",
                            kind = PwaBtnKind.Default,
                            small = true,
                            onClick = { retryTick++ },
                        )
                    }
                }
            }
                }
            }

            if (activeBoard != null) {
                if (visibleItems.isEmpty()) {
                    item(key = "charts_empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = DesignTokens.Layout.dockHeightDp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (onlyLibrary) "这张榜上的歌，曲库里一首都还没有。" else "没有。",
                                color = palette.ink3,
                                fontSize = DesignTokens.TypeSize.body,
                            )
                        }
                    }
                } else {
                    keyedItemsIndexed(
                        items = visibleItems,
                        key = { _, it -> "${activeBoard.platform}_${activeBoard.boardName}_${it.rank}" },
                        contentType = { _, _ -> "chart_row" },
                    ) { idx, item ->
                                val isPlaying = item.track.id == currentTrackId
                                val isMissing = item.state == "missing" || item.track.sourceKey == "missing"
                                val inLibrary = !isMissing && (item.state == "library" || item.track.id in libraryTrackIds || item.track.sourceKey == "library")
                                val rankText = item.rank.toString().padStart(2, '0')
                                val rowKey = "${item.rank}:${item.track.id}"
                                val isFailed = !item.why.isNullOrBlank() || rowPlayback.failed(rowKey)
                                val faded = if (isMissing || isFailed) 0.4f else 1f
                                val searchText = listOf(item.track.title, item.track.artist).filter { it.isNotBlank() }.joinToString(" ")
                                val rankColor = when {
                                    inLibrary -> palette.stone
                                    item.rank <= 3 -> palette.inkBright
                                    else -> palette.ink3
                                }
                                val titleSize = when (item.rank) {
                                    1 -> DesignTokens.TypeSize.sheetTitle
                                    2, 3 -> DesignTokens.TypeSize.bodyLarge
                                    else -> DesignTokens.TypeSize.pickTitle
                                }
                                val titleWeight = when (item.rank) {
                                    1 -> FontWeight(700)
                                    2 -> FontWeight(680)
                                    3 -> FontWeight(660)
                                    else -> FontWeight(560)
                                }

                                val start: () -> Unit = {
                                    if (isMissing) onSearchTrack?.invoke(searchText)
                                    else {
                                        val at = playableVisible.indexOfFirst { it === item }
                                        if (at >= 0) rowPlayback.play(rowKey, item.track.id) {
                                            app?.playbackController?.playQueue(playableTracks, at) ?: onPlayTrack(item.track)
                                        }
                                    }
                                }
                                val menu: () -> Unit = {
                                    val song = if (isMissing) item.track.copy(sourceKey = "missing", streamUrl = null) else item.track
                                    if (actions != null) actions.openEntryMenu(song, start, null, null)
                                    else if (!isMissing) onEnqueueNext(song)
                                }
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .combinedClickable(onClick = start, onLongClick = menu)
                                            .padding(vertical = DesignTokens.Layout.folderIndentDp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        // 保留实际名次的宽度，三位数和大字号下切到等待也不推挤封面。
                                        val waiting = rowPlayback.waiting == rowKey
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = rankText,
                                                color = if (waiting) Color.Transparent else rankColor,
                                                style = TextStyle(
                                                    fontSize = if (item.rank <= 3) DesignTokens.TypeSize.body else DesignTokens.TypeSize.caption,
                                                    fontFeatureSettings = "tnum",
                                                ),
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.widthIn(min = DesignTokens.Layout.space5xlDp),
                                            )
                                            if (waiting) PlaybackSpinner()
                                        }
                                        Spacer(Modifier.width(DesignTokens.Layout.spaceLgDp))
                                        Box(Modifier.alpha(faded), contentAlignment = Alignment.Center) {
                                            CoverArtwork(
                                                artwork = item.track.artwork,
                                                size = DesignTokens.Layout.chipHeightDp,
                                                cornerRadius = DesignTokens.Layout.dockCapsulePaddingDp,
                                                coverUrl = item.track.coverUrl,
                                            )
                                            if (isPlaying) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(DesignTokens.Layout.chipHeightDp)
                                                        .clip(RoundedCornerShape(DesignTokens.Layout.dockCapsulePaddingDp))
                                                        .background(Color.Black.copy(alpha = 0.44f)),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    PlayingEqBars(color = Color.White, barWidth = 2.5.dp, maxHeight = 14.dp)
                                                }
                                            }
                                        }
                                        Spacer(Modifier.width(DesignTokens.Layout.spaceLgDp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.track.title,
                                                color = if (isPlaying) palette.stone else palette.inkBright,
                                                fontSize = titleSize,
                                                lineHeight = titleSize * 1.4f,
                                                fontWeight = titleWeight,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.alpha(faded),
                                            )
                                            Text(
                                                text = item.track.artist.ifBlank { "没有歌手信息" },
                                                color = palette.ink2,
                                                fontSize = DesignTokens.TypeSize.folderBody,
                                                lineHeight = DesignTokens.TypeSize.folderBody * 1.6f,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Spacer(Modifier.width(DesignTokens.Layout.spaceLgDp))
                                        // 移动端来源状态：曲库琥珀金胶囊、「没找到」/「放不了」、在线歌留平台小图标
                                        if (isMissing || isFailed) {
                                            Text(
                                                text = if (isFailed) "放不了" else "没找到",
                                                color = palette.ink.copy(alpha = 0.4f),
                                                fontSize = DesignTokens.TypeSize.micro,
                                                maxLines = 1,
                                            )
                                        } else if (inLibrary) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(palette.stone.copy(alpha = 0.12f))
                                                    .padding(horizontal = DesignTokens.Layout.folderTagRadiusDp, vertical = DesignTokens.Layout.hairlineDp),
                                            ) {
                                                Text(
                                                    text = "曲库",
                                                    color = palette.stone,
                                                    fontSize = DesignTokens.TypeSize.micro,
                                                    fontWeight = FontWeight(560),
                                                )
                                            }
                                        } else if (item.track.byName) {
                                            Text("按歌名找", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro, maxLines = 1)
                                        } else {
                                            PlatformDrawableIcon(
                                                platformKeyOrName = item.track.sourceKey.ifBlank { activeBoard.platform },
                                                origin = item.track.origin.ifBlank { null },
                                                size = DesignTokens.Layout.space3xlDp,
                                            )
                                        }
                                        Spacer(Modifier.width(DesignTokens.Layout.spaceLgDp))
                                        Box(
                                            modifier = Modifier
                                                .offset(x = DesignTokens.Layout.spaceSmDp)
                                                .size(DesignTokens.Layout.nowBarCoverSizeDp)
                                                .clip(CircleShape)
                                                .iconButton("${item.track.title}，更多操作", onClick = menu),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            TfVectorIcon(icon = TfIcon.MoreDots, tint = palette.ink3, size = DesignTokens.Layout.deviceIconDp)
                                        }
                                    }
                                    if (idx < visibleItems.lastIndex) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(DesignTokens.Layout.hairlineDp)
                                                .background(palette.ink.copy(alpha = 0.07f)),
                                        )
                                    }
                                }
                            }
                }
            }
        }
    }
}

@Composable
private fun BoardStatItem(
    label: String,
    value: String,
    valueColor: Color,
) {
    val palette = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xsDp)) {
        Text(
            text = value,
            color = valueColor,
            style = TextStyle(
                fontSize = DesignTokens.TypeSize.versionNumber,
                lineHeight = DesignTokens.TypeSize.versionNumber * 1.1f,
                fontWeight = FontWeight(650),
                letterSpacing = DesignTokens.TypeSize.versionNumber * -0.02f,
                fontFeatureSettings = "tnum",
            ),
        )
        Text(
            text = label,
            color = palette.ink3,
            fontSize = DesignTokens.TypeSize.folderSmall,
            lineHeight = DesignTokens.TypeSize.folderSmall * 1.6f,
        )
    }
}

@Composable
private fun ChartUnderlineFilterTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val textColor by animateColorAsState(
        targetValue = if (selected) palette.inkBright else palette.ink2,
        animationSpec = tween(180),
        label = "BoardFilterText",
    )
    val line = palette.stone
    Text(
        text = label,
        color = textColor,
        fontSize = DesignTokens.TypeSize.folderNote,
        lineHeight = DesignTokens.TypeSize.folderNote * 1.6f,
        modifier = Modifier
            .clickable(onClick = onClick)
            .drawBehind {
                if (!selected) return@drawBehind
                val h = DesignTokens.Layout.space2xsDp.toPx()
                drawRect(line, topLeft = Offset(0f, size.height), size = Size(size.width, h))
            }
            .padding(vertical = DesignTokens.Layout.space2xsDp),
    )
}

/** 榜单说明的一行小字；[link] 是接在后面、带下划线的可点文字。 */
@Composable
private fun ChartWhen(text: String, link: String? = null, onLink: () -> Unit = {}) {
    val palette = LocalPalette.current
    Text(
        text = buildAnnotatedString {
            append(text)
            if (link != null) {
                append(" · ")
                withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) { append(link) }
            }
        },
        color = palette.ink3,
        fontSize = DesignTokens.TypeSize.micro,
        lineHeight = DesignTokens.TypeSize.micro * 1.6f,
        modifier = Modifier
            .padding(top = DesignTokens.Layout.spaceMdDp)
            .then(if (link != null) Modifier.clickable(onClickLabel = link, onClick = onLink) else Modifier),
    )
}

private fun updatedText(ms: Long): String = agoText(ms, days = false).let { if (it.isBlank()) "" else "${it}更新" }

/** 网页 `fit.ts` 的下限：再小就不缩了，改成左右滑。 */
private const val TAB_MIN_SCALE = 0.72f

/** 榜单标签：靠左依次排开，一行放不下时整行按比例缩小，同网页 `.bd-charts` 和 `fit.ts`。 */
@Composable
private fun ChartTabs(boards: List<ChartBoard>, hits: List<Int>, selectedIdx: Int, onSelect: (Int) -> Unit) {
    if (boards.isEmpty()) return
    val palette = LocalPalette.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val out = DesignTokens.Layout.spaceMdDp
    val gap = DesignTokens.Layout.space2xsDp
    val base = DesignTokens.TypeSize.sheetTitle
    val badgeStyle = TextStyle(
        fontSize = DesignTokens.TypeSize.folderMicro,
        lineHeight = DesignTokens.TypeSize.folderMicro * 1.6f,
        fontWeight = FontWeight(520),
        fontFeatureSettings = "tnum",
    )
    fun tabStyle(scale: Float) = TextStyle(
        fontSize = base * scale,
        lineHeight = base * scale * 1.2f,
        fontWeight = FontWeight(650),
        letterSpacing = base * scale * -0.02f,
    )
    // 左右各探出 8，首个标签的字才和正文左边对齐
    BoxWithConstraints(
        Modifier.fillMaxWidth().layout { measurable, constraints ->
            val extra = out.roundToPx() * 2
            val placed = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + extra, maxWidth = constraints.maxWidth + extra))
            layout(constraints.maxWidth, placed.height) { placed.place(-extra / 2, 0) }
        },
    ) {
        val room = constraints.maxWidth.toFloat()
        val names = boards.map { it.boardName }
        val scale = remember(names, hits, room, density) {
            with(density) {
                // 徽章和间距不跟着缩，只有字和按字号算的边距会缩；二分找放得下的最大比例，同网页 fit.ts
                val fixed = hits.filter { it > 0 }.sumOf {
                    (measurer.measure(it.toString(), badgeStyle, maxLines = 1).size.width +
                        DesignTokens.Layout.spaceMdDp.toPx() + DesignTokens.Layout.spaceXlDp.toPx()).toDouble()
                }.toFloat() + gap.toPx() * (boards.size - 1).coerceAtLeast(0)
                fun totalAt(s: Float): Float = fixed + names.sumOf {
                    (measurer.measure(it, tabStyle(s), maxLines = 1).size.width + (base * s).toPx() * 0.84f).toDouble()
                }.toFloat()
                if (totalAt(1f) <= room + 1f) {
                    1f
                } else {
                    var lo = TAB_MIN_SCALE
                    var hi = 1f
                    if (totalAt(lo) <= room + 1f) {
                        repeat(10) {
                            val mid = (lo + hi) * 0.5f
                            if (totalAt(mid) > room + 1f) hi = mid else lo = mid
                        }
                    }
                    lo
                }
            }
        }
        val style = tabStyle(scale)
        val sidePad = with(density) { (base * scale * 0.42f).toDp() }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            boards.forEachIndexed { idx, board ->
                val selected = idx == selectedIdx
                val tabColor by animateColorAsState(
                    targetValue = if (selected) palette.inkBright else palette.ink2,
                    animationSpec = tween(200),
                    label = "ChartTabColor",
                )
                val shown = animateFloatAsState(
                    targetValue = if (selected) 1f else 0f,
                    animationSpec = spring(dampingRatio = 1f, stiffness = 440f),
                    label = "ChartTabLine",
                )
                val line = palette.stone
                Row(
                    modifier = Modifier
                        .heightIn(min = DesignTokens.Layout.chipHeightDp)
                        .clip(RoundedCornerShape(DesignTokens.Layout.spaceXlDp))
                        .clickable { onSelect(idx) }
                        .drawBehind {
                            if (shown.value <= 0f) return@drawBehind
                            val inset = DesignTokens.Layout.spaceMdDp.toPx()
                            val h = DesignTokens.Layout.folderBarDp.toPx()
                            drawRoundRect(
                                color = line,
                                topLeft = Offset(inset, size.height - DesignTokens.Layout.spaceXsDp.toPx() - h),
                                size = Size((size.width - inset * 2).coerceAtLeast(0f) * shown.value, h),
                                cornerRadius = CornerRadius(h / 2),
                            )
                        }
                        .padding(
                            start = sidePad,
                            end = sidePad,
                            top = DesignTokens.Layout.folderChipPadDp,
                            bottom = DesignTokens.Layout.folderPillRadiusDp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                ) {
                    Text(board.boardName, color = tabColor, style = style, maxLines = 1, softWrap = false)
                    val hit = hits.getOrElse(idx) { 0 }
                    if (hit > 0) {
                        Text(
                            text = hit.toString(),
                            color = if (selected) palette.stone else palette.ink2,
                            style = badgeStyle,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (selected) palette.stone.copy(alpha = 0.18f) else palette.ink.copy(alpha = 0.10f))
                                .padding(horizontal = DesignTokens.Layout.spaceSmDp),
                        )
                    }
                }
            }
        }
    }
}
