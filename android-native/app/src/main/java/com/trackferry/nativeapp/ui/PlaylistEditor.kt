package com.trackferry.nativeapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.trackferry.nativeapp.design.DesignTokens.Layout as L
import com.trackferry.nativeapp.design.DesignTokens.TypeSize as T
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.spec
import com.trackferry.nativeapp.model.Playlist
import kotlinx.coroutines.launch
import org.json.JSONObject

internal enum class PlaylistEdit(val title: String, val confirm: String) {
    Rename("重命名歌单", "保存名称"), Delete("删除歌单", "确认删除"), Managers("歌单管理者", "保存管理者"),
}

/** 旧服务端不返回 managers，不能把没读到的授权当作全家可改。 */
internal fun playlistManagerIds(root: JSONObject): Set<Long>? {
    if (!root.has("managers")) return null
    if (root.isNull("managers")) return emptySet()
    val managers = root.optJSONArray("managers") ?: return null
    val ids = mutableSetOf<Long>()
    for (i in 0 until managers.length()) {
        val id = managers.optJSONObject(i)?.optLong("id") ?: return null
        if (id <= 0) return null
        ids += id
    }
    return ids
}

internal fun playlistMembers(root: JSONObject): List<Pair<Long, String>> {
    val users = root.optJSONArray("users") ?: error("未能读取家庭成员")
    return buildList {
        for (index in 0 until users.length()) {
            val user = users.getJSONObject(index)
            if (user.optString("role") != "member" || user.optBoolean("disabled")) continue
            add(user.getLong("id") to "${user.optString("display_name")}（${user.optString("username")}）")
        }
    }
}

@Composable
internal fun PlaylistEditDialog(
    mode: PlaylistEdit, playlist: Playlist, managerIds: Set<Long>, onClose: () -> Unit,
    onSubmit: suspend (String, Set<Long>) -> Unit,
) {
    val palette = LocalPalette.current
    val session = LocalListSession.current
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as? com.trackferry.nativeapp.TrackFerryApp
    val scope = if (mode == PlaylistEdit.Managers || app == null) rememberCoroutineScope() else app.writeScope
    val shown = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) { onDispose { shown[0] = false } }
    var name by remember { mutableStateOf(playlist.name) }
    var picked by remember { mutableStateOf(managerIds) }
    var members by remember { mutableStateOf<List<Pair<Long, String>>?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val valid = when (mode) {
        PlaylistEdit.Rename -> name.isNotBlank() && name.length <= 40
        PlaylistEdit.Managers -> members != null
        PlaylistEdit.Delete -> true
    }
    LaunchedEffect(mode, session) {
        if (mode == PlaylistEdit.Managers && session != null) {
            playbackResult { playlistMembers(session.request("GET", "/api/users")) }
                .onSuccess { members = it }.onFailure { error = it.message ?: "未能读取家庭成员" }
        }
    }
    UpdateDialog(mode.title, onDismiss = { if (!saving) onClose() }) {
        when (mode) {
            PlaylistEdit.Delete -> Text(
                if (playlist.isLocal) "删除「${playlist.name}」？里面的歌曲会留在曲库和收藏中。"
                else "在${playlist.fromLabel.ifBlank { "曲库服务器" }}上删除「${playlist.name}」？那边的 App 里也会一起消失，里面的歌曲会留在曲库和收藏中。",
                color = palette.ink2, fontSize = T.body,
            )
            PlaylistEdit.Rename -> {
                Text("歌单名称", color = palette.ink2, fontSize = T.caption)
                TokenTextField(name, { if (it.length <= 40) { name = it; error = null } }, "输入歌单名称",
                    Modifier.fillMaxWidth().spec("lists.rename"), enabled = !saving)
            }
            PlaylistEdit.Managers -> {
                Text("勾选可以删歌、改名、删歌单的家庭成员；不勾选任何成员时所有人都能删改。" +
                    if (playlist.isLocal) "" else "注意：该歌单存在曲库服务器上，在对方 App 中直接删歌、删歌单无法拦截。",
                    color = palette.ink2, fontSize = T.caption)
                val loaded = members
                when {
                    loaded == null -> if (error == null) PlaybackSpinner()
                    loaded.isEmpty() -> Text("还没有家庭成员，请先在「设置 → 家庭成员」添加。", color = palette.ink2, fontSize = T.caption)
                    else -> Column {
                        loaded.forEach { (id, label) ->
                            val checked = id in picked
                            Row(Modifier.fillMaxWidth().heightIn(min = L.chipHeightDp).spec("lists.manager")
                                .toggleable(checked, enabled = !saving, role = Role.Checkbox) { selected ->
                                    picked = if (selected) picked + id else picked - id
                                }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(L.spaceMdDp)) {
                                Checkbox(checked, onCheckedChange = null, enabled = !saving,
                                    colors = CheckboxDefaults.colors(checkedColor = palette.stone, checkmarkColor = palette.inkOnStone, uncheckedColor = palette.ink3))
                                Text(label, color = palette.ink, fontSize = T.body)
                            }
                        }
                    }
                }
            }
        }
        error?.let { Text(it, color = palette.bad, fontSize = T.caption) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(L.spaceMdDp, Alignment.End)) {
            PwaButton("取消", kind = PwaBtnKind.Quiet, small = true, enabled = !saving, onClick = onClose)
            PwaButton(if (saving) "正在处理" else mode.confirm, enabled = valid && !saving, small = true,
                kind = if (mode == PlaylistEdit.Delete) PwaBtnKind.Danger else PwaBtnKind.Primary,
                onClick = {
                    if (saving || !valid) return@PwaButton
                    saving = true
                    error = null
                    val submitted = name.trim()
                    scope.launch {
                        val result = try {
                            playbackResult { session?.checkCurrent(); onSubmit(submitted, picked) }
                        } finally { saving = false }
                        if (session?.current() == false) return@launch
                        result.onSuccess {
                            if (shown[0]) onClose()
                            when (mode) {
                                PlaylistEdit.Rename -> app?.playbackStore?.showSuccess("歌单「${playlist.name}」已改名为「$submitted」")
                                PlaylistEdit.Delete -> app?.playbackStore?.showSuccess("已删除歌单「${playlist.name}」")
                                PlaylistEdit.Managers -> Unit
                            }
                        }.onFailure {
                            val message = it.message ?: "歌单修改失败"
                            if (shown[0]) error = message
                            if (mode != PlaylistEdit.Managers) app?.playbackStore?.setErrorMessage("${mode.title}「${playlist.name}」失败：$message")
                        }
                    }
                })
        }
    }
}

/** 由应用写入作用域调用。页面退场只停止刷新，移除结果仍在全局底栏给出。 */
internal suspend fun removeSong(
    app: com.trackferry.nativeapp.TrackFerryApp, session: com.trackferry.nativeapp.data.NetworkRepository.ListSession,
    guid: String, name: String, track: com.trackferry.nativeapp.model.Track, ref: String,
): Boolean? {
    val result = playbackResult {
        session.checkCurrent()
        if (app.serverConfig.value.isSandboxMode) {
            app.repository.removeTrackFromPlaylist(guid, track.id)
            true
        } else app.networkRepository.removePlaylistEntry(session, guid, ref, track.id)
    }
    if (!session.current()) return null
    result.onSuccess { changed ->
        if (changed) app.playbackStore.showSuccess("已从「$name」里移除《${track.title}》")
        else app.playbackStore.setErrorMessage("「$name」已有变化，《${track.title}》没有移除，请刷新后再试")
    }.onFailure { app.playbackStore.setErrorMessage("从「$name」移除《${track.title}》失败：${it.message.orEmpty()}") }
    return result.getOrNull()
}
