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
    val modelVersion: String,
    val featureArtifactId: String,
    val featureSchemaId: String,
    val featureCatalogId: String
) {
    init {
        require(runId.isNotBlank())
        require(productId.isNotBlank())
        require(datasetSnapshotId.isNotBlank())
        require(modelVersion.isNotBlank())
        require(featureArtifactId.matches(Regex("[a-f0-9]{64}")))
        require(featureSchemaId.matches(Regex("[a-f0-9]{64}")))
        require(featureCatalogId.matches(Regex("[a-f0-9]{64}")))
    }
}

/**
 * Trainer output is opaque. The pipeline persists the checkpoint bytes and binds
 * them to the exact run, product, snapshot, history fingerprint and model version.
 */
data class NeuralTrainingExecutionResult(
    val runId: String,
    val completed: Boolean,
    val detail: String,
    val checkpointCandidate: NeuralCheckpointCandidate? = null
)

interface NeuralTrainingExecutor {
    /** Adapter receives the validated, snapshot-bound feature dataset; training behavior remains external. */
    fun execute(
        command: NeuralTrainingCommand,
        featureDataset: FeatureDataset
    ): NeuralTrainingExecutionResult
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
 * admission are checked before the trainer is invoked. A durable checkpoint,
 * when emitted, is verified before a receipt can refer to it.
 */
class AdmittedNeuralTrainingPipeline(
    private val admission: EvaluateStoredTrainingAdmissionUseCase,
    private val snapshotStore: DatasetSnapshotStore,
    private val checkpointStore: NeuralCheckpointStore,
    private val receiptStore: TrainingReceiptStore,
    private val executor: NeuralTrainingExecutor,
    private val featureDatasetReader: ReadValidatedFeatureDatasetUseCase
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
        val expectedTrainingScope = DatasetSnapshotScope.trainingScope(
            command.productId, admissionRequest.expectedIdentity.drawSlot
        ) ?: return blocked("Training blocked: admitted draw slot is not configured for this product.")
        if (snapshot.drawSlot != expectedTrainingScope) {
            return blocked(
                if (command.productId == "LOTTO_5_35") {
                    "Training blocked: LOTTO_5_35 requires the single ALL_SESSIONS snapshot shared by DAY_13 and NIGHT_21."
                } else {
                    "Training blocked: dataset snapshot scope does not match the admitted product training stream."
                }
            )
        }
        val admittedDraw = snapshot.draws.singleOrNull {
            it.identity.identifiesSameScheduledDraw(admissionRequest.expectedIdentity)
        } ?: return blocked(
            "Training blocked: dataset snapshot does not contain the exact admitted draw identity (official mã kỳ/date/slot)."
        )
        val expectedEvidenceReferences = admissionRequest.evidenceRecordIds.mapKeys { it.key.name }
        if (admittedDraw.payload != admissionRequest.payload ||
            admittedDraw.evidenceRecordIdsBySource != expectedEvidenceReferences
        ) {
            return blocked(
                "Training blocked: snapshot payload or immutable evidence references do not match the admitted draw."
            )
        }
        val historyWindow = TrainingHistoryWindowPolicy.evaluate(snapshot)
        if (!historyWindow.eligible) return blocked(historyWindow.reason)

        val decision = admission.execute(admissionRequest)
        if (!decision.eligible) return NeuralTrainingPipelineResult.Blocked(decision)

        val featureRead = featureDatasetReader.execute(
            ReadValidatedFeatureDatasetRequest(
                artifactId = command.featureArtifactId,
                expectedProductId = command.productId,
                expectedSchemaId = command.featureSchemaId,
                expectedCatalogId = command.featureCatalogId
            )
        )
        if (featureRead !is ReadValidatedFeatureDatasetResult.VALID) {
            val reason = (featureRead as? ReadValidatedFeatureDatasetResult.REJECTED)?.reason
                ?: "Feature dataset validation failed."
            return blocked("Training blocked: $reason")
        }
        val featureArtifact = featureRead.artifact
        val featureDataset = featureRead.dataset
        if (featureArtifact.sourceSnapshotId != snapshot.snapshotId ||
            featureArtifact.sourceHistoryFingerprint != snapshot.historyFingerprint ||
            featureArtifact.semanticCatalogId != command.featureCatalogId ||
            featureDataset.semanticCatalogId != command.featureCatalogId ||
            featureArtifact.drawSlot != expectedTrainingScope ||
            featureDataset.schema.drawSlot != expectedTrainingScope ||
            featureDataset.sourceSnapshotId != snapshot.snapshotId ||
            featureDataset.sourceHistoryFingerprint != snapshot.historyFingerprint
        ) {
            return blocked("Training blocked: feature artifact lineage does not match the admitted dataset snapshot.")
        }
        if (featureDataset.samples.count {
                it.targetIdentity.identifiesSameScheduledDraw(admissionRequest.expectedIdentity)
            } != 1
        ) {
            return blocked("Training blocked: feature dataset does not contain the exact admitted draw target.")
        }

        val startedAt = Instant.now()
        val execution = try {
            executor.execute(command, featureDataset)
        } catch (error: Exception) {
            return NeuralTrainingPipelineResult.ReceiptRejected(
                "Trainer threw before producing an execution result; no receipt was written: " +
                    (error.message ?: error.javaClass.simpleName)
            )
        }
        if (execution.runId != command.runId) {
            return NeuralTrainingPipelineResult.ReceiptRejected(
                "Training executor returned a result for a different run ID; no checkpoint or receipt was written."
            )
        }
        val completedAt = Instant.now()
        val candidate = execution.checkpointCandidate
        if (execution.completed && candidate == null) {
            return NeuralTrainingPipelineResult.ReceiptRejected(
                "Trainer reported success without a checkpoint payload; success receipt was blocked."
            )
        }
        if (candidate != null && (candidate.createdAt.isBefore(startedAt) ||
                candidate.createdAt.isAfter(completedAt))) {
            return NeuralTrainingPipelineResult.ReceiptRejected(
                "Checkpoint timestamp falls outside the training run; receipt was blocked."
            )
        }

        val checkpoint = candidate?.let {
            runCatching {
                NeuralCheckpoint.create(
                    runId = command.runId,
                    productId = command.productId,
                    datasetSnapshotId = snapshot.snapshotId,
                    historyFingerprint = snapshot.historyFingerprint,
                    modelVersion = command.modelVersion,
                    candidate = it,
                    featureArtifactId = command.featureArtifactId,
                    featureSchemaId = command.featureSchemaId
                )
            }.getOrElse { error ->
                return NeuralTrainingPipelineResult.ReceiptRejected(
                    "Checkpoint metadata or payload validation failed: " +
                        (error.message ?: error.javaClass.simpleName)
                )
            }
        }
        if (checkpoint != null) {
            val checkpointWrite = checkpointStore.append(checkpoint)
            if (checkpointWrite !in listOf(
                    NeuralCheckpointWriteResult.INSERTED,
                    NeuralCheckpointWriteResult.ALREADY_IDENTICAL
                )
            ) {
                val reason = (checkpointWrite as? NeuralCheckpointWriteResult.REJECTED)?.reason
                    ?: "Unknown checkpoint persistence result."
                return NeuralTrainingPipelineResult.ReceiptRejected(
                    "Checkpoint persistence failed; no receipt was written: $reason"
                )
            }
            val persisted = checkpointStore.read(checkpoint.checkpointId)
            if (persisted == null ||
                persisted.checkpointId != checkpoint.checkpointId ||
                persisted.runId != command.runId ||
                persisted.datasetSnapshotId != snapshot.snapshotId ||
                persisted.historyFingerprint != snapshot.historyFingerprint ||
                persisted.featureArtifactId != command.featureArtifactId ||
                persisted.featureSchemaId != command.featureSchemaId ||
                persisted.payloadSha256 != checkpoint.payloadSha256 ||
                !persisted.payload.contentEquals(checkpoint.payload)
            ) {
                return NeuralTrainingPipelineResult.ReceiptRejected(
                    "Checkpoint read-back lineage or payload verification failed; no receipt was written."
                )
            }
        }

        val receipt = TrainingReceipt(
            runId = command.runId,
            productId = command.productId,
            datasetSnapshotId = snapshot.snapshotId,
            historyFingerprint = snapshot.historyFingerprint,
            modelVersion = command.modelVersion,
            status = if (execution.completed) TrainingReceiptStatus.SUCCEEDED else TrainingReceiptStatus.FAILED,
            startedAt = startedAt,
            completedAt = completedAt,
            detail = execution.detail.take(16_384),
            checkpointId = checkpoint?.checkpointId,
            featureArtifactId = command.featureArtifactId,
            featureSchemaId = command.featureSchemaId,
            featureCatalogId = command.featureCatalogId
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
