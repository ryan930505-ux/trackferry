package com.trackferry.nativeapp.stage

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** 与网页 `web/src/voice/aurora.ts` 的同名状态一致。 */
enum class AuroraMood { Idle, Live, Cancel, Off }

// 以下两段与 web/src/voice/aurora.ts 的 ORB、RIM 逐行对应，只换成 AGSL 的写法；改一处要一起改。
private const val ORB_AGSL = """
uniform float size;
uniform float t;
uniform float level;
uniform float heat;
uniform float dim;
uniform float day;

// One length of silk lying along x: two travelling waves are its borders, and where they cross it
// turns over. One border is lit, from there the light melts across it; seen edge-on it is brightest.
float silk(float2 q, float n, float lift) {
  float ends = pow(max(0., 1. - q.x * q.x * .86), 1.2);
  float a = ends * lift * (.56 * sin(q.x * 1.5 + t * .62 + n * 1.9) + .14 * sin(q.x * 2.9 - t * .47 + n * 2.7));
  float b = ends * lift * (.60 * sin(q.x * 1.3 - t * .53 + n * 3.1 + 1.2) + .12 * sin(q.x * 3.1 + t * .71 + n));
  float wide = b - a, half_ = sqrt(wide * wide * .25 + .0028), u = (q.y - (a + b) * .5) / half_;
  float side = wide / sqrt(wide * wide + .05);       // which border is lit; changes over gently in the fold
  float k = .5 + .5 * u * side;                      // 0 at the lit border, 1 at the other
  float soft = (.055 + .035 * sin(q.x * 2. + t * .4 + n)) / half_; // crisp in one place, melting in another
  float over = 1. - smoothstep(1. - min(soft, .85), 1. + soft * 1.3, abs(u));
  return over * (1. - .85 * smoothstep(.1, 1., k) * abs(side)) * (.70 + .14 * exp(-half_ * 6.)) * smoothstep(0., .3, ends);
}

half4 main(float2 at) {
  float2 p = (float2(at.x, size - at.y) / size - .5) * 2.;
  float px = 2. / size, r = .66 + .012 * sin(t * .9) + .03 * level, d = length(p), o = d - r;
  float2 q = p / r;
  float e = min(length(q), 1.), ball = sqrt(1. - e * e);
  float inside = smoothstep(px, -px, o);

  float3 rose = float3(1., .13, .36), mint = float3(.06, .86, .56), blue = float3(.08, .46, 1.), violet = float3(.56, .26, 1.), sky = float3(.28, .86, 1.);

  // The glass: nearly black, each side stained by the colour that lives there.
  float turn = t * .22;
  float3 stain = rose * pow(.5 + .5 * cos(atan(q.y, q.x) - turn - 2.7), 2.) + mint * pow(.5 + .5 * cos(atan(q.y, q.x) - turn - .7), 2.) + blue * pow(.5 + .5 * cos(atan(q.y, q.x) - turn + 1.4), 2.);
  float3 c = float3(.012, .016, .045) + stain * (.10 + .34 * pow(e, 3.));

  // All of it drifts in one slow current, pulled towards the rim as if behind a lens.
  float2 s = q * (.86 + .26 * e * e);
  s += .13 * float2(sin(s.y * 2.3 + t * .41), sin(s.x * 2.1 - t * .36 + 1.));
  s += .06 * float2(sin(s.y * 4.1 - t * .57 + 2.), sin(s.x * 4.6 + t * .49));
  float lift = .95 + .55 * level, sum = 0.;
  for (int i = 0; i < 4; i++) {
    float n = float(i);
    float3 hue = i == 0 ? blue : i == 1 ? mint : i == 2 ? rose : violet;
    float way = -.5 + n * .36 + .5 * sin(t * .13) + .22 * sin(t * (.19 + .03 * n) + n * 2.2); // it sways, it does not spin
    float m = silk(float2x2(cos(way), -sin(way), sin(way), cos(way)) * s, n, lift);
    sum += m;
    float3 glow = mix(hue, float3(1.), .30 * m * m) * m * (.92 + .35 * level);
    c = mix(1. - (1. - c) * (1. - clamp(glow, 0., 1.)), max(c, glow), .35); // light laid over light, its colour kept
  }
  // Where the folds lie together the light runs white, softly and only there.
  float h = length(s * float2(.8, 1.15));
  c += float3(.96, .97, 1.) * (smoothstep(1., 2.4, sum) * .22 + exp(-h * h / (.05 + .05 * level)) * (.16 + .24 * level) * smoothstep(.1, 1.2, sum));

  // Glass again: a darker turn at the side, a lit rim, a soft window of light above and its echo below.
  c *= .55 + .45 * smoothstep(0., .55, ball);
  c += (stain * .5 + .12) * pow(e, 14.) * .9;
  float lamp = smoothstep(.62, .1, length((q - float2(0., .60)) * float2(.82, 1.9))) * smoothstep(.99, .8, e);
  c += lamp * .16;
  c += smoothstep(.1, 0., abs(e - .95)) * smoothstep(-.35, -1., q.y) * .16;

  c = mix(c, float3(1., .16, .14) * (.16 + 1.25 * dot(c, float3(.35, .45, .2))), heat * .88);
  c = clamp(c, 0., 1.);
  c = mix(c, float3(dot(c, float3(.3, .55, .15))) * .8 + .06, dim);

  // Its light on the air around it.
  float3 air = mix(stain * .8 + .1, float3(1., .2, .16), heat);
  float far = max(o, 0.), halo = (exp(-far / .05) * .34 + exp(-far / .14) * .24) * (.55 + .9 * level) * smoothstep(1., .78, d) * (1. - dim);
  halo *= mix(1., .7, day);
  float alpha = inside + halo * (1. - inside);
  return half4(float4(c * inside + min(air, 1.) * halo * (1. - inside), alpha) * (1. - .35 * dim));
}"""

private const val RIM_AGSL = """
uniform float2 box;
uniform float t;
uniform float level;
uniform float heat;
uniform float show;
uniform float curve;
uniform float unit;

float3 tone(float x) { // orange, pink, violet, blue and back, without a seam
  x = fract(x) * 5.;
  float3 a = float3(1., .62, .26), b = float3(1., .38, .52), c = float3(.80, .38, 1.), d = float3(.36, .36, 1.), e = float3(.24, .58, 1.);
  float k = smoothstep(0., 1., fract(x));
  return x < 1. ? mix(a, b, k) : x < 2. ? mix(b, c, k) : x < 3. ? mix(c, d, k) : x < 4. ? mix(d, e, k) : mix(e, a, k);
}

half4 main(float2 at) {
  float2 p = float2(at.x, box.y * unit - at.y) / unit - box * .5, q = abs(p) - box * .5 + curve;
  float o = -(length(max(q, 0.)) + min(max(q.x, q.y), 0.) - curve); // from the edge inward
  if (o > 150.) { return half4(0.); }
  o = max(o, 0.);
  float2 gap = box * .5 - abs(p); // the same, rounder and rounder inward, so that no crease runs from the corners
  float deep = mix(o, max(0., -34. * log(exp(-gap.x / 34.) + exp(-gap.y / 34.)) + 20.), smoothstep(4., 46., o));
  float a = atan(p.x / box.x, -p.y / box.y) / 6.28318; // 0 at the foot, half a turn at the crown
  float tau = 6.28318;
  // Broad swells travel curve it, some with the light and some against it.
  float swell = .5 + .22 * sin(tau * (a * 2. - t * .21)) + .17 * sin(tau * (a * 3. + t * .16) + 1.) + .11 * sin(tau * (a * 5. - t * .33) + 2.);
  float wide = (.55 + .95 * swell) * (1. + 1.1 * level);
  // The light climbs from the foot up both sides and closes at the crown.
  float up = abs(a) * 2., lit = smoothstep(0., .22, show * 1.25 - up);
  float front = exp(-pow((show * 1.25 - .11 - up) * 9., 2.)) * (1. - smoothstep(.85, 1., show));
  float b = exp(-o / 2.4) * .9 + exp(-deep / (9. * wide)) * .72 + exp(-deep / (27. * wide)) * .46;
  b *= lit * (.74 + .28 * swell + .45 * level) + front * .6;
  float3 c = tone(a - t * .13 + .10 * sin(tau * (a * 2. + t * .11)));
  c = mix(c, tone(a + .3 + t * .07), .35 * (1. - exp(-o / 14.))); // a second colour deeper in
  c = mix(c, float3(1., .18, .14), heat);
  c = mix(c, float3(1.), exp(-o / 3.) * .5);
  float alpha = clamp(b, 0., 1.) * smoothstep(150., 70., deep);
  return half4(float4(c * alpha, alpha));
}"""

private fun smooth(a: Float, b: Float, x: Float): Float {
    val k = ((x - a) / (b - a)).coerceIn(0f, 1f)
    return k * k * (3 - 2 * k)
}

private fun blend(a: Float, b: Float, k: Float) = a + (b - a) * k

private val silkHues = arrayOf(
    floatArrayOf(0.08f, 0.46f, 1f), floatArrayOf(0.06f, 0.86f, 0.56f), floatArrayOf(1f, 0.13f, 0.36f), floatArrayOf(0.56f, 0.26f, 1f),
)

private fun silk(x: Float, y: Float, n: Float, lift: Float, t: Float): Float {
    val ends = max(0f, 1 - x * x * 0.86f).pow(1.2f)
    val a = ends * lift * (0.56f * sin(x * 1.5f + t * 0.62f + n * 1.9f) + 0.14f * sin(x * 2.9f - t * 0.47f + n * 2.7f))
    val b = ends * lift * (0.60f * sin(x * 1.3f - t * 0.53f + n * 3.1f + 1.2f) + 0.12f * sin(x * 3.1f + t * 0.71f + n))
    val wide = b - a
    val half = sqrt(wide * wide * 0.25f + 0.0028f)
    val u = (y - (a + b) * 0.5f) / half
    val side = wide / sqrt(wide * wide + 0.05f)
    val soft = (0.055f + 0.035f * sin(x * 2 + t * 0.4f + n)) / half
    val over = 1 - smooth(1 - min(soft, 0.85f), 1 + soft * 1.3f, abs(u))
    return over * (1 - 0.85f * smooth(0.1f, 1f, 0.5f + 0.5f * u * side) * abs(side)) * (0.70f + 0.14f * exp(-half * 6)) * smooth(0f, 0.3f, ends)
}

/**
 * 光球一个像素的颜色（不预乘的 ARGB），坐标 -1 到 1、y 向上。
 * 安卓 13 以下没有 AGSL，用同一组算式在小图上算出来再放大。[px] 是一个像素的宽度。
 */
internal fun orbPixel(x: Float, y: Float, px: Float, t: Float, level: Float, heat: Float, dim: Float, day: Float): Int {
    val r = 0.66f + 0.012f * sin(t * 0.9f) + 0.03f * level
    val d = hypot(x, y)
    if (d >= 1f) return 0
    val o = d - r
    val qx = x / r
    val qy = y / r
    val e = min(hypot(qx, qy), 1f)
    val inside = 1 - smooth(-px, px, o)
    val angle = atan2(qy, qx) - t * 0.22f
    val atRose = (0.5f + 0.5f * cos(angle - 2.7f)).pow(2)
    val atMint = (0.5f + 0.5f * cos(angle - 0.7f)).pow(2)
    val atBlue = (0.5f + 0.5f * cos(angle + 1.4f)).pow(2)
    val stain = FloatArray(3) { silkHues[2][it] * atRose + silkHues[1][it] * atMint + silkHues[0][it] * atBlue }
    val c = floatArrayOf(0.012f, 0.016f, 0.045f)
    if (inside > 0f) {
        for (i in 0..2) c[i] += stain[i] * (0.10f + 0.34f * e.pow(3))
        val lens = 0.86f + 0.26f * e * e
        var sx = qx * lens
        var sy = qy * lens
        val ax = sx + 0.13f * sin(sy * 2.3f + t * 0.41f)
        val ay = sy + 0.13f * sin(sx * 2.1f - t * 0.36f + 1)
        sx = ax + 0.06f * sin(ay * 4.1f - t * 0.57f + 2)
        sy = ay + 0.06f * sin(ax * 4.6f + t * 0.49f)
        var sum = 0f
        for (i in 0..3) {
            val way = -0.5f + i * 0.36f + 0.5f * sin(t * 0.13f) + 0.22f * sin(t * (0.19f + 0.03f * i) + i * 2.2f)
            val m = silk(cos(way) * sx + sin(way) * sy, -sin(way) * sx + cos(way) * sy, i.toFloat(), 0.95f + 0.55f * level, t)
            sum += m
            for (j in 0..2) {
                val glow = blend(silkHues[i][j], 1f, 0.30f * m * m) * m * (0.92f + 0.35f * level)
                c[j] = blend(1 - (1 - c[j]) * (1 - glow.coerceIn(0f, 1f)), max(c[j], glow), 0.35f)
            }
        }
        val h = hypot(sx * 0.8f, sy * 1.15f)
        val white = smooth(1f, 2.4f, sum) * 0.22f + exp(-h * h / (0.05f + 0.05f * level)) * (0.16f + 0.24f * level) * smooth(0.1f, 1.2f, sum)
        val shade = 0.55f + 0.45f * smooth(0f, 0.55f, sqrt(1 - e * e))
        val lamp = (1 - smooth(0.1f, 0.62f, hypot(qx * 0.82f, (qy - 0.60f) * 1.9f))) * (1 - smooth(0.8f, 0.99f, e)) * 0.16f
        val echo = (1 - smooth(0f, 0.1f, abs(e - 0.95f))) * (1 - smooth(-1f, -0.35f, qy)) * 0.16f
        for (i in 0..2) c[i] = (c[i] + white) * shade + (stain[i] * 0.5f + 0.12f) * e.pow(14) * 0.9f + lamp + echo
        val lit = 0.16f + 1.25f * (c[0] * 0.35f + c[1] * 0.45f + c[2] * 0.2f)
        c[0] = blend(c[0], lit, heat * 0.88f)
        c[1] = blend(c[1], 0.16f * lit, heat * 0.88f)
        c[2] = blend(c[2], 0.14f * lit, heat * 0.88f)
        for (i in 0..2) c[i] = c[i].coerceIn(0f, 1f)
        val grey = (c[0] * 0.3f + c[1] * 0.55f + c[2] * 0.15f) * 0.8f + 0.06f
        for (i in 0..2) c[i] = blend(c[i], grey, dim)
    }
    val far = max(o, 0f)
    val halo = (exp(-far / 0.05f) * 0.34f + exp(-far / 0.14f) * 0.24f) * (0.55f + 0.9f * level) * (1 - smooth(0.78f, 1f, d)) * (1 - dim) * blend(1f, 0.7f, day)
    val alpha = inside + halo * (1 - inside)
    if (alpha < 0.004f) return 0
    val red = floatArrayOf(1f, 0.2f, 0.16f)
    fun byte(v: Float) = (v.coerceIn(0f, 1f) * 255).roundToInt()
    var out = byte(alpha * (1 - 0.35f * dim)) shl 24
    for (i in 0..2) {
        val air = min(blend(stain[i] * 0.8f + 0.1f, red[i], heat), 1f)
        out = out or (byte((c[i] * inside + air * halo * (1 - inside)) / alpha) shl (16 - 8 * i))
    }
    return out
}

private interface Painter {
    fun DrawScope.paint(v: Light)
}

/** 一束光此刻的样子。 */
private class Light(var t: Float, var level: Float = 0f, var heat: Float = 0f, var dim: Float = 0f, var show: Float = 1f, var glow: Float = 1f, var day: Float = 0f)

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class ShaderOrb : Painter {
    private val shader = RuntimeShader(ORB_AGSL)
    private val brush = ShaderBrush(shader)
    override fun DrawScope.paint(v: Light) {
        shader.setFloatUniform("size", size.width)
        shader.setFloatUniform("t", v.t)
        shader.setFloatUniform("level", v.level)
        shader.setFloatUniform("heat", v.heat)
        shader.setFloatUniform("dim", v.dim)
        shader.setFloatUniform("day", v.day)
        drawRect(brush)
    }
}

private class BitmapOrb : Painter {
    private val side = 80
    private val pixels = IntArray(side * side)
    private val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    private val image = bitmap.asImageBitmap()
    override fun DrawScope.paint(v: Light) {
        for (row in 0 until side) for (col in 0 until side)
            pixels[row * side + col] = orbPixel((col + 0.5f) / side * 2 - 1, 1 - (row + 0.5f) / side * 2, 2f / side, v.t, v.level, v.heat, v.dim, v.day)
        bitmap.setPixels(pixels, 0, side, 0, 0, side, side)
        drawImage(image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.High)
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class ShaderRim(private val curve: Float) : Painter {
    private val shader = RuntimeShader(RIM_AGSL)
    private val brush = ShaderBrush(shader)
    override fun DrawScope.paint(v: Light) {
        shader.setFloatUniform("box", size.width / density, size.height / density)
        shader.setFloatUniform("unit", density)
        shader.setFloatUniform("curve", curve)
        shader.setFloatUniform("t", v.t)
        shader.setFloatUniform("level", v.level)
        shader.setFloatUniform("heat", v.heat)
        shader.setFloatUniform("show", v.show)
        drawRect(brush, alpha = v.glow)
    }
}

/** 没有 AGSL 的系统：同一组算式在一张很小的图上算，放大后就是柔光；最外面再描一道细亮边。 */
private class BitmapRim(private val curve: Float) : Painter {
    private val tones = arrayOf(floatArrayOf(1f, 0.62f, 0.26f), floatArrayOf(1f, 0.38f, 0.52f), floatArrayOf(0.80f, 0.38f, 1f), floatArrayOf(0.36f, 0.36f, 1f), floatArrayOf(0.24f, 0.58f, 1f))
    private val ember = floatArrayOf(1f, 0.18f, 0.14f)
    private var bitmap: Bitmap? = null
    private var pixels = IntArray(0)

    private fun tone(x: Float, i: Int): Float {
        val at = (x - floor(x)) * tones.size
        val k = at.toInt() % tones.size
        return blend(tones[k][i], tones[(k + 1) % tones.size][i], smooth(0f, 1f, at - at.toInt()))
    }

    override fun DrawScope.paint(v: Light) {
        val w = size.width / density
        val h = size.height / density
        if (w < 1 || h < 1) return
        val cell = max(w, h) / 120
        val cols = max(2, (w / cell).roundToInt())
        val rows = max(2, (h / cell).roundToInt())
        val image = bitmap?.takeIf { it.width == cols && it.height == rows }
            ?: Bitmap.createBitmap(cols, rows, Bitmap.Config.ARGB_8888).also { bitmap = it; pixels = IntArray(cols * rows) }
        val tau = 6.28318f
        for (row in 0 until rows) for (col in 0 until cols) {
            val x = (col + 0.5f) / cols * w - w / 2
            val y = (row + 0.5f) / rows * h - h / 2
            val deep = max(0f, -34 * ln(exp(-(w / 2 - abs(x)) / 34) + exp(-(h / 2 - abs(y)) / 34)) + 8)
            if (deep > 150) { pixels[row * cols + col] = 0; continue }
            val a = atan2(x / w, y / h) / tau
            val swell = 0.5f + 0.22f * sin(tau * (a * 2 - v.t * 0.21f)) + 0.17f * sin(tau * (a * 3 + v.t * 0.16f) + 1) + 0.11f * sin(tau * (a * 5 - v.t * 0.33f) + 2)
            val wide = (0.55f + 0.95f * swell) * (1 + 1.1f * v.level)
            val lit = smooth(0f, 0.22f, v.show * 1.25f - abs(a) * 2)
            val alpha = ((exp(-deep / (9 * wide)) * 0.72f + exp(-deep / (27 * wide)) * 0.46f) * lit * (0.74f + 0.28f * swell + 0.45f * v.level)).coerceIn(0f, 1f) * (1 - smooth(70f, 150f, deep)) * v.glow
            val at = a - v.t * 0.13f + 0.10f * sin(tau * (a * 2 + v.t * 0.11f))
            var out = (alpha * 255).roundToInt() shl 24
            for (i in 0..2) {
                val c = blend(blend(tone(at, i), tone(a + 0.3f + v.t * 0.07f, i), 0.35f * (1 - exp(-deep / 14))), ember[i], v.heat)
                out = out or ((c * 255).roundToInt() shl (16 - 8 * i))
            }
            pixels[row * cols + col] = out
        }
        image.setPixels(pixels, 0, cols, 0, 0, cols, rows)
        drawImage(image.asImageBitmap(), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.High)
        drawRoundRect(Color.White, Offset.Zero, Size(size.width, size.height), CornerRadius(curve * density), style = Stroke(3 * density), alpha = 0.30f * v.glow * v.show)
    }
}

private fun near(a: Float, b: Float, speed: Float, dt: Float) = a + (b - a) * min(1f, dt * speed)

/** 每帧推进一次光；[pace] 是两帧之间至少隔多久。返回的数变了就重画。 */
@Composable
private fun frames(active: Boolean, pace: Long, mood: AuroraMood, each: (Float, Boolean) -> Unit): LongState {
    val frame = remember { mutableLongStateOf(0L) }
    val step by rememberUpdatedState(each)
    val still = !ValueAnimator.areAnimatorsEnabled()
    LaunchedEffect(active, pace, still, if (still) mood else null) {
        if (!active) return@LaunchedEffect
        // 关动画时直接到位，只在传声和取消时跟随音量，不再让光持续流动。
        if (still) {
            step(1f, true)
            frame.longValue++
            if (mood == AuroraMood.Off || mood == AuroraMood.Idle) return@LaunchedEffect
        }
        var last = 0L
        while (true) withInfiniteAnimationFrameNanos { now ->
            if (last == 0L || now - last >= pace) {
                step(if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceAtMost(0.05f), still)
                last = now
                frame.longValue++
            }
        }
    }
    return frame
}

/** 看得见的光球占画布边长的多少，其余是光晕。 */
internal const val AURORA_BALL = 0.7f

/** 传声的光球：深色玻璃里几层丝绸一样的光在流动，跟着声音起伏。 */
@Composable
fun Aurora(size: Dp, modifier: Modifier = Modifier, mood: AuroraMood = AuroraMood.Idle, active: Boolean = true, level: () -> Float = { 0f }) {
    val painter = remember {
        val shader: Painter? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) runCatching { ShaderOrb() }.getOrNull() else null
        shader ?: BitmapOrb()
    }
    val light = remember { Light(8f, level = 0.1f, dim = if (mood == AuroraMood.Off) 1f else 0f) }
    val day = if (LocalPalette.current.isDark) 0f else 1f
    val frame = frames(active, if (painter is BitmapOrb) 40_000_000L else 0L, mood) { dt, still ->
        val want = when (mood) {
            AuroraMood.Live, AuroraMood.Cancel -> max(0.1f, level())
            AuroraMood.Idle -> 0.12f + 0.05f * sin(light.t * 0.9f)
            AuroraMood.Off -> 0f
        }
        light.level = near(light.level, want, if (want > light.level) 18f else 6f, dt)
        light.heat = near(light.heat, if (mood == AuroraMood.Cancel) 1f else 0f, 9f, dt)
        light.dim = near(light.dim, if (mood == AuroraMood.Off) 1f else 0f, 6f, dt)
        if (!still) light.t += dt * (1 + light.level * 1.6f)
    }
    Canvas(modifier.size(size)) {
        frame.longValue // 只在绘制阶段读，不让每一帧都触发重组
        light.day = day
        with(painter) { paint(light) }
    }
}

/** 沿整个屏幕边缘流动的光。盖在最上面，不接触摸；圆角跟随这台手机的屏幕。 */
@Composable
fun AuroraRim(modifier: Modifier = Modifier, mood: AuroraMood, level: () -> Float) {
    val view = LocalView.current
    val painter = remember {
        val curve = screenCurve(view)
        val shader: Painter? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) runCatching { ShaderRim(curve) }.getOrNull() else null
        shader ?: BitmapRim(curve)
    }
    val light = remember { Light(2f, show = 0f) }
    val run = remember { floatArrayOf(0f) }
    // 关掉后淡没了就停帧，换了状态再接着走
    var faded by remember { mutableStateOf(false) }
    // 低版本逐像素算位图，和光球一样每秒 25 帧就够
    val frame = frames(!(faded && mood == AuroraMood.Off), if (painter is BitmapRim) 40_000_000L else 0L, mood) { dt, still ->
        val want = if (mood == AuroraMood.Live || mood == AuroraMood.Cancel) max(0.12f, level()) else 0f
        light.level = near(light.level, want, if (want > light.level) 16f else 5f, dt)
        light.heat = near(light.heat, if (mood == AuroraMood.Cancel) 1f else 0f, 9f, dt)
        light.glow = near(light.glow, when (mood) { AuroraMood.Off -> 0f; AuroraMood.Idle -> 0.6f; else -> 1f }, 5f, dt)
        run[0] = min(1f, run[0] + dt / 0.85f)
        light.show = 1 - (1 - run[0]).pow(2)
        if (!still) light.t += dt * (1 + light.level)
        faded = mood == AuroraMood.Off && light.glow < 0.004f
    }
    Canvas(modifier.fillMaxSize()) {
        frame.longValue
        if (light.glow * light.show < 0.004f) return@Canvas // 淡没了：不画
        with(painter) { paint(light) }
    }
}

private fun screenCurve(view: android.view.View): Float {
    val density = view.resources.displayMetrics.density
    val corner = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        runCatching { view.rootWindowInsets?.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius }.getOrNull() else null
    return corner?.let { it / density } ?: DesignTokens.Layout.gutterDp.value
}
