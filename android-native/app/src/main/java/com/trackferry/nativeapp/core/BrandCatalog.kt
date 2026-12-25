package com.trackferry.nativeapp.core

import android.animation.ValueAnimator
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
import com.trackferry.nativeapp.R
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class BrandPresetItem(
    val id: String,
    val name: String,
    val note: String,
    val motion: String,
    @DrawableRes val heroRes: Int,
    @DrawableRes val markRes: Int,
    @DrawableRes val atlasRes: Int,
    val frameMs: Long,
) {
    fun frameAt(elapsedMs: Long): Int = if (frameMs == 0L) 0 else (elapsedMs / frameMs % 4).toInt()
}

data class BrandCatalogState(
    val preset: String = "koi",
    val custom: Boolean = false,
    val version: Long = 0L,
    val customHero: Bitmap? = null,
    val customMark: Bitmap? = null,
    val customBase: String = "",
) {
    val activeSpec: BrandPresetItem get() = BrandCatalog.specOf(preset)
    val isSwim: Boolean get() = preset == "koi"
    val label: String get() = if (preset == "custom" && custom) "自定义图片" else activeSpec.name
}

/**
 * 全应用统一的界面形象状态：从服务端 `/api/brand` 同步管理员设置，
 * 8 套内置预设使用本地高精度资源，自定义图拉取服务端定死的 512×512 / 160×160 PNG。
 */
object BrandCatalog {
    val presets: List<BrandPresetItem> = listOf(
        BrandPresetItem("koi", "锦鲤", "水彩锦鲤轻轻摆尾", "swim", R.drawable.fish_idle, R.drawable.fish_mark, R.drawable.fish_atlas, 0),
        BrandPresetItem("ferry", "青瓷渡舟", "纸船随水波轻摇", "float", R.drawable.brand_ferry, R.drawable.brand_ferry_mark, R.drawable.brand_ferry_atlas, 520),
        BrandPresetItem("vinyl", "黑胶唱盘", "光沿着唱片转动", "float", R.drawable.brand_vinyl, R.drawable.brand_vinyl_mark, R.drawable.brand_vinyl_atlas, 280),
        BrandPresetItem("glass_note", "液态琉璃", "暖光流过透明音符", "float", R.drawable.brand_glass_note, R.drawable.brand_glass_note_mark, R.drawable.brand_glass_note_atlas, 360),
        BrandPresetItem("cassette", "透明卡带", "两只卷轴一起转动", "float", R.drawable.brand_cassette, R.drawable.brand_cassette_mark, R.drawable.brand_cassette_atlas, 280),
        BrandPresetItem("headphones", "头戴耳机", "耳罩交替亮起青橙光", "float", R.drawable.brand_headphones, R.drawable.brand_headphones_mark, R.drawable.brand_headphones_atlas, 360),
        BrandPresetItem("soundwave", "琉璃声波", "五根玻璃柱交错起伏", "pulse", R.drawable.brand_soundwave, R.drawable.brand_soundwave_mark, R.drawable.brand_soundwave_atlas, 180),
        BrandPresetItem("kitten", "听歌小猫", "小猫点头，尾巴轻卷", "float", R.drawable.brand_kitten, R.drawable.brand_kitten_mark, R.drawable.brand_kitten_atlas, 520),
    )

    private val _state = MutableStateFlow(BrandCatalogState())
    val state: StateFlow<BrandCatalogState> = _state.asStateFlow()

    private val revision = AtomicLong()

    // 保留一套解码图，首页和进度条共享，换预设时释放上一套。
    private var cachedAtlas: Pair<Int, ImageBitmap>? = null

    fun specOf(id: String): BrandPresetItem = presets.firstOrNull { it.id == id } ?: presets.first()

    fun init(context: Context) {
        val saved = context.getSharedPreferences("tf_brand", Context.MODE_PRIVATE).getString("preset", "koi").orEmpty()
        if (saved.isNotBlank() && saved != "custom") {
            _state.value = _state.value.copy(preset = specOf(saved).id)
        }
    }

    /** 演示模式本地切换预设（不发网络请求）。 */
    fun selectLocalPreset(preset: String, context: Context? = null) {
        revision.incrementAndGet()
        val spec = specOf(preset)
        _state.value = _state.value.copy(preset = spec.id)
        saveLocal(context, spec.id)
    }

    @Synchronized
    fun atlas(context: Context, @DrawableRes resId: Int): ImageBitmap? {
        cachedAtlas?.takeIf { it.first == resId }?.let { return it.second }
        val options = BitmapFactory.Options().apply { inScaled = false }
        val bitmap = BitmapFactory.decodeResource(context.resources, resId, options)?.asImageBitmap() ?: return null
        cachedAtlas = resId to bitmap
        return bitmap
    }

    private fun saveLocal(context: Context?, preset: String) {
        if (context == null) return
        context.getSharedPreferences("tf_brand", Context.MODE_PRIVATE).edit().putString("preset", preset).apply()
    }

    /** 解析 `/api/brand` 响应并按需拉取自定义 PNG。 */
    suspend fun applyFromJson(baseUrl: String, client: OkHttpClient, obj: JSONObject, context: Context? = null) =
        applyConfig(baseUrl, client, obj, context, revision.incrementAndGet())

    private suspend fun applyConfig(baseUrl: String, client: OkHttpClient, obj: JSONObject, context: Context?, request: Long) = withContext(Dispatchers.IO) {
        if (request != revision.get()) return@withContext
        val rawPreset = obj.optString("preset", "koi").ifBlank { "koi" }
        val custom = obj.optBoolean("custom", false)
        val version = obj.optLong("version", 0L)
        val imageRel = obj.optString("image_url").trim()
        val markRel = obj.optString("mark_url").trim()

        val cleanBase = baseUrl.trimEnd('/')
        val cached = _state.value.takeIf { custom && version > 0 && it.version == version && it.customBase == cleanBase }
        var heroBmp = cached?.customHero
        var markBmp = cached?.customMark
        if (custom && cleanBase.isNotBlank() && imageRel.isNotBlank()) {
            if (heroBmp == null) heroBmp = fetchBitmap(client, "$cleanBase$imageRel")
            if (markBmp == null) markBmp = if (markRel.isBlank()) heroBmp else fetchBitmap(client, "$cleanBase$markRel")
        }
        if (request != revision.get()) return@withContext
        val effectivePreset = if (rawPreset == "custom" && custom && (heroBmp != null || markBmp != null)) "custom" else specOf(rawPreset).id
        _state.value = BrandCatalogState(
            preset = effectivePreset,
            custom = custom,
            version = version,
            customHero = heroBmp,
            customMark = markBmp,
            customBase = if (custom) cleanBase else "",
        )
        saveLocal(context, effectivePreset)
    }

    /** 从服务端拉取最新品牌形象（公开接口，未登录与纯听模式均可调用）。 */
    suspend fun sync(baseUrl: String, client: OkHttpClient, context: Context? = null) = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trimEnd('/')
        if (cleanBase.isBlank()) return@withContext
        val request = revision.incrementAndGet()
        runCatching {
            val req = Request.Builder().url("$cleanBase/api/brand").get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val body = resp.body?.string().orEmpty()
                if (body.isNotBlank()) {
                    applyConfig(cleanBase, client, JSONObject(body), context, request)
                }
            }
        }
    }

    private fun fetchBitmap(client: OkHttpClient, url: String): Bitmap? = runCatching {
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val bytes = resp.body?.bytes() ?: return@use null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    }.getOrNull()
}

@Composable
fun rememberBrandMarkPainter(): Painter {
    val brand by BrandCatalog.state.collectAsState()
    if (brand.preset == "custom") {
        val bmp = brand.customMark ?: brand.customHero
        if (bmp != null) return remember(bmp) { BitmapPainter(bmp.asImageBitmap()) }
    }
    return painterResource(brand.activeSpec.markRes)
}

@Composable
fun rememberBrandHeroPainter(animate: Boolean = false): Painter {
    val brand by BrandCatalog.state.collectAsState()
    if (brand.preset == "custom") {
        val bmp = brand.customHero ?: brand.customMark
        if (bmp != null) return remember(bmp) { BitmapPainter(bmp.asImageBitmap()) }
    }
    val spec = brand.activeSpec
    if (animate && spec.frameMs > 0 && ValueAnimator.areAnimatorsEnabled()) {
        val context = LocalContext.current
        val atlas = remember(context, spec) { BrandCatalog.atlas(context, spec.atlasRes) }
        if (atlas != null) return rememberAtlasPainter(spec, atlas)
    }
    return painterResource(spec.heroRes)
}

// 只在换格时重绘当前图片，不让整页参与动画。
@Composable
private fun rememberAtlasPainter(spec: BrandPresetItem, atlas: ImageBitmap): Painter {
    val index = remember(spec) { mutableIntStateOf(0) }
    LaunchedEffect(spec) {
        val start = withFrameNanos { it }
        var elapsed = 0L
        while (true) {
            delay(spec.frameMs - elapsed % spec.frameMs)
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
