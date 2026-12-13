package com.lotosi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Instant

class FileRawWebsiteCaptureRepositoryTest {
    @Test fun persistsAndReadsBackExactRawResponse() {
        val root = Files.createTempDirectory("lotosi-raw-capture").toFile()
        try {
            val body = "<html>raw fixture</html>".toByteArray()
            val capture = sample(body)
            val store = FileRawWebsiteCaptureRepository(root)
            val id = store.append(capture)
            val restored = store.read(id)\n            assertNotNull(restored)\n            assertEquals(capture.requestedUrl, restored!!.requestedUrl)\n            assertEquals(capture.finalUrl, restored.finalUrl)\n            assertEquals(capture.sha256, restored.sha256)\n            assertTrue(capture.body.contentEquals(restored.body))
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

    private fun sample(body: ByteArray): RawWebsiteCapture {
        val sha = MessageDigest.getInstance("SHA-256").digest(body)
            .joinToString("") { "%02x".format(it) }
        return RawWebsiteCapture(
            "https://example.org/request", "https://example.org/final",
            Instant.parse("2026-12-13T02:00:00Z"), 200, "text/html",
            mapOf("content-type" to "text/html"), body, sha
        )
    }
}
