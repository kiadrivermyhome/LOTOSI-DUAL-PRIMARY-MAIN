package com.lotosi.app.domain

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant

fun interface G3CandidateBankOosRunner {
    fun execute(request: ThreeDigitCandidateBankOosRunRequest): ThreeDigitCandidateBankOosRunResult
}

data class AutomaticG3OosBankOutcome(
    val bankId: String,
    val status: String,
    val evaluationVersion: String?,
    val detail: String
)

data class AutomaticG3OosRunSummary(
    val evaluatedAt: Instant,
    val inspectedBankCount: Int,
    val completedCount: Int,
    val alreadyIdenticalCount: Int,
    val waitingCount: Int,
    val blockedCount: Int,
    val outcomes: List<AutomaticG3OosBankOutcome>
)

/**
 * Post-result dispatcher for predeclared G3 v2 session banks.
 * OOS runs only after the declared window ends and one exact Evaluation
 * version has complete, unambiguous coverage of every predeclared session.
 * It never trains, selects a method, changes weights or promotes a model.
 */
class RunReadyG3CandidateBankOosUseCase(
    private val bankStore: ThreeDigitCandidateBankStore,
    private val readInventory: () -> ThreeDigitCandidateBankOosInventory,
    private val runner: G3CandidateBankOosRunner
) {
    fun execute(evaluatedAt: Instant): AutomaticG3OosRunSummary {
        require(evaluatedAt.nano % 1_000_000 == 0) {
            "Automatic G3 OOS time must use millisecond precision."
        }
        val inventory = runCatching { readInventory() }.getOrElse { error ->
            return AutomaticG3OosRunSummary(
                evaluatedAt, 0, 0, 0, 0, 1,
                listOf(AutomaticG3OosBankOutcome(
                    "", "BLOCKED", null,
                    "G3 OOS inventory could not be read: " +
                        (error.message ?: error.javaClass.simpleName)
                ))
            )
        }

        val candidates = inventory.banks.filter { summary ->
            bankStore.read(summary.bankId)?.let {
                it.formatVersion == 2 && it.expectedTargetSessions.isNotEmpty()
            } == true
        }.sortedBy { it.bankId }

        var completed = 0
        var alreadyIdentical = 0
        var waiting = 0
        var blocked = 0
        val outcomes = mutableListOf<AutomaticG3OosBankOutcome>()

        candidates.forEach { summary ->
            val bank = bankStore.read(summary.bankId)
            if (bank == null || !summary.isValid ||
                ThreeDigitCandidateBankCodec.validate(bank) != null ||
                bank.formatVersion != 2 || bank.expectedTargetSessions.isEmpty()
            ) {
                blocked++
                outcomes += outcome(summary.bankId, "BLOCKED", null,
                    "Candidate Bank is missing, invalid or not a v2 session manifest.")
                return@forEach
            }
            if (evaluatedAt.isBefore(bank.oosEndAt)) {
                waiting++
                outcomes += outcome(summary.bankId, "WAITING", null,
                    "The predeclared OOS date range has not ended.")
                return@forEach
            }

            val completeVersions = summary.evaluationVersionCoverage.filter {
                it.isComplete && !it.evaluationVersion.isNullOrBlank()
            }
            val ambiguousOrInvalid =
                summary.invalidJournalEntryCount > 0 ||
                summary.orphanG3EvaluationCount > 0 ||
                summary.ambiguousForecastSessions.isNotEmpty() ||
                summary.evaluationVersionCoverage.any {
                    it.ambiguousTargetCount > 0 || it.mismatchedTargetCount > 0
                }

            if (ambiguousOrInvalid) {
                blocked++
                outcomes += outcome(summary.bankId, "BLOCKED", null,
                    summary.validationError ?: "Forecast/Evaluation lineage is corrupt, ambiguous or mismatched.")
                return@forEach
            }
            if (completeVersions.isEmpty() || !summary.isReadyForOos) {
                waiting++
                outcomes += outcome(summary.bankId, "WAITING", null,
                    summary.validationError ?: "Not every declared session has one matching Evaluation receipt.")
                return@forEach
            }
            if (completeVersions.size != 1) {
                blocked++
                outcomes += outcome(summary.bankId, "BLOCKED", null,
                    "Multiple complete Evaluation versions exist; automatic version selection is forbidden.")
                return@forEach
            }

            val version = requireNotNull(completeVersions.single().evaluationVersion)
            val seedBytes = MessageDigest.getInstance("SHA-256").digest(
                ("LOTOSI-G3-OOS-v1|" + bank.bankId + "|" + version).toByteArray(Charsets.UTF_8)
            )
            val request = ThreeDigitCandidateBankOosRunRequest(
                bankId = bank.bankId,
                evaluatedAt = evaluatedAt,
                evaluationVersion = version,
                deterministicSeed = ByteBuffer.wrap(seedBytes).long,
                bootstrapIterations = DEFAULT_BOOTSTRAP_ITERATIONS
            )
            when (val result = runner.execute(request)) {
                is ThreeDigitCandidateBankOosRunResult.COMPLETED -> {
                    when (result.persistence) {
                        ThreeDigitCandidateBankOosReportWriteResult.INSERTED -> {
                            completed++
                            outcomes += outcome(summary.bankId, "COMPLETED", version,
                                "Descriptive OOS report persisted and read back for " +
                                    result.report.targetDrawCount + " exact sessions.")
                        }
                        ThreeDigitCandidateBankOosReportWriteResult.ALREADY_IDENTICAL -> {
                            alreadyIdentical++
                            outcomes += outcome(summary.bankId, "ALREADY_IDENTICAL", version,
                                "The same immutable OOS report already exists.")
                        }
                        is ThreeDigitCandidateBankOosReportWriteResult.REJECTED -> {
                            blocked++
                            outcomes += outcome(summary.bankId, "BLOCKED", version, result.persistence.reason)
                        }
                    }
                }
                is ThreeDigitCandidateBankOosRunResult.REJECTED -> {
                    blocked++
                    outcomes += outcome(summary.bankId, "BLOCKED", version, result.reason)
                }
            }
        }

        return AutomaticG3OosRunSummary(
            evaluatedAt, candidates.size, completed, alreadyIdentical,
            waiting, blocked, outcomes
        )
    }

    private fun outcome(bankId: String, status: String, version: String?, detail: String) =
        AutomaticG3OosBankOutcome(bankId, status, version, detail)

    private companion object {
        const val DEFAULT_BOOTSTRAP_ITERATIONS = 10_000
    }
}
