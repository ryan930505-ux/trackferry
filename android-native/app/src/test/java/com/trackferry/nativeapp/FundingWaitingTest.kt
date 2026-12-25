package com.trackferry.nativeapp

import com.trackferry.nativeapp.ui.FUNDING_LOADING
import com.trackferry.nativeapp.ui.FundingCache
import com.trackferry.nativeapp.ui.builtinFundingData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FundingWaitingTest {
    /** 没读到之前是等待；读不到才用自带的，不会一直转。 */
    @Test
    fun waitsUntilReadThenFallsBack() {
        assertEquals(FUNDING_LOADING, FundingCache.current().from)
        assertNotEquals(FUNDING_LOADING, builtinFundingData().from)
    }
}
