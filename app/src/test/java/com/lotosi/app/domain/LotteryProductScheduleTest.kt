package com.lotosi.app.domain

import org.junit.Assert.*
import org.junit.Test
import java.time.DayOfWeek

class LotteryProductScheduleTest {
    @Test fun catalogContainsExactlyFiveAmericanStyleProducts() {
        assertEquals(
            setOf("POWER_6_55", "MAX_3D_PRO", "MEGA_6_45", "MAX_3D", "LOTTO_5_35"),
            LotteryProduct.entries.map { it.productId }.toSet()
        )
    }

    @Test fun powerAndMax3dProShareTuesdayThursdaySaturdaySchedule() {
        val expected = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY, DayOfWeek.SATURDAY)
        assertEquals(expected, LotteryProduct.POWER_6_55.drawDays)
        assertEquals(expected, LotteryProduct.MAX_3D_PRO.drawDays)
    }

    @Test fun megaAndMax3dHaveTheirOwnDistinctSchedules() {
        assertEquals(
            setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY, DayOfWeek.SUNDAY),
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

    @Test fun unscheduledProductDayOrSlotIsRejected() {
        assertFalse(LotteryProduct.POWER_6_55.isScheduled(DayOfWeek.MONDAY, "EVENING"))
        assertFalse(LotteryProduct.LOTTO_5_35.isScheduled(DayOfWeek.MONDAY, "EVENING"))
    }
}
