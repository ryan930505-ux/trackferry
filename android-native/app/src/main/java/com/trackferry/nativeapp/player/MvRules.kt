package com.trackferry.nativeapp.player

import android.content.pm.ActivityInfo
import com.trackferry.nativeapp.data.libraryNumber
import com.trackferry.nativeapp.model.Track
import java.util.Locale

// 歌曲的 MV：这台手机放不放得了、选哪一个、横屏铺满与管理入口规则。与网页 web/src/mv.ts 一致，不碰界面和播放器。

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
    val size: Long = 0,
    val auto: Boolean = false,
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

    /** 手机横屏看这个比例的视频时，默认要不要铺满屏宽（上下略裁）。竖版、4:3，或铺满裁掉超过四分之一时默认完整画面。 */
    fun autoCropMV(videoRatio: Float, viewRatio: Float): Boolean {
        if (!(videoRatio > 1.4f) || !(viewRatio > 1f)) return false
        val keep = minOf(videoRatio / viewRatio, viewRatio / videoRatio)
        return 1f - keep <= 0.25f
    }
}

/** MV 管理入口（指定/更换/取消/恢复自动）的显隐判断规则，和网页、Windows 保持一致。 */
object MvManagePolicy {
    /** 只有曲库里编号为正整数的歌才能指定或更换 MV，在线歌不出现指定入口。 */
    fun isManageableTrack(track: Track?): Boolean = track?.libraryNumber() != null

    /** 全功能管理员 + 非纯听模式 + 非演示模式 + 服务端支持管理接口 + 曲库歌曲。 */
    fun canManageTrack(
        track: Track?,
        canSettings: Boolean,
        listeningMode: Boolean,
        sandboxMode: Boolean,
        adminSupported: Boolean,
    ): Boolean = canSettings && !listeningMode && !sandboxMode && adminSupported && isManageableTrack(track)

    /** 歌曲菜单是否显示「更换 MV / 指定 MV」：可管理且扫到过视频（或这首歌已有 MV）。 */
    fun showTrackMenuManage(
        track: Track?,
        hasMv: Boolean,
        anyVideo: Boolean,
        canSettings: Boolean,
        listeningMode: Boolean,
        sandboxMode: Boolean,
        adminSupported: Boolean,
    ): Boolean = canManageTrack(track, canSettings, listeningMode, sandboxMode, adminSupported) && (anyVideo || hasMv)

    /** 看 MV 底部栏是否显示「换一个 / 更换 MV」按钮：多视频时普通成员也能换着看。 */
    fun showPlayerSwap(itemCount: Int, canManageCurrentTrack: Boolean): Boolean =
        itemCount > 1 || canManageCurrentTrack
}

/** 系统小窗（画中画）里的收起与失败提示规则。 */
object MvPipPolicy {
    /** 仍在系统小窗里但已经没有正在看的 MV（放完或因别的原因关掉）时，收起小窗把任务退回后台。 */
    fun shouldDismissPictureInPicture(inPictureInPicture: Boolean, hasActiveMv: Boolean): Boolean =
        inPictureInPicture && !hasActiveMv

    /** 小窗里放不了、中途断开、等音箱停、音箱没停下或等同意用流量时都显示一行小字，放大后仍看得到完整说明和按钮。 */
    fun showFailureHint(inPictureInPicture: Boolean, phase: MvPhase): Boolean =
        inPictureInPicture && (
            phase == MvPhase.FAILED ||
                phase == MvPhase.BLOCKED ||
                phase == MvPhase.HUSHING ||
                phase == MvPhase.HELD ||
                phase == MvPhase.ASKING
            )

    /** 小窗里那一行小字；和放不了时一样只写一句，点开看完整说明。 */
    fun hintText(phase: MvPhase, far: String = ""): String? = when (phase) {
        MvPhase.FAILED, MvPhase.BLOCKED -> "放不了，点开看看"
        MvPhase.HUSHING -> if (far.isNotBlank()) "等${far}停下，点开看看" else "等音箱停下，点开看看"
        MvPhase.HELD -> if (far.isNotBlank()) "${far}没停下，点开看看" else "音箱没停下，点开看看"
        MvPhase.ASKING -> "用流量看 MV？点开看看"
        else -> null
    }
}

/** 手机（最短边 < 600dp）主动点「横屏」后点退出时先固定竖屏，关掉 MV 再恢复进入前方向；平板和未点过「横屏」的不改。 */
object MvOrientationPolicy {
    const val PHONE_MAX_SHORT_SIDE_DP = 600f

    fun isPhone(widthDp: Float, heightDp: Float): Boolean =
        minOf(widthDp, heightDp) < PHONE_MAX_SHORT_SIDE_DP

    fun shouldLockPortraitAfterExit(
        wasLockedWide: Boolean,
        tallVideo: Boolean,
        widthDp: Float,
        heightDp: Float,
    ): Boolean = wasLockedWide && !tallVideo && isPhone(widthDp, heightDp)

    fun targetOrientation(
        origOrientation: Int,
        lockedWide: Boolean,
        forcedPortrait: Boolean,
        tallVideo: Boolean,
        leaving: Boolean,
    ): Int = when {
        leaving -> origOrientation
        lockedWide -> if (tallVideo) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        forcedPortrait -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        else -> origOrientation
    }
}
