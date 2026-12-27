package com.trackferry.nativeapp.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.trackferry.nativeapp.design.spec
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.trackferry.nativeapp.BuildConfig
import com.trackferry.nativeapp.core.clockText
import com.trackferry.nativeapp.core.dayText
import com.trackferry.nativeapp.core.sourceTracks
import com.trackferry.nativeapp.core.totalArtists
import com.trackferry.nativeapp.core.totalTracks
import com.trackferry.nativeapp.core.SourceCatalog
import com.trackferry.nativeapp.R
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.network.AdminApiException
import com.trackferry.nativeapp.network.AdminApiHelper
import com.trackferry.nativeapp.network.ClientApiService
import org.json.JSONArray
import org.json.JSONObject
import com.trackferry.nativeapp.core.TfCoreBridge
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.GlassBottomSheet
import com.trackferry.nativeapp.design.LiquidGlassSurface
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.SvgPathIcon
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfSlider
import com.trackferry.nativeapp.design.TfSwitch
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.design.floatingFill
import com.trackferry.nativeapp.design.rememberIosFlingBehavior
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.model.DiscoveredServer
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.PerformanceTier
import com.trackferry.nativeapp.model.RouteStatus
import com.trackferry.nativeapp.model.SandboxSimulationState
import com.trackferry.nativeapp.model.ServerConfig
import com.trackferry.nativeapp.stage.CoverArtwork
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

private val subPageBottomClearance = DesignTokens.Layout.dockHeightDp + DesignTokens.Layout.nowBarHeightDp + 38.dp

@Composable
private fun SourceBadgeIcon(
    sourceKey: String,
    size: Dp = 28.dp,
    cornerRadius: Dp = DesignTokens.Layout.trackCoverRadiusDp,
    modifier: Modifier = Modifier,
) {
    com.trackferry.nativeapp.ui.SourceBadgeIcon(
        source = sourceKey,
        size = size,
        modifier = modifier.clip(RoundedCornerShape(cornerRadius)),
    )
}

// ═════════════════════════════════════════════════════════════════════════════
// 子页通用组件：顶层弹窗包装器 & 正版音源图标
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun SubPageGlassDialogSheet(
    title: String,
    subtitle: String? = null,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        GlassBottomSheet(
            visible = true,
            title = title,
            subtitle = subtitle,
            onDismiss = onDismiss,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                content = content,
            )
        }
    }
}

private fun defaultArtworkFor(seed: Int): ArtworkPalette = when (seed % 4) {
    0 -> ArtworkPalette(Color(0xFF4F7B82), Color(0xFF28464E), Color(0xFFD8B898), 0)
    1 -> ArtworkPalette(Color(0xFF6E7D6A), Color(0xFF324034), Color(0xFFE6C89E), 1)
    2 -> ArtworkPalette(Color(0xFF6B657E), Color(0xFF2C2A3B), Color(0xFFF0C6A8), 2)
    else -> ArtworkPalette(Color(0xFF4C687A), Color(0xFF1F3442), Color(0xFF9ED4D6), 3)
}

/** Canvas 绘制圆柱形小爱音箱机身（带顶部光环：接管琥珀金、观察青蓝、关闭暗灰） */
@Composable
internal fun SpeakerBodyIcon(
    mode: String,
    listening: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val rx = w * 0.39f
        val ry = h * 0.088f
        val cx = w * 0.5f
        val topY = h * 0.16f
        val botY = h * 0.86f

        // 底部投影（对齐 Speaker.tsx:156）
        drawOval(
            color = Color.Black.copy(alpha = 0.42f),
            topLeft = Offset(cx - rx * 1.02f, botY - ry * 0.35f),
            size = Size(rx * 2.04f, ry * 1.45f),
        )

        // 圆柱主体深黑金属渐变（对齐 Speaker.tsx:153, 157）
        val bodyPath = Path().apply {
            moveTo(cx - rx, topY)
            lineTo(cx - rx, botY)
            cubicTo(cx - rx, botY + ry * 1.25f, cx + rx, botY + ry * 1.25f, cx + rx, botY)
            lineTo(cx + rx, topY)
            close()
        }
        drawPath(
            path = bodyPath,
            brush = Brush.horizontalGradient(
                0f to Color(0xFF0B0E11),
                0.28f to Color(0xFF4A535B),
                0.55f to Color(0xFF262C32),
                1f to Color(0xFF07090B),
                startX = cx - rx,
                endX = cx + rx,
            ),
        )

        // 45° 斜向蜂窝网孔点阵（对齐 Speaker.tsx:154, 158）
        val meshTop = topY + ry * 1.1f
        val meshBot = botY + ry * 0.55f
        val step = (w * 0.072f).coerceAtLeast(2.2f)
        val dotR = step * 0.24f
        var row = 0
        var y = meshTop
        while (y < meshBot) {
            val offsetX = if (row % 2 == 0) 0f else step * 0.5f
            var x = (cx - rx) + step * 0.45f + offsetX
            while (x < cx + rx - step * 0.35f) {
                drawCircle(
                    color = Color.Black.copy(alpha = 0.45f),
                    radius = dotR,
                    center = Offset(x, y),
                )
                x += step
            }
            y += step * 0.88f
            row++
        }

        // 顶盖深黑椭圆（对齐 Speaker.tsx:159）
        drawOval(
            color = Color(0xFF15191D),
            topLeft = Offset(cx - rx, topY - ry),
            size = Size(rx * 2f, ry * 2f),
        )

        // 顶部状态光环（对齐 Speaker.tsx:160）
        val ringColor = when (mode) {
            "takeover" -> if (listening) palette.stone else palette.stone.copy(alpha = 0.55f)
            "observe" -> if (listening) palette.teal else palette.teal.copy(alpha = 0.5f)
            else -> Color(0xFF4B555D)
        }
        drawOval(
            color = ringColor,
            topLeft = Offset(cx - rx * 0.78f, topY - ry * 0.72f),
            size = Size(rx * 1.56f, ry * 1.44f),
            style = Stroke(width = 2.2.dp.toPx()),
        )
    }
}

@Composable
internal fun CastPolling(enabled: Boolean, app: TrackFerryApp?, scanning: Boolean, poll: suspend () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val active = LocalTabActive.current
    LaunchedEffect(owner, app, enabled, active, scanning) {
        if (enabled && active) owner.repeatOnLifecycle(Lifecycle.State.STARTED) { poll() }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// 2. 电视和投放子页 (TVSubPage —— 1:1 复刻 TVDevices.tsx + CastDevices.tsx)
// ═════════════════════════════════════════════════════════════════════════════

internal data class TvDeviceItem(
    val id: String,
    val name: String,
    val online: Boolean,
)

internal fun parseTvDevicesJson(root: JSONObject, onlineIds: Set<String> = emptySet()): List<TvDeviceItem> {
    val arr = root.optJSONArray("tvs")
        ?: root.optJSONArray("devices")
        ?: root.optJSONArray("items")
        ?: return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id")
            if (id.isBlank()) continue
            val kind = obj.optString("kind").trim()
            if (kind.isNotEmpty() && !kind.equals("tv", ignoreCase = true)) continue
            val online = obj.optBoolean("online", false) || id in onlineIds
            add(TvDeviceItem(id = id, name = obj.optString("name", id), online = online))
        }
    }
}

internal fun isTvPasswordRequired(err: Throwable?): Boolean =
    err is AdminApiException && err.statusCode == 403 && err.errorCode == "tv_password_required"

internal fun buildTvPairPayload(code: String, password: String?): JSONObject =
    JSONObject().put("code", code).apply {
        if (password != null) put("password", password)
    }

private data class CastDeviceItem(
    val id: String,
    val name: String,
    val kind: String, // "DLNA" | "Chromecast"
    val model: String,
    val on: Boolean,
    val online: Boolean,
    val present: Boolean,
)

@Composable
fun TVSubPage(onBack: () -> Unit) {
    val palette = LocalPalette.current
    val ctx = LocalContext.current
    val app = ctx.applicationContext as? TrackFerryApp
    val scope = rememberCoroutineScope()
    val isLive = AdminApiHelper.rememberIsLive(app)
    val currentMe by (app?.currentMe?.collectAsState()
        ?: remember { mutableStateOf(com.trackferry.nativeapp.model.ClientMeInfo()) })
    val canSettings = currentMe.canSettings

    val tvs = remember {
        demoSeed(app) { listOf(
            TvDeviceItem("tv_living", "客厅电视", true),
            TvDeviceItem("tv_bed", "卧室投影仪", false),
        ) }
    }
    val castDevices = remember {
        demoSeed(app) { listOf(
            CastDeviceItem("cast_1", "客厅回音壁", "DLNA", "Sonos Beam", on = true, online = true, present = true),
            CastDeviceItem("cast_2", "书房显示器", "Chromecast", "Google TV", on = false, online = false, present = true),
        ) }
    }

    var showPairSheet by remember { mutableStateOf(false) }
    var editingTv by remember { mutableStateOf<TvDeviceItem?>(null) }
    var removingTvId by remember { mutableStateOf<String?>(null) }
    var tvError by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var castPollBackoff by remember { mutableStateOf(false) }
    var localCastNote by remember { mutableStateOf<String?>(null) }
    // 旧服务器没有这项服务时整块不出现；没读到前不说“没找到”
    var tvAvailable by remember { mutableStateOf(true) }
    var tvsRead by remember { mutableStateOf(!isLive) }
    var castAvailable by remember { mutableStateOf(true) }
    var castRead by remember { mutableStateOf(!isLive) }
    var castHint by remember { mutableStateOf("") }
    var castError by remember { mutableStateOf<String?>(null) }
    var pollError by remember { mutableStateOf<String?>(null) }
    var castBusy by remember { mutableStateOf<String?>(null) }
    val castSettingsIntent = remember(ctx) { android.content.Intent(android.provider.Settings.ACTION_CAST_SETTINGS) }
    val hasSystemCast = remember(castSettingsIntent) {
        runCatching { castSettingsIntent.resolveActivity(ctx.packageManager) != null }.getOrDefault(false)
    }

    fun applyTvDevicesJson(root: JSONObject, onlineIds: Set<String> = emptySet()) {
        if (root.optJSONArray("tvs") == null && root.optJSONArray("devices") == null && root.optJSONArray("items") == null) {
            return
        }
        val parsed = parseTvDevicesJson(root, onlineIds)
        tvs.clear()
        tvs.addAll(parsed)
    }

    fun applyCastDevicesJson(root: JSONObject) {
        castHint = if (root.isNull("error")) "" else root.optString("error")
        scanning = root.optBoolean("scanning", false)
        castPollBackoff = false
        castRead = true
        val arr = root.optJSONArray("devices") ?: root.optJSONArray("items") ?: JSONArray()
        val parsed = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                if (id.isBlank()) continue
                add(
                    CastDeviceItem(
                        id = id,
                        name = obj.optString("name", id),
                        kind = if (obj.optString("kind").equals("chromecast", ignoreCase = true)) "Chromecast" else "DLNA",
                        model = obj.optString("model", ""),
                        on = obj.optBoolean("on", obj.optBoolean("enabled", false)),
                        online = obj.optBoolean("online", false),
                        present = obj.optBoolean("present", true),
                    ),
                )
            }
        }
        castDevices.clear()
        castDevices.addAll(parsed)
    }

    LaunchedEffect(app, isLive) {
        if (!isLive) return@LaunchedEffect
        AdminApiHelper.requestJson(app, "GET", "/api/client/v1/outputs")
            .onSuccess { applyTvDevicesJson(it) }
        if (canSettings) AdminApiHelper.requestJson(app, "GET", "/api/tv/devices")
            .onSuccess { root -> tvs.addAll(parseTvDevicesJson(root).filter { d -> tvs.none { it.id == d.id } }) } // 关着的也列出来
            .onFailure { err -> if ((err as? AdminApiException)?.statusCode == 404) tvAvailable = false }
        tvsRead = true
    }
    // 正在找时很快再看一次，平时隔一会儿看设备上没上线，同网页 CastDevices.tsx
    CastPolling(isLive && castAvailable, app, scanning) {
        if (castPollBackoff) delay(8_000L)
        while (castAvailable) {
            AdminApiHelper.requestJson(app, "GET", "/api/cast")
                .onSuccess {
                    pollError = null
                    castPollBackoff = false
                    if (castBusy == null) applyCastDevicesJson(it)
                }
                .onFailure { err ->
                    if ((err as? AdminApiException)?.statusCode == 404) castAvailable = false else {
                        pollError = err.message
                        castPollBackoff = true
                        scanning = false
                    }
                }
            delay(if (scanning) 1_200L else 8_000L)
        }
    }

    val listState = rememberLazyListState()
    val scrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 48 }
    }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            flingBehavior = rememberIosFlingBehavior(),
            contentPadding = PaddingValues(
                start = DesignTokens.Layout.gutterDp,
                end = DesignTokens.Layout.gutterDp,
                top = statusTop + DesignTokens.Layout.updateBadgeDp + DesignTokens.Layout.spaceMdDp,
                bottom = subPageBottomClearance + navBarBottom(),
            ),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
            modifier = Modifier.fillMaxSize().fadeUnderTopBar(),
        ) {
            // ── 电视区块 ──
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "电视",
                    color = palette.inkBright,
                    fontSize = 32.sp,
                    lineHeight = 38.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (canSettings && tvAvailable) Box(
                    modifier = Modifier
                        .widthIn(min = DesignTokens.Layout.auroraButtonDp)
                        .heightIn(min = DesignTokens.Layout.chipHeightDp)
                        .clip(RoundedCornerShape(DesignTokens.Layout.spaceSmDp))
                        .background(palette.stone)
                        .clickable {
                            app?.haptics?.lightTick()
                            showPairSheet = true
                        }
                        .padding(horizontal = DesignTokens.Layout.space4xlDp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "配对电视",
                        color = palette.inkOnStone,
                        fontSize = DesignTokens.TypeSize.body,
                        fontWeight = FontWeight(520),
                        maxLines = 1,
                    )
                }
            }
        }

        item {
            if (tvs.isEmpty()) {
                if (!tvAvailable || tvsRead) Text(
                    text = if (tvAvailable) "打开电视上的 TrackFerry，选择服务器后输入屏幕上的配对码。" else "这台服务器没有启用电视服务。",
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.folderNote,
                    lineHeight = DesignTokens.TypeSize.folderNoteLineHeight,
                )
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    tvs.forEach { tv ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = DesignTokens.Layout.trackRowMinHeightDp)
                                .padding(vertical = DesignTokens.Layout.spaceMdDp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXlDp),
                        ) {
                            SvgPathIcon(
                                pathData = "M3 5h18v12H3zM8 20h8",
                                tint = palette.ink2,
                                size = DesignTokens.Layout.chipRadiusDp,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tv.name,
                                    color = palette.inkBright,
                                    fontSize = DesignTokens.TypeSize.pickTitle,
                                    lineHeight = DesignTokens.TypeSize.pickTitleLineHeight,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (tv.online) "在线" else "离线",
                                    color = if (tv.online) palette.teal else palette.ink2,
                                    fontSize = DesignTokens.TypeSize.caption,
                                    lineHeight = DesignTokens.TypeSize.captionLineHeight,
                                )
                            }
                            if (canSettings) Box(
                                modifier = Modifier
                                    .heightIn(min = DesignTokens.Layout.chipHeightDp)
                                    .clip(RoundedCornerShape(DesignTokens.Layout.spaceSmDp))
                                    .clickable {
                                        app?.haptics?.lightTick()
                                        editingTv = tv
                                    }
                                    .padding(horizontal = DesignTokens.Layout.spaceSmDp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "重命名",
                                    color = palette.ink2,
                                    fontSize = DesignTokens.TypeSize.body,
                                    fontWeight = FontWeight(520),
                                    maxLines = 1,
                                )
                            }
                            if (canSettings) Box(
                                modifier = Modifier
                                    .heightIn(min = DesignTokens.Layout.chipHeightDp)
                                    .clip(RoundedCornerShape(DesignTokens.Layout.spaceSmDp))
                                    .clickable(enabled = removingTvId == null) {
                                        app?.haptics?.lightTick()
                                        tvError = null
                                        if (!AdminApiHelper.isLive(app)) {
                                            tvs.removeAll { it.id == tv.id }
                                        } else {
                                            val oldIdx = tvs.indexOfFirst { it.id == tv.id }
                                            if (oldIdx < 0) return@clickable
                                            val backup = tvs[oldIdx]
                                            removingTvId = tv.id
                                            scope.launch {
                                                AdminApiHelper.requestJson(app, "DELETE", "/api/tv/devices/${tv.id}")
                                                    .onSuccess {
                                                        tvs.removeAll { it.id == backup.id }
                                                        tvError = null
                                                    }
                                                    .onFailure { err ->
                                                        if (tvs.none { it.id == backup.id }) {
                                                            tvs.add(oldIdx.coerceIn(0, tvs.size), backup)
                                                        }
                                                        tvError = err.message ?: "解除配对失败"
                                                    }
                                                removingTvId = null
                                            }
                                        }
                                    }
                                    .padding(horizontal = DesignTokens.Layout.spaceSmDp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "解除配对",
                                    color = palette.ink2,
                                    fontSize = DesignTokens.TypeSize.body,
                                    fontWeight = FontWeight(520),
                                    maxLines = 1,
                                )
                            }
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(DesignTokens.Layout.hairlineDp)
                                .background(palette.ink.copy(alpha = 0.10f)),
                        )
                    }
                }
            }
            if (!tvError.isNullOrBlank()) {
                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                Text(tvError.orEmpty(), color = palette.bad, fontSize = DesignTokens.TypeSize.micro)
            }
        }

        // ── 投放区块 ──
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "投放",
                        color = palette.inkBright,
                        fontSize = DesignTokens.TypeSize.titleHero,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (castAvailable) Text(
                        text = if (scanning) "正在搜索…" else "重新搜索",
                        color = if (scanning) palette.ink3 else palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                            .clickable(enabled = canSettings && !scanning) {
                                app?.haptics?.lightTick()
                                castPollBackoff = false
                                scanning = true
                                castError = null
                                scope.launch {
                                    if (AdminApiHelper.isLive(app)) {
                                        // 搜完之前由页面那份轮询接着看，这里只发起搜索
                                        AdminApiHelper.requestJson(app, "POST", "/api/cast/scan")
                                            .onSuccess { applyCastDevicesJson(it) }
                                            .onFailure { err -> scanning = false; castError = err.message }
                                    } else {
                                        delay(1100L)
                                        scanning = false
                                    }
                                }
                            }
                            .padding(horizontal = DesignTokens.Layout.trackCoverRadiusDp, vertical = DesignTokens.Layout.dockCapsulePaddingDp),
                    )
                }
                if (castAvailable) Text(
                    text = "打开的设备会出现在「播放到」和「切换输出」里，由服务器直接控制，手机关了也照样放。",
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.caption,
                    lineHeight = 19.sp,
                )

                val castSays = when {
                    !castAvailable || !castRead -> ""
                    castDevices.isNotEmpty() -> castHint
                    scanning -> "正在局域网里找 DLNA 和 Chromecast 设备…"
                    else -> castHint.ifBlank { "局域网里没找到 DLNA 或 Chromecast 设备。确认设备已开机、和服务器在同一个网段。" }
                }
                if (castSays.isNotBlank()) Text(
                    text = castSays,
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.caption,
                    lineHeight = DesignTokens.TypeSize.captionLineHeight,
                )

                // DLNA / Chromecast 设备列表
                Column(modifier = Modifier.fillMaxWidth()) {
                    castDevices.forEachIndexed { idx, dev ->
                        if (idx > 0) {
                            Box(Modifier.fillMaxWidth().height(0.5.dp).background(palette.lineSoft))
                        }
                        val stateLabel = when {
                            dev.on && dev.online -> "在线"
                            dev.on && dev.present -> "连接中"
                            dev.on -> "不在网络上"
                            dev.present -> "未打开"
                            else -> ""
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = DesignTokens.Layout.dockBottomMarginDp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TfVectorIcon(icon = TfIcon.Cast, tint = palette.ink2, size = 21.dp)
                            Spacer(Modifier.width(DesignTokens.Layout.dockBottomMarginDp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = dev.name,
                                    color = palette.inkBright,
                                    fontSize = DesignTokens.TypeSize.body,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = listOf(dev.kind, dev.model, stateLabel).filter { it.isNotBlank() }.joinToString(" · "),
                                    color = if (dev.on && dev.online) palette.ok else palette.ink3,
                                    fontSize = DesignTokens.TypeSize.micro,
                                )
                            }
                            TfSwitch(
                                checked = dev.on,
                                enabled = canSettings && castBusy != dev.id,
                                onCheckedChange = { checked ->
                                    val i = castDevices.indexOfFirst { it.id == dev.id }
                                    if (i >= 0) {
                                        castDevices[i] = dev.copy(on = checked, online = checked && dev.online)
                                    }
                                    if (AdminApiHelper.isLive(app)) {
                                        castBusy = dev.id
                                        castError = null
                                        scope.launch {
                                            AdminApiHelper.requestJson(
                                                app,
                                                "PUT",
                                                "/api/cast/${dev.id}",
                                                JSONObject().put("on", checked),
                                            ).onSuccess { listing ->
                                                applyCastDevicesJson(listing)
                                            }.onFailure { err ->
                                                val ri = castDevices.indexOfFirst { it.id == dev.id }
                                                if (ri >= 0) castDevices[ri] = dev
                                                castError = err.message ?: "切换投放设备失败"
                                            }
                                            castBusy = null
                                        }
                                    }
                                },
                            )
                        }
                    }
                }

                if (hasSystemCast) {
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(palette.lineSoft))

                    // 从这台设备投放
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = DesignTokens.Layout.dockCapsulePaddingDp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "从这台设备投放",
                                color = palette.inkBright,
                                fontSize = DesignTokens.TypeSize.body,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = "打开手机系统的投屏设置，把本机正在放的声音送出去。",
                                color = palette.ink2,
                                fontSize = DesignTokens.TypeSize.caption,
                                lineHeight = 18.sp,
                            )
                        }
                        Spacer(Modifier.width(DesignTokens.Layout.dockBottomMarginDp))
                        Text(
                            text = "选择设备",
                            color = palette.ink,
                            fontSize = DesignTokens.TypeSize.caption,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                                .clickable {
                                    app?.haptics?.lightTick()
                                    // 打开系统的投屏设置，由系统去找设备和连接
                                    localCastNote = runCatching {
                                        ctx.startActivity(
                                            android.content.Intent(castSettingsIntent)
                                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }.fold({ null }, { "这台手机没有系统投屏设置" })
                                }
                                .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp, vertical = DesignTokens.Layout.trackCoverRadiusDp),
                        )
                    }
                    if (!localCastNote.isNullOrBlank()) {
                        Text(localCastNote.orEmpty(), color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                    }
                }
                (castError ?: pollError)?.let { Text(it, color = palette.bad, fontSize = DesignTokens.TypeSize.caption) }
            }
        }
        }

        SubPageFloatingTopBar(
            title = "电视和投放",
            scrolled = scrolled,
            onBack = onBack,
            onScrollTop = { scope.launch { listState.scrollToPageItem(0) } },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    // 6 位配对码弹窗
    if (showPairSheet) {
        var pairCode by remember { mutableStateOf("") }
        var pairPassword by remember { mutableStateOf<String?>(null) }
        var pairBusy by remember { mutableStateOf(false) }
        var pairError by remember { mutableStateOf<String?>(null) }
        fun closePairSheet() {
            if (pairBusy) return
            pairCode = ""
            pairPassword = null
            pairError = null
            showPairSheet = false
        }

        SubPageGlassDialogSheet(
            title = "配对电视",
            subtitle = "打开电视上的 TrackFerry，输入屏幕上显示的 6 位配对码",
            onDismiss = { closePairSheet() },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                        .background(palette.elevated.copy(alpha = 0.78f))
                        .border(DesignTokens.Glass.borderWidth, palette.lineSoft, RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                        .padding(horizontal = DesignTokens.Layout.gutterDp, vertical = DesignTokens.Layout.playerCoverRadiusDp),
                ) {
                    if (pairCode.isEmpty()) {
                        Text("输入 6 位数字配对码", color = palette.ink3, fontSize = DesignTokens.TypeSize.bodyLarge)
                    }
                    BasicTextField(
                        value = pairCode,
                        onValueChange = { v ->
                            pairCode = v.filter { it.isDigit() }.take(6)
                            pairPassword = null
                            pairError = null
                        },
                        enabled = !pairBusy,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = palette.inkBright,
                            fontSize = DesignTokens.TypeSize.titleHero,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = DesignTokens.TypeSize.micro / 2,
                        ),
                        cursorBrush = SolidColor(palette.stone),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (pairPassword != null) {
                    Text(
                        text = "这台电视通过反代或外网连接。请核对电视上的配对码，再输入管理员密码。",
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption,
                    )
                    SubPasswordField(
                        label = "管理员密码",
                        value = pairPassword.orEmpty(),
                        enabled = !pairBusy,
                        onValueChange = {
                            pairPassword = it
                            pairError = null
                        },
                    )
                }
                if (!pairError.isNullOrBlank()) {
                    Text(pairError.orEmpty(), color = palette.bad, fontSize = DesignTokens.TypeSize.micro)
                }
                val canSubmitPair = !pairBusy && pairCode.length == 6 && pairPassword != ""
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DesignTokens.Layout.chipHeightDp)
                        .clip(RoundedCornerShape(DesignTokens.Layout.chipRadiusDp))
                        .background(if (canSubmitPair) palette.stone else palette.stone.copy(alpha = 0.35f))
                        .clickable(enabled = canSubmitPair) {
                            if (!AdminApiHelper.isLive(app)) {
                                tvs.add(
                                    0,
                                    TvDeviceItem(
                                        id = "tv_${System.currentTimeMillis()}",
                                        name = "客厅电视 ${pairCode.takeLast(2)}",
                                        online = true,
                                    ),
                                )
                                pairCode = ""
                                pairPassword = null
                                pairError = null
                                showPairSheet = false
                            } else {
                                val submitCode = pairCode
                                val submitPassword = pairPassword
                                pairBusy = true
                                pairError = null
                                scope.launch {
                                    AdminApiHelper.requestJson(
                                        app,
                                        "POST",
                                        "/api/tv/devices",
                                        buildTvPairPayload(submitCode, submitPassword),
                                    ).onSuccess {
                                        val onlineIds = mutableSetOf<String>()
                                        AdminApiHelper.requestJson(app, "GET", "/api/tv/outputs").onSuccess { outRoot ->
                                            val arr = outRoot.optJSONArray("devices") ?: return@onSuccess
                                            for (i in 0 until arr.length()) {
                                                val o = arr.optJSONObject(i) ?: continue
                                                if (o.optBoolean("online", false)) {
                                                    o.optString("id").takeIf { it.isNotBlank() }?.let(onlineIds::add)
                                                }
                                            }
                                        }
                                        AdminApiHelper.requestJson(app, "GET", "/api/tv/devices")
                                            .onSuccess { applyTvDevicesJson(it, onlineIds) }
                                        pairBusy = false
                                        pairCode = ""
                                        pairPassword = null
                                        pairError = null
                                        tvError = null
                                        showPairSheet = false
                                    }.onFailure { err ->
                                        pairBusy = false
                                        if (isTvPasswordRequired(err)) {
                                            pairPassword = ""
                                            pairError = null
                                        } else {
                                            pairError = err.message ?: "配对码无效或已过期"
                                        }
                                    }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (pairBusy) "正在配对…" else "确认配对",
                        color = palette.inkOnStone,
                        fontSize = DesignTokens.TypeSize.body,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }

    // 重命名电视弹窗（1:1 复刻 TVDevices.tsx:63-69）
    val tvToEdit = editingTv
    if (tvToEdit != null) {
        var draftName by remember(tvToEdit.id) { mutableStateOf(tvToEdit.name) }
        var renameBusy by remember(tvToEdit.id) { mutableStateOf(false) }
        var renameError by remember(tvToEdit.id) { mutableStateOf<String?>(null) }
        SubPageGlassDialogSheet(
            title = "电视名称",
            onDismiss = { if (!renameBusy) editingTv = null },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                        .background(palette.elevated.copy(alpha = 0.78f))
                        .border(DesignTokens.Glass.borderWidth, palette.lineSoft, RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                        .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp, vertical = DesignTokens.Layout.dockBottomMarginDp),
                ) {
                    if (draftName.isEmpty()) {
                        Text("例如 客厅电视", color = palette.ink3, fontSize = DesignTokens.TypeSize.body)
                    }
                    BasicTextField(
                        value = draftName,
                        onValueChange = {
                            draftName = it.take(20)
                            renameError = null
                        },
                        enabled = !renameBusy,
                        singleLine = true,
                        textStyle = TextStyle(color = palette.inkBright, fontSize = DesignTokens.TypeSize.body),
                        cursorBrush = SolidColor(palette.stone),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (!renameError.isNullOrBlank()) {
                    Text(renameError.orEmpty(), color = palette.bad, fontSize = DesignTokens.TypeSize.micro)
                }
                val canSaveName = !renameBusy && draftName.trim().isNotEmpty()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DesignTokens.Layout.chipHeightDp)
                        .clip(RoundedCornerShape(DesignTokens.Layout.chipRadiusDp))
                        .background(if (canSaveName) palette.stone else palette.stone.copy(alpha = 0.35f))
                        .clickable(enabled = canSaveName) {
                            val nextName = draftName.trim()
                            if (!AdminApiHelper.isLive(app)) {
                                val idx = tvs.indexOfFirst { it.id == tvToEdit.id }
                                if (idx >= 0) tvs[idx] = tvToEdit.copy(name = nextName)
                                editingTv = null
                            } else {
                                renameBusy = true
                                renameError = null
                                scope.launch {
                                    AdminApiHelper.requestJson(
                                        app,
                                        "PUT",
                                        "/api/tv/devices/${tvToEdit.id}",
                                        JSONObject().put("name", nextName),
                                    ).onSuccess {
                                        val idx = tvs.indexOfFirst { it.id == tvToEdit.id }
                                        if (idx >= 0) tvs[idx] = tvs[idx].copy(name = nextName)
                                        renameBusy = false
                                        tvError = null
                                        editingTv = null
                                    }.onFailure { err ->
                                        renameBusy = false
                                        renameError = err.message ?: "重命名电视失败"
                                    }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (renameBusy) "保存中…" else "保存",
                        color = palette.inkOnStone,
                        fontSize = DesignTokens.TypeSize.body,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// 3. 怎么说子页 (SaySubPage —— 1:1 复刻 Say.tsx + step_24_shot_1 + step_26_shot_1)
// ═════════════════════════════════════════════════════════════════════════════

private class SayShelf(val key: String, val name: String, val glyph: String, val words: List<String>, val say: (String) -> String)

/** 归小爱的几类话，分法和说法同网页 Say.tsx 的 shelves。 */
private val sayShelves = listOf(
    SayShelf("tell", "听人讲", "M9 4.5a3 3 0 0 1 6 0v6a3 3 0 0 1-6 0zM5.5 10.5a6.5 6.5 0 0 0 13 0M12 17v4", listOf("新闻", "故事", "相声", "评书", "小说", "电台", "广播", "有声书", "播客", "笑话", "节目")) { "播放$it" },
    SayShelf("sleep", "哄睡", "M20 14.2A8.4 8.4 0 0 1 9.8 4 8.4 8.4 0 1 0 20 14.2z", listOf("雨声", "海浪声", "白噪音", "睡前")) { if (it == "睡前") "放点睡前音乐" else "放一下$it" },
    SayShelf("learn", "学东西", "M12 6.5C10 5 7 4.6 3.5 5v13.5c3.5-.4 6.5 0 8.5 1.5 2-1.5 5-1.9 8.5-1.5V5C17 4.6 14 5 12 6.5zM12 6.5V20", listOf("古诗", "课文", "英语", "单词")) { "播放$it" },
    SayShelf("watch", "看屏幕", "M3.5 5h17v11.5h-17zM8.5 20h7", listOf("电影", "电视", "视频", "动画片")) { "我要看$it" },
    SayShelf("ask", "问和提醒", "M6 17V11a6 6 0 0 1 12 0v6l1.5 1.5h-15zM10.3 21h3.4", listOf("天气", "闹钟")) { if (it == "天气") "今天天气怎么样" else "定个七点的闹钟" },
)

private val sayTitle = Regex("^[\\p{IsHan}A-Za-z ]{2,8}$")
private val sayArtist = Regex("^[\\p{IsHan}A-Za-z ]{2,12}$")
private val sayName = Regex("^\\p{IsHan}{2,4}$")

/** 收藏里一首，加上几位歌手各一首，都是短的、念得出口的。 */
private fun saySongs(library: com.trackferry.nativeapp.model.LibrarySnapshot): List<SaySongRef> {
    val can = library.tracks.filter { sayTitle.matches(it.title) && sayArtist.matches(it.artist) }
    val names = library.artists.map { it.name }.filter(sayName::matches).take(4)
    val byArtist = can.filter { it.artist in names }.groupBy { it.artist }
    val out = can.filter { it.isFavorite }.take(1) + names.mapNotNull { n -> byArtist[n]?.let { l -> l.firstOrNull { !it.coverUrl.isNullOrBlank() } ?: l.first() } }
    return out.distinctBy { it.title + "\n" + it.artist }.map { SaySongRef(it.title, it.artist, it.artwork, it.coverUrl) }
}

/** 这句话算不算点歌，说法同网页 Say.tsx 的 verdict。 */
internal fun sayVerdict(r: JSONObject): Pair<Boolean, String>? {
    val title = r.optString("title")
    val artist = r.optString("artist")
    val control = r.optString("control")
    val word = r.optString("word")
    return when (r.optString("why")) {
        "song" -> true to if (artist.isNotBlank()) "点歌：${artist}的《$title》" else "点歌：《$title》"
        "artist" -> true to "点歌：${artist}的歌，随机一首接一首"
        "random" -> true to "点歌：随机一首"
        "version" -> true to if (artist.isBlank()) "接着上一首：换一位歌手唱的" else "接着上一首：换成${artist}唱的" + if (r.optString("verb").isNotBlank()) "；没点过歌就放${artist}的任意一首" else ""
        "list" -> true to when {
            control == "favorites" -> "连着放我的收藏"
            control == "album" -> if (title.isNotBlank()) "连着放曲库里的专辑“$title”" else "连着放这首歌所在的专辑"
            title.isNotBlank() -> "连着放歌单“$title”"
            else -> "连着放歌单，有好几个时要说名字"
        }
        "favorite" -> true to when {
            control.startsWith("list_") -> "放歌时说：${if (control == "list_add") "加入" else "移出"}歌单" + if (title.isNotBlank()) "“$title”" else ""
            control == "remove" -> "放歌时说：移出收藏"
            else -> "放歌时说：加入收藏"
        }
        "control" -> {
            val name = mapOf("pause" to "暂停", "resume" to "继续", "stop" to "停止", "next" to "下一首", "previous" to "上一首")[control] ?: "交给小爱"
            false to "播放控制：$name，小爱自己做"
        }
        "not_music" -> false to if (word.isNotBlank()) "不是点歌：有“$word”，交给小爱" else "不是点歌，交给小爱"
        "no_verb" -> false to "不是点歌：开头没有“播放”“我想听”这类词，交给小爱"
        else -> null
    }
}

private data class SayPart(val text: String, val role: String? = null)
private data class SaySongRef(val title: String, val artist: String, val artwork: ArtworkPalette, val coverUrl: String? = null)
private data class SayWay(
    val key: String,
    val name: String,
    val parts: List<SayPart>,
    val note: String,
    val pic: SaySongRef?,
    val routeResult: String,
)
private data class SayExampleItem(val say: String, val then: String, val kind: String, val isNo: Boolean = false)
private data class SayCutScenario(val key: String, val say: String, val who: String, val after: String, val then: String)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SaySubPage(
    onBack: () -> Unit,
    /** 去别的页：此刻、曲库、搜索。 */
    onGoTab: (RootTab) -> Unit = {},
    onGoSub: (MoreSubPage) -> Unit = {},
    canGoSub: (MoreSubPage) -> Boolean = { true },
) {
    val palette = LocalPalette.current
    val app = LocalContext.current.applicationContext as? TrackFerryApp
    val sayScope = rememberCoroutineScope()
    val sayIsLive = AdminApiHelper.rememberIsLive(app)
    val libraryState = app?.repository?.library?.collectAsState()

    // 从服务端 GET /api/intent 拉取完整指南（对齐 Say.tsx:285 api.guide()），不显示多余顶栏文案
    var guideVerbs by remember { mutableStateOf(listOf("播放", "放一首", "我想听", "来一首", "帮我放", "唱一首")) }
    var guidePolite by remember { mutableStateOf(listOf("小爱同学", "请", "帮我", "麻烦")) }
    var guideTails by remember { mutableStateOf(listOf("吧", "呗", "好吗", "好不好", "可以吗", "啊", "呀")) }
    var guideExamples by remember { mutableStateOf<List<SayExampleItem>>(emptyList()) }
    var guideControls by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var guideNotMusic by remember { mutableStateOf(sayShelves.flatMap { it.words }) }
    var guideCustom by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(app, sayIsLive) {
        if (!sayIsLive || app == null) return@LaunchedEffect
        AdminApiHelper.requestJson(app, "GET", "/api/intent").onSuccess { root ->
            fun strList(key: String): List<String> {
                val arr = root.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            }
            val v = strList("verbs")
            if (v.isNotEmpty()) guideVerbs = v
            val p = strList("polite")
            if (p.isNotEmpty()) guidePolite = p
            val tl = strList("tails")
            if (tl.isNotEmpty()) guideTails = tl
            val nm = strList("not_music")
            if (nm.isNotEmpty()) guideNotMusic = nm
            guideCustom = strList("custom_not_music")
            root.optJSONObject("controls")?.let { ctlObj ->
                val map = linkedMapOf<String, List<String>>()
                listOf("pause", "resume", "stop", "previous", "next").forEach { k ->
                    val arr = ctlObj.optJSONArray(k) ?: return@forEach
                    val ws = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
                    if (ws.isNotEmpty()) map[k] = ws
                }
                if (map.isNotEmpty()) guideControls = map
            }
            val parsedEx = buildList {
                fun readEx(key: String, isNo: Boolean) {
                    val arr = root.optJSONArray(key) ?: return
                    for (idx in 0 until arr.length()) {
                        val o = arr.optJSONObject(idx) ?: continue
                        val say = o.optString("say")
                        if (say.isBlank()) continue
                        val rawKind = o.optString("kind")
                        val groupKey = when {
                            isNo -> "no"
                            rawKind == "artist" || rawKind == "random" -> "more"
                            rawKind == "version" -> "version"
                            rawKind == "list" -> "list"
                            rawKind == "favorite" -> "favorite"
                            else -> "song"
                        }
                        add(SayExampleItem(say = say, then = o.optString("then"), kind = groupKey, isNo = isNo))
                    }
                }
                readEx("yes", false)
                readEx("no", true)
            }
            if (parsedEx.isNotEmpty()) guideExamples = parsedEx
        }
    }

    // 例句用自己曲库里念得出口的歌，挑法同网页 Say.tsx 的 useSongs；一首都挑不出时用大家都认识的
    val library = libraryState?.value
    val picked by androidx.compose.runtime.produceState<List<SaySongRef>?>(null, library?.tracks, library?.artists) {
        value = library?.let { withContext(Dispatchers.Default) { saySongs(it) } }.orEmpty()
    }
    val songs = picked.orEmpty().ifEmpty {
        if (sayIsLive) listOf(SaySongRef("晴天", "周杰伦", defaultArtworkFor(3))) else listOf(
            SaySongRef("灯塔", "雾港乐队", defaultArtworkFor(0)),
            SaySongRef("雨后蘑菇", "林间信号", defaultArtworkFor(1)),
            SaySongRef("夜航船", "青灯港", defaultArtworkFor(2)),
        )
    }

    val ways = remember(songs) {
        val a = songs[0]
        val b = songs.getOrElse(1) { a }
        val c = songs.getOrElse(2) { a }
        listOf(
            SayWay(
                key = "full",
                name = "歌手和歌名",
                parts = listOf(SayPart("播放", "口令"), SayPart(a.artist, "歌手"), SayPart("的"), SayPart(a.title, "歌名")),
                note = "最准的说法，同名歌也不会放错",
                pic = a,
                routeResult = "曲库会放 ${a.title}　${a.artist}",
            ),
            SayWay(
                key = "title",
                name = "只说歌名",
                parts = listOf(SayPart("我想听", "口令"), SayPart(b.title, "歌名")),
                note = "好几位歌手都唱过时，先放公认的原唱；想听另一版就带上歌手",
                pic = b,
                routeResult = "曲库会放 ${b.title}　${b.artist}",
            ),
            SayWay(
                key = "artist",
                name = "听一位歌手",
                parts = listOf(SayPart("播放", "口令"), SayPart(c.artist, "歌手"), SayPart("的歌")),
                note = "曲库里这位歌手的歌，随机一首接一首。想只放一首，在「设置 → 连续播放」里关掉",
                pic = c,
                routeResult = "曲库会放 ${c.title}　${c.artist}（随机连播）",
            ),
            SayWay(
                key = "any",
                name = "随便听听",
                parts = listOf(SayPart("随便放", "口令"), SayPart("一首歌")),
                note = "从曲库里随机挑一首。想一直放下去，在「设置 → 连续播放」里打开随机接着放",
                pic = null,
                routeResult = "曲库会放 ${a.title}　${a.artist}",
            ),
            SayWay(
                key = "list",
                name = "连着听",
                parts = listOf(SayPart("播放", "口令"), SayPart("我的收藏")),
                note = "连着放我的收藏；说“播放某某歌单”就播那个歌单",
                pic = null,
                routeResult = "曲库会放 我的收藏（共 ${songs.size} 首连播）",
            ),
            SayWay(
                key = "control",
                name = "播放控制",
                parts = listOf(SayPart("下一首", "口令")),
                note = "暂停、继续由小爱自己做；连播时的上一首、下一首由我们换；说“停止”，连播就结束",
                pic = null,
                routeResult = "交给小爱：播放控制",
            ),
        )
    }

    var selectedWayIdx by remember { mutableIntStateOf(0) }
    var holdAuto by remember { mutableStateOf(false) }
    var tryingWay by remember { mutableStateOf(false) }
    var shownResultKey by remember { mutableStateOf<String?>(null) }
    var shownResultText by remember { mutableStateOf<String?>(null) }
    // 试出来会放的那首；交给小爱时是空
    var shownResultSong by remember { mutableStateOf<SaySongRef?>(null) }
    var autoTabProgress by remember { mutableFloatStateOf(0f) }

    // 5.2s 自动轮播 + 底部进度线（对齐 Say.tsx:287-291 + app.css:541 .say-tabs .auto::after）
    LaunchedEffect(holdAuto, selectedWayIdx, ways.size) {
        autoTabProgress = 0f
        if (holdAuto || ways.isEmpty()) return@LaunchedEffect
        val totalMs = 5200L
        val stepMs = 40L
        var elapsed = 0L
        while (!holdAuto && elapsed < totalMs) {
            delay(stepMs)
            elapsed += stepMs
            autoTabProgress = (elapsed.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
        }
        if (!holdAuto) {
            selectedWayIdx = (selectedWayIdx + 1) % ways.size
        }
    }

    val activeWay = ways[selectedWayIdx.coerceIn(0, ways.lastIndex)]
    val showResult = shownResultKey == activeWay.key
    // 试过就画试出来的那首，交给小爱时画主题形象
    val shownPic = if (showResult && sayIsLive) shownResultSong else activeWay.pic
    val brandLook by com.trackferry.nativeapp.core.BrandCatalog.state.collectAsState()
    com.trackferry.nativeapp.stage.WaterBackdrop(
        shownPic?.let { com.trackferry.nativeapp.stage.WaterPicture.Cover(it.coverUrl.orEmpty(), it.artwork) } ?: com.trackferry.nativeapp.stage.WaterPicture.Brand(brandLook),
    )

    // Talk 状态（非沙盒模式实调 POST /api/intent 获取真实 intent.Reading 口令解析结果）
    var talkInput by remember { mutableStateOf("") }
    var talkGroup by remember { mutableStateOf("song") }
    var remoteVerdict by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    LaunchedEffect(talkInput, app, sayIsLive) {
        val trimmed = talkInput.trim()
        if (trimmed.isEmpty() || !sayIsLive) {
            remoteVerdict = null
            return@LaunchedEffect
        }
        delay(220L)
        AdminApiHelper.requestJson(app, "POST", "/api/intent", JSONObject().put("text", trimmed))
            .onSuccess { obj ->
                remoteVerdict = sayVerdict(obj)
            }
    }
    val talkVerdict = remoteVerdict ?: remember(talkInput, sayIsLive) { evaluateSayVerdict(if (sayIsLive) "" else talkInput) }
    // 没连服务器时用的，内容同服务端 internal/intent/guide.go
    val defaultExamples = remember {
        listOf(
            SayExampleItem("播放周杰伦的晴天", "放周杰伦的《晴天》", "song"),
            SayExampleItem("我想听周杰伦唱的稻香", "放周杰伦的《稻香》", "song"),
            SayExampleItem("来一首后来", "放《后来》", "song"),
            SayExampleItem("小爱同学，放一首七里香吧", "称呼和语气词会去掉", "song"),
            SayExampleItem("播放晴天这首歌", "放《晴天》", "song"),
            SayExampleItem("点一首夜曲", "放《夜曲》", "song"),
            SayExampleItem("播放晴天现场版", "说了版本，就找这个版本", "song"),
            SayExampleItem("我要听陈奕迅的歌", "连着放曲库里陈奕迅的歌", "more"),
            SayExampleItem("放等什么君的", "接着上一首：换成等什么君唱的", "version"),
            SayExampleItem("换成周杰伦的版本", "接着上一首：换成周杰伦唱的", "version"),
            SayExampleItem("不是这个，放邓紫棋的", "接着上一首：换成邓紫棋唱的", "version"),
            SayExampleItem("换个版本", "接着上一首：换一位歌手唱的", "version"),
            SayExampleItem("收藏这首歌", "放歌时说：加入收藏，歌接着放；线上的歌也能收", "favorite"),
            SayExampleItem("把这首歌加入收藏", "同上", "favorite"),
            SayExampleItem("取消收藏", "放歌时说：从收藏里拿掉", "favorite"),
            SayExampleItem("把这首歌加入测试歌单", "放歌时说：加进叫“测试”的歌单；网易云的歌单只能看不能改", "favorite"),
            SayExampleItem("从测试歌单里删掉这首歌", "放歌时说：从歌单里拿掉，歌曲文件不动", "favorite"),
            SayExampleItem("播放我的收藏", "连着放收藏，放完一首接下一首", "list"),
            SayExampleItem("随机播放我喜欢的歌", "同上", "list"),
            SayExampleItem("播放测试歌单", "连着放叫“测试”的歌单；同名时先找自己的，再找同步来的网易云歌单", "list"),
            SayExampleItem("我想听我的歌单测试", "同上", "list"),
            SayExampleItem("播放网易云的跑步歌单", "只在同步来的网易云歌单里找", "list"),
            SayExampleItem("放我网易云喜欢的歌", "连着放同步来的网易云“我喜欢的音乐”", "list"),
            SayExampleItem("放热歌榜", "按榜单顺序放；没说哪家，用找歌顺序里排第一、有这个榜的那家", "list"),
            SayExampleItem("播放酷狗飙升榜", "网易云、酷我、酷狗、QQ 音乐的榜单都行；QQ 的歌按歌名到别家找", "list"),
            SayExampleItem("放热歌榜里我有的", "只放这张榜里曲库有的歌，不联网", "list"),
            SayExampleItem("播放范特西专辑", "连着放曲库里的这张专辑", "list"),
            SayExampleItem("播放周杰伦的专辑范特西", "同上，说了歌手更准", "list"),
            SayExampleItem("播放这张专辑", "放歌时说：接着放这首歌所在的专辑", "list"),
            SayExampleItem("播放华语文件夹", "连子文件夹一起放曲库里叫“华语”的文件夹；同名时放层级最浅、歌最多的", "list"),
            SayExampleItem("播放这个文件夹", "放歌时说：接着放这首歌所在的文件夹，连子文件夹", "list"),
            SayExampleItem("放点音乐", "从曲库里随机排 500 首连着放", "more"),
            SayExampleItem("随便放一首歌", "同上", "more"),
            SayExampleItem("随机播放本地音乐", "同上", "more"),
            SayExampleItem("晴天", "没有点歌的开头", "no", isNo = true),
            SayExampleItem("周杰伦的晴天", "没有点歌的开头", "no", isNo = true),
            SayExampleItem("晴天怎么唱", "这是在问问题", "no", isNo = true),
            SayExampleItem("这首歌叫什么", "这是在问问题", "no", isNo = true),
            SayExampleItem("播放新闻", "新闻归小爱", "no", isNo = true),
            SayExampleItem("播放郭德纲的相声", "相声归小爱", "no", isNo = true),
            SayExampleItem("我想听故事", "故事归小爱", "no", isNo = true),
            SayExampleItem("放一下雨声", "白噪音归小爱", "no", isNo = true),
            SayExampleItem("今天天气怎么样", "闲聊归小爱", "no", isNo = true),
            SayExampleItem("打开客厅的灯", "家电归小爱", "no", isNo = true),
        )
    }
    val talkExamples = if (guideExamples.isNotEmpty()) guideExamples else defaultExamples

    // Over 状态
    val cutScenarios = remember {
        listOf(
            SayCutScenario("chat", "今天天气怎么样", "小爱回答", "same", "从断开的地方接着放"),
            SayCutScenario("fav", "收藏这首歌", "报一声结果", "same", "压住小爱的回答，报完结果歌接着放"),
            SayCutScenario("ver", "换个版本", "找另一位歌手", "next", "同一首歌，换人唱。也可以说“放某某的”"),
            SayCutScenario("song", "再点一首", "去找新歌", "next", "换成新的这首"),
            SayCutScenario("stop", "停止", "小爱停下", "stop", "安静下来，连播也结束。只想停一会儿就说“暂停”，用“继续播放”回来"),
            SayCutScenario("news", "播放新闻", "让给小爱", "out", "音箱归小爱"),
        )
    }
    var selectedCutKey by remember { mutableStateOf("chat") }
    val activeCut = cutScenarios.firstOrNull { it.key == selectedCutKey } ?: cutScenarios.first()

    // Openers 状态（优先用服务端 GET /api/intent 返回的真实词表）
    val verbs = guideVerbs
    val polites = guidePolite
    val tails = guideTails
    var selectedVerb by remember(verbs) { mutableStateOf(if (verbs.isEmpty() || "播放" in verbs) "播放" else verbs.first()) }

    // Kept 气泡轮换状态
    val keptShelves = remember(guideNotMusic) {
        val known = sayShelves.flatMapTo(mutableSetOf()) { it.words }
        sayShelves.mapIndexedNotNull { i, x ->
            val words = x.words.filter { it in guideNotMusic } + if (i == 0) guideNotMusic.filter { it !in known } else emptyList()
            if (words.isEmpty()) null else Triple(x.key, x.name, words.map(x.say))
        }
    }
    val keptIndices = remember { mutableStateMapOf<String, Int>() }

    val listState = rememberLazyListState()
    val scrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 48 }
    }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val performanceTier by (app?.performanceTier?.collectAsState() ?: remember { mutableStateOf(PerformanceTier.Balanced) })
    val lowPower = performanceTier == PerformanceTier.Low
    val tabActive = LocalTabActive.current
    val cfg = LocalConfiguration.current
    val availHeight = (cfg.screenHeightDp.dp - statusTop).coerceAtLeast(DesignTokens.Layout.folderListMinDp)
    // 对齐网页 .scene:not(.player) --raft: min(60vw, 30svh)（412×915 下约 247dp），横屏和平板按比例收缩不破版
    val raftSize = if (cfg.screenWidthDp > DesignTokens.Layout.folderWideDp.value) {
        minOf(cfg.screenWidthDp.dp * 0.34f, availHeight * 0.42f)
            .coerceIn(DesignTokens.Layout.listCoverDp, DesignTokens.Layout.raftDp)
    } else {
        minOf(cfg.screenWidthDp.dp * 0.60f, availHeight * 0.30f)
            .coerceIn(DesignTokens.Layout.updateGateRingDp, DesignTokens.Layout.raftDp)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            flingBehavior = rememberIosFlingBehavior(),
            contentPadding = PaddingValues(
                start = DesignTokens.Layout.gutterDp,
                end = DesignTokens.Layout.gutterDp,
                // 网页 .scene padding-top(safe-top + 56) + .raft margin-top(12) = safe-top + 68dp（约 70）
                top = statusTop + DesignTokens.Layout.updateBadgeDp + DesignTokens.Layout.spaceXlDp,
                bottom = subPageBottomClearance + navBarBottom(),
            ),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space5xlDp),
            modifier = Modifier.fillMaxSize().fadeUnderTopBar(),
        ) {
            // ── 1. 首屏舞台 (say-scene, 1:1 复刻 Say.tsx:332-349 + app.css:598-602, 898-915) ──
        item {
            val coverRadius = DesignTokens.Layout.sheetHandleHeightDp
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 顶部大封面（约 247dp）或复用 BrandOnWater（自带水面与静态倒影）；底边即水线
                if (shownPic != null) {
                    CoverArtwork(
                        artwork = shownPic.artwork,
                        size = raftSize,
                        cornerRadius = coverRadius,
                        coverUrl = shownPic.coverUrl,
                    )
                } else {
                    BrandOnWater(
                        animate = tabActive && !lowPower,
                        description = "小鱼",
                        modifier = Modifier.size(raftSize),
                    )
                }

                // 封面下方即水面：水线微光 + 封面静态倒影在底层，口令文字、说明、按钮和标签叠在倒影上
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val bleed = DesignTokens.Layout.gutterDp
                    val waterLineColor = (if (palette.isDark) palette.teal else Color.White)
                        .copy(alpha = if (palette.isDark) 0.28f else 0.62f)
                    val waterTintTop = palette.waterTop.copy(
                        alpha = when {
                            lowPower -> if (palette.isDark) 0.16f else 0.18f
                            palette.isDark -> 0.24f
                            else -> 0.26f
                        },
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .drawBehind {
                                val pad = bleed.toPx()
                                val fullW = size.width + pad * 2f
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        0f to waterTintTop,
                                        0.55f to palette.scrimPlayer.copy(alpha = if (palette.isDark) 0.24f else 0.14f),
                                        1f to Color.Transparent,
                                    ),
                                    topLeft = Offset(-pad, 0f),
                                    size = Size(fullW, size.height),
                                )
                                drawLine(
                                    color = waterLineColor,
                                    start = Offset(-pad, 0f),
                                    end = Offset(size.width + pad, 0f),
                                    strokeWidth = DesignTokens.Layout.space2xsDp.toPx(),
                                )
                            },
                    )

                    if (shownPic != null) {
                        SayCoverReflection(
                            pic = shownPic,
                            size = raftSize,
                            cornerRadius = coverRadius,
                            lowPower = lowPower,
                        )
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = DesignTokens.Layout.space4xlDp),
                    ) {
                        // 居中「小爱同学」
                        Text(
                            text = "小爱同学",
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.body,
                        )

                        Spacer(Modifier.height(DesignTokens.Layout.spaceMdDp))

                        // 大号口令句，每个带 role 的词下方细线 + 标签
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            activeWay.parts.forEach { part ->
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .width(IntrinsicSize.Max)
                                        .padding(horizontal = DesignTokens.Layout.dockCapsulePaddingDp / 2),
                                ) {
                                    Text(
                                        text = part.text,
                                        color = palette.inkBright,
                                        fontSize = DesignTokens.TypeSize.displayLarge,
                                        lineHeight = DesignTokens.TypeSize.displayLargeLineHeight,
                                        fontWeight = FontWeight(480),
                                    )
                                    if (part.role != null) {
                                        Spacer(Modifier.height(DesignTokens.Layout.spaceXlDp))
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = DesignTokens.Layout.space2xsDp)
                                                .height(DesignTokens.Glass.borderWidth * 1.8f)
                                                .background(palette.ink3),
                                        )
                                        Spacer(Modifier.height(DesignTokens.Layout.spaceMdDp))
                                        Text(
                                            text = part.role,
                                            color = palette.ink3,
                                            fontSize = DesignTokens.TypeSize.caption,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(DesignTokens.Layout.space2xlDp))

                        // 居中说明文字（点击「看看会放什么」后即时调 POST /api/route/try 展示真实结果）
                        Text(
                            text = if (showResult) (shownResultText ?: activeWay.routeResult) else activeWay.note,
                            color = if (showResult) palette.inkBright else palette.ink2,
                            fontSize = DesignTokens.TypeSize.body,
                            lineHeight = DesignTokens.TypeSize.bodyLineHeight,
                            fontWeight = if (showResult) FontWeight.Medium else FontWeight.Normal,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = DesignTokens.Layout.dockBottomMarginDp),
                        )

                        Spacer(Modifier.height(DesignTokens.Layout.spaceXlDp))

                        // 「看看会放什么」标准 .btn + 「不会出声」灰色小字（对齐 Say.tsx:343）
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space3xlDp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = DesignTokens.Layout.chipHeightDp)
                                    .clip(RoundedCornerShape(DesignTokens.Layout.spaceSmDp))
                                    .background(palette.ink.copy(alpha = if (palette.isDark) 0.15f else 0.10f))
                                    .clickable(enabled = !tryingWay) {
                                        app?.haptics?.lightTick()
                                        holdAuto = true
                                        val saidText = activeWay.parts.joinToString("") { it.text }
                                        if (sayIsLive && app != null) {
                                            tryingWay = true
                                            sayScope.launch {
                                                AdminApiHelper.requestJson(app, "POST", "/api/route/try", JSONObject().put("text", saidText))
                                                    .onSuccess { res ->
                                                        val route = res.optJSONObject("route") ?: res
                                                        val decision = route.optString("decision")
                                                        val src = route.optString("source").ifBlank { "library" }
                                                        val title = route.optString("title")
                                                        val artist = route.optString("artist")
                                                        val cov = route.optString("cover")
                                                        val baseUrl = app.activeBaseUrl()
                                                        shownResultKey = activeWay.key
                                                        shownResultSong = if (decision == "native") null else SaySongRef(
                                                            title, artist, com.trackferry.nativeapp.network.ClientApiService.paletteForSeed(title + artist),
                                                            if (cov.isNotBlank() && baseUrl.isNotBlank()) app.apiService.coverUrl(baseUrl, cov) else null,
                                                        )
                                                        shownResultText = if (decision == "native") {
                                                            "交给小爱：${route.optString("reason")}"
                                                        } else {
                                                            val label = SourceCatalog.stopLabel(src)
                                                            "${label}会放 $title　$artist".trim()
                                                        }
                                                    }
                                                    .onFailure { err ->
                                                        shownResultKey = activeWay.key
                                                        shownResultSong = activeWay.pic
                                                        shownResultText = err.message ?: "没试成，稍后再试"
                                                    }
                                                tryingWay = false
                                            }
                                        } else {
                                            shownResultKey = activeWay.key
                                            shownResultText = activeWay.routeResult
                                        }
                                    }
                                    .padding(horizontal = DesignTokens.Layout.space4xlDp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (tryingWay) "正在找" else "看看会放什么",
                                    color = palette.ink,
                                    fontSize = DesignTokens.TypeSize.body,
                                    fontWeight = FontWeight(520),
                                )
                            }
                            Text(
                                text = "不会出声",
                                color = palette.ink3,
                                fontSize = DesignTokens.TypeSize.body,
                            )
                        }

                        Spacer(Modifier.height(DesignTokens.Layout.controlSecondaryIconDp + DesignTokens.Layout.trackCoverRadiusDp))

                        // 横向 6 个说法 Tab（底划线 + 自动轮播 5.2s 金色进度条，对齐 app.css:602, 776）
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.chipRadiusDp),
                        ) {
                            ways.forEachIndexed { idx, w ->
                                val selected = idx == selectedWayIdx
                                Column(
                                    horizontalAlignment = Alignment.Start,
                                    modifier = Modifier
                                        .clickable {
                                            app?.haptics?.lightTick()
                                            holdAuto = true
                                            selectedWayIdx = idx
                                        }
                                        .padding(vertical = DesignTokens.Layout.trackCoverRadiusDp),
                                ) {
                                    Text(
                                        text = w.name,
                                        color = if (selected) palette.ink else palette.ink2,
                                        fontSize = DesignTokens.TypeSize.body,
                                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                    )
                                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                                    Box(
                                        modifier = Modifier
                                            .width(DesignTokens.Layout.nowBarCoverSizeDp + DesignTokens.Layout.playerCoverRadiusDp)
                                            .height(DesignTokens.Glass.borderWidth * 2.4f)
                                            .background(if (selected) palette.ink.copy(alpha = 0.25f) else Color.Transparent),
                                    ) {
                                        if (selected) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxHeight()
                                                    .fillMaxWidth(if (holdAuto) 1f else autoTabProgress)
                                                    .background(if (holdAuto) palette.ink else palette.stone),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(DesignTokens.Layout.gutterDp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(DesignTokens.Glass.borderWidth)
                                .background(palette.line),
                        )
                    }
                }
            }
        }

        // ── 2. 现场试一句 (Talk, 1:1 复刻 step_26_shot_1.png) ──
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "小爱同学，",
                        color = palette.ink2,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        if (talkInput.isEmpty()) {
                            Text(
                                text = "写一句试试",
                                color = palette.ink3,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        BasicTextField(
                            value = talkInput,
                            onValueChange = { talkInput = it.take(100) },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = palette.inkBright,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            cursorBrush = SolidColor(palette.stone),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.5.dp).background(palette.inkBright.copy(alpha = 0.78f)))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (talkInput.isNotBlank() && !talkVerdict.first && (remoteVerdict != null || !sayIsLive)) {
                        SourceBadgeIcon("xiaomi", size = DesignTokens.Layout.gutterDp, cornerRadius = 5.dp)
                    }
                    Text(
                        text = talkVerdict.second,
                        color = when {
                            talkInput.isBlank() -> palette.ink2
                            talkVerdict.first -> palette.ok
                            else -> palette.ink2
                        },
                        fontSize = 14.sp,
                    )
                }

                // 6 个例句分组 Tab
                val talkGroups = listOf(
                    "song" to "点一首",
                    "more" to "歌手、随便听",
                    "version" to "换版本",
                    "list" to "收藏和歌单连播",
                    "favorite" to "加收藏、加歌单",
                    "no" to "不算点歌",
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
                    modifier = Modifier.padding(top = 6.dp),
                ) {
                    talkGroups.forEach { (key, label) ->
                        val selected = talkGroup == key
                        Column(
                            modifier = Modifier.clickable {
                                app?.haptics?.lightTick()
                                talkGroup = key
                            },
                        ) {
                            Text(
                                text = label,
                                color = if (selected) palette.inkBright else palette.ink2,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            Spacer(Modifier.height(5.dp))
                            Box(
                                modifier = Modifier
                                    .width(if (selected) 36.dp else 0.dp)
                                    .height(1.8.dp)
                                    .background(if (selected) palette.inkBright else Color.Transparent),
                            )
                        }
                    }
                }

                // 例句列表（点击填入输入框并判定）
                val filteredExamples = talkExamples.filter { it.kind == talkGroup }.take(9)
                Column(modifier = Modifier.fillMaxWidth()) {
                    filteredExamples.forEachIndexed { idx, ex ->
                        if (idx > 0) {
                            Box(Modifier.fillMaxWidth().height(0.5.dp).background(palette.lineSoft))
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    app?.haptics?.lightTick()
                                    talkInput = ex.say
                                }
                                .padding(vertical = 13.dp),
                        ) {
                            Text(
                                text = ex.say,
                                color = palette.inkBright,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                if (ex.isNo) {
                                    SourceBadgeIcon("xiaomi", size = 15.dp, cornerRadius = DesignTokens.Layout.dockCapsulePaddingDp)
                                }
                                Text(
                                    text = ex.then,
                                    color = palette.ink2,
                                    fontSize = DesignTokens.TypeSize.caption,
                                )
                            }
                        }
                    }
                }
            }
        }

        // ── 3. 放歌时开口 (Over —— 含 Canvas 80 根动态声波条) ──
        item {
            val songA = songs[0]
            val songB = songs.getOrElse(1) { SaySongRef("稻香", "周杰伦", defaultArtworkFor(2)) }
            val nextSong = if (activeCut.key == "ver") songA.copy(artist = songB.artist, artwork = songB.artwork) else songB

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
            ) {
                Text("放歌时开口", color = palette.inkBright, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)

                // 6 个插话 Tab（极简下划线风格，对齐 PWA .over-says）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
                ) {
                    cutScenarios.forEach { sc ->
                        val selected = sc.key == activeCut.key
                        Column(
                            modifier = Modifier.clickable {
                                app?.haptics?.lightTick()
                                selectedCutKey = sc.key
                            },
                        ) {
                            Text(
                                text = sc.say,
                                color = if (selected) palette.inkBright else palette.ink2,
                                fontSize = DesignTokens.TypeSize.body,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                            Box(
                                modifier = Modifier
                                    .width(if (selected) DesignTokens.Layout.nowBarCoverSizeDp else 0.dp)
                                    .height(2.dp)
                                    .background(if (selected) palette.inkBright else Color.Transparent),
                            )
                        }
                    }
                }

                // 声波场景直接铺在背景上，不套大卡片外框
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
                ) {
                    // 顶部：原歌 / 中间动作 / 右侧结果
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        ) {
                            CoverArtwork(artwork = songA.artwork, size = DesignTokens.Layout.controlSecondaryIconDp, cornerRadius = DesignTokens.Layout.dockCapsulePaddingDp, coverUrl = songA.coverUrl)
                            Text(songA.title, color = palette.inkBright, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.SemiBold)
                        }
                        Text(activeCut.who, color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
                        ) {
                            when (activeCut.after) {
                                "same" -> {
                                    if (activeCut.key == "fav") {
                                        TfVectorIcon(icon = TfIcon.HeartFilled, tint = palette.heart, size = DesignTokens.Layout.gutterDp)
                                        Text("已收藏", color = palette.inkBright, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.SemiBold)
                                    } else {
                                        Text("接着放", color = palette.stone, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                "next" -> {
                                    CoverArtwork(artwork = nextSong.artwork, size = DesignTokens.Layout.chipRadiusDp, cornerRadius = DesignTokens.Layout.dockCapsulePaddingDp, coverUrl = nextSong.coverUrl)
                                    Text(nextSong.title, color = palette.teal, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.SemiBold)
                                }
                                "stop" -> {
                                    Text("安静", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.Medium)
                                }
                                else -> {
                                    SourceBadgeIcon("xiaomi", size = DesignTokens.Layout.gutterDp, cornerRadius = DesignTokens.Layout.dockCapsulePaddingDp)
                                    Text("小爱", color = palette.teal, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }

                    // Canvas 80 根动态声波条
                    OverWaveCanvas(
                        scenarioKey = activeCut.key,
                        afterMode = activeCut.after,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(68.dp),
                    )

                    Text(
                        text = activeCut.then,
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption,
                        lineHeight = DesignTokens.TypeSize.captionLineHeight,
                    )
                }
            }
        }

        // ── 4. 用哪个词开头都行 (Openers) ──
        item {
            val song = songs.first()
            val idx = verbs.indexOf(selectedVerb).coerceAtLeast(0)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
            ) {
                Text("用哪个词开头都行", color = palette.inkBright, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    verticalAlignment = Alignment.Bottom,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    val polite = polites[idx % polites.size]
                    val tail = tails[idx % tails.size]
                    if (polite.isNotEmpty()) {
                        Text(polite, color = palette.ink3, fontSize = 16.sp)
                    }
                    Text(selectedVerb, color = palette.stone, fontSize = DesignTokens.TypeSize.titleHero, fontWeight = FontWeight.Bold)
                    Text(song.artist, color = palette.inkBright, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text("的", color = palette.ink2, fontSize = 18.sp)
                    Text(song.title, color = palette.inkBright, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    if (tail.isNotEmpty()) {
                        Text(tail, color = palette.ink3, fontSize = 16.sp)
                    }
                }
                // 纯文字开头词选择器（1:1 复刻 app.css:711 .openers li button，去掉黄色硬胶囊）
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.controlSecondaryIconDp),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
                ) {
                    verbs.forEach { v ->
                        val selected = v == selectedVerb
                        Text(
                            text = v,
                            color = if (selected) palette.inkBright else palette.ink3,
                            fontSize = DesignTokens.TypeSize.bodyLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier
                                .clickable {
                                    app?.haptics?.lightTick()
                                    selectedVerb = v
                                }
                                .padding(vertical = DesignTokens.Layout.sheetHandleHeightDp),
                        )
                    }
                }
                Text("灰色的说不说都行", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
            }
        }

        // ── 5. 去哪里找 (Where，直铺排版对齐 app.css:712) ──
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
            ) {
                Text("去哪里找", color = palette.inkBright, fontSize = DesignTokens.TypeSize.titleHero, fontWeight = FontWeight(520))
                WhereStepRow(
                    step = "1",
                    icons = { SourceBadgeIcon("library", size = DesignTokens.Layout.nowBarCoverSizeDp, cornerRadius = DesignTokens.Layout.playerCoverRadiusDp) },
                    title = "你的曲库",
                    desc = "先放你收藏的，再看原唱",
                )
                WhereStepRow(
                    step = "2",
                    icons = {
                        Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                            SourceBadgeIcon("kuwo", size = DesignTokens.Layout.nowBarCoverSizeDp, cornerRadius = DesignTokens.Layout.playerCoverRadiusDp)
                            SourceBadgeIcon("kugou", size = DesignTokens.Layout.nowBarCoverSizeDp, cornerRadius = DesignTokens.Layout.playerCoverRadiusDp)
                            SourceBadgeIcon("migu", size = DesignTokens.Layout.nowBarCoverSizeDp, cornerRadius = DesignTokens.Layout.playerCoverRadiusDp)
                            SourceBadgeIcon("netease", size = DesignTokens.Layout.nowBarCoverSizeDp, cornerRadius = DesignTokens.Layout.playerCoverRadiusDp)
                        }
                    },
                    title = "线上",
                    desc = "曲库没有才问，只放免费完整版；登录网易云后，你账号能完整听的也放",
                )
                WhereStepRow(
                    step = "3",
                    icons = { SourceBadgeIcon("xiaomi", size = DesignTokens.Layout.nowBarCoverSizeDp, cornerRadius = DesignTokens.Layout.playerCoverRadiusDp) },
                    title = "小爱",
                    desc = "都没找到，交给它",
                )
            }
        }

        // ── 6. 不用说，点一下 (Taps，顶部分割线直铺对齐 app.css:853-854) ──
        item {
            val taps = listOf(
                Triple("把收藏、歌单送到音箱", "曲库页点收藏或歌单旁的播放键，选一台音箱。专辑和歌手页也有", "去曲库"),
                Triple("点名字难念的歌", "搜索页切到「在线音源」，找到后点播放键", "去搜索"),
                Triple("一首放完接着放", "「连续播放」里把「单曲播完」选成继续随机放，从曲库随机接歌", "去设置"),
                Triple("到点就停", "「音箱自动续播时长」管所有连播，也可以不限", "去设置"),
                Triple("压住小爱的回答", "接管的音箱可选普通、加强、等小爱说完。还听得到就往后换一档", "去音箱"),
                Triple("暂停、停止、调音量", "“此刻”选中音箱就能按，音箱页也有", "去此刻"),
            ).filter { (_, _, to) -> // 没有权限进的页不给入口
                if (to == "去音箱") canGoSub(MoreSubPage.Speakers) else if (to == "去设置") canGoSub(MoreSubPage.Settings) else true
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                Text("不用说，点一下", color = palette.inkBright, fontSize = DesignTokens.TypeSize.titleHero, fontWeight = FontWeight(520))
                Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                taps.forEach { (title, how, to) ->
                    Box(Modifier.fillMaxWidth().height(DesignTokens.Glass.borderWidth).background(palette.line))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                app?.haptics?.lightTick()
                                when (to) {
                                    "去曲库" -> onGoTab(RootTab.Library)
                                    "去搜索" -> onGoTab(RootTab.Search)
                                    "去此刻" -> onGoTab(RootTab.Home)
                                    "去音箱" -> onGoSub(MoreSubPage.Speakers)
                                    else -> onGoSub(MoreSubPage.Settings)
                                }
                            }
                            .padding(vertical = DesignTokens.Layout.gutterDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(title, color = palette.inkBright, fontSize = DesignTokens.TypeSize.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Text(to, color = palette.stone, fontSize = DesignTokens.TypeSize.caption)
                        }
                        Text(how, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption, lineHeight = DesignTokens.TypeSize.bodyMediumLineHeight)
                    }
                }
            }
        }

        // ── 7. 控制播放，也用说的 (Remote，两列直铺对齐 app.css:751, 757) ──
        item {
            val remoteItems = listOf(
                Triple(TfIcon.Pause, "pause", listOf("暂停", "暂停播放")),
                Triple(TfIcon.Play, "resume", listOf("继续", "继续播放")),
                Triple(TfIcon.Close, "stop", listOf("停止", "停止播放", "别放了", "关机", "闭嘴", "不听了")),
                Triple(TfIcon.Prev, "previous", listOf("上一首")),
                Triple(TfIcon.Next, "next", listOf("下一首", "换一首", "切歌")),
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
            ) {
                Text("控制播放，也用说的", color = palette.inkBright, fontSize = DesignTokens.TypeSize.titleHero, fontWeight = FontWeight(520))
                remoteItems.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.gutterDp),
                    ) {
                        pair.forEach { (icon, key, fallbackWords) ->
                            val words = guideControls[key]?.takeIf { it.isNotEmpty() } ?: fallbackWords
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                            ) {
                                TfVectorIcon(icon = icon, tint = palette.ink, size = DesignTokens.Layout.controlSecondaryIconDp)
                                Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                                words.forEachIndexed { idx, w ->
                                    Text(
                                        text = w,
                                        color = if (idx == 0) palette.ink else palette.ink3,
                                        fontSize = if (idx == 0) DesignTokens.TypeSize.titleHero else DesignTokens.TypeSize.body,
                                        fontWeight = if (idx == 0) FontWeight(480) else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // ── 8. 这些还是小爱来 (Kept：1:1 对齐 app.css:715, 724 移动端 2 列无边框 6dp 方块网格) ──
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
                ) {
                    SourceBadgeIcon("xiaomi", size = DesignTokens.Layout.nowBarCoverSizeDp - DesignTokens.Layout.dockCapsulePaddingDp, cornerRadius = DesignTokens.Layout.trackCoverRadiusDp)
                    Text("这些还是小爱来", color = palette.inkBright, fontSize = DesignTokens.TypeSize.titleHero, fontWeight = FontWeight.SemiBold)
                }
                val keptRows = keptShelves.chunked(2)
                Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp)) {
                    keptRows.forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
                        ) {
                            rowItems.forEach { (key, title, phrases) ->
                                val n = (keptIndices[key] ?: 0) % phrases.size
                                val glyphPath = sayShelves.first { it.key == key }.glyph
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(DesignTokens.Layout.playerCoverDp * 2 + DesignTokens.Layout.gutterDp * 2)
                                        .clip(RoundedCornerShape(DesignTokens.Layout.dockCapsulePaddingDp))
                                        .background(palette.elevated.copy(alpha = if (palette.isDark) 0.78f else 0.88f))
                                        .clickable {
                                            app?.haptics?.lightTick()
                                            keptIndices[key] = n + 1
                                        }
                                        .padding(
                                            horizontal = DesignTokens.Layout.gutterDp,
                                            vertical = DesignTokens.Layout.gutterDp + DesignTokens.Layout.dockCapsulePaddingDp / 2,
                                        ),
                                ) {
                                    SvgPathIcon(
                                        pathData = glyphPath,
                                        tint = palette.ink,
                                        size = DesignTokens.Layout.nowBarCoverSizeDp - DesignTokens.Layout.dockCapsulePaddingDp,
                                    )
                                    Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                                    Text(
                                        text = title,
                                        color = palette.ink2,
                                        fontSize = DesignTokens.TypeSize.body,
                                        fontWeight = FontWeight.Normal,
                                    )
                                    Spacer(Modifier.weight(1f))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(DesignTokens.Layout.dockCapsulePaddingDp))
                                            .background(palette.elevated2.copy(alpha = if (palette.isDark) 0.92f else 0.72f))
                                            .padding(
                                                horizontal = DesignTokens.Layout.dockBottomMarginDp,
                                                vertical = DesignTokens.Layout.trackCoverRadiusDp,
                                            ),
                                    ) {
                                        Text(
                                            text = phrases[n],
                                            color = palette.ink,
                                            fontSize = DesignTokens.TypeSize.body,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (phrases.size > 1) {
                                        Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                                            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceXsDp),
                                        ) {
                                            phrases.indices.forEach { dot ->
                                                Box(
                                                    modifier = Modifier
                                                        .size(DesignTokens.Layout.sheetHandleHeightDp)
                                                        .clip(CircleShape)
                                                        .background(if (dot == n) palette.ink else palette.line),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (rowItems.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        if (guideCustom.isNotEmpty()) item {
            Text(
                "已自定义放行词：${guideCustom.joinToString("、")}（可在「设置 → 语音与点歌 → 非音乐放行」调整）",
                color = palette.ink3, fontSize = DesignTokens.TypeSize.caption, lineHeight = DesignTokens.TypeSize.captionLineHeight,
            )
        }

        // ── 9. 从这几首开始 ──
        if (!picked.isNullOrEmpty() || !sayIsLive) item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
            ) {
                Text("从这几首开始", color = palette.inkBright, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                // 手机两列，宽屏一排五首，同网页
                val across = if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp > 760) 5 else 2
                songs.take(5).chunked(across).forEach { part ->
                    Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.controlSecondaryIconDp), modifier = Modifier.fillMaxWidth()) {
                        part.forEach { s ->
                            BoxWithConstraints(Modifier.weight(1f)) {
                                val side = maxWidth
                                Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp)) {
                                    CoverArtwork(artwork = s.artwork, size = side, cornerRadius = DesignTokens.Layout.spaceSmDp, coverUrl = s.coverUrl)
                                    Text(
                                        text = "播放${s.artist}的${s.title}",
                                        color = palette.ink,
                                        fontSize = DesignTokens.TypeSize.body,
                                        lineHeight = DesignTokens.TypeSize.bodyLineHeight,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                        repeat(across - part.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                PwaButton(text = "去曲库看看", kind = PwaBtnKind.Quiet, onClick = { onGoTab(RootTab.Library) })
            }
        }
        }

        SubPageFloatingTopBar(
            title = "怎么说",
            scrolled = scrolled,
            onBack = onBack,
            onScrollTop = { sayScope.launch { listState.scrollToPageItem(0) } },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

/**
 * 怎么说页封面下方的静态水面倒影：
 * 翻转后按纵深渐隐消散（常规档叠加静态横向水波光带，省电档简化为轻淡静态渐隐），不挂持续重绘。
 */
@Composable
private fun SayCoverReflection(
    pic: SaySongRef,
    size: Dp,
    cornerRadius: Dp,
    lowPower: Boolean,
) {
    val palette = LocalPalette.current
    val topAlpha = when {
        lowPower -> if (palette.isDark) 0.28f else 0.22f
        palette.isDark -> 0.50f
        else -> 0.42f
    }
    val midAlpha = topAlpha * 0.48f
    val lowAlpha = topAlpha * 0.14f
    val rippleHighlight = (if (palette.isDark) Color.White else palette.waterTop)
        .copy(alpha = if (palette.isDark) 0.06f else 0.14f)
    Box(
        modifier = Modifier
            .width(size)
            .height(size * 0.84f)
            .graphicsLayer {
                clip = true
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithContent {
                drawContent()
                if (!lowPower) {
                    val bands = 7
                    for (b in 0 until bands) {
                        val frac = (b + 0.6f) / bands
                        val y = this.size.height * frac * 0.78f
                        val bandH = this.size.height * (0.016f + frac * 0.018f)
                        drawRect(
                            color = rippleHighlight.copy(alpha = rippleHighlight.alpha * (1f - frac * 0.65f)),
                            topLeft = Offset(0f, y),
                            size = Size(this.size.width, bandH),
                        )
                    }
                }
                drawRect(
                    brush = Brush.verticalGradient(
                        0.00f to Color.Black.copy(alpha = topAlpha),
                        0.34f to Color.Black.copy(alpha = midAlpha),
                        0.70f to Color.Black.copy(alpha = lowAlpha),
                        1.00f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            },
    ) {
        Box(
            modifier = Modifier
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .size(size)
                .graphicsLayer { scaleY = -1f },
        ) {
            CoverArtwork(
                artwork = pic.artwork,
                size = size,
                cornerRadius = cornerRadius,
                coverUrl = pic.coverUrl,
            )
        }
    }
}

@Composable
private fun WhereStepRow(
    step: String,
    icons: @Composable () -> Unit,
    title: String,
    desc: String,
) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
    ) {
        Text(
            text = step,
            color = palette.ink3,
            fontSize = DesignTokens.TypeSize.caption,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 2.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
            ) {
                icons()
                Text(title, color = palette.inkBright, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.SemiBold)
            }
            Text(desc, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun OverWaveCanvas(
    scenarioKey: String,
    afterMode: String,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val infinite = if (LocalTabActive.current) rememberInfiniteTransition(label = "OverWave") else null
    val phase = infinite?.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "OverWavePhase",
    )

    val barCount = 80
    val cutIdx = 28
    val backIdx = 42

    Canvas(modifier = modifier) {
        val angle = phase?.value ?: 0f
        val step = size.width / barCount
        val barW = (step * 0.54f).coerceAtLeast(2f)
        val midY = size.height * 0.5f

        fun loud(i: Int, seed: Float): Float {
            val f = sin(i * 0.25f + seed) * 0.30f +
                sin(i * 0.71f + seed * 2.3f) * 0.24f +
                sin(i * 2.05f + seed * 0.7f) * 0.20f
            return (0.52f + f).coerceIn(0.14f, 0.96f)
        }

        for (i in 0 until barCount) {
            val breath = 0.92f + 0.08f * sin(angle + i * 0.35f)
            val (hFrac, color) = when {
                i < cutIdx -> loud(i, 1f) * breath to palette.stone
                i < backIdx -> 0.08f to palette.ink3.copy(alpha = 0.4f)
                afterMode == "same" -> loud(i - (backIdx - cutIdx), 1f) * breath to palette.stone
                afterMode == "next" -> loud(i, if (scenarioKey == "ver") 4.2f else 7.7f) * breath to palette.teal
                afterMode == "out" -> (0.28f + 0.52f * abs(sin(i * 0.9f) * sin(i * 0.17f))) * breath to Color(0xFF42A5B5)
                else -> 0.08f to palette.ink3.copy(alpha = 0.35f)
            }
            val barH = size.height * hFrac
            val x = i * step + (step - barW) * 0.5f
            drawRoundRect(
                color = color,
                topLeft = Offset(x, midY - barH * 0.5f),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f),
            )
        }
    }
}

private fun evaluateSayVerdict(input: String): Pair<Boolean, String> {
    val raw = input.trim()
    if (raw.isEmpty()) return false to "算不算点歌，当场告诉你"
    val q = raw
        .removePrefix("小爱同学")
        .trimStart('，', ',', ' ')
        .trimEnd('吧', '呀', '啊', '呢', '。', '！', '？')
    return when {
        listOf("天气", "闹钟", "新闻", "故事", "相声", "雨声", "古诗", "电影").any { q.contains(it) } -> {
            val word = listOf("天气", "闹钟", "新闻", "故事", "相声", "雨声", "古诗", "电影").first { q.contains(it) }
            false to "不是点歌：有“$word”，交给小爱"
        }
        q == "暂停" || q == "暂停播放" -> false to "播放控制：暂停，小爱自己做"
        q == "继续" || q == "继续播放" -> false to "播放控制：继续，小爱自己做"
        q in listOf("停止", "停止播放", "别放了", "关机", "闭嘴", "安静", "别唱了", "不听了", "晚安") -> false to "播放控制：停止，小爱自己做"
        q == "下一首" || q == "上一首" -> false to "播放控制：$q，小爱自己做"
        q.contains("取消收藏") || q.contains("移出收藏") -> true to "放歌时说：移出收藏"
        q.contains("收藏这首") || q.contains("加收藏") -> true to "放歌时说：加入收藏"
        q.contains("加入") && q.contains("歌单") -> true to "放歌时说：加入歌单"
        q.contains("我的收藏") -> true to "连着放我的收藏"
        q.contains("歌单") -> true to "连着放歌单“${q.replace("播放", "").replace("歌单", "").trim()}”"
        q.contains("换个版本") || q.contains("换一版") -> true to "接着上一首：换一位歌手唱的"
        q.startsWith("放") && q.endsWith("的") && q.length >= 3 -> {
            val singer = q.removePrefix("放").removeSuffix("的")
            true to "接着上一首：换成${singer}唱的；没点过歌就放${singer}的任意一首"
        }
        q.contains("随便") -> true to "点歌：随机一首"
        q.endsWith("的歌") && q.length > 4 -> {
            val singer = q.replace(Regex("^(播放|放一首|我想听|来一首|帮我放|唱一首|放)"), "").removeSuffix("的歌")
            true to "点歌：${singer}的歌，随机一首接一首"
        }
        listOf("播放", "放一首", "我想听", "来一首", "帮我放", "唱一首").any { q.startsWith(it) } -> {
            val body = q.replace(Regex("^(播放|放一首|我想听|来一首|帮我放|唱一首)"), "").trim()
            val idx = body.indexOf("的")
            if (idx in 1 until body.lastIndex) {
                val artist = body.substring(0, idx).removeSuffix("唱")
                val title = body.substring(idx + 1)
                true to "点歌：${artist}的《$title》"
            } else {
                true to "点歌：《${body.ifBlank { "这首歌" }}》"
            }
        }
        else -> false to "不是点歌：开头没有“播放”“我想听”这类词，交给小爱"
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// 4. 流转子页 (FlowSubPage —— 1:1 复刻 FlowPage.tsx + River.tsx + step_30_shot_1)
// ═════════════════════════════════════════════════════════════════════════════

private data class FlowSpeakerEar(
    val id: String,
    val name: String,
    val pulse: FlowPulse,
) {
    val listening: Boolean get() = pulse.state == "listening"
}

@Composable
fun FlowSubPage(onBack: () -> Unit, pick: String? = null, pickKey: Int = 0) {
    val palette = LocalPalette.current
    val app = LocalContext.current.applicationContext as? TrackFerryApp
    val flowScope = rememberCoroutineScope()
    val flowIsLive = AdminApiHelper.rememberIsLive(app)

    val ears = remember {
        demoSeed(app) { listOf(
            FlowSpeakerEar("spk_study", "书房音箱", FlowPulse("listening", 1_500L, 84, recorded = 3, ignored = 5)),
            FlowSpeakerEar("spk_bed", "卧室小爱", FlowPulse("listening", 1_500L, 92, recorded = 12, ignored = 14)),
            FlowSpeakerEar("spk_living", "客厅小爱", FlowPulse("paused", 3_000L, 110, recorded = 26, ignored = 31)),
        ) }
    }

    // 服务端报来的每台音箱的实际读取情况，比观察接口算出来的准
    val pulses = remember { mutableMapOf<String, FlowPulse>() }
    fun takePulse(id: String, p: JSONObject) {
        val pulse = FlowPulse(p.optString("state"), p.optLong("every_ms", 0L), p.optInt("ms", 0), p.optInt("recorded", 0), p.optInt("ignored", 0))
        pulses[id] = pulse
        val i = ears.indexOfFirst { it.id == id }
        if (i >= 0 && ears[i].pulse != pulse) ears[i] = ears[i].copy(pulse = pulse)
    }

    LaunchedEffect(app, flowIsLive) {
        if (!flowIsLive) return@LaunchedEffect
        suspend fun refreshObserver() {
            AdminApiHelper.requestJson(app, "GET", "/api/observer").onSuccess { root ->
                val intervalMs = root.optLong("interval_ms", 1500L).coerceAtLeast(500L)
                val arr = root.optJSONArray("devices") ?: return@onSuccess
                val parsed = buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("device_id").ifBlank { obj.optString("id") }
                        if (id.isBlank()) continue
                        val idle = obj.optBoolean("idle", false)
                        val lastPoll = obj.optString("last_poll_at")
                        val lastOk = obj.optString("last_ok_at")
                        val lagMs = runCatching {
                            if (lastPoll.isNotBlank() && lastOk.isNotBlank()) {
                                kotlin.math.abs(java.time.Instant.parse(lastOk).toEpochMilli() - java.time.Instant.parse(lastPoll).toEpochMilli()).toInt()
                            } else 0
                        }.getOrDefault(0)
                        add(
                            FlowSpeakerEar(
                                id = id,
                                name = obj.optString("name", id),
                                pulse = pulses[id] ?: FlowPulse(
                                    state = obj.optString("state"),
                                    everyMs = if (idle) intervalMs * 2L else intervalMs,
                                    ms = lagMs,
                                    recorded = obj.optInt("recorded", 0),
                                    ignored = obj.optInt("ignored", 0),
                                ),
                            ),
                        )
                    }
                }
                ears.clear()
                ears.addAll(parsed)
            }
        }
        refreshObserver()
        var lastRefreshMs = 0L
        AdminApiHelper.streamSse(app, "/api/live") { ev, _ ->
            if (ev == "observer" || ev == "command" || ev == "takeover" || ev == "message") {
                val now = System.currentTimeMillis()
                if (now - lastRefreshMs >= 1_200L) {
                    lastRefreshMs = now
                    refreshObserver()
                }
            }
        }
    }

    val records = remember {
        demoSeed(app) { listOf(
            FlowRecord(
                id = "f1",
                said = "播放雾港乐队的灯塔",
                deviceId = "spk_bed",
                device = "卧室小爱",
                timeLabel = "21:14",
                songTitle = "灯塔",
                artist = "雾港乐队",
                artwork = defaultArtworkFor(0),
                hitSourceKey = "library",
                hitSourceName = "曲库",
                heardMs = 280,
                lookupMs = 110,
                takeoverMs = 460,
                soundMs = 640,
                basis = "曲库直接命中《灯塔》· 雾港乐队（歌手与歌名精确匹配）",
                basisItems = listOf("去哪里找" to "曲库直接命中《灯塔》· 雾港乐队（歌手与歌名精确匹配）"),
                xiaoaiAnswer = "好的，为你播放灯塔（已压住）",
                probes = listOf(
                    FlowLayerProbe("library", "曲库", "命中", 110, true),
                    FlowLayerProbe("kuwo", "酷我", "没有查", 0, false),
                    FlowLayerProbe("kugou", "酷狗", "没有查", 0, false),
                    FlowLayerProbe("migu", "咪咕", "没有查", 0, false),
                    FlowLayerProbe("netease", "网易云", "没有查", 0, false),
                ),
                steps = listOf(
                    FlowTakeoverStep("0.0s", "收到点歌"),
                    FlowTakeoverStep("0.1s", "压住小爱"),
                    FlowTakeoverStep("0.4s", "推送音频"),
                    FlowTakeoverStep("0.9s", "确认出声"),
                ),
            ),
            FlowRecord(
                id = "f2",
                said = "我想听雨后蘑菇",
                deviceId = "spk_study",
                device = "书房音箱",
                timeLabel = "20:52",
                songTitle = "雨后蘑菇",
                artist = "林间信号",
                artwork = defaultArtworkFor(1),
                hitSourceKey = "netease",
                hitSourceName = "网易云",
                heardMs = 240,
                lookupMs = 390,
                takeoverMs = 490,
                soundMs = 620,
                basis = "曲库未找到，线上按顺位查到网易云完整版《雨后蘑菇》",
                basisItems = listOf("去哪里找" to "曲库未找到，线上按顺位查到网易云完整版《雨后蘑菇》"),
                xiaoaiAnswer = "正在播放雨后蘑菇（已压住）",
                probes = listOf(
                    FlowLayerProbe("library", "曲库", "没有这首歌", 65, false),
                    FlowLayerProbe("kuwo", "酷我", "没有这首歌", 120, false),
                    FlowLayerProbe("kugou", "酷狗", "没有这首歌", 105, false),
                    FlowLayerProbe("migu", "咪咕", "没有这首歌", 98, false),
                    FlowLayerProbe("netease", "网易云", "命中", 142, true),
                ),
                steps = listOf(
                    FlowTakeoverStep("0.0s", "收到点歌"),
                    FlowTakeoverStep("0.1s", "压住小爱"),
                    FlowTakeoverStep("0.5s", "推送音频"),
                    FlowTakeoverStep("1.1s", "确认出声"),
                ),
            ),
            FlowRecord(
                id = "f3",
                said = "播放青灯港的夜航船",
                deviceId = "spk_living",
                device = "客厅小爱",
                timeLabel = "19:38",
                songTitle = "夜航船",
                artist = "青灯港",
                artwork = defaultArtworkFor(2),
                hitSourceKey = "kuwo",
                hitSourceName = "酷我",
                heardMs = 230,
                lookupMs = 320,
                takeoverMs = 440,
                soundMs = 580,
                basis = "曲库未找到，酷我命中完整版《夜航船》",
                basisItems = listOf("去哪里找" to "曲库未找到，酷我命中完整版《夜航船》"),
                xiaoaiAnswer = "好的，为你播放（已压住）",
                probes = listOf(
                    FlowLayerProbe("library", "曲库", "没有这首歌", 52, false),
                    FlowLayerProbe("kuwo", "酷我", "命中", 185, true),
                    FlowLayerProbe("kugou", "酷狗", "没有查", 0, false),
                    FlowLayerProbe("migu", "咪咕", "没有查", 0, false),
                    FlowLayerProbe("netease", "网易云", "没有查", 0, false),
                ),
                steps = listOf(
                    FlowTakeoverStep("0.0s", "收到点歌"),
                    FlowTakeoverStep("0.1s", "压住小爱"),
                    FlowTakeoverStep("0.4s", "推送音频"),
                    FlowTakeoverStep("0.9s", "确认出声"),
                ),
            ),
        ) }
    }

    var activeOnlineSources by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedEarId by remember { mutableStateOf("") } // "" = 全部
    // 空的表示跟着最新的走
    var selectedRecordId by remember(pickKey) { mutableStateOf(pick) }
    // 正在看点开的那条时来了新的，只提示
    var hasNewer by remember { mutableStateOf(false) }
    // 从点歌记录跳进来时清掉别台音箱的筛选，并重新定位到这一条（同一条再点也生效）
    LaunchedEffect(pickKey) {
        selectedRecordId = pick
        if (pick != null) {
            selectedEarId = ""
            hasNewer = false
        }
    }
    var openedChain by remember { mutableStateOf<String?>(null) }
    // 只用来断开连播的接管记录
    val cuts = remember { mutableStateListOf<FlowRecord>() }
    // 点开连播时读到的，按音箱放，只给点开的那段用
    val older = remember { mutableStateMapOf<String, List<FlowRecord>>() }
    val liveRecords = remember { mutableStateMapOf<String, FlowRecord>() }
    var clockSkewMs by remember { mutableStateOf(0L) }
    val serverNow = { System.currentTimeMillis() + clockSkewMs }
    var tryText by remember { mutableStateOf("") }
    var tryBusy by remember { mutableStateOf(false) }
    var tryError by remember { mutableStateOf<String?>(null) }

    fun formatClock(ms: Long, fallback: String = ""): String {
        if (ms > 0L) {
            val zdt = runCatching {
                java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
            }.getOrNull()
            if (zdt != null) return "%02d:%02d".format(zdt.hour, zdt.minute)
        }
        return fallback.let { if (it.length >= 16) it.substring(11, 16) else it }.ifBlank { "--:--" }
    }
    val cover = { id: String ->
        val baseUrl = app?.activeBaseUrl().orEmpty()
        if (app == null || baseUrl.isBlank()) null else app.apiService.coverUrl(baseUrl, id).ifBlank { null }
    }

    LaunchedEffect(app, flowIsLive) {
        if (!flowIsLive || app == null) return@LaunchedEffect

        // 1) 先学习启用的在线音源与 Subsonic 名称/角标（对齐 FlowPage.tsx:109-114）
        AdminApiHelper.requestJson(app, "GET", "/api/sources").onSuccess { srcRoot ->
            val arr = srcRoot.optJSONArray("sources")
            SourceCatalog.learnFromSourcesJson(arr, whole = true)
            if (arr != null) {
                activeOnlineSources = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    if (o.optBoolean("enabled", false)) o.optString("source").takeIf { it.isNotBlank() } else null
                }
            }
        }

        // 2) 历史：语音口令配上它的接管记录，加上手动点播
        suspend fun loadHistory() {
            val runs = mutableListOf<JSONObject>()
            AdminApiHelper.requestJson(app, "GET", "/api/takeover/runs?limit=120&keep_requests=1").onSuccess { root ->
                val arr = root.optJSONArray("runs") ?: return@onSuccess
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let(runs::add)
            }
            AdminApiHelper.requestJson(app, "GET", "/api/commands?limit=50").onSuccess { root ->
                val byCommand = runs.filter { it.optString("kind") == "command" }.associateBy { it.optLong("command_id", 0L) }
                val arr = root.optJSONArray("commands") ?: JSONArray()
                val said = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { flowOfCommand(it, byCommand[it.optLong("id", -1L)], cover, ::formatClock) }
                }
                val sent = runs.filter { it.optString("kind") == "push" }.map { flowOfPush(it, cover, ::formatClock) }
                // 试过的和点开的那条留着，不被重新读取换掉
                val kept = (records + liveRecords.values).filter { it.isTry || it.id == selectedRecordId }
                cuts.clear()
                cuts.addAll(runs.filter { it.optString("kind") != "push" }.map { flowOfRun(it, cover, ::formatClock) })
                records.clear()
                records.addAll((said + sent + kept).distinctBy { it.id })
            }
        }
        loadHistory()

        // 3) 实时：正在走的这一条，走到哪就亮到哪
        var newest = 0L
        var connected = false
        fun take(f: JSONObject, first: Boolean) {
            if (f.optString("kind") == "try") return // 试一句由下面的输入框自己记
            val r = flowOfLive(f, serverNow(), cover, ::formatClock)
            // 点播刚开始时还没有接管编号，有了之后换成同一条
            if (r.id != "f${f.optLong("id")}") {
                liveRecords.remove("f${f.optLong("id")}")
                if (selectedRecordId == "f${f.optLong("id")}") selectedRecordId = r.id
                if (openedChain == "f${f.optLong("id")}") openedChain = r.id
            }
            liveRecords[r.id] = r
            val id = f.optLong("id")
            if (id > newest) {
                newest = id
                if (!first && selectedRecordId != null && flowShown(r, selectedEarId)) hasNewer = true
            }
        }
        AdminApiHelper.streamSse(app, "/api/live") { event, data ->
            if (event != "hello" && event != "flow" && event != "pulse") return@streamSse
            val body = runCatching { JSONObject(data) }.getOrNull() ?: return@streamSse
            withContext(Dispatchers.Main) {
                if (event == "pulse") {
                    takePulse(body.optString("device_id"), body)
                } else if (event == "hello") {
                    body.optJSONObject("pulses")?.let { all -> all.keys().forEach { id -> all.optJSONObject(id)?.let { takePulse(id, it) } } }
                    clockSkewMs = body.optLong("now_ms", System.currentTimeMillis()) - System.currentTimeMillis()
                    // 断线期间放完的，改从历史里看；第一次连上时上面刚读过
                    if (connected) loadHistory()
                    connected = true
                    liveRecords.clear()
                    val flows = body.optJSONArray("flows") ?: JSONArray()
                    for (i in 0 until flows.length()) flows.optJSONObject(i)?.let { take(it, first = newest == 0L) }
                } else {
                    take(body, first = false)
                }
            }
        }
    }

    val filteredRecords by remember {
        derivedStateOf {
            (liveRecords.values + records.filter { it.id !in liveRecords })
                .filter { flowShown(it, selectedEarId) }
                .sortedByDescending { it.seenMs }
        }
    }
    val rows by remember {
        derivedStateOf {
            val device = filteredRecords.firstOrNull { it.id == openedChain }?.deviceId
            flowRows((filteredRecords + cuts).sortedByDescending { it.seenMs }, openedChain, older[device].orEmpty())
        }
    }
    val activeRecord = filteredRecords.firstOrNull { it.id == selectedRecordId }
        ?: selectedRecordId?.let { id -> older.values.firstNotNullOfOrNull { list -> list.firstOrNull { it.id == id && !it.cut } } }
        ?: filteredRecords.firstOrNull { selectedEarId.isNotEmpty() && it.open && it.phase.isNotEmpty() }
        ?: filteredRecords.firstOrNull()
    val latestRecord by rememberUpdatedState(activeRecord)

    // 走到第几毫秒。只在绘制和派生状态里读，不带动整页重组。
    var headMs by remember(activeRecord?.id) { mutableFloatStateOf(0f) }
    var playing by remember(activeRecord?.id) { mutableStateOf(activeRecord != null) }
    var following by remember(activeRecord?.id) {
        mutableStateOf(activeRecord?.let { it.pending || (it.open && serverNow() - it.startMs < 6_000L) } == true)
    }
    val flowTabActive = LocalTabActive.current
    LaunchedEffect(activeRecord?.id, playing, following, flowTabActive) {
        if (!playing || !flowTabActive) return@LaunchedEffect
        var last = 0L
        while (playing) {
            androidx.compose.runtime.withFrameNanos { now ->
                val r = latestRecord ?: return@withFrameNanos
                val dt = if (last == 0L) 0f else (now - last) / 1_000_000f
                last = now
                if (following) {
                    headMs = (serverNow() - r.startMs).coerceAtLeast(0L).toFloat()
                    if (!r.pending && r.decided) headMs = headMs.coerceAtMost(r.totalMs.toFloat())
                } else {
                    // 太短的放慢、太长的加快，都看得清
                    headMs += dt * r.totalMs / r.totalMs.coerceIn(1_600, 6_000)
                }
                if (headMs >= r.totalMs && !(following && (r.pending || !r.decided))) {
                    headMs = r.totalMs.toFloat()
                    playing = false
                }
            }
        }
    }
    // 停下来之后又有新进展（比如刚出声），接着走
    LaunchedEffect(activeRecord?.id, activeRecord?.totalMs, activeRecord?.pending) {
        if (following && !playing && activeRecord != null && headMs < activeRecord.totalMs) playing = true
    }

    // 走到想好那一步才换成这首歌的颜色，之前和小爱自己处理的用主题形象，同网页 FlowPage.tsx
    val waterRecord by remember { derivedStateOf { latestRecord?.takeIf { it.hasSong && headMs >= it.heardMs + it.lookupMs } } }
    val brandLook by com.trackferry.nativeapp.core.BrandCatalog.state.collectAsState()
    com.trackferry.nativeapp.stage.WaterBackdrop(
        waterRecord?.let { com.trackferry.nativeapp.stage.WaterPicture.Cover(it.coverUrl.orEmpty(), it.artwork) } ?: com.trackferry.nativeapp.stage.WaterPicture.Brand(brandLook),
    )

    val listeningEars = ears.filter { it.listening && (selectedEarId.isEmpty() || it.id == selectedEarId) }
    val phaseLabel by remember { derivedStateOf { latestRecord?.let { flowPhase(it, headMs) }.orEmpty() } }

    fun followNewest() {
        selectedRecordId = null
        hasNewer = false
    }

    /** 展开一段连播，把这台音箱更早的也读进来。 */
    fun openChain(row: FlowRow) {
        openedChain = if (row.open) null else row.record.id
        if (row.open) {
            // 看的就是这一段，收起后照旧跟着最新的走
            if (row.songs.any { it.id == selectedRecordId }) followNewest()
            return
        }
        selectedRecordId = row.record.id
        if (row.record.id == filteredRecords.firstOrNull()?.id) hasNewer = false
        val api = app ?: return
        if (!flowIsLive) return
        flowScope.launch {
            AdminApiHelper.requestJson(api, "GET", "/api/takeover/runs?limit=$FLOW_OLDER&device_id=${java.net.URLEncoder.encode(row.record.deviceId, "UTF-8")}").onSuccess { root ->
                val arr = root.optJSONArray("runs") ?: return@onSuccess
                older[row.record.deviceId] = (0 until arr.length()).mapNotNull(arr::optJSONObject).map { flowOfRun(it, cover, ::formatClock) }
            }
        }
    }

    fun replay() {
        following = false
        headMs = 0f
        playing = true
    }

    fun submitTrySentence() {
        val q = tryText.trim()
        if (q.isEmpty() || tryBusy) return
        app?.haptics?.lightTick()
        tryError = null
        followNewest() // 自己试的，出来就看，之后照旧跟着最新的走
        val targetDevice = ears.firstOrNull { it.id == selectedEarId } ?: ears.firstOrNull()
            ?: FlowSpeakerEar("", "试一句", FlowPulse("paused", 0L, 0, 0, 0))
        if (AdminApiHelper.isLive(app)) {
            tryBusy = true
            flowScope.launch {
                AdminApiHelper.requestJson(app, "POST", "/api/route/try", JSONObject().put("text", q))
                    .onSuccess { res ->
                        val route = res.optJSONObject("route") ?: res
                        val decision = route.optString("decision")
                        val reason = route.optString("reason")
                        val src = route.optString("source").ifBlank { if (decision == "native") "xiaomi" else "library" }
                        val hitKey = if (decision == "native" || src == "native") "xiaomi" else src
                        val hitName = if (hitKey == "xiaomi") "小爱原声" else SourceCatalog.sourceDisplayName(hitKey, route.optString("origin"))
                        val probes = flowProbes(route.optJSONArray("layers"), cover)
                        val basisStr = flowBasis(route).ifBlank { reason }.ifBlank { "路由决策：$decision" }
                        val ms = route.optInt("ms", 0)
                        val rec = FlowRecord(
                            id = "try_${System.currentTimeMillis()}",
                            said = q,
                            deviceId = targetDevice.id,
                            device = "试一句",
                            timeLabel = formatClock(serverNow()),
                            songTitle = route.optString("title").ifBlank { q.take(16) },
                            trackId = route.optLong("track_id"),
                            onlineKey = route.optString("online").takeIf { route.optString("source").isNotBlank() }.orEmpty(),
                            album = route.optString("album"),
                            durationMs = route.optLong("duration_ms"),
                            artist = route.optString("artist"),
                            artwork = defaultArtworkFor(records.size),
                            hitSourceKey = hitKey,
                            hitSourceName = hitName,
                            heardMs = 0,
                            lookupMs = ms,
                            takeoverMs = 0,
                            soundMs = 0,
                            basis = basisStr,
                            basisItems = flowBasisItems(route),
                            reason = reason,
                            previewOnly = route.optBoolean("preview", true),
                            coverUrl = route.optString("cover").takeIf { it.isNotBlank() }?.let(cover),
                            hitOrigin = SourceCatalog.resolveOrigin(route.optString("origin")).orEmpty(),
                            tailMs = 900,
                            xiaoaiAnswer = "",
                            probes = probes,
                            steps = emptyList(),
                            isTry = true,
                            kind = "try",
                            seenMs = serverNow(),
                        )
                        records.add(0, rec)
                        tryText = ""
                        tryError = null
                    }
                    .onFailure { err ->
                        tryError = err.message ?: "试一句请求失败"
                    }
                tryBusy = false
            }
            return
        }
        tryText = ""
        val verdict = evaluateSayVerdict(q)
        val isNative = !verdict.first
        val clean = q.replace(Regex("^(小爱同学[，, ]*)?(播放|放一首|我想听|来一首|帮我放|唱一首)"), "").trim()
        val idxOf = clean.indexOf("的")
        val artist = if (idxOf in 1 until clean.lastIndex) clean.substring(0, idxOf) else "精选歌手"
        val title = if (idxOf in 1 until clean.lastIndex) clean.substring(idxOf + 1) else clean.ifBlank { q }
        val hitKey = when {
            isNative -> "xiaomi"
            q.contains("灯塔") || q.contains("雾港") -> "library"
            q.contains("晴天") || q.contains("周杰伦") -> "netease"
            q.contains("稻香") -> "kuwo"
            else -> "kugou"
        }
        val hitName = when (hitKey) {
            "library" -> "曲库"
            "kuwo" -> "酷我"
            "kugou" -> "酷狗"
            "migu" -> "咪咕"
            "netease" -> "网易云"
            else -> "小爱"
        }
        val newRec = FlowRecord(
            id = "try_${System.currentTimeMillis()}",
            said = q,
            deviceId = targetDevice.id,
            device = targetDevice.name,
            timeLabel = "刚刚",
            songTitle = title,
            artist = artist,
            artwork = defaultArtworkFor(records.size),
            hitSourceKey = hitKey,
            hitSourceName = hitName,
            heardMs = 220,
            lookupMs = if (hitKey == "library") 120 else 340,
            takeoverMs = if (isNative) 0 else 420,
            soundMs = if (isNative) 300 else 580,
            basis = if (isNative) verdict.second else "试一句模拟：$hitName 命中《$title》· $artist",
            xiaoaiAnswer = if (isNative) "由小爱直接回答" else "试一句不会真正出声",
            probes = listOf(
                FlowLayerProbe("library", "曲库", if (hitKey == "library") "命中" else "没有这首歌", 78, hitKey == "library"),
                FlowLayerProbe("kuwo", "酷我", if (hitKey == "kuwo") "命中" else if (hitKey == "library") "没有查" else "没有这首歌", 130, hitKey == "kuwo"),
                FlowLayerProbe("kugou", "酷狗", if (hitKey == "kugou") "命中" else if (hitKey in listOf("library", "kuwo")) "没有查" else "没有这首歌", 118, hitKey == "kugou"),
                FlowLayerProbe("migu", "咪咕", "没有查", 0, false),
                FlowLayerProbe("netease", "网易云", if (hitKey == "netease") "命中" else "没有查", 145, hitKey == "netease"),
            ),
            steps = if (isNative) {
                emptyList()
            } else {
                listOf(
                    FlowTakeoverStep("0.0s", "听到"),
                    FlowTakeoverStep("0.1s", "查找"),
                    FlowTakeoverStep("0.4s", "接管"),
                    FlowTakeoverStep("0.9s", "出声"),
                )
            },
            isTry = true,
            kind = "try",
            seenMs = serverNow(),
        )
        records.add(0, newRec)
    }

    val listState = rememberLazyListState()
    val scrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 48 }
    }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            flingBehavior = rememberIosFlingBehavior(),
            contentPadding = PaddingValues(
                start = DesignTokens.Layout.gutterDp,
                end = DesignTokens.Layout.gutterDp,
                top = statusTop + DesignTokens.Layout.updateBadgeDp + DesignTokens.Layout.spaceMdDp,
                bottom = subPageBottomClearance + navBarBottom(),
            ),
            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space3xlDp),
            modifier = Modifier.fillMaxSize().fadeUnderTopBar(),
        ) {
            // 横向音箱筛选胶囊条（1:1 对齐 step_30_shot_1.png）
        // 只有一台时没得选，不显示，同网页 Ears.tsx
        if (ears.size > 1) item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp)) {
                item {
                    EarFilterPill(
                        title = "全部",
                        subtitle = ears.count { e -> liveRecords.values.any { it.deviceId == e.id && it.open && it.phase.isNotEmpty() } }
                            .let { if (it > 0) "$it 台在放" else "${ears.size} 台" },
                        selected = selectedEarId.isEmpty(),
                        isAll = true,
                        onClick = {
                            app?.haptics?.lightTick()
                            selectedEarId = ""
                            followNewest()
                        },
                    )
                }
                keyedItems(ears, key = { it.id }) { ear ->
                    val on = liveRecords.values.filter { it.deviceId == ear.id && it.open && it.phase.isNotEmpty() }.maxByOrNull { it.seenMs }
                    EarFilterPill(
                        title = ear.name,
                        subtitle = if (on != null && on.songTitle.isNotBlank()) {
                            (if (on.phase == "playing") "" else "${flowPhaseText[on.phase].orEmpty()}　") + on.songTitle
                        } else watchText(ear.pulse.state),
                        selected = selectedEarId == ear.id,
                        isAll = false,
                        onClick = {
                            app?.haptics?.lightTick()
                            selectedEarId = ear.id
                            followNewest()
                        },
                    )
                }
            }
        }

        // flow-head 大标题 + 副标题
        item { FlowHead(activeRecord, phaseLabel, listeningEars.map { it.name }) }

        // 竖屏河流 Canvas 舞台（动态河道，支持 Subsonic 与真实封面，1:1 对齐新版 River.tsx）
        item {
            FlowVerticalRiverStage(
                record = activeRecord,
                timeMs = { headMs },
                serverNowMs = serverNow,
                listeningNames = listeningEars.map { it.name },
                activeOnlineSources = activeOnlineSources,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DesignTokens.Layout.flowStageDp),
            )
        }

        // 分段耗时进度条 (Scrub：直接裸放在水面背景上，对齐 step_28_shot_2.png)
        if (activeRecord != null) {
            item {
                FlowTimelineScrub(
                    record = activeRecord,
                    timeMs = { headMs },
                    playing = playing,
                    live = following && activeRecord.open,
                    onTogglePlay = {
                        if (headMs >= activeRecord.totalMs * 0.99f) replay() else {
                            following = false
                            playing = !playing
                        }
                    },
                    onSeek = { p ->
                        following = false
                        playing = false
                        headMs = p.coerceIn(0f, 1f) * activeRecord.totalMs
                    },
                )
            }
        }

        // 横向历史流转条 (flow-list：56dp 全圆角胶囊 + 36dp 圆形图标) + 试一句胶囊表单
        item {
            Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp)) {
                    keyedItems(rows, key = { it.key }) { row ->
                        val rec = row.record
                        if (row.more) {
                            Box(Modifier.height(DesignTokens.Layout.nowBarHeightDp), contentAlignment = Alignment.Center) {
                                Text("只显示最近 $FLOW_OLDER 条", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                            }
                            return@keyedItems
                        }
                        val selected = !row.open && row.songs.any { it.id == activeRecord?.id }
                        LiquidGlassSurface(
                            shape = RoundedCornerShape(DesignTokens.Layout.nowBarRadiusDp),
                            elevation = if (selected) DesignTokens.Layout.dockCapsulePaddingDp else 1.dp,
                            fillOverride = if (selected) {
                                if (palette.isDark) palette.lensRest else Color.White.copy(alpha = 0.88f)
                            } else {
                                palette.elevated.copy(alpha = if (palette.isDark) 0.42f else 0.48f)
                            },
                            modifier = Modifier
                                .height(DesignTokens.Layout.nowBarHeightDp)
                                .clickable {
                                    app?.haptics?.lightTick()
                                    if (row.chain != null) {
                                        openChain(row)
                                    } else {
                                        if (rec.id == activeRecord?.id) replay()
                                        selectedRecordId = rec.id
                                        if (rec.id == filteredRecords.firstOrNull()?.id) hasNewer = false
                                    }
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .padding(start = DesignTokens.Layout.trackCoverRadiusDp, end = DesignTokens.Layout.gutterDp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
                            ) {
                                if (rec.isNative) {
                                    Box(
                                        modifier = Modifier
                                            .size(DesignTokens.Layout.nowBarCoverSizeDp)
                                            .clip(CircleShape)
                                            .background(palette.ink.copy(alpha = if (palette.isDark) 0.1f else 0.06f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        SourceBadgeIcon("xiaomi", size = DesignTokens.Layout.chipRadiusDp, cornerRadius = DesignTokens.Layout.dockCapsulePaddingDp)
                                    }
                                } else {
                                    CoverArtwork(
                                        artwork = rec.artwork,
                                        size = DesignTokens.Layout.nowBarCoverSizeDp,
                                        cornerRadius = DesignTokens.Layout.chipRadiusDp,
                                        coverUrl = rec.coverUrl,
                                    )
                                }
                                Column {
                                    Text(
                                        text = row.chain ?: rec.said,
                                        color = if (selected) palette.inkBright else palette.ink,
                                        fontSize = DesignTokens.TypeSize.body,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
                                    ) {
                                        if (row.chain == null) SourceBadgeIcon(
                                            source = rec.hitSourceKey,
                                            origin = rec.hitOrigin.ifBlank { null },
                                            size = DesignTokens.Layout.dockBottomMarginDp + DesignTokens.Layout.dockCapsulePaddingDp / 2,
                                        )
                                        Text(
                                            text = when {
                                                rec.isTry -> "试一句"
                                                rec.kind == "test" -> "试音"
                                                rec.isPush && row.chain == null && !row.inChain -> "${if (rec.listName.isNotBlank()) "连播${rec.listName} " else "推送到"}${rec.device}"
                                                else -> rec.device
                                            } + "  ${rec.timeLabel}",
                                            color = palette.ink2,
                                            fontSize = DesignTokens.TypeSize.micro,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (row.chain != null) TfVectorIcon(
                                    icon = TfIcon.ChevronRight,
                                    tint = palette.ink3,
                                    size = DesignTokens.Layout.spaceXlDp,
                                    modifier = Modifier.rotate(if (row.open) 180f else 0f).semantics { contentDescription = if (row.open) "收起" else "展开" },
                                )
                            }
                        }
                    }
                }

                if (hasNewer && selectedRecordId != null) {
                    Text(
                        "有新的，回到最新",
                        color = palette.ink,
                        fontSize = DesignTokens.TypeSize.body,
                        modifier = Modifier.clickable {
                            app?.haptics?.lightTick()
                            followNewest()
                        },
                    )
                }

                // 「试一句，看它怎么走」52dp 全圆角胶囊 + 右侧极简箭头
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DesignTokens.Layout.searchBoxHeightDp)
                        .clip(RoundedCornerShape(DesignTokens.Layout.searchBoxRadiusDp))
                        .background(palette.elevated.copy(alpha = if (palette.isDark) 0.52f else 0.56f))
                        .border(DesignTokens.Glass.borderWidth, palette.lineSoft, RoundedCornerShape(DesignTokens.Layout.searchBoxRadiusDp))
                        .padding(start = DesignTokens.Layout.gutterDp, end = DesignTokens.Layout.dockBottomMarginDp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (tryText.isEmpty()) {
                            Text("试一句，看它怎么走", color = palette.ink3, fontSize = DesignTokens.TypeSize.body)
                        }
                        BasicTextField(
                            value = tryText,
                            onValueChange = {
                                tryText = it.take(100)
                                tryError = null
                            },
                            enabled = !tryBusy,
                            singleLine = true,
                            textStyle = TextStyle(color = palette.inkBright, fontSize = DesignTokens.TypeSize.body),
                            cursorBrush = SolidColor(palette.stone),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                    Box(
                        modifier = Modifier
                            .size(DesignTokens.Layout.nowBarCoverSizeDp)
                            .clip(CircleShape)
                            .clickable(enabled = !tryBusy && tryText.isNotBlank()) { submitTrySentence() },
                        contentAlignment = Alignment.Center,
                    ) {
                        SvgPathIcon(
                            pathData = "M3 12h16M13 6l6 6-6 6",
                            tint = if (!tryBusy && tryText.isNotBlank()) palette.inkBright else palette.ink3,
                            size = DesignTokens.Layout.gutterDp,
                            strokeWidthDp = DesignTokens.Glass.borderWidth * 2,
                        )
                    }
                }
                if (!tryError.isNullOrBlank()) {
                    Text(
                        text = tryError.orEmpty(),
                        color = palette.bad,
                        fontSize = DesignTokens.TypeSize.micro,
                    )
                }
            }
        }

        // ── 下方详情区 (flow-more：直接铺在水面背景上，没有的栏目不出现) ──
        if (activeRecord != null) item { FlowDetails(activeRecord) }
        item { FlowPulses(ears.map { it.name to it.pulse }) }
        }

        SubPageFloatingTopBar(
            title = "流转",
            scrolled = scrolled,
            onBack = onBack,
            onScrollTop = { flowScope.launch { listState.scrollToPageItem(0) } },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun EarFilterPill(
    title: String,
    subtitle: String,
    selected: Boolean,
    isAll: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    LiquidGlassSurface(
        shape = RoundedCornerShape(26.dp),
        elevation = if (selected) 5.dp else 1.dp,
        fillOverride = if (selected) {
            if (palette.isDark) palette.lensRest else Color.White.copy(alpha = 0.84f)
        } else {
            palette.elevated.copy(alpha = if (palette.isDark) 0.45f else 0.46f)
        },
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(start = DesignTokens.Layout.trackCoverRadiusDp, end = 16.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(palette.ink.copy(alpha = if (palette.isDark) 0.12f else 0.08f)),
                contentAlignment = Alignment.Center,
            ) {
                if (isAll) {
                    TfVectorIcon(icon = TfIcon.Spectrum, tint = palette.ink, size = 16.dp)
                } else {
                    SvgPathIcon(
                        pathData = "M7 3h10a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zm5 12.5a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5z",
                        tint = palette.ink2,
                        size = 16.dp,
                    )
                }
            }
            Column {
                Text(
                    text = title,
                    color = if (selected) palette.inkBright else palette.ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = subtitle,
                    color = palette.ink3,
                    fontSize = DesignTokens.TypeSize.folderSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = DesignTokens.Layout.announcePullDp + DesignTokens.Layout.folderGlyphLargeDp),
                )
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// 5. 设置子页 (SettingsSubPage —— 1:1 复刻 Account.tsx 及全部 19 个 PWA 设置组件)
// ═════════════════════════════════════════════════════════════════════════════

internal enum class SettingLight { Ok, Warn, Bad, Off }

internal data class OnlineSourceItem(
    val key: String,
    val name: String,
    val enabled: Boolean,
    val lastAt: String? = null,
    val lastMs: Int = 0,
    val brand: String = "",
    val lastError: String = "",
    val down: Boolean = false,
    val retryAt: Long = 0,
    val ok: Int = 0,
    val failed: Int = 0,
)

internal fun MutableList<OnlineSourceItem>.setSourceEnabled(key: String, enabled: Boolean) {
    val i = indexOfFirst { it.key == key }
    if (i >= 0) this[i] = this[i].copy(enabled = enabled)
}

internal inline fun <T> rollbackIfCurrent(current: T, submitted: T, rollback: () -> Unit) {
    if (current == submitted) rollback()
}

internal data class SubsonicServerItem(
    val id: String,
    val name: String,
    val type: String,
    val url: String,
    val user: String,
    val enabled: Boolean,
    val keep: Boolean = false,
    val keepMp3: Boolean = false,
    val castMp3: Boolean = false,
    val down: Boolean = false,
    val info: JSONObject = JSONObject(),
)

/** 与网页一样，同一项保存成功才更新选中值。 */
internal class QualityWrites {
    private val pending = mutableStateSetOf<String>()
    fun saving(key: String) = key in pending

    var error by mutableStateOf<String?>(null)
        private set

    suspend fun save(key: String, request: suspend () -> Result<JSONObject>, apply: () -> Unit) {
        if (!pending.add(key)) return
        try {
            request().onSuccess {
                apply()
                error = null
            }.onFailure { error = it.message?.takeIf(String::isNotBlank) ?: "音质设置没有保存，请重试" }
        } finally {
            pending.remove(key)
        }
    }
}

private class SettingsExtraUiState(val session: com.trackferry.nativeapp.data.NetworkRepository.ListSession?) {
    var confirmRotateHookId by mutableStateOf<String?>(null)
    var hookSecretBannerIsError by mutableStateOf(false)
    var feiniuNoticeIsError by mutableStateOf(false)
    var feiniuConnecting by mutableStateOf(false)
    var mediaConnectingKind by mutableStateOf<String?>(null)
    var navidromeNoticeIsError by mutableStateOf(false)
    var jellyfinNoticeIsError by mutableStateOf(false)
    var embyNoticeIsError by mutableStateOf(false)
    var listenError by mutableStateOf<String?>(null)
    val listeningWrites = SettingWrites<ListeningPrefsValues>()
    var commentsError by mutableStateOf<String?>(null)
    val commentsWrites = SettingWrites<CommentsPrefsValues>()
    /** 转存设置和来源顺序也是整份提交，读到过才能改。 */
    val acquireWrites = SettingWrites<JSONObject>()
    var acquireError by mutableStateOf<String?>(null)
    var acquireScanning by mutableStateOf(false)
    var fill by mutableStateOf<JSONObject?>(null)
    var fillSaving by mutableStateOf(false)
    var neteaseExpired by mutableStateOf(false)
    var acquireKnown by mutableStateOf(false)
    var acquireReadError by mutableStateOf<String?>(null)
    var orderKnown by mutableStateOf(false)
    var orderReadError by mutableStateOf<String?>(null)
    var playingError by mutableStateOf<String?>(null)
    val playingWrites = SettingWrites<PlayingPrefsValues>()
    var deviceNameMsgIsError by mutableStateOf(false)
    var haBusy by mutableStateOf(false)
    var haError by mutableStateOf<String?>(null)
    val homeWrites = LatestWriteGate()
    var haKnown = false
    /** 音源、Subsonic、推送各行的保存失败，按条目记，显示在那一行下面。 */
    val rowErrors = mutableStateMapOf<String, String>()
    val qualityBring = BringIntoViewRequester()
    val storageBring = BringIntoViewRequester()
    val serversBring = BringIntoViewRequester()
    val foldersBring = BringIntoViewRequester()
    var openCardRequest by mutableStateOf<Pair<String, Int>?>(null)
    var openCardSeq by mutableIntStateOf(0)
    var folderForgetMsg by mutableStateOf<String?>(null)
    var folderNoticeIsError by mutableStateOf(false)
    var folderCanForgetEmpty by mutableStateOf(false)
    var folderOwnTracks by mutableIntStateOf(0)
    var folderConfirmForget by mutableStateOf(false)
    var folderForgetBusy by mutableStateOf(false)
    var folderScanning by mutableStateOf(false)
    var folderScanError by mutableStateOf<String?>(null)
    var folderInfoExpanded by mutableStateOf(false)
    var orderSaving by mutableStateOf(false)
    var libraryOrderError by mutableStateOf<String?>(null)
    var cacheClearSure by mutableStateOf<String?>(null)
    var clearingCacheKind by mutableStateOf<String?>(null)
    var cacheNotice by mutableStateOf<String?>(null)
    var cacheNoticeIsError by mutableStateOf(false)
    var onlineCacheError by mutableStateOf<String?>(null)
    var hookDraftClearSigning by mutableStateOf(false)
    var hookDraftOn by mutableStateOf(true)
    var savingHookId by mutableStateOf<String?>(null)

    // 状态字和小灯要用的几项，都是服务端刚答的；没读到时是空
    var library by mutableStateOf<LibraryFacts?>(null)
    var servers by mutableStateOf(emptyMap<String, LibraryServerView>())
    var feiniuExpired by mutableStateOf(false)
    var xiaomiRelink by mutableStateOf(false)
    var xiaomiSync by mutableStateOf("")
    var address by mutableStateOf<JSONObject?>(null)
    var clock by mutableStateOf<JSONObject?>(null)
    var addressKnown by mutableStateOf(false)
    var listsKnown by mutableStateOf(false)
    var listsBusy by mutableStateOf("") // "" | "home" | "copy"
    var voiceFormat by mutableStateOf<JSONObject?>(null)
    var voiceFormatError by mutableStateOf("")
    var nonMusicWords by mutableStateOf<Int?>(null)
    var acquireStatus by mutableStateOf<JSONObject?>(null)
    var packing by mutableStateOf(false)
    var hookData by mutableStateOf<JSONObject?>(null)
    var hookReadError by mutableStateOf<String?>(null)
    /** 刚点的发现实例，交给连接卡片打开“修改”。 */
    var homePick by mutableStateOf<String?>(null)
    val textDrafts = mutableStateMapOf<String, String>()
    val jsonDrafts = mutableStateMapOf<String, String>()
    var hooksFailing by mutableStateOf(emptySet<String>())
    var push by mutableStateOf<SettingReport?>(null)
    var members by mutableStateOf<Int?>(null)
    var storage by mutableStateOf<JSONObject?>(null)
    val mediaReports = mutableStateMapOf<String, JSONObject>()
    var linkedLibraries by mutableStateOf<JSONObject?>(null)
    var storageUsed by mutableStateOf<Long?>(null)
    var storageFallback by mutableStateOf(false)
    val account = MyAccountState()
    var deviceNameNote by mutableStateOf("")
    var clearingQueue by mutableStateOf(false)
    var queueNote by mutableStateOf("")
    var proxyFailed by mutableStateOf(false)
    val folderView = FolderViewState()
    val mv = MvFoldersState()
}

internal data class HookTargetItem(
    val id: String,
    val provider: String,
    val name: String,
    val target: String,
    val enabled: Boolean,
    val events: List<String>,
    val keyword: String = "",
    val chatId: String = "",
    val threadId: Int = 0,
    val hasSigningSecret: Boolean = false,
    val templates: Map<String, String> = emptyMap(),
    val statusText: String = "待测试",
    val statusOk: Boolean? = null,
)

/** 服务端答的推送目标。刚测过的结果按编号留着，重读不清掉。 */
internal fun hookTargetsOf(hooks: JSONArray, shown: List<HookTargetItem>): List<HookTargetItem> =
    (0 until hooks.length()).mapNotNull(hooks::optJSONObject).map { h ->
        val events = h.optJSONArray("events")
        val templates = h.optJSONObject("templates")
        val item = HookTargetItem(
            id = h.optString("id"),
            provider = h.optString("provider", "generic"),
            name = h.optString("name").ifBlank { h.optString("provider", "推送目标") },
            target = h.optString("target").ifBlank { h.optString("url") },
            enabled = h.optBoolean("on", true),
            events = (0 until (events?.length() ?: 0)).map { events!!.optString(it) }.filter { it.isNotBlank() },
            keyword = h.optString("keyword", ""),
            chatId = h.optString("chat_id", ""),
            threadId = h.optInt("thread_id", 0),
            hasSigningSecret = h.optBoolean("has_signing_secret", false),
            templates = templates?.keys()?.asSequence()?.associateWith { templates.optString(it) }.orEmpty(),
        )
        shown.firstOrNull { it.id == item.id }?.let { item.copy(statusText = it.statusText, statusOk = it.statusOk) } ?: item
    }

internal fun MutableList<HookTargetItem>.updateHook(id: String, change: (HookTargetItem) -> HookTargetItem) {
    val i = indexOfFirst { it.id == id }
    if (i >= 0) this[i] = change(this[i])
}

internal data class FolderScanProgress(val running: Boolean, val error: String? = null)

internal fun folderScanProgress(lib: JSONObject?): FolderScanProgress {
    val running = lib?.opt("running") as? Boolean ?: return FolderScanProgress(true, "暂时读不到扫描进度，正在重试")
    if (running) return FolderScanProgress(true)
    val last = lib.optJSONObject("last")?.takeIf {
        it.optString("source") in listOf("", "files", "many")
    }
    val error = last?.optString("error")?.takeIf { it.isNotBlank() }
    return FolderScanProgress(false, error)
}

internal fun forgetEmptyStarted(response: JSONObject): Boolean = response.optBoolean("started", false)

internal data class CacheUsage(val bytes: Long, val count: Int) {
    val mb get() = if (bytes == 0L) 0 else (bytes / (1024L * 1024L)).toInt().coerceAtLeast(1)
}

internal fun cacheUsage(response: JSONObject, kind: String): CacheUsage? {
    val part = if (kind == "songs") response else {
        val parts = response.optJSONArray("parts") ?: return null
        (0 until parts.length()).firstNotNullOfOrNull { i ->
            parts.optJSONObject(i)?.takeIf { it.optString("kind") == kind }
        } ?: return null
    }
    val bytes = part.optLong("bytes", -1L)
    val count = part.optInt(if (kind == "songs") "songs" else "files", -1)
    if (bytes < 0L || count < 0) return null
    return CacheUsage(bytes, count)
}

internal fun buildHookSavePayload(
    provider: String,
    name: String,
    url: String,
    botToken: String,
    chatId: String,
    threadId: Int,
    signingSecret: String,
    clearSigningSecret: Boolean,
    keyword: String,
    on: Boolean,
    events: List<String>,
    templates: Map<String, String>? = null,
): JSONObject {
    val isSignedProvider = provider == "dingtalk" || provider == "feishu"
    val trimmedSecret = if (isSignedProvider) signingSecret.trim() else ""
    val shouldClear = isSignedProvider && clearSigningSecret && trimmedSecret.isEmpty()
    return JSONObject()
        .put("provider", provider)
        .put("name", name)
        .put("url", url)
        .put("bot_token", botToken)
        .put("chat_id", chatId)
        .put("thread_id", threadId)
        .put("signing_secret", if (shouldClear) "" else trimmedSecret)
        .put("clear_signing_secret", shouldClear)
        .put("keyword", if (isSignedProvider) keyword else "")
        .put("on", on)
        .put("events", JSONArray(events))
        .apply { if (templates != null) put("templates", JSONObject(templates)) }
}

internal fun resolveFolderOwnTracks(libObj: JSONObject?, orderSize: Int): Int {
    if (libObj == null) return 0
    return if (orderSize > 1) {
        sourceTracks(libObj.optJSONObject("last"), "files") ?: 0
    } else {
        libObj.optInt("tracks", 0)
    }
}

internal fun shouldShowForgetEmpty(
    serving: Boolean,
    folderWhy: String,
    folderObj: JSONObject?,
    libObj: JSONObject?,
    orderSize: Int,
): Boolean {
    if (!serving || libObj == null) return false
    val unconfigured = folderWhy == "unconfigured" || folderWhy == "packaged"
    if (unconfigured) return false
    val missing = folderObj == null || folderObj.optString("error") == "missing" || folderWhy == "missing"
    if (missing) return false
    val empty = folderObj.optBoolean("readable", false) && folderObj.optInt("top_level_entries", -1) == 0
    if (!empty) return false
    val own = resolveFolderOwnTracks(libObj, orderSize)
    val emptySince = libObj.optString("empty_since").trim()
    return own > 0 && emptySince.isNotBlank()
}

private data class LogRowItem(
    val seq: Int,
    val time: String,
    val level: String, // "info" | "warn" | "error" | "debug"
    val message: String,
    val attrs: Map<String, String> = emptyMap(),
    val topic: String = "",
)

private data class AcquireLayoutOption(
    val id: String,
    val label: String,
    val sample: String,
)

@Composable
internal fun ListeningAbout(back: () -> Unit) {
    val palette = LocalPalette.current
    val app = LocalContext.current.applicationContext as? TrackFerryApp
    val layout = DesignTokens.Layout
    var funding by remember { mutableStateOf(FundingCache.current()) }
    var partners by remember { mutableStateOf(false) }
    LaunchedEffect(app) { if (app != null) funding = FundingCache.prefetch(app) }
    BackHandler(enabled = LocalTabActive.current && partners) { partners = false }
    val listState = rememberLazyListState()
    val aboutScope = rememberCoroutineScope()
    val scrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 48 }
    }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().fadeUnderTopBar(),
            contentPadding = PaddingValues(
                start = layout.gutterDp,
                end = layout.gutterDp,
                top = statusTop + layout.updateBadgeDp + layout.spaceMdDp,
                bottom = layout.dockHeightDp + layout.nowBarHeightDp + layout.sheetHandleWidthDp + navBarBottom(),
            ),
            verticalArrangement = Arrangement.spacedBy(layout.gutterDp),
        ) {
            item { Text("关于", fontSize = DesignTokens.TypeSize.displayLarge, fontWeight = FontWeight.SemiBold, color = palette.inkBright) }
        item {
            LiquidGlassSurface(shape = RoundedCornerShape(layout.nowBarRadiusDp), elevation = layout.hairlineDp * 0,
                modifier = Modifier.fillMaxWidth().spec("listen.about", layout.nowBarRadiusDp)) {
                Column(Modifier.padding(layout.gutterDp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(layout.gutterDp)) {
                        Image(com.trackferry.nativeapp.core.rememberBrandMarkPainter(), "TrackFerry", Modifier.size(layout.aboutMarkDp))
                        Column(Modifier.weight(1f)) {
                            Image(painterResource(R.drawable.brand_wordmark), "TrackFerry",
                                Modifier.width(layout.aboutWordDp), contentScale = ContentScale.Fit, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(palette.inkBright))
                            Text("小爱点歌，曲库优先", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                        }
                    }
                    Spacer(Modifier.height(layout.space2xlDp))
                    if (app != null) VersionUpdatesCard(app, false, "")
                    SettingThinDivider()
                    AboutDetails(app?.nativeUpdates?.status?.collectAsState()?.value?.server?.current.orEmpty(), funding) { partners = true }
                }
            }
        }
        }
        SubPageFloatingTopBar(
            title = "关于",
            scrolled = scrolled,
            onBack = back,
            onScrollTop = { aboutScope.launch { listState.scrollToPageItem(0) } },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
    if (partners) Box(Modifier.fillMaxSize().background(palette.bg)) {
        PartnersFullScreen(funding, onBack = { partners = false }, backLabel = "关于")
    }
}

@Composable
private fun AboutDetails(serverVersion: String, funding: FundingViewData, openPartners: () -> Unit) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val layout = DesignTokens.Layout
    val sizes = DesignTokens.TypeSize
    val version = serverVersion.removePrefix("v").ifBlank { BuildConfig.VERSION_NAME }
    val base = "https://github.com/madrays/trackferry/releases/download/v$version"
    var open by remember { mutableStateOf(false) }
    val angle by animateFloatAsState(if (open) 180f else 0f, label = "AppsDlChev")
    Row(Modifier.fillMaxWidth().padding(vertical = layout.dockCapsulePaddingDp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable { open = !open }.padding(vertical = layout.dockCapsulePaddingDp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(layout.trackCoverRadiusDp)) {
            Column {
                Text("下载客户端", color = palette.ink2, fontSize = sizes.caption, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("安卓 · Windows · 电视 · 飞牛", color = palette.ink3, fontSize = sizes.micro, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TfVectorIcon(TfIcon.ChevronDown, palette.ink3, size = layout.dockBottomMarginDp, modifier = Modifier.rotate(angle))
        }
        Row(Modifier.clip(CircleShape).background(palette.ink.copy(alpha = 0.06f))
            .clickable { openExternalUrl(context, GITHUB_RELEASES_URL) }
            .padding(horizontal = layout.dockBottomMarginDp, vertical = layout.trackCoverRadiusDp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(layout.dockCapsulePaddingDp)) {
            Text("v$version", color = palette.inkBright, fontSize = sizes.micro, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text("所有版本 ↗", color = palette.ink2, fontSize = sizes.micro, maxLines = 1)
        }
    }
    AnimatedVisibility(visible = open) {
        Column(Modifier.fillMaxWidth().padding(top = layout.trackCoverRadiusDp), verticalArrangement = Arrangement.spacedBy(layout.trackCoverRadiusDp)) {
            data class Download(val title: String, val note: String, val files: List<Pair<String, String>>)
            listOf(
                Download("安卓手机", "Android 8.0 起 · 覆盖安装", listOf("APK" to "trackferry-android-$version.apk")),
                Download("Windows", "Windows 10 / 11 · x64", listOf("安装包" to "trackferry-windows-$version-x64-setup.exe")),
                Download("电视盒子", "大屏看曲库", listOf("64 位" to "trackferry-tv-$version-android-arm64-v8a.apk", "32 位" to "trackferry-tv-$version-android-armeabi-v7a.apk")),
                Download("飞牛 NAS", "应用中心直接装", listOf("x86" to "trackferry-$version-fnos-x86.fpk", "ARM" to "trackferry-$version-fnos-arm.fpk")),
            ).forEach { (title, note, files) ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(layout.dockBottomMarginDp)).background(palette.elevated.copy(alpha = 0.5f))
                    .padding(horizontal = layout.dockBottomMarginDp, vertical = layout.playerCoverRadiusDp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, color = palette.inkBright, fontSize = sizes.body, fontWeight = FontWeight.Medium)
                        Text(note, color = palette.ink3, fontSize = sizes.micro, lineHeight = sizes.microLineHeight)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(layout.sheetHandleHeightDp)) {
                        files.forEach { (label, file) ->
                            Text("↓ $label", color = palette.ink, fontSize = sizes.micro, fontWeight = FontWeight.Medium,
                                modifier = Modifier.clip(RoundedCornerShape(layout.playerCoverRadiusDp)).background(palette.elevated2)
                                    .clickable { openExternalUrl(context, "$base/$file") }
                                    .padding(horizontal = layout.playerCoverRadiusDp, vertical = layout.sheetHandleHeightDp))
                        }
                    }
                }
            }
            Text("升级服务端前建议先备份数据目录。Windows 首次安装若提示「已保护你的电脑」，核对来源后点「更多信息」→「仍要运行」。电视盒子拿不准就装 32 位。",
                color = palette.ink3, fontSize = sizes.micro, lineHeight = sizes.captionLineHeight)
        }
    }
    SettingThinDivider()
    FundingAndCrewSection(funding = funding, onOpenPartners = openPartners)
    SettingThinDivider()
    Row(Modifier.fillMaxWidth().clickable { openExternalUrl(context, GITHUB_AUTHOR_URL) }.padding(top = layout.dockCapsulePaddingDp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text("Crafted by ", color = palette.ink3, fontSize = sizes.micro)
        Text("madrays ↗", color = palette.ink2, fontSize = sizes.micro, fontWeight = FontWeight.Medium)
    }
}

private data class SettingsSnapshot(
    val libraryLoaded: Boolean = false,
    val xiaomiLoaded: Boolean = false,
    val feiniuLinked: Boolean = false,
    val feiniuServing: Boolean = false,
    val feiniuUrl: String = "",
    val feiniuServerName: String = "",
    val feiniuUser: String = "",
    val feiniuVersion: String = "",
    val feiniuLinkedAt: String = "",
    val feiniuLastScan: String = "",
    val feiniuTracks: Int? = null,
    val feiniuSyncInterval: String = "每 6 小时",
    val navidromeLinked: Boolean = false,
    val navidromeServing: Boolean = false,
    val navidromeUrl: String = "",
    val navidromeUser: String = "",
    val jellyfinLinked: Boolean = false,
    val jellyfinServing: Boolean = false,
    val jellyfinUrl: String = "",
    val jellyfinUser: String = "",
    val embyLinked: Boolean = false,
    val embyServing: Boolean = false,
    val embyUrl: String = "",
    val embyUser: String = "",
    val folderServing: Boolean = false,
    val folderTracks: Int? = null,
    val folderWhy: String = "",
    val folderScanInterval: String = "每 6 小时",
    val serverArtistCount: Int = 0,
    val customLibOrder: List<String> = listOf("feiniu", "navidrome", "jellyfin", "emby", "files"),
    val listsHome: String = "local",
    val castMp3: Boolean = false,
    val onlineQuality: String = "high",
    val qualitySpeakers: List<Triple<String, String, Boolean>> = emptyList(),
    val xiaomiLinked: Boolean = false,
    val xiaomiUserId: String = "",
    val xiaomiLinkedAt: String = "",
    val xiaomiTokenNote: String = "",
    val xiaomiLastPoll: String = "",
    val savedStreamUrl: String = "",
    val streamUrlFrom: String = "",
)

private fun settingsScopeOf(config: ServerConfig): String =
    config.serverId.ifBlank { config.lanUrl.ifBlank { config.wanUrl } }.hashCode().toString()

private object SettingsSnapshotCache {
    private val cache = mutableMapOf<String, SettingsSnapshot>()

    @Synchronized
    fun get(scope: String): SettingsSnapshot? = cache[scope]

    @Synchronized
    fun update(scope: String, transform: (SettingsSnapshot) -> SettingsSnapshot) {
        cache[scope] = transform(cache[scope] ?: SettingsSnapshot())
    }
}

@Composable
fun SettingsSubPage(
    performanceTier: PerformanceTier,
    serverConfig: ServerConfig,
    routeStatus: RouteStatus,
    discoveredServers: List<DiscoveredServer>,
    simulation: SandboxSimulationState,
    cacheUsedMb: Int,
    onSelectPerformanceTier: (PerformanceTier) -> Unit,
    onUpdateServerConfig: (ServerConfig) -> Unit,
    onRunRouteProbe: () -> Unit,
    onStartDiscovery: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenEqSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onUpdateSimulation: ((SandboxSimulationState) -> SandboxSimulationState) -> Unit,
    /** 从“关联账号”进来：停在小爱音箱一组，小米账号那一项展开着。 */
    linkXiaomi: Boolean = false,
    /** 一进来停在哪一组，如从“更多”点“关于”进来。 */
    startGroup: String? = null,
    onBack: () -> Unit,
) {
    val palette = LocalPalette.current
    val ctx = LocalContext.current
    val app = ctx.applicationContext as? TrackFerryApp
    val currentMe by (app?.currentMe?.collectAsState() ?: remember { mutableStateOf(com.trackferry.nativeapp.model.ClientMeInfo()) })
    val canSettings = currentMe.canSettings
    LaunchedEffect(app, serverConfig.deviceToken) { app?.refreshCurrentMe() }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    // 提示、忙态和已确认值都跟着服务器走，换了服务器就从头来
    val libraryScope = settingsScopeOf(serverConfig)
    var neteaseLinked by remember { mutableStateOf(false) }
    var neteaseVip by remember { mutableStateOf(false) } // 会员，且登录没有失效
    var neteasePreferVip by remember { mutableStateOf(true) }
    var neteasePreferSaving by remember(libraryScope) { mutableStateOf(false) }
    fun readNeteaseVip(account: JSONObject?) {
        neteaseVip = account?.optBoolean("vip") == true && !account.optBoolean("expired")
        neteasePreferVip = account?.optBoolean("prefer_vip", true) ?: true
    }
    var neteaseUser by remember { mutableStateOf("") }
    var updateProxySaved by remember { mutableStateOf("") }
    var updatePackaged by remember { mutableStateOf(false) }
    var updateEarly by remember { mutableStateOf(false) }
    var editingHookId by remember { mutableStateOf<String?>(null) }
    var confirmDeleteHookId by remember { mutableStateOf<String?>(null) }
    var hookSecretBanner by remember(libraryScope) { mutableStateOf<String?>(null) }
    var expandedLogSeq by remember { mutableStateOf<Int?>(null) }
    var updateProxyOpen by remember { mutableStateOf(false) }
    var updateProxyDraft by remember { mutableStateOf("") }
    var updateProxyMsg by remember(libraryScope) { mutableStateOf<String?>(null) }

    val cacheStatsState = app?.audioCacheManager?.cacheStats?.collectAsState()
    val cacheStats = cacheStatsState?.value
    val libraryState = app?.repository?.library?.collectAsState()
    val library = libraryState?.value

    // 所有设置卡片默认收起，单行展示要点（完全对齐 Setting.tsx）
    val expandedMap = remember { mutableStateMapOf<String, Boolean>().apply { if (linkXiaomi) listOf("deck_speaker_link", "xiaomi").forEach { put(it, true) } } }
    val isExpanded: (String) -> Boolean = { id -> expandedMap[id] == true }
    val toggleCard: (String) -> Unit = { id ->
        app?.haptics?.lightTick()
        expandedMap[id] = !(expandedMap[id] == true)
    }
    var logsSheetOpen by remember { mutableStateOf(false) }
    var backupSheetOpen by remember { mutableStateOf(false) }
    var logQuery by remember { mutableStateOf("") }

    // ── 分组 0：客户端连接 状态 ──
    var lanDraft by remember(serverConfig.lanUrl) { mutableStateOf(serverConfig.lanUrl) }
    var wanDraft by remember(serverConfig.wanUrl) { mutableStateOf(serverConfig.wanUrl) }
    var pairCode by remember { mutableStateOf<String?>(null) }
    var authNotice by remember { mutableStateOf<String?>(null) }

    // ── 分组 1：曲库 状态（对齐 Account.tsx + Feiniu.tsx + LibraryServer.tsx + Folder.tsx + LibraryOrder.tsx + ListsSettings.tsx）──
    val defaultTrackCount = library?.totalTracks() ?: 0
    val defaultArtistCount = library?.totalArtists() ?: 0
    val liveMode = AdminApiHelper.isLive(app)
    val libraryPrefs = remember(ctx) { ctx.getSharedPreferences("library-visibility", android.content.Context.MODE_PRIVATE) }
    val previousLibraries = remember(libraryScope) { libraryPrefs.getStringSet(libraryScope, null)?.toSet() }
    val cached = remember(libraryScope, liveMode) { if (liveMode) SettingsSnapshotCache.get(libraryScope) else null }
    var libraryReported by remember(libraryScope, liveMode) { mutableStateOf(cached?.libraryLoaded == true || !liveMode) }
    var libraryLoadFinished by remember(libraryScope, liveMode) { mutableStateOf(cached?.libraryLoaded == true || !liveMode) }
    var xiaomiReported by remember(libraryScope, liveMode) { mutableStateOf(cached?.xiaomiLoaded == true || !liveMode) }

    // 同时开着几个来源时，文件夹自己的歌数；只开文件夹时为 null，就是整个曲库的歌数
    var folderTracks by remember(libraryScope, liveMode) { mutableStateOf(cached?.folderTracks) }
    var serverArtistCount by remember(libraryScope, liveMode) { mutableIntStateOf(cached?.serverArtistCount ?: 0) }

    // 飞牛音乐（无真实连接时保持干净状态，不编造假内网 IP 与假账号）
    var feiniuLinked by remember(libraryScope, liveMode) { mutableStateOf(cached?.feiniuLinked ?: (previousLibraries?.contains("feiniu") == true)) }
    var feiniuServing by remember(libraryScope, liveMode) { mutableStateOf(cached?.feiniuServing ?: (previousLibraries?.contains("feiniu") == true)) }
    var feiniuUrl by remember(libraryScope, liveMode) { mutableStateOf(cached?.feiniuUrl.orEmpty()) }
    var feiniuServerName by remember(libraryScope, liveMode) { mutableStateOf(cached?.feiniuServerName.orEmpty()) }
    var feiniuUser by remember(libraryScope, liveMode) { mutableStateOf(cached?.feiniuUser.orEmpty()) }
    var feiniuVersion by remember(libraryScope, liveMode) { mutableStateOf(cached?.feiniuVersion.orEmpty()) }
    var feiniuLinkedAt by remember(libraryScope, liveMode) { mutableStateOf(cached?.feiniuLinkedAt.orEmpty()) }
    var feiniuLastScan by remember(libraryScope, liveMode) { mutableStateOf(cached?.feiniuLastScan.orEmpty()) }
    val feiniuDiscovered = remember { mutableStateListOf<Triple<String, String, Boolean>>() } // base, label, gate
    var feiniuDiscovering by remember(libraryScope) { mutableStateOf(false) }
    var feiniuTracks by remember(libraryScope, liveMode) { mutableIntStateOf(cached?.feiniuTracks ?: defaultTrackCount) }
    var folderWhy by remember(libraryScope, liveMode) { mutableStateOf(cached?.folderWhy.orEmpty()) }
    val extraUi = remember(libraryScope, serverConfig.deviceToken, serverConfig.isSandboxMode) {
        SettingsExtraUiState(app?.networkRepository?.ListSession())
    }
    val qualityWrites = remember(libraryScope, currentMe.userId, canSettings) { QualityWrites() }
    var xiaomiLinkedAt by remember(libraryScope, liveMode) { mutableStateOf(cached?.xiaomiLinkedAt.orEmpty()) }
    var xiaomiTokenNote by remember(libraryScope, liveMode) { mutableStateOf(cached?.xiaomiTokenNote.orEmpty()) }
    var xiaomiLastPoll by remember(libraryScope, liveMode) { mutableStateOf(cached?.xiaomiLastPoll.orEmpty()) }
    var storageSongsPlace by remember { mutableStateOf("data") }
    var storageSongsCanCache by remember { mutableStateOf(false) }
    var storageTranscodePlace by remember { mutableStateOf("data") }
    var storageTranscodeCanCache by remember { mutableStateOf(false) }
    var storageCacheDir by remember { mutableStateOf("") }
    val acquirePlaces = remember { mutableStateListOf<QuadAcquirePlace>() }
    val acquireTasks = remember { mutableStateListOf<AcquireTaskItem>() }
    var showAcquireQueueDialog by remember { mutableStateOf(false) }
    var selectedAcquireTaskId by remember { mutableStateOf<String?>(null) }
    var acquireQueueBusy by remember(libraryScope) { mutableStateOf(false) }
    var acquireQueueMsg by remember(libraryScope) { mutableStateOf<String?>(null) }
    var acquireStatusReady by remember { mutableStateOf<Boolean?>(null) }
    var acquireEffectiveDir by remember { mutableStateOf("") }
    var acquireStatusError by remember { mutableStateOf("") }

    var feiniuSyncInterval by remember(libraryScope, liveMode) { mutableStateOf(cached?.feiniuSyncInterval ?: "每 6 小时") }
    var feiniuEditing by remember { mutableStateOf(false) }
    var feiniuConfirmUnlink by remember { mutableStateOf(false) }
    var feiniuDraftUrl by remember { mutableStateOf("") }
    var feiniuDraftUser by remember { mutableStateOf("") }
    var feiniuDraftPw by remember { mutableStateOf("") }
    var feiniuShowCode by remember { mutableStateOf(false) }
    var feiniuDraftCode by remember { mutableStateOf("") }
    var feiniuSyncing by remember(libraryScope) { mutableStateOf(false) }
    var feiniuNotice by remember(libraryScope) { mutableStateOf<String?>(null) }
    var unlinkingLibKind by remember(libraryScope) { mutableStateOf<String?>(null) }

    // Navidrome / Jellyfin / Emby（默认未连接，若上次已启用则先按缓存值占位避免首屏闪烁）
    var navidromeLinked by remember(libraryScope, liveMode) { mutableStateOf(cached?.navidromeLinked ?: (previousLibraries?.contains("navidrome") == true)) }
    var navidromeServing by remember(libraryScope, liveMode) { mutableStateOf(cached?.navidromeServing ?: (previousLibraries?.contains("navidrome") == true)) }
    var navidromeFormOpen by remember { mutableStateOf(false) }
    var navidromeUrl by remember(libraryScope, liveMode) { mutableStateOf(cached?.navidromeUrl.orEmpty()) }
    var navidromeUser by remember(libraryScope, liveMode) { mutableStateOf(cached?.navidromeUser.orEmpty()) }
    var navidromePw by remember { mutableStateOf("") }
    var navidromeConfirmUnlink by remember { mutableStateOf(false) }
    var navidromeNotice by remember(libraryScope) { mutableStateOf<String?>(null) }

    var jellyfinLinked by remember(libraryScope, liveMode) { mutableStateOf(cached?.jellyfinLinked ?: (previousLibraries?.contains("jellyfin") == true)) }
    var jellyfinServing by remember(libraryScope, liveMode) { mutableStateOf(cached?.jellyfinServing ?: (previousLibraries?.contains("jellyfin") == true)) }
    var jellyfinFormOpen by remember { mutableStateOf(false) }
    var jellyfinUrl by remember(libraryScope, liveMode) { mutableStateOf(cached?.jellyfinUrl.orEmpty()) }
    var jellyfinByKey by remember { mutableStateOf(false) }
    var jellyfinUser by remember(libraryScope, liveMode) { mutableStateOf(cached?.jellyfinUser.orEmpty()) }
    var jellyfinSecret by remember { mutableStateOf("") }
    var jellyfinConfirmUnlink by remember { mutableStateOf(false) }
    var jellyfinNotice by remember(libraryScope) { mutableStateOf<String?>(null) }

    var embyLinked by remember(libraryScope, liveMode) { mutableStateOf(cached?.embyLinked ?: (previousLibraries?.contains("emby") == true)) }
    var embyServing by remember(libraryScope, liveMode) { mutableStateOf(cached?.embyServing ?: (previousLibraries?.contains("emby") == true)) }
    var embyFormOpen by remember { mutableStateOf(false) }
    var embyUrl by remember(libraryScope, liveMode) { mutableStateOf(cached?.embyUrl.orEmpty()) }
    var embyByKey by remember { mutableStateOf(false) }
    var embyUser by remember(libraryScope, liveMode) { mutableStateOf(cached?.embyUser.orEmpty()) }
    var embySecret by remember { mutableStateOf("") }
    var embyConfirmUnlink by remember { mutableStateOf(false) }
    var embyNotice by remember(libraryScope) { mutableStateOf<String?>(null) }

    // 音乐文件夹
    var folderServing by remember(libraryScope, liveMode) { mutableStateOf(cached?.folderServing ?: (previousLibraries?.contains("files") == true)) }
    var folderScanInterval by remember(libraryScope, liveMode) { mutableStateOf(cached?.folderScanInterval ?: "每 6 小时") }

    // 更多曲库折叠 & 来源顺序
    var showMoreLibraries by remember { mutableStateOf(false) }
    val activeLibraryKeys = buildList {
        if (feiniuServing) add("feiniu")
        if (navidromeServing) add("navidrome")
        if (jellyfinServing) add("jellyfin")
        if (embyServing) add("emby")
        if (folderServing) add("files")
    }
    val customLibOrder = remember(libraryScope, liveMode) {
        mutableStateListOf<String>().apply {
            addAll(cached?.customLibOrder ?: listOf("feiniu", "navidrome", "jellyfin", "emby", "files"))
        }
    }
    val visibleLibraries = if (libraryReported || previousLibraries == null) activeLibraryKeys.toSet() else previousLibraries
    val effectiveOrder = customLibOrder.filter { it in visibleLibraries }
    LaunchedEffect(libraryScope, libraryReported, activeLibraryKeys) {
        if (libraryReported && canSettings) libraryPrefs.edit().putStringSet(libraryScope, activeLibraryKeys.toSet()).apply()
    }

    // 收藏和歌单（对齐 ListsSettings.tsx）
    var listsHome by remember(libraryScope, liveMode) { mutableStateOf(cached?.listsHome ?: "local") } // "local" | "server"
    var pendingListsHome by remember { mutableStateOf<String?>(null) }
    var listsCopiedMsg by remember(libraryScope) { mutableStateOf<String?>(null) }
    val hasActiveServerLib = feiniuServing || navidromeServing || jellyfinServing || embyServing

    // ── 分组 2：播放 —— 音质（对齐 QualityCard.tsx，持久化至 AppPreferences）──
    var webBitrate by remember { mutableIntStateOf(app?.preferences?.loadWebBitrate() ?: 0) } // 0=原文件, 320, 192, 128
    var webCodec by remember { mutableStateOf(app?.preferences?.loadWebCodec() ?: "aac") } // "mp3" | "aac"
    var castMp3 by remember(libraryScope, liveMode) { mutableStateOf(cached?.castMp3 ?: false) }
    val qualitySpeakers = remember(libraryScope, liveMode) {
        mutableStateListOf<Triple<String, String, Boolean>>().apply {
            cached?.qualitySpeakers?.let(::addAll)
        }
    }
    var onlineQuality by remember(libraryScope, liveMode) { mutableStateOf(cached?.onlineQuality ?: "high") } // "high" | "standard"

    // ── 分组 3：小爱音箱 状态（对齐 Account.tsx + AddressCard.tsx + Listening.tsx + Playing.tsx）──
    var xiaomiLinked by remember(libraryScope, liveMode) { mutableStateOf(cached?.xiaomiLinked ?: false) }
    var xiaomiUserId by remember(libraryScope, liveMode) { mutableStateOf(cached?.xiaomiUserId.orEmpty()) }
    var confirmUnlinkXiaomi by remember { mutableStateOf(false) }
    var xiaomiNotice by remember(libraryScope) { mutableStateOf<String?>(null) }

    var savedStreamUrl by remember(libraryScope, liveMode, serverConfig.lanUrl) {
        mutableStateOf(cached?.savedStreamUrl?.takeIf { it.isNotBlank() } ?: serverConfig.lanUrl)
    }
    var draftStreamUrl by remember(savedStreamUrl) { mutableStateOf(savedStreamUrl) }
    var streamUrlFrom by remember(libraryScope, liveMode) { mutableStateOf(cached?.streamUrlFrom.orEmpty()) }
    var streamUrlTesting by remember(libraryScope) { mutableStateOf(false) }
    var streamUrlResult by remember(libraryScope) { mutableStateOf<Pair<Boolean, String>?>(null) }

    // 离开设置页时把最新首屏摘要写入内存快照，避免下次进设置时开关和状态闪烁跳动
    DisposableEffect(libraryScope, liveMode) {
        onDispose {
            if (liveMode && (libraryReported || xiaomiReported)) {
                SettingsSnapshotCache.update(libraryScope) { old ->
                    old.copy(
                        libraryLoaded = old.libraryLoaded || libraryReported,
                        xiaomiLoaded = old.xiaomiLoaded || xiaomiReported,
                        feiniuLinked = feiniuLinked,
                        feiniuServing = feiniuServing,
                        feiniuUrl = feiniuUrl,
                        feiniuServerName = feiniuServerName,
                        feiniuUser = feiniuUser,
                        feiniuVersion = feiniuVersion,
                        feiniuLinkedAt = feiniuLinkedAt,
                        feiniuLastScan = feiniuLastScan,
                        feiniuTracks = feiniuTracks,
                        feiniuSyncInterval = feiniuSyncInterval,
                        navidromeLinked = navidromeLinked,
                        navidromeServing = navidromeServing,
                        navidromeUrl = navidromeUrl,
                        navidromeUser = navidromeUser,
                        jellyfinLinked = jellyfinLinked,
                        jellyfinServing = jellyfinServing,
                        jellyfinUrl = jellyfinUrl,
                        jellyfinUser = jellyfinUser,
                        embyLinked = embyLinked,
                        embyServing = embyServing,
                        embyUrl = embyUrl,
                        embyUser = embyUser,
                        folderServing = folderServing,
                        folderTracks = folderTracks,
                        folderWhy = folderWhy,
                        folderScanInterval = folderScanInterval,
                        serverArtistCount = serverArtistCount,
                        customLibOrder = customLibOrder.toList(),
                        listsHome = listsHome,
                        castMp3 = castMp3,
                        onlineQuality = onlineQuality,
                        qualitySpeakers = qualitySpeakers.toList(),
                        xiaomiLinked = xiaomiLinked,
                        xiaomiUserId = xiaomiUserId,
                        xiaomiLinkedAt = xiaomiLinkedAt,
                        xiaomiTokenNote = xiaomiTokenNote,
                        xiaomiLastPoll = xiaomiLastPoll,
                        savedStreamUrl = savedStreamUrl,
                        streamUrlFrom = streamUrlFrom,
                    )
                }
            }
        }
    }

    var listenOn by remember(libraryScope) { mutableStateOf(true) }
    var listenIntervalSec by remember(libraryScope) { mutableStateOf("1 秒") }
    var listenIdleOn by remember(libraryScope) { mutableStateOf(true) }
    var listenQuietMin by remember(libraryScope) { mutableIntStateOf(10) }
    var listenIdleSec by remember(libraryScope) { mutableStateOf("6 秒") }
    var listenTogether by remember(libraryScope) { mutableStateOf(true) }
    var listenSleepOn by remember(libraryScope) { mutableStateOf(false) }
    var listenSleepFrom by remember(libraryScope) { mutableStateOf("01:00") }
    var listenSleepTo by remember(libraryScope) { mutableStateOf("07:00") }
    var listenSleepError by remember(libraryScope) { mutableStateOf<String?>(null) }

    var playingSingleRandom by remember(libraryScope) { mutableStateOf(true) }
    var playingPool by remember(libraryScope) { mutableStateOf("library") } // "library" | "favorites"
    var playingHours by remember(libraryScope) { mutableStateOf("3 小时") }

    // ── 分组 4：找歌 状态（严格对齐后端 4 个内置在线音源，不再编造 qq）──
    val onlineSources = remember(libraryScope) {
        mutableStateListOf(
            OnlineSourceItem("kuwo", "酷我", true, lastAt = null, lastMs = 0),
            OnlineSourceItem("kugou", "酷狗", true, lastAt = null, lastMs = 0),
            OnlineSourceItem("migu", "咪咕", true, lastAt = null, lastMs = 0),
            OnlineSourceItem("netease", "网易云", true, lastAt = null, lastMs = 0),
        )
    }

    var cacheSongsOn by remember { mutableStateOf(true) }
    var cachedSongsCount by remember { mutableIntStateOf(12) }
    var cachedSongsMb by remember { mutableIntStateOf(86) }
    var serverCacheLimitMb by remember { mutableIntStateOf(4096) }

    val subsonicServers = remember(libraryScope) { mutableStateListOf<SubsonicServerItem>() }
    var subsonicMax by remember { mutableIntStateOf(8) }
    var showAddSubsonic by remember { mutableStateOf(false) }
    var subNoteExpanded by remember { mutableStateOf(false) }

    // 转存（AcquireCard.tsx：默认值对齐 flat + lrc=true，路径 /data/downloads + cache）
    val acquireLayouts = remember {
        listOf(
            AcquireLayoutOption("flat", "歌手 - 歌名", "周杰伦 - 晴天.flac"),
            AcquireLayoutOption("title_first", "歌名 - 歌手", "晴天 - 周杰伦.flac"),
            AcquireLayoutOption("artist_dir", "歌手 / 歌手 - 歌名", "周杰伦/周杰伦 - 晴天.flac"),
            AcquireLayoutOption("nested", "歌手 / 专辑 / 歌手 - 歌名", "周杰伦/叶惠美/周杰伦 - 晴天.flac"),
            AcquireLayoutOption("track_nested", "歌手 / 专辑 / 曲号 - 歌名", "周杰伦/叶惠美/03 - 晴天.flac"),
        )
    }
    var acquirePlace by remember { mutableStateOf("music") }
    var acquireAutoFav by remember { mutableStateOf(true) }
    var acquireAutoPlaylist by remember { mutableStateOf(true) }
    var acquireAutoScan by remember { mutableStateOf(true) }
    var acquireQuality by remember { mutableStateOf("lossless") } // "lossless" | "high"
    var acquireDupPolicy by remember { mutableStateOf("skip") } // "skip" | "upgrade"
    var acquireLayoutId by remember { mutableStateOf("flat") }
    var acquireSubdir by remember { mutableStateOf("") }
    var acquireSubdirSaved by remember { mutableStateOf("") }
    var acquireSubdirDirty by remember { mutableStateOf(false) }
    var acquireEmbedTags by remember { mutableStateOf(true) }
    var acquireEmbedCover by remember { mutableStateOf(true) }
    var acquireAlbumCover by remember { mutableStateOf(false) }
    var acquireEmbedLyrics by remember { mutableStateOf(true) }
    var acquireLrc by remember { mutableStateOf(true) }
    var acquireScanNote by remember(libraryScope) { mutableStateOf<String?>(null) }
    var acquireSavedCount by remember { mutableIntStateOf(0) }
    var acquireSavedMb by remember { mutableIntStateOf(0) }

    // 歌曲热评（Comments.tsx）
    var commentsOn by remember(libraryScope) { mutableStateOf(true) }
    var commentsCovers by remember(libraryScope) { mutableStateOf(true) }

    // ── 分组 5：设备与安全 状态（主题状态绑定 TrackFerryApp 全局持久化，不再局部假 remember）──
    var transcodeMb by remember { mutableIntStateOf(24) }
    var coversMb by remember { mutableIntStateOf(18) }
    var thumbsMb by remember { mutableIntStateOf(9) }

    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val appThemeModeState = app?.themeMode?.collectAsState()
    val appLightPresetState = app?.lightPreset?.collectAsState()
    val appDarkPresetState = app?.darkPreset?.collectAsState()
    val themeMode = appThemeModeState?.value ?: "system"
    val lightPreset = appLightPresetState?.value?.key ?: "mist"
    val darkPreset = appDarkPresetState?.value?.key ?: "night"

    var deviceName by remember { mutableStateOf("Android 手机") }
    var deviceNameDraft by remember { mutableStateOf("Android 手机") }
    var deviceNameMsg by remember(libraryScope) { mutableStateOf<String?>(null) }

    var haEnabled by remember(libraryScope) { mutableStateOf(false) }
    var haHasToken by remember(libraryScope) { mutableStateOf(false) }
    var haConnected by remember(libraryScope) { mutableIntStateOf(0) }
    var haGeneratedToken by remember(libraryScope) { mutableStateOf<String?>(null) }
    var haAskingRotate by remember(libraryScope) { mutableStateOf(false) }
    var haCopied by remember(libraryScope) { mutableStateOf(false) }

    val hookTargets = remember(libraryScope) { mutableStateListOf<HookTargetItem>() }
    var addingHookProvider by remember { mutableStateOf<String?>(null) }
    var hookDraftUrl by remember { mutableStateOf("") }
    var hookDraftToken by remember { mutableStateOf("") }
    var hookDraftChat by remember { mutableStateOf("") }
    var hookDraftThread by remember { mutableStateOf("") }
    var hookDraftSigning by remember { mutableStateOf("") }
    var hookDraftKeyword by remember { mutableStateOf("") }
    var hookDraftName by remember { mutableStateOf("") }
    var hookFormError by remember(libraryScope) { mutableStateOf<String?>(null) }
    val hookDraftEvents = remember { mutableStateListOf("song.failed", "song.missing", "list.sync_failed") }
    var hookHelpExpanded by remember { mutableStateOf(false) }

    var logLevelFilter by remember { mutableStateOf("") }
    var logPaused by remember { mutableStateOf(false) }
    var diagToast by remember { mutableStateOf<String?>(null) }
    val logTopics = remember { mutableStateListOf<String>() }
    val logEntries = remember {
        demoSeed(app) { listOf(
            LogRowItem(4, "18:45:12", "info", "路由就绪 · ${routeStatus.kind.label} (${routeStatus.latencyMs}ms)"),
            LogRowItem(3, "18:44:50", "info", "曲库同步完成 · 共 $defaultTrackCount 首曲目"),
            LogRowItem(2, "18:42:08", "debug", "在线音源检查 · 酷我 186ms"),
            LogRowItem(1, "18:40:01", "info", "音频缓存目录挂载完成 · 上限 ${serverConfig.cacheLimitMb} MB"),
        ) }
    }

    var backupToast by remember { mutableStateOf<String?>(null) }

    // ── 分组 6：关于 状态（对齐 Account.tsx About）──
    var serverVersionText by remember { mutableStateOf(BuildConfig.VERSION_NAME) }

    fun parseLogRow(row: JSONObject, fallbackSeq: Int): LogRowItem {
        val ts = row.optString("time").let { if (it.length >= 19) it.substring(11, 19) else it }
        val topic = row.optString("topic").trim()
        val msg = row.optString("msg").ifBlank { row.optString("message", "") }
        val attrsMap = linkedMapOf<String, String>()
        row.optJSONObject("attrs")?.let { a ->
            val keys = a.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                attrsMap[k] = a.opt(k)?.toString().orEmpty()
            }
        }
        return LogRowItem(
            seq = row.optInt("seq", fallbackSeq),
            time = ts.ifBlank { "--:--:--" },
            level = row.optString("level", "info").lowercase(),
            message = if (topic.isNotBlank() && !msg.startsWith(topic)) "$topic　$msg" else msg,
            attrs = attrsMap, topic = topic,
        )
    }

    fun parseServerLogs(obj: JSONObject) {
        val arr = obj.optJSONArray("entries") ?: obj.optJSONArray("logs") ?: return
        val topicsSet = linkedSetOf<String>()
        val parsed = buildList {
            for (i in 0 until arr.length()) {
                val row = arr.optJSONObject(i) ?: continue
                val topic = row.optString("topic").trim()
                if (topic.isNotBlank()) topicsSet.add(topic)
                add(parseLogRow(row, i + 1))
            }
        }
        // 后端已按最新在前返回，绝不再二次 reversed()
        logEntries.clear()
        logEntries.addAll(parsed)
        logTopics.clear()
        logTopics.addAll(topicsSet)
    }

    fun parseSecMs(label: String): Long {
        val sec = label.removeSuffix(" 秒").trim().toDoubleOrNull() ?: 1.0
        return (sec * 1000.0).toLong()
    }

    fun formatSecLabel(ms: Long): String {
        val sec = ms / 1000.0
        return if (sec % 1.0 == 0.0) "${sec.toInt()} 秒" else "$sec 秒"
    }

    fun currentListening() = ListeningPrefsValues(
        on = listenOn,
        intervalLabel = listenIntervalSec,
        idleOn = listenIdleOn,
        quietMin = listenQuietMin,
        idleLabel = listenIdleSec,
        together = listenTogether,
        sleepOn = listenSleepOn,
        sleepFrom = listenSleepFrom,
        sleepTo = listenSleepTo,
    )

    fun applyListening(v: ListeningPrefsValues) {
        listenOn = v.on
        listenIntervalSec = v.intervalLabel
        listenIdleOn = v.idleOn
        listenQuietMin = v.quietMin
        listenIdleSec = v.idleLabel
        listenTogether = v.together
        listenSleepOn = v.sleepOn
        listenSleepFrom = v.sleepFrom
        listenSleepTo = v.sleepTo
    }

    // 整轮写入沿用这组设置的登录会话，每笔发送前都核对。
    suspend fun putSettings(path: String, body: JSONObject): Result<JSONObject> =
        if (app?.serverConfig?.value?.let(::settingsScopeOf) != libraryScope) Result.failure(IllegalStateException("服务器已切换"))
        else AdminApiHelper.requestJson(app, "PUT", path, body, session = extraUi.session)

    suspend fun readListening() = extraUi.listeningWrites.load({ AdminApiHelper.requestJson(app, "GET", "/api/listening") }) { obj ->
        extraUi.clock = obj.optJSONObject("clock")
        listenOn = obj.optBoolean("listen", listenOn)
        obj.optLong("interval_ms", 0L).takeIf { it > 0L }?.let { listenIntervalSec = formatSecLabel(it) }
        listenIdleOn = obj.optBoolean("idle", listenIdleOn)
        obj.optInt("quiet_min", 0).takeIf { it > 0 }?.let { listenQuietMin = it }
        obj.optLong("idle_ms", 0L).takeIf { it > 0L }?.let { listenIdleSec = formatSecLabel(it) }
        listenTogether = obj.optBoolean("together", listenTogether)
        listenSleepOn = obj.optBoolean("sleep", listenSleepOn)
        obj.optString("sleep_from").takeIf { it.length == 5 }?.let { listenSleepFrom = it }
        obj.optString("sleep_to").takeIf { it.length == 5 }?.let { listenSleepTo = it }
        currentListening()
    }

    fun saveListening(next: ListeningPrefsValues) {
        val writes = extraUi.listeningWrites
        val live = AdminApiHelper.isLive(app)
        if (live && !writes.offer(next)) return
        applyListening(next)
        extraUi.listenError = null
        if (!live) return
        scope.launch {
            // 离开页面也要把最后一次选择发完
            val done = withContext(NonCancellable) {
                writes.drain { v ->
                    val intervalMs = parseSecMs(v.intervalLabel)
                    putSettings(
                        "/api/listening",
                        JSONObject()
                            .put("listen", v.on)
                            .put("interval_ms", intervalMs)
                            .put("idle", v.idleOn)
                            .put("quiet_min", v.quietMin)
                            .put("idle_ms", maxOf(parseSecMs(v.idleLabel), intervalMs))
                            .put("together", v.together)
                            .put("sleep", v.sleepOn)
                            .put("sleep_from", v.sleepFrom)
                            .put("sleep_to", v.sleepTo),
                    )
                }
            } ?: return@launch
            extraUi.listenError = done.error?.let { err ->
                applyListening(done.confirmed)
                err.message?.takeIf { it.isNotBlank() } ?: "听歌识别设置没有保存，请重试"
            }
        }
    }

    fun currentPlaying() = PlayingPrefsValues(playingSingleRandom, playingPool, playingHours)

    fun applyPlaying(v: PlayingPrefsValues) {
        playingSingleRandom = v.singleRandom
        playingPool = v.pool
        playingHours = v.hoursLabel
    }

    suspend fun readPlaying() = extraUi.playingWrites.load({ AdminApiHelper.requestJson(app, "GET", "/api/playing") }) { obj ->
        playingSingleRandom = obj.optBoolean("single", playingSingleRandom)
        obj.optString("pool").takeIf { it.isNotBlank() }?.let { playingPool = it }
        val h = obj.optInt("hours", -1)
        if (h >= 0) playingHours = if (h == 0) "不限" else "$h 小时"
        currentPlaying()
    }

    fun savePlaying(next: PlayingPrefsValues) {
        val writes = extraUi.playingWrites
        val live = AdminApiHelper.isLive(app)
        if (live && !writes.offer(next)) return
        applyPlaying(next)
        extraUi.playingError = null
        if (!live) return
        scope.launch {
            val done = withContext(NonCancellable) {
                writes.drain { v ->
                    val hours = if (v.hoursLabel == "不限") 0 else v.hoursLabel.removeSuffix(" 小时").trim().toIntOrNull() ?: 3
                    putSettings("/api/playing", JSONObject().put("single", v.singleRandom).put("pool", v.pool).put("hours", hours))
                }
            } ?: return@launch
            extraUi.playingError = done.error?.let { err ->
                applyPlaying(done.confirmed)
                err.message?.takeIf { it.isNotBlank() } ?: "连续播放设置没有保存，请重试"
            }
        }
    }

    fun applyComments(v: CommentsPrefsValues) {
        commentsOn = v.on
        commentsCovers = v.covers
    }

    suspend fun readComments() = extraUi.commentsWrites.load({ AdminApiHelper.requestJson(app, "GET", "/api/comments/settings") }) { obj ->
        CommentsPrefsValues(obj.optBoolean("on", commentsOn), obj.optBoolean("covers", commentsCovers)).also(::applyComments)
    }

    fun saveComments(next: CommentsPrefsValues) {
        val writes = extraUi.commentsWrites
        val live = AdminApiHelper.isLive(app)
        if (live && !writes.offer(next)) return
        applyComments(next)
        extraUi.commentsError = null
        if (!live) return
        scope.launch {
            val done = withContext(NonCancellable) {
                writes.drain { v ->
                    putSettings("/api/comments/settings", JSONObject().put("on", v.on).put("covers", v.covers))
                        .onSuccess { app?.networkRepository?.clearCommentsCache() }
                }
            } ?: return@launch
            extraUi.commentsError = done.error?.let { err ->
                applyComments(done.confirmed)
                err.message?.takeIf { it.isNotBlank() } ?: "歌曲热评设置没有保存，请重试"
            }
        }
    }

    suspend fun readHome() {
        val seen = if (extraUi.haBusy) -1L else extraUi.homeWrites.latest()
        AdminApiHelper.requestJson(app, "GET", "/api/home").onSuccess { obj ->
            if (!extraUi.homeWrites.isCurrent(seen)) return@onSuccess
            haEnabled = obj.optBoolean("enabled", haEnabled)
            haHasToken = obj.optBoolean("has_token", haHasToken)
            haConnected = obj.optInt("connected", 0)
            extraUi.haKnown = true
        }
    }

    fun applyAcquireOverview(obj: JSONObject, tasksOnly: Boolean = false) {
        if (!tasksOnly) {
            obj.optJSONObject("settings")?.let { st ->
                extraUi.acquireWrites.confirm(JSONObject(st.toString()))
                extraUi.acquireKnown = true
                extraUi.acquireReadError = null
                st.optString("place").takeIf { it.isNotBlank() }?.let { acquirePlace = it }
                acquireAutoFav = st.optBoolean("auto_favorite", acquireAutoFav)
                acquireAutoPlaylist = st.optBoolean("auto_playlist", acquireAutoPlaylist)
                acquireAutoScan = st.optBoolean("auto_scan", acquireAutoScan)
                st.optString("prefer_quality").takeIf { it.isNotBlank() }?.let { acquireQuality = it }
                st.optString("duplicate_policy").takeIf { it.isNotBlank() }?.let { acquireDupPolicy = it }
                st.optString("layout").takeIf { it.isNotBlank() }?.let { acquireLayoutId = it }
                val remoteSubdir = st.optString("subdir", "")
                acquireSubdirSaved = remoteSubdir
                if (!acquireSubdirDirty) {
                    acquireSubdir = remoteSubdir
                }
                acquireEmbedTags = st.optBoolean("embed_tags", acquireEmbedTags)
                acquireEmbedCover = st.optBoolean("embed_cover", acquireEmbedCover)
                acquireAlbumCover = st.optBoolean("save_album_cover", acquireAlbumCover)
                acquireEmbedLyrics = st.optBoolean("embed_lyrics", acquireEmbedLyrics)
                acquireLrc = st.optBoolean("lrc", acquireLrc)
            }
        }
        obj.optJSONObject("status")?.let { st ->
            extraUi.acquireStatus = st
            if (st.has("ready")) acquireStatusReady = st.optBoolean("ready", false)
            acquireEffectiveDir = st.optString("effective_dir").ifBlank { st.optString("dir") }
            acquireStatusError = st.optString("error")
            acquireSavedCount = st.optInt("downloaded_files", st.optInt("files", 0))
            acquireSavedMb = (st.optLong("downloaded_bytes", st.optLong("bytes", 0L)) / (1024L * 1024L)).toInt()
            val plArr = st.optJSONArray("places")
            if (plArr != null) {
                acquirePlaces.clear()
                for (i in 0 until plArr.length()) {
                    val p = plArr.optJSONObject(i) ?: continue
                    val id = p.optString("id").ifBlank { continue }
                    val label = p.optString("label").ifBlank { id }
                    val root = p.optString("root")
                    val says = p.optString("says")
                    val ok = p.optBoolean("mounted", true) && p.optBoolean("writable", true)
                    acquirePlaces.add(QuadAcquirePlace(id, label, root, says, ok, p.optBoolean("mounted", true), p.optLong("free_bytes")))
                }
            }
        }
        parseAcquireTasksJson(obj)?.let { parsed ->
            acquireTasks.clear()
            acquireTasks.addAll(parsed)
        }
    }

    suspend fun readAcquire() {
        extraUi.acquireReadError = null
        extraUi.acquireWrites.load({
            AdminApiHelper.requestJson(app, "GET", "/api/acquire").mapCatching {
                check(it.optJSONObject("settings") != null) { "读取转存设置失败" }
                it
            }
        }) { obj ->
            applyAcquireOverview(obj)
            obj.getJSONObject("settings")
        }
        extraUi.acquireReadError = extraUi.acquireWrites.readError
    }

    fun refreshAcquireOverview(onDone: ((String?) -> Unit)? = null) {
        if (!AdminApiHelper.isLive(app)) {
            onDone?.invoke(null)
            return
        }
        scope.launch {
            AdminApiHelper.requestJson(app, "GET", "/api/acquire")
                .onSuccess { obj ->
                    applyAcquireOverview(obj, tasksOnly = true)
                    onDone?.invoke(null)
                }
                .onFailure { err ->
                    onDone?.invoke(err.message ?: "刷新转存队列失败")
                }
        }
    }

    fun retryAcquireTasks(taskId: String = "", closeDetailOnSuccess: Boolean = false) {
        if (acquireQueueBusy) return
        if (!AdminApiHelper.isLive(app)) {
            val updated = acquireTasks.map { t ->
                if (t.isFailed && (taskId.isBlank() || t.id == taskId)) {
                    t.copy(status = "queued", message = "", updatedMs = System.currentTimeMillis())
                } else t
            }
            acquireTasks.clear()
            acquireTasks.addAll(sortAcquireTasks(updated))
            acquireQueueMsg = if (taskId.isBlank()) "已重新排队失败任务（演示）" else "已重新排队这首歌（演示）"
            if (closeDetailOnSuccess) selectedAcquireTaskId = null
            return
        }
        acquireQueueBusy = true
        acquireQueueMsg = null
        scope.launch {
            val body = JSONObject().apply {
                if (taskId.isNotBlank()) put("id", taskId)
            }
            AdminApiHelper.requestJson(app, "POST", "/api/acquire/tasks/retry", body)
                .onSuccess { res ->
                    res.optJSONObject("overview")?.let { applyAcquireOverview(it, tasksOnly = true) } ?: refreshAcquireOverview()
                    val msg = if (taskId.isBlank()) "已重新排队失败任务" else "已重新排队这首歌"
                    acquireQueueMsg = msg
                    acquireScanNote = msg
                    if (closeDetailOnSuccess) selectedAcquireTaskId = null
                }
                .onFailure { err ->
                    val msg = err.message ?: "重试失败"
                    acquireQueueMsg = msg
                    acquireScanNote = msg
                }
            acquireQueueBusy = false
        }
    }

    fun clearFinishedAcquireTasks() {
        if (acquireQueueBusy) return
        if (!AdminApiHelper.isLive(app)) {
            val kept = acquireTasks.filter { it.isActive }
            acquireTasks.clear()
            acquireTasks.addAll(kept)
            acquireQueueMsg = "已清理已完成记录（演示）"
            if (selectedAcquireTaskId != null && acquireTasks.none { it.id == selectedAcquireTaskId }) {
                selectedAcquireTaskId = null
            }
            return
        }
        acquireQueueBusy = true
        acquireQueueMsg = null
        scope.launch {
            AdminApiHelper.requestJson(app, "DELETE", "/api/acquire/tasks")
                .onSuccess { res ->
                    res.optJSONObject("overview")?.let { applyAcquireOverview(it, tasksOnly = true) } ?: refreshAcquireOverview()
                    val removed = res.optInt("removed", 0)
                    val msg = if (removed > 0) "已清理 $removed 条已完成记录" else "没有可清理的已完成记录"
                    acquireQueueMsg = msg
                    acquireScanNote = msg
                    if (selectedAcquireTaskId != null && acquireTasks.none { it.id == selectedAcquireTaskId }) {
                        selectedAcquireTaskId = null
                    }
                }
                .onFailure { err ->
                    val msg = err.message ?: "清理失败"
                    acquireQueueMsg = msg
                    acquireScanNote = msg
                }
            acquireQueueBusy = false
        }
    }

    fun pushAcquireSettings(includeSubdir: Boolean = false, onSuccessNote: String? = null) {
        if (!AdminApiHelper.isLive(app)) {
            if (includeSubdir) {
                acquireSubdirSaved = acquireSubdir.trim()
                acquireSubdirDirty = false
            }
            if (onSuccessNote != null) acquireScanNote = onSuccessNote
            return
        }
        if (!extraUi.acquireKnown) return
        val subdirToSend = if (includeSubdir) acquireSubdir.trim() else acquireSubdirSaved
        val writes = extraUi.acquireWrites
        val body = JSONObject(writes.confirmed?.toString() ?: return)
            .put("place", acquirePlace).put("auto_favorite", acquireAutoFav).put("auto_playlist", acquireAutoPlaylist)
            .put("auto_scan", acquireAutoScan).put("prefer_quality", acquireQuality).put("duplicate_policy", acquireDupPolicy)
            .put("layout", acquireLayoutId).put("subdir", subdirToSend).put("embed_tags", acquireEmbedTags)
            .put("embed_cover", acquireEmbedCover).put("save_album_cover", acquireAlbumCover)
            .put("embed_lyrics", acquireEmbedLyrics).put("lrc", acquireLrc)
        if (!writes.offer(body)) return
        if (includeSubdir) {
            acquireSubdirSaved = subdirToSend
            acquireSubdirDirty = false
        }
        extraUi.acquireError = null
        acquireScanNote = null
        scope.launch {
            var reply: JSONObject? = null
            val done = withContext(NonCancellable) {
                writes.drain { next ->
                    reply = null
                    putSettings("/api/acquire/settings", next).onSuccess { result ->
                        reply = result
                        result.optJSONObject("settings")?.let { confirmed ->
                            confirmed.keys().forEach { field -> next.put(field, confirmed.get(field)) }
                        }
                    }
                }
            } ?: return@launch
            applyAcquireOverview((reply ?: JSONObject()).put("settings", done.confirmed))
            extraUi.acquireError = done.error?.let { it.message ?: "保存转存设置失败" }
            if (done.error == null) acquireScanNote = onSuccessNote
        }
    }

    val acquireActiveCount = acquireTasks.count { it.isActive }
    val acquireWatching = showAcquireQueueDialog || isExpanded("acquire")
    LaunchedEffect(acquireWatching, acquireActiveCount, liveMode, libraryScope) {
        if (!liveMode || !acquireWatching) return@LaunchedEffect
        AdminApiHelper.requestJson(app, "GET", "/api/acquire").onSuccess { applyAcquireOverview(it, tasksOnly = true) }
        while (acquireTasks.any { it.isActive }) {
            delay(2_400L)
            AdminApiHelper.requestJson(app, "GET", "/api/acquire").onSuccess { applyAcquireOverview(it, tasksOnly = true) }
        }
    }

    var storageDataDir by remember { mutableStateOf("/data") }
    var storageFreeBytes by remember { mutableStateOf(0L) }
    var storageTotalBytes by remember { mutableStateOf(0L) }
    var xiaomiLoginOpen by remember { mutableStateOf(false) }
    var xiaomiLoginTab by remember { mutableStateOf("qr") }
    var xiaomiQrState by remember { mutableStateOf("") }
    var xiaomiPwUser by remember { mutableStateOf("") }
    var xiaomiPwPass by remember { mutableStateOf("") }
    var xiaomiPwChallenge by remember { mutableStateOf("") } // "" | "captcha" | "verify"
    var xiaomiPwCaptchaBytes by remember { mutableStateOf<ByteArray?>(null) }
    var xiaomiPwCode by remember { mutableStateOf("") }

    val saveDiagnostics = rememberDocumentSave("application/json") { result ->
        extraUi.packing = false
        diagToast = result?.fold({ "脱敏诊断包已保存" }, { it.message ?: "导出诊断包失败" })
    }
    fun triggerDownloadDiagnostics() {
        if (extraUi.packing) return
        extraUi.packing = true
        diagToast = null
        saveDiagnostics("trackferry-diagnostics.json") { AdminApiHelper.requestBytes(app, "GET", "/api/diagnostics").getOrThrow() }
    }

    fun parseEveryMinutes(label: String): Int = when (label) {
        "每 5 分钟" -> 5
        "每 15 分钟" -> 15
        "每 30 分钟" -> 30
        "每 1 小时" -> 60
        "每 3 小时" -> 180
        "每 6 小时" -> 360
        "每 12 小时" -> 720
        "每 24 小时" -> 1440
        else -> 0
    }

    fun formatEveryMinutes(minutes: Int): String = when (minutes) {
        5 -> "每 5 分钟"
        15 -> "每 15 分钟"
        30 -> "每 30 分钟"
        60 -> "每 1 小时"
        180 -> "每 3 小时"
        360 -> "每 6 小时"
        720 -> "每 12 小时"
        1440 -> "每 24 小时"
        else -> "关"
    }

    fun formatDiskSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val tb = 1024.0 * 1024.0 * 1024.0 * 1024.0
        val gb = 1024.0 * 1024.0 * 1024.0
        val mb = 1024.0 * 1024.0
        return when {
            bytes >= tb -> String.format(java.util.Locale.US, "%.1f TB", bytes / tb)
            bytes >= gb -> String.format(java.util.Locale.US, "%.1f GB", bytes / gb)
            else -> String.format(java.util.Locale.US, "%.0f MB", bytes / mb)
        }
    }

    fun setSourceEnabled(key: String, enabled: Boolean) {
        onlineSources.setSourceEnabled(key, enabled)
        if (key.startsWith("subsonic-")) {
            val id = key.removePrefix("subsonic-")
            val i = subsonicServers.indexOfFirst { it.id == id }
            if (i >= 0) subsonicServers[i] = subsonicServers[i].copy(enabled = enabled)
        }
    }

    fun pushLibraryEvery(minutes: Int, onFail: (String) -> Unit) {
        if (!AdminApiHelper.isLive(app)) return
        scope.launch {
            AdminApiHelper.requestJson(app, "PUT", "/api/library/every", JSONObject().put("minutes", minutes))
                .onFailure { err -> onFail(err.message ?: "保存扫描间隔失败") }
        }
    }

    fun pushLibraryOrder(order: List<String>, onFail: (String) -> Unit) {
        if (!AdminApiHelper.isLive(app)) return
        // 后端 SourceFiles 键名就是 "files"，且强校验 order 仅含当前已启用的来源
        extraUi.orderSaving = true
        val submitted = customLibOrder.toList()
        scope.launch {
            putSettings("/api/library/sources", JSONObject().put("order", JSONArray(order)))
                .onSuccess { extraUi.libraryOrderError = null }
                .onFailure { err ->
                    rollbackIfCurrent(customLibOrder.toList(), submitted) { onFail(err.message ?: "保存来源顺序失败") }
                }
            extraUi.orderSaving = false
        }
    }

    fun pushMediaServerConnect(
        kind: String,
        url: String,
        user: String,
        secret: String,
        byKey: Boolean,
        onResult: (Boolean, String) -> Unit,
    ) {
        if (extraUi.mediaConnectingKind != null) {
            onResult(false, "还有曲库正在连接，请等它完成后再试")
            return
        }
        if (!AdminApiHelper.isLive(app)) {
            onResult(true, "连上了，正在设为曲库（演示）")
            return
        }
        extraUi.mediaConnectingKind = kind
        extraUi.mediaReports.remove(kind)
        scope.launch {
            val body = JSONObject().put("url", url.trim())
            if (byKey) {
                body.put("key", secret.trim())
                if (user.isNotBlank()) body.put("user", user.trim())
            } else {
                body.put("user", user.trim()).put("password", secret)
            }
            AdminApiHelper.requestJson(app, "POST", "/api/library/servers/$kind", body)
                .onSuccess { res ->
                    val rep = res.optJSONObject("report")
                    if (rep != null) extraUi.mediaReports[kind] = rep
                    if (res.has("libraries")) extraUi.linkedLibraries = res
                    val ok = rep?.optBoolean("ok", true) ?: true
                    if (ok) {
                        SettingsSnapshotCache.update(libraryScope) { old ->
                            when (kind) {
                                "navidrome" -> old.copy(navidromeLinked = true, navidromeServing = true, navidromeUrl = url.trim(), navidromeUser = user.trim())
                                "jellyfin" -> old.copy(jellyfinLinked = true, jellyfinServing = true, jellyfinUrl = url.trim(), jellyfinUser = user.trim())
                                "emby" -> old.copy(embyLinked = true, embyServing = true, embyUrl = url.trim(), embyUser = user.trim())
                                else -> old
                            }
                        }
                        onResult(true, "连上了，正在同步曲库")
                    } else {
                        val errMsg = rep?.optString("error").orEmpty().ifBlank {
                            val steps = rep?.optJSONArray("steps")
                            val failed = if (steps != null) {
                                (0 until steps.length()).mapNotNull { steps.optJSONObject(it) }
                                    .firstOrNull { !it.optBoolean("ok", true) }
                                    ?.optString("detail")
                            } else null
                            failed.orEmpty().ifBlank { "连接未通过，请检查地址与账号" }
                        }
                        onResult(false, errMsg)
                    }
                }
                .onFailure { err -> onResult(false, err.message ?: "连接失败") }
            extraUi.mediaConnectingKind = null
        }
    }

    fun pushMediaServerUnlink(kind: String) {
        if (unlinkingLibKind == kind) return
        fun applyUnlinked() {
            when (kind) {
                "feiniu" -> {
                    feiniuLinked = false
                    feiniuServing = false
                    feiniuConfirmUnlink = false
                    feiniuEditing = false
                    feiniuNotice = "已断开飞牛音乐"
                    extraUi.feiniuNoticeIsError = false
                    expandedMap["feiniu"] = false
                }
                "navidrome" -> {
                    navidromeLinked = false
                    navidromeServing = false
                    navidromeConfirmUnlink = false
                    navidromeFormOpen = false
                    navidromeNotice = "已断开 Navidrome"
                    extraUi.navidromeNoticeIsError = false
                    expandedMap["navidrome"] = false
                }
                "jellyfin" -> {
                    jellyfinLinked = false
                    jellyfinServing = false
                    jellyfinConfirmUnlink = false
                    jellyfinFormOpen = false
                    jellyfinNotice = "已断开 Jellyfin"
                    extraUi.jellyfinNoticeIsError = false
                    expandedMap["jellyfin"] = false
                }
                "emby" -> {
                    embyLinked = false
                    embyServing = false
                    embyConfirmUnlink = false
                    embyFormOpen = false
                    embyNotice = "已断开 Emby"
                    extraUi.embyNoticeIsError = false
                    expandedMap["emby"] = false
                }
            }
            SettingsSnapshotCache.update(libraryScope) { old ->
                when (kind) {
                    "feiniu" -> old.copy(feiniuLinked = false, feiniuServing = false)
                    "navidrome" -> old.copy(navidromeLinked = false, navidromeServing = false)
                    "jellyfin" -> old.copy(jellyfinLinked = false, jellyfinServing = false)
                    "emby" -> old.copy(embyLinked = false, embyServing = false)
                    else -> old
                }
            }
        }
        if (!AdminApiHelper.isLive(app)) {
            applyUnlinked()
            return
        }
        val path = if (kind == "feiniu") "/api/feiniu" else "/api/library/servers/$kind"
        unlinkingLibKind = kind
        scope.launch {
            AdminApiHelper.requestJson(app, "DELETE", path)
                .onSuccess {
                    applyUnlinked()
                    scope.launch { app?.repository?.syncLibrary() }
                }
                .onFailure { err ->
                    val msg = err.message?.ifBlank { null } ?: "断开失败，请稍后重试"
                    when (kind) {
                        "feiniu" -> { feiniuNotice = msg; extraUi.feiniuNoticeIsError = true }
                        "navidrome" -> { navidromeNotice = msg; extraUi.navidromeNoticeIsError = true }
                        "jellyfin" -> { jellyfinNotice = msg; extraUi.jellyfinNoticeIsError = true }
                        "emby" -> { embyNotice = msg; extraUi.embyNoticeIsError = true }
                    }
                }
            unlinkingLibKind = null
        }
    }

    fun applyCacheClear(response: JSONObject, kind: String, cleared: String) {
        if (kind == "songs") {
            cacheUsage(response, kind)?.let {
                cachedSongsCount = it.count
                cachedSongsMb = it.mb
            }
        } else {
            cacheUsage(response, "mp3")?.let { transcodeMb = it.mb }
            cacheUsage(response, "covers")?.let { coversMb = it.mb }
            cacheUsage(response, "thumbs")?.let { thumbsMb = it.mb }
        }
        scope.launch {
            AdminApiHelper.requestJson(app, "GET", "/api/storage").onSuccess { if (it.has("used_bytes")) extraUi.storageUsed = it.optLong("used_bytes") }
        }
        extraUi.cacheNoticeIsError = false
        extraUi.cacheNotice = cleared
    }

    fun pushCacheSetting(
        limitMb: Int? = null,
        on: Boolean? = null,
        onSuccess: () -> Unit = {},
        onFail: (String) -> Unit = {},
    ) {
        if (!AdminApiHelper.isLive(app)) {
            onSuccess()
            return
        }
        scope.launch {
            val body = JSONObject().apply {
                if (limitMb != null) put("limit_mb", limitMb)
                if (on != null) put("on", on)
            }
            AdminApiHelper.requestJson(app, "PUT", "/api/cache", body)
                .onSuccess { onSuccess() }
                .onFailure { err -> onFail(err.message ?: "保存缓存设置失败") }
        }
    }

    fun pushLibrarySourcesSwitch(
        field: String,
        on: Boolean,
        serverKind: String? = null,
        onFail: (String) -> Unit = {},
    ) {
        if (!AdminApiHelper.isLive(app)) return
        scope.launch {
            val body = if (serverKind != null) {
                JSONObject().put("server", JSONObject().put("kind", serverKind).put("on", on))
            } else {
                JSONObject().put(field, on)
            }
            AdminApiHelper.requestJson(app, "PUT", "/api/library/sources", body)
                .onFailure { err -> onFail(err.message ?: "保存来源开关失败") }
        }
    }

    fun applyFolderScan(obj: JSONObject) {
        extraUi.library = LibraryFacts(obj)
        val useObj = obj.optJSONObject("use")
        val orderCount = useObj?.optJSONArray("order")?.length() ?: 0
        folderWhy = useObj?.optString("folder_why").orEmpty().ifBlank { obj.optString("folder_why", "") }
        val libObj = obj.optJSONObject("library")
        if (libObj != null) folderTracks = sourceTracks(libObj.optJSONObject("last"), "files")
        val canForget = shouldShowForgetEmpty(
            serving = folderServing,
            folderWhy = folderWhy,
            folderObj = obj.optJSONObject("folder"),
            libObj = libObj,
            orderSize = orderCount,
        )
        extraUi.folderCanForgetEmpty = canForget
        extraUi.folderOwnTracks = resolveFolderOwnTracks(libObj, orderCount)
        if (!canForget) extraUi.folderConfirmForget = false
    }

    fun applyLibraryJson(obj: JSONObject) {
        obj.optString("quality").takeIf { it.isNotBlank() }?.let { onlineQuality = it }
        if (obj.has("cast_mp3")) castMp3 = obj.optBoolean("cast_mp3", castMp3)
        if (!extraUi.fillSaving) extraUi.fill = obj.optJSONObject("fill")
        val useObj = obj.optJSONObject("use")
        val everyMin = obj.optInt("every_minutes", -1)
        if (everyMin >= 0) {
            val lbl = formatEveryMinutes(everyMin)
            feiniuSyncInterval = lbl
            folderScanInterval = lbl
        }
        useObj?.let { use ->
            extraUi.orderKnown = true
            extraUi.orderReadError = null
            feiniuServing = use.optBoolean("feiniu", feiniuServing)
            folderServing = use.optBoolean("folder", folderServing)
            val srvsArr = use.optJSONArray("servers")
            if (srvsArr != null) {
                for (i in 0 until srvsArr.length()) {
                    val s = srvsArr.optJSONObject(i) ?: continue
                    val on = s.optBoolean("on", false)
                    val hasLinked = s.has("linked")
                    val linked = s.optBoolean("linked", false)
                    when (s.optString("kind")) {
                        "navidrome" -> {
                            navidromeServing = on
                            if (hasLinked) navidromeLinked = linked
                        }
                        "jellyfin" -> {
                            jellyfinServing = on
                            if (hasLinked) jellyfinLinked = linked
                        }
                        "emby" -> {
                            embyServing = on
                            if (hasLinked) embyLinked = linked
                        }
                    }
                }
            }
            val orderArr = use.optJSONArray("order")
            libraryReported = true
            if (orderArr != null && orderArr.length() > 0) {
                val parsedOrder = buildList {
                    for (i in 0 until orderArr.length()) {
                        orderArr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
                if (parsedOrder.isNotEmpty()) {
                    val remaining = customLibOrder.filterNot { it in parsedOrder }
                    customLibOrder.clear()
                    customLibOrder.addAll(parsedOrder + remaining)
                }
            }
        }
        // 后端把曲目数、歌手数和上次扫描报告放在嵌套的 library 对象里（/api/feiniu 不含 tracks）
        val libObj = obj.optJSONObject("library")
        libObj?.let { lib ->
            val totalTracks = lib.optInt("tracks", -1)
            val totalArtists = lib.optInt("artists", -1)
            if (totalArtists >= 0) serverArtistCount = totalArtists
            val last = lib.optJSONObject("last")
            val feiniuReport: JSONObject? = when {
                last == null -> null
                last.optString("source") == "feiniu" -> last
                else -> {
                    val parts = last.optJSONArray("parts")
                    var hit: JSONObject? = null
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val p = parts.optJSONObject(i) ?: continue
                            if (p.optString("source") == "feiniu") {
                                hit = p
                                break
                            }
                        }
                    }
                    hit
                }
            }
            val fnFinishedMs = feiniuReport?.optLong("finished_ms", 0L)?.takeIf { it > 0L }
                ?: last?.optLong("finished_ms", 0L)?.takeIf { it > 0L }
                ?: 0L
            if (fnFinishedMs > 0L) {
                feiniuLastScan = "${clockText(fnFinishedMs)} ${dayText(fnFinishedMs)}"
            }
            (sourceTracks(last, "feiniu") ?: totalTracks.takeIf { it >= 0 && feiniuServing })?.let { feiniuTracks = it }
        }
        applyFolderScan(obj)
        val arr = obj.optJSONArray("sources")
        if (arr != null) {
            SourceCatalog.learnFromSourcesJson(arr, whole = true)
            val parsed = buildList {
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    val key = s.optString("source").ifBlank { s.optString("name") }.trim()
                    if (key.isBlank()) continue
                    val label = when (key) {
                        "kuwo" -> "酷我"
                        "kugou" -> "酷狗"
                        "migu" -> "咪咕"
                        "netease" -> "网易云"
                        else -> s.optString("label").ifBlank { SourceCatalog.stopLabel(key) }
                    }
                    val lastAtMs = s.optLong("last_at_ms", 0L)
                    val lastAtStr = if (lastAtMs > 0L) {
                        runCatching {
                            val zdt = java.time.Instant.ofEpochMilli(lastAtMs).atZone(java.time.ZoneId.systemDefault())
                            "%02d:%02d".format(zdt.hour, zdt.minute)
                        }.getOrNull()
                    } else null
                    add(
                        OnlineSourceItem(
                            key = key,
                            name = label,
                            enabled = s.optBoolean("enabled", true),
                            lastAt = lastAtStr,
                            lastMs = s.optInt("last_ms", 0),
                            brand = s.optString("brand").trim(),
                            lastError = s.optString("last_error").trim(),
                            down = sourceDown(s),
                            retryAt = s.optLong("open_until_ms"), ok = s.optInt("ok"), failed = s.optInt("failed"),
                        ),
                    )
                }
            }
            if (parsed.isNotEmpty()) {
                onlineSources.clear()
                onlineSources.addAll(parsed)
            }
        }
        SettingsSnapshotCache.update(libraryScope) { old ->
            old.copy(
                libraryLoaded = true,
                feiniuServing = feiniuServing,
                navidromeServing = navidromeServing,
                jellyfinServing = jellyfinServing,
                embyServing = embyServing,
                folderServing = folderServing,
                folderTracks = folderTracks,
                folderWhy = folderWhy,
                folderScanInterval = folderScanInterval,
                feiniuSyncInterval = feiniuSyncInterval,
                feiniuLastScan = feiniuLastScan,
                feiniuTracks = feiniuTracks,
                serverArtistCount = serverArtistCount,
                customLibOrder = customLibOrder.toList(),
                castMp3 = castMp3,
                onlineQuality = onlineQuality,
            )
        }
    }

    suspend fun refreshLibraryCardState(scanOnly: Boolean = false) {
        if (!AdminApiHelper.isLive(app)) return
        val res = AdminApiHelper.requestJson(app, "GET", "/api/library")
        res.onSuccess { if (scanOnly) applyFolderScan(it) else applyLibraryJson(it) }
            .onFailure { if (!scanOnly && !extraUi.orderKnown) extraUi.orderReadError = it.message?.ifBlank { null } ?: "读取来源顺序失败" }
        val lib = res.getOrNull()?.optJSONObject("library")
        if (extraUi.folderScanning || lib?.opt("running") is Boolean) {
            val progress = folderScanProgress(lib)
            if (extraUi.folderScanning && progress.error != null) extraUi.folderForgetMsg = null
            extraUi.folderScanning = progress.running
            extraUi.folderScanError = progress.error
        }
    }

    suspend fun readHooks() {
                AdminApiHelper.requestJson(app, "GET", "/api/hooks").onSuccess { obj ->
                    val arr = obj.optJSONArray("hooks") ?: return@onSuccess
                    extraUi.hookData = obj
                    extraUi.hookReadError = null
                    extraUi.hooksFailing = failingHooks(obj)
                    val next = hookTargetsOf(arr, hookTargets)
                    hookTargets.clear()
                    hookTargets.addAll(next)
                }.onFailure { extraUi.hookReadError = it.message ?: "读取推送设置失败" }
    }

    suspend fun readQualitySpeakers() {
        AdminApiHelper.requestJson(app, "GET", "/api/devices").onSuccess { obj ->
            val arr = obj.optJSONArray("devices") ?: return@onSuccess
            qualitySpeakers.clear()
            for (i in 0 until arr.length()) {
                val d = arr.optJSONObject(i) ?: continue
                val id = d.optString("device_id")
                val name = d.optString("alias").ifBlank { d.optString("name", id) }
                if (id.isNotBlank() && d.optBoolean("in_account", true) && d.optString("mode") != "off") {
                    qualitySpeakers.add(Triple(id, name, d.optBoolean("mp3", false)))
                }
            }
            SettingsSnapshotCache.update(libraryScope) { old ->
                old.copy(qualitySpeakers = qualitySpeakers.toList())
            }
        }
    }

    suspend fun readNonMusicWords() {
        AdminApiHelper.requestJson(app, "GET", "/api/intent/non-music").onSuccess { extraUi.nonMusicWords = customNonMusicWords(it)?.size }
    }

    suspend fun readSubsonic() {
        AdminApiHelper.requestJson(app, "GET", "/api/sources/subsonic").onSuccess { obj ->
            obj.optInt("max", 8).takeIf { it > 0 }?.let { subsonicMax = it }
            subsonicServers.replaceServers(obj)
        }
    }

    suspend fun readStorage() {
        AdminApiHelper.requestJson(app, "GET", "/api/storage").onSuccess { obj ->
            extraUi.storage = obj
            if (obj.has("used_bytes")) extraUi.storageUsed = obj.optLong("used_bytes")
            extraUi.storageFallback = obj.optJSONObject("songs")?.optString("fallback").orEmpty().isNotBlank()
            val lim = obj.optInt("limit_mb", 0)
            if (lim != 0) serverCacheLimitMb = lim
            obj.optJSONObject("data")?.let { d ->
                d.optString("dir").takeIf { it.isNotBlank() }?.let { storageDataDir = it }
                storageFreeBytes = d.optLong("free_bytes", 0L)
                storageTotalBytes = d.optLong("disk_bytes", 0L)
            }
            obj.optJSONObject("cache_dir")?.let { c ->
                storageCacheDir = c.optString("dir", "")
            }
            obj.optJSONObject("songs_place")?.let { sp ->
                sp.optString("place").takeIf { it == "data" || it == "cache" }?.let { storageSongsPlace = it }
                storageSongsCanCache = sp.optBoolean("can_cache", false)
            }
            obj.optJSONObject("transcode")?.let { tp ->
                tp.optString("place").takeIf { it == "data" || it == "cache" }?.let { storageTranscodePlace = it }
                storageTranscodeCanCache = tp.optBoolean("can_cache", false)
            }
            obj.optJSONObject("songs")?.let {
                if (it.has("on")) cacheSongsOn = it.optBoolean("on", cacheSongsOn)
                cachedSongsCount = it.optInt("songs", it.optInt("count", 0))
                cachedSongsMb = (it.optLong("bytes", 0L) / (1024L * 1024L)).toInt()
            }
            val parts = obj.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val p = parts.optJSONObject(i) ?: continue
                    val mb = (p.optLong("bytes", 0L) / (1024L * 1024L)).toInt()
                    when (p.optString("kind")) {
                        "mp3" -> transcodeMb = mb
                        "covers" -> coversMb = mb
                        "thumbs" -> thumbsMb = mb
                    }
                }
            }
        }
    }

    suspend fun readMembers() {
        if (!canSettings) return
        AdminApiHelper.requestJson(app, "GET", "/api/users").onSuccess { obj ->
            val users = obj.optJSONArray("users") ?: return@onSuccess
            extraUi.members = (0 until users.length()).count { users.optJSONObject(it)?.optString("role") == "member" }
        }
    }

    val tabActive = LocalTabActive.current
    LaunchedEffect(extraUi.folderScanning, liveMode, app, tabActive, canSettings) {
        if (!liveMode || !tabActive || !canSettings) return@LaunchedEffect
        while (extraUi.folderScanning) {
            delay(1_500L)
            refreshLibraryCardState(scanOnly = true)
        }
    }

    // 非沙盒模式同步真实 NAS 设置状态：成员只拉取允许的个人/通用接口，管理员接口仅在 canSettings 时请求
    LaunchedEffect(app, serverConfig.isSandboxMode, serverConfig.lanUrl, serverConfig.wanUrl, libraryScope, canSettings, liveMode) {
        if (!AdminApiHelper.isLive(app)) return@LaunchedEffect
        coroutineScope {
            // ── 成员与管理员共用接口 ──
            launch {
                refreshLibraryCardState()
                libraryLoadFinished = true
            }
            launch { readQualitySpeakers() }
            launch {
                AdminApiHelper.requestJson(app, "GET", "/api/status").onSuccess { obj ->
                    obj.optJSONObject("build")?.optString("version")?.takeIf { it.isNotBlank() }?.let { serverVersionText = it }
                }
            }
            launch {
                AdminApiHelper.requestJson(app, "GET", "/api/me").onSuccess { obj ->
                    val name = obj.optString("name")
                    if (name.isNotBlank()) {
                        deviceName = name
                        deviceNameDraft = name
                    }
                    extraUi.deviceNameNote = if (name.isBlank()) "服务器没给这台设备起名字，在下面填一个保存即可" else ""
                }.onFailure {
                    extraUi.deviceNameNote = if ((it as? com.trackferry.nativeapp.network.AdminApiException)?.statusCode == 404) {
                        "服务器还是旧版本，升级后才有设备名字"
                    } else "读不到这台设备的名字：${it.message}"
                }
            }
            launch { extraUi.account.load(app) }

            if (!canSettings) return@coroutineScope

            // ── 仅管理员设置接口 ──
            launch {
                AdminApiHelper.requestJson(app, "GET", "/api/xiaomi").onSuccess { obj ->
                    val acc = obj.optJSONObject("account") ?: obj
                    xiaomiLinked = acc.optBoolean("linked", false)
                    xiaomiUserId = acc.optString("user_id", "")
                    xiaomiLinkedAt = acc.optString("linked_at", "")
                    xiaomiTokenNote = acc.optString("token_obtained_at")
                        .ifBlank { acc.optString("token_updated_at") }
                        .ifBlank { acc.optString("expires_at") }
                    xiaomiLastPoll = acc.optJSONObject("last_sync")?.optString("at").orEmpty()
                        .ifBlank { acc.optString("last_poll_at") }
                    xiaomiReported = true
                    extraUi.xiaomiRelink = acc.optBoolean("relink_required")
                    extraUi.xiaomiSync = acc.optJSONObject("last_sync")?.let(::syncTitle).orEmpty()
                    SettingsSnapshotCache.update(libraryScope) { old ->
                        old.copy(
                            xiaomiLoaded = true,
                            xiaomiLinked = xiaomiLinked,
                            xiaomiUserId = xiaomiUserId,
                            xiaomiLinkedAt = xiaomiLinkedAt,
                            xiaomiTokenNote = xiaomiTokenNote,
                            xiaomiLastPoll = xiaomiLastPoll,
                        )
                    }
                }.onFailure {
                    xiaomiReported = true
                }
            }
            launch {
                AdminApiHelper.requestJson(app, "GET", "/api/lists").onSuccess { obj ->
                    obj.optString("home").takeIf { it == "local" || it == "server" }?.let {
                        extraUi.listsKnown = true
                        listsHome = it
                        SettingsSnapshotCache.update(libraryScope) { old -> old.copy(listsHome = it) }
                    }
                }
            }
            launch {
                AdminApiHelper.requestJson(app, "GET", "/api/feiniu").onSuccess { obj ->
                    val fn = obj.optJSONObject("feiniu") ?: obj
                    val use = obj.optJSONObject("use")
                    feiniuLinked = fn.optBoolean("linked", false)
                    extraUi.feiniuExpired = fn.optBoolean("expired")
                    feiniuServing = use?.optBoolean("feiniu", feiniuLinked) ?: feiniuLinked
                    feiniuUrl = fn.optString("base", "")
                    feiniuUser = fn.optString("user", "")
                    feiniuServerName = fn.optString("server", "")
                    feiniuVersion = fn.optString("version", "")
                    feiniuLinkedAt = fn.optString("linked_at", "")
                    val t = fn.optInt("tracks", -1)
                    if (t >= 0) feiniuTracks = t
                    SettingsSnapshotCache.update(libraryScope) { old ->
                        old.copy(
                            feiniuLinked = feiniuLinked,
                            feiniuServing = feiniuServing,
                            feiniuUrl = feiniuUrl,
                            feiniuUser = feiniuUser,
                            feiniuServerName = feiniuServerName,
                            feiniuVersion = feiniuVersion,
                            feiniuLinkedAt = feiniuLinkedAt,
                            feiniuTracks = feiniuTracks,
                        )
                    }
                }
            }
            launch {
                AdminApiHelper.requestJson(app, "GET", "/api/library/servers").onSuccess { obj ->
                    val arr = obj.optJSONArray("libraries") ?: return@onSuccess
                    extraUi.servers = libraryServerViews(obj)
                    extraUi.linkedLibraries = obj
                    for (i in 0 until arr.length()) {
                        val s = arr.optJSONObject(i) ?: continue
                        val kind = s.optString("kind")
                        val linked = s.optBoolean("linked", false)
                        val url = s.optString("url")
                        val user = s.optString("user")
                        when (kind) {
                            "navidrome" -> {
                                navidromeLinked = linked
                                if (url.isNotBlank()) navidromeUrl = url
                                if (user.isNotBlank()) navidromeUser = user
                            }
                            "jellyfin" -> {
                                jellyfinLinked = linked
                                if (url.isNotBlank()) jellyfinUrl = url
                                if (user.isNotBlank()) jellyfinUser = user
                            }
                            "emby" -> {
                                embyLinked = linked
                                if (url.isNotBlank()) embyUrl = url
                                if (user.isNotBlank()) embyUser = user
                            }
                        }
                    }
                    SettingsSnapshotCache.update(libraryScope) { old ->
                        old.copy(
                            navidromeLinked = navidromeLinked,
                            navidromeUrl = navidromeUrl,
                            navidromeUser = navidromeUser,
                            jellyfinLinked = jellyfinLinked,
                            jellyfinUrl = jellyfinUrl,
                            jellyfinUser = jellyfinUser,
                            embyLinked = embyLinked,
                            embyUrl = embyUrl,
                            embyUser = embyUser,
                        )
                    }
                }
            }
            launch {
                AdminApiHelper.requestJson(app, "GET", "/api/public-url").onSuccess { obj ->
                    val u = resolveJsonUrlParts(obj, "url", "url_parts")
                    streamUrlFrom = obj.optString("from")
                    extraUi.address = obj
                    extraUi.addressKnown = true
                    if (u.isNotBlank()) {
                        savedStreamUrl = u
                        draftStreamUrl = u
                    }
                    SettingsSnapshotCache.update(libraryScope) { old ->
                        old.copy(savedStreamUrl = savedStreamUrl, streamUrlFrom = streamUrlFrom)
                    }
                }
            }
            launch { readMembers() }
            launch {
                AdminApiHelper.requestJson(app, "GET", "/api/voice-format").onSuccess { extraUi.voiceFormat = it }.onFailure {
                    // 旧服务端没有这一项，页签不出现
                    if ((it as? com.trackferry.nativeapp.network.AdminApiException)?.statusCode != 404) extraUi.voiceFormatError = it.message ?: "读不到点歌格式"
                }
            }
            launch { readNonMusicWords() }
            launch {
                AdminApiHelper.requestJson(app, "GET", "/api/push/settings").onSuccess {
                    extraUi.push = pushReport(it.optBoolean("enabled"), it.optBoolean("has_token"))
                }
            }
            launch { readComments() }
            launch { readHome() }
            launch { readListening() }
            launch { readPlaying() }
            launch {
                AdminApiHelper.requestJson(app, "GET", "/api/sources/netease/account").onSuccess { obj ->
                    extraUi.neteaseExpired = obj.optBoolean("expired")
                    neteaseLinked = obj.optBoolean("linked", false) && !extraUi.neteaseExpired
                    neteaseUser = obj.optString("name").ifBlank { obj.optString("nickname") }.ifBlank { obj.optString("user") }
                    readNeteaseVip(obj)
                }
            }
            launch {
                AdminApiHelper.requestJson(app, "GET", "/api/update").onSuccess { obj ->
                    obj.optString("current").takeIf { it.isNotBlank() }?.let { serverVersionText = it }
                    obj.optString("proxy").takeIf { it.isNotBlank() }?.let { updateProxySaved = it; updateProxyDraft = it }
                    updatePackaged = obj.optBoolean("packaged", false)
                    updateEarly = obj.optBoolean("early", false)
                }
            }
            launch { readSubsonic() }
            launch { readAcquire() }
            launch { readStorage() }
            launch {
                readHooks()
            }
            launch {
                AdminApiHelper.requestJson(app, "GET", "/api/logs?limit=250").onSuccess { parseServerLogs(it) }
            }
        }
    }
    // 从离线恢复在线时只补读还没读到的设置，已读到的不重读，在家/在外切换也不受影响
    val settingsOnline = !serverConfig.isSandboxMode && routeStatus.kind != com.trackferry.nativeapp.model.RouteKind.Offline
    var wasSettingsOnline by remember { mutableStateOf(settingsOnline) }
    LaunchedEffect(settingsOnline) {
        val recovered = settingsOnline && !wasSettingsOnline
        wasSettingsOnline = settingsOnline
        if (!recovered || !canSettings || !AdminApiHelper.isLive(app)) return@LaunchedEffect
        coroutineScope {
            if (extraUi.listeningWrites.confirmed == null) launch { readListening() }
            if (extraUi.playingWrites.confirmed == null) launch { readPlaying() }
            if (extraUi.commentsWrites.confirmed == null) launch { readComments() }
            if (!extraUi.acquireKnown) launch { readAcquire() }
            if (!extraUi.orderKnown) launch { refreshLibraryCardState() }
        }
    }
    var fundingData by remember { mutableStateOf(FundingCache.current()) }
    var showPartnersPage by remember { mutableStateOf(false) }
    val activeBaseUrl = app?.activeBaseUrl().orEmpty()
    LaunchedEffect(activeBaseUrl, serverConfig.isSandboxMode, serverConfig.deviceToken) {
        if (app != null) fundingData = FundingCache.prefetch(app)
    }
    BackHandler(enabled = tabActive && showPartnersPage) {
        showPartnersPage = false
    }

    fun libNameOf(key: String): String = when (key) {
        "feiniu" -> "飞牛音乐"
        "navidrome" -> "Navidrome"
        "jellyfin" -> "Jellyfin"
        "emby" -> "Emby"
        "files" -> "音乐文件夹"
        else -> key
    }

    // 至少启用 1 个曲库时才折叠未启用项；全未启用时全部直接展开（对齐 Account.tsx）
    val foldedLibKeys = if (visibleLibraries.isEmpty()) {
        emptyList()
    } else {
        listOf("feiniu", "navidrome", "jellyfin", "emby", "files").filter { key ->
            when (key) {
                "feiniu" -> key !in visibleLibraries && !feiniuEditing
                "navidrome" -> key !in visibleLibraries && !navidromeFormOpen
                "jellyfin" -> key !in visibleLibraries && !jellyfinFormOpen
                "emby" -> key !in visibleLibraries && !embyFormOpen
                "files" -> key !in visibleLibraries
                else -> false
            }
        }
    }
    val visibleTopLibKeys = listOf("feiniu", "navidrome", "jellyfin", "emby", "files").filter { it !in foldedLibKeys }

    val listState = rememberLazyListState()
    val topBarScrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 48 }
    }
    val showBackToTop by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 1 || listState.firstVisibleItemScrollOffset > 280 }
    }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val density = LocalDensity.current
    val stickyGroupTopPx = with(density) { (statusTop + DesignTokens.Layout.folderToolbarHeightDp + DesignTokens.Layout.space2xlDp).roundToPx() }
    val defaultGroupTopPx = with(density) { (statusTop + DesignTokens.Layout.updateBadgeDp + DesignTokens.Layout.spaceMdDp + DesignTokens.Layout.updateBadgeDp).roundToPx() }
    val groupBarOffsetY by remember(stickyGroupTopPx, defaultGroupTopPx) {
        derivedStateOf {
            val info = listState.layoutInfo
            val slot = info.visibleItemsInfo.firstOrNull { it.key == "settings_group_slot" }
            when {
                slot != null -> maxOf(stickyGroupTopPx, info.beforeContentPadding + slot.offset)
                listState.firstVisibleItemIndex >= 1 -> stickyGroupTopPx
                else -> defaultGroupTopPx
            }
        }
    }
    // 将分组筛选与各合并主卡的当前页签统一收拢进单个 Map，避免 LazyColumn 捕获过多局部状态突破 JVM 255 参数上限。
    val deckTabsState = remember { mutableStateMapOf<String, String>().apply { (if (linkXiaomi) "speaker" else startGroup)?.let { put("group", it) } } }
    val selectedGroup = deckTabsState["group"] ?: "all"
    fun deckTabOf(key: String, fallback: String) = deckTabsState[key] ?: fallback
    fun setDeckTab(key: String, value: String) { deckTabsState[key] = value }
    fun showGroup(key: String) = selectedGroup == "all" || selectedGroup == key
    val openCard: (String) -> Unit = { id ->
        app?.haptics?.lightTick()
        val target = settingsOpenTarget(id)
        target.group?.let { deckTabsState["group"] = it }
        target.deckTabKey?.let { key -> target.deckTab?.let { deckTabsState[key] = it } }
        target.expandIds.forEach { expandedMap[it] = true }
        extraUi.openCardSeq += 1
        extraUi.openCardRequest = id to extraUi.openCardSeq
    }
    LaunchedEffect(extraUi.openCardSeq) {
        if (extraUi.openCardSeq == 0) return@LaunchedEffect
        val id = extraUi.openCardRequest?.first ?: return@LaunchedEffect
        val target = settingsOpenTarget(id)
        val requester = when (id) {
            "quality" -> extraUi.qualityBring
            "storage" -> extraUi.storageBring
            "servers" -> extraUi.serversBring
            "folders_view" -> extraUi.foldersBring
            else -> null
        }
        try {
            withFrameNanos {}
            withFrameNanos {}
            listState.scrollToItem(0)
            withFrameNanos {}
            val step = with(density) { 360.dp.toPx() }
            var guard = 0
            while (guard++ < 30) {
                if (listState.layoutInfo.visibleItemsInfo.any { it.key == target.listItemKey }) break
                val lastIdx = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                if (lastIdx >= listState.layoutInfo.totalItemsCount - 1) break
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) listState.animateScrollBy(step)
                else listState.scrollBy(step)
                withFrameNanos {}
            }
            val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == target.listItemKey }
            if (item != null) {
                listState.scrollToPageItem(item.index)
                withFrameNanos {}
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) delay(180)
                requester?.bringIntoView()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
        }
    }

    // 分组胶囊上的点：这一组里有要处理的才亮，规则同网页
    // 只盯有没有新版本，下载进度走动时整页不重画
    val updates = app?.nativeUpdates
    val hasUpdate = if (updates == null) false else remember(updates, canSettings) {
        updates.status.map { canSettings && it.server.newer || com.trackferry.nativeapp.network.NativeUpdates.isNewer(it.asset.version) }.distinctUntilChanged()
    }.collectAsState(false).value
    fun alertOf(vararg lights: SettingLight?) = worstLight(lights.toList()).takeIf { it != SettingLight.Ok }
    fun serverDown(kind: String, linked: Boolean) = if (linked && !extraUi.servers[kind]?.error.isNullOrBlank()) SettingLight.Warn else null
    val libraryAlert = alertOf(
        if (feiniuLinked && extraUi.feiniuExpired) SettingLight.Bad else null,
        serverDown("navidrome", navidromeLinked),
        serverDown("jellyfin", jellyfinLinked),
        serverDown("emby", embyLinked),
        extraUi.library?.let { musicFolderReport(folderWhy, folderServing, null, it).first.light },
    )
    val findAlert = alertOf(
        if (onlineSources.any { it.enabled && it.down } || subsonicServers.any { it.enabled && it.down }) SettingLight.Warn else null,
        extraUi.acquireStatus?.let { acquireReport(it, 0).light },
    )
    val deviceAlert = if (!canSettings) null else alertOf(
        homeReport(haEnabled, haHasToken, haConnected).light,
        if (hookTargets.any { it.enabled && it.id in extraUi.hooksFailing }) SettingLight.Warn else null,
        extraUi.push?.light,
        if (extraUi.storageFallback) SettingLight.Warn else null,
    )
    val aboutAlert = if (hasUpdate) SettingLight.Warn else null

    val groupTabs = buildList {
        add(SettingGroupTabSpec("all", "全部"))
        if (canSettings) add(SettingGroupTabSpec("library", "曲库", libraryAlert))
        add(SettingGroupTabSpec("play", "播放"))
        if (canSettings) {
            val speakerAlert = alertOf(
                xiaomiReport(xiaomiReported, xiaomiLinked, extraUi.xiaomiRelink).light,
                if ((extraUi.addressKnown || !liveMode) && savedStreamUrl.isBlank() || relayAddressLabel(savedStreamUrl) != null) SettingLight.Warn else null,
            )
            add(SettingGroupTabSpec("speaker", "小爱音箱", speakerAlert))
            add(SettingGroupTabSpec("find", "找歌", findAlert))
        }
        add(SettingGroupTabSpec("device", "设备与安全", deviceAlert))
        add(SettingGroupTabSpec("about", "关于", aboutAlert))
    }

    Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        flingBehavior = rememberIosFlingBehavior(),
        contentPadding = PaddingValues(
            start = DesignTokens.Layout.gutterDp,
            end = DesignTokens.Layout.gutterDp,
            top = statusTop + DesignTokens.Layout.updateBadgeDp + DesignTokens.Layout.spaceMdDp,
            bottom = subPageBottomClearance + navBarBottom(),
        ),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
        modifier = Modifier.fillMaxSize().fadeUnderTopBar(),
    ) {
        item(key = "settings_title") {
            Text(
                text = "设置",
                color = palette.inkBright,
                fontSize = DesignTokens.TypeSize.displayLarge,
                lineHeight = DesignTokens.TypeSize.displayLargeLineHeight,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = DesignTokens.Layout.dockCapsulePaddingDp, bottom = DesignTokens.Layout.dockCapsulePaddingDp),
            )
        }

        // 吸顶分组坞滚动占位槽（真实悬浮胶囊叠在 Box 上层，1:1 复刻 PWA position: sticky; top: 52px）
        item(key = "settings_group_slot") {
            Spacer(modifier = Modifier.height(DesignTokens.Layout.folderTouchDp + DesignTokens.Layout.space2xsDp))
        }

        // ═════════════════════════════════════════════════════════════════════
        // 分组 1：曲库（1:1 对齐 Web Account.tsx：合并「曲库来源」主卡 + 收藏和歌单）
        // ═════════════════════════════════════════════════════════════════════
        if (canSettings && showGroup("library")) {
            item { SettingGroupHeader("曲库") }

            item(key = "deck_library_sources") {
                val facts = extraUi.library
                fun songsOf(kind: String): Int? = facts?.own(kind)
                val syncing = facts?.running == true
                val feiniuReport = libraryServerReport(
                    connecting = feiniuEditing || (!feiniuLinked && isExpanded("feiniu")),
                    linked = feiniuLinked,
                    expired = feiniuLinked && extraUi.feiniuExpired,
                    serving = feiniuServing,
                    error = "",
                    running = feiniuSyncing || syncing,
                    songs = songsOf("feiniu") ?: feiniuTracks,
                )
                fun serverReport(kind: String, connecting: Boolean, linked: Boolean, serving: Boolean) = libraryServerReport(
                    connecting, linked, expired = false, serving, extraUi.servers[kind]?.error.orEmpty(), syncing, songsOf(kind),
                )
                val navidromeReport = serverReport("navidrome", navidromeFormOpen, navidromeLinked, navidromeServing)
                val jellyfinReport = serverReport("jellyfin", jellyfinFormOpen, jellyfinLinked, jellyfinServing)
                val embyReport = serverReport("emby", embyFormOpen, embyLinked, embyServing)
                val (folderReport, folderSays) = musicFolderReport(folderWhy, folderServing, songsOf("files") ?: folderTracks ?: defaultTrackCount.takeIf { it > 0 }, facts)
                // 还没读到时先按上次记住的几个来源写，不闪一下“未启用”
                val deckReport = librarySourcesReport(
                    if (!libraryReported && previousLibraries != null) visibleLibraries.map { libNameOf(it) to SettingLight.Ok }
                    else listOf(
                        "飞牛音乐" to feiniuReport.light,
                        "Navidrome" to navidromeReport.light,
                        "Jellyfin" to jellyfinReport.light,
                        "Emby" to embyReport.light,
                        "音乐文件夹" to folderReport.light,
                    ),
                )
                val libTabs = buildList {
                    add(SettingDeckTabSpec("feiniu", "飞牛音乐", feiniuReport.light) {
val wantsForm = feiniuEditing || (!feiniuLinked && isExpanded("feiniu"))
                        val saysText = when {
                            wantsForm && !feiniuLinked -> "选一台飞牛或填写地址，再用飞牛音乐里的账号登录"
                            feiniuLinked -> "${feiniuServerName.ifBlank { "飞牛" }} · $feiniuUser${if (!feiniuServing) "。关着时曲库不从这里读，再打开不用重新登录" else ""}"
                            else -> "打开后它的歌、封面、歌词、收藏和歌单都进曲库；可以和别的曲库一起开"
                        }
                        SettingSwitchedCard(
                            title = "飞牛音乐",
                            says = saysText,
                            icon = { PlatformDrawableIcon(platformKeyOrName = "feiniu", size = DesignTokens.Layout.nowBarCoverSizeDp) },
                            light = feiniuReport.light,
                            stateLabel = feiniuReport.state,
                            checked = feiniuServing || (wantsForm && !feiniuLinked),
                            onCheckedChange = { next ->
                                if (next && !feiniuLinked) {
                                    feiniuEditing = true
                                    expandedMap["feiniu"] = true
                                } else {
                                    val prevServing = feiniuServing
                                    val prevExpanded = isExpanded("feiniu")
                                    feiniuNotice = null
                                    extraUi.feiniuNoticeIsError = false
                                    feiniuServing = next
                                    if (!next) {
                                        feiniuEditing = false
                                        expandedMap["feiniu"] = false
                                    }
                                    pushLibrarySourcesSwitch("feiniu", next) { err ->
                                        feiniuServing = prevServing
                                        expandedMap["feiniu"] = prevExpanded
                                        feiniuNotice = err
                                        extraUi.feiniuNoticeIsError = true
                                    }
                                }
                            },
                            expanded = (feiniuServing || wantsForm || feiniuLinked) && isExpanded("feiniu"),
                            canExpand = feiniuServing || wantsForm || feiniuLinked,
                            onToggleExpand = { if (feiniuServing || wantsForm || feiniuLinked) toggleCard("feiniu") },
                        ) {
                            if (extraUi.feiniuExpired) Text("飞牛音乐登录已失效，请重新登录", color = palette.bad)
                            if (feiniuLinked && !feiniuEditing && !extraUi.feiniuExpired) {
                                if (feiniuServing) {
                                    LibraryScanInfo(facts?.root, "feiniu")
                                    Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                                }
                                @OptIn(ExperimentalLayoutApi::class)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                                ) {
                                    if (feiniuServing) {
                                        SubActionPill(if (feiniuSyncing) "正在同步…" else "立即同步") {
                                            if (!feiniuSyncing) {
                                                feiniuSyncing = true
                                                scope.launch {
                                                    if (AdminApiHelper.isLive(app)) {
                                                        AdminApiHelper.requestJson(app, "POST", "/api/library/scan")
                                                            .onSuccess { feiniuNotice = "已通知服务端重新同步曲库"; extraUi.feiniuNoticeIsError = false }
                                                            .onFailure { feiniuNotice = it.message ?: "触发同步失败"; extraUi.feiniuNoticeIsError = true }
                                                    } else {
                                                        delay(500L)
                                                        feiniuTracks = library?.tracks?.size ?: feiniuTracks
                                                        feiniuNotice = "同步完成，共 $feiniuTracks 首"
                                                        extraUi.feiniuNoticeIsError = false
                                                    }
                                                    feiniuSyncing = false
                                                }
                                            }
                                        }
                                    }
                                    SubActionPill("换个用户") {
                                        feiniuConfirmUnlink = false
                                        feiniuDraftUrl = feiniuUrl
                                        feiniuDraftUser = feiniuUser
                                        feiniuDraftPw = ""
                                        feiniuEditing = true
                                    }
                                    SubActionPill(
                                        label = if (unlinkingLibKind == "feiniu") "正在断开…" else "断开",
                                        enabled = unlinkingLibKind != "feiniu",
                                    ) { feiniuConfirmUnlink = !feiniuConfirmUnlink }
                                }
                                if (feiniuConfirmUnlink) {
                                    Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                                    SettingConfirmBox(
                                        text = "会删掉保存的登录，曲库里只来自飞牛的歌下次同步时清掉。飞牛里的内容不受影响。",
                                        confirmLabel = if (unlinkingLibKind == "feiniu") "正在断开…" else "确认断开",
                                        onConfirm = { pushMediaServerUnlink("feiniu") },
                                        onCancel = { feiniuConfirmUnlink = false },
                                    )
                                }
                                if (feiniuServing) {
                                    SettingThinDivider()
                                    SettingChoiceRow(
                                        title = "自动同步",
                                        subtitle = "飞牛里新加的歌、收藏和歌单隔多久读一次，没变化时几乎不费资源",
                                        options = listOf("每 5 分钟", "每 15 分钟", "每 30 分钟", "每 1 小时", "每 3 小时", "每 6 小时", "每 12 小时", "每 24 小时", "关"),
                                        selected = feiniuSyncInterval,
                                        onSelect = {
                                            val prevFeiniu = feiniuSyncInterval
                                            val prevFolder = folderScanInterval
                                            feiniuSyncInterval = it
                                            folderScanInterval = it
                                            pushLibraryEvery(parseEveryMinutes(it)) { err ->
                                                rollbackIfCurrent(feiniuSyncInterval, it) {
                                                    feiniuSyncInterval = prevFeiniu
                                                    folderScanInterval = prevFolder
                                                    feiniuNotice = err
                                                    extraUi.feiniuNoticeIsError = true
                                                }
                                            }
                                        },
                                    )
                                }
                                SettingThinDivider()
                                SettingKeyValueRow("地址", feiniuUrl.ifBlank { "未填写" })
                                if (feiniuVersion.isNotBlank()) {
                                    SettingKeyValueRow("版本", feiniuVersion)
                                }
                                agoOf(feiniuLinkedAt).takeIf(String::isNotBlank)?.let { SettingKeyValueRow("连接", it) }
                            } else {
                                if (AdminApiHelper.isLive(app)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                                    ) {
                                        fun discover() {
                                            if (!feiniuDiscovering) {
                                                feiniuDiscovering = true
                                                scope.launch {
                                                    AdminApiHelper.requestJson(app, "GET", "/api/feiniu/discover")
                                                        .onSuccess { obj ->
                                                            feiniuDiscovered.clear()
                                                            val arr = obj.optJSONArray("servers")
                                                            if (arr != null) {
                                                                for (i in 0 until arr.length()) {
                                                                    val s = arr.optJSONObject(i) ?: continue
                                                                    val b = s.optString("base").ifBlank { continue }
                                                                    val nm = s.optString("name").ifBlank { b }
                                                                    val ver = s.optString("version")
                                                                    val lbl = if (ver.isNotBlank()) "$nm ($ver)" else nm
                                                                    feiniuDiscovered.add(Triple(b, lbl, s.optBoolean("gate", false)))
                                                                }
                                                            }
                                                            if (feiniuDiscovered.isEmpty()) {
                                                                val fallback = obj.optString("http_base")
                                                                if (fallback.isNotBlank()) {
                                                                    feiniuDraftUrl = fallback
                                                                    feiniuNotice = "已填入候选地址：$fallback"
                                                                    extraUi.feiniuNoticeIsError = false
                                                                } else {
                                                                    feiniuNotice = "局域网未自动发现飞牛音乐，请手动填写地址"
                                                                    extraUi.feiniuNoticeIsError = false
                                                                }
                                                            }
                                                        }
                                                        .onFailure { err -> feiniuNotice = err.message ?: "自动发现失败"; extraUi.feiniuNoticeIsError = true }
                                                    feiniuDiscovering = false
                                                }
                                            }
                                        }
                                        LaunchedEffect(libraryScope) { discover() }
                                        SubActionPill(if (feiniuDiscovering) "正在查找…" else "重新查找", enabled = !feiniuDiscovering) { discover() }
                                    }
                                    if (feiniuDiscovered.isNotEmpty()) {
                                        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                                        Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp)) {
                                            feiniuDiscovered.forEach { (base, lbl, gate) ->
                                                SubActionPill("$lbl · $base") {
                                                    feiniuDraftUrl = base
                                                    if (gate) feiniuShowCode = true
                                                    feiniuNotice = "已填入 $base"
                                                    extraUi.feiniuNoticeIsError = false
                                                }
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                                }
                                SubAddressField(label = "飞牛地址", value = feiniuDraftUrl, onValueChange = { feiniuDraftUrl = it })
                                Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                                Text(
                                    text = if (feiniuDraftUrl.trim().startsWith("http://", ignoreCase = true)) {
                                        "如果飞牛没有跳转到 HTTPS，登录凭据和会话会通过未加密的连接传输。请只在可信局域网使用。"
                                    } else {
                                        "粘贴打开飞牛音乐的完整地址。使用 HTTP 80 端口时，可填 http://192.168.1.10:80。"
                                    },
                                    color = palette.ink3,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                )
                                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                                SubAddressField(label = "用户名", value = feiniuDraftUser, onValueChange = { feiniuDraftUser = it })
                                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                                SubPasswordField(label = "密码", value = feiniuDraftPw, onValueChange = { feiniuDraftPw = it })
                                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                                if (feiniuShowCode) {
                                    SubPasswordField(label = "访问码", value = feiniuDraftCode, onValueChange = { feiniuDraftCode = it })
                                } else {
                                    Text(
                                        text = "填写访问码",
                                        color = palette.stone,
                                        fontSize = DesignTokens.TypeSize.micro,
                                        modifier = Modifier.clickable { feiniuShowCode = true },
                                    )
                                }
                                Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                                Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                                    SubActionPill(if (extraUi.feiniuConnecting) "正在连接…" else "连接", accent = true, enabled = !extraUi.feiniuConnecting) {
                                        if (extraUi.feiniuConnecting) return@SubActionPill
                                        if (feiniuDraftUrl.isBlank() || feiniuDraftUser.isBlank()) {
                                            feiniuNotice = "请填写飞牛地址和用户名"
                                            extraUi.feiniuNoticeIsError = true
                                        } else if (!AdminApiHelper.isLive(app)) {
                                            feiniuUrl = feiniuDraftUrl.trim()
                                            feiniuUser = feiniuDraftUser.trim()
                                            feiniuLinked = true
                                            feiniuServing = true
                                            feiniuEditing = false
                                            feiniuNotice = null
                                            extraUi.feiniuNoticeIsError = false
                                        } else {
                                            extraUi.feiniuConnecting = true
                                            feiniuNotice = null
                                            extraUi.feiniuNoticeIsError = false
                                            scope.launch {
                                                val body = JSONObject()
                                                    .put("base", feiniuDraftUrl.trim())
                                                    .put("user", feiniuDraftUser.trim())
                                                    .put("password", feiniuDraftPw)
                                                    .put("code", feiniuDraftCode.trim())
                                                AdminApiHelper.requestJson(app, "POST", "/api/feiniu", body)
                                                    .onSuccess {
                                                        feiniuUrl = feiniuDraftUrl.trim()
                                                        feiniuUser = feiniuDraftUser.trim()
                                                        feiniuDraftPw = ""
                                                        feiniuLinked = true
                                                        extraUi.feiniuExpired = false
                                                        feiniuServing = true
                                                        feiniuEditing = false
                                                        feiniuNotice = "连接成功，正在同步曲库"
                                                        extraUi.feiniuNoticeIsError = false
                                                    }
                                                    .onFailure { err ->
                                                        feiniuNotice = err.message ?: "连接飞牛音乐失败"
                                                        extraUi.feiniuNoticeIsError = true
                                                    }
                                                extraUi.feiniuConnecting = false
                                            }
                                        }
                                    }
                                    SubActionPill("取消", enabled = !extraUi.feiniuConnecting) {
                                        feiniuEditing = false
                                        if (!feiniuLinked) expandedMap["feiniu"] = false
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "密码只用于登录，不保存。平时用飞牛账号授权登录的用户，要先在飞牛音乐里设过密码。",
                                    color = palette.ink3,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                )
                            }
                            if (!feiniuNotice.isNullOrBlank()) {
                                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                                Text(
                                    feiniuNotice.orEmpty(),
                                    color = if (extraUi.feiniuNoticeIsError) palette.bad else palette.teal,
                                    fontSize = DesignTokens.TypeSize.micro,
                                )
                            }
                        }
                    })
                    add(SettingDeckTabSpec("navidrome", "Navidrome", navidromeReport.light) {
LibraryServerSettingCard(
                        name = "Navidrome",
                        report = navidromeReport,
                        view = extraUi.servers["navidrome"],
                        facts = facts, details = extraUi.linkedLibraries, probe = extraUi.mediaReports["navidrome"],
                        interval = feiniuSyncInterval, changeInterval = { next ->
                            val previous = feiniuSyncInterval
                            pushLibraryEvery(parseEveryMinutes(next)) { err ->
                                if (feiniuSyncInterval == next) {
                                    feiniuSyncInterval = previous
                                    folderScanInterval = previous
                                }
                                navidromeNotice = err
                                extraUi.navidromeNoticeIsError = true
                            }
                            feiniuSyncInterval = next
                            folderScanInterval = next
                        },
                        defaultPort = 4533,
                        supportsApiKey = false,
                        tokenHint = "密码只用来算出一个令牌，不保存；改了密码，令牌就跟着失效。",
                        keyHint = null,
                        linked = navidromeLinked,
                        serving = navidromeServing,
                        formOpen = navidromeFormOpen,
                        url = navidromeUrl,
                        user = navidromeUser,
                        secret = navidromePw,
                        byKey = false,
                        confirmUnlink = navidromeConfirmUnlink,
                        unlinking = unlinkingLibKind == "navidrome",
                        connecting = extraUi.mediaConnectingKind == "navidrome",
                        canConnect = extraUi.mediaConnectingKind == null,
                        notice = navidromeNotice,
                        noticeIsError = extraUi.navidromeNoticeIsError,
                        expanded = (navidromeServing || navidromeFormOpen || navidromeLinked) && isExpanded("navidrome"),
                        onToggleExpand = { if (navidromeServing || navidromeFormOpen || navidromeLinked) toggleCard("navidrome") },
                        onUrlChange = { navidromeUrl = it },
                        onUserChange = { navidromeUser = it },
                        onSecretChange = { navidromePw = it },
                        onByKeyChange = {},
                        onToggleServing = { next ->
                            if (next && !navidromeLinked) {
                                navidromeFormOpen = true
                                expandedMap["navidrome"] = true
                            } else {
                                val prevServing = navidromeServing
                                val prevExpanded = isExpanded("navidrome")
                                navidromeNotice = null
                                extraUi.navidromeNoticeIsError = false
                                navidromeServing = next
                                if (!next) {
                                    navidromeFormOpen = false
                                    expandedMap["navidrome"] = false
                                }
                                pushLibrarySourcesSwitch("", next, serverKind = "navidrome") { err ->
                                    navidromeServing = prevServing
                                    expandedMap["navidrome"] = prevExpanded
                                    navidromeNotice = err
                                    extraUi.navidromeNoticeIsError = true
                                }
                            }
                        },
                        onConnect = {
                            if (navidromeUrl.isNotBlank() && navidromeUser.isNotBlank()) {
                                navidromeNotice = "正在探测并连接 Navidrome…"
                                extraUi.navidromeNoticeIsError = false
                                pushMediaServerConnect("navidrome", navidromeUrl, navidromeUser, navidromePw, false) { ok, msg ->
                                    if (ok) {
                                        navidromeLinked = true
                                        navidromeServing = true
                                        navidromeFormOpen = false
                                        navidromePw = ""
                                    }
                                    navidromeNotice = msg
                                    extraUi.navidromeNoticeIsError = !ok
                                }
                            }
                        },
                        onCancelForm = {
                            navidromeFormOpen = false
                            if (!navidromeLinked) expandedMap["navidrome"] = false
                        },
                        onEditUser = { navidromeConfirmUnlink = false; navidromeFormOpen = true },
                        onAskUnlink = { navidromeConfirmUnlink = !navidromeConfirmUnlink },
                        onConfirmUnlink = { pushMediaServerUnlink("navidrome") },
                        onCancelUnlink = { navidromeConfirmUnlink = false },
                        onSync = {
                            if (AdminApiHelper.isLive(app)) {
                                scope.launch {
                                    AdminApiHelper.requestJson(app, "POST", "/api/library/scan")
                                        .onSuccess { navidromeNotice = "已通知服务端同步 Navidrome"; extraUi.navidromeNoticeIsError = false }
                                        .onFailure { navidromeNotice = it.message ?: "触发同步失败"; extraUi.navidromeNoticeIsError = true }
                                }
                            } else {
                                navidromeNotice = "已触发 Navidrome 同步"
                                extraUi.navidromeNoticeIsError = false
                            }
                        },
                    )
                    })
                    add(SettingDeckTabSpec("jellyfin", "Jellyfin", jellyfinReport.light) {
LibraryServerSettingCard(
                        name = "Jellyfin",
                        report = jellyfinReport,
                        view = extraUi.servers["jellyfin"],
                        facts = facts, details = extraUi.linkedLibraries, probe = extraUi.mediaReports["jellyfin"],
                        interval = feiniuSyncInterval, changeInterval = { next ->
                            val previous = feiniuSyncInterval
                            pushLibraryEvery(parseEveryMinutes(next)) { err ->
                                if (feiniuSyncInterval == next) {
                                    feiniuSyncInterval = previous
                                    folderScanInterval = previous
                                }
                                jellyfinNotice = err
                                extraUi.jellyfinNoticeIsError = true
                            }
                            feiniuSyncInterval = next
                            folderScanInterval = next
                        },
                        defaultPort = 8096,
                        supportsApiKey = true,
                        tokenHint = "密码只用来换 Jellyfin 发的访问令牌，不保存；在 Jellyfin 控制台的「设备」里能看到并随时撤销。",
                        keyHint = "在 Jellyfin 控制台 → 高级 → API 密钥里新建一把，名字写 TrackFerry 好认。密钥只存在这台机器上，不用了就在那里撤销；断开连接不会撤销它。",
                        linked = jellyfinLinked,
                        serving = jellyfinServing,
                        formOpen = jellyfinFormOpen,
                        url = jellyfinUrl,
                        user = jellyfinUser,
                        secret = jellyfinSecret,
                        byKey = jellyfinByKey,
                        confirmUnlink = jellyfinConfirmUnlink,
                        unlinking = unlinkingLibKind == "jellyfin",
                        connecting = extraUi.mediaConnectingKind == "jellyfin",
                        canConnect = extraUi.mediaConnectingKind == null,
                        notice = jellyfinNotice,
                        noticeIsError = extraUi.jellyfinNoticeIsError,
                        expanded = (jellyfinServing || jellyfinFormOpen || jellyfinLinked) && isExpanded("jellyfin"),
                        onToggleExpand = { if (jellyfinServing || jellyfinFormOpen || jellyfinLinked) toggleCard("jellyfin") },
                        onUrlChange = { jellyfinUrl = it },
                        onUserChange = { jellyfinUser = it },
                        onSecretChange = { jellyfinSecret = it },
                        onByKeyChange = { jellyfinByKey = it; jellyfinSecret = "" },
                        onToggleServing = { next ->
                            if (next && !jellyfinLinked) {
                                jellyfinFormOpen = true
                                expandedMap["jellyfin"] = true
                            } else {
                                val prevServing = jellyfinServing
                                val prevExpanded = isExpanded("jellyfin")
                                jellyfinNotice = null
                                extraUi.jellyfinNoticeIsError = false
                                jellyfinServing = next
                                if (!next) {
                                    jellyfinFormOpen = false
                                    expandedMap["jellyfin"] = false
                                }
                                pushLibrarySourcesSwitch("", next, serverKind = "jellyfin") { err ->
                                    jellyfinServing = prevServing
                                    expandedMap["jellyfin"] = prevExpanded
                                    jellyfinNotice = err
                                    extraUi.jellyfinNoticeIsError = true
                                }
                            }
                        },
                        onConnect = {
                            if (jellyfinUrl.isNotBlank() && (jellyfinByKey || jellyfinUser.isNotBlank())) {
                                jellyfinNotice = "正在探测并连接 Jellyfin…"
                                extraUi.jellyfinNoticeIsError = false
                                pushMediaServerConnect("jellyfin", jellyfinUrl, jellyfinUser, jellyfinSecret, jellyfinByKey) { ok, msg ->
                                    if (ok) {
                                        jellyfinLinked = true
                                        jellyfinServing = true
                                        jellyfinFormOpen = false
                                        jellyfinSecret = ""
                                    }
                                    jellyfinNotice = msg
                                    extraUi.jellyfinNoticeIsError = !ok
                                }
                            }
                        },
                        onCancelForm = {
                            jellyfinFormOpen = false
                            if (!jellyfinLinked) expandedMap["jellyfin"] = false
                        },
                        onEditUser = { jellyfinConfirmUnlink = false; jellyfinFormOpen = true },
                        onAskUnlink = { jellyfinConfirmUnlink = !jellyfinConfirmUnlink },
                        onConfirmUnlink = { pushMediaServerUnlink("jellyfin") },
                        onCancelUnlink = { jellyfinConfirmUnlink = false },
                        onSync = {
                            if (AdminApiHelper.isLive(app)) {
                                scope.launch {
                                    AdminApiHelper.requestJson(app, "POST", "/api/library/scan")
                                        .onSuccess { jellyfinNotice = "已通知服务端同步 Jellyfin"; extraUi.jellyfinNoticeIsError = false }
                                        .onFailure { jellyfinNotice = it.message ?: "触发同步失败"; extraUi.jellyfinNoticeIsError = true }
                                }
                            } else {
                                jellyfinNotice = "已触发 Jellyfin 同步"
                                extraUi.jellyfinNoticeIsError = false
                            }
                        },
                    )
                    })
                    add(SettingDeckTabSpec("emby", "Emby", embyReport.light) {
LibraryServerSettingCard(
                        name = "Emby",
                        report = embyReport,
                        view = extraUi.servers["emby"],
                        facts = facts, details = extraUi.linkedLibraries, probe = extraUi.mediaReports["emby"],
                        interval = feiniuSyncInterval, changeInterval = { next ->
                            val previous = feiniuSyncInterval
                            pushLibraryEvery(parseEveryMinutes(next)) { err ->
                                if (feiniuSyncInterval == next) {
                                    feiniuSyncInterval = previous
                                    folderScanInterval = previous
                                }
                                embyNotice = err
                                extraUi.embyNoticeIsError = true
                            }
                            feiniuSyncInterval = next
                            folderScanInterval = next
                        },
                        defaultPort = 8096,
                        supportsApiKey = true,
                        tokenHint = "密码只用来换 Emby 发的访问令牌，不保存；在 Emby 控制台的「设备」里能看到并随时撤销。",
                        keyHint = "在 Emby 控制台 → 高级 → API 密钥里新建一把，名字写 TrackFerry 好认。密钥只存在这台机器上，不用了就在那里撤销；断开连接不会撤销它。",
                        linked = embyLinked,
                        serving = embyServing,
                        formOpen = embyFormOpen,
                        url = embyUrl,
                        user = embyUser,
                        secret = embySecret,
                        byKey = embyByKey,
                        confirmUnlink = embyConfirmUnlink,
                        unlinking = unlinkingLibKind == "emby",
                        connecting = extraUi.mediaConnectingKind == "emby",
                        canConnect = extraUi.mediaConnectingKind == null,
                        notice = embyNotice,
                        noticeIsError = extraUi.embyNoticeIsError,
                        expanded = (embyServing || embyFormOpen || embyLinked) && isExpanded("emby"),
                        onToggleExpand = { if (embyServing || embyFormOpen || embyLinked) toggleCard("emby") },
                        onUrlChange = { embyUrl = it },
                        onUserChange = { embyUser = it },
                        onSecretChange = { embySecret = it },
                        onByKeyChange = { embyByKey = it; embySecret = "" },
                        onToggleServing = { next ->
                            if (next && !embyLinked) {
                                embyFormOpen = true
                                expandedMap["emby"] = true
                            } else {
                                val prevServing = embyServing
                                val prevExpanded = isExpanded("emby")
                                embyNotice = null
                                extraUi.embyNoticeIsError = false
                                embyServing = next
                                if (!next) {
                                    embyFormOpen = false
                                    expandedMap["emby"] = false
                                }
                                pushLibrarySourcesSwitch("", next, serverKind = "emby") { err ->
                                    embyServing = prevServing
                                    expandedMap["emby"] = prevExpanded
                                    embyNotice = err
                                    extraUi.embyNoticeIsError = true
                                }
                            }
                        },
                        onConnect = {
                            if (embyUrl.isNotBlank() && (embyByKey || embyUser.isNotBlank())) {
                                embyNotice = "正在探测并连接 Emby…"
                                extraUi.embyNoticeIsError = false
                                pushMediaServerConnect("emby", embyUrl, embyUser, embySecret, embyByKey) { ok, msg ->
                                    if (ok) {
                                        embyLinked = true
                                        embyServing = true
                                        embyFormOpen = false
                                        embySecret = ""
                                    }
                                    embyNotice = msg
                                    extraUi.embyNoticeIsError = !ok
                                }
                            }
                        },
                        onCancelForm = {
                            embyFormOpen = false
                            if (!embyLinked) expandedMap["emby"] = false
                        },
                        onEditUser = { embyConfirmUnlink = false; embyFormOpen = true },
                        onAskUnlink = { embyConfirmUnlink = !embyConfirmUnlink },
                        onConfirmUnlink = { pushMediaServerUnlink("emby") },
                        onCancelUnlink = { embyConfirmUnlink = false },
                        onSync = {
                            if (AdminApiHelper.isLive(app)) {
                                scope.launch {
                                    AdminApiHelper.requestJson(app, "POST", "/api/library/scan")
                                        .onSuccess { embyNotice = "已通知服务端同步 Emby"; extraUi.embyNoticeIsError = false }
                                        .onFailure { embyNotice = it.message ?: "触发同步失败"; extraUi.embyNoticeIsError = true }
                                }
                            } else {
                                embyNotice = "已触发 Emby 同步"
                                extraUi.embyNoticeIsError = false
                            }
                        },
                    )
                    })
                    add(SettingDeckTabSpec("files", "音乐文件夹", folderReport.light) {
FolderSettingCard(
                        report = folderReport,
                        says = folderSays,
                        serving = folderServing,
                        scanning = extraUi.folderScanning,
                        artistCount = defaultArtistCount,
                        scanInterval = folderScanInterval,
                        infoExpanded = extraUi.folderInfoExpanded,
                        expanded = isExpanded("folder"),
                        onToggleServing = { next ->
                            val prevServing = folderServing
                            val prevExpanded = isExpanded("folder")
                            folderServing = next
                            if (!next) expandedMap["folder"] = false
                            pushLibrarySourcesSwitch("folder", next) { err ->
                                folderServing = prevServing
                                expandedMap["folder"] = prevExpanded
                                extraUi.folderNoticeIsError = true
                                extraUi.folderForgetMsg = err
                            }
                        },
                        onToggleExpand = { toggleCard("folder") },
                        onSelectInterval = {
                            val prevFeiniu = feiniuSyncInterval
                            val prevFolder = folderScanInterval
                            folderScanInterval = it
                            feiniuSyncInterval = it
                            extraUi.folderNoticeIsError = false
                            pushLibraryEvery(parseEveryMinutes(it)) { err ->
                                rollbackIfCurrent(folderScanInterval, it) {
                                    folderScanInterval = prevFolder
                                    feiniuSyncInterval = prevFeiniu
                                    extraUi.folderNoticeIsError = true
                                    extraUi.folderForgetMsg = err
                                }
                            }
                        },
                        onScan = {
                            if (!extraUi.folderScanning && !extraUi.folderForgetBusy) {
                                extraUi.folderForgetMsg = null
                                extraUi.folderNoticeIsError = false
                                extraUi.folderScanError = null
                                extraUi.folderScanning = true
                                scope.launch {
                                    if (AdminApiHelper.isLive(app)) {
                                        AdminApiHelper.requestJson(app, "POST", "/api/library/scan")
                                            .onSuccess {
                                                refreshLibraryCardState()
                                            }
                                            .onFailure { err ->
                                                extraUi.folderScanning = false
                                                extraUi.folderNoticeIsError = true
                                                extraUi.folderForgetMsg = err.message ?: "启动扫描失败"
                                            }
                                    } else {
                                        delay(500L)
                                        extraUi.folderScanning = false
                                    }
                                }
                            }
                        },
                        onToggleInfo = { extraUi.folderInfoExpanded = !extraUi.folderInfoExpanded },
                        folders = {
                            if (AdminApiHelper.isLive(app)) MusicFolders(
                                request = { method, path, body -> AdminApiHelper.requestJson(app, method, path, body).getOrThrow() },
                                onChanged = { added ->
                                    // 加了文件夹就是要用它：音乐文件夹还关着时顺手打开
                                    if (added) {
                                        folderWhy = ""
                                        if (!folderServing) {
                                            folderServing = true
                                            pushLibrarySourcesSwitch("folder", true) { err ->
                                                folderServing = false
                                                extraUi.folderNoticeIsError = true
                                                extraUi.folderForgetMsg = err
                                            }
                                        }
                                    }
                                    scope.launch { refreshLibraryCardState() }
                                },
                            )
                        },
                        folderWhy = folderWhy,
                        forgetMessage = extraUi.folderForgetMsg ?: extraUi.folderScanError,
                        forgetMessageIsError = extraUi.folderForgetMsg == null || extraUi.folderNoticeIsError,
                        canForgetEmpty = extraUi.folderCanForgetEmpty,
                        ownTracks = extraUi.folderOwnTracks,
                        confirmingForget = extraUi.folderConfirmForget,
                        forgetBusy = extraUi.folderForgetBusy,
                        onAskForgetEmpty = {
                            if (!extraUi.folderScanning && !extraUi.folderForgetBusy) {
                                extraUi.folderConfirmForget = true
                            }
                        },
                        onCancelForgetEmpty = { extraUi.folderConfirmForget = false },
                        onConfirmForgetEmpty = {
                            if (extraUi.folderScanning || extraUi.folderForgetBusy) return@FolderSettingCard
                            extraUi.folderConfirmForget = false
                            extraUi.folderForgetMsg = null
                            extraUi.folderNoticeIsError = false
                            if (!AdminApiHelper.isLive(app)) {
                                extraUi.folderForgetMsg = "已清理空目录记录（演示）"
                            } else {
                                extraUi.folderForgetBusy = true
                                scope.launch {
                                    AdminApiHelper.requestJson(app, "POST", "/api/library/forget-empty")
                                        .onSuccess { response ->
                                            val started = forgetEmptyStarted(response)
                                            extraUi.folderNoticeIsError = !started
                                            extraUi.folderForgetMsg = if (started) null else "未开始清理，请稍后重试"
                                            if (started) extraUi.folderScanning = true
                                            refreshLibraryCardState()
                                        }
                                        .onFailure { err ->
                                            extraUi.folderNoticeIsError = true
                                            extraUi.folderForgetMsg = err.message ?: "清理失败"
                                        }
                                    extraUi.folderForgetBusy = false
                                }
                            }
                        },
                        loading = liveMode && !libraryLoadFinished && previousLibraries == null,
                    )
                    })
                    if (effectiveOrder.size > 1) {
                        add(SettingDeckTabSpec("order", "来源顺序", SettingLight.Ok) {
                SettingAccordionCard(
                    title = "来源顺序",
                    says = "同一首歌几处都有时只显示一份，放排在前面的；它连不上就换下一份" +
                        (facts?.merged(effectiveOrder)?.takeIf { it > 0 }?.let { "。现在合并了 ${com.trackferry.nativeapp.core.grouped(it)} 首重复的" } ?: ""),
                    icon = { SourceBadgeIcon("library", size = DesignTokens.Layout.chipRadiusDp, cornerRadius = 6.dp) },
                    light = SettingLight.Ok,
                    stateLabel = "${effectiveOrder.size} 个来源",
                    expanded = isExpanded("order"),
                    onToggle = { toggleCard("order") },
                ) {
                    if (liveMode && !extraUi.orderKnown) {
                        SettingUnread(extraUi.orderReadError) {
                            extraUi.orderReadError = null
                            scope.launch { refreshLibraryCardState() }
                        }
                        return@SettingAccordionCard
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        effectiveOrder.forEachIndexed { idx, key ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                                    .background(palette.elevated.copy(alpha = 0.52f))
                                    .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("${idx + 1}", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.width(DesignTokens.Layout.playerCoverRadiusDp))
                                SourceBadgeIcon(source = if (key == "files") "folder" else key, size = DesignTokens.Layout.gutterDp)
                                Column(Modifier.weight(1f).padding(start = DesignTokens.Layout.spaceMdDp)) {
                                    Text(libNameOf(key), color = palette.inkBright, fontSize = DesignTokens.TypeSize.body)
                                    extraUi.library?.own(key)?.takeIf { it >= 0 }?.let { Text("$it 首", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption) }
                                }
                                SubMiniOrderButton("↑", enabled = !extraUi.orderSaving && idx > 0) {
                                    val fromPos = customLibOrder.indexOf(key)
                                    val prevKey = effectiveOrder[idx - 1]
                                    val toPos = customLibOrder.indexOf(prevKey)
                                    if (fromPos >= 0 && toPos >= 0) {
                                        val prevOrder = customLibOrder.toList()
                                        extraUi.libraryOrderError = null
                                        customLibOrder[fromPos] = prevKey
                                        customLibOrder[toPos] = key
                                        val enabledSet = effectiveOrder.toSet()
                                        pushLibraryOrder(customLibOrder.filter { it in enabledSet }) { err ->
                                            customLibOrder.clear()
                                            customLibOrder.addAll(prevOrder)
                                            extraUi.libraryOrderError = err
                                        }
                                    }
                                }
                                Spacer(Modifier.width(DesignTokens.Layout.sheetHandleHeightDp))
                                SubMiniOrderButton("↓", enabled = !extraUi.orderSaving && idx < effectiveOrder.lastIndex) {
                                    val fromPos = customLibOrder.indexOf(key)
                                    val nextKey = effectiveOrder[idx + 1]
                                    val toPos = customLibOrder.indexOf(nextKey)
                                    if (fromPos >= 0 && toPos >= 0) {
                                        val prevOrder = customLibOrder.toList()
                                        extraUi.libraryOrderError = null
                                        customLibOrder[fromPos] = nextKey
                                        customLibOrder[toPos] = key
                                        val enabledSet = effectiveOrder.toSet()
                                        pushLibraryOrder(customLibOrder.filter { it in enabledSet }) { err ->
                                            customLibOrder.clear()
                                            customLibOrder.addAll(prevOrder)
                                            extraUi.libraryOrderError = err
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (!extraUi.libraryOrderError.isNullOrBlank()) {
                        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                        Text(extraUi.libraryOrderError.orEmpty(), color = palette.bad, fontSize = DesignTokens.TypeSize.micro)
                    }
                    SettingThinDivider()
                    SettingKeyValueRow("判断重复", "歌名、歌手相同，时长相差 3 秒以内；同一个来源里的两份不算重复")
                    SettingKeyValueRow("收藏", "点收藏，每个有这首歌的服务器都会记上；文件夹里的歌记在这台 NAS 上")
                    SettingKeyValueRow("歌单", "收藏和歌单存在服务器上时，各服务器的歌单都列出来；往歌单里加歌，加的是那个服务器上的那份")
                }

                        })
                    }
                }
                SettingDeckCard(
                    title = "曲库来源",
                    says = "连接飞牛、Navidrome、Jellyfin、Emby 或音乐文件夹，并可排序",
                    icon = {
                        SvgPathIcon(
                            pathData = "M4 18.5h16M6 14.5h12M8 5.5h8l2 5H6l2-5zM6 10.5v4M18 10.5v4",
                            tint = palette.ink2,
                            size = DesignTokens.Layout.chipRadiusDp,
                        )
                    },
                    expanded = isExpanded("deck_library_sources"),
                    onToggle = { toggleCard("deck_library_sources") },
                    light = deckReport.light,
                    stateLabel = deckReport.state,
                    tabs = libTabs,
                    selectedTabId = deckTabOf("lib", visibleLibraries.firstOrNull() ?: "feiniu"),
                    onSelectTab = { setDeckTab("lib", it) },
                )
            }

        item {
            val homeLabel = if (listsHome == "local") "TrackFerry" else "曲库服务器"
            SettingAccordionCard(
                title = "收藏和歌单",
                says = "新歌单默认建在哪；收藏两边都会记",
                icon = { SettingNotesIcon(tint = palette.ink2) },
                light = if (extraUi.listsKnown || !liveMode) SettingLight.Ok else SettingLight.Off,
                stateLabel = if (extraUi.listsKnown || !liveMode) homeLabel else null,
                expanded = isExpanded("lists"),
                onToggle = { toggleCard("lists") },
            ) {
                SettingRadioCardOption(
                    title = "TrackFerry",
                    subtitle = "存在这台 NAS 上，曲库的歌、在线的歌都能放；榜单存成歌单也用它",
                    selected = listsHome == "local",
                    enabled = true,
                    onClick = { pendingListsHome = if (listsHome == "local") null else "local" },
                )
                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                SettingRadioCardOption(
                    title = "曲库服务器",
                    subtitle = if (hasActiveServerLib) "语音点歌单找服务器上的，只放得进服务器自己有的歌" else "还没有开着的曲库服务器",
                    selected = listsHome == "server",
                    enabled = hasActiveServerLib,
                    onClick = { pendingListsHome = if (listsHome == "server") null else "server" },
                )
                if (pendingListsHome != null) {
                    val targetName = if (pendingListsHome == "local") "TrackFerry" else "曲库服务器"
                    Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                    SettingConfirmBox(
                        text = "改成默认用$targetName？两边已有的收藏和歌单都不动，曲库页里照样能按来源看到。",
                        confirmLabel = if (extraUi.listsBusy == "home") "正在切换" else "确认切换",
                        destructive = false,
                        onConfirm = onConfirm@{
                            // 连点两下时第二次已被清空，直接忽略，别用 !! 让应用闪退
                            val target = pendingListsHome ?: return@onConfirm
                            if (extraUi.listsBusy.isNotEmpty()) return@onConfirm
                            if (!AdminApiHelper.isLive(app)) {
                                listsHome = target
                                pendingListsHome = null
                                return@onConfirm
                            }
                            // 存上了才换过去，没存上时留在原来的
                            extraUi.listsBusy = "home"
                            scope.launch {
                                AdminApiHelper.requestJson(app, "PUT", "/api/lists/home", JSONObject().put("home", target))
                                    .onSuccess {
                                        listsHome = target
                                        pendingListsHome = null
                                        listsCopiedMsg = null
                                        scope.launch { app?.repository?.syncLibrary() }
                                    }
                                    .onFailure { listsCopiedMsg = it.message ?: "切换存放位置失败" }
                                extraUi.listsBusy = ""
                            }
                        },
                        onCancel = { if (extraUi.listsBusy != "home") pendingListsHome = null },
                    )
                }
                if (hasActiveServerLib) {
                    Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                    SubActionPill(if (extraUi.listsBusy == "copy") "正在复制" else "把曲库服务器上的复制一份过来", enabled = extraUi.listsBusy.isEmpty()) {
                        if (!AdminApiHelper.isLive(app)) {
                            listsCopiedMsg = "没有新的可复制，本地已经都有了（演示）"
                        } else {
                            listsCopiedMsg = null
                            extraUi.listsBusy = "copy"
                            scope.launch {
                                AdminApiHelper.requestJson(app, "POST", "/api/lists/copy-feiniu")
                                    .onSuccess { obj ->
                                        val favs = obj.optInt("favorites", 0)
                                        val pls = obj.optInt("lists", 0)
                                        val songs = obj.optInt("songs", 0)
                                        listsCopiedMsg = if (favs + pls + songs == 0) {
                                            "没有新的可复制，本地已经都有了"
                                        } else {
                                            "复制好了：收藏 $favs 首，新歌单 $pls 张，歌单里的歌 $songs 首"
                                        }
                                        scope.launch { app?.repository?.syncLibrary() }
                                    }
                                    .onFailure { listsCopiedMsg = it.message ?: "复制失败" }
                                extraUi.listsBusy = ""
                            }
                        }
                    }
                }
                if (!listsCopiedMsg.isNullOrBlank()) {
                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                    Text(listsCopiedMsg.orEmpty(), color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                }
            }
        }

            item(key = "library_folders") {
                Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp)) {
                    Box(modifier = Modifier.fillMaxWidth().bringIntoViewRequester(extraUi.foldersBring)) {
                        FoldersViewCard(app, extraUi.folderView, libraryScope to visibleLibraries, isExpanded("folders_view"), { toggleCard("folders_view") }, onSaveFailed = { expandedMap["folders_view"] = true }, actionScope = scope)
                    }
                    MvFoldersCard(app, extraUi.mv, isExpanded("mv_folders"), { toggleCard("mv_folders") }, actionScope = scope)
                }
            }
        }

        // ═════════════════════════════════════════════════════════════════════
        // 分组 2：播放（使用模式 + 音质 + 连接，1:1 对齐 Web Account.tsx）
        // ═════════════════════════════════════════════════════════════════════
        if (showGroup("play")) {
        item { SettingGroupHeader("播放") }
        if (currentMe.canChangeMode && app != null) item {
            LiquidGlassSurface(
                shape = RoundedCornerShape(DesignTokens.Layout.chipRadiusDp),
                elevation = DesignTokens.Layout.hairlineDp * 0,
                fillOverride = settingCardFill(palette),
                blurRadius = DesignTokens.Layout.hairlineDp * 0,
            ) {
                ModeRow(listening = false) { app.openExperience() }
            }
        }

        item(key = "quality_card") {
            val serverCfg by (app?.serverConfig?.collectAsState() ?: remember { mutableStateOf(com.trackferry.nativeapp.model.ServerConfig()) })
            val hasBoth = serverCfg.lanUrl.isNotBlank() && serverCfg.wanUrl.isNotBlank() && serverCfg.lanUrl != serverCfg.wanUrl
            val usingAway = app?.isAwayQualityContext() == true
            val activeTier = if (usingAway) serverCfg.wanQuality else serverCfg.lanQuality
            fun tierLabel(t: com.trackferry.nativeapp.model.QualityTier) = if (t == com.trackferry.nativeapp.model.QualityTier.Original) "原文件" else "${t.bitrateKbps}k"
            fun parseTier(label: String) = when (label) {
                "320k" -> com.trackferry.nativeapp.model.QualityTier.High320
                "192k" -> com.trackferry.nativeapp.model.QualityTier.Standard192
                "128k" -> com.trackferry.nativeapp.model.QualityTier.Saver128
                else -> com.trackferry.nativeapp.model.QualityTier.Original
            }
            fun saveQuality(path: String, body: JSONObject, method: String = "PUT", apply: () -> Unit) {
                if (!canSettings) return
                if (!liveMode) return apply()
                scope.launch {
                    qualityWrites.save(path, { AdminApiHelper.requestJson(app, method, path, body) }, apply)
                }
            }
            val convertingSpeakers = qualitySpeakers.count { it.third }
            val localSummary = if (hasBoth) {
                "在家 ${tierLabel(serverCfg.lanQuality)} · 在外 ${tierLabel(serverCfg.wanQuality)}"
            } else if (activeTier != com.trackferry.nativeapp.model.QualityTier.Original) {
                "本机 ${activeTier.bitrateKbps}k${if (webCodec == "aac") " AAC" else " MP3"}"
            } else {
                "本机原文件"
            }
            val qualitySays = listOfNotNull(
                localSummary,
                if (canSettings && castMp3) "投屏 MP3" else null,
                if (canSettings && convertingSpeakers > 0) "$convertingSpeakers 台音箱转 MP3" else null,
                if (canSettings && onlineQuality == "standard") "线上省流量" else null,
            ).joinToString(" · ")

            Box(modifier = Modifier.fillMaxWidth().bringIntoViewRequester(extraUi.qualityBring)) {
            SettingAccordionCard(
                title = "音质",
                says = qualitySays,
                icon = { SettingNotesIcon(tint = palette.ink2) },
                expanded = isExpanded("quality"),
                onToggle = { toggleCard("quality") },
            ) {
                // 块 1：曲库（单地址显示一行并绑定当前实际生效线路，双地址分「在家」「在外」两行，不出现 LAN/WAN）
                SettingQualityTile(title = "曲库", subtitle = "音乐文件夹、飞牛、Navidrome、Jellyfin、Emby") {
                    if (hasBoth) {
                        SettingSegmentedRow(
                            title = "在家",
                            subtitle = if (serverCfg.lanQuality == com.trackferry.nativeapp.model.QualityTier.Original) "原文件直出" else "超过 ${serverCfg.lanQuality.bitrateKbps}k 时先转小再放",
                            options = listOf("原文件", "320k", "192k", "128k"),
                            selected = tierLabel(serverCfg.lanQuality),
                            onSelect = { label -> app?.setHomeQuality(parseTier(label)) },
                        )
                        SettingThinDivider()
                        SettingSegmentedRow(
                            title = "在外",
                            subtitle = "走手机流量或在外线路时用这个音质",
                            options = listOf("原文件", "320k", "192k", "128k"),
                            selected = tierLabel(serverCfg.wanQuality),
                            onSelect = { label -> app?.setAwayQuality(parseTier(label)) },
                        )
                    } else {
                        SettingSegmentedRow(
                            title = if (usingAway) "本机播放（当前：在外/流量）" else "本机播放",
                            subtitle = if (activeTier == com.trackferry.nativeapp.model.QualityTier.Original) "只管这台设备，原文件直出" else "比 ${activeTier.bitrateKbps}k 大的先转小再放",
                            options = listOf("原文件", "320k", "192k", "128k"),
                            selected = tierLabel(activeTier),
                            onSelect = { label ->
                                val tier = parseTier(label)
                                app?.setCurrentRouteQuality(tier, applyImmediately = false)
                            },
                        )
                    }
                    val needsCodec = serverCfg.lanQuality != com.trackferry.nativeapp.model.QualityTier.Original || serverCfg.wanQuality != com.trackferry.nativeapp.model.QualityTier.Original
                    if (needsCodec) {
                        SettingThinDivider()
                        SettingSegmentedRow(
                            title = "转成",
                            subtitle = if (webCodec == "aac") "AAC，同样码率比 MP3 好听" else "MP3，哪里都能放",
                            options = listOf("MP3", "AAC"),
                            selected = webCodec.uppercase(),
                            onSelect = {
                                val next = it.lowercase()
                                webCodec = next
                                app?.preferences?.saveWebCodec(next)
                            },
                        )
                    }
                    if (canSettings) {
                        SettingThinDivider()
                        SettingSegmentedRow(
                            title = "投屏",
                            subtitle = if (castMp3) "无损歌先转成 320k MP3" else "电视或投放设备放不了 FLAC 时选 MP3",
                            options = listOf("原文件", "MP3"),
                            selected = if (castMp3) "MP3" else "原文件",
                            enabled = !qualityWrites.saving("/api/library/cast"),
                            onSelect = { sel ->
                                val next = sel == "MP3"
                                saveQuality("/api/library/cast", JSONObject().put("mp3", next)) { castMp3 = next }
                            },
                        )
                        if (qualitySpeakers.isNotEmpty()) {
                            SettingThinDivider()
                            qualitySpeakers.forEach { (spkId, spkName, mp3On) ->
                                SubToggleRow(
                                    title = spkName,
                                    subtitle = if (mp3On) "无损歌先转成 320k MP3" else "音箱放无损不出声时打开",
                                    checked = mp3On,
                                    enabled = !qualityWrites.saving("/api/devices/$spkId"),
                                    onCheckedChange = { next ->
                                        saveQuality("/api/devices/$spkId", JSONObject().put("mp3", next), "PATCH") {
                                            val index = qualitySpeakers.indexOfFirst { it.first == spkId }
                                            if (index >= 0) qualitySpeakers[index] = qualitySpeakers[index].copy(third = next)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                if (canSettings) {
                    Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))

                    // 块 2：在线音源（1:1 对齐 QualityCard.tsx）
                    SettingQualityTile(title = "在线音源", subtitle = "酷我、酷狗、咪咕、网易云") {
                        SettingSegmentedRow(
                            title = "音质",
                            subtitle = if (onlineQuality == "high") "免费接口多是 128k，网易云会员可到 320k" else "一律 128k，起播快；音乐服务器的歌也给 MP3",
                            options = listOf("要最高", "省流量"),
                            selected = if (onlineQuality == "high") "要最高" else "省流量",
                            enabled = !qualityWrites.saving("/api/sources/quality"),
                            onSelect = { sel ->
                                val next = if (sel == "要最高") "high" else "standard"
                                saveQuality("/api/sources/quality", JSONObject().put("quality", next)) { onlineQuality = next }
                            },
                        )
                    }

                    Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))

                    // 块 3：音乐服务器（1:1 对齐 QualityCard.tsx）
                    SettingQualityTile(title = "音乐服务器", subtitle = "") {
                        if (subsonicServers.isEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("还没加服务器", color = palette.ink, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium)
                                    Text("加了之后，投屏和存到本机的格式在这里选", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                                }
                                Text(
                                    text = "去添加",
                                    color = palette.stone,
                                    fontSize = DesignTokens.TypeSize.caption,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clickable { openCard("servers") }
                                        .padding(horizontal = DesignTokens.Layout.sheetHandleHeightDp, vertical = DesignTokens.Layout.dockCapsulePaddingDp),
                                )
                            }
                        } else {
                            subsonicServers.forEachIndexed { idx, srv ->
                                if (idx > 0) SettingThinDivider()
                                Text(srv.name, color = palette.inkBright, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                                SettingSegmentedRow(
                                    title = "投屏",
                                    subtitle = if (srv.castMp3) "MP3，哪台设备都认得" else "原文件，取不到时给 MP3",
                                    options = listOf("原文件", "MP3"),
                                    selected = if (srv.castMp3) "MP3" else "原文件",
                                    enabled = !qualityWrites.saving("/api/sources/subsonic/${srv.id}/keep"),
                                    onSelect = { sel ->
                                        val next = sel == "MP3"
                                        saveQuality("/api/sources/subsonic/${srv.id}/keep", JSONObject().put("cast_mp3", next)) {
                                            val index = subsonicServers.indexOfFirst { it.id == srv.id }
                                            if (index >= 0) subsonicServers[index] = subsonicServers[index].copy(castMp3 = next)
                                        }
                                    },
                                )
                                if (srv.keep) {
                                    Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                                    SettingSegmentedRow(
                                        title = "存到本机",
                                        subtitle = if (srv.keepMp3) "存 MP3，哪台设备都能放" else "存原文件，放不了无损的设备另取 MP3",
                                        options = listOf("原文件", "MP3"),
                                        selected = if (srv.keepMp3) "MP3" else "原文件",
                                        enabled = !qualityWrites.saving("/api/sources/subsonic/${srv.id}/keep"),
                                        onSelect = { sel ->
                                            val next = sel == "MP3"
                                            saveQuality("/api/sources/subsonic/${srv.id}/keep", JSONObject().put("mp3", next)) {
                                                val index = subsonicServers.indexOfFirst { it.id == srv.id }
                                                if (index >= 0) subsonicServers[index] = subsonicServers[index].copy(keepMp3 = next)
                                            }
                                        },
                                    )
                                } else {
                                    Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("存到本机", color = palette.ink, fontSize = DesignTokens.TypeSize.body)
                                            Text("没打开，听过的歌不存", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                                        }
                                        Text(
                                            text = "去打开",
                                            color = palette.stone,
                                            fontSize = DesignTokens.TypeSize.caption,
                                            modifier = Modifier.clickable { openCard("servers") },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    qualityWrites.error?.let { Text(it, color = palette.bad, fontSize = DesignTokens.TypeSize.caption) }
                }

                Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                Text(
                    text = "每首歌实际的格式和码率，在“此刻”页歌名下面。",
                    color = palette.ink3,
                    fontSize = DesignTokens.TypeSize.caption,
                )
            }
            }
        }

        item {
            val tierLabels = listOf(PerformanceTier.High to "高", PerformanceTier.Balanced to "中", PerformanceTier.Low to "低")
            val currentTierShort = tierLabels.firstOrNull { it.first == performanceTier }?.second ?: "高"
            val currentRouteLabel = when (routeStatus.kind) {
                com.trackferry.nativeapp.model.RouteKind.Lan -> "在家"
                com.trackferry.nativeapp.model.RouteKind.Wan -> "在外"
                com.trackferry.nativeapp.model.RouteKind.Offline -> "离线"
                com.trackferry.nativeapp.model.RouteKind.Sandbox -> "演示模式"
            }
            val online = !serverConfig.isSandboxMode && routeStatus.kind != com.trackferry.nativeapp.model.RouteKind.Offline
            val (connState, connSays) = connectionReport(serverConfig.lanUrl, serverConfig.wanUrl, currentRouteLabel)
            SettingAccordionCard(
                title = "连接",
                says = when {
                    serverConfig.isSandboxMode -> "当前为演示模式，可配置地址连接这台 TrackFerry"
                    routeStatus.kind == com.trackferry.nativeapp.model.RouteKind.Offline -> "连不上服务端，恢复后会自动重连"
                    else -> connSays
                },
                icon = {
                    SvgPathIcon(
                        pathData = "M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71",
                        tint = palette.ink2,
                        size = DesignTokens.Layout.chipRadiusDp,
                    )
                },
                light = if (serverConfig.isSandboxMode || routeStatus.kind == com.trackferry.nativeapp.model.RouteKind.Offline) SettingLight.Off else SettingLight.Ok,
                stateLabel = if (online) connState else currentRouteLabel,
                expanded = isExpanded("client_conn"),
                onToggle = { toggleCard("client_conn") },
            ) {
                val serverKey = serverConfig.serverId.ifBlank { serverConfig.lanUrl.ifBlank { "default" } }
                val keepVerifyFlow = ConnectionSetupDraftStore.hasActiveFlow(serverKey)
                if (online) SettingKeyValueRow("延迟", "${routeStatus.latencyMs}ms")
                val canAdminConn = currentMe.isAdmin && AdminApiHelper.isLive(app) &&
                    (routeStatus.kind != com.trackferry.nativeapp.model.RouteKind.Offline || keepVerifyFlow)
                if (canAdminConn && app != null) {
                    ConnectionSetup(app, extraUi.homePick, { extraUi.homePick = null }, onStartDiscovery)
                } else if (serverConfig.isSandboxMode) {
                    SubAddressField(label = "在家", value = lanDraft, onValueChange = { lanDraft = it })
                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                    SubAddressField(label = "在外", value = wanDraft, onValueChange = { wanDraft = it })
                    Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        SubActionPill(label = "保存", accent = true) {
                            val lan = normalizeAddress(lanDraft)
                            val wan = normalizeAddress(wanDraft)
                            when {
                                lan == null || wan == null -> authNotice = "地址格式不对"
                                lan.isBlank() && wan.isBlank() -> authNotice = "至少保留一个地址"
                                else -> {
                                    authNotice = if (wan.startsWith("http://")) PUBLIC_HTTP_WARNING else null
                                    onUpdateServerConfig(serverConfig.copy(lanUrl = lan, wanUrl = wan))
                                    onRunRouteProbe()
                                }
                            }
                        }
                        SubActionPill(label = "查找家里服务器") { onStartDiscovery() }
                    }
                } else {
                    Text(
                        text = "这台设备现在走：$currentRouteLabel",
                        color = palette.ink,
                        fontSize = DesignTokens.TypeSize.body,
                    )
                    if (routeStatus.kind == com.trackferry.nativeapp.model.RouteKind.Offline) {
                        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                        Text("在外面？填一次在外网址即可连上，不用重新登录。", color = palette.ink2, fontSize = DesignTokens.TypeSize.micro)
                        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                        SubAddressField(label = "在外网址", value = wanDraft, onValueChange = { wanDraft = it })
                        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                        SubActionPill(label = "用这个网址连接", accent = true) {
                            val wan = normalizeAddress(wanDraft)
                            if (wan.isNullOrBlank()) {
                                authNotice = "请填写正确的网址"
                            } else {
                                authNotice = if (wan.startsWith("http://")) PUBLIC_HTTP_WARNING else null
                                onUpdateServerConfig(serverConfig.copy(wanUrl = wan))
                                onRunRouteProbe()
                            }
                        }
                    }
                }
                if (!authNotice.isNullOrBlank()) {
                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                    Text(authNotice.orEmpty(), color = palette.teal, fontSize = DesignTokens.TypeSize.micro)
                }
                if (discoveredServers.isNotEmpty()) {
                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                    discoveredServers.forEach { srv ->
                        Text(
                            text = "发现实例：${srv.name} (${srv.baseUrl})",
                            color = palette.teal,
                            fontSize = DesignTokens.TypeSize.micro,
                            modifier = Modifier
                                .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                                .clickable {
                                    if (serverConfig.serverId.isNotBlank() && srv.serverId != serverConfig.serverId) {
                                        authNotice = "这是另一台服务端，要换过去请先退出登录"
                                    } else if (canAdminConn) {
                                        extraUi.homePick = srv.baseUrl
                                    } else {
                                        lanDraft = srv.baseUrl
                                    }
                                }
                                .padding(vertical = DesignTokens.Layout.dockCapsulePaddingDp),
                        )
                    }
                }
                if (com.trackferry.nativeapp.BuildConfig.DEBUG) {
                    SettingThinDivider()
                    SubToggleRow(
                        title = "演示模式",
                        subtitle = "仅调试版：用虚构曲库看界面",
                        checked = serverConfig.isSandboxMode,
                        onCheckedChange = { enabled ->
                            onUpdateServerConfig(serverConfig.copy(isSandboxMode = enabled))
                        },
                    )
                }
                SettingThinDivider()
                SettingSegmentedRow(
                    title = "水面与动画档位",
                    subtitle = "熄屏或退后台自动停止渲染",
                    options = tierLabels.map { it.second },
                    selected = currentTierShort,
                    onSelect = { short ->
                        val picked = tierLabels.firstOrNull { it.second == short }?.first ?: PerformanceTier.High
                        onSelectPerformanceTier(picked)
                    },
                )
            }
        }

        }

        // ═════════════════════════════════════════════════════════════════════
        // 分组 3：小爱音箱（合并「音箱连接」+「语音与点歌」）
        // ═════════════════════════════════════════════════════════════════════
        if (canSettings && showGroup("speaker")) {
            item { SettingGroupHeader("小爱音箱") }

            item(key = "deck_speaker_link") {
                val account = xiaomiReport(xiaomiReported, xiaomiLinked, extraUi.xiaomiRelink)
                val address = if (liveMode && !extraUi.addressKnown && savedStreamUrl.isBlank()) SettingReport()
                    else streamAddressReport(savedStreamUrl, relayAddressLabel(savedStreamUrl) != null, streamUrlFrom)
                val link = deckReport(listOf(account, address))
                SettingDeckCard(
                    title = "音箱连接",
                    says = "关联小米账号并配置音箱取歌地址，让小爱能听懂且放出声",
                    icon = {
                        SvgPathIcon(
                            pathData = "M10 14a4.5 4.5 0 0 0 6.4 0l3-3a4.5 4.5 0 0 0-6.4-6.4l-1.2 1.2M14 10a4.5 4.5 0 0 0-6.4 0l-3 3a4.5 4.5 0 0 0 6.4 6.4l1.2-1.2",
                            tint = palette.ink2,
                            size = DesignTokens.Layout.chipRadiusDp,
                        )
                    },
                    expanded = isExpanded("deck_speaker_link"),
                    onToggle = { toggleCard("deck_speaker_link") },
                    light = link.light,
                    stateLabel = link.state,
                    tabs = listOf(
                        SettingDeckTabSpec("xiaomi", "小米账号", account.light) {
            SettingAccordionCard(
                title = "小米账号",
                says = extraUi.xiaomiSync.takeIf { it.isNotBlank() && xiaomiLinked } ?: "用来读取音箱听到的话和控制播放",
                icon = { PlatformDrawableIcon(platformKeyOrName = "xiaoai", size = DesignTokens.Layout.nowBarCoverSizeDp) },
                light = account.light,
                stateLabel = account.state,
                expanded = isExpanded("xiaomi"),
                onToggle = { toggleCard("xiaomi") },
            ) {
                if (xiaomiLinked) {
                    SettingKeyValueRow("小米 ID", xiaomiUserId.ifBlank { "已绑定" })
                    agoOf(xiaomiLinkedAt).takeIf(String::isNotBlank)?.let { SettingKeyValueRow("关联", it) }
                    agoOf(xiaomiTokenNote).takeIf(String::isNotBlank)?.let { SettingKeyValueRow("访问令牌", "${it}更新，到期前自动续期") }
                    agoOf(xiaomiLastPoll).takeIf(String::isNotBlank)?.let { SettingKeyValueRow("读取音箱", it) }
                    Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                    SubActionPill(if (xiaomiLinked) "重新登录" else "关联小米账号", accent = !xiaomiLinked) {
                        confirmUnlinkXiaomi = false
                        if (!AdminApiHelper.isLive(app)) {
                            xiaomiLinked = true
                            xiaomiNotice = "已更新小米账号登录（演示）"
                        } else {
                            xiaomiLoginTab = "qr"
                            xiaomiPwChallenge = ""
                            xiaomiPwCaptchaBytes = null
                            xiaomiPwCode = ""
                            xiaomiQrState = ""
                            xiaomiLoginOpen = true
                        }
                    }
                    if (xiaomiLinked && !confirmUnlinkXiaomi) {
                        SubActionPill("解除关联") { confirmUnlinkXiaomi = true }
                    }
                }
                if (confirmUnlinkXiaomi) {
                    Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                    SettingConfirmBox(
                        text = "解除后会删除 NAS 上的小米登录凭据，不再读取口令。音箱设置会保留，下次关联后恢复。",
                        confirmLabel = "确认解除",
                        onConfirm = {
                            xiaomiLinked = false
                            confirmUnlinkXiaomi = false
                            xiaomiNotice = null
                            if (AdminApiHelper.isLive(app)) {
                                scope.launch {
                                    AdminApiHelper.requestJson(app, "DELETE", "/api/xiaomi")
                                        .onFailure { xiaomiNotice = it.message ?: "解除关联失败" }
                                }
                            }
                        },
                        onCancel = { confirmUnlinkXiaomi = false },
                    )
                }
                if (xiaomiLoginOpen) {
                    SubActionPill("取消") {
                        xiaomiLoginOpen = false
                        xiaomiPwChallenge = ""
                        xiaomiPwPass = ""
                        scope.launch {
                            AdminApiHelper.requestJson(app, "DELETE", "/api/xiaomi/qr")
                            AdminApiHelper.requestJson(app, "DELETE", "/api/xiaomi/password")
                        }
                    }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
                        ) {
                            SegmentedRow(
                                options = listOf("米家扫码", "账号密码"),
                                selected = if (xiaomiLoginTab == "qr") "米家扫码" else "账号密码",
                                onSelect = { xiaomiLoginTab = if (it == "米家扫码") "qr" else "password" },
                            )
                            if (xiaomiLoginTab == "qr") {
                                XiaomiQr(app) { account ->
                                    xiaomiLinked = account.optBoolean("linked", true)
                                    xiaomiUserId = account.optString("user_id", xiaomiUserId)
                                    extraUi.xiaomiRelink = account.optBoolean("relink_required")
                                    xiaomiLoginOpen = false
                                    xiaomiNotice = "小米账号已关联成功"
                                }
                            } else {
                                SubAddressField(label = "小米账号 / 手机号 / 邮箱", value = xiaomiPwUser, onValueChange = { xiaomiPwUser = it })
                                SubPasswordField(label = "密码", value = xiaomiPwPass, onValueChange = { xiaomiPwPass = it })
                                if (xiaomiPwChallenge == "need_captcha") {
                                    val capBmp = rememberCaptcha(xiaomiPwCaptchaBytes)
                                    if (capBmp != null) {
                                        Image(
                                            bitmap = capBmp.asImageBitmap(),
                                            contentDescription = "小米图形验证码",
                                            modifier = Modifier
                                                .height(DesignTokens.Layout.dockHeightDp)
                                                .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp)),
                                        )
                                    }
                                    SubAddressField(label = "图形验证码", value = xiaomiPwCode, onValueChange = { xiaomiPwCode = it })
                                    Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                                        SubActionPill("提交验证码", accent = true) {
                                            scope.launch {
                                                AdminApiHelper.requestJson(app, "POST", "/api/xiaomi/password/captcha", JSONObject().put("code", xiaomiPwCode.trim()))
                                                    .onSuccess { res ->
                                                        val st = res.optString("state")
                                                        if (st == "linked" || res.optBoolean("linked", false)) {
                                                            AdminApiHelper.requestJson(app, "GET", "/api/xiaomi").onSuccess { x ->
                                                                val acc = x.optJSONObject("account") ?: x
                                                                xiaomiLinked = acc.optBoolean("linked", true)
                                                                xiaomiUserId = acc.optString("user_id", xiaomiUserId)
                                                                extraUi.xiaomiRelink = acc.optBoolean("relink_required")
                                                            }
                                                            xiaomiLinked = true
                                                            xiaomiPwChallenge = ""
                                                            xiaomiNotice = "小米账号登录成功"
                                                            xiaomiLoginOpen = false
                                                        } else if (st == "need_verify") {
                                                            xiaomiPwChallenge = "need_verify"
                                                            xiaomiPwCode = ""
                                                            xiaomiQrState = res.optString("message").ifBlank { "请输入短信或邮箱二次验证码" }
                                                        } else if (st == "need_captcha") {
                                                            xiaomiPwCode = ""
                                                            xiaomiQrState = res.optString("message").ifBlank { "验证码不正确，已刷新，请重试" }
                                                            AdminApiHelper.requestBytes(app, "GET", "/api/xiaomi/password/captcha.png")
                                                                .onSuccess { xiaomiPwCaptchaBytes = it }
                                                        } else {
                                                            xiaomiQrState = res.optString("message").ifBlank { "请重试验证码" }
                                                        }
                                                    }
                                                    .onFailure { xiaomiQrState = it.message ?: "验证码提交失败" }
                                            }
                                        }
                                        SubActionPill("换一张") {
                                            scope.launch {
                                                AdminApiHelper.requestJson(app, "POST", "/api/xiaomi/password/captcha/refresh").onSuccess {
                                                    AdminApiHelper.requestBytes(app, "GET", "/api/xiaomi/password/captcha.png").onSuccess { xiaomiPwCaptchaBytes = it }
                                                }
                                            }
                                        }
                                    }
                                } else if (xiaomiPwChallenge == "need_verify") {
                                    SubAddressField(label = "二次验证码（短信 / 邮箱）", value = xiaomiPwCode, onValueChange = { xiaomiPwCode = it })
                                    SubActionPill("提交二次验证", accent = true) {
                                        scope.launch {
                                            AdminApiHelper.requestJson(app, "POST", "/api/xiaomi/password/verify", JSONObject().put("code", xiaomiPwCode.trim()))
                                                .onSuccess { res ->
                                                    val st = res.optString("state")
                                                    if (st == "linked" || res.optBoolean("linked", false)) {
                                                        AdminApiHelper.requestJson(app, "GET", "/api/xiaomi").onSuccess { x ->
                                                            val acc = x.optJSONObject("account") ?: x
                                                            xiaomiLinked = acc.optBoolean("linked", true)
                                                            xiaomiUserId = acc.optString("user_id", xiaomiUserId)
                                                            extraUi.xiaomiRelink = acc.optBoolean("relink_required")
                                                        }
                                                        xiaomiLinked = true
                                                        xiaomiPwChallenge = ""
                                                        xiaomiNotice = "小米账号登录成功"
                                                        xiaomiLoginOpen = false
                                                    } else {
                                                        xiaomiQrState = res.optString("message").ifBlank { "验证未完成，请核对验证码" }
                                                    }
                                                }
                                                .onFailure { xiaomiQrState = it.message ?: "二次验证失败" }
                                        }
                                    }
                                } else {
                                    SubActionPill("登录", accent = true) {
                                        if (xiaomiPwUser.isBlank() || xiaomiPwPass.isBlank()) {
                                            xiaomiQrState = "请填写小米账号和密码"
                                        } else {
                                            xiaomiQrState = "正在登录小米账号…"
                                            scope.launch {
                                                val body = JSONObject().put("account", xiaomiPwUser.trim()).put("password", xiaomiPwPass)
                                                AdminApiHelper.requestJson(app, "POST", "/api/xiaomi/password", body)
                                                    .onSuccess { res ->
                                                        xiaomiPwPass = ""
                                                        val st = res.optString("state")
                                                        when (st) {
                                                            "linked", "done", "ok" -> {
                                                                AdminApiHelper.requestJson(app, "GET", "/api/xiaomi").onSuccess { x ->
                                                                    val acc = x.optJSONObject("account") ?: x
                                                                    xiaomiLinked = acc.optBoolean("linked", true)
                                                                    xiaomiUserId = acc.optString("user_id", xiaomiUserId)
                                                                    extraUi.xiaomiRelink = acc.optBoolean("relink_required")
                                                                }
                                                                xiaomiLinked = true
                                                                xiaomiNotice = "小米账号登录成功"
                                                                xiaomiLoginOpen = false
                                                            }
                                                            "need_captcha" -> {
                                                                xiaomiPwChallenge = "need_captcha"
                                                                xiaomiPwCode = ""
                                                                xiaomiQrState = res.optString("message").ifBlank { "请输入下方图形验证码" }
                                                                AdminApiHelper.requestBytes(app, "GET", "/api/xiaomi/password/captcha.png")
                                                                    .onSuccess { xiaomiPwCaptchaBytes = it }
                                                            }
                                                            "need_verify" -> {
                                                                xiaomiPwChallenge = "need_verify"
                                                                xiaomiPwCode = ""
                                                                xiaomiQrState = res.optString("message").ifBlank { "请输入小米发送的二次验证码" }
                                                            }
                                                            else -> {
                                                                xiaomiQrState = res.optString("message").ifBlank { "登录未完成（$st），可改用米家扫码" }
                                                            }
                                                        }
                                                    }
                                                    .onFailure { xiaomiQrState = it.message ?: "密码登录失败" }
                                            }
                                        }
                                    }
                                }
                                if (xiaomiQrState.isNotBlank()) {
                                    Text(xiaomiQrState, color = palette.ink2, fontSize = DesignTokens.TypeSize.micro)
                                }
                            }
                        }
                }
                if (!xiaomiNotice.isNullOrBlank()) {
                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                    Text(xiaomiNotice.orEmpty(), color = palette.teal, fontSize = DesignTokens.TypeSize.micro)
                }
            }

                        },
                        SettingDeckTabSpec("address", "取歌地址", address.light) {
            val isLocalDraft = draftStreamUrl.contains("127.0.0.1") || draftStreamUrl.contains("localhost", ignoreCase = true)
            val draftRelayLabel = relayAddressLabel(draftStreamUrl)
            val savedRelayLabel = relayAddressLabel(savedStreamUrl)
            SettingAccordionCard(
                title = "音箱取歌地址",
                says = savedStreamUrl.ifBlank { "音箱靠这个地址拿音频。没设好时，音箱会答应了却一直不出声" },
                icon = {
                    SvgPathIcon(
                        pathData = "M10 14a4.5 4.5 0 0 0 6.4 0l3-3a4.5 4.5 0 0 0-6.4-6.4l-1.2 1.2M14 10a4.5 4.5 0 0 0-6.4 0l-3 3a4.5 4.5 0 0 0 6.4 6.4l1.2-1.2",
                        tint = palette.ink2,
                        size = DesignTokens.Layout.chipRadiusDp,
                    )
                },
                light = address.light,
                stateLabel = address.state,
                expanded = isExpanded("address"),
                onToggle = { toggleCard("address") },
            ) {
                SubAddressField(
                    label = "音箱能打开的地址",
                    value = draftStreamUrl,
                    onValueChange = {
                        draftStreamUrl = it
                        streamUrlResult = null
                    },
                )
                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                    SubActionPill(
                        label = if (streamUrlTesting) "正在试…" else "保存并试一下",
                        accent = true,
                    ) {
                        val trimmed = draftStreamUrl.trim().trimEnd('/')
                        if (trimmed.isBlank()) return@SubActionPill
                        val lower = trimmed.lowercase()
                        if (lower.contains("://") && !lower.startsWith("http://") && !lower.startsWith("https://")) {
                            streamUrlResult = false to "只支持 http:// 或 https:// 开头的地址。"
                            return@SubActionPill
                        }
                        if (lower.contains("127.0.0.1") || lower.contains("localhost") || lower.contains("::1")) {
                            streamUrlResult = false to "127.0.0.1、localhost 或 ::1 指的是音箱自己，要填这台 NAS 在局域网里的地址。"
                            return@SubActionPill
                        }
                        val relayKind = relayAddressLabel(trimmed)
                        if (relayKind != null) {
                            streamUrlResult = false to "${relayKind}地址会变动，音箱无法直接取歌，请填 NAS 的局域网地址或固定反向代理网址。"
                            return@SubActionPill
                        }
                        streamUrlTesting = true
                        scope.launch {
                            if (!AdminApiHelper.isLive(app)) {
                                delay(350L)
                                savedStreamUrl = trimmed
                                streamUrlTesting = false
                                streamUrlResult = true to "已保存。通了：用这个地址能拿到这台 TrackFerry 的音频（14 毫秒）。"
                            } else {
                                AdminApiHelper.requestJson(app, "PUT", "/api/public-url", JSONObject().put("url", trimmed))
                                    .onSuccess {
                                        savedStreamUrl = trimmed
                                        streamUrlFrom = "page"
                                        AdminApiHelper.requestJson(app, "POST", "/api/public-url/check", JSONObject().put("url", trimmed))
                                            .onSuccess { chk ->
                                                val ok = chk.optBoolean("ok", false)
                                                val ms = chk.optLong("ms", 0L)
                                                val why = chk.optString("why")
                                                val status = chk.optInt("status", 0)
                                                val detail = chk.optString("detail")
                                                val msg = when {
                                                    ok -> "已保存。通了：用这个地址能拿到这台 TrackFerry 的音频（${ms} 毫秒）。"
                                                    why == "other" -> "已保存，但这个地址打开的不是这台 TrackFerry（${ms} 毫秒）。"
                                                    why == "status" -> "已保存，但 /stream/ 返回 HTTP $status，反向代理可能漏转了音频路径。"
                                                    else -> "已保存，但从 NAS 侧没连上：${detail.ifBlank { "网络不可达或路由未回环" }}。"
                                                }
                                                streamUrlResult = ok to msg
                                            }
                                            .onFailure { err ->
                                                streamUrlResult = false to (err.message ?: "探测失败")
                                            }
                                    }
                                    .onFailure { err ->
                                        streamUrlResult = false to (err.message ?: "保存地址失败")
                                    }
                                streamUrlTesting = false
                            }
                        }
                    }
                    if (streamUrlFrom == "page") {
                        SubActionPill("恢复成安装时的地址", enabled = !streamUrlTesting) {
                            scope.launch {
                                AdminApiHelper.requestJson(app, "PUT", "/api/public-url", JSONObject().put("empty", true))
                                    .onSuccess { res ->
                                        val u = resolveJsonUrlParts(res, "url", "url_parts")
                                        savedStreamUrl = u
                                        draftStreamUrl = u
                                        streamUrlFrom = res.optString("from")
                                        streamUrlResult = true to "已恢复成安装时的地址。"
                                    }
                                    .onFailure { err -> streamUrlResult = false to (err.message ?: "恢复失败") }
                            }
                        }
                    }
                }
                val current = app?.activeBaseUrl().orEmpty().trimEnd('/')
                val lan = extraUi.address?.optJSONArray("lan_urls")
                val candidates = listOf(current) + List(lan?.length() ?: 0) { lan!!.optString(it) }
                candidates.distinct().filter { it.isNotBlank() && it != savedStreamUrl && it != draftStreamUrl && relayAddressLabel(it) == null }.forEach { url ->
                    PwaButton((if (url == current) "填入当前访问地址" else "填入本机局域网地址") + " ${url.substringAfter("://")}",
                        small = true, enabled = !streamUrlTesting, onClick = { draftStreamUrl = url; streamUrlResult = null })
                }
                if (isLocalDraft && streamUrlResult == null) {
                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                    Text(
                        text = "127.0.0.1 和 localhost 指的是音箱自己，要填这台 NAS 在局域网里的地址。",
                        color = palette.bad,
                        fontSize = DesignTokens.TypeSize.micro,
                    )
                } else if (draftRelayLabel != null && streamUrlResult == null) {
                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                    Text(
                        text = "${draftRelayLabel}地址会变动，音箱无法直接取歌，请填 NAS 的局域网地址或固定反向代理网址。",
                        color = palette.bad,
                        fontSize = DesignTokens.TypeSize.micro,
                    )
                }
                streamUrlResult?.let { (ok, text) ->
                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                    Text(text, color = if (ok) palette.ok else palette.bad, fontSize = DesignTokens.TypeSize.micro, lineHeight = DesignTokens.TypeSize.bodyLarge)
                }
                SettingThinDivider()
                Text("音箱和 NAS 在同一个家", color = palette.inkBright, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.Medium)
                Text(
                    text = "填 NAS 的局域网地址和端口，例如 192.168.1.10:18561，后面不用加路径。",
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.micro,
                    lineHeight = DesignTokens.TypeSize.bodyLarge,
                )
                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                Text("音箱在别处", color = palette.inkBright, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.Medium)
                Text(
                    text = "填反向代理后的完整网址，例如 https://music.example.com。代理要连 /stream/ 一起转，只转网页的话音箱连得上却没声音。",
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.micro,
                    lineHeight = DesignTokens.TypeSize.bodyLarge,
                )
            }

                        },
                    ),
                    selectedTabId = deckTabOf("speaker_link", "xiaomi"),
                    onSelectTab = { setDeckTab("speaker_link", it) },
                )
            }

            item(key = "deck_speaker_voice") {
                // 没读到时不写状态，也不给控件，同网页
                val listenUnread = liveMode && extraUi.listeningWrites.confirmed == null
                val listenLight = if (listenOn || listenUnread) null else SettingLight.Warn
                val listenState = if (listenUnread) null else if (listenOn) "开" else "关"
                val wordCount = extraUi.nonMusicWords
                val wordsReport = if (wordCount == null) SettingReport()
                    else SettingReport(if (wordCount > 0) "已添 $wordCount 个" else "仅内置词", if (wordCount > 0) SettingLight.Ok else SettingLight.Off)
                val hasVoiceFormat = extraUi.voiceFormat != null || extraUi.voiceFormatError.isNotEmpty()
                val voice = deckReport(
                    listOf(
                        SettingReport(listenState, listenLight),
                        SettingReport(),
                        SettingReport(voiceFormatState(extraUi.voiceFormat)),
                        wordsReport,
                    ),
                )
                SettingDeckCard(
                    title = "语音与点歌",
                    says = "听歌识别频率、播完续播规则、点歌格式与非音乐放行关键词",
                    icon = { SettingNotesIcon(tint = palette.ink2) },
                    expanded = isExpanded("deck_speaker_voice"),
                    onToggle = { toggleCard("deck_speaker_voice") },
                    light = voice.light,
                    stateLabel = voice.state,
                    tabs = listOfNotNull(
                        SettingDeckTabSpec("listen", "听歌识别", listenLight) {
            SettingAccordionCard(
                title = "听歌识别",
                says = "多久问一次小米音箱听到了什么。说“小爱同学，放晴天”靠的就是它",
                icon = {
                    SvgPathIcon(
                        pathData = "M7 9.5a5 5 0 1 1 9.2 2.7c-.9 1.4-2.2 2.1-2.2 3.8a2.7 2.7 0 0 1-5.2.9M9.6 9.6a2.4 2.4 0 1 1 4 1.8",
                        tint = palette.ink2,
                        size = DesignTokens.Layout.chipRadiusDp,
                    )
                },
                light = listenLight,
                stateLabel = listenState,
                expanded = isExpanded("listen"),
                onToggle = { toggleCard("listen") },
            ) {
                if (listenUnread) {
                    SettingUnread(extraUi.listeningWrites.readError) { scope.launch { readListening() } }
                    return@SettingAccordionCard
                }
                SubToggleRow(
                    title = "听音箱说的话",
                    subtitle = "关掉后语音点歌不再响应，从网页、电视推歌照常",
                    checked = listenOn,
                    onCheckedChange = {
                        saveListening(currentListening().copy(on = it))
                    },
                )
                if (listenOn) {
                    SettingThinDivider()
                    SettingChoiceRow(
                        title = "多久读一次",
                        subtitle = "越短出歌越快。默认 1 秒；常被拒或音箱五台以上时调到 2 秒",
                        options = listOf("1 秒", "1.5 秒", "2 秒", "3 秒", "4 秒", "5 秒", "8 秒", "10 秒"),
                        selected = listenIntervalSec,
                        onSelect = { sel ->
                            val prev = currentListening()
                            val nextMs = parseSecMs(sel)
                            val nextIdle = if (parseSecMs(prev.idleLabel) < nextMs) sel else prev.idleLabel
                            saveListening(prev.copy(intervalLabel = sel, idleLabel = nextIdle))
                        },
                    )
                    SettingThinDivider()
                    SubToggleRow(
                        title = "没人说话时放慢",
                        subtitle = "音箱 $listenQuietMin 分钟没人说话就改用下面的间隔，一有人说话马上恢复。放慢时第一句点歌会慢一点",
                        checked = listenIdleOn,
                        onCheckedChange = {
                            saveListening(currentListening().copy(idleOn = it))
                        },
                    )
                    if (listenIdleOn) {
                        Spacer(Modifier.height(6.dp))
                        SettingChoiceRow(
                            title = "多久没人说话算安静",
                            subtitle = "短一些更省请求，但家里说话少时，隔一阵再点歌常赶上放慢；常在固定时段用音箱的，可以调长",
                            options = listOf("3 分钟", "5 分钟", "10 分钟", "20 分钟", "30 分钟", "60 分钟"),
                            selected = "$listenQuietMin 分钟",
                            onSelect = { label ->
                                val qm = label.removeSuffix(" 分钟").toIntOrNull() ?: 10
                                saveListening(currentListening().copy(quietMin = qm))
                            },
                        )
                        Spacer(Modifier.height(6.dp))
                        val minIdleMs = parseSecMs(listenIntervalSec)
                        val idleOptions = listOf("4 秒", "6 秒", "10 秒", "15 秒", "20 秒", "30 秒")
                            .filter { parseSecMs(it) >= minIdleMs }
                            .ifEmpty { listOf("10 秒", "15 秒", "20 秒", "30 秒") }
                        SettingChoiceRow(
                            title = "放慢后多久读一次",
                            subtitle = "",
                            options = idleOptions,
                            selected = if (listenIdleSec in idleOptions) listenIdleSec else idleOptions.first(),
                            onSelect = { sel ->
                                saveListening(currentListening().copy(idleLabel = sel))
                            },
                        )
                    }
                    SettingThinDivider()
                    SubToggleRow(
                        title = "被限流时所有音箱一起等",
                        subtitle = "一台被拒，同账号的音箱一起歇一会儿（最多 5 分钟），更不容易一直被拒",
                        checked = listenTogether,
                        onCheckedChange = {
                            saveListening(currentListening().copy(together = it))
                        },
                    )
                    SettingThinDivider()
                    SubToggleRow(
                        title = "睡眠时段",
                        subtitle = "这段时间完全不读，说话点歌没反应，网页送歌照常",
                        checked = listenSleepOn,
                        onCheckedChange = {
                            val offset = extraUi.clock?.takeIf { c -> c.has("offset_min") }?.optInt("offset_min")
                            val shift = nasShift(offset)
                            saveListening(if (it && shift != 0 && listenSleepFrom == "01:00" && listenSleepTo == "07:00")
                                currentListening().copy(sleepOn = true, sleepFrom = clockText(60 - shift), sleepTo = clockText(420 - shift))
                                else currentListening().copy(sleepOn = it))
                        },
                    )
                    if (listenSleepOn) {
                        Spacer(Modifier.height(6.dp))
                        Text("从几点到几点", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Text("结束早于开始时跨过零点，例如 23:00 到 07:00", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                        Spacer(Modifier.height(6.dp))
                        val clock = extraUi.clock
                        val offset = clock?.takeIf { it.has("offset_min") }?.optInt("offset_min")
                        val shift = nasShift(offset)
                        fun update(from: String, to: String) {
                            listenSleepError = if (from == to) "开始与结束时间不能相同" else null
                            if (from != to) saveListening(currentListening().copy(sleepFrom = from, sleepTo = to))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            MinutePicker(clockText(clockMinutes(listenSleepFrom) + shift)) { update(clockText(clockMinutes(it) - shift), listenSleepTo) }
                            Text("到", color = palette.ink2)
                            MinutePicker(clockText(clockMinutes(listenSleepTo) + shift)) { update(listenSleepFrom, clockText(clockMinutes(it) - shift)) }
                        }
                        SettingRowError(listenSleepError)
                        if (offset != null) Text(if (shift == 0) "按你这台设备的时间填。NAS 和你这里同一个时区。"
                            else "上面是你这台设备的时间。NAS 和你不在一个时区，会自己换算，实际在它的 $listenSleepFrom 到 $listenSleepTo 不读。" +
                                if (offset == 0) "NAS 用的是 UTC，多半是容器没设时区。" else "",
                            color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                    }
                }
                if (!extraUi.listenError.isNullOrBlank()) {
                    Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                    Text(extraUi.listenError.orEmpty(), color = palette.bad, fontSize = DesignTokens.TypeSize.micro)
                }
            }

                        },
                        SettingDeckTabSpec("playing", "连续播放") {
            SettingAccordionCard(
                title = "连续播放",
                says = "放完接着放什么，音箱、本机、电视和投放都一样",
                icon = { SettingNotesIcon(tint = palette.ink2) },
                expanded = isExpanded("playing"),
                onToggle = { toggleCard("playing") },
            ) {
                if (liveMode && extraUi.playingWrites.confirmed == null) {
                    SettingUnread(extraUi.playingWrites.readError) { scope.launch { readPlaying() } }
                    return@SettingAccordionCard
                }
                SettingChoiceRow(
                    title = "单曲播完",
                    subtitle = "手动排入队列的歌曲先播；标记了排除的歌单曲目不会被自动抽中。",
                    options = listOf("播完停止", "继续随机放音乐"),
                    selected = if (playingSingleRandom) "继续随机放音乐" else "播完停止",
                    onSelect = { sel ->
                        val next = sel == "继续随机放音乐"
                        savePlaying(currentPlaying().copy(singleRandom = next))
                    },
                )
                if (playingSingleRandom) {
                    SettingThinDivider()
                    SettingChoiceRow(
                        title = "随机音乐来源",
                        subtitle = "音乐收藏里没有可抽的歌曲时，从音乐曲库补上。",
                        options = listOf("音乐曲库", "音乐收藏"),
                        selected = if (playingPool == "library") "音乐曲库" else "音乐收藏",
                        onSelect = { sel ->
                            val next = if (sel == "音乐曲库") "library" else "favorites"
                            savePlaying(currentPlaying().copy(pool = next))
                        },
                    )
                }
                SettingThinDivider()
                Text("按列表播放", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                Text("歌单、专辑、歌手和收藏按自己的队列继续，到尾按当前播放模式停止或循环。", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                SettingThinDivider()
                val playingHourChoices = buildList {
                    val base = listOf("1 小时", "2 小时", "3 小时", "4 小时", "6 小时", "8 小时", "12 小时", "24 小时", "不限")
                    addAll(base)
                    if (playingHours !in base) add(playingHours)
                }
                SettingChoiceRow(
                    title = "音箱自动续播时长",
                    subtitle = "达到时限后，播放完正在放的这一首。",
                    options = playingHourChoices,
                    selected = playingHours,
                    onSelect = { sel ->
                        savePlaying(currentPlaying().copy(hoursLabel = sel))
                    },
                )
                if (!extraUi.playingError.isNullOrBlank()) {
                    Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                    Text(extraUi.playingError.orEmpty(), color = palette.bad, fontSize = DesignTokens.TypeSize.micro)
                }
            }

                        },
                        if (hasVoiceFormat) SettingDeckTabSpec("voice_format", "点歌格式") {
                            VoiceFormatTab(app, extraUi.voiceFormat, extraUi.voiceFormatError) {
                                extraUi.voiceFormat = it
                                extraUi.voiceFormatError = ""
                            }
                        } else null,
                        SettingDeckTabSpec("non_music", "非音乐放行", wordsReport.light) {
                            SettingAccordionCard(
                                title = "非音乐放行词",
                                says = "命中关键词的普通点播直接交给小爱原生处理（明确说“歌单/专辑/文件夹”时仍优先匹配曲库列表）",
                                icon = { SvgPathIcon("M4 6h16M7 12h10M10 18h4", tint = palette.ink2, size = DesignTokens.Layout.chipRadiusDp) },
                                expanded = true,
                                onToggle = {},
                                light = wordsReport.light,
                                stateLabel = wordsReport.state,
                            ) {
                                NonMusicWordsSettingsTab(app = app, onCount = { extraUi.nonMusicWords = it })
                            }
                        },
                    ),
                    selectedTabId = deckTabOf("speaker_voice", "listen"),
                    onSelectTab = { setDeckTab("speaker_voice", it) },
                )
            }
        }

        // ═════════════════════════════════════════════════════════════════════
        // 分组 4：找歌（合并「外部找歌」+「转存与热评」）
        // ═════════════════════════════════════════════════════════════════════
        if (canSettings && showGroup("find")) {
            item { SettingGroupHeader("找歌") }

            item(key = "deck_find_sources") {
                val enabledOnline = onlineSources.count { it.enabled }
                val online = sourcesReport(onlineSources.size, enabledOnline, onlineSources.any { it.enabled && it.down }) { "启用 $it 个" }
                val subsonic = sourcesReport(subsonicServers.size, subsonicServers.count { it.enabled }, subsonicServers.any { it.enabled && it.down }) { "$it 台在用" }
                val find = deckReport(listOf(online, subsonic))
                SettingDeckCard(
                    title = "外部找歌",
                    says = "曲库里没有的歌，按顺位从在线音源与 Subsonic 服务器补齐",
                    icon = {
                        SvgPathIcon(
                            pathData = "M3 8.5c3-2.4 6-2.4 9 0s6 2.4 9 0M3 15.5c3-2.4 6-2.4 9 0s6 2.4 9 0",
                            tint = palette.ink2,
                            size = DesignTokens.Layout.chipRadiusDp,
                        )
                    },
                    expanded = isExpanded("deck_find_sources"),
                    onToggle = { toggleCard("deck_find_sources") },
                    light = find.light,
                    stateLabel = find.state,
                    tabs = listOf(
                        SettingDeckTabSpec("sources", "在线音源", online.light) {
            val enabledSrcCount = onlineSources.count { it.enabled }
            var neteaseConfirmLogout by remember { mutableStateOf(false) }
            var neteaseLoginOpen by remember { mutableStateOf(false) }



            SettingAccordionCard(
                title = "在线音源",
                says = "曲库没有的歌到这里找，排在前面的优先",
                icon = {
                    SvgPathIcon(
                        pathData = "M3 8.5c3-2.4 6-2.4 9 0s6 2.4 9 0M3 15.5c3-2.4 6-2.4 9 0s6 2.4 9 0",
                        tint = palette.ink2,
                        size = DesignTokens.Layout.chipRadiusDp,
                    )
                },
                light = online.light,
                stateLabel = online.state,
                expanded = isExpanded("sources"),
                onToggle = { toggleCard("sources") },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp)) {
                    onlineSources.forEachIndexed { idx, src ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                                .background(palette.elevated.copy(alpha = 0.48f))
                                .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp, vertical = DesignTokens.Layout.trackCoverRadiusDp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("${idx + 1}", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro, modifier = Modifier.width(DesignTokens.Layout.gutterDp))
                            SourceBadgeIcon(
                                source = src.key,
                                brand = src.brand.ifBlank { null },
                                size = DesignTokens.Layout.controlSecondaryIconDp,
                            )
                            Spacer(Modifier.width(DesignTokens.Layout.playerCoverRadiusDp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = src.name,
                                    color = if (src.enabled) palette.inkBright else palette.ink3,
                                    fontSize = DesignTokens.TypeSize.body,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (src.key == "netease" && src.enabled && !src.down && src.lastError.isBlank()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                                    ) {
                                        Text(
                                            text = if (neteaseLinked) neteaseUser.ifBlank { "已登录" } + if (neteaseVip) "，会员" else "" else if (extraUi.neteaseExpired) "登录失效，只放免费的" else "没登录，只放免费的",
                                            color = palette.ink3,
                                            fontSize = DesignTokens.TypeSize.micro,
                                        )
                                        if (neteaseLinked) {
                                            if (neteaseConfirmLogout) {
                                                Text(
                                                    text = "确认退出",
                                                    color = palette.bad,
                                                    fontSize = DesignTokens.TypeSize.micro,
                                                    fontWeight = FontWeight.Medium,
                                                    modifier = Modifier.clickable {
                                                        neteaseLinked = false
                                                        neteaseUser = ""
                                                        neteaseVip = false
                                                        neteaseConfirmLogout = false
                                                        if (AdminApiHelper.isLive(app)) {
                                                            scope.launch { AdminApiHelper.requestJson(app, "DELETE", "/api/sources/netease/account") }
                                                        }
                                                    },
                                                )
                                                Text(
                                                    text = "取消",
                                                    color = palette.ink3,
                                                    fontSize = DesignTokens.TypeSize.micro,
                                                    modifier = Modifier.clickable { neteaseConfirmLogout = false },
                                                )
                                            } else {
                                                Text(
                                                    text = "退出",
                                                    color = palette.stone,
                                                    fontSize = DesignTokens.TypeSize.micro,
                                                    fontWeight = FontWeight.Medium,
                                                    modifier = Modifier.clickable { neteaseConfirmLogout = true },
                                                )
                                            }
                                        } else {
                                            Text(
                                                text = if (extraUi.neteaseExpired) "重新登录" else "扫码登录",
                                                color = palette.stone, fontSize = DesignTokens.TypeSize.micro,
                                                modifier = Modifier.clickable { neteaseLoginOpen = true },
                                            )
                                        }
                                    }
                                    if (neteaseLinked && neteaseVip) Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                                    ) {
                                        Text(
                                            text = "会员优先，网易云最多多等 1 秒",
                                            color = palette.ink3,
                                            fontSize = DesignTokens.TypeSize.micro,
                                            modifier = Modifier.weight(1f),
                                        )
                                        TfSwitch(
                                            checked = neteasePreferVip,
                                            onCheckedChange = { on ->
                                                if (neteasePreferSaving) return@TfSwitch
                                                neteasePreferVip = on
                                                extraUi.rowErrors.remove("source:netease:prefer")
                                                if (AdminApiHelper.isLive(app)) {
                                                    neteasePreferSaving = true
                                                    scope.launch {
                                                        try {
                                                            AdminApiHelper.requestJson(app, "PUT", "/api/sources/netease/prefer", JSONObject().put("prefer_vip", on))
                                                                .onSuccess {
                                                                    readNeteaseVip(it)
                                                                }
                                                                .onFailure {
                                                                    neteasePreferVip = !on
                                                                    extraUi.rowErrors["source:netease:prefer"] = "「会员优先」没有保存，请重试"
                                                                }
                                                        } finally { neteasePreferSaving = false }
                                                    }
                                                }
                                            },
                                        )
                                    }
                                } else {
                                    val statusLine = buildString {
                                        when {
                                            !src.enabled -> append("已关闭")
                                            src.down -> append("连续失败，${java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(src.retryAt))} 后再试")
                                            src.lastAt != null -> append("上次 ${src.lastAt} · ${src.lastMs}ms")
                                            else -> append("启动后还没用过")
                                        }
                                        if (src.enabled && src.lastError.isNotBlank()) {
                                            append("，").append(src.lastError)
                                        }
                                    }
                                    Text(
                                        text = statusLine,
                                        color = if (src.enabled && src.lastError.isNotBlank()) palette.bad else palette.ink3,
                                        fontSize = DesignTokens.TypeSize.micro,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            SourceRate(src.ok, src.failed)
                            TfSwitch(
                                checked = src.enabled,
                                onCheckedChange = { on ->
                                    extraUi.rowErrors.remove("source:${src.key}")
                                    setSourceEnabled(src.key, on)
                                    if (AdminApiHelper.isLive(app)) {
                                        scope.launch {
                                            AdminApiHelper.requestJson(
                                                app,
                                                "PATCH",
                                                "/api/sources/${src.key}",
                                                JSONObject().put("enabled", on),
                                            ).onSuccess { res ->
                                                SourceCatalog.learnFromSourcesJson(res.optJSONArray("sources"), whole = true)
                                                SourceCatalog.notifySourcesChanged(src.key, on)
                                                extraUi.rowErrors.remove("source:${src.key}")
                                            }.onFailure { err ->
                                                setSourceEnabled(src.key, src.enabled)
                                                extraUi.rowErrors["source:${src.key}"] = err.message?.takeIf { it.isNotBlank() } ?: "来源开关没有保存，请重试"
                                            }
                                        }
                                    } else {
                                        SourceCatalog.notifySourcesChanged(src.key, on)
                                    }
                                },
                            )
                        }
                        SettingRowError(extraUi.rowErrors["source:${src.key}"])
                        if (src.key == "netease") SettingRowError(extraUi.rowErrors["source:netease:prefer"])
                    }
                }
                if (neteaseLoginOpen) NeteaseLogin(app, { neteaseLoginOpen = false }) { account ->
                    extraUi.neteaseExpired = account.optBoolean("expired")
                    neteaseLinked = account.optBoolean("linked") && !extraUi.neteaseExpired
                    neteaseUser = account.optString("name")
                    readNeteaseVip(account)
                    neteaseLoginOpen = false
                }
                SettingThinDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("在线音质", color = palette.ink, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium)
                        Text(
                            text = "${if (onlineQuality == "high") "要最高" else "省流量"}。和本机播放器、音箱的音质放在一起，在“音质”里改",
                            color = palette.ink3,
                            fontSize = DesignTokens.TypeSize.micro,
                        )
                    }
                    Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                    SubActionPill("去改") { openCard("quality") }
                }
                SettingThinDivider()
                extraUi.fill?.let { fill ->
                    SubToggleRow("补全封面和歌词", fillHint(fill), fill.optBoolean("on"), enabled = !extraUi.fillSaving) { on ->
                        extraUi.fillSaving = true
                        extraUi.rowErrors.remove("fill")
                        scope.launch {
                            putSettings("/api/library/fill", JSONObject().put("on", on))
                                .onSuccess { it.optJSONObject("fill")?.let { saved -> extraUi.fill = saved } }
                                .onFailure { extraUi.rowErrors["fill"] = it.message ?: "保存失败" }
                            extraUi.fillSaving = false
                        }
                    }
                    SettingRowError(extraUi.rowErrors["fill"])
                }
                SettingThinDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("听过的歌留一份", color = palette.ink, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium)
                        Text(
                            text = if (cacheSongsOn) "已存 $cachedSongsCount 首，$cachedSongsMb MB" + (if (extraUi.storageFallback) "；选的位置写不进去，暂放在另一处" else "") else "关着：每次都从线上取",
                            color = palette.ink3,
                            fontSize = DesignTokens.TypeSize.micro,
                        )
                    }
                    Spacer(Modifier.width(DesignTokens.Layout.sheetHandleHeightDp))
                    SubActionPill("去看看") { openCard("storage") }
                    Spacer(Modifier.width(DesignTokens.Layout.sheetHandleHeightDp))
                    TfSwitch(
                        checked = cacheSongsOn,
                        onCheckedChange = { on ->
                            val prev = cacheSongsOn
                            cacheSongsOn = on
                            extraUi.onlineCacheError = null
                            pushCacheSetting(
                                on = on,
                                onFail = { err ->
                                    rollbackIfCurrent(cacheSongsOn, on) {
                                        cacheSongsOn = prev
                                        extraUi.onlineCacheError = err
                                    }
                                },
                            )
                        },
                    )
                }
                if (!extraUi.onlineCacheError.isNullOrBlank()) {
                    Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                    Text(extraUi.onlineCacheError.orEmpty(), color = palette.bad, fontSize = DesignTokens.TypeSize.micro)
                }
            }

                        },
                        SettingDeckTabSpec("servers", "Subsonic", subsonic.light) {
            val enabledSubCount = subsonicServers.count { it.enabled }
            Box(modifier = Modifier.fillMaxWidth().bringIntoViewRequester(extraUi.serversBring)) {
            SettingAccordionCard(
                title = "Subsonic 服务器",
                says = if (subsonicServers.isNotEmpty()) "算作在线音源一起问，排在所有平台前面" else "Gonic、Airsonic 这类服务器上的歌，不当曲库也能搜、能点、能放",
                icon = {
                    Image(
                        painter = painterResource(id = R.drawable.srv_subsonic),
                        contentDescription = "Subsonic",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(DesignTokens.Layout.nowBarCoverSizeDp)
                            .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp)),
                    )
                },
                light = subsonic.light,
                stateLabel = subsonic.state,
                expanded = isExpanded("servers"),
                onToggle = { toggleCard("servers") },
            ) {
                if (subsonicServers.isEmpty() && !showAddSubsonic) {
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        listOf(
                            "Navidrome" to R.drawable.srv_navidrome,
                            "Gonic" to R.drawable.srv_gonic,
                            "Airsonic" to R.drawable.srv_airsonic,
                            "Funkwhale" to R.drawable.srv_funkwhale,
                            "LMS" to null,
                            "及其他 Subsonic 服务器" to R.drawable.srv_subsonic,
                        ).forEach { (srvLabel, srvIcon) ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                                    .background(palette.elevated.copy(alpha = 0.55f))
                                    .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp, vertical = DesignTokens.Layout.sheetHandleHeightDp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                            ) {
                                if (srvIcon != null) {
                                    Image(
                                        painter = painterResource(id = srvIcon),
                                        contentDescription = srvLabel,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .size(DesignTokens.Layout.gutterDp)
                                            .clip(RoundedCornerShape(DesignTokens.Layout.dockCapsulePaddingDp)),
                                    )
                                }
                                Text(srvLabel, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                            }
                        }
                    }
                    Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                    SettingBulletPoint("不进曲库，点歌时现搜", "曲库里没有的歌，和在线音源一起问，排在各平台前面")
                    SettingBulletPoint("能放原文件", "浏览器和放得了无损的音箱拿原文件，其余由服务器转成 MP3")
                    SettingBulletPoint("填地址和账号就行", "先连上试一遍，能搜到歌才加进来")
                    Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                    Text(
                        text = "Navidrome、Jellyfin、Emby 想整个当曲库用，到上面的“曲库”里连。",
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.caption,
                    )
                    Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                    SubActionPill("添加服务器", accent = true, modifier = Modifier.fillMaxWidth()) { showAddSubsonic = true }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp)) {
                        MusicServerRows(app, subsonicServers, extraUi.storage, extraUi.linkedLibraries,
                            goStorage = { openCard("storage") }, refreshStorage = { extraUi.storage = it })
                        if (!showAddSubsonic && subsonicServers.size < subsonicMax) {
                            SubActionPill("再加一台服务器") { showAddSubsonic = true }
                        }
                    }
                }
                if (showAddSubsonic) MusicServerSheet(app, null, { showAddSubsonic = false }) {
                    subsonicServers.replaceServers(it)
                    showAddSubsonic = false
                }

                SettingThinDivider()
                Text(
                    text = if (subNoteExpanded) "▾ 账号和密码怎么存" else "▸ 账号和密码怎么存",
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.micro,
                    modifier = Modifier.clickable { subNoteExpanded = !subNoteExpanded },
                )
                if (subNoteExpanded) {
                    Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                    Text(
                        text = "能用令牌的只存令牌；标着“存了密码”的只能存密码。都放在 NAS 的私有目录里，页面上不显示。\n搜歌只发歌名和歌手。歌经 TrackFerry 中转给音箱和浏览器，服务器地址和账号不会交给它们。",
                        color = palette.ink3,
                        fontSize = 11.5.sp,
                        lineHeight = DesignTokens.TypeSize.bodyLarge,
                    )
                }
            }
            }

                        },
                    ),
                    selectedTabId = deckTabOf("find_sources", "sources"),
                    onSelectTab = { setDeckTab("find_sources", it) },
                )
            }

            item(key = "deck_find_extra") {
                val acquireNow = extraUi.acquireStatus?.let { acquireReport(it, acquireActiveCount) } ?: SettingReport(light = SettingLight.Off)
                val commentsUnread = liveMode && extraUi.commentsWrites.confirmed == null
                val comments = if (commentsUnread) SettingReport() else SettingReport(
                    if (commentsOn) (if (commentsCovers) "开 · 含翻唱" else "开 · 仅原版") else "关",
                    if (commentsOn) SettingLight.Ok else SettingLight.Off,
                )
                val extras = deckReport(listOf(acquireNow, comments))
                SettingDeckCard(
                    title = "转存与热评",
                    says = "把喜欢的在线歌曲转存进曲库，以及播放页展示歌曲热评",
                    icon = {
                        SvgPathIcon(
                            pathData = "M12 3.5 14.2 9.8 20.5 12l-6.3 2.2L12 20.5l-2.2-6.3L3.5 12l6.3-2.2z",
                            tint = palette.ink2,
                            size = DesignTokens.Layout.chipRadiusDp,
                        )
                    },
                    expanded = isExpanded("deck_find_extra"),
                    onToggle = { toggleCard("deck_find_extra") },
                    light = extras.light,
                    stateLabel = extras.state,
                    tabs = listOf(
                        SettingDeckTabSpec("acquire", "下载转存", acquireNow.light) {
            val activeLayout = acquireLayouts.firstOrNull { it.id == acquireLayoutId } ?: acquireLayouts[3]
            val samplePath = listOf(
                acquireSubdir.trim(),
                activeLayout.sample.replace(".flac", if (acquireQuality == "high") ".mp3" else ".flac"),
            ).filter { it.isNotBlank() }.joinToString("/")
            val acquireUnread = liveMode && !extraUi.acquireKnown
            val acquireReady = !acquireUnread && (acquireStatusReady ?: subsonicServers.any { it.enabled })
            val effectiveDir = acquireEffectiveDir.ifBlank {
                when (acquirePlace) {
                    "music" -> "/music"
                    "cache" -> "/cache/downloads"
                    else -> "/data/downloads"
                }
            }
            SettingAccordionCard(
                title = "转存",
                says = if (acquireReady) "存到 $effectiveDir" else "把音乐服务器上的歌存进自己的曲库",
                icon = { TfVectorIcon(icon = TfIcon.Download, tint = palette.ink2, size = DesignTokens.Layout.chipRadiusDp) },
                light = acquireNow.light,
                stateLabel = acquireNow.state,
                expanded = isExpanded("acquire"),
                onToggle = { toggleCard("acquire") },
            ) {
                if (acquireUnread) {
                    SettingUnread(extraUi.acquireReadError) { scope.launch { readAcquire() } }
                    return@SettingAccordionCard
                }
                Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                    if (acquireReady) {
                        if (extraUi.acquireScanning) PlaybackSpinner()
                        SubActionPill(if (extraUi.acquireScanning) "通知中" else "扫描曲库", enabled = !extraUi.acquireScanning) {
                            extraUi.acquireScanning = true
                            extraUi.acquireError = null
                            acquireScanNote = null
                            scope.launch {
                                try {
                                    AdminApiHelper.requestJson(app, "POST", "/api/acquire/scan")
                                        .onSuccess { res ->
                                            res.optJSONObject("overview")?.let { applyAcquireOverview(it, tasksOnly = true) }
                                            acquireScanNote = "已通知曲库服务器扫描，新歌一般几十秒内出现在曲库里"
                                        }.onFailure { extraUi.acquireError = it.message ?: "触发扫描失败" }
                                } finally { extraUi.acquireScanning = false }
                            }
                        }
                    }
                    SubActionPill("转存队列（${acquireTasks.size}）") {
                        selectedAcquireTaskId = null
                        acquireQueueMsg = null
                        showAcquireQueueDialog = true
                        refreshAcquireOverview()
                    }
                }
                Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                Text("存到哪里", color = palette.inkBright, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                if (acquirePlaces.isNotEmpty()) {
                    acquirePlaces.forEachIndexed { pIdx, p ->
                        if (pIdx > 0) Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                        SettingRadioCardOption(
                            title = p.label + " · " + when {
                                !p.writable -> "写不进去"
                                extraUi.acquireStatus?.optString("place") == p.id -> "正在用"
                                else -> "可以用"
                            },
                            subtitle = listOfNotNull(p.root, p.says, p.free.takeIf { it > 0 }?.let { "这块盘剩 ${sizeText(it)}" })
                                .filter(String::isNotBlank).joinToString("\n"),
                            selected = acquirePlace == p.id,
                            enabled = p.mounted && p.id != acquirePlace,
                            onClick = { acquirePlace = p.id; pushAcquireSettings() },
                        )
                    }
                } else if (!liveMode) {
                    SettingRadioCardOption(
                        title = "音乐文件夹 · /music",
                        subtitle = "曲库直接扫描，存进去就能放",
                        selected = acquirePlace == "music",
                        enabled = true,
                        onClick = { acquirePlace = "music"; pushAcquireSettings() },
                    )
                    Spacer(Modifier.height(6.dp))
                    SettingRadioCardOption(
                        title = "数据目录 · /data/downloads",
                        subtitle = "和数据库放在同一块盘",
                        selected = acquirePlace == "data",
                        enabled = true,
                        onClick = { acquirePlace = "data"; pushAcquireSettings() },
                    )
                    Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                    SettingRadioCardOption(
                        title = "缓存目录 · /cache/downloads",
                        subtitle = "放在单独挂载的缓存盘，不占数据盘空间",
                        selected = acquirePlace == "cache",
                        enabled = true,
                        onClick = { acquirePlace = "cache"; pushAcquireSettings() },
                    )
                }
                Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                Text("只列出已经有的目录。换位置后，之前转存的歌留在原处，曲库照样认得。", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)

                Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                // 3 栏状态概览（1:1 对齐 AcquireCard.tsx .acq-status）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                        .background(palette.elevated.copy(alpha = 0.5f))
                        .padding(DesignTokens.Layout.dockBottomMarginDp),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp)) {
                        Text("从这里转存", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                        AcquireSources(extraUi.acquireStatus?.optJSONArray("from"), "还没有打开的音乐服务器")
                    }
                    Column(modifier = Modifier.weight(0.8f), verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp)) {
                        Text("已存入", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                        Text("$acquireSavedCount 首", color = palette.inkBright, fontSize = DesignTokens.TypeSize.bodyLarge, fontWeight = FontWeight.Medium)
                        Text("$acquireSavedMb MB", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp)) {
                        Text("入库后扫描", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                        AcquireSources(extraUi.acquireStatus?.optJSONArray("targets"), "没有开着的曲库")
                    }
                }

                SettingThinDivider()
                Text("什么时候转存", color = palette.inkBright, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                SubToggleRow(
                    title = "收藏在线歌时转存",
                    subtitle = "点红心或对音箱说“收藏这首歌”时一并转存，扫描完点亮曲库服务器上的红心",
                    checked = acquireAutoFav,
                    onCheckedChange = { acquireAutoFav = it; pushAcquireSettings() },
                )
                SubToggleRow(
                    title = "加入曲库歌单时转存",
                    subtitle = "在线歌加进曲库服务器的歌单时，先转存再写进去",
                    checked = acquireAutoPlaylist,
                    onCheckedChange = { acquireAutoPlaylist = it; pushAcquireSettings() },
                )
                SubToggleRow(
                    title = "存好后通知曲库扫描",
                    subtitle = "关掉后要等曲库服务器自己定时扫描，或在这里手动点“扫描曲库”",
                    checked = acquireAutoScan,
                    onCheckedChange = { acquireAutoScan = it; pushAcquireSettings() },
                )

                SettingThinDivider()
                Text("存成什么样", color = palette.inkBright, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                SettingSegmentedRow(
                    title = "音质",
                    subtitle = if (acquireQuality == "lossless") "服务器有 FLAC 等无损文件时存无损，没有再存 MP3" else "统一存 320k MP3，省空间",
                    options = listOf("无损优先", "320k MP3"),
                    selected = if (acquireQuality == "lossless") "无损优先" else "320k MP3",
                    onSelect = { acquireQuality = if (it == "无损优先") "lossless" else "high"; pushAcquireSettings() },
                )
                Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                SettingSegmentedRow(
                    title = "曲库里已经有",
                    subtitle = if (acquireDupPolicy == "skip") "同名同歌手的歌已在曲库里就不再转存" else "曲库里只有 MP3 时，再转存一份无损的换上",
                    options = listOf("跳过", "升级无损"),
                    selected = if (acquireDupPolicy == "skip") "跳过" else "升级无损",
                    onSelect = { acquireDupPolicy = if (it == "跳过") "skip" else "upgrade"; pushAcquireSettings() },
                )
                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                SettingChoiceRow(
                    title = "文件名和文件夹",
                    subtitle = samplePath,
                    options = acquireLayouts.map { it.label },
                    selected = activeLayout.label,
                    onSelect = { sel ->
                        acquireLayoutId = acquireLayouts.firstOrNull { it.label == sel }?.id ?: "flat"
                        pushAcquireSettings()
                    },
                )
                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                AcquireSubdir(acquireSubdir, {
                    acquireSubdir = it.take(120)
                    acquireSubdirDirty = acquireSubdir.trim() != acquireSubdirSaved
                }) { if (acquireSubdirDirty) pushAcquireSettings(includeSubdir = true) }

                SettingThinDivider()
                Text("一起写进去", color = palette.inkBright, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                SubToggleRow("歌名、歌手、专辑", "写进音频文件的标签，曲库服务器按它归类", acquireEmbedTags) { acquireEmbedTags = it; pushAcquireSettings() }
                SubToggleRow("封面", "把服务器返回的封面大图嵌进文件里", acquireEmbedCover) { acquireEmbedCover = it; pushAcquireSettings() }
                SubToggleRow("专辑文件夹放 cover.jpg", "只在按专辑分文件夹时生效，方便别的播放器认封面", acquireAlbumCover) { acquireAlbumCover = it; pushAcquireSettings() }
                SubToggleRow("歌词", "带时间轴的歌词嵌进文件，播放器里能跟着滚动", acquireEmbedLyrics) { acquireEmbedLyrics = it; pushAcquireSettings() }
                SubToggleRow("同名 .lrc 文件", "在歌旁边再放一份歌词文件，给不读内嵌歌词的播放器用", acquireLrc) { acquireLrc = it; pushAcquireSettings() }

                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                Text(
                    text = "只从你自己接入的标准 Subsonic 服务器同步文件到本机曲库（比如把另一处住处 NAS 里的自建曲库存回这台机器）。存入的音频仅限个人与家庭自用，请勿传播；版权归词曲作者、唱片公司与原平台所有，请支持正版。",
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
                if (!acquireReady && acquireStatusError.isNotBlank()) {
                    Spacer(Modifier.height(DesignTokens.Layout.spaceSmDp))
                    Text(acquireStatusError, color = palette.bad, fontSize = DesignTokens.TypeSize.caption)
                }
                SettingRowError(extraUi.acquireError)
                if (!acquireScanNote.isNullOrBlank()) {
                    Spacer(Modifier.height(DesignTokens.Layout.spaceSmDp))
                    Text(acquireScanNote.orEmpty(), color = palette.teal, fontSize = DesignTokens.TypeSize.micro)
                }
                if (acquireTasks.isNotEmpty()) {
                    SettingThinDivider()
                    AcquireQueueSummarySection(
                        tasks = acquireTasks.toList(),
                        busy = acquireQueueBusy,
                        showFailedBanner = true,
                        onRetryAllFailed = { retryAcquireTasks() },
                        onOpenAll = {
                            selectedAcquireTaskId = null
                            acquireQueueMsg = null
                            showAcquireQueueDialog = true
                            refreshAcquireOverview()
                        },
                        onOpenTask = { taskId ->
                            selectedAcquireTaskId = taskId
                            acquireQueueMsg = null
                            showAcquireQueueDialog = true
                            refreshAcquireOverview()
                        },
                    )
                }
            }

                        },
                        SettingDeckTabSpec("comments", "歌曲热评", comments.light) {
            Column {
            SettingSwitchedCard(
                title = "歌曲热评",
                says = "播放页在歌词旁边轮播网易云的热评",
                icon = { TfVectorIcon(icon = TfIcon.Comment, tint = palette.ink2, size = DesignTokens.Layout.chipRadiusDp) },
                light = comments.light,
                stateLabel = comments.state,
                checked = commentsOn,
                onCheckedChange = { on ->
                    if (!on) expandedMap["comments"] = false
                    saveComments(CommentsPrefsValues(on, commentsCovers))
                },
                showSwitch = !commentsUnread,
                expanded = !commentsUnread && commentsOn && isExpanded("comments"),
                onToggleExpand = { if (commentsOn) toggleCard("comments") },
                canExpand = !commentsUnread && commentsOn,
            ) {
                SubToggleRow(
                    title = "原版找不到时，用翻唱版的热评",
                    subtitle = "原版没版权时，找同名、评论最多的翻唱版，并注明是谁唱的",
                    checked = commentsCovers,
                    onCheckedChange = { saveComments(CommentsPrefsValues(commentsOn, it)) },
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "热评只读不写、不需要登录；按歌名和歌手匹配，结果在 NAS 上存 7 天。网易云限流时会自动停 5 分钟再试，不影响播放。",
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
            }
            if (commentsUnread) SettingUnread(extraUi.commentsWrites.readError) { scope.launch { readComments() } }
            else SettingRowError(extraUi.commentsError)
            }

                        },
                    ),
                    selectedTabId = deckTabOf("find_extra", "acquire"),
                    onSelectTab = { setDeckTab("find_extra", it) },
                )
            }
        }

        // ═════════════════════════════════════════════════════════════════════
        // 分组 5：设备与安全（这台设备 + 账号与成员 + 联动与推送 + 空间与维护）
        // ═════════════════════════════════════════════════════════════════════
        if (showGroup("device")) {
            item { SettingGroupHeader("设备与安全") }

        item {
            val activePresetLabel = when {
                themeMode == "light" || (themeMode == "system" && !palette.isDark) ->
                    if (lightPreset == "mist") "晨雾青" else "暖宣纸"
                else ->
                    if (darkPreset == "night") "夜渡深青" else "玄墨纯黑"
            }
            val modeHint = if (themeMode == "system") "当前随系统为「$activePresetLabel」" else "当前固定为「$activePresetLabel」"
            val tierLabels = listOf(PerformanceTier.High to "高", PerformanceTier.Balanced to "中", PerformanceTier.Low to "低")
            val currentTierShort = tierLabels.firstOrNull { it.first == performanceTier }?.second ?: "高"

            SettingAccordionCard(
                title = "这台设备",
                says = "每台设备各有名字与外观。往音箱送歌时会写上是哪台设备点的",
                icon = {
                    SvgPathIcon(
                        pathData = "M7 3h10a2.2 2.2 0 0 1 2.2 2.2v13.6A2.2 2.2 0 0 1 17 21H7a2.2 2.2 0 0 1-2.2-2.2V5.2A2.2 2.2 0 0 1 7 3zm4 14.5h2",
                        tint = palette.ink2,
                        size = DesignTokens.Layout.chipRadiusDp,
                    )
                },
                light = SettingLight.Ok,
                stateLabel = deviceName.takeIf { extraUi.deviceNameNote.isEmpty() },
                expanded = isExpanded("me"),
                onToggle = { toggleCard("me") },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        SubAddressField(
                            label = "名字 · ${extraUi.deviceNameNote.ifEmpty { "最多 20 个字" }}",
                            value = deviceNameDraft,
                            onValueChange = { deviceNameDraft = it.take(20); deviceNameMsg = null; extraUi.deviceNameMsgIsError = false },
                        )
                    }
                    SubActionPill("保存", accent = deviceNameDraft.trim().isNotEmpty() && deviceNameDraft.trim() != deviceName) {
                        val trimmed = deviceNameDraft.trim()
                        if (trimmed.isNotEmpty()) {
                            if (!AdminApiHelper.isLive(app)) {
                                deviceName = trimmed
                                deviceNameMsg = "已改名"
                                extraUi.deviceNameMsgIsError = false
                            } else {
                                scope.launch {
                                    AdminApiHelper.requestJson(app, "PUT", "/api/me", JSONObject().put("name", trimmed))
                                        .onSuccess { obj ->
                                            val saved = obj.optString("name").ifBlank { trimmed }
                                            deviceName = saved
                                            deviceNameDraft = saved
                                            deviceNameMsg = "已改名"
                                            extraUi.deviceNameMsgIsError = false
                                            extraUi.deviceNameNote = ""
                                        }
                                        .onFailure { err ->
                                            deviceNameMsg = err.message ?: "改名失败"
                                            extraUi.deviceNameMsgIsError = true
                                        }
                                }
                            }
                        }
                    }
                }
                if (!deviceNameMsg.isNullOrBlank()) {
                    Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                    Text(
                        deviceNameMsg.orEmpty(),
                        color = if (extraUi.deviceNameMsgIsError) palette.bad else palette.ok,
                        fontSize = DesignTokens.TypeSize.micro,
                    )
                }
                SettingThinDivider()
                SettingSegmentedRow(
                    title = "外观",
                    subtitle = modeHint,
                    options = listOf("跟随系统", "浅色", "深色"),
                    selected = when (themeMode) {
                        "light" -> "浅色"
                        "dark" -> "深色"
                        else -> "跟随系统"
                    },
                    onSelect = { sel ->
                        val nextMode = when (sel) {
                            "浅色" -> "light"
                            "dark", "深色" -> "dark"
                            else -> "system"
                        }
                        app?.setThemeMode(nextMode, systemDark = systemDark)
                    },
                )
                SettingThinDivider()
                Text("日间主题", color = palette.ink, fontSize = DesignTokens.TypeSize.folderBody, fontWeight = FontWeight.Medium)
                Text("浅色模式或白天跟随系统时使用", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                Spacer(Modifier.height(DesignTokens.Layout.spaceSmDp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                ) {
                    LIGHT_THEME_CARDS.forEach { meta ->
                        ThemePresetCard(
                            meta = meta,
                            selected = lightPreset == meta.preset.key,
                            isLive = palette.preset == meta.preset,
                            modifier = Modifier.weight(1f),
                            onClick = { app?.setTonePreset(meta.preset, systemDark = systemDark) },
                        )
                    }
                }
                SettingThinDivider()
                Text("夜间主题", color = palette.ink, fontSize = DesignTokens.TypeSize.folderBody, fontWeight = FontWeight.Medium)
                Text("深色模式或夜晚跟随系统时使用", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                Spacer(Modifier.height(DesignTokens.Layout.spaceSmDp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceMdDp),
                ) {
                    DARK_THEME_CARDS.forEach { meta ->
                        ThemePresetCard(
                            meta = meta,
                            selected = darkPreset == meta.preset.key,
                            isLive = palette.preset == meta.preset,
                            modifier = Modifier.weight(1f),
                            onClick = { app?.setTonePreset(meta.preset, systemDark = systemDark) },
                        )
                    }
                }
                SettingThinDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("播放列表", color = palette.ink, fontSize = DesignTokens.TypeSize.folderBody, fontWeight = FontWeight.Medium)
                        // 网页的列表存在 NAS 上，安卓的只在这台手机里
                        Text(
                            text = extraUi.queueNote.ifEmpty { "本机的播放列表只存在这台设备上" },
                            color = palette.ink3,
                            fontSize = DesignTokens.TypeSize.micro,
                        )
                    }
                    SubActionPill("清掉") { extraUi.clearingQueue = true }
                }
                if (extraUi.clearingQueue) {
                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                    SettingConfirmBox(
                        text = "清掉这台设备的播放列表？正在本机放的会停下，歌单和收藏不受影响。",
                        confirmLabel = "清掉",
                        onConfirm = {
                            app?.playbackController?.forgetLocalQueue()
                            extraUi.clearingQueue = false
                            extraUi.queueNote = "已清掉"
                        },
                        onCancel = { extraUi.clearingQueue = false },
                    )
                }
                SettingThinDivider()
                Text("各台设备自己记着的", color = palette.ink, fontSize = DesignTokens.TypeSize.folderBody, fontWeight = FontWeight.Medium)
                Text(
                    text = "外观主题、播放位置、本机列表、音效和歌词字号只在这台设备上；设置、收藏和歌单全家共用",
                    color = palette.ink3,
                    fontSize = DesignTokens.TypeSize.micro,
                    lineHeight = DesignTokens.TypeSize.bodyLarge,
                )
            }
        }


            if (canSettings) {
                item(key = "brand_setting") {
                    val brandState by com.trackferry.nativeapp.core.BrandCatalog.state.collectAsState()
                    SettingAccordionCard(
                        title = "界面形象",
                        says = "管理员选一次，全家共用。播放时，进度条上的形象也会动。",
                        icon = {
                            Image(
                                painter = com.trackferry.nativeapp.core.rememberBrandMarkPainter(),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(DesignTokens.Layout.chipRadiusDp),
                            )
                        },
                        light = SettingLight.Ok,
                        stateLabel = brandState.label,
                        expanded = isExpanded("brand"),
                        onToggle = { toggleCard("brand") },
                    ) {
                        BrandSettingContent(app = app)
                    }
                }
            }

            if (canSettings && currentMe.isAdmin && app != null && !serverConfig.isSandboxMode) {
                item(key = "deck_account_family") {
                    val membersReport = SettingReport(extraUi.members?.let { if (it > 0) "${it + 1} 人" else "仅管理员" })
                    SettingDeckCard(
                        title = "账号与成员",
                        says = "管理当前账号密码、已登录设备与家庭成员权限",
                        icon = {
                            SvgPathIcon(
                                pathData = "M16 19v-1.5a3.5 3.5 0 0 0-3.5-3.5h-5A3.5 3.5 0 0 0 4 17.5V19M10 8.5a3.2 3.2 0 1 0 0-6.4 3.2 3.2 0 0 0 0 6.4zM20 19v-1.5a3.5 3.5 0 0 0-2.5-3.35",
                                tint = palette.ink2,
                                size = DesignTokens.Layout.chipRadiusDp,
                            )
                        },
                        expanded = isExpanded("deck_account_family"),
                        onToggle = { toggleCard("deck_account_family") },
                        stateLabel = deckReport(listOf(accountReport(currentMe), membersReport)).state,
                        tabs = listOf(
                            SettingDeckTabSpec("password", "我的账号") {
            MyAccountCard(app, currentMe, extraUi.account, actionScope = scope)

                            },
                            SettingDeckTabSpec("family", "家庭成员") {
                var managingFamily by remember { mutableStateOf(false) }
                val actions = LocalTrackFerryActions.current
                SettingActionCard(
                    title = "家庭成员",
                    says = if (currentMe.canChangeMode) "管理家庭账号、成员播放权限、歌单和闹钟"
                        else "给家人各开一个账号：可以听歌、收藏、推歌；管哪些歌单、在哪几台音箱上设闹钟由你决定；系统设置只有管理员能动",
                    stateLabel = membersReport.state,
                    icon = {
                        SvgPathIcon(
                            pathData = "M16 19v-1.5a3.5 3.5 0 0 0-3.5-3.5h-5A3.5 3.5 0 0 0 4 17.5V19M10 8.5a3.2 3.2 0 1 0 0-6.4 3.2 3.2 0 0 0 0 6.4zM20 19v-1.5a3.5 3.5 0 0 0-2.5-3.35",
                            tint = palette.ink2,
                            size = DesignTokens.Layout.chipRadiusDp,
                        )
                    },
                    actions = { SubActionPill("管理家庭成员", accent = true) { managingFamily = true } },
                    footer = if (currentMe.canChangeMode && actions != null) ({
                        SubActionPill("成员播放权限", modifier = Modifier.fillMaxWidth()) {
                            actions.openPlayerPanel(SheetRoute.PlaybackMembers)
                        }
                    }) else null,
                )
                if (managingFamily) FamilyManager(app) {
                    managingFamily = false
                    scope.launch { readMembers() } // 人数可能变了
                }

                            },
                        ),
                        selectedTabId = deckTabOf("account_family", "password"),
                        onSelectTab = { setDeckTab("account_family", it) },
                    )
                }
            } else {
        item {
            MyAccountCard(app, currentMe, extraUi.account, actionScope = scope)
        }

            }

            if (canSettings) {
                item(key = "deck_automation_push") {
                    val enabledHooks = hookTargets.count { it.enabled }
                    val home = homeReport(haEnabled, haHasToken, haConnected)
                    val hooks = hooksReport(hookTargets.size, enabledHooks, hookTargets.count { it.enabled && it.id in extraUi.hooksFailing })
                    val push = extraUi.push ?: SettingReport()
                    val linked = deckReport(listOf(home, hooks, push))
                    SettingDeckCard(
                        title = "联动与推送",
                        says = "接入 Home Assistant、事件 Webhook 通知与定时/外部音频推送",
                        icon = {
                            SvgPathIcon(
                                pathData = "M4 12h10M10 7.5 14.5 12 10 16.5M18.5 5v14",
                                tint = palette.ink2,
                                size = DesignTokens.Layout.chipRadiusDp,
                            )
                        },
                        expanded = isExpanded("deck_automation_push"),
                        onToggle = { toggleCard("deck_automation_push") },
                        light = linked.light,
                        stateLabel = linked.state,
                        tabs = listOf(
                            SettingDeckTabSpec("home", "Home Assistant", home.light) {
            @Suppress("DEPRECATION")
            val haClipboard = LocalClipboardManager.current
            fun requestHaToken() {
                if (extraUi.haBusy) return
                extraUi.haError = null
                if (!AdminApiHelper.isLive(app)) {
                    haHasToken = true
                    haGeneratedToken = "tfha_demo_${(100000..999999).random()}"
                    haCopied = false
                    haAskingRotate = false
                    return
                }
                extraUi.haBusy = true
                extraUi.homeWrites.begin()
                scope.launch {
                    AdminApiHelper.requestJson(app, "POST", "/api/home/token")
                        .onSuccess { obj ->
                            haHasToken = true
                            haGeneratedToken = obj.optString("token")
                            haCopied = false
                            haAskingRotate = false
                        }
                        .onFailure { err -> extraUi.haError = err.message?.takeIf { it.isNotBlank() } ?: "生成令牌失败，请重试" }
                    extraUi.haBusy = false
                    if (!extraUi.haKnown) readHome()
                }
            }
            Column {
            SettingSwitchedCard(
                title = "Home Assistant",
                says = "把音箱正在放的歌、歌词和封面实时给它，也能从它那里点歌、播报和控制音箱",
                icon = {
                    SvgPathIcon(
                        pathData = "M4 11.5 12 4.5l8 7M6 10v9.5h12V10M12 19.5v-5M9 12.5l3 2 3-2",
                        tint = palette.ink2,
                        size = DesignTokens.Layout.chipRadiusDp,
                    )
                },
                light = home.light,
                stateLabel = home.state,
                checked = haEnabled,
                onCheckedChange = { on ->
                    if (!extraUi.haBusy) {
                        extraUi.haError = null
                        val prevEnabled = haEnabled
                        val prevToken = haGeneratedToken
                        val prevAsking = haAskingRotate
                        val prevExpanded = expandedMap["home"] == true
                        haEnabled = on
                        if (!on) {
                            haGeneratedToken = null
                            haAskingRotate = false
                            expandedMap["home"] = false
                        } else {
                            expandedMap["home"] = true
                        }
                        if (AdminApiHelper.isLive(app)) {
                            extraUi.haBusy = true
                            extraUi.homeWrites.begin()
                            scope.launch {
                                AdminApiHelper.requestJson(app, "PUT", "/api/home", JSONObject().put("enabled", on))
                                    .onFailure { err ->
                                        haEnabled = prevEnabled
                                        haGeneratedToken = prevToken
                                        haAskingRotate = prevAsking
                                        expandedMap["home"] = prevExpanded
                                        extraUi.haError = err.message?.takeIf { it.isNotBlank() } ?: "Home Assistant 开关没有保存，请重试"
                                    }
                                extraUi.haBusy = false
                                // 首次读取已经作废：补读一次，令牌和连接数才是真的
                                if (!extraUi.haKnown) readHome()
                            }
                        }
                    }
                },
                expanded = haEnabled && isExpanded("home"),
                onToggleExpand = { if (haEnabled) toggleCard("home") },
            ) {
                SettingKeyValueRow("服务地址", savedStreamUrl.ifBlank { "未设置" })
                SettingKeyValueRow("令牌", if (haHasToken) "已设置，只用于这个接口" else "还没有生成")
                if (!haGeneratedToken.isNullOrBlank()) {
                    Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                            .background(palette.elevated.copy(alpha = 0.65f))
                            .padding(DesignTokens.Layout.dockBottomMarginDp),
                    ) {
                        Text("只显示这一次，复制后填到 Home Assistant：", color = palette.ink2, fontSize = DesignTokens.TypeSize.micro)
                        Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                        Text(haGeneratedToken.orEmpty(), color = palette.inkBright, fontSize = DesignTokens.TypeSize.micro, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                        SubActionPill(if (haCopied) "已复制" else "复制") {
                            haClipboard.setText(AnnotatedString(haGeneratedToken.orEmpty()))
                            haCopied = true
                        }
                    }
                }
                Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                if (haAskingRotate) {
                    SettingConfirmBox(
                        text = "换新后旧令牌立即失效，Home Assistant 要重新填写。",
                        confirmLabel = "换新",
                        onConfirm = {
                            requestHaToken()
                        },
                        onCancel = { haAskingRotate = false },
                    )
                } else {
                    SubActionPill(if (haHasToken) "换新令牌" else "生成令牌", accent = !haHasToken, enabled = !extraUi.haBusy) {
                        if (haHasToken) {
                            haAskingRotate = true
                        } else {
                            requestHaToken()
                        }
                    }
                }
            }
            if (!extraUi.haError.isNullOrBlank()) {
                Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                Text(extraUi.haError.orEmpty(), color = palette.bad, fontSize = DesignTokens.TypeSize.micro)
            }
            }

                            },
                            SettingDeckTabSpec("hooks", "事件推送", hooks.light) {
            val providerNames = mapOf(
                "dingtalk" to "钉钉",
                "feishu" to "飞书",
                "wecom" to "企业微信",
                "telegram" to "Telegram",
                "slack" to "Slack",
                "discord" to "Discord",
                "generic" to "通用 Webhook",
            )
            val eventWords = mapOf(
                "song.started" to "音箱开始播放",
                "song.played" to "发出播放请求",
                "song.finished" to "音箱播放完毕",
                "song.failed" to "音箱播放失败",
                "song.missing" to "歌曲未找到",
                "list.synced" to "歌单刷新成功",
                "list.sync_failed" to "歌单刷新失败",
                "command" to "音箱听到口令",
            )
            SettingAccordionCard(
                title = "事件推送",
                says = "订阅播放、音箱和歌单事件，发送到群聊或自动化服务",
                icon = {
                    SvgPathIcon(
                        pathData = "M4 12h10M10 7.5 14.5 12 10 16.5M18.5 5v14",
                        tint = palette.ink2,
                        size = DesignTokens.Layout.chipRadiusDp,
                    )
                },
                light = hooks.light,
                stateLabel = hooks.state,
                expanded = isExpanded("hooks"),
                onToggle = { toggleCard("hooks") },
            ) {
                fun newHook(provider: String) {
                    hookDraftName = ""; hookDraftUrl = ""; hookDraftToken = ""; hookDraftChat = ""; hookDraftThread = ""
                    hookDraftSigning = ""; hookDraftKeyword = ""; hookFormError = null
                    extraUi.textDrafts.clear(); extraUi.jsonDrafts.clear()
                    hookDraftEvents.clear(); hookDraftEvents.addAll(listOf("song.failed", "song.missing", "list.sync_failed"))
                    addingHookProvider = provider
                }
                @Composable fun HookForm() {
                val providerHelp = mapOf(
                    "dingtalk" to "复制已有自定义群机器人的 Webhook。机器人开启加签或关键词时，填写下面对应的值。",
                    "feishu" to "在群设置 → 群机器人 → 添加机器人 → 自定义机器人中复制 Webhook。开启签名或关键词时，填写下面对应的值。",
                    "wecom" to "在企业微信群设置的「消息推送」或「群机器人」中复制 Webhook。",
                    "telegram" to "用 BotFather 创建机器人，并将它加入接收消息的群组或频道。私聊需要先向机器人发送一条消息。",
                    "slack" to "在 Slack 应用的 Incoming Webhooks 中添加目标频道，再复制该频道的 Webhook。",
                    "discord" to "在频道设置 → 整合 → Webhook 中创建 Webhook，再复制地址。",
                    "generic" to "给 Home Assistant、n8n 或自己的服务发送带 TrackFerry 签名的 JSON。",
                )
                if (addingHookProvider != null) {
                    val pKey = addingHookProvider!!
                    val pName = providerNames[pKey] ?: pKey
                    val editingHook = editingHookId?.let { id -> hookTargets.firstOrNull { it.id == id } }
                    val keepsHookProvider = editingHook != null && editingHook.provider == pKey
                    val hasSavedSigningSecret = keepsHookProvider && editingHook.hasSigningSecret
                    Text("推送平台", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                    Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                    ) {
                        providerNames.forEach { (key, label) ->
                            HookPresetChip(
                                provider = key,
                                label = label,
                                selected = key == pKey,
                                onClick = {
                                    if (addingHookProvider != key) {
                                        hookDraftUrl = ""; hookDraftToken = ""; hookDraftSigning = ""
                                        hookDraftKeyword = editingHook?.takeIf { it.provider == key }?.keyword.orEmpty()
                                    }
                                    addingHookProvider = key
                                    extraUi.hookDraftClearSigning = false
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                    Text(
                        text = providerHelp[pKey].orEmpty(),
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.caption,
                        lineHeight = DesignTokens.TypeSize.bodyMediumLineHeight,
                    )
                    Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                    if (pKey == "telegram") {
                        SubPasswordField(label = if (keepsHookProvider) "Bot Token（留空保留已保存 Token）" else "Bot Token（必填）", value = hookDraftToken, onValueChange = { hookDraftToken = it; hookFormError = null })
                        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                        SubAddressField(label = "聊天 ID（必填）", value = hookDraftChat, onValueChange = { hookDraftChat = it; hookFormError = null })
                        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                        SubAddressField(label = "话题 ID（选填，数字）", value = hookDraftThread, onValueChange = { hookDraftThread = it.filter(Char::isDigit).take(12) })
                    } else {
                        SubPasswordField(label = if (keepsHookProvider) "Webhook 地址（留空保留已保存地址）" else "Webhook 地址", value = hookDraftUrl, onValueChange = { hookDraftUrl = it; hookFormError = null })
                        if (pKey == "dingtalk" || pKey == "feishu") {
                            Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                            SubPasswordField(
                                label = if (hasSavedSigningSecret) "签名密钥（留空保留已保存密钥）" else "签名密钥（可选）",
                                value = hookDraftSigning,
                                enabled = !extraUi.hookDraftClearSigning,
                                onValueChange = {
                                    hookDraftSigning = it
                                    if (it.isNotBlank()) extraUi.hookDraftClearSigning = false
                                },
                            )
                            if (hasSavedSigningSecret && hookDraftSigning.isBlank()) {
                                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "清除已保存签名密钥",
                                        color = palette.ink2,
                                        fontSize = DesignTokens.TypeSize.caption,
                                    )
                                    TfSwitch(
                                        checked = extraUi.hookDraftClearSigning,
                                        onCheckedChange = { extraUi.hookDraftClearSigning = it },
                                    )
                                }
                            }
                            Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                            SubAddressField(label = "安全关键词（可选）", value = hookDraftKeyword, onValueChange = { hookDraftKeyword = it.take(40) })
                        }
                    }
                    hookFormError?.let { err ->
                        Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                        Text(err, color = palette.bad, fontSize = DesignTokens.TypeSize.micro)
                    }
                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                    SubAddressField(label = "显示名称（选填）", value = hookDraftName, onValueChange = { hookDraftName = it.take(40) })
                    Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                    Text("事件订阅（已选 ${hookDraftEvents.size} 项）", color = palette.inkBright, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        eventWords.forEach { (evKey, evLabel) ->
                            val picked = evKey in hookDraftEvents
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                                    .background(if (picked) palette.stone else palette.elevated2)
                                    .clickable {
                                        if (picked) hookDraftEvents.remove(evKey) else hookDraftEvents.add(evKey)
                                    }
                                    .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp, vertical = DesignTokens.Layout.trackCoverRadiusDp),
                            ) {
                                Text(evLabel, color = if (picked) palette.inkOnStone else palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                            }
                        }
                    }
                    Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                    val templates = if (pKey == "generic") extraUi.jsonDrafts else extraUi.textDrafts
                    HookMessages(app, extraUi.hookData, hookDraftEvents.toList(), eventWords, templates, hookDraftKeyword, pKey == "generic", extraUi.savingHookId == null)
                    Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                    Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                        SubActionPill(if (editingHookId != null) "保存修改" else "保存目标", enabled = extraUi.savingHookId == null, accent = true, modifier = Modifier.weight(1f)) {
                            val saveId = editingHookId
                            val isEdit = saveId != null
                            val target = if (pKey == "telegram") hookDraftChat.trim() else hookDraftUrl.trim()
                            if (pKey == "telegram" && ((!keepsHookProvider && hookDraftToken.isBlank()) || hookDraftChat.isBlank())) {
                                hookFormError = "Telegram 需要填写 Bot Token 和聊天 ID"
                                return@SubActionPill
                            }
                            if (!keepsHookProvider && pKey != "telegram" && target.isBlank()) {
                                hookFormError = "请填写 Webhook 地址"
                                return@SubActionPill
                            }
                            if (hookDraftEvents.isEmpty()) {
                                hookFormError = "请至少勾选一个事件"
                                return@SubActionPill
                            }
                            val saveOn = if (isEdit) extraUi.hookDraftOn else true
                            val clearSigning = hasSavedSigningSecret && extraUi.hookDraftClearSigning && hookDraftSigning.isBlank()
                            if (!AdminApiHelper.isLive(app)) {
                                if (isEdit) {
                                    val i = hookTargets.indexOfFirst { it.id == editingHookId }
                                    if (i >= 0) {
                                        val old = hookTargets[i]
                                        val nextHasSecret = when {
                                            pKey != "dingtalk" && pKey != "feishu" -> false
                                            clearSigning -> false
                                            hookDraftSigning.isNotBlank() -> true
                                            else -> keepsHookProvider && old.hasSigningSecret
                                        }
                                        hookTargets[i] = old.copy(
                                            provider = pKey,
                                            name = hookDraftName.trim().ifBlank { pName },
                                            target = target.ifBlank { old.target },
                                            enabled = saveOn,
                                            events = hookDraftEvents.toList(),
                                            keyword = hookDraftKeyword.trim(),
                                            chatId = hookDraftChat.trim(),
                                            threadId = hookDraftThread.toIntOrNull() ?: 0,
                                            hasSigningSecret = nextHasSecret,
                                        )
                                    }
                                } else {
                                    hookTargets.add(
                                        HookTargetItem(
                                            id = "hk_${System.currentTimeMillis()}",
                                            provider = pKey,
                                            name = hookDraftName.trim().ifBlank { pName },
                                            target = target,
                                            enabled = true,
                                            events = hookDraftEvents.toList(),
                                            hasSigningSecret = (pKey == "dingtalk" || pKey == "feishu") && hookDraftSigning.isNotBlank(),
                                        ),
                                    )
                                }
                                hookDraftUrl = ""; hookDraftToken = ""; hookDraftChat = ""; hookDraftThread = ""
                                hookDraftSigning = ""; extraUi.hookDraftClearSigning = false; extraUi.hookDraftOn = true; hookDraftKeyword = ""; hookDraftName = ""; hookFormError = null
                                editingHookId = null; addingHookProvider = null
                            } else {
                                extraUi.savingHookId = saveId ?: "new"
                                val submittedTemplates = templates.toMap()
                                scope.launch {
                                    val body = buildHookSavePayload(
                                        provider = pKey,
                                        name = hookDraftName.trim().ifBlank { pName },
                                        url = hookDraftUrl.trim(),
                                        botToken = hookDraftToken.trim(),
                                        chatId = hookDraftChat.trim(),
                                        threadId = hookDraftThread.toIntOrNull() ?: 0,
                                        signingSecret = hookDraftSigning,
                                        clearSigningSecret = clearSigning,
                                        keyword = hookDraftKeyword.trim(),
                                        on = saveOn,
                                        events = hookDraftEvents.toList(),
                                        templates = submittedTemplates,
                                    )
                                    val reqMethod = if (isEdit) "PUT" else "POST"
                                    val reqPath = if (isEdit) "/api/hooks/$saveId" else "/api/hooks"
                                    AdminApiHelper.requestJson(app, reqMethod, reqPath, body)
                                        .onSuccess { res ->
                                            val fallbackHasSecret = when {
                                                pKey != "dingtalk" && pKey != "feishu" -> false
                                                clearSigning -> false
                                                hookDraftSigning.isNotBlank() -> true
                                                else -> hasSavedSigningSecret
                                            }
                                            val updated = HookTargetItem(
                                                id = res.optString("id").ifBlank { saveId ?: "hk_${System.currentTimeMillis()}" },
                                                provider = pKey,
                                                name = res.optString("name").ifBlank { hookDraftName.trim().ifBlank { pName } },
                                                target = res.optString("target").ifBlank { target },
                                                enabled = res.optBoolean("on", saveOn),
                                                events = hookDraftEvents.toList(),
                                                keyword = res.optString("keyword", hookDraftKeyword.trim()),
                                                chatId = res.optString("chat_id", hookDraftChat.trim()),
                                                threadId = res.optInt("thread_id", hookDraftThread.toIntOrNull() ?: 0),
                                                hasSigningSecret = res.optBoolean("has_signing_secret", fallbackHasSecret),
                                                templates = submittedTemplates,
                                            )
                                            val i = hookTargets.indexOfFirst { it.id == updated.id }
                                            if (i >= 0) hookTargets[i] = updated else hookTargets.add(updated)
                                            readHooks()
                                            hookDraftUrl = ""; hookDraftToken = ""; hookDraftChat = ""; hookDraftThread = ""
                                            hookDraftSigning = ""; extraUi.hookDraftClearSigning = false; extraUi.hookDraftOn = true; hookDraftKeyword = ""; hookDraftName = ""; hookFormError = null
                                            editingHookId = null; addingHookProvider = null
                                        }
                                        .onFailure { err -> hookFormError = err.message ?: "保存推送目标失败" }
                                    extraUi.savingHookId = null
                                }
                            }
                        }
                        SubActionPill("取消", modifier = Modifier.weight(1f), enabled = extraUi.savingHookId == null) {
                            editingHookId = null
                            extraUi.hookDraftClearSigning = false
                            extraUi.hookDraftOn = true
                            extraUi.textDrafts.clear(); extraUi.jsonDrafts.clear()
                            addingHookProvider = null
                        }
                    }
                }
                }
                extraUi.hookReadError?.let { Text(it, color = palette.bad); PwaButton("重试读取", onClick = { scope.launch { readHooks() } }) }
                if (hookTargets.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                        hookTargets.forEach { hook ->
                            if (editingHookId == hook.id) HookForm() else Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                                    .background(palette.elevated.copy(alpha = 0.5f))
                                    .padding(DesignTokens.Layout.dockBottomMarginDp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    HookProviderLogo(provider = hook.provider, large = true)
                                    Spacer(Modifier.width(DesignTokens.Layout.playerCoverRadiusDp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(hook.name, color = palette.inkBright, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium)
                                        Text(
                                            text = "${providerNames[hook.provider] ?: hook.provider} · ${hook.target}",
                                            color = palette.ink3,
                                            fontSize = DesignTokens.TypeSize.caption,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Text(
                                        text = if (!hook.enabled) "已停用" else hook.statusText,
                                        color = if (hook.statusOk == true) palette.ok else palette.ink3,
                                        fontSize = DesignTokens.TypeSize.micro,
                                    )
                                    Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                                    TfSwitch(
                                        checked = hook.enabled,
                                        enabled = hook.id != editingHookId && hook.id != extraUi.savingHookId,
                                        onCheckedChange = { on ->
                                            extraUi.rowErrors.remove("hook:${hook.id}")
                                            hookTargets.updateHook(hook.id) { it.copy(enabled = on) }
                                            if (AdminApiHelper.isLive(app)) {
                                                scope.launch {
                                                    // 后端约定：未改地址时 url 传 "" 保留原真实地址，避免把脱敏 target 当新 URL 提交报 400
                                                    val body = JSONObject()
                                                        .put("provider", hook.provider)
                                                        .put("name", hook.name)
                                                        .put("url", "")
                                                        .put("on", on)
                                                        .put("events", JSONArray(hook.events))
                                                        .apply {
                                                            if (hook.keyword.isNotBlank()) put("keyword", hook.keyword)
                                                            if (hook.chatId.isNotBlank()) put("chat_id", hook.chatId)
                                                            if (hook.threadId != 0) put("thread_id", hook.threadId)
                                                            if (hook.templates.isNotEmpty()) {
                                                                val tpl = JSONObject()
                                                                hook.templates.forEach { (k, v) -> tpl.put(k, v) }
                                                                put("templates", tpl)
                                                            }
                                                        }
                                                    AdminApiHelper.requestJson(app, "PUT", "/api/hooks/${hook.id}", body)
                                                        .onSuccess { extraUi.rowErrors.remove("hook:${hook.id}") }
                                                        .onFailure { err ->
                                                            hookTargets.updateHook(hook.id) { it.copy(enabled = hook.enabled) }
                                                            extraUi.rowErrors["hook:${hook.id}"] = err.message?.takeIf { it.isNotBlank() } ?: "推送开关没有保存，请重试"
                                                        }
                                                }
                                            }
                                        },
                                    )
                                }
                                SettingRowError(extraUi.rowErrors["hook:${hook.id}"])
                                Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                                Text(
                                    text = hook.events.mapNotNull { eventWords[it] }.joinToString(" · ").ifBlank { "未选择事件" },
                                    color = palette.ink3,
                                    fontSize = DesignTokens.TypeSize.caption,
                                )
                                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                                HookActivity(hook, extraUi.hookData, eventWords)
                                var sending by remember(hook.id) { mutableStateOf(false) }
                                var testEvent by remember(hook.id) { mutableStateOf("") }
                                if (hook.provider == "generic") {
                                    val events = listOf("") + hook.events
                                    SettingPickIndexButton(events.map { if (it.isBlank()) "通用连接测试" else eventWords[it] ?: it },
                                        events.indexOf(testEvent).coerceAtLeast(0), { testEvent = events[it] }, enabled = !sending)
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                                    SubActionPill(if (sending) "正在发送…" else if (hook.provider == "generic") "发送测试事件" else "发测试消息", enabled = !sending) {
                                        if (!AdminApiHelper.isLive(app)) {
                                            hookTargets.updateHook(hook.id) { it.copy(statusText = "测试通过（演示）", statusOk = true) }
                                        } else {
                                            hookTargets.updateHook(hook.id) { it.copy(statusText = "正在发送测试…", statusOk = null) }
                                            scope.launch {
                                                sending = true
                                                val ev = testEvent
                                                val path = if (ev.isNotBlank()) "/api/hooks/${hook.id}/try?event=$ev" else "/api/hooks/${hook.id}/try"
                                                AdminApiHelper.requestJson(app, "POST", path)
                                                    .onSuccess { res ->
                                                        val ok = res.optBoolean("ok", true)
                                                        val msg = res.optString("error").ifBlank { if (ok) "测试发送成功" else "测试失败" }
                                                        hookTargets.updateHook(hook.id) { it.copy(statusText = msg, statusOk = ok) }
                                                    }
                                                    .onFailure { err ->
                                                        hookTargets.updateHook(hook.id) { it.copy(statusText = err.message ?: "测试失败", statusOk = false) }
                                                    }
                                                sending = false
                                                readHooks()
                                            }
                                        }
                                    }
                                    SubActionPill("编辑", enabled = extraUi.savingHookId == null) {
                                        editingHookId = hook.id
                                        addingHookProvider = hook.provider
                                        hookDraftName = hook.name
                                        hookDraftUrl = ""
                                        hookDraftToken = ""
                                        hookDraftChat = hook.chatId
                                        hookDraftThread = if (hook.threadId != 0) hook.threadId.toString() else ""
                                        hookDraftSigning = ""
                                        extraUi.hookDraftClearSigning = false
                                        extraUi.hookDraftOn = hook.enabled
                                        hookDraftKeyword = hook.keyword
                                        hookDraftEvents.clear()
                                        hookDraftEvents.addAll(hook.events)
                                        extraUi.textDrafts.clear()
                                        extraUi.jsonDrafts.clear()
                                        (if (hook.provider == "generic") extraUi.jsonDrafts else extraUi.textDrafts).putAll(hook.templates)
                                        hookFormError = null
                                    }
                                    if (hook.provider == "generic") {
                                        SubActionPill("换新密钥") {
                                            extraUi.confirmRotateHookId = hook.id
                                        }
                                    }
                                    SubActionPill("删除") {
                                        confirmDeleteHookId = hook.id
                                    }
                                }
                                if (confirmDeleteHookId == hook.id) {
                                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                                    SettingConfirmBox(
                                        text = "确定删除推送目标「${hook.name}」？删除后将不再推送事件。",
                                        confirmLabel = "确认删除",
                                        onConfirm = {
                                            confirmDeleteHookId = null
                                            extraUi.rowErrors.remove("hook:${hook.id}")
                                            if (AdminApiHelper.isLive(app)) {
                                                scope.launch {
                                                    AdminApiHelper.requestJson(app, "DELETE", "/api/hooks/${hook.id}")
                                                        .onSuccess { hookTargets.removeAll { it.id == hook.id } }
                                                        .onFailure { err ->
                                                            extraUi.rowErrors["hook:${hook.id}"] = err.message?.takeIf { it.isNotBlank() } ?: "推送目标没有删除，请重试"
                                                        }
                                                }
                                            } else hookTargets.removeAll { it.id == hook.id }
                                        },
                                        onCancel = { confirmDeleteHookId = null },
                                    )
                                }
                                if (extraUi.confirmRotateHookId == hook.id) {
                                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                                    SettingConfirmBox(
                                        text = "换新后旧密钥立即失效，接收端也要换成新的。",
                                        confirmLabel = "更换密钥",
                                        onConfirm = {
                                            extraUi.confirmRotateHookId = null
                                            extraUi.hookSecretBannerIsError = false
                                            if (AdminApiHelper.isLive(app)) {
                                                scope.launch {
                                                    AdminApiHelper.requestJson(app, "POST", "/api/hooks/${hook.id}/secret")
                                                        .onSuccess { res ->
                                                            val sec = res.optString("secret").ifBlank { res.optString("signing_secret") }
                                                            extraUi.hookSecretBannerIsError = false
                                                            hookSecretBanner = if (sec.isNotBlank()) "新签名密钥（仅显示一次）：$sec" else "已轮换签名密钥"
                                                            readHooks()
                                                        }
                                                        .onFailure { err ->
                                                            extraUi.hookSecretBannerIsError = true
                                                            hookSecretBanner = err.message?.takeIf { it.isNotBlank() } ?: "轮换密钥失败"
                                                        }
                                                }
                                            } else {
                                                hookSecretBanner = "新签名密钥（演示）：tfhk_demo_${(100000..999999).random()}"
                                            }
                                        },
                                        onCancel = { extraUi.confirmRotateHookId = null },
                                    )
                                }
                            }
                        }
                    }
                    if (!hookSecretBanner.isNullOrBlank()) {
                        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                        Text(
                            hookSecretBanner.orEmpty(),
                            color = if (extraUi.hookSecretBannerIsError) palette.bad else palette.stone,
                            fontSize = DesignTokens.TypeSize.micro,
                        )
                    }
                    Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                }

                if (addingHookProvider != null && editingHookId == null) HookForm()
                else if (hookTargets.isEmpty()) {
                    Text("选择推送目标", color = palette.ink2, fontSize = DesignTokens.TypeSize.dockLabelLineHeight)
                    Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                    ) {
                        providerNames.forEach { (key, label) ->
                            HookPresetChip(
                                provider = key,
                                label = label,
                                selected = false,
                                onClick = {
                                    editingHookId = null
                                    extraUi.hookDraftOn = true
                                    extraUi.hookDraftClearSigning = false
                                    newHook(key)
                                },
                            )
                        }
                    }
                } else if (hookTargets.size < 10) {
                    SubActionPill("添加推送目标", modifier = Modifier.fillMaxWidth()) {
                        editingHookId = null
                        extraUi.hookDraftOn = true
                        extraUi.hookDraftClearSigning = false
                        newHook("generic")
                    }
                }

                SettingThinDivider()
                Text(
                    text = if (hookHelpExpanded) "▾ 通用 Webhook 格式与验签" else "▸ 通用 Webhook 格式与验签",
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.micro,
                    modifier = Modifier.clickable { hookHelpExpanded = !hookHelpExpanded },
                )
                if (hookHelpExpanded) {
                    Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                    Text(
                        text = "请求：POST JSON，事件名在请求头 X-TrackFerry-Event，签名使用 HMAC-SHA256 十六进制。后台推送失败后间隔 2 秒、10 秒、30 秒重试。",
                        color = palette.ink3,
                        fontSize = 11.5.sp,
                        lineHeight = DesignTokens.TypeSize.bodyLarge,
                    )
                }
            }

                            },
                            SettingDeckTabSpec("push", "推送音频", push.light) {
PushAudioCard(app, expanded = isExpanded("push"), onExpand = { expandedMap["push"] = it }, onReport = { extraUi.push = it })

                            },
                        ),
                        selectedTabId = deckTabOf("automation_push", "home"),
                        onSelectTab = { setDeckTab("automation_push", it) },
                    )
                }

                item(key = "deck_ops_storage") {
            val liveStorage = AdminApiHelper.rememberIsLive(app)
            val localUsedMb = cacheStats?.usedMb ?: cacheUsedMb
            val limitMb = if (liveStorage) serverCacheLimitMb else (cacheStats?.limitMb ?: serverConfig.cacheLimitMb)
            val songsUsedMb = if (cacheSongsOn) cachedSongsMb else 0
            val partsMb = songsUsedMb + transcodeMb + coversMb + thumbsMb
            val usedBytes = extraUi.storageUsed?.takeIf { liveStorage } ?: ((if (liveStorage) partsMb else localUsedMb + partsMb) * 1048576L)
            val (space, spaceSays) = storageReport(usedBytes, limitMb, extraUi.storageFallback, storageSongsPlace)
            val spaceKnown = !liveStorage || extraUi.storageUsed != null
                    SettingDeckCard(
                        title = "空间与维护",
                        says = "查看缓存占用、系统运行日志以及配置备份与恢复",
                        icon = {
                            SvgPathIcon(
                                pathData = "M14.5 6.5a4.2 4.2 0 0 0-5.4 5.4L4.3 16.7a1.8 1.8 0 0 0 2.5 2.5l4.8-4.8a4.2 4.2 0 0 0 5.4-5.4l-2.3 2.3-2.5-2.5z",
                                tint = palette.ink2,
                                size = DesignTokens.Layout.chipRadiusDp,
                            )
                        },
                        expanded = isExpanded("deck_ops_storage"),
                        onToggle = { toggleCard("deck_ops_storage") },
                        light = space.light.takeIf { spaceKnown },
                        stateLabel = space.state.takeIf { spaceKnown },
                        tabs = listOf(
                            SettingDeckTabSpec("storage", "缓存与空间", space.light.takeIf { spaceKnown }) {
            val totalUsedMb = (usedBytes / 1048576L).toInt()
            val pct = if (limitMb > 0) (usedBytes * 100.0 / (limitMb * 1048576.0)).roundToInt().coerceIn(0, 100) else 0
            val limitChoices = listOf(
                512 to "上限 512 MB",
                1024 to "上限 1 GB",
                2048 to "上限 2 GB",
                4096 to "上限 4 GB",
                5120 to "上限 5 GB",
                10240 to "上限 10 GB",
                20480 to "上限 20 GB",
                51200 to "上限 50 GB",
                -1 to "不限",
            )
            val currentLimitLabel = limitChoices.firstOrNull { it.first == limitMb }?.second
                ?: if (limitMb <= 0) "不限" else "上限 ${if (limitMb >= 1024) "${limitMb / 1024} GB" else "$limitMb MB"}"
            val scaleMb = maxOf(limitMb.coerceAtLeast(0), totalUsedMb, 1).toFloat()

            Box(modifier = Modifier.fillMaxWidth().bringIntoViewRequester(extraUi.storageBring)) {
            SettingAccordionCard(
                title = "缓存与空间",
                says = spaceSays,
                icon = {
                    SvgPathIcon(
                        pathData = "M4.5 6.5c0 1.5 3.4 2.8 7.5 2.8s7.5-1.3 7.5-2.8-3.4-2.8-7.5-2.8-7.5 1.3-7.5 2.8zm0 0v11c0 1.5 3.4 2.8 7.5 2.8s7.5-1.3 7.5-2.8v-11M4.5 12c0 1.5 3.4 2.8 7.5 2.8s7.5-1.3 7.5-2.8",
                        tint = palette.ink2,
                        size = DesignTokens.Layout.chipRadiusDp,
                    )
                },
                light = space.light,
                stateLabel = space.state,
                expanded = isExpanded("storage"),
                onToggle = { toggleCard("storage") },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = sizeText(usedBytes),
                            color = palette.inkBright,
                            fontSize = DesignTokens.TypeSize.lyricActive,
                            fontWeight = FontWeight(560),
                        )
                        Text(
                            text = if (limitMb > 0) "共 ${currentLimitLabel.removePrefix("上限 ")} 上限 · 已用 $pct%" else "不限大小，磁盘只剩 1 GB 时不再存新的",
                            color = palette.ink3,
                            fontSize = DesignTokens.TypeSize.caption,
                        )
                    }
                    SettingPickButton(
                        options = limitChoices.map { it.second },
                        selected = currentLimitLabel,
                        onSelect = { label ->
                            val picked = limitChoices.firstOrNull { it.second == label }?.first ?: 4096
                            val prevLimit = serverCacheLimitMb
                            serverCacheLimitMb = picked
                            extraUi.cacheNotice = null
                            extraUi.cacheNoticeIsError = false
                            pushCacheSetting(
                                limitMb = picked,
                                onSuccess = {
                                    if (picked > 0) {
                                        val latest = app?.serverConfig?.value ?: serverConfig
                                        onUpdateServerConfig(latest.copy(cacheLimitMb = picked))
                                    }
                                },
                                onFail = { err ->
                                    rollbackIfCurrent(serverCacheLimitMb, picked) {
                                        serverCacheLimitMb = prevLimit
                                        extraUi.cacheNoticeIsError = true
                                        extraUi.cacheNotice = err
                                    }
                                },
                            )
                        },
                        modifier = Modifier.width(DesignTokens.Layout.controlMainIconDp * 3 + DesignTokens.Layout.gutterDp),
                    )
                }
                Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DesignTokens.Layout.playerCoverRadiusDp)
                        .clip(RoundedCornerShape(DesignTokens.Layout.sheetHandleHeightDp))
                        .background(palette.lineSoft),
                ) {
                    val segs = listOf(
                        songsUsedMb to palette.stone,
                        transcodeMb to palette.ok,
                        coversMb to palette.teal,
                        thumbsMb to palette.peach,
                    )
                    segs.forEach { (mb, col) ->
                        val frac = (mb / scaleMb).coerceIn(0f, 1f)
                        if (frac > 0.005f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .weight(frac)
                                    .background(col),
                            )
                        }
                    }
                    val rest = (1f - (totalUsedMb / scaleMb).coerceIn(0f, 1f)).coerceAtLeast(0f)
                    if (rest > 0.005f) {
                        Spacer(Modifier.weight(rest))
                    }
                }
                Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                ) {
                    listOf(
                        Triple("线上听过的歌", "$songsUsedMb MB", palette.stone),
                        Triple("转码的文件", "$transcodeMb MB", palette.ok),
                        Triple("线上封面", "$coversMb MB", palette.teal),
                        Triple("曲库小封面", "$thumbsMb MB", palette.peach),
                    ).forEach { (name, sz, col) ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp)) {
                            Box(modifier = Modifier.size(DesignTokens.Layout.trackCoverRadiusDp).clip(RoundedCornerShape(DesignTokens.Layout.dockCapsulePaddingDp / 2)).background(col))
                            Text(name, color = palette.ink2, fontSize = DesignTokens.TypeSize.micro)
                            Text(sz, color = palette.ink3, fontSize = DesignTokens.TypeSize.micro)
                        }
                    }
                }
                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                Text(
                    text = "这几样共用一个上限，超了先删最久没用的，不分是哪一种；十分钟内刚用过的不删。数据库不算在内。",
                    color = palette.ink3,
                    fontSize = DesignTokens.TypeSize.micro,
                    lineHeight = DesignTokens.TypeSize.captionLineHeight,
                )
                SettingThinDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                        .background(palette.elevated.copy(alpha = 0.55f))
                        .border(DesignTokens.Glass.borderWidth, palette.line, RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                        .padding(DesignTokens.Layout.dockBottomMarginDp),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("数据目录", color = palette.inkBright, fontSize = DesignTokens.TypeSize.dockLabelLineHeight, fontWeight = FontWeight(520))
                        Text(
                            text = "在用",
                            color = palette.ok,
                            fontSize = DesignTokens.TypeSize.dockLabel,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                                .background(palette.ok.copy(alpha = 0.14f))
                                .padding(horizontal = DesignTokens.Layout.trackCoverRadiusDp, vertical = DesignTokens.Layout.dockCapsulePaddingDp / 2),
                        )
                    }
                    Text(storageDataDir, color = palette.ink2, fontSize = DesignTokens.TypeSize.micro, fontFamily = FontFamily.Monospace)
                    val diskUsedFrac = if (storageTotalBytes > 0L) {
                        ((storageTotalBytes - storageFreeBytes).coerceAtLeast(0L).toFloat() / storageTotalBytes.toFloat()).coerceIn(0.02f, 1f)
                    } else 0.32f
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(DesignTokens.Layout.dockCapsulePaddingDp)
                            .clip(CircleShape)
                            .background(palette.lineSoft),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(diskUsedFrac)
                                .clip(CircleShape)
                                .background(palette.ink2),
                        )
                    }
                    Text(
                        text = if (storageTotalBytes > 0L) {
                            "剩 ${formatDiskSize(storageFreeBytes)}，共 ${formatDiskSize(storageTotalBytes)}"
                        } else {
                            "演示环境（连接服务器后显示真实磁盘余量）"
                        },
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.micro,
                    )
                    Text("数据库和设置、线上听过的歌、转码的文件、线上封面、曲库小封面", color = palette.ink3, fontSize = DesignTokens.TypeSize.micro, lineHeight = DesignTokens.TypeSize.captionLineHeight)
                }
                Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                        .background(palette.elevated.copy(alpha = 0.45f))
                        .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp, vertical = DesignTokens.Layout.playerCoverRadiusDp),
                ) {
                    Text(
                        text = if (storageCacheDir.isNotBlank()) {
                            "已挂载独立缓存目录（$storageCacheDir），下方可按项选择存放在数据目录或缓存目录。"
                        } else {
                            "缓存现在和数据库放在一起。想放到别的盘：给容器挂一个目录到 /cache，重启后听过的歌、转码的文件就能选放哪。"
                        },
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption,
                        lineHeight = DesignTokens.TypeSize.bodyMediumLineHeight,
                    )
                }
                if (storageSongsCanCache || storageTranscodeCanCache) {
                    Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                    if (storageSongsCanCache) {
                        SettingSegmentedRow(
                            title = "听过的歌放哪",
                            subtitle = "换地方后，原来存的歌会删掉，再听到时重新存。",
                            options = listOf("数据目录", "缓存目录"),
                            selected = if (storageSongsPlace == "cache") "缓存目录" else "数据目录",
                            onSelect = { sel ->
                                val prev = storageSongsPlace
                                val next = if (sel == "缓存目录") "cache" else "data"
                                storageSongsPlace = next
                                extraUi.cacheNoticeIsError = false
                                if (AdminApiHelper.isLive(app)) {
                                    scope.launch {
                                        AdminApiHelper.requestJson(app, "PUT", "/api/storage/songs", JSONObject().put("place", next))
                                            .onSuccess {
                                                extraUi.cacheNoticeIsError = false
                                                extraUi.cacheNotice = "听过的歌已切换至$sel"
                                            }
                                            .onFailure { err ->
                                                rollbackIfCurrent(storageSongsPlace, next) {
                                                    storageSongsPlace = prev
                                                    extraUi.cacheNoticeIsError = true
                                                    extraUi.cacheNotice = err.message ?: "切换存放目录失败"
                                                }
                                            }
                                    }
                                }
                            },
                        )
                    }
                    if (storageTranscodeCanCache) {
                        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                        SettingSegmentedRow(
                            title = "转码的文件放哪",
                            subtitle = "换地方后，原来转好的会删掉，用到时再转。",
                            options = listOf("数据目录", "缓存目录"),
                            selected = if (storageTranscodePlace == "cache") "缓存目录" else "数据目录",
                            onSelect = { sel ->
                                val prev = storageTranscodePlace
                                val next = if (sel == "缓存目录") "cache" else "data"
                                storageTranscodePlace = next
                                extraUi.cacheNoticeIsError = false
                                if (AdminApiHelper.isLive(app)) {
                                    scope.launch {
                                        AdminApiHelper.requestJson(app, "PUT", "/api/storage/transcode", JSONObject().put("place", next))
                                            .onSuccess {
                                                extraUi.cacheNoticeIsError = false
                                                extraUi.cacheNotice = "转码文件已切换至$sel"
                                            }
                                            .onFailure { err ->
                                                rollbackIfCurrent(storageTranscodePlace, next) {
                                                    storageTranscodePlace = prev
                                                    extraUi.cacheNoticeIsError = true
                                                    extraUi.cacheNotice = err.message ?: "切换存放目录失败"
                                                }
                                            }
                                    }
                                }
                            },
                        )
                    }
                }
                SettingThinDivider()
                SettingStoragePartRow(
                    dotColor = palette.stone,
                    title = "线上听过的歌",
                    placeTag = if (storageSongsPlace == "cache") "缓存目录" else "数据目录",
                    path = if (storageSongsPlace == "cache" && storageCacheDir.isNotBlank()) "$storageCacheDir/songs" else "$storageDataDir/cache/songs",
                    summary = if (cacheSongsOn) "$cachedSongsCount 首 · $cachedSongsMb MB" else "不存",
                    description = "音箱放满 20 秒的线上歌整首存一份，下次直接从这里放。关掉会清掉已存的。",
                    trailingSwitch = cacheSongsOn to { on ->
                        val prev = cacheSongsOn
                        cacheSongsOn = on
                        extraUi.cacheNotice = null
                        extraUi.cacheNoticeIsError = false
                        pushCacheSetting(
                            on = on,
                            onFail = { err ->
                                rollbackIfCurrent(cacheSongsOn, on) {
                                    cacheSongsOn = prev
                                    extraUi.cacheNoticeIsError = true
                                    extraUi.cacheNotice = err
                                }
                            },
                        )
                    },
                    canClear = cacheSongsOn && cachedSongsCount > 0 && extraUi.clearingCacheKind == null,
                    confirming = extraUi.cacheClearSure == "songs",
                    onAskClear = { extraUi.cacheClearSure = "songs" },
                    onConfirmClear = {
                        extraUi.cacheClearSure = null
                        if (!AdminApiHelper.isLive(app)) {
                            cachedSongsCount = 0; cachedSongsMb = 0
                        } else if (extraUi.clearingCacheKind == null) {
                            extraUi.clearingCacheKind = "songs"
                            extraUi.cacheNotice = null
                            extraUi.cacheNoticeIsError = false
                            scope.launch {
                                AdminApiHelper.requestJson(app, "DELETE", "/api/cache")
                                    .onSuccess { applyCacheClear(it, "songs", "已清空线上听过的歌缓存") }
                                    .onFailure { err ->
                                        extraUi.cacheNoticeIsError = true
                                        extraUi.cacheNotice = err.message ?: "清空缓存失败"
                                    }
                                extraUi.clearingCacheKind = null
                            }
                        }
                    },
                    onCancelClear = { extraUi.cacheClearSure = null },
                )
                SettingStoragePartRow(
                    dotColor = palette.ok,
                    title = "转码的文件",
                    placeTag = if (storageTranscodePlace == "cache") "缓存目录" else "数据目录",
                    path = if (storageTranscodePlace == "cache" && storageCacheDir.isNotBlank()) "$storageCacheDir/mp3" else "$storageDataDir/cache/mp3",
                    summary = "$transcodeMb MB",
                    description = "无损歌转成的 MP3 / AAC，下次直接用；清掉只是要重新转。",
                    canClear = transcodeMb > 0 && extraUi.clearingCacheKind == null,
                    confirming = extraUi.cacheClearSure == "mp3",
                    onAskClear = { extraUi.cacheClearSure = "mp3" },
                    onConfirmClear = {
                        extraUi.cacheClearSure = null
                        if (!AdminApiHelper.isLive(app)) {
                            transcodeMb = 0
                        } else if (extraUi.clearingCacheKind == null) {
                            extraUi.clearingCacheKind = "mp3"
                            extraUi.cacheNotice = null
                            extraUi.cacheNoticeIsError = false
                            scope.launch {
                                AdminApiHelper.requestJson(app, "DELETE", "/api/storage/mp3")
                                    .onSuccess { applyCacheClear(it, "mp3", "已清空转码缓存") }
                                    .onFailure { err ->
                                        extraUi.cacheNoticeIsError = true
                                        extraUi.cacheNotice = err.message ?: "清空转码缓存失败"
                                    }
                                extraUi.clearingCacheKind = null
                            }
                        }
                    },
                    onCancelClear = { extraUi.cacheClearSure = null },
                )
                SettingStoragePartRow(
                    dotColor = palette.teal,
                    title = "线上封面",
                    placeTag = "数据目录",
                    path = "/data/cache/covers",
                    summary = "$coversMb MB",
                    description = "线上的歌、补全来的专辑封面图片，原图存一份，页面和音箱都从这里取。",
                    canClear = coversMb > 0 && extraUi.clearingCacheKind == null,
                    confirming = extraUi.cacheClearSure == "covers",
                    onAskClear = { extraUi.cacheClearSure = "covers" },
                    onConfirmClear = {
                        extraUi.cacheClearSure = null
                        if (!AdminApiHelper.isLive(app)) {
                            coversMb = 0
                        } else if (extraUi.clearingCacheKind == null) {
                            extraUi.clearingCacheKind = "covers"
                            extraUi.cacheNotice = null
                            extraUi.cacheNoticeIsError = false
                            scope.launch {
                                AdminApiHelper.requestJson(app, "DELETE", "/api/storage/covers")
                                    .onSuccess { applyCacheClear(it, "covers", "已清空线上封面缓存") }
                                    .onFailure { err ->
                                        extraUi.cacheNoticeIsError = true
                                        extraUi.cacheNotice = err.message ?: "清空线上封面缓存失败"
                                    }
                                extraUi.clearingCacheKind = null
                            }
                        }
                    },
                    onCancelClear = { extraUi.cacheClearSure = null },
                )
                SettingStoragePartRow(
                    dotColor = palette.peach,
                    title = "曲库小封面",
                    placeTag = "数据目录",
                    path = "/data/cache/thumbs",
                    summary = "$thumbsMb MB",
                    description = "曲库页列表用的缩小图，从歌曲文件里的封面做出来；清掉后翻到时再做。",
                    canClear = thumbsMb > 0 && extraUi.clearingCacheKind == null,
                    confirming = extraUi.cacheClearSure == "thumbs",
                    onAskClear = { extraUi.cacheClearSure = "thumbs" },
                    onConfirmClear = {
                        extraUi.cacheClearSure = null
                        if (!AdminApiHelper.isLive(app)) {
                            thumbsMb = 0
                        } else if (extraUi.clearingCacheKind == null) {
                            extraUi.clearingCacheKind = "thumbs"
                            extraUi.cacheNotice = null
                            extraUi.cacheNoticeIsError = false
                            scope.launch {
                                AdminApiHelper.requestJson(app, "DELETE", "/api/storage/thumbs")
                                    .onSuccess { applyCacheClear(it, "thumbs", "已清空曲库小封面缓存") }
                                    .onFailure { err ->
                                        extraUi.cacheNoticeIsError = true
                                        extraUi.cacheNotice = err.message ?: "清空曲库小封面缓存失败"
                                    }
                                extraUi.clearingCacheKind = null
                            }
                        }
                    },
                    onCancelClear = { extraUi.cacheClearSure = null },
                )
                SettingStoragePartRow(
                    dotColor = palette.ink3,
                    title = "数据库",
                    placeTag = "数据目录",
                    path = "/data/trackferry.db",
                    summary = "固定在数据目录",
                    description = "设置、播放记录、曲库目录、收藏和歌单都在这一个文件里。不是缓存，不算进上限，不能清。",
                    canClear = false,
                    confirming = false,
                    onAskClear = {},
                    onConfirmClear = {},
                    onCancelClear = {},
                )
                extraUi.storage?.let { storage ->
                    storage.optJSONObject("cache_dir")?.let { disk ->
                        val free = disk.optLong("free_bytes")
                        val total = disk.optLong("disk_bytes")
                        if (total > 0 && disk.has("free_bytes")) SettingKeyValueRow("缓存目录", "剩 ${sizeText(free)}，共 ${sizeText(total)}")
                    }
                    storage.optJSONObject("songs")?.let { songs ->
                        songs.optString("fallback").takeIf { it.isNotBlank() }?.let { Text(it, color = palette.bad) }
                        songs.optJSONObject("by")?.let { by ->
                            for (key in by.keys()) {
                                val stat = by.optJSONObject(key) ?: continue
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SourceBadgeIcon(source = key, size = DesignTokens.Layout.gutterDp)
                                    SettingKeyValueRow(SourceCatalog.sourceDisplayName(key), "${stat.optInt("songs")} 首 · ${sizeText(stat.optLong("bytes"))}")
                                }
                            }
                        }
                        songs.optJSONObject("last")?.let { last ->
                            val ok = last.optBoolean("ok")
                            Text("最近一次（${com.trackferry.nativeapp.core.agoText(last.optLong("at_ms"))}）" +
                                if (ok) "存下了《${last.optString("title")}》" else "《${last.optString("title")}》没存，${last.optString("reason")}",
                                color = if (ok) palette.ink2 else palette.bad, fontSize = DesignTokens.TypeSize.caption)
                        }
                    }
                    extraUi.acquireStatus?.takeIf { it.has("downloaded_files") }?.let { saved ->
                        SettingKeyValueRow("转存", "${saved.optInt("downloaded_files")} 首 · ${sizeText(saved.optLong("downloaded_bytes"))}")
                        PwaButton("去转存设置", small = true, onClick = { openCard("acquire") })
                    }
                }
                if (!extraUi.cacheNotice.isNullOrBlank()) {
                    Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                    Text(
                        text = extraUi.cacheNotice.orEmpty(),
                        color = if (extraUi.cacheNoticeIsError) palette.bad else palette.teal,
                        fontSize = DesignTokens.TypeSize.micro,
                    )
                }
            }
            }

                            },
                            SettingDeckTabSpec("logs", "运行日志") {
            SettingActionCard(
                title = "运行日志与诊断",
                says = "实时查看脱敏日志，一键导出诊断包（不含凭据与 Subsonic 地址）",
                icon = {
                    SvgPathIcon(
                        pathData = "M4 6h16M4 12h10M4 18h14",
                        tint = palette.ink2,
                        size = DesignTokens.Layout.chipRadiusDp,
                    )
                },
                actions = {
                    SubActionPill("查看日志", modifier = Modifier.weight(1f)) { logsSheetOpen = true }
                    SubActionPill(if (extraUi.packing) "打包中…" else "诊断包", enabled = !extraUi.packing, modifier = Modifier.weight(1f)) {
                        triggerDownloadDiagnostics()
                    }
                },
                footer = if (!diagToast.isNullOrBlank()) {
                    { Text(diagToast.orEmpty(), color = palette.ok, fontSize = DesignTokens.TypeSize.micro) }
                } else null,
            )

                            },
                            SettingDeckTabSpec("backup", "备份与恢复") {
            SettingActionCard(
                title = "配置备份与恢复",
                says = "自主选择导出范围（含可选凭据），跨机换路径恢复可预览差异与改写地址",
                icon = {
                    SvgPathIcon(
                        pathData = "M12 3v11m0 0-4-4m4 4 4-4M4 16v3a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-3",
                        tint = palette.ink2,
                        size = DesignTokens.Layout.chipRadiusDp,
                    )
                },
                actions = {
                    SubActionPill("备份与恢复", modifier = Modifier.weight(1f)) { backupSheetOpen = true }
                },
                footer = if (!backupToast.isNullOrBlank()) {
                    { Text(backupToast.orEmpty(), color = palette.teal, fontSize = DesignTokens.TypeSize.micro) }
                } else null,
            )

                            },
                        ),
                        selectedTabId = deckTabOf("ops_storage", "storage"),
                        onSelectTab = { setDeckTab("ops_storage", it) },
                    )
                }
            }
        }

        // ═════════════════════════════════════════════════════════════════════
        // 分组 6：关于（100% 照 Account.tsx About）
        // ═════════════════════════════════════════════════════════════════════
        if (showGroup("about")) {
        item {
            LiquidGlassSurface(
                shape = RoundedCornerShape(DesignTokens.Layout.chipRadiusDp),
                elevation = DesignTokens.Layout.hairlineDp * 0,
                fillOverride = settingCardFill(palette),
                blurRadius = DesignTokens.Layout.hairlineDp * 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = DesignTokens.Layout.space2xlDp),
            ) {
                Column(modifier = Modifier.padding(DesignTokens.Layout.gutterDp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(
                            painter = com.trackferry.nativeapp.core.rememberBrandMarkPainter(),
                            contentDescription = "TrackFerry",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(DesignTokens.Layout.aboutMarkDp),
                        )
                        Spacer(Modifier.width(DesignTokens.Layout.gutterDp))
                        Column(modifier = Modifier.weight(1f)) {
                            Image(
                                painter = painterResource(id = R.drawable.brand_wordmark),
                                contentDescription = "TrackFerry",
                                contentScale = ContentScale.Fit,
                                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(palette.inkBright),
                                modifier = Modifier.width(DesignTokens.Layout.aboutWordDp),
                            )
                            Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                            Text("小爱点歌，曲库优先", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                            Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    if (app != null) VersionUpdatesCard(app, canSettings, serverVersionText, onOpenLogs = { logsSheetOpen = true })
                    Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                    if (canSettings && !updateProxyOpen) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
                        ) {
                            Text(
                                text = if (updateProxySaved.isNotBlank()) "更新代理 $updateProxySaved" else "连不上 GitHub 时可以设置代理，只用于检查和下载更新",
                                color = palette.ink2,
                                fontSize = DesignTokens.TypeSize.caption,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text(
                                text = if (updateProxySaved.isNotBlank()) "修改" else "设置代理",
                                color = palette.ink,
                                fontSize = DesignTokens.TypeSize.caption,
                                textDecoration = TextDecoration.Underline,
                                modifier = Modifier
                                    .clickable {
                                        updateProxyDraft = updateProxySaved
                                        updateProxyMsg = null
                                        updateProxyOpen = true
                                    }
                                    .padding(vertical = DesignTokens.Layout.dockCapsulePaddingDp / 2),
                            )
                        }
                    } else if (canSettings) {
                        SubAddressField(
                            label = "更新代理（http、https 或 socks5）",
                            value = updateProxyDraft,
                            onValueChange = { updateProxyDraft = it },
                        )
                        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                        Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                            SubActionPill("保存并测试", accent = true) {
                                val nextProxy = updateProxyDraft.trim()
                                if (!AdminApiHelper.isLive(app)) {
                                    updateProxySaved = nextProxy
                                    updateProxyOpen = false
                                    updateProxyMsg = if (nextProxy.isNotBlank()) "已保存，经代理连得上 GitHub" else "已改为直接连接"
                                } else {
                                    scope.launch {
                                        AdminApiHelper.requestJson(app, "PUT", "/api/update/proxy", JSONObject().put("proxy", nextProxy))
                                            .onSuccess { obj ->
                                                updateProxySaved = nextProxy
                                                updateProxyOpen = false
                                                val err = obj.optString("error")
                                                extraUi.proxyFailed = err.isNotBlank()
                                                updateProxyMsg = when {
                                                    err.isNotBlank() -> "已保存，但$err"
                                                    nextProxy.isNotBlank() -> "已保存，经代理连得上 GitHub"
                                                    else -> "已改为直接连接"
                                                }
                                            }
                                            .onFailure { err ->
                                                extraUi.proxyFailed = true
                                                updateProxyMsg = err.message ?: "保存代理失败"
                                            }
                                    }
                                }
                            }
                            if (updateProxySaved.isNotBlank()) {
                                SubActionPill("不用代理") {
                                    if (!AdminApiHelper.isLive(app)) {
                                        updateProxySaved = ""
                                        updateProxyOpen = false
                                        updateProxyMsg = "已改为直接连接"
                                    } else {
                                        scope.launch {
                                            AdminApiHelper.requestJson(app, "PUT", "/api/update/proxy", JSONObject().put("proxy", ""))
                                                .onSuccess {
                                                    extraUi.proxyFailed = false
                                                    updateProxySaved = ""
                                                    updateProxyOpen = false
                                                    updateProxyMsg = "已改为直接连接"
                                                }
                                                .onFailure { err ->
                                                    extraUi.proxyFailed = true
                                                    updateProxyMsg = err.message ?: "清除代理失败"
                                                }
                                        }
                                    }
                                }
                            }
                            SubActionPill("取消") { updateProxyOpen = false }
                        }
                    }
                    if (!updateProxyMsg.isNullOrBlank()) {
                        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                        Text(updateProxyMsg.orEmpty(), color = if (extraUi.proxyFailed) palette.bad else palette.ok, fontSize = DesignTokens.TypeSize.micro)
                    }
                    if (canSettings && updatePackaged) {
                        Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                        SubToggleRow(
                            title = "抢先更新",
                            subtitle = if (updateEarly) {
                                "已打开：有新版本时这里会出现「更新到」按钮。\n" +
                                    "个别版本改的是安装包本身（比如端口、权限），那部分仍要等应用中心更新才生效，更新说明里会写明。"
                            } else {
                                "新版本一发布就能在这里装，装前自动备份，起不来会自动退回。"
                            },
                            checked = updateEarly,
                            onCheckedChange = { on ->
                                updateEarly = on
                                if (AdminApiHelper.isLive(app)) {
                                    scope.launch {
                                        AdminApiHelper.requestJson(app, "PUT", "/api/update/early", JSONObject().put("on", on))
                                            .onSuccess { res ->
                                                updateEarly = res.optBoolean("early", on)
                                                app?.nativeUpdates?.refresh()
                                            }
                                            .onFailure { updateEarly = !on }
                                    }
                                }
                            },
                        )
                    }
                    SettingThinDivider()

                    AboutDetails(serverVersionText, fundingData) { showPartnersPage = true }
                }
            }
        }

        }
    }

    // 吸顶悬浮液态玻璃分组胶囊坞（紧贴 < 更多 顶栏下方 52dp，下方卡片在背后自然流过）
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .offset { IntOffset(0, groupBarOffsetY) }
            .padding(horizontal = DesignTokens.Layout.gutterDp),
    ) {
        SettingsGroupFilterBar(
            tabs = groupTabs,
            overContent = topBarScrolled,
            selectedKey = selectedGroup,
            onSelect = { key ->
                val next = if (selectedGroup == key && key != "all") "all" else key
                setDeckTab("group", next)
                if (listState.firstVisibleItemIndex > 1 || listState.firstVisibleItemScrollOffset > 120) {
                    scope.launch { listState.scrollToPageItem(0) }
                }
            },
        )
    }

    // 顶部固定悬浮 `< 更多` 玻璃返回栏 + 滚动后渐显居中「设置」标题（点击回顶）
    SubPageFloatingTopBar(
        title = "设置",
        scrolled = topBarScrolled,
        onBack = onBack,
        onScrollTop = { scope.launch { listState.scrollToPageItem(0) } },
        modifier = Modifier.align(Alignment.TopCenter),
    )

    FloatingBackToTopButton(
        visible = showBackToTop,
        modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding()
            .padding(end = DesignTokens.Layout.gutterDp, top = DesignTokens.Layout.spaceMdDp),
        onClick = { scope.launch { listState.scrollToPageItem(0) } },
    )

    // 运行日志弹窗（1:1 对齐 OpsCards.tsx LogsSheet + ops.css）
    if (logsSheetOpen) {
        @Suppress("DEPRECATION")
        val clipboard = LocalClipboardManager.current
        var logTopicFilter by remember { mutableStateOf("全部主题") }
        var logCopyToast by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(diagToast) { if (diagToast != null) logCopyToast = diagToast }
        val filteredLogs = logEntries.filter { row ->
            (logLevelFilter.isBlank() || row.level == logLevelFilter) &&
                (logTopicFilter == "全部主题" || row.topic == logTopicFilter) &&
                (logQuery.isBlank() || row.message.contains(logQuery, ignoreCase = true))
        }
        Dialog(
            onDismissRequest = { logsSheetOpen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            GlassBottomSheet(
                visible = true,
                title = "运行日志",
                onDismiss = { logsSheetOpen = false },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockBottomMarginDp),
                ) {
                    // 1. 4 段式日志级别（.ops-levels）
                    SegmentedRow(
                        options = listOf("全部", "注意", "错误", "调试"),
                        selected = when (logLevelFilter) {
                            "warn" -> "注意"
                            "error" -> "错误"
                            "debug" -> "调试"
                            else -> "全部"
                        },
                        onSelect = { sel ->
                            logLevelFilter = when (sel) {
                                "注意" -> "warn"
                                "错误" -> "error"
                                "调试" -> "debug"
                                else -> ""
                            }
                        },
                    )
                    // 2. 并排两列筛选（.ops-filter-row：左 Pick 按主题筛选 + 右搜索框）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val dynamicTopics = listOf("全部主题") + logTopics
                        SettingPickButton(
                            options = dynamicTopics,
                            selected = if (logTopicFilter in dynamicTopics) logTopicFilter else "全部主题",
                            onSelect = { logTopicFilter = it },
                            modifier = Modifier.weight(0.9f),
                        )
                        Box(
                            modifier = Modifier
                                .weight(1.1f)
                                .height(DesignTokens.Layout.chipHeightDp)
                                .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                                .background(palette.elevated.copy(alpha = 0.72f))
                                .border(DesignTokens.Glass.borderWidth, palette.line, RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                                .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (logQuery.isEmpty()) {
                                Text("筛选关键字…", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                            }
                            BasicTextField(
                                value = logQuery,
                                onValueChange = { logQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = palette.ink, fontSize = DesignTokens.TypeSize.caption),
                                cursorBrush = SolidColor(palette.stone),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    LaunchedEffect(logsSheetOpen, logPaused, app) {
                        if (!logsSheetOpen || logPaused || !AdminApiHelper.isLive(app)) return@LaunchedEffect
                        AdminApiHelper.streamSse(app, "/api/logs/stream") { _, data ->
                            runCatching {
                                val rowObj = JSONObject(data)
                                val item = parseLogRow(rowObj, (logEntries.firstOrNull()?.seq ?: 0) + 1)
                                if (logEntries.none { it.seq == item.seq && it.time == item.time && it.message == item.message }) {
                                    logEntries.add(0, item)
                                    if (logEntries.size > 300) logEntries.removeAt(logEntries.lastIndex)
                                }
                            }
                        }
                    }
                    // 3. 操作行（.ops-action-row：左暂停/刷新，右推到底下载诊断包）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SubActionPill(if (logPaused) "恢复跟随" else "暂停刷新") { logPaused = !logPaused }
                        SubActionPill("刷新") {
                            if (AdminApiHelper.isLive(app)) {
                                scope.launch {
                                    AdminApiHelper.requestJson(app, "GET", "/api/logs?limit=250")
                                        .onSuccess {
                                            parseServerLogs(it)
                                            logCopyToast = "已刷新最新日志"
                                        }
                                        .onFailure { err -> logCopyToast = err.message ?: "刷新日志失败" }
                                }
                            } else {
                                logCopyToast = "演示模式暂无新增服务器日志"
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        SubActionPill(if (extraUi.packing) "打包中…" else "下载诊断包", enabled = !extraUi.packing) {
                            triggerDownloadDiagnostics()
                        }
                    }
                    // 4. 等宽三列日志列表（.ops-log-box）
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                            .background(palette.elevated.copy(alpha = 0.65f))
                            .border(DesignTokens.Glass.borderWidth, palette.lineSoft, RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp)),
                    ) {
                        if (filteredLogs.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = DesignTokens.Layout.controlMainIconDp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("暂无符合条件的日志记录", color = palette.ink3, fontSize = DesignTokens.TypeSize.caption)
                            }
                        } else {
                            filteredLogs.forEachIndexed { idx, row ->
                                val attrsOpen = expandedLogSeq == row.seq && row.attrs.isNotEmpty()
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (row.attrs.isNotEmpty()) {
                                                expandedLogSeq = if (attrsOpen) null else row.seq
                                            }
                                            val extra = if (row.attrs.isNotEmpty()) " " + row.attrs.entries.joinToString(" ") { "${it.key}=${it.value}" } else ""
                                            clipboard.setText(AnnotatedString("${row.time} [${row.level}] ${row.message}$extra"))
                                            logCopyToast = if (row.attrs.isNotEmpty()) "已复制日志（点击可展开/收起字段）" else "已复制该条日志"
                                        }
                                        .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp, vertical = DesignTokens.Layout.trackCoverRadiusDp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        Text(
                                            text = row.time,
                                            color = palette.ink3,
                                            fontSize = DesignTokens.TypeSize.micro,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.width(DesignTokens.Layout.nowBarHeightDp),
                                        )
                                        Text(
                                            text = row.level.uppercase(),
                                            color = when (row.level) {
                                                "error" -> palette.bad
                                                "warn" -> palette.stone
                                                "debug" -> palette.ink3
                                                else -> palette.ink2
                                            },
                                            fontSize = DesignTokens.TypeSize.dockLabel,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.width(DesignTokens.Layout.nowBarCoverSizeDp),
                                        )
                                        Text(
                                            text = if (row.attrs.isNotEmpty()) "${row.message} [${row.attrs.size}]" else row.message,
                                            color = palette.ink,
                                            fontSize = DesignTokens.TypeSize.micro,
                                            lineHeight = DesignTokens.TypeSize.captionLineHeight,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (attrsOpen) {
                                        Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                                        Text(
                                            text = row.attrs.entries.joinToString("\n") { "${it.key}: ${it.value}" },
                                            color = palette.ink3,
                                            fontSize = DesignTokens.TypeSize.dockLabel,
                                            lineHeight = DesignTokens.TypeSize.microLineHeight,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.padding(start = DesignTokens.Layout.playerCoverDp),
                                        )
                                    }
                                }
                                if (idx < filteredLogs.take(20).lastIndex) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(DesignTokens.Glass.borderWidth)
                                            .background(palette.lineSoft),
                                    )
                                }
                            }
                        }
                    }
                    if (!logCopyToast.isNullOrBlank()) {
                        Text(logCopyToast.orEmpty(), color = palette.ok, fontSize = DesignTokens.TypeSize.micro)
                    }
                    Text(
                        text = "点击任意一行可复制；日志和诊断包均自动剔除密码、令牌、Cookie、取流令牌及 Subsonic 地址与账号。",
                        color = palette.ink3,
                        fontSize = DesignTokens.TypeSize.caption,
                        lineHeight = DesignTokens.TypeSize.captionLineHeight,
                    )
                }
            }
        }
    }

    // 配置备份与恢复弹窗（1:1 对齐 OpsCards.tsx BackupSheet + ops.css）
    if (backupSheetOpen) ConfigTransfer(app, { backupSheetOpen = false }) { message ->
        backupToast = message
        // 备份里带的几项都重读，免得拿旧值整份写回去
        scope.launch {
            launch { refreshLibraryCardState() }
            launch { readPlaying() }
            launch { readAcquire() }
            launch { readSubsonic() }
            launch { readStorage() }
            launch { readQualitySpeakers() }
            launch { readNonMusicWords() }
        }
    }

    // 转存任务队列与单首详情弹窗（复用共享 AcquireQueueDialog，位于顶层 Dialog 绝不与底部播放条/Dock 冲突）
    if (showAcquireQueueDialog) {
        AcquireQueueDialog(
            tasks = acquireTasks.toList(),
            selectedTaskId = selectedAcquireTaskId,
            busy = acquireQueueBusy,
            message = acquireQueueMsg,
            onSelectTask = {
                acquireQueueMsg = null
                selectedAcquireTaskId = it
            },
            onRetry = { taskId, closeDetail ->
                retryAcquireTasks(taskId = taskId, closeDetailOnSuccess = closeDetail)
            },
            onClearFinished = ::clearFinishedAcquireTasks,
            onRefresh = {
                refreshAcquireOverview { err ->
                    acquireQueueMsg = err ?: "已刷新转存队列"
                }
            },
            onDismiss = {
                showAcquireQueueDialog = false
                selectedAcquireTaskId = null
            },
        )
    }

    // 「同路人」全屏页丝滑水平推入/弹出覆层（保留设置页滚动位置不回顶）
    AnimatedVisibility(
        visible = showPartnersPage,
        enter = slideInHorizontally(
            animationSpec = spring(dampingRatio = 0.88f, stiffness = 420f),
            initialOffsetX = { (it * 0.28f).toInt() },
        ) + fadeIn(tween(220, easing = FastOutSlowInEasing)),
        exit = slideOutHorizontally(
            animationSpec = tween(210, easing = FastOutSlowInEasing),
            targetOffsetX = { (it * 0.30f).toInt() },
        ) + fadeOut(tween(170)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.bg),
        ) {
            PartnersFullScreen(
                funding = fundingData,
                onBack = { showPartnersPage = false },
            )
        }
    }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// 设置页私有辅助组件（严格对齐 settings.css 与 Setting.tsx）
// ═════════════════════════════════════════════════════════════════════════════

/** 设置页卡片底色：接近「更多」页卡片（palette.panel）的深色/浅色半透明底，避免在浅透水面背景上显得偏浅。 */
private fun settingCardFill(palette: com.trackferry.nativeapp.design.TrackFerryPalette): Color =
    palette.panel.copy(alpha = if (palette.isDark) 0.78f else 0.72f)

@Composable
private fun SettingGroupHeader(title: String) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = DesignTokens.Layout.spaceSmDp,
                top = DesignTokens.Layout.space2xlDp,
                bottom = DesignTokens.Layout.space2xsDp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = palette.ink3,
            fontSize = DesignTokens.TypeSize.folderSmall,
            lineHeight = DesignTokens.TypeSize.folderSmall,
            fontWeight = FontWeight(540),
            letterSpacing = DesignTokens.TypeSize.folderSmall * 0.1f,
        )
    }
}

@Composable
internal fun SettingNotesIcon(tint: Color) {
    SvgPathIcon(
        pathData = "M9 18V6l10-2v12M6.5 18a2.5 2.5 0 1 0 0 .01M16.5 16a2.5 2.5 0 1 0 0 .01",
        tint = tint,
        size = DesignTokens.Layout.chipRadiusDp,
    )
}

private val LocalSettingEmbedded = compositionLocalOf { false }

private data class SettingGroupTabSpec(
    val key: String,
    val label: String,
    val alert: SettingLight? = null,
)

private data class SettingDeckTabSpec(
    val id: String,
    val label: String,
    val light: SettingLight? = null,
    val content: @Composable () -> Unit,
)

/** 顶部分组悬浮液态玻璃胶囊坞（1:1 复刻 PWA .st-group-dock + .st-group-indicator 弹性修长椭圆柔光透镜） */
@Composable
private fun SettingsGroupFilterBar(
    tabs: List<SettingGroupTabSpec>,
    overContent: Boolean,
    selectedKey: String,
    onSelect: (String) -> Unit,
) {
    val palette = LocalPalette.current
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val tabBounds = remember { mutableStateMapOf<String, Pair<Float, Float>>() }
    var viewportWidthPx by remember { mutableFloatStateOf(0f) }

    val activeBounds = tabBounds[selectedKey]
    val indicatorLeftPx by animateFloatAsState(
        targetValue = activeBounds?.first ?: 0f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "GroupIndicatorLeft",
    )
    val indicatorWidthPx by animateFloatAsState(
        targetValue = activeBounds?.second ?: 0f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "GroupIndicatorWidth",
    )

    LaunchedEffect(selectedKey, activeBounds, viewportWidthPx) {
        val bounds = activeBounds ?: return@LaunchedEffect
        if (viewportWidthPx <= 0f) return@LaunchedEffect
        val targetScroll = (bounds.first + bounds.second / 2f - viewportWidthPx / 2f)
            .toInt()
            .coerceIn(0, scrollState.maxValue)
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) scrollState.animateScrollTo(targetScroll)
        else scrollState.scrollTo(targetScroll)
    }

    val pillShape = RoundedCornerShape(DesignTokens.Layout.folderPanelRadiusDp)
    val dockShape = RoundedCornerShape(DesignTokens.Layout.nowBarRadiusDp)

    // 页面里没有实时模糊：卡片滚到背后时换成实底，字才不会叠在一起；没滚动时仍是通透的玻璃
    val fill by animateColorAsState(if (overContent) floatingFill() else palette.glassFill, tween(200), label = "GroupBarFill")
    LiquidGlassSurface(
        shape = dockShape,
        elevation = DesignTokens.Layout.spaceXsDp,
        fillOverride = fill,
        blurRadius = DesignTokens.Layout.spaceXlDp,
        modifier = Modifier
            .fillMaxWidth()
            .height(DesignTokens.Layout.folderTouchDp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { viewportWidthPx = it.size.width.toFloat() }
                .padding(DesignTokens.Layout.spaceXsDp)
                .horizontalScroll(scrollState),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(contentAlignment = Alignment.CenterStart) {
                if (indicatorWidthPx > 1f) {
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(indicatorLeftPx.toInt(), 0) }
                            .width(with(density) { indicatorWidthPx.toDp() })
                            .height(DesignTokens.Layout.folderGlyphLargeDp)
                            .clip(pillShape)
                            .background(palette.lensRest),
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.space2xsDp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    tabs.forEach { tab ->
                        val selected = selectedKey == tab.key
                        val pillText by animateColorAsState(
                            targetValue = if (selected) palette.stone else palette.ink2,
                            animationSpec = tween(200),
                            label = "GroupPillText",
                        )
                        val dotColor = when (tab.alert) {
                            SettingLight.Bad -> palette.bad
                            SettingLight.Warn -> palette.stone
                            else -> null
                        }
                        Row(
                            modifier = Modifier
                                .onGloballyPositioned { coords ->
                                    tabBounds[tab.key] = coords.positionInParent().x to coords.size.width.toFloat()
                                }
                                .height(DesignTokens.Layout.folderGlyphLargeDp)
                                .clip(pillShape)
                                .clickable { onSelect(tab.key) }
                                .padding(horizontal = DesignTokens.Layout.space3xlDp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.spaceSmDp),
                        ) {
                            Text(
                                text = tab.label,
                                color = pillText,
                                fontSize = DesignTokens.TypeSize.folderBody,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                            )
                            if (dotColor != null) {
                                Box(
                                    modifier = Modifier
                                        .size(DesignTokens.Layout.spaceSmDp)
                                        .clip(CircleShape)
                                        .background(dotColor),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 合并相似设置项的多页签主卡（1:1 对齐 Web SettingDeck：舒展外卡 + 唯一旋转箭头 + 柔光玻璃切签 + 淡入切换） */
@Composable
private fun SettingDeckCard(
    title: String,
    says: String,
    icon: @Composable () -> Unit,
    expanded: Boolean,
    onToggle: () -> Unit,
    light: SettingLight? = null,
    stateLabel: String? = null,
    tabs: List<SettingDeckTabSpec>,
    selectedTabId: String,
    onSelectTab: (String) -> Unit,
) {
    val palette = LocalPalette.current
    val effectiveId = if (tabs.any { it.id == selectedTabId }) selectedTabId else (tabs.firstOrNull()?.id ?: "")

    SettingAccordionCard(
        title = title,
        says = says,
        icon = icon,
        expanded = expanded,
        onToggle = onToggle,
        light = light,
        stateLabel = stateLabel,
    ) {
        if (tabs.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                    .background(palette.ink.copy(alpha = 0.06f))
                    .border(DesignTokens.Glass.borderWidth, palette.lineSoft, RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                    .horizontalScroll(rememberScrollState())
                    .padding(DesignTokens.Layout.dockCapsulePaddingDp),
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { tab ->
                    val on = tab.id == effectiveId
                    val bg by animateColorAsState(
                        targetValue = if (on) palette.ink.copy(alpha = 0.14f) else Color.Transparent,
                        animationSpec = tween(220),
                        label = "DeckTabBg",
                    )
                    val fg by animateColorAsState(
                        targetValue = if (on) palette.inkBright else palette.ink2,
                        animationSpec = tween(220),
                        label = "DeckTabFg",
                    )
                    val dotColor = when (tab.light) {
                        SettingLight.Ok -> palette.ok
                        SettingLight.Warn -> palette.stone
                        SettingLight.Bad -> palette.bad
                        else -> null
                    }
                    Row(
                        modifier = Modifier
                            .heightIn(min = DesignTokens.Layout.chipHeightDp)
                            .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                            .background(bg)
                            .then(
                                if (on) {
                                    Modifier.border(
                                        DesignTokens.Glass.borderWidth,
                                        palette.ink.copy(alpha = 0.14f),
                                        RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp),
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .clickable { onSelectTab(tab.id) }
                            .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.sheetHandleHeightDp),
                    ) {
                        Text(
                            text = tab.label,
                            color = fg,
                            fontSize = DesignTokens.TypeSize.caption,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                        if (dotColor != null) {
                            Box(
                                modifier = Modifier
                                    .size(DesignTokens.Layout.sheetHandleHeightDp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
        }
        Crossfade(
            targetState = effectiveId,
            animationSpec = tween(200),
            label = "SettingDeckPane",
        ) { targetId ->
            val currentTab = tabs.firstOrNull { it.id == targetId }
            CompositionLocalProvider(LocalSettingEmbedded provides true) {
                currentTab?.content?.invoke()
            }
        }
    }
}

/** 悬浮液态玻璃回到顶部圆钮（1:1 对齐 Web BackToTop） */
@Composable
private fun FloatingBackToTopButton(
    visible: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)) + expandVertically(expandFrom = Alignment.Bottom),
        exit = fadeOut(tween(150)) + shrinkVertically(shrinkTowards = Alignment.Bottom),
        modifier = modifier,
    ) {
        LiquidGlassSurface(
            shape = CircleShape,
            elevation = DesignTokens.Layout.dockCapsulePaddingDp,
            blurRadius = DesignTokens.Layout.dockBottomMarginDp,
            modifier = Modifier
                .size(DesignTokens.Layout.nowBarCoverSizeDp)
                .clip(CircleShape)
                .clickable(onClick = onClick),
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                SvgPathIcon(
                    pathData = "M12 19V5M6.5 10.5 12 5l5.5 5.5",
                    tint = palette.inkBright,
                    size = DesignTokens.Layout.controlSecondaryIconDp,
                )
            }
        }
    }
}

@Composable
internal fun SettingAccordionCard(
    title: String,
    says: String,
    icon: @Composable () -> Unit,
    expanded: Boolean,
    onToggle: () -> Unit,
    light: SettingLight? = null,
    stateLabel: String? = null,
    content: @Composable () -> Unit,
) {
    val palette = LocalPalette.current
    val embedded = LocalSettingEmbedded.current
    val chevronAngle by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "SettingChevron",
    )
    val lightColor = when (light) {
        SettingLight.Ok -> palette.ok
        SettingLight.Warn -> palette.stone
        SettingLight.Bad -> palette.bad
        SettingLight.Off -> palette.ink3
        null -> Color.Transparent
    }

    if (embedded) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(DesignTokens.Layout.controlSecondaryIconDp)
                                .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                                .background(palette.ink.copy(alpha = 0.08f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            icon()
                        }
                        Text(
                            text = title,
                            color = palette.inkBright,
                            fontSize = DesignTokens.TypeSize.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (light != null || !stateLabel.isNullOrBlank()) {
                        Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (light != null) {
                                Box(
                                    modifier = Modifier
                                        .size(DesignTokens.Layout.sheetHandleHeightDp)
                                        .clip(CircleShape)
                                        .background(lightColor),
                                )
                                if (!stateLabel.isNullOrBlank()) Spacer(Modifier.width(DesignTokens.Layout.sheetHandleHeightDp))
                            }
                            if (!stateLabel.isNullOrBlank()) {
                                Text(
                                    text = stateLabel,
                                    color = if (light == SettingLight.Bad) palette.bad else palette.ink2,
                                    fontSize = DesignTokens.TypeSize.caption,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (says.isNotBlank()) {
                    Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                    Text(
                        text = says,
                        color = palette.ink2,
                        fontSize = DesignTokens.TypeSize.caption,
                        lineHeight = DesignTokens.TypeSize.bodyMediumLineHeight,
                    )
                }
            }
            Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
            SettingThinDivider()
            Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
            content()
        }
        return
    }

    LiquidGlassSurface(
        shape = RoundedCornerShape(DesignTokens.Layout.chipRadiusDp),
        elevation = DesignTokens.Layout.hairlineDp * 0,
        fillOverride = settingCardFill(palette),
        blurRadius = DesignTokens.Layout.hairlineDp * 0,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = DesignTokens.Layout.trackRowMinHeightDp + DesignTokens.Layout.space2xsDp)
                    .clickable(onClick = onToggle)
                    .padding(horizontal = DesignTokens.Layout.space3xlDp, vertical = DesignTokens.Layout.spaceXlDp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(DesignTokens.Layout.nowBarCoverSizeDp)
                        .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                        .background(palette.elevated.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center,
                ) {
                    icon()
                }
                Spacer(Modifier.width(DesignTokens.Layout.dockBottomMarginDp))
                Column(modifier = Modifier.weight(1f)) {
                    // 对齐 Setting.tsx:51 与真实截图：标题与状态圆点/状态字在同一行，says 占满整宽
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = title,
                            color = palette.inkBright,
                            fontSize = DesignTokens.TypeSize.pickTitle,
                            lineHeight = DesignTokens.TypeSize.pickTitleLineHeight,
                            fontWeight = FontWeight(580),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (light != null || !stateLabel.isNullOrBlank()) {
                            Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (light != null) {
                                    Box(
                                        modifier = Modifier
                                            .size(DesignTokens.Layout.trackCoverRadiusDp)
                                            .clip(CircleShape)
                                            .background(lightColor),
                                    )
                                    if (!stateLabel.isNullOrBlank()) Spacer(Modifier.width(DesignTokens.Layout.sheetHandleHeightDp))
                                }
                                if (!stateLabel.isNullOrBlank()) {
                                    Text(
                                        text = stateLabel,
                                        color = if (light == SettingLight.Bad) palette.bad else palette.ink2,
                                        fontSize = DesignTokens.TypeSize.folderSmall,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    if (says.isNotBlank()) {
                        Spacer(Modifier.height(DesignTokens.Layout.folderBarDp))
                        Text(
                            text = says,
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.caption,
                            lineHeight = DesignTokens.TypeSize.captionLineHeight,
                            maxLines = if (expanded) Int.MAX_VALUE else 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(DesignTokens.Layout.playerCoverRadiusDp))
                TfVectorIcon(
                    icon = TfIcon.ChevronDown,
                    tint = palette.ink3,
                    size = DesignTokens.Layout.folderGlyphSmallDp,
                    modifier = Modifier.rotate(chevronAngle),
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f)) + fadeIn(tween(180)),
                exit = shrinkVertically(animationSpec = spring(dampingRatio = 0.90f, stiffness = 480f)) + fadeOut(tween(140)),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .height(0.5.dp)
                            .background(palette.lineSoft),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

/** 开关卡片（对齐 Setting.tsx 的 toggle 属性：右侧直接放 Switch，开启后点击头部可展开正文） */
@Composable
internal fun SettingSwitchedCard(
    title: String,
    says: String,
    icon: @Composable () -> Unit,
    light: SettingLight?,
    stateLabel: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    showSwitch: Boolean = true,
    canExpand: Boolean = checked,
    content: @Composable () -> Unit,
) {
    val palette = LocalPalette.current
    val embedded = LocalSettingEmbedded.current
    val lightColor = when (light) {
        SettingLight.Ok -> palette.ok
        SettingLight.Warn -> palette.stone
        SettingLight.Bad -> palette.bad
        SettingLight.Off -> palette.ink3
        null -> Color.Transparent
    }

    val chevronAngle by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "SwitchedSettingChevron",
    )

    if (embedded) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(DesignTokens.Layout.controlSecondaryIconDp)
                                .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                                .background(palette.ink.copy(alpha = 0.08f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            icon()
                        }
                        Text(
                            text = title,
                            color = palette.inkBright,
                            fontSize = DesignTokens.TypeSize.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (light != null || !stateLabel.isNullOrBlank()) {
                            if (light != null) {
                                Box(
                                    modifier = Modifier
                                        .size(DesignTokens.Layout.sheetHandleHeightDp)
                                        .clip(CircleShape)
                                        .background(lightColor),
                                )
                            }
                            if (!stateLabel.isNullOrBlank()) {
                                Text(
                                    text = stateLabel,
                                    color = if (light == SettingLight.Bad) palette.bad else palette.ink2,
                                    fontSize = DesignTokens.TypeSize.caption,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (says.isNotBlank()) {
                        Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                        Text(
                            text = says,
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.caption,
                            lineHeight = DesignTokens.TypeSize.bodyMediumLineHeight,
                        )
                    }
                }
                if (showSwitch) {
                    Spacer(Modifier.width(DesignTokens.Layout.playerCoverRadiusDp))
                    TfSwitch(checked = checked, onCheckedChange = onCheckedChange)
                }
            }
            if (canExpand) {
                Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                SettingThinDivider()
                Spacer(Modifier.height(DesignTokens.Layout.dockBottomMarginDp))
                content()
            }
        }
        return
    }
    LiquidGlassSurface(
        shape = RoundedCornerShape(DesignTokens.Layout.chipRadiusDp),
        elevation = DesignTokens.Layout.hairlineDp * 0,
        fillOverride = settingCardFill(palette),
        blurRadius = DesignTokens.Layout.hairlineDp * 0,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = DesignTokens.Layout.trackRowMinHeightDp + DesignTokens.Layout.space2xsDp)
                    .clickable(enabled = canExpand, onClick = onToggleExpand)
                    .padding(horizontal = DesignTokens.Layout.space3xlDp, vertical = DesignTokens.Layout.spaceXlDp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(DesignTokens.Layout.nowBarCoverSizeDp)
                        .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                        .background(palette.elevated.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center,
                ) {
                    icon()
                }
                Spacer(Modifier.width(DesignTokens.Layout.dockBottomMarginDp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = title,
                            color = palette.inkBright,
                            fontSize = DesignTokens.TypeSize.pickTitle,
                            lineHeight = DesignTokens.TypeSize.pickTitleLineHeight,
                            fontWeight = FontWeight(580),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (light != null || !stateLabel.isNullOrBlank()) {
                            Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                            if (light != null) {
                                Box(
                                    modifier = Modifier
                                        .size(DesignTokens.Layout.trackCoverRadiusDp)
                                        .clip(CircleShape)
                                        .background(lightColor),
                                )
                                if (!stateLabel.isNullOrBlank()) Spacer(Modifier.width(DesignTokens.Layout.sheetHandleHeightDp))
                            }
                            if (!stateLabel.isNullOrBlank()) {
                                Text(
                                    text = stateLabel,
                                    color = if (light == SettingLight.Bad) palette.bad else palette.ink2,
                                    fontSize = DesignTokens.TypeSize.folderSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (says.isNotBlank()) {
                        Spacer(Modifier.height(DesignTokens.Layout.folderBarDp))
                        // 对齐 settings.css:68：开关卡片收起时说明不截断，让用户完整看到原因
                        Text(
                            text = says,
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.caption,
                            lineHeight = DesignTokens.TypeSize.captionLineHeight,
                        )
                    }
                }
                if (showSwitch) {
                    Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                    TfSwitch(
                        checked = checked,
                        onCheckedChange = onCheckedChange,
                    )
                }
                if (canExpand) {
                    Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                    TfVectorIcon(
                        icon = TfIcon.ChevronDown,
                        tint = palette.ink3,
                        size = DesignTokens.Layout.folderGlyphSmallDp,
                        modifier = Modifier.rotate(chevronAngle),
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f)) + fadeIn(tween(180)),
                exit = shrinkVertically(animationSpec = spring(dampingRatio = 0.90f, stiffness = 480f)) + fadeOut(tween(140)),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .height(0.5.dp)
                            .background(palette.lineSoft),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

/** 某一行没存上时的说明，紧跟在那一行下面。 */
@Composable
private fun SettingRowError(text: String?) {
    if (text.isNullOrBlank()) return
    Text(
        text,
        color = LocalPalette.current.bad,
        fontSize = DesignTokens.TypeSize.micro,
        modifier = Modifier.padding(top = DesignTokens.Layout.dockCapsulePaddingDp),
    )
}

/** 还没读到服务器上的设置：正在读时留空，同网页；读不到时说明原因并给「重试」。 */
@Composable
internal fun SettingUnread(error: String?, onRetry: () -> Unit) {
    if (error.isNullOrBlank()) return
    Column {
        SettingRowError(error)
        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
        SubActionPill("重试", onClick = onRetry)
    }
}

@Composable
private fun LibraryServerSettingCard(
    name: String,
    report: SettingReport,
    view: LibraryServerView?,
    facts: LibraryFacts?,
    details: JSONObject?,
    probe: JSONObject?,
    interval: String,
    changeInterval: (String) -> Unit,
    defaultPort: Int,
    supportsApiKey: Boolean,
    tokenHint: String,
    keyHint: String?,
    linked: Boolean,
    serving: Boolean,
    formOpen: Boolean,
    url: String,
    user: String,
    secret: String,
    byKey: Boolean,
    confirmUnlink: Boolean,
    unlinking: Boolean = false,
    connecting: Boolean = false,
    canConnect: Boolean = true,
    notice: String?,
    noticeIsError: Boolean = false,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onUrlChange: (String) -> Unit,
    onUserChange: (String) -> Unit,
    onSecretChange: (String) -> Unit,
    onByKeyChange: (Boolean) -> Unit,
    onToggleServing: (Boolean) -> Unit,
    onConnect: () -> Unit,
    onCancelForm: () -> Unit,
    onEditUser: () -> Unit,
    onAskUnlink: () -> Unit,
    onConfirmUnlink: () -> Unit,
    onCancelUnlink: () -> Unit,
    onSync: () -> Unit,
) {
    val palette = LocalPalette.current
    val saysText = when {
        formOpen && !linked -> "填 $name 的地址和账号，连上就用它当曲库"
        linked -> "${view?.serverName.orEmpty().ifBlank { name }} · ${user.ifBlank { "默认用户" }}${if (view?.byKey == true) " · API 密钥" else ""}${if (!serving) "。关着时曲库不从这里读，再打开不用重新登录" else ""}"
        else -> "打开后它的歌、封面、歌词、收藏和歌单都进曲库；可以和别的曲库一起开"
    }
    SettingSwitchedCard(
        title = name,
        says = saysText,
        icon = {
            val srvDrawable = when (name.lowercase()) {
                "navidrome" -> R.drawable.srv_navidrome
                "jellyfin" -> R.drawable.srv_jellyfin
                "emby" -> R.drawable.srv_emby
                "airsonic" -> R.drawable.srv_airsonic
                "funkwhale" -> R.drawable.srv_funkwhale
                "gonic" -> R.drawable.srv_gonic
                else -> R.drawable.srv_subsonic
            }
            Image(
                painter = painterResource(id = srvDrawable),
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(DesignTokens.Layout.nowBarCoverSizeDp)
                    .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp)),
            )
        },
        light = report.light,
        stateLabel = report.state,
        checked = serving || formOpen,
        onCheckedChange = onToggleServing,
        expanded = expanded,
        canExpand = serving || formOpen || linked,
        onToggleExpand = onToggleExpand,
    ) {
        if (formOpen) {
            val app = LocalContext.current.applicationContext as? TrackFerryApp
            val host = runCatching { java.net.URI(app?.activeBaseUrl().orEmpty()).host }.getOrNull()
            SubAddressField(label = "地址", value = url, onValueChange = { if (!connecting) onUrlChange(it) })
            if (host != null && url != "http://$host:$defaultPort") {
                Text("也装在这台 NAS 上？", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
                PwaButton("$name :$defaultPort", small = true, enabled = !connecting, onClick = { onUrlChange("http://$host:$defaultPort") })
            }
            Text("$name 网页的地址，带端口（默认 $defaultPort）；反向代理有子路径的，子路径也写上", color = palette.ink3, fontSize = 11.5.sp)
            if (supportsApiKey) {
                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                SegmentedRow(
                    options = listOf("账号密码", "API 密钥"),
                    selected = if (byKey) "API 密钥" else "账号密码",
                    onSelect = { onByKeyChange(it == "API 密钥") },
                )
            }
            Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
            SubAddressField(label = if (byKey) "用户名（可不填）" else "用户名", value = user, onValueChange = onUserChange)
            Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
            var reveal by remember(byKey) { mutableStateOf(false) }
            val secretLabel = if (byKey) "API 密钥" else "密码"
            if (reveal) SubAddressField(secretLabel, secret) { if (!connecting) onSecretChange(it) }
            else SubPasswordField(secretLabel, secret, !connecting, onSecretChange)
            PwaButton((if (reveal) "隐藏" else "显示") + secretLabel, small = true, onClick = { reveal = !reveal })
            if (connecting || probe != null) ServerSteps(probe, connecting, library = true)
            Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
            Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
                SubActionPill(
                    label = if (connecting) "正在连接…" else "连接",
                    accent = true,
                    enabled = canConnect && !connecting && url.isNotBlank() && (byKey || user.isNotBlank()) && secret.isNotBlank(),
                    onClick = onConnect,
                )
                SubActionPill("取消", enabled = !connecting, onClick = onCancelForm)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (byKey && !keyHint.isNullOrBlank()) keyHint else tokenHint,
                color = palette.ink3,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
        } else if (linked) {
            if (serving) {
                if (!view?.error.isNullOrBlank()) Text("$name 刚才没有应答。${view?.error}。服务器恢复后自动接上，不用重新登录。", color = palette.bad)
                LibraryScanInfo(facts?.root, name.lowercase())
                SettingChoiceRow("自动同步", "$name 里新加的歌、收藏和歌单隔多久读一次",
                    listOf("每 5 分钟", "每 15 分钟", "每 30 分钟", "每 1 小时", "每 3 小时", "每 6 小时", "每 12 小时", "每 24 小时", "关"), interval, onSelect = changeInterval)
                details?.optJSONArray("libraries")?.let { list ->
                    for (i in 0 until list.length()) {
                        val item = list.optJSONObject(i) ?: continue
                        if (item.optString("kind") != name.lowercase()) continue
                        item.optString("server_version").takeIf { it.isNotEmpty() }?.let { SettingKeyValueRow("版本", it) }
                        item.optLong("linked_ms").takeIf { it > 0 }?.let { SettingKeyValueRow("连接", com.trackferry.nativeapp.core.agoText(it)) }
                    }
                }
            }
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
            ) {
                if (serving) {
                    SubActionPill("立即同步", onClick = onSync)
                }
                SubActionPill("换个用户", onClick = onEditUser)
                SubActionPill(
                    label = if (unlinking) "正在断开…" else "断开",
                    enabled = !unlinking,
                    onClick = onAskUnlink,
                )
            }
            if (confirmUnlink) {
                Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
                SettingConfirmBox(
                    text = "断开后删除保存的令牌${if (serving) "，曲库里 $name 的歌随之清掉" else ""}。$name 里的内容不受影响，再连上会重新读回来。",
                    confirmLabel = if (unlinking) "正在断开…" else "确认断开",
                    onConfirm = onConfirmUnlink,
                    onCancel = onCancelUnlink,
                )
            }
            if (url.isNotBlank()) {
                SettingThinDivider()
                SettingKeyValueRow("地址", url)
            }
        }
        if (!notice.isNullOrBlank()) {
            Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
            Text(notice, color = if (noticeIsError) palette.bad else palette.teal, fontSize = DesignTokens.TypeSize.micro)
        }
    }
}

private data class QuadAcquirePlace(
    val id: String,
    val label: String,
    val root: String,
    val says: String,
    val writable: Boolean,
    val mounted: Boolean,
    val free: Long,
)

@Composable
private fun FolderSettingCard(
    report: SettingReport,
    says: String,
    serving: Boolean,
    scanning: Boolean,
    artistCount: Int,
    scanInterval: String,
    infoExpanded: Boolean,
    expanded: Boolean,
    onToggleServing: (Boolean) -> Unit,
    onToggleExpand: () -> Unit,
    onSelectInterval: (String) -> Unit,
    onScan: () -> Unit,
    onToggleInfo: () -> Unit,
    folders: @Composable () -> Unit,
    folderWhy: String = "",
    forgetMessage: String? = null,
    forgetMessageIsError: Boolean = false,
    canForgetEmpty: Boolean = false,
    ownTracks: Int = 0,
    confirmingForget: Boolean = false,
    forgetBusy: Boolean = false,
    onAskForgetEmpty: () -> Unit = {},
    onCancelForgetEmpty: () -> Unit = {},
    onConfirmForgetEmpty: () -> Unit = {},
    loading: Boolean = false,
) {
    val palette = LocalPalette.current
    SettingSwitchedCard(
        title = "音乐文件夹",
        says = if (loading) "" else says,
        icon = {
            SvgPathIcon(
                pathData = "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z",
                tint = palette.ink2,
                size = DesignTokens.Layout.chipRadiusDp,
            )
        },
        light = if (loading) null else report.light,
        stateLabel = when {
            loading -> null
            // 刚点了扫描、服务端还没答时也算
            serving && scanning && report.light == SettingLight.Ok -> "正在扫描"
            else -> report.state
        },
        checked = serving,
        onCheckedChange = onToggleServing,
        expanded = expanded,
        onToggleExpand = onToggleExpand,
        showSwitch = !loading,
        canExpand = serving || !loading,
    ) {
        folders()
        if (folderWhy.isNotBlank()) {
            Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
            Text(folderWhyText(folderWhy), color = palette.bad, fontSize = DesignTokens.TypeSize.micro)
        }
        if (!forgetMessage.isNullOrBlank()) {
            Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
            Text(
                text = forgetMessage,
                color = if (forgetMessageIsError) palette.bad else palette.teal,
                fontSize = DesignTokens.TypeSize.micro,
            )
        }
        if (!serving) return@SettingSwitchedCard
        Spacer(Modifier.height(DesignTokens.Layout.spaceXlDp))
        SettingChoiceRow(
            title = "自动扫描",
            subtitle = "$artistCount 位歌手",
            options = listOf("每 15 分钟", "每 30 分钟", "每 1 小时", "每 3 小时", "每 6 小时", "每 12 小时", "每 24 小时", "关"),
            selected = scanInterval,
            onSelect = onSelectInterval,
        )
        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
        Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
            SubActionPill(
                label = if (scanning) "正在扫描…" else "立即扫描",
                enabled = !scanning && !forgetBusy,
                onClick = onScan,
            )
            if (canForgetEmpty) {
                SubActionPill(
                    label = if (forgetBusy) "正在清掉…" else "清掉空记录",
                    enabled = !scanning && !forgetBusy,
                    onClick = onAskForgetEmpty,
                )
            }
        }
        if (canForgetEmpty && confirmingForget) {
            Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
            SettingConfirmBox(
                text = "把曲库里来自文件夹的 $ownTracks 首歌清掉？文件夹恢复后重新扫描会再读进来。",
                confirmLabel = "确认清掉",
                onConfirm = onConfirmForgetEmpty,
                onCancel = onCancelForgetEmpty,
            )
        }
        SettingThinDivider()
        Text(
            text = if (infoExpanded) "▾ 文件夹信息" else "▸ 文件夹信息",
            color = palette.ink2,
            fontSize = 12.5.sp,
            modifier = Modifier.clickable(onClick = onToggleInfo),
        )
        if (infoExpanded) {
            Spacer(Modifier.height(6.dp))
            SettingKeyValueRow("读取内容", "曲目标签、内嵌封面、同目录的封面图片和 .lrc 歌词")
            SettingKeyValueRow("支持格式", "MP3、FLAC、M4A、AAC、OGG、WAV")
            SettingKeyValueRow("专辑分组", "按专辑名分。同名专辑看专辑艺术家，没写就看是否在同一文件夹。")
            SettingKeyValueRow("自动扫描", "只读新增或改过的文件。目录读不了时，会保留该目录已收录的歌曲。")
        }
    }
}

@Composable
private fun SettingTallyItem(value: String, label: String) {
    val palette = LocalPalette.current
    Column {
        Text(value, color = palette.inkBright, fontSize = DesignTokens.TypeSize.titleHero, fontWeight = FontWeight.SemiBold)
        Text(label, color = palette.ink3, fontSize = 11.5.sp)
    }
}

@Composable
private fun SettingQualityTile(
    title: String,
    subtitle: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.elevated.copy(alpha = 0.45f))
            .padding(DesignTokens.Layout.dockBottomMarginDp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = palette.inkBright, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                Text(subtitle, color = palette.ink3, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
        content()
    }
}

@Composable
/** 不可折叠按钮卡片（1:1 对齐 Setting.tsx st-nofold：运行日志、备份与恢复、管理密码） */
internal fun SettingActionCard(
    title: String,
    says: String,
    icon: @Composable () -> Unit,
    stateLabel: String? = null,
    actions: @Composable RowScope.() -> Unit,
    footer: (@Composable () -> Unit)? = null,
) {
    val palette = LocalPalette.current
    if (LocalSettingEmbedded.current) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
            ) {
                Box(
                    modifier = Modifier
                        .size(DesignTokens.Layout.controlSecondaryIconDp)
                        .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
                        .background(palette.ink.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center,
                ) {
                    icon()
                }
                Text(
                    text = title,
                    color = palette.inkBright,
                    fontSize = DesignTokens.TypeSize.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (!stateLabel.isNullOrBlank()) Text(stateLabel, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption, maxLines = 1)
            }
            if (says.isNotBlank()) {
                Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                Text(
                    text = says,
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.caption,
                    lineHeight = DesignTokens.TypeSize.bodyMediumLineHeight,
                )
            }
            Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                content = actions,
            )
            if (footer != null) {
                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                footer()
            }
        }
        return
    }
    LiquidGlassSurface(
        shape = RoundedCornerShape(DesignTokens.Layout.chipRadiusDp),
        elevation = DesignTokens.Layout.hairlineDp * 0,
        fillOverride = settingCardFill(palette),
        blurRadius = DesignTokens.Layout.hairlineDp * 0,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DesignTokens.Layout.space3xlDp, vertical = DesignTokens.Layout.spaceXlDp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(DesignTokens.Layout.nowBarCoverSizeDp)
                        .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                        .background(palette.elevated.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center,
                ) {
                    icon()
                }
                Spacer(Modifier.width(DesignTokens.Layout.dockBottomMarginDp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                    ) {
                        Text(
                            text = title,
                            color = palette.inkBright,
                            fontSize = DesignTokens.TypeSize.pickTitle,
                            lineHeight = DesignTokens.TypeSize.pickTitleLineHeight,
                            fontWeight = FontWeight(580),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!stateLabel.isNullOrBlank()) Text(stateLabel, color = palette.ink2, fontSize = DesignTokens.TypeSize.folderSmall, maxLines = 1)
                    }
                    if (says.isNotBlank()) {
                        Spacer(Modifier.height(DesignTokens.Layout.folderBarDp))
                        Text(
                            text = says,
                            color = palette.ink2,
                            fontSize = DesignTokens.TypeSize.caption,
                            lineHeight = DesignTokens.TypeSize.captionLineHeight,
                        )
                    }
                }
            }
            Spacer(Modifier.height(DesignTokens.Layout.playerCoverRadiusDp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
                content = actions,
            )
            if (footer != null) {
                Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
                footer()
            }
        }
    }
}

/** 悬浮液态玻璃下拉选择按钮（1:1 复刻 Pick.tsx + pick.css：彻底摆脱原生 DropdownMenu，自绘圆角 18dp 玻璃浮层与金色选中勾） */
@Composable
internal fun SettingPickButton(
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    SettingPickCore(
        options = options,
        selectedLabel = selected,
        isItemSelected = { _, opt -> opt == selected },
        onSelectItem = { _, opt -> onSelect(opt) },
        modifier = modifier,
        enabled = enabled,
    )
}

/** 按序号选择的液态玻璃下拉按钮（同名项互不干扰，不影响共用 SettingPickButton）。 */
@Composable
internal fun SettingPickIndexButton(
    options: List<String>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    horizontalPadding: Dp = DesignTokens.Layout.gutterDp,
) {
    val label = options.getOrNull(selectedIndex) ?: options.firstOrNull().orEmpty()
    SettingPickCore(
        options = options,
        selectedLabel = label,
        isItemSelected = { idx, _ -> idx == selectedIndex },
        onSelectItem = { idx, _ -> onSelectIndex(idx) },
        modifier = modifier,
        enabled = enabled,
        horizontalPadding = horizontalPadding,
    )
}

@Composable
private fun SettingPickCore(
    options: List<String>,
    selectedLabel: String,
    isItemSelected: (Int, String) -> Boolean,
    onSelectItem: (Int, String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    horizontalPadding: Dp = DesignTokens.Layout.gutterDp,
) {
    val palette = LocalPalette.current
    val density = LocalDensity.current
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) {
        if (!enabled && expanded) expanded = false
    }
    var anchorWidthPx by remember { mutableIntStateOf(0) }
    var anchorHeightPx by remember { mutableIntStateOf(0) }
    val chevronAngle by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 460f),
        label = "PickChevron",
    )
    val borderColor by animateColorAsState(
        targetValue = if (expanded) palette.stone else palette.lineSoft,
        animationSpec = tween(180),
        label = "PickBorder",
    )

    Box(
        modifier = modifier.onGloballyPositioned { coords ->
            anchorWidthPx = coords.size.width
            anchorHeightPx = coords.size.height
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = DesignTokens.Layout.chipHeightDp)
                .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                .background(if (expanded) palette.elevated2 else palette.elevated2.copy(alpha = 0.85f))
                .border(
                    width = if (expanded) 1.5.dp else DesignTokens.Glass.borderWidth,
                    color = borderColor,
                    shape = RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp),
                )
                .clickable(enabled = enabled) { expanded = !expanded }
                .padding(horizontal = horizontalPadding, vertical = DesignTokens.Layout.playerCoverRadiusDp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = selectedLabel,
                color = if (enabled) palette.inkBright else palette.ink3,
                fontSize = DesignTokens.TypeSize.body,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
            TfVectorIcon(
                icon = TfIcon.ChevronDown,
                tint = if (!enabled) palette.ink3 else if (expanded) palette.stone else palette.ink2,
                size = DesignTokens.Layout.dockBottomMarginDp,
                modifier = Modifier.rotate(chevronAngle),
            )
        }

        if (expanded) {
            val menuWidthDp = with(density) {
                anchorWidthPx.toDp().coerceAtLeast(DesignTokens.Layout.playerCoverDp * 2)
            }
            val yOffsetPx = anchorHeightPx + with(density) { DesignTokens.Layout.sheetHandleHeightDp.roundToPx() }
            val menuFill = if (palette.isDark) {
                palette.sheetSolid.copy(alpha = 0.90f)
            } else {
                Color.White.copy(alpha = 0.92f)
            }
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(0, yOffsetPx),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true),
            ) {
                val popupProgress = remember { Animatable(0f) }
                LaunchedEffect(Unit) {
                    popupProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = 520f),
                    )
                }
                val pVal = popupProgress.value.coerceIn(0f, 1f)
                LiquidGlassSurface(
                    shape = RoundedCornerShape(DesignTokens.Layout.gutterDp),
                    elevation = 0.dp,
                    fillOverride = menuFill,
                    blurRadius = DesignTokens.Glass.blurRadius,
                    modifier = Modifier
                        .width(menuWidthDp)
                        .graphicsLayer {
                            alpha = pVal
                            val sc = 0.94f + 0.06f * pVal
                            scaleX = sc
                            scaleY = sc
                            transformOrigin = TransformOrigin(0.5f, 0f)
                        },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = DesignTokens.Layout.controlPlayMaxWidthDp)
                            .verticalScroll(rememberScrollState())
                            .padding(DesignTokens.Layout.sheetHandleHeightDp),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.dockCapsulePaddingDp / 2),
                    ) {
                        options.forEachIndexed { idx, opt ->
                            val on = isItemSelected(idx, opt)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = DesignTokens.Layout.chipHeightDp)
                                    .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                                    .background(if (on) palette.stone.copy(alpha = 0.14f) else Color.Transparent)
                                    .clickable {
                                        onSelectItem(idx, opt)
                                        expanded = false
                                    }
                                    .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = opt,
                                    color = if (on) palette.stone else palette.inkBright,
                                    fontSize = DesignTokens.TypeSize.body,
                                    fontWeight = if (on) FontWeight(560) else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (on) {
                                    Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
                                    TfVectorIcon(
                                        icon = TfIcon.Check,
                                        tint = palette.stone,
                                        size = DesignTokens.Layout.dockBottomMarginDp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 分段选择设置项（1:1 对齐 QualityCard.tsx .q-row + .q-seg 与 AcquireCard.tsx Choose） */
@Composable
internal fun SettingSegmentedRow(
    title: String,
    subtitle: String,
    options: List<String>,
    selected: String,
    enabled: Boolean = true,
    onSelect: (String) -> Unit,
) {
    val palette = LocalPalette.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(title, color = palette.inkBright, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium)
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                Text(
                    text = subtitle,
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.caption,
                    lineHeight = DesignTokens.TypeSize.bodyMediumLineHeight,
                )
            }
        }
        SegmentedRow(
            options = options,
            selected = selected,
            enabled = enabled,
            onSelect = onSelect,
        )
    }
}

/** 带下拉的设置项（1:1 对齐 settings.css:93 .settings .kept:has(.choose)：手机端强制换行，下拉占满整行） */
@Composable
private fun SettingChoiceRow(
    title: String,
    subtitle: String,
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val palette = LocalPalette.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.Layout.playerCoverRadiusDp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(title, color = palette.inkBright, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Medium)
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
                Text(
                    text = subtitle,
                    color = palette.ink2,
                    fontSize = DesignTokens.TypeSize.caption,
                    lineHeight = DesignTokens.TypeSize.bodyMediumLineHeight,
                )
            }
        }
        SettingPickButton(
            options = options,
            selected = selected,
            onSelect = onSelect,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SettingRadioCardOption(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) palette.stone.copy(alpha = 0.14f) else palette.elevated.copy(alpha = 0.48f))
            .border(
                width = if (selected) 1.dp else 0.6.dp,
                color = if (selected) palette.stone else palette.lineSoft,
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp, vertical = DesignTokens.Layout.playerCoverRadiusDp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (enabled) palette.inkBright else palette.ink3,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = palette.ink3, fontSize = 11.5.sp, lineHeight = 16.sp)
        }
        if (selected) {
            Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
            Text("✓", color = palette.stone, fontSize = DesignTokens.TypeSize.body, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun SettingConfirmBox(
    text: String,
    confirmLabel: String,
    destructive: Boolean = true,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = LocalPalette.current
    val bg = if (destructive) palette.danger.copy(alpha = 0.12f) else palette.elevated.copy(alpha = 0.65f)
    val bd = if (destructive) palette.danger.copy(alpha = 0.32f) else palette.lineSoft
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(0.6.dp, bd, RoundedCornerShape(14.dp))
            .padding(DesignTokens.Layout.dockBottomMarginDp),
    ) {
        Text(text, color = palette.ink, fontSize = DesignTokens.TypeSize.micro, lineHeight = DesignTokens.TypeSize.bodyLarge)
        Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
        Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp)) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                    .background(if (destructive) palette.danger else palette.stone)
                    .clickable(onClick = onConfirm)
                    .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp, vertical = 7.dp),
            ) {
                Text(
                    text = confirmLabel,
                    color = if (destructive) Color.White else palette.inkOnStone,
                    fontSize = DesignTokens.TypeSize.micro,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            SubActionPill("取消", onClick = onCancel)
        }
    }
}

@Composable
private fun SettingBulletPoint(title: String, detail: String) {
    val palette = LocalPalette.current
    Column(modifier = Modifier.padding(vertical = 3.dp)) {
        Text(title, color = palette.inkBright, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.Medium)
        Text(detail, color = palette.ink2, fontSize = DesignTokens.TypeSize.micro, lineHeight = 16.sp)
    }
}

@Composable
private fun SettingStoragePartRow(
    dotColor: Color,
    title: String,
    placeTag: String,
    path: String,
    summary: String,
    description: String,
    trailingSwitch: Pair<Boolean, (Boolean) -> Unit>? = null,
    canClear: Boolean,
    confirming: Boolean,
    onAskClear: () -> Unit,
    onConfirmClear: () -> Unit,
    onCancelClear: () -> Unit,
) {
    val palette = LocalPalette.current
    var whatOpen by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = DesignTokens.Layout.trackCoverRadiusDp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(DesignTokens.Layout.trackCoverRadiusDp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Spacer(Modifier.width(DesignTokens.Layout.trackCoverRadiusDp))
            Text(title, color = palette.inkBright, fontSize = DesignTokens.TypeSize.caption, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(DesignTokens.Layout.dockCapsulePaddingDp))
            Text(
                text = placeTag,
                color = palette.ink3,
                fontSize = DesignTokens.TypeSize.dockLabel,
                modifier = Modifier
                    .clip(RoundedCornerShape(DesignTokens.Layout.dockCapsulePaddingDp))
                    .background(palette.elevated2.copy(alpha = 0.7f))
                    .padding(horizontal = DesignTokens.Layout.dockCapsulePaddingDp, vertical = DesignTokens.Layout.dockCapsulePaddingDp),
            )
            Spacer(Modifier.weight(1f))
            Text(summary, color = palette.ink2, fontSize = DesignTokens.TypeSize.micro)
        }
        Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
        Text(
            text = "${if (whatOpen) "▾" else "▸"} 这是什么 · $path",
            color = palette.ink3,
            fontSize = DesignTokens.TypeSize.micro,
            modifier = Modifier.clickable { whatOpen = !whatOpen },
        )
        if (whatOpen) {
            Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
            Text(description, color = palette.ink2, fontSize = DesignTokens.TypeSize.micro, lineHeight = DesignTokens.TypeSize.captionLineHeight)
        }
        if (trailingSwitch != null || canClear || confirming) {
            Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
            ) {
                trailingSwitch?.let { (checked, onToggle) ->
                    TfSwitch(
                        checked = checked,
                        onCheckedChange = onToggle,
                    )
                }
                if (canClear && !confirming) {
                    SubActionPill("清空", onClick = onAskClear)
                }
                if (confirming) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(DesignTokens.Layout.playerCoverRadiusDp))
                            .background(palette.danger)
                            .clickable(onClick = onConfirmClear)
                            .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp, vertical = DesignTokens.Layout.dockCapsulePaddingDp),
                    ) {
                        Text("确定清空", color = Color.White, fontSize = DesignTokens.TypeSize.micro, fontWeight = FontWeight.SemiBold)
                    }
                    SubActionPill("取消", onClick = onCancelClear)
                }
            }
        }
    }
}

@Composable
internal fun SettingThinDivider() {
    val palette = LocalPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = DesignTokens.Layout.trackCoverRadiusDp)
            .height(0.5.dp)
            .background(palette.lineSoft),
    )
}

@Composable
internal fun SettingKeyValueRow(label: String, value: String) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = DesignTokens.Layout.dockCapsulePaddingDp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, color = palette.ink3, fontSize = 12.5.sp)
        Spacer(Modifier.width(DesignTokens.Layout.dockBottomMarginDp))
        Text(
            text = value,
            color = palette.inkBright,
            fontSize = 12.5.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun SubMiniOrderButton(label: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
            .background(if (enabled) palette.elevated2 else palette.elevated.copy(alpha = 0.35f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = DesignTokens.Layout.trackCoverRadiusDp, vertical = DesignTokens.Layout.dockCapsulePaddingDp),
    ) {
        Text(
            text = label,
            color = if (enabled) palette.ink else palette.ink3.copy(alpha = 0.45f),
            fontSize = DesignTokens.TypeSize.dockLabel,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
internal fun SubPasswordField(
    label: String,
    value: String,
    enabled: Boolean = true,
    onValueChange: (String) -> Unit,
) {
    val palette = LocalPalette.current
    Column {
        Text(label, color = palette.ink2, fontSize = DesignTokens.TypeSize.micro)
        Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                .background(palette.elevated.copy(alpha = 0.72f))
                .border(0.6.dp, palette.lineSoft, RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp, vertical = DesignTokens.Layout.playerCoverRadiusDp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                textStyle = TextStyle(color = if (enabled) palette.inkBright else palette.ink3, fontSize = DesignTokens.TypeSize.caption),
                cursorBrush = SolidColor(palette.stone),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun SegmentedRow(
    options: List<String>,
    selected: String,
    enabled: Boolean = true,
    disabledOption: String? = null,
    onSelect: (String) -> Unit,
) {
    val palette = LocalPalette.current
    val selectedIndex = options.indexOf(selected).coerceAtLeast(0)
    val trackShape = RoundedCornerShape(DesignTokens.Layout.chipRadiusDp)
    val pillShape = RoundedCornerShape(DesignTokens.Layout.gutterDp)
    val trackBg = if (palette.isDark) Color.Black.copy(alpha = 0.24f) else palette.ink.copy(alpha = 0.065f)
    val thumbBrush = if (palette.isDark) {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.11f)))
    } else {
        Brush.verticalGradient(listOf(Color.White, Color.White.copy(alpha = 0.94f)))
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.55f)
            .height(DesignTokens.Layout.nowBarCoverSizeDp)
            .clip(trackShape)
            .background(trackBg)
            .border(
                DesignTokens.Glass.borderWidth * 0.7f,
                if (palette.isDark) Color.White.copy(alpha = 0.08f) else palette.ink.copy(alpha = 0.08f),
                trackShape,
            )
            .padding(DesignTokens.Layout.dockCapsulePaddingDp),
    ) {
        val count = options.size.coerceAtLeast(1)
        val itemWidth = maxWidth / count
        val indicatorOffsetState = animateDpAsState(
            targetValue = itemWidth * selectedIndex,
            animationSpec = spring(dampingRatio = 0.80f, stiffness = 460f),
            label = "SegmentPillOffset",
        )
        Box(
            modifier = Modifier
                .offset { IntOffset(indicatorOffsetState.value.roundToPx(), 0) }
                .width(itemWidth)
                .fillMaxHeight()
                .shadow(
                    elevation = if (palette.isDark) 4.dp else 3.dp,
                    shape = pillShape,
                    ambientColor = Color.Black.copy(alpha = if (palette.isDark) 0.28f else 0.09f),
                    spotColor = Color.Black.copy(alpha = if (palette.isDark) 0.34f else 0.12f),
                )
                .clip(pillShape)
                .background(thumbBrush)
                .border(
                    DesignTokens.Glass.borderWidth * 0.7f,
                    if (palette.isDark) Color.White.copy(alpha = 0.22f) else Color.White,
                    pillShape,
                ),
        )
        Row(modifier = Modifier.fillMaxSize()) {
            options.forEach { opt ->
                val isSel = opt == selected
                val textColor by animateColorAsState(
                    targetValue = if (isSel) palette.inkBright else palette.ink2,
                    animationSpec = tween(160),
                    label = "SegmentTextColor",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(DesignTokens.Layout.gutterDp))
                        .clickable(enabled = enabled && disabledOption != opt) { onSelect(opt) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = opt,
                        color = if (disabledOption == opt) palette.ink3 else textColor,
                        fontSize = DesignTokens.TypeSize.micro,
                        fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SubToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = DesignTokens.Layout.dockCapsulePaddingDp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = palette.ink, fontSize = DesignTokens.TypeSize.body)
            Text(subtitle, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
        }
        Spacer(Modifier.width(DesignTokens.Layout.playerCoverRadiusDp))
        TfSwitch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}

/** 虚构内容只在演示模式下出现；真实连接从空列表开始，等服务端返回。 */
internal fun <T> demoSeed(app: TrackFerryApp?, items: () -> List<T>): androidx.compose.runtime.snapshots.SnapshotStateList<T> =
    androidx.compose.runtime.mutableStateListOf<T>().apply {
        if (app == null || app.serverConfig.value.isSandboxMode) addAll(items())
    }

/** 留空表示不用这个地址；格式不对返回 null。公网没写协议时按 HTTPS 记，要明文就写 http://。 */
private fun normalizeAddress(raw: String): String? {
    if (raw.isBlank()) return ""
    return com.trackferry.nativeapp.network.ServerAddress.candidates(raw).firstOrNull()
}

@Composable
internal fun SubAddressField(label: String, value: String, onValueChange: (String) -> Unit) {
    val palette = LocalPalette.current
    Column {
        Text(label, color = palette.ink2, fontSize = DesignTokens.TypeSize.micro)
        Spacer(Modifier.height(DesignTokens.Layout.dockCapsulePaddingDp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                .background(palette.elevated.copy(alpha = 0.72f))
                .border(0.6.dp, palette.lineSoft, RoundedCornerShape(DesignTokens.Layout.dockBottomMarginDp))
                .padding(horizontal = DesignTokens.Layout.dockBottomMarginDp, vertical = DesignTokens.Layout.playerCoverRadiusDp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = palette.ink, fontSize = DesignTokens.TypeSize.caption),
                cursorBrush = SolidColor(palette.stone),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 事件推送平台 Logo（1:1 对齐 Hooks.tsx ProviderLogo + settings.css .hook-logo） */
@Composable
private fun HookProviderLogo(
    provider: String,
    large: Boolean = false,
) {
    val palette = LocalPalette.current
    val boxSize = if (large) DesignTokens.Layout.dockCapsuleRadiusDp else DesignTokens.Layout.controlSecondaryIconDp
    val radius = if (large) DesignTokens.Layout.trackCoverRadiusDp else DesignTokens.Layout.sheetHandleHeightDp
    val resId = when (provider) {
        "dingtalk" -> R.drawable.hook_dingtalk
        "feishu" -> R.drawable.hook_feishu
        "wecom" -> R.drawable.hook_wecom
        "telegram" -> R.drawable.hook_telegram
        "slack" -> R.drawable.hook_slack
        "discord" -> R.drawable.hook_discord
        else -> null
    }
    Box(
        modifier = Modifier
            .size(boxSize)
            .clip(RoundedCornerShape(radius))
            .background(if (resId != null) Color.White else palette.elevated2)
            .border(
                DesignTokens.Glass.borderWidth * 0.6f,
                if (resId != null) palette.lineSoft else palette.line,
                RoundedCornerShape(radius),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (resId != null) {
            Image(
                painter = painterResource(id = resId),
                contentDescription = provider,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(DesignTokens.Layout.dockCapsulePaddingDp / 2),
            )
        } else {
            SvgPathIcon(
                pathData = "M4 12h10M10 7.5 14.5 12 10 16.5M18.5 5v14",
                tint = palette.ink2,
                size = DesignTokens.Layout.gutterDp,
            )
        }
    }
}

/** 事件推送平台选择按钮（1:1 对齐 Hooks.tsx .hook-preset：Logo + 平台名，选中带底部金色线） */
@Composable
private fun HookPresetChip(
    provider: String,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(DesignTokens.Layout.trackCoverRadiusDp))
            .background(if (selected) palette.elevated2 else palette.elevated.copy(alpha = 0.45f))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = DesignTokens.Layout.nowBarCoverSizeDp)
                .padding(horizontal = DesignTokens.Layout.playerCoverRadiusDp, vertical = DesignTokens.Layout.dockCapsulePaddingDp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DesignTokens.Layout.trackCoverRadiusDp),
        ) {
            HookProviderLogo(provider = provider, large = false)
            Text(
                text = label,
                color = if (selected) palette.inkBright else palette.ink2,
                fontSize = DesignTokens.TypeSize.caption,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            )
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DesignTokens.Layout.dockCapsulePaddingDp / 2)
                    .background(palette.stone),
            )
        }
    }
}

@Composable
internal fun SubActionPill(
    label: String,
    accent: Boolean = false,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Box(
        modifier = modifier
            .heightIn(min = DesignTokens.Layout.chipHeightDp)
            .clip(RoundedCornerShape(DesignTokens.Layout.chipRadiusDp))
            .background(if (accent) palette.stone else palette.elevated2)
            .then(
                if (accent) Modifier
                else Modifier.border(DesignTokens.Glass.borderWidth, palette.lineSoft, RoundedCornerShape(DesignTokens.Layout.chipRadiusDp)),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = DesignTokens.Layout.gutterDp, vertical = DesignTokens.Layout.playerCoverRadiusDp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (!enabled) palette.ink3 else if (accent) palette.inkOnStone else palette.ink,
            fontSize = DesignTokens.TypeSize.body,
            fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

private val relayHostRules = listOf(
    "5ddd.com" to "飞牛中继",
    "fnos.net" to "飞牛中继",
    "fnnas.com" to "飞牛中继",
    "quickconnect.to" to "NAS 中继",
    "quickconnect.cn" to "NAS 中继",
    "ug.link" to "NAS 中继",
)

internal fun relayAddressLabel(raw: String): String? {
    val s = raw.trim()
    if (s.isEmpty()) return null
    val withProto = if (s.contains("://")) s else "http://$s"
    val host = runCatching { java.net.URI(withProto).host }.getOrNull()?.lowercase()?.trimEnd('.') ?: return null
    for ((suffix, label) in relayHostRules) {
        if (host == suffix || host.endsWith(".$suffix")) return label
    }
    return null
}

internal fun resolveJsonUrlParts(obj: JSONObject, rawKey: String, partsKey: String): String {
    val parts = obj.optJSONObject(partsKey)
    if (parts != null) {
        val scheme = parts.optString("scheme").trim()
        val host = parts.optString("host").trim()
        if (scheme.isNotEmpty() && host.isNotEmpty()) {
            val port = parts.optString("port").trim()
            val path = parts.optString("path").trim().trimEnd('/')
            val formattedHost = if (host.contains(':') && !host.startsWith('[')) "[$host]" else host
            return "$scheme://$formattedHost${if (port.isNotEmpty()) ":$port" else ""}$path"
        }
    }
    return obj.optString(rawKey).trim().trimEnd('/')
}

@Composable
private fun AcquireSubdir(value: String, edit: (String) -> Unit, save: () -> Unit) {
    val palette = LocalPalette.current
    var focused by remember { mutableStateOf(false) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    Text("放进子文件夹", color = palette.ink, fontSize = DesignTokens.TypeSize.body)
    Text("留空直接放在上面选的位置；最多三层，例如“TrackFerry/新歌”", color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
    BasicTextField(value, edit, singleLine = true, textStyle = TextStyle(color = palette.ink, fontSize = DesignTokens.TypeSize.body),
        modifier = Modifier.fillMaxWidth().background(palette.elevated, RoundedCornerShape(DesignTokens.Layout.spaceMdDp))
            .padding(DesignTokens.Layout.spaceXlDp).onFocusChanged {
                if (focused && !it.isFocused) save()
                focused = it.isFocused
            },
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { focus.clearFocus() }),
        decorationBox = { field -> Box { if (value.isBlank()) Text("不用子文件夹", color = palette.ink3); field() } })
}

@Composable
private fun AcquireSources(items: JSONArray?, empty: String) {
    val palette = LocalPalette.current
    if (items == null || items.length() == 0) Text(empty, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
    else for (i in 0 until items.length()) {
        val row = items.optJSONObject(i) ?: continue
        val key = row.optString("source").ifBlank { row.optString("kind") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SourceBadgeIcon(source = if (key == "files") "library" else key, brand = row.optString("type"), size = DesignTokens.Layout.gutterDp)
            Text(row.optString("name").ifBlank { key }, color = palette.ink2, fontSize = DesignTokens.TypeSize.caption)
        }
    }
}

internal suspend fun LazyListState.scrollToPageItem(index: Int) {
    if (android.animation.ValueAnimator.areAnimatorsEnabled()) animateScrollToItem(index) else scrollToItem(index)
}
