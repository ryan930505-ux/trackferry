package com.trackferry.nativeapp.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.GlassBottomSheet
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.spec
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.network.AdminApiHelper
import kotlinx.coroutines.launch

private const val selectionLimit = 2000

/** 弹层打开时固定本页的曲目和顺序。翻页、筛选或刷新不替换用户已选的歌曲。 */
@Composable
internal fun BatchTracks(tracks: List<Track>, paged: Boolean = false, folderId: String? = null, count: Int = tracks.size) {
    val context = LocalContext.current
    val app = context.applicationContext as? TrackFerryApp ?: return
    if (!AdminApiHelper.rememberIsLive(app) || count <= 0) return
    val repository = app.networkRepository
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf(emptyList<Track>()) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    var loading by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val palette = LocalPalette.current
    fun notify(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    fun show(songs: List<Track>) {
        val unique = songs.filter { (it.id.toLongOrNull() ?: 0) > 0 }.distinctBy { it.id }
        if (unique.isEmpty()) return notify("没有可加入的曲库歌曲")
        if (folderId != null && unique.size > selectionLimit) return notify("一次最多加入 2,000 首，请进入子目录操作")
        rows = unique
        selectedIds = if (folderId != null) unique.map { it.id }.toSet() else emptySet()
        picking = folderId != null
    }
    PwaButton(if (loading) "正在读取…" else if (folderId == null) "多选" else "加入歌单（含子目录）", small = true, enabled = !loading, onClick = {
        when {
            folderId == null -> show(tracks)
            count > selectionLimit -> notify("一次最多加入 2,000 首，请进入子目录操作")
            else -> {
                loading = true
                scope.launch {
                    try {
                        repository.loadFolderDetail(folderId, recursive = true)
                            .onSuccess { show(it.tracks) }.onFailure { notify(it.message ?: "暂时读不到这个目录") }
                    } finally { loading = false }
                }
            }
        }
    })
    if (rows.isEmpty()) return
    fun close() { rows = emptyList(); selectedIds = emptySet(); picking = false }
    GlassBottomSheet(visible = true, title = if (picking) "把已选的 ${selectedIds.size} 首歌加入" else "多选",
        onDismiss = ::close, showBack = picking, onBack = { picking = false }) {
        if (picking) {
            val batch = remember(selectedIds, rows) { rows.filter { it.id in selectedIds } }
            AddToPlaylistSheetContent(playlists = emptyList(), track = batch.first(), batchTracks = batch,
                onPickPlaylist = {}, onCompleted = { notify(it); close() })
        } else {
            BatchBar(selectedIds.size, rows.size, paged, onAll = {
                if (selectedIds.size == minOf(rows.size, selectionLimit)) selectedIds = emptySet()
                else {
                    selectedIds = rows.take(selectionLimit).map { it.id }.toSet()
                    if (rows.size > selectionLimit) notify("一次最多选 2,000 首，先加入这些，再选剩下的")
                }
            }, onCancel = ::close, onAdd = { picking = true })
            LazyColumn(Modifier.weight(1f, fill = false)) {
                keyedItems(rows, key = { it.id }) { row ->
                    val checked = row.id in selectedIds
                    Text((if (checked) "✓  " else "○  ") + row.title + " · " + row.artist,
                        color = if (checked) palette.stone else palette.ink, fontSize = DesignTokens.TypeSize.body,
                        modifier = Modifier.fillMaxWidth().semantics { selected = checked }.clickable {
                            if (checked) selectedIds = selectedIds - row.id
                            else if (selectedIds.size < selectionLimit) selectedIds = selectedIds + row.id
                            else notify("一次最多选 2,000 首")
                        }.padding(vertical = DesignTokens.Layout.spaceMdDp))
                }
            }
        }
    }
}

@Composable
internal fun BatchBar(count: Int, total: Int, paged: Boolean, onAll: () -> Unit, onCancel: () -> Unit, onAdd: () -> Unit) {
    val full = count == minOf(total, selectionLimit)
    val label = if (full) "取消全选" else if (paged) "全选本页" else "全选"
    Column(Modifier.fillMaxWidth().spec("library.batch")) {
        Text("已选 $count 首" + if (count >= selectionLimit) "（已到上限）" else "", color = LocalPalette.current.ink, fontSize = DesignTokens.TypeSize.body)
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            PwaButton(label, small = true, onClick = onAll)
            PwaButton("取消", kind = PwaBtnKind.Quiet, small = true, onClick = onCancel)
            PwaButton("加入歌单", kind = PwaBtnKind.Primary, small = true, enabled = count > 0, onClick = onAdd)
        }
    }
}

@Composable
internal fun AcquireAll(tracks: List<Track>) {
    val context = LocalContext.current
    val app = context.applicationContext as? TrackFerryApp ?: return
    if (tracks.isEmpty() || !AdminApiHelper.rememberIsLive(app) || LocalListening.current) return
    val scope = rememberCoroutineScope()
    var ready by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(app) {
        ready = AdminApiHelper.requestJson(app, "GET", "/api/acquire").getOrNull()?.optJSONObject("status")?.optBoolean("ready") == true
    }
    if (!ready) return
    PwaButton(if (busy) "正在提交…" else "全部转存（${tracks.size} 首）", small = true, enabled = !busy, onClick = {
        busy = true
        scope.launch {
            try {
                val result = app.networkRepository.acquireTracks(tracks)
                Toast.makeText(context, result.getOrElse { it.message ?: "暂时无法批量转存" }, Toast.LENGTH_LONG).show()
            } finally { busy = false }
        }
    })
}
