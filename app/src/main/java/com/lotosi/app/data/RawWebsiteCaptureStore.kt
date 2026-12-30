package com.lotosi.app.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Append-only persistence for unparsed website responses; never a Canonical History source. */
interface RawWebsiteCaptureStore {
    fun append(capture: RawWebsiteCapture): String
    fun read(captureId: String): RawWebsiteCapture?
    fun listCaptureIds(): List<String>
    fun bodyBlobCount(): Int = 0
    fun storageBytes(): Long = 0L
    fun exportVerifiedFilesTo(destination: File): Int =
        throw UnsupportedOperationException("This RAW store does not support file export.")
    fun importVerifiedFilesFrom(sourceDirectory: File): Int =
        throw UnsupportedOperationException("This RAW store does not support file import.")
}

class FileRawWebsiteCaptureRepository(
    private val directory: File,
    private val maxStorageBytes: Long = DEFAULT_MAX_STORAGE_BYTES
) : RawWebsiteCaptureStore {
    init { require(maxStorageBytes > 0) }

    @Synchronized
    override fun append(capture: RawWebsiteCapture): String {
        require(isValidRawCaptureProvenance(capture.source, capture.productId, capture.role, capture.identity))
        require(capture.source != null)
        require(isApprovedRawCaptureUrl(capture.requestedUrl, capture.source))
        require(isApprovedRawCaptureUrl(capture.finalUrl, capture.source))
        require(capture.httpStatus in 200..299)
        require(capture.contentType.length <= MAX_HEADER_VALUE)
        require(capture.body.isNotEmpty() && capture.body.size <= MAX_BODY_BYTES)
        require(sha256(capture.body) == capture.sha256)
        require(capture.responseHeaders.size <= MAX_HEADERS)
        capture.responseHeaders.forEach { (name, value) ->
            require(name.matches(Regex("[a-z0-9-]{1,64}")))
            require(name !in SENSITIVE_HEADERS)
            require(value.isNotBlank() && value.length <= MAX_HEADER_VALUE && value.none { it == '\r' || it == '\n' })
        }
        if (!directory.exists()) check(directory.mkdirs()) { "Cannot create raw capture directory." }
        check(directory.isDirectory)
        val encodedMetadata = metadataBytes(capture)
        val id = stableCaptureId(capture)
        val metadataFile = File(directory, "$id.capture")
        if (metadataFile.exists()) {
            val existing = read(id) ?: error("Existing raw capture record is corrupt.")
            check(existing.sameDedupeKey(capture)) {
                "Existing raw capture ID has a different provenance identity or body."
            }
            return id
        }

        val bodyFile = File(directory, "${capture.sha256}.body.gz")
        val bodyWasCreated = !bodyFile.exists()
        // Treat body + metadata publication as one admission transaction. If any
        // pre-commit step fails, remove only files created for this capture.
        try {
            if (bodyWasCreated) writeBodyAtomically(capture.body, bodyFile)
            check(readBody(bodyFile, capture.body.size).contentEquals(capture.body))
            writeAtomically(encodedMetadata, metadataFile)
            // Verify the new record fully before considering it committed; older captures are never deleted.
            check(read(id)?.sameCapture(capture) == true) {
                "Raw capture failed persisted read-back verification; older captures were preserved."
            }
            // Never evict the newly accepted capture. If it cannot fit by itself, roll it back.
            check(captureFootprint(id) <= maxStorageBytes) {
                "Raw capture exceeds the configured storage limit."
            }
            check(storageBytes() <= maxStorageBytes) {
                "Raw capture store is full; existing captures were preserved and the new capture was rolled back."
            }
        } catch (failure: Throwable) {
            if (metadataFile.exists() && !metadataFile.delete()) {
                failure.addSuppressed(IllegalStateException("Cannot roll back rejected raw capture metadata."))
            }
            if (bodyWasCreated && !hasBodyReference(capture.sha256) && bodyFile.exists() && !bodyFile.delete()) {
                failure.addSuppressed(IllegalStateException("Cannot roll back orphaned raw capture body."))
            }
            throw failure
        }
        check(storageBytes() <= maxStorageBytes) {
            "Raw capture store exceeded its configured storage limit."
        }
        check(read(id)?.sameCapture(capture) == true) { "Raw capture failed persisted read-back verification." }
        return id
    }

    @Synchronized
    override fun read(captureId: String): RawWebsiteCapture? {
        if (!captureId.matches(HASH)) return null
        val file = File(directory, "$captureId.capture")
        if (!file.isFile) return null
        return runCatching {
            val encoded = file.readBytes()
            DataInputStream(ByteArrayInputStream(encoded)).use { input ->
                require(input.readInt() == MAGIC)
                val version = input.readInt()
                require(version in LEGACY_VERSION..VERSION)
                val source: PrimarySource?
                val productId: String?
                val role: RawWebsiteCaptureRole?
                val identity: com.lotosi.app.domain.DrawIdentity?
                if (version == LEGACY_VERSION) {
                    source = null
                    productId = null
                    role = null
                    identity = null
                    require(sha256(encoded) == captureId)
                } else {
                    source = PrimarySource.valueOf(input.readUTF())
                    productId = input.readUTF()
                    role = RawWebsiteCaptureRole.valueOf(input.readUTF())
                    identity = if (input.readBoolean()) {
                        val drawId = input.readUTF()
                        val drawAt = Instant.ofEpochSecond(input.readLong(), input.readInt().toLong())
                        val drawSlot = input.readUTF()
                        com.lotosi.app.domain.DrawIdentity(requireNotNull(productId), drawId, drawAt, drawSlot)
                    } else null
                    require(isValidRawCaptureProvenance(source, productId, role, identity))
                }
                val requested = input.readUTF()
                val final = input.readUTF()
                require(
                    if (source == null) isSafeHttpsUrl(requested) && isSafeHttpsUrl(final)
                    else isApprovedRawCaptureUrl(requested, source) && isApprovedRawCaptureUrl(final, source)
                )
                val retrieved = Instant.ofEpochSecond(input.readLong(), input.readInt().toLong())
                val status = input.readInt()
                require(status in 200..299)
                val type = input.readUTF()
                require(type.length <= MAX_HEADER_VALUE)
                val digest = input.readUTF()
                require(digest.matches(HASH))
                val length = input.readInt()
                require(length in 1..MAX_BODY_BYTES)
                val headerCount = input.readInt()
                require(headerCount in 0..MAX_HEADERS)
                val headers = linkedMapOf<String, String>()
                repeat(headerCount) {
                    val key = input.readUTF()
                    val value = input.readUTF()
                    require(key.matches(Regex("[a-z0-9-]{1,64}")))
                    require(key !in SENSITIVE_HEADERS)
                    require(value.isNotBlank() && value.length <= MAX_HEADER_VALUE)
                    require(value.none { it.code == 13 || it.code == 10 })
                    require(headers.put(key, value) == null)
                }
                val metadataChecksum = if (version == VERSION) input.readUTF() else null
                require(input.read() == -1)
                if (version == VERSION) {
                    val checksumStart = encoded.size - 66 // modified-UTF length prefix + 64 ASCII hex characters
                    require(checksumStart > 0 && sha256(encoded.copyOfRange(0, checksumStart)) == metadataChecksum)
                }
                val bodyFile = File(directory, "$digest.body.gz")
                val body = readBody(bodyFile, length)
                require(sha256(body) == digest)
                if (version == VERSION) {
                    require(stableCaptureId(
                        source = source,
                        productId = productId,
                        role = role,
                        identity = identity,
                        rawSha256 = digest
                    ) == captureId)
                }
                RawWebsiteCapture(
                    requestedUrl = requested,
                    finalUrl = final,
                    retrievedAt = retrieved,
                    httpStatus = status,
                    contentType = type,
                    responseHeaders = headers,
                    body = body,
                    sha256 = digest,
                    source = source,
                    productId = productId,
                    role = role,
                    identity = identity
                )
            }
        }.getOrNull()
    }

    @Synchronized
    override fun listCaptureIds(): List<String> =
        directory.listFiles().orEmpty().filter { it.isFile && it.name.matches(CAPTURE_FILE) }
            .map { it.name.removeSuffix(".capture") }.sorted()

    /** Physical bytes of capture metadata plus unique compressed bodies. */
    @Synchronized
    override fun storageBytes(): Long = directory.listFiles().orEmpty()
        .filter { it.isFile && (it.name.matches(CAPTURE_FILE) || it.name.matches(BODY_FILE)) }
        .sumOf { it.length() }

    /** Number of unique content-addressed compressed UNPARSED body blobs. */
    @Synchronized
    override fun bodyBlobCount(): Int = directory.listFiles().orEmpty()
        .count { it.isFile && it.name.matches(BODY_FILE) }

    private fun hasBodyReference(digest: String): Boolean =
        listCaptureIds().any { id -> read(id)?.sha256 == digest }

    private fun captureFootprint(id: String): Long {
        val metadata = File(directory, "$id.capture")
        val capture = read(id) ?: return Long.MAX_VALUE
        val body = File(directory, "${capture.sha256}.body.gz")
        if (!metadata.isFile || !body.isFile) return Long.MAX_VALUE
        return metadata.length() + body.length()
    }

    private fun RawWebsiteCapture.sameDedupeKey(other: RawWebsiteCapture): Boolean =
        source == other.source && productId == other.productId && role == other.role &&
            identity == other.identity && sha256 == other.sha256 && body.contentEquals(other.body)

    private fun RawWebsiteCapture.sameCapture(other: RawWebsiteCapture): Boolean =
        sameDedupeKey(other) && requestedUrl == other.requestedUrl && finalUrl == other.finalUrl &&
            retrievedAt == other.retrievedAt && httpStatus == other.httpStatus &&
            contentType == other.contentType && responseHeaders == other.responseHeaders

    private fun stableCaptureId(capture: RawWebsiteCapture): String {
        val source = requireNotNull(capture.source)
        val productId = requireNotNull(capture.productId)
        val role = requireNotNull(capture.role)
        return stableCaptureId(source, productId, role, capture.identity, capture.sha256)
    }

    private fun stableCaptureId(
        source: PrimarySource?,
        productId: String?,
        role: RawWebsiteCaptureRole?,
        identity: com.lotosi.app.domain.DrawIdentity?,
        rawSha256: String
    ): String {
        require(isValidRawCaptureProvenance(source, productId, role, identity))
        val identityKey = identity?.let {
            "${it.drawId}|${it.drawAt.epochSecond}|${it.drawAt.nano}|${it.drawSlot}"
        }.orEmpty()
        val key = listOf(
            "LOTOSI_RAW_CAPTURE_V2",
            source!!.name,
            productId!!,
            role!!.name,
            identityKey,
            rawSha256
        ).joinToString("\u0000")
        return sha256(key.toByteArray(Charsets.UTF_8))
    }

    private fun metadataBytes(c: RawWebsiteCapture): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(MAGIC); out.writeInt(VERSION)
            out.writeUTF(requireNotNull(c.source).name)
            out.writeUTF(requireNotNull(c.productId))
            out.writeUTF(requireNotNull(c.role).name)
            out.writeBoolean(c.identity != null)
            c.identity?.let { identity ->
                out.writeUTF(identity.drawId)
                out.writeLong(identity.drawAt.epochSecond)
                out.writeInt(identity.drawAt.nano)
                out.writeUTF(identity.drawSlot)
            }
            out.writeUTF(c.requestedUrl); out.writeUTF(c.finalUrl)
            out.writeLong(c.retrievedAt.epochSecond); out.writeInt(c.retrievedAt.nano)
            out.writeInt(c.httpStatus); out.writeUTF(c.contentType.take(MAX_HEADER_VALUE))
            out.writeUTF(c.sha256); out.writeInt(c.body.size)
            out.writeInt(c.responseHeaders.size)
            c.responseHeaders.toSortedMap().forEach { (k, v) -> out.writeUTF(k); out.writeUTF(v) }
        }
        val checksum = sha256(bytes.toByteArray())
        DataOutputStream(bytes).use { out -> out.writeUTF(checksum) }
        return bytes.toByteArray()
    }

    private fun writeAtomically(bytes: ByteArray, target: File) {
        val temp = File.createTempFile(".${target.name}.", ".tmp", directory)
        try {
            FileOutputStream(temp).use { stream -> stream.write(bytes); stream.fd.sync() }
            if (!temp.renameTo(target) && !target.exists()) error("Cannot publish raw capture metadata.")
        } finally { temp.delete() }
    }

    private fun writeBodyAtomically(body: ByteArray, target: File) {
        val temp = File.createTempFile(".${target.name}.", ".tmp", directory)
        try {
            FileOutputStream(temp).use { stream ->
                val gzip = GZIPOutputStream(stream)
                gzip.write(body)
                gzip.finish()
                gzip.flush()
                stream.fd.sync()
                gzip.close()
            }
            if (!temp.renameTo(target) && !target.exists()) error("Cannot publish raw capture body.")
        } finally { temp.delete() }
    }

    private fun readBody(file: File, expected: Int): ByteArray {
        require(file.isFile)
        val output = ByteArrayOutputStream()
        GZIPInputStream(FileInputStream(file)).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= MAX_BODY_BYTES)
                output.write(buffer, 0, count)
            }
        }
        return output.toByteArray().also { require(it.size == expected) }
    }


    /** Exports every committed capture and its content-addressed body without re-encoding bytes. */
    @Synchronized
    override fun exportVerifiedFilesTo(destination: File): Int {
        require(destination.isDirectory || destination.mkdirs()) {
            "Cannot create raw-capture export directory."
        }
        val ids = listCaptureIds()
        ids.forEach { id ->
            val capture = read(id) ?: error("Raw capture failed integrity verification: $id")
            val metadata = File(directory, "$id.capture")
            val body = File(directory, "${capture.sha256}.body.gz")
            check(metadata.isFile && read(id)?.sameCapture(capture) == true)
            check(readBody(body, capture.body.size).contentEquals(capture.body))
            copyVerifiedFile(metadata, File(destination, metadata.name))
        }
        // Retain every content-addressed body, including an orphan left by a
        // process interruption before metadata commit. Orphans stay UNPARSED.
        directory.listFiles().orEmpty()
            .filter { it.isFile && it.name.matches(BODY_FILE) }
            .forEach { body ->
                val digest = body.name.removeSuffix(".body.gz")
                val raw = readCompressedBody(body)
                check(sha256(raw) == digest) {
                    "UNPARSED orphan body failed SHA-256 verification: ${body.name}"
                }
                copyVerifiedFile(body, File(destination, body.name))
            }
        return ids.size
    }

    /**
     * Imports a verified UNPARSED capture namespace. It never parses or writes
     * captures to Canonical History; IDs, metadata bytes and body bytes remain immutable.
     */
    @Synchronized
    override fun importVerifiedFilesFrom(sourceDirectory: File): Int {
        require(sourceDirectory.isDirectory) { "Incoming raw-capture directory is missing." }
        val incoming = FileRawWebsiteCaptureRepository(sourceDirectory, Long.MAX_VALUE)
        val incomingIds = incoming.listCaptureIds()
        val sourceFiles = sourceDirectory.listFiles().orEmpty()
            .filter { it.isFile && (it.name.matches(CAPTURE_FILE) || it.name.matches(BODY_FILE)) }
            .sortedBy { it.name }
        require(sourceFiles.isNotEmpty()) { "Incoming raw-capture directory has no committed capture files." }

        incomingIds.forEach { id ->
            incoming.read(id) ?: error("Incoming UNPARSED capture failed integrity verification: $id")
        }
        sourceFiles.filter { it.name.matches(BODY_FILE) }.forEach { file ->
            val digest = file.name.removeSuffix(".body.gz")
            val raw = readCompressedBody(file)
            require(sha256(raw) == digest) {
                "Incoming UNPARSED body SHA-256 mismatch: ${file.name}"
            }
        }

        ensureDirectory()
        val additionalBytes = sourceFiles.sumOf { source ->
            val existing = File(directory, source.name)
            if (existing.exists()) {
                if (source.name.matches(BODY_FILE)) {
                    val candidate = readCompressedBody(source)
                    require(readCompressedBody(existing).contentEquals(candidate)) {
                        "Immutable UNPARSED body collision: ${source.name}"
                    }
                } else {
                    require(existing.readBytes().contentEquals(source.readBytes())) {
                        "Immutable UNPARSED capture metadata collision: ${source.name}"
                    }
                }
                0L
            } else source.length()
        }
        require(storageBytes() + additionalBytes <= maxStorageBytes) {
            "Incoming UNPARSED captures exceed the configured local Raw Lake capacity."
        }

        sourceFiles.forEach { source ->
            val destination = File(directory, source.name)
            if (!destination.exists()) copyAtomically(source, destination)
        }
        incomingIds.forEach { id ->
            read(id) ?: error("Imported UNPARSED capture failed destination read-back: $id")
        }
        return incomingIds.size
    }

    private fun copyVerifiedFile(source: File, destination: File) {
        if (destination.exists()) {
            require(destination.isFile && destination.readBytes().contentEquals(source.readBytes())) {
                "Raw-capture export collision: ${source.name}"
            }
            return
        }
        copyAtomically(source, destination)
    }

    private fun copyAtomically(source: File, destination: File) {
        val parent = requireNotNull(destination.parentFile)
        val temporary = File.createTempFile(".${destination.name}.", ".tmp", parent)
        try {
            FileInputStream(source).use { input ->
                FileOutputStream(temporary).use { output ->
                    input.copyTo(output, COPY_BUFFER_BYTES)
                    output.fd.sync()
                }
            }
            if (!temporary.renameTo(destination)) {
                if (destination.exists()) {
                    require(destination.readBytes().contentEquals(source.readBytes())) {
                        "Concurrent raw-capture import collision: ${source.name}"
                    }
                } else {
                    error("Cannot publish raw-capture file: ${source.name}")
                }
            }
        } finally {
            temporary.delete()
        }
    }

    private fun readCompressedBody(file: File): ByteArray {
        require(file.isFile)
        val output = ByteArrayOutputStream()
        GZIPInputStream(FileInputStream(file)).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= MAX_BODY_BYTES)
                output.write(buffer, 0, count)
            }
        }
        return output.toByteArray()
    }

    private fun ensureDirectory() {
        if (!directory.exists() && !directory.mkdirs()) {
            error("Cannot create raw capture directory.")
        }
        require(directory.isDirectory) { "Raw capture storage path is not a directory." }
    }

    private fun isSafeHttpsUrl(value: String): Boolean = runCatching {
        val uri = java.net.URI(value)
        uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() && uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }.getOrDefault(false)

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAGIC = 0x4C4F5257
        const val LEGACY_VERSION = 1
        const val VERSION = 2
        const val DEFAULT_MAX_STORAGE_BYTES = 256L * 1024L * 1024L
        const val MAX_BODY_BYTES = 16 * 1024 * 1024
        const val MAX_HEADERS = 32
        const val MAX_HEADER_VALUE = 4096
        const val COPY_BUFFER_BYTES = 64 * 1024
        val HASH = Regex("[a-f0-9]{64}")
        val CAPTURE_FILE = Regex("[a-f0-9]{64}\\.capture")
        val BODY_FILE = Regex("[a-f0-9]{64}\\.body\\.gz")
        val SENSITIVE_HEADERS = setOf("set-cookie", "set-cookie2", "cookie", "authorization", "proxy-authorization", "www-authenticate", "proxy-authenticate")
    }
}
