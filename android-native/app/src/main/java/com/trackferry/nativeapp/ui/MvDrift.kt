package com.trackferry.nativeapp.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.model.CommentItem
import kotlin.math.roundToInt

internal const val MV_DRIFT_EVERY_SEC = 3.2f
internal const val MV_DRIFT_GAP_DP = 72f
internal const val MV_DRIFT_STAY_SEC = 7f
internal const val MV_DRIFT_MAX_CHARS = 26
internal const val MV_DRIFT_MAX_WIDTH_FRAC = 0.62f

/** 画面高 >= 560dp 三行，否则两行。 */
internal fun mvDriftLanes(heightDp: Float): Int = if (heightDp >= 560f) 3 else 2

/** 每秒走屏宽的 1/15，限制在 56 到 128 dp/s，所有行同速。 */
internal fun mvDriftSpeedDpPerSec(widthDp: Float): Float = (widthDp / 15f).coerceIn(56f, 128f)

/** 弹幕首行距顶（dp）：常规 72、矮屏 62，控件收起后 12，且始终让开顶部安全区（挖孔/状态栏）。 */
internal fun mvDriftFirstLaneTopDp(short: Boolean, controlsHidden: Boolean, topSafeDp: Float): Float =
    if (controlsHidden) {
        maxOf(topSafeDp, 12f)
    } else {
        maxOf(topSafeDp, if (short) 12f else 18f) + if (short) 50f else 54f
    }

/** 单行弹幕文案：压扁换行空白，超过 26 个字符截短。 */
internal fun mvDriftText(raw: String): String {
    val clean = raw.replace(Regex("\\s+"), " ").trim()
    val count = clean.codePointCount(0, clean.length)
    if (count <= MV_DRIFT_MAX_CHARS) return clean
    val end = clean.offsetByCodePoints(0, MV_DRIFT_MAX_CHARS)
    return clean.substring(0, end) + "…"
}

internal data class MvDriftItem(
    val key: Int,
    val comment: CommentItem,
    val text: String,
    val lane: Int,
    val bornSec: Float,
    val widthDp: Float,
    val calm: Boolean,
)

/**
 * 纯调度引擎：负责弹幕分行、防重叠、出屏回收、暂停冻结与关动效原地淡入淡出。
 * 与 Compose 解耦，单测可直接按步推进时间核验行为。
 */
internal class MvDriftEngine(
    private val comments: List<CommentItem>,
    private val viewportWidthDp: Float,
    private val viewportHeightDp: Float,
    private val calm: Boolean,
) {
    val lanes: Int = mvDriftLanes(viewportHeightDp)
    val speedDpPerSec: Float = mvDriftSpeedDpPerSec(viewportWidthDp)
    val maxItemWidthDp: Float = (viewportWidthDp * MV_DRIFT_MAX_WIDTH_FRAC).coerceAtLeast(120f)

    private val ordered: List<CommentItem> = orderCommentsForOverlay(comments)
    private val items = mutableListOf<MvDriftItem>()
    private var nextKey = 0
    private var lastSpawnSec = -MV_DRIFT_EVERY_SEC

    var clockSec: Float = 0f
        private set

    fun active(): List<MvDriftItem> = items.toList()

    /** 实际测量出条目宽度后回填，确保后续同行防追尾间距精准。 */
    fun updateWidth(key: Int, measuredWidthDp: Float) {
        if (measuredWidthDp <= 0f) return
        val idx = items.indexOfFirst { it.key == key }
        if (idx >= 0) {
            items[idx] = items[idx].copy(widthDp = measuredWidthDp.coerceAtMost(maxItemWidthDp))
        }
    }

    /** 条目当前左边缘 X（dp），常规模式从右往左，关动效时固定在行内位置。 */
    fun itemLeftDp(item: MvDriftItem, nowSec: Float = clockSec): Float {
        if (item.calm) return viewportWidthDp * (0.08f + 0.30f * item.lane)
        val age = (nowSec - item.bornSec).coerceAtLeast(0f)
        return viewportWidthDp - age * speedDpPerSec
    }

    /** 关动效模式下的淡入淡出透明度（7 秒：前 10% 淡入，后 12% 淡出）。 */
    fun calmAlpha(item: MvDriftItem, nowSec: Float = clockSec): Float {
        val progress = ((nowSec - item.bornSec) / MV_DRIFT_STAY_SEC).coerceIn(0f, 1f)
        return when {
            progress < 0.10f -> (progress / 0.10f).coerceIn(0f, 1f)
            progress <= 0.88f -> 1f
            else -> (1f - (progress - 0.88f) / 0.12f).coerceIn(0f, 1f)
        }
    }

    /** 推进 [dtSec] 秒，返回可见条目列表是否增减。 */
    fun step(dtSec: Float): Boolean {
        if (ordered.isEmpty() || viewportWidthDp <= 0f) return false
        clockSec += dtSec.coerceAtLeast(0f)
        var changed = false

        val beforeSize = items.size
        items.removeAll { item ->
            val age = clockSec - item.bornSec
            if (item.calm) {
                age >= MV_DRIFT_STAY_SEC
            } else {
                age * speedDpPerSec >= viewportWidthDp + item.widthDp
            }
        }
        if (items.size != beforeSize) changed = true

        if (clockSec - lastSpawnSec >= MV_DRIFT_EVERY_SEC - 1e-4f) {
            val lane = pickFreeLane()
            if (lane != null) {
                val key = nextKey++
                val comment = ordered[key % ordered.size]
                val text = mvDriftText(comment.content)
                val estWidth = estimateWidthDp(text, comment.likeCount > 0)
                items.add(
                    MvDriftItem(
                        key = key,
                        comment = comment,
                        text = text,
                        lane = lane,
                        bornSec = clockSec,
                        widthDp = estWidth,
                        calm = calm,
                    )
                )
                lastSpawnSec = clockSec
                changed = true
            }
        }
        return changed
    }

    private fun pickFreeLane(): Int? {
        for (i in 0 until lanes) {
            val lane = (nextKey + i) % lanes
            if (isLaneFree(lane)) return lane
        }
        return null
    }

    private fun isLaneFree(lane: Int): Boolean {
        val last = items.lastOrNull { it.lane == lane } ?: return true
        if (calm) return false
        val traveled = (clockSec - last.bornSec) * speedDpPerSec
        return traveled >= last.widthDp + MV_DRIFT_GAP_DP
    }

    private fun estimateWidthDp(text: String, hasLikes: Boolean): Float {
        val textDp = text.codePointCount(0, text.length) * 14.5f
        val likesDp = if (hasLikes) 58f else 0f
        return (textDp + likesDp + 32f).coerceIn(80f, maxItemWidthDp)
    }
}

private val DriftPillShape = RoundedCornerShape(
    topStart = DesignTokens.Layout.space2xlDp + DesignTokens.Layout.folderBarDp,
    topEnd = DesignTokens.Layout.space2xlDp + DesignTokens.Layout.folderBarDp,
    bottomEnd = DesignTokens.Layout.space2xlDp + DesignTokens.Layout.folderBarDp,
    bottomStart = DesignTokens.Layout.spaceSmDp,
)

/**
 * 横着看 MV 的热评弹幕层：
 * - 动画时钟只存在内部 `mutableFloatStateOf`，只在各弹幕条的 `graphicsLayer` 读取，外层 MV 页面零每帧重组；
 * - 暂停、后台、打开抽屉、点开一条时彻底停止帧循环；
 * - 避开顶部及左右挖孔安全区；点击任意一条停住并展开完整热评卡片，点「全部热评」打开共享热评抽屉。
 */
@Composable
internal fun MvDriftOverlay(
    trackKey: String,
    comments: List<CommentItem>,
    paused: Boolean,
    controlsHidden: Boolean,
    topSafeDp: Dp,
    startSafeDp: Dp,
    endSafeDp: Dp,
    onOpenAllComments: (at: String?) -> Unit,
    onLitChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    totalCount: Long = comments.size.toLong(),
    reducedMotion: Boolean = !ValueAnimator.areAnimatorsEnabled(),
    dismissSignal: Int = 0,
) {
    if (comments.isEmpty()) return
    val palette = LocalPalette.current
    val density = LocalDensity.current
    val tabActive = LocalTabActive.current
    val latestOnLitChanged by rememberUpdatedState(onLitChanged)

    var litKey by remember(trackKey) { mutableStateOf<Int?>(null) }
    LaunchedEffect(dismissSignal) {
        if (dismissSignal > 0) litKey = null
    }
    LaunchedEffect(litKey) { latestOnLitChanged(litKey != null) }
    DisposableEffect(Unit) {
        onDispose { latestOnLitChanged(false) }
    }

    val still = !tabActive || paused || litKey != null

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(start = startSafeDp, end = endSafeDp)
            .clipToBounds()
            .testTag("mv.drift")
            .semantics { contentDescription = "网易云热评" },
    ) {
        val viewWpx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val viewHpx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val viewWdp = with(density) { viewWpx.toDp().value }
        val viewHdp = with(density) { viewHpx.toDp().value }
        val short = viewHdp <= 480f

        val barHeight = if (short) DesignTokens.Layout.dockCapsuleRadiusDp else DesignTokens.Layout.folderRowIconDp
        val laneStepDp = if (short) DesignTokens.Layout.folderToolbarHeightDp else (DesignTokens.Layout.space6xlDp + DesignTokens.Layout.space2xlDp)
        val laneStepPx = with(density) { laneStepDp.toPx() }
        val targetFirstTopDp = mvDriftFirstLaneTopDp(short, controlsHidden, topSafeDp.value)
        val animatedFirstTopDp = animateFloatAsState(
            targetValue = targetFirstTopDp,
            animationSpec = if (reducedMotion) snap() else tween(500),
            label = "DriftTop",
        )
        val maxPillWidthDp = with(density) { (viewWpx * MV_DRIFT_MAX_WIDTH_FRAC).toDp() }

        val engine = remember(trackKey, comments, viewWdp.roundToInt(), viewHdp.roundToInt(), reducedMotion) {
            MvDriftEngine(comments, viewWdp, viewHdp, reducedMotion)
        }
        val activeItems = remember(engine) { mutableStateListOf<MvDriftItem>() }
        val clockSec = remember(engine) { mutableFloatStateOf(0f) }

        LaunchedEffect(engine) {
            litKey = null
            activeItems.clear()
            clockSec.floatValue = 0f
            if (engine.step(0f)) {
                activeItems.addAll(engine.active())
            }
        }

        LaunchedEffect(engine, still) {
            if (still) return@LaunchedEffect
            var lastNanos = 0L
            while (true) {
                withFrameNanos { now ->
                    if (lastNanos == 0L) {
                        lastNanos = now
                    } else {
                        val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.06f)
                        lastNanos = now
                        val listChanged = engine.step(dt)
                        clockSec.floatValue = engine.clockSec
                        if (listChanged) {
                            activeItems.clear()
                            activeItems.addAll(engine.active())
                        }
                    }
                }
            }
        }

        val hasLit = litKey != null
        val litItem = activeItems.firstOrNull { it.key == litKey }

        if (litItem != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(5f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { litKey = null },
                    ),
            )
        }

        // 弹幕底 rgb(9 15 18) 38%，无描边，文字带轻阴影
        val pillBg = DesignTokens.NightPalette.bg.copy(alpha = 0.38f)
        val pillInk = DesignTokens.NightPalette.ink.copy(alpha = 0.97f)
        val likesInk = DesignTokens.NightPalette.ink.copy(alpha = 0.80f)
        val padH = if (short) DesignTokens.Layout.spaceXlDp else DesignTokens.Layout.space2xlDp
        val textSize = if (short) DesignTokens.TypeSize.folderBody else DesignTokens.TypeSize.folderTitle
        val driftShadow = remember(density) {
            Shadow(
                color = Color.Black.copy(alpha = 0.60f),
                offset = Offset(0f, with(density) { DesignTokens.Layout.hairlineDp.toPx() }),
                blurRadius = with(density) { DesignTokens.Layout.folderBarDp.toPx() },
            )
        }

        activeItems.forEach { item ->
            val isThisLit = litKey == item.key
            Row(
                modifier = Modifier
                    .offset {
                        val leftPx = engine.itemLeftDp(item, clockSec.floatValue) * density.density
                        val topPx = animatedFirstTopDp.value * density.density + item.lane * laneStepPx
                        IntOffset(leftPx.roundToInt(), topPx.roundToInt())
                    }
                    .height(barHeight)
                    .widthIn(max = maxPillWidthDp)
                    .onSizeChanged { sz ->
                        if (sz.width > 0) {
                            engine.updateWidth(item.key, sz.width / density.density)
                        }
                    }
                    .graphicsLayer {
                        val t = clockSec.floatValue
                        alpha = when {
                            isThisLit -> 0f
                            hasLit -> 0.35f
                            item.calm -> engine.calmAlpha(item, t)
                            else -> 1f
                        }
                    }
                    .clip(DriftPillShape)
                    .background(pillBg)
                    .clickable(
                        enabled = !isThisLit,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = { litKey = item.key },
                    )
                    .padding(horizontal = padH)
                    .testTag("mv.drift.item.${item.key}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp),
            ) {
                Text(
                    text = item.text,
                    color = pillInk,
                    style = TextStyle(fontSize = textSize, shadow = driftShadow),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (item.comment.likeCount > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TfVectorIcon(
                            icon = TfIcon.HeartFilled,
                            tint = palette.heart,
                            size = DesignTokens.Layout.folderPillRadiusDp,
                        )
                        Spacer(Modifier.width(DesignTokens.Layout.spaceXsDp))
                        Text(
                            text = formatLikesCount(item.comment.likeCount),
                            color = likesInk,
                            fontSize = DesignTokens.TypeSize.micro,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (litItem != null) {
            val cardMaxDp = minOf(
                DesignTokens.Layout.controlPlayMaxWidthDp + DesignTokens.Layout.folderTreeToggleDp,
                (with(density) { viewWpx.toDp() } - DesignTokens.Layout.folderResumeHeightDp).coerceAtLeast(DesignTokens.Layout.folderListMinDp),
            )
            val cardWidthPx = with(density) { cardMaxDp.toPx() }
            val padSidePx = with(density) { (if (short) DesignTokens.Layout.space3xlDp else DesignTokens.Layout.space4xlDp).toPx() }
            val anchorXPx = engine.itemLeftDp(litItem, clockSec.floatValue) * density.density
            val clampedXPx = anchorXPx.coerceIn(padSidePx, (viewWpx - cardWidthPx - padSidePx).coerceAtLeast(padSidePx))
            val topPx = (targetFirstTopDp * density.density).roundToInt()

            LitCommentCard(
                comment = litItem.comment,
                totalCount = totalCount,
                onDismiss = { litKey = null },
                onOpenAll = {
                    val id = litItem.comment.id
                    litKey = null
                    onOpenAllComments(id)
                },
                modifier = Modifier
                    .offset { IntOffset(clampedXPx.roundToInt(), topPx) }
                    .widthIn(max = cardMaxDp)
                    .zIndex(10f),
            )
        }
    }
}
