package com.lotosi.app.domain

import java.time.LocalDate
import java.time.LocalTime

enum class LotteryProduct(
    val productId: String,
    val displayName: String,
    val saleStartDate: LocalDate,
    val firstDrawDate: LocalDate,
    val mainNumberCount: Int?,
    val mainNumberMax: Int?,
    val drawSlots: List<DrawSlot>
) {
    POWER_6_55(
        "POWER_6_55",
        "Power 6/55",
        LocalDate.of(2017, 8, 1),
        LocalDate.of(2017, 8, 1),
        6,
        55,
        listOf(DrawSlot("EVENING", LocalTime.of(18, 0), LocalTime.of(18, 30)))
    ),
    MAX_3D_PRO(
        "MAX_3D_PRO",
        "Max 3D Pro",
        LocalDate.of(2021, 9, 13),
        LocalDate.of(2021, 9, 14),
        null,
        null,
        listOf(DrawSlot("EVENING", LocalTime.of(18, 0), LocalTime.of(18, 30)))
    ),
    MEGA_6_45(
        "MEGA_6_45",
        "Mega 6/45",
        LocalDate.of(2016, 7, 18),
        LocalDate.of(2016, 7, 20),
        6,
        45,
        listOf(DrawSlot("EVENING", LocalTime.of(18, 0), LocalTime.of(18, 30)))
    ),
    MAX_3D(
        "MAX_3D",
        "Max 3D / Max 3D+",
        LocalDate.of(2019, 4, 20),
        LocalDate.of(2019, 4, 22),
        null,
        null,
        listOf(DrawSlot("EVENING", LocalTime.of(18, 0), LocalTime.of(18, 30)))
    ),
    LOTTO_5_35(
        "LOTTO_5_35",
        "Lotto 5/35",
        LocalDate.of(2025, 6, 29),
        LocalDate.of(2025, 6, 29),
        5,
        35,
        listOf(
            DrawSlot(
                "DAY_13",
                LocalTime.of(13, 0),
                LocalTime.of(13, 0),
                resultAvailableAt = LocalTime.of(13, 10)
            ),
            DrawSlot(
                "NIGHT_21",
                LocalTime.of(21, 0),
                LocalTime.of(21, 0),
                resultAvailableAt = LocalTime.of(21, 10)
            )
        )
    );

    init {
        require(!firstDrawDate.isBefore(saleStartDate)) {
            "$productId first draw cannot precede its sale start date."
        }
    }
}

data class DrawSlot(
    val slotId: String,
    val windowStart: LocalTime,
    val windowEnd: LocalTime,
    /** Earliest local time when this draw may be queried as the current result. */
    val resultAvailableAt: LocalTime = windowEnd
) {
    init {
        require(slotId.isNotBlank())
        require(!windowEnd.isBefore(windowStart))
        require(!resultAvailableAt.isBefore(windowStart)) {
            "Result availability cannot precede the scheduled draw time."
        }
    }
}


/**
 * Legacy forecast/OOS calendar filter retained for existing temporal evaluation
 * contracts. It is NOT a source-ingestion, canonical-history, ID-backfill,
 * Coverage or training-admission rule. Those paths must use natural draw IDs.
 *
 * The weekday map is isolated here as compatibility metadata so it cannot be
 * mistaken for a product-level expected-draw calendar.
 */
@Deprecated(
    message = "Forecast/OOS compatibility only. Source history and training must use provider draw IDs."
)
fun LotteryProduct.isScheduled(day: java.time.DayOfWeek, slotId: String): Boolean {
    if (drawSlots.none { it.slotId == slotId }) return false
    if (this == LotteryProduct.LOTTO_5_35) return true
    val legacyForecastDays = when (this) {
        LotteryProduct.MEGA_6_45 -> setOf(
            java.time.DayOfWeek.WEDNESDAY,
            java.time.DayOfWeek.FRIDAY,
            java.time.DayOfWeek.SUNDAY
        )
        LotteryProduct.POWER_6_55,
        LotteryProduct.MAX_3D_PRO -> setOf(
            java.time.DayOfWeek.TUESDAY,
            java.time.DayOfWeek.THURSDAY,
            java.time.DayOfWeek.SATURDAY
        )
        LotteryProduct.MAX_3D -> setOf(
            java.time.DayOfWeek.MONDAY,
            java.time.DayOfWeek.WEDNESDAY,
            java.time.DayOfWeek.FRIDAY
        )
        LotteryProduct.LOTTO_5_35 -> return true
    }
    return day in legacyForecastDays
}
