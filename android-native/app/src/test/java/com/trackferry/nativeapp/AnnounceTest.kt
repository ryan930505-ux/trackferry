package com.trackferry.nativeapp

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.trackferry.nativeapp.design.ThemePreset
import com.trackferry.nativeapp.design.TrackFerryTheme
import com.trackferry.nativeapp.stage.AuroraMood
import com.trackferry.nativeapp.stage.orbPixel
import com.trackferry.nativeapp.ui.AnnounceBody
import com.trackferry.nativeapp.ui.PushConfig
import com.trackferry.nativeapp.ui.QuietHours
import com.trackferry.nativeapp.ui.clockAt
import com.trackferry.nativeapp.ui.clockMinutes
import com.trackferry.nativeapp.ui.clockPlace
import com.trackferry.nativeapp.ui.clockText
import androidx.compose.ui.platform.testTag
import com.trackferry.nativeapp.voice.AnnounceJob
import com.trackferry.nativeapp.voice.AnnounceKept
import com.trackferry.nativeapp.voice.AnnounceModel
import com.trackferry.nativeapp.voice.AnnounceServer
import com.trackferry.nativeapp.voice.AnnounceSpeaker
import com.trackferry.nativeapp.voice.AnnounceTarget
import com.trackferry.nativeapp.voice.AnnounceTargets
import com.trackferry.nativeapp.voice.Voice
import com.trackferry.nativeapp.voice.VoiceWav
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class AnnounceTest {
    @get:Rule
    val rule = createComposeRule()

    private class FakeVoice : Voice {
        var ended = 0
        var dropped = 0
        var closed = false
        override val level = 0.5f
        override fun begin(fresh: Boolean) = Unit
        override fun end() = ByteArray(4).also { ended++ }
        override fun drop() { dropped++ }
        override fun close() { closed = true }
    }

    private class FakeServer(count: Int) : AnnounceServer {
        val speakers = List(count) { AnnounceSpeaker("s$it", "虚构音箱$it", it == 0, false) }
        var sent: List<String>? = null
        var fail: String? = null
        var asked = 0
        override suspend fun targets() = AnnounceTargets(speakers, 60, "")
        override suspend fun send(wav: ByteArray, speakers: List<AnnounceSpeaker>, volume: Int, chime: Boolean): AnnounceJob {
            fail?.let { error(it) }
            sent = speakers.map { it.id }
            return job("waiting")
        }
        override suspend fun state(id: String) = if (++asked > 2) job("done") else job("playing")
        override suspend fun stop(id: String) = job("cancelled")
        private fun job(state: String) = AnnounceJob("j", state == "done" || state == "cancelled", sent!!.map { AnnounceTarget(it, it, state, "", false) })
    }

    private class Bench(scope: TestScope, count: Int = 3, kept: AnnounceKept = AnnounceKept()) {
        val voice = FakeVoice()
        val server = FakeServer(count)
        var music = true
        val model = AnnounceModel(scope.backgroundScope, server, kept, {}, { music.also { music = false } }, { music = true }, clock = { scope.currentTime }, work = kotlinx.coroutines.test.StandardTestDispatcher(scope.testScheduler))
    }

    @Test
    fun holdSendsAndFollows() = runTest {
        val b = Bench(this, kept = AnnounceKept(off = setOf("s1")))
        b.model.load()
        b.model.opened(b.voice)
        runCurrent()
        assertEquals("会在 2 台音箱上播", b.model.under)
        b.model.begin()
        assertFalse("录音时自己的音乐要停", b.music)
        advanceTimeBy(1_250)
        assertEquals("正在听 0:01", b.model.line)
        b.model.finish()
        advanceTimeBy(200)
        assertEquals(listOf("s0", "s2"), b.server.sent)
        assertTrue(b.music)
        assertTrue(b.model.playing)
        advanceTimeBy(3_000)
        assertEquals("播完了", b.model.line)
    }

    @Test
    fun slidingUpShortPressAndClosingSendNothing() = runTest {
        val b = Bench(this)
        b.model.load()
        b.model.opened(b.voice)
        runCurrent()
        b.model.begin()
        advanceTimeBy(900)
        b.model.move(true)
        assertEquals(AuroraMood.Cancel, b.model.mood)
        b.model.finish()
        assertEquals("已取消，按住可以重录", b.model.under)
        b.model.begin()
        advanceTimeBy(100)
        b.model.finish()
        assertEquals("按住不放，说完再松手", b.model.under)
        b.model.begin()
        advanceTimeBy(900)
        b.model.shut()
        advanceTimeBy(900)
        assertEquals(3, b.voice.dropped)
        assertTrue(b.voice.closed && b.music)
        assertEquals(null, b.server.sent)
    }

    @Test
    fun sendsByItselfAtTheLimitAndShowsErrors() = runTest {
        val b = Bench(this)
        b.server.fail = "音箱都不在线"
        b.model.load()
        b.model.opened(b.voice)
        runCurrent()
        b.model.begin()
        advanceTimeBy(52_000)
        assertTrue(b.model.line, b.model.line.startsWith("还能说 "))
        advanceTimeBy(9_000)
        assertEquals(1, b.voice.ended)
        assertEquals("音箱都不在线", b.model.under)
        assertTrue(b.model.warns && b.model.idle)
    }


    @Test
    fun wavAndLoudness() {
        val wav = ByteBuffer.wrap(VoiceWav.encode(listOf(shortArrayOf(1, -2), shortArrayOf(3)), 24_000)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(50, wav.capacity())
        assertEquals(24_000, wav.getInt(24))
        assertEquals(6, wav.getInt(40))
        assertEquals(-2, wav.getShort(46).toInt())
        assertEquals(0f, VoiceWav.loudness(ShortArray(100)))
        assertTrue(VoiceWav.loudness(ShortArray(100) { 8000 }) > 0.8f)
    }

    @Test
    fun orbPixelsWithoutShaders() {
        assertEquals("四角全透明", 0, orbPixel(-0.99f, 0.99f, 0.02f, 8f, 0.1f, 0f, 0f, 0f))
        assertEquals("球心不透明", 255, orbPixel(0f, 0f, 0.02f, 8f, 0.1f, 0f, 0f, 0f) ushr 24)
    }

    @Test
    fun quietHoursLieInOnePiece() {
        assertTrue(clockPlace(clockMinutes("23:00")) < clockPlace(clockMinutes("07:00")))
        assertEquals("00:00", clockText(clockAt(0.5f)))
        assertEquals("12:00", clockText(clockAt(1f)))
        var got = "23:00" to "07:00"
        rule.setContent {
            TrackFerryTheme(preset = ThemePreset.Night) { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.testTag("hours")) { QuietHours("23:00", "07:00") { a, b -> got = a to b } } }
        }
        rule.onNodeWithTag("hours").performTouchInput { down(Offset(width * 0.76f, height * 0.55f)); moveTo(Offset(width * 0.7f, height * 0.55f)); up() }
        assertEquals("23:00", got.first)
        assertTrue(got.second, got.second < "07:00")
    }

    @Test
    fun pushConfigSurvivesJson() {
        val c = PushConfig(true, false, listOf("s1"), 60, "23:00", "07:00", listOf("192.168.1.10:8123"))
        assertEquals(c, PushConfig.of(c.json()))
    }
}
