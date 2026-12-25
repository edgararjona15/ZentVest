package com.skilio.invierte

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanningMathTest {
    @Test fun `no contribution is needed when target is already reached`() {
        assertEquals(0.0, requiredMonthlyContribution(1000.0, 900.0, 12, 0.05), 0.0)
    }

    @Test fun `monthly contribution closes a future gap`() {
        val amount = requiredMonthlyContribution(0.0, 1200.0, 12, 0.0)
        assertEquals(100.0, amount, 0.0001)
    }

    @Test fun `invalid goal date has no remaining months`() {
        assertTrue(monthsUntil("not-a-date") == 0)
    }

    @Test fun `goal probability is certain when already funded`() {
        assertEquals(1.0, estimateGoalProbability(1000.0, 0.0, 900.0, 12), 0.0)
    }
}
