package com.trackferry.nativeapp

import com.trackferry.nativeapp.core.BrandCatalog
import com.trackferry.nativeapp.core.BrandCatalogState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandCatalogTest {
    @Test
    fun earlierRefreshCannotUndoAPresetChange() = runBlocking {
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val base = "http://127.0.0.1"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            started.countDown()
            check(resume.await(5, TimeUnit.SECONDS))
            Response.Builder().request(chain.request()).code(200).message("OK").protocol(Protocol.HTTP_1_1)
                .body("""{"preset":"kitten"}""".toResponseBody()).build()
        }.build()
        val refresh = launch(Dispatchers.IO) { BrandCatalog.sync(base, client) }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            BrandCatalog.applyFromJson(base, client, JSONObject().put("preset", "ferry"))
            resume.countDown()
            refresh.join()
            assertEquals("ferry", BrandCatalog.state.value.preset)
        } finally {
            resume.countDown()
            refresh.join()
            BrandCatalog.selectLocalPreset("koi")
        }
    }

    @Test
    fun eachLoopShowsAllFourCellsBeforeReturningToTheFirst() {
        val presets = BrandCatalog.presets
        assertEquals(presets.size, presets.map { it.atlasRes }.distinct().size)
        for (preset in presets.filter { it.id != "koi" }) {
            assertEquals(listOf(0, 1, 2, 3, 0), (0..4).map { preset.frameAt(it * preset.frameMs) })
        }
        assertEquals(0, BrandCatalog.specOf("koi").frameAt(900))
    }

    @Test
    fun presetsContainEightBuiltInsAndFallbackToKoi() {
        assertEquals(8, BrandCatalog.presets.size)
        assertEquals(
            listOf("koi", "ferry", "vinyl", "glass_note", "cassette", "headphones", "soundwave", "kitten"),
            BrandCatalog.presets.map { it.id },
        )
        assertEquals("koi", BrandCatalog.specOf("unknown_preset").id)
        assertEquals("ferry", BrandCatalog.specOf("ferry").id)
    }

    @Test
    fun stateSwimFlagOnlyEnabledForKoi() {
        assertTrue(BrandCatalogState(preset = "koi").isSwim)
        assertFalse(BrandCatalogState(preset = "ferry").isSwim)
        assertFalse(BrandCatalogState(preset = "custom", custom = true).isSwim)
        assertEquals("自定义图片", BrandCatalogState(preset = "custom", custom = true).label)
    }
}
