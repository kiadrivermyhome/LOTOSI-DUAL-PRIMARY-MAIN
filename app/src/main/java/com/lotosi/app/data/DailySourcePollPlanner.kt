package com.lotosi.app.data

import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.isScheduled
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
        @Suppress("DEPRECATION")
        if (!product.isScheduled(localDate.dayOfWeek, slot.slotId)) return null
        return DailySourceDrawTarget(localDate, slot.slotId)
    }
}
