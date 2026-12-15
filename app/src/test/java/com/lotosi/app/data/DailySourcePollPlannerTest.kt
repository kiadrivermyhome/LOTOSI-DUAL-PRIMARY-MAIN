package com.lotosi.app.data

import com.lotosi.app.domain.LotteryProduct
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DailySourcePollPlannerTest {
    private val tuesday = LocalDate.parse("2026-12-15")
    private val wednesday = LocalDate.parse("2026-12-16")

    @Test
    fun lottoUsesTwoIndependentDailyPublicationWindows() {
        assertNull(DailySourcePollPlanner.resolve(LotteryProduct.LOTTO_5_35, tuesday, LocalTime.of(13, 9)))
        assertEquals(
            DailySourceDrawTarget(tuesday, "DAY_13"),
            DailySourcePollPlanner.resolve(LotteryProduct.LOTTO_5_35, tuesday, LocalTime.of(13, 20))
        )
        assertEquals(
            DailySourceDrawTarget(tuesday, "NIGHT_21"),
            DailySourcePollPlanner.resolve(LotteryProduct.LOTTO_5_35, tuesday, LocalTime.of(21, 20))
        )
    }

    @Test
    fun otherProductsPollOnlyOnceAfterResultTimeAndOnTheirConfiguredDrawDay() {
        assertNull(
            DailySourcePollPlanner.resolve(LotteryProduct.POWER_6_55, tuesday, LocalTime.of(18, 29))
        )
        assertEquals(
            DailySourceDrawTarget(tuesday, "EVENING"),
            DailySourcePollPlanner.resolve(LotteryProduct.POWER_6_55, tuesday, LocalTime.of(21, 20))
        )
        assertNull(
            DailySourcePollPlanner.resolve(LotteryProduct.MEGA_6_45, tuesday, LocalTime.of(21, 20))
        )
        assertEquals(
            DailySourceDrawTarget(wednesday, "EVENING"),
            DailySourcePollPlanner.resolve(LotteryProduct.MEGA_6_45, wednesday, LocalTime.of(21, 20))
        )
    }
}
