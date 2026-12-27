package com.trackferry.nativeapp.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.trackferry.nativeapp.MainActivity
import com.trackferry.nativeapp.data.libraryNumber
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.GlassBottomSheet
import com.trackferry.nativeapp.design.LiquidGlassSurface
import com.trackferry.nativeapp.design.LocalHazeState
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.LocalSheetHazeState
import com.trackferry.nativeapp.design.SvgPathIcon
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.model.CommentItem
import com.trackferry.nativeapp.model.TalkLoadStatus
import com.trackferry.nativeapp.model.TalkUiState
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.network.MvPoolResult
import com.trackferry.nativeapp.player.MvController
import com.trackferry.nativeapp.player.MvItem
import com.trackferry.nativeapp.player.MvManagePolicy
import com.trackferry.nativeapp.player.MvOrientationPolicy
import com.trackferry.nativeapp.player.MvPhase
import com.trackferry.nativeapp.player.MvPipPolicy
import com.trackferry.nativeapp.player.MvRules
import com.trackferry.nativeapp.player.MvShow
import com.trackferry.nativeapp.stage.CoverArtwork
import com.trackferry.nativeapp.stage.FishProgressBar
import com.trackferry.nativeapp.stage.LocalCoverAuthToken
import com.trackferry.nativeapp.stage.formatDuration
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SWAP_PATH = "M4 8h13M14 5l3 3-3 3M20 16H7M10 13l-3 3 3 3"
private const val BACK_TEN_PATH = "M4.4 4.8v3.9h3.9M4.8 8.7A8.3 8.3 0 1 1 3.7 13"
private const val AHEAD_TEN_PATH = "M19.6 4.8v3.9h-3.9M19.2 8.7A8.3 8.3 0 1 0 20.3 13"
private const val FILL_PATH = "M4 9V4h5M20 15v5h-5M15 4h5v5M9 20H4v-5"
private const val UNFILL_PATH = "M9 4v5H4M15 20v-5h5M20 9h-5V4M4 15h5v5"
private const val CROP_PATH = "M4 6.5v11M20 6.5v11M7.5 12h9M10 9.5L7.5 12l2.5 2.5M14 9.5l2.5 2.5-2.5 2.5"
private const val FIT_PATH = "M3.5 6.5h17v11h-17zM7.5 6.5v11M16.5 6.5v11"
private const val PIP_PATH = "M4 5.5h16v13H4zM12 12h5.5v4H12z"
private const val TURN_PATH = "M3.5 11.5h17v8.5h-17zM6.5 8A7 7 0 0 1 17 5.2M17.6 2.4v3h-3"
private const val STAND_PATH = "M4.5 3.5H13v17H4.5zM16.5 6.5A7 7 0 0 1 18.8 17M21.4 17.3h-3v-3"

private const val TEN_MS = 10_000L
private const val REST_MS = 3_000L
private const val MV_TIP_MS = 2_200L
internal const val MV_DOUBLE_TAP_MS = 300L
internal const val MV_HOP_SHOW_MS = 750L
private const val MV_FADE_MS = 350
private const val MV_WATER_STEP_MS = 66L

private fun animated() = ValueAnimator.areAnimatorsEnabled()

/** 仅用于测试/离线渲染注入模拟视频帧与安全区，生产环境均为 null。 */
internal val LocalMvPreviewFrame = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }
internal val LocalMvPreviewAmbient = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }
internal val LocalMvPreviewSampledFrame = staticCompositionLocalOf<ImageBitmap?> { null }
internal val LocalMvSafeInsetsOverride = staticCompositionLocalOf<PaddingValues?> { null }
internal val LocalMvMotionOverride = staticCompositionLocalOf<Boolean?> { null }
internal val LocalMvPipAvailableOverride = staticCompositionLocalOf<Boolean?> { null }

internal data class MvHopState(val dir: Int, val seconds: Int, val seq: Long)

/** 双击左右半边退进 10 秒：300 毫秒内算双击，同侧连点累加。 */
internal class MvTapTracker {
    private var lastAtMs: Long = Long.MIN_VALUE / 4
    private var lastDir: Int = 0
    private var seq: Long = 0L

    fun onTap(nowMs: Long, dir: Int, currentHop: MvHopState?, canSeek: Boolean): MvHopState? {
        val isDouble = canSeek && (nowMs - lastAtMs) < MV_DOUBLE_TAP_MS && lastDir == dir
        lastAtMs = nowMs
        lastDir = dir
        if (!isDouble) return null
        val totalSeconds = if (currentHop != null && currentHop.dir == dir) currentHop.seconds + 10 else 10
        return MvHopState(dir = dir, seconds = totalSeconds, seq = ++seq)
    }

    fun reset() {
        lastAtMs = Long.MIN_VALUE / 4
        lastDir = 0
    }
}

/** 横划调进度换算：划满一屏 2 分钟，短于 2 分钟的就是整首。 */
internal fun mvSwipeSeekTargetMs(
    fromMs: Long,
    deltaXPx: Float,
    widthPx: Float,
    totalMs: Long,
): Long {
    if (totalMs <= 0L || widthPx <= 0f) return fromMs.coerceAtLeast(0L)
    val spanMs = minOf(totalMs, 120_000L)
    val deltaMs = (deltaXPx / widthPx * spanMs).roundToLong()
    return (fromMs + deltaMs).coerceIn(0L, totalMs)
}

/** 计算手机竖屏画面尺寸：最高占屏高 56%，小屏放不下时优先保进度条和主按钮、缩画面高度。 */
internal fun mvPortraitFrameSize(
    totalWidthPx: Int,
    totalHeightPx: Int,
    topBarHeightPx: Int,
    minDeckHeightPx: Int,
    ratio: Float,
    playingMode: Boolean,
): IntSize {
    val w = totalWidthPx.coerceAtLeast(1)
    val h = totalHeightPx.coerceAtLeast(1)
    val safeRatio = if (ratio > 0.1f) ratio else 16f / 9f
    val minVideoH = (h * 0.22f).roundToInt().coerceAtLeast(1)
    val room = (h - topBarHeightPx - minDeckHeightPx).coerceAtLeast(minVideoH)
    if (!playingMode) {
        val desired = maxOf((w * 0.5625f).roundToInt(), (h * 0.30f).roundToInt())
        return IntSize(w, minOf(desired, room).coerceAtLeast(1))
    }
    val cap56 = (h * 0.56f).roundToInt()
    val maxH = minOf(cap56, room).coerceAtLeast(1)
    val naturalH = (w / safeRatio).roundToInt().coerceAtLeast(1)
    return if (naturalH <= maxH) {
        IntSize(w, naturalH)
    } else {
        val fw = minOf(w, (maxH * safeRatio).roundToInt()).coerceAtLeast(1)
        IntSize(fw, maxH)
    }
}

private data class ReadingComments(val at: String?)

/** 看 MV 的整页，盖在所有页面上面；没在看时什么都不画（管理员从歌曲菜单打开改配抽屉时单独显示抽屉）。 */
@Composable
internal fun MvHostLayer(
    mv: MvController,
    showComments: Boolean = true,
    onToggleComments: () -> Unit = {},
    onRetryComments: (Track) -> Unit = {},
    commentsFor: @Composable (Track) -> List<CommentItem> = { emptyList() },
    talkStateFor: (@Composable (Track) -> TalkUiState)? = null,
    trackOnlineKeyFor: (Track) -> String? = { t ->
        if (t.id.toLongOrNull() == null) t.id.removePrefix("online:") else null
    },
    canManageTrack: (Track) -> Boolean = { false },
    pickerTrack: Track? = null,
    onOpenPicker: ((Track) -> Unit)? = null,
    onClosePicker: (() -> Unit)? = null,
    onPickerToast: (String) -> Unit = {},
    fitCover: Boolean = true,
    onFitCoverChange: (Boolean) -> Unit = {},
    inPictureInPicture: Boolean = false,
    onEnterPictureInPicture: ((aspectRatio: Float, sourceRect: Rect?) -> Boolean)? = null,
    onUpdatePictureInPictureRatio: ((aspectRatio: Float) -> Unit)? = null,
) {
    val show by mv.show.collectAsState()
    val context = LocalContext.current
    DisposableEffect(mv) {
        onDispose { if (context.findActivity()?.isChangingConfigurations != true) mv.abandon() }
    }
    var last by remember { mutableStateOf<MvShow?>(null) }
    show?.let { last = it }
    var internalPickerTrack by remember { mutableStateOf<Track?>(null) }
    val activePickerTrack = pickerTrack ?: internalPickerTrack
    val openPicker: (Track) -> Unit = { t ->
        if (onOpenPicker != null) onOpenPicker(t) else internalPickerTrack = t
    }
    val closePicker: () -> Unit = {
        internalPickerTrack = null
        onClosePicker?.invoke()
    }
    val motionOverride = LocalMvMotionOverride.current
    val move = remember(show == null, motionOverride) { motionOverride ?: animated() }
    AnimatedVisibility(
        visible = show != null,
        enter = if (move) fadeIn(tween(240)) + scaleIn(tween(360), initialScale = 0.96f) else EnterTransition.None,
        exit = if (move && !inPictureInPicture) fadeOut(tween(200)) else ExitTransition.None,
    ) {
        // 关掉时播放器已经放开，淡出那一下只画封面
        val s = show ?: last?.copy(seen = false, playing = false) ?: return@AnimatedVisibility
        val talkState = if (talkStateFor != null) {
            talkStateFor(s.track)
        } else {
            val list = commentsFor(s.track)
            if (list.isNotEmpty()) {
                TalkUiState(TalkLoadStatus.Ready, list, off = false, total = list.size.toLong())
            } else {
                TalkUiState(TalkLoadStatus.Empty)
            }
        }
        CompositionLocalProvider(LocalHazeState provides null, LocalSheetHazeState provides null) {
            MvScreen(
                mv = mv,
                s = s,
                leaving = show == null,
                talkState = talkState,
                showComments = showComments,
                onToggleComments = onToggleComments,
                onRetryComments = { onRetryComments(s.track) },
                onlineKey = trackOnlineKeyFor(s.track),
                canManageCurrent = canManageTrack(s.track),
                picking = activePickerTrack != null,
                onOpenPicker = { openPicker(s.track) },
                fitCover = fitCover,
                onFitCoverChange = onFitCoverChange,
                inPictureInPicture = inPictureInPicture,
                onEnterPictureInPicture = onEnterPictureInPicture,
                onUpdatePictureInPictureRatio = onUpdatePictureInPictureRatio,
            )
        }
    }

    if (inPictureInPicture && show == null) {
        // 小窗正在收起回后台的过渡帧盖住主界面，避免闪出缩小后的主页
        Box(Modifier.fillMaxSize().background(Color.Black))
    }

    activePickerTrack?.let { targetTrack ->
        CompositionLocalProvider(LocalHazeState provides null, LocalSheetHazeState provides null) {
            MvPickerSheet(
                mv = mv,
                track = targetTrack,
                onDismiss = closePicker,
                onSaved = { msg ->
                    closePicker()
                    if (msg.isNotBlank()) onPickerToast(msg)
                },
            )
        }
    }
}

@Composable
private fun MvScreen(
    mv: MvController,
    s: MvShow,
    leaving: Boolean,
    talkState: TalkUiState,
    showComments: Boolean,
    onToggleComments: () -> Unit,
    onRetryComments: () -> Unit,
    onlineKey: String?,
    canManageCurrent: Boolean,
    picking: Boolean,
    onOpenPicker: () -> Unit,
    fitCover: Boolean,
    onFitCoverChange: (Boolean) -> Unit,
    inPictureInPicture: Boolean,
    onEnterPictureInPicture: ((aspectRatio: Float, sourceRect: Rect?) -> Boolean)?,
    onUpdatePictureInPictureRatio: ((aspectRatio: Float) -> Unit)?,
) {
    val view = LocalView.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val focus = LocalFocusManager.current
    val pagePalette = LocalPalette.current
    val scope = rememberCoroutineScope()
    val motionEnabled = LocalMvMotionOverride.current ?: animated()

    val safeInsets = LocalMvSafeInsetsOverride.current ?: WindowInsets.safeDrawing.asPaddingValues()
    val safeTop = safeInsets.calculateTopPadding()
    val safeBottom = safeInsets.calculateBottomPadding()
    val safeStart = safeInsets.calculateStartPadding(layoutDirection)
    val safeEnd = safeInsets.calculateEndPadding(layoutDirection)

    var lockedWide by rememberSaveable { mutableStateOf(false) }
    var forcedPortrait by rememberSaveable { mutableStateOf(false) }
    var immersive by rememberSaveable { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf<ReadingComments?>(null) }
    var commentLit by remember { mutableStateOf(false) }
    var dismissLitSignal by remember { mutableIntStateOf(0) }
    var tipText by remember { mutableStateOf<String?>(null) }
    var tipSeq by remember { mutableIntStateOf(0) }
    var frameSourceRect by remember { mutableStateOf<Rect?>(null) }

    val item = s.item
    val knownRatio = when {
        s.ratio > 0f -> s.ratio
        item != null && item.width > 0 && item.height > 0 -> item.width.toFloat() / item.height
        else -> null
    }
    val ratio = knownRatio ?: (16f / 9f)
    val tall = ratio <= 1f
    val on = s.phase == MvPhase.ON || s.phase == MvPhase.OPENING || s.phase == MvPhase.HUSHING
    val comments = talkState.items
    val hasComments = talkState.status == TalkLoadStatus.Ready && comments.isNotEmpty()
    val commentTotal = talkState.total.takeIf { it > 0L } ?: comments.size.toLong()
    val showFloatingComments = on && s.seen && hasComments && showComments && !leaving && !inPictureInPicture

    val activity = remember(context) { context.findActivity() }
    val origOrientation = remember(activity) {
        activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    val pipOverride = LocalMvPipAvailableOverride.current
    val canPip = pipOverride ?: (
        onEnterPictureInPicture != null || (activity as? MainActivity)?.canEnterPictureInPicture() == true
    )

    var fitPref by remember(fitCover) { mutableStateOf(fitCover) }
    var fitOver by remember(item?.id) { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(Unit) { focus.clearFocus() }
    LaunchedEffect(leaving) {
        if (leaving) {
            lockedWide = false
            forcedPortrait = false
            immersive = false
        }
    }
    LaunchedEffect(tipSeq) {
        if (tipSeq <= 0) return@LaunchedEffect
        delay(MV_TIP_MS)
        tipText = null
    }
    // 未拿到尺寸先进入小窗时，解码就绪或切视频拿到真实尺寸后立刻更新小窗比例
    LaunchedEffect(inPictureInPicture, knownRatio) {
        val real = knownRatio ?: return@LaunchedEffect
        if (!inPictureInPicture) return@LaunchedEffect
        onUpdatePictureInPictureRatio?.invoke(real)
            ?: (activity as? MainActivity)?.updateMvPictureInPictureAspectRatio(real)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val rootWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val rootHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val areaWidthDp = with(density) { rootWidthPx.toDp().value }
        val areaHeightDp = with(density) { rootHeightPx.toDp().value }
        val physicallyWide = areaWidthDp > areaHeightDp && areaWidthDp > 0f
        val wide = lockedWide || physicallyWide || areaWidthDp > 1100f
        val shortWide = wide && areaHeightDp in 1f..480f
        val phoneWide = wide && areaWidthDp > areaHeightDp && areaHeightDp <= 520f
        val canAutoCrop = MvRules.autoCropMV(ratio, areaWidthDp / maxOf(1f, areaHeightDp))
        val cropped = !inPictureInPicture && phoneWide && (fitOver ?: (canAutoCrop && fitPref))
        val palette = if (wide || inPictureInPicture) DesignTokens.NightPalette else pagePalette

        // 手机横屏/竖屏切换时复位展开状态（浮层隐藏或卸载由浮层自身的 onLitChanged(false) 复位）
        LaunchedEffect(wide) {
            commentLit = false
            dismissLitSignal++
        }

        val exitLockedWide = {
            if (MvOrientationPolicy.shouldLockPortraitAfterExit(lockedWide, tall, areaWidthDp, areaHeightDp)) {
                forcedPortrait = true
            }
            lockedWide = false
        }

        BackHandler(enabled = !leaving && !picking && !inPictureInPicture) {
            when {
                reading != null -> reading = null
                more -> more = false
                commentLit -> dismissLitSignal++
                lockedWide -> exitLockedWide()
                immersive -> immersive = false
                else -> mv.close()
            }
        }

        DisposableEffect(s.playing) {
            view.keepScreenOn = s.playing
            onDispose { view.keepScreenOn = false }
        }

        val pageDark by rememberUpdatedState(pagePalette.isDark)
        val barsLight = if (leaving) !pagePalette.isDark else !palette.isDark
        SideEffect {
            val bars = activity?.window?.let { WindowInsetsControllerCompat(it, view) } ?: return@SideEffect
            bars.isAppearanceLightStatusBars = barsLight
            bars.isAppearanceLightNavigationBars = barsLight
        }
        DisposableEffect(activity) {
            onDispose {
                if (activity != null && !activity.isChangingConfigurations) {
                    activity.requestedOrientation = origOrientation
                    val bars = WindowCompat.getInsetsController(activity.window, view)
                    bars.show(WindowInsetsCompat.Type.systemBars())
                    bars.isAppearanceLightStatusBars = !pageDark
                    bars.isAppearanceLightNavigationBars = !pageDark
                }
            }
        }
        DisposableEffect(activity, lockedWide, forcedPortrait, immersive, tall, leaving, inPictureInPicture) {
            if (activity == null || inPictureInPicture) return@DisposableEffect onDispose {}
            val bars = WindowCompat.getInsetsController(activity.window, view)
            if (lockedWide || !activity.isChangingConfigurations) {
                activity.requestedOrientation = MvOrientationPolicy.targetOrientation(
                    origOrientation = origOrientation,
                    lockedWide = lockedWide,
                    forcedPortrait = forcedPortrait,
                    tallVideo = tall,
                    leaving = leaving,
                )
            }
            if (!leaving && (lockedWide || immersive)) {
                bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                bars.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                bars.show(WindowInsetsCompat.Type.systemBars())
            }
            onDispose {}
        }

        // 3 秒不动自动收起：横屏淡出顶部与底部控件，竖屏控件不淡出
        var touched by remember { mutableIntStateOf(0) }
        var idle by remember { mutableStateOf(false) }
        var scrubbing by remember { mutableStateOf(false) }
        var aimMs by remember { mutableStateOf<Long?>(null) }
        var hop by remember { mutableStateOf<MvHopState?>(null) }
        val covered = more || reading != null || commentLit || picking || inPictureInPicture
        val spoken = remember(touched) {
            (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.isTouchExplorationEnabled == true
        }
        LaunchedEffect(touched, s.playing, covered, scrubbing, aimMs != null, wide) {
            idle = false
            if (!scrubbing && aimMs == null && !covered) {
                delay(REST_MS)
                idle = true
            }
        }
        LaunchedEffect(hop?.seq) {
            if (hop == null) return@LaunchedEffect
            delay(MV_HOP_SHOW_MS)
            hop = null
        }

        val controlsCanHide = s.playing && s.seen && s.phase == MvPhase.ON && !covered && !spoken && !leaving && !scrubbing && aimMs == null
        val wideHidden = wide && idle && controlsCanHide
        val wideFade by animateFloatAsState(
            targetValue = if (wideHidden) 0f else 1f,
            animationSpec = if (motionEnabled) tween(MV_FADE_MS) else snap(),
            label = "MvWideControls",
        )
        val wideDeckShiftPx by animateFloatAsState(
            targetValue = if (wideHidden) with(density) { DesignTokens.Layout.space2xlDp.toPx() } else 0f,
            animationSpec = if (motionEnabled) tween(MV_FADE_MS) else snap(),
            label = "MvWideDeckShift",
        )

        // 低分辨率实时画面采样，供倒影和周边氛围色自然延伸（API 26+ 真机，模拟器/Robolectric 静默回退到封面）
        val previewSampledFrame = LocalMvPreviewSampledFrame.current
        var surfaceRef by remember { mutableStateOf<SurfaceView?>(null) }
        var sampledFrame by remember(s.id, item?.id) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(surfaceRef, s.seen, s.playing, on, leaving, inPictureInPicture) {
            val sv = surfaceRef ?: return@LaunchedEffect
            if (!on || !s.seen || leaving || inPictureInPicture || Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
                return@LaunchedEffect
            }
            val handler = Handler(Looper.getMainLooper())
            while (true) {
                captureLowResSurface(sv, handler) { bmp -> sampledFrame = bmp }
                if (!s.playing) break
                delay(if (motionEnabled) 450L else 1_200L)
                withFrameNanos { }
            }
        }
        val activeSampledFrame = previewSampledFrame ?: sampledFrame

        val act = { f: () -> Unit -> { touched++; f() } }
        val showTip: (String) -> Unit = { msg ->
            touched++
            tipText = msg
            tipSeq++
        }
        val toggleFit = act {
            val next = !cropped
            if (canAutoCrop) {
                fitPref = next
                onFitCoverChange(next)
                fitOver = null
            } else {
                fitOver = next
            }
        }
        val enterPip = act {
            val entered = onEnterPictureInPicture?.invoke(ratio, frameSourceRect)
                ?: (activity as? MainActivity)?.enterMvPictureInPicture(ratio, frameSourceRect)
                ?: false
            if (!entered) showTip("当前系统不支持小窗播放")
        }

        // 竖屏下滑关闭（横屏、全屏和小窗不响应，免得拉系统栏误关）
        val pulled = remember { Animatable(0f) }
        val enoughPull = with(density) { DesignTokens.Layout.auroraPanelDp.toPx() }
        LaunchedEffect(wide, inPictureInPicture) { if (wide || inPictureInPicture) pulled.snapTo(0f) }
        fun settlePull() {
            scope.launch { if (motionEnabled) pulled.animateTo(0f) else pulled.snapTo(0f) }
        }

        // 画面手势：单击显隐、双击左右 300ms 退进 10 秒累加、横划调进度、竖屏向下拉关
        val tapTracker = remember { MvTapTracker() }
        var pendingSingleTap by remember { mutableStateOf<Job?>(null) }
        val latestOn by rememberUpdatedState(on)
        val latestPhase by rememberUpdatedState(s.phase)
        val latestIdle by rememberUpdatedState(idle)
        val latestWide by rememberUpdatedState(wide)
        val latestCanHide by rememberUpdatedState(controlsCanHide)
        val latestItem by rememberUpdatedState(item)
        val latestCommentLit by rememberUpdatedState(commentLit)

        val stageGestureModifier = Modifier.pointerInput(mv) {
            val touchSlopPx = viewConfiguration.touchSlop.coerceAtLeast(with(density) { DesignTokens.Layout.space2xlDp.toPx() })
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (latestCommentLit) {
                    dismissLitSignal++
                    return@awaitEachGesture
                }
                val startPos = down.position
                val stageW = size.width.toFloat().coerceAtLeast(1f)
                val totalMs = mv.clock.value.totalMs.takeIf { it > 0L } ?: latestItem?.durationMs ?: 0L
                val fromMs = mv.clock.value.atMs
                var mode = 0 // 0=待定 1=横划进度 2=竖屏下滑关闭
                var latestAim = fromMs
                var dragged = false
                var settled = false

                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            settled = true
                            if (mode == 1) {
                                val commitTarget = latestAim
                                aimMs = null
                                scrubbing = false
                                if (!change.isConsumed) {
                                    mv.seekTo(commitTarget)
                                }
                                touched++
                            } else if (mode == 2) {
                                if (!change.isConsumed && pulled.value > enoughPull) mv.close() else settlePull()
                            } else if (!dragged && !change.isConsumed) {
                                val dir = if (startPos.x < stageW / 2f) -1 else 1
                                val canSeek = latestOn && latestPhase == MvPhase.ON && totalMs > 0L
                                val nextHop = tapTracker.onTap(change.uptimeMillis, dir, hop, canSeek)
                                if (nextHop != null) {
                                    pendingSingleTap?.cancel()
                                    pendingSingleTap = null
                                    hop = nextHop
                                    mv.jump(dir * TEN_MS)
                                } else {
                                    pendingSingleTap?.cancel()
                                    pendingSingleTap = scope.launch {
                                        delay(MV_DOUBLE_TAP_MS)
                                        if (latestIdle) {
                                            touched++
                                        } else if (latestCanHide) {
                                            idle = true
                                        } else {
                                            touched++
                                        }
                                    }
                                }
                            }
                            break
                        }
                        val dx = change.position.x - startPos.x
                        val dy = change.position.y - startPos.y
                        if (mode == 0) {
                            if (abs(dx) >= touchSlopPx && abs(dx) > abs(dy) && latestOn && totalMs > 0L) {
                                mode = 1
                                dragged = true
                                pendingSingleTap?.cancel()
                                tapTracker.reset()
                                scrubbing = true
                                touched++
                            } else if (!latestWide && dy >= touchSlopPx && dy > abs(dx)) {
                                mode = 2
                                dragged = true
                                pendingSingleTap?.cancel()
                                tapTracker.reset()
                            } else if (abs(dx) >= touchSlopPx || abs(dy) >= touchSlopPx) {
                                // 横屏里纵向滑动等系统手势不应被当成单击
                                dragged = true
                                pendingSingleTap?.cancel()
                                tapTracker.reset()
                            }
                        }
                        if (mode == 1) {
                            change.consume()
                            latestAim = mvSwipeSeekTargetMs(fromMs, dx, stageW, totalMs)
                            aimMs = latestAim
                        } else if (mode == 2) {
                            change.consume()
                            scope.launch { pulled.snapTo(dy.coerceAtLeast(0f)) }
                        }
                    }
                } finally {
                    if (!settled) {
                        if (mode == 1) {
                            aimMs = null
                            scrubbing = false
                            touched++
                        } else if (mode == 2) {
                            settlePull()
                        }
                    }
                }
            }
        }

        val loading = on && (s.waiting && s.playing || s.phase == MvPhase.OPENING || s.phase == MvPhase.HUSHING || s.phase == MvPhase.ON && s.playing && !s.seen)
        val showSwap = MvManagePolicy.showPlayerSwap(s.items.size, canManageCurrent)
        val swapLabel = if (s.items.size > 1) "换一个" else "更换 MV"
        val onSwapClick = act {
            if (s.items.size > 1) more = true else onOpenPicker()
        }
        val portraitHasCapsule = on || showSwap
        val portraitMetrics = portraitDeckMetrics(
            hasCapsule = portraitHasCapsule,
            safeBottom = safeBottom,
            screenHeightDp = areaHeightDp,
            density = density,
        )
        val portraitFrameNarrow = !wide && !inPictureInPicture && run {
            val topPx = with(density) { (safeTop + DesignTokens.Layout.nowBarHeightDp).roundToPx() }
            val minDeckPx = with(density) { portraitMetrics.minDeckHeight(on).roundToPx() }
            mvPortraitFrameSize(
                totalWidthPx = rootWidthPx.roundToInt(),
                totalHeightPx = rootHeightPx.roundToInt(),
                topBarHeightPx = topPx,
                minDeckHeightPx = minDeckPx,
                ratio = ratio,
                playingMode = on,
            ).width < rootWidthPx.roundToInt()
        }
        val wideGrowLabel = when {
            lockedWide && !tall -> "退出横屏"
            lockedWide || immersive -> "退出全屏"
            else -> "全屏"
        }
        val wideGrowIcon = when {
            lockedWide && !tall -> STAND_PATH
            lockedWide || immersive -> UNFILL_PATH
            else -> FILL_PATH
        }
        val onWideGrowClick: () -> Unit = {
            touched++
            when {
                lockedWide -> exitLockedWide()
                immersive -> immersive = false
                else -> immersive = true
            }
        }

        CompositionLocalProvider(LocalPalette provides palette) {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag(if (inPictureInPicture) "mv.root.pip" else if (wide) "mv.root.wide" else "mv.root.portrait")
                    .semantics { paneTitle = "《${s.track.title}》的 MV" }
                    .pointerInput(Unit) { detectTapGestures { } } // 底下的页面不接手指
                    .then(
                        if (wide || inPictureInPicture) Modifier else Modifier.pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragEnd = { if (pulled.value > enoughPull) mv.close() else settlePull() },
                                onDragCancel = { settlePull() },
                                onVerticalDrag = { change, by ->
                                    change.consume()
                                    scope.launch { pulled.snapTo((pulled.value + by).coerceAtLeast(0f)) }
                                },
                            )
                        }
                    )
                    .offset { IntOffset(0, pulled.value.roundToInt()) },
            ) {
                // 整屏柔和氛围背景：小窗时纯黑底；竖屏通透延伸，横屏铺在画面两侧
                if (inPictureInPicture) {
                    Box(Modifier.fillMaxSize().background(Color.Black))
                } else {
                    MvBack(track = s.track, wide = wide, on = on && s.seen, sampledFrame = activeSampledFrame)
                }

                MvStageLayout(
                    wide = wide,
                    wideHidden = wideHidden,
                    cropped = cropped,
                    inPip = inPictureInPicture,
                    ratio = ratio,
                    on = on,
                    minPortraitDeckDp = portraitMetrics.minDeckHeight(on),
                ) {
                    // 0a. 竖屏画面上沿向上柔和镜像延伸（对齐网页 .mv-sky，铺在品牌栏与安全区后面）
                    if (!inPictureInPicture && !wide && on && s.seen) {
                        Box(Modifier.layoutId(Slot.Sky)) {
                            MvSkyReflection(
                                track = s.track,
                                sampledFrame = activeSampledFrame,
                                isDark = palette.isDark,
                                featherSides = portraitFrameNarrow,
                            )
                        }
                    }

                    // 0b. 竖屏水面自然倒影（仅播放出画后显示，位于画面正下方、品牌与文字之下）
                    if (!inPictureInPicture && !wide && on && s.seen) {
                        Box(Modifier.layoutId(Slot.Reflection)) {
                            MvWaterReflection(
                                track = s.track,
                                sampledFrame = activeSampledFrame,
                                playing = s.playing && !leaving,
                                motionEnabled = motionEnabled,
                                isDark = palette.isDark,
                                featherSides = portraitFrameNarrow,
                            )
                        }
                    }

                    // 1. 横屏未铺满时画面边缘收黑柔光（画面自带黑边和周边氛围色无硬接缝）
                    if (!inPictureInPicture && wide && !cropped && s.seen && on) {
                        Box(Modifier.layoutId(Slot.FrameGlow)) {
                            MvWideFrameVignette()
                        }
                    }

                    // 2. 唯一画面槽位（横竖切换、铺满切换、进出小窗共用同一节点，绝不重建 SurfaceView、不断声、不重载）
                    Box(
                        Modifier
                            .layoutId(Slot.Frame)
                            .clipToBounds()
                            .onGloballyPositioned { coords ->
                                val b = coords.boundsInWindow()
                                if (b.width > 1f && b.height > 1f) {
                                    frameSourceRect = Rect(
                                        b.left.roundToInt(),
                                        b.top.roundToInt(),
                                        b.right.roundToInt(),
                                        b.bottom.roundToInt(),
                                    )
                                }
                            }
                            .testTag("mv.frame"),
                    ) {
                        MvFrame(
                            mv = mv,
                            s = s,
                            on = on,
                            wide = wide || inPictureInPicture,
                            ratio = ratio,
                            cropped = cropped,
                            loading = loading && !inPictureInPicture,
                            onSurface = { surfaceRef = it },
                        )
                        if (MvPipPolicy.showFailureHint(inPictureInPicture, s.phase)) {
                            val hint = MvPipPolicy.hintText(s.phase, s.far).orEmpty()
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = DesignTokens.Layout.spaceXlDp)
                                    .testTag("mv.pip.hint"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = hint,
                                    color = Color.White.copy(alpha = 0.88f),
                                    fontSize = DesignTokens.TypeSize.caption,
                                    lineHeight = DesignTokens.TypeSize.captionLineHeight,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    if (!inPictureInPicture) {
                        // 3. 画面手势接收层（横屏铺满、竖屏覆在画面上）
                        Box(Modifier.layoutId(Slot.Touch).then(stageGestureModifier))

                        // 4. 画面叠加提示（居中播放键、双击退进水波、横划目标时间）
                        Box(Modifier.layoutId(Slot.StageOverlay)) {
                            if (s.phase == MvPhase.ON && !s.playing && !s.waiting && !leaving && aimMs == null && !covered) {
                                Box(
                                    Modifier
                                        .align(Alignment.Center)
                                        .size(DesignTokens.Layout.playerCoverDp)
                                        .clip(CircleShape)
                                        .background(DesignTokens.NightPalette.bg.copy(alpha = 0.56f))
                                        .clickable(role = Role.Button, onClick = act { mv.toggle() })
                                        .clearAndSetSemantics { },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TfVectorIcon(
                                        icon = TfIcon.Play,
                                        tint = Color.White,
                                        size = DesignTokens.Layout.folderGlyphLargeDp,
                                        modifier = Modifier.offset(x = DesignTokens.Layout.space2xsDp),
                                    )
                                }
                            }

                            hop?.let { h ->
                                MvHopOverlay(hop = h, motionEnabled = motionEnabled)
                            }

                            aimMs?.let { target ->
                                val total = mv.clock.value.totalMs.takeIf { it > 0L } ?: item?.durationMs ?: 0L
                                Box(
                                    Modifier
                                        .align(Alignment.Center)
                                        .clip(RoundedCornerShape(DesignTokens.Layout.folderEmptyPadDp))
                                        .background(DesignTokens.NightPalette.bg.copy(alpha = 0.68f))
                                        .padding(
                                            horizontal = DesignTokens.Layout.folderTreeToggleDp,
                                            vertical = DesignTokens.Layout.spaceMdDp,
                                        )
                                        .testTag("mv.aim"),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = formatDuration(target),
                                            color = Color.White,
                                            fontSize = DesignTokens.TypeSize.lyricActive,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        if (total > 0L) {
                                            Text(
                                                text = " / ${formatDuration(total)}",
                                                color = Color.White.copy(alpha = 0.72f),
                                                fontSize = DesignTokens.TypeSize.body,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // 5. 横屏顶部热评弹幕层
                        if (wide && showFloatingComments) {
                            Box(Modifier.layoutId(Slot.Drift)) {
                                MvDriftOverlay(
                                    trackKey = "${s.id}:${s.track.id}",
                                    comments = comments,
                                    totalCount = commentTotal,
                                    paused = !s.playing || more || reading != null || picking,
                                    controlsHidden = wideHidden,
                                    topSafeDp = safeTop,
                                    startSafeDp = safeStart,
                                    endSafeDp = safeEnd,
                                    onOpenAllComments = { at -> reading = ReadingComments(at) },
                                    onLitChanged = { commentLit = it },
                                    reducedMotion = !motionEnabled,
                                    dismissSignal = dismissLitSignal,
                                )
                            }
                        }

                        // 6. 横屏顶部与底部柔和渐暗遮罩（无框、无卡片、无描边）
                        if (wide) {
                            Box(
                                Modifier
                                    .layoutId(Slot.WideScrim)
                                    .fillMaxSize()
                                    .graphicsLayer { alpha = wideFade },
                            ) {
                                val topScrimH = if (shortWide) {
                                    DesignTokens.Layout.auroraButtonDp // 104dp
                                } else {
                                    DesignTokens.Layout.auroraPanelDp + DesignTokens.Layout.folderTreeToggleDp // 140dp
                                }
                                val botScrimH = if (shortWide) {
                                    DesignTokens.Layout.updateGateRingDp + DesignTokens.Layout.space6xlDp + DesignTokens.Layout.space2xlDp // 190dp
                                } else {
                                    DesignTokens.Layout.folderListMinDp + DesignTokens.Layout.folderSearchHeightDp // 280dp
                                }
                                Box(
                                    Modifier
                                        .align(Alignment.TopCenter)
                                        .fillMaxWidth()
                                        .height(topScrimH + safeTop)
                                        .background(
                                            Brush.verticalGradient(
                                                0.00f to Color.Black.copy(alpha = 0.44f),
                                                0.36f to Color.Black.copy(alpha = 0.32f),
                                                0.70f to Color.Black.copy(alpha = 0.12f),
                                                1.00f to Color.Transparent,
                                            )
                                        ),
                                )
                                Box(
                                    Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .height(botScrimH + safeBottom)
                                        .background(
                                            Brush.verticalGradient(
                                                0.00f to Color.Transparent,
                                                0.20f to Color.Black.copy(alpha = 0.12f),
                                                0.40f to Color.Black.copy(alpha = 0.32f),
                                                0.62f to Color.Black.copy(alpha = 0.56f),
                                                0.82f to Color.Black.copy(alpha = 0.72f),
                                                1.00f to Color.Black.copy(alpha = 0.80f),
                                            )
                                        ),
                                )
                            }
                        }

                        // 7. 顶栏：竖屏为安全区 + 共用品牌栏 + 右端无框关闭键；横屏为左上角无框关闭键
                        Box(
                            Modifier
                                .layoutId(Slot.Top)
                                .fillMaxWidth()
                                .then(if (wide) Modifier.graphicsLayer { alpha = wideFade } else Modifier),
                        ) {
                            if (!wide) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(top = safeTop, start = safeStart, end = safeEnd)
                                        .height(DesignTokens.Layout.nowBarHeightDp)
                                        .testTag("mv.topbar"),
                                ) {
                                    BrandTopBar(modifier = Modifier.align(Alignment.TopStart))
                                    MvIconButton(
                                        label = "关闭 MV",
                                        onClick = act { mv.close() },
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .padding(end = DesignTokens.Layout.folderBarDp)
                                            .testTag("mv.close"),
                                    ) {
                                        TfVectorIcon(
                                            icon = TfIcon.Close,
                                            tint = palette.ink,
                                            size = DesignTokens.Layout.folderTreeToggleDp,
                                        )
                                    }
                                }
                            } else if (wideFade > 0.001f) {
                                val topPad = maxOf(safeTop, if (shortWide) DesignTokens.Layout.spaceXlDp else DesignTokens.Layout.gutterDp)
                                val startPad = maxOf(safeStart, if (shortWide) DesignTokens.Layout.space3xlDp else DesignTokens.Layout.space4xlDp)
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(top = topPad, start = startPad),
                                ) {
                                    MvIconButton(
                                        label = "关闭 MV",
                                        onClick = act { mv.close() },
                                        modifier = Modifier.testTag("mv.close"),
                                    ) {
                                        TfVectorIcon(
                                            icon = TfIcon.Close,
                                            tint = palette.inkBright,
                                            size = DesignTokens.Layout.folderTreeToggleDp,
                                        )
                                    }
                                }
                            }
                        }

                        // 8. 底部操作区：竖屏为歌名+热评气泡+小鱼进度+主控+底部玻璃胶囊；横屏为无框渐暗双行
                        Box(
                            Modifier
                                .layoutId(Slot.Deck)
                                .fillMaxWidth()
                                .then(
                                    if (wide) {
                                        Modifier.graphicsLayer {
                                            alpha = wideFade
                                            translationY = wideDeckShiftPx
                                        }
                                    } else Modifier
                                ),
                            contentAlignment = if (wide) Alignment.BottomCenter else Alignment.TopCenter,
                        ) {
                            if (wide) {
                                if (wideFade > 0.001f) {
                                    MvWideDeck(
                                        mv = mv,
                                        s = s,
                                        on = on,
                                        loading = loading,
                                        short = shortWide,
                                        phoneWide = phoneWide,
                                        cropped = cropped,
                                        screenWidthDp = areaWidthDp,
                                        safeStart = safeStart,
                                        safeEnd = safeEnd,
                                        safeBottom = safeBottom,
                                        talkState = talkState,
                                        showComments = showComments,
                                        showSwap = showSwap,
                                        swapLabel = swapLabel,
                                        canPip = canPip,
                                        aimMs = aimMs,
                                        scrubbing = scrubbing,
                                        growLabel = wideGrowLabel,
                                        growIcon = wideGrowIcon,
                                        onScrubChange = { scrubbing = it },
                                        onAimChange = { aimMs = it },
                                        onToggleComments = act(onToggleComments),
                                        onEmptyComments = showTip,
                                        onRetryComments = act(onRetryComments),
                                        onOpenAllComments = act { reading = ReadingComments(null) },
                                        onSwap = onSwapClick,
                                        onPip = enterPip,
                                        onToggleFit = toggleFit,
                                        onGrow = onWideGrowClick,
                                        act = act,
                                    )
                                }
                            } else {
                                MvPortraitDeck(
                                    mv = mv,
                                    s = s,
                                    on = on,
                                    loading = loading,
                                    tallVideo = tall,
                                    metrics = portraitMetrics,
                                    safeStart = safeStart,
                                    safeEnd = safeEnd,
                                    talkState = talkState,
                                    commentTotal = commentTotal,
                                    showComments = showComments,
                                    showFloatingComments = showFloatingComments,
                                    bubblesPaused = !s.playing || more || reading != null || picking,
                                    commentLit = commentLit,
                                    dismissLitSignal = dismissLitSignal,
                                    hasCapsule = portraitHasCapsule,
                                    showSwap = showSwap,
                                    swapLabel = swapLabel,
                                    canPip = canPip,
                                    aimMs = aimMs,
                                    scrubbing = scrubbing,
                                    motionEnabled = motionEnabled,
                                    onScrubChange = { scrubbing = it },
                                    onAimChange = { aimMs = it },
                                    onToggleComments = act(onToggleComments),
                                    onEmptyComments = showTip,
                                    onRetryComments = act(onRetryComments),
                                    onOpenAllComments = { at -> touched++; reading = ReadingComments(at) },
                                    onLitChanged = { commentLit = it },
                                    onSwap = onSwapClick,
                                    onPip = enterPip,
                                    onGrow = act {
                                        forcedPortrait = false
                                        lockedWide = true
                                    },
                                    act = act,
                                )
                            }
                        }

                        // 9. 横屏放不了/断流/待确认：无外框直接居中在画面中间
                        if (wide && !on) {
                            Box(
                                Modifier
                                    .layoutId(Slot.Say)
                                    .padding(
                                        start = maxOf(safeStart, DesignTokens.Layout.folderEmptyPadDp),
                                        end = maxOf(safeEnd, DesignTokens.Layout.folderEmptyPadDp),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                MvSaid(mv = mv, s = s, centered = true)
                            }
                        }
                    }
                }

                // 原地轻提示条（如「这首歌暂无热评」「热评已在设置中关闭」，对齐网页 .mv-tip）
                if (!inPictureInPicture && !leaving && !tipText.isNullOrBlank()) {
                    val tipBottom = when {
                        !wide -> maxOf(DesignTokens.Layout.spaceXlDp, safeBottom) +
                            DesignTokens.Layout.playerCoverDp - DesignTokens.Layout.space2xsDp
                        shortWide -> maxOf(DesignTokens.Layout.spaceSmDp, safeBottom) +
                            DesignTokens.Layout.auroraButtonDp - DesignTokens.Layout.spaceSmDp
                        else -> maxOf(DesignTokens.Layout.spaceXlDp, safeBottom) +
                            DesignTokens.Layout.auroraPanelDp - DesignTokens.Layout.spaceSmDp
                    }
                    MvTipBanner(
                        text = tipText.orEmpty(),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = tipBottom, start = DesignTokens.Layout.folderTreeToggleDp, end = DesignTokens.Layout.folderTreeToggleDp),
                    )
                }

                // 换一个 MV 抽屉
                GlassBottomSheet(visible = more && !leaving && !inPictureInPicture, title = "换一个 MV", onDismiss = { more = false }) {
                    MvChoices(
                        mv = mv,
                        s = s,
                        canManage = canManageCurrent,
                        onManage = {
                            more = false
                            onOpenPicker()
                        },
                        onDone = { more = false },
                    )
                }

                // 全部热评抽屉（复用播放页 Sheets.kt 的 CommentsSheetContent）
                GlassBottomSheet(
                    visible = reading != null && !leaving && !inPictureInPicture,
                    title = "热评",
                    onDismiss = { reading = null },
                ) {
                    reading?.let { req ->
                        CommentsSheetContent(
                            resetKey = req,
                            trackTitle = s.track.title,
                            trackArtist = s.track.artist,
                            trackOnlineKey = onlineKey,
                            startId = req.at,
                            comments = comments,
                        )
                    }
                }
            }
        }
    }
}

private enum class Slot { Sky, Reflection, FrameGlow, Frame, Touch, StageOverlay, Drift, WideScrim, Top, Deck, Say }

/** 竖屏底部操作区与预留高度共用的唯一一组尺寸，防止竖拍视频时控件伸进安全区。 */
internal data class MvPortraitDeckMetrics(
    val compact: Boolean,
    val titleTopPad: Dp,
    val titleBottomPad: Dp,
    val titleTextHeight: Dp,
    val bubblesBottomPad: Dp,
    val progressHeight: Dp,
    val mainTopPad: Dp,
    val mainButtonSize: Dp,
    val mainBottomGap: Dp,
    val capsuleHeight: Dp,
    val bottomPad: Dp,
) {
    fun minDeckHeight(on: Boolean): Dp {
        val titleBlock = titleTopPad + titleTextHeight + titleBottomPad
        if (!on) {
            return titleBlock +
                DesignTokens.Layout.updateGateRingDp +
                DesignTokens.Layout.spaceSmDp +
                DesignTokens.Layout.space2xlDp +
                capsuleHeight +
                bottomPad
        }
        return titleBlock +
            progressHeight +
            mainTopPad +
            mainButtonSize +
            mainBottomGap +
            capsuleHeight +
            bottomPad
    }
}

internal fun portraitDeckMetrics(
    hasCapsule: Boolean,
    safeBottom: Dp,
    screenHeightDp: Float,
    density: Density,
): MvPortraitDeckMetrics {
    val compact = screenHeightDp in 1f..720f
    val titleTextHeight = with(density) {
        DesignTokens.TypeSize.lyricActiveLineHeight.toDp() + DesignTokens.TypeSize.bodyLineHeight.toDp()
    }
    return MvPortraitDeckMetrics(
        compact = compact,
        titleTopPad = if (compact) DesignTokens.Layout.spaceLgDp else DesignTokens.Layout.space3xlDp,
        titleBottomPad = if (compact) DesignTokens.Layout.spaceSmDp else DesignTokens.Layout.spaceLgDp,
        titleTextHeight = titleTextHeight,
        bubblesBottomPad = if (compact) DesignTokens.Layout.spaceMdDp else DesignTokens.Layout.space2xlDp,
        progressHeight = DesignTokens.Layout.trackCoverSizeDp,
        mainTopPad = 0.dp,
        mainButtonSize = DesignTokens.Layout.announceRowDp,
        mainBottomGap = portraitMainBottomGap(screenHeightDp),
        capsuleHeight = if (hasCapsule) DesignTokens.Layout.dockHeightDp else 0.dp,
        bottomPad = maxOf(DesignTokens.Layout.spaceXlDp, safeBottom),
    )
}

/** 844dp 竖屏上主按钮中心离底约 160dp，小屏（如 640dp）自动收紧底距保完整可见。 */
private fun portraitMainBottomGap(screenHeightDp: Float): Dp {
    if (screenHeightDp <= 0f) return DesignTokens.Layout.space6xlDp
    val ratio = ((screenHeightDp - 640f) / 160f).coerceIn(0f, 1f)
    val base = DesignTokens.Layout.spaceXlDp // 12dp
    val full = DesignTokens.Layout.nowBarHeightDp // 56dp -> 12+62+56+30 = 160dp!
    return base + (full - base) * ratio
}

/**
 * 竖着：顶栏之下画面到边，下面倒影与操作区填满剩余高度。
 * 横着：铺满时画框占满全屏、完整画面时居中，渐暗遮罩、弹幕、顶栏与无框底栏叠在上面。
 * 小窗：仅画面占满小窗。
 * 所有形态共用同一个 Slot.Frame 节点，旋转、铺满切换或进出小窗时 SurfaceView 不重建、不断声。
 */
@Composable
private fun MvStageLayout(
    wide: Boolean,
    wideHidden: Boolean,
    cropped: Boolean,
    inPip: Boolean,
    ratio: Float,
    on: Boolean,
    minPortraitDeckDp: Dp,
    content: @Composable () -> Unit,
) {
    val minDeckPx = with(LocalDensity.current) { minPortraitDeckDp.roundToPx() }
    val glowPadPx = with(LocalDensity.current) { DesignTokens.Layout.trackCoverSizeDp.roundToPx() }
    val skyOverlapPx = with(LocalDensity.current) { DesignTokens.Layout.space2xlDp.roundToPx() }
    val skyBleedPx = with(LocalDensity.current) { DesignTokens.Layout.folderTreeToggleDp.roundToPx() }
    val waterBleedPx = with(LocalDensity.current) { DesignTokens.Layout.space2xlDp.roundToPx() }
    Layout(content = content, modifier = Modifier.fillMaxSize().clipToBounds()) { measurables, c ->
        val w = c.maxWidth
        val h = c.maxHeight
        val loose = Constraints(maxWidth = w, maxHeight = h)
        fun at(slot: Slot) = measurables.firstOrNull { it.layoutId == slot }

        if (inPip) {
            val frame = at(Slot.Frame)!!.measure(Constraints.fixed(w, h))
            return@Layout layout(w, h) {
                frame.place(0, 0)
            }
        }

        val top = at(Slot.Top)!!.measure(loose)
        val frameSize = when {
            wide && cropped -> IntSize(w.coerceAtLeast(1), h.coerceAtLeast(1))
            wide -> {
                val safeRatio = if (ratio > 0.1f) ratio else 16f / 9f
                val fw = minOf(w, (h * safeRatio).roundToInt()).coerceAtLeast(1)
                val fh = minOf(h, (w / safeRatio).roundToInt()).coerceAtLeast(1)
                IntSize(fw, fh)
            }
            else -> mvPortraitFrameSize(w, h, top.height, minDeckPx, ratio, on)
        }
        val frameX = (w - frameSize.width) / 2
        val frameY = if (wide) (h - frameSize.height) / 2 else top.height

        val frame = at(Slot.Frame)!!.measure(Constraints.fixed(frameSize.width, frameSize.height))
        val sky = at(Slot.Sky)?.measure(Constraints.fixed(frameSize.width + skyBleedPx * 2, frameSize.height))
        val reflection = at(Slot.Reflection)?.measure(Constraints.fixed(frameSize.width + waterBleedPx * 2, frameSize.height))
        val glow = at(Slot.FrameGlow)?.measure(
            Constraints.fixed(
                (frameSize.width + glowPadPx * 2).coerceAtMost(w),
                (frameSize.height + glowPadPx * 2).coerceAtMost(h),
            )
        )
        val touchW = w
        val touchH = if (wide) h else frameSize.height
        val touch = at(Slot.Touch)?.measure(Constraints.fixed(touchW, touchH.coerceAtLeast(1)))
        val stageOverlay = at(Slot.StageOverlay)?.measure(
            Constraints.fixed(if (wide) w else frameSize.width, if (wide) h else frameSize.height)
        )
        val drift = at(Slot.Drift)?.measure(Constraints.fixed(w, h))
        val wideScrim = at(Slot.WideScrim)?.measure(Constraints.fixed(w, h))
        val deck = if (wide) {
            at(Slot.Deck)!!.measure(loose)
        } else {
            val deckH = (h - frameY - frameSize.height).coerceAtLeast(0)
            at(Slot.Deck)!!.measure(Constraints.fixed(w, deckH))
        }
        val say = at(Slot.Say)?.measure(
            Constraints(maxWidth = w, maxHeight = (h - top.height - deck.height).coerceAtLeast(0))
        )

        layout(w, h) {
            sky?.place(frameX - skyBleedPx, frameY + skyOverlapPx - frameSize.height)
            reflection?.place(frameX - waterBleedPx, (frameY + frameSize.height - 1).coerceAtLeast(0))
            glow?.place((w - glow.width) / 2, (h - glow.height) / 2)
            frame.place(frameX, frameY)
            if (wideHidden) {
                wideScrim?.place(0, 0)
                deck.place(0, h - deck.height)
                top.place(0, 0)
                touch?.place(0, 0)
                drift?.place(0, 0)
                stageOverlay?.place(0, 0)
            } else {
                touch?.place(0, if (wide) 0 else frameY)
                wideScrim?.place(0, 0)
                drift?.place(0, 0)
                stageOverlay?.place(if (wide) 0 else frameX, if (wide) 0 else frameY)
                deck.place(0, if (wide) h - deck.height else frameY + frameSize.height)
                top.place(0, 0)
            }
            say?.let {
                val centerY = ((h - deck.height - it.height) / 2).coerceIn(top.height, maxOf(top.height, h - deck.height - it.height))
                it.place((w - it.width) / 2, centerY)
            }
        }
    }
}

/** 竖屏下半区：歌名、热评气泡（有则居上展开，无则歌名下移贴进度条）、小鱼进度条、主播控、底部玻璃胶囊。 */
@Composable
private fun MvPortraitDeck(
    mv: MvController,
    s: MvShow,
    on: Boolean,
    loading: Boolean,
    tallVideo: Boolean,
    metrics: MvPortraitDeckMetrics,
    safeStart: Dp,
    safeEnd: Dp,
    talkState: TalkUiState,
    commentTotal: Long,
    showComments: Boolean,
    showFloatingComments: Boolean,
    bubblesPaused: Boolean,
    commentLit: Boolean,
    dismissLitSignal: Int,
    hasCapsule: Boolean,
    showSwap: Boolean,
    swapLabel: String,
    canPip: Boolean,
    aimMs: Long?,
    scrubbing: Boolean,
    motionEnabled: Boolean,
    onScrubChange: (Boolean) -> Unit,
    onAimChange: (Long?) -> Unit,
    onToggleComments: () -> Unit,
    onEmptyComments: (String) -> Unit,
    onRetryComments: () -> Unit,
    onOpenAllComments: (at: String?) -> Unit,
    onLitChanged: (Boolean) -> Unit,
    onSwap: () -> Unit,
    onPip: () -> Unit,
    onGrow: () -> Unit,
    act: (() -> Unit) -> () -> Unit,
) {
    val palette = LocalPalette.current
    val maxDeckWidth = DesignTokens.Layout.folderListMaxDp + DesignTokens.Layout.announceRowDp
    val comments = talkState.items
    val hasTalkArea = on && talkState.status == TalkLoadStatus.Ready && comments.isNotEmpty() && showComments
    val titlePadStart = maxOf(DesignTokens.Layout.gutterDp, safeStart)
    val titlePadEnd = maxOf(DesignTokens.Layout.gutterDp, safeEnd)

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .widthIn(max = maxDeckWidth)
            .fillMaxWidth()
            .padding(
                start = titlePadStart,
                end = titlePadEnd,
                bottom = metrics.bottomPad,
            ),
    ) {
        if (!hasTalkArea && on) {
            // 没有热评或关闭热评时：歌名自然下移贴着进度条，上面留给画面倒影，不空一块
            Spacer(Modifier.weight(1f))
        }

        // 歌名 + 歌手 · MV 分辨率（有热评居上时垫一层柔和底色渐变，亮画面倒影不吃字）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (hasTalkArea) {
                        Modifier.drawBehind {
                            val startPadPx = titlePadStart.toPx()
                            val endPadPx = titlePadEnd.toPx()
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0.00f to Color.Transparent,
                                    0.22f to palette.bg.copy(alpha = 0.42f),
                                    0.78f to palette.bg.copy(alpha = 0.42f),
                                    1.00f to Color.Transparent,
                                ),
                                topLeft = Offset(-startPadPx, 0f),
                                size = Size(size.width + startPadPx + endPadPx, size.height),
                            )
                        }
                    } else Modifier
                )
                .padding(
                    top = metrics.titleTopPad,
                    bottom = metrics.titleBottomPad,
                )
                .testTag("mv.portrait.title"),
        ) {
            Text(
                text = s.track.title,
                color = palette.inkBright,
                fontSize = DesignTokens.TypeSize.lyricActive,
                lineHeight = DesignTokens.TypeSize.lyricActiveLineHeight,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            val sharp = s.item?.let { MvRules.sharpness(it.width, it.height) }.orEmpty()
            Text(
                text = listOf(s.track.artist, "MV $sharp".trim()).filter { it.isNotBlank() }.joinToString(" · "),
                color = palette.ink2,
                fontSize = DesignTokens.TypeSize.body,
                lineHeight = DesignTokens.TypeSize.bodyLineHeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (hasTalkArea) {
            val topFadeDp = DesignTokens.Layout.space5xlDp
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(bottom = metrics.bubblesBottomPad)
                    .then(
                        if (!commentLit) {
                            Modifier
                                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                .drawWithContent {
                                    drawContent()
                                    val h = size.height.coerceAtLeast(1f)
                                    val fadeFrac = (topFadeDp.toPx() / h).coerceIn(0.02f, 0.45f)
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            0.00f to Color.Transparent,
                                            fadeFrac to Color.Black,
                                            1.00f to Color.Black,
                                        ),
                                        blendMode = BlendMode.DstIn,
                                    )
                                }
                        } else Modifier
                    )
                    .testTag("mv.portrait.bubbles"),
            ) {
                // 热评区矮于 72dp 就不飘，避免与进度条或歌名挤在一起
                if (showFloatingComments && maxHeight >= DesignTokens.Layout.updateGateFishDp) {
                    CommentBubblesOverlay(
                        trackKey = "${s.id}:${s.track.id}",
                        comments = comments,
                        totalCount = commentTotal,
                        paused = bubblesPaused,
                        onOpenAllComments = onOpenAllComments,
                        wideRange = true,
                        apart = true,
                        reducedMotion = !motionEnabled,
                        onLitChanged = onLitChanged,
                        dismissSignal = dismissLitSignal,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        if (!on) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .padding(top = DesignTokens.Layout.spaceSmDp, bottom = DesignTokens.Layout.space2xlDp),
            ) {
                MvSaid(mv = mv, s = s, centered = false)
            }
            Spacer(Modifier.weight(1f))
        } else {
            MvFishProgress(
                mv = mv,
                item = s.item,
                playing = s.playing,
                loading = loading,
                aimMs = aimMs,
                scrubbing = scrubbing,
                compactHeight = false,
                onScrubChange = onScrubChange,
                onAimChange = onAimChange,
                modifier = Modifier
                    .heightIn(min = metrics.progressHeight)
                    .testTag("mv.progress"),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = metrics.mainTopPad, bottom = metrics.mainBottomGap)
                    .testTag("mv.mainControls"),
                horizontalArrangement = Arrangement.spacedBy(
                    DesignTokens.Layout.folderRowIconDp,
                    Alignment.CenterHorizontally,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MvTenButton("后退 10 秒", BACK_TEN_PATH, act { mv.jump(-TEN_MS) })
                MvPlayMainButton(
                    playing = s.playing,
                    compact = false,
                    onClick = act { mv.toggle() },
                )
                MvTenButton("前进 10 秒", AHEAD_TEN_PATH, act { mv.jump(TEN_MS) })
            }
        }

        if (hasCapsule) {
            MvPortraitCapsule(
                on = on,
                tallVideo = tallVideo,
                talkState = talkState,
                talkOn = showComments,
                showSwap = showSwap,
                swapLabel = swapLabel,
                canPip = canPip,
                onToggleTalk = onToggleComments,
                onEmptyTalk = onEmptyComments,
                onRetryTalk = onRetryComments,
                onLongClickTalk = { onOpenAllComments(null) },
                onSwap = onSwap,
                onPip = onPip,
                onGrow = onGrow,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

/** 竖屏底部导航栏同款液态玻璃胶囊：第一帧全部就位，顺序为 热评、换一个/更换 MV、小窗、横屏/全屏。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MvPortraitCapsule(
    on: Boolean,
    tallVideo: Boolean,
    talkState: TalkUiState,
    talkOn: Boolean,
    showSwap: Boolean,
    swapLabel: String,
    canPip: Boolean,
    onToggleTalk: () -> Unit,
    onEmptyTalk: (String) -> Unit,
    onRetryTalk: () -> Unit,
    onLongClickTalk: () -> Unit,
    onSwap: () -> Unit,
    onPip: () -> Unit,
    onGrow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val buttonCount = (if (on) 1 else 0) + (if (showSwap) 1 else 0) + (if (on && canPip) 1 else 0) + (if (on) 1 else 0)
    val single = buttonCount == 1
    val maxCapsuleWidth = DesignTokens.Layout.updateGateMaxWidthDp - DesignTokens.Layout.folderTreeToggleDp
    val singleSlotWidth = DesignTokens.Layout.auroraPanelDp + DesignTokens.Layout.folderTreeToggleDp
    val itemShape = RoundedCornerShape(DesignTokens.Layout.dockLensRadiusDp)
    val iconSize = DesignTokens.Layout.chipRadiusDp

    LiquidGlassSurface(
        shape = RoundedCornerShape(DesignTokens.Layout.dockCapsuleRadiusDp),
        elevation = 0.dp,
        fillOverride = palette.glassFill,
        blurRadius = DesignTokens.Layout.trackCoverRadiusDp,
        refraction = true,
        refractionRadius = DesignTokens.Layout.dockCapsuleRadiusDp,
        refractionTintAlpha = if (palette.isDark) 0.14f else 0.20f,
        modifier = modifier
            .widthIn(max = maxCapsuleWidth)
            .fillMaxWidth()
            .height(DesignTokens.Layout.dockHeightDp)
            .testTag("mv.capsule"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(DesignTokens.Layout.dockCapsulePaddingDp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (on) {
                val ready = talkState.status == TalkLoadStatus.Ready
                val talkLoading = talkState.status == TalkLoadStatus.Loading
                val talkFailed = talkState.status == TalkLoadStatus.Failed
                val emptyMsg = if (talkState.off) "热评已在设置中关闭" else "这首歌暂无热评"
                val failedMsg = "热评没取到，点一下再试"
                val talkDesc = when {
                    talkLoading -> "热评加载中"
                    talkFailed -> failedMsg
                    !ready -> if (talkState.off) "热评已关闭" else "暂无热评"
                    talkOn -> "收起热评气泡"
                    else -> "飘出热评气泡"
                }
                val talkText = when {
                    talkState.status == TalkLoadStatus.Empty -> if (talkState.off) "已关闭" else "无热评"
                    else -> "热评"
                }
                val activeBg = if (ready && talkOn) {
                    if (palette.isDark) palette.lensRest else palette.ink.copy(alpha = 0.12f)
                } else Color.Transparent
                val tint = if (ready && talkOn) palette.inkBright else palette.ink2
                Column(
                    modifier = Modifier
                        .then(if (single) Modifier.widthIn(min = singleSlotWidth) else Modifier.weight(1f))
                        .fillMaxHeight()
                        .clip(itemShape)
                        .background(activeBg)
                        .alpha(if (ready || talkFailed) 1f else 0.45f)
                        .combinedClickable(
                            enabled = !talkLoading,
                            role = Role.Button,
                            onClick = {
                                when {
                                    ready -> onToggleTalk()
                                    talkFailed -> onRetryTalk()
                                    else -> onEmptyTalk(emptyMsg)
                                }
                            },
                            onLongClick = if (ready) onLongClickTalk else null,
                        )
                        .semantics {
                            contentDescription = talkDesc
                            if (talkLoading) {
                                stateDescription = "加载中"
                            } else if (ready) {
                                stateDescription = if (talkOn) "已开启" else "已关闭"
                            }
                        }
                        .testTag("mv.talkToggle"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    TfVectorIcon(icon = TfIcon.Comment, tint = tint, size = iconSize)
                    Spacer(Modifier.height(DesignTokens.Layout.space2xsDp))
                    Text(
                        text = talkText,
                        color = tint,
                        fontSize = DesignTokens.TypeSize.dockLabel,
                        lineHeight = DesignTokens.TypeSize.dockLabelLineHeight,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (showSwap) {
                Column(
                    modifier = Modifier
                        .then(if (single) Modifier.widthIn(min = singleSlotWidth) else Modifier.weight(1f))
                        .fillMaxHeight()
                        .clip(itemShape)
                        .clickable(role = Role.Button, onClick = onSwap)
                        .semantics { contentDescription = swapLabel }
                        .testTag("mv.swapBtn"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    SvgPathIcon(pathData = SWAP_PATH, tint = palette.ink2, size = iconSize)
                    Spacer(Modifier.height(DesignTokens.Layout.space2xsDp))
                    Text(
                        text = swapLabel,
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.dockLabel,
                        lineHeight = DesignTokens.TypeSize.dockLabelLineHeight,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (on && canPip) {
                Column(
                    modifier = Modifier
                        .then(if (single) Modifier.widthIn(min = singleSlotWidth) else Modifier.weight(1f))
                        .fillMaxHeight()
                        .clip(itemShape)
                        .clickable(role = Role.Button, onClick = onPip)
                        .semantics { contentDescription = "小窗播放" }
                        .testTag("mv.pipBtn"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    SvgPathIcon(pathData = PIP_PATH, tint = palette.ink2, size = iconSize)
                    Spacer(Modifier.height(DesignTokens.Layout.space2xsDp))
                    Text(
                        text = "小窗",
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.dockLabel,
                        lineHeight = DesignTokens.TypeSize.dockLabelLineHeight,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (on) {
                val growLabel = if (tallVideo) "全屏" else "横屏"
                Column(
                    modifier = Modifier
                        .then(if (single) Modifier.widthIn(min = singleSlotWidth) else Modifier.weight(1f))
                        .fillMaxHeight()
                        .clip(itemShape)
                        .clickable(role = Role.Button, onClick = onGrow)
                        .semantics { contentDescription = growLabel }
                        .testTag("mv.growBtn"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    SvgPathIcon(
                        pathData = if (tallVideo) FILL_PATH else TURN_PATH,
                        tint = palette.ink2,
                        size = iconSize,
                    )
                    Spacer(Modifier.height(DesignTokens.Layout.space2xsDp))
                    Text(
                        text = growLabel,
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.dockLabel,
                        lineHeight = DesignTokens.TypeSize.dockLabelLineHeight,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 横屏底部无框控制区：无卡片、无底板、无描边，仅靠底层柔和渐暗托起。 */
@Composable
private fun MvWideDeck(
    mv: MvController,
    s: MvShow,
    on: Boolean,
    loading: Boolean,
    short: Boolean,
    phoneWide: Boolean,
    cropped: Boolean,
    screenWidthDp: Float,
    safeStart: Dp,
    safeEnd: Dp,
    safeBottom: Dp,
    talkState: TalkUiState,
    showComments: Boolean,
    showSwap: Boolean,
    swapLabel: String,
    canPip: Boolean,
    aimMs: Long?,
    scrubbing: Boolean,
    growLabel: String,
    growIcon: String,
    onScrubChange: (Boolean) -> Unit,
    onAimChange: (Long?) -> Unit,
    onToggleComments: () -> Unit,
    onEmptyComments: (String) -> Unit,
    onRetryComments: () -> Unit,
    onOpenAllComments: () -> Unit,
    onSwap: () -> Unit,
    onPip: () -> Unit,
    onToggleFit: () -> Unit,
    onGrow: () -> Unit,
    act: (() -> Unit) -> () -> Unit,
) {
    val palette = LocalPalette.current
    val density = LocalDensity.current
    val narrowWide = screenWidthDp in 1f..599.9f
    val compactMain = short || narrowWide
    val sideInset = if (short || narrowWide) DesignTokens.Layout.space3xlDp else DesignTokens.Layout.space4xlDp
    val startPad = maxOf(sideInset, safeStart)
    val endPad = maxOf(sideInset, safeEnd)
    val bottomPad = maxOf(if (short) DesignTokens.Layout.spaceSmDp else DesignTokens.Layout.spaceXlDp, safeBottom)
    val maxWideBar = DesignTokens.Layout.folderListMaxDp * 2 + DesignTokens.Layout.announceTileLowDp // 1082dp
    val row1Height = if (short) DesignTokens.Layout.folderRowIconDp else DesignTokens.Layout.folderSearchHeightDp
    val row2Height = if (short) DesignTokens.Layout.flowSpeakerDp else DesignTokens.Layout.announceRowDp
    val coverSize = if (short) DesignTokens.Layout.folderToolbarHeightDp else DesignTokens.Layout.chipHeightDp
    val showCover = screenWidthDp > 720f
    val mainGap = when {
        narrowWide -> DesignTokens.Layout.spaceXsDp
        screenWidthDp in 1f..720f -> DesignTokens.Layout.spaceSmDp
        short -> DesignTokens.Layout.spaceXlDp
        else -> DesignTokens.Layout.space4xlDp
    }
    val actBtnWidth = if (screenWidthDp in 1f..640f) {
        DesignTokens.Layout.folderSearchHeightDp
    } else {
        DesignTokens.Layout.trackCoverSizeDp
    }
    val playBtnWidth = if (compactMain) DesignTokens.Layout.flowSpeakerDp else DesignTokens.Layout.announceRowDp
    val tenBtnWidth = if (compactMain) DesignTokens.Layout.chipHeightDp else DesignTokens.Layout.trackCoverSizeDp
    val rightStartPad = if (narrowWide) DesignTokens.Layout.spaceMdDp else DesignTokens.Layout.spaceXlDp
    val availWidthDp = (minOf(screenWidthDp, maxWideBar.value) - startPad.value - endPad.value).coerceAtLeast(0f)
    val slots = resolveWideDeckSlots(
        availWidthDp = availWidthDp,
        equalSides = !narrowWide,
        on = on,
        playBtnDp = playBtnWidth.value,
        tenBtnDp = tenBtnWidth.value,
        mainGapDp = mainGap.value,
        actBtnDp = actBtnWidth.value,
        rightGapDp = rightStartPad.value,
        wantSwap = showSwap,
        wantPip = canPip,
        wantFit = phoneWide,
    )
    val wideShadow = remember(density) {
        Shadow(
            color = Color.Black.copy(alpha = 0.45f),
            offset = Offset(0f, with(density) { DesignTokens.Layout.hairlineDp.toPx() }),
            blurRadius = with(density) { DesignTokens.Layout.folderBarDp.toPx() },
        )
    }

    Column(
        modifier = Modifier
            .widthIn(max = maxWideBar)
            .fillMaxWidth()
            .padding(start = startPad, end = endPad, bottom = bottomPad)
            .testTag("mv.wide.deck"),
    ) {
        if (on) {
            MvFishProgress(
                mv = mv,
                item = s.item,
                playing = s.playing,
                loading = loading,
                aimMs = aimMs,
                scrubbing = scrubbing,
                compactHeight = short,
                textShadow = wideShadow,
                onScrubChange = onScrubChange,
                onAimChange = onAimChange,
                modifier = Modifier
                    .height(row1Height)
                    .testTag("mv.progress"),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(row2Height),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 左：44dp（矮屏 38dp）封面 + 歌名歌手；极窄横屏优先让位给播放和退出按钮
            if (slots.showMeta) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = DesignTokens.Layout.spaceXlDp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXlDp),
                ) {
                    if (showCover) {
                        CoverArtwork(
                            artwork = s.track.artwork,
                            size = coverSize,
                            cornerRadius = DesignTokens.Layout.playerCoverRadiusDp,
                            coverUrl = s.track.coverUrl,
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = s.track.title,
                            color = palette.inkBright,
                            style = TextStyle(
                                fontSize = DesignTokens.TypeSize.pickTitle,
                                lineHeight = DesignTokens.TypeSize.pickTitleLineHeight,
                                fontWeight = FontWeight.SemiBold,
                                shadow = wideShadow,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                        val sharp = s.item?.let { MvRules.sharpness(it.width, it.height) }.orEmpty()
                        Text(
                            text = listOf(s.track.artist, "MV $sharp".trim()).filter { it.isNotBlank() }.joinToString(" · "),
                            color = palette.ink2,
                            style = TextStyle(
                                fontSize = DesignTokens.TypeSize.caption,
                                lineHeight = DesignTokens.TypeSize.captionLineHeight,
                                shadow = wideShadow,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // 中：退 10 秒、主播放键、进 10 秒（宽屏正中对齐，极窄横屏至少保留播放键）
            if (on) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(mainGap),
                    modifier = Modifier.testTag("mv.mainControls"),
                ) {
                    if (slots.showTen) {
                        MvTenButton("后退 10 秒", BACK_TEN_PATH, act { mv.jump(-TEN_MS) }, compact = compactMain)
                    }
                    MvPlayMainButton(
                        playing = s.playing,
                        compact = compactMain,
                        onClick = act { mv.toggle() },
                    )
                    if (slots.showTen) {
                        MvTenButton("前进 10 秒", AHEAD_TEN_PATH, act { mv.jump(TEN_MS) }, compact = compactMain)
                    }
                }
            }

            if (!slots.showMeta) {
                Spacer(Modifier.weight(1f))
            }

            // 右：热评、换一个/更换 MV、小窗、完整/铺满、退出横屏/退出全屏/全屏（空间不足时优先保留最右侧退出/全屏）
            Row(
                modifier = Modifier
                    .then(if (narrowWide || !slots.showMeta) Modifier else Modifier.weight(1f))
                    .padding(start = rightStartPad),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
            ) {
                if (on && slots.showComments) {
                    val ready = talkState.status == TalkLoadStatus.Ready
                    val talkLoading = talkState.status == TalkLoadStatus.Loading
                    val talkFailed = talkState.status == TalkLoadStatus.Failed
                    val emptyMsg = if (talkState.off) "热评已在设置中关闭" else "这首歌暂无热评"
                    val failedMsg = "热评没取到，点一下再试"
                    val talkDesc = when {
                        talkLoading -> "热评加载中"
                        talkFailed -> failedMsg
                        !ready -> if (talkState.off) "热评已关闭" else "暂无热评"
                        showComments -> "收起热评弹幕"
                        else -> "飘出热评弹幕"
                    }
                    MvWideLightToggle(
                        label = talkDesc,
                        active = ready && showComments,
                        ready = ready,
                        failed = talkFailed,
                        loading = talkLoading,
                        width = actBtnWidth,
                        onClick = {
                            when {
                                ready -> onToggleComments()
                                talkFailed -> onRetryComments()
                                else -> onEmptyComments(emptyMsg)
                            }
                        },
                        onLongClick = if (ready) onOpenAllComments else null,
                    ) { tint ->
                        TfVectorIcon(icon = TfIcon.Comment, tint = tint, size = DesignTokens.Layout.space4xlDp)
                    }
                }
                if (slots.showSwap) {
                    MvIconButton(
                        label = swapLabel,
                        onClick = onSwap,
                        width = actBtnWidth,
                        modifier = Modifier.testTag("mv.swapBtn"),
                    ) {
                        SvgPathIcon(SWAP_PATH, palette.ink2, size = DesignTokens.Layout.space4xlDp)
                    }
                }
                if (on && slots.showPip) {
                    MvIconButton(
                        label = "小窗播放",
                        onClick = onPip,
                        width = actBtnWidth,
                        modifier = Modifier.testTag("mv.pipBtn"),
                    ) {
                        SvgPathIcon(PIP_PATH, palette.ink2, size = DesignTokens.Layout.space4xlDp)
                    }
                }
                if (on && slots.showFit) {
                    val fitLabel = if (cropped) "完整画面" else "铺满画面"
                    MvIconButton(
                        label = fitLabel,
                        onClick = onToggleFit,
                        width = actBtnWidth,
                        modifier = Modifier
                            .semantics { stateDescription = if (cropped) "铺满" else "完整" }
                            .testTag("mv.fitBtn"),
                    ) {
                        SvgPathIcon(if (cropped) FIT_PATH else CROP_PATH, palette.ink2, size = DesignTokens.Layout.space4xlDp)
                    }
                }
                if (on) {
                    MvIconButton(
                        label = growLabel,
                        onClick = onGrow,
                        width = actBtnWidth,
                        modifier = Modifier.testTag("mv.growBtn"),
                    ) {
                        SvgPathIcon(growIcon, palette.ink, size = DesignTokens.Layout.space4xlDp)
                    }
                }
            }
        }
    }
}

internal data class WideDeckSlots(
    val showMeta: Boolean,
    val showTen: Boolean,
    val showComments: Boolean,
    val showSwap: Boolean,
    val showPip: Boolean,
    val showFit: Boolean,
)

/** 横屏底栏空间不够时按优先级裁剪：始终保留播放键和最右侧退出/全屏键。 */
internal fun resolveWideDeckSlots(
    availWidthDp: Float,
    equalSides: Boolean,
    on: Boolean,
    playBtnDp: Float,
    tenBtnDp: Float,
    mainGapDp: Float,
    actBtnDp: Float,
    rightGapDp: Float,
    wantSwap: Boolean,
    wantPip: Boolean,
    wantFit: Boolean,
): WideDeckSlots {
    if (!on) {
        return WideDeckSlots(
            showMeta = true,
            showTen = false,
            showComments = false,
            showSwap = wantSwap,
            showPip = false,
            showFit = false,
        )
    }
    var left = availWidthDp - playBtnDp - actBtnDp - rightGapDp
    fun take(need: Float, want: Boolean = true): Boolean {
        if (!want || left < need) return false
        left -= need
        return true
    }
    val showTen = take((tenBtnDp + mainGapDp) * 2f)
    // 左右都有 weight(1f) 时，中间播放区之外的空间只能分到一半。
    // 等分连退出键都放不下时，和极窄横屏一样让出左侧。
    val reserved = actBtnDp + rightGapDp
    val side = (left + reserved) / 2f
    val split = equalSides && side >= maxOf(88f, reserved)
    if (split) left = side - reserved
    val showFit = take(actBtnDp, wantFit)
    val showPip = take(actBtnDp, wantPip)
    val showSwap = take(actBtnDp, wantSwap)
    val showComments = take(actBtnDp)
    val showMeta = if (equalSides) split else left >= 88f
    return WideDeckSlots(
        showMeta = showMeta,
        showTen = showTen,
        showComments = showComments,
        showSwap = showSwap,
        showPip = showPip,
        showFit = showFit,
    )
}

/** 横屏热评开关：就绪且开着时亮字加底部短光条，不用底块；未就绪或暂无热评时降透明。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MvWideLightToggle(
    label: String,
    active: Boolean,
    ready: Boolean,
    failed: Boolean,
    loading: Boolean,
    width: Dp,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    icon: @Composable (Color) -> Unit,
) {
    val palette = LocalPalette.current
    val tint = if (active) palette.inkBright else palette.ink2
    Box(
        modifier = Modifier
            .width(width)
            .height(DesignTokens.Layout.trackCoverSizeDp)
            .clip(CircleShape)
            .alpha(if (ready || failed) 1f else 0.45f)
            .combinedClickable(
                enabled = !loading,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .drawBehind {
                if (!active) return@drawBehind
                // 短光条 18×2，冷白亮条，离按钮底边 3dp
                val barW = DesignTokens.Layout.gutterDp.toPx()
                val barH = DesignTokens.Layout.space2xsDp.toPx()
                val x = (size.width - barW) / 2f
                val y = size.height - DesignTokens.Layout.folderBarDp.toPx() - barH
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.28f),
                    topLeft = Offset(x - barH, y - barH * 0.5f),
                    size = Size(barW + barH * 2f, barH * 2f),
                    cornerRadius = CornerRadius(barH, barH),
                )
                drawRoundRect(
                    color = DesignTokens.MistPalette.inkInv,
                    topLeft = Offset(x, y),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barH / 2f, barH / 2f),
                )
            }
            .semantics {
                contentDescription = label
                if (loading) {
                    stateDescription = "加载中"
                } else if (ready) {
                    stateDescription = if (active) "已开启" else "已关闭"
                }
            }
            .testTag("mv.talkToggle"),
        contentAlignment = Alignment.Center,
    ) {
        icon(tint)
    }
}

/** 独立订阅时钟的小鱼进度条，250ms 刷新只重组自身，绝不连累外层视频与弹幕。 */
@Composable
private fun MvFishProgress(
    mv: MvController,
    item: MvItem?,
    playing: Boolean,
    loading: Boolean,
    aimMs: Long?,
    scrubbing: Boolean,
    compactHeight: Boolean,
    onScrubChange: (Boolean) -> Unit,
    onAimChange: (Long?) -> Unit,
    modifier: Modifier = Modifier,
    textShadow: Shadow? = null,
) {
    val clock by mv.clock.collectAsState()
    val total = clock.totalMs.takeIf { it > 0L } ?: item?.durationMs ?: 0L
    FishProgressBar(
        positionMs = clock.atMs,
        durationMs = total,
        isPlaying = playing,
        isScrubbing = scrubbing,
        isWaiting = loading,
        bufferedMs = clock.loadedMs,
        overridePositionMs = aimMs,
        progressLabel = "MV 进度",
        compactHeight = compactHeight,
        textShadow = textShadow,
        onBeginScrub = { to ->
            onScrubChange(true)
            onAimChange(to)
        },
        onUpdateScrub = { to ->
            onAimChange(to)
        },
        onCommitScrub = { to ->
            onAimChange(null)
            onScrubChange(false)
            mv.seekTo(to)
        },
        modifier = modifier,
    )
}

@Composable
private fun MvPlayMainButton(
    playing: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val btnSize = if (compact) DesignTokens.Layout.flowSpeakerDp else DesignTokens.Layout.announceRowDp
    val iconSize = if (compact) DesignTokens.Layout.folderToolbarHeightDp else (DesignTokens.Layout.controlMainIconDp + DesignTokens.Layout.space2xsDp)
    Box(
        modifier = Modifier
            .size(btnSize)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (playing) "暂停" else "播放" }
            .testTag("mv.playPause"),
        contentAlignment = Alignment.Center,
    ) {
        TfVectorIcon(
            icon = if (playing) TfIcon.Pause else TfIcon.Play,
            tint = palette.inkBright,
            size = iconSize,
        )
    }
}

@Composable
private fun MvIconButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = DesignTokens.Layout.trackCoverSizeDp,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .width(width)
            .height(DesignTokens.Layout.trackCoverSizeDp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun MvTenButton(
    label: String,
    path: String,
    onClick: () -> Unit,
    compact: Boolean = false,
) {
    val palette = LocalPalette.current
    val size = if (compact) DesignTokens.Layout.chipHeightDp else DesignTokens.Layout.trackCoverSizeDp
    val iconSize = if (compact) DesignTokens.Layout.space5xlDp else DesignTokens.Layout.space6xlDp
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        SvgPathIcon(path, palette.ink, size = iconSize)
        Text(
            text = "10",
            color = palette.ink,
            fontSize = DesignTokens.TypeSize.tag,
            lineHeight = DesignTokens.TypeSize.tag,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .offset(y = DesignTokens.Layout.hairlineDp)
                .clearAndSetSemantics { },
        )
    }
}

/** 双击左/右半边退进 10 秒的涟漪与文字提示（0.75 秒）。 */
@Composable
private fun MvHopOverlay(hop: MvHopState, motionEnabled: Boolean) {
    val progress = remember(hop.seq) { Animatable(0f) }
    LaunchedEffect(hop.seq, motionEnabled) {
        if (motionEnabled) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(MV_HOP_SHOW_MS.toInt(), easing = LinearEasing))
        } else {
            progress.snapTo(0.5f)
        }
    }
    Box(Modifier.fillMaxSize().testTag("mv.hop")) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(0.5f)
                .align(if (hop.dir < 0) Alignment.CenterStart else Alignment.CenterEnd),
            contentAlignment = Alignment.Center,
        ) {
            val ringSize = DesignTokens.Layout.updateGateRingDp
            Canvas(
                modifier = Modifier
                    .size(ringSize)
                    .graphicsLayer {
                        val p = progress.value
                        val a = when {
                            !motionEnabled -> 1f
                            p < 0.14f -> p / 0.14f
                            p <= 0.70f -> 1f
                            else -> (1f - (p - 0.70f) / 0.30f).coerceIn(0f, 1f)
                        }
                        alpha = a
                        val sc = if (motionEnabled) 0.55f + 0.57f * p else 0.9f
                        scaleX = sc
                        scaleY = sc
                    },
            ) {
                val r = size.minDimension / 2f
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to Color.Black.copy(alpha = 0.38f),
                        1f to Color.Black.copy(alpha = 0.12f),
                    ),
                    radius = r,
                )
                val sw = DesignTokens.Layout.folderArtGapDp.toPx()
                drawCircle(color = Color.White.copy(alpha = 0.55f), radius = r - sw, style = Stroke(sw))
                drawCircle(
                    color = Color.White.copy(alpha = 0.28f),
                    radius = (r - DesignTokens.Layout.folderEmptyPadDp.toPx()).coerceAtLeast(1f),
                    style = Stroke(sw),
                )
            }
            Text(
                text = "${if (hop.dir < 0) "后退" else "前进"} ${hop.seconds} 秒",
                color = Color.White,
                fontSize = DesignTokens.TypeSize.body * (16f / 15f),
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .graphicsLayer {
                        val p = progress.value
                        alpha = when {
                            !motionEnabled -> 1f
                            p < 0.14f -> p / 0.14f
                            p <= 0.70f -> 1f
                            else -> (1f - (p - 0.70f) / 0.30f).coerceIn(0f, 1f)
                        }
                    }
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** 封面/实时帧模糊作氛围底色：竖屏通透延伸过状态栏与品牌栏，横屏铺满黑底两侧。 */
@Composable
private fun MvBack(track: Track, wide: Boolean, on: Boolean, sampledFrame: ImageBitmap?) {
    val palette = LocalPalette.current
    val previewAmbient = LocalMvPreviewAmbient.current
    val sampledAlpha by animateFloatAsState(
        targetValue = if (sampledFrame != null) 1f else 0f,
        animationSpec = if (LocalMvMotionOverride.current ?: animated()) tween(600) else snap(),
        label = "MvBackSampled",
    )
    Box(Modifier.fillMaxSize().background(if (wide) Color.Black else palette.bg).clipToBounds()) {
        MvBlur(track, Modifier.fillMaxSize())
        if (on && previewAmbient != null) {
            Box(Modifier.fillMaxSize()) { previewAmbient() }
        } else if (sampledFrame != null && sampledAlpha > 0f) {
            Image(
                bitmap = sampledFrame,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = sampledAlpha }
                    .blur(DesignTokens.Layout.trackCoverSizeDp),
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                if (wide) {
                    Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.28f), Color.Black.copy(alpha = 0.34f)))
                } else {
                    Brush.verticalGradient(
                        0.00f to palette.bg.copy(alpha = 0.62f),
                        0.45f to palette.bg.copy(alpha = 0.68f),
                        1.00f to palette.bg.copy(alpha = 0.90f),
                    )
                }
            )
        )
    }
}

@Composable
private fun MvBlur(track: Track, modifier: Modifier) {
    val context = LocalContext.current
    val token = LocalCoverAuthToken.current
    Box(modifier.background(Brush.verticalGradient(listOf(track.artwork.primary, track.artwork.secondary)))) {
        if (!track.coverUrl.isNullOrBlank()) {
            val request = remember(track.coverUrl, token) {
                ImageRequest.Builder(context).data(track.coverUrl).size(32).crossfade(false)
                    .apply { if (token.isNotBlank()) addHeader("Authorization", "Bearer $token") }
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(DesignTokens.Glass.sheetBlurRadius),
            )
        }
    }
}

/** 横屏画面两侧柔和收黑羽化，避免视频自带黑边与周边氛围色产生硬接缝。 */
@Composable
private fun MvWideFrameVignette() {
    Canvas(Modifier.fillMaxSize()) {
        val feather = DesignTokens.Layout.trackCoverSizeDp.toPx().coerceAtMost(size.width * 0.25f)
        // 画面底下铺黑，左右边缘平滑羽化到透明
        drawRect(
            color = Color.Black,
            topLeft = Offset(feather, 0f),
            size = Size((size.width - feather * 2f).coerceAtLeast(0f), size.height),
        )
        drawRect(
            brush = Brush.horizontalGradient(
                0f to Color.Transparent,
                1f to Color.Black,
                startX = 0f,
                endX = feather,
            ),
            topLeft = Offset.Zero,
            size = Size(feather, size.height),
        )
        drawRect(
            brush = Brush.horizontalGradient(
                0f to Color.Black,
                1f to Color.Transparent,
                startX = size.width - feather,
                endX = size.width,
            ),
            topLeft = Offset(size.width - feather, 0f),
            size = Size(feather, size.height),
        )
    }
}

private const val MV_WATER_AGSL = """
uniform shader content;
uniform float2 size;
uniform float time;

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(size, float2(1.0));
    float v = clamp(uv.y, 0.0, 1.0);
    float dx = (sin(time * 1.5 + uv.y * 28.0) + sin(time * 0.9 + uv.y * 12.0)) * (0.3 + v * 4.0);
    float2 p = clamp(fragCoord + float2(dx, 0.0), float2(0.0), size - float2(1.0));
    return content.eval(p);
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class Api33MvWaterShader {
    private val shader: RuntimeShader? = runCatching { RuntimeShader(MV_WATER_AGSL) }.getOrNull()
    private var lastW = -1f
    private var lastH = -1f
    private var lastT = Float.NaN
    private var cached: androidx.compose.ui.graphics.RenderEffect? = null

    fun effect(width: Float, height: Float, time: Float): androidx.compose.ui.graphics.RenderEffect? {
        val s = shader ?: return null
        if (width <= 1f || height <= 1f) return null
        if (cached != null && width == lastW && height == lastH && time == lastT) return cached
        return runCatching {
            s.setFloatUniform("size", width, height)
            s.setFloatUniform("time", time)
            RenderEffect.createRuntimeShaderEffect(s, "content").asComposeRenderEffect()
        }.getOrNull()?.also {
            lastW = width
            lastH = height
            lastT = time
            cached = it
        }
    }
}

@Composable
private fun MvReflectionSource(track: Track, sampledFrame: ImageBitmap?) {
    val previewAmbient = LocalMvPreviewAmbient.current
    when {
        sampledFrame != null -> Image(
            bitmap = sampledFrame,
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )
        previewAmbient != null -> previewAmbient()
        else -> MvBlur(track, Modifier.fillMaxSize())
    }
}

/** 竖屏视频正上方的镜像延伸（对齐网页 .mv-sky）：画面顶边 100% 起步向上柔和过渡，铺在品牌栏和安全区后消除硬边。 */
@Composable
private fun MvSkyReflection(
    track: Track,
    sampledFrame: ImageBitmap?,
    isDark: Boolean,
    featherSides: Boolean,
) {
    val deep = if (isDark) 0.34f else 0.22f
    val softDp = if (isDark) DesignTokens.Layout.folderChildArtDp else DesignTokens.Layout.folderRowIconDp
    val overlapDp = DesignTokens.Layout.space2xlDp
    val sideFeatherDp = DesignTokens.Layout.spaceXlDp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                clip = true
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithContent {
                drawContent()
                val h = size.height.coerceAtLeast(1f)
                val overlapFrac = (overlapDp.toPx() / h).coerceIn(0.01f, 0.30f)
                val softFrac = (softDp.toPx() / h).coerceIn(overlapFrac + 0.01f, 0.85f)
                val midFrac = maxOf(softFrac, 0.40f)
                val midStart = (1f - midFrac).coerceIn(0f, 1f)
                val softAt = (1f - softFrac).coerceIn(midStart, 1f)
                val solidAt = (1f - overlapFrac).coerceIn(softAt, 1f)
                drawRect(
                    brush = Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        midStart to Color.Black.copy(alpha = deep),
                        softAt to Color.Black.copy(alpha = deep),
                        solidAt to Color.Black,
                        1.00f to Color.Black,
                    ),
                    blendMode = BlendMode.DstIn,
                )
                if (featherSides && size.width > 1f) {
                    val edgeFrac = maxOf(0.22f, sideFeatherDp.toPx() / size.width).coerceAtMost(0.35f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0.00f to Color.Transparent,
                            edgeFrac to Color.Black,
                            1f - edgeFrac to Color.Black,
                            1.00f to Color.Transparent,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { scaleY = -1f }
                .blur(DesignTokens.Layout.folderIndentDp),
        ) {
            MvReflectionSource(track, sampledFrame)
        }
    }
}

/** 竖屏视频正下方的水面自然倒影（对齐网页 .mv-water）：顶边 100% 起步 16dp 降到 deep 再渐隐，API 33+ 按 15fps 限频水波。 */
@Composable
private fun MvWaterReflection(
    track: Track,
    sampledFrame: ImageBitmap?,
    playing: Boolean,
    motionEnabled: Boolean,
    isDark: Boolean,
    featherSides: Boolean,
) {
    val useAgsl = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        motionEnabled &&
        !Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
    var waveTimeSec by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing, useAgsl) {
        if (!playing || !useAgsl) return@LaunchedEffect
        while (true) {
            delay(MV_WATER_STEP_MS)
            withFrameNanos { }
            waveTimeSec = (waveTimeSec + MV_WATER_STEP_MS / 1000f) % 62.83185f
        }
    }
    val shaderHolder: Any? = remember(useAgsl) {
        if (useAgsl) Api33MvWaterShader() else null
    }
    val deep = if (isDark) 0.34f else 0.22f
    val dropDp = DesignTokens.Layout.space3xlDp
    val sideFeatherDp = DesignTokens.Layout.spaceXlDp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                clip = true
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithContent {
                drawContent()
                val h = size.height.coerceAtLeast(1f)
                val dropFrac = (dropDp.toPx() / h).coerceIn(0.02f, 0.38f)
                val holdEnd = maxOf(dropFrac, if (featherSides) 0.20f else 0.40f)
                val fadeEnd = if (featherSides) 0.62f else 1.00f
                drawRect(
                    brush = Brush.verticalGradient(
                        0.00f to Color.Black,
                        dropFrac to Color.Black.copy(alpha = deep),
                        holdEnd to Color.Black.copy(alpha = deep),
                        fadeEnd to Color.Transparent,
                        1.00f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
                if (featherSides && size.width > 1f) {
                    val edgeFrac = maxOf(0.22f, sideFeatherDp.toPx() / size.width).coerceAtMost(0.35f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0.00f to Color.Transparent,
                            edgeFrac to Color.Black,
                            1f - edgeFrac to Color.Black,
                            1.00f to Color.Transparent,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (useAgsl && shaderHolder != null) {
                        (shaderHolder as Api33MvWaterShader).effect(size.width, size.height, waveTimeSec)?.let {
                            renderEffect = it
                        }
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { scaleY = -1f }
                    .blur(DesignTokens.Layout.folderChipPadDp),
            ) {
                MvReflectionSource(track, sampledFrame)
            }
        }
    }
}

/** Android 12 以下没有 Modifier.blur，对 48×27 低分采样做两次 3×3 均化，消除放大后的像素块和硬边。 */
private fun softenLowResBitmap(bitmap: Bitmap) {
    val w = bitmap.width
    val h = bitmap.height
    if (w < 3 || h < 3) return
    val src = IntArray(w * h)
    val dst = IntArray(w * h)
    bitmap.getPixels(src, 0, w, 0, 0, w, h)
    var cur = src
    var nxt = dst
    repeat(2) {
        for (y in 0 until h) {
            val y0 = (y - 1).coerceAtLeast(0)
            val y1 = y
            val y2 = (y + 1).coerceAtMost(h - 1)
            for (x in 0 until w) {
                val x0 = (x - 1).coerceAtLeast(0)
                val x1 = x
                val x2 = (x + 1).coerceAtMost(w - 1)
                var r = 0
                var g = 0
                var b = 0
                val p00 = cur[y0 * w + x0]; val p01 = cur[y0 * w + x1]; val p02 = cur[y0 * w + x2]
                val p10 = cur[y1 * w + x0]; val p11 = cur[y1 * w + x1]; val p12 = cur[y1 * w + x2]
                val p20 = cur[y2 * w + x0]; val p21 = cur[y2 * w + x1]; val p22 = cur[y2 * w + x2]
                r = ((p00 ushr 16) and 0xFF) + ((p01 ushr 16) and 0xFF) + ((p02 ushr 16) and 0xFF) +
                    ((p10 ushr 16) and 0xFF) + ((p11 ushr 16) and 0xFF) + ((p12 ushr 16) and 0xFF) +
                    ((p20 ushr 16) and 0xFF) + ((p21 ushr 16) and 0xFF) + ((p22 ushr 16) and 0xFF)
                g = ((p00 ushr 8) and 0xFF) + ((p01 ushr 8) and 0xFF) + ((p02 ushr 8) and 0xFF) +
                    ((p10 ushr 8) and 0xFF) + ((p11 ushr 8) and 0xFF) + ((p12 ushr 8) and 0xFF) +
                    ((p20 ushr 8) and 0xFF) + ((p21 ushr 8) and 0xFF) + ((p22 ushr 8) and 0xFF)
                b = (p00 and 0xFF) + (p01 and 0xFF) + (p02 and 0xFF) +
                    (p10 and 0xFF) + (p11 and 0xFF) + (p12 and 0xFF) +
                    (p20 and 0xFF) + (p21 and 0xFF) + (p22 and 0xFF)
                nxt[y * w + x] = (0xFF shl 24) or ((r / 9) shl 16) or ((g / 9) shl 8) or (b / 9)
            }
        }
        val tmp = cur
        cur = nxt
        nxt = tmp
    }
    bitmap.setPixels(cur, 0, w, 0, 0, w, h)
}

private fun captureLowResSurface(surfaceView: SurfaceView, handler: Handler, onResult: (ImageBitmap) -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val surface = surfaceView.holder?.surface ?: return
    if (!surface.isValid || surfaceView.width <= 0 || surfaceView.height <= 0) return
    val target = runCatching { Bitmap.createBitmap(48, 27, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return
    runCatching {
        PixelCopy.request(
            surfaceView,
            target,
            { code ->
                if (code == PixelCopy.SUCCESS) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                        softenLowResBitmap(target)
                    }
                    onResult(target.asImageBitmap())
                } else {
                    target.recycle()
                }
            },
            handler,
        )
    }.onFailure { target.recycle() }
}

/**
 * 计算视频画面在容器内的真实绘制矩形：
 * - [cropped] 为 true 时等比放大并居中裁切（object-fit: cover）；
 * - [cropped] 为 false 时始终按真实比例居中适配（object-fit: contain），容器比例与视频不一致时留黑边，绝不拉伸变形。
 */
internal fun mvVideoFitRect(containerW: Int, containerH: Int, videoRatio: Float, cropped: Boolean): IntRect {
    val w = containerW.coerceAtLeast(1)
    val h = containerH.coerceAtLeast(1)
    val safeRatio = if (videoRatio.isFinite() && videoRatio > 0.1f) videoRatio else 16f / 9f
    val viewRatio = w.toFloat() / h
    val cw: Int
    val ch: Int
    if (cropped) {
        if (viewRatio > safeRatio) {
            cw = w
            ch = (w / safeRatio).roundToInt().coerceAtLeast(h)
        } else {
            ch = h
            cw = (h * safeRatio).roundToInt().coerceAtLeast(w)
        }
    } else {
        if (viewRatio > safeRatio) {
            ch = h
            cw = (h * safeRatio).roundToInt().coerceIn(1, w)
        } else {
            cw = w
            ch = (w / safeRatio).roundToInt().coerceIn(1, h)
        }
    }
    val l = (w - cw) / 2
    val t = (h - ch) / 2
    return IntRect(l, t, l + cw, t + ch)
}

/**
 * 视频容器：完整画面时始终按真实宽高比居中（容器比例不一致时留黑边，小窗绝不拉伸变形）；
 * 铺满裁剪（object-fit: cover）时等比放大 SurfaceView 并居中裁切，切换铺满或旋转时始终复用同一个 SurfaceView。
 */
private class MvVideoSurfaceContainer(context: Context) : FrameLayout(context) {
    val surfaceView: SurfaceView = SurfaceView(context)
    private var videoRatio: Float = 16f / 9f
    private var cropped: Boolean = false

    init {
        clipChildren = true
        clipToPadding = true
        addView(surfaceView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun updateScale(ratio: Float, crop: Boolean) {
        val safe = if (ratio.isFinite() && ratio > 0.1f) ratio else 16f / 9f
        if (abs(safe - videoRatio) < 0.001f && crop == cropped) return
        videoRatio = safe
        cropped = crop
        requestLayout()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val rect = mvVideoFitRect(right - left, bottom - top, videoRatio, cropped)
        surfaceView.layout(rect.left, rect.top, rect.right, rect.bottom)
    }
}

@Composable
private fun MvFrame(
    mv: MvController,
    s: MvShow,
    on: Boolean,
    wide: Boolean,
    ratio: Float,
    cropped: Boolean,
    loading: Boolean,
    onSurface: (SurfaceView?) -> Unit,
) {
    val palette = LocalPalette.current
    val previewFrame = LocalMvPreviewFrame.current
    val motionEnabled = LocalMvMotionOverride.current ?: animated()

    if (on) {
        if (previewFrame != null) {
            Layout(
                content = { Box(Modifier.fillMaxSize().testTag("mv.video.surface")) { previewFrame() } },
                modifier = Modifier.fillMaxSize().clipToBounds(),
            ) { measurables, c ->
                val w = c.maxWidth.coerceAtLeast(1)
                val h = c.maxHeight.coerceAtLeast(1)
                val rect = mvVideoFitRect(w, h, ratio, cropped)
                val p = measurables.first().measure(Constraints.fixed(rect.width, rect.height))
                layout(w, h) { p.place(rect.left, rect.top) }
            }
        } else {
            AndroidView(
                factory = { ctx ->
                    MvVideoSurfaceContainer(ctx).also { container ->
                        container.updateScale(ratio, cropped)
                        onSurface(container.surfaceView)
                        mv.attach(container.surfaceView)
                    }
                },
                update = { container ->
                    container.updateScale(ratio, cropped)
                },
                onRelease = { container ->
                    onSurface(null)
                    mv.detach(container.surfaceView)
                },
                modifier = Modifier.fillMaxSize().clearAndSetSemantics { },
            )
        }
    }

    // 出画面前或竖屏放不了时显示封面；横屏放不了时背景已铺满，不再画多余方框
    val showCover = (!s.seen && on) || (!on && !wide)
    val cover by animateFloatAsState(
        targetValue = if (showCover) 1f else 0f,
        animationSpec = if (!showCover && motionEnabled) tween(320) else snap(),
        label = "MvCover",
    )
    if (cover > 0f) {
        Box(Modifier.fillMaxSize().alpha(cover), contentAlignment = Alignment.Center) {
            if (!on) {
                CoverArtwork(
                    artwork = s.track.artwork,
                    size = DesignTokens.Layout.folderListMaxDp,
                    cornerRadius = 0.dp,
                    coverUrl = s.track.coverUrl,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                MvBlur(s.track, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(palette.bg.copy(alpha = 0.35f)))
                CoverArtwork(
                    artwork = s.track.artwork,
                    size = DesignTokens.Layout.updateGateRingDp,
                    cornerRadius = DesignTokens.Layout.spaceXlDp,
                    coverUrl = s.track.coverUrl,
                )
            }
        }
    }

    if (loading) {
        val note = if (s.phase == MvPhase.HUSHING) "正在请${s.far}停下…" else ""
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .padding(DesignTokens.Layout.space2xlDp)
                    .semantics(mergeDescendants = true) {
                        liveRegion = LiveRegionMode.Polite
                        if (note.isEmpty()) contentDescription = "正在加载 MV"
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
            ) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = DesignTokens.Layout.space2xsDp,
                    modifier = Modifier.size(DesignTokens.Layout.space5xlDp),
                )
                if (note.isNotEmpty()) {
                    Text(note, color = Color.White, fontSize = DesignTokens.TypeSize.caption)
                }
            }
        }
    }
}

/** 放不了、断流、音箱没停、流量提醒：无外框直接排版，保留原有按钮与文案。 */
@Composable
private fun MvSaid(mv: MvController, s: MvShow, centered: Boolean) {
    val palette = LocalPalette.current
    val title = when (s.phase) {
        MvPhase.BLOCKED -> "这里放不了这个 MV"
        MvPhase.HELD -> "MV 还没开始放"
        MvPhase.ASKING -> "用流量看 MV？"
        else -> "MV 停下了"
    }
    val text = if (s.phase != MvPhase.ASKING) {
        if (s.songResumed) "${s.why}歌接着放，不受影响。" else s.why
    } else {
        val mb = (s.item?.size ?: 0L) / 1_000_000.0
        val size = if (mb >= 1000) "约 %.1f GB".format(mb / 1000) else if (mb > 0) "约 ${maxOf(1, mb.roundToInt())} MB" else "可能比较大"
        "你现在不在家里的网络，这个 MV $size。同意一次，以后不再问。"
    }
    Column(
        modifier = Modifier
            .widthIn(max = DesignTokens.Layout.updateGateMaxWidthDp)
            .verticalScroll(rememberScrollState())
            .semantics { liveRegion = LiveRegionMode.Assertive }
            .testTag("mv.said"),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp),
    ) {
        Text(
            text = title,
            color = palette.inkBright,
            fontSize = if (centered) DesignTokens.TypeSize.folderHeading else DesignTokens.TypeSize.sheetTitle,
            fontWeight = FontWeight.SemiBold,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
        )
        Text(
            text = text,
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.body,
            lineHeight = DesignTokens.TypeSize.bodyLineHeight,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
        )
        Row(
            modifier = Modifier.padding(top = DesignTokens.Layout.spaceLgDp),
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp),
        ) {
            when (s.phase) {
                MvPhase.ASKING -> PwaButton("看 MV", mv::agree, PwaBtnKind.Primary)
                MvPhase.BLOCKED -> Unit
                else -> PwaButton("重试", mv::retry, PwaBtnKind.Primary)
            }
            PwaButton(
                if (s.phase == MvPhase.ASKING) "先不看" else "回到歌曲",
                mv::close,
                if (s.phase == MvPhase.BLOCKED) PwaBtnKind.Primary else PwaBtnKind.Default,
            )
        }
    }
}

/** 原地轻提示条（如无热评或设置中已关闭），2.2 秒自动消失，不遮挡视频。 */
@Composable
private fun MvTipBanner(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .widthIn(max = DesignTokens.Layout.dockCapsuleMaxWidthDp + DesignTokens.Layout.spaceLgDp)
            .clip(RoundedCornerShape(DesignTokens.Layout.folderPanelRadiusDp))
            .background(DesignTokens.NightPalette.bg.copy(alpha = 0.72f))
            .padding(
                horizontal = DesignTokens.Layout.space3xlDp,
                vertical = DesignTokens.Layout.folderTagRadiusDp,
            )
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("mv.tip"),
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = DesignTokens.TypeSize.folderBody,
            lineHeight = DesignTokens.TypeSize.folderBodyLineHeight,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun mvItemFacts(v: MvItem, playable: Boolean): String = listOfNotNull(
    MvRules.sharpness(v.width, v.height),
    v.container.uppercase(),
    if (v.durationMs > 0) formatDuration(v.durationMs) else null,
    if (playable) null else "这台手机放不了",
).filter { it.isNotBlank() }.joinToString(" · ")

@Composable
private fun MvChoices(
    mv: MvController,
    s: MvShow,
    canManage: Boolean,
    onManage: () -> Unit,
    onDone: () -> Unit,
) {
    val palette = LocalPalette.current
    Column(Modifier.verticalScroll(rememberScrollState())) {
        s.items.forEach { v ->
            val fits = remember(v) { mv.playable(v) }
            val facts = remember(v, fits) { mvItemFacts(v, fits) }
            SheetOptionRow(
                selected = v.id == s.item?.id,
                onClick = if (fits) ({ onDone(); mv.swap(v) }) else null,
                modifier = if (fits) Modifier else Modifier.alpha(0.5f),
            ) {
                TfVectorIcon(TfIcon.Film, palette.ink2, size = DesignTokens.Layout.chipRadiusDp)
                Spacer(Modifier.width(DesignTokens.Layout.spaceXlDp))
                Column(Modifier.weight(1f)) {
                    Text(v.name, color = palette.ink, fontSize = DesignTokens.TypeSize.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(facts, color = palette.ink3, fontSize = DesignTokens.TypeSize.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (canManage) {
            SheetOptionRow(
                selected = false,
                onClick = onManage,
                modifier = Modifier.testTag("mv.choices.manage"),
            ) {
                SvgPathIcon(SWAP_PATH, palette.ink2, size = DesignTokens.Layout.chipRadiusDp)
                Spacer(Modifier.width(DesignTokens.Layout.spaceXlDp))
                Column(Modifier.weight(1f)) {
                    Text("指定或取消", color = palette.ink, fontSize = DesignTokens.TypeSize.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("改过以后，大家看到的都是新的", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** 管理员改配抽屉：指定、更换、取消或恢复自动 MV，流程和文案逐字对齐网页 Picker。 */
@Composable
internal fun MvPickerSheet(
    mv: MvController,
    track: Track,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit,
) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    val trackId = track.libraryNumber()
    var query by remember(track.id) { mutableStateOf(track.title.take(100)) }
    var mine by remember(track.id) { mutableStateOf<List<MvItem>?>(null) }
    var found by remember(track.id) { mutableStateOf<MvPoolResult?>(null) }
    var searchedOnce by remember(track.id) { mutableStateOf(false) }
    var busy by remember(track.id) { mutableStateOf(false) }
    var error by remember(track.id) { mutableStateOf("") }

    BackHandler(enabled = true) {
        if (!busy) onDismiss()
    }

    LaunchedEffect(track.id, trackId) {
        if (trackId == null) {
            error = "这首歌不能指定 MV。"
            return@LaunchedEffect
        }
        try {
            mine = mv.loadItemsForAdmin(trackId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message?.ifBlank { null } ?: "读取 MV 失败，请重试。"
        }
    }

    LaunchedEffect(track.id, query) {
        if (searchedOnce) {
            delay(220L)
        } else {
            searchedOnce = true
        }
        try {
            val res = mv.searchPool(query.trim())
            found = res
            error = ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message?.ifBlank { null } ?: "读取视频列表失败，请重试。"
        }
    }

    fun save(video: Long?, toast: String) {
        if (busy || trackId == null) return
        busy = true
        error = ""
        scope.launch {
            try {
                mv.updateMvForTrack(trackId, video)
                busy = false
                onSaved(toast)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                busy = false
                error = e.message?.ifBlank { null } ?: "保存 MV 失败，请重试。"
            }
        }
    }

    GlassBottomSheet(
        visible = true,
        title = "《${track.title}》的 MV",
        onDismiss = { if (!busy) onDismiss() },
    ) {
        val currentMine = mine
        val currentFound = found
        val mineIds = remember(currentMine) { currentMine?.map { it.id }?.toSet().orEmpty() }
        val others = remember(currentFound, mineIds) {
            currentFound?.items?.filter { it.id !in mineIds }.orEmpty()
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .testTag("mv.picker"),
        ) {
            if (!currentMine.isNullOrEmpty()) {
                Text(
                    text = if (currentMine.first().auto) "现在用的，自动配上" else "现在用的，手动指定",
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.caption,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(
                        top = DesignTokens.Layout.space2xsDp,
                        bottom = DesignTokens.Layout.spaceSmDp,
                    ),
                )
                currentMine.forEach { v ->
                    MvPickerVideoRow(
                        item = v,
                        selected = true,
                        playable = remember(v) { mv.playable(v) },
                        enabled = !busy,
                        onClick = { save(v.id, "《${track.title}》的 MV 换成了「${v.name}」") },
                    )
                }
            }

            Text(
                text = "换成别的视频",
                color = palette.ink2,
                fontSize = DesignTokens.TypeSize.caption,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(
                    top = if (!currentMine.isNullOrEmpty()) DesignTokens.Layout.space2xlDp else DesignTokens.Layout.space2xsDp,
                    bottom = DesignTokens.Layout.spaceSmDp,
                ),
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DesignTokens.Layout.folderChildArtDp)
                    .clip(RoundedCornerShape(DesignTokens.Layout.space2xlDp))
                    .background(palette.ink.copy(alpha = 0.08f))
                    .padding(horizontal = DesignTokens.Layout.space3xlDp),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = query,
                    onValueChange = { if (!busy) query = it.take(100) },
                    enabled = !busy,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = palette.ink,
                        fontSize = DesignTokens.TypeSize.body,
                    ),
                    cursorBrush = SolidColor(palette.stone),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = "按文件名找视频" }
                        .testTag("mv.picker.search"),
                    decorationBox = { inner ->
                        if (query.isEmpty()) {
                            Text(
                                text = "按文件名找",
                                color = palette.ink3,
                                fontSize = DesignTokens.TypeSize.body,
                            )
                        }
                        inner()
                    },
                )
            }

            Spacer(Modifier.height(DesignTokens.Layout.spaceMdDp))

            if (error.isNotBlank()) {
                Text(
                    text = error,
                    color = palette.bad,
                    fontSize = DesignTokens.TypeSize.caption,
                    modifier = Modifier
                        .padding(vertical = DesignTokens.Layout.spaceXsDp)
                        .semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }

            if (currentFound == null && error.isBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = DesignTokens.Layout.folderEmptyPadDp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = palette.ink2,
                        strokeWidth = DesignTokens.Layout.space2xsDp,
                        modifier = Modifier.size(DesignTokens.Layout.folderEmptyPadDp),
                    )
                }
            }

            others.forEach { v ->
                MvPickerVideoRow(
                    item = v,
                    selected = false,
                    playable = remember(v) { mv.playable(v) },
                    enabled = !busy,
                    onClick = { save(v.id, "《${track.title}》的 MV 换成了「${v.name}」") },
                )
            }

            if (currentFound != null && others.isEmpty()) {
                val trimmed = query.trim()
                val emptyText = when {
                    currentFound.total == 0 -> "还没有扫到视频。"
                    trimmed.isNotEmpty() -> "没有别的文件名带“$trimmed”的视频，换个词试试。"
                    else -> "没有别的视频了。"
                }
                Text(
                    text = emptyText,
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.caption,
                    lineHeight = DesignTokens.TypeSize.captionLineHeight,
                    modifier = Modifier.padding(vertical = DesignTokens.Layout.spaceMdDp),
                )
            }

            if (currentFound != null && others.size >= 50) {
                Text(
                    text = "只列出前 50 个，多打几个字能更快找到。",
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.caption,
                    lineHeight = DesignTokens.TypeSize.captionLineHeight,
                    modifier = Modifier.padding(vertical = DesignTokens.Layout.spaceXsDp),
                )
            }
        }

        if (currentMine != null && (currentMine.isNotEmpty() || currentMine.none { it.auto })) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = DesignTokens.Layout.spaceLgDp),
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
            ) {
                if (currentMine.isNotEmpty()) {
                    PwaButton(
                        text = "不要 MV",
                        onClick = { save(0L, "《${track.title}》不再显示 MV") },
                        kind = PwaBtnKind.Quiet,
                        enabled = !busy,
                    )
                }
                if (currentMine.none { it.auto }) {
                    PwaButton(
                        text = "恢复自动",
                        onClick = { save(null, "《${track.title}》恢复自动配 MV") },
                        kind = PwaBtnKind.Quiet,
                        enabled = !busy,
                    )
                }
            }
        }
    }
}

@Composable
private fun MvPickerVideoRow(
    item: MvItem,
    selected: Boolean,
    playable: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val facts = remember(item, playable) { mvItemFacts(item, playable) }
    SheetOptionRow(
        selected = selected,
        onClick = if (enabled) onClick else null,
        modifier = if (enabled) Modifier else Modifier.alpha(0.5f),
    ) {
        TfVectorIcon(TfIcon.Film, palette.ink2, size = DesignTokens.Layout.chipRadiusDp)
        Spacer(Modifier.width(DesignTokens.Layout.spaceXlDp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.name,
                color = palette.ink,
                fontSize = DesignTokens.TypeSize.body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (facts.isNotBlank()) {
                Text(
                    text = facts,
                    color = palette.ink3,
                    fontSize = DesignTokens.TypeSize.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
