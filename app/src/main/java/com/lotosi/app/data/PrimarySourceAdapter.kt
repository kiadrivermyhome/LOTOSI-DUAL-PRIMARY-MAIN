package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceObservation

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
