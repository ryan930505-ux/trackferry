package com.trackferry.tv

import android.content.Intent
import android.media.session.MediaSessionManager
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    companion object {
        // Activity and service share a process. Large catalogs stay out of Binder bundles.
        internal var playCatalog: ((List<NasTrack>, Int, Boolean, ListeningQueue?, Long) -> Boolean)? = null
            private set
        internal var stopPlayback: (() -> Unit)? = null
            private set
        /** 正在放的曲库歌，清空车机里的歌时先留着它。 */
        internal var playingTrack: (() -> Long?)? = null
            private set
        internal var canResume: (() -> Boolean)? = null
            private set
        internal var switchServer: (() -> Unit)? = null
            private set
    }

    private lateinit var player: ExoPlayer
    private var carReady = false
    private var session: MediaSession? = null
    private var remote: TvRemote? = null
    private var drift: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        SoundSettings.load(this)
        CarMode.load(this) // 可能由系统的媒体键先叫起来，那时界面还没读过
        player = buildPlayer()
        scope.launch { NasPlayback.relocated.collect { player.refreshRates() } }
        scope.launch {
            var driving = if (CarMode.on.value) launch { drive(applicationContext, player) } else null
            CarMode.on.drop(1).collect { on ->
                val copy = if (on) null else CarStore.playingCopy(player.currentMediaItem?.localConfiguration?.uri)
                val waiting = CarNet.stuck.value && player.playWhenReady
                driving?.cancel()
                switchMode(on, copy, waiting)
                driving = if (on) launch { drive(applicationContext, player) } else null
                if (!on) {
                    CarNet.knock()
                    withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { CarStore.open(applicationContext); CarStore.wipe() }
                }
            }
        }
        remote = TvRemote(applicationContext, player, scope) { automatic ->
            drift?.cancel()
            val nas = NasPlayback.connection
            if (automatic && nas != null && player.mediaItemCount > 0) {
                val first = player.getMediaItemAt(0).mediaId
                drift = scope.launch { goOn(nas, first) }
            }
        }.also { it.begin() }
        session = MediaSession.Builder(this, player).setCallback(Controls()).build()
        switchServer = { remote?.switchServer() }
        stopPlayback = { player.pause(); player.stop() }
        canResume = { CarStore.playable(player.currentMediaItem?.localConfiguration?.uri) }
        playingTrack = { player.currentMediaItem?.identity?.toLongOrNull() }
        playCatalog = { tracks, index, goesOn, listening, position ->
            val nas = NasPlayback.connection
            if (nas == null || tracks.size > MAX_QUEUE || index !in tracks.indices) false
            else {
                val media = tracks.map { it.mediaItem(true) }
                player.setMediaItems(media, index, position)
                player.startMode(if (listening?.ordered == true) "order" else if (listening?.shuffled == true) "shuffle" else player.modeName())
                remote?.setContinuation(goesOn, listening?.title.orEmpty(), listening?.playlist.orEmpty(), System.currentTimeMillis())
                player.prepare()
                player.play()
                true
            }
        }
    }

    private fun buildPlayer(): ExoPlayer {
        val sources = DefaultDataSource.Factory(this, OkHttpDataSource.Factory(NasPlayback.calls))
        carReady = CarMode.offered.value
        val built = ExoPlayer.Builder(this, SoundRenderers(this))
            .apply {
                val media = DefaultMediaSourceFactory(this@PlaybackService)
                if (carReady) {
                    // 能开车机模式的设备：每首歌开始取的时候看开关，关着就还是 sources
                    media.setDataSourceFactory { sources.createDataSource().let { if (CarMode.on.value) CarStore.Source(it, applicationContext) else it } }
                    media.setLoadErrorHandlingPolicy(CarRetry())
                } else media.setDataSourceFactory(sources)
                setMediaSourceFactory(media)
                if (carReady) setLoadControl(ModeLoadControl(carLoadControl(this@PlaybackService)))
            }
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        TvOrder.keepListOrder(built)
        built.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = built.refreshRates()
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                    val last = old.mediaItemIndex
                    scope.launch(Dispatchers.Main) { if (built === player) TvOrder.roundOver(built, last) }
                }
            }
        })
        return built
    }

    private fun switchMode(on: Boolean, copy: android.net.Uri?, waiting: Boolean) {
        val old = player
        val ended = old.playbackState == Player.STATE_ENDED
        val prepare = !ended && (old.playbackState == Player.STATE_READY || old.playbackState == Player.STATE_BUFFERING ||
            old.playerError != null && old.playWhenReady || waiting)
        // 播完也要释放旧缓冲。先取消播放意愿，避免替换条目时重新响起来。
        if (ended) old.pause()
        if (prepare || ended) old.stop()
        if (copy != null) {
            val position = old.currentPosition
            old.replaceMediaItem(old.currentMediaItemIndex, old.currentMediaItem!!.buildUpon().setUri(copy).build())
            old.seekTo(position)
        }
        if (on && !carReady) {
            // 只有普通电视在运行中首次解锁并开启时需要换一次播放器。
            val next = buildPlayer()
            next.volume = old.volume
            next.setMode(old.modeName())
            if (old.mediaItemCount > 0) next.setMediaItems(List(old.mediaItemCount, old::getMediaItemAt), old.currentMediaItemIndex, old.currentPosition)
            next.playWhenReady = old.playWhenReady && !ended
            player = next
            remote?.replacePlayer(next)
            session?.player = next
            old.release()
        }
        player.refreshRates()
        if (prepare) player.prepare()
    }

    /** A song put on alone has ListRules.FOLLOW random songs follow it, at once and only once, as on
     *  every output (design/list-rules.json); a slow or unreachable server is tried again. */
    private suspend fun goOn(nas: NasConnection, first: String) {
        var fails = 0
        while (true) {
            if (NasPlayback.connection !== nas || player.mediaItemCount != 1 || player.getMediaItemAt(0).mediaId != first) return
            try {
                val more = withContext(Dispatchers.IO) { nas.drift() }
                if (player.mediaItemCount != 1 || player.getMediaItemAt(0).mediaId != first) return
                val had = hashSetOf(mediaRef(first))
                val add = more.map { it.mediaItem(true) }.filter { had.add(mediaRef(it.mediaId)) }
                if (add.isNotEmpty()) {
                    if (player.repeatMode == Player.REPEAT_MODE_OFF) player.setMode("loop")
                    player.addMediaItems(add.take(MAX_QUEUE - player.mediaItemCount))
                }
                return
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { fails++; delay(3_000L * minOf(fails, 10)) }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        playCatalog = null
        switchServer = null
        stopPlayback = null
        playingTrack = null
        canResume = null
        drift?.cancel()
        remote?.close()
        scope.cancel()
        session?.let {
            it.player.release()
            it.release()
        }
        session = null
        super.onDestroy()
    }

    internal inner class Controls : MediaSession.Callback {
        // 控制器发来的停止都清除车机播放意愿。断网等待时播放器内部的 stop 不经过这里。
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onPlayerCommandRequest(session: MediaSession, controller: MediaSession.ControllerInfo, playerCommand: Int): Int {
            if (CarMode.on.value && playerCommand == Player.COMMAND_STOP) player.pause()
            return super.onPlayerCommandRequest(session, controller, playerCommand)
        }

        override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
            // 通知按 playWhenReady 切换。旧式媒体键却把 IDLE 一律当成播放。
            if (!CarMode.on.value || player.playbackState != Player.STATE_IDLE || !player.playWhenReady ||
                controllerInfo.controllerVersion != MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION ||
                session.isMediaNotificationController(controllerInfo)) return false
            val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
            if (key.action != KeyEvent.ACTION_DOWN || key.repeatCount != 0 ||
                key.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && key.keyCode != KeyEvent.KEYCODE_HEADSETHOOK) return false
            // 旧式媒体键比 onConnect 早到，不能跳过控制权限检查。
            if (!controllerInfo.isTrusted && controllerInfo.uid != applicationInfo.uid) {
                if (android.os.Build.VERSION.SDK_INT < 28 || getSystemService(MediaSessionManager::class.java)
                        ?.isTrustedForMediaControl(MediaSessionManager.RemoteUserInfo(controllerInfo.packageName, -1, controllerInfo.uid)) != true) return false
            }
            player.pause()
            return true
        }

        override fun onAddMediaItems(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            val items = mediaItems.mapNotNull { item ->
                val local = Tracks.firstOrNull { it.id == item.mediaId }
                val track = item.identity
                when {
                    local != null -> local.mediaItem(packageName)
                    track != null -> item.buildUpon().setUri(mediaUri(track,item.mediaMetadata.title?.toString().orEmpty(),item.mediaMetadata.artist?.toString().orEmpty())).build()
                    else -> null
                }
            }
            if (items.size != mediaItems.size) return Futures.immediateFailedFuture(IllegalArgumentException("Unknown track"))
            return Futures.immediateFuture(items.toMutableList())
        }

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            if (controller.packageName == packageName) {
                return super.onConnect(session, controller)
            }
            if (!controller.isTrusted) return MediaSession.ConnectionResult.reject()
            val commands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                .remove(Player.COMMAND_SET_MEDIA_ITEM)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailablePlayerCommands(commands)
                .build()
        }
    }
}
