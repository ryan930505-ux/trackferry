package com.trackferry.nativeapp.stage

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.model.RouteKind
import com.trackferry.nativeapp.model.PerformanceTier
import kotlin.math.pow

private data class RipplePoint(val x: Float, val y: Float, val bornTime: Float)

/** 第一张图还没算好时的颜色：主题形象后面垫的那层上蓝下暖。 */
private val PlainWater = WaterField.of(IntArray(16 * 16), 16, cutout = true)

/**
 * 水线的高度，同网页 `Stage.tsx`：此刻页贴着封面（没歌时是小鱼）的底边，其他页退到 86% 处，把上面留给内容。
 * [away] 从 0（此刻）到 1（其他页）；横屏矮窗没有封面，沿用原来的 18.5%。
 */
internal fun waterlineAt(height: Float, raftBottom: Float?, away: Float): Float {
    val home = raftBottom?.takeIf { it > 0f && it < height } ?: (height * 0.185f)
    return home + (height * 0.86f - home) * away
}

/**
 * 精确对齐 `web/src/stage/shader.ts` 与 PWA 真实截图的 AGSL 水面着色器（API 33+）：
 * - 夜渡深青：清透深青水面梯度、左侧柔和月影光柱、水面横向波光、封面正下方水波折射倒影；
 * - 玄墨纯黑：克制暗室底色、静谧水线微光；
 * - 晨雾青 / 暖宣纸：通透柔白日光水面与淡淡水纹，绝不暗沉发灰。
 */
private const val WATER_AGSL = """
uniform float2 uRes;
uniform float uT;
uniform float uH;
uniform float uLight;
uniform float uSkyMix;
uniform float3 uBase;
uniform shader uFA;
uniform shader uFB;
uniform float uMix;
uniform float2 uStone;
uniform float2 uCoverCenter;
uniform float3 uRip0;
uniform float3 uRip1;
uniform float3 uRip2;

float warm() {
    return smoothstep(0.0, 0.04, uBase.r - uBase.b);
}

float3 sat(float3 c, float s) {
    float l = dot(c, float3(0.3, 0.59, 0.11));
    return max(mix(float3(l), c, s), 0.0);
}

// 图的颜色事先模糊成 48 见方的一小块（WaterField），换图时从上一张慢慢过渡到这一张
float3 tint(float2 m) {
    float3 to = uFB.eval(m * 48.0).rgb;
    if (uMix >= 1.0) return to;
    return mix(float3(uFA.eval(m * 48.0).rgb), to, smoothstep(0.1, 0.9, uMix));
}

float hash(float2 p) {
    return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453);
}

float3 air(float2 px) {
    float2 u = px / max(uRes, float2(1.0));
    float t = uT * 0.045;
    float2 drift = 0.13 * float2(
        sin(u.y * 2.6 + t * 2.1) + 0.5 * sin(u.y * 5.1 - t * 1.7),
        cos(u.x * 2.2 - t * 1.6) + 0.5 * sin(u.x * 4.4 + t * 1.9)
    );
    float2 m = clamp(mix(float2(0.5), u + drift, 0.72), 0.0, 1.0);
    float3 raw = tint(m);
    float3 c = sat(raw, 1.55);
    float l = dot(c, float3(0.3, 0.59, 0.11));
    c *= 0.52 / (0.16 + l * 1.15);
    float3 darkAir = c * uSkyMix + uBase;

    float3 vivid = sat(raw, 1.7);
    float rl = dot(vivid, float3(0.3, 0.59, 0.11));
    float3 hue = (vivid - float3(rl)) / max(rl + 0.22, 0.32);
    float3 dayAir = clamp(uBase + hue * uSkyMix * mix(0.62, 0.30, warm()), 0.0, 1.0);
    return mix(darkAir, dayAir, uLight);
}

float3 sky(float2 px) {
    float3 c = air(px);
    float y = px.y / max(uH, 1.0);
    float3 darkSky = c * mix(0.50, 1.06, smoothstep(-0.1, 1.0, y));
    float3 daySky = mix(
        c * mix(float3(0.895, 0.955, 0.985), float3(0.985, 0.955, 0.90), warm()),
        mix(c, float3(1.0), 0.66),
        pow(smoothstep(-0.15, 1.0, y), 1.30)
    );
    c = mix(darkSky, daySky, uLight);

    // 封面周边微弱氛围光晕
    float2 cm = (px - uCoverCenter) / max(uRes.x * 0.28, 1.0);
    c += air(uCoverCenter) * 0.42 * exp(-dot(cm, cm) * 1.6) * (1.0 - uLight * 0.85);

    // 水天线柔光雾带
    c += mix(air(float2(px.x, uH)) * 0.42, float3(1.0) * 0.22, uLight) * exp(-abs(px.y - uH) / 48.0);

    // 左侧明月 / 晴昼日轮
    float2 s = px - uStone;
    float r = length(s);
    float core = smoothstep(9.5, 4.8, length(s * float2(0.92, 1.18)));
    float halo = 0.36 * exp(-r / 18.0) + 0.14 * exp(-r / 68.0);
    float3 darkStone = c + float3(0.96, 0.78, 0.36) * (1.28 * core + halo);
    float3 dayStone = c + float3(1.0, 0.92, 0.72) * (0.60 * halo) + float3(1.0, 0.99, 0.96) * (0.92 * core);
    c = mix(darkStone, min(dayStone, float3(1.0)), uLight);
    return c;
}

float2 addRipple(float2 px, float3 rip) {
    float age = uT - rip.z;
    if (rip.z < 0.0 || age < 0.0 || age > 4.8) return float2(0.0);
    float2 q = px - rip.xy;
    q.y *= 2.8;
    float r = length(q);
    float f = age * 155.0;
    float ring = sin((r - f) * 0.085) * exp(-pow((r - f) / 76.0, 2.0)) * exp(-age * 0.78) * smoothstep(0.0, 0.1, age);
    return normalize(q + float2(0.001, 0.001)) * ring * 4.6;
}

half4 main(float2 px) {
    float3 c;
    if (px.y < uH) {
        c = sky(px);
    } else {
        float d = px.y - uH;
        float dn = d / max(uRes.y - uH, 1.0);
        float z = 1.0 / (dn + 0.055);
        float2 w = float2((px.x - uRes.x * 0.5) / max(uRes.y, 1.0) * z * 1.6, z);
        float t = uT;
        float2 n = float2(0.0);
        n.x += sin(w.x * 3.1 + w.y * 1.3 + t * 0.9) * 0.50
             + sin(w.x * 7.3 - w.y * 2.1 - t * 1.25) * 0.26
             + sin(w.x * 13.7 + w.y * 4.4 + t * 1.8) * 0.12;
        n.y += sin(w.y * 5.2 - t * 1.35 + w.x * 0.8) * 0.60
             + sin(w.y * 9.6 - t * 2.0 - w.x * 2.6) * 0.30
             + sin(w.y * 17.0 - t * 2.7 + w.x * 5.0) * 0.14;
        n += addRipple(px, uRip0);
        n += addRipple(px, uRip1);
        n += addRipple(px, uRip2);

        float amp = mix(0.9, 15.0, pow(dn, 0.75));
        float2 rp = float2(px.x + n.x * amp * 0.85, min(uH - d * 1.02 + n.y * amp * 1.15, uH - 0.5));
        c = sky(rp);

        float fres = mix(mix(0.88, 0.82, uLight), mix(0.45, 0.44, uLight), smoothstep(0.0, 0.9, dn));
        float3 edge = air(float2(px.x, uH));
        float3 darkWater = c * fres + air(float2(px.x, uH * 0.45)) * 0.14;
        float3 deep = air(float2(px.x, uH * 0.5)) * mix(float3(0.82, 0.915, 0.935), float3(0.94, 0.90, 0.83), warm());
        float3 dayWater = mix(deep, c * float3(0.985, 0.995, 1.0), fres);
        c = mix(darkWater, dayWater, uLight);

        // 封面正下方水波折射色彩倒影
        float coverDx = (px.x + n.x * amp * 0.9 - uCoverCenter.x) / max(uRes.x * 0.18, 1.0);
        float coverRefl = exp(-coverDx * coverDx * 1.8) * exp(-dn * 5.2) * (0.45 + 0.55 * max(n.y, 0.0));
        float3 coverTint = tint(float2(0.5, clamp(dn * 3.2, 0.0, 1.0)));
        c = mix(
            c + sat(coverTint, 1.35) * coverRefl * 0.24,
            mix(c, mix(c, coverTint, 0.18), coverRefl * 0.45),
            uLight
        );

        // 左侧月影 / 日光水面拉长波光光柱
        float beam = exp(-abs(px.x + n.x * amp * 1.25 - uStone.x) / (9.0 + dn * 28.0))
                   * exp(-dn * 2.65)
                   * (0.36 + 0.48 * max(n.y, 0.0));
        c = mix(
            c + float3(0.96, 0.80, 0.40) * beam * 1.08,
            min(c + float3(1.0, 0.97, 0.88) * beam * 0.82, float3(1.0)),
            uLight
        );

        // 水面横向波光闪动
        c += mix(edge * 0.96, float3(1.0) * 0.48, uLight) * pow(max(n.y * 0.66, 0.0), 5.0) * (1.0 - dn * 0.88);

        // 纵深衰减：深色底部沉静，浅色保持通透柔亮
        c *= mix(1.0, mix(0.66, 0.93, uLight), dn);

        // 水天线边缘镜面高光
        c += mix(edge * 0.58, float3(1.0) * 0.52, uLight) * exp(-d / 1.8);
    }

    float2 vig = (px / max(uRes, float2(1.0)) - 0.5) * float2(1.0, 0.85);
    c *= 1.0 - mix(0.14, 0.0, uLight) * pow(length(vig) * 1.35, 2.4);
    c += (hash(px + fract(uT)) - 0.5) * mix(0.012, 0.004, uLight);
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}
"""

/** 水面正在离开和正在换上的两张图的颜色。 */
private data class WaterFieldPair(val from: WaterField, val to: WaterField)

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun WaterField.asShader(): BitmapShader {
    val side = WaterField.SIDE
    return BitmapShader(Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        .apply { filterMode = BitmapShader.FILTER_MODE_LINEAR }
}

/** 着色器里 `air` 和 `sky` 在屏幕中线、静止时的颜色，给不逐帧画的简化水面用。[v] 是屏幕高度的几成。 */
internal class StillWater(private val field: WaterField, private val base: FloatArray, private val skyMix: Float, private val dark: Boolean) {
    private val warm = ramp(0f, 0.04f, base[0] - base[2])

    private fun sat(c: FloatArray, s: Float): FloatArray {
        val l = luma(c)
        return FloatArray(3) { (l + (c[it] - l) * s).coerceAtLeast(0f) }
    }

    private fun luma(c: FloatArray) = c[0] * 0.3f + c[1] * 0.59f + c[2] * 0.11f

    private fun air(v: Float): FloatArray {
        val raw = field.at(0.5f, 0.5f + (v - 0.5f) * 0.72f)
        if (dark) {
            val c = sat(raw, 1.55f)
            val k = 0.52f / (0.16f + luma(c) * 1.15f)
            return FloatArray(3) { c[it] * k * skyMix + base[it] }
        }
        val c = sat(raw, 1.7f)
        val l = luma(c)
        val k = skyMix * (0.62f - 0.32f * warm) / maxOf(l + 0.22f, 0.32f)
        return FloatArray(3) { (base[it] + (c[it] - l) * k).coerceIn(0f, 1f) }
    }

    /** 水线以上。 */
    fun sky(v: Float, line: Float): Color {
        val c = air(v)
        val y = v / line.coerceAtLeast(0.01f)
        if (dark) return color(c, 0.50f + 0.56f * ramp(-0.1f, 1f, y))
        val top = floatArrayOf(0.895f + 0.09f * warm, 0.955f, 0.985f - 0.085f * warm)
        val t = ramp(-0.15f, 1f, y).pow(1.3f)
        return color(FloatArray(3) { c[it] * top[it] * (1f - t) + (c[it] + (1f - c[it]) * 0.66f) * t })
    }

    /** 水线以下，[deep] 从水线的 0 到屏幕底的 1：映着上面的天，越深越暗。 */
    fun water(deep: Float, line: Float): Color {
        val up = sky((line - deep * (1f - line)).coerceAtLeast(0f), line)
        val fade = 0.88f - 0.43f * ramp(0f, 0.9f, deep)
        if (dark) {
            val far = air(line * 0.45f)
            val k = 1f - 0.34f * deep
            return color(floatArrayOf(up.red * fade + far[0] * 0.14f, up.green * fade + far[1] * 0.14f, up.blue * fade + far[2] * 0.14f), k)
        }
        val far = air(line * 0.5f)
        val low = floatArrayOf(0.82f + 0.12f * warm, 0.915f - 0.015f * warm, 0.935f - 0.105f * warm)
        val sky = floatArrayOf(up.red, up.green, up.blue)
        return color(FloatArray(3) { far[it] * low[it] * (1f - fade) + sky[it] * fade }, 1f - 0.07f * deep)
    }

    private fun color(c: FloatArray, k: Float = 1f) =
        Color((c[0] * k).coerceIn(0f, 1f), (c[1] * k).coerceIn(0f, 1f), (c[2] * k).coerceIn(0f, 1f))

    private fun ramp(from: Float, to: Float, x: Float): Float {
        val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Api33WaterStageCanvas(
    elapsedSecProvider: () -> Float,
    isDark: Boolean,
    skyMix: Float,
    baseR: Float,
    baseG: Float,
    baseB: Float,
    fields: WaterFieldPair,
    mix: () -> Float,
    ripples: List<RipplePoint>,
    lineProvider: (height: Float) -> Float,
    ferrying: Boolean,
) {
    val shader = remember { runCatching { RuntimeShader(WATER_AGSL) }.getOrNull() }
    val brush = remember(shader) { shader?.let { ShaderBrush(it) } }
    if (shader == null || brush == null) return
    remember(shader, fields) {
        shader.setInputShader("uFA", fields.from.asShader())
        shader.setInputShader("uFB", fields.to.asShader())
        fields
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        val waterLine = lineProvider(h)
        // 月影和封面光晕只跟着此刻页正在放的歌；其他时候移出画面，等于没有
        val far = -w * 100f

        shader.setFloatUniform("uRes", w, h)
        shader.setFloatUniform("uT", elapsedSecProvider())
        shader.setFloatUniform("uH", waterLine)
        shader.setFloatUniform("uLight", if (isDark) 0f else 1f)
        shader.setFloatUniform("uSkyMix", skyMix)
        shader.setFloatUniform("uBase", baseR, baseG, baseB)
        shader.setFloatUniform("uMix", mix())
        shader.setFloatUniform("uStone", if (ferrying) w * 0.032f else far, waterLine - 14f)
        shader.setFloatUniform("uCoverCenter", if (ferrying) w * 0.145f else far, waterLine - 34f)

        val r0 = ripples.getOrNull(0)
        val r1 = ripples.getOrNull(1)
        val r2 = ripples.getOrNull(2)
        shader.setFloatUniform("uRip0", r0?.x ?: 0f, r0?.y ?: 0f, r0?.bornTime ?: -10f)
        shader.setFloatUniform("uRip1", r1?.x ?: 0f, r1?.y ?: 0f, r1?.bornTime ?: -10f)
        shader.setFloatUniform("uRip2", r2?.x ?: 0f, r2?.y ?: 0f, r2?.bornTime ?: -10f)

        drawRect(brush = brush)
    }
}

@Composable
fun WaterStageBackground(
    /** 照着哪张图上色；颜色算好以前是主题形象那层底色。 */
    picture: WaterPicture,
    isActive: Boolean,
    performanceTier: PerformanceTier,
    modifier: Modifier = Modifier,
    enableRippleTap: Boolean = true,
    /** 此刻页封面底边在屏幕里的位置（像素），没有封面时为空。 */
    raftBottom: Float? = null,
    /** 不在此刻页。 */
    away: Boolean = false,
    /** 有歌在放或停着：画月影和封面的光。 */
    hasSong: Boolean = true,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val token = LocalCoverAuthToken.current
    val useAgsl = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && performanceTier != PerformanceTier.Low
    // 关动画时仍按同一着色器画静帧，保留封面色和水线。
    val moving = useAgsl && ValueAnimator.areAnimatorsEnabled()
    val routeKind = (context.applicationContext as? TrackFerryApp)?.routeStatus?.collectAsState()?.value?.kind
    var fields by remember { mutableStateOf((WaterFields.ready(picture) ?: PlainWater).let { WaterFieldPair(it, it) }) }
    // 换图时过渡一次，同网页 1.7 秒；之后不再要帧
    val mix = remember { Animatable(1f) }
    // 网络恢复后，这次断网里没取到的封面下次换页还能再取
    LaunchedEffect(routeKind) {
        if (routeKind != null && routeKind != RouteKind.Offline) WaterFields.clearFailures()
    }
    val latestPicture by rememberUpdatedState(picture)
    val latestToken by rememberUpdatedState(token)
    LaunchedEffect(context, moving) {
        if (!moving) mix.snapTo(1f)
        var shownKey: String? = null
        var shownToken: String? = null
        // 同网页 water.ts：过渡没结束时只记下最新的那张，等这次过渡完再切，不硬跳
        snapshotFlow { latestPicture to latestToken }.collect { (want, tok) ->
            val key = want.key
            if (key == shownKey && tok == shownToken) return@collect
            val next = WaterFields.load(context.applicationContext, want, tok)
            shownKey = key
            shownToken = tok
            if (next === fields.to) return@collect
            if (next.pixels.contentEquals(fields.to.pixels)) {
                // 颜色一样就不播同色过渡，但记住已经是这一张
                mix.snapTo(1f)
                fields = WaterFieldPair(next, next)
                return@collect
            }
            val first = fields.to === PlainWater
            if (!first && moving) {
                mix.snapTo(0f)
                fields = WaterFieldPair(fields.to, next)
                mix.animateTo(1f, tween(1700, easing = LinearEasing))
                fields = WaterFieldPair(next, next)
            } else {
                // 省电档和旧系统不渐变，直接换上，不空跑 1.7 秒动画
                mix.snapTo(1f)
                fields = WaterFieldPair(next, next)
            }
        }
    }
    // 只在换页、换布局的那一下动，停下后不再要帧
    val awayness = animateFloatAsState(if (away) 1f else 0f, tween(420), label = "WaterlineAway")
    val raft = remember { Animatable(raftBottom ?: 0f) }
    LaunchedEffect(raftBottom) {
        val to = raftBottom ?: 0f
        if (to <= 0f || raft.value <= 0f) raft.snapTo(to) else raft.animateTo(to, tween(420))
    }
    val lineAt = { height: Float -> waterlineAt(height, raft.value, awayness.value) }
    val ferrying = hasSong && !away
    var elapsedSec by remember { mutableFloatStateOf(0f) }
    val ripples = remember(moving) { mutableStateListOf<RipplePoint>() }

    LaunchedEffect(isActive, performanceTier, moving) {
        if (!isActive || !moving || performanceTier.waterFps <= 0) return@LaunchedEffect
        val minFrameNanos = 1_000_000_000L / performanceTier.waterFps.coerceAtLeast(15)
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos == 0L) {
                    lastNanos = frameNanos
                } else if (frameNanos - lastNanos >= minFrameNanos) {
                    val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.08f)
                    elapsedSec += dt
                    lastNanos = frameNanos
                }
            }
        }
    }

    val tapModifier = if (enableRippleTap && moving) {
        Modifier.pointerInput(Unit) {
            detectTapGestures { offset ->
                if (ripples.size >= 3) ripples.removeAt(0)
                ripples.add(RipplePoint(offset.x, offset.y, elapsedSec))
            }
        }
    } else Modifier

    // 严格对齐 web/src/theme.ts 的 shader 参数
    val (baseR, baseG, baseB, skyMix) = remember(palette.preset) {
        when (palette.preset) {
            ThemePreset.Night -> floatArrayOf(0.012f, 0.016f, 0.021f, 0.74f)
            ThemePreset.Obsidian -> floatArrayOf(0.003f, 0.004f, 0.006f, 0.38f)
            ThemePreset.Mist -> floatArrayOf(0.937f, 0.957f, 0.953f, 0.24f)
            ThemePreset.Paper -> floatArrayOf(0.969f, 0.953f, 0.922f, 0.22f)
        }
    }

    Box(modifier = modifier.fillMaxSize().then(tapModifier)) {
        if (useAgsl) {
            @Suppress("NewApi")
            Api33WaterStageCanvas(
                elapsedSecProvider = { elapsedSec },
                isDark = palette.isDark,
                skyMix = skyMix,
                baseR = baseR,
                baseG = baseG,
                baseB = baseB,
                fields = fields,
                mix = { mix.value },
                ripples = ripples,
                lineProvider = lineAt,
                ferrying = ferrying,
            )
        } else {
            // API < 33 或省电档位：照同一份颜色算出几段渐变 + 水天线微光 + 左侧柔和光晕
            // 不逐帧重画，只在换页时跟着水线动一下
            val still = remember(fields, palette.preset) {
                StillWater(fields.to, floatArrayOf(baseR, baseG, baseB), skyMix, palette.isDark)
            }
            Canvas(modifier = Modifier.fillMaxSize()) {
                val waterlineY = lineAt(size.height)
                val line = (waterlineY / size.height).coerceIn(0.05f, 0.95f)
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to still.sky(0f, line),
                        line * 0.5f to still.sky(line * 0.5f, line),
                        line to still.sky(line, line),
                        line to still.water(0f, line),
                        line + (1f - line) * 0.5f to still.water(0.5f, line),
                        1f to still.water(1f, line),
                    )
                )
                if (ferrying) drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            (if (palette.isDark) palette.stone else Color.White).copy(alpha = if (palette.isDark) 0.28f else 0.55f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width * 0.04f, waterlineY - 10f),
                        radius = size.width * 0.32f,
                    ),
                    radius = size.width * 0.32f,
                    center = Offset(size.width * 0.04f, waterlineY - 10f),
                )
                drawLine(
                    color = (if (palette.isDark) palette.teal else Color.White).copy(alpha = if (palette.isDark) 0.28f else 0.65f),
                    start = Offset(0f, waterlineY),
                    end = Offset(size.width, waterlineY),
                    strokeWidth = 2f,
                )
            }
        }
    }
}
