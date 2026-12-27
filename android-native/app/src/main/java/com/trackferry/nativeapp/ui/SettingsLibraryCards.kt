package com.trackferry.nativeapp.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.core.grouped
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.SvgPathIcon
import com.trackferry.nativeapp.network.AdminApiException
import com.trackferry.nativeapp.network.AdminApiHelper
import com.trackferry.nativeapp.player.MvController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** 文件夹视图开关改过几次；曲库页看着它，改完马上显示或收起“文件夹”入口。 */
internal val folderViewChanges = MutableStateFlow(0)

@Composable
private fun CardHint(text: String, modifier: Modifier = Modifier, bad: Boolean = false) {
    val palette = LocalPalette.current
    Text(
        text,
        modifier = modifier,
        color = if (bad) palette.bad else palette.ink3,
        fontSize = DesignTokens.TypeSize.caption,
        lineHeight = DesignTokens.TypeSize.bodyMediumLineHeight,
    )
}

/** 放在设置页里，卡片滚出屏幕再回来不会闪回没读到的样子。 */
internal class FolderViewState {
    var enabled by mutableStateOf<Boolean?>(null) // 还没读到时是 null
    var available by mutableStateOf(false)
    var missing by mutableStateOf(emptyList<String>())
    var readFailed by mutableStateOf(false) // 第一次读失败过：开关仍可点，保存成功就恢复
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
}

/** 要不要在曲库里显示按目录浏览的入口。同网页 `FoldersSettingCard.tsx`。 */
@Composable
internal fun FoldersViewCard(
    app: TrackFerryApp?,
    state: FolderViewState,
    sourcesKey: Any?,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onSaveFailed: () -> Unit,
    actionScope: CoroutineScope = rememberCoroutineScope(),
) = with(state) {
    val palette = LocalPalette.current
    val live = AdminApiHelper.rememberIsLive(app)

    LaunchedEffect(app, live, sourcesKey) {
        if (!live) {
            enabled = true
            available = true
            readFailed = false
            return@LaunchedEffect
        }
        AdminApiHelper.requestJson(app, "GET", "/api/library/folders/tree?summary=1").onSuccess { root ->
            if (busy) return@onSuccess // 正在改，以改完的为准
            enabled = root.optBoolean("enabled", true)
            available = root.optBoolean("available")
            missing = root.optJSONArray("missing_sources").strings()
            error = ""
            readFailed = false
        }.onFailure {
            error = it.message ?: "读不到文件夹视图"
            readFailed = true
        }
    }

    val on = enabled ?: true
    SettingSwitchedCard(
        title = "文件夹视图",
        says = "按音乐实际存放目录浏览和连播；开启后曲库页与手机、电脑、电视端同步显示",
        icon = {
            SvgPathIcon(
                pathData = "M3 6.5A2.5 2.5 0 0 1 5.5 4h4l2 2.5h7A2.5 2.5 0 0 1 21 9v8.5a2.5 2.5 0 0 1-2.5 2.5h-13A2.5 2.5 0 0 1 3 17.5zM8 12h8M8 15.5h5",
                tint = palette.ink2,
                size = DesignTokens.Layout.chipRadiusDp,
            )
        },
        light = if (enabled != true) SettingLight.Off else if (available) SettingLight.Ok else SettingLight.Warn,
        stateLabel = when (enabled) {
            null -> null
            false -> "已隐藏"
            true -> if (available) "可用" else "暂无路径"
        },
        checked = on,
        onCheckedChange = change@{ next ->
            if (busy || (enabled == null && !readFailed)) return@change
            val before = enabled
            enabled = next
            error = ""
            if (!live) return@change
            busy = true
            actionScope.launch {
                try {
                    AdminApiHelper.requestJson(app, "PUT", "/api/library/folders/setting", JSONObject().put("enabled", next))
                        .onSuccess {
                            enabled = it.optBoolean("folders_enabled", next)
                            available = it.optBoolean("folders_available", available)
                            readFailed = false
                            folderViewChanges.update { n -> n + 1 }
                        }
                        .onFailure {
                            enabled = before
                            error = it.message ?: "没有保存，请重试"
                            onSaveFailed()
                        }
                } finally {
                    busy = false
                }
            }
        },
        expanded = (on || error.isNotEmpty()) && expanded,
        onToggleExpand = onToggleExpand,
        canExpand = on || error.isNotEmpty(),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp)) {
            CardHint("家庭成员可以按目录浏览曲库，设置顺序播放、跨设备续播，或让指定目录不参与随机播放。")
            if (missing.isNotEmpty()) CardHint(
                "当前以下曲库来源未返回文件路径，未出现在目录树中：${missing.joinToString("、")}（如使用 Jellyfin / Emby 普通账号，部分版本会隐藏文件路径，可改用管理员账号或 API Key 重新连接，或在曲库中重新同步一次）。",
            )
            if (error.isNotEmpty()) CardHint(error, bad = true)
        }
    }
}

private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }

// ---- MV 文件夹

/** 一个 MV 文件夹。[error]：missing 找不到、denied 没权限、empty 是空的、covered 已经会自动找；[deploy] 是安装时指定的。 */
internal data class MvFolder(val dir: String, val videos: Int, val error: String, val deploy: Boolean)

internal data class MvFolders(val folders: List<MvFolder>, val auto: List<MvFolder>, val covered: List<String>, val scanning: Boolean) {
    /** 保存时发回去的名单：安装时指定的不带，免得变成手加的。 */
    val custom: List<String> get() = folders.filterNot { it.deploy }.map { it.dir }
    val videos: Int get() = (folders + auto).sumOf { it.videos }
}

internal fun mvFolders(root: JSONObject): MvFolders {
    fun rows(key: String): List<MvFolder> {
        val arr = root.optJSONArray(key) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map {
            MvFolder(it.optString("dir"), it.optInt("videos"), it.optString("error"), it.optBoolean("deploy"))
        }
    }
    return MvFolders(rows("folders"), rows("auto"), root.optJSONArray("covered").strings(), root.optBoolean("scanning"))
}

/** MV 文件夹的说法，同网页 `MVFoldersCard.tsx`、`mv.ts` 和 Windows `MvFolderRules`。 */
internal object MvFolderWords {
    fun inside(dir: String, parent: String) = (dir.trimEnd('/') + "/").startsWith(parent.trimEnd('/') + "/")

    fun last(dir: String) = dir.split('/').lastOrNull { it.isNotEmpty() } ?: dir

    fun status(f: MvFolder, auto: List<MvFolder>, scanning: Boolean): String = when {
        f.error == "covered" ->
            (if (auto.any { inside(f.dir, it.dir) }) "这里已经会自动找" else "没有单独扫描") + if (f.deploy) "" else "，可以移除"
        f.error == "missing" -> "现在找不到"
        f.error == "denied" -> "没有读取权限"
        f.error == "empty" -> "是空的"
        f.error.isNotEmpty() -> f.error
        scanning && f.videos == 0 -> "正在找视频…"
        else -> "${grouped(f.videos)} 个视频"
    }

    /** 刚加的文件夹没有单独留下时，说明为什么。 */
    fun saved(before: List<String>, now: MvFolders, added: String): String {
        val auto = now.auto.map { it.dir }
        val after = now.folders.map { it.dir }
        val twice = added.isNotEmpty() && before.any { inside(it, added) && inside(added, it) }
        val shown = if (now.covered.isNotEmpty() || !twice) now.covered else listOf(added)
        return shown.joinToString("") { coveredWhy(it, auto, before, after) }
    }

    private fun coveredWhy(dir: String, auto: List<String>, before: List<String>, after: List<String>): String {
        if (auto.any { inside(dir, it) }) return "「${last(dir)}」在音乐文件夹里，已经会自动找，不用加。"
        val holder = after.firstOrNull { inside(dir, it) } ?: return "「${last(dir)}」没有保存。"
        if (inside(holder, dir)) return "「${last(dir)}」已经添加过了。"
        return if (before.any { inside(it, dir) && inside(dir, it) }) "原来的「${last(dir)}」已包含在「${last(holder)}」里。"
        else "「${last(dir)}」已经包含在「${last(holder)}」里，不用加。"
    }

    fun unreadable(auto: List<MvFolder>, error: String, packaged: Boolean): String {
        val those = auto.filter { it.error == error }
        if (those.isEmpty()) return ""
        return those.joinToString("、") { "「${it.dir}」" } + "读不到，里面的 MV 找不出来。" + when {
            packaged -> "到飞牛「应用中心 → TrackFerry → 应用设置 → 授权目录」添加它，权限选只读。"
            error == "missing" -> "在 compose.yaml 的 volumes 里把音乐文件夹只读挂到这个路径，再执行 docker compose up -d。"
            else -> "在 NAS 上给它读取权限。"
        }
    }

    fun deploy(folders: List<MvFolder>, packaged: Boolean): String = when {
        folders.none { it.deploy } -> ""
        packaged -> "标着「安装时指定」的目录来自飞牛「应用设置 → MV 文件夹」，改它要去那里；在网页上添加或移除其他文件夹不受影响。"
        else -> "标着「安装时指定」的目录来自启动配置（TRACKFERRY_MV_DIR）；在网页上添加或移除其他文件夹不受影响。"
    }
}

private const val MV_FOLDERS = "/api/client/v1/mv/folders"

internal class MvFoldersState {
    var packaged by mutableStateOf(false)
    var busy by mutableStateOf("")
    var error by mutableStateOf("")
    var note by mutableStateOf("")
}

/** 单独存放的 MV 在哪。旧服务端没有这个接口时整块不出现。 */
@Composable
internal fun MvFoldersCard(
    app: TrackFerryApp?,
    state: MvFoldersState,
    expanded: Boolean,
    onToggle: () -> Unit,
    actionScope: CoroutineScope = rememberCoroutineScope(),
) = with(state) {
    val palette = LocalPalette.current
    val live = AdminApiHelper.rememberIsLive(app)
    var adding by remember { mutableStateOf(false) }

    suspend fun request(method: String, path: String, body: JSONObject?) = AdminApiHelper.requestJson(app, method, path, body).getOrThrow()

    if (!live || app == null) return@with
    val payload by app.mv.folderScanPayload.collectAsState()
    val scanError by app.mv.folderScanError.collectAsState()
    val data = payload as? MvFolders
    // 上次的目录仅供展示。只有本次进入读成功后才允许用整份目录覆盖服务端。
    var fresh by remember(app, state) { mutableStateOf(false) }
    val editable = fresh && data != null && busy.isEmpty()
    fun snapshot(root: JSONObject): MvController.MvFolderSnapshot {
        val now = mvFolders(root)
        return MvController.MvFolderSnapshot(now.scanning, now.videos, now)
    }
    suspend fun fetch() = snapshot(request("GET", MV_FOLDERS, null))

    var retry by remember(app, state) { mutableIntStateOf(0) }
    LaunchedEffect(app, state, retry) {
        try {
            fresh = app.mv.readFolders(::fetch)
            error = if (fresh) "" else "暂时读不到 MV 文件夹。"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = if ((failure as? AdminApiException)?.statusCode == 404 && data == null) ""
            else failure.message?.takeIf { it.isNotBlank() } ?: "暂时读不到 MV 文件夹。"
        }
        if (retry == 0) AdminApiHelper.requestJson(app, "GET", "/api/library").onSuccess { packaged = it.optBoolean("packaged") }
    }
    if (data == null && error.isEmpty()) return@with

    suspend fun save(dir: String, add: Boolean) {
        val before = app.mv.folderScanPayload.value as? MvFolders ?: return
        check(fresh && busy.isEmpty()) { "暂时不能保存 MV 文件夹" }
        busy = dir
        note = ""
        try {
            val dirs = if (add) before.custom + dir else before.custom - dir
            val saved = app.mv.saveFolders({
                snapshot(request("PUT", MV_FOLDERS, JSONObject().put("folders", JSONArray(dirs))))
            }, ::fetch)
            error = ""
            note = MvFolderWords.saved(before.folders.map { it.dir }, saved.payload as MvFolders, if (add) dir else "")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // 只有明确拒绝才知道旧目录仍有效。断线或服务端出错时，PUT 可能已经写入。
            if (failure !is AdminApiException || failure.statusCode !in 400..499) fresh = false
            if (add && (!adding || !fresh)) error = failure.message?.takeIf { it.isNotBlank() } ?: "文件夹没有保存，请重试"
            throw failure
        } finally {
            busy = ""
        }
    }

    val folders = data?.folders.orEmpty()
    val auto = data?.auto.orEmpty()
    val denied = MvFolderWords.unreadable(auto, "denied", packaged)
    Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp)) {
        SettingAccordionCard(
            title = "MV 文件夹",
            says = "和歌放在一起的不用加",
            icon = {
                SvgPathIcon(
                    pathData = "M4 6.5h16v11H4zM10.4 9.6v4.8l4-2.4z",
                    tint = palette.ink2,
                    size = DesignTokens.Layout.chipRadiusDp,
                )
            },
            expanded = expanded,
            onToggle = onToggle,
            light = when {
                folders.any { it.error == "missing" || it.error == "denied" } -> SettingLight.Warn
                folders.isNotEmpty() -> SettingLight.Ok
                else -> SettingLight.Off
            },
            stateLabel = if (folders.isEmpty()) null else "${folders.size} 个",
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp)) {
                MvFolderWords.unreadable(auto, "missing", packaged).let { if (it.isNotEmpty()) CardHint(it) }
                for (folder in folders) {
                    val name = MvFolderWords.last(folder.dir)
                    val bad = folder.error.isNotEmpty() && folder.error != "covered"
                    FolderLine(name, folder.dir, MvFolderWords.status(folder, auto, data?.scanning == true && scanError == null), quiet = !bad) {
                        if (folder.deploy) Text("安装时指定", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                        else SubActionPill(
                            if (busy == folder.dir) "正在移除…" else "移除",
                            modifier = Modifier.semantics { contentDescription = "移除 $name" },
                            enabled = editable,
                        ) {
                            actionScope.launch {
                                try {
                                    save(folder.dir, add = false)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    error = failure.message?.takeIf { it.isNotBlank() } ?: "文件夹没有移除，请重试"
                                }
                            }
                        }
                    }
                }
                SubActionPill("添加文件夹", enabled = editable) {
                    note = ""
                    adding = true
                }
                MvFolderWords.deploy(folders, packaged).let { if (it.isNotEmpty()) CardHint(it) }
                if (note.isNotEmpty()) CardHint(note)
                scanError?.let { CardHint(it, bad = true) }
                if (error.isNotEmpty()) {
                    if (fresh) CardHint(error, bad = true)
                    else CardHint("$error  点这里重新读取", bad = true, modifier = Modifier.clickable { retry++ })
                }
            }
        }
        // 没有读取权限时不用展开也看得到
        if (denied.isNotEmpty()) CardHint(denied)
    }
    if (adding) UpdateDialog("添加 MV 文件夹", { adding = false }) {
        FolderPicker(
            packaged,
            ::request,
            addEnabled = fresh,
            add = { dir ->
                // 先在设置页的子协程内接住异常，交给弹窗显示，避免取消整页作用域。
                actionScope.async { runCatching { save(dir, add = true) } }.await().getOrThrow()
                JSONObject()
            },
        ) { adding = false }
    }
}

// ---- 点歌格式

private val voiceKinds = mapOf(
    "mp3" to ("MP3" to "每台音箱都能直接播放"),
    "lossless" to ("无损" to "不超过 16 bit / 48 kHz 的 FLAC、WAV、ALAC"),
    "aac_ogg" to ("AAC/OGG" to "M4A、AAC、OGG 压缩格式"),
    "hires" to ("Hi-Res" to "超过 16 bit / 48 kHz 的高解析度无损"),
)
private val voiceModes = listOf(
    Triple("mp3", "MP3", "默认，每台音箱都能放（MP3 → 无损 → AAC/OGG → Hi-Res）。"),
    Triple("lossless", "无损", "优先无损，顺序为：无损 → Hi-Res → MP3 → AAC/OGG。无损指不超过 16 bit / 48 kHz 的 FLAC、WAV、ALAC。"),
    Triple("custom", "自己排", "按你排的顺序挑选文件。仍会优先匹配正确的歌名、歌手、版本和已收藏的录音。"),
)

internal fun voiceFormatState(prefs: JSONObject?): String? = prefs?.let { p -> voiceModes.firstOrNull { it.first == p.optString("mode") }?.second }

/** 同一首歌有几种格式时，语音点歌先放哪种。同网页 `VoiceFormat.tsx`。 */
@Composable
internal fun VoiceFormatTab(app: TrackFerryApp?, prefs: JSONObject?, readError: String, onPrefs: (JSONObject) -> Unit) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    fun save(mode: String, order: List<String>?) {
        val before = prefs ?: return
        if (busy) return
        busy = true
        error = ""
        val body = JSONObject().put("mode", mode)
        if (order != null) body.put("order", JSONArray(order))
        // 先照新的显示，没存上再退回
        onPrefs(JSONObject(before.toString()).put("mode", mode).also { if (order != null) it.put("order", JSONArray(order)) })
        scope.launch {
            if (AdminApiHelper.isLive(app)) AdminApiHelper.requestJson(app, "PUT", "/api/voice-format", body)
                .onSuccess(onPrefs)
                .onFailure {
                    onPrefs(before)
                    error = it.message ?: "没有保存，请重试"
                }
            busy = false
        }
    }

    SettingAccordionCard(
        title = "点歌格式",
        says = "对音箱说话点歌和 AI 点歌时，同一首歌有几种格式先放哪种",
        icon = { SettingNotesIcon(tint = palette.ink2) },
        expanded = true,
        onToggle = {},
        stateLabel = voiceFormatState(prefs),
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xlDp)) {
            if (prefs != null) {
                val mode = voiceModes.firstOrNull { it.first == prefs.optString("mode") } ?: voiceModes.first()
                SettingSegmentedRow(
                    title = "同一首歌有几种格式时，先放",
                    subtitle = mode.third,
                    options = voiceModes.map { it.second },
                    selected = mode.second,
                    onSelect = { label -> voiceModes.first { it.second == label }.first.let { if (it != mode.first) save(it, null) } },
                )
                if (mode.first == "custom") {
                    val order = prefs.optJSONArray("order").strings()
                    order.forEachIndexed { i, kind ->
                        val (name, desc) = voiceKinds[kind] ?: (kind to "")
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp),
                        ) {
                            Text("${i + 1}", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                            Column(Modifier.weight(1f)) {
                                Text(name, color = palette.inkBright, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium)
                                Text(desc, color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                            }
                            fun move(by: Int) = save("custom", order.toMutableList().also { it.add(i + by, it.removeAt(i)) })
                            SubMiniOrderButton("↑", enabled = !busy && i > 0, modifier = Modifier.semantics { contentDescription = "上移$name" }) { move(-1) }
                            SubMiniOrderButton("↓", enabled = !busy && i < order.lastIndex, modifier = Modifier.semantics { contentDescription = "下移$name" }) { move(1) }
                        }
                    }
                }
                val speakers = prefs.optJSONArray("mp3_speakers")
                val names = (0 until (speakers?.length() ?: 0)).mapNotNull { speakers?.optJSONObject(it)?.optString("name") }
                if (names.isNotEmpty()) CardHint("以下音箱会转为 MP3 播放，始终优先放现成的 MP3，不受这项影响：${names.joinToString("、")}。")
            }
            if (error.isNotEmpty() || readError.isNotEmpty()) CardHint(error.ifEmpty { readError }, bad = true)
        }
    }
}
