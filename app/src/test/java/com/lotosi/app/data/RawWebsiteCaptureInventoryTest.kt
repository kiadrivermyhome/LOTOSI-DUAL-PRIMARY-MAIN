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
        assertEquals(20, report.rows.size)
        assertEquals(5, report.products.size)
        assertEquals(0, report.rawBodyBlobCount)
        assertEquals(1, report.rows.single {
            it.source == PrimarySource.XSKT_COM_VN && it.productId == "MEGA_6_45"
        }.captureCount)
        assertEquals(1, parserCalls)
    }

    @Test
    fun inventoryReportsPerSourceAndUnionCoverageWithoutHidingAmbiguousNaturalDrawIds() {
        val stored = linkedMapOf<String, RawWebsiteCapture>()
        val parsedByBody = linkedMapOf<String, List<PrimarySourceCapture>>()

        fun identity(drawId: String, day: Int): DrawIdentity =
            DrawIdentity(
                productId = "MEGA_6_45",
                drawId = drawId,
                drawAt = Instant.parse("2026-12-${day.toString().padStart(2, '0')}T11:00:00Z"),
                drawSlot = "EVENING"
            )

        fun parsed(
            source: PrimarySource,
            draw: DrawIdentity,
            result: String
        ): PrimarySourceCapture {
            val payload = com.lotosi.app.domain.LotteryResultPayload.NumberDraw(
                productId = "MEGA_6_45",
                mainNumbers = listOf("1", "2", "3", "4", "5", "6")
            )
            val raw = result.toByteArray()
            val digest = MessageDigest.getInstance("SHA-256").digest(raw)
                .joinToString("") { "%02x".format(it) }
            return PrimarySourceCapture(
                observation = com.lotosi.app.domain.SourceObservation(
                    source = source,
                    identity = draw,
                    normalizedResult = result,
                    retrievedAt = Instant.parse("2026-12-15T00:00:00Z"),
                    parserVersion = "inventory-fixture-v1",
                    sha256 = digest
                ),
                sourceUrl = when (source) {
                    PrimarySource.XSKT_COM_VN -> "https://xskt.com.vn/xsmega645/200-ngay"
                    PrimarySource.MINH_NGOC_NET_VN -> "https://xosominhngoc.net.vn/kqxs-mega-645"
                    else -> "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-mega-645.html"
                },
                rawEvidence = raw,
                payload = payload,
                requestedUrl = when (source) {
                    PrimarySource.XSKT_COM_VN -> "https://xskt.com.vn/xsmega645/200-ngay"
                    PrimarySource.MINH_NGOC_NET_VN -> "https://xosominhngoc.net.vn/kqxs-mega-645"
                    else -> "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-mega-645.html"
                },
                httpStatusCode = 200,
                responseHeaders = emptyMap()
            )
        }

        fun addCapture(source: PrimarySource, token: String, candidates: List<PrimarySourceCapture>) {
            val body = token.toByteArray()
            val digest = MessageDigest.getInstance("SHA-256").digest(body)
                .joinToString("") { "%02x".format(it) }
            val url = when (source) {
                PrimarySource.XSKT_COM_VN -> "https://xskt.com.vn/xsmega645/200-ngay"
                PrimarySource.MINH_NGOC_NET_VN -> "https://xosominhngoc.net.vn/kqxs-mega-645"
                else -> "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-mega-645.html"
            }
            val id = "capture-${stored.size}"
            stored[id] = RawWebsiteCapture(
                requestedUrl = url,
                finalUrl = url,
                retrievedAt = Instant.parse("2026-12-15T00:00:00Z"),
                httpStatus = 200,
                contentType = "text/html",
                responseHeaders = emptyMap(),
                body = body,
                sha256 = digest,
                source = source,
                productId = "MEGA_6_45",
                role = RawWebsiteCaptureRole.DISCOVERY_INDEX
            )
            parsedByBody[token] = candidates
        }

        val xsk = PrimarySource.XSKT_COM_VN
        val mn = PrimarySource.MINH_NGOC_NET_VN
        addCapture(
            xsk,
            "xsk-index",
            listOf(
                parsed(xsk, identity("00100", 13), "1,2,3,4,5,6"),
                parsed(xsk, identity("00099", 12), "1,2,3,4,5,6"),
                parsed(xsk, identity("00099", 11), "6,5,4,3,2,1")
            )
        )
        addCapture(
            mn,
            "mn-index",
            listOf(
                parsed(mn, identity("00100", 13), "1,2,3,4,5,6"),
                parsed(mn, identity("00099", 12), "1,2,3,4,5,6"),
                parsed(mn, identity("00098", 10), "6,5,4,3,2,1")
            )
        )

        val store = object : RawWebsiteCaptureStore {
            override fun append(capture: RawWebsiteCapture): String = error("read-only")
            override fun read(captureId: String): RawWebsiteCapture? = stored[captureId]
            override fun listCaptureIds(): List<String> = stored.keys.toList()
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
                parsedByBody[rawEvidence.toString(Charsets.UTF_8)].orEmpty()

            override fun parseDiscovery(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): SourceFetchResult = error("discovery inventory does not parse dated captures")
        }

        val report = RawWebsiteCaptureInventory(store, parser).inspect()
        val xsktRow = report.rows.single {
            it.source == xsk && it.productId == "MEGA_6_45"
        }
        val product = report.products.single { it.productId == "MEGA_6_45" }

        assertEquals(3, xsktRow.parsedCandidateCount)
        assertEquals(2, xsktRow.distinctNaturalDrawIdCount)
        assertEquals(1, xsktRow.unambiguousNaturalDrawIdCount)
        assertEquals(2, xsktRow.contiguousLatestDrawCount)
        assertEquals(listOf("00099"), xsktRow.ambiguousNaturalDrawIds)

        // RAW depth counts natural ID presence even when an ID has conflicting
        // date identities. The conflict remains visible for Canonical filtering.
        assertEquals(6, product.candidateObservationCount)
        assertEquals(3, product.distinctNaturalDrawIdCount)
        assertEquals(2, product.unambiguousNaturalDrawIdCount)
        assertEquals(listOf("00099"), product.ambiguousNaturalDrawIds)
        assertEquals(3, product.contiguousLatestDrawCount)
        assertEquals("00100", product.latestNaturalDrawId)
        assertTrue(!product.targetReached)
    }

    @Test
    fun inventoryParsesPersistedVietVuDanhJsonlAndBindsItToIndependentDrawIdentity() {
        val drawAt = Instant.parse("2026-12-25T11:00:00Z")
        val identity = DrawIdentity("POWER_6_55", "01437", drawAt, "EVENING")
        val htmlBody = "<html>approved XSKT index capture</html>".toByteArray()
        val vudBody = """{"id":"1437","date":"2026-12-25","result":[4,27,37,39,42,49]}"""
            .toByteArray(Charsets.UTF_8)
        val htmlDigest = MessageDigest.getInstance("SHA-256").digest(htmlBody)
            .joinToString("") { "%02x".format(it) }
        val vudDigest = MessageDigest.getInstance("SHA-256").digest(vudBody)
            .joinToString("") { "%02x".format(it) }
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
            observation = com.lotosi.app.domain.SourceObservation(
                source = PrimarySource.XSKT_COM_VN,
                identity = identity,
                normalizedResult = "4,27,37,39,42,49",
                retrievedAt = Instant.parse("2026-12-25T12:00:00Z"),
                parserVersion = "inventory-test-v1",
                sha256 = htmlDigest
            ),
            sourceUrl = htmlUrl,
            rawEvidence = htmlBody,
            payload = com.lotosi.app.domain.LotteryResultPayload.NumberDraw(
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

    @Test
    fun rawReservoirAccepts199ConsecutiveDrawIdsAndKeeps200AsTheMaximum() {
        val acceptedAt199 = RawWebsiteCaptureProductCoverage(
            productId = "MEGA_6_45",
            candidateObservationCount = 199,
            distinctNaturalDrawIdCount = 199,
            unambiguousNaturalDrawIdCount = 199,
            latestNaturalDrawId = "01596",
            contiguousLatestDrawCount = 199,
            ambiguousNaturalDrawIds = emptyList(),
            conflictingPayloadDrawIds = emptyList()
        )
        val acceptedAt200 = acceptedAt199.copy(
            candidateObservationCount = 200,
            distinctNaturalDrawIdCount = 200,
            unambiguousNaturalDrawIdCount = 200,
            contiguousLatestDrawCount = 200
        )
        val notAcceptedAt198 = acceptedAt199.copy(
            candidateObservationCount = 198,
            distinctNaturalDrawIdCount = 198,
            unambiguousNaturalDrawIdCount = 198,
            contiguousLatestDrawCount = 198
        )

        assertEquals(199, acceptedAt199.minimumAcceptedDrawCount)
        assertEquals(200, acceptedAt199.maximumCaptureDrawCount)
        assertTrue(acceptedAt199.targetReached)
        assertTrue(acceptedAt200.targetReached)
        assertTrue(!notAcceptedAt198.targetReached)
    }


}
