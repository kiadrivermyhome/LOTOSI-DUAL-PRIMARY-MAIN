package com.lotosi.app.domain

import java.time.Instant
import java.time.ZoneId

data class P6OosModelTrack(
    val modelTrackId: String,
    val forecasts: List<ForecastReceipt>,
    val evaluations: List<ForecastEvaluationReceipt>
)

data class P6PairedOosComparisonRequest(
    val champion: P6OosModelTrack,
    val challengers: List<P6OosModelTrack>,
    val trainingFreezeAt: Instant,
    val oosStartAt: Instant,
    val oosEndAt: Instant,
    val evaluatedAt: Instant,
    val evaluationVersion: String,
    val bootstrapIterations: Int = P6OosStatisticalDiagnosticsCalculator.DEFAULT_BOOTSTRAP_ITERATIONS,
    val deterministicSeed: Long
)

data class P6PairedDrawScore(
    val targetDrawId: String,
    val targetDrawAt: Instant,
    val inputSnapshotId: String,
    val historyFingerprint: String,
    val championAverageHitsPerTicket: Double,
    val challengerAverageHitsPerTicket: Double,
    /** Positive values favor the Challenger; negative values favor the Champion. */
    val challengerMinusChampionHitsPerTicket: Double,
    val championForecastRunId: String? = null,
    val championForecastReceiptSha256: String? = null,
    val championEvaluationId: String? = null,
    val challengerForecastRunId: String? = null,
    val challengerForecastReceiptSha256: String? = null,
    val challengerEvaluationId: String? = null,
    val actualEvidenceSha256BySource: Map<String, String> = emptyMap()
)

data class P6PairedChallengerResult(
    val challengerTrackId: String,
    val challengerPredictorId: String,
    val challengerPredictorVersion: String,
    val challengerModelVersion: String,
    val drawCount: Int,
    val ticketBudgetPerDraw: Int,
    val championAverageHitsPerTicket: Double,
    val challengerAverageHitsPerTicket: Double,
    val meanHitsDeltaPerTicket: Double,
    val perDrawScores: List<P6PairedDrawScore>,
    val diagnostics: P6OosStatisticalDiagnostics,
    val holmAdjustedPValue: Double?,
    /** Paired per-draw differential interval using Welford sample variance and Student-t critical values. */
    val studentTAudit: P6StudentTMeanInterval? = null
)

data class P6PairedChampionChallengerReport(
    val reportId: String = "",
    val productId: String,
    val drawSlot: String,
    val championTrackId: String,
    val championPredictorId: String,
    val championPredictorVersion: String,
    val championModelVersion: String,
    val scorePolicyVersion: String,
    val trainingFreezeAt: Instant,
    val oosStartAt: Instant,
    val oosEndAt: Instant,
    val evaluationVersion: String,
    val challengerCount: Int,
    val familyWiseTestCount: Int,
    val results: List<P6PairedChallengerResult>,
    val certificationStatus: String,
    val evaluatedAt: Instant? = null,
    val deterministicSeed: Long? = null,
    internal val formatVersion: Int = 2
)

sealed interface P6PairedChampionChallengerResult {
    data class COMPLETED(
        val report: P6PairedChampionChallengerReport
    ) : P6PairedChampionChallengerResult

    data class REJECTED(val reason: String) : P6PairedChampionChallengerResult
}

/**
 * Paired, same-target Champion/Challenger comparison.
 *
 * Every model is evaluated against the same exact canonical actual draws,
 * with equal ticket budget, same product/slot, same pre-draw snapshot/cutoff,
 * and the same evaluation version. The statistical family is the complete
 * predeclared challenger list supplied in one request.
 *
 * The report is diagnostic only: this class does not persist a Champion,
 * change model weights, start training, or authorize promotion.
 */
class P6PairedChampionChallengerComparisonUseCase {
    fun execute(
        request: P6PairedOosComparisonRequest
    ): P6PairedChampionChallengerResult {
        if (request.challengers.isEmpty()) {
            return rejected("Paired comparison requires at least one predeclared Challenger.")
        }
        if (request.challengers.map { it.modelTrackId }.distinct().size !=
            request.challengers.size
        ) return rejected("Challenger family contains duplicate model track IDs.")
        if (request.champion.modelTrackId in request.challengers.map { it.modelTrackId }) {
            return rejected("Champion cannot also appear as a Challenger.")
        }
        if (!TRACK_ID.matches(request.champion.modelTrackId) ||
            request.challengers.any { !TRACK_ID.matches(it.modelTrackId) }
        ) return rejected("Model track ID is malformed.")
        if (!request.trainingFreezeAt.isBefore(request.oosStartAt) ||
            request.oosStartAt.isAfter(request.oosEndAt) ||
            request.evaluatedAt.isBefore(request.oosEndAt)
        ) return rejected("Paired OOS chronology is invalid.")
        if (!EVALUATION_VERSION.matches(request.evaluationVersion)) {
            return rejected("Paired OOS evaluation version is malformed.")
        }
        if (request.bootstrapIterations !in 10_000..100_000) {
            return rejected("Paired OOS requires 10,000 to 100,000 bootstrap iterations.")
        }

        val champion = when (val validated = validateTrack(request.champion, request)) {
            is TrackValidation.Valid -> validated.track
            is TrackValidation.Invalid -> return rejected(validated.reason)
        }
        val challengers = mutableListOf<ValidatedTrack>()
        for (track in request.challengers) {
            when (val validated = validateTrack(track, request)) {
                is TrackValidation.Valid -> challengers += validated.track
                is TrackValidation.Invalid -> return rejected(validated.reason)
            }
        }

        if (champion.productId != challengers.first().productId ||
            champion.drawSlot != challengers.first().drawSlot ||
            champion.scorePolicyVersion != challengers.first().scorePolicyVersion
        ) return rejected("Champion and Challenger tracks must share product, slot and score policy.")
        if (challengers.any {
                it.productId != champion.productId ||
                    it.drawSlot != champion.drawSlot ||
                    it.scorePolicyVersion != champion.scorePolicyVersion
            }
        ) return rejected("Predeclared Challenger family mixes product, slot or score policy.")

        val championTargets = champion.byTarget.keys
        if (championTargets.isEmpty()) return rejected("Champion OOS track contains no paired targets.")

        for (challenger in challengers) {
            if (challenger.byTarget.keys != championTargets) {
                return rejected("Champion and Challenger do not contain the exact same OOS target set.")
            }
            for (target in championTargets) {
                val left = champion.byTarget.getValue(target)
                val right = challenger.byTarget.getValue(target)
                if (left.forecast.ticketBudget != right.forecast.ticketBudget ||
                    left.evaluation.tickets.size != right.evaluation.tickets.size
                ) return rejected("Paired target ticket budgets differ.")
                if (left.forecast.inputSnapshotId != right.forecast.inputSnapshotId ||
                    left.forecast.historyFingerprint != right.forecast.historyFingerprint ||
                    left.forecast.inputCutoffAt != right.forecast.inputCutoffAt
                ) return rejected("Paired target forecasts do not share the same pre-draw input snapshot/cutoff.")
                if (left.evaluation.actualIdentity != right.evaluation.actualIdentity ||
                    left.evaluation.actualPayload != right.evaluation.actualPayload ||
                    left.evaluation.actualEvidenceSha256BySource !=
                    right.evaluation.actualEvidenceSha256BySource
                ) return rejected("Paired target evaluations do not share the exact same verified actual/evidence.")
                if (left.evaluation.evaluationVersion != right.evaluation.evaluationVersion ||
                    left.evaluation.evaluationVersion != request.evaluationVersion
                ) return rejected("Paired target evaluation versions differ.")
            }
        }

        val results = challengers.map { challenger ->
            val pairedDraws = champion.byTarget.keys.sortedWith(compareBy<P6TargetKey> { it.drawAt }.thenBy { it.drawId }).map { target ->
                val left = champion.byTarget.getValue(target)
                val right = challenger.byTarget.getValue(target)
                val championAverage = left.evaluation.tickets.map {
                    requireNotNull(it.mainHitCount).toDouble()
                }.average()
                val challengerAverage = right.evaluation.tickets.map {
                    requireNotNull(it.mainHitCount).toDouble()
                }.average()
                P6PairedDrawScore(
                    targetDrawId = target.drawId,
                    targetDrawAt = target.drawAt,
                    inputSnapshotId = left.forecast.inputSnapshotId,
                    historyFingerprint = left.forecast.historyFingerprint,
                    championAverageHitsPerTicket = championAverage,
                    challengerAverageHitsPerTicket = challengerAverage,
                    challengerMinusChampionHitsPerTicket = challengerAverage - championAverage,
                    championForecastRunId = left.forecast.forecastRunId,
                    championForecastReceiptSha256 = left.forecast.receiptSha256,
                    championEvaluationId = left.evaluation.evaluationId,
                    challengerForecastRunId = right.forecast.forecastRunId,
                    challengerForecastReceiptSha256 = right.forecast.receiptSha256,
                    challengerEvaluationId = right.evaluation.evaluationId,
                    actualEvidenceSha256BySource = left.evaluation.actualEvidenceSha256BySource.toSortedMap()
                )
            }
            val deltas = pairedDraws.map { it.challengerMinusChampionHitsPerTicket }
            val diagnostics = P6OosStatisticalDiagnosticsCalculator.calculate(
                perDrawBaselineDeltas = deltas,
                deterministicSeed = request.deterministicSeed xor
                    challenger.trackId.hashCode().toLong(),
                bootstrapIterations = request.bootstrapIterations
            )
            val studentTAudit = P6StudentTStatisticalAudit.meanInterval(deltas)
            P6PairedChallengerResult(
                challengerTrackId = challenger.trackId,
                challengerPredictorId = challenger.predictorId,
                challengerPredictorVersion = challenger.predictorVersion,
                challengerModelVersion = challenger.modelVersion,
                drawCount = pairedDraws.size,
                ticketBudgetPerDraw = champion.ticketBudget,
                championAverageHitsPerTicket = pairedDraws.map {
                    it.championAverageHitsPerTicket
                }.average(),
                challengerAverageHitsPerTicket = pairedDraws.map {
                    it.challengerAverageHitsPerTicket
                }.average(),
                meanHitsDeltaPerTicket = studentTAudit?.mean ?: deltas.average(),
                perDrawScores = pairedDraws,
                diagnostics = diagnostics,
                holmAdjustedPValue = null,
                studentTAudit = studentTAudit
            )
        }

        val pValues = results.mapNotNull { result ->
            result.diagnostics.dieboldMarianoTwoSidedPValue?.let {
                result.challengerTrackId to it
            }
        }.toMap()
        val adjusted = P6OosStatisticalDiagnosticsCalculator
            .holmBonferroniAdjustedPValues(pValues)
        val adjustedResults = results.map { result ->
            result.copy(holmAdjustedPValue = adjusted[result.challengerTrackId])
        }

        return P6PairedChampionChallengerResult.COMPLETED(
            P6PairedChampionChallengerReport(
                productId = champion.productId,
                drawSlot = champion.drawSlot,
                championTrackId = champion.trackId,
                championPredictorId = champion.predictorId,
                championPredictorVersion = champion.predictorVersion,
                championModelVersion = champion.modelVersion,
                scorePolicyVersion = champion.scorePolicyVersion,
                trainingFreezeAt = request.trainingFreezeAt,
                oosStartAt = request.oosStartAt,
                oosEndAt = request.oosEndAt,
                evaluationVersion = request.evaluationVersion,
                challengerCount = request.challengers.size,
                familyWiseTestCount = adjusted.size,
                results = adjustedResults,
                certificationStatus = "DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED",
                evaluatedAt = request.evaluatedAt,
                deterministicSeed = request.deterministicSeed,
                formatVersion = 2
            )
        )
    }

    private sealed interface TrackValidation {
        data class Valid(val track: ValidatedTrack) : TrackValidation
        data class Invalid(val reason: String) : TrackValidation
    }

    private fun validateTrack(
        track: P6OosModelTrack,
        request: P6PairedOosComparisonRequest
    ): TrackValidation {
        if (track.forecasts.isEmpty() || track.evaluations.isEmpty()) {
            return TrackValidation.Invalid("Model track has no forecast/evaluation receipts.")
        }
        if (track.forecasts.size != track.evaluations.size) {
            return TrackValidation.Invalid("Forecast and evaluation receipt counts differ.")
        }
        track.forecasts.forEach { forecast ->
            ForecastReceiptCodec.validate(forecast)?.let {
                return TrackValidation.Invalid("Forecast receipt failed integrity validation: $it")
            }
        }
        val first = track.forecasts.first()
        if (track.forecasts.any { forecast ->
                forecast.productId != first.productId ||
                    forecast.drawSlot != first.drawSlot ||
                    forecast.predictorId != first.predictorId ||
                    forecast.predictorVersion != first.predictorVersion ||
                    forecast.modelVersion != first.modelVersion ||
                    forecast.scorePolicyVersion != first.scorePolicyVersion ||
                    forecast.ticketBudget != first.ticketBudget ||
                    forecast.candidates.size != first.ticketBudget ||
                    forecast.inputCutoffAt.isAfter(request.trainingFreezeAt) ||
                    forecast.targetDrawAt.isBefore(request.oosStartAt) ||
                    forecast.targetDrawAt.isAfter(request.oosEndAt)
            }
        ) {
            return TrackValidation.Invalid("Model track mixes versions/budgets or violates the frozen OOS window/cutoff.")
        }
        if (track.forecasts.map { it.targetDrawAt }.distinct().size != track.forecasts.size) {
            return TrackValidation.Invalid("Model track contains duplicate target draw instants.")
        }
        val declaredDrawIds = track.forecasts.mapNotNull { it.targetDrawId }
        if (declaredDrawIds.distinct().size != declaredDrawIds.size) {
            return TrackValidation.Invalid("Model track reuses a declared target draw ID.")
        }

        val forecastByRunId = track.forecasts.associateBy { it.forecastRunId }
        val evaluationByRunId = track.evaluations.associateBy { it.forecastRunId }
        if (forecastByRunId.size != track.forecasts.size ||
            evaluationByRunId.size != track.evaluations.size ||
            evaluationByRunId.keys != forecastByRunId.keys
        ) {
            return TrackValidation.Invalid("Forecast/evaluation run identities are duplicated or do not match.")
        }

        val byTarget = linkedMapOf<P6TargetKey, ForecastEvaluationPair>()
        for ((runId, forecast) in forecastByRunId) {
            val evaluation = evaluationByRunId.getValue(runId)
            ForecastEvaluationCodec.validate(evaluation)?.let {
                return TrackValidation.Invalid("Evaluation receipt failed integrity validation: $it")
            }
            if (evaluation.forecastReceiptSha256 != forecast.receiptSha256 ||
                evaluation.actualIdentity.productId != forecast.productId ||
                evaluation.actualIdentity.drawSlot != forecast.drawSlot ||
                evaluation.actualIdentity.drawAt != forecast.targetDrawAt ||
                (forecast.targetDrawId != null &&
                    forecast.targetDrawId != evaluation.actualIdentity.drawId) ||
                evaluation.actualIdentity.drawAt.atZone(LOTOSI_ZONE).toLocalDate() !=
                    forecast.targetDrawDate ||
                evaluation.evaluationVersion != request.evaluationVersion ||
                evaluation.evaluatedAt.isBefore(evaluation.actualIdentity.drawAt) ||
                evaluation.evaluatedAt.isAfter(request.evaluatedAt)
            ) {
                return TrackValidation.Invalid("Evaluation receipt does not belong to its exact frozen forecast target.")
            }
            val actualIntegrity = CanonicalDrawHistoryIntegrityValidator.validate(
                identity = evaluation.actualIdentity,
                poolId = LotteryDataPool.forProduct(forecast.productId)?.poolId
                    ?: return TrackValidation.Invalid("No canonical pool is configured for the paired product."),
                payload = evaluation.actualPayload,
                verificationStatus = VerificationStatus.TRUE.name,
                evidenceSha256BySource = evaluation.actualEvidenceSha256BySource
            )
            if (actualIntegrity != CanonicalDrawHistoryIntegrity.Valid) {
                return TrackValidation.Invalid("Paired actual failed canonical identity/source-evidence integrity validation.")
            }
            val actual = evaluation.actualPayload as? LotteryResultPayload.NumberDraw
            if (actual == null || forecast.candidates.any {
                    it.payload !is LotteryResultPayload.NumberDraw
                }
            ) {
                return TrackValidation.Invalid("Paired numeric hit comparison cannot mix three-digit payloads.")
            }
            val predictedPayloads = forecast.candidates.map {
                it.payload as LotteryResultPayload.NumberDraw
            }
            if (predictedPayloads.any { it.mainNumbers.size != actual.mainNumbers.size }) {
                return TrackValidation.Invalid("Paired evaluation requires equal main-number counts per ticket.")
            }
            if (evaluation.tickets.size != forecast.ticketBudget ||
                evaluation.tickets.map { it.rank } != (1..forecast.ticketBudget).toList()
            ) {
                return TrackValidation.Invalid("Evaluation ticket scores do not match the frozen ticket budget/ranks.")
            }
            val actualSet = actual.mainNumbers.toSet()
            for ((candidate, ticket) in predictedPayloads.zip(evaluation.tickets)) {
                val predictedSet = candidate.mainNumbers.toSet()
                val matched = candidate.mainNumbers.filter { it in actualSet }
                val falsePositives = candidate.mainNumbers.filter { it !in actualSet }
                val missed = actual.mainNumbers.filter { it !in predictedSet }
                val expectedSpecial = if (
                    candidate.specialNumber != null && actual.specialNumber != null
                ) candidate.specialNumber == actual.specialNumber else null
                if (ticket.mainHitCount != matched.size ||
                    ticket.mainHitRate == null ||
                    !ticket.mainHitRate.isFinite() ||
                    kotlin.math.abs(ticket.mainHitRate - matched.size.toDouble() / candidate.mainNumbers.size) > 1e-12 ||
                    ticket.exactMainMatch != (matched.size == actual.mainNumbers.size) ||
                    ticket.matchedMainNumbers != matched ||
                    ticket.falsePositiveMainNumbers != falsePositives ||
                    ticket.missedMainNumbers != missed ||
                    ticket.specialMatched != expectedSpecial
                ) {
                    return TrackValidation.Invalid("Evaluation ticket score does not reproduce from its frozen forecast and actual payload.")
                }
            }
            val product = LotteryProduct.entries.single { it.productId == forecast.productId }
            val population = product.mainNumberMax
                ?: return TrackValidation.Invalid("Numeric product has no configured hypergeometric population.")
            val expectedBaseline = HypergeometricBaselineCalculator.calculate(
                populationSize = population,
                predictedNumberCount = predictedPayloads.first().mainNumbers.size,
                actualNumberCount = actual.mainNumbers.size
            )
            if (evaluation.baseline != expectedBaseline) {
                return TrackValidation.Invalid("Evaluation hypergeometric baseline does not reproduce from the product schema.")
            }

            val key = P6TargetKey(
                productId = evaluation.actualIdentity.productId,
                drawSlot = evaluation.actualIdentity.drawSlot,
                drawId = evaluation.actualIdentity.drawId,
                drawAt = evaluation.actualIdentity.drawAt
            )
            if (byTarget.put(key, ForecastEvaluationPair(forecast, evaluation)) != null) {
                return TrackValidation.Invalid("Model track contains duplicate exact target identities.")
            }
        }
        return TrackValidation.Valid(ValidatedTrack(
            trackId = track.modelTrackId,
            productId = first.productId,
            drawSlot = first.drawSlot,
            predictorId = first.predictorId,
            predictorVersion = first.predictorVersion,
            modelVersion = first.modelVersion,
            scorePolicyVersion = first.scorePolicyVersion,
            ticketBudget = first.ticketBudget,
            byTarget = byTarget
        ))
    }

    private data class P6TargetKey(
        val productId: String,
        val drawSlot: String,
        val drawId: String,
        val drawAt: Instant
    )

    private data class ForecastEvaluationPair(
        val forecast: ForecastReceipt,
        val evaluation: ForecastEvaluationReceipt
    )

    private data class ValidatedTrack(
        val trackId: String,
        val productId: String,
        val drawSlot: String,
        val predictorId: String,
        val predictorVersion: String,
        val modelVersion: String,
        val scorePolicyVersion: String,
        val ticketBudget: Int,
        val byTarget: Map<P6TargetKey, ForecastEvaluationPair>
    )

    private fun rejected(reason: String) =
        P6PairedChampionChallengerResult.REJECTED(reason)

    private companion object {
        val TRACK_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
        val EVALUATION_VERSION = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
        val LOTOSI_ZONE = ZoneId.of("Asia/Ho_Chi_Minh")
    }
}
