package com.lotosi.app.presentation

import com.lotosi.app.data.CanonicalDrawHistoryEntry
import com.lotosi.app.data.DrawSyncCheckpointStore
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LotteryProduct
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Deterministic date-selection seam for the dashboard's incremental sync.
 *
 * This class intentionally does not fetch providers or mutate canonical history.
 * The caller supplies the same instant used to persist the attempt checkpoint.
 */
internal data class SyncDatePlan(
    val date: LocalDate?,
    val status: String,
    val reason: String,
    val inspectedDate: LocalDate? = null
)

internal class SyncDatePlanner(
    private val drawSyncCheckpoints: DrawSyncCheckpointStore,
    private val zoneId: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
) {
    /**
     * Checks only known holes inside the stored coverage range, then the next
     * scheduled draw after its newest row. With an empty archive it checks only
     * the newest eligible date; it never initiates a full historical crawl.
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
}
