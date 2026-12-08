package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TrainingHistoryWindowPolicyTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val cutoffDate = LocalDate.of(2026, 12, 7)
    private val sourceIds = mapOf("XSKT_COM_VN" to "a".repeat(64), "MINH_CHINH" to "b".repeat(64))

    private fun megaSnapshot(historyDays: Long): DatasetSnapshot {
        val dates = listOf(cutoffDate.minusDays(historyDays), cutoffDate)
        val draws = dates.mapIndexed { index, date ->
            val id = "history-window-mega-$index"
            DatasetSnapshotDraw(
                identity = DrawIdentity("MEGA_6_45", id, date.atTime(18, 0).atZone(zone).toInstant(), "EVENING"),
                payload = LotteryResultPayload.NumberDraw(
                    "MEGA_6_45",
                    if (index == 0) listOf("1", "2", "3", "4", "5", "6") else listOf("7", "8", "9", "10", "11", "12")
                ),
                evidenceRecordIdsBySource = sourceIds
            )
        }
        return DatasetSnapshotCodec.create(
            productId = "MEGA_6_45",
            poolId = requireNotNull(LotteryDataPool.forProduct("MEGA_6_45")).poolId,
            drawSlot = "EVENING",
            cutoffAt = cutoffDate.atTime(23, 59).atZone(zone).toInstant(),
            draws = draws
        )
    }

    private fun lottoSnapshot(historyDays: Long, includeNight: Boolean): DatasetSnapshot {
        val productId = "LOTTO_5_35"
        val slots = if (includeNight) listOf("DAY_13", "NIGHT_21") else listOf("DAY_13")
        val draws = slots.flatMap { slotId ->
            val slot = LotteryProduct.LOTTO_5_35.drawSlots.single { it.slotId == slotId }
            listOf(cutoffDate.minusDays(historyDays), cutoffDate).mapIndexed { index, date ->
                val id = "history-window-lotto-$slotId-$index"
                DatasetSnapshotDraw(
                    identity = DrawIdentity(productId, id, date.atTime(slot.windowStart).atZone(zone).toInstant(), slotId),
                    payload = LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5"), "12"),
                    evidenceRecordIdsBySource = sourceIds
                )
            }
        }.sortedBy { it.identity.drawAt }
        return DatasetSnapshotCodec.create(
            productId = productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(productId)).poolId,
            drawSlot = DatasetSnapshotScope.ALL_SESSIONS,
            cutoffAt = cutoffDate.atTime(23, 59).atZone(zone).toInstant(),
            draws = draws
        )
    }

    @Test
    fun exactly365CalendarDaysPasses() {
        val decision = TrainingHistoryWindowPolicy.evaluate(megaSnapshot(365L))
        assertTrue(decision.eligible)
        assertEquals(365L, decision.minimumHistoryDays)
        assertEquals(365L, decision.observedHistoryDays)
        assertEquals(cutoffDate.minusDays(365), decision.oldestDrawDate)
    }

    @Test
    fun historyOf364DaysIsRejected() {
        val decision = TrainingHistoryWindowPolicy.evaluate(megaSnapshot(364L))
        assertFalse(decision.eligible)
        assertEquals(364L, decision.observedHistoryDays)
        assertTrue(decision.reason.contains("365"))
    }

    @Test
    fun lottoUsesOneCombinedAllSessionsStreamAnd180DayMinimum() {
        val complete = TrainingHistoryWindowPolicy.evaluate(lottoSnapshot(180L, includeNight = true))
        assertTrue(complete.eligible)
        assertEquals(180L, complete.minimumHistoryDays)
        assertEquals(180L, complete.observedHistoryDays)
        assertEquals(mapOf(DatasetSnapshotScope.ALL_SESSIONS to 180L), complete.historyDaysBySlot)
        assertEquals(mapOf("DAY_13" to 2, "NIGHT_21" to 2), complete.drawCountBySessionSlot)
        assertEquals(mapOf("DAY_13" to 180L, "NIGHT_21" to 180L), complete.historyDaysBySessionSlot)
        assertTrue(complete.missingSessionSlots.isEmpty())

        val daySessionOnly = TrainingHistoryWindowPolicy.evaluate(
            lottoSnapshot(180L, includeNight = false)
        )
        assertFalse("A shared model cannot train on a snapshot missing NIGHT_21.", daySessionOnly.eligible)
        assertEquals(listOf("NIGHT_21"), daySessionOnly.missingSessionSlots)
        assertEquals(mapOf("DAY_13" to 2, "NIGHT_21" to 0), daySessionOnly.drawCountBySessionSlot)
        assertTrue(daySessionOnly.reason.contains("missing required draw sessions"))

        val insufficient = TrainingHistoryWindowPolicy.evaluate(lottoSnapshot(179L, includeNight = true))
        assertFalse(insufficient.eligible)
        assertEquals(179L, insufficient.observedHistoryDays)
        assertTrue(insufficient.reason.contains("180"))
    }

    @Test
    fun missingHistoryCannotPass() {
        assertEquals(0L, TrainingHistoryWindowPolicy.historySpanDays(cutoffDate, null))
    }
}
