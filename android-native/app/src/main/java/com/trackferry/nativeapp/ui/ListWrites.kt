package com.trackferry.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.data.NetworkRepository
import com.trackferry.nativeapp.design.DesignTokens.Layout as L
import com.trackferry.nativeapp.design.DesignTokens.TypeSize as T
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.spec
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.network.WriteResults
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal val LocalListSession = staticCompositionLocalOf<NetworkRepository.ListSession?> { null }

@Composable
internal fun WriteResultsPanel(results: WriteResults, busy: Boolean, error: String?, onRetry: (List<String>) -> Unit) {
    val palette = LocalPalette.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(L.spaceMdDp)) {
        results.targets.forEach { target ->
            Column(
                Modifier.fillMaxWidth().spec("lists.result", radius = L.spaceXlDp)
                    .background(palette.ink.copy(alpha = 0.07f), RoundedCornerShape(L.spaceXlDp))
                    .padding(horizontal = L.spaceXlDp, vertical = L.spaceLgDp),
                verticalArrangement = Arrangement.spacedBy(L.spaceXsDp),
            ) {
                Text(target.name, color = palette.ink, fontSize = T.body, fontWeight = FontWeight.SemiBold)
                Text(target.detail, color = if (target.status == "failed") palette.bad else palette.ink2, fontSize = T.caption)
            }
        }
        if (error != null) Text(error, color = palette.bad, fontSize = T.caption)
        if (results.failedIds.isNotEmpty()) PwaButton(text = "重试失败的位置", small = true, enabled = !busy,
            onClick = { onRetry(results.failedIds) })
    }
}

private class FavoriteAsk(val track: Track, val choices: List<Pair<String, String>> = emptyList(), val report: WriteResults? = null) {
    var error by mutableStateOf<String?>(null)
}

/** 写入跑在应用里，一定做完。[place] 是点红心时的页面和歌，变了就不再弹窗，没成功的改用底部提示。 */
@Composable
internal fun rememberFavoriteAction(app: TrackFerryApp, session: NetworkRepository.ListSession, place: Any?, currentTrackId: String?): (Track) -> Unit {
    val writing = remember { mutableStateMapOf<String, Boolean>() }
    val latest by rememberUpdatedState(session to place)
    var ask by remember(session, place) { mutableStateOf<FavoriteAsk?>(null) }

    // 只撤回自己发出的那条，不能清掉后来出现的播放或加歌提示。
    var failure by remember { mutableStateOf<com.trackferry.nativeapp.model.PlaybackNotice?>(null) }
    fun clearFailure() {
        failure?.let(app.playbackStore::dismissNotice)
        failure = null
    }
    fun reportFailure(message: String) {
        app.playbackStore.setErrorMessage(message)
        failure = app.playbackStore.state.value.notice?.takeIf { it.failed && it.text == message }
    }
    DisposableEffect(currentTrackId) { onDispose { clearFailure() } }

    fun submit(track: Track, ids: List<String>? = null) {
        if (track.id in writing || track.sourceKey == "missing") return
        clearFailure()
        if (app.serverConfig.value.isSandboxMode) {
            app.playbackStore.setFavorite(track.id, !track.isFavorite)
            app.repository.setFavorite(track, !track.isFavorite)
            return
        }
        if (!session.current()) {
            reportFailure("服务端或账号已切换，请再点一次")
            return
        }
        val here = session to place
        // 同页连点几首时，别的歌正开着弹窗也不能抢
        fun canAsk() = latest == here && ask.let { it == null || it.track.id == track.id }
        val name = "《${track.title}》"
        writing[track.id] = true
        ask?.error = null
        app.writeScope.launch {
            try {
                playbackResult {
                    if (track.isFavorite && ids == null) {
                        val state = session.favoriteState(track)
                        if (state.needsChoice) {
                            if (canAsk()) ask = FavoriteAsk(track, state.locations)
                            else reportFailure("${name}收藏在多个位置，还没有移除，请回到这首歌再选")
                            return@launch
                        }
                    }
                    session.writeFavorite(track, !track.isFavorite, ids.orEmpty())
                }.onSuccess { result ->
                    when {
                        !session.current() -> Unit
                        !result.incomplete -> if (ask?.track?.id == track.id) ask = null
                        canAsk() -> ask = FavoriteAsk(track, report = result)
                        else -> reportFailure("${name}的收藏没有全部完成。${result.problems}")
                    }
                }.onFailure {
                    if (!session.current()) return@launch
                    val message = it.message ?: "收藏未确认，请刷新"
                    val open = ask?.takeIf { a -> latest == here && a.track.id == track.id }
                    if (open != null) open.error = message
                    else reportFailure("${name}${if (track.isFavorite) "取消收藏" else "收藏"}没成功：$message")
                }
            } finally { writing.remove(track.id) }
        }
    }

    ask?.let { current ->
        val track = current.track
        val results = current.report
        val busy = track.id in writing
        val palette = LocalPalette.current
        val title = if (results == null) "从哪里移除收藏" else if (track.isFavorite) "取消收藏结果" else "收藏结果"
        UpdateDialog(title, onDismiss = { if (track.id !in writing) ask = null }) {
            if (results == null) {
                Text("《${track.title}》", color = palette.ink2, fontSize = T.caption)
                Column {
                    SheetOptionRow(onClick = if (busy) null else ({ submit(track, emptyList()) })) {
                        Text("从所有收藏位置移除", color = palette.ink, fontSize = T.body)
                    }
                    current.choices.forEach { (id, name) ->
                        SheetOptionRow(onClick = if (busy) null else ({ submit(track, listOf(id)) })) {
                            Text(name, color = palette.ink, fontSize = T.body)
                        }
                    }
                }
                current.error?.let { Text(it, color = palette.bad, fontSize = T.caption) }
            } else WriteResultsPanel(results, busy, current.error) { submit(track, it) }
        }
    }
    return remember(session, place) { { track -> submit(track) } }
}

/** 歌曲菜单里的「转存到曲库」。同一首还在提交时不重复发，别的歌照常。 */
@Composable
internal fun rememberEntryAcquire(app: TrackFerryApp, session: NetworkRepository.ListSession): (Track) -> Unit {
    val sending = remember { mutableSetOf<Any>() }
    return { track ->
        val song = listOf(track.id, track.title, track.artist)
        if (sending.add(song)) app.writeScope.launch {
            try {
                playbackResult {
                    val item = JSONObject().put("title", track.title).put("artist", track.artist).put("album", track.album)
                    if (track.sourceKey != "missing") item.put("key", track.id.removePrefix("online:"))
                    session.request("POST", "/api/acquire/tasks", JSONObject().put("songs", JSONArray().put(item)))
                        .getJSONArray("tasks").getJSONObject(0)
                }.onSuccess {
                    app.playbackStore.showSuccess(if (it.optString("status") == "existed") "《${track.title}》曲库里已经有了" else "《${track.title}》已加入转存队列")
                }.onFailure { if (session.current()) app.playbackStore.setErrorMessage(it.message ?: "转存提交失败") }
            } finally { sending.remove(song) }
        }
    }
}

internal fun WriteResults.addSummary(name: String, title: String, batchSize: Int?): String {
    val changed = targets.count { it.status == "changed" }
    val queued = targets.count { it.status == "queued" }
    if (batchSize == null) return when {
        queued > 0 && changed > 0 -> "已加入本地歌单，正在转存，入库后同步到「$name」"
        queued > 0 -> "正在转存《$title》到曲库，入库后自动加入「$name」"
        changed > 0 -> "已加入${if (targets.size > 1) "${targets.size} 张" else ""}「$name」歌单"
        else -> "「$name」里已经有这首歌"
    }
    targets.singleOrNull()?.let { t ->
        return when {
            t.queued > 0 && t.added > 0 -> "已加入「$name」：新增 ${t.added} 首，${t.queued} 首正在转存"
            t.queued > 0 -> "正在转存 ${t.queued} 首歌曲，入库后自动加入「$name」"
            t.added > 0 && t.unchanged > 0 -> "已加入「$name」：新增 ${t.added} 首，${t.unchanged} 首已在歌单中"
            t.added > 0 -> "已将 ${t.added} 首歌加入「$name」"
            else -> "「$name」里已经包含所选的 ${t.unchanged.takeIf { it > 0 } ?: batchSize} 首歌"
        }
    }
    return when {
        queued > 0 && changed > 0 -> "已加入本地歌单，部分曲目转存完成后将同步到「$name」"
        queued > 0 -> "正在转存所选歌曲，入库后自动加入「$name」"
        changed > 0 -> "已加入 $changed 张「$name」歌单"
        else -> "所选歌曲均已在「$name」歌单中"
    }
}
