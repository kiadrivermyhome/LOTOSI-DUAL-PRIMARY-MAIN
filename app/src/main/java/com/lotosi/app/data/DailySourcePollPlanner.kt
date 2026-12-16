package com.lotosi.app.data

import com.lotosi.app.domain.LotteryProduct
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

data class DailySourceDrawTarget(
    val localDate: LocalDate,
    val drawSlot: String
)

/**
 * Resolves only a provider page that can exist at the current result window.
 * This uses configured product draw schedules to avoid polling non-draw days;
 * the draw identity and natural Draw ID are still obtained exclusively from
 * the provider's dated result page.
 */
object DailySourcePollPlanner {
    fun resolve(
        product: LotteryProduct,
        localDate: LocalDate,
        localTime: LocalTime
    ): DailySourceDrawTarget? {
        if (product == LotteryProduct.LOTTO_5_35) {
            return when {
                !localTime.isBefore(LocalTime.of(13, 10)) &&
                    localTime.isBefore(LocalTime.of(21, 10)) ->
                    DailySourceDrawTarget(localDate, "DAY_13")
                !localTime.isBefore(LocalTime.of(21, 10)) ->
                    DailySourceDrawTarget(localDate, "NIGHT_21")
                else -> null
            }
        }

        val slot = product.drawSlots.singleOrNull() ?: return null
        if (localTime.isBefore(slot.resultAvailableAt)) return null
        // Source-acquisition cadence is intentionally independent from the
        // deprecated forecast/OOS isScheduled() compatibility helper.
        val sourceDrawDays = when (product) {
            LotteryProduct.POWER_6_55,
            LotteryProduct.MAX_3D_PRO -> setOf(
                DayOfWeek.TUESDAY, DayOfWeek.THURSDAY, DayOfWeek.SATURDAY
            )
            LotteryProduct.MEGA_6_45 -> setOf(
                DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY, DayOfWeek.SUNDAY
            )
            LotteryProduct.MAX_3D -> setOf(
                DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY
            )
            LotteryProduct.LOTTO_5_35 -> return DailySourceDrawTarget(localDate, "DAY_13")
        }
        if (localDate.dayOfWeek !in sourceDrawDays) return null
        return DailySourceDrawTarget(localDate, slot.slotId)
    }
}
