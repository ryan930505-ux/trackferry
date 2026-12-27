package com.trackferry.nativeapp.ui

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.core.clockText
import com.trackferry.nativeapp.core.dayText
import com.trackferry.nativeapp.core.ListRules
import com.trackferry.nativeapp.core.SourceCatalog
import com.trackferry.nativeapp.design.TfSwitch
import com.trackferry.nativeapp.network.AdminApiHelper
import com.trackferry.nativeapp.network.ListAbout
import com.trackferry.nativeapp.data.inLibrary
import com.trackferry.nativeapp.network.AdminApiException
import com.trackferry.nativeapp.network.LiveFlow
import com.trackferry.nativeapp.network.LiveSnapshot
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.trackferry.nativeapp.core.EqPresets
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.GlassBottomSheet
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfSlider
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.model.CommentItem
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.PlayHistoryEntry
import com.trackferry.nativeapp.model.PlaybackSnapshot
import com.trackferry.nativeapp.model.Playlist
import com.trackferry.nativeapp.model.PlaylistSource
import com.trackferry.nativeapp.design.spec
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.trackferry.nativeapp.model.QualityTier
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.player.EqState
import com.trackferry.nativeapp.stage.CoverArtwork
import java.util.Calendar
import java.util.Locale

/**
 * 全局多级弹窗路由栈节点：
 * 栈顶决定当前唯一渲染的 `GlassBottomSheet`，栈深度 > 1 时自动展示左上角返回按钮。
 */
sealed interface SheetRoute {
    /** 有写入还没回来，这时不让关。 */
    val writing: Boolean get() = false
    data object Experience : SheetRoute
    data object PlaybackMembers : SheetRoute
    data object PlayerSettings : SheetRoute
    data object Sound : SheetRoute
    data object Sleep : SheetRoute
    data object Account : SheetRoute
    data object Downloads : SheetRoute
    data object Queue : SheetRoute
    data object Eq : SheetRoute
    data class Quality(val track: Track? = null) : SheetRoute
    /** [at]：从哪条热评气泡点进来的，抽屉停在那一条；空则从第一条开始。 */
    data class Comments(val at: String? = null) : SheetRoute
    data object Output : SheetRoute
    data object SwitchOutput : SheetRoute
    data object Theme : SheetRoute
    data object HideVoiceHint : SheetRoute
    data object History : SheetRoute
    data class TrackMenu(
        val track: Track,
        val entryStart: (() -> Unit)? = null,
        val fromPlaylistName: String? = null,
        val removeEntry: (() -> Unit)? = null,
        val searchOnline: Boolean? = null,
    ) : SheetRoute
    class AddToPlaylist(val track: Track) : SheetRoute {
        internal val write = PlaylistWriteState()
        override val writing get() = write.busy.value
    }
    class CreatePlaylist(val pendingTrack: Track? = null, val initial: String = "local") : SheetRoute {
        internal val write = PlaylistWriteState()
        override val writing get() = write.busy.value
    }
    data class RecordDetail(val entry: PlayHistoryEntry) : SheetRoute
}

enum class ThemeModeOption(val label: String) {
    System("跟随系统"),
    Light("浅色"),
    Dark("深色"),
}

internal data class ThemePresetCardMeta(
    val preset: ThemePreset,
    val note: String,
    val swatches: List<Color>,
)

internal val LIGHT_THEME_CARDS = listOf(
    ThemePresetCardMeta(
        preset = ThemePreset.Mist,
        note = "清冷微青与琉璃海青",
        swatches = listOf(Color(0xFFEFF4F3), Color(0xFF152328), Color(0xFF3C7C86)),
    ),
    ThemePresetCardMeta(
        preset = ThemePreset.Paper,
        note = "温润纸色与朱砂锦鲤橘",
        swatches = listOf(Color(0xFFF7F3EB), Color(0xFF26211C), Color(0xFFA8613A)),
    ),
)

internal val DARK_THEME_CARDS = listOf(
    ThemePresetCardMeta(
        preset = ThemePreset.Night,
        note = "深青夜水与琥珀灯火",
        swatches = listOf(Color(0xFF0D1417), Color(0xFFF6F3EC), Color(0xFFF4C95D)),
    ),
    ThemePresetCardMeta(
        preset = ThemePreset.Obsidian,
        note = "暗室 OLED 极净黑底",
        swatches = listOf(Color(0xFF040506), Color(0xFFF2F0EA), Color(0xFFF0C050)),
    ),
)

internal fun formatTrackDurationText(ms: Long): String {
    if (ms <= 0L) return ""
    val totalSec = (ms / 1000L).toInt()
    val min = totalSec / 60
    val sec = totalSec % 60
    return String.format(Locale.US, "%d:%02d", min, sec)
}

internal fun formatHistoryMoment(playedAtMs: Long): String = "${dayText(playedAtMs)} ${clockText(playedAtMs)}"

/**
 * 统一弹窗选项行规范（1:1 对齐 `web/src/app.css:957-961` `.picks button`）：
 * - 未选中：完全透明无卡片背景、无边框；
 * - 选中态：圆角 24dp 柔亮悬浮胶囊底 + 极淡描边 + 文字保持主色 + 右侧 `stone` 色对勾。
 */
@Composable
internal fun SheetOptionRow(
    selected: Boolean = false,
    showCheckWhenSelected: Boolean = true,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(DesignTokens.Layout.controlSecondaryIconDp)
    val bgColor = if (selected) {
        if (palette.isDark) palette.ink.copy(alpha = 0.11f) else palette.sheetSolid.copy(alpha = 0.88f)
    } else {
        Color.Transparent
    }
    val borderMod = if (selected) {
        Modifier.border(
            width = DesignTokens.Glass.borderWidth,
            color = palette.ink.copy(alpha = if (palette.isDark) 0.12f else 0.08f),
            shape = shape,
        )
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = DesignTokens.Layout.listenOptionHeightDp)
            .clip(shape)
            .background(bgColor)
            .then(borderMod)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = DesignTokens.Layout.space2xlDp, vertical = DesignTokens.Layout.trackCoverRadiusDp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        if (selected && showCheckWhenSelected) {
            Spacer(Modifier.width(DesignTokens.Layout.playerCoverRadiusDp))
            TfVectorIcon(icon = TfIcon.Check, tint = palette.stone, size = DesignTokens.Layout.gutterDp)
        }
    }
}

/**
 * 1. 播放列表抽屉（严格对齐 `Queue.tsx`）
 */
@Composable
fun QueueBottomSheet(
    visible: Boolean,
    playback: PlaybackSnapshot,
    outputName: String = "本机",
    playlistName: String = "",
    onDismiss: () -> Unit,
    showBack: Boolean = false,
    onBack: (() -> Unit)? = null,
    onSelectIndex: (Int) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onRemoveItem: (Int) -> Unit,
    onKeepCurrentOnly: () -> Unit,
    onStopPlayback: () -> Unit,
) {
    GlassBottomSheet(
        visible = visible,
        title = "播放列表",
        bodyPadding = DesignTokens.Layout.spaceLgDp,
        onDismiss = onDismiss,
        showBack = showBack,
        onBack = onBack,
    ) {
        QueueSheetContent(
            resetKey = visible,
            playback = playback,
            outputName = outputName,
            playlistName = playlistName,
            onDismiss = onDismiss,
            onSelectIndex = onSelectIndex,
            onMoveItem = onMoveItem,
            onRemoveItem = onRemoveItem,
            onKeepCurrentOnly = onKeepCurrentOnly,
            onStopPlayback = onStopPlayback,
        )
    }
}

internal data class QueuePrep(val label: String, val source: String, val origin: String, val dead: Boolean)

internal fun queuePrep(raw: JSONObject?): QueuePrep? {
    val label = when (raw?.optString("state")) {
        "ready" -> "已备好"
        "asking" -> "在准备"
        "dead" -> "放不了"
        else -> ""
    }
    val actual = raw?.optJSONObject("as")
    if (actual == null && label.isEmpty()) return null
    return QueuePrep(label, actual?.optString("source").orEmpty(), actual?.optString("origin").orEmpty(),
        raw?.optString("state") == "dead")
}

private data class PrepSong(val key: String, val title: String, val artist: String)

internal fun Track.prepKey(): String {
    if (inLibrary() || id.startsWith("remote-") || id.isBlank()) return ""
    val key = id.removePrefix("online:")
    return if (':' in key) key else "$sourceKey:$key"
}

private fun Track.prepSong() = PrepSong(prepKey(), title, artist)

@Composable
private fun rememberQueuePrep(app: TrackFerryApp?, rows: Sequence<PrepSong>): Map<String, QueuePrep?> {
    val asked = rows.filter { it.key.isNotBlank() }.take(12).toList()
    var prep by remember(asked) { mutableStateOf<Map<String, QueuePrep?>>(emptyMap()) }
    LaunchedEffect(app, asked) {
        if (app == null || asked.isEmpty()) return@LaunchedEffect
        val songs = JSONArray()
        for (song in asked) songs.put(JSONObject().put("key", song.key).put("title", song.title).put("artist", song.artist))
        val body = JSONObject().put("songs", songs)
        while (true) {
            // 查询只是补充信息。网络失败时保留上次的结果，等下次轮询。
            playbackResult { AdminApiHelper.requestJson(app, "POST", "/api/online/prepared", body).getOrThrow() }
                .onSuccess { root -> prep = asked.associate { it.key to queuePrep(root.optJSONObject(it.key)) } }
            delay(4_000L)
        }
    }
    return prep
}

private data class RemoteQueueRow(
    val key: String,
    val title: String,
    val artist: String,
    val coverUrl: String?,
    val durationMs: Long,
    val source: String,
    val origin: String,
    val online: String,
    val prep: QueuePrep?,
    val automatic: Boolean,
    val wish: Long,
    val slotAt: Int,
    val slotId: Long,
)

@Composable
internal fun QueueSheetContent(
    resetKey: Any?,
    playback: PlaybackSnapshot,
    outputName: String = "本机",
    playlistName: String = "",
    outputTarget: OutputTarget? = null,
    onDismiss: () -> Unit,
    onSelectIndex: (Int) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onRemoveItem: (Int) -> Unit,
    onKeepCurrentOnly: () -> Unit,
    onStopPlayback: () -> Unit,
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? TrackFerryApp }
    val isLive = AdminApiHelper.rememberIsLive(app)
    if (outputTarget != null && outputTarget.kind == OutputKind.XiaoAi && isLive && app != null) {
        SpeakerQueueSheetContent(
            app = app,
            deviceId = outputTarget.id,
            deviceName = outputTarget.name,
            playback = playback,
            onDismiss = onDismiss,
            onStopPlayback = onStopPlayback,
        )
        return
    }
    val palette = LocalPalette.current
    var editingOrder by remember(resetKey) { mutableStateOf(false) }
    var showKept by remember(resetKey) { mutableStateOf(false) }
    val kept = app?.playbackController?.listening?.kept?.collectAsState()?.value.orEmpty()
        .takeIf { playback.outputTargetId == "local" }.orEmpty()

    val currentTrack = playback.currentTrack
    // 「接下来」按 ListRules 排（各端同一份规则），一次显示 ListRules.PAGE 首，滑到底再加；调整顺序时只列当前之后的
    var shown by remember(resetKey) { mutableIntStateOf(ListRules.PAGE) }
    val reorderableIndices = remember(playback.queue.size, playback.currentIndex) {
        reorderableQueueIndices(playback.queue.size, playback.currentIndex)
    }
    val comingAll = remember(playback.queue, playback.currentIndex, playback.playMode, editingOrder, reorderableIndices) {
        val order = if (editingOrder) reorderableIndices
        else ListRules.upcoming(playback.queue.size, playback.currentIndex, playback.playMode.wire)
        order.map { it to playback.queue[it] }
    }
    val tvEdit = app?.playbackController?.tvQueueEdit?.collectAsState()?.value
        ?.takeIf { it.first == playback.outputTargetId }?.second
    val upcomingEntries = comingAll.take(shown)
    val prepared = rememberQueuePrep(app.takeIf { isLive },
        listOfNotNull(currentTrack).asSequence().map { it.prepSong() } + upcomingEntries.asSequence().map { it.second.prepSong() })

    Column(modifier = Modifier.fillMaxWidth()) {
        QueueHead(outputName, playlistName, playback.playMode.label, playback.queue.size)
        if (playback.outputTargetId == "local" && playback.queue.isNotEmpty()) {
            ListAboutBlock(
                remember(outputName, playlistName, playback.playMode) { hereAbout(outputName, playlistName, playback.playMode.wire) },
                Modifier.padding(horizontal = DesignTokens.Layout.space3xlDp),
            )
        }

        // 工具栏（1:1 复刻 app.css:1115-1119 .q-tools：7dp 微圆角浅底无边框按钮，不用垃圾药丸胶囊）
        val showReorder = showQueueReorderButton(playback.queue.size, playback.currentIndex, editingOrder)
        if ((playback.queue.size > 1 || showReorder || kept.isNotEmpty() && currentTrack != null) && playback.outputTargetId == "local") {
            Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
            androidx.compose.foundation.layout.FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = DesignTokens.Layout.space3xlDp),
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xlDp),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
            ) {
                if (showReorder) QueueTool(if (editingOrder) "完成排序" else "调整顺序", editingOrder) { editingOrder = !editingOrder }
                if (playback.queue.size > 1) QueueTool("仅保留当前曲目") {
                    editingOrder = false
                    onKeepCurrentOnly()
                }
                if (kept.isNotEmpty() && currentTrack != null) QueueTool("原来的列表", showKept) { showKept = !showKept }
            }
            Spacer(Modifier.height(DesignTokens.Layout.spaceLgDp))
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = DesignTokens.Layout.controlPlayMaxWidthDp + DesignTokens.Layout.chipHeightDp),
        ) {
            // 没有在放的时候直接列出来，同网页
            if (kept.isNotEmpty() && (showKept || currentTrack == null)) {
                item(key = "section-kept") { QueueHeading("原来的列表") }
                keyedItems(kept, key = { "kept-${it.id}" }) { x ->
                    val name = x.list.ifBlank { x.track.title }
                    val back = { showKept = false; app?.playbackController?.putBack(x.id); Unit }
                    QueueSongRow(
                        artwork = x.track.artwork,
                        coverUrl = x.track.coverUrl,
                        title = name,
                        note = (if (x.total > 1) "第 ${x.index + 1} 首，共 ${x.total} 首　" else "") + x.track.title,
                        onPlay = back,
                        playLabel = "放回$name",
                    ) {
                        Text(
                            "放回", color = palette.stone, fontSize = DesignTokens.TypeSize.body,
                            modifier = Modifier.clickable(onClick = back).padding(DesignTokens.Layout.space3xlDp).clearAndSetSemantics { },
                        )
                    }
                }
            }
            if (currentTrack != null) {
                item(key = "current-${currentTrack.id}") {
                    QueueSongRow(
                        artwork = currentTrack.artwork,
                        coverUrl = currentTrack.coverUrl,
                        title = currentTrack.title,
                        note = currentTrack.artist,
                        source = currentTrack.sourceKey.trim().takeUnless { it == "library" || it == "missing" }.orEmpty(),
                        origin = currentTrack.origin,
                        prep = prepared[currentTrack.prepKey()],
                        busy = tvEdit == playback.currentIndex,
                        enabled = tvEdit == null,
                        current = true,
                        playing = playback.isPlaying,
                        onRemove = if (playback.queue.size > 1) ({ onRemoveItem(playback.currentIndex) }) else null,
                    )
                }
            }

            if (upcomingEntries.isNotEmpty()) {
                item(key = "section-next") { QueueHeading("接下来") }
                keyedItemsIndexed(upcomingEntries, key = { pos, (origIdx, t) -> "${t.id}_${origIdx}_$pos" }) { pos, (origIdx, track) ->
                    QueueSongRow(
                        artwork = track.artwork,
                        coverUrl = track.coverUrl,
                        title = track.title,
                        note = listOf(track.artist, formatTrackDurationText(track.durationMs)).filter { it.isNotBlank() }.joinToString("　"),
                        source = track.sourceKey.trim().takeUnless { it == "library" || it == "missing" }.orEmpty(),
                        origin = track.origin,
                        prep = prepared[track.prepKey()],
                        busy = tvEdit == origIdx,
                        enabled = tvEdit == null,
                        onPlay = { onSelectIndex(origIdx) },
                        onRemove = { onRemoveItem(origIdx) },
                    ) {
                        if (editingOrder) {
                            QueueMoveButton("↑", "上移${track.title}", pos > 0) { onMoveItem(origIdx, upcomingEntries[pos - 1].first) }
                            Spacer(Modifier.width(DesignTokens.Layout.folderBarDp))
                            QueueMoveButton("↓", "下移${track.title}", pos < upcomingEntries.lastIndex) { onMoveItem(origIdx, upcomingEntries[pos + 1].first) }
                        }
                    }
                }
                if (comingAll.size > shown) item(key = "more-$shown") {
                    LaunchedEffect(Unit) { shown += ListRules.PAGE }
                }
            } else {
                item(key = "empty-queue") { QueueNone(if (currentTrack != null) "后面没有歌了" else "没有在放的歌") }
            }
        }

        if (playback.queue.isNotEmpty()) {
            QueueStopButton {
                onStopPlayback()
                onDismiss()
            }
        }
        if (upcomingEntries.isNotEmpty()) QueueTip()
    }
}

/** 当前曲目之后真正可以调整顺序的曲目下标，对应网页 HereQueue 的 pending。 */
internal fun reorderableQueueIndices(queueSize: Int, currentIndex: Int): List<Int> =
    if (currentIndex in 0 until queueSize) ((currentIndex + 1) until queueSize).toList() else emptyList()

/** 未进入编辑态时只按实际可排序首数决定入口；进入编辑态后始终保留「完成排序」。 */
internal fun showQueueReorderButton(queueSize: Int, currentIndex: Int, editingOrder: Boolean): Boolean =
    editingOrder || (currentIndex in 0 until queueSize && queueSize - currentIndex > 2)

/** 顶行：左边「本机　歌单名」，右边「顺序循环　N 首」；没有歌时不写首数（网页 `.q-of`）。 */
@Composable
private fun QueueHead(where: String, list: String, mode: String, total: Int) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DesignTokens.Layout.space3xlDp)
            .padding(bottom = DesignTokens.Layout.spaceLgDp),
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space3xlDp),
    ) {
        Text(
            text = listOf(where, list).filter { it.isNotBlank() }.joinToString("　"),
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.folderNote,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = listOf(mode, if (total > 0) "$total 首" else "").filter { it.isNotBlank() }.joinToString("　"),
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.folderNote,
            maxLines = 1,
        )
    }
}

@Composable
private fun QueueHeading(text: String) {
    Text(
        text = text,
        color = LocalPalette.current.ink2,
        fontSize = DesignTokens.TypeSize.caption,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(
            start = DesignTokens.Layout.space3xlDp,
            top = DesignTokens.Layout.spaceLgDp,
            bottom = DesignTokens.Layout.space2xsDp,
        ),
    )
}

/** 播放列表里的一首：本机和音箱共用（网页 `.q-song` 和 `.q-x`）。 */
@Composable
internal fun QueueSongRow(
    artwork: com.trackferry.nativeapp.model.ArtworkPalette,
    coverUrl: String?,
    title: String,
    note: String,
    source: String = "",
    origin: String = "",
    current: Boolean = false,
    playing: Boolean = false,
    enabled: Boolean = true,
    busy: Boolean = false,
    prep: QueuePrep? = null,
    onPlay: (() -> Unit)? = null,
    playLabel: String = "现在放$title",
    onRemove: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(DesignTokens.Layout.gutterDp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DesignTokens.Layout.space2xsDp)
            .clip(shape)
            .background(if (current) palette.ink.copy(alpha = 0.12f) else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = DesignTokens.Layout.announceRowDp)
                .clip(shape)
                .then(if (onPlay != null) Modifier.clickable(enabled = enabled, onClickLabel = playLabel, role = Role.Button, onClick = onPlay) else Modifier)
                .padding(start = DesignTokens.Layout.spaceXlDp, top = DesignTokens.Layout.spaceSmDp, bottom = DesignTokens.Layout.spaceSmDp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(contentAlignment = Alignment.Center) {
                CoverArtwork(
                    artwork = artwork,
                    size = DesignTokens.Layout.chipHeightDp,
                    cornerRadius = DesignTokens.Layout.folderIndentDp,
                    coverUrl = coverUrl,
                )
                if (playing) {
                    Box(
                        modifier = Modifier
                            .size(DesignTokens.Layout.chipHeightDp)
                            .clip(RoundedCornerShape(DesignTokens.Layout.folderIndentDp))
                            .background(Color.Black.copy(alpha = 0.5f)),
                        contentAlignment = Alignment.Center,
                    ) { QueueEqBars(tint = Color.White) }
                }
            }
            Spacer(Modifier.width(DesignTokens.Layout.folderGlyphSmallDp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = if (current) palette.stone else palette.ink,
                    fontSize = DesignTokens.TypeSize.pickTitle,
                    lineHeight = DesignTokens.TypeSize.pickTitleLineHeight,
                    fontWeight = FontWeight(520),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
                ) {
                    val actual = prep?.takeIf { it.source.isNotBlank() }
                    val badge = actual?.source ?: source
                    if (badge.isNotBlank()) {
                        SourceBadgeIcon(source = badge, origin = (actual?.origin ?: origin).ifBlank { null }, size = DesignTokens.Layout.folderGlyphDp)
                    }
                    Text(
                        text = note,
                        color = if (prep?.dead == true) palette.bad else palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption,
                        lineHeight = DesignTokens.TypeSize.captionLineHeight,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (prep != null && prep.label.isNotBlank()) Text(
                        prep.label, color = if (prep.dead) palette.bad else palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption, maxLines = 1,
                    )
                }
            }
        }
        trailing()
        if (busy) {
            Box(Modifier.size(DesignTokens.Layout.folderChildArtDp, DesignTokens.Layout.searchBoxHeightDp), contentAlignment = Alignment.Center) {
                PlaybackSpinner()
            }
        } else if (onRemove != null) {
            Box(
                modifier = Modifier
                    .size(DesignTokens.Layout.folderChildArtDp, DesignTokens.Layout.searchBoxHeightDp)
                    .clip(CircleShape)
                    .semantics { contentDescription = if (current) "移出$title，放下一首" else "移出$title" }
                    .clickable(enabled = enabled, role = Role.Button, onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) {
                TfVectorIcon(icon = TfIcon.Close, tint = palette.ink2, size = DesignTokens.Layout.folderGlyphDp)
            }
        }
    }
}

/** 播放列表顶上的小按钮（网页 `.q-tools button`）。 */
@Composable
private fun QueueTool(text: String, pressed: Boolean = false, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = DesignTokens.Layout.folderTouchDp)
            .clip(RoundedCornerShape(DesignTokens.Layout.folderTagRadiusDp))
            .background(palette.ink.copy(alpha = if (pressed) 0.15f else 0.07f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = DesignTokens.Layout.folderIndentDp, vertical = DesignTokens.Layout.spaceSmDp),
    ) {
        Text(text = text, color = palette.ink, fontSize = DesignTokens.TypeSize.caption)
    }
}

@Composable
private fun QueueMoveButton(mark: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Box(
        modifier = Modifier
            .size(DesignTokens.Layout.folderTouchDp)
            .clip(CircleShape)
            .semantics { contentDescription = label }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(mark, color = if (enabled) palette.ink else palette.ink3.copy(alpha = 0.35f), fontSize = DesignTokens.TypeSize.body)
    }
}

/** 列表空着时居中的一句话（网页 `.q-none`）。 */
@Composable
private fun QueueNone(text: String) {
    Text(
        text = text,
        color = LocalPalette.current.ink2,
        fontSize = DesignTokens.TypeSize.body,
        lineHeight = DesignTokens.TypeSize.bodyLineHeight,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DesignTokens.Layout.space3xlDp)
            .padding(top = DesignTokens.Layout.sheetHandleWidthDp, bottom = DesignTokens.Layout.space5xlDp),
    )
}

@Composable
private fun QueueStopButton(onClick: () -> Unit) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(DesignTokens.Layout.deviceIconDp)
    Row(
        modifier = Modifier
            .padding(top = DesignTokens.Layout.spaceXlDp, start = DesignTokens.Layout.space2xsDp, end = DesignTokens.Layout.space2xsDp)
            .fillMaxWidth()
            .heightIn(min = DesignTokens.Layout.trackCoverSizeDp + DesignTokens.Layout.space2xsDp)
            .clip(shape)
            .background(palette.ink.copy(alpha = if (palette.isDark) 0.14f else 0.08f))
            .clickable(role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(DesignTokens.Layout.spaceXlDp)
                .clip(RoundedCornerShape(DesignTokens.Layout.space2xsDp))
                .background(palette.ink),
        )
        Text("停止播放", color = palette.ink, fontSize = DesignTokens.TypeSize.pickTitle, fontWeight = FontWeight(560))
    }
}

@Composable
private fun QueueTip() {
    Text(
        text = "移出只影响这次播放，不会动歌单和曲库。",
        color = LocalPalette.current.ink2,
        fontSize = DesignTokens.TypeSize.folderSmall,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DesignTokens.Layout.space3xlDp)
            .padding(top = DesignTokens.Layout.spaceLgDp, bottom = DesignTokens.Layout.spaceXsDp),
    )
}

@Composable
private fun QueueEqBars(tint: Color) {
    val transition = rememberInfiniteTransition(label = "QueueEq")
    val b1 by transition.animateFloat(0.25f, 1f, infiniteRepeatable(tween(420), RepeatMode.Reverse), label = "q1")
    val b2 by transition.animateFloat(0.9f, 0.25f, infiniteRepeatable(tween(540), RepeatMode.Reverse), label = "q2")
    val b3 by transition.animateFloat(0.4f, 0.95f, infiniteRepeatable(tween(480), RepeatMode.Reverse), label = "q3")
    Canvas(modifier = Modifier.size(width = 12.dp, height = 13.dp)) {
        val bw = 2.dp.toPx()
        val gap = 2.dp.toPx()
        listOf(b1, b2, b3).forEachIndexed { idx, frac ->
            val x = idx * (bw + gap) + bw / 2f
            drawLine(
                color = tint,
                start = Offset(x, size.height),
                end = Offset(x, size.height * (1f - frac)),
                strokeWidth = bw,
                cap = StrokeCap.Round,
            )
        }
    }
}

/**
 * 2. 曲目更多操作抽屉（严格对齐 `TrackMenu.tsx` & `app.css:1041-1045`）：
 * - 输出选择行「播放到 本机 ▾」可原地展开，不再压入二级 `Output` 弹窗；
 * - 双并排大按钮最小高度 52dp、圆角 20dp（左：反色 `ink` 底 + `inkInv` 字，右：液态玻璃高亮底）；
 * - 下方列表项统一最小高度 58dp、圆角 20dp、内边距 14dp/10dp。
 */
@Composable
fun TrackMenuBottomSheet(
    visible: Boolean,
    track: Track?,
    targets: List<OutputTarget>,
    playback: PlaybackSnapshot,
    liveSnapshot: LiveSnapshot = LiveSnapshot(),
    onDismiss: () -> Unit,
    showBack: Boolean = false,
    onBack: (() -> Unit)? = null,
    onSelectTarget: (String) -> Unit,
    onPlayNow: (Track) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToTail: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onViewAlbum: (Track) -> Unit,
    onViewArtist: (Track) -> Unit,
) {
    val subtitle = remember(track) {
        if (track == null) ""
        else listOf(track.artist, formatTrackDurationText(track.durationMs)).filter { it.isNotBlank() }.joinToString("　")
    }

    GlassBottomSheet(
        visible = visible && track != null,
        title = track?.title.orEmpty(),
        subtitle = subtitle,
        subtitleMaxLines = 2,
        onDismiss = onDismiss,
        showBack = showBack,
        onBack = onBack,
    ) {
        if (track == null) return@GlassBottomSheet
        TrackMenuSheetContent(
            track = track,
            targets = targets,
            playback = playback,
            liveSnapshot = liveSnapshot,
            onDismiss = onDismiss,
            onSelectTarget = onSelectTarget,
            onPlayNow = onPlayNow,
            onPlayNext = onPlayNext,
            onAddToTail = onAddToTail,
            onAddToPlaylist = onAddToPlaylist,
            onViewAlbum = onViewAlbum,
            onViewArtist = onViewArtist,
        )
    }
}

@Composable
internal fun TrackMenuSheetContent(
    track: Track,
    targets: List<OutputTarget>,
    playback: PlaybackSnapshot,
    liveSnapshot: LiveSnapshot = LiveSnapshot(),
    onDismiss: () -> Unit,
    onSelectTarget: (String) -> Unit,
    onPlayNow: (Track) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToTail: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onWatchMv: ((Track) -> Unit)? = null,
    onToggleFavorite: ((Track) -> Unit)? = null,
    onOpenVersions: (() -> Unit)? = null,
    fromPlaylistName: String? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    entryMenu: Boolean = false,
    searchOnline: Boolean? = null,
    onAcquireEntry: ((Track) -> Unit)? = null,
    onSearchTrack: ((Track) -> Unit)? = null,
    onViewAlbum: (Track) -> Unit,
    onViewArtist: (Track) -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? TrackFerryApp }
    val scope = rememberCoroutineScope()
    var acquireNote by remember(track.id) { mutableStateOf<String?>(null) }
    var acquireBusy by remember(track.id) { mutableStateOf(false) }
    val missing = track.sourceKey == "missing"
    val isOnlineTrack = !missing && (searchOnline ?: if (entryMenu) track.id.toLongOrNull() == null && track.sourceKey != "library"
        else track.sourceKey != "library" && track.sourceKey.isNotBlank())
    val localSong = !missing && !isOnlineTrack
    val canAcquire = isOnlineTrack || (entryMenu && missing && track.title.isNotBlank())
    val session = LocalListSession.current
    val isLive = AdminApiHelper.rememberIsLive(app)
    val listen = LocalListening.current
    var acquireReady by remember(app, canAcquire, listen, isLive) { mutableStateOf(!entryMenu && canAcquire && !listen && !isLive) }
    LaunchedEffect(app, canAcquire, listen, isLive) {
        acquireReady = when {
            !canAcquire || listen || app == null -> false
            !isLive -> !entryMenu
            else -> AdminApiHelper.requestJson(app, "GET", "/api/acquire")
                .getOrNull()?.optJSONObject("status")?.optBoolean("ready", false) == true
        }
    }
    val artists = remember(track.artist) { artistCredits(track.artist).second }
    val glassHiBg = if (palette.isDark) Color.White.copy(alpha = 0.13f) else Color.White.copy(alpha = 0.80f)
    val glassHiRim = if (palette.isDark) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.95f)

    Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        if (entryMenu) {
            var favorite by remember(track, session) { mutableStateOf(track.isFavorite) }
            var checking by remember(track, session) { mutableStateOf(!missing && isLive) }
            LaunchedEffect(session, track, isLive) {
                if (!missing && session != null && isLive) {
                    checking = true
                    playbackResult { session.favoriteState(track) }.onSuccess { favorite = it.favorite }
                    checking = false
                    app?.networkRepository?.favoriteChanges?.collect { (id, enabled) ->
                        if (id == track.id) favorite = enabled
                    }
                } else checking = false
            }
            // 同网页 `.sheet-by`：文字靠左，来源居中，红心靠右。搜索结果不写「曲库有」，时长排在来源后面
            val length = formatTrackDurationText(track.durationMs)
            val state = when {
                missing -> "暂时放不了"
                localSong -> "曲库有"
                track.sourceKey == "online" -> "在线"
                else -> ""
            }
            val said = @Composable { text: String, modifier: Modifier ->
                Text(text, modifier, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                said((if (searchOnline != null) listOf(track.artist, length.takeIf { localSong }.orEmpty()) else listOf(track.artist, length, state))
                    .filter(String::isNotBlank).joinToString("　"), Modifier.weight(1f, fill = false))
                if (isOnlineTrack && track.sourceKey != "online") Row(Modifier.padding(start = DesignTokens.Layout.spaceMdDp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp)) {
                    SourceBadgeIcon(source = track.sourceKey, origin = track.origin.ifBlank { null }, size = DesignTokens.Layout.space3xlDp)
                    said(track.sourcePlatform.ifBlank { "在线" }, Modifier)
                }
                if (searchOnline == true && length.isNotBlank()) said(length, Modifier.padding(start = DesignTokens.Layout.spaceMdDp))
                if (!missing && onToggleFavorite != null) Box(
                    Modifier.size(DesignTokens.Layout.folderTouchDp).clip(CircleShape)
                        .alpha(if (checking) 0.42f else 1f)
                        .semantics { contentDescription = (if (favorite) "取消收藏" else "收藏") + track.title }
                        .clickable(enabled = !checking, role = Role.Button) {
                            onToggleFavorite(track.copy(isFavorite = favorite))
                            if (!isLive) favorite = !favorite
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    TfVectorIcon(if (favorite) TfIcon.HeartFilled else TfIcon.HeartOutline,
                        tint = if (favorite) palette.heart else palette.ink2, size = DesignTokens.Layout.gutterDp)
                }
            }
            Spacer(Modifier.height(DesignTokens.Layout.spaceMdDp))
        }
        if (!missing && !listen && targets.any { it.kind != OutputKind.Local && it.isOnline }) {
            InlineOutputPicker(targets, playback.outputTargetId, playback, liveSnapshot, onSelectTarget = onSelectTarget)
            Spacer(Modifier.height(DesignTokens.Layout.spaceXlDp))
        }

        // 网页两键同高。默认 52，大字换行时让两边一起长高。
        if (!missing) Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = DesignTokens.Layout.searchBoxHeightDp).height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 左按钮：高对比反色 palette.ink 底 + palette.inkInv 字
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.ink)
                    .clickable {
                        onPlayNow(track)
                        onDismiss()
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TfVectorIcon(icon = TfIcon.Play, tint = palette.inkInv, size = 17.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (searchOnline != null) "现在放" else "从这首开始",
                    textAlign = TextAlign.Center,
                    style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading),
                    color = palette.inkInv,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            // 右按钮：液态玻璃高亮底
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(20.dp))
                    .background(glassHiBg)
                    .border(1.dp, glassHiRim, RoundedCornerShape(20.dp))
                    .clickable {
                        onPlayNext(track)
                        onDismiss()
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TfVectorIcon(icon = TfIcon.Queue, tint = palette.ink, size = 17.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "下一首放",
                    textAlign = TextAlign.Center,
                    style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading),
                    color = palette.ink,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        if (!missing) Spacer(Modifier.height(DesignTokens.Layout.spaceLgDp))

        // 下方列表：「放到队尾」「加入歌单」「看专辑」「看歌手」
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!missing && searchOnline != true) TrackMenuActionRow(
                icon = TfIcon.Queue,
                label = "放到队尾",
                onClick = {
                    onAddToTail(track)
                    onDismiss()
                },
            )
            if (!missing) TrackMenuActionRow(
                icon = TfIcon.AddToPlaylist,
                label = "加入歌单",
                onClick = { onAddToPlaylist(track) },
            )
            if (!missing && (!entryMenu || localSong)) MvMenuRows(
                track = track,
                onDismiss = onDismiss,
                onWatchMv = onWatchMv,
            )
            if (!entryMenu && !missing && onToggleFavorite != null) {
                TrackMenuActionRow(
                    icon = if (track.isFavorite) TfIcon.HeartFilled else TfIcon.HeartOutline,
                    label = if (track.isFavorite) "取消收藏" else "加入我的收藏",
                    onClick = {
                        onToggleFavorite(track)
                        onDismiss()
                    },
                )
            }
            if (!entryMenu && !missing && onOpenVersions != null) {
                TrackMenuActionRow(
                    icon = TfIcon.Sliders,
                    label = "换个版本",
                    detail = track.sourcePlatform,
                    onClick = { onOpenVersions() },
                )
            }
            if (entryMenu && canAcquire && !listen && acquireReady && onAcquireEntry != null) {
                TrackMenuActionRow(icon = TfIcon.Download, label = "转存到曲库", detail = "经${rememberServersSaid(app)}转存进曲库",
                    onClick = { onAcquireEntry(track); onDismiss() })
            } else if (!entryMenu && isOnlineTrack && !listen && acquireReady) {
                TrackMenuActionRow(
                    icon = TfIcon.Download,
                    label = acquireNote ?: "转存到曲库",
                    onClick = {
                        if (acquireBusy) return@TrackMenuActionRow
                        if (!AdminApiHelper.isLive(app)) {
                            acquireNote = "已加入转存队列（演示）"
                        } else {
                            acquireBusy = true
                            acquireNote = "正在提交转存…"
                            scope.launch {
                                val cleanKey = track.id.removePrefix("online:").let { raw ->
                                    if (raw.contains(':')) raw else "${track.sourceKey}:$raw"
                                }
                                val songObj = JSONObject()
                                    .put("key", cleanKey)
                                    .put("title", track.title)
                                    .put("artist", track.artist)
                                    .put("album", track.album)
                                val body = JSONObject().put("songs", JSONArray().put(songObj))
                                AdminApiHelper.requestJson(app, "POST", "/api/acquire/tasks", body)
                                    .onSuccess { res ->
                                        val firstStatus = res.optJSONArray("tasks")?.optJSONObject(0)?.optString("status").orEmpty()
                                        acquireNote = if (firstStatus == "existed") "曲库里已经有了" else "已加入转存队列"
                                    }
                                    .onFailure { acquireNote = it.message ?: "转存提交失败" }
                                acquireBusy = false
                            }
                        }
                    },
                )
            }
            if (!missing && (if (entryMenu) localSong && track.albumId.isNotBlank() else track.album.isNotBlank())) {
                TrackMenuActionRow(
                    icon = TfIcon.ChevronRight,
                    label = "看专辑",
                    detail = track.album,
                    onClick = {
                        onDismiss()
                        onViewAlbum(track)
                    },
                )
            }
            if (!missing && (!entryMenu || localSong || searchOnline == true)) {
                artists.forEach { singer ->
                    TrackMenuActionRow(
                        icon = if (searchOnline == true) TfIcon.Search else TfIcon.ChevronRight,
                        label = if (searchOnline == true) "搜这位歌手" else "看歌手",
                        detail = singer,
                        onClick = {
                            onDismiss()
                            val chosen = track.copy(artist = singer)
                            if (searchOnline == true) onSearchTrack?.invoke(chosen) else onViewArtist(chosen)
                        },
                    )
                }
            }
            if (fromPlaylistName != null && onRemoveFromPlaylist != null) {
                TrackMenuActionRow(
                    icon = TfIcon.Close,
                    label = "从这个歌单移除",
                    detail = fromPlaylistName,
                    danger = true,
                    onClick = {
                        app?.haptics?.lightTick()
                        onRemoveFromPlaylist()
                        onDismiss()
                    },
                )
            }
            if (onSearchTrack != null && searchOnline == null && (isOnlineTrack || missing)) {
                TrackMenuActionRow(
                    icon = TfIcon.Search,
                    label = "去搜一下",
                    detail = if (track.sourceKey == "missing") "在线的平台都没找到能放的" else "换个版本",
                    onClick = {
                        onDismiss()
                        onSearchTrack(track)
                    },
                )
            }
            if (!missing && searchOnline != true && LocalListening.current && app != null && track.id.toLongOrNull() != null) {
                val downloaded = app.repository.library.collectAsState().value.downloadedTrackIds.contains(track.id)
                TrackMenuActionRow(icon = TfIcon.Download, label = if (downloaded) "移除下载" else "下载",
                    onClick = { app.repository.toggleDownload(track.id); onDismiss() })
            }

        }
    }
}

@Composable
private fun TrackMenuActionRow(
    icon: TfIcon,
    label: String,
    detail: String? = null,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    SheetOptionRow(
        selected = false,
        onClick = onClick,
    ) {
        TfVectorIcon(icon = icon, tint = if (danger) palette.bad else palette.ink2, size = 19.dp)
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (danger) palette.bad else palette.ink,
            fontSize = DesignTokens.TypeSize.body,
            fontWeight = FontWeight.Medium,
        )
        if (!detail.isNullOrBlank()) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = detail,
                color = palette.ink3,
                fontSize = DesignTokens.TypeSize.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * 3. 外观主题抽屉（严格对齐 `ThemeButton.tsx`）
 */
@Composable
fun ThemeBottomSheet(
    visible: Boolean,
    currentPreset: ThemePreset,
    onDismiss: () -> Unit,
    showBack: Boolean = false,
    onBack: (() -> Unit)? = null,
    onSelectPreset: (ThemePreset) -> Unit,
) {
    GlassBottomSheet(
        visible = visible,
        title = "外观",
        onDismiss = onDismiss,
        showBack = showBack,
        onBack = onBack,
    ) {
        ThemeSheetContent(
            resetKey = visible,
            currentPreset = currentPreset,
            onSelectPreset = onSelectPreset,
        )
    }
}

@Composable
internal fun ThemeSheetContent(
    resetKey: Any?,
    themeMode: String = "system",
    lightPreset: ThemePreset = ThemePreset.Mist,
    darkPreset: ThemePreset = ThemePreset.Night,
    currentPreset: ThemePreset,
    onSelectMode: ((String) -> Unit)? = null,
    onSelectPreset: (ThemePreset) -> Unit,
) {
    val palette = LocalPalette.current
    val systemDark = isSystemInDarkTheme()
    val mode = when (themeMode) {
        "light" -> ThemeModeOption.Light
        "dark" -> ThemeModeOption.Dark
        else -> ThemeModeOption.System
    }

    val hintText = when (mode) {
        ThemeModeOption.System -> "跟随系统 · 当前「${currentPreset.label}」"
        ThemeModeOption.Light -> "固定浅色 · 当前「${currentPreset.label}」"
        ThemeModeOption.Dark -> "固定深色 · 当前「${currentPreset.label}」"
    }

    Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        // 分段控制：「跟随系统 / 浅色 / 深色」
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(palette.elevated.copy(alpha = 0.72f))
                .border(1.dp, palette.lineSoft, RoundedCornerShape(20.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ThemeModeOption.entries.forEach { option ->
                val selected = mode == option
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (selected) palette.stone else Color.Transparent)
                        .clickable {
                            val key = when (option) {
                                ThemeModeOption.System -> "system"
                                ThemeModeOption.Light -> "light"
                                ThemeModeOption.Dark -> "dark"
                            }
                            if (onSelectMode != null) {
                                onSelectMode(key)
                            } else {
                                val next = when (option) {
                                    ThemeModeOption.System -> if (systemDark) darkPreset else lightPreset
                                    ThemeModeOption.Light -> lightPreset
                                    ThemeModeOption.Dark -> darkPreset
                                }
                                onSelectPreset(next)
                            }
                        }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = option.label,
                        color = if (selected) palette.inkOnStone else palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = hintText,
            color = palette.ink3,
            fontSize = DesignTokens.TypeSize.micro,
        )

        Spacer(Modifier.height(14.dp))
        Text(
            text = "日间主题",
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.caption,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
        ) {
            LIGHT_THEME_CARDS.forEach { meta ->
                ThemePresetCard(
                    meta = meta,
                    selected = lightPreset == meta.preset,
                    isLive = currentPreset == meta.preset,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectPreset(meta.preset) },
                )
            }
        }

        Spacer(Modifier.height(DesignTokens.Layout.space2xlDp))
        Text(
            text = "夜间主题",
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.caption,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(DesignTokens.Layout.spaceMdDp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
        ) {
            DARK_THEME_CARDS.forEach { meta ->
                ThemePresetCard(
                    meta = meta,
                    selected = darkPreset == meta.preset,
                    isLive = currentPreset == meta.preset,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectPreset(meta.preset) },
                )
            }
        }
    }
}

/** 1:1 对齐 PWA `.theme-chip` / `.theme-pop-card`：左侧三颗轻叠色板圆点 + 右侧标题与副标题。 */
@Composable
internal fun ThemePresetCard(
    meta: ThemePresetCardMeta,
    selected: Boolean,
    isLive: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(DesignTokens.Layout.space2xlDp)
    val dotSize = DesignTokens.Layout.spaceXlDp
    val dotStep = DesignTokens.Layout.spaceMdDp
    Row(
        modifier = modifier
            .heightIn(min = DesignTokens.Layout.folderChildArtDp)
            .clip(shape)
            .background(if (selected) palette.stone.copy(alpha = 0.12f) else palette.elevated.copy(alpha = 0.55f))
            .border(
                width = if (selected) DesignTokens.Layout.folderGlyphStrokeDp else DesignTokens.Layout.hairlineDp,
                color = if (selected) palette.stone else palette.lineSoft,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = DesignTokens.Layout.spaceLgDp, vertical = DesignTokens.Layout.spaceMdDp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
    ) {
        Box(
            modifier = Modifier
                .width(dotSize + dotStep * (meta.swatches.size - 1).coerceAtLeast(0))
                .height(dotSize),
            contentAlignment = Alignment.CenterStart,
        ) {
            meta.swatches.forEachIndexed { idx, color ->
                Box(
                    modifier = Modifier
                        .offset(x = dotStep * idx)
                        .size(dotSize)
                        .clip(CircleShape)
                        .background(color)
                        .border(DesignTokens.Glass.borderWidth, palette.ink.copy(alpha = 0.24f), CircleShape),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = meta.preset.label,
                color = if (isLive || selected) palette.stone else palette.ink,
                fontSize = DesignTokens.TypeSize.caption,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = meta.note,
                color = palette.ink3,
                fontSize = DesignTokens.TypeSize.dockLabel,
                lineHeight = DesignTokens.TypeSize.dockLabelLineHeight,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 4. 乐评抽屉（严格对齐 `Comments.tsx` `TalkSheet`）
 */
@Composable
fun CommentsBottomSheet(
    visible: Boolean,
    trackTitle: String,
    trackArtist: String = "",
    comments: List<CommentItem>,
    onDismiss: () -> Unit,
    showBack: Boolean = false,
    onBack: (() -> Unit)? = null,
    onToggleLike: (String) -> Unit,
) {
    GlassBottomSheet(
        visible = visible,
        title = "热评",
        onDismiss = onDismiss,
        showBack = showBack,
        onBack = onBack,
    ) {
        CommentsSheetContent(
            resetKey = visible,
            trackTitle = trackTitle,
            trackArtist = trackArtist,
            comments = comments,
            onToggleLike = onToggleLike,
        )
    }
}

/** 一个标签自己的评论：切走再切回来，取过的都还在（对齐 `Comments.tsx` 的 `lists`）。 */
internal fun talkFrom(matched: String, by: String): String = when {
    matched == "cover" && by.isNotBlank() -> "网易云 · 来自 $by 的版本"
    matched == "original" -> "网易云 · 按歌名找到"
    else -> "网易云"
}

private class CommentTab {
    var source by mutableStateOf("网易云")
    var items by mutableStateOf<List<CommentItem>?>(null)
    var total by mutableStateOf(0L)
    var more by mutableStateOf(false)
    var next by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var failed by mutableStateOf(false)
}

@Composable
internal fun CommentsSheetContent(
    resetKey: Any?,
    trackTitle: String,
    trackArtist: String = "",
    trackOnlineKey: String? = null,
    startId: String? = null,
    comments: List<CommentItem>,
    @Suppress("UNUSED_PARAMETER") onToggleLike: (String) -> Unit = {},
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? TrackFerryApp }
    val scope = rememberCoroutineScope()
    var activeTab by remember(resetKey) { mutableStateOf("hot") }
    var expandedIds by remember(resetKey) { mutableStateOf(setOfNotNull(startId)) }
    var foldableIds by remember(resetKey) { mutableStateOf(emptySet<String>()) }

    val live = AdminApiHelper.rememberIsLive(app) && (trackTitle.isNotBlank() || !trackOnlineKey.isNullOrBlank())
    val tabs = remember(resetKey, trackTitle, trackArtist, trackOnlineKey) {
        mapOf("hot" to CommentTab(), "new" to CommentTab())
    }
    val tab = tabs.getValue(activeTab)
    // 每次换歌、切标签都是新的位置，从第一条开始
    val listState = remember(tabs, activeTab) { LazyListState() }

    fun load(key: String) {
        val t = tabs.getValue(key)
        if (t.busy) return
        t.busy = true
        t.failed = false
        val from = t.next
        scope.launch {
            try {
                val baseUrl = app?.activeBaseUrl().orEmpty()
                val token = app?.serverConfig?.value?.deviceToken.orEmpty()
                val page = if (baseUrl.isBlank() || token.isBlank()) null else app?.apiService?.getCommentsPage(
                    baseUrl = baseUrl,
                    token = token,
                    title = trackTitle,
                    artist = trackArtist,
                    onlineKey = trackOnlineKey,
                    tab = key,
                    offset = t.next,
                )?.getOrElse {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    null
                }
                if (page == null) {
                    t.failed = true
                } else {
                    if (from == 0) t.source = talkFrom(page.matched, page.by)
                    t.items = (t.items.orEmpty() + page.items).distinctBy { it.id }
                    if (page.total > 0L) t.total = page.total
                    // 只有下一页的位置前进了才继续加载，免得停在原地反复拉同一页
                    t.more = page.more && page.nextOffset > from
                    t.next = page.nextOffset
                }
            } finally {
                t.busy = false
            }
        }
    }

    LaunchedEffect(tabs, activeTab, live) {
        if (live && tab.items == null) load(activeTab)
    }

    // 服务器那一页没到时，热评先按原次序显示手里的；最新没有可先显示的，不拿热评冒充。
    // 演示模式没有服务器，两个标签都从手里的评论排出来。
    val fetched = tab.items
    val displayed = remember(comments, fetched, activeTab, live) {
        when {
            fetched != null -> fetched
            live -> if (activeTab == "hot") comments else emptyList()
            activeTab == "hot" -> comments.sortedByDescending { it.likeCount }
            else -> comments.withIndex()
                .sortedWith(
                    compareByDescending<IndexedValue<CommentItem>> {
                        it.value.timestampMs.takeIf { ts -> ts > 0L }
                            ?: (extractCommentYear(it.value.timeLabel).toLongOrNull() ?: Long.MIN_VALUE)
                    }.thenByDescending { it.index }
                )
                .map { it.value }
        }
    }

    // LazyColumn 换数据时会按 key 跟着原来最上面那条走，那条排到后面，画面就到了页尾。
    // 还停在顶部就留在顶部；只滑了一点点时，第一条换了也留在顶部；已经往下读了就不管，让它跟着正在读的那条。
    val firstShown = remember(listState) { arrayOfNulls<String>(1) }
    DisposableEffect(listState, displayed) {
        val firstId = displayed.firstOrNull()?.id
        if (listState.firstVisibleItemIndex == 0 &&
            (listState.firstVisibleItemScrollOffset == 0 || firstShown[0] != firstId)) {
            listState.requestScrollToItem(0)
        }
        firstShown[0] = firstId
        onDispose {}
    }

    // 从气泡点进来：那一条展开并停在中间（对齐 `Comments.tsx` 的 `start`）。
    // 评论可能比抽屉晚到，到了再定位一次；用户自己滑过就不再拉回来。
    var startJumped by remember(resetKey, startId) { mutableStateOf(false) }
    var userScrolled by remember(listState) { mutableStateOf(false) }
    val dragging by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragging) {
        if (dragging) userScrolled = true
    }
    LaunchedEffect(resetKey, startId, displayed) {
        if (startJumped || startId == null || userScrolled) return@LaunchedEffect
        val index = displayed.indexOfFirst { it.id == startId }
        if (index <= 0) return@LaunchedEffect
        startJumped = true
        listState.scrollToItem(index)
        val info = listState.layoutInfo
        val size = info.visibleItemsInfo.firstOrNull { it.index == index }?.size ?: return@LaunchedEffect
        listState.scrollToItem(index, -((info.viewportSize.height - size) / 2).coerceAtLeast(0))
    }

    val effectiveTotal = if (tab.total > 0L) tab.total else displayed.size.toLong()
    val totalText = tab.source + if (effectiveTotal > 0L) "　共 ${String.format(Locale.US, "%,d", effectiveTotal)} 条" else ""

    Column(modifier = Modifier.fillMaxWidth()) {
        // 顶部曲目行：歌名（16sp SemiBold）+ 歌手（14sp ink2）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = trackTitle,
                color = palette.inkBright,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .alignByBaseline()
                    .weight(1f, fill = false),
            )
            if (trackArtist.isNotBlank()) {
                Text(
                    text = trackArtist,
                    color = palette.ink2,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.alignByBaseline(),
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = totalText,
            color = palette.ink3,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(14.dp))

        // 「热评 / 最新」分段切换（对齐 Comments.tsx:203）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(palette.elevated.copy(alpha = 0.72f))
                .border(1.dp, palette.lineSoft, RoundedCornerShape(18.dp))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf("hot" to "热评", "new" to "最新").forEach { (key, label) ->
                val selected = activeTab == key
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(15.dp))
                        .background(if (selected) palette.stone else Color.Transparent)
                        .clickable { activeTab = key }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = if (selected) palette.inkOnStone else palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        if (displayed.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (tab.failed) {
                    CommentsRetry { load(activeTab) }
                } else Text(
                    text = if (live && fetched == null) "正在加载…" else "还没有评论",
                    color = palette.ink3,
                    fontSize = 12.5.sp,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
            ) {
                keyedItemsIndexed(displayed, key = { _, it -> "${activeTab}_${it.id}" }) { index, item ->
                    val isExpanded = item.id in expandedIds
                    val canFold = item.id in foldableIds
                    val yearText = remember(item.timeLabel) { extractCommentYear(item.timeLabel) }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                    ) {
                        // 顶行：用户名（12.5sp Medium ink2）+ 年份（12sp ink3）+ 右对齐红心与格式化点赞数
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = item.author.ifBlank { "网易云用户" },
                                color = palette.ink2,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (yearText.isNotBlank()) {
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = yearText,
                                    color = palette.ink3,
                                    fontSize = 12.sp,
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            if (item.likeCount > 0) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TfVectorIcon(
                                        icon = TfIcon.HeartFilled,
                                        tint = palette.heart,
                                        size = 11.dp,
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = formatLikesCount(item.likeCount),
                                        color = palette.ink3,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(7.dp))

                        // 正文：15sp，行高 26sp，默认最多 6 行，超长显示 展开 / 收起
                        Text(
                            text = item.content,
                            color = palette.ink,
                            fontSize = 15.sp,
                            lineHeight = 26.sp,
                            maxLines = if (isExpanded) Int.MAX_VALUE else 6,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { layoutResult ->
                                if (layoutResult.hasVisualOverflow || layoutResult.lineCount > 6) {
                                    if (item.id !in foldableIds) {
                                        foldableIds = foldableIds + item.id
                                    }
                                }
                            },
                        )

                        if (canFold) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = if (isExpanded) "收起" else "展开",
                                color = palette.ink2,
                                fontSize = 13.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        expandedIds = if (isExpanded) expandedIds - item.id else expandedIds + item.id
                                    }
                                    .padding(vertical = 4.dp),
                            )
                        }
                    }

                    if (index < displayed.lastIndex) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(0.5.dp)
                                .background(palette.ink.copy(alpha = 0.08f)),
                        )
                    }
                }

                item(key = "talk-end") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (tab.busy) {
                            Text(
                                text = "正在加载…",
                                color = palette.ink3,
                                fontSize = DesignTokens.TypeSize.micro,
                            )
                        } else if (tab.failed) {
                            CommentsRetry { load(activeTab) }
                        } else if (tab.more) {
                            LaunchedEffect(tab, tab.next) { load(activeTab) }
                            PlaybackSpinner()
                        } else {
                            Text(
                                text = "没有更多了",
                                color = palette.ink3,
                                fontSize = 12.5.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentsRetry(onClick: () -> Unit) = SheetEndAction("没取到，再试一次", onClick)

@Composable
private fun SheetEndAction(text: String, onClick: () -> Unit) {
    Text(
        text = text,
        color = LocalPalette.current.stone,
        fontSize = DesignTokens.TypeSize.caption,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
            .clickable(onClick = onClick)
            .padding(horizontal = DesignTokens.Layout.gutterDp, vertical = DesignTokens.Layout.trackCoverRadiusDp),
    )
}

/**
 * 5. 点歌记录抽屉（对齐 `Home.tsx:538`）：
 * 按日期分组显示 `playHistory`，点击某条压栈进入二级 `RecordDetailBottomSheet`。
 */
@Composable
fun HistoryBottomSheet(
    visible: Boolean,
    history: List<PlayHistoryEntry>,
    onDismiss: () -> Unit,
    showBack: Boolean = false,
    onBack: (() -> Unit)? = null,
    onSelectEntry: (PlayHistoryEntry) -> Unit,
) {
    GlassBottomSheet(
        visible = visible,
        title = "点歌记录",
        onDismiss = onDismiss,
        showBack = showBack,
        onBack = onBack,
    ) {
        HistorySheetContent(
            history = history,
            onSelectEntry = onSelectEntry,
        )
    }
}

@Composable
private fun SpeakerQueueSheetContent(
    app: TrackFerryApp,
    deviceId: String,
    deviceName: String,
    playback: PlaybackSnapshot,
    onDismiss: () -> Unit,
    onStopPlayback: () -> Unit,
) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    var loading by remember(deviceId) { mutableStateOf(true) }
    var refresh by remember(deviceId) { mutableIntStateOf(0) }
    var moreError by remember(deviceId) { mutableStateOf<String?>(null) }
    var actionError by remember(deviceId) { mutableStateOf<String?>(null) }
    var errorMsg by remember(deviceId) { mutableStateOf<String?>(null) }
    var listName by remember(deviceId) { mutableStateOf(playback.remoteQueueListName) }
    var modeLabel by remember(deviceId) { mutableStateOf(playback.playMode.label) }
    var about by remember(deviceId) { mutableStateOf<ListAbout?>(null) }
    var total by remember(deviceId) { mutableIntStateOf(playback.remoteQueueCount) }
    var left by remember(deviceId) { mutableIntStateOf(0) }
    var busyKey by remember(deviceId) { mutableStateOf("") }
    var sending by remember(deviceId) { mutableStateOf(false) }
    var keepError by remember(deviceId) { mutableStateOf(false) }
    val wishes = remember(deviceId) { mutableStateListOf<RemoteQueueRow>() }
    val songs = remember(deviceId) { mutableStateListOf<RemoteQueueRow>() }

    fun parseRows(arr: JSONArray?, baseUrl: String): List<RemoteQueueRow> {
        if (arr == null) return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val wish = o.optLong("wish", 0L)
                val slotAt = o.optInt("at", 0)
                val slotId = o.optLong("id", 0L)
                val key = if (wish > 0L) "w$wish" else "$slotAt/$slotId/$i"
                val cov = o.optString("cover")
                add(
                    RemoteQueueRow(
                        key = key,
                        title = o.optString("title", "未命名曲目"),
                        artist = o.optString("artist"),
                        coverUrl = if (cov.isNotBlank() && baseUrl.isNotBlank()) app.apiService.coverUrl(baseUrl, cov) else null,
                        durationMs = o.optLong("duration_ms", 0L),
                        source = o.optString("source"),
                        origin = o.optString("origin"),
                        online = o.optString("online"),
                        prep = queuePrep(o.optJSONObject("prep")),
                        automatic = o.optBoolean("automatic", false),
                        wish = wish,
                        slotAt = slotAt,
                        slotId = slotId,
                    ),
                )
            }
        }
    }

    val encId = URLEncoder.encode(deviceId, "UTF-8").replace("+", "%20")
    val path = "/api/devices/$encId/queue"
    suspend fun page(from: Int) = AdminApiHelper.requestJson(app, "GET", "$path?from=$from").getOrThrow()

    // 首次、切歌或修改后重读已展开的部分。新一轮刷新会取消旧请求。
    LaunchedEffect(deviceId, playback.currentTrack?.id, refresh) {
        val round = refresh
        loading = true
        errorMsg = null
        moreError = null
        val result = playbackResult {
            val baseUrl = app.activeBaseUrl()
            var root = page(0)
            val next = parseRows(root.optJSONArray("songs"), baseUrl).toMutableList()
            while (root.optInt("left") > 0 && next.size < songs.size) {
                val extra = page(next.size)
                val rows = parseRows(extra.optJSONArray("songs"), baseUrl)
                if (rows.isEmpty()) break
                next.addAll(rows)
                root = extra
            }
            listName = if (root.optBoolean("aside")) "" else root.optString("list")
            about = ListAbout.from(root)
            total = root.optInt("total")
            left = root.optInt("left")
            modeLabel = when (root.optString("mode")) {
                "order" -> "顺序播放"
                "loop" -> "顺序循环"
                "one" -> "单曲循环"
                "shuffle" -> "随机播放"
                else -> playback.playMode.label
            }
            wishes.clear()
            wishes.addAll(parseRows(root.optJSONArray("wishes"), baseUrl))
            songs.clear()
            songs.addAll(next)
        }.onFailure { errorMsg = it.message ?: "读取播放列表失败" }
        if (round != refresh) return@LaunchedEffect // 又要重读了，由那一轮收尾
        loading = false
        if (!sending) busyKey = ""
        // 这次操作自己的失败留到再下一次刷新
        if (result.isSuccess) {
            if (!keepError) actionError = null
            keepError = false
        }
    }

    fun sendQueueAction(rowKey: String, body: JSONObject) {
        if (busyKey.isNotEmpty() || loading) return
        busyKey = rowKey
        sending = true
        actionError = null
        keepError = false
        scope.launch {
            val failure = playbackResult { AdminApiHelper.requestJson(app, "POST", path, body).getOrThrow() }.exceptionOrNull()
            actionError = if ((failure as? AdminApiException)?.errorCode == "moved") "列表刚刚变了，已经刷新"
                else failure?.let { it.message ?: "队列操作失败" }
            keepError = failure != null
            sending = false
            loading = true
            refresh++ // 转圈到这轮刷新完
        }
    }

    val currentTrack = playback.currentTrack
    val prepared = rememberQueuePrep(app, listOfNotNull(currentTrack?.prepSong()).asSequence() +
        (wishes.asSequence() + songs.asSequence()).map { PrepSong(it.online, it.title, it.artist) })
    val available = !loading && busyKey.isEmpty()
    Column(modifier = Modifier.fillMaxWidth()) {
        QueueHead(deviceName, listName, modeLabel, total)
        about?.let {
            ListAboutBlock(it, Modifier.padding(horizontal = DesignTokens.Layout.space3xlDp))
        }
        (errorMsg ?: actionError)?.let { message ->
            Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
            Text(
                text = message,
                color = palette.bad,
                fontSize = DesignTokens.TypeSize.caption,
                modifier = Modifier.padding(horizontal = DesignTokens.Layout.space3xlDp),
            )
        }
        if (errorMsg != null) SheetEndAction("再试一次") { refresh++ }
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = DesignTokens.Layout.controlPlayMaxWidthDp + DesignTokens.Layout.chipHeightDp),
        ) {
            if (currentTrack != null) {
                item(key = "remote-now") {
                    QueueSongRow(
                        artwork = currentTrack.artwork,
                        coverUrl = currentTrack.coverUrl,
                        title = currentTrack.title,
                        note = currentTrack.artist,
                        source = currentTrack.sourceKey.trim().takeUnless { it == "library" || it == "missing" }.orEmpty(),
                        origin = currentTrack.origin,
                        prep = prepared[currentTrack.prepKey()],
                        current = true,
                        playing = playback.isPlaying,
                        enabled = available,
                        busy = busyKey == "now",
                        onRemove = { sendQueueAction("now", JSONObject().put("action", "remove").put("now", true)) },
                    )
                }
            }
            if (wishes.isNotEmpty()) {
                item(key = "remote-wishes-title") { QueueHeading("下一首放") }
                keyedItems(wishes, key = { "w-${it.key}" }) { row ->
                    RemoteQueueSongRow(
                        row = row,
                        busy = busyKey == row.key,
                        enabled = available,
                        prep = prepared.getOrElse(row.online) { row.prep },
                        onPlay = {
                            sendQueueAction(row.key, JSONObject().put("action", "play").put("wish", row.wish).put("id", row.slotId))
                        },
                        onRemove = {
                            sendQueueAction(row.key, JSONObject().put("action", "remove").put("wish", row.wish).put("id", row.slotId))
                        },
                    )
                }
            }
            if (songs.isNotEmpty()) {
                item(key = "remote-next-title") { QueueHeading("接下来") }
                keyedItems(songs, key = { "s-${it.key}" }) { row ->
                    RemoteQueueSongRow(
                        row = row,
                        busy = busyKey == row.key,
                        enabled = available,
                        prep = prepared.getOrElse(row.online) { row.prep },
                        onPlay = {
                            sendQueueAction(row.key, JSONObject().put("action", "play").put("at", row.slotAt).put("id", row.slotId))
                        },
                        onRemove = {
                            sendQueueAction(row.key, JSONObject().put("action", "remove").put("at", row.slotAt).put("id", row.slotId))
                        },
                    )
                }
            }
            if (left > 0 && available && errorMsg == null) {
                item(key = "remote-load-more") {
                    if (moreError != null) CommentsRetry { moreError = null }
                    else {
                        val from = songs.size
                        LaunchedEffect(deviceId, from, refresh) {
                            playbackResult {
                                val root = page(from)
                                val rows = parseRows(root.optJSONArray("songs"), app.activeBaseUrl())
                                left = if (rows.isEmpty()) 0 else root.optInt("left")
                                songs.addAll(rows)
                            }.onFailure { moreError = it.message ?: "读取播放列表失败" }
                        }
                        Box(Modifier.fillMaxWidth().padding(DesignTokens.Layout.spaceMdDp), contentAlignment = Alignment.Center) {
                            PlaybackSpinner()
                        }
                    }
                }
            }
            if (loading && songs.isEmpty() && wishes.isEmpty()) {
                item(key = "remote-loading") {
                    Text(
                        text = "正在读取音箱播放列表…",
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.caption,
                        modifier = Modifier.padding(vertical = DesignTokens.Layout.gutterDp),
                    )
                }
            } else if (!loading && errorMsg == null && songs.isEmpty() && wishes.isEmpty()) {
                item(key = "remote-empty") {
                    QueueNone(if (currentTrack != null) "后面没有歌了" else "没有在放的歌")
                }
            }
        }
        if (currentTrack != null || songs.isNotEmpty()) {
            QueueStopButton {
                onStopPlayback()
                onDismiss()
            }
        }
        if (songs.isNotEmpty() || wishes.isNotEmpty()) QueueTip()
    }
}

@Composable
private fun RemoteQueueSongRow(
    row: RemoteQueueRow,
    busy: Boolean,
    enabled: Boolean,
    prep: QueuePrep?,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
) {
    val art = remember(row.key) { com.trackferry.nativeapp.network.ClientApiService.paletteForSeed(row.key + row.title) }
    val subText = listOf(
        row.artist,
        formatTrackDurationText(row.durationMs),
        if (row.automatic) "随机接上" else "",
    ).filter { it.isNotBlank() }.joinToString("　")
    QueueSongRow(
        artwork = art,
        coverUrl = row.coverUrl,
        title = row.title,
        note = subText,
        source = row.source,
        origin = row.origin,
        enabled = enabled,
        busy = busy,
        prep = prep,
        onPlay = onPlay,
        onRemove = onRemove,
    )
}

/** 接管结果的说法，同网页 route.ts 的 outcome。 */
internal fun runOutcomeText(outcome: String, detail: String = ""): String = when (outcome) {
    "confirmed" -> "已播放"
    "running" -> "正在接管"
    "fetched" -> "已取流，未确认"
    "dispatched" -> "已下发，未确认"
    "failed", "error" -> "接管失败"
    "cancelled" -> if (detail == "按了停止") "已停止" else "被新口令取代"
    else -> outcome
}

/** “这条点歌”里的结果一行。 */
internal fun recordResultText(entry: PlayHistoryEntry): String {
    if (entry.isNative) return entry.outcomeLabel.ifBlank { "由小爱处理" }
    val took = entry.foundMs
    val found = "${entry.sourceLabel.ifBlank { "曲库" }}找到" + when {
        took <= 0L -> ""
        took < 1000L -> "，$took ms"
        else -> String.format(java.util.Locale.US, "，%.1f s", took / 1000f)
    }
    return listOf(found, entry.outcomeLabel).filter { it.isNotBlank() }.joinToString("，")
}

internal fun PlayHistoryEntry.replayTrack(): Track {
    val localId = trackId.toLongOrNull()?.takeIf { it > 0L }
    val key = onlineKey.ifBlank { trackId.takeIf { it.startsWith("online:") }.orEmpty() }.removePrefix("online:")
    check(localId != null || key.isNotBlank()) { "这条记录没存下能重放的版本。" }
    return Track(
        id = localId?.toString() ?: "online:$key", title = title, artist = artist, artistId = "",
        album = album, albumId = "", durationMs = 0L, coverUrl = coverUrl, artwork = artwork,
        sourcePlatform = sourceLabel, sourceKey = if (localId != null) "library"
            else SourceCatalog.sourceKeyOf(key, sourceKey.takeUnless { it == "library" || isNative || isFavoriteCmd }),
    )
}

internal fun replayTargetId(targets: List<OutputTarget>, original: String, current: String): String =
    targets.find { it.id == original && it.isOnline && it.kind == OutputKind.XiaoAi }?.id
        ?: targets.find { it.id == current && it.isOnline }?.id ?: "local"

internal fun LiveFlow.flowKey(): String? = when {
    commandId > 0 -> "c$commandId"
    runId > 0 -> "r$runId"
    id > 0 -> "f$id"
    else -> null
}

private const val HISTORY_PAGE = 50
private const val HISTORY_ROWS = 12

internal fun historyNeedsMore(count: Int, page: Int, more: Boolean) = more && count <= (page + 1) * HISTORY_ROWS

/** 详情页压栈时保留已翻过的页和筛选，关掉记录后丢弃。 */
internal class HistoryState {
    var entries by mutableStateOf<List<PlayHistoryEntry>>(emptyList())
    var before by mutableLongStateOf(0L)
    var more by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    val kind = mutableStateOf("")
    val device = mutableStateOf("")
    val page = mutableIntStateOf(0)
    val runs = mutableMapOf<Long, JSONObject>()
}

@Composable
internal fun HistorySheetContent(
    history: List<PlayHistoryEntry>,
    liveSnapshot: LiveSnapshot = LiveSnapshot(),
    targets: List<OutputTarget> = emptyList(),
    voice: VoiceStatus = VoiceStatus(),
    state: HistoryState = remember { HistoryState() },
    onSelectEntry: (PlayHistoryEntry) -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? TrackFerryApp }
    val isLive = AdminApiHelper.rememberIsLive(app)
    val sourceCatalog by SourceCatalog.state.collectAsState()
    var selectedKind by state.kind
    var selectedDevice by state.device
    var page by state.page
    val remote = app != null && !app.switchingRepository.isSandboxMode()
    val deviceChoices = targets.filter { it.kind == OutputKind.XiaoAi && it.isOnline }
    LaunchedEffect(deviceChoices, selectedDevice) {
        if (selectedDevice.isNotEmpty() && (deviceChoices.size < 2 || deviceChoices.none { it.id == selectedDevice })) {
            selectedDevice = ""
            page = 0
        }
    }

    /** older 接着往前翻一页；否则取最新一页按编号合并，已翻出的旧页和翻到哪都不动。 */
    suspend fun load(app: TrackFerryApp, older: Boolean) {
        check(isLive) { "暂时连不上服务器" }
        val baseUrl = app.activeBaseUrl()
        val parsed = mutableListOf<PlayHistoryEntry>()
        val cmdRunByCmdId = state.runs
        if (!older) {
            val runs = AdminApiHelper.requestJson(app, "GET", "/api/takeover/runs?limit=200")
                .getOrThrow().optJSONArray("runs") ?: JSONArray()
            for (i in 0 until runs.length()) {
                val r = runs.optJSONObject(i) ?: continue
                val kind = r.optString("kind")
                val cmdId = r.optLong("command_id", 0L)
                if (kind == "command" && cmdId > 0L) {
                    cmdRunByCmdId[cmdId] = r
                    continue
                }
                val song = r.optJSONObject("song")
                val title = song?.optString("title").orEmpty().ifBlank { continue }
                val artist = song?.optString("artist").orEmpty()
                val album = song?.optString("album").orEmpty()
                val onlineRaw = song?.optString("online").orEmpty()
                val trackId = song?.optLong("track_id", 0L)?.takeIf { it > 0L }?.toString()
                    ?: onlineRaw.takeIf { it.isNotBlank() }?.let { "online:${it.removePrefix("online:")}" }
                    ?: ""
                val cov = song?.optString("cover").orEmpty()
                val srcKey = SourceCatalog.sourceKeyOf(onlineRaw, song?.optString("source"))
                val origin = song?.optString("origin").orEmpty()
                val sourceLabel = SourceCatalog.sourceDisplayName(srcKey, origin, sourceCatalog).ifBlank { "曲库" }
                val runId = r.optLong("id", i.toLong())
                val listName = song?.optString("list").orEmpty()
                parsed.add(
                    PlayHistoryEntry(
                        id = "run-$runId",
                        trackId = trackId,
                        title = title,
                        artist = artist,
                        album = album,
                        sourceLabel = sourceLabel,
                        outputName = r.optString("device_name").ifBlank { "音箱" },
                        playedAtMs = r.optLong("started_ms", System.currentTimeMillis()),
                        artwork = com.trackferry.nativeapp.network.ClientApiService.paletteForSeed("run-$runId-$title-$artist"),
                        coverUrl = if (cov.isNotBlank() && baseUrl.isNotBlank()) app.apiService.coverUrl(baseUrl, cov) else null,
                        outcomeLabel = runOutcomeText(r.optString("outcome"), r.optString("detail")),
                        outcome = r.optString("outcome"),
                        queryText = if (listName.isNotBlank()) "连播$listName" else "从曲库推送",
                        onlineKey = onlineRaw,
                        sourceKey = srcKey,
                        origin = origin,
                        deviceId = r.optString("device_id"),
                        isNative = false,
                        runId = runId,
                    ),
                )
            }
        }
        val cursor = if (older) "&before=${state.before}" else ""
        val response = AdminApiHelper.requestJson(app, "GET", "/api/commands?limit=$HISTORY_PAGE$cursor").getOrThrow()
        val cmds = if (response.isNull("commands") && response.has("commands")) JSONArray() else response.getJSONArray("commands")
        for (i in 0 until cmds.length()) {
            val c = cmds.optJSONObject(i) ?: continue
            val cmdId = c.optLong("id", i.toLong())
            val route = c.optJSONObject("route")
            val run = cmdRunByCmdId[cmdId]
            val intentKind = c.optString("intent_kind")
            val isFav = intentKind == "favorite"
            val decision = route?.optString("decision").orEmpty()
            val isNative = route == null || decision == "native"
            val query = c.optString("query")
            val title = if (isNative) {
                query.ifBlank { c.optString("intent_title") }
            } else {
                route?.optString("title").orEmpty().ifBlank { c.optString("intent_title") }.ifBlank { query }
            }
            if (title.isBlank()) continue
            val artist = if (isNative) "" else route?.optString("artist").orEmpty().ifBlank { c.optString("intent_artist") }
            val album = route?.optString("album").orEmpty()
            val cov = route?.optString("cover").orEmpty()
            val onlineRaw = run?.optJSONObject("song")?.optString("online").orEmpty().ifBlank { route?.optString("online").orEmpty() }
            val trackId = route?.optLong("track_id", 0L)?.takeIf { it > 0L }?.toString()
                ?: onlineRaw.takeIf { it.isNotBlank() }?.let { "online:${it.removePrefix("online:")}" }
                ?: ""
            val srcKey = when {
                isFav -> "favorite"
                isNative -> "xiaomi"
                else -> route?.optString("source").orEmpty().ifBlank { "library" }
            }
            val origin = if (isNative) "" else route?.optString("origin").orEmpty()
            val srcLabel = when {
                isFav -> "收藏"
                isNative -> "小爱"
                else -> SourceCatalog.sourceDisplayName(srcKey, origin, sourceCatalog).ifBlank { "曲库" }
            }
            val atMs = c.optLong("upstream_ms", 0L).takeIf { it > 0L }
                ?: c.optLong("seen_ms", System.currentTimeMillis())
            val runOutcome = run?.optString("outcome").orEmpty()
            val outcomeLabel = if (isNative) route?.optString("reason").orEmpty().ifBlank { "由小爱处理" }
                else runOutcomeText(runOutcome, run?.optString("detail").orEmpty())
            parsed.add(
                PlayHistoryEntry(
                    id = "cmd-$cmdId",
                    trackId = trackId,
                    title = title,
                    artist = artist,
                    album = album,
                    sourceLabel = srcLabel,
                    outputName = c.optString("device_name").ifBlank { "音箱" },
                    playedAtMs = atMs,
                    artwork = com.trackferry.nativeapp.network.ClientApiService.paletteForSeed("cmd-$cmdId-$title"),
                    coverUrl = if (!isNative && cov.isNotBlank() && baseUrl.isNotBlank()) app.apiService.coverUrl(baseUrl, cov) else null,
                    outcomeLabel = outcomeLabel,
                    outcome = runOutcome,
                    commandId = cmdId,
                    foundMs = route?.optLong("ms", 0L) ?: 0L,
                    queryText = query,
                    onlineKey = onlineRaw,
                    sourceKey = srcKey,
                    origin = origin,
                    deviceId = c.optString("device_id"),
                    isNative = isNative,
                    isFavoriteCmd = isFav,
                    runId = run?.optLong("id", 0L) ?: 0L,
                ),
            )
        }
        val next = cmds.optJSONObject(cmds.length() - 1)?.optLong("id") ?: 0L
        if (older || state.before == 0L) {
            state.more = cmds.length() == HISTORY_PAGE && next > 0 && (state.before == 0L || next < state.before)
            state.before = next
        }
        state.entries = (parsed + state.entries).distinctBy { it.id }.sortedByDescending { it.playedAtMs }
    }

    val effectiveHistory = if (remote) state.entries else history
    // 顶部筛选选项（对齐 Home.tsx:433-442）
    val kindChoices = remember(effectiveHistory, selectedKind) {
        val base = listOf("library", "kuwo", "kugou", "migu", "netease", "xiaomi", "favorite")
        val found = effectiveHistory.map { it.sourceKey.ifBlank { "library" } }
        (base + found).distinct().filter { k -> k == selectedKind || found.contains(k) }
    }
    val filteredHistory = remember(effectiveHistory, selectedKind, selectedDevice) {
        effectiveHistory.filter { e ->
            (selectedKind.isEmpty() || (e.sourceKey.ifBlank { "library" }) == selectedKind) &&
                (selectedDevice.isEmpty() || e.deviceId == selectedDevice)
        }
    }

    // 今日各来源统计（对齐 Home.tsx:386, 445）
    val todaySummary = remember(effectiveHistory, sourceCatalog) {
        val nowCal = Calendar.getInstance()
        val counts = linkedMapOf<String, Int>()
        effectiveHistory.forEach { e ->
            val cal = Calendar.getInstance().apply { timeInMillis = e.playedAtMs }
            if (cal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR) &&
                cal.get(Calendar.DAY_OF_YEAR) == nowCal.get(Calendar.DAY_OF_YEAR) &&
                !e.isFavoriteCmd
            ) {
                val k = e.sourceKey.ifBlank { "library" }
                counts[k] = (counts[k] ?: 0) + 1
            }
        }
        counts.entries.joinToString("　") { (k, v) ->
            val lbl = if (k == "xiaomi") "小爱" else SourceCatalog.stopLabel(k, sourceCatalog).ifBlank { k }
            "$lbl $v"
        }
    }

    val more = remote && state.more
    val needMore = historyNeedsMore(filteredHistory.size, page, more)
    val loading = needMore && state.error == null
    LaunchedEffect(loading, state.before, isLive) {
        if (loading && state.before > 0L && app != null) playbackResult { load(app, older = true) }
            .onFailure { state.error = it.message ?: "读取点歌记录失败" }
    }
    // 同网页 Home：开着时每 8 秒、实时流有变化时重读最新一页，断网恢复也靠它；退到后台就停。
    val owner = LocalLifecycleOwner.current
    var retry by remember { mutableIntStateOf(0) }
    val beat = liveSnapshot.flows.lastOrNull { it.kind != "try" }?.let { listOf(it.id, it.title, it.outcome, it.phase, it.done) }
    LaunchedEffect(owner, remote, isLive, beat, retry) {
        if (remote) owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                playbackResult { load(app!!, older = false) }
                    .onSuccess { state.error = null }
                    .onFailure { state.error = it.message ?: "读取点歌记录失败" }
                delay(8_000L)
            }
        }
    }
    val pageSize = HISTORY_ROWS
    val totalPages = ((filteredHistory.size + pageSize - 1) / pageSize).coerceAtLeast(1)
    val safePage = page.coerceIn(0, totalPages - 1)
    val pagedGrouped = remember(filteredHistory, safePage) {
        val slice = filteredHistory.drop(safePage * pageSize).take(pageSize)
        slice.groupBy { dayText(it.playedAtMs) }
    }
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    // 网页 .sheet 手机端 max-height: 78svh；扣掉抽屉顶栏、手势条和上下留白（约 82dp）留给内容区
    val sheetBodyMax = (screenHeightDp * 0.78f).dp -
        (DesignTokens.Layout.dockHeightDp + DesignTokens.Layout.folderTreeToggleDp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = sheetBodyMax.coerceAtLeast(DesignTokens.Layout.folderListMinDp)),
    ) {
        val watches = voice.devices.filter { deviceChoices.size <= 1 || it.state == "error" }
        if (watches.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp)) {
            keyedItems(watches, key = { it.name }) { device ->
                Text(device.text, color = when (device.state) {
                    "error" -> palette.bad
                    "listening" -> palette.ok
                    else -> palette.ink3
                }, fontSize = DesignTokens.TypeSize.caption, modifier = Modifier.padding(vertical = DesignTokens.Layout.spaceSmDp))
            }
        }
        // 1:1 复刻 .sheet .log-bar：纯文字 + 图标底部 2dp 下划线 Tab，无药丸胶囊底色
        if (kindChoices.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                item(key = "kind-all") {
                    val on = selectedKind.isEmpty()
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clickable {
                                selectedKind = ""
                                page = 0
                            }
                            .padding(vertical = DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        Text(
                            text = "全部",
                            color = if (on) palette.ink else palette.ink3,
                            fontSize = DesignTokens.TypeSize.caption,
                            fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                        )
                        Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                        Box(
                            modifier = Modifier
                                .width(DesignTokens.Layout.controlSecondaryIconDp)
                                .height(DesignTokens.Layout.dockCapsulePaddingDp / 2)
                                .background(if (on) palette.ink else Color.Transparent),
                        )
                    }
                }
                keyedItems(kindChoices, key = { "kind-$it" }) { k ->
                    val on = selectedKind == k
                    val lbl = when (k) {
                        "favorite" -> "收藏"
                        "xiaomi" -> "小爱"
                        else -> SourceCatalog.stopLabel(k, sourceCatalog).ifBlank { k }
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clickable {
                                selectedKind = if (on) "" else k
                                page = 0
                            }
                            .padding(vertical = DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                        ) {
                            if (k == "favorite") {
                                TfVectorIcon(
                                    icon = TfIcon.HeartFilled,
                                    tint = palette.heart,
                                    size = DesignTokens.Layout.gutterDp - DesignTokens.Layout.dockCapsulePaddingDp / 2,
                                )
                            } else {
                                SourceBadgeIcon(
                                    source = k,
                                    size = DesignTokens.Layout.gutterDp - DesignTokens.Layout.dockCapsulePaddingDp / 2,
                                )
                            }
                            Text(
                                text = lbl,
                                color = if (on) palette.ink else palette.ink3,
                                fontSize = DesignTokens.TypeSize.caption,
                                fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                            )
                        }
                        Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                        Box(
                            modifier = Modifier
                                .width(DesignTokens.Layout.nowBarCoverSizeDp)
                                .height(DesignTokens.Layout.dockCapsulePaddingDp / 2)
                                .background(if (on) palette.ink else Color.Transparent),
                        )
                    }
                }
            }
        }
        // 多音箱筛选行（纯文字下划线 Tab，对齐 .log-bar > div）
        if (deviceChoices.size > 1) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                keyedItems(deviceChoices, key = { "dev-${it.id}" }) { device ->
                    val on = selectedDevice == device.id
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clickable {
                                selectedDevice = if (on) "" else device.id
                                page = 0
                            }
                            .padding(vertical = DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        Text(
                            text = device.name,
                            color = if (on) palette.ink else palette.ink3,
                            fontSize = DesignTokens.TypeSize.caption,
                            fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                        )
                        Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                        Box(
                            modifier = Modifier
                                .width(DesignTokens.Layout.nowBarCoverSizeDp)
                                .height(DesignTokens.Layout.dockCapsulePaddingDp / 2)
                                .background(if (on) palette.ink else Color.Transparent),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))

        state.error?.let { error ->
            Text(error, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
            SheetEndAction("再试一次") { state.error = null; retry++ }
        }
        if (filteredHistory.isEmpty()) {
            if (loading) LoadingState("正在翻更早的记录")
            else if (state.error == null) Text(
                text = if (selectedKind.isNotEmpty() || selectedDevice.isNotEmpty()) "没有这样的记录" else "还没有记录",
                color = palette.ink3,
                fontSize = DesignTokens.TypeSize.caption,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = DesignTokens.Layout.nowBarRadiusDp),
            )
        } else {
            val listState = remember(selectedKind, selectedDevice, safePage) { LazyListState() }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
            ) {
                pagedGrouped.forEach { (dateLabel, entries) ->
                    item(key = "day-$dateLabel") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = DesignTokens.Layout.dockBottomMarginDp, bottom = DesignTokens.Layout.dockCapsulePaddingDp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = dateLabel,
                                color = palette.ink,
                                fontSize = DesignTokens.TypeSize.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (dateLabel == "今天" && todaySummary.isNotBlank()) {
                                Text(
                                    text = todaySummary,
                                    color = palette.ink2,
                                    fontSize = DesignTokens.TypeSize.micro,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    keyedItems(entries, key = { e -> e.id }) { entry ->
                        val liveFlow = if (entry.runId > 0L) {
                            liveSnapshot.flows.firstOrNull { !it.done && it.runId == entry.runId && it.phase.isNotBlank() }
                        } else null
                        val subLine = if (entry.isNative) {
                            entry.outcomeLabel.ifBlank { "由小爱处理" }
                        } else {
                            val tailNote = when {
                                entry.commandId <= 0L && (entry.queryText.startsWith("连播") || entry.queryText == "从曲库推送") -> entry.queryText
                                entry.queryText.isNotBlank() -> "“${entry.queryText}”"
                                else -> "从曲库推送"
                            }.let { note ->
                                val by = if (entry.commandId > 0L || entry.runId <= 0L) "" else liveSnapshot.flows.firstOrNull { it.runId == entry.runId }?.by.orEmpty()
                                if (by.isBlank()) note else listOf("$by 点的", note.takeIf { it.startsWith("连播") }.orEmpty()).filter { it.isNotBlank() }.joinToString("　")
                            }
                            listOf(entry.artist, tailNote).filter { it.isNotBlank() }.joinToString("　")
                        }
                        // 1:1 复刻 .sheet .log-day li > button：透明扁平列表行 + 底部极淡 1dp 分隔线（手机端隐藏时间列）
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectEntry(entry) }
                                    .padding(vertical = DesignTokens.Layout.space2xlDp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (entry.isNative) {
                                    Box(
                                        modifier = Modifier
                                            .size(DesignTokens.Layout.chipHeightDp)
                                            .clip(RoundedCornerShape(DesignTokens.Layout.folderIndentDp))
                                            .background(palette.ink.copy(alpha = 0.08f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (entry.isFavoriteCmd) {
                                            TfVectorIcon(icon = TfIcon.HeartFilled, tint = palette.heart, size = DesignTokens.Layout.gutterDp)
                                        } else {
                                            SourceBadgeIcon(source = "xiaomi", size = DesignTokens.Layout.controlSecondaryIconDp)
                                        }
                                    }
                                } else {
                                    CoverArtwork(
                                        artwork = entry.artwork,
                                        size = DesignTokens.Layout.chipHeightDp,
                                        cornerRadius = DesignTokens.Layout.folderIndentDp,
                                        coverUrl = entry.coverUrl,
                                    )
                                }
                                Spacer(Modifier.width(DesignTokens.Layout.space2xlDp))
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXsDp),
                                ) {
                                    Text(
                                        text = entry.title,
                                        color = palette.ink,
                                        fontSize = DesignTokens.TypeSize.pickTitle,
                                        lineHeight = DesignTokens.TypeSize.pickTitleLineHeight,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = subLine,
                                        color = palette.ink2,
                                        fontSize = DesignTokens.TypeSize.caption,
                                        lineHeight = DesignTokens.TypeSize.captionLineHeight,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(DesignTokens.Layout.spaceXlDp))
                                Column(
                                    horizontalAlignment = Alignment.End,
                                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
                                ) {
                                    // 网页 .tag 无底色、无内边距，只留有色文字；上下 2dp 仅用于保持行高不变
                                    if (liveFlow != null) {
                                        val ph = when (liveFlow.phase) {
                                            "playing" -> "正在播放"
                                            "paused" -> "停着"
                                            "talking" -> "小爱在说话"
                                            else -> "正在接着放"
                                        }
                                        Text(
                                            text = ph,
                                            color = palette.ok,
                                            fontSize = DesignTokens.TypeSize.micro,
                                            lineHeight = DesignTokens.TypeSize.microLineHeight,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            modifier = Modifier.padding(vertical = DesignTokens.Layout.space2xsDp),
                                        )
                                    } else if (entry.outcome.isNotBlank() && entry.outcome != "confirmed") {
                                        // 没放成或还没确认的，在行里就看得出来
                                        val tagColor = when (entry.outcome) {
                                            "failed", "error" -> palette.bad
                                            "fetched", "dispatched" -> palette.stone
                                            else -> palette.ink2
                                        }
                                        Text(
                                            text = runOutcomeText(entry.outcome, if (entry.outcomeLabel == "已停止") "按了停止" else ""),
                                            color = tagColor,
                                            fontSize = DesignTokens.TypeSize.micro,
                                            lineHeight = DesignTokens.TypeSize.microLineHeight,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            modifier = Modifier.padding(vertical = DesignTokens.Layout.space2xsDp),
                                        )
                                    }
                                    if (entry.outputName.isNotBlank()) {
                                        Text(
                                            text = entry.outputName,
                                            color = palette.ink2,
                                            fontSize = DesignTokens.TypeSize.folderNote,
                                            lineHeight = DesignTokens.TypeSize.folderNoteLineHeight,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = DesignTokens.Layout.auroraButtonDp + DesignTokens.Layout.spaceSmDp),
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
                                    ) {
                                        if (!entry.isFavoriteCmd) {
                                            SourceBadgeIcon(
                                                source = if (entry.isNative) "xiaomi" else entry.sourceKey.ifBlank { "library" },
                                                origin = if (entry.isNative) null else entry.origin.ifBlank { null },
                                                size = DesignTokens.Layout.space3xlDp,
                                            )
                                        }
                                        Text(
                                            text = entry.sourceLabel,
                                            color = palette.ink2,
                                            fontSize = DesignTokens.TypeSize.folderNote,
                                            lineHeight = DesignTokens.TypeSize.folderNoteLineHeight,
                                            fontWeight = FontWeight.Normal,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(DesignTokens.Glass.borderWidth)
                                    .background(palette.ink.copy(alpha = 0.07f)),
                            )
                        }
                    }
                }
                if (totalPages > 1 || more) {
                    item(key = "pager") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = DesignTokens.Layout.dockBottomMarginDp, bottom = DesignTokens.Layout.dockCapsulePaddingDp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "较新",
                                color = if (safePage > 0) palette.ink else palette.ink3.copy(alpha = 0.6f),
                                fontSize = DesignTokens.TypeSize.caption,
                                modifier = Modifier
                                    .clickable(enabled = safePage > 0) { page = (safePage - 1).coerceAtLeast(0) }
                                    .padding(vertical = DesignTokens.Layout.trackCoverRadiusDp),
                            )
                            Text(
                                text = if (more) (safePage + 1).toString() else "${safePage + 1} / $totalPages",
                                color = palette.ink2,
                                fontSize = DesignTokens.TypeSize.caption,
                            )
                            Text(
                                text = if (loading && safePage == totalPages - 1) "在翻" else "更早",
                                color = if (safePage < totalPages - 1) palette.ink else palette.ink3.copy(alpha = 0.6f),
                                fontSize = DesignTokens.TypeSize.caption,
                                modifier = Modifier
                                    .clickable(enabled = safePage < totalPages - 1) { page = (safePage + 1).coerceAtMost(totalPages - 1) }
                                    .padding(vertical = DesignTokens.Layout.trackCoverRadiusDp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 5b. 单条点歌记录详情抽屉（完整复刻 `Home.tsx:563` `RecordCard`）：
 * 标题「这条点歌」、封面与曲目信息、时间/来源/结果事实卡片、
 * 重放只用卡片内选的设备，不改当前控制对象。
 */
@Composable
fun RecordDetailBottomSheet(
    visible: Boolean,
    entry: PlayHistoryEntry?,
    targets: List<OutputTarget>,
    playback: PlaybackSnapshot,
    liveSnapshot: LiveSnapshot,
    onDismiss: () -> Unit,
    showBack: Boolean = false,
    onBack: (() -> Unit)? = null,
    onReplay: suspend (PlayHistoryEntry, OutputTarget) -> Unit,
) {
    GlassBottomSheet(
        visible = visible && entry != null,
        title = "这条点歌",
        onDismiss = onDismiss,
        showBack = showBack,
        onBack = onBack,
    ) {
        if (entry == null) return@GlassBottomSheet
        RecordDetailSheetContent(
            entry = entry,
            targets = targets,
            playback = playback,
            liveSnapshot = liveSnapshot,
            onReplay = onReplay,
        )
    }
}

@Composable
internal fun RecordDetailSheetContent(
    entry: PlayHistoryEntry,
    targets: List<OutputTarget>,
    playback: PlaybackSnapshot,
    liveSnapshot: LiveSnapshot,
    onReplay: suspend (PlayHistoryEntry, OutputTarget) -> Unit,
    onSearchEntry: ((PlayHistoryEntry) -> Unit)? = null,
    onOpenFlow: ((PlayHistoryEntry) -> Unit)? = null,
) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    var targetId by remember(entry.id) { mutableStateOf(replayTargetId(targets, entry.deviceId, playback.outputTargetId)) }
    val target = targets.firstOrNull { it.id == targetId && (it.kind == OutputKind.Local || it.isOnline) }
    var busy by remember(entry.id) { mutableStateOf(false) }
    var error by remember(entry.id) { mutableStateOf<String?>(null) }
    val momentText = remember(entry.playedAtMs) { formatHistoryMoment(entry.playedAtMs) }
    val canReplay = !entry.isNative && (entry.trackId.isNotBlank() || entry.onlineKey.isNotBlank())

    Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        // 顶部曲目行（对齐 .rc-song）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (entry.isNative) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                        .background(palette.ink.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center,
                ) { SourceBadgeIcon(source = "xiaomi", size = DesignTokens.Layout.controlSecondaryIconDp) }
            } else {
                CoverArtwork(
                    artwork = entry.artwork,
                    size = 64.dp,
                    cornerRadius = DesignTokens.Layout.trackCoverRadiusDp,
                    coverUrl = entry.coverUrl,
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    color = palette.inkBright,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                val byLine = if (entry.isNative) "" else entry.artist
                if (byLine.isNotBlank()) {
                    Text(
                        text = byLine,
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 三行事实（对齐 .rc-facts：什么时候 / 说的是 / 结果）
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = DesignTokens.Layout.gutterDp, bottom = DesignTokens.Layout.gutterDp),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
        ) {
            RecordFactRow(
                label = "什么时候",
                value = listOf(momentText, entry.outputName).filter { it.isNotBlank() }.joinToString("，"),
            )
            if (entry.said.isNotBlank()) RecordFactRow(label = "说的是", value = "“${entry.said}”")
            RecordFactRow(label = "结果", value = recordResultText(entry))
        }

        if (!canReplay) {
            Text(
                text = if (entry.isNative) "这句是小爱自己处理的，没有可以重放的歌。" else "这条记录没存下能重放的版本。",
                color = palette.ink2,
                fontSize = DesignTokens.TypeSize.caption,
                modifier = Modifier.padding(bottom = DesignTokens.Layout.dockBottomMarginDp),
            )
        }
        // 主按钮：可重放时「在<设备>再放一次」，否则「去搜这首」；小爱自己处理的没有歌可搜
        if (!entry.isNative) Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .clip(CircleShape)
                .background(palette.ink)
                .clickable(enabled = !busy) {
                    if (!canReplay) onSearchEntry?.invoke(entry)
                    else if (target == null) error = "设备已离线，请换个地方播放"
                    else if (!busy) {
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                playbackResult { onReplay(entry, target) }.onFailure { error = it.message ?: "播放失败" }
                            } finally { busy = false }
                        }
                    }
                },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) PlaybackSpinner() else TfVectorIcon(
                icon = if (canReplay) TfIcon.Play else TfIcon.Search,
                tint = palette.inkInv,
                size = DesignTokens.Layout.space3xlDp,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (canReplay) "在${target?.name ?: "原设备"}再放一次" else "去搜这首",
                color = palette.inkInv,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Spacer(Modifier.height(10.dp))

        error?.let { Text(it, color = palette.bad, fontSize = DesignTokens.TypeSize.caption) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                if (canReplay) InlineOutputPicker(targets, targetId, playback, liveSnapshot, replay = true, enabled = !busy) {
                    targetId = it
                    error = null
                }
            }
            if (onOpenFlow != null && (entry.commandId > 0L || entry.runId > 0L)) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable { onOpenFlow(entry) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = "看它怎么走", color = palette.stone, fontSize = DesignTokens.TypeSize.caption)
                }
            }
        }
    }
}

@Composable
private fun RecordFactRow(
    label: String,
    value: String,
) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            color = palette.ink3,
            fontSize = DesignTokens.TypeSize.caption,
            lineHeight = DesignTokens.TypeSize.bodyLineHeight,
            modifier = Modifier.width(with(LocalDensity.current) { (DesignTokens.TypeSize.caption * 5f).toDp() }),
        )
        Text(
            text = value,
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.caption,
            lineHeight = DesignTokens.TypeSize.bodyLineHeight,
            modifier = Modifier.weight(1f),
        )
    }
}

internal fun createPlaylistTitle(sources: List<PlaylistSource>) =
    if (sources.count { it.canCreate } > 1) "新建歌单" else "新建本地歌单"

@Composable
private fun PlaylistSourceChips(chips: List<PlaylistSource>, selected: String, busy: Boolean, onSelect: (String) -> Unit) {
    val palette = LocalPalette.current
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        keyedItems(chips, key = { it.id }) { src ->
            val on = selected == src.id
            Text(
                text = src.name,
                color = if (on) palette.inkBright else palette.ink2,
                fontSize = DesignTokens.TypeSize.micro,
                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (on) palette.ink.copy(alpha = 0.14f) else palette.ink.copy(alpha = 0.06f))
                    .clickable(enabled = !busy) { onSelect(src.id) }
                    .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp, vertical = DesignTokens.Layout.sheetHandleHeightDp),
            )
        }
    }
}

/** 曲库、全部歌单与加歌抽屉共用同一个 NewList。切换来源时保留已经输入的名字。 */
@Composable
internal fun NewPlaylistForm(
    sources: List<PlaylistSource>, initial: String = "local", adding: Boolean = false,
    write: PlaylistWriteState = remember { PlaylistWriteState() },
    isOpen: () -> Boolean, onCancel: () -> Unit, onCreated: (Playlist) -> Unit,
) {
    val app = LocalContext.current.applicationContext as? TrackFerryApp
    val session = LocalListSession.current
    val palette = LocalPalette.current
    var name by remember { mutableStateOf("") }
    var source by remember { mutableStateOf(initial) }
    var busy by write.busy
    var error by write.error
    val creatable = sources.filter { it.canCreate }.ifEmpty { listOf(PlaylistSource.Local) }
    val destination = creatable.firstOrNull { it.id == source } ?: creatable.firstOrNull { it.id == "local" } ?: creatable.first()
    val limit = if (destination.id == "feiniu") 32 else 40
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp)) {
        OutlinedTextField(value = name, onValueChange = {
            if (it.length <= limit || it.length < name.length) { name = it; error = null }
        }, label = { Text("歌单名称") }, placeholder = { Text("输入歌单名称") }, singleLine = true, enabled = !busy,
            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = palette.inkBright, unfocusedTextColor = palette.ink,
                focusedBorderColor = palette.stone, unfocusedBorderColor = palette.line, focusedLabelColor = palette.stone,
                unfocusedLabelColor = palette.ink3, cursorColor = palette.stone),
            modifier = Modifier.fillMaxWidth().spec("lists.name").focusRequester(focus))
        if (creatable.size > 1) {
            Text("保存到", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
            PlaylistSourceChips(creatable, destination.id, busy) { source = it; error = null }
        } else Text("保存在 ${destination.name}。", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
        error?.let { Text(it, color = palette.bad, fontSize = DesignTokens.TypeSize.caption) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            PwaButton("取消", kind = PwaBtnKind.Quiet, small = true, enabled = !busy, onClick = onCancel)
            Spacer(Modifier.width(DesignTokens.Layout.spaceMdDp))
            PwaButton(when { !busy -> "创建歌单"; adding -> "正在新建并加入"; else -> "正在新建" },
                kind = PwaBtnKind.Primary, small = true, enabled = !busy && name.isNotBlank() && name.length <= limit,
                onClick = {
                    if (busy || !isOpen() || name.isBlank() || name.length > limit) return@PwaButton
                    if (app == null || session == null || !session.current()) {
                        error = "未连接到 TrackFerry 服务端"
                        return@PwaButton
                    }
                    app.haptics.lightTick()
                    busy = true
                    error = null
                    app.writeScope.launch {
                        val result = try {
                            playbackResult {
                                if (app.serverConfig.value.isSandboxMode) app.repository.createPlaylist(name.trim())
                                else app.networkRepository.createPlaylistAt(session, name, destination.id)
                            }
                        } finally { busy = false }
                        if (!session.current()) return@launch
                        result.onSuccess(onCreated).onFailure {
                            val message = it.message ?: "新建歌单失败"
                            if (isOpen()) error = message else app.playbackStore.setErrorMessage("「${name.trim()}」没有建成：$message")
                        }
                    }
                })
        }
    }
}

/**
 * 7. 10 段参量均衡器抽屉
 */
@Composable
fun EqBottomSheet(
    visible: Boolean,
    eqState: EqState,
    onDismiss: () -> Unit,
    showBack: Boolean = false,
    onBack: (() -> Unit)? = null,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectPreset: (String) -> Unit,
    onBandChange: (Int, Float) -> Unit,
    onResetFlat: () -> Unit,
) {
    GlassBottomSheet(
        visible = visible,
        title = "均衡器",
        onDismiss = onDismiss,
        headerAction = {
            EqSheetHeaderAction(
                enabled = eqState.enabled,
                onResetFlat = onResetFlat,
                onToggleEnabled = onToggleEnabled,
            )
        },
        showBack = showBack,
        onBack = onBack,
    ) {
        EqSheetContent(
            eqState = eqState,
            onSelectPreset = onSelectPreset,
            onBandChange = onBandChange,
        )
    }
}

@Composable
internal fun EqSheetHeaderAction(
    enabled: Boolean,
    bypassed: Boolean = false,
    onToggleBypass: () -> Unit = {},
    onResetFlat: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
    ) {
        if (enabled) {
            val abBg by animateColorAsState(
                targetValue = if (bypassed) palette.stone.copy(alpha = 0.22f) else palette.ink.copy(alpha = 0.08f),
                animationSpec = tween(180),
                label = "EqAbBg",
            )
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(abBg)
                    .border(
                        DesignTokens.Glass.borderWidth * 0.7f,
                        if (bypassed) palette.stone.copy(alpha = 0.6f) else palette.lineSoft,
                        CircleShape,
                    )
                    .clickable(onClick = onToggleBypass)
                    .padding(horizontal = DesignTokens.Layout.trackCoverRadiusDp, vertical = DesignTokens.Layout.dockCapsulePaddingDp),
            ) {
                Text(
                    text = if (bypassed) "原声对比" else "A/B",
                    color = if (bypassed) palette.stone else palette.ink2,
                    fontSize = DesignTokens.TypeSize.micro,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Text(
            text = "重置",
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.caption,
            modifier = Modifier
                .clip(RoundedCornerShape(DesignTokens.Layout.nowBarCoverRadiusDp))
                .clickable(onClick = onResetFlat)
                .padding(horizontal = DesignTokens.Layout.trackCoverRadiusDp, vertical = DesignTokens.Layout.sheetHandleHeightDp),
        )
        TfSwitch(
            checked = enabled,
            onCheckedChange = onToggleEnabled,
        )
    }
}

@Composable
internal fun EqSheetContent(
    eqState: EqState,
    onSelectPreset: (String) -> Unit,
    onBandChange: (Int, Float) -> Unit,
    onPreampChange: (Float) -> Unit = {},
    onAutoPreampChange: (Boolean) -> Unit = {},
    onBassBoostChange: (Float) -> Unit = {},
    onStereoWidthChange: (Float) -> Unit = {},
    onBalanceChange: (Float) -> Unit = {},
) {
    val palette = LocalPalette.current
    val active = eqState.enabled && !eqState.bypassed
    var draggingBandIdx by remember { mutableIntStateOf(-1) }
    var advancedOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
    ) {
        // 1. 硬件音频引擎状态条（实时展示 32-bit 浮点参量引擎 / 自动防削波衰减量）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                .background(palette.ink.copy(alpha = if (palette.isDark) 0.06f else 0.05f))
                .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp, vertical = DesignTokens.Layout.trackCoverRadiusDp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp)) {
                Box(
                    modifier = Modifier
                        .size(DesignTokens.Layout.trackCoverRadiusDp)
                        .clip(CircleShape)
                        .background(
                            when {
                                !eqState.enabled -> palette.ink3
                                eqState.bypassed -> palette.stone
                                eqState.hardwareAttached -> palette.ok
                                else -> palette.teal
                            },
                        ),
                )
                Text(
                    text = when {
                        !eqState.enabled -> "均衡器已关闭（纯直通）"
                        eqState.bypassed -> "A/B 对比中：当前为未调音原声"
                        else -> eqState.engineLabel
                    },
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.micro,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val effPre = if (eqState.active) eqState.effectivePreampDb else 0f
            Text(
                text = if (eqState.autoPreamp && eqState.active && effPre < eqState.preampDb) "目标前级 %+.1fdB".format(effPre) else "前级 %+.1fdB".format(effPre),
                color = if (active) palette.stone else palette.ink3,
                fontSize = DesignTokens.TypeSize.micro,
                fontWeight = FontWeight.Medium,
            )
        }

        // 2. 12 套专业预设胶囊（含原版 8 套官方预设 + 4 套发烧场景 + 自定义状态）
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
        ) {
            if (eqState.presetId == "custom") {
                item(key = "eq_preset_custom") {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(palette.stone)
                            .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp, vertical = DesignTokens.Layout.sheetHandleHeightDp + 2.dp),
                    ) {
                        Text(
                            text = "自定义",
                            color = palette.inkOnStone,
                            fontSize = DesignTokens.TypeSize.caption,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            keyedItems(EqPresets.presets, key = { it.id }, contentType = { "eq_preset" }) { preset ->
                val selected = eqState.presetId == preset.id
                val bgColor by animateColorAsState(
                    targetValue = if (selected) palette.stone else palette.elevated2,
                    animationSpec = tween(180),
                    label = "EqPresetBg",
                )
                val txtColor by animateColorAsState(
                    targetValue = if (selected) palette.inkOnStone else palette.ink,
                    animationSpec = tween(180),
                    label = "EqPresetTxt",
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(bgColor)
                        .clickable { onSelectPreset(preset.id) }
                        .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp, vertical = DesignTokens.Layout.sheetHandleHeightDp + 2.dp),
                ) {
                    Text(
                        text = preset.name,
                        color = txtColor,
                        fontSize = DesignTokens.TypeSize.caption,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }

        // 3. 可交互手绘 10 段频率响应贝塞尔曲线画布（手指直接点击/横滑雕刻曲线）
        val curveAccent = if (active) palette.stone else palette.ink3
        val curveTeal = if (active) palette.teal else palette.ink3
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(DesignTokens.Layout.playerCoverDp + DesignTokens.Layout.sheetHandleWidthDp)
                .clip(RoundedCornerShape(DesignTokens.Layout.gutterDp))
                .background(palette.ink.copy(alpha = if (palette.isDark) 0.055f else 0.045f))
                .border(DesignTokens.Glass.borderWidth * 0.7f, palette.lineSoft, RoundedCornerShape(DesignTokens.Layout.gutterDp))
                .pointerInput(eqState.enabled, eqState.bands.size) {
                    fun updateAt(pos: Offset) {
                        if (!eqState.enabled || eqState.bands.isEmpty()) return
                        val padLeft = size.width * 0.11f
                        val padRight = size.width * 0.05f
                        val usableW = (size.width - padLeft - padRight).coerceAtLeast(1f)
                        val padY = size.height * 0.15f
                        val usableH = (size.height - padY * 2f).coerceAtLeast(1f)
                        val ratioX = ((pos.x - padLeft) / usableW).coerceIn(0f, 1f)
                        val idx = (ratioX * eqState.bands.lastIndex).roundToInt().coerceIn(0, eqState.bands.lastIndex)
                        val ratioY = ((pos.y - padY) / usableH).coerceIn(0f, 1f)
                        val db = 12f - ratioY * 24f
                        draggingBandIdx = idx
                        onBandChange(idx, db)
                    }
                    detectDragGestures(
                        onDragStart = { updateAt(it) },
                        onDragEnd = { draggingBandIdx = -1 },
                        onDragCancel = { draggingBandIdx = -1 },
                        onDrag = { change, _ ->
                            change.consume()
                            updateAt(change.position)
                        },
                    )
                }
                .pointerInput(eqState.enabled, eqState.bands.size) {
                    detectTapGestures { pos ->
                        if (!eqState.enabled || eqState.bands.isEmpty()) return@detectTapGestures
                        val padLeft = size.width * 0.11f
                        val padRight = size.width * 0.05f
                        val usableW = (size.width - padLeft - padRight).coerceAtLeast(1f)
                        val padY = size.height * 0.15f
                        val usableH = (size.height - padY * 2f).coerceAtLeast(1f)
                        val ratioX = ((pos.x - padLeft) / usableW).coerceIn(0f, 1f)
                        val idx = (ratioX * eqState.bands.lastIndex).roundToInt().coerceIn(0, eqState.bands.lastIndex)
                        val ratioY = ((pos.y - padY) / usableH).coerceIn(0f, 1f)
                        onBandChange(idx, 12f - ratioY * 24f)
                    }
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val padLeft = size.width * 0.11f
                val padRight = size.width * 0.05f
                val usableW = (size.width - padLeft - padRight).coerceAtLeast(1f)
                val padY = size.height * 0.15f
                val usableH = (size.height - padY * 2f).coerceAtLeast(1f)
                val zeroY = padY + usableH * 0.5f

                // 参考网格线（+12 / +6 / 0 / -6 / -12 dB）
                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEachIndexed { i, frac ->
                    val y = padY + usableH * frac
                    drawLine(
                        color = palette.lineSoft.copy(alpha = if (i == 2) 0.55f else 0.28f),
                        start = Offset(padLeft, y),
                        end = Offset(size.width - padRight, y),
                        strokeWidth = if (i == 2) 1.4f else 0.9f,
                        pathEffect = if (i == 2) null else dash,
                    )
                }

                val bands = eqState.bands
                if (bands.size >= 2) {
                    val pts = bands.mapIndexed { idx, band ->
                        val x = padLeft + usableW * (idx.toFloat() / bands.lastIndex)
                        val normY = (12f - band.gainDb.coerceIn(-12f, 12f)) / 24f
                        Offset(x, padY + usableH * normY)
                    }

                    val curvePath = Path().apply {
                        moveTo(pts.first().x, pts.first().y)
                        for (i in 0 until pts.lastIndex) {
                            val p0 = pts[i]
                            val p1 = pts[i + 1]
                            val midX = (p0.x + p1.x) * 0.5f
                            cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
                        }
                    }

                    // 曲线与 0 dB 基线之间的柔光渐变填充
                    val fillPath = Path().apply {
                        addPath(curvePath)
                        lineTo(pts.last().x, zeroY)
                        lineTo(pts.first().x, zeroY)
                        close()
                    }
                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            0.0f to curveAccent.copy(alpha = 0.28f),
                            0.5f to curveTeal.copy(alpha = 0.08f),
                            1.0f to curveTeal.copy(alpha = 0.22f),
                            startY = padY,
                            endY = padY + usableH,
                        ),
                    )

                    // 平滑发光频响曲线
                    drawPath(
                        path = curvePath,
                        brush = Brush.horizontalGradient(listOf(curveAccent, curveTeal, curveAccent)),
                        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )

                    // 10 个频点控制圆点
                    pts.forEachIndexed { idx, pt ->
                        val focused = idx == draggingBandIdx
                        if (focused) {
                            drawCircle(
                                color = curveAccent.copy(alpha = 0.24f),
                                radius = 10.dp.toPx(),
                                center = pt,
                            )
                        }
                        drawCircle(
                            color = if (focused) palette.inkBright else curveAccent,
                            radius = if (focused) 4.5.dp.toPx() else 3.2.dp.toPx(),
                            center = pt,
                        )
                    }
                }
            }
            Text(
                text = "+12",
                color = palette.ink3,
                fontSize = 9.sp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = DesignTokens.Layout.trackCoverRadiusDp, top = DesignTokens.Layout.dockCapsulePaddingDp),
            )
            Text(
                text = "0 dB",
                color = palette.ink3,
                fontSize = 9.sp,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = DesignTokens.Layout.trackCoverRadiusDp),
            )
            Text(
                text = "-12",
                color = palette.ink3,
                fontSize = 9.sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = DesignTokens.Layout.trackCoverRadiusDp, bottom = DesignTokens.Layout.dockCapsulePaddingDp),
            )
        }

        // 4. 专业 10 段竖向推子阵列（一屏全览，支持单指直接竖向微调）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(DesignTokens.Layout.playerCoverDp + DesignTokens.Layout.trackCoverSizeDp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            eqState.bands.forEachIndexed { idx, band ->
                VerticalEqFader(
                    label = band.label,
                    gainDb = band.gainDb,
                    enabled = active,
                    highlighted = idx == draggingBandIdx,
                    onChange = { next -> onBandChange(idx, next) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }

        // 5. 专业音频调校折叠区（防削波保护 / 前级增益 / 低音增强 / 立体声场 / 声道平衡）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(DesignTokens.Layout.gutterDp))
                .background(palette.ink.copy(alpha = if (palette.isDark) 0.05f else 0.04f))
                .border(DesignTokens.Glass.borderWidth * 0.7f, palette.lineSoft, RoundedCornerShape(DesignTokens.Layout.gutterDp)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { advancedOpen = !advancedOpen }
                    .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp, vertical = DesignTokens.Layout.playerCoverRadiusDp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "专业音频调校（前级 · 防削波 · 声场 · 平衡）",
                    color = palette.ink,
                    fontSize = DesignTokens.TypeSize.caption,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = if (advancedOpen) "收起" else "展开",
                    color = palette.stone,
                    fontSize = DesignTokens.TypeSize.micro,
                    fontWeight = FontWeight.Medium,
                )
            }
            AnimatedVisibility(
                visible = advancedOpen,
                enter = expandVertically(spring(dampingRatio = 0.86f, stiffness = 420f)) + fadeIn(tween(180)),
                exit = shrinkVertically(spring(dampingRatio = 0.90f, stiffness = 460f)) + fadeOut(tween(140)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = DesignTokens.Layout.dockBottomMarginDp,
                            end = DesignTokens.Layout.dockBottomMarginDp,
                            bottom = DesignTokens.Layout.dockBottomMarginDp,
                        ),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "自动补偿前级",
                                color = palette.inkBright,
                                fontSize = DesignTokens.TypeSize.caption,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "按调音后的整体频响预留余量。峰值快过线时会先把音量轻轻压低，不削波形。",
                                color = palette.ink3,
                                fontSize = DesignTokens.TypeSize.micro,
                            )
                        }
                        Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                        TfSwitch(
                            checked = eqState.autoPreamp,
                            onCheckedChange = onAutoPreampChange,
                        )
                    }

                    EqProSliderRow(
                        label = "前级增益",
                        valueText = "%+.1f dB".format(eqState.preampDb),
                        value = eqState.preampDb,
                        range = -12f..6f,
                        enabled = active,
                        onValueChange = onPreampChange,
                        onReset = { onPreampChange(0f) },
                    )
                    EqProSliderRow(
                        label = "低音增强",
                        valueText = "${(eqState.bassBoost * 100f).roundToInt()}%",
                        value = eqState.bassBoost,
                        range = 0f..1f,
                        enabled = active,
                        onValueChange = onBassBoostChange,
                        onReset = { onBassBoostChange(0f) },
                    )
                    EqProSliderRow(
                        label = "立体声场",
                        valueText = "${(eqState.stereoWidth * 100f).roundToInt()}%",
                        value = eqState.stereoWidth,
                        range = 0f..1f,
                        enabled = active,
                        onValueChange = onStereoWidthChange,
                        onReset = { onStereoWidthChange(0f) },
                    )
                    val balText = when {
                        eqState.balance < -0.02f -> "左 ${(-eqState.balance * 100f).roundToInt()}%"
                        eqState.balance > 0.02f -> "右 ${(eqState.balance * 100f).roundToInt()}%"
                        else -> "居中"
                    }
                    EqProSliderRow(
                        label = "声道平衡",
                        valueText = balText,
                        value = eqState.balance,
                        range = -1f..1f,
                        enabled = active,
                        onValueChange = onBalanceChange,
                        onReset = { onBalanceChange(0f) },
                    )
                }
            }
        }
    }
}

@Composable
private fun VerticalEqFader(
    label: String,
    gainDb: Float,
    enabled: Boolean,
    highlighted: Boolean,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val activeColor = if (enabled) palette.stone else palette.ink3
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = if (gainDb > 0.05f) "+${gainDb.roundToInt()}" else "${gainDb.roundToInt()}",
            color = if (highlighted) palette.stone else if (enabled && gainDb != 0f) palette.inkBright else palette.ink3,
            fontSize = 9.sp,
            fontWeight = if (highlighted || gainDb != 0f) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
        Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(enabled) {
                    fun updateY(y: Float) {
                        if (!enabled) return
                        val pad = size.height * 0.08f
                        val usable = (size.height - pad * 2f).coerceAtLeast(1f)
                        val frac = ((y - pad) / usable).coerceIn(0f, 1f)
                        onChange(12f - frac * 24f)
                    }
                    detectDragGestures(
                        onDragStart = { updateY(it.y) },
                        onDrag = { change, _ ->
                            change.consume()
                            updateY(change.position.y)
                        },
                    )
                }
                .pointerInput(enabled) {
                    detectTapGestures(
                        onDoubleTap = { if (enabled) onChange(0f) },
                        onTap = { pos ->
                            if (!enabled) return@detectTapGestures
                            val pad = size.height * 0.08f
                            val usable = (size.height - pad * 2f).coerceAtLeast(1f)
                            val frac = ((pos.y - pad) / usable).coerceIn(0f, 1f)
                            onChange(12f - frac * 24f)
                        },
                    )
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width * 0.5f
                val pad = size.height * 0.08f
                val usable = (size.height - pad * 2f).coerceAtLeast(1f)
                val zeroY = pad + usable * 0.5f
                val normY = (12f - gainDb.coerceIn(-12f, 12f)) / 24f
                val thumbY = pad + usable * normY

                // 背景轨
                drawLine(
                    color = palette.lineSoft,
                    start = Offset(cx, pad),
                    end = Offset(cx, pad + usable),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                // 从 0 dB 中线向当前增益延伸的激活条
                drawLine(
                    color = activeColor,
                    start = Offset(cx, zeroY),
                    end = Offset(cx, thumbY),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                // 0 dB 中线刻度
                drawLine(
                    color = palette.ink3.copy(alpha = 0.5f),
                    start = Offset(cx - 5.dp.toPx(), zeroY),
                    end = Offset(cx + 5.dp.toPx(), zeroY),
                    strokeWidth = 1.dp.toPx(),
                )
                // 推子圆点
                drawCircle(
                    color = if (enabled) palette.inkBright else palette.ink3,
                    radius = if (highlighted) 6.dp.toPx() else 4.8.dp.toPx(),
                    center = Offset(cx, thumbY),
                )
            }
        }
        Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
        Text(
            text = label,
            color = palette.ink3,
            fontSize = 9.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

@Composable
private fun EqProSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    onReset: () -> Unit,
) {
    val palette = LocalPalette.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = palette.ink2,
                fontSize = DesignTokens.TypeSize.micro,
            )
            Text(
                text = valueText,
                color = if (enabled) palette.stone else palette.ink3,
                fontSize = DesignTokens.TypeSize.micro,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(enabled = enabled, onClick = onReset)
                    .padding(horizontal = DesignTokens.Layout.sheetHandleHeightDp),
            )
        }
        TfSlider(
            value = value,
            onValueChange = { if (enabled) onValueChange(it) },
            valueRange = range,
            activeColor = if (enabled) palette.stone else palette.ink3,
            trackColor = palette.line,
            thumbColor = if (enabled) palette.inkBright else palette.ink3,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 8. 音质与码率切换抽屉
 */
@Composable
fun QualityBottomSheet(
    visible: Boolean,
    currentTier: QualityTier,
    onDismiss: () -> Unit,
    showBack: Boolean = false,
    onBack: (() -> Unit)? = null,
    onSelectTier: (QualityTier) -> Unit,
) {
    GlassBottomSheet(
        visible = visible,
        title = "换个版本",
        onDismiss = onDismiss,
        showBack = showBack,
        onBack = onBack,
    ) {
        QualitySheetContent(
            currentTier = currentTier,
            onSelectTier = {
                onSelectTier(it)
                onDismiss()
            },
        )
    }
}

internal data class SongVersionRow(
    val source: String,
    val label: String,
    val tech: String,
    val active: Boolean,
    val trackId: Long = 0L,
    val onlineKey: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val error: String = "",
    val origin: String = "",
)

@Composable
internal fun QualitySheetContent(
    currentTier: QualityTier,
    currentTrack: Track? = null,
    onSelectTier: (QualityTier) -> Unit,
    local: Boolean = true,
    onSelectVersion: (suspend (SongVersionRow) -> Unit)? = null,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? TrackFerryApp }
    val isLive = AdminApiHelper.rememberIsLive(app)
    val codecLabel = remember(app) { (app?.preferences?.loadWebCodec() ?: "aac").uppercase() }
    val scope = rememberCoroutineScope()
    var picking by remember(currentTrack?.id) { mutableStateOf<SongVersionRow?>(null) }
    var queryError by remember(currentTrack?.id) { mutableStateOf<String?>(null) }
    var pickError by remember(currentTrack?.id) { mutableStateOf<String?>(null) }
    var probing by remember(currentTrack?.id) { mutableStateOf(currentTrack != null && isLive) }
    var refreshNonce by remember(currentTrack?.id) { mutableIntStateOf(0) }
    val versions = remember(currentTrack?.id) { mutableStateListOf<SongVersionRow>() }

    LaunchedEffect(currentTrack?.id, isLive, refreshNonce) {
        if (currentTrack == null || app == null || app.switchingRepository.isSandboxMode()) return@LaunchedEffect
        queryError = null
        pickError = null
        versions.clear()
        if (!isLive) {
            probing = false
            queryError = "暂时连不上服务器"
            return@LaunchedEffect
        }
        probing = true
        val qTitle = URLEncoder.encode(currentTrack.title, "UTF-8")
        val qArtist = URLEncoder.encode(currentTrack.artist, "UTF-8")
        val freshParam = if (refreshNonce > 0) "&fresh=1" else ""
        AdminApiHelper.requestJson(app, "GET", "/api/versions?title=$qTitle&artist=$qArtist$freshParam").onSuccess { obj ->
            val arr = obj.optJSONArray("versions") ?: obj.optJSONArray("items")
            if (arr == null) queryError = "读取版本失败"
            else {
                for (i in 0 until arr.length()) {
                    val v = arr.optJSONObject(i) ?: continue
                    val src = v.optString("source").ifBlank { v.optString("platform", "library") }
                    val tid = v.optLong("track_id", 0L)
                    val onlineKey = v.optString("online")
                    // 后端 api.version 将规格嵌套在 tech 对象里
                    val techObj = v.optJSONObject("tech")
                    val fmt = techObj?.optString("format").orEmpty().ifBlank { v.optString("format") }.uppercase()
                    val kbps = techObj?.optInt("kbps", 0)?.takeIf { it > 0 } ?: v.optInt("kbps", 0)
                    val sr = techObj?.optInt("sample_rate", 0) ?: 0
                    val bits = techObj?.optInt("bits", 0) ?: 0
                    val techLabel = techObj?.optString("label").orEmpty()
                    val err = v.optString("error")
                    val tech = when {
                        err.isNotBlank() -> err
                        techLabel.isNotBlank() -> techLabel
                        else -> listOfNotNull(
                            fmt.takeIf { it.isNotBlank() },
                            if (bits > 0 && sr > 0) "${bits}bit/${sr / 1000}kHz" else null,
                            kbps.takeIf { it > 0 }?.let { "${it}kbps" },
                        ).joinToString(" · ").ifBlank { "可用版本" }
                    }
                    val origin = v.optString("origin").ifBlank { techObj?.optString("upstream").orEmpty() }.trim()
                    val resolvedOrigin = SourceCatalog.resolveOrigin(origin)
                    val displayLabel = when {
                        src == "library" -> "曲库"
                        resolvedOrigin != null && SourceCatalog.isServer(src) ->
                            "${SourceCatalog.sourceDisplayName(src, resolvedOrigin)}（${SourceCatalog.stopLabel(src)}）"
                        else -> SourceCatalog.sourceDisplayName(src, resolvedOrigin).ifBlank { src }
                    }
                    val isCurrent = (tid > 0L && currentTrack.id == tid.toString()) ||
                        (onlineKey.isNotBlank() && (currentTrack.id == onlineKey || currentTrack.id == "online:$onlineKey")) ||
                        (tid == 0L && onlineKey.isBlank() && src == currentTrack.sourceKey)
                    versions.add(
                        SongVersionRow(
                            source = src,
                            label = displayLabel,
                            tech = tech,
                            active = isCurrent,
                            trackId = tid,
                            onlineKey = onlineKey,
                            title = v.optString("title").ifBlank { currentTrack.title },
                            artist = v.optString("artist").ifBlank { currentTrack.artist },
                            album = v.optString("album").ifBlank { currentTrack.album },
                            durationMs = v.optLong("duration_ms", currentTrack.durationMs),
                            error = err,
                            origin = resolvedOrigin.orEmpty(),
                        ),
                    )
                }
            }
        }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            queryError = it.message ?: "读取版本失败"
        }
        probing = false
    }

    val rateOptions = remember {
        QualityTier.entries.map { tier ->
            tier to if (tier == QualityTier.Original || tier.bitrateKbps <= 0) "原文件" else "${tier.bitrateKbps}k"
        }
    }
    val selectedRateLabel = rateOptions.firstOrNull { it.first == currentTier }?.second ?: "原文件"

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
    ) {
        // 1:1 复刻 web/src/components/Quality.tsx:165-180 .rate-pick
        if (local) Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(DesignTokens.Layout.gutterDp))
                .background(palette.ink.copy(alpha = if (palette.isDark) 0.06f else 0.05f))
                .padding(DesignTokens.Layout.dockBottomMarginDp),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
            ) {
                Text(
                    text = "本机音质",
                    color = palette.ink,
                    fontSize = DesignTokens.TypeSize.caption,
                    fontWeight = FontWeight.SemiBold,
                )
                val hasBothRoutes = app?.hasBothRoutes() == true
                val awayNow = app?.isAwayQualityContext() == true
                val routeHint = when {
                    hasBothRoutes && awayNow -> "出门时用这个音质，回家会换回来"
                    hasBothRoutes -> "在家时用这个音质"
                    else -> "只管这台设备上的本机播放器"
                }
                Text(
                    text = routeHint,
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.micro,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            SegmentedRow(
                options = rateOptions.map { it.second },
                selected = selectedRateLabel,
                onSelect = { label ->
                    rateOptions.firstOrNull { it.second == label }?.first?.let(onSelectTier)
                },
            )
            Text(
                text = if (currentTier == QualityTier.Original) {
                    "照原文件放，无损就是无损。在外网、流量或网速不够时，选个小一点的码率，同一首歌接着放不断。"
                } else {
                    "曲库里比 ${currentTier.bitrateKbps}k 大的歌，转成 ${currentTier.bitrateKbps}k $codecLabel 再放，第一次要等几秒；在线的歌照原样放。"
                },
                color = palette.ink2,
                fontSize = DesignTokens.TypeSize.micro,
                lineHeight = DesignTokens.TypeSize.bodyLineHeight,
            )
        }

        // 1:1 复刻 Quality.tsx:132-159
        Text(
            text = "每个版本都实际取过一次，标的是真实格式和码率。" +
                if (onSelectVersion != null || picking != null) "点一下从当前进度接着放，后面排着的歌不变。" else "等这首开始播放后才能换。",
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.micro,
            lineHeight = DesignTokens.TypeSize.bodyLineHeight,
        )

        pickError?.let { Text(it, color = palette.bad, fontSize = DesignTokens.TypeSize.caption) }
        if (queryError != null) {
            Text(queryError.orEmpty(), color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
            SheetEndAction("重新查一遍") { refreshNonce++ }
        } else if (probing) {
            Text("正在问曲库和各个平台…", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
        } else if (isLive || versions.isNotEmpty()) {
            if (versions.isEmpty()) {
                Text(
                    text = "曲库和平台都没有同名同歌手的版本",
                    color = palette.ink3,
                    fontSize = DesignTokens.TypeSize.micro,
                )
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    versions.forEachIndexed { idx, ver ->
                        val titleLine = listOf(ver.title, ver.artist).filter { it.isNotBlank() }.joinToString(" · ")
                        val durStr = formatTrackDurationText(ver.durationMs)
                        val metaLine = listOf(ver.label, ver.album, durStr, ver.error)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                        val isDisabled = ver.active || ver.error.isNotBlank() || onSelectVersion == null || picking != null
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (ver.active || ver.error.isNotBlank()) 0.56f else 1f)
                                .clickable(enabled = !isDisabled) {
                                    if (picking == null && onSelectVersion != null) {
                                        picking = ver
                                        pickError = null
                                        scope.launch {
                                            try {
                                                playbackResult { onSelectVersion(ver) }
                                                    .onFailure { pickError = it.message ?: "切换版本失败" }
                                            } finally { picking = null }
                                        }
                                    }
                                }
                                .padding(vertical = DesignTokens.Layout.playerCoverRadiusDp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SourceBadgeIcon(
                                source = ver.source,
                                origin = ver.origin.ifBlank { null },
                                size = DesignTokens.Layout.controlSecondaryIconDp,
                            )
                            Spacer(Modifier.width(DesignTokens.Layout.playerCoverRadiusDp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = titleLine.ifBlank { ver.label },
                                    color = palette.ink,
                                    fontSize = DesignTokens.TypeSize.body,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (metaLine.isNotBlank()) {
                                    Text(
                                        text = metaLine,
                                        color = if (ver.error.isNotBlank()) palette.bad else palette.ink2,
                                        fontSize = DesignTokens.TypeSize.micro,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                            Text(
                                text = if (ver.error.isNotBlank()) "放不了" else ver.tech.ifBlank { "—" },
                                color = if (ver.error.isNotBlank()) palette.bad else palette.ink2,
                                fontSize = DesignTokens.TypeSize.dockLabel,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(palette.ink.copy(alpha = if (palette.isDark) 0.10f else 0.08f))
                                    .padding(horizontal = DesignTokens.Layout.trackCoverRadiusDp, vertical = DesignTokens.Layout.dockCapsulePaddingDp),
                            )
                            if (picking === ver) PlaybackSpinner() else if (ver.active) {
                                Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                                Text(
                                    text = "在放",
                                    color = palette.stone,
                                    fontSize = DesignTokens.TypeSize.micro,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                        if (idx < versions.lastIndex) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(DesignTokens.Glass.borderWidth)
                                    .background(palette.ink.copy(alpha = 0.07f)),
                            )
                        }
                    }
                }
            }
            if (isLive) {
                Text(
                    text = "重新查一遍",
                    color = palette.ink,
                    fontSize = DesignTokens.TypeSize.caption,
                    textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                    modifier = Modifier
                        .clickable(enabled = picking == null) { refreshNonce += 1 }
                        .padding(vertical = DesignTokens.Layout.dockCapsulePaddingDp),
                )
            }
        }
    }
}

/**
 * 9. 切换输出抽屉（严格对齐 `SpeakerChip.tsx`）
 */
@Composable
fun OutputBottomSheet(
    visible: Boolean,
    targets: List<OutputTarget>,
    activeTargetId: String,
    volume: Float,
    onDismiss: () -> Unit,
    showBack: Boolean = false,
    onBack: (() -> Unit)? = null,
    onSelectTarget: (String) -> Unit,
    onVolumeChange: (Float) -> Unit,
    currentTrack: Track? = null,
    isPlaying: Boolean = false,
) {
    GlassBottomSheet(
        visible = visible,
        title = "切换输出",
        onDismiss = onDismiss,
        showBack = showBack,
        onBack = onBack,
    ) {
        OutputSheetContent(
            targets = targets,
            activeTargetId = activeTargetId,
            volume = volume,
            onSelectTarget = onSelectTarget,
            onVolumeChange = onVolumeChange,
            currentTrack = currentTrack,
            isPlaying = isPlaying,
        )
    }
}

@Composable
internal fun InlineOutputPicker(
    targets: List<OutputTarget>,
    selectedId: String,
    playback: PlaybackSnapshot,
    liveSnapshot: LiveSnapshot,
    replay: Boolean = false,
    enabled: Boolean = true,
    onSelectTarget: (String) -> Unit,
) {
    val palette = LocalPalette.current
    var expanded by remember { mutableStateOf(false) }
    SheetOptionRow(selected = false, onClick = if (enabled) ({ expanded = !expanded }) else null) {
        Text(if (replay) "换地方" else "播放到", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
        Spacer(Modifier.width(DesignTokens.Layout.spaceLgDp))
        Text(
            if (replay) "" else targets.find { it.id == selectedId }?.name.orEmpty(),
            color = palette.ink, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        TfVectorIcon(TfIcon.ChevronDown, tint = palette.ink3, size = DesignTokens.Layout.controlSecondaryIconDp)
    }
    if (expanded && enabled) OutputSheetContent(
        targets = targets, activeTargetId = selectedId, volume = playback.volume, onVolumeChange = {},
        onSelectTarget = { expanded = false; onSelectTarget(it) }, liveSnapshot = liveSnapshot,
        currentTrack = playback.currentTrack, isPlaying = playback.isPlaying,
        playingTargetId = playback.outputTargetId, inline = true,
    )
}

@Composable
internal fun OutputSheetContent(
    targets: List<OutputTarget>,
    activeTargetId: String,
    @Suppress("UNUSED_PARAMETER") volume: Float,
    onSelectTarget: (String) -> Unit,
    @Suppress("UNUSED_PARAMETER") onVolumeChange: (Float) -> Unit,
    currentTrack: Track? = null,
    isPlaying: Boolean = false,
    @Suppress("UNUSED_PARAMETER") onHandoffTarget: ((String) -> Unit)? = null,
    liveSnapshot: LiveSnapshot = LiveSnapshot(),
    playingTargetId: String = activeTargetId,
    inline: Boolean = false,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? TrackFerryApp }
    val baseUrl = remember(app) { app?.activeBaseUrl().orEmpty() }
    // 1:1 对齐 SpeakerChip.tsx:26-29：只列出本机与在线设备，不列离线设备，不画底部音量条
    val visibleTargets = remember(targets) {
        targets.filter { it.kind == OutputKind.Local || it.isOnline }
    }
    Column(
        modifier = Modifier.fillMaxWidth().then(if (inline) Modifier else Modifier.verticalScroll(rememberScrollState())),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp / 2),
    ) {
        visibleTargets.forEach { target ->
            val selected = target.id == activeTargetId
            val active = target.id == playingTargetId
            val flow = if (target.kind == OutputKind.XiaoAi) liveSnapshot.onDeck(target.id) else null
            val pulse = if (target.kind == OutputKind.XiaoAi) liveSnapshot.pulses[target.id] else null
            val targetPlaying = when (target.kind) {
                OutputKind.Local -> active && isPlaying
                OutputKind.XiaoAi -> (flow?.phase == "playing") || (active && isPlaying)
                OutputKind.Tv, OutputKind.Cast -> active && isPlaying
            }
            val liveSongTitle = flow?.title?.takeIf { it.isNotBlank() }
            val liveCoverUrl = flow?.cover?.takeIf { it.isNotBlank() && baseUrl.isNotBlank() }?.let {
                app?.apiService?.coverUrl(baseUrl, it)
            }
            val statusText = when (target.kind) {
                OutputKind.Local -> when {
                    active && currentTrack != null && isPlaying -> currentTrack.title
                    active && currentTrack != null -> "停着　${currentTrack.title}"
                    else -> ""
                }
                OutputKind.XiaoAi -> when {
                    liveSongTitle != null -> {
                        val phasePrefix = when (flow?.phase) {
                            "paused" -> "停着　"
                            "talking" -> "小爱在说话　"
                            "resuming" -> "正在接着放　"
                            else -> ""
                        }
                        "$phasePrefix$liveSongTitle"
                    }
                    active && currentTrack != null -> if (isPlaying) currentTrack.title else "停着　${currentTrack.title}"
                    pulse != null -> when (pulse.state) {
                        "starting" -> "正在连接"
                        "listening" -> "正在听"
                        "error" -> "读取失败"
                        "paused" -> "已暂停"
                        "unsupported" -> "这个型号暂不支持"
                        else -> "没有在听"
                    }
                    else -> target.subtitle.ifBlank { "没有在听" }
                }
                OutputKind.Tv, OutputKind.Cast -> when {
                    active && currentTrack != null -> if (isPlaying) currentTrack.title else "停着　${currentTrack.title}"
                    else -> target.subtitle.ifBlank { "待播" }
                }
            }

            SheetOptionRow(
                selected = selected,
                showCheckWhenSelected = false,
                onClick = { onSelectTarget(target.id) },
            ) {
                // 左侧 44dp 封面或设备图标（严格对齐 SpeakerChip.tsx + app.css:958 .picks i）
                when {
                    liveSongTitle != null -> {
                        CoverArtwork(
                            artwork = com.trackferry.nativeapp.network.ClientApiService.paletteForSeed("${target.id}-$liveSongTitle"),
                            size = DesignTokens.Layout.chipHeightDp,
                            cornerRadius = DesignTokens.Layout.space2xlDp,
                            coverUrl = liveCoverUrl,
                        )
                    }
                    active && currentTrack != null -> {
                        CoverArtwork(
                            artwork = currentTrack.artwork,
                            size = DesignTokens.Layout.chipHeightDp,
                            cornerRadius = DesignTokens.Layout.space2xlDp,
                            coverUrl = currentTrack.coverUrl,
                        )
                    }
                    else -> {
                        Box(
                            modifier = Modifier
                                .size(DesignTokens.Layout.chipHeightDp)
                                .clip(RoundedCornerShape(DesignTokens.Layout.space2xlDp))
                                .background(palette.ink.copy(alpha = 0.09f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            OutputDeviceGlyph(
                                kind = target.kind,
                                tint = palette.ink,
                                iconSize = DesignTokens.Layout.deviceIconDp,
                            )
                        }
                    }
                }
                Spacer(Modifier.width(DesignTokens.Layout.space2xlDp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = target.name,
                        color = palette.ink,
                        fontSize = DesignTokens.TypeSize.pickTitle,
                        lineHeight = DesignTokens.TypeSize.pickTitleLineHeight,
                        fontWeight = FontWeight(540),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (statusText.isNotBlank()) {
                        Text(
                            text = statusText,
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.caption,
                            lineHeight = DesignTokens.TypeSize.captionLineHeight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (targetPlaying) {
                    Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                    QueueEqBars(tint = palette.stone)
                } else if (selected) {
                    Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                    TfVectorIcon(
                        icon = TfIcon.Check,
                        tint = palette.stone,
                        size = DesignTokens.Layout.gutterDp,
                    )
                }
            }
        }
    }
}

/**
 * 9b. 切换输出 / 推送接力抽屉（1:1 复刻 `web/src/components/SwitchOutput.tsx`）：
 * - 只列出除当前正在播放设备之外的其他在线输出（本机 / 小爱音箱 / 电视 / 投屏）；
 * - 平时每行只显示设备图标与设备名，无多余副标题；
 * - 点击任意设备整行立即发起接力推送，原地显示「正在读取进度… → 正在等它接上… → 已接上 ✓」。
 */
@Composable
internal fun SwitchOutputSheetContent(
    targets: List<OutputTarget>,
    activeTargetId: String,
    onSwitchTo: suspend (targetId: String, onStage: (String) -> Unit) -> Result<String>,
    onCompleted: (targetName: String) -> Unit,
    onFailed: (errorMessage: String) -> Unit,
) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    val choices = remember(targets, activeTargetId) {
        targets.filter { it.id != activeTargetId && (it.kind == OutputKind.Local || it.isOnline) }
    }
    var busyTargetId by remember { mutableStateOf("") }
    var stageText by remember { mutableStateOf("") }
    var doneTargetId by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xsDp),
    ) {
        if (choices.isEmpty()) {
            Text(
                text = "当前没有其他在线的音箱或电视可切换。",
                color = palette.ink3,
                fontSize = DesignTokens.TypeSize.caption,
                modifier = Modifier.padding(vertical = DesignTokens.Layout.dockBottomMarginDp),
            )
        } else {
            choices.forEach { target ->
                val isBusyRow = busyTargetId == target.id
                val isDoneRow = doneTargetId == target.id
                val isClickable = busyTargetId.isEmpty() && doneTargetId.isEmpty()
                val activeSub = when {
                    isDoneRow -> stageText.ifBlank { "已接上" }
                    isBusyRow -> stageText.ifBlank { "正在等它接上…" }
                    else -> ""
                }
                Box(modifier = Modifier.alpha(if (busyTargetId.isEmpty() || isBusyRow || isDoneRow) 1f else 0.48f)) {
                    SheetOptionRow(
                        selected = isBusyRow || isDoneRow,
                        showCheckWhenSelected = false,
                        onClick = if (isClickable) {
                            {
                                busyTargetId = target.id
                                stageText = if (target.kind == OutputKind.Local) "正在切回本机…" else "正在读取进度…"
                                scope.launch {
                                    val res = playbackResult {
                                        onSwitchTo(target.id) { stage -> stageText = stage }.getOrThrow()
                                    }
                                    res.onSuccess { targetName ->
                                        busyTargetId = ""
                                        doneTargetId = target.id
                                        stageText = "已接上"
                                        delay(280L)
                                        onCompleted(targetName)
                                    }.onFailure { err ->
                                        if (err is kotlinx.coroutines.CancellationException) throw err
                                        val msg = err.message?.takeIf { it.isNotBlank() } ?: "切换到 ${target.name} 失败"
                                        busyTargetId = ""
                                        doneTargetId = ""
                                        stageText = ""
                                        onFailed(msg)
                                    }
                                }
                            }
                        } else null,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(DesignTokens.Layout.chipHeightDp)
                                .clip(RoundedCornerShape(DesignTokens.Layout.space2xlDp))
                                .background(palette.ink.copy(alpha = 0.09f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            OutputDeviceGlyph(
                                kind = target.kind,
                                tint = when {
                                    isDoneRow -> palette.ok
                                    isBusyRow -> palette.stone
                                    else -> palette.ink
                                },
                                iconSize = DesignTokens.Layout.deviceIconDp,
                            )
                        }
                        Spacer(Modifier.width(DesignTokens.Layout.space2xlDp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = target.name,
                                color = if (isBusyRow || isDoneRow) palette.stone else palette.ink,
                                fontSize = DesignTokens.TypeSize.pickTitle,
                                lineHeight = DesignTokens.TypeSize.pickTitleLineHeight,
                                fontWeight = FontWeight(540),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (activeSub.isNotBlank()) {
                                Text(
                                    text = activeSub,
                                    color = if (isDoneRow) palette.ok else palette.ink2,
                                    fontSize = DesignTokens.TypeSize.caption,
                                    lineHeight = DesignTokens.TypeSize.captionLineHeight,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (isDoneRow) {
                            Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                            TfVectorIcon(
                                icon = TfIcon.Check,
                                tint = palette.ok,
                                size = DesignTokens.Layout.gutterDp,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 严格对照 `SpeakerChip.tsx:12-16` SVG 路径绘制本机/音箱/电视图标。
 */
@Composable
internal fun OutputDeviceGlyph(
    kind: OutputKind,
    tint: Color,
    iconSize: androidx.compose.ui.unit.Dp = DesignTokens.Layout.gutterDp,
) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val s = size.minDimension / 24f
        val sw = 1.6.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (kind) {
            OutputKind.Local -> {
                // hereIcon (handheld): <rect x="6.5" y="2.5" width="11" height="19" rx="2.8" /><path d="M10.5 18.6h3" />
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(6.5f * s, 2.5f * s),
                    size = Size(11f * s, 19f * s),
                    cornerRadius = CornerRadius(2.8f * s),
                    style = stroke,
                )
                drawLine(
                    color = tint,
                    start = Offset(10.5f * s, 18.6f * s),
                    end = Offset(13.5f * s, 18.6f * s),
                    strokeWidth = sw,
                    cap = StrokeCap.Round,
                )
            }
            OutputKind.XiaoAi -> {
                // speakerIcon: <rect x="6" y="2.5" width="12" height="19" rx="5" /><path d="M9.4 6.5h5.2" /><circle cx="12" cy="14.5" r="2.6" />
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(6f * s, 2.5f * s),
                    size = Size(12f * s, 19f * s),
                    cornerRadius = CornerRadius(5f * s),
                    style = stroke,
                )
                drawLine(
                    color = tint,
                    start = Offset(9.4f * s, 6.5f * s),
                    end = Offset(14.6f * s, 6.5f * s),
                    strokeWidth = sw,
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = tint,
                    radius = 2.6f * s,
                    center = Offset(12f * s, 14.5f * s),
                    style = stroke,
                )
            }
            OutputKind.Tv -> {
                // tvIcon: <rect x="3" y="4" width="18" height="13" rx="2" /><path d="M8 21h8m-4-4v4" />
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(3f * s, 4f * s),
                    size = Size(18f * s, 13f * s),
                    cornerRadius = CornerRadius(2f * s),
                    style = stroke,
                )
                drawLine(
                    color = tint,
                    start = Offset(8f * s, 21f * s),
                    end = Offset(16f * s, 21f * s),
                    strokeWidth = sw,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(12f * s, 17f * s),
                    end = Offset(12f * s, 21f * s),
                    strokeWidth = sw,
                    cap = StrokeCap.Round,
                )
            }
            OutputKind.Cast -> {
                // castIcon: 屏幕框 + 左下角双层信号弧
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(3f * s, 4.5f * s),
                    size = Size(18f * s, 15f * s),
                    cornerRadius = CornerRadius(2.4f * s),
                    style = stroke,
                )
                drawArc(
                    color = tint,
                    startAngle = -90f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(-2f * s, 14.5f * s),
                    size = Size(10f * s, 10f * s),
                    style = stroke,
                )
                drawArc(
                    color = tint,
                    startAngle = -90f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(-5f * s, 11.5f * s),
                    size = Size(16f * s, 16f * s),
                    style = stroke,
                )
            }
        }
    }
}

/**
 * 10. 加入歌单抽屉
 */
@Composable
fun AddToPlaylistBottomSheet(
    visible: Boolean,
    playlists: List<Playlist>,
    trackTitle: String,
    onDismiss: () -> Unit,
    showBack: Boolean = false,
    onBack: (() -> Unit)? = null,
    onPickPlaylist: (String) -> Unit,
    onOpenCreatePlaylist: (() -> Unit)? = null,
) {
    GlassBottomSheet(
        visible = visible,
        title = "把《$trackTitle》加入",
        onDismiss = onDismiss,
        showBack = showBack,
        onBack = onBack,
    ) {
        AddToPlaylistSheetContent(
            playlists = playlists,
            onPickPlaylist = {
                onPickPlaylist(it)
                onDismiss()
            },
            onOpenCreatePlaylist = onOpenCreatePlaylist,
        )
    }
}

private data class RemoteAddPlaylistItem(
    val guid: String,
    val name: String,
    val trackCount: Int,
    val local: Boolean,
    val from: String,
    val readOnly: Boolean,
)

internal class PlaylistWriteState {
    val busy = mutableStateOf(false)
    val error = mutableStateOf<String?>(null)
    var report by mutableStateOf<Pair<String, com.trackferry.nativeapp.network.WriteResults>?>(null)
    val title get() = report?.let { "加入「${it.first}」的结果" }
}

@Composable
internal fun AddToPlaylistSheetContent(
    playlists: List<Playlist>,
    batchTracks: List<Track>? = null,
    track: Track? = null,
    onPickPlaylist: (String) -> Unit,
    onOpenCreatePlaylist: (() -> Unit)? = null,
    onCompleted: ((String) -> Unit)? = null,
    write: PlaylistWriteState = remember { PlaylistWriteState() },
    isOpen: () -> Boolean = { true },
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? TrackFerryApp }
    val isLive = AdminApiHelper.rememberIsLive(app)
    val session = LocalListSession.current

    val isOnlineTrack = remember(track?.id) {
        track != null && (track.id.contains(':') || track.id.toLongOrNull() == null)
    }
    var loading by remember(track?.id, isLive) { mutableStateOf(isLive) }
    var busy by write.busy
    var errorMsg by write.error
    var canRemoteAcquire by remember(track?.id) { mutableStateOf(false) }
    var selectedSource by remember(track?.id) { mutableStateOf("all") }
    var makingNew by remember(track?.id) { mutableStateOf(false) }
    var remoteSources by remember(track?.id) { mutableStateOf<List<PlaylistSource>>(emptyList()) }
    var remotePlaylists by remember(track?.id) { mutableStateOf<List<RemoteAddPlaylistItem>>(emptyList()) }
    var unavailableNames by remember(track?.id) { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(track?.id, isLive) {
        if (!isLive || app == null || session == null || write.report != null) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        var remoteOk = false
        if (isOnlineTrack && !app.currentMe.value.isLocalPlayer) {
            playbackResult { session.request("GET", "/api/acquire") }.onSuccess { acq ->
                val ready = acq.optJSONObject("status")?.optBoolean("ready", false) ?: false
                val autoPl = acq.optJSONObject("settings")?.optBoolean("auto_playlist", false) ?: false
                remoteOk = ready && autoPl
            }
        }
        canRemoteAcquire = remoteOk
        val plRes = playbackResult { session.request("GET", "/api/library/playlists?source=all") }.let {
            if (it.isFailure && isOnlineTrack) playbackResult { session.request("GET", "/api/library/playlists?source=local") } else it
        }
        plRes.onSuccess { root ->
            val parsedSrc = com.trackferry.nativeapp.network.ClientApiService.playlistSources(root)
            val plArr = root.optJSONArray("playlists")
            val parsedPl = buildList {
                if (plArr != null) {
                    for (i in 0 until plArr.length()) {
                        val o = plArr.optJSONObject(i) ?: continue
                        val guid = o.optString("guid").ifBlank { o.optString("id") }.ifBlank { continue }
                        val isLocal = o.optBoolean("local", guid.startsWith("local~") || !guid.contains('~'))
                        add(
                            RemoteAddPlaylistItem(
                                guid = guid,
                                name = o.optString("name", "未命名歌单"),
                                trackCount = o.optInt("trackCount", o.optInt("count", 0)),
                                local = isLocal,
                                from = o.optString("from").ifBlank { if (isLocal) "TrackFerry 本地" else "" },
                                readOnly = o.optBoolean("read_only", false),
                            ),
                        )
                    }
                }
            }
            val unavailArr = root.optJSONArray("unavailable")
            unavailableNames = buildList {
                if (unavailArr != null) {
                    for (i in 0 until unavailArr.length()) {
                        val n = unavailArr.optJSONObject(i)?.optString("name").orEmpty()
                        if (n.isNotBlank()) add(n)
                    }
                }
            }
            if (isOnlineTrack && !remoteOk) {
                remotePlaylists = parsedPl.filter { it.local }
                remoteSources = parsedSrc.filter { it.id == "local" }
            } else {
                remotePlaylists = parsedPl
                remoteSources = parsedSrc
            }
        }.onFailure { err ->
            errorMsg = err.message ?: "读取歌单列表失败"
        }
        loading = false
    }

    // 刚建好的歌单要接着加歌，抽屉不在了也不能停在半路
    fun submitWrite(name: String, ids: List<String>, created: Boolean = false) {
        if (busy || app == null || track == null || session == null || !created && !isOpen()) return
        busy = true
        errorMsg = null
        val previous = write.report?.second
        val names = remotePlaylists.associate { it.guid to it.from.ifBlank { it.name } }
        app.writeScope.launch {
            val written = try {
                playbackResult {
                    val result = app.networkRepository.addTracksToPlaylists(ids, batchTracks ?: listOf(track), session,
                        single = batchTracks == null, names = names)
                    previous?.withRetry(result) ?: result
                }
            } finally { busy = false }
            // 收起后才用底部提示；换了账号就不提了
            if (!isOpen() && !session.current()) return@launch
            written.onSuccess { results ->
                val summary = if (results.incomplete) "" else results.addSummary(name, track.title, batchTracks?.size)
                when {
                    results.incomplete && isOpen() -> {
                        makingNew = false
                        write.report = name to results
                    }
                    results.incomplete -> app.playbackStore.setErrorMessage("加入「$name」没有全部完成。${results.problems}")
                    !isOpen() -> app.playbackStore.showSuccess(summary)
                    else -> onCompleted?.invoke(summary) ?: onPickPlaylist(ids.first())
                }
            }.onFailure {
                val message = it.message ?: "加入歌单失败"
                if (isOpen()) {
                    makingNew = false
                    errorMsg = message
                } else app.playbackStore.setErrorMessage("加入「$name」没成功：$message")
            }
        }
    }

    write.report?.let { (name, results) ->
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            WriteResultsPanel(results, busy, errorMsg) { submitWrite(name, it) }
        }
        return
    }
    val sandbox = app?.serverConfig?.collectAsState()?.value?.isSandboxMode == true
    if (app != null && track != null && !sandbox && (!isLive || session == null)) {
        Text("未连接到 TrackFerry 服务端", color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
        return
    }

    // 离线/沙盒模式回退原有本地歌单列表
    if (!isLive || app == null || track == null) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = DesignTokens.Layout.controlPlayMaxWidthDp),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp / 2),
        ) {
            if (onOpenCreatePlaylist != null) {
                item(key = "create-new-playlist") {
                    SheetOptionRow(selected = false, showCheckWhenSelected = false, onClick = onOpenCreatePlaylist) {
                        Box(
                            modifier = Modifier
                                .size(DesignTokens.Layout.chipHeightDp)
                                .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                                .background(palette.ink.copy(alpha = 0.09f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            TfVectorIcon(icon = TfIcon.Plus, tint = palette.ink, size = DesignTokens.Layout.gutterDp)
                        }
                        Spacer(Modifier.width(DesignTokens.Layout.dockBottomMarginDp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("新建本地歌单", color = palette.ink, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium)
                            Text("建好就把这首放进去", color = palette.ink2, fontSize = DesignTokens.TypeSize.micro)
                        }
                    }
                }
            }
            val writablePlaylists = playlists.filterNot { it.readOnly }
            keyedItems(writablePlaylists, key = { it.id }) { pl ->
                SheetOptionRow(selected = false, onClick = { onPickPlaylist(pl.id) }) {
                    Box(
                        modifier = Modifier
                            .size(DesignTokens.Layout.chipHeightDp)
                            .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                            .background(palette.ink.copy(alpha = 0.09f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        TfVectorIcon(icon = TfIcon.AddToPlaylist, tint = palette.ink, size = DesignTokens.Layout.gutterDp)
                    }
                    Spacer(Modifier.width(DesignTokens.Layout.dockBottomMarginDp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(pl.name, color = palette.ink, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${maxOf(pl.trackCount, pl.trackIds.size)} 首", color = palette.ink2, fontSize = DesignTokens.TypeSize.micro)
                    }
                }
            }
        }
        return
    }

    val locations = remoteSources.ifEmpty { listOf(PlaylistSource.Local) }
    val filtered = remember(remotePlaylists, selectedSource) {
        remotePlaylists.filter { item ->
            !item.readOnly && (selectedSource == "all" || selectedSource == (if (item.local) "local" else item.guid.substringBefore('~')))
        }
    }
    val groupedByName = remember(filtered) {
        val map = linkedMapOf<String, MutableList<RemoteAddPlaylistItem>>()
        filtered.distinctBy { it.guid }.forEach { item ->
            val k = item.name.trim().replace(Regex("\\s+"), " ").lowercase()
            map.getOrPut(k) { mutableListOf() }.add(item)
        }
        map.values.toList()
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
    ) {
        if (!makingNew && !errorMsg.isNullOrBlank()) {
            Text(text = errorMsg.orEmpty(), color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
        }
        if (isOnlineTrack) {
            Text(
                text = if (canRemoteAcquire) "选曲库服务器的歌单时，先经${rememberServersSaid(app)}转存再加入。" else "在线歌曲可加入 TrackFerry 本地歌单。",
                color = palette.ink2,
                fontSize = DesignTokens.TypeSize.micro,
            )
        }
        if (unavailableNames.isNotEmpty()) {
            Text(
                text = "${unavailableNames.joinToString("、")}的歌单暂时读不到。",
                color = palette.ink3,
                fontSize = DesignTokens.TypeSize.micro,
            )
        }
        // 多来源歌单筛选胶囊（对齐 AddTo.tsx:149 ListSourcePicker）
        if ((!isOnlineTrack || canRemoteAcquire) && locations.size > 1 && !makingNew) {
            PlaylistSourceChips(listOf(PlaylistSource("all", "全部歌单", false)) + locations, selectedSource, busy) { selectedSource = it }
        }

        if (loading) {
            Text(
                text = "正在读取歌单…",
                color = palette.ink3,
                fontSize = DesignTokens.TypeSize.caption,
                modifier = Modifier.padding(vertical = DesignTokens.Layout.gutterDp),
            )
        } else if (remoteSources.isEmpty() && errorMsg != null) {
            // 读取失败时没有可确认的来源，不向猜测的目标写入。
            return@Column
        } else if (makingNew) {
            NewPlaylistForm(locations, initial = selectedSource, adding = true, write = write,
                isOpen = isOpen, onCancel = { makingNew = false; errorMsg = null },
                onCreated = { created -> submitWrite(created.name, listOf(created.guid.ifBlank { created.id }), created = true) })
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = DesignTokens.Layout.controlPlayMaxWidthDp),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp / 2),
            ) {
                item(key = "create-new-playlist") {
                    SheetOptionRow(
                        selected = false,
                        showCheckWhenSelected = false,
                        onClick = {
                            if (!busy) {
                                makingNew = true
                            }
                        },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(DesignTokens.Layout.chipHeightDp)
                                .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                                .background(palette.ink.copy(alpha = 0.09f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            TfVectorIcon(icon = TfIcon.Plus, tint = palette.ink, size = DesignTokens.Layout.gutterDp)
                        }
                        Spacer(Modifier.width(DesignTokens.Layout.dockBottomMarginDp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if ((isOnlineTrack && !canRemoteAcquire) || locations.size < 2) "新建本地歌单" else "新建歌单",
                                color = palette.ink,
                                fontSize = DesignTokens.TypeSize.body,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = if (batchTracks == null) "建好就把这首放进去" else "建好就把这 ${batchTracks.size} 首放进去",
                                color = palette.ink2,
                                fontSize = DesignTokens.TypeSize.micro,
                            )
                        }
                    }
                }
                groupedByName.forEach { items ->
                    items.forEach { item ->
                        item(key = "pl-${item.guid}") {
                            SheetOptionRow(
                                selected = false,
                                showCheckWhenSelected = false,
                                onClick = { submitWrite(item.name, listOf(item.guid)) },
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(DesignTokens.Layout.chipHeightDp)
                                        .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                                        .background(palette.ink.copy(alpha = 0.09f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TfVectorIcon(icon = TfIcon.AddToPlaylist, tint = palette.ink, size = DesignTokens.Layout.gutterDp)
                                }
                                Spacer(Modifier.width(DesignTokens.Layout.dockBottomMarginDp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        color = palette.ink,
                                        fontSize = DesignTokens.TypeSize.body,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val prefix = if (locations.size > 1) "${item.from.ifBlank { "TrackFerry 本地" }} · " else ""
                                    Text(
                                        text = "$prefix${item.trackCount} 首",
                                        color = palette.ink2,
                                        fontSize = DesignTokens.TypeSize.micro,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    if (items.size > 1) {
                        val first = items.first()
                        item(key = "pl-all-${first.guid}") {
                            SheetOptionRow(
                                selected = false,
                                showCheckWhenSelected = false,
                                onClick = { submitWrite(first.name, items.map { it.guid }) },
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(DesignTokens.Layout.chipHeightDp)
                                        .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                                        .background(palette.ink.copy(alpha = 0.09f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TfVectorIcon(icon = TfIcon.AddToPlaylist, tint = palette.ink, size = DesignTokens.Layout.gutterDp)
                                }
                                Spacer(Modifier.width(DesignTokens.Layout.dockBottomMarginDp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${first.name}（全部 ${items.size} 张）",
                                        color = palette.ink,
                                        fontSize = DesignTokens.TypeSize.body,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${items.joinToString("、") { it.from.ifBlank { "TrackFerry 本地" } }}都加一份",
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
        }
    }
}

/** 本机的播放列表是在这里点的：说出自哪、按什么顺序放，和网页同样的话。 */
private fun hereAbout(where: String, list: String, mode: String): ListAbout {
    val how = when (mode) {
        "order" -> "顺序播放：放完最后一首就停"
        "shuffle" -> "随机播放"
        "loop" -> "顺序循环：放完从头再来"
        "one" -> "单曲循环"
        else -> ""
    }
    return ListAbout("在${where}点的", listOfNotNull(
        list.takeIf { it.isNotBlank() }?.let { "出自$it" },
        how.takeIf { it.isNotBlank() }?.let { "现在是$it，点播放方式按钮能换" },
        "只在这台设备上放，不影响音箱和别的设备",
    ))
}
