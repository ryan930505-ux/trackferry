package com.trackferry.nativeapp.ui

import androidx.compose.ui.graphics.Color
import com.trackferry.nativeapp.core.ListRules
import com.trackferry.nativeapp.data.NetworkRepository
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.model.LibrarySnapshot
import com.trackferry.nativeapp.network.ClientApiService
import com.trackferry.nativeapp.model.Track
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QueueAndAllSongsTest {
    @Test fun folderRowsKeepTheOriginalIndexAcrossReloadAndFiltering() {
        val song = tracks(1).single().copy(title = "甲")
        val source = listOf(song, song.copy(id = "other", title = "乙"), song)
        val refreshed = source.map { it.copy() }
        val rows = FolderRows(source, "甲")
        assertEquals(listOf(0, 2), rows.shown.indices.map(rows::sourceIndex))
        assertEquals(2, FolderRows(refreshed, "甲").sourceIndex(1))
        assertEquals(2, FolderRows(refreshed).sourceIndex(2))
    }

    @Test fun playlistResumeUsesTheSavedOccurrenceBeforeLookingUpTheSong() {
        val songs = tracks(2)
        val queue = songs + songs.first().copy()
        assertEquals(2, playlistResumeIndex(queue, 2, queue.first().id))
        assertEquals(1, playlistResumeIndex(queue, 2, queue[1].id))
    }

    @Test fun stalePlayablePlaylistRefreshesOnlineAndFallsBackOffline() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("tf_stale_pl").toFile()
        val api = ClientApiService()
        val repo = NetworkRepository(
            filesDir = dir,
            apiService = api,
            routeSelector = com.trackferry.nativeapp.network.RouteSelector(api),
            serverConfigProvider = { com.trackferry.nativeapp.model.ServerConfig() },
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Job().apply { cancel() }),
        )
        try {
            val songs = tracks(2).mapIndexed { idx, t -> t.copy(id = (idx + 1).toString()) }
            val byId = songs.associateBy { it.id }
            val playlist = com.trackferry.nativeapp.model.Playlist(
                id = "pl-1",
                guid = "local:1",
                name = "歌单",
                description = "",
                trackIds = listOf("1"),
                artwork = ArtworkPalette(Color.Red, Color.Blue, Color.Gray),
                trackCount = 1,
            )
            repo.invalidatePlaylistTracks(setOf("local:1"))
            assertTrue(repo.isPlaylistTracksStale("local:1"))

            // 断网或读服务端失败时，退回现有 trackIds 照常能放，且保留待重读标记
            var remoteCalls = 0
            val offline = loadPlayablePlaylist(
                app = null,
                mirrorRepository = null,
                tracksById = byId,
                playlist = playlist,
                networkRepository = repo,
                online = false,
                fetchRemote = { remoteCalls++; null },
            )
            assertEquals(listOf("1"), offline.map { it.id })
            assertEquals(0, remoteCalls)
            assertTrue(repo.isPlaylistTracksStale("local:1"))

            val failed = loadPlayablePlaylist(
                app = null,
                mirrorRepository = null,
                tracksById = byId,
                playlist = playlist,
                networkRepository = repo,
                online = true,
                fetchRemote = { remoteCalls++; null },
            )
            assertEquals(listOf("1"), failed.map { it.id })
            assertEquals(1, remoteCalls)
            assertTrue(repo.isPlaylistTracksStale("local:1"))

            // 在线读取成功后更新缓存并清标记，下次不再重复请求服务端
            val caller = Thread.currentThread()
            val refreshed = loadPlayablePlaylist(
                app = null,
                mirrorRepository = null,
                tracksById = byId,
                playlist = playlist,
                networkRepository = repo,
                online = true,
                fetchRemote = {
                    remoteCalls++
                    // 歌单已解析，不能在请求方（页面线程）重新展开整张清单。
                    object : JSONObject("""{"total":2,"entries":[{"id":1,"title":"甲"},{"id":2,"title":"乙"}]}""") {
                        override fun optJSONArray(name: String?): org.json.JSONArray? {
                            if (name == "entries") assertFalse(Thread.currentThread() === caller)
                            return super.optJSONArray(name)
                        }

                        override fun toString(): String {
                            assertFalse(Thread.currentThread() === caller)
                            return super.toString()
                        }
                    }
                },
            )
            assertEquals(listOf("1", "2"), refreshed.map { it.id })
            assertEquals(2, remoteCalls)
            assertFalse(repo.isPlaylistTracksStale("local:1"))

            val cached = loadPlayablePlaylist(
                app = null,
                mirrorRepository = null,
                tracksById = byId,
                playlist = playlist,
                networkRepository = repo,
                online = true,
                fetchRemote = { remoteCalls++; error("清理标记后应直接命中缓存") },
            )
            assertEquals(listOf("1", "2"), cached.map { it.id })
            assertEquals(2, remoteCalls)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun playbackFailureMarksOnlyThePressedRowAndRetryClearsIt() = runBlocking {
        val track = tracks(1).single()
        val loading = com.trackferry.nativeapp.model.PlaybackSnapshot(listOf(track), isBuffering = true)
        val flow = kotlinx.coroutines.flow.MutableStateFlow(loading)
        val feedback = EntryPlayback(this, flow)
        feedback.play("a", track.id) {}
        kotlinx.coroutines.yield()
        assertEquals("a", feedback.waiting)
        flow.value = loading.copy(isBuffering = false, notice = com.trackferry.nativeapp.model.PlaybackNotice("失败", true))
        kotlinx.coroutines.yield()
        assertTrue(feedback.failed("a"))
        assertFalse(feedback.failed("b"))
        feedback.play("a", track.id) { flow.value = loading.copy(isBuffering = false, isPlaying = true) }
        kotlinx.coroutines.yield()
        assertFalse(feedback.failed("a"))
        assertEquals(null, feedback.waiting)
    }

    @Test fun failedRulesKeepConfirmedValuesAndRejectOverlapAndLateReads() = runBlocking {
        val rules = LibraryRules()
        rules.read(JSONObject("""{"listening":{"remember":true}}"""), rules.revision)
        val previous = rules.value
        val old = rules.revision
        assertFalse(rules.save(previous.copy(excluded = true)) { _, _ ->
            assertTrue(rules.busy)
            assertFalse(rules.save(previous.copy(ordered = true)) { _, _ -> error("重复写入") })
            error("服务拒绝")
        })
        assertEquals(previous, rules.value)
        assertFalse(rules.busy)
        assertEquals("服务拒绝", rules.error)
        assertTrue(rules.save(previous.copy(byTitle = true)) { _, body -> body })
        rules.read(JSONObject(), old)
        assertEquals(previous.copy(byTitle = true), rules.value)
        assertEquals(null, rules.error)
    }

    @Test fun duetHidesOnlyTheCurrentArtistAndKeepsEachGuestOnce() {
        assertEquals(true to listOf("乙", "Guest"), artistCredits("甲 / 乙 feat. Guest & guest", "甲"))
        assertEquals(true to emptyList<String>(), artistCredits("甲", "甲 & 乙"))
        assertEquals(false to listOf("乙"), artistCredits("Unknown Artist / 乙", "甲"))
    }

    @Test fun nestedDetailRestoresEachVisitAndExternalOrigin() {
        val history = LibraryHistory()
        history.open(LibraryRoute.ArtistsCatalog, from = RootTab.Search)
        val catalog = history.current
        history.open(LibraryRoute.ArtistDetail("a", name = "甲"))
        val artist = history.current
        history.open(LibraryRoute.AlbumDetail("b"))
        val restored = LibraryHistory.restore(history.save())
        assertEquals(history.current, restored.current)
        restored.back()
        assertEquals(artist, restored.current)
        restored.back()
        assertEquals(catalog, restored.current)
        assertEquals(RootTab.Search, restored.back())
        assertEquals(LibraryRoute.Root, restored.current.route)
    }

    @Test fun favoritesAppendKeepsOffsetAndPlaybackUsesWholeSelection() = runBlocking {
        val first = ClientApiService.parseFavoritePage("""{"tracks":[{"id":"1","title":"甲"}],"total":3}""")
        val more = ClientApiService.parseFavoritePage("""{"tracks":[{"id":"1","title":"甲"},{"id":"2","title":"乙"}],"total":3}""", from = 1)
        val loaded = first.append(more)
        assertEquals(3, loaded.next)
        assertEquals(2, loaded.tracks.size)
        val (queue, index) = favoriteQueue(first, first.tracks.single()) { loaded.tracks.reversed() }
        assertEquals(2, queue.size)
        assertEquals(1, index)
        assertEquals(0, favoriteQueue(loaded, null) { error("不应再次读取") }.second)
    }

    @Test fun gridJumpUsesServerPageAndMirrorDiscardsStaleCursor() = runBlocking {
        val grid = catalogGrid(JSONObject("""{"page":3,"pages":3,"total":49,"items":[{"name":"Singer","tracks":42}]}"""), true, "")
        assertEquals(3, grid.page)
        assertEquals(42, grid.artists.single().trackCount)
        val cursors = hashMapOf(2 to JSONObject().put("offset", -1))
        val last = walkMirror(24, { cursor, limit ->
            val start = cursor?.getInt("offset") ?: 0
            NetworkRepository.CatalogPage((start until minOf(49, start + limit)).toList(),
                JSONObject().put("offset", start + limit), start < 0)
        }, cursors, 3, 49)
        assertEquals(listOf(48), last)
        assertEquals(24, cursors.getValue(2).getInt("offset"))
    }


    @Test
    fun loopAtLastOrSecondLastHidesReorderEntry() {
        // 5 首歌顺序循环：ListRules.upcoming 在最后一首和倒数第二首都返回 4 首，但实际在当前之后可排序的不足 2 首
        assertEquals(4, ListRules.upcoming(5, 4, "loop").size)
        assertEquals(emptyList<Int>(), reorderableQueueIndices(5, 4))
        assertFalse(showQueueReorderButton(queueSize = 5, currentIndex = 4, editingOrder = false))

        assertEquals(4, ListRules.upcoming(5, 3, "loop").size)
        assertEquals(listOf(4), reorderableQueueIndices(5, 3))
        assertFalse(showQueueReorderButton(queueSize = 5, currentIndex = 3, editingOrder = false))

        // 当前之后至少有 2 首歌时，显示「调整顺序」
        assertEquals(listOf(3, 4), reorderableQueueIndices(5, 2))
        assertTrue(showQueueReorderButton(queueSize = 5, currentIndex = 2, editingOrder = false))
    }

    @Test
    fun editingModeAlwaysKeepsFinishButtonEvenWhenTailShrinks() {
        assertTrue(showQueueReorderButton(queueSize = 5, currentIndex = 4, editingOrder = true))
        assertTrue(showQueueReorderButton(queueSize = 5, currentIndex = 3, editingOrder = true))
        assertTrue(showQueueReorderButton(queueSize = 1, currentIndex = 0, editingOrder = true))
    }

    @Test
    fun offlineMirrorAllSongsPagesFullLibraryAndDisablesNameSort() = runBlocking {
        val totalTracks = 5030
        val allTracks = tracks(totalTracks)
        // 模拟 publishMirror 只放前 60 首到内存快照，trackCount 为完整总数
        val snapshot = LibrarySnapshot(
            tracks = allTracks.take(60),
            trackCount = totalTracks,
            catalogRevision = 1,
        )
        var fetchCalls = 0
        val fetcher: (JSONObject?, Int) -> NetworkRepository.CatalogPage<Track> = { after, size ->
            fetchCalls += 1
            val offset = after?.optInt("offset", 0) ?: 0
            val slice = allTracks.subList(offset, (offset + size).coerceAtMost(totalTracks))
            val nextOffset = offset + slice.size
            val next = if (nextOffset < totalTracks) JSONObject().put("offset", nextOffset) else null
            NetworkRepository.CatalogPage(rows = slice, next = next, reset = false)
        }

        val state = AllSongsState(pageSize = 50)
        // 假设之前在线选了按名称排序，断网后加载应回退到最近收录，标记名称排序不可用，且能完整翻到第 101 页
        state.sortBy("name")
        val small = LibrarySnapshot(tracks = allTracks.take(150))
        state.load(null, null, small, true)
        state.go(3)
        state.load(null, null, small, true)
        assertEquals(3, state.page)
        state.load(app = null, mirror = null, library = snapshot, live = false, fetchMirrorPage = fetcher)

        assertEquals(1, state.page)
        assertFalse(state.nameSortAvailable)
        assertEquals("added", state.sort)
        assertEquals(totalTracks, state.total)
        assertEquals(101, state.pages)
        assertEquals(50, state.items.size)
        assertEquals("t-1", state.items.first().id)

        // 断网下再次点击按名称排序应被忽略
        val reqBefore = state.request
        state.sortBy("name")
        assertEquals("added", state.sort)
        assertEquals(reqBefore, state.request)

        // 翻到最后一页（超过 60 首预览，验证不截断、逐页游标直达）
        state.go(101)
        state.load(app = null, mirror = null, library = snapshot, live = false, fetchMirrorPage = fetcher)
        assertEquals(101, state.page)
        assertEquals(30, state.items.size)
        assertEquals("t-5001", state.items.first().id)
        assertEquals("t-5030", state.items.last().id)
        assertTrue(fetchCalls > 1)
    }

    @Test
    fun offlineMirrorWalkRecoversAfterCursorReset() = runBlocking {
        val allTracks = (1..120).map { idx ->
            Track(
                id = "r-$idx",
                title = "曲目 $idx",
                artist = "歌手",
                artistId = "a",
                album = "专辑",
                albumId = "b",
                durationMs = 120_000L,
                qualityLabel = "MP3",
                artwork = ArtworkPalette(Color(0xFF111111), Color(0xFF222222), Color(0xFF333333)),
            )
        }
        val snapshot = LibrarySnapshot(tracks = allTracks.take(60), trackCount = 120, catalogRevision = 2)
        var injectedReset = false
        val fetcher: (JSONObject?, Int) -> NetworkRepository.CatalogPage<Track> = { after, size ->
            if (!injectedReset && after != null) {
                injectedReset = true
                NetworkRepository.CatalogPage(rows = emptyList(), next = null, reset = true)
            } else {
                val offset = after?.optInt("offset", 0) ?: 0
                val slice = allTracks.subList(offset, (offset + size).coerceAtMost(allTracks.size))
                val nextOffset = offset + slice.size
                val next = if (nextOffset < allTracks.size) JSONObject().put("offset", nextOffset) else null
                NetworkRepository.CatalogPage(rows = slice, next = next, reset = false)
            }
        }

        val state = AllSongsState(pageSize = 50)
        state.load(app = null, mirror = null, library = snapshot, live = false, fetchMirrorPage = fetcher)
        state.go(3)
        state.load(app = null, mirror = null, library = snapshot, live = false, fetchMirrorPage = fetcher)
        assertTrue(injectedReset)
        assertEquals(3, state.page)
        assertEquals(20, state.items.size)
        assertEquals("r-101", state.items.first().id)
    }

    private fun tracks(n: Int) = (1..n).map { i ->
        Track("t-$i", if (i == n) "阿" else "张$i", "歌手", "art", "专辑", "alb", 180000L, "FLAC",
            artwork = ArtworkPalette(Color.Red, Color.Blue, Color.Gray))
    }

    @Test fun nameSortAtLimitReadsOnlyOnIoAndReturnsOnePage() = runBlocking {
        val source = tracks(5000)
        val snapshot = LibrarySnapshot(tracks = source.take(60), trackCount = source.size)
        val main = Thread.currentThread()
        val state = AllSongsState(50)
        state.sortBy("name")
        var read = 0
        state.load(null, null, snapshot, false) { _, size ->
            assertTrue(Thread.currentThread() !== main)
            val rows = source.subList(read, read + size)
            read += size
            NetworkRepository.CatalogPage(rows, if (read == source.size) null else JSONObject().put("n", read), false)
        }
        assertEquals(5000, read)
        assertTrue(state.nameSortAvailable)
        assertEquals(50, state.items.size)
        assertEquals("阿", state.items.first().title)
        val before = state.items
        read = 0
        state.load(null, null, snapshot, false) { _, size ->
            read += size
            NetworkRepository.CatalogPage(source.take(size), JSONObject().put("n", read), false)
        }
        assertEquals(5000, read)
        assertTrue(state.error != null)
        assertEquals(before, state.items)
    }

    @Test fun failedOnlineNameRequestKeepsOrderAndAllowsRetry() = runBlocking {
        val state = AllSongsState()
        val snapshot = LibrarySnapshot(tracks = tracks(60), trackCount = 5001)
        state.sortBy("name")
        state.load(null, null, snapshot, true) { _, _ -> error("不能用收录时间冒充歌名顺序") }
        assertTrue(state.nameSortAvailable)
        assertEquals("name", state.sort)
        assertTrue(state.items.isEmpty())
        assertEquals(5001, state.total)
        val prev = state.request
        state.sortBy("name")
        assertTrue(state.request > prev)
        state.load(null, null, snapshot, false) { _, size -> NetworkRepository.CatalogPage(snapshot.tracks.take(size), JSONObject(), false) }
        assertEquals("added", state.sort)
        state.load(null, null, snapshot, true)
        assertEquals("name", state.sort)
    }

    @Test fun emptyAndRepeatedResetsKeepPreviousPageAndRetryTarget() = runBlocking {
        val source = tracks(120)
        val snapshot = LibrarySnapshot(tracks = source.take(60), trackCount = source.size)
        val state = AllSongsState(50)
        val read = { after: JSONObject?, size: Int ->
            val pos = after?.getInt("n") ?: 0
            NetworkRepository.CatalogPage(source.drop(pos).take(size), JSONObject().put("n", pos + size), false)
        }
        state.load(null, null, snapshot, false, read)
        state.go(3)
        for (mode in 0..2) {
            state.load(null, null, snapshot, false) { after, size -> when {
                mode == 0 -> null
                after == null -> read(null, size)
                else -> NetworkRepository.CatalogPage(emptyList(), null, mode == 2)
            } }
            assertTrue(state.error != null)
            assertEquals(120, state.total)
            assertEquals(source.take(50), state.items)
            assertEquals(1, state.page)
            state.retry()
        }
        state.load(null, null, snapshot, false, read)
        assertEquals(source.takeLast(20), state.items)
        assertEquals(3, state.page)
    }

    @Test fun cancelledWalkDoesNotPublishIntermediateCursors() = runBlocking {
        val source = tracks(120)
        val snapshot = LibrarySnapshot(tracks = source.take(60), trackCount = 120)
        val state = AllSongsState(50)
        val read = { after: JSONObject?, size: Int ->
            val pos = after?.getInt("n") ?: 0
            NetworkRepository.CatalogPage(source.drop(pos).take(size), JSONObject().put("n", pos + size), false)
        }
        state.load(null, null, snapshot, false, read)
        state.go(3)
        launch {
            val job = coroutineContext[kotlinx.coroutines.Job]!!
            state.load(null, null, snapshot, false) { after, size ->
                if (after != null) job.cancel()
                read(after, size)
            }
        }.join()
        assertEquals(1, state.page)
        var first = true
        state.load(null, null, snapshot, false) { after, size ->
            if (first) assertEquals(null, after)
            first = false
            read(after, size)
        }
        assertEquals(3, state.page)
    }
}
