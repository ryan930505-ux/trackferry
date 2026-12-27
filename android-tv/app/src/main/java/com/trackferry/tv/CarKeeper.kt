package com.trackferry.tv

import android.content.Context
import android.database.sqlite.SQLiteException
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

internal enum class KeepStatus { Loading, StorageError, Idle, Saving, Paused, Offline, Metered, NoSpace, Complete, Failed }
internal data class KeepUsage(val owner: String, val total: Int, val stored: Int, val bytes: Long, val name: String)
/** [playable] 比 stored 多算正在重存、旧的还能放的。 */
internal data class KeepListState(val list: KeptList, val stored: Int, val failed: Int, val status: KeepStatus, val playable: Int = stored)
/** 换线路会换连接对象，配对没变就还是同一台。 */
internal val NasConnection.pairing get() = link.server.pin to link.token
/** 读到的列表和读它的那条连接，存的时候要核对。 */
internal class KeepListing(val nas: NasConnection, val queue: ListeningQueue)
internal data class KeepEstimate(val bytes: Long, val unknownSongs: Int)
internal data class KeepSummary(
    val owner: String, val status: KeepStatus, val total: Int, val stored: Int, val failed: Int,
    val bytes: Long, val estimatedBytes: Long, val unknownSongs: Int, val secondsLeft: Long?, val shortSongs: Int, val shortBytes: Long,
)
internal data class KeepProgress(
    val owner: String = "", val status: KeepStatus = KeepStatus.Loading,
    val lists: List<KeepListState> = emptyList(), val songs: Map<Long, KeepTask> = emptyMap(),
    val stored: Int = 0, val failed: Int = 0, val bytes: Long = 0, val estimatedBytes: Long = 0,
    val secondsLeft: Long? = null, val shortSongs: Int = 0, val shortBytes: Long = 0,
    val unknownSongs: Int = 0,
) {
    val total get() = songs.size
    val summary = KeepSummary(owner, status, total, stored, failed, bytes, estimatedBytes, unknownSongs, secondsLeft, shortSongs, shortBytes)
    val byKey = lists.associateBy { it.list.key }

    /** 给离线页直接接到现有的 playCatalog。 */
    fun queue(key: KeepKey, storedOnly: Boolean = true): ListeningQueue? {
        val list = byKey[key]?.list ?: return null
        val selected = list.ids.mapIndexedNotNull { index, id ->
            songs[id]?.takeIf { !storedOnly || it.phase == KeepPhase.Stored || it.fallback }?.let { index to it.song }
        }
        val resume = selected.indexOfFirst { it.first == list.resumeIndex }
        return ListeningQueue(selected.map { it.second }, list.playlist, list.name, list.ordered, resume,
            if (resume < 0) 0 else list.resumePosition)
    }
}

private fun NasTrack.estimate(kbps: Int) = if (kbps == 0 || duration <= 0) null else duration * kbps / 8
private val KeepTask.estimate get() = total.takeIf { it > 0 } ?: song.estimate(kbps)
private val KeepTask.failed get() = phase == KeepPhase.Missing || phase == KeepPhase.Failed
private val retryTimes = longArrayOf(5_000, 30_000, 120_000, 600_000)

/** 只有一个调度协程改任务表。下载线程只交回结果，页面只看每秒一次的不可变快照。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal object CarKeeper {
    private val shown = MutableStateFlow(KeepProgress())
    val state: StateFlow<KeepProgress> = shown
    val summary: Flow<KeepSummary> = state.map { it.summary }.distinctUntilChanged()
    fun list(key: KeepKey) = state.map { it.byKey[key] }.distinctUntilChanged()
    fun song(id: Long) = state.map { it.songs[id] }.distinctUntilChanged()

    private val revision = AtomicLong()
    private val bell = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var confirmed: Network? = null
    @Volatile private var foreground = false
    @Volatile var downloading = false
        private set
    @Volatile var waitingForNetwork = false
        private set
    @Volatile var yielding = false
    @Volatile var rejected: NasConnection? = null
        private set

    fun wake() { bell.trySend(Unit) }
    fun grant(on: Boolean) { if (foreground != on) { foreground = on; wake() } }
    fun changed() { revision.incrementAndGet(); wake() }
    fun confirmHotspot(context: Context) {
        confirmed = context.getSystemService(ConnectivityManager::class.java)?.activeNetwork
        wake()
    }
    fun pause(context: Context) { confirmed = null; CarMode.pauseKeep(context, true); wake() }
    fun resume(context: Context) { CarMode.pauseKeep(context, false); changed() }
    fun allowMetered(context: Context, allow: Boolean) {
        confirmed = null
        CarMode.allowMetered(context, allow)
        wake()
    }

    fun rejected(nas: NasConnection) {
        if (CarMode.on.value && nas === NasPlayback.connection) {
            nas.link.server.verifyBeforeUse = true
            rejected = nas
            CarNet.knock()
            wake()
        }
    }
    fun checked(nas: NasConnection) { if (rejected === nas) rejected = null; wake() }

    /** 用户主动读取列表，一次请求。网络或权限出错不改原来的勾选。 */
    suspend fun read(item: Collection): KeepListing = withContext(Dispatchers.IO) {
        val nas = current()
        try { KeepListing(nas, nas.listeningQueue(item)) } catch (e: TvHttpError) {
            if (e.status == 401) rejected(nas)
            throw e
        }
    }

    suspend fun select(context: Context, item: Collection): Int = select(context, item, read(item))
    suspend fun select(context: Context, item: Collection, listing: KeepListing): Int = withContext(Dispatchers.IO) {
        add(context, listing.nas, KeepKey.of(item), item.title, item.cover, listing.queue)
    }

    suspend fun select(context: Context, song: NasTrack): Int = withContext(Dispatchers.IO) {
        if (song.id <= 0) return@withContext 1
        add(context, current(), KeepKey.song(song.id), song.title, song.cover, ListeningQueue(listOf(song)))
    }

    private fun current(): NasConnection {
        check(CarMode.on.value)
        return checkNotNull(NasPlayback.connection)
    }

    private fun add(context: Context, nas: NasConnection, key: KeepKey, name: String, cover: String, queue: ListeningQueue): Int {
        val skipped = synchronized(CarStore) {
            check(current().pairing == nas.pairing) // 同一份配对只换了线路，读到的列表照样能用
            CarStore.open(context, nas.link, force = true)
            check(CarLibrary.trusted)
            val owner = CarLibrary.owner(nas.link)
            val result = CarLibrary.select(owner, key, name, cover, queue, CarMode.keepKbps.value)
            for (song in queue.tracks) if (song.id > 0) CarStore.describe(song, owner)
            CarStore.selectionChanged()
            result
        }
        changed()
        return skipped
    }

    /** 无连接时可从本机快照或 usage 指定服务器，不能凭歌曲编号猜服务器。 */
    suspend fun unselect(key: KeepKey, owner: String = state.value.owner.ifEmpty {
        NasPlayback.connection?.link?.let(CarLibrary::owner).orEmpty()
    }) {
        check(CarMode.on.value && owner.isNotEmpty())
        val playing = withContext(Dispatchers.Main.immediate) { PlaybackService.playingTrack?.invoke() }
        withContext(Dispatchers.IO) {
            synchronized(CarStore) {
                check(CarMode.on.value && CarLibrary.trusted)
                CarLibrary.remove(owner, key)
                CarStore.selectionChanged()
                CarStore.tidy(playing)
            }
            changed()
        }
    }

    suspend fun available(context: Context): Long = withContext(Dispatchers.IO) {
        check(CarMode.on.value)
        CarStore.available(context).coerceAtLeast(0)
    }

    /** 估算整批音频的大小。按编号去重，未知原文件不套用猜测的码率。 */
    suspend fun estimate(context: Context, songs: List<NasTrack>, kbps: Int = CarMode.keepKbps.value): KeepEstimate = withContext(Dispatchers.IO) {
        require(kbps == 0 || kbps == 192 || kbps == 320)
        val nas = current()
        CarStore.open(context, nas.link)
        check(CarLibrary.trusted)
        val owner = CarLibrary.owner(nas.link)
        val seen = mutableSetOf<Long>()
        var bytes = 0L
        var unknown = 0
        for (song in songs) if (song.id > 0 && seen.add(song.id)) {
            val size = if (kbps == 0) CarStore.originalBytes(song.id, owner) else song.estimate(kbps)
            if (size == null) unknown++ else bytes += size
        }
        KeepEstimate(bytes, unknown)
    }

    /** 传入将配对的服务器时，只列出其他服务器。原来的编号可在未配对时用于删除。 */
    suspend fun usage(context: Context, except: TvLink? = null): List<KeepUsage> = withContext(Dispatchers.IO) {
        if (!CarMode.on.value) return@withContext emptyList()
        synchronized(CarStore) {
            CarStore.open(context)
            check(CarLibrary.trusted)
            val skip = except?.let(CarLibrary::owner)
            CarLibrary.selectedOwners().filterNot { it == skip }.map(CarStore::usage)
        }
    }

    suspend fun clearAutomatic() {
        if (!CarMode.on.value) return
        val track = withContext(Dispatchers.Main.immediate) {
            CarStore.stopAhead?.invoke()
            PlaybackService.playingTrack?.invoke()
        }
        withContext(Dispatchers.IO) { CarStore.clear(track) }
    }

    suspend fun deleteKept(context: Context, owner: String) {
        check(CarMode.on.value)
        val playing = withContext(Dispatchers.Main.immediate) { PlaybackService.playingTrack?.invoke() }
        withContext(Dispatchers.IO) {
            CarStore.open(context)
            CarStore.deleteKept(owner, playing)
            changed()
        }
    }

    suspend fun retry(track: Long? = null) = withContext(Dispatchers.IO) {
        val owner = CarLibrary.owner(current().link)
        synchronized(CarStore) {
            if (CarLibrary.trusted && state.value.status != KeepStatus.StorageError) {
                CarLibrary.retry(owner, track)
                CarStore.selectionChanged()
            }
        }
        changed()
    }

    /** 只在用户明确要求时重存，只动给的这几首。完整旧副本仍可离线播放，正在放的条目也不换源。 */
    suspend fun rekeep(owner: String, tracks: List<Long>, kbps: Int) = withContext(Dispatchers.IO) {
        synchronized(CarStore) {
            check(CarMode.on.value && CarLibrary.trusted)
            CarLibrary.changeQuality(owner, tracks, kbps)
            CarStore.selectionChanged()
        }
        changed()
    }

    private class Transfer(val task: KeepTask, val extra: Boolean) {
        @Volatile var call: Call? = null
        @Volatile var receiving = false
        lateinit var job: Job
        fun cancel() { job.cancel(); call?.cancel() }
    }

    /** 勾选、重试会替换批次，不能把它们当成又连了一次网。 */
    private class RefreshGate {
        private val next = mutableMapOf<String, Long>()
        private var connection: NasConnection? = null
        private var network: Network? = null
        // 只数本次连接连续读失败的轮数。没有待读列表时为 null。
        private var failures: Int? = null
        val retrySoon get() = failures == 1

        fun due(nas: NasConnection, owner: String, online: Network?, selected: Boolean): Boolean {
            if (connection !== nas || network != online) {
                connection = nas
                network = online
                failures = if (online != null && selected) 0 else null
            }
            if (!selected) failures = null
            return failures != null && SystemClock.elapsedRealtime() >= (next[owner] ?: 0L)
        }

        fun finished(owner: String, readAny: Boolean) {
            failures = if (readAny) null else (failures ?: 0) + 1
            next[owner] = SystemClock.elapsedRealtime() + if (retrySoon) 30_000L else 600_000L
        }
    }

    private class Batch(val nas: NasConnection, val version: Long, val context: Context) {
        val owner = CarLibrary.owner(nas.link)
        private var lists = CarLibrary.lists(owner)
        private val canRefresh = lists.any { it.key.type == "playlist" || it.key.type == "favorites" }
        private var refreshing: Refresh? = null
        private val tasks = CarLibrary.tasks(owner).toMutableMap()
        // task.rowid 是首次勾选的顺序，单次插入顺序就是歌单顺序。
        private val order = tasks.keys.withIndex().associateTo(HashMap()) { it.value to it.index }
        private val waiting = sortedMapOf<Int, KeepTask>()
        private val extras = sortedMapOf<Int, KeepTask>()
        private val running = mutableMapOf<Long, Transfer>()
        private val results = Channel<Pair<Transfer, Throwable?>>(Channel.UNLIMITED)
        private val samples = ArrayDeque<Pair<Long, Long>>()
        private val short = mutableMapOf<Long, Long>()
        val active get() = running.isNotEmpty()
        var listsChanged = false
            private set
        private var offline = false
        private var finished: KeepStatus? = null
        @Volatile private var metered = false
        private var network: Network? = null
        private val net = context.getSystemService(ConnectivityManager::class.java)

        init {
            // 断电可能发生在分片提交和任务落库之间，两种方向都以 SimpleCache 为准。
            val changes = mutableListOf<KeepTask>()
            for ((id, old) in tasks) {
                val task = actual(old)
                if (old != task) { tasks[id] = task; changes.add(task) }
                enqueue(task)
            }
            if (changes.isNotEmpty()) CarLibrary.save(owner, changes)
        }

        private fun actual(t: KeepTask): KeepTask {
            val id = t.song.id
            val (bytes, total) = CarStore.progress(id, t.kbps, owner)
            if (CarStore.satisfied(id, owner)) return if (t.phase == KeepPhase.Stored) t.copy(bytes = bytes, total = bytes)
                else t.copy(phase = KeepPhase.Stored, attempts = 0, next = 0, reason = "", bytes = bytes, total = bytes, fallback = false)
            if (CarLibrary.unplayable(carKey(owner, id, t.kbps)) || t.reason == CarLibrary.UNPLAYABLE) {
                return t.copy(phase = KeepPhase.Failed, reason = CarLibrary.UNPLAYABLE, bytes = bytes, total = total,
                    fallback = CarStore.stored(id, owner).isNotEmpty())
            }
            return t.copy(phase = if (t.failed) t.phase else KeepPhase.Pending, dressed = false,
                fallback = CarStore.stored(id, owner).isNotEmpty(), bytes = bytes, total = total.takeIf { it > 0 } ?: t.total)
        }

        private fun enqueue(t: KeepTask) {
            val pos = order.getValue(t.song.id)
            if (t.phase == KeepPhase.Pending) waiting[pos] = t
            if (t.phase == KeepPhase.Stored && !t.dressed && t.attempts < 6) extras[pos] = t
        }

        private fun MutableMap<Int, KeepTask>.takeDue(now: Long): KeepTask? {
            val first = entries.firstOrNull { it.value.next <= now } ?: return null
            return remove(first.key)
        }

        private fun valid() = version == revision.get() && CarMode.on.value && NasPlayback.connection === nas
        private fun canRead() = valid() && !CarMode.keepPaused.value && !CarKeepService.timedOut &&
            (NasPlayback.visible || foreground) &&
            !CarNet.offline.value && rejected !== nas && !nas.link.server.verifyBeforeUse && !metered &&
            net?.activeNetwork?.let { !needsConsent(it) } == true

        private fun allowed() = foreground && !yielding && canRead()

        private fun needsConsent(now: Network) = nas.link.server.web && !CarMode.keepMetered.value && confirmed != now

        private fun updateNetwork() {
            val now = net?.activeNetwork
            if (confirmed != now) confirmed = null
            metered = now != null && needsConsent(now)
            val lost = now == null || CarNet.offline.value || nas.link.server.verifyBeforeUse || rejected === nas
            if (!lost && (offline || network != null && network != now)) {
                for (queue in listOf(waiting, extras)) for (entry in queue.entries) {
                    if (entry.value.next == 0L) continue
                    val immediate = entry.value.copy(next = 0)
                    tasks[immediate.song.id] = immediate
                    entry.setValue(immediate)
                }
            }
            network = now
            offline = lost
        }

        /** 读列表不占音频传输的位置，也不拿数据库锁。先勾选的列表先补。 */
        private inner class Refresh(scope: CoroutineScope) {
            private val selected = lists.asReversed().filter { it.key.type == "playlist" || it.key.type == "favorites" }
            val startedOn = network
            val additions = Channel<Pair<KeptList, List<NasTrack>>>(Channel.UNLIMITED)
            var readAny = false
            var saved = true
            val job = scope.launch {
                for (list in selected) {
                    if (!isActive || !canRead() || net?.activeNetwork != startedOn) throw CancellationException()
                    val item = Collection(list.name, list.key.type, list.key.id)
                    val tracks = try { nas.listeningQueue(item).tracks }
                    catch (e: CancellationException) { throw e }
                    catch (e: TvHttpError) { if (e.status == 404) readAny = true; continue }
                    catch (_: Exception) { continue }
                    readAny = true
                    val seen = list.ids.toHashSet()
                    val fresh = tracks.filter { it.id > 0 && seen.add(it.id) }
                    if (fresh.isNotEmpty() && isActive && valid()) {
                        additions.trySend(list to fresh)
                        wake()
                    }
                }
            }.also { it.invokeOnCompletion { wake() } }
        }

        private fun collectRefresh(gate: RefreshGate) {
            val round = refreshing ?: return
            if (round.startedOn != network || !canRead()) {
                round.job.cancel()
                refreshing = null
                return
            }
            // 先看是否读完，再收最后一批。取消的旧请求不会把结果交给下一轮。
            val done = round.job.isCompleted
            while (true) {
                val (list, fresh) = round.additions.tryReceive().getOrNull() ?: break
                if (!append(list, fresh)) round.saved = false
            }
            if (done) {
                refreshing = null
                if (!round.job.isCancelled && valid()) gate.finished(owner, round.readAny && round.saved)
            }
        }

        private fun append(list: KeptList, fresh: List<NasTrack>) = synchronized(CarStore) {
            val kbps = CarMode.keepKbps.value
            if (!valid() || !CarLibrary.trusted || !CarLibrary.append(owner, list, fresh, kbps)) return@synchronized false
            lists = lists.map { if (it.key == list.key) it.copy(ids = it.ids + fresh.map(NasTrack::id)) else it }
            listsChanged = true
            val added = fresh.filterNot { it.id in tasks }
            if (added.isEmpty()) return@synchronized true
            finished = null
            for (song in added) CarStore.describe(song, owner)
            CarStore.selectionChanged()
            for (song in added) {
                order[song.id] = order.size
                val task = actual(KeepTask(song, kbps))
                tasks[song.id] = task
                enqueue(task)
            }
            true
        }

        private fun launch(scope: CoroutineScope, t: KeepTask, extra: Boolean) {
            val id = t.song.id
            val transfer = Transfer(t, extra)
            running[id] = transfer
            if (!extra) tasks[id] = t.copy(phase = KeepPhase.Saving)
            transfer.job = scope.launch {
                val error = try {
                    runInterruptible {
                        if (!allowed()) throw CancellationException()
                        if (extra) CarStore.dress(nas, id)
                        else if (!CarStore.satisfied(id, owner)) {
                            CarStore.describe(t.song, owner)
                            val calls = Call.Factory { request ->
                                if (!allowed() || !CarStore.kept(id)) throw IOException("任务已停止")
                                nas.audio(request, keeping = true).also { transfer.call = it }
                            }
                            // 等第一段数据到达后才开始下一首，三条传输只占一个等待转码的位置。
                            CarStore.writer(id, t.kbps, calls) { _, _, added ->
                                if (added > 0 && !transfer.receiving) { transfer.receiving = true; wake() }
                            }?.cache() ?: throw IOException("无法写入缓存")
                        }
                    }
                    null
                } catch (e: Exception) { e }
                if (isActive) {
                    results.trySend(transfer to error)
                    wake()
                }
            }
        }

        private fun backoff(task: KeepTask, attempts: Int): KeepTask {
            val audio = task.phase != KeepPhase.Stored
            if (attempts >= 6) return task.copy(attempts = attempts, next = 0,
                phase = if (audio) KeepPhase.Failed else KeepPhase.Stored,
                reason = if (audio) "暂时无法存下" else "封面或歌词未补齐")
            val delay = retryTimes[(attempts - 1).coerceIn(0, retryTimes.lastIndex)]
            return task.copy(attempts = attempts, next = SystemClock.elapsedRealtime() + delay,
                reason = if (audio) "暂时无法存下" else "封面或歌词未补齐")
        }

        private fun collect() {
            val changes = mutableListOf<KeepTask>()
            while (true) {
                val (transfer, error) = results.tryReceive().getOrNull() ?: break
                val old = transfer.task
                val id = old.song.id
                if (running[id] !== transfer) continue
                running.remove(id)
                val causes = generateSequence(error) { it.cause }.toList()
                val status = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
                    ?: causes.filterIsInstance<TvHttpError>().firstOrNull()?.status
                val space = causes.filterIsInstance<NoRoom>().firstOrNull()
                val t = actual(old)
                val next = when {
                    status == 401 -> { rejected(nas); t }
                    // 一个片段都没写下时 SimpleCache 会回收空键，保留响应头里的真实长度。
                    space != null -> { short[id] = space.shortage; t.copy(total = space.total, reason = "空间不足") }
                    transfer.extra && t.phase == KeepPhase.Stored ->
                        if (error == null || status == 404) t.copy(dressed = true, attempts = 0, next = 0, reason = "")
                        else backoff(t, old.attempts + 1)
                    t.phase == KeepPhase.Stored -> t
                    causes.any { it is SongChanged } -> {
                        // 来源反复报错总长时，每次从头都能写出一段，不能用新增字节重置这笔计数。
                        val reset = t.copy(restarts = old.restarts + 1, attempts = 0, next = 0, bytes = 0, total = 0)
                        if (reset.restarts >= 3) reset.copy(phase = KeepPhase.Failed, reason = "音频长度或版本反复变化") else reset
                    }
                    status == 404 -> t.copy(phase = KeepPhase.Missing, reason = "曲库里没有了")
                    status != null && !temporaryStatus(status) -> t.copy(phase = KeepPhase.Failed, reason = "HTTP $status")
                    error is CancellationException || CarStore.busy(id) -> t.copy(next = SystemClock.elapsedRealtime() + 1_000)
                    else -> backoff(t, if (t.bytes > old.bytes) 0 else old.attempts + 1)
                }
                tasks[id] = next
                changes.add(next)
                if (space == null) enqueue(next)
            }
            if (changes.isNotEmpty()) CarLibrary.save(owner, changes)
        }

        fun stop() {
            refreshing?.job?.cancel()
            refreshing = null
            stopDownloads()
        }

        private fun stopDownloads() {
            for ((id, transfer) in running) {
                transfer.cancel()
                tasks[id] = transfer.task
                enqueue(transfer.task)
            }
            running.clear()
            CarStore.flush()
        }

        fun step(scope: CoroutineScope, gate: RefreshGate): KeepStatus {
            updateNetwork()
            collectRefresh(gate)
            val due = gate.due(nas, owner, network.takeUnless { offline }, canRefresh)
            if (due && refreshing == null && canRead()) refreshing = Refresh(scope)
            if (active) collect()
            // 读列表本身不启动存歌服务。有新增下载时才离开原来的完成或失败状态。
            val paused = CarMode.keepPaused.value || CarKeepService.timedOut
            if (!active && waiting.isEmpty() && extras.isEmpty()) {
                if (short.isNotEmpty()) return KeepStatus.NoSpace
                if (due && paused) return KeepStatus.Paused
                if (due && metered) return KeepStatus.Metered
                if (!due && !gate.retrySoon) confirmed = null
                return finished ?: when {
                    tasks.isEmpty() -> KeepStatus.Idle
                    tasks.values.any { it.failed } -> KeepStatus.Failed
                    else -> KeepStatus.Complete
                }.also { finished = it }
            }
            if (!allowed()) {
                if (active) stopDownloads()
                return when {
                    paused -> KeepStatus.Paused
                    offline -> KeepStatus.Offline
                    metered -> KeepStatus.Metered
                    else -> KeepStatus.Saving
                }
            }
            val now = SystemClock.elapsedRealtime()
            while (running.values.count { !it.extra } < 3 && running.values.none { !it.extra && !it.receiving }) {
                val next = waiting.takeDue(now) ?: break
                if (CarStore.busy(next.song.id)) {
                    enqueue(next.copy(next = now + 1_000))
                    continue
                }
                launch(scope, next, false)
            }
            if (running.values.none { it.extra }) extras.takeDue(now)?.let { launch(scope, it, true) }
            return KeepStatus.Saving
        }

        fun snapshot(status: KeepStatus, now: Long): KeepProgress {
            listsChanged = false
            CarStore.flush()
            for ((id, transfer) in running) if (!transfer.extra) {
                val (bytes, total) = CarStore.progress(id, transfer.task.kbps, owner)
                tasks[id] = tasks.getValue(id).copy(bytes = bytes, total = total)
            }
            val bytes = tasks.values.sumOf { it.bytes }
            val unknown = tasks.values.count { it.estimate == null }
            val estimate = tasks.values.sumOf { maxOf(it.bytes, it.estimate ?: 0) }
            val stored = tasks.values.count { it.phase == KeepPhase.Stored }
            val failed = tasks.values.count { it.failed }
            if (status != KeepStatus.Saving) samples.clear()
            samples.addLast(now to bytes)
            while (now - samples.first().first > 30_000) samples.removeFirst()
            val (start, before) = samples.first()
            val eta = if (unknown == 0 && bytes > before && now > start)
                ((estimate - bytes).toDouble() * (now - start) / (bytes - before) / 1000).toLong() else null
            val groups = lists.map { list ->
                val ready = list.ids.count { tasks[it]?.phase == KeepPhase.Stored }
                val bad = list.ids.count { tasks[it]?.failed == true }
                val phase = when {
                    ready == list.ids.size -> KeepStatus.Complete
                    ready + bad == list.ids.size -> KeepStatus.Failed
                    else -> status
                }
                KeepListState(list, ready, bad, phase, list.ids.count { id -> tasks[id]?.let { it.phase == KeepPhase.Stored || it.fallback } == true })
            }
            val shortage = if (short.isEmpty()) 0L else maxOf(short.values.max(), short.keys.sumOf {
                val task = tasks.getValue(it)
                task.total - task.bytes
            } - CarStore.available())
            return KeepProgress(owner, status, groups, tasks.toMap(), stored, failed, bytes, estimate, eta, short.size, shortage, unknown)
        }
    }

    /** 绑定在车机播放服务上，前台服务单独授予下载许可。掉线时保留任务，等待已核验的线路。 */
    suspend fun monitor(context: Context, service: suspend (Boolean, Boolean) -> Unit) = withContext(Dispatchers.IO) {
        var last = -1_000L
        var batch: Batch? = null
        var published: Batch? = null
        var attempted: NasConnection? = null
        var attemptedVersion = -1L
        val gate = RefreshGate()
        try {
            while (isActive && CarMode.on.value) {
                val nas = NasPlayback.connection
                val version = revision.get()
                val status = try {
                    // 读名单或写进度失败也记下本次尝试，等用户重试或切换连接。
                    if (attempted !== nas || attemptedVersion != version) {
                        attempted = nas
                        attemptedVersion = version
                        if (batch != null && batch.nas.link.server.pin != nas?.link?.server?.pin) confirmed = null
                        batch?.stop()
                        batch = null
                        if (nas != null) {
                            CarStore.open(context, nas.link)
                            if (CarLibrary.trusted && CarMode.on.value) batch = Batch(nas, version, context)
                        }
                    }
                    batch?.step(this, gate) ?: if (nas == null) KeepStatus.Offline else KeepStatus.StorageError
                } catch (_: SQLiteException) {
                    batch?.stop()
                    batch = null
                    KeepStatus.StorageError
                }
                val now = SystemClock.elapsedRealtime()
                val needsService = batch != null && (status == KeepStatus.Saving || status == KeepStatus.Offline)
                // 断网时仍需原有线路探测来恢复下载。等确认、退避和空间不足都不探测。
                waitingForNetwork = needsService && foreground && status == KeepStatus.Offline
                val active = batch?.active == true
                if (active != downloading || now - last >= 1000 || !needsService || !foreground) {
                    downloading = active
                    service(needsService, active)
                }
                if (now - last >= 1000) {
                    if (batch !== published || batch?.listsChanged == true || status != shown.value.status || status == KeepStatus.Saving) {
                        shown.value = batch?.snapshot(status, now) ?: KeepProgress(status = status)
                        published = batch
                    }
                    last = now
                }
                withTimeoutOrNull((last + 1000 - now).coerceAtLeast(1)) { bell.receive() }
            }
        } finally {
            batch?.stop()
            confirmed = null
            rejected = null
            downloading = false
            waitingForNetwork = false
            yielding = false
            shown.value = KeepProgress()
        }
    }
}
