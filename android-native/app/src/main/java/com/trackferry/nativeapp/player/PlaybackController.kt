package com.trackferry.nativeapp.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.trackferry.nativeapp.data.AudioCacheManager
import com.trackferry.nativeapp.data.NetworkRepository
import com.trackferry.nativeapp.data.SandboxAudioGenerator
import com.trackferry.nativeapp.data.SwitchingRepository
import com.trackferry.nativeapp.data.TrackFerryRepository
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.PlayMode
import com.trackferry.nativeapp.model.PlaybackNotice
import com.trackferry.nativeapp.model.QualityTier
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.widget.TrackFerryWidgetUpdater
import com.trackferry.nativeapp.widget.WidgetPlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import kotlin.math.abs

/** 音箱进度和本机推算差多少以内算「同一处」，不跟着服务端的估算来回拉。 */
private const val REMOTE_SWITCH_WAIT_MS = 15_000L
private const val REMOTE_PUSH_WAIT_MS = 25_000L
private const val REMOTE_DRIFT_TOLERANCE_MS = 3_000L

/**
 * 统一播放控制器：
 * - 首帧 0ms 零阻塞：命中 `AudioCacheManager` 本地缓存秒开，未命中走带 Bearer Token 的流媒体；
 * - 自动将实时播放态与当前歌词同步至 Glance 桌面小组件。
 */
@OptIn(UnstableApi::class)
class PlaybackController(
    private val context: Context,
    val store: PlaybackStore,
    val dsp: AudioDspController,
    private val repository: TrackFerryRepository,
    private val audioGenerator: SandboxAudioGenerator,
    private val audioCacheManager: AudioCacheManager? = null,
    private val okHttpClient: OkHttpClient? = null,
    private val tokenProvider: (() -> String)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val listening by lazy { ListeningSession(context.filesDir, this, scope) }
    internal val playlist get() = activePlaylistId
    private var playRequest = 0L
    internal fun restorePlaylist(id: String?) {
        activePlaylistId = id
        activePlaylistSessionMs = System.currentTimeMillis()
        lastProgressReportWallMs = 0L
    }

    private var player: ExoPlayer? = null
    private var loadJob: Job? = null
    private var driftJob: Job? = null
    private var clockJob: Job? = null
    private var remoteSyncJob: Job? = null
    private var tvSnapshot: NetworkRepository.TvSnapshot? = null

    /** 选中的电视或投屏最近一次报来的状态。 */
    internal val localSeekable: Boolean? get() = player?.takeIf {
        it.playbackState == Player.STATE_READY && it.currentMediaItem?.mediaId == store.state.value.currentTrack?.id
    }?.isCurrentMediaItemSeekable
    internal val tvNow: NetworkRepository.TvSnapshot? get() = tvSnapshot
    private var activeTrackId: String? = null
    private var activeQualityKey: String = QualityTier.Original.key
    /** 放到一半线路断了：记下请求序号、位置和音质，选好新线路后从这里接着放。 */
    internal data class Interrupted(
        val trackId: String,
        val positionMs: Long,
        val qualityKey: String,
        val atMs: Long,
        val requestId: Long,
        val wasPlaying: Boolean,
    )
    private var interrupted: Interrupted? = null
    private var recoveredTrackId: String? = null
    private var recoveries = 0

    internal fun cancelPendingRecovery() {
        if (interrupted != null) store.setBuffering(false)
        interrupted = null
    }

    /** 耳机或蓝牙输出被移除：若正在等待断线续播则撤销，避免线路恢复后从手机外放。 */
    internal fun onAudioOutputRemoved() {
        scope.launch {
            if (interrupted == null) return@launch
            cancelPendingRecovery()
            playRequest++
            player?.let {
                it.playWhenReady = false
                it.pause()
            }
        }
    }

    /** 停止本机播放并回到开头；等待断线续播时一并撤销，停下后不再自动出声。 */
    fun stopLocalPlayback() {
        val wasPlaying = store.state.value.isPlaying
        cancelPendingRecovery()
        playRequest++
        loadJob?.cancel()
        store.setBuffering(false)
        store.setOptimisticPlaying(false)
        player?.let {
            it.playWhenReady = false
            it.pause()
        }
        if (wasPlaying) reportPlaylistProgressIfActive(finished = false, force = true)
        seekTo(0L)
        pushWidgetState(force = true)
    }
    internal var onConnectionLost: (() -> Unit)? = null
    private var activePlaylistId: String? = null
    private var activePlaylistSessionMs: Long = 0L
    private var lastProgressReportWallMs: Long = 0L
    private var isUsingSandboxSynth: Boolean = false
    private var isForeground: Boolean = true
    private var serviceStarted: Boolean = false
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var lastWidgetPushMs: Long = 0L
    private var handoffEpoch = 0L
    private fun homeAllowed() = activeNetworkRepository()?.canUseHomeControl != false

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (store.state.value.outputTargetId != "local") return
            if (listening.active && isPlaying) {
                if (listening.checkDeadline()) return
                val track = store.state.value.currentTrack ?: return
                if (player?.currentMediaItem?.mediaId != track.id || activeTrackId != track.id) return
                listening.heard(track, playRequest)
            }
            // 真正开始出声即刻结束取流等待态（1:1 对齐 Web here.ts playing 事件）
            if (isPlaying) {
                store.setBuffering(false)
            }
            // 仅校准时钟锚点与真实起播态；缓冲/切歌瞬态的 isPlaying=false 不覆盖播放意图，真实暂停由 onPlayWhenReadyChanged 驱动
            store.reconcileClock(
                actualPositionMs = currentScaledPositionMs(),
                isPlaying = if (isPlaying) true else null,
            )
            pushWidgetState(force = true)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (store.state.value.outputTargetId != "local") return
            // 耳机拔出、音频焦点丢失或锁屏/通知栏切播控时，同步取消待恢复任务与加载并校正 UI 播放态
            if (!playWhenReady) {
                cancelPendingRecovery()
                playRequest++
                loadJob?.cancel()
                store.setBuffering(false)
            }
            store.reconcileClock(
                actualPositionMs = currentScaledPositionMs(),
                isPlaying = playWhenReady,
            )
            pushWidgetState(force = true)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (store.state.value.outputTargetId != "local") return
            when (playbackState) {
                Player.STATE_BUFFERING -> store.setBuffering(true)
                Player.STATE_READY -> {
                    if (player?.isPlaying == true || player?.playWhenReady == false) {
                        store.setBuffering(false)
                    }
                }
                Player.STATE_IDLE, Player.STATE_ENDED -> store.setBuffering(false)
            }
            if (playbackState == Player.STATE_ENDED) {
                handleTrackEnded()
            }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            com.trackferry.nativeapp.core.DiagLog.e(
                "播放",
                "${error.errorCodeName}（输出 ${store.state.value.outputTargetId}）：${store.state.value.currentTrack?.title.orEmpty()}",
                error,
            )
            if (store.state.value.outputTargetId != "local") return
            rememberInterruption(error)
            store.setBuffering(interrupted != null)
            store.reconcileClock(currentScaledPositionMs(), isPlaying = false)
            if (interrupted == null) store.setErrorMessage(if (!listening.active) "播放失败：${error.localizedMessage ?: error.errorCodeName}" else when (error.errorCode) {
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "暂时连不上服务器"
                androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED,
                androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "这台设备暂时无法播放这个版本"
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "这首歌暂时放不了"
                else -> "播放中断了"
            })
            pushWidgetState(force = true)
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            if (audioSessionId > 0) {
                dsp.attachToSession(audioSessionId)
            }
        }
    }

    init {
        scope.launch {
            repository.library.collect { lib ->
                store.syncTrackMetadata(lib.tracks)
            }
        }
        scope.launch {
            store.state
                .map { it.qualityApplyNonce to it.qualityTier }
                .distinctUntilChanged { a, b -> a.first == b.first }
                .drop(1)
                .collect { (_, tier) ->
                    onQualityTierChanged(tier)
                }
        }
        scope.launch {
            store.state
                .map { it.outputTargetId }
                .distinctUntilChanged()
                .collect { targetId ->
                    restartRemoteObserver(targetId)
                }
        }
        startClockLoop()
        pushWidgetState(force = true)
    }

    private fun restartRemoteObserver(targetId: String) {
        remoteSyncJob?.cancel()
        remoteSyncJob = null
        tvSnapshot = null
        if (targetId == "local") {
            store.clearRemotePlaybackMeta()
            return
        }
        val netRepo = activeNetworkRepository() ?: return
        if (!netRepo.canUseHomeControl) return
        netRepo.liveClient.ensureRunning()
        remoteSyncJob = scope.launch {
            // 1. 监听 /api/live SSE 实时推送：跟随远程音箱播放/暂停、估算进度与切歌
            launch {
                netRepo.liveState.collect { snap ->
                    if (store.state.value.outputTargetId != targetId) return@collect
                    if (activeRemoteTarget()?.kind != OutputKind.XiaoAi) return@collect
                    val flow = snap.onDeck(targetId)
                    if (flow == null) {
                        // 换歌的空档里旧的一轮已结束、新的还没起来：不当成停了
                        if (!remoteSwitchPending() && store.state.value.currentTrack != null) store.showRemoteIdle()
                        return@collect
                    }
                    applyRemoteLiveFlow(netRepo, snap, flow)
                }
            }
            // 2. 定期拉取 /api/devices/{id}/control，同步音箱真实音量、播放方式与服务器队列总数（如 501 首）
            while (true) {
                if (store.state.value.outputTargetId != targetId) break
                if (!remoteSwitchPending() && (remoteLeavingTitle != null || remoteExpectTitle != null)) {
                    endRemoteSwitch() // 等太久没换过来：撤掉过场，按实际状态显示
                    store.setBuffering(false)
                }
                val target = repository.outputTargets.value.firstOrNull { it.id == targetId }
                if (target?.kind == OutputKind.Tv || target?.kind == OutputKind.Cast) {
                    refreshTv(netRepo, targetId)
                    delay(2500L)
                    continue
                }
                if (target?.kind == OutputKind.XiaoAi) {
                    netRepo.fetchSpeakerControlState(targetId).onSuccess { ctl ->
                        if (store.state.value.outputTargetId != targetId) return@onSuccess
                        ctl.volume?.let { v -> store.setVolume((v.coerceIn(0, 100) / 100f)) }
                        when (ctl.mode) {
                            "order" -> store.setPlayMode(PlayMode.Sequential)
                            "loop" -> store.setPlayMode(PlayMode.Loop)
                            "one" -> store.setPlayMode(PlayMode.RepeatOne)
                            "shuffle" -> store.setPlayMode(PlayMode.Shuffle)
                        }
                        store.updateRemotePlaybackMeta(
                            queueCount = ctl.queueCount,
                            listName = ctl.queueListName,
                        )
                        if (ctl.state == "playing" && !store.state.value.isPlaying) {
                            store.reconcileClock(store.currentPositionMs(), isPlaying = true)
                            store.setBuffering(false)
                        } else if ((ctl.state == "paused" || ctl.state == "idle" && store.state.value.currentTrack == null) && store.state.value.isPlaying) {
                            store.reconcileClock(store.currentPositionMs(), isPlaying = false)
                            store.setBuffering(false)
                        }
                    }
                }
                delay(6_000L)
            }
        }
    }

    private var tvRead = 0L

    private suspend fun refreshTv(network: NetworkRepository, device: String) {
        val request = ++tvRead
        val result = network.tvSnapshot(device)
        if (request != tvRead || store.state.value.outputTargetId != device) return
        val snapshot = result.getOrElse {
            if (tvSnapshot == null) store.setErrorMessage(it.message ?: "读取电视队列失败")
            return
        }
        if (remoteSwitchPending() && remoteExpectTitle != null &&
            snapshot.tracks.getOrNull(snapshot.index)?.title != remoteExpectTitle) return
        endRemoteSwitch()
        val old = tvSnapshot
        tvSnapshot = snapshot
        if (snapshot.index !in snapshot.tracks.indices || snapshot.phase == "idle" && snapshot.tracks.isEmpty()) {
            store.showRemoteIdle()
            return
        }
        val playing = snapshot.phase == "playing"
        if (old?.revision != snapshot.revision || old.index != snapshot.index ||
            store.state.value.queue != snapshot.tracks) {
            store.setQueue(snapshot.tracks, snapshot.index, playing)
        }
        store.updateRemotePlaybackMeta(snapshot.tracks.size, snapshot.list, snapshot.phase)
        store.reconcileClock(snapshot.position, snapshot.tracks[snapshot.index].durationMs, playing)
        store.setBuffering(snapshot.phase == "buffering")
        snapshot.volume?.let { store.setVolume(it / 100f) }
        store.setPlayMode(when (snapshot.mode) {
            "loop" -> PlayMode.Loop
            "shuffle" -> PlayMode.Shuffle
            "one" -> PlayMode.RepeatOne
            else -> PlayMode.Sequential
        })
    }

    private val editingTv = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, Int>?>(null)
    internal val tvQueueEdit: kotlinx.coroutines.flow.StateFlow<Pair<String, Int>?> = editingTv

    private fun editTvQueue(action: String, index: Int) {
        val network = activeNetworkRepository() ?: return
        val snapshot = tvSnapshot
        if (snapshot == null || store.state.value.outputTargetId != snapshot.device) {
            store.setErrorMessage("正在等待电视同步队列")
            return
        }
        val edit = snapshot.device to index
        // 同一台一次只改一处；别的电视还没回应时，不挡这台。
        if (editingTv.value?.first == snapshot.device) return
        editingTv.value = edit
        scope.launch {
            try {
                val failure = network.tvQueueCommand(snapshot, action, index).exceptionOrNull()
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                refreshTv(network, snapshot.device)
                if (failure != null && store.state.value.outputTargetId == snapshot.device) {
                    store.setErrorMessage(failure.message ?: "电视队列修改失败")
                }
            } finally { editingTv.compareAndSet(edit, null) }
        }
    }

    fun removeQueueItem(index: Int) {
        val before = store.state.value
        if (before.outputTargetId != "local" && !isSandboxMode()) return editTvQueue("remove", index)
        store.removeFromQueue(index)
        val after = store.state.value
        if (index != before.currentIndex || after.queue.size == before.queue.size) return
        val track = after.currentTrack ?: return
        cancelPendingRecovery()
        playRequest++
        driftJob?.cancel()
        loadJob?.cancel()
        player?.stop()
        store.selectTrackAt(after.currentIndex, autoPlay = before.isPlaying)
        prepareAndPlay(track, startFromMs = 0L, autoPlay = before.isPlaying)
        reportPlaylistProgressIfActive(finished = false, force = true)
    }

    private suspend fun applyRemoteLiveFlow(
        netRepo: NetworkRepository,
        snap: com.trackferry.nativeapp.network.LiveSnapshot,
        flow: com.trackferry.nativeapp.network.LiveFlow,
    ) {
        val phase = flow.phase
        val remotePlaying = phase == "playing"
        val remoteBuffering = phase == "resuming" || (phase.isBlank() && flow.outcome == "running")
        flow.volume?.let { v -> store.setVolume(v.coerceIn(0, 100) / 100f) }
        // 刚让它切上一首/下一首：还是原来那首就说明没换过来，旧状态不往界面上放，过场接着放
        if (remoteSwitchPending()) {
            val leaving = remoteLeavingTitle
            val expect = remoteExpectTitle
            if (leaving != null && (flow.title.isBlank() || flow.title == leaving)) return
            if (expect != null && !flow.title.equals(expect, ignoreCase = true)) return
            endRemoteSwitch()
        }
        store.updateRemotePlaybackMeta(phase = phase)
        store.setBuffering(remoteBuffering)

        // 若音箱已切到另一首歌，自动把当前展示曲目同步为音箱正在放的歌
        val cur = store.state.value.currentTrack
        val remoteId = when {
            flow.trackId > 0L -> flow.trackId.toString()
            flow.onlineKey.isNotBlank() -> flow.onlineKey.removePrefix("online:")
            else -> ""
        }
        val curCleanId = cur?.id?.removePrefix("online:").orEmpty()
        if (flow.title.isNotBlank() && ((remoteId.isNotBlank() && remoteId != curCleanId) || cur == null || cur.title != flow.title)) {
            val libMatch = if (flow.trackId > 0L) {
                kotlinx.coroutines.withContext(Dispatchers.IO) { netRepo.getTrack(flow.trackId.toString()) }
            } else null
            val resolvedTrack = libMatch ?: run {
                val srcKey = com.trackferry.nativeapp.core.SourceCatalog.sourceKeyOf(flow.onlineKey, flow.source)
                val coverUrl = netRepo.resolveCoverUrlForLive(flow.cover)
                val draftTrack = Track(
                    id = remoteId.ifBlank { "remote-${flow.id}" },
                    title = flow.title,
                    artist = flow.artist,
                    artistId = "",
                    album = flow.album,
                    albumId = "",
                    durationMs = flow.durationMs.coerceAtLeast(0L),
                    coverUrl = coverUrl,
                    artwork = com.trackferry.nativeapp.network.ClientApiService.paletteForSeed("${flow.title}-${flow.artist}"),
                    sourcePlatform = com.trackferry.nativeapp.core.SourceCatalog.sourceDisplayName(srcKey, flow.origin).ifBlank { "曲库" },
                    sourceKey = srcKey,
                    origin = flow.origin,
                )
                netRepo.ensurePlayableTrack(draftTrack, store.state.value.qualityTier.key)
            }
            if (!homeAllowed() || store.state.value.outputTargetId != flow.deviceId) return
            store.setQueue(listOf(resolvedTrack), 0, autoPlay = remotePlaying)
        }

        if (phase.isNotBlank()) {
            val estPos = snap.estimatedPositionMs(flow)
            val dur = flow.durationMs.takeIf { it > 0L }
            val now = store.state.value
            val ours = store.currentPositionMs()
            // 同一首、两边都在放、只差一点：沿用本机推算的位置。服务端每次推来的估算前后差几百毫秒，
            // 照单全收会让进度和歌词来回跳（歌词「反复横跳」）
            val steady = remotePlaying && now.isPlaying && now.pendingSeekTargetMs == null &&
                now.currentTrack?.title == flow.title && abs(ours - estPos) < REMOTE_DRIFT_TOLERANCE_MS
            store.reconcileClock(
                actualPositionMs = if (steady) ours else estPos,
                actualDurationMs = dur,
                isPlaying = remotePlaying,
            )
        }
    }

    // 让远端切上一首/下一首后，等它真换过来前的那首歌名与期限
    @Volatile private var remoteLeavingTitle: String? = null
    @Volatile private var remoteExpectTitle: String? = null
    @Volatile private var remoteSwitchUntilMs = 0L

    private fun remoteSwitchPending(): Boolean = System.currentTimeMillis() < remoteSwitchUntilMs

    private fun beginRemoteSkip() {
        remoteLeavingTitle = store.state.value.currentTrack?.title
        remoteSwitchUntilMs = System.currentTimeMillis() + REMOTE_SWITCH_WAIT_MS
        store.setBuffering(true)
    }

    private fun endRemoteSwitch() {
        remoteExpectTitle = null
        remoteLeavingTitle = null
        remoteSwitchUntilMs = 0L
    }

    fun wakeRemoteSpeaker() {
        val target = activeRemoteTarget() ?: return
        if (target.kind != OutputKind.XiaoAi) return
        val netRepo = activeNetworkRepository() ?: return
        scope.launch {
            netRepo.sendRemoteControl(target, "wake").onSuccess {
                store.showSuccess("已唤醒，直接说话就行")
            }.onFailure { err ->
                store.setErrorMessage(err.message ?: "唤醒 ${target.name} 失败")
            }
        }
    }

    fun stopRemoteSpeaker() {
        val target = activeRemoteTarget() ?: return
        val netRepo = activeNetworkRepository() ?: return
        playRequest++
        scope.launch {
            netRepo.sendRemoteControl(target, "stop").onSuccess {
                store.reconcileClock(0L, isPlaying = false)
                store.setBuffering(false)
                store.clearRemotePlaybackMeta()
            }.onFailure { err ->
                store.setErrorMessage(err.message ?: "停止 ${target.name} 失败")
            }
        }
    }

    fun forceLocalExperience() {
        handoffEpoch++
        remoteSyncJob?.cancel()
        remoteSyncJob = null
        tvRead++
        tvSnapshot = null
        if (store.state.value.outputTargetId == "local") {
            if (remoteSwitchPending()) {
                endRemoteSwitch()
                store.setBuffering(player?.playbackState == Player.STATE_BUFFERING)
            }
            return
        }
        selectOutputForControl("local")
    }

    private fun saveBeforeRemote() {
        if (activeTrackId != null && activeTrackId == store.state.value.currentTrack?.id && player != null) {
            store.reconcileClock(currentScaledPositionMs())
        }
        store.saveLocalSession(activePlaylistId, activePlaylistSessionMs)
        listening.save()
    }

    private fun rememberInterruption(error: androidx.media3.common.PlaybackException) {
        val s = store.state.value
        val track = s.currentTrack ?: return
        val network = error.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
        if (!network || !s.isPlaying || activeTrackId != track.id) return
        if (recoveredTrackId != track.id) recoveries = 0
        if (recoveries >= MAX_RECOVERIES) return
        interrupted = Interrupted(
            trackId = track.id,
            positionMs = currentScaledPositionMs(),
            qualityKey = activeQualityKey,
            atMs = android.os.SystemClock.elapsedRealtime(),
            requestId = playRequest,
            wasPlaying = s.isPlaying,
        )
        onConnectionLost?.invoke()
    }

    /** 线路重新选好后，在主线程串行校验最新播放意图：未暂停、未切歌、未切输出且在窗口内才从断点续播。 */
    internal fun resumeAfterRoute() {
        scope.launch {
            if (listening.checkDeadline()) return@launch
            val cut = interrupted ?: return@launch
            interrupted = null
            store.setBuffering(false)
            val s = store.state.value
            val nowMs = android.os.SystemClock.elapsedRealtime()
            if (!shouldResumeAfterRoute(cut, playRequest, s.currentTrack?.id, s.outputTargetId, cut.wasPlaying, nowMs)) {
                return@launch
            }
            val track = s.currentTrack ?: return@launch
            recoveredTrackId = cut.trackId
            recoveries++
            store.setErrorMessage(null)
            store.setOptimisticPlaying(true)
            prepareAndPlay(track, startFromMs = cut.positionMs, keepQualityKey = cut.qualityKey)
        }
    }

    /** 两条线路都不通：在主线程串行更新提示，停在原位置。 */
    internal fun routeStillLost() {
        scope.launch {
            if (interrupted == null) return@launch
            store.setBuffering(false)
            store.setErrorMessage("暂时连不上服务器")
        }
    }

    private fun onQualityTierChanged(tier: QualityTier) {
        val s = store.state.value
        val track = s.currentTrack ?: return
        if (tier.key == activeQualityKey) return
        activeQualityKey = tier.key
        // 正式模式存在流地址且正在本机播放时，按新档位立即重建流 URL 并在当前位置无缝续播
        if (!track.streamUrl.isNullOrBlank() && s.outputTargetId == "local" && (s.isPlaying || activeTrackId == track.id)) {
            val pos = store.currentPositionMs()
            val shouldPlay = s.isPlaying
            prepareAndPlay(track, startFromMs = pos, autoPlay = shouldPlay)
        }
    }

    private fun resolveStreamUrlForQuality(rawUrl: String, qualityKey: String): String {
        val cleanQuality = qualityKey.ifBlank { "original" }
        return if (rawUrl.contains("quality=")) {
            rawUrl.replace(Regex("([?&])quality=[^&]*"), "$1quality=$cleanQuality")
        } else if (rawUrl.contains("/api/client/v1/stream/")) {
            val sep = if (rawUrl.contains("?")) "&" else "?"
            "$rawUrl${sep}quality=$cleanQuality"
        } else {
            rawUrl
        }
    }

    /**
     * 供 `TrackFerryPlaybackService` 复用全进程唯一的 `ExoPlayer` 实例，
     * 彻底避免 Controller 与 Service 各自建实例导致的幽灵声道无法暂停问题。
     */
    internal fun getOrCreatePlayer(): ExoPlayer = ensurePlayer()

    internal fun onServiceDestroyed() {
        serviceStarted = false
        controllerFuture = null
    }

    /** 供锁屏 / 通知栏 / 蓝牙耳机通过 MediaSession 直接触发恢复播放（与 App 内按钮同源）。 */
    internal fun playFromSession() {
        val s = store.state.value
        store.remotePlayAction(true, isSandboxMode())?.let { action ->
            playRequest++
            dispatchRemoteControl(action)
            pushWidgetState(force = true)
            return
        }
        val track = s.currentTrack ?: return
        if (!s.isPlaying) playRequest++
        store.setOptimisticPlaying(true)
        resumeLocal(track)
        pushWidgetState(force = true)
    }

    private fun resumeLocal(track: Track) {
        if (loadJob?.isActive == true && store.state.value.isBuffering) return
        val curExo = player
        if (activeTrackId != track.id || curExo == null || curExo.mediaItemCount == 0 ||
            curExo.playbackState == Player.STATE_IDLE) {
            prepareAndPlay(track, startFromMs = store.currentPositionMs())
        } else {
            applyEffectiveVolume()
            curExo.play()
        }
    }

    /** 供锁屏 / 通知栏 / 蓝牙耳机通过 MediaSession 直接触发暂停（与 App 内按钮同源）。 */
    internal fun pauseFromSession() {
        cancelPendingRecovery()
        playRequest++
        store.setOptimisticPlaying(false)
        loadJob?.cancel()
        // 接回还在缓冲时就撤销起播，不能等下一次轮询才静音。
        player?.pause()
        if (store.state.value.outputTargetId != "local" && !isSandboxMode()) {
            dispatchRemoteControl("pause")
            pushWidgetState(force = true)
            return
        }
        store.setBuffering(false)
        reportPlaylistProgressIfActive(finished = false, force = true)
        pushWidgetState(force = true)
    }

    fun attachExternalPlayer(exoPlayer: ExoPlayer) {
        if (player === exoPlayer) return
        val oldPlayer = player
        oldPlayer?.let {
            it.removeListener(playerListener)
            runCatching {
                it.playWhenReady = false
                it.pause()
                it.stop()
                it.release()
            }
        }
        oldPlayer?.removeAnalyticsListener(AudioDiag.analytics)
        player = exoPlayer
        exoPlayer.addListener(playerListener)
        exoPlayer.addAnalyticsListener(AudioDiag.analytics)
        applyEffectiveVolume()
        dsp.attachToSession(exoPlayer.audioSessionId)
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParameters: Boolean) =
                DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(false)
                    .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParameters)
                    .setAudioProcessors(arrayOf(TrackFerryPcmProcessor(dsp)))
                    .build()
        }
        val builder = ExoPlayer.Builder(context, renderers)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)

        val client = okHttpClient
        if (client != null) {
            val dsFactory = CacheAwareDataSourceFactory(
                context = context,
                okHttpClient = client,
                audioCacheManager = audioCacheManager,
                tokenProvider = tokenProvider,
            )
            builder.setMediaSourceFactory(DefaultMediaSourceFactory(dsFactory))
        }

        val exo = builder.build()
        exo.addListener(playerListener)
        exo.addAnalyticsListener(AudioDiag.analytics)
        player = exo
        applyEffectiveVolume()
        dsp.attachToSession(exo.audioSessionId)
        return exo
    }

    /** 诊断用：音频链路完整快照（输出设备、AudioTrack、均衡器真实参数、系统音效）。 */
    fun audioDebugReport(): String = AudioDiag.report(context, player, dsp)

    fun setForeground(foreground: Boolean) {
        isForeground = foreground
        if (foreground) listening.checkDeadline() else listening.save()
    }

    fun togglePlayPause() {
        val s = store.state.value
        val nextPlaying = !s.isPlaying
        store.remotePlayAction(nextPlaying, isSandboxMode())?.let { action ->
            playRequest++
            dispatchRemoteControl(action)
            pushWidgetState(force = true)
            return
        }
        val track = s.currentTrack ?: return
        playRequest++
        store.setOptimisticPlaying(nextPlaying)

        if (nextPlaying) {
            ensureServiceStarted()
            resumeLocal(track)
        } else {
            cancelPendingRecovery()
            loadJob?.cancel()
            store.setBuffering(false)
            player?.let {
                it.playWhenReady = false
                it.pause()
            }
            reportPlaylistProgressIfActive(finished = false, force = true)
        }
        pushWidgetState(force = true)
    }

    private fun isSandboxMode(): Boolean = when (repository) {
        is SwitchingRepository -> repository.isSandboxMode()
        is NetworkRepository -> false
        else -> true
    }

    private fun activeNetworkRepository(): NetworkRepository? = when (repository) {
        is NetworkRepository -> repository
        is SwitchingRepository -> if (!repository.isSandboxMode()) repository.network else null
        else -> null
    }

    private fun reportPlaylistProgressIfActive(finished: Boolean, force: Boolean = false) {
        if (store.state.value.outputTargetId != "local") return
        val plId = activePlaylistId ?: return
        val track = store.state.value.currentTrack ?: return
        val netRepo = activeNetworkRepository() ?: return
        val now = System.currentTimeMillis()
        if (!force && now - lastProgressReportWallMs < 10_000L) return
        lastProgressReportWallMs = now
        val posMs = store.currentPositionMs()
        val sessMs = activePlaylistSessionMs.takeIf { it > 0L } ?: now
        scope.launch {
            netRepo.reportPlaylistProgress(
                playlistId = plId,
                track = track,
                positionMs = posMs,
                finished = finished,
                sessionMs = sessMs,
            )
        }
    }

    private fun activeRemoteTarget(): OutputTarget? {
        if (!homeAllowed()) return null
        val id = store.state.value.outputTargetId
        if (id == "local") return null
        return repository.outputTargets.value.firstOrNull { it.id == id }
    }

    private fun dispatchRemoteControl(
        action: String,
        volume: Int? = null,
        mode: String? = null,
        positionMs: Long? = null,
    ) {
        val target = activeRemoteTarget() ?: run {
            com.trackferry.nativeapp.core.DiagLog.w("控制", "$action 没发出去：找不到当前输出 ${store.state.value.outputTargetId}")
            store.setErrorMessage("找不到当前播放设备，请重新选择")
            store.setBuffering(false)
            endRemoteSwitch()
            return
        }
        val netRepo = activeNetworkRepository() ?: return
        val shown = store.state.value
        val started = android.os.SystemClock.elapsedRealtime()
        scope.launch {
            netRepo.sendRemoteControl(
                target = target,
                action = action,
                volume = volume,
                mode = mode,
                positionMs = positionMs,
            ).onSuccess {
                // 「暂停不了」时看这一行：发的是不是 pause、按下时界面以为它在不在放
                com.trackferry.nativeapp.core.DiagLog.i(
                    "控制",
                    "$action → ${target.name} 成功 ${android.os.SystemClock.elapsedRealtime() - started}ms（按下时界面显示${if (shown.isPlaying) "在放" else "停着"} · ${shown.currentTrack?.title ?: "无歌"}）",
                )
            }.onFailure { err ->
                if (!homeAllowed() || store.state.value.outputTargetId != target.id) return@onFailure
                if (action == "play" || action == "pause") {
                    if (store.state.value.isPlaying == shown.isPlaying) store.setOptimisticPlaying(action == "pause")
                }
                com.trackferry.nativeapp.core.DiagLog.e("控制", "$action → ${target.name}（按下时界面显示${if (shown.isPlaying) "在放" else "停着"}）", err)
                if (action == "next" || action == "previous") {
                    endRemoteSwitch()
                    store.setBuffering(false)
                }
                store.setErrorMessage(err.message ?: "控制 ${target.name} 失败")
            }
        }
    }

    fun selectOutputForControl(targetId: String) {
        if (targetId != "local" && !homeAllowed()) return
        val prevTargetId = store.state.value.outputTargetId
        cancelPendingRecovery()
        playRequest++
        if (prevTargetId == "local" && targetId != "local") saveBeforeRemote()
        if (prevTargetId != "local" && targetId == "local") {
            // 在输出仍是远端时恢复，避免监听先把远端列表当成本机列表保存。
            player?.pause()
            val saved = store.restoreLocalSession()
            activePlaylistId = saved?.playlist
            activePlaylistSessionMs = saved?.sessionMs ?: 0L
            lastProgressReportWallMs = 0L
            if (saved == null) store.clearQueue()
        }
        store.setOutputTarget(targetId)
        store.setErrorMessage(null)
        store.setBuffering(false)
        endRemoteSwitch()
        if (targetId == "local") {
            // 切回本机观看时，彻底清除远端音箱元数据，并严格以本机真实 ExoPlayer 状态校准（推走暂停后必显示「停着」而非「仍在播放」）
            store.clearRemotePlaybackMeta()
            store.setVolume(1f)
            val loaded = activeTrackId != null && activeTrackId == store.state.value.currentTrack?.id
            val localPlaying = loaded && player?.let { it.isPlaying || it.playWhenReady } == true
            val localPosMs = if (player != null && loaded) {
                currentScaledPositionMs()
            } else {
                store.currentPositionMs()
            }
            store.reconcileClock(
                actualPositionMs = localPosMs,
                isPlaying = localPlaying,
            )
            pushWidgetState(force = true)
            return
        }
        if (prevTargetId == "local") {
            loadJob?.cancel()
            player?.let {
                it.playWhenReady = false
                it.pause()
            }
        }
        store.clearRemotePlaybackMeta()
        // 若目标音箱正在播放，立刻从实时流同步它的曲目与进度；若空闲则立即置为未播放，绝不把上台设备的播放态串过来
        val netRepo = activeNetworkRepository()
        val snap = netRepo?.liveState?.value
        val flow = snap?.onDeck(targetId)
        if (netRepo != null && snap != null && flow != null) {
            scope.launch { applyRemoteLiveFlow(netRepo, snap, flow) }
        } else {
            // 这台没在放：页面清成「没在放」，不留上一台的歌和进度
            store.showRemoteIdle()
        }
        pushWidgetState(force = true)
    }

    fun cyclePlayMode(): PlayMode {
        val next = store.cyclePlayMode()
        if (store.state.value.outputTargetId != "local" && !isSandboxMode()) {
            val wire = next.wire
            dispatchRemoteControl("mode", mode = wire)
        } else if (next != PlayMode.RepeatOne) {
            // 同网页：换到单曲循环不动顺序；换到随机真打乱，换回顺序或循环排回原样
            store.arrange(next == PlayMode.Shuffle)
            pushWidgetState(force = true)
        }
        return next
    }

    /** 从记录里选了在本机重放：先切回看本机，再照常点歌。原设备不受影响，加载失败也走平常的提示。 */
    internal fun replayLocal(track: Track) {
        if (store.state.value.outputTargetId != "local") selectOutputForControl("local")
        playTrack(track)
    }

    /** 只替换正在听的那一项。本机暂停时换完仍停着；音箱和电视同网页，换完就起播。 */
    internal suspend fun switchVersion(base: Track, next: Track, output: OutputTarget) {
        val before = store.state.value
        val request = playRequest
        fun unchanged() = request == playRequest && store.state.value.let {
            it.outputTargetId == output.id && it.currentTrack?.id == base.id
        }
        check(unchanged()) { "等这首开始播放后才能换。" }
        if (output.kind == OutputKind.Local) {
            // 抽屉中途关掉也要换完或退回；那时失败改用底部提示。
            val swap = scope.async { switchLocalVersion(base, next) }
            try {
                swap.await()
            } catch (closed: kotlinx.coroutines.CancellationException) {
                scope.launch { runCatching { swap.await() }.onFailure { store.setErrorMessage(it.message) } }
                throw closed
            }
            return
        }
        val network = checkNotNull(activeNetworkRepository()) { "无法连接到播放设备" }
        val speaker = if (output.kind == OutputKind.XiaoAi) network.takeSpeakerSnapshot(output.id, before.qualityTier.key).getOrThrow() else null
        val tv = if (speaker == null) network.takeTvSnapshot(output.id).getOrThrow() else null
        if (!unchanged()) return // 用户已经换了别的
        val tracks = speaker?.tracks ?: checkNotNull(tv).tracks
        val index = speaker?.index ?: checkNotNull(tv).index
        check(tracks.getOrNull(index)?.id?.removePrefix("online:") == base.id.removePrefix("online:")) { "那边已经不在放这首了" }
        check(tv?.phase != "buffering") { "电视还没有可接续的播放" }
        val playlist = speaker?.playlistId ?: tv?.playlistId
        val items = speaker?.items?.takeIf { it.size == tracks.size }?.toMutableList()?.apply {
            this[index] = com.trackferry.nativeapp.network.HandoffRefItem(
                id = next.id.toLongOrNull() ?: 0L,
                online = if (next.id.toLongOrNull() == null) next.id.removePrefix("online:") else "",
                title = next.title, artist = next.artist,
            )
        }
        check(network.handoffToRemote(
            output, tracks.toMutableList().apply { this[index] = next }, index,
            speaker?.positionMs ?: checkNotNull(tv).position,
            mode = speaker?.mode ?: checkNotNull(tv).mode, playlistId = playlist,
            listName = speaker?.listName ?: tv?.list, drift = speaker?.drift ?: tv?.drift,
            sessionMs = if (playlist == null) 0L else System.currentTimeMillis(), explicitItems = items,
        ).getOrThrow()) { "播放设备没有确认" }
        before.notice?.let(store::dismissNotice) // 只清换之前留下的，途中新出的照样显示
    }

    /** 同 here.ts 的 swap 和 broken：换不成就退回原来的版本和位置，放不放照用户最后的意思。 */
    private suspend fun switchLocalVersion(base: Track, next: Track) {
        val at = store.currentPositionMs()
        val position = if (next.durationMs > 0L) withinTrack(at, next.durationMs) else at
        val playing = store.state.value.isPlaying
        // 出错停下的播放器还留着播放意图，先收掉，免得装新版本时把自己的加载取消。
        if (!playing) player?.pause()
        playRequest++
        store.replaceCurrentTrack(next)
        store.reconcileClock(position, next.durationMs, playing)
        if (playing) ensureServiceStarted()
        prepareAndPlay(next, position, autoPlay = playing)
        var loading = loadJob
        // 有了别的加载，或歌、输出变了：用户已经换了别的，不再管这次。
        fun replaced() = loadJob !== loading || store.state.value.let {
            it.outputTargetId != "local" || it.currentTrack?.id != next.id
        }
        val ready = kotlinx.coroutines.withTimeoutOrNull(20_000L) {
            while (!replaced()) {
                if (loading?.isCancelled == true) {
                    // 还没装进播放器就按了暂停：照样装好，停着。
                    prepareAndPlay(next, store.currentPositionMs(), autoPlay = false)
                    loading = loadJob
                } else if (loading?.isCompleted == true) {
                    val local = player
                    if (local == null || local.playerError != null || local.currentMediaItem?.mediaId != next.id) return@withTimeoutOrNull false
                    if (local.playbackState == Player.STATE_READY || local.playbackState == Player.STATE_IDLE) break
                }
                delay(40L)
            }
            true
        } == true
        if (ready || replaced()) return
        store.state.value.notice?.takeIf { it.failed }?.let(store::dismissNotice)
        // 出错不会改播放意图，用户暂停才会：取流期间停下的，退回后也不出声。
        val resume = player?.playWhenReady == true
        playRequest++
        store.replaceCurrentTrack(base)
        store.reconcileClock(at, base.durationMs, resume)
        prepareAndPlay(base, at, autoPlay = resume)
        loadJob?.join()
        error("这个版本暂时放不了，已回到原来的版本")
    }

    /** 本机现在的列表和位置；看着音箱或电视时没有。 */
    private fun localNow() = store.state.value.takeIf { it.outputTargetId == "local" && it.currentTrack != null }
        ?.let { PlaybackStore.LocalSession(it.copy(positionMs = store.currentPositionMs()), activePlaylistId, 0L) }

    /** 把换下来的留着，能放回。连同正在用的一共留 3 张，同服务端的播放会话。 */
    private fun shelve(old: PlaybackStore.LocalSession?, room: Int = 2, next: List<Track>? = null, without: String? = null): String? {
        val name = old?.playlist?.let { id ->
            val library = repository.library.value
            library.playlists.firstOrNull { it.id == id || it.guid == id }?.name ?: library.neteasePlaylists.firstOrNull { it.id == id }?.name
        }.orEmpty()
        return listening.shelve(old?.state, old?.playlist, name, room, next, without)
    }

    /** 放回留着的一张：停在原来的歌和进度，等人按播放；正在用的换下来留着。 */
    internal fun putBack(id: String) {
        scope.launch {
            val request = playRequest
            val account = listening.partition
            val saved = try {
                listening.openKept(id)
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (failure: Exception) {
                // 读的时候换了账号或退出了，不在新界面上提示
                if (account == listening.partition) store.setErrorMessage(failure.message ?: "这张列表读不出来了")
                return@launch
            }
            // 存下来以后收藏、歌名可能改过，换成曲库里现在的
            val queue = kotlinx.coroutines.withContext(Dispatchers.Default) {
                val now = repository.library.value.tracks.associateBy { it.id }
                saved.queue.map { now[it.id] ?: it }
            }
            if (request != playRequest || account != listening.partition) return@launch // 读的时候又点了别的，或换了账号
            if (store.state.value.outputTargetId != "local") selectOutputForControl("local")
            val old = localNow()
            cancelPendingRecovery()
            playRequest++
            driftJob?.cancel()
            loadJob?.cancel()
            activeTrackId = null
            isUsingSandboxSynth = false
            player?.run {
                pause()
                stop()
                clearMediaItems()
            }
            store.setQueue(queue, saved.index, autoPlay = false, originalRanks = saved.originalRanks)
            store.setPlayMode(saved.mode)
            store.reconcileClock(saved.positionMs, isPlaying = false)
            store.setBuffering(false)
            restorePlaylist(saved.playlist)
            shelve(old, next = queue, without = id)
            pushWidgetState(force = true)
        }
    }

    fun playTrack(track: Track, startFromMs: Long = 0L) {
        if (store.state.value.outputTargetId == "local") shelve(localNow(), next = listOf(track))
        playRequest++
        activePlaylistId = null
        driftJob?.cancel()
        store.setQueue(listOf(track), startIndex = 0, autoPlay = true)
        if (startFromMs > 0L) {
            store.commitScrub(startFromMs)
        }
        val targetId = store.state.value.outputTargetId
        if (targetId != "local" && !isSandboxMode()) {
            handoffToOutput(targetId)
            pushWidgetState(force = true)
            return
        }
        ensureServiceStarted()
        prepareAndPlay(track, startFromMs = startFromMs)
        pushWidgetState(force = true)
        requestServerDriftList(track.id)
    }

    /** 同 web/src/here.ts drift()：单曲在本机开播后，一次跟上 ListRules.FOLLOW 首服务端抽的随机歌，只跟这一次。 */
    private fun requestServerDriftList(anchorTrackId: String) {
        if (isSandboxMode()) return
        val netRepo = activeNetworkRepository() ?: return
        driftJob?.cancel()
        driftJob = scope.launch(Dispatchers.IO) {
            val qualityKey = store.state.value.qualityTier.key
            netRepo.fetchHereRandomList(qualityKey).onSuccess { (listName, songs) ->
                val cur = store.state.value
                if (isActive && cur.outputTargetId == "local" && cur.currentTrack?.id == anchorTrackId &&
                    (cur.queue.size == 1 || listening.active)) {
                    store.appendDriftTracks(songs, listName)
                }
            }
        }
    }

    fun playQueue(tracks: List<Track>, startIndex: Int = 0, startFromMs: Long = 0L, playlistId: String? = null, ordered: Boolean = false, shuffled: Boolean = false) {
        val mode = when {
            ordered -> PlayMode.Sequential
            shuffled -> PlayMode.Shuffle
            else -> null
        }
        startQueue(tracks, startIndex, startFromMs, playlistId, mode)
    }

    private fun startQueue(tracks: List<Track>, startIndex: Int, startFromMs: Long, playlistId: String?, mode: PlayMode?) {
        if (tracks.isEmpty()) return
        if (store.state.value.outputTargetId == "local") shelve(localNow(), next = tracks)
        if (listening.active) driftJob?.cancel()
        playRequest++
        activePlaylistId = playlistId?.takeIf { it.isNotBlank() }
        activePlaylistSessionMs = System.currentTimeMillis()
        lastProgressReportWallMs = 0L
        store.setQueue(tracks, startIndex, autoPlay = true)
        // 列表设了“始终按顺序”：和音箱、网页一样换成顺序播放，放完就停，推到音箱和电视也带着这个模式
        if (mode != null) {
            store.setPlayMode(mode)
        } else if (store.state.value.playMode == PlayMode.Shuffle && (store.state.value.outputTargetId == "local" || isSandboxMode())) {
            store.arrange(true) // 随机模式下开一张列表：点的这首先放，其余真打乱
        }
        if (startFromMs > 0L) {
            store.commitScrub(startFromMs)
        }
        val targetId = store.state.value.outputTargetId
        if (targetId != "local" && !isSandboxMode()) {
            handoffToOutput(targetId)
            pushWidgetState(force = true)
            return
        }
        ensureServiceStarted()
        prepareAndPlay(tracks[startIndex.coerceIn(0, tracks.lastIndex)], startFromMs = startFromMs)
        reportPlaylistProgressIfActive(finished = false, force = true)
        pushWidgetState(force = true)
    }

    /** 正在随机时照列表原来的先后从头放，放完接着循环；播放方式也跟着换过去（同网页的“按名次”“按顺序”）。 */
    fun playInOrder(tracks: List<Track>, playlistId: String? = null) {
        startQueue(tracks, 0, 0L, playlistId, PlayMode.Loop)
    }

    fun enqueue(track: Track, next: Boolean) {
        if (store.state.value.outputTargetId == "local") {
            if (listening.active) {
                val state = store.state.value
                if (state.currentTrack == null) { playTrack(track); return }
                if (state.currentTrack?.id == track.id) return
                val position = state.queue.indexOfFirst { it.id == track.id }
                if (position > state.currentIndex) {
                    store.moveQueueItem(position, if (next) state.currentIndex + 1 else state.queue.lastIndex)
                    return
                }
                if (state.queue.size >= com.trackferry.nativeapp.core.ListRules.MAX_QUEUE) {
                    store.setErrorMessage("播放列表已满")
                    return
                }
            }
            store.enqueue(track, next)
            return
        }
        val target = activeRemoteTarget()
        val network = activeNetworkRepository()
        if (target == null || network == null) {
            store.setErrorMessage("无法连接到播放设备")
            return
        }
        scope.launch {
            val result = network.queueRemote(target, track, next)
            if (store.state.value.outputTargetId == target.id)
                result.onSuccess { store.showSuccess(it) }
                    .onFailure { store.setErrorMessage(it.message ?: "队列操作失败") }
        }
    }

    fun selectQueueIndex(index: Int) {
        playRequest++
        val kind = activeRemoteTarget()?.kind
        if (!isSandboxMode() && (kind == OutputKind.Tv || kind == OutputKind.Cast)) {
            editTvQueue("jump", index)
            return
        }
        store.selectTrackAt(index, autoPlay = true)
        val track = store.state.value.currentTrack ?: return
        val targetId = store.state.value.outputTargetId
        if (targetId != "local" && !isSandboxMode()) {
            handoffToOutput(targetId)
            pushWidgetState(force = true)
            return
        }
        ensureServiceStarted()
        prepareAndPlay(track, startFromMs = 0L)
        reportPlaylistProgressIfActive(finished = false, force = true)
        pushWidgetState(force = true)
    }

    fun nextTrack() {
        if (store.state.value.outputTargetId != "local" && !isSandboxMode()) {
            playRequest++
            // 下一首是哪首由音箱那边的队列定（随机、点歌都在那边），不在本机猜一首先显示，等它换过来
            beginRemoteSkip()
            dispatchRemoteControl("next")
            return
        }
        val nextIdx = store.computeNextIndex()
        if (nextIdx < 0) {
            cancelPendingRecovery()
            playRequest++
            loadJob?.cancel()
            store.setBuffering(false)
            player?.pause()
            store.setOptimisticPlaying(false)
            reportPlaylistProgressIfActive(finished = false, force = true)
            pushWidgetState(force = true)
            return
        }
        selectQueueIndex(nextIdx)
    }

    fun prevTrack() {
        if (store.state.value.outputTargetId != "local" && !isSandboxMode()) {
            if (store.currentPositionMs() > 4_000L) {
                seekTo(0L)
                return
            }
            playRequest++
            beginRemoteSkip()
            dispatchRemoteControl("previous")
            return
        }
        if (store.currentPositionMs() > 4_000L) {
            seekTo(0L)
            return
        }
        val prevIdx = store.computePrevIndex()
        selectQueueIndex(prevIdx)
    }

    /** 结尾留一点余量，免得一跳过去就算播完。 */
    private fun withinTrack(ms: Long, durationMs: Long) = ms.coerceIn(0L, durationMs.coerceAtLeast(100L) - 50L)

    fun seekTo(targetMs: Long) {
        store.commitScrub(targetMs)
        if (store.state.value.outputTargetId != "local" && !isSandboxMode()) {
            dispatchRemoteControl("seek", positionMs = targetMs)
            return
        }
        val track = store.state.value.currentTrack ?: return
        val exo = player
        val exoDur = exo?.duration?.takeIf { it > 0L && it != C.TIME_UNSET }
        val durationMs = exoDur ?: track.durationMs
        val clampedMs = if (durationMs > 0L) withinTrack(targetMs, durationMs) else targetMs.coerceAtLeast(0L)
        interrupted?.takeIf { it.trackId == track.id }?.let { cut ->
            interrupted = cut.copy(positionMs = clampedMs)
        }
        if (exo == null) return
        val mappedMs = if (isUsingSandboxSynth) {
            val synthDur = exoDur ?: 12_000L
            (targetMs % synthDur).coerceIn(0L, (synthDur - 50L).coerceAtLeast(0L))
        } else {
            clampedMs
        }
        exo.seekTo(mappedMs)
    }

    fun setVolume(volume: Float) {
        if (store.state.value.outputTargetId == "local") {
            store.setVolume(1f)
            applyEffectiveVolume()
            return
        }
        store.setVolume(volume)
        if (!isSandboxMode()) {
            dispatchRemoteControl("volume", volume = (volume.coerceIn(0f, 1f) * 100f).toInt())
        }
    }

    /**
     * 无缝切换输出（1:1 对齐 `web/src/components/SwitchOutput.tsx` + `web/src/handoff.ts`）：
     * - 推往音箱/电视时先发接力请求并等待服务端确认目标已响起来，成功后再暂停本机并切目标；
     * - 失败时本机保持继续播放，不打断听歌，并把明确错误原因返回给界面；
     * - 从小爱音箱切回本机或切往另一台设备时，先读音箱实时快照，接上后再暂停源音箱。
     */
    suspend fun switchOutputTo(
        targetId: String,
        onStage: (String) -> Unit = {},
    ): Result<String> {
        val epoch = handoffEpoch
        val request = playRequest
        fun stale() = epoch != handoffEpoch || !homeAllowed()
        fun expired() = Result.failure<String>(IllegalStateException("播放权限已变化"))
        if (stale()) return expired()
        val s = store.state.value
        val prevTargetId = s.outputTargetId
        val targets = repository.outputTargets.value
        val target = targets.firstOrNull { it.id == targetId }
            ?: if (targetId == "local") OutputTarget("local", "本机", "", OutputKind.Local, true, volume = 1f) else null
            ?: return Result.failure(IllegalStateException("找不到目标输出设备"))
        val netRepo = activeNetworkRepository()

        if (prevTargetId != targetId) cancelPendingRecovery()
        // 沙盒模式或未联网：本地切换显示目标
        if (netRepo == null) {
            store.setOutputTarget(targetId)
            store.setErrorMessage(null)
            if (targetId == "local") {
                if (s.isPlaying) {
                    s.currentTrack?.let { prepareAndPlay(it, store.currentPositionMs()) }
                }
            } else {
                loadJob?.cancel()
                player?.let {
                    it.playWhenReady = false
                    it.pause()
                }
            }
            return Result.success(target.name)
        }

        val prevTarget = targets.firstOrNull { it.id == prevTargetId }
        val moving = prevTargetId != targetId && prevTargetId != "local"
        if (moving && prevTarget == null) return Result.failure(IllegalStateException("原设备已不在线"))
        onStage("正在读取进度…")
        val asked = android.os.SystemClock.elapsedRealtime()
        val sourceSnap = if (moving && prevTarget?.kind == OutputKind.XiaoAi)
            netRepo.takeSpeakerSnapshot(prevTargetId, s.qualityTier.key).getOrElse { return Result.failure(it) }
            else null
        val sourceTv = if (moving && sourceSnap == null)
            netRepo.takeTvSnapshot(prevTargetId).getOrElse { return Result.failure(it) }
            else null
        if (stale()) return expired()
        val sourceTracks = sourceSnap?.tracks ?: sourceTv?.tracks ?: s.queue
        val sourceIndex = sourceSnap?.index ?: sourceTv?.index ?: s.currentIndex
        val sourcePosition = sourceSnap?.positionMs ?: sourceTv?.position ?: store.currentPositionMs()
        val sourcePlaylist = if (moving) sourceSnap?.playlistId ?: sourceTv?.playlistId else activePlaylistId
        if (sourceIndex !in sourceTracks.indices || store.state.value.outputTargetId != prevTargetId)
            return Result.failure(IllegalStateException("当前没有可接续的歌曲"))
        suspend fun pauseSource(): Boolean = when {
            stale() -> false
            sourceSnap != null -> sourceSnap.runId > 0 && netRepo.pauseSpeakerHandoff(prevTargetId, sourceSnap.runId).isSuccess
            sourceTv != null -> netRepo.tvQueueCommand(sourceTv, "pause", sourceIndex).isSuccess
            else -> true
        }
        if (targetId == "local") {
            if (!moving) return Result.success(target.name)
            fun cancelled() = Result.failure<String>(IllegalStateException("已取消接回本机"))
            onStage("正在切回本机…")
            val track = netRepo.ensurePlayableTrack(sourceTracks[sourceIndex], s.qualityTier.key)
            if (stale()) return expired()
            if (request != playRequest) return cancelled()
            val position = sourcePosition + if (sourceSnap != null) (android.os.SystemClock.elapsedRealtime() - asked) / 2 else 0L
            // 等播放器确认起播再发布本机队列。期间监听、定时和退后台保存仍只看到远端。
            val newTrack = activeTrackId != track.id
            ensureServiceStarted()
            prepareAndPlay(track, position, takingOverFrom = prevTargetId)
            val loading = loadJob
            var started = false
            try {
                started = kotlinx.coroutines.withTimeoutOrNull(20_000L) {
                    loading?.join()
                    while (!stale() && request == playRequest && loadJob === loading &&
                        store.state.value.outputTargetId == prevTargetId) {
                        val local = player ?: break
                        if (local.currentMediaItem?.mediaId != track.id || local.playerError != null || !local.playWhenReady) break
                        if (local.isPlaying) return@withTimeoutOrNull true
                        delay(40L)
                    }
                    false
                } == true
            } finally {
                if (!started && loadJob === loading) {
                    loading?.cancel()
                    player?.stop()
                    player?.clearMediaItems()
                    activeTrackId = null
                }
            }
            if (stale()) return expired()
            if (request != playRequest) return cancelled()
            if (!started) return Result.failure(IllegalStateException("本机未能起播，保留原设备播放"))
            val old = store.dropLocalSession()?.takeIf { it.state.currentTrack != null }
            val replaced = shelve(old, next = sourceTracks)
            restorePlaylist(sourcePlaylist)
            activeTrackId = track.id
            store.setQueue(sourceTracks.toMutableList().apply { this[sourceIndex] = track }, sourceIndex)
            PlayMode.entries.find { it.wire == (sourceSnap?.mode ?: sourceTv?.mode) }?.let(store::setPlayMode)
            store.reconcileClock(currentScaledPositionMs(), isPlaying = true)
            store.setVolume(1f)
            store.setBuffering(false)
            store.setOutputTarget("local")
            if (newTrack && !listening.active) repository.recordPlayHistory(track, "本机")
            if (!pauseSource()) store.setErrorMessage("本机已接上，原设备未确认暂停")
            else if (old != null && replaced != null && kotlinx.coroutines.withContext(Dispatchers.Default) {
                    ListeningArchive.worthKeeping(old.state, old.playlist, sourceTracks)
                } && !stale()) store.showSuccess("已接过来，原来的列表已保留", PlaybackNotice.Action("放回") { putBack(replaced) })
            pushWidgetState(force = true)
            return Result.success(target.name)
        }

        // 场景 2：推往远程音箱或电视
        if (request != playRequest) return Result.failure(IllegalStateException("播放状态已变化，已取消接力"))
        val modeWire = sourceTv?.mode ?: s.playMode.wire
        onStage("正在等它接上…")
        // 请求发出后，即使抽屉被销毁也要等到确认，完成输出切换和原设备暂停。
        return scope.async {
            store.setBuffering(true)
            try {
                val res = netRepo.handoffToRemote(
                    target = target, queue = sourceTracks, index = sourceIndex, positionMs = sourcePosition,
                    mode = sourceSnap?.mode ?: modeWire, playlistId = sourcePlaylist,
                    listName = sourceSnap?.listName ?: sourceTv?.list,
                    drift = sourceSnap?.drift ?: sourceTv?.drift ?: (sourceTracks.size == 1 && sourcePlaylist == null),
                    sessionMs = if (sourcePlaylist == null) 0L else System.currentTimeMillis(),
                    explicitItems = sourceSnap?.items?.takeIf { it.isNotEmpty() },
                )
                if (stale()) return@async expired()
                res.exceptionOrNull()?.let { return@async Result.failure<String>(it) }
                if (request != playRequest) {
                    val paused = netRepo.sendRemoteControl(target, "pause").isSuccess
                    return@async Result.failure<String>(IllegalStateException(
                        if (paused) "播放状态已变化，已取消接力" else "播放状态已变化，已取消接力，但${target.name}未确认暂停",
                    ))
                }
                if (store.state.value.outputTargetId != prevTargetId) {
                    netRepo.sendRemoteControl(target, "pause")
                    return@async Result.failure<String>(IllegalStateException("播放设备已切换"))
                }
                if (prevTargetId == "local") saveBeforeRemote()
                // 先切输出，防止本机暂停回调覆盖远端播放状态。
                store.setOutputTarget(targetId)
                store.reconcileClock(actualPositionMs = sourcePosition, isPlaying = true)
                if (prevTargetId == "local") {
                    loadJob?.cancel()
                    player?.pause()
                }
                store.setErrorMessage(if (pauseSource()) null else "已接力，原设备未确认暂停")
                pushWidgetState(force = true)
                Result.success(target.name)
            } finally {
                if (request == playRequest) store.setBuffering(false)
            }
        }.await()
    }

    fun handoffToOutput(targetId: String) {
        if (!homeAllowed()) return
        val epoch = handoffEpoch
        val request = playRequest
        // 推过去的这首真响起来之前，实时流里还是原来那首：不往界面上放
        remoteExpectTitle = store.state.value.currentTrack?.title
        remoteLeavingTitle = null
        remoteSwitchUntilMs = System.currentTimeMillis() + REMOTE_PUSH_WAIT_MS
        store.setBuffering(true)
        scope.launch {
            switchOutputTo(targetId).onSuccess {
                if (epoch != handoffEpoch || request != playRequest || !homeAllowed()) return@onSuccess
                // 服务端已确认响了：再给几秒让实时流赶上，歌名写法不同也不一直挡着
                if (remoteSwitchPending()) remoteSwitchUntilMs = System.currentTimeMillis() + 6_000L
            }.onFailure { err ->
                if (epoch != handoffEpoch || request != playRequest || !homeAllowed()) return@onFailure
                endRemoteSwitch()
                store.setBuffering(false)
                val targetName = repository.outputTargets.value.firstOrNull { it.id == targetId }?.name ?: "目标设备"
                store.setErrorMessage(err.message ?: "推送到 $targetName 失败")
            }
        }
    }

    // 本机播放音量完全交给系统实体音量键控制（对齐 Web 端 here.ts），ExoPlayer 始终满幅直出
    private fun effectiveTargetVolume(): Float = 1f

    private fun applyEffectiveVolume() {
        player?.volume = effectiveTargetVolume()
    }

    private fun prepareAndPlay(
        track: Track, startFromMs: Long, autoPlay: Boolean = true, keepQualityKey: String? = null,
        takingOverFrom: String? = null,
    ) {
        interrupted = null
        loadJob?.cancel()
        if (autoPlay && store.state.value.outputTargetId == "local") {
            // 点播/切歌瞬间立即进入取流等待态（1:1 对齐 Web here.ts:359），直至 ExoPlayer 真正出声再熄灭
            store.setBuffering(true)
        }
        loadJob = scope.launch {
            val sim = repository.simulation.value
            if (sim.slowNetworkMs > 0L) {
                store.setBuffering(true)
                delay(sim.slowNetworkMs)
            }
            val exo = ensurePlayer()
            val requested = keepQualityKey ?: store.state.value.qualityTier.key
            val network = activeNetworkRepository()
            val cachedLocal = audioCacheManager?.playbackEntry(track.id, requested,
                offline = keepQualityKey == null && network?.isOffline == true)
            val qualityKey = cachedLocal?.quality ?: requested
            activeQualityKey = qualityKey
            val resolvedStreamUrl = if (cachedLocal != null) null else track.streamUrl?.takeIf { it.isNotBlank() }
                ?: network?.resolveStreamUrlForTrack(track, qualityKey)
            val mediaUri: Uri
            val synthMode: Boolean
            when {
                cachedLocal != null -> {
                    mediaUri = Uri.fromFile(java.io.File(cachedLocal.filePath))
                    synthMode = false
                }
                !resolvedStreamUrl.isNullOrBlank() -> {
                    mediaUri = Uri.parse(resolveStreamUrlForQuality(resolvedStreamUrl, qualityKey))
                    synthMode = false
                }
                isSandboxMode() -> {
                    val asset = audioGenerator.getOrCreateAudio(track.id, track.chordProfile)
                    mediaUri = Uri.fromFile(asset.file)
                    synthMode = true
                }
                else -> {
                    // 正式模式下无本地缓存且无流地址，绝不静默播放 12s 沙盒合成音
                    isUsingSandboxSynth = false
                    exo.pause()
                    store.setBuffering(false)
                    store.setOptimisticPlaying(false)
                    store.setErrorMessage("《${track.title}》暂无可用播放地址")
                    pushWidgetState(force = true)
                    return@launch
                }
            }
            store.setErrorMessage(null)
            isUsingSandboxSynth = synthMode

            val mediaItem = MediaItem.Builder()
                .setMediaId(track.id)
                .setCustomCacheKey("${track.id}@@$qualityKey")
                .setUri(mediaUri)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(track.title)
                        .setDisplayTitle(track.title)
                        .setArtist(track.artist)
                        .setSubtitle(track.artist)
                        .setAlbumTitle(track.album)
                        .setArtworkUri(track.sessionArtworkUri())
                        .build()
                )
                .build()

            val isNewTrack = activeTrackId != track.id
            if (takingOverFrom != null && store.state.value.outputTargetId != takingOverFrom) return@launch
            activeTrackId = if (takingOverFrom == null) track.id else null
            if (takingOverFrom == null && isNewTrack && !listening.active) {
                val targetId = store.state.value.outputTargetId
                val outputName = repository.outputTargets.value
                    .firstOrNull { it.id == targetId }?.name ?: "本机"
                repository.recordPlayHistory(track, outputName)
            }
            exo.setMediaItem(mediaItem)
            // 仅沙盒 12s 合成演示音频使用单曲循环填充整首歌时长；正式真实音频严格不循环，自然播完由 STATE_ENDED 驱动切歌
            exo.repeatMode = if (synthMode) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            exo.prepare()
            if (startFromMs > 0L) {
                exo.seekTo(if (synthMode) startFromMs % 12_000L else startFromMs)
            }
            val state = store.state.value
            if (autoPlay && (takingOverFrom != null || state.isPlaying && state.outputTargetId == "local")) {
                applyEffectiveVolume()
                exo.play()
                // 网络流等待 ExoPlayer 真实进入 STATE_READY / onIsPlayingChanged(true) 再关闭取流光弧；本地合成音或已就绪缓存直接结束等待
                if (synthMode || (cachedLocal != null && exo.playbackState == Player.STATE_READY)) {
                    store.setBuffering(false)
                }
            } else {
                exo.playWhenReady = false
                exo.pause()
                store.setBuffering(false)
            }
            dsp.attachToSession(exo.audioSessionId)
            pushWidgetState(force = true)
        }
    }

    private fun handleTrackEnded() {
        if (listening.checkDeadline()) return
        val mode = store.state.value.playMode
        if (mode == PlayMode.RepeatOne) {
            seekTo(0L)
            player?.play()
        } else {
            val nextIdx = store.computeNextIndex(autoAdvance = true)
            if (nextIdx < 0) {
                reportPlaylistProgressIfActive(finished = true, force = true)
                player?.pause()
                seekTo(0L)
                store.reconcileClock(0L, isPlaying = false)
                // 状态先变、时钟后停，订阅方抢在中间存档会多记几毫秒；时钟停稳后再存一次 0。只写本机存档，不上报。
                listening.save()
                pushWidgetState(force = true)
            } else {
                selectQueueIndex(nextIdx)
            }
        }
    }

    private fun ensureServiceStarted() {
        if (serviceStarted && controllerFuture != null) return
        serviceStarted = true
        runCatching {
            // 规范通过 MediaController + SessionToken 绑定 MediaLibraryService：
            // 无论前台点播还是锁屏/小组件/耳机后台恢复，Media3 都会自动拉起服务并展示通知栏与锁屏播控卡片，
            // 彻底规避 Android 8+ 后台 startService 限制与 ForegroundServiceDidNotStartInTimeException。
            val token = SessionToken(context, ComponentName(context, TrackFerryPlaybackService::class.java))
            controllerFuture = MediaController.Builder(context, token).buildAsync()
        }
        if (isForeground) {
            runCatching {
                context.startService(Intent(context, TrackFerryPlaybackService::class.java))
            }
        }
    }

    private var lastTickWallMs = System.currentTimeMillis()
    private var lastWidgetKey = ""

    private fun startClockLoop() {
        clockJob?.cancel()
        clockJob = scope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                listening.checkDeadline()
                if (store.state.value.isPlaying) listening.save(periodic = true)
                val dt = (now - lastTickWallMs).coerceIn(16L, 250L)
                lastTickWallMs = now

                val s = store.state.value
                val track = s.currentTrack

                if (s.isPlaying && track != null && s.outputTargetId == "local") {
                    val exo = player
                    val nextPos: Long
                    val actualDur: Long
                    if (!isUsingSandboxSynth && exo != null) {
                        actualDur = exo.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: track.durationMs
                        nextPos = exo.currentPosition.coerceAtLeast(0L)
                        store.advanceClock(actualPositionMs = nextPos, actualDurationMs = actualDur)
                    } else if (isUsingSandboxSynth) {
                        actualDur = track.durationMs
                        nextPos = (store.currentPositionMs() + dt)
                        if (nextPos >= actualDur) {
                            handleTrackEnded()
                        } else {
                            store.advanceClock(actualPositionMs = nextPos, actualDurationMs = actualDur)
                        }
                    }
                    reportPlaylistProgressIfActive(finished = false, force = false)
                    if (now - lastWidgetPushMs >= 1_500L) {
                        lastWidgetPushMs = now
                        pushWidgetState(force = false)
                    }
                }
                delay(500L)
            }
        }
    }

    private fun pushWidgetState(force: Boolean) {
        val s = store.state.value
        val track = s.currentTrack
        val pos = store.currentPositionMs() + s.lyricOffsetMs
        scope.launch(Dispatchers.IO) {
            val lyrics = track?.let { repository.getLyrics(it.id) }.orEmpty()
            val lyricText = lyrics.lastOrNull { it.startMs <= pos }?.text
                ?: lyrics.firstOrNull()?.text
                ?: if (track?.isInstrumental == true) "纯音乐，请静心聆听" else ""
            val key = "${track?.id}|${s.isPlaying}|$lyricText"
            if (!force && key == lastWidgetKey) return@launch
            lastWidgetKey = key

            val widgetState = WidgetPlaybackState(
                title = track?.title ?: "未播放",
                artist = track?.artist ?: "TrackFerry",
                lyric = lyricText,
                isPlaying = s.isPlaying,
                qualityLabel = s.qualityTier.shortLabel.substringBefore(" · "),
            )
            TrackFerryWidgetUpdater.syncAndRefresh(context, widgetState, force = force)
        }
    }

    private fun currentScaledPositionMs(): Long {
        val cur = store.currentPositionMs()
        val exo = player ?: return cur
        return if (isUsingSandboxSynth) cur else exo.currentPosition.coerceAtLeast(0L)
    }

    /** 清掉这台设备的播放列表：在本机听就停下；正看着音箱或电视时只丢掉本机列表和存档队列，不动远端正放的歌。 */
    fun forgetLocalQueue() {
        listening.forgetKept()
        if (store.state.value.outputTargetId == "local" || isSandboxMode()) stopAndClear(keep = false)
        else {
            store.clearSavedLocalQueue()
            listening.forgetQueue()
            // 本机播放器里还留着切去音箱/电视前暂停的旧歌，一并清掉，切回本机不带上旧进度；
            // 只动本机播放器，不停远端、不清远端队列、不停远端同步，也不动远端在用的播放列表记号
            scope.launch {
                cancelPendingRecovery()
                playRequest++
                loadJob?.cancel()
                activeTrackId = null
                isUsingSandboxSynth = false
                player?.run {
                    stop()
                    clearMediaItems()
                }
                pushWidgetState(force = true)
            }
        }
    }

    /** 停掉本机播放并清空队列，原来的列表默认留着能放回；正在音箱或电视上放的不受影响。可在任意线程调用。 */
    fun stopAndClear(keep: Boolean = true) {
        if (keep) localNow()?.let { shelve(it, room = 3) }
        listening.sleep(0)
        handoffEpoch++
        driftJob?.cancel()
        remoteSyncJob?.cancel()
        store.dropLocalSession()
        store.clearQueue()
        listening.save()
        scope.launch {
            cancelPendingRecovery()
            playRequest++
            loadJob?.cancel()
            activeTrackId = null
            activePlaylistId = null
            isUsingSandboxSynth = false
            player?.run {
                stop()
                clearMediaItems()
            }
            pushWidgetState(force = true)
        }
    }

    fun release() {
        loadJob?.cancel()
        clockJob?.cancel()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        dsp.release()
        player?.removeListener(playerListener)
        player?.release()
        player = null
    }
}

internal fun shouldResumeAfterRoute(
    cut: PlaybackController.Interrupted,
    currentRequestId: Long,
    currentTrackId: String?,
    outputTargetId: String,
    isPlayingIntent: Boolean,
    nowMs: Long,
): Boolean =
    cut.requestId == currentRequestId &&
        currentTrackId == cut.trackId &&
        outputTargetId == "local" &&
        isPlayingIntent &&
        nowMs - cut.atMs in 0..RECOVERY_WINDOW_MS

private const val MAX_RECOVERIES = 3
private const val RECOVERY_WINDOW_MS = 60_000L
