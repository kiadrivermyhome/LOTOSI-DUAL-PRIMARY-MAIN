package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.SourceObservation
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant

data class ImmutableSourceEvidenceRecord(
    val observation: SourceObservation,
    val sourceUrl: String,
    val rawEvidence: ByteArray
)

interface ImmutableEvidenceRepository {
    fun append(record: ImmutableSourceEvidenceRecord): String
    fun read(recordId: String): ImmutableSourceEvidenceRecord?
    fun listRecordIds(): List<String>
}

/**
 * Content-addressed, append-only evidence storage.
 * A record ID is the SHA-256 of its complete encoded content. Existing records
 * are never overwritten; identical appends are idempotent.
 */
class FileImmutableEvidenceRepository(private val directory: File) : ImmutableEvidenceRepository {
    override fun append(record: ImmutableSourceEvidenceRecord): String {
        require(record.sourceUrl.isNotBlank())
        require(record.rawEvidence.isNotEmpty())
        require(record.rawEvidence.size <= MAX_EVIDENCE_BYTES)

        require(record.observation.sha256.equals(sha256(record.rawEvidence), ignoreCase = true)) {
            "Observation digest does not match raw source evidence."
        }
        val encoded = encode(record)
        val id = sha256(encoded)
        if (fileFor(id).exists()) {
            val existing = read(id) ?: error("Existing evidence record is unreadable.")
            require(sha256(encode(existing)) == id) { "Evidence content-address collision or corruption." }
            return id
        }

        if (!directory.exists() && !directory.mkdirs()) {
            error("Cannot create evidence directory.")
        }
        val temporary = File(directory, ".$id.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                val buffered = BufferedOutputStream(stream)
                buffered.write(encoded)
                buffered.flush()
                stream.fd.sync()
            }
            try {
                Files.move(temporary.toPath(), fileFor(id).toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                // Another writer committed the same content-addressed record.
            }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
        val persisted = read(id) ?: error("Evidence commit could not be verified.")
        require(sha256(encode(persisted)) == id) { "Persisted evidence failed integrity verification." }
        return id
    }

    override fun read(recordId: String): ImmutableSourceEvidenceRecord? {
        if (!recordId.matches(Regex("[a-f0-9]{64}"))) return null
        val file = fileFor(recordId)
        if (!file.isFile) return null
        if (runCatching { sha256(file.readBytes()) != recordId }.getOrDefault(true)) return null
        return runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                require(input.readInt() == MAGIC)
                require(input.readInt() == FORMAT_VERSION)
                val source = PrimarySource.valueOf(input.readUTF())
                val productId = input.readUTF()
                val drawId = input.readUTF()
                val drawAt = Instant.ofEpochMilli(input.readLong())
                val drawSlot = input.readUTF()
                val normalizedResult = input.readUTF()
                val retrievedAt = Instant.ofEpochMilli(input.readLong())
                val parserVersion = input.readUTF()
                val sourceSha = input.readUTF()
                val sourceUrl = input.readUTF()
                val length = input.readInt()
                require(length in 1..MAX_EVIDENCE_BYTES)
                val raw = ByteArray(length)
                input.readFully(raw)
                require(input.read() == -1) { "Trailing bytes in evidence record." }
                val identity = DrawIdentity(productId, drawId, drawAt, drawSlot)
                val observation = SourceObservation(
                    source, identity, normalizedResult, retrievedAt, parserVersion, sourceSha
                )
                ImmutableSourceEvidenceRecord(observation, sourceUrl, raw)
            }
        }.getOrNull()
    }

    override fun listRecordIds(): List<String> {
        if (!directory.isDirectory) return emptyList()
        return directory.listFiles()
            .orEmpty()
            .filter { it.isFile && it.name.matches(Regex("[a-f0-9]{64}\\.evidence")) }
            .map { it.name.removeSuffix(".evidence") }
            .sorted()
    }

    private fun encode(record: ImmutableSourceEvidenceRecord): ByteArray {
        val observation = record.observation
        val identity: DrawIdentity = observation.identity
        val bytes = java.io.ByteArrayOutputStream()
        DataOutputStream(BufferedOutputStream(bytes)).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(FORMAT_VERSION)
            output.writeUTF(observation.source.name)
            output.writeUTF(identity.productId)
            output.writeUTF(identity.drawId)
            output.writeLong(identity.drawAt.toEpochMilli())
            output.writeUTF(identity.drawSlot)
            output.writeUTF(observation.normalizedResult)
            output.writeLong(observation.retrievedAt.toEpochMilli())
            output.writeUTF(observation.parserVersion)
            output.writeUTF(observation.sha256)
            output.writeUTF(record.sourceUrl)
            output.writeInt(record.rawEvidence.size)
            output.write(record.rawEvidence)
        }
        return bytes.toByteArray()
    }

    private fun fileFor(id: String) = File(directory, "$id.evidence")

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAGIC = 0x4C4F5445
        const val FORMAT_VERSION = 1
        const val MAX_EVIDENCE_BYTES = 5 * 1024 * 1024
    }
}
