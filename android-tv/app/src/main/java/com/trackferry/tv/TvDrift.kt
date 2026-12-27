package com.trackferry.tv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text

/*
 * 看 MV 时从画面上部飘过的热评，节奏和网页 Comments.tsx 的 Drift 一样，字按电视的观看距离放大。
 * 只看不按，不接焦点。每条是自己的一个图层，走的时候只挪图层，不重新排版，也不重组别处。
 */

/** 最快多久出一条，毫秒。 */
internal const val DRIFT_EVERY = 3_200f
/** 不飘的时候，一条在原地留多久。 */
internal const val DRIFT_STAY = 7_000f
/** 同一行前后两条隔多远，dp。 */
private const val DRIFT_GAP = 72f
/** 十五秒左右横穿一屏，dp 每秒。一行里都一样快，后面的追不上前面的。 */
internal fun driftSpeed(width: Float) = (width / 15).coerceIn(56f, 128f)
/** 原地淡入时第几行从屏宽多少开始。 */
internal fun driftStart(lane: Int) = .07f + .3f * lane
/** 一行最宽多宽，dp：原有上限，原地淡入时还不超过它右边剩下的地方。 */
internal fun driftMaxWidth(width: Float, lane: Int, stay: Boolean): Float {
    val cap = minOf(26 * 19f, width * .62f)
    return if (stay) minOf(cap, width * (1f - driftStart(lane))) else cap
}
/** 原地淡入淡出时，过了 [gone]（0 到 1）有多亮。 */
internal fun driftShade(gone: Float) = when {
    gone < .1f -> gone / .1f
    gone > .88f -> (1f - gone) / .12f
    else -> 1f
}.coerceIn(0f, 1f)

/** 飘着的一条。[wide] 排版以后才知道，单位都是 dp。 */
internal class Fly(val key: Long, val c: TvComment, val lane: Int) {
    var wide = 0f
    /** 从右边走进来多远。 */
    val far = mutableFloatStateOf(0f)
    val shade = mutableFloatStateOf(0f)
    internal var age = 0f
}

/** 谁在飘、走到哪、什么时候出下一条。[stay] 为真时不走，只在原地淡入淡出。 */
internal class DriftRun(items: List<TvComment>, private val width: Float, private val lanes: Int, val stay: Boolean) {
    val up = mutableStateListOf<Fly>()
    // 短的一眼能看完，先出
    private val order = items.sortedBy { if (it.text.length <= 120) 0 else 1 }
    private val speed = driftSpeed(width)
    private var made = 0L
    private var idle = DRIFT_EVERY

    fun tick(ms: Float) {
        var over = false
        for (f in up) {
            f.age += ms
            if (stay) f.shade.floatValue = driftShade(f.age / DRIFT_STAY)
            else if (f.wide > 0) f.far.floatValue += speed * ms / 1000 // 没量出多宽之前先在外面等
            over = over || done(f)
        }
        if (over) up.removeAll(::done)
        idle += ms
        if (idle < DRIFT_EVERY || order.isEmpty()) return
        var lane = -1
        for (i in 0 until lanes) {
            val pick = ((made + i) % lanes).toInt()
            if (free(pick)) { lane = pick; break }
        }
        if (lane < 0) return
        up += Fly(made, order[(made % order.size).toInt()], lane)
        made++
        idle = 0f
    }

    private fun done(f: Fly) = if (stay) f.age >= DRIFT_STAY else f.wide > 0 && f.far.floatValue >= width + f.wide
    private fun free(lane: Int): Boolean {
        val last = up.lastOrNull { it.lane == lane } ?: return true
        return !stay && last.wide > 0 && last.far.floatValue >= last.wide + DRIFT_GAP
    }
}

/** [controls]：按钮和「回到歌曲」正显示着，第一行要让到它们下面。 */
@Composable
internal fun CommentDrift(items: List<TvComment>, still: Boolean, controls: Boolean, modifier: Modifier = Modifier) {
    if (items.isEmpty()) return
    val stay = !LocalGlassEffects.current
    BoxWithConstraints(modifier.clipToBounds()) {
        val tall = maxHeight >= 560.dp
        val width = maxWidth
        val lanes = if (tall) 3 else 2
        val run = remember(items, width, lanes, stay) { DriftRun(items, width.value, lanes, stay) }
        MotionTick(!still, interval = if (stay) 50_000_000L else 0L, sample = true, video = true, maxStep = 100_000_000L) { dt ->
            run.tick(dt * 1000f)
        }
        val top = animateFloatAsState(if (tall) 72f else if (controls) 62f else 27f, if (stay) snap() else tween(500, easing = Settle), label = "drift top")
        run.up.forEach { f -> key(f.key) { FlyLine(f, width, stay) { top.value } } }
    }
}

@Composable
private fun FlyLine(f: Fly, width: Dp, stay: Boolean, top: () -> Float) {
    val density = LocalDensity.current.density
    Row(
        Modifier.graphicsLayer {
            translationY = (top() + 48f * f.lane) * density
            translationX = (if (stay) width.value * driftStart(f.lane) else width.value - f.far.floatValue) * density
            alpha = if (stay) f.shade.floatValue else 1f
        }.onSizeChanged { f.wide = it.width / density }
            .widthIn(max = driftMaxWidth(width.value, f.lane, stay).dp).height(39.dp)
            .background(Color(0x61090F12), RoundedCornerShape(topStart = 19.5.dp, topEnd = 19.5.dp, bottomEnd = 19.5.dp, bottomStart = 7.dp))
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(remember(f) { f.c.text.replace(Regex("\\s+"), " ") }, Modifier.weight(1f, fill = false), color = Ink.copy(alpha = .95f), fontSize = 19.sp,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        if (f.c.likes > 0) Text("♥\uFE0E ${likes(f.c.likes)}", color = Color(0xFFF28B95), fontSize = 14.sp, maxLines = 1, softWrap = false)
    }
}
