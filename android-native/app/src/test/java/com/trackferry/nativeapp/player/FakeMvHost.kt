package com.trackferry.nativeapp.player

import android.view.SurfaceView
import androidx.compose.ui.graphics.Color
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.network.MvList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

fun MvDeck.Song.with(key: String = this.key, track: Long? = this.track, on: Boolean = this.on, count: Int = this.count, list: Any? = this.list) =
    MvDeck.Song(key, track, on, count, list)

/** 不连服务端、不解码的一套假东西，歌名和文件都是虚构的。 */
class FakeMvHost : MvHost {
    /** 停、放、下一首、开始放 MV、放开 MV，按发生的次序。 */
    val log = mutableListOf<String>()
    var song: MvDeck.Song? = MvDeck.Song("7", 7, true, 3)
    var videos: List<MvItem> = listOf(video(1))
    var itemsError: Exception? = null
    var lists = ArrayDeque<Result<MvList?>>()
    val etags = mutableListOf<String>()
    val listRechecks = mutableListOf<Boolean>()
    override var canAdmin = false
    var asks = 0
    var far: MvFar? = null
    var away = false
    var until = 0L
    var clockNow = 1_000L
    var sounds = setOf("aac")
    val said = mutableListOf<String>()
    val players = mutableListOf<Player>()
    val player get() = players.last()

    inner class Player(val listener: MvPlayer.Listener, private val mayPlay: () -> Boolean) : MvPlayer {
        var url = ""
        var gone = false
        var session = mayPlay()
            private set
        override var playing = false
        override var waiting = false
        override var ratio = 0f
        override var clock = MvClock(0, 90_000, 0)
        override fun load(url: String, atMs: Long, play: Boolean) {
            this.url = url
            clock = clock.copy(atMs = atMs)
            playing = play
            log += "MV"
            listener.onChanged()
        }
        override fun play() { if (mayPlay()) playing = true; listener.onChanged() }
        override fun pause() { playing = false; listener.onChanged() }
        override fun seekTo(ms: Long) { clock = clock.copy(atMs = ms) }
        override fun attach(view: SurfaceView) = Unit
        override fun detach(view: SurfaceView) = Unit
        override fun setSession(active: Boolean) { session = active }
        override fun release() { if (!gone) log += "放开"; gone = true; session = false }
    }

    override val deck = object : MvDeck {
        override fun song() = song
        override fun toggle() {
            song = song!!.with(on = !song!!.on)
            log += if (song!!.on) "放" else "停"
        }
        override fun next() {
            song = song!!.with(key = "8", track = 8, on = true)
            log += "下一首"
        }
    }
    override val ability = object : MvAbility {
        override fun picture(codec: String, width: Int, height: Int) = if (codec == "h264") MvCan.YES else MvCan.NO
        override fun sound(codec: String) = codec in sounds
    }
    override suspend fun list(etag: String): MvList? {
        etags += etag
        return (lists.removeFirstOrNull() ?: Result.success(null)).getOrThrow()
    }
    override suspend fun list(
        etag: String,
        canAdmin: Boolean,
        adminSupported: Boolean?,
        recheckAdmin: Boolean,
    ): MvList? {
        listRechecks += recheckAdmin
        return list(etag)
    }
    /** 服务端回得慢；关了页面也照样回来，看迟到的会不会添乱。 */
    var wait: CompletableDeferred<Unit>? = null
    override suspend fun items(track: Long): List<MvItem> {
        asks++
        wait?.let { w -> withContext(NonCancellable) { w.await() } }
        itemsError?.let { throw it }
        return videos
    }
    override fun stream(track: Long, video: Long) = "http://demo.invalid/$track/$video"
    override fun farOf(track: Long) = far
    override fun mustAsk() = away
    override fun agree() { away = false }
    override fun sleepUntil() = until
    override fun now() = clockNow
    override fun player(track: Track, listener: MvPlayer.Listener, mayPlay: () -> Boolean) = Player(listener, mayPlay).also { players += it }
    override fun tell(text: String) { said += text }

    companion object {
        fun video(id: Long, audio: String = "aac", video: String = "h264", width: Int = 1920, height: Int = 1080) =
            MvItem(id, "灯塔 $id", "mp4", video, audio, width, height, 90_000, 52_000_000)

        fun track(id: String = "7", source: String = "library") = Track(
            id = id, title = "灯塔", artist = "雾港乐队", artistId = "", album = "", albumId = "", durationMs = 200_000,
            artwork = ArtworkPalette(Color.Cyan, Color.Black, Color.White), sourceKey = source,
        )
    }
}
