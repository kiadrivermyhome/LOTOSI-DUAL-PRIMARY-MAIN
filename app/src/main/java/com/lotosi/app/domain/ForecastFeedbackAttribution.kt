package com.lotosi.app.domain

/**
 * Read-only reconstruction of why a frozen SHADOW numeric candidate had its
 * pre-draw score and whether it was present in the exact verified result.
 *
 * Values are diagnostic descriptions of the registered model/selector inputs.
 * They are not causal explanations of a random draw and are not training labels
 * until a separately approved training contract consumes them.
 */
enum class FeedbackAttributionOutcome {
    HIT,
    FALSE_POSITIVE,
    MISSED_ACTUAL
}

data class FeedbackAttributionEntry(
    val number: String,
    val outcome: FeedbackAttributionOutcome,
    val predictedTicketCount: Int,
    val modelRank: Int,
    val modelScore: Double,
    val heatScore: Double?,
    val heatBand: String?,
    val historicalFrequency: Double,
    val recent20Frequency: Double,
    val gapDraws: Int
)

data class FeedbackAttributionChannel(
    val channelId: String,
    val hitCount: Int,
    val falsePositiveCount: Int,
    val missedActualCount: Int,
    val entries: List<FeedbackAttributionEntry>
)

data class ForecastFeedbackAttribution(
    val predictorId: String,
    val predictorVersion: String,
    val inputSnapshotId: String,
    val historyFingerprint: String,
    val channels: List<FeedbackAttributionChannel>
)

sealed interface ForecastFeedbackAttributionResult {
    data class READY(val attribution: ForecastFeedbackAttribution) : ForecastFeedbackAttributionResult
    data class UNSUPPORTED(val reason: String) : ForecastFeedbackAttributionResult
    data class REJECTED(val reason: String) : ForecastFeedbackAttributionResult
}

/**
 * Replays only the exact predictor version named by a frozen receipt against
 * its immutable input snapshot. It reuses existing SHADOW engines/selectors,
 * writes no journal, changes no weights and never substitutes current history.
 */
class BuildForecastFeedbackAttributionUseCase(
    private val snapshotStore: DatasetSnapshotStore
) {
    private data class ScoreProfile(
        val number: Int,
        val score: Double,
        val heatScore: Double?,
        val heatBand: String?,
        val historicalFrequency: Double,
        val recent20Frequency: Double,
        val gapDraws: Int
    )

    fun execute(
        forecast: ForecastReceipt,
        evaluation: ForecastEvaluationReceipt,
        actual: CanonicalDrawHistoryRecord
    ): ForecastFeedbackAttributionResult {
        val snapshot = snapshotStore.read(forecast.inputSnapshotId)
            ?: return rejected("The exact frozen input snapshot is not available for feedback attribution.")

        val snapshotError = validateLineage(forecast, evaluation, actual, snapshot)
        if (snapshotError != null) return rejected(snapshotError)

        return when (forecast.predictorId) {
            SixNumberOnlineLogisticShadowEngine.PREDICTOR_ID ->
                buildSixNumber(forecast, snapshot, actual)
            LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_ID ->
                buildLotto(forecast, snapshot, actual)
            else -> ForecastFeedbackAttributionResult.UNSUPPORTED(
                "No source-matched numeric attribution adapter is registered for predictor " +
                    forecast.predictorId + "/" + forecast.predictorVersion + "."
            )
        }
    }

    private fun validateLineage(
        forecast: ForecastReceipt,
        evaluation: ForecastEvaluationReceipt,
        actual: CanonicalDrawHistoryRecord,
        snapshot: DatasetSnapshot
    ): String? {
        DatasetSnapshotCodec.validate(snapshot)?.let {
            return "Stored feedback snapshot failed integrity validation: $it"
        }
        if (snapshot.snapshotId != forecast.inputSnapshotId ||
            snapshot.historyFingerprint != forecast.historyFingerprint ||
            snapshot.productId != forecast.productId ||
            snapshot.cutoffAt != forecast.inputCutoffAt
        ) return "Feedback snapshot ID, fingerprint, product or cutoff differs from the frozen forecast."

        val isLotto = forecast.productId == LotteryProduct.LOTTO_5_35.productId
        if (isLotto) {
            if (!DatasetSnapshotScope.isUnifiedLotto(snapshot.productId, snapshot.drawSlot)) {
                return "LOTTO 5/35 feedback requires the original ALL_SESSIONS snapshot."
            }
        } else if (snapshot.drawSlot != forecast.drawSlot) {
            return "Numeric feedback snapshot slot differs from the frozen target slot."
        }

        if (forecast.forecastCreatedAt.isBefore(snapshot.cutoffAt) ||
            !forecast.forecastCreatedAt.isBefore(forecast.targetDrawAt)
        ) return "Frozen forecast timestamps violate the pre-draw cutoff boundary."

        val inputSequence = DrawIdSequenceAuditor.audit(
            forecast.productId,
            snapshot.draws.map { it.identity.drawId }
        )
        if (!inputSequence.isContiguous) {
            return "Feedback input snapshot is not a continuous natural Draw ID sequence: " + inputSequence.reason
        }
        val latestInputId = snapshot.draws.lastOrNull()?.identity?.drawId
            ?: return "Feedback input snapshot contains no source Draw ID."
        val expectedTargetId = DrawIdSequenceAuditor.nextNaturalDrawId(latestInputId)
        val actualDrawCode = actual.identity.officialDrawCode
            ?: return "Canonical actual does not contain a valid official mã kỳ."
        if (actualDrawCode != expectedTargetId) {
            return "Canonical actual mã kỳ is not the immediate next ID after the frozen input window."
        }
        val frozenTargetCode = forecast.targetDrawId?.let { supplied ->
            DrawIdSequenceAuditor.parseDrawIdInput(supplied)
                ?: return "Frozen forecast target is not a valid official mã kỳ."
        }
        if (frozenTargetCode != null && actualDrawCode != frozenTargetCode) {
            return "Canonical actual mã kỳ differs from the frozen forecast target ID."
        }

        if (snapshot.draws.any { draw ->
                draw.identity.productId != forecast.productId ||
                    !DatasetSnapshotScope.acceptsDrawSlot(
                        snapshot.productId, snapshot.drawSlot, draw.identity.drawSlot
                    ) ||
                    DrawIdSequenceAuditor.compareNaturalDrawIds(draw.identity.drawId, actual.identity.drawId) >= 0
            }
        ) return "Feedback snapshot contains an out-of-scope draw or a Draw ID at/after the target."

        if (evaluation.forecastRunId != forecast.forecastRunId ||
            evaluation.forecastReceiptSha256 != forecast.receiptSha256 ||
            !evaluation.actualIdentity.identifiesSameScheduledDraw(actual.identity) ||
            evaluation.actualPayload != actual.payload ||
            evaluation.actualEvidenceSha256BySource != actual.evidenceSha256BySource ||
            actual.identity.productId != forecast.productId ||
            actual.identity.drawSlot != forecast.drawSlot ||
            actual.identity.drawAt != forecast.targetDrawAt ||
            actual.identity.drawAt.atZone(LOTOSITime.zoneId).toLocalDate() != forecast.targetDrawDate ||
            evaluation.evaluatedAt.isBefore(forecast.targetDrawAt)
        ) return "Feedback evaluation and canonical actual do not match the exact frozen forecast target ID."

        if (actual.verificationStatus != VerificationStatus.TRUE.name ||
            CanonicalDrawHistoryIntegrityValidator.validate(
                identity = actual.identity,
                poolId = actual.poolId,
                payload = actual.payload,
                verificationStatus = actual.verificationStatus,
                evidenceSha256BySource = actual.evidenceSha256BySource
            ) != CanonicalDrawHistoryIntegrity.Valid
        ) return "Feedback attribution requires an intact canonical TRUE actual."

        return null
    }

    private fun buildSixNumber(
        forecast: ForecastReceipt,
        snapshot: DatasetSnapshot,
        actual: CanonicalDrawHistoryRecord
    ): ForecastFeedbackAttributionResult {
        if (forecast.predictorVersion != SixNumberOnlineLogisticShadowEngine.PREDICTOR_VERSION ||
            forecast.modelVersion != "g2-online-logistic-v1" ||
            forecast.scorePolicyVersion != SixNumberHotColdWeightedTicketSelector.STRATEGY_VERSION
        ) return ForecastFeedbackAttributionResult.UNSUPPORTED(
            "The frozen six-number receipt does not identify the source-matched online-logistic/heat selector version."
        )

        val scored = when (val result = SixNumberOnlineLogisticShadowEngine.evaluate(snapshot)) {
            is SixNumberOnlineLogisticShadowResult.READY -> result.output
            is SixNumberOnlineLogisticShadowResult.REJECTED -> return rejected(
                "Exact six-number scorer replay was rejected: " + result.reason
            )
        }
        if (scored.inputSnapshotId != forecast.inputSnapshotId ||
            scored.historyFingerprint != forecast.historyFingerprint ||
            scored.inputCutoffAt != forecast.inputCutoffAt ||
            scored.productId != forecast.productId ||
            scored.drawSlot != forecast.drawSlot
        ) return rejected("Replayed six-number scorer output has different snapshot lineage.")

        val selection = when (val result = SixNumberHotColdWeightedTicketSelector.select(
            snapshot,
            scored,
            SixNumberWeightedTicketRequest(ticketCount = 1, randomSeed = 0L)
        )) {
            is SixNumberWeightedTicketResult.READY -> result.selection
            is SixNumberWeightedTicketResult.REJECTED -> return rejected(
                "Six-number profile replay was rejected: " + result.reason
            )
        }
        if (selection.inputSnapshotId != forecast.inputSnapshotId ||
            selection.historyFingerprint != forecast.historyFingerprint ||
            selection.productId != forecast.productId ||
            selection.drawSlot != forecast.drawSlot
        ) return rejected("Replayed six-number selector has different snapshot lineage.")

        val product = LotteryProduct.entries.singleOrNull { it.productId == forecast.productId }
            ?: return rejected("Six-number feedback product is not registered.")
        val maximum = product.mainNumberMax
            ?: return rejected("Six-number feedback product has no main-number range.")
        val profiles = selection.candidateProfiles.map { row ->
            ScoreProfile(
                number = row.number,
                score = row.modelScore,
                heatScore = row.heatScore,
                heatBand = row.heatBand.name,
                historicalFrequency = row.historicalFrequency,
                recent20Frequency = row.recent20Frequency,
                gapDraws = row.gapDraws
            )
        }
        if (!hasCompleteProfiles(profiles, maximum)) {
            return rejected("Replayed six-number profile does not cover the complete candidate domain.")
        }

        val candidateNumbers = mutableListOf<List<Int>>()
        for (candidate in forecast.candidates) {
            val payload = candidate.payload as? LotteryResultPayload.NumberDraw
                ?: return rejected("Six-number forecast receipt contains a non-numeric ticket.")
            if (payload.productId != forecast.productId ||
                payload.mainNumbers.size != 6 ||
                payload.mainNumbers.distinct().size != 6 ||
                payload.specialNumber != null
            ) return rejected("Six-number forecast ticket violates the frozen 6-main prediction contract.")
            val numbers = payload.mainNumbers.map { token ->
                token.toIntOrNull()?.takeIf { it in 1..maximum }
                    ?: return rejected("Six-number forecast contains an invalid candidate value.")
            }
            val expectedScore = numbers.sumOf { number ->
                profiles.single { it.number == number }.score
            }
            if (!candidate.score.isFinite() || kotlin.math.abs(candidate.score - expectedScore) > 1e-12) {
                return rejected("Frozen six-number ticket score cannot be reconstructed from its exact snapshot.")
            }
            candidateNumbers += numbers
        }

        val actualPayload = actual.payload as? LotteryResultPayload.NumberDraw
            ?: return rejected("Six-number actual payload has the wrong type.")
        if (actualPayload.productId != forecast.productId ||
            LotteryResultPayloadValidator.validate(actualPayload) != PayloadValidation.Valid
        ) return rejected("Six-number canonical actual violates its product contract.")
        val actualNumbers = actualPayload.mainNumbers.map { it.toInt() }

        val channel = buildChannel("MAIN", profiles, candidateNumbers.flatten(), actualNumbers)
            ?: return rejected("Six-number feedback candidates or actual values fall outside the replayed model domain.")
        return ForecastFeedbackAttributionResult.READY(
            ForecastFeedbackAttribution(
                predictorId = forecast.predictorId,
                predictorVersion = forecast.predictorVersion,
                inputSnapshotId = snapshot.snapshotId,
                historyFingerprint = snapshot.historyFingerprint,
                channels = listOf(channel)
            )
        )
    }

    private fun buildLotto(
        forecast: ForecastReceipt,
        snapshot: DatasetSnapshot,
        actual: CanonicalDrawHistoryRecord
    ): ForecastFeedbackAttributionResult {
        if (forecast.productId != LotteryProduct.LOTTO_5_35.productId ||
            forecast.predictorVersion != LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_VERSION ||
            forecast.modelVersion != "lotto-online-logistic-v1" ||
            forecast.scorePolicyVersion != LottoFiveThirtyFiveWeightedTicketSelector.STRATEGY_VERSION
        ) return ForecastFeedbackAttributionResult.UNSUPPORTED(
            "The frozen LOTTO receipt does not identify the registered five-plus-bonus SHADOW version."
        )

        val scored = when (val result = LottoFiveThirtyFiveOnlineLogisticShadowEngine.evaluate(snapshot)) {
            is LottoFiveThirtyFiveOnlineLogisticShadowResult.READY -> result.output
            is LottoFiveThirtyFiveOnlineLogisticShadowResult.REJECTED -> return rejected(
                "Exact LOTTO scorer replay was rejected: " + result.reason
            )
        }
        if (scored.inputSnapshotId != forecast.inputSnapshotId ||
            scored.historyFingerprint != forecast.historyFingerprint ||
            scored.inputCutoffAt != forecast.inputCutoffAt ||
            scored.productId != forecast.productId ||
            scored.trainingInputScope != DatasetSnapshotScope.ALL_SESSIONS
        ) return rejected("Replayed LOTTO scorer output has different ALL_SESSIONS lineage.")

        val selection = when (val result = LottoFiveThirtyFiveWeightedTicketSelector.select(
            snapshot,
            scored,
            LottoFiveThirtyFiveShadowTicketRequest(
                targetDrawSlot = forecast.drawSlot,
                ticketCount = 1,
                randomSeed = 0L
            )
        )) {
            is LottoFiveThirtyFiveShadowTicketResult.READY -> result.selection
            is LottoFiveThirtyFiveShadowTicketResult.REJECTED -> return rejected(
                "LOTTO profile replay was rejected: " + result.reason
            )
        }
        if (selection.inputSnapshotId != forecast.inputSnapshotId ||
            selection.historyFingerprint != forecast.historyFingerprint ||
            selection.targetDrawSlot != forecast.drawSlot ||
            selection.trainingInputScope != DatasetSnapshotScope.ALL_SESSIONS
        ) return rejected("Replayed LOTTO selector has different target or snapshot lineage.")

        val mainProfiles = selection.mainCandidateProfiles.map { row ->
            ScoreProfile(
                number = row.number,
                score = row.modelScore,
                heatScore = row.heatScore,
                heatBand = row.heatBand.name,
                historicalFrequency = row.historicalFrequency,
                recent20Frequency = row.recent20Frequency,
                gapDraws = row.gapDraws
            )
        }
        val bonusProfiles = selection.bonusCandidateProfiles.map { row ->
            ScoreProfile(
                number = row.number,
                score = row.modelScore,
                heatScore = null,
                heatBand = null,
                historicalFrequency = row.historicalFrequency,
                recent20Frequency = row.recent20Frequency,
                gapDraws = row.gapDraws
            )
        }
        if (!hasCompleteProfiles(mainProfiles, 35) || !hasCompleteProfiles(bonusProfiles, 12)) {
            return rejected("Replayed LOTTO profile does not cover MAIN 1..35 and BONUS 1..12.")
        }

        val predictedMain = mutableListOf<Int>()
        val predictedBonus = mutableListOf<Int>()
        for (candidate in forecast.candidates) {
            val payload = candidate.payload as? LotteryResultPayload.NumberDraw
                ?: return rejected("LOTTO forecast receipt contains a non-numeric ticket.")
            if (payload.productId != forecast.productId ||
                payload.mainNumbers.size != 5 ||
                payload.mainNumbers.distinct().size != 5 ||
                payload.specialNumber == null
            ) return rejected("LOTTO forecast ticket violates the frozen 5+Bonus contract.")
            val main = payload.mainNumbers.map { token ->
                token.toIntOrNull()?.takeIf { it in 1..35 }
                    ?: return rejected("LOTTO forecast contains an invalid MAIN value.")
            }
            val bonus = payload.specialNumber.toIntOrNull()?.takeIf { it in 1..12 }
                ?: return rejected("LOTTO forecast contains an invalid BONUS value.")
            val expectedScore = main.sumOf { number -> mainProfiles.single { it.number == number }.score }
            if (!candidate.score.isFinite() || kotlin.math.abs(candidate.score - expectedScore) > 1e-12) {
                return rejected("Frozen LOTTO MAIN ticket score cannot be reconstructed from its exact snapshot.")
            }
            predictedMain += main
            predictedBonus += bonus
        }

        val actualPayload = actual.payload as? LotteryResultPayload.NumberDraw
            ?: return rejected("LOTTO actual payload has the wrong type.")
        if (actualPayload.productId != forecast.productId ||
            LotteryResultPayloadValidator.validate(actualPayload) != PayloadValidation.Valid
        ) return rejected("LOTTO canonical actual violates its 5+Bonus contract.")
        val actualMain = actualPayload.mainNumbers.map { it.toInt() }
        val actualBonus = actualPayload.specialNumber?.toIntOrNull()
            ?: return rejected("LOTTO canonical actual has no valid BONUS value.")

        val mainChannel = buildChannel("MAIN", mainProfiles, predictedMain, actualMain)
            ?: return rejected("LOTTO MAIN feedback values fall outside the replayed model domain.")
        val bonusChannel = buildChannel("BONUS", bonusProfiles, predictedBonus, listOf(actualBonus))
            ?: return rejected("LOTTO BONUS feedback values fall outside the replayed model domain.")

        return ForecastFeedbackAttributionResult.READY(
            ForecastFeedbackAttribution(
                predictorId = forecast.predictorId,
                predictorVersion = forecast.predictorVersion,
                inputSnapshotId = snapshot.snapshotId,
                historyFingerprint = snapshot.historyFingerprint,
                channels = listOf(mainChannel, bonusChannel)
            )
        )
    }

    private fun hasCompleteProfiles(profiles: List<ScoreProfile>, maximum: Int): Boolean =
        profiles.size == maximum &&
            profiles.map { it.number }.toSet() == (1..maximum).toSet() &&
            profiles.all {
                it.score.isFinite() && it.score in 0.0..1.0 &&
                    it.historicalFrequency.isFinite() && it.historicalFrequency in 0.0..1.0 &&
                    it.recent20Frequency.isFinite() && it.recent20Frequency in 0.0..1.0 &&
                    it.gapDraws >= 0 &&
                    (it.heatScore == null || it.heatScore.isFinite() && it.heatScore in 0.0..1.0)
            }

    private fun buildChannel(
        channelId: String,
        profiles: List<ScoreProfile>,
        predictedNumbers: List<Int>,
        actualNumbers: List<Int>
    ): FeedbackAttributionChannel? {
        val byNumber = profiles.associateBy { it.number }
        val predictedCounts = predictedNumbers.groupingBy { it }.eachCount()
        val actualSet = actualNumbers.toSet()
        if (byNumber.size != profiles.size ||
            predictedCounts.keys.any { it !in byNumber } ||
            actualSet.size != actualNumbers.size ||
            actualSet.any { it !in byNumber }
        ) return null

        val ranks = profiles.sortedWith(
            compareByDescending<ScoreProfile> { it.score }.thenBy { it.number }
        ).mapIndexed { index, profile -> profile.number to index + 1 }.toMap()

        val entries = (predictedCounts.keys + actualSet).distinct().map { number ->
            val profile = byNumber.getValue(number)
            val predictedCount = predictedCounts[number] ?: 0
            val isActual = number in actualSet
            val outcome = when {
                predictedCount > 0 && isActual -> FeedbackAttributionOutcome.HIT
                predictedCount > 0 -> FeedbackAttributionOutcome.FALSE_POSITIVE
                else -> FeedbackAttributionOutcome.MISSED_ACTUAL
            }
            FeedbackAttributionEntry(
                number = number.toString(),
                outcome = outcome,
                predictedTicketCount = predictedCount,
                modelRank = ranks.getValue(number),
                modelScore = profile.score,
                heatScore = profile.heatScore,
                heatBand = profile.heatBand,
                historicalFrequency = profile.historicalFrequency,
                recent20Frequency = profile.recent20Frequency,
                gapDraws = profile.gapDraws
            )
        }.sortedWith(
            compareBy<FeedbackAttributionEntry> {
                when (it.outcome) {
                    FeedbackAttributionOutcome.HIT -> 0
                    FeedbackAttributionOutcome.MISSED_ACTUAL -> 1
                    FeedbackAttributionOutcome.FALSE_POSITIVE -> 2
                }
            }.thenBy { it.modelRank }
        )

        return FeedbackAttributionChannel(
            channelId = channelId,
            hitCount = entries.count { it.outcome == FeedbackAttributionOutcome.HIT },
            falsePositiveCount = entries.count { it.outcome == FeedbackAttributionOutcome.FALSE_POSITIVE },
            missedActualCount = entries.count { it.outcome == FeedbackAttributionOutcome.MISSED_ACTUAL },
            entries = entries
        )
    }

    private fun rejected(reason: String) =
        ForecastFeedbackAttributionResult.REJECTED(reason)
}
