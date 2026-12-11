package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant

class DiscoverLatestDrawUseCaseTest {
    private val useCase = DiscoverLatestDrawUseCase()
    private val query = LatestDrawDiscoveryQuery("MEGA_6_45", "EVENING")
    private val resultA = "1,2,3,4,5,6"
    private val resultB = "7,8,9,10,11,12"

    private fun identity(
        drawId: String,
        at: String,
        productId: String = "MEGA_6_45",
        slot: String = "EVENING"
    ) = DrawIdentity(productId, drawId, Instant.parse(at), slot)

    private fun observation(
        source: PrimarySource,
        draw: DrawIdentity,
        result: String = resultA
    ): SourceObservation {
        val bytes = "${source.name}:${draw.drawId}:$result".toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        return SourceObservation(
            source = source,
            identity = draw,
            normalizedResult = result,
            retrievedAt = draw.drawAt.plusSeconds(60),
            parserVersion = "discovery-test-v2",
            sha256 = digest
        )
    }

    @Test
    fun largestDrawIdWithTwoMatchingSourcesAndOneDissentingSourceIsQuorumTrue() {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val report = useCase.execute(
            query,
            listOf(
                observation(PrimarySource.XSKT_COM_VN, latest),
                observation(PrimarySource.MINH_CHINH, latest),
                observation(PrimarySource.MINH_NGOC_NET_VN, latest, resultB)
            )
        )

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, report.status)
        assertEquals(latest, report.candidateIdentities.single())
        assertEquals(VerificationStatus.TRUE, report.verification?.status)
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
            report.verification?.agreeingSources
        )
        assertEquals(setOf(PrimarySource.MINH_NGOC_NET_VN), report.verification?.dissentingSources)
        assertEquals(3, report.latestObservations.size)
    }

    @Test
    fun largestDrawIdWinsEvenWhenItsMetadataTimestampIsEarlier() {
        val lowerId = identity("01596", "2026-12-04T23:00:00Z")
        val largestId = identity("01597", "2026-12-02T01:00:00Z")
        val report = useCase.execute(
            query,
            listOf(
                observation(PrimarySource.XSKT_COM_VN, lowerId),
                observation(PrimarySource.MINH_CHINH, lowerId),
                observation(PrimarySource.MINH_NGOC_NET_VN, largestId)
            )
        )

        assertEquals(LatestDrawDiscoveryStatus.PENDING, report.status)
        assertEquals("01597", report.candidateIdentities.single().drawId)
        assertEquals(1, report.latestObservations.size)
        assertEquals(VerificationStatus.PENDING, report.verification?.status)
        assertTrue(report.reason.contains("older ID quorum was not substituted"))
    }

    @Test
    fun largestDrawIdWithTwoDifferentResultsIsConflict() {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val report = useCase.execute(
            query,
            listOf(
                observation(PrimarySource.XSKT_COM_VN, latest),
                observation(PrimarySource.MINH_CHINH, latest, resultB)
            )
        )

        assertEquals(LatestDrawDiscoveryStatus.CONFLICT, report.status)
        assertEquals(VerificationStatus.CONFLICT, report.verification?.status)
        assertTrue(report.latestObservations.isNotEmpty())
    }

    @Test
    fun duplicateConflictingObservationMakesThatSourceUnusable() {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val report = useCase.execute(
            query,
            listOf(
                observation(PrimarySource.XSKT_COM_VN, latest),
                observation(PrimarySource.XSKT_COM_VN, latest, resultB),
                observation(PrimarySource.MINH_CHINH, latest),
                observation(PrimarySource.MINH_NGOC_NET_VN, latest, resultB)
            )
        )

        assertEquals(LatestDrawDiscoveryStatus.CONFLICT, report.status)
        assertEquals(setOf(PrimarySource.XSKT_COM_VN), report.verification?.unusableSources)
        assertEquals(VerificationStatus.CONFLICT, report.verification?.status)
    }

    @Test
    fun sameMaximumDrawIdWithDifferentSourceDateIdentityIsAmbiguous() {
        val first = identity("01598", "2026-12-04T11:00:00Z")
        val second = identity("01598", "2026-12-05T11:00:00Z")
        val report = useCase.execute(
            query,
            listOf(
                observation(PrimarySource.XSKT_COM_VN, first),
                observation(PrimarySource.MINH_CHINH, second)
            )
        )

        assertEquals(LatestDrawDiscoveryStatus.AMBIGUOUS, report.status)
        assertEquals(2, report.candidateIdentities.size)
        assertNull(report.verification)
    }

    @Test
    fun lottoDayAndNightRetainTheirOwnSlotsWhileIDsRemainNumericallyComparable() {
        val day = identity(
            "01047",
            "2026-12-04T06:00:00Z",
            productId = "LOTTO_5_35",
            slot = "DAY_13"
        )
        val night = identity(
            "01048",
            "2026-12-04T14:00:00Z",
            productId = "LOTTO_5_35",
            slot = "NIGHT_21"
        )
        val observations = listOf(
            observation(PrimarySource.XSKT_COM_VN, day),
            observation(PrimarySource.MINH_CHINH, day),
            observation(PrimarySource.XSKT_COM_VN, night),
            observation(PrimarySource.MINH_CHINH, night)
        )

        val dayReport = useCase.execute(
            LatestDrawDiscoveryQuery("LOTTO_5_35", "DAY_13"),
            observations
        )
        val nightReport = useCase.execute(
            LatestDrawDiscoveryQuery("LOTTO_5_35", "NIGHT_21"),
            observations
        )

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, dayReport.status)
        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, nightReport.status)
        assertEquals("DAY_13", dayReport.candidateIdentities.single().drawSlot)
        assertEquals("NIGHT_21", nightReport.candidateIdentities.single().drawSlot)
        assertEquals(2, dayReport.ignoredObservationCount)
        assertEquals(2, nightReport.ignoredObservationCount)
    }

    @Test
    fun inactiveSourcesAreIgnoredAndCannotCreateQuorum() {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val report = useCase.execute(
            query,
            listOf(
                observation(PrimarySource.XSKT_COM_VN, latest),
                observation(PrimarySource.XOSO_XYZ_ARCHIVED, latest),
                observation(PrimarySource.MINH_CHINH, latest)
            )
        )

        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, report.status)
        assertEquals(1, report.ignoredObservationCount)
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
            report.verification?.agreeingSources
        )
    }

    @Test
    fun calendarWeekdayAndClockAreNotAdmissionFiltersForDrawIdDiscovery() {
        val sourceIdentity = identity("01433", "2026-12-06T01:00:00Z", "POWER_6_55")
        val report = useCase.execute(
            LatestDrawDiscoveryQuery("POWER_6_55", "EVENING"),
            listOf(
                observation(PrimarySource.XSKT_COM_VN, sourceIdentity),
                observation(PrimarySource.MINH_CHINH, sourceIdentity)
            )
        )
        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, report.status)
        assertEquals("01433", report.candidateIdentities.single().drawId)
        assertEquals(0, report.ignoredObservationCount)

        val invalidSlot = useCase.execute(
            LatestDrawDiscoveryQuery("LOTTO_5_35", "EVENING"),
            emptyList()
        )
        assertEquals(LatestDrawDiscoveryStatus.INVALID_QUERY, invalidSlot.status)
    }

    @Test
    fun nonNaturalDrawIdsAreIgnoredBeforeChoosingTheLatestFrontier() {
        val latest = identity("01597", "2026-12-04T11:00:00Z")
        val malformed = identity("0159A", "2026-12-05T11:00:00Z")
        val report = useCase.execute(
            query,
            listOf(
                observation(PrimarySource.XSKT_COM_VN, latest),
                observation(PrimarySource.MINH_CHINH, latest),
                observation(PrimarySource.MINH_NGOC_NET_VN, malformed)
            )
        )
        assertEquals(LatestDrawDiscoveryStatus.QUORUM_TRUE, report.status)
        assertEquals("01597", report.candidateIdentities.single().drawId)
        assertEquals(1, report.ignoredObservationCount)
    }
}
