package com.lotosi.app.domain

import java.time.Instant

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
    data class Executed(
        val result: NeuralTrainingExecutionResult,
        val receipt: TrainingReceipt
    ) : NeuralTrainingPipelineResult()
    data class ReceiptRejected(val reason: String) : NeuralTrainingPipelineResult()
}

/**
 * Mandatory fail-closed boundary. Snapshot identity/integrity and source
 * admission are checked before the trainer is invoked. A durable immutable
 * receipt links the run to its exact snapshot and history fingerprint.
 */
class AdmittedNeuralTrainingPipeline(
    private val admission: EvaluateStoredTrainingAdmissionUseCase,
    private val snapshotStore: DatasetSnapshotStore,
    private val receiptStore: TrainingReceiptStore,
    private val executor: NeuralTrainingExecutor
) {
    fun run(
        command: NeuralTrainingCommand,
        admissionRequest: StoredTrainingAdmissionRequest
    ): NeuralTrainingPipelineResult {
        fun blocked(reason: String) = NeuralTrainingPipelineResult.Blocked(
            TrainingAdmissionDecision(false, emptySet(), emptySet(), reason)
        )

        if (command.productId != admissionRequest.expectedIdentity.productId) {
            return blocked("Training blocked: command product does not match admitted draw product.")
        }
        if (receiptStore.read(command.runId) != null) {
            return blocked("Training blocked: run ID already has an immutable receipt.")
        }
        val snapshot = snapshotStore.read(command.datasetSnapshotId)
            ?: return blocked("Training blocked: referenced dataset snapshot is missing or corrupt.")
        if (snapshot.snapshotId != command.datasetSnapshotId ||
            snapshot.productId != command.productId ||
            DatasetSnapshotCodec.validate(snapshot) != null
        ) {
            return blocked("Training blocked: dataset snapshot identity or integrity check failed.")
        }

        val decision = admission.execute(admissionRequest)
        if (!decision.eligible) return NeuralTrainingPipelineResult.Blocked(decision)

        val startedAt = Instant.now()
        val execution = try {
            executor.execute(command)
        } catch (error: Exception) {
            return NeuralTrainingPipelineResult.ReceiptRejected(
                "Trainer threw before producing an execution result; no success receipt was written: " +
                    (error.message ?: error.javaClass.simpleName)
            )
        }
        require(execution.runId == command.runId) {
            "Training executor returned a result for a different run ID."
        }
        val completedAt = Instant.now()
        val receipt = TrainingReceipt(
            runId = command.runId,
            productId = command.productId,
            datasetSnapshotId = snapshot.snapshotId,
            historyFingerprint = snapshot.historyFingerprint,
            modelVersion = command.modelVersion,
            status = if (execution.completed) TrainingReceiptStatus.SUCCEEDED else TrainingReceiptStatus.FAILED,
            startedAt = startedAt,
            completedAt = completedAt,
            detail = execution.detail.take(16_384)
        )
        return when (val saved = receiptStore.append(receipt)) {
            TrainingReceiptWriteResult.INSERTED,
            TrainingReceiptWriteResult.ALREADY_IDENTICAL ->
                NeuralTrainingPipelineResult.Executed(execution, receipt)
            is TrainingReceiptWriteResult.REJECTED ->
                NeuralTrainingPipelineResult.ReceiptRejected(
                    "Training execution returned, but immutable receipt persistence failed: ${saved.reason}"
                )
        }
    }
}
