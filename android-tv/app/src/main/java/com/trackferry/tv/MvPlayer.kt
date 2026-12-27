package com.trackferry.tv

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/** 哪些歌有 MV。一份编号清单，界面只查编号在不在里面，不逐首去问。 */
internal object MvIndex {
    private val all = MutableStateFlow<Set<Long>>(emptySet())
    val tracks: StateFlow<Set<Long>> = all
    private var tag = ""
    private var server = ""

    /** 每五分钟读一遍。车机没网时不读，一连上就读，再重新数五分钟。关掉车机模式后不看断网标记，它可能是晚到的旧结果。 */
    suspend fun follow(nas: NasConnection) =
        combine(CarMode.on, CarNet.offline) { car, offline -> car && offline }.distinctUntilChanged().collectLatest { offline ->
            while (!offline) { refresh(nas); delay(5 * 60_000L) }
        }

    /** 读不到时保持原样。 */
    suspend fun refresh(nas: NasConnection) {
        if (server != nas.link.server.pin) { clear(); server = nas.link.server.pin }
        val fresh = try { withContext(Dispatchers.IO) { nas.mvTracks(tag) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null } ?: return
        if (server != nas.link.server.pin) return
        tag = fresh.first
        all.value = fresh.second
    }

    fun clear() { tag = ""; server = ""; all.value = emptySet() }
}

/** 整个应用只开一个 MV；各页从这里打开它。 */
internal class MvHost(
    private val context: Context,
    private val scope: CoroutineScope,
    private val deck: MvDeck,
    private val nas: () -> NasConnection?,
) {
    var show by mutableStateOf<MvShow?>(null)
        private set
    /** 从「此刻」点开的，关掉后焦点回到那个「MV」。 */
    var fromPlayer = false

    fun open(song: MvSong, player: Boolean = false) {
        if (show != null) return
        fromPlayer = player
        show = MvShow(song, deck, TvMvCan(context), scope,
            ask = { (nas() ?: throw java.io.IOException("not connected")).let { withContext(Dispatchers.IO) { it.mvs(song.id) } } },
            open = { of, item, at -> ExoVideo(context, of, item, at, deck.volume) },
            closed = { show = null; NasPlayback.pauseMv = null }).also { NasPlayback.pauseMv = it::songPaused; it.start() }
    }
}
internal val LocalMvHost = compositionLocalOf<MvHost?> { null }

private val movieSound = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()

/** 问系统有没有解码器，再问接着的电视、功放认不认得原样送出去的声音。 */
@OptIn(UnstableApi::class)
internal class TvMvCan(private val context: Context) : MvCan {
    private val out by lazy { AudioCapabilities.getCapabilities(context, movieSound, null) }
    private fun decoders(mime: String) = runCatching { MediaCodecUtil.getDecoderInfos(mime, false, false) }.getOrDefault(emptyList())

    override fun picture(mime: String, width: Int, height: Int) =
        decoders(mime).any { width <= 0 || height <= 0 || it.isVideoSizeAndRateSupportedV21(width, height, 0.0) }

    override fun sound(mime: String) = decoders(mime).isNotEmpty() || out.isPassthroughPlaybackSupported(
        Format.Builder().setSampleMimeType(mime).setChannelCount(if (mime == MimeTypes.AUDIO_TRUEHD) 8 else 6).setSampleRate(48_000).build(), movieSound)
}

/** 放歌的播放器借给 MV 用的那几样。停着的时候解码器一并让出来，列表和秒数留在播放器里。 */
internal class TvMvDeck(private val player: () -> Player?) : MvDeck {
    private var freed = false
    private var late: (() -> Unit)? = null

    override fun song(): MvOn? {
        val p = player() ?: return null
        val media = p.currentMediaItem ?: return null
        val ref = media.identity // 退到后台后服务可能重开，条目的随机串会变，歌的编号不会
        return MvOn(ref ?: media.mediaId, ref?.toLongOrNull(), p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playerError == null, p.mediaItemCount, media.mediaId)
    }
    override fun holds(entry: String) = player()?.let { p -> (0 until p.mediaItemCount).any { p.getMediaItemAt(it).mediaId == entry } } == true
    override fun later(then: () -> Unit) { late = then }
    /** 歌的播放器有动静；列表回来了就做刚才欠着的事。 */
    fun settle() { if (late != null && song() != null) late.also { late = null }?.invoke() }
    /** 又离开了，欠着的不再做。 */
    fun forget() { late = null }
    override val volume get() = player()?.volume ?: 1f
    override fun pause() { player()?.pause() }
    override fun free() {
        val p = player() ?: return
        // 不能定位的流停掉以后回不到原来那一秒，只暂停
        if (p.playbackState == Player.STATE_IDLE || !p.isCurrentMediaItemSeekable) return
        freed = true
        p.stop()
    }
    override fun ready() {
        val p = player() ?: return
        if (freed && p.playbackState == Player.STATE_IDLE) p.prepare()
        freed = false
    }
    override fun resume() { player()?.let { if (it.playbackState == Player.STATE_ENDED) it.seekToDefaultPosition(); go(it) } }
    override fun seek(ms: Long) {
        val p = player()?.takeIf { it.isCurrentMediaItemSeekable } ?: return
        // MV 常比歌长，别一下挪到歌的末尾外面
        p.seekTo(if (p.duration > 0) ms.coerceIn(0, (p.duration - 5_000).coerceAtLeast(0)) else ms)
    }
    override fun next() { player()?.let { TvOrder.next(it); go(it) } }
    private fun go(p: Player) {
        freed = false
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
    }
}

/** 看 MV 时盯着放歌的播放器。 */
internal class MvSongWatch(private val show: MvShow) : Player.Listener {
    override fun onEvents(player: Player, events: Player.Events) {
        if (events.contains(Player.EVENT_VOLUME_CHANGED)) (show.video as? ExoVideo)?.volume(player.volume)
        if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) && !player.playWhenReady) show.songStopped()
        if (show.songOn) show.songStarted()
    }
}

/** 车上信号常断一下又好：手上的缓冲还在放，后台多试几次再认输。服务器明说没有的照旧马上停。 */
@OptIn(UnstableApi::class)
internal class CarMvRetry : DefaultLoadErrorHandlingPolicy(8) {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val status = (info.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        return if (status != null && !temporaryStatus(status)) C.TIME_UNSET else super.getRetryDelayMsFor(info)
    }
}

/** 一个 MV 一个播放器：不带音效、不进歌曲缓存，关掉或放不下去就释放。 */
@OptIn(UnstableApi::class)
internal class ExoVideo(context: Context, private val show: MvShow, item: MvItem, at: Long, volume: Float) : MvVideo {
    private val main = Handler(Looper.getMainLooper())
    private val memory = (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).memoryClass
    private var gone = false
    private val player = ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
        .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(OkHttpDataSource.Factory(NasPlayback.videos))
            .apply { if (CarMode.on.value) setLoadErrorHandlingPolicy(CarMvRetry()) })
        // 默认会囤一百多兆，内存小的盒子受不了
        .setLoadControl(DefaultLoadControl.Builder().setTargetBufferBytes((memory / 4).coerceIn(12, 48) shl 20).build())
        .setAudioAttributes(movieSound, true)
        .setHandleAudioBecomingNoisy(true)
        .build()
    private val session: MediaSession

    init {
        player.volume = volume
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        player.addListener(Heard())
        player.setMediaItem(MediaItem.Builder().setUri(mvUrl(show.song.id, item.id))
            .setMediaMetadata(MediaMetadata.Builder().setTitle(show.song.title).setArtist(show.song.artist).build()).build(), at)
        session = MediaSession.Builder(context, Keys()).setId("mv").setCallback(Guard()).build()
        player.prepare()
    }

    override var on: Boolean
        get() = player.playWhenReady
        set(value) { player.playWhenReady = value }
    override val position get() = player.currentPosition.coerceAtLeast(0)
    override fun seek(ms: Long) = player.seekTo(ms)
    override fun sleep() = player.stop()
    override fun wake() { if (player.playbackState == Player.STATE_IDLE && player.playerError == null) player.prepare() }
    override fun release() {
        if (gone) return
        gone = true
        session.release()
        player.release()
    }
    fun volume(to: Float) { if (!gone) player.volume = to }
    fun attach(view: SurfaceView) { if (!gone) player.setVideoSurfaceView(view) }
    fun detach(view: SurfaceView) { if (!gone) player.clearVideoSurfaceView(view) }

    /** 说完可能就被释放，等播放器自己的回调走完再说。 */
    private fun say(what: MvShow.() -> Unit) { main.post { if (!gone) show.what() } }

    private inner class Heard : Player.Listener {
        override fun onEvents(p: Player, events: Player.Events) {
            if (gone) return
            show.state(this@ExoVideo, p.playWhenReady, p.playbackState == Player.STATE_BUFFERING, p.duration)
        }
        override fun onRenderedFirstFrame() { if (!gone) show.drawn(this@ExoVideo) }
        override fun onVideoSizeChanged(size: VideoSize) {
            if (!gone && size.height > 0) show.shaped(this@ExoVideo, size.width * size.pixelWidthHeightRatio / size.height)
        }
        override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) say { ended(this@ExoVideo) } }
        // 服务器没读出编码的，到这里才知道；声音解不开时播放器会闷声放画面，要自己拦
        override fun onTracksChanged(tracks: Tracks) {
            for ((type, part) in listOf(C.TRACK_TYPE_VIDEO to MvPart.Picture, C.TRACK_TYPE_AUDIO to MvPart.Sound)) {
                val group = tracks.groups.firstOrNull { it.type == type } ?: continue
                if (tracks.isTypeSupported(type, true)) continue
                player.playWhenReady = false
                say { refused(this@ExoVideo, MvVerdict(MvFit.No, part, mvFormatName(group.getTrackFormat(0).sampleMimeType.orEmpty()))) }
                return
            }
        }
        override fun onPlayerError(error: PlaybackException) {
            val status = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
            val fault = when {
                status == 404 -> MvFault.Gone
                status == 401 -> MvFault.Lost
                error.errorCode in 2000..2999 -> MvFault.Broken
                else -> MvFault.Undecodable
            }
            say { broke(this@ExoVideo, fault) }
        }
    }

    /** 不经过窗口的按键（蓝牙耳机、HDMI 控制）也管 MV，规则和遥控器一样。 */
    private inner class Keys : ForwardingPlayer(player) {
        private val more = Player.Commands.Builder().addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS).build()
        override fun getAvailableCommands() = super.getAvailableCommands().buildUpon().addAll(more).build()
        override fun isCommandAvailable(command: Int) = more.contains(command) || super.isCommandAvailable(command)
        override fun seekToNext() = say { next() }
        override fun seekToPrevious() = player.seekTo(0)
        override fun stop() = pause() // 关掉 MV 的话歌会接着响
        // 离开前台后还收得到这些键，由 MvShow 决定理不理
        override fun play() = say { hold(true) }
        override fun pause() = say { hold(false) }
        override fun setPlayWhenReady(playWhenReady: Boolean) = say { hold(playWhenReady) }
        override fun prepare() { if (show.front) super.prepare() }
    }

    private inner class Guard : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            if (!controller.isTrusted) return MediaSession.ConnectionResult.reject()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailablePlayerCommands(
                MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon().remove(Player.COMMAND_CHANGE_MEDIA_ITEMS).remove(Player.COMMAND_SET_MEDIA_ITEM).build()).build()
        }
    }
}
