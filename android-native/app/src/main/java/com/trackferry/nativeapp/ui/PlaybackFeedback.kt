package com.trackferry.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LiquidGlassSurface
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.PlaybackNotice
import com.trackferry.nativeapp.model.PlaybackSnapshot
import com.trackferry.nativeapp.network.LiveSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** 纯图标按钮没有可供读屏的文字。保留原按钮的尺寸、裁切和按压反馈。 */
internal fun Modifier.iconButton(label: String, enabled: Boolean = true, onClick: () -> Unit) =
    semantics { contentDescription = label }.clickable(enabled = enabled, role = Role.Button, onClick = onClick)

internal fun PlaybackSnapshot.canSkipFromBar() = outputTargetId != "local" || queue.size >= 2

/** 正在放的能不能搬去别的设备，同网页 `SwitchOutput.tsx` 的 useMovable：暂停也能搬，缓冲和没有歌时不能。 */
internal fun PlaybackSnapshot.canMoveFrom(output: OutputTarget, live: LiveSnapshot, sandbox: Boolean): Boolean {
    if (currentTrack == null || isBuffering) return false
    if (sandbox) return true
    return when (output.kind) {
        OutputKind.Local -> true
        OutputKind.Tv, OutputKind.Cast -> output.isOnline && remotePhase != "buffering" && remotePhase != "idle"
        OutputKind.XiaoAi -> live.onSpeaker(output.id)?.let {
            (it.trackId > 0L || it.onlineKey.isNotBlank()) && (it.phase == "paused" || it.phase == "playing" && it.ours)
        } == true
    }
}

/** 不能拖的原因，同网页 `Home.tsx` 传给 Progress 的：能拖时缓冲中也能拖。本机没就绪前先当能拖，电视没报就当不能。 */
internal fun seekBlockReason(kind: OutputKind, waiting: Boolean, duration: Long, seekable: Boolean?): String? {
    val tv = kind == OutputKind.Tv || kind == OutputKind.Cast
    return when {
        duration > 0L && (seekable ?: (kind == OutputKind.Local)) -> null
        tv -> if (waiting) "电视正在缓冲，稍候即可拖动" else "电视当前暂不支持拖动进度"
        kind == OutputKind.XiaoAi -> "这首歌在音箱上暂不支持拖动进度"
        waiting && seekable != false -> "正在缓冲，稍候即可拖动"
        else -> "当前音频流不支持拖动进度"
    }
}

internal inline fun <T> playbackResult(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}

/** 播放入口同步提交，之后通过已有播放状态等本机缓冲或远端交接结束。 */
internal class EntryPlayback(
    private val scope: CoroutineScope,
    private val playback: StateFlow<PlaybackSnapshot>?,
) {
    var waiting by mutableStateOf<String?>(null)
        private set
    private var failed by mutableStateOf(emptySet<String>())
    fun failed(key: String) = key in failed

    fun play(key: String, id: String, start: () -> Unit) {
        if (waiting != null) return
        waiting = key
        scope.launch {
            try {
                val output = playback?.value?.outputTargetId
                val error = playbackResult {
                    start()
                    if (playback == null) return@launch
                    val result = withTimeoutOrNull(30_000) {
                        playback.first { it.currentTrack?.id != id || it.outputTargetId != output || !it.isBuffering }
                    } ?: return@launch
                    if (result.currentTrack?.id != id || result.outputTargetId != output) return@launch
                    result.notice?.failed == true
                }.getOrDefault(true)
                failed = if (error) failed + key else failed - key
            } finally { waiting = null }
        }
    }
}

@Composable
internal fun rememberEntryPlayback(page: String, playback: StateFlow<PlaybackSnapshot>?): EntryPlayback =
    androidx.compose.runtime.key(page, LocalTabActive.current, LocalListSession.current) {
        val scope = rememberCoroutineScope()
        remember(scope, playback) { EntryPlayback(scope, playback) }
    }

@Composable
internal fun PlaybackSpinner(color: Color = LocalPalette.current.stone) {
    CircularProgressIndicator(
        modifier = Modifier.size(DesignTokens.Layout.controlSecondaryIconDp),
        strokeWidth = DesignTokens.Layout.space2xsDp,
        color = color,
    )
}

@Composable
internal fun BottomNotice(notice: PlaybackNotice, onDismiss: () -> Unit, modifier: Modifier = Modifier, pending: Boolean = false) {
    val palette = LocalPalette.current
    LaunchedEffect(notice, pending) {
        if (pending) return@LaunchedEffect
        delay(notice.durationMs)
        onDismiss()
    }
    // 对应网页 bad-toast-bg 和 bad-toast-ink，暗色用红色玻璃加高光，浅色用淡红渐变。
    val fill = when {
        !notice.failed -> palette.sheetSolid.copy(alpha = 0.96f)
        palette.isDark -> Color.Black.copy(alpha = 0.67f).compositeOver(palette.danger).copy(alpha = 0.42f)
        else -> Color.Transparent
    }
    val ink = when {
        !notice.failed -> palette.ink
        palette.isDark -> Color.White.copy(alpha = 0.66f).compositeOver(palette.bad)
        else -> Color.Black.copy(alpha = 0.32f).compositeOver(palette.bad)
    }
    val background = when {
        !notice.failed -> Modifier
        palette.isDark -> Modifier.background(Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.12f), 0.46f to Color.White.copy(alpha = 0.04f), 1f to Color.White.copy(alpha = 0.08f)))
        else -> Modifier.background(Brush.verticalGradient(listOf(
            palette.bad.copy(alpha = 0.06f).compositeOver(Color.White).copy(alpha = 0.94f),
            palette.bad.copy(alpha = 0.12f).compositeOver(Color.White).copy(alpha = 0.88f))))
    }
    LiquidGlassSurface(
        shape = RoundedCornerShape(DesignTokens.Layout.chipRadiusDp),
        fillOverride = fill,
        modifier = modifier.padding(DesignTokens.Layout.dockBottomMarginDp)
            .widthIn(max = DesignTokens.Layout.updateGateMaxWidthDp)
            .clickable(onClick = onDismiss),
    ) {
        Row(
            background.padding(horizontal = DesignTokens.Layout.gutterDp, vertical = DesignTokens.Layout.dockBottomMarginDp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceLgDp),
        ) {
            val dot = if (notice.failed) palette.bad else palette.ok
            if (pending) PlaybackSpinner() else Box(Modifier.size(DesignTokens.Layout.spaceMdDp).drawBehind {
                drawCircle(dot.copy(alpha = if (notice.failed) 0.18f else 0.16f), radius = size.minDimension)
                drawCircle(dot)
            })
            Text(
                text = notice.text,
                color = ink,
                fontSize = DesignTokens.TypeSize.caption,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .semantics { liveRegion = if (notice.failed) LiveRegionMode.Assertive else LiveRegionMode.Polite },
            )
            notice.action?.let { action ->
                Text(
                    text = action.label, color = palette.stone, fontSize = DesignTokens.TypeSize.body,
                    modifier = Modifier.clickable { onDismiss(); action.run() }.padding(DesignTokens.Layout.spaceMdDp),
                )
            }
        }
    }
}
