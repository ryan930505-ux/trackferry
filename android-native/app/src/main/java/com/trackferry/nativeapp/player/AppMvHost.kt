package com.trackferry.nativeapp.player

import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.data.NetworkRepository
import com.trackferry.nativeapp.data.libraryNumber
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.network.AdminApiException
import com.trackferry.nativeapp.network.LiveFlow
import com.trackferry.nativeapp.network.MvList
import com.trackferry.nativeapp.network.MvPoolResult

/** 把 MV 接到这个应用的播放器、服务端和设置上。 */
internal class AppMvHost(private val app: TrackFerryApp) : MvHost {
    private val token get() = app.serverConfig.value.deviceToken
    private val live get() = !app.serverConfig.value.isSandboxMode && token.isNotBlank()

    override val ability: MvAbility = SystemMvAbility
    override val identityPending: Boolean get() = live && app.currentMe.value.userId == 0L
    override val canAdmin: Boolean get() = live && app.currentMe.value.canSettings

    override val deck = object : MvDeck {
        override fun song(): MvDeck.Song? {
            val s = app.playbackStore.state.value
            if (s.outputTargetId != "local") return null
            val track = s.currentTrack ?: return null
            return MvDeck.Song(track.id, track.libraryNumber(), s.isPlaying, s.queue.size, s.queue)
        }
        override fun toggle() = app.playbackController.togglePlayPause()
        override fun next() = app.playbackController.nextTrack()
    }

    override suspend fun list(etag: String): MvList? = list(etag, canAdmin, null, false)

    override suspend fun list(
        etag: String,
        canAdmin: Boolean,
        adminSupported: Boolean?,
        recheckAdmin: Boolean,
    ): MvList? {
        if (!live) return MvList("", emptySet(), rev = "0", anyVideo = false, adminSupported = false)
        val baseUrl = app.activeBaseUrl()
        val got = app.apiService.mvList(baseUrl, token, etag).getOrThrow() ?: return null
        if (got.adminSupported == false) return got
        val hasRev = got.rev.isNotBlank() && got.rev != "0"
        var hasVideos = got.tracks.isNotEmpty()
        var supported = adminSupported
        // 管理员在扫到视频（rev != "0"）但未配到歌、尚未核对服务端是否支持管理接口，或满 5 分钟重查时，探一次视频池
        if (canAdmin && (recheckAdmin || supported != false && (got.tracks.isEmpty() && hasRev || got.tracks.isNotEmpty() && supported == null))) {
            val poolRes = app.apiService.mvPool(baseUrl, token, "")
            val pool = poolRes.getOrNull()
            if (pool != null) {
                supported = pool.supported
                if (pool.supported && got.tracks.isEmpty()) hasVideos = pool.total > 0
            } else if (got.tracks.isEmpty()) {
                return got.copy(etag = "", anyVideo = hasVideos, adminSupported = if (recheckAdmin) null else supported)
            } else if (recheckAdmin) {
                return got.copy(anyVideo = hasVideos, adminSupported = null)
            }
        }
        return got.copy(anyVideo = hasVideos, adminSupported = supported)
    }

    override suspend fun items(track: Long): List<MvItem> =
        app.apiService.mvOf(app.activeBaseUrl(), token, track).getOrThrow()

    override suspend fun pool(query: String): MvPoolResult =
        if (!live) MvPoolResult(emptyList(), 0, supported = false)
        else app.apiService.mvPool(app.activeBaseUrl(), token, query).getOrThrow()

    override suspend fun setMv(track: Long, video: Long?): List<MvItem> {
        check(live) { "当前连接不支持管理 MV。" }
        return app.apiService.setMv(app.activeBaseUrl(), token, track, video).getOrThrow()
    }

    override fun stream(track: Long, video: Long) = app.apiService.mvStreamUrl(app.activeBaseUrl(), track, video)

    override fun mustAsk() = app.isAwayQualityContext() && !app.preferences.mvAwayAgreed()
    override fun agree() = app.preferences.saveMvAwayAgreed()
    override fun sleepUntil() = app.playbackController.listening.until.value
    override fun tell(text: String) = app.playbackStore.setErrorMessage(text)

    override fun player(track: Track, listener: MvPlayer.Listener, mayPlay: () -> Boolean): MvPlayer =
        ExoMvPlayer(app, app.apiService.okHttpClient(), { token }, track, listener, mayPlay)

    /** 只管选中的那台，而且它正在放的就是这首；纯听模式碰不到音箱。 */
    override fun farOf(track: Long): MvFar? {
        val net = app.networkRepository
        val id = app.playbackStore.state.value.outputTargetId
        if (!live || !net.canUseHomeControl || id == "local") return null
        val target = app.repository.outputTargets.value.firstOrNull { it.id == id } ?: return null
        return when (target.kind) {
            OutputKind.XiaoAi -> {
                val flow = net.liveState.value.onDeck(id) ?: return null
                if (!plays(flow, track)) null else SpeakerFar(net, target, flow.runId)
            }
            OutputKind.Tv, OutputKind.Cast -> {
                val now = app.playbackController.tvNow?.takeIf { it.device == id } ?: return null
                if (!plays(now, track)) null
                else TvFar(
                    name = target.name,
                    entry = now.entry,
                    latest = { app.playbackController.tvNow?.takeIf { it.device == id } },
                    fetch = { net.tvSnapshot(target.id).getOrThrow() },
                    command = { snap, action, idx -> net.tvQueueCommand(snap, action, idx).getOrThrow() },
                )
            }
            OutputKind.Local -> null
        }
    }

    private class SpeakerFar(private val net: NetworkRepository, private val target: OutputTarget, private val run: Long) : MvFar {
        override val name = target.name
        override suspend fun stop() { net.pauseSpeakerHandoff(target.id, run).getOrThrow() }
        override suspend fun resume() { net.sendRemoteControl(target, "play").getOrThrow() }
        override suspend fun next() {
            net.sendRemoteControl(target, "next").onFailure { if (!nothingNext(it)) throw it }
        }
        override fun state() = stateOf(net.liveState.value.onDeck(target.id), run)
    }

    internal class TvFar(
        override val name: String,
        private val entry: String,
        private val latest: () -> NetworkRepository.TvSnapshot?,
        private val fetch: suspend () -> NetworkRepository.TvSnapshot,
        private val command: suspend (NetworkRepository.TvSnapshot, String, Int) -> Unit,
    ) : MvFar {
        private var seen: NetworkRepository.TvSnapshot? = null
        private var base: NetworkRepository.TvSnapshot? = null

        override suspend fun stop() = send("pause")
        override suspend fun resume() = send("play")
        override suspend fun next() = send("next", ::hasNext)
        override fun state(): MvFar.State {
            val cur = latest()
            return stateOf(if (seen != null && cur === base) seen else cur, entry)
        }

        /** 先取最新的队列版本再发，免得队列改过以后电视不认。 */
        private suspend fun send(action: String, wanted: (NetworkRepository.TvSnapshot) -> Boolean = { true }) {
            val now = fetch()
            base = latest()
            seen = now
            check(now.entry == entry) { "已经换了别的歌" }
            if (wanted(now)) command(now, action, now.index)
        }
    }

    internal companion object {
        private fun busy(phase: String) = phase == "playing" || phase == "buffering"

        /** 那台设备正在放的就是这首，才轮得到请它停；放着别的歌不去动它。 */
        fun plays(flow: LiveFlow, track: Long) = flow.runId > 0 && flow.trackId == track && flow.phase != "paused"
        fun plays(now: NetworkRepository.TvSnapshot, track: Long) =
            now.tracks.getOrNull(now.index)?.libraryNumber() == track && busy(now.phase)

        fun stateOf(flow: LiveFlow?, run: Long) = when {
            flow == null -> MvFar.State.GONE
            flow.runId != run -> MvFar.State.OTHER
            flow.phase == "playing" -> MvFar.State.PLAYING
            flow.phase == "paused" -> MvFar.State.HELD
            else -> MvFar.State.BUSY
        }

        fun stateOf(now: NetworkRepository.TvSnapshot?, entry: String) = when {
            now == null || now.phase in setOf("idle", "ended", "error") -> MvFar.State.GONE
            now.entry != entry -> MvFar.State.OTHER
            busy(now.phase) -> MvFar.State.PLAYING
            else -> MvFar.State.HELD
        }

        /** 电视、投屏只有一首时不发「下一首」，停在这里。 */
        fun hasNext(now: NetworkRepository.TvSnapshot) = now.tracks.size > 1

        /** 音箱后面没有歌了，停在这里就好。 */
        fun nothingNext(e: Throwable) = (e as? AdminApiException)?.errorCode == "no_song"
    }
}
