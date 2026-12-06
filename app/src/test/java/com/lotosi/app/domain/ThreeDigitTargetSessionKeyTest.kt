package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ThreeDigitTargetSessionKeyTest {
    private val zone = ZoneId.of(ThreeDigitTargetSessionKeyCodec.ZONE_ID)

    @Test
    fun canonicalSessionIdentityIsStableAndProductDateSlotScoped() {
        val date = LocalDate.of(2026, 12, 7) // Monday: Max 3D scheduled
        val first = ThreeDigitTargetSessionKeyCodec.create("MAX_3D", date, "EVENING")
        val replay = ThreeDigitTargetSessionKeyCodec.create("MAX_3D", date, "EVENING")
        val otherProduct = ThreeDigitTargetSessionKeyCodec.create(
            "MAX_3D_PRO", LocalDate.of(2026, 12, 8), "EVENING"
        )

        assertEquals(first, replay)
        assertNotEquals(first.sessionKeySha256, otherProduct.sessionKeySha256)
        assertEquals(
            "LOTOSI-G3-SESSION-V1\nMAX_3D\n2026-12-07\nEVENING",
            ThreeDigitTargetSessionKeyCodec.canonicalValue("MAX_3D", date, "EVENING")
        )
        assertNull(ThreeDigitTargetSessionKeyCodec.validate(first))
    }

    @Test
    fun lottoDayAndNightSlotsHaveDifferentSessionKeysOnSameDate() {
        val date = LocalDate.of(2026, 12, 6)
        val day = ThreeDigitTargetSessionKeyCodec.create("LOTTO_5_35", date, "DAY_13")
        val night = ThreeDigitTargetSessionKeyCodec.create("LOTTO_5_35", date, "NIGHT_21")

        assertNotEquals(day.sessionKeySha256, night.sessionKeySha256)
        assertEquals(date.atTime(13, 0).atZone(zone).toInstant(),
            ThreeDigitTargetSessionKeyCodec.window(day).windowStartAt)
        assertEquals(date.atTime(21, 0).atZone(zone).toInstant(),
            ThreeDigitTargetSessionKeyCodec.window(night).windowStartAt)
    }

    @Test
    fun configuredWindowAcceptsBoundaryInstantsWithoutAssumingWindowStart() {
        val date = LocalDate.of(2026, 12, 7)
        val key = ThreeDigitTargetSessionKeyCodec.create("MAX_3D", date, "EVENING")
        val window = ThreeDigitTargetSessionKeyCodec.window(key)
        val atStart = date.atTime(18, 0).atZone(zone).toInstant()
        val inside = date.atTime(18, 17, 30).atZone(zone).toInstant()
        val atEnd = date.atTime(18, 30).atZone(zone).toInstant()

        assertEquals(atStart, window.windowStartAt)
        assertEquals(atEnd, window.windowEndAt)
        assertNull(ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(key, atStart))
        assertNull(ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(key, inside))
        assertNull(ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(key, atEnd))
    }

    @Test
    fun actualTimestampOutsideWindowOrOnAnotherDateIsRejected() {
        val date = LocalDate.of(2026, 12, 7)
        val key = ThreeDigitTargetSessionKeyCodec.create("MAX_3D", date, "EVENING")
        val before = date.atTime(17, 59, 59).atZone(zone).toInstant()
        val after = date.atTime(18, 30, 1).atZone(zone).toInstant()
        val wrongDate = date.plusDays(7).atTime(18, 10).atZone(zone).toInstant()

        assertTrue(ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(key, before) != null)
        assertTrue(ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(key, after) != null)
        assertTrue(ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(key, wrongDate) != null)
    }

    @Test
    fun forecastMustBeFrozenStrictlyBeforeWindowOpens() {
        val date = LocalDate.of(2026, 12, 7)
        val key = ThreeDigitTargetSessionKeyCodec.create("MAX_3D", date, "EVENING")
        val window = ThreeDigitTargetSessionKeyCodec.window(key)
        val before = window.windowStartAt.minusMillis(1)
        val atStart = window.windowStartAt

        assertNull(ThreeDigitTargetSessionKeyCodec.validatePreDrawFreeze(key, before))
        assertTrue(ThreeDigitTargetSessionKeyCodec.validatePreDrawFreeze(key, atStart) != null)
    }

    @Test
    fun offScheduleDateUnknownProductAndPreLaunchDateAreRejected() {
        assertTrue(runCatching {
            ThreeDigitTargetSessionKeyCodec.create(
                "MAX_3D", LocalDate.of(2026, 12, 8), "EVENING"
            )
        }.isFailure)
        assertTrue(runCatching {
            ThreeDigitTargetSessionKeyCodec.create(
                "UNKNOWN", LocalDate.of(2026, 12, 7), "EVENING"
            )
        }.isFailure)
        assertTrue(runCatching {
            ThreeDigitTargetSessionKeyCodec.create(
                "MAX_3D", LocalDate.of(2019, 4, 21), "EVENING"
            )
        }.isFailure)
    }

    @Test
    fun wrongSlotAndTamperedDigestAreRejected() {
        val date = LocalDate.of(2026, 12, 7)
        assertTrue(runCatching {
            ThreeDigitTargetSessionKeyCodec.create("MAX_3D", date, "DAY_13")
        }.isFailure)
        val valid = ThreeDigitTargetSessionKeyCodec.create("MAX_3D", date, "EVENING")
        val tampered = valid.copy(sessionKeySha256 = "0".repeat(64))
        assertTrue(ThreeDigitTargetSessionKeyCodec.validate(tampered) != null)
    }

    @Test
    fun actualTimestampPrecisionMustBeMilliseconds() {
        val key = ThreeDigitTargetSessionKeyCodec.create(
            "MAX_3D", LocalDate.of(2026, 12, 7), "EVENING"
        )
        val subMillisecond = Instant.parse("2026-12-07T11:00:00.000000001Z")
        assertTrue(ThreeDigitTargetSessionKeyCodec.validateActualTimestamp(key, subMillisecond) != null)
    }
}
