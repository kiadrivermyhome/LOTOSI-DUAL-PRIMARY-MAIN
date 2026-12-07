package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SixNumberHotColdWeightedTicketSelectorTest {
    private val evidence = mapOf(
        PrimarySource.XSKT_COM_VN.name to "a".repeat(64),
        PrimarySource.MINH_CHINH.name to "b".repeat(64)
    )

    private fun snapshot(
        product: LotteryProduct,
        drawCount: Int = 60
    ): DatasetSnapshot {
        val slot = product.drawSlots.single()
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val dates = generateSequence(LocalDate.of(2026, 1, 1)) { it.plusDays(1) }
            .filter { product.isScheduled(it.dayOfWeek, slot.slotId) }
            .take(drawCount)
            .toList()

        // Numbers 1-5 are consistently frequent; the sixth value rotates through
        // the lower part of the field to exercise hot, neutral and cold profiles.
        val rows = (0 until drawCount).map { index ->
            val rotating = 6 + (index % 40)
            (1..5).map(Int::toString) + rotating.toString()
        }
        val draws = rows.mapIndexed { index, numbers ->
            DatasetSnapshotDraw(
                identity = DrawIdentity(
                    product.productId,
                    "weighted-selector-${product.productId}-$index",
                    dates[index].atTime(slot.windowStart).atZone(zone).toInstant(),
                    slot.slotId
                ),
                payload = LotteryResultPayload.NumberDraw(
                    product.productId,
                    numbers,
                    if (product == LotteryProduct.POWER_6_55) "55" else null
                ),
                evidenceRecordIdsBySource = evidence
            )
        }

        return DatasetSnapshotCodec.create(
            productId = product.productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(product.productId)).poolId,
            drawSlot = slot.slotId,
            cutoffAt = dates.last().atTime(slot.windowStart).atZone(zone).toInstant().plusSeconds(60),
            draws = draws
        )
    }

    private fun select(
        product: LotteryProduct,
        ticketCount: Int = 1,
        seed: Long = 20261207L
    ): SixNumberWeightedTicketSelection {
        val snapshot = snapshot(product)
        val scored = SixNumberOnlineLogisticShadowEngine.evaluate(snapshot)
            as SixNumberOnlineLogisticShadowResult.READY
        val result = SixNumberHotColdWeightedTicketSelector.select(
            snapshot,
            scored.output,
            SixNumberWeightedTicketRequest(ticketCount, seed)
        )
        assertTrue("Expected READY, received " + result, result is SixNumberWeightedTicketResult.READY)
        return (result as SixNumberWeightedTicketResult.READY).selection
    }

    @Test
    fun generatesSixUniqueInRangeNumbersForMegaAndPower() {
        listOf(LotteryProduct.MEGA_6_45, LotteryProduct.POWER_6_55).forEach { product ->
            val selection = select(product)
            val ticket = selection.tickets.single()

            assertEquals("SHADOW", selection.mode)
            assertEquals(product.productId, selection.productId)
            assertEquals(6, ticket.numbers.size)
            assertEquals(6, ticket.numbers.distinct().size)
            assertEquals(ticket.numbers.sorted(), ticket.numbers)
            assertTrue(ticket.numbers.all { it in 1..product.mainNumberMax!! })
            assertEquals(6, ticket.profiles.size)
            assertEquals(6, ticket.hotCount + ticket.neutralCount + ticket.coldCount)
        }
    }

    @Test
    fun classifiesHeatFromHistoryAndMixesEveryAvailableBandInEachTicket() {
        listOf(LotteryProduct.MEGA_6_45, LotteryProduct.POWER_6_55).forEach { product ->
            val selection = select(product, ticketCount = 5)
            val availableBands = selection.candidateProfiles.map { it.heatBand }.toSet()

            assertTrue(availableBands.contains(SixNumberHeatBand.HOT))
            assertTrue(availableBands.contains(SixNumberHeatBand.NEUTRAL))
            assertTrue(availableBands.contains(SixNumberHeatBand.COLD))

            selection.tickets.forEach { ticket ->
                assertTrue(ticket.hotCount >= 1)
                assertTrue(ticket.neutralCount >= 1)
                assertTrue(ticket.coldCount >= 1)
                assertEquals(6, ticket.hotCount + ticket.neutralCount + ticket.coldCount)
            }
        }
    }

    @Test
    fun sameSeedAndSameSnapshotReproduceExactlyTheSameTickets() {
        val first = select(LotteryProduct.MEGA_6_45, ticketCount = 10, seed = 714L)
        val second = select(LotteryProduct.MEGA_6_45, ticketCount = 10, seed = 714L)

        assertEquals(first.tickets, second.tickets)
        assertEquals(714L, first.randomSeed)
        assertEquals(first.inputSnapshotId, second.inputSnapshotId)
    }

    @Test
    fun differentSeedsCanProduceDifferentWeightedCombinations() {
        val first = select(LotteryProduct.POWER_6_55, seed = 1001L)
        val second = select(LotteryProduct.POWER_6_55, seed = 1002L)

        assertNotEquals(first.tickets.single().numbers, second.tickets.single().numbers)
    }

    @Test
    fun multipleTicketsAreDifferentCombinationsAndMayStillShareCandidates() {
        val selection = select(LotteryProduct.MEGA_6_45, ticketCount = 20, seed = 5050L)
        val combinations = selection.tickets.map { it.numbers.joinToString("-") }

        assertEquals(20, selection.tickets.size)
        assertEquals(20, combinations.distinct().size)
        assertTrue(selection.tickets.all { it.numbers.size == 6 && it.numbers.distinct().size == 6 })
    }

    @Test
    fun rejectsScorerOutputFromAnotherSnapshot() {
        val megaSnapshot = snapshot(LotteryProduct.MEGA_6_45)
        val powerSnapshot = snapshot(LotteryProduct.POWER_6_55)
        val powerOutput = (
            SixNumberOnlineLogisticShadowEngine.evaluate(powerSnapshot)
                as SixNumberOnlineLogisticShadowResult.READY
            ).output

        val result = SixNumberHotColdWeightedTicketSelector.select(
            megaSnapshot,
            powerOutput,
            SixNumberWeightedTicketRequest(1, 1L)
        )

        assertTrue(result is SixNumberWeightedTicketResult.REJECTED)
        assertTrue((result as SixNumberWeightedTicketResult.REJECTED).reason.contains("snapshot"))
    }

    @Test
    fun rejectsInvalidTicketCount() {
        val snapshot = snapshot(LotteryProduct.MEGA_6_45)
        val scored = (
            SixNumberOnlineLogisticShadowEngine.evaluate(snapshot)
                as SixNumberOnlineLogisticShadowResult.READY
            ).output

        listOf(0, 101).forEach { count ->
            val result = SixNumberHotColdWeightedTicketSelector.select(
                snapshot,
                scored,
                SixNumberWeightedTicketRequest(count, 2L)
            )
            assertTrue(result is SixNumberWeightedTicketResult.REJECTED)
        }
    }

    @Test
    fun rejectsDuplicateOrIncompleteScoreUniverse() {
        val snapshot = snapshot(LotteryProduct.MEGA_6_45)
        val scored = (
            SixNumberOnlineLogisticShadowEngine.evaluate(snapshot)
                as SixNumberOnlineLogisticShadowResult.READY
            ).output
        val malformed = scored.copy(scoresByNumber = scored.scoresByNumber.dropLast(1))

        val result = SixNumberHotColdWeightedTicketSelector.select(
            snapshot,
            malformed,
            SixNumberWeightedTicketRequest(1, 3L)
        )

        assertTrue(result is SixNumberWeightedTicketResult.REJECTED)
    }
}
