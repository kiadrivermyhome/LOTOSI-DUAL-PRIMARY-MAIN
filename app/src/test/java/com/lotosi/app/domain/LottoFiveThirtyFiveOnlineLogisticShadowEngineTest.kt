package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class LottoFiveThirtyFiveOnlineLogisticShadowEngineTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    private fun snapshot(
        cutoffAt: Instant = Instant.parse("2026-12-11T16:00:00Z"),
        bonusShift: Int = 0
    ): DatasetSnapshot {
        val product = LotteryProduct.LOTTO_5_35
        val firstDate = cutoffAt.atZone(zone).toLocalDate().minusDays(5)
        val draws = buildList {
            var index = 0
            for (dayOffset in 0..5) {
                val date = firstDate.plusDays(dayOffset.toLong())
                for (slot in product.drawSlots) {
                    val drawAt = date.atTime(slot.windowStart).atZone(zone).toInstant()
                    if (!drawAt.isBefore(cutoffAt)) continue
                    val start = (index % 35) + 1
                    val main = listOf(0, 4, 11, 19, 28).map { offset ->
                        ((start + offset - 1) % 35) + 1
                    }.map(Int::toString)
                    val drawId = (1041 + index).toString().padStart(5, '0')
                    add(
                        DatasetSnapshotDraw(
                            identity = DrawIdentity(product.productId, drawId, drawAt, slot.slotId),
                            payload = LotteryResultPayload.NumberDraw(
                                product.productId,
                                main,
                                (((index + bonusShift) % 12) + 1).toString()
                            ),
                            evidenceRecordIdsBySource = mapOf(
                                "XSKT_COM_VN" to "a".repeat(64),
                                "MINH_CHINH" to "b".repeat(64)
                            )
                        )
                    )
                    index++
                }
            }
        }
        return DatasetSnapshotCodec.create(
            productId = product.productId,
            poolId = LotteryDataPool.LOTTO_POOL.poolId,
            drawSlot = DatasetSnapshotScope.ALL_SESSIONS,
            cutoffAt = cutoffAt,
            draws = draws
        )
    }

    @Test
    fun scoresExactlyThirtyFiveMainAndTwelveIndependentBonusCandidates() {
        val source = snapshot()
        val result = LottoFiveThirtyFiveOnlineLogisticShadowEngine.evaluate(source)

        assertTrue("Expected READY, received $result", result is LottoFiveThirtyFiveOnlineLogisticShadowResult.READY)
        val output = (result as LottoFiveThirtyFiveOnlineLogisticShadowResult.READY).output
        assertEquals("LOTTO_5_35", output.productId)
        assertEquals("LOTTO_POOL", output.poolId)
        assertEquals(DatasetSnapshotScope.ALL_SESSIONS, output.trainingInputScope)
        assertEquals(source.snapshotId, output.inputSnapshotId)
        assertEquals(source.historyFingerprint, output.historyFingerprint)
        assertEquals(35, output.mainScoresByNumber.size)
        assertEquals((1..35).toList(), output.mainScoresByNumber.map { it.number })
        assertEquals(12, output.bonusScoresByNumber.size)
        assertEquals((1..12).toList(), output.bonusScoresByNumber.map { it.number })
        assertEquals(4, output.mainLearnedWeights.size)
        assertEquals(4, output.bonusLearnedWeights.size)
        assertTrue(output.mainScoresByNumber.all { it.score.isFinite() && it.score in 0.0..1.0 })
        assertTrue(output.bonusScoresByNumber.all { it.score.isFinite() && it.score in 0.0..1.0 })
    }

    @Test
    fun bonusHistoryCannotChangeMainWeightsOrScores() {
        val first = (LottoFiveThirtyFiveOnlineLogisticShadowEngine.evaluate(snapshot(bonusShift = 0))
            as LottoFiveThirtyFiveOnlineLogisticShadowResult.READY).output
        val second = (LottoFiveThirtyFiveOnlineLogisticShadowEngine.evaluate(snapshot(bonusShift = 5))
            as LottoFiveThirtyFiveOnlineLogisticShadowResult.READY).output

        assertEquals(first.mainLearnedWeights, second.mainLearnedWeights)
        assertEquals(first.mainScoresByNumber, second.mainScoresByNumber)
        assertTrue(first.bonusLearnedWeights != second.bonusLearnedWeights)
        assertTrue(first.bonusScoresByNumber != second.bonusScoresByNumber)
    }

    @Test
    fun rejectsNonLottoOrNonAllSessionsInput() {
        val source = snapshot()
        val wrongScope = DatasetSnapshotCodec.create(
            productId = source.productId,
            poolId = source.poolId,
            drawSlot = "DAY_13",
            cutoffAt = source.cutoffAt,
            draws = source.draws.filter { it.identity.drawSlot == "DAY_13" }
        )
        val result = LottoFiveThirtyFiveOnlineLogisticShadowEngine.evaluate(wrongScope)

        assertTrue(result is LottoFiveThirtyFiveOnlineLogisticShadowResult.REJECTED)
        assertTrue((result as LottoFiveThirtyFiveOnlineLogisticShadowResult.REJECTED)
            .reason.contains("ALL_SESSIONS"))
    }
}
