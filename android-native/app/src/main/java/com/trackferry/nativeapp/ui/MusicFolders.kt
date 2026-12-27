package com.trackferry.nativeapp.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

internal data class MusicFolder(val name: String, val path: String, val error: String = "")

/** 曲库读的文件夹。旧服务端没有 folder_extra，[supported] 为 false，不给添加入口。 */
internal data class MusicFolderState(
    val main: String,
    val extras: List<MusicFolder>,
    val packaged: Boolean,
    val supported: Boolean,
)

internal fun musicFolderState(library: JSONObject): MusicFolderState {
    val why = library.optJSONObject("use")?.optString("folder_why").orEmpty()
    val packaged = library.optBoolean("packaged")
    val main = library.optString("folder_main_dir")
    val inUse = library.optJSONObject("folder")?.optString("path").orEmpty()
    // 没挂 /music 时它只是个默认值，不是用户选的文件夹
    val unused = main == "/music" && (packaged || why == "missing" || inUse != main)
    return MusicFolderState(
        main = if (unused) "" else main,
        extras = folders(library.optJSONArray("folder_extra"), "dir"),
        packaged = packaged,
        supported = library.has("folder_extra") && (packaged || why != "not_docker"),
    )
}

private fun folders(rows: JSONArray?, path: String) = List(rows?.length() ?: 0) {
    val row = rows!!.getJSONObject(it)
    MusicFolder(row.optString("name"), row.optString(path), row.optString("error"))
}

private fun trouble(error: String) = when (error) {
    "missing" -> "现在找不到，歌先留着"
    "denied" -> "没有读取权限"
    "empty" -> "是空的"
    else -> error
}

internal fun folderWhyText(why: String) = when (why) {
    "" -> ""
    "not_docker" -> "音乐文件夹只在 Docker 部署或飞牛应用包里能用。"
    "missing" -> "没有找到主文件夹。挂好它，或者在上面添加别的文件夹。"
    "unconfigured", "packaged" -> "还没有选音乐文件夹，在上面添加一个就能用。"
    else -> why
}

/** 音乐文件夹清单：主文件夹和另外添加的，可以随时加、随时移除。 */
@Composable
internal fun MusicFolders(
    request: suspend (method: String, path: String, body: JSONObject?) -> JSONObject,
    onChanged: (added: Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<MusicFolderState?>(null) }
    var library by remember { mutableStateOf<JSONObject?>(null) }
    var picking by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        try {
            val result = request("GET", "/api/library", null)
            state = musicFolderState(result)
            library = result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "文件夹读取失败"
        }
    }
    fun use(result: JSONObject, added: Boolean) {
        state = state?.copy(extras = folders(result.optJSONArray("folder_extra"), "dir"))
        onChanged(added)
    }

    val current = state?.takeIf { it.supported }
    if (current == null && error.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp)) {
        if (current != null) {
            if (current.main.isNotBlank()) {
                FolderLine(current.main.substringAfterLast('/'), current.main) {
                    Text("主文件夹", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                }
            }
            MusicMainFolder(library, current, request) { result ->
                library = result
                state = musicFolderState(result)
                onChanged(true)
            }
            for (folder in current.extras) {
                val count = rootCount(library, folder.name)
                FolderLine(folder.name, folder.path, listOfNotNull(count?.let { "$it 首" }, trouble(folder.error).takeIf { it.isNotEmpty() }).joinToString(" · ")) {
                    if (confirming != folder.name) SubActionPill(
                        "移除", modifier = Modifier.semantics { contentDescription = "移除 ${folder.name}" }, enabled = !busy,
                    ) { confirming = folder.name }
                }
                if (confirming == folder.name) {
                    Text("把「${folder.name}」移出曲库？文件不会动。以后再加回来，收藏和歌单还认得这些歌。",
                        color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp)) {
                        SubActionPill(if (busy) "正在移除…" else "确认移除", enabled = !busy) {
                            busy = true
                            error = ""
                            scope.launch {
                                try {
                                    val name = URLEncoder.encode(folder.name, "UTF-8").replace("+", "%20")
                                    use(request("DELETE", "/api/library/folder/extra/$name", null), added = false)
                                    confirming = ""
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    error = failure.message ?: "文件夹没有移除，请重试"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                        SubActionPill("取消", enabled = !busy) { confirming = "" }
                    }
                }
            }
            SubActionPill("添加文件夹", enabled = !busy) { picking = true }
        }
        if (error.isNotEmpty()) Text(error, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
    }
    if (picking && current != null) {
        UpdateDialog("添加文件夹", { picking = false }) {
            FolderPicker(current.packaged, request) { result ->
                picking = false
                error = ""
                use(result, added = true)
            }
        }
    }
}

@Composable
internal fun FolderLine(name: String, path: String, trouble: String = "", quiet: Boolean = false, action: @Composable () -> Unit) {
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXlDp)) {
        Column(Modifier.weight(1f)) {
            Text(name, color = palette.inkBright, fontSize = DesignTokens.TypeSize.body)
            Text(path, color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
            if (trouble.isNotEmpty()) Text(trouble, color = if (quiet) palette.ink3 else palette.stone, fontSize = DesignTokens.TypeSize.micro)
        }
        action()
    }
}

/** 填路径，或者一层层点进去选。 */
@Composable
internal fun FolderPicker(
    packaged: Boolean,
    request: suspend (method: String, path: String, body: JSONObject?) -> JSONObject,
    addEnabled: Boolean = true,
    add: suspend (dir: String) -> JSONObject = { request("POST", "/api/library/folder/extra", JSONObject().put("dir", it)) },
    onAdded: (JSONObject) -> Unit,
) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf("") }
    var opened by remember { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "请求失败，请重试"
            } finally {
                busy = false
            }
        }
    }

    fun open(dir: String) = run {
        if (dir.isNotEmpty()) path = dir // 看不了里面，仍可能已经授权，留着让人直接添加
        val query = if (dir.isEmpty()) "" else "?dir=" + URLEncoder.encode(dir, "UTF-8")
        opened = request("GET", "/api/library/folder/browse$query", null).also { path = it.optString("dir") }
    }
    LaunchedEffect(Unit) { open("") }

    val at = opened?.optString("dir").orEmpty()
    Column(Modifier.fillMaxWidth().padding(horizontal = DesignTokens.Layout.gutterDp),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp)) {
        SubAddressField("文件夹路径，例如 ${if (packaged) "/vol2/1000/Live" else "/music-live"}", path) { path = it; error = "" }
        if (error.isNotEmpty()) Text(error, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
        SubActionPill(if (busy) "请稍等…" else "添加这个文件夹", accent = true, enabled = addEnabled && !busy && path.isNotBlank()) {
            run { onAdded(add(path.trim())) }
        }
        val authorized = folders(opened?.optJSONArray("authorized"), "path")
        if (authorized.isNotEmpty()) {
            Text("已授权给 TrackFerry", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
            for (folder in authorized) FolderChoice(folder.path, !busy) { open(folder.path) }
        }
        Text(at.ifEmpty { if (packaged) "存储空间" else "容器里的文件夹" }, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
        if (at.isNotEmpty()) FolderChoice("← 上一层", !busy) { open(opened?.optString("parent").orEmpty()) }
        val inside = folders(opened?.optJSONArray("dirs"), "path")
        for (folder in inside) FolderChoice(folder.name, !busy) { open(folder.path) }
        if (opened != null && inside.isEmpty()) Text("里面没有文件夹了。", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
        Text(
            if (packaged) "看不到或读不了的文件夹，先到飞牛「应用中心 → TrackFerry → 应用设置 → 授权目录」添加它，权限选只读。"
            else "这里只能看到挂进容器的文件夹。没有的话，先在 compose.yaml 的 volumes 里加一行，例如 /vol2/1000/Live:/music-live:ro，执行 docker compose up -d，再回来选 /music-live。",
            color = palette.ink3, fontSize = DesignTokens.TypeSize.micro, lineHeight = DesignTokens.TypeSize.microLineHeight,
        )
    }
}

@Composable
private fun FolderChoice(label: String, enabled: Boolean, onClick: () -> Unit) {
    Text(label, color = LocalPalette.current.ink, fontSize = DesignTokens.TypeSize.body,
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = DesignTokens.Layout.folderTouchDp).wrapContentHeight(Alignment.CenterVertically))
}
