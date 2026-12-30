package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class TwoOfThreeVerifierTest {
    private val verifier = TwoOfThreeVerifier()
    private val identity = DrawIdentity(
        productId = "sample-product",
        drawId = "01597",
        drawAt = Instant.parse("2026-12-03T12:00:00Z"),
        drawSlot = "main"
    )
    private val time = Instant.parse("2026-12-03T12:01:00Z")

    private fun observation(source: PrimarySource, result: String, draw: DrawIdentity = identity) =
        SourceObservation(
            source = source,
            identity = draw,
            normalizedResult = result,
            retrievedAt = time,
            parserVersion = "unconfigured-contract-v1",
            sha256 = "a".repeat(64)
        )

    @Test fun quorumThresholdIsHardLockedToExactlyTwo() {
        assertEquals(2, PrimarySource.MINIMUM_PRIMARY_QUORUM)
    }

    @Test fun twoMatchingSourcesAreTrueButNotYetTrainingEligible() {
        val decision = verifier.verify(identity, listOf(
            observation(PrimarySource.XSKT_COM_VN, "01,02,03"),
            observation(PrimarySource.MINH_CHINH, "01,02,03")
        ))
        assertEquals(VerificationStatus.TRUE, decision.status)
        assertFalse(decision.trainingEligible)
        assertEquals(2, decision.agreeingSources.size)
    }

    @Test fun verifierAcceptsDisplayedAndUnpaddedOfficialMãKỳRepresentations() {
        val displayedTarget = identity.copy(drawId = "#01597")
        val unpaddedObservation = identity.copy(drawId = "1597")
        val decision = verifier.verify(
            displayedTarget,
            listOf(
                observation(
                    PrimarySource.XSKT_COM_VN,
                    "01,02,03",
                    unpaddedObservation
                ),
                observation(
                    PrimarySource.MINH_CHINH,
                    "01,02,03",
                    displayedTarget
                )
            )
        )

        assertEquals(VerificationStatus.TRUE, decision.status)
        assertEquals(2, decision.agreeingSources.size)
    }

    @Test fun twoMatchingSourcesRemainTrueWithDissentButNotTrainingEligible() {
        val decision = verifier.verify(identity, listOf(
            observation(PrimarySource.XSKT_COM_VN, "01,02,03"),
            observation(PrimarySource.MINH_CHINH, "01,02,03"),
            observation(PrimarySource.MINH_NGOC_NET_VN, "01,02,04")
        ))
        assertEquals(VerificationStatus.TRUE, decision.status)
        assertFalse(decision.trainingEligible)
        assertEquals(setOf(PrimarySource.MINH_NGOC_NET_VN), decision.dissentingSources)
    }

    @Test fun oneAvailableSourceIsPendingNotEligible() {
        val decision = verifier.verify(identity, listOf(
            observation(PrimarySource.XSKT_COM_VN, "01,02,03")
        ))
        assertEquals(VerificationStatus.PENDING, decision.status)
        assertFalse(decision.trainingEligible)
    }

    @Test fun twoDifferentSourcesWithoutPairAreConflict() {
        val decision = verifier.verify(identity, listOf(
            observation(PrimarySource.XSKT_COM_VN, "01,02,03"),
            observation(PrimarySource.MINH_CHINH, "01,02,04")
        ))
        assertEquals(VerificationStatus.CONFLICT, decision.status)
        assertFalse(decision.trainingEligible)
    }

    @Test fun wrongDrawIdentityCannotCreateQuorum() {
        val otherDraw = identity.copy(drawId = "01598")
        val decision = verifier.verify(identity, listOf(
            observation(PrimarySource.XSKT_COM_VN, "01,02,03"),
            observation(PrimarySource.MINH_CHINH, "01,02,03", otherDraw)
        ))
        assertEquals(VerificationStatus.PENDING, decision.status)
        assertFalse(decision.trainingEligible)
    }


    @Test fun everyPossiblePairAmongTheThreePrimarySourcesCanReachTrue() {
        val pairs = listOf(
            PrimarySource.XSKT_COM_VN to PrimarySource.MINH_CHINH,
            PrimarySource.XSKT_COM_VN to PrimarySource.MINH_NGOC_NET_VN,
            PrimarySource.MINH_CHINH to PrimarySource.MINH_NGOC_NET_VN
        )
        pairs.forEach { (first, second) ->
            val decision = verifier.verify(identity, listOf(
                observation(first, "01,02,03"),
                observation(second, "01,02,03")
            ))
            assertEquals("$first + $second", VerificationStatus.TRUE, decision.status)
            assertFalse("$first + $second", decision.trainingEligible)
        }
    }

    @Test fun historicalXosoIdentitiesCannotParticipateInPrimaryQuorum() {
        listOf(
            PrimarySource.XOSO_XYZ,
            PrimarySource.XOSO_XYZ_ARCHIVED
        ).forEach { historicalSource ->
            val decision = verifier.verify(identity, listOf(
                observation(PrimarySource.XSKT_COM_VN, "01,02,03"),
                observation(historicalSource, "01,02,03")
            ))
            assertEquals(historicalSource.name, VerificationStatus.PENDING, decision.status)
            assertFalse(historicalSource.name, decision.trainingEligible)
            assertTrue(historicalSource.name, decision.agreeingSources.isEmpty())
        }
    }

    @Test fun conflictingDuplicateFromOneSourceIsExcluded() {
        val decision = verifier.verify(identity, listOf(
            observation(PrimarySource.XSKT_COM_VN, "01,02,03"),
            observation(PrimarySource.XSKT_COM_VN, "01,02,04"),
            observation(PrimarySource.MINH_CHINH, "01,02,03"),
            observation(PrimarySource.MINH_NGOC_NET_VN, "01,02,04")
        ))
        assertEquals(VerificationStatus.CONFLICT, decision.status)
        assertFalse(decision.trainingEligible)
        assertEquals(setOf(PrimarySource.XSKT_COM_VN), decision.unusableSources)
    }

    @Test fun sameOfficialDrawIdReachesResultQuorumDespiteDifferentScheduleMetadata() {
        val alternateMetadata = identity.copy(
            drawAt = Instant.parse("2026-12-04T12:00:00Z"),
            drawSlot = "alternate-session"
        )
        val decision = verifier.verify(identity, listOf(
            observation(PrimarySource.XSKT_COM_VN, "01,02,03", identity),
            observation(PrimarySource.MINH_CHINH, "01,02,03", alternateMetadata)
        ))
        assertEquals(VerificationStatus.TRUE, decision.status)
        assertEquals(2, decision.agreeingSources.size)
        assertFalse(decision.trainingEligible)
    }

    @Test fun sameDrawIdFromAnotherProductCannotReachResultQuorum() {
        val otherProduct = identity.copy(productId = "another-product")
        val decision = verifier.verify(identity, listOf(
            observation(PrimarySource.XSKT_COM_VN, "01,02,03", identity),
            observation(PrimarySource.MINH_CHINH, "01,02,03", otherProduct)
        ))
        assertEquals(VerificationStatus.PENDING, decision.status)
        assertTrue(decision.agreeingSources.isEmpty())
    }

}
