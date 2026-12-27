package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import com.lotosi.app.domain.DrawIdSequenceAuditor
import java.time.Instant

data class StoredTrainingAdmissionRequest(
    val expectedIdentity: DrawIdentity,
    val expectedNormalizedResult: String,
    val payload: LotteryResultPayload,
    val verification: VerificationDecision,
    val observations: List<SourceObservation>,
    /** Content-addressed evidence record ID for each agreeing source. */
    val evidenceRecordIds: Map<PrimarySource, String>,
    val evaluatedAt: Instant
)

/**
 * Production-facing admission entry point. Evidence bytes are loaded from the
 * immutable store and their complete observation metadata must match the
 * independently supplied verification observations before policy evaluation.
 */
class EvaluateStoredTrainingAdmissionUseCase(
    private val evidenceStore: SourceEvidenceStore,
    private val policy: TrainingAdmissionPolicy = TrainingAdmissionPolicy()
) {
    fun execute(request: StoredTrainingAdmissionRequest): TrainingAdmissionDecision {
        val targetDrawCode = DrawIdSequenceAuditor.parseDrawIdInput(request.expectedIdentity.drawId)
            ?: return blocked("Training blocked: target must be an official positive mã kỳ in #xxxxx form.")
        val canonicalTarget = request.expectedIdentity.copy(drawId = targetDrawCode)
        val canonicalObservations = request.observations.map { observation ->
            val drawCode = DrawIdSequenceAuditor.parseDrawIdInput(observation.identity.drawId)
                ?: return blocked(
                    "Training blocked: a source supplied an invalid official mã kỳ.",
                    setOf(observation.source)
                )
            observation.copy(
                identity = observation.identity.copy(drawId = drawCode)
            )
        }
        val canonicalRequest = request.copy(
            expectedIdentity = canonicalTarget,
            observations = canonicalObservations
        )
        val agreeing = canonicalRequest.verification.agreeingSources
        if (canonicalRequest.evidenceRecordIds.keys != agreeing) {
            return blocked("Training blocked: evidence record IDs must cover exactly the agreeing sources.")
        }

        val storedEvidence = mutableListOf<TrainingSourceEvidence>()
        for (source in agreeing) {
            val recordId = canonicalRequest.evidenceRecordIds[source]
                ?: return blocked("Training blocked: immutable evidence record ID is missing.", setOf(source))
            val record = evidenceStore.read(recordId)
                ?: return blocked("Training blocked: immutable evidence is missing or failed integrity verification.", setOf(source))
            val matchingObservations = canonicalObservations.filter {
                it.source == source && it.identity.identifiesSameScheduledDraw(canonicalTarget)
            }
            val storedObservation = record.observation
            val matchesVerifiedObservation = matchingObservations.singleOrNull()?.let { verified ->
                storedObservation.source == verified.source &&
                    storedObservation.identity.identifiesSameScheduledDraw(verified.identity) &&
                    storedObservation.normalizedResult == verified.normalizedResult &&
                    storedObservation.retrievedAt == verified.retrievedAt &&
                    storedObservation.parserVersion == verified.parserVersion &&
                    storedObservation.sha256.equals(verified.sha256, ignoreCase = true)
            } == true
            if (!matchesVerifiedObservation) {
                return blocked(
                    "Training blocked: stored evidence metadata does not match the verified official mã kỳ observation.",
                    setOf(source)
                )
            }
            storedEvidence += TrainingSourceEvidence(source, record.sourceUrl, record.rawEvidence)
        }

        return policy.evaluate(
            TrainingAdmissionRequest(
                expectedIdentity = canonicalTarget,
                expectedNormalizedResult = canonicalRequest.expectedNormalizedResult,
                payload = canonicalRequest.payload,
                verification = canonicalRequest.verification,
                observations = canonicalObservations,
                evidence = storedEvidence,
                evaluatedAt = canonicalRequest.evaluatedAt
            )
        )
    }

    private fun blocked(reason: String, rejected: Set<PrimarySource> = emptySet()) =
        TrainingAdmissionDecision(false, emptySet(), rejected, reason)
}
