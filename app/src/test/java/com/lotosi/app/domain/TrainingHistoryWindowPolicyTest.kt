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

    private fun lottoSnapshot(
        omitNightOn: LocalDate? = null,
        duplicateDayOn: LocalDate? = null
    ): DatasetSnapshot {
        val productId = "LOTTO_5_35"
        val draws = mutableListOf<DatasetSnapshotDraw>()
        for (offset in 0 until 365) {
            val date = cutoffDate.minusDays((364 - offset).toLong())
            for (slotId in listOf("DAY_13", "NIGHT_21")) {
                if (slotId == "NIGHT_21" && date == omitNightOn) continue
                val slot = LotteryProduct.LOTTO_5_35.drawSlots.single { it.slotId == slotId }
                draws += DatasetSnapshotDraw(
                    identity = DrawIdentity(
                        productId,
                        "history-window-lotto-$slotId-$date",
                        date.atTime(slot.windowStart).atZone(zone).toInstant(),
                        slotId
                    ),
                    payload = LotteryResultPayload.NumberDraw(
                        productId,
                        listOf("1", "2", "3", "4", "5"),
                        "12"
                    ),
                    evidenceRecordIdsBySource = sourceIds
                )
                if (slotId == "DAY_13" && date == duplicateDayOn) {
                    draws += DatasetSnapshotDraw(
                        identity = DrawIdentity(
                            productId,
                            "history-window-lotto-$slotId-$date-duplicate",
                            date.atTime(slot.windowStart).atZone(zone).toInstant().plusSeconds(1),
                            slotId
                        ),
                        payload = LotteryResultPayload.NumberDraw(
                            productId,
                            listOf("1", "2", "3", "4", "5"),
                            "12"
                        ),
                        evidenceRecordIdsBySource = sourceIds
                    )
                }
            }
        }
        return DatasetSnapshotCodec.create(
            productId = productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(productId)).poolId,
            drawSlot = DatasetSnapshotScope.ALL_SESSIONS,
            cutoffAt = cutoffDate.atTime(23, 59).atZone(zone).toInstant(),
            draws = draws.sortedBy { it.identity.drawAt }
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
    fun lottoRequiresBothSessionsOnEveryDayFor365CalendarDays() {
        val complete = TrainingHistoryWindowPolicy.evaluate(lottoSnapshot())
        assertTrue(complete.reason, complete.eligible)
        assertEquals(365L, complete.minimumHistoryDays)
        assertEquals(365L, complete.observedHistoryDays)
        assertEquals(mapOf(DatasetSnapshotScope.ALL_SESSIONS to 365L), complete.historyDaysBySlot)
        assertEquals(mapOf("DAY_13" to 365L, "NIGHT_21" to 365L), complete.historyDaysBySessionSlot)
        assertEquals(mapOf("DAY_13" to 365, "NIGHT_21" to 365), complete.drawCountBySessionSlot)
        assertTrue(complete.reason.contains("365"))

        val missingNight = TrainingHistoryWindowPolicy.evaluate(
            lottoSnapshot(omitNightOn = cutoffDate.minusDays(20))
        )
        assertFalse(missingNight.eligible)
        assertTrue(missingNight.reason.contains("NIGHT_21=0"))

        val duplicateDay = TrainingHistoryWindowPolicy.evaluate(
            lottoSnapshot(duplicateDayOn = cutoffDate.minusDays(20))
        )
        assertFalse(duplicateDay.eligible)
        assertTrue(duplicateDay.reason.contains("DAY_13=2"))
    }

    @Test
    fun missingHistoryCannotPass() {
        assertEquals(0L, TrainingHistoryWindowPolicy.historySpanDays(cutoffDate, null))
    }
}
