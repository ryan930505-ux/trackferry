package com.trackferry.nativeapp.ui

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import com.trackferry.nativeapp.stage.CoverArtwork
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import com.trackferry.nativeapp.core.SourceCatalog
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfVectorIcon

// 流转页的标题、时间条和下面几栏说明，位置和说法同网页 FlowPage.tsx、Run.tsx、RouteLine.tsx。

/** 每种在听的状态怎么说，网页 Speaker.tsx 的 watchText。 */
internal fun watchText(state: String): String = when (state) {
    "listening" -> "正在听"
    "error" -> "读取失败"
    "paused" -> "已暂停"
    "unsupported" -> "这个型号暂不支持"
    else -> "正在连接"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlowHead(record: FlowRecord?, phase: String, listening: List<String>) {
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    val said = record != null && !record.isPush && record.kind != "test"
    Column(verticalArrangement = Arrangement.spacedBy(layout.spaceLgDp)) {
        Text(
            text = if (record == null) "等一句话" else if (said) "“${record.said}”" else record.said,
            color = palette.ink,
            fontSize = DesignTokens.TypeSize.catalogHeading,
            lineHeight = DesignTokens.TypeSize.catalogHeadingLineHeight,
            fontWeight = FontWeight(480),
        )
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(layout.folderTreeToggleDp),
            verticalArrangement = Arrangement.spacedBy(layout.spaceXsDp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            @Composable
            fun Line(text: String, color: Color, bold: Boolean = false) = Text(
                text, color = color, fontSize = DesignTokens.TypeSize.bodyLarge, lineHeight = DesignTokens.TypeSize.bodyLargeLineHeight,
                fontWeight = if (bold) FontWeight(560) else FontWeight.Normal,
            )
            if (record == null) {
                Line(if (listening.isNotEmpty()) "${listening.joinToString("、")}在听" else "没有音箱在听", palette.ink2)
                return@FlowRow
            }
            Line(phase, palette.stone, bold = true)
            if (!record.hasSong) return@FlowRow
            val song = listOf(record.songTitle, record.artist).filter { it.isNotBlank() }.joinToString("　")
            if (said && song.isNotBlank()) Line(song, palette.ink2)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(layout.spaceSmDp),
                modifier = Modifier
                    .clip(CircleShape)
                    .background(palette.ink.copy(alpha = 0.07f))
                    .border(layout.hairlineDp, palette.ink.copy(alpha = 0.12f), CircleShape)
                    .padding(start = layout.spaceSmDp, end = layout.spaceLgDp, top = layout.space2xsDp, bottom = layout.space2xsDp),
            ) {
                SourceBadgeIcon(source = record.hitSourceKey, origin = record.hitOrigin.ifBlank { null }, size = layout.gutterDp)
                Text(record.hitSourceName, color = palette.ink, fontSize = DesignTokens.TypeSize.folderBody, lineHeight = DesignTokens.TypeSize.folderBodyLineHeight)
                if (SourceCatalog.isServer(record.hitSourceKey) && record.hitOrigin.isNotBlank()) {
                    Text("经 ${SourceCatalog.stopLabel(record.hitSourceKey)}", color = palette.ink3, fontSize = DesignTokens.TypeSize.folderSmall)
                }
            }
            if (record.others.isNotEmpty()) Line("也有${record.others.joinToString("、")}的版本，说“放某某的”就能换", palette.ink3)
        }
    }
}

/** 时间条：每一段在自己的位置上，够宽的标出名字和秒数。拖动和点按都能跳。 */
@Composable
internal fun FlowTimelineScrub(
    record: FlowRecord,
    timeMs: () -> Float,
    playing: Boolean,
    live: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Float) -> Unit,
) {
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    val total = record.totalMs.toFloat()
    val parts = flowParts(record)
    val marks = flowMarks(record)
    val seek by rememberUpdatedState(onSeek)
    fun color(label: String) = when (label) {
        "查找" -> palette.teal.copy(alpha = 0.8f)
        "接管" -> palette.stoneDeep
        "出声" -> palette.stone
        else -> palette.ink.copy(alpha = 0.22f)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(layout.space2xlDp), modifier = Modifier.fillMaxWidth()) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(layout.trackCoverSizeDp)
                .clip(CircleShape)
                .background(palette.lensRest)
                .semantics { contentDescription = if (playing) "暂停" else "重放" }
                .clickable(onClick = onTogglePlay),
        ) {
            TfVectorIcon(icon = if (playing) TfIcon.Pause else TfIcon.Play, tint = palette.ink, size = layout.folderTreeToggleDp)
        }
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .height(layout.trackCoverSizeDp)
                .semantics {
                    contentDescription = "经过的时间"
                    stateDescription = "${flowSecs(timeMs().toInt())} 秒"
                    progressBarRangeInfo = ProgressBarRangeInfo((timeMs() / total).coerceIn(0f, 1f), 0f..1f)
                    setProgress { seek(it.coerceIn(0f, 1f)); true }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun go(x: Float) = seek((x / size.width).coerceIn(0f, 1f))
                        go(down.position.x)
                        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
                        go(drag.position.x)
                        horizontalDrag(drag.id) { it.consume(); go(it.position.x) }
                    }
                }
                .drawBehind {
                    val h = layout.spaceSmDp.toPx()
                    val y = (size.height - h) / 2f
                    val round = CornerRadius(h / 2f)
                    val gap = layout.space2xsDp.toPx()
                    drawRoundRect(palette.ink.copy(alpha = 0.12f), Offset(0f, y), Size(size.width, h), round)
                    for (p in parts) {
                        val from = p.fromMs / total * size.width
                        val wide = (p.toMs - p.fromMs) / total * size.width - gap
                        if (wide > 0f) drawRoundRect(color(p.label), Offset(from, y), Size(wide, h), round)
                    }
                    for (m in marks) drawRect(palette.ink.copy(alpha = 0.45f), Offset(m / total * size.width, y + h * 2f), Size(gap, h))
                    drawCircle(palette.inkBright, layout.folderIndentDp.toPx(), Offset((timeMs() / total).coerceIn(0f, 1f) * size.width, size.height / 2f))
                },
        ) {
            val width = maxWidth
            val measurer = rememberTextMeasurer()
            val style = TextStyle(fontSize = DesignTokens.TypeSize.micro, lineHeight = DesignTokens.TypeSize.microLineHeight)
            // 手机上窄，写不下时长的那几段先写，和它们挤在一起的短段不写字
            val taken = mutableListOf<ClosedFloatingPointRange<Float>>()
            for (p in parts.sortedByDescending { it.toMs - it.fromMs }) {
                if ((p.toMs - p.fromMs) / total <= 0.07f) continue
                val text = buildAnnotatedString {
                    append(p.label)
                    withStyle(SpanStyle(color = palette.ink3)) { append(" ${flowSecs(p.toMs - p.fromMs)}") }
                }
                val from = with(LocalDensity.current) { (width * (p.fromMs / total)).toPx() }
                val range = from..from + measurer.measure(text, style, softWrap = false, maxLines = 1).size.width
                if (taken.any { it.start < range.endInclusive && range.start < it.endInclusive }) continue
                taken += range
                Text(
                    text = text,
                    color = palette.ink2,
                    style = style,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.offset(x = width * (p.fromMs / total) + layout.hairlineDp),
                )
            }
        }
        Text(
            text = if (live) "实时" else "${flowSecs(timeMs().toInt().coerceIn(0, record.totalMs))} 秒",
            color = if (live) palette.stone else palette.ink2,
            fontSize = DesignTokens.TypeSize.folderNote,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.widthIn(min = layout.chipHeightDp),
        )
    }
}

@Composable
private fun FlowSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            title, color = LocalPalette.current.ink, fontSize = DesignTokens.TypeSize.bodyLarge, lineHeight = DesignTokens.TypeSize.bodyLargeLineHeight,
            fontWeight = FontWeight(520), modifier = Modifier.padding(bottom = DesignTokens.Layout.spaceMdDp),
        )
        content()
    }
}

@Composable
private fun FlowLine() = Box(Modifier.fillMaxWidth().height(DesignTokens.Layout.hairlineDp).background(LocalPalette.current.lineSoft))

@Composable
private fun FlowText(text: String, modifier: Modifier = Modifier, color: Color = LocalPalette.current.ink, small: Boolean = false, weight: FontWeight = FontWeight.Normal) = Text(
    text, color = color, modifier = modifier, fontWeight = weight,
    fontSize = if (small) DesignTokens.TypeSize.caption else DesignTokens.TypeSize.body,
    lineHeight = if (small) DesignTokens.TypeSize.captionLineHeight else DesignTokens.TypeSize.bodyLineHeight,
)

/** 为什么这样、问过谁、接管、小爱。没有内容的那一栏不出现。 */
@Composable
internal fun FlowDetails(record: FlowRecord) {
    val said = !record.isPush && record.kind != "test"
    Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space7xlDp), modifier = Modifier.fillMaxWidth()) {
        if (said && record.basisItems.isNotEmpty()) FlowSection("为什么这样") { FlowBasis(record.basisItems) }
        if (said && record.probes.any { it.sourceKey != "xiaomi" }) FlowSection("问过谁") { FlowAsked(record) }
        if (said && !record.isNative && (record.trackId > 0 || record.hitSourceKey != "library" && record.onlineKey.isNotBlank())) {
            key(record.id, record.trackId, record.onlineKey) { FlowSongActions(record) }
        }
        if (record.hasRun) FlowSection("接管") { FlowRun(record) }
        if (record.kind == "command") FlowSection("小爱") {
            FlowText(record.xiaoaiAnswer.ifBlank { "没有语音回答" } + if (record.answeredAudio) "（播放了音频）" else "")
        }
    }
}

@Composable
private fun FlowBasis(items: List<Pair<String, String>>) {
    val layout = DesignTokens.Layout
    for ((name, text) in items) {
        FlowLine()
        Row(Modifier.padding(vertical = layout.spaceXlDp)) {
            FlowText(name, Modifier.width(layout.playerCoverDp - layout.spaceXsDp), LocalPalette.current.ink3)
            FlowText(text, Modifier.weight(1f), weight = FontWeight(450))
        }
    }
}

@Composable
private fun FlowAsked(record: FlowRecord) {
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    val asked = record.probes.filter { it.sourceKey != "xiaomi" }
    if (asked.any { it.opinion }) FlowText("曲库里有同名歌，线上只问原唱是谁，没有取歌。", Modifier.padding(bottom = layout.spaceXlDp), palette.ink3)
    @Composable
    fun Head(key: String, name: String, says: String, color: Color, origins: List<String> = emptyList(), time: String = "") = Row(horizontalArrangement = Arrangement.spacedBy(layout.spaceXlDp)) {
        Row(Modifier.widthIn(min = layout.folderSideWidthDp / 3), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(layout.spaceSmDp)) {
            SourceBadgeIcon(source = key, size = layout.deviceIconDp)
            FlowText(name, weight = FontWeight(520))
        }
        Column(Modifier.weight(1f)) {
            FlowText(says, color = color)
            if (origins.isNotEmpty()) FlowText("有 ${origins.joinToString("、") { SourceCatalog.sourceDisplayName(key, it) }}", color = palette.ink3, small = true)
        }
        if (time.isNotEmpty()) FlowText(time, color = palette.ink3)
    }
    for (p in asked) {
        FlowLine()
        Column(Modifier.padding(vertical = layout.spaceXlDp)) {
            Head(
                p.sourceKey, p.name, p.stateLabel, if (p.isHit && !p.opinion) palette.ok else if (p.state == "error" || p.state == "timeout") palette.bad else palette.ink2, p.origins,
                if (!p.showsTime) "" else if (p.ms < 1000) "${p.ms.coerceAtLeast(0)} ms" else "${flowSecs(p.ms)} s",
            )
            for (c in p.candidates) Row(
                Modifier.padding(top = layout.spaceLgDp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(layout.spaceXlDp),
            ) {
                CoverArtwork(artwork = c.artwork, size = layout.nowBarCoverSizeDp, cornerRadius = layout.trackCoverRadiusDp, coverUrl = c.coverUrl)
                Column(Modifier.weight(1f)) {
                    FlowText(c.song)
                    if (c.origin.isNotBlank() || c.detail.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(layout.spaceXsDp)) {
                        if (c.origin.isNotBlank()) {
                            SourceBadgeIcon(source = p.sourceKey, origin = c.origin, size = layout.space2xlDp)
                            FlowText(SourceCatalog.sourceDisplayName(p.sourceKey, c.origin), color = palette.ink2, small = true)
                        }
                        FlowText(c.detail, color = palette.ink3, small = true)
                    }
                }
                if (c.durationMs > 0L) FlowText("${c.durationMs / 60_000}:${(c.durationMs / 1000 % 60).toString().padStart(2, '0')}", color = palette.ink3)
            }
        }
    }
    FlowLine()
    Box(Modifier.padding(vertical = layout.spaceXlDp)) {
        Head("xiaomi", "小爱", if (record.isNative) record.reason.ifBlank { "由小爱处理" } else "没有用到", palette.ink2)
    }
}

@Composable
private fun FlowRun(record: FlowRecord) {
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    val landed = record.landedAfterMs
    if (landed != null) Text(
        buildAnnotatedString {
            val strong = SpanStyle(fontWeight = FontWeight(560))
            append("开始接管 ")
            withStyle(strong) { append("${flowSecs(landed)} 秒") }
            append("后放上")
            if (record.sinceHeardMs > 0) {
                append("，从小爱听清算起 ")
                withStyle(strong) { append("${flowSecs(record.sinceHeardMs + landed)} 秒") }
            }
        },
        color = palette.ink, fontSize = DesignTokens.TypeSize.body, lineHeight = DesignTokens.TypeSize.bodyLineHeight, modifier = Modifier.padding(bottom = layout.spaceMdDp),
    )
    val lines = record.runDetail.lines().map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.size == 1) FlowText(lines[0], Modifier.padding(bottom = layout.spaceMdDp), palette.ink3)
    if (lines.size > 1) {
        val edge = if (record.failed) palette.bad else palette.stone
        Column(
            verticalArrangement = Arrangement.spacedBy(layout.spaceMdDp),
            modifier = Modifier
                .padding(top = layout.spaceXsDp, bottom = layout.spaceXlDp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(layout.spaceSmDp))
                .background(palette.ink.copy(alpha = 0.06f))
                .drawBehind { drawRect(edge, size = Size(layout.folderBarDp.toPx(), size.height)) }
                .padding(horizontal = layout.space3xlDp, vertical = layout.spaceXlDp),
        ) {
            FlowText(lines[0])
            for (tip in lines.drop(1)) FlowText(tip, color = palette.ink2, small = true)
        }
    }
    for (s in record.steps) Row(Modifier.padding(vertical = layout.folderChipPadDp), horizontalArrangement = Arrangement.spacedBy(layout.spaceXlDp)) {
        FlowText(s.atSec.removeSuffix("s"), Modifier.width(layout.sheetHandleWidthDp), palette.ink3)
        Column(Modifier.weight(1f)) {
            FlowText(s.label, color = if (s.ok) palette.ink else palette.bad)
            if (s.detail.isNotBlank()) FlowText(s.detail, color = palette.ink3, small = true)
        }
    }
}

/** 一台音箱最近一次读对话记录的情况。everyMs 是 0 时不说间隔。 */
internal data class FlowPulse(val state: String, val everyMs: Long, val ms: Int, val recorded: Int, val ignored: Int)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlowPulses(list: List<Pair<String, FlowPulse>>) {
    if (list.isEmpty()) return
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    FlowSection("在听") {
        Column(verticalArrangement = Arrangement.spacedBy(layout.space2xlDp)) {
            for ((name, p) in list) Column(
                verticalArrangement = Arrangement.spacedBy(layout.spaceXsDp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(layout.chipRadiusDp))
                    .background(palette.ink.copy(alpha = 0.06f))
                    .padding(horizontal = layout.gutterDp, vertical = layout.space2xlDp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(layout.spaceMdDp)) {
                    Box(Modifier.size(layout.folderTagRadiusDp).clip(CircleShape).background(if (p.state == "listening") palette.ok else palette.ink3))
                    Text(name, color = palette.ink, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight(560), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(layout.gutterDp), verticalArrangement = Arrangement.spacedBy(layout.spaceXsDp)) {
                    val every = if (p.everyMs > 0) "每 ${java.math.BigDecimal(p.everyMs).movePointLeft(3).stripTrailingZeros().toPlainString()} 秒看一次，" else ""
                    for (text in listOf(watchText(p.state), "${every}上次用了 ${p.ms} ms", "点歌 ${p.recorded}，其他 ${p.ignored}")) {
                        Text(text, color = palette.ink2, fontSize = DesignTokens.TypeSize.folderNote, lineHeight = DesignTokens.TypeSize.folderNoteLineHeight)
                    }
                }
            }
        }
    }
}

@Composable
private fun FlowSongActions(record: FlowRecord) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as? com.trackferry.nativeapp.TrackFerryApp ?: return
    val actions = LocalTrackFerryActions.current ?: return
    val session = LocalListSession.current
    val scope = rememberCoroutineScope()
    val online = record.trackId == 0L
    val id = if (online) record.onlineKey else record.trackId.toString()
    val track = remember(record) {
        com.trackferry.nativeapp.model.Track(id = id, title = record.songTitle, artist = record.artist, album = record.album,
            albumId = "", artistId = "", artwork = record.artwork, coverUrl = record.coverUrl, durationMs = record.durationMs,
            sourceKey = if (online) record.hitSourceKey else "library", sourcePlatform = record.hitSourceName, origin = record.hitOrigin)
    }
    var favorite by remember { mutableStateOf(false) }
    var canAcquire by remember { mutableStateOf(false) }
    var queued by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val playback by app.playbackStore.state.collectAsState()
    val outputs by app.repository.outputTargets.collectAsState()
    val playing = rememberEntryPlayback(record.id, app.playbackStore.state)
    LaunchedEffect(session) {
        if (session != null) {
            launch { playbackResult { session.favoriteState(track) }.onSuccess { favorite = it.favorite } }
            if (online) launch { playbackResult { session.request("GET", "/api/acquire") }.onSuccess { canAcquire = it.optJSONObject("status")?.optBoolean("ready") == true } }
        }
        app.networkRepository.favoriteChanges.collect { (song, on) -> if (song == id) favorite = on }
    }
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp), itemVerticalAlignment = Alignment.CenterVertically) {
        if (playing.waiting != null) PlaybackSpinner() else PwaButton("播放", icon = TfIcon.Play, small = true, onClick = {
            playing.play(id, id) { app.playbackController.playTrack(track) }
        })
        outputs.firstOrNull { it.id == playback.outputTargetId }?.let { OutputPillBadge(it, actions.openOutputSheet) }
        PwaButton(if (favorite) "取消收藏" else "收藏", icon = if (favorite) TfIcon.HeartFilled else TfIcon.HeartOutline,
            small = true, onClick = { actions.toggleFavorite(track.copy(isFavorite = favorite)) })
        PwaButton("加入歌单", small = true, onClick = { actions.openAddToPlaylist(track) })
        if (canAcquire) {
            if (saving) PlaybackSpinner() else PwaButton(if (queued) "已加入转存队列" else "转存到曲库", small = true, onClick = {
                saving = true
                scope.launch {
                    app.networkRepository.enqueueAcquire(track).onSuccess {
                        queued = true
                        app.playbackStore.showSuccess(if (it == "existed") "《${track.title}》曲库里已经有了" else "《${track.title}》已加入转存队列")
                    }.onFailure { app.playbackStore.setErrorMessage(it.message ?: "转存失败") }
                    saving = false
                }
            })
        }
    }
}
