package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceObservation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.util.concurrent.CancellationException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class LatestDrawDiscoveryCoordinatorTest {
    private val query = LatestDrawDiscoveryQuery("MEGA_6_45", "EVENING")
    private val latestDate = LocalDate.of(2026, 12, 4)
    private val olderDate = LocalDate.of(2026, 12, 2)
    private val vietnamZone = ZoneId.of("Asia/Ho_Chi_Minh")

    @Test
    fun providerDiscoveryCancellationPropagatesInsteadOfBecomingPending() = runBlocking {
        val cancellation = CancellationException("simulated provider cancellation")
        val adapters = listOf(
            FakeAdapter(PrimarySource.XSKT_COM_VN) { throw cancellation },
            FakeAdapter(PrimarySource.MINH_CHINH) { SourceFetchResult.NotPublished },
            FakeAdapter(PrimarySource.MINH_NGOC_NET_VN) { SourceFetchResult.NotPublished }
        )

        val thrown = runCatching {
            LatestDrawDiscoveryCoordinator(adapters).discover(query, latestDate)
        }.exceptionOrNull()

        assertTrue(thrown is CancellationException)
    }

    @Test
    fun largestProviderDrawIdPreventsFallbackToAnOlderTwoSourceQuorum() = runBlocking {
        val lowerId = identity("01596", "2026-12-04T23:00:00Z")
        val largestId = identity("01597", "2026-12-02T01:00:00Z")
        val calls = mutableListOf<Pair<PrimarySource, LocalDate?>>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += source to request.localDate
                when (source) {
                    PrimarySource.XSKT_COM_VN -> found(source, largestId)
                    PrimarySource.MINH_CHINH,
                    PrimarySource.MINH_NGOC_NET_VN -> found(source, lowerId)
                    else -> SourceFetchResult.NotPublished
                }
            }
        }

        val result = LatestDrawDiscoveryCoordinator(adapters, maxLookbackDays = 7)
            .discover(query, latestDate)

        assertEquals(LatestDrawDiscoveryStatus.PENDING, result.status)
        assertEquals(largestId, result.refreshCandidate ?: result.report?.candidateIdentities?.single())
        assertEquals("01597", result.report?.candidateIdentities?.single()?.drawId)
        assertEquals(3, calls.size)
        assertTrue("Latest discovery must use product-index pages, not date URLs.", calls.all { it.second == null })
        assertTrue(result.reason.contains("older ID quorum"))
    }

    @Test
    fun malformedAgeCaptureIsExcludedFromProductIndexQuorum() = runBlocking {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { _ ->
                when (source) {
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

        val result = LatestDrawDiscoveryCoordinator(adapters).discover(query, latestDate)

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
    fun twoValidMatchingSourcesRemainQuorumTrueWhenThirdIndexResponseIsMalformed() = runBlocking {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { _ ->
                when (source) {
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
        assertTrue(result.sourceOutcomes.values.any { it.startsWith("INVALID:") })
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
            result.report?.verification?.agreeingSources
        )
    }

    @Test
    fun exactTwoOfThreeFromProductIndexProducesExplicitRefreshCandidate() = runBlocking {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { _ ->
                when (source) {
                    PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH -> found(source, latest)
                    PrimarySource.MINH_NGOC_NET_VN -> SourceFetchResult.Unavailable("temporary provider error")
                    else -> SourceFetchResult.Invalid("Inactive source.")
                }
            }
        }

        val result = LatestDrawDiscoveryCoordinator(adapters).discover(query, latestDate)
        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
        assertEquals(latest, result.refreshCandidate)
        assertEquals(2, result.captures.size)
    }

    @Test
    fun twoMatchingProvidersOutvoteOneUnavailableProviderWithoutDateFallback() = runBlocking {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val calls = mutableListOf<LocalDate?>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += request.localDate
                when (source) {
                    PrimarySource.XSKT_COM_VN -> SourceFetchResult.Unavailable("timeout")
                    else -> found(source, latest)
                }
            }
        }

        val result = LatestDrawDiscoveryCoordinator(adapters, maxLookbackDays = 14)
            .discover(query, latestDate)

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
        assertEquals(latest, result.refreshCandidate)
        assertEquals(2, result.captures.size)
        assertEquals(3, calls.size)
        assertTrue(calls.all { it == null })
    }

    @Test
    fun productIndexNoDataDoesNotCauseCalendarDayScanning() = runBlocking {
        val calls = mutableListOf<LocalDate?>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += request.localDate
                SourceFetchResult.NotPublished
            }
        }
        val result = LatestDrawDiscoveryCoordinator(
            adapters,
            maxLookbackDays = 14,
            clock = fixedClock(LocalDate.of(2026, 12, 6), LocalTime.of(7, 0))
        ).discover(LatestDrawDiscoveryQuery("LOTTO_5_35", "NIGHT_21"))

        assertEquals(LatestDrawDiscoveryStatus.NO_DATA, result.status)
        assertEquals(3, calls.size)
        assertTrue(calls.all { it == null })
        assertNull(result.refreshCandidate)
    }

    @Test
    fun exactDrawIdArchiveLookupUsesDateOnlyAsProviderMetadataRoute() = runBlocking {
        val calls = mutableListOf<LocalDate?>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += request.localDate
                if (request.localDate == latestDate) {
                    found(source, identity("01597", "2026-12-04T11:00:00Z"))
                } else {
                    SourceFetchResult.NotPublished
                }
            }
        }
        val now = LocalDate.of(2026, 12, 5).atTime(19, 0)
            .atZone(vietnamZone).toInstant()

        val result = LatestDrawDiscoveryCoordinator(adapters)
            .discoverExact(query, latestDate, now)

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
        assertEquals(latestDate, result.inspectedDate)
        assertEquals("01597", result.refreshCandidate?.drawId)
        assertEquals(3, calls.size)
        assertTrue(calls.all { it == latestDate })
    }

    @Test
    fun latestLottoDayAndNightIndexQueriesIgnoreTheConfiguredClockGate() = runBlocking {
        val today = LocalDate.of(2026, 12, 5)
        for ((slot, drawId, time) in listOf(
            Triple("DAY_13", "01061", LocalTime.of(13, 0)),
            Triple("NIGHT_21", "01062", LocalTime.of(21, 0))
        )) {
            val identity = DrawIdentity(
                productId = "LOTTO_5_35",
                drawId = drawId,
                drawAt = today.atTime(time).atZone(vietnamZone).toInstant(),
                drawSlot = slot
            )
            val calls = mutableListOf<LocalDate?>()
            val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
                FakeAdapter(source) { request ->
                    calls += request.localDate
                    if (source != PrimarySource.MINH_NGOC_NET_VN) found(source, identity)
                    else SourceFetchResult.NotPublished
                }
            }
            val result = LatestDrawDiscoveryCoordinator(
                adapters,
                clock = fixedClock(today, LocalTime.of(7, 22))
            ).discover(LatestDrawDiscoveryQuery("LOTTO_5_35", slot))

            assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
            assertEquals(today, result.inspectedDate)
            assertTrue(calls.all { it == null })
        }
    }

    @Test
    fun providerIndexSourceIDsAreAcceptedRegardlessOfWeekdayOrBroadcastTime() = runBlocking {
        val sourceDate = LocalDate.of(2026, 12, 6) // Sunday; no schedule inference is performed.
        val identity = DrawIdentity(
            productId = "POWER_6_55",
            drawId = "01435",
            drawAt = sourceDate.atTime(7, 0).atZone(vietnamZone).toInstant(),
            drawSlot = "EVENING"
        )
        val calls = mutableListOf<LocalDate?>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += request.localDate
                found(source, identity)
            }
        }
        val result = LatestDrawDiscoveryCoordinator(
            adapters,
            clock = fixedClock(sourceDate, LocalTime.of(7, 0))
        ).discover(LatestDrawDiscoveryQuery("POWER_6_55", "EVENING"))

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
        assertEquals("01435", result.refreshCandidate?.drawId)
        assertTrue(calls.all { it == null })
    }

    @Test
    fun olderTargetUsesIndexDateThenQueriesOnlySourcesWithoutIndexCapture() = runBlocking {
        val target = identity("01431", "2026-12-02T11:00:00Z")
        val calls = mutableListOf<Triple<PrimarySource, LocalDate?, String?>>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += Triple(source, request.localDate, request.targetDrawId)
                when {
                    request.localDate == null && source == PrimarySource.XSKT_COM_VN ->
                        found(source, target)
                    request.localDate == null ->
                        SourceFetchResult.Invalid("Target ID is outside this provider's current index.")
                    request.localDate == olderDate ->
                        found(source, target)
                    else -> SourceFetchResult.Invalid("Unexpected exact-date route.")
                }
            }
        }
        val now = LocalDate.of(2026, 12, 4).atTime(12, 0)
            .atZone(vietnamZone).toInstant()

        val result = LatestDrawDiscoveryCoordinator(
            adapters,
            clock = fixedClock(LocalDate.of(2026, 12, 4), LocalTime.NOON)
        ).discoverByDrawId(query, "01431", now)

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
        assertEquals(target, result.refreshCandidate)
        assertEquals(3, result.captures.size)
        assertEquals(1, calls.count { it.first == PrimarySource.XSKT_COM_VN })
        assertEquals(2, calls.count { it.first == PrimarySource.MINH_CHINH })
        assertEquals(2, calls.count { it.first == PrimarySource.MINH_NGOC_NET_VN })
        assertTrue(calls.filter { it.first == PrimarySource.XSKT_COM_VN }
            .all { it.second == null })
        assertEquals(
            1,
            calls.count { it.first == PrimarySource.MINH_CHINH && it.second == olderDate }
        )
        assertEquals(
            1,
            calls.count { it.first == PrimarySource.MINH_NGOC_NET_VN && it.second == olderDate }
        )
        assertTrue(calls.all { it.third == "01431" })
    }

    @Test
    fun remainingProviderCanResolveSameIdentityIndexPayloadDissent() = runBlocking {
        val target = identity("01597", "2026-12-04T11:00:00Z")
        val calls = mutableListOf<Triple<PrimarySource, LocalDate?, String?>>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += Triple(source, request.localDate, request.targetDrawId)
                when {
                    request.localDate == null && source == PrimarySource.XSKT_COM_VN ->
                        found(source, target)
                    request.localDate == null && source == PrimarySource.MINH_NGOC_NET_VN ->
                        found(source, target, normalizedResult = "02,03,04,05,06,07")
                    request.localDate == null ->
                        SourceFetchResult.Invalid("Target ID is outside this index.")
                    request.localDate == LocalDate.of(2026, 12, 4) ->
                        found(source, target)
                    else -> SourceFetchResult.Invalid("Unexpected exact-date request.")
                }
            }
        }
        val now = LocalDate.of(2026, 12, 4).atTime(12, 0)
            .atZone(vietnamZone).toInstant()

        val result = LatestDrawDiscoveryCoordinator(
            adapters,
            clock = fixedClock(LocalDate.of(2026, 12, 4), LocalTime.NOON)
        ).discoverByDrawId(query, "01597", now)

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
        assertEquals(target, result.refreshCandidate)
        assertEquals(1, calls.count { it.first == PrimarySource.XSKT_COM_VN })
        assertEquals(2, calls.count { it.first == PrimarySource.MINH_CHINH })
        assertEquals(1, calls.count { it.first == PrimarySource.MINH_NGOC_NET_VN })
        assertEquals(3, result.captures.size)
        assertEquals("CAPTURED", result.sourceOutcomes[PrimarySource.XSKT_COM_VN])
        assertEquals("CAPTURED", result.sourceOutcomes[PrimarySource.MINH_CHINH])
    }

    @Test
    fun alternateProviderCanSeedExactDateWhenXsktIndexHasTheTargetGap() = runBlocking {
        val target = identity("01597", "2026-12-04T11:00:00Z")
        val calls = mutableListOf<Triple<PrimarySource, LocalDate?, String?>>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += Triple(source, request.localDate, request.targetDrawId)
                when {
                    request.localDate == null && source == PrimarySource.MINH_NGOC_NET_VN ->
                        found(source, target)
                    request.localDate == null ->
                        SourceFetchResult.Invalid("Target ID is not available on this index.")
                    request.localDate == LocalDate.of(2026, 12, 4) ->
                        found(source, target)
                    else -> SourceFetchResult.Invalid("Unexpected exact-date request.")
                }
            }
        }
        val now = LocalDate.of(2026, 12, 4).atTime(12, 0)
            .atZone(vietnamZone).toInstant()

        val result = LatestDrawDiscoveryCoordinator(
            adapters,
            clock = fixedClock(LocalDate.of(2026, 12, 4), LocalTime.NOON)
        ).discoverByDrawId(query, "01597", now)

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
        assertEquals(target, result.refreshCandidate)
        assertEquals(1, calls.count { it.first == PrimarySource.MINH_NGOC_NET_VN })
        assertEquals(2, calls.count { it.first == PrimarySource.XSKT_COM_VN })
        assertEquals(2, calls.count { it.first == PrimarySource.MINH_CHINH })
        assertTrue(calls.filter { it.first != PrimarySource.MINH_NGOC_NET_VN }
            .any { it.second == LocalDate.of(2026, 12, 4) })
        assertEquals(3, result.captures.size)
    }

    @Test
    fun lottoAllSessionsExactDateFallbackUsesSeedConcreteSession() = runBlocking {
        val lottoDate = LocalDate.of(2026, 12, 2)
        val target = DrawIdentity(
            productId = "LOTTO_5_35",
            drawId = "01060",
            drawAt = lottoDate.atTime(13, 0).atZone(vietnamZone).toInstant(),
            drawSlot = "DAY_13"
        )
        val calls = mutableListOf<Triple<PrimarySource, LocalDate?, String>>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += Triple(source, request.localDate, request.drawSlot)
                when {
                    request.localDate == null && source == PrimarySource.XSKT_COM_VN ->
                        found(source, target)
                    request.localDate == null ->
                        SourceFetchResult.Invalid("Target ID is outside this provider's current index.")
                    else -> found(source, target)
                }
            }
        }
        val lottoQuery = LatestDrawDiscoveryQuery(
            "LOTTO_5_35",
            com.lotosi.app.domain.DatasetSnapshotScope.ALL_SESSIONS
        )
        val now = LocalDate.of(2026, 12, 4).atTime(12, 0)
            .atZone(vietnamZone).toInstant()

        val result = LatestDrawDiscoveryCoordinator(
            adapters,
            clock = fixedClock(LocalDate.of(2026, 12, 4), LocalTime.NOON)
        ).discoverByDrawId(lottoQuery, "01060", now)

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, result.status)
        assertEquals(target, result.refreshCandidate)
        assertTrue(calls.filter { it.second == lottoDate }.all { it.third == "DAY_13" })
        assertEquals(1, calls.count { it.first == PrimarySource.XSKT_COM_VN })
        assertEquals(1, calls.count {
            it.first == PrimarySource.MINH_CHINH && it.second == lottoDate
        })
        assertEquals(1, calls.count {
            it.first == PrimarySource.MINH_NGOC_NET_VN && it.second == lottoDate
        })
    }

    @Test
    fun missingIndexCaptureDoesNotGuessDateForHistoricalFallback() = runBlocking {
        val calls = mutableListOf<LocalDate?>()
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            FakeAdapter(source) { request ->
                calls += request.localDate
                SourceFetchResult.Unavailable("No source-proven target date.")
            }
        }
        val now = LocalDate.of(2026, 12, 4).atTime(12, 0)
            .atZone(vietnamZone).toInstant()

        val result = LatestDrawDiscoveryCoordinator(
            adapters,
            clock = fixedClock(LocalDate.of(2026, 12, 4), LocalTime.NOON)
        ).discoverByDrawId(query, "01431", now)

        assertEquals(LatestDrawDiscoveryStatus.PENDING, result.status)
        assertEquals(3, calls.size)
        assertTrue(calls.all { it == null })
        assertTrue(result.captures.isEmpty())
    }

    private fun fixedClock(date: LocalDate, time: LocalTime): Clock =
        Clock.fixed(date.atTime(time).atZone(vietnamZone).toInstant(), vietnamZone)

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
        responseHeaders: Map<String, String> = emptyMap(),
        normalizedResult: String = "1,2,3,4,5,6"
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
            normalizedResult = normalizedResult,
            retrievedAt = identity.drawAt.plusSeconds(60),
            parserVersion = "discovery-test-v2",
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
}
