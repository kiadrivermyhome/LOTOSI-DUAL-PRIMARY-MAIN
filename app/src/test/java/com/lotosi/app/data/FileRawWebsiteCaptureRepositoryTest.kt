package com.lotosi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import com.lotosi.app.domain.DrawIdentity
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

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
            assertEquals(capture.source, restored.source)
            assertEquals(capture.productId, restored.productId)
            assertEquals(capture.role, restored.role)
            assertEquals(capture.identity, restored.identity)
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

    @Test
    fun sameProviderIdentityAndRawHashIsIdempotentAcrossRepeatedCaptureTimes() {
        val root = Files.createTempDirectory("lotosi-raw-identity-dedup").toFile()
        try {
            val identity = DrawIdentity(
                "MEGA_6_45", "01600", Instant.parse("2026-12-11T11:00:00Z"), "EVENING"
            )
            val first = sample("same dated result page".toByteArray()).copy(
                requestedUrl = "https://xskt.com.vn/xsmega645/ngay-11-12-2026",
                finalUrl = "https://xskt.com.vn/xsmega645/ngay-11-12-2026",
                role = RawWebsiteCaptureRole.DATED_RESULT,
                identity = identity
            )
            val repeated = first.copy(
                retrievedAt = Instant.parse("2026-12-14T00:00:00Z"),
                responseHeaders = first.responseHeaders + ("age" to "3")
            )
            val store = FileRawWebsiteCaptureRepository(root)
            val firstId = store.append(first)
            val repeatedId = store.append(repeated)
            assertEquals(firstId, repeatedId)
            assertEquals(1, store.listCaptureIds().size)
            assertEquals(first.retrievedAt, store.read(firstId)!!.retrievedAt)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun changedRawBodyForSameProviderIdentityCreatesNewImmutableVersion() {
        val root = Files.createTempDirectory("lotosi-raw-new-version").toFile()
        try {
            val identity = DrawIdentity(
                "MEGA_6_45", "01600", Instant.parse("2026-12-11T11:00:00Z"), "EVENING"
            )
            val first = sample("first exact raw response".toByteArray()).copy(
                requestedUrl = "https://xskt.com.vn/xsmega645/ngay-11-12-2026",
                finalUrl = "https://xskt.com.vn/xsmega645/ngay-11-12-2026",
                role = RawWebsiteCaptureRole.DATED_RESULT,
                identity = identity
            )
            val changed = sample("changed exact raw response".toByteArray()).copy(
                requestedUrl = first.requestedUrl,
                finalUrl = first.finalUrl,
                retrievedAt = Instant.parse("2026-12-14T00:00:00Z"),
                role = RawWebsiteCaptureRole.DATED_RESULT,
                identity = identity
            )
            val store = FileRawWebsiteCaptureRepository(root)
            val firstId = store.append(first)
            val changedId = store.append(changed)

            assertTrue(firstId != changedId)
            assertEquals(2, store.listCaptureIds().size)
            assertTrue(first.body.contentEquals(store.read(firstId)!!.body))
            assertTrue(changed.body.contentEquals(store.read(changedId)!!.body))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun tamperedV2MetadataFailsReadBackEvenWhenStableRecordIdIsUnchanged() {
        val root = Files.createTempDirectory("lotosi-raw-metadata-checksum").toFile()
        try {
            val store = FileRawWebsiteCaptureRepository(root)
            val id = store.append(sample("metadata checksum body".toByteArray()))
            val metadata = File(root, "$id.capture")
            val encoded = metadata.readBytes()
            encoded[encoded.lastIndex] = if (encoded.last() == '0'.code.toByte()) '1'.code.toByte()
                else '0'.code.toByte()
            metadata.writeBytes(encoded)

            assertNull(store.read(id))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun readsLegacyV1CaptureWithoutInventingProviderProvenance() {
        val root = Files.createTempDirectory("lotosi-raw-legacy-v1").toFile()
        try {
            val body = "preserve legacy raw capture bytes".toByteArray()
            val digest = MessageDigest.getInstance("SHA-256").digest(body)
                .joinToString("") { "%02x".format(it) }
            val retrievedAt = Instant.parse("2026-12-10T02:03:04Z")
            val encoded = ByteArrayOutputStream().also { bytes ->
                DataOutputStream(bytes).use { output ->
                    output.writeInt(0x4C4F5257)
                    output.writeInt(1)
                    output.writeUTF("https://legacy.example.org/request")
                    output.writeUTF("https://legacy.example.org/final")
                    output.writeLong(retrievedAt.epochSecond)
                    output.writeInt(retrievedAt.nano)
                    output.writeInt(200)
                    output.writeUTF("text/html")
                    output.writeUTF(digest)
                    output.writeInt(body.size)
                    output.writeInt(1)
                    output.writeUTF("content-type")
                    output.writeUTF("text/html")
                }
            }.toByteArray()
            val recordId = MessageDigest.getInstance("SHA-256").digest(encoded)
                .joinToString("") { "%02x".format(it) }
            File(root, "$recordId.capture").writeBytes(encoded)
            GZIPOutputStream(FileOutputStream(File(root, "$digest.body.gz"))).use { it.write(body) }

            val restored = FileRawWebsiteCaptureRepository(root).read(recordId)

            assertNotNull(restored)
            assertEquals(retrievedAt, restored!!.retrievedAt)
            assertEquals(digest, restored.sha256)
            assertEquals(null, restored.source)
            assertEquals(null, restored.productId)
            assertEquals(null, restored.role)
            assertEquals(null, restored.identity)
            assertTrue(body.contentEquals(restored.body))
        } finally {
            root.deleteRecursively()
        }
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
            val identity = DrawIdentity(
                "MEGA_6_45", "01600", Instant.parse("2026-12-11T11:00:00Z"), "EVENING"
            )
            val older = sample(body).copy(
                retrievedAt = Instant.parse("2026-12-01T00:00:00Z"),
                role = RawWebsiteCaptureRole.DATED_RESULT,
                identity = identity
            )
            val otherProvider = older.copy(
                requestedUrl = "https://xosominhngoc.net.vn/kqxs-mega-645-ngay-11-12-2026",
                finalUrl = "https://xosominhngoc.net.vn/kqxs-mega-645-ngay-11-12-2026",
                source = PrimarySource.MINH_NGOC_NET_VN,
                retrievedAt = Instant.parse("2026-12-02T00:00:00Z")
            )
            val xsktId = store.append(older)
            val minhNgocId = store.append(otherProvider)

            // Same body across distinct approved providers keeps separate provenance records but one blob.
            assertNotNull(store.read(xsktId))
            assertNotNull(store.read(minhNgocId))
            assertTrue(xsktId != minhNgocId)
            assertEquals(2, store.listCaptureIds().size)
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
            requestedUrl = "https://xskt.com.vn/xsmega645/200-ngay",
            finalUrl = "https://xskt.com.vn/xsmega645/200-ngay",
            retrievedAt = Instant.parse("2026-12-13T02:00:00Z"),
            httpStatus = 200,
            contentType = "text/html",
            responseHeaders = mapOf("content-type" to "text/html"),
            body = body,
            sha256 = sha,
            source = PrimarySource.XSKT_COM_VN,
            productId = "MEGA_6_45",
            role = RawWebsiteCaptureRole.DISCOVERY_INDEX,
            identity = null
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
