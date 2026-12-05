package com.lotosi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipFile

class LOTOSIBackupArchiveBuilderTest {
    @Test
    fun archiveContainsEveryInputAndManifestHashesExactArchivedBytes() {
        val directory = Files.createTempDirectory("lotosi-backup-test").toFile()
        try {
            val database = File(directory, "history.db").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4, 5))
            }
            val evidence = File(directory, "evidence.bin").apply {
                writeText("immutable evidence")
            }
            val archive = File(directory, "backup.zip")

            val summary = LOTOSIBackupArchiveBuilder().build(
                outputFile = archive,
                metadata = LOTOSIBackupArchiveMetadata(
                    createdAtUtc = "2026-12-05T14:30:00Z",
                    appVersionName = "1.0.1",
                    appVersionCode = 2L
                ),
                sourceFiles = listOf(
                    LOTOSIBackupSourceFile("database/history.db", database),
                    LOTOSIBackupSourceFile("app_files/evidence/evidence.bin", evidence)
                )
            )

            assertEquals(2, summary.fileCount)
            assertTrue(summary.archiveBytes > summary.contentBytes)
            ZipFile(archive).use { zip ->
                assertEquals(3, zip.size())
                val manifest = zip.getInputStream(zip.getEntry("backup-manifest.json"))
                    .bufferedReader().use { it.readText() }
                assertTrue(manifest.contains("\"format\": \"LOTOSI_BACKUP\""))
                listOf("database/history.db", "app_files/evidence/evidence.bin").forEach { path ->
                    assertTrue(manifest.contains("\"path\": \"$path\""))
                    val bytes = zip.getInputStream(zip.getEntry(path)).use { it.readBytes() }
                    val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
                        .joinToString("") { "%02x".format(it) }
                    assertTrue(manifest.contains("\"sha256\": \"$hash\""))
                }
            }
            assertEquals(64, summary.archiveSha256.length)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun unsafeAndDuplicatePathsAreRejectedWithoutCreatingArchive() {
        val directory = Files.createTempDirectory("lotosi-backup-path-test").toFile()
        try {
            val source = File(directory, "data.bin").apply { writeText("data") }
            val output = File(directory, "unsafe.zip")
            val builder = LOTOSIBackupArchiveBuilder()
            val metadata = LOTOSIBackupArchiveMetadata("2026-12-05T00:00:00Z", "1.0.1", 2L)

            val traversalRejected = runCatching {
                builder.build(output, metadata, listOf(LOTOSIBackupSourceFile("../outside", source)))
            }.isFailure
            assertTrue(traversalRejected)
            assertFalse(output.exists())

            val duplicateRejected = runCatching {
                builder.build(
                    output,
                    metadata,
                    listOf(
                        LOTOSIBackupSourceFile("data.bin", source),
                        LOTOSIBackupSourceFile("data.bin", source)
                    )
                )
            }.isFailure
            assertTrue(duplicateRejected)
            assertFalse(output.exists())
        } finally {
            directory.deleteRecursively()
        }
    }
}
