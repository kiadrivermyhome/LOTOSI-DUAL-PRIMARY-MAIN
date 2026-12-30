package com.lotosi.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceObservation
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class RawWebsiteCaptureInventoryVietVuDanhTest {
    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    @Test
    fun inventoryParsesPersistedVietVuDanhJsonlAndBindsItToIndependentDrawIdentity() {
        val drawAt = Instant.parse("2026-12-25T11:00:00Z")
        val identity = DrawIdentity("POWER_6_55", "01437", drawAt, "EVENING")
        val htmlBody = "<html>approved XSKT index capture</html>".toByteArray()
        val vudBody = """{"id":"1437","date":"2026-12-25","result":[4,27,37,39,42,49]}"""
            .toByteArray(Charsets.UTF_8)
        val htmlDigest = sha256(htmlBody)
        val vudDigest = sha256(vudBody)
        val htmlUrl = "https://xskt.com.vn/xspower/200-ngay"
        val vudUrl = VietVuDanhJsonlParser.urlFor("POWER_6_55")
        val rawCaptures = mapOf(
            "xskt" to RawWebsiteCapture(
                requestedUrl = htmlUrl,
                finalUrl = htmlUrl,
                retrievedAt = Instant.parse("2026-12-25T12:00:00Z"),
                httpStatus = 200,
                contentType = "text/html",
                responseHeaders = emptyMap(),
                body = htmlBody,
                sha256 = htmlDigest,
                source = PrimarySource.XSKT_COM_VN,
                productId = "POWER_6_55",
                role = RawWebsiteCaptureRole.DISCOVERY_INDEX,
                identity = null
            ),
            "vud" to RawWebsiteCapture(
                requestedUrl = vudUrl,
                finalUrl = vudUrl,
                retrievedAt = Instant.parse("2026-12-25T12:05:00Z"),
                httpStatus = 200,
                contentType = "application/x-ndjson",
                responseHeaders = emptyMap(),
                body = vudBody,
                sha256 = vudDigest,
                source = PrimarySource.VIETVUDANH_GITHUB,
                productId = "POWER_6_55",
                role = RawWebsiteCaptureRole.DISCOVERY_INDEX,
                identity = null
            )
        )
        val parsedHtml = PrimarySourceCapture(
            observation = SourceObservation(
                source = PrimarySource.XSKT_COM_VN,
                identity = identity,
                normalizedResult = "4,27,37,39,42,49",
                retrievedAt = Instant.parse("2026-12-25T12:00:00Z"),
                parserVersion = "inventory-test-v1",
                sha256 = htmlDigest
            ),
            sourceUrl = htmlUrl,
            rawEvidence = htmlBody,
            payload = LotteryResultPayload.NumberDraw(
                "POWER_6_55", listOf("4", "27", "37", "39", "42", "49")
            ),
            requestedUrl = htmlUrl,
            httpStatusCode = 200,
            responseHeaders = emptyMap()
        )
        val store = object : RawWebsiteCaptureStore {
            override fun append(capture: RawWebsiteCapture) = error("inventory is read-only")
            override fun read(captureId: String): RawWebsiteCapture? = rawCaptures[captureId]
            override fun listCaptureIds() = rawCaptures.keys.toList()
        }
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
            ): List<PrimarySourceCapture> =
                if (source == PrimarySource.XSKT_COM_VN) listOf(parsedHtml) else
                    error("VietVuDanh must be parsed as JSONL, not HTML.")

            override fun parseDiscovery(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): SourceFetchResult = error("No dated result capture in this test.")
        }

        val report = RawWebsiteCaptureInventory(store, parser).inspect()
        val vudRow = report.rows.single {
            it.source == PrimarySource.VIETVUDANH_GITHUB && it.productId == "POWER_6_55"
        }

        assertEquals(1, vudRow.captureCount)
        assertEquals(1, vudRow.parsedCandidateCount)
        assertEquals(1, vudRow.distinctNaturalDrawIdCount)
        assertEquals(1, vudRow.contiguousLatestDrawCount)
        assertEquals("01437", vudRow.latestNaturalDrawId)
        assertEquals(0, vudRow.parseFailureCount)
    }
}
