package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class G3SessionWorkflowUseCasesTest {

    private class InMemoryBankStore(
        bank: ThreeDigitCandidateBank
    ) : ThreeDigitCandidateBankStore {
        private val records = linkedMapOf(bank.bankId to bank)
        override fun append(bank: ThreeDigitCandidateBank): ThreeDigitCandidateBankWriteResult {
            val existing = records[bank.bankId]
            if (existing != null) {
                return if (ThreeDigitCandidateBankCodec.encode(existing).contentEquals(
                        ThreeDigitCandidateBankCodec.encode(bank)
                    )
                ) ThreeDigitCandidateBankWriteResult.ALREADY_IDENTICAL
                else ThreeDigitCandidateBankWriteResult.REJECTED("immutable bank conflict")
            }
            records[bank.bankId] = bank
            return ThreeDigitCandidateBankWriteResult.INSERTED
        }
        override fun read(bankId: String): ThreeDigitCandidateBank? = records[bankId]
        override fun listBankIds(): List<String> = records.keys.toList()
    }

    private class EmptyForecastStore : ThreeDigitTopTenForecastStore {
        var readCount = 0
        override fun append(receipt: ThreeDigitTopTenForecastReceipt) =
            ThreeDigitTopTenForecastWriteResult.REJECTED("not used by this test")
        override fun read(forecastRunId: String): ThreeDigitTopTenForecastReceipt? {
            readCount++
            return null
        }
        override fun readAll(): List<ThreeDigitTopTenForecastReadResult> = emptyList()
    }

    private class RecordingEvaluationStore(
        private val entries: List<ForecastEvaluationReadResult> = emptyList()
    ) : ForecastEvaluationStore {
        var appendCount = 0
        override fun append(receipt: ForecastEvaluationReceipt): ForecastEvaluationWriteResult {
            appendCount++
            return ForecastEvaluationWriteResult.INSERTED
        }
        override fun read(evaluationId: String): ForecastEvaluationReceipt? = null
        override fun readAll(): List<ForecastEvaluationReadResult> = entries
    }

    private class NeverReadCanonicalHistory : CanonicalDrawHistoryReader {
        var readCount = 0
        override fun readPoolHistory(
            poolId: String,
            fromEpochMs: Long?,
            toEpochMs: Long?,
            drawSlot: String?
        ): List<CanonicalDrawHistoryRecord> {
            readCount++
            return emptyList()
        }
    }

    private class EmptySnapshotStore : DatasetSnapshotStore {
        var saveCount = 0
        var readCount = 0
        override fun save(snapshot: DatasetSnapshot): DatasetSnapshotWriteResult {
            saveCount++
            return DatasetSnapshotWriteResult.INSERTED
        }
        override fun read(snapshotId: String): DatasetSnapshot? {
            readCount++
            return null
        }
    }

    private class EmptyEvidenceStore : SourceEvidenceStore {
        override fun append(record: StoredSourceEvidence): String = error("Unexpected evidence append")
        override fun read(recordId: String): StoredSourceEvidence? = null
        override fun listRecordIds(): List<String> = emptyList()
    }

    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val declaredAt = Instant.parse("2026-12-07T00:30:00Z")

    private fun bank(): ThreeDigitCandidateBank {
        val product = LotteryProduct.MAX_3D_PRO
        val sessions = (0..4).mapNotNull { offset ->
            val date = LocalDate.of(2026, 12, 8).plusDays(offset.toLong())
            if (product.isScheduled(date.dayOfWeek, "EVENING")) {
                ThreeDigitTargetSessionKeyCodec.create(product.productId, date, "EVENING")
            } else {
                null
            }
        }
        val pool = requireNotNull(LotteryDataPool.forProduct(product.productId))
        val predictor = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_ID
        val predictorVersion = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_VERSION
        return ThreeDigitCandidateBankCodec.create(
            ThreeDigitCandidateBankRequest(
                bankVersion = "g3-bank-v2",
                productId = product.productId,
                poolId = pool.poolId,
                drawSlot = "EVENING",
                scope = ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
                predictorId = predictor,
                predictorVersion = predictorVersion,
                modelVersion = G3SessionWorkflowContract.MODEL_VERSION,
                scorePolicyVersion = G3SessionWorkflowContract.SCORE_POLICY_VERSION,
                sourceCommitSha = "a".repeat(40),
                declaredAt = declaredAt,
                trainingFreezeAt = declaredAt.plusMillis(1),
                oosStartAt = sessions.first().targetLocalDate.atStartOfDay(zone).toInstant(),
                oosEndAt = sessions.last().targetLocalDate.plusDays(1)
                    .atStartOfDay(zone).toInstant().minusMillis(1),
                expectedTargetDrawAts = emptyList(),
                methodIds = ThreeDigitCandidateBankCodec.supportedMethodIds(
                    ThreeDigitTopTenForecastScope.SPECIAL_ONLY
                ),
                expectedTargetSessions = sessions
            )
        )
    }

    private fun freezeUseCase(
        bank: ThreeDigitCandidateBank,
        now: Instant,
        snapshotStore: EmptySnapshotStore,
        forecastStore: EmptyForecastStore
    ) = FreezeG3CandidateBankSessionForecastsUseCase(
        bankStore = InMemoryBankStore(bank),
        snapshotCreator = CreateDatasetSnapshotUseCase(
            historyReader = NeverReadCanonicalHistory(),
            evidenceStore = EmptyEvidenceStore(),
            snapshotStore = snapshotStore
        ),
        snapshotStore = snapshotStore,
        evidenceStore = EmptyEvidenceStore(),
        forecastStore = forecastStore,
        freezeForecast = FreezeThreeDigitTopTenForecastUseCase(snapshotStore, forecastStore),
        clock = Clock.fixed(now, ZoneId.of("UTC"))
    )

    @Test
    fun freezeRejectsBeforeDeclaredTrainingFreezeWithoutTouchingSnapshotOrForecastStores() {
        val bank = bank()
        val snapshots = EmptySnapshotStore()
        val forecasts = EmptyForecastStore()

        val result = freezeUseCase(
            bank,
            bank.trainingFreezeAt.minusMillis(1),
            snapshots,
            forecasts
        ).execute(bank.bankId)

        assertTrue(result is G3SessionWorkflowResult.REJECTED)
        assertTrue(
            (result as G3SessionWorkflowResult.REJECTED).reason.contains("Training freeze boundary")
        )
        assertEquals(0, snapshots.saveCount)
        assertEquals(0, snapshots.readCount)
        assertEquals(0, forecasts.readCount)
    }

    @Test
    fun freezeRejectsAfterFirstSessionWindowOpensWithoutCreatingRetroactiveForecasts() {
        val bank = bank()
        val snapshots = EmptySnapshotStore()
        val forecasts = EmptyForecastStore()
        val firstWindow = ThreeDigitTargetSessionKeyCodec.window(
            bank.expectedTargetSessions.first()
        )

        val result = freezeUseCase(
            bank,
            firstWindow.windowStartAt.plusMillis(1),
            snapshots,
            forecasts
        ).execute(bank.bankId)

        assertTrue(result is G3SessionWorkflowResult.REJECTED)
        assertTrue(
            (result as G3SessionWorkflowResult.REJECTED).reason.contains("Cửa sổ phiên đầu tiên đã mở")
        )
        assertEquals(0, snapshots.saveCount)
        assertEquals(0, snapshots.readCount)
        assertEquals(0, forecasts.readCount)
    }

    @Test
    fun evaluationKeepsMissingForecastSessionsPendingAndDoesNotReadActualHistory() {
        val bank = bank()
        val forecasts = EmptyForecastStore()
        val evaluations = RecordingEvaluationStore()
        val history = NeverReadCanonicalHistory()
        val useCase = EvaluateG3CandidateBankSessionForecastsUseCase(
            bankStore = InMemoryBankStore(bank),
            forecastStore = forecasts,
            evaluationStore = evaluations,
            canonicalHistoryReader = history,
            evaluateForecast = EvaluateThreeDigitTopTenForecastUseCase(
                forecasts,
                evaluations,
                history
            ),
            clock = Clock.fixed(
                Instant.parse("2026-12-15T00:00:00Z"),
                ZoneId.of("UTC")
            )
        )

        val result = useCase.execute(bank.bankId)

        assertTrue(result is G3SessionWorkflowResult.COMPLETED)
        val summary = (result as G3SessionWorkflowResult.COMPLETED).summary
        assertEquals(bank.expectedTargetSessions.size, summary.targetSessionCount)
        assertEquals(0, summary.completedCount)
        assertEquals(bank.expectedTargetSessions.size, summary.pendingCount)
        assertEquals(0, summary.rejectedCount)
        assertEquals(bank.expectedTargetSessions.size, forecasts.readCount)
        assertEquals(0, history.readCount)
        assertEquals(0, evaluations.appendCount)
    }

    @Test
    fun evaluationFailsClosedOnCorruptSharedEvaluationJournalBeforeReadingActuals() {
        val bank = bank()
        val forecasts = EmptyForecastStore()
        val evaluations = RecordingEvaluationStore(
            listOf(ForecastEvaluationReadResult.Invalid("broken-entry", "digest mismatch"))
        )
        val history = NeverReadCanonicalHistory()
        val useCase = EvaluateG3CandidateBankSessionForecastsUseCase(
            bankStore = InMemoryBankStore(bank),
            forecastStore = forecasts,
            evaluationStore = evaluations,
            canonicalHistoryReader = history,
            evaluateForecast = EvaluateThreeDigitTopTenForecastUseCase(
                forecasts,
                evaluations,
                history
            ),
            clock = Clock.fixed(declaredAt.plusSeconds(86_400), ZoneId.of("UTC"))
        )

        val result = useCase.execute(bank.bankId)

        assertTrue(result is G3SessionWorkflowResult.REJECTED)
        assertTrue(
            (result as G3SessionWorkflowResult.REJECTED).reason.contains("Shared Forecast Evaluation journal")
        )
        assertEquals(0, forecasts.readCount)
        assertEquals(0, history.readCount)
        assertEquals(0, evaluations.appendCount)
    }
}
