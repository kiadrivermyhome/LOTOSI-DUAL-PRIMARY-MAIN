package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ThreeDigitV32ShadowEngineTest {
    private val evidence = mapOf(
        PrimarySource.XSKT_COM_VN.name to "a".repeat(64),
        PrimarySource.MINH_CHINH.name to "b".repeat(64)
    )

    private fun snapshot(
        productId: String = LotteryProduct.MAX_3D.productId,
        offset: Int = 0,
        drawCount: Int = 52
    ): DatasetSnapshot {
        val product = LotteryProduct.entries.single { it.productId == productId }
        val pool = requireNotNull(LotteryDataPool.forProduct(productId))
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val slot = product.drawSlots.single { it.slotId == "EVENING" }
        val scheduledDates = generateSequence(LocalDate.of(2026, 10, 1)) { it.plusDays(1) }
            .filter { product.isScheduled(it.dayOfWeek, "EVENING") }
            .take(drawCount)
            .toList()
        val draws = (0 until drawCount).map { drawIndex ->
            val values = (0 until 20).map { codeIndex ->
                ((drawIndex * 17 + codeIndex * 43 + offset) % 1000).toString().padStart(3, '0')
            }
            DatasetSnapshotDraw(
                identity = DrawIdentity(
                    productId,
                    "three-draw-$drawIndex",
                    scheduledDates[drawIndex].atTime(slot.windowStart).atZone(zone).toInstant(),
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
            cutoffAt = scheduledDates.last().atTime(slot.windowStart).atZone(zone).toInstant().plusSeconds(60),
            draws = draws
        )
    }

    @Test
    fun preservesV32TopTenGoldenAndAdaptiveWeightReplay() {
        val result = ThreeDigitV32ShadowEngine.evaluate(snapshot())
        assertTrue("Expected READY, received $result", result is ThreeDigitV32ShadowResult.READY)
        val output = (result as ThreeDigitV32ShadowResult.READY).output

        assertEquals("SHADOW", output.mode)
        assertEquals("3d-v3.2", output.predictorVersion)
        assertEquals(52, output.trainingDrawCount)
        assertEquals(2, output.backtestDrawCount)
        assertEquals(listOf(0, 0, 0), output.methodHits)
        assertEquals(listOf(2, 2, 2), output.methodTested)
        output.adaptiveMethodWeights.forEach { assertEquals(1.0 / 3.0, it, 1e-12) }
        assertEquals(
            listOf("340", "383", "426", "469", "512", "555", "598", "641", "684", "323"),
            output.candidates.map { it.code }
        )
        assertEquals(1.04, output.expectedPerCode, 1e-12)
        assertFalse(output.chiSquareApplicable)
        assertFalse(output.nonUniformAt05)
        assertTrue(output.candidates.all { it.code.matches(Regex("\\d{3}")) })
        assertEquals(0.0014375742402152562, output.candidates.first().score, 1e-15)
    }

    @Test
    fun max3dAndMax3dProKeepSeparateProductAndPoolState() {
        val max3d = ThreeDigitV32ShadowEngine.evaluate(snapshot(LotteryProduct.MAX_3D.productId))
            as ThreeDigitV32ShadowResult.READY
        val max3dPro = ThreeDigitV32ShadowEngine.evaluate(
            snapshot(LotteryProduct.MAX_3D_PRO.productId, offset = 1)
        ) as ThreeDigitV32ShadowResult.READY

        assertEquals(LotteryProduct.MAX_3D.productId, max3d.output.productId)
        assertEquals(LotteryDataPool.THREED_SHARED_POOL.poolId, max3d.output.poolId)
        assertEquals(LotteryProduct.MAX_3D_PRO.productId, max3dPro.output.productId)
        assertEquals(LotteryDataPool.MAX_3D_PRO_POOL.poolId, max3dPro.output.poolId)
        assertTrue(max3d.output.inputSnapshotId != max3dPro.output.inputSnapshotId)
        assertTrue(max3d.output.historyFingerprint != max3dPro.output.historyFingerprint)
    }

    @Test
    fun rejectsNon3dProductAndInsufficientHistory() {
        val sixDrawSnapshot = DatasetSnapshotCodec.create(
            LotteryProduct.MEGA_6_45.productId,
            LotteryDataPool.MEGA_POOL.poolId,
            "EVENING",
            Instant.parse("2026-12-31T00:00:00Z"),
            (0 until 52).mapIndexed { i, _ ->
                val values = listOf("1", "2", "3", "4", "5", "6")
                DatasetSnapshotDraw(
                    DrawIdentity("MEGA_6_45", "mega-$i", Instant.parse("2026-01-01T00:00:00Z").plusSeconds(i * 86_400L), "EVENING"),
                    LotteryResultPayload.NumberDraw("MEGA_6_45", values),
                    evidence
                )
            }
        )
        assertTrue(ThreeDigitV32ShadowEngine.evaluate(sixDrawSnapshot) is ThreeDigitV32ShadowResult.REJECTED)
        assertTrue(ThreeDigitV32ShadowEngine.evaluate(snapshot(drawCount = 51)) is ThreeDigitV32ShadowResult.REJECTED)
    }

    @Test
    fun rejectsSnapshotWithFutureDrawBeyondItsCutoff() {
        val original = snapshot()
        val future = DatasetSnapshotDraw(
            DrawIdentity(
                original.productId,
                "future-three-draw",
                original.cutoffAt.plusSeconds(60),
                original.drawSlot
            ),
            LotteryResultPayload.ThreeDigitDraw(
                original.productId,
                mapOf(
                    "SPECIAL" to listOf("000", "001"),
                    "FIRST" to listOf("002", "003", "004", "005"),
                    "SECOND" to listOf("006", "007", "008", "009", "010", "011"),
                    "THIRD" to listOf("012", "013", "014", "015", "016", "017", "018", "019")
                )
            ),
            evidence
        )
        val result = ThreeDigitV32ShadowEngine.evaluate(original.copy(draws = original.draws + future))
        assertTrue(result is ThreeDigitV32ShadowResult.REJECTED)
        assertTrue((result as ThreeDigitV32ShadowResult.REJECTED).reason.contains("cutoff"))
    }

    @Test
    fun topTenTieBreakPreservesZeroPaddedThreeDigitTokens() {
        val counts = IntArray(1000)
        counts[0] = 5
        counts[1] = 5
        val top = ThreeDigitV32ShadowEngine.rankTop10({ 1.0 }, counts)
        assertEquals("000", top.first())
        assertEquals("001", top[1])
        assertTrue(top.all { it.length == 3 })
    }
}
