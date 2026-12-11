package com.lotosi.app.domain

import java.time.Instant
import java.time.ZoneId

data class FeedbackReplayDatasetSample(
    val forecast: ForecastReceipt,
    val evaluation: ForecastEvaluationReceipt,
    val canonicalActual: CanonicalDrawHistoryRecord,
    /** Recomputed read-only explanation from the exact frozen snapshot, when supported. */
    val attribution: ForecastFeedbackAttribution? = null,
    val attributionStatus: String? = null
)

data class G3FeedbackReplayDatasetSample(
    val forecast: ThreeDigitTopTenForecastReceipt,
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
    val samples: List<FeedbackReplayDatasetSample>,
    val g3ForecastReceiptFileCount: Int = 0,
    val validG3ForecastReceiptCount: Int = 0,
    val invalidG3ForecastReceiptCount: Int = 0,
    val eligibleG3SampleCount: Int = 0,
    val g3ForecastWithoutValidEvaluationCount: Int = 0,
    val orphanG3EvaluationCount: Int = 0,
    val attributedNumericSampleCount: Int = 0,
    val unsupportedNumericAttributionCount: Int = 0,
    val rejectedNumericAttributionCount: Int = 0,
    val afterCutoffG3Count: Int = 0,
    val missingG3CanonicalActualCount: Int = 0,
    val unverifiedG3ActualCount: Int = 0,
    val g3LineageMismatchCount: Int = 0,
    val duplicateG3ForecastRunIdCount: Int = 0,
    val duplicateG3EvaluationConflictCount: Int = 0,
    val g3Samples: List<G3FeedbackReplayDatasetSample> = emptyList()
)

/**
 * Read-only projection of the existing immutable numeric and G3 Forecast
 * receipts, the one shared Evaluation journal, and canonical TRUE history.
 * It creates no second journal and never trains.
 *
 * Numeric ticket receipts and typed G3 Top-10 receipts keep separate payload
 * semantics. G3 outcomes remain in the shared ForecastEvaluationStore.
 */
class InspectFeedbackReplayDatasetUseCase(
    private val forecastStore: ForecastReceiptStore,
    private val g3ForecastStore: ThreeDigitTopTenForecastStore,
    private val evaluationStore: ForecastEvaluationStore,
    private val canonicalHistory: CanonicalDrawHistoryReader,
    private val feedbackAttributionBuilder: BuildForecastFeedbackAttributionUseCase? = null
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

        val g3ForecastEntries = g3ForecastStore.readAll()
        val validG3Forecasts = g3ForecastEntries.mapNotNull { entry ->
            (entry as? ThreeDigitTopTenForecastReadResult.Valid)?.receipt
                ?.takeIf { ThreeDigitTopTenForecastReceiptCodec.validate(it) == null }
        }
        val g3ForecastGroups = validG3Forecasts.groupBy { it.forecastRunId }
        val duplicateG3ForecastRunIds = g3ForecastGroups.filterValues { it.size != 1 }.keys
        val uniqueG3Forecasts = g3ForecastGroups
            .filterKeys { it !in duplicateG3ForecastRunIds }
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

        val g3EvaluationGroups = typedG3Evaluations.groupBy { sampleIdentityKey(it) }
        val duplicateG3EvaluationGroups = g3EvaluationGroups.filterValues { it.size != 1 }
        val duplicateG3EvaluationConflictCount =
            duplicateG3EvaluationGroups.values.sumOf { it.size }
        val uniqueG3Evaluations = g3EvaluationGroups
            .filterKeys { it !in duplicateG3EvaluationGroups }
            .values
            .map { it.single() }

        var orphanEvaluationCount = 0
        var afterCutoffCount = 0
        var missingCanonicalActualCount = 0
        var lineageMismatchCount = 0
        val referencedForecastRunIds = genericEvaluations.mapTo(mutableSetOf()) { it.forecastRunId }
        val samples = mutableListOf<FeedbackReplayDatasetSample>()
        var attributedNumericSampleCount = 0
        var unsupportedNumericAttributionCount = 0
        var rejectedNumericAttributionCount = 0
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

            val attributionResult = feedbackAttributionBuilder?.execute(
                forecast = forecast,
                evaluation = evaluation,
                actual = actual
            )
            val attribution = when (attributionResult) {
                is ForecastFeedbackAttributionResult.READY -> {
                    attributedNumericSampleCount++
                    attributionResult.attribution
                }
                is ForecastFeedbackAttributionResult.UNSUPPORTED -> {
                    unsupportedNumericAttributionCount++
                    null
                }
                is ForecastFeedbackAttributionResult.REJECTED -> {
                    rejectedNumericAttributionCount++
                    null
                }
                null -> null
            }
            val attributionStatus = when (attributionResult) {
                is ForecastFeedbackAttributionResult.READY -> "READY"
                is ForecastFeedbackAttributionResult.UNSUPPORTED -> attributionResult.reason
                is ForecastFeedbackAttributionResult.REJECTED -> attributionResult.reason
                null -> null
            }
            samples += FeedbackReplayDatasetSample(
                forecast = forecast,
                evaluation = evaluation,
                canonicalActual = actual,
                attribution = attribution,
                attributionStatus = attributionStatus
            )
        }

        var orphanG3EvaluationCount = 0
        var afterCutoffG3Count = 0
        var missingG3CanonicalActualCount = 0
        var unverifiedG3ActualCount = 0
        var g3LineageMismatchCount = 0
        val referencedG3ForecastRunIds =
            typedG3Evaluations.mapTo(mutableSetOf()) { it.forecastRunId }
        val g3Samples = mutableListOf<G3FeedbackReplayDatasetSample>()

        for (evaluation in uniqueG3Evaluations) {
            val matches = g3ForecastGroups[evaluation.forecastRunId].orEmpty()
            if (matches.isEmpty()) {
                orphanG3EvaluationCount++
                continue
            }
            if (matches.size != 1) {
                // Duplicate typed run IDs are ambiguous; never choose by digest.
                g3LineageMismatchCount++
                continue
            }

            val forecast = matches.single()
            val diagnostics = evaluation.threeDigitTopTenDiagnostics
            val identity = evaluation.actualIdentity
            val expectedPool = LotteryDataPool.forProduct(forecast.productId)
            val targetIdentityMatches = when (forecast.formatVersion) {
                2 -> forecast.targetDrawAt == identity.drawAt &&
                    forecast.targetDrawId == identity.drawId
                3 -> {
                    val key = forecast.targetSessionKey
                    key != null &&
                        key.productId == identity.productId &&
                        key.drawSlot == identity.drawSlot &&
                        key.targetLocalDate == forecast.targetDrawDate &&
                        ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(key, identity.drawAt) == null
                }
                else -> false
            }

            if (forecast.receiptSha256 != evaluation.forecastReceiptSha256 ||
                evaluation.forecastRunId != forecast.forecastRunId ||
                identity.productId != forecast.productId ||
                identity.drawSlot != forecast.drawSlot ||
                identity.drawAt.atZone(zone).toLocalDate() != forecast.targetDrawDate ||
                !targetIdentityMatches ||
                evaluation.actualPayload.productId != forecast.productId ||
                evaluation.actualPayload !is LotteryResultPayload.ThreeDigitDraw ||
                diagnostics == null ||
                diagnostics.scope != forecast.scope ||
                !g3EvaluationMatchesFrozenForecast(forecast, evaluation) ||
                evaluation.evaluatedAt.isBefore(identity.drawAt) ||
                expectedPool == null ||
                forecast.poolId != expectedPool.poolId
            ) {
                g3LineageMismatchCount++
                continue
            }

            val temporalInputs = buildList {
                add(forecast.inputCutoffAt)
                add(forecast.forecastCreatedAt)
                forecast.targetDrawAt?.let { add(it) }
                add(identity.drawAt)
                add(evaluation.evaluatedAt)
            }
            if (temporalInputs.any { !it.isBefore(strictPriorCutoffAt) }) {
                afterCutoffG3Count++
                continue
            }

            val queryRange = when (forecast.formatVersion) {
                2 -> {
                    val targetAt = requireNotNull(forecast.targetDrawAt)
                    targetAt.toEpochMilli() to targetAt.toEpochMilli()
                }
                3 -> {
                    val window = ThreeDigitTargetSessionKeyCodec.window(
                        requireNotNull(forecast.targetSessionKey)
                    )
                    window.windowStartAt.toEpochMilli() to window.windowEndAt.toEpochMilli()
                }
                else -> {
                    g3LineageMismatchCount++
                    continue
                }
            }
            val canonicalMatches = canonicalHistory.readPoolHistory(
                poolId = expectedPool.poolId,
                fromEpochMs = queryRange.first,
                toEpochMs = queryRange.second,
                drawSlot = forecast.drawSlot
            ).filter { actual ->
                actual.poolId == expectedPool.poolId &&
                    actual.identity.productId == forecast.productId &&
                    actual.identity.drawSlot == forecast.drawSlot &&
                    when (forecast.formatVersion) {
                        2 -> actual.identity.drawAt == forecast.targetDrawAt &&
                            actual.identity.drawId == forecast.targetDrawId
                        3 -> actual.identity.drawAt.atZone(zone).toLocalDate() ==
                            forecast.targetDrawDate &&
                            forecast.targetSessionKey?.let {
                                ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(
                                    it, actual.identity.drawAt
                                ) == null
                            } == true
                        else -> false
                    }
            }

            if (canonicalMatches.isEmpty()) {
                missingG3CanonicalActualCount++
                continue
            }
            if (canonicalMatches.size != 1) {
                g3LineageMismatchCount++
                continue
            }

            val actual = canonicalMatches.single()
            if (actual.identity != identity ||
                actual.payload != evaluation.actualPayload ||
                actual.evidenceSha256BySource != evaluation.actualEvidenceSha256BySource
            ) {
                g3LineageMismatchCount++
                continue
            }
            if (actual.verificationStatus != VerificationStatus.TRUE.name) {
                unverifiedG3ActualCount++
                continue
            }
            if (CanonicalDrawHistoryIntegrityValidator.validate(
                    identity = actual.identity,
                    poolId = actual.poolId,
                    payload = actual.payload,
                    verificationStatus = actual.verificationStatus,
                    evidenceSha256BySource = actual.evidenceSha256BySource
                ) != CanonicalDrawHistoryIntegrity.Valid
            ) {
                g3LineageMismatchCount++
                continue
            }

            g3Samples += G3FeedbackReplayDatasetSample(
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
        val orderedG3Samples = g3Samples.sortedWith(
            compareBy<G3FeedbackReplayDatasetSample> { it.evaluation.actualIdentity.drawAt }
                .thenBy { it.forecast.productId }
                .thenBy { it.forecast.drawSlot }
                .thenBy { it.forecast.scope.name }
                .thenBy { it.forecast.forecastRunId }
        )
        val forecastWithoutEvaluationCount =
            (uniqueForecasts.keys - referencedForecastRunIds).size
        val g3ForecastWithoutEvaluationCount =
            (uniqueG3Forecasts.keys - referencedG3ForecastRunIds).size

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
            samples = orderedSamples,
            g3ForecastReceiptFileCount = g3ForecastEntries.size,
            validG3ForecastReceiptCount = validG3Forecasts.size,
            invalidG3ForecastReceiptCount = g3ForecastEntries.size - validG3Forecasts.size,
            eligibleG3SampleCount = orderedG3Samples.size,
            g3ForecastWithoutValidEvaluationCount = g3ForecastWithoutEvaluationCount,
            orphanG3EvaluationCount = orphanG3EvaluationCount,
            afterCutoffG3Count = afterCutoffG3Count,
            missingG3CanonicalActualCount = missingG3CanonicalActualCount,
            unverifiedG3ActualCount = unverifiedG3ActualCount,
            g3LineageMismatchCount = g3LineageMismatchCount,
            duplicateG3ForecastRunIdCount = duplicateG3ForecastRunIds.size,
            duplicateG3EvaluationConflictCount = duplicateG3EvaluationConflictCount,
            attributedNumericSampleCount = attributedNumericSampleCount,
            unsupportedNumericAttributionCount = unsupportedNumericAttributionCount,
            rejectedNumericAttributionCount = rejectedNumericAttributionCount,
            g3Samples = orderedG3Samples
        )
    }


    /**
     * Bind typed outcome explanations back to the exact frozen Top-10 receipt.
     * The nested diagnostics codec checks internal consistency; this extra
     * check prevents a re-hashed Evaluation from substituting a different
     * pre-draw ranking under the same parent receipt ID.
     */
    private fun g3EvaluationMatchesFrozenForecast(
        forecast: ThreeDigitTopTenForecastReceipt,
        evaluation: ForecastEvaluationReceipt
    ): Boolean {
        val diagnostics = evaluation.threeDigitTopTenDiagnostics ?: return false
        if (diagnostics.scope != forecast.scope ||
            diagnostics.methodDetails.size != forecast.methods.size ||
            diagnostics.methodDetails.map { it.methodId } != forecast.methods.map { it.methodId }
        ) return false

        val payload = evaluation.actualPayload as? LotteryResultPayload.ThreeDigitDraw
            ?: return false
        val actualCodes = when (forecast.scope) {
            ThreeDigitTopTenForecastScope.SPECIAL_ONLY ->
                payload.prizeGroups["SPECIAL"].orEmpty()
            ThreeDigitTopTenForecastScope.V32_ALL_PRIZES ->
                payload.prizeGroups.values.flatten()
        }.filter { it.matches(Regex("\\d{3}")) }.distinct().toSet()

        for (index in forecast.methods.indices) {
            val frozenMethod = forecast.methods[index]
            val evaluatedMethod = diagnostics.methodDetails[index]
            if (evaluatedMethod.topTen != frozenMethod.topTen.map { it.code }) return false
            val frozenByCode = frozenMethod.completeRanking.associateBy { it.code }

            if (evaluatedMethod.codeExplanations.any { explanation ->
                    val frozen = frozenByCode[explanation.code]
                    frozen == null ||
                        explanation.preDrawRank != frozen.rank ||
                        explanation.preDrawScore != frozen.score ||
                        explanation.totalOccurrenceCount != frozen.totalOccurrenceCount ||
                        explanation.recent30OccurrenceCount != frozen.recent30OccurrenceCount ||
                        explanation.recent100OccurrenceCount != frozen.recent100OccurrenceCount ||
                        explanation.recent300OccurrenceCount != frozen.recent300OccurrenceCount ||
                        explanation.decayedWeight != frozen.decayedWeight
                }
            ) return false

            if (evaluatedMethod.missedActuals.any { missed ->
                    val frozen = frozenByCode[missed.code]
                    frozen == null ||
                        missed.preDrawRank != frozen.rank ||
                        missed.preDrawScore != frozen.score ||
                        missed.totalOccurrenceCount != frozen.totalOccurrenceCount ||
                        missed.recent30OccurrenceCount != frozen.recent30OccurrenceCount ||
                        missed.recent100OccurrenceCount != frozen.recent100OccurrenceCount ||
                        missed.recent300OccurrenceCount != frozen.recent300OccurrenceCount ||
                        missed.decayedWeight != frozen.decayedWeight
                }
            ) return false
        }

        // Recompute only the existing ablation diagnostic from the frozen
        // ranking and verified actual set; this does not run a predictor.
        val expectedAblations = runCatching {
            ThreeDigitTopTenAblationCalculator.calculate(
                forecast = forecast,
                actualCodes = actualCodes,
                methodDetails = diagnostics.methodDetails
            ).ablations
        }.getOrNull() ?: return false
        return expectedAblations == diagnostics.ablations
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
