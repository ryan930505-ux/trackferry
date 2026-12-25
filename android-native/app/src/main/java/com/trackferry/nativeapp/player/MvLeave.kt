package com.trackferry.nativeapp.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

// 看 MV 时原来的歌怎么停、看完怎么接。与网页 web/src/mv.ts 的 leave 一致；
// 真正的暂停、继续由调用的人给进来，这里不碰界面和播放器。

/** 正在别的设备上放着的同一首歌。 */
interface MvFar {
    enum class State { /** 真停在这首 */ HELD, /** 在响 */ PLAYING, /** 小爱在说话、正要接着放，说不准 */ BUSY, /** 已经不在了 */ GONE, /** 换了别的歌 */ OTHER }

    val name: String
    /** 停下来，确认停了才算成；没停下来就抛出原因。 */
    suspend fun stop()
    fun state(): State
    suspend fun resume()
    /** 放下一首；后面没有歌了就停在这里，不算出错。 */
    suspend fun next()
}

/** 本机的播放器。 */
interface MvDeck {
    /** [list] 是它所在的那份列表，只用来认是不是同一份。 */
    class Song(val key: String, val track: Long?, val on: Boolean, val count: Int, val list: Any? = null)

    /** 本机队列里眼前这首；没有是 null。 */
    fun song(): Song?
    fun toggle()
    fun next()
}

/**
 * 创建时就让本机正在放的歌停下，给 MV 让出声音，并记住怎么回去。都在 [scope] 的同一个线程上用。
 * [scope] 要比播放页活得久：关掉以后可能还在等音箱停稳。
 */
class MvLeave(
    val track: Long,
    private val deck: MvDeck,
    far: MvFar?,
    private val scope: CoroutineScope,
    /** 再试时那边已经换了：重新看看它是不是又在放这首。 */
    private val again: () -> MvFar? = { null },
    /** 上一次关掉后还在等停稳再恢复；重开时接过原停歌记录。 */
    carry: MvLeave? = null,
    private val tell: (String) -> Unit
) {
    var far: MvFar? = carry?.far ?: far
        private set
    private val song = deck.song()
    private val was = song?.on == true
    private val mine = song != null && song.track == track
    private val farMine = carry == null || carry.track == track
    private var quiet: Deferred<Result<Unit>>? = carry?.quiet // 没请它停过，就不用管它
    private var pending: Job? = null // 还在等停稳，还没发出「接着放」或「下一首」
    private var sent: Job? = null // 「接着放」已经发出去，还没办完
    private val before: Job? = carry?.sent // 上一次的「接着放」办完了再请它停
    private var refused = false // 上次没请停
    var over = false
        private set

    init {
        if (was) deck.toggle()
    }

    /** 请别处的歌停下，确认停稳了才返回；失败了可以再叫一次，已经停了的不再去请。本机的歌当场就停了，不用等。 */
    suspend fun hush() {
        if (quiet == null && refused && far?.state().let { it == MvFar.State.GONE || it == MvFar.State.OTHER }) far = again()
        val f = far ?: return
        val stopped = refused && f.state() == MvFar.State.HELD
        val asked = quiet ?: scope.async {
            try {
                before?.join()
                Result.success(if (stopped) Unit else f.stop())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }.also { quiet = it }
        asked.await().onFailure {
            if (quiet === asked) quiet = null
            refused = true
            throw it
        }
    }

    /** 中途关掉：回到原来的歌和秒数。 */
    fun back() = once {
        resume()
        farGoes(resumes = true) { it.resume() }
    }

    /** 完整看完：原来放着这首的放下一首，原来就停着的还停着，从别处点进来的回到原来的歌。 */
    fun done() = once {
        if (far != null && quiet != null) {
            farGoes(resumes = !farMine) { if (farMine) it.next() else it.resume() }
            if (!mine) resume()
        } else if (!mine) {
            resume()
        } else if (was && same() && deck.song()!!.count > 1) {
            deck.next() // 只有这一首时没有下一首，就停在这里
        }
    }

    /** 什么都不接：歌已经在别处响了，或睡眠定时到了。 */
    fun drop() = once {}

    /** 关掉后又重开：远端恢复还没发出就取消，已经发出还没办完就等它办完再请停。返回是否要接过那台设备。 */
    internal fun cancelResume(): Boolean {
        if (sent != null) {
            quiet = null // 它正要响起来，得重新请停
        } else {
            val job = pending?.takeIf { it.isActive } ?: return false
            job.cancel()
            pending = null
        }
        over = false
        return true
    }

    private inline fun once(act: () -> Unit) {
        if (over) return
        over = true
        act()
    }

    /** 停的时候是哪首，现在还是哪首、还停着，才动它。 */
    private fun same(): Boolean {
        val now = deck.song()
        return now != null && song != null && now.key == song.key && !now.on
    }

    private fun resume() {
        if (was && same()) deck.toggle()
    }

    private fun farGoes(resumes: Boolean, go: suspend (MvFar) -> Unit) {
        val f = far ?: return
        val asked = quiet ?: return
        pending = scope.launch {
            try {
                if (asked.await().isFailure) return@launch
            } finally {
                pending = null
            }
            when (f.state()) {
                MvFar.State.GONE -> return@launch tell("${f.name}上的歌已经停了，要听就重新点一次")
                MvFar.State.OTHER -> return@launch
                else -> Unit
            }
            if (resumes) sent = coroutineContext[Job]
            try {
                go(f)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tell("${f.name}没能接着放：${e.message ?: "没有回应"}")
            } finally {
                sent = null
            }
        }
    }
}
