package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdSequenceAudit
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LotteryProduct
import java.math.BigInteger
import java.time.Instant

/**
 * Canonical and source-index sequence audits are deliberately separated.
 * Canonical completion is based only on 2-of-4 verified stored draws.
 */
data class SyncDatePlan(
    val date: java.time.LocalDate? = null,
    val status: String,
    val reason: String,
    val inspectedDate: java.time.LocalDate? = null,
    val sequenceAudit: DrawIdSequenceAudit? = null,
    val sourceIndexAudit: DrawIdSequenceAudit? = null,
    /** Latest-first natural IDs that still need canonical 2-of-3 admission. */
    val missingDrawIds: List<String> = emptyList(),
    val requiredWindowDrawCount: Int = 161,
    val verifiedWindowDrawCount: Int = 0,
    val windowComplete: Boolean = false
)

class SyncDatePlanner {
    /**
     * Selects the up-to-161-ID product window from a 2-of-3 quorum-confirmed
     * latest ID, or the newest already-verified canonical ID. Unverified
     * provider observations can be audited but cannot move the window anchor.
     *
     * The resulting exact-ID targets are emitted newest-first. The coordinator
     * processes at most 20 per run and recomputes from canonical storage next time.
     */
    fun plan(
        query: LatestDrawDiscoveryQuery,
        records: List<CanonicalDrawHistoryEntry>,
        @Suppress("UNUSED_PARAMETER") now: Instant,
        observedProviderDrawIds: Iterable<String> = emptyList(),
        quorumLatestDrawId: String? = null
    ): SyncDatePlan {
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId }
            ?: return SyncDatePlan(status = "INVALID_PRODUCT", reason = "Unknown LOTOSI product.")
        if (product.drawSlots.none { it.slotId == query.drawSlot } &&
            !(product == LotteryProduct.LOTTO_5_35 &&
                query.drawSlot == com.lotosi.app.domain.DatasetSnapshotScope.ALL_SESSIONS)
        ) {
            return SyncDatePlan(status = "INVALID_SLOT", reason = "Draw slot is not configured for this product.")
        }

        val canonicalRecords = records.filter { record ->
            record.identity.productId == product.productId &&
                product.drawSlots.any { it.slotId == record.identity.drawSlot } &&
                record.verificationStatus == com.lotosi.app.domain.VerificationStatus.TRUE.name
        }
        // Keep duplicates in the audit. A duplicate provider ID cannot be
        // counted twice, even when the session slot differs.
        val canonicalIds = canonicalRecords.map { it.identity.drawId }
        val allCanonicalAudit = DrawIdSequenceAuditor.audit(product.productId, canonicalIds)

        val observedNumericIds = observedProviderDrawIds
            .filter(DrawIdSequenceAuditor::isNaturalDrawId)
            .map(::BigInteger)
            .distinct()
            .sorted()
        val sourceIds = observedNumericIds.map(::formatNaturalId)
        val sourceAudit = if (sourceIds.isEmpty()) null else
            DrawIdSequenceAuditor.audit(product.productId, sourceIds)

        val canonicalNumericIds = canonicalIds.asSequence()
            .filter(DrawIdSequenceAuditor::isNaturalDrawId)
            .map(::BigInteger)
            .toList()
        val quorumNumericId = quorumLatestDrawId
            ?.takeIf(DrawIdSequenceAuditor::isNaturalDrawId)
            ?.let(::BigInteger)
        val latestKnownId = (canonicalNumericIds + listOfNotNull(quorumNumericId)).maxOrNull()
        if (latestKnownId == null) {
            return SyncDatePlan(
                status = "DISCOVER_LATEST_ID",
                reason = "No 2-of-3 quorum-confirmed or canonical TRUE natural Draw ID is available. Product-index discovery observations alone cannot anchor the 161-draw window.",
                sequenceAudit = allCanonicalAudit,
                sourceIndexAudit = sourceAudit
            )
        }

        // Use the latest contiguous TRUE suffix, capped at 161 IDs. A shorter
        // suffix is immediately usable; missing older history never blocks intake.
        val newestDrawId = requireNotNull(latestKnownId)
        val recordsById = canonicalRecords
            .filter { DrawIdSequenceAuditor.isNaturalDrawId(it.identity.drawId) }
            .groupBy { BigInteger(it.identity.drawId) }
            .toSortedMap()
        val selectedRecords = mutableListOf<CanonicalDrawHistoryEntry>()
        var cursor = newestDrawId
        while (selectedRecords.size < TrainingHistoryWindowPolicy.INPUT_WINDOW_DRAW_COUNT) {
            val rowsAtId = recordsById[cursor] ?: break
            selectedRecords += rowsAtId
            cursor = cursor.subtract(BigInteger.ONE)
        }
        val selectedIds = selectedRecords.map { it.identity.drawId }
        val windowAudit = DrawIdSequenceAuditor.audit(product.productId, selectedIds)
        val windowRecords = selectedRecords
            .sortedWith { first, second ->
                DrawIdSequenceAuditor.compareNaturalDrawIds(first.identity.drawId, second.identity.drawId)
            }
        val availableCount = windowRecords.size
        val windowComplete = availableCount > 0 && windowAudit.isContiguous
        val status = if (windowComplete) "ID_SEQUENCE_READY" else "DISCOVER_LATEST_ID"
        val reason = when {
            availableCount == 0 ->
                "No latest verified canonical TRUE draw is available yet; continue provider intake."
            availableCount < TrainingHistoryWindowPolicy.INPUT_WINDOW_DRAW_COUNT ->
                "Using the latest $availableCount contiguous TRUE natural Draw IDs. 161 is the preferred maximum, not a minimum gate."
            else ->
                "The latest 161 contiguous canonical natural Draw IDs are ready: " +
                    (windowAudit.firstDrawId ?: "—") + " → " + (windowAudit.lastDrawId ?: "—") + "."
        }
        val diagnostics = allCanonicalAudit.copy(
            observedRecordCount = windowAudit.observedRecordCount,
            firstDrawId = windowAudit.firstDrawId,
            lastDrawId = windowAudit.lastDrawId,
            missingDrawIdCount = windowAudit.missingDrawIdCount,
            missingDrawIdPreview = windowAudit.missingDrawIdPreview,
            duplicateDrawIds = windowAudit.duplicateDrawIds,
            invalidDrawIds = windowAudit.invalidDrawIds,
            outOfOrderTransitions = windowAudit.outOfOrderTransitions,
            isContiguous = windowAudit.isContiguous,
            reason = windowAudit.reason
        )
        val missingIdsLatestFirst = emptyList<String>()

        return SyncDatePlan(
            status = status,
            reason = reason,
            sequenceAudit = windowAudit,
            sourceIndexAudit = sourceAudit,
            missingDrawIds = missingIdsLatestFirst,
            requiredWindowDrawCount = TrainingHistoryWindowPolicy.INPUT_WINDOW_DRAW_COUNT,
            verifiedWindowDrawCount = windowRecords.size,
            windowComplete = windowComplete
        )
    }

    private fun formatNaturalId(value: BigInteger): String =
        value.toString().padStart(5, '0')
}
