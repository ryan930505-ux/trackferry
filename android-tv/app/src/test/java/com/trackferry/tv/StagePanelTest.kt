package com.trackferry.tv

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StagePanelTest {
    @Test fun localSelectionsSurviveReopenAndUnknownIdsFallBackSeparately() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val settings = StagePreferences(context)
        assertEquals(StageStyle(), settings.load())
        val chosen = StageStyle(StageScene.Lake, StageCover.Vinyl, StageLyrics.Air, StageWave.Off)
        settings.save(chosen)
        assertEquals(chosen, StagePreferences(context).load())
        context.getSharedPreferences("tv_stage", Context.MODE_PRIVATE).edit().putString("Cover", "unknown").apply()
        assertEquals(chosen.copy(cover = StageCover.Original), StagePreferences(context).load())
    }

    @Test fun remoteCanReachAllChoicesOnTvNarrowAndShortWideScreens() {
        navigate(null)
        navigate(CarFrame(286.dp, 580.dp, Density(1f, 1.15f)))
        navigate(CarFrame(940.dp, 95.dp, Density(1f, 1.15f)))
    }

    @Test fun touchSelectsAndClosesWithFontScaling() {
        val host = StageHost()
        lateinit var view: View
        val style = mutableStateOf(StageStyle())
        var closed = false
        val car = CarFrame(320.dp, 520.dp, Density(1.5f, 1.15f))
        host.show {
            view = LocalView.current
            CompositionLocalProvider(LocalCarFrame provides car, LocalGlassEffects provides false) {
                CarScaled {
                    Box(Modifier.size(car.width, car.height).carLayer { closed = true }) {
                        StagePanel(style.value, { style.value = style.value.choose(it) }, { closed = true })
                    }
                }
            }
        }
        fun tap(label: String) {
            fun find(node: SemanticsNode): SemanticsNode? {
                val text = node.config.getOrNull(SemanticsProperties.Text)
                if (text?.any { it.text == label } == true ||
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            val root = view as ViewRootForTest
            root.measureAndLayoutForTest()
            val tree = root.semanticsOwner.unmergedRootSemanticsNode
            val node = checkNotNull(find(tree)) { label }
            val bounds = node.boundsInRoot
            assertTrue(label, !bounds.isEmpty)
            val now = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, bounds.center.x, bounds.center.y, 0)
                view.dispatchTouchEvent(event)
                event.recycle()
                host.advance(2)
            }
            host.advance()
        }
        try {
            host.advance()
            tap(StageGroup.Cover.title)
            tap(StageCover.Vinyl.label)
            assertEquals(StageCover.Vinyl, style.value.cover)
            assertTrue(!closed)
            tap("关闭舞台")
            assertTrue(closed)
        } finally {
            host.close()
        }
    }

    @Test fun stageDialogUsesMinimalDimAndClearsCoverLyricsAndWaveOnTv() {
        val host = StageHost()
        host.show {
            Box(Modifier.fillMaxSize()) {
                StageDialog(StageStyle(), select = {}, close = {})
            }
        }
        try {
            host.advance()
            val dialogWindow = checkNotNull(ShadowDialog.getLatestDialog()?.window) { "StageDialog 窗口应存在" }
            assertEquals(STAGE_SCRIM, dialogWindow.attributes.dimAmount, .001f)
            assertTrue("StageDialog 压暗应远低于普通弹窗", dialogWindow.attributes.dimAmount < scrimOpacity(false) / 4f)

            fun findComposeRoot(view: View): ViewRootForTest? {
                if (view is ViewRootForTest) return view
                if (view is ViewGroup) for (i in 0 until view.childCount) findComposeRoot(view.getChildAt(i))?.let { return it }
                return null
            }
            val root = checkNotNull(findComposeRoot(dialogWindow.decorView)) { "未找到 StageDialog 根视图" }
            root.measureAndLayoutForTest()
            val boxes = mutableListOf<androidx.compose.ui.geometry.Rect>()
            fun collect(node: SemanticsNode) {
                val hasLabel = node.config.getOrNull(SemanticsProperties.Text)?.isNotEmpty() == true ||
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.isNotEmpty() == true
                if (hasLabel && !node.boundsInRoot.isEmpty) boxes += node.boundsInRoot
                node.children.forEach(::collect)
            }
            collect(root.semanticsOwner.unmergedRootSemanticsNode)
            assertTrue("舞台面板应渲染选项按钮", boxes.isNotEmpty())
            val left = boxes.minOf { it.left }
            val right = boxes.maxOf { it.right }
            val bottom = boxes.maxOf { it.bottom }
            // 960x540 TV 播放页：封面右侧约 342dp，歌词起点约 156dp，音波在下方 320dp 起
            assertTrue("舞台面板应靠右上角避开封面（left=$left, right=$right）", left >= 450f && right <= 940f)
            assertTrue("舞台面板底缘应避开歌词与音波（bottom=$bottom）", bottom <= 120f)
        } finally {
            host.close()
        }
    }

    @Test fun downFromCloseKeepsCurrentStyleForEveryGroup() {
        val host = StageHost()
        val style = mutableStateOf(StageStyle())
        lateinit var focus: FocusManager
        lateinit var input: androidx.compose.ui.input.InputModeManager
        lateinit var view: View
        host.show {
            focus = LocalFocusManager.current
            input = LocalInputModeManager.current
            view = LocalView.current
            CompositionLocalProvider(LocalCarFrame provides null, LocalGlassEffects provides false) {
                CarScaled {
                    Box(Modifier.size(960.dp, 540.dp)) {
                        StagePanel(style.value, { choice ->
                            val next = style.value.choose(choice)
                            if (next != style.value) style.value = next
                        }, {})
                    }
                }
            }
        }
        fun settle() = host.advance()
        fun move(direction: FocusDirection) {
            assertTrue("focus stalled at " + style.value + " going " + direction, focus.moveFocus(direction))
            settle()
        }
        fun labelOf(node: SemanticsNode): String? =
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
                ?: node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
        fun labelUnder(node: SemanticsNode): String? = labelOf(node) ?: node.children.firstNotNullOfOrNull(::labelUnder)
        fun click(label: String) {
            val root = view as ViewRootForTest
            root.measureAndLayoutForTest()
            fun action(node: SemanticsNode): (() -> Boolean)? {
                val click = node.config.getOrNull(SemanticsActions.OnClick)?.action
                if (click != null && labelUnder(node) == label) return click
                return node.children.firstNotNullOfOrNull(::action)
            }
            val click = checkNotNull(action(root.semanticsOwner.unmergedRootSemanticsNode)) { label }
            assertTrue(label, click())
            settle()
        }
        try {
            settle()
            input.requestInputMode(InputMode.Keyboard)
            settle()
            move(FocusDirection.Up)
            repeat(StageGroup.entries.size) { move(FocusDirection.Right) }
            for ((index, group) in StageGroup.entries.withIndex()) {
                click(group.title)
                val before = style.value
                move(FocusDirection.Down)
                assertEquals("从关闭向下不应改变 ${group.title} 的选择", before, style.value)
                move(FocusDirection.Up)
                repeat(StageGroup.entries.lastIndex - index + 1) { move(FocusDirection.Right) }
            }
        } finally {
            host.close()
        }
    }

    @Test fun rapidChoicesBeforeRecompositionStayInSyncWithFocus() {
        val host = StageHost()
        val style = mutableStateOf(StageStyle())
        lateinit var focus: FocusManager
        lateinit var input: androidx.compose.ui.input.InputModeManager
        lateinit var view: View
        host.show {
            focus = LocalFocusManager.current
            input = LocalInputModeManager.current
            view = LocalView.current
            CompositionLocalProvider(LocalCarFrame provides null, LocalGlassEffects provides false) {
                CarScaled {
                    Box(Modifier.size(960.dp, 540.dp)) {
                        StagePanel(style.value, { choice ->
                            val next = style.value.choose(choice)
                            if (next != style.value) style.value = next
                        }, {})
                    }
                }
            }
        }
        fun settle() = host.advance()
        try {
            settle()
            input.requestInputMode(InputMode.Keyboard)
            settle()
            assertTrue(focus.moveFocus(FocusDirection.Right))
            assertTrue(focus.moveFocus(FocusDirection.Left))
            settle()
            assertEquals(StageScene.Aurora, style.value.scene)
            val root = view as ViewRootForTest
            root.measureAndLayoutForTest()
            fun labelOf(node: SemanticsNode): String? =
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
                    ?: node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
            fun labelUnder(node: SemanticsNode): String? = labelOf(node) ?: node.children.firstNotNullOfOrNull(::labelUnder)
            fun focusedLabel(node: SemanticsNode): String? {
                if (node.config.getOrNull(SemanticsProperties.Focused) == true) labelUnder(node)?.let { return it }
                return node.children.firstNotNullOfOrNull(::focusedLabel)
            }
            assertEquals(StageScene.Aurora.label, focusedLabel(root.semanticsOwner.unmergedRootSemanticsNode))
        } finally {
            host.close()
        }
    }

    @Test fun calmStageExplainsMotionWithoutBlockingCoverOrLyrics() {
        val host = StageHost()
        try {
            ScreenSettings.choose(host.activity, MotionMode.Simple)
            host.show {
                Box(Modifier.fillMaxSize()) {
                    StageDialog(StageStyle(), select = {}, close = {})
                }
            }
            try {
                host.advance()
                val dialogWindow = checkNotNull(ShadowDialog.getLatestDialog()?.window) { "StageDialog 窗口应存在" }
                fun findComposeRoot(view: View): ViewRootForTest? {
                    if (view is ViewRootForTest) return view
                    if (view is ViewGroup) for (i in 0 until view.childCount) findComposeRoot(view.getChildAt(i))?.let { return it }
                    return null
                }
                val root = checkNotNull(findComposeRoot(dialogWindow.decorView)) { "未找到 StageDialog 根视图" }
                root.measureAndLayoutForTest()
                val boxes = mutableListOf<androidx.compose.ui.geometry.Rect>()
                val labels = mutableListOf<String>()
                fun collect(node: SemanticsNode) {
                    val texts = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                    if (texts.isNotEmpty() && !node.boundsInRoot.isEmpty) boxes += node.boundsInRoot
                    labels += texts
                    node.children.forEach(::collect)
                }
                collect(root.semanticsOwner.unmergedRootSemanticsNode)
                assertTrue("简化时告知调整入口", labels.any { "画面动效" in it })
                val bottom = boxes.maxOf { it.bottom }
                assertTrue("降动效说明也不能让面板挡住封面和歌词（bottom=$bottom）", bottom <= 120f)
            } finally {
                host.close()
            }
        } finally {
            ScreenSettings.choose(host.activity, MotionMode.Auto)
        }
    }

    private fun navigate(car: CarFrame?) {
        val host = StageHost()
        val style = mutableStateOf(StageStyle())
        lateinit var focus: FocusManager
        lateinit var input: androidx.compose.ui.input.InputModeManager
        host.show {
            focus = LocalFocusManager.current
            input = LocalInputModeManager.current
            CompositionLocalProvider(LocalCarFrame provides car, LocalGlassEffects provides false) {
                CarScaled {
                    Box(Modifier.size(car?.width ?: 960.dp, car?.height ?: 540.dp)) {
                        StagePanel(style.value, { style.value = style.value.choose(it) }, {})
                    }
                }
            }
        }
        fun settle() = host.advance()
        fun move(direction: FocusDirection) {
            assertTrue("focus stalled at " + style.value + " going " + direction, focus.moveFocus(direction))
            settle()
        }
        try {
            settle()
            input.requestInputMode(InputMode.Keyboard)
            settle()
            assertEquals(StageStyle(), style.value)
            move(FocusDirection.Left)
            assertEquals(StageScene.Lake, style.value.scene)
            for (group in StageGroup.entries) {
                if (group != StageGroup.Scene) {
                    val before = style.value
                    move(FocusDirection.Up)
                    move(FocusDirection.Right)
                    move(FocusDirection.Down)
                    assertEquals(before, style.value)
                    if (group == StageGroup.Lyrics) move(FocusDirection.Left)
                }
                for ((i, choice) in group.choices.withIndex()) {
                    if (i != 0) move(FocusDirection.Right)
                    assertEquals(choice, group.current(style.value))
                }
            }
        } finally {
            host.close()
        }
    }
}
