package com.trackferry.tv

import android.app.UiModeManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/*
 * 车机模式的设置和计算，都在这一个文件里；画面和手指操作在 CarScreen.kt。
 * 关着时 [LocalCarFrame] 是 null，各页走原来的路，电视的样子和按键都不变。
 * 以后要加的车机设置（缓存、弱网等）也放进 [CarMode]，同一个 "car" 存储。
 */

/** 界面大小。[times] 是相对自动算出来的大小。 */
internal enum class CarSize(val key: String, val label: String, val note: String, val times: Float) {
    Auto("auto", "自动", "按这块屏幕的大小和形状来", 1f),
    Small("small", "小", "一屏多放一些", .85f),
    Large("large", "大", "字和按钮大一些", 1.2f),
    Huge("huge", "特大", "字和按钮最大", 1.4f),
}

internal object CarMode {
    private val active = MutableStateFlow(false)
    private val chosen = MutableStateFlow(CarSize.Auto)
    private val shown = MutableStateFlow(false)
    private val room = MutableStateFlow(CarKeep.Off)
    private val quality = MutableStateFlow(320)
    private val metered = MutableStateFlow(false)
    private val paused = MutableStateFlow(false)
    val keepKbps: StateFlow<Int> = quality
    val keepMetered: StateFlow<Boolean> = metered
    val keepPaused: StateFlow<Boolean> = paused
    val on: StateFlow<Boolean> = active
    val size: StateFlow<CarSize> = chosen
    /** 歌曲最多在本机存多少，见 CarStore.kt。关着车机模式时不看它。 */
    val keep: StateFlow<CarKeep> = room
    /** 设置里有没有「车机模式」这一项。 */
    val offered: StateFlow<Boolean> = shown
    /** 刚在设置里开关过：整页会重新排，回来还停在这一项。 */
    private var returning = false

    private fun store(context: Context): SharedPreferences = context.getSharedPreferences("car", Context.MODE_PRIVATE)

    fun load(context: Context) {
        val television = television(context)
        val touch = touchscreen(context)
        val kept = store(context)
        active.value = if (kept.contains("on")) kept.getBoolean("on", false) else carByDefault(television, touch)
        chosen.value = CarSize.entries.firstOrNull { it.key == kept.getString("size", null) } ?: CarSize.Auto
        shown.value = shown.value || carOffered(television, touch, active.value)
        if (active.value) loadKeep(context)
    }

    /** 第一次按剩余空间定，之后就按那次的来。 */
    private fun loadKeep(context: Context) {
        val app = context.applicationContext
        val settings = store(app)
        quality.value = settings.getInt("keep_kbps", 320)
        metered.value = settings.getBoolean("keep_metered", false)
        paused.value = settings.getBoolean("keep_paused", false)
        val kept = settings.getString("keep", null)
        CarKeep.entries.firstOrNull { it.key == kept }?.let { room.value = it; return }
        CoroutineScope(Dispatchers.Main).launch {
            val free = withContext(Dispatchers.IO) { app.noBackupFilesDir.usableSpace }
            if (!store(app).contains("keep")) choose(app, keepByDefault(free))
        }
    }

    fun keepQuality(context: Context, kbps: Int) {
        require(kbps == 320 || kbps == 192 || kbps == 0)
        store(context).edit().putInt("keep_kbps", kbps).apply()
        quality.value = kbps
    }

    fun allowMetered(context: Context, allow: Boolean) {
        store(context).edit().putBoolean("keep_metered", allow).apply()
        metered.value = allow
    }

    fun pauseKeep(context: Context, pause: Boolean) {
        store(context).edit().putBoolean("keep_paused", pause).apply()
        paused.value = pause
    }

    fun choose(context: Context, keep: CarKeep) {
        store(context).edit().putString("keep", keep.key).apply()
        if (keep == CarKeep.Off) CarStore.stopAhead?.invoke()
        room.value = keep
    }

    fun choose(context: Context, on: Boolean) {
        returning = active.value != on
        store(context).edit().putBoolean("on", on).apply()
        shown.value = true
        if (on) loadKeep(context)
        if (!on) CarStore.stopAhead?.invoke()
        active.value = on
    }

    fun choose(context: Context, size: CarSize) {
        store(context).edit().putString("size", size.key).apply()
        chosen.value = size
    }

    /** 有的车机谎称自己是电视。真被手指碰过，或在「关于」上连按五下确认，才把这一项亮出来。 */
    fun offer() { shown.value = true }

    fun takeReturn(): Boolean = returning.also { returning = false }

    private fun television(context: Context): Boolean {
        val packages = context.packageManager
        val mode = (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType
        return isTelevision(
            mode == Configuration.UI_MODE_TYPE_TELEVISION,
            packages.hasSystemFeature(PackageManager.FEATURE_LEANBACK),
            @Suppress("DEPRECATION") packages.hasSystemFeature(PackageManager.FEATURE_TELEVISION),
        )
    }

    private fun touchscreen(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) &&
            context.resources.configuration.touchscreen != Configuration.TOUCHSCREEN_NOTOUCH
}

internal fun isTelevision(uiMode: Boolean, leanback: Boolean, feature: Boolean): Boolean = uiMode || leanback || feature

/** 用户没选过时开不开。 */
internal fun carByDefault(television: Boolean, touch: Boolean): Boolean = !television && touch

/** 已经打开的要能关掉。没报电视标记的无触屏盒子也默认隐藏。 */
internal fun carOffered(television: Boolean, touch: Boolean, on: Boolean): Boolean = on || carByDefault(television, touch)

/** 现有页面最少要这么大才放得下；选得再大也不会小于它，所以总能回到设置里改回来。 */
private const val FIT_WIDTH = 480f
private const val FIT_HEIGHT = 320f

/**
 * 1dp 画成多少像素。车机报的 densityDpi、xdpi 常常是错的，这里都不用，只看像素数和形状：
 * 让页面的逻辑大小接近电视那样，矮长的屏按高算，竖屏按宽算。
 *
 * [display] 是整块屏能用的地方，[window] 是应用现在占的地方。分屏时按整块屏定大小，
 * 字不会跟着窗口忽大忽小，窗口实在放不下才收小。
 */
internal fun carDensity(displayWidth: Int, displayHeight: Int, windowWidth: Int, windowHeight: Int, size: CarSize): Float {
    val shape = displayWidth.toFloat() / displayHeight.coerceAtLeast(1)
    val wide = when { shape >= 1.5f -> 840f; shape >= 1.15f -> 760f; else -> 620f }
    val high = when { shape >= 3.8f -> 360f; shape >= 3f -> 400f; else -> 460f }
    val ideal = minOf(displayWidth / wide, displayHeight / high) * size.times
    val fits = minOf(windowWidth / FIT_WIDTH, windowHeight / FIT_HEIGHT)
    return minOf(ideal, fits).coerceIn(.6f, 8f)
}

/** 车机上现在这块地方的逻辑大小；弹层拿它里面的 [density] 跟着一起缩放。 */
internal data class CarFrame(val width: Dp, val height: Dp, val density: Density) {
    /** 窄：并排放不下的改成少几列或能横着滑。 */
    val slim: Boolean get() = width < 760.dp
    /** 分屏或竖屏放到特大时，歌名旁放不下完整的来源和时长。 */
    val narrow: Boolean get() = width <= 600.dp
    /** 自动档最矮还有 360dp，再矮就先保歌词。 */
    val low: Boolean get() = height < 350.dp
    /** 竖：封面在上，歌词在下。 */
    val tall: Boolean get() = height > width * 1.15f
}

/** null 就是没开车机模式。 */
internal val LocalCarFrame = staticCompositionLocalOf<CarFrame?> { null }

/** 手指点的地方至少这么大。 */
internal val TouchMin: Dp = 48.dp
internal fun Dp.forTouch(car: CarFrame?): Dp = if (car == null) this else max(this, TouchMin)

/** 页面两边留多宽。超长屏把内容收在中间，不拉散。 */
internal fun gutterOf(width: Dp, part: Float, car: CarFrame?): Dp =
    if (car == null) width * part else max(min(width * part, 56.dp), (width - car.height * 3f) / 2)
