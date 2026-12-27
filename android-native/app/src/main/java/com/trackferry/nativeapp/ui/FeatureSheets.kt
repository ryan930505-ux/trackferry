package com.trackferry.nativeapp.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.trackferry.nativeapp.design.spec
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.GlassBottomSheet
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.network.AdminApiHelper
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

private val NON_MUSIC_QUICK_CHIPS = listOf("米小圈", "小猪佩奇", "凯叔", "汪汪队", "宝宝巴士")

private fun urlEncodeUtf8(s: String): String = URLEncoder.encode(s, "UTF-8")

private fun formatDurationLabel(ms: Long): String {
    if (ms <= 0L) return ""
    val sec = ms / 1000L
    return String.format(Locale.US, "%d:%02d", sec / 60L, sec % 60L)
}

internal fun customNonMusicWords(root: JSONObject): List<String>? {
    val words = root.optJSONArray("custom") ?: return null
    return List(words.length()) { words.optString(it) }
}

internal fun canMutateNonMusicWords(loaded: Boolean, saving: Boolean): Boolean = loaded && !saving

@Composable
internal fun TokenTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    enabled: Boolean = true,
) = TokenFieldBox(value.isEmpty(), placeholder, singleLine, modifier) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        textStyle = TextStyle(color = LocalPalette.current.ink, fontSize = DesignTokens.TypeSize.caption),
        cursorBrush = SolidColor(LocalPalette.current.stone),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 要在光标处插入文字时用这个。 */
@Composable
internal fun TokenTextField(
    value: androidx.compose.ui.text.input.TextFieldValue,
    onValueChange: (androidx.compose.ui.text.input.TextFieldValue) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    enabled: Boolean = true,
) = TokenFieldBox(value.text.isEmpty(), placeholder, singleLine, modifier) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        textStyle = TextStyle(color = LocalPalette.current.ink, fontSize = DesignTokens.TypeSize.caption),
        cursorBrush = SolidColor(LocalPalette.current.stone),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun TokenFieldBox(empty: Boolean, placeholder: String, singleLine: Boolean, modifier: Modifier, field: @Composable () -> Unit) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(palette.ink.copy(alpha = 0.06f))
            .border(DesignTokens.Layout.hairlineDp, palette.line, shape)
            .padding(
                horizontal = DesignTokens.Layout.dockBottomMarginDp,
                vertical = DesignTokens.Layout.trackCoverRadiusDp,
            ),
    ) {
        if (empty) {
            Text(
                text = placeholder,
                color = palette.ink3,
                fontSize = DesignTokens.TypeSize.caption,
                maxLines = if (singleLine) 1 else 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        field()
    }
}

/**
 * #84 自定义非音乐放行关键词白名单（嵌入设置页「语音与点歌」多页签主卡）。
 * 独立 Composable，不增加外层 SettingsSubPage 的局部状态数量。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NonMusicWordsSettingsTab(app: TrackFerryApp?, onCount: (Int) -> Unit = {}) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    val isLive = AdminApiHelper.rememberIsLive(app)
    var customWords by remember { mutableStateOf<List<String>>(emptyList()) }
    var builtinWords by remember { mutableStateOf<List<String>>(emptyList()) }
    var maxWords by remember { mutableStateOf(200) }
    var loaded by remember(app, isLive) { mutableStateOf(!isLive) }
    var loading by remember(app, isLive) { mutableStateOf(isLive) }
    var loadError by remember(app, isLive) { mutableStateOf("") }
    var reloadTick by remember(app, isLive) { mutableStateOf(0) }
    var draft by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var statusTip by remember { mutableStateOf("") }
    var errorTip by remember { mutableStateOf("") }
    var showBuiltin by remember { mutableStateOf(false) }
    var tryQuery by remember { mutableStateOf("") }
    var tryVerdict by remember { mutableStateOf("") }

    LaunchedEffect(app, isLive, reloadTick) {
        if (!isLive) {
            loaded = true
            loading = false
            loadError = ""
            return@LaunchedEffect
        }
        loading = true
        loadError = ""
        AdminApiHelper.requestJson(app, "GET", "/api/intent/non-music")
            .onSuccess { root ->
                customWords = customNonMusicWords(root) ?: run {
                    loaded = false
                    loadError = "读取放行词失败"
                    return@onSuccess
                }
                builtinWords = buildList {
                    val arr = root.optJSONArray("builtin")
                    if (arr != null) for (i in 0 until arr.length()) add(arr.optString(i))
                }
                maxWords = root.optInt("max", 200)
                loaded = true
                loadError = ""
            }
            .onFailure { err ->
                loaded = false
                loadError = err.message ?: "读取放行词失败"
            }
        loading = false
    }

    LaunchedEffect(loaded, customWords) { if (loaded) onCount(customWords.size) }

    val canEdit = canMutateNonMusicWords(loaded = loaded, saving = saving)

    fun persist(next: List<String>, okMsg: (Int) -> String, clearDraftOnSuccess: Boolean = false) {
        if (!canMutateNonMusicWords(loaded = loaded, saving = saving)) return
        scope.launch {
            saving = true
            errorTip = ""
            statusTip = ""
            val beforeCount = customWords.size
            val body = JSONObject().put("words", JSONArray(next))
            AdminApiHelper.requestJson(app, "PUT", "/api/intent/non-music", body)
                .onSuccess { root ->
                    val saved = customNonMusicWords(root) ?: run {
                        errorTip = "无法确认保存结果，请重新读取放行词"
                        return@onSuccess
                    }
                    customWords = saved
                    if (clearDraftOnSuccess) draft = ""
                    statusTip = okMsg((saved.size - beforeCount).coerceAtLeast(0))
                }
                .onFailure { err -> errorTip = err.message ?: "保存失败" }
            saving = false
        }
    }

    fun addRaw(raw: String, fromDraft: Boolean = false) {
        if (!canMutateNonMusicWords(loaded = loaded, saving = saving)) return
        val parts = raw.split(Regex("[\\n,，、;；]+")).map { it.trim() }.filter { it.isNotBlank() }
        if (parts.isEmpty()) return
        val tooLong = parts.filter { it.codePointCount(0, it.length) > 32 }
        if (tooLong.isNotEmpty()) {
            errorTip = "单个词条不能超过 32 个字：${tooLong.first().take(16)}…"
            return
        }
        val builtinSet = builtinWords.map { it.lowercase(Locale.ROOT) }.toSet()
        val merged = customWords.toMutableList()
        var added = 0
        for (w in parts) {
            val k = w.lowercase(Locale.ROOT)
            if (k in builtinSet || merged.any { it.lowercase(Locale.ROOT) == k }) continue
            merged.add(w)
            added++
        }
        if (added > 0) {
            persist(
                next = merged,
                okMsg = { actual -> if (actual > 0) "已新增 $actual 个放行词，立即生效" else "放行词列表已保存" },
                clearDraftOnSuccess = fromDraft,
            )
        } else {
            if (fromDraft) draft = ""
            statusTip = "已在内置或自定义放行列表中"
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp)) {
        Text(
            text = "命中关键词后直接放行给小爱原生处理，省去无效搜歌，也避免儿童故事 IP 被同名杂牌音频误接管；但明确说出「歌单 / 专辑 / 文件夹」时仍优先匹配曲库列表。",
            color = palette.ink3,
            fontSize = DesignTokens.TypeSize.caption,
        )
        if (!loaded) {
            if (loading) {
                Text(
                    text = "正在读取放行词…",
                    color = palette.ink3,
                    fontSize = DesignTokens.TypeSize.caption,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = loadError.ifBlank { "读取放行词失败，请重试后再编辑" },
                        color = palette.bad,
                        fontSize = DesignTokens.TypeSize.micro,
                        modifier = Modifier.weight(1f),
                    )
                    PwaButton(
                        text = "重试",
                        kind = PwaBtnKind.Default,
                        small = true,
                        onClick = { reloadTick++ },
                    )
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TokenTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = "逗号/顿号分隔批量添加，如：米小圈、小猪佩奇",
                enabled = canEdit,
                modifier = Modifier.weight(1f),
            )
            PwaButton(
                text = if (saving) "保存中" else "添加",
                kind = PwaBtnKind.Primary,
                small = true,
                enabled = canEdit && draft.isNotBlank(),
                onClick = { addRaw(draft, fromDraft = true) },
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
        ) {
            NON_MUSIC_QUICK_CHIPS.forEach { w ->
                val exists = customWords.any { it.equals(w, ignoreCase = true) } ||
                    builtinWords.any { it.equals(w, ignoreCase = true) }
                PwaButton(
                    text = if (exists) "✓ $w" else "+ $w",
                    kind = PwaBtnKind.Quiet,
                    small = true,
                    enabled = canEdit && !exists,
                    onClick = { addRaw(w) },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "自定义放行词（${customWords.size} / $maxWords）",
                color = palette.ink2,
                fontSize = DesignTokens.TypeSize.caption,
            )
            if (customWords.isNotEmpty() && loaded) {
                Text(
                    text = "清空",
                    color = palette.stone,
                    fontSize = DesignTokens.TypeSize.caption,
                    modifier = Modifier.clickable(enabled = canEdit) { persist(emptyList(), { "已清空自定义放行词" }) },
                )
            }
        }
        if (customWords.isEmpty()) {
            Text(
                text = if (!loaded) "未读取到放行词列表，加载成功后可查看与编辑。" else "暂未添加自定义词。比如小朋友常喊「播放米小圈上学记」，把「米小圈」加进来即可放行。",
                color = palette.ink3,
                fontSize = DesignTokens.TypeSize.micro,
            )
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
            ) {
                customWords.forEach { w ->
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(palette.ink.copy(alpha = 0.08f))
                            .border(DesignTokens.Layout.hairlineDp, palette.line, CircleShape)
                            .clickable(enabled = canEdit) {
                                persist(customWords.filterNot { it == w }, { "已移出「$w」" })
                            }
                            .padding(
                                horizontal = DesignTokens.Layout.dockBottomMarginDp,
                                vertical = DesignTokens.Layout.dockCapsulePaddingDp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
                    ) {
                        Text(w, color = palette.ink, fontSize = DesignTokens.TypeSize.caption)
                        Text("×", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                    }
                }
            }
        }
        if (errorTip.isNotBlank()) {
            Text(errorTip, color = palette.bad, fontSize = DesignTokens.TypeSize.micro)
        }
        if (statusTip.isNotBlank()) {
            Text(statusTip, color = palette.ok, fontSize = DesignTokens.TypeSize.micro)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TokenTextField(
                value = tryQuery,
                onValueChange = { tryQuery = it },
                placeholder = "试一句验证，如：播放米小圈上学记",
                modifier = Modifier.weight(1f),
            )
            PwaButton(
                text = "试一句",
                kind = PwaBtnKind.Quiet,
                small = true,
                enabled = tryQuery.isNotBlank(),
                onClick = {
                    val q = tryQuery.trim()
                    scope.launch {
                        AdminApiHelper.requestJson(app, "POST", "/api/intent", JSONObject().put("text", q))
                            .onSuccess { r ->
                                val why = r.optString("why")
                                val word = r.optString("word")
                                tryVerdict = when (why) {
                                    "not_music" -> "已放行给小爱：命中「${word.ifBlank { "非音乐" }}」"
                                    "no_verb" -> "未触发点歌，交给小爱"
                                    else -> "会被接管（${r.optString("title").ifBlank { r.optString("artist").ifBlank { why } }}）"
                                }
                            }
                    }
                },
            )
        }
        if (tryVerdict.isNotBlank()) {
            Text(
                text = tryVerdict,
                color = if (tryVerdict.startsWith("已放行")) palette.ok else palette.ink2,
                fontSize = DesignTokens.TypeSize.micro,
            )
        }
        if (builtinWords.isNotEmpty()) {
            Text(
                text = if (showBuiltin) "收起内置放行词" else "查看 ${builtinWords.size} 个内置放行词",
                color = palette.stone,
                fontSize = DesignTokens.TypeSize.micro,
                modifier = Modifier.clickable { showBuiltin = !showBuiltin },
            )
            if (showBuiltin) {
                Text(
                    text = builtinWords.joinToString(" · "),
                    color = palette.ink3,
                    fontSize = DesignTokens.TypeSize.micro,
                )
            }
        }
    }
}

private data class NativeLyricCandidate(
    val id: String,
    val origin: String,
    val source: String,
    val originPlatform: String,
    val sourceLabel: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val format: String,
    val formatLabel: String,
    val lineCount: Int,
    val preview: String,
    val lyrics: String,
    val selected: Boolean,
)

/**
 * 歌词多候选来源选择器（与 Web LyricsPickerSheet 1:1 对齐）：
 * 展示内置歌词与各在线平台的多条匹配、来源、格式类型、行数与正文预览，支持自定义重搜与恢复自动选择。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LyricsPickerDialog(
    app: TrackFerryApp?,
    track: Track,
    onApplied: (com.trackferry.nativeapp.network.LyricsPayload) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    val numericId = track.id.toLongOrNull()
    val onlineKey = if (numericId == null) track.id.removePrefix("online:") else null

    var loading by remember { mutableStateOf(true) }
    var savingId by remember { mutableStateOf("") }
    var expandedId by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("${track.title} ${track.artist}".trim()) }
    var selectedId by remember { mutableStateOf("auto") }
    var filter by remember { mutableStateOf("all") }
    var candidates by remember { mutableStateOf<List<NativeLyricCandidate>>(emptyList()) }
    var search by remember { mutableStateOf<Job?>(null) }
    val shortTitle = track.title.trim()

    fun fetchCandidates(customQuery: String? = null) {
        search?.cancel()
        search = scope.launch {
            loading = true
            errorMsg = ""
            val qParam = customQuery?.trim().orEmpty()
            val path = if (numericId != null) {
                "/api/client/v1/tracks/$numericId/lyrics/candidates" +
                    if (qParam.isNotBlank()) "?q=${urlEncodeUtf8(qParam)}" else ""
            } else {
                val base = "/api/client/v1/online/lyrics/candidates?key=${urlEncodeUtf8(onlineKey.orEmpty())}"
                if (qParam.isNotBlank()) "$base&q=${urlEncodeUtf8(qParam)}" else base
            }
            AdminApiHelper.requestJson(app, "GET", path)
                .onSuccess { root ->
                    if (customQuery == null) {
                        val srvQ = root.optString("query")
                        if (srvQ.isNotBlank()) query = srvQ
                    }
                    selectedId = root.optString("selected", selectedId).ifBlank { "auto" }
                    val arr = root.optJSONArray("candidates")
                    candidates = buildList {
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val o = arr.optJSONObject(i) ?: continue
                                add(
                                    NativeLyricCandidate(
                                        id = o.optString("id"),
                                        origin = o.optString("origin"),
                                        source = o.optString("source"),
                                        originPlatform = o.optString("origin_platform"),
                                        sourceLabel = o.optString("source_label"),
                                        title = o.optString("title"),
                                        artist = o.optString("artist"),
                                        album = o.optString("album"),
                                        durationMs = o.optLong("duration_ms"),
                                        format = o.optString("format"),
                                        formatLabel = o.optString("format_label"),
                                        lineCount = o.optInt("line_count"),
                                        preview = o.optString("preview"),
                                        lyrics = o.optString("lyrics"),
                                        selected = o.optBoolean("selected"),
                                    ),
                                )
                            }
                        }
                    }
                }
                .onFailure { err ->
                    candidates = emptyList()
                    errorMsg = err.message ?: "候选歌词加载失败"
                }
            loading = false
        }
    }

    LaunchedEffect(track.id) { fetchCandidates(null) }

    // 点了就存到底，弹窗关掉也不取消；结果落到打开弹窗时的这首歌。
    fun save(id: String, failed: String, request: suspend () -> Result<com.trackferry.nativeapp.network.LyricsPayload>) {
        savingId = id
        errorMsg = ""
        scope.launch(NonCancellable, CoroutineStart.UNDISPATCHED) {
            request().onSuccess {
                onApplied(it)
                if (scope.isActive) onDismiss()
            }.onFailure { err ->
                val message = err.message ?: failed
                if (scope.isActive) errorMsg = message
                else app?.playbackStore?.setErrorMessage("《${track.title}》$failed：$message")
            }
            savingId = ""
        }
    }

    val builtinCount = candidates.count { it.origin == "builtin" }
    val onlineCount = candidates.count { it.origin != "builtin" }
    val shown = when (filter) {
        "builtin" -> candidates.filter { it.origin == "builtin" }
        "online" -> candidates.filter { it.origin != "builtin" }
        else -> candidates
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        GlassBottomSheet(
            visible = true,
            title = "歌词来源",
            subtitle = "${track.title} · ${track.artist}",
            onDismiss = onDismiss,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TokenTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = "输入歌名或歌手重新匹配…",
                        modifier = Modifier.weight(1f),
                    )
                    if (query.isNotEmpty()) PwaButton("清空", kind = PwaBtnKind.Quiet, small = true, onClick = { query = "" })
                    PwaButton(
                        text = if (loading) "搜索中" else "搜索",
                        kind = PwaBtnKind.Quiet,
                        small = true,
                        enabled = !loading && query.isNotBlank(),
                        onClick = { fetchCandidates(query) },
                    )
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf(
                        "all" to "全部 ${candidates.size}",
                        "builtin" to "内置 $builtinCount",
                        "online" to "网络 $onlineCount",
                    ).forEach { (k, label) ->
                        PwaButton(
                            text = label,
                            kind = if (filter == k) PwaBtnKind.Primary else PwaBtnKind.Quiet,
                            small = true,
                            onClick = { filter = k },
                        )
                    }
                    if (shortTitle.isNotBlank() && query.trim() != shortTitle && !loading) {
                        PwaButton(
                            text = "仅搜「$shortTitle」",
                            kind = PwaBtnKind.Quiet,
                            small = true,
                            onClick = {
                                query = shortTitle
                                fetchCandidates(shortTitle)
                            },
                        )
                    }
                }

                if (errorMsg.isNotBlank()) {
                    Text(errorMsg, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
                }

                if (loading) {
                    Text("正在检索内置与在线歌词候选…", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                } else if (shown.isEmpty()) {
                    if (errorMsg.isBlank()) Text(
                        text = if (filter == "builtin") "这首歌暂无内置歌词，可切到「网络」选用在线匹配。" else "没有找到匹配歌词，试试换个关键词重搜。",
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.caption,
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = DesignTokens.Layout.space7xlDp * 5)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        shown.forEach { c ->
                            val isSel = c.selected || c.id == selectedId
                            val isExp = expandedId == c.id
                            val cardShape = RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp)
                            val applyCandidate: () -> Unit = {
                                save(c.id, "切换歌词失败") {
                                    val result = if (numericId != null) {
                                        val body = JSONObject()
                                            .put("mode", if (c.origin == "builtin") "builtin" else "online")
                                            .put("candidate_id", c.id)
                                            .put("source", c.source)
                                            .put("source_label", c.sourceLabel)
                                            .put("lyrics", c.lyrics)
                                        AdminApiHelper.requestJson(app, "PUT", "/api/client/v1/tracks/$numericId/lyrics/choice", body)
                                    } else {
                                        val body = JSONObject()
                                            .put("key", onlineKey.orEmpty())
                                            .put("source", c.source)
                                            .put("lyrics", c.lyrics)
                                        AdminApiHelper.requestJson(app, "PUT", "/api/client/v1/online/lyrics/choice", body)
                                    }
                                    result.map { res ->
                                        com.trackferry.nativeapp.network.LyricsPayload(
                                            lrc = res.optString("lyrics", c.lyrics), from = res.optString("from", c.source),
                                            choice = res.optString("choice", c.id), origin = res.optString("origin", c.origin),
                                        )
                                    }
                                }
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(cardShape)
                                    .background(if (isSel) palette.stone.copy(alpha = 0.10f) else palette.ink.copy(alpha = 0.03f))
                                    .clickable(enabled = savingId.isBlank()) { applyCandidate() }
                                    .padding(DesignTokens.Layout.dockBottomMarginDp),
                                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val titleLine = listOfNotNull(
                                        c.title.takeIf { it.isNotBlank() },
                                        c.artist.takeIf { it.isNotBlank() },
                                    ).joinToString(" — ").ifBlank { c.sourceLabel }
                                    Text(
                                        text = titleLine,
                                        color = palette.inkBright,
                                        fontSize = DesignTokens.TypeSize.caption,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    val durText = formatDurationLabel(c.durationMs)
                                    Text(
                                        text = if (isSel) "✓ 当前" else durText,
                                        color = if (isSel) palette.stone else palette.ink3,
                                        fontSize = DesignTokens.TypeSize.micro,
                                    )
                                }
                                val subLine = listOfNotNull(
                                    c.sourceLabel,
                                    c.formatLabel,
                                    "${c.lineCount} 行",
                                    c.album.takeIf { it.isNotBlank() },
                                ).joinToString(" · ")
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SourceBadgeIcon(
                                        source = if (c.source == "local") "library" else c.source,
                                        origin = c.originPlatform.ifBlank { null },
                                        size = DesignTokens.Layout.dockBottomMarginDp,
                                    )
                                    Text(
                                        text = subLine,
                                        color = palette.ink2,
                                        fontSize = DesignTokens.TypeSize.micro,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (c.preview.isNotBlank() && !isExp) {
                                    Text(
                                        text = if (savingId == c.id) "正在应用这份歌词…" else c.preview,
                                        color = palette.ink3,
                                        fontSize = DesignTokens.TypeSize.micro,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp, Alignment.End),
                                ) {
                                    Text(
                                        text = if (isExp) "收起预览" else "预览全文",
                                        color = palette.ink3,
                                        fontSize = DesignTokens.TypeSize.micro,
                                        modifier = Modifier.clickable { expandedId = if (isExp) "" else c.id },
                                    )
                                    if (!isSel) {
                                        Text(
                                            text = if (savingId == c.id) "应用中…" else "采用",
                                            color = palette.stone,
                                            fontSize = DesignTokens.TypeSize.micro,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.clickable(enabled = savingId.isBlank()) { applyCandidate() },
                                        )
                                    }
                                }
                                if (isExp) {
                                    val cleanBody = remember(c.lyrics) {
                                        c.lyrics
                                            .replace("\r\n", "\n")
                                            .lines()
                                            .map { it.replace(Regex("\\[\\d{1,2}:\\d{2}(?:[.:]\\d{1,3})?\\]"), "").trim() }
                                            .filter { it.isNotBlank() && !it.startsWith("[") }
                                            .take(40)
                                            .joinToString("\n")
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = DesignTokens.Layout.space7xlDp * 2)
                                            .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                                            .background(palette.ink.copy(alpha = 0.05f))
                                            .verticalScroll(rememberScrollState())
                                            .padding(DesignTokens.Layout.trackCoverRadiusDp),
                                    ) {
                                        Text(
                                            text = cleanBody,
                                            color = palette.ink2,
                                            fontSize = DesignTokens.TypeSize.micro,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                val manual = numericId != null && selectedId.isNotBlank() && selectedId != "auto"
                Text(if (manual) "当前为手动指定歌词" else "当前为自动匹配模式", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                if (manual && numericId != null) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PwaButton(
                            text = if (savingId == "auto") "恢复中…" else "恢复自动匹配",
                            kind = PwaBtnKind.Quiet,
                            small = true,
                            enabled = savingId.isBlank(),
                            onClick = {
                                save("auto", "恢复自动匹配失败") {
                                    AdminApiHelper.requestJson(
                                        app,
                                        "PUT",
                                        "/api/client/v1/tracks/$numericId/lyrics/choice",
                                        JSONObject().put("mode", "auto"),
                                    ).mapCatching { com.trackferry.nativeapp.network.ClientApiService.parseLyricsJson(it.toString()) }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 写到系统刚建好的文件里。没写完就删掉它，不给用户留下打不开的备份。 */
internal fun savePlaylistArchive(resolver: android.content.ContentResolver, uri: android.net.Uri, source: () -> java.io.InputStream) {
    var opened = false
    try {
        source().use { input ->
            (resolver.openOutputStream(uri, "wt") ?: error("打不开这个位置")).use { output ->
                opened = true
                input.copyTo(output)
            }
        }
    } catch (failure: Exception) {
        // 还没动笔时，用户可能选的是一份原有的文件，只有空文件才删
        val ours = opened || runCatching { resolver.openFileDescriptor(uri, "r")?.use { it.statSize == 0L } }.getOrNull() == true
        val gone = !ours || runCatching { android.provider.DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false)
        val reason = failure.message?.let { "：$it" }.orEmpty()
        throw IllegalStateException("歌单备份没有保存成功$reason" + if (gone) "" else "。留下的文件不完整，请手动删除", failure)
    }
}

@Composable
internal fun PlaylistToolsDialog(app: TrackFerryApp?, canExport: Boolean, onImport: () -> Unit, onDismiss: () -> Unit) {
    val session = LocalListSession.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var archive by remember { mutableStateOf<java.io.File?>(null) }
    DisposableEffect(session) { onDispose { archive?.delete(); archive = null } }
    fun finish() {
        archive?.delete()
        archive = null
        busy = false
    }
    val shown = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) { onDispose { shown[0] = false } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val file = archive
        if (uri == null || app == null) finish() else app.writeScope.launch {
            val result = playbackResult {
                withContext(Dispatchers.IO) {
                    savePlaylistArchive(context.contentResolver, uri) {
                        session?.checkCurrent()
                        file?.inputStream() ?: error("备份已经失效，请重新导出")
                    }
                }
            }
            finish()
            result.onSuccess { if (shown[0]) onDismiss() }.onFailure {
                val message = it.message ?: "保存歌单失败"
                if (shown[0]) error = message else if (session?.current() == true) app.playbackStore.setErrorMessage(message)
            }
        }
    }
    UpdateDialog("歌单工具", onDismiss = { if (!busy) onDismiss() }) {
        PlaylistToolRow(TfIcon.AddToPlaylist, "导入歌单", "支持 M3U8、TrackFerry JSON、CSV 或粘贴文本", !busy, onImport)
        if (canExport && session != null && app != null) {
            PlaylistToolRow(TfIcon.Download, if (busy) "正在导出…" else "导出全部歌单（ZIP）", "打包所有自建歌单与收藏，自动脱敏备份", !busy) {
                if (busy || !session.current()) return@PlaylistToolRow
                busy = true
                error = null
                scope.launch {
                    playbackResult {
                        // 服务端先成功返回 ZIP，再打开系统保存框，失败时不在用户目录留下空文件。
                        val file = java.io.File.createTempFile("playlist-", ".zip", app.cacheDir)
                        archive = file
                        session.downloadPlaylistZip(file)
                        session.checkCurrent()
                        val stamp = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
                        save.launch("trackferry-playlists-$stamp.zip")
                    }.onFailure { finish(); error = it.message ?: "导出歌单失败" }
                }
            }
        }
        error?.let { Text(it, color = LocalPalette.current.bad, fontSize = DesignTokens.TypeSize.caption) }
    }
}

@Composable
private fun PlaylistToolRow(icon: TfIcon, title: String, detail: String, enabled: Boolean, click: () -> Unit) {
    val palette = LocalPalette.current
    SheetOptionRow(onClick = click.takeIf { enabled }, modifier = Modifier.spec("lists.tool")) {
        TfVectorIcon(icon, palette.ink2, size = DesignTokens.Layout.chipRadiusDp)
        Column(Modifier.weight(1f).padding(horizontal = DesignTokens.Layout.spaceXlDp),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXsDp)) {
            Text(title, color = palette.ink, fontWeight = FontWeight.SemiBold, fontSize = DesignTokens.TypeSize.body)
            Text(detail, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
        }
        TfVectorIcon(TfIcon.ChevronRight, palette.ink3, size = DesignTokens.Layout.gutterDp)
    }
}

/**
 * 单个歌单的脱敏导出弹窗（支持 M3U8 通用歌单 / TrackFerry JSON 无损备份，调起系统分享或保存）。
 */
@Composable
internal fun PlaylistExportDialog(
    app: TrackFerryApp?,
    guid: String,
    name: String,
    onDismiss: () -> Unit,
) {
    val palette = LocalPalette.current
    var busyFmt by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf("") }
    val save = rememberDocumentSave("application/octet-stream") { result ->
        busyFmt = ""
        result?.onSuccess { onDismiss() }?.onFailure { errorMsg = it.message ?: "导出失败" }
    }
    fun doExport(format: String) {
        busyFmt = format
        errorMsg = ""
        save("$name.$format") {
            val path = "/api/client/v1/playlists/${urlEncodeUtf8(guid)}/export?format=$format"
            AdminApiHelper.requestBytes(app, "GET", path).getOrThrow()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        GlassBottomSheet(
            visible = true,
            title = "导出「$name」",
            onDismiss = onDismiss,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp)) {
                PlaylistToolRow(TfIcon.Queue, if (busyFmt == "m3u8") "正在生成 M3U8…" else "M3U8 通用歌单",
                    "标准 #EXTINF 歌手与歌名 + 相对路径，通用兼容 Navidrome、Emby、Jellyfin、foobar2000", busyFmt.isBlank()) { doExport("m3u8") }
                PlaylistToolRow(TfIcon.Download, if (busyFmt == "json") "正在生成 JSON…" else "TrackFerry 无损备份",
                    "含完整曲单元数据与公开在线标识，适合跨机迁库、版本管理与无损恢复", busyFmt.isBlank()) { doExport("json") }
                Text("严格脱敏：不包含服务器内网地址、登录凭据或网盘签名直链", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                if (errorMsg.isNotBlank()) {
                    Text(errorMsg, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
                }
            }
        }
    }
}

@Composable
internal fun rememberDocumentSave(
    mime: String,
    finish: (Result<Unit>?) -> Unit,
): (String, suspend () -> ByteArray) -> Unit {
    val context = LocalContext.current
    val session = LocalListSession.current
    val app = context.applicationContext as? TrackFerryApp
    val scope = app?.writeScope ?: rememberCoroutineScope()
    val open = remember(session) { booleanArrayOf(true) }
    DisposableEffect(session) { onDispose { open[0] = false } }
    var read by remember(session) { mutableStateOf<(suspend () -> ByteArray)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
        val pending = read ?: return@rememberLauncherForActivityResult
        read = null
        if (uri == null) finish(null) else scope.launch {
            val result = playbackResult {
                withContext(Dispatchers.IO) {
                    session?.checkCurrent()
                    val bytes = pending()
                    session?.checkCurrent()
                    savePlaylistArchive(context.contentResolver, uri) { bytes.inputStream() }
                }
            }
            if (session?.current() == false) return@launch
            if (open[0]) finish(result) else result.onSuccess { app?.playbackStore?.showSuccess("文件已保存") }
                .onFailure { app?.playbackStore?.setErrorMessage(it.message ?: "文件保存失败") }
        }
    }
    return { name, block ->
        if (read == null) {
            read = block
            playbackResult { launcher.launch(name.replace('/', '_')) }.onFailure { read = null; finish(Result.failure(it)) }
        }
    }
}

internal fun importMatch(name: String, original: String) = name.trim().ifBlank { original }.equals(original.trim(), true)

private data class NativeImportPreviewItem(
    val index: Int,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val status: String,
    val level: String,
    val trackId: Long,
    val onlineKey: String,
    val format: String,
    val alternatives: List<Pair<Long, String>>,
    val path: String,
)

private data class NativeImportPreviewPlaylist(
    val name: String,
    val isFavorites: Boolean,
    val existingId: String,
    val existingHash: String = "",
    val existingCount: Int?,
    val matchedLibrary: Int,
    val matchedOnline: Int,
    val fallbackName: Int,
    val unmatched: Int,
    val items: List<NativeImportPreviewItem>,
)

/**
 * 通用歌单导入弹窗（支持选择文件或粘贴文本清单 → 四级匹配预检 → 冲突策略 → 原子落库）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaylistImportDialog(
    app: TrackFerryApp?,
    onImported: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val open = LocalLibraryOpen.current
    val session = LocalListSession.current
    var paste by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    var filename by remember { mutableStateOf("") }
    var fileBytes by remember { mutableStateOf(0) }
    val names = remember { mutableStateMapOf<Int, String>() }
    val versions = remember { mutableStateMapOf<String, Long>() }
    var filter by remember { mutableStateOf(0) }
    var target by remember { mutableStateOf<String?>(null) }
    var content by remember { mutableStateOf("") }
    var playlistName by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf("") }
    var readingFile by remember { mutableStateOf(false) }
    var readSeq by remember { mutableStateOf(0) }
    var errorMsg by remember { mutableStateOf("") }
    var detectedFormat by remember { mutableStateOf("") }
    var previewLists by remember { mutableStateOf<List<NativeImportPreviewPlaylist>?>(null) }
    val skippedKeys = remember { mutableStateMapOf<String, Boolean>() }
    var activeListIdx by remember { mutableStateOf(0) }
    var visibleLimit by remember { mutableStateOf(80) }
    var conflict by remember { mutableStateOf("merge") }
    var includeFallback by remember { mutableStateOf(true) }
    var doneSummary by remember { mutableStateOf("") }

    val maxImportBytes = 8 * 1024 * 1024
    val maxPlaylistItems = 2000

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val seq = ++readSeq
        readingFile = true
        errorMsg = ""
        filename = ""
        content = ""
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val pickedName = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "playlist.txt"
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: error("无法打开所选文件")
                    stream.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > maxImportBytes) {
                                error("歌单文件超过 8 MB 上限，请拆分后再导入")
                            }
                            out.write(buf, 0, n)
                        }
                        Triple(pickedName, total, out.toString(Charsets.UTF_8.name()))
                    }
                }
            }
            if (seq != readSeq) return@launch
            readingFile = false
            result.onSuccess { (pickedName, total, text) ->
                fileBytes = total
                filename = pickedName
                content = text
                errorMsg = ""
            }.onFailure { err ->
                errorMsg = err.message ?: "读取文件失败"
            }
        }
    }

    fun isItemSkipped(pi: Int, it: NativeImportPreviewItem): Boolean =
        skippedKeys["$pi:${it.index}"] ?: (it.status == "unmatched")
    fun finalName(pi: Int, pl: NativeImportPreviewPlaylist) = names[pi]?.trim().orEmpty().ifBlank { pl.name }
    fun unchanged(pi: Int, pl: NativeImportPreviewPlaylist) = importMatch(finalName(pi, pl), pl.name)
    fun hasConflict(pls: List<NativeImportPreviewPlaylist>) = pls.withIndex().any { (i, p) ->
        !p.isFavorites && p.existingId.isNotBlank() && unchanged(i, p)
    }
    fun effectiveCount(pi: Int, pl: NativeImportPreviewPlaylist): Int =
        pl.items.count { it ->
            !isItemSkipped(pi, it) &&
                it.status != "unmatched" &&
                (includeFallback || (versions["$pi:${it.index}"] ?: it.trackId) > 0 || it.status != "fallback" && it.onlineKey.isNotBlank())
        }

    fun runPreview() {
        if (readingFile || busy.isNotBlank()) return
        val input = if (paste) pasted else content
        if (input.toByteArray().size > maxImportBytes) {
            errorMsg = "歌单文件超过 8 MB 上限，请拆分后再导入"
            return
        }
        scope.launch {
            busy = "preview"
            errorMsg = ""
            val body = JSONObject()
                .put("filename", filename.takeUnless { paste })
                .put("content", input)
                .put("playlist_name", playlistName.trim())
            playbackResult { checkNotNull(session) { "未连接服务器" }.request("POST", "/api/client/v1/playlists/import/preview", body) }
                .onSuccess { root ->
                    detectedFormat = root.optString("detected_format")
                    val arr = root.optJSONArray("playlists")
                    val parsed = withContext(Dispatchers.Default) { buildList {
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val po = arr.optJSONObject(i) ?: continue
                                val st = po.optJSONObject("stats") ?: JSONObject()
                                val itemsArr = po.optJSONArray("items")
                                val items = buildList {
                                    if (itemsArr != null) {
                                        for (j in 0 until itemsArr.length()) {
                                            val io = itemsArr.optJSONObject(j) ?: continue
                                            add(
                                                NativeImportPreviewItem(
                                                    index = io.optInt("index", j),
                                                    title = io.optString("matched_title").ifBlank { io.optString("raw_title") },
                                                    artist = io.optString("matched_artist").ifBlank { io.optString("raw_artist") },
                                                    album = io.optString("matched_album").ifBlank { io.optString("raw_album") },
                                                    durationMs = io.optLong("duration_ms"),
                                                    status = io.optString("status"),
                                                    level = io.optString("match_level"),
                                                    trackId = io.optLong("track_id"),
                                                    onlineKey = io.optString("online_key"),
                                                    format = io.optString("matched_format"),
                                                    path = io.optString("raw_path"),
                                                    alternatives = buildList {
                                                        val list = io.optJSONArray("alternatives") ?: return@buildList
                                                        for (k in 0 until list.length()) {
                                                            val alt = list.optJSONObject(k) ?: continue
                                                            val info = listOf(alt.optString("format").uppercase(), alt.optString("album")).filter(String::isNotBlank)
                                                            add(alt.optLong("track_id") to "备选：${alt.optString("title")} - ${alt.optString("artist")} (${info.joinToString(" · ")})")
                                                        }
                                                    },
                                                ),
                                            )
                                        }
                                    }
                                }
                                add(
                                    NativeImportPreviewPlaylist(
                                        name = po.optString("name"),
                                        isFavorites = po.optBoolean("is_favorites"),
                                        existingId = po.optString("existing_id"),
                                        existingHash = po.optString("existing_hash"),
                                        existingCount = po.optInt("existing_count").takeIf { po.has("existing_count") },
                                        matchedLibrary = st.optInt("matched_library"),
                                        matchedOnline = st.optInt("matched_online"),
                                        fallbackName = st.optInt("fallback_name"),
                                        unmatched = st.optInt("unmatched"),
                                        items = items,
                                    ),
                                )
                            }
                        }
                    } }
                    names.clear()
                    versions.clear()
                    filter = 0
                    skippedKeys.clear()
                    conflict = "merge"
                    activeListIdx = 0
                    visibleLimit = 80
                    if (parsed.isEmpty()) errorMsg = "没有识别出歌单" else previewLists = parsed
                }
                .onFailure { err -> errorMsg = err.message ?: "解析失败" }
            busy = ""
        }
    }

    fun runCommit() {
        val pls = previewLists ?: return
        if (busy.isNotEmpty()) return
        scope.launch {
            busy = "commit"
            errorMsg = ""
            val body = withContext(Dispatchers.Default) {
                val plArr = JSONArray()
                pls.forEachIndexed { pi, pl ->
                    val itArr = JSONArray()
                    pl.items.forEach { it ->
                        val skip = isItemSkipped(pi, it)
                        val id = versions["$pi:${it.index}"] ?: it.trackId
                        itArr.put(
                            JSONObject()
                                .put("track_id", id.takeIf { it > 0 })
                                .put("online_key", it.onlineKey.takeIf { key -> id <= 0 && key.isNotBlank() })
                                .put("title", it.title)
                                .put("artist", it.artist)
                                .put("album", it.album)
                                .put("duration_ms", it.durationMs)
                                .put("skip", skip),
                        )
                    }
                    plArr.put(
                        JSONObject()
                            .put("name", finalName(pi, pl))
                            .put("is_favorites", pl.isFavorites)
                            .put("expected_id", pl.existingId.takeIf { unchanged(pi, pl) && it.isNotBlank() })
                            .put("expected_hash", pl.existingHash.takeIf { unchanged(pi, pl) && it.isNotBlank() })
                            .put("items", itArr),
                    )
                }
                JSONObject()
                    .put("conflict", if (conflict == "replace" && !hasConflict(pls)) "merge" else conflict)
                    .put("include_fallback", includeFallback)
                    .put("playlists", plArr)
            }
            playbackResult { checkNotNull(session) { "未连接服务器" }.request("POST", "/api/client/v1/playlists/import/commit", body) }
                .onSuccess { res ->
                    val imp = res.optJSONArray("imported")
                    val changed = mutableSetOf<String>()
                    val lines = buildList {
                        if (imp != null) {
                            for (i in 0 until imp.length()) {
                                val o = imp.optJSONObject(i) ?: continue
                                val action = when (o.optString("action")) {
                                    "created" -> "已新建"
                                    "merged" -> "已合并去重"
                                    "replaced" -> "已覆盖替换"
                                    "copied" -> "已建副本"
                                    else -> if (o.optString("id") == "favorites") "已合入收藏" else o.optString("action")
                                }
                                o.optString("id").takeIf { it.isNotBlank() && it != "favorites" }?.let {
                                    changed += it
                                    if (target == null) target = it
                                }
                                val skipped = o.optInt("skipped")
                                add("${o.optString("name")}\n$action · 写入 ${o.optInt("added")} 首" +
                                    (if (skipped > 0) "，跳过 $skipped 首" else "") + o.optString("warning").let { if (it.isBlank()) "" else "\n$it" })
                            }
                        }
                    }
                    doneSummary = lines.joinToString("\n\n").ifBlank { "导入完成" }
                    app?.networkRepository?.invalidatePlaylistTracks(changed)
                    onImported()
                }
                .onFailure { err -> errorMsg = err.message ?: "落库失败" }
            busy = ""
        }
    }

    val dismiss = { if (busy.isEmpty()) onDismiss() }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        GlassBottomSheet(
            visible = true,
            title = if (doneSummary.isNotBlank()) "导入完成" else "导入歌单",
            onDismiss = dismiss,
        ) {
            val scroll = rememberScrollState()
            LaunchedEffect(previewLists != null, doneSummary.isNotBlank()) { scroll.scrollTo(0) }
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp)) {
                if (doneSummary.isBlank()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("① 选择内容", color = if (previewLists == null) palette.stone else palette.ink2)
                    Text("② 预检与确认", color = if (previewLists != null) palette.stone else palette.ink2)
                }
                if (doneSummary.isNotBlank()) {
                    Text(doneSummary, color = palette.ok, fontSize = DesignTokens.TypeSize.body)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PwaButton("关闭", kind = PwaBtnKind.Quiet, onClick = onDismiss)
                        PwaButton("打开歌单", kind = PwaBtnKind.Primary, onClick = {
                            onDismiss()
                            open?.invoke(target?.let { LibraryRoute.PlaylistDetail(it) } ?: LibraryRoute.Favorites)
                        })
                    }
                } else if (previewLists == null) {
                    SegmentedRow(listOf("上传文件", "粘贴清单"), if (paste) "粘贴清单" else "上传文件", busy.isBlank() && !readingFile) {
                        paste = it == "粘贴清单"
                        errorMsg = ""
                    }
                    if (paste) TokenTextField(pasted, { pasted = it }, "每行一首，自动识别多种格式：\n周杰伦 - 晴天\n1. 《后来》 刘若英\nAdele - Hello\n也可直接粘贴 M3U8 / CSV / JSON 原文",
                        Modifier.fillMaxWidth(), singleLine = false, minLines = 7, enabled = busy.isBlank())
                    else PlaylistToolRow(TfIcon.AddToPlaylist, if (readingFile) "正在读取文件…" else filename.ifBlank { "选择歌单文件" },
                        if (filename.isBlank()) "支持 .m3u8 / .m3u / TrackFerry .json / Spotify·Apple Music .csv / .txt，最大 8 MB"
                        else "${maxOf(1, (fileBytes + 512) / 1024)} KB · 点击可更换文件", !readingFile && busy.isBlank()) { filePicker.launch(arrayOf("*/*")) }
                    Text("歌单名称　选填，留空自动识别", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                    TokenTextField(playlistName, { playlistName = it.take(40) }, "例如：通勤精选", Modifier.fillMaxWidth(), enabled = busy.isBlank())
                    if (errorMsg.isNotBlank()) {
                        Text(errorMsg, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp, Alignment.End),
                    ) {
                        PwaButton(text = "取消", kind = PwaBtnKind.Quiet, small = true, enabled = busy.isBlank(), onClick = dismiss)
                        PwaButton(
                            text = if (busy == "preview") "正在四级匹配…" else "解析并预检",
                            kind = PwaBtnKind.Primary,
                            small = true,
                            enabled = busy.isBlank() && !readingFile && (if (paste) pasted else content).isNotBlank(),
                            onClick = { runPreview() },
                        )
                    }
                } else {
                    val pls = previewLists.orEmpty()
                    val safePlIdx = activeListIdx.coerceIn(0, (pls.lastIndex).coerceAtLeast(0))
                    val curPl = pls.getOrNull(safePlIdx)
                    val totalEffective = pls.indices.sumOf { i -> effectiveCount(i, pls[i]) }
                    val replaceBlockReason = if (conflict == "replace") {
                        val seenReplaceNames = mutableSetOf<String>()
                        var reason = ""
                        for (i in pls.indices) {
                            val pl = pls[i]
                            if (pl.isFavorites || !unchanged(i, pl)) continue
                            val cnt = effectiveCount(i, pl)
                            val keyName = pl.name.trim().lowercase(Locale.ROOT)
                            if (pl.existingId.isNotBlank() && cnt == 0) {
                                reason = "「${pl.name}」有效歌曲为 0 首，已阻止覆盖替换以免清空原歌单"
                                break
                            }
                            if (pl.existingId.isNotBlank() && cnt > maxPlaylistItems) {
                                reason = "「${pl.name}」有效歌曲超过 $maxPlaylistItems 首上限，禁止覆盖替换以免截断"
                                break
                            }
                            if (keyName.isNotBlank() && !seenReplaceNames.add(keyName)) {
                                reason = "同批包含重名歌单「${pl.name}」，请改用合并或新建副本"
                                break
                            }
                        }
                        reason
                    } else {
                        ""
                    }

                    val format = mapOf("json" to "TrackFerry JSON", "m3u8" to "M3U8 歌单", "csv" to "CSV 表格", "text" to "文本清单")
                    Text("已识别为 ${format[detectedFormat] ?: detectedFormat}" + (if (pls.size > 1) " · 共 ${pls.size} 张歌单" else ""), color = palette.ink2)
                    if (pls.size > 1) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                        ) {
                            pls.forEachIndexed { idx, pl ->
                                        PwaButton(
                                    text = "${finalName(idx, pl)} (${pl.items.size})",
                                    kind = if (idx == safePlIdx) PwaBtnKind.Primary else PwaBtnKind.Quiet,
                                    small = true,
                                    onClick = {
                                        activeListIdx = idx
                                        filter = 0
                                        visibleLimit = 80
                                    },
                                )
                            }
                        }
                    }

                    if (curPl != null) {
                        if (!curPl.isFavorites) {
                            Text("目标歌单名", color = palette.ink)
                            if (!unchanged(safePlIdx, curPl)) Text("已改名，将按安全合并方式写入；如需覆盖请返回重新预检", color = palette.ink2)
                            else if (curPl.existingId.isNotEmpty()) Text("已存在同名歌单" + (curPl.existingCount?.let { "（$it 首）" } ?: ""), color = palette.ink2)
                            TokenTextField(names[safePlIdx] ?: curPl.name, { names[safePlIdx] = it.take(40); if (conflict == "replace") conflict = "merge" }, "", Modifier.fillMaxWidth(), enabled = busy.isEmpty())
                        }
                        Row(Modifier.fillMaxWidth()) {
                            listOf("曲库命中" to curPl.matchedLibrary, "在线标识" to curPl.matchedOnline,
                                "在线兜底" to curPl.fallbackName, "未识别" to curPl.unmatched).forEach { (label, count) ->
                                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(count.toString(), color = palette.ink, fontWeight = FontWeight.Bold)
                                    Text(label, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                                }
                            }
                        }
                        val labels = listOf("全部 ${curPl.items.size}", "命中 ${curPl.matchedLibrary + curPl.matchedOnline}", "兜底 ${curPl.fallbackName}", "未识别 ${curPl.unmatched}")
                        SegmentedRow(labels, labels[filter], busy.isEmpty()) { filter = labels.indexOf(it); visibleLimit = 80 }
                        Row {
                            listOf("全选", "仅命中").forEach { mode ->
                                PwaButton(mode, small = true, enabled = busy.isBlank(), onClick = {
                                    curPl.items.forEach { item -> skippedKeys["$safePlIdx:${item.index}"] = item.status == "unmatched" || mode == "仅命中" && item.status == "fallback" }
                                })
                            }
                        }
                        val filtered = remember(curPl, filter) {
                            curPl.items.filter { when (filter) {
                                1 -> it.status == "library" || it.status == "online"
                                2 -> it.status == "fallback"
                                3 -> it.status == "unmatched"
                                else -> true
                            } }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = DesignTokens.Layout.space7xlDp * 3)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                        ) {
                            filtered.take(visibleLimit).forEach { it ->
                                val k = "$safePlIdx:${it.index}"
                                val skipped = isItemSkipped(safePlIdx, it)
                                val rowShape = RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(rowShape)
                                        .background(palette.ink.copy(alpha = if (skipped) 0.02f else 0.05f))
                                        .clickable(enabled = busy.isEmpty() && it.status != "unmatched") {
                                            skippedKeys[k] = !skipped
                                        }
                                        .padding(
                                            horizontal = DesignTokens.Layout.dockBottomMarginDp,
                                            vertical = DesignTokens.Layout.trackCoverRadiusDp,
                                        ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                                ) {
                                    Text(
                                        text = if (skipped) "○" else "●",
                                        color = if (skipped) palette.ink3 else palette.stone,
                                        fontSize = DesignTokens.TypeSize.caption,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = it.title.ifBlank { it.path.ifBlank { "未知条目" } },
                                            color = if (skipped) palette.ink3 else palette.ink,
                                            fontSize = DesignTokens.TypeSize.caption,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (it.artist.isNotBlank() || it.album.isNotBlank()) {
                                            Text(
                                                text = listOf(it.artist.ifBlank { "未知歌手" }, it.album).filter(String::isNotBlank).joinToString(" · "),
                                                color = palette.ink3,
                                                fontSize = DesignTokens.TypeSize.micro,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (it.alternatives.isNotEmpty()) {
                                            val choices = listOf(it.trackId to "首选：${it.title} - ${it.artist} (${it.format.uppercase()})") + it.alternatives
                                            SettingPickIndexButton(choices.map { entry -> entry.second }, choices.indexOfFirst { entry -> entry.first == (versions[k] ?: it.trackId) },
                                                { index -> versions[k] = choices[index].first }, enabled = busy.isBlank())
                                        }
                                    }
                                    Text(
                                        text = (mapOf("L1" to "精确", "L2" to "路径", "L3" to "元数据", "L4" to "在线兜底")[it.level] ?: "未识别") +
                                            if (it.format.isBlank()) "" else " · ${it.format.uppercase()}",
                                        color = when (it.level) {
                                            "L1", "L2" -> palette.ok
                                            "L3" -> palette.stone
                                            else -> palette.ink3
                                        },
                                        fontSize = DesignTokens.TypeSize.micro,
                                    )
                                }
                            }
                            if (filtered.size > visibleLimit) {
                                val remaining = filtered.size - visibleLimit
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    PwaButton(
                                        text = "再展开 ${minOf(80, remaining)} 条（剩余 $remaining 条）",
                                        kind = PwaBtnKind.Quiet,
                                        small = true,
                                        onClick = { visibleLimit += 80 },
                                    )
                                }
                            }
                        }
                    }

                    if (hasConflict(pls)) {
                        Text("同名歌单处理", color = palette.ink2)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                        ) {
                            listOf("merge" to "合并去重", "copy" to "新建副本", "replace" to "覆盖替换").forEach { (m, label) ->
                                PwaButton(
                                    text = label,
                                    kind = if (conflict == m) PwaBtnKind.Primary else PwaBtnKind.Quiet,
                                    small = true,
                                    enabled = busy.isBlank(), onClick = { conflict = m },
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = busy.isBlank()) { includeFallback = !includeFallback },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                    ) {
                        Text(
                            text = if (includeFallback) "☑" else "☐",
                            color = palette.stone,
                            fontSize = DesignTokens.TypeSize.body,
                        )
                        Text(
                            text = "保留曲库未找到的歌（在线兜底，日后补库自动点亮）",
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.micro,
                        )
                    }

                    if (replaceBlockReason.isNotBlank()) {
                        Text(replaceBlockReason, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
                    }
                    if (errorMsg.isNotBlank()) {
                        Text(errorMsg, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp, Alignment.End),
                    ) {
                        PwaButton(
                            text = "返回上一步",
                            kind = PwaBtnKind.Quiet,
                            small = true,
                            enabled = busy.isBlank(),
                            onClick = {
                                previewLists = null
                                conflict = "merge"
                                activeListIdx = 0
                                visibleLimit = 80
                                errorMsg = ""
                            },
                        )
                        PwaButton(
                            text = if (busy == "commit") "正在导入…" else "确认导入（$totalEffective 首）",
                            kind = PwaBtnKind.Primary,
                            small = true,
                            enabled = busy.isBlank() && totalEffective > 0 && replaceBlockReason.isBlank(),
                            onClick = { runCommit() },
                        )
                    }
                }
            }
        }
    }
}
