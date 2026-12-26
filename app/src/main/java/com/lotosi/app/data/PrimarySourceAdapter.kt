package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceObservation
import java.time.Instant

/**
 * A complete raw capture from one approved provider. The raw bytes must be the
 * exact HTTP response whose digest is recorded in observation.sha256.
 */
data class PrimarySourceCapture(
    val observation: SourceObservation,
    val sourceUrl: String,
    val rawEvidence: ByteArray,
    val payload: LotteryResultPayload,
    val requestedUrl: String = sourceUrl,
    val httpStatusCode: Int = 200,
    val responseHeaders: Map<String, String> = emptyMap(),
    /** Natural IDs visible on the same product index page; metadata only for ID-first seeding. */
    val visibleDrawIds: List<String> = emptyList()
)

sealed interface SourceFetchResult {
    data class Found(val capture: PrimarySourceCapture) : SourceFetchResult
    data object NotPublished : SourceFetchResult
    data class Unavailable(val reason: String) : SourceFetchResult
    data class Invalid(val reason: String) : SourceFetchResult
}

data class PrimarySourceDiscoveryQuery(
    val productId: String,
    val localDate: java.time.LocalDate? = null,
    val drawSlot: String,
    /** When present, resolve exactly this provider-issued ID from the product index page. */
    val targetDrawId: String? = null
)

interface PrimarySourceDiscoveryAdapter {
    val source: PrimarySource
    suspend fun discover(query: PrimarySourceDiscoveryQuery): SourceFetchResult
}

interface PrimarySourceHttpFetcher {
    suspend fun fetch(source: PrimarySource, requestedUrl: String): PrimarySourceHttpResult
}

interface PrimarySourceAdapter {
    val source: PrimarySource
    suspend fun fetch(identity: DrawIdentity): SourceFetchResult
}


/**
 * Parses every source-proven natural draw identity visible on one approved
 * provider history/index response. Implementations must not write Canonical
 * History or promote unverified records.
 */
data class PrimarySourceBatchParseReport(
    val captures: List<PrimarySourceCapture>,
    val rejectedCandidateCount: Int,
    val rejectedDrawIds: List<String> = emptyList(),
    val rejectionMessages: List<String> = emptyList()
) {
    init {
        require(rejectedCandidateCount >= 0)
        require(rejectedDrawIds.distinct().size == rejectedDrawIds.size)
    }
}

/**
 * Parses provider index pages without concealing malformed records. A batch may
 * retain valid captures while reporting every candidate that failed identity or
 * payload validation; rejected candidates are never admitted to Canonical.
 */
interface PrimarySourceBatchParser {
    fun parseDiscoveryBatchWithReport(
        source: PrimarySource,
        query: PrimarySourceDiscoveryQuery,
        sourceUrl: String,
        rawEvidence: ByteArray,
        retrievedAt: Instant,
        requestedUrl: String = sourceUrl,
        httpStatusCode: Int = 200,
        responseHeaders: Map<String, String> = emptyMap()
    ): PrimarySourceBatchParseReport {
        val captures = parseDiscoveryBatch(
            source, query, sourceUrl, rawEvidence, retrievedAt,
            requestedUrl, httpStatusCode, responseHeaders
        )
        return PrimarySourceBatchParseReport(captures, 0)
    }

    fun parseDiscoveryBatch(
        source: PrimarySource,
        query: PrimarySourceDiscoveryQuery,
        sourceUrl: String,
        rawEvidence: ByteArray,
        retrievedAt: Instant,
        requestedUrl: String = sourceUrl,
        httpStatusCode: Int = 200,
        responseHeaders: Map<String, String> = emptyMap()
    ): List<PrimarySourceCapture>

    fun parseDiscovery(
        source: PrimarySource,
        query: PrimarySourceDiscoveryQuery,
        sourceUrl: String,
        rawEvidence: ByteArray,
        retrievedAt: Instant,
        requestedUrl: String = sourceUrl,
        httpStatusCode: Int = 200,
        responseHeaders: Map<String, String> = emptyMap()
    ): SourceFetchResult
}
