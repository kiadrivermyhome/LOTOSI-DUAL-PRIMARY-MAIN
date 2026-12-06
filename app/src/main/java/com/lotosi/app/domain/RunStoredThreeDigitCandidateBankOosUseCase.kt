package com.lotosi.app.domain

import java.time.Instant

data class ThreeDigitCandidateBankOosRunRequest(
    val bankId: String,
    val evaluatedAt: Instant,
    val evaluationVersion: String,
    val deterministicSeed: Long,
    val bootstrapIterations: Int = P6OosStatisticalDiagnosticsCalculator.DEFAULT_BOOTSTRAP_ITERATIONS
)

sealed interface ThreeDigitCandidateBankOosRunResult {
    data class COMPLETED(
        val report: ThreeDigitCandidateBankOosReport,
        val persistence: ThreeDigitCandidateBankOosReportWriteResult
    ) : ThreeDigitCandidateBankOosRunResult

    data class REJECTED(val reason: String) : ThreeDigitCandidateBankOosRunResult
}

/**
 * Runs a predeclared Candidate Bank exclusively from immutable local receipts.
 *
 * It does not fetch providers, synthesize forecasts/actuals, evaluate draws,
 * alter predictors, or trigger training. Forecast and Evaluation journals are
 * read in full and fail closed on any corrupt entry before target selection.
 */
class RunStoredThreeDigitCandidateBankOosUseCase(
    private val bankStore: ThreeDigitCandidateBankStore,
    private val forecastStore: ThreeDigitTopTenForecastStore,
    private val evaluationStore: ForecastEvaluationStore,
    private val compareAndPersist: CompareAndPersistThreeDigitCandidateBankOosUseCase
) {
    fun execute(request: ThreeDigitCandidateBankOosRunRequest): ThreeDigitCandidateBankOosRunResult {
        if (request.bootstrapIterations !in MIN_BOOTSTRAP_ITERATIONS..MAX_BOOTSTRAP_ITERATIONS) {
            return rejected(
                "Candidate OOS requires at least $MIN_BOOTSTRAP_ITERATIONS bootstrap iterations."
            )
        }
        val bank = bankStore.read(request.bankId)
            ?: return rejected("The requested immutable Candidate Bank is missing or invalid.")
        ThreeDigitCandidateBankCodec.validate(bank)?.let {
            return rejected("Candidate Bank failed integrity validation: $it")
        }
        val forecastEntries = forecastStore.readAll()
        val corruptForecast = forecastEntries
            .filterIsInstance<ThreeDigitTopTenForecastReadResult.Invalid>()
            .firstOrNull()
        if (corruptForecast != null) {
            return rejected(
                "Forecast journal contains a corrupt entry (${corruptForecast.storageKey}); " +
                    "refusing OOS selection."
            )
        }
        val evaluationEntries = evaluationStore.readAll()
        val corruptEvaluation = evaluationEntries
            .filterIsInstance<ForecastEvaluationReadResult.Invalid>()
            .firstOrNull()
        if (corruptEvaluation != null) {
            return rejected(
                "Evaluation journal contains a corrupt entry (${corruptEvaluation.storageKey}); " +
                    "refusing OOS selection."
            )
        }

        if (bank.expectedTargetSessions.isNotEmpty()) {
            return executeSessionMode(request, bank, forecastEntries, evaluationEntries)
        }

        val expectedTargets = bank.expectedTargetDrawAts.toSet()
        val applicableForecasts = forecastEntries
            .filterIsInstance<ThreeDigitTopTenForecastReadResult.Valid>()
            .map { it.receipt }
            .filter { forecast ->
                forecast.productId == bank.productId &&
                    forecast.poolId == bank.poolId &&
                    forecast.drawSlot == bank.drawSlot &&
                    forecast.scope == bank.scope &&
                    forecast.formatVersion == 2 &&
                    forecast.targetDrawAt?.let { it in expectedTargets } == true
            }
        val forecastsByTarget = applicableForecasts.groupBy { requireNotNull(it.targetDrawAt) }
        val ambiguousTarget = forecastsByTarget.entries.firstOrNull { it.value.size != 1 }
        if (ambiguousTarget != null) {
            return rejected(
                "Candidate OOS target ${ambiguousTarget.key} has multiple frozen forecasts; refusing ambiguous selection."
            )
        }
        val missingTargets = bank.expectedTargetDrawAts.filter { forecastsByTarget[it].isNullOrEmpty() }
        if (missingTargets.isNotEmpty()) {
            return rejected(
                "Candidate Bank is missing frozen forecasts for predeclared targets: " +
                    missingTargets.joinToString()
            )
        }
        val orderedForecasts = bank.expectedTargetDrawAts.map { targetAt ->
            forecastsByTarget.getValue(targetAt).single()
        }
        val selectedRunIds = orderedForecasts.map { it.forecastRunId }.toSet()
        if (selectedRunIds.size != orderedForecasts.size) {
            return rejected("Multiple predeclared targets resolve to the same forecast run ID.")
        }

        val evaluations = evaluationEntries
            .filterIsInstance<ForecastEvaluationReadResult.Valid>()
            .map { it.receipt }
        val expectedRunPrefix = "g3.${bank.productId}.${bank.scope.name}."
        val orphanEvaluations = evaluations.filter { evaluation ->
            evaluation.evaluationVersion == request.evaluationVersion &&
                evaluation.actualIdentity.productId == bank.productId &&
                evaluation.actualIdentity.drawSlot == bank.drawSlot &&
                evaluation.actualIdentity.drawAt in expectedTargets &&
                evaluation.forecastRunId.startsWith(expectedRunPrefix) &&
                evaluation.forecastRunId !in selectedRunIds
        }
        if (orphanEvaluations.isNotEmpty()) {
            return rejected(
                "Evaluation journal contains an orphan G3 outcome for a predeclared target."
            )
        }

        val linkedEvaluations = ArrayList<ForecastEvaluationReceipt>(orderedForecasts.size)
        for (forecast in orderedForecasts) {
            val matches = evaluations.filter {
                it.forecastRunId == forecast.forecastRunId &&
                    it.evaluationVersion == request.evaluationVersion
            }
            if (matches.isEmpty()) {
                return rejected(
                    "Frozen forecast ${forecast.forecastRunId} has no Evaluation receipt for version ${request.evaluationVersion}."
                )
            }
            if (matches.size != 1) {
                return rejected(
                    "Frozen forecast ${forecast.forecastRunId} has ambiguous Evaluation receipts."
                )
            }
            val evaluation = matches.single()
            if (evaluation.forecastReceiptSha256 != forecast.receiptSha256 ||
                evaluation.actualIdentity.productId != forecast.productId ||
                evaluation.actualIdentity.drawSlot != forecast.drawSlot ||
                evaluation.actualIdentity.drawId != requireNotNull(forecast.targetDrawId) ||
                evaluation.actualIdentity.drawAt != requireNotNull(forecast.targetDrawAt) ||
                evaluation.evaluatedAt.isBefore(requireNotNull(forecast.targetDrawAt))
            ) {
                return rejected(
                    "Evaluation receipt does not match the exact frozen Forecast receipt and actual draw identity."
                )
            }
            linkedEvaluations += evaluation
        }

        return when (val persisted = compareAndPersist.execute(
            ThreeDigitCandidateBankOosRequest(
                bank = bank,
                forecasts = orderedForecasts,
                evaluations = linkedEvaluations,
                evaluatedAt = request.evaluatedAt,
                evaluationVersion = request.evaluationVersion,
                bootstrapIterations = request.bootstrapIterations,
                deterministicSeed = request.deterministicSeed
            )
        )) {
            is ThreeDigitCandidateBankOosPersistResult.COMPLETED ->
                ThreeDigitCandidateBankOosRunResult.COMPLETED(
                    persisted.report,
                    persisted.persistence
                )
            is ThreeDigitCandidateBankOosPersistResult.REJECTED ->
                rejected(persisted.reason)
        }
    }

    private fun executeSessionMode(
        request: ThreeDigitCandidateBankOosRunRequest,
        bank: ThreeDigitCandidateBank,
        forecastEntries: List<ThreeDigitTopTenForecastReadResult>,
        evaluationEntries: List<ForecastEvaluationReadResult>
    ): ThreeDigitCandidateBankOosRunResult {
        val sessions = bank.expectedTargetSessions
        val sessionSet = sessions.toSet()
        val localDates = sessions.map { it.targetLocalDate }.toSet()
        if (request.evaluatedAt.isBefore(bank.oosEndAt)) {
            return rejected("Session-mode Candidate OOS cannot run before the predeclared OOS date range ends.")
        }
        val applicableForecasts = forecastEntries
            .filterIsInstance<ThreeDigitTopTenForecastReadResult.Valid>()
            .map { it.receipt }
            .filter { forecast ->
                forecast.formatVersion == 3 &&
                    forecast.targetSessionKey?.let { it in sessionSet } == true &&
                    forecast.productId == bank.productId &&
                    forecast.poolId == bank.poolId &&
                    forecast.drawSlot == bank.drawSlot &&
                    forecast.scope == bank.scope
            }
        val forecastsBySession = applicableForecasts.groupBy { it.targetSessionKey }
        if (forecastsBySession.keys.any { it?.let { key -> key in sessionSet } != true }) {
            return rejected("Forecast v3 journal contains an unplanned Candidate Bank session.")
        }
        val ambiguous = forecastsBySession.entries.firstOrNull { it.value.size > 1 }
        if (ambiguous != null) {
            return rejected("A predeclared G3 session has multiple frozen Forecast v3 receipts.")
        }
        val missing = sessions.filter { forecastsBySession[it].isNullOrEmpty() }
        if (missing.isNotEmpty()) {
            return rejected("Candidate Bank is missing Forecast v3 for sessions: " +
                missing.joinToString { it.targetLocalDate.toString() + "/" + it.drawSlot })
        }
        val orderedForecasts = sessions.map { forecastsBySession.getValue(it).single() }
        if (orderedForecasts.map { it.forecastRunId }.distinct().size != orderedForecasts.size) {
            return rejected("Multiple predeclared sessions resolve to the same Forecast run ID.")
        }

        val evaluations = evaluationEntries
            .filterIsInstance<ForecastEvaluationReadResult.Valid>()
            .map { it.receipt }
        val expectedRunPrefix = "g3.${bank.productId}.${bank.scope.name}."
        val orphanEvaluations = evaluations.filter { evaluation ->
            val localDate = evaluation.actualIdentity.drawAt
                .atZone(java.time.ZoneId.of(ThreeDigitTargetSessionKeyCodec.ZONE_ID))
                .toLocalDate()
            evaluation.evaluationVersion == request.evaluationVersion &&
                evaluation.actualIdentity.productId == bank.productId &&
                evaluation.actualIdentity.drawSlot == bank.drawSlot &&
                localDate in localDates &&
                evaluation.forecastRunId.startsWith(expectedRunPrefix) &&
                evaluation.forecastRunId !in orderedForecasts.map { it.forecastRunId }.toSet()
        }
        if (orphanEvaluations.isNotEmpty()) {
            return rejected("Evaluation journal contains an orphan G3 outcome for a predeclared session.")
        }

        val linkedEvaluations = ArrayList<ForecastEvaluationReceipt>(orderedForecasts.size)
        for (forecast in orderedForecasts) {
            val key = forecast.targetSessionKey
                ?: return rejected("Forecast v3 is missing its immutable target session key.")
            ThreeDigitTopTenForecastReceiptCodec.validate(forecast)?.let {
                return rejected("Forecast v3 failed integrity validation: " + it)
            }
            val matches = evaluations.filter {
                it.forecastRunId == forecast.forecastRunId &&
                    it.evaluationVersion == request.evaluationVersion
            }
            if (matches.isEmpty()) {
                return rejected("Forecast ${forecast.forecastRunId} has no shared Evaluation receipt for version ${request.evaluationVersion}.")
            }
            if (matches.size != 1) {
                return rejected("Forecast ${forecast.forecastRunId} has ambiguous shared Evaluation receipts.")
            }
            val evaluation = matches.single()
            val localDate = evaluation.actualIdentity.drawAt
                .atZone(java.time.ZoneId.of(ThreeDigitTargetSessionKeyCodec.ZONE_ID))
                .toLocalDate()
            if (evaluation.forecastReceiptSha256 != forecast.receiptSha256 ||
                evaluation.actualIdentity.productId != key.productId ||
                evaluation.actualIdentity.drawSlot != key.drawSlot ||
                localDate != key.targetLocalDate ||
                ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(key, evaluation.actualIdentity.drawAt) != null ||
                evaluation.evaluatedAt.isBefore(evaluation.actualIdentity.drawAt) ||
                evaluation.evaluatedAt.isAfter(request.evaluatedAt)
            ) {
                return rejected("Shared Evaluation does not match Forecast v3 session identity and exact actual timestamp.")
            }
            linkedEvaluations += evaluation
        }

        return when (val persisted = compareAndPersist.execute(
            ThreeDigitCandidateBankOosRequest(
                bank = bank,
                forecasts = orderedForecasts,
                evaluations = linkedEvaluations,
                evaluatedAt = request.evaluatedAt,
                evaluationVersion = request.evaluationVersion,
                bootstrapIterations = request.bootstrapIterations,
                deterministicSeed = request.deterministicSeed
            )
        )) {
            is ThreeDigitCandidateBankOosPersistResult.COMPLETED ->
                ThreeDigitCandidateBankOosRunResult.COMPLETED(persisted.report, persisted.persistence)
            is ThreeDigitCandidateBankOosPersistResult.REJECTED ->
                rejected(persisted.reason)
        }
    }

    private fun rejected(reason: String) = ThreeDigitCandidateBankOosRunResult.REJECTED(reason)

    private companion object {
        const val MIN_BOOTSTRAP_ITERATIONS = 10_000
        const val MAX_BOOTSTRAP_ITERATIONS = 100_000
    }
}
