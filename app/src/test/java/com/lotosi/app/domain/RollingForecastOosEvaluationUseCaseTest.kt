package com.lotosi.app.domain

import com.lotosi.app.data.FileForecastEvaluationRepository
import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class RollingForecastOosEvaluationUseCaseTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val freeze = Instant.parse("2026-12-05T10:00:00Z")
    private val start = Instant.parse("2026-12-06T11:00:00Z")
    private val end = Instant.parse("2026-12-09T11:00:00Z")
    private val evaluationAt = end

    private fun sha(value: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun receipt(date: LocalDate, runId: String, candidateNumbers: List<List<String>>): ForecastReceipt {
        val targetAt = date.atTime(18, 0).atZone(zone).toInstant()
        val forecastAt = date.minusDays(1).atTime(19, 0).atZone(zone).toInstant()
        return ForecastReceiptCodec.create(
            ForecastReceiptRequest(
                forecastRunId = runId,
                forecastCreatedAt = forecastAt,
                productId = "MEGA_6_45",
                drawSlot = "EVENING",
                targetDrawDate = date,
                targetDrawId = "mega-" + date,
                targetDrawAt = targetAt,
                inputCutoffAt = freeze.minusSeconds(30),
                inputSnapshotId = sha("snapshot:" + date),
                historyFingerprint = sha("history:" + date),
                featureArtifactId = null,
                featureSchemaId = null,
                predictorId = "audited-predictor",
                predictorVersion = "1.0.0",
                modelVersion = "champion-001",
                scorePolicyVersion = "score-v1",
                ticketBudget = 2,
                candidates = candidateNumbers.mapIndexed { index, numbers ->
                    ForecastCandidate(
                        index + 1,
                        0.9 - index * 0.1,
                        LotteryResultPayload.NumberDraw("MEGA_6_45", numbers)
                    )
                }
            )
        )
    }

    private fun actual(date: LocalDate, numbers: List<String>) = CanonicalDrawHistoryRecord(
        identity = DrawIdentity(
            "MEGA_6_45",
            "mega-" + date,
            date.atTime(18, 0).atZone(zone).toInstant(),
            "EVENING"
        ),
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        payload = LotteryResultPayload.NumberDraw("MEGA_6_45", numbers),
        verificationStatus = VerificationStatus.TRUE.name,
        evidenceSha256BySource = mapOf(
            PrimarySource.XSKT_COM_VN.name to sha("xskt:" + date),
            PrimarySource.MINH_CHINH.name to sha("minhchinh:" + date)
        )
    )

    private fun forecasts() = listOf(
        receipt(
            LocalDate.of(2026, 12, 6),
            "mega-oos-001",
            listOf(
                listOf("1", "7", "13", "19", "25", "31"),
                listOf("2", "8", "14", "20", "26", "32")
            )
        ),
        receipt(
            LocalDate.of(2026, 12, 9),
            "mega-oos-002",
            listOf(
                listOf("2", "8", "14", "20", "26", "32"),
                listOf("3", "9", "15", "21", "27", "33")
            )
        )
    )

    private fun actuals() = listOf(
        actual(
            LocalDate.of(2026, 12, 6),
            listOf("1", "7", "13", "19", "25", "31")
        ),
        actual(
            LocalDate.of(2026, 12, 9),
            listOf("2", "8", "14", "20", "26", "32")
        )
    )

    private fun request(
        receipts: List<ForecastReceipt> = forecasts(),
        draws: List<CanonicalDrawHistoryRecord> = actuals()
    ) = RollingForecastOosEvaluationRequest(
        forecastReceipts = receipts,
        canonicalActuals = draws,
        trainingFreezeAt = freeze,
        oosStartAt = start,
        oosEndAt = end,
        evaluatedAt = evaluationAt,
        evaluationVersion = "rolling-oos-v1"
    )

    @Test
    fun rollingOosUsesFrozenModelEqualBudgetsAndExactVerifiedTargets() {
        val store = FileForecastEvaluationRepository(
            temporaryFolder.newFolder("rolling-oos-evaluations")
        )
        val result = RollingForecastOosEvaluationUseCase(
            EvaluateForecastAgainstCanonicalDrawUseCase(),
            store
        ).execute(request())

        assertTrue(result is RollingForecastOosResult.COMPLETED)
        val summary = (result as RollingForecastOosResult.COMPLETED).summary
        assertEquals(2, summary.forecastCount)
        assertEquals(2, summary.ticketBudgetPerDraw)
        assertEquals(4, summary.evaluatedTicketCount)
        assertEquals(3.0, summary.averageMainHitsPerTicket!!, 0.0)
        assertEquals(0.8, summary.averageBaselineMainHitsPerTicket!!, 1e-12)
        assertEquals("DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED", summary.certificationStatus)
        assertEquals(
            P6OosStatisticalStatus.INSUFFICIENT_SAMPLE,
            summary.statisticalDiagnostics!!.status
        )
        assertEquals(2, summary.statisticalDiagnostics.sampleCount)
        assertEquals(2, store.readAll().size)
    }

    @Test
    fun missingActualBlocksWholeBatchBeforeAnyEvaluationIsPersisted() {
        val store = FileForecastEvaluationRepository(
            temporaryFolder.newFolder("missing-actual-oos")
        )
        val result = RollingForecastOosEvaluationUseCase(
            EvaluateForecastAgainstCanonicalDrawUseCase(),
            store
        ).execute(request(draws = actuals().take(1)))

        assertTrue(result is RollingForecastOosResult.REJECTED)
        assertTrue(store.readAll().isEmpty())
    }

    @Test
    fun mixedModelVersionIsRejectedBeforeEvaluation() {
        val original = forecasts()
        val altered = ForecastReceiptCodec.create(
            ForecastReceiptRequest(
                forecastRunId = "mega-oos-003",
                forecastCreatedAt = Instant.parse("2026-12-08T12:00:00Z"),
                productId = "MEGA_6_45",
                drawSlot = "EVENING",
                targetDrawDate = LocalDate.of(2026, 12, 9),
                targetDrawId = "mega-2026-12-09",
                targetDrawAt = end,
                inputCutoffAt = freeze,
                inputSnapshotId = sha("snapshot-mixed"),
                historyFingerprint = sha("history-mixed"),
                featureArtifactId = null,
                featureSchemaId = null,
                predictorId = "audited-predictor",
                predictorVersion = "1.0.0",
                modelVersion = "challenger-002",
                scorePolicyVersion = "score-v1",
                ticketBudget = 2,
                candidates = original.last().candidates
            )
        )
        val store = FileForecastEvaluationRepository(
            temporaryFolder.newFolder("mixed-model-oos")
        )
        val result = RollingForecastOosEvaluationUseCase(
            EvaluateForecastAgainstCanonicalDrawUseCase(),
            store
        ).execute(request(receipts = listOf(original.first(), altered)))
        assertTrue(result is RollingForecastOosResult.REJECTED)
        assertTrue(store.readAll().isEmpty())
    }
}
