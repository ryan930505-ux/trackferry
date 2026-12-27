package com.trackferry.tv

import androidx.compose.runtime.mutableIntStateOf
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class SettingItem { Server, Sound, HomeQuality, AwayQuality, Screen, Car, Update, About }

/** 左栏列哪些。电视上没有「车机模式」。 */
internal fun settingItems(both: Boolean, car: Boolean): List<SettingItem> = buildList {
    add(SettingItem.Server)
    add(SettingItem.Sound)
    add(SettingItem.HomeQuality)
    if (both) add(SettingItem.AwayQuality)
    add(SettingItem.Screen)
    if (car) add(SettingItem.Car)
    add(SettingItem.Update)
    add(SettingItem.About)
}

private val OnlineGreen = Color(0xFF6FE0B8)

/**
 * 电视设置页：左栏 7 项，右边直接铺在背景上，中间只隔一条两头渐隐的细线。
 * 短屏及底部有播放条时，两栏独立滚动，焦点往返保留当前设置项。
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun TvMineScreen(
    nas: NasConnection,
    shelf: Shelf?,
    busy: Boolean,
    gutter: Dp,
    short: Boolean,
    open: (Collection) -> Unit,
    settings: () -> Unit,
    spot: CarSpot? = null,
    landed: () -> Unit = {},
    openKeep: () -> Unit = {},
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedShelf = shelf
    @Suppress("UNUSED_VARIABLE")
    val unusedBusy = busy
    @Suppress("UNUSED_VARIABLE")
    val unusedOpen = open

    val context = LocalContext.current
    val link = nas.link
    val version = remember(context) { TvUpdate.installed(context) }
    val sound by SoundSettings.preset.collectAsState()
    val awake by ScreenSettings.awake.collectAsState()
    val step by TvUpdate.step.collectAsState()
    val offered by CarMode.offered.collectAsState()
    val carOn by CarMode.on.collectAsState()
    val carSize by CarMode.size.collectAsState()
    val car = LocalCarFrame.current
    val touching = carTouching()
    var aboutPresses by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf(if (CarMode.takeReturn() || spot != null) SettingItem.Car else SettingItem.Server) }
    var inRightPane by remember { mutableStateOf(false) }
    val railRequesters = remember { SettingItem.entries.associateWith { FocusRequester() } }
    val rightTarget = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos {}
        runCatching { railRequesters.getValue(shown).requestFocus() }
    }
    LaunchedEffect(nas) {
        val now = TvUpdate.step.value
        if (now is TvUpdate.Step.Idle || now is TvUpdate.Step.Current || now is TvUpdate.Step.Failed) {
            TvUpdate.launch { TvUpdate.check(context, nas) }
        }
    }
    // 从系统“允许安装未知应用”返回后自动继续安装。
    LaunchedEffect(step is TvUpdate.Step.Permission) {
        while (TvUpdate.step.value is TvUpdate.Step.Permission) {
            delay(1_000)
            TvUpdate.launch { TvUpdate.resume(context, nas) }
        }
    }

    // 焦点在右栏时按返回键先回到左栏原项，不直接离开设置页。
    BackHandler(enabled = inRightPane) {
        runCatching { railRequesters.getValue(shown).requestFocus() }
    }

    val both = link.hasBothRoutes
    val items = remember(both, offered) { settingItems(both, offered) }

    fun titleOf(item: SettingItem): String = when (item) {
        SettingItem.Server -> "曲库连接"
        SettingItem.Sound -> "音效"
        SettingItem.HomeQuality -> if (both) "在家音质" else "音质"
        SettingItem.AwayQuality -> "在外音质"
        SettingItem.Screen -> "屏保"
        SettingItem.Car -> "车机模式"
        SettingItem.Update -> "应用更新"
        SettingItem.About -> "关于"
    }

    fun valueOf(item: SettingItem): String = when (item) {
        SettingItem.Server -> if (link.server.web) "在外连接" else "在家直连"
        SettingItem.Sound -> eqPreset(sound).label
        SettingItem.HomeQuality -> qualityName(if (both) link.homeKbps else link.activeKbps)
        SettingItem.AwayQuality -> qualityName(link.awayKbps)
        SettingItem.Screen -> if (awake) "播放常亮" else "跟随系统"
        SettingItem.Car -> if (carOn) "已打开" else "已关闭"
        SettingItem.Update -> when (val s = step) {
            is TvUpdate.Step.Available -> "新版 ${s.version}"
            is TvUpdate.Step.Current -> "已是最新"
            is TvUpdate.Step.Failed -> "未检查成"
            TvUpdate.Step.Idle, TvUpdate.Step.Checking -> "检查中"
            else -> "更新中"
        }
        SettingItem.About -> "v$version"
    }

    fun glyphOf(item: SettingItem): TvGlyph = when (item) {
        SettingItem.Server -> TvGlyph.Home
        SettingItem.Sound -> TvGlyph.Volume
        SettingItem.HomeQuality, SettingItem.AwayQuality -> TvGlyph.Discover
        SettingItem.Screen, SettingItem.Car -> TvGlyph.Screen
        SettingItem.Update -> TvGlyph.Download
        SettingItem.About -> TvGlyph.About
    }

    val hasUpdate = step is TvUpdate.Step.Available
    val canEnterRight = shown != SettingItem.About

    Row(
        Modifier
            .fillMaxSize()
            .padding(horizontal = gutter, vertical = if (short) 4.dp else 10.dp),
            ) {
        // 左栏：无品牌头、无分组文字，仅以留白分隔三组
        Column(
            Modifier
                .weight(0.33f)
                .fillMaxHeight()
                .focusRestorer(railRequesters.getValue(shown))
                .focusGroup()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(if (short) 2.dp else 4.dp),
        ) {
            for (item in items) key(item) {
                if (item == SettingItem.Sound || item == SettingItem.Update) {
                    Spacer(Modifier.height(if (short) 8.dp else 12.dp))
                }
                val enterRight = {
                    if (item != SettingItem.About) {
                        runCatching { rightTarget.requestFocus() }
                    }
                }
                SettingNavRow(
                    title = titleOf(item),
                    // 右边正开着的这一项，值就写在右边的标题下面，左边不再重复
                    value = if (shown == item || car?.slim == true) "" else valueOf(item),
                    glyph = glyphOf(item),
                    selected = shown == item,
                    alertDot = item == SettingItem.Update && hasUpdate,
                    short = short,
                    modifier = Modifier
                        .focusRequester(railRequesters.getValue(item))
                        .onFocusChanged { if (item == SettingItem.About && !it.isFocused) aboutPresses = 0 }
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                                if (item != SettingItem.About) {
                                    enterRight()
                                    true
                                } else {
                                    true // 关于页无可操作项，右键停留在左栏不误跳
                                }
                            } else {
                                false
                            }
                        },
                    onFocused = {
                        shown = item
                        inRightPane = false
                    },
                    onClick = {
                        // 手指点左边只换页面，旋钮接手时停在这一项。
                        if (touching || car == null && item != shown) {
                            shown = item
                            if (touching) railRequesters.getValue(item).take()
                        }
                        else if (item == SettingItem.Server) settings()
                        else enterRight()
                        // 谎称自己是电视、又没有触屏的车机，从这里找出「车机模式」
                        aboutPresses = if (item == SettingItem.About) aboutPresses + 1 else 0
                        if (aboutPresses >= 5) CarMode.offer()
                    },
                )
            }
        }

        Box(Modifier.padding(horizontal = if (car?.slim == true) 14.dp else if (short) 22.dp else 36.dp).fillMaxHeight().padding(bottom = 18.dp).width(1.dp)
            .background(Brush.verticalGradient(0f to Color.Transparent, .2f to Color.White.copy(alpha = .16f), .75f to Color.White.copy(alpha = .10f), 1f to Color.Transparent)))

        Box(
            Modifier
                .weight(0.67f)
                .fillMaxHeight()
                .onFocusChanged { inRightPane = it.hasFocus }
                .focusProperties {
                    onEnter = { if (canEnterRight && spot == null) rightTarget.requestFocus() } // 车机要落在某一行时，焦点另有落点
                    onExit = {
                        if (requestedFocusDirection == FocusDirection.Left) {
                            railRequesters[shown]?.requestFocus()
                        }
                    }
                }
                .focusGroup(),
        ) {
            AnimatedContent(
                targetState = shown,
                transitionSpec = { fadeIn(tween(220, easing = Settle)) togetherWith fadeOut(tween(90)) },
                label = "settings pane",
                // 按钮往左挂出去一点才和标题对齐，两头留出它的光的位置，不然会被滚动的边裁掉
                modifier = Modifier.focusBleed().fillMaxSize(),
            ) { active ->
                val scroll = rememberScrollState()
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(scroll)
                        .padding(horizontal = FocusBleed),
                    verticalArrangement = Arrangement.spacedBy(if (short) 10.dp else 18.dp),
                ) {
                    when (active) {
                        SettingItem.Server -> ServerPane(link, both, short, rightTarget, settings)
                        SettingItem.Sound -> SoundPane(sound, short, rightTarget) { SoundSettings.choose(context, it) }
                        SettingItem.HomeQuality, SettingItem.AwayQuality -> {
                            val away = active == SettingItem.AwayQuality || (!both && link.server.web)
                            val chosen = if (away) link.awayKbps else link.homeKbps
                            QualityPane(titleOf(active), away, chosen, short, rightTarget) { kbps ->
                                chooseQuality(context, nas, away, kbps)
                            }
                        }
                        SettingItem.Screen -> ScreenPane(awake, short, rightTarget) { ScreenSettings.choose(context, it) }
                        SettingItem.Car -> CarPane(nas, scroll, carOn, carSize, short, rightTarget, spot, landed, openKeep)
                        SettingItem.Update -> UpdatePane(nas, version, short, rightTarget)
                        SettingItem.About -> AboutPane(link.server.name, version, short)
                    }
                }
            }
        }
    }
}

private val QUALITIES = listOf(0 to "原文件", 320 to "320k", 192 to "192k", 128 to "128k")
private fun qualityName(kbps: Int) = QUALITIES.firstOrNull { it.first == kbps }?.second ?: "${kbps}k"

private fun qualityDesc(kbps: Int): String = when (kbps) {
    0 -> "保留无损与母带细节，局域网推荐"
    320 -> "高品 MP3，音质饱满兼顾带宽"
    192 -> "标准清晰，普通网络稳定流畅"
    else -> "弱网时优先不卡顿"
}

private fun chooseQuality(context: android.content.Context, nas: NasConnection, away: Boolean, kbps: Int) {
    val now = NasPlayback.connection?.takeIf { it.link.token == nas.link.token } ?: return
    val next = NasConnection(if (away) now.link.copy(awayKbps = kbps) else now.link.copy(homeKbps = kbps))
    if (next.link == now.link) return
    NasPlayback.connection = next
    NasPlayback.relocated.value = next
    CoroutineScope(Dispatchers.IO).launch { runCatching { TvCredentials(context).save(next.link) } }
}

/* ==================== 通用基础行（导航行 / 标题行 / 选项行 / 信息行） ==================== */

@Composable
private fun SettingNavRow(
    title: String,
    value: String,
    glyph: TvGlyph,
    selected: Boolean,
    alertDot: Boolean,
    short: Boolean,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val (focused, light) = rememberFocusLight()
    val ink = if (focused || selected) Ink else Ink.copy(alpha = .66f)
    Surface(
        onClick = onClick,
        modifier = modifier
            .tapToClick(onClick = onClick)
            .fillMaxWidth()
            .height((if (short) 40.dp else 46.dp).forTouch(LocalCarFrame.current))
            .onFocusChanged {
                light(it.isFocused)
                if (it.isFocused) onFocused()
            }
            .lightMark(focused, selected, LightAxis.Beside),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = clearSurfaceColors(content = ink, focusedContent = ink),
        border = clearSurfaceBorder(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = .99f),
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StageIcon(glyph, Modifier.size(17.dp), ink)
            Text(
                title,
                Modifier.weight(1f),
                color = ink,
                fontSize = if (short) 15.sp else 17.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (alertDot) Box(Modifier.size(6.dp).clip(CircleShape).background(FocusAmber))
            if (value.isNotEmpty()) Text(value, color = if (alertDot) FocusAmber else Muted.copy(alpha = .82f), fontSize = if (short) 12.sp else 13.sp, maxLines = 1)
        }
    }
}

/** 右边每一页的开头：大标题，下面一句现在的状态。 */
@Composable
private fun PaneTitle(title: String, short: Boolean, note: String, dot: Color? = null, failed: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(bottom = if (short) 0.dp else 4.dp), verticalArrangement = Arrangement.spacedBy(if (short) 2.dp else 6.dp)) {
        FitText(title, color = Ink, fontSize = if (short) 24.sp else 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.3).sp)
        if (note.isNotBlank()) Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (dot != null) Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
            // 失败的原因要看得全，放不下就换行
            if (failed) Text(note, color = Accent, fontSize = if (short) 13.sp else 15.sp, lineHeight = if (short) 19.sp else 22.sp)
            else FitText(note, color = Ink.copy(alpha = .72f), fontSize = if (short) 13.sp else 15.sp)
        }
    }
}

/** 一行信息：名字小而淡，内容大而亮，左对齐排在同一条竖线上，不用在整行两头来回找。 */
@Composable
private fun InfoRow(label: String, value: String, short: Boolean, valueColor: Color = Ink, divider: Boolean = true) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = if (short) 9.dp else 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.width(if (short) 104.dp else 132.dp), color = Muted.copy(alpha = .86f), fontSize = if (short) 13.sp else 15.sp, maxLines = 1)
            FitText(value, Modifier.weight(1f), color = valueColor, fontSize = if (short) 16.sp else 20.sp, fontWeight = FontWeight.Medium)
        }
        if (divider) Hairline()
    }
}

@Composable
private fun Hairline() = Box(Modifier.fillMaxWidth().height(1.dp)
    .background(Brush.horizontalGradient(0f to Color.White.copy(alpha = .13f), .6f to Color.White.copy(alpha = .08f), 1f to Color.Transparent)))

@Composable
private fun OptionRow(
    label: String,
    desc: String,
    chosen: Boolean,
    short: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    FerryTile(modifier.fillMaxWidth(), onClick = onClick, selected = chosen) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (short) 8.dp else 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(label, color = if (chosen || LocalTileLit.current) Ink else Ink.copy(alpha = .8f), fontSize = if (short) 16.sp else 19.sp,
                    fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                FitText(desc, color = Muted, fontSize = if (short) 12.sp else 14.sp)
            }
            if (chosen) Text("正在使用", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/* ==================== 1. 曲库连接 ==================== */

@Composable
private fun ServerPane(link: TvLink, both: Boolean, short: Boolean, focus: FocusRequester, openConnection: () -> Unit) {
    val homeServer = when {
        !link.server.web -> link.server
        link.alternate != null && !link.alternate.web -> link.alternate
        else -> null
    }
    val awayServer = when {
        link.server.web -> link.server
        link.alternate != null && link.alternate.web -> link.alternate
        else -> null
    }
    val away = link.server.web
    PaneTitle(link.server.name, short, (if (away) "在外连接" else "在家直连") + if (both) "，双线路已就绪" else "，已保存一条线路", dot = if (away) Accent else OnlineGreen)
    Column(Modifier.fillMaxWidth()) {
        InfoRow("在家地址", homeServer?.address?.host ?: "未配置", short, valueColor = if (homeServer != null) Ink else Muted)
        InfoRow("在外地址", awayServer?.address?.host ?: "尚未添加", short, valueColor = if (awayServer != null) Ink else Muted)
        InfoRow("本线路音质", qualityName(link.activeKbps), short, divider = false)
    }
    TvButton("打开连接设置", Modifier.hang().focusRequester(focus), primary = true, onClick = openConnection)
}

/* ==================== 2. 音效 ==================== */

private val EQ_FREQ_LABELS = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")

@Composable
private fun SoundPane(sound: String, short: Boolean, focus: FocusRequester, onChoose: (String) -> Unit) {
    var previewName by remember { mutableStateOf<String?>(null) }
    val activePreset = eqPreset(previewName ?: sound)
    val preamp = eqPreamp(activePreset)
    val note = buildString {
        append(if (previewName != null && previewName != sound) "预览：${activePreset.label}" else "当前：${activePreset.label}")
        if (activePreset.width > 1f) append(" · 宽声场 ×${activePreset.width}")
        if (preamp != 0f) append(" · ${"%.1f".format(preamp)} dB")
    }
    PaneTitle("音效", short, note)

    // 无框单线 EQ 曲线，移动焦点即时预览
    val animated = List(5) { idx ->
        animateFloatAsState(
            targetValue = activePreset.gains.getOrElse(idx) { 0f },
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
            label = "eq band $idx",
        ).value
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(if (short) 88.dp else 136.dp)) {
            val w = size.width
            val h = size.height
            val padX = 14.dp.toPx()
            val padTop = 8.dp.toPx()
            val padBottom = 10.dp.toPx()
            val usableH = h - padTop - padBottom
            fun gainToY(db: Float): Float {
                val frac = ((db + 4f) / 11f).coerceIn(0f, 1f)
                return padTop + usableH * (1f - frac)
            }
            val zeroY = gainToY(0f)
            drawLine(
                color = Color.White.copy(alpha = .16f),
                start = Offset(padX, zeroY),
                end = Offset(w - padX, zeroY),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx())),
            )
            val pts = List(5) { i -> Offset(padX + (w - padX * 2) * (i / 4f), gainToY(animated[i])) }
            val line = Path().apply {
                moveTo(pts.first().x, pts.first().y)
                for (i in 0 until pts.lastIndex) {
                    val a = pts[i]
                    val b = pts[i + 1]
                    val midX = (a.x + b.x) / 2f
                    cubicTo(midX, a.y, midX, b.y, b.x, b.y)
                }
            }
            val fill = Path().apply {
                addPath(line)
                lineTo(pts.last().x, h - padBottom)
                lineTo(pts.first().x, h - padBottom)
                close()
            }
            drawPath(
                fill,
                Brush.verticalGradient(listOf(FishLow.copy(alpha = .24f), Color.Transparent), startY = padTop, endY = h - padBottom),
            )
            drawPath(
                line,
                Brush.horizontalGradient(listOf(FishLow, Teal, Accent)),
                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            pts.forEachIndexed { i, p ->
                drawCircle((if (i >= 3) Accent else FishLow).copy(alpha = .28f), 6.5.dp.toPx(), p)
                drawCircle(Ink, 3.dp.toPx(), p)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            EQ_FREQ_LABELS.forEach { freq ->
                Text(freq, color = Muted.copy(alpha = .75f), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }

    EqPresets(sound, focus = focus, onLook = { previewName = it }, onChoose = onChoose)
}

/* ==================== 3. 在家 / 在外音质 ==================== */

@Composable
private fun QualityPane(title: String, away: Boolean, chosen: Int, short: Boolean, focus: FocusRequester, onChoose: (Int) -> Unit) {
    PaneTitle(title, short, if (away) "在外网络 · 下一首生效" else "局域网 · 下一首生效")
    Column {
        QUALITIES.forEach { (kbps, name) ->
            val isChosen = kbps == chosen
            OptionRow(
                label = name,
                desc = qualityDesc(kbps),
                chosen = isChosen,
                short = short,
                modifier = if (isChosen) Modifier.focusRequester(focus) else Modifier,
                onClick = { onChoose(kbps) },
            )
        }
    }
}

/* ==================== 4. 屏保 ==================== */

@Composable
internal fun ScreenPane(awake: Boolean, short: Boolean, focus: FocusRequester, onChoose: (Boolean) -> Unit) {
    val context = LocalContext.current
    val mode by ScreenSettings.motion.collectAsState()
    PaneTitle("屏保", short, "暂停后始终按系统时间进入屏保")
    Column {
        OptionRow(
            label = "播放时不进屏保",
            desc = "听歌期间保持封面、光影与歌词常亮展示",
            chosen = awake,
            short = short,
            modifier = if (awake) Modifier.focusRequester(focus) else Modifier,
            onClick = { onChoose(true) },
        )
        OptionRow(
            label = "按系统设置",
            desc = "交给电视系统自动决定何时进入屏保或息屏",
            chosen = !awake,
            short = short,
            modifier = if (!awake) Modifier.focusRequester(focus) else Modifier,
            onClick = { onChoose(false) },
        )
    }
    PaneTitle("画面动效", short, LocalFrames.current?.motion?.status ?: "系统关闭动画时，动效会简化")
    Column {
        MotionMode.entries.forEach { option ->
            OptionRow(option.label, option.description, mode == option, short) { ScreenSettings.choose(context, option) }
        }
    }
}

/* ==================== 车机模式 ==================== */

@Composable
private fun CarPane(nas: NasConnection, scroll: ScrollState, on: Boolean, size: CarSize, short: Boolean, focus: FocusRequester, spot: CarSpot?, landed: () -> Unit, openKeep: () -> Unit) {
    val context = LocalContext.current
    PaneTitle("车机模式", short, if (on) "已打开，手指和旋钮都能用" else "装在车上用时打开")
    // 存歌的主要入口，放在最上面，进来不用滚。从左栏进来先停在它上面，不停在开关上
    val keeps = LocalCarFrame.current != null
    if (keeps) {
        LaunchedEffect(spot) { if (spot == CarSpot.Keep) { scroll.land(focus) { 0 }; landed() } }
        KeepEntry(short, Modifier.focusRequester(focus), openKeep)
    }
    Column {
        listOf(Triple(true, "打开", "按钮放大，能点能滑，适应各种形状的屏幕"), Triple(false, "关闭", "和电视上一样，用遥控器操作")).forEach { (want, label, desc) ->
            OptionRow(label, desc, on == want, short, if (on == want && !keeps) Modifier.focusRequester(focus) else Modifier) { if (on != want) CarMode.choose(context, want) }
        }
    }
    if (on) Column {
        Text("界面大小", Modifier.padding(start = 16.dp, top = 6.dp, bottom = 4.dp), color = Muted, fontSize = if (short) 13.sp else 15.sp)
        CarSize.entries.forEach { s -> OptionRow(s.label, s.note, s == size, short) { CarMode.choose(context, s) } }
        Text("屏幕放不下时会自动收小一些。", Modifier.padding(start = 16.dp, top = 8.dp), color = Muted, fontSize = 13.sp)
    }
    if (keeps) CarKeepSettings(nas, scroll, short, spot, landed) { label, desc, chosen, choose -> OptionRow(label, desc, chosen, short, onClick = choose) }
}

/* ==================== 5. 应用更新 ==================== */

@Composable
private fun UpdatePane(nas: NasConnection, version: String, short: Boolean, focus: FocusRequester) {
    val context = LocalContext.current
    val step by TvUpdate.step.collectAsState()
    val targetVersion = when (val s = step) {
        is TvUpdate.Step.Available -> s.version
        is TvUpdate.Step.Preparing -> s.version
        is TvUpdate.Step.Downloading -> s.version
        is TvUpdate.Step.Installing -> s.version
        is TvUpdate.Step.Permission -> s.version
        is TvUpdate.Step.Failed -> s.version
        else -> ""
    }
    val inProgress = step is TvUpdate.Step.Idle || step is TvUpdate.Step.Checking ||
        step is TvUpdate.Step.Preparing || step is TvUpdate.Step.Downloading || step is TvUpdate.Step.Installing
    val statusLine = when (val s = step) {
        TvUpdate.Step.Idle, TvUpdate.Step.Checking -> "正在向家庭服务器查询最新版本…"
        is TvUpdate.Step.Current -> if (s.version == version) "当前已是最新版本，无需更新" else "当前已是最新版本（服务器 ${s.version}）"
        is TvUpdate.Step.Available -> "发现新版本 ${s.version}${if (s.size > 0) "（约 ${s.size / 1_048_576 + 1} MB）" else ""}，按确认开始升级"
        is TvUpdate.Step.Preparing -> "服务器正在拉取 ${s.version.ifBlank { "新版" }} 并校验签名${formatUpdatePct(s.done, s.total)}"
        is TvUpdate.Step.Downloading -> "正在下载 ${s.version} 到这台电视${formatUpdatePct(s.done, s.total)}"
        is TvUpdate.Step.Installing -> "安装包已校验完成，请在系统弹窗确认安装"
        is TvUpdate.Step.Permission -> "请先在电视系统里允许 TrackFerry 安装应用，授权后会自动继续"
        is TvUpdate.Step.Failed -> s.message
    }
    val fraction: Float? = when (val s = step) {
        is TvUpdate.Step.Preparing -> s.total.takeIf { it > 0 }?.let { s.done.toFloat() / it }
        is TvUpdate.Step.Downloading -> s.total.takeIf { it > 0 }?.let { s.done.toFloat() / it }
        is TvUpdate.Step.Installing -> 1f
        else -> null
    }
    val pulsing = when (val s = step) {
        TvUpdate.Step.Idle, TvUpdate.Step.Checking -> true
        is TvUpdate.Step.Preparing -> s.total <= 0
        is TvUpdate.Step.Downloading -> s.total <= 0
        else -> false
    }

    PaneTitle("应用更新", short, statusLine, failed = step is TvUpdate.Step.Failed)
    Column(Modifier.fillMaxWidth()) {
        InfoRow("当前版本", "v$version", short)
        InfoRow(
            "最新版本",
            when {
                targetVersion.isNotBlank() -> "v$targetVersion"
                step is TvUpdate.Step.Current -> "v$version"
                step is TvUpdate.Step.Failed -> "未查到"
                else -> "检查中"
            },
            short,
            valueColor = if (targetVersion.isNotBlank() && targetVersion != version) Accent else Ink,
        )
        InfoRow("安装包", "Ed25519 签名校验 · ${TvUpdate.abi}", short, divider = false)
    }

    // 有进度才画线，平时不留一根空线
    if (fraction != null || pulsing) ThinProgressLine(fraction = fraction, pulsing = pulsing)

    val actionLabel = when (val s = step) {
        is TvUpdate.Step.Available -> "立即更新到 ${s.version}"
        is TvUpdate.Step.Permission -> "去允许安装应用"
        is TvUpdate.Step.Failed -> "重新尝试"
        is TvUpdate.Step.Current -> "再检查一次"
        TvUpdate.Step.Idle, TvUpdate.Step.Checking -> "正在检查新版本…"
        is TvUpdate.Step.Preparing -> "服务器准备中${formatUpdatePct(s.done, s.total)}…"
        is TvUpdate.Step.Downloading -> "正在下载${formatUpdatePct(s.done, s.total)}…"
        is TvUpdate.Step.Installing -> "等待系统安装确认…"
    }
    val isPrimary = step is TvUpdate.Step.Available || step is TvUpdate.Step.Permission || step is TvUpdate.Step.Failed

    Row(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        // 常驻焦点锚点，更新进行中也不销毁或置灰，防止焦点弹回顶部
        TvButton(
            label = actionLabel,
            modifier = Modifier.focusRequester(focus),
            primary = isPrimary,
        ) {
            if (inProgress) return@TvButton
            when (val s = step) {
                is TvUpdate.Step.Available -> TvUpdate.launch { TvUpdate.install(context, nas) }
                is TvUpdate.Step.Permission -> if (!TvUpdate.askPermission(context)) {
                    Toast.makeText(context, "请在系统设置的“安装未知应用”里允许 TrackFerry", Toast.LENGTH_LONG).show()
                }
                is TvUpdate.Step.Failed -> TvUpdate.launch {
                    if (s.version.isNotEmpty()) TvUpdate.install(context, nas) else TvUpdate.check(context, nas)
                }
                is TvUpdate.Step.Current -> TvUpdate.launch { TvUpdate.check(context, nas) }
                else -> Unit
            }
        }
        if (inProgress) {
            Text(handText("更新会在后台继续，按左键可先逛别的设置", "更新会在后台继续，可以先去别处"), color = Muted, fontSize = 12.5.sp, maxLines = 1)
        }
    }
}

private fun formatUpdatePct(done: Long, total: Long): String =
    if (total > 0) " ${(done * 100 / total).coerceIn(0, 100)}%" else ""

@Composable
private fun ThinProgressLine(fraction: Float?, pulsing: Boolean) {
    val t = rememberClock(pulsing)
    val calm = !LocalGlassEffects.current
    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
        val h = size.height
        val r = CornerRadius(h / 2f)
        drawRoundRect(Color.White.copy(alpha = .14f), Offset.Zero, Size(size.width, h), r)
        when {
            fraction != null -> {
                val f = fraction.coerceIn(0f, 1f)
                if (f > 0f) {
                    drawRoundRect(
                        Brush.horizontalGradient(listOf(FishLow, Accent)),
                        Offset.Zero,
                        Size(size.width * f, h),
                        r,
                    )
                }
            }
            pulsing -> {
                val segW = size.width * .32f
                val phase = if (calm) .35f else ((t.floatValue * .55f) % 1f)
                val sx = phase * (size.width + segW) - segW
                val left = sx.coerceAtLeast(0f)
                val right = (sx + segW).coerceAtMost(size.width)
                if (right > left) {
                    drawRoundRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, FishLow, Accent, Color.Transparent), startX = sx, endX = sx + segW),
                        Offset(left, 0f),
                        Size(right - left, h),
                        r,
                    )
                }
            }
        }
    }
}

/* ==================== 6. 关于 ==================== */

@Composable
private fun AboutPane(serverName: String, version: String, short: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(if (short) 12.dp else 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(rememberTvBrandPainter(), contentDescription = null, modifier = Modifier.size(if (short) 44.dp else 76.dp))
        PaneTitle("TrackFerry TV", short, "把家里的音乐，送到每一处")
    }
    Column(Modifier.fillMaxWidth()) {
        InfoRow("应用版本", "v$version (${TvUpdate.abi})", short)
        InfoRow("已连服务器", serverName, short)
        InfoRow("项目地址", "github.com/madrays/trackferry", short, valueColor = Teal, divider = false)
    }
}
