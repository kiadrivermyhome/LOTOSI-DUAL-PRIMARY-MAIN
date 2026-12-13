package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.TwoOfThreeVerifier
import com.lotosi.app.domain.VerificationStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class BulkSourceReservoirCoordinatorTest {
    private val now = Instant.parse("2026-12-12T16:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    @Test
    fun usesOnlyXskTIndexAsSeedAndFetchesSecondarySourcesOnlyForExactCorroboration() = runBlocking {
        val requests = mutableListOf<Pair<PrimarySource, String>>()
        val fetcher = object : PrimarySourceHttpFetcher {
            override suspend fun fetch(source: PrimarySource, requestedUrl: String): PrimarySourceHttpResult {
                requests += source to requestedUrl
                return PrimarySourceHttpResult.Success(
                    PrimarySourceHttpResponse(
                        requestedUrl = requestedUrl,
                        finalUrl = requestedUrl,
                        statusCode = 200,
                        contentType = "text/html",
                        body = "<html><body>fixture</body></html>".toByteArray(),
                        responseHeaders = mapOf("age" to "0")
                    )
                )
            }
        }
        val batchParser = object : PrimarySourceBatchParser {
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
                val identities = when (query.productId) {
                    "LOTTO_5_35" -> listOf(
                        identity(query.productId, "01040", "DAY_13"),
                        identity(query.productId, "01041", "NIGHT_21")
                    )
                    else -> listOf(identity(query.productId, idFor(query.productId), "EVENING"))
                }
                return identities.map { draw ->
                    capture(source, draw, sourceUrl, rawEvidence, retrievedAt, requestedUrl, httpStatusCode, responseHeaders)
                }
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
            ): SourceFetchResult = SourceFetchResult.Found(
                capture(
                    source = source,
                    identity = identity(query.productId, query.targetDrawId!!, query.drawSlot),
                    url = sourceUrl,
                    raw = rawEvidence,
                    retrievedAt = retrievedAt,
                    requestedUrl = requestedUrl,
                    status = httpStatusCode,
                    headers = responseHeaders
                )
            )
        }
        val manual = RecordingManualRefreshRunner()
        val coordinator = BulkSourceReservoirCoordinator(
            getProductCatalog = GetProductCatalogUseCase(),
            httpFetcher = fetcher,
            parser = batchParser,
            evidenceStore = RecordingEvidenceStore(),
            manualRefresh = manual,
            historyReader = EmptyCanonicalHistoryReader(),
            clock = clock,
            maxRecordsPerProduct = 200
        )

        val result = coordinator.run()
        val summary = (result as UpdateAllGamesRunResult.Completed).summary

        assertEquals(5, summary.completedTasks)
        assertEquals(11, requests.size) // 5 XSKT seed indexes + 6 exact Minh Chinh corroborations
        assertEquals(5, requests.count { it.first == PrimarySource.XSKT_COM_VN })
        assertEquals(6, requests.count { it.first == PrimarySource.MINH_CHINH })
        assertTrue(requests.none { it.first == PrimarySource.MINH_NGOC_NET_VN })
        assertTrue(requests.all { (_, url) -> url.startsWith("https://") })
        assertEquals(6, manual.calls.size) // four single-draw products plus two Lotto sessions
        assertTrue(manual.calls.all { it.captures.size == 2 })
        assertTrue(manual.calls.all {
            TwoOfThreeVerifier().verify(it.identity, it.captures.map { c -> c.observation }).status ==
                VerificationStatus.TRUE
        })
        assertEquals(6, summary.counts.saved)
        assertEquals(0, summary.counts.failed)
        assertEquals(1, manual.calls.count {
            it.identity.productId == "LOTTO_5_35" && it.identity.drawSlot == "DAY_13"
        })
        assertEquals(1, manual.calls.count {
            it.identity.productId == "LOTTO_5_35" && it.identity.drawSlot == "NIGHT_21"
        })
    }

    private fun idFor(productId: String): String = when (productId) {
        "POWER_6_55" -> "01431"
        "MAX_3D_PRO" -> "00812"
        "MEGA_6_45" -> "01595"
        "MAX_3D" -> "01165"
        else -> error("Unexpected product $productId")
    }

    private fun identity(productId: String, drawId: String, slot: String): DrawIdentity {
        val drawAt = when (slot) {
            "DAY_13" -> Instant.parse("2026-12-11T06:00:00Z")
            "NIGHT_21" -> Instant.parse("2026-12-11T14:00:00Z")
            else -> Instant.parse("2026-12-11T11:00:00Z")
        }
        return DrawIdentity(productId, drawId, drawAt, slot)
    }

    private fun payload(productId: String): LotteryResultPayload = when (productId) {
        "MEGA_6_45" -> LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5", "6"))
        "POWER_6_55" -> LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5", "6"), "30")
        "LOTTO_5_35" -> LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5"), "12")
        else -> LotteryResultPayload.ThreeDigitDraw(
            productId,
            mapOf(
                "SPECIAL" to listOf("000", "001"),
                "FIRST" to listOf("002", "003", "004", "005"),
                "SECOND" to listOf("006", "007", "008", "009", "010", "011"),
                "THIRD" to listOf("012", "013", "014", "015", "016", "017", "018", "019")
            )
        )
    }

    private fun normalized(payload: LotteryResultPayload): String = when (payload) {
        is LotteryResultPayload.NumberDraw -> payload.mainNumbers.joinToString(",") +
            (payload.specialNumber?.let { "|S:$it" } ?: "")
        is LotteryResultPayload.ThreeDigitDraw -> payload.prizeGroups.toSortedMap()
            .entries.joinToString("|") { it.key + ":" + it.value.joinToString(",") }
    }

    private fun capture(
        source: PrimarySource,
        identity: DrawIdentity,
        url: String,
        raw: ByteArray,
        retrievedAt: Instant,
        requestedUrl: String,
        status: Int,
        headers: Map<String, String>
    ): PrimarySourceCapture {
        val payload = payload(identity.productId)
        val rawBytes = raw + (source.name + identity.drawId).toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(rawBytes)
            .joinToString("") { "%02x".format(it) }
        return PrimarySourceCapture(
            observation = SourceObservation(
                source = source,
                identity = identity,
                normalizedResult = normalized(payload),
                retrievedAt = retrievedAt,
                parserVersion = "bulk-test-v1",
                sha256 = digest
            ),
            sourceUrl = url,
            rawEvidence = rawBytes,
            payload = payload,
            requestedUrl = requestedUrl,
            httpStatusCode = status,
            responseHeaders = headers
        )
    }

    private data class RecordedCall(
        val identity: DrawIdentity,
        val captures: List<PrimarySourceCapture>
    )

    private class RecordingManualRefreshRunner : ManualRefreshRunner {
        val calls = mutableListOf<RecordedCall>()
        override suspend fun refresh(
            identity: DrawIdentity,
            preFetchedCaptures: List<PrimarySourceCapture>,
            preFetchedOutcomes: Map<PrimarySource, String>
        ): ManualRefreshReport {
            calls += RecordedCall(identity, preFetchedCaptures)
            val verification = TwoOfThreeVerifier().verify(identity, preFetchedCaptures.map { it.observation })
            return ManualRefreshReport(
                identity = identity,
                status = if (verification.status == VerificationStatus.TRUE) {
                    ManualRefreshStatus.SAVED
                } else {
                    ManualRefreshStatus.PENDING
                },
                verification = verification,
                sourceOutcomes = preFetchedOutcomes,
                evidenceRecordIds = emptyMap(),
                detail = verification.reason
            )
        }
    }

    private class RecordingEvidenceStore : com.lotosi.app.domain.SourceEvidenceStore {
        private val records = mutableListOf<com.lotosi.app.domain.StoredSourceEvidence>()
        override fun append(record: com.lotosi.app.domain.StoredSourceEvidence): String {
            records += record
            return record.observation.sha256
        }
        override fun read(recordId: String): com.lotosi.app.domain.StoredSourceEvidence? =
            records.firstOrNull { it.observation.sha256 == recordId }
        override fun listRecordIds(): List<String> = records.map { it.observation.sha256 }.distinct()
    }

    private class EmptyCanonicalHistoryReader : ProductSlotCanonicalHistoryReader {
        override fun readSessionHistory(productId: String, drawSlot: String): List<CanonicalDrawHistoryEntry> =
            emptyList()
    }
}
