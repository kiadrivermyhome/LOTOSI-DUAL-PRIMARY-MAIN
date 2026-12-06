package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class P6StudentTStatisticalAuditTest {
    @Test
    fun welfordUsesBesselCorrectedSampleVariance() {
        val moments = P6OnlineSampleMoments()
        listOf(1.0, 2.0, 3.0, 4.0).forEach(moments::add)

        assertEquals(4, moments.sampleCount)
        assertEquals(2.5, moments.mean, 1e-12)
        assertEquals(5.0 / 3.0, moments.sampleVariance!!, 1e-12)
        assertEquals(1.25, moments.populationVariance!!, 1e-12)
    }

    @Test
    fun welfordRemainsStableForLargeOffsetSmallVariance() {
        val moments = P6OnlineSampleMoments()
        listOf(1_000_000_000_001.0, 1_000_000_000_002.0, 1_000_000_000_003.0)
            .forEach(moments::add)

        assertEquals(1_000_000_000_002.0, moments.mean, 1e-6)
        assertEquals(1.0, moments.sampleVariance!!, 1e-9)
    }

    @Test
    fun studentTCriticalValuesMatchReferenceTable() {
        assertEquals(12.706204736, P6StudentTStatisticalAudit.twoSidedCriticalValue(1), 1e-7)
        assertEquals(4.30265273, P6StudentTStatisticalAudit.twoSidedCriticalValue(2), 1e-7)
        assertEquals(2.228138852, P6StudentTStatisticalAudit.twoSidedCriticalValue(10), 1e-7)
        assertEquals(2.042272456, P6StudentTStatisticalAudit.twoSidedCriticalValue(30), 1e-7)
        assertEquals(1.983971518, P6StudentTStatisticalAudit.twoSidedCriticalValue(100), 1e-7)
    }

    @Test
    fun pairedMeanIntervalUsesSampleVarianceAndIsSymmetric() {
        val interval = requireNotNull(
            P6StudentTStatisticalAudit.meanInterval(listOf(1.0, 2.0, 3.0, 4.0))
        )

        assertEquals(4, interval.sampleCount)
        assertEquals(3, interval.degreesOfFreedom)
        assertEquals(2.5, interval.mean, 1e-12)
        assertEquals(5.0 / 3.0, interval.sampleVariance, 1e-12)
        assertEquals(
            interval.criticalValue * interval.standardError,
            interval.upperBound - interval.mean,
            1e-12
        )
        assertEquals(interval.mean, (interval.lowerBound + interval.upperBound) / 2.0, 1e-12)
    }

    @Test
    fun singleSampleHasNoStudentTInterval() {
        assertNull(P6StudentTStatisticalAudit.meanInterval(listOf(2.0)))
    }

    @Test
    fun nonFiniteValuesAndInvalidDegreesOfFreedomAreRejected() {
        assertTrue(runCatching {
            P6StudentTStatisticalAudit.meanInterval(listOf(1.0, Double.NaN))
        }.isFailure)
        assertTrue(runCatching {
            P6StudentTStatisticalAudit.twoSidedCriticalValue(0)
        }.isFailure)
        assertTrue(runCatching {
            P6StudentTStatisticalAudit.meanInterval(listOf(1.0, 2.0), 1.0)
        }.isFailure)
    }
}
