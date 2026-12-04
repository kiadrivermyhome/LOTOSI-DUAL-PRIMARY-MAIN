package com.lotosi.app.domain

/**
 * The only production entry point for admitting a draw into a logical pool.
 * It reuses the immutable-evidence admission gate; a caller-supplied TRUE flag
 * alone is never sufficient.
 */
sealed interface PoolRecordCreationResult {
    data class Accepted(val record: VerifiedPoolRecord) : PoolRecordCreationResult
    data class Rejected(val admission: TrainingAdmissionDecision) : PoolRecordCreationResult
}

fun interface VerifiedPoolRecordCreator {
    fun execute(request: StoredTrainingAdmissionRequest): PoolRecordCreationResult
}

class CreateVerifiedPoolRecordUseCase(
    private val evaluateAdmission: EvaluateStoredTrainingAdmissionUseCase
) : VerifiedPoolRecordCreator {
    override fun execute(request: StoredTrainingAdmissionRequest): PoolRecordCreationResult {
        val admission = evaluateAdmission.execute(request)
        if (!admission.eligible) return PoolRecordCreationResult.Rejected(admission)

        return PoolRecordCreationResult.Accepted(
            VerifiedPoolRecord.createAfterAdmission(
                identity = request.expectedIdentity,
                payload = request.payload,
                verification = request.verification,
                evidenceRecordIds = request.evidenceRecordIds,
                acceptedSources = admission.acceptedSources
            )
        )
    }
}
