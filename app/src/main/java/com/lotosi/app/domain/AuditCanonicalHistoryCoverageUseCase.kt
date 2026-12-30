package com.lotosi.app.domain

import java.time.Clock
import com.lotosi.app.domain.LOTOSITime
import java.time.Instant

data class CanonicalHistoryRowRejection(
    val drawId: String,
    val drawSlot: String,
    val reason: String
)

data class CanonicalHistorySlotCoverage(
    val productId: String,
    val displayName: String,
    /** ALL_SESSIONS for Lotto 5/35; otherwise the product's only slot. */
    val drawSlot: String,
    val canonicalRecordCount: Int,
    /** Rows read from this product pool but excluded from usable Canonical input, with exact reasons. */
    val rejectedCanonicalRows: List<CanonicalHistoryRowRejection>,
    val firstDrawId: String?,
    val lastDrawId: String?,
    val missingDrawIdCount: Long,
    val missingDrawIdPreview: List<String>,
    val duplicateDrawIds: List<String>,
    val invalidDrawIds: List<String>,
    val outOfOrderTransitions: List<String>,
    val sequenceComplete: Boolean,
    val sequenceReason: String,
    /** Exact snapshot lineage for the same ID sequence used by feature preparation. */
    val automaticTrainingHistoryFingerprint: String?,
    /** Readiness is sequence/schema/evidence integrity only; it does not enable AI training. */
    val automaticTrainingEligible: Boolean,
    val automaticTrainingReadinessReason: String,
    val automaticTrainingObservedDrawCount: Int,
    val automaticTrainingRequiredDrawCount: Int,
    val automaticTrainingSequenceComplete: Boolean
)

data class CanonicalHistoryCoverageReport(
    val auditedAt: Instant,
    val totalCanonicalRecordCount: Int,
    val totalRejectedCanonicalRowCount: Int,
    val totalMissingDrawIdCount: Long,
    val totalDuplicateDrawIdCount: Int,
    val totalInvalidDrawIdCount: Int,
    val totalOutOfOrderTransitionCount: Int,
    val slots: List<CanonicalHistorySlotCoverage>
)

/**
 * Read-only product-wide natural draw-ID audit over canonical TRUE history.
 *
 * No expected dates, weekday calendars or elapsed-time thresholds are created.
 * A draw is missing only when its natural-number ID lies between observed IDs.
 * Lotto DAY_13 and NIGHT_21 retain separate identities but form one product-wide
 * sequence and one ALL_SESSIONS snapshot.
 *
 * Snapshot fingerprint is retained for exact feature preparation lineage.
 * This audit never writes history, fetches providers or starts neural training.
 */
class AuditCanonicalHistoryCoverageUseCase(
    private val readCanonicalPoolHistory: ReadCanonicalPoolHistoryUseCase,
    private val clock: Clock = LOTOSITime.systemClock()
) {
    fun execute(): CanonicalHistoryCoverageReport {
        val auditedAt = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
        val reports = LotteryProduct.entries.map { product ->
            val pool = LotteryDataPool.forProduct(product.productId)
                ?: error("No canonical pool is configured for ${product.productId}.")
            // Full product history is audited by provider draw ID. The audit
            // timestamp is report metadata, not a lower/upper draw selection key.
            val read = readCanonicalPoolHistory.executeForIntegrityAudit(
                CanonicalPoolHistoryQuery(
                    poolId = pool.poolId,
                    drawSlot = null
                )
            )
            val productRows = when (read) {
                is CanonicalPoolHistoryQueryResult.Success -> read.records
                is CanonicalPoolHistoryQueryResult.Rejected ->
                    error("Canonical history read rejected for ${product.productId}: ${read.reason}")
            }.filter { it.identity.productId == product.productId }

            // Do not silently filter bad rows out of the audit. Keep a per-Draw-ID
            // rejection record so the operator can identify the exact admission gate.
            val rejectedRows = mutableListOf<CanonicalHistoryRowRejection>()
            val records = productRows.filter { record ->
                val integrity = CanonicalDrawHistoryIntegrityValidator.validate(
                    identity = record.identity,
                    poolId = record.poolId,
                    payload = record.payload,
                    verificationStatus = record.verificationStatus,
                    evidenceSha256BySource = record.evidenceSha256BySource
                )
                if (integrity == CanonicalDrawHistoryIntegrity.Valid) {
                    true
                } else {
                    val reason = when (integrity) {
                        CanonicalDrawHistoryIntegrity.Valid -> error("Unreachable valid integrity branch.")
                        is CanonicalDrawHistoryIntegrity.Invalid -> integrity.reason
                    }
                    rejectedRows += CanonicalHistoryRowRejection(
                        drawId = record.identity.drawId,
                        drawSlot = record.identity.drawSlot,
                        reason = reason
                    )
                    false
                }
            }.sortedWith { first, second ->
                val firstValid = DrawIdSequenceAuditor.parseDrawIdInput(first.identity.drawId) != null
                val secondValid = DrawIdSequenceAuditor.parseDrawIdInput(second.identity.drawId) != null
                when {
                    firstValid && secondValid ->
                        DrawIdSequenceAuditor.compareNaturalDrawIds(first.identity.drawId, second.identity.drawId)
                    firstValid -> -1
                    secondValid -> 1
                    else -> first.identity.drawId.compareTo(second.identity.drawId)
                }
            }

            val drawSlot = if (product == LotteryProduct.LOTTO_5_35) {
                DatasetSnapshotScope.ALL_SESSIONS
            } else {
                product.drawSlots.single().slotId
            }
            val audit = DrawIdSequenceAuditor.audit(
                productId = product.productId,
                chronologicalDrawIds = records.map { it.identity.drawId }
            )

            val allInputDraws = records.map { record ->
                DatasetSnapshotDraw(
                    identity = record.identity,
                    payload = record.payload,
                    evidenceRecordIdsBySource = record.evidenceSha256BySource
                )
            }
            val inputWindow = TrainingHistoryWindowPolicy.selectInputWindow(
                productId = product.productId,
                draws = allInputDraws,
                asOf = auditedAt
            )
            val snapshotResult = if (!inputWindow.ready) {
                null
            } else {
                runCatching {
                    DatasetSnapshotCodec.create(
                        productId = product.productId,
                        poolId = pool.poolId,
                        drawSlot = drawSlot,
                        cutoffAt = auditedAt,
                        draws = inputWindow.selectedDraws
                    )
                }.getOrNull()
            }
            val historyDecision = snapshotResult?.let(TrainingHistoryWindowPolicy::evaluate)
            val historyReady = historyDecision?.eligible == true

            CanonicalHistorySlotCoverage(
                productId = product.productId,
                displayName = product.displayName,
                drawSlot = drawSlot,
                canonicalRecordCount = records.size,
                rejectedCanonicalRows = rejectedRows.sortedWith(
                    compareBy<CanonicalHistoryRowRejection> { it.drawId }
                        .thenBy { it.drawSlot }
                        .thenBy { it.reason }
                ),
                firstDrawId = audit.firstDrawId,
                lastDrawId = audit.lastDrawId,
                missingDrawIdCount = audit.missingDrawIdCount,
                missingDrawIdPreview = audit.missingDrawIdPreview,
                duplicateDrawIds = audit.duplicateDrawIds,
                invalidDrawIds = audit.invalidDrawIds,
                outOfOrderTransitions = audit.outOfOrderTransitions,
                sequenceComplete = audit.isContiguous,
                sequenceReason = audit.reason,
                automaticTrainingHistoryFingerprint = snapshotResult?.historyFingerprint,
                automaticTrainingEligible = historyReady,
                automaticTrainingReadinessReason = when {
                    !inputWindow.ready -> inputWindow.reason
                    historyDecision == null -> "The selected Draw ID input window could not be persisted as an immutable snapshot."
                    else -> historyDecision.reason
                },
                automaticTrainingObservedDrawCount = inputWindow.selectedDraws.size,
                automaticTrainingRequiredDrawCount = inputWindow.requiredDrawCount,
                automaticTrainingSequenceComplete = inputWindow.sequence?.isContiguous == true
            )
        }

        return CanonicalHistoryCoverageReport(
            auditedAt = auditedAt,
            totalCanonicalRecordCount = reports.sumOf { it.canonicalRecordCount },
            totalRejectedCanonicalRowCount = reports.sumOf { it.rejectedCanonicalRows.size },
            totalMissingDrawIdCount = reports.sumOf { it.missingDrawIdCount },
            totalDuplicateDrawIdCount = reports.sumOf { it.duplicateDrawIds.size },
            totalInvalidDrawIdCount = reports.sumOf { it.invalidDrawIds.size },
            totalOutOfOrderTransitionCount = reports.sumOf { it.outOfOrderTransitions.size },
            slots = reports
        )
    }
}
