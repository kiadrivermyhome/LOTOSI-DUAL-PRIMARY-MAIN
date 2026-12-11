package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ThreeDigitProspectiveSpecialShadowEngineTest {
    private val evidence = mapOf(
        PrimarySource.XSKT_COM_VN.name to "a".repeat(64),
        PrimarySource.MINH_CHINH.name to "b".repeat(64)
    )

    private fun snapshot(
        productId: String = LotteryProduct.MAX_3D.productId,
        drawCount: Int = 160,
        specialCodeFactory: (Int) -> List<String> = { index ->
            listOf(
                ((index * 7 + 5) % 1000).toString().padStart(3, '0'),
                ((index * 13 + 11) % 1000).toString().padStart(3, '0')
            )
        },
        nonSpecialOffset: Int = 0
    ): DatasetSnapshot {
        val product = LotteryProduct.entries.single { it.productId == productId }
        val pool = requireNotNull(LotteryDataPool.forProduct(productId))
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val slot = product.drawSlots.single { it.slotId == "EVENING" }
        val dates = generateSequence(LocalDate.of(2026, 10, 1)) { it.plusDays(1) }
            .filter { product.isScheduled(it.dayOfWeek, "EVENING") }
            .take(drawCount)
            .toList()
        val draws = (0 until drawCount).map { index ->
            val special = specialCodeFactory(index).distinct()
            require(special.size == 2 && special.all { it.matches(Regex("\\d{3}")) })
            val remaining = (0..999).asSequence()
                .map { ((it + index * 19 + nonSpecialOffset) % 1000).toString().padStart(3, '0') }
                .filterNot { it in special }
                .take(18)
                .toList()
            val values = special + remaining
            DatasetSnapshotDraw(
                identity = DrawIdentity(
                    productId,
                    (1594 + index).toString().padStart(5, '0'),
                    dates[index].atTime(slot.windowStart).atZone(zone).toInstant(),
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
    fun preservesLegacyFourMethodGoldenRankingsAndAdaptiveWeights() {
        val result = ThreeDigitProspectiveSpecialShadowEngine.evaluate(snapshot())
        assertTrue("Expected READY, received $result", result is ThreeDigitProspectiveShadowResult.READY)
        val output = (result as ThreeDigitProspectiveShadowResult.READY).output

        assertEquals("SHADOW", output.mode)
        assertEquals("three.special.prospective.shadow", output.predictorId)
        assertEquals(160, output.trainingDrawCount)
        assertEquals(12, output.developmentTargetCount)
        assertEquals(listOf(0, 0, 0), output.developmentMethodHits)
        output.adaptiveMethodWeights.forEach { assertEquals(1.0 / 3.0, it, 1e-12) }
        assertEquals(
            listOf("012", "013", "026", "076", "089", "090", "103", "180", "194", "271"),
            output.methods[0].candidates.map { it.code }
        )
        val recentGolden = listOf("013", "090", "467", "558", "649", "740", "817", "831", "908", "922")
        assertEquals(recentGolden, output.methods[1].candidates.map { it.code })
        assertEquals(recentGolden, output.methods[2].candidates.map { it.code })
        assertEquals(recentGolden, output.methods[3].candidates.map { it.code })
        assertTrue(output.methods.all { it.candidates.size == 10 })
        assertTrue(output.methods.flatMap { it.candidates }.all { it.code.matches(Regex("\\d{3}")) })
        assertEquals(snapshot().draws.last().identity.drawId, output.sourceLatestDrawId)
    }

    @Test
    fun ignoresAllNonSpecialPrizeGroups() {
        val original = snapshot()
        val changedNonSpecial = original.draws.map { draw ->
            val payload = draw.payload as LotteryResultPayload.ThreeDigitDraw
            val changed = payload.prizeGroups.toMutableMap()
            changed["FIRST"] = listOf("901", "902", "903", "904")
            changed["SECOND"] = listOf("905", "906", "907", "908", "909", "910")
            changed["THIRD"] = listOf("911", "912", "913", "914", "915", "916", "917", "918")
            draw.copy(payload = payload.copy(prizeGroups = changed))
        }
        val otherSnapshot = DatasetSnapshotCodec.create(
            productId = original.productId,
            poolId = original.poolId,
            drawSlot = original.drawSlot,
            cutoffAt = original.cutoffAt,
            draws = changedNonSpecial
        )
        val first = (ThreeDigitProspectiveSpecialShadowEngine.evaluate(original)
            as ThreeDigitProspectiveShadowResult.READY).output
        val second = (ThreeDigitProspectiveSpecialShadowEngine.evaluate(otherSnapshot)
            as ThreeDigitProspectiveShadowResult.READY).output
        assertEquals(first.developmentMethodHits, second.developmentMethodHits)
        assertEquals(first.adaptiveMethodWeights, second.adaptiveMethodWeights)
        assertEquals(first.methods, second.methods)
    }

    @Test
    fun max3dAndMax3dProRemainSeparate() {
        val max3d = (ThreeDigitProspectiveSpecialShadowEngine.evaluate(snapshot())
            as ThreeDigitProspectiveShadowResult.READY).output
        val max3dPro = (ThreeDigitProspectiveSpecialShadowEngine.evaluate(
            snapshot(LotteryProduct.MAX_3D_PRO.productId, nonSpecialOffset = 7)
        ) as ThreeDigitProspectiveShadowResult.READY).output

        assertEquals(LotteryProduct.MAX_3D.productId, max3d.productId)
        assertEquals(LotteryDataPool.THREED_SHARED_POOL.poolId, max3d.poolId)
        assertEquals(LotteryProduct.MAX_3D_PRO.productId, max3dPro.productId)
        assertEquals(LotteryDataPool.MAX_3D_PRO_POOL.poolId, max3dPro.poolId)
        assertTrue(max3d.inputSnapshotId != max3dPro.inputSnapshotId)
        assertTrue(max3d.historyFingerprint != max3dPro.historyFingerprint)
    }

    @Test
    fun rejectsNon3dProductsAndHistoryShorterThan100Draws() {
        val product = LotteryProduct.MEGA_6_45
        val pool = requireNotNull(LotteryDataPool.forProduct(product.productId))
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val dates = generateSequence(LocalDate.of(2026, 10, 1)) { it.plusDays(1) }
            .filter { product.isScheduled(it.dayOfWeek, "EVENING") }
            .take(100)
            .toList()
        val megaDraws = dates.mapIndexed { index, date ->
            DatasetSnapshotDraw(
                DrawIdentity(
                    product.productId, (1594 + index).toString().padStart(5, '0'),
                    date.atTime(18, 0).atZone(zone).toInstant(), "EVENING"
                ),
                LotteryResultPayload.NumberDraw(
                    product.productId, listOf("1", "2", "3", "4", "5", "6")
                ),
                evidence
            )
        }
        val megaSnapshot = DatasetSnapshotCodec.create(
            product.productId, pool.poolId, "EVENING",
            dates.last().atTime(18, 0).atZone(zone).toInstant().plusSeconds(60), megaDraws
        )
        assertTrue(
            ThreeDigitProspectiveSpecialShadowEngine.evaluate(megaSnapshot)
                is ThreeDigitProspectiveShadowResult.REJECTED
        )
        assertTrue(
            ThreeDigitProspectiveSpecialShadowEngine.evaluate(snapshot(drawCount = 99))
                is ThreeDigitProspectiveShadowResult.REJECTED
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
        val invalid = original.copy(draws = original.draws + future)
        val result = ThreeDigitProspectiveSpecialShadowEngine.evaluate(invalid)
        assertTrue(result is ThreeDigitProspectiveShadowResult.REJECTED)
        assertTrue((result as ThreeDigitProspectiveShadowResult.REJECTED).reason.contains("cutoff"))
    }
}
