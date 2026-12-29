package com.lotosi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FiveProductRawIntakeBarrierTest {
    private val required = setOf(
        "MEGA_6_45", "POWER_6_55", "LOTTO_5_35", "MAX_3D", "MAX_3D_PRO"
    )
    private val barrier = FiveProductRawIntakeBarrier(required)

    private fun result(productId: String, terminal: Boolean = true) =
        RawIntakeResult(
            productId = productId,
            terminal = terminal,
            captureIds = emptySet(),
            sourceOutcomes = mapOf("XSKT_COM_VN" to "NO_NEW_CAPTURE")
        )

    @Test
    fun opensOnlyWhenAllFiveDistinctProductIntakesAreTerminal() {
        val results = required.map(::result)
        assertTrue(barrier.isOpen(results))
        assertTrue(barrier.missingProductIds(results).isEmpty())
    }

    @Test
    fun remainsClosedWhenOneProductHasNotReachedTerminalState() {
        val results = required.map { result(it, terminal = it != "MAX_3D_PRO") }
        assertFalse(barrier.isOpen(results))
        assertEquals(setOf("MAX_3D_PRO"), barrier.missingProductIds(results))
    }

    @Test
    fun remainsClosedForMissingDuplicateOrUnknownProduct() {
        val four = required.drop(1).map(::result)
        assertFalse(barrier.isOpen(four))

        val duplicate = required.drop(1).map(::result) + result("MEGA_6_45")
        assertFalse(barrier.isOpen(duplicate))

        val unknown = required.drop(1).map(::result) + result("UNKNOWN")
        assertFalse(barrier.isOpen(unknown))
    }

    @Test
    fun terminalCompletionDoesNotRequireOrImplyTwoHundredDrawCoverage() {
        val terminalWithoutCaptures = required.map(::result)
        assertTrue(barrier.isOpen(terminalWithoutCaptures))
        assertTrue(terminalWithoutCaptures.all { it.captureIds.isEmpty() })
    }
}
