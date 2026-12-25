package com.trackferry.nativeapp.ui

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.trackferry.nativeapp.MainActivity
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.model.ServerConfig
import com.trackferry.nativeapp.player.FakeMvHost
import com.trackferry.nativeapp.player.MvController
import com.trackferry.nativeapp.player.MvPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [34])
class MvShellTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<TrackFerryApp>()
    private val host = FakeMvHost()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var testMv: MvController
    private var origMv: MvController? = null

    private fun pump(ms: Long = 320L) {
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    @Before
    fun attachFakeMv() {
        rule.mainClock.autoAdvance = false
        val field = TrackFerryApp::class.java.getDeclaredField("mv").apply { isAccessible = true }
        origMv = app.mv
        testMv = MvController(host, scope, Dispatchers.Main.immediate)
        rule.runOnUiThread {
            field.set(app, testMv)
            app.setThemePreset(ThemePreset.Mist)
            app.updateServerConfig(ServerConfig(isSandboxMode = true))
        }
        pump()
    }

    @After
    fun restore() {
        origMv?.let { orig ->
            TrackFerryApp::class.java.getDeclaredField("mv").apply { isAccessible = true }.set(app, orig)
        }
        scope.cancel()
    }

    @Test
    fun lightThemeFullScreenStatusBarStaysLightAcrossRootRecompositionAndRestoresOnClose() {
        val bars = WindowInsetsControllerCompat(rule.activity.window, rule.activity.window.decorView)
        assertTrue("浅色主题主界面状态栏应为深色图标", bars.isAppearanceLightStatusBars)

        rule.runOnUiThread { testMv.open(FakeMvHost.track(), 7) }
        pump()
        rule.onNodeWithContentDescription("横屏").performClick()
        pump()
        assertFalse("全屏深色 MV 时状态栏应为浅色图标", bars.isAppearanceLightStatusBars)

        // 触发 TrackFerryRoot 重组（如提示条变化）
        rule.runOnUiThread { app.playbackStore.setErrorMessage("触发主壳重组") }
        pump()
        assertFalse("主壳重组后状态栏图标不能被刷回黑色", bars.isAppearanceLightStatusBars)

        rule.onNodeWithContentDescription("关闭 MV").performClick()
        pump()
        assertTrue("关掉 MV 后状态栏应恢复深色图标", bars.isAppearanceLightStatusBars)
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xxhdpi", sdk = [34])
    fun lightThemeLandscapeStatusBarStaysLightAcrossRootRecompositionAndRestoresOnClose() {
        val bars = WindowInsetsControllerCompat(rule.activity.window, rule.activity.window.decorView)
        assertTrue(bars.isAppearanceLightStatusBars)

        rule.runOnUiThread { testMv.open(FakeMvHost.track(), 7) }
        pump()
        assertFalse("浅色主题横屏看 MV 状态栏应为浅色图标", bars.isAppearanceLightStatusBars)

        rule.runOnUiThread { app.playbackStore.setErrorMessage("触发主壳重组") }
        pump()
        assertFalse("主壳重组后横屏 MV 状态栏不能变黑", bars.isAppearanceLightStatusBars)

        rule.onNodeWithContentDescription("关闭 MV").performClick()
        pump()
        assertTrue("关掉 MV 后应恢复深色图标", bars.isAppearanceLightStatusBars)
    }

    @Test
    fun mainActivityRecreateKeepsMvPlaying() {
        rule.runOnUiThread { testMv.open(FakeMvHost.track(), 7) }
        pump()
        assertEquals(MvPhase.ON, testMv.show.value?.phase)
        assertTrue(host.player.playing)

        rule.activityRule.scenario.recreate()
        pump()
        assertEquals("页面重建时应保住 MV", MvPhase.ON, testMv.show.value?.phase)
        assertFalse("页面重建不应释放播放器", host.player.gone)
        assertTrue("页面重建不应把正在放的 MV 停掉", host.player.playing)
    }
}
