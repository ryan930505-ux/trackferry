package com.trackferry.tv

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/* 车机的弱网和断网。只在车机模式打开时用。 */

/** 连不上服务器是哪一种：没网、配对被拒，还是服务器答了话但这件事没成。 */
internal enum class LinkState { Lost, Rejected, Answered }
internal fun linkState(e: Throwable): LinkState = when {
    e !is TvHttpError -> LinkState.Lost
    e.status == 401 -> LinkState.Rejected
    e.status in 502..504 -> LinkState.Lost // 反代还在，家里的服务器够不着
    else -> LinkState.Answered
}

/** 第几次重试前等多久：1、2、4、8、15、30 秒。 */
internal fun retryDelay(times: Int, longest: Long = 30_000): Long =
    minOf(longest, longArrayOf(1_000, 2_000, 4_000, 8_000, 15_000, 30_000)[(times - 1).coerceIn(0, 5)])

/** 信号差时低一档；原文件降到 320k，128k 不再降。 */
internal fun lowerRate(kbps: Int): Int = when (kbps) { 0 -> 320; 320 -> 192; else -> 128 }

/** 没网时跳到哪一首：先往 [step] 的方向找存过的，循环时绕回来找。没有就是 -1，停在原处等。 */
internal fun nextStored(count: Int, on: Int, step: Int, wrap: Boolean, stored: (Int) -> Boolean): Int {
    var i = on
    repeat(count - 1) {
        i += step
        if (i !in 0 until count) { if (!wrap) return -1; i = i.mod(count) }
        if (stored(i)) return i
    }
    return -1
}

/** 没网又放不出来时，等多久才跳：还没开始的马上跳，放到一半的多等一会儿，说不定就通了。 */
internal fun skipAfter(position: Long): Long = if (position < 1_000) 0 else 20_000

/** 信号好坏。卡过一次、连着两次太慢或一分钟内断两次算差；安稳两分钟又够快才算好。 */
internal class CarSignal {
    var weak = false
        private set
    private var badAt = 0L
    private var brokeAt = -1L
    private var slow = 0
    private var fast = 0

    @Synchronized fun bad(now: Long) { weak = true; badAt = now; slow = 0; fast = 0 }
    @Synchronized fun broke(now: Long) {
        if (brokeAt >= 0 && now - brokeAt < 60_000) bad(now)
        brokeAt = now
    }
    /** [speed] 是量到的千比特每秒，[ceiling] 是用户选的音质。 */
    @Synchronized fun speed(speed: Int, ceiling: Int, now: Long) {
        val need = if (ceiling == 0) 1_000 else ceiling
        when {
            speed < need * 1.3 -> { fast = 0; if (++slow >= 2) bad(now) }
            speed > need * 2.5 -> { slow = 0; fast++ }
            else -> { slow = 0; fast = 0 }
        }
    }
    /** 一直没取流就量不到快慢，安稳十分钟也算好了。 */
    @Synchronized fun settle(now: Long) {
        if (weak && (now - badAt >= 120_000 && fast >= 3 || now - badAt >= 600_000)) weak = false
    }
    @Synchronized fun reset() { weak = false; brokeAt = -1; slow = 0; fast = 0 }
}

internal object CarNet {
    private val out = MutableStateFlow(false)
    private val poor = MutableStateFlow(false)
    private val waiting = MutableStateFlow(false)
    /** 在家、在外两个地址都够不着。 */
    val offline: StateFlow<Boolean> = out
    val weak: StateFlow<Boolean> = poor
    /** 没网，列表里也没有存过的歌可放。 */
    val stuck: StateFlow<Boolean> = waiting
    private val signal = CarSignal()
    private val bell = Channel<Unit>(Channel.CONFLATED)
    private fun now() = SystemClock.elapsedRealtime()

    fun lost() { out.value = true; CarKeeper.wake() }
    fun back() {
        val wasOffline = out.value
        out.value = false
        waiting.value = false
        if (wasOffline) CarKeeper.wake()
    }
    fun stuck(on: Boolean) { waiting.value = on }
    /** 系统说网络来了，或回到应用：不等了，马上再试。 */
    fun knock() { bell.trySend(Unit) }
    suspend fun rest(ms: Long) { withTimeoutOrNull(ms) { bell.receive() } }

    fun stalled() { signal.bad(now()); poor.value = signal.weak }
    fun broke() { signal.broke(now()); poor.value = signal.weak }
    fun speed(kbps: Int) {
        val link = NasPlayback.connection?.link ?: return
        signal.speed(kbps, link.activeKbps, now())
        poor.value = signal.weak
    }
    fun settle() { signal.settle(now()); poor.value = signal.weak }
    fun steady() { signal.reset(); poor.value = false }
    fun reset() { bell.tryReceive(); steady(); back() }
}

/** 接下来的歌按多少取。用户选的是上限，只有车机在外面、信号差时低一档。 */
internal fun TvLink.kbpsNow(): Int = kbpsFor(CarMode.on.value, CarNet.weak.value)
internal fun TvLink.kbpsFor(car: Boolean, weak: Boolean): Int = if (car && weak && server.web) lowerRate(activeKbps) else activeKbps

internal fun temporaryStatus(status: Int) = status in 500..599 || status == 408 || status == 429

/** Media3 在取流有进展时会重置 errorCount。连续失败三次后交回服务低频探测。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class CarRetry : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        if (!CarMode.on.value) return super.getRetryDelayMsFor(info)
        if (info.errorCount > 3) return C.TIME_UNSET
        val e = info.exception
        return when {
            e is SongChanged || e is HttpDataSource.InvalidContentTypeException -> C.TIME_UNSET
            e is HttpDataSource.InvalidResponseCodeException -> if (temporaryStatus(e.responseCode)) super.getRetryDelayMsFor(info) else C.TIME_UNSET
            e is HttpDataSource.HttpDataSourceException || e.javaClass == IOException::class.java -> { CarNet.broke(); retryDelay(info.errorCount, 15_000) }
            else -> super.getRetryDelayMsFor(info)
        }
    }
}

/** 缓冲最多占多少内存：内存小的车机少一些。 */
internal fun bufferBytes(memoryMb: Int, small: Boolean): Int = (if (small) 8 else (memoryMb / 8).coerceIn(12, 40)) shl 20

/** 一到三分钟的缓冲；卡过以后多攒一点再放，免得一顿一顿。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun carLoadControl(context: Context): DefaultLoadControl {
    val memory = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    return DefaultLoadControl.Builder().setBufferDurationsMs(60_000, 180_000, 2_500, 6_000)
        .setTargetBufferBytes(bufferBytes(memory.memoryClass, memory.isLowRamDevice)).build()
}

/** 构造播放器时就会读回退缓冲。每次 prepare 重新选定整套参数，直到 stop，分配和归还必须配对。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class ModeLoadControl(private val car: LoadControl, private val tv: LoadControl = DefaultLoadControl()) : LoadControl {
    // Kotlin 的 by 不转发 Java 默认方法。仅废弃重载和 DefaultLoadControl 一样沿用接口实现。
    private fun selected() = if (CarMode.on.value) car else tv
    private var active = selected()
    override fun onPrepared(playerId: PlayerId) {
        active = selected()
        active.onPrepared(playerId)
    }
    override fun onTracksSelected(parameters: LoadControl.Parameters, groups: TrackGroupArray, selections: Array<out ExoTrackSelection?>) =
        active.onTracksSelected(parameters, groups, selections)
    override fun getAllocator(playerId: PlayerId) = active.getAllocator(playerId)
    override fun getBackBufferDurationUs(playerId: PlayerId) = active.getBackBufferDurationUs(playerId)
    override fun retainBackBufferFromKeyframe(playerId: PlayerId) = active.retainBackBufferFromKeyframe(playerId)
    override fun shouldContinueLoading(parameters: LoadControl.Parameters) = active.shouldContinueLoading(parameters)
    override fun shouldContinuePreloading(playerId: PlayerId, timeline: Timeline, mediaPeriodId: MediaSource.MediaPeriodId, bufferedDurationUs: Long) =
        active.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)
    override fun shouldStartPlayback(parameters: LoadControl.Parameters) = active.shouldStartPlayback(parameters)
    override fun onStopped(playerId: PlayerId) = active.onStopped(playerId)
    override fun onReleased(playerId: PlayerId) = active.onReleased(playerId)
}

private const val AHEAD = 3

/** 提前存后面哪几首。 */
internal fun aheadOf(count: Int, on: Int, repeat: Int): List<Int> = when (repeat) {
    Player.REPEAT_MODE_ONE -> emptyList()
    Player.REPEAT_MODE_ALL -> (1..minOf(AHEAD, count - 1)).map { (on + it) % count }
    else -> (on + 1..minOf(on + AHEAD, count - 1)).toList()
}

private val MediaItem.libraryTrack: Long? get() = identity?.toLongOrNull()
private val MediaItem.address get() = localConfiguration?.uri
internal fun MediaItem.song(): NasTrack? {
    val ref = identity ?: return null
    val id = ref.toLongOrNull()
    val more = mediaMetadata.extras
    return NasTrack(id ?: 0, mediaMetadata.title?.toString().orEmpty(), mediaMetadata.artist?.toString().orEmpty(), mediaMetadata.albumTitle?.toString().orEmpty(), "", 0,
        more?.getString("cover").orEmpty(), if (id == null) ref else "", more?.getString("source").orEmpty(), origin = more?.getString("origin").orEmpty(), byName = more?.getBoolean("by_name") == true)
}

/** 车机模式打开期间一直跑，协程取消就停：存歌、没网跳歌、弱网降音质。都在主线程上看播放器，读写盘和取流另开。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal suspend fun drive(context: Context, player: ExoPlayer) = coroutineScope {
    val driver = CarDriver(player, this)
    val stopAhead = driver::clearing
    val net = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    val watch = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { CarNet.knock(); CarKeeper.wake() }
        override fun onLost(network: Network) { CarNet.knock(); CarKeeper.wake() }
        override fun onCapabilitiesChanged(network: Network, caps: android.net.NetworkCapabilities) = CarKeeper.wake()
    }
    val watched = net != null && android.os.Build.VERSION.SDK_INT >= 24 && runCatching { net.registerDefaultNetworkCallback(watch) }.isSuccess
    try {
        CarStore.stopAhead = stopAhead
        withContext(Dispatchers.IO) { CarStore.open(context) }
        val playerContext = coroutineContext.minusKey(Job)
        launch {
            CarKeeper.monitor(context) { needed, active ->
                withContext(playerContext) { CarKeepService.update(context, needed, active) }
            }
        }
        player.addListener(driver)
        launch { CarNet.weak.drop(1).collect { player.refreshRates() } }
        launch { CarNet.offline.drop(1).collect { if (!it) driver.online() } }
        launch { CarMode.keep.collect { keep ->
            if (keep == CarKeep.Off) driver.clearing() else driver.allowAhead()
            val on = driver.track
            withContext(Dispatchers.IO) { CarStore.open(context); CarStore.tidy(on) }
        } }
        while (true) { driver.step(); delay(1_000) }
    } finally {
        if (watched) runCatching { net?.unregisterNetworkCallback(watch) }
        player.removeListener(driver)
        // 旧协程可能还在等 open 返回。新协程接手后，不能清它的标记和断网状态。
        val current = CarStore.stopAhead === stopAhead
        driver.stop(current)
        if (current) {
            CarKeepService.update(context, false, false)
            CarStore.stopAhead = null
            CarNet.reset()
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class CarDriver(private val player: ExoPlayer, private val scope: CoroutineScope) : Player.Listener {
    private var waitingForNetwork = false
    private var stalledAt = 0L
    private var restartedAt = 0L
    private var direction = 1
    private var ready = false       // 刚才缓冲是够的，这时再等才算卡
    private var searchedAt = 0L
    private var soughtAt = 0L
    private var fixes = 0
    private var last = ""
    private var link: TvLink? = null
    private var writer: CacheWriter? = null
    private var job: Job? = null
    private var busy = 0
    private var playing = player.currentMediaItem?.address
    private var cleared = ""
    private val rested = HashMap<Pair<Long, Int>, Pair<Int, Long>>() // 没存成的：第几次、什么时候再试
    private fun now() = SystemClock.elapsedRealtime()
    val track: Long? get() = player.currentMediaItem?.libraryTrack

    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) soughtAt = now()
        val previous = old.mediaItemIndex - 1
        direction = if (reason == Player.DISCONTINUITY_REASON_SEEK &&
            (new.mediaItemIndex == previous || previous < 0 && new.mediaItemIndex == player.mediaItemCount - 1)) -1 else 1
    }
    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        fixes = 0
        restartedAt = 0L
        stalledAt = 0L
        CarNet.stuck(false)
        if (writer != null || mediaItem == null) rest()
        if (waitingForNetwork && mediaItem != null && player.playWhenReady) player.prepare()
        waitingForNetwork = false
        CarStore.ended(playing)
        playing = mediaItem?.address
        allowAhead()
        if (mediaItem == null) tidy() else describe(mediaItem)
    }
    private fun describe(item: MediaItem) {
        val song = item.song()?.takeIf { it.id > 0 } ?: return
        scope.launch(Dispatchers.IO) { CarStore.describe(song); CarStore.touch(song.id) }
    }
    override fun onPlaybackStateChanged(state: Int) {
        val before = ready
        ready = state == Player.STATE_READY
        if (state != Player.STATE_BUFFERING) return
        if (writer != null) rest() // 正在放的先要带宽
        if (before && player.playWhenReady && player.currentPosition > 1_000 && now() - soughtAt > 3_000) CarNet.stalled()
    }
    override fun onPlayerError(error: PlaybackException) {
        val address = player.currentMediaItem?.takeIf { it.libraryTrack != null }?.address ?: return
        val changed = generateSequence(error.cause) { it.cause }.any { it is SongChanged }
        val broken = error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED || error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
        if (!changed && !broken || fixes++ >= 2) return
        scope.launch {
            // 自动存的坏副本会重取。特意存的先换用可播副本，无可用副本再由 step 跳歌。
            val again = changed || withContext(Dispatchers.IO) { CarStore.spoil(address) }
            if (again && player.playerError === error) player.prepare()
        }
    }

    fun online() {
        rested.clear()
        if (player.playWhenReady && (waitingForNetwork || waiting()) &&
            (player.playerError == null || player.playerError.carNetworkFailure())) restart()
        waitingForNetwork = false
    }

    /** 在等数据，或者因为取不到而停了。 */
    private fun waiting() = player.playbackState == Player.STATE_BUFFERING || player.playerError?.errorCode in 2_000..2_999

    private fun restart() {
        restartedAt = now()
        player.stop()
        player.prepare()
    }

    fun step() {
        CarNet.settle()
        val nas = NasPlayback.connection
        val before = link
        link = nas?.link
        if (before != null && before.server.web != nas?.link?.server?.web) CarNet.steady()
        if (before?.token != nas?.link?.token || before?.server?.pin != nas?.link?.server?.pin) {
            rest()
            rested.clear()
            dressed.clear()
            if (before != null) CarStore.resetOwner()
            last = ""
            tidy()
        }
        val item = player.currentMediaItem
        val low = item != null && player.playWhenReady && !CarStore.playable(item.address) &&
            (player.playbackState == Player.STATE_BUFFERING || player.isLoading && player.totalBufferedDuration < 30_000)
        if (low != CarKeeper.yielding) { CarKeeper.yielding = low; CarKeeper.wake() }
        if (item == null || nas == null) { rest(); return }
        if (item.mediaId != last) {
            last = item.mediaId
            tidy()
            describe(item)
        }
        jump(item)
        store(nas)
    }

    private fun tidy() { val on = track; scope.launch(Dispatchers.IO) { CarStore.tidy(on) } }

    /** 没网时放不出来：存过的重开一次用本机那份，没存过的跳到下一首存过的。 */
    private fun jump(item: MediaItem) {
        if (player.playWhenReady && item.libraryTrack?.let(CarStore::unplayable) == true) {
            skipUnavailable()
            return
        }
        val stalled = item.identity != null && player.playWhenReady && (waiting() || waitingForNetwork)
        if (!CarNet.offline.value || !stalled) {
            if (!player.playWhenReady) waitingForNetwork = false
            stalledAt = 0
            CarNet.stuck(false)
            return
        }
        if (stalledAt == 0L) stalledAt = now()
        if (CarStore.playable(item.address)) {
            waitingForNetwork = false
            CarNet.stuck(false)
            if (now() - stalledAt >= 1_500 && (restartedAt == 0L || now() - restartedAt >= 30_000)) restart()
            return
        }
        if (now() - stalledAt < skipAfter(player.currentPosition)) return
        if (CarNet.stuck.value && now() - searchedAt < 5_000) return
        searchedAt = now()
        skipUnavailable()
    }

    private fun skipUnavailable() {
        val have = if (CarNet.offline.value) CarStore.tracks() else null
        fun find(step: Int) = nextStored(player.mediaItemCount, player.currentMediaItemIndex, step, player.repeatMode != Player.REPEAT_MODE_OFF) {
            val id = player.getMediaItemAt(it).libraryTrack
            if (have == null) id == null || !CarStore.unplayable(id) else id in have
        }
        val to = find(direction).takeIf { it >= 0 } ?: find(-direction)
        if (to < 0 && track?.let(CarStore::unplayable) == true) { player.pause(); return }
        CarNet.stuck(to < 0)
        if (to < 0) {
            waitingForNetwork = true
            if (player.playbackState != Player.STATE_IDLE) player.stop() // 保留播放意愿，网络恢复再 prepare
            return
        }
        stalledAt = 0
        val wrapped = direction > 0 && to < player.currentMediaItemIndex && player.shuffleModeEnabled
        player.seekToDefaultPosition(to)
        if (wrapped) TvOrder.roundOver(player, player.mediaItemCount - 1, to)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
    }

    private fun near() = listOf(player.currentMediaItemIndex) + aheadOf(player.mediaItemCount, player.currentMediaItemIndex, player.repeatMode)

    /** 当前歌只由播放器写，切歌后也不追着补。提前存的歌写完再查，播放器可能占着同一段。 */
    private fun store(nas: NasConnection) {
        if (CarKeeper.downloading) {
            CarStore.keep = setOfNotNull(track)
            rest()
            return
        }
        if (CarMode.keep.value == CarKeep.Off || last == cleared) { rest(); return }
        val items = near().map(player::getMediaItemAt).filter { it.libraryTrack != null }.distinctBy { it.libraryTrack }
        CarStore.keep = items.mapNotNullTo(HashSet()) { it.libraryTrack }
        busy = if (player.isLoading) busy + 1 else 0
        if (job?.isActive == true) {
            if (CarNet.offline.value || writer != null && (busy >= 3 || !player.playWhenReady)) rest()
            return
        }
        if (CarNet.offline.value) return
        for (item in items) {
            val id = item.libraryTrack ?: continue
            if (CarStore.leaving(id) || CarStore.unplayable(id)) continue
            val want = item.address?.getQueryParameter("kbps")?.toIntOrNull() ?: 0
            val have = CarStore.stored(id)
            val copy = pickCopy(want, have, offline = id == track || CarStore.kept(id))
            val key = id to copy
            // Media3 自己也会把后面的歌存完。它还在加载时只补封面和歌词，不抢着下音频。
            if (copy !in have && (id == track || busy > 0 || !player.isPlaying)) continue
            if (copy in have && key in dressed || (rested[key]?.second ?: 0) > now()) continue
            val fetch = if (copy in have) null else CarStore.writer(id, copy) ?: return
            writer = fetch
            job = scope.launch(Dispatchers.IO) {
                val failed = try {
                    item.song()?.let { CarStore.describe(it, CarLibrary.owner(nas.link)) }
                    if (fetch != null) fetch.cache() else if (!CarStore.kept(id)) CarStore.check(id)
                    if (copy !in CarStore.stored(id)) throw IOException("这首还没存完")
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    CarStore.dress(nas, id)
                    null
                } catch (e: Exception) { e }
                withContext(Dispatchers.Main) {
                    if (id != track && CarStore.leaving(id)) tidy()
                    if (failed == null) {
                        rested.remove(key)
                        if (dressed.size > 500) dressed.clear()
                        dressed += key
                    } else {
                        val times = (rested[key]?.first ?: 0) + 1
                        val full = generateSequence<Throwable>(failed) { it.cause }.any { it is NoRoom }
                        rested[key] = times to now() + if (full) 600_000L else retryDelay(times) * 2
                    }
                }
            }
            return
        }
    }
    private val dressed = HashSet<Pair<Long, Int>>()

    fun clearing() { rest(); cleared = player.currentMediaItem?.mediaId.orEmpty(); dressed.clear(); rested.clear() }
    fun allowAhead() { cleared = "" }
    private fun rest() { writer?.cancel(); writer = null; job?.cancel(); job = null }
    fun stop(current: Boolean = true) { rest(); if (current) CarStore.ended(playing) }
}
