package com.lotosi.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryResultPayload
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class HttpPrimarySourceAdapterVietVuDanhTest {
    private class RecordingFetcher(
        private val response: PrimarySourceHttpResponse
    ) : PrimarySourceHttpFetcher {
        val requests = mutableListOf<Pair<PrimarySource, String>>()

        override suspend fun fetch(
            source: PrimarySource,
            requestedUrl: String
        ): PrimarySourceHttpResult {
            requests += source to requestedUrl
            return PrimarySourceHttpResult.Success(response.copy(requestedUrl = requestedUrl))
        }
    }

    @Test
    fun exactFetchParsesPowerJsonlAndIgnoresTheSeventhJackpot2Value() = runBlocking {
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

        assertTrue("VietVuDanh JSONL adapter rejected valid Power data: $result",
            result is SourceFetchResult.Found)
        val capture = (result as SourceFetchResult.Found).capture
        val payload = capture.payload as LotteryResultPayload.NumberDraw
        assertEquals(listOf("4", "27", "37", "39", "42", "49"), payload.mainNumbers)
        assertEquals(null, payload.specialNumber)
        assertEquals("4,27,37,39,42,49", capture.observation.normalizedResult)
        assertEquals(PrimarySource.VIETVUDANH_GITHUB, capture.observation.source)
        assertEquals(url, capture.sourceUrl)
        assertEquals(listOf(PrimarySource.VIETVUDANH_GITHUB to url), fetcher.requests)
    }

    @Test
    fun discoveryMatchesExactNaturalDrawIdAndDateForSingleSlotProduct() = runBlocking {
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
    fun discoveryRefusesToGuessLottoSessionWithoutExactIdentity() = runBlocking {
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
