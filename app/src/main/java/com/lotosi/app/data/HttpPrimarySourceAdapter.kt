package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import java.time.Instant

/**
 * Production adapter for one allowlisted provider. It never normalizes or
 * persists results itself: the parser returns a capture for quorum admission.
 */
class HttpPrimarySourceAdapter(
    override val source: PrimarySource,
    private val http: PrimarySourceHttpFetcher,
    private val parser: PrimarySourceHtmlParser,
    private val clock: () -> Instant = Instant::now
) : PrimarySourceAdapter, PrimarySourceDiscoveryAdapter {
    init {
        require(source in PrimarySource.ACTIVE_PRIMARY_SOURCES) {
            "Only active primary providers can be instantiated as HTTP adapters."
        }
    }

    override suspend fun discover(query: PrimarySourceDiscoveryQuery): SourceFetchResult {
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
            is PrimarySourceHttpResult.Success -> parser.parseDiscovery(
                source = source,
                query = query,
                sourceUrl = response.response.finalUrl,
                rawEvidence = response.response.body,
                retrievedAt = clock(),
                requestedUrl = response.response.requestedUrl,
                httpStatusCode = response.response.statusCode,
                responseHeaders = response.response.responseHeaders
            )
            PrimarySourceHttpResult.NotPublished -> SourceFetchResult.NotPublished
            is PrimarySourceHttpResult.Unavailable -> SourceFetchResult.Unavailable(response.reason)
            is PrimarySourceHttpResult.Invalid -> SourceFetchResult.Invalid(response.reason)
        }
    }

    override suspend fun fetch(identity: DrawIdentity): SourceFetchResult {
        val endpoint = when (val resolution = PrimarySourceEndpointResolver.resolve(source, identity)) {
            is PrimarySourceEndpointResolution.Resolved -> resolution.url
            is PrimarySourceEndpointResolution.Rejected -> return SourceFetchResult.Invalid(resolution.reason)
        }
        return when (val response = http.fetch(source, endpoint)) {
            is PrimarySourceHttpResult.Success -> parser.parse(
                source = source,
                identity = identity,
                sourceUrl = response.response.finalUrl,
                rawEvidence = response.response.body,
                retrievedAt = clock(),
                requestedUrl = response.response.requestedUrl,
                httpStatusCode = response.response.statusCode,
                responseHeaders = response.response.responseHeaders
            )
            PrimarySourceHttpResult.NotPublished -> SourceFetchResult.NotPublished
            is PrimarySourceHttpResult.Unavailable -> SourceFetchResult.Unavailable(response.reason)
            is PrimarySourceHttpResult.Invalid -> SourceFetchResult.Invalid(response.reason)
        }
    }
}
