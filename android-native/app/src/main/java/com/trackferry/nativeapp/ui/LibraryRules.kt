package com.trackferry.nativeapp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.URLEncoder

internal data class ListRulesValue(
    val excluded: Boolean = false,
    val ordered: Boolean = false,
    val remember: Boolean = false,
    val byTitle: Boolean = false,
)

/** 只展示服务端确认过的规则，保存中不接受第二次操作，也不采纳之前发出的读取。 */
internal class LibraryRules {
    var value by mutableStateOf(ListRulesValue())
        private set
    var listening by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var revision = 0
        private set

    fun read(root: JSONObject, at: Int) {
        if (busy || at != revision) return
        val l = root.optJSONObject("listening")
        listening = l != null
        value = ListRulesValue(root.optBoolean("random_excluded"), l?.optBoolean("ordered") == true,
            l?.optBoolean("remember") == true, l?.optBoolean("by_title") == true)
    }

    suspend fun save(next: ListRulesValue, put: suspend (String, JSONObject) -> JSONObject): Boolean {
        if (busy || next == value) return false
        busy = true
        revision++
        error = null
        try {
            return playbackResult {
                if (next.excluded != value.excluded) {
                    val res = put("random-exclusion", JSONObject().put("exclude", next.excluded))
                    next.copy(excluded = res.getBoolean("random_excluded"))
                } else {
                    val res = put("listening", JSONObject().put("ordered", next.ordered)
                        .put("remember", next.remember).put("by_title", next.byTitle))
                    next.copy(ordered = res.optBoolean("ordered", next.ordered),
                        remember = res.optBoolean("remember", next.remember), byTitle = res.optBoolean("by_title", next.byTitle))
                }
            }.onSuccess { value = it }.onFailure { error = it.message ?: "顺序与进度没有保存" }.isSuccess
        } finally {
            revision++
            busy = false
        }
    }
}

@Composable
internal fun rememberRuleChange(id: String, state: LibraryRules, reload: suspend () -> Unit): (ListRulesValue) -> Unit {
    val session = LocalListSession.current
    val active = LocalTabActive.current
    val scope = key(id, session, active) { rememberCoroutineScope() }
    val path = remember(id) { "/api/lists/" + URLEncoder.encode(id, "UTF-8").replace("+", "%20") }
    return { next ->
        if (active && !state.busy) scope.launch {
            val refresh = next.excluded == state.value.excluded
            val ok = state.save(next) { route, body ->
                checkNotNull(session) { "未连接服务器" }.request("PUT", "$path/$route", body)
            }
            if (ok && refresh) reload()
        }
    }
}
