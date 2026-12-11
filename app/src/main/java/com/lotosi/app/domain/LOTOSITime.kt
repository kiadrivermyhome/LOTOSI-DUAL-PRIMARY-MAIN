package com.lotosi.app.domain

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * The single business-time contract for LOTOSI.
 *
 * Persisted timestamps remain absolute Instants/UTC epoch values. Only local
 * lottery dates, slot times, scheduling decisions and user-facing rendering
 * are interpreted in this zone; device and CI default zones are never used.
 */
object LOTOSITime {
    const val ZONE_ID = "Asia/Ho_Chi_Minh"

    val zoneId: ZoneId = ZoneId.of(ZONE_ID)

    fun systemClock(): Clock = Clock.system(zoneId)

    fun localDateAt(instant: Instant): LocalDate =
        instant.atZone(zoneId).toLocalDate()

    fun instantAt(localDate: LocalDate, localTime: LocalTime): Instant =
        LocalDateTime.of(localDate, localTime).atZone(zoneId).toInstant()
}
