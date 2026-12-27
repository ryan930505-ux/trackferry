package com.trackferry.nativeapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.core.BrandCatalog
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.network.AdminApiHelper
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 管理员「界面形象」切换内容：8 套内置预设 +（若已上传）自定义图片；
 * 保存后向服务端 `PUT /api/brand` 写入，全家各端同步生效。
 */
@Composable
internal fun BrandSettingContent(app: TrackFerryApp?) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val brand by BrandCatalog.state.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeIsError by remember { mutableStateOf(false) }

    fun selectPreset(id: String) {
        if (busy || brand.preset == id) return
        if (!AdminApiHelper.isLive(app)) {
            if (id != "custom") {
                BrandCatalog.selectLocalPreset(id, context)
                notice = "已切换为「${BrandCatalog.specOf(id).name}」（演示模式）"
                noticeIsError = false
            }
            return
        }
        busy = true
        notice = null
        noticeIsError = false
        scope.launch {
            AdminApiHelper.requestJson(app, "PUT", "/api/brand", JSONObject().put("preset", id))
                .onSuccess { obj ->
                    val base = app?.activeBaseUrl().orEmpty()
                    val client = app?.apiService?.okHttpClient()
                    if (client != null) {
                        BrandCatalog.applyFromJson(base, client, obj, context)
                    }
                    notice = "已切换为「${BrandCatalog.state.value.label}」，所有设备自动同步"
                    noticeIsError = false
                }
                .onFailure { err ->
                    notice = err.message ?: "切换失败，请稍后再试"
                    noticeIsError = true
                }
            busy = false
        }
    }

    val rows = remember { BrandCatalog.presets.chunked(2) }
    Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp)) {
        rows.forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
            ) {
                pair.forEach { item ->
                    val active = brand.preset == item.id
                    val shape = RoundedCornerShape(DesignTokens.Layout.chipRadiusDp)
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(shape)
                            .background(if (active) palette.stone.copy(alpha = 0.14f) else palette.panel.copy(alpha = 0.45f))
                            .border(
                                width = if (active) DesignTokens.Layout.folderArtGapDp else DesignTokens.Glass.borderWidth,
                                color = if (active) palette.stone else palette.line,
                                shape = shape,
                            )
                            .clickable(enabled = !busy) { selectPreset(item.id) }
                            .padding(horizontal = DesignTokens.Layout.spaceLgDp, vertical = DesignTokens.Layout.spaceMdDp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                    ) {
                        Image(
                            painter = if (active && item.frameMs > 0) com.trackferry.nativeapp.core.rememberBrandHeroPainter(animate = LocalTabActive.current) else painterResource(item.markRes),
                            contentDescription = item.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(DesignTokens.Layout.folderRowIconDp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.name,
                                color = if (active) palette.inkBright else palette.ink,
                                fontSize = DesignTokens.TypeSize.body,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = item.note,
                                color = palette.ink3,
                                fontSize = DesignTokens.TypeSize.micro,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        if (brand.custom) {
            val active = brand.preset == "custom"
            val shape = RoundedCornerShape(DesignTokens.Layout.chipRadiusDp)
            val customBmp = brand.customMark ?: brand.customHero
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(if (active) palette.stone.copy(alpha = 0.14f) else palette.panel.copy(alpha = 0.45f))
                    .border(
                        width = if (active) DesignTokens.Layout.folderArtGapDp else DesignTokens.Glass.borderWidth,
                        color = if (active) palette.stone else palette.line,
                        shape = shape,
                    )
                    .clickable(enabled = !busy) { selectPreset("custom") }
                    .padding(horizontal = DesignTokens.Layout.spaceLgDp, vertical = DesignTokens.Layout.spaceMdDp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
            ) {
                if (customBmp != null) {
                    Image(
                        painter = remember(customBmp) { BitmapPainter(customBmp.asImageBitmap()) },
                        contentDescription = "自定义图片",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(DesignTokens.Layout.folderRowIconDp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "自定义图片",
                        color = if (active) palette.inkBright else palette.ink,
                        fontSize = DesignTokens.TypeSize.body,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    )
                    Text(
                        text = "已上传 512×512 透明图片",
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.micro,
                    )
                }
            }
        }

        if (!notice.isNullOrBlank()) {
            Spacer(Modifier.height(DesignTokens.Layout.space2xsDp))
            Text(
                notice.orEmpty(),
                color = if (noticeIsError) palette.bad else palette.ok,
                fontSize = DesignTokens.TypeSize.micro,
            )
        }

        SettingThinDivider()
        Text(
            text = "管理员统一设置，网页、手机、Windows 与电视自动同步。上传或裁切自定义透明图片请在网页端「设置 → 界面形象」中操作。",
            color = palette.ink3,
            fontSize = DesignTokens.TypeSize.micro,
            lineHeight = DesignTokens.TypeSize.bodyLarge,
        )
    }
}
