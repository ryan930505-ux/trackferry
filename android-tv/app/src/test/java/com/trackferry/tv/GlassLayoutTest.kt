package com.trackferry.tv

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlassLayoutTest {
    private fun settle() = repeat(12) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)) }

    /** 列表铺到胶囊下面以后，遥控器仍一行行往下走：停住的那行不在胶囊后面，走完最后一行才到胶囊。 */
    @Test
    fun rowsStopAboveTheCapsuleAndTheCapsuleComesLast() {
        val rows = 20
        var at = -1
        var top = 0f
        var bottom = 0f
        var capsule = Rect.Zero
        var list = Rect.Zero
        lateinit var focus: FocusManager
        val first = FocusRequester()
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            focus = LocalFocusManager.current
            val dock = DockRoom()
            CompositionLocalProvider(LocalDock provides dock, LocalGlassEffects provides false) {
                Column {
                Box(Modifier.size(40.dp).onFocusChanged { if (it.isFocused) at = -2 }.focusable()) // 顶栏
                Box(Modifier.fillMaxSize()) {
                    TvAnchorScrolling(keepInViewOnly = true, paddingPx = 16f, dock = dock) {
                        LazyColumn(Modifier.fillMaxSize().focusRequester(dock.list).focusRestorer().onGloballyPositioned { list = it.boundsInRoot() }, contentPadding = dockPadding(vertical = 4.dp)) {
                            items(rows) { i ->
                                Box(Modifier.fillMaxWidth().height(54.dp).then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                                    .onGloballyPositioned { if (at == i) { top = it.positionInRoot().y; bottom = top + it.size.height } }
                                    .onFocusChanged { if (it.isFocused) at = i }.focusable())
                            }
                        }
                    }
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth(.76f).height(66.dp).dockBar(dock)
                        .onGloballyPositioned { capsule = it.boundsInRoot() }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size(40.dp).onFocusChanged { if (it.isFocused) at = rows }.focusable())
                    }
                }
                }
            }
        }
        settle()
        first.requestFocus()
        settle()
        assertEquals("列表要铺到胶囊下面", capsule.bottom, list.bottom, 1f)
        val clear = capsule.top - 20 * 2 // 渐隐从胶囊那一条往上 20dp 开始
        for (i in 1 until rows) {
            focus.moveFocus(FocusDirection.Down)
            settle()
            assertEquals("按一次「下」走一行", i, at)
            assertTrue("第 $i 行停在了渐隐里：$bottom > $clear", bottom <= clear + 1f)
        }
        focus.moveFocus(FocusDirection.Down)
        settle()
        assertEquals("最后一行再往下是胶囊", rows, at)
        focus.moveFocus(FocusDirection.Up)
        settle()
        assertEquals("往上回到刚才那一行", rows - 1, at)
        activity.finish()
    }

    /** 胶囊那一条里看不到列表：有没有列表，画出来都一样；上面照常显示，中间是渐隐。 */
    @Test
    fun nothingOfTheListShowsAroundTheCapsule() {
        System.setProperty("robolectric.pixelCopyRenderMode", "hardware")
        val dock = DockRoom()
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        var root = Rect.Zero
        activity.setContent {
            Box(Modifier.fillMaxSize().background(Color(0xFF402010)).onGloballyPositioned { root = it.boundsInWindow() }) {
                Box(Modifier.fillMaxSize().dockClear(dock).graphicsLayer().background(Color.White))
            }
        }
        fun column(): List<Int> {
            settle()
            val view = activity.window.decorView
            val shot = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            val done = CountDownLatch(1)
            val thread = HandlerThread("shot").apply { start() }
            PixelCopy.request(activity.window, shot, { done.countDown() }, Handler(thread.looper))
            assertTrue(done.await(5, TimeUnit.SECONDS))
            thread.quit()
            return (root.center.y.toInt() until root.bottom.toInt()) // 上半边有标题栏的影子，只看下半边
                .map { shot.getPixel(40, it) and 0xFF }
        }
        assertTrue("没有胶囊时一直画到底", column().all { it == 0xFF })
        dock.measured(132, 36)
        val seen = column()
        val end = seen.size - 132 + 16 // 胶囊上沿：那一条高 66dp，上面留白 8dp
        assertTrue("胶囊上沿往下还有列表", seen.drop(end).all { it == 0x10 })
        assertTrue("渐隐以上不该变淡", seen.take(end - 56).all { it == 0xFF })
        val band = seen.subList(end - 56, end)
        assertTrue("渐隐要一路变淡，没有硬切：$band", band.zipWithNext().all { (a, b) -> b <= a && a - b < 24 })
        assertTrue(band.last() < 0x20)
        activity.finish()
    }
}
