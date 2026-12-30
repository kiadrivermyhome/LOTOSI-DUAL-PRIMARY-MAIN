package com.lotosi.app.data

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductRawReservoirStoreTest {
    private fun capture(productId: String, body: ByteArray): RawWebsiteCapture {
        val digest = MessageDigest.getInstance("SHA-256").digest(body)
            .joinToString("") { "%02x".format(it) }
        return RawWebsiteCapture(
            requestedUrl = "https://xskt.com.vn/xsmega645/200-ngay",
            finalUrl = "https://xskt.com.vn/xsmega645/200-ngay",
            retrievedAt = Instant.parse("2026-12-29T00:00:00Z"),
            httpStatus = 200,
            contentType = "text/html",
            responseHeaders = emptyMap(),
            body = body,
            sha256 = digest,
            source = PrimarySource.XSKT_COM_VN,
            productId = productId,
            role = RawWebsiteCaptureRole.DISCOVERY_INDEX,
            identity = null
        )
    }

    private fun directories(root: File): Map<String, File> =
        FiveProductRawReservoirStore.REQUIRED_PRODUCT_IDS.associateWith { File(root, it) }

    @Test
    fun appendRoutesCapturesToFiveIsolatedProductDirectories() {
        val root = Files.createTempDirectory("lotosi-five-raw").toFile()
        try {
            val store = FiveProductRawReservoirStore(directories(root))
            val products = FiveProductRawReservoirStore.REQUIRED_PRODUCT_IDS
            products.forEach { product ->
                store.append(capture(product, "body-$product".toByteArray()))
            }

            assertEquals(products.associateWith { 1 }, store.productCaptureCounts())
            products.forEach { product ->
                assertEquals(1, File(root, "$product").listFiles().orEmpty()
                    .count { it.name.endsWith(".capture") })
            }
            assertEquals(5, store.listCaptureIds().size)
            assertEquals(5, store.bodyBlobCount())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun importExportPreservesProductRoutingAndDeduplicatesSharedBodyBlobs() {
        val sourceRoot = Files.createTempDirectory("lotosi-five-raw-source").toFile()
        val exportRoot = Files.createTempDirectory("lotosi-five-raw-export").toFile()
        val destinationRoot = Files.createTempDirectory("lotosi-five-raw-destination").toFile()
        try {
            val source = FiveProductRawReservoirStore(directories(sourceRoot))
            val sameBody = "shared immutable response".toByteArray()
            val products = FiveProductRawReservoirStore.REQUIRED_PRODUCT_IDS
            products.forEach { product -> source.append(capture(product, sameBody)) }

            assertEquals(5, source.listCaptureIds().size)
            assertEquals(1, source.bodyBlobCount())
            assertEquals(5, source.exportVerifiedFilesTo(exportRoot))

            val destination = FiveProductRawReservoirStore(directories(destinationRoot))
            assertEquals(5, destination.importVerifiedFilesFrom(exportRoot))
            assertEquals(5, destination.listCaptureIds().size)
            assertEquals(1, destination.bodyBlobCount())
            assertEquals(products.associateWith { 1 }, destination.productCaptureCounts())
            source.listCaptureIds().forEach { id ->
                val original = source.read(id)
                val restored = destination.read(id)
                assertNotNull(restored)
                assertEquals(original!!.productId, restored!!.productId)
                assertTrue(original.body.contentEquals(restored.body))
            }
            assertEquals(5, destination.importVerifiedFilesFrom(exportRoot))
            assertEquals(5, destination.listCaptureIds().size)
        } finally {
            sourceRoot.deleteRecursively()
            exportRoot.deleteRecursively()
            destinationRoot.deleteRecursively()
        }
    }

    @Test
    fun rejectsCaptureWithoutSupportedProductReservoir() {
        val root = Files.createTempDirectory("lotosi-five-raw-invalid").toFile()
        try {
            val store = FiveProductRawReservoirStore(directories(root))
            val invalid = capture("UNKNOWN_PRODUCT", "invalid".toByteArray())
            try {
                store.append(invalid)
                throw AssertionError("Unsupported product must be rejected.")
            } catch (_: IllegalStateException) {
                // Expected: no fallback/shared reservoir is permitted.
            }
            assertTrue(store.listCaptureIds().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }
}
