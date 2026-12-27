package com.trackferry.tv

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class StageStylesTest {
    @Test fun idsAndLabelsMatchWindowsWithinEachGroup() {
        val code = File("../../windows-native/src/TrackFerry.Desktop/Services/StageStyles.cs").readText()
        val tuple = Regex("""\("([a-z]+)",\s*"([^"]+)"\)""")
        fun matches(name: String, choices: List<StageChoice>) {
            val body = code.substringAfter("[] $name =").substringBefore(';')
            val windows = tuple.findAll(body).map { it.groupValues[1] to it.groupValues[2] }.toList()
            assertEquals(name, windows, choices.map { it.id to it.label })
        }
        matches("Scenes", StageGroup.Scene.choices)
        matches("Covers", StageGroup.Cover.choices)
        matches("Lyrics", StageGroup.Lyrics.choices)
        matches("Waves", StageGroup.Wave.choices.filterNot { it == StageWave.Ridge })
    }

    @Test fun firstRunUsesTheOriginalTvPresentation() {
        val defaults = StageStyle()
        assertEquals("aurora", defaults.scene.id)
        assertEquals("cover", defaults.cover.id)
        assertEquals("left", defaults.lyrics.id)
        assertEquals("ridge", defaults.wave.id)
    }
}
