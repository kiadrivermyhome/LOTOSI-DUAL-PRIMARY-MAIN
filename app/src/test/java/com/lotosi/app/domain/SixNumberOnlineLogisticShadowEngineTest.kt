package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class SixNumberOnlineLogisticShadowEngineTest {
    private val evidence = mapOf(
        PrimarySource.XSKT_COM_VN.name to "a".repeat(64),
        PrimarySource.MINH_CHINH.name to "b".repeat(64)
    )

    private fun snapshot(
        productId: String = LotteryProduct.MEGA_6_45.productId,
        mainRows: List<List<String>>,
        specialNumbers: List<String?> = List(mainRows.size) { null }
    ): DatasetSnapshot {
        val product = LotteryProduct.entries.single { it.productId == productId }
        val pool = requireNotNull(LotteryDataPool.forProduct(productId))
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val drawSlot = if (productId == LotteryProduct.LOTTO_5_35.productId) "DAY_13" else "EVENING"
        val slot = product.drawSlots.single { it.slotId == drawSlot }
        val scheduledDates = generateSequence(LocalDate.of(2026, 11, 1)) { it.plusDays(1) }
            .filter { product.isScheduled(it.dayOfWeek, drawSlot) }
            .take(mainRows.size)
            .toList()
        val draws = mainRows.mapIndexed { index, numbers ->
            DatasetSnapshotDraw(
                identity = DrawIdentity(productId, (1594 + index).toString().padStart(5, '0'), scheduledDates[index].atTime(slot.windowStart).atZone(zone).toInstant(), drawSlot),
                payload = LotteryResultPayload.NumberDraw(productId, numbers, specialNumbers[index]),
                evidenceRecordIdsBySource = evidence
            )
        }
        return DatasetSnapshotCodec.create(
            productId = productId,
            poolId = pool.poolId,
            drawSlot = drawSlot,
            cutoffAt = scheduledDates.last().atTime(slot.windowStart).atZone(zone).toInstant().plusSeconds(60),
            draws = draws
        )
    }

    private val goldenRows = listOf(
        listOf("1", "2", "3", "4", "5", "6"),
        listOf("1", "2", "7", "8", "9", "10"),
        listOf("1", "11", "12", "13", "14", "15"),
        listOf("2", "3", "4", "16", "17", "18"),
        listOf("1", "2", "3", "4", "19", "20")
    )

    @Test
    fun preservesLegacyOnlineLogisticWeightsAndTopRankGolden() {
        val result = SixNumberOnlineLogisticShadowEngine.evaluate(snapshot(mainRows = goldenRows))
        assertTrue("Expected READY, received $result", result is SixNumberOnlineLogisticShadowResult.READY)
        val output = (result as SixNumberOnlineLogisticShadowResult.READY).output

        assertEquals("SHADOW", output.mode)
        assertEquals("online-logistic-v1", output.predictorVersion)
        assertEquals(5, output.trainingDrawCount)
        val expectedWeights = listOf(
            -1.711289374792485,
            0.29993617969419295,
            0.20025068683732797,
            -0.2226646381068268
        )
        expectedWeights.zip(output.learnedWeights).forEach { (expected, actual) ->
            assertEquals(expected, actual, 1e-12)
        }
        assertEquals(
            listOf(1, 2, 3, 4, 19, 20, 16, 17, 18, 11),
            output.rankedNumbers().take(10).map { it.number }
        )
        assertEquals(45, output.scoresByNumber.size)
        assertEquals((1..45).toList(), output.scoresByNumber.map { it.number })
    }

    @Test
    fun powerSpecialNumberIsNotFedIntoMainNumberScorer() {
        val mainRows = goldenRows
        val first = SixNumberOnlineLogisticShadowEngine.evaluate(
            snapshot(LotteryProduct.POWER_6_55.productId, mainRows, List(mainRows.size) { "50" })
        ) as SixNumberOnlineLogisticShadowResult.READY
        val second = SixNumberOnlineLogisticShadowEngine.evaluate(
            snapshot(LotteryProduct.POWER_6_55.productId, mainRows, List(mainRows.size) { "51" })
        ) as SixNumberOnlineLogisticShadowResult.READY

        assertEquals(first.output.learnedWeights, second.output.learnedWeights)
        assertEquals(first.output.scoresByNumber, second.output.scoresByNumber)
        assertEquals(55, first.output.scoresByNumber.size)
    }

    @Test
    fun rejectsProductsOutsideTheSixNumberGroup() {
        val lottoRows = listOf(listOf("1", "2", "3", "4", "5"))
        val lotto = snapshot(
            LotteryProduct.LOTTO_5_35.productId,
            lottoRows,
            listOf("6")
        )
        val result = SixNumberOnlineLogisticShadowEngine.evaluate(lotto)
        assertTrue(result is SixNumberOnlineLogisticShadowResult.REJECTED)
    }

    @Test
    fun replayWindowIsCappedAtTheMostRecentFiveHundredDraws() {
        val rows = (0 until 520).map { drawIndex ->
            (0 until 6).map { numberIndex ->
                ((drawIndex * 7 + numberIndex * 5) % 45 + 1).toString()
            }
        }
        val fullHistory = snapshot(mainRows = rows)
        val lastFiveHundred = snapshot(mainRows = rows.takeLast(500))

        val fullResult = SixNumberOnlineLogisticShadowEngine.evaluate(fullHistory)
        val tailResult = SixNumberOnlineLogisticShadowEngine.evaluate(lastFiveHundred)
        assertTrue("Expected READY, received $fullResult", fullResult is SixNumberOnlineLogisticShadowResult.READY)
        assertTrue("Expected READY, received $tailResult", tailResult is SixNumberOnlineLogisticShadowResult.READY)

        val fullOutput = (fullResult as SixNumberOnlineLogisticShadowResult.READY).output
        val tailOutput = (tailResult as SixNumberOnlineLogisticShadowResult.READY).output

        assertEquals(500, fullOutput.trainingDrawCount)
        assertEquals(500, tailOutput.trainingDrawCount)
        assertEquals(tailOutput.learnedWeights, fullOutput.learnedWeights)
        assertEquals(tailOutput.scoresByNumber, fullOutput.scoresByNumber)
    }


    @Test
    fun rejectsSnapshotWithDrawAfterFrozenCutoff() {
        val original = snapshot(mainRows = goldenRows)
        val future = DatasetSnapshotDraw(
            identity = DrawIdentity(
                original.productId,
                (1594 + original.draws.size).toString().padStart(5, '0'),
                original.cutoffAt.plusSeconds(60),
                original.drawSlot
            ),
            payload = LotteryResultPayload.NumberDraw(
                original.productId,
                listOf("21", "22", "23", "24", "25", "26")
            ),
            evidenceRecordIdsBySource = evidence
        )
        val tampered = original.copy(draws = original.draws + future)

        val result = SixNumberOnlineLogisticShadowEngine.evaluate(tampered)
        assertTrue(result is SixNumberOnlineLogisticShadowResult.REJECTED)
        assertTrue((result as SixNumberOnlineLogisticShadowResult.REJECTED).reason.contains("cutoff"))
    }
}
