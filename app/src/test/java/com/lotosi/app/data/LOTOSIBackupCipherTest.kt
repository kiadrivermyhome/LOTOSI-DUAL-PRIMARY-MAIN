package com.lotosi.app.data

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LOTOSIBackupCipherTest {
    @Test
    fun passwordMustContainAtLeastEightAsciiDigitsOnly() {
        val directory = Files.createTempDirectory("lotosi-cipher-password-policy").toFile()
        try {
            val source = File(directory, "source.zip").apply { writeText("backup-content") }
            val target = File(directory, "encrypted.lotosi")

            assertTrue(runCatching {
                LOTOSIBackupCipher.encryptFile(source, target, "1234567".toCharArray())
            }.isFailure)
            assertFalse(target.exists())

            assertTrue(runCatching {
                LOTOSIBackupCipher.encryptFile(source, target, "1234ABCD".toCharArray())
            }.isFailure)
            assertFalse(target.exists())

            LOTOSIBackupCipher.encryptFile(source, target, "12345678".toCharArray())
            assertTrue(target.isFile)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun encryptDecryptRoundTripPreservesExactArchiveBytes() {
        val directory = Files.createTempDirectory("lotosi-cipher-roundtrip").toFile()
        val password = "12345678".toCharArray()
        try {
            val originalBytes = ByteArray(512 * 1024).apply { SecureRandom().nextBytes(this) }
            val original = File(directory, "source.zip").apply { writeBytes(originalBytes) }
            val encrypted = File(directory, "LOTOSI_BACKUP.lotosi")
            val restored = File(directory, "restored.zip")

            LOTOSIBackupCipher.encryptFile(original, encrypted, password)
            assertTrue(encrypted.length() > original.length())
            assertFalse(encrypted.readBytes().contentEquals(originalBytes))

            LOTOSIBackupCipher.decryptFile(encrypted, restored, password)
            assertArrayEquals(originalBytes, restored.readBytes())
        } finally {
            password.fill('\u0000')
            directory.deleteRecursively()
        }
    }

    @Test
    fun legacyV1BackupRemainsReadable() {
        val directory = Files.createTempDirectory("lotosi-cipher-v1-compat").toFile()
        val password = "12345678".toCharArray()
        try {
            val clear = ByteArray(256 * 1024).apply { SecureRandom().nextBytes(this) }
            val source = File(directory, "legacy-source.zip").apply { writeBytes(clear) }
            val legacy = File(directory, "legacy-v1.lotosi")
            val restored = File(directory, "legacy-restored.zip")
            writeLegacyV1(source, legacy, password)

            LOTOSIBackupCipher.decryptFile(legacy, restored, password)

            assertArrayEquals(clear, restored.readBytes())
        } finally {
            password.fill('\u0000')
            directory.deleteRecursively()
        }
    }

    @Test
    fun oneHundredMiBBackupRoundTripUsesBoundedChunks() {
        val directory = Files.createTempDirectory("lotosi-cipher-100m").toFile()
        val password = "12345678".toCharArray()
        try {
            val source = File(directory, "source-100m.zip")
            val encrypted = File(directory, "encrypted-100m.lotosi")
            val restored = File(directory, "restored-100m.zip")
            val pattern = ByteArray(64 * 1024) { index -> ((index * 31) and 0xff).toByte() }

            FileOutputStream(source).use { output ->
                repeat(1600) { output.write(pattern) } // exactly 100 MiB
            }
            val originalHash = sha256(source)

            LOTOSIBackupCipher.encryptFile(source, encrypted, password)
            LOTOSIBackupCipher.decryptFile(encrypted, restored, password)

            assertEquals(100L * 1024L * 1024L, restored.length())
            assertEquals(originalHash, sha256(restored))
        } finally {
            password.fill('\u0000')
            directory.deleteRecursively()
        }
    }

    @Test
    fun wrongPasswordTamperingAndTruncationAreRejected() {
        val directory = Files.createTempDirectory("lotosi-cipher-reject").toFile()
        val password = "12345678".toCharArray()
        val wrongPassword = "87654321".toCharArray()
        try {
            val original = File(directory, "source.zip").apply {
                writeBytes(ByteArray(256 * 1024) { it.toByte() })
            }
            val encrypted = File(directory, "LOTOSI_BACKUP.lotosi")
            LOTOSIBackupCipher.encryptFile(original, encrypted, password)

            val wrongPasswordOutput = File(directory, "wrong-password.zip")
            val wrongResult = runCatching {
                LOTOSIBackupCipher.decryptFile(encrypted, wrongPasswordOutput, wrongPassword)
            }
            assertTrue(wrongResult.isFailure)
            assertFalse(wrongPasswordOutput.exists())

            val tampered = File(directory, "tampered.lotosi").apply {
                writeBytes(encrypted.readBytes().also { bytes ->
                    bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0x01).toByte()
                })
            }
            val tamperedOutput = File(directory, "tampered.zip")
            assertTrue(runCatching {
                LOTOSIBackupCipher.decryptFile(tampered, tamperedOutput, password)
            }.isFailure)
            assertFalse(tamperedOutput.exists())

            val truncated = File(directory, "truncated.lotosi").apply {
                writeBytes(encrypted.readBytes().copyOf(encrypted.length().toInt() - 8))
            }
            val truncatedOutput = File(directory, "truncated.zip")
            assertTrue(runCatching {
                LOTOSIBackupCipher.decryptFile(truncated, truncatedOutput, password)
            }.isFailure)
            assertFalse(truncatedOutput.exists())
        } finally {
            password.fill('\u0000')
            wrongPassword.fill('\\u0000')
            directory.deleteRecursively()
        }
    }

    private fun writeLegacyV1(source: File, target: File, password: CharArray) {
        val magic = byteArrayOf(0x4c, 0x4f, 0x54, 0x4f, 0x53, 0x49, 0x42, 0x4b)
        val salt = ByteArray(16).apply { SecureRandom().nextBytes(this) }
        val nonce = ByteArray(12).apply { SecureRandom().nextBytes(this) }
        val iterations = 310_000
        val header = ByteBuffer.allocate(41)
            .put(magic)
            .put(1.toByte())
            .putInt(iterations)
            .put(salt)
            .put(nonce)
            .array()
        val specification = PBEKeySpec(password, salt, iterations, 256)
        val keyBytes = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(specification).encoded
        } finally {
            specification.clearPassword()
        }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(header)
            val encrypted = cipher.doFinal(FileInputStream(source).use { it.readBytes() })
            FileOutputStream(target).use { output ->
                output.write(header)
                output.write(encrypted)
            }
            encrypted.fill(0)
        } finally {
            keyBytes.fill(0)
            salt.fill(0)
            nonce.fill(0)
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
