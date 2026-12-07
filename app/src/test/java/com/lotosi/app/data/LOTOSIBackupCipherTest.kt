package com.lotosi.app.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.SecureRandom

class LOTOSIBackupCipherTest {
    @Test
    fun passwordMustContainAtLeastEightAsciiDigitsOnly() {
        val directory = Files.createTempDirectory("lotosi-cipher-password-policy").toFile()
        try {
            val source = File(directory, "source.zip").apply { writeText("backup-content") }
            val target = File(directory, "encrypted.lotosi")

            val tooShort = runCatching {
                LOTOSIBackupCipher.encryptFile(source, target, "1234567".toCharArray())
            }
            assertTrue(tooShort.isFailure)
            assertFalse(target.exists())

            val containsLetters = runCatching {
                LOTOSIBackupCipher.encryptFile(source, target, "1234ABCD".toCharArray())
            }
            assertTrue(containsLetters.isFailure)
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
            val random = SecureRandom()
            val originalBytes = ByteArray(512 * 1024).apply { random.nextBytes(this) }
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
    fun wrongPasswordAndTamperedCiphertextAreRejectedAndPartialPlaintextIsDeleted() {
        val directory = Files.createTempDirectory("lotosi-cipher-reject").toFile()
        val password = "12345678".toCharArray()
        val wrongPassword = "87654321".toCharArray()
        try {
            val original = File(directory, "source.zip").apply {
                writeBytes(ByteArray(4096) { it.toByte() })
            }
            val encrypted = File(directory, "LOTOSI_BACKUP.lotosi")
            LOTOSIBackupCipher.encryptFile(original, encrypted, password)

            val wrongPasswordOutput = File(directory, "wrong-password.zip")
            val wrongResult = runCatching {
                LOTOSIBackupCipher.decryptFile(encrypted, wrongPasswordOutput, wrongPassword)
            }
            assertTrue(wrongResult.isFailure)
            assertTrue(wrongResult.exceptionOrNull()?.message.orEmpty().contains("Mật khẩu sai"))
            assertFalse(wrongPasswordOutput.exists())

            val tampered = File(directory, "tampered.lotosi").apply {
                writeBytes(encrypted.readBytes().also { bytes ->
                    bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0x01).toByte()
                })
            }
            val tamperedOutput = File(directory, "tampered.zip")
            val tamperedResult = runCatching {
                LOTOSIBackupCipher.decryptFile(tampered, tamperedOutput, password)
            }
            assertTrue(tamperedResult.isFailure)
            assertFalse(tamperedOutput.exists())
        } finally {
            password.fill('\u0000')
            wrongPassword.fill('\u0000')
            directory.deleteRecursively()
        }
    }
}
