package com.trackferry.tv

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Text
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** 全站统一焦点光环色：纯净柔白，不与任何专辑封面抢戏，暗底彩底皆一眼明确。 */
internal val FocusRing = Color(0xF0F6F8FB)

/** 更新提醒小圆点等语义提示暖色（不用于焦点描边）。 */
internal val FocusAmber = Color(0xFFF2B134)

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

/*
 * 浮在别的内容上面的东西（弹窗、底部胶囊、提示条、热评气泡）全站只有这一种底：
 *   颜色取自当前页面的光，不描边、不发光、不叠第二层。页面上的内容不用它，直接铺在背景上。
 *   弹窗打开时给页面拍一张 128×128 的小图，揉开当底，只做一次。拍不到时用跟着页面颜色的半透明底。
 *   亮度有上限，所以白封面、亮黄封面上字也看得清。算法和最坏情况见 TvGlassTest。
 */
internal enum class Glass(val opacity: Float, private val inCar: Float) {
    /** 弹窗和提示条：底下可能有字，不能和自己的字叠在一起。 */
    Sheet(.94f, .96f),
    /** 热评气泡：底下的封面隐约透出来。 */
    Thin(.84f, .90f),
    /** 底部胶囊：底下只有页面的光，见 [dockClear]，所以能透得多。 */
    Dock(.55f, .70f);

    /** 白天车里反光强，车机上实一点。 */
    fun opacity(car: Boolean): Float = if (car) inCar else opacity
}

/** 弹窗后面的页面压暗多少，只为分清前后。 */
internal fun scrimOpacity(car: Boolean): Float = if (car) .58f else .45f

/** 胶囊上下的留白；列表淡到胶囊上沿正好没有，这一段渐隐多高；停住的那行要离胶囊那一条多远才不被淡到。 */
internal val DockEdge = 8.dp
internal val DockFade = 28.dp
internal val DockRest = 18.dp

/**
 * 揉开的页面和半透明底各自最亮到多少（相对亮度）。左边要给焦点行的柔光留余地，收得暗；
 * 右边没有柔光，亮到 [FROST_BRIGHT]、[TINT_BRIGHT]，和页面右上来的光是一个方向。
 */
internal const val FROST_LIGHT = .018f
internal const val FROST_BRIGHT = .042f
internal const val TINT_LIGHT = .015f
internal const val TINT_BRIGHT = .034f
/** 半透明底从左起这么宽都是暗的，再往右渐亮。 */
internal const val TINT_REST = .30f

private const val GLASS_MS = 180

/** 当前页面背景的主色，由铺背景的那一层写进来，换封面时跟着渐变。 */
internal object PageLight {
    var wash: State<Color> by mutableStateOf(mutableStateOf(enrichStageTone(Teal)))
}

/** 屏幕上 [x]（0 最左，1 最右）那一处，揉开的页面最亮到多少。 */
internal fun frostLimit(x: Float): Float = FROST_LIGHT + (FROST_BRIGHT - FROST_LIGHT) * ((x - .35f) / .40f).coerceIn(0f, 1f)

/** 把一个颜色变成玻璃底：色相不变、略浓一点，亮的压到 [limit] 以下，暗的略微提起，纯黑的页面上也分得出边界。 */
internal fun frost(color: Color, limit: Float = FROST_LIGHT): Color {
    fun open(c: Float): Float = (c + (1f - c) * .06f).let { if (it <= .04045f) it / 12.92f else ((it + .055f) / 1.055f).pow(2.4f) }
    fun close(c: Float): Float = (if (c <= .0031308f) c * 12.92f else 1.055f * c.pow(1 / 2.4f) - .055f).coerceIn(0f, 1f)
    val gray = .2126f * open(color.red) + .7152f * open(color.green) + .0722f * open(color.blue)
    fun rich(c: Float): Float = (gray + (open(c) - gray) * 1.25f).coerceAtLeast(0f) // 压暗以后颜色显得灰，补回来
    val r = rich(color.red)
    val g = rich(color.green)
    val b = rich(color.blue)
    val light = .2126f * r + .7152f * g + .0722f * b
    val k = limit * (1f - exp(-1.3f * light / limit)) / light
    return Color(close(r * k), close(g * k), close(b * k))
}

/** 半透明底的颜色。 */
internal fun glassTint(tone: Color, limit: Float = TINT_LIGHT): Color = frost(tone, limit)

/** 弹窗打开那一刻的页面，已经揉开。 */
private class Frost {
    var image by mutableStateOf<ImageBitmap?>(null)
    var page = Rect.Zero
    val shown = Animatable(0f)

    /** 按页面原来的位置铺，弹窗里看到的正是它挡住的那一块。 */
    fun brush(image: ImageBitmap, at: Offset): Brush = ShaderBrush(ImageShader(image, TileMode.Clamp, TileMode.Clamp).apply {
        setLocalMatrix(Matrix().apply {
            setScale(page.width / image.width, page.height / image.height)
            postTranslate(page.left - at.x, page.top - at.y)
        })
    })
}

private val LocalFrost = staticCompositionLocalOf<Frost?> { null }

private const val SHOT = 128

/** 拍下页面并揉开。要等绘制线程回话，不能在主线程上调。 */
@RequiresApi(26)
private suspend fun shoot(window: Window): ImageBitmap? = withContext(Dispatchers.IO) {
    try {
        val shot = Bitmap.createBitmap(SHOT, SHOT, Bitmap.Config.ARGB_8888)
        val done = suspendCancellableCoroutine { wait ->
            PixelCopy.request(window, shot, { wait.resume(it == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
        }
        if (done) frosted(shot).asImageBitmap() else null
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { null } // 页面正好在切换，用半透明底
}

internal fun frosted(shot: Bitmap): Bitmap {
    val soft = softened(shot, radius = 3)
    val px = IntArray(soft.width * soft.height)
    soft.getPixels(px, 0, soft.width, 0, 0, soft.width, soft.height)
    for (i in px.indices) px[i] = frost(Color(px[i] or (0xFF shl 24)), frostLimit((i % soft.width + .5f) / soft.width)).toArgb()
    return Bitmap.createBitmap(px, soft.width, soft.height, Bitmap.Config.ARGB_8888)
}

/**
 * 弹窗最外面那一层：薄薄压暗页面，内容居中，点到空白处 [outside]。
 * 出现和消失的淡入淡出交给系统的窗口动画，应用自己不用逐帧画；关掉动效时直接到位，也不拍页面。
 */
@Composable
internal fun GlassScrim(outside: () -> Unit, dim: Float? = null, shoot: Boolean = true, content: @Composable BoxScope.() -> Unit) {
    val full = LocalGlassEffects.current
    val car = LocalCarFrame.current != null
    val amount = dim ?: scrimOpacity(car)
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    val page = LocalActivity.current?.window
    DisposableEffect(window, full, amount) {
        // 压暗交给系统：连状态栏一起，边上没有接缝，应用也少画一层全屏。不设的话默认压六成
        window?.setDimAmount(amount)
        window?.setWindowAnimations(if (full) R.style.GlassWindow else 0)
        onDispose { }
    }
    // 普通弹窗的截图和过渡不参与性能判断，背后可见的动画继续走。
    val frames = LocalFrames.current
    if (shoot && frames != null) DisposableEffect(frames) {
        frames.dialogs++
        onDispose { frames.dialogs-- }
    }
    val frost = remember(full) { Frost() }
    LaunchedEffect(page, shoot, full) {
        val decor = page?.peekDecorView()
        if (!shoot || !full || decor == null || decor.width == 0 || Build.VERSION.SDK_INT < 26) return@LaunchedEffect
        val at = IntArray(2).also(decor::getLocationOnScreen)
        frost.page = Rect(Offset(at[0].toFloat(), at[1].toFloat()), Size(decor.width.toFloat(), decor.height.toFloat()))
        frost.image = shoot(page) ?: return@LaunchedEffect
        frost.shown.animateTo(1f, tween(GLASS_MS, easing = Settle))
    }
    CompositionLocalProvider(LocalFrost provides frost) {
        Box(Modifier.fillMaxSize().carLayer(outside), contentAlignment = Alignment.Center, content = content)
    }
}

@Composable
internal fun Modifier.glass(shape: Shape, kind: Glass = Glass.Sheet, bright: Boolean = true): Modifier {
    val frost = if (kind == Glass.Sheet) LocalFrost.current else null
    val opacity = kind.opacity(LocalCarFrame.current != null)
    var at by remember { mutableStateOf(Offset.Zero) }
    return (if (frost == null) this else onGloballyPositioned { at = it.positionOnScreen() }).drawWithCache {
        val edge = shape.createOutline(size, layoutDirection, this)
        // 和页面背景一样，主色的光在右边，邻近色在左边；整排都有焦点的浮层两侧统一收暗
        val wash = PageLight.wash.value
        val tint = Brush.horizontalGradient(
            TINT_REST to glassTint(shiftHue(wash, 12f)),
            1f to glassTint(wash, if (bright) TINT_BRIGHT else TINT_LIGHT),
            endX = size.width,
        )
        val pane = frost?.image?.let { frost.brush(it, at) }
        onDrawBehind {
            val k = if (pane == null) 0f else frost.shown.value
            if (k < 1f) drawOutline(edge, tint, alpha = opacity)
            if (pane != null && k > 0f) drawOutline(edge, pane, alpha = k)
        }
    }
}

/**
 * 套在页面内容外面：内容到胶囊上沿就淡完，再往下什么都不画，胶囊里外露出的就是页面背景本身。
 * 只有淡出的那一窄条开离屏图层；别处照常画，滚动时不多花。没有胶囊时和原来一样。
 */
internal fun Modifier.dockClear(dock: DockRoom): Modifier = drawWithCache {
    if (dock.px == 0) return@drawWithCache onDrawWithContent { drawContent() }
    val end = size.height - dock.px + DockEdge.toPx()
    val start = end - DockFade.toPx()
    val far = 1e5f // 只裁下边，别处的光照样能伸出去
    val band = Rect(0f, start, size.width, end)
    val paint = Paint()
    val fade = Brush.verticalGradient(0f to Color.Black, .35f to Color.Black.copy(alpha = .62f),
        .7f to Color.Black.copy(alpha = .16f), 1f to Color.Transparent, startY = start, endY = end)
    onDrawWithContent {
        clipRect(-far, -far, size.width + far, start) { this@onDrawWithContent.drawContent() }
        clipRect(band.left, band.top, band.right, band.bottom) {
            drawIntoCanvas { it.saveLayer(band, paint) }
            this@onDrawWithContent.drawContent()
            drawRect(fade, band.topLeft, band.size, blendMode = BlendMode.DstIn)
            drawIntoCanvas { it.restore() }
        }
    }
}

/** 和页面一起出现的浮层淡入；简化动效时直接到位。 */
@Composable
internal fun Modifier.glassAppear(): Modifier {
    val full = LocalGlassEffects.current
    val shown = remember { Animatable(if (full) 0f else 1f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(GLASS_MS, easing = Settle)) }
    return graphicsLayer { alpha = shown.value; compositingStrategy = CompositingStrategy.ModulateAlpha } // 不另开图层
}

/** 会自己收起的提示条，淡入淡出。 */
@Composable
internal fun GlassTip(text: String, modifier: Modifier) {
    val full = LocalGlassEffects.current
    val last = remember { arrayOf(text) } // 淡出时还是原来的字
    if (text.isNotBlank()) last[0] = text
    AnimatedVisibility(text.isNotBlank(), modifier,
        enter = if (full) fadeIn(tween(GLASS_MS, easing = Settle)) else EnterTransition.None,
        exit = if (full) fadeOut(tween(120)) else ExitTransition.None) {
        Text(last[0], Modifier.glass(RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 7.dp), color = Ink, fontSize = 13.5.sp)
    }
}

/** 底部胶囊占的高度。列表铺到屏幕底，靠它让最后一行停在胶囊上面。只在布局时读取，不引起重组。 */
internal class DockRoom {
    var px by mutableIntStateOf(0)
    /** 列表里停住的行要让出的高度，比胶囊那一条多出渐隐的一段。 */
    var rest by mutableIntStateOf(0)
        private set

    fun measured(height: Int, gap: Int) { px = height; rest = height + gap }
    fun gone() { px = 0; rest = 0 }
    /** 铺到胶囊下面的那张列表。 */
    val list = FocusRequester()
}
internal val LocalDock = staticCompositionLocalOf { DockRoom() }

/** 列表的留白，下边多让出胶囊。 */
@Composable
internal fun dockPadding(vertical: Dp, horizontal: Dp = 0.dp, bottom: Dp = vertical): PaddingValues {
    val dock = LocalDock.current
    val density = LocalDensity.current
    return remember(dock, density, vertical, horizontal, bottom) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection) = horizontal
            override fun calculateRightPadding(layoutDirection: LayoutDirection) = horizontal
            override fun calculateTopPadding() = vertical
            override fun calculateBottomPadding() = bottom + with(density) { dock.rest.toDp() }
        }
    }
}

/**
 * 胶囊所在的那一条：报出自己的高度。列表和它重叠，系统按位置找焦点时会漏掉列表、直接跳到顶栏，
 * 所以从这里往上先回列表里刚才那一行；没有列表或列表是空的，照系统的来。
 */
@Composable
internal fun Modifier.dockBar(dock: DockRoom): Modifier {
    val gap = with(LocalDensity.current) { DockRest.roundToPx() }
    return onSizeChanged { dock.measured(it.height, gap) }
    .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Up) dock.list.take() } }.focusGroup()
}

/** 不滚动到底的页面整个让开胶囊。 */
internal fun Modifier.aboveDock(dock: DockRoom): Modifier = layout { measurable, limits ->
    val room = dock.px
    val placed = measurable.measure(limits.offset(vertical = -room))
    layout(placed.width, limits.constrainHeight(placed.height + room)) { placed.place(0, 0) }
}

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
 * - 垂直 LazyColumn：keepInViewOnly 模式下，只要焦点完整在视口内就严格返回 0，绝不抖屏；
 *   铺到底部胶囊下面的列表传 [dock]，焦点不会停在胶囊后面。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvAnchorScrolling(
    anchorFraction: Float = 0f,
    anchorOffsetPx: Float = 0f,
    keepInViewOnly: Boolean = false,
    paddingPx: Float = 0f,
    dock: DockRoom? = null,
    content: @Composable () -> Unit,
) {
    val full = LocalGlassEffects.current
    val spec = remember(anchorFraction, anchorOffsetPx, keepInViewOnly, paddingPx, dock, full) {
        object : BringIntoViewSpec {
            override val scrollAnimationSpec: AnimationSpec<Float> =
                if (!full) snap() else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f)

            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                if (containerSize <= 0f) return 0f
                if (keepInViewOnly) {
                    val startLimit = paddingPx
                    val endLimit = containerSize - paddingPx - (dock?.rest ?: 0)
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
