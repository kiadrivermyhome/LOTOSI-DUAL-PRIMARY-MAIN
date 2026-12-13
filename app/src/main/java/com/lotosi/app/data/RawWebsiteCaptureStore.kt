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
}

class FileRawWebsiteCaptureRepository(private val directory: File) : RawWebsiteCaptureStore {
    override fun append(capture: RawWebsiteCapture): String {
        require(isSafeHttpsUrl(capture.requestedUrl) && isSafeHttpsUrl(capture.finalUrl))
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
        val id = sha256(metadataBytes(capture))
        val metadataFile = File(directory, "$id.capture")
        if (metadataFile.exists()) {
            check(read(id)?.sameCapture(capture) == true) { "Existing raw capture ID contains different or corrupt data." }
            return id
        }
        val bodyFile = File(directory, "${capture.sha256}.body.gz")
        if (!bodyFile.exists()) writeBodyAtomically(capture.body, bodyFile)
        check(readBody(bodyFile, capture.body.size).contentEquals(capture.body))
        writeAtomically(metadataBytes(capture), metadataFile)
        check(read(id)?.sameCapture(capture) == true) { "Raw capture failed persisted read-back verification." }
        return id
    }

    override fun read(captureId: String): RawWebsiteCapture? {
        if (!captureId.matches(HASH)) return null
        val file = File(directory, "$captureId.capture")
        if (!file.isFile) return null
        return runCatching {
            val encoded = file.readBytes()
            require(sha256(encoded) == captureId)
            DataInputStream(ByteArrayInputStream(encoded)).use { input ->
                require(input.readInt() == MAGIC && input.readInt() == VERSION)
                val requested = input.readUTF()
                val final = input.readUTF()
                require(isSafeHttpsUrl(requested) && isSafeHttpsUrl(final))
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
                require(input.read() == -1)
                val bodyFile = File(directory, "$digest.body.gz")
                val body = readBody(bodyFile, length)
                require(sha256(body) == digest)
                RawWebsiteCapture(requested, final, retrieved, status, type, headers, body, digest)
            }
        }.getOrNull()
    }

    override fun listCaptureIds(): List<String> =
        directory.listFiles().orEmpty().filter { it.isFile && it.name.matches(CAPTURE_FILE) }
            .map { it.name.removeSuffix(".capture") }.sorted()

    private fun RawWebsiteCapture.sameCapture(other: RawWebsiteCapture): Boolean =
        requestedUrl == other.requestedUrl && finalUrl == other.finalUrl &&
            retrievedAt == other.retrievedAt && httpStatus == other.httpStatus &&
            contentType == other.contentType && responseHeaders == other.responseHeaders &&
            body.contentEquals(other.body) && sha256 == other.sha256

    private fun metadataBytes(c: RawWebsiteCapture): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(MAGIC); out.writeInt(VERSION)
            out.writeUTF(c.requestedUrl); out.writeUTF(c.finalUrl)
            out.writeLong(c.retrievedAt.epochSecond); out.writeInt(c.retrievedAt.nano)
            out.writeInt(c.httpStatus); out.writeUTF(c.contentType.take(MAX_HEADER_VALUE))
            out.writeUTF(c.sha256); out.writeInt(c.body.size)
            out.writeInt(c.responseHeaders.size)
            c.responseHeaders.toSortedMap().forEach { (k, v) -> out.writeUTF(k); out.writeUTF(v) }
        }
        return bytes.toByteArray()
    }

    private fun writeAtomically(bytes: ByteArray, target: File) {
        val temp = File.createTempFile(".${target.name}.", ".tmp", directory)
        try {
            FileOutputStream(temp).use { stream -> stream.write(bytes); stream.fd.sync() }
            if (!temp.renameTo(target)) {
                if (!target.exists()) error("Cannot publish raw capture metadata.")
            }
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
        const val VERSION = 1
        const val MAX_BODY_BYTES = 16 * 1024 * 1024
        const val MAX_HEADERS = 32
        const val MAX_HEADER_VALUE = 4096
        val HASH = Regex("[a-f0-9]{64}")
        val CAPTURE_FILE = Regex("[a-f0-9]{64}\\.capture")
        val SENSITIVE_HEADERS = setOf("set-cookie", "set-cookie2", "cookie", "authorization", "proxy-authorization", "www-authenticate", "proxy-authenticate")
    }
}
