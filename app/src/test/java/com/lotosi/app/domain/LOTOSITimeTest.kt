package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class LOTOSITimeTest {
    @Test
    fun lotterySlotTimesConvertFromVietnamLocalTimeWithoutOffsetDrift() {
        val date = LocalDate.of(2026, 12, 11)
        assertEquals(
            Instant.parse("2026-12-11T06:00:00Z"),
            LOTOSITime.instantAt(date, LocalTime.of(13, 0))
        )
        assertEquals(
            Instant.parse("2026-12-11T14:00:00Z"),
            LOTOSITime.instantAt(date, LocalTime.of(21, 0))
        )
        assertEquals(
            Instant.parse("2026-12-11T11:00:00Z"),
            LOTOSITime.instantAt(date, LocalTime.of(18, 0))
        )
    }

    @Test
    fun localDateUsesVietnamBoundaryInsteadOfUtcCalendarDate() {
        val instant = Instant.parse("2026-12-10T17:30:00Z")
        assertEquals(LocalDate.of(2026, 12, 11), LOTOSITime.localDateAt(instant))
    }

    @Test
    fun appClockIsPinnedToVietnamBusinessTimezone() {
        assertEquals(ZoneId.of("Asia/Ho_Chi_Minh"), LOTOSITime.systemClock().zone)
    }
}
