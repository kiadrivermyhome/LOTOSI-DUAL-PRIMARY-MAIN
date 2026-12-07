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

    private fun snapshot(historyDays: Long): DatasetSnapshot {
        val dates = listOf(cutoffDate.minusDays(historyDays), cutoffDate)
        val draws = dates.mapIndexed { index, date ->
            val id = "history-window-$index"
            DatasetSnapshotDraw(
                identity = DrawIdentity(
                    productId = LotteryProduct.MEGA_6_45.productId,
                    drawId = id,
                    drawAt = date.atTime(18, 0).atZone(zone).toInstant(),
                    drawSlot = "EVENING"
                ),
                payload = LotteryResultPayload.NumberDraw(
                    LotteryProduct.MEGA_6_45.productId,
                    if (index == 0) listOf("1", "2", "3", "4", "5", "6")
                    else listOf("7", "8", "9", "10", "11", "12")
                ),
                evidenceRecordIdsBySource = mapOf(
                    "XSKT_COM_VN" to "a".repeat(64),
                    "MINH_CHINH" to "b".repeat(64)
                )
            )
        }
        return DatasetSnapshotCodec.create(
            productId = LotteryProduct.MEGA_6_45.productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(LotteryProduct.MEGA_6_45.productId)).poolId,
            drawSlot = "EVENING",
            cutoffAt = cutoffDate.atTime(23, 59).atZone(zone).toInstant(),
            draws = draws
        )
    }

    @Test
    fun exactly365CalendarDaysPasses() {
        val decision = TrainingHistoryWindowPolicy.evaluate(snapshot(365L))
        assertTrue(decision.eligible)
        assertEquals(365L, decision.minimumHistoryDays)
        assertEquals(365L, decision.observedHistoryDays)
        assertEquals(cutoffDate.minusDays(365), decision.oldestDrawDate)
    }

    @Test
    fun 364CalendarDaysIsRejected() {
        val decision = TrainingHistoryWindowPolicy.evaluate(snapshot(364L))
        assertFalse(decision.eligible)
        assertEquals(364L, decision.observedHistoryDays)
        assertTrue(decision.reason.contains("365"))
    }

    @Test
    fun missingHistoryCannotPass() {
        assertEquals(0L, TrainingHistoryWindowPolicy.historySpanDays(cutoffDate, null))
    }
}
