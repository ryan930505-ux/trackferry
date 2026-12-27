package com.trackferry.nativeapp

import android.graphics.Bitmap
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.trackferry.nativeapp.core.SourceCatalog
import com.trackferry.nativeapp.core.SourceMeta
import com.trackferry.nativeapp.design.DesignTokens
import com.trackferry.nativeapp.design.LocalPalette
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.ui.FlowRecord
import com.trackferry.nativeapp.ui.FlowVerticalRiverStage
import com.trackferry.nativeapp.ui.LocalTabActive
import com.trackferry.nativeapp.ui.buildFlowLanes
import com.trackferry.nativeapp.ui.flowLight
import com.trackferry.nativeapp.ui.flowOfCommand
import com.trackferry.nativeapp.ui.flowOfLive
import com.trackferry.nativeapp.ui.flowOfPush
import com.trackferry.nativeapp.ui.flowParts
import com.trackferry.nativeapp.ui.flowPhase
import com.trackferry.nativeapp.ui.flowSecs
import com.trackferry.nativeapp.ui.flowProbes
import com.trackferry.nativeapp.ui.flowOfRun
import com.trackferry.nativeapp.ui.flowRows
import com.trackferry.nativeapp.ui.flowShown
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/** 流转连线：来源认得对，整条线从头接到音箱。JSON 的字段与服务端 store.TakeoverRun、live.Flow 一致。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class FlowRiverTest {
    @get:Rule
    val rule = createComposeRule()

    private val server = "subsonic-demo1"
    private val steps = """[{"step":"stop1","at_ms":100,"ok":true},{"step":"play","at_ms":200,"ok":true},{"step":"fetched","at_ms":280,"ok":true},{"step":"confirmed","at_ms":300,"ok":true}]"""
    private fun run(song: String, outcome: String = "confirmed", s: String = steps) = JSONObject(
        """{"id":9,"device_id":"d1","device_name":"客厅音箱","kind":"push","source":"林渡舟 - 夜渡潮声","started_ms":1000,"finished_ms":5000,"outcome":"$outcome","steps":$s,"song":$song}""",
    )
    private val online = """{"track_id":0,"title":"夜渡潮声","artist":"林渡舟","online":"$server:1","source":"$server","duration_ms":211000}"""
    private val library = """{"track_id":7,"title":"夜渡潮声","artist":"林渡舟"}"""
    private val link = """{"track_id":0,"title":"门铃提示音","artist":""}"""
    private fun push(song: String) = flowOfPush(run(song), { null }, { "17:42" })
    private fun voice() = flowOfCommand(
        JSONObject(
            """{"id":5,"device_id":"d1","device_name":"客厅音箱","query":"播放夜渡潮声","upstream_ms":100,"seen_ms":1000,"route":{"decision":"online","source":"kugou","title":"夜渡潮声","artist":"林渡舟","ms":900,"layers":[
            {"name":"library","state":"miss","ms":60},{"name":"$server","state":"timeout","ms":800},{"name":"kuwo","state":"restricted","ms":300},{"name":"kugou","state":"hit","ms":640},{"name":"migu","state":"disabled","ms":0}]}}""",
        ),
        run(online).put("started_ms", 1900), { null }, { "17:42" },
    )

    @Before
    fun learn() = SourceCatalog.learnSources(listOf(SourceMeta(source = server, label = "河口电台", brand = "navidrome", badge = "", enabled = true)))

    @After
    fun forget() = SourceCatalog.resetForTest()

    @Test
    fun longListsFoldIntoOneRowAndKeepRequests() {
        fun auto(id: Int, dev: String) = flowOfPush(
            JSONObject("""{"id":$id,"device_id":"$dev","kind":"push","started_ms":$id,"outcome":"confirmed","song":{"title":"歌$id","track_id":$id,"list":"歌单“测试”","auto":true}}"""), { null }, { "" })
        fun said(id: Int, dev: String) = flowOfCommand(JSONObject("""{"id":$id,"query":"播放夜渡潮声","device_id":"$dev","seen_ms":$id}"""), null, { null }, { "" })
        val long = (300 downTo 1).map { auto(it, "d${it % 3}") }
        val rows = flowRows(long + said(0, "d0"))
        assertEquals(listOf(100, 100, 100, 1), rows.map { it.songs.size })
        assertEquals("连播歌单“测试”", rows.first().chain)
        assertEquals("播放夜渡潮声", rows.last().record.said)
        // 中间一句口令把连播分成两段，展开的那段每首都在
        val split = flowRows(listOf(auto(6, "d1"), said(5, "d1"), auto(4, "d1"), auto(3, "d1"), said(1, "d1")), opened = "r3")
        assertEquals(listOf("+c5", "c5", "+c1", "r4", "r3", "c1"), split.map { it.key })
        // 读满 500 条还没到这段的开头才提示
        val older = (500 downTo 1).map { auto(it, "d1") }
        assertTrue(flowRows(older.take(3), "r500", older).last().more)
        assertEquals(500, flowRows(older.take(3), "r500", older).count { it.inChain })
        assertFalse(flowRows(older.take(3), "r500", older.drop(1)).any { it.more })
    }

    @Test
    fun rowsFollowTheCasesSharedWithTheWeb() {
        fun flows(a: org.json.JSONArray) = (0 until a.length()).map { i ->
            val f = a.getJSONObject(i)
            val id = f.getString("id")
            val command = JSONObject("""{"id":0,"kind":"command","command_id":${id.drop(1)}}""")
            (if (f.optBoolean("cut")) flowOfRun(command, { null }, { "" }) else push(library)).copy(
                id = id, deviceId = f.getString("device"), auto = f.optBoolean("auto"), listName = f.optString("list"), isTry = f.getString("device").isEmpty(), seenMs = id.drop(1).toLong())
        }
        fun words(a: org.json.JSONArray) = (0 until a.length()).map(a::getString)
        val cases = JSONObject(File(System.getProperty("trackferry.flow.fixtures")!!).readText()).getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val name = c.getString("name")
            val records = flows(c.getJSONArray("flows"))
            val want = (0 until c.getJSONArray("rows").length()).map(c.getJSONArray("rows")::getJSONObject)
            assertEquals(name, want.map { Triple(it.getString("key"), it.getBoolean("chain"), words(it.getJSONArray("flows"))) },
                flowRows(records).map { r -> Triple(r.key, r.chain != null, r.songs.map { it.id }) })
            if (c.has("whole")) assertEquals(name, words(c.getJSONArray("whole")),
                flowRows(records, c.getString("opened"), flows(c.getJSONArray("older"))).filter { it.inChain }.map { it.key })
        }
    }

    @Test
    fun onlyTheChosenSpeakerCounts() {
        val heard = push(library)
        assertEquals(listOf(true, true, false, true), listOf(flowShown(heard, ""), flowShown(heard, "d1"), flowShown(heard, "d2"), flowShown(heard.copy(isTry = true), "d2")))
    }

    @Test
    fun pushedSongsKeepTheirSource() {
        val r = push(online)
        assertEquals("夜渡潮声", r.said)
        assertEquals("林渡舟", r.artist)
        assertEquals(server, r.hitSourceKey)
        assertEquals("河口电台", r.hitSourceName)
        assertTrue(r.landed)
        assertEquals(300, r.landedMs)
        assertEquals("library", push(library).hitSourceKey)
    }

    @Test
    fun outsideAudioIsNotTheLibrary() {
        assertEquals("link", push(link).hitSourceKey)
        assertEquals("外部音频", push(link).hitSourceName)
        assertEquals("online", push("""{"track_id":0,"title":"a","online":"name:a"}""").hitSourceKey)
    }

    @Test
    fun everyDecisionHasItsLane() {
        for (r in listOf(push(online), push(library), push(link), voice())) for (on in listOf(emptyList(), listOf("subsonic-other"), listOf(server, "kuwo")))
            assertEquals(1, buildFlowLanes(on, r).count { it.first == r.hitSourceKey })
    }

    @Test
    fun lightNeverSkipsAStretch() {
        for (r in listOf(push(online), voice())) {
            var t = 0f
            while (t <= r.totalMs) {
                val l = flowLight(r, t)
                if (l.trunk > 0f) assertEquals(1f, l.out)
                if (l.out > 0f) assertEquals(1f, l.into)
                if (l.into >= 1f) assertEquals(1f, l.hear)
                t += 10f
            }
            val end = flowLight(r, r.totalMs.toFloat())
            assertTrue("走完时整条线都亮着：$end", end.hear == 1f && end.into == 1f && end.out == 1f && end.trunk == 1f)
        }
    }

    @Test
    fun failedAndRunningAreTold() {
        val failed = flowOfPush(run(online, "failed", """[{"step":"play","at_ms":200,"ok":true}]"""), { null }, { "" })
        assertFalse(failed.landed)
        assertEquals("没有接管成功", flowPhase(failed, failed.totalMs.toFloat()))
        assertTrue(flowLight(failed, 99_000f).trunk == 0f)
        val live = flowOfLive(
            JSONObject("""{"id":3,"kind":"push","device_id":"d1","device":"客厅音箱","said":"林渡舟 - 夜渡潮声","by":"书房电脑","seen_ms":1000,"layers":{},"done":false}""")
                .put("run", run(online, "running", """[{"step":"play","at_ms":200,"ok":true}]""")),
            4000L, { null }, { "" },
        )
        assertTrue(live.pending)
        assertEquals("r9", live.id)
        assertEquals("书房电脑", live.by)
        assertTrue(flowLight(live, 3000f).trunk in 0.1f..0.9f)
    }

    @Test
    fun fetchingWithoutConfirmedPlaybackNeverShowsSound() {
        val onlyFetch = """[{"step":"play","at_ms":50,"ok":true},{"step":"fetched","at_ms":100,"ok":true},{"step":"confirmed","at_ms":120,"ok":false}]"""
        for ((result, status) in listOf("fetched" to "已取流，播放未确认", "failed" to "没有接管成功", "cancelled" to "已取消")) {
            val r = flowOfPush(run(library, result, onlyFetch), { null }, { "" })
            assertFalse(r.landed)
            assertEquals(status, flowPhase(r, r.totalMs.toFloat()))
            assertTrue(flowLight(r, r.totalMs.toFloat()).trunk < 1f)
        }
    }

    @Test
    fun restoringTheVolumeIsStillPlayedAndTimesCountFromTheTakeover() {
        val done = """[{"step":"stop1","at_ms":100,"ok":true},{"step":"play","at_ms":200,"ok":true},{"step":"confirmed","at_ms":1200,"ok":true},{"step":"restore","at_ms":1400,"ok":true}]"""
        val r = flowOfPush(run(library, s = done), { null }, { "" })
        assertEquals("放过了", flowPhase(r, r.totalMs.toFloat()))
        assertEquals("恢复音量", r.steps.last().label)
        val parts = flowParts(r).associate { it.label to flowSecs(it.toMs - it.fromMs) }
        // 接管算到确认在播，出声是恢复音量后再留 0.9 秒
        assertEquals(mapOf("接管" to "1.2", "出声" to "1.1"), parts)
        assertEquals("2.3", flowSecs(r.totalMs))
    }

    @Test
    fun askedSourceShowsItsSongWithTheTranslatedTitle() {
        val probes = flowProbes(org.json.JSONArray("""[{"name":"netease","state":"hit","ms":90,"candidates":[
            {"title":"Night Ferry (Live)","artist":"灯塔","detail":"版本不对"},{"title":"Night Ferry","also":"夜航船","artist":"灯塔"}]},
            {"name":"kuwo","state":"miss","ms":80,"candidates":[{"title":"别的歌","artist":"某人","detail":"歌名不对"}]}]"""))
        assertEquals(listOf("Night Ferry（夜航船） · 灯塔", ""), probes.map { it.song })
    }

    @Test
    fun liveCommandReadsLayersByName() {
        val f = flowOfLive(
            JSONObject("""{"id":3,"kind":"command","command_id":5,"said":"播放夜渡潮声","upstream_ms":500,"seen_ms":1000,"layers":{"kuwo":{"state":"asking","ms":0}},"done":false}"""),
            1200L, { null }, { "" },
        )
        assertEquals("c5", f.id)
        assertFalse(f.decided)
        assertEquals(listOf("kuwo"), f.probes.filter { it.asked }.map { it.sourceKey })
        assertEquals("正在问酷我", flowPhase(f, 700f))
    }

    @Test
    fun landingAndReturningShowCurrentTimeOnTheFirstFrame() {
        rule.mainClock.autoAdvance = false
        val r = push(library).copy(open = true, phase = "playing", elapsedMs = 0L, phaseAtMs = 1000L, durationMs = 0L)
        var stage by mutableStateOf(0f)
        var active by mutableStateOf(true)
        var time = 13_000L
        var reads = 0
        rule.setContent {
            CompositionLocalProvider(LocalTabActive provides active) {
                TrackFerryTheme(ThemePreset.Night) {
                    FlowVerticalRiverStage(r, { stage }, emptyList(), reducedMotion = true,
                        serverNowMs = { reads++; time }, modifier = Modifier.fillMaxWidth().height(DesignTokens.Layout.flowStageDp))
                }
            }
        }
        rule.mainClock.advanceTimeBy(100)
        assertEquals(0, reads)
        // 手动时钟下先通知 Compose 状态已变，只推进实际显示的第一帧。
        fun nextFrame(change: () -> Unit) {
            rule.runOnIdle(change)
            Snapshot.sendApplyNotifications()
            rule.mainClock.advanceTimeByFrame()
        }
        nextFrame { stage = r.totalMs.toFloat() }
        rule.onNodeWithText("0:12").assertExists()
        assertEquals(1, reads)
        nextFrame { active = false }
        rule.mainClock.advanceTimeBy(3000)
        assertEquals(1, reads)
        time = 16_000L
        nextFrame { active = true }
        rule.onNodeWithText("0:15").assertExists()
        assertEquals(2, reads)
    }

    @Test
    fun stillRiverKeepsPlaybackTimeWithoutRedrawingTheFish() {
        rule.mainClock.autoAdvance = false
        val r = push(library).copy(open = true, phase = "playing", elapsedMs = 1000L, phaseAtMs = 1000L, durationMs = 0L)
        var time = 2000L
        var reads = 0
        lateinit var view: View
        rule.setContent {
            view = LocalView.current
            TrackFerryTheme(ThemePreset.Night) {
                FlowVerticalRiverStage(r, { r.totalMs.toFloat() }, emptyList(), reducedMotion = true,
                    serverNowMs = { reads++; time }, modifier = Modifier.fillMaxWidth().height(DesignTokens.Layout.flowStageDp))
            }
        }
        fun frame(): Bitmap {
            val b = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { view.draw(android.graphics.Canvas(b)) }
            return b
        }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText("0:02").assertExists()
        val first = frame()
        rule.mainClock.advanceTimeBy(500)
        assertTrue(first.sameAs(frame()))
        time += 1000L
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("0:03").assertExists()
        assertTrue("只需要按秒读时钟，实际 $reads 次", reads in 2..3)
    }

    @Test
    fun theLineReachesFromEndToEnd() {
        rule.mainClock.autoAdvance = false
        var record by mutableStateOf<FlowRecord?>(null)
        var theme by mutableStateOf(ThemePreset.Night)
        var view: View? = null
        rule.setContent {
            view = LocalView.current
            TrackFerryTheme(preset = theme) {
                Box(Modifier.background(LocalPalette.current.bg).padding(horizontal = DesignTokens.Layout.gutterDp)) {
                    FlowVerticalRiverStage(
                        record = record, timeMs = { record?.totalMs?.toFloat() ?: 0f }, listeningNames = listOf("客厅音箱"),
                        activeOnlineSources = listOf(server), modifier = Modifier.fillMaxWidth().height(DesignTokens.Layout.flowStageDp),
                    )
                }
            }
        }
        val shots = System.getenv("FLOW_SHOTS")?.let(::File)
        val cases = mapOf("在线歌" to push(online), "曲库歌" to push(library), "外部网址" to push(link), "语音" to voice())
        for (preset in listOf(ThemePreset.Night, ThemePreset.Mist)) for ((name, r) in cases) {
            theme = preset
            record = r
            rule.mainClock.advanceTimeBy(6_000)
            val stage = rule.onNodeWithTag("flow.river").fetchSemanticsNode().boundsInRoot
            val whole = Bitmap.createBitmap(view!!.width, view!!.height, Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { view!!.draw(android.graphics.Canvas(whole)) }
            val image = Bitmap.createBitmap(whole, stage.left.toInt(), stage.top.toInt(), stage.width.toInt(), stage.height.toInt())
            shots?.let { File(it, "安卓-$name-$preset.png").outputStream().use { o -> image.compress(Bitmap.CompressFormat.PNG, 100, o) } }
            val lane = rule.onNodeWithTag("flow.lane.${r.hitSourceKey}", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val gold = (if (preset == ThemePreset.Night) DesignTokens.NightPalette else DesignTokens.MistPalette)
            val line = gold.stone.toArgb()
            fun near(c: Int) = (0..2).sumOf { abs((c shr it * 8 and 255) - (line shr it * 8 and 255)) } < 110
            fun lit(y: Float, from: Float = 0f, to: Float = 1f) = ((from * image.width).toInt() until (to * image.width).toInt()).any { near(image.getPixel(it, y.toInt())) }
            // 图标上沿、每一段的中间都要扫到亮线
            val spots = listOf(0.14f, 0.19f, 0.28f, 0.33f, 0.575f, 0.62f, 0.64f, 0.75f, 0.79f).map { it * image.height } +
                listOf(lane.top - stage.top - 12f)
            val broken = spots.filterNot { lit(it) }
            assertTrue("$name $preset 在 ${broken.map { it / image.height }} 处断了", broken.isEmpty())
        }
        rule.onNodeWithText("900 ms 想好").assertExists()
    }
}
