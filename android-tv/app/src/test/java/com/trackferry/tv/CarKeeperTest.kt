package com.trackferry.tv

import android.net.ConnectivityManager
import android.os.Looper
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], manifest = Config.NONE)
class CarKeeperTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val pool = Executors.newFixedThreadPool(6)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val fragmentWritten = java.util.concurrent.CountDownLatch(1)
    private val continueFile = java.util.concurrent.CountDownLatch(1)
    @Volatile private var large = false
    private val counts = ConcurrentHashMap<Long, Int>()
    private val order = java.util.concurrent.ConcurrentLinkedQueue<Long>()
    private val queries = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private val continueList = java.util.concurrent.CountDownLatch(1)
    @Volatile private var heldList = ""
    @Volatile private var queues = emptyMap<String, List<Long>>()
    @Volatile private var playlistError = 0
    private var oversized = emptySet<Long>()
    private val together = java.util.concurrent.CountDownLatch(3)
    private val waiting = AtomicInteger()
    private val waitingPeak = AtomicInteger()
    private var rejectResume = false
    private var truncateOnce = false
    @Volatile private var truncateAlways = false
    private var delaySecond = false
    private val reports = AtomicInteger()
    private val playing = AtomicInteger()
    private val peak = AtomicInteger()
    private val list = Collection("路上", "playlist", "p")
    @Volatile private var stopAfter = 60
    @Volatile private var status = 200
    @Volatile private var count = 300
    private lateinit var nas: NasConnection

    @Before fun start() {
        server.executor = pool
        server.createContext("/") { exchange ->
            exchange.use {
                val uri = it.requestURI
                if (uri.path.endsWith("/sync")) reports.incrementAndGet()
                val audio = uri.path.endsWith("/audio")
                val id = if (audio) uri.query.substringAfter("track=").substringBefore('&').toLong() else 0L
                if (audio) {
                    waitingPeak.accumulateAndGet(waiting.incrementAndGet(), ::maxOf)
                    order.add(id)
                    counts.merge(id, 1, Int::plus)
                    Thread.sleep(5)
                    waiting.decrementAndGet()
                    if (delaySecond) {
                        if (id == 1L && counts[id] == 1) { it.sendResponseHeaders(503, -1); return@use }
                        if (id == 2L) continueFile.await(10, java.util.concurrent.TimeUnit.SECONDS)
                    }
                    if (rejectResume && it.requestHeaders.getFirst("Range")?.startsWith("bytes=100-") == true) {
                        it.responseHeaders.add("Content-Range", "bytes */80")
                        it.sendResponseHeaders(416, -1)
                        return@use
                    }
                    if (counts.size >= stopAfter) { CarNet.lost(); return@use }
                }
                val bytes = when {
                    uri.path.endsWith("/queue") -> {
                        val source = uri.query.substringAfter("source=").substringBefore('&')
                        val key = uri.query.substringAfter("id=").substringBefore('&')
                        queries.add(source)
                        if (heldList.isNotEmpty() && key == heldList) continueList.await(10, java.util.concurrent.TimeUnit.SECONDS)
                        if (source == "playlist" && playlistError != 0) { it.sendResponseHeaders(playlistError, -1); return@use }
                        val ids = queues[key] ?: queues[source] ?: (1L..count.toLong()).toList()
                        val songs = ids.joinToString(",") { n -> """{"id":$n,"title":"歌$n","duration_ms":180000}""" }
                        """{"tracks":[$songs,{"id":0,"title":"在线","online":"x"}]}""".toByteArray()
                    }
                    audio -> ByteArray(if (large) 4 shl 20 else if (id in oversized) 4096 else 512) { id.toByte() }
                    else -> "{}".toByteArray()
                }
                it.responseHeaders.add("Content-Type", if (audio) "audio/mpeg" else "application/json")
                if (audio && (truncateOnce || truncateAlways)) {
                    truncateOnce = false
                    it.responseHeaders.add("Connection", "close")
                    it.sendResponseHeaders(200, bytes.size.toLong())
                    it.responseBody.write(bytes, 0, 100)
                    it.responseBody.flush()
                    return@use
                }
                it.sendResponseHeaders(if (audio) status else 200, bytes.size.toLong())
                if (audio && large) {
                    it.responseBody.write(bytes, 0, 3 shl 20)
                    it.responseBody.flush()
                    fragmentWritten.countDown()
                    continueFile.await(10, java.util.concurrent.TimeUnit.SECONDS)
                    it.responseBody.write(bytes, 3 shl 20, 1 shl 20)
                } else if (audio && count == 300 && id <= 3) {
                    // 三首同时传输，但在响应头之前最多只等一首转码。
                    peak.accumulateAndGet(playing.incrementAndGet(), ::maxOf)
                    it.responseBody.write(bytes, 0, 1)
                    it.responseBody.flush()
                    together.countDown()
                    together.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    it.responseBody.write(bytes, 1, bytes.size - 1)
                    playing.decrementAndGet()
                } else it.responseBody.write(bytes)
            }
        }
        server.start()
        nas = NasConnection(TvLink(Server("http://127.0.0.1:${server.address.port}/".toHttpUrl(), "家", "a", true), "test"))
        NasPlayback.connection = nas
        CarMode.choose(app, CarKeep.Off)
        CarMode.choose(app, true)
    }

    @After fun stop() {
        CarKeeper.grant(false)
        CarStore.release()
        CarMode.choose(app, false)
        NasPlayback.connection = null
        CarNet.reset()
        server.stop(0)
        pool.shutdownNow()
    }

    private suspend fun await(ready: (KeepProgress) -> Boolean) = withTimeout(30000) {
        while (!ready(CarKeeper.state.value)) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(200))
            CarKeeper.wake()
            delay(25)
        }
        CarKeeper.state.value
    }

    @Test fun localServerResumesThreeHundredAfterLossAndReopenWithoutRestartingFinishedSongs() = runBlocking {
        CarKeeper.allowMetered(app, true)
        assertEquals(1, CarKeeper.select(app, list))
        fun begin() = launch(Dispatchers.IO) {
            CarKeeper.grant(true)
            CarKeeper.monitor(app) { _, _ -> }
        }
        val first = begin()
        try { await { it.status == KeepStatus.Offline } } finally { first.cancelAndJoin() }
        val done = CarStore.tracks()
        assertTrue(done.size in 1..60)
        assertEquals(3, peak.get())
        assertEquals(1, waitingPeak.get())
        CarStore.release()
        stopAfter = Int.MAX_VALUE
        CarNet.back()
        val second = begin()
        try {
            val result = await { it.status == KeepStatus.Complete }
            assertEquals(300, result.stored)
            assertEquals(512L * 300, result.bytes)
            assertEquals(result.bytes, result.estimatedBytes)
            assertEquals(300, result.queue(KeepKey.of(list))!!.tracks.size)
            assertTrue(done.all { counts[it] == 1 })
        } finally { second.cancelAndJoin() }
    }

    @Test fun waitsForHotspotConsentThenReportsMissingAndRetries() = runBlocking {
        assertTrue(app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered)
        count = 1
        status = 404
        CarKeeper.select(app, list)
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            await { it.status == KeepStatus.Metered }
            assertTrue(counts.isEmpty())
            CarKeeper.confirmHotspot(app)
            val bad = await { it.status == KeepStatus.Failed }
            assertEquals(KeepPhase.Missing, bad.songs.getValue(1).phase)
            status = 200
            CarKeeper.retry()
            await { it.status == KeepStatus.Metered }
            assertEquals(1, counts[1])
            CarKeeper.allowMetered(app, true)
            assertEquals(1, await { it.status == KeepStatus.Complete }.stored)
            assertEquals(2, counts[1])
        } finally { monitor.cancelAndJoin() }
    }

    @Test fun firstFragmentIsCommittedWhileServerIsStillSending() = runBlocking {
        count = 1
        large = true
        CarKeeper.allowMetered(app, true)
        CarKeeper.select(app, list)
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            assertTrue(fragmentWritten.await(10, java.util.concurrent.TimeUnit.SECONDS))
            await { it.bytes >= 3L shl 20 }
            val files = java.io.File(app.noBackupFilesDir, "car_songs").walkTopDown().filter { it.extension == "exo" }.toList()
            assertTrue(files.any { it.length() == 2L shl 20 })
            assertTrue(files.size >= 2)
            assertTrue(CarStore.stored(1).isEmpty())
            continueFile.countDown()
            assertEquals(4L shl 20, await { it.status == KeepStatus.Complete }.bytes)
        } finally { continueFile.countDown(); monitor.cancelAndJoin() }
    }

    @Test fun freeSpaceBeforeFirstSelectionUsesTheExistingParentDirectory() = runBlocking {
        assertFalse(java.io.File(app.noBackupFilesDir, "car_songs").exists())
        val free = CarStore.freeSpace
        try {
            CarStore.freeSpace = { if (it.exists()) spareSpace(it.totalSpace) + 1234 else 0 }
            assertEquals(1234L, CarKeeper.available(app))
            assertFalse(java.io.File(app.noBackupFilesDir, "car_songs").exists())
        } finally { CarStore.freeSpace = free }
    }

    @Test fun checkingFreeSpaceDoesNotInitializeAutomaticStorage() = runBlocking {
        CarMode.choose(app, CarKeep.Half)
        val folder = java.io.File(app.noBackupFilesDir, "car_songs")
        assertFalse(folder.exists())
        val free = CarStore.freeSpace
        try {
            CarStore.freeSpace = { spareSpace(it.totalSpace) + 64 }
            assertEquals(64L, CarKeeper.available(app))
            assertFalse(folder.exists())
        } finally { CarStore.freeSpace = free }
    }

    @Test fun shortageStopsNewRequestsAndReportsBytesUntilRetry() = runBlocking {
        count = 1
        CarKeeper.allowMetered(app, true)
        CarKeeper.select(app, list)
        CarKeeper.grant(true)
        val free = CarStore.freeSpace
        CarStore.freeSpace = { spareSpace(it.totalSpace) + 100 }
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            val result = await { it.status == KeepStatus.NoSpace }
            assertEquals(1, result.shortSongs)
            assertEquals(412L, result.shortBytes)
            CarStore.freeSpace = free
            CarKeeper.retry()
            assertEquals(1, await { it.status == KeepStatus.Complete }.stored)
        } finally { CarStore.freeSpace = free; monitor.cancelAndJoin() }
    }

    @Test fun rejectedAudioBlocksOtherRequestsUntilTheConnectionIsVerified() = runBlocking {
        count = 20
        status = 401
        CarKeeper.allowMetered(app, true)
        CarKeeper.select(app, list)
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            await { it.status == KeepStatus.Offline }
            assertTrue(nas.link.server.verifyBeforeUse)
            assertSame(nas, CarKeeper.rejected)
            assertTrue(counts.size in 1..3)
            assertSame(nas, NasPlayback.connection)
        } finally { monitor.cancelAndJoin() }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun shorterReplacementAfterResumeRestartsWithoutUserRetry() = runBlocking {
        count = 1
        CarKeeper.allowMetered(app, true)
        CarKeeper.select(app, list)
        val uri = mediaUri("1", "", "")
        val source = CarStore.Source(androidx.media3.datasource.ByteArrayDataSource(byteArrayOf(1)))
        try {
            source.open(androidx.media3.datasource.DataSpec(uri))
            assertEquals(100, source.read(ByteArray(100), 0, 100))
        } finally { source.close(); CarStore.ended(uri) }
        rejectResume = true
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            withTimeout(5000) { await { it.status == KeepStatus.Complete } }
            assertEquals(3, counts[1])
        } finally { monitor.cancelAndJoin() }
    }

    @Suppress("DEPRECATION")
    @Test fun awayOverUnmeteredWifiAlsoWaitsForPermission() = runBlocking {
        val net = app.getSystemService(ConnectivityManager::class.java)
        shadowOf(net).setActiveNetworkInfo(org.robolectric.shadows.ShadowNetworkInfo.newInstance(
            android.net.NetworkInfo.DetailedState.CONNECTED, ConnectivityManager.TYPE_WIFI, 0, true, true))
        assertFalse(net.isActiveNetworkMetered)
        count = 1
        CarKeeper.select(app, list)
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            withTimeout(5000) { await { it.status == KeepStatus.Metered } }
            assertTrue(counts.isEmpty())
            assertFalse(CarKeeper.downloading)
        } finally { monitor.cancelAndJoin() }
    }

    @Suppress("DEPRECATION")
    @Test fun noActiveNetworkWaitsOfflineAndCannotGrantConsentForTheNextNetwork() = runBlocking {
        count = 1
        CarKeeper.select(app, list)
        val net = app.getSystemService(ConnectivityManager::class.java)
        val original = net.activeNetworkInfo
        shadowOf(net).setActiveNetworkInfo(null)
        assertNull(net.activeNetwork)
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            assertEquals(KeepStatus.Offline, await { it.total == 1 }.status)
            CarKeeper.confirmHotspot(app)
            CarKeeper.allowMetered(app, true)
            repeat(4) { ShadowSystemClock.advanceBy(Duration.ofSeconds(2)); CarKeeper.wake(); delay(30) }
            assertTrue(counts.isEmpty())
            CarKeeper.allowMetered(app, false)
            CarKeeper.confirmHotspot(app)
            shadowOf(net).setActiveNetworkInfo(original)
            await { it.status == KeepStatus.Metered }
            assertTrue(counts.isEmpty())
            CarKeeper.confirmHotspot(app)
            await { it.status == KeepStatus.Complete }
            assertEquals(1, counts[1])
        } finally { monitor.cancelAndJoin(); shadowOf(net).setActiveNetworkInfo(original) }
    }

    @Test fun homeNeedsNoConfirmationEvenOnMeteredNetwork() = runBlocking {
        count = 1
        assertTrue(app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered)
        nas = NasConnection(nas.link.copy(server = nas.link.server.copy(web = false)))
        NasPlayback.connection = nas
        CarKeeper.select(app, list)
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try { assertEquals(1, withTimeout(5000) { await { it.status == KeepStatus.Complete } }.stored) }
        finally { monitor.cancelAndJoin() }
    }

    private val library get() = java.io.File(app.noBackupFilesDir, "car_library.db")
    private fun execute(sql: String) = android.database.sqlite.SQLiteDatabase.openDatabase(
        library.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use { it.execSQL(sql) }

    @Test fun brokenMembershipPageIsQuarantinedBeforeReadingTheBatch() = runBlocking {
        count = 1
        CarKeeper.select(app, list)
        CarStore.writer(1, 320)!!.cache()
        CarStore.release()
        val offset = android.database.sqlite.SQLiteDatabase.openDatabase(library.path, null,
            android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT rootpage FROM sqlite_master WHERE name='keep_item'", null).use {
                assertTrue(it.moveToFirst())
                (it.getLong(0) - 1) * db.pageSize
            }
        }
        java.io.RandomAccessFile(library, "rw").use { it.seek(offset); it.write(0) }
        CarStore.open(app)
        assertTrue(app.noBackupFilesDir.list()!!.any { it.startsWith("car_library.db.broken-") })
        assertEquals(KeepKey.song(1), CarLibrary.lists(CarLibrary.owner(nas.link)).single().key)
        CarStore.clear(null)
        assertEquals(setOf(320), CarStore.stored(1))
    }

    @Test fun failedProgressWriteStopsUntilRetryWithoutDownloadingTwice() = runBlocking {
        count = 1
        CarKeeper.allowMetered(app, true)
        CarKeeper.select(app, list)
        execute("CREATE TRIGGER blocked BEFORE UPDATE ON task BEGIN SELECT RAISE(ABORT,'full'); END")
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            await { it.status == KeepStatus.StorageError }
            assertFalse(CarKeeper.downloading)
            execute("DROP TRIGGER blocked")
            repeat(3) { ShadowSystemClock.advanceBy(Duration.ofSeconds(2)); CarKeeper.wake(); delay(30) }
            assertEquals(KeepStatus.StorageError, CarKeeper.state.value.status)
            CarKeeper.retry()
            assertEquals(1, await { it.status == KeepStatus.Complete }.stored)
            assertEquals(1, counts[1])
        } finally { monitor.cancelAndJoin() }
    }

    @Test fun failedOwnerWriteDoesNotLeaveTheLibraryTrusted() {
        CarLibrary.open(app, null)
        execute("CREATE TRIGGER blocked BEFORE INSERT ON owner BEGIN SELECT RAISE(ABORT,'full'); END")
        assertThrows(android.database.sqlite.SQLiteException::class.java) { CarLibrary.open(app, nas.link) }
        assertFalse(CarLibrary.trusted)
        execute("DROP TRIGGER blocked")
        CarLibrary.open(app, nas.link)
        assertTrue(CarLibrary.trusted)
    }

    @Test fun unavailableStorageWaitsForExplicitRetryAndThenReportsEmpty() = runBlocking {
        assertEquals(KeepStatus.Loading, CarKeeper.state.value.status)
        val file = java.io.File(app.noBackupFilesDir, "car_library.db")
        assertTrue(file.mkdir())
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            withTimeout(5000) { await { it.status == KeepStatus.StorageError } }
            assertTrue(file.delete())
            repeat(4) { ShadowSystemClock.advanceBy(Duration.ofSeconds(2)); CarKeeper.wake(); delay(30) }
            assertFalse(file.exists())
            CarKeeper.retry()
            withTimeout(5000) { await { it.status == KeepStatus.Idle } }
            assertTrue(file.isFile)
        } finally { monitor.cancelAndJoin() }
    }

    @Test fun rekeepUsesRequestedQualityWithoutInterruptingTheOldCopy() = runBlocking {
        count = 1
        CarKeeper.allowMetered(app, true)
        CarKeeper.select(app, list)
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            await { it.status == KeepStatus.Complete }
            CarMode.keepQuality(app, 192)
            assertEquals(setOf(320), CarStore.stored(1))
            CarKeeper.pause(app)
            CarKeeper.rekeep(CarLibrary.owner(nas.link), listOf(1), 192)
            val pending = await { it.status == KeepStatus.Paused }
            assertEquals(1L, pending.queue(KeepKey.of(list))!!.tracks.single().id)
            assertEquals(192, CarKeeper.song(1).first()!!.kbps)
            assertEquals(1, CarKeeper.summary.first().total)
            val swapping = CarKeeper.list(KeepKey.of(list)).first()!!
            assertEquals("新的没存好，旧的还能放", 0 to 1, swapping.stored to swapping.playable)
            assertEquals(setOf(320), CarStore.stored(1))
        } finally { monitor.cancelAndJoin() }
        CarStore.release()
        CarKeeper.resume(app)
        val restarted = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            await { it.status == KeepStatus.Complete }
            assertEquals(setOf(320, 192), CarStore.stored(1))
            assertEquals(2, counts[1])
        } finally { restarted.cancelAndJoin() }
    }

    @Test fun cancelledStartStillEntersForegroundBeforeStopping() {
        val service = Robolectric.buildService(CarKeepService::class.java).create()
        try {
            NasPlayback.visible = true
            CarKeepService.update(app, true, false)
            val intent = shadowOf(app).nextStartedService
            CarKeepService.update(app, false, false)
            service.get().onStartCommand(intent, 0, 1)
            assertTrue(shadowOf(service.get()).lastForegroundNotificationId > 0)
            assertTrue(shadowOf(service.get()).isStoppedBySelf)
            assertNull(shadowOf(app).nextStartedService)
        } finally { NasPlayback.visible = false; service.destroy() }
    }

    @Test fun failureBackoffReleasesLocksAndStopsAfterSixEmptyResponses() = runBlocking {
        count = 1
        status = 503
        CarKeeper.allowMetered(app, true)
        CarKeeper.select(app, list)
        CarKeeper.grant(true)
        val held = java.util.concurrent.atomic.AtomicBoolean()
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, active -> held.set(active) } }
        try {
            for (attempt in 1..6) {
                val progress = await { (it.songs[1]?.attempts ?: 0) >= attempt }
                assertFalse(held.get())
                if (attempt < 6) {
                    assertTrue(progress.songs.getValue(1).next > android.os.SystemClock.elapsedRealtime())
                    ShadowSystemClock.advanceBy(Duration.ofMinutes(11))
                    CarKeeper.wake()
                } else assertEquals(KeepStatus.Failed, progress.status)
            }
            assertEquals(6, counts[1])
        } finally { monitor.cancelAndJoin() }
    }

    @Test fun repeatedTruncationAndRangeRejectionStopsAfterThreeRestartsUntilRetry() = runBlocking {
        count = 1
        CarKeeper.allowMetered(app, true)
        CarKeeper.select(app, list)
        truncateAlways = true
        rejectResume = true
        CarKeeper.grant(true)
        fun begin() = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        val first = begin()
        try {
            val result = await {
                ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
                it.status == KeepStatus.Failed || (counts[1] ?: 0) > 6
            }
            assertEquals(KeepPhase.Failed, result.songs.getValue(1).phase)
            assertEquals(6, counts[1])
        } finally { first.cancelAndJoin() }
        CarStore.release()
        truncateAlways = false
        val second = begin()
        try {
            await { it.status == KeepStatus.Failed || it.status == KeepStatus.Complete }
            assertEquals(6, counts[1])
            CarKeeper.retry(1)
            await { it.status == KeepStatus.Complete }
            assertEquals(7, counts[1])
        } finally { second.cancelAndJoin() }
    }

    @Test fun rekeepAtAnotherQualityGetsANewRestartBudget() = runBlocking {
        count = 1
        CarKeeper.allowMetered(app, true)
        CarKeeper.select(app, list)
        val owner = CarLibrary.owner(nas.link)
        val old = CarLibrary.tasks(owner).getValue(1)
        CarLibrary.save(owner, listOf(old.copy(phase = KeepPhase.Failed, restarts = 3)))
        CarMode.keepQuality(app, 192)
        CarKeeper.rekeep(owner, listOf(1), 192)
        truncateOnce = true
        rejectResume = true
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            val done = withTimeout(5000) { await {
                ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
                it.status == KeepStatus.Failed || it.status == KeepStatus.Complete
            } }
            assertEquals(KeepStatus.Complete, done.status)
            assertEquals(setOf(192), CarStore.stored(1))
            assertEquals(3, counts[1])
        } finally { monitor.cancelAndJoin() }
    }

    @Test fun retryTakesItsOriginalPlaceAsSoonAsItIsDue() = runBlocking {
        count = 4
        delaySecond = true
        CarKeeper.allowMetered(app, true)
        CarKeeper.select(app, list)
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            await { it.songs[1]?.attempts == 1 && counts[2] == 1 }
            assertEquals(listOf(1L, 2L), order.toList())
            ShadowSystemClock.advanceBy(Duration.ofSeconds(6))
            continueFile.countDown()
            await { it.status == KeepStatus.Complete }
            assertEquals(listOf(1L, 2L, 1L, 3L, 4L), order.toList())
        } finally { continueFile.countDown(); monitor.cancelAndJoin() }
    }

    @Test fun progressAfterFiveFailuresStartsANewBudget() = runBlocking {
        count = 1
        CarKeeper.allowMetered(app, true)
        CarKeeper.select(app, list)
        val owner = CarLibrary.owner(nas.link)
        CarLibrary.save(owner, listOf(CarLibrary.tasks(owner).getValue(1).copy(attempts = 5)))
        truncateOnce = true
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            val task = withTimeout(5000) { await { it.songs[1]?.let { t -> t.bytes == 100L && t.phase != KeepPhase.Saving } == true } }
                .songs.getValue(1)
            assertEquals(KeepPhase.Pending, task.phase)
            assertEquals(0, task.attempts)
        } finally { monitor.cancelAndJoin() }
    }

    @Test fun anotherBootNeverWaitsForTheOldClock() = runBlocking {
        count = 1
        CarKeeper.allowMetered(app, true)
        CarKeeper.select(app, list)
        val owner = CarLibrary.owner(nas.link)
        CarLibrary.save(owner, listOf(CarLibrary.tasks(owner).getValue(1).copy(next = Long.MAX_VALUE, attempts = 3)))
        CarStore.release()
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            withTimeout(5000) { await { it.status == KeepStatus.Complete } }
            assertEquals(listOf(1L), order.toList())
        } finally { monitor.cancelAndJoin() }
    }

    @Test fun selectionAndPlaylistOrderAreKeptAcrossRestarts() = runBlocking {
        CarKeeper.allowMetered(app, true)
        val songs = listOf(80L, 40L, 20L, 7L, 3L).map { NasTrack(it, "歌", "", "", "", 1000) }
        queues = mapOf("playlist" to songs.drop(1).map { it.id })
        CarKeeper.select(app, songs.first())
        CarLibrary.select(CarLibrary.owner(nas.link), KeepKey.of(list), list.title, "", ListeningQueue(songs.drop(1)), 320)
        CarStore.release()
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            await { it.status == KeepStatus.Complete }
            assertEquals(songs.map { it.id }, order.toList())
        } finally { monitor.cancelAndJoin() }
    }

    private suspend fun cycleConnection() {
        CarNet.lost()
        repeat(4) { ShadowSystemClock.advanceBy(Duration.ofSeconds(1)); CarKeeper.wake(); delay(25) }
        CarNet.back()
    }

    private fun interruptedRefresh(interrupt: suspend () -> Unit) = runBlocking {
        count = 1
        CarKeeper.select(app, list)
        queries.clear()
        heldList = list.id
        queues = mapOf(list.id to listOf(1, 2), "other" to listOf(3))
        CarKeeper.allowMetered(app, true)
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            withTimeout(5000) { await { queries.isNotEmpty() && it.stored == 1 } }
            assertEquals(1, queries.size)
            interrupt()
            continueList.countDown()
            CarKeeper.wake()
            val state = withTimeout(5000) { await { it.songs[2]?.phase == KeepPhase.Stored && it.status == KeepStatus.Complete } }
            assertEquals(listOf(1L, 2L), state.byKey.getValue(KeepKey.of(list)).list.ids)
            assertEquals(1, counts[2])
            assertEquals(1, counts[1])
        } finally { continueList.countDown(); monitor.cancelAndJoin() }
    }

    @Test fun selectingAnotherPlaylistResumesInterruptedRefresh() = interruptedRefresh {
        CarKeeper.select(app, list.copy(id = "other"))
    }

    @Test fun yieldingToPlaybackOnlyStopsDownloadsWhileTheListFinishes() = interruptedRefresh {
        CarKeeper.yielding = true
        CarKeeper.wake()
        continueList.countDown()
        withTimeout(5000) { await { it.total == 2 } }
        assertEquals(1, queries.size)
        assertNull(counts[2])
        CarKeeper.yielding = false
    }

    @Test fun changingAddressResumesInterruptedRefresh() = interruptedRefresh {
        val server = nas.link.server
        NasPlayback.connection = NasConnection(nas.link.copy(server = server.copy(address = server.address.resolve("home/")!!)))
    }

    @Test fun missingPlaylistKeepsStoredSongsAndNeverStartsTheService() {
        count = 1
        CarKeeper.allowMetered(app, true)
        runBlocking { CarKeeper.select(app, list) }
        val owner = CarLibrary.owner(nas.link)
        CarStore.writer(1, 320)!!.cache()
        CarLibrary.save(owner, listOf(CarLibrary.tasks(owner).getValue(1).copy(phase = KeepPhase.Stored, dressed = true)))
        val before = CarLibrary.lists(owner)
        queries.clear()
        heldList = list.id
        playlistError = 404
        NasPlayback.visible = true
        val playback = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            pump { queries.isNotEmpty() || shadowOf(app).peekNextStartedService() != null }
            assertNull(shadowOf(app).peekNextStartedService())
            pump { CarKeeper.state.value.status != KeepStatus.Loading }
            assertEquals(KeepStatus.Complete, CarKeeper.state.value.status)
            continueList.countDown()
            repeat(4) {
                ShadowSystemClock.advanceBy(Duration.ofMinutes(11))
                CarKeeper.wake()
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(30)
                assertEquals(KeepStatus.Complete, CarKeeper.state.value.status)
                assertNull(shadowOf(app).peekNextStartedService())
            }
            assertEquals(1, queries.size)
            assertEquals(before, CarLibrary.lists(owner))
            assertEquals(setOf(320), CarStore.stored(1))
            assertEquals(1, counts[1])
        } finally { continueList.countDown(); NasPlayback.visible = false; playback.destroy() }
    }

    @Test fun failedListsRetryQuicklyOnlyOnceThenWaitTenMinutes() = runBlocking {
        count = 1
        CarKeeper.select(app, list)
        val owner = CarLibrary.owner(nas.link)
        CarLibrary.save(owner, listOf(CarLibrary.tasks(owner).getValue(1).copy(phase = KeepPhase.Failed)))
        queries.clear()
        playlistError = 503
        CarKeeper.allowMetered(app, true)
        NasPlayback.visible = true
        val starts = AtomicInteger()
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { needed, _ -> if (needed) starts.incrementAndGet() } }
        suspend fun advance(seconds: Long) {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(seconds))
            CarKeeper.wake()
            delay(60)
        }
        try {
            withTimeout(5000) { await { it.status == KeepStatus.Failed && queries.size == 1 } }
            advance(31)
            withTimeout(5000) { await { queries.size == 2 } }
            advance(31)
            advance(500)
            assertEquals(2, queries.size)
            advance(100)
            withTimeout(5000) { await { queries.size == 3 } }
            advance(40)
            assertEquals(3, queries.size)
            assertEquals(KeepStatus.Failed, CarKeeper.state.value.status)
            assertEquals(0, starts.get())
            playlistError = 0
            count = 2
            NasPlayback.visible = false
            advance(610)
            assertEquals(3, queries.size)
            NasPlayback.visible = true
            withTimeout(5000) { await { it.status == KeepStatus.Saving && it.total == 2 } }
            assertTrue(starts.get() > 0)
            assertTrue(counts.isEmpty())
            CarKeeper.grant(true)
            withTimeout(5000) { await { it.stored == 1 && it.status == KeepStatus.Failed } }
            assertEquals(1, counts[2])
        } finally { NasPlayback.visible = false; monitor.cancelAndJoin() }
    }

    @Test fun secondListFailureReleasesOneTimeHotspotConsent() = runBlocking {
        count = 1
        CarKeeper.select(app, list)
        queries.clear()
        playlistError = 503
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            withTimeout(5000) { await { it.status == KeepStatus.Metered } }
            CarKeeper.confirmHotspot(app)
            withTimeout(5000) { await { it.status == KeepStatus.Complete && queries.size == 1 } }
            ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
            withTimeout(5000) { await { queries.size == 2 } }
            repeat(3) { ShadowSystemClock.advanceBy(Duration.ofSeconds(1)); CarKeeper.wake(); delay(30) }
            CarKeeper.select(app, NasTrack(2, "新歌", "", "", "", 1000))
            val state = withTimeout(5000) { await { it.total == 2 } }
            assertEquals(KeepStatus.Metered, state.status)
            assertNull(counts[2])
        } finally { monitor.cancelAndJoin() }
    }

    @Test fun failedRefreshWaitsAndRetriesWithoutNeedingAnotherConnection() = runBlocking {
        count = 1
        CarKeeper.select(app, list)
        queries.clear()
        playlistError = 503
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            withTimeout(5000) { await { it.status == KeepStatus.Metered } }
            assertTrue(queries.isEmpty())
            assertTrue(counts.isEmpty())
            CarKeeper.confirmHotspot(app)
            withTimeout(5000) { await { it.status == KeepStatus.Complete } }
            repeat(3) { ShadowSystemClock.advanceBy(Duration.ofSeconds(1)); CarKeeper.wake(); delay(30) }
            assertEquals(1, queries.size)
            playlistError = 0
            count = 2
            ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
            withTimeout(5000) { await { it.stored == 2 && it.status == KeepStatus.Complete } }
            assertEquals(2, queries.size)
            assertEquals(1, counts[1])
        } finally { monitor.cancelAndJoin() }
    }

    @Test fun failedAppendDoesNotConsumeRefreshBeforeRetry() = runBlocking {
        count = 1
        CarKeeper.select(app, list)
        execute("CREATE TRIGGER blocked BEFORE INSERT ON keep_item BEGIN SELECT RAISE(ABORT,'full'); END")
        count = 2
        CarKeeper.allowMetered(app, true)
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            withTimeout(5000) { await { it.status == KeepStatus.StorageError } }
            assertEquals(listOf(1L), CarLibrary.lists(CarLibrary.owner(nas.link)).single().ids)
            execute("DROP TRIGGER blocked")
            CarKeeper.retry()
            val done = withTimeout(5000) { await { it.total == 2 && it.status == KeepStatus.Complete } }
            assertEquals(listOf(1L, 2L), done.lists.single().list.ids)
            assertEquals(2, done.stored)
        } finally { monitor.cancelAndJoin() }
    }

    @Test fun reconnectOnlyAppendsNewPlaylistAndFavoriteSongsInSelectionOrder() = runBlocking {
        count = 1
        CarStore.open(app, force = true)
        val owner = CarLibrary.owner(nas.link)
        val first = NasTrack(9, "原歌", "", "", "", 1000)
        val queue = ListeningQueue(listOf(first, first.copy(id = 8)), "p", ordered = true, resumeIndex = 1, resumePosition = 345)
        val playlist = KeepKey.of(list)
        val favorites = KeepKey("favorites", "")
        val keys = listOf(playlist, favorites, KeepKey("album", "a"), KeepKey("artist", "r"))
        for (key in keys) CarLibrary.select(owner, key, key.type, "", queue, 320)
        CarKeeper.select(app, first.copy(id = 7))
        val before = CarLibrary.lists(owner)
        queues = mapOf("playlist" to listOf(8, 4, 4, 3), "favorites" to listOf(3, 2))
        CarNet.lost()
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            await { it.status == KeepStatus.Offline }
            CarNet.back()
            await { it.status == KeepStatus.Metered }
            assertTrue(queries.isEmpty())
            CarKeeper.confirmHotspot(app)
            val state = await { it.total == 6 && it.status == KeepStatus.Complete }
            assertEquals(listOf("playlist", "favorites"), queries.toList())
            assertEquals(listOf(9L, 8L, 7L, 4L, 3L, 2L), order.toList())
            assertEquals(6, state.stored)
            val expected = before.map { old -> when (old.key) {
                playlist -> old.copy(ids = old.ids + listOf(4L, 3L))
                favorites -> old.copy(ids = old.ids + listOf(3L, 2L))
                else -> old
            } }
            assertEquals(expected, state.lists.map { it.list })
            assertEquals(expected, CarLibrary.lists(owner))
            CarKeeper.allowMetered(app, true)
            cycleConnection()
            ShadowSystemClock.advanceBy(Duration.ofMinutes(5))
            CarKeeper.wake()
            delay(50)
            assertEquals(2, queries.size)
            queues = mapOf("playlist" to listOf(1), "favorites" to listOf(6))
            playlistError = 503
            ShadowSystemClock.advanceBy(Duration.ofMinutes(5))
            val refreshed = withTimeout(5000) { await { it.stored == 7 && it.status == KeepStatus.Complete } }
            assertEquals(listOf(9L, 8L, 4L, 3L), refreshed.byKey.getValue(playlist).list.ids)
            assertEquals(listOf(9L, 8L, 3L, 2L, 6L), refreshed.byKey.getValue(favorites).list.ids)
            repeat(2) { ShadowSystemClock.advanceBy(Duration.ofMinutes(11)); CarKeeper.wake(); delay(30) }
            assertEquals(4, queries.size)
            assertEquals(1, counts[9])
        } finally { monitor.cancelAndJoin() }
    }

    @Test fun unchangedListsDoNotRewriteSelectionsOrRestartAnActiveDownload() = runBlocking {
        count = 1
        large = true
        CarKeeper.select(app, list)
        val before = CarLibrary.lists(CarLibrary.owner(nas.link))
        execute("CREATE TRIGGER unchanged BEFORE INSERT ON keep_item BEGIN SELECT RAISE(ABORT,'rewrite'); END")
        CarKeeper.allowMetered(app, true)
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            assertTrue(fragmentWritten.await(10, java.util.concurrent.TimeUnit.SECONDS))
            await { it.bytes >= 3L shl 20 }
            assertEquals(listOf("playlist", "playlist"), queries.toList())
            continueFile.countDown()
            await { it.status == KeepStatus.Complete }
            assertEquals(1, counts[1])
            assertEquals(before, CarLibrary.lists(CarLibrary.owner(nas.link)))
        } finally { continueFile.countDown(); monitor.cancelAndJoin() }
    }

    @Test fun shortageSkipsLargeSongAndContinuesWithSmallerOnes() = runBlocking {
        count = 6
        oversized = setOf(1L, 3L)
        CarKeeper.allowMetered(app, true)
        CarKeeper.select(app, list)
        val free = CarStore.freeSpace
        CarStore.freeSpace = { spareSpace(it.totalSpace) + 3000 }
        CarKeeper.grant(true)
        val monitor = launch(Dispatchers.IO) { CarKeeper.monitor(app) { _, _ -> } }
        try {
            val end = await { it.status == KeepStatus.NoSpace }
            assertEquals(setOf(2L, 4L, 5L, 6L), CarStore.tracks())
            assertEquals(2, end.shortSongs)
            assertEquals(5192L, end.shortBytes)
            assertEquals(1, counts[1])
            assertEquals(1, counts[3])
        } finally { monitor.cancelAndJoin(); CarStore.freeSpace = free }
    }

    private fun pump(ready: () -> Boolean) {
        for (i in 1..1000) {
            shadowOf(Looper.getMainLooper()).idleFor(25, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (ready()) return
            Thread.sleep(5)
        }
        fail("存歌没有到达预期状态，当前为 ${CarKeeper.state.value.status}")
    }

    @Test fun backgroundOnlyProbesOfflineWorkWithPermission() {
        count = 1
        runBlocking { CarKeeper.select(app, list) }
        NasPlayback.visible = false
        val playback = Robolectric.buildService(PlaybackService::class.java).create()
        val service = Robolectric.buildService(CarKeepService::class.java).create()
        try {
            pump { CarKeeper.state.value.status == KeepStatus.Metered }
            shadowOf(Looper.getMainLooper()).idleFor(3, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(0, reports.get())
            CarNet.lost()
            NasPlayback.visible = true
            CarKeeper.allowMetered(app, true)
            pump { shadowOf(app).peekNextStartedService() != null }
            service.get().onStartCommand(shadowOf(app).nextStartedService, 0, 1)
            NasPlayback.visible = false
            pump { CarKeeper.state.value.status == KeepStatus.Complete }
            assertTrue(reports.get() > 0)
            assertEquals(1, counts[1])
        } finally { service.destroy(); playback.destroy() }
    }

    @Test fun foregroundServiceReleasesBothLocksDuringBackoff() {
        count = 1
        status = 503
        CarKeeper.allowMetered(app, true)
        runBlocking { CarKeeper.select(app, list) }
        NasPlayback.visible = true
        val playback = Robolectric.buildService(PlaybackService::class.java).create()
        val service = Robolectric.buildService(CarKeepService::class.java).create()
        val wifi = shadowOf(app.getSystemService(android.net.wifi.WifiManager::class.java))
        try {
            pump { shadowOf(app).peekNextStartedService() != null }
            service.get().onStartCommand(shadowOf(app).nextStartedService, 0, 1)
            NasPlayback.visible = false
            pump { wifi.activeLockCount > 0 }
            val cpu = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()
            assertTrue(cpu.isHeld)
            pump { CarKeeper.state.value.songs[1]?.attempts == 1 }
            assertFalse(cpu.isHeld)
            assertEquals(0, wifi.activeLockCount)
        } finally { NasPlayback.visible = false; service.destroy(); playback.destroy() }
    }

    @Test fun realPlaybackServiceStartsKeeperAndFinishesInBackground() {
        count = 8
        CarKeeper.allowMetered(app, true)
        CarKeeper.pause(app)
        runBlocking { CarKeeper.select(app, list) }
        NasPlayback.visible = true
        val playback = Robolectric.buildService(PlaybackService::class.java).create()
        val service = Robolectric.buildService(CarKeepService::class.java).create()
        try {
            pump { CarKeeper.state.value.status == KeepStatus.Paused }
            assertTrue(counts.isEmpty())
            assertNull(shadowOf(app).nextStartedService)
            CarKeeper.resume(app)
            pump { shadowOf(app).peekNextStartedService() != null }
            val intent = shadowOf(app).nextStartedService
            assertEquals(CarKeepService::class.java.name, intent.component?.className)
            service.get().onStartCommand(intent, 0, 1)
            NasPlayback.visible = false
            pump { CarKeeper.state.value.status == KeepStatus.Complete }
            assertEquals(count, CarStore.tracks().size)
            assertTrue(shadowOf(service.get()).isStoppedBySelf)
        } finally {
            NasPlayback.visible = false
            service.destroy()
            playback.destroy()
        }
    }
}
