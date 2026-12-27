package com.trackferry.nativeapp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.trackferry.nativeapp.TrackFerryApp
import com.trackferry.nativeapp.core.LibraryHead
import com.trackferry.nativeapp.core.libraryArtists
import com.trackferry.nativeapp.core.libraryFrom
import com.trackferry.nativeapp.network.AdminApiHelper
import kotlinx.coroutines.delay

/** 上次读到的，按服务器和账号记；回到曲库页先摆出来，数字不跳。 */
private val kept = HashMap<String, LibraryHead>()

/**
 * 曲库页标题下那行的歌手数和来源。离线、没登录时是 null，界面退回本机镜像里的数。
 * 只有服务端正在扫描或同步时才隔 5 秒再问一次，平时问一次就停；离开页面或切到后台不问。
 */
@Composable
internal fun rememberLibraryHead(app: TrackFerryApp?, live: Boolean, revision: Any?, listening: Boolean): LibraryHead? {
    if (app == null || !live) return null
    val me by app.currentMe.collectAsState()
    val key = "${app.activeBaseUrl()}|${me.userId}|$listening"
    var head by remember(key) { mutableStateOf(kept[key]) }
    val owner = LocalLifecycleOwner.current
    val active = LocalTabActive.current
    LaunchedEffect(key, revision, me.canSettings, active) {
        if (!active) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val status = AdminApiHelper.requestJson(app, "GET", "/api/library").getOrNull()
                val library = status?.optJSONObject("library") ?: break
                // 来源只有能改设置的人读得到；读不到就不写，不猜
                val fn = if (listening || !me.canSettings) null else AdminApiHelper.requestJson(app, "GET", "/api/feiniu").getOrNull()
                val from = if (listening || !me.canSettings) null else fn?.let { libraryFrom(it, library.optInt("tracks")) }
                val next = LibraryHead(libraryArtists(status), from, library.optBoolean("running"),
                    fn?.optJSONObject("feiniu")?.optBoolean("expired") == true)
                kept[key] = next
                head = next
                if (!next.running) break
                delay(5_000)
            }
        }
    }
    return head
}
