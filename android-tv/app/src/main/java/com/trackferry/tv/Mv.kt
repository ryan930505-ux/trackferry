package com.trackferry.tv

import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// 看 MV 的规则：这台电视放不放得了、选哪一个，歌怎么停、看完怎么接，遥控器按键各做什么。
// 和网页 web/src/mv.ts 同一套；这里不碰界面和播放器，真正的动作由外面给进来，方便测试。

internal data class MvSong(val id: Long, val title: String, val artist: String, val album: String = "", val cover: String = "")
internal data class MvItem(
    val id: Long, val name: String, val container: String, val video: String, val audio: String,
    val width: Int, val height: Int, val duration: Long,
)

/** 这台电视的解码和出声能力。 */
internal interface MvCan {
    /** 解不解得开这种画面；[width]、[height] 为 0 时只问格式。 */
    fun picture(mime: String, width: Int, height: Int): Boolean
    /** 能不能出声：系统会解，或者接着的功放、电视认得。 */
    fun sound(mime: String): Boolean
}

internal enum class MvFit { Yes, Try, No }
internal enum class MvPart { Picture, Sound, Box }
internal data class MvVerdict(val fit: MvFit, val part: MvPart? = null, val what: String = "")

private val pictures = mapOf(
    "h264" to ("H.264" to "video/avc"), "hevc" to ("HEVC（H.265）" to "video/hevc"), "av1" to ("AV1" to "video/av01"),
    "vp9" to ("VP9" to "video/x-vnd.on2.vp9"), "vp8" to ("VP8" to "video/x-vnd.on2.vp8"), "mpeg4" to ("MPEG-4" to "video/mp4v-es"),
)
private val sounds = mapOf(
    "aac" to ("AAC" to "audio/mp4a-latm"), "mp3" to ("MP3" to "audio/mpeg"), "opus" to ("Opus" to "audio/opus"),
    "vorbis" to ("Vorbis" to "audio/vorbis"), "flac" to ("FLAC" to "audio/flac"), "ac3" to ("AC3" to "audio/ac3"),
    "eac3" to ("E-AC3" to "audio/eac3"), "dts" to ("DTS" to "audio/vnd.dts"), "truehd" to ("TrueHD" to "audio/true-hd"),
)
/** 播放组件拆不开的封装。 */
private val shut = setOf("wmv")

/** 格式怎么叫；没见过的把系统给的名字去掉前缀。 */
internal fun mvFormatName(mime: String): String =
    (pictures.values + sounds.values).firstOrNull { it.second == mime }?.first ?: mime.substringAfter('/').removePrefix("x-").uppercase()

/** 开始之前就要判断：声音解不开时照样出画面，既没声音也不报错。 */
internal fun mvVerdict(v: MvItem, can: MvCan): MvVerdict {
    val picture = pictures[v.video]
    val sound = sounds[v.audio]
    if (picture != null && !can.picture(picture.second, 0, 0)) return MvVerdict(MvFit.No, MvPart.Picture, picture.first)
    if (sound != null && !can.sound(sound.second)) return MvVerdict(MvFit.No, MvPart.Sound, sound.first)
    if (v.container in shut) return MvVerdict(MvFit.No, MvPart.Box, v.container.uppercase())
    // 格式认得、尺寸超出系统报的能力：有的盒子报得保守，排在后面，只有它时放放看
    val fits = picture != null && (v.width <= 0 || v.height <= 0 || can.picture(picture.second, v.width, v.height))
    return MvVerdict(if (fits && (sound != null || v.audio.isEmpty())) MvFit.Yes else MvFit.Try)
}

/** 先选放得了的，再选清晰的；一样时听服务端的，它把默认的排在第一个。 */
internal fun mvChoose(items: List<MvItem>, can: MvCan): MvItem? = items.map { it to mvVerdict(it, can).fit }
    .filter { it.second != MvFit.No }
    .sortedWith(compareBy<Pair<MvItem, MvFit>> { it.second }.thenByDescending { it.first.width.toLong() * it.first.height })
    .firstOrNull()?.first

internal fun mvWhyNot(verdict: MvVerdict): String = when (verdict.part) {
    MvPart.Sound -> "这个 MV 的声音是 ${verdict.what} 格式，这台电视只能放出画面，放不出声音。"
    MvPart.Picture -> "这个 MV 的画面是 ${verdict.what} 格式，这台电视放不了。"
    MvPart.Box -> "这个 MV 是 ${verdict.what} 文件，这台电视打不开。"
    null -> "这台电视解不开这个 MV，文件也可能不完整。"
}

/** 清晰度的叫法。电影画幅上下裁过，按宽来算；竖屏的反过来。 */
internal fun mvSharpness(width: Int, height: Int): String {
    val long = maxOf(width, height)
    val short = minOf(width, height)
    if (short <= 0) return ""
    if (long >= 3800) return "4K"
    for ((edge, name) in listOf(2500 to 1440, 1900 to 1080, 1270 to 720)) if (long >= edge || short >= name) return "${name}p"
    return "${short}p"
}

internal fun mvFacts(v: MvItem) = listOf(mvSharpness(v.width, v.height), v.container.uppercase(), if (v.duration > 0) clock(v.duration) else "")
    .filter { it.isNotBlank() }.joinToString(" · ")

/** 播放列表里眼前这首：[key] 认是不是同一首，[on] 是在放或正要放，[entry] 是它在这份列表里的条目。 */
internal data class MvOn(val key: String, val track: Long?, val on: Boolean, val count: Int, val entry: String = key)

/** 电视自己放歌的那一边。 */
internal interface MvDeck {
    /** 应用里的音量，MV 跟着用。 */
    val volume: Float
    fun song(): MvOn?
    /** 这个条目还在列表里，说明没换过列表。 */
    fun holds(entry: String): Boolean
    /** 歌的播放器还没接上或列表还没读回来，等有歌了再做。 */
    fun later(then: () -> Unit)
    fun pause()
    /** 停着的时候把解码器让出来，列表和秒数不动。 */
    fun free()
    /** 解码器还给歌，不出声。 */
    fun ready()
    fun resume()
    /** 当前这首挪到这一秒，不管在不在放。 */
    fun seek(ms: Long)
    fun next()
}

/** 让正在放的歌停下，给 MV 让出声音，并记住怎么回去。三种走法只生效一次。 */
internal class MvLeave(track: Long, private val deck: MvDeck) {
    private val song = deck.song()
    private val was = song?.on == true
    private val mine = song != null && song.track == track
    var over = false
        private set

    init {
        if (was) deck.pause()
        deck.free()
    }

    private fun once(end: () -> Unit) {
        if (over) return
        over = true
        if (was && deck.song() == null) deck.later(end) else end()
    }

    /** 停的时候是哪首，现在还是哪首、还停着，才动它。 */
    private fun same(): Boolean { val now = deck.song(); return now != null && now.key == song?.key && !now.on }
    private fun resume() { if (was && same()) deck.resume() else deck.ready() }

    /** 中途关掉：回到原来的歌和秒数。 */
    fun back() = once(::resume)

    /** 完整看完：原来就在放这首的放下一首，从别处点进来的回到原来的歌；原来停着，或此刻列表里只有这一首，就停在这里。 */
    fun done() = once { if (!mine) resume() else if (was && same() && (deck.song()?.count ?: 0) > 1) deck.next() else deck.ready() }

    /**
     * 车机没网，MV 放不下去了：是同一首歌就从 MV 的 [ms] 接着，不是就回到原来那首和它的秒数。
     * [play] 为假是用户按过暂停，只挪位置不出声。
     */
    fun carry(ms: Long?, play: Boolean) = once {
        val same = same()
        if (same && mine && ms != null) deck.seek(ms)
        if (same && play && (was || mine)) deck.resume() else deck.ready()
    }

    /** 什么都不接：歌已经响了，或要换别的歌。 */
    fun drop() = once(deck::ready)
}

/** 打开着的一个视频。 */
internal interface MvVideo {
    /** 要不要放；缓冲时也算在放。 */
    var on: Boolean
    val position: Long
    fun seek(ms: Long)
    /** 离开屏幕：交出解码器，记得秒数。 */
    fun sleep()
    fun wake()
    fun release()
}

internal enum class MvPhase { Opening, On, Blocked, Failed }
internal enum class MvEnd { Back, Over, Away }
/** 放不下去的原因：文件没了、登录没了、断了、解不开。 */
internal enum class MvFault { Gone, Lost, Broken, Undecodable }

/** 从点「MV」到关掉。先问清楚放不放得了，再让歌停；放不了时歌一直没停过，除非用户等的时候按了暂停。 */
internal class MvShow(
    val song: MvSong,
    private val deck: MvDeck,
    private val can: MvCan,
    private val scope: CoroutineScope,
    private val ask: suspend () -> List<MvItem>,
    private val open: (MvShow, MvItem, Long) -> MvVideo,
    private val closed: () -> Unit,
) {
    var phase by mutableStateOf(MvPhase.Opening)
        private set
    var why by mutableStateOf("")
        private set
    var items by mutableStateOf<List<MvItem>>(emptyList())
        private set
    var item by mutableStateOf<MvItem?>(null)
        private set
    var video by mutableStateOf<MvVideo?>(null)
        private set
    /** 用户要不要它放，按钮照着写「暂停」或「播放」。 */
    var on by mutableStateOf(true)
        private set
    /** 已经有画面了；在这之前盖着封面。 */
    var seen by mutableStateOf(false)
        private set
    var waiting by mutableStateOf(true)
        private set
    var ratio by mutableStateOf(0f)
        private set
    var duration by mutableStateOf(0L)
        private set
    private var leave: MvLeave? = null
    private var job: Job? = null
    private var at = 0L
    /** 关掉了；窗口可能晚一帧才走，这时按键已经归歌。 */
    var over = false
        private set
    /** 在前台；不在时谁按播放都不出声。 */
    var front = true
        private set
    /** 用户最后是要放还是要停。打开途中说过停的，打开以后也不能自己放起来。 */
    private var wants = true
    /** 用户最后按的是暂停：退出和看完都不接着放歌。离开前台不算用户按的。 */
    private var quiet = false
    /** 点开那一刻在放的歌。 */
    private var before: MvOn? = null
    private var awake = true
    /** 是连不上才停的，不是文件或格式的问题。 */
    private var cutOff = false
    /** 眼前这个视频放出过画面，或是从半路接着开的，它的秒数才算数。 */
    private var underway = false
    /** 试过放不了的，不再自动选它。 */
    private val bad = mutableSetOf<Long>()

    /** 放起来过，歌已经为它停下。 */
    val started get() = item != null
    val songOn get() = deck.song()?.on == true
    /** 正等着网络：还在打开、缓冲放完了，或已经因为连不上停住。手上还有缓冲时不算。 */
    val stranded get() = !over && when (phase) {
        MvPhase.Opening -> true
        MvPhase.On -> waiting
        MvPhase.Failed -> cutOff
        MvPhase.Blocked -> false
    }
    /** MV 已经不占声音，播放、暂停键归歌；正在挑另一个时也一样。 */
    val out get() = over || phase == MvPhase.Blocked || phase == MvPhase.Failed
    fun playable(v: MvItem) = v.id !in bad && mvVerdict(v, can).fit != MvFit.No
    /** 眼前这个不行时，还有别的能放 */
    val another get() = items.any { it.id != item?.id && playable(it) }

    fun start() = load(null, 0)

    private fun load(prefer: Long?, from: Long) {
        phase = MvPhase.Opening
        cutOff = false
        why = ""
        seen = false
        wants = true
        quiet = false
        on = true
        before = deck.song()
        job?.cancel()
        job = scope.launch {
            val found = try { ask() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                cutOff = linkState(e) == LinkState.Lost
                fail(if (e is TvHttpError && e.status == 404) GONE else e.tvMessage("连不上 TrackFerry，MV 没能打开。"))
                return@launch
            }
            if (over) return@launch
            if (!started && newcomer()) { close(MvEnd.Away); return@launch }
            items = found
            if (found.isEmpty()) { fail(GONE); return@launch }
            val same = found.firstOrNull { it.id == prefer && playable(it) }
            val pick = same ?: mvChoose(found, can)
            if (pick == null) block(mvWhyNot(mvVerdict(found[0], can))) else play(pick, if (same != null) from else 0)
        }
    }

    private fun play(v: MvItem, from: Long) {
        if (leave?.over != false) leave = MvLeave(song.id, deck)
        video?.release()
        item = v
        at = from
        underway = from > 0
        seen = false
        waiting = true
        ratio = 0f
        duration = v.duration
        on = front && wants
        why = ""
        phase = MvPhase.On
        video = open(this, v, from).also { it.on = on; if (!awake) it.sleep() }
    }

    /** 换成另一个，从头放。 */
    fun swap(v: MvItem) { if (!over && (v.id != item?.id || phase != MvPhase.On)) { job?.cancel(); wants = true; quiet = false; play(v, 0) } }
    fun retry() { if (phase == MvPhase.Failed) { bad.clear(); load(item?.id, at) } }

    fun hold(play: Boolean) {
        if (over || phase != MvPhase.Opening && phase != MvPhase.On || play && !front) return
        quiet = !play
        // 还没打开时响着的是歌，先替它停下；断网停着的也不能等连上再响；刚接力过来的新歌不动
        if (!play && phase == MvPhase.Opening && !newcomer()) { if (leave == null && songOn) leave = MvLeave(song.id, deck) else deck.pause() }
        halt(play)
    }
    private fun halt(play: Boolean) {
        wants = play
        on = play
        video?.on = play
    }
    fun toggle() = hold(!on)
    /** 手机、网页或音箱发来暂停、停止：歌本来就停着，要停的是 MV。 */
    fun songPaused() {
        hold(false)
        quiet = true
        before = before?.copy(on = false)
    }
    /** 打开途中歌被蓝牙、方向盘或系统停下，也当用户按了暂停。MV 自己让歌停下的不算。 */
    fun songStopped() { if (phase == MvPhase.Opening && leave == null) songPaused() }
    /** 说原因时和关掉以后，播放、暂停键归歌；null 是切换。MV 断在半路时按播放，就是不看了、接着听歌。 */
    fun songHold(play: Boolean?) {
        if (!(play ?: !songOn)) { quiet = true; deck.pause(); return }
        if (leave?.over == false) close(MvEnd.Away)
        deck.resume()
    }
    fun seek(to: Long) { if (phase == MvPhase.On) video?.seek(clampTo(to)) }
    /** 不许一下跳到末尾，免得当成看完了。 */
    fun clampTo(to: Long) = to.coerceIn(0, if (duration > 0) (duration - 1_000).coerceAtLeast(0) else Long.MAX_VALUE)

    // ---- 播放器说的话；换过视频以后，旧的那个说什么都不算

    fun drawn(from: MvVideo) { if (from === video) { seen = true; underway = true } }
    fun shaped(from: MvVideo, r: Float) { if (from === video && r > 0) ratio = r }
    fun state(from: MvVideo, wants: Boolean, buffering: Boolean, length: Long) {
        if (from !== video) return
        on = wants
        waiting = buffering
        if (length > 0) duration = length
    }
    fun ended(from: MvVideo) { if (from === video) close(MvEnd.Over) }

    /** 打开以后才看清的格式放不了。 */
    fun refused(from: MvVideo, verdict: MvVerdict) {
        if (from !== video) return
        val v = item ?: return
        bad += v.id
        val other = if (seen) null else mvChoose(items.filter { it.id !in bad }, can)
        if (other != null) play(other, 0) else block(mvWhyNot(verdict))
    }

    fun broke(from: MvVideo, fault: MvFault) {
        if (from !== video) return
        when (fault) {
            MvFault.Gone -> fail(GONE)
            MvFault.Lost -> fail("电视的登录失效了，请重新配对。")
            MvFault.Broken -> { cutOff = true; fail(if (seen) "MV 放到一半断开了。" else "连不上 TrackFerry，MV 没能放出来。") }
            MvFault.Undecodable -> refused(from, item?.let { mvVerdict(it, can) } ?: MvVerdict(MvFit.Try))
        }
    }

    /** 放不了：说清原因，歌接着放。 */
    private fun block(reason: String) {
        letGo()
        why = reason
        phase = MvPhase.Blocked
        if (quiet) leave?.drop() else leave?.back()
    }
    private fun fail(reason: String) {
        if (over) return
        video?.let { at = it.position }
        letGo()
        why = reason
        phase = MvPhase.Failed
    }
    /** 先放手再动歌，两份解码器不同时占着。 */
    private fun letGo() { video?.release(); video = null }

    // ---- 关掉

    fun close(how: MvEnd = MvEnd.Back) {
        if (over) return
        over = true
        job?.cancel()
        letGo()
        when (if (quiet) MvEnd.Away else how) { MvEnd.Back -> leave?.back(); MvEnd.Over -> leave?.done(); MvEnd.Away -> leave?.drop() }
        closed()
    }

    /** 车机没网，这个 MV 等不来了：关掉，回去听歌。用户停着的就还停着。 */
    fun cut() {
        if (!stranded) return
        val spot = (video?.position ?: at).takeIf { underway }
        over = true
        job?.cancel()
        letGo()
        leave?.carry(spot, on && !quiet && front)
        closed()
    }

    /** 歌在电视上响了（手机、网页或音箱接力过来的）：声音只留一边。 */
    fun songStarted() {
        if (phase == MvPhase.Opening && leave == null && newcomer() || phase != MvPhase.Blocked && leave?.over == false) close(MvEnd.Away)
    }

    /** 点开以后才送来并放起来的歌。原来就在放的，和同一份列表自己放到下一首的，都不算。 */
    private fun newcomer(): Boolean {
        val now = deck.song()?.takeIf { it.on } ?: return false
        val was = before?.takeIf { it.on } ?: return true
        return now.entry != was.entry && !deck.holds(was.entry)
    }

    /** 按下一首：关掉 MV，放列表里的下一首；没有下一首时像平常那样关掉。 */
    fun next() {
        if (over) return
        val now = deck.song()
        if (now == null || now.count < 2) { close(if (now?.track == song.id) MvEnd.Over else MvEnd.Back); return }
        close(MvEnd.Away)
        deck.next()
    }

    /** 离开前台、屏保或待机：停下，不转成只放声音，回来也等人按。还没放起来的就算了，歌照常。 */
    fun pause() { front = false; if (phase == MvPhase.Opening && !started) close() else if (!out) halt(false) }
    fun resumed() { front = true }
    fun sleep() { awake = false; video?.sleep(); seen = false }
    fun wake() { awake = true; video?.wake() }

    private companion object { const val GONE = "这个 MV 的文件不在了，可能被移走或删除。" }
}

// ---- 遥控器

/** Stage：只有画面；Buttons：按钮打开着；Pick：在挑另一个视频；Notice：停下来说原因。 */
internal enum class MvMode { Stage, Buttons, Pick, Notice }
/** Pass 交给焦点自己走；None 是吃掉不做事，不让它漏给后面的歌。 */
internal enum class MvDo { Pass, None, Toggle, Play, Pause, Rewind, Forward, Restart, Show, Hide, Next, SongToggle, SongPlay, SongPause }

/**
 * 现在是哪一种。画面出来之前按钮一直在，焦点有看得见的地方落；出来以后没打开过按钮就只剩画面。
 */
internal fun mvMode(phase: MvPhase, seen: Boolean, buttons: Boolean, picking: Boolean): MvMode = when {
    picking -> MvMode.Pick
    phase == MvPhase.Blocked || phase == MvPhase.Failed -> MvMode.Notice
    buttons || !seen -> MvMode.Buttons
    else -> MvMode.Stage
}

/**
 * 一个键在现在该做什么。播放键在哪都管 MV；只有说原因的时候 MV 已经不占声音，归歌。
 * [down] 为假是松手：会关掉 MV 的键等松手才做，否则按住时后面几下会落到歌上。
 */
internal fun mvKey(code: Int, mode: MvMode, down: Boolean, repeat: Int = 0): MvDo {
    val first = down && repeat == 0
    fun once(act: MvDo) = if (first) act else MvDo.None
    if (mode == MvMode.Notice) return when (code) {
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> once(MvDo.SongToggle)
        KeyEvent.KEYCODE_MEDIA_PLAY -> once(MvDo.SongPlay)
        KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> once(MvDo.SongPause)
        else -> MvDo.Pass
    }
    fun lift(act: MvDo) = if (down) MvDo.None else act
    when (code) {
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> return once(MvDo.Toggle)
        KeyEvent.KEYCODE_MEDIA_PLAY -> return once(MvDo.Play)
        KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> return once(MvDo.Pause) // 停止不能关掉 MV：关掉后歌会接着响
        KeyEvent.KEYCODE_MEDIA_NEXT -> return lift(MvDo.Next)
        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> return once(MvDo.Restart)
        KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD, KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD -> return if (down) MvDo.Rewind else MvDo.None
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD, KeyEvent.KEYCODE_MEDIA_STEP_FORWARD -> return if (down) MvDo.Forward else MvDo.None
    }
    if (mode == MvMode.Pick) return MvDo.Pass
    return when (code) {
        KeyEvent.KEYCODE_DPAD_UP -> once(if (mode == MvMode.Buttons) MvDo.Hide else MvDo.Show)
        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU -> once(if (mode == MvMode.Buttons) MvDo.None else MvDo.Show)
        else -> if (mode == MvMode.Buttons) MvDo.Pass else when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) MvDo.Rewind else MvDo.None
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) MvDo.Forward else MvDo.None
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_BUTTON_A -> once(MvDo.Toggle)
            else -> MvDo.Pass
        }
    }
}

/** 没人动时按钮和进度条该不该收起。收按钮不算有人动，否则进度条又要多留一轮。 */
internal fun mvRests(on: Boolean, seen: Boolean, mode: MvMode, holding: Boolean = false) =
    on && seen && !holding && (mode == MvMode.Stage || mode == MvMode.Buttons)

/** 返回键：先收起挑选和按钮，再关掉。null 是关掉；画面还没出来时按钮收不起来，直接关。 */
internal fun mvBack(mode: MvMode, seen: Boolean = true): MvMode? = when (mode) {
    MvMode.Pick -> MvMode.Buttons
    MvMode.Buttons -> if (seen) MvMode.Stage else null
    MvMode.Stage, MvMode.Notice -> null
}

/** 左右键一下 10 秒；按住时隔一会儿走一步，越久一步越大。 */
internal class MvJump {
    private var since = 0L
    private var last = 0L
    fun step(repeat: Int, now: Long): Long {
        if (repeat == 0) { since = now; last = now; return 10_000 }
        if (now - last < 250) return 0
        last = now
        val held = now - since
        return if (held < 2_000) 10_000 else if (held < 5_000) 20_000 else 30_000
    }
}
