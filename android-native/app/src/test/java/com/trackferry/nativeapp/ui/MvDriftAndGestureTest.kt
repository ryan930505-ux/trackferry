package com.trackferry.nativeapp.ui

import com.trackferry.nativeapp.model.CommentItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MV 弹幕调度、双击累加与横划进度换算的纯逻辑单元测试。
 */
class MvDriftAndGestureTest {
    private fun comments(n: Int = 8): List<CommentItem> = (1..n).map { i ->
        CommentItem(
            id = "c$i",
            author = "听众$i",
            content = "这是第 $i 条用来测试弹幕排行的虚构热评",
            likeCount = 1000 * i,
            timeLabel = "2020",
            liked = false,
        )
    }

    @Test
    fun driftLaneCountSpeedTopAndTruncationFollowSpec() {
        assertEquals(3, mvDriftLanes(560f))
        assertEquals(3, mvDriftLanes(800f))
        assertEquals(2, mvDriftLanes(559f))
        assertEquals(2, mvDriftLanes(412f))

        // 每秒走屏宽 1/15，限制在 56..128
        assertEquals(56f, mvDriftSpeedDpPerSec(400f), 0.01f)
        assertEquals(60f, mvDriftSpeedDpPerSec(900f), 0.01f)
        assertEquals(128f, mvDriftSpeedDpPerSec(2400f), 0.01f)

        // 第一行距顶：常规 72、矮屏 62、收起 12，且始终让开顶部挖孔
        assertEquals(72f, mvDriftFirstLaneTopDp(short = false, controlsHidden = false, topSafeDp = 0f), 0.01f)
        assertEquals(62f, mvDriftFirstLaneTopDp(short = true, controlsHidden = false, topSafeDp = 0f), 0.01f)
        assertEquals(12f, mvDriftFirstLaneTopDp(short = true, controlsHidden = true, topSafeDp = 0f), 0.01f)
        assertEquals(82f, mvDriftFirstLaneTopDp(short = false, controlsHidden = false, topSafeDp = 28f), 0.01f)
        assertEquals(28f, mvDriftFirstLaneTopDp(short = true, controlsHidden = true, topSafeDp = 28f), 0.01f)

        // 超过 26 字截短并带省略号
        val longText = "一二三四五六七八九十".repeat(3)
        val truncated = mvDriftText(longText)
        assertEquals(27, truncated.codePointCount(0, truncated.length))
        assertTrue(truncated.endsWith("…"))
    }

    @Test
    fun driftSameLaneNeverOverlapsAndRespectsInterval() {
        val engine = MvDriftEngine(comments(12), viewportWidthDp = 900f, viewportHeightDp = 412f, calm = false)
        assertEquals(2, engine.lanes)

        // 按 0.2s 步进跑 40 秒，每一步都核验同行间距 >= 72dp、任意两条不重叠
        var totalSpawned = 0
        val seenKeys = mutableSetOf<Int>()
        for (step in 0..200) {
            engine.step(0.2f)
            val active = engine.active()
            active.forEach { item ->
                if (seenKeys.add(item.key)) totalSpawned++
            }
            for (lane in 0 until engine.lanes) {
                val inLane = active.filter { it.lane == lane }.sortedBy { it.bornSec }
                for (i in 0 until inLane.lastIndex) {
                    val older = inLane[i]
                    val newer = inLane[i + 1]
                    val olderRight = engine.itemLeftDp(older) + older.widthDp
                    val newerLeft = engine.itemLeftDp(newer)
                    assertTrue(
                        "同行第 ${older.key} 和 ${newer.key} 间距 ${newerLeft - olderRight}dp < 72dp",
                        newerLeft - olderRight >= MV_DRIFT_GAP_DP - 0.5f,
                    )
                }
            }
        }
        assertTrue("40 秒内应连续投放多条弹幕，实际 $totalSpawned", totalSpawned >= 8)
    }

    @Test
    fun driftFreezesWhenNoStepAndCalmModeStaysInPlaceFor7Seconds() {
        val moving = MvDriftEngine(comments(4), viewportWidthDp = 900f, viewportHeightDp = 600f, calm = false)
        moving.step(0f)
        moving.step(1.0f)
        val first = moving.active().first()
        val xBeforePause = moving.itemLeftDp(first)
        // 暂停时不推进（相当于 dt = 0），位置一像素不动
        moving.step(0f)
        assertEquals(xBeforePause, moving.itemLeftDp(first), 0.001f)

        // 关动效模式：原地淡入淡出，7 秒后消失，横坐标不移动
        val calm = MvDriftEngine(comments(4), viewportWidthDp = 900f, viewportHeightDp = 412f, calm = true)
        calm.step(0f)
        val calmFirst = calm.active().first()
        val x0 = calm.itemLeftDp(calmFirst)
        calm.step(3.0f)
        assertEquals("关动效时弹幕不能横移", x0, calm.itemLeftDp(calmFirst), 0.001f)
        assertEquals(1f, calm.calmAlpha(calmFirst), 0.01f)
        calm.step(4.2f)
        assertTrue("7 秒后关动效弹幕应淡出移除", calm.active().none { it.key == calmFirst.key })
    }

    @Test
    fun doubleTapAccumulatesWithin300MsAndResetsOnDirectionOrTimeout() {
        val tracker = MvTapTracker()
        // 首次点击不算双击
        assertNull(tracker.onTap(1_000L, dir = 1, currentHop = null, canSeek = true))
        // 200ms 内同侧第二次 -> 前进 10 秒
        val hop1 = tracker.onTap(1_200L, dir = 1, currentHop = null, canSeek = true)
        assertNotNull(hop1)
        assertEquals(1, hop1!!.dir)
        assertEquals(10, hop1.seconds)
        // 再 200ms 内同侧第三次 -> 累加到 20 秒
        val hop2 = tracker.onTap(1_400L, dir = 1, currentHop = hop1, canSeek = true)
        assertNotNull(hop2)
        assertEquals(20, hop2!!.seconds)
        // 超过 300ms -> 不触发双击
        assertNull(tracker.onTap(1_750L, dir = 1, currentHop = hop2, canSeek = true))
        // 换到左半边 -> 先单点再双击，从后退 10 秒重算
        assertNull(tracker.onTap(2_000L, dir = -1, currentHop = hop2, canSeek = true))
        val back1 = tracker.onTap(2_220L, dir = -1, currentHop = hop2, canSeek = true)
        assertNotNull(back1)
        assertEquals(-1, back1!!.dir)
        assertEquals(10, back1.seconds)
    }

    @Test
    fun horizontalSwipeConvertsFullWidthToTwoMinutesOrSongLength() {
        // 长于 2 分钟的视频（5 分钟）：划满一屏 = 2 分钟，半屏 = 1 分钟
        assertEquals(180_000L, mvSwipeSeekTargetMs(fromMs = 60_000L, deltaXPx = 800f, widthPx = 800f, totalMs = 300_000L))
        assertEquals(120_000L, mvSwipeSeekTargetMs(fromMs = 60_000L, deltaXPx = 400f, widthPx = 800f, totalMs = 300_000L))
        assertEquals(0L, mvSwipeSeekTargetMs(fromMs = 30_000L, deltaXPx = -400f, widthPx = 800f, totalMs = 300_000L))

        // 短于 2 分钟的视频（90 秒）：划满一屏 = 整首（90 秒），半屏 = 45 秒
        assertEquals(90_000L, mvSwipeSeekTargetMs(fromMs = 0L, deltaXPx = 800f, widthPx = 800f, totalMs = 90_000L))
        assertEquals(45_000L, mvSwipeSeekTargetMs(fromMs = 0L, deltaXPx = 400f, widthPx = 800f, totalMs = 90_000L))
        assertEquals(90_000L, mvSwipeSeekTargetMs(fromMs = 80_000L, deltaXPx = 400f, widthPx = 800f, totalMs = 90_000L))
    }
}
