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

    @Test fun optionalLottoBonusDoesNotPreventTwoOfFourMainNumberQuorum() {
        val main = listOf("3", "12", "18", "28", "33")
        val withoutBonus = LotteryResultPayloadCanonicalizer.normalizedResult(
            LotteryResultPayload.NumberDraw("LOTTO_5_35", main)
        )
        val withBonus = LotteryResultPayloadCanonicalizer.normalizedResult(
            LotteryResultPayload.NumberDraw("LOTTO_5_35", main, "7")
        )
        assertEquals(withoutBonus, withBonus)

        val lottoIdentity = identity.copy(productId = "LOTTO_5_35", drawSlot = "DAY_13")
        val decision = verifier.verify(lottoIdentity, listOf(
            observation(PrimarySource.XSKT_COM_VN, withoutBonus, lottoIdentity),
            observation(PrimarySource.VIETVUDANH_GITHUB, withBonus, lottoIdentity)
        ))
        assertEquals(VerificationStatus.TRUE, decision.status)
        assertEquals(2, decision.agreeingSources.size)
    }

    @Test fun aTwoAgainstTwoResultSplitIsConflictNotAnArbitraryTrueQuorum() {
        val decision = verifier.verify(identity, listOf(
            observation(PrimarySource.XSKT_COM_VN, "01,02,03"),
            observation(PrimarySource.MINH_CHINH, "01,02,03"),
            observation(PrimarySource.MINH_NGOC_NET_VN, "01,02,04"),
            observation(PrimarySource.VIETVUDANH_GITHUB, "01,02,04")
        ))

        assertEquals(VerificationStatus.CONFLICT, decision.status)
        assertFalse(decision.trainingEligible)
        assertTrue(decision.agreeingSources.isEmpty())
    }

    @Test fun legacyPowerJackpot2ObservationMetadataDoesNotSplitTheMainNumberQuorum() {
        val powerIdentity = identity.copy(productId = "POWER_6_55", drawSlot = "EVENING")
        val mainNumbers = "4,27,37,39,42,49"
        val decision = verifier.verify(powerIdentity, listOf(
            observation(PrimarySource.XSKT_COM_VN, mainNumbers, powerIdentity),
            observation(PrimarySource.VIETVUDANH_GITHUB, "$mainNumbers|S:23", powerIdentity)
        ))

        assertEquals(VerificationStatus.TRUE, decision.status)
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.VIETVUDANH_GITHUB),
            decision.agreeingSources
        )
    }

    @Test fun legacyLottoBonusObservationMetadataDoesNotSplitTheFiveMainNumberQuorum() {
        val lottoIdentity = identity.copy(productId = "LOTTO_5_35", drawSlot = "DAY_13")
        val mainNumbers = "3,12,18,28,33"
        val decision = verifier.verify(lottoIdentity, listOf(
            observation(PrimarySource.XSKT_COM_VN, mainNumbers, lottoIdentity),
            observation(PrimarySource.MINH_CHINH, "$mainNumbers|S:7", lottoIdentity)
        ))

        assertEquals(VerificationStatus.TRUE, decision.status)
        assertEquals(2, decision.agreeingSources.size)
    }

    @Test fun conflictingDuplicateStoredKeysFromOneSourceRemainUnusableAfterNormalization() {
        val powerIdentity = identity.copy(productId = "POWER_6_55", drawSlot = "EVENING")
        val decision = verifier.verify(powerIdentity, listOf(
            observation(PrimarySource.XSKT_COM_VN, "4,27,37,39,42,49|S:23", powerIdentity),
            observation(PrimarySource.XSKT_COM_VN, "4,27,37,39,42,50|S:23", powerIdentity),
            observation(PrimarySource.MINH_CHINH, "4,27,37,39,42,49", powerIdentity),
            observation(PrimarySource.VIETVUDANH_GITHUB, "4,27,37,39,42,49", powerIdentity)
        ))

        assertEquals(VerificationStatus.TRUE, decision.status)
        assertEquals(setOf(PrimarySource.XSKT_COM_VN), decision.unusableSources)
        assertEquals(
            setOf(PrimarySource.MINH_CHINH, PrimarySource.VIETVUDANH_GITHUB),
            decision.agreeingSources
        )
    }

    @Test fun malformedDuplicateRowIsQuarantinedAndDoesNotEraseValidTwoOfFourVotes() {
        val powerIdentity = identity.copy(productId = "POWER_6_55", drawSlot = "EVENING")
        val decision = verifier.verify(powerIdentity, listOf(
            observation(PrimarySource.XSKT_COM_VN, "4,27,37,39,42,49", powerIdentity),
            observation(PrimarySource.XSKT_COM_VN, "conflicting-payload", powerIdentity),
            observation(PrimarySource.MINH_CHINH, "4,27,37,39,42,49", powerIdentity)
        ))

        assertEquals(VerificationStatus.TRUE, decision.status)
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
            decision.agreeingSources
        )
        assertTrue(decision.unusableSources.isEmpty())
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


    @Test fun everyPossiblePairAmongTheFourPrimarySourcesCanReachTrue() {
        val sources = PrimarySource.ACTIVE_PRIMARY_SOURCES.toList()
        val pairs = sources.flatMapIndexed { index, first ->
            sources.drop(index + 1).map { second -> first to second }
        }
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
}
