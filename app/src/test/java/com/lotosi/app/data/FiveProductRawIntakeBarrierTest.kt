package com.lotosi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FiveProductRawIntakeBarrierTest {
    private val productIds = listOf(
        "MEGA_6_45", "POWER_6_55", "LOTTO_5_35", "MAX_3D", "MAX_3D_PRO"
    )
    private val required = productIds.toSet()
    private val barrier = FiveProductRawIntakeBarrier(required)

    private fun result(productId: String, terminal: Boolean = true) =
        RawIntakeResult(
            productId = productId,
            terminal = terminal,
            captureIds = emptySet(),
            sourceOutcomes = PrimarySource.ACTIVE_PRIMARY_SOURCES.associate { it.name to "NO_NEW_CAPTURE" }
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
        val four = productIds.drop(1).map(::result)
        assertFalse(barrier.isOpen(four))

        // Deterministically omit MEGA, then add it twice.
        val duplicate = productIds.drop(1).map(::result) +
            result("MEGA_6_45") + result("MEGA_6_45")
        assertFalse(barrier.isOpen(duplicate))

        val unknown = productIds.drop(1).map(::result) + result("UNKNOWN")
        assertFalse(barrier.isOpen(unknown))
    }

    @Test
    fun terminalCompletionDoesNotRequireOrImplyTwoHundredDrawCoverage() {
        val terminalWithoutCaptures = required.map(::result)
        assertTrue(barrier.isOpen(terminalWithoutCaptures))
        assertTrue(terminalWithoutCaptures.all { it.captureIds.isEmpty() })
    }
}
