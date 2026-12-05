package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class P6OosStatisticalDiagnosticsTest {
    @Test
    fun shortOosWindowReportsDescriptiveMeanWithoutInferentialClaims() {
        val result = P6OosStatisticalDiagnosticsCalculator.calculate(
            perDrawBaselineDeltas = listOf(0.2, -0.1, 0.4, 0.0, 0.3),
            deterministicSeed = 17L
        )

        assertEquals(5, result.sampleCount)
        assertEquals(P6OosStatisticalStatus.INSUFFICIENT_SAMPLE, result.status)
        assertEquals(0.16, result.meanBaselineDelta!!, 1e-12)
        assertNull(result.movingBlockBootstrapLower95)
        assertNull(result.dieboldMarianoHacStatistic)
        assertNull(result.ljungBoxPValue)
        assertNull(result.runsTwoSidedPValue)
    }

    @Test
    fun movingBlockBootstrapAndHacDiagnosticsAreDeterministicAndBounded() {
        val deltas = List(80) { index ->
            val withinBlock = index % 20
            if ((index / 20) % 2 == 0) 0.4 + withinBlock / 1000.0
            else -0.3 - withinBlock / 1000.0
        }

        val first = P6OosStatisticalDiagnosticsCalculator.calculate(
            perDrawBaselineDeltas = deltas,
            deterministicSeed = 42L,
            bootstrapIterations = 2_000
        )
        val replay = P6OosStatisticalDiagnosticsCalculator.calculate(
            perDrawBaselineDeltas = deltas,
            deterministicSeed = 42L,
            bootstrapIterations = 2_000
        )

        assertEquals(P6OosStatisticalStatus.COMPUTED_DESCRIPTIVE_ONLY, first.status)
        assertEquals(first, replay)
        assertEquals(80, first.sampleCount)
        assertNotNull(first.movingBlockBootstrapLower95)
        assertNotNull(first.movingBlockBootstrapUpper95)
        assertTrue(first.movingBlockBootstrapLower95!! <= first.movingBlockBootstrapUpper95!!)
        assertNotNull(first.dieboldMarianoHacStatistic)
        assertTrue(first.dieboldMarianoTwoSidedPValue!! in 0.0..1.0)
        assertNotNull(first.ljungBoxQ)
        assertTrue(first.ljungBoxPValue!! in 0.0..1.0)
        assertNotNull(first.runsCount)
        assertNotNull(first.runsZStatistic)
        assertTrue(first.runsTwoSidedPValue!! in 0.0..1.0)
    }

    @Test
    fun holmBonferroniControlsFamilyWiseAdjustedPValuesMonotonically() {
        val adjusted = P6OosStatisticalDiagnosticsCalculator.holmBonferroniAdjustedPValues(
            linkedMapOf(
                "candidate-a" to 0.01,
                "candidate-b" to 0.04,
                "candidate-c" to 0.03
            )
        )

        assertEquals(0.03, adjusted.getValue("candidate-a"), 1e-12)
        assertEquals(0.06, adjusted.getValue("candidate-c"), 1e-12)
        assertEquals(0.06, adjusted.getValue("candidate-b"), 1e-12)
    }

    @Test
    fun emptyPValueFamilyReturnsEmptyMap() {
        assertTrue(
            P6OosStatisticalDiagnosticsCalculator
                .holmBonferroniAdjustedPValues(emptyMap())
                .isEmpty()
        )
    }

    @Test
    fun nonFiniteDrawDeltaAndInvalidPValueAreRejected() {
        assertTrue(
            runCatching {
                P6OosStatisticalDiagnosticsCalculator.calculate(
                    listOf(0.1, Double.NaN),
                    deterministicSeed = 1L
                )
            }.isFailure
        )
        assertTrue(
            runCatching {
                P6OosStatisticalDiagnosticsCalculator.holmBonferroniAdjustedPValues(
                    mapOf("invalid" to 1.2)
                )
            }.isFailure
        )
    }
}
