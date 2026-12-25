package com.trackferry.nativeapp.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import com.trackferry.nativeapp.data.libraryNumber
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.model.Track

/** 哪些歌有 MV，点了怎么看。没接上时什么都没有，界面和没有 MV 一样。 */
class MvEntry(private val owned: Set<Long>, private val open: (Track, Long) -> Unit) {
    fun has(track: Track?): Boolean = owned.isNotEmpty() && track?.libraryNumber()?.let { it in owned } == true
    fun watch(track: Track) {
        track.libraryNumber()?.let { open(track, it) }
    }

    companion object {
        val None = MvEntry(emptySet()) { _, _ -> }
    }
}

val LocalMv = compositionLocalOf { MvEntry.None }

/** 有 MV 的歌才有的小标；没有就什么都不画，也不占位。看着小，能点的范围由系统补到 48dp。 */
@Composable
internal fun MvTag(track: Track?, modifier: Modifier = Modifier, big: Boolean = false) {
    val mv = LocalMv.current
    if (track == null || !mv.has(track)) return
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    val shape = RoundedCornerShape(if (big) layout.folderTagRadiusDp else layout.sheetHandleHeightDp)
    Row(
        modifier = modifier
            .width(if (big) layout.nowBarCoverSizeDp else layout.folderRowIconDp)
            .height(if (big) layout.space4xlDp else layout.gutterDp)
            .clip(shape)
            .border(layout.hairlineDp, palette.ink.copy(alpha = 0.3f), shape)
            .clickable { mv.watch(track) }
            .clearAndSetSemantics {
                contentDescription = "看《${track.title}》的 MV"
                role = Role.Button
                onClick { mv.watch(track); true }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        val size = if (big) DesignTokens.TypeSize.folderSmall else DesignTokens.TypeSize.tag
        Text(text = "MV", color = palette.ink2, fontSize = size, lineHeight = size, fontWeight = FontWeight.SemiBold, maxLines = 1)
        TfVectorIcon(icon = TfIcon.Play, tint = palette.ink2, size = if (big) layout.spaceXlDp else layout.spaceLgDp)
    }
}

/** 列表里歌名下面那一行：有 MV 时小标排在最前，没有时原样。 */
@Composable
internal fun MvLine(track: Track?, content: @Composable () -> Unit) {
    if (!LocalMv.current.has(track)) {
        content()
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        MvTag(track)
        Spacer(Modifier.width(DesignTokens.Layout.spaceSmDp))
        content()
    }
}
