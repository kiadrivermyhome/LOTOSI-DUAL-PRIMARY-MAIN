package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.VerificationStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class VerifiedCanonicalEvidenceSkipPolicyTest {
    private val identity = DrawIdentity(
        productId = "MEGA_6_45",
        drawId = "01595",
        drawAt = Instant.parse("2026-12-11T11:00:00Z"),
        drawSlot = "EVENING"
    )
    private val normalized = "1,2,3,4,5,6"

    @Test
    fun skipsOnlyTrueCanonicalWithTwoDistinctMatchingApprovedSources() {
        assertTrue(
            VerifiedCanonicalEvidenceSkipPolicy.canSkip(
                identity,
                VerificationStatus.TRUE.name,
                normalized,
                listOf(observation(PrimarySource.XSKT_COM_VN), observation(PrimarySource.MINH_CHINH))
            )
        )
    }

    @Test
    fun recognizesLegacyPowerJackpot2ObservationAsTheSameSixNumberResult() {
        val powerIdentity = identity.copy(productId = "POWER_6_55")
        val main = "4,27,37,39,42,49"
        val first = observation(PrimarySource.XSKT_COM_VN).copy(
            identity = powerIdentity,
            normalizedResult = main
        )
        val second = observation(PrimarySource.MINH_CHINH).copy(
            identity = powerIdentity,
            normalizedResult = "$main|S:23"
        )

        assertTrue(
            VerifiedCanonicalEvidenceSkipPolicy.canSkip(
                powerIdentity,
                VerificationStatus.TRUE.name,
                main,
                listOf(first, second)
            )
        )
    }

    @Test
    fun doesNotSkipWhenOnlyOneSourceIsStored() {
        assertFalse(
            VerifiedCanonicalEvidenceSkipPolicy.canSkip(
                identity,
                VerificationStatus.TRUE.name,
                normalized,
                listOf(observation(PrimarySource.XSKT_COM_VN))
            )
        )
    }

    @Test
    fun doesNotSkipWhenPayloadDiffers() {
        assertFalse(
            VerifiedCanonicalEvidenceSkipPolicy.canSkip(
                identity,
                VerificationStatus.TRUE.name,
                normalized,
                listOf(
                    observation(PrimarySource.XSKT_COM_VN),
                    observation(PrimarySource.MINH_CHINH).copy(normalizedResult = "1,2,3,4,5,7")
                )
            )
        )
    }

    @Test
    fun doesNotSkipPendingOrConflictingCanonicalStatus() {
        assertFalse(
            VerifiedCanonicalEvidenceSkipPolicy.canSkip(
                identity,
                "PENDING",
                normalized,
                listOf(observation(PrimarySource.XSKT_COM_VN), observation(PrimarySource.MINH_CHINH))
            )
        )
    }

    @Test
    fun doesNotCountDuplicateEvidenceFromTheSameSourceTwice() {
        val sameSource = observation(PrimarySource.XSKT_COM_VN)
        assertFalse(
            VerifiedCanonicalEvidenceSkipPolicy.canSkip(
                identity,
                VerificationStatus.TRUE.name,
                normalized,
                listOf(sameSource, sameSource.copy(retrievedAt = sameSource.retrievedAt.plusSeconds(60)))
            )
        )
    }

    private fun observation(source: PrimarySource): SourceObservation {
        val validSha256 = when (source) {
            PrimarySource.XSKT_COM_VN -> "a".repeat(64)
            PrimarySource.MINH_CHINH -> "b".repeat(64)
            PrimarySource.MINH_NGOC_NET_VN -> "c".repeat(64)
            else -> "d".repeat(64) // Archived enum identities are not active quorum sources.
        }
        return SourceObservation(
            source = source,
            identity = identity,
            normalizedResult = normalized,
            retrievedAt = Instant.parse("2026-12-12T00:00:00Z"),
            parserVersion = "incremental-skip-test-v1",
            sha256 = validSha256
        )
    }
}
