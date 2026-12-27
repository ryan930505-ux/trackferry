package com.trackferry.nativeapp.ui

import android.animation.ValueAnimator
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.data.libraryNumber
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.DesignTokens.Layout as L
import com.trackferry.nativeapp.design.GlassBottomSheet
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.spec
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.network.AdminApiHelper
import kotlinx.coroutines.launch

internal val LocalBatchBar = staticCompositionLocalOf<MutableState<TrackSelection?>?> { null }
private val selectionSaver = Saver<TrackSelection, LongArray>(save = { it.save() }, restore = { TrackSelection(it) })

/** 在页面持有，标题滚出 LazyColumn 时不能卸掉底栏。换页、切标签和退出动画都要交还播放条。 */
@Composable
internal fun rememberTrackSelection(key: String, tracks: List<Track>, paged: Boolean = false, ready: Boolean = true): TrackSelection {
    val selection = rememberSaveable(key, saver = selectionSaver) { TrackSelection() }
    // 首批只供浏览。让恢复的选择继续由 Saver 保存，完整列表到达前不挂底栏、不裁剪。
    if (!ready) return remember { TrackSelection() }
    val host = LocalBatchBar.current
    val visible = LocalTabActive.current
    // 应用被回收后重建时列表还是空的，等第一批歌到了再剔除已选
    val loaded = remember(selection) { booleanArrayOf(false) }
    if (selection.active && visible) {
        SideEffect {
            if (tracks.isNotEmpty() || selection.total > 0) loaded[0] = true
            if (loaded[0]) selection.update(tracks, paged)
        }
        DisposableEffect(selection, host) {
            host?.value = selection
            onDispose { if (host?.value === selection) host.value = null }
        }
        BackHandler { selection.exit() }
    } else if (!visible && selection.active) {
        SideEffect { selection.exit() }
    }
    return selection
}

@Composable
internal fun BatchSelectButton(selection: TrackSelection, tracks: List<Track>, paged: Boolean = false, radius: Dp = L.spaceSmDp, enabled: Boolean = true) {
    val context = LocalContext.current
    val active = selection.active
    if (!active && (tracks.isEmpty() || !AdminApiHelper.rememberIsLive(context.applicationContext as? TrackFerryApp))) return
    val palette = LocalPalette.current
    val fill by animateColorAsState(if (active) palette.stone.copy(alpha = 0.1f) else Color.Transparent,
        if (ValueAnimator.areAnimatorsEnabled()) tween(200) else snap(), label = "BatchToggle")
    Box(Modifier.height(L.chipHeightDp).semantics { selected = active }
        .clickable(enabled = enabled, role = Role.Button, indication = null, interactionSource = remember { MutableInteractionSource() }) {
            if (active) selection.exit()
            else if (!selection.enter(tracks, paged)) Toast.makeText(context, "没有可加入的曲库歌曲", Toast.LENGTH_LONG).show()
        }, contentAlignment = Alignment.Center) {
        Box(Modifier.height(L.folderResumeHeightDp).background(fill, RoundedCornerShape(radius))
            .padding(horizontal = L.spaceXlDp), contentAlignment = Alignment.Center) {
            Text(if (active) "完成" else "多选", color = if (active) palette.stoneHi else if (enabled) palette.ink2 else palette.ink3,
                fontSize = DesignTokens.TypeSize.folderNote, maxLines = 1, softWrap = false)
        }
    }
}

internal class BatchRow(val modifier: Modifier, val enabled: Boolean, val checked: Boolean)

/** 每行只观察自己的勾选状态。普通浏览时不建立交互源，也不解析曲库编号。 */
@Composable
internal fun batchRow(selection: TrackSelection, track: Track): BatchRow? {
    if (!selection.active) return null
    val id = track.libraryNumber() ?: return BatchRow(Modifier, false, false)
    val context = LocalContext.current
    val checked by remember(selection, id) { derivedStateOf(structuralEqualityPolicy()) { selection.contains(id) } }
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val palette = LocalPalette.current
    val tint = when {
        checked -> palette.stone.copy(alpha = if (pressed) 0.15f else 0.1f)
        pressed -> palette.ink.copy(alpha = 0.08f)
        else -> Color.Transparent
    }
    val fill = animateColorAsState(tint, if (ValueAnimator.areAnimatorsEnabled()) tween(200) else snap(), label = "BatchRow")
    val modifier = Modifier.drawBehind {
        val dx = L.spaceLgDp.toPx()
        val dy = L.space2xsDp.toPx()
        drawRoundRect(fill.value, Offset(-dx, dy), Size(size.width + 2 * dx, size.height - 2 * dy), CornerRadius(L.spaceXlDp.toPx()))
    }.semantics { stateDescription = if (checked) "已选中" else "未选中" }
        .toggleable(checked, interactionSource = interactions, indication = null, role = Role.Checkbox) {
            if (!selection.toggle(id)) Toast.makeText(context, "一次最多选 2,000 首", Toast.LENGTH_LONG).show()
        }
    return BatchRow(modifier, true, checked)
}

/** 外层沿用各列表原来的更多按钮宽度，40×44 的勾选区居中画，不挤动文字。 */
@Composable
internal fun BatchCheck(row: BatchRow, slot: Dp) {
    val palette = LocalPalette.current
    val motion = ValueAnimator.areAnimatorsEnabled()
    val fill = animateFloatAsState(if (row.checked) 1f else 0f, if (motion) tween(200) else snap(), label = "BatchFill")
    val tick = animateFloatAsState(if (row.checked) 1f else 0f, if (motion) tween(250) else snap(), label = "BatchTick")
    Box(Modifier.width(slot), contentAlignment = Alignment.Center) {
        if (row.enabled) Canvas(Modifier.requiredSize(L.nowBarCoverSizeDp, L.chipHeightDp)) {
            val stroke = L.folderArtGapDp.toPx()
            val radius = L.controlSecondaryIconDp.toPx() / 2
            drawCircle(palette.stone, radius, alpha = fill.value)
            drawCircle(androidx.compose.ui.graphics.lerp(palette.ink3, palette.stone, fill.value), radius - stroke / 2, style = Stroke(stroke))
            if (tick.value > 0f) {
                val unit = L.space2xlDp.toPx() * (0.6f + 0.4f * tick.value) / 16f
                val path = Path().apply {
                    moveTo(center.x - 4.8f * unit, center.y + 0.2f * unit)
                    lineTo(center.x - 1.6f * unit, center.y + 3.4f * unit)
                    lineTo(center.x + 5f * unit, center.y - 3.2f * unit)
                }
                drawPath(path, palette.inkOnStone, alpha = tick.value,
                    style = Stroke(L.hairlineDp.toPx() * 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

@Composable
internal fun BatchActionBar(selection: TrackSelection) {
    val context = LocalContext.current
    var pending by remember(selection, LocalListSession.current) { mutableStateOf<List<Track>?>(null) }
    BatchBar(selection.count, selection.full, selection.paged, onAll = {
        if (!selection.toggleAll()) Toast.makeText(context, "一次最多选 2,000 首，先加入这些，再选剩下的", Toast.LENGTH_LONG).show()
    }, onCancel = selection::exit, onAdd = {
        val songs = selection.ordered()
        if (songs.isEmpty()) selection.exit() else pending = songs
    })
    pending?.takeIf { it.isNotEmpty() }?.let { songs ->
        BatchAddSheet(songs, onClose = { pending = null }, onDone = selection::exit)
    }
}

@Composable
private fun BatchBar(count: Int, full: Boolean, paged: Boolean, onAll: () -> Unit, onCancel: () -> Unit, onAdd: () -> Unit) {
    val palette = LocalPalette.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // 按最长状态留空间，选中数变化时按钮不跳。十个按钮汉字，计数含四位数约六个字宽。
        val density = LocalDensity.current
        val normal = DesignTokens.TypeSize.folderNote
        val letters = 16
        val rounding = L.hairlineDp * 3
        val normalPadding = L.space3xlDp + L.spaceSmDp + L.spaceMdDp * 4 + L.space3xlDp * 2
        val compact = with(density) { normal.toDp() * letters + normalPadding + rounding > maxWidth }
        // 同网页 batch-tracks.css，放不下先收内边距，最后才限制放大。
        val left = if (compact) L.spaceLgDp else L.space3xlDp
        val right = if (compact) L.spaceXsDp else L.spaceSmDp
        val allPad = if (compact) L.spaceXsDp else L.spaceMdDp
        val fixed = left + right + (allPad + L.spaceMdDp + left) * 2 + rounding
        val font = with(density) {
            val limit = ((maxWidth - fixed) / letters).coerceAtLeast(L.hairlineDp)
            if (normal.toDp() <= limit) normal else limit.toSp()
        }
        val style = TextStyle(fontSize = font, fontWeight = FontWeight(520))
        NowBarSurface(Modifier.fillMaxWidth().height(L.nowBarHeightDp)
            // 点击计数或按钮之间的空白不能勾到底下的歌。
            .pointerInput(Unit) { detectTapGestures(onTap = {}) }
            .spec("library.batch", L.nowBarRadiusDp, style, left, right)) {
            Row(Modifier.fillMaxSize().background(palette.bg.copy(alpha = 0.72f)).padding(start = left, end = right),
                verticalAlignment = Alignment.CenterVertically) {
                Text("已选 $count 首", style = style, color = palette.ink, maxLines = 1, softWrap = false,
                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                BatchAction(if (full) "取消全选" else if (paged) "全选本页" else "全选", onAll, font, allPad)
                BatchAction("取消", onCancel, font, L.spaceMdDp)
                BatchAction("加入歌单", onAdd, font, left, primary = true, enabled = count > 0)
            }
        }
    }
}

@Composable
private fun BatchAction(label: String, onClick: () -> Unit, font: TextUnit, pad: Dp, primary: Boolean = false, enabled: Boolean = true) {
    val palette = LocalPalette.current
    Box(Modifier.height(L.chipHeightDp).alpha(if (enabled) 1f else 0.42f).clip(RoundedCornerShape(L.chipRadiusDp))
        .background(if (primary) palette.stone else Color.Transparent).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = pad), contentAlignment = Alignment.Center) {
        Text(
            label,
            // 按钮都是全角汉字。整字宽度向上留出像素取整的余量，内边距单独保留。
            modifier = Modifier.width(with(LocalDensity.current) { font.toDp() * label.length } + L.hairlineDp),
            style = TextStyle(fontSize = font, lineHeight = font * (DesignTokens.TypeSize.folderNoteLineHeight.value / DesignTokens.TypeSize.folderNote.value)),
            textAlign = TextAlign.Center,
            color = if (primary) palette.inkOnStone else palette.ink2,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun BatchAddSheet(songs: List<Track>, onClose: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val write = remember { PlaylistWriteState() }
    var minimized by remember { mutableStateOf(false) }
    // 收起后切标签，这里会卸掉。写入照样做完，结果改用底部提示。
    val open = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) { onDispose { open[0] = false } }
    val busy by write.busy
    val close = { if (busy) minimized = true else onClose() }
    if (minimized) {
        NowBarSurface(Modifier.fillMaxWidth().height(L.nowBarHeightDp).clickable { minimized = false }) {
            Box(Modifier.fillMaxSize().background(LocalPalette.current.sheetSolid), contentAlignment = Alignment.Center) {
                Text(if (busy) "正在加入 ${songs.size} 首 · 查看进度" else "写入未完成 · 查看结果", color = LocalPalette.current.ink)
            }
        }
        return
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        GlassBottomSheet(visible = true, title = write.title ?: "把已选的 ${songs.size} 首歌加入", onDismiss = close) {
            androidx.compose.foundation.layout.Column {
                if (busy) PwaButton("正在加入 ${songs.size} 首…  收起", onClick = close, small = true)
                AddToPlaylistSheetContent(playlists = emptyList(), track = songs.first(), batchTracks = songs,
                    write = write, isOpen = { open[0] }, onPickPlaylist = {},
                    onCompleted = { Toast.makeText(context, it, Toast.LENGTH_LONG).show(); onDone() })
            }
        }
    }
}

@Composable
internal fun FolderAddAll(folderId: String, count: Int, enabled: Boolean) {
    val context = LocalContext.current
    val app = context.applicationContext as? TrackFerryApp ?: return
    if (!AdminApiHelper.rememberIsLive(app) || count <= 0) return
    val active = LocalTabActive.current
    val session = LocalListSession.current
    val scope = key(folderId, session, active) { rememberCoroutineScope() }
    var pending by remember(folderId, session, active) { mutableStateOf<List<Track>?>(null) }
    var loading by remember(folderId, session, active) { mutableStateOf(false) }
    fun notify(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    val limitMessage = "一次最多加入 2,000 首，请进入子目录操作"
    PwaButton(if (loading) "正在读取…" else "加入歌单", small = true, enabled = enabled && !loading, onClick = {
        if (count > selectionLimit) notify(limitMessage) else {
            loading = true
            scope.launch {
                try {
                    app.networkRepository.loadFolderDetail(folderId, recursive = true).onSuccess {
                        val songs = libraryRows(it.tracks).values.toList()
                        when {
                            songs.isEmpty() -> notify("没有可加入的曲库歌曲")
                            songs.size > selectionLimit -> notify(limitMessage)
                            else -> pending = songs
                        }
                    }.onFailure { notify(it.message ?: "暂时读不到这个目录") }
                } finally { loading = false }
            }
        }
    })
    if (active) pending?.let { songs ->
        BatchAddSheet(songs, onClose = { pending = null }, onDone = { pending = null })
    }
}

@Composable
internal fun AcquireAll(tracks: List<Track>, minHeight: Dp? = null) {
    val context = LocalContext.current
    val app = context.applicationContext as? TrackFerryApp ?: return
    if (tracks.isEmpty() || !AdminApiHelper.rememberIsLive(app) || LocalListening.current) return
    val scope = rememberCoroutineScope()
    var ready by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(app) {
        ready = AdminApiHelper.requestJson(app, "GET", "/api/acquire").getOrNull()?.optJSONObject("status")?.optBoolean("ready") == true
    }
    if (!ready) return
    PwaButton(if (busy) "正在提交…" else "全部转存（${tracks.size} 首）", kind = PwaBtnKind.Quiet, small = true, minHeight = minHeight, enabled = !busy, onClick = {
        busy = true
        scope.launch {
            try {
                val result = app.networkRepository.acquireTracks(tracks)
                Toast.makeText(context, result.getOrElse { it.message ?: "暂时无法批量转存" }, Toast.LENGTH_LONG).show()
            } finally { busy = false }
        }
    })
}
