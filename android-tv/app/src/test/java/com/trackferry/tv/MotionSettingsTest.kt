package com.trackferry.tv

import android.app.ActivityManager
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLog
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h640dp-land-television-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MotionSettingsTest {
    @Test fun settingsApplyImmediatelyAndLoadAgain() {
        val host = StageHost()
        val context = host.activity
        ScreenSettings.load(context)
        assertEquals(MotionMode.Auto, ScreenSettings.motion.value)
        var glass = false
        host.show {
            glass = LocalGlassEffects.current
            CompositionLocalProvider(LocalCarFrame provides CarFrame(960.dp, 640.dp, Density(1f))) {
                Column { ScreenPane(true, false, remember { FocusRequester() }) {} }
            }
        }
        try {
            host.advance()
            repeat(400) { host.motion.frame(40_000_000L) }
            host.advance()
            assertEquals(MotionTier.Reduced, host.motion.tier)
            assertTrue(glass)
            val other = context.createDeviceProtectedStorageContext()
            for (mode in listOf(MotionMode.Simple, MotionMode.Full, MotionMode.Auto)) {
                CarPageKit.tap(host, mode.label)
                assertEquals(mode, ScreenSettings.motion.value)
                assertEquals(mode != MotionMode.Simple, glass)
                assertEquals(if (glass) MotionTier.Full else MotionTier.Simple, host.motion.tier)
                // 先读一份不同的偏好，排除内存里的旧值。
                ScreenSettings.choose(other, if (mode == MotionMode.Auto) MotionMode.Full else MotionMode.Auto)
                ScreenSettings.load(context)
                assertEquals(mode, ScreenSettings.motion.value)
            }
        } finally {
            ScreenSettings.choose(context, MotionMode.Auto)
            host.close()
        }
    }

    @Test fun lowMemoryIsAutomaticUnlessFullSelected() {
        val host = StageHost()
        val memory = shadowOf(host.activity.getSystemService(ActivityManager::class.java))
        memory.setIsLowRamDevice(true)
        host.show { Column { ScreenPane(true, false, remember { FocusRequester() }) {} } }
        try {
            host.advance()
            val simple = CarPageKit.texts(host)
            assertEquals(MotionTier.Simple, host.motion.tier)
            ScreenSettings.choose(host.activity, MotionMode.Full)
            host.advance()
            repeat(500) { host.motion.frame(120_000_000L) }
            assertTrue(CarPageKit.texts(host).any { it !in simple })
            assertEquals(MotionTier.Full, host.motion.tier)
        } finally {
            memory.setIsLowRamDevice(false)
            ScreenSettings.choose(host.activity, MotionMode.Auto)
            host.close()
        }
    }

    @Test fun logsOnlyTierChangesWithTheChosenStyles() {
        val host = StageHost()
        StagePreferences(host.activity).save(StageStyle(wave = StageWave.Mirror))
        host.show {}
        try {
            host.advance()
            val before = ShadowLog.getLogsForTag("TrackFerry").size
            repeat(500) { host.motion.frame(40_000_000L) }
            repeat(900) { host.motion.frame(16_666_667L) }
            val messages = ShadowLog.getLogsForTag("TrackFerry").drop(before).map { it.msg }
            assertEquals(2, messages.size)
            assertTrue(messages.first().contains("avgMs=40.0"))
            assertTrue(messages.all { "hz=" in it && "tier=" in it && "/mirror" in it })
        } finally {
            host.close()
        }
    }

    @Test fun systemOffEvenWithFullSelected() {
        val host = StageHost(scale = 0f)
        ScreenSettings.choose(host.activity, MotionMode.Full)
        var glass = true
        host.show { glass = LocalGlassEffects.current }
        try {
            host.advance()
            assertEquals(MotionTier.Simple, host.motion.tier)
            assertTrue(!glass)
        } finally {
            ScreenSettings.choose(host.activity, MotionMode.Auto)
            host.close()
        }
    }
}
