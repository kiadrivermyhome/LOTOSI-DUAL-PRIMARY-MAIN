package com.lotosi.app.domain

import java.time.Clock
import java.time.Instant

data class CanonicalHistorySlotCoverage(
    val productId: String,
    val displayName: String,
    /** ALL_SESSIONS for Lotto 5/35; otherwise the product's only slot. */
    val drawSlot: String,
    val canonicalRecordCount: Int,
    val firstDrawId: String?,
    val lastDrawId: String?,
    val missingDrawIdCount: Long,
    val missingDrawIdPreview: List<String>,
    val duplicateDrawIds: List<String>,
    val invalidDrawIds: List<String>,
    val outOfOrderTransitions: List<String>,
    val sequenceComplete: Boolean,
    val sequenceReason: String
)

data class CanonicalHistoryCoverageReport(
    val auditedAt: Instant,
    val totalCanonicalRecordCount: Int,
    val totalMissingDrawIdCount: Long,
    val totalDuplicateDrawIdCount: Int,
    val totalInvalidDrawIdCount: Int,
    val totalOutOfOrderTransitionCount: Int,
    val slots: List<CanonicalHistorySlotCoverage>
)

/**
 * Read-only product-wide draw-ID sequence audit over canonical TRUE history.
 *
 * No expected draw dates are generated. Missing IDs are calculated only as
 * natural-number gaps between provider-issued IDs observed in canonical rows.
 * Lotto DAY_13 and NIGHT_21 rows are combined into one LOTTO_5_35 sequence;
 * their slot identities remain unchanged on each canonical record.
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
        val reports = LotteryProduct.entries.map { product ->
            val pool = LotteryDataPool.forProduct(product.productId)
                ?: error("No canonical pool is configured for ${product.productId}.")
            val read = readCanonicalPoolHistory.execute(
                CanonicalPoolHistoryQuery(
                    poolId = pool.poolId,
                    drawSlot = null
                )
            )
            val records = when (read) {
                is CanonicalPoolHistoryQueryResult.Success -> read.records
                is CanonicalPoolHistoryQueryResult.Rejected ->
                    error("Canonical history read rejected for ${product.productId}: ${read.reason}")
            }.filter { it.identity.productId == product.productId }
                .sortedWith(
                    compareBy<CanonicalDrawHistoryRecord> { it.identity.drawAt }
                        .thenBy { it.identity.drawSlot }
                        .thenBy { it.identity.drawId }
                )

            val audit = DrawIdSequenceAuditor.audit(
                productId = product.productId,
                chronologicalDrawIds = records.map { it.identity.drawId }
            )
            CanonicalHistorySlotCoverage(
                productId = product.productId,
                displayName = product.displayName,
                drawSlot = if (product == LotteryProduct.LOTTO_5_35) {
                    DatasetSnapshotScope.ALL_SESSIONS
                } else {
                    product.drawSlots.single().slotId
                },
                canonicalRecordCount = records.size,
                firstDrawId = audit.firstDrawId,
                lastDrawId = audit.lastDrawId,
                missingDrawIdCount = audit.missingDrawIdCount,
                missingDrawIdPreview = audit.missingDrawIdPreview,
                duplicateDrawIds = audit.duplicateDrawIds,
                invalidDrawIds = audit.invalidDrawIds,
                outOfOrderTransitions = audit.outOfOrderTransitions,
                sequenceComplete = audit.isContiguous,
                sequenceReason = audit.reason
            )
        }

        return CanonicalHistoryCoverageReport(
            auditedAt = auditedAt,
            totalCanonicalRecordCount = reports.sumOf { it.canonicalRecordCount },
            totalMissingDrawIdCount = reports.sumOf { it.missingDrawIdCount },
            totalDuplicateDrawIdCount = reports.sumOf { it.duplicateDrawIds.size },
            totalInvalidDrawIdCount = reports.sumOf { it.invalidDrawIds.size },
            totalOutOfOrderTransitionCount = reports.sumOf { it.outOfOrderTransitions.size },
            slots = reports
        )
    }
}
