package com.trackferry.tv

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertTrue
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 车机页面测试共用：造快照、找字、点按、截图。快照直接塞进 CarKeeper，不跑下载。 */
internal object CarPageKit {
    @Suppress("UNCHECKED_CAST")
    private val shown = CarKeeper::class.java.getDeclaredField("shown").apply { isAccessible = true }.get(CarKeeper) as MutableStateFlow<KeepProgress>

    @Suppress("UNCHECKED_CAST")
    private val copies = CarStore::class.java.getDeclaredField("shown").apply { isAccessible = true }.get(CarStore) as MutableStateFlow<List<CarCopy>>

    @Suppress("UNCHECKED_CAST")
    private val movies = MvIndex::class.java.getDeclaredField("all").apply { isAccessible = true }.get(MvIndex) as MutableStateFlow<Set<Long>>
    fun movies(vararg tracks: Long) { movies.value = tracks.toSet() }

    fun show(progress: KeepProgress) { shown.value = progress }
    fun stored(songs: List<NasTrack>) { copies.value = songs.map { CarCopy("o/${it.id}/320", it.id, 320, 7_200_000, true, 0, it) } }
    fun reset() { shown.value = KeepProgress(); copies.value = emptyList(); movies(); CarPicks.dismiss(); CarPicks.hush() }

    /** 忘掉首页提醒里看过的问题。 */
    fun unseen(context: Context) {
        context.getSharedPreferences("car", Context.MODE_PRIVATE).edit().apply { for (key in listOf("owner", "broken", "Metered", "NoSpace", "Failed")) remove("seen_$key") }.apply()
        KeepAlerts.load(context)
    }

    fun link() = TvLink(Server("http://127.0.0.1:1/".toHttpUrl(), "家", "pin"), "test")
    fun song(id: Long, title: String = "歌 $id") = NasTrack(id, title, "歌手 ${id % 7}", "专辑 ${id % 11}", "", 180_000)

    fun list(type: String, id: String, name: String, ids: List<Long>, skipped: Int = 0) =
        KeptList(KeepKey(type, id), name, "", false, "", -1, 0, 0, skipped, ids)

    /** [phases] 没提到的都算存好了。 */
    fun progress(status: KeepStatus, lists: List<KeptList>, phases: Map<Long, KeepPhase> = emptyMap(), reasons: Map<Long, String> = emptyMap(),
                 left: Long? = null, short: Int = 0, shortBytes: Long = 0): KeepProgress {
        val tasks = lists.flatMap { it.ids }.distinct().associateWith { id ->
            val phase = phases[id] ?: KeepPhase.Stored
            KeepTask(song(id), 320, phase, reason = reasons[id].orEmpty(), bytes = if (phase == KeepPhase.Stored) 7_200_000 else 0, total = 7_200_000)
        }
        fun bad(id: Long) = tasks.getValue(id).phase.let { it == KeepPhase.Failed || it == KeepPhase.Missing }
        fun good(id: Long) = tasks.getValue(id).phase == KeepPhase.Stored
        val states = lists.map { l -> KeepListState(l, l.ids.count(::good), l.ids.count(::bad), if (l.ids.all(::good)) KeepStatus.Complete else status) }
        return KeepProgress(NasPlayback.connection?.let { CarLibrary.owner(it.link) } ?: "o", status, states, tasks, tasks.keys.count(::good), tasks.keys.count(::bad),
            tasks.values.sumOf { it.bytes }, tasks.size * 7_200_000L, left, short, shortBytes)
    }

    class Node(val text: String, val bounds: Rect, val clickable: Rect?, val view: View)

    private fun roots(view: View): List<View> = if (view is ViewRootForTest) listOf(view)
        else (view as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { roots(g.getChildAt(it)) } }.orEmpty()

    /** 最上面那个窗口：有弹窗就是弹窗。 */
    fun window(host: StageHost): Window = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window ?: host.activity.window

    fun nodes(window: Window): List<Node> = roots(window.decorView).flatMap { view ->
        val root = view as RootForTest
        (view as ViewRootForTest).measureAndLayoutForTest()
        buildList {
            fun walk(node: SemanticsNode, press: Rect?) {
                val here = if (node.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick) != null) node.boundsInRoot else press
                val words = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
                    ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("")
                if (!words.isNullOrEmpty() && !node.boundsInRoot.isEmpty) add(Node(words, node.boundsInRoot, here, view))
                node.children.forEach { walk(it, here) }
            }
            walk(root.semanticsOwner.unmergedRootSemanticsNode, null)
        }
    }

    fun texts(host: StageHost): List<String> = nodes(window(host)).map { it.text }

    fun tap(host: StageHost, label: String) {
        val node = checkNotNull(nodes(window(host)).firstOrNull { it.text == label }) { "$label 不在 ${texts(host)}" }
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, node.bounds.center.x, node.bounds.center.y, 0)
            node.view.dispatchTouchEvent(event)
            event.recycle()
            host.advance(2)
        }
        host.advance()
    }

    fun shoot(window: Window, name: String) {
        System.setProperty("robolectric.pixelCopyRenderMode", "hardware")
        val view = window.decorView
        val shot = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        val thread = HandlerThread("shot").apply { start() }
        PixelCopy.request(window, shot, { done.countDown() }, Handler(thread.looper))
        assertTrue(done.await(20, TimeUnit.SECONDS))
        thread.quit()
        File("build/car-pages").apply { mkdirs() }.resolve("$name.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }
}
