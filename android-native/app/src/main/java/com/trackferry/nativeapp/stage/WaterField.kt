package com.trackferry.nativeapp.stage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.trackferry.nativeapp.core.BrandCatalogState
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.ui.LocalTabActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 水面照着哪张图上色，同网页 `Stage.tsx` 的 Picture：没放歌是主题形象，放歌是封面，
 * 曲库、榜单等页是那一页领头的封面。取不到图时用 [fallback] 的两个颜色。
 */
sealed interface WaterPicture {
    val key: String

    data class Brand(val state: BrandCatalogState) : WaterPicture {
        override val key get() = "brand:${state.preset}:${if (state.preset == "custom") state.version else 0}"
    }

    data class Cover(val url: String, val fallback: ArtworkPalette) : WaterPicture {
        override val key get() = "cover:${url.ifBlank { "${fallback.primary.toArgb()}/${fallback.secondary.toArgb()}" }}"
    }
}

/** 换水面颜色的入口，由根容器提供；没有水面的地方是空的。 */
internal val LocalWaterShow = staticCompositionLocalOf<((WaterPicture) -> Unit)?> { null }

/**
 * 这一页打开时把水面换成 [picture] 的颜色。给空就不动，留着上一页的，同网页 `useBackdrop`。
 * 保活的页面切回来也会再说一次。
 */
@Composable
internal fun WaterBackdrop(picture: WaterPicture?) {
    val show = LocalWaterShow.current ?: return
    val active = LocalTabActive.current
    LaunchedEffect(active, picture?.key) { if (active && picture != null) show(picture) }
}

/** 一张图模糊后的颜色，[SIDE] 见方，不透明的 ARGB。算法同网页 `water.ts` 的 field。 */
internal class WaterField(val pixels: IntArray) {
    /** 取 (u, v) 处的颜色，0 到 1，两边之间线性过渡，出界取边上的。 */
    fun at(u: Float, v: Float): FloatArray {
        val x = (u * SIDE - 0.5f).coerceIn(0f, SIDE - 1f)
        val y = (v * SIDE - 0.5f).coerceIn(0f, SIDE - 1f)
        val x0 = x.toInt()
        val y0 = y.toInt()
        val x1 = minOf(SIDE - 1, x0 + 1)
        val y1 = minOf(SIDE - 1, y0 + 1)
        return FloatArray(3) { k ->
            fun p(px: Int, py: Int) = channel(pixels[py * SIDE + px], k) / 255f
            val top = p(x0, y0) + (p(x1, y0) - p(x0, y0)) * (x - x0)
            val low = p(x0, y1) + (p(x1, y1) - p(x0, y1)) * (x - x0)
            top + (low - top) * (y - y0)
        }
    }

    companion object {
        const val SIDE = 48
        private const val SMALL = 16

        private fun channel(argb: Int, k: Int) = (argb shr (16 - 8 * k)) and 0xFF

        /** 只有两个颜色时：从左上的 primary 过渡到右下的 secondary。 */
        fun of(palette: ArtworkPalette): WaterField {
            val a = palette.primary
            val b = palette.secondary
            return WaterField(IntArray(SIDE * SIDE) { i ->
                val x = (i % SIDE + 0.5f) / SIDE
                val y = (i / SIDE + 0.5f) / SIDE
                val t = smooth(0.12f, 0.88f, y * 0.65f + x * 0.35f)
                Color(
                    a.red + (b.red - a.red) * t,
                    a.green + (b.green - a.green) * t,
                    a.blue + (b.blue - a.blue) * t,
                ).toArgb()
            })
        }

        /**
         * [side] 见方的图（边长是 [SMALL] 的倍数）。[cutout] 是抠好的形象：透明处先垫上网页那层
         * “上蓝下暖”的底色，否则四周是一片黑。
         */
        fun of(source: IntArray, side: Int, cutout: Boolean): WaterField {
            require(side % SMALL == 0 && source.size == side * side)
            val cell = side / SMALL
            val small = FloatArray(SMALL * SMALL * 3)
            for (i in source.indices) {
                val p = source[i]
                val at = (i / side / cell * SMALL + i % side / cell) * 3
                if (cutout && (p ushr 24) < 8) {
                    val y = i.toFloat() / source.size
                    small[at] += 22f + y * 60f
                    small[at + 1] += 62f + y * 30f
                    small[at + 2] += 82f - y * 14f
                } else for (k in 0..2) small[at + k] += channel(p, k).toFloat()
            }
            val share = 1f / (cell * cell)
            val out = IntArray(SIDE * SIDE)
            for (j in 0 until SIDE) for (i in 0 until SIDE) {
                var argb = 0xFF
                for (k in 0..2) {
                    var sum = 0f
                    for (t in 0 until 14) {
                        val a = t * 2.39996f
                        val r = sqrt(t + 0.5f) * 0.072f
                        val u = ((i + 0.5f) / SIDE + cos(a) * r).coerceIn(0.06f, 0.94f) * SMALL - 0.5f
                        val v = ((j + 0.5f) / SIDE + sin(a) * r).coerceIn(0.06f, 0.94f) * SMALL - 0.5f
                        val x0 = floor(u).toInt().coerceIn(0, SMALL - 1)
                        val y0 = floor(v).toInt().coerceIn(0, SMALL - 1)
                        val x1 = minOf(SMALL - 1, x0 + 1)
                        val y1 = minOf(SMALL - 1, y0 + 1)
                        val fx = (u - x0).coerceIn(0f, 1f)
                        val fy = (v - y0).coerceIn(0f, 1f)
                        fun p(px: Int, py: Int) = small[(py * SMALL + px) * 3 + k] * share
                        sum += (p(x0, y0) * (1 - fx) + p(x1, y0) * fx) * (1 - fy) + (p(x0, y1) * (1 - fx) + p(x1, y1) * fx) * fy
                    }
                    argb = (argb shl 8) or (sum / 14f).roundToInt().coerceIn(0, 255)
                }
                out[j * SIDE + i] = argb
            }
            return WaterField(out)
        }
    }
}

private fun smooth(from: Float, to: Float, x: Float): Float {
    val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** 每张图只算一次颜色。 */
internal object WaterFields {
    private const val SOURCE = 128
    private val kept = LruCache<String, WaterField>(24)
    private val lock = Any()
    /** 这次断网里没取到的封面：记下替代色，同一张图不重复请求，也不重复播同色过渡。 */
    private val failed = HashMap<String, WaterField>()

    fun ready(picture: WaterPicture): WaterField? = kept.get(picture.key)

    /** 网络恢复后清掉失败记录，换页回来还能再取。 */
    fun clearFailures() = synchronized(lock) { failed.clear() }

    suspend fun load(context: Context, picture: WaterPicture, token: String): WaterField = withContext(Dispatchers.Default) {
        kept.get(picture.key)?.let { return@withContext it }
        if (picture is WaterPicture.Cover) synchronized(lock) { failed[picture.key] }?.let { return@withContext it }
        val loaded = runCatching {
            val bitmap = when (picture) {
                is WaterPicture.Brand -> picture.state.takeIf { it.preset == "custom" }?.let { it.customHero ?: it.customMark }
                    ?: BitmapFactory.decodeResource(context.resources, picture.state.activeSpec.heroRes, BitmapFactory.Options().apply { inScaled = false })
                is WaterPicture.Cover -> if (picture.url.isBlank()) null else {
                    val request = ImageRequest.Builder(context).data(picture.url).size(SOURCE).allowHardware(false)
                        .apply { if (token.isNotBlank()) addHeader("Authorization", "Bearer $token") }.build()
                    (context.imageLoader.execute(request) as? SuccessResult)?.drawable?.toBitmap()
                }
            }
            bitmap?.let { WaterField.of(square(it), SOURCE, cutout = picture is WaterPicture.Brand) }
        }.getOrElse {
            if (it is CancellationException) throw it
            null
        }
        ensureActive()
        val field = loaded ?: when {
            picture is WaterPicture.Cover -> WaterField.of(picture.fallback)
            else -> WaterField.of(IntArray(SOURCE * SOURCE), SOURCE, cutout = true)
        }
        // 封面这次没取到：同一次断网里先记下替代色，网络恢复后再清掉重试
        when {
            picture is WaterPicture.Cover && loaded == null && picture.url.isNotBlank() -> synchronized(lock) { failed[picture.key] = field }
            else -> {
                kept.put(picture.key, field)
                if (picture is WaterPicture.Cover && loaded != null) synchronized(lock) { failed.clear() }
            }
        }
        field
    }

    /** 居中裁成方的，再缩到 [SOURCE] 见方。 */
    private fun square(bitmap: Bitmap): IntArray {
        val side = minOf(bitmap.width, bitmap.height)
        val crop = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        val scaled = Bitmap.createScaledBitmap(crop, SOURCE, SOURCE, true)
        return IntArray(SOURCE * SOURCE).also { scaled.getPixels(it, 0, SOURCE, 0, 0, SOURCE, SOURCE) }
    }
}
