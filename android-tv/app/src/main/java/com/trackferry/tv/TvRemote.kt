package com.trackferry.tv

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal const val MAX_QUEUE = ListRules.MAX_QUEUE
private fun String.refKey() = toLongOrNull()?.let { JSONObject().put("id", it) } ?: JSONObject().put("online", this)
internal val MediaItem.identity: String? get() = mediaRef(mediaId)
/** 媒体编号「nas/曲目或在线 key/随机串」里的那首歌；按歌名记下的 key 里可能带斜杠，所以从两头切。 */
internal fun mediaRef(mediaId: String?): String? = mediaId?.takeIf { it.startsWith("nas/") }?.removePrefix("nas/")?.substringBeforeLast('/')?.takeIf { it.isNotEmpty() }

/** 与 [MediaItem.identity] 对得上的编号：在线歌是它的 key，曲库歌是数字编号。 */
internal val NasTrack.identity: String get() = online.ifBlank { id.toString() }

internal fun NasTrack.mediaItem(withUri: Boolean): MediaItem {
    val key = identity
    val media = MediaItem.Builder().setMediaId("nas/$key/${UUID.randomUUID()}")
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist).setAlbumTitle(album)
            .setExtras(Bundle().apply {
                putString("cover", cover)
                // 播放页照这些显示来源、收藏在线歌和转存到曲库
                if (source.isNotBlank()) putString("source", source)
                if (origin.isNotBlank()) putString("origin", origin)
                if (byName) putBoolean("by_name", true)
            }).build())
    if (withUri) media.setUri(mediaUri(key, title, artist))
    return media.build()
}

internal fun mediaUri(ref: String, title: String, artist: String): Uri = Uri.parse(MEDIA_ORIGIN).buildUpon().apply {
    if (ref.toLongOrNull() != null) {
        appendQueryParameter("track", ref)
        // 为当前播放条目固定码率，防止中途换网或改音质后 Range 请求跨原文件/转码文件错位（#16）
        val lockedKbps = NasPlayback.connection?.link?.kbpsNow() ?: 0
        appendQueryParameter("kbps", lockedKbps.toString())
        // 本机区分队列里重复的同一首。NasConnection.audio 只转发曲目和码率。
        if (CarMode.on.value) appendQueryParameter("entry", UUID.randomUUID().toString())
    } else {
        appendQueryParameter("online", ref)
        appendQueryParameter("title", title)
        appendQueryParameter("artist", artist)
    }
}.build()

/** 当前这首前后各一段；里面有歌的音质过时了才要换。当前这首不动，免得中途换文件。 */
internal fun staleRanges(count: Int, on: Int, stale: (Int) -> Boolean): List<IntRange> =
    listOf(0 until on.coerceAtMost(count), on + 1 until count).filter { part -> part.any(stale) }

/** 改了音质或换了线路后，队列里除当前这首以外的歌按现在的音质取。 */
internal fun Player.refreshRates() {
    val now = (NasPlayback.connection ?: return).link.kbpsNow().toString()
    fun stale(item: MediaItem) = item.identity?.toLongOrNull() != null &&
        item.localConfiguration?.uri?.getQueryParameter("kbps")?.let { it != now } == true
    for (part in staleRanges(mediaItemCount, currentMediaItemIndex) { stale(getMediaItemAt(it)) }) {
        replaceMediaItems(part.first, part.last + 1, part.map { i ->
            val item = getMediaItemAt(i)
            if (stale(item)) item.buildUpon().setUri(mediaUri(item.identity!!, "", "")).build() else item
        })
    }
}

internal fun Player.modeName() = if (repeatMode == Player.REPEAT_MODE_ONE) "one" else if (shuffleModeEnabled) "shuffle" else if (repeatMode == Player.REPEAT_MODE_OFF) "order" else "loop"
private val modes = listOf("loop", "one", "shuffle", "order")

/** Changes the play mode; shuffle reorders the list for real (TvOrder). */
internal fun Player.setMode(name: String) {
    if (name in modes) TvOrder.changed(this, name)
}

/** A new list was just put on in this mode; arranged: it is already in playing order. */
internal fun Player.startMode(name: String, arranged: Boolean = false) =
    TvOrder.started(this, name.takeIf { it in modes } ?: "loop", arranged)

private fun PlaybackException?.networkFailure() = this != null && (errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
    errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT || errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun PlaybackException?.carNetworkFailure(): Boolean {
    if (this == null) return false
    val response = generateSequence(cause) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
    return if (response != null) temporaryStatus(response.responseCode) else networkFailure()
}

/** Owns the local snapshot and the remote command channel of the same ExoPlayer. */
internal class TvRemote(
    private val context: Context,
    private var player: ExoPlayer,
    private val scope: CoroutineScope,
    private val onContinuation: (Boolean) -> Unit,
) : Player.Listener {
    private val disk = context.getSharedPreferences("tv_playback", Context.MODE_PRIVATE)
    // SharedPreferences 每次会重写整份文件。三秒一次的小快照和含完整队列的电视存档分开。
    private val progress by lazy { context.getSharedPreferences("car_progress", Context.MODE_PRIVATE) }
    private var ticker: Job? = null
    private var link: NasConnection? = null
    private var epoch = UUID.randomUUID().toString()
    private var sequence = 0L
    private var revision = UUID.randomUUID().toString()
    private var sentRevision = ""
    private var keys = emptyList<String>()
    private var queue = JSONArray()
    private var handled = ""
    private var receipt: JSONObject? = null
    private var pending: Waiting? = null
    private var awaitingLoadReceipt: Waiting? = null
    private var previousWrite = 0L
    private var writtenQueue = ""
    private var loop: Job? = null
    private var reconnect: Job? = null
    private var failures = 0
    private var goesOn = false
    private var queueName = ""
    private var playlistId = ""
    private var playlistSession = 0L

    fun setContinuation(automatic: Boolean, name: String = "", playlist: String = "", session: Long = 0) {
        goesOn = automatic
        queueName = name
        playlistId = playlist
        playlistSession = session
        onContinuation(automatic)
    }
    private var carRetries = 0
    private var ended = false
    private var retries = 0
    private var retryAt = 0L

    private data class Waiting(val id: String, val entry: String, val action: String, val until: Long, val position: Long, var firstPosition: Long? = null)

    fun begin() {
        player.volume = disk.getFloat("volume", 1f)
        player.addListener(this)
        ticker = scope.launch {
            var drove = false
            CarMode.on.collectLatest { on ->
                if (!on) {
                    if (drove) {
                        retryAt = 0
                        retries = 0
                        save(true)
                        link?.let { progress.edit().remove(it.link.server.pin).apply() }
                    }
                    return@collectLatest
                }
                carRetries = 0
                drove = true
                writtenQueue = ""
                save(true)
                while (true) {
                    delay(3_000)
                    if (player.isPlaying) save(true)
                }
            }
        }
        loop = scope.launch {
            while (true) {
                val nas = NasPlayback.connection
                if (nas !== link) bind(nas)
                val probe = CarMode.on.value && player.playWhenReady && player.playerError.carNetworkFailure()
                val keeping = CarMode.on.value && CarKeeper.downloading
                val reconnect = CarMode.on.value && CarKeeper.waitingForNetwork
                if (nas != null && CarMode.on.value && CarKeeper.rejected === nas) {
                    handleRejection(nas, true)
                } else if (nas != null && (NasPlayback.visible || keeping || reconnect || probe || player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playerError == null)) {
                    report(nas)
                }
                if (!CarMode.on.value) save(false)
                // 车机连不上时隔久一点再试，网络一来马上试；电视照旧
                if (CarMode.on.value && failures > 0) CarNet.rest(retryDelay(failures))
                else if (CarMode.on.value && probe && !NasPlayback.visible && player.playerError != null)
                    CarNet.rest((retryAt - SystemClock.elapsedRealtime()).coerceAtLeast(550))
                else delay(if (pending != null) 230L else if (NasPlayback.visible || player.isPlaying) 550L else 850L)
            }
        }
    }

    fun replacePlayer(next: ExoPlayer) {
        player.removeListener(this)
        player = next
        player.addListener(this)
    }

    /** 在发布新连接之前清掉旧条目，避免用新服务器解析旧编号。快照仍按各自的公钥保存。 */
    fun switchServer() {
        save(true)
        link = null
        reconnect?.cancel()
        setContinuation(false)
        player.pause()
        player.stop()
        player.clearMediaItems()
        NasPlayback.remoteSelection.value = null
        if (CarMode.on.value) CarNet.knock()
    }

    fun close() {
        save(true)
        ticker?.cancel()
        loop?.cancel()
        reconnect?.cancel()
        player.removeListener(this)
    }

    private fun bind(nas: NasConnection?) {
        val old = link
        link = nas
        if (old?.link?.server?.pin == nas?.link?.server?.pin && old?.link?.token == nas?.link?.token) return
        epoch = UUID.randomUUID().toString(); sequence = 0; sentRevision = ""; writtenQueue = ""; handled = ""; receipt = null; pending = null
        awaitingLoadReceipt = null
        reconnect?.cancel(); failures = if (CarMode.on.value && CarNet.offline.value) 2 else 0
        if (nas == null) return
        if (player.mediaItemCount == 0) restore(nas)
    }

    // ENDED 后紧接 stop 时，合并的 onEvents 可能只能看到 IDLE。断网等待也会进入 IDLE。
    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState != Player.STATE_IDLE) ended = playbackState == Player.STATE_ENDED
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        ended = player.playbackState == Player.STATE_ENDED
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (CarMode.on.value) {
            // prepare 只表示又开始取流，真正播起来才算恢复。
            if (player.isPlaying || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) carRetries = 0
            if (events.contains(Player.EVENT_PLAYER_ERROR) && player.playerError.carNetworkFailure()) {
                retryAt = SystemClock.elapsedRealtime() + retryDelay(++carRetries)
                CarNet.knock()
            }
        }
        if (events.contains(Player.EVENT_VOLUME_CHANGED)) disk.edit().putFloat("volume", player.volume).apply()
        if (events.contains(Player.EVENT_TIMELINE_CHANGED)) {
            val entries = List(player.mediaItemCount, player::getMediaItemAt)
            val ids = entries.map { it.mediaId }
            if (ids != keys) {
                keys = ids
                revision = UUID.randomUUID().toString()
                queue = JSONArray(entries.map { it.reference(false) ?: JSONObject() })
            }
        }
        if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) || events.contains(Player.EVENT_POSITION_DISCONTINUITY) ||
            events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) || events.contains(Player.EVENT_TIMELINE_CHANGED) ||
            events.contains(Player.EVENT_REPEAT_MODE_CHANGED) || events.contains(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED) ||
            CarMode.on.value && events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) save(true)
    }

    private fun MediaItem.reference(details: Boolean): JSONObject? {
        val ref = identity ?: return null
        val out = ref.refKey()
        if (details || ref.toLongOrNull() == null) out.put("title", mediaMetadata.title?.toString().orEmpty().take(100))
            .put("artist", mediaMetadata.artist?.toString().orEmpty().take(100))
        return out
    }

    private fun snapshot(include: Boolean): JSONObject {
        val current = player.currentMediaItem
        val isDemo = current != null && current.identity == null
        val count = if (isDemo) 0 else player.mediaItemCount
        val phase = when {
            count == 0 -> "idle"
            player.playerError != null -> "error"
            player.isPlaying -> "playing"
            player.playbackState == Player.STATE_BUFFERING -> "buffering"
            player.playbackState == Player.STATE_ENDED -> "ended"
            else -> "paused"
        }
        val out = JSONObject().put("revision", revision).put("entry", current?.takeUnless { isDemo }?.mediaId.orEmpty())
            .put("current", current?.reference(true) ?: JSONObject())
            .put("index", if (count == 0) 0 else player.currentMediaItemIndex).put("count", count)
            .put("position_ms", if (count == 0) 0 else player.currentPosition.coerceAtLeast(0))
            .put("duration_ms", if (count == 0) 0 else player.duration.coerceAtLeast(0))
            .put("phase", phase).put("mode", player.modeName()).put("seekable", !isDemo && player.isCurrentMediaItemSeekable)
            .put("drift", goesOn).put("list", queueName).put("playlist_id", playlistId).put("session_ms", playlistSession)
            .put("volume", (player.volume * 100).toInt())
        if (include) out.put("queue", if (isDemo) JSONArray() else queue)
        return out
    }

    private fun save(force: Boolean) {
        val nas = link ?: return
        val current = player.currentMediaItem ?: return
        if (current.identity == null) return
        val now = SystemClock.elapsedRealtime()
        if (!force && (!player.isPlaying || now - previousWrite < 5_000)) return
        val state = snapshot(false)
        if (state.optInt("count") !in 1..MAX_QUEUE) return
        previousWrite = now
        val key = nas.link.server.pin
        if (CarMode.on.value) {
            // 断网等待时 stop 会进入 IDLE，播放意愿仍在。播完和解码错误不自动重放。
            state.put("car_playing", player.playWhenReady && !ended && player.playbackState != Player.STATE_ENDED &&
                (player.playerError == null || player.playerError.carNetworkFailure()))
            progress.edit().putString(key, state.toString()).apply()
            if (writtenQueue == revision) return
        }
        val edit = disk.edit().putString(key, state.toString())
        if (writtenQueue != revision) {
            writtenQueue = revision
            edit.putString("$key:queue", queue.toString())
            if (CarMode.on.value) {
                val songs = List(player.mediaItemCount, player::getMediaItemAt).mapNotNull { it.song() }
                scope.launch(Dispatchers.IO) { CarStore.open(context); CarStore.keepQueue(songs, nas.link) }
            }
        }
        edit.apply()
    }

    private fun restore(nas: NasConnection) {
        val pin = nas.link.server.pin
        val saved = runCatching { JSONObject(disk.getString(pin, null) ?: return) }.getOrNull() ?: return
        val recent = if (CarMode.on.value) progress.getString(pin, null)?.let { orNull { JSONObject(it) } } else null
        val data = recent?.takeIf { it.optString("revision") == saved.optString("revision") } ?: saved
        val resume = data.optBoolean("car_playing", data === recent && data.optString("phase") == "playing")
        val refs = disk.getString("${nas.link.server.pin}:queue", null)?.let { runCatching { JSONArray(it) }.getOrNull() }
            ?: data.optJSONArray("queue") ?: return
        if (refs.length() !in 1..MAX_QUEUE) return
        // 空队列还不会出声。先设置意愿，这样解析期间的暂停（包括媒体键）就不会被回填覆盖。
        val resuming = CarMode.on.value && resume
        if (CarMode.on.value) player.playWhenReady = resume
        scope.launch {
            try {
                val items = withContext(Dispatchers.IO) { if (CarMode.on.value) resolveInCar(nas, refs) else nas.resolve(refs) }
                val car = CarMode.on.value
                val media = if (car) withContext(Dispatchers.Default) { items.map { it.mediaItem(true) } } else items.map { it.mediaItem(true) }
                // 本机恢复过程中，同一份配对可能已切到另一条核验通过的线路。
                if (link !== nas && !(car && link?.link?.server?.pin == pin && link?.link?.token == nas.link.token) ||
                    player.mediaItemCount != 0 || media.isEmpty()) return@launch
                player.setMediaItems(media, data.optInt("index").coerceIn(media.indices), data.optLong("position_ms").coerceAtLeast(0))
                player.startMode(data.optString("mode"), arranged = true)
                setContinuation(data.optBoolean("drift", false), data.optString("list"), data.optString("playlist_id"), data.optLong("session_ms"))
                if (!CarMode.on.value || !CarNet.offline.value || player.playWhenReady ||
                    CarStore.playable(player.currentMediaItem?.localConfiguration?.uri)) player.prepare()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* A failed restore must leave the new playback queue alone. */ }
            finally {
                if (resuming && link === nas && player.mediaItemCount == 0) player.pause()
            }
        }
    }

    /** 没网时用本机留着的歌名接着上次的列表；配对被拒照样往外抛。 */
    private fun resolveInCar(nas: NasConnection, refs: JSONArray): List<NasTrack> {
        CarStore.open(context)
        if (CarNet.offline.value || CarStore.hasStored(nas.link)) return CarStore.queue(refs)
        return try { nas.resolve(refs) } catch (e: Exception) {
            if (e !is org.json.JSONException && (e !is java.io.IOException || linkState(e) != LinkState.Lost)) throw e
            if (NasPlayback.connection === nas && CarMode.on.value) CarNet.lost()
            CarStore.queue(refs)
        }
    }

    private suspend fun report(nas: NasConnection) {
        checkPending()
        val reportingInCar = CarMode.on.value
        val atRevision = revision
        val h = JSONObject().put("epoch",epoch).put("sequence",++sequence)
            .put("playback",snapshot(sentRevision != atRevision))
        receipt?.let { h.put("result", it) }
        try {
            val update = withContext(Dispatchers.IO) { nas.sync(h) }
            if (NasPlayback.connection !== nas) return
            val reconnecting = failures > 0
            failures = 0
            if (CarMode.on.value) CarNet.back()
            awaitingLoadReceipt?.let { load ->
                if (!update.optBoolean("result_accepted", true)) pauseLoad(load)
                awaitingLoadReceipt = null
            }
            receipt = null
            sentRevision = if (update.optBoolean("need_queue")) "" else atRevision
            val cmd = update.optJSONObject("command")
            if (cmd != null && cmd.optString("id") != handled) perform(nas, cmd)
            else if (pending != null && cmd == null) cancelPending()
            if (CarMode.on.value) {
                if (player.playWhenReady && player.playerError.carNetworkFailure() && pending == null &&
                    (reconnecting || SystemClock.elapsedRealtime() >= retryAt)) player.prepare()
            } else recoverPlayback()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (NasPlayback.connection?.link?.server?.pin?.let { it != nas.link.server.pin } == true) return
            if (e is TvHttpError && e.status == 401) {
                handleRejection(nas, reportingInCar)
            } else {
                reportFailed(nas)
                if (CarMode.on.value && failures >= 3 && linkState(e) == LinkState.Lost) CarNet.lost()
            }
        }
    }

    private suspend fun handleRejection(nas: NasConnection, reportingInCar: Boolean) {
        try {
            if (reportingInCar && !CarMode.on.value) return
            if (CarMode.on.value) {
                if (NasPlayback.connection !== nas) return
                nas.link.server.verifyBeforeUse = true
                val verified = withContext(Dispatchers.IO) {
                    try { nas.verifyServer(); true }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { false }
                }
                // 同一服务器也可能换了线路或重新配对。只处理发出上报的那份连接。
                if (!CarMode.on.value || NasPlayback.connection !== nas) return
                if (!verified) {
                    CarNet.lost()
                    reportFailed(nas)
                    return
                }
            }
            NasPlayback.revoked.value = true
            NasPlayback.connection = null
            if (CarMode.on.value) player.pause()
            player.stop(); player.clearMediaItems()
            if (CarMode.on.value) CarStore.stopAhead?.invoke()
            if (CarMode.on.value) withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                TvCredentials(context).clearNow()
                CarStore.open(context)
                CarStore.wipe()
            }
        } finally {
            if (reportingInCar) CarKeeper.checked(nas)
        }
    }

    private fun reportFailed(nas: NasConnection) {
        if (++failures >= 3 && reconnect?.isActive != true) reconnect = scope.launch { rediscover(nas) }
    }

    private fun recoverPlayback() {
        if (player.isPlaying) retries = 0
        val error = player.playerError ?: return
        if (pending != null || !player.playWhenReady || retries >= 2 || SystemClock.elapsedRealtime() < retryAt) return
        if (error.networkFailure()) {
            retries++
            retryAt = SystemClock.elapsedRealtime() + 2_000L * retries
            player.prepare()
        }
    }

    private suspend fun rediscover(nas: NasConnection) {
        // 1. 若保存了第二条线路（在家 ↔ 在外），优先尝试切换到另一条线路（局域网核对指纹，在外走系统证书 + id 校验）。
        nas.link.alternate?.let { alt ->
            try {
                val switched = withContext(Dispatchers.IO) { TvClient.probe(alt.address, nas.link.server.pin, alt.web) }
                if (NasPlayback.connection !== nas) return
                val renewed = nas.link.copy(server = switched, alternate = nas.link.server)
                withContext(Dispatchers.IO) { TvCredentials(context).save(renewed) }
                if (CarMode.on.value && NasPlayback.connection !== nas) return
                val current = NasConnection(renewed)
                NasPlayback.connection = current
                NasPlayback.relocated.value = current
                if (player.playerError != null && (!CarMode.on.value || player.playWhenReady && player.playerError.carNetworkFailure())) player.prepare()
                return
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 备选线路暂不可达，继续尝试局域网 mDNS 找回换 IP 的服务器
            }
        }
        if (nas.link.server.web) return
        try {
            val target = withTimeoutOrNull(8_000) {
                discover(context).first { scan -> scan.servers.any { it.pin == nas.link.server.pin && it.address != nas.link.server.address } }
                    .servers.first { it.pin == nas.link.server.pin && it.address != nas.link.server.address }
            } ?: return
            val server = withContext(Dispatchers.IO) { TvClient.probe(target.address, nas.link.server.pin) }
            if (NasPlayback.connection !== nas) return
            val renewed = nas.link.copy(server = server)
            withContext(Dispatchers.IO) { TvCredentials(context).save(renewed) }
            if (CarMode.on.value && NasPlayback.connection !== nas) return
            val current = NasConnection(renewed)
            NasPlayback.connection = current
            NasPlayback.relocated.value = current
            if (player.playerError != null && (!CarMode.on.value || player.playWhenReady && player.playerError.carNetworkFailure())) player.prepare()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Try again after a failed report. */ }
    }

    private fun reply(id: String, success: Boolean, message: String = "") {
        receipt = JSONObject().put("id",id).put("state", if (success) "done" else "failed").put("message",message)
        pending = null
    }

    private fun cancelPending() {
        val waiting = pending ?: return
        pauseLoad(waiting)
        pending = null
    }

    private fun pauseLoad(waiting: Waiting) {
        if (waiting.action == "load" && player.currentMediaItem?.mediaId == waiting.entry) player.pause()
    }

    private fun checkPending() {
        val active = pending ?: return
        val phase = player.playbackState
        if (player.playerError != null) { cancelPending(); reply(active.id,false,"电视没能加载这首歌"); return }
        if (player.currentMediaItem?.mediaId != active.entry) { reply(active.id,false,"电视已切到另一首歌"); return }
        val timedOut = SystemClock.elapsedRealtime() >= active.until
        val done = when (active.action) {
            "seek" -> phase == Player.STATE_READY && kotlin.math.abs(player.currentPosition - active.position) <= 2100
            "load" -> {
                val position = player.currentPosition
                val first = active.firstPosition
                if (!player.isPlaying) active.firstPosition = null
                else if (first == null && kotlin.math.abs(position - active.position) <= 2500) active.firstPosition = position
                player.isPlaying && first != null && position > first
            }
            else -> player.isPlaying
        }
        if (timedOut) { cancelPending(); reply(active.id,false,"电视没有确认播放或定位") }
        else if (done) {
            if (active.action == "load") awaitingLoadReceipt = active
            reply(active.id,true)
        }
    }

    private suspend fun perform(nas: NasConnection, cmd: JSONObject) {
        val id = cmd.getString("id")
        val action = cmd.getString("action")
        handled = id
        cancelPending()
        val source = player.currentMediaItem?.mediaId.orEmpty()
        val expected = cmd.optString("entry")
        val requestedRevision = cmd.optString("revision")
        if ((expected.isNotEmpty() && expected != source) || (requestedRevision.isNotEmpty() && requestedRevision != revision)) {
            reply(id,false,"电视播放内容已变化"); return
        }
        val pos = cmd.optLong("position_ms")
        val index = cmd.optInt("index")
        try {
            when (action) {
                "load", "insert" -> {
                    val before = revision
                    val tracks = withContext(Dispatchers.IO) {
                        val found = nas.resolve(cmd.getJSONArray("items"))
                        if (!nas.pending(id)) return@withContext emptyList()
                        found
                    }
                    if (tracks.isEmpty()) return
                    if (NasPlayback.connection !== nas || revision != before || player.currentMediaItem?.mediaId.orEmpty() != source) {
                        reply(id,false,"电视播放内容已变化"); return
                    }
                    val media = tracks.map { it.mediaItem(true) }
                    if (action == "insert" && player.currentMediaItem?.identity != null) {
                        val at = if (cmd.optString("queue_mode") == "next") player.currentMediaItemIndex+1 else player.mediaItemCount
                        if (player.mediaItemCount >= MAX_QUEUE) { reply(id,false,"播放队列已满"); return }
                        player.addMediaItems(at, media.take(MAX_QUEUE - player.mediaItemCount)); reply(id,true); return
                    }
                    val start = if (action == "insert") 0 else index.coerceIn(0, media.lastIndex)
                    player.setMediaItems(media,start,pos)
                    player.startMode(cmd.optString("mode"))
                    setContinuation(cmd.optBoolean("drift", false), cmd.optString("list"), cmd.optString("playlist_id"), cmd.optLong("session_ms"))
                    player.prepare(); player.play()
                    NasPlayback.remoteSelection.value = media[start].mediaId
                    pending = Waiting(id,media[start].mediaId,"load",SystemClock.elapsedRealtime()+17_000,pos)
                }
                "play" -> {
                    if (player.mediaItemCount == 0) { reply(id,false,"电视没有待播曲目"); return }
                    if (player.playbackState == Player.STATE_IDLE) player.prepare()
                    if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition(0)
                    player.play()
                    pending = Waiting(id,player.currentMediaItem?.mediaId.orEmpty(), action,SystemClock.elapsedRealtime()+17_000,0)
                }
                "pause" -> { player.pause(); NasPlayback.pauseMv?.invoke(); reply(id,true) }
                "stop" -> { player.pause(); player.seekToDefaultPosition(); NasPlayback.pauseMv?.invoke(); reply(id,true) }
                "next" -> { if (!player.hasNextMediaItem()) { reply(id,false,"没有下一首"); return }; TvOrder.next(player); reply(id,true) }
                "previous" -> { player.seekToPrevious(); reply(id,true) }
                "jump" -> {
                    if (index !in 0 until player.mediaItemCount) { reply(id,false,"曲目不在队列里"); return }
                    player.seekToDefaultPosition(index); player.play(); reply(id,true)
                }
                "remove" -> {
                    if (index !in 0 until player.mediaItemCount || player.currentMediaItemIndex == index) {
                        reply(id,false,"不能移除当前曲目"); return
                    }
                    player.removeMediaItem(index); reply(id,true)
                }
                "mode" -> { player.setMode(cmd.optString("mode")); reply(id,true) }
                "volume" -> {
                    player.volume = cmd.optInt("volume").coerceIn(0,100) / 100f
                    reply(id,true)
                }
                "seek" -> {
                    if (!player.isCurrentMediaItemSeekable) { reply(id,false,"这首歌不能定位"); return }
                    val target = if (player.duration > 0) pos.coerceAtMost((player.duration-50).coerceAtLeast(0)) else pos
                    player.seekTo(target)
                    pending = Waiting(id,source,action,SystemClock.elapsedRealtime()+12_000,target)
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { reply(id,false,"电视没有完成这次操作") }
    }
}
