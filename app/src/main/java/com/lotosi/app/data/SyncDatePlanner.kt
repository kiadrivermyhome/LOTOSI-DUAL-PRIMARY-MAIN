package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdSequenceAudit
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LotteryProduct
import java.math.BigInteger
import java.time.Instant

/**
 * Product-wide natural draw-ID plan. Calendar dates and elapsed time are not
 * inputs to sequence completeness or missing-ID detection.
 */
data class SyncDatePlan(
    val date: java.time.LocalDate? = null,
    val status: String,
    val reason: String,
    val inspectedDate: java.time.LocalDate? = null,
    val sequenceAudit: DrawIdSequenceAudit? = null
) {
    val missingDrawIds: List<String>
        get() = sequenceAudit?.missingDrawIdPreview.orEmpty()
}

class SyncDatePlanner {
    /**
     * Provider index IDs are observation only: repeated IDs across providers
     * are expected, so they are deduplicated against canonical IDs before the
     * natural-number interval is audited. Duplicate canonical records remain
     * duplicated and are still reported as a data-integrity failure.
     */
    fun plan(
        query: LatestDrawDiscoveryQuery,
        records: List<CanonicalDrawHistoryEntry>,
        @Suppress("UNUSED_PARAMETER") now: Instant,
        observedProviderDrawIds: Iterable<String> = emptyList()
    ): SyncDatePlan {
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId }
            ?: return SyncDatePlan(status = "INVALID_PRODUCT", reason = "Unknown LOTOSI product.")
        if (product.drawSlots.none { it.slotId == query.drawSlot } &&
            !(product == LotteryProduct.LOTTO_5_35 &&
                query.drawSlot == com.lotosi.app.domain.DatasetSnapshotScope.ALL_SESSIONS)
        ) {
            return SyncDatePlan(status = "INVALID_SLOT", reason = "Draw slot is not configured for this product.")
        }

        val productRecords = records.filter { record ->
            record.identity.productId == product.productId &&
                product.drawSlots.any { it.slotId == record.identity.drawSlot }
        }
        val canonicalIds = productRecords.map { it.identity.drawId }
        val canonicalNumericIds = canonicalIds.mapNotNull { id ->
            if (DrawIdSequenceAuditor.isNaturalDrawId(id)) BigInteger(id) else null
        }.toSet()
        val newProviderIds = observedProviderDrawIds.filter { id ->
            DrawIdSequenceAuditor.isNaturalDrawId(id) && BigInteger(id) !in canonicalNumericIds
        }
        val combinedIds = (canonicalIds + newProviderIds)
            .filter(DrawIdSequenceAuditor::isNaturalDrawId)
            .sortedWith(DrawIdSequenceAuditor::compareNaturalDrawIds)

        val audit = DrawIdSequenceAuditor.audit(product.productId, combinedIds)
        val hasObservedHistory = combinedIds.isNotEmpty()
        val status = when {
            !hasObservedHistory -> "DISCOVER_LATEST_ID"
            audit.isContiguous -> "ID_SEQUENCE_COMPLETE"
            else -> "ID_SEQUENCE_GAP"
        }
        val reason = when {
            !hasObservedHistory ->
                "No natural draw IDs are stored or observed. Query the three approved provider product-index pages."
            audit.isContiguous ->
                audit.reason
            else ->
                audit.reason + " Missing IDs may be requested only by exact provider-issued draw ID; never by calendar date."
        }
        return SyncDatePlan(
            status = status,
            reason = reason,
            sequenceAudit = audit
        )
    }
}
