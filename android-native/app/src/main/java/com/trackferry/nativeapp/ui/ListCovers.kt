package com.trackferry.nativeapp.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.network.AdminApiHelper
import com.trackferry.nativeapp.stage.CoverArtwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLEncoder

private const val MAX_COVER = 4 * 1024 * 1024
private const val TOO_BIG = "封面不能超过 4 MB"

/** 哪些列表有自定义封面，值是版本号（换过就变，图片跟着重取）；没问到时是 null。同网页 `ListCover.tsx`。 */
private val customCovers = MutableStateFlow<Map<String, Long>?>(null)

/** 换账号或服务器时清掉内存里记下的自定义封面，免得把上一个账号的封面带过来。 */
internal fun clearListCoversCache() {
    customCovers.value = null
}

private fun coverPath(id: String) = "/api/lists/${URLEncoder.encode(id, "UTF-8").replace("+", "%20")}/cover"

/** 问一次哪些列表有自定义封面；一页放一个就够，不要放进每个格子里。 */
@Composable
internal fun RefreshListCovers(app: TrackFerryApp?) {
    val live = AdminApiHelper.rememberIsLive(app)
    val cfg = app?.serverConfig?.collectAsState()?.value
    val sessionKey = cfg?.let { Triple(it.serverId, it.deviceToken, it.lanUrl + "|" + it.wanUrl + "|" + it.isSandboxMode) }
    LaunchedEffect(app, live, sessionKey) {
        if (!live) return@LaunchedEffect
        AdminApiHelper.requestJson(app, "GET", "/api/lists/covers").onSuccess { root ->
            val ids = root.optJSONArray("ids")
            customCovers.update { old ->
                (0 until (ids?.length() ?: 0)).associate { i -> ids!!.optString(i).let { it to (old?.get(it) ?: 0L) } }
            }
        }.onFailure {
            // 同网页：读到失败当空集合，按钮仍可点；已有记录留住，等下次成功再更新
            customCovers.update { old -> old ?: emptyMap() }
        }
    }
}

/** 这个列表的自定义封面地址；没有自定义封面、没连服务端时是 null。所在页面要有 [RefreshListCovers]。 */
@Composable
internal fun rememberListCover(app: TrackFerryApp?, id: String): String? {
    val live = AdminApiHelper.rememberIsLive(app)
    val version = customCovers.collectAsState().value?.get(id) ?: return null
    return if (live) "${AdminApiHelper.activeBaseUrl(app)}${coverPath(id)}?v=$version" else null
}

/** 大封面，下面是「自定义封面 / 更换封面」和「恢复默认」。 */
@Composable
internal fun EditableListCover(id: String, artwork: ArtworkPalette, coverUrl: String?, size: Dp) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? TrackFerryApp }
    val scope = rememberCoroutineScope()
    RefreshListCovers(app)
    val custom = rememberListCover(app, id)
    val asked = customCovers.collectAsState().value != null
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    fun save(uri: Uri?) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            val result = if (uri == null) AdminApiHelper.requestJson(app, "DELETE", coverPath(id)).map { }
            else withContext(Dispatchers.IO) { runCatching { readPicture(context, uri) } }
                .fold({ AdminApiHelper.putPicture(app, coverPath(id), it) }, { Result.failure(it) })
            result.onSuccess {
                customCovers.update { old -> if (uri == null) old.orEmpty() - id else old.orEmpty() + (id to System.currentTimeMillis()) }
            }.onFailure { error = it.message ?: "没能保存封面，请重试" }
            busy = false
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) save(uri) }

    Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp)) {
        CoverArtwork(
            artwork = artwork,
            size = size,
            cornerRadius = DesignTokens.Layout.spaceXlDp,
            coverUrl = custom ?: coverUrl,
        )
        if (AdminApiHelper.rememberIsLive(app)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXlDp),
            ) {
                PwaButton(
                    text = if (busy) "正在保存" else if (custom != null) "更换封面" else "自定义封面",
                    kind = PwaBtnKind.Quiet,
                    small = true,
                    enabled = !busy && asked,
                    onClick = { picker.launch(arrayOf("image/jpeg", "image/png", "image/webp", "image/gif")) },
                )
                if (custom != null) Text(
                    text = "恢复默认",
                    color = palette.stone,
                    fontSize = DesignTokens.TypeSize.micro,
                    modifier = Modifier
                        .clickable(enabled = !busy) { save(null) }
                        .padding(vertical = DesignTokens.Layout.spaceXlDp),
                )
            }
            if (error.isNotEmpty()) Text(error, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
        }
    }
}

private fun readPicture(context: android.content.Context, uri: Uri): ByteArray {
    val input = context.contentResolver.openInputStream(uri) ?: error("无法打开所选图片")
    return input.use {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = it.read(buf)
            if (n <= 0) break
            require(out.size() + n <= MAX_COVER) { TOO_BIG }
            out.write(buf, 0, n)
        }
        out.toByteArray()
    }
}
