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

            override fun parseDiscoveryBatchWithReport(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): PrimarySourceBatchParseReport = PrimarySourceBatchParseReport(
                captures = parseDiscoveryBatch(
                    source, query, sourceUrl, rawEvidence, retrievedAt,
                    requestedUrl, httpStatusCode, responseHeaders
                ),
                rejectedCandidateCount = 1,
                rejectedDrawIds = listOf("00099"),
                rejectionMessages = listOf("Provider result card has an invalid payload.")
            )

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
        val sourceRow = report.rows.single {
            it.source == PrimarySource.XSKT_COM_VN && it.productId == "MEGA_6_45"
        }
        assertEquals(1, sourceRow.captureCount)
        assertEquals(1, sourceRow.parseFailureCount)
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
        assertEquals("00098", xsktRow.latestGapDrawIdPreview.first())
        assertEquals(listOf("00099"), xsktRow.ambiguousNaturalDrawIds)

        // RAW depth counts natural ID presence even when an ID has conflicting
        // date identities. The conflict remains visible for Canonical filtering.
        assertEquals(6, product.candidateObservationCount)
        assertEquals(3, product.distinctNaturalDrawIdCount)
        assertEquals(2, product.unambiguousNaturalDrawIdCount)
        assertEquals(listOf("00099"), product.ambiguousNaturalDrawIds)
        assertEquals(3, product.contiguousLatestDrawCount)
        assertEquals("00100", product.latestNaturalDrawId)
        assertEquals("00097", product.latestGapDrawIdPreview.first())
        assertTrue(!product.targetReached)
    }

    @Test
    fun productLatestWindowStartsAtNewestIdEvenWhenOneSourceHasAnOlder200IdRun() {
        val stored = linkedMapOf<String, RawWebsiteCapture>()
        val parsedByBody = linkedMapOf<String, List<PrimarySourceCapture>>()
        val xsk = PrimarySource.XSKT_COM_VN
        val minhNgoc = PrimarySource.MINH_NGOC_NET_VN
        val base = Instant.parse("2026-01-01T00:00:00Z")

        fun candidate(source: PrimarySource, drawId: Int): PrimarySourceCapture {
            val token = "${source.name}-$drawId"
            val digest = MessageDigest.getInstance("SHA-256").digest(token.toByteArray())
                .joinToString("") { "%02x".format(it) }
            val drawIdText = drawId.toString().padStart(5, '0')
            val slot = if (drawId % 2 == 0) "DAY_13" else "NIGHT_21"
            val draw = DrawIdentity(
                productId = "LOTTO_5_35",
                drawId = drawIdText,
                drawAt = base.plusSeconds(drawId.toLong() * 60L),
                drawSlot = slot
            )
            return PrimarySourceCapture(
                observation = com.lotosi.app.domain.SourceObservation(
                    source = source,
                    identity = draw,
                    normalizedResult = "1,2,3,4,5|6",
                    retrievedAt = base.plusSeconds(20_000L),
                    parserVersion = "inventory-latest-window-v1",
                    sha256 = digest
                ),
                sourceUrl = if (source == xsk) {
                    "https://xskt.com.vn/lotto-5-35"
                } else {
                    "https://xosominhngoc.net.vn/lotto-5-35"
                },
                rawEvidence = token.toByteArray(),
                payload = com.lotosi.app.domain.LotteryResultPayload.NumberDraw(
                    productId = "LOTTO_5_35",
                    mainNumbers = listOf("1", "2", "3", "4", "5"),
                    specialNumber = "6"
                ),
                requestedUrl = if (source == xsk) {
                    "https://xskt.com.vn/lotto-5-35"
                } else {
                    "https://xosominhngoc.net.vn/lotto-5-35"
                },
                httpStatusCode = 200,
                responseHeaders = emptyMap()
            )
        }

        fun addCapture(source: PrimarySource, candidates: List<PrimarySourceCapture>) {
            val token = "batch-${source.name}"
            val body = token.toByteArray()
            val digest = MessageDigest.getInstance("SHA-256").digest(body)
                .joinToString("") { "%02x".format(it) }
            val url = if (source == xsk) {
                "https://xskt.com.vn/lotto-5-35"
            } else {
                "https://xosominhngoc.net.vn/lotto-5-35"
            }
            val id = "capture-${stored.size}"
            stored[id] = RawWebsiteCapture(
                requestedUrl = url,
                finalUrl = url,
                retrievedAt = base.plusSeconds(30_000L),
                httpStatus = 200,
                contentType = "text/html",
                responseHeaders = emptyMap(),
                body = body,
                sha256 = digest,
                source = source,
                productId = "LOTTO_5_35",
                role = RawWebsiteCaptureRole.DISCOVERY_INDEX
            )
            parsedByBody[token] = candidates
        }

        // XSKT has 200 consecutive older IDs (00886..01085). A second
        // provider has only the two newest IDs (01087..01088), with 01086
        // missing from the union. RAW readiness is anchored at global latest.
        addCapture(xsk, (886..1085).map { candidate(xsk, it) })
        addCapture(minhNgoc, listOf(candidate(minhNgoc, 1087), candidate(minhNgoc, 1088)))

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
        val xsktRow = report.rows.single { it.source == xsk && it.productId == "LOTTO_5_35" }
        val product = report.products.single { it.productId == "LOTTO_5_35" }

        assertEquals(200, xsktRow.contiguousLatestDrawCount)
        assertEquals("01085", xsktRow.latestNaturalDrawId)
        assertEquals(2, product.contiguousLatestDrawCount)
        assertEquals("01088", product.latestNaturalDrawId)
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
