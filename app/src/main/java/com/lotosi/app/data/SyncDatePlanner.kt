package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdSequenceAudit
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LotteryProduct
import java.time.Instant
import java.time.ZoneId

/**
 * This plan contains only product-wide provider draw-ID sequence status.
 * Calendar dates and timestamps are deliberately absent from its decision.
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

class SyncDatePlanner(
    @Suppress("UNUSED_PARAMETER")
    drawSyncCheckpoints: DrawSyncCheckpointStore? = null,
    @Suppress("UNUSED_PARAMETER")
    zoneId: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
) {
    /**
     * Audits all stored records for the requested product, including both Lotto
     * sessions when the caller supplies product-wide history. It never creates
     * date targets, expected weekly draws or calendar backfill requests.
     */
    fun plan(
        query: LatestDrawDiscoveryQuery,
        records: List<CanonicalDrawHistoryEntry>,
        @Suppress("UNUSED_PARAMETER") now: Instant
    ): SyncDatePlan {
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId }
            ?: return SyncDatePlan(
                status = "INVALID_PRODUCT",
                reason = "Unknown LOTOSI product."
            )
        if (product.drawSlots.none { it.slotId == query.drawSlot }) {
            return SyncDatePlan(
                status = "INVALID_SLOT",
                reason = "Draw slot is not configured for this product."
            )
        }

        val productRecords = records.asSequence()
            .filter { record ->
                record.identity.productId == product.productId &&
                    product.drawSlots.any { it.slotId == record.identity.drawSlot }
            }
            .sortedWith(
                compareBy<CanonicalDrawHistoryEntry> { it.identity.drawAt }
                    .thenBy { it.identity.drawSlot }
                    .thenBy { it.identity.drawId }
            )
            .toList()
        val audit = DrawIdSequenceAuditor.audit(
            productId = product.productId,
            chronologicalDrawIds = productRecords.map { it.identity.drawId }
        )

        val status = when {
            productRecords.isEmpty() -> "DISCOVER_LATEST_ID"
            audit.isContiguous -> "ID_SEQUENCE_COMPLETE"
            else -> "ID_SEQUENCE_GAP"
        }
        val reason = when {
            productRecords.isEmpty() ->
                "No canonical draw IDs are stored. Query the three approved provider product-index pages and select the largest observed natural draw ID."
            audit.isContiguous ->
                audit.reason
            else ->
                audit.reason + " Missing IDs may be requested only by exact provider-issued draw ID; calendar dates must not be used as backfill targets."
        }
        return SyncDatePlan(
            status = status,
            reason = reason,
            sequenceAudit = audit
        )
    }
}
