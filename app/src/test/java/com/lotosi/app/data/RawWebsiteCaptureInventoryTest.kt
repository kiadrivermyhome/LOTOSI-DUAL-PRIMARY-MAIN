package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import java.security.MessageDigest
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RawWebsiteCaptureInventoryTest {
    @Test
    fun inventoryReusesStoredDiscoveryCaptureAndCountsUnreadableFilesSeparately() {
        val body = "<html>stored raw page</html>".toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(body)
            .joinToString("") { "%02x".format(it) }
        val capture = RawWebsiteCapture(
            requestedUrl = "https://xskt.com.vn/xsmega645/200-ngay",
            finalUrl = "https://xskt.com.vn/xsmega645/200-ngay",
            retrievedAt = Instant.parse("2026-12-14T00:00:00Z"),
            httpStatus = 200,
            contentType = "text/html",
            responseHeaders = emptyMap(),
            body = body,
            sha256 = digest,
            source = PrimarySource.XSKT_COM_VN,
            productId = "MEGA_6_45",
            role = RawWebsiteCaptureRole.DISCOVERY_INDEX,
            identity = null
        )
        val store = object : RawWebsiteCaptureStore {
            override fun append(capture: RawWebsiteCapture) = error("read-only inventory must not append")
            override fun read(captureId: String): RawWebsiteCapture? =
                if (captureId == "good") capture else null
            override fun listCaptureIds() = listOf("good", "corrupt")
        }
        var parserCalls = 0
        val parser = object : PrimarySourceBatchParser {
            override fun parseDiscoveryBatch(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): List<PrimarySourceCapture> {
                parserCalls++
                assertEquals(capture.sha256, digest)
                assertTrue(rawEvidence.contentEquals(body))
                return emptyList()
            }

            override fun parseDiscovery(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): SourceFetchResult = error("inventory must not parse dated result captures")
        }

        val report = RawWebsiteCaptureInventory(store, parser).inspect()

        assertEquals(2, report.totalStoredCaptureFiles)
        assertEquals(1, report.readableCaptureCount)
        assertEquals(1, report.unreadableCaptureCount)
        assertEquals(1, report.discoveryCaptureCount)
        assertEquals(0, report.datedResultCaptureCount)
        assertEquals(0, report.legacyOrMissingProvenanceCount)
        assertEquals(15, report.rows.size)
        assertEquals(1, report.rows.single {
            it.source == PrimarySource.XSKT_COM_VN && it.productId == "MEGA_6_45"
        }.captureCount)
        assertEquals(1, parserCalls)
    }
}
