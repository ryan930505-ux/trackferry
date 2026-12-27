package com.trackferry.tv

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

internal enum class StageScene(override val id: String, override val label: String) : StageChoice {
    Lake("lake", "暮湖"), Aurora("aurora", "流光"), Paper("paper", "留白"),
}

@Composable
internal fun PlayerScene(scene: StageScene, cover: Bitmap?, tone: Color, playing: Boolean, modifier: Modifier = Modifier, sample: Boolean = true) {
    if (scene == StageScene.Aurora) {
        AmbientStage(cover, tone, playing, modifier, focus = Offset(.25f, .46f), sample = sample)
        return
    }
    val wash = remember(tone) { enrichStageTone(tone) }
    val light = rememberUpdatedState(wash)
    DisposableEffect(light) { PageLight.wash = light; onDispose {} }
    val lake = scene == StageScene.Lake
    val shimmer = remember { mutableFloatStateOf(0f) }
    MotionTick(playing && lake && LocalGlassEffects.current, interval = 80_000_000L, sample = sample, maxStep = 130_000_000L) { dt ->
        shimmer.floatValue += dt
    }
    if (!lake) {
        Box(modifier.fillMaxSize().drawWithCache {
            val radius = size.maxDimension.coerceAtLeast(1f)
            val cool = Brush.radialGradient(listOf(spectral(tone, 0f).copy(.08f), Color.Transparent),
                Offset(size.width * .24f, size.height * .38f), radius * .58f)
            val warm = Brush.radialGradient(listOf(spectral(tone, 1f).copy(.036f), Color.Transparent),
                Offset(size.width * .25f, size.height * .74f), radius * .43f)
            onDrawBehind { drawRect(StageVoid); drawRect(cool); drawRect(warm) }
        })
        return
    }
    val waves by produceState<Pair<ImageBitmap, ImageBitmap>?>(null) {
        value = withContext(Dispatchers.Default) { LakeWater.phases }
    }
    Box(modifier.fillMaxSize().drawWithCache {
        val d = size.minDimension.coerceAtLeast(1f)
        val moon = Offset(size.width * MOON_X, size.height * .295f)
        val sky = Brush.verticalGradient(0f to lerp(StageVoid, wash, .16f), .46f to lerp(StageVoid, wash, .32f),
            .59f to lerp(StageVoid, wash, .48f), .62f to lerp(StageVoid, wash, .63f),
            .63f to lerp(StageVoid, wash, .43f), .78f to lerp(StageVoid, wash, .21f), 1f to StageVoid)
        val air = Brush.radialGradient(listOf(shiftHue(wash, 36f).copy(.45f), Color.Transparent),
            Offset(size.width * .24f, size.height * .43f), d * .66f)
        val halo = Brush.radialGradient(0f to Accent.copy(.65f), .13f to Accent.copy(.22f),
            .44f to Accent.copy(.07f), 1f to Color.Transparent, center = moon, radius = d * .26f)
        val dusk = Brush.radialGradient(listOf(Accent.copy(.2f), Color.Transparent), Offset(moon.x, size.height * .62f), d * .54f)
        onDrawBehind {
            drawRect(sky)
            drawRect(air)
            drawRect(dusk)
            drawCircle(halo, d * .26f, moon)
            drawCircle(Color(0xFFFFE7B2), d * .014f, moon)
        }
    }) {
        val water = waves ?: return@Box
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.38f).graphicsLayer().drawWithCache {
            val dst = IntSize(size.width.toInt(), size.height.toInt())
            onDrawBehind {
                drawImage(water.first, dstSize = dst)
                drawImage(water.second, dstSize = dst, alpha = .5f - .5f * cos(shimmer.floatValue * 1.35f))
            }
        })
    }
}

private const val MOON_X = .895f

/** WaterStage.hlsl 的透视、三层波峰和月光柱。只算两张透明小图（共 336 KiB），底色透过来，换歌不用重算。 */
internal object LakeWater {
    private const val W = 384
    private const val H = 112
    val phases by lazy { render(0f) to render(1.35f) }

    private fun render(time: Float): ImageBitmap {
        val pixels = IntArray(W * H)
        for (row in 0 until H) {
            val depth = row.toFloat() / H
            val z = 1f / (depth + .055f)
            val amp = .8f + 14.2f * depth.pow(.75f)
            for (column in 0 until W) {
                val x = column.toFloat() / W
                val u = (x - .5f) * 2.84f * z
                val nx = .5f * sin(u * 3.1f + z * 1.3f + time * .9f) + .26f * sin(u * 7.3f - z * 2.1f - time * 1.25f) +
                    .12f * sin(u * 13.7f + z * 4.4f + time * 1.8f)
                val ny = .6f * sin(z * 5.2f - time * 1.35f + u * .8f) + .3f * sin(z * 9.6f - time * 2 - u * 2.6f) +
                    .14f * sin(z * 17 - time * 2.7f + u * 5)
                val beam = exp(-abs((x - MOON_X) * 960 + nx * amp * 1.2f) / (7 + depth * 26)) *
                    exp(-depth * 3) * (.23f + .66f * maxOf(ny, 0f))
                val crest = maxOf(0f, ny).pow(6) * (1 - depth) * .12f
                val alpha = (beam + crest + if (row == 0) .10f else 0f).coerceIn(0f, 1f)
                val rgb = if (beam > crest) 0xFFCA76 else 0xC4E7EC
                pixels[row * W + column] = ((alpha * 255).toInt() shl 24) or rgb
            }
        }
        return Bitmap.createBitmap(pixels, W, H, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}
