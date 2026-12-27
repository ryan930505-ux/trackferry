package com.trackferry.nativeapp.ui

import org.junit.Test
import org.junit.Assert.assertEquals

class PartnerPagesTest {
    @Test fun includesEndsAndNeighborsWithoutDuplicatePages() {
        assertEquals(listOf(1, 2, null, 12), partnerPages(1, 12))
        assertEquals(listOf(1, null, 4, 5, 6, null, 12), partnerPages(5, 12))
        assertEquals(listOf(1, 2, 3), partnerPages(2, 3))
    }
}
