package com.trackferry.nativeapp.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.drawWithContent
import com.trackferry.nativeapp.design.floatingFill
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.lerp
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.trackferry.nativeapp.R
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.layout.layout
import coil.imageLoader
import coil.request.ImageRequest
import com.trackferry.nativeapp.player.PlaybackClock
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.zIndex
import androidx.core.view.WindowInsetsControllerCompat
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.design.BottomGlassScrim
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.GlassBottomSheet
import com.trackferry.nativeapp.design.LiquidGlassSurface
import com.trackferry.nativeapp.design.LocalGlassBlurEnabled
import com.trackferry.nativeapp.design.LocalDialogDepth
import androidx.compose.ui.draw.blur
import com.trackferry.nativeapp.design.LocalHazeState
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.LocalSheetHazeState
import com.trackferry.nativeapp.design.SvgPathIcon
import com.trackferry.nativeapp.design.TfIcon
import com.trackferry.nativeapp.design.TfVectorIcon
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.design.jellyLensChromaticRim
import com.trackferry.nativeapp.design.rememberJellyPhysicsState
import com.trackferry.nativeapp.design.spec
import com.trackferry.nativeapp.model.OutputKind
import com.trackferry.nativeapp.model.OutputTarget
import com.trackferry.nativeapp.model.PlaybackSnapshot
import com.trackferry.nativeapp.model.TalkLoadStatus
import com.trackferry.nativeapp.model.TalkUiState
import com.trackferry.nativeapp.model.Track
import com.trackferry.nativeapp.stage.CoverArtwork
import com.trackferry.nativeapp.stage.LocalCoverAuthToken
import com.trackferry.nativeapp.stage.WaterStageBackground
import com.trackferry.nativeapp.stage.LocalWaterShow
import com.trackferry.nativeapp.stage.WaterPicture
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.launch
import kotlin.math.abs

enum class RootTab(val label: String, val iconPath: String) {
    Home("此刻", DesignTokens.Icons.tabHome),
    Library("曲库", DesignTokens.Icons.tabLibrary),
    Charts("榜单", DesignTokens.Icons.tabCharts),
    More("更多", DesignTokens.Icons.tabMore),
    Search("搜索", DesignTokens.Icons.orbSearch),
}

/**
 * 全局抽屉与跨页动作总线：
 * 通过 CompositionLocal 向下暴露给 `LibraryScreen` / `ChartsScreen` / `SearchScreen` / `MoreScreen`，
 * 保持子页面构造签名零破坏的同时，全应用统一复用原版液态玻璃弹窗。
 */
@Immutable
data class TrackFerryActions(
    val openTrackMenu: (Track) -> Unit,
    val openSearchMenu: (Track, Boolean) -> Unit = { track, _ -> openTrackMenu(track) },
    val toggleFavorite: (Track) -> Unit = {},
    val openPlayerPanel: (SheetRoute) -> Unit = {},
    val openEntryMenu: (Track, () -> Unit, String?, (() -> Unit)?) -> Unit = { _, _, _, _ -> },
    val searchFor: (String) -> Unit = {},
    val openThemeSheet: () -> Unit,
    val openCreatePlaylist: (String) -> Unit,
    val openHistorySheet: () -> Unit,
    val openAddToPlaylist: (Track) -> Unit,
    val openCommentsSheet: (at: String?) -> Unit,
    val openQueueSheet: () -> Unit,
    val openOutputSheet: () -> Unit,
    val openEqSheet: () -> Unit,
    val openQualitySheet: () -> Unit,
    val renamePlaylist: suspend (String, String) -> Unit = { _, _ -> },
    val deletePlaylist: suspend (String) -> Unit = {},
    val followNeteasePlaylist: suspend (String?, Boolean) -> Result<com.trackferry.nativeapp.model.NeteasePlaylist> = { _, _ -> Result.failure(UnsupportedOperationException()) },
    val syncNeteasePlaylist: suspend (String) -> Result<Unit> = { Result.failure(UnsupportedOperationException()) },
    val unfollowNeteasePlaylist: suspend (String) -> Result<Unit> = { Result.failure(UnsupportedOperationException()) },
)

val LocalTrackFerryActions = staticCompositionLocalOf<TrackFerryActions?> { null }
internal val LocalListening = staticCompositionLocalOf { false }

/** 曲库页「按文件夹浏览」入口是否显示；null 时向服务端问。设计比对测试里没有服务端，用它直接给出。 */
internal val LocalFoldersEntry = staticCompositionLocalOf<Boolean?> { null }

/** 当前保活 Tab 是否处于前台可见状态；后台 Tab 为 false 时冻结所有无限动画与高频订阅。 */
val LocalTabActive = compositionLocalOf { true }

/** 低频播放时钟锚点流：供首页进度条与歌词局部按帧插值，避免 MainApp 全树高频重组。 */
val LocalPlaybackClock = staticCompositionLocalOf<StateFlow<PlaybackClock>?> { null }

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun TrackFerryRoot(
    app: TrackFerryApp,
    isForeground: Boolean,
    isInPictureInPicture: Boolean = false,
) {
    val themeMode by app.themeMode.collectAsState()
    val lightPreset by app.lightPreset.collectAsState()
    val darkPreset by app.darkPreset.collectAsState()
    val systemDark = isSystemInDarkTheme()
    val themePreset = when (themeMode) {
        "light" -> lightPreset
        "dark" -> darkPreset
        else -> if (systemDark) darkPreset else lightPreset
    }
    val performanceTier by app.performanceTier.collectAsState()
    val playback by app.playbackStore.state.collectAsState()
    val library by app.repository.library.collectAsState()
    val outputs by app.repository.outputTargets.collectAsState()
    val simulation by app.repository.simulation.collectAsState()
    val playHistory by app.repository.playHistory.collectAsState()
    val eqState by app.audioDsp.eqState.collectAsState()
    // 此刻页封面底边的位置，水线贴着它
    var raftBottom by remember { mutableStateOf<Float?>(null) }
    // 水面照着哪张图上色：此刻页是正在放的歌或主题形象，别的页换成自己领头的封面，没有就留着上一页的
    val brand by com.trackferry.nativeapp.core.BrandCatalog.state.collectAsState()
    var waterPicture by remember { mutableStateOf<WaterPicture>(WaterPicture.Brand(brand)) }
    val serverConfig by app.serverConfig.collectAsState()
    val currentMe by app.currentMe.collectAsState()
    val listen = currentMe.isLocalPlayer
    val writingMode by app.writingMode.collectAsState()
    var switchingOutput by remember { mutableStateOf(false) }
    var editingMembers by remember { mutableStateOf(false) }
    val routeStatus by app.routeStatus.collectAsState()
    val discoveredServers by app.serverDiscovery.servers.collectAsState()
    val dataRevision by app.networkRepository.dataRevision.collectAsState()

    var activeTab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(RootTab.Home) }
    val previousTab = remember { arrayOf(activeTab) }
    SideEffect { previousTab[0] = activeTab }
    var pendingLibraryRoute by remember { mutableStateOf<LibraryRoute?>(null) }
    var pendingSearchQuery by remember { mutableStateOf("") }
    val batchHost = remember { mutableStateOf<TrackSelection?>(null) }
    val batch = batchHost.value?.takeIf { activeTab == RootTab.Library && it.active }
    var dockSmall by remember { mutableStateOf(false) }
    LaunchedEffect(activeTab) {
        dockSmall = false
        com.trackferry.nativeapp.core.DiagLog.i("页面", activeTab.name)
    }
    val homePicture = playback.currentTrack?.let { WaterPicture.Cover(it.coverUrl.orEmpty(), it.artwork) } ?: WaterPicture.Brand(brand)
    LaunchedEffect(activeTab == RootTab.Home, homePicture.key) { if (activeTab == RootTab.Home) waterPicture = homePicture }
    val dockFolded = batch == null && dockSmall && activeTab != RootTab.Home && activeTab != RootTab.Search && playback.currentTrack != null
    val densityLocal = LocalDensity.current
    var bottomBarPx by remember(densityLocal) { mutableIntStateOf(0) }
    var dockHeightPx by remember(densityLocal) { mutableIntStateOf(0) }
    val dockScrollConnection = remember(densityLocal) {
        val foldDownPx = with(densityLocal) { DesignTokens.Layout.sheetHandleWidthDp.toPx() }
        val unfoldUpPx = with(densityLocal) { DesignTokens.Layout.controlSecondaryIconDp.toPx() }
        object : NestedScrollConnection {
            var runDy = 0f
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val dy = -available.y // 向下浏览内容时 dy > 0
                if (abs(dy) > 0.5f) {
                    runDy = if (dy * runDy > 0f) runDy + dy else dy
                    if (runDy > foldDownPx) {
                        dockSmall = true
                    } else if (runDy < -unfoldUpPx) {
                        dockSmall = false
                    }
                }
                return Offset.Zero
            }
        }
    }
    val mountedTabs = remember { mutableStateMapOf(RootTab.Home to true) }
    mountedTabs[activeTab] = true
    var pendingMoreSubPage by remember { mutableStateOf<MoreSubPage?>(null) }
    // 打开流转页时直接翻到哪一条，空的是最新
    var flowPick by remember { mutableStateOf<String?>(null) }
    // 每次从点歌记录或此刻页进流转都换一个号，同一条再点也会重新定位
    var flowPickKey by remember { mutableIntStateOf(0) }
    var linkXiaomi by remember { mutableStateOf(false) }
    var hideVoiceHint by remember { mutableStateOf(app.preferences.loadHideVoiceHint()) }
    var moreVisits by remember { mutableIntStateOf(0) }
    // 和 ListSession 认的身份一致：地址变化、重新确认身份都不换会话
    val listSession = remember(serverConfig.deviceToken, serverConfig.serverId, serverConfig.isSandboxMode, listen) {
        app.networkRepository.ListSession()
    }
    var libraryPage by remember { mutableStateOf<LibraryRoute>(LibraryRoute.Root) }
    val sheetStack = remember { mutableStateListOf<SheetRoute>() }
    val hasHistory = SheetRoute.History in sheetStack
    val voice = rememberVoiceStatus(
        app = app,
        allowed = isForeground && currentMe.canSettings && !listen,
        home = activeTab == RootTab.Home || hasHistory,
        visit = activeTab to moreVisits,
    )
    val liveSnapshot by app.networkRepository.liveState.collectAsState()
    val openExperience by app.openExperienceSheet.collectAsState()
    var lastRenderedRoute by remember { mutableStateOf<SheetRoute?>(null) }
    var stackTransitionDirection by remember { mutableIntStateOf(1) }
    val scope = rememberCoroutineScope()
    // 乐观预加载：首帧后后台静默预热关于页赞赏进度缓存与关键品牌大图（通过线程安全的 Coil ImageLoader 异步解码）
    val appContext = LocalView.current.context.applicationContext
    LaunchedEffect(serverConfig.lanUrl, serverConfig.wanUrl, serverConfig.isSandboxMode, serverConfig.deviceToken) {
        if (listen) return@LaunchedEffect
        delay(260L)
        FundingCache.prefetch(app)
        runCatching {
            val loader = appContext.imageLoader
            listOf(
                com.trackferry.nativeapp.R.drawable.brand_crew_art,
                com.trackferry.nativeapp.R.drawable.brand_qr_qq,
                com.trackferry.nativeapp.R.drawable.brand_qr_wx,
                com.trackferry.nativeapp.R.drawable.fish_idle,
            ).forEach { id ->
                loader.enqueue(ImageRequest.Builder(appContext).data(id).size(480).build())
            }
        }
    }

    val currentSheetRoute = sheetStack.lastOrNull()
    androidx.compose.runtime.DisposableEffect(listSession, activeTab, libraryPage) {
        onDispose {
            // 切页时写入还没回来就留着抽屉，换了账号才一定收掉
            if (listSession.current() && sheetStack.any { it.writing }) return@onDispose
            if (sheetStack.firstOrNull().let { it is SheetRoute.AddToPlaylist || it is SheetRoute.CreatePlaylist || it is SheetRoute.TrackMenu }) {
                sheetStack.clear()
                lastRenderedRoute = null
            }
        }
    }
    val historyState = remember(hasHistory) { HistoryState() }
    LaunchedEffect(openExperience) {
        if (openExperience && currentMe.userId > 0) {
            if (currentMe.canChangeMode || currentMe.experienceMode == "legacy") {
                if (sheetStack.lastOrNull() != SheetRoute.Account) sheetStack.clear()
                sheetStack.add(SheetRoute.Experience)
            } else {
                sheetStack.clear()
                activeTab = RootTab.Home
            }
            app.consumeExperience()
        }
    }
    if (currentSheetRoute != null) {
        lastRenderedRoute = currentSheetRoute
    }

    // 单首加歌和新建提交中不让关，同网页
    fun sheetLocked() = writingMode || switchingOutput || editingMembers || sheetStack.any { it.writing }

    fun openRootSheet(route: SheetRoute) {
        if (sheetLocked() || listen && (route == SheetRoute.Output || route == SheetRoute.SwitchOutput)) return
        stackTransitionDirection = 1
        sheetStack.clear()
        sheetStack.add(route)
    }

    val openPlaybackSheet: () -> Unit = {
        if (currentMe.isLocalPlayer) openRootSheet(SheetRoute.Queue) else openRootSheet(SheetRoute.Output)
    }
    val openOutputSwitchSheet: () -> Unit = {
        if (listen) openRootSheet(SheetRoute.Sleep) else openRootSheet(SheetRoute.SwitchOutput)
    }

    fun enqueueFromMenu(track: Track, next: Boolean) {
        app.haptics.lightTick()
        val before = app.playbackStore.state.value
        app.playbackController.enqueue(track, next)
        val after = app.playbackStore.state.value
        if (before.outputTargetId == "local" && before.queue !== after.queue &&
            (if (next) after.queue.getOrNull(after.currentIndex + 1) else after.queue.lastOrNull())?.id == track.id) {
            val position = if (next) "下一首" else "队尾"
            app.playbackStore.showSuccess("《${track.title}》已排到本机的$position")
        }
    }

    fun pushSheet(route: SheetRoute) {
        if (listen && (route == SheetRoute.Output || route == SheetRoute.SwitchOutput)) return
        stackTransitionDirection = 1
        sheetStack.add(route)
    }

    fun popSheet() {
        if (sheetLocked()) return
        if (sheetStack.size > 1) {
            stackTransitionDirection = -1
            sheetStack.removeAt(sheetStack.lastIndex)
        } else {
            sheetStack.clear()
        }
    }

    fun clearSheets() {
        if (sheetLocked()) return
        sheetStack.clear()
    }

    val currentTrack = playback.currentTrack
    val activeOutput = outputs.firstOrNull { it.id == playback.outputTargetId }
        ?: outputs.firstOrNull()
        ?: com.trackferry.nativeapp.model.OutputTarget(
            id = "local",
            name = "本机",
            subtitle = "Android 手机 · 实时直出",
            kind = com.trackferry.nativeapp.model.OutputKind.Local,
            isOnline = true,
            volume = 1f,
        )
    val lyrics = remember(currentTrack?.id, simulation.forceInstrumental, dataRevision) {
        currentTrack?.let { app.repository.getLyrics(it.id) }.orEmpty()
    }
    val words = currentTrack?.takeUnless { serverConfig.isSandboxMode }?.let { app.networkRepository.words(it.id) }
    val talk = remember(currentTrack?.id, currentTrack?.title, currentTrack?.artist, dataRevision, serverConfig.isSandboxMode) {
        when {
            currentTrack == null -> TalkUiState()
            !serverConfig.isSandboxMode -> app.networkRepository.getCommentsStateForTrack(currentTrack)
            else -> app.repository.getComments(currentTrack.id).let {
                TalkUiState(if (it.isEmpty()) TalkLoadStatus.Empty else TalkLoadStatus.Ready, it)
            }
        }
    }
    val comments = talk.items

    // 仅由用户手动调节偏移时置为目标 trackId，杜绝切歌或冷启时把旧歌偏移 PUT 污染给新歌
    var userEditedOffsetTrackId by remember { mutableStateOf<String?>(null) }
    var userEditedOffsetSeq by remember { mutableStateOf(0) }

    // 切歌或服务端拉回该单曲偏移时，自动恢复该单曲的歌词校准偏移（未拉回先归零，绝不沿用上首歌偏移）
    LaunchedEffect(currentTrack?.id) {
        val tid = currentTrack?.id ?: return@LaunchedEffect
        userEditedOffsetTrackId = null
        val cached = if (!serverConfig.isSandboxMode) app.networkRepository.cachedLyricOffsetMs(tid) else null
        app.playbackStore.setLyricOffset(cached ?: 0L)
    }

    LaunchedEffect(currentTrack?.id, dataRevision) {
        val tid = currentTrack?.id ?: return@LaunchedEffect
        if (!serverConfig.isSandboxMode && userEditedOffsetTrackId != tid) {
            app.networkRepository.cachedLyricOffsetMs(tid)?.let { serverOffset ->
                if (playback.lyricOffsetMs != serverOffset) {
                    app.playbackStore.setLyricOffset(serverOffset)
                }
            }
        }
    }

    // 仅在用户主动调节/重置偏移后防抖 500ms 同步至服务端单曲偏移（PUT /api/client/v1/lyrics/offset）
    LaunchedEffect(userEditedOffsetSeq) {
        if (userEditedOffsetSeq <= 0) return@LaunchedEffect
        val tid = userEditedOffsetTrackId ?: return@LaunchedEffect
        if (serverConfig.isSandboxMode) return@LaunchedEffect
        val targetOffset = playback.lyricOffsetMs
        delay(500L)
        if (currentTrack?.id == tid) {
            app.networkRepository.updateLyricOffsetRemote(tid, targetOffset)
        }
    }

    TrackFerryTheme(preset = themePreset) {
        val palette = LocalPalette.current
        val view = LocalView.current
        EndTypingWithKeyboard(activeTab, sheetStack.isNotEmpty())
        var backAt by remember(activeTab, currentSheetRoute, isForeground) { mutableStateOf<Long?>(null) }

        val acquireEntry = rememberEntryAcquire(app, listSession)
        val entryMenu = (currentSheetRoute as? SheetRoute.TrackMenu)?.takeIf { it.entryStart != null || it.searchOnline != null }
        val favorite = rememberFavoriteAction(app, listSession, currentTrackId = currentTrack?.id,
            place = listOf(activeTab, libraryPage, entryMenu, currentTrack?.id.takeIf { activeTab == RootTab.Home }))
        val actions = remember(currentTrack?.id, app.repository, favorite) {
            TrackFerryActions(
                toggleFavorite = favorite,
                openTrackMenu = { t -> openRootSheet(SheetRoute.TrackMenu(t)) },
                openSearchMenu = { track, online -> openRootSheet(SheetRoute.TrackMenu(track, searchOnline = online)) },
                openPlayerPanel = { openRootSheet(it) },
                openEntryMenu = { track, start, listName, remove ->
                    app.haptics.lightTick()
                    openRootSheet(SheetRoute.TrackMenu(track, start, listName, remove))
                },
                searchFor = { q ->
                    pendingSearchQuery = q
                    activeTab = RootTab.Search
                },
                openThemeSheet = { openRootSheet(SheetRoute.Theme) },
                openCreatePlaylist = { source -> openRootSheet(SheetRoute.CreatePlaylist(initial = source)) },
                openHistorySheet = { openRootSheet(SheetRoute.History) },
                openAddToPlaylist = { t -> openRootSheet(SheetRoute.AddToPlaylist(t)) },
                openCommentsSheet = { at -> openRootSheet(SheetRoute.Comments(at)) },
                openQueueSheet = { openRootSheet(SheetRoute.Queue) },
                openOutputSheet = openPlaybackSheet,
                openEqSheet = { openRootSheet(SheetRoute.Eq) },
                openQualitySheet = { openRootSheet(SheetRoute.Quality(currentTrack)) },
                renamePlaylist = { id, name -> app.repository.renamePlaylist(id, name) },
                deletePlaylist = { id -> app.repository.deletePlaylist(id) },
                followNeteasePlaylist = { link, liked -> app.repository.followNeteasePlaylist(link, liked) },
                syncNeteasePlaylist = { id -> app.repository.syncNeteasePlaylist(id) },
                unfollowNeteasePlaylist = { id -> app.repository.unfollowNeteasePlaylist(id) },
            )
        }

        // 仅 API 31+ 且非省电档启用 Haze 实时背景模糊；Android 9/10/11 与省电档完全不挂载全屏 hazeSource，杜绝低版本图形层崩溃与离屏开销
        val enableHaze = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S && performanceTier.enableGlassBlur
        val hazeState = remember(enableHaze) { if (enableHaze) HazeState() else null }
        val sheetHazeState = remember(enableHaze) { if (enableHaze) HazeState() else null }
        val dialogDepth = remember(enableHaze) { if (enableHaze) androidx.compose.runtime.mutableIntStateOf(0) else null }
        val sheetHazeActive = enableHaze && sheetHazeState != null && (sheetStack.isNotEmpty() || lastRenderedRoute != null)

        val mvOwned by app.mv.owned.collectAsState()
        val mvAnyVideo by app.mv.anyVideo.collectAsState()
        val mvAdminSupported by app.mv.adminSupported.collectAsState()
        var mvPickerTrack by remember { mutableStateOf<Track?>(null) }
        var mvFitCover by remember { mutableStateOf(app.preferences.mvFitCover()) }
        val mvEntry = remember(
            mvOwned,
            mvAnyVideo,
            mvAdminSupported,
            currentMe.canSettings,
            listen,
            serverConfig.isSandboxMode,
        ) {
            MvEntry(
                owned = mvOwned,
                open = app.mv::open,
                anyVideo = mvAnyVideo,
                adminSupported = mvAdminSupported,
                canSettings = currentMe.canSettings,
                listeningMode = listen,
                sandboxMode = serverConfig.isSandboxMode,
                manage = { t, _ -> mvPickerTrack = t },
            )
        }
        val mvOpen by remember { app.mv.show.map { it != null }.distinctUntilChanged() }.collectAsState(false)
        // 播放页重新打开或换到别的歌再回来时再取没取到的热评；停在同一首不动时不重复请求
        val playerPageVisible = isForeground && activeTab == RootTab.Home && !mvOpen
        LaunchedEffect(playerPageVisible, currentTrack?.id) {
            val track = currentTrack ?: return@LaunchedEffect
            if (!playerPageVisible || serverConfig.isSandboxMode) return@LaunchedEffect
            app.networkRepository.retryFailedCommentsForPlayer(track)
        }

        // 实时同步系统状态栏与导航栏图标颜色（看 MV 时由 MV 页接管，免得浅色主界面把深色全屏状态栏刷黑）
        SideEffect {
            if (mvOpen) return@SideEffect
            val window = view.context.findActivity()?.window ?: return@SideEffect
            WindowInsetsControllerCompat(window, view).apply {
                isAppearanceLightStatusBars = !palette.isDark
                isAppearanceLightNavigationBars = !palette.isDark
            }
        }

        val showWater = remember { { picture: WaterPicture -> waterPicture = picture } }
        CompositionLocalProvider(
            LocalListSession provides listSession,
            LocalBatchBar provides batchHost,
            LocalTrackFerryActions provides actions,
            LocalMv provides mvEntry,
            LocalListening provides listen,
            LocalHazeState provides hazeState,
            LocalSheetHazeState provides if (sheetHazeActive) sheetHazeState else null,
            LocalDialogDepth provides dialogDepth,
            LocalGlassBlurEnabled provides enableHaze,
            LocalCoverAuthToken provides serverConfig.deviceToken,
            LocalPlaybackClock provides app.playbackStore.clock,
            LocalWaterShow provides showWater,
        ) {
            // 看 MV 时整页盖住，读屏不该再读到底下的页面
            Box(modifier = Modifier.fillMaxSize().then(if ((dialogDepth?.intValue ?: 0) > 0)
                Modifier.blur(DesignTokens.Glass.sheetBlurRadius) else Modifier)
                .then(if (mvOpen) Modifier.clearAndSetSemantics { } else Modifier)) {
                // 仅在弹窗打开时挂接整屏模糊源，平时零第二层离屏录制消耗
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (sheetHazeActive) Modifier.hazeSource(state = sheetHazeState!!) else Modifier),
                ) {
                // 水面与页面内容层在 API 31+ 开启模糊时作为 Haze 采样源，供底栏/迷你条呈现液态玻璃透光质感
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (enableHaze && hazeState != null) Modifier.hazeSource(state = hazeState) else Modifier)
                        .background(palette.bg),
                ) {
                    // 没放歌时也有完整的水面，同网页；其他页水线退到 86% 处，不再整页压暗
                    WaterStageBackground(
                        picture = waterPicture,
                        isActive = isForeground && activeTab == RootTab.Home && !mvOpen,
                        performanceTier = performanceTier,
                        enableRippleTap = activeTab == RootTab.Home,
                        raftBottom = raftBottom,
                        away = activeTab != RootTab.Home,
                        hasSong = currentTrack != null,
                    )
                    // 「此刻」页下半截压一层渐暗，播放键和文字才清楚（网页 `.scene::after`）
                    AnimatedVisibility(
                        visible = activeTab == RootTab.Home,
                        enter = fadeIn(tween(240, easing = FastOutSlowInEasing)),
                        exit = fadeOut(tween(200, easing = FastOutSlowInEasing)),
                    ) {
                        val playing = currentTrack != null
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .drawBehind {
                                    val top = size.height * if (playing) 0.36f else 0.46f
                                    val (mid, end) = when {
                                        palette.isDark -> if (playing) 0.20f to 0.26f else 0.34f to 0.30f
                                        else -> if (playing) 0.25f to 0.48f else 0.38f to 0.60f
                                    }
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            0f to palette.scrimPlayer.copy(alpha = 0f),
                                            0.5f to palette.scrimPlayer.copy(alpha = mid),
                                            1f to palette.scrimPlayer.copy(alpha = end),
                                            startY = top,
                                            endY = size.height,
                                        ),
                                        topLeft = Offset(0f, top),
                                        size = Size(size.width, size.height - top),
                                    )
                                },
                        )
                    }

                    // 主页面 Keep-Alive 惰性保活容器：页面滚动内容位于 hazeSource 内部，关闭页面内卡片实时模糊（同屏仅底栏/迷你条/弹窗保留真模糊），帧率大幅提升
                    CompositionLocalProvider(LocalGlassBlurEnabled provides false) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeHorizontalBarsPadding()
                            // 页面让出键盘的高度，正在输入的那一行会自己滚到键盘上方
                            .imePadding()
                            .hideKeyboardOnDrag()
                            .nestedScroll(dockScrollConnection),
                    ) {
                        if (mountedTabs[RootTab.Home] == true) {
                            KeepAliveTabSlot(active = activeTab == RootTab.Home, animateInitialMount = false) {
                                val homeSpectrum by app.playbackStore.spectrum.collectAsState()
                                val measuredDockClearance = if (dockHeightPx > 0) {
                                    with(densityLocal) { dockHeightPx.toDp() } + navBarBottom() + DesignTokens.Layout.dockBottomMarginDp
                                } else {
                                    DesignTokens.Layout.dockHeightDp + navBarBottom() + DesignTokens.Layout.dockBottomMarginDp
                                }
                                HomeScreen(
                                    dockClearance = measuredDockClearance,
                                    onRaftBottom = { raftBottom = it },
                                    notices = {
                                        // 对着电视或投放设备时说的是它，不提音箱的事，同网页
                                        val toTv = activeOutput.kind == OutputKind.Tv || activeOutput.kind == OutputKind.Cast
                                        if (!toTv) HomeNotices(
                                            notices = homeNotices(voice, hideVoiceHint),
                                            onGo = { go ->
                                                app.haptics.lightTick()
                                                linkXiaomi = go == NoticeGo.LinkAccount
                                                pendingMoreSubPage = if (go == NoticeGo.Speakers) MoreSubPage.Speakers else MoreSubPage.Settings
                                                activeTab = RootTab.More
                                            },
                                            onDismiss = { openRootSheet(SheetRoute.HideVoiceHint) },
                                        )
                                    },
                                    playback = playback,
                                    lyrics = lyrics,
                                    lyricSource = words?.from.orEmpty(),
                                    lyricChosen = words != null && words.choice != "auto",
                                    lyricFailed = currentTrack != null && app.networkRepository.lyricsFailed(currentTrack.id),
                                    offsetFailed = currentTrack != null && app.networkRepository.offsetFailed(currentTrack.id),
                                    seekReason = seekBlockReason(activeOutput.kind, playback.isBuffering || playback.remotePhase == "resuming",
                                        playback.durationMs, when (activeOutput.kind) {
                                            OutputKind.Local -> app.playbackController.localSeekable
                                            OutputKind.XiaoAi -> liveSnapshot.onDeck(activeOutput.id)?.let { it.seek && it.runId > 0L } == true
                                            OutputKind.Tv, OutputKind.Cast -> app.playbackController.tvNow?.takeIf { it.device == activeOutput.id }?.seekable
                                        }),
                                    comments = comments,
                                    talk = talk,
                                    onRetryComments = { currentTrack?.let { app.networkRepository.retryCommentsForTrack(it) } },
                                    spectrum = homeSpectrum,
                                    activeOutput = activeOutput,
                                    simulation = simulation,
                                    performanceTier = performanceTier,
                                    onToggleFavorite = {
                                        app.haptics.lightTick()
                                        currentTrack?.let(favorite)
                                    },
                                    onOpenAddToPlaylist = {
                                        currentTrack?.let { openRootSheet(SheetRoute.AddToPlaylist(it)) }
                                    },
                                    onOpenQualitySheet = { openRootSheet(SheetRoute.Quality(currentTrack)) },
                                    onAdjustLyricOffset = { delta ->
                                        app.haptics.lightTick()
                                        app.playbackStore.adjustLyricOffset(delta)
                                        userEditedOffsetTrackId = currentTrack?.id
                                        userEditedOffsetSeq += 1
                                    },
                                    onResetLyricOffset = {
                                        app.haptics.lightTick()
                                        app.playbackStore.resetLyricOffset()
                                        userEditedOffsetTrackId = currentTrack?.id
                                        userEditedOffsetSeq += 1
                                    },
                                    onOpenQueueSheet = { openRootSheet(SheetRoute.Queue) },
                                    onOpenEqSheet = { openRootSheet(SheetRoute.Eq) },
                                    onOpenOutputSheet = {
                                        if (!listen) openPlaybackSheet()
                                        else {
                                            pendingLibraryRoute = app.playbackController.playlist?.takeIf { currentTrack != null }
                                                ?.let { LibraryRoute.PlaylistDetail(it) } ?: LibraryRoute.Root
                                            activeTab = RootTab.Library
                                        }
                                    },
                                    onOpenSwitchOutputSheet = openOutputSwitchSheet,
                                    onOpenCommentsSheet = { at -> openRootSheet(SheetRoute.Comments(at)) },
                                    onToggleCommentBubbles = {
                                        app.haptics.lightTick()
                                        app.playbackStore.toggleCommentBubbles()
                                    },
                                    onOpenHistorySheet = { openRootSheet(SheetRoute.History) },
                                    onOpenFlowPage = {
                                        app.haptics.lightTick()
                                        flowPick = liveSnapshot.onDeck(activeOutput.id)?.flowKey()
                                        flowPickKey += 1
                                        pendingMoreSubPage = MoreSubPage.Flow
                                        activeTab = RootTab.More
                                    },
                                    onWakeSpeaker = {
                                        app.haptics.mediumClick()
                                        app.playbackController.wakeRemoteSpeaker()
                                    },
                                    onVolumeChange = { app.playbackController.setVolume(it) },
                                    onCyclePlayMode = {
                                        app.haptics.lightTick()
                                        app.playbackController.cyclePlayMode()
                                    },
                                    onPrev = {
                                        app.haptics.mediumClick()
                                        app.playbackController.prevTrack()
                                    },
                                    onTogglePlayPause = {
                                        app.haptics.mediumClick()
                                        app.playbackController.togglePlayPause()
                                    },
                                    onNext = {
                                        app.haptics.mediumClick()
                                        app.playbackController.nextTrack()
                                    },
                                    onBeginScrub = { app.playbackStore.beginScrub(it) },
                                    onUpdateScrub = { app.playbackStore.updateScrub(it) },
                                    onCommitScrub = {
                                        app.haptics.lightTick()
                                        app.playbackController.seekTo(it)
                                    },
                                    onSeekToLyric = { lineStartMs ->
                                        if (lineStartMs >= 0L) {
                                            app.haptics.lightTick()
                                            app.playbackController.seekTo((lineStartMs - playback.lyricOffsetMs).coerceAtLeast(0L))
                                        }
                                    },
                                    onOpenSearch = { activeTab = RootTab.Search },
                                    onOpenSay = {
                                        pendingMoreSubPage = MoreSubPage.Say
                                        activeTab = RootTab.More
                                    },
                                    onOpenSearchQuery = { q ->
                                        if (q.isNotBlank()) pendingSearchQuery = q
                                        activeTab = RootTab.Search
                                    },
                                    onOpenLibrary = { pendingLibraryRoute = LibraryRoute.Root; activeTab = RootTab.Library },
                                    onOpenLibraryRoute = { route ->
                                        pendingLibraryRoute = route
                                        activeTab = RootTab.Library
                                    },
                                    onToggleTranslation = {
                                        app.haptics.lightTick()
                                        app.playbackStore.toggleTranslation()
                                    },
                                    topBarEnd = {
                                        if (activeTab == RootTab.Home && !serverConfig.isSandboxMode) UpdateHomeReminder(app)
                                    },
                                )
                            }
                        }

                        if (mountedTabs[RootTab.Library] == true) {
                            KeepAliveTabSlot(active = activeTab == RootTab.Library, constrainWidth = true) {
                                LibraryScreen(
                                    library = library,
                                    currentTrackId = currentTrack?.id,
                                    activeOutput = activeOutput,
                                    onOpenOutputSheet = openPlaybackSheet,
                                    onOpenSearch = { q ->
                                        if (q.isNotBlank()) pendingSearchQuery = q
                                        activeTab = RootTab.Search
                                    },
                                    onPlayTrack = {
                                        app.haptics.lightTick()
                                        app.playbackController.playTrack(it)
                                    },
                                    onPlayQueue = { tracks, idx ->
                                        app.haptics.mediumClick()
                                        app.playbackController.playQueue(tracks, idx)
                                    },
                                    onToggleFavorite = { app.repository.getTrack(it)?.let(favorite) },
                                    onPageChange = { libraryPage = it },
                                    onLibrarySettings = { pendingMoreSubPage = MoreSubPage.Settings; activeTab = RootTab.More },
                                    onToggleDownload = { app.repository.toggleDownload(it) },
                                    pendingRoute = pendingLibraryRoute,
                                    pendingOrigin = previousTab[0].takeUnless { it == RootTab.Library },
                                    onReturnToTab = { activeTab = it },
                                    onConsumePendingRoute = { pendingLibraryRoute = null },
                                )
                            }
                        }

                        if (mountedTabs[RootTab.Charts] == true) {
                            KeepAliveTabSlot(active = activeTab == RootTab.Charts, constrainWidth = true) {
                                ChartsScreen(
                                    currentTrackId = currentTrack?.id,
                                    boardsProvider = { platform -> app.repository.getCharts(platform) },
                                    onPlayTrack = {
                                        app.haptics.lightTick()
                                        app.playbackController.playTrack(it)
                                    },
                                    onEnqueueNext = {
                                        app.haptics.lightTick()
                                        app.playbackStore.enqueueNext(it)
                                    },
                                    onOpenPlaylist = { created ->
                                        pendingLibraryRoute = LibraryRoute.PlaylistDetail(created.guid.ifBlank { created.id }, created)
                                        activeTab = RootTab.Library
                                    },
                                    onSearchTrack = { q ->
                                        if (q.isNotBlank()) pendingSearchQuery = q
                                        activeTab = RootTab.Search
                                    },
                                )
                            }
                        }

                        if (mountedTabs[RootTab.Search] == true) {
                            KeepAliveTabSlot(active = activeTab == RootTab.Search, constrainWidth = true) {
                                SearchScreen(
                                    library = library,
                                    currentTrackId = currentTrack?.id,
                                    activeOutput = activeOutput,
                                    onlineSearchProvider = { q -> app.repository.getOnlineSearchResults(q) },
                                    onOpenOutputSheet = { openRootSheet(if (listen) SheetRoute.History else SheetRoute.Output) },
                                    onPlayTrack = {
                                        app.haptics.lightTick()
                                        app.playbackController.playTrack(it)
                                    },
                                    onEnqueueNext = {
                                        app.haptics.lightTick()
                                        app.playbackStore.enqueueNext(it)
                                    },
                                    initialQuery = pendingSearchQuery,
                                    onConsumeInitialQuery = { pendingSearchQuery = "" },
                                    onOpenArtist = { artist ->
                                        val matched = if (library.trackCount != null) artist else library.artists.firstOrNull {
                                            it.id == artist.id || it.name.equals(artist.name, ignoreCase = true)
                                        }
                                        if (matched != null) {
                                            pendingLibraryRoute = LibraryRoute.ArtistDetail(matched.id, matched)
                                            activeTab = RootTab.Library
                                            true
                                        } else false
                                    },
                                    onOpenAlbum = { album ->
                                        val matched = if (library.trackCount != null) album else library.albums.firstOrNull {
                                            it.id == album.id || (it.title.equals(album.title, ignoreCase = true) && it.artist.equals(album.artist, ignoreCase = true))
                                        }
                                        if (matched != null) {
                                            pendingLibraryRoute = LibraryRoute.AlbumDetail(matched.id, matched)
                                            activeTab = RootTab.Library
                                            true
                                        } else false
                                    },
                                    onOpenOnlineShelf = { shelf ->
                                        pendingLibraryRoute = LibraryRoute.OnlineShelfDetail(shelf)
                                        activeTab = RootTab.Library
                                    },
                                )
                            }
                        }

                        if (mountedTabs[RootTab.More] == true) {
                            KeepAliveTabSlot(active = activeTab == RootTab.More, constrainWidth = true) {
                                MoreScreen(
                                    themePreset = themePreset,
                                    themeMode = themeMode,
                                    performanceTier = performanceTier,
                                    serverConfig = serverConfig,
                                    routeStatus = routeStatus,
                                    discoveredServers = discoveredServers,
                                    simulation = simulation,
                                    cacheUsedMb = library.cacheUsedMb,
                                    onSelectTheme = {
                                        app.haptics.lightTick()
                                        app.setThemePreset(it, keepSystemModeIfMatched = true, systemDark = systemDark)
                                    },
                                    onSelectPerformanceTier = { app.setPerformanceTier(it) },
                                    onUpdateServerConfig = { app.updateServerConfig(it) },
                                    onRunRouteProbe = { scope.launch { app.probeRoute() } },
                                    onStartDiscovery = { app.serverDiscovery.startDiscovery() },
                                    onOpenEqSheet = { openRootSheet(SheetRoute.Eq) },
                                    onOpenQualitySheet = { openRootSheet(SheetRoute.Quality(currentTrack)) },
                                    onUpdateSimulation = { app.repository.updateSimulation(it) },
                                    localPlayerMode = currentMe.isLocalPlayer,
                                    pendingSubPage = pendingMoreSubPage,
                                    onConsumePendingSubPage = { pendingMoreSubPage = null },
                                    needsAttention = voice.needsAttention,
                                    linkXiaomi = linkXiaomi,
                                    flowPick = flowPick,
                                    flowPickKey = flowPickKey,
                                    onLinkXiaomi = { linkXiaomi = it },
                                    onHome = { moreVisits += 1; flowPick = null },
                                    onGoTab = { activeTab = it },
                                )
                            }
                        }
                    }
                    }
                }

                // 非「此刻」页底部柔和渐变暗场承托：随 Tab 切换丝滑淡入淡出
                AnimatedVisibility(
                    visible = activeTab != RootTab.Home,
                    enter = fadeIn(tween(240, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(180, easing = FastOutSlowInEasing)),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    BottomGlassScrim()
                }

                // 底部浮动区域：1:1 复刻 Dock.tsx + app.css:1173-1191 滚动收缩变形融合逻辑
                val foldProgress by animateFloatAsState(
                    targetValue = if (dockFolded) 1f else 0f,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 360f),
                    label = "DockFoldProgress",
                )
                val safeFold = foldProgress.coerceIn(0f, 1f)
                val maxDockRowWidth = DesignTokens.Layout.updateGateMaxWidthDp +
                    DesignTokens.Layout.dockHeightDp + DesignTokens.Layout.controlSecondaryIconDp
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .onSizeChanged { bottomBarPx = it.height }
                        .widthIn(max = maxDockRowWidth)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(
                            start = DesignTokens.Layout.dockHorizontalMarginDp,
                            end = DesignTokens.Layout.dockHorizontalMarginDp,
                            bottom = DesignTokens.Layout.dockBottomMarginDp,
                        ),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Box(modifier = Modifier.onSizeChanged { dockHeightPx = it.height }) {
                        FloatingLiquidDock(
                            activeTab = activeTab,
                            attention = voice.needsAttention,
                            folded = dockFolded,
                            foldProgress = safeFold,
                            onExpandDock = {
                                app.haptics.lightTick()
                                dockSmall = false
                            },
                            onHoverHaptic = { app.haptics.lightTick() },
                            onSelectTab = { next ->
                                app.haptics.lightTick()
                                dockSmall = false
                                activeTab = next
                            },
                        )
                    }

                    if (batch != null) {
                        val rise = remember(batch) { Animatable(if (android.animation.ValueAnimator.areAnimatorsEnabled()) 0f else 1f) }
                        LaunchedEffect(batch) { rise.animateTo(1f, tween(500, easing = FastOutSlowInEasing)) }
                        Box(Modifier.padding(bottom = DesignTokens.Layout.nowBarBottomOffsetDp).graphicsLayer {
                            translationY = size.height * (1f - rise.value)
                            alpha = rise.value
                        }) {
                            BatchActionBar(batch)
                        }
                    } else AnimatedVisibility(
                        visible = activeTab != RootTab.Home && currentTrack != null,
                        enter = fadeIn(tween(220)) + slideInVertically(
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
                        ) { it / 2 },
                        exit = fadeOut(tween(170)) + slideOutVertically(
                            animationSpec = tween(180, easing = FastOutSlowInEasing),
                        ) { it / 2 },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    ) {
                        if (currentTrack != null) {
                            val nowBarBottom = lerp(
                                DesignTokens.Layout.nowBarBottomOffsetDp,
                                DesignTokens.Layout.trackCoverRadiusDp - DesignTokens.Layout.dockCapsulePaddingDp / 2,
                                safeFold,
                            ).coerceAtLeast(0.dp)
                            val nowBarHorizInset = lerp(
                                DesignTokens.Layout.dockCapsulePaddingDp * 0,
                                DesignTokens.Layout.trackCoverSizeDp + DesignTokens.Layout.playerCoverRadiusDp,
                                safeFold,
                            ).coerceAtLeast(0.dp)
                            MiniNowBar(
                                playback = playback,
                                activeOutput = activeOutput,
                                folded = dockFolded,
                                foldProgress = safeFold,
                                modifier = Modifier.padding(
                                    start = nowBarHorizInset,
                                    end = nowBarHorizInset,
                                    bottom = nowBarBottom,
                                ),
                                onExpandToHome = {
                                    app.haptics.lightTick()
                                    dockSmall = false
                                    activeTab = RootTab.Home
                                },
                                canSwitch = outputs.any { it.id != playback.outputTargetId && (it.kind == OutputKind.Local || it.isOnline) } &&
                                    playback.canMoveFrom(activeOutput, liveSnapshot, serverConfig.isSandboxMode),
                                onOpenOutput = if (listen) openPlaybackSheet else openOutputSwitchSheet,
                                onPrev = {
                                    app.haptics.lightTick()
                                    app.playbackController.prevTrack()
                                },
                                onTogglePlayPause = {
                                    app.haptics.mediumClick()
                                    app.playbackController.togglePlayPause()
                                },
                                onNext = {
                                    app.haptics.lightTick()
                                    app.playbackController.nextTrack()
                                },
                            )
                        }
                    }
                }
                }

                // 真多级弹窗栈：最顶层永远只渲染唯一一个 GlassBottomSheet，绝不出现双层叠糊
                BackHandler(enabled = isForeground && activeTab == RootTab.Home && sheetStack.isEmpty()) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (backAt?.let { now - it < 2_000L } == true) {
                        backAt = null
                        view.context.findActivity()?.moveTaskToBack(true)
                    } else {
                        backAt = now
                        android.widget.Toast.makeText(view.context, "再按一次返回桌面", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                // 后登记的先收到返回键：打开时才登记，排在页面的多选前面
                if (sheetStack.isNotEmpty()) BackHandler { popSheet() }
                val displayRoute = currentSheetRoute ?: lastRenderedRoute
                val sheetTitle = when (displayRoute) {
                    is SheetRoute.Experience -> "使用模式"
                    is SheetRoute.PlaybackMembers -> "成员播放权限"
                    is SheetRoute.PlayerSettings -> "播放设置"
                    is SheetRoute.Sound -> "音质与音效"
                    is SheetRoute.Sleep -> "睡眠定时"
                    is SheetRoute.Account -> "我的账号"
                    is SheetRoute.Downloads -> "我的下载"
                    is SheetRoute.Queue -> "播放列表"
                    is SheetRoute.Eq -> "均衡器"
                    is SheetRoute.Quality -> "换个版本"
                    is SheetRoute.Comments -> "热评"
                    is SheetRoute.Output -> if (sheetStack.size > 1) "播放到" else "播放设备"
                    is SheetRoute.SwitchOutput -> "切换输出"
                    is SheetRoute.Theme -> "外观"
                    is SheetRoute.HideVoiceHint -> "关闭语音提示"
                    is SheetRoute.History -> if (listen) "最近播放" else "点歌记录"
                    is SheetRoute.TrackMenu -> displayRoute.track.title
                    is SheetRoute.AddToPlaylist -> displayRoute.write.title ?: "把《${displayRoute.track.title}》加入"
                    is SheetRoute.CreatePlaylist -> createPlaylistTitle(library.playlistSources)
                    is SheetRoute.RecordDetail -> "这条点歌"
                    null -> ""
                }
                val sheetSubtitle = when (displayRoute) {
                    is SheetRoute.TrackMenu -> if (displayRoute.entryStart != null || displayRoute.searchOnline != null) null else listOf(
                        displayRoute.track.artist,
                        formatTrackDurationText(displayRoute.track.durationMs),
                    ).filter { it.isNotBlank() }.joinToString("　")
                    else -> null
                }
                val sheetHeaderAction: (@Composable () -> Unit)? = if (displayRoute is SheetRoute.Eq) {
                    {
                        EqSheetHeaderAction(
                            enabled = eqState.enabled,
                            bypassed = eqState.bypassed,
                            onToggleBypass = {
                                app.haptics.lightTick()
                                app.audioDsp.toggleBypass()
                            },
                            onResetFlat = {
                                app.haptics.lightTick()
                                app.audioDsp.resetFlat()
                            },
                            onToggleEnabled = { app.audioDsp.setEnabled(it) },
                        )
                    }
                } else {
                    null
                }

                GlassBottomSheet(
                    visible = sheetStack.isNotEmpty() && displayRoute != null,
                    title = sheetTitle,
                    subtitle = sheetSubtitle,
                    subtitleMaxLines = 2,
                    onDismiss = { if (listen || displayRoute == SheetRoute.PlaybackMembers) popSheet() else clearSheets() },
                    headerAction = sheetHeaderAction,
                    showBack = sheetStack.size > 1,
                    bodyPadding = when (displayRoute) {
                        SheetRoute.Queue, SheetRoute.Output, SheetRoute.SwitchOutput -> DesignTokens.Layout.spaceLgDp
                        else -> DesignTokens.Layout.gutterDp
                    },
                    onBack = {
                        app.haptics.lightTick()
                        popSheet()
                    },
                ) {
                    if (displayRoute != null) {
                        AnimatedContent(
                            targetState = displayRoute,
                            transitionSpec = {
                                if (stackTransitionDirection >= 0) {
                                    (fadeIn() + slideInHorizontally { it / 6 }) togetherWith
                                        (fadeOut() + slideOutHorizontally { -it / 6 })
                                } else {
                                    (fadeIn() + slideInHorizontally { -it / 6 }) togetherWith
                                        (fadeOut() + slideOutHorizontally { it / 6 })
                                }
                            },
                            label = "SheetStackContent",
                        ) { route ->
                            when (route) {
                                is SheetRoute.Experience -> ExperienceSheetContent(
                                    app = app,
                                    me = currentMe,
                                    onSaved = { activeTab = RootTab.Home; clearSheets() },
                                    onOpenMembers = { pushSheet(SheetRoute.PlaybackMembers) },
                                    onDismiss = { popSheet() },
                                )
                                is SheetRoute.PlaybackMembers -> PlaybackMembersSheetContent(
                                    app = app,
                                    locked = { editingMembers = it },
                                )
                                SheetRoute.PlayerSettings, SheetRoute.Sound, SheetRoute.Sleep, SheetRoute.Account,
                                SheetRoute.Downloads -> PlayerPanel(app, route, ::pushSheet, ::popSheet)
                                is SheetRoute.Queue -> QueueSheetContent(
                                    resetKey = route,
                                    playback = playback,
                                    outputName = if (listen) "" else activeOutput.name,
                                    playlistName = playback.remoteQueueListName.ifBlank { currentTrack?.sourcePlatform.orEmpty() },
                                    outputTarget = activeOutput,
                                    onDismiss = { clearSheets() },
                                    onSelectIndex = { idx ->
                                        app.haptics.lightTick()
                                        app.playbackController.selectQueueIndex(idx)
                                    },
                                    onMoveItem = { from, to ->
                                        app.haptics.lightTick()
                                        app.playbackStore.moveQueueItem(from, to)
                                    },
                                    onRemoveItem = { idx ->
                                        app.haptics.lightTick()
                                        app.playbackController.removeQueueItem(idx)
                                    },
                                    onKeepCurrentOnly = {
                                        app.haptics.lightTick()
                                        app.playbackStore.keepCurrentOnly()
                                    },
                                    onStopPlayback = {
                                        app.haptics.mediumClick()
                                        if (listen) {
                                            app.playbackController.stopAndClear()
                                            clearSheets()
                                        } else if (activeOutput.kind != com.trackferry.nativeapp.model.OutputKind.Local) {
                                            app.playbackController.stopRemoteSpeaker()
                                        } else {
                                            app.playbackController.stopLocalPlayback()
                                        }
                                    },
                                )

                                is SheetRoute.TrackMenu -> TrackMenuSheetContent(
                                    track = route.track,
                                    entryMenu = route.entryStart != null || route.searchOnline != null,
                                    searchOnline = route.searchOnline,
                                    targets = outputs,
                                    playback = playback,
                                    liveSnapshot = liveSnapshot,
                                    onDismiss = { clearSheets() },
                                    onSelectTarget = { id ->
                                        app.haptics.lightTick()
                                        if (id != playback.outputTargetId) app.playbackController.selectOutputForControl(id)
                                    },
                                    onPlayNow = { track ->
                                        app.haptics.mediumClick()
                                        route.entryStart?.invoke() ?: app.playbackController.playTrack(track)
                                    },
                                    onPlayNext = { enqueueFromMenu(it, next = true) },
                                    onAddToTail = { enqueueFromMenu(it, next = false) },
                                    onAddToPlaylist = { track ->
                                        app.haptics.lightTick()
                                        openRootSheet(SheetRoute.AddToPlaylist(track))
                                    },
                                    onWatchMv = { track ->
                                        app.haptics.lightTick()
                                        mvEntry.watch(track)
                                    },
                                    onToggleFavorite = { track ->
                                        if (sheetStack.lastOrNull() === route) {
                                            app.haptics.lightTick()
                                            favorite(track)
                                        }
                                    },
                                    onOpenVersions = {
                                        app.haptics.lightTick()
                                        pushSheet(SheetRoute.Quality(route.track))
                                    },
                                    fromPlaylistName = route.fromPlaylistName,
                                    onRemoveFromPlaylist = route.removeEntry,
                                    onAcquireEntry = { track ->
                                        if (sheetStack.lastOrNull() === route) acquireEntry(track)
                                    },
                                    onSearchTrack = { t ->
                                        pendingSearchQuery = if (route.searchOnline == true) t.artist else "${t.title} ${t.artist}".trim()
                                        activeTab = RootTab.Search
                                    },
                                    onViewAlbum = { t ->
                                        val matched = library.albums.firstOrNull { it.id == t.albumId }
                                            ?: app.networkRepository.findAlbum(t.albumId)
                                            ?: library.albums.firstOrNull { it.title == t.album && it.artist == t.artist }
                                        pendingLibraryRoute = if (matched != null) LibraryRoute.AlbumDetail(matched.id, matched) else LibraryRoute.AlbumsCatalog
                                        activeTab = RootTab.Library
                                    },
                                    onViewArtist = { t ->
                                        val matched = library.artists.firstOrNull { it.name.equals(t.artist, ignoreCase = true) }
                                        pendingLibraryRoute = LibraryRoute.ArtistDetail(matched?.id ?: "art-${kotlin.math.abs(t.artist.hashCode())}", matched, t.artist)
                                        activeTab = RootTab.Library
                                    },
                                )

                                is SheetRoute.HideVoiceHint -> HideVoiceHintContent(
                                    onCancel = { popSheet() },
                                    onHide = { forever ->
                                        hideVoiceHint = true
                                        if (forever) app.preferences.saveHideVoiceHint()
                                        clearSheets()
                                    },
                                )
                                is SheetRoute.Theme -> ThemeSheetContent(
                                    resetKey = route,
                                    themeMode = themeMode,
                                    lightPreset = lightPreset,
                                    darkPreset = darkPreset,
                                    currentPreset = themePreset,
                                    onSelectMode = { nextMode ->
                                        app.haptics.lightTick()
                                        app.setThemeMode(nextMode, systemDark = systemDark)
                                    },
                                    onSelectPreset = { next ->
                                        app.haptics.lightTick()
                                        app.setThemePreset(next, keepSystemModeIfMatched = true, systemDark = systemDark)
                                    },
                                )

                                is SheetRoute.Eq -> EqSheetContent(
                                    eqState = eqState,
                                    onSelectPreset = {
                                        app.haptics.lightTick()
                                        app.audioDsp.selectPreset(it)
                                    },
                                    onBandChange = { idx, gain -> app.audioDsp.updateBandGain(idx, gain) },
                                    onPreampChange = { app.audioDsp.setPreampDb(it) },
                                    onAutoPreampChange = {
                                        app.haptics.lightTick()
                                        app.audioDsp.setAutoPreamp(it)
                                    },
                                    onBassBoostChange = { app.audioDsp.setBassBoost(it) },
                                    onStereoWidthChange = { app.audioDsp.setStereoWidth(it) },
                                    onBalanceChange = { app.audioDsp.setBalance(it) },
                                )

                                is SheetRoute.Quality -> {
                                    val targetTrack = route.track ?: currentTrack
                                    QualitySheetContent(
                                        currentTier = playback.qualityTier,
                                        currentTrack = targetTrack,
                                        local = playback.outputTargetId == "local",
                                        onSelectTier = { tier ->
                                            app.haptics.lightTick()
                                            app.setCurrentRouteQuality(tier, applyImmediately = true)
                                            if (sheetStack.size > 1) popSheet() else clearSheets()
                                        },
                                        onSelectVersion = if (targetTrack == null || targetTrack.id != currentTrack?.id) null else { ver ->
                                            app.haptics.lightTick()
                                            val base = targetTrack
                                            val activeBaseUrl = app.activeBaseUrl()
                                            val qualityKey = playback.qualityTier.key
                                            val nextId = when {
                                                ver.trackId > 0L -> ver.trackId.toString()
                                                ver.onlineKey.isNotBlank() -> ver.onlineKey
                                                else -> error("这份版本没有可用的歌曲编号")
                                            }
                                            val streamRef = when {
                                                ver.trackId > 0L -> ver.trackId.toString()
                                                ver.onlineKey.isNotBlank() -> if (ver.onlineKey.startsWith("online:")) ver.onlineKey else "online:${ver.onlineKey}"
                                                else -> app.networkRepository.streamRefForTrackId(base.id)
                                            }
                                            val nextStream = if (activeBaseUrl.isNotBlank()) {
                                                app.apiService.streamUrl(activeBaseUrl, streamRef, qualityKey, ver.title.ifBlank { base.title }, ver.artist.ifBlank { base.artist })
                                            } else base.streamUrl
                                            val switched = base.copy(
                                                id = nextId,
                                                title = ver.title.ifBlank { base.title },
                                                artist = ver.artist.ifBlank { base.artist },
                                                album = ver.album.ifBlank { base.album },
                                                durationMs = ver.durationMs.takeIf { it > 0L } ?: base.durationMs,
                                                sourceKey = com.trackferry.nativeapp.network.ClientApiService.normalizeSourceKey(ver.source),
                                                sourcePlatform = ver.label,
                                                qualityLabel = ver.tech,
                                                origin = ver.origin,
                                                streamUrl = nextStream,
                                            )
                                            app.playbackController.switchVersion(base, switched, activeOutput)
                                            if (sheetStack.lastOrNull() == route) clearSheets()
                                        },
                                    )
                                }

                                is SheetRoute.Comments -> CommentsSheetContent(
                                    resetKey = route,
                                    trackTitle = currentTrack?.title.orEmpty(),
                                    trackArtist = currentTrack?.artist.orEmpty(),
                                    trackOnlineKey = currentTrack?.let { t ->
                                        if (t.id.toLongOrNull() == null) t.id.removePrefix("online:") else null
                                    },
                                    startId = route.at,
                                    comments = comments,
                                )

                                is SheetRoute.History -> if (listen) ListeningHistory(app, close = ::popSheet,
                                    library = { clearSheets(); pendingLibraryRoute = LibraryRoute.Root; activeTab = RootTab.Library }) else HistorySheetContent(
                                    history = playHistory,
                                    state = historyState,
                                    targets = outputs,
                                    voice = voice,
                                    liveSnapshot = liveSnapshot,
                                    onSelectEntry = { entry ->
                                        app.haptics.lightTick()
                                        pushSheet(SheetRoute.RecordDetail(entry))
                                    },
                                )

                                is SheetRoute.RecordDetail -> RecordDetailSheetContent(
                                    entry = route.entry,
                                    targets = outputs,
                                    playback = playback,
                                    liveSnapshot = liveSnapshot,
                                    onReplay = { entry, target ->
                                        app.haptics.mediumClick()
                                        val track = withContext(Dispatchers.IO) { app.repository.getTrack(entry.trackId) }
                                            ?: entry.replayTrack()
                                        if (target.kind == OutputKind.Local) {
                                            app.playbackController.replayLocal(track)
                                        } else {
                                            check(!app.switchingRepository.isSandboxMode()) { "无法连接到播放设备" }
                                            check(app.networkRepository.handoffToRemote(target, listOf(track), 0, 0L, drift = true)
                                                .getOrThrow()) { "播放设备没有确认" }
                                            app.playbackStore.showSuccess("已送往 ${target.name}")
                                        }
                                        if (sheetStack.lastOrNull() == route) clearSheets()
                                    },
                                    onOpenFlow = if (!listen && currentMe.canSettings) { entry ->
                                        app.haptics.lightTick()
                                        flowPick = if (entry.commandId > 0L) "c${entry.commandId}" else "r${entry.runId}"
                                        flowPickKey += 1
                                        pendingMoreSubPage = MoreSubPage.Flow
                                        activeTab = RootTab.More
                                        clearSheets()
                                    } else null,
                                    onSearchEntry = { entry ->
                                        pendingSearchQuery = listOf(entry.title, entry.artist).filter { it.isNotBlank() && it != "语音点歌" }.joinToString(" ")
                                        activeTab = RootTab.Search
                                        clearSheets()
                                    },
                                )

                                is SheetRoute.Output -> if (!listen) {
                                    LaunchedEffect(route) {
                                        if (!app.switchingRepository.isSandboxMode()) {
                                            app.networkRepository.refreshOutputs()
                                        }
                                    }
                                    OutputSheetContent(
                                        targets = outputs,
                                        activeTargetId = playback.outputTargetId,
                                        volume = playback.volume,
                                        currentTrack = currentTrack,
                                        isPlaying = playback.isPlaying,
                                        liveSnapshot = liveSnapshot,
                                        onSelectTarget = { targetId ->
                                            app.haptics.lightTick()
                                            // 点击设备行切换查看/控制目标（1:1 对齐 SpeakerChip），不强行覆盖别处正在播的队列
                                            app.playbackController.selectOutputForControl(targetId)
                                            if (sheetStack.size > 1) popSheet() else clearSheets()
                                        },
                                        onVolumeChange = { app.playbackController.setVolume(it) },
                                    )
                                }

                                is SheetRoute.SwitchOutput -> if (!listen) {
                                    LaunchedEffect(route) {
                                        if (!app.switchingRepository.isSandboxMode()) {
                                            app.networkRepository.refreshOutputs()
                                        }
                                    }
                                    SwitchOutputSheetContent(
                                        targets = outputs,
                                        activeTargetId = playback.outputTargetId,
                                        onSwitchTo = { targetId, onStage ->
                                            app.haptics.mediumClick()
                                            if (app.playbackStore.state.value.isBuffering) {
                                                Result.failure(IllegalStateException("正在缓冲，请稍后再切换输出"))
                                            } else {
                                                switchingOutput = true
                                                try {
                                                    app.playbackController.switchOutputTo(targetId, onStage)
                                                } finally {
                                                    switchingOutput = false
                                                }
                                            }
                                        },
                                        onCompleted = { targetName ->
                                            clearSheets()
                                            // 失败，或带着“放回”的提示，都不盖掉
                                            if (app.playbackStore.state.value.notice.let { it == null || !it.failed && it.action == null }) {
                                                app.playbackStore.showSuccess("已切换至 $targetName")
                                            }
                                        },
                                        onFailed = { msg ->
                                            clearSheets()
                                            app.playbackStore.setErrorMessage(msg)
                                        },
                                    )
                                }

                                is SheetRoute.AddToPlaylist -> AddToPlaylistSheetContent(
                                    write = route.write,
                                    isOpen = { sheetStack.lastOrNull() === route },
                                    playlists = library.playlists,
                                    track = route.track,
                                    onPickPlaylist = { plId ->
                                        app.haptics.lightTick()
                                        scope.launch {
                                            runCatching { app.repository.addTrackToPlaylist(plId, route.track.id) }
                                                .onSuccess { clearSheets() }
                                                .onFailure { app.playbackStore.setErrorMessage(it.message ?: "加入歌单失败") }
                                        }
                                    },
                                    onOpenCreatePlaylist = {
                                        app.haptics.lightTick()
                                        pushSheet(SheetRoute.CreatePlaylist(pendingTrack = route.track))
                                    },
                                    onCompleted = { msg ->
                                        app.haptics.lightTick()
                                        clearSheets()
                                        app.playbackStore.showSuccess(msg)
                                    },
                                )

                                is SheetRoute.CreatePlaylist -> NewPlaylistForm(
                                    sources = library.playlistSources,
                                    initial = route.initial,
                                    adding = route.pendingTrack != null,
                                    write = route.write,
                                    isOpen = { sheetStack.lastOrNull() === route },
                                    onCancel = { app.haptics.lightTick(); popSheet() },
                                    onCreated = { created ->
                                        val open = sheetStack.lastOrNull() === route
                                        if (open) clearSheets()
                                        if (route.pendingTrack == null && !open) {
                                            app.playbackStore.showSuccess("歌单「${created.name}」已创建")
                                        } else if (route.pendingTrack == null) {
                                            pendingLibraryRoute = LibraryRoute.PlaylistDetail(created.id)
                                        } else {
                                            // 仅沙盒从加歌页另开新建抽屉。联网时表单直接复用上层的写入结果。
                                            app.writeScope.launch {
                                                playbackResult { app.sandboxRepository.addTrackToPlaylist(created.id, route.pendingTrack.id) }
                                                    .onFailure { app.playbackStore.setErrorMessage("歌单已创建，加歌失败。${it.message.orEmpty()}") }
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

            }
            Box(Modifier.fillMaxSize()) {
                MvHostLayer(
                    mv = app.mv,
                    showComments = playback.showCommentBubbles,
                    onToggleComments = {
                        app.haptics.lightTick()
                        app.playbackStore.toggleCommentBubbles()
                    },
                    onRetryComments = { mvTrack ->
                        if (!app.switchingRepository.isSandboxMode()) {
                            app.networkRepository.retryCommentsForTrack(mvTrack)
                        }
                    },
                    talkStateFor = { mvTrack ->
                        remember(mvTrack.id, mvTrack.title, mvTrack.artist, dataRevision, serverConfig.isSandboxMode) {
                            if (app.switchingRepository.isSandboxMode()) {
                                val list = app.repository.getComments(mvTrack.id)
                                if (list.isNotEmpty()) {
                                    com.trackferry.nativeapp.model.TalkUiState(
                                        status = com.trackferry.nativeapp.model.TalkLoadStatus.Ready,
                                        items = list,
                                        off = false,
                                        total = list.size.toLong(),
                                    )
                                } else {
                                    com.trackferry.nativeapp.model.TalkUiState(
                                        status = com.trackferry.nativeapp.model.TalkLoadStatus.Empty,
                                    )
                                }
                            } else {
                                app.networkRepository.getCommentsStateForTrack(mvTrack)
                            }
                        }
                    },
                    canManageTrack = { mvEntry.canManage(it) },
                    pickerTrack = mvPickerTrack,
                    onOpenPicker = { mvPickerTrack = it },
                    onClosePicker = { mvPickerTrack = null },
                    onPickerToast = { app.playbackStore.showSuccess(it) },
                    fitCover = mvFitCover,
                    onFitCoverChange = { cover ->
                        mvFitCover = cover
                        app.preferences.saveMvFitCover(cover)
                    },
                    inPictureInPicture = isInPictureInPicture,
                )

                // 与抽屉同层，按实际测得的底栏高度避开导航、迷你播放器或多选条。
                playback.notice?.let { notice ->
                    BottomNotice(
                        notice = notice,
                        onDismiss = { app.playbackStore.dismissNotice(notice) },
                        modifier = Modifier.align(Alignment.BottomCenter).zIndex(20f)
                            .imePadding().padding(bottom = with(densityLocal) { bottomBarPx.toDp() }),
                    )
                }
                // 系统 SplashScreen 退场后直接落入真实水幕舞台，不再叠二次人造开屏避免图片闪烁
            }
        }
    }
}

private var hasPlayedLaunchSplash: Boolean = false

@Composable
private fun TrackFerryLaunchSplash() {
    var visible by remember { mutableStateOf(!hasPlayedLaunchSplash) }
    if (!visible) return

    val palette = LocalPalette.current
    val fishScale = remember { Animatable(0.76f) }
    val fishAlpha = remember { Animatable(0f) }
    val rippleProgress = remember { Animatable(0f) }
    val wordmarkProgress = remember { Animatable(0f) }
    val exitProgress = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        hasPlayedLaunchSplash = true
        // 阶段 1（0–420ms）：锦鲤弹性跃出水面 + 三层同心青金涟漪扩散 + 字标柔光浮现
        launch {
            fishAlpha.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
        }
        launch {
            fishScale.animateTo(1f, spring(dampingRatio = 0.64f, stiffness = 360f))
        }
        launch {
            rippleProgress.animateTo(1f, tween(760, easing = FastOutSlowInEasing))
        }
        launch {
            delay(130L)
            wordmarkProgress.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
        }
        delay(540L)
        // 阶段 2（540–860ms）：水幕轻柔上浮放大并溶入真实主舞台，零生硬切换
        exitProgress.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
        visible = false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(50f)
            .graphicsLayer {
                val ex = exitProgress.value
                alpha = (1f - ex).coerceIn(0f, 1f)
                val sc = 1f + ex * 0.055f
                scaleX = sc
                scaleY = sc
            },
        contentAlignment = Alignment.Center,
    ) {
        // 背景水墨渐变 + 三层同心水波涟漪（全 Canvas 绘制，零重组）
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(
                    0.0f to palette.waterTop,
                    0.55f to palette.waterBot,
                    1.0f to palette.bg,
                ),
            )
            val centerPt = Offset(size.width * 0.5f, size.height * 0.46f)
            val baseR = size.minDimension * 0.14f
            // 居中柔和湖青光晕
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.teal.copy(alpha = if (palette.isDark) 0.22f else 0.18f),
                        palette.stone.copy(alpha = if (palette.isDark) 0.08f else 0.06f),
                        palette.bg.copy(alpha = 0f),
                    ),
                    center = centerPt,
                    radius = baseR * 3.1f,
                ),
                radius = baseR * 3.1f,
                center = centerPt,
            )

            // 三道错峰同心涟漪向外扩散消散
            val rp = rippleProgress.value
            for (ring in 0 until 3) {
                val localP = ((rp - ring * 0.14f) / 0.72f).coerceIn(0f, 1f)
                if (localP > 0.01f && localP < 0.99f) {
                    val radius = baseR * (0.72f + localP * 2.55f)
                    val ringAlpha = (1f - localP) * (1f - localP) * (if (palette.isDark) 0.42f else 0.34f)
                    val ringColor = if (ring == 1) palette.peach else palette.teal
                    drawCircle(
                        color = ringColor.copy(alpha = ringAlpha),
                        radius = radius,
                        center = centerPt,
                        style = Stroke(width = (DesignTokens.Glass.borderWidth.toPx() * (2.2f - localP)).coerceAtLeast(1f)),
                    )
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.graphicsLayer {
                translationY = -DesignTokens.Layout.dockHeightDp.toPx() * 0.45f
            },
        ) {
            Image(
                painter = com.trackferry.nativeapp.core.rememberBrandMarkPainter(),
                contentDescription = "TrackFerry",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(DesignTokens.Layout.playerCoverDp)
                    .graphicsLayer {
                        val s = fishScale.value
                        scaleX = s
                        scaleY = s
                        alpha = fishAlpha.value
                        rotationZ = (1f - s) * -18f
                        translationY = (1f - fishAlpha.value) * DesignTokens.Layout.gutterDp.toPx()
                    },
            )
            Spacer(Modifier.height(DesignTokens.Layout.gutterDp))
            Image(
                painter = painterResource(id = R.drawable.brand_wordmark),
                contentDescription = "TrackFerry",
                contentScale = ContentScale.Fit,
                colorFilter = ColorFilter.tint(palette.inkBright),
                modifier = Modifier
                    .height(DesignTokens.Layout.dockLensRadiusDp)
                    .graphicsLayer {
                        val wp = wordmarkProgress.value
                        alpha = wp
                        translationY = (1f - wp) * DesignTokens.Layout.dockBottomMarginDp.toPx()
                    },
            )
            Spacer(Modifier.height(DesignTokens.Layout.trackCoverRadiusDp))
            Text(
                text = "渡歌入耳",
                color = palette.ink2,
                fontSize = DesignTokens.TypeSize.caption,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.graphicsLayer {
                    val wp = wordmarkProgress.value
                    alpha = wp * 0.85f
                    translationY = (1f - wp) * DesignTokens.Layout.dockBottomMarginDp.toPx()
                },
            )
        }
    }
}

/**
 * 底部液态玻璃浮动 Dock + 右侧独立 62dp 圆形搜索球（严格对齐 PWA 参照图 + `jelly.ts` 5 弹簧果冻物理）：
 * - 支持点按切换，更支持手指按住胶囊左右横滑实时拖动水滴透镜；
 * - 透镜经过哪个 Tab 图标就弹性放大上浮，越界拖拽触发胶囊整体果冻形变；
 * - 运动态叠加左青 `#8FC9DC` / 右桃 `#FFC2A4` 光学色散边缘高光。
 */
@Composable
internal fun FloatingLiquidDock(
    activeTab: RootTab,
    onHoverHaptic: () -> Unit,
    onSelectTab: (RootTab) -> Unit,
    folded: Boolean = false,
    foldProgress: Float = 0f,
    onExpandDock: () -> Unit = {},
    /** 小米账号要处理：“更多”上点一个点。 */
    attention: Boolean = false,
) {
    val palette = LocalPalette.current
    val density = LocalDensity.current
    val mainTabs = remember { listOf(RootTab.Home, RootTab.Library, RootTab.Charts, RootTab.More) }
    val selectedIndex = mainTabs.indexOf(activeTab)
    val jelly = rememberJellyPhysicsState()
    var draggingHoverIndex by remember { mutableStateOf<Int?>(null) }

    val latestSelectTab by rememberUpdatedState(onSelectTab)
    val latestHoverHaptic by rememberUpdatedState(onHoverHaptic)

    // 有模糊时用通透的玻璃底色，透出水面与封面色彩；没有模糊时换成实底，见 floatingFill
    val dockFill = floatingFill()
    val safeFold = foldProgress.coerceIn(0f, 1f)
    val orbSize = lerp(DesignTokens.Layout.dockOrbSizeDp, DesignTokens.Layout.trackCoverSizeDp, safeFold)
        .coerceAtLeast(DesignTokens.Layout.trackCoverSizeDp)
    val capsuleHeight = lerp(DesignTokens.Layout.dockHeightDp, DesignTokens.Layout.trackCoverSizeDp, safeFold)
        .coerceAtLeast(DesignTokens.Layout.trackCoverSizeDp)
    val activeTabItem = mainTabs.getOrElse(selectedIndex) { RootTab.Home }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(DesignTokens.Layout.dockHeightDp),
        contentAlignment = Alignment.Center,
    ) {
        val expandedCapsuleWidth = (maxWidth - DesignTokens.Layout.dockOrbSizeDp - DesignTokens.Layout.controlSecondaryIconDp)
            .coerceAtLeast(DesignTokens.Layout.trackCoverSizeDp)
        val capsuleWidth = lerp(expandedCapsuleWidth, DesignTokens.Layout.trackCoverSizeDp, safeFold)
            .coerceAtLeast(DesignTokens.Layout.trackCoverSizeDp)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // 左侧 4 Tab 液态柔光玻璃胶囊（展开 62dp 高，收缩弹簧变形为 48×48dp 当前页圆球；启用真 AGSL 光学凸透镜折射）
            LiquidGlassSurface(
                shape = RoundedCornerShape(DesignTokens.Layout.dockCapsuleRadiusDp),
                elevation = DesignTokens.Layout.dockCapsulePaddingDp * 0,
                fillOverride = dockFill,
                blurRadius = DesignTokens.Layout.trackCoverRadiusDp,
                refraction = true,
                refractionRadius = DesignTokens.Layout.dockCapsuleRadiusDp,
                refractionTintAlpha = if (palette.isDark) 0.14f else 0.20f,
                modifier = Modifier
                    .width(capsuleWidth)
                    .height(capsuleHeight)
                    .spec(id = "dock.capsule", radius = DesignTokens.Layout.dockCapsuleRadiusDp)
                    .graphicsLayer {
                        if (foldProgress < 0.1f) {
                            translationX = jelly.boxOffsetX
                            translationY = jelly.boxOffsetY
                            scaleX = jelly.boxScaleX
                            scaleY = jelly.boxScaleY
                        }
                    }
                    .then(if (folded) Modifier.clickable(onClick = onExpandDock) else Modifier),
            ) {
                if (foldProgress > 0.55f) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        SvgPathIcon(
                            pathData = activeTabItem.iconPath,
                            tint = palette.stone,
                            size = DesignTokens.Layout.gutterDp + DesignTokens.Layout.dockCapsulePaddingDp / 2,
                            strokeWidthDp = DesignTokens.Glass.borderWidth * 1.7f,
                        )
                    }
                } else {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(DesignTokens.Layout.dockCapsulePaddingDp)
                            .graphicsLayer { alpha = (1f - foldProgress * 1.8f).coerceIn(0f, 1f) },
                    ) {
                val tabW = maxWidth / mainTabs.size
                val innerWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                val innerHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
                val tabWidthPx = innerWidthPx / mainTabs.size

                // 外部 Tab 变更或首次布局时驱动果冻透镜落位
                LaunchedEffect(selectedIndex, tabWidthPx) {
                    if (selectedIndex >= 0 && draggingHoverIndex == null) {
                        jelly.go(selectedIndex * tabWidthPx)
                    }
                }

                // 果冻水滴透镜（静止面 ↔ 运动面平滑交融 + 光学色散边缘高光）
                val showLens = selectedIndex >= 0 || draggingHoverIndex != null
                if (showLens) {
                    Box(
                        modifier = Modifier
                            .width(tabW)
                            .fillMaxHeight()
                            .spec(id = "dock.lens", radius = DesignTokens.Layout.dockLensRadiusDp)
                            .graphicsLayer {
                                translationX = jelly.lensOffsetX
                                translationY = jelly.lensOffsetY
                                scaleX = jelly.lensScaleX
                                scaleY = jelly.lensScaleY
                            }
                            .clip(RoundedCornerShape(DesignTokens.Layout.dockLensRadiusDp))
                            .jellyLensChromaticRim(
                                liftProgress = jelly.lift,
                                cornerRadius = DesignTokens.Layout.dockLensRadiusDp,
                                isDark = palette.isDark,
                            ),
                    ) {
                        val lift = jelly.lift
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = 1f - lift }
                                .background(palette.lensRest),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = lift }
                                .background(palette.lensMove),
                        )
                    }
                }

                // 统一按压 + 横向拖拽水滴透镜手势层
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(tabWidthPx, innerHeightPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val pointerId = down.id
                                var hoverIdx = (down.position.x / tabWidthPx)
                                    .toInt()
                                    .coerceIn(0, mainTabs.lastIndex)
                                draggingHoverIndex = hoverIdx
                                jelly.hold(true)
                                jelly.go(hoverIdx * tabWidthPx)

                                var cancelled = false
                                var moved = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == pointerId }
                                        ?: event.changes.firstOrNull()
                                        ?: break
                                    if (!change.pressed) {
                                        if (change.isConsumed && !moved) {
                                            cancelled = true
                                        }
                                        break
                                    }
                                    val pos = change.position
                                    if (!moved && (abs(pos.x - down.position.x) > 4f || abs(pos.y - down.position.y) > 4f)) {
                                        moved = true
                                    }
                                    if (moved) {
                                        change.consume()
                                    }

                                    val nextIdx = (pos.x / tabWidthPx)
                                        .toInt()
                                        .coerceIn(0, mainTabs.lastIndex)
                                    if (nextIdx != hoverIdx) {
                                        hoverIdx = nextIdx
                                        draggingHoverIndex = hoverIdx
                                        jelly.go(hoverIdx * tabWidthPx)
                                        latestHoverHaptic()
                                    }

                                    val overX = when {
                                        pos.x < 0f -> pos.x
                                        pos.x > innerWidthPx -> pos.x - innerWidthPx
                                        else -> 0f
                                    }
                                    val overY = pos.y - innerHeightPx * 0.5f
                                    jelly.drag(overX, overY)
                                }

                                jelly.hold(false)
                                draggingHoverIndex = null
                                if (!cancelled) {
                                    latestSelectTab(mainTabs[hoverIdx])
                                }
                            }
                        },
                ) {
                    val visualActiveIdx = draggingHoverIndex ?: selectedIndex
                    val tabLabelStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = DesignTokens.TypeSize.dockLabel,
                        lineHeight = DesignTokens.TypeSize.dockLabelLineHeight,
                        fontWeight = FontWeight(560),
                    )
                    mainTabs.forEachIndexed { idx, tab ->
                        val selected = idx == visualActiveIdx
                        val tint = if (selected) palette.stone else palette.ink
                        val tabCenterPx = (idx + 0.5f) * tabWidthPx
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .then(if (attention && tab == RootTab.More) Modifier.attentionDot(palette.stone) else Modifier)
                                .then(
                                    if (idx == 1) {
                                        Modifier.spec(id = "dock.tab", radius = DesignTokens.Layout.dockLensRadiusDp)
                                    } else {
                                        Modifier
                                    },
                                )
                                .clip(RoundedCornerShape(DesignTokens.Layout.dockLensRadiusDp)),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Box(
                                modifier = Modifier.graphicsLayer {
                                    scaleX = jelly.iconScale(tabCenterPx, tabWidthPx)
                                    scaleY = jelly.iconScaleY(tabCenterPx, tabWidthPx)
                                    translationY = jelly.iconOffsetY(tabCenterPx, tabWidthPx)
                                },
                            ) {
                                SvgPathIcon(
                                    pathData = tab.iconPath,
                                    tint = tint,
                                    size = 21.dp,
                                    strokeWidthDp = 1.7.dp,
                                )
                            }
                            Spacer(Modifier.height(DesignTokens.Layout.sheetHandleHeightDp))
                            Box(
                                modifier = Modifier
                                    .height(DesignTokens.Layout.dockBottomMarginDp + DesignTokens.Layout.dockCapsulePaddingDp / 2)
                                    .then(if (idx == 1) Modifier.spec(id = "dock.tabLabel", font = tabLabelStyle) else Modifier),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = tab.label,
                                    color = tint,
                                    style = tabLabelStyle,
                                )
                            }
                        }
                    }
                }
                }
                }
            }

            // 右侧独立液态柔光玻璃圆形搜索球（展开 62dp，收缩弹簧变形为 48dp；启用真 AGSL 光学凸透镜折射）
            val isSearch = activeTab == RootTab.Search
            LiquidGlassSurface(
                shape = CircleShape,
                elevation = DesignTokens.Layout.dockCapsulePaddingDp * 0,
                fillOverride = if (isSearch) floatingFill(palette.lensMove) else dockFill,
                blurRadius = DesignTokens.Layout.trackCoverRadiusDp,
                refraction = true,
                refractionRadius = DesignTokens.Layout.dockCapsuleRadiusDp,
                refractionTintAlpha = if (palette.isDark) 0.14f else 0.20f,
                modifier = Modifier
                    .size(orbSize)
                    .spec(id = "dock.orb", radius = DesignTokens.Layout.dockCapsuleRadiusDp)
                    .clip(CircleShape)
                    .clickable { onSelectTab(RootTab.Search) },
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    SvgPathIcon(
                        pathData = DesignTokens.Icons.orbSearch,
                        tint = if (isSearch) palette.stone else palette.ink,
                        size = lerp(
                            DesignTokens.Layout.controlSecondaryIconDp,
                            DesignTokens.Layout.gutterDp + DesignTokens.Layout.dockCapsulePaddingDp / 2,
                            foldProgress,
                        ),
                        strokeWidthDp = DesignTokens.Glass.borderWidth * 1.85f,
                    )
                }
            }
        }
    }
}

/** 图标右上角的“需要处理”，网页 `.capsule .dot`：离中线 11 到 18，离顶 8 减去胶囊的内边距。 */
private fun Modifier.attentionDot(color: Color): Modifier = semantics { contentDescription = "需要处理" }.drawWithContent {
    drawContent()
    val size7 = DesignTokens.Layout.folderTagRadiusDp.toPx()
    drawCircle(
        color = color,
        radius = size7 / 2f,
        center = Offset(size.width / 2f + DesignTokens.Layout.gutterDp.toPx() - size7 / 2f, DesignTokens.Layout.spaceMdDp.toPx() + size7 / 2f),
    )
}

@Composable
internal fun NowBarSurface(modifier: Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val palette = LocalPalette.current
    LiquidGlassSurface(
        shape = RoundedCornerShape(DesignTokens.Layout.nowBarRadiusDp),
        elevation = DesignTokens.Layout.dockCapsulePaddingDp * 0,
        fillOverride = floatingFill(),
        blurRadius = DesignTokens.Layout.trackCoverRadiusDp,
        refraction = true,
        refractionRadius = DesignTokens.Layout.nowBarRadiusDp,
        refractionTintAlpha = if (palette.isDark) 0.14f else 0.20f,
        modifier = modifier,
        content = content,
    )
}

/**
 * 非「此刻」页的液态玻璃迷你播放条 `.nowbar`：
 * - 展开态：悬浮在 Dock 上方（高 56dp、圆角 28dp、封面 40dp/r11、含切输出/播放/下一首）；
 * - 收缩态：丝滑降落并嵌入左右两个 48dp 圆球正中间（高 48dp、封面 36dp 正圆、仅留播放键）。
 */
@Composable
internal fun MiniNowBar(
    playback: PlaybackSnapshot,
    activeOutput: OutputTarget,
    onExpandToHome: () -> Unit,
    canSwitch: Boolean,
    onOpenOutput: () -> Unit,
    onPrev: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    folded: Boolean = false,
    foldProgress: Float = 0f,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val track = playback.currentTrack ?: return
    val isWaiting = playback.isBuffering
    val waitTransition = rememberInfiniteTransition(label = "NowBarWait")
    // 只在取流等待时挂上动画：迷你条常驻屏幕，平时不该每帧要帧
    val sheenState = if (isWaiting) {
        waitTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Restart),
            label = "NowBarSheen",
        )
    } else {
        null
    }
    val spinState = if (isWaiting) {
        waitTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
            label = "NowBarSpin",
        )
    } else {
        null
    }
    val dragOffsetX = remember { Animatable(0f) }
    val dragScope = rememberCoroutineScope()

    val latestExpand by rememberUpdatedState(onExpandToHome)
    val latestPrev by rememberUpdatedState(onPrev)
    val latestNext by rememberUpdatedState(onNext)

    val safeFold = foldProgress.coerceIn(0f, 1f)
    val barHeight = lerp(DesignTokens.Layout.nowBarHeightDp, DesignTokens.Layout.trackCoverSizeDp, safeFold)
        .coerceAtLeast(DesignTokens.Layout.trackCoverSizeDp)
    val coverSize = lerp(DesignTokens.Layout.nowBarCoverSizeDp, DesignTokens.Layout.sheetHandleWidthDp - DesignTokens.Layout.dockCapsulePaddingDp / 2, safeFold)
        .coerceAtLeast(DesignTokens.Layout.gutterDp)
    val coverRadius = lerp(DesignTokens.Layout.nowBarCoverRadiusDp, DesignTokens.Layout.gutterDp, safeFold)
        .coerceAtLeast(DesignTokens.Layout.dockCapsulePaddingDp)

    NowBarSurface(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeight)
            .graphicsLayer {
                translationX = dragOffsetX.value
            }
            .pointerInput(Unit) {
                var axis = 0 // 0=未定 1=水平切歌 2=垂直上滑
                var accX = 0f
                var accY = 0f
                var expandedTriggered = false

                detectDragGestures(
                    onDragStart = {
                        axis = 0
                        accX = 0f
                        accY = 0f
                        expandedTriggered = false
                    },
                    onDragCancel = {
                        dragScope.launch {
                            dragOffsetX.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(dampingRatio = 0.65f, stiffness = 420f),
                            )
                        }
                    },
                    onDragEnd = {
                        if (axis == 1) {
                            val offset = dragOffsetX.value
                            if (offset <= -52f) {
                                latestNext()
                            } else if (offset >= 52f) {
                                latestPrev()
                            }
                            dragScope.launch {
                                dragOffsetX.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(dampingRatio = 0.65f, stiffness = 420f),
                                )
                            }
                        }
                    },
                    onDrag = { change, dragAmount ->
                        accX += dragAmount.x
                        accY += dragAmount.y
                        if (axis == 0 && (abs(accX) > 10f || abs(accY) > 10f)) {
                            axis = if (abs(accX) >= abs(accY)) 1 else 2
                        }
                        when (axis) {
                            1 -> {
                                change.consume()
                                val next = (dragOffsetX.value + dragAmount.x * 0.72f).coerceIn(-110f, 110f)
                                dragScope.launch { dragOffsetX.snapTo(next) }
                            }
                            2 -> {
                                if (!expandedTriggered && accY < -24f) {
                                    expandedTriggered = true
                                    change.consume()
                                    latestExpand()
                                }
                            }
                        }
                    },
                )
            }
            .clickable(onClickLabel = "打开播放器", onClick = onExpandToHome),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // 取流等待态：玻璃表面 105° 低饱和水光掠影（1:1 复刻 ferry.css:210-218 .nowbar.is-waiting::after）
            if (isWaiting) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val bandW = size.width * 0.52f
                    val startX = -bandW + (size.width + bandW * 2f) * (sheenState?.value ?: 0f)
                    drawRect(
                        brush = Brush.linearGradient(
                            0.00f to Color.Transparent,
                            0.35f to palette.teal.copy(alpha = 0.13f),
                            0.55f to palette.stone.copy(alpha = 0.16f),
                            1.00f to Color.Transparent,
                            start = Offset(startX, 0f),
                            end = Offset(startX + bandW, size.height * 0.45f),
                        ),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = DesignTokens.Layout.trackCoverRadiusDp,
                        end = DesignTokens.Layout.trackCoverRadiusDp - DesignTokens.Layout.dockCapsulePaddingDp / 2,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverArtwork(
                    artwork = track.artwork,
                    size = coverSize,
                    cornerRadius = coverRadius,
                    coverUrl = track.coverUrl,
                )
                Spacer(Modifier.width(DesignTokens.Layout.playerCoverRadiusDp))
                // 收起后两行也要放得下。用同一上限，避免滑动折叠时字号跟着每帧变。
                val type = DesignTokens.TypeSize
                val maxScale = DesignTokens.Layout.chipHeightDp.value / (type.bodyMediumLineHeight.value + type.microLineHeight.value)
                val textScale = (maxScale / LocalDensity.current.fontScale).coerceAtMost(1f)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        color = palette.inkBright,
                        fontSize = type.body * textScale,
                        lineHeight = type.bodyMediumLineHeight * textScale,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            LocalListening.current -> if (isWaiting) "正在缓冲…" else track.artist
                            isWaiting && activeOutput.kind == OutputKind.Local -> "正在取流…"
                            isWaiting -> "正在渡往 ${activeOutput.name}…"
                            else -> activeOutput.name
                        },
                        color = if (isWaiting) palette.stoneSoft else palette.ink2,
                        fontSize = type.micro * textScale,
                        lineHeight = type.microLineHeight * textScale,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                AnimatedVisibility(
                    visible = !folded && safeFold < 0.45f && (LocalListening.current || canSwitch),
                    enter = fadeIn(tween(180)) + expandHorizontally(expandFrom = Alignment.End),
                    exit = fadeOut(tween(140)) + shrinkHorizontally(shrinkTowards = Alignment.End),
                ) {
                    Box(
                        modifier = Modifier
                            .size(DesignTokens.Layout.chipHeightDp)
                            .clip(CircleShape)
                            .then(if (LocalListening.current) Modifier.spec("listen.bar.queue") else Modifier)
                            .iconButton(if (LocalListening.current) "播放列表" else "切换输出", onClick = onOpenOutput),
                        contentAlignment = Alignment.Center,
                    ) {
                        TfVectorIcon(icon = if (LocalListening.current) TfIcon.Queue else TfIcon.Cast, tint = palette.ink, size = DesignTokens.Layout.gutterDp)
                    }
                }
                Box(
                    modifier = Modifier
                        .size(DesignTokens.Layout.chipHeightDp)
                        .clip(CircleShape)
                        .iconButton(if (playback.isPlaying) "暂停" else "播放", onClick = onTogglePlayPause),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isWaiting) {
                        Canvas(modifier = Modifier.size(DesignTokens.Layout.controlSecondaryIconDp - DesignTokens.Layout.dockCapsulePaddingDp)) {
                            val sw = (DesignTokens.Glass.borderWidth * 2.5f).toPx()
                            drawCircle(
                                color = palette.line,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = sw),
                            )
                            drawArc(
                                color = palette.stone,
                                startAngle = spinState?.value ?: 0f,
                                sweepAngle = 110f,
                                useCenter = false,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(
                                    width = sw,
                                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                ),
                            )
                        }
                    } else {
                        TfVectorIcon(
                            icon = if (playback.isPlaying) TfIcon.Pause else TfIcon.Play,
                            tint = palette.inkBright,
                            size = DesignTokens.Layout.gutterDp + DesignTokens.Layout.dockCapsulePaddingDp / 2,
                        )
                    }
                }
                AnimatedVisibility(
                    visible = !folded && safeFold < 0.45f,
                    enter = fadeIn(tween(180)) + expandHorizontally(expandFrom = Alignment.End),
                    exit = fadeOut(tween(140)) + shrinkHorizontally(shrinkTowards = Alignment.End),
                ) {
                    Box(
                        modifier = Modifier
                            .size(DesignTokens.Layout.chipHeightDp)
                            .clip(CircleShape)
                            .alpha(if (playback.canSkipFromBar()) 1f else 0.4f)
                            .iconButton("下一首", enabled = playback.canSkipFromBar(), onClick = onNext),
                        contentAlignment = Alignment.Center,
                    ) {
                        TfVectorIcon(icon = TfIcon.Next, tint = palette.ink, size = DesignTokens.Layout.gutterDp + DesignTokens.Layout.dockCapsulePaddingDp / 2)
                    }
                }
            }
        }
    }
}

/**
 * Tab 常驻保活槽：
 * - 非激活页立即跳过 measure/draw 清场，杜绝首次挂载或透明背景页切换时的双页叠影残影，同时完整保留组合树、滚动位置与子页状态；
 * - 激活页通过纯 GPU `graphicsLayer` 在连续水纹背景上做轻盈淡入上浮（160ms），丝滑且无双页绘制开销。
 */
@Composable
internal fun KeepAliveTabSlot(
    active: Boolean,
    constrainWidth: Boolean = false,
    animateInitialMount: Boolean = true,
    content: @Composable () -> Unit,
) {
    val enterProgress = remember {
        Animatable(if (active && !animateInitialMount) 1f else 0f)
    }
    LaunchedEffect(active) {
        if (active) {
            if (enterProgress.value < 1f) {
                enterProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
                )
            }
        } else {
            // 立即归零，避免下次切回或首次挂载新页时残留上一页半透明残影
            enterProgress.snapTo(0f)
        }
    }

    CompositionLocalProvider(LocalTabActive provides active) {
        Box(
            contentAlignment = if (constrainWidth) Alignment.TopCenter else Alignment.TopStart,
            modifier = Modifier
                .fillMaxSize()
                .layout { measurable, constraints ->
                    // 仅激活页参与 measure/draw，非激活页立刻清场释放 GPU/Haze 与触控，彻底消除切页残影
                    if (active) {
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, placeable.height) {
                            placeable.placeRelative(0, 0)
                        }
                    } else {
                        layout(0, 0) {}
                    }
                }
                .graphicsLayer {
                    val p = enterProgress.value
                    alpha = p
                    translationY = (1f - p) * 10f
                },
        ) {
            if (constrainWidth) {
                Box(
                    modifier = Modifier
                        .widthIn(max = tabletMaxContentWidth())
                        .fillMaxSize(),
                ) {
                    content()
                }
            } else {
                content()
            }
        }
    }
}
