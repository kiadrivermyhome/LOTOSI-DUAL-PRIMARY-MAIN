package com.lotosi.app.data

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** AES-256-GCM envelope for the complete LOTOSI backup archive. */
object LOTOSIBackupCipher {
    private val MAGIC = byteArrayOf(0x4c, 0x4f, 0x54, 0x4f, 0x53, 0x49, 0x42, 0x4b)
    private const val FORMAT_VERSION: Byte = 1
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val KEY_BITS = 256
    private const val PBKDF2_ITERATIONS = 310_000
    private const val MIN_ACCEPTED_ITERATIONS = 100_000
    private const val MAX_ACCEPTED_ITERATIONS = 1_000_000
    private const val MIN_PASSWORD_DIGITS = 8
    private const val MAX_PASSWORD_DIGITS = 128
    private const val HEADER_BYTES = 8 + 1 + 4 + SALT_BYTES + NONCE_BYTES
    private const val COPY_BUFFER_BYTES = 64 * 1024

    fun encryptFile(source: File, destination: File, password: CharArray): Long {
        validatePassword(password)
        require(source.isFile && source.canRead()) { "Không đọc được dữ liệu cần sao lưu." }
        require(!destination.exists()) { "Tệp mã hóa tạm đã tồn tại." }
        destination.parentFile?.let { parent ->
            require(parent.isDirectory || parent.mkdirs()) { "Không tạo được vùng sao lưu tạm." }
        }
        try {
            FileOutputStream(destination).use { output ->
                FileInputStream(source).use { input ->
                    encrypt(input, output, password)
                    output.fd.sync()
                }
            }
            check(destination.isFile && destination.length() > HEADER_BYTES.toLong()) {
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
                    val key = deriveKey(password, parsed.salt, parsed.iterations)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, parsed.nonce))
                    cipher.updateAAD(header)

                    FileOutputStream(destination).use { output ->
                        val buffer = ByteArray(COPY_BUFFER_BYTES)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            val plain = cipher.update(buffer, 0, read)
                            if (plain != null && plain.isNotEmpty()) output.write(plain)
                        }
                        val finalBytes = cipher.doFinal()
                        if (finalBytes.isNotEmpty()) output.write(finalBytes)
                        output.fd.sync()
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
            if (error is AEADBadTagException) {
                throw IllegalArgumentException(
                    "Mật khẩu sai hoặc tệp sao lưu đã bị thay đổi.",
                    error
                )
            }
            throw error
        }
    }

    private fun encrypt(inputSource: FileInputStream, destination: OutputStream, password: CharArray) {
        val salt = ByteArray(SALT_BYTES)
        val nonce = ByteArray(NONCE_BYTES)
        SecureRandom().apply {
            nextBytes(salt)
            nextBytes(nonce)
        }
        val header = ByteBuffer.allocate(HEADER_BYTES)
            .put(MAGIC)
            .put(FORMAT_VERSION)
            .putInt(PBKDF2_ITERATIONS)
            .put(salt)
            .put(nonce)
            .array()
        try {
            val key = deriveKey(password, salt, PBKDF2_ITERATIONS)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(header)

            val output = BufferedOutputStream(destination)
            output.write(header)
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val read = inputSource.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                val encrypted = cipher.update(buffer, 0, read)
                if (encrypted != null && encrypted.isNotEmpty()) output.write(encrypted)
            }
            val finalBytes = cipher.doFinal()
            if (finalBytes.isNotEmpty()) output.write(finalBytes)
            output.flush()
        } finally {
            Arrays.fill(salt, 0)
            Arrays.fill(nonce, 0)
            Arrays.fill(header, 0)
        }
    }

    private fun parseHeader(header: ByteArray): Header {
        require(header.size == HEADER_BYTES) { "Tệp sao lưu bị thiếu phần đầu mã hóa." }
        val buffer = ByteBuffer.wrap(header)
        val magic = ByteArray(MAGIC.size)
        buffer.get(magic)
        require(magic.contentEquals(MAGIC)) { "Tệp không phải bản sao lưu LOTOSI đã mã hóa." }
        require(buffer.get() == FORMAT_VERSION) { "Phiên bản mã hóa bản sao lưu không được hỗ trợ." }
        val iterations = buffer.int
        require(iterations in MIN_ACCEPTED_ITERATIONS..MAX_ACCEPTED_ITERATIONS) {
            "Thông số mã hóa bản sao lưu không hợp lệ."
        }
        val salt = ByteArray(SALT_BYTES)
        buffer.get(salt)
        val nonce = ByteArray(NONCE_BYTES)
        buffer.get(nonce)
        Arrays.fill(magic, 0)
        return Header(iterations, salt, nonce)
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val specification = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            val keyBytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(specification).encoded
            try {
                SecretKeySpec(keyBytes, "AES")
            } finally {
                Arrays.fill(keyBytes, 0)
            }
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
        val iterations: Int,
        val salt: ByteArray,
        val nonce: ByteArray
    )
}
