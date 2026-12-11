package com.lotosi.app.domain

import java.time.Instant

enum class TrainingReceiptStatus { SUCCEEDED, FAILED }

data class TrainingReceipt(
    val runId: String,
    val productId: String,
    val datasetSnapshotId: String,
    val historyFingerprint: String,
    val modelVersion: String,
    val status: TrainingReceiptStatus,
    val startedAt: Instant,
    val completedAt: Instant,
    val detail: String,
    val checkpointId: String? = null,
    val featureArtifactId: String? = null,
    val featureSchemaId: String? = null,
    val featureCatalogId: String? = null
) {
    init {
        require(runId.isNotBlank() && productId.isNotBlank())
        require(datasetSnapshotId.matches(Regex("[a-f0-9]{64}")))
        require(historyFingerprint.matches(Regex("[a-f0-9]{64}")))
        require(modelVersion.isNotBlank())
        require(!completedAt.isBefore(startedAt))
        require(detail.length <= 16_384)
        require(checkpointId == null || checkpointId.matches(Regex("[a-f0-9]{64}")))
        require((featureArtifactId == null) == (featureSchemaId == null))
        require(featureArtifactId == null || featureArtifactId.matches(Regex("[a-f0-9]{64}")))
        require(featureSchemaId == null || featureSchemaId.matches(Regex("[a-f0-9]{64}")))
        require(featureCatalogId == null || featureCatalogId.matches(Regex("[a-f0-9]{64}")))
        require(featureCatalogId == null || (featureArtifactId != null && featureSchemaId != null))
    }
}

sealed interface TrainingReceiptWriteResult {
    data object INSERTED : TrainingReceiptWriteResult
    data object ALREADY_IDENTICAL : TrainingReceiptWriteResult
    data class REJECTED(val reason: String) : TrainingReceiptWriteResult
}

sealed interface TrainingReceiptReadResult {
    data class Valid(val receipt: TrainingReceipt) : TrainingReceiptReadResult
    data class Invalid(val storageKey: String, val reason: String) : TrainingReceiptReadResult
}

interface TrainingReceiptStore {
    fun append(receipt: TrainingReceipt): TrainingReceiptWriteResult
    fun read(runId: String): TrainingReceipt?
    /** Includes corrupt on-disk entries so audit reports cannot silently omit them. */
    fun readAll(): List<TrainingReceiptReadResult>
}
