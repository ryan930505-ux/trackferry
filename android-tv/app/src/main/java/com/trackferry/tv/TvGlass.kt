package com.trackferry.tv

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import kotlin.math.abs

/** 全站统一焦点光环色：纯净柔白，不与任何专辑封面抢戏，暗底彩底皆一眼明确。 */
internal val FocusRing = Color(0xF0F6F8FB)

/** 更新提醒小圆点等语义提示暖色（不用于焦点描边）。 */
internal val FocusAmber = Color(0xFFF2B134)

/** 弹窗全屏暗幕遮罩色，彻底压住背景干扰，保证弹窗文字锐利可读。 */
internal val DialogScrim = Color(0xD204060A)

/** 关闭时焦点和选中直接到位，不走动画，供低端电视保持流畅。 */
internal val LocalGlassEffects = staticCompositionLocalOf { true }

/** 彻底清除 tv.material3.Surface 默认的按压灰底、禁用灰底与默认外边框。 */
@Composable
internal fun clearSurfaceColors(
    content: Color = Ink,
    focusedContent: Color = content,
    disabledContent: Color = content,
) = ClickableSurfaceDefaults.colors(
    containerColor = Color.Transparent,
    contentColor = content,
    focusedContainerColor = Color.Transparent,
    focusedContentColor = focusedContent,
    pressedContainerColor = Color.Transparent,
    pressedContentColor = focusedContent,
    disabledContainerColor = Color.Transparent,
    disabledContentColor = disabledContent,
)

/** tv 的 Surface 会按自己的外形裁掉里面的内容；封面放在里面又要往外散光时用它，四周让出光的位置。 */
internal val OpenShape: Shape = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val out = 28f * density.density
        return Outline.Rectangle(Rect(-out, -out, size.width + out, size.height + out))
    }
}

@Composable
internal fun clearSurfaceBorder() = ClickableSurfaceDefaults.border(
    border = Border.None,
    focusedBorder = Border.None,
    pressedBorder = Border.None,
    disabledBorder = Border.None,
    focusedDisabledBorder = Border.None,
)

/** 纯正中性深黑基底，不把封面染色拖偏成青灰。 */
internal val StageVoid = Color(0xFF0B0B0E)

/**
 * 浮在别的内容上面的弹层底：只有一层实底，不描边、不叠玻璃。
 * 页面上的内容不用它，直接铺在背景上。
 */
internal enum class GlassStyle(val top: Color, val bottom: Color) {
    Dense(Color(0xF01A2127), Color(0xF010161B)),
}

internal fun Modifier.glass(shape: Shape, style: GlassStyle = GlassStyle.Dense): Modifier =
    background(Brush.verticalGradient(listOf(style.top, style.bottom)), shape)

/** 利落的焦点微放大，仅在绘制阶段读取，不触发重组。 */
@Composable
internal fun rememberFocusScale(focused: Boolean, target: Float = 1.03f): State<Float> {
    val full = LocalGlassEffects.current
    return animateFloatAsState(
        targetValue = if (focused) target else 1f,
        animationSpec = if (!full) snap() else tween(durationMillis = if (focused) 320 else 180, easing = Settle),
        label = "focusScale",
    )
}

internal fun Modifier.scaleBy(scale: State<Float>): Modifier = graphicsLayer {
    val s = scale.value
    scaleX = s
    scaleY = s
}

/**
 * 封面、歌单图这类本来就有形状的内容停上焦点：图略微放大，从边上往外散开一圈柔光，
 * 下沿托一道光条，和 [lightMark] 是同一个记号。[bar] 为 false 时光条由里面的内容自己画。
 */
@Composable
internal fun Modifier.coverFocus(focused: Boolean, shape: Shape, scaleTarget: Float = 1.06f, bar: Boolean = true): Modifier {
    val scale = rememberFocusScale(focused, scaleTarget)
    val full = LocalGlassEffects.current
    val strength = animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = if (!full) snap() else tween(durationMillis = if (focused) 320 else 180, easing = Settle),
        label = "coverFocus",
    )
    return this.scaleBy(scale).then(CoverFocusElement(strength, shape, bar))
}

private class CoverFocusElement(val strength: State<Float>, val shape: Shape, val bar: Boolean) : ModifierNodeElement<CoverFocusNode>() {
    override fun create() = CoverFocusNode(strength, shape, bar)
    override fun update(node: CoverFocusNode) {
        node.strength = strength
        node.shape = shape
        node.bar = bar
    }
    override fun equals(other: Any?) = other is CoverFocusElement && other.strength === strength && other.shape == shape && other.bar == bar
    override fun hashCode() = 31 * System.identityHashCode(strength) + shape.hashCode()
    override fun InspectorInfo.inspectableProperties() { name = "coverFocus" }
}

/** 光往外散多远，和贴着边时有多亮。 */
private const val HALO_REACH = 13f
private const val HALO_STEPS = 13

/** 往外散的光：从宽到窄叠一组描边，压在图下面只露外侧。每层的浓度按平滑衰减倒推，看不出一圈圈的边。 */
private val Halo: List<Pair<Float, Float>> = run {
    fun glow(step: Int) = .7f * (1f - step / HALO_STEPS.toFloat()).let { it * it }
    (HALO_STEPS - 1 downTo 0).map { i -> HALO_REACH * 2 * (i + 1) / HALO_STEPS to 1f - (1f - glow(i)) / (1f - glow(i + 1)) }
}

private class CoverFocusNode(var strength: State<Float>, var shape: Shape, var bar: Boolean) : Modifier.Node(), DrawModifierNode {
    private var outline: Outline? = null
    private var builtFor: Triple<Size, LayoutDirection, Shape>? = null

    override fun ContentDrawScope.draw() {
        val s = strength.value
        if (s <= 0.01f) { drawContent(); return }
        val key = Triple(size, layoutDirection, shape)
        val edge = outline?.takeIf { builtFor == key } ?: shape.createOutline(size, layoutDirection, this).also { outline = it; builtFor = key }
        for ((width, alpha) in Halo) drawOutline(edge, Color.White, alpha = alpha * s, style = Stroke(width * density))
        drawContent()
        if (bar) {
            val w = size.width * .42f * (.4f + .6f * s)
            val h = 3.2f * density
            drawRoundRect(FocusRing, Offset((size.width - w) / 2, size.height - h / 2), Size(w, h), CornerRadius(h / 2), alpha = s)
        }
    }
}

/**
 * 全局轻快无过冲滚动节奏。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SmoothScrolling(content: @Composable () -> Unit) {
    val base = LocalBringIntoViewSpec.current
    val full = LocalGlassEffects.current
    val spec = remember(base, full) {
        object : BringIntoViewSpec {
            override val scrollAnimationSpec: AnimationSpec<Float> =
                if (!full) snap() else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f)

            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                base.calculateScrollDistance(offset, size, containerSize)
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/**
 * TV 遥控器固定锚点滚动容器：
 * - 水平 LazyRow：把当前焦点卡平顺停在左侧固定锚点（anchorOffsetPx），往左滑自动归位；
 * - 垂直 LazyColumn：keepInViewOnly 模式下，只要焦点完整在视口内就严格返回 0，绝不抖屏。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvAnchorScrolling(
    anchorFraction: Float = 0f,
    anchorOffsetPx: Float = 0f,
    keepInViewOnly: Boolean = false,
    paddingPx: Float = 0f,
    content: @Composable () -> Unit,
) {
    val full = LocalGlassEffects.current
    val spec = remember(anchorFraction, anchorOffsetPx, keepInViewOnly, paddingPx, full) {
        object : BringIntoViewSpec {
            override val scrollAnimationSpec: AnimationSpec<Float> =
                if (!full) snap() else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f)

            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                if (containerSize <= 0f) return 0f
                if (keepInViewOnly) {
                    val startLimit = paddingPx
                    val endLimit = containerSize - paddingPx
                    val delta = when {
                        offset >= startLimit && offset + size <= endLimit -> 0f
                        offset < startLimit -> offset - startLimit
                        else -> (offset + size) - endLimit
                    }
                    return if (abs(delta) < 2f) 0f else delta
                }
                val target = (containerSize * anchorFraction + anchorOffsetPx)
                    .coerceIn(0f, (containerSize - size).coerceAtLeast(0f))
                val delta = offset - target
                return if (abs(delta) < 2f) 0f else delta
            }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

private val TopGlideEasing = CubicBezierEasing(0.18f, 1f, 0.30f, 1f)

/**
 * 真正丝滑的单曲线回顶：
 * - 距顶较远时先跳过几十行直达第 2 项并等一帧让上方布局测量完毕，避免中途反复估算高度造成抽搐；
 * - 再用单条连续 CubicBezier 减速曲线一次平滑滑到顶，零中途顿挫。
 */
internal suspend fun LazyListState.smoothScrollToTop() {
    if (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0) return
    if (firstVisibleItemIndex > 2) {
        scrollToItem(2, 0)
        withFrameNanos {}
    }
    val distance = if (firstVisibleItemIndex == 0) {
        firstVisibleItemScrollOffset.toFloat()
    } else {
        val visible = layoutInfo.visibleItemsInfo
        val avg = if (visible.isNotEmpty()) visible.sumOf { it.size }.toFloat() / visible.size else 180f
        (firstVisibleItemIndex * avg + firstVisibleItemScrollOffset).coerceAtMost(layoutInfo.viewportSize.height * 1.4f)
    }
    if (distance > 4f) {
        animateScrollBy(-distance, tween(durationMillis = 280, easing = TopGlideEasing))
    }
    if (firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0) {
        scrollToItem(0, 0)
    }
}

internal suspend fun LazyGridState.smoothScrollToTop() {
    if (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0) return
    if (firstVisibleItemIndex > 4) {
        scrollToItem(4, 0)
        withFrameNanos {}
    }
    val distance = if (firstVisibleItemIndex == 0) {
        firstVisibleItemScrollOffset.toFloat()
    } else {
        val visible = layoutInfo.visibleItemsInfo
        val avgRow = if (visible.isNotEmpty()) visible.sumOf { it.size.height }.toFloat() / visible.size else 120f
        (avgRow * 2.2f + firstVisibleItemScrollOffset).coerceAtMost(layoutInfo.viewportSize.height * 1.4f)
    }
    if (distance > 4f) {
        animateScrollBy(-distance, tween(durationMillis = 280, easing = TopGlideEasing))
    }
    if (firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0) {
        scrollToItem(0, 0)
    }
}

/** 加强封面主色：把饱和度夹在 [0.55, 0.90]、亮度夹在 [0.38, 0.52]，保证灰暗封面也能染色且白字始终高对比。 */
internal fun enrichStageTone(tone: Color): Color {
    val (h, s, v) = rgbToHsv(tone.red, tone.green, tone.blue)
    return hsvToColor(h, s.coerceIn(0.55f, 0.90f), v.coerceIn(0.38f, 0.52f))
}

/** 旋转色相得到同系邻近色，用于底部第二道电影光晕。 */
internal fun shiftHue(tone: Color, degrees: Float): Color {
    val (h, s, v) = rgbToHsv(tone.red, tone.green, tone.blue)
    return hsvToColor((h + degrees + 360f) % 360f, s, v)
}

private fun rgbToHsv(r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val h = when {
        delta <= 1e-5f -> 205f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val s = if (max <= 1e-5f) 0f else delta / max
    return Triple(h, s, max)
}

private fun hsvToColor(h: Float, s: Float, v: Float): Color {
    val c = v * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = v - c
    val (r, g, b) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color((r + m).coerceIn(0f, 1f), (g + m).coerceIn(0f, 1f), (b + m).coerceIn(0f, 1f), 1f)
}
