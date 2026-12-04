package com.lotosi.app.domain

import java.time.Instant

enum class P9NeuralAuditStatus {
    VERIFIED_SUCCESS,
    VERIFIED_RESUMABLE_CHECKPOINT,
    FAILED_WITHOUT_CHECKPOINT,
    SUCCESS_WITHOUT_CHECKPOINT,
    CHECKPOINT_MISSING_OR_INVALID,
    CHECKPOINT_LINEAGE_MISMATCH,
    SNAPSHOT_MISSING_OR_INVALID,
    INVALID_RECEIPT_RECORD,
    INVALID_CHECKPOINT_RECORD,
    ORPHAN_CHECKPOINT
}

data class P9NeuralAuditEntry(
    val runId: String?,
    val receiptStorageKey: String?,
    val checkpointId: String?,
    val status: P9NeuralAuditStatus,
    val detail: String
)

data class P9NeuralTrainingAuditReport(
    val generatedAt: Instant,
    val receiptRecordsRead: Int,
    val checkpointRecordsRead: Int,
    val entries: List<P9NeuralAuditEntry>
) {
    val verifiedCheckpointCount: Int
        get() = entries.count {
            it.status == P9NeuralAuditStatus.VERIFIED_SUCCESS ||
                it.status == P9NeuralAuditStatus.VERIFIED_RESUMABLE_CHECKPOINT
        }

    val problemCount: Int
        get() = entries.count {
            it.status !in setOf(
                P9NeuralAuditStatus.VERIFIED_SUCCESS,
                P9NeuralAuditStatus.VERIFIED_RESUMABLE_CHECKPOINT,
                P9NeuralAuditStatus.FAILED_WITHOUT_CHECKPOINT
            )
        }

    val hasIntegrityProblems: Boolean
        get() = problemCount > 0
}

/**
 * P9 read-only reconciliation of every persisted training receipt and P7
 * checkpoint. It never creates, repairs, rewrites or deletes training state.
 */
class BuildP9NeuralTrainingAuditReportUseCase(
    private val receiptStore: TrainingReceiptStore,
    private val checkpointStore: NeuralCheckpointStore,
    private val snapshotStore: DatasetSnapshotStore
) {
    fun execute(generatedAt: Instant = Instant.now()): P9NeuralTrainingAuditReport {
        val receiptRecords = receiptStore.readAll()
        val checkpointRecords = checkpointStore.readAll()
        val validReceipts = receiptRecords.mapNotNull {
            (it as? TrainingReceiptReadResult.Valid)?.receipt
        }
        val validCheckpoints = checkpointRecords.mapNotNull {
            (it as? NeuralCheckpointReadResult.Valid)?.checkpoint
        }
        val checkpointsById = validCheckpoints.associateBy { it.checkpointId }
        val invalidCheckpointIds = checkpointRecords.mapNotNull {
            (it as? NeuralCheckpointReadResult.Invalid)?.storageKey
        }.toSet()
        val referencedCheckpointIds = validReceipts.mapNotNull { it.checkpointId }.toSet()
        val entries = mutableListOf<P9NeuralAuditEntry>()

        receiptRecords.filterIsInstance<TrainingReceiptReadResult.Invalid>().forEach { invalid ->
            entries += P9NeuralAuditEntry(
                runId = null,
                receiptStorageKey = invalid.storageKey,
                checkpointId = null,
                status = P9NeuralAuditStatus.INVALID_RECEIPT_RECORD,
                detail = invalid.reason
            )
        }
        checkpointRecords.filterIsInstance<NeuralCheckpointReadResult.Invalid>().forEach { invalid ->
            entries += P9NeuralAuditEntry(
                runId = null,
                receiptStorageKey = null,
                checkpointId = invalid.storageKey,
                status = P9NeuralAuditStatus.INVALID_CHECKPOINT_RECORD,
                detail = invalid.reason
            )
        }

        validReceipts.forEach { receipt ->
            val base = P9NeuralAuditEntry(
                runId = receipt.runId,
                receiptStorageKey = null,
                checkpointId = receipt.checkpointId,
                status = P9NeuralAuditStatus.CHECKPOINT_MISSING_OR_INVALID,
                detail = ""
            )
            val snapshot = snapshotStore.read(receipt.datasetSnapshotId)
            val snapshotProblem = snapshot == null ||
                snapshot.snapshotId != receipt.datasetSnapshotId ||
                snapshot.productId != receipt.productId ||
                snapshot.historyFingerprint != receipt.historyFingerprint ||
                DatasetSnapshotCodec.validate(snapshot) != null
            if (snapshotProblem) {
                entries += base.copy(
                    status = P9NeuralAuditStatus.SNAPSHOT_MISSING_OR_INVALID,
                    detail = "Receipt snapshot is missing, corrupt, or mismatched by product/fingerprint."
                )
                return@forEach
            }

            val checkpointId = receipt.checkpointId
            if (checkpointId == null) {
                val status = if (receipt.status == TrainingReceiptStatus.SUCCEEDED) {
                    P9NeuralAuditStatus.SUCCESS_WITHOUT_CHECKPOINT
                } else {
                    P9NeuralAuditStatus.FAILED_WITHOUT_CHECKPOINT
                }
                entries += base.copy(
                    status = status,
                    detail = if (status == P9NeuralAuditStatus.SUCCESS_WITHOUT_CHECKPOINT) {
                        "A successful receipt has no persisted P7 checkpoint reference."
                    } else {
                        "Failed/disabled training attempt has no checkpoint; no success is asserted."
                    }
                )
                return@forEach
            }

            if (checkpointId in invalidCheckpointIds) {
                entries += base.copy(
                    status = P9NeuralAuditStatus.CHECKPOINT_MISSING_OR_INVALID,
                    detail = "Referenced checkpoint exists on disk but failed integrity verification."
                )
                return@forEach
            }
            val checkpoint = checkpointsById[checkpointId]
            if (checkpoint == null) {
                entries += base.copy(
                    status = P9NeuralAuditStatus.CHECKPOINT_MISSING_OR_INVALID,
                    detail = "Receipt references a checkpoint that is not present in the immutable store."
                )
                return@forEach
            }

            val lineageMatches =
                checkpoint.checkpointId == checkpointId &&
                    checkpoint.runId == receipt.runId &&
                    checkpoint.productId == receipt.productId &&
                    checkpoint.datasetSnapshotId == receipt.datasetSnapshotId &&
                    checkpoint.historyFingerprint == receipt.historyFingerprint &&
                    checkpoint.modelVersion == receipt.modelVersion &&
                    !checkpoint.createdAt.isBefore(receipt.startedAt) &&
                    !checkpoint.createdAt.isAfter(receipt.completedAt)
            if (!lineageMatches) {
                entries += base.copy(
                    status = P9NeuralAuditStatus.CHECKPOINT_LINEAGE_MISMATCH,
                    detail = "Checkpoint run/product/snapshot/fingerprint/model/time does not match its receipt."
                )
                return@forEach
            }

            entries += base.copy(
                status = if (receipt.status == TrainingReceiptStatus.SUCCEEDED) {
                    P9NeuralAuditStatus.VERIFIED_SUCCESS
                } else {
                    P9NeuralAuditStatus.VERIFIED_RESUMABLE_CHECKPOINT
                },
                detail = "Receipt, checkpoint payload digest, run identity and immutable dataset snapshot verified."
            )
        }

        validCheckpoints.filter { it.checkpointId !in referencedCheckpointIds }.forEach { checkpoint ->
            entries += P9NeuralAuditEntry(
                runId = checkpoint.runId,
                receiptStorageKey = null,
                checkpointId = checkpoint.checkpointId,
                status = P9NeuralAuditStatus.ORPHAN_CHECKPOINT,
                detail = "Checkpoint has no valid immutable training receipt reference."
            )
        }

        return P9NeuralTrainingAuditReport(
            generatedAt = generatedAt,
            receiptRecordsRead = receiptRecords.size,
            checkpointRecordsRead = checkpointRecords.size,
            entries = entries.sortedWith(
                compareBy<P9NeuralAuditEntry> { it.runId ?: "" }
                    .thenBy { it.checkpointId ?: "" }
                    .thenBy { it.status.name }
            )
        )
    }
}
