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
                    (1594 + drawIndex).toString().padStart(5, '0'),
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
                    DrawIdentity("MEGA_6_45", (1594 + i).toString().padStart(5, '0'), Instant.parse("2026-01-01T00:00:00Z").plusSeconds(i * 86_400L), "EVENING"),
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
                (1594 + original.draws.size).toString().padStart(5, '0'),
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
    fun duplicateTokenMultiplicityWithinOneDrawDoesNotChangePooledV32Counts() {
        val original = snapshot()

        fun snapshotWithDuplicate(duplicate: String): DatasetSnapshot {
            val draws = original.draws.map { draw ->
                val payload = draw.payload as LotteryResultPayload.ThreeDigitDraw
                val distinctCodes = (0..18).map { it.toString().padStart(3, '0') }
                val tokens = distinctCodes + duplicate
                val groups = mapOf(
                    "SPECIAL" to tokens.subList(0, 2),
                    "FIRST" to tokens.subList(2, 6),
                    "SECOND" to tokens.subList(6, 12),
                    "THIRD" to tokens.subList(12, 20)
                )
                draw.copy(payload = payload.copy(prizeGroups = groups))
            }
            return DatasetSnapshotCodec.create(
                productId = original.productId,
                poolId = original.poolId,
                drawSlot = original.drawSlot,
                cutoffAt = original.cutoffAt,
                draws = draws
            )
        }

        val duplicate000 = ThreeDigitV32ShadowEngine.evaluate(snapshotWithDuplicate("000"))
        val duplicate001 = ThreeDigitV32ShadowEngine.evaluate(snapshotWithDuplicate("001"))
        assertTrue("Expected READY, received $duplicate000", duplicate000 is ThreeDigitV32ShadowResult.READY)
        assertTrue("Expected READY, received $duplicate001", duplicate001 is ThreeDigitV32ShadowResult.READY)

        val first = (duplicate000 as ThreeDigitV32ShadowResult.READY).output
        val second = (duplicate001 as ThreeDigitV32ShadowResult.READY).output
        assertEquals(first.trainingDrawCount, second.trainingDrawCount)
        assertEquals(first.backtestDrawCount, second.backtestDrawCount)
        assertEquals(first.methodHits, second.methodHits)
        assertEquals(first.methodTested, second.methodTested)
        assertEquals(first.adaptiveMethodWeights, second.adaptiveMethodWeights)
        assertEquals(first.expectedPerCode, second.expectedPerCode, 0.0)
        assertEquals(first.chiSquare, second.chiSquare, 0.0)
        assertEquals(first.nonUniformAt05, second.nonUniformAt05)
        assertEquals(first.candidates, second.candidates)
        assertEquals(first.completeRanking, second.completeRanking)
    }

    @Test
    fun adaptiveMethodWeightsPreserveTheLegacyAddOneAndThirtyTrialSmoothing() {
        val weights = ThreeDigitV32ShadowEngine.normalizeMethodWeights(
            hits = intArrayOf(5, 2, 1),
            tested = intArrayOf(10, 10, 10)
        )

        assertEquals(6.0 / 11.0, weights[0], 1e-12)
        assertEquals(3.0 / 11.0, weights[1], 1e-12)
        assertEquals(2.0 / 11.0, weights[2], 1e-12)
        assertEquals(1.0, weights.sum(), 1e-12)
    }

    @Test
    fun chiSquareGateRequiresFiveExpectedOccurrencesAndFlagsStrongDeviation() {
        val belowThreshold = IntArray(1_000).also {
            it[0] = 4_995
            it[1] = 4
        }
        val inRangeUniform = IntArray(1_000) { 5 }
        val stronglyNonUniform = IntArray(1_000).also { it[0] = 5_000 }

        val below = ThreeDigitV32ShadowEngine.evaluateUniformity(belowThreshold)
        val uniform = ThreeDigitV32ShadowEngine.evaluateUniformity(inRangeUniform)
        val nonUniform = ThreeDigitV32ShadowEngine.evaluateUniformity(stronglyNonUniform)

        assertEquals(4.999, below.expectedPerCode, 1e-12)
        assertFalse(below.applicable)
        assertFalse(below.nonUniformAt05)

        assertEquals(5.0, uniform.expectedPerCode, 1e-12)
        assertTrue(uniform.applicable)
        assertFalse(uniform.nonUniformAt05)
        assertEquals(0.0, uniform.chiSquare, 0.0)

        assertEquals(5.0, nonUniform.expectedPerCode, 1e-12)
        assertTrue(nonUniform.applicable)
        assertTrue(nonUniform.nonUniformAt05)
    }

    @Test
    fun finalCandidateScorePreservesEmpiricalBayesWindowAndAdaptiveBlend() {
        val counts = IntArray(1_000).also {
            it[0] = 10
            it[1] = 9
        }
        val recent30 = IntArray(1_000).also {
            it[0] = 4
            it[1] = 5
        }
        val recent100 = IntArray(1_000).also {
            it[0] = 12
            it[1] = 10
        }
        val recent300 = IntArray(1_000).also {
            it[0] = 20
            it[1] = 20
        }
        val decay = DoubleArray(1_000).also {
            it[0] = 2.0
            it[1] = 5.0
        }
        val weights = doubleArrayOf(0.5, 0.3, 0.2)

        val overall = (counts[0] + 1.0) / (counts.sum() + 1_000.0)
        val r30 = (recent30[0] + 1.0) / (recent30.sum() + 1_000.0)
        val r100 = (recent100[0] + 1.0) / (recent100.sum() + 1_000.0)
        val r300 = (recent300[0] + 1.0) / (recent300.sum() + 1_000.0)
        val decayed = (decay[0] + 1.0) / (decay.sum() + 1_000.0)
        val blended = 0.30 * overall + 0.20 * r30 + 0.20 * r100 + 0.10 * r300 + 0.20 * decayed
        val adaptive = weights[0] * overall + weights[1] * r100 +
            weights[2] * (0.60 * overall + 0.40 * r100)
        val expected = 0.50 * blended + 0.50 * adaptive

        val ranked = ThreeDigitV32ShadowEngine.rankFinalCandidates(
            counts = counts,
            recent30Counts = recent30,
            recent100Counts = recent100,
            recent300Counts = recent300,
            decayScores = decay,
            methodWeights = weights,
            nonUniformAt05 = true,
            limit = 1_000
        )
        val zero = ranked.single { it.code == "000" }

        assertEquals(expected, zero.score, 1e-15)
        assertEquals(10, zero.totalCount)
        assertEquals(4, zero.recent30Count)
        assertEquals(12, zero.recent100Count)
        assertEquals(20, zero.recent300Count)
        assertEquals(2.0, zero.decayedWeight, 0.0)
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
