package com.trackferry.tv

import android.app.Activity
import android.graphics.Point
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onPreRotaryScrollEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** 正在编辑的输入框。手指和旋钮可以交替使用。 */
internal object CarTouch {
    var field: () -> Rect? = { null }
        private set
    var finish: (() -> Unit)? = null
        private set

    fun start(where: () -> Rect?, rest: () -> Unit) { field = where; finish = rest }
    fun done() { field = { null }; finish = null }
}

/** 车机模式开着时套在整个应用外面的一层：定大小、避开系统栏、管手指和旋钮的焦点。 */
@Composable
internal fun CarScreen(content: @Composable () -> Unit) {
    val view = LocalView.current
    val activity = LocalActivity.current
    val size by CarMode.size.collectAsState()
    // 键盘弹出时把页面让上去，输入框才不会被挡住
    DisposableEffect(activity) {
        val window = activity?.window
        val before = window?.attributes?.softInputMode
        @Suppress("DEPRECATION")
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        onDispose { if (window != null && before != null) window.setSoftInputMode(before) }
    }
    BoxWithConstraints(Modifier.fillMaxSize().carHands(null), contentAlignment = Alignment.Center) {
        val here = IntSize(constraints.maxWidth, constraints.maxHeight)
        if (here.width <= 0 || here.height <= 0) return@BoxWithConstraints
        // 键盘只会让高度变矮，这时大小不跟着变
        val kept = remember { arrayOf(IntSize.Zero) }
        val room = kept[0].takeIf { it.width == here.width && it.height > here.height && view.keyboardUp() } ?: here
        SideEffect { kept[0] = room }
        val display = activity?.splitDisplay() ?: room
        val scale = carDensity(display.width, display.height, room.width, room.height, size)
        val density = Density(scale, LocalDensity.current.fontScale.coerceIn(.9f, 1.15f))
        val frame = CarFrame((room.width / scale).dp, (room.height / scale).dp, density)
        CompositionLocalProvider(LocalDensity provides density, LocalCarFrame provides frame, content = content)
    }
}

private fun View.keyboardUp() = ViewCompat.getRootWindowInsets(this)?.isVisible(WindowInsetsCompat.Type.ime()) == true

/** 分屏时整块屏的大小；没分屏是 null。 */
private fun Activity.splitDisplay(): IntSize? {
    if (Build.VERSION.SDK_INT < 24 || !isInMultiWindowMode) return null
    val size = Point()
    @Suppress("DEPRECATION")
    windowManager.defaultDisplay.getRealSize(size)
    return IntSize(size.x, size.y).takeIf { it.width > 0 && it.height > 0 }
}

/** 弹层是单独的窗口，系统会给它原来的密度，这里换成和页面一样的。 */
@Composable
internal fun CarScaled(content: @Composable () -> Unit) {
    val car = LocalCarFrame.current
    if (car == null) content() else CompositionLocalProvider(LocalDensity provides car.density, content = content)
}

/** 弹层最外面那一层；点到空白处 [outside]。 */
internal fun Modifier.carLayer(outside: (() -> Unit)? = null): Modifier = composed {
    if (LocalCarFrame.current == null) this else this.carHands(outside)
}

/** 弹层里的面板：点在面板的空白上不算点到外面。 */
internal fun Modifier.carPanel(): Modifier = composed {
    if (LocalCarFrame.current == null) this else this.pointerInput(Unit) { detectTapGestures { } }
}

/**
 * 触摸只隐藏焦点的光，保留按键的落点。换页、开面板沿用各自原有的聚焦，MV 也能一直接收按键。
 * 系统通常在发方向键之前就退出触摸模式，所以从按下手指起记到第一次方向键或旋钮。
 */
internal fun Modifier.carHands(outside: (() -> Unit)?, directConfirm: Boolean = false, onReveal: () -> Unit = {}): Modifier = composed {
    val input = LocalInputModeManager.current
    val focus = LocalFocusManager.current
    var touched by remember { mutableStateOf(input.inputMode == InputMode.Touch) }
    var waking by remember { mutableStateOf<Key?>(null) }
    val leave by rememberUpdatedState(outside)
    fun resumeKeys(): Boolean {
        if (input.inputMode == InputMode.Touch) input.requestInputMode(InputMode.Keyboard)
        val reveal = touched && CarTouch.finish == null
        touched = false
        if (reveal) onReveal()
        return reveal
    }
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type != PointerEventType.Press) continue
                touched = true
                val field = CarTouch.field() ?: continue
                if (event.changes.none { field.contains(it.position) }) CarTouch.finish?.invoke()
            }
        }
    }.windowInsetsPadding(WindowInsets.safeDrawing)
        .then(if (outside == null) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { leave?.invoke() } })
        .onPreviewKeyEvent { event ->
            // 普通按钮不要在还看不见焦点时按下去。MV 的确认、菜单和媒体键照常交给它自己。
            val navigation = when (event.key) {
                Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown, Key.Tab -> true
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.ButtonA -> !directConfirm
                else -> false
            }
            if (!navigation || event.nativeKeyEvent.flags and android.view.KeyEvent.FLAG_SOFT_KEYBOARD != 0) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                waking = event.key.takeIf { resumeKeys() }
            }
            val consume = waking == event.key
            if (event.type == KeyEventType.KeyUp) waking = null
            consume
        }
        .onPreRotaryScrollEvent {
            if (!resumeKeys()) {
                val forward = it.verticalScrollPixels > 0
                val finish = CarTouch.finish
                if (finish == null) focus.moveFocus(if (forward) FocusDirection.Next else FocusDirection.Previous)
                else {
                    // 编辑器还没移出组合，Next 会再走进去。沿输入框指定的方向到下一行。
                    finish()
                    focus.moveFocus(if (forward) FocusDirection.Down else FocusDirection.Up)
                }
            }
            true
        }
        .focusGroup()
}

/** 控件只用这个值画光条、放大封面和显示按键提示。实际焦点仍由 Compose 管。 */
@Composable
internal fun rememberFocusLight(): Pair<Boolean, (Boolean) -> Unit> {
    val (focused, change) = remember { mutableStateOf(false) }
    val touching = carTouching()
    return (focused && !touching) to change
}

/** 车机上正在用手指。没开车机模式时总是 false。 */
@Composable
internal fun carTouching(): Boolean {
    if (LocalCarFrame.current == null) return false
    return LocalInputModeManager.current.inputMode == InputMode.Touch
}

/** 说明怎么操作的字：车机上换成手指的说法。 */
@Composable
internal fun handText(remote: String, finger: String): String = if (LocalCarFrame.current == null) remote else finger

/** 弹层面板多宽：窄屏上占满，不然标题和按钮挤成一条。 */
@Composable
internal fun panelPart(part: Float): Float = if (LocalCarFrame.current?.slim == true) .92f else part

/** 矮屏上放不下时能上下滑。只在车机上加。 */
internal fun Modifier.carScroll(bleed: Boolean = false): Modifier = composed {
    if (LocalCarFrame.current == null) this
    else verticalScroll(rememberScrollState()).then(if (bleed) Modifier.padding(horizontal = 32.dp) else Modifier)
}

/** 连接、配对这类整页：车机上能上下滑，超长屏上收在中间。 */
internal fun Modifier.carPage(): Modifier = composed {
    if (LocalCarFrame.current == null) this else widthIn(max = 1000.dp).then(Modifier.carScroll(bleed = true))
}

/** 横着放不下时能左右滑的一排；不窄时和直接写在外面的行里一样。 */
@Composable
internal fun RowScope.CarTools(gap: Dp, share: Float = 1.4f, content: @Composable RowScope.() -> Unit) {
    if (LocalCarFrame.current?.slim != true) { content(); return }
    Row(Modifier.weight(share).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(gap, Alignment.End),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

/** 同 [CarTools]，但不窄时自己也是一排。 */
@Composable
internal fun RowScope.CarRow(gap: Dp, content: @Composable RowScope.() -> Unit) =
    if (LocalCarFrame.current?.slim == true) CarTools(gap, content = content)
    else Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically, content = content)

/** 弹层里换到下一层时能点的返回；很多车机没有返回键。电视上不出现。 */
@Composable
internal fun CarBack(label: String = "返回", onClick: () -> Unit) {
    if (LocalCarFrame.current != null) TvButton(label, Modifier.hang(), glyph = TvGlyph.Back, onClick = onClick)
}
