package com.trackferry.tv

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/*
 * 「存歌上车」页面用的话术和勾选动作，画面在 CarKeepScreen.kt 和 CarOffline.kt。
 * 存歌本身在 CarKeeper，这里只读它的快照、替用户按按钮。
 */

// ——— 话术 ———

/** 总状态下面能按的事。 */
internal enum class KeepAct(val label: String) {
    Pause("暂停"), Resume("继续"), Once("这次允许"), Always("以后都允许"), NotNow("先不存"),
    Retry("全部重试"), Which("看是哪几首"), Clean("去设置里清理"), Again("再试一次"), Songs("听车里的歌"),
}

/** [alert]：要用户拿主意，或有歌没存下。 */
internal data class KeepNotice(val title: String, val detail: String, val acts: List<KeepAct>, val alert: Boolean = false)

/** 没存下的歌各是什么原因。 */
internal data class KeepFaults(val gone: Int = 0, val unfit: Int = 0, val later: Int = 0) {
    val words get() = listOfNotNull(
        "曲库里没有了 $gone 首".takeIf { gone > 0 }, "这台车机放不了 $unfit 首".takeIf { unfit > 0 }, "暂时没存下 $later 首".takeIf { later > 0 },
    ).joinToString("，")
}

private const val GONE = "曲库里没有了"
private const val UNFIT = "这台车机放不了"
private const val LATER = "暂时没存下"

/** 没存下的原因；没出错的是 null。 */
internal fun faultOf(task: KeepTask): String? = when {
    task.phase == KeepPhase.Missing -> GONE
    task.phase != KeepPhase.Failed -> null
    task.reason == UNFIT -> UNFIT
    else -> LATER
}

internal fun faultsOf(tasks: Iterable<KeepTask>): KeepFaults {
    val all = tasks.mapNotNull(::faultOf).groupingBy { it }.eachCount()
    return KeepFaults(all[GONE] ?: 0, all[UNFIT] ?: 0, all[LATER] ?: 0)
}

internal fun timeLeft(seconds: Long): String {
    val minutes = (seconds + 59) / 60
    return when {
        seconds < 60 -> "不到 1 分钟"
        minutes < 60 -> "大约还要 $minutes 分钟"
        minutes % 60 == 0L -> "大约还要 ${minutes / 60} 小时"
        else -> "大约还要 ${minutes / 60} 小时 ${minutes % 60} 分钟"
    }
}

/** 「没存下的歌」上面那句。点了重试，列表会先空下来，那只是重新排上了队。 */
internal fun faultNote(count: Int, s: KeepSummary, offline: Boolean): String = when {
    count > 0 -> "$count 首。点一首只重试它。"
    s.status == KeepStatus.Loading -> "正在读取…"
    s.status == KeepStatus.StorageError -> "车机的存储打不开，稍后再看。"
    s.stored == s.total -> "都存下了，没有要重试的。"
    offline -> "现在没网，连上后重试。"
    s.status == KeepStatus.Paused -> "已重新排队，存歌暂停着，点「继续」才会存。"
    else -> "已重新排队。"
}

/** 总状态怎么说、能做什么。[rested] 是系统到点让存歌停下，不是用户按的暂停。 */
internal fun keepNotice(s: KeepSummary, faults: KeepFaults, offline: Boolean, rested: Boolean, size: (Long) -> String): KeepNotice {
    val count = "存好 ${s.stored} / ${s.total} 首"
    val left = (s.estimatedBytes - s.bytes).coerceAtLeast(0)
    val which = if (s.failed > 0) listOf(KeepAct.Which) else emptyList()
    val allStored = s.total > 0 && s.stored == s.total
    val done = if (s.total == 1) "1 首存好了" else "${s.total} 首都存好了"
    fun notice(title: String, detail: String, vararg acts: KeepAct, alert: Boolean = false, songs: Boolean = true) =
        KeepNotice(title, detail, acts.toList() + (if (songs) listOf(KeepAct.Songs) else emptyList()), alert)
    return when (s.status) {
        KeepStatus.Loading -> notice("正在读取车里的歌…", "马上就好。")
        KeepStatus.StorageError -> notice("车机的存储打不开", "没有删掉任何歌。再试一次，还不行就重启车机。", KeepAct.Again, alert = true)
        KeepStatus.Idle -> notice("还没选要存的歌", if (offline) "现在没网。连上家里的 Wi-Fi 或手机热点，再来勾歌单。" else "勾上想听的歌单就开始存，存好后路上没网也能听。")
        KeepStatus.Saving -> if (allStored) notice(done, "没网也能听。还在补封面和歌词。", KeepAct.Pause, *which.toTypedArray())
        else notice("存好 ${s.stored} 首，共 ${s.total} 首",
            listOfNotNull(s.secondsLeft?.let { "正在存，${timeLeft(it)}。" } ?: "正在存，还在算要多久。",
                "${s.shortSongs} 首放不下，还差 ${size(s.shortBytes)}。".takeIf { s.shortSongs > 0 },
                "${s.failed} 首没存下。".takeIf { s.failed > 0 }).joinToString(""),
            KeepAct.Pause, *which.toTypedArray())
        KeepStatus.Paused -> notice("已暂停，$count", if (rested) "存了很久，系统让它歇一下。点「继续」接着存。" else "点「继续」接着存。", KeepAct.Resume, *which.toTypedArray())
        KeepStatus.Offline -> if (allStored) notice(done, "没网也能听。", *which.toTypedArray())
        else notice("没网了，$count", if (s.stored > 0) "存好的现在就能听，连上后自动接着存。" else "连上后自动接着存。", *which.toTypedArray())
        KeepStatus.Metered -> notice("要用现在的网络存吗？", "$count。现在用的是热点或外面的网络，" + when {
            left > 0 && s.unknownSongs > 0 -> "剩下的大约要 ${size(left)} 流量，另有 ${s.unknownSongs} 首还不知道多大。"
            left > 0 -> "剩下的大约要 ${size(left)} 流量。"
            else -> "剩下的歌还不知道多大。"
        }, KeepAct.Once, KeepAct.Always, KeepAct.NotNow, alert = true)
        KeepStatus.NoSpace -> notice("空间不够，$count",
            "${s.shortSongs} 首放不下，还差 ${size(s.shortBytes)}。可以取消几张不听的歌单，或到「设置 → 车机模式」清空自动存的歌。",
            KeepAct.Clean, KeepAct.Again, *which.toTypedArray(), alert = true)
        KeepStatus.Complete -> notice(done, "占 ${size(s.bytes)}，没网也能听。")
        KeepStatus.Failed -> notice("存好 ${s.stored} / ${s.total} 首，${s.failed} 首没存下", faults.words.ifEmpty { "可以再试一次" } + "。",
            KeepAct.Retry, KeepAct.Which, alert = true)
    }
}

/** 「设置」里存歌上车那一行的小字。 */
internal fun keepLine(s: KeepSummary, notice: KeepNotice): String = when (s.status) {
    KeepStatus.Idle, KeepStatus.Loading -> "趁有网把想听的歌存到车里，路上没网也能听"
    KeepStatus.Saving -> if (s.total > 0 && s.stored == s.total) notice.title else "正在存歌，${notice.title}"
    KeepStatus.Metered -> "存歌在等你确认网络"
    else -> notice.title
}

// ——— 首页的提醒 ———

/** 要用户处理的一件事。[songs] 是牵涉到的歌，认是不是同一个问题就靠它；存储打不开时没有归属，也没有歌。 */
internal data class KeepIssue(val owner: String, val kind: KeepStatus, val songs: Set<Long> = emptySet()) {
    /** 首页胶囊上的字，越短越好。 */
    val words get() = when (kind) {
        KeepStatus.Metered -> "存歌待确认"
        KeepStatus.NoSpace -> "空间不够"
        KeepStatus.Failed -> "${songs.size} 首没存下"
        else -> "存储打不开"
    }
}

private fun KeepProgress.waiting() = songs.values.filter { it.phase == KeepPhase.Pending || it.phase == KeepPhase.Saving }.mapTo(HashSet()) { it.song.id }
private fun KeepProgress.faulty() = songs.values.filter { faultOf(it) != null }.mapTo(HashSet()) { it.song.id }

/** 平时、正在存、存好了都是 null。 */
internal fun issueOf(now: KeepProgress): KeepIssue? = when (now.status) {
    KeepStatus.StorageError -> KeepIssue("", now.status)
    KeepStatus.Metered, KeepStatus.NoSpace -> KeepIssue(now.owner, now.status, now.waiting())
    KeepStatus.Failed -> KeepIssue(now.owner, now.status, now.faulty())
    else -> null
}

/** 用户看过的问题，按种类记着牵涉的歌。[broken] 是存储打不开，不分服务器。 */
internal data class KeepSeen(val owner: String = "", val songs: Map<KeepStatus, Set<Long>> = emptyMap(), val broken: Boolean = false) {
    fun covers(issue: KeepIssue): Boolean =
        if (issue.kind == KeepStatus.StorageError) broken else owner == issue.owner && songs[issue.kind]?.containsAll(issue.songs) == true

    fun plus(issue: KeepIssue): KeepSeen = when {
        issue.kind == KeepStatus.StorageError -> copy(broken = true)
        owner == issue.owner -> copy(songs = songs + (issue.kind to issue.songs))
        else -> copy(owner = issue.owner, songs = mapOf(issue.kind to issue.songs))
    }

    /** 解决了的划掉，以后再犯算新的。断网又连上这种来回不算解决。 */
    fun settle(now: KeepProgress): KeepSeen {
        if (now.owner.isEmpty() || now.status == KeepStatus.Loading || now.status == KeepStatus.StorageError) return this
        if (now.owner != owner) return copy(broken = false)
        val left = songs.mapNotNull { (kind, old) ->
            val still = if (old.isEmpty()) old else old intersect if (kind == KeepStatus.Failed) now.faulty() else now.waiting()
            // 只是要查歌单更新时，等确认的本来就没有歌，留到用户答过再划掉
            if (still.isEmpty() && old.isNotEmpty()) null else kind to still
        }.toMap()
        return copy(songs = left, broken = false)
    }
}

/** 首页只提醒没看过的问题。看过「存歌上车」就记下，重开应用也不再提。 */
internal object KeepAlerts {
    private val kinds = listOf(KeepStatus.Metered, KeepStatus.NoSpace, KeepStatus.Failed)
    private val open = MutableStateFlow<KeepIssue?>(null)
    private val fresh = MutableStateFlow<KeepIssue?>(null)
    /** 现在的问题，看没看过都算。 */
    val issue: StateFlow<KeepIssue?> = open
    /** 首页要提的。 */
    val hint: StateFlow<KeepIssue?> = fresh
    private var seen = KeepSeen()
    private var answered = false

    private fun store(context: Context) = context.getSharedPreferences("car", Context.MODE_PRIVATE)

    /** 一直跟着存歌的快照，页面离开就停。 */
    suspend fun watch(context: Context): Unit = withContext(Dispatchers.Default) {
        load(context)
        CarKeeper.state.collect { follow(context, it) }
    }

    @Synchronized internal fun load(context: Context) {
        val kept = store(context)
        fun ids(kind: KeepStatus) = kept.getString("seen_${kind.name}", null)?.let { text -> kind to text.split(',').mapNotNullTo(HashSet()) { it.toLongOrNull() } }
        seen = KeepSeen(kept.getString("seen_owner", null).orEmpty(), kinds.mapNotNull(::ids).toMap(), kept.getBoolean("seen_broken", false))
        answered = false
        fresh.value = open.value?.takeUnless(seen::covers)
    }

    @Synchronized internal fun follow(context: Context, now: KeepProgress) {
        var next = seen.settle(now)
        if (answered && now.status != KeepStatus.Metered && now.status != KeepStatus.Loading) {
            answered = false
            next = next.copy(songs = next.songs - KeepStatus.Metered)
        }
        // 存歌时每秒少几首，不必每次都写盘：重开后照快照再划一遍就是
        keep(context, next, write = next.songs.keys != seen.songs.keys || next.broken != seen.broken)
        open.value = issueOf(now)
        fresh.value = open.value?.takeUnless(seen::covers)
    }

    @Synchronized fun saw(context: Context, issue: KeepIssue) {
        if (seen.covers(issue)) return
        keep(context, seen.plus(issue), write = true)
        fresh.value = open.value?.takeUnless(seen::covers)
    }

    /** 用不用现在的网络，用户答过了；下次再问是新的一次。状态要过一会儿才变，变了再划掉，免得又闪出来。 */
    @Synchronized fun answer() { answered = true }

    private fun keep(context: Context, next: KeepSeen, write: Boolean) {
        seen = next
        if (!write) return
        val edit = store(context).edit().putString("seen_owner", next.owner).putBoolean("seen_broken", next.broken)
        for (kind in kinds) {
            val ids = next.songs[kind]
            if (ids == null) edit.remove("seen_${kind.name}") else edit.putString("seen_${kind.name}", ids.joinToString(","))
        }
        edit.apply()
    }
}

/** 还没读歌单时按一首四分钟估；原文件大小不一，不猜。 */
internal fun roughBytes(songs: Int, kbps: Int): Long? = if (kbps <= 0 || songs <= 0) null else songs * 240_000L * kbps / 8

internal fun bytesOf(songs: List<NasTrack>, kbps: Int): Long? {
    if (kbps <= 0) return null
    val known = songs.filter { it.id > 0 }.distinctBy { it.id }.sumOf { it.duration.coerceAtLeast(0) }
    return (known * kbps / 8).takeIf { it > 0 }
}

/** 来源那一行的小字。 */
internal fun sourceNote(state: KeepListState?, reading: Boolean, count: Int, rough: String?): String {
    if (reading) return "正在处理…"
    if (state == null) return listOfNotNull("$count 首".takeIf { count > 0 }, rough?.let { "约 $it" }).joinToString(" · ")
    val all = state.list.ids.size
    val skipped = "${state.list.skipped} 首在线歌不存".takeIf { state.list.skipped > 0 }
    val done = if (state.stored == all) when (all) { 0 -> "没有能存的歌"; 1 -> "存好了"; else -> "$all 首都存好了" } else "存好 ${state.stored} / $all 首"
    val more = when {
        state.failed > 0 -> "${state.failed} 首没存下"
        state.status == KeepStatus.Paused -> "已暂停"
        state.status == KeepStatus.Metered -> "等确认网络"
        state.status == KeepStatus.Offline -> "等有网"
        state.status == KeepStatus.NoSpace -> "空间不够"
        else -> null
    }
    return listOfNotNull(done, more, skipped).joinToString(" · ")
}

/** 歌曲菜单里那一行。[own] 是单独存的，不是跟着歌单存的。 */
internal data class CarSongWords(val label: String, val note: String, val on: Boolean)
internal fun carSongWords(task: KeepTask?, own: Boolean, busy: Boolean, sure: Boolean): CarSongWords {
    if (busy) return CarSongWords("存到车里", "正在处理…", task != null)
    if (task == null) return CarSongWords("存到车里", "没网也能听", false)
    val fault = faultOf(task)
    val label = when {
        fault != null -> "没存到车里：$fault"
        task.phase == KeepPhase.Stored -> if (own) "已存到车里" else "已随歌单存到车里"
        else -> if (own) "正在等着存到车里" else "正随歌单存到车里"
    }
    return CarSongWords(label, if (!own) "" else if (sure) "再点一次就取消" else "点一下取消", true)
}

internal fun dropWords(only: Int, shared: Int, gone: Boolean): String = listOfNotNull(
    if (only == 0) "里面的歌别处也勾了，都会留着。"
    else if (gone) "有 $only 首只在这里用到。现在没开自动存歌，取消后会从车里删掉。"
    else "有 $only 首只在这里用到，会变回自动存的，空间不够时可能被清掉。",
    "另外 $shared 首别处也勾了，照样留着。".takeIf { only > 0 && shared > 0 },
).joinToString("")

// ——— 勾选 ———

internal data class CarPick(val key: KeepKey, val title: String, val item: Collection? = null, val song: NasTrack? = null) {
    companion object {
        private val sources = setOf("playlist", "favorites", "album", "artist")
        fun of(item: Collection): CarPick? = if (item.source in sources) CarPick(KeepKey.of(item), item.title, item) else null
        fun of(song: NasTrack): CarPick? = if (song.id > 0) CarPick(KeepKey.song(song.id), song.title, song = song) else null
    }
}

internal sealed interface CarAsk {
    /** 放不下。[need] 是新勾的，[queued] 是早先勾了还没存完的，[room] 是还能放的。 */
    data class NoRoom(val pick: CarPick, val need: Long, val queued: Long, val room: Long) : CarAsk
    /** [owner] 是问的时候那台服务器，取消只动它的。 */
    data class Drop(val owner: String, val key: KeepKey, val title: String, val only: Int, val shared: Int, val gone: Boolean) : CarAsk
}

/** 快照是当前配对这台的。刚换完服务器的一两秒里还是上一台的，不能拿来问。 */
internal val KeepProgress.current get() = owner == NasPlayback.connection?.let { CarLibrary.owner(it.link) }

/** 勾选要读歌单、算大小，用户可以勾完就走，所以不跟着页面的作用域。 */
internal object CarPicks {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val working = MutableStateFlow(emptySet<KeepKey>())
    private val words = MutableStateFlow("")
    private val asking = MutableStateFlow<CarAsk?>(null)
    val busy: StateFlow<Set<KeepKey>> = working
    val said: StateFlow<String> = words
    val ask: StateFlow<CarAsk?> = asking

    /** 一次只问一件，后来的等前面的答完。 */
    private val floor = Mutex()
    private var reply = CompletableDeferred<Boolean>()
    /** 最后勾的那张。读歌单各读各的，估算、询问、落库按勾的先后来，后一张才算得到前一张占的地方。 */
    private var last: Job? = null

    fun hush() { words.value = "" }
    fun answer(yes: Boolean) { reply.complete(yes) }
    fun dismiss() = answer(false)
    /** 换服务器、解除或撤销配对：原来那台的询问和提示都收掉。连接换好以后再调。 */
    fun reset() { dismiss(); hush() }

    private fun pairing() = NasPlayback.connection?.pairing
    /** 已经不是 [from] 那台了，剩下的不做，也不出声。 */
    private fun stay(from: Pair<String, String>?) { if (pairing() != from) throw CancellationException() }

    private suspend fun confirm(from: Pair<String, String>?, ask: CarAsk): Boolean = floor.withLock {
        stay(from)
        reply = CompletableDeferred()
        asking.value = ask
        try { reply.await() } finally { asking.value = null }
    }

    fun toggle(context: Context, pick: CarPick) {
        if (CarKeeper.state.value.byKey[pick.key] != null) askDrop(pick.key, pick.title) else add(context, pick)
    }

    fun add(context: Context, pick: CarPick) {
        val from = pairing()
        val before = last
        last = work(pick.key, "没存上，稍后再试") {
            // 读成什么样都等前一张完了再说：后一张只等这一张，这里先走，它就越过前一张了
            val listing = try {
                if (pick.item != null && CarNet.offline.value) return@work "现在没网，连上后再勾"
                pick.item?.let { CarKeeper.read(it) }
            } finally { before?.join() }
            val songs = listing?.queue?.tracks ?: listOf(checkNotNull(pick.song))
            if (songs.none { it.id > 0 }) return@work "「${pick.title}」里没有能存的歌，在线歌不存"
            stay(from)
            lack(context, pick, songs)?.let { if (!confirm(from, it)) return@work "" }
            stay(from)
            val skipped = if (pick.item != null && listing != null) CarKeeper.select(context, pick.item, listing) else CarKeeper.select(context, songs.single())
            withTimeoutOrNull(3_000) { CarKeeper.list(pick.key).first { it != null } }
            "「${pick.title}」勾上了" + when {
                CarMode.keepPaused.value -> "，存歌暂停着，点「继续」才会存"
                skipped > 0 -> "，其中 $skipped 首在线歌不存"
                CarNet.offline.value -> "，连上后开始存"
                else -> ""
            }
        } ?: last
    }

    private suspend fun lack(context: Context, pick: CarPick, songs: List<NasTrack>): CarAsk.NoRoom? {
        val now = CarKeeper.state.value
        val fresh = withContext(Dispatchers.Default) { songs.filter { it.id > 0 && it.id !in now.songs } }
        if (fresh.isEmpty()) return null
        val need = CarKeeper.estimate(context, fresh).bytes
        val queued = (now.estimatedBytes - now.bytes).coerceAtLeast(0)
        // 听过自动存的会给特意存的让位
        val spare = (CarStore.used.value - CarKeeper.usage(context).sumOf { it.bytes }).coerceAtLeast(0)
        val room = CarKeeper.available(context) + spare
        return if (need + queued <= room) null else CarAsk.NoRoom(pick, need, queued, room)
    }

    fun askDrop(key: KeepKey, title: String) {
        val from = pairing()
        scope.launch {
            val now = CarKeeper.state.value
            if (!now.current) return@launch
            val ask = withContext(Dispatchers.Default) {
                val mine = now.byKey[key]?.list?.ids?.toHashSet() ?: return@withContext null
                val others = HashSet<Long>()
                for (list in now.lists) if (list.list.key != key) others.addAll(list.list.ids)
                val shared = mine.count { it in others }
                CarAsk.Drop(now.owner, key, title, mine.size - shared, shared, CarMode.keep.value == CarKeep.Off)
            } ?: return@launch
            if (confirm(from, ask)) drop(ask.owner, key, title)
        }
    }

    fun drop(owner: String, key: KeepKey, title: String) {
        work(key, "没取消成，稍后再试") {
            CarKeeper.unselect(key, owner)
            withTimeoutOrNull(3_000) { CarKeeper.list(key).first { it == null } }
            "「$title」已取消"
        }
    }

    /** 设置里删歌、换音质这类要一会儿的事，离开页面也做完。同时只做一件，做完说一句。 */
    val CHORE = KeepKey("chore", "")
    fun chore(failed: String, act: suspend () -> String) { work(CHORE, failed, act) }

    /** [act] 回做完要说的话，空的就不说。中途换了服务器也不说。 */
    private fun work(key: KeepKey, failed: String, act: suspend () -> String): Job? {
        if (key in working.value) return null
        val from = pairing()
        working.update { it + key }
        words.value = ""
        return scope.launch {
            val result = try { act() } catch (e: CancellationException) { throw e }
            catch (e: IllegalStateException) { if (CarLibrary.trusted) failed else "车机的存储打不开，$failed" }
            catch (e: Exception) { e.tvMessage(failed) }
            finally { working.update { it - key } }
            if (result.isNotEmpty() && pairing() == from) words.value = result
        }
    }

    fun act(context: Context, act: KeepAct) {
        if (act == KeepAct.Once || act == KeepAct.Always || act == KeepAct.NotNow) KeepAlerts.answer()
        when (act) {
            KeepAct.Pause, KeepAct.NotNow -> CarKeeper.pause(context)
            // 系统叫停过的，用户在眼前点继续才重新申请
            KeepAct.Resume -> { CarKeepService.opened(); CarKeeper.resume(context) }
            KeepAct.Again -> CarKeeper.changed()
            KeepAct.Once -> CarKeeper.confirmHotspot(context)
            KeepAct.Always -> CarKeeper.allowMetered(context, true)
            KeepAct.Retry -> retry(null)
            KeepAct.Which, KeepAct.Clean, KeepAct.Songs -> Unit
        }
    }

    fun retry(track: Long?) {
        scope.launch {
            try { CarKeeper.retry(track); words.value = if (track == null) "正在重试" else "正在重试这首" }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { words.value = "没能重试，稍后再试" }
        }
    }
}

// ——— 给页面收集的几样，都在后台算 ———

internal data class CarFault(val song: NasTrack, val reason: String)

/** 只有勾选变了才变，存歌的进度不会触发它。 */
internal val keptLists: Flow<List<KeptList>> =
    CarKeeper.state.map { now -> now.lists.map { it.list } }.distinctUntilChanged().flowOn(Dispatchers.Default)

internal val keepFaults: Flow<KeepFaults> =
    CarKeeper.state.map { if (it.failed == 0) KeepFaults() else faultsOf(it.songs.values) }.distinctUntilChanged().flowOn(Dispatchers.Default)

internal val faultySongs: Flow<List<CarFault>> = CarKeeper.state.map { now ->
    now.songs.values.mapNotNull { task -> faultOf(task)?.let { CarFault(task.song, it) } }.sortedBy { it.reason }
}.distinctUntilChanged().flowOn(Dispatchers.Default)

/** 能放的歌。[heard] 是听过自动存下的，[alone] 是单独勾的单曲。 */
internal data class CarSongShelf(val all: List<NasTrack>, val heard: List<NasTrack>, val alone: List<NasTrack>, val auto: Set<Long>)

internal fun carShelf(playable: List<NasTrack>, kept: Set<Long>, lists: List<KeptList>): CarSongShelf {
    val single = lists.filter { it.key.type == "song" }.flatMapTo(HashSet()) { it.ids }
    val heard = playable.filter { it.id !in kept }
    return CarSongShelf(playable, heard, playable.filter { it.id in single }, heard.mapTo(HashSet()) { it.id })
}

/** 正在存时每秒都有新歌，几千首的列表三秒换一次就够。 */
internal fun <T> Flow<T>.unhurried(): Flow<T> = conflate().transform { emit(it); delay(3_000) }

internal val carSongShelf: Flow<CarSongShelf> = combine(
    CarStore.songs, CarKeeper.state.map { it.songs.keys }.distinctUntilChanged(), keptLists,
) { copies, kept, lists -> carShelf(copies.map { it.song }, kept, lists) }.unhurried().flowOn(Dispatchers.Default)

/** 一张列表里能放的歌，顺序和续播位置照旧。 */
internal fun carQueue(key: KeepKey): Flow<ListeningQueue?> =
    CarKeeper.list(key).map { CarKeeper.state.value.queue(key) }.unhurried().flowOn(Dispatchers.Default)
