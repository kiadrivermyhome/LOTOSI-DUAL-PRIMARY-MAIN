package com.lotosi.app.domain

import java.time.Instant
import java.time.ZoneId

data class FeedbackReplayDatasetSample(
    val forecast: ForecastReceipt,
    val evaluation: ForecastEvaluationReceipt,
    val canonicalActual: CanonicalDrawHistoryRecord
)

data class FeedbackReplayDatasetReport(
    val strictPriorCutoffAt: Instant,
    val forecastReceiptFileCount: Int,
    val validForecastReceiptCount: Int,
    val invalidForecastReceiptCount: Int,
    val evaluationReceiptFileCount: Int,
    val validEvaluationReceiptCount: Int,
    val invalidEvaluationReceiptCount: Int,
    val eligibleSampleCount: Int,
    val forecastWithoutValidEvaluationCount: Int,
    val orphanEvaluationCount: Int,
    val typedG3EvaluationCount: Int,
    val afterCutoffCount: Int,
    val missingCanonicalActualCount: Int,
    val lineageMismatchCount: Int,
    val duplicateForecastRunIdCount: Int,
    val duplicateEvaluationConflictCount: Int,
    val samples: List<FeedbackReplayDatasetSample>
)

/**
 * Read-only projection of the existing immutable Forecast/Evaluation journals
 * and canonical TRUE history. It creates no second journal and never trains.
 *
 * Only generic ForecastReceipt rows are included. G3 typed Top-10 outcomes
 * remain linked to their dedicated forecast store and are counted separately.
 */
class InspectFeedbackReplayDatasetUseCase(
    private val forecastStore: ForecastReceiptStore,
    private val evaluationStore: ForecastEvaluationStore,
    private val canonicalHistory: CanonicalDrawHistoryReader
) {
    fun execute(strictPriorCutoffAt: Instant): FeedbackReplayDatasetReport {
        val forecastEntries = forecastStore.readAll()
        val validForecasts = forecastEntries.mapNotNull { entry ->
            (entry as? ForecastReceiptReadResult.Valid)?.receipt
                ?.takeIf { ForecastReceiptCodec.validate(it) == null }
        }
        val forecastGroups = validForecasts.groupBy { it.forecastRunId }
        val duplicateForecastRunIds = forecastGroups.filterValues { it.size != 1 }.keys
        val uniqueForecasts = forecastGroups
            .filterKeys { it !in duplicateForecastRunIds }
            .mapValues { it.value.single() }

        val evaluationEntries = evaluationStore.readAll()
        val validEvaluations = evaluationEntries.mapNotNull { entry ->
            (entry as? ForecastEvaluationReadResult.Valid)?.receipt
                ?.takeIf { ForecastEvaluationCodec.validate(it) == null }
        }
        val typedG3Evaluations = validEvaluations.filter {
            it.threeDigitTopTenDiagnostics != null
        }
        val genericEvaluations = validEvaluations.filter {
            it.threeDigitTopTenDiagnostics == null
        }

        val evaluationGroups = genericEvaluations.groupBy { sampleIdentityKey(it) }
        val duplicateEvaluationGroups = evaluationGroups.filterValues { it.size != 1 }
        val duplicateEvaluationConflictCount = duplicateEvaluationGroups.values.sumOf { it.size }
        val uniqueEvaluations = evaluationGroups
            .filterKeys { it !in duplicateEvaluationGroups }
            .values
            .map { it.single() }

        var orphanEvaluationCount = 0
        var afterCutoffCount = 0
        var missingCanonicalActualCount = 0
        var lineageMismatchCount = 0
        val referencedForecastRunIds = genericEvaluations.mapTo(mutableSetOf()) { it.forecastRunId }
        val samples = mutableListOf<FeedbackReplayDatasetSample>()
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")

        for (evaluation in uniqueEvaluations) {
            val matches = forecastGroups[evaluation.forecastRunId].orEmpty()
            if (matches.isEmpty()) {
                orphanEvaluationCount++
                continue
            }
            if (matches.size != 1) {
                // Duplicate run IDs are ambiguous even when one digest happens to match.
                lineageMismatchCount++
                continue
            }

            val forecast = matches.single()
            if (forecast.receiptSha256 != evaluation.forecastReceiptSha256 ||
                evaluation.forecastRunId != forecast.forecastRunId ||
                evaluation.actualIdentity.productId != forecast.productId ||
                evaluation.actualIdentity.drawSlot != forecast.drawSlot ||
                evaluation.actualIdentity.drawAt != forecast.targetDrawAt ||
                (forecast.targetDrawId != null &&
                    evaluation.actualIdentity.drawId != forecast.targetDrawId) ||
                evaluation.actualPayload.productId != forecast.productId ||
                evaluation.evaluatedAt.isBefore(forecast.targetDrawAt)
            ) {
                lineageMismatchCount++
                continue
            }

            val temporalInputs = listOf(
                forecast.inputCutoffAt,
                forecast.forecastCreatedAt,
                forecast.targetDrawAt,
                evaluation.actualIdentity.drawAt,
                evaluation.evaluatedAt
            )
            if (temporalInputs.any { !it.isBefore(strictPriorCutoffAt) }) {
                afterCutoffCount++
                continue
            }
            if (evaluation.actualIdentity.drawAt.atZone(zone).toLocalDate() !=
                forecast.targetDrawDate
            ) {
                lineageMismatchCount++
                continue
            }

            val pool = LotteryDataPool.forProduct(forecast.productId)
            if (pool == null) {
                lineageMismatchCount++
                continue
            }
            val targetAtEpochMs = forecast.targetDrawAt.toEpochMilli()
            val actualMatches = canonicalHistory.readPoolHistory(
                poolId = pool.poolId,
                fromEpochMs = targetAtEpochMs,
                toEpochMs = targetAtEpochMs,
                drawSlot = forecast.drawSlot
            ).filter { actual ->
                actual.identity.productId == forecast.productId &&
                    actual.identity.drawSlot == forecast.drawSlot &&
                    actual.identity.drawAt == forecast.targetDrawAt &&
                    (forecast.targetDrawId == null ||
                        actual.identity.drawId == forecast.targetDrawId)
            }

            if (actualMatches.isEmpty()) {
                missingCanonicalActualCount++
                continue
            }
            if (actualMatches.size != 1) {
                lineageMismatchCount++
                continue
            }

            val actual = actualMatches.single()
            if (actual.identity != evaluation.actualIdentity ||
                actual.payload != evaluation.actualPayload ||
                actual.evidenceSha256BySource != evaluation.actualEvidenceSha256BySource ||
                CanonicalDrawHistoryIntegrityValidator.validate(
                    identity = actual.identity,
                    poolId = actual.poolId,
                    payload = actual.payload,
                    verificationStatus = actual.verificationStatus,
                    evidenceSha256BySource = actual.evidenceSha256BySource
                ) != CanonicalDrawHistoryIntegrity.Valid
            ) {
                lineageMismatchCount++
                continue
            }

            samples += FeedbackReplayDatasetSample(
                forecast = forecast,
                evaluation = evaluation,
                canonicalActual = actual
            )
        }

        val orderedSamples = samples.sortedWith(
            compareBy<FeedbackReplayDatasetSample> { it.evaluation.actualIdentity.drawAt }
                .thenBy { it.forecast.productId }
                .thenBy { it.forecast.drawSlot }
                .thenBy { it.forecast.forecastRunId }
        )
        val forecastWithoutEvaluationCount =
            (uniqueForecasts.keys - referencedForecastRunIds).size

        return FeedbackReplayDatasetReport(
            strictPriorCutoffAt = strictPriorCutoffAt,
            forecastReceiptFileCount = forecastEntries.size,
            validForecastReceiptCount = validForecasts.size,
            invalidForecastReceiptCount = forecastEntries.size - validForecasts.size,
            evaluationReceiptFileCount = evaluationEntries.size,
            validEvaluationReceiptCount = validEvaluations.size,
            invalidEvaluationReceiptCount = evaluationEntries.size - validEvaluations.size,
            eligibleSampleCount = orderedSamples.size,
            forecastWithoutValidEvaluationCount = forecastWithoutEvaluationCount,
            orphanEvaluationCount = orphanEvaluationCount,
            typedG3EvaluationCount = typedG3Evaluations.size,
            afterCutoffCount = afterCutoffCount,
            missingCanonicalActualCount = missingCanonicalActualCount,
            lineageMismatchCount = lineageMismatchCount,
            duplicateForecastRunIdCount = duplicateForecastRunIds.size,
            duplicateEvaluationConflictCount = duplicateEvaluationConflictCount,
            samples = orderedSamples
        )
    }

    private fun sampleIdentityKey(receipt: ForecastEvaluationReceipt): SampleIdentityKey =
        SampleIdentityKey(
            forecastRunId = receipt.forecastRunId,
            productId = receipt.actualIdentity.productId,
            drawId = receipt.actualIdentity.drawId,
            drawAt = receipt.actualIdentity.drawAt,
            drawSlot = receipt.actualIdentity.drawSlot
        )

    private data class SampleIdentityKey(
        val forecastRunId: String,
        val productId: String,
        val drawId: String,
        val drawAt: Instant,
        val drawSlot: String
    )
}
