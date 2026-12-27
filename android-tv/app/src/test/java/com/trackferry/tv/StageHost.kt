package com.trackferry.tv

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** Robolectric 用例之间会重置 Choreographer。各自驱动 Compose 帧，避免复用上次的窗口时钟。 */
internal class StageHost(scale: Float = 1f) {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    val activity: ComponentActivity = controller.get()
    private val clock = BroadcastFrameClock()
    private val scope = CoroutineScope(Dispatchers.Main.immediate + clock + object : MotionDurationScale {
        override val scaleFactor: Float = scale
    })
    private val recomposer = Recomposer(scope.coroutineContext)
    private val runner = scope.launch { recomposer.runRecomposeAndApplyChanges() }
    private var time = 0L

    lateinit var motion: Motion
        private set

    fun show(draw: @Composable () -> Unit) = activity.setContent(recomposer) {
        MotionHost {
            motion = checkNotNull(LocalFrames.current).motion
            draw()
        }
    }

    fun advance(frames: Int = 12, stepNs: Long = 40_000_000L) {
        repeat(frames) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofNanos(stepNs))
            time += stepNs
            clock.sendFrame(time)
        }
    }

    fun close() {
        controller.pause().stop().destroy()
        recomposer.cancel()
        runner.cancel()
        shadowOf(Looper.getMainLooper()).idle()
    }
}
