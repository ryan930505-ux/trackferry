package com.trackferry.nativeapp.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.GlassBottomSheet
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.SvgPathIcon
import com.trackferry.nativeapp.design.TfSlider
import com.trackferry.nativeapp.design.spec
import com.trackferry.nativeapp.stage.AURORA_BALL
import com.trackferry.nativeapp.stage.Aurora
import com.trackferry.nativeapp.stage.AuroraMood
import com.trackferry.nativeapp.stage.AuroraRim
import com.trackferry.nativeapp.voice.AnnounceModel
import com.trackferry.nativeapp.voice.AnnounceSpeaker
import com.trackferry.nativeapp.voice.VoiceRecorder
import com.trackferry.nativeapp.voice.announceServer
import com.trackferry.nativeapp.voice.loadAnnounceKept
import com.trackferry.nativeapp.voice.saveAnnounceKept
import kotlin.math.roundToInt

private const val ONE = "M8.5 3.5h7a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2h-7a2 2 0 0 1-2-2v-13a2 2 0 0 1 2-2zM12 11a2.9 2.9 0 1 1 0 5.8 2.9 2.9 0 0 1 0-5.8zM12 7.2h.01"
private const val TWO = "M4 5h6.5v14H4zM13.5 5H20v14h-6.5zM7.25 12.2a1.6 1.6 0 1 1 0 3.2 1.6 1.6 0 0 1 0-3.2zM16.75 12.2a1.6 1.6 0 1 1 0 3.2 1.6 1.6 0 0 1 0-3.2zM7.25 8.4h.01M16.75 8.4h.01"
private const val LOUD = "M4 9.5v5h3.5L12 18.5v-13L7.5 9.5zM15.5 9a4.2 4.2 0 0 1 0 6M18 6.5a7.8 7.8 0 0 1 0 11"
private const val BELL = "M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 1.5h-15zM10 20.5h4"
private const val TICK = "M6 12.6l4 4L18 8.4"

/** 更多页最下面的入口。 */
@Composable
internal fun AnnounceButton() {
    val palette = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    // 打开后它到面板里去了，这里先隐去
    val shown by animateFloatAsState(if (open) 0f else 1f, label = "AnnounceButton")
    Column(
        Modifier
            .fillMaxWidth()
            .alpha(shown)
            .padding(top = DesignTokens.Layout.folderIndentDp, bottom = DesignTokens.Layout.spaceXlDp)
            .spec("more.announce"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 和网页一样只给看得见的光球留位置，光晕溢出到四周，不把下面的字和整页往下挤
        Box(
            Modifier
                .padding(bottom = DesignTokens.Layout.spaceXlDp)
                .size(DesignTokens.Layout.auroraButtonDp * AURORA_BALL),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.wrapContentSize(unbounded = true)) {
                Aurora(DesignTokens.Layout.auroraButtonDp, active = LocalTabActive.current && !open)
            }
            // 只有看得见的光球能按，四周的光晕和下面的字都不算
            Box(
                Modifier
                    .size(DesignTokens.Layout.auroraButtonDp * AURORA_BALL)
                    .clip(CircleShape)
                    .semantics { contentDescription = "传声" }
                    .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { open = true },
            )
        }
        Text("传声", color = palette.ink, fontSize = DesignTokens.TypeSize.bodyLarge,
            lineHeight = DesignTokens.TypeSize.bodyLargeLineHeight, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(DesignTokens.Layout.folderChipPadDp))
        Text("说一句话，在家里的音箱上播出来", color = palette.ink2, fontSize = DesignTokens.TypeSize.folderNote,
            lineHeight = DesignTokens.TypeSize.folderNoteLineHeight)
    }
    if (open) AnnounceSheet { open = false }
}

/** 对着音箱说一句话：选音箱，按住光球，松手发送。 */
@Composable
internal fun AnnounceSheet(onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as? TrackFerryApp
    val scope = rememberCoroutineScope()
    val model = remember {
        AnnounceModel(
            scope, announceServer(app), loadAnnounceKept(context), { saveAnnounceKept(context, it) },
            pauseOwn = {
                val s = app?.playbackStore?.state?.value
                (s?.isPlaying == true && s.outputTargetId == "local").also { if (it) app?.playbackController?.togglePlayPause() }
            },
            resumeOwn = { if (app?.playbackStore?.state?.value?.isPlaying == false) app.playbackController.togglePlayPause() },
            tick = { strong -> if (strong) app?.haptics?.mediumClick() else app?.haptics?.lightTick() },
        )
    }
    val main = remember { Handler(Looper.getMainLooper()) }
    fun granted() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    fun open() {
        if (model.voice != null || !model.usable) return
        var mine: VoiceRecorder? = null
        // 只认这一个录音器的失麦：迟到的旧回调不能把新开的关掉
        mine = VoiceRecorder.open { main.post { if (model.voice === mine) model.shut(AnnounceModel.Trouble.Busy) } }
        if (mine != null) model.opened(mine) else model.trouble = AnnounceModel.Trouble.Busy
    }
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) open() else {
            refused = true
            model.trouble = AnnounceModel.Trouble.Denied
        }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        model.load()
        // 到了后台就放开麦克风，回来再打开
        val watch = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) model.shut(model.trouble)
            // 回来时重新看权限：在系统设置里收回了就明说，不卡在“正在打开麦克风”
            if (event == Lifecycle.Event.ON_START && model.usable) {
                if (granted()) open() else {
                    refused = true
                    model.trouble = AnnounceModel.Trouble.Denied
                }
            }
        }
        owner.lifecycle.addObserver(watch)
        onDispose {
            owner.lifecycle.removeObserver(watch)
            model.shut()
        }
    }
    // 先知道音箱能不能传声，再要麦克风权限、打开麦克风
    LaunchedEffect(model.usable) {
        if (!model.usable) return@LaunchedEffect
        if (granted()) open() else if (!refused) ask.launch(Manifest.permission.RECORD_AUDIO)
    }
    val close = { if (model.phase == AnnounceModel.Phase.Live) model.finish(drop = true) else onClose() }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        GlassBottomSheet(visible = true, title = "传声", onDismiss = close) {
            AnnounceBody(model, retryLabel = if (refused && model.trouble == AnnounceModel.Trouble.Denied) "去设置里允许" else "再试一次") {
                when {
                    granted() -> open()
                    refused -> context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    else -> ask.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }
        if (model.list?.unavailable.isNullOrBlank()) AuroraRim(mood = model.mood, level = model::level)
    }
}

/** 面板里的内容。音箱再多，光球和它上面的字也一直看得见，只有再上面的部分会滚动。 */
@Composable
internal fun ColumnScope.AnnounceBody(model: AnnounceModel, retryLabel: String = "再试一次", onRetry: () -> Unit = {}) {
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    val away = model.list?.unavailable.orEmpty()
    if (away.isNotBlank()) {
        Text(away, color = palette.ink2, fontSize = DesignTokens.TypeSize.body, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = layout.controlMainIconDp))
        return
    }
    val low = LocalConfiguration.current.screenHeightDp < 740
    val dim by animateFloatAsState(if (model.idle) 1f else 0.38f, label = "AnnounceDim")
    Column(
        Modifier
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState())
            .alpha(dim),
        verticalArrangement = Arrangement.spacedBy(layout.spaceLgDp),
    ) {
        val speakers = model.speakers
        if (speakers.size > 1) Row(Modifier.fillMaxWidth().padding(horizontal = layout.spaceSmDp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (model.on.isEmpty()) "还没选音箱" else "播到 ${model.on.size} 台音箱", color = palette.ink2, fontSize = DesignTokens.TypeSize.body, modifier = Modifier.weight(1f))
            Text(
                if (model.on.size == speakers.size) "全不选" else "全选",
                color = palette.ink, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(layout.spaceMdDp)).clickable(enabled = model.idle, onClick = model::flipAll).padding(layout.spaceSmDp),
            )
        }
        SpeakerTiles(speakers, model.idle, { it.id !in model.own.off }, { model.flip(it.id) }) { sp ->
            val at = model.job?.targets?.firstOrNull { it.id == sp.id }
            (at?.says ?: if (sp.playing) "正在放歌" else "空闲") to when (at?.state) { "playing" -> palette.ok; "failed" -> palette.bad; else -> palette.ink2 }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(layout.spaceLgDp)) {
            val own = model.own
            RowTile(LOUD, "音量", if (own.volume > 0) "${own.volume}，播完还原" else "跟随音箱", own.volume > 0, model.idle, Modifier.weight(1f)) { model.set(own.copy(volume = if (own.volume > 0) 0 else 45)) }
            RowTile(BELL, "提示音", if (own.chime) "开口前响两声" else "关", own.chime, model.idle, Modifier.weight(1f)) { model.set(own.copy(chime = !own.chime)) }
        }
        if (model.own.volume > 0) TfSlider(model.own.volume.toFloat(), { if (model.idle) model.set(model.own.copy(volume = it.roundToInt())) }, valueRange = 5f..100f)
    }
    Spacer(Modifier.height(if (low) layout.spaceMdDp else layout.controlSecondaryIconDp))
    val lineStyle = TextStyle(fontSize = DesignTokens.TypeSize.titleHero, lineHeight = DesignTokens.TypeSize.titleHeroLineHeight, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, fontFeatureSettings = "tnum")
    Text(model.line, color = if (model.away) palette.bad else palette.ink, style = lineStyle, modifier = Modifier.fillMaxWidth().spec("announce.line", font = lineStyle))
    if (model.playing && model.idle) AnnounceAct("停止播放", model::stop)
    else Text(
        model.under, color = if (model.warns) palette.bad else palette.ink2, fontSize = DesignTokens.TypeSize.body, lineHeight = DesignTokens.TypeSize.bodyLineHeight, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = layout.space2xsDp),
    )
    if (model.trouble != null && model.idle && !model.playing) AnnounceAct(retryLabel, onRetry)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { HoldOrb(model) }
}

/** 按住说话的光球。位置按屏幕算，面板自己动了也不影响上滑取消。 */
@Composable
private fun HoldOrb(model: AnnounceModel) {
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val live = model.phase == AnnounceModel.Phase.Live
    val scale by animateFloatAsState(if (!live) 1f else if (model.away) 0.82f else 1.12f, label = "AnnounceOrb")
    Box(Modifier.size(DesignTokens.Layout.auroraPanelDp).spec("announce.orb"), contentAlignment = Alignment.Center) {
        Box(Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
            Aurora(DesignTokens.Layout.auroraPanelDp, mood = model.mood, level = model::level)
        }
        Box(
            Modifier
                .size(DesignTokens.Layout.auroraPanelDp * AURORA_BALL)
                .clip(CircleShape)
                .semantics {
                    role = Role.Button
                    contentDescription = "按住说话，松手发送"
                    // 读屏用户双击开始，再双击发送
                    onClick { if (model.phase == AnnounceModel.Phase.Live) model.finish() else model.begin(); true }
                }
                .onGloballyPositioned { place[0] = it }
                .pointerInput(model) {
                    awaitEachGesture {
                        fun height(local: androidx.compose.ui.geometry.Offset) = place[0]?.takeIf { it.isAttached }?.localToWindow(local)?.y ?: local.y
                        val down = awaitFirstDown()
                        down.consume()
                        val from = height(down.position)
                        model.begin()
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                model.finish(drop = change.isConsumed) // 被系统打断的触摸也会到这里
                                change.consume()
                                return@awaitEachGesture
                            }
                            model.move(from - height(change.position) > DesignTokens.Layout.announcePullDp.toPx())
                            change.consume()
                        }
                        model.finish(drop = true)
                    }
                },
        )
    }
}

@Composable
private fun AnnounceAct(label: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(top = DesignTokens.Layout.spaceMdDp), contentAlignment = Alignment.Center) { SubActionPill(label, onClick = onClick) }
}

@Composable
private fun Modifier.tile(on: Boolean, enabled: Boolean, onClick: () -> Unit): Modifier {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(DesignTokens.Layout.chipRadiusDp)
    val fill = if (!on) palette.ink.copy(alpha = 0.055f) else if (palette.isDark) palette.ink.copy(alpha = 0.15f) else Color.White.copy(alpha = 0.74f)
    return clip(shape).background(fill)
        .then(if (on && palette.isDark) Modifier.border(DesignTokens.Glass.borderWidth, palette.ink.copy(alpha = 0.16f), shape) else Modifier)
        .semantics { selected = on }
        .clickable(enabled = enabled, onClick = onClick)
}

@Composable
private fun Tick(on: Boolean) {
    val palette = LocalPalette.current
    Box(
        Modifier.size(DesignTokens.Layout.dockHorizontalMarginDp).clip(CircleShape)
            .then(if (on) Modifier.background(palette.ink) else Modifier.border(DesignTokens.Layout.hairlineDp, palette.ink.copy(alpha = 0.3f), CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        if (on) SvgPathIcon(TICK, tint = palette.inkInv, size = DesignTokens.Layout.space2xlDp, strokeWidthDp = DesignTokens.Layout.space2xsDp)
    }
}

/** 可勾选的音箱：一台或很多台时排成行，几台时是一块一块的。传声和推送设置共用。 */
@Composable
internal fun SpeakerTiles(speakers: List<AnnounceSpeaker>, enabled: Boolean, has: (AnnounceSpeaker) -> Boolean, flip: (AnnounceSpeaker) -> Unit, note: (AnnounceSpeaker) -> Pair<String, Color>) {
    val layout = DesignTokens.Layout
    val many = speakers.size > 6
    val across = when (speakers.size) { 1 -> 1; 3, 5, 6 -> 3; else -> 2 }
    Column(if (many) Modifier.heightIn(max = layout.announceListDp).verticalScroll(rememberScrollState()) else Modifier, verticalArrangement = Arrangement.spacedBy(layout.spaceLgDp)) {
        speakers.chunked(across).forEach { part ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(layout.spaceLgDp)) {
                part.forEach { s ->
                    val place = Modifier.weight(1f).fillMaxHeight()
                    val (says, tone) = note(s)
                    val mark = if (s.stereo) TWO else ONE
                    if (speakers.size == 1 || many) RowTile(mark, s.name, says, has(s), enabled, place, tone, if (many) ({ Tick(has(s)) }) else null) { flip(s) }
                    else BlockTile(mark, s.name, says, tone, has(s), enabled, place) { flip(s) }
                }
                repeat(across - part.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun BlockTile(mark: String, name: String, note: String, tone: Color, on: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    val ink = if (on) palette.ink else palette.ink2
    Column(
        modifier.heightIn(min = if (LocalConfiguration.current.screenHeightDp < 740) layout.announceTileLowDp else layout.announceTileDp).tile(on, enabled, onClick)
            .padding(horizontal = layout.space2xlDp, vertical = layout.spaceXlDp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            SvgPathIcon(mark, tint = ink, size = layout.controlSecondaryIconDp)
            Tick(on)
        }
        Spacer(Modifier.weight(1f).heightIn(min = layout.spaceMdDp))
        Text(name, color = ink, fontSize = DesignTokens.TypeSize.body, lineHeight = DesignTokens.TypeSize.captionLineHeight, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(note, color = tone, fontSize = DesignTokens.TypeSize.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RowTile(
    mark: String, title: String, note: String, on: Boolean, enabled: Boolean, modifier: Modifier = Modifier,
    tone: Color = LocalPalette.current.ink2, end: (@Composable () -> Unit)? = null, onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    val ink = if (on) palette.ink else palette.ink2
    Row(
        modifier.heightIn(min = layout.announceRowDp).tile(on, enabled, onClick).padding(horizontal = layout.spaceXlDp, vertical = layout.spaceMdDp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SvgPathIcon(mark, tint = ink, size = layout.controlSecondaryIconDp)
        Spacer(Modifier.width(layout.spaceLgDp))
        Column(Modifier.weight(1f)) {
            Text(title, color = ink, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(note, color = tone, fontSize = DesignTokens.TypeSize.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (end != null) {
            Spacer(Modifier.width(layout.spaceSmDp))
            end()
        }
    }
}
