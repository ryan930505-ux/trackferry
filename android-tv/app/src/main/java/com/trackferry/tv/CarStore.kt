package com.trackferry.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/*
 * 车机上把曲库的歌存在本机。只在车机模式打开时用，关着时这个文件里的东西都不会碰到。
 * 只存曲库的歌：在线歌每次取都可能换一个音源，前后两段对不上，所以不存。
 */

private const val MB = 1L shl 20
private const val GB = 1L shl 30

/** 最多存多少。 */
internal enum class CarKeep(val key: String, val label: String, val note: String, val bytes: Long) {
    Off("off", "关闭", "不存歌，每次都从网络取", 0),
    Half("500m", "500 MB", "320k 的歌约 50 首", 500 * MB),
    One("1g", "1 GB", "320k 的歌约 100 首", GB),
    Three("3g", "3 GB", "320k 的歌约 300 首", 3 * GB),
    Eight("8g", "8 GB", "320k 的歌约 800 首", 8 * GB),
}

/** 没选过时按剩余空间定，宁可少存。 */
internal fun keepByDefault(free: Long): CarKeep = when {
    free >= 32 * GB -> CarKeep.Three
    free >= 10 * GB -> CarKeep.One
    free >= 3 * GB -> CarKeep.Half
    else -> CarKeep.Off
}

/** 不管上限选多大，都给车机自己留这么多。 */
internal fun spareSpace(disk: Long): Long = maxOf(512 * MB, disk / 20)

/** 首次配对沿用旧版的编号，之后由 CarLibrary 按 pin 找回。 */
internal fun carOwner(pin: String, token: String): String =
    MessageDigest.getInstance("SHA-256").digest("$pin\n$token".toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
internal fun carKey(owner: String, track: Long, kbps: Int) = "$owner/$track/$kbps"

private fun rank(kbps: Int) = if (kbps == 0) Int.MAX_VALUE else kbps

/** 放哪一份：要的那份或更好的存了就用；没网时别的音质也行；都没有就去取要的那份。 */
internal fun pickCopy(want: Int, stored: Set<Int>, offline: Boolean): Int =
    stored.filter { rank(it) >= rank(want) }.minByOrNull(::rank) ?: stored.takeIf { offline }?.maxByOrNull(::rank) ?: want

/** 报错页、登录页不是歌。没写类型的照收，解不开时会丢掉。 */
internal fun audioType(type: String?): Boolean {
    val t = type.orEmpty().substringBefore(';').trim().lowercase()
    return !(t.startsWith("text/") || t.endsWith("json") || t.endsWith("xml") || t.endsWith("html"))
}

/**
 * 这份音频是哪一版：总长，加上原文件的修改时间。曲库接口没有版本字段，能认的只有这两样。
 * 转码文件的修改时间每次取都会变，不能用。
 */
internal data class CarVersion(val total: Long, val stamp: String) {
    fun same(other: CarVersion) = total == other.total && (stamp.isEmpty() || other.stamp.isEmpty() || stamp == other.stamp)
}
internal fun versionOf(code: Int, range: String?, length: String?, modified: String?, kbps: Int): CarVersion? {
    val total = (if (code == 206) range?.substringAfterLast('/', "") else if (code == 200) length else null)?.trim()?.toLongOrNull() ?: return null
    return if (total <= 0) null else CarVersion(total, if (kbps == 0) modified.orEmpty() else "")
}

/** 存着的一份。[full] 才能拿来放。 */
internal data class CarCopy(val key: String, val track: Long, val kbps: Int, val bytes: Long, val full: Boolean, val used: Long, val song: NasTrack)

/**
 * 再写 [need] 字节要先删哪些：半截的先走，然后是最久没听的，[keep] 里的不动。
 * 全删了也放不下时 fits 是 false，这首就不存。
 */
internal data class CarRoom(val out: List<String>, val fits: Boolean)
internal fun makeRoom(copies: List<CarCopy>, need: Long, used: Long, limit: Long, free: Long, spare: Long, keep: Set<Long>): CarRoom {
    var over = maxOf(used + need - limit, need + spare - free)
    if (over <= 0) return CarRoom(emptyList(), true)
    val out = mutableListOf<String>()
    for (c in copies.filter { it.track !in keep }.sortedWith(compareBy({ it.full }, { it.used }))) {
        out += c.key
        over -= c.bytes
        if (over <= 0) return CarRoom(out, true)
    }
    return CarRoom(out, false)
}

/** 曲库里的文件换过了，和手上这份对不上。 */
internal class SongChanged : IOException("这首歌的文件换过了")
internal class NoRoom(val shortage: Long, val total: Long) : IOException("车机空间不够")

@androidx.annotation.OptIn(UnstableApi::class)
internal object CarStore {
    private const val TOTAL = "tf_total"
    private const val STAMP = "tf_stamp"
    private const val USED = "tf_used"
    private const val CHECKED = "tf_checked"
    private const val SONG = "tf_song"
    private const val KEPT = "tf_kept"
    private const val FINISHED = "tf_finished"
    private const val REMOVE = "tf_remove"
    private const val DAY = 24 * 3600_000L

    /** 预存在主线程停。已经交给 IO 的取流和附件写入，清空后不能再提交。 */
    var stopAhead: (() -> Unit)? = null
    @Volatile private var generation = 0L
    private val writing = mutableSetOf<Sink>()
    private var database: StandaloneDatabaseProvider? = null
    @Volatile private var cache: SimpleCache? = null
    @Volatile private var root: File? = null
    private val copies = ConcurrentHashMap<String, CarCopy>()
    private val byTrack = ConcurrentHashMap<String, Set<String>>()
    private val extraSizes = mutableMapOf<String, Long>()
    private val keptExtras = mutableSetOf<String>()
    private var automatic = 0L
    private var extras = 0L
    private var dirty = false
    private val artwork = HashMap<String, String>()
    private val names = ConcurrentHashMap<String, NasTrack>()
    /** 正在放的地址用的是哪一份。中途断流重开也还是它。 */
    private val pins = ConcurrentHashMap<String, Int>()
    private val doomed: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    /** 正在放和马上要放的，腾地方时不删。 */
    @Volatile var keep: Set<Long> = emptySet()
    private val shown = MutableStateFlow<List<CarCopy>>(emptyList())
    private val taken = MutableStateFlow(0L)
    /** 存完整的歌，最近听的在前，一首只列一次。 */
    val songs: StateFlow<List<CarCopy>> = shown
    val used: StateFlow<Long> = taken

    @Volatile private var ownerOf: Pair<TvLink, String>? = null
    private fun owner(): String {
        val link = NasPlayback.connection?.link ?: return ""
        ownerOf?.let { (known, id) -> if (known.token == link.token && known.server.pin == link.server.pin) return id }
        return CarLibrary.owner(link).also { ownerOf = link to it }
    }

    private fun home(context: Context) = File(context.noBackupFilesDir, "car_songs")
    private val more: File? get() = root?.let { File(it.parentFile, "car_songs_more") }

    private fun openCache(context: Context): SimpleCache {
        cache?.let { return it }
        val db = StandaloneDatabaseProvider(context.applicationContext)
        database = db
        val made = SimpleCache(home(context), NoOpCacheEvictor(), db)
        try { made.checkInitialization() } catch (e: Exception) { made.release(); throw e }
        cache = made
        return made
    }

    private fun recover(context: Context): List<RecoveredSong> {
        if (!home(context).exists()) return emptyList()
        val store = openCache(context)
        return store.keys.mapNotNull { key ->
            val meta = store.getContentMetadata(key)
            val mark = meta.get(KEPT, "").orEmpty().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val info = JSONObject(mark)
            val track = key.split('/')[1].toLong()
            val song = JSONObject(meta.get(SONG, "")!!).song(track)
            RecoveredSong(key.substringBefore('/'), KeepServer(info.getString("pin"), info.getString("name")), song,
                KeepQuality(info.getInt("kbps"), info.optBoolean("exact")))
        }
    }

    /** 必须先读保护名单，再接触旧版缓存。关车机时只清理已打开的自动存歌。 */
    @Synchronized fun open(context: Context, link: TvLink? = NasPlayback.connection?.link, force: Boolean = false) {
        if (!CarMode.on.value) return
        try {
            val opened = cache != null
            CarLibrary.open(context, link) { recover(context) }
            ownerOf = null
            root = home(context)
            if (opened || !force && !CarLibrary.hasSelections() && CarMode.keep.value == CarKeep.Off && !home(context).exists()) return
            val made = openCache(context)
            // 断电时索引可能先落盘。核对所有半截和最近存完的 32 份。
            val keys = made.keys
            fun verify(key: String) {
                for (span in made.getCachedSpans(key)) {
                    if (span.file?.length() != span.length) made.removeSpan(span)
                }
            }
            val recent = java.util.PriorityQueue<Pair<String, Long>>(32, compareBy { it.second })
            for (key in keys) {
                val meta = made.getContentMetadata(key)
                val finished = meta.get(FINISHED, 0L)
                val total = meta.get(TOTAL, 0L)
                if (finished <= 0 || total <= 0 || !made.isCached(key, 0, total)) verify(key)
                else if (recent.size < 32 || finished > recent.element().second) {
                    recent.add(key to finished)
                    if (recent.size > 32) recent.remove()
                }
            }
            for ((key, _) in recent) verify(key)
            for (key in keys) look(key)
            more?.listFiles()?.forEach { if (it.extension == "art" || it.extension == "lrc") extraSizes[it.name] = it.length() }
            // 旧版封面只有内容名，没有服务器前缀。按引用它的旧音频认回一次。
            if (extraSizes.keys.any { it.endsWith(".art") && '-' !in it }) {
                for (copy in copies.values) {
                    val old = artName(copy.song) + ".art"
                    val size = extraSizes[old] ?: continue
                    val file = more?.let { File(it, old) } ?: continue
                    val renamed = File(file.parentFile, copy.key.substringBefore('/') + "-" + old)
                    if (!renamed.exists() && file.renameTo(renamed)) {
                        extraSizes.remove(old)
                        extraSizes[renamed.name] = size
                    }
                }
            }
            removeAll(made.keys.filter { !kept(it) && made.getContentMetadata(it).get(REMOVE, 0L) != 0L })
            recount()
        } catch (_: Exception) {
            release()
        }
        publish()
    }

    /** 没有读写者时关掉目录，下次打开从盘上重新读取。 */
    @Synchronized fun release() {
        cache?.release()
        cache = null
        database?.close()
        database = null
        CarLibrary.close()
        root = null
        byTrack.clear()
        artwork.clear()
        extraSizes.clear()
        keptExtras.clear()
        automatic = 0
        extras = 0
        shown.value = emptyList()
        taken.value = 0
        copies.clear()
        doomed.clear()
        resetOwner()
    }

    private fun target(key: String): KeepQuality? {
        val track = key.substringAfter('/').substringBefore('/').toLongOrNull() ?: return null
        return CarLibrary.target(key.substringBefore('/'), track)
    }
    private fun kept(key: String): Boolean {
        if (!CarLibrary.trusted) return true
        val rate = target(key) ?: return false
        if (rate.exact) {
            val wanted = key.substringBeforeLast('/') + "/" + rate.kbps
            // 重存到可用的新副本前，旧的完整副本仍是离线退路。
            return key == wanted || copies[key]?.full == true && copies[wanted]?.playable() != true
        }
        if (copies[key]?.full == true) return true
        return key.endsWith("/${rate.kbps}") && byTrack[key.substringBeforeLast('/')].orEmpty().none { copies[it]?.full == true }
    }

    /** 副本本身也记下归属，损坏时不依赖任务库。已有标记只在勾选改变时改写。 */
    private fun mark(key: String) {
        val store = cache ?: return
        val meta = store.getContentMetadata(key)
        val rate = target(key)?.takeIf { kept(key) }
        if (rate == null) {
            if (!meta.get(KEPT, "").isNullOrEmpty()) edit(key, KEPT to "")
            return
        }
        val server = checkNotNull(CarLibrary.server(key.substringBefore('/')))
        val info = JSONObject().put("pin", server.pin).put("name", server.name).put("kbps", rate.kbps).put("exact", rate.exact).toString()
        val song = names[key.substringBeforeLast('/')] ?: copies[key]?.song ?: return
        val saved = song.saved().toString()
        // SimpleCache 先改内存再写索引，写失败后不能仅凭回读撤销待删。
        if (key in doomed || meta.get(KEPT, "") != info || meta.get(SONG, "") != saved || meta.get(REMOVE, 0L) != 0L) {
            if (edit(key, KEPT to info, SONG to saved, REMOVE to 0L)) doomed.remove(key)
        }
    }
    fun kept(track: Long) = track in CarLibrary.kept(owner())
    private fun variants(track: Long, mine: String = owner()) = byTrack["$mine/$track"].orEmpty().mapNotNull(copies::get)
    private fun forget(key: String): CarCopy? {
        val old = copies.remove(key) ?: return null
        val id = key.substringBeforeLast('/')
        val rest = byTrack[id].orEmpty() - key
        if (rest.isEmpty()) byTrack.remove(id) else byTrack[id] = rest
        if (!kept(key)) automatic -= old.bytes
        return old
    }
    private fun look(key: String): CarCopy? {
        val store = cache ?: return null
        val part = key.split('/')
        val track = part.getOrNull(1)?.toLongOrNull()
        val kbps = part.getOrNull(2)?.toIntOrNull()
        val bytes = store.getCachedBytes(key, 0, C.LENGTH_UNSET.toLong())
        if (track == null || kbps == null || bytes <= 0) { forget(key); return null }
        val meta = store.getContentMetadata(key)
        val total = meta.get(TOTAL, 0L)
        val song = names[key.substringBeforeLast('/')] ?: orNull { JSONObject(meta.get(SONG, "")!!).song(track) } ?: NasTrack(track, "", "", "", "", 0)
        return CarCopy(key, track, kbps, bytes, total > 0 && store.isCached(key, 0, total), meta.get(USED, 0L), song).also {
            val old = copies.put(key, it)
            val id = key.substringBeforeLast('/')
            if (old == null) byTrack[id] = byTrack[id].orEmpty() + key
            if (!kept(key)) automatic += bytes - (old?.bytes ?: 0)
            else if (it.full) keptExtras.addAll(it.files())
        }
    }

    private fun CarCopy.files(): List<String> {
        val id = key.substringBefore('/')
        return listOf("$id-$track.lrc", "$id-${artName(song)}.art")
    }

    private fun recount() {
        keptExtras.clear()
        automatic = 0
        for (c in copies.values) {
            if (kept(c.key)) keptExtras.addAll(c.files()) else automatic += c.bytes
        }
        extras = extraSizes.values.sum()
        for ((name, size) in extraSizes) if (name !in keptExtras) automatic += size
    }

    /** 每次勾选只重算一次，下载中每首只做增量更新。 */
    @Synchronized fun selectionChanged() {
        if (!CarLibrary.trusted) return
        for (key in copies.keys) mark(key)
        recount()
        publish()
    }
    @Synchronized fun flush() { if (dirty) publish() }
    private fun space() = (cache?.cacheSpace ?: 0L) + extras

    fun unplayable(track: Long): Boolean {
        val all = variants(track)
        return all.any { CarLibrary.unplayable(it.key) } && all.none { it.playable() }
    }
    private fun CarCopy.playable() = full && key !in doomed && !CarLibrary.unplayable(key)

    private fun publish() {
        dirty = false
        val mine = owner()
        shown.value = copies.values.filter { it.playable() && it.key.startsWith("$mine/") && it.song.title.isNotBlank() }
            .sortedByDescending { rank(it.kbps) }.distinctBy { it.track }.sortedByDescending { it.used }
        taken.value = space()
    }

    /** 主线程也能问，只看内存里的表。 */
    fun stored(track: Long, mine: String = owner()): Set<Int> {
        return variants(track, mine).mapNotNullTo(HashSet()) { c -> c.kbps.takeIf { c.playable() } }
    }
    fun satisfied(track: Long, mine: String): Boolean {
        val target = CarLibrary.target(mine, track)
        val have = stored(track, mine)
        return if (target?.exact == true) target.kbps in have else have.isNotEmpty()
    }

    private fun chooseCopy(track: Long, want: Int, mine: String): Int {
        val have = stored(track, mine)
        val target = CarLibrary.target(mine, track)
        if (target?.exact == true && target.kbps in have) return target.kbps
        return pickCopy(want, have, CarNet.offline.value || target != null)
    }

    /** 没网时这个条目放不放得出来。放到一半的只认原来那一份。 */
    fun playable(uri: Uri?): Boolean {
        val track = uri?.getQueryParameter("track")?.toLongOrNull() ?: return false
        val have = stored(track)
        return pins[uri.toString()]?.let { it in have } ?: have.isNotEmpty()
    }
    /** 关车机时从当前秒数继续，请求实际听到的码率，可能与最初要的不同。 */
    fun playingCopy(uri: Uri?): Uri? {
        val rate = pins[uri?.toString() ?: return null] ?: return null
        if (rate.toString() == uri.getQueryParameter("kbps")) return null
        return address(uri.getQueryParameter("track")?.toLongOrNull() ?: return null, rate)
    }
    fun ended(uri: Uri?) { if (uri != null) pins.remove(uri.toString()) }
    fun resetOwner() { pins.clear(); names.clear(); keep = emptySet(); ownerOf = null }
    fun hasStored(link: TvLink): Boolean {
        val prefix = CarLibrary.owner(link) + "/"
        return copies.values.any { it.playable() && it.key.startsWith(prefix) }
    }

    /** 存齐了的那些歌。 */
    fun tracks(): Set<Long> {
        val mine = owner()
        return copies.values.mapNotNullTo(HashSet()) { c -> c.track.takeIf { c.playable() && c.key.startsWith("$mine/") } }
    }
    /** 等着删的：不再用，也先不重取。 */
    fun leaving(track: Long) = variants(track).any { it.key in doomed }
    /** 只有自动副本允许丢弃后重取。特意存的等用户决定是否重试。 */
    @Synchronized fun spoil(uri: Uri): Boolean {
        val track = uri.getQueryParameter("track")?.toLongOrNull() ?: return false
        val key = carKey(owner(), track, pins.remove(uri.toString()) ?: return false)
        val copy = copies[key] ?: return false
        if (!CarLibrary.trusted) return false
        if (kept(key)) {
            CarLibrary.cannotPlay(key.substringBefore('/'), track, copy.kbps)
            selectionChanged()
            CarKeeper.changed()
            return stored(track).isNotEmpty()
        }
        drop(key)
        return true
    }
    /** 很短的歌可能已经写完了。由 IO 线程在核对前补齐歌名。 */
    @Synchronized fun describe(song: NasTrack, mine: String = owner()) {
        if (song.title.isBlank() || names.put("$mine/${song.id}", song) == song) return
        variants(song.id, mine).filter { it.full && it.song != song }
            .forEach { settle(it.key) }
    }

    private fun edit(key: String, vararg values: Pair<String, Any>): Boolean {
        val store = cache ?: return false
        val change = ContentMetadataMutations()
        for ((name, value) in values) if (value is Long) change.set(name, value) else change.set(name, value.toString())
        return try { store.applyContentMetadataMutations(key, change); true } catch (_: Exception) { false }
    }

    /** 写完一段后看看存齐没有；齐了就记下歌名，算刚听过。 */
    private fun settle(key: String) {
        val before = copies[key]?.full == true
        val now = look(key)
        if (now?.full == true) {
            val at = System.currentTimeMillis()
            if (!before) edit(key, USED to at, CHECKED to at, FINISHED to at)
            if (now.song.title.isNotBlank()) edit(key, SONG to now.song.saved().toString())
            look(key)
        }
        if (now != null && target(key) != null && CarLibrary.trusted) {
            mark(key)
            if (!before && now.full) {
                val others = byTrack[key.substringBeforeLast('/')].orEmpty() - key
                if (others.isNotEmpty()) {
                    others.forEach(::mark)
                    recount()
                }
            }
        }
        if (kept(key)) dirty = true else publish()
    }

    @Synchronized fun touch(track: Long) {
        val at = System.currentTimeMillis()
        variants(track).forEach { c -> edit(c.key, USED to at); look(c.key) }
        publish()
    }

    private fun version(key: String): CarVersion? {
        val meta = cache?.getContentMetadata(key) ?: return null
        return meta.get(TOTAL, 0L).takeIf { it > 0 }?.let { CarVersion(it, meta.get(STAMP, "").orEmpty()) }
    }

    private fun removeAll(keys: List<String>) {
        if (keys.isEmpty()) return
        val discard = HashSet<String>()
        for (key in keys) {
            try { cache?.removeResource(key) } catch (_: Exception) { continue }
            doomed.remove(key)
            forget(key)?.let { discard.addAll(it.files()) }
        }
        // 同一张专辑的封面可能还有别的歌在用。整批只算一遍。
        for (c in copies.values) discard.removeAll(c.files())
        discard.forEach { name ->
            more?.let { File(it, name).delete() }
            extraSizes.remove(name)
        }
        recount()
        dirty = true
    }

    @Synchronized fun drop(key: String) { removeAll(listOf(key)); publish() }

    /** 盘上的空闲已经扣了写出的片段。另留出所有写入者的剩余部分，包括还没提交的缓冲。 */
    internal var freeSpace: (File) -> Long = { it.usableSpace }
    private fun available(dir: File) = freeSpace(dir) - spareSpace(dir.totalSpace) - writing.sumOf { it.remaining() }
    @Synchronized fun available(context: Context? = null): Long {
        // 只查空间不打开 SimpleCache。即使开着自动存歌，首次查询也不创建目录。
        val dir = root ?: context?.let(::home) ?: return 0L
        return available(if (dir.exists()) dir else dir.parentFile ?: return 0L)
    }
    @Synchronized fun busy(track: Long) = writing.any { it.track == track }
    @Synchronized fun originalBytes(track: Long, mine: String) = version(carKey(mine, track, 0))?.total
    @Synchronized fun progress(track: Long, kbps: Int, mine: String): Pair<Long, Long> {
        val key = carKey(mine, track, kbps)
        val exact = CarLibrary.target(mine, track)?.exact == true
        val full = variants(track, mine).firstOrNull { it.playable() && (!exact || it.key == key) }
        if (full != null) return full.bytes to full.bytes
        val partial = copies[key]?.bytes ?: 0L
        val active = writing.firstOrNull { it.key == key }
        if (active == null && partial == 0L) return 0L to 0L
        return (active?.done ?: partial) to (version(key)?.total ?: 0L)
    }

    /** 返回还差的字节数。特意存的不受自动上限限制，腾不够也只动自动存的。 */
    private fun reserve(key: String, need: Long): Long {
        val dir = root ?: return need
        val explicit = target(key) != null
        val limit = if (explicit) Long.MAX_VALUE else CarMode.keep.value.bytes
        fun over() = maxOf(need - available(dir), if (explicit) 0L else automatic + need +
            writing.filterNot { kept(it.key) }.sumOf { it.reserved } - limit)
        if (over() <= 0) return 0
        val locked = writing.mapTo(HashSet()) { it.track }
        locked.addAll(keep)
        // 下载可能在下一次播放器轮询前就开始腾空间，已固定的旧音质也要保留。
        for (uri in pins.keys) uri.toUri().getQueryParameter("track")?.toLongOrNull()?.let(locked::add)
        key.substringAfter('/').substringBefore('/').toLongOrNull()?.let(locked::add)
        val room = makeRoom(copies.values.filterNot { kept(it.key) }, need,
            automatic + writing.filterNot { kept(it.key) }.sumOf { it.reserved }, limit, available(dir), 0, locked)
        if (room.fits) removeAll(room.out)
        return over().coerceAtLeast(0)
    }

    @Synchronized fun usage(owner: String): KeepUsage {
        val ids = CarLibrary.kept(owner)
        val selected = copies.values.filter { it.key.startsWith("$owner/") && kept(it.key) }
        val files = selected.flatMapTo(HashSet()) { it.files() }
        val size = selected.sumOf { it.bytes } + files.sumOf { extraSizes[it] ?: 0L } +
            writing.filter { it.key.startsWith("$owner/") && it.track in ids }.sumOf { it.written }
        return KeepUsage(owner, ids.size, selected.filter { it.full }.map { it.track }.distinct().size, size, CarLibrary.server(owner)?.name.orEmpty())
    }

    /** 只有用户确认删除时才调用。固定要删的 owner，不能操作后来配上的另一台。 */
    @Synchronized fun deleteKept(id: String, playing: Long?) {
        check(CarLibrary.trusted)
        val tracks = CarLibrary.kept(id)
        if (tracks.isEmpty()) { CarLibrary.remove(id, null); return }
        generation++
        writing.toList().filter { it.key.startsWith("$id/") && it.track in tracks }.forEach { orNull { it.close() } }
        val keys = cache?.keys.orEmpty().filter { it.startsWith("$id/") && target(it) != null }
        CarLibrary.remove(id, null)
        removeAll(keys.filter { key ->
            if (playing != null && owner() == id && copies[key]?.track == playing) {
                doomed += key
                edit(key, REMOVE to 1L)
                false
            } else true
        })
        more?.let { File(it, "$id.queue").delete() }
        selectionChanged()
    }

    /** 清空自动存。正在播放的自动副本留到换歌再删。 */
    @Synchronized fun clear(playing: Long?) {
        if (!CarLibrary.trusted) return
        generation++
        writing.toList().filter { target(it.key) == null }.forEach { orNull { it.close() } }
        removeAll(cache?.keys.orEmpty().filter { key ->
            if (kept(key) || writing.any { it.key == key }) false
            else if (playing != null && copies[key]?.track == playing) {
                doomed += key
                edit(key, REMOVE to 1L)
                false
            } else true
        })
        if (playing == null) {
            for (name in extraSizes.keys.toList()) if (name !in keptExtras) {
                more?.let { File(it, name).delete() }
                extraSizes.remove(name)
            }
            recount()
        }
        publish()
    }

    @Synchronized fun tidy(playing: Long?) {
        if (!CarLibrary.trusted) return
        val mine = owner()
        if (cache == null) return
        removeAll(cache?.keys.orEmpty().filter { key ->
            ((mine.isNotEmpty() && !key.startsWith("$mine/")) ||
                (key in doomed && copies[key]?.track != playing)) && !kept(key)
        })
        if (CarMode.keep.value == CarKeep.Off) {
            if (automatic > 0 || writing.any { !kept(it.key) }) clear(playing) else publish()
        } else {
            val locked = writing.mapTo(mutableSetOf()) { it.track }
            playing?.let(locked::add)
            val room = makeRoom(copies.values.filterNot { kept(it.key) }, 0, automatic, CarMode.keep.value.bytes, available(), 0, locked)
            removeAll(room.out)
            publish()
        }
    }

    /** 配对没了或关掉车机模式，只清自动存。 */
    @Synchronized fun wipe() {
        if (!CarLibrary.trusted) return
        resetOwner()
        writing.toList().forEach { orNull { it.close() } }
        clear(null)
        if (!CarLibrary.hasSelections()) more?.deleteRecursively()
        else more?.listFiles()?.filter { it.extension == "queue" && CarLibrary.kept(it.nameWithoutExtension).isEmpty() }?.forEach { it.delete() }
    }

    // ——— 取流 ———

    private fun address(track: Long, kbps: Int): Uri = Uri.parse(MEDIA_ORIGIN).buildUpon()
        .appendQueryParameter("track", track.toString()).appendQueryParameter("kbps", kbps.toString()).build()

    private fun through(key: String, kbps: Int, strict: Boolean, calls: okhttp3.Call.Factory = NasPlayback.calls): CacheDataSource? {
        val store = cache ?: return null
        val since = generation
        val guard = Guard(audioSource(calls), key, kbps, since, strict)
        return CacheDataSource.Factory().setCache(store).setUpstreamDataSourceFactory { guard }
            .setCacheWriteDataSinkFactory { Sink(store, key, strict, since) }
            .setFlags(if (strict) 0 else CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR).createDataSource()
    }

    private fun audioSource(calls: okhttp3.Call.Factory = NasPlayback.calls) = OkHttpDataSource.Factory(calls)
        .setContentTypePredicate { audioType(it) }.createDataSource()

    /** 提前存一首，已有的部分不重取。阻塞，可以从别的线程 cancel。 */
    fun writer(track: Long, kbps: Int, calls: okhttp3.Call.Factory = NasPlayback.calls, progress: CacheWriter.ProgressListener? = null): CacheWriter? {
        if (!CarMode.on.value || CarMode.keep.value == CarKeep.Off && !kept(track)) return null
        val mine = owner().ifEmpty { return null }
        val key = carKey(mine, track, kbps)
        val from = through(key, kbps, strict = true, calls = calls) ?: return null
        return CacheWriter(from, DataSpec.Builder().setUri(address(track, kbps)).setKey(key).setFlags(DataSpec.FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN).build(), null, progress)
    }

    /** 一天最多问一次：曲库里这首换过没有。换过的先不再用，等没在放时删。 */
    fun check(track: Long, now: Long = System.currentTimeMillis()) {
        val since = generation
        val mine = owner().ifEmpty { return }
        val pending = synchronized(this) {
            val store = cache ?: return
            variants(track, mine).filter { c ->
                c.full && c.key !in doomed &&
                    now - store.getContentMetadata(c.key).get(CHECKED, 0L) !in 0 until DAY
            }
        }
        for (c in pending) {
            if (since != generation || !CarMode.on.value || mine != owner()) return
            val http = audioSource()
            val fresh = try {
                http.open(DataSpec.Builder().setUri(address(track, c.kbps)).setPosition(0).setLength(1).build())
                http.version(c.kbps, 0)
            } finally { http.close() }
            synchronized(this) {
                if (since != generation || !CarMode.on.value || mine != owner()) return
                if (copies[c.key] !== c || c.key in doomed || kept(c.key)) return@synchronized
                if (fresh != null && version(c.key)?.same(fresh) == false) {
                    doomed += c.key
                    edit(c.key, REMOVE to 1L)
                    publish()
                } else edit(c.key, CHECKED to now)
            }
        }
    }

    private fun OkHttpDataSource.version(kbps: Int, position: Long): CarVersion? {
        val head = responseHeaders.entries.associate { it.key.orEmpty().lowercase() to it.value.firstOrNull() }
        if (responseCode == 206) {
            val start = head["content-range"]?.trim()?.substringAfter("bytes ", "")?.substringBefore('-', "")?.toLongOrNull()
            if (start != position) throw IOException("音频起点不对")
        }
        return versionOf(responseCode, head["content-range"], head["content-length"], head["last-modified"], kbps)
    }

    /** 每次从网络接着取时核对是不是同一版，不是就整首重来，绝不把两版拼在一起。 */
    private class Guard(private val http: OkHttpDataSource, private val key: String, private val kbps: Int, private val since: Long, private val download: Boolean) : DataSource by http {
        private var seen = version(key)
        private var changed = false
        private var bytes = 0L
        private var spent = 0L

        override fun open(spec: DataSpec): Long {
            // CacheWriter 遇到有界 Range 失败会再试无界 Range，已换版就不再请求旧起点。
            if (changed) throw SongChanged()
            val length = try { http.open(spec) } catch (e: HttpDataSource.InvalidResponseCodeException) {
                if (e.responseCode != 416 || spec.position == 0L || seen == null) throw e
                changed()
            }
            val got = try { http.version(kbps, spec.position) } catch (e: IOException) { http.close(); throw e }
            val known = seen ?: version(key)
            if (known != null && (got == null || !known.same(got))) changed()
            if (got != null) {
                seen = got
                synchronized(CarStore) {
                    if (since == generation && version(key) == null) {
                        edit(key, TOTAL to got.total, STAMP to got.stamp)
                    }
                }
            }
            return length
        }

        private fun changed(): Nothing {
            changed = download
            http.close()
            synchronized(CarStore) {
                if (since == generation && copies[key]?.full != true && version(key) == seen) drop(key)
            }
            throw SongChanged()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (download) return http.read(buffer, offset, length)
            val from = System.nanoTime()
            val n = http.read(buffer, offset, length)
            spent += System.nanoTime() - from
            if (n > 0) bytes += n
            if (bytes >= 256 * 1024 || spent > 8_000_000_000L) {
                CarNet.speed((bytes * 8_000_000L / spent.coerceAtLeast(1)).toInt())
                bytes = 0; spent = 0
            }
            return n
        }
        override fun getResponseHeaders(): Map<String, List<String>> = http.responseHeaders
    }

    /** 放不下就不存。[strict] 是提前存，存不了就停；边放边存时写盘出错不能影响播放。 */
    private class Sink(private val store: SimpleCache, val key: String, private val strict: Boolean, private val since: Long) : DataSink {
        val track = key.split('/')[1].toLong()
        var reserved = 0L
        var done = 0L
        var written = 0L
            private set
        fun remaining() = (reserved - written + minOf(written, 20_480L)).coerceAtLeast(0)
        private var to: CacheDataSink? = null
        override fun open(spec: DataSpec) = synchronized(CarStore) {
            val total = version(key)?.total
            if (!CarLibrary.trusted || since != generation || !CarMode.on.value || key in doomed || !key.startsWith("${owner()}/") ||
                total == null || busy(track)) { if (strict) throw IOException("暂时不能写入"); return }
            done = store.getCachedBytes(key, 0, C.LENGTH_UNSET.toLong())
            reserved = (total - done).coerceAtLeast(0)
            val shortage = reserve(key, reserved)
            if (shortage > 0) { if (strict) throw NoRoom(shortage, total); return }
            attempt {
                // Media3 1.9.4 未设标志时即使传了分片大小也会整首只写一片。
                if (kept(key)) mark(key)
                val fragmented = spec.buildUpon().setFlags(spec.flags or DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build()
                CacheDataSink(store, 2 * MB).also { to = it }.open(fragmented)
                writing += this
            }
        }
        override fun write(buffer: ByteArray, offset: Int, length: Int) = synchronized(CarStore) {
            attempt { to?.let { it.write(buffer, offset, length); done += length; written += length } }
        }
        override fun close() = synchronized(CarStore) {
            if (!writing.remove(this)) return
            try { attempt { to?.close() } } finally {
                to = null
                settle(key)
                if (!strict && kept(key) && copies[key]?.full == true) CarKeeper.changed()
            }
        }
        private fun attempt(block: () -> Unit) {
            try { block() } catch (e: Exception) {
                val broken = to
                to = null
                try { broken?.close() } catch (_: Exception) { }
                if (strict) throw e as? IOException ?: IOException(e)
            }
        }
    }

    /** 播放器用的入口。一个实例只服务一次播放：放出过声音数据后，从头到尾都是同一份。 */
    class Source(private val plain: DataSource, private val context: Context? = null) : DataSource {
        private val listeners = mutableListOf<TransferListener>()
        private var fixed: Int? = null
        private var made: Pair<String, DataSource>? = null
        private var on: DataSource? = null
        private var asked = ""

        override fun addTransferListener(listener: TransferListener) {
            listeners += listener
            plain.addTransferListener(listener)
            made?.second?.takeIf { it !== plain }?.addTransferListener(listener)
        }

        override fun open(spec: DataSpec): Long {
            asked = spec.uri.toString()
            val track = if (spec.uri.host == "trackferry.invalid") spec.uri.getQueryParameter("track")?.toLongOrNull() else null
            // 冷启动立即点歌时，取流线程可能早于后台调度器。先等到本机索引可用。
            if (track != null && context != null && CarMode.on.value) synchronized(CarStore) {
                if (root == null) CarStore.open(context)
            }
            val mine = owner()
            if (track == null || mine.isEmpty() || !CarMode.on.value) { on = plain; return plain.open(spec) }
            val want = spec.uri.getQueryParameter("kbps")?.toIntOrNull() ?: 0
            if (cache == null || CarMode.keep.value == CarKeep.Off && !kept(track) && fixed == null && pins[asked] == null) {
                // 缓存还没打开时也要记住版本，后续 Range 不能改读另一份。
                choice = want
                on = plain
                return plain.open(spec)
            }
            val copy = fixed ?: pins[asked] ?: chooseCopy(track, want, mine)
            val key = carKey(mine, track, copy)
            val from = made?.takeIf { it.first == key }?.second
                ?: (through(key, copy, strict = false) ?: plain).also { s -> if (s !== plain) listeners.forEach(s::addTransferListener); made = key to s }
            on = from
            choice = copy
            return from.open(spec.buildUpon().setUri(address(track, copy)).setKey(key).build())
        }
        private var choice: Int? = null

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val n = (on ?: throw IOException("还没打开")).read(buffer, offset, length)
            if (n > 0 && fixed == null && CarMode.on.value) choice?.let { fixed = it; pins[asked] = it }
            return n
        }
        override fun getUri(): Uri? = on?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = on?.responseHeaders ?: emptyMap()
        override fun close() { val last = on; on = null; last?.close() }
    }

    // ——— 封面、歌词、播放列表 ———

    private fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
    fun artName(id: String, title: String, artist: String, album: String) = digest(id.ifBlank { "$title\n$artist\n$album" })
    @Synchronized private fun artName(song: NasTrack): String {
        val source = song.cover.ifBlank { "${song.title}\n${song.artist}\n${song.album}" }
        return artwork.getOrPut(source) { digest(source) }
    }
    private fun artFile(name: String, id: String = owner()) = more?.let { File(it, "$id-$name.art") }
    private fun lyricFile(owner: String, track: Long) = more?.let { File(it, "$owner-$track.lrc") }

    @Synchronized private fun File.keepBytes(data: ByteArray, since: Long): Boolean {
        if (since != generation || !CarMode.on.value || owner().isEmpty()) return false
        val extra = !name.endsWith(".queue")
        val dir = parentFile ?: return false
        try {
            dir.mkdirs()
            if (available(dir) < data.size) return false
            if (extra && name !in keptExtras && automatic - length() + data.size > CarMode.keep.value.bytes) return false
            val part = File(dir, "$name.part")
            part.writeBytes(data)
            if (!part.renameTo(this)) { part.delete(); return false }
            if (extra) {
                val delta = data.size - (extraSizes.put(name, data.size.toLong()) ?: 0L)
                extras += delta
                if (name !in keptExtras) automatic += delta
                if (name in keptExtras) dirty = true else taken.value = space()
            }
            return true
        } catch (_: IOException) { return false }
    }

    /** 存好的歌补上封面和歌词，已有的不再取。 */
    fun dress(nas: NasConnection, track: Long) {
        val since = generation
        val mine = owner()
        if (nas !== NasPlayback.connection) return
        val song = variants(track, mine).firstOrNull { it.full }?.song ?: return
        val art = artFile(artName(song), mine) ?: return
        val missed = try {
            if (!art.exists()) nas.carArt(song)?.let {
                if (!art.keepBytes(it, since)) throw IOException("封面未写入")
            }
            null
        } catch (e: IOException) { if (linkState(e) == LinkState.Rejected) throw e else e } // 封面暂时取不到，仍然存歌词
        try { if (generation == since && nas === NasPlayback.connection && lyricFile(mine, track)?.exists() == false) nas.lyrics(track) }
        catch (e: TvHttpError) { if (linkState(e) != LinkState.Answered) throw e /* 服务器说没有就是没有 */ }
        if (missed != null) throw missed
    }

    fun picture(name: String, size: Int): Bitmap? {
        val file = artFile(name)?.takeIf(File::exists) ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val side = maxOf(bounds.outWidth, bounds.outHeight)
        if (side !in 1..8192) return null
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((side / size).coerceAtLeast(1)) })
    }

    /** 有网时照常问服务器并留一份，没网时用留着的。 */
    fun lyrics(track: Long, fetch: () -> JSONObject): JSONObject {
        val since = generation
        val file = lyricFile(owner(), track)
        fun kept() = file?.takeIf(File::exists)?.let { orNull { JSONObject(it.readText()) } }
        if (CarNet.offline.value) return kept() ?: JSONObject()
        return try {
            fetch().also { if (stored(track).isNotEmpty()) file?.keepBytes(it.toString().toByteArray(), since) }
        } catch (e: IOException) { if (linkState(e) == LinkState.Lost) kept() ?: throw e else throw e }
    }

    private fun queueFile() = owner().takeIf { it.isNotEmpty() }?.let { id -> more?.let { File(it, "$id.queue") } }

    /** 播放列表连歌名一起留一份：没网时服务器补不了歌名。 */
    fun keepQueue(songs: List<NasTrack>, link: TvLink) {
        val since = generation
        val id = CarLibrary.owner(link)
        if (owner() != id) return
        val file = more?.let { File(it, "$id.queue") } ?: return
        file.keepBytes(JSONArray().apply { songs.forEach { put(it.saved().put("id", it.id)) } }.toString().toByteArray(), since)
    }

    /** [refs] 是上次存下的顺序。歌名对得上就用留着的，对不上的只认编号，顺序和首数都不变。 */
    fun queue(refs: JSONArray): List<NasTrack> {
        val mine = owner()
        val kept = queueFile()?.takeIf(File::exists)?.let { orNull { JSONArray(it.readText()) } }.objects().map { it.song(it.optLong("id")) }.associateBy { it.identity }
        return refs.objects().map { ref ->
            val id = ref.optLong("id")
            val online = ref.optString("online")
            kept[online.ifBlank { id.toString() }] ?: variants(id, mine).firstOrNull { id > 0 }?.song?.takeIf { it.title.isNotBlank() }
                ?: NasTrack(id, ref.optString("title").ifBlank { "没存下歌名的歌" }, ref.optString("artist"), "", "", 0, online = online)
        }
    }

    private fun NasTrack.saved(): JSONObject = JSONObject().put("title", title).put("artist", artist).put("album", album).put("cover", cover)
        .put("album_id", albumId).put("duration", duration).put("online", online).put("source", source).put("origin", origin).put("by_name", byName)
    private fun JSONObject.song(id: Long) = NasTrack(id, optString("title"), optString("artist"), optString("album"), optString("album_id"), optLong("duration"), optString("cover"),
        optString("online"), optString("source"), origin = optString("origin"), byName = optBoolean("by_name"))
}
