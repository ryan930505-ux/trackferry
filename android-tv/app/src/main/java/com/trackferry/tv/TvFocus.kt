package com.trackferry.tv

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 把焦点放过去，回答有没有真的放上。
 *
 * 目标不在屏幕上时 requestFocus() 不抛异常，只在日志里警告一句，所以不能靠 runCatching 判断成败：
 * 那样兜底永远不会走到，焦点就丢了，遥控器下一次按键会从左上角重新开始。
 */
internal fun FocusRequester.take(): Boolean = runCatching { requestFocus(FocusDirection.Enter) }.getOrDefault(false)

/** 按顺序试，放上一个就停。 */
internal fun focusFirst(vararg targets: FocusRequester): Boolean = targets.any { it.take() }

/**
 * 打开一页时焦点落在内容上。内容还没来就先停在返回键（它一直在，焦点不会丢），来了再过去；
 * 等的时候用户自己挪开了，就不再抢。
 */
internal class PanelFocus {
    private var waiting = false
    private var held = false

    /** 刚打开，或内容整个换了：[content] 放得上就直接放，放不上先 [hold]。 */
    fun open(content: () -> Boolean, hold: () -> Boolean) { waiting = true; if (!land(content)) hold() }

    /** 内容来了；回答这一次有没有把焦点放过去。 */
    fun land(content: () -> Boolean): Boolean {
        if (!waiting || !content()) return false
        waiting = false
        return true
    }

    /** 返回键有没有焦点。停在那里等的时候离开了，就是用户自己挪的。 */
    fun holding(focused: Boolean) { if (held && !focused) waiting = false; held = focused }

    /** 这一页关了。 */
    fun close() { waiting = false; held = false }
}

/** 横着能滚的一排，两头各多留这么宽。 */
internal val FocusBleed: Dp = 14.dp

/**
 * 能滚的一排会裁掉超出边界的部分，最边上的封面有焦点时放大、往外散光，会被切齐。
 * 这里把这一排两头各放宽 [FocusBleed]，里面再用同样宽的内边距补回来：看着位置没变，放大的边不会被裁。
 */
internal fun Modifier.focusBleed(): Modifier = layout { measurable, c ->
    val extra = FocusBleed.roundToPx() * 2
    val wide = measurable.measure(
        if (!c.hasBoundedWidth) c
        else Constraints(if (c.hasFixedWidth) c.maxWidth + extra else c.minWidth, c.maxWidth + extra, c.minHeight, c.maxHeight),
    )
    layout((wide.width - extra).coerceAtLeast(c.minWidth), wide.height) { wide.place(-extra / 2, 0) }
}
