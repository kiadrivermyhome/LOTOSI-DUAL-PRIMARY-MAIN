package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.SourceEvidenceStore
import com.lotosi.app.domain.StoredSourceEvidence
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate

class HttpPrimarySourceAdapterTest {
    private val retrievedAt = Instant.parse("2026-12-02T11:30:00Z")
    private val requestedUrl = "https://xskt.com.vn/ngay/2-12-2026"
    private val finalUrl = "https://www.xskt.com.vn/ngay/2-12-2026"
    private val headers = mapOf(
        "content-type" to "text/html; charset=UTF-8",
        "etag" to "\"xskt-capture-v1\"",
        "last-modified" to "Wed, 02 Dec 2026 11:00:00 GMT",
        "age" to "150"
    )
    private val body = """
        <html><head><title>Mega 6/45 02/12/2026</title></head><body>
        <div class="box-ketqua">XS Mega 6/45 ngày 02-12-2026 Kỳ mở thưởng: #01596
          <table class="result">
            <tr><td class="kmt">Kỳ mở thưởng: <b>#01596</b></td></tr>
            <tr><td>Kết quả</td><td class="megaresult"><em>05 23 27 35 38 45</em></td></tr>
          </table>
        </div></body></html>
    """.trimIndent().toByteArray()

    private val identity = DrawIdentity(
        productId = "MEGA_6_45",
        drawId = "01596",
        drawAt = Instant.parse("2026-12-02T11:00:00Z"),
        drawSlot = "EVENING"
    )

    private class RecordingFetcher(
        private val rawResponse: PrimarySourceHttpResponse
    ) : PrimarySourceHttpFetcher {
        val requests = mutableListOf<Pair<PrimarySource, String>>()

        override suspend fun fetch(
            source: PrimarySource,
            requestedUrl: String
        ): PrimarySourceHttpResult {
            requests += source to requestedUrl
            return PrimarySourceHttpResult.Success(rawResponse.copy(requestedUrl = requestedUrl))
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun assertProvenance(
        capture: PrimarySourceCapture,
        expectedRequestedUrl: String = requestedUrl
    ) {
        assertEquals(expectedRequestedUrl, capture.requestedUrl)
        assertEquals(finalUrl, capture.sourceUrl)
        assertEquals(200, capture.httpStatusCode)
        assertEquals(headers, capture.responseHeaders)
        assertEquals(retrievedAt, capture.observation.retrievedAt)
        assertEquals("approved-html-dom-v2", capture.observation.parserVersion)
        assertEquals(sha256(body), capture.observation.sha256)
        assertArrayEquals(body, capture.rawEvidence)
    }

    @Test
    fun exactDrawDiscoveryReusesPersistedEvidenceWithoutAnotherHttpRequest() = runBlocking {
        val parser = PrimarySourceHtmlParser()
        val parsed = parser.parse(
            source = PrimarySource.XSKT_COM_VN,
            identity = identity,
            sourceUrl = finalUrl,
            rawEvidence = body,
            retrievedAt = retrievedAt,
            requestedUrl = requestedUrl,
            httpStatusCode = 200,
            responseHeaders = headers
        ) as SourceFetchResult.Found
        val capture = parsed.capture
        val stored = StoredSourceEvidence(
            observation = capture.observation,
            sourceUrl = capture.sourceUrl,
            rawEvidence = capture.rawEvidence,
            requestedUrl = capture.requestedUrl,
            httpStatusCode = capture.httpStatusCode,
            responseHeaders = capture.responseHeaders
        )
        val store = object : SourceEvidenceStore {
            override fun append(record: StoredSourceEvidence): String = "persisted"
            override fun read(recordId: String): StoredSourceEvidence? =
                if (recordId == "persisted") stored else null
            override fun listRecordIds(): List<String> = listOf("persisted")
        }
        val fetcher = RecordingFetcher(
            PrimarySourceHttpResponse(
                requestedUrl = requestedUrl,
                finalUrl = finalUrl,
                statusCode = 200,
                contentType = "text/html; charset=UTF-8",
                body = body,
                responseHeaders = headers
            )
        )
        val adapter = HttpPrimarySourceAdapter(
            source = PrimarySource.XSKT_COM_VN,
            http = fetcher,
            parser = parser,
            clock = { retrievedAt },
            evidenceStore = store
        )

        val result = adapter.discover(
            PrimarySourceDiscoveryQuery(
                productId = "MEGA_6_45",
                localDate = null,
                drawSlot = "EVENING",
                targetDrawId = identity.drawId
            )
        )

        assertTrue("Persisted evidence was not reused: $result", result is SourceFetchResult.Found)
        val reused = (result as SourceFetchResult.Found).capture
        assertProvenance(reused)
        assertEquals(listOf(identity.drawId), reused.visibleDrawIds)
        assertTrue("A verified persisted capture must not trigger another network request.", fetcher.requests.isEmpty())
    }

    @Test
    fun conflictingPersistedEvidenceForSameSourceDrawFailsClosedWithoutNetwork() = runBlocking {
        val parser = PrimarySourceHtmlParser()
        val parsed = parser.parse(
            source = PrimarySource.XSKT_COM_VN,
            identity = identity,
            sourceUrl = finalUrl,
            rawEvidence = body,
            retrievedAt = retrievedAt,
            requestedUrl = requestedUrl,
            httpStatusCode = 200,
            responseHeaders = headers
        ) as SourceFetchResult.Found
        val valid = parsed.capture.let { capture ->
            StoredSourceEvidence(
                observation = capture.observation,
                sourceUrl = capture.sourceUrl,
                rawEvidence = capture.rawEvidence,
                requestedUrl = capture.requestedUrl,
                httpStatusCode = capture.httpStatusCode,
                responseHeaders = capture.responseHeaders
            )
        }
        val conflicting = valid.copy(
            observation = valid.observation.copy(normalizedResult = "conflicting-payload")
        )
        val records = mapOf("valid" to valid, "conflict" to conflicting)
        val store = object : SourceEvidenceStore {
            override fun append(record: StoredSourceEvidence): String = "unused"
            override fun read(recordId: String): StoredSourceEvidence? = records[recordId]
            override fun listRecordIds(): List<String> = records.keys.toList()
        }
        val fetcher = RecordingFetcher(
            PrimarySourceHttpResponse(
                requestedUrl = requestedUrl,
                finalUrl = finalUrl,
                statusCode = 200,
                contentType = "text/html; charset=UTF-8",
                body = body,
                responseHeaders = headers
            )
        )
        val adapter = HttpPrimarySourceAdapter(
            source = PrimarySource.XSKT_COM_VN,
            http = fetcher,
            parser = parser,
            clock = { retrievedAt },
            evidenceStore = store
        )

        val result = adapter.discover(
            PrimarySourceDiscoveryQuery(
                productId = "MEGA_6_45",
                localDate = null,
                drawSlot = "EVENING",
                targetDrawId = identity.drawId
            )
        )

        assertTrue("Conflicting stored evidence must be rejected.", result is SourceFetchResult.Invalid)
        assertTrue("Conflicting evidence must not trigger a blind network overwrite.", fetcher.requests.isEmpty())
    }

    @Test
    fun fetchAndDiscoveryPreserveHttpProvenanceThroughParser() = runBlocking {
        val response = PrimarySourceHttpResponse(
            requestedUrl = requestedUrl,
            finalUrl = finalUrl,
            statusCode = 200,
            contentType = "text/html; charset=UTF-8",
            body = body,
            responseHeaders = headers
        )
        val fetcher = RecordingFetcher(response)
        val adapter = HttpPrimarySourceAdapter(
            source = PrimarySource.XSKT_COM_VN,
            http = fetcher,
            parser = PrimarySourceHtmlParser(),
            clock = { retrievedAt }
        )

        val fetched = adapter.fetch(identity)
        assertTrue("Fetch failed: $fetched", fetched is SourceFetchResult.Found)
        assertProvenance((fetched as SourceFetchResult.Found).capture)

        val discovered = adapter.discover(
            PrimarySourceDiscoveryQuery(
                productId = "MEGA_6_45",
                localDate = LocalDate.of(2026, 12, 2),
                drawSlot = "EVENING"
            )
        )
        assertTrue("Discovery failed: $discovered", discovered is SourceFetchResult.Found)
        assertProvenance((discovered as SourceFetchResult.Found).capture)

        val targeted = adapter.discover(
            PrimarySourceDiscoveryQuery(
                productId = "MEGA_6_45",
                localDate = null,
                drawSlot = "EVENING",
                targetDrawId = "01596"
            )
        )
        assertTrue("Exact natural-ID discovery failed: $targeted", targeted is SourceFetchResult.Found)
        val indexUrl = "https://xskt.com.vn/xsmega645/200-ngay"
        assertProvenance((targeted as SourceFetchResult.Found).capture, indexUrl)

        assertEquals(3, fetcher.requests.size)
        assertTrue(fetcher.requests.all { it.first == PrimarySource.XSKT_COM_VN })
        assertEquals(
            listOf(requestedUrl, requestedUrl, "https://xskt.com.vn/xsmega645/200-ngay"),
            fetcher.requests.map { it.second }
        )
    }
    @Test
    fun vietVuDanhAdapterParsesPowerJsonlAndIgnoresTheSeventhJackpot2Value() = runBlocking {
        val url = VietVuDanhJsonlParser.urlFor("POWER_6_55")
        val jsonl = """{"id":"1437","date":"2026-12-25","result":[4,27,37,39,42,49,23]}"""
            .toByteArray(Charsets.UTF_8)
        val fetcher = RecordingFetcher(
            PrimarySourceHttpResponse(
                requestedUrl = url,
                finalUrl = url,
                statusCode = 200,
                contentType = "application/x-ndjson",
                body = jsonl,
                responseHeaders = mapOf("content-type" to "application/x-ndjson")
            )
        )
        val identity = DrawIdentity(
            productId = "POWER_6_55",
            drawId = "01437",
            drawAt = Instant.parse("2026-12-25T11:00:00Z"),
            drawSlot = "EVENING"
        )
        val adapter = HttpPrimarySourceAdapter(
            source = PrimarySource.VIETVUDANH_GITHUB,
            http = fetcher,
            parser = PrimarySourceHtmlParser(),
            clock = { Instant.parse("2026-12-25T12:00:00Z") }
        )

        val result = adapter.fetch(identity)

        assertTrue("VietVuDanh JSONL adapter rejected a valid Power row: $result",
            result is SourceFetchResult.Found)
        val capture = (result as SourceFetchResult.Found).capture
        val payload = capture.payload as com.lotosi.app.domain.LotteryResultPayload.NumberDraw
        assertEquals(listOf("4", "27", "37", "39", "42", "49"), payload.mainNumbers)
        assertEquals(null, payload.specialNumber)
        assertEquals("4,27,37,39,42,49", capture.observation.normalizedResult)
        assertEquals(PrimarySource.VIETVUDANH_GITHUB, capture.observation.source)
        assertEquals(url, capture.sourceUrl)
        assertEquals(listOf(PrimarySource.VIETVUDANH_GITHUB to url), fetcher.requests)
    }

    @Test
    fun vietVuDanhDiscoveryMatchesAnExactNaturalDrawIdAndDate() = runBlocking {
        val url = VietVuDanhJsonlParser.urlFor("POWER_6_55")
        val jsonl = """{"id":"1437","date":"2026-12-25","result":[4,27,37,39,42,49]}"""
            .toByteArray(Charsets.UTF_8)
        val fetcher = RecordingFetcher(
            PrimarySourceHttpResponse(
                requestedUrl = url,
                finalUrl = url,
                statusCode = 200,
                contentType = "application/x-ndjson",
                body = jsonl,
                responseHeaders = mapOf("content-type" to "application/x-ndjson")
            )
        )
        val adapter = HttpPrimarySourceAdapter(
            source = PrimarySource.VIETVUDANH_GITHUB,
            http = fetcher,
            parser = PrimarySourceHtmlParser(),
            clock = { Instant.parse("2026-12-25T12:00:00Z") }
        )

        val result = adapter.discover(
            PrimarySourceDiscoveryQuery(
                productId = "POWER_6_55",
                localDate = LocalDate.of(2026, 12, 25),
                drawSlot = "EVENING",
                targetDrawId = "01437"
            )
        )

        assertTrue(result is SourceFetchResult.Found)
        val capture = (result as SourceFetchResult.Found).capture
        assertEquals("01437", capture.observation.identity.drawId)
        assertEquals("EVENING", capture.observation.identity.drawSlot)
        assertEquals("4,27,37,39,42,49", capture.observation.normalizedResult)
        assertEquals(listOf(PrimarySource.VIETVUDANH_GITHUB to url), fetcher.requests)
    }

    @Test
    fun vietVuDanhAdapterRefusesToGuessLottoSessionWithoutExactIdentity() = runBlocking {
        val url = VietVuDanhJsonlParser.urlFor("LOTTO_5_35")
        val fetcher = RecordingFetcher(
            PrimarySourceHttpResponse(
                requestedUrl = url,
                finalUrl = url,
                statusCode = 200,
                contentType = "application/x-ndjson",
                body = """{"id":"1060","date":"2026-12-25","result":[1,8,15,22,29,7]}"""
                    .toByteArray(Charsets.UTF_8),
                responseHeaders = mapOf("content-type" to "application/x-ndjson")
            )
        )
        val adapter = HttpPrimarySourceAdapter(
            source = PrimarySource.VIETVUDANH_GITHUB,
            http = fetcher,
            parser = PrimarySourceHtmlParser()
        )

        val result = adapter.discover(
            PrimarySourceDiscoveryQuery(
                productId = "LOTTO_5_35",
                localDate = null,
                drawSlot = com.lotosi.app.domain.DatasetSnapshotScope.ALL_SESSIONS
            )
        )

        assertTrue(result is SourceFetchResult.Invalid)
        assertTrue(fetcher.requests.isEmpty())
    }

}
