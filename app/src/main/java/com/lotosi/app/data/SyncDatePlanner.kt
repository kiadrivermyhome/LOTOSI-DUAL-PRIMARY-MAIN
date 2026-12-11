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
    val missingDrawIds: List<String> = emptyList()
)

class SyncDatePlanner {
    /**
     * Builds exact-ID lookup targets from (a) IDs visible on approved provider
     * index pages that are not yet canonical and (b) missing numeric IDs
     * between canonical records and provider-index observations.
     *
     * Provider index IDs are observations, not verified canonical rows.
     * Repeated IDs across providers are expected and deduplicated. Canonical
     * duplicates remain visible to the canonical audit.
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

        val canonicalRecords = records.filter { record ->
            record.identity.productId == product.productId &&
                product.drawSlots.any { it.slotId == record.identity.drawSlot }
        }.sortedWith { first, second ->
            val firstValid = DrawIdSequenceAuditor.isNaturalDrawId(first.identity.drawId)
            val secondValid = DrawIdSequenceAuditor.isNaturalDrawId(second.identity.drawId)
            when {
                firstValid && secondValid ->
                    DrawIdSequenceAuditor.compareNaturalDrawIds(first.identity.drawId, second.identity.drawId)
                firstValid -> -1
                secondValid -> 1
                else -> first.identity.drawId.compareTo(second.identity.drawId)
            }
        }
        // Do not distinct IDs here: repeated numeric codes are an integrity
        // failure that the canonical sequence audit must expose.
        val canonicalIds = canonicalRecords.map { it.identity.drawId }
        val canonicalAudit = DrawIdSequenceAuditor.audit(product.productId, canonicalIds)

        val observedNumericIds = observedProviderDrawIds
            .filter(DrawIdSequenceAuditor::isNaturalDrawId)
            .map(::BigInteger)
            .distinct()
            .sorted()
        val canonicalNumericIds = canonicalIds.asSequence()
            .filter(DrawIdSequenceAuditor::isNaturalDrawId)
            .map(::BigInteger)
            .toSet()
        val sourceIds = observedNumericIds.map(::formatNaturalId)
        val sourceAudit = if (sourceIds.isEmpty()) null else
            DrawIdSequenceAuditor.audit(product.productId, sourceIds)

        val notYetCanonical = observedNumericIds
            .filter { it !in canonicalNumericIds }
            .map(::formatNaturalId)
        val sourceGaps = sourceAudit?.missingDrawIdPreview.orEmpty()
        val canonicalGaps = canonicalAudit.missingDrawIdPreview
        val targets = (notYetCanonical + sourceGaps + canonicalGaps)
            .distinctBy(::BigInteger)
            .sortedWith(DrawIdSequenceAuditor::compareNaturalDrawIds)

        val canonicalComplete = canonicalRecords.isNotEmpty() &&
            canonicalAudit.isContiguous
        val status = when {
            canonicalComplete && targets.isEmpty() -> "ID_SEQUENCE_COMPLETE"
            canonicalRecords.isEmpty() && observedNumericIds.isEmpty() -> "DISCOVER_LATEST_ID"
            else -> "ID_BACKFILL_REQUIRED"
        }
        val reason = when {
            canonicalComplete && targets.isEmpty() ->
                canonicalAudit.reason
            canonicalRecords.isEmpty() && observedNumericIds.isEmpty() ->
                "No natural draw IDs are stored or observed. Query the three approved provider product-index pages."
            else -> buildString {
                append("Canonical IDs: ")
                append(canonicalAudit.firstDrawId ?: "—")
                append(" → ")
                append(canonicalAudit.lastDrawId ?: "—")
                append("; provider index observed ")
                append(observedNumericIds.size)
                append(" distinct IDs; ")
                append(targets.size)
                append(" exact natural draw ID(s) require 2-of-3 retrieval and canonical admission.")
                if (canonicalAudit.missingDrawIdPreview.isNotEmpty()) {
                    append(" Canonical gap(s): ")
                    append(canonicalAudit.missingDrawIdPreview.joinToString(", "))
                    append(".")
                }
                if (sourceGaps.isNotEmpty()) {
                    append(" Provider-index gap(s): ")
                    append(sourceGaps.joinToString(", "))
                    append(".")
                }
            }
        }

        return SyncDatePlan(
            status = status,
            reason = reason,
            sequenceAudit = canonicalAudit,
            sourceIndexAudit = sourceAudit,
            missingDrawIds = targets
        )
    }

    private fun formatNaturalId(value: BigInteger): String =
        value.toString().padStart(5, '0')
}
