package com.lotosi.app.data

import com.lotosi.app.domain.DatasetSnapshot
import com.lotosi.app.domain.DatasetSnapshotCodec
import com.lotosi.app.domain.DatasetSnapshotStore
import com.lotosi.app.domain.DatasetSnapshotWriteResult
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Append-only, content-addressed snapshot persistence.
 * Existing snapshot IDs are never overwritten; every read verifies the file
 * digest and the internal canonical snapshot fingerprint before returning data.
 */
class FileDatasetSnapshotRepository(
    private val directory: File
) : DatasetSnapshotStore {

    override fun save(snapshot: DatasetSnapshot): DatasetSnapshotWriteResult {
        DatasetSnapshotCodec.validate(snapshot)?.let {
            return DatasetSnapshotWriteResult.REJECTED(it)
        }
        val bytes = runCatching { DatasetSnapshotCodec.encode(snapshot) }.getOrElse {
            return DatasetSnapshotWriteResult.REJECTED(
                it.message ?: "Dataset snapshot encoding failed."
            )
        }
        if (bytes.size > DatasetSnapshotCodec.MAX_SNAPSHOT_BYTES) {
            return DatasetSnapshotWriteResult.REJECTED("Dataset snapshot exceeds the storage size limit.")
        }

        val destination = fileFor(snapshot.snapshotId)
        if (destination.exists()) {
            val existing = read(snapshot.snapshotId)
                ?: return DatasetSnapshotWriteResult.REJECTED(
                    "Existing snapshot file is corrupt; refusing to overwrite it."
                )
            return if (existing == snapshot) {
                DatasetSnapshotWriteResult.ALREADY_IDENTICAL
            } else {
                DatasetSnapshotWriteResult.REJECTED(
                    "Snapshot ID already exists with different content."
                )
            }
        }

        if (!directory.exists() && !directory.mkdirs()) {
            return DatasetSnapshotWriteResult.REJECTED("Cannot create dataset snapshot directory.")
        }

        val temporary = File(directory, ".${snapshot.snapshotId}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(bytes)
                stream.flush()
                stream.fd.sync()
            }
            try {
                Files.move(
                    temporary.toPath(),
                    destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                val existing = read(snapshot.snapshotId)
                return if (existing == snapshot) {
                    DatasetSnapshotWriteResult.ALREADY_IDENTICAL
                } else {
                    DatasetSnapshotWriteResult.REJECTED(
                        "Concurrent snapshot write produced a conflicting destination."
                    )
                }
            }
        } catch (error: Exception) {
            return DatasetSnapshotWriteResult.REJECTED(
                error.message ?: "Dataset snapshot could not be committed."
            )
        } finally {
            if (temporary.exists()) temporary.delete()
        }

        val persisted = read(snapshot.snapshotId)
            ?: return DatasetSnapshotWriteResult.REJECTED(
                "Committed dataset snapshot failed read-back integrity verification."
            )
        return if (persisted == snapshot) {
            DatasetSnapshotWriteResult.INSERTED
        } else {
            DatasetSnapshotWriteResult.REJECTED(
                "Committed dataset snapshot does not match the requested content."
            )
        }
    }

    override fun read(snapshotId: String): DatasetSnapshot? {
        if (!snapshotId.matches(SNAPSHOT_ID_PATTERN)) return null
        val file = fileFor(snapshotId)
        if (!file.isFile) return null
        val length = file.length()
        if (length <= 0 || length > DatasetSnapshotCodec.MAX_SNAPSHOT_BYTES) return null
        return runCatching {
            val bytes = file.readBytes()
            if (sha256(bytes) != snapshotId) return null
            val snapshot = DatasetSnapshotCodec.decode(bytes)
            if (snapshot.snapshotId != snapshotId) return null
            if (DatasetSnapshotCodec.validate(snapshot) != null) return null
            snapshot
        }.getOrNull()
    }

    private fun fileFor(snapshotId: String) = File(directory, "$snapshotId.snapshot")

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private companion object {
        val SNAPSHOT_ID_PATTERN = Regex("[a-f0-9]{64}")
    }
}
