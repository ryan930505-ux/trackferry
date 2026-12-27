package com.trackferry.nativeapp.player

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.toArgb
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import coil.imageLoader
import coil.memory.MemoryCache
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.ListeningExecutorService
import com.google.common.util.concurrent.MoreExecutors
import com.trackferry.nativeapp.MainActivity
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.model.RouteKind
import com.trackferry.nativeapp.model.Track
import okhttp3.Request
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// 同一张封面可能属于多首歌。只在媒体元数据的片段里带曲目编号，联网和查 Coil 时去掉片段。
private const val TRACK_FRAGMENT = "#tf-track="
private const val MAX_ARTWORK_DIMENSION = 1024

internal fun Track.sessionArtworkUri(): Uri {
    if (coverUrl.isNullOrBlank()) return Uri.parse("trackferry://artwork/${Uri.encode(id)}")
    return Uri.parse(coverUrl + TRACK_FRAGMENT + Uri.encode(id))
}

/**
 * 真实后台媒体播放服务：
 * - Media3 `MediaLibraryService` + 全进程唯一 `ExoPlayer`；
 * - 通过 `SessionForwardingPlayer` 完整代理锁屏、通知栏、蓝牙耳机与车载方向盘的「上一首 / 下一首 / 进度拖动 / 播放暂停」；
 * - 通过 `TrackFerryArtworkBitmapLoader` 携带 Bearer Token 加载高清真实封面（无图时自动生成 TrackFerry 水花艺术封面）；
 * - 耳机拔出自动暂停（`setHandleAudioBecomingNoisy(true)`）与音频焦点自动管理；
 * - Android Auto 媒体库浏览回调。
 */
@OptIn(UnstableApi::class)
class TrackFerryPlaybackService : MediaLibraryService() {

    private var player: ExoPlayer? = null
    private var mediaLibrarySession: MediaLibrarySession? = null
    private val bitmapExecutor: ListeningExecutorService =
        MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())

    override fun onCreate() {
        super.onCreate()
        val app = application as TrackFerryApp
        // 直接复用 PlaybackController 持有的全进程唯一 ExoPlayer，杜绝双实例幽灵声道
        val exo = app.playbackController.getOrCreatePlayer()
        player = exo
        val sessionPlayer = SessionForwardingPlayer(exo, app)

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        mediaLibrarySession = MediaLibrarySession.Builder(this, sessionPlayer, LibraryCallback(app))
            .setSessionActivity(sessionActivity)
            .setBitmapLoader(TrackFerryArtworkBitmapLoader(app, bitmapExecutor))
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaLibrarySession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val exo = player
        // 仅在未播放或无曲目时划掉卡片自动结束服务；正在播放时保留后台通知持续出声
        if (exo == null || !exo.playWhenReady || exo.mediaItemCount == 0) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        bitmapExecutor.shutdownNow()
        // 共享 ExoPlayer 由 PlaybackController 托管，Service 销毁时仅解绑引用并允许下次播放重拉起服务
        player = null
        (application as? TrackFerryApp)?.playbackController?.onServiceDestroyed()
        super.onDestroy()
    }

    /**
     * 锁屏 / 通知栏 / 蓝牙耳机 / 车载播控代理：
     * 由于底层 ExoPlayer 按需加载单条流媒体，此处向系统声明完整队列切歌能力，
     * 并将上一首、下一首、拖动进度条、播放/暂停统一路由回 `PlaybackController`。
     */
    private class SessionForwardingPlayer(
        exo: ExoPlayer,
        private val app: TrackFerryApp,
    ) : ForwardingPlayer(exo) {

        override fun getAvailableCommands(): Player.Commands {
            val base = super.getAvailableCommands()
            val hasQueue = app.playbackStore.state.value.queue.isNotEmpty()
            return base.buildUpon()
                .add(COMMAND_PLAY_PAUSE)
                .add(COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                .apply {
                    if (hasQueue) {
                        add(COMMAND_SEEK_TO_PREVIOUS)
                        add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                        add(COMMAND_SEEK_TO_NEXT)
                        add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    }
                }
                .build()
        }

        override fun isCommandAvailable(command: Int): Boolean {
            return when (command) {
                COMMAND_SEEK_TO_PREVIOUS,
                COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                COMMAND_SEEK_TO_NEXT,
                COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                -> app.playbackStore.state.value.queue.isNotEmpty()
                COMMAND_PLAY_PAUSE,
                COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                -> true
                else -> super.isCommandAvailable(command)
            }
        }

        override fun hasNextMediaItem(): Boolean = app.playbackStore.state.value.queue.size > 1

        override fun hasPreviousMediaItem(): Boolean = app.playbackStore.state.value.queue.size > 1

        override fun seekToNext() {
            app.playbackController.nextTrack()
        }

        override fun seekToNextMediaItem() {
            app.playbackController.nextTrack()
        }

        override fun seekToPrevious() {
            app.playbackController.prevTrack()
        }

        override fun seekToPreviousMediaItem() {
            app.playbackController.prevTrack()
        }

        override fun seekTo(positionMs: Long) {
            app.playbackController.seekTo(positionMs)
        }

        override fun play() {
            app.mv.onPress(true)
            app.playbackController.playFromSession()
        }

        override fun pause() {
            app.mv.onPress(false)
            app.playbackController.pauseFromSession()
        }

        override fun stop() {
            // 直接发来的停止命令也先交给 MV。还在加载时，停歌并记住不要自动起播。
            if (app.mv.takeKey(KeyEvent.KEYCODE_MEDIA_STOP, down = true)) return
            app.mv.onPress(false)
            // 划掉媒体通知也会触发停止，不能因此暂停远端设备。
            if (app.playbackStore.state.value.outputTargetId == "local") {
                app.playbackController.pauseFromSession()
                // 还在取流时播放器可能一直空闲，收不到状态变化回调。
                app.playbackStore.setBuffering(false)
            }
            super.stop()
        }

        override fun setPlayWhenReady(playWhenReady: Boolean) {
            app.mv.onPress(playWhenReady)
            if (playWhenReady) {
                app.playbackController.playFromSession()
            } else {
                app.playbackController.pauseFromSession()
            }
        }
    }

    /**
     * 锁屏与通知栏高清封面加载器：
     * - 真实 HTTP(S) 封面自动附带 `Authorization: Bearer <token>` 并按原有上限采样解码；
     * - 离线时先查缓存和内嵌图，在线时先请求封面，都取不到再用曲目配色画底图。
     */
    internal class TrackFerryArtworkBitmapLoader(
        private val app: TrackFerryApp,
        private val executor: ListeningExecutorService,
    ) : BitmapLoader {

        // 封面在单线程里排队，限制一次请求的总耗时，不改变播放和同步的超时。
        private val artworkClient = app.apiService.okHttpClient().newBuilder()
            .callTimeout(4, TimeUnit.SECONDS)
            .build()

        override fun supportsMimeType(mimeType: String): Boolean = true

        override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
            return executor.submit<Bitmap> {
                decodeBoundedBitmap(data)
                    ?: renderFallbackArtwork(app.playbackStore.state.value.currentTrack?.artwork)
            }
        }

        override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
            return executor.submit<Bitmap> {
                // 冷启动探测线路前也是离线。只判断一次，避免加载中切换线路导致漏发或重复请求。
                val localFirst = app.routeStatus.value.kind == RouteKind.Offline
                val url: String?
                val trackId: String?
                when (uri.scheme?.lowercase()) {
                    "http", "https" -> {
                        val raw = uri.toString()
                        url = raw.substringBeforeLast(TRACK_FRAGMENT)
                        trackId = if (url == raw) null else Uri.decode(raw.substringAfterLast(TRACK_FRAGMENT))
                        if (!localFirst) {
                            fetchRemoteBitmap(url)?.let { return@submit it }
                        }
                        cachedBitmap(url)?.let { return@submit it }
                    }
                    "trackferry" -> {
                        url = null
                        // lastPathSegment 已解码，在线曲目编号里可能还含有字面量 %2F。
                        trackId = uri.lastPathSegment ?: return@submit renderFallbackArtwork(null)
                    }
                    else -> return@submit renderFallbackArtwork(null)
                }
                val state = app.playbackStore.state.value
                fun matches(t: Track) = if (trackId != null) t.id == trackId else t.coverUrl == url
                val track = state.currentTrack?.takeIf(::matches) ?: state.queue.firstOrNull(::matches)
                    ?: if (trackId != null) app.repository.getTrack(trackId)
                    else app.repository.library.value.tracks.firstOrNull(::matches)
                // 曲库里已找不到的歌，仍可能有完整下载。
                (trackId ?: track?.id)?.let(::embeddedBitmap)?.let { return@submit it }
                if (localFirst && url != null) {
                    fetchRemoteBitmap(url)?.let { return@submit it }
                }
                renderFallbackArtwork(track?.artwork)
            }
        }

        private fun cachedBitmap(url: String): Bitmap? {
            val config = app.serverConfig.value
            val lan = config.lanUrl.trimEnd('/')
            val wan = config.wanUrl.trimEnd('/')
            val alternate = when {
                lan.isBlank() || wan.isBlank() || lan == wan -> null
                url.startsWith("$lan/api/client/v1/cover/") -> wan + url.removePrefix(lan)
                url.startsWith("$wan/api/client/v1/cover/") -> lan + url.removePrefix(wan)
                else -> null
            }
            // Coil 的内存键可能对应列表缩略图，两条线路都先找磁盘原图。
            val keys = listOfNotNull(url, alternate)
            return keys.firstNotNullOfOrNull(::diskBitmap) ?: keys.firstNotNullOfOrNull(::memoryBitmap)
        }

        @kotlin.OptIn(coil.annotation.ExperimentalCoilApi::class)
        private fun diskBitmap(url: String): Bitmap? = runCatching {
            app.imageLoader.diskCache?.openSnapshot(url)?.use { snapshot ->
                decodeBounded { options -> BitmapFactory.decodeFile(snapshot.data.toString(), options) }
            }
        }.getOrNull()

        private fun memoryBitmap(url: String): Bitmap? = runCatching {
            val cached = app.imageLoader.memoryCache?.get(MemoryCache.Key(url))?.bitmap ?: return null
            if (cached.isRecycled) return null
            val bitmap = if (cached.config == Bitmap.Config.HARDWARE) {
                cached.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            } else cached
            val longest = maxOf(bitmap.width, bitmap.height)
            if (longest <= MAX_ARTWORK_DIMENSION) return bitmap
            val scale = MAX_ARTWORK_DIMENSION.toFloat() / longest
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        }.getOrNull()

        private fun embeddedBitmap(trackId: String): Bitmap? =
            app.audioCacheManager.artworkFiles(trackId).firstNotNullOfOrNull { file ->
                runCatching {
                    val reader = MediaMetadataRetriever()
                    val bytes = try {
                        reader.setDataSource(file.path)
                        reader.embeddedPicture
                    } finally {
                        reader.release()
                    }
                    bytes?.let { decodeBoundedBitmap(it) }
                }.getOrNull()
            }

        private fun fetchRemoteBitmap(url: String): Bitmap? = runCatching {
            val token = app.serverConfig.value.deviceToken
            val reqBuilder = Request.Builder().url(url).get()
            if (token.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $token")
            }
            artworkClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val bytes = resp.body?.bytes() ?: return null
                decodeBoundedBitmap(bytes)
            }
        }.getOrNull()

        private fun decodeBoundedBitmap(bytes: ByteArray) = decodeBounded { options ->
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }

        private inline fun decodeBounded(decode: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            decode(bounds)
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (longest > MAX_ARTWORK_DIMENSION.toLong() * sample) sample *= 2
            return decode(BitmapFactory.Options().apply { inSampleSize = sample })
        }

        private fun renderFallbackArtwork(art: ArtworkPalette?): Bitmap {
            val size = 512
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val p1 = art?.primary?.toArgb() ?: 0xFF17323A.toInt()
            val p2 = art?.secondary?.toArgb() ?: 0xFF0B1C22.toInt()
            val accent = art?.accent?.toArgb() ?: 0xFF56C2C9.toInt()

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), p1, p2, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)

            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    size * 0.68f,
                    size * 0.30f,
                    size * 0.65f,
                    intArrayOf((accent and 0x00FFFFFF) or 0x7A000000, 0x00000000),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(size * 0.68f, size * 0.30f, size * 0.65f, glowPaint)

            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 6f
                color = (accent and 0x00FFFFFF) or 0x55000000
            }
            canvas.drawCircle(size * 0.5f, size * 0.5f, size * 0.24f, ringPaint)
            canvas.drawCircle(size * 0.5f, size * 0.5f, size * 0.36f, ringPaint)
            return bmp
        }
    }

    private class LibraryCallback(
        private val app: TrackFerryApp,
    ) : MediaLibrarySession.Callback {

        /** 正在看 MV 时耳机键归 MV，免得按一下把停着的歌点响。 */
        override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: android.content.Intent): Boolean {
            @Suppress("DEPRECATION")
            val key = intent.getParcelableExtra<android.view.KeyEvent>(android.content.Intent.EXTRA_KEY_EVENT) ?: return false
            return app.mv.takeKey(key.keyCode, key.action == android.view.KeyEvent.ACTION_DOWN && key.repeatCount == 0)
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = MediaItem.Builder()
                .setMediaId("root")
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("TrackFerry")
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .build()
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val tracks = app.repository.library.value.tracks
            val items = tracks.map { t ->
                MediaItem.Builder()
                    .setMediaId(t.id)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(t.title)
                            .setDisplayTitle(t.title)
                            .setArtist(t.artist)
                            .setSubtitle(t.artist)
                            .setAlbumTitle(t.album)
                            .setArtworkUri(t.sessionArtworkUri())
                            .setIsBrowsable(false)
                            .setIsPlayable(true)
                            .build()
                    )
                    .build()
            }
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(items), params))
        }
    }
}
