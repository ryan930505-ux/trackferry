package com.trackferry.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.network.AdminApiHelper
import kotlinx.coroutines.delay
import org.json.JSONObject

/** 小米账号和听歌识别此刻的样子；没读到的是空。只有管理员读得到。 */
internal data class VoiceDevice(val name: String, val state: String, val error: String) {
    val text: String get() = listOf(name, when (state) {
        "starting" -> "正在连接"
        "listening" -> "正在听"
        "error" -> "读取失败"
        "paused" -> "已暂停"
        "unsupported" -> "这个型号暂不支持"
        else -> "没有在听"
    }, error).filter { it.isNotBlank() }.joinToString(" ")
}

internal data class VoiceStatus(
    val linked: Boolean? = null,
    val relink: Boolean = false,
    /** 为什么没在听；在听是空串。 */
    val paused: String? = null,
    val watching: Int = 0,
    val devices: List<VoiceDevice> = emptyList(),
) {
    /** 小米账号没关联或登录失效，“更多”和“设置”上点一个点，同网页 `App.tsx` 的 needsAttention。 */
    val needsAttention: Boolean get() = linked == false || relink

    fun withAccount(root: JSONObject): VoiceStatus {
        val account = root.optJSONObject("account") ?: return this
        return copy(linked = account.optBoolean("linked", false), relink = account.optBoolean("relink_required", false))
    }

    fun withObserver(root: JSONObject): VoiceStatus {
        val rows = root.optJSONArray("devices")
        val devices = (0 until (rows?.length() ?: 0)).mapNotNull { i ->
            rows?.optJSONObject(i)?.let { VoiceDevice(it.optString("name"), it.optString("state"), it.optString("error")) }
        }
        return copy(paused = root.optString("paused"), watching = devices.size, devices = devices)
    }
}

internal enum class NoticeGo { LinkAccount, Settings, Speakers }

internal data class HomeNotice(
    val text: String,
    val act: String? = null,
    val go: NoticeGo? = null,
    val error: Boolean = false,
    val dismissible: Boolean = false,
)

/** 此刻页顶上的提示，条件和说法同网页 `Home.tsx` 的 alerts。[hidden]：用户关掉了语音提示。 */
internal fun homeNotices(status: VoiceStatus, hidden: Boolean): List<HomeNotice> = when (status.paused) {
    null -> null
    "relink_required" -> HomeNotice("小米登录已失效，听不到点歌", "重新登录", NoticeGo.LinkAccount, error = true)
    "sleep" -> HomeNotice("在睡眠时段，说话点歌没反应，从这里送歌照常")
    "unlinked" -> HomeNotice("还没有关联小米账号，听不到点歌", "关联账号", NoticeGo.LinkAccount, dismissible = true)
    "off" -> HomeNotice("听歌识别已关闭，说话点歌没反应，从这里送歌照常", "去打开", NoticeGo.Settings, dismissible = true)
    "" -> HomeNotice("还没有音箱在听", "去选音箱", NoticeGo.Speakers, dismissible = true).takeIf { status.watching == 0 }
    else -> null
}?.takeUnless { hidden && it.dismissible }.let(::listOfNotNull)

/**
 * 管理员才去读，别人一直是空的。[home] 时每 8 秒看一次听歌状态，同网页；
 * 小米账号在 [visit] 变化（换页、从设置里回来）时重读。
 */
@Composable
internal fun rememberVoiceStatus(app: TrackFerryApp, allowed: Boolean, home: Boolean, visit: Any): VoiceStatus {
    val on = AdminApiHelper.rememberIsLive(app) && allowed
    var status by remember(on) { mutableStateOf(VoiceStatus()) }
    LaunchedEffect(on, visit) {
        if (on) AdminApiHelper.requestJson(app, "GET", "/api/xiaomi").onSuccess { status = status.withAccount(it) }
    }
    LaunchedEffect(on, home) {
        while (on && home) {
            AdminApiHelper.requestJson(app, "GET", "/api/observer").onSuccess { status = status.withObserver(it) }
            delay(8_000L)
        }
    }
    return status
}

/** 顶栏下面的提示条，网页 `.scene-alerts`：离顶栏 2，一条 44 高，下面的内容一共让出 56。 */
@Composable
internal fun HomeNotices(notices: List<HomeNotice>, onGo: (NoticeGo) -> Unit, onDismiss: () -> Unit) {
    if (notices.isEmpty()) return
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    Column(
        verticalArrangement = Arrangement.spacedBy(layout.spaceSmDp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = layout.gutterDp, end = layout.gutterDp, top = layout.space2xsDp + layout.trackCoverRadiusDp, bottom = layout.space2xsDp),
    ) {
        for (notice in notices) {
            val shape = RoundedCornerShape(layout.chipRadiusDp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(layout.spaceLgDp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = layout.chipHeightDp)
                    .clip(shape)
                    .background(palette.sheetSolid.copy(alpha = 0.94f))
                    .border(layout.folderDividerDp, palette.line, shape)
                    .padding(start = layout.gutterDp, end = layout.spaceSmDp),
            ) {
                Text(
                    text = notice.text,
                    color = if (notice.error) palette.bad else palette.ink,
                    fontSize = DesignTokens.TypeSize.folderNote,
                    lineHeight = DesignTokens.TypeSize.folderNoteLineHeight,
                    modifier = Modifier.weight(1f).padding(vertical = layout.spaceXsDp),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (notice.act != null && notice.go != null) {
                        // 看得见的是 34 高，能按的是整条 44
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.heightIn(min = layout.chipHeightDp).clickable(role = Role.Button) { onGo(notice.go) },
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .heightIn(min = layout.folderRowIconDp)
                                    .clip(CircleShape)
                                    .background(palette.ink.copy(alpha = 0.12f))
                                    .padding(horizontal = layout.space2xlDp),
                            ) {
                                Text(notice.act, color = palette.ink, fontSize = DesignTokens.TypeSize.folderNote, maxLines = 1)
                            }
                        }
                    }
                    if (notice.dismissible) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .width(layout.folderTouchDp)
                                .heightIn(min = layout.chipHeightDp)
                                .semantics { contentDescription = "关闭提示" }
                                .clickable(role = Role.Button, onClick = onDismiss),
                        ) {
                            TfVectorIcon(icon = TfIcon.Close, tint = palette.ink3, size = layout.spaceXlDp)
                        }
                    }
                }
            }
        }
    }
}

/** 关提示前问一句，网页的“关闭语音提示”。 */
@Composable
internal fun HideVoiceHintContent(onCancel: () -> Unit, onHide: (forever: Boolean) -> Unit) {
    val palette = LocalPalette.current
    val layout = DesignTokens.Layout
    var forever by remember { mutableStateOf(true) }
    Column(
        verticalArrangement = Arrangement.spacedBy(layout.space3xlDp),
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = layout.spaceXlDp, vertical = layout.spaceXsDp),
    ) {
        Text(
            "如果平时只在网页、手机或电视上听歌，不使用小爱语音点歌，可以关闭这条提示。之后随时仍可在「音箱」页开启语音接管。",
            color = palette.ink2,
            fontSize = DesignTokens.TypeSize.folderTitle,
            lineHeight = DesignTokens.TypeSize.bodyLargeLineHeight,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(layout.spaceLgDp),
            modifier = Modifier.heightIn(min = layout.chipHeightDp).toggleable(forever, role = Role.Checkbox) { forever = it },
        ) {
            val box = RoundedCornerShape(layout.spaceXsDp)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(layout.gutterDp)
                    .clip(box)
                    .then(if (forever) Modifier.background(palette.stone) else Modifier.border(layout.hairlineDp, palette.ink3, box)),
            ) {
                if (forever) TfVectorIcon(icon = TfIcon.Check, tint = palette.inkOnStone, size = layout.spaceXlDp)
            }
            Text("不再提示", color = palette.ink, fontSize = DesignTokens.TypeSize.folderTitle)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(layout.spaceLgDp, Alignment.End),
            modifier = Modifier.fillMaxWidth(),
        ) {
            PwaButton(text = "取消", kind = PwaBtnKind.Quiet, onClick = onCancel)
            PwaButton(text = "关闭提示", kind = PwaBtnKind.Primary, onClick = { onHide(forever) })
        }
    }
}

/** “需要处理”的小圆点，贴在字的右边，不占位置。 */
@Composable
internal fun AttentionDot(modifier: Modifier = Modifier) {
    Spacer(
        modifier
            .size(DesignTokens.Layout.folderTagRadiusDp)
            .clip(CircleShape)
            .background(LocalPalette.current.stone)
            .semantics { contentDescription = "需要处理" },
    )
}
