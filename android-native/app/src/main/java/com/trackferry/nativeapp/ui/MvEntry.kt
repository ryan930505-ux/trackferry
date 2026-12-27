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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import com.trackferry.nativeapp.data.libraryNumber
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.SvgPathIcon
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.player.MvManagePolicy

private const val MV_SWAP_ICON_PATH = "M4 8h13M14 5l3 3-3 3M20 16H7M10 13l-3 3 3 3"

/** 哪些歌有 MV，点了怎么看，管理员能否改配。没接上时什么都没有，界面和没有 MV 一样。 */
class MvEntry(
    private val owned: Set<Long>,
    private val open: (Track, Long) -> Unit,
    val anyVideo: Boolean = owned.isNotEmpty(),
    val adminSupported: Boolean = false,
    val canSettings: Boolean = false,
    val listeningMode: Boolean = false,
    val sandboxMode: Boolean = false,
    private val manage: (Track, Long) -> Unit = { _, _ -> },
) {
    constructor(owned: Set<Long>, open: (Track, Long) -> Unit) : this(
        owned = owned,
        open = open,
        anyVideo = owned.isNotEmpty(),
    )

    fun has(track: Track?): Boolean = owned.isNotEmpty() && track?.libraryNumber()?.let { it in owned } == true

    fun canManage(track: Track?): Boolean = MvManagePolicy.canManageTrack(
        track = track,
        canSettings = canSettings,
        listeningMode = listeningMode,
        sandboxMode = sandboxMode,
        adminSupported = adminSupported,
    )

    fun wantsManageMenu(track: Track?): Boolean = MvManagePolicy.showTrackMenuManage(
        track = track,
        hasMv = has(track),
        anyVideo = anyVideo,
        canSettings = canSettings,
        listeningMode = listeningMode,
        sandboxMode = sandboxMode,
        adminSupported = adminSupported,
    )

    fun watch(track: Track) {
        track.libraryNumber()?.let { open(track, it) }
    }

    fun openPicker(track: Track) {
        track.libraryNumber()?.let { manage(track, it) }
    }

    companion object {
        val None = MvEntry(emptySet(), { _, _ -> })
    }
}

val LocalMv = compositionLocalOf { MvEntry.None }

/** 歌曲菜单里的 MV 行：有 MV 显示「看 MV」；管理员在支持管理的服务端且扫到过视频时显示「更换 MV / 指定 MV」。 */
@Composable
internal fun MvMenuRows(
    track: Track,
    onDismiss: () -> Unit,
    onWatchMv: ((Track) -> Unit)? = null,
) {
    val mv = LocalMv.current
    val palette = LocalPalette.current
    val has = mv.has(track)
    if (onWatchMv != null && has) {
        SheetOptionRow(
            selected = false,
            onClick = {
                onDismiss()
                onWatchMv(track)
            },
            modifier = Modifier.testTag("mv.menu.watch"),
        ) {
            TfVectorIcon(icon = TfIcon.Film, tint = palette.ink2, size = DesignTokens.Layout.folderToolbarRadiusDp)
            Spacer(Modifier.width(DesignTokens.Layout.spaceXlDp))
            Text(
                text = "看 MV",
                color = palette.ink,
                fontSize = DesignTokens.TypeSize.body,
                fontWeight = FontWeight.Medium,
            )
        }
    }
    if (mv.wantsManageMenu(track)) {
        SheetOptionRow(
            selected = false,
            onClick = {
                onDismiss()
                mv.openPicker(track)
            },
            modifier = Modifier.testTag("mv.menu.manage"),
        ) {
            SvgPathIcon(pathData = MV_SWAP_ICON_PATH, tint = palette.ink2, size = DesignTokens.Layout.folderToolbarRadiusDp)
            Spacer(Modifier.width(DesignTokens.Layout.spaceXlDp))
            Text(
                text = if (has) "更换 MV" else "指定 MV",
                color = palette.ink,
                fontSize = DesignTokens.TypeSize.body,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** 有 MV 的歌才有的小标；没有就什么都不画，也不占位。看着小，能点的范围由系统补到 48dp。 */
@Composable
internal fun MvTag(track: Track?, modifier: Modifier = Modifier, big: Boolean = false, interactive: Boolean = true) {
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
            .then(if (interactive) Modifier.clickable { mv.watch(track) }.clearAndSetSemantics {
                contentDescription = "看《${track.title}》的 MV"
                role = Role.Button
                onClick { mv.watch(track); true }
            } else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        val size = if (big) DesignTokens.TypeSize.folderSmall else DesignTokens.TypeSize.folderMicro
        Text(text = "MV", color = palette.ink2, fontSize = size, lineHeight = size, fontWeight = FontWeight.SemiBold, maxLines = 1)
        TfVectorIcon(icon = TfIcon.Play, tint = palette.ink2, size = if (big) layout.spaceXlDp else layout.spaceLgDp)
    }
}

/** 列表里歌名下面那一行：有 MV 时小标排在最前，没有时原样。 */
@Composable
internal fun MvLine(track: Track?, interactive: Boolean = true, content: @Composable () -> Unit) {
    if (!LocalMv.current.has(track)) {
        content()
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        MvTag(track, interactive = interactive)
        Spacer(Modifier.width(DesignTokens.Layout.spaceSmDp))
        content()
    }
}
