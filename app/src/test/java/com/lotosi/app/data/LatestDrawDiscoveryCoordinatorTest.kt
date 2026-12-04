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
import java.time.Instant
import java.time.LocalDate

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
            productId = "MEGA_6_45",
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
