package com.trackferry.tv

import android.view.MotionEvent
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
    /** 撤销了配对的那台，车机的配对页拿它说明。 */
    private var parted by mutableStateOf<Server?>(null)
    private val credentials by lazy { TvCredentials(applicationContext) }
    private var connection: ListenableFuture<MediaController>? = null
    private var controller by mutableStateOf<MediaController?>(null)
    private var connectionFailed by mutableStateOf(false)
    private val deck = TvMvDeck { controller }
    private val mv by lazy { MvHost(this, lifecycleScope, deck) { nas } }
    private var backAt = 0L
    private var backHint: Toast? = null

    /** 车机上分屏、换日夜会让系统重建界面，用它接着原来那一页。电视照旧从头连。 */
    private class Kept(val page: Page, val following: FollowTarget?, val nas: NasConnection?, val saved: TvLink?, val browse: TvBrowseState, val pairAt: Server?, val parted: Server?)

    @Deprecated("Deprecated in Java")
    override fun onRetainCustomNonConfigurationInstance(): Any? =
        if (CarMode.on.value && page != Page.Loading) Kept(page, following, nas, saved, browse, pairAt, parted) else null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intro = savedInstanceState == null
        ScreenSettings.load(this)
        CommentSettings.load(this)
        TvBrand.init(this)
        CarMode.load(this)
        @Suppress("DEPRECATION")
        val kept = lastCustomNonConfigurationInstance as? Kept
        if (kept != null) {
            saved = kept.saved
            nas = kept.nas
            browse = kept.browse
            following = kept.following
            pairAt = kept.pairAt
            parted = kept.parted
            page = kept.page
        }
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
                        onBack = if (nas != null) ({ pairAt = null; page = Page.Connection }) else null, start = pairAt, parted = parted)
                    page == Page.Connection -> nas?.let { current ->
                        TvConnectionScreen(current, onBack = { page = Page.Library }, repair = { pairAt = null; page = Page.Setup },
                            repairAt = { pairAt = it; page = Page.Setup }, forget = ::forget)
                    } ?: run { page = Page.Setup }
                    page == Page.Library -> nas?.let { current ->
                        TvLibraryScreen(current, browse, ::startNas, player,
                            { page = Page.Player },
                            { page = Page.Connection }, { refused(current) }, follow = { picking = true })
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
                        val follow = MvSongWatch(show)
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
                repeatOnLifecycle(Lifecycle.State.STARTED) { MvIndex.follow(current) }
            }
            LaunchedEffect(Unit) { NasPlayback.revoked.collect { if (it) { revoked(); NasPlayback.revoked.value = false } } }
            LaunchedEffect(Unit) {
                // 重建重新配对页时，StateFlow 的首个值只是上次的线路，不是刚刚连上。
                var restoringPair = kept?.page == Page.Setup && kept.nas != null
                NasPlayback.relocated.collect { current ->
                    if (current != null && saved?.token == current.link.token) {
                        saved = current.link
                        nas = current
                        if (page == Page.Setup && !restoringPair) page = Page.Library
                    }
                    restoringPair = false
                }
            }
            LaunchedEffect(Unit) {
                // 车机断网后又连上：开机时没取成的名字、图标和另一个地址补上
                CarNet.offline.drop(1).collect { off -> if (!off && CarMode.on.value) NasPlayback.connection?.let(::catchUp) }
            }
            LaunchedEffect(Unit) { NasPlayback.remoteSelection.collect { if (it != null && nas != null && NasPlayback.visible) { page = Page.Player; NasPlayback.remoteSelection.value = null } } }
            LaunchedEffect(Unit) {
                if (kept != null) return@LaunchedEffect
                saved = withContext(Dispatchers.IO) { credentials.load() }
                val previous = saved
                if (previous != null) {
                    if (CarMode.on.value) { startInCar(previous); return@LaunchedEffect }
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

    // 真有手指碰过的，哪怕系统说自己是电视，也把「车机模式」列出来
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) CarMode.offer()
        return super.dispatchTouchEvent(event)
    }

    override fun onStart() {
        super.onStart()
        mv.show?.wake()
        NasPlayback.visible = true
        if (CarMode.on.value) { CarKeepService.opened(); CarNet.knock() }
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

    /**
     * 车机上打开：两个地址都连不上也照样进曲库，放存在本机的歌，TvRemote 会一直试着连。
     * 探测不带配对凭据，只有后续上报才能确认配对是否被撤销。
     * 两个地址同时试，在家的先等一秒半；一共最多等六秒，免得在地库里一直转圈。
     */
    private suspend fun startInCar(previous: TvLink) {
        val local = withContext(Dispatchers.IO) {
            CarStore.open(applicationContext, previous)
            CarStore.hasStored(previous)
        }
        // 有存歌就先交给播放器。地址尚未核对，所有带凭据的请求仍要等 /info 通过。
        val early = if (local && CarMode.on.value && NasPlayback.connection == null) {
            previous.server.verifyBeforeUse = true
            CarNet.lost()
            useLink(previous)
            NasPlayback.connection
        } else null
        val link = lifecycleScope.carRoute(previous) { cand ->
            withContext(Dispatchers.IO) { TvClient.probe(cand.address, previous.server.pin, cand.web) }
        }
        if (early == null) useLink(link)
        else if (NasPlayback.connection === early && link !== previous && CarMode.on.value) {
            // 用户可能已经打开播放页，探测完成只换线路。
            val current = NasConnection(link)
            NasPlayback.connection = current
            NasPlayback.relocated.value = current
            CarNet.knock()
        }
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
        val old = NasPlayback.connection?.link?.server
        if (old != null && old.pin != link.server.pin) PlaybackService.switchServer?.invoke()
        saved = link
        parted = null
        val current = NasConnection(link)
        nas = current
        val same = NasPlayback.connection?.pairing == current.pairing
        NasPlayback.connection = current
        if (!same) CarPicks.reset()
        page = Page.Library
        catchUp(current)
    }

    private fun catchUp(current: NasConnection) {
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

    /** 页面收到 401。车机可能连着别人的 Wi-Fi，答话的不一定是家里那台，先核对，确实撤销了才解除。 */
    internal fun refused(from: NasConnection) { if (CarMode.on.value) CarKeeper.rejected(from) else revoked() }

    /** 服务器那边撤销了配对：特意存的歌留着，配对页上说清楚。 */
    private fun revoked() {
        val from = saved?.server
        forget(deleteKept = false)
        if (from != null && CarMode.on.value) parted = from
    }

    /** 用户在断开那一页选了一起删才传 true，别的都保留。 */
    internal fun forget(deleteKept: Boolean) {
        val previous = saved
        mv.show?.close(MvEnd.Away)
        MvIndex.clear()
        controller?.let { it.stop(); it.clearMediaItems() }
        credentials.clear()
        if (CarMode.on.value) {
            NasPlayback.connection = null
            CarStore.stopAhead?.invoke()
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                        CarStore.open(applicationContext, previous)
                        if (deleteKept && previous != null) CarStore.deleteKept(CarLibrary.owner(previous), null)
                        if (NasPlayback.connection == null) CarStore.wipe()
                        CarKeeper.changed()
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    if (deleteKept) Toast.makeText(applicationContext, "已断开，但车里的歌没删成。之后可以到「设置 → 车机模式」里删", Toast.LENGTH_LONG).show()
                }
            }
        }
        saved = null
        nas = null
        browse = TvBrowseState()
        NasPlayback.connection = null
        CarPicks.reset()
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

/** 探测开在界面的作用域里，超时时不用再等阻塞中的 HTTP 请求退出。 */
internal suspend fun CoroutineScope.carRoute(previous: TvLink, probe: suspend (Server) -> Server): TvLink {
    val routes = listOfNotNull(previous.server, previous.alternate).sortedBy { it.web }
    val tries = routes.map { server -> async { runCatching { probe(server) } } }
    val pending = tries.indices.toMutableList()
    val errors = arrayOfNulls<Throwable>(routes.size)
    val chosen = try {
        withTimeoutOrNull(6_000) {
            if (routes.size > 1) withTimeoutOrNull(1_500) { tries.first().join() }
            while (pending.isNotEmpty()) {
                val index = select<Int> { for (i in pending) tries[i].onJoin { i } }
                pending.remove(index)
                val result = tries[index].await()
                result.getOrNull()?.let { server ->
                    return@withTimeoutOrNull previous.copy(server = server, alternate = routes.firstOrNull { it.address != server.address })
                }
                errors[index] = result.exceptionOrNull()
            }
            null
        }
    } finally { tries.forEach { it.cancel() } }
    if (chosen != null) return chosen
    if (needsVerification(errors[routes.indexOf(previous.server)])) previous.server.verifyBeforeUse = true
    CarNet.lost()
    return previous
}
