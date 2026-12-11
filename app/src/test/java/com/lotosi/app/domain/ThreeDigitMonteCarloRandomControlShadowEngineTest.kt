package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ThreeDigitMonteCarloRandomControlShadowEngineTest {
    private val evidence = mapOf(
        PrimarySource.XSKT_COM_VN.name to "a".repeat(64),
        PrimarySource.MINH_CHINH.name to "b".repeat(64)
    )

    private fun snapshot(
        productId: String = LotteryProduct.MAX_3D.productId,
        drawCount: Int = 52
    ): DatasetSnapshot {
        val product = LotteryProduct.entries.single { it.productId == productId }
        val pool = requireNotNull(LotteryDataPool.forProduct(productId))
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val slot = product.drawSlots.single { it.slotId == "EVENING" }
        val dates = generateSequence(LocalDate.of(2026, 10, 1)) { it.plusDays(1) }
            .filter { product.isScheduled(it.dayOfWeek, "EVENING") }
            .take(drawCount)
            .toList()
        val draws = (0 until drawCount).map { drawIndex ->
            val values = (0 until 20).map { codeIndex ->
                ((drawIndex * 17 + codeIndex * 43) % 1_000).toString().padStart(3, '0')
            }
            DatasetSnapshotDraw(
                identity = DrawIdentity(
                    productId,
                    (1594 + drawIndex).toString().padStart(5, '0'),
                    dates[drawIndex].atTime(slot.windowStart).atZone(zone).toInstant(),
                    "EVENING"
                ),
                payload = LotteryResultPayload.ThreeDigitDraw(
                    productId,
                    mapOf(
                        "SPECIAL" to values.subList(0, 2),
                        "FIRST" to values.subList(2, 6),
                        "SECOND" to values.subList(6, 12),
                        "THIRD" to values.subList(12, 20)
                    )
                ),
                evidenceRecordIdsBySource = evidence
            )
        }
        return DatasetSnapshotCodec.create(
            productId = productId,
            poolId = pool.poolId,
            drawSlot = "EVENING",
            cutoffAt = dates.last().atTime(slot.windowStart).atZone(zone).toInstant().plusSeconds(60),
            draws = draws
        )
    }

    @Test
    fun preservesLegacyMax3dSeedAndMonteCarloGoldenCounters() {
        val result = ThreeDigitMonteCarloRandomControlShadowEngine.evaluate(snapshot())
        assertTrue("Expected READY, received $result", result is ThreeDigitMonteCarloRandomControlResult.READY)
        val output = (result as ThreeDigitMonteCarloRandomControlResult.READY).output

        assertEquals("SHADOW", output.mode)
        assertEquals(52, output.trainingDrawCount)
        assertEquals(2, output.evaluationTargetCount)
        assertEquals(0, output.randomBaselineHitDraws)
        assertEquals(0, output.randomBaselineMatchedCodes)
        assertEquals(200, output.monteCarloTrialsPerDraw)
        assertEquals(400L, output.monteCarloTrialsTotal)
        assertEquals(67L, output.monteCarloRandomHitTrials)
        assertEquals(2, output.monteCarloDrawsWithAnyRandomHit)
        assertEquals(0.1675, output.monteCarloRandomHitTrialRate, 1e-12)
        assertEquals(0.1925, output.monteCarloRandomMeanHitsPerTrial, 1e-12)
        assertEquals(LotteryDataPool.THREED_SHARED_POOL.poolId, output.poolId)
    }

    @Test
    fun productSpecificLegacySeedKeepsMax3dProIndependent() {
        val result = ThreeDigitMonteCarloRandomControlShadowEngine.evaluate(
            snapshot(LotteryProduct.MAX_3D_PRO.productId)
        )
        assertTrue("Expected READY, received $result", result is ThreeDigitMonteCarloRandomControlResult.READY)
        val output = (result as ThreeDigitMonteCarloRandomControlResult.READY).output

        assertEquals(LotteryProduct.MAX_3D_PRO.productId, output.productId)
        assertEquals(LotteryDataPool.MAX_3D_PRO_POOL.poolId, output.poolId)
        assertEquals(63L, output.monteCarloRandomHitTrials)
        assertEquals(0.1575, output.monteCarloRandomHitTrialRate, 1e-12)
        assertEquals(0.1725, output.monteCarloRandomMeanHitsPerTrial, 1e-12)
    }

    @Test
    fun rerunningSameSnapshotIsDeterministic() {
        val input = snapshot()
        val first = (ThreeDigitMonteCarloRandomControlShadowEngine.evaluate(input)
            as ThreeDigitMonteCarloRandomControlResult.READY).output
        val second = (ThreeDigitMonteCarloRandomControlShadowEngine.evaluate(input)
            as ThreeDigitMonteCarloRandomControlResult.READY).output
        assertEquals(first, second)
    }

    @Test
    fun rejectsNon3dProductAndInsufficientHistory() {
        val short = ThreeDigitMonteCarloRandomControlShadowEngine.evaluate(snapshot(drawCount = 51))
        assertTrue(short is ThreeDigitMonteCarloRandomControlResult.REJECTED)

        val product = LotteryProduct.MEGA_6_45
        val pool = requireNotNull(LotteryDataPool.forProduct(product.productId))
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val dates = generateSequence(LocalDate.of(2026, 10, 1)) { it.plusDays(1) }
            .filter { product.isScheduled(it.dayOfWeek, "EVENING") }
            .take(52)
            .toList()
        val rows = dates.mapIndexed { index, date ->
            DatasetSnapshotDraw(
                DrawIdentity(
                    product.productId,
                    (1594 + index).toString().padStart(5, '0'),
                    date.atTime(18, 0).atZone(zone).toInstant(),
                    "EVENING"
                ),
                LotteryResultPayload.NumberDraw(
                    product.productId, listOf("1", "2", "3", "4", "5", "6")
                ),
                evidence
            )
        }
        val numericSnapshot = DatasetSnapshotCodec.create(
            product.productId,
            pool.poolId,
            "EVENING",
            dates.last().atTime(18, 0).atZone(zone).toInstant().plusSeconds(60),
            rows
        )
        assertTrue(
            ThreeDigitMonteCarloRandomControlShadowEngine.evaluate(numericSnapshot)
                is ThreeDigitMonteCarloRandomControlResult.REJECTED
        )
    }

    @Test
    fun rejectsFutureDrawBeyondSnapshotCutoff() {
        val original = snapshot()
        val last = original.draws.last()
        val future = last.copy(
            identity = last.identity.copy(
                drawId = (1594 + original.draws.size).toString().padStart(5, '0'),
                drawAt = original.cutoffAt.plusSeconds(60)
            )
        )
        val result = ThreeDigitMonteCarloRandomControlShadowEngine.evaluate(
            original.copy(draws = original.draws + future)
        )
        assertTrue(result is ThreeDigitMonteCarloRandomControlResult.REJECTED)
    }
}
