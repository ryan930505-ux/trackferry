package com.trackferry.tv

import android.os.Looper
import androidx.compose.runtime.MutableState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** 主界面收口的几件事：页面的 401、解除配对、MV 清单什么时候读。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CarActivityTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val reads = AtomicInteger()
    private val fake = OkHttpClient.Builder().addInterceptor { chain ->
        reads.incrementAndGet()
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body("{}".toResponseBody()).build()
    }.build()
    private val home = NasConnection(TvLink(Server("http://127.0.0.1:1/".toHttpUrl(), "家", "a"), "test"), fake)
    private val activity by lazy { Robolectric.buildActivity(MainActivity::class.java).create().get() }

    @Before fun start() {
        CarMode.choose(app, true)
        NasPlayback.connection = home
    }

    @After fun stop() {
        CarKeeper.checked(home)
        CarStore.release()
        NasPlayback.connection = null
        MvIndex.clear()
        CarMode.choose(app, false)
        CarNet.reset()
    }

    private fun await(what: String, ready: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (!ready()) {
            assertTrue(what, System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun settle() = repeat(40) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }

    @Suppress("UNCHECKED_CAST")
    private fun pair() {
        val saved = MainActivity::class.java.getDeclaredField("saved\$delegate").apply { isAccessible = true }.get(activity) as MutableState<TvLink?>
        saved.value = home.link
        NasPlayback.connection = home
    }

    @Test fun aPageRejectedInTheCarIsCheckedBeforeUnpairing() {
        pair()
        activity.refused(home)
        assertSame("别人的 Wi-Fi 上也可能答 401，配对要留着", home, NasPlayback.connection)
        assertSame(home, CarKeeper.rejected)
        CarMode.choose(app, false)
        activity.refused(home)
        assertNull("电视照旧马上解除", NasPlayback.connection)
    }

    @Test fun unpairingSurvivesBrokenStorage() {
        File(app.noBackupFilesDir, "car_library.db").mkdirs()
        pair()
        activity.forget(deleteKept = true)
        assertNull(NasPlayback.connection)
        await("没说歌没删成") { ShadowToast.getTextOfLatestToast().orEmpty().contains("没删成") }
    }

    @Test fun aLateOfflineAnswerDoesNotStopTheMvListOnATelevision() {
        CarMode.choose(app, false)
        CarNet.lost() // 关掉车机模式后，旧的线路探测才答
        val scope = CoroutineScope(Dispatchers.Main + Job())
        try {
            scope.launch { MvIndex.follow(home) }
            await("电视不读 MV 清单了") { reads.get() == 1 }
        } finally { scope.cancel() }
    }

    @Test fun mvListIsReadAgainAsSoonAsTheCarIsBackOnline() {
        CarNet.lost()
        val scope = CoroutineScope(Dispatchers.Main + Job())
        try {
            scope.launch { MvIndex.follow(home) }
            settle()
            assertEquals("没网时不读", 0, reads.get())
            CarNet.back()
            await("连上后没读") { reads.get() == 1 }
            settle()
            assertEquals("只读一次", 1, reads.get())
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(5))
            await("五分钟后没再读") { reads.get() == 2 }
        } finally { scope.cancel() }
    }
}
