package com.lotosi.app.domain

import java.time.Instant

data class RollingForecastOosEvaluationRequest(
    val forecastReceipts: List<ForecastReceipt>,
    val canonicalActuals: List<CanonicalDrawHistoryRecord>,
    val trainingFreezeAt: Instant,
    val oosStartAt: Instant,
    val oosEndAt: Instant,
    val evaluatedAt: Instant,
    val evaluationVersion: String
)

data class RollingForecastOosSummary(
    val productId: String,
    val drawSlot: String,
    val predictorId: String,
    val predictorVersion: String,
    val modelVersion: String,
    val scorePolicyVersion: String,
    val trainingFreezeAt: Instant,
    val oosStartAt: Instant,
    val oosEndAt: Instant,
    val forecastCount: Int,
    val ticketBudgetPerDraw: Int,
    val evaluatedTicketCount: Int,
    val averageMainHitsPerTicket: Double?,
    val averageBaselineMainHitsPerTicket: Double?,
    val averageMainHitRate: Double?,
    val averageMatchedThreeDigitTokensByPrizeGroup: Map<String, Double>,
    val statisticalDiagnostics: P6OosStatisticalDiagnostics?,
    val certificationStatus: String,
    /** Observed exact-match rate for the independently scored Bonus channel. */
    val averageBonusHitRate: Double? = null,
    /** Uniform one-of-twelve reference for LOTTO 5/35 Bonus candidates. */
    val averageBonusBaselineHitRate: Double? = null
)

sealed interface RollingForecastOosResult {
    data class COMPLETED(
        val summary: RollingForecastOosSummary,
        val evaluations: List<ForecastEvaluationReceipt>
    ) : RollingForecastOosResult

    data class REJECTED(val reason: String) : RollingForecastOosResult
}

/**
 * Walk-forward/OOS batch evaluator for one product/slot/model track.
 * Requires a frozen model, equal ticket budget and exact canonical actual targets.
 * It does not train, change weights, select a Champion or modify draw history.
 */
class RollingForecastOosEvaluationUseCase(
    private val evaluator: EvaluateForecastAgainstCanonicalDrawUseCase,
    private val evaluationStore: ForecastEvaluationStore
) {
    fun execute(request: RollingForecastOosEvaluationRequest): RollingForecastOosResult {
        if (request.forecastReceipts.isEmpty()) return rejected("OOS batch has no frozen forecasts.")
        if (!request.trainingFreezeAt.isBefore(request.oosStartAt) ||
            request.oosStartAt.isAfter(request.oosEndAt)
        ) return rejected("OOS window must begin after the model freeze and end after it begins.")
        if (!request.evaluationVersion.matches(VERSION_PATTERN)) {
            return rejected("OOS evaluation version is malformed.")
        }

        request.forecastReceipts.forEach { receipt ->
            ForecastReceiptCodec.validate(receipt)?.let { return rejected(it) }
        }
        val first = request.forecastReceipts.first()
        // LOTTO_5_35 has one shared ALL_SESSIONS model stream. Its immutable
        // forecast receipts still retain DAY_13/NIGHT_21 target identities,
        // so a single OOS batch may contain both configured target slots.
        val sharedLottoStream = first.productId == LotteryProduct.LOTTO_5_35.productId
        val lottoTargetSlots = LotteryProduct.LOTTO_5_35.drawSlots.map { it.slotId }.toSet()
        val targetSlotsConsistent = request.forecastReceipts.all { receipt ->
            if (sharedLottoStream) receipt.drawSlot in lottoTargetSlots
            else receipt.drawSlot == first.drawSlot
        }
        if (request.forecastReceipts.any { receipt ->
                receipt.productId != first.productId ||
                    receipt.predictorId != first.predictorId ||
                    receipt.predictorVersion != first.predictorVersion ||
                    receipt.modelVersion != first.modelVersion ||
                    receipt.scorePolicyVersion != first.scorePolicyVersion ||
                    receipt.ticketBudget != first.ticketBudget ||
                    receipt.candidates.size != first.ticketBudget
            } || !targetSlotsConsistent
        ) return rejected(
            "OOS receipts do not share one product/model/policy and exact ticket budget, " +
                "or contain a target slot outside the product's shared stream."
        )
        if (request.forecastReceipts.any { it.inputCutoffAt.isAfter(request.trainingFreezeAt) }) {
            return rejected("An OOS forecast input cutoff is later than the frozen training cutoff.")
        }
        if (request.forecastReceipts.any {
                it.targetDrawAt.isBefore(request.oosStartAt) ||
                    it.targetDrawAt.isAfter(request.oosEndAt)
            }
        ) return rejected("An OOS target is outside the declared holdout window.")
        if (request.evaluatedAt.isBefore(request.oosEndAt)) {
            return rejected("OOS evaluation must occur after the declared holdout window has ended.")
        }

        val ordered = request.forecastReceipts.sortedBy { it.targetDrawAt }
        if (ordered.map { it.targetDrawAt }.distinct().size != ordered.size) {
            return rejected("OOS batch contains duplicate target draw instants.")
        }

        // Resolve every target before scoring or writing: missing actuals cannot produce partial OOS reports.
        val resolved = mutableListOf<Pair<ForecastReceipt, CanonicalDrawHistoryRecord>>()
        for (forecast in ordered) {
            val matches = request.canonicalActuals.filter { actual ->
                actual.identity.productId == forecast.productId &&
                    actual.identity.drawSlot == forecast.drawSlot &&
                    actual.identity.drawAt == forecast.targetDrawAt &&
                    (forecast.targetDrawId == null ||
                        DrawIdSequenceAuditor.parseDrawIdInput(forecast.targetDrawId) ==
                            actual.identity.officialDrawCode)
            }
            if (matches.size != 1) {
                return rejected(
                    "OOS target must resolve to exactly one canonical actual draw: " +
                        forecast.forecastRunId
                )
            }
            resolved += forecast to matches.single()
        }

        val evaluated = mutableListOf<ForecastEvaluationReceipt>()
        for ((forecast, actual) in resolved) {
            when (
                val result = evaluator.execute(
                    forecast,
                    actual,
                    request.evaluationVersion,
                    request.evaluatedAt
                )
            ) {
                is ForecastEvaluationResult.REJECTED -> return rejected(result.reason)
                is ForecastEvaluationResult.SCORED -> evaluated += result.receipt
            }
        }

        // Append only after the entire batch has validated. Replays are idempotent.
        for (receipt in evaluated) {
            when (val stored = evaluationStore.append(receipt)) {
                ForecastEvaluationWriteResult.INSERTED,
                ForecastEvaluationWriteResult.ALREADY_IDENTICAL -> Unit
                is ForecastEvaluationWriteResult.REJECTED -> return rejected(stored.reason)
            }
        }

        val allTickets = evaluated.flatMap { it.tickets }
        val numeric = allTickets.isNotEmpty() &&
            allTickets.all { it.mainHitCount != null && it.mainHitRate != null }
        val threeDigitMetrics = if (numeric) emptyMap() else {
            val groupTotals = linkedMapOf<String, Double>()
            allTickets.forEach { ticket ->
                ticket.matchedThreeDigitByPrizeGroup.forEach { (group, hits) ->
                    groupTotals[group] = (groupTotals[group] ?: 0.0) + hits.size
                }
            }
            groupTotals.mapValues { (_, sum) -> sum / allTickets.size.coerceAtLeast(1) }
        }
        val averageHits = if (numeric) {
            allTickets.sumOf { requireNotNull(it.mainHitCount).toDouble() } / allTickets.size
        } else null
        val averageHitRate = if (numeric) {
            allTickets.sumOf { requireNotNull(it.mainHitRate) } / allTickets.size
        } else null
        val averageBaseline = if (numeric) {
            evaluated.map { receipt ->
                receipt.baseline?.expectedHits
                    ?: return rejected("Numeric OOS evaluation is missing its hypergeometric baseline.")
            }.average()
        } else null
        val bonusFlags = allTickets.mapNotNull { it.specialMatched }
        val hasCompleteBonusScores = allTickets.isNotEmpty() && bonusFlags.size == allTickets.size
        val averageBonusHitRate = if (hasCompleteBonusScores) {
            bonusFlags.count { it }.toDouble() / bonusFlags.size
        } else null
        val averageBonusBaselineHitRate = if (
            hasCompleteBonusScores && first.productId == LotteryProduct.LOTTO_5_35.productId
        ) 1.0 / 12.0 else null

        val statisticalDiagnostics = if (numeric) {
            val perDrawDeltas = evaluated.map { receipt ->
                val expected = receipt.baseline?.expectedHits
                    ?: return rejected("Numeric OOS evaluation is missing its hypergeometric baseline.")
                receipt.tickets.map { ticket ->
                    requireNotNull(ticket.mainHitCount).toDouble()
                }.average() - expected
            }
            P6OosStatisticalDiagnosticsCalculator.calculate(
                perDrawBaselineDeltas = perDrawDeltas,
                deterministicSeed = ordered.joinToString("|") {
                    it.forecastRunId + ":" + it.receiptSha256
                }.hashCode().toLong()
            )
        } else null

        return RollingForecastOosResult.COMPLETED(
            summary = RollingForecastOosSummary(
                productId = first.productId,
                drawSlot = if (sharedLottoStream) DatasetSnapshotScope.ALL_SESSIONS else first.drawSlot,
                predictorId = first.predictorId,
                predictorVersion = first.predictorVersion,
                modelVersion = first.modelVersion,
                scorePolicyVersion = first.scorePolicyVersion,
                trainingFreezeAt = request.trainingFreezeAt,
                oosStartAt = request.oosStartAt,
                oosEndAt = request.oosEndAt,
                forecastCount = evaluated.size,
                ticketBudgetPerDraw = first.ticketBudget,
                evaluatedTicketCount = allTickets.size,
                averageMainHitsPerTicket = averageHits,
                averageBaselineMainHitsPerTicket = averageBaseline,
                averageMainHitRate = averageHitRate,
                averageMatchedThreeDigitTokensByPrizeGroup = threeDigitMetrics,
                statisticalDiagnostics = statisticalDiagnostics,
                certificationStatus = "DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED",
                averageBonusHitRate = averageBonusHitRate,
                averageBonusBaselineHitRate = averageBonusBaselineHitRate
            ),
            evaluations = evaluated
        )
    }

    private fun rejected(reason: String) = RollingForecastOosResult.REJECTED(reason)

    private companion object {
        val VERSION_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    }
}
