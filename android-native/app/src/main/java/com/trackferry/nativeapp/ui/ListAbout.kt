package com.trackferry.nativeapp.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.network.ListAbout

/** 标题下一行摘要；有细节时点一下展开，和网页的「怎么来的」一样。 */
@Composable
internal fun ListAboutBlock(about: ListAbout?, modifier: Modifier = Modifier) {
    about ?: return
    val palette = LocalPalette.current
    var open by rememberSaveable(about.summary) { mutableStateOf(false) }
    val more = about.points.isNotEmpty()
    Column(modifier.fillMaxWidth()) {
        Text(
            text = buildAnnotatedString {
                append(about.summary)
                if (more) withStyle(SpanStyle(color = palette.stone)) { append(if (open) "  怎么来的 ▴" else "  怎么来的 ▾") }
            },
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.caption,
            modifier = if (more) Modifier.clip(RoundedCornerShape(DesignTokens.Layout.folderTagRadiusDp))
                .clickable(role = Role.Button, onClickLabel = if (open) "收起来历说明" else "展开来历说明") { open = !open } else Modifier,
        )
        AnimatedVisibility(visible = open && more, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column(
                Modifier
                    .padding(top = DesignTokens.Layout.folderChipPadDp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(DesignTokens.Layout.folderPanelRadiusDp))
                    .background(palette.glassFill)
                    .border(DesignTokens.Layout.folderStrokeDp, palette.lineSoft, RoundedCornerShape(DesignTokens.Layout.folderPanelRadiusDp))
                    .padding(horizontal = DesignTokens.Layout.folderEmptyPadDp / 2, vertical = DesignTokens.Layout.folderIndentDp),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.folderBarDp),
            ) {
                about.points.forEach { p -> Text("· $p", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption) }
            }
        }
    }
}
