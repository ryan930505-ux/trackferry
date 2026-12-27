package com.trackferry.nativeapp.network

import org.json.JSONObject

internal data class WriteTarget(
    val id: String, val name: String, val status: String, val message: String = "",
    val added: Int = 0, val queued: Int = 0, val unchanged: Int = 0,
) {
    val detail get() = message.ifBlank {
        when (status) {
            "changed" -> "已更新"
            "queued" -> "正在转存到曲库，完成后自动同步"
            else -> "没变化"
        }
    }
}

internal data class WriteResults(val targets: List<WriteTarget>) {
    val incomplete get() = targets.any { it.status == "failed" || it.status == "skipped" }
    /** 界面已经离开时，用一句话说清哪几处没成功。 */
    val problems get() = targets.filter { it.status == "failed" || it.status == "skipped" }.joinToString("；") { "${it.name}：${it.detail}" }
    val failedIds get() = targets.filter { it.status == "failed" }.map { it.id }

    fun withRetry(retry: WriteResults): WriteResults {
        val byId = retry.targets.associateBy { it.id }
        check(byId.keys == failedIds.toSet()) { "未收到全部重试结果，请刷新后核对" }
        return WriteResults(targets.map { byId[it.id] ?: it })
    }

    companion object {
        fun parse(root: JSONObject, ids: List<String> = emptyList()): WriteResults {
            val array = root.optJSONArray("targets") ?: error("未收到写入结果，请刷新后核对")
            val targets = List(array.length()) { index ->
                val t = array.getJSONObject(index)
                val id = t.getString("id")
                val status = t.getString("status")
                check(id.isNotBlank() && status in setOf("changed", "unchanged", "queued", "failed", "skipped")) {
                    "未收到有效的写入结果，请刷新后核对"
                }
                WriteTarget(id, t.optString("name").ifBlank { id }, status, t.optString("message"),
                    t.optInt("added"), t.optInt("queued"), t.optInt("unchanged"))
            }
            val received = targets.map { it.id }.toSet()
            check(received.isNotEmpty() && received.size == targets.size && (ids.isEmpty() || received == ids.toSet())) {
                "未收到全部写入结果，请刷新后核对"
            }
            return WriteResults(targets)
        }
    }
}

internal data class FavoriteState(val favorite: Boolean, val locations: List<Pair<String, String>>) {
    val needsChoice get() = locations.size > 1
}

internal data class FavoriteWrite(val favorite: Boolean, val results: WriteResults)
