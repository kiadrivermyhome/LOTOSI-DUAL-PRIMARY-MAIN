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
        "01597",
        targetAt,
        "EVENING"
    )
    private val actualPayload = LotteryResultPayload.NumberDraw(
        "MEGA_6_45",
        listOf("1", "7", "13", "19", "25", "31")
    )

    private fun forecast(targetDrawId: String = identity.drawId) = ForecastReceiptCodec.create(
        ForecastReceiptRequest(
            forecastRunId = "mega-forecast-20261205-001",
            forecastCreatedAt = Instant.parse("2026-12-05T12:00:00Z"),
            productId = "MEGA_6_45",
            drawSlot = "EVENING",
            targetDrawDate = LocalDate.of(2026, 12, 6),
            targetDrawId = targetDrawId,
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
    fun invalidCanonicalActualMãKỳReturnsRejectedWithoutThrowing() {
        val invalidActual = actual(drawIdentity = identity.copy(drawId = "not-an-official-id"))

        val result = EvaluateForecastAgainstCanonicalDrawUseCase().execute(
            forecast(),
            invalidActual,
            "oos-eval-v1",
            Instant.parse("2026-12-06T13:00:00Z")
        )

        assertTrue(result is ForecastEvaluationResult.REJECTED)
        assertTrue((result as ForecastEvaluationResult.REJECTED).reason.contains("official mã kỳ"))
    }

    @Test
    fun forecastWithDisplayedMãKỳResolvesCanonicalActualWithDifferentPadding() {
        val displayedForecast = forecast("#01597")
        val rawActualIdentity = identity.copy(drawId = "1597")

        val result = EvaluateForecastAgainstCanonicalDrawUseCase().execute(
            displayedForecast,
            actual(drawIdentity = rawActualIdentity),
            "oos-eval-v1",
            Instant.parse("2026-12-06T13:00:00Z")
        )

        assertTrue(result is ForecastEvaluationResult.SCORED)
        assertEquals("01597", displayedForecast.targetDrawId)
        assertEquals("01597", (result as ForecastEvaluationResult.SCORED).receipt.actualIdentity.drawId)
    }

    @Test
    fun powerMainOnlyForecastEvaluatesMainHitsAndLeavesJackpotTwoUnpredicted() {
        val targetAt = Instant.parse("2026-12-08T11:00:00Z")
        val targetId = "01435"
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
    fun lottoFiveMainNumbersAndBonusAreScoredSeparatelyAgainstMainHypergeometricBaseline() {
        val targetAt = Instant.parse("2026-12-08T06:00:00Z") // 13:00 Asia/Ho_Chi_Minh
        val targetDate = LocalDate.of(2026, 12, 8)
        val targetId = "01055"
        val lottoForecast = ForecastReceiptCodec.create(
            ForecastReceiptRequest(
                forecastRunId = "lotto-day-forecast-20261208-001",
                forecastCreatedAt = Instant.parse("2026-12-08T05:00:00Z"),
                productId = "LOTTO_5_35",
                drawSlot = "DAY_13",
                targetDrawDate = targetDate,
                targetDrawId = targetId,
                targetDrawAt = targetAt,
                inputCutoffAt = Instant.parse("2026-12-08T04:55:00Z"),
                inputSnapshotId = sha("lotto-day-snapshot"),
                historyFingerprint = sha("lotto-day-history"),
                featureArtifactId = null,
                featureSchemaId = null,
                predictorId = "lotto-five-main-pending",
                predictorVersion = "contract-test-v1",
                modelVersion = "lotto-model-contract-v1",
                scorePolicyVersion = "lotto-main-bonus-separate-v1",
                ticketBudget = 1,
                candidates = listOf(
                    ForecastCandidate(
                        rank = 1,
                        score = 0.75,
                        payload = LotteryResultPayload.NumberDraw(
                            "LOTTO_5_35",
                            listOf("1", "2", "3", "4", "5"),
                            specialNumber = "7"
                        )
                    )
                )
            )
        )
        val actualPayload = LotteryResultPayload.NumberDraw(
            "LOTTO_5_35",
            listOf("1", "6", "12", "18", "24"),
            specialNumber = "7"
        )
        val actual = CanonicalDrawHistoryRecord(
            identity = DrawIdentity("LOTTO_5_35", targetId, targetAt, "DAY_13"),
            poolId = LotteryDataPool.LOTTO_POOL.poolId,
            payload = actualPayload,
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = mapOf(
                PrimarySource.XSKT_COM_VN.name to sha("lotto-xskt-day"),
                PrimarySource.MINH_CHINH.name to sha("lotto-minhchinh-day")
            )
        )

        val result = EvaluateForecastAgainstCanonicalDrawUseCase().execute(
            lottoForecast,
            actual,
            "lotto-eval-v1",
            Instant.parse("2026-12-08T07:00:00Z")
        )

        assertTrue(result is ForecastEvaluationResult.SCORED)
        val receipt = (result as ForecastEvaluationResult.SCORED).receipt
        val ticket = receipt.tickets.single()
        assertEquals(1, ticket.mainHitCount)
        assertEquals(0.2, ticket.mainHitRate!!, 0.0)
        assertEquals(listOf("1"), ticket.matchedMainNumbers)
        assertEquals(listOf("2", "3", "4", "5"), ticket.falsePositiveMainNumbers)
        assertEquals(listOf("6", "12", "18", "24"), ticket.missedMainNumbers)
        assertEquals(true, ticket.specialMatched)
        assertEquals(35, receipt.baseline!!.populationSize)
        assertEquals(5, receipt.baseline!!.predictedNumberCount)
        assertEquals(5, receipt.baseline!!.actualNumberCount)
        assertEquals(25.0 / 35.0, receipt.baseline!!.expectedHits, 1e-12)
        assertEquals(1.0, receipt.baseline!!.probabilitiesByHitCount.values.sum(), 1e-12)

        val decoded = ForecastEvaluationCodec.decode(ForecastEvaluationCodec.encode(receipt))
        assertEquals(receipt.evaluationId, decoded.evaluationId)
        assertEquals(1, decoded.tickets.single().mainHitCount)
        assertEquals(true, decoded.tickets.single().specialMatched)
        assertEquals(receipt.baseline, decoded.baseline)
    }

    @Test
    fun lottoForecastEvaluationRejectsActualFromTheOtherSession() {
        val targetAt = Instant.parse("2026-12-08T06:00:00Z")
        val targetDate = LocalDate.of(2026, 12, 8)
        val targetId = "01056"
        val lottoForecast = ForecastReceiptCodec.create(
            ForecastReceiptRequest(
                forecastRunId = "lotto-day-forecast-20261208-002",
                forecastCreatedAt = Instant.parse("2026-12-08T05:00:00Z"),
                productId = "LOTTO_5_35",
                drawSlot = "DAY_13",
                targetDrawDate = targetDate,
                targetDrawId = targetId,
                targetDrawAt = targetAt,
                inputCutoffAt = Instant.parse("2026-12-08T04:55:00Z"),
                inputSnapshotId = sha("lotto-slot-snapshot"),
                historyFingerprint = sha("lotto-slot-history"),
                featureArtifactId = null,
                featureSchemaId = null,
                predictorId = "lotto-five-main-pending",
                predictorVersion = "contract-test-v1",
                modelVersion = "lotto-model-contract-v1",
                scorePolicyVersion = "lotto-main-bonus-separate-v1",
                ticketBudget = 1,
                candidates = listOf(
                    ForecastCandidate(
                        1,
                        0.5,
                        LotteryResultPayload.NumberDraw(
                            "LOTTO_5_35",
                            listOf("1", "2", "3", "4", "5"),
                            specialNumber = "7"
                        )
                    )
                )
            )
        )
        val otherSessionActual = CanonicalDrawHistoryRecord(
            identity = DrawIdentity("LOTTO_5_35", targetId, targetAt, "NIGHT_21"),
            poolId = LotteryDataPool.LOTTO_POOL.poolId,
            payload = LotteryResultPayload.NumberDraw(
                "LOTTO_5_35",
                listOf("1", "6", "12", "18", "24"),
                specialNumber = "7"
            ),
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = mapOf(
                PrimarySource.XSKT_COM_VN.name to sha("lotto-xskt-other-session"),
                PrimarySource.MINH_CHINH.name to sha("lotto-minhchinh-other-session")
            )
        )

        val result = EvaluateForecastAgainstCanonicalDrawUseCase().execute(
            lottoForecast,
            otherSessionActual,
            "lotto-eval-v1",
            Instant.parse("2026-12-08T07:00:00Z")
        )

        assertTrue(result is ForecastEvaluationResult.REJECTED)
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
