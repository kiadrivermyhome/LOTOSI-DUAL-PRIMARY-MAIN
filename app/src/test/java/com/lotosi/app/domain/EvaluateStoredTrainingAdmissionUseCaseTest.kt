package com.lotosi.app.domain

import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.PrimarySource
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import java.time.Instant

class EvaluateStoredTrainingAdmissionUseCaseTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val identity = DrawIdentity(
        "MEGA_6_45", "mega-2026-12-02",
        Instant.parse("2026-12-02T11:00:00Z"), "EVENING"
    )
    private val evaluatedAt = Instant.parse("2026-12-02T12:00:00Z")
    private val payload = LotteryResultPayload.NumberDraw(
        "MEGA_6_45", listOf("1", "2", "3", "4", "5", "6")
    )
    private val raw = "stored sanitized source bytes".toByteArray()
    private val digest = MessageDigest.getInstance("SHA-256").digest(raw)
        .joinToString("") { "%02x".format(it) }

    private fun observation(source: PrimarySource) = SourceObservation(
        source, identity, "1,2,3,4,5,6",
        Instant.parse("2026-12-02T11:30:00.123456789Z"), "fixture-v1", digest
    )

    private fun setup(): Pair<FileImmutableEvidenceRepository, Map<PrimarySource, String>> {
        val store = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val ids = listOf(
            observation(PrimarySource.XSKT_COM_VN) to "https://xskt.com.vn/result",
            observation(PrimarySource.MINH_CHINH) to "https://minhchinh.com/result"
        ).associate { (observation, url) ->
            val id = store.append(StoredSourceEvidence(observation, url, raw))
            observation.source to id
        }
        return store to ids
    }

    private fun request(
        ids: Map<PrimarySource, String>,
        observations: List<SourceObservation> = listOf(
            observation(PrimarySource.XSKT_COM_VN),
            observation(PrimarySource.MINH_CHINH)
        )
    ) = StoredTrainingAdmissionRequest(
        expectedIdentity = identity,
        expectedNormalizedResult = "1,2,3,4,5,6",
        payload = payload,
        verification = VerificationDecision(
            VerificationStatus.TRUE, false,
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
            emptySet(), emptySet(), "quorum"
        ),
        observations = observations,
        evidenceRecordIds = ids,
        evaluatedAt = evaluatedAt
    )

    @Test fun validStoredEvidencePassesAdmission() {
        val (store, ids) = setup()
        val decision = EvaluateStoredTrainingAdmissionUseCase(store).execute(request(ids))
        assertTrue(decision.eligible)
        assertEquals(setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH), decision.acceptedSources)
    }

    @Test fun nanosecondObservationSurvivesStoreRoundTripAndPassesAdmission() {
        val (store, ids) = setup()
        val storedObservation = store.read(ids.getValue(PrimarySource.XSKT_COM_VN))!!.observation
        assertEquals(observation(PrimarySource.XSKT_COM_VN), storedObservation)
        assertEquals(123_456_789, storedObservation.retrievedAt.nano)
        val decision = EvaluateStoredTrainingAdmissionUseCase(store).execute(request(ids))
        assertTrue(decision.eligible)
    }

    @Test fun missingEvidenceRecordBlocksAdmission() {
        val (store, ids) = setup()
        val incomplete = ids.toMutableMap().apply { remove(PrimarySource.MINH_CHINH) }
        val decision = EvaluateStoredTrainingAdmissionUseCase(store).execute(request(incomplete))
        assertFalse(decision.eligible)
    }

    @Test fun storedObservationMustExactlyMatchVerifiedObservation() {
        val (store, ids) = setup()
        val altered = listOf(
            observation(PrimarySource.XSKT_COM_VN),
            observation(PrimarySource.MINH_CHINH).copy(parserVersion = "untrusted-v2")
        )
        val decision = EvaluateStoredTrainingAdmissionUseCase(store).execute(request(ids, altered))
        assertFalse(decision.eligible)
        assertEquals(setOf(PrimarySource.MINH_CHINH), decision.rejectedSources)
    }

    @Test fun evidenceIdsMustCoverExactlyAgreeingSources() {
        val (store, ids) = setup()
        val extra = ids + (PrimarySource.XOSO_XYZ to ids.getValue(PrimarySource.XSKT_COM_VN))
        val decision = EvaluateStoredTrainingAdmissionUseCase(store).execute(request(extra))
        assertFalse(decision.eligible)
    }
}
