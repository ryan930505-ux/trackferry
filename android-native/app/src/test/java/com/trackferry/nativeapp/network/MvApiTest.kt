package com.trackferry.nativeapp.network

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MvApiTest {
    private val asked = CopyOnWriteArrayList<Pair<String, String?>>()
    private var code = 200
    private var body = "{}"
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            asked += ex.requestURI.toString() to ex.requestHeaders.getFirst("Authorization")
            val same = ex.requestHeaders.getFirst("If-None-Match") == "\"r1\""
            ex.responseHeaders.add("ETag", "\"r1\"")
            val bytes = body.toByteArray()
            if (same) ex.sendResponseHeaders(304, -1) else ex.sendResponseHeaders(code, bytes.size.toLong())
            if (!same) ex.responseBody.write(bytes)
            ex.close()
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val api = ClientApiService()

    @After
    fun stop() = server.stop(0)

    @Test
    fun listUsesEtagAndToleratesOldServers() = runBlocking {
        body = """{"rev":"r1","tracks":[3,7]}"""
        val first = api.mvList(base, "tok", "").getOrThrow()!!
        assertEquals(setOf(3L, 7L), first.tracks)
        assertNull(api.mvList(base, "tok", first.etag).getOrThrow())
        code = 404
        assertEquals(emptySet<Long>(), api.mvList(base, "tok", "").getOrThrow()!!.tracks)
        code = 500
        assertTrue(api.mvList(base, "tok", "").isFailure)
        assertTrue(asked.all { it.second == "Bearer tok" })
    }

    @Test
    fun itemsKeepServerOrderAndMissingFieldsAreHarmless() = runBlocking {
        body = """{"items":[{"id":9,"name":"夜航船","container":"mkv","video":"hevc","audio":"ac3","width":3840,"height":2160,"duration_ms":1000,"size":5},{"id":2}]}"""
        val items = api.mvOf(base, "tok", 7).getOrThrow()
        assertEquals(listOf(9L, 2L), items.map { it.id })
        assertEquals("ac3", items[0].audio)
        assertEquals("", items[1].video)
        code = 404
        assertTrue(api.mvOf(base, "tok", 7).getOrThrow().isEmpty())
    }

    @Test
    fun streamAddressCarriesNoToken() {
        val url = api.mvStreamUrl("$base/", 7, 9)
        assertEquals("$base/api/client/v1/mv/7/stream?v=9", url)
        assertFalse("token" in url)
    }
}
