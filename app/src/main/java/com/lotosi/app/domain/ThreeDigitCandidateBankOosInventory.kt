package com.lotosi.app.domain

import java.time.Instant

data class ThreeDigitCandidateBankOosEvaluationVersionCoverage(
    val evaluationVersion: String?,
    val coveredTargetCount: Int,
    val missingTargetCount: Int,
    val ambiguousTargetCount: Int,
    val mismatchedTargetCount: Int
) {
    val isComplete: Boolean
        get() = missingTargetCount == 0 &&
            ambiguousTargetCount == 0 &&
            mismatchedTargetCount == 0
}

data class ThreeDigitCandidateBankOosBankInventory(
    val bankId: String,
    val isValid: Boolean,
    val validationError: String?,
    val productId: String?,
    val drawSlot: String?,
    val scope: ThreeDigitTopTenForecastScope?,
    val expectedTargetDrawAts: List<Instant>,
    val uniqueForecastTargetCount: Int,
    val missingForecastTargetAts: List<Instant>,
    val ambiguousForecastTargetAts: List<Instant>,
    val orphanG3EvaluationCount: Int,
    val invalidJournalEntryCount: Int,
    val evaluationVersionCoverage: List<ThreeDigitCandidateBankOosEvaluationVersionCoverage>,
    val expectedTargetSessions: List<ThreeDigitTargetSessionKey> = emptyList(),
    val missingForecastSessions: List<ThreeDigitTargetSessionKey> = emptyList(),
    val ambiguousForecastSessions: List<ThreeDigitTargetSessionKey> = emptyList()
) {
    val expectedTargetCount: Int
        get() = if (expectedTargetSessions.isNotEmpty()) expectedTargetSessions.size
        else expectedTargetDrawAts.size

    val isReadyForOos: Boolean
        get() = isValid &&
            expectedTargetCount > 0 &&
            invalidJournalEntryCount == 0 &&
            orphanG3EvaluationCount == 0 &&
            missingForecastTargetAts.isEmpty() &&
            ambiguousForecastTargetAts.isEmpty() &&
            missingForecastSessions.isEmpty() &&
            ambiguousForecastSessions.isEmpty() &&
            evaluationVersionCoverage.any { it.isComplete }
}

data class ThreeDigitCandidateBankOosInventory(
    val candidateBankFileCount: Int,
    val validCandidateBankCount: Int,
    val invalidCandidateBankCount: Int,
    val validForecastReceiptCount: Int,
    val invalidForecastReceiptCount: Int,
    val validEvaluationReceiptCount: Int,
    val invalidEvaluationReceiptCount: Int,
    val banks: List<ThreeDigitCandidateBankOosBankInventory>
)

/**
 * Read-only reconciliation of G3 Candidate Bank, frozen Forecast and shared
 * Evaluation journals. It never creates, edits, evaluates, promotes or trains.
 *
 * "Ready" means one exact Evaluation version covers every predeclared target
 * with a unique frozen forecast and one exact matching G3 outcome receipt.
 * It is not a statistical significance or promotion certification.
 */
class ReadThreeDigitCandidateBankOosInventoryUseCase(
    private val bankStore: ThreeDigitCandidateBankStore,
    private val forecastStore: ThreeDigitTopTenForecastStore,
    private val evaluationStore: ForecastEvaluationStore
) {
    fun execute(): ThreeDigitCandidateBankOosInventory {
        val bankIds = bankStore.listBankIds().distinct()
        val forecastEntries = forecastStore.readAll()
        val evaluationEntries = evaluationStore.readAll()

        val validForecasts = forecastEntries
            .filterIsInstance<ThreeDigitTopTenForecastReadResult.Valid>()
            .map { it.receipt }
        val validEvaluations = evaluationEntries
            .filterIsInstance<ForecastEvaluationReadResult.Valid>()
            .map { it.receipt }
        val invalidJournalEntryCount =
            forecastEntries.count { it is ThreeDigitTopTenForecastReadResult.Invalid } +
                evaluationEntries.count { it is ForecastEvaluationReadResult.Invalid }

        val banks = bankIds.map { bankId ->
            val bank = bankStore.read(bankId)
            if (bank == null) {
                invalidBank(bankId, "Candidate Bank is missing, corrupt or failed content-address verification.")
            } else {
                val validationError = ThreeDigitCandidateBankCodec.validate(bank)
                if (validationError != null) invalidBank(bankId, validationError)
                else inspectBank(bank, validForecasts, validEvaluations, invalidJournalEntryCount)
            }
        }

        return ThreeDigitCandidateBankOosInventory(
            candidateBankFileCount = bankIds.size,
            validCandidateBankCount = banks.count { it.isValid },
            invalidCandidateBankCount = banks.count { !it.isValid },
            validForecastReceiptCount = validForecasts.size,
            invalidForecastReceiptCount = forecastEntries.count {
                it is ThreeDigitTopTenForecastReadResult.Invalid
            },
            validEvaluationReceiptCount = validEvaluations.size,
            invalidEvaluationReceiptCount = evaluationEntries.count {
                it is ForecastEvaluationReadResult.Invalid
            },
            banks = banks
        )
    }

    private fun inspectBank(
        bank: ThreeDigitCandidateBank,
        forecasts: List<ThreeDigitTopTenForecastReceipt>,
        evaluations: List<ForecastEvaluationReceipt>,
        invalidJournalEntryCount: Int
    ): ThreeDigitCandidateBankOosBankInventory {
        if (bank.expectedTargetSessions.isNotEmpty()) {
            return inspectSessionBank(bank, forecasts, evaluations, invalidJournalEntryCount)
        }
        val targets = bank.expectedTargetDrawAts
        val targetSet = targets.toSet()
        val relevantForecasts = forecasts.filter { forecast ->
            forecast.productId == bank.productId &&
                forecast.poolId == bank.poolId &&
                forecast.drawSlot == bank.drawSlot &&
                forecast.scope == bank.scope &&
                forecast.formatVersion == 2 &&
                forecast.targetDrawAt?.let { it in targetSet } == true
        }
        val forecastsByTarget = relevantForecasts.groupBy { requireNotNull(it.targetDrawAt) }
        val missingForecasts = targets.filter { forecastsByTarget[it].isNullOrEmpty() }
        val ambiguousForecasts = targets.filter { (forecastsByTarget[it]?.size ?: 0) > 1 }
        val uniqueForecasts = targets.mapNotNull { targetAt ->
            forecastsByTarget[targetAt]?.singleOrNull()
        }
        val selectedRunIds = uniqueForecasts.map { it.forecastRunId }.toSet()
        val expectedRunPrefix = "g3.${bank.productId}.${bank.scope.name}."

        val orphanEvaluations = evaluations.count { evaluation ->
            evaluation.threeDigitTopTenDiagnostics != null &&
                evaluation.actualIdentity.productId == bank.productId &&
                evaluation.actualIdentity.drawSlot == bank.drawSlot &&
                evaluation.actualIdentity.drawAt in targetSet &&
                evaluation.forecastRunId.startsWith(expectedRunPrefix) &&
                evaluation.forecastRunId !in selectedRunIds
        }

        val versions = evaluations.asSequence()
            .filter { it.threeDigitTopTenDiagnostics != null }
            .filter { it.forecastRunId in selectedRunIds }
            .map { it.evaluationVersion }
            .distinct()
            .sorted()
            .toList()
            .let { if (it.isEmpty()) listOf(null) else it }

        val versionCoverage = versions.map { version ->
            var covered = 0
            var missing = 0
            var ambiguous = 0
            var mismatched = 0

            targets.forEach { targetAt ->
                val forecast = forecastsByTarget[targetAt]?.singleOrNull()
                if (forecast == null) {
                    missing++
                } else {
                    val sameRunAndVersion = evaluations.filter {
                        it.threeDigitTopTenDiagnostics != null &&
                            it.forecastRunId == forecast.forecastRunId &&
                            it.evaluationVersion == version
                    }
                    val exactMatches = sameRunAndVersion.filter { evaluation ->
                        evaluation.forecastReceiptSha256 == forecast.receiptSha256 &&
                            evaluation.actualIdentity.productId == forecast.productId &&
                            evaluation.actualIdentity.drawSlot == forecast.drawSlot &&
                            evaluation.actualIdentity.drawId == requireNotNull(forecast.targetDrawId) &&
                            evaluation.actualIdentity.drawAt == requireNotNull(forecast.targetDrawAt) &&
                            evaluation.actualPayload.productId == forecast.productId &&
                            evaluation.actualEvidenceSha256BySource.isNotEmpty() &&
                            !evaluation.evaluatedAt.isBefore(requireNotNull(forecast.targetDrawAt))
                    }
                    when {
                        exactMatches.size > 1 -> ambiguous++
                        exactMatches.size == 1 && sameRunAndVersion.size == 1 -> covered++
                        exactMatches.size == 1 -> mismatched++
                        sameRunAndVersion.isNotEmpty() -> mismatched++
                        else -> missing++
                    }
                }
            }

            ThreeDigitCandidateBankOosEvaluationVersionCoverage(
                evaluationVersion = version,
                coveredTargetCount = covered,
                missingTargetCount = missing,
                ambiguousTargetCount = ambiguous,
                mismatchedTargetCount = mismatched
            )
        }

        return ThreeDigitCandidateBankOosBankInventory(
            bankId = bank.bankId,
            isValid = true,
            validationError = null,
            productId = bank.productId,
            drawSlot = bank.drawSlot,
            scope = bank.scope,
            expectedTargetDrawAts = targets,
            uniqueForecastTargetCount = uniqueForecasts.size,
            missingForecastTargetAts = missingForecasts,
            ambiguousForecastTargetAts = ambiguousForecasts,
            orphanG3EvaluationCount = orphanEvaluations,
            invalidJournalEntryCount = invalidJournalEntryCount,
            evaluationVersionCoverage = versionCoverage
        )
    }

    private fun inspectSessionBank(
        bank: ThreeDigitCandidateBank,
        forecasts: List<ThreeDigitTopTenForecastReceipt>,
        evaluations: List<ForecastEvaluationReceipt>,
        invalidJournalEntryCount: Int
    ): ThreeDigitCandidateBankOosBankInventory {
        val sessions = bank.expectedTargetSessions
        val sessionSet = sessions.toSet()
        val localDates = sessions.map { it.targetLocalDate }.toSet()
        val relevantForecasts = forecasts.filter { forecast ->
            forecast.formatVersion == 3 &&
                forecast.targetSessionKey?.let { it in sessionSet } == true &&
                forecast.productId == bank.productId &&
                forecast.poolId == bank.poolId &&
                forecast.drawSlot == bank.drawSlot &&
                forecast.scope == bank.scope
        }
        val bySession = relevantForecasts.groupBy { it.targetSessionKey }
        val missing = sessions.filter { bySession[it].isNullOrEmpty() }
        val ambiguous = sessions.filter { (bySession[it]?.size ?: 0) > 1 }
        val uniqueForecasts = sessions.mapNotNull { bySession[it]?.singleOrNull() }
        val selectedRuns = uniqueForecasts.map { it.forecastRunId }.toSet()
        val prefix = "g3.${bank.productId}.${bank.scope.name}."
        val orphanCount = evaluations.count { evaluation ->
            val localDate = evaluation.actualIdentity.drawAt
                .atZone(java.time.ZoneId.of(ThreeDigitTargetSessionKeyCodec.ZONE_ID))
                .toLocalDate()
            evaluation.threeDigitTopTenDiagnostics != null &&
                evaluation.actualIdentity.productId == bank.productId &&
                evaluation.actualIdentity.drawSlot == bank.drawSlot &&
                localDate in localDates &&
                evaluation.forecastRunId.startsWith(prefix) &&
                evaluation.forecastRunId !in selectedRuns
        }
        val versions = evaluations.asSequence()
            .filter { it.threeDigitTopTenDiagnostics != null }
            .filter { it.forecastRunId in selectedRuns }
            .map { it.evaluationVersion }
            .distinct()
            .sorted()
            .toList()
            .let { if (it.isEmpty()) listOf(null) else it }

        val coverage = versions.map { version ->
            var covered = 0
            var missingCount = 0
            var ambiguousCount = 0
            var mismatched = 0
            sessions.forEach { key ->
                val forecast = bySession[key]?.singleOrNull()
                if (forecast == null) {
                    missingCount++
                } else {
                    val sameRunAndVersion = evaluations.filter {
                        it.threeDigitTopTenDiagnostics != null &&
                            it.forecastRunId == forecast.forecastRunId &&
                            it.evaluationVersion == version
                    }
                    val exact = sameRunAndVersion.filter { evaluation ->
                        val actual = evaluation.actualIdentity
                        evaluation.forecastReceiptSha256 == forecast.receiptSha256 &&
                            actual.productId == key.productId &&
                            actual.drawSlot == key.drawSlot &&
                            actual.drawAt.atZone(
                                java.time.ZoneId.of(ThreeDigitTargetSessionKeyCodec.ZONE_ID)
                            ).toLocalDate() == key.targetLocalDate &&
                            ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(key, actual.drawAt) == null &&
                            evaluation.actualPayload.productId == key.productId &&
                            evaluation.actualEvidenceSha256BySource.size in 2..3 &&
                            !evaluation.evaluatedAt.isBefore(actual.drawAt)
                    }
                    when {
                        exact.size > 1 -> ambiguousCount++
                        exact.size == 1 && sameRunAndVersion.size == 1 -> covered++
                        exact.size == 1 -> mismatched++
                        sameRunAndVersion.isNotEmpty() -> mismatched++
                        else -> missingCount++
                    }
                }
            }
            ThreeDigitCandidateBankOosEvaluationVersionCoverage(
                evaluationVersion = version,
                coveredTargetCount = covered,
                missingTargetCount = missingCount,
                ambiguousTargetCount = ambiguousCount,
                mismatchedTargetCount = mismatched
            )
        }
        val readinessBlock = when {
            invalidJournalEntryCount > 0 -> "OOS bị khóa: journal có receipt lỗi."
            orphanCount > 0 -> "OOS bị khóa: có Evaluation G3 mồ côi."
            missing.isNotEmpty() -> "OOS bị khóa: thiếu Forecast v3 cho một hoặc nhiều session."
            ambiguous.isNotEmpty() -> "OOS bị khóa: có nhiều Forecast v3 cho cùng session."
            coverage.none { it.isComplete } -> "OOS bị khóa: chưa có một Evaluation version khớp đủ mọi session."
            else -> null
        }
        return ThreeDigitCandidateBankOosBankInventory(
            bankId = bank.bankId,
            isValid = true,
            validationError = readinessBlock,
            productId = bank.productId,
            drawSlot = bank.drawSlot,
            scope = bank.scope,
            expectedTargetDrawAts = emptyList(),
            uniqueForecastTargetCount = uniqueForecasts.size,
            missingForecastTargetAts = emptyList(),
            ambiguousForecastTargetAts = emptyList(),
            orphanG3EvaluationCount = orphanCount,
            invalidJournalEntryCount = invalidJournalEntryCount,
            evaluationVersionCoverage = coverage,
            expectedTargetSessions = sessions,
            missingForecastSessions = missing,
            ambiguousForecastSessions = ambiguous
        )
    }

    private fun invalidBank(
        bankId: String,
        reason: String
    ) = ThreeDigitCandidateBankOosBankInventory(
        bankId = bankId,
        isValid = false,
        validationError = reason,
        productId = null,
        drawSlot = null,
        scope = null,
        expectedTargetDrawAts = emptyList(),
        uniqueForecastTargetCount = 0,
        missingForecastTargetAts = emptyList(),
        ambiguousForecastTargetAts = emptyList(),
        orphanG3EvaluationCount = 0,
        invalidJournalEntryCount = 0,
        evaluationVersionCoverage = emptyList()
    )
}
