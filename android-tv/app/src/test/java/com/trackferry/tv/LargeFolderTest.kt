package com.trackferry.tv

import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.coroutines.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer
import okio.source
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], manifest = Config.NONE)
class LargeFolderTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun titlesOver32MiBAreReadableThroughTheLastSong() {
        val data = files.newFile()
        val title = "春日列车经过山野".repeat(33)
        data.bufferedWriter().use { out ->
            out.write("""{"folder":{"id":"f","name":"山谷","direct_tracks":50000},"tracks":[""")
            for (id in 1..50000) {
                if (id != 1) out.write(",")
                out.write("""{"id":$id,"title":"$title","duration_ms":62000,"cover":"c"}""")
            }
            out.write("""],"resume":{"track_id":50000,"position_ms":1234}}""")
        }
        assertTrue(data.length() > 32L * 1024 * 1024)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(data.source().buffer().asResponseBody(null, data.length())).build()
        }.build()
        val nas = NasConnection(TvLink(Server("http://127.0.0.1".toHttpUrl(), "", ""), ""), http)
        var first: TvFolderDetail? = null
        val detail = runBlocking { nas.folderDetail("f", onPreview = { first = it }) }
        assertEquals(50000, first?.folder?.directTracks)
        assertTrue(checkNotNull(first).tracks.size in 1 until detail.tracks.size)
        assertEquals(50000, detail.tracks.size)
        assertEquals(50000L, detail.tracks.last().id)
        assertEquals(title, detail.tracks.last().title)
        assertEquals(50000L, detail.resumeTrackId)
        assertEquals(1234L, detail.resumePositionMs)
    }

    @Test fun reorderedFieldsRulesAndOnlineQueueEntriesSurviveStreaming() {
        val body = """{"tracks":[{"title":"甲","id":8,"cover":"c","duration_ms":1000},
            {"title":"乙","id":0,"online":"demo:b","source":"demo","by_name":true},
            {"title":"甲","id":8}],"playlist_id":"p","name":"旅途",
            "listening":{"remember":true,"ordered":true},"resume":{"online":"demo:b","position_ms":321},
            "about":{"summary":"山谷","points":["晨光"]}}"""
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        val nas = NasConnection(TvLink(Server("http://127.0.0.1".toHttpUrl(), "", ""), ""), http)
        val queue = runBlocking { nas.listeningQueue(Collection("旅途", "playlist", "p")) }
        assertEquals(listOf(8L, 0L, 8L), queue.tracks.map { it.id })
        assertTrue(queue.ordered && queue.tracks[1].byName)
        assertEquals(1, queue.resumeIndex)
        assertEquals(321L, queue.resumePosition)
        assertEquals("p", queue.playlist)
        assertEquals(listOf("晨光"), queue.about?.points)
    }

    private fun folder(body: String) = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        NasConnection(TvLink(Server("http://127.0.0.1".toHttpUrl(), "", ""), ""), http).folderDetail()
    }

    @Test fun decimalMillisecondsSurviveStreaming() {
        val d = folder("""{"folder":{"id":"f"},"tracks":[{"id":8,"title":"晨光","duration_ms":180000.0}]}""")
        assertEquals(180000L, d.tracks.single().duration)
    }

    @Test fun nullFolderIdIsIncomplete() {
        assertTrue(runCatching { folder("""{"folder":{"id":null},"tracks":[]}""") }.isFailure)
    }

    @Test fun lastArraysReplaceEarlierRows() {
        val d = folder("""{"folder":{"id":"d","direct_tracks":1},
            "children":[{"id":"old"}],"children":null,"tracks":[{"id":1,"title":"晨光"}],
            "tracks":[{"id":2,"title":"晚风"}]}""")
        assertTrue(d.children.isEmpty())
        assertEquals("晚风", d.tracks.single().title)
    }

    @Test fun cancellingBlockedReadsClosesTheCall() = runBlocking {
        for (detail in listOf(true, false)) {
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            lateinit var call: okhttp3.Call
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                call = chain.call()
                started.countDown()
                release.await(5, TimeUnit.SECONDS)
                throw java.io.IOException()
            }.build()
            val nas = NasConnection(TvLink(Server("http://127.0.0.1".toHttpUrl(), "", ""), ""), http)
            val job = launch(Dispatchers.IO) {
                if (detail) nas.folderDetail() else nas.listeningQueue(Collection("旅途", "playlist", "p"))
            }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                job.cancel()
                assertTrue(call.isCanceled())
            } finally {
                release.countDown()
                job.cancelAndJoin()
            }
        }
    }
}
