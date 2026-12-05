package com.lotosi.app.domain

import org.junit.Assert.*
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class LotteryProductScheduleTest {
    @Test fun catalogContainsExactlyFiveAmericanStyleProducts() {
        assertEquals(
            setOf("POWER_6_55", "MAX_3D_PRO", "MEGA_6_45", "MAX_3D", "LOTTO_5_35"),
            LotteryProduct.entries.map { it.productId }.toSet()
        )
    }

    @Test fun catalogRetainsSaleStartAndFirstDrawDatesFromReference() {
        val expected = mapOf(
            "MEGA_6_45" to (LocalDate.of(2016, 7, 18) to LocalDate.of(2016, 7, 20)),
            "POWER_6_55" to (LocalDate.of(2017, 8, 1) to LocalDate.of(2017, 8, 1)),
            "MAX_3D" to (LocalDate.of(2019, 4, 20) to LocalDate.of(2019, 4, 22)),
            "MAX_3D_PRO" to (LocalDate.of(2021, 9, 13) to LocalDate.of(2021, 9, 14)),
            "LOTTO_5_35" to (LocalDate.of(2025, 6, 29) to LocalDate.of(2025, 6, 29))
        )

        assertEquals(5, expected.size)
        LotteryProduct.entries.forEach { product ->
            val dates = expected.getValue(product.productId)
            assertEquals(dates.first, product.saleStartDate)
            assertEquals(dates.second, product.firstDrawDate)
            assertFalse(product.firstDrawDate.isBefore(product.saleStartDate))
            assertTrue(product.firstDrawDate.dayOfWeek in product.drawDays)
        }
    }

    @Test fun powerAndMax3dProShareTuesdayThursdaySaturdaySchedule() {
        val expected = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY, DayOfWeek.SATURDAY)
        assertEquals(expected, LotteryProduct.POWER_6_55.drawDays)
        assertEquals(expected, LotteryProduct.MAX_3D_PRO.drawDays)
    }

    @Test fun megaAndMax3dHaveTheirOwnDistinctSchedules() {
        assertEquals(
            setOf(DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY, DayOfWeek.SUNDAY),
            LotteryProduct.MEGA_6_45.drawDays
        )
        assertEquals(
            setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
            LotteryProduct.MAX_3D.drawDays
        )
    }

    @Test fun lotto535HasTwoDistinctDailySessions() {
        val lotto = LotteryProduct.LOTTO_5_35
        assertEquals(DayOfWeek.entries.toSet(), lotto.drawDays)
        assertEquals(listOf("DAY_13", "NIGHT_21"), lotto.drawSlots.map { it.slotId })
        assertTrue(lotto.isScheduled(DayOfWeek.MONDAY, "DAY_13"))
        assertTrue(lotto.isScheduled(DayOfWeek.MONDAY, "NIGHT_21"))
    }

    @Test fun eveningWindowIsNotAnExactTimestamp() {
        val slot = LotteryProduct.MEGA_6_45.drawSlots.single()
        assertEquals(18, slot.windowStart.hour)
        assertEquals(0, slot.windowStart.minute)
        assertEquals(18, slot.windowEnd.hour)
        assertEquals(30, slot.windowEnd.minute)
    }

    @Test fun resultAvailabilityCutoffsAreIndependentFromDrawTimestamps() {
        val eveningProducts = listOf(
            LotteryProduct.POWER_6_55,
            LotteryProduct.MAX_3D_PRO,
            LotteryProduct.MEGA_6_45,
            LotteryProduct.MAX_3D
        )
        eveningProducts.forEach { product ->
            assertEquals(
                "All non-Lotto evening products use the 18:30 result cutoff: ${product.productId}",
                java.time.LocalTime.of(18, 30),
                product.drawSlots.single().resultAvailableAt
            )
        }

        val lotto = LotteryProduct.LOTTO_5_35
        assertEquals(java.time.LocalTime.of(13, 0), lotto.drawSlots[0].windowStart)
        assertEquals(java.time.LocalTime.of(13, 0), lotto.drawSlots[0].windowEnd)
        assertEquals(java.time.LocalTime.of(13, 10), lotto.drawSlots[0].resultAvailableAt)
        assertEquals(java.time.LocalTime.of(21, 0), lotto.drawSlots[1].windowStart)
        assertEquals(java.time.LocalTime.of(21, 0), lotto.drawSlots[1].windowEnd)
        assertEquals(java.time.LocalTime.of(21, 10), lotto.drawSlots[1].resultAvailableAt)
    }

    @Test fun unscheduledProductDayOrSlotIsRejected() {
        assertFalse(LotteryProduct.POWER_6_55.isScheduled(DayOfWeek.MONDAY, "EVENING"))
        assertFalse(LotteryProduct.LOTTO_5_35.isScheduled(DayOfWeek.MONDAY, "EVENING"))
    }

    @Test fun catalogExpandsToExactlySixUniqueProductSlotTasksInStableOrder() {
        val tasks = LotteryProduct.entries.flatMap { product ->
            product.drawSlots.map { slot -> product.productId to slot.slotId }
        }

        assertEquals(
            listOf(
                "POWER_6_55" to "EVENING",
                "MAX_3D_PRO" to "EVENING",
                "MEGA_6_45" to "EVENING",
                "MAX_3D" to "EVENING",
                "LOTTO_5_35" to "DAY_13",
                "LOTTO_5_35" to "NIGHT_21"
            ),
            tasks
        )
        assertEquals(6, tasks.distinct().size)
    }

}
