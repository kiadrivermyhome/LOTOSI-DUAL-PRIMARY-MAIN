package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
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
        val agreeing = request.verification.agreeingSources
        if (request.evidenceRecordIds.keys != agreeing) {
            return blocked("Training blocked: evidence record IDs must cover exactly the agreeing sources.")
        }

        val storedEvidence = mutableListOf<TrainingSourceEvidence>()
        for (source in agreeing) {
            val recordId = request.evidenceRecordIds[source]
                ?: return blocked("Training blocked: immutable evidence record ID is missing.", setOf(source))
            val record = evidenceStore.read(recordId)
                ?: return blocked("Training blocked: immutable evidence is missing or failed integrity verification.", setOf(source))
            val matchingObservations = request.observations.filter {
                it.source == source && it.identity == request.expectedIdentity
            }
            if (matchingObservations.size != 1 || record.observation != matchingObservations.single()) {
                return blocked("Training blocked: stored evidence metadata does not exactly match the verified observation.", setOf(source))
            }
            storedEvidence += TrainingSourceEvidence(source, record.sourceUrl, record.rawEvidence)
        }

        return policy.evaluate(
            TrainingAdmissionRequest(
                expectedIdentity = request.expectedIdentity,
                expectedNormalizedResult = request.expectedNormalizedResult,
                payload = request.payload,
                verification = request.verification,
                observations = request.observations,
                evidence = storedEvidence,
                evaluatedAt = request.evaluatedAt
            )
        )
    }

    private fun blocked(reason: String, rejected: Set<PrimarySource> = emptySet()) =
        TrainingAdmissionDecision(false, emptySet(), rejected, reason)
}
