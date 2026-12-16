package com.lotosi.app.domain

import java.math.BigInteger
import java.time.Instant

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
    /** Number of provider-issued natural Draw IDs selected for the input window; never calendar days. */
    val inputWindowDrawCount: Int,
    val requiredDrawCount: Int,
    val availableNaturalDrawCount: Int,
    val selectedDraws: List<DatasetSnapshotDraw>,
    val sequence: DrawIdSequenceAudit?,
    val reason: String
)

/**
 * All five LOTOSI products use one fixed 161-draw input contract.
 * The largest canonical natural Draw ID is the upper boundary; selection walks
 * backwards numerically and keeps exactly 161 consecutive product-wide IDs.
 * Timestamps remain provenance only and never select or order input draws.
 *
 * LOTTO 5/35 has one shared stream: DAY_13 and NIGHT_21 retain their row-level
 * slot identities while both sessions are included in the same 161-ID window.
 */
object TrainingHistoryWindowPolicy {
    const val INPUT_WINDOW_DRAW_COUNT = 161

    /** Fixed source-data window for every supported product. */
    fun requiredDrawCount(productId: String): Int {
        require(LotteryProduct.entries.any { it.productId == productId }) {
            "Unknown LOTOSI product: " + productId
        }
        return INPUT_WINDOW_DRAW_COUNT
    }

    /**
     * [asOf] is deliberately not used for row selection. Evidence chronology is
     * independently checked against the immutable snapshot cutoff; this method
     * selects only by provider-issued natural Draw IDs.
     */
    @Suppress("UNUSED_PARAMETER")
    fun selectInputWindow(
        productId: String,
        draws: List<DatasetSnapshotDraw>,
        asOf: Instant
    ): DrawIdInputWindowSelection {
        if (LotteryProduct.entries.none { it.productId == productId }) {
            return selectionRejected(
                0, INPUT_WINDOW_DRAW_COUNT, 0, emptyList(), null,
                "Unknown LOTOSI product; no input window can be selected."
            )
        }

        val featureRequiredCount = largestFeatureLookbackPlusTarget(productId)
        if (featureRequiredCount > INPUT_WINDOW_DRAW_COUNT) {
            return selectionRejected(
                INPUT_WINDOW_DRAW_COUNT, INPUT_WINDOW_DRAW_COUNT, 0, emptyList(), null,
                "The registered feature Catalog for " + productId + " requires " +
                    featureRequiredCount + " draws including its target; this exceeds the 161-draw cap."
            )
        }

        val invalidIds = draws.asSequence()
            .filterNot { DrawIdSequenceAuditor.isNaturalDrawId(it.identity.drawId) }
            .map { it.identity.drawId }
            .distinct()
            .sorted()
            .toList()
        if (invalidIds.isNotEmpty()) {
            return selectionRejected(
                INPUT_WINDOW_DRAW_COUNT,
                INPUT_WINDOW_DRAW_COUNT,
                0,
                emptyList(),
                null,
                "Canonical history contains non-natural Draw ID(s): " +
                    invalidIds.take(20).joinToString(", ") + "."
            )
        }

        val groupedByNumericId = draws.groupBy { BigInteger(it.identity.drawId) }.toSortedMap()
        val available = groupedByNumericId.size
        if (available == 0) {
            return selectionRejected(0, INPUT_WINDOW_DRAW_COUNT, 0, emptyList(), null,
                "No verified natural Draw IDs are available for training.")
        }

        // Keep up to 161 newest, consecutive natural IDs. A shorter contiguous
        // suffix is valid; it must not be rejected for lacking data depth.
        val selectedGroups = mutableListOf<List<DatasetSnapshotDraw>>()
        var expected = groupedByNumericId.lastKey()
        while (selectedGroups.size < INPUT_WINDOW_DRAW_COUNT) {
            val group = groupedByNumericId[expected] ?: break
            selectedGroups += group
            expected = expected.subtract(BigInteger.ONE)
        }
        val selected = selectedGroups.asReversed().flatten().sortedWith { first, second ->
            val idOrder = DrawIdSequenceAuditor.compareNaturalDrawIds(
                first.identity.drawId, second.identity.drawId
            )
            if (idOrder != 0) idOrder else compareValuesBy(
                first, second,
                { it.identity.productId }, { it.identity.drawSlot }, { it.identity.drawAt }
            )
        }
        val sequence = DrawIdSequenceAuditor.audit(productId, selected.map { it.identity.drawId })
        val ready = selected.isNotEmpty() && sequence.isContiguous &&
            selected.size <= INPUT_WINDOW_DRAW_COUNT
        val reason = when {
            !ready -> "Latest verified Draw IDs do not form a consecutive sequence: " + sequence.reason
            selected.size < INPUT_WINDOW_DRAW_COUNT ->
                "Selected all ${selected.size} available latest consecutive TRUE Draw IDs; 161 is a preferred cap, not a minimum."
            else -> "Selected the latest 161 consecutive natural Draw IDs."
        }
        return DrawIdInputWindowSelection(
            ready = ready,
            inputWindowDrawCount = selected.size,
            requiredDrawCount = INPUT_WINDOW_DRAW_COUNT,
            availableNaturalDrawCount = available,
            selectedDraws = selected,
            sequence = sequence,
            reason = reason
        )
    }

    fun evaluate(snapshot: DatasetSnapshot): TrainingHistoryWindowDecision {
        val product = LotteryProduct.entries.singleOrNull { it.productId == snapshot.productId }
            ?: return rejected(snapshot, "Training blocked: unknown LOTOSI product.")

        val required = INPUT_WINDOW_DRAW_COUNT
        val featureRequiredCount = largestFeatureLookbackPlusTarget(product.productId)
        if (featureRequiredCount > required) {
            return rejected(
                snapshot,
                "Training blocked: registered feature Catalog requires " + featureRequiredCount +
                    " draws including target; the preferred input cap is 161.",
                required
            )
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
                "Training blocked: snapshot scope does not match the product training stream.",
                required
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
                product.productId + " contains unconfigured draw slot(s): " +
                    invalidSlots.joinToString(", ") + ".",
                required
            )
        }
        if (!isLotto && snapshot.draws.any { it.identity.drawSlot != snapshot.drawSlot }) {
            return rejected(snapshot, product.productId + " snapshot contains a draw from another slot.", required)
        }

        val snapshotError = DatasetSnapshotCodec.validate(snapshot)
        if (snapshotError != null) {
            return rejected(snapshot, "Training blocked: invalid immutable snapshot: " + snapshotError, required)
        }

        val sequence = DrawIdSequenceAuditor.audit(
            productId = product.productId,
            chronologicalDrawIds = snapshot.draws.map { it.identity.drawId }
        )
        val countReady = snapshot.draws.isNotEmpty() &&
            snapshot.draws.size <= INPUT_WINDOW_DRAW_COUNT &&
            sequence.observedRecordCount == snapshot.draws.size
        val eligible = validScope && sequence.isContiguous && countReady
        val reason = when {
            !sequence.isContiguous -> "Training blocked: " + sequence.reason
            !countReady -> "Training blocked: no valid latest consecutive natural Draw IDs are available."
            snapshot.draws.size < INPUT_WINDOW_DRAW_COUNT ->
                "Training input accepted with ${snapshot.draws.size} latest consecutive verified draws; 161 is a preferred cap, not a minimum."
            else -> "Selected the latest 161 consecutive natural Draw IDs " +
                sequence.firstDrawId + " → " + sequence.lastDrawId + "."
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

    /** Current standard Catalogs must fit 160 prior draws plus one target. */
    private fun largestFeatureLookbackPlusTarget(productId: String): Int {
        val maxLookback = StandardFeatureModelCatalogRegistry.models
            .filter { it.productId == productId }
            .flatMap { it.catalog.definitions }
            .mapNotNull { definition ->
                (definition.lookback as? FeatureLookbackWindow.DrawCount)?.count
            }
            .maxOrNull()
        return (maxLookback ?: 1) + 1
    }

    private fun selectionRejected(
        selectedInputDrawCount: Int,
        required: Int,
        available: Int,
        selected: List<DatasetSnapshotDraw>,
        sequence: DrawIdSequenceAudit?,
        reason: String
    ) = DrawIdInputWindowSelection(
        ready = false,
        inputWindowDrawCount = selectedInputDrawCount,
        requiredDrawCount = required,
        availableNaturalDrawCount = available,
        selectedDraws = selected,
        sequence = sequence,
        reason = reason
    )

    private fun rejected(
        snapshot: DatasetSnapshot,
        reason: String,
        requiredDrawCount: Int = INPUT_WINDOW_DRAW_COUNT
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
