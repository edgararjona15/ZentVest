package com.skilio.invierte.domain

import com.skilio.invierte.data.Asset
import com.skilio.invierte.data.PricePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PortfolioOptimizerTest {
    @Test fun `assumptions preserve requested category order`() {
        val history = (0..12).map { PricePoint(it.toString(), 100.0 + it * 2.0, it.toLong() + 1) }
        val asset = Asset("a", "A", "A", "global", "ETF", 124.0, 0.08, "", history, "A")
        val assumptions = estimateMarketAssumptions(listOf("global"), listOf(asset), mapOf("A" to history))

        assertEquals(listOf("global"), assumptions.categories)
        assertEquals(1.0, assumptions.correlations[0][0], 0.0)
        assertFalse(assumptions.usesFallbacks)
    }
}
