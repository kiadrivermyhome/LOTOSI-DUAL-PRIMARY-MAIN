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
    private data class G3Fixture(
        val forecast: ThreeDigitTopTenForecastReceipt,
        val actual: CanonicalDrawHistoryRecord,
        val evaluation: ForecastEvaluationReceipt,
        val evaluatedAt: Instant
    )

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
            targetDrawId = "01597",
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
            "01597",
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

    private class G3ForecastStore(
        private val rows: List<ThreeDigitTopTenForecastReadResult>
    ) : ThreeDigitTopTenForecastStore {
        override fun append(receipt: ThreeDigitTopTenForecastReceipt) =
            ThreeDigitTopTenForecastWriteResult.REJECTED("read-only test store")
        override fun read(forecastRunId: String) =
            rows.filterIsInstance<ThreeDigitTopTenForecastReadResult.Valid>()
                .singleOrNull { it.receipt.forecastRunId == forecastRunId }?.receipt
        override fun readAll() = rows
    }

    private class MutableEvaluationStore : ForecastEvaluationStore {
        private val rows = mutableListOf<ForecastEvaluationReadResult>()
        override fun append(receipt: ForecastEvaluationReceipt): ForecastEvaluationWriteResult {
            val error = ForecastEvaluationCodec.validate(receipt)
            if (error != null) return ForecastEvaluationWriteResult.REJECTED(error)
            val existing = rows.filterIsInstance<ForecastEvaluationReadResult.Valid>()
                .singleOrNull { it.receipt.evaluationId == receipt.evaluationId }
            if (existing != null) return ForecastEvaluationWriteResult.ALREADY_IDENTICAL
            rows += ForecastEvaluationReadResult.Valid(receipt)
            return ForecastEvaluationWriteResult.INSERTED
        }
        override fun read(evaluationId: String) =
            rows.filterIsInstance<ForecastEvaluationReadResult.Valid>()
                .singleOrNull { it.receipt.evaluationId == evaluationId }?.receipt
        override fun readAll() = rows.toList()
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
        g3ForecastRows: List<ThreeDigitTopTenForecastReadResult> = emptyList(),
        actualRows: List<CanonicalDrawHistoryRecord> = listOf(actual()),
        cutoff: Instant = strictCutoff
    ) = InspectFeedbackReplayDatasetUseCase(
        forecastStore = ForecastStore(forecastRows),
        g3ForecastStore = G3ForecastStore(g3ForecastRows),
        evaluationStore = EvaluationStore(evaluationRows),
        canonicalHistory = HistoryReader(actualRows)
    ).execute(cutoff)



    private data class G3Target(
        val date: LocalDate,
        val key: ThreeDigitTargetSessionKey,
        val window: ThreeDigitTargetSessionWindow
    )

    private fun g3Target(): G3Target {
        val product = LotteryProduct.MAX_3D
        val slot = product.drawSlots.single { it.slotId == "EVENING" }
        val date = generateSequence(LocalDate.of(2026, 12, 6)) { it.plusDays(1) }
            .first { product.isScheduled(it.dayOfWeek, slot.slotId) }
        val key = ThreeDigitTargetSessionKeyCodec.create(product.productId, date, slot.slotId)
        return G3Target(date, key, ThreeDigitTargetSessionKeyCodec.window(key))
    }

    private fun g3SpecialForecast(target: G3Target, runToken: String = "feedback-g3-001"): ThreeDigitTopTenForecastReceipt {
        val ranking = (0 until 1000).map { index ->
            ThreeDigitProspectiveShadowCandidate(
                code = index.toString().padStart(3, '0'),
                score = 0.0,
                totalOccurrenceCount = if (index < 240) 1 else 0,
                recent100OccurrenceCount = if (index < 200) 1 else 0
            )
        }
        val methods = listOf("ALL_HISTORY", "RECENT_100", "BLEND_60_40", "ADAPTIVE").map { id ->
            val full = ranking.map { candidate ->
                val overallRate = candidate.totalOccurrenceCount / 120.0
                val recentRate = candidate.recent100OccurrenceCount / 100.0
                val score = when (id) {
                    "ALL_HISTORY" -> overallRate
                    "RECENT_100" -> recentRate
                    "BLEND_60_40" -> 0.60 * overallRate + 0.40 * recentRate
                    else -> 0.30 * overallRate + 0.30 * recentRate +
                        0.40 * (0.60 * overallRate + 0.40 * recentRate)
                }
                candidate.copy(score = score)
            }.sortedWith(
                compareByDescending<ThreeDigitProspectiveShadowCandidate> { it.score }
                    .thenByDescending { it.totalOccurrenceCount }
                    .thenBy { it.code.toInt() }
            )
            ThreeDigitProspectiveShadowMethod(
                methodId = id,
                legacyLabel = id,
                candidates = full.take(10),
                completeRanking = full
            )
        }
        val output = ThreeDigitProspectiveShadowOutput(
            mode = "SHADOW",
            predictorId = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_ID,
            predictorVersion = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_VERSION,
            productId = target.key.productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(target.key.productId)).poolId,
            drawSlot = target.key.drawSlot,
            inputSnapshotId = sha("g3-feedback-snapshot"),
            historyFingerprint = sha("g3-feedback-history"),
            inputCutoffAt = target.window.windowStartAt.minusSeconds(120),
            sourceLatestDrawId = "prior-g3-draw",
            sourceLatestDrawAt = target.window.windowStartAt.minusSeconds(86_400),
            trainingDrawCount = 120,
            developmentTargetCount = 12,
            developmentMethodHits = listOf(5, 6, 7),
            adaptiveMethodWeights = listOf(0.3, 0.3, 0.4),
            methods = methods
        )
        return ThreeDigitTopTenForecastFactory.fromSpecialSession(
            output,
            ThreeDigitTopTenSessionForecastContext(
                runToken = runToken,
                forecastCreatedAt = target.window.windowStartAt.minusSeconds(60),
                targetSessionKey = target.key
            )
        )
    }

    private fun g3Actual(
        target: G3Target,
        evidence: Map<String, String> = mapOf(
            PrimarySource.XSKT_COM_VN.name to sha("g3-xskt"),
            PrimarySource.MINH_CHINH.name to sha("g3-minhchinh")
        ),
        drawId: String = if (target.key.productId == "MAX_3D") "01166" else "00813"
    ): CanonicalDrawHistoryRecord {
        val productId = target.key.productId
        val actualAt = target.window.windowStartAt.plusSeconds(60)
        return CanonicalDrawHistoryRecord(
            identity = DrawIdentity(
                productId,
                drawId,
                actualAt,
                target.key.drawSlot
            ),
            poolId = requireNotNull(LotteryDataPool.forProduct(productId)).poolId,
            payload = LotteryResultPayload.ThreeDigitDraw(
                productId,
                mapOf(
                    "SPECIAL" to listOf("998", "999"),
                    "FIRST" to listOf("001", "012", "013", "014"),
                    "SECOND" to listOf("020", "021", "022", "023", "024", "025"),
                    "THIRD" to listOf("030", "031", "032", "033", "034", "035", "036", "037")
                )
            ),
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = evidence
        )
    }

    private fun buildG3Fixture(
        evaluationEvidence: Map<String, String>? = null
    ): G3Fixture {
        val target = g3Target()
        val forecast = g3SpecialForecast(target)
        val actual = g3Actual(
            target,
            evaluationEvidence ?: mapOf(
                PrimarySource.XSKT_COM_VN.name to sha("g3-xskt"),
                PrimarySource.MINH_CHINH.name to sha("g3-minhchinh")
            )
        )
        val forecastStore = G3ForecastStore(
            listOf(ThreeDigitTopTenForecastReadResult.Valid(forecast))
        )
        val evaluationStore = MutableEvaluationStore()
        val evaluatedAt = actual.identity.drawAt.plusSeconds(600)
        val result = EvaluateThreeDigitTopTenForecastUseCase(
            forecastStore,
            evaluationStore,
            HistoryReader(listOf(actual))
        ).execute(
            forecast.forecastRunId,
            actual,
            "evaluation-v1",
            evaluatedAt
        )
        assertTrue(result is ThreeDigitTopTenEvaluationResult.SCORED)
        return G3Fixture(
            forecast = forecast,
            actual = actual,
            evaluation = (result as ThreeDigitTopTenEvaluationResult.SCORED).receipt,
            evaluatedAt = evaluatedAt
        )
    }

    @Test
    fun joinsTypedG3SessionForecastToSharedEvaluationAndExactCanonicalTrueActual() {
        val fixture = buildG3Fixture()
        val report = run(
            forecastRows = emptyList(),
            evaluationRows = listOf(ForecastEvaluationReadResult.Valid(fixture.evaluation)),
            g3ForecastRows = listOf(ThreeDigitTopTenForecastReadResult.Valid(fixture.forecast)),
            actualRows = listOf(fixture.actual),
            cutoff = fixture.evaluatedAt.plusMillis(1)
        )

        assertEquals(0, report.eligibleSampleCount)
        assertEquals(1, report.typedG3EvaluationCount)
        assertEquals(1, report.eligibleG3SampleCount)
        assertEquals(1, report.g3Samples.size)
        assertEquals(fixture.forecast.receiptSha256,
            report.g3Samples.single().evaluation.forecastReceiptSha256)
        assertEquals(ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
            report.g3Samples.single().evaluation.threeDigitTopTenDiagnostics?.scope)
        assertEquals(fixture.actual.identity,
            report.g3Samples.single().canonicalActual.identity)
        assertEquals(setOf("998", "999"),
            report.g3Samples.single().evaluation.threeDigitTopTenDiagnostics
                ?.methodDetails?.first()?.missedActuals?.map { it.code }?.toSet())
        assertEquals(0, report.g3LineageMismatchCount)
        assertEquals(0, report.missingG3CanonicalActualCount)
    }

    @Test
    fun rejectsTypedG3ReplayAtStrictCutoffAndWhenCanonicalEvidenceDiffers() {
        val fixture = buildG3Fixture()
        val forecastRows = listOf(ThreeDigitTopTenForecastReadResult.Valid(fixture.forecast))
        val evaluationRows = listOf(ForecastEvaluationReadResult.Valid(fixture.evaluation))
        val cutoffReport = run(
            forecastRows = emptyList(),
            evaluationRows = evaluationRows,
            g3ForecastRows = forecastRows,
            actualRows = listOf(fixture.actual),
            cutoff = fixture.evaluatedAt
        )
        assertEquals(0, cutoffReport.eligibleG3SampleCount)
        assertEquals(1, cutoffReport.afterCutoffG3Count)

        val canonicalEvidenceDifferent = g3Actual(
            g3Target(),
            mapOf(
                PrimarySource.XSKT_COM_VN.name to sha("canonical-other-xskt"),
                PrimarySource.MINH_CHINH.name to sha("canonical-other-minhchinh")
            )
        )
        val evidenceReport = run(
            forecastRows = emptyList(),
            evaluationRows = evaluationRows,
            g3ForecastRows = forecastRows,
            actualRows = listOf(canonicalEvidenceDifferent),
            cutoff = fixture.evaluatedAt.plusMillis(1)
        )
        assertEquals(0, evidenceReport.eligibleG3SampleCount)
        assertEquals(1, evidenceReport.g3LineageMismatchCount)
    }

    @Test
    fun rejectsTypedG3EvaluationWhoseRehashedExplanationDoesNotMatchFrozenRanking() {
        val fixture = buildG3Fixture()
        val originalDiagnostics = requireNotNull(fixture.evaluation.threeDigitTopTenDiagnostics)
        val changedMethod = originalDiagnostics.methodDetails.first().let { method ->
            method.copy(
                codeExplanations = method.codeExplanations.mapIndexed { index, explanation ->
                    if (index == 0) {
                        val substitutedScore = explanation.preDrawScore + 0.125
                        explanation.copy(
                            preDrawScore = substitutedScore,
                            components = explanation.components.copy(
                                reconstructedScore = substitutedScore
                            )
                        )
                    } else {
                        explanation
                    }
                }
            )
        }
        val alteredDiagnostics = originalDiagnostics.copy(
            methodDetails = listOf(changedMethod) + originalDiagnostics.methodDetails.drop(1)
        )
        val rehashedEvaluation = ForecastEvaluationCodec.withIdentity(
            fixture.evaluation.copy(
                evaluationId = "",
                threeDigitTopTenDiagnostics = alteredDiagnostics
            )
        )
        assertEquals(null, ForecastEvaluationCodec.validate(rehashedEvaluation))

        val report = run(
            forecastRows = emptyList(),
            evaluationRows = listOf(ForecastEvaluationReadResult.Valid(rehashedEvaluation)),
            g3ForecastRows = listOf(ThreeDigitTopTenForecastReadResult.Valid(fixture.forecast)),
            actualRows = listOf(fixture.actual),
            cutoff = fixture.evaluatedAt.plusMillis(1)
        )
        assertEquals(0, report.eligibleG3SampleCount)
        assertEquals(1, report.g3LineageMismatchCount)
    }

    @Test
    fun rejectsDuplicateTypedG3ForecastRunIdsWithoutSelectingOneReceipt() {
        val fixture = buildG3Fixture()
        val target = g3Target()
        // Build another valid content-addressed receipt with the same run ID
        // but a different snapshot lineage.
        val alternate = run {
            val outputForecast = g3SpecialForecast(target)
            val output = ThreeDigitProspectiveShadowOutput(
                mode = "SHADOW",
                predictorId = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_ID,
                predictorVersion = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_VERSION,
                productId = target.key.productId,
                poolId = requireNotNull(LotteryDataPool.forProduct(target.key.productId)).poolId,
                drawSlot = target.key.drawSlot,
                inputSnapshotId = sha("alternate-g3-feedback-snapshot"),
                historyFingerprint = sha("alternate-g3-feedback-history"),
                inputCutoffAt = target.window.windowStartAt.minusSeconds(120),
                sourceLatestDrawId = "prior-g3-draw",
                sourceLatestDrawAt = target.window.windowStartAt.minusSeconds(86_400),
                trainingDrawCount = 120,
                developmentTargetCount = 12,
                developmentMethodHits = listOf(5, 6, 7),
                adaptiveMethodWeights = listOf(0.3, 0.3, 0.4),
                methods = outputForecast.methods.map { method ->
                    val ranked = method.completeRanking.map { candidate ->
                        ThreeDigitProspectiveShadowCandidate(
                            candidate.code, candidate.score,
                            candidate.totalOccurrenceCount, requireNotNull(candidate.recent100OccurrenceCount)
                        )
                    }
                    ThreeDigitProspectiveShadowMethod(
                        method.methodId, method.label,
                        ranked.take(10), ranked
                    )
                }
            )
            ThreeDigitTopTenForecastFactory.fromSpecialSession(
                output,
                ThreeDigitTopTenSessionForecastContext(
                    runToken = "feedback-g3-001",
                    forecastCreatedAt = target.window.windowStartAt.minusSeconds(60),
                    targetSessionKey = target.key
                )
            )
        }
        assertTrue(ThreeDigitTopTenForecastReceiptCodec.validate(alternate) == null)
        val report = run(
            forecastRows = emptyList(),
            evaluationRows = listOf(ForecastEvaluationReadResult.Valid(fixture.evaluation)),
            g3ForecastRows = listOf(
                ThreeDigitTopTenForecastReadResult.Valid(fixture.forecast),
                ThreeDigitTopTenForecastReadResult.Valid(alternate)
            ),
            actualRows = listOf(fixture.actual),
            cutoff = fixture.evaluatedAt.plusMillis(1)
        )

        assertEquals(1, report.duplicateG3ForecastRunIdCount)
        assertEquals(0, report.eligibleG3SampleCount)
        assertEquals(1, report.g3LineageMismatchCount)
    }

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
        assertEquals("01597", report.samples.single().canonicalActual.identity.drawId)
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
