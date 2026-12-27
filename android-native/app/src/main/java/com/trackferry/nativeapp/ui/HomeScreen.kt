package com.trackferry.nativeapp.ui

import androidx.compose.ui.semantics.role
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipRect
import com.trackferry.nativeapp.player.nextPlayMode
import com.trackferry.nativeapp.core.EqPresets
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import android.os.Build
import com.trackferry.nativeapp.network.AdminApiHelper
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.trackferry.nativeapp.R
import com.trackferry.nativeapp.core.LyricsParser
import com.trackferry.nativeapp.core.SourceCatalog
import com.trackferry.nativeapp.network.SongTech
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.SvgPathIcon
import com.trackferry.nativeapp.design.LiquidGlassSurface
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfSlider
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.design.rememberIosFlingBehavior
import com.trackferry.nativeapp.design.spec
import com.trackferry.nativeapp.design.toIcon
import com.trackferry.nativeapp.model.CommentItem
import com.trackferry.nativeapp.model.LyricLine
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.PerformanceTier
import com.trackferry.nativeapp.model.PlaybackSnapshot
import com.trackferry.nativeapp.model.TalkLoadStatus
import com.trackferry.nativeapp.model.TalkUiState
import com.trackferry.nativeapp.model.SandboxSimulationState
import com.trackferry.nativeapp.stage.CoverArtwork
import com.trackferry.nativeapp.stage.FishProgressBar
import com.trackferry.nativeapp.stage.ReflectedPlayerCover
import com.trackferry.nativeapp.stage.SpectrumOverlay
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class LyricFontSize(val label: String, val activeSp: Float, val idleSp: Float, val lineHeightSp: Float) {
    Small("小", 20f, 18f, 27f),
    Medium("中", 24f, 21f, 32f),
    Large("大", 28f, 24f, 37f),
}

/**
 * 顶部品牌栏：播放页和手机竖屏 MV 共用，图案与字标位置、大小、边距完全重合。
 */
@Composable
internal fun BrandTopBar(
    modifier: Modifier = Modifier,
    withSpec: Boolean = false,
    end: @Composable () -> Unit = {},
) {
    val palette = LocalPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                top = DesignTokens.Layout.trackCoverRadiusDp,
                start = DesignTokens.Layout.trackCoverRadiusDp * 2,
                end = DesignTokens.Layout.gutterDp,
            )
            .height(DesignTokens.Layout.topbarBrandIconDp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = com.trackferry.nativeapp.core.rememberBrandMarkPainter(),
            contentDescription = "TrackFerry",
            modifier = Modifier
                .size(DesignTokens.Layout.topbarBrandIconDp)
                .then(if (withSpec) Modifier.spec(id = "topbar.fish") else Modifier),
        )
        Spacer(Modifier.width(DesignTokens.Layout.dockCapsulePaddingDp + DesignTokens.Layout.dockCapsulePaddingDp / 2))
        Image(
            painter = painterResource(R.drawable.brand_wordmark),
            contentDescription = "TrackFerry",
            contentScale = ContentScale.Fit,
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(palette.inkBright),
            modifier = Modifier
                .width(DesignTokens.Layout.controlMainIconDp * 2 + DesignTokens.Layout.gutterDp + DesignTokens.Layout.dockCapsulePaddingDp / 2)
                .height(DesignTokens.Layout.dockLensRadiusDp)
                .then(if (withSpec) Modifier.spec(id = "topbar.wordmark") else Modifier),
        )
        Box(
            contentAlignment = Alignment.CenterEnd,
            modifier = Modifier.weight(1f).padding(start = DesignTokens.Layout.spaceLgDp),
        ) { end() }
    }
}

@Composable
fun HomeScreen(
    playback: PlaybackSnapshot,
    lyrics: List<LyricLine>,
    lyricSource: String = "",
    lyricChosen: Boolean = false,
    lyricFailed: Boolean = false,
    offsetFailed: Boolean = false,
    seekReason: String? = null,
    comments: List<CommentItem>,
    talk: TalkUiState = TalkUiState(if (comments.isEmpty()) TalkLoadStatus.Empty else TalkLoadStatus.Ready, comments),
    onRetryComments: () -> Unit = {},
    spectrum: FloatArray,
    activeOutput: OutputTarget,
    simulation: SandboxSimulationState,
    performanceTier: PerformanceTier,
    onToggleFavorite: () -> Unit,
    onOpenAddToPlaylist: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onAdjustLyricOffset: (Long) -> Unit,
    onResetLyricOffset: () -> Unit,
    onOpenQueueSheet: () -> Unit,
    onOpenEqSheet: () -> Unit,
    onOpenOutputSheet: () -> Unit,
    onOpenSwitchOutputSheet: () -> Unit = onOpenOutputSheet,
    onOpenCommentsSheet: (at: String?) -> Unit,
    onToggleCommentBubbles: () -> Unit,
    onOpenHistorySheet: () -> Unit,
    onOpenFlowPage: () -> Unit = {},
    onWakeSpeaker: () -> Unit = {},
    onVolumeChange: (Float) -> Unit = {},
    onCyclePlayMode: () -> Unit,
    onPrev: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onBeginScrub: (Long) -> Unit,
    onUpdateScrub: (Long) -> Unit,
    onCommitScrub: (Long) -> Unit,
    onSeekToLyric: (Long) -> Unit,
    onOpenSearch: () -> Unit = {},
    onOpenSay: () -> Unit = {},
    onOpenSearchQuery: (String) -> Unit = { onOpenSearch() },
    onOpenLibrary: () -> Unit = {},
    onOpenLibraryRoute: (LibraryRoute) -> Unit = { onOpenLibrary() },
    onToggleTranslation: () -> Unit = {},
    dockClearance: androidx.compose.ui.unit.Dp = DesignTokens.Layout.dockHeightDp + DesignTokens.Layout.dockBottomMarginDp,
    modifier: Modifier = Modifier,
    /** 顶栏右侧的空位，和品牌字同一行，不盖住任何内容。 */
    topBarEnd: @Composable () -> Unit = {},
    /** 封面（没歌时是小鱼）底边在屏幕里的位置，像素；没有封面的布局给空。水线贴着它。 */
    onRaftBottom: (Float?) -> Unit = {},
    /** 顶栏下面的提示条，没有提示时什么都不画。 */
    notices: @Composable () -> Unit = {},
) {
    val palette = LocalPalette.current
    val tabActive = LocalTabActive.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val app = remember(context) { context.applicationContext as? com.trackferry.nativeapp.TrackFerryApp }
    val currentMe = app?.currentMe?.collectAsState()?.value ?: com.trackferry.nativeapp.model.ClientMeInfo()
    val canOpenFlow = canAccessMoreSubPage(MoreSubPage.Flow, currentMe.canSettings, currentMe.canManageAnyAlarm)
    val clockFlow = LocalPlaybackClock.current
    val clockAnchor = clockFlow?.collectAsState()?.value
    val overridePosMs: Long? = when {
        playback.isScrubbing -> playback.scrubPreviewMs
        playback.pendingSeekTargetMs != null -> playback.pendingSeekTargetMs
        else -> null
    }

    val track = playback.currentTrack
    val listen = LocalListening.current
    val library = if (listen) app?.repository?.library?.collectAsState()?.value else null
    val timer = if (listen) app?.playbackController?.listening?.until?.collectAsState()?.value ?: 0L else 0L
    val playlist = if (listen) app?.playbackController?.playlist else null
    val listenContext = if (listen) resolveListenContext(track, playlist, library?.playlists.orEmpty()) else null
    var randomContextBusy by remember { mutableStateOf(false) }
    val sourceCatalog by SourceCatalog.state.collectAsState()
    val uiScope = rememberCoroutineScope()
    var songTech by remember(track?.id, playback.qualityTier, activeOutput.id) { mutableStateOf<SongTech?>(null) }
    var acquireBusy by remember(track?.id) { mutableStateOf(false) }
    var acquireDone by remember(track?.id) { mutableStateOf(false) }
    val isLive = AdminApiHelper.rememberIsLive(app)
    var acquireReady by remember(app, listen, isLive) { mutableStateOf(!listen && !isLive) }
    LaunchedEffect(app, listen, isLive) {
        acquireReady = when {
            listen || app == null -> false
            !isLive -> true
            else -> AdminApiHelper.requestJson(app, "GET", "/api/acquire")
                .getOrNull()?.optJSONObject("status")?.optBoolean("ready", false) == true
        }
    }
    var inlineVolumeOpen by remember(activeOutput.id) { mutableStateOf(false) }
    var inlineVolumeLastTouch by remember(activeOutput.id) { mutableIntStateOf(0) }

    // 原地音箱音量条 5 秒无操作自动收起（1:1 对齐 Deck.tsx:32-36）
    LaunchedEffect(inlineVolumeOpen, inlineVolumeLastTouch) {
        if (!inlineVolumeOpen) return@LaunchedEffect
        delay(5_000L)
        inlineVolumeOpen = false
    }

    // 1:1 对齐 web/src/components/Quality.tsx:72-87：切歌或改本机音质时向 /api/tech 读取真实音质、存放来源与上游分类
    LaunchedEffect(track?.id, playback.qualityTier, activeOutput.id) {
        songTech = null
        val cur = track ?: return@LaunchedEffect
        val liveApp = app ?: return@LaunchedEffect
        if (liveApp.switchingRepository.isSandboxMode()) return@LaunchedEffect
        val isOnline = cur.id.contains(':') || (cur.id.toLongOrNull() == null)
        val reqKbps = playback.qualityTier.bitrateKbps.takeIf { activeOutput.kind == OutputKind.Local && !isOnline && it > 0 }
        var tries = 0
        while (tries < 6) {
            val fetched = liveApp.networkRepository.fetchSongTech(cur, kbps = reqKbps, codec = "aac").getOrNull()
            if (fetched != null) {
                songTech = fetched
                val making = reqKbps != null && fetched.from.isBlank() &&
                    (fetched.tier == "hires" || fetched.tier == "lossless" || fetched.kbps > (reqKbps * 1.1).toInt())
                if ((fetched.known || !isOnline) && !making) break
            } else {
                break
            }
            tries += 1
            delay(3_000L)
        }
    }
    var largeCoverMode by remember { mutableStateOf(false) }
    var showLyricTools by remember { mutableStateOf(false) }
    var lyricFontSize by remember(if (listen) tabActive else true) {
        mutableStateOf(
            runCatching { LyricFontSize.valueOf(app?.preferences?.loadLyricFontSize() ?: "Medium") }
                .getOrDefault(LyricFontSize.Medium)
        )
    }
    val showTranslation = playback.showTranslation

    // 低频追踪当前歌词行号与间奏态（仅行号或间奏变化时才更新状态，彻底消除首页 60–120fps 全树重组）
    var activeLyricIndex by remember(track?.id, lyrics) {
        val initPos = overridePosMs ?: clockAnchor?.positionAt(System.currentTimeMillis()) ?: playback.displayPositionMs
        mutableIntStateOf(LyricsParser.findActiveLineIndex(lyrics, initPos, playback.lyricOffsetMs))
    }
    var inInterlude by remember(track?.id, lyrics) {
        val initPos = overridePosMs ?: clockAnchor?.positionAt(System.currentTimeMillis()) ?: playback.displayPositionMs
        val isPlain = lyrics.isNotEmpty() && lyrics.all { it.startMs < 0L }
        mutableStateOf(!isPlain && LyricsParser.isInterlude(lyrics, activeLyricIndex, initPos, playback.lyricOffsetMs))
    }
    LaunchedEffect(track?.id, lyrics, clockAnchor, overridePosMs, playback.lyricOffsetMs, tabActive) {
        val isPlain = lyrics.isNotEmpty() && lyrics.all { it.startMs < 0L }
        fun syncLyricIndex() {
            val pos = overridePosMs ?: clockAnchor?.positionAt(System.currentTimeMillis()) ?: playback.displayPositionMs
            val idx = LyricsParser.findActiveLineIndex(lyrics, pos, playback.lyricOffsetMs)
            if (idx != activeLyricIndex) activeLyricIndex = idx
            val inter = !isPlain && LyricsParser.isInterlude(lyrics, idx, pos, playback.lyricOffsetMs)
            if (inter != inInterlude) inInterlude = inter
        }
        syncLyricIndex()
        if (overridePosMs != null || clockAnchor == null || !tabActive || !clockAnchor.isPlaying || isPlain || lyrics.isEmpty()) {
            return@LaunchedEffect
        }
        while (true) {
            delay(200L)
            syncLyricIndex()
        }
    }

    // 播放器按钮的读屏名称和网页同一套说法
    val eq = app?.audioDsp?.eqState?.collectAsState()?.value
    val eqPreset = eq?.takeIf { it.enabled && !it.bypassed }?.presetId ?: "flat"
    val eqName = if (eqPreset == "custom") "自定义" else EqPresets.presets.firstOrNull { it.id == eqPreset }?.name ?: "原声"
    val volumePercent = (playback.volume.coerceIn(0f, 1f) * 100f).roundToInt()

    val cfg = LocalConfiguration.current
    // 双栏右侧要叠下标题、歌词、进度和播控，矮窗口放不下：改用左歌词右播控的矮布局
    val isShortWide = cfg.screenWidthDp >= 600 && cfg.screenHeightDp < 600
    val isTabletWide = !isShortWide && cfg.screenWidthDp >= 700 && (cfg.screenWidthDp > cfg.screenHeightDp || cfg.screenWidthDp >= 840)

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(bottom = maxOf(dockClearance, navBarBottom() + DesignTokens.Layout.dockHeightDp + DesignTokens.Layout.dockBottomMarginDp)
                + DesignTokens.Layout.spaceXlDp),
    ) {
        // 手机横屏高度很紧，品牌栏让位给歌词和播控
        if (!isShortWide || cfg.screenHeightDp >= 480) {
            // 1. 顶栏 .topbar（严格对齐 spec.json：topbar.fish x=16 y=8 40×40，topbar.wordmark x=62 y=14.5 100×27）
            BrandTopBar(withSpec = true, end = topBarEnd)
        }

        notices()

        // 内外网切网提示条（仅模拟或真实切网时轻巧浮现）
        AnimatedVisibility(visible = !simulation.routeNotice.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DesignTokens.Layout.gutterDp)
                    .padding(bottom = DesignTokens.Layout.trackCoverRadiusDp)
                    .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                    .background(palette.panel.copy(alpha = 0.72f))
                    .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp, vertical = DesignTokens.Layout.sheetHandleHeightDp),
            ) {
                Text(
                    text = simulation.routeNotice.orEmpty(),
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.micro,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 可复用的主播控行与底部操作行（竖屏铺在页面底部，平板宽屏收进右栏与标题/歌词对齐）
        @Composable
        fun TransportAndFoot(horizontalPad: Dp, compactSpacing: Boolean) {
            // 5. 主播控行（竖屏严格对齐 spec.json；平板宽屏右栏内收紧，不拉成跨屏空洞）
            val outputTitle = activeOutput.name
            // 本机没有歌时三个键都暗着按不动，只有一首时上下首按不动（网页 Deck 的 off / alone）
            val here = activeOutput.kind == OutputKind.Local
            val idle = here && playback.queue.isEmpty()
            val alone = here && playback.queue.size < 2
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (compactSpacing) horizontalPad else horizontalPad - DesignTokens.Layout.nowBarCoverRadiusDp)
                    .height(DesignTokens.Layout.dockHeightDp - DesignTokens.Layout.dockCapsulePaddingDp / 2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(DesignTokens.Layout.trackCoverSizeDp)
                        .deckButton("${outputTitle}播放方式：${playback.playMode.label}，点一下换成${nextPlayMode(playback.playMode).label}", onClick = onCyclePlayMode),
                    contentAlignment = Alignment.Center,
                ) {
                    TfVectorIcon(
                        icon = playback.playMode.toIcon(),
                        tint = palette.ink2,
                        size = DesignTokens.Layout.controlIconDp,
                    )
                }

                Spacer(Modifier.weight(1f))

                Box(
                    modifier = Modifier
                        .size(DesignTokens.Layout.trackCoverSizeDp)
                        .spec(id = "home.prev", radius = DesignTokens.Layout.controlSecondaryIconDp)
                        .deckButton("${outputTitle}上一首", enabled = !alone, onClick = onPrev),
                    contentAlignment = Alignment.Center,
                ) {
                    TfVectorIcon(
                        icon = TfIcon.Prev,
                        tint = palette.ink,
                        size = DesignTokens.Layout.controlIconDp,
                    )
                }

                if (compactSpacing) {
                    Spacer(Modifier.width(DesignTokens.Layout.gutterDp))
                } else {
                    Spacer(Modifier.weight(1f))
                }

                Box(
                    modifier = Modifier
                        .size(DesignTokens.Layout.dockHeightDp - DesignTokens.Layout.dockCapsulePaddingDp / 2)
                        .spec(id = "home.play", radius = DesignTokens.Layout.dockCapsuleRadiusDp - DesignTokens.Layout.dockCapsulePaddingDp / 4),
                    contentAlignment = Alignment.Center,
                ) {
                    PlayPauseOrbButton(
                        isPlaying = playback.isPlaying,
                        isBuffering = playback.isBuffering,
                        label = outputTitle + if (playback.isPlaying) "暂停" else "播放",
                        enabled = !idle,
                        onClick = onTogglePlayPause,
                    )
                }

                if (compactSpacing) {
                    Spacer(Modifier.width(DesignTokens.Layout.gutterDp))
                } else {
                    Spacer(Modifier.weight(1f))
                }

                Box(
                    modifier = Modifier
                        .size(DesignTokens.Layout.trackCoverSizeDp)
                        .deckButton("${outputTitle}下一首", enabled = !alone, onClick = onNext),
                    contentAlignment = Alignment.Center,
                ) {
                    TfVectorIcon(
                        icon = TfIcon.Next,
                        tint = palette.ink,
                        size = DesignTokens.Layout.controlIconDp,
                    )
                }

                Spacer(Modifier.weight(1f))

                // 播放列表 + 右上角数字角标
                val displayQueueCount = if (activeOutput.kind == OutputKind.XiaoAi && playback.remoteQueueCount > 0) {
                    playback.remoteQueueCount
                } else {
                    playback.queue.size
                }
                Box(
                    modifier = Modifier
                        .size(DesignTokens.Layout.trackCoverSizeDp)
                        .deckButton(
                            outputTitle + if (displayQueueCount > 0) "播放列表，$displayQueueCount 首" else "播放列表",
                            onClick = onOpenQueueSheet,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    TfVectorIcon(
                        icon = TfIcon.Queue,
                        tint = palette.ink2,
                        size = DesignTokens.Layout.controlIconDp,
                    )
                    if (displayQueueCount > 1) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = DesignTokens.Layout.sheetHandleHeightDp, end = DesignTokens.Layout.dockCapsulePaddingDp)
                                .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                                .background(if (palette.isDark) palette.elevated2 else palette.ink)
                                .padding(horizontal = DesignTokens.Layout.sheetHandleHeightDp, vertical = DesignTokens.Layout.dockCapsulePaddingDp / 4),
                        ) {
                            Text(
                                text = if (displayQueueCount > 999) "999+" else displayQueueCount.toString(),
                                color = if (palette.isDark) palette.ink else palette.inkInv,
                                fontSize = DesignTokens.TypeSize.dockLabel,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            // 6. 底部操作行 .deck-foot（1:1 对齐 Deck.tsx:82-91 + Home.tsx:419-427 + spec.json）
            // 网页按钮自己的字号是 15，里面的设备名是 14
            val chipFontStyle = TextStyle(fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium)
            val chipNameStyle = TextStyle(fontSize = DesignTokens.TypeSize.folderNote, fontWeight = FontWeight.Medium)
            val isSpeakerOutput = activeOutput.kind == OutputKind.XiaoAi
            val isLocalOutput = activeOutput.kind == OutputKind.Local
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPad)
                    .height(DesignTokens.Layout.chipHeightDp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (inlineVolumeOpen && !isLocalOutput) {
                    // 原地展开的内联音量滑块（1:1 对齐 Deck.tsx:23-53, 83）
                    DeckFootIconButton(
                        icon = if (playback.volume <= 0.005f) TfIcon.Mute else TfIcon.Volume,
                        label = "收起音量",
                        active = true,
                        onClick = { inlineVolumeOpen = false },
                    )
                    Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                    TfSlider(
                        value = playback.volume.coerceIn(0f, 1f),
                        onValueChange = { v ->
                            inlineVolumeLastTouch += 1
                            onVolumeChange(v)
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                    Text(
                        text = "${(playback.volume.coerceIn(0f, 1f) * 100f).roundToInt()}",
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption,
                        modifier = Modifier.width(DesignTokens.Layout.controlSecondaryIconDp + DesignTokens.Layout.trackCoverRadiusDp),
                    )
                } else {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        val chipText = if (listen) {
                            if (listenContext is ListenContextAction.Random && randomContextBusy) "正在准备…"
                            else listenContext?.label ?: "随机听听"
                        } else activeOutput.name
                        val chipClick: () -> Unit = {
                            if (!listen) {
                                onOpenOutputSheet()
                            } else when (val action = listenContext) {
                                is ListenContextAction.Route -> onOpenLibraryRoute(action.route)
                                is ListenContextAction.Search -> onOpenSearchQuery(action.query)
                                is ListenContextAction.Random, null -> {
                                    if (!randomContextBusy && app != null) {
                                        randomContextBusy = true
                                        uiScope.launch {
                                            playRandomLibraryTracks(app)
                                            randomContextBusy = false
                                        }
                                    }
                                }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .height(DesignTokens.Layout.chipHeightDp)
                                .spec(id = if (listen) "listen.home.source" else "home.outputChip", radius = DesignTokens.Layout.dockBottomMarginDp, font = chipFontStyle)
                                .then(if (listen) Modifier.widthIn(min = DesignTokens.Layout.listenSourceMinWidthDp) else Modifier)
                                .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                                .clickable(enabled = !(listen && listenContext is ListenContextAction.Random && randomContextBusy), onClick = chipClick)
                                .then(if (listen) Modifier else Modifier.semantics { contentDescription = "播放设备：$chipText" }),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (listen) SvgPathIcon(listenContext?.iconPath ?: LISTEN_ICON_SHUFFLE, palette.ink2, size = DesignTokens.Layout.gutterDp)
                            else if (playback.isPlaying) MiniWaveBars(isPlaying = true, tint = palette.ink2)
                            else OutputDeviceGlyph(kind = activeOutput.kind, tint = palette.ink2, iconSize = DesignTokens.Layout.deviceIconDp)
                            Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                            Text(
                                text = chipText,
                                color = palette.ink2,
                                style = chipNameStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (!listen) {
                                Spacer(Modifier.width(DesignTokens.Layout.spaceMdDp))
                                TfVectorIcon(icon = TfIcon.ChevronDown, tint = palette.ink3, size = DesignTokens.Layout.dockBottomMarginDp)
                            }
                        }
                    }

                    Row(
                        modifier = if (compactSpacing) Modifier else Modifier.offset(x = DesignTokens.Layout.nowBarCoverRadiusDp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (isLocalOutput) {
                            Box(
                                modifier = Modifier
                                    .size(DesignTokens.Layout.chipHeightDp)
                                    .spec(id = "home.footButton", radius = DesignTokens.Layout.chipRadiusDp),
                                contentAlignment = Alignment.Center,
                            ) {
                                DeckFootIconButton(
                                    icon = TfIcon.Equalizer,
                                    label = "音效：$eqName",
                                    active = eqPreset != "flat",
                                    onClick = onOpenEqSheet,
                                )
                            }
                        } else {
                            // 音箱/电视：音量 + 唤醒小爱（对齐 Deck.tsx:86-87）
                            Box(
                                modifier = Modifier
                                    .size(DesignTokens.Layout.chipHeightDp)
                                    .spec(id = "home.footButton", radius = DesignTokens.Layout.chipRadiusDp),
                                contentAlignment = Alignment.Center,
                            ) {
                                DeckFootIconButton(
                                    icon = if (playback.volume <= 0.005f) TfIcon.Mute else TfIcon.Volume,
                                    label = "${activeOutput.name}音量 $volumePercent",
                                    active = false,
                                    onClick = {
                                        inlineVolumeLastTouch += 1
                                        inlineVolumeOpen = true
                                    },
                                )
                            }
                            if (isSpeakerOutput) {
                                DeckFootIconButton(
                                    icon = TfIcon.Wake,
                                    label = "${activeOutput.name}唤醒",
                                    active = false,
                                    onClick = onWakeSpeaker,
                                )
                            }
                        }
                        if (listen) {
                            Box(Modifier.size(DesignTokens.Layout.chipHeightDp).spec("listen.home.timer")
                                .semantics { contentDescription = if (timer > 0) "睡眠定时，已开启" else "睡眠定时" }
                                .clip(CircleShape).clickable(onClick = onOpenSwitchOutputSheet), contentAlignment = Alignment.Center) {
                                SvgPathIcon("M20.5 14.8A9 9 0 0 1 9.2 3.5a9 9 0 1 0 11.3 11.3ZM15 5h5l-5 5h5",
                                    if (timer > 0) palette.stone else palette.ink2, size = DesignTokens.Layout.chipRadiusDp)
                            }
                        }
                        if (track != null) {
                            if (!listen) DeckFootIconButton(
                                icon = TfIcon.Cast,
                                label = "切换输出",
                                active = false,
                                onClick = onOpenSwitchOutputSheet,
                            )
                            if (isSpeakerOutput && canOpenFlow) {
                                DeckFootIconButton(
                                    icon = TfIcon.FlowRoute,
                                    label = "看它怎么走",
                                    active = false,
                                    onClick = onOpenFlowPage,
                                )
                            }
                            DeckFootCommentButton(
                                active = playback.showCommentBubbles && comments.isNotEmpty(),
                                talk = talk,
                                onRetry = onRetryComments,
                                onEmpty = { app?.playbackStore?.showSuccess(it) },
                                onToggleBubbles = onToggleCommentBubbles,
                                onOpenComments = { onOpenCommentsSheet(null) },
                            )
                        }
                        if (listen) Box(Modifier.spec("listen.home.history")) {
                            DeckFootHistoryButton(label = "最近播放", onClick = onOpenHistorySheet)
                        } else DeckFootHistoryButton(label = "点歌记录", onClick = onOpenHistorySheet)
                    }
                }
            }
        }

        // 2. 空态居中舞台（track == null，竖屏 1:1 对齐 home-night.png，平板宽屏横向舒展不挤出屏）
        if (track == null) {
            val hintStyle = TextStyle(
                fontSize = DesignTokens.TypeSize.body,
                fontWeight = FontWeight(400),
            )
            val titleStyle = TextStyle(
                fontSize = 38.sp,
                lineHeight = 43.5.sp,
                fontWeight = FontWeight(480),
            )
            val idleHintText = when (activeOutput.kind) {
                OutputKind.XiaoAi -> "对音箱说“小爱同学，播放晴天”"
                else -> "从曲库或搜索里选一首"
            }
            val idleTitleText = when (activeOutput.kind) {
                OutputKind.Local -> if (listen) "今天听点什么？" else "在本机上听"
                OutputKind.XiaoAi -> "说一声就来"
                OutputKind.Tv, OutputKind.Cast -> "在${activeOutput.name}上听"
            }
            if (isTabletWide || isShortWide) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = DesignTokens.Layout.space7xlDp + DesignTokens.Layout.spaceXlDp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    BrandOnWater(
                        animate = tabActive,
                        modifier = Modifier
                            .size(DesignTokens.Layout.updateGateRingDp + DesignTokens.Layout.updateBadgeDp)
                            .raftBottom(onRaftBottom)
                            .spec(id = "home.cover", radius = DesignTokens.Layout.dockCapsulePaddingDp * 0),
                    )
                    Spacer(Modifier.width(DesignTokens.Layout.space7xlDp + DesignTokens.Layout.space2xlDp))
                    Column(horizontalAlignment = Alignment.Start) {
                        Box(
                            modifier = Modifier
                                .height(DesignTokens.Layout.controlSecondaryIconDp)
                                .spec(id = "home.hint", font = hintStyle),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(text = idleHintText, color = palette.ink2, style = hintStyle)
                        }
                        Spacer(Modifier.height(DesignTokens.Layout.spaceSmDp))
                        Box(
                            modifier = Modifier
                                .height(DesignTokens.Layout.trackCoverSizeDp)
                                .spec(id = "home.title", font = titleStyle),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(text = idleTitleText, color = palette.inkBright, style = titleStyle)
                        }
                        Spacer(Modifier.height(DesignTokens.Layout.gutterDp))
                        if (listen) {
                            val available = (library?.trackCount ?: library?.tracks?.size ?: 0) > 0
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp)) {
                                if (available) RandomPlay(app, true, idle = true)
                                else Text(if (library?.isSyncing == true) "正在读取曲库" else "曲库里还没有歌",
                                    color = palette.ink2, fontSize = DesignTokens.TypeSize.body)
                                Text(if (available) "去曲库" else "去搜索", color = palette.ink2, fontSize = DesignTokens.TypeSize.bodyLarge,
                                    modifier = Modifier.clickable(onClick = if (available) onOpenLibrary else onOpenSearch).padding(DesignTokens.Layout.spaceMdDp))
                            }
                        } else Text(
                            text = if (activeOutput.kind == OutputKind.XiaoAi) "看看都能怎么说" else "去找歌",
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.bodyLarge,
                            textDecoration = TextDecoration.Underline,
                            modifier = Modifier
                                .clickable(role = Role.Button, onClick = if (activeOutput.kind == OutputKind.XiaoAi) onOpenSay else onOpenSearch)
                                .padding(vertical = DesignTokens.Layout.dockCapsulePaddingDp),
                        )
                    }
                }
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = DesignTokens.Layout.updateGateMaxWidthDp + DesignTokens.Layout.dockHeightDp)
                            .fillMaxWidth(),
                    ) {
                        TransportAndFoot(horizontalPad = DesignTokens.Layout.gutterDp, compactSpacing = true)
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // 网页 `.scene` 顶上留 56，小鱼取 62vw 和 27svh 里小的；矮屏幕再小一号
                    val low = cfg.screenHeightDp <= 720
                    val pageHeight = cfg.screenHeightDp.dp - WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                    val raft = minOf(cfg.screenWidthDp.dp * if (low) 0.50f else 0.62f, pageHeight * if (low) 0.20f else 0.27f)
                        .coerceAtMost(DesignTokens.Layout.raftDp)
                    Spacer(Modifier.height(DesignTokens.Layout.spaceMdDp))
                    BrandOnWater(
                        animate = tabActive,
                        modifier = Modifier
                            .size(raft)
                            .raftBottom(onRaftBottom)
                            .spec(id = "home.cover", radius = DesignTokens.Layout.dockCapsulePaddingDp * 0),
                    )
                    Spacer(Modifier.height(if (low) DesignTokens.Layout.space2xlDp else DesignTokens.Layout.chipRadiusDp))
                    Box(
                        modifier = Modifier
                            .height(DesignTokens.Layout.controlSecondaryIconDp)
                            .spec(id = "home.hint", font = hintStyle),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = idleHintText,
                            color = palette.ink2,
                            style = hintStyle,
                        )
                    }
                    Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                    Box(
                        modifier = Modifier
                            .height(DesignTokens.Layout.trackCoverSizeDp)
                            .spec(id = "home.title", font = titleStyle),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = idleTitleText,
                            color = palette.inkBright,
                            style = titleStyle,
                        )
                    }
                    Spacer(Modifier.height(DesignTokens.Layout.space3xlDp))
                    if (listen) {
                        val available = (library?.trackCount ?: library?.tracks?.size ?: 0) > 0
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp)) {
                            if (available) RandomPlay(app, true, idle = true)
                            else Text(if (library?.isSyncing == true) "正在读取曲库" else "曲库里还没有歌",
                                color = palette.ink2, fontSize = DesignTokens.TypeSize.body)
                            Text(if (available) "去曲库" else "去搜索", color = palette.ink2, fontSize = DesignTokens.TypeSize.bodyLarge,
                                modifier = Modifier.clickable(onClick = if (available) onOpenLibrary else onOpenSearch).padding(DesignTokens.Layout.spaceMdDp))
                        }
                    } else Text(
                        text = if (activeOutput.kind == OutputKind.XiaoAi) "看看都能怎么说" else "去找歌",
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.bodyLarge,
                        textDecoration = TextDecoration.Underline,
                        modifier = Modifier
                            .clickable(role = Role.Button, onClick = if (activeOutput.kind == OutputKind.XiaoAi) onOpenSay else onOpenSearch)
                            .padding(vertical = DesignTokens.Layout.dockCapsulePaddingDp),
                    )
                }
                TransportAndFoot(horizontalPad = DesignTokens.Layout.gutterDp, compactSpacing = false)
            }
        } else {
            var showLyricPicker by remember(track.id) { mutableStateOf(false) }
            if (showLyricPicker) {
                LyricsPickerDialog(
                    app = app,
                    track = track,
                    onApplied = { app?.networkRepository?.replaceLyrics(track.id, it) },
                    onDismiss = { showLyricPicker = false },
                )
            }
            // 公共曲目音质/来源胶囊与收藏/加歌单/转存操作行（竖屏与平板右栏共用）
            @Composable
            fun TrackMetaActionsRow(tight: Boolean) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val isOnlineTrack = track.id.contains(':') || track.id.toLongOrNull() == null
                    val tech = songTech
                    val keyedFrom = if (isOnlineTrack) SourceCatalog.onlineFrom(track.id, track.sourceKey.takeIf { it != "library" && it != "online" }) else ""
                    val playedFrom = if (!isOnlineTrack) {
                        when (tech?.origin) {
                            "server" -> tech.brand.ifBlank { "server" }
                            "feiniu" -> "feiniu"
                            "folder" -> "folder"
                            else -> track.sourceKey.ifBlank { "library" }
                        }
                    } else {
                        // 按歌名找的还没找到时不写来源，免得先写错、过一会儿又变
                        tech?.source?.ifBlank { null } ?: keyedFrom
                    }
                    val resolvedUpstream = if (isOnlineTrack) {
                        SourceCatalog.resolveOrigin(tech?.upstream?.ifBlank { null } ?: track.origin)
                    } else null
                    val fromLabel = if (!isOnlineTrack) {
                        when (tech?.origin) {
                            "server", "feiniu", "folder" -> tech.originName.ifBlank { SourceCatalog.sourceDisplayName(playedFrom, null, sourceCatalog) }
                            else -> SourceCatalog.sourceDisplayName(playedFrom, null, sourceCatalog)
                        }
                    } else {
                        SourceCatalog.sourceDisplayName(playedFrom, resolvedUpstream, sourceCatalog)
                    }
                    val remoteSong = if (activeOutput.kind == OutputKind.XiaoAi) app?.networkRepository?.liveState?.collectAsState()?.value?.onDeck(activeOutput.id) else null
                    val mp3 = remoteSong?.convertedMp3 == true &&
                        (remoteSong.trackId > 0 && remoteSong.trackId.toString() == track.id ||
                            remoteSong.onlineKey.isNotBlank() && remoteSong.onlineKey.removePrefix("online:") == track.id.removePrefix("online:"))
                    val qualityText = when {
                        simulation.weakNetworkDowngrade -> "AAC 192k"
                        tech != null && tech.label.isNotBlank() -> {
                            val base = when {
                                tech.from.isNotBlank() -> "转码 ${tech.shortLabel()} · 原 ${tech.from}"
                                mp3 && tech.tier in listOf("hires", "lossless") -> "转码 MP3 320k · 原 ${tech.label}"
                                else -> tech.shortLabel()
                            }
                            val off = if (simulation.offlineCacheHit || track.isOfflineCached) " · 离线" else ""
                            "$base$off"
                        }
                        track.qualityLabel.isNotBlank() -> {
                            if (simulation.offlineCacheHit || track.isOfflineCached) "${track.qualityLabel} · 离线"
                            else track.qualityLabel
                        }
                        track.note.isNotBlank() -> track.note
                        else -> ""
                    }
                    val isLosslessTier = tech?.tier == "hires" || tech?.tier == "lossless"
                    val pillBg = if (isLosslessTier) {
                        palette.stone.copy(alpha = if (palette.isDark) 0.14f else 0.12f)
                    } else {
                        palette.ink.copy(alpha = if (palette.isDark) 0.08f else 0.06f)
                    }
                    Box(
                        modifier = if (tight) Modifier.weight(1f, fill = false) else Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (playedFrom.isNotBlank() || qualityText.isNotBlank()) {
                            // 1:1 复刻 web/src/app.css:1214-1230 .tech-pill：整体圆角胶囊 + 竖分隔线
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(pillBg)
                                    .clickable(onClick = onOpenQualitySheet)
                                    .padding(
                                        horizontal = DesignTokens.Layout.trackCoverRadiusDp,
                                        vertical = DesignTokens.Layout.dockCapsulePaddingDp,
                                    ),
                            ) {
                                if (playedFrom.isNotBlank()) {
                                    SourceBadgeIcon(
                                        source = playedFrom,
                                        origin = resolvedUpstream,
                                        brand = tech?.brand?.takeIf { it.isNotBlank() },
                                        size = DesignTokens.Layout.gutterDp - DesignTokens.Layout.dockCapsulePaddingDp / 2,
                                    )
                                    if (fromLabel.isNotBlank()) {
                                        Spacer(Modifier.width(DesignTokens.Layout.sheetHandleHeightDp))
                                        Text(
                                            text = fromLabel,
                                            color = palette.ink2,
                                            fontSize = DesignTokens.TypeSize.micro,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (playedFrom.isNotBlank() && qualityText.isNotBlank()) {
                                    Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                                    Box(
                                        modifier = Modifier
                                            .width(DesignTokens.Glass.borderWidth)
                                            .height(DesignTokens.Layout.dockBottomMarginDp)
                                            .background(palette.ink.copy(alpha = 0.16f)),
                                    )
                                    Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                                }
                                if (qualityText.isNotBlank()) {
                                    Text(
                                        text = qualityText,
                                        color = palette.ink2,
                                        fontSize = DesignTokens.TypeSize.micro,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                }
                            }
                        }
                    }
                    if (tight) Spacer(Modifier.width(DesignTokens.Layout.spaceXlDp))
                    Box(
                        modifier = Modifier
                            .size(DesignTokens.Layout.folderTouchDp)
                            .clip(CircleShape)
                            .semantics { contentDescription = (if (track.isFavorite) "取消收藏" else "收藏") + track.title }
                            .clickable(role = Role.Button, onClick = onToggleFavorite),
                        contentAlignment = Alignment.Center,
                    ) {
                        TfVectorIcon(
                            icon = if (track.isFavorite) TfIcon.HeartFilled else TfIcon.HeartOutline,
                            tint = if (track.isFavorite) palette.heart else palette.ink2,
                            size = DesignTokens.Layout.chipRadiusDp,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(DesignTokens.Layout.folderTouchDp)
                            .clip(CircleShape)
                            .semantics { contentDescription = "把${track.title}加入歌单" }
                            .clickable(role = Role.Button, onClick = onOpenAddToPlaylist),
                        contentAlignment = Alignment.Center,
                    ) {
                        TfVectorIcon(
                            icon = TfIcon.AddToPlaylist,
                            tint = palette.ink2,
                            size = DesignTokens.Layout.chipRadiusDp,
                        )
                    }
                    if (LocalMv.current.has(track)) {
                        if (tight) Spacer(Modifier.width(DesignTokens.Layout.dockCapsulePaddingDp))
                        MvTag(track, big = true)
                    }
                    if (lyrics.isEmpty()) {
                        Box(
                            modifier = Modifier.size(DesignTokens.Layout.folderTouchDp).clip(CircleShape)
                                .semantics { contentDescription = "手动查找歌词" }
                                .clickable(role = Role.Button) { showLyricPicker = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            TfVectorIcon(TfIcon.Search, palette.ink2, size = DesignTokens.Layout.folderToolbarRadiusDp)
                        }
                    }
                    // 对齐 Home.tsx:495 AcquireButton：在线歌曲且服务端已配置转存时展示「转存到曲库」下载键
                    if (isOnlineTrack && !listen && acquireReady) {
                        if (tight) Spacer(Modifier.width(DesignTokens.Layout.dockCapsulePaddingDp / 2))
                        Box(
                            modifier = Modifier
                                .size(DesignTokens.Layout.sheetHandleWidthDp)
                                .clip(CircleShape)
                                .semantics { contentDescription = "把${track.title}转存到曲库" }
                                .clickable(enabled = !acquireBusy, role = Role.Button) {
                                    val liveApp = app ?: return@clickable
                                    if (liveApp.switchingRepository.isSandboxMode()) {
                                        acquireDone = true
                                        liveApp.playbackStore.showSuccess("《${track.title}》已加入转存队列")
                                        return@clickable
                                    }
                                    acquireBusy = true
                                    uiScope.launch {
                                        liveApp.networkRepository.enqueueAcquire(track)
                                            .onSuccess { status ->
                                                acquireDone = true
                                                val msg = if (status == "existed") {
                                                    "《${track.title}》曲库里已经有了"
                                                } else {
                                                    "《${track.title}》已加入转存队列"
                                                }
                                                liveApp.playbackStore.showSuccess(msg)
                                            }
                                            .onFailure { err ->
                                                liveApp.playbackStore.setErrorMessage(err.message ?: "加入转存队列失败")
                                            }
                                        acquireBusy = false
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (acquireBusy) PlaybackSpinner() else TfVectorIcon(
                                icon = if (acquireDone) TfIcon.Check else TfIcon.Download,
                                tint = if (acquireDone) palette.ok else palette.ink2,
                                size = DesignTokens.Layout.chipRadiusDp,
                            )
                        }
                    }
                }
            }


            // 公共歌词右下角微调工具条
            @Composable
            fun LyricToolsAnchor(modifier: Modifier) {
                if (lyrics.isEmpty()) return
                Box(modifier = modifier.zIndex(5f)) {
                    AnimatedContent(
                        targetState = showLyricTools,
                        transitionSpec = {
                            (fadeIn(tween(180)) + scaleIn(initialScale = 0.92f, animationSpec = tween(180))) togetherWith
                                (fadeOut(tween(140)) + scaleOut(targetScale = 0.94f, animationSpec = tween(140)))
                        },
                        label = "LyricInlineTools",
                    ) { expanded ->
                        if (expanded) {
                            val hasTranslation = remember(lyrics) { lyrics.any { !it.translation.isNullOrBlank() } }
                            LyricInlineToolsBar(
                                offsetMs = playback.lyricOffsetMs,
                                fontSize = lyricFontSize,
                                hasTranslation = hasTranslation,
                                timed = lyrics.any { it.startMs >= 0L },
                                saveFailed = offsetFailed,
                                showTranslation = showTranslation,
                                onToggleTranslation = onToggleTranslation,
                                onAdjustOffset = onAdjustLyricOffset,
                                onResetOffset = onResetLyricOffset,
                                onSelectFontSize = {
                                    lyricFontSize = it
                                    app?.preferences?.saveLyricFontSize(it.name)
                                },
                                onOpenSourcePicker = { showLyricPicker = true },
                                onClose = { showLyricTools = false },
                            )
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
                            ) {
                                if (lyricSource.isNotBlank() && (lyricSource != track.sourceKey || lyricChosen)) {
                                    val label = SourceCatalog.stopLabel(lyricSource, sourceCatalog).ifBlank { lyricSource }
                                    Text(
                                        text = "歌词来自 $label" + if (lyricChosen) " · 已指定" else "",
                                        color = if (lyricChosen) palette.stone else palette.ink2,
                                        fontSize = DesignTokens.TypeSize.caption,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                            .clickable(role = Role.Button) { showLyricPicker = true }
                                            .padding(vertical = DesignTokens.Layout.spaceMdDp),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier.size(DesignTokens.Layout.chipHeightDp).clip(CircleShape)
                                            .semantics { contentDescription = if (lyricChosen) "歌词已指定，切换来源" else "选择歌词来源" }
                                            .clickable(role = Role.Button) { showLyricPicker = true },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        TfVectorIcon(TfIcon.Search, if (lyricChosen) palette.stone else palette.ink3,
                                            size = DesignTokens.Layout.folderToolbarRadiusDp)
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(DesignTokens.Layout.chipHeightDp)
                                        .clip(CircleShape)
                                        .semantics { contentDescription = "调整歌词" }
                                        .clickable(role = Role.Button) { showLyricTools = true },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TfVectorIcon(
                                        icon = TfIcon.LyricOffset,
                                        tint = if (playback.lyricOffsetMs != 0L) palette.stone else palette.ink3,
                                        size = DesignTokens.Layout.deviceIconDp,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val artistAlbumText = listOf(track.artist, track.album)
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .joinToString("　")

            if (isTabletWide) {
                // 平板/宽屏 1:1 复刻 Web 双栏舞台：左大封面+真实水面倒影+热评气泡，右大标题+左对齐歌词+小鱼进度条+精炼播控
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(
                            horizontal = DesignTokens.Layout.space7xlDp + DesignTokens.Layout.spaceXlDp,
                            vertical = DesignTokens.Layout.spaceMdDp,
                        ),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space7xlDp + DesignTokens.Layout.space2xlDp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 左栏：居中大封面 + 真实 AGSL 水面倒影 + 专属热评飘浮气泡（彻底不遮挡右栏歌词）
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(0.45f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        val paneH = maxHeight
                        val idealCover = minOf(maxWidth * 0.78f, paneH * 0.52f)
                            .coerceIn(DesignTokens.Layout.updateGateRingDp, DesignTokens.Layout.controlPlayMaxWidthDp)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = DesignTokens.Layout.spaceXlDp),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            ReflectedPlayerCover(
                                animateReflection = performanceTier != PerformanceTier.Low,
                                artwork = track.artwork,
                                coverSize = idealCover,
                                cornerRadius = DesignTokens.Layout.space2xlDp,
                                hideArtwork = simulation.hideCover,
                                coverUrl = track.coverUrl,
                                modifier = Modifier
                                    .padding(top = ((paneH - idealCover * 1.72f) / 2f).coerceAtLeast(DesignTokens.Layout.spaceMdDp))
                                    .raftBottom(onRaftBottom, idealCover),
                            )
                        }
                        if (playback.showCommentBubbles && comments.isNotEmpty()) {
                            CommentBubblesOverlay(
                                trackKey = track.id,
                                comments = comments,
                                paused = !playback.isPlaying,
                                onOpenAllComments = onOpenCommentsSheet,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(vertical = DesignTokens.Layout.spaceXlDp),
                            )
                        }
                    }

                    // 右栏：来源提示 + 大标题 + 音质收藏 + 左对齐歌词舞台 + 小鱼进度条 + 精炼播控
                    Column(
                        modifier = Modifier
                            .weight(0.55f)
                            .fillMaxHeight()
                            .padding(top = DesignTokens.Layout.spaceMdDp),
                    ) {
                        val stageOutputHint = when (activeOutput.kind) {
                            OutputKind.Local -> "在本机放"
                            OutputKind.XiaoAi -> "在 ${activeOutput.name} 放"
                            OutputKind.Tv, OutputKind.Cast -> "在 ${activeOutput.name} 上放"
                        }
                        Text(
                            text = stageOutputHint,
                            color = palette.ink3,
                            fontSize = DesignTokens.TypeSize.caption,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(DesignTokens.Layout.spaceXsDp))
                        Text(
                            text = track.title,
                            color = palette.inkBright,
                            fontSize = DesignTokens.TypeSize.displayLarge,
                            lineHeight = DesignTokens.TypeSize.displayLargeLineHeight,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = if (cfg.screenHeightDp < 720) 1 else 2, // 矮一点的平板把高度留给歌词
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (artistAlbumText.isNotBlank()) {
                            Spacer(Modifier.height(DesignTokens.Layout.spaceSmDp))
                            Text(
                                text = artistAlbumText,
                                color = palette.ink2,
                                fontSize = DesignTokens.TypeSize.bodyLarge,
                                lineHeight = DesignTokens.TypeSize.bodyLargeLineHeight,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(DesignTokens.Layout.spaceLgDp))
                        TrackMetaActionsRow(tight = true)

                        Spacer(Modifier.height(DesignTokens.Layout.spaceXlDp))

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .testTag("home.lyricStage"),
                        ) {
                            LyricsStageArea(
                                trackKey = track.id,
                                lyrics = lyrics,
                                activeIndex = activeLyricIndex,
                                inInterlude = inInterlude,
                                clockAnchor = clockAnchor,
                                overridePositionMs = overridePosMs,
                                fallbackPositionMs = playback.displayPositionMs,
                                offsetMs = playback.lyricOffsetMs,
                                showTranslation = showTranslation,
                                fontSize = lyricFontSize,
                                performanceTier = performanceTier,
                                onSeekToLine = onSeekToLyric,
                                retry = if (lyricFailed) ({ app?.networkRepository?.retryLyrics(track.id) }) else null,
                                forceStartAlign = true,
                            )
                            LyricToolsAnchor(modifier = Modifier.align(Alignment.BottomEnd))
                        }

                        Spacer(Modifier.height(DesignTokens.Layout.spaceMdDp))

                        FishProgressBar(
                            positionMs = playback.displayPositionMs,
                            durationMs = playback.durationMs,
                            isPlaying = playback.isPlaying,
                            isScrubbing = playback.isScrubbing,
                            isWaiting = playback.isBuffering,
                            blockedReason = seekReason,
                            onBeginScrub = onBeginScrub,
                            onUpdateScrub = onUpdateScrub,
                            onCommitScrub = onCommitScrub,
                            clockAnchor = clockAnchor,
                            overridePositionMs = overridePosMs,
                            estimated = activeOutput.kind == OutputKind.XiaoAi,
                        )
                        Spacer(Modifier.height(DesignTokens.Layout.spaceXsDp))
                        TransportAndFoot(horizontalPad = DesignTokens.Layout.dockCapsulePaddingDp * 0, compactSpacing = true)
                    }
                }
            } else if (isShortWide) {
                // 手机横屏、矮窗口：左边歌名和歌词，右边进度和播控，播控与输出切换始终完整可点
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = DesignTokens.Layout.gutterDp),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space7xlDp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).fillMaxHeight().padding(top = DesignTokens.Layout.spaceMdDp)) {
                        Text(
                            text = track.title,
                            color = palette.inkBright,
                            fontSize = DesignTokens.TypeSize.titleHero,
                            lineHeight = DesignTokens.TypeSize.titleHeroLineHeight,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (artistAlbumText.isNotBlank()) {
                            Text(
                                text = artistAlbumText,
                                color = palette.ink2,
                                fontSize = DesignTokens.TypeSize.body,
                                lineHeight = DesignTokens.TypeSize.bodyLineHeight,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .testTag("home.lyricStage"),
                        ) {
                            LyricsStageArea(
                                trackKey = track.id,
                                lyrics = lyrics,
                                activeIndex = activeLyricIndex,
                                inInterlude = inInterlude,
                                clockAnchor = clockAnchor,
                                overridePositionMs = overridePosMs,
                                fallbackPositionMs = playback.displayPositionMs,
                                offsetMs = playback.lyricOffsetMs,
                                showTranslation = showTranslation,
                                fontSize = lyricFontSize,
                                performanceTier = performanceTier,
                                onSeekToLine = onSeekToLyric,
                                retry = if (lyricFailed) ({ app?.networkRepository?.retryLyrics(track.id) }) else null,
                                forceStartAlign = true,
                            )
                            if (playback.showCommentBubbles && comments.isNotEmpty()) {
                                CommentBubblesOverlay(
                                    trackKey = track.id,
                                    comments = comments,
                                    paused = !playback.isPlaying,
                                    onOpenAllComments = onOpenCommentsSheet,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            LyricToolsAnchor(modifier = Modifier.align(Alignment.BottomEnd))
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        TrackMetaActionsRow(tight = true)
                        FishProgressBar(
                            positionMs = playback.displayPositionMs,
                            durationMs = playback.durationMs,
                            isPlaying = playback.isPlaying,
                            isScrubbing = playback.isScrubbing,
                            isWaiting = playback.isBuffering,
                            blockedReason = seekReason,
                            onBeginScrub = onBeginScrub,
                            onUpdateScrub = onUpdateScrub,
                            onCommitScrub = onCommitScrub,
                            clockAnchor = clockAnchor,
                            overridePositionMs = overridePosMs,
                            estimated = activeOutput.kind == OutputKind.XiaoAi,
                        )
                        TransportAndFoot(horizontalPad = DesignTokens.Layout.dockCapsulePaddingDp * 0, compactSpacing = true)
                    }
                }
            } else {
                // 手机竖屏：像素级保持原样
                Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))

                // 2. 左上角 76dp 封面（带真实水面倒影）+ 右侧歌名/歌手/音质/收藏/加歌单
                // 操作行向右借用外边距，歌名和歌手仍保留原来的右边距。
                val actionInset = DesignTokens.Layout.spaceXlDp
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = DesignTokens.Layout.gutterDp, end = DesignTokens.Layout.gutterDp - actionInset),
                ) {
                    ReflectedPlayerCover(
                        animateReflection = performanceTier != PerformanceTier.Low,
                        artwork = track.artwork,
                        coverSize = DesignTokens.Layout.playerCoverDp,
                        cornerRadius = DesignTokens.Layout.playerCoverRadiusDp,
                        hideArtwork = simulation.hideCover,
                        coverUrl = track.coverUrl,
                        modifier = Modifier.raftBottom(onRaftBottom, DesignTokens.Layout.playerCoverDp).clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { largeCoverMode = !largeCoverMode },
                        ),
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = DesignTokens.Layout.playerTitleStartPaddingDp, top = DesignTokens.Layout.dockCapsulePaddingDp / 2),
                    ) {
                        Text(
                            text = track.title,
                            color = palette.inkBright,
                            fontSize = DesignTokens.TypeSize.titleHero,
                            lineHeight = DesignTokens.TypeSize.titleHeroLineHeight,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(end = actionInset),
                        )
                        Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                        Text(
                            text = artistAlbumText,
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.body,
                            lineHeight = DesignTokens.TypeSize.bodyLineHeight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(end = actionInset),
                        )
                        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                        TrackMetaActionsRow(tight = false)
                    }
                }

                // 3. 中间大面积主区域：柔焦歌词态 ↔ 大封面沉浸态 + 热评飘浮气泡 + 原地歌词微工具条
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DesignTokens.Layout.gutterDp)
                        .weight(1f),
                ) {
                    AnimatedContent(
                        targetState = largeCoverMode,
                        transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(200)) },
                        label = "StageMode",
                    ) { isLargeCover ->
                        if (isLargeCover) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { largeCoverMode = false },
                                    ),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                CoverArtwork(
                                    artwork = track.artwork,
                                    size = 248.dp,
                                    cornerRadius = DesignTokens.Layout.chipRadiusDp,
                                    hideArtwork = simulation.hideCover,
                                    coverUrl = track.coverUrl,
                                )
                                Spacer(Modifier.height(DesignTokens.Layout.gutterDp))
                                val curLine = lyrics.getOrNull(activeLyricIndex)?.text
                                    ?: if (lyrics.isEmpty()) "纯音乐 · 静心聆听" else track.title
                                Text(
                                    text = curLine,
                                    color = palette.ink,
                                    fontSize = DesignTokens.TypeSize.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            LyricsStageArea(
                                trackKey = track.id,
                                lyrics = lyrics,
                                activeIndex = activeLyricIndex,
                                inInterlude = inInterlude,
                                clockAnchor = clockAnchor,
                                overridePositionMs = overridePosMs,
                                fallbackPositionMs = playback.displayPositionMs,
                                offsetMs = playback.lyricOffsetMs,
                                showTranslation = showTranslation,
                                fontSize = lyricFontSize,
                                performanceTier = performanceTier,
                                onSeekToLine = onSeekToLyric,
                                retry = if (lyricFailed) ({ app?.networkRepository?.retryLyrics(track.id) }) else null,
                            )
                        }
                    }

                    // 热评飘浮气泡叠层（严格对齐 Comments.tsx:78-135 + comments.css:41-50）
                    if (!largeCoverMode && playback.showCommentBubbles && comments.isNotEmpty()) {
                        CommentBubblesOverlay(
                            trackKey = track.id,
                            comments = comments,
                            paused = !playback.isPlaying,
                            onOpenAllComments = onOpenCommentsSheet,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = DesignTokens.Layout.trackCoverRadiusDp, bottom = DesignTokens.Layout.searchBoxHeightDp),
                        )
                    }

                    // 右下角 44dp「调整歌词」按钮 ↔ 原地悬浮微工具条（严格对齐 Lyrics.tsx:169-173）
                    if (!largeCoverMode) {
                        LyricToolsAnchor(modifier = Modifier.align(Alignment.BottomEnd))
                    }
                }

                // 4. 小鱼进度条（Canvas 绘制阶段直读时钟插值，零外层重组）
                Box(modifier = Modifier.padding(horizontal = DesignTokens.Layout.gutterDp)) {
                    FishProgressBar(
                        positionMs = playback.displayPositionMs,
                        durationMs = playback.durationMs,
                        isPlaying = playback.isPlaying,
                        isScrubbing = playback.isScrubbing,
                        isWaiting = playback.isBuffering,
                        blockedReason = seekReason,
                        onBeginScrub = onBeginScrub,
                        onUpdateScrub = onUpdateScrub,
                        onCommitScrub = onCommitScrub,
                        clockAnchor = clockAnchor,
                        overridePositionMs = overridePosMs,
                        estimated = activeOutput.kind == OutputKind.XiaoAi,
                    )
                }
                Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                TransportAndFoot(horizontalPad = DesignTokens.Layout.gutterDp, compactSpacing = false)
            }
        }
    }
}

/**
 * 原地展开的悬浮歌词微工具条（1:1 复刻 `Lyrics.tsx:169-173` + `app.css:1123` `.lyric-tools`）：
 * 两个独立浅灰圆角胶囊组 `[ −0.1 秒 | 还原 / 提前 X.X 秒 | +0.1 秒 ]`、`[ 小 | 中 | 大 ]` + 最右侧独立无底 `✕`。
 */
@Composable
private fun LyricInlineToolsBar(
    offsetMs: Long,
    fontSize: LyricFontSize,
    timed: Boolean,
    saveFailed: Boolean,
    hasTranslation: Boolean = false,
    showTranslation: Boolean = true,
    onToggleTranslation: () -> Unit = {},
    onAdjustOffset: (Long) -> Unit,
    onResetOffset: () -> Unit,
    onSelectFontSize: (LyricFontSize) -> Unit,
    onOpenSourcePicker: () -> Unit = {},
    onClose: () -> Unit,
) {
    val palette = LocalPalette.current
    val offsetLabel = when {
        saveFailed -> "重试保存"
        offsetMs == 0L -> "还原"
        offsetMs > 0L -> "提前 ${String.format(Locale.US, "%.1f", offsetMs / 1000f)} 秒"
        else -> "延后 ${String.format(Locale.US, "%.1f", abs(offsetMs) / 1000f)} 秒"
    }
    val groupBg = palette.ink.copy(alpha = 0.10f)
    val groupShape = RoundedCornerShape(DesignTokens.Layout.gutterDp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = DesignTokens.Layout.gutterDp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (timed) Row(
            modifier = Modifier
                .clip(groupShape)
                .background(groupBg)
                .padding(DesignTokens.Layout.dockCapsulePaddingDp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            InlineToolChip(label = "−0.1 秒", active = false) { onAdjustOffset(-100L) }
            InlineToolChip(
                label = offsetLabel,
                active = false,
                enabled = saveFailed || offsetMs != 0L,
            ) { if (saveFailed) onAdjustOffset(0L) else onResetOffset() }
            InlineToolChip(label = "+0.1 秒", active = false) { onAdjustOffset(100L) }
        }

        Row(
            modifier = Modifier
                .clip(groupShape)
                .background(groupBg)
                .padding(DesignTokens.Layout.dockCapsulePaddingDp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LyricFontSize.entries.forEach { sz ->
                InlineToolChip(
                    label = sz.label,
                    active = fontSize == sz,
                    horizontalPad = DesignTokens.Layout.playerCoverRadiusDp,
                ) { onSelectFontSize(sz) }
            }
            if (hasTranslation) {
                InlineToolChip(
                    label = "译",
                    active = showTranslation,
                    horizontalPad = DesignTokens.Layout.playerCoverRadiusDp,
                ) { onToggleTranslation() }
            }
            InlineToolChip(
                label = "源",
                active = false,
                horizontalPad = DesignTokens.Layout.playerCoverRadiusDp,
            ) { onOpenSourcePicker() }
        }

        Box(
            modifier = Modifier
                .size(DesignTokens.Layout.sheetHandleWidthDp)
                .clip(CircleShape)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            TfVectorIcon(icon = TfIcon.Close, tint = palette.ink2, size = DesignTokens.Layout.dockBottomMarginDp)
        }
    }
}

@Composable
private fun InlineToolChip(
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    horizontalPad: androidx.compose.ui.unit.Dp = DesignTokens.Layout.playerCoverRadiusDp,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val chipDim = DesignTokens.Layout.controlSecondaryIconDp + DesignTokens.Layout.playerCoverRadiusDp
    Box(
        modifier = Modifier
            .height(chipDim)
            .widthIn(min = chipDim)
            .clip(CircleShape)
            .background(if (active) palette.ink.copy(alpha = 0.20f) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = horizontalPad),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = when {
                active -> palette.ink
                enabled -> palette.ink2
                else -> palette.ink3
            },
            fontSize = DesignTokens.TypeSize.caption,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun LyricsStageArea(
    retry: (() -> Unit)?,
    trackKey: String,
    lyrics: List<LyricLine>,
    activeIndex: Int,
    inInterlude: Boolean,
    clockAnchor: com.trackferry.nativeapp.player.PlaybackClock?,
    overridePositionMs: Long?,
    fallbackPositionMs: Long,
    offsetMs: Long,
    showTranslation: Boolean,
    fontSize: LyricFontSize,
    performanceTier: PerformanceTier,
    onSeekToLine: (Long) -> Unit,
    forceStartAlign: Boolean = false,
) {
    val palette = LocalPalette.current
    val listState = rememberLazyListState()
    val fling = rememberIosFlingBehavior()
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    var freeScroll by remember(trackKey) { mutableStateOf(false) }

    LaunchedEffect(isDragged) {
        if (isDragged) {
            freeScroll = true
        } else if (freeScroll) {
            delay(4_000L)
            freeScroll = false
        }
    }

    if (lyrics.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 36.dp),
            verticalArrangement = Arrangement.Top,
        ) {
            if (retry != null) {
                Text("歌词没取到，点一下再试", color = palette.bad, fontSize = DesignTokens.TypeSize.body,
                    modifier = Modifier.clickable(role = Role.Button, onClick = retry).padding(DesignTokens.Layout.spaceMdDp))
                return@Column
            }
            BreathingInterludeDots()
            Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
            Text(
                text = if (LocalListening.current) "暂无歌词" else "纯音乐，请欣赏",
                color = palette.ink2,
                fontSize = DesignTokens.TypeSize.lyricIdle,
                fontWeight = FontWeight.Medium,
            )
        }
        return
    }

    val isPlainText = remember(lyrics) { lyrics.isNotEmpty() && lyrics.all { it.startMs < 0L } }

    BoxWithConstraints(Modifier.fillMaxSize().spec("home.lyrics")) {
    val wide = !forceStartAlign && maxWidth >= DesignTokens.Layout.controlPlayMaxWidthDp * 1.5f
    val align = if (wide) TextAlign.Center else TextAlign.Start
    val active = LocalTabActive.current
    LaunchedEffect(activeIndex, freeScroll, trackKey, lyrics, maxHeight, maxWidth, fontSize, showTranslation, inInterlude, active) {
        if (!active || isPlainText || freeScroll || activeIndex !in lyrics.indices || constraints.maxHeight <= 0) return@LaunchedEffect
        withFrameNanos { }
        fun currentLine() = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeIndex }
        if (currentLine() == null) {
            listState.scrollToItem(activeIndex)
            withFrameNanos { }
        }
        val row = currentLine() ?: return@LaunchedEffect
        val layout = listState.layoutInfo
        val delta = row.offset + row.size / 2f - (layout.viewportStartOffset + layout.viewportEndOffset) / 2f
        if (abs(delta) > 1f) listState.animateScrollBy(delta, tween(320, easing = FastOutSlowInEasing))
    }
    LazyColumn(
        state = listState,
        flingBehavior = fling,
        contentPadding = if (isPlainText) PaddingValues(vertical = DesignTokens.Layout.dockBottomMarginDp)
            else PaddingValues(vertical = maxHeight / 2),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
        modifier = Modifier.fillMaxSize(),
    ) {
        keyedItemsIndexed(lyrics, key = { idx, item -> "${item.startMs}_$idx" }) { idx, line ->
            val resolvedActive = activeIndex.coerceAtLeast(0)
            val distance = abs(idx - resolvedActive)
            val isActive = !isPlainText && (idx == activeIndex || (activeIndex == -1 && idx == 0))
            val lineAlpha = when {
                isPlainText -> 0.88f
                freeScroll -> if (isActive) 1f else 0.72f
                isActive -> 1f
                distance == 1 -> 0.56f
                distance == 2 -> 0.36f
                distance == 3 -> 0.22f
                else -> 0.13f
            }
            val blurRadius = if (
                !isPlainText &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                !isActive &&
                !freeScroll &&
                performanceTier != PerformanceTier.Low &&
                distance >= 1
            ) {
                (distance * 1.3f).coerceAtMost(4.5f).dp
            } else 0.dp

            val smoothColor by animateColorAsState(
                targetValue = if (isActive) palette.inkBright else palette.ink,
                animationSpec = tween(durationMillis = 260),
                label = "LyricLineColor",
            )

            Column(
                horizontalAlignment = if (wide) Alignment.CenterHorizontally else Alignment.Start,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .then(if (isActive) Modifier.spec("home.lyrics.active") else Modifier)
                    .clickable(enabled = !isPlainText) {
                        freeScroll = false
                        onSeekToLine(line.startMs)
                    }
                    .then(if (blurRadius.value > 0f) Modifier.blur(blurRadius) else Modifier)
                    .alpha(lineAlpha)
                    .padding(vertical = 2.dp),
            ) {
                if (isActive) {
                    KaraokeActiveLineText(
                        line = line,
                        align = align,
                        clockAnchor = clockAnchor,
                        overridePositionMs = overridePositionMs,
                        fallbackPositionMs = fallbackPositionMs,
                        offsetMs = offsetMs,
                        fontSize = fontSize,
                        everyFrame = line.words.isNotEmpty() || performanceTier != PerformanceTier.Low,
                    )
                } else {
                    Text(
                        text = line.text,
                        textAlign = align,
                        color = smoothColor,
                        fontSize = fontSize.idleSp.sp,
                        lineHeight = fontSize.lineHeightSp.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                if (showTranslation && !line.translation.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = line.translation,
                        textAlign = align,
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.body,
                        lineHeight = DesignTokens.TypeSize.bodyLineHeight,
                    )
                }

                // 曲中长间奏呼吸点紧贴当前行正下方渲染，不随列表滚动出屏
                if (isActive && (inInterlude || activeIndex < 0)) {
                    Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                    BreathingInterludeDots(alpha = 1f)
                }
            }
        }
    }
    }
}

/**
 * 正在唱的这一行：有逐字时间就跟着字走，没有就按这一句的时长匀速扫过。
 * 进度只触发这一行重绘，绝不连带重组外层 HomeScreen 或整个歌词 LazyColumn。
 */
@Composable
private fun KaraokeActiveLineText(
    line: LyricLine,
    align: TextAlign,
    clockAnchor: com.trackferry.nativeapp.player.PlaybackClock?,
    overridePositionMs: Long?,
    fallbackPositionMs: Long,
    offsetMs: Long,
    fontSize: LyricFontSize,
    everyFrame: Boolean,
) {
    val palette = LocalPalette.current
    val tabActive = LocalTabActive.current
    // 进度只在绘制阶段读：每帧刷新扫色，但整行不重组、不重排（以前 33ms 一次重组，高刷屏上会一格一格跳）
    val progress = remember(line) {
        val initPos = (overridePositionMs ?: clockAnchor?.positionAt(System.currentTimeMillis()) ?: fallbackPositionMs)
        mutableFloatStateOf(LyricsParser.lineProgress(line, initPos, offsetMs))
    }

    LaunchedEffect(line, clockAnchor, overridePositionMs, fallbackPositionMs, offsetMs, tabActive, everyFrame) {
        fun position() = overridePositionMs ?: clockAnchor?.positionAt(System.currentTimeMillis()) ?: fallbackPositionMs
        fun sample() {
            progress.floatValue = LyricsParser.lineProgress(line, position(), offsetMs)
        }
        sample()
        if (overridePositionMs != null || clockAnchor == null || !tabActive || !clockAnchor.isPlaying) {
            return@LaunchedEffect
        }
        while (progress.floatValue < 1f) {
            // 前奏里还没开唱，不用每帧醒来；省电档的匀速扫过和网页一样每秒约 30 次
            val wait = line.startMs - offsetMs - position()
            if (wait > 0L) delay(wait) else if (!everyFrame) delay(33L)
            withFrameNanos { sample() }
        }
    }

    val glowColor = if (palette.isDark) palette.stoneSoft.copy(alpha = 0.95f) else palette.stone
    var sweep by remember { mutableStateOf<Pair<TextLayoutResult, List<SweepRow>>?>(null) }
    Text(
        text = line.text,
        textAlign = align,
        style = TextStyle(
            color = palette.inkBright,
            fontSize = fontSize.activeSp.sp,
            lineHeight = fontSize.lineHeightSp.sp,
            fontWeight = FontWeight.Bold,
        ),
        onTextLayout = { sweep = it to sweepRows(it) },
        modifier = Modifier.drawWithContent {
            val (layout, rows) = sweep ?: return@drawWithContent
            val soft = size.width * 0.045f
            val total = rows.last().total.coerceAtLeast(1f)
            // 没开唱时整句是暗的，唱完时整句是亮的，过渡色不留在两头
            val p = when (val at = progress.floatValue) {
                in 0f..0.001f -> -soft / total
                in 0.999f..1f -> 1f + soft / total
                else -> at
            }
            drawSweep(layout, rows, p, palette.inkBright, glowColor, palette.ink2, behind = soft, ahead = soft)
        },
    )
}

@Composable
private fun BreathingInterludeDots(alpha: Float = 1f) {
    if (!LocalTabActive.current) return
    val palette = LocalPalette.current
    val transition = rememberInfiniteTransition(label = "Interlude")
    // 只拿 State，点的明暗在绘制阶段算，呼吸时不重组
    val pulse = transition.animateFloat(
        initialValue = 0f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "DotsPulse",
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.alpha(alpha),
    ) {
        for (i in 0..2) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .drawBehind {
                        val d = abs(pulse.value - i)
                        val a = (1f - d.coerceAtMost(1f)) * 0.55f + 0.30f
                        drawCircle(color = palette.ink2.copy(alpha = a))
                    },
            )
        }
    }
}

@Composable
private fun PlayPauseOrbButton(
    isPlaying: Boolean,
    isBuffering: Boolean,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val isWaiting = isBuffering && LocalTabActive.current
    // 1:1 对齐 ferry.css:116-183「液态水光环 + 柔光弥散 + 细水波纹 + 图标呼吸」
    // 三个动画只在取流等待时挂上：平时不挂，过渡就不再每帧要帧；值都在绘制阶段读，等待时也不重组
    val waitAnims = if (isWaiting) {
        val transition = rememberInfiniteTransition(label = "PlayRing")
        PlayRingAnims(
            sweepAngle = transition.animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1350, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "RingRot",
            ),
            waterPulse = transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(2200, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "WaterPulse",
            ),
            iconBreathe = transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1000, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "IconBreathe",
            ),
        )
    } else {
        null
    }

    Box(
        modifier = Modifier
            .size(DesignTokens.Layout.controlMainIconDp + DesignTokens.Layout.gutterDp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .iconButton(label, enabled, onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (waitAnims != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val waterPulse = waitAnims.waterPulse.value
                val sweepAngle = waitAnims.sweepAngle.value
                val strokeW = (DesignTokens.Glass.borderWidth * 3.2f).toPx()
                val glowW = (DesignTokens.Glass.borderWidth * 7.5f).toPx()
                val inset = strokeW * 1.4f
                val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
                val cx = size.width / 2f
                val cy = size.height / 2f

                // 1) 细水波脉冲向外扩散（ferry.css .ctl.ctl-main.is-waiting::after）
                val pulseScale = 0.96f + 0.46f * waterPulse
                val pulseAlpha = (0.55f * (1f - waterPulse)).coerceIn(0f, 1f)
                drawCircle(
                    color = palette.teal.copy(alpha = 0.38f * pulseAlpha),
                    radius = (size.minDimension * 0.46f) * pulseScale,
                    center = Offset(cx, cy),
                    style = Stroke(width = DesignTokens.Glass.borderWidth.toPx() * 1.3f),
                )

                // 2 & 3) 绕圆心整体旋转 360° 渐变光弧（sweepGradient 固定在画布坐标系，必须配合 rotate 才会真正流转）
                rotate(degrees = sweepAngle, pivot = Offset(cx, cy)) {
                    // 外层柔和弥散光晕（ferry.css .ctl-halo::after）
                    drawArc(
                        brush = Brush.sweepGradient(
                            0.00f to Color.Transparent,
                            0.42f to Color.Transparent,
                            0.72f to palette.teal.copy(alpha = 0.34f),
                            0.94f to palette.stone.copy(alpha = 0.52f),
                            1.00f to Color.Transparent,
                        ),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = glowW, cap = StrokeCap.Round),
                    )

                    // 主体液态光弧：渐隐长尾 → 冰青 → 琥珀金 → 暖白光头（ferry.css .ctl-halo::before）
                    drawArc(
                        brush = Brush.sweepGradient(
                            0.00f to Color.Transparent,
                            0.35f to Color.Transparent,
                            0.58f to palette.teal.copy(alpha = 0.28f),
                            0.78f to palette.teal.copy(alpha = 0.85f),
                            0.92f to palette.stone,
                            0.97f to palette.stoneSoft,
                            1.00f to Color.Transparent,
                        ),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokeW, cap = StrokeCap.Round),
                    )
                }
            }
        }
        TfVectorIcon(
            icon = if (isPlaying) TfIcon.Pause else TfIcon.Play,
            tint = palette.inkBright,
            size = DesignTokens.Layout.controlMainGlyphDp,
            modifier = Modifier.graphicsLayer {
                val breathe = waitAnims?.iconBreathe?.value
                val iconScale = if (breathe != null) 1f - 0.06f * breathe else 1f
                scaleX = iconScale
                scaleY = iconScale
                alpha = if (breathe != null) 0.82f - 0.34f * breathe else 1f
            },
        )
    }
}

/**
 * 没放歌时浮在水上的主题形象，同网页 `Fish` 的 water：身子往下沉一截，框的底边就是水线，下面是淡淡的倒影。
 * 倒影画在框外，不占地方；跟着换格一起重画，自己不加动画。
 */
@Composable
internal fun BrandOnWater(
    animate: Boolean,
    modifier: Modifier = Modifier,
    description: String = "在本机上听",
) {
    val painter = com.trackferry.nativeapp.core.rememberBrandHeroPainter(animate = animate)
    Spacer(
        modifier
            .semantics { contentDescription = description; role = Role.Image }
            .drawBehind {
                val sunk = size.height * 0.13f
                clipRect(top = 0f, bottom = size.height * 1.5f) {
                    withTransform({ scale(1f, -1f, Offset(0f, size.height)) }) {
                        translate(top = sunk) { with(painter) { draw(size, alpha = 0.2f) } }
                    }
                    translate(top = sunk) { with(painter) { draw(size) } }
                }
            },
    )
}

/** 报告封面底边在屏幕里的位置；[height] 是封面本身的高，倒影不算。离开这个布局时收回。 */
@Composable
private fun Modifier.raftBottom(report: (Float?) -> Unit, height: Dp? = null): Modifier {
    val latest by rememberUpdatedState(report)
    val px = with(LocalDensity.current) { height?.toPx() }
    DisposableEffect(Unit) { onDispose { latest(null) } }
    return onGloballyPositioned { latest(it.positionInRoot().y + (px ?: it.size.height.toFloat())) }
}

private const val DISABLED_ALPHA = 0.5f

/** 播放键一排的按钮：读屏名称、按不动时变暗。 */
private fun Modifier.deckButton(label: String, enabled: Boolean = true, onClick: () -> Unit): Modifier = this
    .alpha(if (enabled) 1f else DISABLED_ALPHA)
    .clip(CircleShape)
    .iconButton(label, enabled, onClick)

private class PlayRingAnims(
    val sweepAngle: State<Float>,
    val waterPulse: State<Float>,
    val iconBreathe: State<Float>,
)

@Composable
internal fun MiniWaveBars(isPlaying: Boolean, tint: Color) {
    // 暂停时不挂动画，过渡就停帧；播放时值只在下面的 Canvas 里读
    val bars = if (isPlaying && LocalTabActive.current) {
        val transition = rememberInfiniteTransition(label = "MiniWave")
        listOf(
            transition.animateFloat(
                initialValue = 0.35f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(460), RepeatMode.Reverse),
                label = "w1",
            ),
            transition.animateFloat(
                initialValue = 0.85f,
                targetValue = 0.25f,
                animationSpec = infiniteRepeatable(tween(580), RepeatMode.Reverse),
                label = "w2",
            ),
            transition.animateFloat(
                initialValue = 0.45f,
                targetValue = 0.95f,
                animationSpec = infiniteRepeatable(tween(510), RepeatMode.Reverse),
                label = "w3",
            ),
        )
    } else {
        null
    }
    Canvas(modifier = Modifier.size(width = 14.dp, height = 13.dp)) {
        val heights = bars?.map { it.value } ?: listOf(0.85f, 0.45f, 0.30f)
        val bw = 2.2.dp.toPx()
        val gap = 2.4.dp.toPx()
        heights.forEachIndexed { i, f ->
            val h = size.height * f
            val x = i * (bw + gap)
            drawLine(
                color = tint,
                start = Offset(x + bw / 2f, size.height),
                end = Offset(x + bw / 2f, size.height - h),
                strokeWidth = bw,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun DeckFootIconButton(
    icon: TfIcon,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .semantics { contentDescription = label }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        TfVectorIcon(
            icon = icon,
            tint = if (active) palette.stone else palette.ink2,
            size = DesignTokens.Layout.chipRadiusDp,
            strokeWidthDp = 1.65.dp,
        )
    }
}

/**
 * 底栏热评开关按钮（对齐 `comments.css:39 .foot-talk.on`）：
 * - 有热评且开启时图标激活高亮 + 轻柔圆形底；
 * - 单击切换热评气泡显示/隐藏，长按总能打开抽屉，读取失败时点击重试。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeckFootCommentButton(
    active: Boolean,
    talk: TalkUiState,
    onRetry: () -> Unit,
    onEmpty: (String) -> Unit,
    onToggleBubbles: () -> Unit,
    onOpenComments: () -> Unit,
) {
    val palette = LocalPalette.current
    val ready = talk.status == TalkLoadStatus.Ready && talk.items.isNotEmpty()
    val loading = talk.status == TalkLoadStatus.Loading
    val failed = talk.status == TalkLoadStatus.Failed
    val label = when {
        loading -> "热评加载中"
        failed -> "热评没取到，点一下再试"
        !ready -> if (talk.off) "热评已在设置中关闭" else "这首歌暂无热评"
        active -> "收起热评气泡"
        else -> "飘出热评气泡"
    }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (active) palette.ink.copy(alpha = 0.12f) else Color.Transparent)
            .alpha(if (ready || failed) 1f else 0.45f)
            .semantics { contentDescription = label }
            .combinedClickable(
                role = Role.Button,
                onClick = {
                    when {
                        loading -> Unit
                        ready -> onToggleBubbles()
                        failed -> onRetry()
                        else -> onEmpty(label)
                    }
                },
                onLongClick = onOpenComments,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) PlaybackSpinner() else TfVectorIcon(
            icon = TfIcon.Comment,
            tint = if (active) palette.ink else palette.ink2,
            size = DesignTokens.Layout.chipRadiusDp,
            strokeWidthDp = 1.65.dp,
        )
    }
}

/**
 * `.deck-foot` 最右侧「点歌记录」时钟回溯图标（严格对齐 PWA 截图右下角图标）。
 */
@Composable
private fun DeckFootHistoryButton(
    label: String,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .semantics { contentDescription = label }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        SvgPathIcon(
            "M12 7.5V12l3 2M4.6 9.5A8 8 0 1 1 4 12M4 5.5v4.2h4.2",
            tint = palette.ink2,
            size = DesignTokens.Layout.chipRadiusDp,
        )
    }
}
