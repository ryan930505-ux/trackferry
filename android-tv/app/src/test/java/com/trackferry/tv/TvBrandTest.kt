package com.trackferry.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TvBrandTest {
    @Test
    fun builtInsLoopButKoiOnlyBlinksAndCustomKeepsTheWholeImage() {
        val presets = TvBrand.presets
        assertEquals(presets.size, presets.values.map { it.atlas }.distinct().size)
        for ((id, spec) in presets) {
            if (id != "koi") assertEquals(listOf(0, 1, 2, 3, 0), (0..4).map { spec.frameAt(it * spec.frameMs) })
        }
        val koi = presets.getValue("koi")
        assertEquals(listOf(0, 3, 0), listOf(0L, 10500L, 11000L).map(koi::frameAt))
        assertEquals(null, presets["custom"])
    }

    @Test
    fun presetMarksResolveAndFallbackToKoi() {
        assertEquals(R.drawable.fish_mark, TvBrand.markResOf("koi"))
        assertEquals(R.drawable.fish_mark, TvBrand.markResOf("unknown_preset"))
        assertEquals(R.drawable.brand_ferry_mark, TvBrand.markResOf("ferry"))
        assertNotEquals(R.drawable.fish_mark, TvBrand.markResOf("kitten"))
    }
}
