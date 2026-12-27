package com.trackferry.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The easing used for everything that arrives: quick to start, long and soft to settle. */
internal val Settle = CubicBezierEasing(.16f, 1f, .3f, 1f)

/** 与 tween 的默认缓动和 Reverse 往返一致，时间只在绘制时读取。 */
internal fun reverseTween(t: Float, duration: Float): Float {
    val phase = (t / duration) % 2f
    return androidx.compose.animation.core.FastOutSlowInEasing.transform(if (phase <= 1f) phase else 2f - phase)
}

/** Seconds since this was first shown, ticking every frame while [running]; still otherwise. */
@Composable
internal fun rememberClock(running: Boolean, video: Boolean = false, indicator: Boolean = false): MutableFloatState {
    val t = remember { mutableFloatStateOf(0f) }
    val calm = !LocalGlassEffects.current
    MotionTick(running && (!calm || indicator), video = video) { dt -> t.floatValue += dt }
    return t
}

/**
 * The fish of the brand, swimming: a slow rise and fall with the body tilting along, and now and
 * then a glint of light along the name. Only layer properties change, so it costs one small redraw.
 */
@Composable
internal fun LivingBrand(mark: Int = 39, text: Int = 21, running: Boolean = true) {
    val t = rememberClock(running)
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(rememberTvBrandPainter(animate = running), contentDescription = null, modifier = Modifier.size(mark.dp).graphicsLayer {
            val s = t.floatValue
            translationY = sin(s * 2f * PI.toFloat() / 3.6f) * 1.6.dp.toPx()
            translationX = sin(s * 2f * PI.toFloat() / 7.2f) * 1.2.dp.toPx()
            rotationZ = cos(s * 2f * PI.toFloat() / 3.6f) * 4f
        })
        // 只有扫光经过的 0.7 秒需要隔离文字。其余时间鱼在动，文字不订阅每一帧。
        val glint by remember(t) { derivedStateOf { t.floatValue % 9f < .7f } }
        val shine = if (running && LocalGlassEffects.current && glint) {
            Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
                val w = size.width
                val beam = Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = .85f), Color.Transparent),
                    Offset(-w * .22f, 0f), Offset(w * .22f, size.height))
                onDrawWithContent {
                    drawContent()
                    val x = -w * .4f + w * 1.8f * ((t.floatValue % 9f) / .7f)
                    translate(x) { drawRect(beam, Offset(-x, 0f), size, blendMode = BlendMode.SrcAtop) }
                }
            }
        } else Modifier
        Text("TrackFerry", shine, color = Ink, fontSize = text.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.55).sp)
    }
}

/**
 * Arrival in order: each part rises a little and fades in, [order] steps after the first, all
 * driven by one shared progress so scrolling back never plays it again.
 */
internal fun Modifier.rise(progress: Animatable<Float, *>, order: Int): Modifier = graphicsLayer {
    val p = ((progress.value - order * .09f) / .55f).coerceIn(0f, 1f)
    val e = Settle.transform(p)
    alpha = e
    translationY = (1f - e) * 28.dp.toPx()
}

/** A slow breath for a cover while music plays; it settles back to rest otherwise. */
@Composable
internal fun rememberBreath(playing: Boolean): MutableFloatState {
    val breath = remember { mutableFloatStateOf(1f) }
    val calm = !LocalGlassEffects.current
    val from = remember(playing, calm) { breath.floatValue }
    var t by remember(playing, calm) { mutableFloatStateOf(0f) }
    LaunchedEffect(playing, calm) {
        if (!playing || calm) androidx.compose.animation.core.animate(from, 1f, animationSpec = tween(600)) { v, _ -> breath.floatValue = v }
    }
    MotionTick(playing && !calm) { dt ->
        t += dt
        val wave = 1f + .009f * (1f - cos(t * 2f * PI.toFloat() / 6.2f))
        breath.floatValue = if (t < 1f) from + (wave - from) * t else wave
    }
    return breath
}

/** 缓冲等待时的液态水光环 + 细水波脉冲，与网页端同源的深海暖金质感。 */
internal fun Modifier.liquidHalo(active: Boolean): Modifier = composed {
    if (!active) return@composed this
    val t = rememberClock(true)
    val calm = !LocalGlassEffects.current
    drawWithCache {
        val r = size.minDimension / 2f - 2.dp.toPx()
        val ring = Brush.sweepGradient(
            0.00f to Color.Transparent,
            0.42f to Color.Transparent,
            0.62f to FishLow.copy(alpha = .28f),
            0.80f to FishLow.copy(alpha = .82f),
            0.94f to Accent,
            0.99f to Color(0xFFFFF6DA),
            1.00f to Color.Transparent,
        )
        val stroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
        val thin = Stroke(width = 1.dp.toPx())
        onDrawWithContent {
            drawContent()
            if (r <= 0f) return@onDrawWithContent
            val angle = if (calm) 0f else (t.floatValue * 265f) % 360f
            rotate(angle) { drawCircle(ring, r, style = stroke) }
            if (!calm) {
                val pulse = (t.floatValue % 2.2f) / 2.2f
                val eased = Settle.transform(pulse)
                drawCircle(FishLow.copy(alpha = .42f * (1f - eased)), r * (.96f + .44f * eased), style = thin)
            }
        }
    }
}

/**
 * The opening: out of the dark a light gathers, the fish surfaces and a band of light crosses it,
 * a line of light runs out to both sides, the name rises, and it all dissolves into the app,
 * which has been loading underneath the whole time. About 1.8 seconds, once per launch.
 */
@Composable
internal fun Intro(done: () -> Unit) {
    val p = remember { Animatable(0f) }
    val out = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        p.animateTo(1f, tween(1350, easing = androidx.compose.animation.core.LinearEasing))
        out.animateTo(1f, tween(520, easing = Settle))
        done()
    }
    fun seg(a: Float, b: Float) = Settle.transform(((p.value - a) / (b - a)).coerceIn(0f, 1f))
    Box(Modifier.fillMaxSize().graphicsLayer {
        alpha = 1f - out.value
        val s = 1f + .05f * out.value
        scaleX = s; scaleY = s
    }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Backdrop)
            val g = seg(0f, .6f)
            drawRect(Brush.radialGradient(listOf(Teal.copy(alpha = .22f * g), Color.Transparent), Offset(size.width * .46f, size.height * .46f), size.width * (.25f + .2f * g)))
            drawRect(Brush.radialGradient(listOf(Accent.copy(alpha = .16f * g), Color.Transparent), Offset(size.width * .56f, size.height * .54f), size.width * (.18f + .16f * g)))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(112.dp).graphicsLayer {
                val e = seg(.08f, .62f)
                alpha = e
                val s = .82f + .18f * e
                scaleX = s; scaleY = s
                translationY = (1f - e) * 26.dp.toPx()
                rotationZ = (1f - e) * -8f
                compositingStrategy = CompositingStrategy.Offscreen
            }.drawWithContent {
                drawContent()
                val sweep = ((p.value - .42f) / .4f).coerceIn(0f, 1f)
                if (sweep in .001f..0.999f) {
                    val x = -size.width * .5f + size.width * 2f * sweep
                    drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = .9f), Color.Transparent),
                        Offset(x - size.width * .25f, 0f), Offset(x + size.width * .1f, size.height)), blendMode = BlendMode.SrcAtop)
                }
            }) { Image(rememberTvBrandPainter(animate = true), null, Modifier.fillMaxSize()) }
            Box(Modifier.height(28.dp))
            Text("TrackFerry", Modifier.graphicsLayer {
                val e = seg(.45f, 1f)
                alpha = e
                translationY = (1f - e) * 14.dp.toPx()
            }, color = Ink, fontSize = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
            // The line of light runs out from the middle, between the name and the line under it.
            Canvas(Modifier.padding(top = 14.dp).width(560.dp).height(2.dp)) {
                val half = size.width / 2 * seg(.35f, .95f)
                if (half > 0f) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Teal.copy(alpha = .8f), Accent, Teal.copy(alpha = .8f), Color.Transparent),
                    startX = size.width / 2 - half, endX = size.width / 2 + half),
                    Offset(size.width / 2 - half, 0f), androidx.compose.ui.geometry.Size(half * 2, 1.2.dp.toPx()))
            }
            Text("把家里的音乐，送到每一处", Modifier.padding(top = 12.dp).graphicsLayer { alpha = seg(.62f, 1f) * .7f },
                color = Ink, fontSize = 15.sp, letterSpacing = 3.sp)
            Box(Modifier.width(1.dp))
        }
    }
}
