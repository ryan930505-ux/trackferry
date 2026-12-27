package com.trackferry.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun TvFolderGlyph(
    tint: Color,
    size: Dp = 32.dp,
    open: Boolean = true,
) {
    Canvas(modifier = Modifier.size(size)) {
        val s = this.size.minDimension / 20f
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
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
private fun TvFolderSleeve(
    nas: NasConnection,
    node: TvFolderNode,
    focused: Boolean,
    width: Dp,
    pocketRadius: Dp,
    large: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val previews = remember(node.previewCovers) { node.previewCovers.filter { it.isNotBlank() }.distinct().take(4) }
    val isStack = previews.size >= 2
    val showCollage = node.directTracks == 0 && previews.size >= 2
    val hasSingleVinyl = !isStack && node.cover.isNotBlank()

    // 只在绘制阶段读取 lift，消除聚焦切换时的整卡重测与子组合开销
    val liftState = animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "tvSleeveLift",
    )

    // 同一文件夹最多只加载 4 张不重复的缩略图（叠片与四宫格共用同一份 Bitmap，不再重复查 6 次）
    val p0 = if (isStack) rememberArtwork(nas, previews[0], large = false) else null
    val p1 = if (isStack) rememberArtwork(nas, previews[1], large = false) else null
    val p2 = if (isStack && previews.size > 2) rememberArtwork(nas, previews[2], large = false) else p0
    val p3 = if (isStack && previews.size > 3) rememberArtwork(nas, previews[3], large = false) else p1

    val h = width * 1.10f
    Box(modifier = modifier.size(width = width, height = h)) {
        if (isStack) {
            val layer2W = width * 0.76f
            val layer1W = width * 0.88f

            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .graphicsLayer {
                        val l = liftState.value
                        translationY = (-6f * l) * density
                        rotationZ = 2.0f * l
                        alpha = 0.68f + 0.14f * l
                    }
                    .size(layer2W)
                    .clip(RoundedCornerShape((pocketRadius - 3.dp).coerceAtLeast(6.dp))),
            ) {
                TvTileImg(p2, node.name, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)))
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = h * 0.045f)
                    .graphicsLayer {
                        val l = liftState.value
                        translationY = (-3.5f * l) * density
                        rotationZ = -1.8f * l
                    }
                    .size(layer1W)
                    .clip(RoundedCornerShape((pocketRadius - 1.dp).coerceAtLeast(8.dp)))
                    .border(
                        width = 0.75.dp,
                        color = Color.White.copy(alpha = if (focused) 0.36f else 0.18f),
                        shape = RoundedCornerShape((pocketRadius - 1.dp).coerceAtLeast(8.dp)),
                    ),
            ) {
                TvTileImg(p1, node.name, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.14f)))
            }
        } else if (hasSingleVinyl) {
            val discSize = width * 0.82f
            Canvas(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = h * 0.015f)
                    .graphicsLayer {
                        val l = liftState.value
                        translationY = (-7f * l) * density
                        rotationZ = 24f * l
                    }
                    .size(discSize),
            ) {
                val r = size.minDimension / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                drawCircle(
                    brush = Brush.sweepGradient(
                        0.00f to Color(0xFF141518),
                        0.10f to Color(0xFF2E313A),
                        0.22f to Color(0xFF101114),
                        0.38f to Color(0xFF1E2026),
                        0.52f to Color(0xFF363A45),
                        0.66f to Color(0xFF111215),
                        0.84f to Color(0xFF252830),
                        1.00f to Color(0xFF141518),
                        center = center,
                    ),
                    radius = r,
                    center = center,
                )
                for (step in 1..6) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.06f),
                        radius = r * (0.44f + step * 0.085f),
                        center = center,
                        style = Stroke(width = 0.8.dp.toPx()),
                    )
                }
                drawCircle(color = Accent.copy(alpha = 0.82f), radius = r * 0.34f, center = center)
                drawCircle(color = Color(0xFF101114), radius = r * 0.09f, center = center)
                drawCircle(
                    color = Color.White.copy(alpha = if (focused) 0.32f else 0.18f),
                    radius = r - 0.5.dp.toPx(),
                    center = center,
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
        }

        val pocketShape = RoundedCornerShape(pocketRadius)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .size(width)
                .coverFocus(focused, pocketShape)
                .clip(pocketShape)
                .background(Color(0xFF1A2027)),
            contentAlignment = Alignment.Center,
        ) {
            if (showCollage) {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TvTileImg(p0, node.name, Modifier.weight(1f).fillMaxSize())
                        TvTileImg(p1, node.name, Modifier.weight(1f).fillMaxSize())
                    }
                    Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TvTileImg(p2, node.name, Modifier.weight(1f).fillMaxSize())
                        TvTileImg(p3, node.name, Modifier.weight(1f).fillMaxSize())
                    }
                }
            } else {
                val bmp = rememberArtwork(nas, node.cover, large = large)
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = node.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    TvFolderGlyph(tint = Ink.copy(alpha = 0.72f), size = if (large) 38.dp else 32.dp, open = true)
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.White.copy(alpha = 0.16f),
                            0.18f to Color.White.copy(alpha = 0.02f),
                            0.42f to Color.Transparent,
                        ),
                    ),
            )
        }
    }
}

@Composable
private fun TvTileImg(bmp: android.graphics.Bitmap?, desc: String, modifier: Modifier) {
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = desc,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        Box(modifier = modifier.background(Color.White.copy(alpha = 0.07f)))
    }
}

/** 文件夹页走到哪了。打开播放页时整个曲库界面会被移走，这些放在外面，返回时才能回到原处。 */
internal class TvFoldersState {
    var activeId by mutableStateOf("")
    /** 每个目录里上次点进去的子文件夹。 */
    val child = mutableMapOf<String, String>()
    /** 每个目录里上次停在哪首歌，停在别处就没有。 */
    val track = mutableMapOf<String, Long>()
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun TvFoldersScreen(
    nas: NasConnection,
    state: TvFoldersState,
    gutter: Dp,
    short: Boolean,
    revoked: () -> Unit,
    onPlayFolderQueue: (ListeningQueue, Int, Long) -> Unit,
    onExitToHome: () -> Unit,
    changed: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    // 每次进入独立持有状态。即使立即返回同一目录，旧任务的 finally 也不会结束新任务的预览。
    val target = state.activeId
    var detail by remember(nas, target, reload) { mutableStateOf<TvFolderDetail?>(null) }
    var loading by remember(nas, target, reload) { mutableStateOf(true) }
    var error by remember(nas, target, reload) { mutableStateOf("") }
    val crumbListState = rememberLazyListState()
    val listState = rememberLazyListState()

    var playbackJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // 放不了和读不出目录分开说：放不了的「重试」要按原样再放一次，不是重读目录。
    var playError by remember { mutableStateOf("") }
    var lastPlay by remember { mutableStateOf<(() -> Unit)?>(null) }
    // 遥控器焦点：换目录时旧卡片随旧目录一起离开，读完新目录要主动落到一个按钮上。
    // 记住每个目录里上次点进去的子文件夹，返回时回到那张卡片。
    val heroFocus = remember { FocusRequester() }
    val firstChildFocus = remember { FocusRequester() }
    val returnChildFocus = remember { FocusRequester() }
    val lastRowLastChildFocus = remember { FocusRequester() }
    val returnTrackFocus = remember { FocusRequester() }
    val firstTrackFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    var firstChildReady by remember(detail?.folder?.id) { mutableStateOf(false) }
    var lastRowLastChildReady by remember(detail?.folder?.id) { mutableStateOf(false) }
    var firstTrackReady by remember(detail?.folder?.id) { mutableStateOf(false) }
    var gridColumns by remember { mutableIntStateOf(if (short) 4 else 5) }
    val parentId = detail?.folder?.parentId.orEmpty()
    val canScrollTop by remember { derivedStateOf { listState.firstVisibleItemIndex >= 3 } }
    BackHandler {
        if (canScrollTop) {
            scope.launch {
                listState.smoothScrollToTop()
                withFrameNanos {}
                focusFirst(heroFocus, firstChildFocus, firstTrackFocus)
            }
        } else if (parentId.isNotBlank()) {
            detail?.folder?.id?.let { state.track -= it }
            state.activeId = parentId
        } else {
            onExitToHome()
        }
    }

    LaunchedEffect(nas, target, reload) {
        playbackJob?.cancel()
        playError = ""
        try {
            detail = nas.folderDetail(target, onPreview = { first ->
                launch {
                    // 根目录请求用空串，返回定位按响应的实际目录编号记录。
                    if (loading && state.track[first.folder.id] == null) detail = first
                }
            })
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: TvHttpError) {
            if (e.handedOver(revoked)) return@LaunchedEffect
            error = e.message ?: "读取文件夹失败"
        } catch (e: Exception) {
            detail = null
            error = e.tvMessage("读取文件夹失败，请重试")
        } finally {
            loading = false
        }
    }

    val touching = carTouching()
    LaunchedEffect(detail?.folder?.id, error) {
        val d = detail
        withFrameNanos {}
        if (d == null) {
            if (error.isNotBlank()) retryFocus.take()
            return@LaunchedEffect
        }
        val cols = gridColumns.coerceAtLeast(1)
        val songIdx = state.track[d.folder.id]?.let { id -> d.tracks.indexOfFirst { it.id == id } } ?: -1
        if (songIdx >= 0) {
            // 0=Hero，有子文件夹时再加标题和网格行，然后是歌曲标题
            val rows = if (d.children.isEmpty()) 0 else 1 + (d.children.size + cols - 1) / cols
            listState.scrollToItem(2 + rows + songIdx)
            withFrameNanos {}
            if (returnTrackFocus.take() || touching) return@LaunchedEffect
        }
        val backIdx = state.child[d.folder.id]?.let { id -> d.children.indexOfFirst { it.id == id } } ?: -1
        if (backIdx >= 0) {
            // LazyColumn 中：0=Hero, 1=子文件夹标题, 2+row=子文件夹网格行
            val targetItem = 2 + backIdx / cols
            listState.scrollToItem(targetItem)
            withFrameNanos {}
            if (returnChildFocus.take() || touching) return@LaunchedEffect
        }
        listState.scrollToItem(0)
        withFrameNanos {}
        focusFirst(heroFocus, firstChildFocus, firstTrackFocus)
    }

    LaunchedEffect(detail?.breadcrumbs?.size, detail?.folder?.id) {
        val last = (detail?.breadcrumbs?.size ?: 0) - 1
        if (last >= 0) crumbListState.animateScrollToItem(last)
    }

    fun launchFolderPlayback(folderId: String, folderName: String, only: String, trackId: Long = 0L, positionMs: Long = 0L, restart: Boolean = false) {
        playbackJob?.cancel()
        playError = ""
        lastPlay = { launchFolderPlayback(folderId, folderName, only, trackId, positionMs, restart) }
        playbackJob = scope.launch {
            try {
                val q = withContext(Dispatchers.IO) {
                    nas.listeningQueue(Collection(folderName, "folder", id = folderId), only = only)
                }
                if (q.tracks.isNotEmpty()) {
                    if (restart) {
                        onPlayFolderQueue(q.copy(ordered = true, shuffled = false), 0, 0L)
                        return@launch
                    }
                    val startIdx = if (trackId > 0) q.tracks.indexOfFirst { it.id == trackId } else q.resumeIndex.coerceAtLeast(0)
                    if (startIdx !in q.tracks.indices) {
                        playError = "这首歌已经不在这个文件夹里了"
                        lastPlay = { reload++ }
                        return@launch
                    }
                    val startPos = if (trackId > 0) positionMs else if (q.resumeIndex >= 0) q.resumePosition else 0L
                    onPlayFolderQueue(q, startIdx, startPos)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: TvHttpError) {
                if (!e.handedOver(revoked)) playError = e.message ?: "播放失败"
            } catch (e: Exception) {
                playError = e.message ?: "播放失败"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = gutter),
        verticalArrangement = Arrangement.spacedBy(if (short) 6.dp else 8.dp),
    ) {
        val crumbs = detail?.breadcrumbs.orEmpty()
        // 根目录仅一层时与 Hero 标题重复，隐藏面包屑把宝贵的垂直空间让给子文件夹完整展示。
        if (crumbs.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LazyRow(
                    state = crumbListState,
                    modifier = Modifier.weight(1f).hang(ButtonLook.Quiet).focusBleed(),
                    contentPadding = PaddingValues(horizontal = FocusBleed),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    keyedItemsIndexed(crumbs, key = { _, b -> b.id }) { idx, crumb ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (idx > 0) Text("›", color = Muted, fontSize = 14.sp)
                            val isLast = idx == crumbs.lastIndex
                            // 当前这一层只是说明在哪，不能停焦点
                            if (isLast) Text(crumb.name, Modifier.padding(horizontal = 10.dp), color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            else TvButton(crumb.name, look = ButtonLook.Quiet) { state.activeId = crumb.id }
                        }
                    }
                }
                if (LocalCarFrame.current != null) {
                    if (parentId.isNotBlank()) TvButton("上一级", glyph = TvGlyph.Back) { detail?.folder?.id?.let { state.track -= it }; state.activeId = parentId }
                } else Text("按返回键回到上一级", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 12.dp))
            }
        }

        if (error.isNotBlank()) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(error, color = Accent, fontSize = 15.sp)
                TvButton("回到根目录") { state.activeId = "" }
                TvButton("重试", Modifier.focusRequester(retryFocus)) { reload++ }
            }
        }
        if (playError.isNotBlank()) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(playError, color = Accent, fontSize = 15.sp)
                lastPlay?.let { again -> TvButton(if (playError.startsWith("这首歌已经不在")) "刷新文件夹" else "再放一次") {
                    focusFirst(heroFocus, firstTrackFocus, firstChildFocus) // 按下后这个键就没了
                    again()
                } }
            }
        }

        val d = detail
        if (loading && d == null) {
            Box(Modifier.fillMaxSize().aboveDock(LocalDock.current), contentAlignment = Alignment.Center) {
                Text("正在读取文件夹…", color = Muted, fontSize = 16.sp)
            }
            return
        }
        if (d == null) return

        val folder = d.folder
        val isPureCategory = folder.directTracks == 0 && folder.totalTracks > 0
        val isMixed = folder.directTracks > 0 && folder.childCount > 0

        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val car = LocalCarFrame.current
            val cols = when {
                car != null -> (maxWidth / 165.dp).toInt().coerceIn(3, 8)
                short -> if (maxWidth >= 700.dp) 5 else 4
                maxWidth >= 820.dp -> 5
                else -> 4
            }
            if (gridColumns != cols) gridColumns = cols
            val cardGap = if (short) 14.dp else 18.dp
            val rowHPad = 8.dp
            val rawSide = (maxWidth - rowHPad * 2 - cardGap * (cols - 1)) / cols
            val cardSide = rawSide.coerceAtMost(if (short) 128.dp else 150.dp)
            val childRows = remember(d.children, cols) { d.children.chunked(cols) }
            val backTo = state.child[folder.id]
            val backSong = remember(d) { state.track[folder.id] }
            val density = androidx.compose.ui.platform.LocalDensity.current
            val padPx = with(density) { 10.dp.toPx() }
    var actingTrack by remember { mutableStateOf<NasTrack?>(null) }
    actingTrack?.let { t -> TvSongActions(nas, t, onDismiss = { actingTrack = null }, changed = changed) }

            TvAnchorScrolling(keepInViewOnly = true, paddingPx = padPx, dock = LocalDock.current) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().focusRequester(LocalDock.current.list).focusRestorer(),
                contentPadding = dockPadding(vertical = 4.dp, bottom = 22.dp),
            ) {
                // Hero 纳入 LazyColumn 随内容向上滚出，首屏就能完整看到一整行子文件夹，不再被底部裁切。
                item(key = "tv_folder_hero", contentType = "hero") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = if (short) 10.dp else 12.dp)
                            .padding(start = rowHPad, top = if (short) 4.dp else 8.dp, bottom = if (short) 4.dp else 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        TvFolderSleeve(
                            nas = nas,
                            node = folder,
                            focused = false,
                            width = if (short) 64.dp else 76.dp,
                            pocketRadius = 11.dp,
                            large = true,
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = folder.name,
                                color = Ink,
                                fontSize = if (short) 20.sp else 24.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val meta = buildList {
                                if (folder.childCount > 0) add("${folder.childCount} 个子目录")
                                if (folder.directTracks > 0) add("${folder.directTracks} 首本层歌曲")
                                if (folder.totalTracks > folder.directTracks) add("共 ${folder.totalTracks} 首")
                                if (d.randomExcluded) add("不参与随机")
                                else if (d.inheritedFromName.isNotBlank()) add("继承排除：${d.inheritedFromName}")
                                if (d.ordered) add("顺序播一次")
                            }.joinToString(" · ")
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                // 整个文件夹出自一处，写在这里就够，下面每首不再重复
                                if (folder.source.isNotBlank()) SourceTag(folder.source, "", size = 15.dp, text = 13.5.sp, label = folder.sourceName)
                                Text(meta, color = Muted, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }

                            Spacer(Modifier.height(2.dp))
                            // 显式指定向下焦点落到第一行子文件夹或第一首歌（仅在目标已挂载时绑定），避免按「下」穿透到底部播放控制栏。
                            val downTarget = when {
                                d.children.isNotEmpty() && firstChildReady -> firstChildFocus
                                d.tracks.isNotEmpty() && firstTrackReady -> firstTrackFocus
                                else -> FocusRequester.Default
                            }
                            var claimed = false
                            val heroBtnModifier = {
                                val base = Modifier.focusProperties { down = downTarget }
                                if (claimed) base else base.focusRequester(heroFocus).also { claimed = true }
                            }
                            // 全部改为干净无底 SVG + 文字；「含子目录」用层叠目录图标 + 竖分隔线 + 青色调数字明确区分范围
                            // 这一行是左右滚的，不能带上给胶囊让的高度
                            TvAnchorScrolling(keepInViewOnly = true, paddingPx = padPx) {
                            Row(Modifier.hang().focusBleed().horizontalScroll(rememberScrollState()).padding(horizontal = FocusBleed), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (d.remember && d.resumeIndex >= 0 && folder.totalTracks > 0) {
                                    TvButton("继续第 ${d.resumeIndex + 1} 首", heroBtnModifier(), glyph = TvGlyph.Play) {
                                        launchFolderPlayback(
                                            folder.id,
                                            folder.name,
                                            if (isPureCategory || d.resumeRecursive) "recursive" else "direct",
                                            d.resumeTrackId,
                                            d.resumePositionMs,
                                        )
                                    }
                                }
                                if (d.remember && d.resumeIndex >= 0) {
                                    TvButton("从头放", heroBtnModifier(), glyph = TvGlyph.Repeat) {
                                        launchFolderPlayback(folder.id, folder.name, if (isPureCategory || d.resumeRecursive) "recursive" else "direct", restart = true)
                                    }
                                }
                                if (isPureCategory) {
                                    TvButton("播放全部 · ${folder.totalTracks} 首", heroBtnModifier(), glyph = TvGlyph.Play) {
                                        launchFolderPlayback(folder.id, folder.name, "recursive")
                                    }
                                } else if (folder.directTracks > 0) {
                                    TvButton(
                                        if (isMixed) "仅播本层 · ${folder.directTracks} 首" else "播放全部 · ${folder.directTracks} 首",
                                        heroBtnModifier(),
                                        glyph = TvGlyph.Play,
                                    ) {
                                        launchFolderPlayback(folder.id, folder.name, "direct")
                                    }
                                    if (isMixed) {
                                        Box(Modifier.width(1.dp).height(16.dp).background(Color.White.copy(alpha = 0.16f)))
                                        TvButton("含子目录", heroBtnModifier(), glyph = TvGlyph.FolderTree, trailing = "共 ${folder.totalTracks} 首", trailingTone = Teal) {
                                            launchFolderPlayback(folder.id, folder.name, "recursive")
                                        }
                                    }
                                }
                                TvBatchAction(nas, d.tracks, folder = folder, changed = changed)
                            }
                            }
                        }
                    }
                }

                if (childRows.isNotEmpty()) {
                    item(key = "tv_subfolders_head", contentType = "head") {
                        Text(
                            "子文件夹（${d.children.size}）",
                            color = Ink,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = rowHPad, top = 2.dp, bottom = 6.dp),
                        )
                    }
                    keyedItemsIndexed(
                        childRows,
                        key = { idx, row -> "tv_subrow_${idx}_${row.first().id}" },
                        contentType = { _, _ -> "folder_row" },
                    ) { rowIdx, row ->
                        val isLastChildRow = rowIdx == childRows.lastIndex
                        val isPenultimateRow = rowIdx == childRows.lastIndex - 1
                        val lastRowSize = childRows.last().size
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = rowHPad, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(cardGap),
                            verticalAlignment = Alignment.Top,
                        ) {
                            row.forEachIndexed { colIdx, child ->
                                val isFirstChild = rowIdx == 0 && colIdx == 0
                                val isReturnChild = child.id == backTo
                                val isLastChildInLastRow = isLastChildRow && colIdx == row.lastIndex
                                if (isFirstChild) {
                                    DisposableEffect(folder.id, child.id) {
                                        firstChildReady = true
                                        onDispose { firstChildReady = false }
                                    }
                                }
                                if (isLastChildInLastRow) {
                                    DisposableEffect(folder.id, child.id) {
                                        lastRowLastChildReady = true
                                        onDispose { lastRowLastChildReady = false }
                                    }
                                }
                                // 倒数第二行超出最后一行列数时，把向下焦点引导到最后一行末尾卡片，防止从空洞穿透到底部播放栏。
                                val cardModifier = Modifier
                                    .then(if (isFirstChild) Modifier.focusRequester(firstChildFocus) else Modifier)
                                    .then(if (isReturnChild) Modifier.focusRequester(returnChildFocus) else Modifier)
                                    .then(if (isLastChildInLastRow) Modifier.focusRequester(lastRowLastChildFocus) else Modifier)
                                    .then(
                                        when {
                                            isPenultimateRow && colIdx >= lastRowSize && lastRowLastChildReady ->
                                                Modifier.focusProperties { down = lastRowLastChildFocus }
                                            isLastChildRow && d.tracks.isNotEmpty() && firstTrackReady ->
                                                Modifier.focusProperties { down = firstTrackFocus }
                                            else -> Modifier
                                        },
                                    )
                                TvFolderCard(
                                    nas = nas,
                                    node = child,
                                    side = cardSide,
                                    modifier = cardModifier,
                                    onClick = { state.child[folder.id] = child.id; state.track -= folder.id; state.activeId = child.id },
                                )
                            }
                        }
                    }
                }

                if (d.tracks.isNotEmpty()) {
                    item(key = "tv_tracks_head", contentType = "head") {
                        Text(
                            "本层歌曲（${maxOf(folder.directTracks, d.tracks.size)}）",
                            color = Ink,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 6.dp, top = if (childRows.isNotEmpty()) 12.dp else 2.dp, bottom = 6.dp),
                        )
                    }
                    keyedItemsIndexed(d.tracks, "folder_track", NasTrack::identity) { idx, track ->
                        if (idx == 0) {
                            DisposableEffect(folder.id, track.id) {
                                firstTrackReady = true
                                onDispose { firstTrackReady = false }
                            }
                        }
                        val bitmap = rememberSongArt(nas, track.cover, track.title, track.artist, track.album)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FerryTile(
                                modifier = Modifier
                                    .weight(1f)
                                    .then(if (idx == 0) Modifier.focusRequester(firstTrackFocus) else Modifier)
                                    .then(if (track.id == backSong) Modifier.focusRequester(returnTrackFocus) else Modifier),
                                onLongClick = { actingTrack = track },
                                onClick = { state.track[folder.id] = track.id; launchFolderPlayback(folder.id, folder.name, "direct", track.id, 0L) },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = (idx + 1).toString().padStart(2, '0'),
                                        color = Muted,
                                        fontSize = 14.sp,
                                        modifier = Modifier.width(26.dp),
                                    )
                                    FerryCover(track.title, bitmap, Modifier.size(38.dp), radius = 7)
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = track.title,
                                            color = Ink,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val sub = listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · ")
                                        if (sub.isNotBlank()) {
                                            Text(sub, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    MvTag(track.id)
                                    if (track.duration > 0) {
                                        val secs = track.duration / 1000
                                        Text(
                                            text = "%d:%02d".format(secs / 60, secs % 60),
                                            color = Muted,
                                            fontSize = 13.sp,
                                        )
                                    }
                                }
                            }
                            RowActionIcon(
                                label = "更多操作",
                                glyph = TvGlyph.More,
                                tint = Ink.copy(alpha = 0.72f),
                                onClick = { actingTrack = track },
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
private fun TvFolderCard(
    nas: NasConnection,
    node: TvFolderNode,
    side: Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val (focused, light) = rememberFocusLight()
    val shape = RoundedCornerShape(14.dp)

    Column(
        modifier = Modifier.width(side).tapToClick(enabled = LocalCarFrame.current != null, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Surface(
            onClick = onClick,
            modifier = modifier
                .width(side)
                .onFocusChanged { light(it.isFocused) },
            shape = ClickableSurfaceDefaults.shape(OpenShape),
            colors = clearSurfaceColors(),
            border = clearSurfaceBorder(),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 0.98f),
        ) {
            TvFolderSleeve(
                nas = nas,
                node = node,
                focused = focused,
                width = side,
                pocketRadius = 12.dp,
                large = false,
            )
        }
        Column(
            modifier = Modifier.padding(horizontal = 2.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = node.name,
                color = if (focused) Ink else Ink.copy(alpha = 0.88f),
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = buildString {
                if (node.childCount > 0) append("${node.childCount} 个目录 · ")
                append("${node.totalTracks} 首")
                if (node.randomExcluded || node.inheritedExcluded) append(" · 排除随机")
            }
            Text(
                text = sub,
                color = if (focused) Ink.copy(alpha = 0.78f) else Muted,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
