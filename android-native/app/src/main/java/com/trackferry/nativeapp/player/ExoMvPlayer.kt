package com.trackferry.nativeapp.player

import android.content.Context
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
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
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import com.trackferry.nativeapp.model.Track
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import okhttp3.OkHttpClient

/** 直接问系统有没有解码器。 */
@OptIn(UnstableApi::class)
object SystemMvAbility : MvAbility {
    private val pictures = mapOf(
        "h264" to MimeTypes.VIDEO_H264, "hevc" to MimeTypes.VIDEO_H265, "av1" to MimeTypes.VIDEO_AV1,
        "vp9" to MimeTypes.VIDEO_VP9, "vp8" to MimeTypes.VIDEO_VP8, "mpeg4" to MimeTypes.VIDEO_MP4V
    )
    private val sounds = mapOf(
        "aac" to MimeTypes.AUDIO_AAC, "mp3" to MimeTypes.AUDIO_MPEG, "opus" to MimeTypes.AUDIO_OPUS,
        "vorbis" to MimeTypes.AUDIO_VORBIS, "flac" to MimeTypes.AUDIO_FLAC, "ac3" to MimeTypes.AUDIO_AC3,
        "eac3" to MimeTypes.AUDIO_E_AC3, "dts" to MimeTypes.AUDIO_DTS, "truehd" to MimeTypes.AUDIO_TRUEHD
    )

    private fun decoders(mime: String) =
        runCatching { MediaCodecUtil.getDecoderInfos(mime, false, false) }.getOrNull()

    override fun picture(codec: String, width: Int, height: Int): MvCan {
        val found = decoders(pictures[codec] ?: return MvCan.OVER) ?: return MvCan.OVER // 问不出来就先试
        if (found.isEmpty()) return MvCan.NO
        val fits = width <= 0 || height <= 0 || found.any { it.isVideoSizeAndRateSupportedV21(width, height, 0.0) }
        return if (fits) MvCan.YES else MvCan.OVER
    }

    override fun sound(codec: String): Boolean {
        val mime = sounds[codec] ?: return true // PCM 不用解码
        return decoders(mime)?.isNotEmpty() ?: true
    }

    internal fun codecOf(mime: String?): String? =
        (pictures.entries + sounds.entries).firstOrNull { it.value == mime }?.key
}

/** 用 media3 放一个视频。不写缓存，不碰放歌的播放器、列表和音效。 */
@OptIn(UnstableApi::class)
class ExoMvPlayer(
    private val context: Context,
    http: OkHttpClient,
    token: () -> String,
    track: Track,
    private val listener: MvPlayer.Listener,
    private val mayPlay: () -> Boolean
) : MvPlayer, Player.Listener {
    private var released = false
    override var ratio = 0f
        private set

    private val exo: ExoPlayer = run {
        // 令牌只在打开连接时放进请求头，不进地址，也就不会跟着地址写进日志。
        val source = ResolvingDataSource.Factory(OkHttpDataSource.Factory(http)) { spec ->
            spec.withAdditionalHeaders(mapOf("Authorization" to "Bearer ${token()}"))
        }
        ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
            .setMediaSourceFactory(DefaultMediaSourceFactory(source))
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setTargetBufferBytes(BUFFER_BYTES)
                    .setPrioritizeTimeOverSizeThresholds(false)
                    .build()
            )
            // 来电、别的应用出声、拔耳机，都按系统习惯停下
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                addListener(this@ExoMvPlayer)
            }
    }

    private val about = MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist).setAlbumTitle("MV").build()

    /** 耳机和蓝牙上的键，前台看 MV 时归 MV，切后台或关掉就还给歌。 */
    private var session: MediaSession? = null

    init {
        if (mayPlay()) setSession(true)
    }

    override val playing: Boolean
        get() = !released && isPlaying(exo)
    override val waiting: Boolean
        get() = !released && exo.playWhenReady && exo.playbackState == Player.STATE_BUFFERING
    override val clock: MvClock
        get() = if (released) MvClock() else MvClock(
            exo.currentPosition.coerceAtLeast(0),
            exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0,
            exo.bufferedPosition.coerceAtLeast(0)
        )

    override fun load(url: String, atMs: Long, play: Boolean) {
        exo.setMediaItem(MediaItem.Builder().setUri(url).setMediaMetadata(about).build(), atMs)
        exo.playWhenReady = play
        exo.prepare()
    }

    override fun play() = exo.play()
    override fun pause() = exo.pause()
    override fun seekTo(ms: Long) = exo.seekTo(ms)
    override fun attach(view: SurfaceView) = exo.setVideoSurfaceView(view)
    override fun detach(view: SurfaceView) {
        if (!released) exo.clearVideoSurfaceView(view)
    }

    override fun setSession(active: Boolean) {
        if (released) return
        if (active) {
            if (session == null) session = MediaSession.Builder(context, Keys(exo)).setId("mv").build()
        } else {
            session?.release()
            session = null
        }
    }

    override fun release() {
        if (released) return
        released = true
        exo.removeListener(this)
        session?.release()
        session = null
        exo.release()
    }

    private inline fun live(act: () -> Unit) {
        if (!released) act()
    }

    override fun onEvents(player: Player, events: Player.Events) = live { listener.onChanged() }
    override fun onVideoSizeChanged(size: VideoSize) {
        if (size.width > 0 && size.height > 0) ratio = size.width * size.pixelWidthHeightRatio / size.height
    }
    override fun onRenderedFirstFrame() = live { listener.onFrame() }
    override fun onPlaybackStateChanged(state: Int) = live { if (state == Player.STATE_ENDED) listener.onEnded() }

    override fun onTracksChanged(tracks: Tracks) = live {
        if (tracks.isEmpty) return
        when {
            !tracks.containsType(C.TRACK_TYPE_VIDEO) -> listener.onUnplayable(MvVerdict(MvFit.NO))
            !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, true) -> listener.onUnplayable(refused(tracks, C.TRACK_TYPE_VIDEO, MvPart.PICTURE))
            tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO, true) ->
                listener.onUnplayable(refused(tracks, C.TRACK_TYPE_AUDIO, MvPart.SOUND))
        }
    }

    private fun refused(tracks: Tracks, type: Int, part: MvPart): MvVerdict {
        val mime = tracks.groups.first { it.type == type }.getTrackFormat(0).sampleMimeType
        val name = SystemMvAbility.codecOf(mime)?.let(MvRules::nameOf) ?: mime?.substringAfter('/')?.uppercase() ?: "未知"
        return MvVerdict(MvFit.NO, part, name)
    }

    override fun onPlayerError(error: PlaybackException) = live { listener.onTrouble(troubleOf(error)) }

    private inner class Keys(player: Player) : ForwardingPlayer(player) {
        private val allowed = Player.Commands.Builder().addAll(
            COMMAND_PLAY_PAUSE, COMMAND_STOP, COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, COMMAND_SEEK_BACK, COMMAND_SEEK_FORWARD,
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_METADATA, COMMAND_GET_TIMELINE, COMMAND_GET_AUDIO_ATTRIBUTES
        ).build()

        override fun getAvailableCommands() = allowed
        override fun isCommandAvailable(command: Int) = allowed.contains(command)
        override fun pause() { listener.onPress(false); super.pause() }
        override fun play() { if (mayPlay()) { listener.onPress(true); super.play() } }
        override fun setPlayWhenReady(playWhenReady: Boolean) = if (playWhenReady) play() else pause()
        override fun stop() = pause()
        override fun seekToNext() = listener.onSkip()
        override fun seekToNextMediaItem() = listener.onSkip()
        override fun seekToPrevious() = seekTo(0)
        override fun seekToPreviousMediaItem() = seekTo(0)
    }

    companion object {
        private const val BUFFER_BYTES = 48 * 1024 * 1024

        internal fun isPlaying(player: Player): Boolean =
            player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE

        internal fun troubleOf(error: PlaybackException): MvTrouble {
            val causes = generateSequence<Throwable>(error) { it.cause }.take(8).toList()
            causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.let {
                return if (it.responseCode == 404) MvTrouble.GONE else if (it.responseCode >= 500) MvTrouble.OFFLINE else MvTrouble.STOPPED
            }
            return when (error.errorCode) {
                in 2000..2999 -> if (causes.any { it is ConnectException || it is UnknownHostException || it is NoRouteToHostException }) MvTrouble.OFFLINE else MvTrouble.CUT
                PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED -> MvTrouble.STOPPED
                in 3000..4999 -> MvTrouble.UNDECODABLE
                else -> MvTrouble.STOPPED
            }
        }
    }
}
