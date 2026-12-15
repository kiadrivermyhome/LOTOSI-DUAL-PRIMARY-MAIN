package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceWebsitePollingGateTest {
    private val date = LocalDate.parse("2026-12-15")

    @Test
    fun oneTimeInitialBootstrapCannotRunAgainOnLaterDays() {
        val gate = InMemorySourceIndexPollingGate()

        assertTrue(gate.tryBeginInitialBootstrap("MEGA_6_45"))
        assertFalse(gate.tryBeginInitialBootstrap("MEGA_6_45"))
        assertTrue(gate.tryBeginInitialBootstrap("POWER_6_55"))
    }

    @Test
    fun normalProductsAllowOnlyOneSourceRequestPerDay() {
        val gate = InMemorySourceIndexPollingGate()

        assertTrue(gate.tryAcquire("MEGA_6_45", PrimarySource.XSKT_COM_VN, "DAILY", date))
        assertFalse(gate.tryAcquire("MEGA_6_45", PrimarySource.XSKT_COM_VN, "DAILY", date))
        // A different approved provider has its own single daily request.
        assertTrue(gate.tryAcquire("MEGA_6_45", PrimarySource.MINH_NGOC_NET_VN, "DAILY", date))
        // A new local day opens the next daily request window.
        assertTrue(gate.tryAcquire("MEGA_6_45", PrimarySource.XSKT_COM_VN, "DAILY", date.plusDays(1)))
    }

    @Test
    fun lottoKeepsDayAndNightSessionsAsTwoIndependentDailyWindows() {
        val gate = InMemorySourceIndexPollingGate()

        assertTrue(gate.tryAcquire("LOTTO_5_35", PrimarySource.XSKT_COM_VN, "DAY_13", date))
        assertFalse(gate.tryAcquire("LOTTO_5_35", PrimarySource.XSKT_COM_VN, "DAY_13", date))
        assertTrue(gate.tryAcquire("LOTTO_5_35", PrimarySource.XSKT_COM_VN, "NIGHT_21", date))
        assertFalse(gate.tryAcquire("LOTTO_5_35", PrimarySource.XSKT_COM_VN, "NIGHT_21", date))
    }

    @Test
    fun exactDatedLookupIsNeverRepeatedForTheSameProviderDrawIdentity() {
        val gate = InMemoryExactDrawLookupGate()
        val identity = DrawIdentity(
            productId = "MEGA_6_45",
            drawId = "00123",
            drawAt = Instant.parse("2026-12-15T11:00:00Z"),
            drawSlot = "EVENING"
        )

        assertTrue(gate.tryAcquire(identity, PrimarySource.XSKT_COM_VN))
        assertFalse(gate.tryAcquire(identity, PrimarySource.XSKT_COM_VN))
        assertTrue(gate.tryAcquire(identity, PrimarySource.MINH_CHINH))
        // Provider-issued leading zeroes remain part of the exact identity.
        assertTrue(gate.tryAcquire(identity.copy(drawId = "123"), PrimarySource.XSKT_COM_VN))
    }
}
