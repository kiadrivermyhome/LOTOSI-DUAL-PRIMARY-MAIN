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

    private fun lottoSnapshot(historyDaysBySlot: Map<String, Long>): DatasetSnapshot {
        val productId = "LOTTO_5_35"
        val draws = LotteryProduct.LOTTO_5_35.drawSlots.flatMap { slot ->
            val historyDays = historyDaysBySlot[slot.slotId] ?: return@flatMap emptyList()
            listOf(cutoffDate.minusDays(historyDays), cutoffDate).mapIndexed { index, date ->
                val id = "history-window-lotto-${slot.slotId}-$index"
                DatasetSnapshotDraw(
                    identity = DrawIdentity(
                        productId,
                        id,
                        date.atTime(slot.windowStart).atZone(zone).toInstant(),
                        slot.slotId
                    ),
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
    fun lottoUsesOneAllSessionsStreamButRequires365DaysForEachSession() {
        val complete = TrainingHistoryWindowPolicy.evaluate(
            lottoSnapshot(mapOf("DAY_13" to 365L, "NIGHT_21" to 365L))
        )
        assertTrue(complete.eligible)
        assertEquals(365L, complete.minimumHistoryDays)
        assertEquals(365L, complete.observedHistoryDays)
        assertEquals(
            mapOf("DAY_13" to 365L, "NIGHT_21" to 365L),
            complete.historyDaysBySlot
        )

        val missingNight = TrainingHistoryWindowPolicy.evaluate(
            lottoSnapshot(mapOf("DAY_13" to 365L))
        )
        assertFalse("A complete DAY_13 history cannot compensate for missing NIGHT_21.", missingNight.eligible)
        assertEquals(0L, missingNight.historyDaysBySlot["NIGHT_21"])
        assertTrue(missingNight.reason.contains("NIGHT_21=0"))

        val nightShortByOneDay = TrainingHistoryWindowPolicy.evaluate(
            lottoSnapshot(mapOf("DAY_13" to 365L, "NIGHT_21" to 364L))
        )
        assertFalse(nightShortByOneDay.eligible)
        assertEquals(364L, nightShortByOneDay.observedHistoryDays)
        assertTrue(nightShortByOneDay.reason.contains("NIGHT_21=364"))
    }

    @Test
    fun missingHistoryCannotPass() {
        assertEquals(0L, TrainingHistoryWindowPolicy.historySpanDays(cutoffDate, null))
    }
}
