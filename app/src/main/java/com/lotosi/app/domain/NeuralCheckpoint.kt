package com.lotosi.app.domain

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.Instant

/**
 * Opaque checkpoint bytes emitted by a trainer adapter. This contract stores
 * model state only; it does not define, inspect, or modify model weights.
 */
data class NeuralCheckpointCandidate(
    val payload: ByteArray,
    val epoch: Long,
    val trainingStep: Long,
    val createdAt: Instant
) {
    init {
        require(payload.isNotEmpty()) { "Neural checkpoint payload cannot be empty." }
        require(payload.size <= MAX_PAYLOAD_BYTES) { "Neural checkpoint payload exceeds the storage limit." }
        require(epoch >= 0L && trainingStep >= 0L)
    }

    companion object {
        const val MAX_PAYLOAD_BYTES = 64 * 1024 * 1024
    }
}

/** Immutable checkpoint with a content-and-lineage-derived identity. */
data class NeuralCheckpoint(
    val checkpointId: String,
    val runId: String,
    val productId: String,
    val datasetSnapshotId: String,
    val historyFingerprint: String,
    val modelVersion: String,
    val epoch: Long,
    val trainingStep: Long,
    val createdAt: Instant,
    val payloadSha256: String,
    val payload: ByteArray,
    val featureArtifactId: String? = null,
    val featureSchemaId: String? = null
) {
    init {
        require(runId.isNotBlank() && productId.isNotBlank() && modelVersion.isNotBlank())
        require(datasetSnapshotId.matches(SHA256_PATTERN))
        require(historyFingerprint.matches(SHA256_PATTERN))
        require(payloadSha256.matches(SHA256_PATTERN))
        require(checkpointId.matches(SHA256_PATTERN))
        require((featureArtifactId == null) == (featureSchemaId == null))
        require(featureArtifactId == null || featureArtifactId.matches(SHA256_PATTERN))
        require(featureSchemaId == null || featureSchemaId.matches(SHA256_PATTERN))
        require(epoch >= 0L && trainingStep >= 0L)
        require(payload.isNotEmpty() && payload.size <= NeuralCheckpointCandidate.MAX_PAYLOAD_BYTES)
        require(sha256(payload) == payloadSha256) { "Neural checkpoint payload digest is invalid." }
        require(sha256(identityBytes(
            runId, productId, datasetSnapshotId, historyFingerprint, modelVersion,
            epoch, trainingStep, createdAt, payloadSha256, payload.size,
            featureArtifactId, featureSchemaId
        ) + payload) == checkpointId) { "Neural checkpoint identity digest is invalid." }
    }

    companion object {
        private val SHA256_PATTERN = Regex("[a-f0-9]{64}")

        fun create(
            runId: String,
            productId: String,
            datasetSnapshotId: String,
            historyFingerprint: String,
            modelVersion: String,
            candidate: NeuralCheckpointCandidate,
            featureArtifactId: String? = null,
            featureSchemaId: String? = null
        ): NeuralCheckpoint {
            val payloadDigest = sha256(candidate.payload)
            val id = sha256(identityBytes(
                runId, productId, datasetSnapshotId, historyFingerprint, modelVersion,
                candidate.epoch, candidate.trainingStep, candidate.createdAt,
                payloadDigest, candidate.payload.size, featureArtifactId, featureSchemaId
            ) + candidate.payload)
            return NeuralCheckpoint(
                checkpointId = id,
                runId = runId,
                productId = productId,
                datasetSnapshotId = datasetSnapshotId,
                historyFingerprint = historyFingerprint,
                modelVersion = modelVersion,
                epoch = candidate.epoch,
                trainingStep = candidate.trainingStep,
                createdAt = candidate.createdAt,
                payloadSha256 = payloadDigest,
                payload = candidate.payload.copyOf(),
                featureArtifactId = featureArtifactId,
                featureSchemaId = featureSchemaId
            )
        }

        internal fun identityBytes(
            runId: String,
            productId: String,
            datasetSnapshotId: String,
            historyFingerprint: String,
            modelVersion: String,
            epoch: Long,
            trainingStep: Long,
            createdAt: Instant,
            payloadSha256: String,
            payloadSize: Int,
            featureArtifactId: String? = null,
            featureSchemaId: String? = null
        ): ByteArray = ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { out ->
                out.writeUTF(runId)
                out.writeUTF(productId)
                out.writeUTF(datasetSnapshotId)
                out.writeUTF(historyFingerprint)
                out.writeUTF(modelVersion)
                out.writeLong(epoch)
                out.writeLong(trainingStep)
                out.writeLong(createdAt.epochSecond)
                out.writeInt(createdAt.nano)
                out.writeUTF(payloadSha256)
                out.writeInt(payloadSize)
                if (featureArtifactId != null && featureSchemaId != null) {
                    out.writeInt(0x46544C31) // Feature-lineage identity marker v1.
                    out.writeUTF(featureArtifactId)
                    out.writeUTF(featureSchemaId)
                }
            }
        }.toByteArray()

        internal fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
    }
}

sealed interface NeuralCheckpointWriteResult {
    data object INSERTED : NeuralCheckpointWriteResult
    data object ALREADY_IDENTICAL : NeuralCheckpointWriteResult
    data class REJECTED(val reason: String) : NeuralCheckpointWriteResult
}

sealed interface NeuralCheckpointReadResult {
    data class Valid(val checkpoint: NeuralCheckpoint) : NeuralCheckpointReadResult
    data class Invalid(val storageKey: String, val reason: String) : NeuralCheckpointReadResult
}

interface NeuralCheckpointStore {
    fun append(checkpoint: NeuralCheckpoint): NeuralCheckpointWriteResult
    fun read(checkpointId: String): NeuralCheckpoint?
    /** Includes corrupt entries so the P9 audit can surface rather than omit them. */
    fun readAll(): List<NeuralCheckpointReadResult>
}
