package com.trackferry.tv

import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.runtime.DisposableEffect
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.tv.material3.Text
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl

private enum class Step { Pick, Address }

/**
 * 连接曲库。三种情形各一页，不混在一起：
 * 第一次连（或重新配对）：列出局域网里找到的，最后一行永远是“手动输入地址”；
 * 上次连的那台现在连不上：列出存着的地址各自为什么不通，可以再试、换地址（局域网地址不用重新配对）、换服务器；
 * 输入地址：一个输入框，在家、在外各给一个例子。
 */
@Composable
internal fun TvSetupScreen(onPaired: (TvLink) -> Unit, demo: () -> Unit, saved: TvLink? = null, onForget: (deleteKept: Boolean) -> Unit = {}, onBack: (() -> Unit)? = null,
                           start: Server? = null, parted: Server? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scan by remember { mutableStateOf(Scan()) }
    var sweep by remember { mutableIntStateOf(0) }
    var settled by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf(Step.Pick) }
    var entered by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf<PairAttempt?>(null) }
    var error by remember { mutableStateOf("") }
    var confirmForget by remember { mutableStateOf(false) }
    val reach = remember { androidx.compose.runtime.mutableStateMapOf<String, Reach>() }
    val first = remember { FocusRequester() }
    val lost = saved != null
    val stored = rememberKeptSongs(attempt)
    val kept = stored.of(saved?.server)
    val routes = listOfNotNull(saved?.server, saved?.alternate).sortedBy { if (it.web) 1 else 0 }

    LaunchedEffect(sweep, attempt) {
        if (attempt != null) return@LaunchedEffect
        settled = false
        scan = Scan()
        discover(context).collect { scan = it }
    }
    LaunchedEffect(sweep, attempt) { if (attempt == null) { delay(4_000); settled = true } }
    // The saved addresses, asked again on each 再试一次: what the screen says is what just happened.
    LaunchedEffect(sweep) {
        val pin = saved?.server?.pin ?: return@LaunchedEffect
        reach.clear()
        // Both are asked at once, but only one is taken, once: home before away, so an away answer
        // that comes in later never replaces the direct line at home.
        kotlinx.coroutines.coroutineScope {
            val answers = routes.map { r ->
                async {
                    val key = r.address.toString()
                    reach[key] = Reach.Asking
                    val at = android.os.SystemClock.elapsedRealtime()
                    try {
                        withContext(Dispatchers.IO) { TvClient.probe(r.address, pin, r.web) }
                            .also { reach[key] = Reach.Up(android.os.SystemClock.elapsedRealtime() - at) }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { reach[key] = Reach.Down(e.tvMessage("连不上")); null }
                }
            }
            for ((i, answer) in answers.withIndex()) {
                val server = answer.await() ?: continue
                val r = routes[i]
                onPaired(saved.copy(server = server, alternate = routes.firstOrNull { it.address != r.address }))
                break
            }
        }
    }
    // Sent here to pair through one address: the code comes up straight away.
    LaunchedEffect(start) {
        val target = start ?: return@LaunchedEffect
        busy = true
        try { attempt = withContext(Dispatchers.IO) { TvClient.begin(target, Build.MODEL.take(64).ifBlank { "Android TV" }) } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.tvMessage("这个网址现在没法配对") }
        finally { busy = false }
    }
    LaunchedEffect(saved == null) { confirmForget = false; step = Step.Pick; error = "" }
    LaunchedEffect(attempt != null, step, confirmForget, saved == null, confirmForget && kept != null) { withFrameNanos {}; runCatching { first.requestFocus() } }
    fun cancelAttempt() {
        val previous = attempt ?: return
        attempt = null
        error = ""
        scope.launch(Dispatchers.IO) { runCatching { TvClient.cancel(previous) } }
    }
    BackHandler(attempt != null || step != Step.Pick || confirmForget) {
        when {
            attempt != null -> cancelAttempt()
            confirmForget -> confirmForget = false
            else -> { step = Step.Pick; error = "" }
        }
    }

    // Connects to an address. The server this TV already knows: checked by its identity and taken
    // as it is, the other saved address kept beside it. Any other, or a new https address: a pairing.
    fun choose(address: HttpUrl, expected: String?, web: Boolean) {
        if (busy) return
        scope.launch {
            busy = true
            error = ""
            try {
                val server = withContext(Dispatchers.IO) { TvClient.probe(address, saved?.server?.pin ?: expected, web) }
                // A LAN address is held to the server's key; an https one the TV has not used before could be
                // anyone answering with the public id, so it gets a pairing before the credentials go there.
                if (saved != null && (!web || routes.any { it.address == server.address })) {
                    val other = routes.firstOrNull { it.web != server.web }
                    onPaired(saved.copy(server = server, alternate = other))
                } else attempt = withContext(Dispatchers.IO) { TvClient.begin(server, Build.MODEL.take(64).ifBlank { "Android TV" }) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = if (saved != null && e.message == "服务身份或版本不匹配") "这个地址上不是「${saved.server.name}」。要连别的服务器，先选“换一台服务器”。"
                else e.tvMessage("连不上这个地址")
            }
            finally { busy = false }
        }
    }
    fun submit() {
        val raw = entered.trim()
        val address = serverAddress(raw)
        if (address == null) { error = "在家填 NAS 的 IP，在外填完整的 https 网址"; return }
        choose(address, null, raw.startsWith("https://", ignoreCase = true))
    }
    // The saved server answering on the network at a new address: taken over without asking.
    val moved = scan.servers.firstOrNull { saved != null && it.pin == saved.server.pin && routes.none { r -> r.address == it.address } }
    LaunchedEffect(moved) { if (moved != null && !busy && step == Step.Pick) choose(moved.address, moved.pin, false) }
    LaunchedEffect(attempt) {
        val current = attempt ?: return@LaunchedEffect
        val completed = withTimeoutOrNull(300_000) {
            while (true) {
                try {
                    if (withContext(Dispatchers.IO) { TvClient.awaitApproval(current) }) return@withTimeoutOrNull true
                } catch (e: TvHttpError) {
                    if (e.status == 410) return@withTimeoutOrNull false
                    error = e.tvMessage("正在重新连接")
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { error = "连接暂时中断，正在重试" }
                delay(2_000)
            }
            @Suppress("UNREACHABLE_CODE")
            false
        }
        if (completed == true) onPaired(TvLink(current.server, current.token))
        else { attempt = null; error = "配对码过期了，再选一次服务器" }
    }

    Column(Modifier.carPage().fillMaxWidth(if (LocalCarFrame.current == null) .9f else 1f).padding(vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            FerryBrand()
            onBack?.let { StageNav("返回", TvGlyph.Back, onClick = it) }
        }
        val current = attempt
        when {
            current != null -> PairCode(current, error, pairWords(stored.of(current.server), stored.orEmpty(), rememberSize()), Modifier.focusRequester(first), ::cancelAttempt)
            confirmForget && saved != null -> {
                Heading("换一台服务器？", "这台电视会忘掉「${saved.server.name}」，之后要重新配对。")
                if (kept != null) CarForgetAsk(kept, first, onForget) { confirmForget = false }
                else Row(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton("忘掉它，重新找", Modifier.focusRequester(first)) { onForget(false) }
                    TvButton("取消") { confirmForget = false }
                }
            }
            step == Step.Address -> {
                Heading(if (saved != null) "「${saved.server.name}」的新地址" else "输入地址", "")
                val connect = remember { FocusRequester() }
                TvInput(entered, { entered = it; error = "" }, "192.168.1.20 或 https://music.example.com",
                    Modifier.focusRequester(first).focusProperties { down = connect }, editFirst = true, submit = ::submit)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Example("在家", "NAS 的局域网 IP，比如 192.168.1.20，端口默认 18562")
                    Example("在外", "网页在外用的 https 网址，比如 https://music.example.com")
                }
                if (error.isNotBlank()) Text(error, color = Accent, fontSize = 17.sp)
                Row(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton(if (busy) "正在连接…" else "连接", Modifier.focusRequester(connect), enabled = !busy && entered.isNotBlank(), primary = true, onClick = ::submit)
                    TvButton("返回", enabled = !busy) { step = Step.Pick; error = "" }
                }
            }
            saved != null -> {
                val asking = reach.values.any { it == Reach.Asking } || busy
                Heading(if (asking) "正在连「${saved.server.name}」…" else "连不上「${saved.server.name}」",
                    if (asking) "" else "存着的地址都没连上。NAS 在家换了地址会自己找到，也可以输入新地址。")
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    routes.forEach { r ->
                        val state = reach[r.address.toString()]
                        RouteRow(if (r.web) "在外" else "在家", shown(r.address), false, state, "",
                            enabled = !busy && state !is Reach.Asking) { choose(r.address, saved.server.pin, r.web) }
                    }
                    if (routes.none { it.web }) Text("还没存在外地址。出门也想听，连上以后在「设置 › 连接」里加。", color = Muted, fontSize = 15.sp)
                }
                if (error.isNotBlank()) Text(error, color = Accent, fontSize = 17.sp)
                Row(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton("再试一次", Modifier.focusRequester(first), enabled = !asking) { error = ""; sweep++ }
                    TvButton("输入新地址", enabled = !busy) { entered = ""; error = ""; step = Step.Address }
                    TvButton("换一台服务器", enabled = !busy) { confirmForget = true }
                }
            }
            else -> {
                val servers = scan.servers.distinctBy { it.pin ?: it.address.toString() }
                // 搜到了就把焦点从「输入地址」移到第一台上，按确认就连
                LaunchedEffect(servers.isNotEmpty()) { withFrameNanos {}; if (servers.isNotEmpty()) first.take() }
                val found = "在这个网络里找到 ${servers.size} 台，" + handText("选一台，按确认", "点一台来连")
                Heading(if (onBack != null) "重新配对" else "连接你的曲库", when {
                    busy -> "正在连接…"
                    scan.failed -> "这台电视暂时没法搜局域网，输入地址也能连。"
                    servers.isNotEmpty() -> found
                    settled -> "这个网络里没找到。电视和 NAS 不在同一个网络，或者要从外面连，就输入地址。"
                    else -> "正在这个网络里找 TrackFerry…"
                })
                parted?.let { Text(partedWords(it.name, stored.of(it)), color = Accent, fontSize = 17.sp, lineHeight = 24.sp) }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    servers.take(4).forEachIndexed { i, target ->
                        ServerCard(target, !busy, if (i == 0) Modifier.focusRequester(first) else Modifier) { choose(target.address, target.pin, false) }
                    }
                    AddressCard(!busy, if (servers.isEmpty()) Modifier.focusRequester(first) else Modifier) { entered = ""; error = ""; step = Step.Address }
                }
                if (error.isNotBlank()) Text(error, color = Accent, fontSize = 17.sp)
                Row(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton("再找一次", enabled = !busy) { error = ""; sweep++ }
                    if (onBack == null) TvButton("先听听试音曲", onClick = demo)
                }
            }
        }
    }
}

@Composable
private fun Heading(title: String, about: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = Ink, fontSize = 32.sp, fontWeight = FontWeight.SemiBold)
        if (about.isNotBlank()) Text(about, color = Muted, fontSize = 17.sp)
    }
}

@Composable
private fun Example(label: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(40.dp), color = Teal, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text(text, color = Muted, fontSize = 15.sp)
    }
}

/** 列表最后一行：不在列表里的，输入地址来连。 */
@Composable
private fun AddressCard(enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val (focused, light) = rememberFocusLight()
    FerryTile(modifier.fillMaxWidth().height(70.dp).onFocusChanged { light(it.isFocused) }, enabled = enabled, quiet = true, onClick = onClick) {
        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) { StageIcon(TvGlyph.Add, Modifier.size(22.dp), if (focused) Ink else Muted) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("输入地址", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                Text("局域网 IP，或在外的 https 网址", color = Muted, fontSize = 14.sp)
            }
        }
    }
}

/** A server on the network: the fish, the NAS's own name, where it is and which version it runs. */
@Composable
private fun ServerCard(target: Discovered, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val (focused, light) = rememberFocusLight()
    FerryTile(modifier.fillMaxWidth().height(86.dp).onFocusChanged { light(it.isFocused) }, enabled = enabled, onClick = onClick) {
        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(54.dp).clip(CircleShape)
                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(FishLow.copy(alpha = .30f), FishHigh.copy(alpha = .26f)))),
                contentAlignment = Alignment.Center) {
                androidx.compose.foundation.Image(rememberTvBrandPainter(), null, Modifier.size(40.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FitText(target.title, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Text(listOfNotNull(target.address.host, target.version.takeIf { it.isNotBlank() }?.let { "TrackFerry $it" }).joinToString("  ·  "),
                    color = Muted, fontSize = 14.sp, maxLines = 1)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("连接", color = if (focused) Accent else Muted.copy(alpha = .7f), fontSize = 16.sp, fontWeight = FontWeight.Medium)
                StageIcon(TvGlyph.Play, Modifier.size(14.dp), if (focused) Accent else Muted.copy(alpha = .6f))
            }
        }
    }
}

/** The code to type on the phone, and how long it still holds. */
@Composable
internal fun PairCode(attempt: PairAttempt, trouble: String, about: String, focus: Modifier, cancel: () -> Unit) {
    val started = remember(attempt) { android.os.SystemClock.elapsedRealtime() }
    var left by remember(attempt) { mutableIntStateOf(300) }
    LaunchedEffect(attempt) {
        while (left > 0) {
            left = (300 - (android.os.SystemClock.elapsedRealtime() - started) / 1000).toInt().coerceAtLeast(0)
            delay(250)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(36.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(if (attempt.server.web) "在网页上确认配对" else "在网页上输入配对码", color = Ink, fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif, fontSize = 32.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                attempt.code.forEachIndexed { i, digit ->
                    if (i == 3) Box(Modifier.width(14.dp))
                    Text(digit.toString(), Modifier.width(46.dp), color = Ink, fontSize = 60.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Text(if (attempt.server.web) "打开 TrackFerry 网页的「电视」页，输入这 6 位数字，再输入管理密码批准。" else "打开 TrackFerry 网页的「电视」页，输入这 6 位数字并批准。", color = Muted, fontSize = 16.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(attempt.server.name, color = Teal, fontSize = 15.sp)
                Text(if (trouble.isNotBlank()) trouble else "等待批准…", color = if (trouble.isNotBlank()) Accent else Muted, fontSize = 14.sp)
            }
            if (about.isNotEmpty()) Text(about, color = Muted, fontSize = 15.sp, lineHeight = 22.sp)
            TvButton("取消配对", focus.hang(), onClick = cancel)
        }
        if ((LocalCarFrame.current?.width ?: 960.dp) >= 560.dp) Countdown(left, 300)
    }
}

@Composable
private fun Countdown(left: Int, total: Int) {
    Box(Modifier.size(132.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val stroke = 6.dp.toPx()
            val inset = stroke / 2
            val arc = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
            val at = androidx.compose.ui.geometry.Offset(inset, inset)
            drawArc(Color.White.copy(alpha = .12f), 0f, 360f, false, at, arc, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
            drawArc(androidx.compose.ui.graphics.Brush.sweepGradient(listOf(FishLow, FishHigh, FishLow)), -90f, 360f * left / total, false, at, arc,
                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${left / 60}:${(left % 60).toString().padStart(2, '0')}", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            Text("后失效", color = Muted, fontSize = 12.sp)
        }
    }
}

/**
 * 遥控器用的单行输入框，分两态：平时只是一个能选中的框，方向键照常移动；按确认才进入编辑并弹出输入法。
 * 完成、返回、收起输入法、上下键都会退出编辑，焦点仍留在框上。
 *
 * editFirst：用户刚明确选了「输入地址」这类操作时，第一次选中就直接进入编辑，不用再按一次。
 */
@Composable
internal fun TvInput(value: String, onValue: (String) -> Unit, hint: String, modifier: Modifier = Modifier, glyph: TvGlyph? = null,
                     editFirst: Boolean = false, ime: ImeAction = ImeAction.Done,
                     onFocusChange: (Boolean) -> Unit = {}, submit: () -> Unit) {
    var focus by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf(!editFirst) }
    var draft by remember { mutableStateOf(TextFieldValue(value)) }
    val box = remember { FocusRequester() }
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val car = LocalCarFrame.current != null
    val touching = carTouching()
    val at = remember { arrayOf<LayoutCoordinates?>(null) }
    fun rest() {
        keyboard?.hide()
        runCatching { box.requestFocus() }
        editing = false
    }
    val registered = car && editing
    DisposableEffect(registered) {
        if (registered) CarTouch.start({ at[0]?.takeIf { it.isAttached }?.boundsInRoot() }, ::rest)
        onDispose { if (registered) CarTouch.done() }
    }
    fun edit() {
        // 接着原来的内容改，光标放在末尾
        draft = TextFieldValue(value, TextRange(value.length))
        editing = true
    }
    // 手指点「输入地址」进来，直接开始输入
    LaunchedEffect(Unit) { if (touching && !opened) { opened = true; edit() } }
    LaunchedEffect(editing) {
        if (!editing) return@LaunchedEffect
        withFrameNanos {}
        runCatching { field.requestFocus() }
        keyboard?.show()
    }
    // 返回键常常被输入法自己吃掉，只能从输入法收起来判断用户已经不想输入了。
    // 这个窗口不把输入法的状态分发给 Compose，所以只在编辑时自己去问。
    val view = LocalView.current
    fun imeOpen() = ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true
    LaunchedEffect(editing) {
        var seen = false
        while (editing) {
            val visible = imeOpen()
            if (seen && !visible) { rest(); break }
            seen = seen || visible
            delay(150)
        }
    }
    BackHandler(editing) { rest() }
    val textStyle = TextStyle(color = Ink, fontSize = 20.sp)
    val lit = focus && (!touching || editing)
    Row(
        modifier.fillMaxWidth().focusRequester(box)
            .then(if (car) Modifier.focusProperties { canFocus = true } else Modifier)
            .onFocusChanged {
                focus = it.hasFocus
                onFocusChange(it.hasFocus)
                if (!it.hasFocus) editing = false
                else if (!opened) { opened = true; edit() }
            }
            .onPreviewKeyEvent { event ->
                if (!editing || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                // 输入法自己的光标键留给输入框。车机实体上下键即使键盘开着也能离开。
                val physical = car && event.nativeKeyEvent.flags and android.view.KeyEvent.FLAG_SOFT_KEYBOARD == 0
                if (imeOpen() && !(physical && (event.key == Key.DirectionUp || event.key == Key.DirectionDown))) return@onPreviewKeyEvent false
                val go = when (event.key) {
                    Key.DirectionUp -> FocusDirection.Up
                    Key.DirectionDown -> FocusDirection.Down
                    // 光标到头了还往外按，就是要离开输入框
                    Key.DirectionLeft -> FocusDirection.Left.takeIf { draft.selection.collapsed && draft.selection.start == 0 }
                    Key.DirectionRight -> FocusDirection.Right.takeIf { draft.selection.collapsed && draft.selection.end == draft.text.length }
                    else -> null
                } ?: return@onPreviewKeyEvent false
                rest()
                focusManager.moveFocus(go)
                true
            }
            .onGloballyPositioned { at[0] = it }
            .clickable(remember { MutableInteractionSource() }, indication = null) { if (!editing) edit() }
            .inputLine(lit)
            .padding(horizontal = 4.dp, vertical = 9.dp).semantics { contentDescription = hint },
        horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        glyph?.let { StageIcon(it, Modifier.size(18.dp), if (lit) Accent else Muted) }
        // 中文提示比英文内容高一点，给个下限，打字时框不会跳
        Box(Modifier.weight(1f).heightIn(min = 32.dp), contentAlignment = Alignment.CenterStart) {
            if (editing) BasicTextField(draft, { draft = it; if (it.text != value) onValue(it.text) },
                Modifier.fillMaxWidth().focusRequester(field),
                singleLine = true, textStyle = textStyle, cursorBrush = SolidColor(Accent),
                keyboardOptions = KeyboardOptions(imeAction = ime),
                keyboardActions = KeyboardActions { rest(); submit() },
                decorationBox = { inner -> Box { if (draft.text.isEmpty()) Text(hint, fontSize = 20.sp, color = Muted); inner() } })
            else Text(value.ifEmpty { hint }, style = textStyle, color = if (value.isEmpty()) Muted else Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (lit && !editing) Text(if (value.isEmpty()) "按确认输入" else "按确认修改", color = Muted, fontSize = 13.sp, maxLines = 1)
    }
}

/** 输入框没有框，只有一条底线；停上焦点就是同一道光条，铺满整行。 */
@Composable
private fun Modifier.inputLine(focused: Boolean): Modifier = drawBehind {
    drawRect(Color.White.copy(alpha = .22f), Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx()))
}.lightMark(focused, inset = 0.dp)

/** 401 交给 [revoked]。电视马上回配对页，不用再说；车机只是去核对，页面照样要有出错提示和重试。 */
internal fun Exception.handedOver(revoked: () -> Unit): Boolean {
    if (this !is TvHttpError || status != 401) return false
    revoked()
    return !CarMode.on.value
}

internal fun Throwable.tvMessage(fallback: String): String = when (this) {
    is TvHttpError -> message ?: fallback
    is java.io.IOException if CarMode.on.value && CarNet.offline.value -> "现在没网，连上后再试"
    is javax.net.ssl.SSLException -> "证书或服务器身份对不上"
    is java.net.UnknownHostException -> "找不到这个域名"
    is java.net.SocketTimeoutException -> "等了很久没有回应"
    is java.net.ConnectException, is java.net.NoRouteToHostException -> "这个地址上没有回应"
    else -> message?.takeIf { it == "服务身份或版本不匹配" } ?: fallback
}
