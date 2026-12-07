package com.lotosi.app.domain

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant

data class RunStoredP6PairedComparisonRequest(
    val championSelectionId: String,
    val challengerSelectionIds: List<String>,
    val evaluatedAt: Instant,
    val bootstrapIterations: Int = P6OosStatisticalDiagnosticsCalculator.DEFAULT_BOOTSTRAP_ITERATIONS
)

/**
 * Runs only from persisted Forecast/Evaluation receipt pairs.
 * Champion and Challenger roles are explicit user selections; no model is auto-selected.
 */
class RunStoredP6PairedOosComparisonUseCase(
    private val inspectTracks: InspectP6PairedTrackInventoryUseCase,
    private val compareAndPersist: CompareAndPersistP6PairedChampionChallengerUseCase
) {
    fun execute(
        request: RunStoredP6PairedComparisonRequest
    ): P6PairedChampionChallengerPersistenceResult {
        if (request.championSelectionId.isBlank()) return rejected("Champion selection is required.")
        if (request.challengerSelectionIds.isEmpty()) return rejected("Select at least one predeclared Challenger.")
        if (request.challengerSelectionIds.size > 100) return rejected("The predeclared Challenger family cannot exceed 100 tracks.")
        val selectedIds = listOf(request.championSelectionId) + request.challengerSelectionIds
        if (selectedIds.any { !SELECTION_ID.matches(it) }) return rejected("A selected P6 track identity is malformed.")
        if (selectedIds.distinct().size != selectedIds.size) return rejected("Champion/Challenger selection contains a duplicate track.")
        if (request.bootstrapIterations !in 10_000..100_000) return rejected("P6 paired comparison requires 10,000 to 100,000 bootstrap iterations.")

        val inventory = runCatching { inspectTracks.execute() }.getOrElse {
            return rejected("Cannot inspect persisted P6 model tracks: " + (it.message ?: it.javaClass.simpleName))
        }
        if (inventory.invalidForecastEntries.isNotEmpty() || inventory.invalidEvaluationEntries.isNotEmpty()) {
            return rejected("Forecast/Evaluation journal contains corrupt entries; P6 paired comparison fails closed.")
        }
        val duplicateSelections = inventory.trackCandidates.groupBy { it.summary.selectionId }.filterValues { it.size != 1 }
        if (duplicateSelections.isNotEmpty()) return rejected("P6 track inventory contains duplicate selection identities.")
        val bySelectionId = inventory.trackCandidates.associateBy { it.summary.selectionId }
        val selected = selectedIds.map { id ->
            bySelectionId[id] ?: return rejected("Selected Champion/Challenger track is not present in the latest persisted inventory.")
        }
        if (selected.any { !it.summary.hasCompleteEvaluationCoverage }) {
            return rejected("Every selected track must have complete, integrity-verified Evaluation coverage.")
        }
        if (selected.any { it.summary.evaluationVersion.isNullOrBlank() }) {
            return rejected("Every selected track must have one explicit Evaluation version.")
        }
        if (selected.map { it.summary.modelTrackId }.distinct().size != selected.size) {
            return rejected("The same model track cannot occupy more than one Champion/Challenger role.")
        }
        if (selected.map { it.summary.evaluationVersion }.distinct().size != 1) {
            return rejected("Champion and Challenger tracks must use the same Evaluation version.")
        }

        val champion = selected.first()
        if (selected.drop(1).any {
                it.summary.productId != champion.summary.productId ||
                    it.summary.drawSlot != champion.summary.drawSlot ||
                    it.summary.scorePolicyVersion != champion.summary.scorePolicyVersion ||
                    it.summary.ticketBudget != champion.summary.ticketBudget
            }
        ) return rejected("Selected Champion/Challenger tracks must share product, slot, score policy and ticket budget.")
        if (selected.any { it.track.forecasts.isEmpty() || it.track.forecasts.size != it.track.evaluations.size }) {
            return rejected("A selected P6 track has no complete paired Forecast/Evaluation receipt set.")
        }

        val allForecasts = selected.flatMap { it.track.forecasts }
        val oosStartAt = champion.track.forecasts.minOfOrNull { it.targetDrawAt }
            ?: return rejected("Champion track has no OOS targets.")
        val oosEndAt = champion.track.forecasts.maxOf { it.targetDrawAt }
        val trainingFreezeAt = allForecasts.maxOf { it.inputCutoffAt }
        if (!trainingFreezeAt.isBefore(oosStartAt)) {
            return rejected("Selected OOS tracks do not share a pre-OOS training freeze; no future-data comparison is allowed.")
        }
        val evaluationVersion = requireNotNull(selected.first().summary.evaluationVersion)
        val selectionMaterial = selectedIds.sorted().joinToString("\n")
        val seedMaterial = listOf(selectionMaterial, trainingFreezeAt.toString(), oosStartAt.toString(), oosEndAt.toString(), evaluationVersion).joinToString("\n")
        val digest = MessageDigest.getInstance("SHA-256").digest(seedMaterial.toByteArray(Charsets.UTF_8))
        val deterministicSeed = ByteBuffer.wrap(digest, 0, java.lang.Long.BYTES).long

        return compareAndPersist.execute(
            P6PairedOosComparisonRequest(
                champion = champion.track,
                challengers = selected.drop(1).map { it.track },
                trainingFreezeAt = trainingFreezeAt,
                oosStartAt = oosStartAt,
                oosEndAt = oosEndAt,
                evaluatedAt = request.evaluatedAt,
                evaluationVersion = evaluationVersion,
                bootstrapIterations = request.bootstrapIterations,
                deterministicSeed = deterministicSeed
            )
        )
    }

    private fun rejected(reason: String) = P6PairedChampionChallengerPersistenceResult.REJECTED(reason)

    private companion object {
        val SELECTION_ID = Regex("[A-Za-z0-9][A-Za-z0-9._@-]{0,160}")
    }
}
