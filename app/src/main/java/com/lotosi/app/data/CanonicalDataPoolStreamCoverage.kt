package com.lotosi.app.data

/**
 * Verifies the canonical inventory per manifest stream. Aggregate totals are
 * insufficient: surplus rows in one product must not conceal missing rows in
 * another. The manifest parser enforces the 161-draw minimum.
 */
internal object CanonicalDataPoolStreamCoverage {
    fun isComplete(
        expectedCounts: Map<String, Int>,
        actualCounts: Map<String, Int>
    ): Boolean = expectedCounts.isNotEmpty() && expectedCounts.all { (stream, expected) ->
        expected >= 161 && (actualCounts[stream] ?: 0) >= expected
    }
}
