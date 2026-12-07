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

class ForecastEvaluationUseCaseTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun sha(value: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private val targetAt = Instant.parse("2026-12-06T11:00:00Z")
    private val identity = DrawIdentity(
        "MEGA_6_45",
        "mega-20261206-001",
        targetAt,
        "EVENING"
    )
    private val actualPayload = LotteryResultPayload.NumberDraw(
        "MEGA_6_45",
        listOf("1", "7", "13", "19", "25", "31")
    )

    private fun forecast() = ForecastReceiptCodec.create(
        ForecastReceiptRequest(
            forecastRunId = "mega-forecast-20261205-001",
            forecastCreatedAt = Instant.parse("2026-12-05T12:00:00Z"),
            productId = "MEGA_6_45",
            drawSlot = "EVENING",
            targetDrawDate = LocalDate.of(2026, 12, 6),
            targetDrawId = identity.drawId,
            targetDrawAt = targetAt,
            inputCutoffAt = Instant.parse("2026-12-05T11:30:00Z"),
            inputSnapshotId = sha("snapshot"),
            historyFingerprint = sha("history"),
            featureArtifactId = null,
            featureSchemaId = null,
            predictorId = "test-predictor",
            predictorVersion = "test-v1",
            modelVersion = "model-v1",
            scorePolicyVersion = "score-v1",
            ticketBudget = 2,
            candidates = listOf(
                ForecastCandidate(
                    1, 0.8,
                    LotteryResultPayload.NumberDraw(
                        "MEGA_6_45",
                        listOf("1", "7", "13", "19", "25", "31")
                    )
                ),
                ForecastCandidate(
                    2, 0.6,
                    LotteryResultPayload.NumberDraw(
                        "MEGA_6_45",
                        listOf("2", "8", "14", "20", "26", "32")
                    )
                )
            )
        )
    )

    private fun actual(
        status: String = VerificationStatus.TRUE.name,
        drawIdentity: DrawIdentity = identity
    ) = CanonicalDrawHistoryRecord(
        identity = drawIdentity,
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        payload = actualPayload,
        verificationStatus = status,
        evidenceSha256BySource = mapOf(
            PrimarySource.XSKT_COM_VN.name to sha("xskt"),
            PrimarySource.MINH_CHINH.name to sha("minhchinh")
        )
    )

    @Test
    fun exactVerifiedTargetIsScoredAndHypergeometricBaselineIsRecorded() {
        val result = EvaluateForecastAgainstCanonicalDrawUseCase().execute(
            forecast(),
            actual(),
            "oos-eval-v1",
            Instant.parse("2026-12-06T13:00:00Z")
        )
        assertTrue(result is ForecastEvaluationResult.SCORED)
        val receipt = (result as ForecastEvaluationResult.SCORED).receipt
        assertEquals(6, receipt.tickets.first().mainHitCount)
        assertEquals(1.0, receipt.tickets.first().mainHitRate!!, 0.0)
        assertEquals(0, receipt.tickets.last().mainHitCount)
        assertEquals(36.0 / 45.0, receipt.baseline!!.expectedHits, 0.0)
        assertEquals(1.0, receipt.baseline!!.probabilitiesByHitCount.values.sum(), 1e-12)
        assertEquals(receipt.actualIdentity, identity)
    }

    @Test
    fun powerMainOnlyForecastEvaluatesMainHitsAndLeavesJackpotTwoUnpredicted() {
        val targetAt = Instant.parse("2026-12-08T11:00:00Z")
        val targetId = "power-20261208-001"
        val forecast = ForecastReceiptCodec.create(
            ForecastReceiptRequest(
                forecastRunId = "power-main-only-eval-20261208-001",
                forecastCreatedAt = Instant.parse("2026-12-07T10:00:00Z"),
                productId = "POWER_6_55",
                drawSlot = "EVENING",
                targetDrawDate = LocalDate.of(2026, 12, 8),
                targetDrawId = targetId,
                targetDrawAt = targetAt,
                inputCutoffAt = Instant.parse("2026-12-07T10:00:00Z"),
                inputSnapshotId = sha("power-snapshot"),
                historyFingerprint = sha("power-history"),
                featureArtifactId = null,
                featureSchemaId = null,
                predictorId = "six.shadow.online_logistic",
                predictorVersion = "online-logistic-v1",
                modelVersion = "g2-online-logistic-v1",
                scorePolicyVersion = "hot-cold-weighted-no-replacement-v1",
                ticketBudget = 1,
                candidates = listOf(
                    ForecastCandidate(
                        1,
                        4.2,
                        LotteryResultPayload.NumberDraw(
                            "POWER_6_55",
                            listOf("1", "2", "3", "4", "5", "6"),
                            specialNumber = null
                        )
                    )
                )
            )
        )
        val actual = CanonicalDrawHistoryRecord(
            identity = DrawIdentity("POWER_6_55", targetId, targetAt, "EVENING"),
            poolId = LotteryDataPool.POWER_POOL.poolId,
            payload = LotteryResultPayload.NumberDraw(
                "POWER_6_55",
                listOf("1", "2", "3", "4", "5", "6"),
                specialNumber = "55"
            ),
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = mapOf(
                PrimarySource.XSKT_COM_VN.name to sha("power-xskt"),
                PrimarySource.MINH_CHINH.name to sha("power-minhchinh")
            )
        )

        val scored = EvaluateForecastAgainstCanonicalDrawUseCase().execute(
            forecast,
            actual,
            "power-main-only-eval-v1",
            Instant.parse("2026-12-08T13:00:00Z")
        )

        assertTrue(scored is ForecastEvaluationResult.SCORED)
        val evaluation = (scored as ForecastEvaluationResult.SCORED).receipt
        assertEquals(6, evaluation.tickets.single().mainHitCount)
        assertEquals(null, evaluation.tickets.single().specialMatched)
    }

    @Test
    fun wrongDrawIdentityAndNonTrueActualAreRejected() {
        val evaluator = EvaluateForecastAgainstCanonicalDrawUseCase()
        val wrong = actual(
            drawIdentity = identity.copy(drawId = "wrong-draw-id")
        )
        assertTrue(
            evaluator.execute(
                forecast(), wrong, "oos-eval-v1", Instant.parse("2026-12-06T13:00:00Z")
            ) is ForecastEvaluationResult.REJECTED
        )
        assertTrue(
            evaluator.execute(
                forecast(), actual(status = "PENDING"), "oos-eval-v1",
                Instant.parse("2026-12-06T13:00:00Z")
            ) is ForecastEvaluationResult.REJECTED
        )
    }

    @Test
    fun evaluationReceiptRoundTripsAndPersistsIdempotently() {
        val result = EvaluateForecastAgainstCanonicalDrawUseCase().execute(
            forecast(),
            actual(),
            "oos-eval-v1",
            Instant.parse("2026-12-06T13:00:00Z")
        ) as ForecastEvaluationResult.SCORED
        val receipt = result.receipt
        val encoded = ForecastEvaluationCodec.encode(receipt)
        val decoded = ForecastEvaluationCodec.decode(encoded)
        assertEquals(receipt.evaluationId, decoded.evaluationId)
        assertEquals(receipt.tickets, decoded.tickets)
        assertEquals(receipt.baseline, decoded.baseline)

        val repository = FileForecastEvaluationRepository(
            temporaryFolder.newFolder("forecast-evaluations")
        )
        assertEquals(
            ForecastEvaluationWriteResult.INSERTED,
            repository.append(receipt)
        )
        assertEquals(
            ForecastEvaluationWriteResult.ALREADY_IDENTICAL,
            repository.append(receipt)
        )
        assertEquals(receipt.evaluationId, repository.read(receipt.evaluationId)?.evaluationId)
    }

    @Test
    fun legacyV1EvaluationReceiptRemainsReadableAndByteStable() {
        val current = (
            EvaluateForecastAgainstCanonicalDrawUseCase().execute(
                forecast(),
                actual(),
                "oos-eval-v1",
                Instant.parse("2026-12-06T13:00:00Z")
            ) as ForecastEvaluationResult.SCORED
        ).receipt
        val legacy = ForecastEvaluationCodec.withIdentity(
            current.copy(
                evaluationId = "",
                threeDigitTopTenDiagnostics = null,
                formatVersion = 1
            )
        )
        val encoded = ForecastEvaluationCodec.encode(legacy)
        val decoded = ForecastEvaluationCodec.decode(encoded)

        assertEquals(1, decoded.formatVersion)
        assertEquals(legacy.evaluationId, decoded.evaluationId)
        assertEquals(encoded.toList(), ForecastEvaluationCodec.encode(decoded).toList())
    }
}
