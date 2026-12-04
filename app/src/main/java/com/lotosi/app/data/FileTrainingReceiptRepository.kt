package com.lotosi.app.data

import com.lotosi.app.domain.TrainingReceipt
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
        val bytes = encode(receipt)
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
        val file = fileFor(runId)
        if (!file.isFile || file.length() !in 1..MAX_BYTES.toLong()) return null
        return runCatching {
            val bytes = file.readBytes()
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                require(input.readInt() == MAGIC)
                val version = input.readInt()
                require(version == VERSION_MILLIS || version == VERSION_NANOS)
                val receipt = TrainingReceipt(
                    runId = input.readUTF(),
                    productId = input.readUTF(),
                    datasetSnapshotId = input.readUTF(),
                    historyFingerprint = input.readUTF(),
                    modelVersion = input.readUTF(),
                    status = TrainingReceiptStatus.valueOf(input.readUTF()),
                    startedAt = readInstant(input, version),
                    completedAt = readInstant(input, version),
                    detail = input.readUTF()
                )
                require(input.read() == -1)
                val canonical = if (version == VERSION_MILLIS) encodeV1(receipt) else encode(receipt)
                require(canonical.contentEquals(bytes))
                receipt
            }
        }.getOrNull()
    }

    private fun encode(receipt: TrainingReceipt): ByteArray = encodeWithVersion(receipt, VERSION_NANOS)

    private fun encodeV1(receipt: TrainingReceipt): ByteArray = encodeWithVersion(receipt, VERSION_MILLIS)

    private fun encodeWithVersion(receipt: TrainingReceipt, version: Int): ByteArray =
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

    private fun fileFor(runId: String) = File(directory, "${key(runId)}.receipt")
    private fun key(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAGIC = 0x4C545243
        const val VERSION_MILLIS = 1
        const val VERSION_NANOS = 2
        const val MAX_BYTES = 32 * 1024
    }
}
