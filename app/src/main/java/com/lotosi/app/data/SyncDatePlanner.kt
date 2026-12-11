package com.lotosi.app.data

import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LotteryProduct
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class SyncDatePlan(
    val date: LocalDate?,
    val status: String,
    val reason: String,
    val inspectedDate: LocalDate? = null
)

/**
 * Dates are provider-page locators only. The planner scans every calendar day
 * in the product's source history range and never predicts that a draw should
 * exist on a particular weekday. Actual draw existence and completeness are
 * determined solely by provider-issued draw IDs.
 */
data class SyncDateBackfillPlan(
    val windowStart: LocalDate,
    val cutoffDate: LocalDate,
    val windowEnd: LocalDate,
    val scannedCalendarDateCount: Int,
    val alreadyStoredCount: Int,
    val confirmedNotPublishedCount: Int,
    val skippedCooldownCount: Int,
    val targetDates: List<LocalDate>
)

class SyncDatePlanner(
    private val drawSyncCheckpoints: DrawSyncCheckpointStore,
    private val zoneId: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
) {
    fun planBackfill(
        query: LatestDrawDiscoveryQuery,
        records: List<CanonicalDrawHistoryEntry>,
        now: Instant
    ): SyncDateBackfillPlan {
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId }
            ?: return emptyPlan(now)
        if (product.drawSlots.none { it.slotId == query.drawSlot }) return emptyPlan(now)

        val today = now.atZone(zoneId).toLocalDate()
        val windowStart = product.firstDrawDate
        val windowEnd = today
        if (windowStart.isAfter(windowEnd)) {
            return SyncDateBackfillPlan(windowStart, windowStart, windowEnd, 0, 0, 0, 0, emptyList())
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
        var date = windowStart
        var scanned = 0
        while (!date.isAfter(windowEnd)) {
            scanned++
            // A previous build may have permanently marked today's empty page.
            // Today is always rechecked because a draw can appear later in the same day.
            if (date == today && drawSyncCheckpoints.isConfirmedNotPublished(query, date, now.toEpochMilli())) {
                drawSyncCheckpoints.clear(query, date)
            }
            when {
                date in storedDates -> alreadyStored++
                drawSyncCheckpoints.isConfirmedNotPublished(query, date, now.toEpochMilli()) ->
                    confirmedNotPublished++
                !drawSyncCheckpoints.canAttempt(query, date, now.toEpochMilli()) ->
                    skippedCooldown++
                else -> targets += date
            }
            date = date.plusDays(1)
        }

        return SyncDateBackfillPlan(
            windowStart = windowStart,
            cutoffDate = windowStart,
            windowEnd = windowEnd,
            scannedCalendarDateCount = scanned,
            alreadyStoredCount = alreadyStored,
            confirmedNotPublishedCount = confirmedNotPublished,
            skippedCooldownCount = skippedCooldown,
            targetDates = targets.sortedDescending()
        )
    }

    /**
     * Compatibility planner for one incremental refresh. Discovery itself
     * scans older calendar dates until sources identify the latest published ID.
     */
    fun plan(
        query: LatestDrawDiscoveryQuery,
        records: List<CanonicalDrawHistoryEntry>,
        now: Instant
    ): SyncDatePlan {
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId }
            ?: return SyncDatePlan(null, "INVALID_QUERY", "Unknown LOTOSI product.")
        if (product.drawSlots.none { it.slotId == query.drawSlot }) {
            return SyncDatePlan(null, "INVALID_QUERY", "Unknown draw slot.")
        }

        val today = now.atZone(zoneId).toLocalDate()
        if (drawSyncCheckpoints.isConfirmedNotPublished(query, today, now.toEpochMilli())) {
            drawSyncCheckpoints.clear(query, today)
            return SyncDatePlan(
                today,
                "INSPECT",
                "Today is source-confirmed without a draw; discovery will locate the latest published draw ID.",
                today
            )
        }
        if (!drawSyncCheckpoints.canAttempt(query, today, now.toEpochMilli())) {
            return SyncDatePlan(
                null,
                "COOLDOWN",
                "Ngày nguồn $today vừa được kiểm tra; tạm hoãn truy vấn lặp.",
                today
            )
        }
        return SyncDatePlan(
            date = today,
            status = "INSPECT",
            reason = "Inspect today's dated source pages; provider draw IDs determine the latest published result.",
            inspectedDate = today
        )
    }

    private fun emptyPlan(now: Instant): SyncDateBackfillPlan {
        val today = now.atZone(zoneId).toLocalDate()
        return SyncDateBackfillPlan(today, today, today, 0, 0, 0, 0, emptyList())
    }
}
