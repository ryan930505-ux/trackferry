package com.trackferry.nativeapp.network

import org.json.JSONObject

/** 列表的来历：怎么来的、歌从哪来、为什么这么排。文字由服务端统一写好，各端照着显示。 */
data class ListAbout(val summary: String, val points: List<String>) {
    companion object {
        fun from(root: JSONObject?): ListAbout? {
            val o = root?.optJSONObject("about") ?: return null
            val summary = o.optString("summary").takeIf { it.isNotBlank() } ?: return null
            val arr = o.optJSONArray("points")
            val points = buildList { if (arr != null) for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(::add) }
            return ListAbout(summary, points)
        }
    }
}
