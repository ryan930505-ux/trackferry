package com.trackferry.nativeapp.player

import android.view.KeyEvent
import android.view.SurfaceView
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.network.MvList
import com.trackferry.nativeapp.network.MvPoolResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class MvPhase {
    /** 问信息、准备播放器 */
    OPENING,
    /** 在外面第一次看，等用户同意流量 */
    ASKING,
    /** 等音箱或电视停下 */
    HUSHING,
    /** 没停下来，MV 不出声 */
    HELD,
    ON,
    /** 放不了，歌接着放 */
    BLOCKED,
    /** 中途断了 */
    FAILED
}

data class MvShow(
    val id: Long,
    val track: Track,
    val phase: MvPhase = MvPhase.OPENING,
    val why: String = "",
    val far: String = "",
    val items: List<MvItem> = emptyList(),
    val item: MvItem? = null,
    val playing: Boolean = false,
    val waiting: Boolean = false,
    /** 已经有画面了 */
    val seen: Boolean = false,
    val ratio: Float = 0f,
    /** 没能放出来、原歌曲仍继续放着 */
    val songResumed: Boolean = false,
)

data class MvClock(val atMs: Long = 0, val totalMs: Long = 0, val loadedMs: Long = 0)

enum class MvTrouble {
    /** 文件不在了 */ GONE,
    /** 连不上服务端 */ OFFLINE,
    /** 放到一半断开 */ CUT,
    /** 解不开 */ UNDECODABLE,
    /** 其他，重试多半能好 */ STOPPED
}

/** MV 自己的播放器，与放歌的那个互不相干；换视频或关掉就释放，不重复用。 */
interface MvPlayer {
    interface Listener {
        fun onChanged()
        fun onFrame()
        /** 拆开文件后才发现有一样解不了。 */
        fun onUnplayable(verdict: MvVerdict)
        fun onEnded()
        fun onTrouble(trouble: MvTrouble)
        /** 耳机、蓝牙或锁屏上按了播放或暂停 */
        fun onPress(play: Boolean)
        /** 耳机或蓝牙上的「下一首」 */
        fun onSkip()
    }

    val playing: Boolean
    val waiting: Boolean
    val ratio: Float
    val clock: MvClock
    fun load(url: String, atMs: Long, play: Boolean)
    fun play()
    fun pause()
    fun seekTo(ms: Long)
    fun attach(view: SurfaceView)
    fun detach(view: SurfaceView)
    /** 切后台时放开媒体会话，按键交给歌；回前台再拿回。 */
    fun setSession(active: Boolean) = Unit
    fun release()
}

/** MV 要向外面借的东西。 */
interface MvHost {
    val deck: MvDeck
    val ability: MvAbility
    /** 当前登录身份是否为全功能管理员（可用于探测服务端 MV 管理能力）。 */
    val canAdmin: Boolean get() = false
    val identityPending: Boolean get() = false
    /** 哪些歌有 MV；和 [etag] 一样时给 null，读不到时抛出。旧服务端没有接口，给空清单。 */
    suspend fun list(etag: String): MvList?
    suspend fun list(
        etag: String,
        canAdmin: Boolean,
        adminSupported: Boolean?,
        recheckAdmin: Boolean = false,
    ): MvList? = list(etag)
    suspend fun items(track: Long): List<MvItem>
    suspend fun pool(query: String): MvPoolResult = MvPoolResult(emptyList(), 0, supported = false)
    suspend fun setMv(track: Long, video: Long?): List<MvItem> = error("当前连接不支持管理 MV。")
    fun stream(track: Long, video: Long): String
    fun farOf(track: Long): MvFar?
    /** 在外面、还没同意过用流量看 */
    fun mustAsk(): Boolean
    fun agree()
    /** 睡眠定时到什么时候，没定是 0 */
    fun sleepUntil(): Long
    fun now(): Long = System.currentTimeMillis()
    fun player(track: Track, listener: MvPlayer.Listener, mayPlay: () -> Boolean): MvPlayer
    fun tell(text: String)
}

/**
 * 看 MV：哪些歌有、现在看的是哪个、放到哪里。整个应用只有一份，都在主线程上用。
 * 放不放得了先问清楚再停歌，所以放不了的时候歌根本不会断。
 */
class MvController(
    private val host: MvHost,
    private val scope: CoroutineScope,
    private val work: CoroutineDispatcher = Dispatchers.Default
) {
    private enum class How { BACK, /** 看完了 */ END, /** 声音让给了别处 */ AWAY }

    data class MvFolderSnapshot(
        val scanning: Boolean,
        val videos: Int,
        val payload: Any? = null,
    )

    private val _owned = MutableStateFlow<Set<Long>>(emptySet())
    val owned: StateFlow<Set<Long>> = _owned.asStateFlow()
    private val _anyVideo = MutableStateFlow(false)
    val anyVideo: StateFlow<Boolean> = _anyVideo.asStateFlow()
    private val _adminSupported = MutableStateFlow(false)
    val adminSupported: StateFlow<Boolean> = _adminSupported.asStateFlow()
    private val _folderScanPayload = MutableStateFlow<Any?>(null)
    val folderScanPayload: StateFlow<Any?> = _folderScanPayload.asStateFlow()
    private val _folderScanError = MutableStateFlow<String?>(null)
    val folderScanError: StateFlow<String?> = _folderScanError.asStateFlow()
    private val _show = MutableStateFlow<MvShow?>(null)
    val show: StateFlow<MvShow?> = _show.asStateFlow()
    private val _clock = MutableStateFlow(MvClock())
    val clock: StateFlow<MvClock> = _clock.asStateFlow()

    private val infos = mutableMapOf<Long, List<MvItem>>()
    private var etag = ""
    private var adminKnown: Boolean? = null
    private var adminCheckedAtMs = Long.MIN_VALUE
    private var account = 0
    private var listing: Job? = null
    private var listAgain = false
    private var folderWatch: Job? = null
    private var folderWatchGen = 0
    private var folderSave: Job? = null
    private var resumeFolderScan: (() -> Unit)? = null

    private var visible = true
    private var leave: MvLeave? = null
    private var leaving: MvLeave? = null
    private var carried: MvLeave? = null
    private var player: MvPlayer? = null
    private val ears = Ears()
    private var surface: SurfaceView? = null
    private var job: Job? = null
    private var watcher: Job? = null
    private var farHeld = false
    private var until = 0L
    private var slept = false // 睡眠定时到了，用户再动手之前不出声
    private var held = false // 用户最后按的是暂停：退出和看完都不接着响
    private var before: MvDeck.Song? = null // 用户点的那一刻，本机是哪首
    private var pendingAt = 0L

    // ---- 哪些歌有 MV

    private fun setAdminKnown(supported: Boolean, checkedAtMs: Long) {
        adminKnown = supported
        _adminSupported.value = supported
        adminCheckedAtMs = if (supported) Long.MIN_VALUE else checkedAtMs
    }

    /** 进入应用、回到前台、曲库变化时叫一次；清单没变时服务端只回一句没变。 */
    fun refresh() {
        if (listing?.isActive == true) {
            listAgain = true
            return
        }
        val mine = account
        listing = scope.launch {
            do {
                listAgain = false
                val started = host.now()
                val canAdmin = host.canAdmin
                val recheck = canAdmin && adminKnown == false &&
                    (adminCheckedAtMs == Long.MIN_VALUE || started - adminCheckedAtMs >= MV_ADMIN_RECHECK_MS)
                val isZeroTag = etag == "0" || etag == "\"0\"" || etag == "W/\"0\""
                // 别处清空未配对的视频时，配对清单的 ETag 可能不变。
                val skipEtag = (_owned.value.isEmpty() && _anyVideo.value) ||
                    (canAdmin && !isZeroTag && (adminKnown == null || recheck))
                val sendTag = if (skipEtag) "" else etag
                val got = try {
                    host.list(sendTag, canAdmin, adminKnown, recheck)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null // 暂时连不上：保持原样
                }
                if (mine != account) return@launch
                if (got != null) {
                    // 纯听查不了视频池，切回管理员后要能重新核实。
                    val uncheckedPool = !canAdmin && got.tracks.isEmpty() && got.rev.isNotBlank() && got.rev != "0"
                    etag = if (uncheckedPool) "" else got.etag
                    infos.clear()
                    _owned.value = got.tracks
                    _anyVideo.value = got.anyVideo || got.tracks.isNotEmpty()
                    val supported = got.adminSupported
                    if (supported != null) {
                        setAdminKnown(supported, started)
                    } else if (recheck) {
                        adminCheckedAtMs = started
                    }
                }
            } while (listAgain)
        }
    }

    /** 每次打开卡片都重新读。若在上次保存途中回来，等 PUT 结束再读。 */
    internal suspend fun readFolders(fetch: suspend () -> MvFolderSnapshot): Boolean {
        folderSave?.join()
        val gen = folderWatchGen
        if (!host.canAdmin) return false
        val now = fetch()
        if (gen != folderWatchGen || !host.canAdmin) return false
        trackFolderScan(now, fetch = fetch)
        return true
    }

    /** PUT 和启动扫描属于同一次操作，关闭抽屉只取消等待结果的界面。 */
    internal suspend fun saveFolders(save: suspend () -> MvFolderSnapshot, fetch: suspend () -> MvFolderSnapshot): MvFolderSnapshot {
        check(host.canAdmin && folderSave?.isActive != true) { "暂时不能保存 MV 文件夹" }
        val task = scope.async {
            runCatching {
                val now = save()
                coroutineContext.ensureActive()
                trackFolderScan(now, saved = true, fetch = fetch)
                now
            }
        }
        folderSave = task
        return task.await().getOrThrow()
    }

    /** 离开设置页继续跟踪，应用不可见时暂停，回来立即补读。 */
    fun trackFolderScan(
        initial: MvFolderSnapshot,
        saved: Boolean = false,
        waitsMs: LongArray = MV_FOLDER_SCAN_WAITS,
        fetch: suspend () -> MvFolderSnapshot,
    ) {
        if (!host.canAdmin && !host.identityPending) return stopFolderScan()
        val wasWatching = resumeFolderScan != null
        val gen = ++folderWatchGen
        folderWatch?.cancel()
        resumeFolderScan = null
        _folderScanError.value = null
        _folderScanPayload.value = initial.payload
        if (visible && (saved || wasWatching && !initial.scanning)) refresh()
        if (!initial.scanning) return

        var prevVideos = initial.videos
        fun start(immediate: Boolean) {
            if (!visible || host.identityPending) return
            folderWatch?.cancel()
            folderWatch = scope.launch {
                var step = 0
                var failures = 0
                var first = immediate
                while (visible && gen == folderWatchGen) {
                    if (!first) delay(waitsMs[minOf(step++, waitsMs.lastIndex)])
                    first = false
                    if (!canPollFolders()) return@launch
                    val now = try {
                        fetch()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        coroutineContext.ensureActive()
                        if (!canPollFolders()) return@launch
                        if (++failures < 3) continue
                        _folderScanError.value = e.message ?: "暂时读不到 MV 文件夹。"
                        return@launch
                    }
                    coroutineContext.ensureActive()
                    if (!canPollFolders()) return@launch
                    failures = 0
                    _folderScanError.value = null
                    _folderScanPayload.value = now.payload
                    if (!now.scanning || now.videos != prevVideos) refresh()
                    prevVideos = now.videos
                    if (!now.scanning) {
                        resumeFolderScan = null
                        return@launch
                    }
                }
            }
        }
        resumeFolderScan = { start(true) }
        start(false)
    }

    private fun canPollFolders(): Boolean {
        if (host.canAdmin) return true
        if (!host.identityPending) stopFolderScan()
        return false
    }

    internal fun retryFolderScan() {
        resumeFolderScan?.invoke()
    }

    internal fun stopFolderScan() {
        folderWatchGen++
        folderSave?.cancel()
        folderSave = null
        resumeFolderScan = null
        folderWatch?.cancel()
        folderWatch = null
        _folderScanPayload.value = null
        _folderScanError.value = null
    }

    /** 换了账号或服务端。 */
    fun reset() {
        account++
        stopFolderScan()
        listing?.cancel()
        listing = null
        etag = ""
        adminKnown = null
        adminCheckedAtMs = Long.MIN_VALUE
        infos.clear()
        _owned.value = emptySet()
        _anyVideo.value = false
        _adminSupported.value = false
        leaving?.cancelResume()
        leaving = null
        end(How.AWAY)
    }

    /** 管理员读取一首歌当前的 MV 列表（不走旧缓存，直接问服务端）。 */
    suspend fun loadItemsForAdmin(trackId: Long): List<MvItem> = host.items(trackId)

    /** 管理员按文件名查扫到的视频池。 */
    suspend fun searchPool(query: String): MvPoolResult {
        val res = host.pool(query)
        if (!res.supported) {
            setAdminKnown(false, host.now())
        } else if (adminKnown != true) {
            setAdminKnown(true, host.now())
        }
        return res
    }

    /** 管理员指定、取消或恢复自动 MV，并同步更新全页标记与正在看的 MV。 */
    suspend fun updateMvForTrack(trackId: Long, video: Long?): List<MvItem> {
        val items = host.setMv(trackId, video)
        applyItems(trackId, items)
        return items
    }

    /** 改配保存后立刻刷新缓存、有 MV 标与正在观看的视频（暂停时换成新视频会自动开始放）。 */
    fun applyItems(trackId: Long, items: List<MvItem>) {
        if (items.isEmpty()) {
            infos.remove(trackId)
            _owned.value = _owned.value - trackId
        } else {
            infos[trackId] = items
            _owned.value = _owned.value + trackId
            _anyVideo.value = true
        }
        val s = _show.value
        if (s != null && s.id == trackId) {
            val next = MvRules.choose(items, host.ability)
            when {
                next != null -> {
                    if (next.id != s.item?.id || s.phase != MvPhase.ON) {
                        if (leave == null || leave?.over == true) {
                            carried = leaving?.takeIf { it.cancelResume() }
                            leaving = null
                        }
                        _clock.value = MvClock()
                        patch { it.copy(items = items, item = next, ratio = 0f, songResumed = false) }
                        start(0)
                    } else {
                        patch { it.copy(items = items) }
                    }
                }
                items.isNotEmpty() -> {
                    patch { it.copy(items = items, item = null) }
                    block(MvRules.whyNot(items.first(), host.ability))
                }
                else -> close()
            }
        }
        etag = ""
        refresh()
    }

    // ---- 播放

    fun open(track: Track, id: Long) {
        if (_show.value != null) return
        carried = leaving?.takeIf { it.cancelResume() }
        leaving = null
        slept = false
        held = false
        before = host.deck.song()
        until = host.sleepUntil()
        _clock.value = MvClock()
        _show.value = MvShow(id, track, items = infos[id].orEmpty())
        watch()
        start(0)
    }

    private fun watch() {
        watcher?.cancel()
        watcher = if (!visible || _show.value == null) null else scope.launch {
            while (true) {
                delay(TICK_MS)
                check()
            }
        }
    }

    /** 问清楚有哪些视频、放哪一个，再停歌、开始放。 */
    private fun start(atMs: Long) {
        val s = _show.value ?: return
        slept = false
        held = false
        before = host.deck.song()
        drop()
        patch { it.copy(phase = MvPhase.OPENING, why = "", seen = false, playing = false, waiting = false, songResumed = false) }
        job = scope.launch {
            val items = try {
                infos[s.id] ?: host.items(s.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                return@launch fail(e.message?.takeIf { it.isNotBlank() } ?: OFFLINE)
            }
            ensureActive() // 等的时候用户可能已经换了一个，迟到的不算
            if (items.isEmpty()) {
                infos.remove(s.id)
                refresh()
                return@launch fail("这首歌的 MV 已经不在了。")
            }
            infos[s.id] = items
            val can = host.ability
            val (item, why) = withContext(work) {
                val kept = items.firstOrNull { it.id == s.item?.id }?.takeIf { MvRules.verdict(it, can).fit != MvFit.NO }
                val best = kept ?: MvRules.choose(items, can)
                best to if (best == null) MvRules.whyNot(items.first(), can) else ""
            }
            patch { it.copy(items = items, item = item) }
            if (item == null) return@launch block(why)
            begin(item, if (item.id == s.item?.id) atMs else 0)
        }
    }

    private suspend fun begin(item: MvItem, atMs: Long) {
        val s = _show.value ?: return
        val kept = leave?.takeIf { !it.over }
        if (kept == null && newcomer()) return end(How.AWAY)
        if (host.mustAsk()) {
            pendingAt = atMs
            patch { it.copy(phase = MvPhase.ASKING) }
            return
        }
        val carry = carried.also { carried = null }
        val lv = kept ?: MvLeave(
            s.id, host.deck, carry?.far ?: host.farOf(s.id), scope, { host.farOf(s.id) }, carry, host::tell
        ).also {
            leave = it
            farHeld = false
        }
        val far = lv.far
        if (far != null) {
            patch { it.copy(phase = MvPhase.HUSHING, far = far.name) }
            try {
                lv.hush()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val now = lv.far
                if (now?.state() == MvFar.State.OTHER) return end(How.AWAY)
                val name = now?.name ?: far.name
                val reason = (e.message ?: "没有回应").removeSuffix("。")
                patch { it.copy(phase = MvPhase.HELD, far = name, why = "${name}没有停下来：$reason。两边一起响会很乱，所以 MV 先不放。") }
                return
            }
        }
        if (host.deck.song()?.on == true) return end(How.AWAY) // 等的时候本机又放起了别的
        doze() // 等它停下的时候定时可能到了
        val p = host.player(s.track, ears) { visible }
        player = p
        surface?.let(p::attach)
        patch { it.copy(phase = MvPhase.ON) }
        p.load(host.stream(s.id, item.id), atMs, visible && !slept && !held)
    }

    /** 同意用流量看，以后不再问。 */
    fun agree() {
        if (_show.value?.phase != MvPhase.ASKING) return
        host.agree()
        start(pendingAt)
    }

    fun retry() {
        val s = _show.value ?: return
        if (s.phase != MvPhase.HELD && s.phase != MvPhase.FAILED) return
        if (s.phase == MvPhase.FAILED) infos.remove(s.id)
        start(_clock.value.atMs)
    }

    /** 换成另一个视频，从头放。 */
    fun swap(item: MvItem) {
        val s = _show.value ?: return
        if (item.id == s.item?.id && s.phase == MvPhase.ON) return
        _clock.value = MvClock()
        patch { it.copy(item = item, ratio = 0f) }
        start(0)
    }

    fun playable(item: MvItem): Boolean = MvRules.verdict(item, host.ability).fit != MvFit.NO

    fun toggle() {
        val p = player ?: return
        if (!p.playing && !visible) return
        held = p.playing
        if (held) p.pause() else p.play()
    }

    fun seekTo(ms: Long) {
        val p = player ?: return
        val total = _clock.value.totalMs
        val to = ms.coerceIn(0, if (total > 0) total else Long.MAX_VALUE)
        p.seekTo(to)
        _clock.value = _clock.value.copy(atMs = to)
    }

    fun jump(byMs: Long) {
        player?.let { seekTo(it.clock.atMs + byMs) }
    }

    /**
     * 正在看 MV 时耳机键归 MV。系统按「谁在出声」决定把键给谁，没有声音的 MV 会被当成没在放，
     * 键就给了停着的歌，所以歌那边收到以后先问这里。返回 false 就照旧由歌处理。
     */
    fun takeKey(code: Int, down: Boolean): Boolean {
        val p = player ?: return false
        if (!visible) return false
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> if (down) toggle()
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (down) { held = false; p.play() }
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> if (down) { held = true; p.pause() }
            KeyEvent.KEYCODE_MEDIA_NEXT -> if (down) ears.onSkip()
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (down) seekTo(0)
            else -> return false
        }
        return true
    }

    /** 用户在 MV 或歌的媒体控制上按了播放、暂停；以最后一次为准。 */
    fun onPress(play: Boolean) {
        if (_show.value != null) held = !play
    }

    /** 中途关掉。 */
    fun close() = end(How.BACK)

    /** 界面没了（退出应用、登录失效、连不上而换了整页）：停下，歌也不自己响。 */
    fun abandon() = end(How.AWAY)

    /** 退到后台或锁屏就停下，不转成只放声音，按键交给歌；回来以后由用户自己接着放。 */
    fun setVisible(value: Boolean) {
        val changed = visible != value
        visible = value
        if (changed) {
            if (value) retryFolderScan() else folderWatch?.cancel()
        }
        watch()
        if (value) {
            player?.setSession(true)
            check()
        } else {
            player?.pause()
            player?.setSession(false)
        }
    }

    fun attach(view: SurfaceView) {
        surface = view
        player?.attach(view)
    }

    fun detach(view: SurfaceView) {
        if (surface === view) surface = null
        player?.detach(view)
    }

    private fun end(how: How) {
        if (_show.value == null) return
        val lv = leave ?: carried
        job?.cancel()
        watcher?.cancel()
        watcher = null
        drop() // 先放开声音，再让歌接着放
        leave = null
        carried = null
        _show.value = null
        leaving = when (how) {
            How.BACK -> if (held) { lv?.drop(); null } else lv?.also { it.back() }
            How.END -> if (held) { lv?.drop(); null } else lv?.also { it.done() }
            How.AWAY -> { lv?.drop(); null }
        }
    }

    private fun drop() {
        job?.cancel()
        player?.release()
        player = null
    }

    private fun fail(why: String) {
        player?.let { _clock.value = _clock.value.copy(atMs = it.clock.atMs) }
        player?.release()
        player = null
        val resumed = (leave == null || leave?.over == true) && host.deck.song()?.on == true
        patch { it.copy(phase = MvPhase.FAILED, why = why, playing = false, waiting = false, songResumed = resumed) }
    }

    /** 放不了：说清原因，歌接着放。 */
    private fun block(why: String) {
        player?.release()
        player = null
        val lv = leave ?: carried.also { carried = null }
        leaving = if (held) { lv?.drop(); null } else lv?.also { it.back() }
        val resumed = host.deck.song()?.on == true
        patch { it.copy(phase = MvPhase.BLOCKED, why = why, playing = false, waiting = false, seen = false, songResumed = resumed) }
    }

    /** 点了 MV 以后，别处送来新列表并放了起来。原来那份列表自己放到下一首不算。 */
    private fun newcomer(): Boolean {
        val now = host.deck.song()?.takeIf { it.on } ?: return false
        val was = before ?: return true
        return !was.on || now.key != was.key && now.list !== was.list
    }

    fun check() {
        val s = _show.value ?: return
        val lv = leave
        doze()
        if (visible) player?.let { _clock.value = it.clock }
        if (s.phase == MvPhase.OPENING && (lv == null || lv.over) && newcomer()) return end(How.AWAY)
        if (lv == null || s.phase == MvPhase.BLOCKED || s.phase == MvPhase.OPENING && lv.over) return
        if (host.deck.song()?.on == true) return end(How.AWAY)
        val far = lv.far?.takeIf { !lv.over } ?: return
        val settled = s.phase == MvPhase.ON || s.phase == MvPhase.FAILED // 断流以后用户也可能让音箱接着放
        when (far.state()) {
            MvFar.State.HELD -> farHeld = true
            MvFar.State.OTHER -> if (settled) end(How.AWAY) // 直接换了歌，不会先报停
            MvFar.State.PLAYING -> if (farHeld && settled) end(How.AWAY)
            MvFar.State.GONE, MvFar.State.BUSY -> Unit
        }
    }

    /** 睡眠定时到了：MV 和歌一起停，谁也不再自己响。 */
    private fun doze() {
        val was = until
        until = host.sleepUntil()
        if (was <= 0 || until != 0L || host.now() < was) return
        slept = true
        player?.pause()
        leave?.drop()
    }

    private inline fun patch(change: (MvShow) -> MvShow) {
        _show.value = _show.value?.let(change)
    }

    private inner class Ears : MvPlayer.Listener {
        override fun onChanged() {
            val p = player ?: return
            _clock.value = p.clock
            patch { it.copy(playing = p.playing, waiting = p.waiting, ratio = if (p.ratio > 0) p.ratio else it.ratio) }
        }

        override fun onPress(play: Boolean) = this@MvController.onPress(play)

        override fun onFrame() = patch { it.copy(seen = true) }

        override fun onUnplayable(verdict: MvVerdict) = block(MvRules.whyNot(verdict))

        override fun onEnded() = end(How.END)

        override fun onTrouble(trouble: MvTrouble) {
            val s = _show.value ?: return
            when (trouble) {
                MvTrouble.GONE -> {
                    infos.remove(s.id)
                    refresh()
                    patch { it.copy(item = null) }
                    fail("这个 MV 的文件不在了，可能被移走或删除。")
                }
                MvTrouble.OFFLINE -> fail(OFFLINE)
                MvTrouble.CUT -> fail("MV 放到一半断开了。")
                MvTrouble.STOPPED -> fail("MV 放到一半停下了。")
                MvTrouble.UNDECODABLE -> block(s.item?.let { MvRules.whyNot(it, host.ability) } ?: MvRules.whyNot(MvVerdict(MvFit.NO)))
            }
        }

        /** 关掉 MV，放下一首。 */
        override fun onSkip() {
            val s = _show.value ?: return
            held = false
            if (leave?.far != null) return end(How.END)
            end(How.AWAY)
            val song = host.deck.song() ?: return
            if (song.track != s.id || song.count > 1) host.deck.next()
        }
    }

    private companion object {
        const val TICK_MS = 250L
        const val MV_ADMIN_RECHECK_MS = 5 * 60_000L
        val MV_FOLDER_SCAN_WAITS = longArrayOf(1_000L, 1_000L, 1_500L, 2_000L, 3_000L, 5_000L)
        const val OFFLINE = "连不上 TrackFerry，MV 停在这里了。"
    }
}
