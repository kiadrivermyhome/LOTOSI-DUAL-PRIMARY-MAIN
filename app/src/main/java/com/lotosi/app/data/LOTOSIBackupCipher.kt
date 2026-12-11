package com.lotosi.app.data

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.modes.GCMBlockCipher
import org.bouncycastle.crypto.modes.GCMModeCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter

/**
 * V1 remains readable for existing device backups. New V2 backups use
 * independent AES-256-GCM authenticated records capped at 64 KiB, plus an
 * authenticated terminal record. Both encrypt and decrypt remain bounded
 * in memory on Android's Conscrypt-based runtime.
 */
object LOTOSIBackupCipher {
    private val MAGIC = byteArrayOf(0x4c, 0x4f, 0x54, 0x4f, 0x53, 0x49, 0x42, 0x4b)
    private const val LEGACY_FORMAT_VERSION: Byte = 1
    private const val CURRENT_FORMAT_VERSION: Byte = 2
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16
    private const val TAG_BITS = TAG_BYTES * 8
    private const val KEY_BITS = 256
    private const val PBKDF2_ITERATIONS = 310_000
    private const val MIN_ACCEPTED_ITERATIONS = 100_000
    private const val MAX_ACCEPTED_ITERATIONS = 1_000_000
    private const val MIN_PASSWORD_DIGITS = 8
    private const val MAX_PASSWORD_DIGITS = 128
    private const val HEADER_BYTES = 8 + 1 + 4 + SALT_BYTES + NONCE_BYTES
    private const val CHUNK_BYTES = 64 * 1024
    private const val MAX_CHUNKS = 16_384
    private const val FOOTER_MARKER = 0x454e4421

    fun encryptFile(source: File, destination: File, password: CharArray): Long {
        validatePassword(password)
        require(source.isFile && source.canRead()) { "Không đọc được dữ liệu cần sao lưu." }
        require(!destination.exists()) { "Tệp mã hóa tạm đã tồn tại." }
        destination.parentFile?.let { parent ->
            require(parent.isDirectory || parent.mkdirs()) { "Không tạo được vùng sao lưu tạm." }
        }
        try {
            FileOutputStream(destination).use { rawOutput ->
                FileInputStream(source).use { input -> encryptV2(input, rawOutput, password) }
                rawOutput.fd.sync()
            }
            check(destination.isFile && destination.length() > HEADER_BYTES + TAG_BYTES) {
                "Không tạo được tệp sao lưu đã mã hóa."
            }
            return destination.length()
        } catch (error: Throwable) {
            destination.delete()
            throw error
        }
    }

    fun decryptFile(source: File, destination: File, password: CharArray): Long {
        validatePassword(password)
        require(source.isFile && source.canRead()) { "Không đọc được tệp sao lưu." }
        require(!destination.exists()) { "Tệp giải mã tạm đã tồn tại." }
        destination.parentFile?.let { parent ->
            require(parent.isDirectory || parent.mkdirs()) { "Không tạo được vùng phục hồi tạm." }
        }
        try {
            DataInputStream(BufferedInputStream(FileInputStream(source))).use { input ->
                val header = ByteArray(HEADER_BYTES)
                input.readFully(header)
                val parsed = parseHeader(header)
                try {
                    val keyBytes = deriveKey(password, parsed.salt, parsed.iterations)
                    try {
                        FileOutputStream(destination).use { rawOutput ->
                            val output = BufferedOutputStream(rawOutput)
                            when (parsed.formatVersion) {
                                LEGACY_FORMAT_VERSION ->
                                    decryptLegacyV1(input, output, header, parsed.nonce, keyBytes)
                                CURRENT_FORMAT_VERSION ->
                                    decryptV2(input, output, header, parsed.nonce, keyBytes)
                                else -> error("Phiên bản mã hóa bản sao lưu chưa được hỗ trợ.")
                            }
                            output.flush()
                            rawOutput.fd.sync()
                        }
                    } finally {
                        Arrays.fill(keyBytes, 0)
                    }
                } finally {
                    Arrays.fill(parsed.salt, 0)
                    Arrays.fill(parsed.nonce, 0)
                    Arrays.fill(header, 0)
                }
            }
            check(destination.isFile) { "Không tạo được dữ liệu phục hồi tạm." }
            return destination.length()
        } catch (error: Throwable) {
            destination.delete()
            if (error is InvalidCipherTextException || error is AEADBadTagException) {
                val message = "Mật khẩu sai hoặc tệp sao lưu đã bị thay đổi."
                val authenticationError = AEADBadTagException(message)
                authenticationError.initCause(error)
                throw IllegalArgumentException(message, authenticationError)
            }
            throw error
        }
    }

    private fun encryptV2(input: InputStream, destination: OutputStream, password: CharArray) {
        val salt = ByteArray(SALT_BYTES)
        val baseNonce = ByteArray(NONCE_BYTES)
        SecureRandom().apply {
            nextBytes(salt)
            nextBytes(baseNonce)
        }
        val header = createHeader(CURRENT_FORMAT_VERSION, salt, baseNonce)
        val keyBytes = deriveKey(password, salt, PBKDF2_ITERATIONS)
        try {
            val output = DataOutputStream(BufferedOutputStream(destination))
            output.write(header)
            val plainBuffer = ByteArray(CHUNK_BYTES)
            var sequence = 0
            var totalBytes = 0L

            while (true) {
                val read = readChunk(input, plainBuffer)
                if (read < 0) break
                check(sequence < MAX_CHUNKS) { "Bản sao lưu vượt số khối mã hóa an toàn." }

                val nonce = nonceForSequence(baseNonce, sequence)
                val aad = frameAssociatedData(header, sequence, read)
                val cipher = newGcmCipher()
                cipher.init(true, AEADParameters(KeyParameter(keyBytes), TAG_BITS, nonce, aad))
                val encrypted = ByteArray(cipher.getOutputSize(read))
                val processed = cipher.processBytes(plainBuffer, 0, read, encrypted, 0)
                val finalized = cipher.doFinal(encrypted, processed)
                val encryptedSize = processed + finalized

                output.writeInt(sequence)
                output.writeInt(read)
                output.write(encrypted, 0, encryptedSize)

                Arrays.fill(nonce, 0)
                Arrays.fill(aad, 0)
                Arrays.fill(encrypted, 0)
                Arrays.fill(plainBuffer, 0, read, 0.toByte())
                totalBytes += read
                sequence += 1
            }

            // Authenticated terminator detects truncation at a complete frame boundary.
            val footerNonce = nonceForSequence(baseNonce, sequence)
            val footerAad = footerAssociatedData(header, sequence, totalBytes)
            val footerCipher = newGcmCipher()
            footerCipher.init(
                true,
                AEADParameters(KeyParameter(keyBytes), TAG_BITS, footerNonce, footerAad)
            )
            val footer = ByteArray(footerCipher.getOutputSize(0))
            val footerSize = footerCipher.doFinal(footer, 0)
            check(footerSize == TAG_BYTES) { "Không tạo được mã xác thực kết thúc backup." }
            output.writeInt(sequence)
            output.writeInt(0)
            output.write(footer, 0, footerSize)
            output.flush()

            Arrays.fill(plainBuffer, 0)
            Arrays.fill(footerNonce, 0)
            Arrays.fill(footerAad, 0)
            Arrays.fill(footer, 0)
        } finally {
            Arrays.fill(keyBytes, 0)
            Arrays.fill(salt, 0)
            Arrays.fill(baseNonce, 0)
            Arrays.fill(header, 0)
        }
    }

    /**
     * The V1 format encrypts the whole ZIP in one GCM message. BC's lightweight
     * cipher exposes authenticated streaming updates; bytes are only written
     * to the private temporary file, which is deleted unless doFinal succeeds.
     */
    private fun decryptLegacyV1(
        input: InputStream,
        destination: OutputStream,
        header: ByteArray,
        nonce: ByteArray,
        keyBytes: ByteArray
    ) {
        val cipher = newGcmCipher()
        cipher.init(false, AEADParameters(KeyParameter(keyBytes), TAG_BITS, nonce, header))
        val encryptedBuffer = ByteArray(CHUNK_BYTES)
        val plainBuffer = ByteArray(CHUNK_BYTES + TAG_BYTES + 32)
        while (true) {
            val read = input.read(encryptedBuffer)
            if (read < 0) break
            if (read == 0) continue
            val produced = cipher.processBytes(encryptedBuffer, 0, read, plainBuffer, 0)
            if (produced > 0) destination.write(plainBuffer, 0, produced)
            Arrays.fill(plainBuffer, 0, produced, 0.toByte())
        }
        val finalBytes = cipher.doFinal(plainBuffer, 0)
        if (finalBytes > 0) destination.write(plainBuffer, 0, finalBytes)
        Arrays.fill(encryptedBuffer, 0)
        Arrays.fill(plainBuffer, 0)
    }

    private fun decryptV2(
        input: DataInputStream,
        destination: OutputStream,
        header: ByteArray,
        baseNonce: ByteArray,
        keyBytes: ByteArray
    ) {
        val encryptedBuffer = ByteArray(CHUNK_BYTES + TAG_BYTES)
        val plainBuffer = ByteArray(CHUNK_BYTES + TAG_BYTES)
        var expectedSequence = 0
        var totalBytes = 0L
        var authenticatedFooterSeen = false

        while (!authenticatedFooterSeen) {
            val sequence = try {
                input.readInt()
            } catch (error: EOFException) {
                throw EOFException("Tệp backup bị cắt trước bản ghi kết thúc đã xác thực.")
            }
            val plainLength = input.readInt()
            check(sequence == expectedSequence) {
                "Bản sao lưu bị đảo thứ tự hoặc thiếu khối dữ liệu."
            }
            val nonce = nonceForSequence(baseNonce, sequence)

            if (plainLength == 0) {
                val footer = ByteArray(TAG_BYTES)
                input.readFully(footer)
                val aad = footerAssociatedData(header, sequence, totalBytes)
                val cipher = newGcmCipher()
                cipher.init(false, AEADParameters(KeyParameter(keyBytes), TAG_BITS, nonce, aad))
                val processed = cipher.processBytes(footer, 0, footer.size, plainBuffer, 0)
                val finalized = cipher.doFinal(plainBuffer, processed)
                check(processed + finalized == 0) { "Bản ghi kết thúc backup không hợp lệ." }
                check(input.read() == -1) {
                    "Bản sao lưu có dữ liệu thừa sau bản ghi kết thúc."
                }
                Arrays.fill(footer, 0)
                Arrays.fill(aad, 0)
                authenticatedFooterSeen = true
            } else {
                check(plainLength in 1..CHUNK_BYTES) {
                    "Kích thước khối backup không hợp lệ."
                }
                check(expectedSequence < MAX_CHUNKS) {
                    "Bản sao lưu vượt số khối mã hóa an toàn."
                }
                input.readFully(encryptedBuffer, 0, plainLength + TAG_BYTES)
                val aad = frameAssociatedData(header, sequence, plainLength)
                val cipher = newGcmCipher()
                cipher.init(false, AEADParameters(KeyParameter(keyBytes), TAG_BITS, nonce, aad))
                val processed = cipher.processBytes(
                    encryptedBuffer, 0, plainLength + TAG_BYTES, plainBuffer, 0
                )
                val finalized = cipher.doFinal(plainBuffer, processed)
                val plainCount = processed + finalized
                check(plainCount == plainLength) { "Kích thước khối sau giải mã không khớp." }
                destination.write(plainBuffer, 0, plainCount)
                totalBytes += plainCount
                expectedSequence += 1
                Arrays.fill(plainBuffer, 0, plainCount, 0.toByte())
                Arrays.fill(encryptedBuffer, 0, plainLength + TAG_BYTES, 0.toByte())
                Arrays.fill(aad, 0)
            }
            Arrays.fill(nonce, 0)
        }

        Arrays.fill(encryptedBuffer, 0)
        Arrays.fill(plainBuffer, 0)
    }

    private fun readChunk(input: InputStream, buffer: ByteArray): Int {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) return if (offset == 0) -1 else offset
            if (read > 0) offset += read
        }
        return offset
    }

    private fun newGcmCipher(): GCMModeCipher =
        GCMBlockCipher.newInstance(AESEngine.newInstance())

    private fun createHeader(version: Byte, salt: ByteArray, nonce: ByteArray): ByteArray =
        ByteBuffer.allocate(HEADER_BYTES)
            .put(MAGIC)
            .put(version)
            .putInt(PBKDF2_ITERATIONS)
            .put(salt)
            .put(nonce)
            .array()

    private fun frameAssociatedData(header: ByteArray, sequence: Int, plainLength: Int): ByteArray =
        ByteBuffer.allocate(header.size + 8)
            .put(header)
            .putInt(sequence)
            .putInt(plainLength)
            .array()

    private fun footerAssociatedData(
        header: ByteArray,
        sequence: Int,
        totalBytes: Long
    ): ByteArray = ByteBuffer.allocate(header.size + 20)
        .put(header)
        .putInt(sequence)
        .putInt(0)
        .putLong(totalBytes)
        .putInt(FOOTER_MARKER)
        .array()

    private fun nonceForSequence(baseNonce: ByteArray, sequence: Int): ByteArray {
        require(sequence >= 0)
        return baseNonce.copyOf().also { nonce ->
            ByteBuffer.wrap(nonce, NONCE_BYTES - 8, 8).putLong(sequence.toLong())
        }
    }

    private fun parseHeader(header: ByteArray): Header {
        require(header.size == HEADER_BYTES) { "Tệp sao lưu bị thiếu phần đầu mã hóa." }
        val buffer = ByteBuffer.wrap(header)
        val magic = ByteArray(MAGIC.size)
        buffer.get(magic)
        require(magic.contentEquals(MAGIC)) {
            "Tệp không phải bản sao lưu LOTOSI đã mã hóa."
        }
        val version = buffer.get()
        require(version == LEGACY_FORMAT_VERSION || version == CURRENT_FORMAT_VERSION) {
            "Phiên bản mã hóa bản sao lưu chưa được hỗ trợ."
        }
        val iterations = buffer.int
        require(iterations in MIN_ACCEPTED_ITERATIONS..MAX_ACCEPTED_ITERATIONS) {
            "Thông số mã hóa bản sao lưu không hợp lệ."
        }
        val salt = ByteArray(SALT_BYTES)
        buffer.get(salt)
        val nonce = ByteArray(NONCE_BYTES)
        buffer.get(nonce)
        Arrays.fill(magic, 0)
        return Header(version, iterations, salt, nonce)
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val specification = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(specification).encoded
        } finally {
            specification.clearPassword()
        }
    }

    private fun validatePassword(password: CharArray) {
        require(
            password.size in MIN_PASSWORD_DIGITS..MAX_PASSWORD_DIGITS &&
                password.all { it in '0'..'9' }
        ) {
            "Mật khẩu phải có ít nhất 8 chữ số và chỉ dùng các số từ 0 đến 9."
        }
    }

    private data class Header(
        val formatVersion: Byte,
        val iterations: Int,
        val salt: ByteArray,
        val nonce: ByteArray
    )
}
