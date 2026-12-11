package com.lotosi.app.data

import com.lotosi.app.domain.DatasetSnapshotScope
import com.lotosi.app.domain.DrawIdSequenceAudit
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LotteryProduct
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneId

/**
 * ID-first plan for one product history stream.
 * The legacy class name is retained to avoid breaking existing wiring; it
 * contains no date targets and does not use timestamps to determine the window.
 */
data class SyncDatePlan(
    val date: java.time.LocalDate? = null,
    val status: String,
    val reason: String,
    val inspectedDate: java.time.LocalDate? = null,
    val sequenceAudit: DrawIdSequenceAudit? = null,
    /** Exact provider-issued IDs to request from product index/archive pages. */
    val targetDrawIds: List<String> = emptyList()
) {
    val missingDrawIds: List<String>
        get() = targetDrawIds
}

class SyncDatePlanner(
    @Suppress("UNUSED_PARAMETER")
    drawSyncCheckpoints: DrawSyncCheckpointStore? = null,
    @Suppress("UNUSED_PARAMETER")
    zoneId: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
) {
    /**
     * Audits all stored records for the requested product, including both Lotto
     * sessions. It seeds a relative initial window from IDs actually visible
     * on approved provider index pages. It then repairs only exact natural IDs
     * missing from canonical history. Date/time is not used to generate targets.
     */
    fun plan(
        query: LatestDrawDiscoveryQuery,
        records: List<CanonicalDrawHistoryEntry>,
        @Suppress("UNUSED_PARAMETER") now: Instant,
        providerObservedDrawIds: List<String> = emptyList()
    ): SyncDatePlan {
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId }
            ?: return SyncDatePlan(
                status = "INVALID_PRODUCT",
                reason = "Unknown LOTOSI product."
            )
        val lottoAllSessions = product.productId == LotteryProduct.LOTTO_5_35.productId &&
            query.drawSlot == DatasetSnapshotScope.ALL_SESSIONS
        if (!lottoAllSessions && product.drawSlots.none { it.slotId == query.drawSlot }) {
            return SyncDatePlan(
                status = "INVALID_SLOT",
                reason = "Draw slot is not configured for this product."
            )
        }

        val productRecords = records.asSequence()
            .filter { record ->
                record.identity.productId == product.productId &&
                    product.drawSlots.any { it.slotId == record.identity.drawSlot } &&
                    DrawIdSequenceAuditor.isNaturalDrawId(record.identity.drawId)
            }
            .sortedWith { first, second ->
                DrawIdSequenceAuditor.compareNaturalDrawIds(
                    first.identity.drawId,
                    second.identity.drawId
                )
            }
            .toList()

        val storedIds = productRecords.map { it.identity.drawId }.distinct()
        val audit = DrawIdSequenceAuditor.audit(
            productId = product.productId,
            chronologicalDrawIds = storedIds
        )
        val storedNumericIds = storedIds.mapTo(mutableSetOf()) { BigInteger(it) }
        val visibleIds = providerObservedDrawIds
            .filter(DrawIdSequenceAuditor::isNaturalDrawId)
            .distinctBy { BigInteger(it) }
            .sortedWith(DrawIdSequenceAuditor::compareNaturalDrawIds)

        // IDs published in the source index but not yet present in canonical
        // history seed an initial relative window without a date-range guess.
        val visibleNotStored = visibleIds.filter { BigInteger(it) !in storedNumericIds }
        // Internal sequence gaps are known from canonical history itself.
        val internalGaps = audit.missingDrawIdPreview
        val targets = (visibleNotStored + internalGaps)
            .filter(DrawIdSequenceAuditor::isNaturalDrawId)
            .distinctBy { BigInteger(it) }
            .sortedWith(DrawIdSequenceAuditor::compareNaturalDrawIds)
            .asReversed()

        val status = when {
            productRecords.isEmpty() && targets.isNotEmpty() -> "SEED_FROM_PROVIDER_INDEX_IDS"
            productRecords.isEmpty() -> "DISCOVER_LATEST_ID"
            targets.isNotEmpty() && !audit.isContiguous -> "ID_SEQUENCE_GAP_AND_INDEX_BACKFILL"
            targets.isNotEmpty() -> "INDEX_WINDOW_BACKFILL"
            audit.isContiguous -> "ID_SEQUENCE_COMPLETE"
            else -> "ID_SEQUENCE_GAP"
        }
        val reason = when {
            productRecords.isEmpty() && targets.isNotEmpty() ->
                "Initial history window is derived from natural IDs visible on approved provider indexes; no calendar range is used."
            productRecords.isEmpty() ->
                "No canonical or provider-index draw IDs are available. Training history remains blocked until source IDs are observed."
            targets.isNotEmpty() ->
                "Backfill targets are exact natural draw IDs not yet stored: ${targets.joinToString(", ")}. Dates are used only as source provenance."
            audit.isContiguous ->
                audit.reason
            else ->
                audit.reason + " Missing IDs may be requested only by exact provider-issued draw ID; calendar dates are not backfill targets."
        }

        return SyncDatePlan(
            status = status,
            reason = reason,
            sequenceAudit = audit,
            targetDrawIds = targets
        )
    }
}
