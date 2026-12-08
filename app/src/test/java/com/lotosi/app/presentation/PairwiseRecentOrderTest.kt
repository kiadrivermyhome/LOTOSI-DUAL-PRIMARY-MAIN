package com.lotosi.app.presentation

import org.junit.Assert.assertEquals
import org.junit.Test

class PairwiseRecentOrderTest {

    private fun pair(
        id: String,
        targetEpoch: Long,
        sourceEpoch: Long = targetEpoch - 86_400_000L,
        targetSlot: String = "EVENING"
    ) = PairwiseOverlapPairUiState(
        firstDrawId = "source-$id",
        firstDrawSlot = "EVENING",
        firstDrawAtEpochMs = sourceEpoch,
        secondDrawId = "target-$id",
        secondDrawSlot = targetSlot,
        secondDrawAtEpochMs = targetEpoch,
        matchingNumbers = listOf("05", "12", "18"),
        matchingNumberCount = 3,
        category = "A"
    )

    @Test
    fun firstSixRowsAreTheSixMostRecentTargetDraws() {
        val unordered = listOf(
            pair("older-10", 100L),
            pair("newest", 1_000L),
            pair("older-4", 400L),
            pair("older-8", 800L),
            pair("older-2", 200L),
            pair("older-6", 600L),
            pair("older-9", 900L),
            pair("older-5", 500L),
            pair("older-7", 700L),
            pair("older-3", 300L)
        )

        val ordered = sortPairwiseResultsNewestFirst(unordered)

        assertEquals(
            listOf("target-newest", "target-older-9", "target-older-8",
                "target-older-7", "target-older-6", "target-older-5"),
            ordered.take(6).map { it.secondDrawId }
        )
        assertEquals(
            ordered.map { it.secondDrawAtEpochMs },
            ordered.map { it.secondDrawAtEpochMs }.sortedDescending()
        )
    }

    @Test
    fun sameTargetDrawUsesNewestSourceDrawAsDeterministicTieBreak() {
        val target = 10_000L
        val unordered = listOf(
            pair("source-old", target, sourceEpoch = 2_000L).copy(secondDrawId = "target-shared"),
            pair("source-new", target, sourceEpoch = 8_000L).copy(secondDrawId = "target-shared")
        )

        val ordered = sortPairwiseResultsNewestFirst(unordered)

        assertEquals(
            listOf("source-new", "source-old"),
            ordered.map { it.firstDrawId }
        )
    }
}
