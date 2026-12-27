package com.trackferry.nativeapp.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import com.trackferry.nativeapp.core.ArtistNameMatcher
import com.trackferry.nativeapp.design.DesignTokens.Layout as L
import com.trackferry.nativeapp.design.DesignTokens.TypeSize as T
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.model.Track

private val unknownCredit = Regex("""downloads?|unknown( artist)?|music|track\s*\d*|未知(歌手|艺术家|艺人)?|佚名|下载""", RegexOption.IGNORE_CASE)

internal fun artistCredits(raw: String, besides: String = ""): Pair<Boolean, List<String>> {
    val credited = ArtistNameMatcher.splitArtistNames(raw).filterNot(unknownCredit::matches).distinctBy { it.lowercase() }
    val own = ArtistNameMatcher.splitArtistNames(besides)
    val visible = credited.filterNot { name -> own.any { it.equals(name, true) } }
    return (credited.size != visible.size) to visible
}

/**
 * 歌手和专辑，各自能点开。
 * 歌曲行（给了 [track]）固定一行：歌手与专辑隔 12，放不下的收成省略号，同网页 `.track-name small`；
 * 专辑页头部（没有 [track]）的长歌手名照样换行。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LibraryCredits(
    artist: String,
    track: Track? = null,
    besides: String = "",
    showAlbum: Boolean = false,
    interactive: Boolean = true,
    extra: String = "",
    search: (() -> Unit)? = null,
) {
    val (along, names) = remember(artist, besides) { artistCredits(artist, besides) }
    val open = LocalLibraryOpen.current.takeIf { interactive }
    val palette = LocalPalette.current
    val row = track != null
    @Composable fun RowScope.part(label: String, target: LibraryRoute? = null, color: Color = palette.ink2, gap: Dp = L.hairlineDp * 0) {
        val link = if (open == null || target == null) Modifier else Modifier
            .clickable(role = Role.Button) { if (search != null) search() else open(target) }
        Text(label, color = color, fontSize = if (row) T.caption else T.body,
            lineHeight = if (row) T.captionLineHeight else T.bodyLineHeight,
            maxLines = if (row) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
            // 中英文行高不同，按基线对齐才在一条线上
            modifier = Modifier.alignByBaseline().padding(start = gap).then(link))
    }
    @Composable fun RowScope.parts() {
        if (along && names.isNotEmpty()) part("和", color = palette.ink3)
        if (names.isEmpty() && besides.isBlank()) part("没有歌手信息")
        names.forEachIndexed { i, name ->
            if (i > 0) part("/", color = palette.ink3, gap = L.spaceXsDp)
            part(name, LibraryRoute.ArtistDetail("art-${kotlin.math.abs(name.hashCode())}", name = name),
                gap = if (i > 0 || along) L.spaceXsDp else L.hairlineDp * 0)
        }
        if (showAlbum && track != null && track.album.isNotBlank()) {
            val first = names.isEmpty() && besides.isNotBlank()
            // 缺少 album_id 时解析器生成的占位编号不能用于查专辑。
            val id = track.albumId.takeUnless { it.isBlank() || it == "alb-${kotlin.math.abs((track.album + track.artist).hashCode())}" }
            part(track.album, id?.let { LibraryRoute.AlbumDetail(it) }, if (first) palette.ink2 else palette.ink3,
                if (first) L.hairlineDp * 0 else L.spaceXlDp)
        }
        if (extra.isNotBlank()) part("· $extra", gap = L.spaceXsDp)
    }
    if (!row) {
        FlowRow { parts() }
        return
    }
    // 能点的范围由系统往外扩，不占排版。系统默认扩到 48 高会盖住上面的歌名，点歌名就成了进歌手页，这里收小
    val base = LocalViewConfiguration.current
    val view = remember(base) {
        object : ViewConfiguration by base {
            override val minimumTouchTargetSize = DpSize(L.chipHeightDp, L.folderRowIconDp)
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides view) { Row { parts() } }
}
