package com.lotosi.app.domain

import com.lotosi.app.data.FileForecastEvaluationRepository
import com.lotosi.app.data.FileThreeDigitTopTenForecastRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ThreeDigitTopTenForecastUseCaseTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private data class Target(
        val date: LocalDate,
        val drawAt: Instant,
        val product: LotteryProduct
    )

    private fun target(product: LotteryProduct = LotteryProduct.MAX_3D): Target {
        val slot = product.drawSlots.single { it.slotId == "EVENING" }
        val date = generateSequence(LocalDate.of(2026, 12, 6)) { it.plusDays(1) }
            .first { product.isScheduled(it.dayOfWeek, slot.slotId) }
        return Target(
            date,
            date.atTime(slot.windowStart).atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant(),
            product
        )
    }

    private fun naturalTargetDrawId(target: Target): String =
        (50_000L + target.date.toEpochDay()).toString()

    private fun naturalSourceLatestDrawId(target: Target): String =
        (naturalTargetDrawId(target).toLong() - 1L).toString()

    private fun context(target: Target, token: String = "run-001") =
        ThreeDigitTopTenForecastContext(
            runToken = token,
            forecastCreatedAt = target.drawAt.minusSeconds(60),
            targetDrawDate = target.date,
            targetDrawId = naturalTargetDrawId(target),
            targetDrawAt = target.drawAt
        )

    private fun specialRanking(): List<ThreeDigitProspectiveShadowCandidate> =
        (0 until 1000).map { index ->
            ThreeDigitProspectiveShadowCandidate(
                code = index.toString().padStart(3, '0'),
                score = 0.0,
                totalOccurrenceCount = if (index < 240) 1 else 0,
                recent100OccurrenceCount = if (index < 200) 1 else 0
            )
        }

    private fun v32Ranking(nonUniformAt05: Boolean = false): List<ThreeDigitV32ShadowCandidate> {
        val totalDenominator = 800.0 + 1000.0
        val recent30Denominator = 100.0 + 1000.0
        val recent100Denominator = totalDenominator
        val recent300Denominator = totalDenominator
        val decayedDenominator = 560.0 + 1000.0
        return (0 until 1000).map { index ->
            val total = when {
                index < 200 -> 2
                index < 600 -> 1
                else -> 0
            }
            val recent30 = if (index < 100) 1 else 0
            val recent100 = total
            val recent300 = total
            val decayed = total * 0.7
            val overallRate = (total + 1.0) / totalDenominator
            val recent30Rate = (recent30 + 1.0) / recent30Denominator
            val recent100Rate = (recent100 + 1.0) / recent100Denominator
            val recent300Rate = (recent300 + 1.0) / recent300Denominator
            val decayedRate = (decayed + 1.0) / decayedDenominator
            val blended = 0.30 * overallRate + 0.20 * recent30Rate +
                0.20 * recent100Rate + 0.10 * recent300Rate + 0.20 * decayedRate
            val adaptive = 0.25 * overallRate + 0.35 * recent100Rate +
                0.40 * (0.60 * overallRate + 0.40 * recent100Rate)
            val score = if (nonUniformAt05) 0.50 * blended + 0.50 * adaptive else blended
            ThreeDigitV32ShadowCandidate(
                code = index.toString().padStart(3, '0'),
                score = score,
                totalCount = total,
                recent30Count = recent30,
                recent100Count = recent100,
                recent300Count = recent300,
                decayedWeight = decayed
            )
        }
    }

    private fun specialOutput(
        target: Target,
        ranking: List<ThreeDigitProspectiveShadowCandidate> = specialRanking()
    ): ThreeDigitProspectiveShadowOutput {
        val latestAt = target.drawAt.minusSeconds(86_400)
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
                    .thenBy { it.code }
            )
            ThreeDigitProspectiveShadowMethod(
                methodId = id,
                legacyLabel = id,
                candidates = full.take(10),
                completeRanking = full
            )
        }
        return ThreeDigitProspectiveShadowOutput(
            mode = "SHADOW",
            predictorId = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_ID,
            predictorVersion = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_VERSION,
            productId = target.product.productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(target.product.productId)).poolId,
            drawSlot = "EVENING",
            inputSnapshotId = sha("snapshot-" + target.product.productId),
            historyFingerprint = sha("history-" + target.product.productId),
            inputCutoffAt = target.drawAt.minusSeconds(120),
            sourceLatestDrawId = naturalSourceLatestDrawId(target),
            sourceLatestDrawAt = latestAt,
            trainingDrawCount = 120,
            developmentTargetCount = 12,
            developmentMethodHits = listOf(5, 6, 7),
            adaptiveMethodWeights = listOf(0.3, 0.3, 0.4),
            methods = methods
        )
    }

    private fun v32Output(
        target: Target,
        ranking: List<ThreeDigitV32ShadowCandidate> = v32Ranking(),
        nonUniformAt05: Boolean = false
    ): ThreeDigitV32ShadowOutput =
        ThreeDigitV32ShadowOutput(
            mode = "SHADOW",
            predictorId = ThreeDigitV32ShadowEngine.PREDICTOR_ID,
            predictorVersion = ThreeDigitV32ShadowEngine.PREDICTOR_VERSION,
            productId = target.product.productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(target.product.productId)).poolId,
            drawSlot = "EVENING",
            inputSnapshotId = sha("v32-snapshot-" + target.product.productId),
            historyFingerprint = sha("v32-history-" + target.product.productId),
            inputCutoffAt = target.drawAt.minusSeconds(120),
            trainingDrawCount = 60,
            backtestDrawCount = 8,
            methodHits = listOf(4, 5, 6),
            methodTested = listOf(8, 8, 8),
            adaptiveMethodWeights = listOf(0.25, 0.35, 0.40),
            expectedPerCode = 1.2,
            chiSquare = 1000.0,
            chiSquareDegreesOfFreedom = 999,
            chiSquareCriticalValue95 = 1074.0,
            chiSquareApplicable = true,
            nonUniformAt05 = nonUniformAt05,
            candidates = ranking.take(10),
            completeRanking = ranking
        )

    private fun actual(target: Target, verification: String = VerificationStatus.TRUE.name): CanonicalDrawHistoryRecord {
        val productId = target.product.productId
        val poolId = requireNotNull(LotteryDataPool.forProduct(productId)).poolId
        val payload = LotteryResultPayload.ThreeDigitDraw(
            productId,
            mapOf(
                "SPECIAL" to listOf("998", "999"),
                "FIRST" to listOf("001", "012", "013", "014"),
                "SECOND" to listOf("020", "021", "022", "023", "024", "025"),
                "THIRD" to listOf("030", "031", "032", "033", "034", "035", "036", "037")
            )
        )
        return CanonicalDrawHistoryRecord(
            identity = DrawIdentity(
                productId,
                naturalTargetDrawId(target),
                target.drawAt,
                "EVENING"
            ),
            poolId = poolId,
            payload = payload,
            verificationStatus = verification,
            evidenceSha256BySource = mapOf(
                "XSKT_COM_VN" to sha("xskt-" + target.date),
                "MINH_CHINH" to sha("minh-chinh-" + target.date)
            )
        )
    }

    private fun sha(value: String) =
        java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun canonicalReader(expected: CanonicalDrawHistoryRecord) =
        object : CanonicalDrawHistoryReader {
            override fun readPoolHistory(
                poolId: String,
                fromEpochMs: Long?,
                toEpochMs: Long?,
                drawSlot: String?
            ): List<CanonicalDrawHistoryRecord> = listOf(expected).filter { row ->
                row.poolId == poolId &&
                    (fromEpochMs == null || row.identity.drawAt.toEpochMilli() >= fromEpochMs) &&
                    (toEpochMs == null || row.identity.drawAt.toEpochMilli() <= toEpochMs) &&
                    (drawSlot == null || row.identity.drawSlot == drawSlot)
            }
        }

    @Test
    fun specialFactoryAndCodecPreserveTopTenAndFullZeroPaddedRanking() {
        val target = target()
        val receipt = ThreeDigitTopTenForecastFactory.fromSpecial(
            specialOutput(target),
            context(target)
        )

        assertEquals(ThreeDigitTopTenForecastScope.SPECIAL_ONLY, receipt.scope)
        assertTrue(receipt.forecastRunId.startsWith("g3.MAX_3D.SPECIAL_ONLY."))
        assertEquals(4, receipt.methods.size)
        assertEquals((0..9).map { it.toString().padStart(3, '0') },
            receipt.methods.first().topTen.map { it.code })
        assertEquals("000", receipt.methods.first().completeRanking.first().code)
        assertEquals(1000, receipt.methods.first().completeRanking.size)

        val decoded = ThreeDigitTopTenForecastReceiptCodec.decode(
            ThreeDigitTopTenForecastReceiptCodec.encode(receipt)
        )
        assertEquals(receipt.receiptSha256, decoded.receiptSha256)
        assertEquals(receipt.methods, decoded.methods)
    }

    @Test
    fun v32FactoryProducesOnePooledAdaptiveTrackAndKeepsProductsDistinct() {
        val max3d = target(LotteryProduct.MAX_3D)
        val max3dPro = target(LotteryProduct.MAX_3D_PRO)
        val v32 = ThreeDigitTopTenForecastFactory.fromV32(v32Output(max3d), context(max3d))
        val pro = ThreeDigitTopTenForecastFactory.fromV32(v32Output(max3dPro), context(max3dPro, "run-002"))

        assertEquals(ThreeDigitTopTenForecastScope.V32_ALL_PRIZES, v32.scope)
        assertEquals(listOf("ADAPTIVE_FINAL"), v32.methods.map { it.methodId })
        assertEquals(1000, v32.methods.single().completeRanking.size)
        assertTrue(v32.forecastRunId.contains("MAX_3D.V32_ALL_PRIZES"))
        assertTrue(pro.forecastRunId.contains("MAX_3D_PRO.V32_ALL_PRIZES"))
        assertFalse(v32.productId == pro.productId)
    }

    @Test
    fun specialEvaluationIgnoresOtherPrizeGroupsAndWritesSharedEvaluationOnce() {
        val target = target()
        val forecast = ThreeDigitTopTenForecastFactory.fromSpecial(specialOutput(target), context(target))
        val forecastStore = FileThreeDigitTopTenForecastRepository(temporaryFolder.newFolder("special-forecasts"))
        val evaluationStore = FileForecastEvaluationRepository(temporaryFolder.newFolder("shared-evaluations"))
        assertEquals(ThreeDigitTopTenForecastWriteResult.INSERTED, forecastStore.append(forecast))
        val canonicalActual = actual(target)
        val useCase = EvaluateThreeDigitTopTenForecastUseCase(
            forecastStore, evaluationStore, canonicalReader(canonicalActual)
        )

        val first = useCase.execute(
            forecast.forecastRunId,
            canonicalActual,
            "evaluation-v1",
            target.drawAt.plusSeconds(3600)
        ) as ThreeDigitTopTenEvaluationResult.SCORED

        assertTrue(first.methodDetails.first().matchedCodes.isEmpty())
        assertEquals(setOf("998", "999"), first.methodDetails.first().missedActuals.map { it.code }.toSet())
        assertEquals(
            listOf(999, 1000),
            first.methodDetails.first().missedActuals.sortedBy { it.code }.map { it.preDrawRank }
        )
        assertTrue(first.methodDetails.first().matchedDigitsByPosition.isEmpty())
        assertEquals(3, first.methodDetails.last().matchedDigitsByPosition.size)
        assertEquals(4, first.receipt.tickets.size)
        assertEquals(1, evaluationStore.readAll().size)
        val diagnostics = requireNotNull(first.receipt.threeDigitTopTenDiagnostics)
        assertEquals(ThreeDigitTopTenForecastScope.SPECIAL_ONLY, diagnostics.scope)
        assertEquals(4, diagnostics.methodDetails.size)
        assertEquals(4, diagnostics.ablations.size)
        assertEquals(
            setOf(
                "BLEND_60_40.OVERALL_FREQUENCY",
                "BLEND_60_40.RECENT_100_FREQUENCY",
                "ADAPTIVE.OVERALL_FREQUENCY",
                "ADAPTIVE.RECENT_100_FREQUENCY"
            ),
            diagnostics.ablations.map { it.variantId }.toSet()
        )
        val encodedEvaluation = ForecastEvaluationCodec.encode(first.receipt)
        val decodedEvaluation = ForecastEvaluationCodec.decode(encodedEvaluation)
        assertEquals(diagnostics, decodedEvaluation.threeDigitTopTenDiagnostics)
        assertEquals(encodedEvaluation.toList(), ForecastEvaluationCodec.encode(decodedEvaluation).toList())
        val adaptiveDetails = first.methodDetails.last()
        assertEquals(12, adaptiveDetails.codeExplanations.size)
        assertEquals(
            setOf(
                ThreeDigitCodeOutcome.FALSE_POSITIVE,
                ThreeDigitCodeOutcome.MISSED_ACTUAL
            ),
            adaptiveDetails.codeExplanations.map { it.outcome }.toSet()
        )
        assertEquals(4, first.methodDetails.size)
        first.methodDetails.forEach { methodDetail ->
            assertEquals(12, methodDetail.codeExplanations.size)
            methodDetail.codeExplanations.forEach { explanation ->
                assertEquals(explanation.preDrawScore, explanation.components.reconstructedScore, 1e-12)
            }
        }

        val replay = useCase.execute(
            forecast.forecastRunId,
            canonicalActual,
            "evaluation-v1",
            target.drawAt.plusSeconds(3600)
        ) as ThreeDigitTopTenEvaluationResult.SCORED
        assertEquals(ForecastEvaluationWriteResult.ALREADY_IDENTICAL, replay.persistence)
        assertEquals(1, evaluationStore.readAll().size)
    }

    @Test
    fun pooledV32EvaluationIncludesCodesFromAllPrizeGroups() {
        val target = target()
        val forecast = ThreeDigitTopTenForecastFactory.fromV32(
            v32Output(target),
            context(target, "pooled-001")
        )
        val forecastStore = FileThreeDigitTopTenForecastRepository(temporaryFolder.newFolder("pooled-forecasts"))
        val evaluationStore = FileForecastEvaluationRepository(temporaryFolder.newFolder("pooled-evaluations"))
        forecastStore.append(forecast)

        val canonicalActual = actual(target)
        val result = EvaluateThreeDigitTopTenForecastUseCase(
            forecastStore, evaluationStore, canonicalReader(canonicalActual)
        ).execute(
                forecast.forecastRunId,
                canonicalActual,
                "evaluation-v1",
                target.drawAt.plusSeconds(3600)
            ) as ThreeDigitTopTenEvaluationResult.SCORED

        assertTrue(result.methodDetails.single().matchedCodes.contains("001"))
        assertTrue(result.receipt.tickets.single().matchedThreeDigitByPrizeGroup.containsKey("ALL_PRIZES_POOLED"))
        val persistedDiagnostics = requireNotNull(result.receipt.threeDigitTopTenDiagnostics)
        assertEquals(ThreeDigitTopTenForecastScope.V32_ALL_PRIZES, persistedDiagnostics.scope)
        assertEquals(5, persistedDiagnostics.ablations.size)
        assertEquals(
            setOf(
                "OVERALL_FREQUENCY", "RECENT_30_FREQUENCY", "RECENT_100_FREQUENCY",
                "RECENT_300_FREQUENCY", "EXPONENTIAL_DECAY"
            ),
            persistedDiagnostics.ablations.map { it.componentId }.toSet()
        )
        val explanations = result.methodDetails.single().codeExplanations
        assertEquals(ThreeDigitCodeOutcome.TRUE_POSITIVE,
            explanations.single { it.code == "001" }.outcome)
        assertEquals(ThreeDigitCodeOutcome.FALSE_POSITIVE,
            explanations.single { it.code == "000" }.outcome)
        assertEquals(ThreeDigitCodeOutcome.MISSED_ACTUAL,
            explanations.single { it.code == "998" }.outcome)
        explanations.forEach { explanation ->
            assertEquals(explanation.preDrawScore, explanation.components.reconstructedScore, 1e-12)
        }
    }

    @Test
    fun v32NonUniformScoreGateIsFrozenAndReplayedExactly() {
        val target = target(LotteryProduct.MAX_3D_PRO)
        val forecast = ThreeDigitTopTenForecastFactory.fromV32(
            v32Output(target, v32Ranking(nonUniformAt05 = true), nonUniformAt05 = true),
            context(target, "nonuniform-001")
        )
        assertEquals(true, forecast.v32NonUniformAt05)

        val forecastStore = FileThreeDigitTopTenForecastRepository(temporaryFolder.newFolder("nonuniform-forecasts"))
        val evaluationStore = FileForecastEvaluationRepository(temporaryFolder.newFolder("nonuniform-evaluations"))
        forecastStore.append(forecast)
        val canonicalActual = actual(target)
        val result = EvaluateThreeDigitTopTenForecastUseCase(
            forecastStore, evaluationStore, canonicalReader(canonicalActual)
        ).execute(
            forecast.forecastRunId, canonicalActual, "evaluation-v1",
            target.drawAt.plusSeconds(3600)
        ) as ThreeDigitTopTenEvaluationResult.SCORED

        result.methodDetails.single().codeExplanations.forEach { explanation ->
            assertEquals(explanation.preDrawScore, explanation.components.reconstructedScore, 1e-12)
        }
        val persistedDiagnostics = requireNotNull(result.receipt.threeDigitTopTenDiagnostics)
        assertEquals(5, persistedDiagnostics.ablations.size)
        assertEquals(
            setOf("OVERALL_FREQUENCY", "RECENT_30_FREQUENCY", "RECENT_100_FREQUENCY",
                "RECENT_300_FREQUENCY", "EXPONENTIAL_DECAY"),
            persistedDiagnostics.ablations.map { it.componentId }.toSet()
        )
    }

    @Test
    fun unverifiedOrMismatchedTargetCannotCreateEvaluation() {
        val target = target()
        val forecast = ThreeDigitTopTenForecastFactory.fromSpecial(specialOutput(target), context(target))
        val forecastStore = FileThreeDigitTopTenForecastRepository(temporaryFolder.newFolder("blocked-forecasts"))
        val evaluationStore = FileForecastEvaluationRepository(temporaryFolder.newFolder("blocked-evaluations"))
        forecastStore.append(forecast)
        val pendingActual = actual(target, verification = "FALSE")
        val useCase = EvaluateThreeDigitTopTenForecastUseCase(
            forecastStore, evaluationStore, canonicalReader(pendingActual)
        )

        val pending = useCase.execute(
            forecast.forecastRunId,
            pendingActual,
            "evaluation-v1",
            target.drawAt.plusSeconds(60)
        )
        assertTrue(pending is ThreeDigitTopTenEvaluationResult.REJECTED)
        assertTrue(evaluationStore.readAll().isEmpty())

        val baseActual = actual(target)
        val verifiedUseCase = EvaluateThreeDigitTopTenForecastUseCase(
            forecastStore, evaluationStore, canonicalReader(baseActual)
        )
        // Keep the ID syntactically/numerically valid so this exercises a true
        // identity mismatch rather than the natural-ID parser's rejection path.
        val mismatched = baseActual.copy(
            identity = baseActual.identity.copy(drawId = "999999999")
        )
        val rejected = verifiedUseCase.execute(
            forecast.forecastRunId,
            mismatched,
            "evaluation-v1",
            target.drawAt.plusSeconds(60)
        )
        assertTrue(rejected is ThreeDigitTopTenEvaluationResult.REJECTED)
        assertTrue(evaluationStore.readAll().isEmpty())
    }

    @Test
    fun sessionForecastV3RoundTripsWithoutGuessingActualIdentityAndEvaluatesInsideWindow() {
        val target = target()
        val key = ThreeDigitTargetSessionKeyCodec.create(
            target.product.productId, target.date, "EVENING"
        )
        val context = ThreeDigitTopTenSessionForecastContext(
            runToken = "session-v3-001",
            forecastCreatedAt = target.drawAt.minusSeconds(60),
            targetSessionKey = key
        )
        val frozen = ThreeDigitTopTenForecastFactory.fromSpecialSession(
            specialOutput(target), context
        )

        assertEquals(3, frozen.formatVersion)
        assertEquals(key, frozen.targetSessionKey)
        assertEquals(null, frozen.targetDrawId)
        assertEquals(null, frozen.targetDrawAt)

        val bytes = ThreeDigitTopTenForecastReceiptCodec.encode(frozen)
        val decoded = ThreeDigitTopTenForecastReceiptCodec.decode(bytes)
        assertEquals(3, decoded.formatVersion)
        assertEquals(key, decoded.targetSessionKey)
        assertEquals(null, decoded.targetDrawId)
        assertEquals(null, decoded.targetDrawAt)
        assertEquals(frozen.receiptSha256, decoded.receiptSha256)
        assertTrue(bytes.contentEquals(ThreeDigitTopTenForecastReceiptCodec.encode(decoded)))

        val forecastStore = FileThreeDigitTopTenForecastRepository(
            temporaryFolder.newFolder("session-v3-forecasts")
        )
        val evaluationStore = FileForecastEvaluationRepository(
            temporaryFolder.newFolder("session-v3-evaluations")
        )
        assertEquals(ThreeDigitTopTenForecastWriteResult.INSERTED, forecastStore.append(frozen))

        val actualAt = target.drawAt.plusSeconds(15 * 60)
        val baseActual = actual(target)
        val canonicalActual = baseActual.copy(
            identity = baseActual.identity.copy(
                drawId = (70_001L + target.date.toEpochDay()).toString(),
                drawAt = actualAt
            )
        )
        val result = EvaluateThreeDigitTopTenForecastUseCase(
            forecastStore, evaluationStore, canonicalReader(canonicalActual)
        ).execute(
            frozen.forecastRunId,
            canonicalActual,
            "evaluation-v3-session",
            actualAt.plusSeconds(60)
        )

        assertTrue(result is ThreeDigitTopTenEvaluationResult.SCORED)
        val scored = result as ThreeDigitTopTenEvaluationResult.SCORED
        assertEquals((70_001L + target.date.toEpochDay()).toString(), scored.receipt.actualIdentity.drawId)
        assertEquals(actualAt, scored.receipt.actualIdentity.drawAt)
        assertEquals(frozen.receiptSha256, scored.receipt.forecastReceiptSha256)
    }

    @Test
    fun sessionForecastV3RejectsActualOutsideConfiguredPublicationWindow() {
        val target = target()
        val key = ThreeDigitTargetSessionKeyCodec.create(
            target.product.productId, target.date, "EVENING"
        )
        val frozen = ThreeDigitTopTenForecastFactory.fromV32Session(
            v32Output(target),
            ThreeDigitTopTenSessionForecastContext(
                runToken = "session-v3-outside",
                forecastCreatedAt = target.drawAt.minusSeconds(60),
                targetSessionKey = key
            )
        )
        val slot = target.product.drawSlots.single { it.slotId == "EVENING" }
        val outsideAt = target.date.atTime(slot.windowEnd).plusSeconds(1)
            .atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant()
        val baseActual = actual(target)
        val canonicalActual = baseActual.copy(
            identity = baseActual.identity.copy(
                drawId = "outside-${target.date}",
                drawAt = outsideAt
            )
        )
        val forecastStore = FileThreeDigitTopTenForecastRepository(
            temporaryFolder.newFolder("session-v3-outside-forecasts")
        )
        val evaluationStore = FileForecastEvaluationRepository(
            temporaryFolder.newFolder("session-v3-outside-evaluations")
        )
        assertEquals(ThreeDigitTopTenForecastWriteResult.INSERTED, forecastStore.append(frozen))
        val rejected = EvaluateThreeDigitTopTenForecastUseCase(
            forecastStore, evaluationStore, canonicalReader(canonicalActual)
        ).execute(
            frozen.forecastRunId,
            canonicalActual,
            "evaluation-v3-session",
            outsideAt.plusSeconds(60)
        )
        assertTrue(rejected is ThreeDigitTopTenEvaluationResult.REJECTED)
        assertTrue(evaluationStore.readAll().isEmpty())
    }

}
