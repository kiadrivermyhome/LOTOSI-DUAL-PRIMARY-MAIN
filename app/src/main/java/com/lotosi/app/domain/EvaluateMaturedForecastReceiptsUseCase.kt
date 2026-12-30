package com.lotosi.app.domain

import java.time.Instant
import java.time.ZoneId

data class MaturedForecastEvaluationIssue(
    val forecastRunId: String,
    val reason: String
)

data class MaturedForecastEvaluationSummary(
    val evaluatedAt: Instant,
    val evaluationVersion: String,
    val forecastEntryCount: Int,
    val validForecastCount: Int,
    val invalidForecastCount: Int,
    val duplicateForecastRunIdCount: Int,
    val futureForecastCount: Int,
    val alreadyEvaluatedCount: Int,
    val evaluatedCount: Int,
    val missingCanonicalActualCount: Int,
    val ambiguousCanonicalActualCount: Int,
    val canonicalHistoryRejectedCount: Int,
    val evaluationJournalCorruptCount: Int,
    val evaluationWriteRejectedCount: Int,
    val issues: List<MaturedForecastEvaluationIssue>
) {
    val pendingCount: Int
        get() = futureForecastCount + missingCanonicalActualCount +
            ambiguousCanonicalActualCount + canonicalHistoryRejectedCount

    val isHealthy: Boolean
        get() = forecastEntryCount > 0 &&
            validForecastCount == forecastEntryCount &&
            invalidForecastCount == 0 &&
            duplicateForecastRunIdCount == 0 &&
            missingCanonicalActualCount == 0 &&
            ambiguousCanonicalActualCount == 0 &&
            canonicalHistoryRejectedCount == 0 &&
            evaluationJournalCorruptCount == 0 &&
            evaluationWriteRejectedCount == 0

    fun toDisplayText(): String =
        "P6 CANONICAL TRUE · mới $evaluatedCount · đã có $alreadyEvaluatedCount" +
            " · thiếu actual $missingCanonicalActualCount · tương lai $futureForecastCount" +
            " · conflict $ambiguousCanonicalActualCount · từ chối $canonicalHistoryRejectedCount" +
            " · journal lỗi $evaluationJournalCorruptCount · ghi lỗi $evaluationWriteRejectedCount"
}

/**
 * Reconciles matured immutable Forecast Receipts against the exact canonical
 * TRUE draw. It only appends the existing ForecastEvaluationStore journal.
 * It never writes draw history, changes forecasts, trains models or promotes
 * predictors. Missing/unverified actuals remain pending/rejected and are not
 * scored.
 */
class EvaluateMaturedForecastReceiptsUseCase(
    private val forecastStore: ForecastReceiptStore,
    private val evaluationStore: ForecastEvaluationStore,
    private val canonicalHistory: ReadCanonicalPoolHistoryUseCase,
    private val evaluator: EvaluateForecastAgainstCanonicalDrawUseCase =
        EvaluateForecastAgainstCanonicalDrawUseCase()
) {
    fun execute(
        evaluatedAt: Instant,
        evaluationVersion: String = DEFAULT_EVALUATION_VERSION
    ): MaturedForecastEvaluationSummary {
        require(evaluatedAt.nano % 1_000_000 == 0) {
            "P6 evaluation time must use exact millisecond precision."
        }
        require(evaluationVersion.matches(VERSION_PATTERN)) {
            "P6 evaluation version is malformed."
        }

        val forecastEntries = forecastStore.readAll()
        val validForecasts = forecastEntries.mapNotNull { entry ->
            (entry as? ForecastReceiptReadResult.Valid)?.receipt
                ?.takeIf { ForecastReceiptCodec.validate(it) == null }
        }
        val forecastGroups = validForecasts.groupBy { it.forecastRunId }
        val duplicateRunIds = forecastGroups.filterValues { it.size != 1 }.keys
        val uniqueForecasts = forecastGroups
            .filterKeys { it !in duplicateRunIds }
            .values
            .map { it.single() }
            .sortedWith(compareBy<ForecastReceipt> { it.targetDrawAt }.thenBy { it.forecastRunId })

        val evaluationEntries = evaluationStore.readAll()
        val validEvaluations = evaluationEntries.mapNotNull { entry ->
            (entry as? ForecastEvaluationReadResult.Valid)?.receipt
                ?.takeIf { ForecastEvaluationCodec.validate(it) == null }
        }
        val corruptEvaluationCount = evaluationEntries.size - validEvaluations.size

        var future = 0
        var already = 0
        var evaluated = 0
        var missing = 0
        var ambiguous = 0
        var historyRejected = 0
        var writeRejected = 0
        val issues = mutableListOf<MaturedForecastEvaluationIssue>()

        for (forecast in uniqueForecasts) {
            if (!forecast.targetDrawAt.isBefore(evaluatedAt)) {
                future++
                continue
            }

            val pool = LotteryDataPool.forProduct(forecast.productId)
            if (pool == null) {
                historyRejected++
                issues += MaturedForecastEvaluationIssue(
                    forecast.forecastRunId,
                    "Forecast product has no canonical history pool."
                )
                continue
            }

            val targetDrawCode = if (forecast.targetDrawId == null) {
                null
            } else {
                val parsed = DrawIdSequenceAuditor.parseDrawIdInput(forecast.targetDrawId)
                if (parsed == null) {
                    historyRejected++
                    issues += MaturedForecastEvaluationIssue(
                        forecast.forecastRunId,
                        "Frozen forecast target is not a valid official mã kỳ."
                    )
                    continue
                }
                parsed
            }
            val matchingExisting = validEvaluations.filter { receipt ->
                receipt.forecastRunId == forecast.forecastRunId &&
                    receipt.actualIdentity.productId == forecast.productId &&
                    receipt.actualIdentity.drawSlot == forecast.drawSlot &&
                    receipt.actualIdentity.drawAt == forecast.targetDrawAt &&
                    receipt.evaluationVersion == evaluationVersion &&
                    (targetDrawCode == null || receipt.actualIdentity.officialDrawCode == targetDrawCode)
            }
            if (matchingExisting.size > 1) {
                writeRejected++
                issues += MaturedForecastEvaluationIssue(
                    forecast.forecastRunId,
                    "Multiple Evaluation receipts already exist for this exact target and version."
                )
                continue
            }
            if (matchingExisting.size == 1) {
                already++
                continue
            }
            if (corruptEvaluationCount > 0) {
                writeRejected++
                issues += MaturedForecastEvaluationIssue(
                    forecast.forecastRunId,
                    "Evaluation journal contains corrupt entries; append is blocked until the journal is repaired."
                )
                continue
            }

            val targetEpochMs = forecast.targetDrawAt.toEpochMilli()
            val history = canonicalHistory.execute(
                CanonicalPoolHistoryQuery(
                    poolId = pool.poolId,
                    fromEpochMs = targetEpochMs,
                    toEpochMs = targetEpochMs,
                    drawSlot = forecast.drawSlot
                )
            )
            val records = when (history) {
                is CanonicalPoolHistoryQueryResult.Success -> history.records.filter { actual ->
                    actual.identity.productId == forecast.productId &&
                        actual.identity.drawSlot == forecast.drawSlot &&
                        actual.identity.drawAt == forecast.targetDrawAt &&
                        (targetDrawCode == null || actual.identity.officialDrawCode == targetDrawCode) &&
                        actual.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate() ==
                            forecast.targetDrawDate
                }
                is CanonicalPoolHistoryQueryResult.Rejected -> {
                    historyRejected++
                    issues += MaturedForecastEvaluationIssue(
                        forecast.forecastRunId,
                        history.reason
                    )
                    continue
                }
            }

            if (records.isEmpty()) {
                missing++
                continue
            }
            if (records.size != 1) {
                ambiguous++
                issues += MaturedForecastEvaluationIssue(
                    forecast.forecastRunId,
                    "Canonical history returned multiple rows for the exact frozen target."
                )
                continue
            }

            when (val scored = evaluator.execute(
                forecast = forecast,
                actual = records.single(),
                evaluationVersion = evaluationVersion,
                evaluatedAt = evaluatedAt
            )) {
                is ForecastEvaluationResult.REJECTED -> {
                    historyRejected++
                    issues += MaturedForecastEvaluationIssue(
                        forecast.forecastRunId,
                        scored.reason
                    )
                }
                is ForecastEvaluationResult.SCORED -> {
                    when (val written = evaluationStore.append(scored.receipt)) {
                        ForecastEvaluationWriteResult.INSERTED -> {
                            val readBack = evaluationStore.read(scored.receipt.evaluationId)
                            if (readBack?.evaluationId == scored.receipt.evaluationId &&
                                ForecastEvaluationCodec.validate(readBack) == null
                            ) {
                                evaluated++
                            } else {
                                writeRejected++
                                issues += MaturedForecastEvaluationIssue(
                                    forecast.forecastRunId,
                                    "Evaluation append did not pass immutable read-back verification."
                                )
                            }
                        }
                        ForecastEvaluationWriteResult.ALREADY_IDENTICAL -> already++
                        is ForecastEvaluationWriteResult.REJECTED -> {
                            writeRejected++
                            issues += MaturedForecastEvaluationIssue(
                                forecast.forecastRunId,
                                written.reason
                            )
                        }
                    }
                }
            }
        }

        return MaturedForecastEvaluationSummary(
            evaluatedAt = evaluatedAt,
            evaluationVersion = evaluationVersion,
            forecastEntryCount = forecastEntries.size,
            validForecastCount = validForecasts.size,
            invalidForecastCount = forecastEntries.size - validForecasts.size,
            duplicateForecastRunIdCount = duplicateRunIds.size,
            futureForecastCount = future,
            alreadyEvaluatedCount = already,
            evaluatedCount = evaluated,
            missingCanonicalActualCount = missing,
            ambiguousCanonicalActualCount = ambiguous,
            canonicalHistoryRejectedCount = historyRejected,
            evaluationJournalCorruptCount = corruptEvaluationCount,
            evaluationWriteRejectedCount = writeRejected,
            issues = issues.toList()
        )
    }

    private companion object {
        const val DEFAULT_EVALUATION_VERSION = "p6-canonical-true-v1"
        val VERSION_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
        val LOTOSI_ZONE = ZoneId.of("Asia/Ho_Chi_Minh")
    }
}
