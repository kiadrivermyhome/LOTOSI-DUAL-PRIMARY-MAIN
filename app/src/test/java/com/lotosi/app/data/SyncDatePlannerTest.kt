package com.lotosi.app.data

import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

class SyncDatePlannerTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    @Test
    fun emptyHistoryPlansScheduledDatesAcrossPastWindowAndNeverFutureDates() {
        val today = LocalDate.of(2026, 12, 5)
        val now = today.atTime(19, 0).atZone(zone).toInstant()
        val plan = SyncDatePlanner(InMemoryDrawSyncCheckpointStore()).planBackfill(
            LatestDrawDiscoveryQuery("POWER_6_55", "EVENING"),
            emptyList(),
            now
        )

        assertEquals(today.minusDays(372), plan.windowStart)
        assertEquals(today.minusDays(365), plan.cutoffDate)
        assertEquals(today, plan.windowEnd)
        assertTrue("Empty history must plan multiple historical draws, not only the newest one.",
            plan.targetDates.size > 1)
        assertTrue(plan.targetDates.all { !it.isBefore(plan.windowStart) && !it.isAfter(today) })
        assertTrue(plan.targetDates.all {
            it.dayOfWeek in setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY, DayOfWeek.SATURDAY)
        })
        assertEquals(plan.targetDates.sortedDescending(), plan.targetDates)
        assertFalse(plan.targetDates.any { it.isAfter(today) })
    }

    @Test
    fun lottoDayAndNightSlotsRespectDifferentResultAvailabilityCutoffs() {
        val today = LocalDate.of(2026, 12, 5)
        val now = today.atTime(19, 0).atZone(zone).toInstant()
        val planner = SyncDatePlanner(InMemoryDrawSyncCheckpointStore())

        val day = planner.planBackfill(
            LatestDrawDiscoveryQuery("LOTTO_5_35", "DAY_13"), emptyList(), now
        )
        val night = planner.planBackfill(
            LatestDrawDiscoveryQuery("LOTTO_5_35", "NIGHT_21"), emptyList(), now
        )

        assertTrue("The 13h result is due by 19:00.", today in day.targetDates)
        assertFalse("The 21h draw must not be queried before 21:10.", today in night.targetDates)
        assertEquals(today.minusDays(1), night.windowEnd)
    }

    @Test
    fun lottoDayAndNightBackfillUseTheSame365DayWindowButKeepTheirOwnSlotQueries() {
        val today = LocalDate.of(2026, 12, 5)
        val now = today.atTime(19, 0).atZone(zone).toInstant()
        val planner = SyncDatePlanner(InMemoryDrawSyncCheckpointStore())

        val day = planner.planBackfill(
            LatestDrawDiscoveryQuery("LOTTO_5_35", "DAY_13"), emptyList(), now
        )
        val night = planner.planBackfill(
            LatestDrawDiscoveryQuery("LOTTO_5_35", "NIGHT_21"), emptyList(), now
        )

        assertEquals(today.minusDays(365), day.cutoffDate)
        assertEquals(today.minusDays(365), night.cutoffDate)
        assertEquals(day.windowStart, night.windowStart)
        assertEquals(today.minusDays(372), day.windowStart)
        assertEquals(today, day.windowEnd)
        assertEquals(today.minusDays(1), night.windowEnd)
        assertTrue(day.targetDates.isNotEmpty())
        assertTrue(night.targetDates.isNotEmpty())
    }

    @Test
    fun cooldownForNewestDrawDoesNotBlockOlderHistoricalTargets() {
        val today = LocalDate.of(2026, 12, 5)
        val now = today.atTime(19, 0).atZone(zone).toInstant()
        val checkpoints = InMemoryDrawSyncCheckpointStore()
        val query = LatestDrawDiscoveryQuery("POWER_6_55", "EVENING")
        checkpoints.markAttempt(query, today, now.toEpochMilli())

        val plan = SyncDatePlanner(checkpoints).planBackfill(query, emptyList(), now)

        assertEquals(1, plan.skippedCooldownCount)
        assertTrue(plan.targetDates.isNotEmpty() && today !in plan.targetDates)
    }
}
