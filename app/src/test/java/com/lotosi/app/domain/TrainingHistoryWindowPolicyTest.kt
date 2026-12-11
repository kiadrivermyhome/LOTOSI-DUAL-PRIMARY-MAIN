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

    private fun nonLottoSnapshot(
        productId: String = LotteryProduct.MEGA_6_45.productId,
        omitScheduledDate: LocalDate? = null,
        duplicateScheduledDate: LocalDate? = null,
        unscheduledDate: LocalDate? = null,
        sparse365DaySpan: Boolean = false,
        historyCalendarDays: Int = 372
    ): DatasetSnapshot {
        val product = requireNotNull(LotteryProduct.entries.singleOrNull { it.productId == productId })
        require(productId != LotteryProduct.LOTTO_5_35.productId)
        val slot = product.drawSlots.single()
        val firstRequiredDate = cutoffDate.minusDays(historyCalendarDays - 1L)
        val windowDates = (0 until historyCalendarDays)
            .map { firstRequiredDate.plusDays(it.toLong()) }
        val scheduledDates = windowDates.filter { product.isScheduled(it.dayOfWeek, slot.slotId) }
        val selectedDates = if (sparse365DaySpan) {
            var oldDate = firstRequiredDate.minusDays(4)
            while (oldDate.dayOfWeek !in product.drawDays) oldDate = oldDate.minusDays(1)
            listOf(oldDate, scheduledDates.last())
        } else {
            scheduledDates.filter { it != omitScheduledDate }
        }

        fun draw(date: LocalDate, suffix: String = "") = DatasetSnapshotDraw(
            identity = DrawIdentity(
                productId,
                "history-window-$productId-$date$suffix",
                date.atTime(slot.windowStart).atZone(zone).toInstant().plusSeconds(if (suffix.isEmpty()) 0 else 1),
                slot.slotId
            ),
            payload = when (product) {
                LotteryProduct.MEGA_6_45 -> LotteryResultPayload.NumberDraw(
                    productId, listOf("1", "2", "3", "4", "5", "6")
                )
                LotteryProduct.POWER_6_55 -> LotteryResultPayload.NumberDraw(
                    productId, listOf("1", "2", "3", "4", "5", "6"), "55"
                )
                LotteryProduct.MAX_3D, LotteryProduct.MAX_3D_PRO -> LotteryResultPayload.ThreeDigitDraw(
                    productId,
                    mapOf(
                        "SPECIAL" to listOf("000", "001"),
                        "FIRST" to listOf("002", "003", "004", "005"),
                        "SECOND" to listOf("006", "007", "008", "009", "010", "011"),
                        "THIRD" to listOf("012", "013", "014", "015", "016", "017", "018", "019")
                    )
                )
                LotteryProduct.LOTTO_5_35 -> error("Lotto must use its unified-session fixture.")
            },
            evidenceRecordIdsBySource = sourceIds
        )

        val draws = selectedDates.map { draw(it) }.toMutableList()
        duplicateScheduledDate?.let { date -> draws += draw(date, "-duplicate") }
        unscheduledDate?.let { date -> draws += draw(date, "-unscheduled") }

        return DatasetSnapshotCodec.create(
            productId = productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(productId)).poolId,
            drawSlot = slot.slotId,
            cutoffAt = cutoffDate.atTime(23, 59).atZone(zone).toInstant(),
            draws = draws.sortedBy { it.identity.drawAt }
        )
    }

    private fun lottoSnapshot(
        omitNightOn: LocalDate? = null,
        duplicateDayOn: LocalDate? = null,
        historyCalendarDays: Int = TrainingHistoryWindowPolicy.MINIMUM_HISTORY_DAYS.toInt()
    ): DatasetSnapshot {
        val productId = "LOTTO_5_35"
        val draws = mutableListOf<DatasetSnapshotDraw>()
        for (offset in 0 until historyCalendarDays) {
            val date = cutoffDate.minusDays((historyCalendarDays - 1L - offset).toLong())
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
    fun moreThan365ObservedDaysWithEveryScheduledDrawPassesForAllNonLottoProducts() {
        listOf(
            LotteryProduct.MEGA_6_45,
            LotteryProduct.POWER_6_55,
            LotteryProduct.MAX_3D,
            LotteryProduct.MAX_3D_PRO
        ).forEach { product ->
            val decision = TrainingHistoryWindowPolicy.evaluate(
                nonLottoSnapshot(product.productId)
            )
            val slotId = product.drawSlots.single().slotId
            assertTrue("${product.productId}: ${decision.reason}", decision.eligible)
            assertEquals(366L, decision.minimumHistoryDays)
            assertTrue(decision.observedHistoryDays > 365L)
            assertEquals(
                decision.expectedScheduledDrawCountBySlot[slotId],
                decision.coveredScheduledDrawCountBySlot[slotId]
            )
            assertTrue(decision.expectedScheduledDrawCountBySlot.getValue(slotId) > 0)
            assertEquals(0, decision.missingScheduledDrawCountBySlot.getValue(slotId))
            assertEquals(0, decision.duplicateScheduledDrawCountBySlot.getValue(slotId))
        }
    }

    @Test
    fun exactly365CalendarDaysAreInsufficientForAutomaticTraining() {
        val decision = TrainingHistoryWindowPolicy.evaluate(
            nonLottoSnapshot(historyCalendarDays = 365)
        )
        assertFalse(decision.eligible)
        assertEquals(366L, decision.minimumHistoryDays)
        assertTrue(decision.observedHistoryDays < 366L)
        assertTrue(decision.reason.contains("schedule gap"))
    }

    @Test
    fun twoRowsSpanningMoreThan365DaysCannotPassWithMissingScheduledDraws() {
        val snapshot = nonLottoSnapshot(sparse365DaySpan = true)
        val oldSpanDays = TrainingHistoryWindowPolicy.historySpanDays(
            cutoffDate,
            snapshot.draws.minOf { it.identity.drawAt.atZone(zone).toLocalDate() }
        )
        assertTrue("Fixture must reproduce the old sparse-span false positive.", oldSpanDays >= 365L)

        val decision = TrainingHistoryWindowPolicy.evaluate(snapshot)
        assertFalse(decision.eligible)
        assertTrue(decision.reason.contains("schedule gap"))
        assertTrue(decision.missingScheduledDrawCountBySlot.getValue("EVENING") > 0)
    }

    @Test
    fun oneMissingScheduledDrawIsRejectedAndReportedByDate() {
        val product = LotteryProduct.MEGA_6_45
        val firstRequiredDate = cutoffDate.minusDays(365)
        val missingDate = (0 until 366)
            .map { firstRequiredDate.plusDays(it.toLong()) }
            .first { product.isScheduled(it.dayOfWeek, "EVENING") }

        val decision = TrainingHistoryWindowPolicy.evaluate(
            nonLottoSnapshot(omitScheduledDate = missingDate)
        )
        assertFalse(decision.eligible)
        assertTrue(decision.reason.contains(missingDate.toString()))
        assertEquals(1, decision.missingScheduledDrawCountBySlot.getValue("EVENING"))
        assertEquals(
            listOf(missingDate),
            decision.missingScheduledDrawDatePreviewBySlot.getValue("EVENING")
        )
    }

    @Test
    fun duplicateAndUnscheduledDrawDatesAreRejected() {
        val product = LotteryProduct.MEGA_6_45
        val firstRequiredDate = cutoffDate.minusDays(364)
        val scheduledDate = (0 until 365)
            .map { firstRequiredDate.plusDays(it.toLong()) }
            .first { product.isScheduled(it.dayOfWeek, "EVENING") }
        val unscheduledDate = (0 until 365)
            .map { firstRequiredDate.plusDays(it.toLong()) }
            .first { !product.isScheduled(it.dayOfWeek, "EVENING") }

        val duplicate = TrainingHistoryWindowPolicy.evaluate(
            nonLottoSnapshot(duplicateScheduledDate = scheduledDate)
        )
        assertFalse(duplicate.eligible)
        assertEquals(1, duplicate.duplicateScheduledDrawCountBySlot.getValue("EVENING"))
        assertEquals(
            listOf(scheduledDate),
            duplicate.duplicateScheduledDrawDatePreviewBySlot.getValue("EVENING")
        )

        val unscheduled = TrainingHistoryWindowPolicy.evaluate(
            nonLottoSnapshot(unscheduledDate = unscheduledDate)
        )
        assertFalse(unscheduled.eligible)
        assertEquals(1, unscheduled.unscheduledDrawDateCountBySlot.getValue("EVENING"))
        assertEquals(
            listOf(unscheduledDate),
            unscheduled.unscheduledDrawDatePreviewBySlot.getValue("EVENING")
        )
    }

    @Test
    fun lottoRequiresBothSessionsOnEveryDayFor366CalendarDays() {
        val complete = TrainingHistoryWindowPolicy.evaluate(lottoSnapshot())
        assertTrue(complete.reason, complete.eligible)
        assertEquals(366L, complete.minimumHistoryDays)
        assertEquals(366L, complete.observedHistoryDays)
        assertEquals(mapOf(DatasetSnapshotScope.ALL_SESSIONS to 366L), complete.historyDaysBySlot)
        assertEquals(mapOf("DAY_13" to 366L, "NIGHT_21" to 366L), complete.historyDaysBySessionSlot)
        assertEquals(mapOf("DAY_13" to 366, "NIGHT_21" to 366), complete.drawCountBySessionSlot)
        assertEquals(mapOf("DAY_13" to 366, "NIGHT_21" to 366), complete.expectedScheduledDrawCountBySlot)
        assertEquals(complete.expectedScheduledDrawCountBySlot, complete.coveredScheduledDrawCountBySlot)

        val exactly365 = TrainingHistoryWindowPolicy.evaluate(
            lottoSnapshot(historyCalendarDays = 365)
        )
        assertFalse(exactly365.eligible)
        assertEquals(366L, exactly365.minimumHistoryDays)
        assertTrue(exactly365.reason.contains("schedule gap"))

        val missingNight = TrainingHistoryWindowPolicy.evaluate(
            lottoSnapshot(omitNightOn = cutoffDate.minusDays(20))
        )
        assertFalse(missingNight.eligible)
        assertTrue(missingNight.reason.contains("NIGHT_21=0"))
        assertEquals(1, missingNight.missingScheduledDrawCountBySlot.getValue("NIGHT_21"))

        val duplicateDay = TrainingHistoryWindowPolicy.evaluate(
            lottoSnapshot(duplicateDayOn = cutoffDate.minusDays(20))
        )
        assertFalse(duplicateDay.eligible)
        assertTrue(duplicateDay.reason.contains("DAY_13=2"))
        assertEquals(1, duplicateDay.duplicateScheduledDrawCountBySlot.getValue("DAY_13"))
    }

    @Test
    fun missingHistoryCannotPass() {
        assertEquals(0L, TrainingHistoryWindowPolicy.historySpanDays(cutoffDate, null))
    }
}
