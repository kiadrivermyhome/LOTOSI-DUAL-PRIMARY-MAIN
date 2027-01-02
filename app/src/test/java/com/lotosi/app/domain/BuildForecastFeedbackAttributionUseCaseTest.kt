package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class BuildForecastFeedbackAttributionUseCaseTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val evidence = mapOf(
        PrimarySource.XSKT_COM_VN.name to sha("xskt-evidence"),
        PrimarySource.MINH_CHINH.name to sha("minh-chinh-evidence")
    )

    private fun sha(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private class MemorySnapshotStore(
        private val snapshot: DatasetSnapshot
    ) : DatasetSnapshotStore {
        override fun save(snapshot: DatasetSnapshot) = DatasetSnapshotWriteResult.ALREADY_IDENTICAL
        override fun read(snapshotId: String) = snapshot.takeIf { it.snapshotId == snapshotId }
    }

    private data class NumericFixture(
        val forecast: ForecastReceipt,
        val actual: CanonicalDrawHistoryRecord,
        val evaluation: ForecastEvaluationReceipt,
        val snapshot: DatasetSnapshot
    )

    private fun sixNumberFixture(product: LotteryProduct): NumericFixture {
        require(product == LotteryProduct.MEGA_6_45 || product == LotteryProduct.POWER_6_55)
        val slot = product.drawSlots.single()
        val maximum = requireNotNull(product.mainNumberMax)
        val dates = generateSequence(LocalDate.of(2026, 9, 1)) { it.plusDays(1) }
            .filter { product.isScheduled(it.dayOfWeek, slot.slotId) }
            .take(18)
            .toList()
        val draws = dates.mapIndexed { index, date ->
            val numbers = (0 until 6).map { offset ->
                ((index * 11 + offset * 7) % maximum) + 1
            }.map(Int::toString)
            DatasetSnapshotDraw(
                identity = DrawIdentity(
                    product.productId,
                    (1430 + index).toString().padStart(5, '0'),
                    date.atTime(slot.windowStart).atZone(zone).toInstant(),
                    slot.slotId
                ),
                payload = LotteryResultPayload.NumberDraw(
                    product.productId,
                    numbers,
                    if (product == LotteryProduct.POWER_6_55) {
                        (1..55).first { it.toString() !in numbers }.toString()
                    } else null
                ),
                evidenceRecordIdsBySource = evidence
            )
        }
        val cutoff = draws.last().identity.drawAt.plusSeconds(60)
        val snapshot = DatasetSnapshotCodec.create(
            productId = product.productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(product.productId)).poolId,
            drawSlot = slot.slotId,
            cutoffAt = cutoff,
            draws = draws
        )
        val scored = (SixNumberOnlineLogisticShadowEngine.evaluate(snapshot)
            as SixNumberOnlineLogisticShadowResult.READY).output
        val selection = (SixNumberHotColdWeightedTicketSelector.select(
            snapshot,
            scored,
            SixNumberWeightedTicketRequest(ticketCount = 5, randomSeed = 8128L)
        ) as SixNumberWeightedTicketResult.READY).selection
        val target = requireNotNull(
            SixNumberShadowForecastTargetResolver.resolve(product.productId, slot.slotId, cutoff)
        )
        val forecastAt = cutoff.plusSeconds(5)
        val candidates = selection.tickets.mapIndexed { index, ticket ->
            ForecastCandidate(
                rank = index + 1,
                score = ticket.totalModelScore,
                payload = LotteryResultPayload.NumberDraw(
                    product.productId,
                    ticket.numbers.map(Int::toString),
                    specialNumber = null
                )
            )
        }
        val forecast = ForecastReceiptCodec.create(
            ForecastReceiptRequest(
                forecastRunId = "feedback-${product.productId}-${forecastAt.toEpochMilli()}",
                forecastCreatedAt = forecastAt,
                productId = product.productId,
                drawSlot = slot.slotId,
                targetDrawDate = target.targetDrawDate,
                targetDrawId = null,
                targetDrawAt = target.targetDrawAt,
                inputCutoffAt = snapshot.cutoffAt,
                inputSnapshotId = snapshot.snapshotId,
                historyFingerprint = snapshot.historyFingerprint,
                featureArtifactId = null,
                featureSchemaId = null,
                predictorId = SixNumberOnlineLogisticShadowEngine.PREDICTOR_ID,
                predictorVersion = SixNumberOnlineLogisticShadowEngine.PREDICTOR_VERSION,
                modelVersion = "g2-online-logistic-v1",
                scorePolicyVersion = SixNumberHotColdWeightedTicketSelector.STRATEGY_VERSION,
                ticketBudget = candidates.size,
                candidates = candidates
            )
        )

        val predicted = candidates.flatMap { candidate ->
            (candidate.payload as LotteryResultPayload.NumberDraw).mainNumbers.map(String::toInt)
        }.toSet()
        val actualMain = predicted.sorted().take(2) +
            (1..maximum).filterNot { it in predicted }.take(4)
        val actual = canonicalActual(
            forecast = forecast,
            previousDrawId = draws.last().identity.drawId,
            payload = LotteryResultPayload.NumberDraw(
                product.productId,
                actualMain.map(Int::toString),
                if (product == LotteryProduct.POWER_6_55) {
                    (1..55).first { it !in actualMain }.toString()
                } else null
            )
        )
        val evaluation = evaluate(forecast, actual)
        return NumericFixture(forecast, actual, evaluation, snapshot)
    }

    private fun lottoFixture(): NumericFixture {
        val product = LotteryProduct.LOTTO_5_35
        val slots = product.drawSlots.associateBy { it.slotId }
        val draws = buildList {
            val dates = (0..8).map { LocalDate.of(2026, 10, 1).plusDays(it.toLong()) }
            dates.forEachIndexed { index, date ->
                listOf("DAY_13", "NIGHT_21").forEach { slotId ->
                    val slot = requireNotNull(slots[slotId])
                    val main = (0 until 5).map { offset ->
                        ((index * 9 + offset * 7 + if (slotId == "NIGHT_21") 3 else 0) % 35) + 1
                    }.map(Int::toString)
                    val bonus = ((index * 5 + if (slotId == "NIGHT_21") 2 else 0) % 12) + 1
                    add(
                        DatasetSnapshotDraw(
                            identity = DrawIdentity(
                                product.productId,
                                (1041 + index * 2 + if (slotId == "NIGHT_21") 1 else 0).toString().padStart(5, '0'),
                                date.atTime(slot.windowStart).atZone(zone).toInstant(),
                                slotId
                            ),
                            payload = LotteryResultPayload.NumberDraw(
                                product.productId, main, bonus.toString()
                            ),
                            evidenceRecordIdsBySource = evidence
                        )
                    )
                }
            }
        }.sortedBy { it.identity.drawAt }

        val cutoff = draws.last().identity.drawAt.plusSeconds(60)
        val snapshot = DatasetSnapshotCodec.create(
            productId = product.productId,
            poolId = LotteryDataPool.LOTTO_POOL.poolId,
            drawSlot = DatasetSnapshotScope.ALL_SESSIONS,
            cutoffAt = cutoff,
            draws = draws
        )
        val scored = (LottoFiveThirtyFiveOnlineLogisticShadowEngine.evaluate(snapshot)
            as LottoFiveThirtyFiveOnlineLogisticShadowResult.READY).output
        val targetSlot = "DAY_13"
        val selection = (LottoFiveThirtyFiveWeightedTicketSelector.select(
            snapshot,
            scored,
            LottoFiveThirtyFiveShadowTicketRequest(
                targetDrawSlot = targetSlot,
                ticketCount = 5,
                randomSeed = 9127L
            )
        ) as LottoFiveThirtyFiveShadowTicketResult.READY).selection
        val target = requireNotNull(LottoFiveThirtyFiveShadowForecastTargetResolver.resolve(targetSlot, cutoff))
        val forecastAt = cutoff.plusSeconds(5)
        val candidates = selection.tickets.mapIndexed { index, ticket ->
            ForecastCandidate(
                rank = index + 1,
                score = ticket.mainModelScore,
                payload = LotteryResultPayload.NumberDraw(
                    product.productId,
                    ticket.mainNumbers.map(Int::toString),
                    ticket.bonusNumber.toString()
                )
            )
        }
        val forecast = ForecastReceiptCodec.create(
            ForecastReceiptRequest(
                forecastRunId = "feedback-LOTTO_5_35-${forecastAt.toEpochMilli()}",
                forecastCreatedAt = forecastAt,
                productId = product.productId,
                drawSlot = targetSlot,
                targetDrawDate = target.targetDrawDate,
                targetDrawId = null,
                targetDrawAt = target.targetDrawAt,
                inputCutoffAt = snapshot.cutoffAt,
                inputSnapshotId = snapshot.snapshotId,
                historyFingerprint = snapshot.historyFingerprint,
                featureArtifactId = null,
                featureSchemaId = null,
                predictorId = LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_ID,
                predictorVersion = LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_VERSION,
                modelVersion = "lotto-online-logistic-v1",
                scorePolicyVersion = LottoFiveThirtyFiveWeightedTicketSelector.STRATEGY_VERSION,
                ticketBudget = candidates.size,
                candidates = candidates
            )
        )

        val predictedMain = candidates.flatMap { candidate ->
            (candidate.payload as LotteryResultPayload.NumberDraw).mainNumbers.map(String::toInt)
        }.toSet()
        val actualMain = predictedMain.sorted().take(2) +
            (1..35).filterNot { it in predictedMain }.take(3)
        val predictedBonus = candidates.map {
            (it.payload as LotteryResultPayload.NumberDraw).specialNumber!!.toInt()
        }
        val actualBonus = predictedBonus.first()
        val actual = canonicalActual(
            forecast,
            previousDrawId = draws.last().identity.drawId,
            LotteryResultPayload.NumberDraw(
                product.productId,
                actualMain.map(Int::toString),
                actualBonus.toString()
            )
        )
        val evaluation = evaluate(forecast, actual)
        return NumericFixture(forecast, actual, evaluation, snapshot)
    }

    private fun canonicalActual(
        forecast: ForecastReceipt,
        previousDrawId: String,
        payload: LotteryResultPayload.NumberDraw
    ) = CanonicalDrawHistoryRecord(
        identity = DrawIdentity(
            forecast.productId,
            forecast.targetDrawId ?: DrawIdSequenceAuditor.nextNaturalDrawId(previousDrawId),
            forecast.targetDrawAt,
            forecast.drawSlot
        ),
        poolId = requireNotNull(LotteryDataPool.forProduct(forecast.productId)).poolId,
        payload = payload,
        verificationStatus = VerificationStatus.TRUE.name,
        evidenceSha256BySource = evidence
    )

    private fun evaluate(
        forecast: ForecastReceipt,
        actual: CanonicalDrawHistoryRecord
    ): ForecastEvaluationReceipt {
        val result = EvaluateForecastAgainstCanonicalDrawUseCase().execute(
            forecast = forecast,
            actual = actual,
            evaluationVersion = "feedback-attribution-test-v1",
            evaluatedAt = actual.identity.drawAt.plusSeconds(60)
        )
        assertTrue("Expected exact evaluation, received $result", result is ForecastEvaluationResult.SCORED)
        return (result as ForecastEvaluationResult.SCORED).receipt
    }

    @Test
    fun sixNumberFeedbackAttributionReplaysExactMegaAndPowerSnapshots() {
        listOf(LotteryProduct.MEGA_6_45, LotteryProduct.POWER_6_55).forEach { product ->
            val fixture = sixNumberFixture(product)
            val result = BuildForecastFeedbackAttributionUseCase(
                MemorySnapshotStore(fixture.snapshot)
            ).execute(fixture.forecast, fixture.evaluation, fixture.actual)

            assertTrue("Expected READY for ${product.productId}, received $result",
                result is ForecastFeedbackAttributionResult.READY)
            val attribution = (result as ForecastFeedbackAttributionResult.READY).attribution
            assertEquals(fixture.snapshot.snapshotId, attribution.inputSnapshotId)
            assertEquals(fixture.snapshot.historyFingerprint, attribution.historyFingerprint)
            assertEquals(SixNumberOnlineLogisticShadowEngine.PREDICTOR_ID, attribution.predictorId)
            assertEquals(1, attribution.channels.size)

            val main = attribution.channels.single()
            assertEquals("MAIN", main.channelId)
            assertTrue(main.hitCount >= 1)
            assertTrue(main.falsePositiveCount >= 1)
            assertEquals(4, main.missedActualCount)
            assertTrue(main.entries.all { it.modelRank in 1..product.mainNumberMax!! })
            assertTrue(main.entries.all {
                it.modelScore in 0.0..1.0 &&
                    it.historicalFrequency in 0.0..1.0 &&
                    it.recent20Frequency in 0.0..1.0 &&
                    it.gapDraws >= 0
            })
        }
    }

    @Test
    fun feedbackAcceptsUnpaddedActualWhenEvaluationStoresCanonicalOfficialMãKỳ() {
        val fixture = sixNumberFixture(LotteryProduct.MEGA_6_45)
        val unpaddedActual = fixture.actual.copy(
            identity = fixture.actual.identity.copy(
                drawId = fixture.actual.identity.drawId.toInt().toString()
            )
        )

        val result = BuildForecastFeedbackAttributionUseCase(
            MemorySnapshotStore(fixture.snapshot)
        ).execute(fixture.forecast, fixture.evaluation, unpaddedActual)

        assertTrue(
            "Same product-scoped official mã kỳ must not be rejected for zero-padding differences: $result",
            result is ForecastFeedbackAttributionResult.READY
        )
        assertEquals(
            fixture.actual.identity.officialDrawCode,
            fixture.evaluation.actualIdentity.officialDrawCode
        )
    }

    @Test
    fun lottoFeedbackAttributionKeepsMainAndBonusAsSeparateChannels() {
        val fixture = lottoFixture()
        val result = BuildForecastFeedbackAttributionUseCase(
            MemorySnapshotStore(fixture.snapshot)
        ).execute(fixture.forecast, fixture.evaluation, fixture.actual)

        assertTrue("Expected READY, received $result", result is ForecastFeedbackAttributionResult.READY)
        val attribution = (result as ForecastFeedbackAttributionResult.READY).attribution
        assertEquals(LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_ID, attribution.predictorId)
        assertEquals(listOf("MAIN", "BONUS"), attribution.channels.map { it.channelId })

        val main = attribution.channels[0]
        val bonus = attribution.channels[1]
        assertEquals(2, main.hitCount)
        assertTrue(main.falsePositiveCount > 0)
        assertEquals(3, main.missedActualCount)
        assertTrue(bonus.hitCount >= 1)
        assertTrue(bonus.entries.all { it.heatScore == null && it.heatBand == null })
        assertTrue(main.entries.all { it.heatScore != null && it.heatBand != null })
    }

    @Test
    fun attributionRejectsMissingOrMismatchedExactSnapshot() {
        val fixture = sixNumberFixture(LotteryProduct.MEGA_6_45)
        val wrongSnapshot = DatasetSnapshotCodec.create(
            productId = fixture.snapshot.productId,
            poolId = fixture.snapshot.poolId,
            drawSlot = fixture.snapshot.drawSlot,
            cutoffAt = fixture.snapshot.cutoffAt,
            draws = fixture.snapshot.draws.drop(1)
        )
        val result = BuildForecastFeedbackAttributionUseCase(
            MemorySnapshotStore(wrongSnapshot)
        ).execute(fixture.forecast, fixture.evaluation, fixture.actual)

        assertTrue(result is ForecastFeedbackAttributionResult.REJECTED)
    }
}
