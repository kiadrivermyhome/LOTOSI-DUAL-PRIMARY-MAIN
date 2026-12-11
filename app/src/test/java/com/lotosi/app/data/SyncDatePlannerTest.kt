package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryDataPool
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LotteryProduct
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SyncDatePlannerTest {
    private val now = Instant.parse("2026-12-11T00:00:00Z")

    private fun record(productId: String, slot: String, id: String, drawAt: String) =
        CanonicalDrawHistoryEntry(
            identity = DrawIdentity(productId, id, Instant.parse(drawAt), slot),
            poolId = requireNotNull(LotteryDataPool.forProduct(productId)).poolId,
            payload = when (productId) {
                "MEGA_6_45" -> LotteryResultPayload.NumberDraw(
                    productId, listOf("1", "2", "3", "4", "5", "6")
                )
                "POWER_6_55" -> LotteryResultPayload.NumberDraw(
                    productId, listOf("1", "2", "3", "4", "5", "6"), "30"
                )
                "LOTTO_5_35" -> LotteryResultPayload.NumberDraw(
                    productId, listOf("1", "2", "3", "4", "5"), "12"
                )
                else -> LotteryResultPayload.ThreeDigitDraw(
                    productId,
                    mapOf(
                        "SPECIAL" to listOf("000", "001"),
                        "FIRST" to listOf("002", "003", "004", "005"),
                        "SECOND" to listOf("006", "007", "008", "009", "010", "011"),
                        "THIRD" to listOf("012", "013", "014", "015", "016", "017", "018", "019")
                    )
                )
            },
            verificationStatus = "TRUE",
            evidenceSha256BySource = emptyMap()
        )

    @Test
    fun emptyHistoryRequestsProductIndexDiscoveryAndDoesNotInventDateTargets() {
        val query = LatestDrawDiscoveryQuery("POWER_6_55", "EVENING")
        val plan = SyncDatePlanner().plan(query, emptyList(), now)

        assertEquals("DISCOVER_LATEST_ID", plan.status)
        assertNull(plan.date)
        assertNull(plan.inspectedDate)
        assertEquals(0, plan.sequenceAudit?.observedRecordCount)
        assertTrue(plan.reason.contains("product-index"))
    }

    @Test
    fun consecutiveIDsPassAcrossIrregularCalendarIntervals() {
        val query = LatestDrawDiscoveryQuery("MEGA_6_45", "EVENING")
        val records = listOf(
            record("MEGA_6_45", "EVENING", "01594", "2026-11-27T11:00:00Z"),
            record("MEGA_6_45", "EVENING", "01595", "2026-12-02T11:00:00Z"),
            record("MEGA_6_45", "EVENING", "01596", "2026-12-06T11:00:00Z")
        )
        val plan = SyncDatePlanner().plan(query, records, now)

        assertEquals("ID_SEQUENCE_COMPLETE", plan.status)
        assertNull(plan.date)
        assertTrue(plan.sequenceAudit?.isContiguous == true)
        assertEquals(emptyList<String>(), plan.missingDrawIds)
    }

    @Test
    fun gapPlanExposesOnlyTheMissingNaturalDrawID() {
        val query = LatestDrawDiscoveryQuery("POWER_6_55", "EVENING")
        val records = listOf(
            record("POWER_6_55", "EVENING", "01430", "2026-11-28T11:00:00Z"),
            record("POWER_6_55", "EVENING", "01432", "2026-12-03T11:00:00Z")
        )
        val plan = SyncDatePlanner().plan(query, records, now)

        assertEquals("ID_BACKFILL_REQUIRED", plan.status)
        assertNull(plan.date)
        assertEquals(listOf("01431"), plan.missingDrawIds)
        assertEquals(1L, plan.sequenceAudit?.missingDrawIdCount)
        assertTrue(plan.reason.contains("01431"))
    }

    @Test
    fun providerObservedIdsAreFetchTargetsButDoNotCountAsCanonicalCoverage() {
        val query = LatestDrawDiscoveryQuery("POWER_6_55", "EVENING")
        val plan = SyncDatePlanner().plan(
            query,
            emptyList(),
            now,
            observedProviderDrawIds = listOf("01430", "01432", "01430")
        )

        assertEquals("ID_BACKFILL_REQUIRED", plan.status)
        assertEquals(0, plan.sequenceAudit?.observedRecordCount)
        assertEquals(1L, plan.sourceIndexAudit?.missingDrawIdCount)
        assertEquals(listOf("01430", "01431", "01432"), plan.missingDrawIds)
        assertEquals(0L, plan.sequenceAudit?.missingDrawIdCount)
    }

    @Test
    fun providerObservedIDsAlreadyInCanonicalHistoryAreNotQueuedAgain() {
        val query = LatestDrawDiscoveryQuery("MEGA_6_45", "EVENING")
        val records = listOf(
            record("MEGA_6_45", "EVENING", "01594", "2026-11-27T11:00:00Z"),
            record("MEGA_6_45", "EVENING", "01595", "2026-12-02T11:00:00Z"),
            record("MEGA_6_45", "EVENING", "01596", "2026-12-06T11:00:00Z")
        )
        val plan = SyncDatePlanner().plan(
            query, records, now, observedProviderDrawIds = listOf("01594", "01595", "01596")
        )

        assertEquals("ID_SEQUENCE_COMPLETE", plan.status)
        assertTrue(plan.sequenceAudit?.isContiguous == true)
        assertEquals(emptyList<String>(), plan.missingDrawIds)
    }

    @Test
    fun lottoUsesOneNaturalIDSequenceAcrossBothDistinctSessions() {
        val query = LatestDrawDiscoveryQuery("LOTTO_5_35", "DAY_13")
        val records = listOf(
            record("LOTTO_5_35", "DAY_13", "01041", "2026-12-01T06:00:00Z"),
            record("LOTTO_5_35", "NIGHT_21", "01042", "2026-12-01T14:00:00Z"),
            record("LOTTO_5_35", "DAY_13", "01043", "2026-12-03T06:00:00Z"),
            record("LOTTO_5_35", "NIGHT_21", "01044", "2026-12-03T14:00:00Z")
        )
        val plan = SyncDatePlanner().plan(query, records, now)

        assertEquals("ID_SEQUENCE_COMPLETE", plan.status)
        assertEquals(4, plan.sequenceAudit?.observedRecordCount)
        assertEquals("01041", plan.sequenceAudit?.firstDrawId)
        assertEquals("01044", plan.sequenceAudit?.lastDrawId)
        assertTrue(plan.sequenceAudit?.isContiguous == true)
    }
}
