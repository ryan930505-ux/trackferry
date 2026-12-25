package com.trackferry.nativeapp.player

import java.util.Locale

// 歌曲的 MV：这台手机放不放得了、选哪一个。规则与网页 web/src/mv.ts 一致，不碰界面和播放器。

/** 服务端给的一个视频。[video]、[audio] 空着是没读出来，后者也可能是没有声音。 */
data class MvItem(
    val id: Long,
    val name: String = "",
    val container: String = "",
    val video: String = "",
    val audio: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0,
    val size: Long = 0
)

/** 系统解码器怎么说。 */
enum class MvCan { YES, NO, /** 认得格式，但这个尺寸超出它声明的能力 */ OVER }

interface MvAbility {
    fun picture(codec: String, width: Int, height: Int): MvCan
    fun sound(codec: String): Boolean
}

enum class MvFit { YES, TRY, NO }
enum class MvPart { PICTURE, SOUND, BOX }

data class MvVerdict(val fit: MvFit, val part: MvPart? = null, val what: String = "")

object MvRules {
    private val pictures = mapOf(
        "h264" to "H.264", "hevc" to "HEVC（H.265）", "av1" to "AV1", "vp9" to "VP9", "vp8" to "VP8", "mpeg4" to "MPEG-4"
    )
    private val sounds = mapOf(
        "aac" to "AAC", "mp3" to "MP3", "opus" to "Opus", "vorbis" to "Vorbis", "flac" to "FLAC", "pcm" to "PCM",
        "ac3" to "AC3", "eac3" to "E-AC3", "dts" to "DTS", "truehd" to "TrueHD"
    )
    /** 播放组件拆不开的文件。 */
    private val closedBoxes = setOf("wmv")

    internal fun nameOf(codec: String): String? = pictures[codec] ?: sounds[codec]

    /** 开始之前就要判断：声音解不了时播放器照样出画面，既没声音也不报错。 */
    fun verdict(v: MvItem, can: MvAbility): MvVerdict {
        val picture = pictures[v.video]
        val sound = sounds[v.audio]
        val seen = if (picture == null) MvCan.OVER else can.picture(v.video, v.width, v.height)
        if (seen == MvCan.NO) return MvVerdict(MvFit.NO, MvPart.PICTURE, picture.orEmpty())
        if (sound != null && !can.sound(v.audio)) return MvVerdict(MvFit.NO, MvPart.SOUND, sound)
        if (v.container in closedBoxes) return MvVerdict(MvFit.NO, MvPart.BOX, v.container.uppercase(Locale.ROOT))
        return MvVerdict(if (seen == MvCan.YES && (sound != null || v.audio.isEmpty())) MvFit.YES else MvFit.TRY)
    }

    /** 先选放得了的，再选清晰的；一样时听服务端的，它把默认的排在第一个。 */
    fun choose(items: List<MvItem>, can: MvAbility): MvItem? = items
        .map { it to verdict(it, can).fit }
        .filter { it.second != MvFit.NO }
        .sortedWith(compareBy<Pair<MvItem, MvFit>> { it.second }.thenByDescending { it.first.width.toLong() * it.first.height })
        .firstOrNull()?.first

    /** 为什么放不了，说给听歌的人。 */
    fun whyNot(v: MvItem, can: MvAbility): String = whyNot(verdict(v, can))

    fun whyNot(verdict: MvVerdict): String = when (verdict.part) {
        MvPart.SOUND -> "这个 MV 的声音是 ${verdict.what} 格式，这台手机只能放出画面，放不出声音。"
        MvPart.PICTURE -> "这个 MV 的画面是 ${verdict.what} 格式，这台手机放不了。"
        MvPart.BOX -> "这个 MV 是 ${verdict.what} 文件，这台手机打不开。"
        null -> "这台手机解不开这个 MV，文件也可能不完整。"
    }

    /** 清晰度的叫法。电影画幅上下裁过，按宽来算；竖屏的反过来。 */
    fun sharpness(width: Int, height: Int): String {
        val long = maxOf(width, height)
        val short = minOf(width, height)
        if (short <= 0) return ""
        if (long >= 3800) return "4K"
        for ((edge, name) in listOf(2500 to 1440, 1900 to 1080, 1270 to 720)) {
            if (long >= edge || short >= name) return "${name}p"
        }
        return "${short}p"
    }
}
