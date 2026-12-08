package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceObservation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class LatestDrawDiscoveryCoordinatorTest {
    private val query = LatestDrawDiscoveryQuery("MEGA_6_45", "EVENING")
    private val latestDate = LocalDate.of(2026, 12, 4)
    private val olderDate = LocalDate.of(2026, 12, 2)

    @Test
    fun newestOneSourceObservationPreventsFallbackToOlderTwoSourceQuorum() = runBlocking {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val older = identity("01596", "2026-12-02T11:00:00Z")
        val calls = mutableListOf<Pair<PrimarySource, LocalDate>>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += source to request.localDate
                when (request.localDate) {
                    latestDate -> if (source == PrimarySource.XSKT_COM_VN) found(source, latest) else SourceFetchResult.NotPublished
                    olderDate -> if (source != PrimarySource.XSKT_COM_VN) found(source, older) else SourceFetchResult.NotPublished
                    else -> SourceFetchResult.NotPublished
                }
            }
        }
        val result = LatestDrawDiscoveryCoordinator(adapters, maxLookbackDays = 7)
            .discover(query, latestDate)

        assertEquals(LatestDrawDiscoveryStatus.PENDING, result.status)
        assertEquals(latestDate, result.inspectedDate)
        assertNull(result.refreshCandidate)
        assertEquals(3, calls.size)
        assertTrue(calls.all { it.second == latestDate })
        assertTrue(result.reason.contains("older quorum"))
    }

    @Test
    fun malformedAgeCaptureIsExcludedFromDiscoveryQuorum() = runBlocking {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                if (request.localDate != latestDate) SourceFetchResult.NotPublished
                else when (source) {
                    PrimarySource.XSKT_COM_VN -> found(source, latest)
                    PrimarySource.MINH_CHINH -> found(
                        source,
                        latest,
                        responseHeaders = mapOf("age" to "seven-hundred")
                    )
                    PrimarySource.MINH_NGOC_NET_VN -> SourceFetchResult.NotPublished
                    else -> SourceFetchResult.Invalid("Inactive source.")
                }
            }
        }

        val result = LatestDrawDiscoveryCoordinator(adapters, maxLookbackDays = 7)
            .discover(query, latestDate)

        assertEquals(LatestDrawDiscoveryStatus.PENDING, result.status)
        assertEquals(latestDate, result.inspectedDate)
        assertNull(result.refreshCandidate)
        assertEquals("CAPTURED", result.sourceOutcomes[PrimarySource.XSKT_COM_VN])
        assertEquals(
            "INVALID: malformed Age response metadata; cache freshness is uncertain",
            result.sourceOutcomes[PrimarySource.MINH_CHINH]
        )
        assertEquals("NOT_PUBLISHED", result.sourceOutcomes[PrimarySource.MINH_NGOC_NET_VN])
    }

    @Test
    fun malformedThirdSourceDoesNotVetoTwoValidMatchingDiscoverySources() = runBlocking {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                if (request.localDate != latestDate) SourceFetchResult.NotPublished
                else when (source) {
                    PrimarySource.XSKT_COM_VN,
                    PrimarySource.MINH_CHINH -> found(source, latest)
                    PrimarySource.MINH_NGOC_NET_VN -> found(
                        source,
                        latest,
                        responseHeaders = mapOf("age" to "7, 10")
                    )
                    else -> SourceFetchResult.Invalid("Inactive source.")
                }
            }
        }

        val result = LatestDrawDiscoveryCoordinator(adapters).discover(query, latestDate)

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
        assertEquals(latest, result.refreshCandidate)
        assertEquals("CAPTURED", result.sourceOutcomes[PrimarySource.XSKT_COM_VN])
        assertEquals("CAPTURED", result.sourceOutcomes[PrimarySource.MINH_CHINH])
        assertEquals(
            "INVALID: malformed Age response metadata; cache freshness is uncertain",
            result.sourceOutcomes[PrimarySource.MINH_NGOC_NET_VN]
        )
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
            result.report?.verification?.agreeingSources
        )
    }

    @Test
    fun exactTwoOfThreeAtNewestObservedDrawAllowsExplicitRefreshCandidate() = runBlocking {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                if (request.localDate != latestDate) SourceFetchResult.NotPublished
                else when (source) {
                    PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH -> found(source, latest)
                    PrimarySource.MINH_NGOC_NET_VN -> SourceFetchResult.NotPublished
                    else -> SourceFetchResult.Invalid("Inactive source.")
                }
            }
        }

        val result = LatestDrawDiscoveryCoordinator(adapters).discover(query, latestDate)
        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
        assertEquals(latest, result.refreshCandidate)
        assertNotNull(result.report?.verification)
    }

    @Test
    fun unavailableProviderBlocksOlderDateFallback() = runBlocking {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val older = identity("01596", "2026-12-02T11:00:00Z")
        val calls = mutableListOf<LocalDate>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += request.localDate
                when {
                    request.localDate == latestDate && source == PrimarySource.XSKT_COM_VN ->
                        SourceFetchResult.Unavailable("timeout")
                    request.localDate == latestDate -> SourceFetchResult.NotPublished
                    request.localDate == olderDate && source != PrimarySource.XSKT_COM_VN ->
                        found(source, older)
                    else -> SourceFetchResult.NotPublished
                }
            }
        }

        val result = LatestDrawDiscoveryCoordinator(adapters, maxLookbackDays = 7)
            .discover(query, latestDate)

        assertEquals(LatestDrawDiscoveryStatus.PENDING, result.status)
        assertEquals(latestDate, result.inspectedDate)
        assertNull(result.refreshCandidate)
        assertEquals(3, calls.size)
    }

    @Test
    fun allProvidersNotPublishedAllowsLookingBackToNewestEarlierPublishedDate() = runBlocking {
        val older = identity("01596", "2026-12-02T11:00:00Z")
        val calls = mutableListOf<LocalDate>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += request.localDate
                when {
                    request.localDate == latestDate -> SourceFetchResult.NotPublished
                    request.localDate == olderDate && source != PrimarySource.XSKT_COM_VN ->
                        found(source, older)
                    else -> SourceFetchResult.NotPublished
                }
            }
        }

        val result = LatestDrawDiscoveryCoordinator(adapters, maxLookbackDays = 7)
            .discover(query, latestDate)

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
        assertEquals(olderDate, result.inspectedDate)
        assertEquals(older, result.refreshCandidate)
        assertEquals(6, calls.size)
    }

    @Test
    fun exactDateBackfillNeverSubstitutesAnOlderPublishedDraw() = runBlocking {
        val calls = mutableListOf<Pair<PrimarySource, LocalDate>>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += source to request.localDate
                when {
                    request.localDate == latestDate -> SourceFetchResult.NotPublished
                    request.localDate == olderDate && source != PrimarySource.XSKT_COM_VN ->
                        found(source, identity("01596", "2026-12-02T11:00:00Z"))
                    else -> SourceFetchResult.NotPublished
                }
            }
        }
        val now = LocalDate.of(2026, 12, 5).atTime(19, 0)
            .atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant()

        val result = LatestDrawDiscoveryCoordinator(adapters, maxLookbackDays = 14)
            .discoverExact(query, latestDate, now)

        assertEquals(LatestDrawDiscoveryStatus.NO_DATA, result.status)
        assertEquals(latestDate, result.inspectedDate)
        assertNull(result.refreshCandidate)
        assertEquals(3, calls.size)
        assertTrue(calls.all { it.second == latestDate })
    }

    private val vietnamZone = ZoneId.of("Asia/Ho_Chi_Minh")

    private fun fixedClock(date: LocalDate, time: LocalTime): Clock =
        Clock.fixed(date.atTime(time).atZone(vietnamZone).toInstant(), vietnamZone)

    private fun scheduledIdentity(
        productId: String,
        slot: String,
        date: LocalDate,
        time: LocalTime,
        drawId: String
    ) = DrawIdentity(
        productId = productId,
        drawId = drawId,
        drawAt = date.atTime(time).atZone(vietnamZone).toInstant(),
        drawSlot = slot
    )

    private fun adaptersReturning(
        calls: MutableList<LocalDate>,
        expectedDate: LocalDate,
        identity: DrawIdentity
    ) = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
        FakeAdapter(source) { request ->
            calls += request.localDate
            if (request.localDate == expectedDate) found(source, identity)
            else SourceFetchResult.NotPublished
        }
    }

    @Test
    fun lottoAt0722UsesOnlyThePreviousDateForBothSlots() = runBlocking {
        val today = LocalDate.of(2026, 12, 5)
        val yesterday = today.minusDays(1)

        for (slot in listOf("DAY_13", "NIGHT_21")) {
            val drawTime = if (slot == "DAY_13") LocalTime.of(13, 0) else LocalTime.of(21, 0)
            val identity = scheduledIdentity("LOTTO_5_35", slot, yesterday, drawTime, "lotto-${slot}-previous")
            val calls = mutableListOf<LocalDate>()
            val result = LatestDrawDiscoveryCoordinator(
                adaptersReturning(calls, yesterday, identity),
                clock = fixedClock(today, LocalTime.of(7, 22))
            ).discover(LatestDrawDiscoveryQuery("LOTTO_5_35", slot))

            assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
            assertEquals(yesterday, result.inspectedDate)
            assertTrue("Current date must not be queried before either Lotto cutoff", calls.none { it == today })
        }
    }

    @Test
    fun lottoDaySlotBecomesEligibleAt1310ButNightSlotStillUsesYesterday() = runBlocking {
        val today = LocalDate.of(2026, 12, 5)
        val yesterday = today.minusDays(1)

        val dayCalls = mutableListOf<LocalDate>()
        val dayIdentity = scheduledIdentity("LOTTO_5_35", "DAY_13", today, LocalTime.of(13, 0), "lotto-day-today")
        val dayResult = LatestDrawDiscoveryCoordinator(
            adaptersReturning(dayCalls, today, dayIdentity),
            clock = fixedClock(today, LocalTime.of(13, 10))
        ).discover(LatestDrawDiscoveryQuery("LOTTO_5_35", "DAY_13"))
        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, dayResult.status)
        assertEquals(today, dayResult.inspectedDate)
        assertTrue(dayCalls.all { it == today })

        val nightCalls = mutableListOf<LocalDate>()
        val nightIdentity = scheduledIdentity("LOTTO_5_35", "NIGHT_21", yesterday, LocalTime.of(21, 0), "lotto-night-yesterday")
        val nightResult = LatestDrawDiscoveryCoordinator(
            adaptersReturning(nightCalls, yesterday, nightIdentity),
            clock = fixedClock(today, LocalTime.of(13, 10))
        ).discover(LatestDrawDiscoveryQuery("LOTTO_5_35", "NIGHT_21"))
        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, nightResult.status)
        assertEquals(yesterday, nightResult.inspectedDate)
        assertTrue(nightCalls.none { it == today })
    }

    @Test
    fun lottoNightSlotBecomesEligibleAt2110() = runBlocking {
        val today = LocalDate.of(2026, 12, 5)
        val calls = mutableListOf<LocalDate>()
        val identity = scheduledIdentity("LOTTO_5_35", "NIGHT_21", today, LocalTime.of(21, 0), "lotto-night-today")
        val result = LatestDrawDiscoveryCoordinator(
            adaptersReturning(calls, today, identity),
            clock = fixedClock(today, LocalTime.of(21, 10))
        ).discover(LatestDrawDiscoveryQuery("LOTTO_5_35", "NIGHT_21"))

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
        assertEquals(today, result.inspectedDate)
        assertTrue(calls.all { it == today })
    }

    @Test
    fun eveningProductsSwitchToSameDayOnlyAt1830() = runBlocking {
        val today = LocalDate.of(2026, 12, 5) // Saturday: Power 6/55 is scheduled today.
        val previousScheduledDate = LocalDate.of(2026, 12, 3) // Thursday.

        val beforeCalls = mutableListOf<LocalDate>()
        val previousIdentity = scheduledIdentity(
            "POWER_6_55", "EVENING", previousScheduledDate,
            LocalTime.of(18, 0), "power-previous"
        )
        val before = LatestDrawDiscoveryCoordinator(
            adaptersReturning(beforeCalls, previousScheduledDate, previousIdentity),
            clock = fixedClock(today, LocalTime.of(18, 29))
        ).discover(LatestDrawDiscoveryQuery("POWER_6_55", "EVENING"))
        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, before.status)
        assertEquals(previousScheduledDate, before.inspectedDate)
        assertTrue(beforeCalls.none { it == today })

        val afterCalls = mutableListOf<LocalDate>()
        val todayIdentity = scheduledIdentity(
            "POWER_6_55", "EVENING", today, LocalTime.of(18, 0), "power-today"
        )
        val after = LatestDrawDiscoveryCoordinator(
            adaptersReturning(afterCalls, today, todayIdentity),
            clock = fixedClock(today, LocalTime.of(18, 30))
        ).discover(LatestDrawDiscoveryQuery("POWER_6_55", "EVENING"))
        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, after.status)
        assertEquals(today, after.inspectedDate)
        assertTrue(afterCalls.all { it == today })
    }

    @Test
    fun afterCurrentCutoffNotPublishedDoesNotFallBackToAnOlderDraw() = runBlocking {
        val today = LocalDate.of(2026, 12, 5)
        val calls = mutableListOf<LocalDate>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += request.localDate
                SourceFetchResult.NotPublished
            }
        }
        val result = LatestDrawDiscoveryCoordinator(
            adapters,
            clock = fixedClock(today, LocalTime.of(21, 10))
        ).discover(LatestDrawDiscoveryQuery("LOTTO_5_35", "NIGHT_21"))

        assertEquals(LatestDrawDiscoveryStatus.PENDING, result.status)
        assertEquals(today, result.inspectedDate)
        assertEquals(3, calls.size)
        assertTrue(calls.all { it == today })
        assertNull(result.refreshCandidate)
    }


    @Test
    fun explicitDiscoveryInstantOverridesCoordinatorWallClockAtResultCutoff() = runBlocking {
        val today = LocalDate.of(2026, 12, 5)
        val calls = mutableListOf<LocalDate>()
        val identity = scheduledIdentity(
            "POWER_6_55",
            "EVENING",
            today,
            LocalTime.of(18, 0),
            "power-explicit-instant"
        )
        val coordinator = LatestDrawDiscoveryCoordinator(
            adaptersReturning(calls, today, identity),
            clock = fixedClock(today, LocalTime.of(17, 0))
        )

        val result = coordinator.discover(
            LatestDrawDiscoveryQuery("POWER_6_55", "EVENING"),
            today,
            fixedClock(today, LocalTime.of(18, 30)).instant()
        )

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
        assertEquals(today, result.inspectedDate)
        assertTrue("The explicit 18:30 instant must keep discovery on today's Power draw.", calls.all { it == today })
    }

    private class FakeAdapter(
        override val source: PrimarySource,
        private val handler: suspend (PrimarySourceDiscoveryQuery) -> SourceFetchResult
    ) : PrimarySourceDiscoveryAdapter {
        override suspend fun discover(query: PrimarySourceDiscoveryQuery): SourceFetchResult =
            handler(query)
    }

    private fun identity(drawId: String, timestamp: String) = DrawIdentity(
        productId = "MEGA_6_45",
        drawId = drawId,
        drawAt = Instant.parse(timestamp),
        drawSlot = "EVENING"
    )

    private fun found(
        source: PrimarySource,
        identity: DrawIdentity,
        responseHeaders: Map<String, String> = emptyMap()
    ): SourceFetchResult {
        val payload = LotteryResultPayload.NumberDraw(
            productId = identity.productId,
            mainNumbers = listOf("1", "2", "3", "4", "5", "6")
        )
        val raw = "${source.name}:${identity.drawId}".toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(raw)
            .joinToString("") { "%02x".format(it) }
        val observation = SourceObservation(
            source = source,
            identity = identity,
            normalizedResult = "1,2,3,4,5,6",
            retrievedAt = identity.drawAt.plusSeconds(60),
            parserVersion = "discovery-test-v1",
            sha256 = digest
        )
        return SourceFetchResult.Found(
            PrimarySourceCapture(
                observation = observation,
                sourceUrl = "https://provider.test/draw",
                rawEvidence = raw,
                payload = payload,
                responseHeaders = responseHeaders
            )
        )
    }

    @Test
    fun twoConfiguredMatchingAdaptersAreSufficientForQuorumTrue() = runBlocking {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val adapters = listOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH).map { source ->
            FakeAdapter(source) { request ->
                if (request.localDate == latestDate) found(source, latest)
                else SourceFetchResult.NotPublished
            }
        }

        val result = LatestDrawDiscoveryCoordinator(adapters).discover(query, latestDate)

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
        assertEquals(latest, result.refreshCandidate)
        assertEquals(2, result.captures.size)
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
            result.captures.map { it.observation.source }.toSet()
        )
        assertEquals("UNAVAILABLE: adapter not configured", result.sourceOutcomes[PrimarySource.MINH_NGOC_NET_VN])
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
            result.report?.verification?.agreeingSources
        )
    }

    @Test
    fun missingThirdAdapterDoesNotCountAsNotPublishedForOlderDateFallback() = runBlocking {
        val older = identity("01596", "2026-12-02T11:00:00Z")
        val calls = mutableListOf<LocalDate>()
        val adapters = listOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH).map { source ->
            FakeAdapter(source) { request ->
                calls += request.localDate
                when (request.localDate) {
                    latestDate -> SourceFetchResult.NotPublished
                    olderDate -> found(source, older)
                    else -> SourceFetchResult.NotPublished
                }
            }
        }

        val result = LatestDrawDiscoveryCoordinator(adapters, maxLookbackDays = 7)
            .discover(query, latestDate)

        assertEquals(LatestDrawDiscoveryStatus.PENDING, result.status)
        assertEquals(latestDate, result.inspectedDate)
        assertNull(result.refreshCandidate)
        assertEquals(2, calls.size)
        assertEquals("UNAVAILABLE: adapter not configured", result.sourceOutcomes[PrimarySource.MINH_NGOC_NET_VN])
    }

}
