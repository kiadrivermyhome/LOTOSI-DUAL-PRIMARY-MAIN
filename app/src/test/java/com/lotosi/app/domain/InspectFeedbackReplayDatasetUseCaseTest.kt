package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class InspectFeedbackReplayDatasetUseCaseTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val targetDate = LocalDate.of(2026, 12, 6)
    private val targetAt = targetDate.atTime(18, 0).atZone(zone).toInstant()
    private val forecastAt = targetAt.minusSeconds(86_400)
    private val inputCutoff = forecastAt.minusSeconds(60)
    private val evaluatedAt = targetAt.plusSeconds(600)
    private val strictCutoff = evaluatedAt.plusSeconds(1)

    private fun sha(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun forecast(
        runId: String = "mega-feedback-001",
        numbers: List<String> = listOf("1", "7", "13", "19", "25", "31")
    ) = ForecastReceiptCodec.create(
        ForecastReceiptRequest(
            forecastRunId = runId,
            forecastCreatedAt = forecastAt,
            productId = "MEGA_6_45",
            drawSlot = "EVENING",
            targetDrawDate = targetDate,
            targetDrawId = "mega-2026-12-06",
            targetDrawAt = targetAt,
            inputCutoffAt = inputCutoff,
            inputSnapshotId = sha("snapshot"),
            historyFingerprint = sha("history"),
            featureArtifactId = null,
            featureSchemaId = null,
            predictorId = "six.shadow.online_logistic",
            predictorVersion = "online-logistic-v1",
            modelVersion = "shadow-v1",
            scorePolicyVersion = "source-score-v1",
            ticketBudget = 1,
            candidates = listOf(
                ForecastCandidate(
                    rank = 1,
                    score = 0.75,
                    payload = LotteryResultPayload.NumberDraw("MEGA_6_45", numbers)
                )
            )
        )
    )

    private fun actual(
        numbers: List<String> = listOf("1", "7", "13", "19", "25", "31"),
        evidence: Map<String, String> = mapOf(
            PrimarySource.XSKT_COM_VN.name to sha("xskt"),
            PrimarySource.MINH_CHINH.name to sha("minhchinh")
        )
    ) = CanonicalDrawHistoryRecord(
        identity = DrawIdentity(
            "MEGA_6_45",
            "mega-2026-12-06",
            targetAt,
            "EVENING"
        ),
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        payload = LotteryResultPayload.NumberDraw("MEGA_6_45", numbers),
        verificationStatus = VerificationStatus.TRUE.name,
        evidenceSha256BySource = evidence
    )

    private fun evaluation(
        forecast: ForecastReceipt,
        actual: CanonicalDrawHistoryRecord = actual(),
        version: String = "feedback-v1",
        at: Instant = evaluatedAt
    ): ForecastEvaluationReceipt {
        val result = EvaluateForecastAgainstCanonicalDrawUseCase().execute(
            forecast = forecast,
            actual = actual,
            evaluationVersion = version,
            evaluatedAt = at
        )
        assertTrue(result is ForecastEvaluationResult.SCORED)
        return (result as ForecastEvaluationResult.SCORED).receipt
    }

    private class ForecastStore(
        private val rows: List<ForecastReceiptReadResult>
    ) : ForecastReceiptStore {
        override fun append(receipt: ForecastReceipt) = ForecastReceiptWriteResult.REJECTED("read-only test store")
        override fun read(forecastRunId: String): ForecastReceipt? = null
        override fun readAll() = rows
    }

    private class EvaluationStore(
        private val rows: List<ForecastEvaluationReadResult>
    ) : ForecastEvaluationStore {
        override fun append(receipt: ForecastEvaluationReceipt) = ForecastEvaluationWriteResult.REJECTED("read-only test store")
        override fun read(evaluationId: String): ForecastEvaluationReceipt? = null
        override fun readAll() = rows
    }

    private class HistoryReader(
        private val rows: List<CanonicalDrawHistoryRecord>
    ) : CanonicalDrawHistoryReader {
        override fun readPoolHistory(
            poolId: String,
            fromEpochMs: Long?,
            toEpochMs: Long?,
            drawSlot: String?
        ): List<CanonicalDrawHistoryRecord> = rows.filter { row ->
            row.poolId == poolId &&
                (fromEpochMs == null || row.identity.drawAt.toEpochMilli() >= fromEpochMs) &&
                (toEpochMs == null || row.identity.drawAt.toEpochMilli() <= toEpochMs) &&
                (drawSlot == null || row.identity.drawSlot == drawSlot)
        }
    }

    private fun run(
        forecastRows: List<ForecastReceiptReadResult>,
        evaluationRows: List<ForecastEvaluationReadResult>,
        actualRows: List<CanonicalDrawHistoryRecord> = listOf(actual()),
        cutoff: Instant = strictCutoff
    ) = InspectFeedbackReplayDatasetUseCase(
        ForecastStore(forecastRows),
        EvaluationStore(evaluationRows),
        HistoryReader(actualRows)
    ).execute(cutoff)

    @Test
    fun joinsFrozenForecastEvaluationAndExactCanonicalTrueActual() {
        val frozen = forecast()
        val scored = evaluation(frozen)
        val report = run(
            listOf(ForecastReceiptReadResult.Valid(frozen)),
            listOf(ForecastEvaluationReadResult.Valid(scored))
        )

        assertEquals(1, report.eligibleSampleCount)
        assertEquals(1, report.samples.size)
        assertEquals(frozen.receiptSha256, report.samples.single().evaluation.forecastReceiptSha256)
        assertEquals("mega-2026-12-06", report.samples.single().canonicalActual.identity.drawId)
        assertEquals(0, report.lineageMismatchCount)
        assertEquals(0, report.missingCanonicalActualCount)
    }

    @Test
    fun rejectsEvaluationWhoseActualEvidenceDiffersFromCanonicalHistory() {
        val frozen = forecast()
        val scoredAgainstDifferentEvidence = evaluation(
            frozen,
            actual(evidence = mapOf(
                PrimarySource.XSKT_COM_VN.name to sha("other-xskt"),
                PrimarySource.MINH_CHINH.name to sha("other-minhchinh")
            ))
        )
        val report = run(
            listOf(ForecastReceiptReadResult.Valid(frozen)),
            listOf(ForecastEvaluationReadResult.Valid(scoredAgainstDifferentEvidence))
        )

        assertEquals(0, report.eligibleSampleCount)
        assertEquals(1, report.lineageMismatchCount)
    }

    @Test
    fun excludesRecordsAtTheStrictPriorCutoffBoundary() {
        val frozen = forecast()
        val scored = evaluation(frozen)
        val report = run(
            listOf(ForecastReceiptReadResult.Valid(frozen)),
            listOf(ForecastEvaluationReadResult.Valid(scored)),
            cutoff = evaluatedAt
        )

        assertEquals(0, report.eligibleSampleCount)
        assertEquals(1, report.afterCutoffCount)
    }

    @Test
    fun excludesConflictingEvaluationVersionsForOneForecastTarget() {
        val frozen = forecast()
        val first = evaluation(frozen, version = "feedback-v1")
        val second = evaluation(frozen, version = "feedback-v2")
        val report = run(
            listOf(ForecastReceiptReadResult.Valid(frozen)),
            listOf(
                ForecastEvaluationReadResult.Valid(first),
                ForecastEvaluationReadResult.Valid(second)
            )
        )

        assertEquals(0, report.eligibleSampleCount)
        assertEquals(2, report.duplicateEvaluationConflictCount)
    }

    @Test
    fun reportsOrphanEvaluationAndForecastWithoutLinkedEvaluation() {
        val frozen = forecast()
        val orphanForecast = forecast(runId = "unlinked-evaluation")
        val original = evaluation(orphanForecast)
        val orphan = ForecastEvaluationCodec.withIdentity(
            original.copy(
                evaluationId = "",
                forecastRunId = "missing-forecast-run",
                forecastReceiptSha256 = sha("missing-parent")
            )
        )
        val report = run(
            listOf(ForecastReceiptReadResult.Valid(frozen)),
            listOf(ForecastEvaluationReadResult.Valid(orphan))
        )

        assertEquals(1, report.orphanEvaluationCount)
        assertEquals(1, report.forecastWithoutValidEvaluationCount)
        assertEquals(0, report.eligibleSampleCount)
    }

    @Test
    fun rejectsMissingCanonicalActualAndCountsReceiptFiles() {
        val frozen = forecast()
        val scored = evaluation(frozen)
        val report = run(
            listOf(
                ForecastReceiptReadResult.Valid(frozen),
                ForecastReceiptReadResult.Invalid("bad-key", "corrupt forecast")
            ),
            listOf(
                ForecastEvaluationReadResult.Valid(scored),
                ForecastEvaluationReadResult.Invalid("bad-eval", "corrupt evaluation")
            ),
            actualRows = emptyList()
        )

        assertEquals(2, report.forecastReceiptFileCount)
        assertEquals(1, report.validForecastReceiptCount)
        assertEquals(1, report.invalidForecastReceiptCount)
        assertEquals(2, report.evaluationReceiptFileCount)
        assertEquals(1, report.validEvaluationReceiptCount)
        assertEquals(1, report.invalidEvaluationReceiptCount)
        assertEquals(1, report.missingCanonicalActualCount)
        assertEquals(0, report.eligibleSampleCount)
    }

    @Test
    fun rejectsDuplicateForecastRunIdsWithoutChoosingOne() {
        val original = forecast()
        val differentContentSameRunId = forecast(
            numbers = listOf("2", "8", "14", "20", "26", "32")
        )
        val scored = evaluation(original)
        val report = run(
            listOf(
                ForecastReceiptReadResult.Valid(original),
                ForecastReceiptReadResult.Valid(differentContentSameRunId)
            ),
            listOf(ForecastEvaluationReadResult.Valid(scored))
        )

        assertEquals(1, report.duplicateForecastRunIdCount)
        assertEquals(0, report.eligibleSampleCount)
        assertEquals(1, report.lineageMismatchCount)
    }
}
