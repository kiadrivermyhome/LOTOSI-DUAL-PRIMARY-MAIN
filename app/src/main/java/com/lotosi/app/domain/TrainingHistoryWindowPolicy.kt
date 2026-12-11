package com.lotosi.app.domain

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class TrainingHistoryWindowDecision(
    val eligible: Boolean,
    val minimumHistoryDays: Long,
    val observedHistoryDays: Long,
    val oldestDrawDate: LocalDate?,
    val cutoffDate: LocalDate,
    val historyDaysBySlot: Map<String, Long>,
    /** Verified draw volume per actual Lotto session; model scope remains ALL_SESSIONS. */
    val drawCountBySessionSlot: Map<String, Int>,
    /** Calendar coverage for each actual Lotto session, distinct from aggregate model scope. */
    val historyDaysBySessionSlot: Map<String, Long>,
    val missingSessionSlots: List<String>,
    val reason: String,
    val expectedScheduledDrawCountBySlot: Map<String, Int> = emptyMap(),
    val coveredScheduledDrawCountBySlot: Map<String, Int> = emptyMap(),
    val missingScheduledDrawCountBySlot: Map<String, Int> = emptyMap(),
    val duplicateScheduledDrawCountBySlot: Map<String, Int> = emptyMap(),
    val unscheduledDrawDateCountBySlot: Map<String, Int> = emptyMap(),
    val missingScheduledDrawDatePreviewBySlot: Map<String, List<LocalDate>> = emptyMap(),
    val duplicateScheduledDrawDatePreviewBySlot: Map<String, List<LocalDate>> = emptyMap(),
    val unscheduledDrawDatePreviewBySlot: Map<String, List<LocalDate>> = emptyMap()
)

/**
 * Dataset history scope follows the product model stream.
 *
 * Every product must have more than 365 calendar days of observed canonical
 * history. The rolling 366-date window must also contain exactly one verified
 * result for every due scheduled draw in every configured slot. Lotto 5/35 remains one
 * ALL_SESSIONS model stream, with DAY_13 and NIGHT_21 independently verified
 * on each date. A scheduled date with no result is a fail-closed gap until it
 * is reconciled; a date is never silently treated as a cancelled draw.
 */
object TrainingHistoryWindowPolicy {
    const val MINIMUM_HISTORY_DAYS = 366L
    const val MINIMUM_LOTTO_HISTORY_DAYS = 366L
    private const val MAX_DATE_PREVIEW = 12
    private val LOTOSI_ZONE = ZoneId.of("Asia/Ho_Chi_Minh")

    private data class SlotCoverage(
        val expectedDrawCount: Int,
        val coveredDrawCount: Int,
        val actualDrawCount: Int,
        val missingDates: List<LocalDate>,
        val duplicateDates: List<LocalDate>,
        val unscheduledDates: List<LocalDate>
    ) {
        val complete: Boolean
            get() = missingDates.isEmpty() &&
                duplicateDates.isEmpty() &&
                unscheduledDates.isEmpty() &&
                actualDrawCount == expectedDrawCount
    }

    private data class ScheduleCoverage(
        val bySlot: Map<String, SlotCoverage>,
        val unexpectedSlotIds: Set<String>
    ) {
        val complete: Boolean
            get() = unexpectedSlotIds.isEmpty() && bySlot.values.all { it.complete }

        val expectedCounts: Map<String, Int>
            get() = bySlot.mapValues { it.value.expectedDrawCount }

        val coveredCounts: Map<String, Int>
            get() = bySlot.mapValues { it.value.coveredDrawCount }

        val missingCounts: Map<String, Int>
            get() = bySlot.mapValues { it.value.missingDates.size }

        val duplicateCounts: Map<String, Int>
            get() = bySlot.mapValues { it.value.duplicateDates.size }

        val unscheduledCounts: Map<String, Int>
            get() = bySlot.mapValues { it.value.unscheduledDates.size }

        val missingDatePreviews: Map<String, List<LocalDate>>
            get() = bySlot.mapValues { it.value.missingDates.take(MAX_DATE_PREVIEW) }

        val duplicateDatePreviews: Map<String, List<LocalDate>>
            get() = bySlot.mapValues { it.value.duplicateDates.take(MAX_DATE_PREVIEW) }

        val unscheduledDatePreviews: Map<String, List<LocalDate>>
            get() = bySlot.mapValues { it.value.unscheduledDates.take(MAX_DATE_PREVIEW) }

        fun firstError(product: LotteryProduct): String? {
            unexpectedSlotIds.sorted().firstOrNull()?.let {
                return "${product.productId} contains an unconfigured draw slot: $it."
            }
            for ((slotId, slotCoverage) in bySlot.toSortedMap()) {
                slotCoverage.missingDates.firstOrNull()?.let { date ->
                    return "${product.productId}/$slotId schedule gap: $date has $slotId=0; " +
                        "${slotCoverage.missingDates.size} of ${slotCoverage.expectedDrawCount} " +
                        "scheduled dates are missing in the rolling ${TrainingHistoryWindowPolicy.MINIMUM_HISTORY_DAYS}-calendar-day window."
                }
                slotCoverage.duplicateDates.firstOrNull()?.let { date ->
                    return "${product.productId}/$slotId has duplicate canonical draws on $date " +
                        "($slotId=2 or more); exactly one result is permitted per scheduled date."
                }
                slotCoverage.unscheduledDates.firstOrNull()?.let { date ->
                    return "${product.productId}/$slotId contains a draw on unscheduled date $date; " +
                        "reconcile the configured draw calendar before training."
                }
                if (!slotCoverage.complete) {
                    return "${product.productId}/$slotId scheduled draw coverage is incomplete: " +
                        "${slotCoverage.coveredDrawCount}/${slotCoverage.expectedDrawCount} due dates covered."
                }
            }
            return null
        }
    }

    fun minimumHistoryDays(productId: String): Long =
        if (productId == "LOTTO_5_35") MINIMUM_LOTTO_HISTORY_DAYS
        else MINIMUM_HISTORY_DAYS

    fun evaluate(snapshot: DatasetSnapshot): TrainingHistoryWindowDecision {
        val cutoffAt = snapshot.cutoffAt.atZone(LOTOSI_ZONE)
        val cutoffDate = cutoffAt.toLocalDate()
        val cutoffTime = cutoffAt.toLocalTime()
        val product = LotteryProduct.entries.singleOrNull { it.productId == snapshot.productId }
        val isLotto = snapshot.productId == LotteryProduct.LOTTO_5_35.productId
        val unifiedLotto = DatasetSnapshotScope.isUnifiedLotto(snapshot.productId, snapshot.drawSlot)
        val validScope = when {
            product == null -> false
            isLotto -> unifiedLotto
            else -> product.drawSlots.any { it.slotId == snapshot.drawSlot }
        }
        val requiredScope = when {
            product == null || !validScope -> emptyList()
            isLotto -> listOf(DatasetSnapshotScope.ALL_SESSIONS)
            else -> listOf(snapshot.drawSlot)
        }
        val minimumDays = minimumHistoryDays(snapshot.productId)

        val scheduleCoverage = if (product != null && validScope) {
            auditScheduleCoverage(product, snapshot.draws, cutoffDate, cutoffTime)
        } else {
            ScheduleCoverage(emptyMap(), emptySet())
        }

        val drawCountBySessionSlot = if (isLotto && unifiedLotto && product != null) {
            product.drawSlots.associate { slot ->
                slot.slotId to (scheduleCoverage.bySlot[slot.slotId]?.actualDrawCount ?: 0)
            }
        } else {
            emptyMap()
        }
        val historyDaysBySessionSlot = if (isLotto && unifiedLotto && product != null) {
            product.drawSlots.associate { slot ->
                val oldestForSlot = snapshot.draws
                    .filter { it.identity.drawSlot == slot.slotId }
                    .minOfOrNull { it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate() }
                slot.slotId to calendarCoverageDays(cutoffDate, oldestForSlot)
            }
        } else {
            emptyMap()
        }
        val missingSessionSlots = drawCountBySessionSlot
            .filterValues { it == 0 }
            .keys
            .sorted()

        val historyDaysBySlot = when {
            isLotto && unifiedLotto -> {
                val oldestAcrossSessions = snapshot.draws.minOfOrNull {
                    it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
                }
                mapOf(
                    DatasetSnapshotScope.ALL_SESSIONS to
                        calendarCoverageDays(cutoffDate, oldestAcrossSessions)
                )
            }
            product != null && validScope -> requiredScope.associateWith { slotId ->
                val oldestForSlot = snapshot.draws
                    .filter { it.identity.drawSlot == slotId }
                    .minOfOrNull { it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate() }
                calendarCoverageDays(cutoffDate, oldestForSlot)
            }
            else -> emptyMap()
        }

        val observedDays = if (isLotto) {
            historyDaysBySessionSlot.values.minOrNull() ?: 0L
        } else {
            historyDaysBySlot.values.minOrNull() ?: 0L
        }
        val oldestDrawDate = snapshot.draws.minOfOrNull {
            it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
        }
        val insufficientScopes = historyDaysBySlot.filterValues { it < minimumDays }
        val insufficientSessionSlots = historyDaysBySessionSlot.filterValues { it < minimumDays }
        val scheduleError = if (product != null && validScope) {
            scheduleCoverage.firstError(product)
        } else null
        val eligible = validScope &&
            insufficientScopes.isEmpty() &&
            insufficientSessionSlots.isEmpty() &&
            scheduleCoverage.complete &&
            missingSessionSlots.isEmpty()

        val reason = when {
            product == null ->
                "Training blocked: unknown LOTOSI product."
            isLotto && !unifiedLotto ->
                "Lotto 5/35 must use one ALL_SESSIONS snapshot combining DAY_13 and NIGHT_21."
            !validScope ->
                "Training blocked: snapshot draw slot does not match the configured product schedule."
            scheduleError != null -> scheduleError
            missingSessionSlots.isNotEmpty() ->
                "Lotto history is missing required draw sessions: ${missingSessionSlots.joinToString(", ")}."
            insufficientSessionSlots.isNotEmpty() -> {
                val detail = insufficientSessionSlots.entries.sortedBy { it.key }.joinToString(", ") {
                    "${it.key}=${it.value} calendar days"
                }
                "Lotto session history is insufficient: ${minimumDays} calendar days are required; observed: $detail."
            }
            eligible ->
                "History window passed: all due scheduled draws in the rolling $minimumDays-calendar-day " +
                    (if (isLotto) "ALL_SESSIONS stream" else "product stream") +
                    " have exactly one verified canonical result through $cutoffDate."
            else -> {
                val detail = insufficientScopes.entries.joinToString(", ") { (scope, days) ->
                    "$scope=$days calendar days"
                }
                "History window is insufficient: $minimumDays calendar days are required; observed: $detail."
            }
        }

        return TrainingHistoryWindowDecision(
            eligible = eligible,
            minimumHistoryDays = minimumDays,
            observedHistoryDays = observedDays,
            oldestDrawDate = oldestDrawDate,
            cutoffDate = cutoffDate,
            historyDaysBySlot = historyDaysBySlot,
            drawCountBySessionSlot = drawCountBySessionSlot,
            historyDaysBySessionSlot = historyDaysBySessionSlot,
            missingSessionSlots = missingSessionSlots,
            reason = reason,
            expectedScheduledDrawCountBySlot = scheduleCoverage.expectedCounts,
            coveredScheduledDrawCountBySlot = scheduleCoverage.coveredCounts,
            missingScheduledDrawCountBySlot = scheduleCoverage.missingCounts,
            duplicateScheduledDrawCountBySlot = scheduleCoverage.duplicateCounts,
            unscheduledDrawDateCountBySlot = scheduleCoverage.unscheduledCounts,
            missingScheduledDrawDatePreviewBySlot = scheduleCoverage.missingDatePreviews,
            duplicateScheduledDrawDatePreviewBySlot = scheduleCoverage.duplicateDatePreviews,
            unscheduledDrawDatePreviewBySlot = scheduleCoverage.unscheduledDatePreviews
        )
    }

    private fun auditScheduleCoverage(
        product: LotteryProduct,
        draws: List<DatasetSnapshotDraw>,
        cutoffDate: LocalDate,
        cutoffTime: LocalTime
    ): ScheduleCoverage {
        val firstRequiredDate = cutoffDate.minusDays(MINIMUM_HISTORY_DAYS - 1L)
        val windowDates = (0 until MINIMUM_HISTORY_DAYS.toInt()).map { offset ->
            firstRequiredDate.plusDays(offset.toLong())
        }
        val windowDraws = draws.filter { draw ->
            val date = draw.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
            !date.isBefore(firstRequiredDate) && !date.isAfter(cutoffDate)
        }
        val recordsBySlotAndDate = windowDraws.groupBy { draw ->
            draw.identity.drawSlot to draw.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
        }
        val configuredSlots = product.drawSlots.map { it.slotId }.toSet()
        val unexpectedSlots = windowDraws.map { it.identity.drawSlot }
            .filter { it !in configuredSlots }
            .toSet()

        val bySlot = product.drawSlots.associate { slot ->
            val expectedDates = windowDates.filter { date ->
                product.isScheduled(date.dayOfWeek, slot.slotId) &&
                    !(date == cutoffDate && cutoffTime.isBefore(slot.resultAvailableAt))
            }
            val missing = expectedDates.filter { date ->
                recordsBySlotAndDate[slot.slotId to date].orEmpty().isEmpty()
            }
            val duplicate = expectedDates.filter { date ->
                recordsBySlotAndDate[slot.slotId to date].orEmpty().size > 1
            }
            val covered = expectedDates.count { date ->
                recordsBySlotAndDate[slot.slotId to date].orEmpty().size == 1
            }
            val unscheduled = windowDraws.asSequence()
                .filter { it.identity.drawSlot == slot.slotId }
                .map { it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate() }
                .filter { date ->
                    !product.isScheduled(date.dayOfWeek, slot.slotId) ||
                        (date == cutoffDate && cutoffTime.isBefore(slot.resultAvailableAt))
                }
                .distinct()
                .sorted()
                .toList()
            val actual = windowDraws.count { it.identity.drawSlot == slot.slotId }
            slot.slotId to SlotCoverage(
                expectedDrawCount = expectedDates.size,
                coveredDrawCount = covered,
                actualDrawCount = actual,
                missingDates = missing,
                duplicateDates = duplicate,
                unscheduledDates = unscheduled
            )
        }
        return ScheduleCoverage(bySlot, unexpectedSlots)
    }

    /** Inclusive calendar-date count; 366 dates means a period longer than 365 days. */
    fun historySpanDays(cutoffDate: LocalDate, oldestDrawDate: LocalDate?): Long {
        if (oldestDrawDate == null || oldestDrawDate.isAfter(cutoffDate)) return 0L
        return ChronoUnit.DAYS.between(oldestDrawDate, cutoffDate).coerceAtLeast(0L) + 1L
    }

    /** Inclusive count of calendar dates represented by the oldest draw through cutoff. */
    private fun calendarCoverageDays(cutoffDate: LocalDate, oldestDrawDate: LocalDate?): Long {
        if (oldestDrawDate == null || oldestDrawDate.isAfter(cutoffDate)) return 0L
        return ChronoUnit.DAYS.between(oldestDrawDate, cutoffDate).coerceAtLeast(0L) + 1L
    }
}
