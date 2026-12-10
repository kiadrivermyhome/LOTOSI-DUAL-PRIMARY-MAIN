package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class RunReadyG3CandidateBankOosUseCaseTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val declaredAt = Instant.parse("2026-11-30T00:00:00Z")
    private val completeVersion = "g3-top10-special_only-session-v1"

    private class BankStore(private val banks: List<ThreeDigitCandidateBank>) : ThreeDigitCandidateBankStore {
        override fun append(bank: ThreeDigitCandidateBank) = ThreeDigitCandidateBankWriteResult.ALREADY_IDENTICAL
        override fun read(bankId: String): ThreeDigitCandidateBank? = banks.singleOrNull { it.bankId == bankId }
        override fun listBankIds(): List<String> = banks.map { it.bankId }
    }

    private fun bank(): ThreeDigitCandidateBank {
        val product = LotteryProduct.MAX_3D
        val dates = listOf(
            LocalDate.of(2026, 12, 14),
            LocalDate.of(2026, 12, 16),
            LocalDate.of(2026, 12, 18)
        )
        val sessions = dates.map {
            ThreeDigitTargetSessionKeyCodec.create(product.productId, it, "EVENING")
        }
        val pool = requireNotNull(LotteryDataPool.forProduct(product.productId))
        return ThreeDigitCandidateBankCodec.create(
            ThreeDigitCandidateBankRequest(
                bankVersion = "g3-bank-v2",
                productId = product.productId,
                poolId = pool.poolId,
                drawSlot = "EVENING",
                scope = ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
                predictorId = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_ID,
                predictorVersion = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_VERSION,
                modelVersion = G3SessionWorkflowContract.MODEL_VERSION,
                scorePolicyVersion = G3SessionWorkflowContract.SCORE_POLICY_VERSION,
                sourceCommitSha = "a".repeat(40),
                declaredAt = declaredAt,
                trainingFreezeAt = declaredAt.plusMillis(1),
                oosStartAt = dates.first().atStartOfDay(zone).toInstant(),
                oosEndAt = dates.last().plusDays(1).atStartOfDay(zone).toInstant().minusMillis(1),
                expectedTargetDrawAts = emptyList(),
                methodIds = ThreeDigitCandidateBankCodec.supportedMethodIds(
                    ThreeDigitTopTenForecastScope.SPECIAL_ONLY
                ),
                expectedTargetSessions = sessions
            )
        )
    }

    private fun inventory(
        bank: ThreeDigitCandidateBank,
        completeVersions: List<String> = emptyList(),
        missing: Int = 0,
        mismatched: Int = 0,
        invalidJournal: Int = 0,
        orphan: Int = 0
    ): ThreeDigitCandidateBankOosInventory {
        val versions = if (completeVersions.isNotEmpty()) {
            completeVersions.map { version ->
                ThreeDigitCandidateBankOosEvaluationVersionCoverage(
                    version, bank.expectedTargetSessions.size, 0, 0, 0
                )
            }
        } else {
            listOf(
                ThreeDigitCandidateBankOosEvaluationVersionCoverage(
                    null,
                    bank.expectedTargetSessions.size - missing - mismatched,
                    missing,
                    0,
                    mismatched
                )
            )
        }
        val row = ThreeDigitCandidateBankOosBankInventory(
            bankId = bank.bankId,
            isValid = true,
            validationError = if (missing > 0) "Missing session evaluations." else null,
            productId = bank.productId,
            drawSlot = bank.drawSlot,
            scope = bank.scope,
            expectedTargetDrawAts = emptyList(),
            uniqueForecastTargetCount = bank.expectedTargetSessions.size,
            missingForecastTargetAts = emptyList(),
            ambiguousForecastTargetAts = emptyList(),
            orphanG3EvaluationCount = orphan,
            invalidJournalEntryCount = invalidJournal,
            evaluationVersionCoverage = versions,
            expectedTargetSessions = bank.expectedTargetSessions
        )
        return ThreeDigitCandidateBankOosInventory(
            candidateBankFileCount = 1,
            validCandidateBankCount = 1,
            invalidCandidateBankCount = 0,
            validForecastReceiptCount = bank.expectedTargetSessions.size,
            invalidForecastReceiptCount = 0,
            validEvaluationReceiptCount = bank.expectedTargetSessions.size,
            invalidEvaluationReceiptCount = invalidJournal,
            banks = listOf(row)
        )
    }

    @Test
    fun waitsUntilDeclaredOosWindowHasEnded() {
        val bank = bank()
        var calls = 0
        val useCase = RunReadyG3CandidateBankOosUseCase(
            BankStore(listOf(bank)),
            { inventory(bank, completeVersions = listOf(completeVersion)) },
            G3CandidateBankOosRunner { calls++; error("Runner must not run before OOS end.") }
        )
        val result = useCase.execute(bank.oosEndAt.minusMillis(1))
        assertEquals(1, result.waitingCount)
        assertEquals(0, result.completedCount)
        assertEquals(0, calls)
    }

    @Test
    fun runsOneCompleteEvaluationVersionWithStableSeedAndRequiredBootstrap() {
        val bank = bank()
        val captured = mutableListOf<ThreeDigitCandidateBankOosRunRequest>()
        val useCase = RunReadyG3CandidateBankOosUseCase(
            BankStore(listOf(bank)),
            { inventory(bank, completeVersions = listOf(completeVersion)) },
            G3CandidateBankOosRunner { request ->
                captured += request
                ThreeDigitCandidateBankOosRunResult.REJECTED("test runner stop after request validation")
            }
        )
        val first = useCase.execute(bank.oosEndAt.plusMillis(1))
        val second = useCase.execute(bank.oosEndAt.plusMillis(1))
        assertEquals(1, first.blockedCount)
        assertEquals(1, second.blockedCount)
        assertEquals(2, captured.size)
        assertEquals(completeVersion, captured.first().evaluationVersion)
        assertEquals(10_000, captured.first().bootstrapIterations)
        assertEquals(captured[0].deterministicSeed, captured[1].deterministicSeed)
    }

    @Test
    fun refusesAutomaticSelectionWhenMultipleEvaluationVersionsAreComplete() {
        val bank = bank()
        var calls = 0
        val useCase = RunReadyG3CandidateBankOosUseCase(
            BankStore(listOf(bank)),
            { inventory(bank, completeVersions = listOf("v1", "v2")) },
            G3CandidateBankOosRunner { calls++; error("Ambiguous version must not run.") }
        )
        val result = useCase.execute(bank.oosEndAt.plusMillis(1))
        assertEquals(1, result.blockedCount)
        assertEquals(0, calls)
        assertTrue(result.outcomes.single().detail.contains("version"))
    }

    @Test
    fun blocksMismatchedJournalInsteadOfRelaxingCoverage() {
        val bank = bank()
        var calls = 0
        val useCase = RunReadyG3CandidateBankOosUseCase(
            BankStore(listOf(bank)),
            { inventory(bank, mismatched = 1) },
            G3CandidateBankOosRunner { calls++; error("Mismatch must not run.") }
        )
        val result = useCase.execute(bank.oosEndAt.plusMillis(1))
        assertEquals(1, result.blockedCount)
        assertEquals(0, calls)
    }

    @Test
    fun waitsForMissingEvaluationAndDoesNotUsePartialTargets() {
        val bank = bank()
        var calls = 0
        val useCase = RunReadyG3CandidateBankOosUseCase(
            BankStore(listOf(bank)),
            { inventory(bank, missing = 1) },
            G3CandidateBankOosRunner { calls++; error("Incomplete coverage must not run.") }
        )
        val result = useCase.execute(bank.oosEndAt.plusMillis(1))
        assertEquals(1, result.waitingCount)
        assertEquals(0, calls)
    }
}
