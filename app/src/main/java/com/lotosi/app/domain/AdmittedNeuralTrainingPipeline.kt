package com.lotosi.app.domain

/**
 * Stable identity and input references for one neural-training attempt.
 * This layer deliberately does not define or modify model algorithms/weights.
 */
data class NeuralTrainingCommand(
    val runId: String,
    val productId: String,
    val datasetSnapshotId: String,
    val modelVersion: String
) {
    init {
        require(runId.isNotBlank())
        require(productId.isNotBlank())
        require(datasetSnapshotId.isNotBlank())
        require(modelVersion.isNotBlank())
    }
}

data class NeuralTrainingExecutionResult(
    val runId: String,
    val completed: Boolean,
    val detail: String
)

interface NeuralTrainingExecutor {
    /** Adapter to the existing model trainer; implementation owns training behavior. */
    fun execute(command: NeuralTrainingCommand): NeuralTrainingExecutionResult
}

sealed class NeuralTrainingPipelineResult {
    data class Blocked(val admission: TrainingAdmissionDecision) : NeuralTrainingPipelineResult()
    data class Executed(val result: NeuralTrainingExecutionResult) : NeuralTrainingPipelineResult()
}

/**
 * Mandatory pipeline boundary: immutable-evidence admission is evaluated
 * immediately before delegating to the existing trainer. No trainer call is
 * made for rejected or mismatched requests.
 */
class AdmittedNeuralTrainingPipeline(
    private val admission: EvaluateStoredTrainingAdmissionUseCase,
    private val executor: NeuralTrainingExecutor
) {
    fun run(
        command: NeuralTrainingCommand,
        admissionRequest: StoredTrainingAdmissionRequest
    ): NeuralTrainingPipelineResult {
        if (command.productId != admissionRequest.expectedIdentity.productId) {
            return NeuralTrainingPipelineResult.Blocked(
                TrainingAdmissionDecision(
                    eligible = false,
                    acceptedSources = emptySet(),
                    rejectedSources = emptySet(),
                    reason = "Training blocked: command product does not match admitted draw product."
                )
            )
        }

        val decision = admission.execute(admissionRequest)
        if (!decision.eligible) return NeuralTrainingPipelineResult.Blocked(decision)

        val execution = executor.execute(command)
        require(execution.runId == command.runId) {
            "Training executor returned a result for a different run ID."
        }
        return NeuralTrainingPipelineResult.Executed(execution)
    }
}
