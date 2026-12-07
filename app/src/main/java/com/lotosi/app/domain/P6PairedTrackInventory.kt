package com.lotosi.app.domain

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId

data class P6PairedTrackJournalIssue(
    val storageKey: String,
    val reason: String
)

data class P6PairedTrackSummary(
    val modelTrackId: String,
    val productId: String,
    val drawSlot: String,
    val predictorId: String,
    val predictorVersion: String,
    val modelVersion: String,
    val scorePolicyVersion: String,
    val ticketBudget: Int,
    val evaluationVersion: String?,
    val forecastCount: Int,
    val matchedEvaluationCount: Int,
    val missingEvaluationCount: Int,
    val invalidEvaluationCount: Int,
    val duplicateTargetCount: Int,
    val firstTargetAt: Instant?,
    val lastTargetAt: Instant?,
    val latestInputCutoffAt: Instant?,
    val hasCompleteEvaluationCoverage: Boolean
) {
    /** Evaluation version is part of a selectable OOS track; the base model track identity remains stable. */
    val selectionId: String
        get() = modelTrackId + "@" + (evaluationVersion ?: "PENDING")
}

data class P6PairedTrackCandidate(
    val summary: P6PairedTrackSummary,
    val track: P6OosModelTrack
)

data class P6PairedTrackInventory(
    val forecastFileCount: Int,
    val validNumericForecastCount: Int,
    val invalidForecastEntries: List<P6PairedTrackJournalIssue>,
    val evaluationJournalEntryCount: Int,
    val validEvaluationReceiptCount: Int,
    val invalidEvaluationEntries: List<P6PairedTrackJournalIssue>,
    val tracks: List<P6PairedTrackSummary>,
    /** Exact persisted pairs supplied to the explicit comparison action. */
    val trackCandidates: List<P6PairedTrackCandidate> = emptyList()
)

/**
 * Read-only inventory of genuinely persisted numeric forecast/evaluation tracks.
 * It never chooses Champion/Challenger or writes, scores, trains, or promotes.
 */
class InspectP6PairedTrackInventoryUseCase(
    private val forecastStore: ForecastReceiptStore,
    private val evaluationStore: ForecastEvaluationStore
) {
    fun execute(): P6PairedTrackInventory {
        val forecastEntries = forecastStore.readAll()
        val evaluationEntries = evaluationStore.readAll()

        val invalidForecasts = forecastEntries
            .filterIsInstance<ForecastReceiptReadResult.Invalid>()
            .map { P6PairedTrackJournalIssue(it.storageKey, it.reason) }
            .sortedBy { it.storageKey }
        val invalidEvaluations = evaluationEntries
            .filterIsInstance<ForecastEvaluationReadResult.Invalid>()
            .map { P6PairedTrackJournalIssue(it.storageKey, it.reason) }
            .sortedBy { it.storageKey }

        val numericProductIds = LotteryProduct.entries
            .filter { it.mainNumberCount != null && it.mainNumberMax != null }
            .map { it.productId }
            .toSet()
        val forecasts = forecastEntries
            .filterIsInstance<ForecastReceiptReadResult.Valid>()
            .map { it.receipt }
            .filter { it.productId in numericProductIds }
        val evaluations = evaluationEntries
            .filterIsInstance<ForecastEvaluationReadResult.Valid>()
            .map { it.receipt }

        val summaries = mutableListOf<P6PairedTrackSummary>()
        val candidates = mutableListOf<P6PairedTrackCandidate>()
        val trackGroups = forecasts.groupBy { TrackKey.from(it) }

        for ((key, trackForecasts) in trackGroups) {
            val runIds = trackForecasts.map { it.forecastRunId }.toSet()
            val relatedEvaluations = evaluations.filter { it.forecastRunId in runIds }
            val versions = relatedEvaluations.map { it.evaluationVersion }.distinct().sorted()
            val versionsToInspect: List<String?> =
                if (versions.isEmpty()) listOf(null) else versions.map { it }

            for (version in versionsToInspect) {
                val evaluationsByRun = relatedEvaluations
                    .filter { it.evaluationVersion == version }
                    .groupBy { it.forecastRunId }
                val matchedPairs = mutableListOf<Pair<ForecastReceipt, ForecastEvaluationReceipt>>()
                var missingCount = 0
                var invalidCount = 0

                for (forecast in trackForecasts) {
                    val matches = evaluationsByRun[forecast.forecastRunId].orEmpty()
                    when {
                        matches.isEmpty() -> missingCount++
                        matches.size != 1 -> invalidCount++
                        else -> {
                            val evaluation = matches.single()
                            if (validatePair(forecast, evaluation) == null) {
                                matchedPairs += forecast to evaluation
                            } else {
                                invalidCount++
                            }
                        }
                    }
                }

                val duplicateTargets = matchedPairs
                    .groupBy { it.second.actualIdentity.drawId to it.second.actualIdentity.drawAt }
                    .values
                    .count { it.size > 1 }
                val orderedTargets = matchedPairs.map { it.first.targetDrawAt }.sorted()
                val complete = trackForecasts.isNotEmpty() &&
                    matchedPairs.size == trackForecasts.size &&
                    missingCount == 0 &&
                    invalidCount == 0 &&
                    duplicateTargets == 0

                val summary = P6PairedTrackSummary(
                    modelTrackId = key.modelTrackId,
                    productId = key.productId,
                    drawSlot = key.drawSlot,
                    predictorId = key.predictorId,
                    predictorVersion = key.predictorVersion,
                    modelVersion = key.modelVersion,
                    scorePolicyVersion = key.scorePolicyVersion,
                    ticketBudget = key.ticketBudget,
                    evaluationVersion = version,
                    forecastCount = trackForecasts.size,
                    matchedEvaluationCount = matchedPairs.size,
                    missingEvaluationCount = missingCount,
                    invalidEvaluationCount = invalidCount,
                    duplicateTargetCount = duplicateTargets,
                    firstTargetAt = orderedTargets.firstOrNull(),
                    lastTargetAt = orderedTargets.lastOrNull(),
                    latestInputCutoffAt = trackForecasts.maxOfOrNull { it.inputCutoffAt },
                    hasCompleteEvaluationCoverage = complete
                )
                summaries += summary
                if (version != null && matchedPairs.isNotEmpty()) {
                    val orderedPairs = matchedPairs.sortedWith(
                        compareBy<Pair<ForecastReceipt, ForecastEvaluationReceipt>> { it.first.targetDrawAt }
                            .thenBy { it.second.actualIdentity.drawId }
                    )
                    candidates += P6PairedTrackCandidate(
                        summary = summary,
                        track = P6OosModelTrack(
                            modelTrackId = key.modelTrackId,
                            forecasts = orderedPairs.map { it.first },
                            evaluations = orderedPairs.map { it.second }
                        )
                    )
                }
            }
        }

        return P6PairedTrackInventory(
            forecastFileCount = forecastEntries.size,
            validNumericForecastCount = forecasts.size,
            invalidForecastEntries = invalidForecasts,
            evaluationJournalEntryCount = evaluationEntries.size,
            validEvaluationReceiptCount = evaluations.size,
            invalidEvaluationEntries = invalidEvaluations,
            tracks = summaries.sortedWith(
                compareBy<P6PairedTrackSummary> { it.productId }
                    .thenBy { it.drawSlot }
                    .thenBy { it.predictorId }
                    .thenBy { it.predictorVersion }
                    .thenBy { it.modelVersion }
                    .thenBy { it.scorePolicyVersion }
                    .thenBy { it.evaluationVersion.orEmpty() }
            ),
            trackCandidates = candidates.sortedBy { it.summary.selectionId }
        )
    }

    private fun validatePair(
        forecast: ForecastReceipt,
        evaluation: ForecastEvaluationReceipt
    ): String? {
        ForecastReceiptCodec.validate(forecast)?.let {
            return "Forecast receipt integrity failure: $it"
        }
        ForecastEvaluationCodec.validate(evaluation)?.let {
            return "Evaluation receipt integrity failure: $it"
        }
        if (forecast.candidates.size != forecast.ticketBudget ||
            evaluation.tickets.size != forecast.ticketBudget
        ) return "Forecast/evaluation ticket count differs from the frozen ticket budget."
        if (evaluation.forecastRunId != forecast.forecastRunId ||
            evaluation.forecastReceiptSha256 != forecast.receiptSha256 ||
            evaluation.actualIdentity.productId != forecast.productId ||
            evaluation.actualIdentity.drawSlot != forecast.drawSlot ||
            evaluation.actualIdentity.drawAt != forecast.targetDrawAt ||
            (forecast.targetDrawId != null &&
                evaluation.actualIdentity.drawId != forecast.targetDrawId) ||
            evaluation.actualIdentity.drawAt.atZone(LOTOSI_ZONE).toLocalDate() !=
                forecast.targetDrawDate ||
            evaluation.evaluatedAt.isBefore(evaluation.actualIdentity.drawAt) ||
            evaluation.actualPayload.productId != forecast.productId
        ) return "Evaluation receipt does not belong to the exact frozen forecast target."

        val poolId = LotteryDataPool.forProduct(forecast.productId)?.poolId
            ?: return "No canonical pool is configured for this numeric product."
        val integrity = CanonicalDrawHistoryIntegrityValidator.validate(
            identity = evaluation.actualIdentity,
            poolId = poolId,
            payload = evaluation.actualPayload,
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = evaluation.actualEvidenceSha256BySource
        )
        if (integrity != CanonicalDrawHistoryIntegrity.Valid) {
            return "Evaluation actual failed canonical TRUE identity/evidence validation."
        }

        val actual = CanonicalDrawHistoryRecord(
            identity = evaluation.actualIdentity,
            poolId = poolId,
            payload = evaluation.actualPayload,
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = evaluation.actualEvidenceSha256BySource
        )
        return when (
            val reproduced = EvaluateForecastAgainstCanonicalDrawUseCase().execute(
                forecast,
                actual,
                evaluation.evaluationVersion,
                evaluation.evaluatedAt
            )
        ) {
            is ForecastEvaluationResult.REJECTED ->
                "Evaluation cannot be reproduced from its frozen forecast and canonical actual: " +
                    reproduced.reason
            is ForecastEvaluationResult.SCORED ->
                if (reproduced.receipt.evaluationId == evaluation.evaluationId) null
                else "Stored evaluation differs from the independently reproduced exact score."
        }
    }

    private data class TrackKey(
        val modelTrackId: String,
        val productId: String,
        val drawSlot: String,
        val predictorId: String,
        val predictorVersion: String,
        val modelVersion: String,
        val scorePolicyVersion: String,
        val ticketBudget: Int
    ) {
        companion object {
            fun from(receipt: ForecastReceipt): TrackKey {
                val identity = listOf(
                    receipt.productId,
                    receipt.drawSlot,
                    receipt.predictorId,
                    receipt.predictorVersion,
                    receipt.modelVersion,
                    receipt.scorePolicyVersion,
                    receipt.ticketBudget.toString()
                ).joinToString("\n")
                val digest = MessageDigest.getInstance("SHA-256")
                    .digest(identity.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                return TrackKey(
                    modelTrackId = "p6-" + digest.take(24),
                    productId = receipt.productId,
                    drawSlot = receipt.drawSlot,
                    predictorId = receipt.predictorId,
                    predictorVersion = receipt.predictorVersion,
                    modelVersion = receipt.modelVersion,
                    scorePolicyVersion = receipt.scorePolicyVersion,
                    ticketBudget = receipt.ticketBudget
                )
            }
        }
    }

    private companion object {
        val LOTOSI_ZONE: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
    }
}
