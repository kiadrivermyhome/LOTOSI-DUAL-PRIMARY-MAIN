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
 * Builds past-only backfill plans. Standard products and Lotto 5/35 use a 365-day
 * history window. Lotto DAY_13 and NIGHT_21 requests remain separate so each
 * canonical draw is fetched and validated while the model history stays ALL_SESSIONS.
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
        val effectiveHistoryWindowDays = if (query.productId == "LOTTO_5_35") {
            365L // Historical fetch/backfill range is intentionally independent of the AI training gate.
        } else {
            historyWindowDays
        }
        val cutoffDate = today.minusDays(effectiveHistoryWindowDays)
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

    /**
     * Compatibility planner for the normal incremental sync path.
     * The initial historical backfill is handled only by planBackfill().
     */
    fun plan(
        query: LatestDrawDiscoveryQuery,
        records: List<CanonicalDrawHistoryEntry>,
        now: Instant
    ): SyncDatePlan {
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId }
            ?: return SyncDatePlan(null, "INVALID_QUERY", "Unknown LOTOSI product.")
        val slot = product.drawSlots.singleOrNull { it.slotId == query.drawSlot }
            ?: return SyncDatePlan(null, "INVALID_QUERY", "Unknown draw slot.")

        val localNow = LocalDateTime.ofInstant(now, zoneId)
        val today = localNow.toLocalDate()
        val latestEligibleDate = (0L..31L)
            .asSequence()
            .map { today.minusDays(it) }
            .firstOrNull { date ->
                !date.isBefore(product.firstDrawDate) &&
                    date.dayOfWeek in product.drawDays &&
                    (date != today || !localNow.toLocalTime().isBefore(slot.resultAvailableAt))
            } ?: return SyncDatePlan(
                null, "NOT_DUE", "Chưa đến thời điểm kiểm tra kỳ quay mới."
            )

        val savedDates = records.mapTo(sortedSetOf()) {
            it.identity.drawAt.atZone(zoneId).toLocalDate()
        }
        val datesToCheck = if (savedDates.isEmpty()) {
            listOf(latestEligibleDate)
        } else {
            buildList {
                var date = savedDates.first()
                while (!date.isAfter(latestEligibleDate)) {
                    if (!date.isBefore(product.firstDrawDate) &&
                        date.dayOfWeek in product.drawDays &&
                        date !in savedDates
                    ) {
                        add(date)
                    }
                    date = date.plusDays(1)
                }
            }
        }

        for (date in datesToCheck) {
            if (drawSyncCheckpoints.isConfirmedNotPublished(query, date)) continue
            if (!drawSyncCheckpoints.canAttempt(query, date, now.toEpochMilli())) {
                return SyncDatePlan(
                    null,
                    "COOLDOWN",
                    "Kỳ $date vừa được kiểm tra. Tạm hoãn truy vấn lại để tránh quét lặp.",
                    date
                )
            }
            return SyncDatePlan(
                date,
                "INSPECT",
                "Có ngày quay còn thiếu hoặc kỳ mới chưa được lưu.",
                date
            )
        }

        return SyncDatePlan(
            null,
            "ALREADY_CURRENT",
            "Không có ngày quay còn thiếu trong phạm vi dữ liệu đã lưu. Không gửi request đến nguồn.",
            latestEligibleDate
        )
    }

    private fun emptyPlan(now: Instant): SyncDateBackfillPlan {
        val today = now.atZone(zoneId).toLocalDate()
        return SyncDateBackfillPlan(today, today, today, 0, 0, 0, 0, emptyList())
    }
}
