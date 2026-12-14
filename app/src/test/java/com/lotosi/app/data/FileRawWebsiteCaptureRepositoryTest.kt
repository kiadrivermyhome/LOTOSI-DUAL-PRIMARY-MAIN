package com.lotosi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class FileRawWebsiteCaptureRepositoryTest {
    @Test fun persistsAndReadsBackExactRawResponse() {
        val root = Files.createTempDirectory("lotosi-raw-capture").toFile()
        try {
            val body = "<html>raw fixture</html>".toByteArray()
            val capture = sample(body)
            val store = FileRawWebsiteCaptureRepository(root)
            val id = store.append(capture)
            val restored = store.read(id)
            assertNotNull(restored)
            assertEquals(capture.requestedUrl, restored!!.requestedUrl)
            assertEquals(capture.finalUrl, restored.finalUrl)
            assertEquals(capture.sha256, restored.sha256)
            assertTrue(capture.body.contentEquals(restored.body))
            assertEquals(listOf(id), store.listCaptureIds())
        } finally { root.deleteRecursively() }
    }

    @Test fun identicalCaptureIsIdempotentAndDoesNotDuplicateMetadata() {
        val root = Files.createTempDirectory("lotosi-raw-capture").toFile()
        try {
            val capture = sample("same".toByteArray())
            val store = FileRawWebsiteCaptureRepository(root)
            val first = store.append(capture)
            val second = store.append(capture)
            assertEquals(first, second)
            assertEquals(1, store.listCaptureIds().size)
        } finally { root.deleteRecursively() }
    }

    @Test fun corruptOrMissingBodyFailsClosed() {
        val root = Files.createTempDirectory("lotosi-raw-capture").toFile()
        try {
            val capture = sample("body".toByteArray())
            val store = FileRawWebsiteCaptureRepository(root)
            val id = store.append(capture)
            File(root, "${capture.sha256}.body.gz").writeBytes(byteArrayOf(1, 2, 3))
            assertNull(store.read(id))
        } finally { root.deleteRecursively() }
    }


    @Test fun rejectsNonHttpsCaptureUrls() {
        val root = Files.createTempDirectory("lotosi-raw-capture").toFile()
        try {
            val valid = sample("body".toByteArray())
            val invalid = valid.copy(requestedUrl = "http://example.org/request")
            try {
                FileRawWebsiteCaptureRepository(root).append(invalid)
                fail("Non-HTTPS raw capture must be rejected.")
            } catch (_: IllegalArgumentException) {
                assertTrue(root.listFiles().orEmpty().isEmpty())
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun concurrentIdenticalAppendsRemainReadableAndIdempotent() {
        val root = Files.createTempDirectory("lotosi-raw-capture").toFile()
        val pool = Executors.newFixedThreadPool(8)
        try {
            val capture = sample("concurrent-body".toByteArray())
            val store = FileRawWebsiteCaptureRepository(root)
            val tasks = (1..24).map { pool.submit<String> { store.append(capture) } }
            val ids = tasks.map { it.get(10, TimeUnit.SECONDS) }.toSet()
            assertEquals(1, ids.size)
            val id = ids.single()
            assertNotNull(store.read(id))
            assertEquals(listOf(id), store.listCaptureIds())
        } finally {
            pool.shutdownNow()
            root.deleteRecursively()
        }
    }


    @Test fun rejectsNewCaptureAtCapacityWithoutEvictingOlderUnparsedData() {
        val root = Files.createTempDirectory("lotosi-raw-append-only").toFile()
        try {
            val store = FileRawWebsiteCaptureRepository(root, maxStorageBytes = 1_800L)
            val oldBody = ByteArray(1_024).also { java.util.Random(1).nextBytes(it) }
            val newBody = ByteArray(1_024).also { java.util.Random(2).nextBytes(it) }
            val oldCapture = sample(oldBody).copy(retrievedAt = Instant.parse("2026-12-01T00:00:00Z"))
            val newCapture = sample(newBody).copy(retrievedAt = Instant.parse("2026-12-14T00:00:00Z"))

            val oldId = store.append(oldCapture)
            assertNotNull(store.read(oldId))
            val result = runCatching { store.append(newCapture) }

            assertTrue(result.isFailure)
            assertNotNull(store.read(oldId))
            assertEquals(listOf(oldId), store.listCaptureIds())
            assertTrue(store.storageBytes() <= 1_800L)
        } finally { root.deleteRecursively() }
    }

    @Test fun sharedCompressedBodySurvivesEvictionWhileAnotherCaptureReferencesIt() {
        val root = Files.createTempDirectory("lotosi-raw-shared").toFile()
        try {
            val body = "shared immutable raw response".toByteArray()
            val store = FileRawWebsiteCaptureRepository(root)
            val older = sample(body).copy(retrievedAt = Instant.parse("2026-12-01T00:00:00Z"))
            val newer = older.copy(retrievedAt = Instant.parse("2026-12-02T00:00:00Z"))
            val oldId = store.append(older)
            val newId = store.append(newer)

            // The same compressed body is deduplicated and remains readable for the newer metadata.
            assertNotNull(store.read(oldId))
            assertNotNull(store.read(newId))
            assertEquals(1, root.listFiles().orEmpty().count { it.name.endsWith(".body.gz") })
        } finally { root.deleteRecursively() }
    }

    @Test fun oversizedNewCaptureIsRejectedWithoutEvictingExistingData() {
        val root = Files.createTempDirectory("lotosi-raw-rollback").toFile()
        try {
            val store = FileRawWebsiteCaptureRepository(root, maxStorageBytes = 1_000L)
            val existing = sample("keep-this-record".toByteArray())
                .copy(retrievedAt = Instant.parse("2026-12-01T00:00:00Z"))
            val existingId = store.append(existing)
            val oversizedBody = ByteArray(2_048).also { java.util.Random(99).nextBytes(it) }
            try {
                store.append(sample(oversizedBody).copy(
                    retrievedAt = Instant.parse("2026-12-14T00:00:00Z")
                ))
                fail("Oversized raw capture must be rejected.")
            } catch (_: IllegalStateException) {
                assertNotNull(store.read(existingId))
                assertEquals(listOf(existingId), store.listCaptureIds())
                assertTrue(store.storageBytes() <= 1_000L)
            }
        } finally { root.deleteRecursively() }
    }

    private fun sample(body: ByteArray): RawWebsiteCapture {
        val sha = MessageDigest.getInstance("SHA-256").digest(body)
            .joinToString("") { "%02x".format(it) }
        return RawWebsiteCapture(
            "https://example.org/request", "https://example.org/final",
            Instant.parse("2026-12-13T02:00:00Z"), 200, "text/html",
            mapOf("content-type" to "text/html"), body, sha
        )
    }

    @Test
    fun exportsAndImportsUnparsedCapturesLosslesslyAndIdempotently() {
        val sourceDirectory = Files.createTempDirectory("lotosi-raw-source").toFile()
        val destinationDirectory = Files.createTempDirectory("lotosi-raw-destination").toFile()
        val exportDirectory = Files.createTempDirectory("lotosi-raw-export").toFile()
        try {
            val source = FileRawWebsiteCaptureRepository(sourceDirectory)
            val first = sample("raw-body-one".toByteArray())
            val second = sample("raw-body-two".toByteArray()).copy(
                retrievedAt = Instant.parse("2026-12-14T03:00:00Z")
            )
            val ids = setOf(source.append(first), source.append(second))
            assertEquals(2, source.exportVerifiedFilesTo(exportDirectory))

            val target = FileRawWebsiteCaptureRepository(destinationDirectory)
            assertEquals(2, target.importVerifiedFilesFrom(exportDirectory))
            assertEquals(ids, target.listCaptureIds().toSet())
            ids.forEach { id ->
                val expected = source.read(id)!!
                val actual = target.read(id)!!
                assertEquals(expected.requestedUrl, actual.requestedUrl)
                assertEquals(expected.finalUrl, actual.finalUrl)
                assertEquals(expected.retrievedAt, actual.retrievedAt)
                assertEquals(expected.responseHeaders, actual.responseHeaders)
                assertTrue(expected.body.contentEquals(actual.body))
            }
            assertEquals(2, target.importVerifiedFilesFrom(exportDirectory))
            assertEquals(ids, target.listCaptureIds().toSet())
        } finally {
            sourceDirectory.deleteRecursively()
            destinationDirectory.deleteRecursively()
            exportDirectory.deleteRecursively()
        }
    }

    @Test
    fun tamperedUnparsedBodyIsRejectedBeforeAnyDestinationFileIsWritten() {
        val sourceDirectory = Files.createTempDirectory("lotosi-raw-tamper-source").toFile()
        val exportDirectory = Files.createTempDirectory("lotosi-raw-tamper-export").toFile()
        val destinationDirectory = Files.createTempDirectory("lotosi-raw-tamper-destination").toFile()
        try {
            val source = FileRawWebsiteCaptureRepository(sourceDirectory)
            source.append(sample("tamper-me".toByteArray()))
            source.exportVerifiedFilesTo(exportDirectory)
            val body = exportDirectory.listFiles()!!.single { it.name.endsWith(".body.gz") }
            body.writeBytes(byteArrayOf(1, 2, 3))

            val target = FileRawWebsiteCaptureRepository(destinationDirectory)
            assertTrue(runCatching { target.importVerifiedFilesFrom(exportDirectory) }.isFailure)
            assertTrue(target.listCaptureIds().isEmpty())
            assertTrue(destinationDirectory.listFiles().orEmpty().isEmpty())
        } finally {
            sourceDirectory.deleteRecursively()
            exportDirectory.deleteRecursively()
            destinationDirectory.deleteRecursively()
        }
    }


}
