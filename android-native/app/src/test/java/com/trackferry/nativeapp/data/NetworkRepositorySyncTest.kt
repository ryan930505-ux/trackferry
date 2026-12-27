package com.trackferry.nativeapp.data

import com.sun.net.httpserver.HttpServer
import com.trackferry.nativeapp.model.QualityTier
import com.trackferry.nativeapp.model.RouteKind
import com.trackferry.nativeapp.model.RouteStatus
import com.trackferry.nativeapp.model.ServerConfig
import com.trackferry.nativeapp.network.ClientApiService
import com.trackferry.nativeapp.network.RouteSelector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 大曲库同步与本机镜像读写回归测试：
 * 用 35,000 首虚构曲目走完「分页全量同步 -> 落盘多行镜像 -> 重启重读 -> 增量 catalog_tag 复用」，
 * 验证数据完整性、单页失败重试以及用时上限。
 */
class NetworkRepositorySyncTest {

    private lateinit var server: HttpServer
    private lateinit var filesDir: File

    private val totalTracks = 35_000
    private val totalAlbums = 500
    private val totalArtists = 250
    private val catalogTagValue = "tag-35k-v1"
    private val validToken = "tok-35k-test"
    private val serverId = "srv-35k-test"

    private val failPageOnce = AtomicBoolean(true)
    private val lastIncrementalCatalogParam = AtomicReference("")

    @Before
    fun setUp() {
        filesDir = Files.createTempDirectory("tf_sync_35k").toFile()

        // 预先拼好首屏专辑和歌手 JSON 片段，避免测试服务端本身成为耗时瓶颈
        val albumsJson = buildString(totalAlbums * 96) {
            append('[')
            for (a in 0 until totalAlbums) {
                if (a > 0) append(',')
                val artistIdx = a % totalArtists
                append("{\"id\":\"alb-").append(a)
                append("\",\"name\":\"虚构专辑").append(a)
                append("\",\"artist\":\"虚构歌手").append(artistIdx)
                append("\",\"tracks\":").append(totalTracks / totalAlbums)
                append(",\"added_ms\":").append(1_700_000_000_000L + a)
                append('}')
            }
            append(']')
        }
        val artistsJson = buildString(totalArtists * 72) {
            append('[')
            for (ar in 0 until totalArtists) {
                if (ar > 0) append(',')
                append("{\"name\":\"虚构歌手").append(ar)
                append("\",\"tracks\":").append(totalTracks / totalArtists)
                append(",\"albums\":").append(totalAlbums / totalArtists)
                append('}')
            }
            append(']')
        }

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()

            createContext("/api/client/v1/ping") { ex ->
                respond(ex, 200, """{"ok":true,"server_id":"$serverId","version":"1.20.0","protocol_version":"1"}""")
            }

            createContext("/api/client/v1/outputs") { ex ->
                respond(ex, 200, """{"speakers":[],"tvs":[]}""")
            }

            createContext("/api/lists/netease") { ex ->
                respond(ex, 200, """{"linked":false,"lists":[]}""")
            }

            createContext("/api/lists/netease/mine") { ex ->
                respond(ex, 200, """{"lists":[]}""")
            }

            createContext("/api/client/v1/library/sync") { ex ->
                val params = parseQuery(ex.requestURI.rawQuery.orEmpty())
                val since = params["since"]?.toLongOrNull() ?: 0L
                val cursor = params["cursor"]?.toLongOrNull() ?: 0L
                val limit = (params["limit"]?.toIntOrNull() ?: 1000).coerceIn(1, 1000)
                val catalogParam = params["catalog"].orEmpty()

                // 模拟增量同步：catalog_tag 一致时省略 albums/artists
                if (since > 0L && cursor == 0L) {
                    lastIncrementalCatalogParam.set(catalogParam)
                    val sameTag = catalogParam == catalogTagValue
                    val body = buildString {
                        append("{\"version\":100,\"latest_version\":100,\"full_sync\":false,\"has_more\":false,\"next_cursor\":0,")
                        append("\"tracks\":[],\"deleted_track_ids\":[],")
                        append("\"albums\":").append(if (sameTag) "[]" else albumsJson).append(',')
                        append("\"artists\":").append(if (sameTag) "[]" else artistsJson).append(',')
                        append("\"catalog_tag\":\"").append(catalogTagValue).append("\",")
                        append("\"playlists\":[],\"deleted_playlist_ids\":[]}")
                    }
                    respond(ex, 200, body)
                    return@createContext
                }

                // 故意让第 3 页第一次返回 500，验证单页失败重试不会作废整次同步
                if (cursor == 2000L && failPageOnce.compareAndSet(true, false)) {
                    respond(ex, 500, """{"error":"transient","message":"模拟偶发抖动"}""")
                    return@createContext
                }

                val startId = cursor.toInt() + 1
                val endId = minOf(totalTracks, startId + limit - 1)
                val hasMore = endId < totalTracks
                val nextCursor = if (hasMore) endId.toLong() else 0L

                val body = buildString((endId - startId + 1) * 180 + if (cursor == 0L) albumsJson.length + artistsJson.length else 64) {
                    append("{\"version\":100,\"latest_version\":100,\"full_sync\":true,\"has_more\":")
                    append(hasMore)
                    append(",\"next_cursor\":").append(nextCursor)
                    append(",\"tracks\":[")
                    for (id in startId..endId) {
                        if (id > startId) append(',')
                        val albIdx = (id - 1) % totalAlbums
                        val artIdx = albIdx % totalArtists
                        append("{\"id\":").append(id)
                        append(",\"title\":\"虚构曲目").append(id)
                        append("\",\"artist\":\"虚构歌手").append(artIdx)
                        append("\",\"album\":\"虚构专辑").append(albIdx)
                        append("\",\"album_id\":\"alb-").append(albIdx)
                        append("\",\"duration_ms\":210000,\"format\":\"flac\",\"sample_rate\":44100,\"bits\":16,\"disc_no\":1,\"track_no\":")
                        append(((id - 1) / totalAlbums) + 1)
                        append('}')
                    }
                    append("],\"deleted_track_ids\":[],\"albums\":")
                    append(if (cursor == 0L) albumsJson else "[]")
                    append(",\"artists\":")
                    append(if (cursor == 0L) artistsJson else "[]")
                    append(",\"catalog_tag\":\"")
                    append(if (cursor == 0L) catalogTagValue else "")
                    append("\",\"playlists\":[],\"deleted_playlist_ids\":[]}")
                }
                respond(ex, 200, body)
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
    fun changingVersionDuringFullSyncKeepsPreviousSnapshot() = runBlocking {
        server.removeContext("/api/client/v1/library/sync")
        server.createContext("/api/client/v1/library/sync") { ex ->
            val second = parseQuery(ex.requestURI.rawQuery.orEmpty())["cursor"] == "1"
            val page = if (second) """{"version":2,"full_sync":true,"has_more":false,"tracks":[{"id":2,"title":"乙"}]}"""
                else """{"version":1,"full_sync":true,"has_more":true,"next_cursor":1,"tracks":[{"id":1,"title":"甲"}]}"""
            respond(ex, 200, page)
        }
        val base = "http://127.0.0.1:${server.address.port}"
        val cfg = ServerConfig(lanUrl = base, deviceToken = validToken, serverId = serverId, isSandboxMode = false)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val api = ClientApiService()
            val repo = NetworkRepository(filesDir, api, RouteSelector(api), { cfg },
                { RouteStatus(RouteKind.Lan, base, serverId = serverId) }, scope = scope)
            assertTrue(repo.syncLibrary().isFailure)
            assertTrue(repo.library.value.tracks.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun playlistManagersDistinguishMissingPermissionDataFromNoRestrictions() {
        val old = org.json.JSONObject("{}")
        assertEquals(null, com.trackferry.nativeapp.ui.playlistManagerIds(old))
        val details = org.json.JSONObject("""{"managers":[],"users":[{"id":1,"role":"admin"},
            {"id":2,"role":"member","disabled":true},{"id":3,"role":"member","username":"sample"}]}""")
        assertEquals(emptySet<Long>(), com.trackferry.nativeapp.ui.playlistManagerIds(details))
        assertEquals(listOf(3L), com.trackferry.nativeapp.ui.playlistMembers(details).map { it.first })
        details.getJSONArray("managers").put(org.json.JSONObject().put("id", 3))
        assertEquals(setOf(3L), com.trackferry.nativeapp.ui.playlistManagerIds(details))
    }

    @Test
    fun playlistCreationAndBackupStayWithTheOriginalServer() = runBlocking {
        val base = "http://127.0.0.1:${server.address.port}"
        var config = ServerConfig(lanUrl = base, deviceToken = validToken, serverId = serverId)
        val api = ClientApiService()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo = NetworkRepository(filesDir = filesDir, apiService = api, routeSelector = RouteSelector(api),
            serverConfigProvider = { config }, routeStatusProvider = { RouteStatus(kind = RouteKind.Lan, activeUrl = base, serverId = serverId) }, scope = scope)
        val sent = AtomicReference("")
        server.createContext("/api/lists") { ex ->
            sent.set(org.json.JSONObject(ex.requestBody.bufferedReader().readText()).getString("source"))
            respond(ex, 200, """{"guid":"feiniu~1","name":"测试","local":false,"can_manage":true}""")
        }
        val bytes = java.io.ByteArrayOutputStream().apply {
            java.util.zip.ZipOutputStream(this).use { it.putNextEntry(java.util.zip.ZipEntry("list.json")); it.write(byteArrayOf(1, 2)) }
        }.toByteArray()
        server.createContext("/api/client/v1/playlists/export.zip") { ex ->
            ex.responseHeaders.set("Content-Type", "application/zip")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        try {
            repo.awaitMirror()
            val session = repo.ListSession()
            val created = repo.createPlaylistAt(session, "测试", "feiniu")
            assertEquals("feiniu", sent.get())
            assertTrue(!created.isLocal && created in repo.library.value.playlists)
            val file = File(filesDir, "test.zip")
            session.downloadPlaylistZip(file)
            assertTrue(file.readBytes().contentEquals(bytes))
            // 服务端推送新地址、重新确认身份时家庭控制关一下再开，都不算换了身份
            config = config.copy(wanUrl = "https://music.example.com")
            repo.setHomeControlAllowed(false)
            assertTrue(session.current())
            repo.setHomeControlAllowed(true)
            session.downloadPlaylistZip(file)
            config = config.copy(serverId = "other")
            assertTrue(runCatching { session.downloadPlaylistZip(file) }.isFailure)
        } finally { scope.cancel() }
    }

    @Test
    fun playlistEntryRemovalUsesServerPermissionAndActualRef() = runBlocking {
        assertTrue(com.trackferry.nativeapp.ui.canManagePlaylist(true, false, true))
        assertTrue(!com.trackferry.nativeapp.ui.canManagePlaylist(false, false, false))
        assertTrue(!com.trackferry.nativeapp.ui.canManagePlaylist(true, true, true))
        val base = "http://127.0.0.1:${server.address.port}"
        val cfg = ServerConfig(lanUrl = base, deviceToken = validToken, serverId = serverId)
        val api = ClientApiService()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo = NetworkRepository(filesDir = filesDir, apiService = api, routeSelector = RouteSelector(api),
            serverConfigProvider = { cfg }, routeStatusProvider = { RouteStatus(kind = RouteKind.Lan, activeUrl = base, serverId = serverId) }, scope = scope)
        val sent = AtomicReference("")
        var changed = false
        server.createContext("/api/lists") { ex -> respond(ex, 200, """{"guid":"remote~1","name":"测试","local":false,"trackCount":1}""") }
        server.createContext("/api/lists/remote~1/items") { ex ->
            sent.set(org.json.JSONObject(ex.requestBody.bufferedReader().readText()).getString("ref"))
            respond(ex, 200, """{"changed":$changed}""")
        }
        try {
            repo.awaitMirror()
            repo.createPlaylistAt(repo.ListSession(), "测试", "remote")
            repo.cachePlaylistTracks("remote~1", listOf(com.trackferry.nativeapp.data.SandboxRepository().library.value.tracks.first().copy(id = "7")), 1)
            val before = repo.library.value.playlists
            assertTrue(!repo.removePlaylistEntry(repo.ListSession(), "remote~1", "row-2", "7"))
            assertEquals("row-2", sent.get())
            assertEquals("条目标识过期时歌还在，本地不能先删", before, repo.library.value.playlists)
            assertEquals(listOf("7"), repo.getCachedPlaylistTracks("remote~1").map { it.id })
            changed = true
            assertTrue(repo.removePlaylistEntry(repo.ListSession(), "remote~1", "row-2", "7"))
            assertTrue(repo.getCachedPlaylistTracks("remote~1").isEmpty())
        } finally { scope.cancel() }
    }

    @Test
    fun playlistWriteKeepsOfflineTrackIdsAndIgnoresUnchangedBatchTargets() = runBlocking {
        val base = "http://127.0.0.1:${server.address.port}"
        val cfg = ServerConfig(lanUrl = base, deviceToken = validToken, serverId = serverId)
        val api = ClientApiService()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo = NetworkRepository(
            filesDir = filesDir,
            apiService = api,
            routeSelector = RouteSelector(api),
            serverConfigProvider = { cfg },
            routeStatusProvider = { RouteStatus(kind = RouteKind.Lan, activeUrl = base, serverId = serverId) },
            scope = scope,
        )
        server.createContext("/api/lists") { ex ->
            val name = org.json.JSONObject(ex.requestBody.bufferedReader().readText()).getString("name")
            val guid = if (name == "甲") "local:1" else "local:2"
            respond(ex, 200, """{"guid":"$guid","name":"$name","local":true,"trackCount":0}""")
        }
        server.createContext("/api/library/playlists/local:1/tracks") { ex ->
            respond(ex, 200, """{"changed":true}""")
        }
        server.createContext("/api/lists/local:1/items") { ex ->
            respond(ex, 200, """{"changed":true}""")
        }
        server.createContext("/api/lists/playlist-writes/batch") { ex ->
            respond(
                ex,
                200,
                """{"targets":[{"id":"local:1","status":"changed","added":1},{"id":"local:2","status":"unchanged","unchanged":1}]}""",
            )
        }
        try {
            repo.awaitMirror()
            val sample = SandboxRepository().library.value.tracks
            val t1 = sample[0].copy(id = "1")
            val t2 = sample[1].copy(id = "2")
            repo.createPlaylistAt(repo.ListSession(), "甲", "local")
            repo.createPlaylistAt(repo.ListSession(), "乙", "local")
            repo.cachePlaylistTracks("local:1", listOf(t1), 1)
            repo.cachePlaylistTracks("local:2", listOf(t1), 1)

            // 批量加入后不清空 trackIds；changed 标记重读，unchanged 不标记也不清缓存
            repo.addTracksToPlaylists(listOf("local:1", "local:2"), listOf(t2))
            val pl1 = repo.library.value.playlists.first { it.guid == "local:1" }
            val pl2 = repo.library.value.playlists.first { it.guid == "local:2" }
            assertEquals("批量加入后不得清空现有 trackIds，断网仍需可打开和播放", listOf("1"), pl1.trackIds)
            assertTrue("changed 歌单应标记需重读", repo.isPlaylistTracksStale("local:1"))
            assertTrue("unchanged 歌单不应标记需重读", !repo.isPlaylistTracksStale("local:2"))
            assertEquals("unchanged 歌单的缓存和 trackIds 应保持不变", listOf("1"), repo.getCachedPlaylistTracks("local:2").map { it.id })
            assertEquals(listOf("1"), pl2.trackIds)

            // 单曲加入与移出恢复即时增删，不清空其余 trackIds
            repo.cachePlaylistTracks("local:1", listOf(t1), 1)
            repo.setHomeControlAllowed(false)
            repo.addTrackToPlaylist("local:1", "2")
            val afterAdd = repo.library.value.playlists.first { it.guid == "local:1" }
            assertEquals(listOf("1", "2"), afterAdd.trackIds)
            assertEquals(2, afterAdd.trackCount)

            assertTrue(repo.removePlaylistEntry(repo.ListSession(), "local:1", "ref-1", "1"))
            val afterRemove = repo.library.value.playlists.first { it.guid == "local:1" }
            assertEquals(listOf("2"), afterRemove.trackIds)
            assertEquals(1, afterRemove.trackCount)
            assertTrue(repo.isPlaylistTracksStale("local:1"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun favoriteRemovalChoosesLocationsAndUsesConfirmedHeart() = runBlocking {
        val base = "http://127.0.0.1:${server.address.port}"
        val api = ClientApiService()
        val sent = AtomicReference("")
        server.createContext("/api/library/tracks/7/favorite") { ex ->
            respond(ex, 200, """{"favorite":true,"locations":[{"id":"local"},{"id":"remote"}]}""")
        }
        server.createContext("/api/library/online/favorite") { ex ->
            respond(ex, 200, """{"favorite":true,"locations":[{"id":"local"}]}""")
        }
        server.createContext("/api/client/v1/favorites") { ex ->
            sent.set(ex.requestBody.bufferedReader().readText())
            respond(ex, 200, """{"favorite":true,"targets":[{"id":"local","status":"changed"}]}""")
        }
        assertTrue(api.favoriteState(base, validToken, "7").needsChoice)
        assertTrue(!api.favoriteState(base, validToken, "online:demo:2").needsChoice)
        val reply = api.removeFavorite(base, validToken, trackId = 7, targets = listOf("local")).getOrThrow()
        assertTrue(reply.favorite && !reply.results.incomplete)
        assertEquals("local", org.json.JSONObject(sent.get()).getJSONArray("targets").getString(0))
    }

    @Test
    fun retryReplacesOnlyFailedTargetsAndKeepsSkippedVisible() {
        fun parse(json: String) = com.trackferry.nativeapp.network.WriteResults.parse(org.json.JSONObject(json))
        val report = parse("""{"targets":[{"id":"a","status":"changed"},{"id":"b","status":"skipped"},{"id":"c","status":"failed"}]}""")
        assertEquals(listOf("c"), report.failedIds)
        val after = report.withRetry(parse("""{"targets":[{"id":"c","status":"queued"}]}"""))
        assertTrue(after.incomplete && after.failedIds.isEmpty())
        assertEquals(listOf("changed", "skipped", "queued"), after.targets.map { it.status })
        assertTrue(runCatching { report.withRetry(parse("""{"targets":[{"id":"b","status":"changed"}]}""")) }.isFailure)
    }

    @Test
    fun batchWritesPreserveOrderAndReportPartialFailure() = runBlocking {
        val base = "http://127.0.0.1:${server.address.port}"
        val cfg = ServerConfig(lanUrl = base, deviceToken = validToken, serverId = serverId, isSandboxMode = false)
        val api = ClientApiService()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo = NetworkRepository(filesDir = filesDir, apiService = api, routeSelector = RouteSelector(api),
            serverConfigProvider = { cfg }, routeStatusProvider = { RouteStatus(kind = RouteKind.Lan, activeUrl = base, serverId = serverId) }, scope = scope)
        val sent = AtomicReference("")
        server.createContext("/api/lists/playlist-writes/batch") { ex ->
            sent.set(ex.requestBody.bufferedReader().readText())
            respond(ex, 200, """{"targets":[{"id":"local:1","name":"测试歌单","status":"failed","message":"新增 1 首，1 首未加入"}]}""")
        }
        val requested = java.util.concurrent.CopyOnWriteArrayList<List<String>>()
        server.createContext("/api/lists/playlist-writes") { ex ->
            val ids = org.json.JSONObject(ex.requestBody.bufferedReader().readText()).getJSONArray("ids")
            requested.add(List(ids.length()) { ids.getString(it) })
            respond(ex, 200, if (requested.size == 1)
                """{"targets":[{"id":"a","status":"changed"},{"id":"b","status":"failed"}]}"""
            else """{"targets":[{"id":"b","status":"changed"}]}""")
        }
        val lengths = java.util.concurrent.CopyOnWriteArrayList<Int>()
        server.createContext("/api/acquire/tasks") { ex ->
            val songs = org.json.JSONObject(ex.requestBody.bufferedReader().readText()).getJSONArray("songs")
            lengths.add(songs.length())
            if (lengths.size > 1) respond(ex, 409, """{"message":"本地模拟中断"}""")
            else respond(ex, 202, """{"tasks":[${List(songs.length()) { """{"status":"queued"}""" }.joinToString(",")}]}""")
        }
        try {
            repo.awaitMirror()
            val sample = SandboxRepository().library.value.tracks.first()
            val added = repo.addTracksToPlaylists(listOf("local:1"), listOf("3", "2", "3").map { sample.copy(id = it) })
            val songs = org.json.JSONObject(sent.get()).getJSONArray("songs")
            assertEquals(listOf(3L, 2L), List(songs.length()) { songs.getJSONObject(it).getLong("track_id") })
            assertTrue(added.incomplete)
            assertEquals(listOf("local:1"), added.failedIds)
            assertEquals("新增 1 首，1 首未加入", added.targets.single().detail)
            val single = listOf(sample.copy(id = "3"))
            val report = repo.addTracksToPlaylists(listOf("a", "b"), single, single = true)
            val retried = report.withRetry(repo.addTracksToPlaylists(report.failedIds, single, single = true))
            assertEquals(listOf(listOf("a", "b"), listOf("b")), requested.toList())
            assertTrue(!retried.incomplete && retried.targets.size == 2)
            val result = repo.acquireTracks(List(51) { sample.copy(id = "demo:$it", sourceKey = "demo") })
            assertEquals(listOf(50, 1), lengths.toList())
            assertTrue(result.exceptionOrNull()?.message?.contains("已确认 50 首") == true)
        } finally { scope.cancel() }
    }

    @Test
    fun syncsWritesAndReloads35000TracksWithinBudget() = runBlocking {
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        val cfg = ServerConfig(
            lanUrl = baseUrl,
            deviceToken = validToken,
            serverId = serverId,
            isSandboxMode = false,
            lanQuality = QualityTier.Original,
        )
        val route = RouteStatus(kind = RouteKind.Lan, activeUrl = baseUrl, serverId = serverId)
        val api = ClientApiService()
        val selector = RouteSelector(api)
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        try {
            // 1. 全量同步 35,000 首并落盘镜像
            val repo1 = NetworkRepository(
                filesDir = filesDir,
                apiService = api,
                routeSelector = selector,
                serverConfigProvider = { cfg },
                routeStatusProvider = { route },
                scope = scope1,
            )
            val syncStartNs = System.nanoTime()
            val syncRes = repo1.syncLibrary()
            val syncElapsedMs = (System.nanoTime() - syncStartNs) / 1_000_000L

            assertTrue("同步应成功，实际失败：${syncRes.exceptionOrNull()}", syncRes.isSuccess)
            assertEquals(totalTracks, syncRes.getOrThrow())
            // JNI 镜像只向首页发布预览，完整曲库通过游标分页。逐页验证全部编号、目录和冷启动。
            val sqlite = com.trackferry.nativeapp.core.TfCoreBridge.isNativeAvailable
            fun verifyMirror(repo: NetworkRepository) {
                val snapshot = repo.library.value
                assertEquals(totalTracks, snapshot.trackCount)
                assertEquals(totalAlbums, snapshot.albumCount)
                assertEquals(totalArtists, snapshot.artistCount)
                val seen = mutableSetOf<String>()
                var after: org.json.JSONObject? = null
                do {
                    val page = requireNotNull(repo.trackPage(after, 500))
                    assertTrue(!page.reset && page.rows.isNotEmpty())
                    page.rows.forEach { track ->
                        assertTrue(seen.add(track.id))
                        assertEquals("虚构曲目${track.id}", track.title)
                    }
                    after = page.next
                } while (after != null)
                assertEquals((1..totalTracks).map { it.toString() }.toSet(), seen)
                val album = snapshot.albums.first()
                assertEquals(totalTracks / totalAlbums, repo.tracksForAlbum(album.id)?.size)
            }
            if (sqlite) {
                verifyMirror(repo1)
                assertTrue(File(filesDir, "tf_library.sqlite3").length() > 0)
                assertTrue(File(filesDir, "library_state.json").length() > 0)
            } else {
                val snap1 = repo1.library.value
                assertEquals(totalTracks, snap1.tracks.size)
                assertEquals(totalAlbums, snap1.albums.size)
                assertEquals(totalArtists, snap1.artists.size)
                assertEquals(totalTracks / totalAlbums, snap1.albums.first().trackIds.size)

                val mirrorFile = File(filesDir, "library_mirror.json")
                assertTrue("镜像文件必须已落盘", mirrorFile.isFile && mirrorFile.length() > 0L)
                val lineCount = mirrorFile.bufferedReader().use { reader ->
                    var n = 0
                    while (reader.readLine() != null) n++
                    n
            }
            assertEquals("第一行元信息 + 35,000 行曲目", totalTracks + 1, lineCount)

            }
            assertTrue("35,000 首全量同步+写镜像耗时 ${syncElapsedMs}ms 超过 20,000ms 上限", syncElapsedMs < 20_000L)

            // 2. 模拟冷启动：新建仓库从磁盘镜像重新读出全部 35,000 首
            val reloadStartNs = System.nanoTime()
            val repo2 = NetworkRepository(
                filesDir = filesDir,
                apiService = api,
                routeSelector = selector,
                serverConfigProvider = { cfg },
                routeStatusProvider = { route },
                scope = scope2,
            )
            repo2.awaitMirror()
            val reloadElapsedMs = (System.nanoTime() - reloadStartNs) / 1_000_000L

            if (sqlite) verifyMirror(repo2) else {
                val snap2 = repo2.library.value
                assertEquals(totalTracks, snap2.tracks.size)
                assertEquals(totalAlbums, snap2.albums.size)
                assertEquals(totalArtists, snap2.artists.size)
                assertEquals(totalTracks / totalAlbums, snap2.albums.first().trackIds.size)
                assertEquals("虚构曲目1", snap2.tracks.first().title)
                assertEquals("虚构曲目$totalTracks", snap2.tracks.last().title)
            }
            assertTrue("35,000 首镜像重读耗时 ${reloadElapsedMs}ms 超过 10,000ms 上限", reloadElapsedMs < 10_000L)

            // 3. 重启后增量同步：应携带 catalog_tag，服务端不重发 albums/artists 时本地保持完整
            val incRes = repo2.syncLibrary()
            assertTrue(incRes.isSuccess)
            assertEquals(catalogTagValue, lastIncrementalCatalogParam.get())
            if (sqlite) verifyMirror(repo2) else {
                assertEquals(totalTracks, repo2.library.value.tracks.size)
                assertEquals(totalAlbums, repo2.library.value.albums.size)
                assertEquals(totalArtists, repo2.library.value.artists.size)
            }
        } finally {
            scope1.cancel()
            scope2.cancel()
        }
    }

    @Test
    fun memberCannotFollowOrSyncNeteasePlaylist() = runBlocking {
        val hits = java.util.concurrent.atomic.AtomicInteger(0)
        server.createContext("/api/lists") { ex ->
            hits.incrementAndGet()
            respond(ex, 403, """{"error":"forbidden"}""")
        }
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        val cfg = ServerConfig(
            serverId = "member-perm",
            lanUrl = baseUrl,
            deviceToken = "tok-member",
            isSandboxMode = false,
        )
        val route = RouteStatus(kind = RouteKind.Lan, activeUrl = baseUrl, serverId = cfg.serverId)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val api = ClientApiService()
        val repo = NetworkRepository(
            filesDir = Files.createTempDirectory("tf-member-perm").toFile(),
            apiService = api,
            routeSelector = RouteSelector(api),
            serverConfigProvider = { cfg },
            routeStatusProvider = { route },
            scope = scope,
            canSettingsProvider = { false },
        )
        try {
            val follow = repo.followNeteasePlaylist("123456", liked = false)
            assertTrue("普通成员添加网易云歌单应直接失败", follow.isFailure)
            val sync = repo.syncNeteasePlaylist("netease:123456")
            assertTrue("普通成员刷新网易云歌单应直接失败", sync.isFailure)
            assertEquals("普通成员被前端拦截，不应向服务端发出管理请求", 0, hits.get())
        } finally {
            scope.cancel()
        }
    }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return raw.split('&').mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null else pair.substring(0, idx) to pair.substring(idx + 1)
        }.toMap()
    }

    private fun respond(ex: com.sun.net.httpserver.HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }
}
