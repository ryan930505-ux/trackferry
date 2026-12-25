package com.trackferry.nativeapp.data

import com.sun.net.httpserver.HttpServer
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.QualityTier
import com.trackferry.nativeapp.model.RouteKind
import com.trackferry.nativeapp.model.RouteStatus
import com.trackferry.nativeapp.model.ServerConfig
import com.trackferry.nativeapp.network.ClientApiService
import com.trackferry.nativeapp.network.RouteSelector
import com.trackferry.nativeapp.player.PlaybackStore
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

class RemoteControlContractTest {
    private lateinit var server: HttpServer
    private lateinit var filesDir: File
    private val lastBody = AtomicReference("")

    @Before
    fun setUp() {
        filesDir = kotlin.io.path.createTempDirectory("tf_remote_control").toFile()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext("/api/client/v1/outputs/tv-1/commands") { exchange ->
                lastBody.set(exchange.requestBody.bufferedReader().use { it.readText() })
                val body = """{"confirmed":true}""".toByteArray(StandardCharsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            createContext("/api/devices/sp-1/control") { exchange ->
                lastBody.set(exchange.requestBody.bufferedReader().use { it.readText() })
                exchange.sendResponseHeaders(204, -1)
                exchange.close()
            }
            start()
        }
    }

    @After
    fun tearDown() {
        server.stop(0)
        filesDir.deleteRecursively()
    }

    @Test
    fun longCastListIsShownButNotMoved() = runBlocking {
        server.createContext("/api/client/v1/outputs/tv-1/snapshot") { exchange ->
            val body = """{"playback":{"revision":"r0@5","entry":"e","index":0,"count":1,"phase":"playing"},
                "items":[{"id":1,"title":"甲"}],"whole":false}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        val base = "http://127.0.0.1:${server.address.port}"
        val service = ClientApiService()
        val repository = NetworkRepository(
            filesDir = filesDir, apiService = service, routeSelector = RouteSelector(service),
            serverConfigProvider = { ServerConfig(lanUrl = base, serverId = "srv", deviceToken = "demo") },
            routeStatusProvider = { RouteStatus(RouteKind.Lan, base, serverId = "srv") },
        )
        assertEquals("甲", repository.tvSnapshot("tv-1").getOrThrow().tracks.single().title)
        assertTrue(repository.takeTvSnapshot("tv-1").exceptionOrNull()?.message.orEmpty().contains("20,000"))
    }

    @Test
    fun folderResumeUsesTrackIdentityAndRecursiveScope() = runBlocking {
        val id = "fld:files:root"
        server.createContext("/api/client/v1/folders/$id") { exchange ->
            lastBody.set(exchange.requestURI.query)
            val body = """{"folder":{"id":"$id"},"tracks":[{"id":2,"title":"乙"},{"id":1,"title":"甲"}],
                "listening":{"ordered":true,"remember":true},"playback_id":"libfolder:$id:recursive",
                "resume":{"recursive":true,"track_id":1,"index":0,"position_ms":3200}}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        val queue = ClientApiService().getFolderDetail(
            "http://127.0.0.1:${server.address.port}", "demo", id, recursive = true,
        ).getOrThrow()
        val resume = requireNotNull(queue.resume)
        assertTrue(lastBody.get().contains("only=recursive"))
        assertTrue(resume.recursive && queue.listening.ordered)
        assertEquals("libfolder:$id:recursive", queue.playbackId)
        assertEquals(1, queue.indexFor(resume))
        assertEquals(-1, queue.indexFor(resume.copy(trackId = "missing")))
        val client = ClientApiService()
        val base = "http://127.0.0.1:${server.address.port}"
        client.getFolderDetail(base, "demo", id, recursive = false).getOrThrow()
        assertTrue(lastBody.get().contains("only=direct"))
        client.getFolderDetail(base, "demo", id).getOrThrow()
        assertFalse(lastBody.get().contains("only="))
        server.createContext("/api/client/v1/folders/tree") { exchange ->
            lastBody.set(exchange.requestURI.query)
            val body = """{"enabled":true,"available":true}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        val summary = client.getFoldersTree(base, "demo", summary = true).getOrThrow()
        assertEquals("summary=1", lastBody.get())
        assertTrue(summary.enabled && summary.available && summary.nodes.isEmpty())
    }

    @Test
    fun remoteSeekUsesTheProtocolFieldForEachTargetType() = runBlocking {
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        val config = ServerConfig(
            lanUrl = baseUrl,
            serverId = "srv-remote-control",
            deviceToken = "device-token",
            lanQuality = QualityTier.Original,
        )
        val route = RouteStatus(RouteKind.Lan, baseUrl, serverId = config.serverId)
        val repository = NetworkRepository(
            filesDir = filesDir,
            apiService = ClientApiService(),
            routeSelector = RouteSelector(ClientApiService()),
            serverConfigProvider = { config },
            routeStatusProvider = { route },
        )

        val tv = OutputTarget("tv-1", "电视", "", OutputKind.Tv)
        assertTrue(repository.sendRemoteControl(tv, "seek", positionMs = 12_345L).isSuccess)
        val tvBody = JSONObject(lastBody.get())
        assertEquals(12_345L, tvBody.getLong("position_ms"))
        assertFalse(tvBody.has("position"))

        val speaker = OutputTarget("sp-1", "音箱", "", OutputKind.XiaoAi)
        val store = PlaybackStore(initialQueue = emptyList())
        assertEquals(null, store.remotePlayAction(true, sandbox = false))
        store.setOutputTarget(speaker.id)
        store.showRemoteIdle()
        for (playing in listOf(true, false)) {
            val action = requireNotNull(store.remotePlayAction(playing, sandbox = false))
            assertTrue(repository.sendRemoteControl(speaker, action).isSuccess)
            assertEquals(if (playing) "play" else "pause", JSONObject(lastBody.get()).getString("action"))
            assertEquals(playing, store.state.value.isPlaying)
        }
        repository.setHomeControlAllowed(false)
        assertTrue(repository.sendRemoteControl(speaker, "play").isFailure)
        assertEquals("pause", JSONObject(lastBody.get()).getString("action"))
        repository.setHomeControlAllowed(true)
        assertTrue(repository.sendRemoteControl(speaker, "seek", positionMs = 23_456L).isSuccess)
        val speakerBody = JSONObject(lastBody.get())
        assertEquals(23_456L, speakerBody.getLong("position"))
        assertFalse(speakerBody.has("position_ms"))
    }
}
