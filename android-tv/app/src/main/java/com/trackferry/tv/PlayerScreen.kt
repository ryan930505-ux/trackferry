package com.trackferry.tv

import androidx.compose.foundation.interaction.collectIsDraggedAsState
import android.content.Context
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.em
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.platform.LocalDensity
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class Playback(
    val itemIndex: Int,
    val items: List<MediaItem>,
    val mediaId: String?,
    val title: String,
    val artist: String,
    val album: String,
    val cover: String,
    val duration: Long,
    val state: Int,
    val playing: Boolean,
    val wantsPlay: Boolean,
    val seekable: Boolean,
    val failed: Boolean,
    val shuffle: Boolean,
    val repeatOne: Boolean,
    val source: String = "",
    val origin: String = "",
    val byName: Boolean = false,
    val mode: String = "loop",
)

internal fun nextPlayMode(current: String): String = when (current) {
    "loop" -> "one"
    "one" -> "shuffle"
    "shuffle" -> "order"
    else -> "loop"
}

internal fun playModeLabel(mode: String): String = when (mode) {
    "one" -> "单曲循环"
    "shuffle" -> "随机播放"
    "order" -> "顺序播放"
    else -> "列表循环"
}

internal fun playModeNotice(mode: String): String = when (mode) {
    "order" -> "顺序播放（播完停止）"
    else -> playModeLabel(mode)
}

/** 车机等网或退避重试时也会显示暂停。先取消播放意愿，不能因 IDLE 或报错重新取流。 */
internal fun Player.togglePlayback(playback: Playback, car: Boolean) {
    when {
        car && playback.wantsPlay && playback.state != Player.STATE_ENDED -> pause()
        playback.failed || playback.state == Player.STATE_IDLE -> { prepare(); play() }
        playback.state == Player.STATE_ENDED -> { seekToDefaultPosition(0); play() }
        playback.wantsPlay -> pause()
        else -> play()
    }
}

internal fun Player.snapshot(items: List<MediaItem> = List(mediaItemCount, ::getMediaItemAt)): Playback {
    val itemMeta = currentMediaItem?.mediaMetadata
    val meta = mediaMetadata
    fun extraStr(key: String) = itemMeta?.extras?.getString(key)?.ifBlank { null } ?: meta.extras?.getString(key).orEmpty()
    val byName = (itemMeta?.extras?.takeIf { it.containsKey("by_name") } ?: meta.extras)?.getBoolean("by_name") == true
    return Playback(
        currentMediaItemIndex, items, currentMediaItem?.mediaId,
        itemMeta?.title?.toString()?.ifBlank { null } ?: meta.title?.toString().orEmpty(),
        itemMeta?.artist?.toString()?.ifBlank { null } ?: meta.artist?.toString().orEmpty(),
        itemMeta?.albumTitle?.toString()?.ifBlank { null } ?: meta.albumTitle?.toString().orEmpty(),
        extraStr("cover"), duration.coerceAtLeast(0), playbackState, isPlaying,
        playWhenReady, isCurrentMediaItemSeekable, playerError != null, shuffleModeEnabled, repeatMode == Player.REPEAT_MODE_ONE,
        extraStr("source"), extraStr("origin"),
        byName, modeName(),
    )
}

@Composable
internal fun TrackFerryScreen(backdrop: Boolean = true, content: @Composable () -> Unit) {
    val car by CarMode.on.collectAsState()
    MotionHost {
        SmoothScrolling {
            MaterialTheme(colorScheme = darkColorScheme(primary = Accent, onPrimary = Backdrop, surface = Backdrop, onSurface = Ink)) {
                Box(Modifier.fillMaxSize().background(StageVoid), contentAlignment = Alignment.Center) {
                    if (car) CarScreen {
                        if (backdrop) TideBackdrop(Teal)
                        content()
                    } else {
                        if (backdrop) TideBackdrop(Teal)
                        content()
                    }
                }
            }
        }
    }
}

private enum class PlayerPanel { Main, Lyrics, LyricsSource, Queue, Playlists, Sound, Versions, Comments }

@Composable
internal fun PlayerScreen(player: MediaController, back: () -> Unit, libraryChanged: () -> Unit) {
    val context = LocalContext.current
    var playback by remember(player) { mutableStateOf(player.snapshot()) }
    val position = remember(player) { mutableLongStateOf(player.currentPosition.coerceAtLeast(0)) }
    var panel by remember { mutableStateOf(PlayerPanel.Main) }
    var from by remember { mutableStateOf(PlayerPanel.Main) }
    val playFocus = remember { FocusRequester() }
    val queueFocus = remember { FocusRequester() }
    val nowFocus = remember { FocusRequester() } // 队列里正在放的那首
    val playlistFocus = remember { FocusRequester() }
    val lyricsFocus = remember { FocusRequester() }
    val lyricsSourceFocus = remember { FocusRequester() }
    val seekFocus = remember { FocusRequester() }
    val soundFocus = remember { FocusRequester() }
    val stageFocus = remember { FocusRequester() }
    var stageOpen by remember { mutableStateOf(false) }
    val preferences = remember(context) { StagePreferences(context) }
    var style by remember(preferences) { mutableStateOf(preferences.load()) }
    val versionFocus = remember { FocusRequester() }
    val talkFocus = remember { FocusRequester() }
    val dismiss = remember { FocusRequester() }
    val adjustFocus = remember { FocusRequester() }
    val insideFocus = remember { FocusRequester() } // 面板里该先停的那一个
    val landing = remember { PanelFocus() }
    val inside = remember { booleanArrayOf(false) } // 焦点在面板的内容里；只在换歌那一刻看，不为它重组
    val mvFocus = remember { FocusRequester() }
    var onMv by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                playback = if (events.contains(Player.EVENT_TIMELINE_CHANGED)) player.snapshot() else player.snapshot(playback.items)
                position.longValue = player.currentPosition.coerceAtLeast(0)
            }
        }
        player.addListener(listener)
        playback = player.snapshot()
        position.longValue = player.currentPosition.coerceAtLeast(0)
        onDispose { player.removeListener(listener) }
    }
    fun close() {
        if (panel == PlayerPanel.LyricsSource) {
            from = PlayerPanel.LyricsSource
            panel = PlayerPanel.Lyrics
        } else {
            from = panel
            panel = PlayerPanel.Main
        }
    }
    BackHandler(panel != PlayerPanel.Main, onBack = ::close)
    val local = Tracks.firstOrNull { it.id == playback.mediaId }
    val nas = NasPlayback.connection
    // 曲库的歌是曲目编号，在线歌是它的 key（按歌名记下的 key 里可能带斜杠）
    val nasKey = mediaRef(playback.mediaId)
    val nasTrack = nasKey?.toLongOrNull()
    val onlineKey = nasKey?.takeIf { nasTrack == null }
    val mv = LocalMvHost.current
    val mvShown = mv?.show != null
    val mvHere = mv != null && nasTrack != null && hasMv(nasTrack)
    val lost = onMv && !mvHere // 按钮拿着焦点时没了；要在它移走之前看，移走后焦点会跳到返回键
    // 看完 MV 焦点回到那个「MV」；放到下一首、它没有 MV 时，按钮没了就落到播放键
    LaunchedEffect(mvShown, mvHere) {
        if (mvShown || mv == null) return@LaunchedEffect
        withFrameNanos {}
        if (mv.fromPlayer) { mv.fromPlayer = false; focusFirst(mvFocus, playFocus) }
        else if (lost && panel == PlayerPanel.Main) playFocus.take()
    }
    LaunchedEffect(panel, nas, nasKey) {
        if (panel == PlayerPanel.LyricsSource && (nas == null || nasKey == null)) {
            from = PlayerPanel.LyricsSource
            panel = PlayerPanel.Lyrics
        }
    }
    var favorite by remember(nas, nasKey) { mutableStateOf<Boolean?>(null) }
    var writing by remember(nas, nasKey) { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var playlistSong by remember { mutableStateOf<PlaylistSong?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(nas, nasKey) {
        if (nas == null || nasKey == null) return@LaunchedEffect
        try { favorite = withContext(Dispatchers.IO) { if (nasTrack != null) nas.favorite(nasTrack) else nas.onlineFavorite(nasKey) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* a press can retry once the library is back */ }
    }
    LaunchedEffect(notice) { if (notice.isNotEmpty()) { delay(3800); notice = "" } }
    // 车机没网时说一次，不反复弹
    val offline = carOffline()
    val stuck by CarNet.stuck.collectAsState()
    val waiting = offline && stuck && playback.wantsPlay
    LaunchedEffect(offline, stuck) {
        val hint = "现在没网，先放存在车机里的歌"
        if (offline && !stuck) notice = hint else if (notice == hint) notice = ""
    }
    // 收藏：曲库的歌和在线歌都行，在线歌和网页的红心同一份
    fun saveFavorite() {
        if (nas == null || nasKey == null || writing) return
        writing = true
        scope.launch {
            try {
                if (nasTrack != null) {
                    val current = favorite
                    val saved = withContext(Dispatchers.IO) { nas.setFavorite(nasTrack, !(current ?: nas.favorite(nasTrack))) }
                    favorite = saved
                    notice = if (saved) "已收藏" else "已取消收藏"
                } else {
                    val want = !(favorite ?: withContext(Dispatchers.IO) { nas.onlineFavorite(nasKey) })
                    val (saved, targets) = withContext(Dispatchers.IO) { nas.setOnlineFavorite(nasKey, want) }
                    favorite = saved
                    val bad = targets.firstOrNull { !it.ok }
                    notice = when {
                        bad != null -> bad.message.ifBlank { "「${bad.name}」那边没存上" }
                        targets.any { it.status == "queued" } -> "已收藏，转存好后同步到曲库服务器"
                        saved -> "已收藏"
                        else -> "已取消收藏"
                    }
                }
                libraryChanged()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { notice = e.tvMessage("暂时无法更新收藏") }
            finally { writing = false }
        }
    }
    // 转存到曲库：在线歌经 Subsonic 服务器下载落盘、扫描入库，和网页同一个队列；进行中时隔几秒看一眼到了哪一步
    var acquire by remember(nas) { mutableStateOf<TvAcquire?>(null) }
    var acquireTask by remember(nas, onlineKey) { mutableStateOf<TvAcquireTask?>(null) }
    var acquiring by remember(nas, onlineKey) { mutableStateOf(false) }
    LaunchedEffect(nas, onlineKey, playback.title, playback.artist) {
        if (nas == null || onlineKey == null) return@LaunchedEffect
        var retries = 0
        while (true) {
            try {
                val a = withContext(Dispatchers.IO) { nas.acquire() }
                acquire = a
                acquireTask = a.tasks.firstOrNull { it.key == onlineKey }
                    ?: a.tasks.firstOrNull { it.title.equals(playback.title, true) && it.artist.equals(playback.artist, true) }
                retries = 0
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (acquire == null && retries < 2) {
                    retries++
                    delay(2_000)
                    continue
                }
                return@LaunchedEffect
            }
            if (acquireTask?.active != true) return@LaunchedEffect
            delay(3_000)
        }
    }
    var acquirePoll by remember(nas, onlineKey) { mutableIntStateOf(0) }
    LaunchedEffect(acquirePoll) {
        if (acquirePoll == 0 || nas == null) return@LaunchedEffect
        var misses = 0
        while (acquireTask?.active == true && misses < 20) {
            delay(3_000)
            try {
                val a = withContext(Dispatchers.IO) { nas.acquire() }
                acquire = a
                // 任务被清掉或挤出列表就不再问了，不能拿着旧的「进行中」一直轮询
                acquireTask = a.tasks.firstOrNull { t -> t.id == acquireTask?.id }
                misses = 0
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { misses++ }
        }
        if (acquireTask?.status == "done") libraryChanged()
    }
    fun download() {
        if (nas == null || onlineKey == null || acquiring) return
        val task = acquireTask
        if (task != null && task.status != "failed") { notice = "《${playback.title}》${task.label}"; return }
        acquiring = true
        scope.launch {
            try {
                val song = NasTrack(0, playback.title, playback.artist, playback.album, "", 0, online = onlineKey, source = playback.source, byName = playback.byName)
                val (t, a) = withContext(Dispatchers.IO) { nas.enqueueAcquire(song) }
                acquire = a
                acquireTask = t
                notice = if (t?.status == "existed") "《${playback.title}》曲库里已经有了" else "《${playback.title}》已加入转存队列"
                acquirePoll++
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { notice = e.tvMessage("暂时加不进转存队列") }
            finally { acquiring = false }
        }
    }
    // What the song really plays as; an online song's bit rate is known once its stream was fetched.
    var tech by remember(nasKey, nas) { mutableStateOf(nasKey?.let { nas?.techCache?.get(it) }) }
    LaunchedEffect(nasKey, nas) {
        if (nas == null || nasKey == null) return@LaunchedEffect
        nas.techCache.get(nasKey)?.let { cached ->
            tech = cached
            if (cached.known || nasKey.toLongOrNull() != null) return@LaunchedEffect
        }
        repeat(4) {
            try {
                val fetched = withContext(Dispatchers.IO) { nas.tech(nasKey) }
                nas.techCache.put(nasKey, fetched)
                tech = fetched
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* the badge is only shown when known */ }
            if (tech?.known == true || nasKey.toLongOrNull() != null) return@LaunchedEffect
            delay(4000)
        }
    }
    fun swap(v: TvVersion) {
        val i = player.currentMediaItemIndex
        val at = player.currentPosition.coerceAtLeast(0)
        player.addMediaItem(i + 1, v.track.mediaItem(false))
        player.seekTo(i + 1, at)
        player.removeMediaItem(i)
        notice = "已换成${tvSourceName(v.track.source.ifBlank { if (v.track.id > 0) "library" else "" }, v.track.origin.ifBlank { v.tech.upstream })} ${v.tech.shown}"
        close()
    }
    var remoteWords by remember(nasKey, nas) { mutableStateOf(nasKey?.let { nas?.lyricCache?.get(it) }) }
    var loadingLyrics by remember(nasKey, nas) { mutableStateOf(nasKey != null && remoteWords == null) }
    var offset by remember(nasKey, nas) { mutableLongStateOf(remoteWords?.offset ?: 0L) }
    var saved by remember(nasKey, nas) { mutableLongStateOf(offset) }
    var edited by remember(nasKey, nas) { mutableStateOf(false) }
    LaunchedEffect(nasKey, nas, offline) {
        if (offline) {
            loadingLyrics = false
            if (nasTrack != null && nas != null && !edited && remoteWords == null) {
                val localWords = withContext(Dispatchers.IO) { orNull { nas.lyrics(nasTrack) } }
                if (localWords != null && !edited) { remoteWords = localWords; offset = localWords.offset; saved = offset }
            }
            return@LaunchedEffect
        }
        if (nasKey == null || nas == null) { loadingLyrics = false; return@LaunchedEffect }
        // 命中缓存时先显示，再同步网页端的修改。迟到的读取不能覆盖用户刚选的歌词或偏移。
        // Asked again after a failure, as a slow server or platform may answer the next time.
        for (attempt in 0 until 3) {
            try {
                val fetched = withContext(Dispatchers.IO) { if (nasTrack != null) nas.lyrics(nasTrack) else nas.onlineLyrics(nasKey) }
                if (!edited) {
                    nas.lyricCache.put(nasKey, fetched)
                    remoteWords = fetched
                    offset = fetched.offset
                    saved = fetched.offset
                }
                break
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (attempt < 2) delay(2_000L * (attempt + 1)) /* Lyrics never block playback. */ }
        }
        loadingLyrics = false
    }
    val lyrics = if (local != null) remember(context, local.id) { loadLyrics(context, local) } else remoteWords?.lines.orEmpty()
    // The offset belongs to the song and is kept by the server, so every screen shows it alike.
    // The old setting for all songs on this television is gone.
    LaunchedEffect(Unit) { context.getSharedPreferences("lyrics", Context.MODE_PRIVATE).edit().remove("tv_offset").apply() }
    LaunchedEffect(nas, nasTrack, offset) {
        if (nas == null || nasTrack == null || offset == saved) return@LaunchedEffect
        delay(700) // one write after the presses stop
        for (attempt in 0 until 3) {
            try {
                val kept = withContext(Dispatchers.IO) { nas.setLyricsOffset(nasTrack, offset) }
                saved = kept
                remoteWords?.copy(offset = kept)?.let { updated ->
                    remoteWords = updated
                    nas.lyricCache.put(nasTrack.toString(), updated)
                }
                if (kept != offset) offset = kept
                return@LaunchedEffect
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e is TvHttpError && e.status in 400..499) { notice = e.tvMessage("这首歌的歌词偏移没存上"); return@LaunchedEffect }
                delay(1_500L * (attempt + 1))
            }
        }
        notice = "歌词偏移暂时没存上，网络好了再按一下"
    }
    fun adjust(by: Long) { edited = true; offset = (offset + by).coerceIn(-60_000L, 60_000L) }
    // 热评：曲库的歌按歌名和歌手找，在线歌再带上它的 key
    val talkOnline = nasKey?.takeIf { it.toLongOrNull() == null }
    val talk = rememberComments(nas, playback.title, playback.artist, talkOnline)
    val afloat by CommentSettings.afloat.collectAsState()
    // 版本、音效、热评和全屏歌词打开后直接停在内容上：正在用的那个、第一条、换歌词的按钮
    fun content(): Boolean = when (panel) {
        PlayerPanel.Versions, PlayerPanel.Sound, PlayerPanel.Comments -> insideFocus.take()
        PlayerPanel.Lyrics -> !loadingLyrics && lyricsSourceFocus.take()
        else -> false
    }
    LaunchedEffect(panel) {
        withFrameNanos {}
        when (panel) {
            PlayerPanel.Main -> {
                landing.close()
                when (from) {
                    PlayerPanel.Queue -> focusFirst(queueFocus, playFocus)
                    PlayerPanel.Lyrics -> focusFirst(lyricsFocus, playFocus)
                    PlayerPanel.Sound -> focusFirst(soundFocus, playFocus)
                    PlayerPanel.Comments -> focusFirst(talkFocus, playFocus)
                    PlayerPanel.Versions -> focusFirst(versionFocus, playFocus)
                    PlayerPanel.Playlists -> focusFirst(playlistFocus, playFocus)
                    else -> playFocus.take()
                }
            }
            PlayerPanel.Queue -> focusFirst(nowFocus, dismiss)
            PlayerPanel.Lyrics -> if (from == PlayerPanel.LyricsSource) {
                from = PlayerPanel.Main
                focusFirst(lyricsSourceFocus, dismiss)
            } else landing.open(::content) { dismiss.take() }
            PlayerPanel.Versions, PlayerPanel.Sound, PlayerPanel.Comments -> landing.open(::content) { dismiss.take() }
            else -> dismiss.take()
        }
    }
    LaunchedEffect(panel, loadingLyrics, talk.items.isNotEmpty()) { withFrameNanos {}; landing.land(::content) }
    // 开着的时候换了歌，内容整个重来，拿着焦点的那一行没了：当作重新打开。内容还在（音效、歌词已备好）就不动
    val wasInside = remember(nasKey) { inside[0] }
    LaunchedEffect(nasKey) {
        withFrameNanos {}
        if (wasInside && !inside[0] && panel != PlayerPanel.Main) landing.open(::content) { dismiss.take() }
    }
    val bitmap = rememberSongArt(nas, playback.cover, playback.title, playback.artist, playback.album, large = true, quick = false)
    val seed = playback.album.ifBlank { playback.title }
    val tone = remember(bitmap, seed) { coverTone(bitmap, seed) }
    val seek: (Long) -> Unit = { target -> if (playback.seekable) player.seekTo(target.coerceIn(0, playback.duration.coerceAtLeast(0))) }
    val status = when {
        waiting -> "没网，这些歌没存，连上就接着放"
        playback.failed -> "播放失败，可以重试"
        playback.state == Player.STATE_BUFFERING -> "正在缓冲"
        playback.playing -> "正在播放"
        playback.state == Player.STATE_ENDED -> "已播完"
        playback.state == Player.STATE_IDLE -> "等待播放"
        else -> "已暂停"
    }
    val preset by SoundSettings.preset.collectAsState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 580.dp
        val short = maxHeight < 450.dp
        val wideTitle = maxWidth >= 800.dp
        val car = LocalCarFrame.current
        val low = car?.low == true
        val tall = car?.tall == true
        val gutter = gutterOf(maxWidth, .075f, car)
        val coverSide = if (tall) minOf(maxWidth * .62f, maxHeight * .34f) else minOf(maxWidth * .33f, maxHeight * .50f)
        val index by remember(lyrics, position, offset) { derivedStateOf { lineIndex(lyrics, position.longValue + offset) } }
        val visible = stageVisible(mvShown)
        val effects = LocalGlassEffects.current
        val pace = LocalFrames.current?.motion
        DisposableEffect(pace, playback.mediaId, playback.itemIndex) {
            pace?.interrupt(retry = true)
            onDispose { pace?.interrupt() }
        }
        DisposableEffect(pace, style, stageOpen, panel, visible, playback.playing) {
            pace?.style = style
            pace?.interrupt()
            onDispose {}
        }
        val hasCover = panel == PlayerPanel.Main || (!tall && (panel == PlayerPanel.Lyrics || panel == PlayerPanel.Queue))
        val hasWave = hasCover && !low && panel != PlayerPanel.Queue
        val reactive = (hasCover && effects && style.cover != StageCover.Original) || (hasWave && style.wave.usesBands)
        val showTime = panel == PlayerPanel.Main || panel == PlayerPanel.Lyrics
        // 队列等面板没有进度时钟，仍需统计正在绘制的背景和唱片。
        val motion = rememberStageMotion(visible && reactive, playback.playing,
            hasCover && effects && style.cover == StageCover.Vinyl, sample = !stageOpen && !showTime)
        MotionTick(visible && showTime && playback.playing, interval = 31_000_000L, sample = !stageOpen, media = true) {
            position.longValue = player.currentPosition.coerceAtLeast(0)
        }
        PlayerScene(style.scene, bitmap, tone, playback.playing && visible, sample = !stageOpen)
        Column(Modifier.fillMaxSize().padding(horizontal = gutter, vertical = if (short) 10.dp else 17.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlyphButton(
                        when (panel) {
                            PlayerPanel.Main -> "返回曲库"
                            PlayerPanel.LyricsSource -> "返回歌词"
                            else -> "返回此刻"
                        },
                        TvGlyph.Back,
                        if (panel == PlayerPanel.Main) Modifier else Modifier.focusRequester(dismiss).onFocusChanged { landing.holding(it.isFocused) },
                        size = 34.dp,
                        onClick = if (panel == PlayerPanel.Main) back else ::close,
                    )
                    if (wideTitle) Box(Modifier.graphicsLayer { alpha = 0.68f }) { LivingBrand(running = playback.playing) }
                }
                Row(Modifier.weight(1f).then(if (panel == PlayerPanel.Lyrics) Modifier.onFocusChanged { inside[0] = it.hasFocus } else Modifier).focusBleed().horizontalScroll(rememberScrollState()).padding(horizontal = FocusBleed), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    if (panel == PlayerPanel.Main) {
                        GlyphButton(if (favorite == true) "取消收藏" else "收藏", TvGlyph.Favorite,
                            size = 34.dp,
                            selected = favorite == true, enabled = nas != null && nasKey != null && !writing, onClick = ::saveFavorite)
                        if (nas != null && nasKey != null) TopTool("歌单", TvGlyph.Add, Modifier.focusRequester(playlistFocus)) {
                            playlistSong = PlaylistSong(if (nasTrack != null) SongRef(nasTrack) else SongRef(0, nasKey, playback.title, playback.artist, playback.album), playback.title)
                            panel = PlayerPanel.Playlists
                        }
                        if (mvHere) TopTool("MV", TvGlyph.Film, Modifier.focusRequester(mvFocus).onFocusChanged { onMv = it.hasFocus }) {
                            mv?.open(MvSong(nasTrack!!, playback.title, playback.artist, playback.album, playback.cover), player = true)
                        }
                        // 在线歌能下到曲库时才出现；下着的时候字换成到了哪一步
                        val task = acquireTask
                        if (onlineKey != null && (task != null || acquire?.let { it.on && it.ready } == true))
                            TopTool(when { acquiring -> "加入中"; task == null -> "转存"; task.status == "failed" -> "重试转存"; else -> task.label },
                                TvGlyph.Download, accent = task?.status == "failed", onClick = ::download)
                        tech?.let { t -> if (t.label.isNotBlank()) TopTool("版本", TvGlyph.Queue, Modifier.focusRequester(versionFocus)) { panel = PlayerPanel.Versions } }
                        TopTool(if (preset == "off") "音效" else eqPreset(preset).label, TvGlyph.Volume, Modifier.focusRequester(soundFocus)) { panel = PlayerPanel.Sound }
                        if (talk.items.isNotEmpty()) TopTool("热评", TvGlyph.Talk, Modifier.focusRequester(talkFocus)) { panel = PlayerPanel.Comments }
                        TopTool("舞台", TvGlyph.Screen, Modifier.focusRequester(stageFocus)) { stageOpen = true }
                        TopTool("全屏", TvGlyph.Lyrics, Modifier.focusRequester(lyricsFocus)) { panel = PlayerPanel.Lyrics }
                    } else if (panel == PlayerPanel.Lyrics) {
                        if (lyrics.isNotEmpty()) {
                            Text(when {
                                offset == 0L -> "这首歌未调整"
                                offset > 0 -> "这首歌提前 ${offsetText(offset)}"
                                else -> "这首歌延后 ${offsetText(-offset)}"
                            } + if (nasTrack != null && offset != saved) " · 保存中" else "", color = Muted, fontSize = 13.sp)
                            TopTool("延后 0.1s", null) { adjust(-100) }
                            TopTool("提前 0.1s", null, Modifier.focusRequester(adjustFocus)) { adjust(100) }
                            if (offset != 0L) TopTool("还原", null) { adjustFocus.take(); adjust(-offset) } // 按下后这个键就没了
                        }
                        if (nas != null && nasKey != null) TopTool("换歌词", TvGlyph.Lyrics, Modifier.focusRequester(lyricsSourceFocus)) { panel = PlayerPanel.LyricsSource }
                    }
                }
            }
            when (panel) {
                PlayerPanel.Playlists -> Box(Modifier.weight(1f).fillMaxWidth().padding(top = 18.dp)) {
                    val song = playlistSong
                    if (nas != null && song != null) TvPlaylistPicker(nas, song) { message ->
                        notice = message
                        libraryChanged()
                        close()
                    }
                }
                PlayerPanel.Versions -> Box(Modifier.weight(1f).fillMaxWidth().padding(top = 18.dp), contentAlignment = Alignment.TopCenter) {
                    if (nas != null) VersionsPanel(nas, playback.title, playback.artist, nasKey.orEmpty(), Modifier.widthIn(max = 860.dp).fillMaxWidth().onFocusChanged { inside[0] = it.hasFocus }, insideFocus, { landing.land(::content) }, ::swap)
                }
                PlayerPanel.Sound -> Box(Modifier.weight(1f).fillMaxWidth().padding(top = 18.dp), contentAlignment = Alignment.TopStart) {
                    SoundPanel(short, insideFocus, Modifier.widthIn(max = 720.dp).onFocusChanged { inside[0] = it.hasFocus })
                }
                PlayerPanel.Comments -> Box(Modifier.weight(1f).fillMaxWidth().padding(top = 18.dp), contentAlignment = Alignment.TopCenter) {
                    if (nas != null) CommentsPanel(nas, playback.title, playback.artist, talkOnline, talk, Modifier.widthIn(max = 980.dp).onFocusChanged { inside[0] = it.hasFocus }, top = insideFocus) {
                        TvButton("飘在画面上", selected = afloat, glyph = TvGlyph.Talk) { CommentSettings.choose(context, !afloat) }
                    }
                }
                PlayerPanel.Lyrics -> FullLyrics(lyrics, position, offset, playback, bitmap, seed, loadingLyrics, short, Modifier.weight(1f).fillMaxWidth(), style, motion, visible)
                PlayerPanel.LyricsSource -> Box(Modifier.weight(1f).fillMaxWidth().padding(top = 18.dp), contentAlignment = Alignment.TopCenter) {
                    if (nas != null && nasKey != null) {
                        TvLyricsSourcePanel(
                            nas = nas,
                            trackId = nasTrack,
                            onlineKey = onlineKey,
                            songTitle = playback.title,
                            modifier = Modifier.widthIn(max = 920.dp),
                            onPicked = { updated, msg ->
                                edited = true
                                saved = updated.offset
                                offset = updated.offset
                                nas.lyricCache.put(nasKey, updated)
                                remoteWords = updated
                                notice = msg
                                from = PlayerPanel.LyricsSource
                                panel = PlayerPanel.Lyrics
                            },
                        )
                    }
                }
                else -> {
                    // 封面和右边的字；车机竖屏改成上下排，别的都是左右排
                    val art: @Composable () -> Unit = {
                    Box(contentAlignment = Alignment.Center) {
                        PlayerCover(seed, bitmap, tone, Modifier.heightIn(max = coverSide).aspectRatio(1f, matchHeightConstraintsFirst = true),
                            20, if (short) 22.dp else 40.dp, style.cover, motion, playback.playing && visible)
                        // 气泡从封面下沿浮起，到封面上方淡掉；看排队时不冒，免得压住列表
                        if (panel == PlayerPanel.Main && !short && afloat && visible) CommentBubbles(talk.items, Modifier.matchParentSize(), playback.playing)
                    }
                    }
                    val words: @Composable (Modifier) -> Unit = { room ->
                    Column(room, verticalArrangement = Arrangement.Top) {
                        if (panel == PlayerPanel.Queue) {
                            Text("播放队列", color = Ink, fontFamily = FontFamily.SansSerif, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                            Text("${playback.items.size} 首", Modifier.padding(top = 4.dp, bottom = 8.dp), color = Muted, fontSize = 14.sp)
                            QueuePanel(playback, player.modeName(), nas, nowFocus) { i ->
                                player.seekToDefaultPosition(i)
                                if (car != null && player.playbackState == Player.STATE_IDLE) player.prepare()
                                player.play()
                                close()
                            }
                        } else {
                            // 歌名一行，歌手、专辑和音质一行，其余都给歌词。
                            FitText(playback.title.ifBlank { "等待播放" }, Modifier.padding(top = if (short) 2.dp else 8.dp), color = Ink, fontFamily = FontFamily.SansSerif,
                                fontSize = when { short -> 24.sp; compact -> 30.sp; else -> 44.sp }, lineHeight = when { short -> 29.sp; compact -> 36.sp; else -> 52.sp },
                                fontWeight = FontWeight.SemiBold, letterSpacing = (-.5).sp)
                            val credit = listOf(playback.artist, playback.album).filter { it.isNotBlank() }.joinToString("  ·  ")
                            val stored = tech
                            val quality = stored?.takeIf { it.label.isNotBlank() }
                            // 在线歌显示原始平台（Subsonic 叠右下角角标）；曲库歌按 /api/tech 标出真实存放来源（飞牛/文件夹/媒体服务器/曲库）
                            val from = playedFrom(onlineKey, playback.source, playback.origin, stored)
                            if (!low && (credit.isNotBlank() || quality != null || from != null)) Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (credit.isNotBlank()) FitText(credit, Modifier.weight(1f, fill = false), color = Ink.copy(alpha = .70f),
                                    fontSize = if (short) 14.sp else 18.sp)
                                from?.let {
                                    SourceTag(
                                        it.source,
                                        it.origin,
                                        modifier = Modifier.widthIn(max = if (short) 150.dp else 210.dp),
                                        size = if (short) 16.dp else 20.dp,
                                        text = if (short) 12.sp else 14.sp,
                                        color = Ink.copy(alpha = .72f),
                                        brand = it.brand,
                                        label = it.label,
                                    )
                                }
                                // 音质贴在歌手后面，歌手再长也只截歌手，音质整段留着
                                quality?.let { q ->
                                    Text(q.shown, Modifier.clip(RoundedCornerShape(6.dp)).border(1.dp, Ink.copy(alpha = .22f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                        color = when (q.tier) { "hires", "lossless" -> Accent; else -> Ink.copy(alpha = .72f) },
                                        fontSize = if (short) 11.sp else 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                }
                            }
                            LyricFlow(lyrics, index, position, offset, loadingLyrics, tone, Modifier.weight(1f).fillMaxWidth().padding(top = if (short) 6.dp else 14.dp),
                                size = when { short -> 22.sp; compact -> 27.sp; else -> 33.sp }, gap = if (short) 10.dp else 16.dp, lead = .42f, style = style.lyrics, playing = playback.playing)
                        }
                    }
                    }
                    val stage = Modifier.weight(1f).fillMaxWidth().padding(top = if (short) 6.dp else 14.dp, bottom = if (short) 4.dp else 12.dp)
                    if (tall) Column(stage, verticalArrangement = Arrangement.spacedBy(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (panel != PlayerPanel.Queue) art() // 看排队时整块让给列表
                        words(Modifier.weight(1f).fillMaxWidth())
                    } else Row(
                        stage,
                        horizontalArrangement = Arrangement.spacedBy(if (short) 30.dp else 60.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        art()
                        words(Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
            if (panel == PlayerPanel.Main) {
                // Only while music is heard; at rest it would be a row of dots.
                val heard = animateFloatAsState(if (playback.playing) 1f else 0f, tween(500), label = "spectrum shown")
                // The spectrum stands just above the progress line, clear of the fish, and takes no row of
                // its own: that height is the lyrics'. It is reported as no height at all.
                Box(Modifier.fillMaxWidth()) {
                    if (!low) PlayerWave(Modifier.fillMaxWidth().height(if (short) 48.dp else if (compact) 72.dp else 104.dp)
                        .layout { m, c ->
                            val p = m.measure(c)
                            layout(p.width, 0) { p.place(0, (p.height * -.72f).toInt() - (if (short) 10.dp else 14.dp).roundToPx()) }
                        }
                        .graphicsLayer { alpha = heard.value }, style.wave, playback.playing, visible, tone, motion, lerp(Accent, tone, .3f))
                    val buffering = !waiting && playback.state == Player.STATE_BUFFERING
                    FishSeekBar(position, playback.duration, playback.seekable,
                        Modifier.fillMaxWidth().then(if (low) Modifier.height(TouchMin) else Modifier).focusRequester(seekFocus).focusProperties { down = playFocus }, { player.currentPosition }, seek, playing = playback.playing, buffering = buffering)
                }
                Box(Modifier.fillMaxWidth().padding(top = if (short) 2.dp else 6.dp, bottom = if (short) 1.dp else 9.dp)) {
                    val mode = playback.mode
                    val modeGlyph = when (mode) {
                        "one" -> TvGlyph.RepeatOne
                        "shuffle" -> TvGlyph.Shuffle
                        "order" -> TvGlyph.Order
                        else -> TvGlyph.Repeat
                    }
                    val buffering = !waiting && playback.state == Player.STATE_BUFFERING
                    val canPrev = playback.items.isNotEmpty() || !playback.mediaId.isNullOrBlank()
                    val canNext = playback.items.size > 1 || player.hasNextMediaItem()
                    val modeBtnSize = if (short) 34.dp else 38.dp
                    val stepBtnSize = if (short) 38.dp else 44.dp
                    val playBtnSize = if (short) 48.dp else 58.dp
                    ElapsedTime(position, Modifier.align(Alignment.CenterStart).width(56.dp))
                    Row(
                        Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(if (car != null && car.width < 560.dp) 8.dp else if (short) 16.dp else 26.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlyphButton(playModeLabel(mode), modeGlyph, size = modeBtnSize) {
                            val next = nextPlayMode(mode)
                            player.setMode(next)
                            notice = playModeNotice(next)
                        }
                        GlyphButton("上一首", TvGlyph.Previous, size = stepBtnSize, enabled = canPrev) { TvOrder.previous(player) }
                        GlyphButton(if (playback.wantsPlay && playback.state != Player.STATE_ENDED) "暂停" else "播放", if (playback.wantsPlay && playback.state != Player.STATE_ENDED) TvGlyph.Pause else TvGlyph.Play,
                            Modifier.focusRequester(playFocus).focusProperties { if (playback.seekable) up = seekFocus }.liquidHalo(buffering), size = playBtnSize, main = true) {
                            player.togglePlayback(playback, car != null)
                        }
                        GlyphButton("下一首", TvGlyph.Next, size = stepBtnSize, enabled = canNext) { TvOrder.next(player) }
                        GlyphButton("播放队列", TvGlyph.Queue, Modifier.focusRequester(queueFocus), size = modeBtnSize, enabled = playback.items.isNotEmpty()) { panel = PlayerPanel.Queue }
                    }
                    Text(clock(playback.duration), Modifier.align(Alignment.CenterEnd).width(56.dp), color = Ink.copy(alpha = .66f), fontSize = 13.sp, textAlign = TextAlign.End)
                }
            }
        }
        if (stageOpen) StageDialog(style, select = { choice ->
            val next = style.choose(choice)
            if (next != style) {
                style = next
                preferences.save(next)
            }
        }) {
            stageOpen = false
            stageFocus.take()
        }
        GlassTip(if (notice.isNotBlank() || playback.failed || waiting) notice.ifBlank { status } else "", Modifier.align(Alignment.TopCenter).padding(top = 14.dp))
    }
}

private fun offsetText(ms: Long) = if (ms % 1000 == 0L) "${ms / 1000} 秒" else "%.1f 秒".format(java.util.Locale.ROOT, ms / 1000.0)


/** Every copy of the song there is, each fetched once to read its real quality; one plays from here. */
@Composable
private fun VersionsPanel(nas: NasConnection, title: String, artist: String, current: String, modifier: Modifier, first: FocusRequester, ready: () -> Unit, choose: (TvVersion) -> Unit) {
    var list by remember(title, artist) { mutableStateOf<List<TvVersion>?>(null) }
    var error by remember(title, artist) { mutableStateOf("") }
    LaunchedEffect(title, artist) {
        try { list = withContext(Dispatchers.IO) { nas.versions(title, artist) } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.tvMessage("暂时查不到其它版本") }
    }
    fun keyOf(v: TvVersion) = v.track.online.ifBlank { v.track.id.toString() }
    // 先停在正在用的那个；没列出来就停在第一个。它可能在屏幕外，先滚到再停
    val at = list.orEmpty().indexOfFirst { keyOf(it) == current }.coerceAtLeast(0)
    val rows = rememberLazyListState()
    LaunchedEffect(list) {
        if (list.isNullOrEmpty()) return@LaunchedEffect
        rows.scrollToItem((at - 1).coerceAtLeast(0))
        withFrameNanos {}
        ready()
    }
    Column(modifier) {
        Text("换个版本", color = Ink, fontFamily = FontFamily.SansSerif, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
        Text(when {
            error.isNotBlank() -> error
            list == null -> "正在问曲库和各个平台"
            list!!.isEmpty() -> "曲库和平台都没有同名同歌手的版本"
            else -> "按实际格式和码率标出，选一个从当前进度接着放"
        }, Modifier.padding(top = 4.dp, bottom = 8.dp), color = Muted, fontSize = 14.sp)
        LazyColumn(state = rows, contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            keyedItemsIndexed(list.orEmpty(), key = { _, v -> v.track.online.ifBlank { "t${v.track.id}" } }) { i, v ->
                val on = keyOf(v) == current
                FerryTile(Modifier.fillMaxWidth().then(if (i == at) Modifier.focusRequester(first) else Modifier), { if (!on && v.error.isBlank()) choose(v) }, selected = on) {
                    Row(Modifier.padding(horizontal = 13.dp, vertical = 11.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val verSrc = v.track.source.ifBlank { if (v.track.id > 0) "library" else "" }
                        val verOrigin = v.track.origin.ifBlank { v.tech.upstream }
                        if (verSrc.isNotBlank()) SourceIcon(verSrc, verOrigin, 22.dp)
                        Column(Modifier.weight(1f)) {
                            FitText(listOf(v.track.title, v.track.artist).filter { it.isNotBlank() }.joinToString("  ·  "), color = if (on) CurrentTrackInk else Ink, fontSize = 18.sp)
                            FitText(listOf(tvSourceVia(verSrc, verOrigin), v.track.album, if (v.track.duration > 0) clock(v.track.duration) else "", v.error).filter { it.isNotBlank() }.joinToString("  ·  "), color = Muted, fontSize = 13.sp)
                        }
                        Text(if (v.error.isNotBlank()) "放不了" else v.tech.shown.ifBlank { "—" }, color = when (v.tech.tier) { "hires", "lossless" -> Accent; else -> Ink.copy(alpha = .8f) }, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        if (on) Text("在放", color = CurrentTrackInk, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun QueuePanel(playback: Playback, mode: String, nas: NasConnection?, first: FocusRequester, choose: (Int) -> Unit) {
    val list = rememberLazyListState()
    // 和各端一样：在放的这首，再按 ListRules 列「接下来」，一次 ListRules.PAGE 首
    var shown by remember { mutableIntStateOf(ListRules.PAGE) }
    val coming = remember(playback.items.size, playback.itemIndex, mode) { ListRules.upcoming(playback.items.size, playback.itemIndex, mode) }
    val rows = listOfNotNull(playback.itemIndex.takeIf { it in playback.items.indices }) + coming.take(shown)
    // 在放的和后面几首在线歌：开着时隔几秒问一次备好了没有、实际用哪一份
    var prep by remember { mutableStateOf<Map<String, TvPrep>>(emptyMap()) }
    val ask = playback.items.drop(playback.itemIndex.coerceAtLeast(0)).take(12).mapNotNull { item ->
        item.identity?.takeIf { it.toLongOrNull() == null }?.let { Triple(it, item.mediaMetadata.title?.toString().orEmpty(), item.mediaMetadata.artist?.toString().orEmpty()) }
    }
    LaunchedEffect(nas, ask) {
        if (nas == null || ask.isEmpty()) return@LaunchedEffect
        while (true) {
            try { prep = withContext(Dispatchers.IO) { nas.prepared(ask) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
            delay(4_000)
        }
    }
    // 再显示一批以后，焦点落到新出来的第一首
    var fresh by remember { mutableIntStateOf(-1) }
    val freshFocus = remember { FocusRequester() }
    LaunchedEffect(fresh) { if (fresh >= 0) { withFrameNanos {}; freshFocus.take() } }
    LazyColumn(state = list, contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        keyedItemsIndexed(rows, key = { _, i -> i }) { at, i ->
            val item = playback.items[i]
            val current = i == playback.itemIndex
            val p = item.identity?.let { prep[it] }
            val extras = item.mediaMetadata.extras
            val source = p?.source?.ifBlank { null } ?: extras?.getString("source").orEmpty()
            val origin = if (p?.source.isNullOrBlank()) extras?.getString("origin").orEmpty() else p!!.origin
            FerryTile(Modifier.fillMaxWidth().then(when (at) { 0 -> Modifier.focusRequester(first); fresh -> Modifier.focusRequester(freshFocus); else -> Modifier }), { choose(i) }, selected = current) {
                Row(Modifier.padding(horizontal = 13.dp, vertical = 11.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (current) "▶" else "${i + 1}", Modifier.widthIn(min = 24.dp), color = if (current) CurrentTrackInk else Muted, fontSize = 15.sp)
                    Column(Modifier.weight(1f)) {
                        TrackTitle(item.mediaMetadata.title?.toString().orEmpty(), current, current && playback.playing, 18.sp)
                        item.mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() }?.let { FitText(it, color = Muted, fontSize = 13.sp) }
                    }
                    if (source.isNotBlank() && item.identity?.toLongOrNull() == null) SourceTag(source, origin)
                    p?.state?.let { prepLabel(it) }?.let { (text, tone) ->
                        Text(text, Modifier.clip(RoundedCornerShape(50)).background(tone.copy(alpha = .16f)).padding(horizontal = 8.dp, vertical = 2.dp),
                            color = tone, fontSize = 12.sp)
                    }
                }
            }
        }
        if (coming.size > shown) item(key = "more") {
            FerryTile(Modifier.fillMaxWidth(), { fresh = rows.size; shown += ListRules.PAGE }) {
                Text("还有 ${coming.size - shown} 首，再显示 ${minOf(ListRules.PAGE, coming.size - shown)} 首", Modifier.padding(horizontal = 13.dp, vertical = 11.dp), color = Muted, fontSize = 15.sp)
            }
        }
    }
}

/** 预载情况的字和颜色。 */
private fun prepLabel(state: String): Pair<String, Color>? = when (state) {
    "ready" -> "已备好" to Color(0xFF96EBC8)
    "asking" -> "在准备" to Muted
    "dead" -> "放不了" to Color(0xFFFFAA96)
    else -> null
}

internal fun loadLyrics(context: Context, track: DemoTrack): List<LyricLine> =
    context.resources.openRawResource(track.lyrics).bufferedReader().use { readLyrics(it.readText()) }

/**
 * 全屏歌词: the whole song scrolls by itself so the line being sung sits a little above the middle,
 * large and lit; the song, its cover and the 小鱼 line stay small at the side.
 */
@Composable
internal fun FullLyrics(lines: List<LyricLine>, position: LongState, offset: Long, playback: Playback, bitmap: android.graphics.Bitmap?,
                       seed: String, loading: Boolean, short: Boolean, modifier: Modifier,
                       style: StageStyle = StageStyle(), motion: StageMotion = remember { StageMotion() }, animate: Boolean = true) {
    val index by remember(lines, position, offset) { derivedStateOf { lineIndex(lines, position.longValue + offset) } }
    val car = LocalCarFrame.current
    val side = (if (short) 170.dp else 230.dp).let { if (car == null) it else minOf(it, car.height * .36f) }
    Row(modifier.padding(top = if (short) 8.dp else 14.dp), horizontalArrangement = Arrangement.spacedBy(if (short) 24.dp else 44.dp)) {
        // 竖屏整块都给歌词
        if (car?.tall != true) Column(Modifier.width(side).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
            val tone = remember(bitmap, seed) { coverTone(bitmap, seed) }
            PlayerCover(seed, bitmap, tone, Modifier.fillMaxWidth().aspectRatio(1f), 16, 26.dp, style.cover, motion)
            FitText(playback.title, color = Ink, fontFamily = FontFamily.SansSerif, fontSize = if (short) 18.sp else 22.sp, fontWeight = FontWeight.SemiBold)
            if (playback.artist.isNotBlank()) FitText(playback.artist, color = Ink.copy(alpha = .7f), fontSize = 14.sp)
            FishTrack(position, playback.duration, Modifier.fillMaxWidth(), playing = playback.playing, fish = 20.dp)
            if (car?.low != true) PlayerWave(Modifier.fillMaxWidth().height(34.dp), style.wave, playback.playing, animate,
                tone, motion, Accent, points = 16)
        }
        LyricFlow(lines, index, position, offset, loading, Accent, Modifier.weight(1f).fillMaxHeight(), size = if (short || car?.slim == true) 32.sp else 44.sp, gap = if (short) 10.dp else 16.dp, lead = .38f, style = style.lyrics, playing = playback.playing)
    }
}

internal enum class StageLyrics(override val id: String, override val label: String) : StageChoice {
    Classic("classic", "居中"), Left("left", "左对齐"), Large("stage", "大字"), Air("air", "轻盈"),
}

/**
 * The song's lines flowing past by themselves: the line being sung is large, warm and lit, the
 * rest fade with their distance and towards both edges. Every change is a layer property
 * (alpha, scale), so nothing is laid out again while it moves.
 */
@Composable
internal fun LyricFlow(lines: List<LyricLine>, index: Int, position: LongState, offset: Long, loading: Boolean, tone: Color, modifier: Modifier,
                      size: androidx.compose.ui.unit.TextUnit, gap: androidx.compose.ui.unit.Dp, lead: Float,
                      style: StageLyrics = StageLyrics.Left, playing: Boolean = true) {
    val centered = style != StageLyrics.Left
    val large = style == StageLyrics.Large
    val air = style == StageLyrics.Air
    val font = when { large -> size * 1.21f; air -> size * .91f; else -> size }
    val spacing = when { large -> gap * 1.17f; air -> gap * .83f; else -> gap }
    BoxWithConstraints(modifier) {
        if (lines.isEmpty()) {
            Text(if (loading) "歌词读取中…" else "这首歌没有同步歌词", Modifier.align(if (centered) Alignment.Center else Alignment.CenterStart), color = Muted, fontSize = font * .72f)
            return@BoxWithConstraints
        }
        val list = androidx.compose.runtime.key(style) { rememberLazyListState(if (centered) index.coerceAtLeast(0) else 0) }
        val rest by remember(lines, position, offset, index) { derivedStateOf { restAt(lines, index, position.longValue + offset) } }
        // During an interlude the coming line takes the lit place, with its dots.
        val focus = rest?.next ?: index
        // 折行和译文也计入当前句的实测高度；原来的左对齐继续用原锚点。
        var activeHeight by remember { mutableIntStateOf(0) }
        val room = with(LocalDensity.current) { activeHeight.toDp() }
        val top = if (centered && activeHeight > 0) ((maxHeight - room) / 2).coerceAtLeast(0.dp) else maxHeight * lead
        val tail = (maxHeight - top - if (centered) 0.dp else 40.dp).coerceAtLeast(0.dp)
        var jump by remember(lines) { mutableStateOf(LyricJump(0, 0f, 0, 0L)) }
        // 车机上手指能翻歌词，松手几秒后回到正在唱的那句；电视上一直是 false
        val hands = LocalCarFrame.current != null
        val dragged by list.interactionSource.collectIsDraggedAsState()
        var browsing by remember(lines) { mutableStateOf(false) }
        LaunchedEffect(dragged) {
            if (!hands) return@LaunchedEffect
            if (dragged) browsing = true else if (browsing) { delay(4_000); browsing = false }
        }
        LaunchedEffect(focus, lines, browsing, style) {
            if (browsing) return@LaunchedEffect
            val to = focus.coerceAtLeast(0)
            val first = list.firstVisibleItemIndex
            val seen = list.layoutInfo.visibleItemsInfo
            val from = seen.firstOrNull { it.index == first }
            val target = seen.firstOrNull { it.index == to }
            if (from == null || target == null || kotlin.math.abs(first - to) > 8) {
                if (kotlin.math.abs(first - to) > 8) list.scrollToItem(to) else list.animateScrollToItem(to)
                return@LaunchedEffect
            }
            // The list jumps at once and every line is carried from where it was, the upper ones
            // first, so the lines settle one after another like a sheet of paper.
            val px = (target.offset - from.offset - list.firstVisibleItemScrollOffset).toFloat()
            if (px == 0f) return@LaunchedEffect
            jump = LyricJump(jump.seq + 1, px, to, System.currentTimeMillis())
            list.scrollToItem(to)
        }
        val sung = remember(tone) { lerp(Color(0xFFFFD9B8), tone, .18f) }
        val inset = if (centered) (top / maxHeight.coerceAtLeast(1.dp)).coerceIn(.05f, .30f) else .30f
        // 换句时各行独立平移，字形也可能伸出行框。等整列画完再渐隐，避免按行裁掉笔画。
        val fade = remember(inset) { Brush.verticalGradient(0f to Color.Transparent, inset to Color.Black, 1f - inset to Color.Black, 1f to Color.Transparent) }
        LazyColumn(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(fade, blendMode = BlendMode.DstIn)
            },
            state = list, userScrollEnabled = hands,
            contentPadding = PaddingValues(top = top, bottom = tail),
            verticalArrangement = Arrangement.spacedBy(spacing)) {
            keyedItemsIndexed(lines, key = { i, _ -> i }) { i, line ->
                val distance = kotlin.math.abs(i - focus.coerceAtLeast(0))
                val lit = i == index && rest == null
                val coming = rest?.next == i
                val alpha by animateFloatAsState(when { lit -> 1f; browsing -> .74f; coming -> .9f; distance == 1 -> if (air) .56f else .62f; distance == 2 -> .48f; distance == 3 -> .36f; else -> .26f }, tween(360), label = "lyric alpha")
                val scale by animateFloatAsState(when { lit -> 1f; large -> .63f; air -> .89f; else -> .80f }, tween(420), label = "lyric scale")
                // Further lines go soft; a layer effect, so only on Android 12 and later.
                val blur by animateFloatAsState(if (centered || lit || coming || browsing) 0f else minOf(distance, 3) * 1.1f, tween(480), label = "lyric blur")
                val carry = remember(jump.seq) { Animatable(if (System.currentTimeMillis() - jump.at < 400) 1f else 0f) }
                LaunchedEffect(jump.seq) {
                    if (carry.value == 0f) return@LaunchedEffect
                    delay((i - jump.to + 2).coerceIn(0, 9) * 42L)
                    carry.animateTo(0f, spring(dampingRatio = .8f, stiffness = 150f))
                }
                val alignment = if (centered) Modifier.fillMaxWidth() else Modifier
                val measure = if (centered && i == focus.coerceAtLeast(0)) Modifier.onSizeChanged { activeHeight = it.height } else Modifier
                Column(alignment.then(measure).graphicsLayer {
                    translationY = jump.px * carry.value
                    if (Build.VERSION.SDK_INT >= 31 && blur > .3f) renderEffect = BlurEffect(blur, blur, TileMode.Decal)
                }, horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
                if (coming) RestDots(rest!!, position, offset, font, playing)
                var sweep by remember { mutableStateOf<Pair<TextLayoutResult, List<SweepRow>>?>(null) }
                val ink = if (lit) remember(sung) { SweepInk(sung) } else null
                Text(line.text, alignment.graphicsLayer {
                    this.alpha = alpha; scaleX = scale; scaleY = scale
                    transformOrigin = TransformOrigin(if (centered) .5f else 0f, .5f)
                }.then(if (ink == null) Modifier else Modifier.drawWithContent {
                    val (layout, rows) = sweep ?: return@drawWithContent
                    // The words light up as they are sung: warm behind the front, cool ahead of it,
                    // with a soft edge that moves with the music. Only this line, only a redraw.
                    val soft = this.size.width * .08f + 24f
                    val behind = soft * 2.5f
                    val total = rows.minOfOrNull { it.total }?.coerceAtLeast(1f) ?: 1f
                    drawSweep(layout, rows, edgeProgress(progressOf(lines, i, position.longValue + offset), total, behind, soft),
                        ink, behind, soft)
                }), color = Ink, fontSize = font, lineHeight = font * 1.24f,
                    textAlign = if (centered) TextAlign.Center else TextAlign.Unspecified,
                    letterSpacing = when { large -> .026.em; air -> .008.em; else -> androidx.compose.ui.unit.TextUnit.Unspecified },
                    fontWeight = when { air -> FontWeight.Normal; large && lit -> FontWeight.Bold; lit -> FontWeight.SemiBold; else -> FontWeight.Medium },
                    onTextLayout = { sweep = it to sweepRows(it) })
                }
            }
        }
    }
}


// 逐字歌词需要 33ms 一次的位置，时间读数只在秒数变化时更新，避免整页跟着重组。
@Composable
private fun ElapsedTime(position: LongState, modifier: Modifier) {
    val seconds by remember(position) { derivedStateOf { position.longValue / 1000 } }
    Text(clock(seconds * 1000), modifier, color = Ink.copy(alpha = .66f), fontSize = 13.sp)
}

internal fun clock(ms: Long): String {
    val sec = ms / 1000
    return "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"
}

/** 电视端大屏遥控器歌词多候选来源面板：支持筛选内置/网络、仅搜歌名、查看格式/行数与两行预览、一键切换或恢复自动。 */
@Composable
private fun TvLyricsSourcePanel(
    nas: NasConnection,
    trackId: Long?,
    onlineKey: String?,
    songTitle: String,
    modifier: Modifier = Modifier,
    onPicked: (TrackLyrics, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var loading by remember(trackId, onlineKey) { mutableStateOf(true) }
    var savingId by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("all") }
    var customQuery by remember(trackId, onlineKey) { mutableStateOf<String?>(null) }
    var data by remember(trackId, onlineKey) { mutableStateOf<TvLyricCandidates?>(null) }
    val firstFocus = remember { FocusRequester() }

    LaunchedEffect(trackId, onlineKey, customQuery) {
        loading = true
        error = null
        try {
            data = withContext(Dispatchers.IO) { nas.lyricsCandidates(trackId, onlineKey, customQuery) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "歌词候选读取失败"
        } finally {
            loading = false
        }
    }

    val all = data?.items.orEmpty()
    val builtinCount = all.count { it.origin == "builtin" }
    val onlineCount = all.count { it.origin != "builtin" }
    val shown = when (filter) {
        "builtin" -> all.filter { it.origin == "builtin" }
        "online" -> all.filter { it.origin != "builtin" }
        else -> all
    }
    val selectedId = data?.selected.orEmpty().ifBlank { "auto" }
    LaunchedEffect(loading, shown.size) {
        if (!loading && shown.isNotEmpty()) runCatching { firstFocus.requestFocus() }
    }

    Column(modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(if (LocalCarFrame.current == null) Modifier else Modifier.weight(1f)) {
                Text("选择歌词来源", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (selectedId != "auto" && trackId != null) handText("当前为手动指定 · 按遥控器确认键可随时切换", "当前为手动指定 · 点一下可随时切换") else "自动匹配模式 · 同时展示内置与在线多条候选",
                    color = Muted,
                    fontSize = 13.sp,
                )
            }
            CarRow(8.dp) {
                TvButton("全部 ${all.size}", selected = filter == "all") { filter = "all" }
                TvButton("内置 $builtinCount", selected = filter == "builtin") { filter = "builtin" }
                TvButton("网络 $onlineCount", selected = filter == "online") { filter = "online" }
                if (songTitle.isNotBlank() && customQuery != songTitle) {
                    TvButton("仅搜歌名") { customQuery = songTitle }
                }
                if (trackId != null && selectedId != "auto") {
                    TvButton(if (savingId == "auto") "恢复中…" else "恢复自动") {
                        if (savingId.isNotBlank()) return@TvButton
                        scope.launch {
                            savingId = "auto"
                            try {
                                val res = withContext(Dispatchers.IO) { nas.saveLyricsChoice(trackId, onlineKey, "auto") }
                                onPicked(res, "已恢复自动匹配歌词")
                            } catch (e: Exception) {
                                error = e.message ?: "恢复自动匹配失败"
                            } finally {
                                savingId = ""
                            }
                        }
                    }
                }
            }
        }

        if (error != null) {
            Text(error.orEmpty(), color = Color(0xFFFF9B8A), fontSize = 14.sp)
        }
        if (loading) {
            Text("正在检索内置与各在线平台歌词候选…", color = Muted, fontSize = 16.sp, modifier = Modifier.padding(top = 24.dp))
        } else if (shown.isEmpty()) {
            Text(
                text = if (filter == "builtin") "这首歌暂无内置歌词，请切到「网络」选用在线匹配。" else "没有找到匹配歌词，可按上方「仅搜歌名」重试。",
                color = Muted,
                fontSize = 16.sp,
                modifier = Modifier.padding(top = 24.dp),
            )
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                keyedItemsIndexed(shown, key = { _, c -> c.id }) { idx, c ->
                    val isSel = c.selected || c.id == selectedId
                    FerryTile(
                        modifier = Modifier.fillMaxWidth().then(if (idx == 0) Modifier.focusRequester(firstFocus) else Modifier),
                        selected = isSel,
                        onClick = {
                            if (savingId.isNotBlank()) return@FerryTile
                            scope.launch {
                                savingId = c.id
                                error = null
                                try {
                                    val mode = if (c.origin == "builtin") "builtin" else "online"
                                    val res = withContext(Dispatchers.IO) { nas.saveLyricsChoice(trackId, onlineKey, mode, c) }
                                    onPicked(res, "已切换为「${c.sourceLabel}」歌词")
                                } catch (e: Exception) {
                                    error = e.message ?: "切换歌词失败"
                                } finally {
                                    savingId = ""
                                }
                            }
                        },
                    ) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = listOfNotNull(c.title.ifBlank { null }, c.artist.ifBlank { null }).joinToString(" — ").ifBlank { c.sourceLabel },
                                    color = Ink,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = when {
                                        savingId == c.id -> "应用中…"
                                        isSel -> "✓ 当前使用"
                                        c.durationMs > 0 -> clock(c.durationMs)
                                        else -> ""
                                    },
                                    color = if (isSel) Accent else Muted,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            SourceTag(if (c.source == "local") "library" else c.source, c.originPlatform, size = 15.dp, text = 13.sp, color = Ink.copy(alpha = .72f),
                                label = listOfNotNull(c.sourceLabel, c.formatLabel, "${c.lineCount} 行", c.album.ifBlank { null }).joinToString("  ·  "))
                            if (c.preview.isNotBlank()) {
                                Text(
                                    text = c.preview.replace('\n', ' '),
                                    color = Muted,
                                    fontSize = 13.sp,
                                    maxLines = 2,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 播放页顶上的小工具：平时很淡，不抢封面和歌词。 */
@Composable
private fun TopTool(label: String, glyph: TvGlyph?, modifier: Modifier = Modifier, accent: Boolean = false, onClick: () -> Unit) =
    TvButton(label, modifier, glyph = glyph, look = ButtonLook.Quiet, tone = if (accent) Accent else null, onClick = onClick)

private data class LyricJump(val seq: Int, val px: Float, val to: Int, val at: Long)

/** Three dots that fill while the interlude lasts and breathe with the music; they draw, nothing recomposes. */
@Composable
private fun RestDots(rest: LyricRest, position: LongState, offset: Long, size: androidx.compose.ui.unit.TextUnit, playing: Boolean) {
    val elapsed = rememberClock(playing)
    val dot = with(LocalDensity.current) { (size * .42f).toDp() }
    Box(Modifier.padding(bottom = dot * .6f).width(dot * 4.2f).height(dot * 1.4f).drawBehind {
        val p = ((position.longValue + offset - rest.fromMs).toFloat() / (rest.toMs - rest.fromMs)).coerceIn(0f, 1f)
        val r = dot.toPx() / 2 * (1f + .14f * reverseTween(elapsed.floatValue, 1.3f))
        for (n in 0..2) {
            val lit = (p * 3 - n).coerceIn(0f, 1f)
            drawCircle(Color.White.copy(alpha = .24f + .76f * lit), r, Offset(dot.toPx() * (.7f + n * 1.4f), this.size.height / 2))
        }
    })
}
