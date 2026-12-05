package com.lotosi.app.data

import com.lotosi.app.domain.NeuralCheckpoint
import com.lotosi.app.domain.NeuralCheckpointStore
import com.lotosi.app.domain.NeuralCheckpointReadResult
import com.lotosi.app.domain.NeuralCheckpointWriteResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant

/**
 * Content-addressed, append-only P7 checkpoint storage.
 * The exact opaque payload is hashed, fsynced, atomically installed, then read back.
 */
class FileNeuralCheckpointRepository(private val directory: File) : NeuralCheckpointStore {
    override fun append(checkpoint: NeuralCheckpoint): NeuralCheckpointWriteResult {
        val encoded = runCatching { encode(checkpoint) }.getOrElse {
            return NeuralCheckpointWriteResult.REJECTED(it.message ?: "Checkpoint encoding failed.")
        }
        if (!directory.exists() && !directory.mkdirs()) {
            return NeuralCheckpointWriteResult.REJECTED("Cannot create neural checkpoint directory.")
        }
        val destination = fileFor(checkpoint.checkpointId)
        if (destination.exists()) {
            val existing = read(checkpoint.checkpointId)
                ?: return NeuralCheckpointWriteResult.REJECTED("Existing checkpoint is corrupt; refusing overwrite.")
            return if (sameCheckpoint(existing, checkpoint)) NeuralCheckpointWriteResult.ALREADY_IDENTICAL
            else NeuralCheckpointWriteResult.REJECTED("Checkpoint identity already contains different immutable data.")
        }
        val temporary = File(directory, ".${checkpoint.checkpointId}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(encoded)
                stream.flush()
                stream.fd.sync()
            }
            try {
                Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                val existing = read(checkpoint.checkpointId)
                return if (existing != null && sameCheckpoint(existing, checkpoint)) {
                    NeuralCheckpointWriteResult.ALREADY_IDENTICAL
                } else {
                    NeuralCheckpointWriteResult.REJECTED("Concurrent checkpoint identity conflict.")
                }
            }
            val persisted = read(checkpoint.checkpointId)
                ?: return NeuralCheckpointWriteResult.REJECTED("Checkpoint failed read-back integrity verification.")
            return if (sameCheckpoint(persisted, checkpoint)) NeuralCheckpointWriteResult.INSERTED
            else NeuralCheckpointWriteResult.REJECTED("Persisted checkpoint differs from the requested payload.")
        } catch (error: Exception) {
            return NeuralCheckpointWriteResult.REJECTED(error.message ?: "Checkpoint persistence failed.")
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    override fun read(checkpointId: String): NeuralCheckpoint? {
        if (!checkpointId.matches(SHA256_PATTERN)) return null
        val file = fileFor(checkpointId)
        if (!file.isFile || file.length() !in MIN_FILE_BYTES.toLong()..MAX_FILE_BYTES.toLong()) return null
        return runCatching {
            val bytes = file.readBytes()
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                require(input.readInt() == MAGIC) { "Checkpoint magic is invalid." }
                val version = input.readInt()
                require(version in VERSION_LEGACY..VERSION_WITH_FEATURE_LINEAGE) {
                    "Checkpoint format version is unsupported."
                }
                val storedId = input.readUTF()
                require(storedId == checkpointId) { "Checkpoint filename and embedded ID differ." }
                val runId = input.readUTF()
                val productId = input.readUTF()
                val snapshotId = input.readUTF()
                val fingerprint = input.readUTF()
                val modelVersion = input.readUTF()
                val epoch = input.readLong()
                val trainingStep = input.readLong()
                val createdAt = Instant.ofEpochSecond(input.readLong(), input.readInt().toLong())
                val payloadSha256 = input.readUTF()
                val payloadSize = input.readInt()
                require(payloadSize in 1..MAX_PAYLOAD_BYTES) { "Checkpoint payload size is invalid." }
                val payload = ByteArray(payloadSize)
                input.readFully(payload)
                val hasFeatureLineage = version >= VERSION_WITH_FEATURE_LINEAGE && input.readBoolean()
                val featureArtifactId = if (hasFeatureLineage) input.readUTF() else null
                val featureSchemaId = if (hasFeatureLineage) input.readUTF() else null
                require(input.read() == -1) { "Trailing bytes in checkpoint." }
                val checkpoint = NeuralCheckpoint(
                    checkpointId = storedId,
                    runId = runId,
                    productId = productId,
                    datasetSnapshotId = snapshotId,
                    historyFingerprint = fingerprint,
                    modelVersion = modelVersion,
                    epoch = epoch,
                    trainingStep = trainingStep,
                    createdAt = createdAt,
                    payloadSha256 = payloadSha256,
                    payload = payload,
                    featureArtifactId = featureArtifactId,
                    featureSchemaId = featureSchemaId
                )
                require(encode(checkpoint).contentEquals(bytes)) { "Checkpoint encoding is not canonical." }
                checkpoint
            }
        }.getOrNull()
    }

    override fun readAll(): List<NeuralCheckpointReadResult> {
        if (!directory.isDirectory) return emptyList()
        return directory.listFiles { file -> file.isFile && file.name.endsWith(CHECKPOINT_SUFFIX) }
            .orEmpty()
            .sortedBy { it.name }
            .map { file ->
                val id = file.name.removeSuffix(CHECKPOINT_SUFFIX)
                val checkpoint = read(id)
                if (checkpoint != null) {
                    NeuralCheckpointReadResult.Valid(checkpoint)
                } else {
                    NeuralCheckpointReadResult.Invalid(
                        id,
                        "Checkpoint is corrupt, oversized, unsupported, or failed content-address verification."
                    )
                }
            }
    }

    private fun encode(value: NeuralCheckpoint): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { out ->
                out.writeInt(MAGIC)
                val version = if (value.featureArtifactId != null) {
                    VERSION_WITH_FEATURE_LINEAGE
                } else {
                    VERSION_LEGACY
                }
                out.writeInt(version)
                out.writeUTF(value.checkpointId)
                out.writeUTF(value.runId)
                out.writeUTF(value.productId)
                out.writeUTF(value.datasetSnapshotId)
                out.writeUTF(value.historyFingerprint)
                out.writeUTF(value.modelVersion)
                out.writeLong(value.epoch)
                out.writeLong(value.trainingStep)
                out.writeLong(value.createdAt.epochSecond)
                out.writeInt(value.createdAt.nano)
                out.writeUTF(value.payloadSha256)
                out.writeInt(value.payload.size)
                out.write(value.payload)
                if (version >= VERSION_WITH_FEATURE_LINEAGE) {
                    out.writeBoolean(value.featureArtifactId != null)
                    if (value.featureArtifactId != null && value.featureSchemaId != null) {
                        out.writeUTF(value.featureArtifactId)
                        out.writeUTF(value.featureSchemaId)
                    }
                }
            }
        }.toByteArray()

    private fun fileFor(id: String) = File(directory, "$id$CHECKPOINT_SUFFIX")

    private fun sameCheckpoint(a: NeuralCheckpoint, b: NeuralCheckpoint): Boolean =
        a.checkpointId == b.checkpointId &&
            a.runId == b.runId &&
            a.productId == b.productId &&
            a.datasetSnapshotId == b.datasetSnapshotId &&
            a.historyFingerprint == b.historyFingerprint &&
            a.modelVersion == b.modelVersion &&
            a.featureArtifactId == b.featureArtifactId &&
            a.featureSchemaId == b.featureSchemaId &&
            a.epoch == b.epoch &&
            a.trainingStep == b.trainingStep &&
            a.createdAt == b.createdAt &&
            a.payloadSha256 == b.payloadSha256 &&
            a.payload.contentEquals(b.payload)

    private companion object {
        const val MAGIC = 0x4C544350
        const val VERSION_LEGACY = 1
        const val VERSION_WITH_FEATURE_LINEAGE = 2
        const val MAX_PAYLOAD_BYTES = 64 * 1024 * 1024
        const val MAX_FILE_BYTES = MAX_PAYLOAD_BYTES + 16 * 1024L
        const val MIN_FILE_BYTES = 100
        const val CHECKPOINT_SUFFIX = ".checkpoint"
        val SHA256_PATTERN = Regex("[a-f0-9]{64}")
    }
}
