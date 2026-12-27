package com.trackferry.tv

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 要加进歌单的一首歌：曲库的歌带 id，在线歌带 key，标题只用来显示。 */
internal data class PlaylistSong(val ref: SongRef, val title: String) {
    constructor(t: NasTrack) : this(SongRef.of(t), t.title)
}

/**
 * 选一张歌单把歌加进去，和网页「加入歌单」同一套规矩：
 * 曲库的歌哪张都能加；在线歌只有转存开着并允许自动加歌单时，才能加进飞牛等曲库服务器的歌单（先转存再加），否则只列本地歌单。
 * 只读的歌单（同步来的、榜单）不列。
 */
@Composable
internal fun TvPlaylistPicker(nas: NasConnection, song: PlaylistSong, batch: List<Long>? = null, onSaving: (Boolean) -> Unit = {}, onResult: (String) -> Unit) {
    var lists by remember(nas) { mutableStateOf<List<Collection>?>(null) }
    var remoteOK by remember(nas) { mutableStateOf(false) }
    var error by remember(nas) { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    val first = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(nas, retry) {
        error = ""
        try {
            val all = withContext(Dispatchers.IO) { nas.playlists() }
            if (song.ref.online) remoteOK = orNull { withContext(Dispatchers.IO) { nas.acquire() } }?.let { it.ready && it.autoPlaylist } == true
            lists = all.filter { !it.readOnly && (!song.ref.online || remoteOK || it.local) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.tvMessage("无法读取歌单") }
    }
    // 只在名单读出来或读失败时放一次；没写进去时焦点留在刚选的那张歌单上，直接再按就行
    LaunchedEffect(lists, lists == null && error.isNotBlank()) {
        if (lists != null || error.isNotBlank()) {
            withFrameNanos {}
            runCatching { first.requestFocus() }
        }
    }
    val several = lists.orEmpty().map { it.artist }.distinct().size > 1
    fun put(item: Collection) {
        if (saving) return
        scope.launch {
            saving = true
            onSaving(true)
            error = ""
            try {
                val targets = withContext(Dispatchers.IO) {
                    if (batch != null) listOf(nas.writeTrackBatch(item.id, batch))
                    else nas.writePlaylists(listOf(item.id), song.ref)
                }
                val bad = targets.firstOrNull { !it.ok }
                when {
                    bad != null -> error = bad.message.ifBlank { "没能加入「${item.title}」" }
                    batch != null -> onResult("「${item.title}」：${targets.first().message}")
                    targets.any { it.status == "queued" } -> onResult("正在转存《${song.title}》到曲库，入库后自动加入「${item.title}」")
                    targets.any { it.status == "changed" } -> onResult("已加入「${item.title}」")
                    else -> onResult("「${item.title}」里已经有这首歌")
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.tvMessage("无法加入歌单") }
            finally { saving = false; onSaving(false) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("加入歌单", color = Ink, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
        FitText(song.title, color = Muted, fontSize = 16.sp)
        if (song.ref.online && lists != null && !remoteOK) Text("在线歌只能加进本地歌单", color = Muted, fontSize = 13.sp)
        if (saving) Text("正在写入歌单…", color = Teal, fontSize = 15.sp)
        if (error.isNotBlank()) Text(error, color = Accent, fontSize = 15.sp)
        when (val loaded = lists) {
            null -> if (error.isBlank()) Text("正在读取歌单…", color = Muted) else TvButton("重试", Modifier.focusRequester(first)) { retry++ }
            emptyList<Collection>() -> {
                Text("还没有可写的歌单，请先在网页或手机新建", color = Muted)
                TvButton("重新读取", Modifier.focusRequester(first)) { lists = null; retry++ }
            }
            else -> LazyColumn(contentPadding = PaddingValues(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                keyedItems(loaded, key = { it.id }) { item ->
                    FerryTile(Modifier.fillMaxWidth().then(if (item == loaded.first()) Modifier.focusRequester(first) else Modifier),
                        enabled = !saving, onClick = { put(item) }) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            FitText(item.title, Modifier.weight(1f), color = Ink, fontSize = 18.sp)
                            // 歌单在哪台服务器上、有几首，和网页一样
                            val where = if (several) item.artist.ifBlank { if (item.local) "TrackFerry 本地" else "" } else ""
                            Text(listOf(where, "${item.count} 首").filter { it.isNotBlank() }.joinToString(" · "), color = Muted, fontSize = 14.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
        if (saving) Text("正在加入…", color = Muted, fontSize = 14.sp)
    }
}

/** 电视只写已有歌单。目录从服务器按递归范围取曲，不能改动当前播放队列。 */
@Composable
internal fun TvBatchAction(nas: NasConnection, tracks: List<NasTrack>, folder: TvFolderNode? = null,
                           paged: Boolean = false, changed: () -> Unit = {}) {
    if ((folder == null && tracks.none { it.id > 0 }) || folder?.totalTracks == 0) return
    var open by remember(nas, folder?.id) { mutableStateOf(false) }
    TvButton(if (folder == null) "多选" else "加入歌单", glyph = TvGlyph.Add) { open = true }
    if (!open) return
    var choices by remember { mutableStateOf<List<NasTrack>?>(null) }
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    var note by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LaunchedEffect(retry) {
        note = ""
        if (folder != null && folder.totalTracks > 2000) {
            note = "目录超过 2,000 首，请进入子目录选择"
            return@LaunchedEffect
        }
        try {
            val rows = if (folder != null && folder.totalTracks != tracks.size) withContext(Dispatchers.IO) {
                nas.listeningQueue(Collection(folder.name, "folder", id = folder.id), "recursive").tracks
            } else tracks
            val local = rows.filter { it.id > 0 }.distinctBy { it.id }
            choices = local
            if (folder != null) {
                selected = local.take(2000).map { it.id }.toSet()
                if (local.size > 2000) note = "当前目录超过 2,000 首，已选前 2,000 首"
            }
            if (local.isEmpty()) note = "没有可加入的曲库歌曲"
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { note = e.tvMessage("暂时读不到这个目录") }
    }
    Dialog(onDismissRequest = { if (!saving) { if (picking) picking = false else open = false } },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CarScaled { GlassScrim({ if (!saving) { if (picking) picking = false else open = false } }) {
            Column(Modifier.fillMaxSize(if (LocalCarFrame.current == null) .86f else .94f).glass(RoundedCornerShape(20.dp)).carPanel().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val rows = choices.orEmpty()
                if (picking) {
                    CarBack { if (!saving) picking = false }
                    val ids = remember(selected) { rows.map { it.id }.filter { it in selected } }
                    TvPlaylistPicker(nas, PlaylistSong(SongRef(ids.first()), "已选 ${ids.size} 首曲库歌曲"), ids, { saving = it }) {
                        note = it
                        picking = false
                        done = true
                        changed()
                    }
                } else {
                    LaunchedEffect(done, choices) { withFrameNanos {}; runCatching { first.requestFocus() } }
                    Text(if (folder == null) "曲库多选" else "${folder.name} · 含子目录", color = Ink, fontSize = 18.sp, maxLines = 1)
                    if (note.isNotBlank()) Text(note, color = Teal, fontSize = 15.sp)
                    if (choices == null && note.isEmpty()) Text("正在读取目录…", color = Muted)
                    if (!done && rows.isNotEmpty()) {
                        Row(Modifier.focusBleed().horizontalScroll(rememberScrollState()).padding(horizontal = FocusBleed), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("已选 ${selected.size} / ${rows.size} 首", color = Muted)
                            val full = selected.size == minOf(2000, rows.size)
                            TvButton(if (full) "取消全选" else if (paged) "全选本页" else "全选", Modifier.focusRequester(first)) {
                                selected = if (full) emptySet() else rows.take(2000).map { it.id }.toSet()
                                note = if (!full && rows.size > 2000) "一次最多选 2,000 首" else ""
                            }
                            TvButton("加入歌单", enabled = selected.isNotEmpty()) { picking = true }
                            TvButton("取消") { open = false }
                        }
                        LazyColumn(Modifier.weight(1f)) {
                            keyedItemsIndexed(rows, "pick_track", NasTrack::identity) { _, track ->
                                val checked = track.id in selected
                                FerryTile(Modifier.fillMaxWidth(), selected = checked, onClick = {
                                    note = ""
                                    if (checked) selected = selected - track.id
                                    else if (selected.size < 2000) selected = selected + track.id
                                    else note = "一次最多选 2,000 首"
                                }) {
                                    Text((if (checked) "✓  " else "○  ") + track.title + " · " + track.artist,
                                        color = if (checked) Teal else Ink, fontSize = 16.sp, maxLines = 1, modifier = Modifier.padding(12.dp))
                                }
                            }
                        }
                    } else {
                        TvButton("关闭", Modifier.focusRequester(first)) { open = false }
                        if (!done && choices == null && note.isNotBlank() && (folder?.totalTracks ?: 0) <= 2000) TvButton("重试") { retry++ }
                    }
                }
            }
        } }
    }
}
