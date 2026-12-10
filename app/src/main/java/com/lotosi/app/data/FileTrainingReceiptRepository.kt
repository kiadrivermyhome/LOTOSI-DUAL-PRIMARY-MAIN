package com.lotosi.app.data

import com.lotosi.app.domain.TrainingReceipt
import com.lotosi.app.domain.TrainingReceiptReadResult
import com.lotosi.app.domain.TrainingReceiptStatus
import com.lotosi.app.domain.TrainingReceiptStore
import com.lotosi.app.domain.TrainingReceiptWriteResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant

/** Append-only receipt journal keyed by a one-way run-ID filename. */
class FileTrainingReceiptRepository(private val directory: File) : TrainingReceiptStore {
    override fun append(receipt: TrainingReceipt): TrainingReceiptWriteResult {
        val version = when {
            receipt.featureCatalogId != null -> VERSION_WITH_CATALOG_LINEAGE
            receipt.featureArtifactId != null -> VERSION_WITH_FEATURE_LINEAGE
            receipt.checkpointId != null -> VERSION_WITH_CHECKPOINT
            else -> VERSION_NANOS
        }
        val bytes = encode(receipt, version)
        if (!directory.exists() && !directory.mkdirs()) {
            return TrainingReceiptWriteResult.REJECTED("Cannot create training receipt directory.")
        }
        val destination = fileFor(receipt.runId)
        if (destination.exists()) {
            val existing = read(receipt.runId)
                ?: return TrainingReceiptWriteResult.REJECTED("Existing training receipt is corrupt; refusing overwrite.")
            return if (existing == receipt) TrainingReceiptWriteResult.ALREADY_IDENTICAL
            else TrainingReceiptWriteResult.REJECTED("Run ID already has a different immutable receipt.")
        }
        val temporary = File(directory, ".${key(receipt.runId)}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(bytes)
                stream.flush()
                stream.fd.sync()
            }
            try {
                Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                val existing = read(receipt.runId)
                return if (existing == receipt) TrainingReceiptWriteResult.ALREADY_IDENTICAL
                else TrainingReceiptWriteResult.REJECTED("Concurrent run-ID receipt conflict.")
            }
            val persisted = read(receipt.runId)
                ?: return TrainingReceiptWriteResult.REJECTED("Receipt failed read-back verification.")
            return if (persisted == receipt) TrainingReceiptWriteResult.INSERTED
            else TrainingReceiptWriteResult.REJECTED("Persisted receipt differs from requested receipt.")
        } catch (error: Exception) {
            return TrainingReceiptWriteResult.REJECTED(error.message ?: "Receipt persistence failed.")
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    override fun read(runId: String): TrainingReceipt? {
        if (runId.isBlank()) return null
        return decodeFile(fileFor(runId))
    }

    override fun readAll(): List<TrainingReceiptReadResult> {
        if (!directory.isDirectory) return emptyList()
        return directory.listFiles { file -> file.isFile && file.name.endsWith(RECEIPT_SUFFIX) }
            .orEmpty()
            .sortedBy { it.name }
            .map { file ->
                val receipt = decodeFile(file)
                if (receipt != null) {
                    TrainingReceiptReadResult.Valid(receipt)
                } else {
                    TrainingReceiptReadResult.Invalid(
                        file.name.removeSuffix(RECEIPT_SUFFIX),
                        "Receipt is corrupt, unsupported, oversized, or failed canonical verification."
                    )
                }
            }
    }

    private fun decodeFile(file: File): TrainingReceipt? {
        if (!file.isFile || file.length() !in 1..MAX_BYTES.toLong()) return null
        return runCatching {
            val bytes = file.readBytes()
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                require(input.readInt() == MAGIC)
                val version = input.readInt()
                require(version in VERSION_MILLIS..VERSION_WITH_CATALOG_LINEAGE)
                val runId = input.readUTF()
                val productId = input.readUTF()
                val datasetSnapshotId = input.readUTF()
                val historyFingerprint = input.readUTF()
                val modelVersion = input.readUTF()
                val status = TrainingReceiptStatus.valueOf(input.readUTF())
                val startedAt = readInstant(input, version)
                val completedAt = readInstant(input, version)
                val detail = input.readUTF()
                val checkpointId = if (version >= VERSION_WITH_CHECKPOINT && input.readBoolean()) {
                    input.readUTF()
                } else null
                val hasFeatureLineage = version >= VERSION_WITH_FEATURE_LINEAGE && input.readBoolean()
                val featureArtifactId = if (hasFeatureLineage) input.readUTF() else null
                val featureSchemaId = if (hasFeatureLineage) input.readUTF() else null
                val featureCatalogId = if (
                    version >= VERSION_WITH_CATALOG_LINEAGE && input.readBoolean()
                ) input.readUTF() else null
                val receipt = TrainingReceipt(
                    runId = runId,
                    productId = productId,
                    datasetSnapshotId = datasetSnapshotId,
                    historyFingerprint = historyFingerprint,
                    modelVersion = modelVersion,
                    status = status,
                    startedAt = startedAt,
                    completedAt = completedAt,
                    detail = detail,
                    checkpointId = checkpointId,
                    featureArtifactId = featureArtifactId,
                    featureSchemaId = featureSchemaId,
                    featureCatalogId = featureCatalogId
                )
                require(input.read() == -1)
                require(file.name == fileFor(receipt.runId).name) {
                    "Receipt storage key does not match the embedded run ID."
                }
                require(encode(receipt, version).contentEquals(bytes))
                receipt
            }
        }.getOrNull()
    }

    private fun encode(receipt: TrainingReceipt, version: Int): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(version)
                out.writeUTF(receipt.runId)
                out.writeUTF(receipt.productId)
                out.writeUTF(receipt.datasetSnapshotId)
                out.writeUTF(receipt.historyFingerprint)
                out.writeUTF(receipt.modelVersion)
                out.writeUTF(receipt.status.name)
                writeInstant(out, receipt.startedAt, version)
                writeInstant(out, receipt.completedAt, version)
                out.writeUTF(receipt.detail)
                if (version >= VERSION_WITH_CHECKPOINT) {
                    out.writeBoolean(receipt.checkpointId != null)
                    receipt.checkpointId?.let(out::writeUTF)
                }
                if (version >= VERSION_WITH_FEATURE_LINEAGE) {
                    out.writeBoolean(receipt.featureArtifactId != null)
                    if (receipt.featureArtifactId != null && receipt.featureSchemaId != null) {
                        out.writeUTF(receipt.featureArtifactId)
                        out.writeUTF(receipt.featureSchemaId)
                    }
                }
                if (version >= VERSION_WITH_CATALOG_LINEAGE) {
                    out.writeBoolean(receipt.featureCatalogId != null)
                    receipt.featureCatalogId?.let(out::writeUTF)
                }
            }
        }.toByteArray()

    private fun writeInstant(out: DataOutputStream, value: Instant, version: Int) {
        if (version == VERSION_MILLIS) {
            out.writeLong(value.toEpochMilli())
        } else {
            out.writeLong(value.epochSecond)
            out.writeInt(value.nano)
        }
    }

    private fun readInstant(input: DataInputStream, version: Int): Instant =
        if (version == VERSION_MILLIS) {
            Instant.ofEpochMilli(input.readLong())
        } else {
            Instant.ofEpochSecond(input.readLong(), input.readInt().toLong())
        }

    private fun fileFor(runId: String) = File(directory, "${key(runId)}$RECEIPT_SUFFIX")
    private fun key(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAGIC = 0x4C545243
        const val VERSION_MILLIS = 1
        const val VERSION_NANOS = 2
        const val VERSION_WITH_CHECKPOINT = 3
        const val VERSION_WITH_FEATURE_LINEAGE = 4
        const val VERSION_WITH_CATALOG_LINEAGE = 5
        const val MAX_BYTES = 32 * 1024
        const val RECEIPT_SUFFIX = ".receipt"
    }
}
