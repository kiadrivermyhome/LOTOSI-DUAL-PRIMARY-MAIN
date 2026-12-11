package com.lotosi.app.data

import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LotteryProduct
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

class SyncDatePlannerTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    @Test
    fun emptyHistoryPlansEveryCalendarDateFromProductStartThroughToday() {
        val today = LocalDate.of(2026, 12, 5)
        val now = today.atTime(19, 0).atZone(zone).toInstant()
        val product = LotteryProduct.POWER_6_55
        val plan = SyncDatePlanner(InMemoryDrawSyncCheckpointStore()).planBackfill(
            LatestDrawDiscoveryQuery(product.productId, "EVENING"),
            emptyList(),
            now
        )

        val expectedCalendarDates = ChronoUnit.DAYS.between(product.firstDrawDate, today).toInt() + 1
        assertEquals(product.firstDrawDate, plan.windowStart)
        assertEquals(product.firstDrawDate, plan.cutoffDate)
        assertEquals(today, plan.windowEnd)
        assertEquals(expectedCalendarDates, plan.scannedCalendarDateCount)
        assertEquals(expectedCalendarDates, plan.targetDates.size)
        assertTrue(plan.targetDates.all { !it.isBefore(product.firstDrawDate) && !it.isAfter(today) })
        // The planner returns the full calendar range as page locators; no
        // product weekday schedule exists or participates in completeness.
        assertEquals(plan.targetDates.sortedDescending(), plan.targetDates)
        assertFalse(plan.targetDates.any { it.isAfter(today) })
    }

    @Test
    fun lottoDayAndNightScanTheSameCalendarDatesWithoutTimeOrWeekdayFiltering() {
        val today = LocalDate.of(2026, 12, 5)
        val now = today.atTime(7, 0).atZone(zone).toInstant()
        val planner = SyncDatePlanner(InMemoryDrawSyncCheckpointStore())

        val day = planner.planBackfill(
            LatestDrawDiscoveryQuery("LOTTO_5_35", "DAY_13"), emptyList(), now
        )
        val night = planner.planBackfill(
            LatestDrawDiscoveryQuery("LOTTO_5_35", "NIGHT_21"), emptyList(), now
        )

        assertEquals(day.windowStart, night.windowStart)
        assertEquals(day.windowEnd, night.windowEnd)
        assertEquals(day.scannedCalendarDateCount, night.scannedCalendarDateCount)
        assertEquals(day.targetDates, night.targetDates)
        assertTrue(today in day.targetDates)
        assertTrue(today in night.targetDates)
        assertEquals(day.scannedCalendarDateCount, day.targetDates.size)
        assertEquals(night.scannedCalendarDateCount, night.targetDates.size)
    }

    @Test
    fun confirmedNotPublishedDatesAndCooldownDatesAreNotRequeried() {
        val today = LocalDate.of(2026, 12, 5)
        val now = today.atTime(19, 0).atZone(zone).toInstant()
        val checkpoints = InMemoryDrawSyncCheckpointStore()
        val query = LatestDrawDiscoveryQuery("POWER_6_55", "EVENING")
        val noDrawDate = today.minusDays(1)
        checkpoints.markConfirmedNotPublished(query, noDrawDate, now.toEpochMilli())
        checkpoints.markAttempt(query, today, now.toEpochMilli())

        val plan = SyncDatePlanner(checkpoints).planBackfill(query, emptyList(), now)

        assertTrue(noDrawDate !in plan.targetDates)
        assertTrue(today !in plan.targetDates)
        assertEquals(1, plan.confirmedNotPublishedCount)
        assertEquals(1, plan.skippedCooldownCount)
    }

    @Test
    fun previouslyConfirmedNoResultForTodayIsClearedAndSourceIsRetried() {
        val today = LocalDate.of(2026, 12, 5)
        val now = today.atTime(19, 0).atZone(zone).toInstant()
        val checkpoints = InMemoryDrawSyncCheckpointStore()
        val query = LatestDrawDiscoveryQuery("POWER_6_55", "EVENING")
        checkpoints.markConfirmedNotPublished(query, today, now.toEpochMilli() - 1_000L)

        val plan = SyncDatePlanner(checkpoints).planBackfill(query, emptyList(), now)

        assertTrue(today in plan.targetDates)
        assertFalse(checkpoints.isConfirmedNotPublished(query, today, now.toEpochMilli()))
    }
}
