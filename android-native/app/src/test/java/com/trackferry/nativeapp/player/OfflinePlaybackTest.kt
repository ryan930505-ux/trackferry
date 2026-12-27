package com.trackferry.nativeapp.player

import android.app.Application
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.trackferry.nativeapp.data.AudioCacheManager
import com.trackferry.nativeapp.data.InMemoryCacheIndexStore
import com.trackferry.nativeapp.data.NetworkRepository
import com.trackferry.nativeapp.data.SandboxAudioGenerator
import com.trackferry.nativeapp.model.QualityTier
import com.trackferry.nativeapp.model.RouteKind
import com.trackferry.nativeapp.model.RouteStatus
import com.trackferry.nativeapp.model.ServerConfig
import com.trackferry.nativeapp.network.ClientApiService
import com.trackferry.nativeapp.network.RouteSelector
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OfflinePlaybackTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val cache = AudioCacheManager(context.cacheDir, InMemoryCacheIndexStore())
    private var route = RouteKind.Offline
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        check(route != RouteKind.Offline)
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body("abcdef".toResponseBody()).build()
    }.build()
    private val sources = CacheAwareDataSourceFactory(context, http, audioCacheManager = cache)

    private fun read(spec: DataSpec, offset: Long): String {
        val source = sources.createDataSource()
        try {
            source.open(spec.subrange(offset))
            val bytes = ByteArray(3)
            assertEquals(3, source.read(bytes, 0, bytes.size))
            return bytes.decodeToString()
        } finally {
            source.close()
        }
    }

    @Test
    fun offlineDownloadStaysOnTheSameFileAcrossSeeksAndReconnects() {
        cache.putLocalFile("42", "123456".toByteArray(), "192", isPinned = true)
        cache.putLocalFile("42", "unused".toByteArray(), "original")
        val api = ClientApiService(http)
        val repo = NetworkRepository(context, api, RouteSelector(api), { ServerConfig() }, { RouteStatus(kind = route) })
        val store = PlaybackStore()
        store.setQualityTier(QualityTier.High320)
        val phone = PlaybackController(context, store, AudioDspController(), repo, SandboxAudioGenerator(context.cacheDir), cache, http)
        var item = MediaItem.EMPTY
        phone.attachExternalPlayer(object : ExoPlayer by ExoPlayer.Builder(context).build() {
            override fun setMediaItem(mediaItem: MediaItem) { item = mediaItem }
            override fun prepare() = Unit
            override fun play() = Unit
        })
        fun start(): DataSpec {
            val track = FakeMvHost.track("42").copy(streamUrl = "http://127.0.0.1:1/api/client/v1/stream/42?quality=original")
            phone.playQueue(listOf(track))
            val local = requireNotNull(item.localConfiguration)
            return DataSpec.Builder().setUri(local.uri).setKey(local.customCacheKey).build()
        }
        try {
            val offline = start()
            assertEquals("123", read(offline, 0))
            cache.putLocalFile("42", "broken".toByteArray(), "320", isPinned = true).writeBytes(byteArrayOf(1))
            assertEquals("123", read(start(), 0))
            assertEquals(QualityTier.High320, store.state.value.qualityTier)
            route = RouteKind.Wan
            assertEquals("456", read(offline, 3))
            val online = start()
            assertEquals("320", online.uri.getQueryParameter("quality"))
            assertEquals("abc", read(online, 0))
            cache.putLocalFile("42", "UVWXYZ".toByteArray(), "320", isPinned = true)
            assertEquals("456", read(offline, 3))
            route = RouteKind.Offline
            assertEquals("UVW", read(start(), 0))
        } finally {
            phone.release()
        }
    }

    @Test
    fun explicitQualityDoesNotFallThroughToAnUnqualifiedUrl() {
        route = RouteKind.Lan
        cache.putLocalFile("42", "123456".toByteArray(), "192", isPinned = true)
        val spec = DataSpec.Builder().setUri("http://127.0.0.1:1/api/client/v1/stream/42").setKey("42@@320").build()
        assertEquals("abc", read(spec, 0))
        cache.putLocalFile("42", "uvwxyz".toByteArray(), "original", isPinned = true)
        assertEquals("def", read(spec, 3))
    }
}
