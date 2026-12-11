package com.lotosi.app.domain

import java.math.BigInteger
import java.time.Instant
import java.time.temporal.ChronoUnit

data class TrainingHistoryWindowDecision(
    val eligible: Boolean,
    val productId: String,
    val observedDrawCount: Int,
    val requiredDrawCount: Int,
    val sequenceComplete: Boolean,
    val firstDrawId: String?,
    val lastDrawId: String?,
    val missingDrawIdCount: Long,
    val missingDrawIdPreview: List<String>,
    val duplicateDrawIds: List<String>,
    val invalidDrawIds: List<String>,
    val outOfOrderTransitions: List<String>,
    val reason: String
)

data class DrawIdInputWindowSelection(
    val ready: Boolean,
    val reference365DayDrawCount: Int,
    val requiredDrawCount: Int,
    val availableNaturalDrawCount: Int,
    val selectedDraws: List<DatasetSnapshotDraw>,
    val sequence: DrawIdSequenceAudit?,
    val reason: String
)

/**
 * Count the last 365 days only to determine the number of rows required.
 * The input window itself is selected backwards from the largest natural
 * provider Draw ID and must be one continuous increasing numeric sequence.
 */
object TrainingHistoryWindowPolicy {
    /** Largest registered DrawCount feature window plus one target record. */
    fun requiredDrawCount(productId: String): Int {
        val maxLookback = StandardFeatureModelCatalogRegistry.models
            .filter { it.productId == productId }
            .flatMap { it.catalog.definitions }
            .mapNotNull { definition ->
                (definition.lookback as? FeatureLookbackWindow.DrawCount)?.count
            }
            .maxOrNull()
        return (maxLookback ?: 1) + 1
    }

    fun selectInputWindow(
        productId: String,
        draws: List<DatasetSnapshotDraw>,
        asOf: Instant
    ): DrawIdInputWindowSelection {
        val minimumFeatureCount = requiredDrawCount(productId)
        val referenceStart = asOf.minus(365, ChronoUnit.DAYS)
        val invalidReferenceIds = draws.filter { draw ->
            !DrawIdSequenceAuditor.isNaturalDrawId(draw.identity.drawId) &&
                !draw.identity.drawAt.isBefore(referenceStart) &&
                !draw.identity.drawAt.isAfter(asOf)
        }.map { it.identity.drawId }.distinct().sorted()
        if (invalidReferenceIds.isNotEmpty()) {
            return selectionRejected(
                0,
                minimumFeatureCount,
                0,
                emptyList(),
                null,
                "The 365-day reference period contains invalid natural Draw ID(s): " +
                    invalidReferenceIds.take(20).joinToString(", ") + "."
            )
        }

        val referenceIds = draws.asSequence()
            .filter { !it.identity.drawAt.isBefore(referenceStart) && !it.identity.drawAt.isAfter(asOf) }
            .filter { DrawIdSequenceAuditor.isNaturalDrawId(it.identity.drawId) }
            .map { BigInteger(it.identity.drawId) }
            .distinct()
            .toSet()
        val referenceCount = referenceIds.size
        if (referenceCount == 0) {
            return selectionRejected(
                0,
                minimumFeatureCount,
                0,
                emptyList(),
                null,
                "No verified natural Draw ID exists in the trailing 365-day reference period."
            )
        }

        val required = maxOf(minimumFeatureCount, referenceCount)
        val naturalRows = draws.filter { DrawIdSequenceAuditor.isNaturalDrawId(it.identity.drawId) }
        val groupedById = naturalRows.groupBy { BigInteger(it.identity.drawId) }.toSortedMap()
        val latestGroups = groupedById.entries.toList().takeLast(required)
        val selected = latestGroups.flatMap { it.value }.sortedWith { first, second ->
            DrawIdSequenceAuditor.compareNaturalDrawIds(
                first.identity.drawId,
                second.identity.drawId
            ).let { order ->
                if (order != 0) order
                else compareValuesBy(
                    first,
                    second,
                    { it.identity.productId },
                    { it.identity.drawSlot },
                    { it.identity.drawAt }
                )
            }
        }
        val availableCount = groupedById.size
        val sequence = if (selected.isEmpty()) null else DrawIdSequenceAuditor.audit(
            productId,
            selected.map { it.identity.drawId }
        )
        val countReady = availableCount >= required && latestGroups.size == required
        val ready = countReady && sequence?.isContiguous == true
        val reason = when {
            !countReady ->
                "The 365-day reference period contains $referenceCount draw ID(s); " +
                    "$required consecutive natural IDs are required, but only $availableCount " +
                    "distinct natural IDs are available."
            sequence == null -> "No natural Draw ID input window could be selected."
            !sequence.isContiguous ->
                "The latest $required IDs do not form a continuous natural-number sequence: " + sequence.reason
            else ->
                "The 365-day reference period contains $referenceCount draw ID(s). Selected " +
                    required + " consecutive IDs " + sequence.firstDrawId + " → " + sequence.lastDrawId + "."
        }
        return DrawIdInputWindowSelection(
            ready = ready,
            reference365DayDrawCount = referenceCount,
            requiredDrawCount = required,
            availableNaturalDrawCount = availableCount,
            selectedDraws = selected,
            sequence = sequence,
            reason = reason
        )
    }

    fun evaluate(snapshot: DatasetSnapshot): TrainingHistoryWindowDecision {
        val product = LotteryProduct.entries.singleOrNull { it.productId == snapshot.productId }
        if (product == null) {
            return rejected(snapshot, "Training blocked: unknown LOTOSI product.")
        }

        val minimumFeatureCount = requiredDrawCount(product.productId)
        val isLotto = product == LotteryProduct.LOTTO_5_35
        val validScope = if (isLotto) {
            DatasetSnapshotScope.isUnifiedLotto(snapshot.productId, snapshot.drawSlot)
        } else {
            product.drawSlots.any { it.slotId == snapshot.drawSlot }
        }
        if (!validScope) {
            return rejected(
                snapshot,
                "Training blocked: snapshot scope does not match the product training stream.",
                minimumFeatureCount
            )
        }

        val invalidSlots = snapshot.draws
            .map { it.identity.drawSlot }
            .filterNot { slotId -> product.drawSlots.any { it.slotId == slotId } }
            .distinct()
            .sorted()
        if (invalidSlots.isNotEmpty()) {
            return rejected(
                snapshot,
                "\${product.productId} contains unconfigured draw slot(s): \${invalidSlots.joinToString(", ")}.",
                minimumFeatureCount
            )
        }
        if (!isLotto && snapshot.draws.any { it.identity.drawSlot != snapshot.drawSlot }) {
            return rejected(snapshot, "\${product.productId} snapshot contains a draw from another slot.", minimumFeatureCount)
        }

        val snapshotError = DatasetSnapshotCodec.validate(snapshot)
        if (snapshotError != null) {
            return rejected(snapshot, "Training blocked: invalid immutable snapshot: $snapshotError", minimumFeatureCount)
        }

        val sequence = DrawIdSequenceAuditor.audit(
            productId = product.productId,
            chronologicalDrawIds = snapshot.draws.map { it.identity.drawId }
        )
        val required = maxOf(minimumFeatureCount, snapshot.draws.size)
        val countReady = sequence.observedRecordCount >= minimumFeatureCount
        val eligible = validScope && sequence.isContiguous && countReady
        val reason = when {
            !sequence.isContiguous -> "Training blocked: \${sequence.reason}"
            !countReady ->
                "Training blocked: selected input has \${sequence.observedRecordCount} draw(s); " +
                    "at least $minimumFeatureCount natural IDs are required by the largest registered feature window."
            else ->
                "Selected input window passed: \${sequence.reason} " +
                    "Observed \${sequence.observedRecordCount}/$required natural IDs."
        }

        return TrainingHistoryWindowDecision(
            eligible = eligible,
            productId = product.productId,
            observedDrawCount = sequence.observedRecordCount,
            requiredDrawCount = required,
            sequenceComplete = sequence.isContiguous,
            firstDrawId = sequence.firstDrawId,
            lastDrawId = sequence.lastDrawId,
            missingDrawIdCount = sequence.missingDrawIdCount,
            missingDrawIdPreview = sequence.missingDrawIdPreview,
            duplicateDrawIds = sequence.duplicateDrawIds,
            invalidDrawIds = sequence.invalidDrawIds,
            outOfOrderTransitions = sequence.outOfOrderTransitions,
            reason = reason
        )
    }

    private fun selectionRejected(
        referenceCount: Int,
        required: Int,
        available: Int,
        selected: List<DatasetSnapshotDraw>,
        sequence: DrawIdSequenceAudit?,
        reason: String
    ) = DrawIdInputWindowSelection(
        ready = false,
        reference365DayDrawCount = referenceCount,
        requiredDrawCount = required,
        availableNaturalDrawCount = available,
        selectedDraws = selected,
        sequence = sequence,
        reason = reason
    )

    private fun rejected(
        snapshot: DatasetSnapshot,
        reason: String,
        requiredDrawCount: Int = runCatching { requiredDrawCount(snapshot.productId) }.getOrDefault(1)
    ) = TrainingHistoryWindowDecision(
        eligible = false,
        productId = snapshot.productId,
        observedDrawCount = snapshot.draws.size,
        requiredDrawCount = requiredDrawCount,
        sequenceComplete = false,
        firstDrawId = snapshot.draws.firstOrNull()?.identity?.drawId,
        lastDrawId = snapshot.draws.lastOrNull()?.identity?.drawId,
        missingDrawIdCount = 0L,
        missingDrawIdPreview = emptyList(),
        duplicateDrawIds = emptyList(),
        invalidDrawIds = emptyList(),
        outOfOrderTransitions = emptyList(),
        reason = reason
    )
}
