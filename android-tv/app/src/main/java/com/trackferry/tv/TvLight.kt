package com.trackferry.tv

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.launch

/*
 * 全站只有这一套记号，以首页顶栏为准，平时都没有底和边框：
 *   选中  亮字，加一小截光条。横排在下面，竖排在左边。
 *   焦点  光条伸长变粗，托起一团柔光；横排的字略微放大，竖排的内容往右让一点。
 * 两者的光条长短、有没有光和位移都不同，不靠颜色也分得开。
 */
internal enum class LightAxis { Under, Beside }

/** 光条的长短粗细和内容的让位，都由 [focus]（0 平时，1 在焦点上）算出，单位 dp。 */
internal data class LightShape(val length: Float, val thickness: Float, val alpha: Float)

internal fun lightShape(axis: LightAxis, room: Float, focus: Float, chosen: Float): LightShape {
    val short = if (axis == LightAxis.Under) 18f else 16f
    val from = minOf(short, room)
    return LightShape(
        length = from + (room - from) * focus,
        thickness = 2f + (if (axis == LightAxis.Under) 1.2f else 2f) * focus,
        alpha = maxOf(focus, chosen),
    )
}

/** 横排有焦点时放大多少。[width] 越宽放得越少，两边一共最多多出 7dp，长条才不会被推歪、撑出去。 */
internal fun lightGrow(width: Float, focus: Float): Float = 1f + minOf(.07f, 7f / width.coerceAtLeast(1f)) * focus

/**
 * 给能停焦点的东西画上记号。动画只在绘制时读取，画在自己的图层里，不引起重组，也不连累整页重画；
 * 低配或简化动效时直接到位。
 */
internal fun Modifier.lightMark(
    focused: Boolean, selected: Boolean = false, axis: LightAxis = LightAxis.Under, enabled: Boolean = true,
    divider: Boolean = false, inset: Dp = 11.dp,
): Modifier = graphicsLayer().then(LightElement(focused, selected, axis, enabled, divider, inset))

private data class LightElement(
    val focused: Boolean, val selected: Boolean, val axis: LightAxis, val enabled: Boolean, val divider: Boolean, val inset: Dp,
) : ModifierNodeElement<LightNode>() {
    override fun create() = LightNode(focused, selected, axis, enabled, divider, inset)
    override fun update(node: LightNode) = node.set(focused, selected, axis, enabled, divider, inset)
    override fun InspectorInfo.inspectableProperties() { name = "lightMark" }
}

private class LightNode(
    var focused: Boolean, var selected: Boolean, var axis: LightAxis, var enabled: Boolean, var divider: Boolean, var inset: Dp,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private val focus = Animatable(if (focused) 1f else 0f)
    private val chosen = Animatable(if (selected) 1f else 0f)
    // 单位圆的柔光，画的时候拉成椭圆，不用按尺寸重建
    private val glow = Brush.radialGradient(
        0f to Color.White.copy(alpha = .34f), .35f to Color.White.copy(alpha = .17f),
        .7f to Color.White.copy(alpha = .045f), 1f to Color.Transparent, center = Offset.Zero, radius = 100f,
    )
    private var line: Brush? = null
    private var lineWidth = 0f

    fun set(focused: Boolean, selected: Boolean, axis: LightAxis, enabled: Boolean, divider: Boolean, inset: Dp) {
        val f = this.focused != focused
        val s = this.selected != selected
        this.focused = focused; this.selected = selected; this.axis = axis
        this.enabled = enabled; this.divider = divider; this.inset = inset
        if (f) go(focus, focused)
        if (s) go(chosen, selected)
        invalidateDraw()
    }

    private fun go(value: Animatable<Float, AnimationVector1D>, on: Boolean) {
        val to = if (on) 1f else 0f
        val full = currentValueOf(LocalGlassEffects)
        coroutineScope.launch { if (full) value.animateTo(to, tween(if (on) 320 else 180, easing = Settle)) else value.snapTo(to) }
    }

    // 列表回收再用、滚动时离开又回来：直接是现在的样子，不补播动画
    override fun onAttach() {
        coroutineScope.launch { focus.snapTo(if (focused) 1f else 0f); chosen.snapTo(if (selected) 1f else 0f) }
    }

    override fun ContentDrawScope.draw() {
        val f = focus.value
        val lit = if (enabled) 1f else .45f
        val under = axis == LightAxis.Under
        if (divider && f < 1f) {
            if (line == null || lineWidth != size.width) {
                lineWidth = size.width
                line = Brush.horizontalGradient(0f to Color.White.copy(alpha = .10f), .7f to Color.White.copy(alpha = .06f), 1f to Color.Transparent, endX = size.width)
            }
            drawRect(line!!, Offset(12.dp.toPx(), size.height - 1f), Size((size.width - 12.dp.toPx()).coerceAtLeast(0f), 1f), alpha = 1f - f)
        }
        val room = if (under) (size.width - inset.toPx() * 2).coerceAtLeast(12.dp.toPx()) else size.height * .58f
        val bar = lightShape(axis, room / density, f, chosen.value)
        // 横排的字会放大，光条跟着长一点，两头才对得齐
        val grow = if (under) lightGrow(size.width / density, f) else 1f
        val length = bar.length * density * grow
        val thick = bar.thickness * density
        if (f > 0f) clipRect {
            withTransform({
                if (under) { translate(size.width / 2, size.height - thick / 2); scale(size.width * .5f / 100f, size.height * .98f / 100f, Offset.Zero) }
                else { translate(0f, size.height / 2); scale(size.width * .62f / 100f, size.height * .5f / 100f, Offset.Zero) }
            }) { drawCircle(glow, 100f, Offset.Zero, alpha = f * lit) }
        }
        if (bar.alpha > 0f) {
            val at = if (under) Offset((size.width - length) / 2, size.height - thick) else Offset(0f, (size.height - length) / 2)
            drawRoundRect(FocusRing, at, if (under) Size(length, thick) else Size(thick, length), CornerRadius(thick / 2), alpha = bar.alpha * lit)
        }
        if (f == 0f) { drawContent(); return }
        val aside = 5f * density * f
        withTransform({
            if (under) scale(grow, grow, Offset(size.width / 2, size.height * .55f))
            else translate(aside, 0f)
        }) { this@draw.drawContent() }
    }
}

/** 按钮的几档大小；[rest] 是平时字的明暗。 */
internal enum class ButtonLook(val height: Dp, val text: TextUnit, val icon: Dp, val pad: Dp, val rest: Float) {
    /** 播放页顶上的小工具。 */
    Quiet(32.dp, 13.sp, 14.dp, 10.dp, .62f),
    /** 顶栏页签。 */
    Nav(34.dp, 13.5.sp, 14.5.dp, 12.dp, .62f),
    Plain(36.dp, 14.sp, 14.5.dp, 11.dp, .74f),
    /** 首页头图旁边的入口。 */
    Large(44.dp, 15.5.sp, 17.dp, 13.dp, .82f),
}

/** 让左边第一个按钮的字和上面的标题对齐：按钮的留白挂到外面去。 */
internal fun Modifier.hang(look: ButtonLook = ButtonLook.Plain): Modifier = offset(x = -look.pad)

/**
 * 全站的按钮：图标加字，没有底和边框，记号见 [lightMark]。
 * [primary] 是一页里最要紧的那一个，至多一个：字大一号、加粗、用暖色。
 * [icon] 用来放彩色的平台图标，[trailing] 是字后面的小字（首数、箭头）。
 */
@Composable
internal fun TvButton(
    label: String, modifier: Modifier = Modifier, enabled: Boolean = true, primary: Boolean = false, selected: Boolean = false,
    glyph: TvGlyph? = null, look: ButtonLook = ButtonLook.Plain, tone: Color? = null, trailing: String = "", trailingTone: Color? = null,
    icon: (@Composable () -> Unit)? = null, onFocus: (Boolean) -> Unit = {}, onClick: () -> Unit,
) {
    val (focused, light) = rememberFocusLight()
    val ink = when {
        !enabled -> Ink.copy(alpha = if (focused) .5f else .32f)
        primary -> Accent
        tone != null -> tone
        focused || selected -> Ink
        else -> Ink.copy(alpha = look.rest)
    }
    val text = if (primary) (look.text.value + 2f).sp else look.text
    val car = LocalCarFrame.current
    val height = look.height + if (primary) 4.dp else 0.dp
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .tapToClick(enabled = enabled, onClick = onClick)
            .height(height.forTouch(car))
            .then(if (car == null) Modifier else Modifier.widthIn(min = TouchMin))
            .onFocusChanged { light(it.isFocused); onFocus(it.isFocused) },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        colors = clearSurfaceColors(content = ink, focusedContent = ink, disabledContent = ink),
        border = clearSurfaceBorder(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .97f),
    ) {
        Row(
            // 车机上只加大能点的地方，光条还贴着字
            Modifier.align(Alignment.Center).then(if (car == null) Modifier.fillMaxHeight() else Modifier.height(height)).lightMark(focused, selected, enabled = enabled, inset = look.pad).padding(horizontal = look.pad),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) icon() else glyph?.let { StageIcon(it, Modifier.size(look.icon), ink) }
            FitText(label, color = ink, fontSize = text, fontWeight = if (primary || selected) FontWeight.SemiBold else FontWeight.Medium)
            if (trailing.isNotEmpty()) Text(trailing, color = trailingTone ?: ink.copy(alpha = ink.alpha * .7f), fontSize = (look.text.value - 1.5f).sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        }
    }
}

/** 顶栏一级导航，当前页亮字加短光条。 */
@Composable
internal fun StageNav(label: String, glyph: TvGlyph, modifier: Modifier = Modifier, selected: Boolean = false, onClick: () -> Unit) =
    TvButton(label, modifier, selected = selected, glyph = glyph, look = ButtonLook.Nav, onClick = onClick)

/** 所在的一行有没有焦点，平时压暗的标题靠它变亮。 */
internal val LocalTileLit = compositionLocalOf { false }

/** 列表里的一行，全站共用：平时只有底下一条细线，[quiet] 连线也不要。 */
@Composable
internal fun FerryTile(modifier: Modifier = Modifier, onClick: () -> Unit, enabled: Boolean = true, onLongClick: (() -> Unit)? = null,
                       quiet: Boolean = false, selected: Boolean = false, content: @Composable () -> Unit) {
    val (focused, light) = rememberFocusLight()
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        modifier = modifier
            .tapToClick(enabled = enabled, onLongClick = onLongClick, onClick = onClick)
            .then(if (LocalCarFrame.current == null) Modifier else Modifier.heightIn(min = TouchMin))
            .onMenuKey(onLongClick)
            .onFocusChanged { light(it.isFocused) }
            .lightMark(focused, selected, LightAxis.Beside, enabled, divider = !quiet),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = clearSurfaceColors(),
        border = clearSurfaceBorder(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
    ) { CompositionLocalProvider(LocalTileLit provides focused, content = content) }
}
