package com.trackferry.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toIntSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class TvBrandState(
    val preset: String = "koi",
    val custom: Boolean = false,
    val version: Long = 0L,
    val customMark: Bitmap? = null,
) {
    @get:DrawableRes
    val markRes: Int
        get() = TvBrand.markResOf(preset)
}

internal data class TvBrandPreset(@DrawableRes val mark: Int, @DrawableRes val atlas: Int, val frameMs: Long) {
    fun frameAt(elapsedMs: Long): Int = if (frameMs == 0L) {
        if (elapsedMs % 11000 >= 10300) 3 else 0 // 锦鲤偶尔眨眼
    } else (elapsedMs / frameMs % 4).toInt()
}

/**
 * 电视端统一界面形象：连接 NAS 后从 `/api/tv/v1/brand` 同步管理员设置，
 * 8 套预设走本地透明图，自定义图拉取服务端定死的 160×160 PNG。
 */
internal object TvBrand {
    val presets: Map<String, TvBrandPreset> = mapOf(
        "koi" to TvBrandPreset(R.drawable.fish_mark, R.drawable.fish_atlas, 0),
        "ferry" to TvBrandPreset(R.drawable.brand_ferry_mark, R.drawable.brand_ferry_atlas, 520),
        "vinyl" to TvBrandPreset(R.drawable.brand_vinyl_mark, R.drawable.brand_vinyl_atlas, 280),
        "glass_note" to TvBrandPreset(R.drawable.brand_glass_note_mark, R.drawable.brand_glass_note_atlas, 360),
        "cassette" to TvBrandPreset(R.drawable.brand_cassette_mark, R.drawable.brand_cassette_atlas, 280),
        "headphones" to TvBrandPreset(R.drawable.brand_headphones_mark, R.drawable.brand_headphones_atlas, 360),
        "soundwave" to TvBrandPreset(R.drawable.brand_soundwave_mark, R.drawable.brand_soundwave_atlas, 180),
        "kitten" to TvBrandPreset(R.drawable.brand_kitten_mark, R.drawable.brand_kitten_atlas, 520),
    )

    private val _state = MutableStateFlow(TvBrandState())
    val state: StateFlow<TvBrandState> = _state.asStateFlow()

    @DrawableRes
    fun markResOf(preset: String): Int = presets[preset]?.mark ?: R.drawable.fish_mark

    // 顶栏与进度条共享当前图集，不把八套图常驻在电视内存里。
    private var cached: Pair<Int, ImageBitmap>? = null

    fun atlas(context: Context, @DrawableRes id: Int): ImageBitmap? {
        cached?.takeIf { it.first == id }?.let { return it.second }
        val opts = BitmapFactory.Options().apply { inScaled = false }
        val bitmap = BitmapFactory.decodeResource(context.resources, id, opts)?.asImageBitmap() ?: return null
        cached = id to bitmap
        return bitmap
    }

    fun init(context: Context) {
        val saved = context.getSharedPreferences("tv_brand", Context.MODE_PRIVATE).getString("preset", "koi").orEmpty()
        if (saved in presets) {
            _state.value = _state.value.copy(preset = saved)
        }
    }

    fun sync(nas: NasConnection, context: Context? = null) {
        runCatching {
            val obj = nas.brand() ?: return@runCatching
            val rawPreset = obj.optString("preset", "koi").ifBlank { "koi" }
            val custom = obj.optBoolean("custom", false)
            val version = obj.optLong("version", 0L)
            val last = _state.value
            val markBmp = if (rawPreset == "custom" && custom) {
                last.customMark?.takeIf { version > 0 && version == last.version } ?: nas.brandMark(version)
            } else null
            // 同一台服务器补录备用地址也会换连接对象，重新配对才丢弃旧结果。
            if (NasPlayback.connection?.link?.token != nas.link.token) return@runCatching
            val effective = if (rawPreset == "custom" && custom && markBmp != null) {
                "custom"
            } else if (rawPreset in presets) {
                rawPreset
            } else {
                "koi"
            }
            _state.value = TvBrandState(
                preset = effective,
                custom = custom,
                version = version,
                customMark = markBmp,
            )
            if (context != null && effective in presets) {
                context.getSharedPreferences("tv_brand", Context.MODE_PRIVATE).edit().putString("preset", effective).apply()
            }
        }
    }
}

@Composable
internal fun rememberTvBrandPainter(animate: Boolean = false, video: Boolean = false): Painter {
    val brand by TvBrand.state.collectAsState()
    if (brand.preset == "custom") {
        val bmp = brand.customMark
        if (bmp != null) return remember(bmp) { BitmapPainter(bmp.asImageBitmap()) }
    }
    val spec = TvBrand.presets[brand.preset]
    if (animate && spec != null && stageVisible(!video && LocalMvHost.current?.show != null)) {
        val calm = !LocalGlassEffects.current
        if (!calm) {
            val context = LocalContext.current
            val atlas = remember(context, spec) { TvBrand.atlas(context, spec.atlas) }
            if (atlas != null) return rememberTvAtlasPainter(spec, atlas)
        }
    }
    return painterResource(brand.markRes)
}

@Composable
private fun rememberTvAtlasPainter(spec: TvBrandPreset, atlas: ImageBitmap): Painter {
    val index = remember(spec) { mutableIntStateOf(0) }
    LaunchedEffect(spec) {
        val start = withFrameNanos { it }
        var elapsed = 0L
        while (true) {
            val untilNext = if (spec.frameMs > 0) spec.frameMs - elapsed % spec.frameMs
                else (if (index.intValue == 0) 10300L else 11000L) - elapsed % 11000L
            delay(untilNext)
            elapsed = withFrameNanos { (it - start) / 1_000_000 }
            index.intValue = spec.frameAt(elapsed)
        }
    }
    return remember(atlas, index) {
        object : Painter() {
            private val cell = IntSize(atlas.width / 2, atlas.height / 2)
            override val intrinsicSize = Size(cell.width.toFloat(), cell.height.toFloat())
            override fun DrawScope.onDraw() {
                val i = index.intValue
                drawImage(atlas, srcOffset = IntOffset(i % 2 * cell.width, i / 2 * cell.height),
                    srcSize = cell, dstSize = size.toIntSize())
            }
        }
    }
}
