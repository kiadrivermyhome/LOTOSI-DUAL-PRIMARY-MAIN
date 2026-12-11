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

    private fun megaTargetDrawId(date: LocalDate): String = date.toEpochDay().toString()

    private fun lottoTargetDrawId(date: LocalDate, slotId: String): String =
        (date.toEpochDay() * 2L + if (slotId == "DAY_13") 1L else 2L).toString()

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
                targetDrawId = megaTargetDrawId(date),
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
            megaTargetDrawId(date),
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

    private fun lottoReceipt(
        date: LocalDate,
        slotId: String,
        runId: String,
        candidateNumbers: List<String>,
        bonus: String
    ): ForecastReceipt {
        val slot = LotteryProduct.LOTTO_5_35.drawSlots.single { it.slotId == slotId }
        val targetAt = date.atTime(slot.windowStart).atZone(zone).toInstant()
        val forecastAt = targetAt.minusSeconds(3_600)
        return ForecastReceiptCodec.create(
            ForecastReceiptRequest(
                forecastRunId = runId,
                forecastCreatedAt = forecastAt,
                productId = "LOTTO_5_35",
                drawSlot = slotId,
                targetDrawDate = date,
                targetDrawId = lottoTargetDrawId(date, slotId),
                targetDrawAt = targetAt,
                inputCutoffAt = freeze,
                inputSnapshotId = sha("lotto-all-sessions-snapshot"),
                historyFingerprint = sha("lotto-all-sessions-history"),
                featureArtifactId = null,
                featureSchemaId = null,
                predictorId = "lotto-shadow-contract-test",
                predictorVersion = "contract-test-v1",
                modelVersion = "ai-lotto-shadow-v1",
                scorePolicyVersion = "lotto-main-bonus-separate-v1",
                ticketBudget = 1,
                candidates = listOf(
                    ForecastCandidate(
                        1,
                        0.75,
                        LotteryResultPayload.NumberDraw(
                            "LOTTO_5_35",
                            candidateNumbers,
                            specialNumber = bonus
                        )
                    )
                )
            )
        )
    }

    private fun lottoActual(
        date: LocalDate,
        slotId: String,
        mainNumbers: List<String>,
        bonus: String
    ): CanonicalDrawHistoryRecord {
        val slot = LotteryProduct.LOTTO_5_35.drawSlots.single { it.slotId == slotId }
        return CanonicalDrawHistoryRecord(
            identity = DrawIdentity(
                "LOTTO_5_35",
                lottoTargetDrawId(date, slotId),
                date.atTime(slot.windowStart).atZone(zone).toInstant(),
                slotId
            ),
            poolId = LotteryDataPool.LOTTO_POOL.poolId,
            payload = LotteryResultPayload.NumberDraw(
                "LOTTO_5_35",
                mainNumbers,
                specialNumber = bonus
            ),
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = mapOf(
                PrimarySource.XSKT_COM_VN.name to sha("xskt:$date:$slotId"),
                PrimarySource.MINH_CHINH.name to sha("minhchinh:$date:$slotId")
            )
        )
    }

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
    fun lottoOosCombinesBothTargetSessionsUnderOneAllSessionsModelTrack() {
        val date = LocalDate.of(2026, 12, 6)
        val receipts = listOf(
            lottoReceipt(
                date, "DAY_13", "lotto-oos-day-001",
                listOf("1", "2", "3", "4", "5"), "7"
            ),
            lottoReceipt(
                date, "NIGHT_21", "lotto-oos-night-001",
                listOf("6", "7", "8", "9", "10"), "11"
            )
        )
        val actuals = listOf(
            lottoActual(date, "DAY_13", listOf("1", "6", "12", "18", "24"), "7"),
            lottoActual(date, "NIGHT_21", listOf("6", "13", "19", "25", "31"), "12")
        )
        val store = FileForecastEvaluationRepository(
            temporaryFolder.newFolder("lotto-all-sessions-oos")
        )
        val request = RollingForecastOosEvaluationRequest(
            forecastReceipts = receipts,
            canonicalActuals = actuals,
            trainingFreezeAt = freeze,
            oosStartAt = Instant.parse("2026-12-06T06:00:00Z"),
            oosEndAt = Instant.parse("2026-12-06T14:00:00Z"),
            evaluatedAt = Instant.parse("2026-12-06T15:00:00Z"),
            evaluationVersion = "lotto-rolling-oos-v1"
        )

        val result = RollingForecastOosEvaluationUseCase(
            EvaluateForecastAgainstCanonicalDrawUseCase(),
            store
        ).execute(request)

        assertTrue(result is RollingForecastOosResult.COMPLETED)
        val completed = result as RollingForecastOosResult.COMPLETED
        assertEquals("LOTTO_5_35", completed.summary.productId)
        assertEquals(DatasetSnapshotScope.ALL_SESSIONS, completed.summary.drawSlot)
        assertEquals(2, completed.summary.forecastCount)
        assertEquals(1, completed.summary.ticketBudgetPerDraw)
        assertEquals(2, completed.summary.evaluatedTicketCount)
        assertEquals(1.0, completed.summary.averageMainHitsPerTicket!!, 0.0)
        assertEquals(25.0 / 35.0, completed.summary.averageBaselineMainHitsPerTicket!!, 1e-12)
        assertEquals(0.5, completed.summary.averageBonusHitRate!!, 0.0)
        assertEquals(1.0 / 12.0, completed.summary.averageBonusBaselineHitRate!!, 1e-12)
        assertEquals(
            listOf("DAY_13", "NIGHT_21"),
            completed.evaluations.map { it.actualIdentity.drawSlot }
        )
        assertEquals(2, store.readAll().size)
    }

    @Test
    fun lottoOosRejectsActualFromWrongSessionAndPersistsNothing() {
        val date = LocalDate.of(2026, 12, 6)
        val receipts = listOf(
            lottoReceipt(
                date, "DAY_13", "lotto-oos-day-wrong-session",
                listOf("1", "2", "3", "4", "5"), "7"
            ),
            lottoReceipt(
                date, "NIGHT_21", "lotto-oos-night-wrong-session",
                listOf("6", "7", "8", "9", "10"), "11"
            )
        )
        val dayActual = lottoActual(
            date, "DAY_13", listOf("1", "6", "12", "18", "24"), "7"
        )
        val nightActual = lottoActual(
            date, "NIGHT_21", listOf("6", "13", "19", "25", "31"), "12"
        )
        val wrongSessionDayActual = dayActual.copy(
            identity = dayActual.identity.copy(drawSlot = "NIGHT_21")
        )
        val store = FileForecastEvaluationRepository(
            temporaryFolder.newFolder("lotto-wrong-session-oos")
        )
        val request = RollingForecastOosEvaluationRequest(
            forecastReceipts = receipts,
            canonicalActuals = listOf(wrongSessionDayActual, nightActual),
            trainingFreezeAt = freeze,
            oosStartAt = Instant.parse("2026-12-06T06:00:00Z"),
            oosEndAt = Instant.parse("2026-12-06T14:00:00Z"),
            evaluatedAt = Instant.parse("2026-12-06T15:00:00Z"),
            evaluationVersion = "lotto-rolling-oos-v1"
        )

        val result = RollingForecastOosEvaluationUseCase(
            EvaluateForecastAgainstCanonicalDrawUseCase(),
            store
        ).execute(request)

        assertTrue(result is RollingForecastOosResult.REJECTED)
        assertTrue(store.readAll().isEmpty())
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
                targetDrawId = megaTargetDrawId(LocalDate.of(2026, 12, 9)),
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
