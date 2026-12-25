package com.trackferry.tv

import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * 歌的来源怎么显示，和网页 route.ts、SourceIcon.tsx 同一套规矩：
 * Subsonic 服务器上的歌显示它真正出自的平台（QQ 音乐、网易云、酷我……），服务器作为右下角角标。
 */

/** 一台音乐服务器的角标：服务器软件，或用户自己换上的图（data URL）。 */
internal data class TvServerMark(val brand: String, val badge: String)

/** 自己加的音乐服务器的角标，最近一次从 NAS 读到的；读到新的，图标跟着重画。 */
internal var tvServers: Map<String, TvServerMark> by mutableStateOf(emptyMap())

/** 来源分类的标准名字。 */
private val originLabels = mapOf(
    "qq" to "QQ 音乐", "qishui" to "汽水音乐", "netease" to "网易云", "kuwo" to "酷我", "kugou" to "酷狗", "migu" to "咪咕",
    "bili" to "哔哩哔哩", "ytm" to "YouTube Music", "apple" to "Apple Music", "deezer" to "Deezer", "qianqian" to "千千音乐", "xiami" to "虾米",
)

internal fun resolveOrigin(origin: String): String? = origin.trim().lowercase().takeIf { it in originLabels }
internal fun isServer(source: String) = source.startsWith("subsonic-")

/** 平台和曲库的标准名字，和网页 route.ts 的 builtIn 一样。 */
private val builtInLabels = mapOf(
    "library" to "曲库", "kuwo" to "酷我", "kugou" to "酷狗", "migu" to "咪咕", "netease" to "网易云",
    "xiaomi" to "小爱", "xiaoai" to "小爱", "feiniu" to "飞牛音乐", "folder" to "音乐文件夹",
    "navidrome" to "Navidrome", "jellyfin" to "Jellyfin", "emby" to "Emby", "link" to "外部音频", "online" to "在线音源",
)

/** 来源键统一成小写；文件夹接口把本机的音乐文件夹叫 files，这里算作 folder。 */
internal fun sourceKey(source: String): String = source.trim().lowercase().let { if (it == "files") "folder" else it }

/** 音源或服务器自己的名字，不看背后的原始平台。 */
internal fun stopName(source: String): String {
    val key = sourceKey(source)
    return when {
        key.isEmpty() -> ""
        key in builtInLabels -> builtInLabels.getValue(key)
        else -> tvLabels[key] ?: tvLabels[source.trim()] ?: if (isServer(key)) "我的服务器" else originLabels[key] ?: source.trim()
    }
}

/** 一首歌出自哪：先写原始平台，没有再写音源或服务器的名字。 */
internal fun tvSourceName(source: String, origin: String = ""): String =
    resolveOrigin(origin)?.let { originLabels[it] } ?: stopName(source)

/** 在线歌出自哪个音源：接口没单独写时从键的开头认（subsonic-x:… 是 subsonic-x），只知道歌名的认不出。 */
internal fun onlineSource(key: String, source: String = ""): String {
    if (source.isNotBlank()) return source.trim()
    val head = key.trim().removePrefix("online:").substringBefore(':', "").trim()
    return if (head.equals("name", ignoreCase = true)) "" else head
}

/** 正在放的这首从哪来：图标用的键、背后的平台、服务器软件，以及已经定好的名字（空的按键去查）。 */
internal data class PlayedFrom(val source: String, val origin: String = "", val brand: String = "", val label: String = "")

/**
 * 播放页、首页、跟随页同一套：在线歌写实际放它的那一家，曲库歌写它存在哪（飞牛、文件夹、哪台服务器）。
 * 还没问到（曲库歌没有音质回答、按歌名找的还没找到）时不写，免得过一会儿又变。
 */
internal fun playedFrom(onlineKey: String?, source: String, origin: String, tech: TvTech?): PlayedFrom? {
    if (onlineKey != null) {
        val from = tech?.source?.ifBlank { null } ?: onlineSource(onlineKey, source)
        return from.takeIf { it.isNotBlank() }?.let { PlayedFrom(it, tech?.upstream?.ifBlank { null } ?: origin) }
    }
    return when (tech?.origin ?: return null) {
        "server" -> PlayedFrom("server", brand = tech.brand, label = tech.originName.ifBlank { "曲库" })
        "feiniu", "folder" -> PlayedFrom(tech.origin, label = tech.originName)
        else -> PlayedFrom("library")
    }
}

/** 名字后面补一句经过哪台服务器：「QQ 音乐（家里的 Navidrome）」，选音质时几份同平台的才分得清。 */
internal fun tvSourceVia(source: String, origin: String): String {
    val up = resolveOrigin(origin)
    return if (up != null && isServer(sourceKey(source))) "${originLabels[up]}（${stopName(source)}）" else tvSourceName(source, origin)
}

/** 平台自己的图标。 */
private fun platformIcon(key: String): Int? = when (key.trim().lowercase()) {
    "library" -> R.drawable.fish_mark
    "feiniu" -> R.drawable.source_feiniu
    "xiaomi", "xiaoai" -> R.drawable.source_xiaoai
    "kuwo" -> R.drawable.source_kuwo
    "kugou" -> R.drawable.source_kugou
    "migu" -> R.drawable.source_migu
    "netease" -> R.drawable.source_netease
    "qq" -> R.drawable.source_qq
    "qishui" -> R.drawable.source_qishui
    "bili" -> R.drawable.source_bili
    "ytm" -> R.drawable.source_ytm
    "deezer" -> R.drawable.source_deezer
    "qianqian" -> R.drawable.source_qianqian
    else -> null
}

/** 矢量品牌色块，颜色和图形照网页 SourceIcon.tsx 的 tiles。 */
private class Tile(val from: Long, val to: Long, val stroke: Boolean, path: String) {
    val glyph: Path = PathParser().parsePathString(path).toPath().apply { fillType = PathFillType.EvenOdd }
}
private val tiles: Map<String, Tile> by lazy {
    mapOf(
        "folder" to Tile(0xFFF7CF72, 0xFFE08A3C, false, "M5 8.2A1.7 1.7 0 0 1 6.7 6.5h3.1c.45 0 .88.18 1.2.5l1 1h5.3A1.7 1.7 0 0 1 19 9.7v6.6a1.7 1.7 0 0 1-1.7 1.7H6.7A1.7 1.7 0 0 1 5 16.3zm8.4 2.3v3.05a1.55 1.55 0 1 0 1.1 1.48V12.1l1.5.45v-1.1z"),
        "link" to Tile(0xFF8FB4E8, 0xFF3F62A8, true, "M10.6 13.4a2.9 2.9 0 0 0 4.1 0l2.6-2.6a2.9 2.9 0 0 0-4.1-4.1l-1 1M13.4 10.6a2.9 2.9 0 0 0-4.1 0l-2.6 2.6a2.9 2.9 0 0 0 4.1 4.1l1-1"),
        "online" to Tile(0xFF9BC7D8, 0xFF3B7488, false, "M7.6 17.2a3.4 3.4 0 0 1-.3-6.8 4.9 4.9 0 0 1 9.4 1.1 2.9 2.9 0 0 1-.4 5.7z"),
        "apple" to Tile(0xFFFA586A, 0xFFD82243, false, "M16.6 5.7v8.75a2.35 2.35 0 1 1-1.5-2.2V8.6l-4.6 1.05v5.85a2.35 2.35 0 1 1-1.5-2.2V7.8c0-.54.37-1.01.9-1.13l5.7-1.3a.8.8 0 0 1 1 .3z"),
        "xiami" to Tile(0xFFFF8F2B, 0xFFE0580C, false, "M14.4 5.7v8.2a2.85 2.85 0 1 1-1.7-2.61V7.3l2.9-.75v1.6l-1.2.31z"),
    )
}

@Composable
private fun BuiltInTile(tile: Tile, modifier: Modifier) {
    Canvas(modifier.background(Brush.verticalGradient(listOf(Color(tile.from), Color(tile.to))))) {
        scale(size.minDimension / 24f, Offset.Zero) {
            drawPath(tile.glyph, Color.White, style = if (tile.stroke) Stroke(1.7f, cap = StrokeCap.Round) else Fill)
        }
    }
}

/** 服务器软件的徽标，认不出的用 Subsonic 的。 */
private fun serverIcon(brand: String): Int = when (brand) {
    "navidrome" -> R.drawable.server_navidrome
    "gonic" -> R.drawable.server_gonic
    "airsonic", "airsonic-advanced" -> R.drawable.server_airsonic
    "funkwhale" -> R.drawable.server_funkwhale
    "jellyfin" -> R.drawable.server_jellyfin
    "emby" -> R.drawable.server_emby
    else -> R.drawable.server_subsonic
}

/** 用户换上的角标图：在后台解码、缩到够用的大小，最多记 2 MB。 */
private val badges = object : LruCache<String, ImageBitmap>(2 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}
private fun decodeBadge(data: String): ImageBitmap? = try {
    val bytes = Base64.decode(data.substringAfter(','), Base64.DEFAULT)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    // 角标最大画到几十个点，缩到边长不小于 96 像素就够
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 96 && bounds.outHeight / (sample * 2) >= 96) sample *= 2
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
} catch (e: Exception) { null }

@Composable
private fun ServerMark(source: String, modifier: Modifier, inset: Dp, brand: String = "") {
    val mark = tvServers[source]
    val data = mark?.badge?.takeIf { it.startsWith("data:image/") }
    var custom by remember(data) { mutableStateOf(data?.let { badges.get(it) }) }
    LaunchedEffect(data) {
        if (data != null && custom == null) custom = withContext(Dispatchers.IO) { decodeBadge(data) }?.also { badges.put(data, it) }
    }
    val shown = custom
    val resolvedBrand = brand.ifBlank { mark?.brand.orEmpty() }.lowercase()
    if (shown != null) Image(shown, null, modifier, contentScale = ContentScale.Crop)
    else Image(painterResource(serverIcon(resolvedBrand)), null, modifier.background(Color.White).padding(inset), contentScale = ContentScale.Fit)
}

/**
 * 来源图标：内置平台画它自己的；Subsonic 服务器上的歌画原始平台，右下角叠服务器角标；
 * 曲库媒体服务器（Navidrome/Jellyfin/Emby 等）画对应服务器徽标。
 * 角标画在图标外框之内（外框比图标大一圈），列表、焦点框都裁不到它。
 */
@Composable
internal fun SourceIcon(source: String, origin: String, size: Dp, modifier: Modifier = Modifier, brand: String = "") {
    val normSource = sourceKey(source).ifEmpty { "library" }
    val up = resolveOrigin(origin)
    val mainKey = up ?: normSource
    val mainRes = platformIcon(mainKey)
    val mainTile = if (mainRes == null) tiles[mainKey] else null
    val hasMain = mainRes != null || mainTile != null
    val subsonicServer = isServer(normSource)
    val corner = size * .56f
    Box(modifier.size(size + if (subsonicServer && hasMain) corner * .3f else 0.dp)) {
        val shape = RoundedCornerShape(size * .24f)
        when {
            mainKey == "library" -> Image(rememberTvBrandPainter(), null, Modifier.size(size).clip(shape), contentScale = ContentScale.Fit)
            mainRes != null -> Image(painterResource(mainRes), null, Modifier.size(size).clip(shape), contentScale = ContentScale.Crop)
            mainTile != null -> BuiltInTile(mainTile, Modifier.size(size).clip(shape))
            subsonicServer -> ServerMark(source, Modifier.size(size).clip(shape), size * .13f, brand = brand)
            // navidrome、jellyfin 这类曲库服务器直接拿名字当品牌；认不出的和网页一样画通用服务器徽标
            else -> ServerMark("", Modifier.size(size).clip(shape), size * .13f, brand = brand.ifBlank { normSource })
        }
        if (subsonicServer && hasMain) ServerMark(source, Modifier.align(Alignment.BottomEnd).size(corner).clip(CircleShape)
            .border(1.dp, Color(0xFF16222B), CircleShape), corner * .1f, brand = brand)
    }
}

/** 图标加名字，列表右侧、播放页歌手那一行用。 */
@Composable
internal fun SourceTag(
    source: String,
    origin: String,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
    text: TextUnit = 12.sp,
    color: Color = Muted,
    brand: String = "",
    label: String = "",
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        SourceIcon(source, origin, size, brand = brand)
        FitText(label.ifBlank { tvSourceName(source, origin) }, color = color, fontSize = text)
    }
}

/** 这一列里既有曲库歌又有在线歌，才值得在曲库歌上标「曲库」。 */
internal fun List<NasTrack>.mixed(): Boolean = any { it.id > 0 } && any { it.id <= 0 }

/**
 * 列表右侧的来源，和网页、手机同一套写法：
 * - 曲库歌只在混着在线歌的列表里标一枚金色「曲库」；整列都是曲库的（专辑、歌手、曲库搜索）不标，标了也分不出什么；
 * - 在线歌写图标加平台名，Subsonic 的叠服务器角标；
 * - 自己平台放不了、放的时候再按歌名找的，写「按歌名找」。
 */
@Composable
internal fun TrackOrigin(t: NasTrack, modifier: Modifier = Modifier, mixed: Boolean = true) {
    val source = if (t.id > 0) "" else onlineSource(t.online, t.source)
    when {
        t.id > 0 -> if (mixed) LibraryPill(modifier)
        !t.byName && source.isNotBlank() -> SourceTag(source, t.origin, modifier)
        else -> FitText("按歌名找", modifier, color = Muted, fontSize = 12.sp)
    }
}

/** 「曲库」小标：颜色和底色照网页列表里的那枚。 */
@Composable
internal fun LibraryPill(modifier: Modifier = Modifier) {
    Text("曲库", modifier.clip(CircleShape).background(CurrentTrackInk.copy(alpha = .12f)).padding(horizontal = 8.dp, vertical = 2.dp),
        color = CurrentTrackInk, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
}
