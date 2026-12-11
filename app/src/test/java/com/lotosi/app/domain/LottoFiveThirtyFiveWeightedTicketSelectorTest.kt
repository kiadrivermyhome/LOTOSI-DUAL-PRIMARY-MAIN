package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class LottoFiveThirtyFiveWeightedTicketSelectorTest {
    private fun snapshot(): DatasetSnapshot {
        val cutoff = Instant.parse("2026-12-11T16:00:00Z")
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val product = LotteryProduct.LOTTO_5_35
        val draws = buildList {
            var index = 0
            for (dayOffset in 0..5) {
                val date = LocalDate.of(2026, 12, 6).plusDays(dayOffset.toLong())
                for (slot in product.drawSlots) {
                    val at = date.atTime(slot.windowStart).atZone(zone).toInstant()
                    if (!at.isBefore(cutoff)) continue
                    val start = (index % 35) + 1
                    val main = listOf(0, 4, 11, 19, 28).map { ((start + it - 1) % 35) + 1 }
                    val drawId = (1041 + index).toString().padStart(5, '0')
                    add(
                        DatasetSnapshotDraw(
                            DrawIdentity(product.productId, drawId, at, slot.slotId),
                            LotteryResultPayload.NumberDraw(
                                product.productId, main.map(Int::toString), ((index % 12) + 1).toString()
                            ),
                            mapOf("XSKT_COM_VN" to "a".repeat(64), "MINH_CHINH" to "b".repeat(64))
                        )
                    )
                    index++
                }
            }
        }
        return DatasetSnapshotCodec.create(
            product.productId, LotteryDataPool.LOTTO_POOL.poolId,
            DatasetSnapshotScope.ALL_SESSIONS, cutoff, draws
        )
    }

    @Test
    fun emitsDeterministicFiveNumberTicketsAndOneIndependentBonusEach() {
        val source = snapshot()
        val scored = (LottoFiveThirtyFiveOnlineLogisticShadowEngine.evaluate(source)
            as LottoFiveThirtyFiveOnlineLogisticShadowResult.READY).output
        val request = LottoFiveThirtyFiveShadowTicketRequest("NIGHT_21", 7, 918273L)

        val first = LottoFiveThirtyFiveWeightedTicketSelector.select(source, scored, request)
            as LottoFiveThirtyFiveShadowTicketResult.READY
        val second = LottoFiveThirtyFiveWeightedTicketSelector.select(source, scored, request)
            as LottoFiveThirtyFiveShadowTicketResult.READY

        assertEquals(first.selection.tickets, second.selection.tickets)
        assertEquals(7, first.selection.tickets.size)
        assertEquals("NIGHT_21", first.selection.targetDrawSlot)
        assertEquals(DatasetSnapshotScope.ALL_SESSIONS, first.selection.trainingInputScope)
        assertEquals(35, first.selection.mainCandidateProfiles.size)
        assertEquals(12, first.selection.bonusCandidateProfiles.size)
        assertEquals(7, first.selection.tickets.map { it.mainNumbers.joinToString("-") }.distinct().size)
        first.selection.tickets.forEach { ticket ->
            assertEquals(5, ticket.mainNumbers.size)
            assertEquals(ticket.mainNumbers.sorted(), ticket.mainNumbers)
            assertEquals(5, ticket.mainNumbers.distinct().size)
            assertTrue(ticket.mainNumbers.all { it in 1..35 })
            assertTrue(ticket.bonusNumber in 1..12)
            assertTrue(ticket.mainModelScore.isFinite())
            assertTrue(ticket.bonusScore.isFinite())
        }
    }
}
