package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdSequenceAudit
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.TrainingHistoryWindowPolicy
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
    /** Latest-first natural IDs that still need canonical 2-of-4 admission. */
    val missingDrawIds: List<String> = emptyList(),
    /** Exact missing-ID count in the latest 161-ID target window, even when IDs cannot yet be backfill targets. */
    val missingDrawIdCount: Int = missingDrawIds.size,
    val requiredWindowDrawCount: Int = 161,
    val verifiedWindowDrawCount: Int = 0,
    val windowComplete: Boolean = false
)

class SyncDatePlanner {
    /**
     * Selects exactly the latest 161 natural Draw IDs from verified Canonical
     * history. The upper boundary is the newest 2-of-4 TRUE draw; unverified
     * provider observations cannot move that boundary.
     *
     * Readiness is measured in natural draw IDs, never calendar days. A short
     * suffix or a gap inside the latest 161-ID window remains pending; it must
     * never be reported as a complete Training/Feature input window.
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
            .mapNotNull(DrawIdSequenceAuditor::parseDrawIdInput)
            .map(::BigInteger)
            .distinct()
            .sorted()
        val sourceIds = observedNumericIds.map(::formatNaturalId)
        val sourceAudit = if (sourceIds.isEmpty()) null else
            DrawIdSequenceAuditor.audit(product.productId, sourceIds)

        val canonicalNumericIds = canonicalIds.mapNotNull(
            DrawIdSequenceAuditor::parseDrawIdInput
        ).map(::BigInteger)
        val quorumNumericId = quorumLatestDrawId
            ?.let(DrawIdSequenceAuditor::parseDrawIdInput)
            ?.let(::BigInteger)
        val latestKnownId = (canonicalNumericIds + listOfNotNull(quorumNumericId)).maxOrNull()
        if (latestKnownId == null) {
            return SyncDatePlan(
                status = "DISCOVER_LATEST_ID",
                reason = "No 2-of-4 quorum-confirmed or canonical TRUE natural Draw ID is available. Product-index discovery observations alone cannot anchor the 161-draw window.",
                sequenceAudit = allCanonicalAudit,
                sourceIndexAudit = sourceAudit
            )
        }

        // A Canonical window is ready only when the latest 161 natural IDs
        // exist as verified TRUE records with no gap. A shorter suffix remains
        // useful for display/continued ingestion, but is not Training-ready.
        val newestDrawId = requireNotNull(latestKnownId)
        val recordsById = canonicalRecords.mapNotNull { record ->
            DrawIdSequenceAuditor.parseDrawIdInput(record.identity.drawId)
                ?.let { BigInteger(it) to record }
        }.groupBy({ it.first }, { it.second }).toSortedMap()
        val selectedRecords = mutableListOf<CanonicalDrawHistoryEntry>()
        var cursor = newestDrawId
        while (selectedRecords.size < TrainingHistoryWindowPolicy.INPUT_WINDOW_DRAW_COUNT) {
            val rowsAtId = recordsById[cursor] ?: break
            selectedRecords += rowsAtId
            cursor = cursor.subtract(BigInteger.ONE)
        }
        val windowRecords = selectedRecords
            .sortedWith { first, second ->
                DrawIdSequenceAuditor.compareNaturalDrawIds(first.identity.drawId, second.identity.drawId)
            }
        val windowAudit = DrawIdSequenceAuditor.audit(product.productId, windowRecords.map { it.identity.drawId })
        val availableCount = windowRecords.size
        val requiredCount = TrainingHistoryWindowPolicy.INPUT_WINDOW_DRAW_COUNT
        val windowComplete = availableCount == requiredCount && windowAudit.isContiguous
        val status = if (windowComplete) "ID_SEQUENCE_READY" else "DISCOVER_LATEST_ID"
        val canonicalIdSet = canonicalNumericIds.toSet()
        val expectedWindowIds = (0 until requiredCount)
            .map { newestDrawId.subtract(BigInteger.valueOf(it.toLong())) }
        val missingDrawIdCount = expectedWindowIds.count { it !in canonicalIdSet }
        val observedNumericIdSet = observedNumericIds.toSet()
        val missingIdsLatestFirst = if (canonicalIdSet.isEmpty()) {
            // A quorum anchor without Canonical rows is not enough to issue
            // date/session-specific backfill requests.
            emptyList()
        } else {
            // Only IDs actually observed in a provider index are actionable
            // exact-ID backfill targets. The separate count still reports every
            // hole in the 161-ID readiness window.
            expectedWindowIds
                .filter { it !in canonicalIdSet && it in observedNumericIdSet }
                .map(::formatNaturalId)
        }
        val reason = when {
            availableCount == 0 ->
                "No latest verified canonical TRUE draw is available yet; continue provider intake."
            !windowComplete ->
                "Training/Feature input is pending: exactly $requiredCount consecutive TRUE natural Draw IDs are required; " +
                    "the latest contiguous verified suffix has $availableCount and " +
                    missingDrawIdCount + " ID(s) are absent. Calendar-day coverage is not used."
            else ->
                "The latest $requiredCount consecutive canonical TRUE natural Draw IDs are ready: " +
                    (windowAudit.firstDrawId ?: "—") + " → " + (windowAudit.lastDrawId ?: "—") + "."
        }
        return SyncDatePlan(
            status = status,
            reason = reason,
            sequenceAudit = windowAudit,
            sourceIndexAudit = sourceAudit,
            missingDrawIds = missingIdsLatestFirst,
            missingDrawIdCount = missingDrawIdCount,
            requiredWindowDrawCount = TrainingHistoryWindowPolicy.INPUT_WINDOW_DRAW_COUNT,
            verifiedWindowDrawCount = windowRecords.size,
            windowComplete = windowComplete
        )
    }

    private fun formatNaturalId(value: BigInteger): String =
        value.toString().padStart(5, '0')
}
