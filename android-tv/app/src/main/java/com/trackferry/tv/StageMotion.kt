package com.trackferry.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.exp
import kotlin.math.roundToInt

internal sealed interface StageChoice {
    val id: String
    val label: String
}

internal data class StageStyle(
    val scene: StageScene = StageScene.Aurora,
    val cover: StageCover = StageCover.Original,
    val lyrics: StageLyrics = StageLyrics.Left,
    val wave: StageWave = StageWave.Ridge,
)

/** 播放页此刻可见：没被 MV 盖住，且 Activity 处于前台。默认外观只受它限制，其余动效沿用各自原有规则。 */
@Composable
internal fun stageVisible(covered: Boolean): Boolean {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    return !covered && lifecycle.isAtLeast(Lifecycle.State.STARTED)
}

/** 一份出声时刻的频谱同时供唱片和音波读取。仅在 draw / graphicsLayer 里订阅帧号。 */
internal class StageMotion {
    private val redraw = mutableIntStateOf(0)
    fun observe() { redraw.intValue }
    private val bands = FloatArray(64)
    private val peaks = FloatArray(bands.size)
    private val velocity = FloatArray(bands.size)
    private var average = .2f
    private var sinceBeat = 0f
    private var speed = 0f
    private var lastRipple = -10f
    private var next = 0
    val ripples = FloatArray(9) { -10f }
    var time = 0f; private set
    var bass = 0f; private set
    var energy = 0f; private set
    var beat = 0f; private set
    var angle = 0f; private set
    var arm = 0f; private set

    private fun sample(values: FloatArray, position: Float): Float {
        val i = position.toInt()
        val f = position - i
        return values[i] * (1 - f) + values[minOf(i + 1, values.lastIndex)] * f
    }

    fun band(t: Float) = sample(bands, t.coerceIn(0f, 1f) * bands.lastIndex * .86f)
    fun peak(t: Float) = peaks[(t * peaks.lastIndex * .86f).roundToInt()]
    fun mean(start: Int, end: Int): Float {
        var sum = 0f
        for (i in start until end) sum += bands[i]
        return sum / (end - start)
    }

    // StageVisualizer.cs 的起落速度、低频门限和惯性。直通或静音时不合成假节拍。
    fun advance(raw: FloatArray?, playing: Boolean, dt: Float, vinyl: Boolean = true) {
        val signal = playing && raw != null && raw.any { it > .012f }
        // 无频谱时保留唱片惯性。最后一圈水纹散尽后，其他样式无需反复重画静帧。
        val refresh = signal || vinyl || energy > 0f || time - lastRipple < 2.65f
        val attack = 1 - exp(-dt * 26)
        val release = 1 - exp(-dt * 7)
        for (i in bands.indices) {
            val target = if (!signal) 0f else
                sample(raw, i * raw.lastIndex.toFloat() / bands.lastIndex).coerceIn(.02f, 1f)
            val level = bands[i]
            bands[i] += (target - level) * if (target > level) attack else release
            if (bands[i] < .0001f) bands[i] = 0f
            if (bands[i] >= peaks[i]) velocity[i] = 0f else velocity[i] += dt * 1.6f
            peaks[i] = maxOf(bands[i], peaks[i] - velocity[i] * dt)
        }
        time += dt
        bass = mean(0, 6)
        energy = mean(0, bands.size)
        sinceBeat += dt
        average += (bass - average) * (1 - exp(-dt * 2.2f))
        beat *= exp(-dt * 5.5f)
        val hit = signal && bass > average * 1.22f + .035f && sinceBeat > .24f
        if (hit) { beat = 1f; sinceBeat = 0f }
        if (signal && (hit || time - lastRipple > 1.9f) && time - lastRipple > .32f) {
            lastRipple = time
            ripples[next] = time
            next = (next + 1) % ripples.size
        }
        speed += ((if (vinyl && playing) 28f else 0f) - speed) * (1 - exp(-dt * if (playing) 1.6f else 2.4f))
        angle = (angle + speed * dt) % 360f
        arm += ((if (vinyl && playing) 1f else 0f) - arm) * (1 - exp(-dt * 3.2f))
        if (refresh) redraw.intValue++
    }
}

@Composable
internal fun rememberStageMotion(enabled: Boolean, playing: Boolean, vinyl: Boolean, sample: Boolean = false): StageMotion {
    val motion = remember { StageMotion() }
    var coast by remember(playing) { mutableStateOf(!playing && motion.time > 0f) }
    val start = remember(playing) { motion.time }
    MotionTick(enabled && (playing || coast), interval = 31_000_000L, sample = sample && playing, maxStep = 80_000_000L) { dt ->
        motion.advance(if (playing) spectrum() else null, playing, dt, vinyl)
        if (!playing && motion.time - start >= 2.65f) coast = false
    }
    return motion
}
