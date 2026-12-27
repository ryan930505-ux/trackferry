package com.trackferry.nativeapp.ui

import android.animation.ValueAnimator
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.model.CommentItem
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import androidx.compose.animation.core.CubicBezierEasing

private data class FloatingBubbleState(
    val key: Int,
    val comment: CommentItem,
    val xFraction: Float,
    val bornSec: Float,
    val lifeSec: Float,
)

private val BUBBLE_SPOTS = floatArrayOf(0.04f, 0.42f, 0.18f, 0.56f, 0.08f, 0.32f, 0.50f, 0.24f)
private val BubbleRiseEasing = CubicBezierEasing(0.3f, 0.1f, 0.5f, 1f)
internal val CommentBubbleShape = RoundedCornerShape(
    topStart = DesignTokens.Layout.folderPanelRadiusDp,
    topEnd = DesignTokens.Layout.folderPanelRadiusDp,
    bottomEnd = DesignTokens.Layout.folderPanelRadiusDp,
    bottomStart = DesignTokens.Layout.spaceSmDp,
)

private val YEAR_REGEX = Regex("(19|20)\\d{2}")

internal fun commentGlyphCount(text: String): Int = text.count { !it.isWhitespace() }

/** 短评优先飘出，长评排在后面（对齐 `Comments.tsx:inOrder`）。 */
internal fun orderCommentsForOverlay(comments: List<CommentItem>): List<CommentItem> {
    val short = comments.filter { commentGlyphCount(it.content) <= 120 }
    val long = comments.filter { commentGlyphCount(it.content) > 120 }
    return short + long
}

private fun bubbleRiseLifeSec(comment: CommentItem): Float =
    (8f + commentGlyphCount(comment.content) / 14f).coerceIn(9f, 14f)

internal fun extractCommentYear(timeLabel: String): String {
    val trimmed = timeLabel.trim()
    if (trimmed.isEmpty()) return ""
    return YEAR_REGEX.find(trimmed)?.value ?: trimmed
}

/**
 * 格式化点赞数（对齐 `Comments.tsx:likes`）：3.2万、12万、1,234。
 */
internal fun formatLikesCount(n: Int): String = when {
    n >= 100_000_000 -> {
        val v = n / 100_000_000.0
        val s = String.format(Locale.US, "%.1f", v).removeSuffix(".0")
        "${s}亿"
    }
    n >= 10_000 -> {
        val v = n / 10_000.0
        val s = if (n >= 100_000) {
            String.format(Locale.US, "%.0f", v)
        } else {
            String.format(Locale.US, "%.1f", v).removeSuffix(".0")
        }
        "${s}万"
    }
    else -> String.format(Locale.US, "%,d", n)
}

/**
 * 点开一条热评后的高对比展开卡片（播放页气泡与 MV 竖屏/横屏弹幕共用）：
 * 暖白/深青高对比底、可滚全文（上限 42% 屏高）、作者 + 点赞 + 年份 +「全部热评 N」入口。
 */
@Composable
internal fun LitCommentCard(
    comment: CommentItem,
    totalCount: Long,
    onDismiss: () -> Unit,
    onOpenAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val maxBodyHeight = (DesignTokens.Layout.hairlineDp * (screenHeightDp * 0.42f).coerceAtLeast(120f))
    val litCardBg = if (palette.isDark) DesignTokens.PaperPalette.bg.copy(alpha = 0.97f) else DesignTokens.MistPalette.ink
    val litInkPrimary = if (palette.isDark) DesignTokens.NightPalette.inkInv else DesignTokens.NightPalette.ink
    val litInkSecondary = litInkPrimary.copy(alpha = 0.66f)
    val litBorderColor = Color.White.copy(alpha = if (palette.isDark) 0.50f else 0.16f)
    val pillBg = if (palette.isDark) DesignTokens.NightPalette.inkInv else DesignTokens.PaperPalette.bg
    val pillInk = if (palette.isDark) DesignTokens.NightPalette.ink else DesignTokens.NightPalette.inkInv
    val yearText = remember(comment.timeLabel) { extractCommentYear(comment.timeLabel) }
    val totalFormatted = remember(totalCount) { String.format(Locale.US, "%,d", totalCount) }

    Box(
        modifier = modifier
            .shadow(
                elevation = DesignTokens.Layout.space2xlDp,
                shape = CommentBubbleShape,
                ambientColor = Color.Black.copy(alpha = if (palette.isDark) 0.30f else 0.10f),
                spotColor = Color.Black.copy(alpha = if (palette.isDark) 0.36f else 0.12f),
            )
            .clip(CommentBubbleShape)
            .background(litCardBg)
            .border(
                width = DesignTokens.Glass.borderWidth,
                color = litBorderColor,
                shape = CommentBubbleShape,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = DesignTokens.Layout.space2xlDp,
                vertical = DesignTokens.Layout.spaceXlDp,
            ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxBodyHeight)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = comment.content,
                    color = litInkPrimary,
                    fontSize = DesignTokens.TypeSize.body,
                    lineHeight = DesignTokens.TypeSize.body * 1.7f,
                )
            }
            Spacer(Modifier.height(DesignTokens.Layout.spaceMdDp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
            ) {
                Text(
                    text = comment.author.ifBlank { "网易云用户" },
                    color = litInkPrimary,
                    fontSize = DesignTokens.TypeSize.folderTiny,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (comment.likeCount > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TfVectorIcon(
                            icon = TfIcon.HeartFilled,
                            tint = palette.heart,
                            size = DesignTokens.Layout.folderPillRadiusDp,
                        )
                        Spacer(Modifier.width(DesignTokens.Layout.spaceXsDp))
                        Text(
                            text = formatLikesCount(comment.likeCount),
                            color = litInkSecondary,
                            fontSize = DesignTokens.TypeSize.folderTiny,
                        )
                    }
                }
                if (yearText.isNotBlank()) {
                    Text(
                        text = yearText,
                        color = litInkSecondary,
                        fontSize = DesignTokens.TypeSize.folderTiny,
                    )
                }
            }
            Spacer(Modifier.height(DesignTokens.Layout.spaceLgDp))
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(pillBg)
                    .clickable(role = Role.Button, onClick = onOpenAll)
                    .padding(
                        horizontal = DesignTokens.Layout.folderGlyphSmallDp,
                        vertical = DesignTokens.Layout.spaceSmDp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
            ) {
                Text(
                    text = "全部热评",
                    color = pillInk,
                    fontSize = DesignTokens.TypeSize.folderSmall,
                    fontWeight = FontWeight.Medium,
                )
                if (totalCount > 0) {
                    Text(
                        text = totalFormatted,
                        color = pillInk.copy(alpha = 0.65f),
                        fontSize = DesignTokens.TypeSize.folderSmall,
                    )
                }
            }
        }
    }
}

/**
 * 热评飘浮气泡叠层（严格对齐 `Comments.tsx:78-135` + `comments.css:1-51`）：
 * - 播放页在靠右区域升起（`wideRange = false`），不压左侧歌词；
 * - MV 竖屏没有歌词占左边，横跨整个气泡区升起（`wideRange = true`，对齐 `mv.css` `.mv-tall .bub-track`）；
 * - 位置与透明度只在布局/绘制阶段读 `elapsedSec`，零高频组合重组；
 * - 关动效时原地淡入淡出，不做位移和摇摆。
 */
@Composable
internal fun CommentBubblesOverlay(
    trackKey: String,
    comments: List<CommentItem>,
    paused: Boolean,
    onOpenAllComments: (at: String?) -> Unit,
    modifier: Modifier = Modifier,
    totalCount: Long = comments.size.toLong(),
    wideRange: Boolean = false,
    apart: Boolean = false,
    reducedMotion: Boolean = !ValueAnimator.areAnimatorsEnabled(),
    onLitChanged: (Boolean) -> Unit = {},
    dismissSignal: Int = 0,
) {
    val palette = LocalPalette.current
    val density = LocalDensity.current
    val tabActive = LocalTabActive.current
    val latestOnLitChanged by rememberUpdatedState(onLitChanged)

    val ordered = remember(trackKey, comments) { orderCommentsForOverlay(comments) }
    var elapsedSec by remember(trackKey) { mutableFloatStateOf(0f) }
    var nextCommentIdx by remember(trackKey) { mutableIntStateOf(0) }
    var nextKey by remember(trackKey) { mutableIntStateOf(0) }
    var litKey by remember(trackKey) { mutableStateOf<Int?>(null) }
    val activeBubbles = remember(trackKey) { mutableStateListOf<FloatingBubbleState>() }

    LaunchedEffect(dismissSignal) {
        if (dismissSignal > 0) litKey = null
    }
    LaunchedEffect(litKey) { latestOnLitChanged(litKey != null) }
    DisposableEffect(Unit) {
        onDispose { latestOnLitChanged(false) }
    }

    val still = !tabActive || paused || litKey != null
    var areaHeightDp by remember { mutableFloatStateOf(300f) }

    LaunchedEffect(trackKey, still, ordered, apart, reducedMotion) {
        if (ordered.isEmpty()) return@LaunchedEffect
        if (activeBubbles.isEmpty() && nextKey == 0) {
            val first = ordered[0]
            nextCommentIdx = 1
            nextKey = 1
            activeBubbles.add(
                FloatingBubbleState(
                    key = 0,
                    comment = first,
                    xFraction = BUBBLE_SPOTS[0],
                    bornSec = elapsedSec,
                    lifeSec = if (reducedMotion) 7f else bubbleRiseLifeSec(first),
                )
            )
        }
        if (still) return@LaunchedEffect

        var lastNanos = 0L
        var lastSpawnSec = elapsedSec
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos == 0L) {
                    lastNanos = frameNanos
                } else {
                    val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.06f)
                    elapsedSec += dt
                    lastNanos = frameNanos

                    activeBubbles.removeAll { elapsedSec - it.bornSec >= it.lifeSec }
                    val minGapSec = if (apart) maxOf(3.8f, 1100f / areaHeightDp.coerceAtLeast(120f)) else 3.8f
                    val maxAtOnce = if (reducedMotion) 1 else if (apart && areaHeightDp < 200f) 2 else 3
                    val newest = activeBubbles.lastOrNull()
                    val newestProgress = newest?.let { (elapsedSec - it.bornSec) / it.lifeSec } ?: 1f
                    if (activeBubbles.size < maxAtOnce && elapsedSec - lastSpawnSec >= minGapSec && (reducedMotion || newestProgress >= 0.38f)) {
                        lastSpawnSec = elapsedSec
                        val c = ordered[nextCommentIdx % ordered.size]
                        nextCommentIdx++
                        val k = nextKey++
                        val baseLife = if (reducedMotion) 7f else bubbleRiseLifeSec(c)
                        val safeLife = newest?.let { maxOf(baseLife, it.lifeSec) } ?: baseLife
                        activeBubbles.add(
                            FloatingBubbleState(
                                key = k,
                                comment = c,
                                xFraction = BUBBLE_SPOTS[k % BUBBLE_SPOTS.size],
                                bornSec = elapsedSec,
                                lifeSec = safeLife,
                            )
                        )
                    }
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .then(if (wideRange && litKey == null) Modifier.clipToBounds() else Modifier)
            .semantics { contentDescription = "网易云热评" },
    ) {
        val maxWpx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val maxHpx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val maxWdp = with(density) { maxWpx.toDp() }
        areaHeightDp = with(density) { maxHpx.toDp().value }
        val wobbleAmpPx = with(density) { DesignTokens.Layout.folderBarDp.toPx() }
        val litLiftPx = with(density) { DesignTokens.Layout.spaceSmDp.toPx() }
        val minBubbleW = DesignTokens.Layout.auroraPanelDp + DesignTokens.Layout.spaceXlDp
        val rightMinClamp = DesignTokens.Layout.updateGateRingDp + DesignTokens.Layout.spaceMdDp
        val wideMaxCap = DesignTokens.Layout.dockCapsuleMaxWidthDp + DesignTokens.Layout.spaceLgDp
        val defaultBubbleHPx = with(density) { DesignTokens.Layout.dockHeightDp.toPx() }
        val measuredHeights = remember(trackKey) { mutableMapOf<Int, Int>() }

        if (litKey != null) {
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

        activeBubbles.forEach { b ->
            val isLit = litKey == b.key
            val hasLit = litKey != null

            val startFrac = if (wideRange) b.xFraction * 0.75f else 0.34f + b.xFraction * 0.22f
            val bubbleMaxWidthDp = if (wideRange) {
                (maxWdp * (1f - startFrac)).coerceIn(minBubbleW, wideMaxCap)
            } else {
                (maxWdp * (0.64f - b.xFraction * 0.22f)).coerceIn(rightMinClamp, DesignTokens.Layout.folderListMinDp)
            }
            val maxXPx = (maxWpx - with(density) { bubbleMaxWidthDp.toPx() }).coerceAtLeast(0f)
            val wobblePeriod = if (b.key % 2 == 0) 5.5f else 6.5f
            val wobblePhase = if (b.key % 2 == 0) 0f else -2f

            val normalBg = if (palette.isDark) {
                DesignTokens.NightPalette.bg.copy(alpha = 0.86f)
            } else {
                Color.White.copy(alpha = 0.90f)
            }
            val normalBorderColor = if (palette.isDark) {
                Color.White.copy(alpha = 0.14f)
            } else {
                DesignTokens.MistPalette.ink.copy(alpha = 0.10f)
            }

            val dimBlurModifier = if (!isLit && hasLit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier.blur(DesignTokens.Layout.folderArtGapDp)
            } else {
                Modifier
            }

            if (isLit) {
                LitCommentCard(
                    comment = b.comment,
                    totalCount = totalCount,
                    onDismiss = { litKey = null },
                    onOpenAll = {
                        litKey = null
                        onOpenAllComments(b.comment.id)
                    },
                    modifier = Modifier
                        .offset {
                            val rawProgress = ((elapsedSec - b.bornSec) / b.lifeSec).coerceIn(0f, 1f)
                            val easedProgress = if (reducedMotion) 0.5f else BubbleRiseEasing.transform(rawProgress)
                            val baseYPx = maxHpx * (0.86f - easedProgress * 0.80f)
                            val yPx = (baseYPx - litLiftPx).coerceIn(maxHpx * 0.08f, maxHpx * 0.42f).roundToInt()
                            IntOffset(0, yPx)
                        }
                        .fillMaxWidth()
                        .zIndex(10f),
                )
            } else {
                Box(
                    modifier = Modifier
                        .onSizeChanged { sz ->
                            if (sz.height > 0) measuredHeights[b.key] = sz.height
                        }
                        .offset {
                            val t = elapsedSec
                            val rawProgress = ((t - b.bornSec) / b.lifeSec).coerceIn(0f, 1f)
                            val wobblePx = if (reducedMotion) {
                                0f
                            } else {
                                (sin((t + wobblePhase) * (2.0 * PI / wobblePeriod)) * wobbleAmpPx).toFloat()
                            }
                            val xPx = (maxWpx * startFrac + wobblePx).coerceIn(0f, maxXPx).roundToInt()
                            val yPx = if (reducedMotion) {
                                val bh = measuredHeights[b.key]?.toFloat() ?: defaultBubbleHPx
                                ((maxHpx - bh).coerceAtLeast(0f) * 0.45f).roundToInt()
                            } else if (wideRange) {
                                val easedProgress = BubbleRiseEasing.transform(rawProgress)
                                val bh = measuredHeights[b.key]?.toFloat() ?: defaultBubbleHPx
                                val travelH = (maxHpx - bh).coerceAtLeast(0f)
                                (travelH * (0.94f - easedProgress * 0.90f)).coerceIn(0f, travelH).roundToInt()
                            } else {
                                val easedProgress = BubbleRiseEasing.transform(rawProgress)
                                (maxHpx * (0.86f - easedProgress * 0.80f)).roundToInt()
                            }
                            IntOffset(xPx, yPx)
                        }
                        .widthIn(min = minBubbleW, max = bubbleMaxWidthDp)
                        .zIndex(1f)
                        .then(dimBlurModifier)
                        .graphicsLayer {
                            val rawProgress = ((elapsedSec - b.bornSec) / b.lifeSec).coerceIn(0f, 1f)
                            alpha = when {
                                hasLit -> 0.28f
                                reducedMotion -> when {
                                    rawProgress < 0.15f -> (rawProgress / 0.15f).coerceIn(0f, 1f)
                                    rawProgress <= 0.80f -> 1f
                                    else -> (1f - (rawProgress - 0.80f) / 0.20f).coerceIn(0f, 1f)
                                }
                                rawProgress < 0.09f -> (rawProgress / 0.09f).coerceIn(0f, 1f)
                                rawProgress <= 0.72f -> 1f - ((rawProgress - 0.09f) / 0.63f) * 0.08f
                                else -> (0.92f * (1f - (rawProgress - 0.72f) / 0.28f)).coerceIn(0f, 1f)
                            }
                        }
                        .shadow(
                            elevation = DesignTokens.Layout.spaceXsDp,
                            shape = CommentBubbleShape,
                            ambientColor = Color.Black.copy(alpha = if (palette.isDark) 0.30f else 0.10f),
                            spotColor = Color.Black.copy(alpha = if (palette.isDark) 0.36f else 0.12f),
                        )
                        .clip(CommentBubbleShape)
                        .background(normalBg)
                        .border(
                            width = DesignTokens.Glass.borderWidth,
                            color = normalBorderColor,
                            shape = CommentBubbleShape,
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { litKey = b.key },
                        ),
                ) {
                    Column(
                        modifier = Modifier.padding(
                            horizontal = DesignTokens.Layout.spaceXlDp,
                            vertical = DesignTokens.Layout.spaceMdDp,
                        ),
                    ) {
                        Text(
                            text = b.comment.content,
                            color = palette.ink.copy(alpha = 0.92f),
                            fontSize = DesignTokens.TypeSize.caption,
                            lineHeight = DesignTokens.TypeSize.caption * 1.5f,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                        ) {
                            Text(
                                text = b.comment.author.ifBlank { "网易云用户" },
                                color = palette.ink.copy(alpha = 0.56f),
                                fontSize = DesignTokens.TypeSize.folderTiny,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (b.comment.likeCount > 0) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TfVectorIcon(
                                        icon = TfIcon.HeartFilled,
                                        tint = palette.heart,
                                        size = DesignTokens.Layout.folderPillRadiusDp,
                                    )
                                    Spacer(Modifier.width(DesignTokens.Layout.spaceXsDp))
                                    Text(
                                        text = formatLikesCount(b.comment.likeCount),
                                        color = palette.ink.copy(alpha = 0.50f),
                                        fontSize = DesignTokens.TypeSize.folderTiny,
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
