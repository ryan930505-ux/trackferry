package com.trackferry.nativeapp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trackferry.nativeapp.data.NetworkRepository
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.GlassBottomSheet
import com.trackferry.nativeapp.design.LiquidGlassSurface
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfSwitch
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.design.rememberIosFlingBehavior
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.network.FolderDetailPayload
import com.trackferry.nativeapp.network.FolderListeningPayload
import com.trackferry.nativeapp.core.ListRules
import com.trackferry.nativeapp.network.FolderNodePayload
import com.trackferry.nativeapp.network.FolderTreePayload
import com.trackferry.nativeapp.stage.CoverArtwork
import com.trackferry.nativeapp.stage.formatDuration
import kotlinx.coroutines.launch

private val FolderFallbackArt = ArtworkPalette(DesignTokens.FolderArt.fallbackTop, DesignTokens.FolderArt.fallbackBottom, DesignTokens.FolderArt.fallbackAccent, styleId = 0)

@Composable
internal fun FolderGlyphIcon(
    tint: Color,
    size: Dp = DesignTokens.Layout.folderPanelRadiusDp,
    open: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.minDimension / 20f
        val stroke = Stroke(width = DesignTokens.Layout.folderGlyphStrokeBoldDp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p = Path().apply {
            if (open) {
                moveTo(2.5f * s, 6f * s)
                lineTo(4f * s, 4.5f * s)
                lineTo(7.8f * s, 4.5f * s)
                lineTo(9.5f * s, 6.3f * s)
                lineTo(16.5f * s, 6.3f * s)
                lineTo(16.5f * s, 9f * s)
                moveTo(4.6f * s, 9f * s)
                lineTo(17.8f * s, 9f * s)
                lineTo(16f * s, 15.8f * s)
                lineTo(3.2f * s, 15.8f * s)
                close()
            } else {
                moveTo(2.5f * s, 5.5f * s)
                lineTo(4f * s, 4f * s)
                lineTo(7.8f * s, 4f * s)
                lineTo(9.6f * s, 6f * s)
                lineTo(16.2f * s, 6f * s)
                lineTo(17.5f * s, 7.3f * s)
                lineTo(17.5f * s, 15f * s)
                lineTo(16.2f * s, 16.3f * s)
                lineTo(3.8f * s, 16.3f * s)
                lineTo(2.5f * s, 15f * s)
                close()
            }
        }
        drawPath(p, color = tint, style = stroke)
    }
}

@Composable
private fun FolderSleeveArtwork(
    node: FolderNodePayload,
    pocketRadius: Dp,
    modifier: Modifier = Modifier,
    withSleeve: Boolean = true,
) {
    val palette = LocalPalette.current
    val previews = remember(node.previewCoverUrls) { node.previewCoverUrls.filter { it.isNotBlank() } }
    val isStack = previews.size >= 2
    val showCollage = node.directTracks == 0 && previews.size >= 2
    val hasSingleVinyl = !isStack && !node.coverUrl.isNullOrBlank()

    if (!withSleeve) {
        BoxWithConstraints(
            modifier = modifier
                .aspectRatio(1f)
                .clip(RoundedCornerShape(pocketRadius))
                .background(palette.ink.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            FolderArtContent(
                node = node,
                previews = previews,
                showCollage = showCollage,
                side = maxWidth,
                cornerRadius = pocketRadius,
            )
        }
        return
    }

    BoxWithConstraints(
        modifier = modifier.aspectRatio(100f / 110f),
    ) {
        val w = maxWidth
        val h = maxHeight

        // 形态 A：多图合集 —— 顶部两层真实立体叠层唱片
        if (isStack) {
            val back2 = previews[2 % previews.size]
            val back1 = previews[1]
            val layer2W = w * 0.76f
            val layer1W = w * 0.88f

            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .size(layer2W)
                    .clip(RoundedCornerShape((pocketRadius - DesignTokens.Layout.folderBarDp).coerceAtLeast(DesignTokens.Layout.spaceSmDp)))
                    .alpha(0.68f),
            ) {
                CoverArtwork(artwork = FolderFallbackArt, size = layer2W, cornerRadius = 0.dp, coverUrl = back2, modifier = Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.24f)))
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = h * 0.045f)
                    .size(layer1W)
                    .clip(RoundedCornerShape((pocketRadius - DesignTokens.Layout.hairlineDp).coerceAtLeast(DesignTokens.Layout.spaceMdDp)))
                    .border(
                        width = DesignTokens.Layout.folderStrokeDp,
                        color = Color.White.copy(alpha = if (palette.isDark) 0.20f else 0.65f),
                        shape = RoundedCornerShape((pocketRadius - DesignTokens.Layout.hairlineDp).coerceAtLeast(DesignTokens.Layout.spaceMdDp)),
                    ),
            ) {
                CoverArtwork(artwork = FolderFallbackArt, size = layer1W, cornerRadius = 0.dp, coverUrl = back1, modifier = Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.14f)))
            }
        } else if (hasSingleVinyl) {
            // 形态 B：单图目录 —— 丝绸光泽黑胶唱片顶弧微露
            val discSize = w * 0.82f
            val labelTint = palette.stone
            Canvas(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = h * 0.015f)
                    .size(discSize),
            ) {
                val r = size.minDimension / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                drawCircle(
                    brush = Brush.sweepGradient(
                        0.00f to DesignTokens.FolderArt.metal0,
                        0.10f to DesignTokens.FolderArt.metal1,
                        0.22f to DesignTokens.FolderArt.metal2,
                        0.38f to DesignTokens.FolderArt.metal3,
                        0.52f to DesignTokens.FolderArt.metal4,
                        0.66f to DesignTokens.FolderArt.metal5,
                        0.84f to DesignTokens.FolderArt.metal6,
                        1.00f to DesignTokens.FolderArt.metal0,
                        center = center,
                    ),
                    radius = r,
                    center = center,
                )
                for (step in 1..6) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.055f),
                        radius = r * (0.44f + step * 0.085f),
                        center = center,
                        style = Stroke(width = DesignTokens.Layout.folderLineThinDp.toPx()),
                    )
                }
                drawCircle(
                    color = labelTint.copy(alpha = 0.85f),
                    radius = r * 0.34f,
                    center = center,
                )
                drawCircle(
                    color = DesignTokens.FolderArt.plate,
                    radius = r * 0.09f,
                    center = center,
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.22f),
                    radius = r - DesignTokens.Layout.folderDividerDp.toPx(),
                    center = center,
                    style = Stroke(width = DesignTokens.Glass.borderWidth.toPx()),
                )
            }
        }

        val pocketShape = RoundedCornerShape(pocketRadius)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(pocketShape)
                .background(palette.ink.copy(alpha = 0.08f))
                .border(
                    width = DesignTokens.Layout.folderStrokeDp,
                    color = Color.White.copy(alpha = if (palette.isDark) 0.18f else 0.65f),
                    shape = pocketShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            FolderArtContent(
                node = node,
                previews = previews,
                showCollage = showCollage,
                side = w,
                cornerRadius = pocketRadius,
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.White.copy(alpha = if (palette.isDark) 0.18f else 0.28f),
                            0.18f to Color.White.copy(alpha = 0.02f),
                            0.40f to Color.Transparent,
                        ),
                    ),
            )
        }
    }
}

@Composable
private fun FluidPlayCircleButton(
    onClick: () -> Unit,
    size: Dp = DesignTokens.Layout.folderGlyphLargeDp,
    darkGlass: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.89f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 560f),
        label = "fluidPlayScale",
    )
    val bgColor = if (darkGlass) DesignTokens.FolderArt.darkGlass else palette.ink.copy(alpha = 0.10f)
    val iconTint = if (darkGlass) Color.White else palette.inkBright
    Box(
        modifier = modifier
            .size(size)
            .scale(scale)
            .clip(CircleShape)
            .background(bgColor)
            .border(
                width = DesignTokens.Layout.folderStrokeDp,
                color = Color.White.copy(alpha = if (darkGlass) 0.26f else if (palette.isDark) 0.14f else 0.55f),
                shape = CircleShape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = if (darkGlass) 0.22f else 0.14f),
                        0.45f to Color.Transparent,
                    ),
                ),
        )
        TfVectorIcon(icon = TfIcon.Play, tint = iconTint, size = size * 0.48f)
    }
}

@Composable
private fun FolderArtContent(
    node: FolderNodePayload,
    previews: List<String>,
    showCollage: Boolean,
    side: Dp,
    cornerRadius: Dp,
) {
    val palette = LocalPalette.current
    if (showCollage) {
        val tiles = List(4) { idx -> previews[idx % previews.size] }
        val gap = DesignTokens.Layout.folderArtGapDp
        val tileSize = (side - gap) / 2
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
            Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                CoverArtwork(artwork = FolderFallbackArt, size = tileSize, cornerRadius = 0.dp, coverUrl = tiles[0], modifier = Modifier.weight(1f).fillMaxHeight())
                CoverArtwork(artwork = FolderFallbackArt, size = tileSize, cornerRadius = 0.dp, coverUrl = tiles[1], modifier = Modifier.weight(1f).fillMaxHeight())
            }
            Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                CoverArtwork(artwork = FolderFallbackArt, size = tileSize, cornerRadius = 0.dp, coverUrl = tiles[2], modifier = Modifier.weight(1f).fillMaxHeight())
                CoverArtwork(artwork = FolderFallbackArt, size = tileSize, cornerRadius = 0.dp, coverUrl = tiles[3], modifier = Modifier.weight(1f).fillMaxHeight())
            }
        }
    } else if (!node.coverUrl.isNullOrBlank()) {
        CoverArtwork(
            artwork = FolderFallbackArt,
            size = side,
            cornerRadius = cornerRadius,
            coverUrl = node.coverUrl,
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        FolderGlyphIcon(tint = palette.ink2, size = (side * 0.36f).coerceIn(DesignTokens.Layout.folderPanelRadiusDp, DesignTokens.Layout.folderSearchHeightDp), open = true)
    }
}

private data class FlatFolderTreeRow(
    val node: FolderNodePayload,
    val depth: Int,
    val hasChildren: Boolean,
    val expanded: Boolean,
    val onActivePath: Boolean,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FolderBrowseScreen(
    repository: NetworkRepository?,
    initialFolderId: String?,
    currentTrackId: String?,
    activeOutput: OutputTarget,
    onOpenOutputSheet: () -> Unit,
    onBack: () -> Unit,
    onPlayFolderQueue: (tracks: List<Track>, startIndex: Int, startFromMs: Long, listId: String?, ordered: Boolean) -> Unit,
    onOpenTrackMenu: (Track) -> Unit,
) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    var activeFolderId by remember(initialFolderId) { mutableStateOf(initialFolderId.orEmpty()) }
    var tree by remember { mutableStateOf<FolderTreePayload?>(null) }
    var detail by remember { mutableStateOf<FolderDetailPayload?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var childSort by remember { mutableStateOf("name") }
    var childGallery by remember { mutableStateOf(true) }
    var trackSort by remember { mutableStateOf("") }
    var trackFilter by remember { mutableStateOf("") }
    var rulesOpen by remember { mutableStateOf(false) }
    var policyBusy by remember { mutableStateOf(false) }
    var policyError by remember { mutableStateOf<String?>(null) }
    var treeSheetOpen by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var detailRevision by remember { mutableIntStateOf(0) }
    val favorites = remember(repository, activeFolderId) { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(repository, activeFolderId) {
        repository?.favoriteChanges?.collect { (id, enabled) -> favorites[id] = enabled }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    var playJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val navigateFolder: (String) -> Unit = { nextId ->
        playJob?.cancel()
        if (nextId != activeFolderId) {
            detail = null
            error = null
            loading = true
            policyError = null
            rulesOpen = false
        }
        activeFolderId = nextId
        trackFilter = ""
        trackSort = ""
        treeSheetOpen = false
    }

    // 系统返回键在子目录逐级返回上一级，弹窗开启时先关闭弹窗
    BackHandler(enabled = LocalTabActive.current) {
        when {
            treeSheetOpen -> treeSheetOpen = false
            !detail?.folder?.parentId.isNullOrBlank() -> navigateFolder(detail!!.folder.parentId)
            else -> onBack()
        }
    }

    LaunchedEffect(repository, revision) {
        if (repository == null) {
            loading = false
            error = "当前未连接到曲库服务"
            return@LaunchedEffect
        }
        repository.loadFoldersTree().onSuccess { loaded ->
            tree = loaded
            if (activeFolderId.isBlank() && loaded.rootId.isNotBlank()) {
                activeFolderId = loaded.rootId
            }
            error = null
        }.onFailure { err ->
            error = err.message ?: "无法读取目录树"
            loading = false
        }
    }

    LaunchedEffect(repository, tree, activeFolderId, childSort, trackSort, revision, detailRevision) {
        val t = tree ?: return@LaunchedEffect
        if (!t.enabled || !t.available) {
            loading = false
            return@LaunchedEffect
        }
        val target = activeFolderId.ifBlank { t.rootId.ifBlank { "root" } }
        loading = true
        repository?.loadFolderDetail(target, childSort, trackSort)?.onSuccess { loaded ->
            favorites.clear()
            detail = loaded
            error = null
            loading = false
        }?.onFailure { err ->
            detail = null
            error = err.message ?: "无法加载文件夹内容"
            loading = false
        }
    }

    fun updateListening(patch: (FolderListeningPayload) -> FolderListeningPayload) {
        val current = detail ?: return
        if (policyBusy || loading || repository == null) return
        policyBusy = true
        policyError = null
        scope.launch {
            try {
                val result = repository.setFolderListening(current.listId, patch(current.listening))
                if (detail?.listId != current.listId) return@launch
                result.onSuccess { saved ->
                    detail = detail?.copy(listening = saved, resume = detail?.resume?.takeIf { saved.remember })
                    if (saved.byTitle != current.listening.byTitle || saved.remember && !current.listening.remember) {
                        detailRevision++
                    }
                }.onFailure { policyError = it.message }
            } finally {
                policyBusy = false
            }
        }
    }

    fun playFolder(id: String, recursive: Boolean, resume: com.trackferry.nativeapp.network.FolderResumePayload? = null, restart: Boolean = false) {
        playJob?.cancel()
        val sort = if (id == activeFolderId) trackSort else ""
        playJob = scope.launch {
            val result = repository?.loadFolderDetail(id, sort = sort, recursive = recursive) ?: return@launch
            val queue = result.getOrElse {
                android.widget.Toast.makeText(context, it.message ?: "无法读取播放队列", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (queue.tracks.size > ListRules.MAX_QUEUE) {
                android.widget.Toast.makeText(context, "一次最多播放 20,000 首，请选择子目录或较小的歌单", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            val saved = if (restart) null else resume ?: queue.resume?.takeIf { queue.listening.remember && it.recursive == recursive }
            val index = queue.indexFor(saved)
            if (index !in queue.tracks.indices) {
                android.widget.Toast.makeText(context, "曲目已移走，请刷新文件夹", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            onPlayFolderQueue(queue.tracks, index, saved?.positionMs ?: 0L,
                queue.playbackId.ifBlank { queue.listId }, restart || queue.listening.ordered)
        }
    }

    val crumbs = detail?.breadcrumbs.orEmpty()
    val backLabel = if (!detail?.folder?.parentId.isNullOrBlank()) {
        crumbs.getOrNull(crumbs.size - 2)?.name?.ifBlank { "上一级" } ?: "上一级"
    } else {
        "曲库"
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DesignTokens.Layout.gutterDp, vertical = DesignTokens.Layout.spaceSmDp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LibraryBackLink(
                    label = backLabel,
                    onClick = {
                        val parent = detail?.folder?.parentId.orEmpty()
                        if (parent.isNotBlank()) navigateFolder(parent) else onBack()
                    },
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                ) {
                    if (tree?.available == true && tree?.enabled == true) {
                        LiquidGlassSurface(
                            shape = RoundedCornerShape(DesignTokens.Layout.folderToolbarRadiusDp),
                            elevation = 0.dp,
                            modifier = Modifier
                                .height(DesignTokens.Layout.folderToolbarHeightDp)
                                .clickable { treeSheetOpen = true },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .padding(horizontal = DesignTokens.Layout.spaceXlDp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
                            ) {
                                FolderGlyphIcon(tint = palette.ink2, size = DesignTokens.Layout.folderGlyphDp, open = true)
                                Text(
                                    text = "目录树",
                                    color = palette.inkBright,
                                    fontSize = DesignTokens.TypeSize.caption,
                                    fontWeight = FontWeight(520),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    OutputPillBadge(activeOutput = activeOutput, onClick = onOpenOutputSheet)
                }
            }

            if (crumbs.size > 1) {
                val crumbScroll = rememberScrollState()
                LaunchedEffect(detail?.folder?.id) {
                    crumbScroll.animateScrollTo(crumbScroll.maxValue)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(crumbScroll)
                        .padding(horizontal = DesignTokens.Layout.gutterDp, vertical = DesignTokens.Layout.space2xsDp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXsDp),
                ) {
                    crumbs.forEachIndexed { idx, crumb ->
                        if (idx > 0) {
                            TfVectorIcon(icon = TfIcon.ChevronRight, tint = palette.ink3, size = DesignTokens.Layout.spaceLgDp)
                        }
                        val isLast = idx == crumbs.lastIndex
                        Text(
                            text = crumb.name,
                            color = if (isLast) palette.inkBright else palette.ink2,
                            fontSize = DesignTokens.TypeSize.caption,
                            fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(DesignTokens.Layout.spaceMdDp))
                                .clickable(enabled = !isLast) { navigateFolder(crumb.id) }
                                .padding(horizontal = DesignTokens.Layout.folderChipPadDp, vertical = DesignTokens.Layout.spaceXsDp),
                        )
                    }
                }
            }

            val currentTree = tree
            if (currentTree != null && !currentTree.enabled) {
                Box(Modifier.fillMaxSize().padding(DesignTokens.Layout.folderEmptyPadDp), contentAlignment = Alignment.Center) {
                    Text("文件夹视图已在服务端设置中关闭。", color = palette.ink2, fontSize = DesignTokens.TypeSize.folderNote)
                }
                return@Column
            }
            if (currentTree != null && !currentTree.available) {
                Box(Modifier.fillMaxSize().padding(DesignTokens.Layout.folderEmptyPadDp), contentAlignment = Alignment.Center) {
                    Text("当前曲库暂无可用于构建目录树的路径信息，请重新同步曲库后重试。", color = palette.ink2, fontSize = DesignTokens.TypeSize.folderNote)
                }
                return@Column
            }

            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val isWide = maxWidth >= DesignTokens.Layout.folderWideDp
                Row(modifier = Modifier.fillMaxSize()) {
                    if (isWide && currentTree != null) {
                        LiquidGlassSurface(
                            shape = RoundedCornerShape(DesignTokens.Layout.folderPanelRadiusDp),
                            elevation = 0.dp,
                            modifier = Modifier
                                .width(DesignTokens.Layout.folderSideWidthDp)
                                .fillMaxHeight()
                                .padding(start = DesignTokens.Layout.gutterDp, bottom = DesignTokens.Layout.space3xlDp, top = DesignTokens.Layout.spaceXsDp),
                        ) {
                            FolderTreeList(
                                tree = currentTree,
                                activeId = activeFolderId,
                                onSelect = navigateFolder,
                            )
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        if (loading && detail == null) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = palette.stone, strokeWidth = DesignTokens.Layout.space2xsDp)
                            }
                        } else if (error != null && detail == null) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(DesignTokens.Layout.space6xlDp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                FolderGlyphIcon(tint = palette.ink2, size = DesignTokens.Layout.folderGlyphLargeDp, open = true)
                                Spacer(Modifier.height(DesignTokens.Layout.spaceXlDp))
                                Text(error!!, color = palette.inkBright, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(DesignTokens.Layout.space2xlDp))
                                Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp)) {
                                    FolderActionButton(
                                        label = "回到根目录",
                                        primary = true,
                                        onClick = { navigateFolder(currentTree?.rootId.orEmpty()) },
                                    )
                                    FolderActionButton(
                                        label = "重试",
                                        primary = false,
                                        onClick = { revision++ },
                                    )
                                }
                            }
                        } else if (detail != null) {
                            val d = detail!!
                            val folder = d.folder
                            val isPureCategory = folder.directTracks == 0 && folder.totalTracks > 0
                            val isMixed = folder.directTracks > 0 && folder.childCount > 0
                            val effSort = trackSort.ifBlank { if (d.listening.byTitle) "title" else "source" }
                            val filteredTracks = remember(d.tracks, trackFilter) {
                                val k = trackFilter.trim().lowercase()
                                if (k.isEmpty()) d.tracks
                                else d.tracks.filter { "${it.title} ${it.artist} ${it.album}".lowercase().contains(k) }
                            }
                            val bottomPad = contentBottomClearance(hasNowBar = currentTrackId != null)
                            val activeRuleBadges = remember(d.randomExcluded, d.inheritedFrom, d.listening) {
                                buildList {
                                    if (d.randomExcluded) add("不参与随机")
                                    else if (d.inheritedFrom != null) add("继承排除：${d.inheritedFrom.name}")
                                    if (d.listening.ordered) add("顺序播一次")
                                    if (d.listening.remember) add("记进度")
                                    if (d.listening.byTitle) add("按名称集数")
                                }
                            }
                            val galleryCols = if (isWide) 4 else 2

                            LazyColumn(
                                flingBehavior = rememberIosFlingBehavior(),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = DesignTokens.Layout.gutterDp,
                                    end = DesignTokens.Layout.gutterDp,
                                    top = DesignTokens.Layout.spaceSmDp,
                                    bottom = bottomPad,
                                ),
                                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXlDp),
                            ) {
                                // Hero 卡片（单层通透玻璃、一体化封套、左图右文零留白、去重无多余徽章）
                                item(key = "hero_${folder.id}") {
                                    LiquidGlassSurface(
                                        shape = RoundedCornerShape(DesignTokens.Layout.space4xlDp),
                                        elevation = 0.dp,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(DesignTokens.Layout.space3xlDp),
                                            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xlDp),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xlDp),
                                            ) {
                                                FolderSleeveArtwork(
                                                    node = folder,
                                                    pocketRadius = DesignTokens.Layout.folderPillRadiusDp,
                                                    modifier = Modifier.width(DesignTokens.Layout.folderCardWidthDp),
                                                )
                                                Column(
                                                    modifier = Modifier.weight(1f),
                                                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXsDp),
                                                ) {
                                                    if (folder.sourceName.isNotBlank() && folder.sourceName != folder.name) {
                                                        Text(
                                                            text = folder.sourceName,
                                                            color = palette.ink2,
                                                            fontSize = DesignTokens.TypeSize.micro,
                                                            fontWeight = FontWeight.Medium,
                                                            maxLines = 1,
                                                        )
                                                    }
                                                    Text(
                                                        text = folder.name,
                                                        color = palette.inkBright,
                                                        fontSize = DesignTokens.TypeSize.folderHeading,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    val meta = buildList {
                                                        if (folder.childCount > 0) add("${folder.childCount} 个子目录")
                                                        if (folder.directTracks > 0) add("${folder.directTracks} 首本层歌曲")
                                                        if (folder.totalTracks > folder.directTracks) add("共 ${folder.totalTracks} 首")
                                                    }.joinToString(" · ")
                                                    if (meta.isNotBlank()) {
                                                        Text(meta, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption, maxLines = 1)
                                                    }
                                                    if (d.randomExcluded || d.inheritedFrom != null) {
                                                        Text(
                                                            text = if (d.randomExcluded) "不参与随机" else "继承排除：${d.inheritedFrom?.name}",
                                                            color = palette.stone,
                                                            fontSize = DesignTokens.TypeSize.micro,
                                                            fontWeight = FontWeight.Medium,
                                                            maxLines = 1,
                                                        )
                                                    }
                                                }
                                            }
                                            ListAboutBlock(d.about)

                                            FlowRow(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                                                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                                            ) {
                                                if (isPureCategory) {
                                                    FolderActionButton(
                                                        label = "播放全部（${folder.totalTracks} 首）",
                                                        primary = true,
                                                        withPlayIcon = true,
                                                        onClick = { playFolder(folder.id, true) },
                                                    )
                                                } else if (folder.directTracks > 0) {
                                                    FolderActionButton(
                                                        label = if (isMixed) "播放当前（${folder.directTracks} 首）" else "播放文件夹",
                                                        primary = true,
                                                        withPlayIcon = true,
                                                        onClick = { playFolder(folder.id, false) },
                                                    )
                                                    if (isMixed) {
                                                        FolderActionButton(
                                                            label = "含子目录（${folder.totalTracks} 首）",
                                                            primary = false,
                                                            onClick = { playFolder(folder.id, true) },
                                                        )
                                                    }
                                                }
                                                if (d.resume != null && d.listening.remember) {
                                                    FolderActionButton(
                                                        label = if (isMixed && d.resume.recursive) "含子目录从头放" else "按顺序从头放",
                                                        primary = false,
                                                        onClick = { playFolder(folder.id, isPureCategory || d.resume.recursive, restart = true) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                if (folder.totalTracks > 0) item(key = "folder_batch") {
                                    BatchTracks(d.tracks, folderId = folder.id, count = folder.totalTracks)
                                }
                                val resume = d.resume
                                if (d.listening.remember && resume != null && folder.totalTracks > 0) {
                                    item(key = "resume_${folder.id}") {
                                        val resumeTrack = d.tracks.firstOrNull { resume.trackId.isNotBlank() && it.id == resume.trackId }
                                        val resumeDurationMs = resumeTrack?.durationMs ?: 0L
                                        val progressRatio = if (resumeDurationMs > 0L) {
                                            (resume.positionMs.toFloat() / resumeDurationMs.toFloat()).coerceIn(0.02f, 1f)
                                        } else 0f
                                        LiquidGlassSurface(
                                            shape = RoundedCornerShape(DesignTokens.Layout.space3xlDp),
                                            elevation = 0.dp,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    playFolder(folder.id, isPureCategory || resume.recursive, resume)
                                                },
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = DesignTokens.Layout.space2xlDp, vertical = DesignTokens.Layout.spaceXlDp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(DesignTokens.Layout.spaceSmDp)
                                                        .clip(CircleShape)
                                                        .background(palette.stone),
                                                )
                                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.folderBarDp)) {
                                                    Text(
                                                        "继续上次：第 ${resume.index + 1} 首 · ${resume.title}",
                                                        color = palette.inkBright,
                                                        fontSize = DesignTokens.TypeSize.folderBody,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        "进度 ${formatDuration(resume.positionMs)}" +
                                                            (if (resumeDurationMs > 0L) " / ${formatDuration(resumeDurationMs)}" else ""),
                                                        color = palette.ink2,
                                                        fontSize = DesignTokens.TypeSize.micro,
                                                    )
                                                    if (progressRatio > 0f) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(top = DesignTokens.Layout.space2xsDp)
                                                                .height(DesignTokens.Layout.folderBarDp)
                                                                .clip(RoundedCornerShape(DesignTokens.Layout.folderBarDp))
                                                                .background(palette.ink.copy(alpha = 0.12f)),
                                                        ) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .fillMaxWidth(progressRatio)
                                                                    .fillMaxHeight()
                                                                    .clip(RoundedCornerShape(DesignTokens.Layout.folderBarDp))
                                                                    .background(palette.stone),
                                                            )
                                                        }
                                                    }
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .height(DesignTokens.Layout.folderResumeHeightDp)
                                                        .clip(RoundedCornerShape(DesignTokens.Layout.space3xlDp))
                                                        .background(palette.stone)
                                                        .padding(horizontal = DesignTokens.Layout.folderGlyphSmallDp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Text("继续播放", color = palette.inkOnStone, fontSize = DesignTokens.TypeSize.folderSmall, fontWeight = FontWeight.SemiBold)
                                                }
                                            }
                                        }
                                    }
                                }

                                // 规则折叠条（克制单行，无营销副标题，原生 TfSwitch）
                                item(key = "rules_${folder.id}") {
                                    LiquidGlassSurface(
                                        shape = RoundedCornerShape(DesignTokens.Layout.space3xlDp),
                                        elevation = 0.dp,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = DesignTokens.Layout.folderTouchDp)
                                                    .clickable { rulesOpen = !rulesOpen }
                                                    .padding(horizontal = DesignTokens.Layout.folderGlyphDp, vertical = DesignTokens.Layout.spaceLgDp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                                            ) {
                                                Text(
                                                    text = "顺序与进度 · 排除随机",
                                                    color = if (rulesOpen) palette.inkBright else palette.ink2,
                                                    fontSize = DesignTokens.TypeSize.folderBody,
                                                    fontWeight = FontWeight(540),
                                                )
                                                if (activeRuleBadges.isNotEmpty()) {
                                                    Row(
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .horizontalScroll(rememberScrollState()),
                                                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.folderChipPadDp),
                                                    ) {
                                                        activeRuleBadges.forEach { badge ->
                                                            val warn = badge.contains("随机") || badge.contains("排除")
                                                            Box(
                                                                modifier = Modifier
                                                                    .clip(RoundedCornerShape(DesignTokens.Layout.spaceSmDp))
                                                                    .background(if (warn) palette.stone.copy(alpha = 0.16f) else palette.ink.copy(alpha = 0.08f))
                                                                    .padding(horizontal = DesignTokens.Layout.folderTagRadiusDp, vertical = DesignTokens.Layout.space2xsDp),
                                                            ) {
                                                                Text(
                                                                    text = badge,
                                                                    color = if (warn) palette.stone else palette.ink,
                                                                    fontSize = DesignTokens.TypeSize.folderMicro,
                                                                    fontWeight = FontWeight.Medium,
                                                                    maxLines = 1,
                                                                )
                                                            }
                                                        }
                                                    }
                                                } else {
                                                    Spacer(Modifier.weight(1f))
                                                }
                                                TfVectorIcon(
                                                    icon = if (rulesOpen) TfIcon.ChevronDown else TfIcon.ChevronRight,
                                                    tint = palette.ink3,
                                                    size = DesignTokens.Layout.folderGlyphSmallDp,
                                                )
                                            }

                                            AnimatedVisibility(
                                                visible = rulesOpen,
                                                enter = expandVertically(spring(dampingRatio = 0.86f, stiffness = 420f)) + fadeIn(tween(180)),
                                                exit = shrinkVertically(spring(dampingRatio = 0.90f, stiffness = 460f)) + fadeOut(tween(140)),
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(start = DesignTokens.Layout.folderGlyphDp, end = DesignTokens.Layout.folderGlyphDp, bottom = DesignTokens.Layout.space2xlDp, top = DesignTokens.Layout.space2xsDp),
                                                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.folderPillRadiusDp),
                                                ) {
                                                    val inherited = d.inheritedFrom
                                                    if (inherited != null) {
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .clip(RoundedCornerShape(DesignTokens.Layout.spaceLgDp))
                                                                .background(palette.ink.copy(alpha = 0.06f))
                                                                .padding(horizontal = DesignTokens.Layout.folderPillRadiusDp, vertical = DesignTokens.Layout.folderIndentDp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                        ) {
                                                            Text(
                                                                "上级「${inherited.name}」已排除随机，关闭本层开关也不会恢复。",
                                                                color = palette.ink,
                                                                fontSize = DesignTokens.TypeSize.folderSmall,
                                                                modifier = Modifier.weight(1f),
                                                            )
                                                            Text(
                                                                "前往上级",
                                                                color = palette.stone,
                                                                fontSize = DesignTokens.TypeSize.folderSmall,
                                                                fontWeight = FontWeight.SemiBold,
                                                                modifier = Modifier.clickable { navigateFolder(inherited.id) },
                                                            )
                                                        }
                                                    }
                                                    FolderRuleSwitchRow(
                                                        title = "此目录及子目录不参与音乐随机",
                                                        subtitle = "开启后自动向下继承到所有子文件夹",
                                                        checked = d.randomExcluded,
                                                        enabled = !policyBusy && !loading,
                                                        onToggle = { next ->
                                                            scope.launch {
                                                                policyBusy = true
                                                                policyError = null
                                                                repository?.setFolderRandomExclusion(d.listId, next)
                                                                    ?.onSuccess { revision++ }
                                                                    ?.onFailure { policyError = it.message }
                                                                policyBusy = false
                                                            }
                                                        },
                                                    )
                                                    FolderRuleSwitchRow(
                                                        title = "按顺序播放一次",
                                                        subtitle = "仅作用于当前目录，播完最后一首即停",
                                                        checked = d.listening.ordered,
                                                        enabled = !policyBusy && !loading,
                                                        onToggle = { next -> updateListening { it.copy(ordered = next) } },
                                                    )
                                                    FolderRuleSwitchRow(
                                                        title = "跨设备记住播放进度",
                                                        subtitle = "仅作用于当前目录，记录曲目与断点",
                                                        checked = d.listening.remember,
                                                        enabled = !policyBusy && !loading,
                                                        onToggle = { next -> updateListening { it.copy(remember = next) } },
                                                    )
                                                    FolderRuleSwitchRow(
                                                        title = "默认按歌名排序",
                                                        subtitle = "关闭时按目录原序（专辑曲序或文件名自然序）",
                                                        checked = d.listening.byTitle,
                                                        enabled = !policyBusy && !loading,
                                                        onToggle = { next -> updateListening { it.copy(byTitle = next) } },
                                                    )
                                                    if (!policyError.isNullOrBlank()) {
                                                        Text(policyError!!, color = palette.bad, fontSize = DesignTokens.TypeSize.micro)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                if (d.children.isNotEmpty()) {
                                    item(key = "sub_head") {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(top = DesignTokens.Layout.spaceSmDp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.Bottom,
                                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
                                            ) {
                                                Text(
                                                    text = "子文件夹",
                                                    color = palette.inkBright,
                                                    fontSize = DesignTokens.TypeSize.bodyLarge,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                                Text(
                                                    text = d.children.size.toString(),
                                                    color = palette.ink3,
                                                    fontSize = DesignTokens.TypeSize.caption,
                                                )
                                            }
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
                                            ) {
                                                if (folder.id != "fld:all") {
                                                    listOf("name" to "名称", "added" to "最新", "tracks" to "曲目数").forEach { (key, label) ->
                                                        val selected = childSort == key
                                                        Text(
                                                            text = label,
                                                            color = if (selected) palette.inkBright else palette.ink2,
                                                            fontSize = DesignTokens.TypeSize.micro,
                                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(DesignTokens.Layout.spaceMdDp))
                                                                .background(if (selected) palette.ink.copy(alpha = 0.12f) else Color.Transparent)
                                                                .clickable { childSort = key }
                                                                .padding(horizontal = DesignTokens.Layout.spaceMdDp, vertical = DesignTokens.Layout.spaceXsDp),
                                                        )
                                                    }
                                                }
                                                // 画廊 / 列表视图切换
                                                Row(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(DesignTokens.Layout.folderIndentDp))
                                                        .background(palette.ink.copy(alpha = 0.08f))
                                                        .padding(DesignTokens.Layout.space2xsDp),
                                                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xsDp),
                                                ) {
                                                    LayoutToggleIcon(
                                                        selected = childGallery,
                                                        isGrid = true,
                                                        onClick = { childGallery = true },
                                                    )
                                                    LayoutToggleIcon(
                                                        selected = !childGallery,
                                                        isGrid = false,
                                                        onClick = { childGallery = false },
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (childGallery) {
                                        val chunked = d.children.chunked(galleryCols)
                                        keyedItemsIndexed(chunked, key = { idx, row -> "row_${idx}_${row.first().id}" }) { _, rowItems ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXlDp),
                                            ) {
                                                rowItems.forEach { child ->
                                                    FolderGalleryCard(
                                                        child = child,
                                                        modifier = Modifier.weight(1f),
                                                        onOpen = { navigateFolder(child.id) },
                                                        onPlay = { playFolder(child.id, child.directTracks == 0) },
                                                    )
                                                }
                                                repeat(galleryCols - rowItems.size) {
                                                    Spacer(Modifier.weight(1f))
                                                }
                                            }
                                        }
                                    } else {
                                        keyedItems(d.children, key = { "child_${it.id}" }) { child ->
                                            LiquidGlassSurface(
                                                shape = RoundedCornerShape(DesignTokens.Layout.space2xlDp),
                                                elevation = 0.dp,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { navigateFolder(child.id) },
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = DesignTokens.Layout.spaceLgDp, vertical = DesignTokens.Layout.spaceMdDp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.folderPillRadiusDp),
                                                ) {
                                                    FolderSleeveArtwork(
                                                        node = child,
                                                        pocketRadius = DesignTokens.Layout.folderIndentDp,
                                                        withSleeve = false,
                                                        modifier = Modifier.size(DesignTokens.Layout.folderChildArtDp),
                                                    )
                                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xsDp)) {
                                                        Text(
                                                            text = child.name,
                                                            color = palette.inkBright,
                                                            fontSize = DesignTokens.TypeSize.folderTitle,
                                                            fontWeight = FontWeight.Medium,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        val sub = buildString {
                                                            if (child.childCount > 0) append("${child.childCount} 个目录 · ")
                                                            append("${child.totalTracks} 首")
                                                            if (child.randomExcluded || child.inheritedExcluded) append(" · 不参与随机")
                                                        }
                                                        Text(sub, color = palette.ink2, fontSize = DesignTokens.TypeSize.micro, maxLines = 1)
                                                    }
                                                    if (child.totalTracks > 0) {
                                                        FluidPlayCircleButton(
                                                            size = DesignTokens.Layout.folderRowIconDp,
                                                            darkGlass = false,
                                                            onClick = { playFolder(child.id, child.directTracks == 0) },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // 本层歌曲列表
                                if (d.tracks.isNotEmpty()) {
                                    item(key = "tracks_batch") { BatchTracks(filteredTracks) }
                                    item(key = "tracks_head") {
                                        Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(top = DesignTokens.Layout.spaceMdDp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.Bottom,
                                                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
                                                ) {
                                                    Text(
                                                        text = "本层歌曲",
                                                        color = palette.inkBright,
                                                        fontSize = DesignTokens.TypeSize.bodyLarge,
                                                        fontWeight = FontWeight.SemiBold,
                                                    )
                                                    Text(
                                                        text = filteredTracks.size.toString(),
                                                        color = palette.ink3,
                                                        fontSize = DesignTokens.TypeSize.caption,
                                                    )
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXsDp)) {
                                                    listOf("source" to "原序", "title" to "名称", "added" to "最新").forEach { (key, label) ->
                                                        val selected = effSort == key
                                                        Text(
                                                            text = label,
                                                            color = if (selected) palette.inkBright else palette.ink2,
                                                            fontSize = DesignTokens.TypeSize.micro,
                                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(DesignTokens.Layout.spaceMdDp))
                                                                .background(if (selected) palette.ink.copy(alpha = 0.12f) else Color.Transparent)
                                                                .clickable { trackSort = key }
                                                                .padding(horizontal = DesignTokens.Layout.spaceMdDp, vertical = DesignTokens.Layout.spaceXsDp),
                                                        )
                                                    }
                                                }
                                            }
                                            if (d.tracks.size > 8) {
                                                LiquidGlassSurface(
                                                    shape = RoundedCornerShape(DesignTokens.Layout.spaceXlDp),
                                                    elevation = 0.dp,
                                                    modifier = Modifier.fillMaxWidth().height(DesignTokens.Layout.folderSearchHeightDp),
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxSize().padding(horizontal = DesignTokens.Layout.spaceXlDp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                                                    ) {
                                                        TfVectorIcon(icon = TfIcon.Search, tint = palette.ink2, size = DesignTokens.Layout.folderGlyphDp)
                                                        BasicTextField(
                                                            value = trackFilter,
                                                            onValueChange = { trackFilter = it },
                                                            singleLine = true,
                                                            textStyle = TextStyle(color = palette.ink, fontSize = DesignTokens.TypeSize.folderBody),
                                                            cursorBrush = SolidColor(palette.stone),
                                                            modifier = Modifier.weight(1f),
                                                            decorationBox = { inner ->
                                                                if (trackFilter.isEmpty()) {
                                                                    Text("定位歌曲，按本层顺序连播", color = palette.ink3, fontSize = DesignTokens.TypeSize.folderBody)
                                                                }
                                                                inner()
                                                            },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    keyedItemsIndexed(filteredTracks, key = { _, t -> "tr_${t.id}" }) { idx, track ->
                                        val active = track.id == currentTrackId
                                        val favorite = favorites[track.id] ?: track.isFavorite
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(DesignTokens.Layout.spaceXlDp))
                                                    .background(if (active) palette.ink.copy(alpha = 0.08f) else Color.Transparent)
                                                    .clickable {
                                                        playJob?.cancel()
                                                        if (d.tracks.size > ListRules.MAX_QUEUE) {
                                                            android.widget.Toast.makeText(context, "一次最多播放 20,000 首，请选择较小的歌单", android.widget.Toast.LENGTH_SHORT).show()
                                                            return@clickable
                                                        }
                                                        val index = if (trackFilter.isBlank()) idx else d.tracks.indexOfFirst { it.id == track.id }
                                                        if (index < 0) return@clickable
                                                        onPlayFolderQueue(
                                                            d.tracks,
                                                            index,
                                                            0L,
                                                            d.listId,
                                                            d.listening.ordered,
                                                        )
                                                    }
                                                    .padding(horizontal = DesignTokens.Layout.spaceSmDp, vertical = DesignTokens.Layout.spaceMdDp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp),
                                            ) {
                                                Box(
                                                    modifier = Modifier.size(DesignTokens.Layout.folderTouchDp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    CoverArtwork(
                                                        artwork = track.artwork,
                                                        size = DesignTokens.Layout.folderTouchDp,
                                                        cornerRadius = DesignTokens.Layout.spaceMdDp,
                                                        coverUrl = track.coverUrl,
                                                    )
                                                    if (active) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .clip(RoundedCornerShape(DesignTokens.Layout.spaceMdDp))
                                                                .background(Color.Black.copy(alpha = 0.45f)),
                                                            contentAlignment = Alignment.Center,
                                                        ) {
                                                            PlayingEqBars(color = palette.stone)
                                                        }
                                                    }
                                                }
                                                Column(Modifier.weight(1f)) {
                                                    Text(
                                                        text = track.title,
                                                        color = if (active) palette.stone else palette.inkBright,
                                                        fontSize = DesignTokens.TypeSize.folderTitle,
                                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    MvLine(track) {
                                                        Text(
                                                            text = listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "),
                                                            color = palette.ink2,
                                                            fontSize = DesignTokens.TypeSize.micro,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                }
                                                Text(
                                                    text = formatDuration(track.durationMs),
                                                    color = palette.ink3,
                                                    fontSize = DesignTokens.TypeSize.micro,
                                                )
                                                Box(
                                                    modifier = Modifier
                                                        .size(DesignTokens.Layout.folderRowIconDp)
                                                        .clip(CircleShape)
                                                        .clickable { repository?.setFavorite(track, !favorite) },
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    TfVectorIcon(
                                                        icon = if (favorite) TfIcon.HeartFilled else TfIcon.HeartOutline,
                                                        tint = if (favorite) palette.heart else palette.ink3,
                                                        size = DesignTokens.Layout.space3xlDp,
                                                    )
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .size(DesignTokens.Layout.folderRowIconDp)
                                                        .clip(CircleShape)
                                                        .clickable { onOpenTrackMenu(track) },
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    TfVectorIcon(icon = TfIcon.MoreDots, tint = palette.ink2, size = DesignTokens.Layout.space3xlDp)
                                                }
                                            }
                                            if (idx < filteredTracks.lastIndex) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(start = DesignTokens.Layout.folderRowIndentDp)
                                                        .height(DesignTokens.Layout.folderDividerDp)
                                                        .background(palette.ink.copy(alpha = 0.08f)),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 真透明液态玻璃底部抽屉（复用项目原生 GlassBottomSheet + 实时背景模糊）
        val activeTree = tree
        GlassBottomSheet(
            visible = treeSheetOpen && activeTree != null,
            title = "目录树",
            onDismiss = { treeSheetOpen = false },
        ) {
            if (activeTree != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = DesignTokens.Layout.folderListMinDp, max = DesignTokens.Layout.folderListMaxDp),
                ) {
                    FolderTreeList(
                        tree = activeTree,
                        activeId = activeFolderId,
                        onSelect = navigateFolder,
                    )
                }
            }
        }
    }
}

@Composable
private fun FolderGalleryCard(
    child: FolderNodePayload,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
) {
    val palette = LocalPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(DesignTokens.Layout.space2xlDp))
            .clickable(onClick = onOpen),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.folderTagRadiusDp),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            FolderSleeveArtwork(
                node = child,
                pocketRadius = DesignTokens.Layout.spaceXlDp,
                modifier = Modifier.fillMaxWidth(),
            )
            if (child.totalTracks > 0) {
                FluidPlayCircleButton(
                    size = DesignTokens.Layout.folderRowIconDp,
                    darkGlass = true,
                    onClick = onPlay,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(DesignTokens.Layout.spaceMdDp),
                )
            }
        }
        Column(
            modifier = Modifier.padding(horizontal = DesignTokens.Layout.space2xsDp),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xsDp),
        ) {
            Text(
                text = child.name,
                color = palette.inkBright,
                fontSize = DesignTokens.TypeSize.folderNote,
                fontWeight = FontWeight(560),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = buildString {
                if (child.childCount > 0) append("${child.childCount} 个目录 · ")
                append("${child.totalTracks} 首")
                if (child.randomExcluded || child.inheritedExcluded) append(" · 排除随机")
            }
            Text(
                text = sub,
                color = palette.ink2,
                fontSize = DesignTokens.TypeSize.folderTiny,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LayoutToggleIcon(
    selected: Boolean,
    isGrid: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Box(
        modifier = Modifier
            .size(DesignTokens.Layout.space5xlDp)
            .clip(RoundedCornerShape(DesignTokens.Layout.folderTagRadiusDp))
            .background(if (selected) palette.ink.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(DesignTokens.Layout.folderGlyphSmallDp)) {
            val tint = if (selected) palette.inkBright else palette.ink3
            val sw = DesignTokens.Layout.folderGlyphStrokeDp.toPx()
            if (isGrid) {
                val g = size.width * 0.42f
                val off = size.width * 0.58f
                drawRect(tint, topLeft = Offset.Zero, size = androidx.compose.ui.geometry.Size(g, g), style = Stroke(sw))
                drawRect(tint, topLeft = Offset(off, 0f), size = androidx.compose.ui.geometry.Size(g, g), style = Stroke(sw))
                drawRect(tint, topLeft = Offset(0f, off), size = androidx.compose.ui.geometry.Size(g, g), style = Stroke(sw))
                drawRect(tint, topLeft = Offset(off, off), size = androidx.compose.ui.geometry.Size(g, g), style = Stroke(sw))
            } else {
                listOf(0.2f, 0.5f, 0.8f).forEach { y ->
                    drawLine(tint, Offset(0f, size.height * y), Offset(size.width, size.height * y), strokeWidth = sw, cap = StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
private fun FolderActionButton(
    label: String,
    primary: Boolean,
    withPlayIcon: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier
            .height(DesignTokens.Layout.folderToolbarHeightDp)
            .clip(RoundedCornerShape(DesignTokens.Layout.folderToolbarRadiusDp))
            .background(if (primary) palette.stone else palette.ink.copy(alpha = 0.10f))
            .clickable(onClick = onClick)
            .padding(horizontal = DesignTokens.Layout.space3xlDp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
    ) {
        if (withPlayIcon) {
            TfVectorIcon(
                icon = TfIcon.Play,
                tint = if (primary) palette.inkOnStone else palette.inkBright,
                size = DesignTokens.Layout.folderGlyphSmallDp,
            )
        }
        Text(
            text = label,
            color = if (primary) palette.inkOnStone else palette.inkBright,
            fontSize = DesignTokens.TypeSize.folderBody,
            fontWeight = if (primary) FontWeight.SemiBold else FontWeight(520),
            maxLines = 1,
        )
    }
}

@Composable
private fun FolderRuleSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXlDp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xsDp)) {
            Text(title, color = palette.inkBright, fontSize = DesignTokens.TypeSize.folderBody, fontWeight = FontWeight.Medium)
            Text(subtitle, color = palette.ink3, fontSize = DesignTokens.TypeSize.folderTiny)
        }
        TfSwitch(checked = checked, onCheckedChange = onToggle, enabled = enabled)
    }
}

@Composable
private fun FolderTreeList(
    tree: FolderTreePayload,
    activeId: String,
    onSelect: (String) -> Unit,
) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var query by remember { mutableStateOf("") }
    var expanded by remember(tree.rootId) { mutableStateOf(setOf(tree.rootId)) }

    val byId = remember(tree.nodes) { tree.nodes.associateBy { it.id } }
    val childrenMap = remember(tree.nodes) { tree.nodes.groupBy { it.parentId } }
    val activePath = remember(activeId, byId) {
        buildSet {
            var cur: String? = activeId
            while (!cur.isNullOrEmpty()) {
                add(cur)
                cur = byId[cur]?.parentId
            }
        }
    }

    LaunchedEffect(activeId, byId) {
        val next = expanded.toMutableSet()
        var cur = byId[activeId]?.parentId.orEmpty()
        while (cur.isNotEmpty()) {
            next.add(cur)
            cur = byId[cur]?.parentId.orEmpty()
        }
        if (tree.rootId.isNotEmpty()) next.add(tree.rootId)
        expanded = next
    }

    val term = query.trim().lowercase()
    val rows = remember(tree, byId, childrenMap, expanded, term, activePath) {
        val allow: Set<String>? = if (term.isEmpty()) null else buildSet {
            for (n in tree.nodes) {
                if (n.name.lowercase().contains(term)) {
                    var cur: String? = n.id
                    while (!cur.isNullOrEmpty()) {
                        add(cur)
                        cur = byId[cur]?.parentId
                    }
                }
            }
        }
        val out = mutableListOf<FlatFolderTreeRow>()
        fun walk(id: String, depth: Int) {
            val node = byId[id] ?: return
            if (allow != null && id !in allow) return
            val kids = childrenMap[id].orEmpty().filter { allow == null || it.id in allow }
            val isOpen = term.isNotEmpty() || id in expanded
            out.add(FlatFolderTreeRow(node, depth, kids.isNotEmpty(), isOpen, id in activePath))
            if (isOpen) {
                for (kid in kids) walk(kid.id, depth + 1)
            }
        }
        if (tree.rootId.isNotEmpty()) walk(tree.rootId, 0)
        out
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DesignTokens.Layout.spaceXlDp, vertical = DesignTokens.Layout.spaceXsDp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val count = (tree.nodes.size - if (tree.multiSource) 1 else 0).coerceAtLeast(0)
            Text("共 $count 个目录", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
            Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp)) {
                Text(
                    "定位",
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.micro,
                    modifier = Modifier
                        .clip(RoundedCornerShape(DesignTokens.Layout.folderTagRadiusDp))
                        .clickable {
                            val idx = rows.indexOfFirst { it.node.id == activeId }
                            if (idx >= 0) scope.launch { listState.animateScrollToItem(idx) }
                        }
                        .padding(horizontal = DesignTokens.Layout.spaceSmDp, vertical = DesignTokens.Layout.folderBarDp),
                )
                Text(
                    "全展开",
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.micro,
                    modifier = Modifier
                        .clip(RoundedCornerShape(DesignTokens.Layout.folderTagRadiusDp))
                        .clickable {
                            expanded = tree.nodes.filter { !childrenMap[it.id].isNullOrEmpty() }.map { it.id }.toSet()
                        }
                        .padding(horizontal = DesignTokens.Layout.spaceSmDp, vertical = DesignTokens.Layout.folderBarDp),
                )
                Text(
                    "收起",
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.micro,
                    modifier = Modifier
                        .clip(RoundedCornerShape(DesignTokens.Layout.folderTagRadiusDp))
                        .clickable { expanded = setOf(tree.rootId) }
                        .padding(horizontal = DesignTokens.Layout.spaceSmDp, vertical = DesignTokens.Layout.folderBarDp),
                )
            }
        }

        Box(modifier = Modifier.padding(horizontal = DesignTokens.Layout.spaceLgDp, vertical = DesignTokens.Layout.spaceSmDp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DesignTokens.Layout.folderGlyphLargeDp)
                    .clip(RoundedCornerShape(DesignTokens.Layout.spaceLgDp))
                    .background(palette.ink.copy(alpha = 0.07f))
                    .padding(horizontal = DesignTokens.Layout.spaceLgDp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
            ) {
                TfVectorIcon(icon = TfIcon.Search, tint = palette.ink3, size = DesignTokens.Layout.space2xlDp)
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = palette.ink, fontSize = DesignTokens.TypeSize.folderBody),
                    cursorBrush = SolidColor(palette.stone),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (query.isEmpty()) Text("过滤目录", color = palette.ink3, fontSize = DesignTokens.TypeSize.folderBody)
                        inner()
                    },
                )
                if (query.isNotEmpty()) {
                    Text(
                        "清除",
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.micro,
                        modifier = Modifier.clickable { query = "" },
                    )
                }
            }
        }

        LazyColumn(
            state = listState,
            flingBehavior = rememberIosFlingBehavior(),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = DesignTokens.Layout.spaceSmDp, vertical = DesignTokens.Layout.spaceXsDp),
        ) {
            keyedItems(rows, key = { it.node.id }) { row ->
                val isActive = row.node.id == activeId
                val guideColor = if (row.onActivePath) palette.ink.copy(alpha = 0.16f) else palette.ink.copy(alpha = 0.09f)
                val pillShape = RoundedCornerShape(DesignTokens.Layout.folderPillRadiusDp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(row.node.id) },
                ) {
                    // 优雅圆角拐弯树枝导轨（Curved L-Branch），在激活玻璃焦片处自然避让
                    if (row.depth > 0 && !isActive) {
                        Canvas(modifier = Modifier.matchParentSize()) {
                            val sw = DesignTokens.Layout.folderLineDp.toPx()
                            for (lvl in 0 until row.depth - 1) {
                                val x = (17 + lvl * 16).dp.toPx()
                                drawLine(
                                    color = guideColor,
                                    start = Offset(x, 0f),
                                    end = Offset(x, size.height),
                                    strokeWidth = sw,
                                )
                            }
                            val ex = (17 + (row.depth - 1) * 16).dp.toPx()
                            val midY = size.height * 0.52f
                            val r = DesignTokens.Layout.spaceSmDp.toPx().coerceAtMost(midY)
                            val elbow = Path().apply {
                                moveTo(ex, 0f)
                                lineTo(ex, midY - r)
                                quadraticTo(ex, midY, ex + r, midY)
                                lineTo(ex + DesignTokens.Layout.folderIndentDp.toPx(), midY)
                            }
                            drawPath(elbow, color = guideColor, style = Stroke(width = sw, cap = StrokeCap.Round))
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(pillShape)
                            .then(
                                if (isActive) {
                                    Modifier
                                        .background(
                                            Brush.linearGradient(
                                                listOf(
                                                    palette.stone.copy(alpha = 0.14f),
                                                    palette.ink.copy(alpha = 0.08f),
                                                ),
                                            ),
                                        )
                                        .border(
                                            width = DesignTokens.Layout.folderStrokeDp,
                                            color = Color.White.copy(alpha = if (palette.isDark) 0.16f else 0.65f),
                                            shape = pillShape,
                                        )
                                } else Modifier,
                            ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = (8 + row.depth * 16).dp, end = DesignTokens.Layout.spaceLgDp, top = DesignTokens.Layout.spaceMdDp, bottom = DesignTokens.Layout.spaceMdDp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
                        ) {
                            if (row.hasChildren) {
                                Box(
                                    modifier = Modifier
                                        .size(DesignTokens.Layout.folderTreeToggleDp)
                                        .clip(RoundedCornerShape(DesignTokens.Layout.spaceSmDp))
                                        .clickable {
                                            expanded = if (row.node.id in expanded) expanded - row.node.id else expanded + row.node.id
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TfVectorIcon(
                                        icon = if (row.expanded) TfIcon.ChevronDown else TfIcon.ChevronRight,
                                        tint = palette.ink3,
                                        size = DesignTokens.Layout.folderPillRadiusDp,
                                    )
                                }
                            } else {
                                Spacer(Modifier.width(DesignTokens.Layout.folderTreeToggleDp))
                            }
                            FolderGlyphIcon(
                                tint = if (isActive) palette.stone else palette.ink2,
                                size = DesignTokens.Layout.folderGlyphDp,
                                open = isActive || (row.hasChildren && row.expanded),
                            )
                            val displayName = remember(row.node.name, term, palette.stone) {
                                if (term.isEmpty()) {
                                    buildAnnotatedString { append(row.node.name) }
                                } else {
                                    val idx = row.node.name.lowercase().indexOf(term)
                                    if (idx < 0) buildAnnotatedString { append(row.node.name) }
                                    else buildAnnotatedString {
                                        append(row.node.name.substring(0, idx))
                                        withStyle(SpanStyle(color = palette.stone, fontWeight = FontWeight.Bold)) {
                                            append(row.node.name.substring(idx, idx + term.length))
                                        }
                                        append(row.node.name.substring(idx + term.length))
                                    }
                                }
                            }
                            Text(
                                text = displayName,
                                color = if (isActive) palette.inkBright else palette.ink,
                                fontSize = DesignTokens.TypeSize.folderBody,
                                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (row.node.randomExcluded || row.node.inheritedExcluded) {
                                TfVectorIcon(icon = TfIcon.Mute, tint = palette.ink3, size = DesignTokens.Layout.spaceXlDp)
                            }
                            Text(
                                text = row.node.totalTracks.toString(),
                                color = if (isActive) palette.ink2 else palette.ink3,
                                fontSize = DesignTokens.TypeSize.folderTiny,
                            )
                        }
                    }
                }
            }
        }
    }
}
