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
    fun initialBootstrapIsTrackedIndependentlyPerSourceAndProduct() {
        val gate = InMemorySourceIndexPollingGate()
        val now = 1_800_000_000_000L

        assertTrue(gate.hasPendingInitialBootstrap("MEGA_6_45"))
        assertTrue(gate.tryBeginInitialBootstrap("MEGA_6_45", PrimarySource.XSKT_COM_VN, now))
        assertFalse(gate.tryBeginInitialBootstrap("MEGA_6_45", PrimarySource.XSKT_COM_VN, now + 1))
        assertTrue(gate.tryBeginInitialBootstrap("MEGA_6_45", PrimarySource.MINH_NGOC_NET_VN, now))
        assertTrue(gate.hasPendingInitialBootstrap("MEGA_6_45"))

        gate.markInitialBootstrapCaptured("MEGA_6_45", PrimarySource.XSKT_COM_VN)
        gate.markInitialBootstrapCaptured("MEGA_6_45", PrimarySource.MINH_NGOC_NET_VN)
        assertFalse(gate.isInitialBootstrapCaptured("MEGA_6_45", PrimarySource.MINH_CHINH))
        assertTrue(gate.hasPendingInitialBootstrap("MEGA_6_45"))

        gate.markInitialBootstrapCaptured("MEGA_6_45", PrimarySource.MINH_CHINH)
        // VietVuDanh has its own JSONL bootstrap checkpoint, separate from HTML indexes.
        assertTrue(gate.hasPendingInitialBootstrap("MEGA_6_45"))
        assertFalse(gate.isInitialBootstrapCaptured("MEGA_6_45", PrimarySource.VIETVUDANH_GITHUB))
        gate.markInitialBootstrapCaptured("MEGA_6_45", PrimarySource.VIETVUDANH_GITHUB)
        assertFalse(gate.hasPendingInitialBootstrap("MEGA_6_45"))
        assertTrue(gate.hasPendingInitialBootstrap("POWER_6_55"))
    }

    @Test
    fun failedInitialBootstrapCanRetryOnlyAfterTwentyFourHourCooldown() {
        val gate = InMemorySourceIndexPollingGate()
        val now = 1_800_000_000_000L
        val source = PrimarySource.MINH_CHINH

        assertTrue(gate.tryBeginInitialBootstrap("MAX_3D", source, now))
        assertFalse(gate.tryBeginInitialBootstrap(
            "MAX_3D", source, now + INITIAL_BOOTSTRAP_BASE_COOLDOWN_MS - 1
        ))
        assertTrue(gate.tryBeginInitialBootstrap(
            "MAX_3D", source, now + INITIAL_BOOTSTRAP_BASE_COOLDOWN_MS
        ))
        // After a second failed attempt the cool-down doubles to 48 hours.
        assertFalse(gate.tryBeginInitialBootstrap(
            "MAX_3D", source, now + 3 * INITIAL_BOOTSTRAP_BASE_COOLDOWN_MS - 1
        ))
        assertTrue(gate.tryBeginInitialBootstrap(
            "MAX_3D", source, now + 3 * INITIAL_BOOTSTRAP_BASE_COOLDOWN_MS
        ))
        gate.markInitialBootstrapCaptured("MAX_3D", source)
        assertFalse(gate.tryBeginInitialBootstrap(
            "MAX_3D", source, now + 20 * INITIAL_BOOTSTRAP_BASE_COOLDOWN_MS
        ))
    }

    @Test
    fun explicitMinhChinhThrottlePageIsNotTreatedAsAResultPage() {
        val challenge = """
            <html><head><title>Đang kiểm tra truy cập...</title></head>
            <body><p>Phát hiện nhiều truy cập cùng lúc từ thiết bị của bạn.</p></body></html>
        """.trimIndent().toByteArray()
        val resultPage = "<html><body>Kết quả QSMT kỳ #01171</body></html>".toByteArray()

        assertTrue(isProviderAccessThrottlePage(challenge))
        assertFalse(isProviderAccessThrottlePage(resultPage))
    }

    @Test
    fun providerWideChallengeCooldownStopsOtherProductRequestsForTwentyFourHours() {
        val gate = InMemorySourceIndexPollingGate()
        val now = 1_800_000_000_000L

        gate.markSourceThrottled(PrimarySource.MINH_CHINH, now)

        assertTrue(gate.isSourceCoolingDown(PrimarySource.MINH_CHINH, now))
        assertTrue(gate.isSourceCoolingDown(
            PrimarySource.MINH_CHINH,
            now + SOURCE_ACCESS_THROTTLE_COOLDOWN_MS - 1
        ))
        assertFalse(gate.isSourceCoolingDown(
            PrimarySource.MINH_CHINH,
            now + SOURCE_ACCESS_THROTTLE_COOLDOWN_MS
        ))
        assertFalse(gate.isSourceCoolingDown(PrimarySource.XSKT_COM_VN, now))
    }

    @Test
    fun normalProductsAllowOnlyOneSourceRequestPerDay() {
        val gate = InMemorySourceIndexPollingGate()

        assertTrue(gate.tryAcquire("MEGA_6_45", PrimarySource.XSKT_COM_VN, "DAILY", date))
        assertFalse(gate.tryAcquire("MEGA_6_45", PrimarySource.XSKT_COM_VN, "DAILY", date))
        assertTrue(gate.tryAcquire("MEGA_6_45", PrimarySource.MINH_NGOC_NET_VN, "DAILY", date))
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
        assertTrue(gate.tryAcquire(identity.copy(drawId = "123"), PrimarySource.XSKT_COM_VN))
    }
}
