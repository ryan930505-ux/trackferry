package com.trackferry.tv

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import androidx.annotation.WorkerThread
import java.io.File

internal data class KeepKey(val type: String, val id: String) {
    companion object {
        fun of(item: Collection): KeepKey {
            require(item.source in setOf("playlist", "favorites", "album", "artist"))
            return KeepKey(item.source, if (item.source == "artist") item.name else item.id)
        }
        fun song(id: Long) = KeepKey("song", id.toString())
    }
}

internal data class KeptList(
    val key: KeepKey, val name: String, val cover: String, val ordered: Boolean, val playlist: String,
    val resumeIndex: Int, val resumePosition: Long, val synced: Long, val skipped: Int, val ids: List<Long>,
)

internal data class KeepServer(val pin: String, val name: String)
internal data class KeepQuality(val kbps: Int, val exact: Boolean)
internal data class RecoveredSong(val owner: String, val server: KeepServer, val song: NasTrack, val quality: KeepQuality)

internal enum class KeepPhase { Pending, Saving, Stored, Missing, Failed }
internal data class KeepTask(
    val song: NasTrack, val kbps: Int, val phase: KeepPhase = KeepPhase.Pending, val attempts: Int = 0,
    val next: Long = 0, val reason: String = "", val bytes: Long = 0, val total: Long = 0, val dressed: Boolean = false,
    val fallback: Boolean = false, val restarts: Int = 0,
)

/**
 * 只在 IO 线程上开库。页面读快照，播放器和淘汰只查内存。
 * 改勾选时和 CarStore 共用一把锁，提交和更新保护名单之间不能发生淘汰。
 */
internal object CarLibrary {
    const val UNPLAYABLE = "这台车机放不了"
    @Volatile private var blocked = emptySet<String>()
    fun unplayable(key: String) = key in blocked

    @Synchronized fun cannotPlay(owner: String, id: Long, kbps: Int) {
        blocked = blocked + carKey(owner, id, kbps)
        try {
            transaction {
                db.execSQL("INSERT OR IGNORE INTO unplayable VALUES(?,?,?)", arrayOf<Any>(owner, id, kbps))
                db.execSQL("UPDATE task SET phase='Failed',reason=? WHERE owner=? AND track=? AND (exact=0 OR kbps=?)",
                    arrayOf<Any>(UNPLAYABLE, owner, id, kbps))
            }
        } catch (_: SQLiteException) {
            // 写不进名单也要跳过这份，不能让播放器反复打开它。
        }
    }

    @Synchronized fun retry(owner: String, id: Long?) {
        val where = if (id == null) "" else " AND track=?"
        val args = if (id == null) arrayOf(owner) else arrayOf<Any>(owner, id)
        transaction {
            db.execSQL("DELETE FROM unplayable WHERE owner=?$where", args)
            db.execSQL("""UPDATE task SET phase='Pending',attempts=0,restarts=0,reason=''
                WHERE owner=? AND (phase IN ('Failed','Missing') OR attempts>0 OR restarts>0)$where""", args)
        }
        val prefix = if (id == null) "$owner/" else "$owner/$id/"
        blocked = blocked.filterNotTo(HashSet()) { it.startsWith(prefix) }
    }

    @Synchronized fun changeQuality(owner: String, ids: List<Long>, kbps: Int) {
        transaction {
            for (id in ids) db.execSQL("""UPDATE task SET kbps=?, exact=1,phase='Pending',attempts=0,restarts=0,reason='',bytes=0,total=0
                WHERE owner=? AND track=?""", arrayOf<Any>(kbps, owner, id))
        }
        index()
    }

    private var database: SQLiteDatabase? = null
    private val db get() = checkNotNull(database)
    @Volatile private var owners = emptyMap<String, String>()
    @Volatile private var servers = emptyMap<String, KeepServer>()
    @Volatile private var protected = emptyMap<String, Map<Long, KeepQuality>>()
    @Volatile var trusted = false
        private set

    fun server(owner: String) = servers[owner]
    fun target(owner: String, track: Long) = protected[owner]?.get(track)

    fun owner(link: TvLink) = owners[link.server.pin] ?: carOwner(link.server.pin, link.token)
    fun kept(owner: String) = protected[owner].orEmpty().keys
    fun hasSelections() = protected.isNotEmpty()
    fun selectedOwners() = protected.keys

    private inline fun transaction(work: () -> Unit) {
        db.beginTransaction()
        try { work(); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }

    @WorkerThread @Synchronized fun open(context: Context, link: TvLink?, recover: () -> List<RecoveredSong> = { emptyList() }) {
        check(CarMode.on.value)
        val file = File(context.noBackupFilesDir, "car_library.db")
        try {
            if (database == null || !trusted) {
                val before = blocked
                close()
                try { load(file, recover) } catch (e: SQLiteDatabaseCorruptException) {
                    close()
                    // 只隔离损坏的名单，打不开、磁盘满等其他错误不动原库。
                    val backup = File(file.path + ".broken-" + System.currentTimeMillis())
                    for (suffix in listOf("-journal", "-wal", "-shm", "")) {
                        val old = File(file.path + suffix)
                        if (old.exists() && !old.renameTo(File(backup.path + suffix))) throw e
                    }
                    load(file, recover)
                }
                // 运行中损坏会触发重新开库，仍要跳过刚才放不了的副本。
                if (before.isNotEmpty()) blocked = blocked + before
            }
            if (link != null) {
                val id = owner(link)
                val server = KeepServer(link.server.pin, link.server.name)
                if (servers[id] != server) {
                    db.execSQL("INSERT OR REPLACE INTO owner VALUES(?,?,?)", arrayOf(server.pin, id, server.name))
                    owners = owners + (server.pin to id)
                    servers = servers + (id to server)
                }
            }
            trusted = true
        } catch (e: Exception) { close(); throw e }
    }

    private fun load(file: File, recover: () -> List<RecoveredSong>) {
        // 禁用系统默认的删库重建。运行中发现损坏也立即冻结自动清理。
        database = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.CREATE_IF_NECESSARY) {
            trusted = false
            throw SQLiteDatabaseCorruptException()
        }
        if (db.version == 0) transaction {
            db.execSQL("CREATE TABLE owner(pin TEXT PRIMARY KEY, owner TEXT UNIQUE NOT NULL, name TEXT NOT NULL)")
            db.execSQL("""CREATE TABLE keep_list(owner TEXT, type TEXT, id TEXT, name TEXT, cover TEXT,
                ordered INTEGER, playlist TEXT, resume_index INTEGER, resume_ms INTEGER, synced INTEGER,
                skipped INTEGER, PRIMARY KEY(owner,type,id))""")
            db.execSQL("""CREATE TABLE keep_item(owner TEXT, type TEXT, id TEXT, pos INTEGER, track INTEGER,
                PRIMARY KEY(owner,type,id,pos))""")
            db.execSQL("CREATE INDEX membership ON keep_item(owner,track)")
            db.execSQL("""CREATE TABLE song(owner TEXT, track INTEGER, title TEXT, artist TEXT, album TEXT,
                album_id TEXT, duration INTEGER, cover TEXT, PRIMARY KEY(owner,track))""")
            db.execSQL("""CREATE TABLE task(owner TEXT, track INTEGER, kbps INTEGER, exact INTEGER DEFAULT 0, phase TEXT DEFAULT 'Pending',
                attempts INTEGER DEFAULT 0, reason TEXT DEFAULT '', bytes INTEGER DEFAULT 0,
                total INTEGER DEFAULT 0, dressed INTEGER DEFAULT 0, restarts INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(owner,track))""")
            db.execSQL("CREATE TABLE unplayable(owner TEXT, track INTEGER, kbps INTEGER, PRIMARY KEY(owner,track,kbps))")
            // 名单和版本一起提交。中途断电，下一次仍会从元数据恢复。
            for ((id, server, song, quality) in recover().distinctBy { it.owner to it.song.id }) {
                db.execSQL("INSERT OR IGNORE INTO owner VALUES(?,?,?)", arrayOf(server.pin, id, server.name))
                insertSong(id, song, quality.kbps, quality.exact)
                val key = KeepKey.song(song.id)
                db.execSQL("INSERT INTO keep_list VALUES(?,?,?,?,?,0,'',-1,0,0,0)",
                    arrayOf(id, key.type, key.id, song.title, song.cover))
                db.execSQL("INSERT INTO keep_item VALUES(?,?,?,0,?)", arrayOf<Any>(id, key.type, key.id, song.id))
            }
            db.version = 1
        } else {
            // 只在首次开库时线性扫描各表的页，遇到第一处损坏就隔离。
            db.rawQuery("PRAGMA quick_check(1)", null).use {
                if (!it.moveToFirst() || it.getString(0) != "ok") throw SQLiteDatabaseCorruptException()
            }
        }
        servers = db.rawQuery("SELECT owner,pin,name FROM owner", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), KeepServer(c.getString(1), c.getString(2))) }
        }
        owners = servers.entries.associate { it.value.pin to it.key }
        // 只在开库时读取，勾选其他歌时保留没能写进库的记录。
        blocked = db.rawQuery("SELECT owner,track,kbps FROM unplayable", null).use { c ->
            buildSet { while (c.moveToNext()) add(carKey(c.getString(0), c.getLong(1), c.getInt(2))) }
        }
        index()
    }

    @Synchronized fun close() {
        trusted = false
        blocked = emptySet()
        servers = emptyMap()
        database?.close()
        database = null
        owners = emptyMap()
        protected = emptyMap()
    }

    private fun index() {
        val byOwner = mutableMapOf<String, MutableMap<Long, KeepQuality>>()
        db.rawQuery("SELECT owner,track,kbps,exact FROM task", null).use { c ->
            while (c.moveToNext()) byOwner.getOrPut(c.getString(0)) { HashMap() }[c.getLong(1)] = KeepQuality(c.getInt(2), c.getInt(3) != 0)
        }
        protected = byOwner
    }

    @Synchronized fun lists(owner: String): List<KeptList> {
        val items = mutableMapOf<KeepKey, MutableList<Long>>()
        db.rawQuery("SELECT type,id,track FROM keep_item WHERE owner=? ORDER BY type,id,pos", arrayOf(owner)).use { c ->
            while (c.moveToNext()) items.getOrPut(KeepKey(c.getString(0), c.getString(1))) { ArrayList() }.add(c.getLong(2))
        }
        return db.rawQuery("SELECT * FROM keep_list WHERE owner=? ORDER BY synced DESC,rowid DESC", arrayOf(owner)).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val key = KeepKey(c.getString(1), c.getString(2))
                    add(KeptList(key, c.getString(3), c.getString(4), c.getInt(5) != 0, c.getString(6),
                        c.getInt(7), c.getLong(8), c.getLong(9), c.getInt(10), items[key].orEmpty()))
                }
            }
        }
    }

    /** 列表可能因某个来源断线变短。按本次顺序补新歌，没返回的仍留在末尾。 */
    @Synchronized fun select(owner: String, key: KeepKey, name: String, cover: String, queue: ListeningQueue, kbps: Int): Int {
        val songs = queue.tracks.filter { it.id > 0 }
        val skipped = queue.tracks.size - songs.size
        val args = arrayOf(owner, key.type, key.id)
        // 来源暂时全都读不到时，连同原来的续播位置、顺序规则一起保留。
        if (songs.isEmpty() && db.rawQuery("SELECT 1 FROM keep_list WHERE owner=? AND type=? AND id=?", args)
                .use { it.moveToFirst() }) return skipped
        val ids = songs.mapTo(ArrayList()) { it.id }
        val returned = ids.toHashSet()
        val resume = queue.tracks.getOrNull(queue.resumeIndex)?.id
        transaction {
            db.rawQuery("SELECT track FROM keep_item WHERE owner=? AND type=? AND id=? ORDER BY pos", args).use { c ->
                while (c.moveToNext()) if (c.getLong(0) !in returned) ids.add(c.getLong(0))
            }
            db.execSQL("DELETE FROM keep_item WHERE owner=? AND type=? AND id=?", args)
            db.execSQL("INSERT OR REPLACE INTO keep_list VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                arrayOf<Any>(owner, key.type, key.id, name, cover, if (queue.ordered) 1 else 0, queue.playlist,
                    ids.indexOfFirst { it == resume }, queue.resumePosition, System.currentTimeMillis(), skipped))
            db.compileStatement("INSERT INTO keep_item VALUES(?,?,?,?,?)").use { insert ->
                insert.bindString(1, owner)
                insert.bindString(2, key.type)
                insert.bindString(3, key.id)
                ids.forEachIndexed { pos, id ->
                    insert.bindLong(4, pos.toLong())
                    insert.bindLong(5, id)
                    insert.executeInsert()
                }
            }
            for (song in songs) insertSong(owner, song, kbps)
        }
        index()
        return skipped
    }

    /** 联网补歌只在末尾加成员，旧的顺序、续播位置、音质和勾选时间都不动。 */
    @Synchronized fun append(owner: String, list: KeptList, additions: List<NasTrack>, kbps: Int): Boolean {
        val key = list.key
        val args = arrayOf(owner, key.type, key.id, list.synced.toString())
        // 网络请求期间可能已取消或重新勾选。绝不替已取消的列表建立孤立任务。
        if (!db.rawQuery("SELECT 1 FROM keep_list WHERE owner=? AND type=? AND id=? AND synced=?", args)
                .use { it.moveToFirst() }) return false
        val existing = kept(owner)
        transaction {
            additions.forEachIndexed { index, song ->
                db.execSQL("INSERT INTO keep_item VALUES(?,?,?,?,?)",
                    arrayOf<Any>(owner, key.type, key.id, list.ids.size + index, song.id))
                if (song.id !in existing) insertSong(owner, song, kbps)
            }
        }
        if (additions.any { it.id !in existing }) index()
        return true
    }

    private fun insertSong(owner: String, song: NasTrack, kbps: Int, exact: Boolean = false) {
        db.execSQL("INSERT OR REPLACE INTO song VALUES(?,?,?,?,?,?,?,?)",
            arrayOf<Any>(owner, song.id, song.title, song.artist, song.album, song.albumId, song.duration, song.cover))
        db.execSQL("INSERT OR IGNORE INTO task(owner,track,kbps,exact) VALUES(?,?,?,?)", arrayOf<Any>(owner, song.id, kbps, if (exact) 1 else 0))
    }

    /** 取消最后一个引用才撤任务。音频由 CarStore 降为自动存，显式删除另走删除入口。 */
    @Synchronized fun remove(owner: String, key: KeepKey?) {
        transaction {
            val where = if (key == null) "owner=?" else "owner=? AND type=? AND id=?"
            val args = if (key == null) arrayOf(owner) else arrayOf(owner, key.type, key.id)
            db.delete("keep_item", where, args)
            db.delete("keep_list", where, args)
            for (table in listOf("song", "task", "unplayable")) db.delete(table,
                "owner=? AND track NOT IN (SELECT track FROM keep_item WHERE owner=?)", arrayOf(owner, owner))
        }
        index()
        blocked = blocked.filterNotTo(HashSet()) {
            it.startsWith("$owner/") && it.substringAfter('/').substringBefore('/').toLong() !in kept(owner)
        }
    }

    @Synchronized fun tasks(owner: String): Map<Long, KeepTask> =
        db.rawQuery("""SELECT track,title,artist,album,album_id,duration,cover,kbps,phase,attempts,reason,bytes,total,dressed,restarts
            FROM task JOIN song USING(owner,track) WHERE owner=? ORDER BY task.rowid""", arrayOf(owner)).use { c ->
            buildMap {
                while (c.moveToNext()) {
                    val song = NasTrack(c.getLong(0), c.getString(1), c.getString(2), c.getString(3),
                        c.getString(4), c.getLong(5), c.getString(6))
                    put(song.id, KeepTask(song, c.getInt(7), KeepPhase.valueOf(c.getString(8)), c.getInt(9),
                        0, c.getString(10), c.getLong(11), c.getLong(12), c.getInt(13) != 0, restarts = c.getInt(14)))
                }
            }
        }

    @Synchronized fun save(owner: String, changes: Iterable<KeepTask>) {
        transaction {
            for (t in changes) db.execSQL("""UPDATE task SET phase=?,attempts=?,reason=?,bytes=?,total=?,dressed=?,restarts=?
                WHERE owner=? AND track=? AND kbps=?""", arrayOf<Any>(t.phase.name, t.attempts, t.reason,
                t.bytes, t.total, if (t.dressed) 1 else 0, t.restarts, owner, t.song.id, t.kbps))
        }
    }
}
