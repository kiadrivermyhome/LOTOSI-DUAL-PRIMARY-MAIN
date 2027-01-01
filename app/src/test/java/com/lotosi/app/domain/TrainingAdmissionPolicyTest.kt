package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant

class TrainingAdmissionPolicyTest {
    private val policy = TrainingAdmissionPolicy()
    private val identity = DrawIdentity(
        productId = "MEGA_6_45",
        drawId = "01596",
        drawAt = Instant.parse("2026-12-02T11:00:00Z"),
        drawSlot = "EVENING"
    )
    private val evaluatedAt = Instant.parse("2026-12-02T12:00:00Z")
    private val raw = "sanitized immutable source evidence".toByteArray()
    private val digest = MessageDigest.getInstance("SHA-256")
        .digest(raw).joinToString("") { "%02x".format(it) }

    private fun observation(source: PrimarySource, result: String = "1,2,3,4,5,6",
                            retrievedAt: Instant = Instant.parse("2026-12-02T11:30:00Z")) =
        SourceObservation(source, identity, result, retrievedAt, "fixture-v1", digest)

    private fun evidence(source: PrimarySource, url: String) =
        TrainingSourceEvidence(source, url, raw)

    private fun request(
        status: VerificationStatus = VerificationStatus.TRUE,
        observations: List<SourceObservation> = listOf(
            observation(PrimarySource.XSKT_COM_VN),
            observation(PrimarySource.MINH_CHINH)
        ),
        proofs: List<TrainingSourceEvidence> = listOf(
            evidence(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn/result"),
            evidence(PrimarySource.MINH_CHINH, "https://www.minhchinh.com/result")
        ),
        payload: LotteryResultPayload = LotteryResultPayload.NumberDraw(
            "MEGA_6_45", listOf("1", "2", "3", "4", "5", "6")
        )
    ) = TrainingAdmissionRequest(
        expectedIdentity = identity,
        expectedNormalizedResult = "1,2,3,4,5,6",
        payload = payload,
        verification = VerificationDecision(
            status, false,
            if (status == VerificationStatus.TRUE)
                setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH)
            else emptySet(),
            emptySet(), emptySet(), "test"
        ),
        observations = observations,
        evidence = proofs,
        evaluatedAt = evaluatedAt
    )

    @Test fun validTwoSourceEvidencePassesAdmission() {
        val decision = policy.evaluate(request())
        assertTrue(decision.eligible)
        assertEquals(2, decision.acceptedSources.size)
        assertTrue(decision.rejectedSources.isEmpty())
    }

    @Test fun quorumAloneDoesNotPassAdmissionWithoutRawEvidence() {
        val decision = policy.evaluate(request(proofs = emptyList()))
        assertFalse(decision.eligible)
    }

    @Test fun conflictingMetadataForSameOfficialDrawIdBlocksAdmission() {
        val conflicting = observation(PrimarySource.XSKT_COM_VN).copy(
            identity = identity.copy(drawAt = Instant.parse("2026-12-03T11:00:00Z"))
        )
        val decision = policy.evaluate(request(observations = listOf(
            observation(PrimarySource.XSKT_COM_VN), conflicting,
            observation(PrimarySource.MINH_CHINH)
        )))
        assertFalse(decision.eligible)
        assertEquals(setOf(PrimarySource.XSKT_COM_VN), decision.rejectedSources)
    }

    @Test fun metadataMismatchFromOneResultVoterDoesNotOverrideIndependentMetadataQuorum() {
        val observations = listOf(
            observation(PrimarySource.XSKT_COM_VN),
            observation(PrimarySource.MINH_CHINH),
            observation(PrimarySource.MINH_NGOC_NET_VN).copy(
                identity = identity.copy(drawSlot = "DAY_13")
            )
        )
        val verification = TwoOfThreeVerifier().verify(identity, observations)
        val decision = policy.evaluate(request(
            observations = observations,
            proofs = listOf(
                evidence(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn/result"),
                evidence(PrimarySource.MINH_CHINH, "https://www.minhchinh.com/result"),
                evidence(PrimarySource.MINH_NGOC_NET_VN, "https://xosominhngoc.net.vn/result")
            )
        ).copy(verification = verification))
        assertTrue(decision.reason, decision.eligible)
        assertEquals(3, decision.acceptedSources.size)
    }
    @Test fun resultQuorumDoesNotOverrideMetadataMismatch() {
        val mismatched = observation(PrimarySource.XSKT_COM_VN).copy(
            identity = identity.copy(drawSlot = "DAY_13")
        )
        val decision = policy.evaluate(request(observations = listOf(
            mismatched, observation(PrimarySource.MINH_CHINH)
        )))
        assertFalse(decision.eligible)
        assertEquals(setOf(PrimarySource.XSKT_COM_VN), decision.rejectedSources)
    }

    @Test fun schemaFailureBlocksAdmission() {
        val decision = policy.evaluate(request(payload = LotteryResultPayload.NumberDraw(
            "MEGA_6_45", listOf("1", "2", "3", "4", "5")
        )))
        assertFalse(decision.eligible)
    }

    @Test fun canonicalResultMustMatchPayload() {
        val decision = policy.evaluate(request(observations = listOf(
            observation(PrimarySource.XSKT_COM_VN, "1,2,3,4,5,7"),
            observation(PrimarySource.MINH_CHINH, "1,2,3,4,5,7")
        )))
        assertFalse(decision.eligible)
    }

    @Test fun wrongProvenanceHostBlocksAdmission() {
        val decision = policy.evaluate(request(proofs = listOf(
            evidence(PrimarySource.XSKT_COM_VN, "https://fake-xskt.com/result"),
            evidence(PrimarySource.MINH_CHINH, "https://www.minhchinh.com/result")
        )))
        assertFalse(decision.eligible)
        assertEquals(setOf(PrimarySource.XSKT_COM_VN), decision.rejectedSources)
    }

    @Test fun nonHttpsSourceUrlBlocksAdmission() {
        val decision = policy.evaluate(request(proofs = listOf(
            evidence(PrimarySource.XSKT_COM_VN, "http://xskt.com.vn/result"),
            evidence(PrimarySource.MINH_CHINH, "https://www.minhchinh.com/result")
        )))
        assertFalse(decision.eligible)
        assertEquals(setOf(PrimarySource.XSKT_COM_VN), decision.rejectedSources)
    }

    @Test fun sourceUrlWithCredentialsBlocksAdmission() {
        val decision = policy.evaluate(request(proofs = listOf(
            evidence(PrimarySource.XSKT_COM_VN, "https://user@xskt.com.vn/result"),
            evidence(PrimarySource.MINH_CHINH, "https://www.minhchinh.com/result")
        )))
        assertFalse(decision.eligible)
    }

    @Test fun sourceUrlWithUnapprovedPortBlocksAdmission() {
        val decision = policy.evaluate(request(proofs = listOf(
            evidence(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn:8443/result"),
            evidence(PrimarySource.MINH_CHINH, "https://www.minhchinh.com/result")
        )))
        assertFalse(decision.eligible)
    }

    @Test fun modifiedRawEvidenceFailsSha256Check() {
        val decision = policy.evaluate(request(proofs = listOf(
            TrainingSourceEvidence(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn/result", "tampered".toByteArray()),
            evidence(PrimarySource.MINH_CHINH, "https://minhchinh.com/result")
        )))
        assertFalse(decision.eligible)
    }

    @Test fun observationBeforeDrawTimeFailsChronology() {
        val decision = policy.evaluate(request(observations = listOf(
            observation(PrimarySource.XSKT_COM_VN, retrievedAt = Instant.parse("2026-12-02T10:59:59Z")),
            observation(PrimarySource.MINH_CHINH)
        )))
        assertFalse(decision.eligible)
    }

    @Test fun observationAfterEvaluationTimeFailsChronology() {
        val decision = policy.evaluate(request(observations = listOf(
            observation(PrimarySource.XSKT_COM_VN, retrievedAt = Instant.parse("2026-12-02T12:00:01Z")),
            observation(PrimarySource.MINH_CHINH)
        )))
        assertFalse(decision.eligible)
    }

    @Test fun verificationMustBeTrue() {
        val decision = policy.evaluate(request(status = VerificationStatus.PENDING))
        assertFalse(decision.eligible)
    }

    @Test fun conflictingDuplicateObservationCannotBeHiddenByForgedTrueDecision() {
        val base = request()
        val forged = base.copy(
            observations = base.observations + observation(
                PrimarySource.XSKT_COM_VN,
                result = "1,2,3,4,5,7"
            )
        )

        val decision = policy.evaluate(forged)

        assertFalse(decision.eligible)
        assertTrue(decision.reason.contains("independently recomputed"))
    }

    @Test fun forgedAgreeingSourceSetMustMatchRecomputedQuorum() {
        val base = request()
        val observations = listOf(
            observation(PrimarySource.XSKT_COM_VN),
            observation(PrimarySource.MINH_NGOC_NET_VN)
        )
        val forged = base.copy(
            observations = observations,
            verification = base.verification.copy(
                agreeingSources = setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH)
            )
        )

        val decision = policy.evaluate(forged)

        assertFalse(decision.eligible)
        assertTrue(decision.reason.contains("independently recomputed"))
    }
    @Test fun historicalSourceCannotContributeToTrainingQuorum() {
        val base = request()
        val historical = PrimarySource.XOSO_XYZ
        val observations = listOf(
            observation(PrimarySource.XSKT_COM_VN),
            observation(historical)
        )
        val proofs = listOf(
            evidence(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn/result"),
            evidence(historical, "https://xoso.xyz/result")
        )
        val forgedVerification = base.verification.copy(
            agreeingSources = setOf(PrimarySource.XSKT_COM_VN, historical)
        )

        val decision = policy.evaluate(base.copy(
            verification = forgedVerification,
            observations = observations,
            evidence = proofs
        ))

        assertFalse(decision.eligible)
        assertTrue(decision.reason.contains("historical or inactive sources"))
    }

    @Test fun payloadProductMustMatchDrawIdentity() {
        val decision = policy.evaluate(request(payload = LotteryResultPayload.NumberDraw(
            "POWER_6_55", listOf("1", "2", "3", "4", "5", "6"), "7"
        )))
        assertFalse(decision.eligible)
    }

    @Test
    fun everyPossiblePairAmongFourApprovedSourcesPassesTrainingAdmissionWithItsOwnEvidence() {
        val sources = listOf(
            PrimarySource.XSKT_COM_VN,
            PrimarySource.MINH_CHINH,
            PrimarySource.MINH_NGOC_NET_VN,
            PrimarySource.VIETVUDANH_GITHUB
        )
        val pairs = listOf(
            listOf(sources[0], sources[1]),
            listOf(sources[0], sources[2]),
            listOf(sources[0], sources[3]),
            listOf(sources[1], sources[2]),
            listOf(sources[1], sources[3]),
            listOf(sources[2], sources[3])
        )
        val sourceUrls = mapOf(
            PrimarySource.XSKT_COM_VN to "https://xskt.com.vn/result",
            PrimarySource.MINH_CHINH to "https://www.minhchinh.com/result",
            PrimarySource.MINH_NGOC_NET_VN to "https://xosominhngoc.net.vn/result",
            PrimarySource.VIETVUDANH_GITHUB to
                "https://raw.githubusercontent.com/vietvudanh/vietlott-data/main/data/power645.jsonl"
        )

        pairs.forEach { pair ->
            val observations = pair.map { source -> observation(source) }
            val verification = TwoOfThreeVerifier().verify(identity, observations)
            val proofs = pair.map { source ->
                evidence(source, sourceUrls.getValue(source))
            }

            val decision = policy.evaluate(
                TrainingAdmissionRequest(
                    expectedIdentity = identity,
                    expectedNormalizedResult = "1,2,3,4,5,6",
                    payload = LotteryResultPayload.NumberDraw(
                        "MEGA_6_45", listOf("1", "2", "3", "4", "5", "6")
                    ),
                    verification = verification,
                    observations = observations,
                    evidence = proofs,
                    evaluatedAt = evaluatedAt
                )
            )

            assertTrue("$pair: ${decision.reason}", decision.eligible)
            assertEquals(pair.toSet(), decision.acceptedSources)
            assertTrue(decision.rejectedSources.isEmpty())
        }
    }

}
