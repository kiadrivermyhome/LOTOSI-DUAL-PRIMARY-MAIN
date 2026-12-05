package com.lotosi.app.presentation

import com.lotosi.app.data.CanonicalDrawHistoryEntry
import com.lotosi.app.data.InMemoryDrawSyncCheckpointStore
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LotteryDataPool
import com.lotosi.app.domain.LotteryResultPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class SyncDatePlannerTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val query = LatestDrawDiscoveryQuery("MEGA_6_45", "EVENING")
    private val latestEligibleDate = LocalDate.of(2026, 12, 4)
    // 19:00 local time: after the Mega 6/45 18:30 availability cutoff.
    private val now = Instant.parse("2026-12-04T12:00:00Z")

    private fun planner(checkpoints: InMemoryDrawSyncCheckpointStore = InMemoryDrawSyncCheckpointStore()) =
        SyncDatePlanner(checkpoints, zone)

    private fun record(date: LocalDate): CanonicalDrawHistoryEntry {
        val drawAt = date.atTime(LocalTime.of(18, 0)).atZone(zone).toInstant()
        return CanonicalDrawHistoryEntry(
            identity = DrawIdentity(
                productId = query.productId,
                drawId = "MEGA-${date}",
                drawAt = drawAt,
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
    }

    @Test
    fun emptyHistoryInspectsOnlyNewestEligibleScheduledDate() {
        val plan = planner().plan(query, emptyList(), now)

        assertEquals("INSPECT", plan.status)
        assertEquals(latestEligibleDate, plan.date)
        assertEquals(latestEligibleDate, plan.inspectedDate)
    }

    @Test
    fun knownGapSelectsOldestUnresolvedScheduledDateFirst() {
        val records = listOf(
            record(LocalDate.of(2026, 11, 29)),
            record(LocalDate.of(2026, 12, 4))
        )

        val plan = planner().plan(query, records, now)

        assertEquals("INSPECT", plan.status)
        assertEquals(LocalDate.of(2026, 12, 2), plan.date)
        assertEquals(LocalDate.of(2026, 12, 2), plan.inspectedDate)
    }

    @Test
    fun completeStoredScheduleReturnsAlreadyCurrentWithoutInspectionDate() {
        val records = listOf(
            record(LocalDate.of(2026, 11, 29)),
            record(LocalDate.of(2026, 12, 2)),
            record(LocalDate.of(2026, 12, 4))
        )

        val plan = planner().plan(query, records, now)

        assertEquals("ALREADY_CURRENT", plan.status)
        assertNull(plan.date)
        assertEquals(latestEligibleDate, plan.inspectedDate)
        assertTrue(plan.reason.contains("Không gửi request"))
    }

    @Test
    fun confirmedNotPublishedDateIsSkippedOnSubsequentPlanning() {
        val checkpoints = InMemoryDrawSyncCheckpointStore()
        checkpoints.markConfirmedNotPublished(query, latestEligibleDate)

        val plan = planner(checkpoints).plan(query, emptyList(), now)

        assertEquals("ALREADY_CURRENT", plan.status)
        assertNull(plan.date)
        assertEquals(latestEligibleDate, plan.inspectedDate)
    }

    @Test
    fun recentAttemptReturnsCooldownInsteadOfRepeatingProviderInspection() {
        val checkpoints = InMemoryDrawSyncCheckpointStore()
        checkpoints.markAttempt(
            query,
            latestEligibleDate,
            now.minusSeconds(10 * 60).toEpochMilli()
        )

        val plan = planner(checkpoints).plan(query, emptyList(), now)

        assertEquals("COOLDOWN", plan.status)
        assertNull(plan.date)
        assertEquals(latestEligibleDate, plan.inspectedDate)
    }
}
