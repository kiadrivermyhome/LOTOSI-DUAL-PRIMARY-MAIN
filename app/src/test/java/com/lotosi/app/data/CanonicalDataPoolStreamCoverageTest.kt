package com.lotosi.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalDataPoolStreamCoverageTest {

    @Test
    fun rejectsMissingRowsInOneStreamEvenWhenAggregateTotalWouldMatch() {
        val expected = mapOf(
            "POWER_6_55::EVENING" to 180,
            "MEGA_6_45::EVENING" to 200,
            "LOTTO_5_35::ALL_SESSIONS" to 200
        )
        // Mega has 20 surplus rows, but Power is short by 20.
        val actual = mapOf(
            "POWER_6_55::EVENING" to 160,
            "MEGA_6_45::EVENING" to 220,
            "LOTTO_5_35::ALL_SESSIONS" to 200
        )

        assertFalse(CanonicalDataPoolStreamCoverage.isComplete(expected, actual))
    }

    @Test
    fun acceptsEveryStreamAtOrAboveItsPublishedCount() {
        val expected = mapOf(
            "POWER_6_55::EVENING" to 180,
            "LOTTO_5_35::ALL_SESSIONS" to 200
        )
        val actual = mapOf(
            "POWER_6_55::EVENING" to 181,
            "LOTTO_5_35::ALL_SESSIONS" to 200
        )

        assertTrue(CanonicalDataPoolStreamCoverage.isComplete(expected, actual))
    }

    @Test
    fun rejectsAnEmptyManifestStreamInventory() {
        assertFalse(CanonicalDataPoolStreamCoverage.isComplete(emptyMap(), emptyMap()))
    }

    @Test
    fun rejectsAnyStreamBelowThe161DrawFloor() {
        assertFalse(
            CanonicalDataPoolStreamCoverage.isComplete(
                expectedCounts = mapOf("LOTTO_5_35::ALL_SESSIONS" to 161),
                actualCounts = mapOf("LOTTO_5_35::ALL_SESSIONS" to 160)
            )
        )
    }
}
