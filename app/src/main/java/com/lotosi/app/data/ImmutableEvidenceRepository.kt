package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.SourceEvidenceStore
import com.lotosi.app.domain.StoredSourceEvidence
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

data class ImmutableEvidenceStorageStats(
    val recordCount: Int,
    val totalBytes: Long,
    val newestFileModifiedAtEpochMs: Long?
)

/**
 * Content-addressed, append-only evidence storage.
 * A record ID is the SHA-256 of its complete encoded content. Existing records
 * are never overwritten; identical appends are idempotent.
 */
class FileImmutableEvidenceRepository(private val directory: File) :
    SourceEvidenceStore,
    com.lotosi.app.domain.DashboardEvidenceInventoryReader {
    override fun append(record: StoredSourceEvidence): String {
        require(record.sourceUrl.isNotBlank())
        require(record.requestedUrl.isNotBlank())
        require(record.httpStatusCode == 200) { "Only successfully parsed HTTP 200 responses can be admitted as source evidence." }
        validateResponseHeaders(record.responseHeaders)
        require(record.rawEvidence.isNotEmpty())
        require(record.rawEvidence.size <= MAX_EVIDENCE_BYTES)

        require(record.observation.sha256.equals(sha256(record.rawEvidence), ignoreCase = true)) {
            "Observation digest does not match raw source evidence."
        }
        val encoded = encode(record)
        val id = sha256(encoded)
        if (fileFor(id).exists()) {
            read(id) ?: error("Existing evidence record is unreadable or corrupt.")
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
        read(id) ?: error("Evidence commit could not be verified.")
        return id
    }

    override fun read(recordId: String): StoredSourceEvidence? {
        if (!recordId.matches(Regex("[a-f0-9]{64}"))) return null
        val file = fileFor(recordId)
        if (!file.isFile) return null
        if (runCatching { sha256(file.readBytes()) != recordId }.getOrDefault(true)) return null
        return runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                require(input.readInt() == MAGIC)
                val formatVersion = input.readInt()
                require(formatVersion in MIN_SUPPORTED_FORMAT_VERSION..FORMAT_VERSION)
                val source = PrimarySource.valueOf(input.readUTF())
                val productId = input.readUTF()
                val drawId = input.readUTF()
                val drawAt = readInstant(input, formatVersion)
                val drawSlot = input.readUTF()
                val normalizedResult = input.readUTF()
                val retrievedAt = readInstant(input, formatVersion)
                val parserVersion = input.readUTF()
                val sourceSha = input.readUTF()
                val requestedUrl: String
                val sourceUrl: String
                val httpStatusCode: Int
                val responseHeaders: Map<String, String>
                if (formatVersion >= 2) {
                    requestedUrl = input.readUTF()
                    sourceUrl = input.readUTF()
                    httpStatusCode = input.readInt()
                    val headerCount = input.readInt()
                    require(headerCount in 0..MAX_RESPONSE_HEADERS)
                    val headers = linkedMapOf<String, String>()
                    repeat(headerCount) {
                        val name = input.readUTF()
                        val value = input.readUTF()
                        require(headers.put(name, value) == null) { "Duplicate response header." }
                    }
                    responseHeaders = headers.toMap()
                    require(requestedUrl.isNotBlank() && sourceUrl.isNotBlank())
                    require(httpStatusCode == 200)
                    validateResponseHeaders(responseHeaders)
                } else {
                    sourceUrl = input.readUTF()
                    requestedUrl = sourceUrl
                    httpStatusCode = 200
                    responseHeaders = emptyMap()
                }
                val length = input.readInt()
                require(length in 1..MAX_EVIDENCE_BYTES)
                val raw = ByteArray(length)
                input.readFully(raw)
                require(input.read() == -1) { "Trailing bytes in evidence record." }
                val identity = DrawIdentity(productId, drawId, drawAt, drawSlot)
                val observation = SourceObservation(
                    source, identity, normalizedResult, retrievedAt, parserVersion, sourceSha
                )
                StoredSourceEvidence(
                    observation = observation,
                    sourceUrl = sourceUrl,
                    rawEvidence = raw,
                    requestedUrl = requestedUrl,
                    httpStatusCode = httpStatusCode,
                    responseHeaders = responseHeaders
                )
            }
        }.getOrNull()
    }

    /** Read-only storage inventory; evidence files are never pruned by this repository. */
    fun storageStats(): ImmutableEvidenceStorageStats {
        val records = directory.listFiles()
            .orEmpty()
            .filter { it.isFile && it.name.matches(Regex("[a-f0-9]{64}\\.evidence")) }
        return ImmutableEvidenceStorageStats(
            recordCount = records.size,
            totalBytes = records.sumOf { it.length() },
            newestFileModifiedAtEpochMs = records.maxOfOrNull { it.lastModified() }
        )
    }

    override fun readEvidenceInventoryStats(): com.lotosi.app.domain.DashboardEvidenceInventoryStats =
        storageStats().let { stats ->
            com.lotosi.app.domain.DashboardEvidenceInventoryStats(
                recordCount = stats.recordCount,
                totalBytes = stats.totalBytes,
                newestFileModifiedAtEpochMs = stats.newestFileModifiedAtEpochMs
            )
        }

    override fun listRecordIds(): List<String> {
        if (!directory.isDirectory) return emptyList()
        return directory.listFiles()
            .orEmpty()
            .filter { it.isFile && it.name.matches(Regex("[a-f0-9]{64}\\.evidence")) }
            .map { it.name.removeSuffix(".evidence") }
            .sorted()
    }

    private fun encode(record: StoredSourceEvidence): ByteArray {
        val observation = record.observation
        val identity: DrawIdentity = observation.identity
        val bytes = java.io.ByteArrayOutputStream()
        DataOutputStream(BufferedOutputStream(bytes)).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(FORMAT_VERSION)
            output.writeUTF(observation.source.name)
            output.writeUTF(identity.productId)
            output.writeUTF(identity.drawId)
            writeInstant(output, identity.drawAt)
            output.writeUTF(identity.drawSlot)
            output.writeUTF(observation.normalizedResult)
            writeInstant(output, observation.retrievedAt)
            output.writeUTF(observation.parserVersion)
            output.writeUTF(observation.sha256)
            output.writeUTF(record.requestedUrl)
            output.writeUTF(record.sourceUrl)
            output.writeInt(record.httpStatusCode)
            output.writeInt(record.responseHeaders.size)
            record.responseHeaders.toSortedMap().forEach { (name, value) ->
                output.writeUTF(name)
                output.writeUTF(value)
            }
            output.writeInt(record.rawEvidence.size)
            output.write(record.rawEvidence)
        }
        return bytes.toByteArray()
    }

    private fun validateResponseHeaders(headers: Map<String, String>) {
        require(headers.size <= MAX_RESPONSE_HEADERS) { "Too many response headers." }
        headers.forEach { (name, value) ->
            require(name.matches(Regex("[a-z0-9-]{1,64}"))) { "Invalid response header name." }
            require(name !in FORBIDDEN_RESPONSE_HEADERS) { "Sensitive response header must not be retained." }
            require(value.isNotBlank() && value.length <= MAX_RESPONSE_HEADER_VALUE_CHARS) {
                "Invalid response header value."
            }
            require(value.none { it == '\r' || it == '\n' }) { "Response header contains a line break." }
        }
        require(HttpAgeHeaderValidator.inspect(headers) !is HttpAgeHeaderStatus.Invalid) {
            "Malformed Age response metadata cannot be persisted as immutable evidence."
        }
    }

    private fun writeInstant(output: DataOutputStream, value: Instant) {
        output.writeLong(value.epochSecond)
        output.writeInt(value.nano)
    }

    private fun readInstant(input: DataInputStream, formatVersion: Int): Instant {
        if (formatVersion < 3) {
            // v1/v2 stored epoch milliseconds. Preserve backward read compatibility.
            return Instant.ofEpochMilli(input.readLong())
        }
        val seconds = input.readLong()
        val nanos = input.readInt()
        require(nanos in 0..999_999_999) { "Invalid Instant nanosecond component." }
        return Instant.ofEpochSecond(seconds, nanos.toLong())
    }

    private fun fileFor(id: String) = File(directory, "$id.evidence")

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAGIC = 0x4C4F5445
        const val FORMAT_VERSION = 3
        const val MIN_SUPPORTED_FORMAT_VERSION = 1
        const val MAX_RESPONSE_HEADERS = 32
        const val MAX_RESPONSE_HEADER_VALUE_CHARS = 4096
        val FORBIDDEN_RESPONSE_HEADERS = setOf(
            "set-cookie", "set-cookie2", "cookie", "authorization",
            "proxy-authorization", "www-authenticate", "proxy-authenticate"
        )
        const val MAX_EVIDENCE_BYTES = 5 * 1024 * 1024
    }
}
