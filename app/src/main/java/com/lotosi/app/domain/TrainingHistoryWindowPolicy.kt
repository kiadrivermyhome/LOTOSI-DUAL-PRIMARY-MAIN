package com.lotosi.app.domain

/**
 * History admission is based exclusively on the provider-issued natural draw
 * IDs. Calendar dates, weekday schedules and elapsed time do not create an
 * expected draw and cannot create a gap. Lotto 5/35 keeps its two session
 * identities on each row, while both sessions share one product-wide ID chain.
 */
data class TrainingHistoryWindowDecision(
    val eligible: Boolean,
    val productId: String,
    val observedDrawCount: Int,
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
    fun evaluate(snapshot: DatasetSnapshot): TrainingHistoryWindowDecision {
        val product = LotteryProduct.entries.singleOrNull { it.productId == snapshot.productId }
        if (product == null) {
            return rejected(snapshot, "Training blocked: unknown LOTOSI product.")
        }

        val isLotto = product == LotteryProduct.LOTTO_5_35
        val validScope = if (isLotto) {
            DatasetSnapshotScope.isUnifiedLotto(snapshot.productId, snapshot.drawSlot)
        } else {
            product.drawSlots.any { it.slotId == snapshot.drawSlot }
        }
        if (!validScope) {
            return rejected(
                snapshot,
                if (isLotto) {
                    "Training blocked: Lotto 5/35 must use one ALL_SESSIONS sequence."
                } else {
                    "Training blocked: snapshot scope does not match the product."
                }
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
                "${product.productId} contains unconfigured draw slot(s): ${invalidSlots.joinToString(", ")}."
            )
        }
        if (!isLotto && snapshot.draws.any { it.identity.drawSlot != snapshot.drawSlot }) {
            return rejected(snapshot, "${product.productId} snapshot contains a draw from another slot.")
        }

        val snapshotError = DatasetSnapshotCodec.validate(snapshot)
        if (snapshotError != null) {
            return rejected(snapshot, "Training blocked: invalid immutable snapshot: $snapshotError")
        }

        val sequence = DrawIdSequenceAuditor.audit(
            productId = product.productId,
            chronologicalDrawIds = snapshot.draws.map { it.identity.drawId }
        )
        return TrainingHistoryWindowDecision(
            eligible = validScope && sequence.isContiguous,
            productId = product.productId,
            observedDrawCount = sequence.observedRecordCount,
            firstDrawId = sequence.firstDrawId,
            lastDrawId = sequence.lastDrawId,
            missingDrawIdCount = sequence.missingDrawIdCount,
            missingDrawIdPreview = sequence.missingDrawIdPreview,
            duplicateDrawIds = sequence.duplicateDrawIds,
            invalidDrawIds = sequence.invalidDrawIds,
            outOfOrderTransitions = sequence.outOfOrderTransitions,
            reason = if (sequence.isContiguous) {
                "Draw-ID sequence passed: ${sequence.reason}"
            } else {
                "Training blocked: ${sequence.reason}"
            }
        )
    }

    private fun rejected(
        snapshot: DatasetSnapshot,
        reason: String
    ) = TrainingHistoryWindowDecision(
        eligible = false,
        productId = snapshot.productId,
        observedDrawCount = snapshot.draws.size,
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
