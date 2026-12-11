package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class LotteryProductScheduleTest {
    @Test
    fun catalogContainsExactlyFiveAmericanStyleProducts() {
        assertEquals(
            setOf("POWER_6_55", "MAX_3D_PRO", "MEGA_6_45", "MAX_3D", "LOTTO_5_35"),
            LotteryProduct.entries.map { it.productId }.toSet()
        )
    }

    @Test
    fun catalogRetainsHistoricalSourceStartAnchorsWithoutWeekdayRules() {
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
        }
    }

    @Test
    fun everyProductRetainsItsConfiguredDrawSlotIdentity() {
        LotteryProduct.entries.forEach { product ->
            assertTrue(product.drawSlots.isNotEmpty())
            assertEquals(
                product.drawSlots.size,
                product.drawSlots.map { it.slotId }.distinct().size
            )
        }
        assertEquals(
            listOf("EVENING"),
            LotteryProduct.POWER_6_55.drawSlots.map { it.slotId }
        )
        assertEquals(
            listOf("EVENING"),
            LotteryProduct.MEGA_6_45.drawSlots.map { it.slotId }
        )
        assertEquals(
            listOf("DAY_13", "NIGHT_21"),
            LotteryProduct.LOTTO_5_35.drawSlots.map { it.slotId }
        )
    }

    @Test
    fun eveningWindowsAreMetadataAndNotAnExactBroadcastTimestamp() {
        val slot = LotteryProduct.MEGA_6_45.drawSlots.single()
        assertEquals(LocalTime.of(18, 0), slot.windowStart)
        assertEquals(LocalTime.of(18, 30), slot.windowEnd)
    }

    @Test
    fun lottoRetainsDistinctDayAndNightSessionAnchors() {
        val lotto = LotteryProduct.LOTTO_5_35
        assertEquals(LocalTime.of(13, 0), lotto.drawSlots[0].windowStart)
        assertEquals(LocalTime.of(13, 0), lotto.drawSlots[0].windowEnd)
        assertEquals(LocalTime.of(13, 10), lotto.drawSlots[0].resultAvailableAt)
        assertEquals(LocalTime.of(21, 0), lotto.drawSlots[1].windowStart)
        assertEquals(LocalTime.of(21, 0), lotto.drawSlots[1].windowEnd)
        assertEquals(LocalTime.of(21, 10), lotto.drawSlots[1].resultAvailableAt)
        assertFalse(lotto.drawSlots[0].slotId == lotto.drawSlots[1].slotId)
    }

    @Test
    fun catalogExpandsToExactlySixUniqueProductSlotTasksInStableOrder() {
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
