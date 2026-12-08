package com.lotosi.app.data

import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LotteryProduct
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

data class SyncDatePlan(
    val date: LocalDate?,
    val status: String,
    val reason: String,
    val inspectedDate: LocalDate? = null
)

data class SyncDateBackfillPlan(
    val windowStart: LocalDate,
    val cutoffDate: LocalDate,
    val windowEnd: LocalDate,
    val scheduledDateCount: Int,
    val alreadyStoredCount: Int,
    val confirmedNotPublishedCount: Int,
    val skippedCooldownCount: Int,
    val targetDates: List<LocalDate>
)

/**
 * Builds a past-only backfill plan for the 365 days preceding the run date.
 * Up to seven extra days align the oldest scheduled draw with the minimum
 * 365-day training-span rule for products that do not draw every day.
 */
class SyncDatePlanner(
    private val drawSyncCheckpoints: DrawSyncCheckpointStore,
    private val zoneId: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh"),
    private val historyWindowDays: Long = 365L,
    private val scheduleAlignmentDays: Long = 7L
) {
    init {
        require(historyWindowDays > 0L)
        require(scheduleAlignmentDays in 0L..7L)
    }

    fun planBackfill(
        query: LatestDrawDiscoveryQuery,
        records: List<CanonicalDrawHistoryEntry>,
        now: Instant
    ): SyncDateBackfillPlan {
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId }
            ?: return emptyPlan(now)
        val slot = product.drawSlots.singleOrNull { it.slotId == query.drawSlot }
            ?: return emptyPlan(now)

        val localNow = LocalDateTime.ofInstant(now, zoneId)
        val today = localNow.toLocalDate()
        val cutoffDate = today.minusDays(historyWindowDays)
        val windowStart = maxOf(product.firstDrawDate, cutoffDate.minusDays(scheduleAlignmentDays))
        val todaySlotIsDue = today.dayOfWeek in product.drawDays &&
            !localNow.toLocalTime().isBefore(slot.resultAvailableAt)
        val windowEnd = if (today.dayOfWeek in product.drawDays && !todaySlotIsDue) {
            today.minusDays(1)
        } else {
            today
        }

        if (windowStart.isAfter(windowEnd)) {
            return SyncDateBackfillPlan(windowStart, cutoffDate, windowEnd, 0, 0, 0, 0, emptyList())
        }

        val scheduledDates = mutableListOf<LocalDate>()
        var date = windowStart
        while (!date.isAfter(windowEnd)) {
            if (date.dayOfWeek in product.drawDays) scheduledDates += date
            date = date.plusDays(1)
        }

        val storedDates = records.asSequence()
            .filter {
                it.identity.productId == query.productId &&
                    it.identity.drawSlot == query.drawSlot
            }
            .map { it.identity.drawAt.atZone(zoneId).toLocalDate() }
            .toSet()

        var alreadyStored = 0
        var confirmedNotPublished = 0
        var skippedCooldown = 0
        val targets = mutableListOf<LocalDate>()

        scheduledDates.forEach { candidateDate ->
            when {
                candidateDate in storedDates -> alreadyStored++
                drawSyncCheckpoints.isConfirmedNotPublished(query, candidateDate) ->
                    confirmedNotPublished++
                !drawSyncCheckpoints.canAttempt(query, candidateDate, now.toEpochMilli()) ->
                    skippedCooldown++
                else -> targets += candidateDate
            }
        }

        return SyncDateBackfillPlan(
            windowStart = windowStart,
            cutoffDate = cutoffDate,
            windowEnd = windowEnd,
            scheduledDateCount = scheduledDates.size,
            alreadyStoredCount = alreadyStored,
            confirmedNotPublishedCount = confirmedNotPublished,
            skippedCooldownCount = skippedCooldown,
            targetDates = targets.sortedDescending()
        )
    }

    /** Retained for callers that still require a one-date planning result. */
    fun plan(
        query: LatestDrawDiscoveryQuery,
        records: List<CanonicalDrawHistoryEntry>,
        now: Instant
    ): SyncDatePlan {
        val backfill = planBackfill(query, records, now)
        val firstTarget = backfill.targetDates.firstOrNull()
        return when {
            firstTarget != null -> SyncDatePlan(
                firstTarget, "INSPECT",
                "Có ngày quay còn thiếu trong cửa sổ lịch sử 365 ngày.",
                firstTarget
            )
            backfill.skippedCooldownCount > 0 -> SyncDatePlan(
                null, "COOLDOWN",
                "Có ${backfill.skippedCooldownCount} ngày đang chờ hết thời gian retry.",
                backfill.windowEnd
            )
            else -> SyncDatePlan(
                null, "ALREADY_CURRENT",
                "Không còn ngày quay cần bù trong cửa sổ lịch sử đã lập.",
                backfill.windowEnd
            )
        }
    }

    private fun emptyPlan(now: Instant): SyncDateBackfillPlan {
        val today = now.atZone(zoneId).toLocalDate()
        return SyncDateBackfillPlan(today, today, today, 0, 0, 0, 0, emptyList())
    }
}
