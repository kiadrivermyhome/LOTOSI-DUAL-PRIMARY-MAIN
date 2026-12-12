package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdSequenceAudit
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LotteryProduct
import java.math.BigInteger
import java.time.Instant

/**
 * Canonical and source-index sequence audits are deliberately separated.
 * Canonical completion is based only on 2-of-3 verified stored draws.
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
     * Selects the latest 161-ID product window from a 2-of-3 quorum-confirmed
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

        // Freeze the current 161-ID input boundary at the largest known
        // provider/canonical ID. Backfill runs from this ID backwards.
        val newestDrawId: BigInteger = requireNotNull(latestKnownId)
        val required = com.lotosi.app.domain.TrainingHistoryWindowPolicy.INPUT_WINDOW_DRAW_COUNT
        val proposedOldestId = newestDrawId.subtract(BigInteger.valueOf((required - 1).toLong()))
        val oldestRequiredId: BigInteger =
            if (proposedOldestId < BigInteger.ONE) BigInteger.ONE else proposedOldestId
        val expectedIdsLatestFirst = mutableListOf<BigInteger>()
        var currentId: BigInteger = newestDrawId
        while (currentId.compareTo(oldestRequiredId) >= 0) {
            expectedIdsLatestFirst.add(currentId)
            currentId = currentId.subtract(BigInteger.ONE)
        }
        val expectedIdSet = expectedIdsLatestFirst.toSet()

        val windowRecords = canonicalRecords.filter { record ->
            DrawIdSequenceAuditor.isNaturalDrawId(record.identity.drawId) &&
                BigInteger(record.identity.drawId) in expectedIdSet
        }
        val windowAudit = DrawIdSequenceAuditor.audit(
            product.productId,
            windowRecords.map { it.identity.drawId }
        )
        val canonicalWindowIds = windowRecords
            .asSequence()
            .map { BigInteger(it.identity.drawId) }
            .toSet()
        val missingIdsLatestFirst = expectedIdsLatestFirst
            .filter { it !in canonicalWindowIds }
            .map(::formatNaturalId)

        val windowComplete = expectedIdsLatestFirst.size == required &&
            windowRecords.size == required &&
            missingIdsLatestFirst.isEmpty() &&
            windowAudit.isContiguous
        val status = when {
            windowComplete -> "ID_SEQUENCE_COMPLETE"
            expectedIdsLatestFirst.size < required && missingIdsLatestFirst.isEmpty() ->
                "INSUFFICIENT_HISTORY"
            else -> "ID_BACKFILL_REQUIRED"
        }
        val reason = when {
            windowComplete ->
                "The latest 161 consecutive canonical natural Draw IDs are complete: " +
                    (expectedIdsLatestFirst.lastOrNull()?.let(::formatNaturalId) ?: "—") +
                    " → " + (expectedIdsLatestFirst.firstOrNull()?.let(::formatNaturalId) ?: "—") + "."
            expectedIdsLatestFirst.size < required && missingIdsLatestFirst.isEmpty() ->
                "Only ${expectedIdsLatestFirst.size} natural Draw IDs exist from the product's first ID to the latest known ID; 161 verified draws are not yet available."
            else -> buildString {
                append("161-draw product window ends at ")
                append(formatNaturalId(latestKnownId))
                append("; ")
                append(windowRecords.size)
                append(" canonical row(s) are verified and ")
                append(missingIdsLatestFirst.size)
                append(" natural ID(s) remain. Fetch latest-first in batches of at most 20.")
                if (windowAudit.duplicateDrawIds.isNotEmpty()) {
                    append(" Duplicate IDs: ")
                    append(windowAudit.duplicateDrawIds.joinToString(", "))
                    append(".")
                }
                if (windowAudit.missingDrawIdPreview.isNotEmpty()) {
                    append(" Internal gap(s): ")
                    append(windowAudit.missingDrawIdPreview.joinToString(", "))
                    append(".")
                }
            }
        }

        return SyncDatePlan(
            status = status,
            reason = reason,
            sequenceAudit = windowAudit,
            sourceIndexAudit = sourceAudit,
            missingDrawIds = missingIdsLatestFirst,
            requiredWindowDrawCount = required,
            verifiedWindowDrawCount = windowRecords.size,
            windowComplete = windowComplete
        )
    }

    private fun formatNaturalId(value: BigInteger): String =
        value.toString().padStart(5, '0')
}
