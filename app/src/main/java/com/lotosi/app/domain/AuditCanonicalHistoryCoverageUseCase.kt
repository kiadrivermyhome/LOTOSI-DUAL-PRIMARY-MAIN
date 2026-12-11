package com.lotosi.app.domain

import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.time.LocalDate
import java.time.ZoneId

data class CanonicalHistorySlotCoverage(
    val productId: String,
    val displayName: String,
    val drawSlot: String,
    val firstDrawDate: LocalDate,
    val cutoffDate: LocalDate,
    val canonicalRecordCount: Int,
    val oldestCanonicalDrawDate: LocalDate?,
    val newestCanonicalDrawDate: LocalDate?,
    val historySpanDays: Long,
    val meetsMinimumTrainingHistorySpan: Boolean,
    val rollingWindowStartDate: LocalDate,
    val rollingScheduledDateCandidateCount: Int,
    val rollingCoveredDateCount: Int,
    val rollingGapCandidateCount: Int,
    val rollingAmbiguousDateCount: Int,
    val rollingUnscheduledDateCount: Int,
    val meetsRollingScheduleCoverage: Boolean,
    val rollingGapDatePreview: List<LocalDate>,
    val rollingAmbiguousDatePreview: List<LocalDate>,
    val scheduledDateCandidateCount: Int,
    val coveredDateCount: Int,
    val gapCandidateCount: Int,
    val ambiguousDateCount: Int,
    val recordsOutsideCurrentScheduleCount: Int,
    val todaySessionNotYetDue: Boolean,
    val gapDatePreview: List<LocalDate>,
    val ambiguousDatePreview: List<LocalDate>,
    val minimumHistoryDays: Long = TrainingHistoryWindowPolicy.MINIMUM_HISTORY_DAYS,
    /** Exact rolling-window decision used by the automatic training history gate. */
    val automaticTrainingEligible: Boolean = false,
    val automaticTrainingHistoryFingerprint: String? = null,
    val automaticTrainingReadinessReason: String = "Automatic training history has not been evaluated.",
    val automaticTrainingObservedHistoryDays: Long = 0L,
    val automaticTrainingExpectedScheduledDrawCount: Int = 0,
    val automaticTrainingCoveredScheduledDrawCount: Int = 0,
    val automaticTrainingMissingScheduledDrawCount: Int = 0,
    val automaticTrainingDuplicateScheduledDrawCount: Int = 0,
    val automaticTrainingMissingDatePreview: List<LocalDate> = emptyList(),
    val automaticTrainingDuplicateDatePreview: List<LocalDate> = emptyList(),
    val automaticTrainingUnscheduledDatePreview: List<LocalDate> = emptyList()
)

data class CanonicalHistoryCoverageReport(
    val auditedAt: Instant,
    val cutoffDate: LocalDate,
    val totalCanonicalRecordCount: Int,
    val totalScheduledDateCandidateCount: Int,
    val totalCoveredDateCount: Int,
    val totalGapCandidateCount: Int,
    val totalAmbiguousDateCount: Int,
    val totalRecordsOutsideCurrentScheduleCount: Int,
    val slots: List<CanonicalHistorySlotCoverage>
)

/**
 * Read-only schedule coverage diagnostic over verified canonical history.
 *
 * A "gap candidate" means a date/slot exists in the current product catalog
 * schedule but no canonical TRUE row is stored for that date. It is NOT proof
 * that a draw was actually held or that a result is missing: historical
 * schedule exceptions and cancelled draws require source verification.
 *
 * This use case never queries providers, writes history, backfills results,
 * creates Forecast/Evaluation receipts or starts training.
 */
class AuditCanonicalHistoryCoverageUseCase(
    private val readCanonicalPoolHistory: ReadCanonicalPoolHistoryUseCase,
    private val clock: Clock = Clock.systemUTC()
) {
    fun execute(): CanonicalHistoryCoverageReport {
        val auditedAt = clock.instant()
        val localNow = auditedAt.atZone(LOTOSI_ZONE)
        val today = localNow.toLocalDate()
        val currentLocalTime = localNow.toLocalTime()
        val slotReports = mutableListOf<CanonicalHistorySlotCoverage>()

        LotteryProduct.entries.forEach { product ->
            val pool = LotteryDataPool.forProduct(product.productId)
                ?: error("No canonical pool is configured for ${product.productId}.")
            val combinedLottoRecords = if (product.productId == "LOTTO_5_35") {
                val combinedFrom = product.firstDrawDate.atStartOfDay(LOTOSI_ZONE).toInstant()
                val combinedTo = today.plusDays(1).atStartOfDay(LOTOSI_ZONE).toInstant().minusMillis(1)
                when (val read = readCanonicalPoolHistory.execute(
                    CanonicalPoolHistoryQuery(
                        poolId = pool.poolId,
                        fromEpochMs = combinedFrom.toEpochMilli(),
                        toEpochMs = combinedTo.toEpochMilli(),
                        drawSlot = null
                    )
                )) {
                    is CanonicalPoolHistoryQueryResult.Success -> read.records
                    is CanonicalPoolHistoryQueryResult.Rejected ->
                        error("Combined Lotto history read rejected: ${read.reason}")
                }
            } else {
                emptyList()
            }
            product.drawSlots.forEach { slot ->
                val from = product.firstDrawDate.atStartOfDay(LOTOSI_ZONE).toInstant()
                val to = today.plusDays(1).atStartOfDay(LOTOSI_ZONE).toInstant().minusMillis(1)
                val read = readCanonicalPoolHistory.execute(
                    CanonicalPoolHistoryQuery(
                        poolId = pool.poolId,
                        fromEpochMs = from.toEpochMilli(),
                        toEpochMs = to.toEpochMilli(),
                        drawSlot = slot.slotId
                    )
                )
                val records = when (read) {
                    is CanonicalPoolHistoryQueryResult.Success -> read.records
                    is CanonicalPoolHistoryQueryResult.Rejected ->
                        error("Canonical coverage read rejected for ${product.productId}/${slot.slotId}: ${read.reason}")
                }

                val recordsByDate = records.groupBy { it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate() }
                val scheduledDates = linkedSetOf<LocalDate>()
                var date = product.firstDrawDate
                while (!date.isAfter(today)) {
                    if (product.isScheduled(date.dayOfWeek, slot.slotId)) {
                        scheduledDates += date
                    }
                    date = date.plusDays(1)
                }

                // Count today's scheduled slot only after its configured result
                // availability cutoff. Do not invent an exact actual draw time.
                val todayScheduled = today in scheduledDates
                val todayNotYetDue = todayScheduled && currentLocalTime.isBefore(slot.resultAvailableAt)
                val dueCandidates = scheduledDates.filter { candidateDate ->
                    candidateDate.isBefore(today) ||
                        (candidateDate == today && !todayNotYetDue)
                }

                val gaps = dueCandidates.filter { recordsByDate[it].isNullOrEmpty() }
                val ambiguous = dueCandidates.filter { (recordsByDate[it]?.size ?: 0) > 1 }
                val covered = dueCandidates.count { recordsByDate[it]?.size == 1 }
                val outsideScheduleCount = records.count { record ->
                    val recordDate = record.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
                    recordDate !in scheduledDates
                }
                val historyRecordsForWindow = if (product.productId == "LOTTO_5_35") {
                    combinedLottoRecords
                } else {
                    records
                }
                // This row represents one draw slot. Report its observed date span
                // from its own records; the ALL_SESSIONS snapshot below remains combined.
                val oldestCanonicalDrawDate = records.minOfOrNull {
                    it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
                }
                val historySpanDays = TrainingHistoryWindowPolicy.historySpanDays(today, oldestCanonicalDrawDate)
                val minimumHistoryDays = TrainingHistoryWindowPolicy.minimumHistoryDays(product.productId)

                // Separate descriptive 365-day coverage from the stricter 366-day
                // automatic-training admission policy. Never weaken the training gate.
                val rollingWindowStartDate = today.minusDays(ROLLING_COVERAGE_DAYS - 1L)
                val rollingDueCandidates = dueCandidates.filter { !it.isBefore(rollingWindowStartDate) }
                val rollingGaps = rollingDueCandidates.filter { recordsByDate[it].isNullOrEmpty() }
                val rollingAmbiguous = rollingDueCandidates.filter { (recordsByDate[it]?.size ?: 0) > 1 }
                val rollingCovered = rollingDueCandidates.count { recordsByDate[it]?.size == 1 }
                val rollingUnscheduledDates = records.asSequence()
                    .map { it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate() }
                    .filter { !it.isBefore(rollingWindowStartDate) && !it.isAfter(today) }
                    .filter { candidateDate ->
                        !product.isScheduled(candidateDate.dayOfWeek, slot.slotId) ||
                            (candidateDate == today && todayNotYetDue)
                    }
                    .distinct()
                    .sorted()
                    .toList()
                val meetsRollingScheduleCoverage =
                    rollingDueCandidates.isNotEmpty() &&
                        rollingCovered == rollingDueCandidates.size &&
                        rollingGaps.isEmpty() &&
                        rollingAmbiguous.isEmpty() &&
                        rollingUnscheduledDates.isEmpty()

                // Re-evaluate the exact rolling training window from canonical TRUE rows.
                // LOTTO stays one ALL_SESSIONS model stream while retaining both session identities.
                val trainingCutoffAt = auditedAt.truncatedTo(ChronoUnit.MILLIS)
                val trainingDraws = historyRecordsForWindow
                    .filter { !it.identity.drawAt.isAfter(trainingCutoffAt) }
                    .map { row ->
                        DatasetSnapshotDraw(
                            identity = row.identity,
                            payload = row.payload,
                            evidenceRecordIdsBySource = row.evidenceSha256BySource
                        )
                    }
                val trainingScope = if (product.productId == "LOTTO_5_35") {
                    DatasetSnapshotScope.ALL_SESSIONS
                } else {
                    slot.slotId
                }
                val trainingSnapshotAttempt = runCatching {
                    DatasetSnapshotCodec.create(
                        productId = product.productId,
                        poolId = pool.poolId,
                        drawSlot = trainingScope,
                        cutoffAt = trainingCutoffAt,
                        draws = trainingDraws
                    )
                }
                val trainingDecision = trainingSnapshotAttempt.getOrNull()?.let {
                    TrainingHistoryWindowPolicy.evaluate(it)
                }
                val trainingReason = trainingDecision?.reason
                    ?: "Automatic training history snapshot could not be validated: " +
                    (trainingSnapshotAttempt.exceptionOrNull()?.message ?: "no snapshot was produced.")
                val trainingExpected = trainingDecision
                    ?.expectedScheduledDrawCountBySlot?.get(slot.slotId) ?: 0
                val trainingCovered = trainingDecision
                    ?.coveredScheduledDrawCountBySlot?.get(slot.slotId) ?: 0
                val trainingMissing = trainingDecision
                    ?.missingScheduledDrawCountBySlot?.get(slot.slotId) ?: 0
                val trainingDuplicate = trainingDecision
                    ?.duplicateScheduledDrawCountBySlot?.get(slot.slotId) ?: 0

                slotReports += CanonicalHistorySlotCoverage(
                    productId = product.productId,
                    displayName = product.displayName,
                    drawSlot = slot.slotId,
                    firstDrawDate = product.firstDrawDate,
                    cutoffDate = today,
                    canonicalRecordCount = records.size,
                    oldestCanonicalDrawDate = oldestCanonicalDrawDate,
                    newestCanonicalDrawDate = records.maxOfOrNull {
                        it.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
                    },
                    historySpanDays = historySpanDays,
                    minimumHistoryDays = minimumHistoryDays,
                    meetsMinimumTrainingHistorySpan = historySpanDays >= minimumHistoryDays,
                    rollingWindowStartDate = rollingWindowStartDate,
                    rollingScheduledDateCandidateCount = rollingDueCandidates.size,
                    rollingCoveredDateCount = rollingCovered,
                    rollingGapCandidateCount = rollingGaps.size,
                    rollingAmbiguousDateCount = rollingAmbiguous.size,
                    rollingUnscheduledDateCount = rollingUnscheduledDates.size,
                    meetsRollingScheduleCoverage = meetsRollingScheduleCoverage,
                    rollingGapDatePreview = rollingGaps.take(MAX_DATE_PREVIEW),
                    rollingAmbiguousDatePreview = rollingAmbiguous.take(MAX_DATE_PREVIEW),
                    scheduledDateCandidateCount = dueCandidates.size,
                    coveredDateCount = covered,
                    gapCandidateCount = gaps.size,
                    ambiguousDateCount = ambiguous.size,
                    recordsOutsideCurrentScheduleCount = outsideScheduleCount,
                    todaySessionNotYetDue = todayNotYetDue,
                    gapDatePreview = gaps.take(MAX_DATE_PREVIEW),
                    ambiguousDatePreview = ambiguous.take(MAX_DATE_PREVIEW),
                    automaticTrainingEligible = trainingDecision?.eligible == true,
                    automaticTrainingHistoryFingerprint =
                        trainingSnapshotAttempt.getOrNull()?.historyFingerprint,
                    automaticTrainingReadinessReason = trainingReason,
                    automaticTrainingObservedHistoryDays = trainingDecision?.observedHistoryDays ?: 0L,
                    automaticTrainingExpectedScheduledDrawCount = trainingExpected,
                    automaticTrainingCoveredScheduledDrawCount = trainingCovered,
                    automaticTrainingMissingScheduledDrawCount = trainingMissing,
                    automaticTrainingDuplicateScheduledDrawCount = trainingDuplicate,
                    automaticTrainingMissingDatePreview = trainingDecision
                        ?.missingScheduledDrawDatePreviewBySlot?.get(slot.slotId).orEmpty(),
                    automaticTrainingDuplicateDatePreview = trainingDecision
                        ?.duplicateScheduledDrawDatePreviewBySlot?.get(slot.slotId).orEmpty(),
                    automaticTrainingUnscheduledDatePreview = trainingDecision
                        ?.unscheduledDrawDatePreviewBySlot?.get(slot.slotId).orEmpty()
                )
            }
        }

        return CanonicalHistoryCoverageReport(
            auditedAt = auditedAt,
            cutoffDate = today,
            totalCanonicalRecordCount = slotReports.sumOf { it.canonicalRecordCount },
            totalScheduledDateCandidateCount = slotReports.sumOf { it.scheduledDateCandidateCount },
            totalCoveredDateCount = slotReports.sumOf { it.coveredDateCount },
            totalGapCandidateCount = slotReports.sumOf { it.gapCandidateCount },
            totalAmbiguousDateCount = slotReports.sumOf { it.ambiguousDateCount },
            totalRecordsOutsideCurrentScheduleCount = slotReports.sumOf {
                it.recordsOutsideCurrentScheduleCount
            },
            slots = slotReports
        )
    }

    private companion object {
        val LOTOSI_ZONE = ZoneId.of("Asia/Ho_Chi_Minh")
        const val MAX_DATE_PREVIEW = 12
        const val ROLLING_COVERAGE_DAYS = 365L
    }
}
