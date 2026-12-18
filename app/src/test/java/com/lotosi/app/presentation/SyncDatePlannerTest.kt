package com.lotosi.app.presentation

import com.lotosi.app.data.CanonicalDrawHistoryEntry
import com.lotosi.app.data.SyncDatePlanner
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LotteryDataPool
import com.lotosi.app.domain.LotteryResultPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SyncDatePlannerTest {
    private val now = Instant.parse("2026-12-11T00:00:00Z")
    private val query = LatestDrawDiscoveryQuery("MEGA_6_45", "EVENING")

    private fun planner() = SyncDatePlanner()

    private fun record(id: String, drawAt: String) = CanonicalDrawHistoryEntry(
        identity = DrawIdentity(
            productId = query.productId,
            drawId = id,
            drawAt = Instant.parse(drawAt),
            drawSlot = query.drawSlot
        ),
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        payload = LotteryResultPayload.NumberDraw(
            productId = query.productId,
            mainNumbers = listOf("1", "2", "3", "4", "5", "6")
        ),
        verificationStatus = "TRUE",
        evidenceSha256BySource = emptyMap()
    )

    @Test
    fun emptyHistoryPlansProviderIndexLookupWithoutCalendarDate() {
        val plan = planner().plan(query, emptyList(), now)

        assertEquals("DISCOVER_LATEST_ID", plan.status)
        assertNull(plan.date)
        assertNull(plan.inspectedDate)
        assertEquals(0, plan.sequenceAudit?.observedRecordCount)
    }

    @Test
    fun consecutiveIDsPassDespiteIrregularCalendarSpacing() {
        val rows = (1_436..1_596).mapIndexed { index, id ->
            val irregularDays = index * (2L + (index % 3))
            record(
                id.toString().padStart(5, '0'),
                Instant.parse("2025-01-01T11:00:00Z").plusSeconds(irregularDays * 86_400L).toString()
            )
        }
        val plan = planner().plan(query, rows, now)

        assertEquals("ID_SEQUENCE_READY", plan.status)
        assertTrue(plan.windowComplete)
        assertTrue(plan.sequenceAudit?.isContiguous == true)
        assertEquals(161, plan.verifiedWindowDrawCount)
        assertEquals(emptyList<String>(), plan.missingDrawIds)
        assertNull(plan.date)
    }

    @Test
    fun sourceIndexIDsCreateTargetsButDoNotMarkCanonicalHistoryComplete() {
        val plan = planner().plan(
            query,
            emptyList(),
            now,
            observedProviderDrawIds = listOf("01594", "01596")
        )

        assertEquals("DISCOVER_LATEST_ID", plan.status)
        assertEquals(0, plan.sequenceAudit?.observedRecordCount)
        assertEquals(1L, plan.sourceIndexAudit?.missingDrawIdCount)
        assertTrue(plan.missingDrawIds.isEmpty())
        assertEquals(false, plan.windowComplete)
    }

    @Test
    fun aMissingNaturalIDInsideLatestInputWindowBlocksTrainingReadiness() {
        val plan = planner().plan(
            query,
            listOf(
                record("01594", "2026-11-27T11:00:00Z"),
                record("01596", "2026-12-06T11:00:00Z")
            ),
            now
        )

        assertEquals("DISCOVER_LATEST_ID", plan.status)
        assertEquals(161, plan.requiredWindowDrawCount)
        assertEquals(1, plan.verifiedWindowDrawCount)
        assertFalse(plan.windowComplete)
        assertTrue(plan.missingDrawIds.isEmpty())
        assertEquals(1, plan.sequenceAudit?.observedRecordCount)
        assertTrue(plan.sequenceAudit?.isContiguous == true)
        assertTrue(plan.reason.contains("exactly 161 consecutive TRUE natural Draw IDs"))
        // A short contiguous suffix is not a complete Training/Feature input window.
        assertNull(plan.date)
        assertNull(plan.inspectedDate)
    }
}
