package com.lotosi.app.domain

import java.time.DayOfWeek
import java.time.LocalTime

enum class LotteryProduct(
    val productId: String,
    val displayName: String,
    val mainNumberCount: Int?,
    val mainNumberMax: Int?,
    val drawDays: Set<DayOfWeek>,
    val drawSlots: List<DrawSlot>
) {
    POWER_6_55(
        "POWER_6_55",
        "Power 6/55",
        6,
        55,
        setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY, DayOfWeek.SATURDAY),
        listOf(DrawSlot("EVENING", LocalTime.of(18, 0), LocalTime.of(18, 30)))
    ),
    MAX_3D_PRO(
        "MAX_3D_PRO",
        "Max 3D Pro",
        null,
        null,
        setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY, DayOfWeek.SATURDAY),
        listOf(DrawSlot("EVENING", LocalTime.of(18, 0), LocalTime.of(18, 30)))
    ),
    MEGA_6_45(
        "MEGA_6_45",
        "Mega 6/45",
        6,
        45,
        setOf(DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY, DayOfWeek.SUNDAY),
        listOf(DrawSlot("EVENING", LocalTime.of(18, 0), LocalTime.of(18, 30)))
    ),
    MAX_3D(
        "MAX_3D",
        "Max 3D",
        null,
        null,
        setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
        listOf(DrawSlot("EVENING", LocalTime.of(18, 0), LocalTime.of(18, 30)))
    ),
    LOTTO_5_35(
        "LOTTO_5_35",
        "Lotto 5/35",
        5,
        35,
        DayOfWeek.entries.toSet(),
        listOf(
            DrawSlot("DAY_13", LocalTime.of(13, 0), LocalTime.of(13, 0)),
            DrawSlot("NIGHT_21", LocalTime.of(21, 0), LocalTime.of(21, 0))
        )
    );

    fun isScheduled(day: DayOfWeek, slotId: String): Boolean =
        day in drawDays && drawSlots.any { it.slotId == slotId }
}

data class DrawSlot(
    val slotId: String,
    val windowStart: LocalTime,
    val windowEnd: LocalTime
) {
    init {
        require(slotId.isNotBlank())
        require(!windowEnd.isBefore(windowStart))
    }
}
