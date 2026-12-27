package com.trackferry.nativeapp.player

import com.trackferry.nativeapp.core.ListRules
import com.trackferry.nativeapp.model.ClientMeInfo
import com.trackferry.nativeapp.model.PlayMode
import com.trackferry.nativeapp.model.PlaybackSnapshot
import com.trackferry.nativeapp.model.QualityTier
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.network.ClientApiService
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.completeWith
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class HeardTrack(val track: Track, val time: Long)

/** 被新列表换下来、还能放回的一张。[track] 是停在的那首。 */
internal data class KeptList(val id: String, val list: String, val track: Track, val index: Int, val total: Int,
    val positionMs: Long, val mode: PlayMode, val playlist: String?, val time: Long)

internal class ListeningArchive(root: File, server: String, user: Long) {
    private val directory = File(root, "listen/" + MessageDigest.getInstance("SHA-256")
        .digest("$server:$user".toByteArray()).joinToString("") { "%02x".format(it) })
    private val position = File(directory, "position.json")
    private val history = File(directory, "history.json")
    private val shelf = File(directory, "kept.json")
    private var base = ""
    var kept: List<KeptList> = emptyList()
        private set
    private var lastQueue: List<Track>? = null
    private var revision = ""
    private var lastHistory: List<HeardTrack>? = null

    data class Snapshot(val queue: List<Track>, val index: Int, val positionMs: Long, val mode: PlayMode,
        val quality: QualityTier, val playlist: String?, val recent: List<HeardTrack>,
        val originalRanks: List<Int> = emptyList())

    private fun encode(track: Track): JSONObject {
        require(isPersistable(track))
        val cover = track.coverUrl?.substringAfter("/api/client/v1/cover/", "")?.substringBefore('?')
            ?.takeUnless { it.isBlank() || it.contains("://") || it.contains("..") }
        val fmt = track.qualityLabel.substringBefore(" · ").trim()
        return JSONObject().put("id", track.id).put("title", track.title).put("artist", track.artist)
            .put("album", track.album).put("album_id", track.albumId).put("duration_ms", track.durationMs)
            .put("source", track.sourceKey).put("origin", track.origin).put("cover", cover)
            .put("format", fmt).put("sample_rate", track.sampleRateHz).put("bits", track.bitDepth)
            .put("is_favorite", track.isFavorite)
    }

    private fun write(target: File, content: String) {
        directory.mkdirs()
        val temporary = File(directory, "${target.name}.new")
        temporary.writeText(content)
        Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    fun save(state: PlaybackSnapshot, positionMs: Long, playlist: String?, recent: List<HeardTrack>) {
        if (lastHistory !== recent) {
            val items = JSONArray()
            recent.forEach { items.put(encode(it.track).put("time", it.time)) }
            write(history, items.toString())
            lastHistory = recent
        }
        val current = state.currentTrack
        if (current == null || state.queue.isEmpty() || !isPersistable(current)) {
            position.delete()
            if (revision.isNotEmpty()) File(directory, "$revision.json").delete()
            lastQueue = null
            revision = ""
            return
        }
        // 队列没变时只写进度。序号跟歌曲一起写一次，旧版会忽略这个可选字段。
        val next = if (state.queue === lastQueue) revision else UUID.randomUUID().toString()
        var saveIdx = state.currentIndex
        var whole = true
        if (next != revision) {
            val (index, count) = writeQueue(next, state)
            saveIdx = index
            whole = count == state.queue.size
        }
        write(position, JSONObject().put("schema_version", 1).put("revision", next)
            .put("id", current.id).put("index", saveIdx).put("position_ms", positionMs.coerceAtLeast(0L))
            .put("mode", state.playMode.name).put("quality", state.qualityTier.name).put("playlist", playlist).toString())
        if (revision.isNotEmpty() && next != revision) File(directory, "$revision.json").delete()
        lastQueue = if (whole) state.queue else null
        revision = next
    }

    /** 写下一整份列表，返回当前这首在里面的位置和写了几首。 */
    private fun writeQueue(name: String, state: PlaybackSnapshot): Pair<Int, Int> {
        // 按下标过滤和截取，重复的歌曲也能保留选中的那一条。
        val filtered = if (state.queue.all(::isPersistable)) null
            else state.queue.indices.filter { isPersistable(state.queue[it]) }
        val size = filtered?.size ?: state.queue.size
        val rawIdx = filtered?.indexOf(state.currentIndex) ?: state.currentIndex
        val start = (rawIdx - 30).coerceIn(0, (size - ListRules.MAX_QUEUE).coerceAtLeast(0))
        val tracks = JSONArray()
        val ranks = if (state.originalRanks.isEmpty()) null else JSONArray()
        for (at in start until minOf(size, start + ListRules.MAX_QUEUE)) {
            val i = filtered?.get(at) ?: at
            tracks.put(encode(state.queue[i]))
            ranks?.put(state.originalRanks[i])
        }
        // 旧版要求顶层是歌曲数组。借首条存整列序号，免得每首重复写字段名。
        if (ranks != null) tracks.getJSONObject(0).put("ranks", ranks)
        write(File(directory, "$name.json"), tracks.toString())
        return rawIdx - start to tracks.length()
    }

    /**
     * 换下一张列表，新的排最前，最多留 [room] 张。[next] 是换上来的，还是同样这些歌就不留旧的。
     * [without] 是刚放回去的那张。歌只在这里写一次。
     */
    fun shelve(id: String, old: PlaybackSnapshot?, playlist: String?, name: String, room: Int, next: List<Track>?, without: String?) {
        val lists = kept.filterTo(mutableListOf()) { it.id != without }
        val track = old?.currentTrack
        if (track != null && worthKeeping(old, playlist, next)) {
            val (index, total) = writeQueue("kept-$id", old)
            val album = track.album.takeIf { total > 1 && old.queue.all { it.album == track.album } }.orEmpty()
            lists.add(0, KeptList(id, name.ifBlank { album }, track, index, total, old.positionMs, old.playMode, playlist, System.currentTimeMillis()))
        }
        putKept(lists.take(room))
    }

    private fun putKept(lists: List<KeptList>) {
        if (lists.isEmpty()) shelf.delete() else write(shelf, JSONArray().apply {
            lists.forEach {
                put(JSONObject().put("id", it.id).put("list", it.list).put("track", encode(it.track)).put("index", it.index)
                    .put("total", it.total).put("position_ms", it.positionMs).put("mode", it.mode.name)
                    .put("playlist", it.playlist).put("time", it.time))
            }
        }.toString())
        kept = lists
        // 先写目录再删歌单，中途被杀也不会指向没有的文件；没删到的下次打开再清
        val names = lists.mapTo(HashSet()) { "kept-${it.id}.json" }
        directory.listFiles { file -> file.name.startsWith("kept-") && file.name !in names }?.forEach { it.delete() }
    }

    fun forgetKept() = putKept(emptyList())

    fun readKept(base: String) {
        this.base = base
        val saved = if (shelf.isFile) JSONArray(shelf.readText()) else JSONArray()
        val oldest = System.currentTimeMillis() - KEPT_FOR_MS
        putKept(List(saved.length()) { at ->
            val x = saved.getJSONObject(at)
            KeptList(UUID.fromString(x.getString("id")).toString(), x.optString("list"), decode(x.getJSONObject("track"), base), x.getInt("index"),
                x.getInt("total"), x.getLong("position_ms"), PlayMode.valueOf(x.getString("mode")),
                x.optString("playlist").ifBlank { null }, x.getLong("time"))
        }.filter { it.time >= oldest })
    }

    fun openKept(id: String): Snapshot {
        val x = checkNotNull(kept.firstOrNull { it.id == id }) { "这张列表已经不在了" }
        val (queue, ranks) = try {
            readQueue("kept-$id").also { check(it.first.getOrNull(x.index)?.id == x.track.id) }
        } catch (_: Exception) {
            runCatching { putKept(kept.filter { it.id != id }) } // 坏了的不再占位置
            error("这张列表读不出来了")
        }
        return Snapshot(queue, x.index, x.positionMs.coerceIn(0, x.track.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE),
            x.mode, QualityTier.Original, x.playlist, emptyList(), ranks)
    }

    private fun decode(value: JSONObject, base: String): Track {
        val id = value.getString("id")
        require(id.isNotBlank() && !id.contains("://") && !id.startsWith("remote-"))
        return ClientApiService.parseTrackObject(value, base, "", "original").copy(id = id, streamUrl = null)
    }

    private fun readQueue(name: String): Pair<List<Track>, List<Int>> {
        val tracks = JSONArray(File(directory, "$name.json").readText())
        require(tracks.length() in 1..ListRules.MAX_QUEUE)
        val queue = List(tracks.length()) { decode(tracks.getJSONObject(it), base) }
        val ranks = tracks.getJSONObject(0).optJSONArray("ranks")?.takeIf { it.length() == queue.size }
            ?.let { order -> List(queue.size) { order.optInt(it, -1) } }
            ?.takeIf { values -> values.all { it >= 0 } }.orEmpty()
        return queue to ranks
    }

    /** 只删存档里的播放队列，保留“最近听过”的历史。 */
    fun forgetQueue() {
        position.delete()
        if (revision.isNotEmpty()) File(directory, "$revision.json").delete()
        lastQueue = null
        revision = ""
    }

    fun read(base: String): Snapshot {
        this.base = base
        val recent = if (history.isFile) {
            val items = JSONArray(history.readText())
            List(minOf(items.length(), 200)) { index ->
                val item = items.getJSONObject(index)
                HeardTrack(decode(item, base), item.getLong("time"))
            }
        } else emptyList()
        lastHistory = recent
        val empty = Snapshot(emptyList(), 0, 0, PlayMode.Sequential, QualityTier.Original, null, recent)
        if (!position.isFile) return empty
        val saved = JSONObject(position.readText())
        if (saved.optInt("schema_version") != 1) return empty
        val key = UUID.fromString(saved.getString("revision")).toString()
        val (queue, ranks) = readQueue(key)
        val index = saved.getInt("index")
        require(queue.getOrNull(index)?.id == saved.getString("id"))
        revision = key
        lastQueue = queue
        return Snapshot(queue, index, saved.getLong("position_ms").coerceIn(0, queue[index].durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE),
            PlayMode.valueOf(saved.getString("mode")), QualityTier.valueOf(saved.getString("quality")),
            saved.optString("playlist").ifBlank { null }, recent, ranks)
    }

    companion object {
        private fun isPersistable(track: Track): Boolean =
            track.id.isNotBlank() && !track.id.contains("://") && !track.id.startsWith("remote-")

        /** 单独点的一首不留，换上来还是同样这些歌也不留。上万首时要比一会儿，别在主线程算。 */
        fun worthKeeping(old: PlaybackSnapshot, playlist: String?, next: List<Track>?): Boolean {
            if (old.currentTrack?.let(::isPersistable) != true || old.queue.size == 1 && playlist.isNullOrBlank()) return false
            return next == null || old.queue.size != next.size ||
                old.queue.mapTo(HashSet()) { it.id } != next.mapTo(HashSet()) { it.id }
        }
    }
}

private const val KEPT_FOR_MS = 30L * 24 * 60 * 60 * 1000 // 同服务端，30 天没用就不留了

internal class ListeningSession(private val root: File, private val controller: PlaybackController, private val scope: CoroutineScope) {
    private val store = controller.store
    private val io = Mutex()
    private var owner = ""
    private var localOnly = false
    private var archive: ListeningArchive? = null
    private val _recent = MutableStateFlow<List<HeardTrack>>(emptyList())
    val recent = _recent.asStateFlow()
    private val _kept = MutableStateFlow<List<KeptList>>(emptyList())
    /** 能放回的几张，最近换下的在前。 */
    val kept = _kept.asStateFlow()
    private val _until = MutableStateFlow(0L)
    val until = _until.asStateFlow()
    private var timer: Job? = null
    private var observer: Job? = null
    private var warned = false
    private var lastSave = 0L
    private var lastPlayed = -1L
    val active get() = archive != null && localOnly
    val partition get() = owner

    private class Write(val archive: ListeningArchive, val run: suspend (ListeningArchive) -> Unit)
    private val pending = Channel<Write>(Channel.UNLIMITED)

    init {
        scope.launch(Dispatchers.IO) {
            for (write in pending) {
                try {
                    io.withLock { write.run(write.archive) }
                } catch (error: Exception) {
                    withContext(Dispatchers.Main.immediate) { if (archive === write.archive) warn() }
                }
            }
        }
    }

    private fun warn() {
        if (!warned) store.setErrorMessage("本次播放进度可能无法保存")
        warned = true
    }

    suspend fun bind(me: ClientMeInfo, base: String, valid: () -> Boolean) {
        val key = if (me.serverId.isNotBlank() && me.userId > 0L) "${me.serverId}:${me.userId}" else ""
        if (owner == key && archive != null) {
            localOnly = me.isLocalPlayer
            if (!localOnly) sleep(0)
            return
        }
        detach()
        if (key.isBlank()) return
        owner = key
        localOnly = me.isLocalPlayer
        val file = ListeningArchive(root, me.serverId, me.userId)
        val restored = runCatching { withContext(Dispatchers.IO) {
            io.withLock {
                runCatching { file.readKept(base) } // 读不出来只是没有能放回的，不影响正在用的
                file.read(base)
            }
        } }
        if (!valid() || owner != key) return
        warned = false
        restored.onSuccess { saved ->
            _recent.value = saved.recent
            if (store.state.value.currentTrack == null && saved.queue.isNotEmpty()) {
                store.setQueue(saved.queue, saved.index, false, saved.originalRanks)
                store.setPlayMode(saved.mode)
                store.setQualityTier(saved.quality)
                store.reconcileClock(saved.positionMs, isPlaying = false)
                controller.restorePlaylist(saved.playlist)
            }
        }.onFailure { warn() }
        archive = file
        _kept.value = file.kept
        observer = scope.launch {
            var previous: PlaybackSnapshot? = null
            store.state.collect { state ->
                if (state.outputTargetId != "local") return@collect
                if (previous?.queue !== state.queue || previous?.currentIndex != state.currentIndex ||
                    previous?.isPlaying != state.isPlaying || previous?.playMode != state.playMode ||
                    previous?.qualityTier != state.qualityTier || previous?.pendingSeekTargetMs != state.pendingSeekTargetMs) save()
                previous = state
            }
        }
    }

    fun save(periodic: Boolean = false, afterSave: ((ListeningArchive) -> Unit)? = null) {
        val file = archive ?: return
        val state = store.state.value
        if (state.outputTargetId != "local" || state.isScrubbing) return
        val now = System.currentTimeMillis()
        if (periodic && now - lastSave < 5_000L) return
        lastSave = now
        val position = store.currentPositionMs()
        val playlist = controller.playlist
        val history = _recent.value
        pending.trySend(Write(file) {
            it.save(state, position, playlist, history)
            afterSave?.invoke(it)
        })
    }

    /** 看着音箱或电视时清掉本机存档里的播放列表；排在已有写盘之后，免得被旧写入盖回来。 */
    fun forgetQueue() {
        val file = archive ?: return
        pending.trySend(Write(file) { it.forgetQueue() })
    }

    private fun changeKept(change: (ListeningArchive) -> Unit) {
        val file = archive ?: return
        pending.trySend(Write(file) {
            change(it)
            showKept(it)
        })
    }

    /** 只投递不等：写盘不能占着锁等界面。 */
    private fun showKept(file: ListeningArchive) {
        val lists = file.kept
        scope.launch(Dispatchers.Main.immediate) { if (archive === file) _kept.value = lists }
    }

    /** 留下换下来的列表，只排队，不等写盘。返回它的编号；没登录或没有歌时是空的。 */
    fun shelve(old: PlaybackSnapshot?, playlist: String?, name: String, room: Int, next: List<Track>? = null, without: String? = null): String? {
        if (archive == null) return null
        val id = UUID.randomUUID().toString()
        val change: (ListeningArchive) -> Unit = { it.shelve(id, old, playlist, name, room, next, without) }
        // 放回时在同一次写盘中先存好当前列表。失败就保留原目录和文件。
        if (without == null) changeKept(change) else save { file ->
            change(file)
            showKept(file)
        }
        return id.takeIf { old?.currentTrack != null }
    }

    fun forgetKept() = changeKept(ListeningArchive::forgetKept)

    /** 排在已有写盘之后读，刚换下就点放回也读得到。 */
    suspend fun openKept(id: String): ListeningArchive.Snapshot {
        val file = checkNotNull(archive) { "这张列表已经不在了" }
        val answer = CompletableDeferred<ListeningArchive.Snapshot>()
        pending.trySend(Write(file) {
            answer.completeWith(runCatching { it.openKept(id) })
            showKept(it)
        })
        val saved = answer.await()
        check(archive === file) { "账号已切换" }
        return saved
    }

    fun detach() {
        save()
        observer?.cancel()
        sleep(0)
        owner = ""
        localOnly = false
        archive = null
        _recent.value = emptyList()
        _kept.value = emptyList()
        lastPlayed = -1
    }

    fun heard(track: Track, request: Long) {
        if (!active || request == lastPlayed || store.state.value.currentTrack?.id != track.id) return
        lastPlayed = request
        val previous = _recent.value
        _recent.value = (listOf(HeardTrack(track, System.currentTimeMillis())) +
            if (previous.firstOrNull()?.track?.id == track.id) previous.drop(1) else previous).take(200)
        save()
    }

    fun clearHistory() {
        _recent.value = emptyList()
        save()
    }

    fun sleep(minutes: Int) {
        timer?.cancel()
        _until.value = 0L
        if (!active || minutes !in listOf(15, 30, 45, 60)) return
        val end = System.currentTimeMillis() + minutes * 60_000L
        _until.value = end
        timer = scope.launch {
            delay((end - System.currentTimeMillis()).coerceAtLeast(0L))
            checkDeadline()
        }
    }

    fun checkDeadline(): Boolean {
        if (_until.value <= 0L || System.currentTimeMillis() < _until.value) return false
        _until.value = 0L
        controller.cancelPendingRecovery()
        if (active && store.state.value.let { it.outputTargetId == "local" && it.isPlaying }) controller.pauseFromSession()
        return true
    }
}
