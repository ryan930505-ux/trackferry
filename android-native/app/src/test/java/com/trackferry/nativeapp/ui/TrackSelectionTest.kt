package com.trackferry.nativeapp.ui

import androidx.compose.ui.graphics.Color
import com.trackferry.nativeapp.model.ArtworkPalette
import com.trackferry.nativeapp.model.Track
import org.junit.Assert.*
import org.junit.Test

class TrackSelectionTest {
    private fun song(id: Int) = Track(id.toString(), "歌$id", "歌手", "", "", "", 0L,
        artwork = ArtworkPalette(Color.Transparent, Color.Transparent, Color.Transparent))

    @Test fun allKeepsPriorPicksUpToLimitAndThenClears() {
        val selection = TrackSelection()
        selection.enter((1..2002).map(::song))
        selection.toggle(2002)
        assertFalse(selection.toggleAll())
        assertTrue(selection.full)
        assertEquals(2000, selection.count)
        assertEquals("2002", selection.ordered().last().id)
        assertFalse(selection.toggle(2001))
        assertTrue(selection.toggle(2))
        assertTrue(selection.toggle(2001))
        assertTrue(selection.toggleAll())
        assertEquals(0, selection.count)
        assertFalse(selection.full)
    }

    @Test fun filtersInvalidSourcesAndDeduplicatesInListOrder() {
        val selection = TrackSelection()
        val invalid = listOf(song(0), song(-1), song(5).copy(sourceKey = "online"), song(6).copy(id = "online:6"))
        assertFalse(selection.enter(invalid))
        selection.enter(invalid + listOf(song(9), song(3), song(9), song(1)), paged = true)
        selection.toggle(1)
        selection.toggle(9)
        selection.toggle(5)
        assertEquals(listOf(song(9), song(1)), selection.ordered())
        assertTrue(selection.toggleAll())
        assertTrue(selection.full)
        assertEquals(listOf(song(9), song(3), song(1)), selection.ordered())
    }

    @Test fun refreshPrunesAndUsesLatestRowsAndOrder() {
        val selection = TrackSelection()
        selection.enter((1..3).map(::song))
        selection.toggleAll()
        val edited = song(3).copy(title = "新歌名")
        selection.update(listOf(edited, song(1), song(4)), false)
        assertEquals(listOf(edited, song(1)), selection.ordered())
        assertFalse(selection.full)
        selection.update(emptyList(), false)
        selection.update(listOf(song(1)), false)
        assertTrue(selection.active)
        assertEquals(0, selection.count)
    }

    @Test fun restoreAndExit() {
        val tracks = (1..3).map(::song)
        val selection = TrackSelection()
        selection.enter(tracks)
        assertTrue(TrackSelection(selection.save()).active)
        selection.toggle(3)
        val restored = TrackSelection(selection.save())
        restored.update(tracks, false)
        assertEquals(listOf(song(3)), restored.ordered())
        restored.exit()
        assertFalse(restored.active)
        assertNull(restored.save())
        restored.enter(tracks)
        assertEquals(0, restored.count)
    }
}
