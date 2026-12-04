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
    val detail: String
) {
    init {
        require(runId.isNotBlank() && productId.isNotBlank())
        require(datasetSnapshotId.matches(Regex("[a-f0-9]{64}")))
        require(historyFingerprint.matches(Regex("[a-f0-9]{64}")))
        require(modelVersion.isNotBlank())
        require(!completedAt.isBefore(startedAt))
        require(detail.length <= 16_384)
    }
}

sealed interface TrainingReceiptWriteResult {
    data object INSERTED : TrainingReceiptWriteResult
    data object ALREADY_IDENTICAL : TrainingReceiptWriteResult
    data class REJECTED(val reason: String) : TrainingReceiptWriteResult
}

interface TrainingReceiptStore {
    fun append(receipt: TrainingReceipt): TrainingReceiptWriteResult
    fun read(runId: String): TrainingReceipt?
}
