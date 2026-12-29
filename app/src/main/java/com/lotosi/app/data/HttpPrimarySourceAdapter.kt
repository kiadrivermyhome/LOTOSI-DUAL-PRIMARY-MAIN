package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.SourceEvidenceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant

/**
 * Production adapter for one allowlisted provider. It never normalizes or
 * persists results itself: the parser returns a capture for quorum admission.
 */
class HttpPrimarySourceAdapter(
    override val source: PrimarySource,
    private val http: PrimarySourceHttpFetcher,
    private val parser: PrimarySourceHtmlParser,
    private val clock: () -> Instant = Instant::now,
    private val evidenceStore: SourceEvidenceStore? = null,
    private val rawCaptureStore: RawWebsiteCaptureStore? = null
) : PrimarySourceAdapter, PrimarySourceDiscoveryAdapter {
    init {
        require(source in PrimarySource.ACTIVE_PRIMARY_SOURCES) {
            "Only active primary providers can be instantiated as HTTP adapters."
        }
    }

    override suspend fun discover(query: PrimarySourceDiscoveryQuery): SourceFetchResult {
        withContext(Dispatchers.IO) { persistedTargetCapture(query) }?.let { return it }
        val endpoint = when (val resolution = PrimarySourceEndpointResolver.resolveDiscovery(
            source = source,
            productId = query.productId,
            localDate = query.localDate,
            drawSlot = query.drawSlot,
            targetDrawId = query.targetDrawId
        )) {
            is PrimarySourceEndpointResolution.Resolved -> resolution.url
            is PrimarySourceEndpointResolution.Rejected -> return SourceFetchResult.Invalid(resolution.reason)
        }
        return when (val response = http.fetch(source, endpoint)) {
            is PrimarySourceHttpResult.Success -> {
                val rawCapture = persistRawResponse(
                    response.response,
                    productId = query.productId,
                    role = RawWebsiteCaptureRole.DISCOVERY_INDEX,
                    identity = null
                ) ?: return SourceFetchResult.Invalid("Provider response could not be committed to the product RAW reservoir.")
                parser.parseDiscovery(
                source = source,
                query = query,
                sourceUrl = response.response.finalUrl,
                rawEvidence = response.response.body,
                retrievedAt = clock(),
                requestedUrl = response.response.requestedUrl,
                httpStatusCode = response.response.statusCode,
                responseHeaders = rawCapture.responseHeaders
                )
            }
            PrimarySourceHttpResult.NotPublished -> SourceFetchResult.NotPublished
            is PrimarySourceHttpResult.Unavailable -> SourceFetchResult.Unavailable(response.reason)
            is PrimarySourceHttpResult.Invalid -> SourceFetchResult.Invalid(response.reason)
        }
    }

    /**
     * Reuse a previously verified immutable capture for an exact natural draw ID.
     * A product-index observation alone is not enough: the stored raw body is
     * re-parsed against its persisted exact identity before it is returned.
     */
    private fun persistedTargetCapture(
        query: PrimarySourceDiscoveryQuery
    ): SourceFetchResult? {
        val targetDrawId = query.targetDrawId ?: return null
        val store = evidenceStore ?: return null
        if (!DrawIdSequenceAuditor.isNaturalDrawId(targetDrawId)) return null

        val product = com.lotosi.app.domain.LotteryProduct.entries
            .singleOrNull { it.productId == query.productId } ?: return null
        val lottoAllSessions = product.productId == "LOTTO_5_35" &&
            query.drawSlot == com.lotosi.app.domain.DatasetSnapshotScope.ALL_SESSIONS

        val matches = store.findRecords { observation ->
            val identity = observation.identity
            observation.source == source &&
                identity.productId == query.productId &&
                DrawIdSequenceAuditor.isNaturalDrawId(identity.drawId) &&
                DrawIdSequenceAuditor.compareNaturalDrawIds(identity.drawId, targetDrawId) == 0 &&
                (lottoAllSessions || identity.drawSlot == query.drawSlot) &&
                (query.localDate == null ||
                    identity.drawAt.atZone(PrimarySourceEndpointResolver.LOTOSI_ZONE).toLocalDate() == query.localDate)
        }

        if (matches.isEmpty()) return null
        val distinctEvidence = matches.map {
            it.observation.identity to it.observation.normalizedResult
        }.distinct()
        if (distinctEvidence.size != 1) {
            return SourceFetchResult.Invalid(
                "Persisted source evidence contains conflicting identities or payloads for this exact draw ID."
            )
        }

        val stored = matches.maxByOrNull { it.observation.retrievedAt } ?: return null
        return when (val parsed = parser.parse(
            source = source,
            identity = stored.observation.identity,
            sourceUrl = stored.sourceUrl,
            rawEvidence = stored.rawEvidence,
            retrievedAt = stored.observation.retrievedAt,
            requestedUrl = stored.requestedUrl,
            httpStatusCode = stored.httpStatusCode,
            responseHeaders = stored.responseHeaders
        )) {
            is SourceFetchResult.Found -> {
                if (parsed.capture.observation.normalizedResult != stored.observation.normalizedResult ||
                    parsed.capture.observation.sha256 != stored.observation.sha256
                ) {
                    SourceFetchResult.Invalid(
                        "Persisted raw evidence no longer reproduces its immutable identity, payload or digest."
                    )
                } else {
                    SourceFetchResult.Found(
                        parsed.capture.copy(visibleDrawIds = listOf(stored.observation.identity.drawId))
                    )
                }
            }
            SourceFetchResult.NotPublished ->
                SourceFetchResult.Invalid("Persisted exact-draw evidence unexpectedly parsed as NOT_PUBLISHED.")
            is SourceFetchResult.Unavailable -> parsed
            is SourceFetchResult.Invalid -> parsed
        }
    }

    /**
     * Persist every successful adapter HTTP response as UNPARSED RAW before
     * invoking a parser. The production AppContainer supplies the five-product
     * router; absence/failure is fail-closed when a store is configured.
     */
    private fun persistRawResponse(
        response: PrimarySourceHttpResponse,
        productId: String,
        role: RawWebsiteCaptureRole,
        identity: DrawIdentity?
    ): RawWebsiteCapture? {
        val store = rawCaptureStore ?: return RawWebsiteCapture(
            requestedUrl = response.requestedUrl,
            finalUrl = response.finalUrl,
            retrievedAt = clock(),
            httpStatus = response.statusCode,
            contentType = response.contentType,
            responseHeaders = response.responseHeaders,
            body = response.body,
            sha256 = java.security.MessageDigest.getInstance("SHA-256")
                .digest(response.body).joinToString("") { "%02x".format(it) },
            source = source,
            productId = productId,
            role = role,
            identity = identity
        )
        return runCatching {
            val capture = RawWebsiteCapture(
                requestedUrl = response.requestedUrl,
                finalUrl = response.finalUrl,
                retrievedAt = clock(),
                httpStatus = response.statusCode,
                contentType = response.contentType,
                responseHeaders = response.responseHeaders,
                body = response.body,
                sha256 = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(response.body).joinToString("") { "%02x".format(it) },
                source = source,
                productId = productId,
                role = role,
                identity = identity
            )
            val id = store.append(capture)
            val persisted = store.read(id) ?: error("RAW read-back verification failed.")
            check(persisted.sha256 == capture.sha256 && persisted.body.contentEquals(capture.body)) {
                "RAW read-back did not match the HTTP response."
            }
            persisted
        }.getOrNull()
    }

    override suspend fun fetch(identity: DrawIdentity): SourceFetchResult {
        val endpoint = when (val resolution = PrimarySourceEndpointResolver.resolve(source, identity)) {
            is PrimarySourceEndpointResolution.Resolved -> resolution.url
            is PrimarySourceEndpointResolution.Rejected -> return SourceFetchResult.Invalid(resolution.reason)
        }
        return when (val response = http.fetch(source, endpoint)) {
            is PrimarySourceHttpResult.Success -> {
                val rawCapture = persistRawResponse(
                    response.response,
                    productId = identity.productId,
                    role = RawWebsiteCaptureRole.DATED_RESULT,
                    identity = identity
                ) ?: return SourceFetchResult.Invalid("Provider response could not be committed to the product RAW reservoir.")
                parser.parse(
                source = source,
                identity = identity,
                sourceUrl = response.response.finalUrl,
                rawEvidence = response.response.body,
                retrievedAt = clock(),
                requestedUrl = response.response.requestedUrl,
                httpStatusCode = response.response.statusCode,
                responseHeaders = rawCapture.responseHeaders
                )
            }
            PrimarySourceHttpResult.NotPublished -> SourceFetchResult.NotPublished
            is PrimarySourceHttpResult.Unavailable -> SourceFetchResult.Unavailable(response.reason)
            is PrimarySourceHttpResult.Invalid -> SourceFetchResult.Invalid(response.reason)
        }
    }
}
