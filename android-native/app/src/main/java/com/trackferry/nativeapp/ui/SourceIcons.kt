package com.trackferry.nativeapp.ui

import androidx.compose.runtime.LaunchedEffect
import com.trackferry.nativeapp.network.AdminApiHelper
import com.trackferry.nativeapp.TrackFerryApp
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import com.trackferry.nativeapp.R
import com.trackferry.nativeapp.core.SourceCatalog
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val decodedBadgeCache = ConcurrentHashMap<String, ImageBitmap>()

@Composable
private fun rememberBadge(dataUrl: String?): ImageBitmap? {
    if (dataUrl.isNullOrBlank()) return null
    // 列表行复用时只显示当前来源的图，缓存没命中先用品牌图标。
    return key(dataUrl) {
        produceState(decodedBadgeCache[dataUrl]) {
            if (value == null) value = withContext(Dispatchers.Default) { decodeBadgeDataUrl(dataUrl) }
        }.value
    }
}

// 同一页的多首歌可能同时请求同一个角标，只在后台串行解码。
@Synchronized
private fun decodeBadgeDataUrl(dataUrl: String): ImageBitmap? {
    decodedBadgeCache[dataUrl]?.let { return it }
    val comma = dataUrl.indexOf(',')
    if (comma < 0 || !dataUrl.startsWith("data:image/", ignoreCase = true)) return null
    val rawB64 = dataUrl.substring(comma + 1).trim()
    if (rawB64.isEmpty()) return null
    return runCatching {
        val bytes = Base64.decode(rawB64, Base64.DEFAULT)
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val img = bmp.asImageBitmap()
        if (decodedBadgeCache.size > 32) decodedBadgeCache.clear()
        decodedBadgeCache[dataUrl] = img
        img
    }.getOrNull()
}

@DrawableRes
internal fun platformDrawableRes(keyOrName: String?): Int? {
    val clean = keyOrName?.trim()?.lowercase().orEmpty()
    if (clean.isEmpty()) return null
    return when {
        clean == "library" || clean == "曲库" -> R.drawable.fish_mark
        clean == "netease" || clean.contains("网易") -> R.drawable.src_netease
        clean == "kuwo" || clean.contains("酷我") -> R.drawable.src_kuwo
        clean == "kugou" || clean.contains("酷狗") -> R.drawable.src_kugou
        clean == "qq" || clean == "qqmusic" || clean.contains("qq") -> R.drawable.src_qq
        clean == "migu" || clean.contains("咪咕") -> R.drawable.src_migu
        clean == "xiaomi" || clean == "xiaoai" || clean.contains("小爱") -> R.drawable.src_xiaoai
        clean == "feiniu" || clean.contains("飞牛") -> R.drawable.src_feiniu
        clean == "bili" || clean == "bilibili" || clean.contains("哔哩") || clean.contains("b站") -> R.drawable.src_bili
        clean == "qishui" || clean.contains("汽水") -> R.drawable.src_qishui
        clean == "qianqian" || clean.contains("千千") -> R.drawable.src_qianqian
        clean == "deezer" -> R.drawable.src_deezer
        clean == "ytm" || clean.contains("youtube") -> R.drawable.src_ytm
        else -> null
    }
}

@DrawableRes
internal fun serverBrandDrawableRes(brand: String?): Int {
    return when (brand?.trim()?.lowercase().orEmpty()) {
        "navidrome" -> R.drawable.srv_navidrome
        "gonic" -> R.drawable.srv_gonic
        "airsonic", "airsonic-advanced" -> R.drawable.srv_airsonic
        "funkwhale" -> R.drawable.srv_funkwhale
        "jellyfin" -> R.drawable.srv_jellyfin
        "emby" -> R.drawable.srv_emby
        else -> R.drawable.srv_subsonic
    }
}

/**
 * 统一音源 / 来源分类 / Subsonic 角标图标（1:1 复刻 `web/src/components/SourceIcon.tsx`）：
 * - 当音源为 Subsonic 服务器且存在标准上游 `origin`（如 QQ 音乐、汽水音乐、网易云等）时，
 *   主体展示上游来源图标，右下角叠加该服务器的自定义角标或软件徽标；
 * - 无上游 `origin` 的 Subsonic 服务器直接展示自定义角标或软件徽标；
 * - 曲库 / 文件夹 / 内置平台统一渲染对应真图或品牌色块。
 */
@Composable
fun SourceBadgeIcon(
    source: String,
    origin: String? = null,
    brand: String? = null,
    size: Dp = DesignTokens.Layout.playerTitleStartPaddingDp / 6,
    modifier: Modifier = Modifier,
) {
    val catalog by SourceCatalog.state.collectAsState()
    val normSource = source.trim().lowercase()
    val isSrv = normSource == "server" || SourceCatalog.isServer(normSource)
    val upstream = SourceCatalog.resolveOrigin(origin)
    val cornerRadius = size / 4f
    val customBadgeUrl = if (SourceCatalog.isServer(normSource)) SourceCatalog.badgeOf(normSource, catalog) else null
    val resolvedBrand = brand?.takeIf { it.isNotBlank() } ?: SourceCatalog.brandOf(normSource, catalog)

    if (isSrv && upstream != null) {
        val customBitmap = rememberBadge(customBadgeUrl)
        val mainDrawable = platformDrawableRes(upstream)
        val cornerSize = size * 0.56f
        val cornerOffset = size * 0.12f
        val palette = LocalPalette.current
        Box(modifier = modifier.size(size)) {
            if (upstream == "library") {
                Image(
                    painter = com.trackferry.nativeapp.core.rememberBrandMarkPainter(),
                    contentDescription = SourceCatalog.sourceDisplayName(normSource, upstream, catalog),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(cornerRadius)),
                )
            } else if (mainDrawable != null) {
                Image(
                    painter = painterResource(id = mainDrawable),
                    contentDescription = SourceCatalog.sourceDisplayName(normSource, upstream, catalog),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(cornerRadius)),
                )
            } else {
                BuiltInTileIcon(
                    kind = upstream,
                    size = size,
                    cornerRadius = cornerRadius,
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = cornerOffset, y = cornerOffset)
                    .size(cornerSize)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.94f))
                    .border(DesignTokens.Glass.borderWidth, palette.bg.copy(alpha = 0.85f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (customBitmap != null) {
                    Image(
                        bitmap = customBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape),
                    )
                } else {
                    Image(
                        painter = painterResource(id = serverBrandDrawableRes(resolvedBrand)),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(cornerSize * 0.80f),
                    )
                }
            }
        }
        return
    }

    if (isSrv) {
        ServerBadgeIcon(
            brand = resolvedBrand,
            customBadgeUrl = customBadgeUrl,
            size = size,
            modifier = modifier,
        )
        return
    }

    if (normSource == "library" || normSource == "曲库") {
        Image(
            painter = com.trackferry.nativeapp.core.rememberBrandMarkPainter(),
            contentDescription = SourceCatalog.sourceDisplayName(normSource, null, catalog),
            contentScale = ContentScale.Fit,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(cornerRadius)),
        )
        return
    }

    val directDrawable = platformDrawableRes(normSource)
    if (directDrawable != null) {
        Image(
            painter = painterResource(id = directDrawable),
            contentDescription = SourceCatalog.sourceDisplayName(normSource, null, catalog),
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(cornerRadius)),
        )
        return
    }

    when (normSource) {
        "folder", "音乐文件夹", "apple", "xiami", "link", "online" -> {
            BuiltInTileIcon(
                kind = when (normSource) {
                    "音乐文件夹" -> "folder"
                    else -> normSource
                },
                size = size,
                cornerRadius = cornerRadius,
                modifier = modifier,
            )
        }
        else -> {
            ServerBadgeIcon(
                brand = resolvedBrand ?: normSource,
                customBadgeUrl = null,
                size = size,
                modifier = modifier,
            )
        }
    }
}

@Composable
fun ServerBadgeIcon(
    brand: String?,
    customBadgeUrl: String? = null,
    size: Dp = DesignTokens.Layout.playerTitleStartPaddingDp / 6,
    modifier: Modifier = Modifier,
) {
    val cornerRadius = size / 4f
    val customBitmap = rememberBadge(customBadgeUrl)
    if (customBitmap != null) {
        Image(
            bitmap = customBitmap,
            contentDescription = brand ?: "server",
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(cornerRadius)),
        )
    } else {
        Image(
            painter = painterResource(id = serverBrandDrawableRes(brand)),
            contentDescription = brand ?: "server",
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(cornerRadius)),
        )
    }
}

@Composable
private fun BuiltInTileIcon(
    kind: String,
    size: Dp,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val brush = when (kind) {
        "folder" -> Brush.verticalGradient(listOf(palette.stoneHi, palette.stoneDeep))
        "apple" -> Brush.verticalGradient(listOf(palette.heart, palette.danger))
        "xiami" -> Brush.verticalGradient(listOf(palette.peach, palette.stoneDeep))
        else -> Brush.verticalGradient(listOf(palette.teal, palette.waterTop))
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(brush),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val s = this.size.minDimension / 24f
            when (kind) {
                "folder" -> {
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(5f * s, 8f * s),
                        size = Size(14f * s, 10f * s),
                        cornerRadius = CornerRadius(2f * s),
                    )
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(5f * s, 6.2f * s),
                        size = Size(6.5f * s, 3.6f * s),
                        cornerRadius = CornerRadius(1.2f * s),
                    )
                }
                "apple", "xiami" -> {
                    drawCircle(color = Color.White, radius = 2.6f * s, center = Offset(9.5f * s, 16.5f * s))
                    drawLine(
                        color = Color.White,
                        start = Offset(11.8f * s, 16f * s),
                        end = Offset(11.8f * s, 6.8f * s),
                        strokeWidth = 2f * s,
                    )
                    drawLine(
                        color = Color.White,
                        start = Offset(11.5f * s, 7.2f * s),
                        end = Offset(16.8f * s, 5.8f * s),
                        strokeWidth = 2.2f * s,
                    )
                }
                "link" -> for (side in listOf(-1f, 1f)) {
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset((if (side < 0f) 4.5f else 11f) * s, 9.2f * s),
                        size = Size(8.5f * s, 5.6f * s),
                        cornerRadius = CornerRadius(2.8f * s),
                        style = Stroke(1.7f * s),
                    )
                }
                "online" -> {
                    drawCircle(color = Color.White, radius = 3.2f * s, center = Offset(8f * s, 13.6f * s))
                    drawCircle(color = Color.White, radius = 4.4f * s, center = Offset(12.4f * s, 11.4f * s))
                    drawCircle(color = Color.White, radius = 2.8f * s, center = Offset(16.4f * s, 14f * s))
                    drawRect(color = Color.White, topLeft = Offset(8f * s, 13f * s), size = Size(8.4f * s, 3.8f * s))
                }
                else -> Unit
            }
        }
    }
}

/** [SourceCatalog.serversSaid]，还不知道服务器名字时先问一次；名字或开关变了跟着重画。 */
@Composable
internal fun rememberServersSaid(app: TrackFerryApp?): String {
    val catalog by SourceCatalog.state.collectAsState()
    val known = catalog.entries.keys.any(SourceCatalog::isServer)
    LaunchedEffect(app, known) {
        // 家庭成员读不到来源设置，就用默认的说法
        if (!known) AdminApiHelper.requestJson(app, "GET", "/api/sources").onSuccess {
            SourceCatalog.learnFromSourcesJson(it.optJSONArray("sources"), whole = true)
        }
    }
    return SourceCatalog.serversSaid(catalog)
}
