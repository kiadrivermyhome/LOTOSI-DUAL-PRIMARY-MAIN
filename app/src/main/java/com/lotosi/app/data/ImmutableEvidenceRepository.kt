package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.SourceEvidenceStore
import com.lotosi.app.domain.StoredSourceEvidence
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class ImmutableEvidenceStorageStats(
    val recordCount: Int,
    val totalBytes: Long,
    val newestFileModifiedAtEpochMs: Long?,
    val rawBlobCount: Int = 0
)

/**
 * Append-only, content-addressed source evidence.
 *
 * v1-v3 records embed their raw body and remain readable. New v4 records store
 * provenance metadata separately from a SHA-256-addressed GZIP raw-body blob.
 * Identical HTTP bodies therefore share one compressed blob while every
 * capture retains its own source, URL, timestamp, parser version and record ID.
 */
class FileImmutableEvidenceRepository(private val directory: File) :
    SourceEvidenceStore,
    com.lotosi.app.domain.DashboardEvidenceInventoryReader {

    override fun append(record: StoredSourceEvidence): String {
        validate(record)
        ensureDirectory()

        val encoded = encodeV4Metadata(record)
        val id = sha256(encoded)
        if (read(id) != null) return id
        check(!recordFileFor(id).exists() && !compressedRecordFileFor(id).exists()) {
            "Existing evidence record is unreadable or corrupt."
        }

        writeRawBlobIfAbsent(record.rawEvidence, record.observation.sha256)
        writeAtomically(encoded, recordFileFor(id))
        read(id) ?: error("Evidence commit could not be verified.")
        return id
    }

    override fun read(recordId: String): StoredSourceEvidence? {
        if (!recordId.matches(SHA256_PATTERN)) return null
        val encoded = readEncodedRecord(recordId) ?: return null
        if (sha256(encoded) != recordId) return null

        return runCatching {
            DataInputStream(BufferedInputStream(ByteArrayInputStream(encoded))).use { input ->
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
                val raw = if (formatVersion >= 4) {
                    readRawBlob(sourceSha, length)
                } else {
                    ByteArray(length).also(input::readFully)
                }
                require(input.read() == -1) { "Trailing bytes in evidence record." }
                require(sha256(raw).equals(sourceSha, ignoreCase = true)) {
                    "Raw source evidence digest failed verification."
                }

                val identity = DrawIdentity(productId, drawId, drawAt, drawSlot)
                val observation = SourceObservation(
                    source = source,
                    identity = identity,
                    normalizedResult = normalizedResult,
                    retrievedAt = retrievedAt,
                    parserVersion = parserVersion,
                    sha256 = sourceSha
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

    /**
     * Losslessly GZIP-compresses legacy v1-v3 evidence records in place.
     * The original encoded bytes and their SHA-256 IDs are preserved exactly.
     * A source file is deleted only after decompression and hash read-back pass.
     */
    fun compactLegacyEvidenceFiles(): Int {
        if (!directory.isDirectory) return 0
        var compacted = 0

        directory.listFiles().orEmpty()
            .filter { it.isFile && it.name.matches(LEGACY_RECORD_FILE_PATTERN) }
            .forEach { original ->
                runCatching {
                    val id = original.name.removeSuffix(".evidence")
                    val encoded = original.readBytes()
                    require(sha256(encoded) == id) {
                        "Legacy evidence content hash mismatch; original was retained."
                    }

                    val formatVersion = DataInputStream(ByteArrayInputStream(encoded)).use { input ->
                        require(input.readInt() == MAGIC)
                        input.readInt()
                    }
                    if (formatVersion < 1 || formatVersion >= FORMAT_VERSION) return@runCatching

                    val compressed = compressedRecordFileFor(id)
                    if (compressed.exists()) {
                        val priorCompressed = readGzipBounded(compressed, MAX_ENCODED_EVIDENCE_BYTES)
                        require(priorCompressed.contentEquals(encoded) && sha256(priorCompressed) == id) {
                            "Existing compressed evidence is corrupt; original was retained."
                        }
                    } else {
                        writeGzipAtomically(encoded, compressed)
                    }

                    val verified = readGzipBounded(compressed, MAX_ENCODED_EVIDENCE_BYTES)
                    require(verified.contentEquals(encoded) && sha256(verified) == id) {
                        "Compressed legacy evidence failed exact read-back; original was retained."
                    }
                    check(original.delete()) {
                        "Could not remove verified uncompressed legacy evidence."
                    }
                    compacted++
                }
            }
        return compacted
    }

    /** Read-only inventory after safe, lossless compaction of legacy evidence files. */
    fun storageStats(): ImmutableEvidenceStorageStats {
        val files = directory.listFiles().orEmpty().filter { it.isFile }
        val records = files.filter {
            it.name.matches(RECORD_FILE_PATTERN) || it.name.matches(COMPRESSED_RECORD_FILE_PATTERN)
        }
        val rawBlobs = files.filter { it.name.matches(RAW_BLOB_FILE_PATTERN) }
        return ImmutableEvidenceStorageStats(
            recordCount = records.size,
            totalBytes = (records + rawBlobs).sumOf { it.length() },
            newestFileModifiedAtEpochMs = records.maxOfOrNull { it.lastModified() },
            rawBlobCount = rawBlobs.size
        )
    }

    override fun readEvidenceInventoryStats(): com.lotosi.app.domain.DashboardEvidenceInventoryStats {
        compactLegacyEvidenceFiles()
        return storageStats().let { stats ->
            com.lotosi.app.domain.DashboardEvidenceInventoryStats(
                recordCount = stats.recordCount,
                totalBytes = stats.totalBytes,
                newestFileModifiedAtEpochMs = stats.newestFileModifiedAtEpochMs,
                rawBlobCount = stats.rawBlobCount
            )
        }
    }

    override fun findRecords(
        predicate: (SourceObservation) -> Boolean
    ): List<StoredSourceEvidence> {
        if (!directory.isDirectory) return emptyList()
        val matches = mutableListOf<StoredSourceEvidence>()
        listRecordIds().forEach { id ->
            val encoded = readEncodedRecord(id) ?: return@forEach
            if (sha256(encoded) != id) return@forEach
            val observation = decodeObservationHeader(encoded) ?: return@forEach
            if (!predicate(observation)) return@forEach
            read(id)?.let(matches::add)
        }
        return matches
    }

    /** Reads only the authenticated metadata header; raw blobs are loaded after a match. */
    private fun decodeObservationHeader(encoded: ByteArray): SourceObservation? =
        runCatching {
            DataInputStream(BufferedInputStream(ByteArrayInputStream(encoded))).use { input ->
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
                SourceObservation(
                    source = source,
                    identity = DrawIdentity(productId, drawId, drawAt, drawSlot),
                    normalizedResult = normalizedResult,
                    retrievedAt = retrievedAt,
                    parserVersion = parserVersion,
                    sha256 = sourceSha
                )
            }
        }.getOrNull()

    override fun listRecordIds(): List<String> {
        if (!directory.isDirectory) return emptyList()
        return directory.listFiles().orEmpty()
            .filter {
                it.isFile && (
                    it.name.matches(RECORD_FILE_PATTERN) ||
                        it.name.matches(COMPRESSED_RECORD_FILE_PATTERN)
                    )
            }
            .map { file ->
                file.name.removeSuffix(".evidence.gz").removeSuffix(".evidence")
            }
            .distinct()
            .sorted()
    }

    /**
     * Exports an immutable, verified copy of all evidence records for device-to-GitHub sync.
     * Legacy records are normalized into the current metadata filename layout in the export;
     * the on-device evidence store is never modified.
     */
    fun exportVerifiedFilesTo(destination: File): Int {
        ensureDirectory()
        require(destination.isDirectory || destination.mkdirs()) { "Cannot create evidence export directory." }
        var exported = 0
        listRecordIds().forEach { id ->
            val stored = read(id) ?: error("Evidence record failed integrity verification: $id")
            val sourceMetadata = when {
                compressedRecordFileFor(id).isFile -> compressedRecordFileFor(id)
                recordFileFor(id).isFile -> recordFileFor(id)
                else -> error("Evidence metadata file is missing: $id")
            }
            val targetMetadata = File(destination, sourceMetadata.name)
            if (targetMetadata.exists()) {
                require(targetMetadata.readBytes().contentEquals(sourceMetadata.readBytes())) {
                    "Evidence metadata export collision: ${sourceMetadata.name}"
                }
            } else {
                FileInputStream(sourceMetadata).use { input ->
                    FileOutputStream(targetMetadata).use { output ->
                        input.copyTo(output, COPY_BUFFER_BYTES)
                        output.fd.sync()
                    }
                }
            }

            val rawTarget = File(destination, "${stored.observation.sha256}.raw.gz")
            if (rawTarget.exists()) {
                require(readGzipBounded(rawTarget, MAX_EVIDENCE_BYTES)
                    .contentEquals(stored.rawEvidence)) {
                    "Raw evidence export collision: ${stored.observation.sha256}"
                }
            } else {
                val temporary = File(destination, ".${rawTarget.name}.tmp")
                try {
                    GZIPOutputStream(BufferedOutputStream(FileOutputStream(temporary))).use { gzip ->
                        gzip.write(stored.rawEvidence)
                    }
                    check(temporary.renameTo(rawTarget)) { "Could not publish raw evidence export: ${rawTarget.name}" }
                } finally {
                    temporary.delete()
                }
            }
            exported++
        }

        // Preserve valid orphan raw blobs after interrupted metadata commits.
        // They retain their bytes but are not promoted to an evidence record.
        directory.listFiles().orEmpty()
            .filter { it.isFile && it.name.matches(RAW_BLOB_FILE_PATTERN) }
            .forEach { sourceBlob ->
                val digest = sourceBlob.name.removeSuffix(".raw.gz")
                val raw = readGzipBounded(sourceBlob, MAX_EVIDENCE_BYTES)
                require(sha256(raw) == digest) {
                    "Orphan raw evidence blob failed SHA-256 verification: ${sourceBlob.name}"
                }
                val destinationBlob = File(destination, sourceBlob.name)
                if (destinationBlob.exists()) {
                    require(readGzipBounded(destinationBlob, MAX_EVIDENCE_BYTES).contentEquals(raw)) {
                        "Orphan raw evidence export collision: ${sourceBlob.name}"
                    }
                } else {
                    FileInputStream(sourceBlob).use { input ->
                        FileOutputStream(destinationBlob).use { output ->
                            input.copyTo(output, COPY_BUFFER_BYTES)
                            output.fd.sync()
                        }
                    }
                }
            }
        return exported
    }

    /**
     * Imports a verified evidence directory without changing evidence identities.
     * Existing content-addressed records/blobs are reused only after exact read-back.
     */
    fun importVerifiedFilesFrom(sourceDirectory: File): Int {
        require(sourceDirectory.isDirectory) { "Incoming immutable evidence directory is missing." }
        val incoming = FileImmutableEvidenceRepository(sourceDirectory)
        val incomingIds = incoming.listRecordIds()
        incomingIds.forEach { id ->
            incoming.read(id) ?: error("Incoming evidence record failed SHA-256/raw-blob validation: $id")
        }

        val files = sourceDirectory.listFiles().orEmpty()
            .filter {
                it.isFile && (
                    it.name.matches(RECORD_FILE_PATTERN) ||
                        it.name.matches(COMPRESSED_RECORD_FILE_PATTERN) ||
                        it.name.matches(RAW_BLOB_FILE_PATTERN)
                    )
            }
            .sortedBy { it.name }
        require(files.isNotEmpty()) { "Incoming immutable evidence directory has no content-addressed records or raw blobs." }
        require(incomingIds.isNotEmpty() || files.any { it.name.matches(RAW_BLOB_FILE_PATTERN) }) {
            "Incoming immutable evidence has neither metadata records nor a valid raw-blob-only recovery set."
        }

        // Validate every content-addressed member before changing the destination.
        files.forEach { file ->
            when {
                file.name.matches(RECORD_FILE_PATTERN) -> {
                    val id = file.name.removeSuffix(".evidence")
                    require(sha256(file.readBytes()) == id) {
                        "Incoming evidence metadata SHA-256 mismatch: ${file.name}"
                    }
                }
                file.name.matches(COMPRESSED_RECORD_FILE_PATTERN) -> {
                    val id = file.name.removeSuffix(".evidence.gz")
                    val encoded = readGzipBounded(file, MAX_ENCODED_EVIDENCE_BYTES)
                    require(sha256(encoded) == id) {
                        "Incoming compressed evidence metadata SHA-256 mismatch: ${file.name}"
                    }
                }
                file.name.matches(RAW_BLOB_FILE_PATTERN) -> {
                    val digest = file.name.removeSuffix(".raw.gz")
                    val raw = readGzipBounded(file, MAX_EVIDENCE_BYTES)
                    require(sha256(raw) == digest) {
                        "Incoming raw evidence blob SHA-256 mismatch: ${file.name}"
                    }
                }
                else -> error("Unexpected file in immutable evidence directory: ${file.name}")
            }
        }

        ensureDirectory()
        var copied = 0
        files.forEach { source ->
            if (source.name.matches(RAW_BLOB_FILE_PATTERN)) {
                val digest = source.name.removeSuffix(".raw.gz")
                val incomingRaw = readGzipBounded(source, MAX_EVIDENCE_BYTES)
                val existing = rawBlobFileFor(digest)
                if (existing.exists()) {
                    require(readRawBlob(digest, incomingRaw.size).contentEquals(incomingRaw)) {
                        "Immutable raw evidence collision: ${source.name}"
                    }
                    return@forEach
                }
            } else {
                val id = source.name.removeSuffix(".evidence.gz").removeSuffix(".evidence")
                val existing = read(id)
                if (existing != null) {
                    val candidate = incoming.read(id)
                        ?: error("Incoming evidence record disappeared during import: $id")
                    require(
                        existing.observation == candidate.observation &&
                            existing.sourceUrl == candidate.sourceUrl &&
                            existing.requestedUrl == candidate.requestedUrl &&
                            existing.httpStatusCode == candidate.httpStatusCode &&
                            existing.responseHeaders == candidate.responseHeaders &&
                            existing.rawEvidence.contentEquals(candidate.rawEvidence)
                    ) {
                        "Immutable evidence record collision: $id"
                    }
                    return@forEach
                }
            }

            val destination = File(directory, source.name)
            require(!destination.exists()) {
                "An unreadable/corrupt immutable evidence file already exists: ${source.name}"
            }
            val temporary = File(directory, ".${source.name}.tmp")
            try {
                FileInputStream(source).use { input ->
                    FileOutputStream(temporary).use { output ->
                        input.copyTo(output, COPY_BUFFER_BYTES)
                        output.fd.sync()
                    }
                }
                try {
                    Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
                    copied++
                } catch (_: java.nio.file.FileAlreadyExistsException) {
                    require(destination.isFile && destination.readBytes().contentEquals(source.readBytes())) {
                        "Concurrent immutable evidence import conflict: ${source.name}"
                    }
                }
            } finally {
                temporary.delete()
            }
        }

        incomingIds.forEach { id ->
            read(id) ?: error("Imported evidence failed destination read-back: $id")
        }
        return copied
    }

    private fun validate(record: StoredSourceEvidence) {
        require(record.sourceUrl.isNotBlank())
        require(record.requestedUrl.isNotBlank())
        require(record.httpStatusCode == 200) {
            "Only successfully parsed HTTP 200 responses can be admitted as source evidence."
        }
        validateResponseHeaders(record.responseHeaders)
        require(record.rawEvidence.isNotEmpty())
        require(record.rawEvidence.size <= MAX_EVIDENCE_BYTES)
        require(record.observation.sha256.equals(sha256(record.rawEvidence), ignoreCase = true)) {
            "Observation digest does not match raw source evidence."
        }
    }

    private fun encodeV4Metadata(record: StoredSourceEvidence): ByteArray {
        val observation = record.observation
        val identity = observation.identity
        val bytes = ByteArrayOutputStream()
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
        }
        return bytes.toByteArray()
    }

    private fun writeRawBlobIfAbsent(raw: ByteArray, digest: String) {
        require(digest.matches(SHA256_PATTERN))
        val target = rawBlobFileFor(digest)
        if (target.isFile) {
            val existing = readRawBlob(digest, raw.size)
            require(existing.contentEquals(raw)) {
                "Existing content-addressed raw evidence blob differs."
            }
            return
        }

        writeGzipAtomically(raw, target)
        val restored = readRawBlob(digest, raw.size)
        require(restored.contentEquals(raw)) {
            "Raw evidence blob failed compressed read-back."
        }
    }

    private fun readRawBlob(digest: String, expectedLength: Int): ByteArray {
        require(digest.matches(SHA256_PATTERN))
        val file = rawBlobFileFor(digest)
        require(file.isFile) { "Raw evidence blob is missing." }
        val raw = readGzipBounded(file, MAX_EVIDENCE_BYTES)
        require(raw.size == expectedLength) { "Raw evidence blob length mismatch." }
        require(sha256(raw) == digest) { "Raw evidence blob SHA-256 mismatch." }
        return raw
    }

    private fun readEncodedRecord(id: String): ByteArray? {
        val plain = recordFileFor(id)
        if (plain.isFile) {
            val bytes = runCatching { plain.readBytes() }.getOrNull()
            if (bytes != null && sha256(bytes) == id) return bytes
        }

        val compressed = compressedRecordFileFor(id)
        if (compressed.isFile) {
            val bytes = runCatching {
                readGzipBounded(compressed, MAX_ENCODED_EVIDENCE_BYTES)
            }.getOrNull()
            if (bytes != null && sha256(bytes) == id) return bytes
        }
        return null
    }

    private fun writeAtomically(bytes: ByteArray, destination: File) {
        val temporary = File(directory, ".${destination.name}.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                val buffered = BufferedOutputStream(stream)
                buffered.write(bytes)
                buffered.flush()
                stream.fd.sync()
            }
            try {
                Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                // A concurrent writer committed the same content-addressed record.
            }
        } finally {
            temporary.delete()
        }
    }

    private fun writeGzipAtomically(bytes: ByteArray, destination: File) {
        val temporary = File(directory, ".${destination.name}.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                val buffered = BufferedOutputStream(stream)
                val gzip = GZIPOutputStream(buffered)
                gzip.write(bytes)
                gzip.finish()
                gzip.flush()
                stream.fd.sync()
                gzip.close()
            }
            try {
                Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                // A concurrent writer committed the same content-addressed blob.
            }
        } finally {
            temporary.delete()
        }
    }

    private fun readGzipBounded(file: File, maximumBytes: Int): ByteArray {
        val output = ByteArrayOutputStream()
        GZIPInputStream(BufferedInputStream(FileInputStream(file))).use { gzip ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val read = gzip.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                require(output.size() + read <= maximumBytes) {
                    "Compressed evidence expanded beyond its size limit."
                }
                output.write(buffer, 0, read)
            }
        }
        return output.toByteArray()
    }

    private fun ensureDirectory() {
        if (!directory.exists() && !directory.mkdirs()) {
            error("Cannot create evidence directory.")
        }
        require(directory.isDirectory) { "Evidence storage path is not a directory." }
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

    private fun recordFileFor(id: String) = File(directory, "$id.evidence")
    private fun compressedRecordFileFor(id: String) = File(directory, "$id.evidence.gz")
    private fun rawBlobFileFor(digest: String) = File(directory, "$digest.raw.gz")

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAGIC = 0x4C4F5445
        const val FORMAT_VERSION = 4
        const val MIN_SUPPORTED_FORMAT_VERSION = 1
        const val MAX_RESPONSE_HEADERS = 32
        const val MAX_RESPONSE_HEADER_VALUE_CHARS = 4096
        const val MAX_EVIDENCE_BYTES = 5 * 1024 * 1024
        const val MAX_ENCODED_EVIDENCE_BYTES = MAX_EVIDENCE_BYTES + 256 * 1024
        const val COPY_BUFFER_BYTES = 64 * 1024
        val SHA256_PATTERN = Regex("[a-f0-9]{64}")
        val RECORD_FILE_PATTERN = Regex("[a-f0-9]{64}\\.evidence")
        val COMPRESSED_RECORD_FILE_PATTERN = Regex("[a-f0-9]{64}\\.evidence\\.gz")
        val LEGACY_RECORD_FILE_PATTERN = Regex("[a-f0-9]{64}\\.evidence")
        val RAW_BLOB_FILE_PATTERN = Regex("[a-f0-9]{64}\\.raw\\.gz")
        val FORBIDDEN_RESPONSE_HEADERS = setOf(
            "set-cookie", "set-cookie2", "cookie", "authorization",
            "proxy-authorization", "www-authenticate", "proxy-authenticate"
        )
    }
}
