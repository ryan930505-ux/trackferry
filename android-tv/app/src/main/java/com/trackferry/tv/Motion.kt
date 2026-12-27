package com.trackferry.tv

import android.animation.ValueAnimator
import android.app.ActivityManager
import android.os.Build
import android.hardware.display.DisplayManager
import android.util.Log
import android.view.Display
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner

internal enum class MotionMode(val label: String, val description: String) {
    Auto("自动", "根据流畅度调整，优先保留画面效果"),
    Full("始终完整", "保留全部动效，较慢的设备可能会卡顿"),
    Simple("简化", "关闭背景流动和通透动效，音波仍跟着音乐变化"),
}

internal enum class MotionTier { Full, Reduced, Simple }

/** 每个窗口按实际经过的时间走，只有指定绘制后的下一帧参与耗时平均。 */
internal class Motion(private val changed: (Motion) -> Unit = {}) {
    var tier by mutableStateOf(MotionTier.Full)
        private set
    var hz = 60f
        private set
    var averageNs = 0L
        private set
    var style = StageStyle()
    private var automatic = true
    var period = 16_666_667L
        private set
    private var reason by mutableStateOf("")
    val status get() = reason.ifEmpty {
        when (tier) {
            MotionTier.Full -> "当前动效完整"
            MotionTier.Reduced -> "当前已降低动效帧率，保留全部效果"
            MotionTier.Simple -> "播放不够流畅，当前已简化动效"
        }
    }
    private var recoveryWait = 0L
    private var triedFull = false
    private var retryAfter = 0L
    private var warmup = 4_500_000_000L
    private var elapsed = 0L
    private var frames = 0
    private var total = 0L
    private var slow = 0
    private var smooth = 0

    fun configure(mode: MotionMode, lowRam: Boolean, animations: Boolean, refresh: Float) {
        hz = refresh.takeIf { it.isFinite() && it > 0f } ?: 60f
        period = (1e9 / hz).toLong()
        val simple = !animations || mode == MotionMode.Simple || (mode == MotionMode.Auto && lowRam)
        reason = when {
            !animations -> "系统已关闭动画，当前动效已简化"
            mode == MotionMode.Simple -> "当前动效已简化"
            mode == MotionMode.Auto && lowRam -> "这台设备内存较小，当前动效已简化"
            else -> ""
        }
        val auto = mode == MotionMode.Auto && !simple
        // 输出模式切换只作废旧采样，不抹掉自动判断和退避记录。
        if (!auto || !automatic) {
            recoveryWait = 0L
            triedFull = false
            retryAfter = 0L
            change(if (simple) MotionTier.Simple else MotionTier.Full)
        }
        automatic = auto
        interrupt()
    }

    /** 换曲或重进播放页给自动简化的设备一次重试。面板和暂停只隔离采样。 */
    fun interrupt(retry: Boolean = false, now: Long = System.nanoTime()) {
        if (retry && automatic && tier == MotionTier.Simple && now >= retryAfter) {
            retryAfter = now + 30_000_000_000L
            change(MotionTier.Reduced)
        }
        warmup = maxOf(warmup, 2_000_000_000L)
        elapsed = 0L
        frames = 0
        total = 0L
        slow = 0
        smooth = 0
    }

    private fun change(next: MotionTier) {
        if (tier == next) return
        tier = next
        changed(this)
        slow = 0
        smooth = 0
    }

    fun frame(ns: Long, measured: Boolean = true) {
        if (!automatic || tier == MotionTier.Simple) return
        if (ns !in 1..250_000_000L) { interrupt(); return }
        if (tier == MotionTier.Reduced && recoveryWait > 0) recoveryWait -= ns
        if (warmup > 0L) { warmup -= ns; return }
        elapsed += ns
        if (measured) { frames++; total += ns }
        if (elapsed < 2_000_000_000L) return
        // 最慢的背景降频后约每 160ms 更新一次。连六次都没采到就不判断流畅度。
        val enough = frames >= 6
        if (enough) averageNs = total / frames
        elapsed = 0L
        frames = 0
        total = 0L
        if (!enough) {
            slow = 0
            smooth = 0
            return
        }
        // 降频后，只有持续低于约 12 fps、且确实落后于屏幕很多，才停掉装饰动效。
        val limit = if (tier == MotionTier.Full) maxOf(28_000_000L, period * 17 / 10) else maxOf(83_000_000L, period * 5 / 2)
        slow = if (averageNs > limit) slow + 1 else 0
        smooth = if (averageNs < maxOf(22_000_000L, period * 12 / 10)) smooth + 1 else 0
        if (slow >= 3) change(if (tier == MotionTier.Full) MotionTier.Reduced else MotionTier.Simple)
        // 试升后又慢，下次等 90 秒，再失败等 5 分钟。退避跨曲累计，避免短歌一直等不到恢复。
        if (tier == MotionTier.Reduced && smooth >= 5 && recoveryWait <= 0) {
            recoveryWait = if (triedFull) 300_000_000_000L else 90_000_000_000L
            triedFull = true
            change(MotionTier.Full)
        }
        if (tier == MotionTier.Full && smooth >= 15) {
            recoveryWait = 0L
            triedFull = false
        }
    }

    fun interval(normal: Long): Long = when (tier) {
        MotionTier.Full -> normal
        MotionTier.Reduced -> maxOf(normal * 2, period * 19 / 10)
        MotionTier.Simple -> 120_000_000L
    }
}

/** 一个窗口仅申请一次帧回调。按需读取同一份频谱，绘制频率与采样频率分开。 */
internal class MotionFrames(val motion: Motion) {
    fun interface Draw { fun MotionFrames.render(dt: Float) }
    class Tick(val interval: Long, val sample: Boolean, val media: Boolean = false,
               val maxStep: Long = 50_000_000L, val draw: Draw) {
        var last = 0L
    }

    private val listeners = ArrayList<Tick>()
    private var samplers = 0
    private var measureNext = false
    var focused = true
        set(value) {
            if (field != value) motion.interrupt()
            field = value
        }
    var dialogs = 0
        set(value) {
            if (field != value) motion.interrupt()
            field = value
        }
    var active by mutableStateOf(false)
        private set
    var now = 0L
        private set
    private var last = 0L
    private val raw = FloatArray(Spectrum.BANDS)
    private var sampled = false
    private var heard = false
    fun spectrum(): FloatArray? {
        if (!sampled) { heard = Spectrum.now(raw); sampled = true }
        return if (heard) raw else null
    }

    fun add(tick: Tick) {
        listeners.add(tick)
        if (tick.sample) samplers++
        active = true
    }

    fun remove(tick: Tick) {
        if (!listeners.remove(tick)) return
        active = listeners.isNotEmpty()
        if (tick.sample) {
            samplers--
            if (samplers == 0) motion.interrupt()
        }
    }

    fun pause() {
        motion.interrupt()
        last = 0L
        measureNext = false
        listeners.forEach { it.last = 0L }
    }

    fun frame(time: Long) {
        if (last != 0L && time - last !in 1..250_000_000L) pause()
        val sample = focused && dialogs == 0 && samplers > 0
        if (last != 0L && sample) motion.frame(time - last, measureNext)
        last = time
        sampled = false
        now = time
        measureNext = false
        for (i in listeners.indices) {
            val tick = listeners[i]
            val interval = if (tick.media) tick.interval else motion.interval(tick.interval)
            if (tick.last == 0L) tick.last = time
            val dt = time - tick.last
            if (dt == 0L || dt < interval) continue
            tick.last = time
            if (tick.sample && sample) measureNext = true
            // 给主动降频留一帧取整余量，卡住时仍限制单步；媒体位置读播放器的真时间。
            val limit = maxOf(tick.maxStep, interval + maxOf(motion.period, 20_000_000L))
            with(tick.draw) { render(minOf(dt, limit) / 1e9f) }
        }
    }
}

internal fun View.motionRefresh(): Float = (display ?: context.getSystemService(DisplayManager::class.java)
    .getDisplay(Display.DEFAULT_DISPLAY))?.refreshRate ?: 60f

internal val LocalFrames = staticCompositionLocalOf<MotionFrames?> { null }

@Composable
internal fun MotionHost(content: @Composable () -> Unit) {
    val view = LocalView.current
    val context = view.context
    val frames = remember(view) {
        MotionFrames(Motion { m ->
            val s = m.style
            Log.i("TrackFerry", "motion hz=${m.hz} avgMs=${m.averageNs / 1e6f} tier=${m.tier} " +
                "stage=${s.scene.id}/${s.cover.id}/${s.lyrics.id}/${s.wave.id}")
        }.apply { style = StagePreferences(context).load() })
    }
    val mode by ScreenSettings.motion.collectAsState()
    val lowRam = remember(view) { context.getSystemService(ActivityManager::class.java).isLowRamDevice }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val visible = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    SideEffect { frames.focused = lifecycle.isAtLeast(Lifecycle.State.RESUMED) }
    var refresh by remember(view) { mutableFloatStateOf(view.motionRefresh()) }
    DisposableEffect(view, visible) {
        val displays = context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) {}
            override fun onDisplayRemoved(id: Int) {}
            override fun onDisplayChanged(id: Int) {
                if ((view.display?.displayId ?: Display.DEFAULT_DISPLAY) == id) refresh = view.motionRefresh()
            }
        }
        displays.registerDisplayListener(listener, null)
        refresh = view.motionRefresh()
        onDispose { displays.unregisterDisplayListener(listener) }
    }
    LaunchedEffect(frames, mode, refresh) {
        val scale = coroutineContext[MotionDurationScale]
        snapshotFlow { scale == null || scale.scaleFactor > 0f }.collect { enabled ->
            val system = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()
            frames.motion.configure(mode, lowRam, enabled && system, refresh)
        }
    }
    val running = visible && frames.active
    LaunchedEffect(frames, running) {
        frames.pause()
        val advance = frames::frame
        if (running) while (true) withFrameNanos(advance)
    }
    val effects by remember(frames) { derivedStateOf { frames.motion.tier != MotionTier.Simple } }
    CompositionLocalProvider(LocalFrames provides frames, LocalGlassEffects provides effects, content = content)
}

@Composable
internal fun MotionTick(
    running: Boolean, interval: Long = 0L, sample: Boolean = false, video: Boolean = false,
    media: Boolean = false, maxStep: Long = 50_000_000L, draw: MotionFrames.Draw,
) {
    val frames = LocalFrames.current ?: return
    if (!running || (!video && LocalMvHost.current?.show != null)) return
    val latest by rememberUpdatedState(draw)
    DisposableEffect(frames, interval, sample, media, maxStep) {
        val tick = MotionFrames.Tick(interval, sample, media, maxStep) { dt -> with(latest) { render(dt) } }
        frames.add(tick)
        onDispose { frames.remove(tick) }
    }
}

/** 只在可见页换歌时重试。换音波、开关菜单不会解除降频。 */
@Composable
internal fun RetryMotion(song: Any?, index: Int = 0) {
    val motion = LocalFrames.current?.motion ?: return
    LaunchedEffect(motion, song, index) {
        if (song != null) motion.interrupt(retry = true)
    }
}
