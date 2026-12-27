package com.trackferry.tv

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

/** 按钮多久没人动就淡出。 */
private const val REST_MS = 3_000L

@Composable
internal fun hasMv(track: Long): Boolean {
    if (carOffline()) return false // 路上没网看不了，入口先收起来，连上再出现
    val all by MvIndex.tracks.collectAsState()
    return track > 0 && track in all
}

/** 有 MV 的歌才有的小标，只看不按；没有就什么都不画。 */
@Composable
internal fun MvTag(track: Long) {
    if (!hasMv(track)) return
    val shape = RoundedCornerShape(5.dp)
    Text("MV", Modifier.border(1.dp, Ink.copy(alpha = .24f), shape).padding(horizontal = 5.dp, vertical = 1.dp).semantics { contentDescription = "有 MV" },
        color = Muted, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
}

/** 离屏幕左右边，电视会切掉一点边。 */
private val Side = 44.dp
/** 从右边打开、盖在画面上的那一栏，两种都算 [MvMode.Pick]。 */
private enum class MvAside { Swap, Talk }

/** 全屏看 MV。单独一层窗口：底下那页的焦点原样留着，关掉就回到原处。 */
@Composable
internal fun TvMvScreen(show: MvShow, nas: NasConnection?) {
    RetryMotion(show.item?.id ?: show.song.id)
    if (LocalCarFrame.current != null) CarMvWatch(show)
    var aside by remember { mutableStateOf<MvAside?>(null) }
    var buttons by remember { mutableStateOf(false) }
    val mode = mvMode(show.phase, show.seen, buttons, aside != null)
    val stage = remember { FocusRequester() }
    val firstButton = remember { FocusRequester() }
    val picked = remember { FocusRequester() }
    val swap = remember { FocusRequester() }
    val talkAll = remember { FocusRequester() }
    var came by remember { mutableStateOf<MvAside?>(null) } // 刚从哪一栏回来，焦点还给打开它的按钮
    fun go(to: MvMode) {
        came = if (to == MvMode.Buttons) aside else null
        aside = null
        buttons = to == MvMode.Buttons
        if (to == MvMode.Stage) stage.take() // 按钮马上就没了，先把焦点接过来
    }
    fun open(what: MvAside) { buttons = false; aside = what }
    // 正在挑另一个、看热评时停了下来：收起那一栏，说原因，焦点落到那里的按钮上
    LaunchedEffect(show.phase) { if (show.out) aside = null }
    fun back() { mvBack(mode, show.seen)?.let(::go) ?: show.close() }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) { CarScaled {
        // 画面后面不要系统再压一层灰
        (LocalView.current.parent as? DialogWindowProvider)?.window?.let { window -> LaunchedEffect(window) { window.setDimAmount(0f) } }
        BackHandler { back() }
        val video = show.video as? ExoVideo
        val position = remember { mutableLongStateOf(0L) }
        var aim by remember(video) { mutableStateOf<Long?>(null) }
        val jump = remember { MvJump() }
        var touched by remember { mutableIntStateOf(0) }
        var holding by remember { mutableStateOf(false) }
        var awake by remember { mutableStateOf(true) }
        val rests = mvRests(show.on, show.seen, mode, holding)
        LaunchedEffect(touched, rests) {
            awake = true
            if (!rests) return@LaunchedEffect
            delay(REST_MS)
            awake = false
            if (buttons) go(MvMode.Stage)
        }
        LaunchedEffect(video, awake, show.on) {
            while (video != null && awake) { position.longValue = aim ?: video.position; delay(250) }
        }
        fun land() { aim?.let { show.seek(it); position.longValue = it }; aim = null }
        // 按住时只动进度，松手才真的跳；有的遥控器不报松手，停一会儿也算
        LaunchedEffect(aim) { if (aim != null) { delay(700); land() } }
        // 说原因时「放不了」和「断了」的主按钮不是同一个，换了要重新落焦点；别的时候不抢用户挪过的
        LaunchedEffect(mode, if (mode == MvMode.Notice) show.phase else null) {
            withFrameNanos {}
            when (mode) {
                MvMode.Stage -> stage.take()
                MvMode.Pick -> focusFirst(picked, stage)
                else -> when (came) {
                    MvAside.Swap -> focusFirst(swap, firstButton, stage)
                    MvAside.Talk -> focusFirst(talkAll, firstButton, stage)
                    null -> focusFirst(firstButton, stage)
                }
            }
        }
        fun move(by: Long) {
            if (by == 0L || video == null) return
            val to = show.clampTo((aim ?: video.position) + by)
            aim = to
            position.longValue = to
        }
        val said = LocalTextStyle.current.copy(shadow = Shadow(Color.Black.copy(alpha = .5f), Offset(0f, 2f), 8f)) // 亮画面上也看得清
        CompositionLocalProvider(LocalTextStyle provides said) {
            val car = LocalCarFrame.current
            // 车机：点画面打开、收起按钮；开着右边那一栏时，点画面收起它
            val hands = if (car == null) Modifier else Modifier.carHands(null, directConfirm = true) {
                // 只有画面时也让旋钮第一下有看得见的落点，不快进、不后退。
                touched++
                if (mode == MvMode.Stage) go(MvMode.Buttons)
            }.pointerInput(Unit) {
                // 子控件会消费拖动，先看所有手指是否都已松开，再从头计时。
                try {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press) touched++
                            holding = event.changes.any { it.pressed }
                        }
                    }
                } finally { holding = false }
            }.pointerInput(mode, show.seen) {
                detectTapGestures {
                    when (mode) {
                        MvMode.Stage -> go(MvMode.Buttons)
                        MvMode.Buttons -> if (show.seen) go(MvMode.Stage)
                        MvMode.Pick -> go(MvMode.Buttons)
                        MvMode.Notice -> Unit
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).then(hands).onPreviewKeyEvent { e ->
                val key = e.nativeKeyEvent
                val down = key.action == android.view.KeyEvent.ACTION_DOWN
                val act = mvKey(key.keyCode, if (show.out) MvMode.Notice else mode, down, key.repeatCount)
                touched++
                if (!down && act == MvDo.None) land()
                when (act) {
                    MvDo.Pass -> return@onPreviewKeyEvent false
                    MvDo.None -> Unit
                    MvDo.Toggle -> show.toggle()
                    MvDo.Play -> show.hold(true)
                    MvDo.Pause -> show.hold(false)
                    MvDo.Rewind -> move(-jump.step(key.repeatCount, SystemClock.uptimeMillis()))
                    MvDo.Forward -> move(jump.step(key.repeatCount, SystemClock.uptimeMillis()))
                    MvDo.Restart -> show.seek(0)
                    MvDo.Show -> go(MvMode.Buttons)
                    MvDo.Hide -> go(MvMode.Stage)
                    MvDo.Next -> show.next()
                    MvDo.SongToggle -> show.songHold(null)
                    MvDo.SongPlay -> show.songHold(true)
                    MvDo.SongPause -> show.songHold(false)
                }
                true
            }) {
                val short = maxHeight < 450.dp
                val smooth = LocalGlassEffects.current
                val context = LocalContext.current
                val art = rememberSongArt(nas, show.song.cover, show.song.title, show.song.artist, show.song.album, large = true, quick = false)
                    ?: nas?.peekSongArt(show.song.cover, show.song.title, show.song.artist, show.song.album, large = false, quick = true)
                val seed = show.song.album.ifBlank { show.song.title }
                val tone = remember(art, seed) { coverTone(art, seed) }
                val soft = rememberSoftened(art)
                val talk = rememberComments(nas, show.song.title, show.song.artist, null)
                val afloat by CommentSettings.afloat.collectAsState()
                // 铺满全屏又看不见：有按钮时不许它拿焦点，否则按左键会跑到它上面
                Box(Modifier.matchParentSize().focusRequester(stage)
                    .focusProperties { canFocus = mvMode(show.phase, show.seen, buttons, aside != null) == MvMode.Stage }.focusable())
                if (video != null) key(video) {
                    val item = show.item
                    val ratio = if (show.ratio > 0) show.ratio else if (item != null && item.width > 0 && item.height > 0) item.width.toFloat() / item.height else 16f / 9
                    MvSurround(soft, tone, ratio)
                    AndroidView({ SurfaceView(it).apply { keepScreenOn = true; video.attach(this) } },
                        Modifier.align(Alignment.Center).aspectRatio(ratio, matchHeightConstraintsFirst = ratio < maxWidth / maxHeight),
                        onRelease = { video.detach(it) }, update = { it.keepScreenOn = show.on })
                }
                // 出画面前、说原因时盖着封面，不露黑框
                val cover = animateFloatAsState(if (show.seen && mode != MvMode.Notice) 0f else 1f, if (smooth) tween(350) else snap(), label = "mv cover")
                val covered = cover.shows()
                if (covered) Column(Modifier.matchParentSize().graphicsLayer { alpha = cover.value }.drawBehind { wash(soft, tone) },
                    verticalArrangement = Arrangement.spacedBy(if (short) 12.dp else 20.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (!show.out) {
                        GlowCover(seed, art, tone, Modifier.size(this@BoxWithConstraints.maxHeight * .42f), radius = 20)
                        Text(if (show.seen) "" else if (show.phase == MvPhase.Opening) "正在打开 MV…" else "正在加载 MV…", color = Ink.copy(alpha = .86f), fontSize = 16.sp)
                        Spacer(Modifier.height(if (short) 40.dp else 70.dp)) // 让开底下的进度条和按钮
                    }
                }
                val deck = animateFloatAsState(if ((awake || !show.seen) && mode != MvMode.Pick) 1f else 0f, if (smooth) tween(350) else snap(), label = "mv deck")
                if (show.phase == MvPhase.On && show.seen && mode != MvMode.Pick) {
                    if (!show.on) Box(Modifier.align(Alignment.Center).dusk().semantics { contentDescription = "已暂停" }, contentAlignment = Alignment.Center) { StageIcon(TvGlyph.Play, Modifier.size(50.dp)) }
                    else if (show.waiting) Box(Modifier.align(Alignment.Center).dusk(), contentAlignment = Alignment.Center) { Text("正在缓冲…", color = Ink, fontSize = 17.sp) }
                }
                // 收起来时还是原来的样子慢慢淡掉，不在半路换成那句提示
                val face = remember { arrayOf(mode) }
                if (awake || mode == MvMode.Buttons) face[0] = mode
                val decked = deck.shows() // 先取出来：写在 && 后面会让 Compose 的分组错位，切到「放不了」时崩溃
                if (mode != MvMode.Notice && (decked || mode == MvMode.Buttons)) MvControls(
                    show, face[0], position, aim != null, short, deck, { MvName(show, seed, art) },
                    {
                        if (talk.on && talk.items.isNotEmpty()) {
                            TvButton("热评", selected = afloat, glyph = TvGlyph.Talk) { CommentSettings.choose(context, !afloat) }
                            TvButton("全部热评", Modifier.focusRequester(talkAll)) { open(MvAside.Talk) }
                        }
                        if (show.items.size > 1) TvButton("换一个", Modifier.focusRequester(swap), glyph = TvGlyph.Swap) { open(MvAside.Swap) }
                        TvButton("从头放", glyph = TvGlyph.Previous) { show.seek(0); position.longValue = 0; show.hold(true) }
                    },
                    firstButton, ::move, { show.seek(show.clampTo(it)); position.longValue = it },
                )
                // 在上下渐暗的上面，不跟着变暗
                // 右边那一栏开着时停住、隐去，不和栏里的字叠在一起，关上再接着飘
                val clear = animateFloatAsState(if (mode == MvMode.Pick) 0f else 1f, if (smooth) tween(220) else snap(), label = "mv drift")
                if (afloat && talk.on && show.seen && mode != MvMode.Notice)
                    CommentDrift(talk.items, still = !show.on || mode == MvMode.Pick, controls = awake && mode != MvMode.Pick, Modifier.matchParentSize().graphicsLayer { alpha = clear.value })
                if (mode == MvMode.Notice) {
                    MvNotice(show, firstButton, swap, short) { open(MvAside.Swap) }
                    Box(Modifier.align(Alignment.BottomStart).padding(start = Side, bottom = if (short) 14.dp else 26.dp).widthIn(max = maxWidth / 2)) { MvName(show, seed, art) }
                }
                when (aside) {
                    MvAside.Swap -> MvSide(short, { go(MvMode.Buttons) }) { MvPick(show, picked) { show.swap(it); go(MvMode.Stage) } }
                    MvAside.Talk -> if (nas != null) MvSide(short, { go(MvMode.Buttons) }) { CommentsPanel(nas, show.song.title, show.song.artist, null, talk, Modifier, top = picked) }
                    null -> Unit
                }
            }
        }
    } }
}

/** 还看不看得见；淡出的每一帧只重画图层，不重组。 */
@Composable
private fun State<Float>.shows(): Boolean { val on by remember(this) { derivedStateOf { value > 0f } }; return on }

/** 画面正中的字和图标后面一团暗，没有边。 */
private fun Modifier.dusk() = size(230.dp, 150.dp).drawBehind {
    val r = size.width / 2
    scale(1f, size.height / size.width) {
        drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = .38f), Color.Black.copy(alpha = .2f), Color.Transparent), center, r), r)
    }
}

/** 揉开的封面铺满，不够宽或不够高时裁掉多的。 */
private fun DrawScope.fill(image: ImageBitmap, alpha: Float) {
    val k = maxOf(size.width / image.width, size.height / image.height) * 1.15f
    val to = IntSize((image.width * k).toInt(), (image.height * k).toInt())
    drawImage(image, IntOffset.Zero, IntSize(image.width, image.height), IntOffset(((size.width - to.width) / 2).toInt(), ((size.height - to.height) / 2).toInt()), to, alpha)
}

/** 没有画面时的底：封面的颜色，上下收暗。 */
private fun DrawScope.wash(soft: ImageBitmap?, tone: Color) {
    drawRect(Color.Black)
    if (soft != null) fill(soft, .62f) else drawRect(enrichStageTone(tone), alpha = .5f)
    drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = .5f), .3f to Color.Black.copy(alpha = .2f), .6f to Color.Black.copy(alpha = .35f), 1f to Color.Black.copy(alpha = .94f)))
}

/** 比例和电视不合时，画面旁边接着封面的颜色，贴着画面的边收成黑的，自带黑边的视频看不出接缝。 */
@Composable
private fun BoxScope.MvSurround(soft: ImageBitmap?, tone: Color, ratio: Float) = Canvas(Modifier.matchParentSize()) {
    val w = minOf(size.width, size.height * ratio)
    val h = minOf(size.height, size.width / ratio)
    val x = (size.width - w) / 2
    val y = (size.height - h) / 2
    if (x < 1f && y < 1f) return@Canvas
    if (soft != null) fill(soft, .5f) else drawRect(enrichStageTone(tone), alpha = .4f)
    val reach = 90.dp.toPx()
    fun edge(brush: Brush, at: Offset, area: Size) = drawRect(brush, at, area)
    if (x >= 1f) {
        val d = minOf(reach, x)
        edge(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), x - d, x), Offset(0f, 0f), Size(x, size.height))
        edge(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), x + w, x + w + d), Offset(x + w, 0f), Size(x, size.height))
    } else {
        val d = minOf(reach, y)
        edge(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), y - d, y), Offset(0f, 0f), Size(size.width, y))
        edge(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), y + h, y + h + d), Offset(0f, y + h), Size(size.width, y))
    }
}

private val DeckFade = arrayOf(0f to Color.Transparent, .2f to Color.Black.copy(alpha = .12f), .4f to Color.Black.copy(alpha = .32f),
    .62f to Color.Black.copy(alpha = .56f), .82f to Color.Black.copy(alpha = .72f), 1f to Color.Black.copy(alpha = .8f))
private val TopFade = arrayOf(0f to Color.Black.copy(alpha = .44f), .36f to Color.Black.copy(alpha = .32f), .7f to Color.Black.copy(alpha = .12f), 1f to Color.Transparent)

/**
 * 盖在画面上的那些：左上角回到歌曲，底下进度条和一行按钮。没有底板，只有上下渐暗。
 * 没打开按钮时同一行写着怎么用，高度不变，打开时不跳动。
 */
@Composable
private fun BoxScope.MvControls(show: MvShow, mode: MvMode, position: LongState, moving: Boolean, short: Boolean, shown: State<Float>,
                                name: @Composable () -> Unit, tools: @Composable () -> Unit, first: FocusRequester, move: (Long) -> Unit, seek: (Long) -> Unit) {
    val car = LocalCarFrame.current
    val close = remember { FocusRequester() }
    val rewind = remember { FocusRequester() }
    if (mode == MvMode.Buttons) Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(if (short) 96.dp else 124.dp).graphicsLayer { alpha = shown.value }.background(Brush.verticalGradient(*TopFade))) {
        // 上键是收起按钮，所以从最左边再按左键到这里
        TvButton("回到歌曲", Modifier.padding(start = Side, top = if (short) 10.dp else 22.dp).hang().focusRequester(close).focusProperties { right = rewind }, glyph = TvGlyph.Back) { show.close() }
    }
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(if (short) 180.dp else 236.dp).graphicsLayer { alpha = shown.value }.background(Brush.verticalGradient(*DeckFade)), contentAlignment = Alignment.BottomCenter) {
        Column(Modifier.graphicsLayer { translationY = (1f - shown.value) * 14.dp.toPx() }.padding(start = Side, end = Side, bottom = if (short) 8.dp else 18.dp)) {
            Row(Modifier.height((if (short) 34.dp else 40.dp).forTouch(car)), verticalAlignment = Alignment.CenterVertically) {
                MvClock(TextAlign.Start) { position.longValue }
                FishSeekBar(position, show.duration, seekable = false, Modifier.weight(1f), { position.longValue }, {}, playing = show.on && !show.waiting,
                    buffering = show.on && show.waiting, lit = moving, drag = seek, video = true)
                MvClock(TextAlign.End) { show.duration }
            }
            Row(Modifier.fillMaxWidth().height(if (short) 54.dp else 60.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (car?.slim != true || mode != MvMode.Buttons) Box(Modifier.weight(1f)) { name() }
                if (mode == MvMode.Buttons) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        GlyphButton("退 10 秒", TvGlyph.Back10, Modifier.focusRequester(rewind).focusProperties { left = close }, size = 48.dp, icon = 28.dp) { move(-10_000) }
                        GlyphButton(if (show.on) "暂停" else "播放", if (show.on) TvGlyph.Pause else TvGlyph.Play, Modifier.focusRequester(first), size = 56.dp, main = true) { show.toggle() }
                        GlyphButton("进 10 秒", TvGlyph.Ahead10, size = 48.dp, icon = 28.dp) { move(10_000) }
                    }
                    Row(Modifier.weight(1f).then(if (car == null) Modifier else Modifier.horizontalScroll(rememberScrollState())), horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) { tools() }
                } else Text(handText("左右键跳 10 秒，上下键打开按钮", "点一下画面打开按钮"), color = Ink.copy(alpha = .62f), fontSize = 14.sp)
            }
        }
    }
}

/** 单独一块，走秒时只重组这几个字。小鱼那条线在格子中间偏下，字跟着它。 */
@Composable
private fun MvClock(align: TextAlign, at: () -> Long) =
    Text(at().let { if (it > 0 || align == TextAlign.Start) clock(it) else "–:––" }, Modifier.width(58.dp).offset(y = 5.dp), color = Ink.copy(alpha = .84f), fontSize = 15.sp, textAlign = align, maxLines = 1, softWrap = false)

@Composable
private fun MvName(show: MvShow, seed: String, art: Bitmap?) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    FerryCover(seed, art, Modifier.size(46.dp), 10)
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        FitText(show.song.title, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        val size = show.item?.let { mvSharpness(it.width, it.height) }.orEmpty()
        FitText(listOf(show.song.artist, "MV $size".trim()).filter { it.isNotBlank() }.joinToString(" · "), color = Ink.copy(alpha = .72f), fontSize = 14.sp)
    }
}

/** 放不了或断了：说明直接写在画面中间，给出路。 */
@Composable
private fun BoxScope.MvNotice(show: MvShow, first: FocusRequester, swap: FocusRequester, short: Boolean, pick: () -> Unit) {
    val blocked = show.phase == MvPhase.Blocked
    Column(Modifier.align(Alignment.Center).padding(bottom = if (short) 20.dp else 34.dp).widthIn(max = 520.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (blocked) "这里放不了这个 MV" else if (show.started) "MV 停下了" else "MV 没能打开", color = Ink, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
        Text(show.why.trimEnd('。') + "。" + if ((blocked || !show.started) && show.songOn) "歌接着放，不受影响。" else "", color = Ink.copy(alpha = .78f), fontSize = 18.sp,
            lineHeight = 28.sp, textAlign = TextAlign.Center, style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading)) // 两行差不多长，不剩一两个字
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!blocked) TvButton("重试", Modifier.focusRequester(first), primary = true, look = ButtonLook.Large) { show.retry() }
            TvButton("回到歌曲", if (blocked) Modifier.focusRequester(first) else Modifier, primary = blocked, look = ButtonLook.Large) { show.close() }
            if (show.another) TvButton("换一个", Modifier.focusRequester(swap), glyph = TvGlyph.Swap, look = ButtonLook.Large, onClick = pick)
        }
    }
}

/** 靠右的一栏：没有框，只是右半边慢慢暗下去，画面还露着。 */
@Composable
private fun BoxScope.MvSide(short: Boolean, back: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.matchParentSize().background(Brush.horizontalGradient(0f to Color.Transparent, .3f to Color.Black.copy(alpha = .22f), .5f to Color.Black.copy(alpha = .72f), .62f to Color.Black.copy(alpha = .86f), 1f to Color.Black.copy(alpha = .92f))))
    Box(Modifier.align(Alignment.CenterEnd).fillMaxWidth(if (LocalCarFrame.current?.slim == true) .8f else .46f).fillMaxHeight().carPanel().padding(top = if (short) 14.dp else 32.dp, end = Side - 8.dp)) {
        if (LocalCarFrame.current == null) content()
        else Column { CarBack(onClick = back); content() }
    }
}

@Composable
private fun MvPick(show: MvShow, first: FocusRequester, choose: (MvItem) -> Unit) {
    val now = show.items.indexOfFirst { it.id == show.item?.id }.coerceAtLeast(0)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("换一个 MV", color = Ink, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
        LazyColumn(state = rememberLazyListState(now), contentPadding = PaddingValues(vertical = 8.dp)) {
            keyedItemsIndexed(show.items, key = { _, v -> v.id }) { i, v ->
                val can = show.playable(v)
                FerryTile(Modifier.fillMaxWidth().then(if (i == now) Modifier.focusRequester(first) else Modifier), onClick = { if (can) choose(v) }, selected = i == now) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 13.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            FitText(v.name, color = if (can) Ink else Ink.copy(alpha = .5f), fontSize = 18.sp)
                            FitText(listOf(mvFacts(v), if (can) "" else "这台电视放不了").filter { it.isNotBlank() }.joinToString(" · "), color = Muted, fontSize = 14.sp)
                        }
                        if (i == now && !show.out) Text("在放", color = CurrentTrackInk, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}
