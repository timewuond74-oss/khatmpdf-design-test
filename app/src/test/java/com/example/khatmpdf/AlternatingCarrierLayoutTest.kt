package com.example.khatmpdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlternatingCarrierLayoutTest {
    @Test
    fun fits923PixelBaselineWithExperimentalSmallBlockCarrier() {
        assertEquals(621, AlternatingCarrierLayout.minimumWidth())
        assertNotNull(AlternatingCarrierLayout.create(923, 638))
    }

    @Test
    fun createsSixFullHeightAlternatingColumnsWithoutEdgeMargins() {
        val plan = AlternatingCarrierLayout.create(1920, 1080)
        assertNotNull(plan)
        val columns = plan!!.columns
        assertEquals(6, columns.size)
        assertEquals(0, columns.first().left)
        assertEquals(1920, columns.last().rightExclusive)
        assertTrue(columns.all { it.top == 0 && it.height == 1080 })
        assertTrue(columns.zipWithNext().all { (a, b) -> a.rightExclusive == b.left })
        assertEquals(
            listOf(
                AlternatingCarrierLayout.Carrier.A_PRIMARY,
                AlternatingCarrierLayout.Carrier.B_SCREENSHOT,
                AlternatingCarrierLayout.Carrier.A_PRIMARY,
                AlternatingCarrierLayout.Carrier.B_SCREENSHOT,
                AlternatingCarrierLayout.Carrier.A_PRIMARY,
                AlternatingCarrierLayout.Carrier.B_SCREENSHOT
            ),
            columns.map { it.carrier }
        )
        assertTrue(columns.filter { it.carrier == AlternatingCarrierLayout.Carrier.A_PRIMARY }
            .all { it.width >= AlternatingCarrierLayout.PRIMARY_MIN_WIDTH })
        assertTrue(columns.filter { it.carrier == AlternatingCarrierLayout.Carrier.B_SCREENSHOT }
            .all { it.width >= AlternatingCarrierLayout.SCREENSHOT_MIN_WIDTH })
    }
}
