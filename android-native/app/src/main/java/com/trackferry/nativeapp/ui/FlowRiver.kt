package com.trackferry.nativeapp.ui

import android.animation.ValueAnimator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.trackferry.nativeapp.R
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.SvgPathIcon
import com.trackferry.nativeapp.stage.CoverArtwork
import java.util.Locale
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** 一段河道：整条路径、量好的长度，走到一半时只画前面那截。 */
private class FlowReach(val path: Path) {
    val measure = PathMeasure().apply { setPath(path, false) }
    val length = measure.length.coerceAtLeast(1f)
    private val piece = Path()

    fun at(f: Float): Offset = measure.getPosition(f.coerceIn(0f, 1f) * length)
    fun slice(from: Float, to: Float): Path {
        if (from <= 0f && to >= 1f) return path
        piece.rewind()
        measure.getSegment(from.coerceIn(0f, 1f) * length, to.coerceIn(0f, 1f) * length, piece, true)
        return piece
    }
}

/** 图标、文字和线共用这一套坐标，线一定接在图标上。 */
private class FlowMap(w: Float, h: Float, lanes: Int, port: Float, rail: Float, earGap: Float) {
    val ear = Offset(w * 0.5f, h * 0.055f)
    val mind = Offset(w * 0.5f, h * 0.235f)
    val gate = Offset(w * 0.47f, h * 0.7f)
    val speaker = Offset(w * 0.5f, h * 0.885f)
    private val margin = when { lanes <= 3 -> 0.16f; lanes == 4 -> 0.12f; lanes == 5 -> 0.09f; else -> 0.06f }
    val lanes = List(lanes) { Offset(w * (margin + (1f - 2f * margin) * it / (lanes - 1).coerceAtLeast(1)), h * 0.46f) }

    val hear = FlowReach(Path().apply { moveTo(ear.x, ear.y + earGap); lineTo(mind.x, mind.y) })
    val into = this.lanes.map { FlowReach(curve(mind, Offset(it.x, it.y - port))) }
    val out = this.lanes.mapIndexed { i, p ->
        FlowReach(curve(Offset(p.x, p.y + port), if (i == lanes - 1) speaker else gate, rail))
    }
    val trunk = FlowReach(curve(gate, speaker))

    private fun curve(a: Offset, b: Offset, straight: Float = 0f) = Path().apply {
        val y = a.y + straight
        moveTo(a.x, a.y)
        if (straight > 0f) lineTo(a.x, y)
        val mid = (y + b.y) / 2f
        cubicTo(a.x, mid, b.x, mid, b.x, b.y)
    }
}

/** 以某一点为中心摆放。 */
private fun Modifier.centered(p: Offset) = layout { measurable, constraints ->
    val c = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(constraints.maxWidth, constraints.maxHeight) { c.place((p.x - c.width / 2f).roundToInt(), (p.y - c.height / 2f).roundToInt()) }
}

/** 左边从某一点开始，上下居中。 */
private fun Modifier.beside(p: Offset) = layout { measurable, constraints ->
    val room = (constraints.maxWidth - p.x.roundToInt()).coerceAtLeast(0)
    val c = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = room))
    layout(constraints.maxWidth, constraints.maxHeight) { c.place(p.x.roundToInt(), (p.y - c.height / 2f).roundToInt()) }
}

/** 竖屏的河：听到、想、去哪找、接管、出声，对应网页 River.tsx。timeMs 只在绘制时读，不带动重组。 */
@Composable
internal fun FlowVerticalRiverStage(
    record: FlowRecord?,
    timeMs: () -> Float,
    listeningNames: List<String>,
    activeOnlineSources: List<String> = emptyList(),
    serverNowMs: () -> Long = System::currentTimeMillis,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = !ValueAnimator.areAnimatorsEnabled(),
) {
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    val tabActive = LocalTabActive.current
    val brand by com.trackferry.nativeapp.core.BrandCatalog.state.collectAsState()
    val current by rememberUpdatedState(record)
    val time by rememberUpdatedState(timeMs)
    val lanes = remember(activeOnlineSources, record?.id, record?.hitSourceKey, record?.probes) { buildFlowLanes(activeOnlineSources, record) }
    val hit = record?.let { r -> lanes.indexOfFirst { it.first == r.hitSourceKey } } ?: -1

    val light by remember { derivedStateOf { current?.let { flowLight(it, time()) } ?: FlowLight(0f, 0f, 0f, 0f) } }
    val arrived by remember { derivedStateOf { light.into > 0.9f } }
    val sounding by remember { derivedStateOf { light.trunk >= 1f && current?.let { !it.open || it.phase == "playing" } == true } }
    val landed by remember { derivedStateOf { light.trunk >= 1f } }
    val answered by remember { derivedStateOf { current?.isNative == true && light.out >= 1f } }
    val step by remember {
        derivedStateOf {
            val r = current ?: return@derivedStateOf null
            val since = time() - r.heardMs - r.lookupMs
            if (r.isNative) null else r.steps.lastOrNull { it.atMs <= since && it.atMs <= r.takeoverMs }
        }
    }

    BoxWithConstraints(modifier.testTag("flow.river")) {
        val density = LocalDensity.current
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val u = with(density) { layout.hairlineDp.toPx() }
        val map = remember(w, h, lanes.size, u) {
            with(density) { FlowMap(w, h, lanes.size, layout.flowPortDp.toPx(), layout.flowRailDp.toPx(), layout.space3xlDp.toPx()) }
        }
        val laneWidth = with(density) { (if (map.lanes.size > 1) map.lanes[1].x - map.lanes[0].x else w).toDp() }

        var seconds by remember { mutableFloatStateOf(0f) }
        var fish by remember { mutableStateOf(Offset.Unspecified) }
        var face by remember { mutableFloatStateOf(1f) }
        val hitNow by rememberUpdatedState(hit)
        // 离开这一页就停帧，不在后台耗电。
        LaunchedEffect(tabActive, map, reducedMotion) {
            if (!tabActive || reducedMotion) return@LaunchedEffect
            var last = 0L
            var speed = Offset.Zero
            while (true) withFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceIn(0f, 0.05f)
                last = now
                seconds = (seconds + dt) % 3600f
                val want = fishTarget(map, light, hitNow, current?.isNative == true, sounding, seconds, u)
                if (fish == Offset.Unspecified) fish = want
                val om = 4.6f
                val away = fish - want
                val tmp = (speed + away * om) * dt
                val decay = exp(-om * dt)
                speed = (speed - tmp * om) * decay
                fish = want + (away + tmp) * decay
                if (abs(speed.x) > 26f * u) face += ((if (speed.x < 0f) -1f else 1f) - face) * (1f - exp(-dt * 5f))
            }
        }

        val bed = palette.teal.copy(alpha = if (palette.isDark) 0.2f else 0.3f)
        val dust = palette.teal.copy(alpha = if (palette.isDark) 0.42f else 0.5f)
        val gold = palette.stone
        val pale = palette.teal
        Canvas(Modifier.fillMaxSize()) {
            val l = light
            val sec = if (reducedMotion) 0f else seconds
            // 河床与两端的小口
            val all = listOf(map.hear, map.trunk) + map.into + map.out
            all.forEach { drawPath(it.path, bed, style = Stroke(1.2f * u, cap = StrokeCap.Round)) }
            (map.into.map { it.at(1f) } + map.out.map { it.at(0f) }).forEach { drawCircle(dust, 2f * u, it) }
            // 没有事的时候整条河也在流
            val calm = current == null
            all.forEach { glints(it, 0f, 1f, dust, sec, u, if (calm) 16 else 8, if (calm) 0.045f else 0.028f, 0.018f, 1.2f) }

            val r = current
            if (r != null) {
                flow(map.hear, l.hear, gold, sec, u, 0.85f)
                // 问过但没用上的来源也留下淡淡的线，出错的是红的
                lanes.forEachIndexed { i, (key, _) ->
                    val probe = r.probes.firstOrNull { it.sourceKey == key }
                    if (i != hit && probe?.asked == true) quiet(map.into[i], if (r.decided) l.into else l.hear, if (probe.trouble) palette.bad else pale, sec, u)
                }
                if (hit in lanes.indices) {
                    val color = if (r.isNative) pale else gold
                    flow(map.into[hit], l.into, color, sec, u, 1f)
                    flow(map.out[hit], l.out, color, sec, u, 1f)
                }
                flow(map.trunk, l.trunk, gold, sec, u, 1f)
            }

            // 想事情的水纹
            for (i in 0..1) {
                val f = (sec * 0.2f + i / 2f) % 1f
                val rx = (14f + f * 44f) * u
                val ry = rx * 0.38f
                drawOval(pale.copy(alpha = 0.34f * (1f - f)), Offset(map.mind.x - rx, map.mind.y + 14f * u - ry), Size(rx * 2f, ry * 2f), style = Stroke(1.2f * u))
            }

            // 耳朵：手动点播时没有在听，波纹保持平静
            val hearing = r != null && !r.isPush && l.hear > 0f && l.hear < 1f
            val ears = listeningNames.isNotEmpty()
            for (i in 0 until 25) {
                val z = (i - 12) / 12f
                val round = exp(-z * z * 2.2f)
                val v = 0.5f + 0.5f * sin(sec * (if (hearing) 6.4f else 1.4f) + i * 1.7f) * sin(sec * (if (hearing) 4.3f else 0.9f) + i * 0.83f)
                val tall = ((if (hearing) 5f + 24f * v else if (ears) 3f + 8f * v else 3f) * round + 1f) * u / 2f
                val x = map.ear.x + (i - 12) * 3.8f * u
                drawLine(if (hearing) gold else palette.ink.copy(alpha = if (ears) 0.74f else 0.34f), Offset(x, map.ear.y - tall), Offset(x, map.ear.y + tall), 1.8f * u, StrokeCap.Round)
            }

            // 出声：音箱四周的声纹
            if (sounding) {
                val inner = layout.flowSpeakerDp.toPx() / 2f + 5f * u
                for (i in 0..56) {
                    val a = 2f * PI.toFloat() * i / 57f
                    val v = abs(sin(sec * 1.8f + i * 0.61f) * sin(sec * 1.1f + i * 0.27f) + 0.35f * sin(sec * 3.1f + i * 1.3f))
                    val dir = Offset(cos(a), sin(a))
                    drawLine(gold.copy(alpha = 0.85f), map.speaker + dir * inner, map.speaker + dir * (inner + (2f + 8f * v) * u), 1.8f * u, StrokeCap.Round)
                }
            }
        }

        // 顶上：谁说的，或者谁点的
        val aside = with(density) { layout.flowAsideDp.toPx() }
        Label(
            title = when {
                record == null -> if (listeningNames.isNotEmpty()) "正在听" else "没有在听"
                record.isPush -> if (record.auto) "自动接着放" else "手动点播"
                else -> record.device
            },
            note = when {
                record == null -> listeningNames.take(2).joinToString("、")
                record.isPush -> record.by.ifBlank { record.listName }
                record.isTry -> ""
                else -> String.format(Locale.US, "%.1f 秒听到", record.heardMs / 1000f)
            },
            modifier = Modifier.beside(Offset(map.ear.x + aside, map.ear.y)),
        )
        Label(
            title = if (record != null && !record.isPush && record.decided && arrived) "${record.lookupMs} ms 想好" else "TrackFerry",
            modifier = Modifier.beside(Offset(map.mind.x + aside, map.mind.y)),
        )

        // 来源：图标正好在线的两头中间，名字压在线上
        lanes.forEachIndexed { i, (key, label) ->
            val here = i == hit && arrived
            val dim = if (arrived && i != hit) 0.5f else 1f
            val trouble = record?.probes?.any { it.sourceKey == key && it.trouble } == true
            Box(Modifier.centered(map.lanes[i]).alpha(dim).testTag("flow.lane.$key")) {
                val shape = RoundedCornerShape(layout.trackCoverRadiusDp)
                if (here && record != null && !record.isNative) {
                    Box {
                        CoverArtwork(
                            artwork = record.artwork, size = layout.chipHeightDp, cornerRadius = layout.trackCoverRadiusDp, coverUrl = record.coverUrl,
                            modifier = Modifier.border(layout.hairlineDp, gold, shape),
                        )
                        Box(
                            Modifier.align(Alignment.BottomEnd).graphicsLayer { translationX = size.width * 0.3f; translationY = size.height * 0.3f }
                                .clip(RoundedCornerShape(layout.spaceSmDp)).background(palette.bg).padding(layout.space2xsDp),
                        ) { SourceBadgeIcon(source = key, origin = record.hitOrigin.ifBlank { null }, size = layout.space3xlDp) }
                    }
                } else {
                    SourceBadgeIcon(
                        source = key, size = if (lanes.size > 6) layout.folderRowIconDp else layout.nowBarCoverSizeDp,
                        modifier = if (trouble) Modifier.border(layout.folderArtGapDp, palette.bad, shape) else if (here) Modifier.border(layout.folderArtGapDp, pale, shape) else Modifier,
                    )
                }
            }
            Text(
                text = if (here && !record?.hitOrigin.isNullOrBlank()) record!!.hitSourceName else label,
                color = if (here) palette.inkBright else if (trouble) palette.bad else palette.ink2,
                fontSize = if (here) DesignTokens.TypeSize.caption else DesignTokens.TypeSize.dockLabel,
                fontWeight = if (here) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .centered(map.lanes[i].let { Offset(it.x, it.y + with(density) { layout.flowNameDropDp.toPx() }) })
                    .alpha(dim)
                    .widthIn(max = if (here) maxOf(laneWidth, layout.announceTileDp) else laneWidth)
                    .clip(RoundedCornerShape(layout.trackCoverRadiusDp))
                    .background(palette.bg.copy(alpha = if (here) 0.86f else 0.6f))
                    .padding(horizontal = layout.spaceSmDp, vertical = layout.hairlineDp),
            )
        }

        // 接管：走到哪一步
        Text(
            text = step?.let { String.format(Locale.US, "%.1f　%s", it.atMs / 1000f, it.label) } ?: "接管",
            color = if (step?.ok == false) palette.bad else if (step != null) palette.inkBright else palette.ink2,
            fontSize = DesignTokens.TypeSize.caption,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .centered(map.gate)
                .clip(RoundedCornerShape(layout.space3xlDp))
                .background(palette.elevated2)
                .border(layout.folderLineThinDp, if (step != null) gold.copy(alpha = 0.45f) else palette.lineSoft, RoundedCornerShape(layout.space3xlDp))
                .padding(horizontal = layout.space3xlDp, vertical = layout.spaceSmDp)
                .testTag("flow.gate"),
        )

        // 音箱
        Box(Modifier.centered(map.speaker), contentAlignment = Alignment.Center) {
            if (landed && record != null) {
                CoverArtwork(artwork = record.artwork, size = layout.flowSpeakerDp, cornerRadius = layout.flowSpeakerDp / 2, coverUrl = record.coverUrl)
            } else {
                Box(
                    Modifier.size(layout.flowSpeakerDp).clip(RoundedCornerShape(layout.flowSpeakerDp / 2)).background(palette.elevated2)
                        .border(layout.hairlineDp, if (answered) pale else palette.line, RoundedCornerShape(layout.flowSpeakerDp / 2)),
                    contentAlignment = Alignment.Center,
                ) {
                    SvgPathIcon(
                        pathData = "M7 3h10a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zm5 12.5a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5z",
                        tint = palette.ink2, size = layout.space4xlDp,
                    )
                }
            }
        }
        // 显示到秒，独立于河面动画。关动画仍要走时，离开页面或暂停就不用再读时钟。
        val ticking = tabActive && landed && record?.open == true && record.phase == "playing"
        val readClock by rememberUpdatedState(serverNowMs)
        val now = remember(ticking, record?.id) {
            mutableLongStateOf(if (ticking) serverNowMs() else 0L)
        }
        LaunchedEffect(now) {
            while (ticking) {
                delay(1000L)
                now.longValue = readClock()
            }
        }
        val spoken by remember(now) {
            derivedStateOf {
                val r = current ?: return@derivedStateOf ""
                when {
                    answered -> "由小爱回答"
                    !landed -> if (r.pending && step?.label == "推送音频") "等音箱来取歌" else ""
                    r.open && r.phase.isNotEmpty() -> {
                        val at = r.elapsedMs + if (r.phase == "playing") (now.longValue - r.phaseAtMs).coerceAtLeast(0L) else 0L
                        val said = if (r.phase == "playing") "" else "${flowPhaseText[r.phase].orEmpty()} "
                        said + clock(if (r.durationMs > 0) min(at, r.durationMs) else at) + if (r.durationMs > 0) " / ${clock(r.durationMs)}" else ""
                    }
                    else -> String.format(Locale.US, "%.1f 秒出声", r.landedMs / 1000f)
                }
            }
        }
        Label(
            title = if (record == null || record.device == "试一句") "音箱" else record.device,
            note = spoken,
            modifier = Modifier.beside(Offset(map.speaker.x + aside, map.speaker.y)),
        )

        Image(
            painter = com.trackferry.nativeapp.core.rememberBrandHeroPainter(animate = tabActive && !reducedMotion),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(layout.flowFishDp).graphicsLayer {
                val p = if (reducedMotion || fish == Offset.Unspecified) fishTarget(map, light, hit, record?.isNative == true, sounding, 0f, u) else fish
                translationX = p.x - size.width / 2f
                translationY = p.y - size.height / 2f
                scaleX = if (brand.isSwim && !reducedMotion) face else 1f
                rotationZ = if (reducedMotion) 0f else sin(seconds * 1.5f) * 3f
            },
        )
    }
}

private fun clock(ms: Long) = String.format(Locale.US, "%d:%02d", ms / 60_000L, ms / 1000L % 60L)

@Composable
private fun Label(title: String, note: String = "", modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    Column(modifier) {
        Text(title, color = palette.inkBright, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (note.isNotBlank()) Text(note, color = palette.ink2, fontSize = DesignTokens.TypeSize.dockLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 小鱼跟着这句话走；到了就绕着音箱游。 */
private fun fishTarget(map: FlowMap, l: FlowLight, hit: Int, native: Boolean, sounding: Boolean, sec: Float, u: Float): Offset {
    val rest = map.mind + Offset(-58f + sin(sec * 0.45f) * 6f, -6f + cos(sec * 0.62f) * 5f) * u
    return when {
        l.trunk >= 1f || (native && l.out >= 1f) -> {
            // 停在不挡线的那一边：接管的线从左上来，小爱的线从右上来
            val a = (if (native) -2.2f else -0.95f) + 0.18f * sin(sec * if (sounding) 0.3f else 0.14f)
            map.speaker + Offset(cos(a) * 62f, sin(a) * 56f) * u
        }
        l.trunk > 0f -> map.trunk.at(l.trunk * 0.92f)
        hit < 0 -> rest
        l.out > 0f -> map.out[hit].at(l.out * 0.8f)
        l.into > 0f -> map.into[hit].at(l.into * 0.8f)
        else -> rest
    }
}

/** 水里的碎光：顺着河道漂，各有各的快慢和偏离，每次画都从同样的种子算出来。 */
private fun DrawScope.glints(reach: FlowReach, from: Float, to: Float, color: Color, sec: Float, u: Float, count: Int, pace: Float, dash: Float, width: Float) {
    for (i in 0 until count) {
        val x = (i * 0.618034f + 0.137f + sec * pace * (0.6f + 0.8f * (i * 0.324718f % 1f))) % 1f
        if (x < from || x > to) continue
        val aside = (i * 0.754878f % 1f + i * 0.569840f % 1f - 1f) * 1.1f + 0.3f * sin(x * 9f + sec * 0.9f + i)
        val way = reach.measure.getTangent(x * reach.length)
        val p = reach.at(x) + Offset(-way.y, way.x) * (aside * 5f * u)
        drawLine(color, p, p + way * min(dash * reach.length, (to - x) * reach.length), width * u, StrokeCap.Round)
    }
}

private fun DrawScope.quiet(reach: FlowReach, f: Float, color: Color, sec: Float, u: Float) {
    if (f <= 0f) return
    val p = reach.slice(0f, f)
    drawPath(p, color.copy(alpha = 0.07f), style = Stroke(10f * u, cap = StrokeCap.Round))
    drawPath(p, color.copy(alpha = 0.42f), style = Stroke(1.3f * u, cap = StrokeCap.Round))
    glints(reach, 0f, f, color.copy(alpha = 0.6f), sec, u, 20, 0.07f, 0.022f, 1.5f)
}

/** 亮着的水：一层柔光、一根线，许多细碎的光顺流而下。 */
private fun DrawScope.flow(reach: FlowReach, f: Float, color: Color, sec: Float, u: Float, power: Float) {
    if (f <= 0f) return
    val lit = reach.slice(0f, f)
    drawPath(lit, color.copy(alpha = 0.12f * power), style = Stroke(14f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(lit, color.copy(alpha = 0.95f * power), style = Stroke(1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    glints(reach, 0f, f, color.copy(alpha = 0.25f + 0.65f * power), sec, u, 26, 0.13f, 0.03f, 1.7f)
}
