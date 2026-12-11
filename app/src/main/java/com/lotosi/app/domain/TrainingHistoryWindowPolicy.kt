package com.lotosi.app.domain

/**
 * Training history is anchored by the provider natural draw-ID sequence.
 * The minimum count is derived from the largest registered DrawCount window
 * plus one target draw. Dates, weekdays and elapsed time are never thresholds.
 */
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

object TrainingHistoryWindowPolicy {
    /** Largest numeric feature window plus one target record. All values are draw counts. */
    fun requiredDrawCount(productId: String): Int {
        val maxLookback = StandardFeatureModelCatalogRegistry.models
            .filter { it.productId == productId }
            .flatMap { model -> model.catalog.definitions }
            .mapNotNull { definition ->
                (definition.lookback as? FeatureLookbackWindow.DrawCount)?.count
            }
            .maxOrNull()
        // AllAvailablePriorHistory products need at least one source draw and one target.
        return (maxLookback ?: 1) + 1
    }

    fun evaluate(snapshot: DatasetSnapshot): TrainingHistoryWindowDecision {
        val product = LotteryProduct.entries.singleOrNull { it.productId == snapshot.productId }
        if (product == null) {
            return rejected(snapshot, "Training blocked: unknown LOTOSI product.")
        }

        val minimumDrawCount = requiredDrawCount(product.productId)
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
                minimumDrawCount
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
                "${product.productId} contains unconfigured draw slot(s): ${invalidSlots.joinToString(", ")}.",
                minimumDrawCount
            )
        }
        if (!isLotto && snapshot.draws.any { it.identity.drawSlot != snapshot.drawSlot }) {
            return rejected(snapshot, "${product.productId} snapshot contains a draw from another slot.", minimumDrawCount)
        }

        val snapshotError = DatasetSnapshotCodec.validate(snapshot)
        if (snapshotError != null) {
            return rejected(snapshot, "Training blocked: invalid immutable snapshot: $snapshotError", minimumDrawCount)
        }

        val sequence = DrawIdSequenceAuditor.audit(
            productId = product.productId,
            chronologicalDrawIds = snapshot.draws.map { it.identity.drawId }
        )
        val countReady = sequence.observedRecordCount >= minimumDrawCount
        val eligible = validScope && sequence.isContiguous && countReady
        val reason = when {
            !sequence.isContiguous -> "Training blocked: ${sequence.reason}"
            !countReady ->
                "Training blocked: continuous draw-ID sequence has ${sequence.observedRecordCount} draw(s); " +
                    "at least $minimumDrawCount natural IDs are required for the largest registered feature window."
            else ->
                "Draw-ID sequence and draw-count window passed: ${sequence.reason} " +
                    "Observed ${sequence.observedRecordCount}/$minimumDrawCount required draws."
        }

        return TrainingHistoryWindowDecision(
            eligible = eligible,
            productId = product.productId,
            observedDrawCount = sequence.observedRecordCount,
            requiredDrawCount = minimumDrawCount,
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
