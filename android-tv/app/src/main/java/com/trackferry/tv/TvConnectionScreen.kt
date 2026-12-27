package com.trackferry.tv

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How a route answered the last time it was asked. */
internal sealed interface Reach {
    data object Asking : Reach
    data class Up(val ms: Long) : Reach
    data class Down(val why: String) : Reach
}

private enum class Route { Home, Away }

/**
 * 已经连上的电视看的连接页：在家、在外两条线路各一行，哪条正在用、通不通一眼看清。
 * 在外地址可以直接在电视上加：服务器登记过的直接存下；没登记的在那个网址上配对一次，在家地址照旧。
 */
@Composable
internal fun TvConnectionScreen(nas: NasConnection, onBack: () -> Unit, repair: () -> Unit, repairAt: (Server) -> Unit, forget: (deleteKept: Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val link = nas.link
    val pin = link.server.pin
    val home = listOfNotNull(link.server, link.alternate).firstOrNull { !it.web }
    val away = listOfNotNull(link.server, link.alternate).firstOrNull { it.web }
    val reach = remember { mutableStateMapOf<Route, Reach>() }
    var round by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var trouble by remember { mutableStateOf("") }
    var confirmForget by remember { mutableStateOf(false) }
    /** An address that answers as this server but is not the one it lists: the credentials go there only after a pairing. */
    var unlisted by remember { mutableStateOf<Server?>(null) }
    val kept = rememberKeptSongs(confirmForget).of(link.server)
    val first = remember { FocusRequester() }
    val field = remember { FocusRequester() }
    val save = remember { FocusRequester() }

    /** Takes a new link: in use at once, kept for next time. */
    suspend fun keep(next: TvLink) {
        withContext(Dispatchers.IO) { TvCredentials(context).save(next) }
        val current = NasConnection(next)
        NasPlayback.connection = current
        NasPlayback.relocated.value = current
    }

    suspend fun ask(server: Server): Reach = withContext(Dispatchers.IO) {
        val at = SystemClock.elapsedRealtime()
        try { TvClient.probe(server.address, pin, server.web); Reach.Up(SystemClock.elapsedRealtime() - at) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { Reach.Down(e.tvMessage("连不上")) }
    }

    // Both routes are asked at once on entry and on 检测线路. Home not answering: the NAS may have
    // a new address on the network; one with the same identity is taken over by itself.
    LaunchedEffect(round, home?.address, away?.address) {
        reach.clear()
        coroutineScope {
            home?.let { s -> launch { reach[Route.Home] = Reach.Asking; reach[Route.Home] = ask(s) } }
            away?.let { s -> launch { reach[Route.Away] = Reach.Asking; reach[Route.Away] = ask(s) } }
        }
        if (reach[Route.Home] !is Reach.Down && home != null) return@LaunchedEffect
        val found = withTimeoutOrNull(6_000) {
            discover(context).first { scan -> scan.servers.any { it.pin == pin && it.address != home?.address } }
                .servers.first { it.pin == pin && it.address != home?.address }
        } ?: return@LaunchedEffect
        try {
            val server = withContext(Dispatchers.IO) { TvClient.probe(found.address, pin) }
            val now = NasPlayback.connection?.link ?: return@LaunchedEffect
            val other = listOfNotNull(now.server, now.alternate).firstOrNull { it.web }
            keep(if (now.server.web) now.copy(alternate = server) else now.copy(server = server, alternate = other))
            note = "在家地址换成了 ${found.address.host}"
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* stays as it was */ }
    }
    LaunchedEffect(editing, confirmForget) { withFrameNanos {}; (if (editing) field else first).take() }
    BackHandler(editing || confirmForget) { editing = false; confirmForget = false; unlisted = null; trouble = "" }

    fun use(target: Server) {
        if (busy || target.address == link.server.address) return
        scope.launch {
            busy = true; trouble = ""
            try {
                val server = withContext(Dispatchers.IO) { TvClient.probe(target.address, pin, target.web) }
                keep(link.copy(server = server, alternate = link.server))
                note = if (server.web) "改走在外地址" else "改走在家直连"
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { trouble = e.tvMessage("这条线路现在不通") }
            finally { busy = false }
        }
    }

    fun saveAway() {
        val address = serverAddress(draft)
        if (address == null || !draft.trim().startsWith("https://", ignoreCase = true)) {
            trouble = "填完整的 https 地址，例如 https://music.example.com"
            return
        }
        if (busy) return
        scope.launch {
            busy = true; trouble = ""
            try {
                val server = withContext(Dispatchers.IO) { TvClient.probe(address, pin, web = true) }
                // Its identity is public, so answering with it proves nothing. The TV's credentials go to an
                // https address only when the server itself lists it as its away address, asked over the line
                // already trusted; any other address gets a pairing of its own, approved in the web page.
                val listed = withContext(Dispatchers.IO) { runCatching { nas.network().awayUrl }.getOrDefault("") }
                if (serverAddress(listed)?.toString()?.trimEnd('/') == address.toString().trimEnd('/')) {
                    keep(if (link.server.web) link.copy(server = server) else link.copy(alternate = server))
                    editing = false
                    note = "在外地址已保存"
                    round++
                } else unlisted = server
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                trouble = when {
                    e is javax.net.ssl.SSLException -> "电视不认这个网址的证书。在外地址要用正规证书的 https，比如反代上申请的 Let's Encrypt。"
                    e.message == "服务身份或版本不匹配" -> "这个网址上不是「${link.server.name}」，或者它转发到的不是网页端口 18561。"
                    else -> e.tvMessage("这个网址连不上")
                }
            }
            finally { busy = false }
        }
    }

    Column(Modifier.carPage().fillMaxWidth(if (LocalCarFrame.current == null) .9f else 1f).padding(vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            FerryBrand()
            StageNav("返回设置", TvGlyph.Back, onClick = onBack)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("连接", color = Ink, fontSize = 32.sp, fontWeight = FontWeight.SemiBold)
            Text("${link.server.name} · 在家走局域网直连，出门或家里不通时自动改走在外地址", color = Muted, fontSize = 16.sp)
        }
        if (confirmForget) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("断开「${link.server.name}」？", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                if (kept != null) CarForgetAsk(kept, first, forget) { confirmForget = false }
                else Text("这台电视会忘掉它，要再连得重新配对。", color = Muted, fontSize = 16.sp)
                if (kept == null) Row(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton("断开", Modifier.focusRequester(first)) { forget(false) }
                    TvButton("取消") { confirmForget = false }
                }
            }
            LaunchedEffect(kept != null) { withFrameNanos {}; runCatching { first.requestFocus() } }
            return@Column
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RouteRow("在家", home?.address?.let(::shown), home != null && home.address == link.server.address, reach[Route.Home],
                empty = "回家连上同一个网络后会自己找到", modifier = Modifier.focusRequester(first), enabled = home != null && !busy) { home?.let(::use) }
            if (editing && unlisted != null) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("在这个网址上配对一次", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Text("${shown(unlisted!!.address)} 能连上「${link.server.name}」，但还不是服务器登记的在外地址。为了不把电视的登录凭据交给没核实过的网站，要从这个网址配对一次：电视显示配对码，在网页上输入并验证管理密码。在家地址照旧保留。",
                        color = Muted, fontSize = 16.sp)
                    Text("也可以先在网页「设置 › 连接」里把它填为在外地址，电视会自己同步，不用配对。", color = Muted, fontSize = 15.sp)
                    Row(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvButton("用这个网址配对", Modifier.focusRequester(field), primary = true) { unlisted?.let(repairAt) }
                        TvButton("取消") { unlisted = null; editing = false }
                    }
                }
                LaunchedEffect(Unit) { withFrameNanos {}; runCatching { field.requestFocus() } }
            } else if (editing) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvInput(draft, { draft = it; trouble = "" }, "https://music.example.com", Modifier.focusRequester(field).focusProperties { down = save }, editFirst = true, submit = ::saveAway)
                    Text("填 TrackFerry 网页在外用的那个 https 网址。和服务器登记的在外地址一样就直接保存，不一样要在那个网址上配对一次。", color = Muted, fontSize = 15.sp)
                    Row(Modifier.hang(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvButton(if (busy) "正在核对…" else "保存", Modifier.focusRequester(save), enabled = !busy && draft.isNotBlank(), primary = true, onClick = ::saveAway)
                        TvButton("取消", enabled = !busy) { editing = false; trouble = "" }
                    }
                }
            } else {
                RouteRow("在外", away?.address?.let(::shown), away != null && away.address == link.server.address, reach[Route.Away],
                    empty = handText("还没有，按确认添加", "还没有，点一下添加"), enabled = !busy) {
                    if (away == null) { draft = ""; editing = true } else use(away)
                }
            }
        }
        val message = trouble.ifBlank { note }
        if (message.isNotBlank()) Text(message, color = if (trouble.isNotBlank()) Accent else Teal, fontSize = 16.sp)
        if (!editing) Row(Modifier.hang().then(if (LocalCarFrame.current?.slim == true) Modifier.horizontalScroll(rememberScrollState()) else Modifier), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton("检测线路", enabled = !busy) { note = ""; trouble = ""; round++ }
            if (away != null) TvButton("修改在外地址", enabled = !busy) { draft = away.address.toString().trimEnd('/'); editing = true }
            TvButton("重新配对", enabled = !busy, onClick = repair)
            TvButton("换一台服务器", enabled = !busy) { confirmForget = true }
        }
    }
}

internal fun shown(address: okhttp3.HttpUrl): String {
    val url = address.toString().removePrefix("https://").trimEnd('/')
    return if (address.port == 443) url.replace(":443", "") else url
}

/** 一条线路：名字、地址，右边是正在用 / 通不通。确认键改走这条，还没有的就去添加。 */
@Composable
internal fun RouteRow(label: String, address: String?, inUse: Boolean, reach: Reach?, empty: String, modifier: Modifier = Modifier,
                     enabled: Boolean = true, onClick: () -> Unit) {
    val (focused, light) = rememberFocusLight()
    FerryTile(modifier.fillMaxWidth().height(76.dp).onFocusChanged { light(it.isFocused) }, enabled = enabled, selected = inUse, onClick = onClick) {
        Row(Modifier.fillMaxSize().padding(horizontal = 22.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.width(56.dp), color = Ink, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            FitText(address ?: empty, Modifier.weight(1f), color = if (address == null) Muted else Ink.copy(alpha = .9f), fontSize = 18.sp)
            if (address != null) {
                val (text, tone) = when (reach) {
                    null, Reach.Asking -> "检测中" to Muted
                    is Reach.Up -> (if (inUse) "正在用 · ${reach.ms} ms" else if (focused) "按确认改走这条" else "可用 · ${reach.ms} ms") to (if (inUse) Teal else Ink.copy(alpha = .8f))
                    is Reach.Down -> (if (inUse) "正在用 · 现在不通" else reach.why.takeIf { it != "连不上" }?.let { "不通 · $it" } ?: "不通") to Accent
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(when (reach) {
                        is Reach.Up -> if (inUse) Teal else Ink.copy(alpha = .5f)
                        is Reach.Down -> Accent
                        else -> Color.Transparent
                    }))
                    Text(text, color = tone, fontSize = 16.sp)
                }
            }
        }
    }
}
