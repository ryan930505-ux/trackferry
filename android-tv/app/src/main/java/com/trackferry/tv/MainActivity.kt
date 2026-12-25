package com.trackferry.tv

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.core.content.ContextCompat
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

class MainActivity : ComponentActivity() {
    private enum class Page { Loading, Setup, Connection, Library, Player, Demo, Follow }
    private var page by mutableStateOf(Page.Loading)
    /** 跟随显示：这台电视不出声，跟着哪台设备显示歌词（#57）。 */
    private var following by mutableStateOf<FollowTarget?>(null)
    private var picking by mutableStateOf(false)
    /** The opening plays once per launch, over the app that loads underneath. */
    private var intro by mutableStateOf(false)
    private var nas by mutableStateOf<NasConnection?>(null)
    private var browse = TvBrowseState()
    private var saved by mutableStateOf<TvLink?>(null)
    private var saveFailed by mutableStateOf(false)
    /** Pairing through this address, from the connection page. */
    private var pairAt by mutableStateOf<Server?>(null)
    private val credentials by lazy { TvCredentials(applicationContext) }
    private var connection: ListenableFuture<MediaController>? = null
    private var controller by mutableStateOf<MediaController?>(null)
    private var connectionFailed by mutableStateOf(false)
    private val deck = TvMvDeck { controller }
    private val mv by lazy { MvHost(this, lifecycleScope, deck) { nas } }
    private var backAt = 0L
    private var backHint: Toast? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Motion.markLaunch()
        intro = savedInstanceState == null
        ScreenSettings.load(this)
        CommentSettings.load(this)
        TvBrand.init(this)
        setContent {
            val ownStage = page == Page.Library || page == Page.Player || page == Page.Demo || page == Page.Follow
            TrackFerryScreen(backdrop = !ownStage) { CompositionLocalProvider(LocalMvHost provides mv) {
                val player = controller
                KeepAwakeWhilePlaying(player)
                BackHandler(page == Page.Library || page == Page.Setup) {
                    if (page == Page.Setup && nas != null) page = Page.Connection
                    else leave()
                }
                BackHandler(page == Page.Connection) { page = Page.Library }
                BackHandler(page == Page.Player || page == Page.Demo) { backFromPlayer() }
                BackHandler(page == Page.Follow) { page = Page.Library }
                when {
                    player == null && connectionFailed -> TvButton("重新连接播放器", onClick = ::connect)
                    player == null || page == Page.Loading -> Text("正在连接播放器…", color = Muted, fontSize = 20.sp)
                    // 已连上时这里是重新配对：走完整的配对流程
                    page == Page.Setup -> TvSetupScreen(::paired, { startDemo(player) }, if (nas != null) null else saved, ::forget,
                        onBack = if (nas != null) ({ pairAt = null; page = Page.Connection }) else null, start = pairAt)
                    page == Page.Connection -> nas?.let { current ->
                        TvConnectionScreen(current, onBack = { page = Page.Library }, repair = { pairAt = null; page = Page.Setup },
                            repairAt = { pairAt = it; page = Page.Setup }, forget = ::forget)
                    } ?: run { page = Page.Setup }
                    page == Page.Library -> nas?.let { current ->
                        TvLibraryScreen(current, browse, ::startNas, player,
                            { page = Page.Player },
                            { page = Page.Connection }, ::forget, follow = { picking = true })
                    }
                    page == Page.Follow -> {
                        val current = nas
                        val target = following
                        if (current != null && target != null) TvFollowScreen(current, target, onSwitch = { picking = true }, onExit = { page = Page.Library })
                        else page = Page.Library
                    }
                    else -> PlayerScreen(player, ::backFromPlayer) { browse.shelf = null; browse.tracks = null }
                }
                if (picking) nas?.let { current -> TvFollowPicker(current, ::follow) { picking = false } } ?: run { picking = false }
                if (saveFailed) Text("无法保存电视配对", color = Accent, fontSize = 16.sp)
                mv.show?.let { show ->
                    DisposableEffect(show, player) {
                        val follow = object : Player.Listener {
                            override fun onEvents(player: Player, events: Player.Events) {
                                if (events.contains(Player.EVENT_VOLUME_CHANGED)) (show.video as? ExoVideo)?.volume(player.volume)
                                if (show.songOn) show.songStarted()
                            }
                        }
                        player?.addListener(follow)
                        if (show.songOn) show.songStarted() // 在后台时歌可能已经被接力启动
                        onDispose { player?.removeListener(follow) }
                    }
                    TvMvScreen(show, nas)
                }
                if (intro) Intro { intro = false }
            } }
            LaunchedEffect(nas) {
                val current = nas ?: return@LaunchedEffect
                repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { MvIndex.refresh(current); delay(5 * 60_000L) } }
            }
            LaunchedEffect(Unit) { NasPlayback.revoked.collect { if (it) { forget(); NasPlayback.revoked.value = false } } }
            LaunchedEffect(Unit) {
                NasPlayback.relocated.collect { current ->
                    if (current != null && saved?.token == current.link.token) {
                        saved = current.link
                        nas = current
                        if (page == Page.Setup) page = Page.Library
                    }
                }
            }
            LaunchedEffect(Unit) { NasPlayback.remoteSelection.collect { if (it != null && nas != null && NasPlayback.visible) { page = Page.Player; NasPlayback.remoteSelection.value = null } } }
            LaunchedEffect(Unit) {
                saved = withContext(Dispatchers.IO) { credentials.load() }
                val previous = saved
                if (previous != null) {
                    // 先试在家地址（局域网直连），不通再试在外地址（系统证书校验），均核对服务端指纹 pin。
                    val ordered = listOfNotNull(previous.server, previous.alternate).sortedBy { if (it.web) 1 else 0 }
                    var matched: TvLink? = null
                    for (cand in ordered) {
                        try {
                            val server = withContext(Dispatchers.IO) { TvClient.probe(cand.address, previous.server.pin, cand.web) }
                            val other = ordered.firstOrNull { it.address != cand.address }
                            matched = previous.copy(server = server, alternate = other)
                            break
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            continue
                        }
                    }
                    if (matched != null) {
                        useLink(matched)
                    } else {
                        page = Page.Setup
                    }
                } else page = Page.Setup
            }
        }
    }

    override fun onStart() {
        super.onStart()
        mv.show?.wake()
        NasPlayback.visible = true
        nas?.let { current -> lifecycleScope.launch(Dispatchers.IO) { TvBrand.sync(current, applicationContext) } }
        if (nas != null && NasPlayback.remoteSelection.value != null) { page = Page.Player; NasPlayback.remoteSelection.value = null }
        connect()
    }

    override fun onResume() {
        super.onResume()
        mv.show?.resumed()
    }

    // 主页键、屏保和待机都先走到这里
    override fun onPause() {
        mv.show?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        mv.show?.close(MvEnd.Away)
        super.onDestroy()
    }

    override fun onStop() {
        mv.show?.sleep()
        deck.forget()
        NasPlayback.visible = false
        disconnect()
        super.onStop()
    }

    private fun connect() {
        disconnect()
        connectionFailed = false
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val pending = MediaController.Builder(this, token).setListener(object : MediaController.Listener {
            override fun onDisconnected(disconnected: MediaController) {
                if (controller === disconnected) {
                    disconnect()
                    connectionFailed = true
                }
            }
        }).buildAsync()
        connection = pending
        pending.addListener({
            if (connection === pending) {
                controller = runCatching { pending.get() }.getOrElse {
                    connectionFailed = true
                    null
                }
                controller?.addListener(object : Player.Listener { override fun onEvents(player: Player, events: Player.Events) = deck.settle() })
                deck.settle()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun paired(new: TvLink) {
        // 重新配对同一台服务器时，音质照旧，另一条已经信任的线路也留着
        pairAt = null
        val link = saved?.takeIf { it.server.pin == new.server.pin }?.let { old ->
            new.copy(homeKbps = old.homeKbps, awayKbps = old.awayKbps,
                alternate = listOfNotNull(old.server, old.alternate).firstOrNull { it.web != new.server.web })
        } ?: new
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { credentials.save(link) }
                saveFailed = false
                useLink(link)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { saveFailed = true }
        }
    }

    private fun useLink(link: TvLink) {
        if (saved?.server?.pin != link.server.pin) browse = TvBrowseState()
        saved = link
        val current = NasConnection(link)
        nas = current
        NasPlayback.connection = current
        page = Page.Library
        // 服务器的名字和角标先拉一次：直接进搜索、播放页时来源图标和名字就是对的
        lifecycleScope.launch(Dispatchers.IO) {
            current.sourceLabels()
            TvBrand.sync(current, applicationContext)
        }
        syncAlternate(current)
    }

    /** 连上后静默存下服务端的另一个地址（在家、在外），不用重新配对。 */
    private fun syncAlternate(current: NasConnection) {
        lifecycleScope.launch {
            try {
                val info = withContext(Dispatchers.IO) { current.network() }
                val now = NasPlayback.connection?.takeIf { it.link.token == current.link.token && it.link.server == current.link.server } ?: return@launch
                val alternate = now.link.nextAlternate(info)
                if (alternate == now.link.alternate) return@launch
                val link = now.link.copy(alternate = alternate)
                withContext(Dispatchers.IO) { credentials.save(link) }
                if (NasPlayback.connection !== now) return@launch
                NasConnection(link).let { NasPlayback.connection = it; NasPlayback.relocated.value = it }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* 旧版服务端没有这个接口，或暂时不通，下次再同步 */ }
        }
    }

    private fun forget() {
        mv.show?.close(MvEnd.Away)
        MvIndex.clear()
        controller?.let { it.stop(); it.clearMediaItems() }
        credentials.clear()
        saved = null
        nas = null
        browse = TvBrowseState()
        NasPlayback.connection = null
        page = Page.Setup
    }

    /** 开始跟随：先停下这台电视自己的声音，再换到跟随页。 */
    private fun follow(target: FollowTarget) {
        picking = false
        controller?.pause()
        following = target
        page = Page.Follow
    }

    private fun backFromPlayer() { page = if (page == Page.Demo) Page.Setup else Page.Library }

    /**
     * Back on the home page: the first press says what a second one does, the second within two
     * seconds stops the music and quits. To leave it playing, the remote's Home key.
     */
    private fun leave() {
        val now = SystemClock.elapsedRealtime()
        if (now - backAt < 2_000) {
            backAt = 0
            backHint?.cancel()
            exit()
            return
        }
        backAt = now
        backHint?.cancel()
        val playing = controller?.let { it.isPlaying || it.playWhenReady && it.mediaItemCount > 0 } == true
        backHint = Toast.makeText(this, if (playing) "再按一次退出并停止播放，按主页键可继续放" else "再按一次返回退出", Toast.LENGTH_SHORT).also { it.show() }
    }

    private fun exit() {
        NasPlayback.visible = false
        NasPlayback.remoteSelection.value = null
        PlaybackService.stopPlayback?.invoke()
        disconnect()
        stopService(Intent(this, PlaybackService::class.java))
        finishAndRemoveTask()
    }

    private fun startDemo(player: MediaController) {
        player.setMediaItems(Tracks.map { it.mediaItem(packageName) })
        player.prepare()
        page = Page.Demo
    }

    private fun startNas(tracks: List<NasTrack>, index: Int, fullscreen: Boolean, drift: Boolean, listening: ListeningQueue?, position: Long): Boolean {
        if (PlaybackService.playCatalog?.invoke(tracks, index, drift, listening, position) != true) return false
        if (fullscreen) page = Page.Player
        return true
    }

    private fun disconnect() {
        val previous = connection
        connection = null
        controller = null
        if (previous != null) MediaController.releaseFuture(previous)
    }
}
