package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class P6ShadowChallengerRotationPlannerTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val freezeAt = Instant.parse("2026-12-05T07:00:00Z")
    private val evaluatedAt = Instant.parse("2027-02-01T12:00:00Z")
    private val targetDates = listOf(
        LocalDate.of(2026, 12, 6), LocalDate.of(2026, 12, 9),
        LocalDate.of(2026, 12, 11), LocalDate.of(2026, 12, 13),
        LocalDate.of(2026, 12, 16), LocalDate.of(2026, 12, 18),
        LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 23),
        LocalDate.of(2026, 12, 25), LocalDate.of(2026, 12, 27),
        LocalDate.of(2026, 12, 30), LocalDate.of(2027, 1, 1)
    )
    private val actualNumbers = listOf("10", "11", "12", "13", "14", "15")

    private fun sha(value: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun candidateNumbers(hits: Int, fillerSeed: Int): List<String> {
        val selected = actualNumbers.take(hits).toMutableList()
        val available = (1..45).map(Int::toString).filter { it !in actualNumbers }
        val offset = fillerSeed % available.size
        val rotated = available.drop(offset) + available.take(offset)
        selected += rotated.take(6 - selected.size)
        return selected.sortedBy { it.toInt() }
    }

    private fun actual(index: Int): CanonicalDrawHistoryRecord {
        val identity = DrawIdentity(
            productId = "MEGA_6_45",
            drawId = (16_000 + index + 1).toString().padStart(5, '0'),
            drawAt = targetDates[index].atTime(18, 0).atZone(zone).toInstant(),
            drawSlot = "EVENING"
        )
        return CanonicalDrawHistoryRecord(
            identity = identity,
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            payload = LotteryResultPayload.NumberDraw("MEGA_6_45", actualNumbers),
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = mapOf(
                PrimarySource.XSKT_COM_VN.name to sha("xskt-" + index),
                PrimarySource.MINH_CHINH.name to sha("minhchinh-" + index)
            )
        )
    }

    private fun track(
        trackId: String,
        modelVersion: String,
        hitsForIndex: (Int) -> Pair<Int, Int>
    ): P6OosModelTrack {
        val forecasts = mutableListOf<ForecastReceipt>()
        val evaluations = mutableListOf<ForecastEvaluationReceipt>()
        val evaluator = EvaluateForecastAgainstCanonicalDrawUseCase()
        repeat(targetDates.size) { index ->
            val draw = actual(index)
            val targetAt = draw.identity.drawAt
            val (firstHits, secondHits) = hitsForIndex(index)
            val candidates = listOf(firstHits, secondHits).mapIndexed { candidateIndex, hits ->
                ForecastCandidate(
                    rank = candidateIndex + 1,
                    score = 1.0 - candidateIndex * 0.1,
                    payload = LotteryResultPayload.NumberDraw(
                        "MEGA_6_45",
                        candidateNumbers(hits, candidateIndex + index * 3)
                    )
                )
            }
            val forecast = ForecastReceiptCodec.create(
                ForecastReceiptRequest(
                    forecastRunId = trackId + "-forecast-" + (index + 1),
                    forecastCreatedAt = targetAt.minusSeconds(3_600),
                    productId = "MEGA_6_45",
                    drawSlot = "EVENING",
                    targetDrawDate = targetDates[index],
                    targetDrawId = draw.identity.drawId,
                    targetDrawAt = targetAt,
                    inputCutoffAt = freezeAt.minusSeconds(60),
                    inputSnapshotId = sha("shared-snapshot-" + index),
                    historyFingerprint = sha("shared-history-" + index),
                    featureArtifactId = null,
                    featureSchemaId = null,
                    predictorId = "rotation-test-predictor",
                    predictorVersion = "1.0.0",
                    modelVersion = modelVersion,
                    scorePolicyVersion = "score-v1",
                    ticketBudget = 2,
                    candidates = candidates
                )
            )
            val evaluated = evaluator.execute(
                forecast, draw, "rotation-evaluation-v1", evaluatedAt
            ) as ForecastEvaluationResult.SCORED
            forecasts += forecast
            evaluations += evaluated.receipt
        }
        return P6OosModelTrack(trackId, forecasts, evaluations)
    }

    private fun report(challenger: (Int) -> Pair<Int, Int>): P6PairedChampionChallengerReport {
        val champion = track("rotation-champion", "champion-v1") { 1 to 1 }
        val challengerTrack = track("rotation-challenger", "challenger-v1", challenger)
        val request = P6PairedOosComparisonRequest(
            champion = champion,
            challengers = listOf(challengerTrack),
            trainingFreezeAt = freezeAt,
            oosStartAt = targetDates.first().atTime(18, 0).atZone(zone).toInstant(),
            oosEndAt = targetDates.last().atTime(18, 0).atZone(zone).toInstant(),
            evaluatedAt = evaluatedAt,
            evaluationVersion = "rotation-evaluation-v1",
            bootstrapIterations = 10_000,
            deterministicSeed = 20261205L
        )
        val comparison = P6PairedChampionChallengerComparisonUseCase().execute(request)
            as P6PairedChampionChallengerResult.COMPLETED
        return P6PairedChampionChallengerReportCodec.withIdentity(comparison.report)
    }

    private fun policy(declaredAt: Instant = Instant.parse("2026-12-01T00:00:00Z")) =
        P6ShadowRotationPolicyCodec.create(
            P6ShadowRotationPolicyRequest(
                policyId = "p6-shadow-rotation-v1",
                declaredAt = declaredAt,
                minimumDrawCount = 10,
                minimumMeanDeltaPerTicket = 0.10,
                minimumLower95PerTicket = 0.01,
                maximumHolmAdjustedPValue = 0.05,
                minimumBootstrapIterations = 10_000
            )
        )

    @Test
    fun qualifiedChallengerProducesOnlyAReadOnlyShadowRecommendation() {
        val pairedReport = report { index ->
            when (index % 4) {
                0 -> 2 to 3
                1 -> 3 to 4
                2 -> 2 to 4
                else -> 3 to 3
            }
        }
        val result = PlanP6ShadowChallengerRotationUseCase().execute(pairedReport, policy())
        assertTrue(result is P6ShadowRotationPlanResult.READY)
        val plan = (result as P6ShadowRotationPlanResult.READY).plan
        assertEquals(P6ShadowRotationDisposition.QUALIFIED_SHADOW_CHALLENGER_AVAILABLE, plan.disposition)
        assertEquals("rotation-challenger", plan.recommendedNextChallengerTrackId)
        assertEquals("AI_MEGA", plan.modelTrainingStreamId)
        assertEquals(LOTOSIModelTrainingInputScope.PRODUCT_HISTORY, plan.modelTrainingInputScope)
        assertEquals(listOf("EVENING"), plan.modelTrainingDrawSlots)
        assertTrue(plan.candidateDecisions.single().qualified)
        assertFalse(plan.rotationExecutionEnabled)
        assertFalse(plan.trainingEnabled)
        assertFalse(plan.promotionEnabled)
        assertEquals(64, plan.planId.length)
    }

    @Test
    fun challengerThatFailsPredeclaredEffectGateLeavesBaselineOnly() {
        val pairedReport = report { 0 to 0 }
        val result = PlanP6ShadowChallengerRotationUseCase().execute(pairedReport, policy())
        assertTrue(result is P6ShadowRotationPlanResult.READY)
        val plan = (result as P6ShadowRotationPlanResult.READY).plan
        assertEquals(P6ShadowRotationDisposition.BASELINE_ONLY_NO_QUALIFIED_CHALLENGER, plan.disposition)
        assertNull(plan.recommendedNextChallengerTrackId)
        assertFalse(plan.candidateDecisions.single().qualified)
        assertTrue(plan.candidateDecisions.single().rejectionReasons.isNotEmpty())
    }

    @Test
    fun postFreezePolicyCannotBeUsedToSelectTheOosWinner() {
        val pairedReport = report { 2 to 3 }
        val postHocPolicy = policy(Instant.parse("2026-12-06T00:00:00Z"))
        val result = PlanP6ShadowChallengerRotationUseCase().execute(pairedReport, postHocPolicy)
        assertTrue(result is P6ShadowRotationPlanResult.REJECTED)
        assertTrue((result as P6ShadowRotationPlanResult.REJECTED).reason.contains("before the OOS training freeze"))
    }

    @Test
    fun tamperedPairedReportIsRejectedBeforeRotationPlanning() {
        val original = report { 2 to 3 }
        val tampered = original.copy(reportId = "0".repeat(64))
        val result = PlanP6ShadowChallengerRotationUseCase().execute(tampered, policy())
        assertTrue(result is P6ShadowRotationPlanResult.REJECTED)
        assertTrue((result as P6ShadowRotationPlanResult.REJECTED).reason.contains("integrity validation"))
    }

    @Test
    fun lottoRetainsOneAllSessionsTrainingStreamAcrossBothDailySlots() {
        val stream = LOTOSIModelRegistry.streams.single { it.productId == "LOTTO_5_35" }
        assertEquals("AI_LOTTO", stream.modelId)
        assertEquals(LOTOSIModelTrainingInputScope.ALL_SESSIONS, stream.trainingInputScope)
        assertEquals(listOf("DAY_13", "NIGHT_21"), stream.drawSlots)
        assertFalse(stream.candidateSelectionEnabled)
        assertFalse(stream.trainingEnabled)
        assertFalse(stream.promotionEnabled)
    }
}
